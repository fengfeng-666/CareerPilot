package com.careerpilot;

import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class EndpointPolicy {
    @FunctionalInterface
    public interface Resolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    private final Set<String> allowedHosts;
    private final Resolver resolver;

    @Autowired
    public EndpointPolicy(@Value("${careerpilot.model-allowed-hosts:}") String configuredHosts) {
        this(configuredHosts, InetAddress::getAllByName);
    }

    // Tests supply a deterministic resolver; validation never opens an HTTP connection.
    EndpointPolicy(String configuredHosts, Resolver resolver) {
        this.resolver = resolver;
        Set<String> hosts = new HashSet<>();
        if (configuredHosts != null && !configuredHosts.isBlank()) {
            for (String entry : configuredHosts.split(",", -1)) {
                String host = entry.trim().toLowerCase(Locale.ROOT);
                if (!dnsHost(host) || privateName(host)) {
                    hosts.clear();
                    break;
                }
                hosts.add(host);
            }
        }
        this.allowedHosts = Set.copyOf(hosts);
    }

    String validate(String baseUrl) {
        if (baseUrl == null || baseUrl.isBlank() || baseUrl.length() > 500) throw denied();
        URI uri;
        try {
            uri = new URI(baseUrl);
        } catch (URISyntaxException invalid) {
            throw denied();
        }
        String host = uri.getHost();
        if (!"https".equalsIgnoreCase(uri.getScheme()) || host == null
                || uri.getRawUserInfo() != null || uri.getRawQuery() != null || uri.getRawFragment() != null
                || uri.getRawAuthority().contains("%") || uri.getPort() == 0 || uri.getPort() > 65535
                || !Set.of("", "/", "/v1", "/v1/").contains(uri.getRawPath())) throw denied();
        host = host.toLowerCase(Locale.ROOT);
        if (!dnsHost(host) || privateName(host)) throw denied();
        if (allowedHosts.isEmpty()) {
            throw new ApiException(503, "MODEL_ALLOWED_HOSTS_UNAVAILABLE",
                    "服务器尚未配置有效的 MODEL_ALLOWED_HOSTS 精确域名白名单，请配置后重启。");
        }
        if (!allowedHosts.contains(host)) throw denied();
        try {
            InetAddress[] addresses = resolver.resolve(host);
            if (addresses == null || addresses.length == 0) throw denied();
            for (InetAddress address : addresses) {
                if (address == null || !publicAddress(address)) throw denied();
            }
        } catch (UnknownHostException | SecurityException failure) {
            throw denied();
        }
        // Canonicalize the hostname without accepting escaped paths or URL credentials.
        return "https://" + host + (uri.getPort() == -1 ? "" : ":" + uri.getPort()) + uri.getRawPath();
    }

    private static boolean dnsHost(String host) {
        if (host.length() > 253 || !host.contains(".")) return false;
        String[] labels = host.split("\\.", -1);
        for (String label : labels) {
            if (!label.matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")) return false;
        }
        // Reject IPv4, shortened/numeric IPv4, hexadecimal forms and IPv6 literals.
        return labels[labels.length - 1].matches("[a-z][a-z0-9-]*");
    }

    private static boolean privateName(String host) {
        if (host.equals("localhost") || host.equals("metadata") || host.startsWith("metadata.")) return true;
        for (String suffix : Set.of(".localhost", ".local", ".internal", ".intranet",
                ".lan", ".home", ".home.arpa", ".corp", ".metadata.goog")) {
            if (host.endsWith(suffix)) return true;
        }
        return host.equals("metadata.goog");
    }

    private static boolean publicAddress(InetAddress address) {
        if (address.isAnyLocalAddress() || address.isLoopbackAddress() || address.isSiteLocalAddress()
                || address.isLinkLocalAddress() || address.isMulticastAddress()) return false;
        byte[] raw = address.getAddress();
        if (raw.length == 4) {
            int a = raw[0] & 255, b = raw[1] & 255, c = raw[2] & 255, d = raw[3] & 255;
            return !(a == 0 || a == 10 || a == 127 || a >= 224
                    || (a == 100 && b >= 64 && b <= 127)
                    || (a == 169 && b == 254) || (a == 172 && b >= 16 && b <= 31)
                    || (a == 192 && (b == 168 || (b == 0 && (c == 0 || c == 2)) || (b == 88 && c == 99)))
                    || (a == 198 && (b == 18 || b == 19 || (b == 51 && c == 100)))
                    || (a == 203 && b == 0 && c == 113)
                    || (a == 168 && b == 63 && c == 129 && d == 16));
        }
        if (raw.length != 16) return false;
        boolean mapped = true;
        for (int i = 0; i < 10; i++) mapped &= raw[i] == 0;
        mapped &= (raw[10] & 255) == 255 && (raw[11] & 255) == 255;
        if (mapped || (raw[0] & 254) == 252) return false; // IPv4-mapped and unique-local IPv6.
        // Only global unicast; exclude transition/reserved ranges that can encode private IPv4.
        if ((raw[0] & 224) != 32) return false;
        if ((raw[0] & 255) == 32 && (raw[1] & 255) == 2) return false; // 6to4
        return !((raw[0] & 255) == 32 && (raw[1] & 255) == 1
                && (((raw[2] & 254) == 0) || ((raw[2] & 255) == 13 && (raw[3] & 255) == 184)));
    }

    private static ApiException denied() {
        return new ApiException(422, "MODEL_ENDPOINT_NOT_ALLOWED",
                "模型地址须为白名单中的 HTTPS 域名，仅允许根路径或 /v1；不得含认证信息、查询参数、片段或非公网解析结果。");
    }
}

package com.careerpilot.gateway.proxy;

import com.careerpilot.gateway.security.GatewayHmacSigner;
import com.careerpilot.gateway.security.GatewayRateLimiter;
import com.careerpilot.gateway.security.GatewayRequestValidator;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import tools.jackson.databind.ObjectMapper;

@Component
public class ApiGatewayFilter extends OncePerRequestFilter {
    private static final Set<String> HOP_BY_HOP = Set.of(
            "connection", "keep-alive", "proxy-authenticate", "proxy-authorization",
            "te", "trailers", "transfer-encoding", "upgrade", "host", "content-length"
    );

    private final GatewayRequestValidator validator;
    private final GatewayRateLimiter rateLimiter;
    private final GatewayHmacSigner signer;
    private final String upstreamUrl;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    public ApiGatewayFilter(
            GatewayRequestValidator validator,
            GatewayRateLimiter rateLimiter,
            GatewayHmacSigner signer,
            @Value("${careerpilot.gateway.upstream-url:http://127.0.0.1:8080}") String upstreamUrl) {
        this.validator = validator;
        this.rateLimiter = rateLimiter;
        this.signer = signer;
        this.upstreamUrl = upstreamUrl.replaceAll("/+$", "");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String requestId = request.getHeader("X-Request-Id");
        if (requestId == null || !requestId.matches("[A-Za-z0-9_-]{8,64}")) {
            requestId = UUID.randomUUID().toString();
        }
        response.setHeader("X-Request-Id", requestId);

        if ("GET".equalsIgnoreCase(request.getMethod()) && "/gateway/health".equals(request.getRequestURI())) {
            writeJson(response, 200, Map.of("data", Map.of("status", "UP", "service", "careerpilot-gateway"), "requestId", requestId));
            return;
        }

        var failure = validator.validate(request);
        if (failure.isPresent()) {
            var err = failure.get();
            writeError(response, err.status(), err.code(), err.message(), false, requestId);
            return;
        }

        String clientIp = request.getRemoteAddr();
        if (!rateLimiter.allow(clientIp)) {
            writeError(response, 429, "RATE_LIMITED", "请求过于频繁，请稍后再试。", true, requestId);
            return;
        }

        long maxBytes = validator.maxBytesFor(request);
        byte[] bodyBytes = request.getInputStream().readNBytes((int) Math.min(maxBytes + 1, Integer.MAX_VALUE));
        if (bodyBytes.length > maxBytes) {
            writeError(response, 413, "PAYLOAD_TOO_LARGE", "请求体体积超过网关限制。", false, requestId);
            return;
        }

        String query = request.getQueryString();
        String targetUrl = upstreamUrl + request.getRequestURI() + (query != null && !query.isEmpty() ? "?" + query : "");
        var builder = HttpRequest.newBuilder(URI.create(targetUrl))
                .timeout(Duration.ofSeconds(30))
                .method(request.getMethod(), bodyBytes.length == 0
                        ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofByteArray(bodyBytes));

        Enumeration<String> names = request.getHeaderNames();
        while (names.hasMoreElements()) {
            String name = names.nextElement();
            if (HOP_BY_HOP.contains(name.toLowerCase(Locale.ROOT))) continue;
            if (name.toLowerCase(Locale.ROOT).startsWith("x-gateway-")) continue;
            Enumeration<String> values = request.getHeaders(name);
            while (values.hasMoreElements()) {
                builder.header(name, values.nextElement());
            }
        }
        String host = request.getHeader("Host");
        if (host != null && !host.isBlank()) {
            builder.header("X-Forwarded-Host", host);
        }
        builder.header("X-Request-Id", requestId);
        if (signer.isEnabled()) {
            var signed = signer.signRequest(request.getMethod(), request.getRequestURI());
            builder.header(GatewayHmacSigner.HEADER_TIMESTAMP, signed.timestamp());
            builder.header(GatewayHmacSigner.HEADER_NONCE, signed.nonce());
            builder.header(GatewayHmacSigner.HEADER_SIGNATURE, signed.signature());
        }

        try {
            HttpResponse<byte[]> upstream = http.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
            response.setStatus(upstream.statusCode());
            upstream.headers().map().forEach((name, values) -> {
                if (HOP_BY_HOP.contains(name.toLowerCase(Locale.ROOT))) return;
                for (String value : values) {
                    response.addHeader(name, value);
                }
            });
            response.getOutputStream().write(upstream.body());
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            writeError(response, 504, "GATEWAY_TIMEOUT", "上游业务服务响应超时。", true, requestId);
        } catch (IOException ioError) {
            writeError(response, 502, "UPSTREAM_UNAVAILABLE", "无法连接业务后端服务，请确认后端已启动。", true, requestId);
        }
    }

    private void writeError(HttpServletResponse response, int status, String code, String message,
                            boolean retryable, String requestId) throws IOException {
        writeJson(response, status, Map.of(
                "error", Map.of("code", code, "message", message, "retryable", retryable),
                "requestId", requestId
        ));
    }

    private void writeJson(HttpServletResponse response, int status, Object body) throws IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getOutputStream().write(mapper.writeValueAsString(body).getBytes(StandardCharsets.UTF_8));
    }
}

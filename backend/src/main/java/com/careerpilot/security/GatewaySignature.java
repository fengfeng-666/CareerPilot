package com.careerpilot.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class GatewaySignature {
    public static final String HEADER_TIMESTAMP = "X-Gateway-Timestamp";
    public static final String HEADER_NONCE = "X-Gateway-Nonce";
    public static final String HEADER_SIGNATURE = "X-Gateway-Signature";

    private final String sharedSecret;
    private final boolean required;
    private final long maxSkewSeconds;

    public GatewaySignature(
            @Value("${careerpilot.gateway.shared-secret:}") String sharedSecret,
            @Value("${careerpilot.gateway.require-signature:false}") boolean required,
            @Value("${careerpilot.gateway.max-skew-seconds:300}") long maxSkewSeconds) {
        this.sharedSecret = sharedSecret == null ? "" : sharedSecret.trim();
        this.required = required;
        this.maxSkewSeconds = Math.max(30, maxSkewSeconds);
    }

    public boolean isEnforced() {
        return required || !sharedSecret.isEmpty();
    }

    public boolean verify(String method, String path, String timestampHeader, String nonce, String signature) {
        if (!isEnforced()) return true;
        if (sharedSecret.isEmpty() || timestampHeader == null || nonce == null || signature == null) return false;
        if (!nonce.matches("[A-Za-z0-9_-]{8,64}")) return false;
        long ts;
        try {
            ts = Long.parseLong(timestampHeader.trim());
        } catch (NumberFormatException invalid) {
            return false;
        }
        long now = Instant.now().getEpochSecond();
        if (Math.abs(now - ts) > maxSkewSeconds) return false;
        String expected = sign(sharedSecret, method, path, timestampHeader.trim(), nonce);
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                signature.trim().getBytes(StandardCharsets.UTF_8)
        );
    }

    public static String sign(String secret, String method, String path, String timestamp, String nonce) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            String payload = method.toUpperCase() + "\n" + path + "\n" + timestamp + "\n" + nonce;
            return HexFormat.of().formatHex(mac.doFinal(payload.getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException failure) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", failure);
        }
    }
}

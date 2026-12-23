package com.careerpilot.gateway.security;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.HexFormat;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class GatewayHmacSigner {
    public static final String HEADER_TIMESTAMP = "X-Gateway-Timestamp";
    public static final String HEADER_NONCE = "X-Gateway-Nonce";
    public static final String HEADER_SIGNATURE = "X-Gateway-Signature";

    private final String sharedSecret;
    private final SecureRandom random = new SecureRandom();

    public GatewayHmacSigner(@Value("${careerpilot.gateway.shared-secret:}") String sharedSecret) {
        this.sharedSecret = sharedSecret == null ? "" : sharedSecret.trim();
    }

    public record SignedHeaders(String timestamp, String nonce, String signature) {}

    public boolean isEnabled() {
        return !sharedSecret.isEmpty();
    }

    public SignedHeaders signRequest(String method, String path) {
        String timestamp = String.valueOf(Instant.now().getEpochSecond());
        byte[] nonceBytes = new byte[12];
        random.nextBytes(nonceBytes);
        String nonce = HexFormat.of().formatHex(nonceBytes);
        String signature = compute(sharedSecret, method, path, timestamp, nonce);
        return new SignedHeaders(timestamp, nonce, signature);
    }

    public static String compute(String secret, String method, String path, String timestamp, String nonce) {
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

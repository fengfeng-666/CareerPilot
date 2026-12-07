package com.careerpilot;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Arrays;
import java.util.Base64;
import javax.crypto.Cipher;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class SecretCipher {
    private static final int NONCE_LENGTH = 12;
    private static final String PREFIX = "v1:";
    private final SecureRandom random = new SecureRandom();
    private final SecretKeySpec key;

    public SecretCipher(@Value("${careerpilot.model-key:}") String configuredKey) {
        SecretKeySpec configured = null;
        if (configuredKey != null && !configuredKey.isBlank()) {
            byte[] decoded = null;
            try {
                decoded = Base64.getDecoder().decode(configuredKey.trim());
                if (decoded.length == 32) configured = new SecretKeySpec(decoded, "AES");
            } catch (IllegalArgumentException invalid) {
                // Invalid configuration fails closed, without logging key material.
            } finally {
                if (decoded != null) Arrays.fill(decoded, (byte) 0);
            }
        }
        this.key = configured;
    }

    String encrypt(String ownerId, String configId, String plaintext) {
        requireKey();
        byte[] nonce = new byte[NONCE_LENGTH];
        random.nextBytes(nonce);
        byte[] clear = plaintext.getBytes(StandardCharsets.UTF_8);
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key, new GCMParameterSpec(128, nonce));
            cipher.updateAAD(aad(ownerId, configId));
            byte[] encrypted = cipher.doFinal(clear);
            return PREFIX + Base64.getEncoder().encodeToString(
                    ByteBuffer.allocate(nonce.length + encrypted.length).put(nonce).put(encrypted).array());
        } catch (GeneralSecurityException failure) {
            throw new ApiException(503, "MODEL_KEY_UNAVAILABLE", "模型密钥加密不可用，请检查服务器配置并重启。");
        } finally {
            Arrays.fill(clear, (byte) 0);
        }
    }

    // Package-private: no API ever decrypts or returns a stored key.
    String decrypt(String ownerId, String configId, String encrypted) {
        requireKey();
        byte[] clear = null;
        try {
            if (encrypted == null || !encrypted.startsWith(PREFIX)) throw new IllegalArgumentException();
            byte[] payload = Base64.getDecoder().decode(encrypted.substring(PREFIX.length()));
            if (payload.length < NONCE_LENGTH + 16) throw new IllegalArgumentException();
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, key,
                    new GCMParameterSpec(128, Arrays.copyOf(payload, NONCE_LENGTH)));
            cipher.updateAAD(aad(ownerId, configId));
            clear = cipher.doFinal(payload, NONCE_LENGTH, payload.length - NONCE_LENGTH);
            return new String(clear, StandardCharsets.UTF_8);
        } catch (GeneralSecurityException | IllegalArgumentException failure) {
            throw new ApiException(503, "MODEL_KEY_UNAVAILABLE", "模型密钥无法解密，请检查服务器密钥配置。");
        } finally {
            if (clear != null) Arrays.fill(clear, (byte) 0);
        }
    }

    private void requireKey() {
        if (key == null) {
            throw new ApiException(503, "MODEL_KEY_UNAVAILABLE",
                    "未配置有效的模型加密密钥；请配置 MODEL_ENCRYPTION_KEY（Base64 编码的 32 字节密钥）并重启。");
        }
    }

    private byte[] aad(String ownerId, String configId) {
        byte[] owner = ownerId.getBytes(StandardCharsets.UTF_8);
        byte[] config = configId.getBytes(StandardCharsets.UTF_8);
        return ByteBuffer.allocate(8 + owner.length + config.length)
                .putInt(owner.length).put(owner).putInt(config.length).put(config).array();
    }
}

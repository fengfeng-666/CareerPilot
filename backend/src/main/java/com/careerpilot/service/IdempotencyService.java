package com.careerpilot.service;

import com.careerpilot.common.ApiException;
import com.careerpilot.common.JsonCodec;
import com.careerpilot.repository.IdempotencyRepository;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

@Service
public class IdempotencyService {
    private final IdempotencyRepository repository;
    private final JsonCodec json;

    public IdempotencyService(IdempotencyRepository repository, JsonCodec json) {
        this.repository = repository;
        this.json = json;
    }

    public String hash(JsonNode payload) {
        return hashString(json.write(payload));
    }

    public String hashString(String content) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    public String replay(String owner, String operation, String key, JsonNode payload) {
        if (key == null || !key.matches("[A-Za-z0-9_.:-]{8,128}")) {
            throw new ApiException(422, "IDEMPOTENCY_KEY_REQUIRED", "请提供有效的请求标识。");
        }
        var found = repository.find(owner, operation, key);
        if (found.isEmpty()) return null;
        var row = found.get();
        if ("DELETED".equals(row.get("status"))) {
            throw new ApiException(410, "RESOURCE_DELETED", "资料已删除，不能重放旧请求。");
        }
        if (!hash(payload).equals(row.get("request_hash"))) {
            throw new ApiException(409, "IDEMPOTENCY_CONFLICT", "同一请求标识不能用于不同内容。");
        }
        return (String) row.get("result_id");
    }

    public void remember(String owner, String operation, String key, JsonNode payload, String resultId) {
        repository.insert(owner, operation, key, hash(payload), resultId, "COMPLETED");
    }

    public void markDeletedForResume(String owner, String resumeId) {
        repository.markDeletedForResume(owner, resumeId);
    }

    public void markDeletedForImport(String owner, String importId) {
        repository.markDeletedForImport(owner, importId);
    }

    public void markDeletedForAnalysis(String owner) {
        repository.markDeletedByOwnerPrefix(owner, "analysis-");
        repository.markDeletedByOwnerPrefix(owner, "profile-");
        repository.markDeletedByOwnerPrefix(owner, "selection-");
    }
}

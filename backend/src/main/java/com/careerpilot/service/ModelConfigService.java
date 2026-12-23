package com.careerpilot.service;

import com.careerpilot.common.ApiException;
import com.careerpilot.common.JsonCodec;
import com.careerpilot.controller.ModelConfigController;
import com.careerpilot.repository.ModelConfigRepository;
import com.careerpilot.repository.UserRepository;
import com.careerpilot.security.EndpointPolicy;
import com.careerpilot.security.SecretCipher;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ModelConfigService {
    private static final Set<String> PROVIDERS = Set.of("OPENAI_COMPATIBLE");

    private final ModelConfigRepository configs;
    private final UserRepository users;
    private final JsonCodec json;
    private final SecretCipher cipher;
    private final EndpointPolicy endpoints;

    public ModelConfigService(ModelConfigRepository configs, UserRepository users,
                              JsonCodec json, SecretCipher cipher, EndpointPolicy endpoints) {
        this.configs = configs;
        this.users = users;
        this.json = json;
        this.cipher = cipher;
        this.endpoints = endpoints;
    }

    public record View(String name, String id, String provider, String baseUrl, String modelName,
                       int timeoutSeconds, int maxRetries, boolean enabled, long rowVersion,
                       boolean hasApiKey, String keyHint, String createdAt, String updatedAt) {}

    public record VersionView(String id, long versionNo, View config, String createdAt) {}

    public record ActiveRuntimeConfig(String provider, String baseUrl, String modelName,
                                      String apiKey, int timeoutSeconds, int maxRetries) {}

    @Transactional(readOnly = true)
    public List<View> list(String ownerId) {
        return configs.findByOwner(ownerId).stream().map(ModelConfigService::toView).toList();
    }

    @Transactional(readOnly = true)
    public View get(String ownerId, String id) {
        return toView(owned(ownerId, id));
    }

    @Transactional(readOnly = true)
    public Optional<ActiveRuntimeConfig> findActiveRuntimeConfig(String ownerId) {
        return configs.findFirstEnabledByOwner(ownerId)
                .filter(rec -> rec.encryptedKey() != null && !rec.encryptedKey().isEmpty())
                .map(rec -> new ActiveRuntimeConfig(
                        rec.provider(),
                        rec.baseUrl(),
                        rec.modelName(),
                        cipher.decrypt(ownerId, rec.id(), rec.encryptedKey()),
                        rec.timeoutSeconds(),
                        rec.maxRetries()
                ));
    }

    @Transactional
    public View create(String ownerId, ModelConfigController.Input input) {
        lockOwner(ownerId);
        requireInput(input);
        if (Boolean.TRUE.equals(input.clearApiKey)) throw invalid("clearApiKey 仅用于更新配置。");
        String id = UUID.randomUUID().toString();
        String now = Instant.now().toString();
        String encryptedKey = newKey(input) ? cipher.encrypt(ownerId, id, input.apiKey) : null;
        ModelConfigRepository.Record record = buildRecord(input, null, id, now, encryptedKey);
        requireEnabledKey(record);
        configs.insert(ownerId, record);
        saveVersion(ownerId, record);
        return toView(record);
    }

    @Transactional
    public View update(String ownerId, String id, ModelConfigController.Input input) {
        lockOwner(ownerId);
        var current = owned(ownerId, id);
        requireInput(input);
        expectedVersion(current, input.expectedRowVersion);
        if (current.rowVersion() == Long.MAX_VALUE) throw conflict();
        String encryptedKey = current.encryptedKey();
        if (Boolean.TRUE.equals(input.clearApiKey)) {
            if (newKey(input)) throw invalid("clearApiKey 不能与新 apiKey 同时提交。");
            encryptedKey = null;
        } else if (newKey(input)) {
            encryptedKey = cipher.encrypt(ownerId, current.id(), input.apiKey);
        }
        var updated = buildRecord(input, current, current.id(), Instant.now().toString(), encryptedKey);
        requireEnabledKey(updated);
        int changed = configs.updateWithVersion(ownerId, updated, current.rowVersion());
        if (changed != 1) throw conflict();
        saveVersion(ownerId, updated);
        return toView(updated);
    }

    @Transactional
    public void delete(String ownerId, String id, Long expectedRowVersion) {
        lockOwner(ownerId);
        var current = owned(ownerId, id);
        expectedVersion(current, expectedRowVersion);
        int changed = configs.deleteWithVersion(id, ownerId, current.rowVersion());
        if (changed != 1) throw conflict();
        configs.deleteVersions(id, ownerId);
    }

    @Transactional(readOnly = true)
    public List<VersionView> versions(String ownerId, String id) {
        owned(ownerId, id);
        return configs.findVersions(id, ownerId).stream()
                .map(row -> new VersionView(
                        row.id(),
                        row.versionNo(),
                        json.mapper().readValue(row.configJson(), View.class),
                        row.createdAt()))
                .toList();
    }

    private void lockOwner(String ownerId) {
        if (!users.lockById(ownerId)) {
            throw new ApiException(401, "AUTH_REQUIRED", "请重新登录。");
        }
    }

    private ModelConfigRepository.Record owned(String ownerId, String id) {
        if (id == null || id.isBlank() || id.length() > 36) throw missing();
        return configs.findByIdAndOwner(id, ownerId).orElseThrow(ModelConfigService::missing);
    }

    private void saveVersion(String ownerId, ModelConfigRepository.Record record) {
        configs.insertVersion(UUID.randomUUID().toString(), record.id(), ownerId, record.rowVersion(),
                json.write(toView(record)), record.encryptedKey(), record.updatedAt());
    }

    private ModelConfigRepository.Record buildRecord(ModelConfigController.Input input,
                                                     ModelConfigRepository.Record current,
                                                     String id, String now, String encryptedKey) {
        String name = sanitizeOptionalText(input.name, 80, "name");
        String provider = sanitizeOptionalText(input.provider, 40, "provider");
        String baseUrl = sanitizeOptionalText(input.baseUrl, 500, "baseUrl");
        String modelName = sanitizeOptionalText(input.modelName, 100, "modelName");
        if (input.apiKey != null && (input.apiKey.length() > 4096 || hasControl(input.apiKey))) {
            throw invalid("apiKey 最多 4096 字符，且不得含控制字符。");
        }
        String resolvedName = requiredText(name, current == null ? null : current.name(), "name");
        String resolvedProvider = requiredText(provider, current == null ? null : current.provider(), "provider");
        if (!PROVIDERS.contains(resolvedProvider)) throw invalid("provider 仅支持 OPENAI_COMPATIBLE。");
        String resolvedBaseUrl = endpoints.validate(requiredText(baseUrl, current == null ? null : current.baseUrl(), "baseUrl"));
        String resolvedModelName = requiredText(modelName, current == null ? null : current.modelName(), "modelName");
        int timeoutSeconds = bounded(input.timeoutSeconds, current == null ? null : current.timeoutSeconds(), 5, 120, "timeoutSeconds");
        int maxRetries = bounded(input.maxRetries, current == null ? null : current.maxRetries(), 0, 3, "maxRetries");
        Boolean enabled = input.enabled != null ? input.enabled : current == null ? null : current.enabled();
        if (enabled == null) throw invalid("enabled 为必填项。");
        long rowVersion = current == null ? 1L : current.rowVersion() + 1;
        String createdAt = current == null ? now : current.createdAt();
        return new ModelConfigRepository.Record(
                id, resolvedName, resolvedProvider, resolvedBaseUrl, resolvedModelName,
                timeoutSeconds, maxRetries, enabled, encryptedKey, rowVersion, createdAt, now
        );
    }

    private static String sanitizeOptionalText(String value, int maximum, String field) {
        if (value == null) return null;
        String trimmed = stripBoundaryInvisible(value);
        if (trimmed.isEmpty()) throw invalid(field + " 不能为空。");
        if (trimmed.length() > maximum) throw invalid(field + " 最多 " + maximum + " 字符。");
        if (hasControl(trimmed)) throw invalid(field + " 不能包含不可见控制字符。");
        return trimmed;
    }

    private static String stripBoundaryInvisible(String value) {
        int start = 0, end = value.length();
        while (start < end && isBoundaryInvisible(value.codePointAt(start))) {
            start += Character.charCount(value.codePointAt(start));
        }
        while (end > start) {
            int cp = value.codePointBefore(end);
            if (!isBoundaryInvisible(cp)) break;
            end -= Character.charCount(cp);
        }
        return value.substring(start, end);
    }

    private static boolean isBoundaryInvisible(int cp) {
        return Character.isWhitespace(cp) || Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT;
    }

    private static boolean hasControl(String value) {
        return value.codePoints().anyMatch(cp -> Character.isISOControl(cp) || Character.getType(cp) == Character.FORMAT);
    }

    private static String requiredText(String value, String fallback, String field) {
        String result = value == null ? fallback : value;
        if (result == null || result.isBlank()) throw invalid(field + " 为必填项。");
        return result;
    }

    private static int bounded(Integer value, Integer fallback, int minimum, int maximum, String field) {
        Integer result = value == null ? fallback : value;
        if (result == null || result < minimum || result > maximum) {
            throw invalid(field + " 必须在 " + minimum + "–" + maximum + " 范围内。");
        }
        return result;
    }

    private static boolean newKey(ModelConfigController.Input input) {
        return input.apiKey != null && !input.apiKey.isBlank();
    }

    private static void requireInput(ModelConfigController.Input input) {
        if (input == null) throw invalid("请求内容不能为空。");
    }

    private static void expectedVersion(ModelConfigRepository.Record current, Long expected) {
        if (expected == null || expected < 1) throw invalid("expectedRowVersion 为必填的正整数。");
        if (expected != current.rowVersion()) throw conflict();
    }

    private static void requireEnabledKey(ModelConfigRepository.Record config) {
        if (config.enabled() && (config.encryptedKey() == null || config.encryptedKey().isEmpty())) {
            throw invalid("启用配置前必须设置 apiKey；移除密钥时须同时禁用配置。");
        }
    }

    private static View toView(ModelConfigRepository.Record record) {
        boolean hasKey = record.encryptedKey() != null && !record.encryptedKey().isEmpty();
        return new View(
                record.name(), record.id(), record.provider(), record.baseUrl(), record.modelName(),
                record.timeoutSeconds(), record.maxRetries(), record.enabled(), record.rowVersion(),
                hasKey, hasKey ? "已配置" : "未配置", record.createdAt(), record.updatedAt()
        );
    }

    private static ApiException invalid(String message) {
        return new ApiException(422, "VALIDATION_ERROR", message);
    }

    private static ApiException conflict() {
        return new ApiException(409, "ROW_VERSION_CONFLICT", "配置已被更新，请刷新后携带最新 expectedRowVersion 重试。");
    }

    private static ApiException missing() {
        return new ApiException(404, "MODEL_CONFIG_NOT_FOUND", "模型配置不存在。");
    }
}

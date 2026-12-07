package com.careerpilot;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ModelConfigService {
    private static final Set<String> PROVIDERS = Set.of("OPENAI_COMPATIBLE");
    private static final String COLUMNS = "id,name,provider,base_url,model_name,timeout_seconds,"
            + "max_retries,enabled,encrypted_key,row_version,created_at,updated_at";
    private final JdbcTemplate db;
    private final JsonCodec json;
    private final SecretCipher cipher;
    private final EndpointPolicy endpoints;

    public ModelConfigService(JdbcTemplate db, JsonCodec json, SecretCipher cipher, EndpointPolicy endpoints) {
        this.db = db;
        this.json = json;
        this.cipher = cipher;
        this.endpoints = endpoints;
    }

    public record View(String name, String id, String provider, String baseUrl, String modelName,
                       int timeoutSeconds, int maxRetries, boolean enabled, long rowVersion,
                       boolean hasApiKey, String keyHint, String createdAt, String updatedAt) {}

    public record VersionView(String id, long versionNo, View config, String createdAt) {}

    @Transactional(readOnly = true)
    public List<View> list(String ownerId) {
        return db.query("SELECT " + COLUMNS + " FROM cp_model_config WHERE owner_id=? ORDER BY created_at,id",
                (rs, index) -> read(rs).view(), ownerId);
    }

    @Transactional(readOnly = true)
    public View get(String ownerId, String id) {
        return owned(ownerId, id).view();
    }

    @Transactional
    public View create(String ownerId, ModelConfigController.Input input) {
        lockOwner(ownerId);
        requireInput(input);
        if (Boolean.TRUE.equals(input.clearApiKey)) throw invalid("clearApiKey 仅用于更新配置。");
        String id = UUID.randomUUID().toString();
        String now = Instant.now().toString();
        Config config = fields(input, null, id, now);
        config.encryptedKey = newKey(input) ? cipher.encrypt(ownerId, id, input.apiKey) : null;
        requireEnabledKey(config);
        db.update("INSERT INTO cp_model_config(id,owner_id,name,provider,base_url,model_name,timeout_seconds,"
                        + "max_retries,enabled,encrypted_key,row_version,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                id, ownerId, config.name, config.provider, config.baseUrl, config.modelName,
                config.timeoutSeconds, config.maxRetries, config.enabled, config.encryptedKey,
                config.rowVersion, config.createdAt, config.updatedAt);
        saveVersion(ownerId, config);
        return config.view();
    }

    @Transactional
    public View update(String ownerId, String id, ModelConfigController.Input input) {
        lockOwner(ownerId);
        Config current = owned(ownerId, id);
        requireInput(input);
        expectedVersion(current, input.expectedRowVersion);
        if (current.rowVersion == Long.MAX_VALUE) throw conflict();
        Config config = fields(input, current, current.id, Instant.now().toString());
        config.encryptedKey = current.encryptedKey;
        if (Boolean.TRUE.equals(input.clearApiKey)) {
            if (newKey(input)) throw invalid("clearApiKey 不能与新 apiKey 同时提交。");
            config.encryptedKey = null;
        } else if (newKey(input)) {
            config.encryptedKey = cipher.encrypt(ownerId, config.id, input.apiKey);
        }
        requireEnabledKey(config);
        int changed = db.update("UPDATE cp_model_config SET name=?,provider=?,base_url=?,model_name=?,"
                        + "timeout_seconds=?,max_retries=?,enabled=?,encrypted_key=?,row_version=?,updated_at=? "
                        + "WHERE id=? AND owner_id=? AND row_version=?",
                config.name, config.provider, config.baseUrl, config.modelName, config.timeoutSeconds,
                config.maxRetries, config.enabled, config.encryptedKey, config.rowVersion, config.updatedAt,
                config.id, ownerId, current.rowVersion);
        if (changed != 1) throw conflict();
        saveVersion(ownerId, config);
        return config.view();
    }

    @Transactional
    public void delete(String ownerId, String id, Long expectedRowVersion) {
        lockOwner(ownerId);
        Config current = owned(ownerId, id);
        expectedVersion(current, expectedRowVersion);
        int changed = db.update("DELETE FROM cp_model_config WHERE id=? AND owner_id=? AND row_version=?",
                id, ownerId, current.rowVersion);
        if (changed != 1) throw conflict();
        db.update("DELETE FROM cp_model_config_version WHERE config_id=? AND owner_id=?", id, ownerId);
    }

    @Transactional(readOnly = true)
    public List<VersionView> versions(String ownerId, String id) {
        owned(ownerId, id);
        // Never select the history encrypted_key column; deserialize only into a safe response type.
        return db.query("SELECT id,version_no,config_json,created_at FROM cp_model_config_version "
                        + "WHERE config_id=? AND owner_id=? ORDER BY version_no DESC",
                (rs, index) -> new VersionView(rs.getString("id"), rs.getLong("version_no"),
                        json.mapper().readValue(rs.getString("config_json"), View.class), rs.getString("created_at")),
                id, ownerId);
    }

    private void lockOwner(String ownerId) {
        var users = db.queryForList("SELECT id FROM cp_user WHERE id=? FOR UPDATE", String.class, ownerId);
        if (users.isEmpty()) throw new ApiException(401, "AUTH_REQUIRED", "请重新登录。");
    }

    private Config owned(String ownerId, String id) {
        if (id == null || id.isBlank() || id.length() > 36) throw missing();
        var rows = db.query("SELECT " + COLUMNS + " FROM cp_model_config WHERE id=? AND owner_id=?",
                (rs, index) -> read(rs), id, ownerId);
        if (rows.isEmpty()) throw missing();
        return rows.getFirst();
    }

    private void saveVersion(String ownerId, Config config) {
        db.update("INSERT INTO cp_model_config_version(id,config_id,owner_id,version_no,config_json,encrypted_key,created_at)"
                        + " VALUES(?,?,?,?,?,?,?)",
                UUID.randomUUID().toString(), config.id, ownerId, config.rowVersion,
                json.write(config.view()), config.encryptedKey, config.updatedAt);
    }

    private Config fields(ModelConfigController.Input input, Config current, String id, String now) {
        validateOptionalText(input.name, 80, "name");
        validateOptionalText(input.provider, 40, "provider");
        validateOptionalText(input.baseUrl, 500, "baseUrl");
        validateOptionalText(input.modelName, 100, "modelName");
        if (input.apiKey != null && (input.apiKey.length() > 4096 || hasControl(input.apiKey))) {
            throw invalid("apiKey 最多 4096 字符，且不得含控制字符。");
        }
        Config config = new Config();
        config.id = id;
        config.name = requiredText(input.name, current == null ? null : current.name, "name");
        config.provider = requiredText(input.provider, current == null ? null : current.provider, "provider");
        if (!PROVIDERS.contains(config.provider)) throw invalid("provider 仅支持 OPENAI_COMPATIBLE。");
        config.baseUrl = endpoints.validate(requiredText(input.baseUrl, current == null ? null : current.baseUrl, "baseUrl"));
        config.modelName = requiredText(input.modelName, current == null ? null : current.modelName, "modelName");
        config.timeoutSeconds = bounded(input.timeoutSeconds, current == null ? null : current.timeoutSeconds,
                5, 120, "timeoutSeconds");
        config.maxRetries = bounded(input.maxRetries, current == null ? null : current.maxRetries, 0, 3, "maxRetries");
        Boolean enabled = input.enabled != null ? input.enabled : current == null ? null : current.enabled;
        if (enabled == null) throw invalid("enabled 为必填项。");
        config.enabled = enabled;
        config.rowVersion = current == null ? 1 : current.rowVersion + 1;
        config.createdAt = current == null ? now : current.createdAt;
        config.updatedAt = now;
        return config;
    }

    private static void validateOptionalText(String value, int maximum, String field) {
        if (value != null && (value.length() > maximum || value.isBlank() || hasControl(value))) {
            throw invalid(field + " 必须非空、不含控制字符，且最多 " + maximum + " 字符。");
        }
    }

    private static boolean hasControl(String value) {
        return value.chars().anyMatch(Character::isISOControl);
    }

    private static String requiredText(String value, String fallback, String field) {
        String result = value == null ? fallback : value.trim();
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

    private static void expectedVersion(Config current, Long expected) {
        if (expected == null || expected < 1) throw invalid("expectedRowVersion 为必填的正整数。");
        if (expected != current.rowVersion) throw conflict();
    }

    private static void requireEnabledKey(Config config) {
        if (config.enabled && (config.encryptedKey == null || config.encryptedKey.isEmpty())) {
            throw invalid("启用配置前必须设置 apiKey；移除密钥时须同时禁用配置。");
        }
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

    private static Config read(ResultSet rs) throws SQLException {
        Config config = new Config();
        config.id = rs.getString("id");
        config.name = rs.getString("name");
        config.provider = rs.getString("provider");
        config.baseUrl = rs.getString("base_url");
        config.modelName = rs.getString("model_name");
        config.timeoutSeconds = rs.getInt("timeout_seconds");
        config.maxRetries = rs.getInt("max_retries");
        config.enabled = rs.getBoolean("enabled");
        config.encryptedKey = rs.getString("encrypted_key");
        config.rowVersion = rs.getLong("row_version");
        config.createdAt = rs.getString("created_at");
        config.updatedAt = rs.getString("updated_at");
        return config;
    }

    private static class Config {
        String id, name, provider, baseUrl, modelName, encryptedKey, createdAt, updatedAt;
        int timeoutSeconds, maxRetries;
        boolean enabled;
        long rowVersion;

        View view() {
            boolean hasKey = encryptedKey != null && !encryptedKey.isEmpty();
            return new View(name, id, provider, baseUrl, modelName, timeoutSeconds, maxRetries,
                    enabled, rowVersion, hasKey, hasKey ? "已配置" : "未配置", createdAt, updatedAt);
        }
    }
}

package com.careerpilot.repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ModelConfigRepository {
    private static final String COLUMNS = "id,name,provider,base_url,model_name,timeout_seconds,"
            + "max_retries,enabled,encrypted_key,row_version,created_at,updated_at";

    private final JdbcTemplate db;

    public ModelConfigRepository(JdbcTemplate db) {
        this.db = db;
    }

    public record Record(
            String id,
            String name,
            String provider,
            String baseUrl,
            String modelName,
            int timeoutSeconds,
            int maxRetries,
            boolean enabled,
            String encryptedKey,
            long rowVersion,
            String createdAt,
            String updatedAt
    ) {}

    public record VersionRecord(String id, long versionNo, String configJson, String createdAt) {}

    public List<Record> findByOwner(String ownerId) {
        return db.query("SELECT " + COLUMNS + " FROM cp_model_config WHERE owner_id=? ORDER BY created_at,id",
                (rs, index) -> read(rs), ownerId);
    }

    public Optional<Record> findByIdAndOwner(String id, String ownerId) {
        var rows = db.query("SELECT " + COLUMNS + " FROM cp_model_config WHERE id=? AND owner_id=?",
                (rs, index) -> read(rs), id, ownerId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public Optional<Record> findFirstEnabledByOwner(String ownerId) {
        var rows = db.query("SELECT " + COLUMNS + " FROM cp_model_config WHERE owner_id=? AND enabled=TRUE ORDER BY updated_at DESC,id DESC LIMIT 1",
                (rs, index) -> read(rs), ownerId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public void insert(String ownerId, Record record) {
        db.update("INSERT INTO cp_model_config(id,owner_id,name,provider,base_url,model_name,timeout_seconds,"
                        + "max_retries,enabled,encrypted_key,row_version,created_at,updated_at) VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                record.id(), ownerId, record.name(), record.provider(), record.baseUrl(), record.modelName(),
                record.timeoutSeconds(), record.maxRetries(), record.enabled(), record.encryptedKey(),
                record.rowVersion(), record.createdAt(), record.updatedAt());
    }

    public int updateWithVersion(String ownerId, Record record, long expectedRowVersion) {
        return db.update("UPDATE cp_model_config SET name=?,provider=?,base_url=?,model_name=?,"
                        + "timeout_seconds=?,max_retries=?,enabled=?,encrypted_key=?,row_version=?,updated_at=? "
                        + "WHERE id=? AND owner_id=? AND row_version=?",
                record.name(), record.provider(), record.baseUrl(), record.modelName(), record.timeoutSeconds(),
                record.maxRetries(), record.enabled(), record.encryptedKey(), record.rowVersion(), record.updatedAt(),
                record.id(), ownerId, expectedRowVersion);
    }

    public int deleteWithVersion(String id, String ownerId, long expectedRowVersion) {
        return db.update("DELETE FROM cp_model_config WHERE id=? AND owner_id=? AND row_version=?",
                id, ownerId, expectedRowVersion);
    }

    public void deleteVersions(String configId, String ownerId) {
        db.update("DELETE FROM cp_model_config_version WHERE config_id=? AND owner_id=?", configId, ownerId);
    }

    public void insertVersion(String versionId, String configId, String ownerId, long versionNo,
                              String configJson, String encryptedKey, String createdAt) {
        db.update("INSERT INTO cp_model_config_version(id,config_id,owner_id,version_no,config_json,encrypted_key,created_at)"
                        + " VALUES(?,?,?,?,?,?,?)",
                versionId, configId, ownerId, versionNo, configJson, encryptedKey, createdAt);
    }

    public List<VersionRecord> findVersions(String configId, String ownerId) {
        // Never select the history encrypted_key column; return only safe view json.
        return db.query("SELECT id,version_no,config_json,created_at FROM cp_model_config_version "
                        + "WHERE config_id=? AND owner_id=? ORDER BY version_no DESC",
                (rs, index) -> new VersionRecord(
                        rs.getString("id"), rs.getLong("version_no"),
                        rs.getString("config_json"), rs.getString("created_at")),
                configId, ownerId);
    }

    private static Record read(ResultSet rs) throws SQLException {
        return new Record(
                rs.getString("id"),
                rs.getString("name"),
                rs.getString("provider"),
                rs.getString("base_url"),
                rs.getString("model_name"),
                rs.getInt("timeout_seconds"),
                rs.getInt("max_retries"),
                rs.getBoolean("enabled"),
                rs.getString("encrypted_key"),
                rs.getLong("row_version"),
                rs.getString("created_at"),
                rs.getString("updated_at")
        );
    }
}

package com.careerpilot.repository;

import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class IdempotencyRepository {
    private final JdbcTemplate db;

    public IdempotencyRepository(JdbcTemplate db) {
        this.db = db;
    }

    public Optional<Map<String, Object>> find(String ownerId, String operation, String requestKey) {
        var rows = db.queryForList(
                "SELECT owner_id,operation,request_key,request_hash,result_id,status FROM cp_idempotency "
                        + "WHERE owner_id=? AND operation=? AND request_key=?",
                ownerId, operation, requestKey);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public void insert(String ownerId, String operation, String requestKey, String requestHash, String resultId, String status) {
        db.update("INSERT INTO cp_idempotency(owner_id,operation,request_key,request_hash,result_id,status) VALUES(?,?,?,?,?,?)",
                ownerId, operation, requestKey, requestHash, resultId, status);
    }

    public void markDeletedForResume(String ownerId, String resumeId) {
        db.update("UPDATE cp_idempotency SET status='DELETED',result_id=NULL WHERE owner_id=? AND (operation=? OR operation=?)",
                ownerId, "resume-create", "resume-version:" + resumeId);
    }

    public void markDeletedForImport(String ownerId, String importId) {
        db.update("UPDATE cp_idempotency SET status='DELETED',result_id=NULL "
                        + "WHERE owner_id=? AND (operation=? OR (operation='resume-import-upload' AND result_id=?))",
                ownerId, "resume-import-confirm:" + importId, importId);
    }

    public void markDeletedByOwnerPrefix(String ownerId, String operationPrefix) {
        db.update("UPDATE cp_idempotency SET status='DELETED',result_id=NULL WHERE owner_id=? AND operation LIKE ?",
                ownerId, operationPrefix + "%");
    }
}

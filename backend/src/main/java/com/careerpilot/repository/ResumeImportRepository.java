package com.careerpilot.repository;

import java.sql.Blob;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ResumeImportRepository {
    private static final String COLUMNS =
            "id,owner_id,resume_id,status,row_version,deleted,content_json,sources_json,"
                    + "field_sources_json,safe_message,execution_id,deadline,confirmed_version_id,created_at,expires_at";

    private final JdbcTemplate db;

    public ResumeImportRepository(JdbcTemplate db) {
        this.db = db;
    }

    public Optional<Map<String, Object>> findByIdAndOwner(String id, String ownerId) {
        var rows = db.queryForList("SELECT " + COLUMNS + " FROM cp_resume_import WHERE id=? AND owner_id=?", id, ownerId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public Optional<Map<String, Object>> findCurrentByOwner(String ownerId, String nowIso) {
        var rows = db.queryForList(
                "SELECT " + COLUMNS + " FROM cp_resume_import "
                        + "WHERE owner_id=? AND deleted=FALSE AND (status='CONFIRMED' OR expires_at>?) "
                        + "ORDER BY created_at DESC,id DESC LIMIT 1",
                ownerId, nowIso);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public List<String> findUnconfirmedActiveIdsByOwner(String ownerId) {
        return db.queryForList(
                "SELECT id FROM cp_resume_import WHERE owner_id=? AND deleted=FALSE AND status<>'CONFIRMED'",
                String.class, ownerId);
    }

    public List<String> findActiveIdsForResumeDeletion(String ownerId, String resumeId) {
        return db.queryForList(
                "SELECT id FROM cp_resume_import WHERE owner_id=? AND deleted=FALSE AND (resume_id=? OR status<>'CONFIRMED')",
                String.class, ownerId, resumeId);
    }

    public void insertUpload(String id, String ownerId, String resumeId, byte[] fileBytes, String createdAt, String expiresAt) {
        db.update(
                "INSERT INTO cp_resume_import(id,owner_id,resume_id,status,row_version,deleted,file_bytes,created_at,expires_at) "
                        + "VALUES(?,?,?,?,?,?,?,?,?)",
                id, ownerId, resumeId, "UPLOADED", 1L, false, fileBytes, createdAt, expiresAt);
    }

    public void markConfirmed(String id, String resumeId, String confirmedVersionId) {
        db.update(
                "UPDATE cp_resume_import SET status='CONFIRMED',row_version=row_version+1,resume_id=?,confirmed_version_id=?,"
                        + "file_bytes=NULL,content_json=NULL,sources_json=NULL,field_sources_json=NULL,"
                        + "safe_message=NULL,execution_id=NULL,deadline=NULL WHERE id=?",
                resumeId, confirmedVersionId, id);
    }

    public void eraseImport(String ownerId, String id) {
        db.update(
                "UPDATE cp_resume_import SET deleted=TRUE,row_version=row_version+1,file_bytes=NULL,content_json=NULL,"
                        + "sources_json=NULL,field_sources_json=NULL,safe_message=NULL,execution_id=NULL,"
                        + "deadline=NULL,confirmed_version_id=NULL WHERE id=? AND owner_id=?",
                id, ownerId);
    }

    public List<Map<String, Object>> findExpiredOrTimedOut(String nowIso) {
        return db.queryForList(
                "SELECT id,owner_id FROM cp_resume_import "
                        + "WHERE deleted=FALSE AND status<>'CONFIRMED' AND (expires_at<? OR (status='PARSING' AND deadline<?)) LIMIT 50",
                nowIso, nowIso);
    }

    public Optional<Map<String, Object>> findStateById(String id) {
        var rows = db.queryForList("SELECT status,expires_at,deadline,deleted FROM cp_resume_import WHERE id=?", id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public void markParsingTimedOut(String id, String safeMessage) {
        db.update(
                "UPDATE cp_resume_import SET status='FAILED',row_version=row_version+1,file_bytes=NULL,"
                        + "safe_message=?,execution_id=NULL,deadline=NULL WHERE id=?",
                safeMessage, id);
    }

    public List<Map<String, Object>> findUploadedPending(int limit) {
        return db.queryForList(
                "SELECT id,owner_id FROM cp_resume_import WHERE status='UPLOADED' AND deleted=FALSE ORDER BY created_at LIMIT " + limit);
    }

    public Optional<Map<String, Object>> findForClaim(String id, String ownerId) {
        var rows = db.queryForList(
                "SELECT status,deleted,expires_at,file_bytes FROM cp_resume_import WHERE id=? AND owner_id=?",
                id, ownerId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public void markParsing(String id, String executionId, String deadlineIso) {
        db.update(
                "UPDATE cp_resume_import SET status='PARSING',row_version=row_version+1,execution_id=?,deadline=? WHERE id=?",
                executionId, deadlineIso, id);
    }

    public Optional<Map<String, Object>> findForFinish(String id, String ownerId) {
        var rows = db.queryForList(
                "SELECT status,deleted,execution_id,deadline,expires_at FROM cp_resume_import WHERE id=? AND owner_id=?",
                id, ownerId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public void completeParsing(String id, String status, String contentJson, String sourcesJson,
                                String fieldSourcesJson, String safeMessage) {
        db.update(
                "UPDATE cp_resume_import SET status=?,row_version=row_version+1,file_bytes=NULL,content_json=?,"
                        + "sources_json=?,field_sources_json=?,safe_message=?,execution_id=NULL,deadline=NULL WHERE id=?",
                status, contentJson, sourcesJson, fieldSourcesJson, safeMessage, id);
    }

    public static byte[] extractBytes(Object value) {
        if (value instanceof byte[] bytes) return bytes;
        if (value instanceof Blob blob) {
            try {
                return blob.getBytes(1, (int) blob.length());
            } catch (SQLException failure) {
                throw new IllegalStateException("Cannot read private PDF storage", failure);
            } finally {
                try {
                    blob.free();
                } catch (SQLException ignored) {
                }
            }
        }
        throw new IllegalStateException("Missing PDF storage");
    }
}

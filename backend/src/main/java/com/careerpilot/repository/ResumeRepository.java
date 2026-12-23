package com.careerpilot.repository;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class ResumeRepository {
    private final JdbcTemplate db;

    public ResumeRepository(JdbcTemplate db) {
        this.db = db;
    }

    public List<Map<String, Object>> findActiveByOwner(String ownerId) {
        return db.queryForList(
                "SELECT id,current_version_id,row_version FROM cp_resume WHERE owner_id=? AND deleted=FALSE ORDER BY created_at,id",
                ownerId);
    }

    public Optional<Map<String, Object>> findByIdAndOwner(String id, String ownerId) {
        var rows = db.queryForList("SELECT id,owner_id,current_version_id,row_version,deleted,created_at FROM cp_resume WHERE id=? AND owner_id=?",
                id, ownerId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public List<Map<String, Object>> findVersionsByResumeId(String resumeId) {
        return db.queryForList(
                "SELECT id,resume_id,version_no,content_json,sources_json,created_at FROM cp_resume_version WHERE resume_id=? ORDER BY version_no",
                resumeId);
    }

    public Optional<Map<String, Object>> findVersionByIdAndResume(String versionId, String resumeId) {
        var rows = db.queryForList(
                "SELECT id,resume_id,version_no,content_json,sources_json,created_at FROM cp_resume_version WHERE id=? AND resume_id=?",
                versionId, resumeId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public Optional<Map<String, Object>> findVersionWithOwner(String versionId, String ownerId) {
        var rows = db.queryForList(
                "SELECT v.id,v.resume_id,v.version_no,v.content_json,v.sources_json,v.created_at,"
                        + "r.current_version_id,r.deleted "
                        + "FROM cp_resume_version v JOIN cp_resume r ON r.id=v.resume_id "
                        + "WHERE v.id=? AND r.owner_id=?",
                versionId, ownerId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public Optional<String> findResumeIdByVersionId(String versionId) {
        var rows = db.queryForList("SELECT resume_id FROM cp_resume_version WHERE id=?", String.class, versionId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public void insertResume(String id, String ownerId, String currentVersionId, long rowVersion, boolean deleted, String createdAt) {
        db.update("INSERT INTO cp_resume(id,owner_id,current_version_id,row_version,deleted,created_at) VALUES(?,?,?,?,?,?)",
                id, ownerId, currentVersionId, rowVersion, deleted, createdAt);
    }

    public void insertVersion(String id, String resumeId, int versionNo, String contentJson, String sourcesJson, String createdAt) {
        db.update("INSERT INTO cp_resume_version(id,resume_id,version_no,content_json,sources_json,created_at) VALUES(?,?,?,?,?,?)",
                id, resumeId, versionNo, contentJson, sourcesJson, createdAt);
    }

    public void updateCurrentVersion(String resumeId, String versionId) {
        db.update("UPDATE cp_resume SET current_version_id=?,row_version=row_version+1 WHERE id=?", versionId, resumeId);
    }

    public void deleteVersionsByResumeId(String resumeId) {
        db.update("DELETE FROM cp_resume_version WHERE resume_id=?", resumeId);
    }

    public void markResumeDeleted(String resumeId) {
        db.update("UPDATE cp_resume SET current_version_id=NULL,deleted=TRUE,row_version=row_version+1 WHERE id=?", resumeId);
    }

    public void insertDeletion(String id, String ownerId, String resumeId, String status, String createdAt) {
        db.update("INSERT INTO cp_deletion(id,owner_id,resume_id,status,created_at) VALUES(?,?,?,?,?)",
                id, ownerId, resumeId, status, createdAt);
    }

    public Optional<Map<String, Object>> findDeletionByIdAndOwner(String id, String ownerId) {
        var rows = db.queryForList("SELECT id,status FROM cp_deletion WHERE id=? AND owner_id=?", id, ownerId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }
}

package com.careerpilot.repository;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AnalysisRepository {
    private final JdbcTemplate db;

    public AnalysisRepository(JdbcTemplate db) {
        this.db = db;
    }

    // --- Consents ---
    public boolean hasConsent(String ownerId, String noticeVersion) {
        var rows = db.queryForList(
                "SELECT id FROM cp_analysis_consent WHERE owner_id=? AND notice_version=? LIMIT 1",
                String.class, ownerId, noticeVersion);
        return !rows.isEmpty();
    }

    public void insertConsent(String id, String ownerId, String noticeVersion, String consentedAt) {
        db.update("INSERT INTO cp_analysis_consent(id,owner_id,notice_version,consented_at) VALUES(?,?,?,?)",
                id, ownerId, noticeVersion, consentedAt);
    }

    // --- Direction Catalog Snapshots ---
    public Optional<Map<String, Object>> findCatalogById(String id) {
        var rows = db.queryForList(
                "SELECT id,catalog_version,entries_json,created_at FROM cp_direction_catalog_snapshot WHERE id=?", id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public Optional<Map<String, Object>> findLatestCatalog() {
        var rows = db.queryForList(
                "SELECT id,catalog_version,entries_json,created_at FROM cp_direction_catalog_snapshot ORDER BY created_at DESC,id DESC LIMIT 1");
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public void insertCatalog(String id, String version, String entriesJson, String createdAt) {
        db.update("INSERT INTO cp_direction_catalog_snapshot(id,catalog_version,entries_json,created_at) VALUES(?,?,?,?)",
                id, version, entriesJson, createdAt);
    }

    // --- Profile Head & Versions ---
    public Optional<Map<String, Object>> findProfileHead(String resumeVersionId, String ownerId) {
        var rows = db.queryForList(
                "SELECT resume_version_id,owner_id,current_confirmed_profile_version_id,row_version,updated_at "
                        + "FROM cp_profile_head WHERE resume_version_id=? AND owner_id=?",
                resumeVersionId, ownerId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public void insertProfileHead(String resumeVersionId, String ownerId, String confirmedProfileVersionId, long rowVersion, String updatedAt) {
        db.update("INSERT INTO cp_profile_head(resume_version_id,owner_id,current_confirmed_profile_version_id,row_version,updated_at) VALUES(?,?,?,?,?)",
                resumeVersionId, ownerId, confirmedProfileVersionId, rowVersion, updatedAt);
    }

    public int updateProfileHead(String resumeVersionId, String ownerId, String confirmedProfileVersionId,
                                 long expectedRowVersion, String updatedAt) {
        return db.update(
                "UPDATE cp_profile_head SET current_confirmed_profile_version_id=?,row_version=row_version+1,updated_at=? "
                        + "WHERE resume_version_id=? AND owner_id=? AND row_version=?",
                confirmedProfileVersionId, updatedAt, resumeVersionId, ownerId, expectedRowVersion);
    }

    public void insertProfileVersion(String id, String ownerId, String resumeVersionId, String previousVersionId,
                                     String status, String conclusionsJson, String preferencesJson,
                                     String unknownsJson, String sourcesJson, String confirmedAt, String createdAt) {
        db.update("INSERT INTO cp_profile_version(id,owner_id,resume_version_id,previous_version_id,status,"
                        + "conclusions_json,preferences_json,unknowns_json,sources_json,confirmed_at,created_at) "
                        + "VALUES(?,?,?,?,?,?,?,?,?,?,?)",
                id, ownerId, resumeVersionId, previousVersionId, status, conclusionsJson, preferencesJson,
                unknownsJson, sourcesJson, confirmedAt, createdAt);
    }

    public Optional<Map<String, Object>> findProfileVersion(String id, String ownerId) {
        var rows = db.queryForList(
                "SELECT id,owner_id,resume_version_id,previous_version_id,status,conclusions_json,preferences_json,"
                        + "unknowns_json,sources_json,confirmed_at,created_at "
                        + "FROM cp_profile_version WHERE id=? AND owner_id=?",
                id, ownerId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public Optional<Map<String, Object>> findLatestProfileForOwner(String ownerId) {
        var rows = db.queryForList(
                "SELECT id,owner_id,resume_version_id,previous_version_id,status,conclusions_json,preferences_json,"
                        + "unknowns_json,sources_json,confirmed_at,created_at "
                        + "FROM cp_profile_version WHERE owner_id=? ORDER BY created_at DESC,id DESC LIMIT 1",
                ownerId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    // --- Analysis Tasks ---
    public void insertTask(String id, String ownerId, String resumeId, String resumeVersionId, String taskType,
                           String status, String step, String inputProfileVersionId, String catalogSnapshotId,
                           String retryOfTaskId, String supplementSourcesJson, String now) {
        db.update("INSERT INTO cp_analysis_task(id,owner_id,resume_id,resume_version_id,task_type,status,step,"
                        + "row_version,input_profile_version_id,catalog_snapshot_id,clarification_rounds,"
                        + "retry_of_task_id,supplement_sources_json,created_at,updated_at) "
                        + "VALUES(?,?,?,?,?,?,?,1,?,?,0,?,?,?,?)",
                id, ownerId, resumeId, resumeVersionId, taskType, status, step,
                inputProfileVersionId, catalogSnapshotId, retryOfTaskId, supplementSourcesJson, now, now);
    }

    public Optional<Map<String, Object>> findTaskByIdAndOwner(String id, String ownerId) {
        var rows = db.queryForList("SELECT * FROM cp_analysis_task WHERE id=? AND owner_id=?", id, ownerId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public Optional<Map<String, Object>> findTaskById(String id) {
        var rows = db.queryForList("SELECT * FROM cp_analysis_task WHERE id=?", id);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public List<Map<String, Object>> findTasksByOwner(String ownerId, String resumeId) {
        if (resumeId != null && !resumeId.isBlank()) {
            return db.queryForList(
                    "SELECT * FROM cp_analysis_task WHERE owner_id=? AND resume_id=? ORDER BY created_at ASC,id ASC LIMIT 50",
                    ownerId, resumeId);
        }
        return db.queryForList(
                "SELECT * FROM cp_analysis_task WHERE owner_id=? ORDER BY created_at ASC,id ASC LIMIT 50",
                ownerId);
    }

    public List<Map<String, Object>> findQueuedTasks(int limit) {
        return db.queryForList(
                "SELECT id,owner_id FROM cp_analysis_task WHERE status='QUEUED' ORDER BY created_at ASC LIMIT " + limit);
    }

    public List<Map<String, Object>> findExpiredRunningTasks(String nowIso) {
        return db.queryForList(
                "SELECT id,owner_id FROM cp_analysis_task WHERE status='RUNNING' AND lease_expires_at<? LIMIT 20",
                nowIso);
    }

    public int claimTask(String id, String executionId, String leaseExpiresAt, String nowIso) {
        return db.update(
                "UPDATE cp_analysis_task SET status='RUNNING',execution_id=?,lease_expires_at=?,row_version=row_version+1,updated_at=? "
                        + "WHERE id=? AND status='QUEUED'",
                executionId, leaseExpiresAt, nowIso, id);
    }

    public int renewLease(String id, String executionId, String leaseExpiresAt, String nowIso) {
        return db.update(
                "UPDATE cp_analysis_task SET lease_expires_at=?,updated_at=? "
                        + "WHERE id=? AND status='RUNNING' AND execution_id=?",
                leaseExpiresAt, nowIso, id, executionId);
    }

    public void requeueOrFailExpired(String id, String nowIso, String safeMessage) {
        db.update(
                "UPDATE cp_analysis_task SET status='FAILED',failure_code='EXECUTION_EXPIRED',safe_message=?,"
                        + "execution_id=NULL,lease_expires_at=NULL,row_version=row_version+1,updated_at=? "
                        + "WHERE id=? AND status='RUNNING'",
                safeMessage, nowIso, id);
    }

    public void updateTaskWaitingInput(String id, String clarificationRoundId, int rounds, String nowIso) {
        db.update(
                "UPDATE cp_analysis_task SET status='WAITING_INPUT',step='WAIT_CLARIFICATION',clarification_round_id=?,"
                        + "clarification_rounds=?,execution_id=NULL,lease_expires_at=NULL,row_version=row_version+1,updated_at=? "
                        + "WHERE id=?",
                clarificationRoundId, rounds, nowIso, id);
    }

    public void updateTaskWaitingConfirmation(String id, String draftProfileVersionId, String nowIso) {
        db.update(
                "UPDATE cp_analysis_task SET status='WAITING_CONFIRMATION',step='WAIT_PROFILE_CONFIRMATION',"
                        + "draft_profile_version_id=?,execution_id=NULL,lease_expires_at=NULL,row_version=row_version+1,updated_at=? "
                        + "WHERE id=?",
                draftProfileVersionId, nowIso, id);
    }

    public void updateTaskDraftProfile(String id, String draftProfileVersionId, String nowIso) {
        db.update(
                "UPDATE cp_analysis_task SET draft_profile_version_id=?,row_version=row_version+1,updated_at=? WHERE id=?",
                draftProfileVersionId, nowIso, id);
    }

    public void resumeTaskAfterClarification(String id, String supplementSourcesJson, String nowIso) {
        db.update(
                "UPDATE cp_analysis_task SET status='QUEUED',step='BUILD_PROFILE',clarification_round_id=NULL,"
                        + "supplement_sources_json=?,row_version=row_version+1,updated_at=? WHERE id=?",
                supplementSourcesJson, nowIso, id);
    }

    public void resumeTaskForDirections(String id, String confirmedProfileVersionId, String catalogSnapshotId, String nowIso) {
        db.update(
                "UPDATE cp_analysis_task SET status='QUEUED',step='LOAD_CATALOG',input_profile_version_id=?,"
                        + "catalog_snapshot_id=?,row_version=row_version+1,updated_at=? WHERE id=?",
                confirmedProfileVersionId, catalogSnapshotId, nowIso, id);
    }

    public void markTaskSucceeded(String id, String recommendationId, String nowIso) {
        db.update(
                "UPDATE cp_analysis_task SET status='SUCCEEDED',step='COMPLETE',recommendation_id=?,"
                        + "execution_id=NULL,lease_expires_at=NULL,row_version=row_version+1,updated_at=? WHERE id=?",
                recommendationId, nowIso, id);
    }

    public void markTaskFailed(String id, String failureCode, String safeMessage, String nowIso) {
        db.update(
                "UPDATE cp_analysis_task SET status='FAILED',failure_code=?,safe_message=?,"
                        + "execution_id=NULL,lease_expires_at=NULL,row_version=row_version+1,updated_at=? WHERE id=?",
                failureCode, safeMessage, nowIso, id);
    }

    public void markTaskCancelled(String id, String nowIso) {
        db.update(
                "UPDATE cp_analysis_task SET status='CANCELLED',execution_id=NULL,lease_expires_at=NULL,"
                        + "row_version=row_version+1,updated_at=? WHERE id=?",
                nowIso, id);
    }

    // --- Clarification Rounds ---
    public void insertClarificationRound(String id, String taskId, String ownerId, int roundNo, String questionsJson, String nowIso) {
        db.update("INSERT INTO cp_clarification_round(id,task_id,owner_id,round_no,questions_json,status,created_at) VALUES(?,?,?,?,?,'OPEN',?)",
                id, taskId, ownerId, roundNo, questionsJson, nowIso);
    }

    public Optional<Map<String, Object>> findClarificationRound(String roundId, String taskId, String ownerId) {
        var rows = db.queryForList(
                "SELECT * FROM cp_clarification_round WHERE id=? AND task_id=? AND owner_id=?",
                roundId, taskId, ownerId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public void answerClarificationRound(String roundId, String answersJson, String nowIso) {
        db.update("UPDATE cp_clarification_round SET answers_json=?,status='ANSWERED',answered_at=? WHERE id=?",
                answersJson, nowIso, roundId);
    }

    // --- Recommendations & Selections ---
    public void insertRecommendation(String id, String ownerId, String taskId, String profileVersionId,
                                     String catalogSnapshotId, String candidatesJson, String emptyReason,
                                     String disclaimer, String createdAt) {
        db.update("INSERT INTO cp_recommendation(id,owner_id,task_id,profile_version_id,catalog_snapshot_id,"
                        + "candidates_json,empty_reason,disclaimer,created_at) VALUES(?,?,?,?,?,?,?,?,?)",
                id, ownerId, taskId, profileVersionId, catalogSnapshotId, candidatesJson, emptyReason, disclaimer, createdAt);
    }

    public Optional<Map<String, Object>> findRecommendation(String id, String ownerId) {
        var rows = db.queryForList("SELECT * FROM cp_recommendation WHERE id=? AND owner_id=?", id, ownerId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public Optional<Map<String, Object>> findLatestRecommendationByOwner(String ownerId) {
        var rows = db.queryForList(
                "SELECT * FROM cp_recommendation WHERE owner_id=? ORDER BY created_at DESC,id DESC LIMIT 1", ownerId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public void insertSelection(String id, String ownerId, String profileVersionId, String catalogSnapshotId,
                                String recommendationId, String decision, String selectedIdsJson, String createdAt) {
        db.update("INSERT INTO cp_direction_selection(id,owner_id,profile_version_id,catalog_snapshot_id,"
                        + "recommendation_id,decision,selected_direction_ids_json,created_at) VALUES(?,?,?,?,?,?,?,?)",
                id, ownerId, profileVersionId, catalogSnapshotId, recommendationId, decision, selectedIdsJson, createdAt);
    }

    public List<Map<String, Object>> findSelectionsByOwner(String ownerId) {
        return db.queryForList(
                "SELECT * FROM cp_direction_selection WHERE owner_id=? ORDER BY created_at DESC,id DESC LIMIT 50", ownerId);
    }

    // --- Task Events (idempotent callbacks from Python AI) ---
    public Optional<Map<String, Object>> findTaskEvent(String eventId) {
        var rows = db.queryForList("SELECT * FROM cp_task_event WHERE event_id=?", eventId);
        return rows.isEmpty() ? Optional.empty() : Optional.of(rows.getFirst());
    }

    public void insertTaskEvent(String eventId, String taskId, String executionId, String step,
                                String eventType, String payloadHash, String createdAt) {
        db.update("INSERT INTO cp_task_event(event_id,task_id,execution_id,step,event_type,payload_hash,created_at) "
                        + "VALUES(?,?,?,?,?,?,?)",
                eventId, taskId, executionId, step, eventType, payloadHash, createdAt);
    }

    // --- Cascade delete for user privacy ---
    public void deleteAllByOwner(String ownerId) {
        db.update("DELETE FROM cp_task_event WHERE task_id IN (SELECT id FROM cp_analysis_task WHERE owner_id=?)", ownerId);
        db.update("DELETE FROM cp_direction_selection WHERE owner_id=?", ownerId);
        db.update("DELETE FROM cp_recommendation WHERE owner_id=?", ownerId);
        db.update("DELETE FROM cp_clarification_round WHERE owner_id=?", ownerId);
        db.update("DELETE FROM cp_analysis_task WHERE owner_id=?", ownerId);
        db.update("DELETE FROM cp_profile_version WHERE owner_id=?", ownerId);
        db.update("DELETE FROM cp_profile_head WHERE owner_id=?", ownerId);
    }
}

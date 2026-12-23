package com.careerpilot.service;

import com.careerpilot.common.ApiException;
import com.careerpilot.common.JsonCodec;
import com.careerpilot.repository.AnalysisRepository;
import com.careerpilot.repository.ResumeRepository;
import java.time.Instant;
import java.util.*;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;

@Service
public class AnalysisService {
    public static final String NOTICE_VERSION = "2026-12-v1";
    public static final String DEFAULT_DISCLAIMER =
            "职业方向建议仅基于当前已确认简历与补充证据生成，用于探索参考，不构成录用保证或职业定论。";

    private final AnalysisRepository analysis;
    private final ResumeRepository resumes;
    private final ResumeService resumeService;
    private final IdempotencyService idempotency;
    private final ModelConfigService modelConfigs;
    private final JsonCodec json;
    private final String aiServiceBaseUrl;

    public AnalysisService(
            AnalysisRepository analysis,
            ResumeRepository resumes,
            ResumeService resumeService,
            IdempotencyService idempotency,
            ModelConfigService modelConfigs,
            JsonCodec json,
            @Value("${careerpilot.ai-service.base-url:}") String aiServiceBaseUrl) {
        this.analysis = analysis;
        this.resumes = resumes;
        this.resumeService = resumeService;
        this.idempotency = idempotency;
        this.modelConfigs = modelConfigs;
        this.json = json;
        this.aiServiceBaseUrl = aiServiceBaseUrl == null ? "" : aiServiceBaseUrl.trim();
    }

    public boolean isAnalysisEnabled() {
        return !aiServiceBaseUrl.isEmpty();
    }

    private void requireAnalysisEnabled() {
        if (!isAnalysisEnabled()) {
            throw new ApiException(501, "CAPABILITY_NOT_IMPLEMENTED", "尚未配置 Python AI 模型服务地址，不会返回模拟成功。");
        }
    }

    public Map<String, Object> notice() {
        return Map.of(
                "version", NOTICE_VERSION,
                "purpose", "仅用于提取结构化能力证据、识别缺项并生成可解释的职业方向探索建议。",
                "provider", "CareerPilot Python AI 模型服务（若已启用自定义 OpenAI 兼容模型则转发至已配置的模型端点，发送前剥离邮箱与电话）。",
                "retention", "任务、画像与推荐记录保存在您的独立账户中，可随时通过“资料与隐私”一键清除。"
        );
    }

    @Transactional
    public Map<String, Object> consent(String owner, String key, JsonNode payload) {
        resumeService.ownerLock(owner);
        String noticeVersion = payload == null ? "" : payload.path("noticeVersion").asString("").trim();
        if (!NOTICE_VERSION.equals(noticeVersion)) {
            throw new ApiException(422, "VALIDATION_ERROR", "分析告知版本已更新，请重新核对。");
        }
        String previous = idempotency.replay(owner, "analysis-consent", key, payload);
        if (previous != null) return Map.of("id", previous, "noticeVersion", noticeVersion);
        String id = UUID.randomUUID().toString();
        analysis.insertConsent(id, owner, noticeVersion, Instant.now().toString());
        idempotency.remember(owner, "analysis-consent", key, payload, id);
        return Map.of("id", id, "noticeVersion", noticeVersion);
    }

    @Transactional
    public Map<String, Object> createTask(String owner, String key, JsonNode payload) {
        requireAnalysisEnabled();
        resumeService.ownerLock(owner);
        if (!analysis.hasConsent(owner, NOTICE_VERSION)) {
            throw new ApiException(422, "CONSENT_REQUIRED", "请先阅读并同意分析告知。");
        }
        String type = payload == null ? "" : payload.path("type").asString("");
        if (!Set.of("FULL_ANALYSIS", "DIRECTION_ONLY").contains(type)) {
            throw new ApiException(422, "VALIDATION_ERROR", "任务类型仅支持 FULL_ANALYSIS 或 DIRECTION_ONLY。");
        }
        String resumeVersionId = payload.path("resumeVersionId").asString("").trim();
        var versionRow = resumes.findVersionWithOwner(resumeVersionId, owner)
                .orElseThrow(() -> new ApiException(404, "NOT_FOUND", "简历版本不存在。"));
        if (Boolean.TRUE.equals(versionRow.get("deleted"))) {
            throw new ApiException(410, "RESOURCE_DELETED", "简历已删除。");
        }
        if (!resumeVersionId.equals(versionRow.get("current_version_id"))) {
            throw new ApiException(409, "STALE_INPUT", "简历已更新，请基于当前版本发起分析。");
        }
        String operation = "analysis-create:" + type + ":" + resumeVersionId;
        String previous = idempotency.replay(owner, operation, key, payload);
        if (previous != null) return getTask(owner, previous);

        String profileVersionId = null;
        String catalogSnapshotId = null;
        String step = "READ_EVIDENCE";
        if ("DIRECTION_ONLY".equals(type)) {
            profileVersionId = payload.path("profileVersionId").asString("").trim();
            var profile = analysis.findProfileVersion(profileVersionId, owner)
                    .orElseThrow(() -> new ApiException(404, "NOT_FOUND", "画像版本不存在。"));
            if (!"CONFIRMED".equals(profile.get("status")) || !resumeVersionId.equals(profile.get("resume_version_id"))) {
                throw new ApiException(409, "STALE_INPUT", "仅支持基于当前简历版本的已确认画像重新推荐方向。");
            }
            var head = analysis.findProfileHead(resumeVersionId, owner)
                    .orElseThrow(() -> new ApiException(409, "STALE_INPUT", "请先确认画像。"));
            if (!profileVersionId.equals(head.get("current_confirmed_profile_version_id"))) {
                throw new ApiException(409, "STALE_INPUT", "画像已有更新版本，请使用当前已确认画像。");
            }
            catalogSnapshotId = ensureDefaultCatalogId();
            step = "LOAD_CATALOG";
        }

        String taskId = UUID.randomUUID().toString();
        String now = Instant.now().toString();
        analysis.insertTask(taskId, owner, (String) versionRow.get("resume_id"), resumeVersionId, type,
                "QUEUED", step, profileVersionId, catalogSnapshotId, null, "[]", now);
        idempotency.remember(owner, operation, key, payload, taskId);
        return getTask(owner, taskId);
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listTasks(String owner, String resumeId) {
        if (resumeId != null && !resumeId.isBlank()) {
            resumeService.detail(owner, resumeId);
        }
        String currentVersionId = currentResumeVersionId(owner);
        return analysis.findTasksByOwner(owner, resumeId).stream()
                .map(row -> taskView(row, currentVersionId))
                .toList();
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getTask(String owner, String taskId) {
        var row = analysis.findTaskByIdAndOwner(taskId, owner)
                .orElseThrow(() -> new ApiException(404, "NOT_FOUND", "分析任务不存在。"));
        return taskView(row, currentResumeVersionId(owner));
    }

    @Transactional
    public Map<String, Object> cancelTask(String owner, String taskId, String key, JsonNode payload) {
        resumeService.ownerLock(owner);
        var row = analysis.findTaskByIdAndOwner(taskId, owner)
                .orElseThrow(() -> new ApiException(404, "NOT_FOUND", "分析任务不存在。"));
        String operation = "analysis-cancel:" + taskId;
        String previous = idempotency.replay(owner, operation, key, payload == null ? json.read("{}") : payload);
        if (previous != null) return getTask(owner, previous);
        verifyTaskRowVersion(row, payload);
        String status = (String) row.get("status");
        if (Set.of("SUCCEEDED", "FAILED", "CANCELLED").contains(status)) {
            throw new ApiException(409, "INVALID_TASK_STATE", "任务已进入终态，无法取消。");
        }
        analysis.markTaskCancelled(taskId, Instant.now().toString());
        idempotency.remember(owner, operation, key, payload == null ? json.read("{}") : payload, taskId);
        return getTask(owner, taskId);
    }

    @Transactional
    public Map<String, Object> retryTask(String owner, String taskId, String key, JsonNode payload) {
        requireAnalysisEnabled();
        resumeService.ownerLock(owner);
        var failed = analysis.findTaskByIdAndOwner(taskId, owner)
                .orElseThrow(() -> new ApiException(404, "NOT_FOUND", "分析任务不存在。"));
        String operation = "analysis-retry:" + taskId;
        JsonNode body = payload == null ? json.read("{}") : payload;
        String previous = idempotency.replay(owner, operation, key, body);
        if (previous != null) return getTask(owner, previous);
        if (!"FAILED".equals(failed.get("status"))) {
            throw new ApiException(409, "INVALID_TASK_STATE", "仅失败任务支持手动重试。");
        }
        String resumeVersionId = (String) failed.get("resume_version_id");
        if (!resumeVersionId.equals(currentResumeVersionId(owner))) {
            throw new ApiException(409, "STALE_INPUT", "简历已更新，请基于当前版本重新发起分析。");
        }
        String newTaskId = UUID.randomUUID().toString();
        String now = Instant.now().toString();
        String inputProfileId = (String) failed.get("input_profile_version_id");
        if (inputProfileId != null) {
            String catalogId = (String) failed.get("catalog_snapshot_id");
            if (catalogId == null) catalogId = ensureDefaultCatalogId();
            analysis.insertTask(newTaskId, owner, (String) failed.get("resume_id"), resumeVersionId,
                    "DIRECTION_ONLY", "QUEUED", "LOAD_CATALOG", inputProfileId, catalogId,
                    taskId, "[]", now);
        } else {
            analysis.insertTask(newTaskId, owner, (String) failed.get("resume_id"), resumeVersionId,
                    "FULL_ANALYSIS", "QUEUED", "READ_EVIDENCE", null, null,
                    taskId, (String) failed.get("supplement_sources_json"), now);
        }
        idempotency.remember(owner, operation, key, body, newTaskId);
        return getTask(owner, newTaskId);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getClarification(String owner, String taskId, String roundId) {
        var row = analysis.findClarificationRound(roundId, taskId, owner)
                .orElseThrow(() -> new ApiException(404, "NOT_FOUND", "澄清轮次不存在。"));
        return Map.of(
                "id", row.get("id"),
                "taskId", row.get("task_id"),
                "questions", json.read((String) row.get("questions_json"))
        );
    }

    @Transactional
    public Map<String, Object> submitClarificationAnswers(String owner, String taskId, String roundId,
                                                          String key, JsonNode payload) {
        resumeService.ownerLock(owner);
        var task = analysis.findTaskByIdAndOwner(taskId, owner)
                .orElseThrow(() -> new ApiException(404, "NOT_FOUND", "分析任务不存在。"));
        String operation = "analysis-answer:" + taskId + ":" + roundId;
        String previous = idempotency.replay(owner, operation, key, payload);
        if (previous != null) return getTask(owner, previous);
        if (!"WAITING_INPUT".equals(task.get("status")) || !roundId.equals(task.get("clarification_round_id"))) {
            throw new ApiException(409, "CLARIFICATION_CONFLICT", "当前澄清轮次已结束或任务状态已变化。");
        }
        if (!task.get("resume_version_id").equals(currentResumeVersionId(owner))) {
            throw new ApiException(409, "STALE_INPUT", "简历已更新，不能继续旧任务，请重新分析。");
        }
        verifyTaskRowVersion(task, payload);
        var round = analysis.findClarificationRound(roundId, taskId, owner)
                .orElseThrow(() -> new ApiException(404, "NOT_FOUND", "澄清轮次不存在。"));
        JsonNode answers = payload.path("answers");
        if (!answers.isArray() || answers.isEmpty()) {
            throw new ApiException(422, "VALIDATION_ERROR", "请提交有效的补充回答。");
        }
        var questionMap = new LinkedHashMap<String, String>();
        for (JsonNode q : json.read((String) round.get("questions_json"))) {
            questionMap.put(q.path("id").asString(), q.path("target").asString());
        }
        var supplements = new ArrayList<Map<String, Object>>();
        for (JsonNode existing : json.read((String) task.get("supplement_sources_json"))) {
            supplements.add(json.mapper().convertValue(existing, Map.class));
        }
        for (JsonNode answer : answers) {
            String qid = answer.path("questionId").asString("");
            String status = answer.path("answerStatus").asString("");
            String text = answer.path("answerText").asString("").trim();
            if (!questionMap.containsKey(qid) || !Set.of("ANSWERED", "UNKNOWN").contains(status)) {
                throw new ApiException(422, "VALIDATION_ERROR", "回答字段不合法。");
            }
            if (text.length() > 4000) throw new ApiException(422, "VALIDATION_ERROR", "回答长度不能超过 4000 字。");
            String rendered = "UNKNOWN".equals(status) || text.isEmpty()
                    ? questionMap.get(qid) + "：用户暂未补充（保留未知）"
                    : questionMap.get(qid) + "：" + text;
            supplements.add(Map.of(
                    "id", UUID.randomUUID().toString(),
                    "originType", "CLARIFICATION",
                    "text", rendered,
                    "locator", "澄清回答 · 第 " + round.get("round_no") + " 轮",
                    "derivedFromSourceIds", List.of()
            ));
        }
        String now = Instant.now().toString();
        analysis.answerClarificationRound(roundId, json.write(answers), now);
        analysis.resumeTaskAfterClarification(taskId, json.write(supplements), now);
        idempotency.remember(owner, operation, key, payload, taskId);
        return getTask(owner, taskId);
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getProfile(String owner, String profileVersionId) {
        var row = analysis.findProfileVersion(profileVersionId, owner)
                .orElseThrow(() -> new ApiException(404, "NOT_FOUND", "画像不存在。"));
        return profileView(owner, row, currentResumeVersionId(owner));
    }

    @Transactional
    public Map<String, Object> reviseProfile(String owner, String profileVersionId, String key, JsonNode payload) {
        resumeService.ownerLock(owner);
        var current = analysis.findProfileVersion(profileVersionId, owner)
                .orElseThrow(() -> new ApiException(404, "NOT_FOUND", "画像不存在。"));
        String operation = "profile-revise:" + profileVersionId;
        String previous = idempotency.replay(owner, operation, key, payload);
        if (previous != null) return getProfile(owner, previous);
        String resumeVersionId = (String) current.get("resume_version_id");
        if (!resumeVersionId.equals(currentResumeVersionId(owner))) {
            throw new ApiException(409, "STALE_INPUT", "画像对应旧简历版本，请基于当前简历重新分析。");
        }
        var head = ensureProfileHead(owner, resumeVersionId);
        long headRowVersion = ((Number) head.get("row_version")).longValue();
        if (payload.path("expectedProfileHeadRowVersion").isIntegralNumber()
                && payload.path("expectedProfileHeadRowVersion").asLong() != headRowVersion) {
            throw new ApiException(409, "VERSION_CONFLICT", "画像基线已变化，请刷新核对。");
        }

        var existingConclusions = new LinkedHashMap<String, Map<String, Object>>();
        for (JsonNode node : json.read((String) current.get("conclusions_json"))) {
            @SuppressWarnings("unchecked")
            Map<String, Object> map = new LinkedHashMap<>(json.mapper().convertValue(node, Map.class));
            existingConclusions.put(node.path("id").asString(), map);
        }
        var sources = new ArrayList<Map<String, Object>>();
        for (JsonNode s : json.read((String) current.get("sources_json"))) {
            @SuppressWarnings("unchecked")
            Map<String, Object> map = json.mapper().convertValue(s, Map.class);
            sources.add(map);
        }

        var updatedConclusions = new ArrayList<Map<String, Object>>();
        for (JsonNode item : payload.path("conclusions")) {
            String cid = item.path("id").asString("");
            var base = existingConclusions.get(cid);
            if (base == null) continue;
            String state = item.path("userConfirmation").asString("PENDING");
            if (!Set.of("PENDING", "CONFIRMED", "REJECTED").contains(state)) {
                throw new ApiException(422, "VALIDATION_ERROR", "结论确认状态不合法。");
            }
            String statement = item.path("statement").asString((String) base.get("statement")).trim();
            if (statement.isEmpty() || statement.length() > 4000) {
                throw new ApiException(422, "VALIDATION_ERROR", "结论内容不能为空且不超过 4000 字。");
            }
            if (!statement.equals(base.get("statement"))) {
                String correctionId = UUID.randomUUID().toString();
                sources.add(Map.of(
                        "id", correctionId,
                        "originType", "USER_CORRECTION",
                        "text", statement,
                        "locator", "用户画像纠正",
                        "derivedFromSourceIds", base.getOrDefault("evidenceRefs", List.of())
                ));
                base.put("statement", statement);
                base.put("isInference", false);
                base.put("sourceTypes", List.of("USER_CORRECTION"));
                var refs = new ArrayList<String>();
                if (base.get("evidenceRefs") instanceof List<?> oldRefs) {
                    oldRefs.forEach(r -> refs.add(String.valueOf(r)));
                }
                refs.add(correctionId);
                base.put("evidenceRefs", refs);
            }
            base.put("userConfirmation", state);
            updatedConclusions.add(base);
        }

        JsonNode prefsNode = payload.path("preferences");
        var interests = new ArrayList<String>();
        if (prefsNode.path("interests").isArray()) {
            for (JsonNode item : prefsNode.path("interests")) {
                if (item.isString() && !item.asString().isBlank()) interests.add(item.asString().trim());
            }
        }
        var prefs = new LinkedHashMap<String, Object>();
        prefs.put("interests", interests);
        prefs.put("locationPreference", prefsNode.path("locationPreference").isString() && !prefsNode.path("locationPreference").asString().isBlank()
                ? prefsNode.path("locationPreference").asString().trim() : null);
        prefs.put("jobIntent", prefsNode.path("jobIntent").isString() && !prefsNode.path("jobIntent").asString().isBlank()
                ? prefsNode.path("jobIntent").asString().trim() : null);

        String newVersionId = UUID.randomUUID().toString();
        String now = Instant.now().toString();
        analysis.insertProfileVersion(newVersionId, owner, resumeVersionId, profileVersionId, "DRAFT",
                json.write(updatedConclusions), json.write(prefs), (String) current.get("unknowns_json"),
                json.write(sources), null, now);

        String taskId = payload.path("taskId").asString("").trim();
        if (!taskId.isEmpty()) {
            var task = analysis.findTaskByIdAndOwner(taskId, owner)
                    .orElseThrow(() -> new ApiException(404, "NOT_FOUND", "关联任务不存在。"));
            if ("WAITING_CONFIRMATION".equals(task.get("status"))) {
                verifyTaskRowVersion(task, payload);
                analysis.updateTaskDraftProfile(taskId, newVersionId, now);
            }
        }

        idempotency.remember(owner, operation, key, payload, newVersionId);
        return getProfile(owner, newVersionId);
    }

    @Transactional
    public Map<String, Object> confirmProfile(String owner, String profileVersionId, String key, JsonNode payload) {
        resumeService.ownerLock(owner);
        var draft = analysis.findProfileVersion(profileVersionId, owner)
                .orElseThrow(() -> new ApiException(404, "NOT_FOUND", "画像不存在。"));
        String operation = "profile-confirm:" + profileVersionId;
        String previous = idempotency.replay(owner, operation, key, payload);
        if (previous != null) return getProfile(owner, previous);
        String resumeVersionId = (String) draft.get("resume_version_id");
        if (!resumeVersionId.equals(currentResumeVersionId(owner))) {
            throw new ApiException(409, "STALE_INPUT", "画像对应旧简历版本，不能确认。");
        }
        var head = ensureProfileHead(owner, resumeVersionId);
        long headVersion = ((Number) head.get("row_version")).longValue();
        if (!payload.path("expectedProfileHeadRowVersion").isIntegralNumber()
                || payload.path("expectedProfileHeadRowVersion").asLong() != headVersion) {
            throw new ApiException(409, "VERSION_CONFLICT", "画像头版本已变化，请刷新核对。");
        }
        for (JsonNode claim : json.read((String) draft.get("conclusions_json"))) {
            if ("PENDING".equals(claim.path("userConfirmation").asString())) {
                throw new ApiException(422, "VALIDATION_ERROR", "请逐条认可或拒绝全部结论后再确认画像。");
            }
        }

        String confirmedId = UUID.randomUUID().toString();
        String now = Instant.now().toString();
        analysis.insertProfileVersion(confirmedId, owner, resumeVersionId, profileVersionId, "CONFIRMED",
                (String) draft.get("conclusions_json"), (String) draft.get("preferences_json"),
                (String) draft.get("unknowns_json"), (String) draft.get("sources_json"), now, now);
        int updated = analysis.updateProfileHead(resumeVersionId, owner, confirmedId, headVersion, now);
        if (updated != 1) throw new ApiException(409, "VERSION_CONFLICT", "画像确认发生并发冲突，请重试。");

        String taskId = payload.path("taskId").asString("").trim();
        if (!taskId.isEmpty()) {
            var task = analysis.findTaskByIdAndOwner(taskId, owner)
                    .orElseThrow(() -> new ApiException(404, "NOT_FOUND", "关联任务不存在。"));
            if ("WAITING_CONFIRMATION".equals(task.get("status"))) {
                verifyTaskRowVersion(task, payload);
                analysis.resumeTaskForDirections(taskId, confirmedId, ensureDefaultCatalogId(), now);
            }
        }

        idempotency.remember(owner, operation, key, payload, confirmedId);
        return getProfile(owner, confirmedId);
    }

    @Transactional
    public Map<String, Object> getCatalog(String catalogSnapshotId) {
        Map<String, Object> row;
        if (catalogSnapshotId != null && !catalogSnapshotId.isBlank()) {
            row = analysis.findCatalogById(catalogSnapshotId)
                    .orElseThrow(() -> new ApiException(404, "NOT_FOUND", "方向目录快照不存在。"));
        } else {
            String id = ensureDefaultCatalogId();
            row = analysis.findCatalogById(id).orElseThrow();
        }
        return Map.of("id", row.get("id"), "entries", json.read((String) row.get("entries_json")));
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getRecommendation(String owner, String recommendationId) {
        var row = analysis.findRecommendation(recommendationId, owner)
                .orElseThrow(() -> new ApiException(404, "NOT_FOUND", "方向建议不存在。"));
        return recommendationView(owner, row, currentResumeVersionId(owner));
    }

    @Transactional
    public Map<String, Object> createSelection(String owner, String key, JsonNode payload) {
        resumeService.ownerLock(owner);
        String operation = "selection-create";
        String previous = idempotency.replay(owner, operation, key, payload);
        if (previous != null) {
            return analysis.findSelectionsByOwner(owner).stream()
                    .filter(r -> previous.equals(r.get("id")))
                    .findFirst().map(this::selectionView)
                    .orElseThrow(() -> new ApiException(404, "NOT_FOUND", "选择记录不存在。"));
        }
        String profileVersionId = payload.path("profileVersionId").asString("");
        String catalogSnapshotId = payload.path("catalogSnapshotId").asString("");
        String recommendationId = payload.path("recommendationId").isString() ? payload.path("recommendationId").asString() : null;
        String decision = payload.path("decision").asString("");
        if (!Set.of("SELECTED", "DECLINED", "DEFERRED").contains(decision)) {
            throw new ApiException(422, "VALIDATION_ERROR", "方向决策仅支持 SELECTED、DECLINED 或 DEFERRED。");
        }
        var profile = analysis.findProfileVersion(profileVersionId, owner)
                .orElseThrow(() -> new ApiException(404, "NOT_FOUND", "画像不存在。"));
        if (!"CONFIRMED".equals(profile.get("status"))
                || !profile.get("resume_version_id").equals(currentResumeVersionId(owner))) {
            throw new ApiException(409, "STALE_INPUT", "画像已过期或未确认，不能保存当前选择。");
        }
        var catalog = analysis.findCatalogById(catalogSnapshotId)
                .orElseThrow(() -> new ApiException(404, "NOT_FOUND", "目录快照不存在。"));
        Set<String> validDirectionIds = new HashSet<>();
        for (JsonNode entry : json.read((String) catalog.get("entries_json"))) {
            validDirectionIds.add(entry.path("directionId").asString());
        }
        var selectedIds = new ArrayList<String>();
        if ("SELECTED".equals(decision)) {
            if (!payload.path("selectedDirectionIds").isArray() || payload.path("selectedDirectionIds").isEmpty()) {
                throw new ApiException(422, "VALIDATION_ERROR", "选择感兴趣方向时至少勾选一个方向。");
            }
            for (JsonNode idNode : payload.path("selectedDirectionIds")) {
                String dirId = idNode.asString("");
                if (!validDirectionIds.contains(dirId)) {
                    throw new ApiException(422, "VALIDATION_ERROR", "所选方向不在当前目录快照中。");
                }
                if (!selectedIds.contains(dirId)) selectedIds.add(dirId);
            }
        }
        String id = UUID.randomUUID().toString();
        String now = Instant.now().toString();
        analysis.insertSelection(id, owner, profileVersionId, catalogSnapshotId, recommendationId,
                decision, json.write(selectedIds), now);
        idempotency.remember(owner, operation, key, payload, id);
        return Map.of(
                "id", id,
                "profileVersionId", profileVersionId,
                "catalogSnapshotId", catalogSnapshotId,
                "recommendationId", recommendationId == null ? "" : recommendationId,
                "decision", decision,
                "selectedDirectionIds", selectedIds
        );
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> listSelections(String owner) {
        return analysis.findSelectionsByOwner(owner).stream().map(this::selectionView).toList();
    }

    // ================= Internal AI Protocol Methods =================

    @Transactional(readOnly = true)
    public Map<String, Object> getEvidenceForAi(String taskId, String executionId) {
        var task = requireActiveExecution(taskId, executionId);
        String owner = (String) task.get("owner_id");
        String resumeVersionId = (String) task.get("resume_version_id");
        var versionRow = resumes.findVersionWithOwner(resumeVersionId, owner)
                .orElseThrow(() -> new ApiException(410, "RESOURCE_DELETED", "简历版本已删除。"));
        if (Boolean.TRUE.equals(versionRow.get("deleted"))) {
            throw new ApiException(410, "RESOURCE_DELETED", "简历已删除。");
        }
        JsonNode content = json.read((String) versionRow.get("content_json"));
        // Redact PII (contact email & phone) before sending to AI service.
        Map<String, Object> sanitizedContent = json.mapper().convertValue(content, Map.class);
        if (sanitizedContent.get("basic") instanceof Map<?, ?> basicMap) {
            @SuppressWarnings("unchecked")
            Map<String, Object> copyBasic = new LinkedHashMap<>((Map<String, Object>) basicMap);
            copyBasic.put("contact", Map.of());
            sanitizedContent.put("basic", copyBasic);
        }
        var evidenceList = new ArrayList<Object>();
        for (JsonNode src : json.read((String) versionRow.get("sources_json"))) {
            evidenceList.add(json.mapper().convertValue(src, Map.class));
        }
        for (JsonNode sup : json.read((String) task.get("supplement_sources_json"))) {
            evidenceList.add(json.mapper().convertValue(sup, Map.class));
        }
        var out = new LinkedHashMap<String, Object>();
        out.put("taskId", taskId);
        out.put("executionId", executionId);
        out.put("step", task.get("step"));
        out.put("clarificationRounds", task.get("clarification_rounds"));
        out.put("resumeContent", sanitizedContent);
        out.put("sources", evidenceList);
        String inputProfileId = (String) task.get("input_profile_version_id");
        if (inputProfileId != null) {
            analysis.findProfileVersion(inputProfileId, owner).ifPresent(p -> {
                var prof = new LinkedHashMap<String, Object>();
                prof.put("id", p.get("id"));
                prof.put("conclusions", json.read((String) p.get("conclusions_json")));
                prof.put("preferences", json.read((String) p.get("preferences_json")));
                prof.put("unknowns", json.read((String) p.get("unknowns_json")));
                out.put("confirmedProfile", prof);
            });
        }
        return out;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getCatalogForAi(String taskId, String executionId) {
        var task = requireActiveExecution(taskId, executionId);
        String catalogId = (String) task.get("catalog_snapshot_id");
        if (catalogId == null) {
            throw new ApiException(409, "INVALID_TASK_STATE", "当前任务尚未进入方向推荐步骤，禁止读取目录快照。");
        }
        var row = analysis.findCatalogById(catalogId)
                .orElseThrow(() -> new ApiException(503, "CATALOG_UNAVAILABLE", "目录快照不可用。"));
        return Map.of("id", row.get("id"), "version", row.get("catalog_version"),
                "entries", json.read((String) row.get("entries_json")));
    }

    @Transactional
    public Map<String, Object> heartbeatFromAi(String taskId, String executionId) {
        String now = Instant.now().toString();
        String newLease = Instant.now().plusSeconds(90).toString();
        int updated = analysis.renewLease(taskId, executionId, newLease, now);
        if (updated != 1) {
            throw new ApiException(409, "EXECUTION_EXPIRED", "执行权已过期或任务状态已变化。");
        }
        return Map.of("taskId", taskId, "executionId", executionId, "leaseExpiresAt", newLease);
    }

    @Transactional
    public Map<String, Object> handleAiEvent(String taskId, JsonNode event) {
        String eventId = event.path("eventId").asString("").trim();
        String executionId = event.path("executionId").asString("").trim();
        String step = event.path("step").asString("").trim();
        String eventType = event.path("eventType").asString("").trim();
        JsonNode payload = event.path("payload");
        if (eventId.isEmpty() || executionId.isEmpty() || eventType.isEmpty()) {
            throw new ApiException(422, "VALIDATION_ERROR", "事件缺少必需标识字段。");
        }
        String payloadHash = idempotency.hash(payload);
        var existingEvent = analysis.findTaskEvent(eventId);
        if (existingEvent.isPresent()) {
            if (!taskId.equals(existingEvent.get().get("task_id"))
                    || !payloadHash.equals(existingEvent.get().get("payload_hash"))) {
                throw new ApiException(409, "EVENT_CONFLICT", "同一事件标识不能提交不同内容。");
            }
            return Map.of("eventId", eventId, "accepted", true, "duplicate", true);
        }

        var task = requireActiveExecution(taskId, executionId);
        String owner = (String) task.get("owner_id");
        resumeService.ownerLock(owner);
        // Re-verify after lock
        task = requireActiveExecution(taskId, executionId);
        String now = Instant.now().toString();

        switch (eventType) {
            case "CLARIFICATION_REQUIRED" -> {
                JsonNode questions = payload.path("questions");
                if (!questions.isArray() || questions.isEmpty() || questions.size() > 5) {
                    throw new ApiException(422, "MODEL_OUTPUT_INVALID", "澄清问题列表不合法。");
                }
                int nextRound = ((Number) task.get("clarification_rounds")).intValue() + 1;
                String roundId = UUID.randomUUID().toString();
                analysis.insertClarificationRound(roundId, taskId, owner, nextRound, json.write(questions), now);
                analysis.updateTaskWaitingInput(taskId, roundId, nextRound, now);
            }
            case "PROFILE_DRAFT_READY" -> {
                String resumeVersionId = (String) task.get("resume_version_id");
                var versionRow = resumes.findVersionWithOwner(resumeVersionId, owner)
                        .orElseThrow(() -> new ApiException(410, "RESOURCE_DELETED", "简历版本已删除。"));
                var allowedRefs = new HashSet<String>();
                var allSources = new ArrayList<Map<String, Object>>();
                for (JsonNode s : json.read((String) versionRow.get("sources_json"))) {
                    allowedRefs.add(s.path("id").asString());
                    @SuppressWarnings("unchecked")
                    Map<String, Object> m = json.mapper().convertValue(s, Map.class);
                    allSources.add(m);
                }
                for (JsonNode s : json.read((String) task.get("supplement_sources_json"))) {
                    allowedRefs.add(s.path("id").asString());
                    @SuppressWarnings("unchecked")
                    Map<String, Object> m = json.mapper().convertValue(s, Map.class);
                    allSources.add(m);
                }
                JsonNode conclusions = payload.path("conclusions");
                if (!conclusions.isArray()) throw new ApiException(422, "MODEL_OUTPUT_INVALID", "画像结论格式错误。");
                var normalized = new ArrayList<Map<String, Object>>();
                for (JsonNode c : conclusions) {
                    var refs = new ArrayList<String>();
                    for (JsonNode r : c.path("evidenceRefs")) {
                        String refId = r.asString("");
                        if (!allowedRefs.contains(refId)) {
                            throw new ApiException(422, "INVALID_EVIDENCE_REF", "引用了不属于当前任务的证据 ID：" + refId);
                        }
                        refs.add(refId);
                    }
                    var item = new LinkedHashMap<String, Object>();
                    item.put("id", c.path("id").asString("").isBlank() ? UUID.randomUUID().toString() : c.path("id").asString());
                    item.put("category", c.path("category").asString("技术能力"));
                    item.put("statement", c.path("statement").asString(""));
                    item.put("basis", c.path("basis").asString(""));
                    item.put("evidenceRefs", refs);
                    item.put("sourceTypes", c.path("sourceTypes").isArray()
                            ? json.mapper().convertValue(c.path("sourceTypes"), List.class)
                            : List.of("USER_INPUT"));
                    item.put("isInference", c.path("isInference").asBoolean(true));
                    // Security invariant: AI service can NEVER confirm a claim!
                    item.put("userConfirmation", "PENDING");
                    item.put("verificationStatus", "NOT_INDEPENDENTLY_VERIFIED");
                    normalized.add(item);
                }
                var unknowns = new ArrayList<String>();
                for (JsonNode u : payload.path("unknowns")) {
                    if (u.isString()) unknowns.add(u.asString());
                    else if (u.isObject()) {
                        String topic = u.path("topic").asString("");
                        String reason = u.path("reason").asString("");
                        unknowns.add(topic.isEmpty() ? reason : topic + "：" + reason);
                    }
                }
                ensureProfileHead(owner, resumeVersionId);
                String profileId = UUID.randomUUID().toString();
                Map<String, Object> defaultPrefs = new LinkedHashMap<>();
                defaultPrefs.put("interests", List.of());
                defaultPrefs.put("locationPreference", null);
                defaultPrefs.put("jobIntent", null);
                analysis.insertProfileVersion(profileId, owner, resumeVersionId, null, "DRAFT",
                        json.write(normalized), json.write(defaultPrefs), json.write(unknowns),
                        json.write(allSources), null, now);
                analysis.updateTaskWaitingConfirmation(taskId, profileId, now);
            }
            case "DIRECTIONS_READY" -> {
                String catalogId = (String) task.get("catalog_snapshot_id");
                String profileId = (String) task.get("input_profile_version_id");
                var catalog = analysis.findCatalogById(catalogId)
                        .orElseThrow(() -> new ApiException(503, "CATALOG_UNAVAILABLE", "目录快照不可用。"));
                Set<String> validDirs = new HashSet<>();
                for (JsonNode entry : json.read((String) catalog.get("entries_json"))) {
                    validDirs.add(entry.path("directionId").asString());
                }
                JsonNode candidates = payload.path("candidates");
                if (!candidates.isArray()) throw new ApiException(422, "MODEL_OUTPUT_INVALID", "方向建议格式错误。");
                for (JsonNode cand : candidates) {
                    if (!validDirs.contains(cand.path("directionId").asString(""))) {
                        throw new ApiException(422, "MODEL_OUTPUT_INVALID", "包含未授权目录方向 ID。");
                    }
                }
                String recId = UUID.randomUUID().toString();
                String emptyReason = payload.path("emptyReason").isString() ? payload.path("emptyReason").asString() : null;
                String disclaimer = payload.path("disclaimer").isString() && !payload.path("disclaimer").asString().isBlank()
                        ? payload.path("disclaimer").asString() : DEFAULT_DISCLAIMER;
                analysis.insertRecommendation(recId, owner, taskId, profileId, catalogId,
                        json.write(candidates), emptyReason, disclaimer, now);
                analysis.markTaskSucceeded(taskId, recId, now);
            }
            case "EXECUTION_FAILED" -> {
                String code = payload.path("code").asString("MODEL_EXECUTION_FAILED");
                String safeMsg = payload.path("safeMessage").asString("分析执行失败，请稍后重试。");
                analysis.markTaskFailed(taskId, code, safeMsg, now);
            }
            default -> throw new ApiException(422, "VALIDATION_ERROR", "不支持的事件类型：" + eventType);
        }

        analysis.insertTaskEvent(eventId, taskId, executionId, step, eventType, payloadHash, now);
        return Map.of("eventId", eventId, "accepted", true, "duplicate", false);
    }

    @Transactional
    public void populateWorkspace(String owner, Map<String, Object> workspace) {
        String currentVersionId = currentResumeVersionId(owner);
        var tasks = analysis.findTasksByOwner(owner, null).stream()
                .map(row -> taskView(row, currentVersionId)).toList();
        workspace.put("tasks", tasks);
        workspace.put("capabilities", Map.of(
                "resume", true,
                "modelConfig", true,
                "analysis", isAnalysisEnabled(),
                "resumeImport", true
        ));

        var latestTaskRow = analysis.findTasksByOwner(owner, null).stream().reduce((first, second) -> second).orElse(null);
        if (latestTaskRow != null && "WAITING_INPUT".equals(latestTaskRow.get("status"))
                && latestTaskRow.get("clarification_round_id") != null) {
            analysis.findClarificationRound((String) latestTaskRow.get("clarification_round_id"),
                    (String) latestTaskRow.get("id"), owner)
                    .ifPresent(r -> workspace.put("clarification", Map.of(
                            "id", r.get("id"),
                            "taskId", r.get("task_id"),
                            "questions", json.read((String) r.get("questions_json"))
                    )));
        }

        analysis.findLatestProfileForOwner(owner)
                .ifPresent(p -> workspace.put("profile", profileView(owner, p, currentVersionId)));

        analysis.findLatestRecommendationByOwner(owner).ifPresent(rec -> {
            workspace.put("recommendation", recommendationView(owner, rec, currentVersionId));
            String catId = (String) rec.get("catalog_snapshot_id");
            analysis.findCatalogById(catId).ifPresent(cat -> workspace.put("catalog", Map.of(
                    "id", cat.get("id"),
                    "entries", json.read((String) cat.get("entries_json"))
            )));
        });

        var selections = analysis.findSelectionsByOwner(owner);
        if (!selections.isEmpty()) {
            workspace.put("selection", selectionView(selections.getFirst()));
        }
    }

    public Optional<ModelConfigService.ActiveRuntimeConfig> resolveRuntimeModelConfig(String ownerId) {
        return modelConfigs.findActiveRuntimeConfig(ownerId);
    }

    // ================= Helpers =================

    private Map<String, Object> requireActiveExecution(String taskId, String executionId) {
        var task = analysis.findTaskById(taskId)
                .orElseThrow(() -> new ApiException(404, "NOT_FOUND", "分析任务不存在。"));
        if (!"RUNNING".equals(task.get("status")) || !executionId.equals(task.get("execution_id"))) {
            throw new ApiException(409, "EXECUTION_EXPIRED", "当前执行权已失效。");
        }
        String lease = (String) task.get("lease_expires_at");
        if (lease != null && Instant.parse(lease).isBefore(Instant.now())) {
            throw new ApiException(409, "EXECUTION_EXPIRED", "任务执行租约已过期。");
        }
        return task;
    }

    private String currentResumeVersionId(String owner) {
        var list = resumes.findActiveByOwner(owner);
        return list.isEmpty() ? null : (String) list.getFirst().get("current_version_id");
    }

    private void verifyTaskRowVersion(Map<String, Object> task, JsonNode payload) {
        if (payload == null || !payload.path("expectedRowVersion").isIntegralNumber()
                || payload.path("expectedRowVersion").asLong() != ((Number) task.get("row_version")).longValue()) {
            throw new ApiException(409, "VERSION_CONFLICT", "任务状态已变化，请刷新后重试。");
        }
    }

    private Map<String, Object> ensureProfileHead(String owner, String resumeVersionId) {
        return analysis.findProfileHead(resumeVersionId, owner).orElseGet(() -> {
            String now = Instant.now().toString();
            analysis.insertProfileHead(resumeVersionId, owner, null, 1L, now);
            return analysis.findProfileHead(resumeVersionId, owner).orElseThrow();
        });
    }

    private String ensureDefaultCatalogId() {
        var latest = analysis.findLatestCatalog();
        if (latest.isPresent()) return (String) latest.get().get("id");
        String id = UUID.randomUUID().toString();
        var entries = List.of(
                Map.of(
                        "directionId", "backend",
                        "version", "2026.12",
                        "name", "Java 后端开发",
                        "description", "面向服务端架构、高并发接口、关系型数据库（PostgreSQL / MySQL）与分布式任务系统的工程方向。",
                        "requirements", List.of("扎实的 Java / Spring Boot 基础与分层架构实践", "SQL 查询优化与事务并发控制能力", "具备接口幂等、异常处理与可观测性意识"),
                        "references", List.of(Map.of("title", "CareerPilot 计算机专业方向参考目录 · 后端工程条目", "url", "")),
                        "referenceStatus", "DOCUMENTED_REFERENCE"
                ),
                Map.of(
                        "directionId", "fullstack",
                        "version", "2026.12",
                        "name", "全栈应用开发",
                        "description", "兼具前端交互构建（Vue / TypeScript）与后端 API/数据库交付能力，适合端到端产品研发。",
                        "requirements", List.of("熟练掌握现代前端框架与组件化工程", "能够独立设计 REST API 与数据模型", "具备前后端联调、安全校验与响应式适配经验"),
                        "references", List.of(Map.of("title", "CareerPilot 计算机专业方向参考目录 · 全栈工程条目", "url", "")),
                        "referenceStatus", "DOCUMENTED_REFERENCE"
                ),
                Map.of(
                        "directionId", "agent",
                        "version", "2026.12",
                        "name", "AI Agent 与模型应用开发",
                        "description", "围绕大语言模型工作流编排、受控工具调用、结构化输出校验与 RAG/评测系统的应用工程方向。",
                        "requirements", List.of("熟悉 Python 异步服务（FastAPI）与模型 API 集成", "理解结构化输出约束、幻觉防线与工作流状态机", "具备工程化测试与提示词安全防护意识"),
                        "references", List.of(Map.of("title", "CareerPilot 计算机专业方向参考目录 · Agent 应用条目", "url", "")),
                        "referenceStatus", "DOCUMENTED_REFERENCE"
                ),
                Map.of(
                        "directionId", "data",
                        "version", "2026.12",
                        "name", "数据工程与分析平台",
                        "description", "聚焦数据建模、ETL 管线、SQL 分析引擎与指标治理，适合偏重数据处理与数据库底层的同学。",
                        "requirements", List.of("熟练使用 SQL 与 Python 进行数据清洗和建模", "了解批处理/流处理及数据质量校验", "能将业务指标转化为可复用的数据资产"),
                        "references", List.of(Map.of("title", "CareerPilot 计算机专业方向参考目录 · 数据工程条目", "url", "")),
                        "referenceStatus", "NEEDS_VERIFICATION"
                )
        );
        analysis.insertCatalog(id, "2026.12", json.write(entries), Instant.now().toString());
        return id;
    }

    private Map<String, Object> taskView(Map<String, Object> row, String currentVersionId) {
        var out = new LinkedHashMap<String, Object>();
        String rvId = (String) row.get("resume_version_id");
        out.put("id", row.get("id"));
        out.put("type", row.get("task_type"));
        out.put("resumeVersionId", rvId);
        out.put("inputProfileVersionId", row.get("input_profile_version_id"));
        out.put("status", row.get("status"));
        out.put("step", row.get("step"));
        out.put("rowVersion", row.get("row_version"));
        out.put("isStale", currentVersionId == null || !currentVersionId.equals(rvId));
        out.put("clarificationRoundId", row.get("clarification_round_id"));
        out.put("draftProfileVersionId", row.get("draft_profile_version_id"));
        out.put("recommendationId", row.get("recommendation_id"));
        out.put("failureCode", row.get("failure_code"));
        out.put("safeMessage", row.get("safe_message"));
        out.put("retryOfTaskId", row.get("retry_of_task_id"));
        return out;
    }

    private Map<String, Object> profileView(String owner, Map<String, Object> row, String currentVersionId) {
        String rvId = (String) row.get("resume_version_id");
        var head = analysis.findProfileHead(rvId, owner).orElse(Map.of("row_version", 1L));
        var out = new LinkedHashMap<String, Object>();
        out.put("id", row.get("id"));
        out.put("resumeVersionId", rvId);
        out.put("previousVersionId", row.get("previous_version_id"));
        out.put("status", row.get("status"));
        out.put("conclusions", json.read((String) row.get("conclusions_json")));
        out.put("preferences", json.read((String) row.get("preferences_json")));
        out.put("unknowns", json.read((String) row.get("unknowns_json")));
        out.put("sources", json.read((String) row.get("sources_json")));
        out.put("currentConfirmedProfileVersionId", head.get("current_confirmed_profile_version_id"));
        out.put("profileHeadRowVersion", head.get("row_version"));
        out.put("isStale", currentVersionId == null || !currentVersionId.equals(rvId));
        return out;
    }

    private Map<String, Object> recommendationView(String owner, Map<String, Object> row, String currentVersionId) {
        String profileId = (String) row.get("profile_version_id");
        boolean stale = true;
        if (currentVersionId != null) {
            var head = analysis.findProfileHead(currentVersionId, owner);
            if (head.isPresent() && profileId.equals(head.get().get("current_confirmed_profile_version_id"))) {
                stale = false;
            }
        }
        var out = new LinkedHashMap<String, Object>();
        out.put("id", row.get("id"));
        out.put("profileVersionId", profileId);
        out.put("catalogSnapshotId", row.get("catalog_snapshot_id"));
        out.put("candidates", json.read((String) row.get("candidates_json")));
        out.put("emptyReason", row.get("empty_reason"));
        out.put("disclaimer", row.get("disclaimer"));
        out.put("isStale", stale);
        return out;
    }

    private Map<String, Object> selectionView(Map<String, Object> row) {
        var out = new LinkedHashMap<String, Object>();
        out.put("id", row.get("id"));
        out.put("profileVersionId", row.get("profile_version_id"));
        out.put("catalogSnapshotId", row.get("catalog_snapshot_id"));
        out.put("recommendationId", row.get("recommendation_id") == null ? "" : row.get("recommendation_id"));
        out.put("decision", row.get("decision"));
        out.put("selectedDirectionIds", json.read((String) row.get("selected_direction_ids_json")));
        return out;
    }
}

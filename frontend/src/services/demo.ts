import { ApiError, emptyContent, emptyWorkspace, latestTask, latestVersion, newId } from "../domain";
import type { Answer, Catalog, Claim, Gateway, Preferences, ResumeContent, Source, Workspace, WriteOptions } from "../domain";
import { validateResume } from "../validation";

const copy = <T,>(value: T): T => structuredClone(value);
const now = () => new Date().toISOString();
const example = (): ResumeContent => ({
  ...emptyContent(), basic: { displayName: "合成样例同学", contact: { email: null, phone: null } },
  education: [{ id: newId(), school: "示例大学", major: "计算机科学", degree: "本科", studyStatus: "IN_STUDY", startDate: null, endDate: null }],
  skills: [{ id: newId(), name: "Java", selfReportedLevel: "课程学习过", practiceDescription: "" }],
  projects: [{ id: newId(), name: "校园报名系统", goal: "", role: "团队成员", technologies: ["Spring Boot"], work: "参与报名接口开发。", outcomes: [] }],
});
const catalog = (): Catalog => ({
  id: "catalog-example-0.1", entries: [
    { directionId: "backend", version: "0.1", name: "Java 后端", description: "实现接口、业务逻辑与数据存储。", requirements: ["接口与数据库实践"], references: [], referenceStatus: "NEEDS_VERIFICATION" },
    { directionId: "fullstack", version: "0.1", name: "全栈开发", description: "连接页面交互与后端服务。", requirements: ["前端与后端的共同实践证据"], references: [], referenceStatus: "NEEDS_VERIFICATION" },
    { directionId: "agent", version: "0.1", name: "Agent 应用开发", description: "组织模型、工具与业务流程。", requirements: ["模型调用、工具约束和评测实践"], references: [], referenceStatus: "NEEDS_VERIFICATION" },
  ],
});
const terms: Record<string, RegExp> = { backend: /java|spring|sql|数据库|接口/i, fullstack: /前端|react|vue|页面|全栈/i, agent: /agent|模型|llm|工具调用/i };

/** Isolated in-memory adapter. No network, file reading or persistent storage. */
export function createDemoGateway(delay = 500): Gateway {
  let state = emptyWorkspace();
  let epoch = 0;
  let consented = false;
  let deleted = false;
  const writes = new Map<string, string>();
  const deletedKeys = new Set<string>();
  const active = () => {
    const task = latestTask(state);
    if (!task) throw new ApiError("NOT_FOUND", "暂无任务。");
    return task;
  };
  const current = () => {
    const version = latestVersion(state);
    if (!version) throw new ApiError("NOT_FOUND", "请先保存简历。");
    return version;
  };
  function writable(options: WriteOptions, action: string, body: unknown, mutate: () => void) {
    const key = `${action}:${options.key}`;
    if (deletedKeys.has(key)) throw new ApiError("RESOURCE_DELETED", "资料已删除，旧请求不能恢复内容。");
    const digest = JSON.stringify({ body, expectedVersion: options.expectedVersion, expectedRowVersion: options.expectedRowVersion });
    const previous = writes.get(key);
    if (previous && previous !== digest) throw new ApiError("IDEMPOTENCY_CONFLICT", "请求标识已用于其他内容，请重新操作。");
    if (previous) {
      if (deleted && action !== "delete") throw new ApiError("RESOURCE_DELETED", "资料已删除，旧请求不能恢复内容。");
      return;
    }
    mutate();
    writes.set(key, digest);
  }
  function checkTask(options: WriteOptions) {
    const task = active();
    if (options.expectedRowVersion !== task.rowVersion) throw new ApiError("VERSION_CONFLICT", "任务已更新，请刷新状态后重试。");
    if (task.resumeVersionId !== current().id || task.isStale) throw new ApiError("STALE_INPUT", "输入已过期，请重新分析。");
    return task;
  }
  function source(text: string, locator: string, originType: Source["originType"] = "USER_INPUT"): Source {
    return { id: newId(), text, locator, originType, derivedFromSourceIds: [] };
  }
  function save(content: ResumeContent, options: WriteOptions, origin: Source["originType"], provenance?: { content: ResumeContent; sources: Source[] }) {
    const errors = validateResume(content);
    if (Object.keys(errors).length) throw new ApiError("VALIDATION_ERROR", Object.values(errors)[0]);
    if (state.resume && options.expectedVersion !== current().versionNo) throw new ApiError("VERSION_CONFLICT", "简历已有新版本，请核对后重新保存。");
    if (!state.resume) state.resume = { id: newId(), currentVersionId: "", rowVersion: 0 };
    const sources: Source[] = provenance ? copy(provenance.sources) : [];
    const originalValue = (pointer: string): unknown => pointer.split("/").slice(1).reduce<unknown>((value, key) =>
      value && typeof value === "object" ? (value as Record<string, unknown>)[key] : undefined, provenance?.content);
    const walk = (value: unknown, pointer: string) => {
      if (typeof value === "string" && value.trim() && !pointer.endsWith("/id") && !pointer.startsWith("/basic")) {
        const type = provenance ? originalValue(pointer) === value ? "FILE_EXTRACT" : "USER_CORRECTION" : origin;
        const fragment = source(value, pointer, type);
        fragment.derivedFromSourceIds = provenance?.sources.map(source => source.id) ?? [];
        sources.push(fragment);
      }
      else if (Array.isArray(value)) value.forEach((item, index) => walk(item, `${pointer}/${index}`));
      else if (value && typeof value === "object") Object.entries(value).forEach(([key, item]) => walk(item, `${pointer}/${key}`));
    };
    walk(content, "");
    const version = { id: newId(), resumeId: state.resume.id, versionNo: (state.versions.at(-1)?.versionNo ?? 0) + 1, content: copy(content), sources, createdAt: now() };
    state.versions.push(version); state.resume.currentVersionId = version.id; state.resume.rowVersion++;
    state.tasks.forEach(task => { if (task.resumeVersionId !== version.id) task.isStale = true; });
    if (state.profile) state.profile.isStale = true;
    if (state.recommendation) state.recommendation.isStale = true;
    state.deletion = null;
    deleted = false;
  }
  function buildProfile(answers: Answer[]) {
    const version = current();
    const sources = copy(version.sources);
    answers.filter(a => a.answerStatus === "ANSWERED" && a.answerText.trim()).forEach(answer => sources.push(source(answer.answerText, `/clarifications/${answer.questionId}`, "CLARIFICATION")));
    const meaningful = sources.filter(item => /skills|projects|experiences|clarifications|education/.test(item.locator));
    const conclusions: Claim[] = meaningful.filter(item => /name$|work$|major$|practiceDescription$|clarifications/.test(item.locator)).map(item => ({
      id: newId(), category: item.locator.includes("education") ? "背景" : item.locator.includes("skills") ? "技能" : "实践",
      statement: `用户自述：${item.text}`, basis: "依据填写内容整理，未独立核验。",
      evidenceRefs: [item.id], sourceTypes: [item.originType], isInference: false, userConfirmation: "PENDING", verificationStatus: "NOT_INDEPENDENTLY_VERIFIED",
    }));
    state.profile = {
      id: newId(), resumeVersionId: version.id, previousVersionId: state.profile?.id ?? null, status: "DRAFT", conclusions,
      preferences: { interests: [], locationPreference: null, jobIntent: null },
      unknowns: ["实际工程实践范围和质量尚未核验。"], sources,
      currentConfirmedProfileVersionId: null, profileHeadRowVersion: 0, isStale: false,
    };
    const task = active(); task.status = "WAITING_CONFIRMATION"; task.step = "WAIT_PROFILE_CONFIRMATION"; task.draftProfileVersionId = state.profile.id; task.rowVersion++;
  }
  function finishDirections() {
    const profile = state.profile;
    if (!profile || profile.status !== "CONFIRMED") return;
    state.catalog = catalog();
    const valid = profile.conclusions.filter(claim => claim.userConfirmation === "CONFIRMED");
    const candidates = state.catalog.entries.filter(entry => {
      const support = valid.some(claim => terms[entry.directionId].test(claim.statement));
      return support && (!profile.preferences.interests.length || profile.preferences.interests.includes(entry.directionId));
    }).map(entry => ({
      directionId: entry.directionId,
      supportingReasons: valid.filter(claim => terms[entry.directionId].test(claim.statement)).map(claim => ({ text: claim.statement, claimIds: [claim.id] })),
      gaps: [], unknowns: entry.requirements.map(requirement => `${requirement}的质量与范围待核验。`),
    }));
    state.recommendation = { id: newId(), profileVersionId: profile.id, catalogSnapshotId: state.catalog.id, candidates, emptyReason: candidates.length ? null : "暂无同时符合证据与明确兴趣的候选。", disclaimer: "合成参考，不代表实时招聘需求或录用保证。", isStale: false };
    const task = active(); task.status = "SUCCEEDED"; task.step = "COMPLETE"; task.recommendationId = state.recommendation.id; task.rowVersion++;
  }
  function schedule(directions = false) {
    const generation = ++epoch;
    const task = active();
    task.status = "QUEUED"; task.rowVersion++;
    setTimeout(() => {
      if (generation !== epoch || !state.resume || task.isStale) return;
      task.status = "RUNNING"; task.rowVersion++;
      setTimeout(() => {
        if (generation !== epoch || !state.resume || task.isStale) return;
        if (directions) finishDirections();
        else {
          const questionId = newId(); const id = newId();
          state.clarification = { id, taskId: task.id, questions: [{ id: questionId, target: "哪些项目工作由你本人完成？", reason: "区分个人职责与团队成果；回答不改写简历。" }] };
          task.clarificationRoundId = id; task.status = "WAITING_INPUT"; task.step = "WAIT_CLARIFICATION"; task.rowVersion++;
        }
      }, delay);
    }, delay);
  }
  const gateway: Gateway = {
    mode: "demo",
    async load() { return copy(state); },
    async saveResume(content, options) { writable(options, "resume", content, () => save(content, options, "USER_INPUT")); },
    async startImport(_file, options) {
      if (_file) throw new ApiError("DEMO_FILE_DISABLED", "演示模式不读取或上传文件。");
      writable(options, "import", null, () => {
        const id = newId(); const content = example();
        state.import = { id, status: "UPLOADED", rowVersion: 1, content: null, sources: [], safeMessage: null };
        setTimeout(() => {
          if (state.import?.id !== id) return;
          state.import.status = "PARSING"; state.import.rowVersion++;
          setTimeout(() => {
            if (state.import?.id !== id) return;
            state.import.status = "READY"; state.import.rowVersion++; state.import.content = content;
            state.import.sources = [source("合成样例同学，示例大学，计算机科学，本科在读。\nJava：课程学习过。\n校园报名系统：团队成员，使用 Spring Boot，参与报名接口开发。", "合成 PDF · 第 1 页", "FILE_EXTRACT")];
          }, delay);
        }, delay);
        state.deletion = null; deleted = false;
      });
    },
    async confirmImport(content, options) {
      writable(options, "import-confirm", content, () => {
        if (state.import?.status !== "READY" || options.expectedRowVersion !== state.import.rowVersion) throw new ApiError("VERSION_CONFLICT", "导入草稿状态已变化。");
        save(content, options, "USER_CORRECTION", { content: state.import.content!, sources: state.import.sources });
        state.import.status = "CONFIRMED"; state.import.rowVersion++;
      });
    },
    async getNotice() { return { version: "demo-notice-1", purpose: "画像与职业方向探索", provider: "未调用模型服务", retention: "仅当前页面内存，刷新清除" }; },
    async consent(version, options) { writable(options, "consent", version, () => { if (version !== "demo-notice-1") throw new ApiError("NOTICE_CHANGED", "告知版本已变更。"); consented = true; }); },
    async startAnalysis(type, options) {
      writable(options, "analysis", type, () => {
        const version = current();
        if (!consented) throw new ApiError("CONSENT_REQUIRED", "请先确认分析告知。");
        if (state.tasks.some(task => !task.isStale && !["SUCCEEDED", "FAILED", "CANCELLED"].includes(task.status))) throw new ApiError("TASK_IN_PROGRESS", "已有未完成任务，请继续或取消当前任务。");
        if (type === "DIRECTION_ONLY" && (!state.profile || state.profile.status !== "CONFIRMED" || state.profile.isStale)) throw new ApiError("PROFILE_REQUIRED", "请先确认当前画像。");
        state.tasks.push({ id: newId(), type, resumeVersionId: version.id, inputProfileVersionId: type === "DIRECTION_ONLY" ? state.profile!.id : null, status: "QUEUED", step: type === "DIRECTION_ONLY" ? "LOAD_CATALOG" : "READ_EVIDENCE", rowVersion: 1, isStale: false, clarificationRoundId: null, draftProfileVersionId: null, recommendationId: null, failureCode: null, safeMessage: null, retryOfTaskId: null });
        schedule(type === "DIRECTION_ONLY");
      });
    },
    async answer(answers, options) {
      writable(options, "answer", answers, () => {
        const task = checkTask(options);
        if (task.status !== "WAITING_INPUT") throw new ApiError("INVALID_TASK_STATE", "当前任务不在补充阶段。");
        const expected = state.clarification!.questions.map(q => q.id);
        if (answers.length !== expected.length || answers.some(a => !expected.includes(a.questionId) || (a.answerStatus === "ANSWERED" && !a.answerText.trim()))) throw new ApiError("VALIDATION_ERROR", "请回答当前问题或保留未知。");
        buildProfile(answers);
      });
    },
    async cancel(options) {
      writable(options, "cancel", null, () => {
        const task = checkTask(options);
        if (["SUCCEEDED", "FAILED", "CANCELLED"].includes(task.status)) throw new ApiError("INVALID_TASK_STATE", "任务已结束。");
        ++epoch; task.status = "CANCELLED"; task.rowVersion++;
      });
    },
    async retry(options) {
      writable(options, "retry", null, () => {
        const task = checkTask(options);
        if (task.status !== "FAILED") throw new ApiError("INVALID_TASK_STATE", "只能重试失败任务。");
        state.tasks.push({ ...copy(task), id: newId(), status: "QUEUED", rowVersion: 1, retryOfTaskId: task.id });
        schedule(state.profile?.status === "CONFIRMED");
      });
    },
    async reviseProfile(conclusions, preferences, options) {
      writable(options, "profile-revision", { conclusions, preferences }, () => {
        if (!state.profile || state.profile.isStale || state.profile.resumeVersionId !== current().id) throw new ApiError("STALE_INPUT", "画像已过期。");
        if (options.expectedRowVersion !== state.profile.profileHeadRowVersion) throw new ApiError("VERSION_CONFLICT", "画像已更新，请核对当前版本。");
        const previous = state.profile;
        if (conclusions.some(claim => !previous.conclusions.some(existing => existing.id === claim.id))) throw new ApiError("INVALID_EVIDENCE_REF", "结论不属于当前画像。");
        const sources = copy(previous.sources);
        const revised = conclusions.map(claim => {
          const original = previous.conclusions.find(c => c.id === claim.id)!;
          if (claim.statement !== original.statement) {
            const item = source(claim.statement, `/conclusions/${claim.id}`, "USER_CORRECTION");
            item.derivedFromSourceIds = original.evidenceRefs; sources.push(item);
            return { ...copy(original), statement: claim.statement, evidenceRefs: [item.id], sourceTypes: ["USER_CORRECTION"] as Source["originType"][], userConfirmation: claim.userConfirmation };
          }
          return { ...copy(original), userConfirmation: claim.userConfirmation };
        });
        state.profile = { ...copy(previous), id: newId(), previousVersionId: previous.id, status: "DRAFT", conclusions: revised, preferences: copy(preferences), sources, profileHeadRowVersion: previous.profileHeadRowVersion + 1 };
        if (state.recommendation) state.recommendation.isStale = true;
        const task = latestTask(state);
        if (task?.status === "WAITING_CONFIRMATION" && task.draftProfileVersionId === previous.id) { task.draftProfileVersionId = state.profile.id; task.rowVersion++; }
        else if (task?.inputProfileVersionId === previous.id && ["QUEUED", "RUNNING"].includes(task.status)) { ++epoch; task.status = "CANCELLED"; task.rowVersion++; }
      });
    },
    async confirmProfile(options) {
      writable(options, "profile-confirm", null, () => {
        const profile = state.profile;
        if (!profile || profile.status !== "DRAFT" || profile.isStale) throw new ApiError("PROFILE_REQUIRED", "请使用当前画像草稿。");
        if (options.expectedRowVersion !== profile.profileHeadRowVersion) throw new ApiError("VERSION_CONFLICT", "画像版本已变化。");
        if (profile.conclusions.some(claim => claim.userConfirmation === "PENDING")) throw new ApiError("CONFIRMATION_REQUIRED", "请逐条认可或拒绝结论。");
        const confirmedId = newId();
        state.profile = { ...copy(profile), id: confirmedId, previousVersionId: profile.id, status: "CONFIRMED", profileHeadRowVersion: profile.profileHeadRowVersion + 1, currentConfirmedProfileVersionId: confirmedId };
        const task = latestTask(state);
        if (task?.status === "WAITING_CONFIRMATION") { task.inputProfileVersionId = confirmedId; task.draftProfileVersionId = null; schedule(true); }
      });
    },
    async select(decision, ids, options) {
      writable(options, "selection", { decision, ids }, () => {
        if (!state.profile || state.profile.status !== "CONFIRMED" || state.profile.isStale || !state.recommendation || state.recommendation.isStale) throw new ApiError("STALE_INPUT", "请使用当前已确认画像的方向结果。");
        if (ids.some(id => !state.catalog?.entries.some(entry => entry.directionId === id))) throw new ApiError("VALIDATION_ERROR", "方向不属于当前目录。");
        if (decision === "SELECTED" && !ids.length) throw new ApiError("VALIDATION_ERROR", "请选择方向，或明确暂不选择。");
        state.selection = { id: newId(), profileVersionId: state.profile.id, catalogSnapshotId: state.recommendation.catalogSnapshotId, recommendationId: state.recommendation.id, decision, selectedDirectionIds: decision === "SELECTED" ? [...new Set(ids)] : [] };
      });
    },
    async deleteData(options) {
      writable(options, "delete", null, () => {
        ++epoch; const id = newId(); state = emptyWorkspace(); state.deletion = { id, status: "RUNNING", safeMessage: null }; consented = false; deleted = true;
        writes.forEach((_digest, key) => { if (!key.startsWith("delete:")) deletedKeys.add(key); });
        writes.clear();
        setTimeout(() => { if (state.deletion?.id === id) state.deletion.status = "COMPLETED"; }, delay);
      });
    },
  };
  return gateway;
}

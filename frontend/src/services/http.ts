import { ApiError, emptyWorkspace, latestTask, latestVersion } from "../domain";
import type { Catalog, Claim, Gateway, Preferences, Profile, ResumeContent, ResumeResource, ResumeVersion, Workspace, WriteOptions } from "../domain";

type Envelope<T> = { data: T; requestId?: string; error?: { code: string; message: string; retryable?: boolean } };
type Page<T> = { items: T[] };
export function createHttpGateway(base = "/api/v1", fetcher: typeof fetch = fetch): Gateway {
  if (!base.startsWith("/") || base.startsWith("//")) throw new Error("API base must be a same-origin path.");
  let snapshot = emptyWorkspace();
  let writeRevision = 0;
  let loadSequence = 0;
  const unresolved = new Map<string, { path: string; method: string; body: unknown }>();
  async function request<T>(path: string, method = "GET", body?: unknown, options?: WriteOptions, signal?: AbortSignal): Promise<T> {
    if (options) {
      const frozen = unresolved.get(options.key);
      if (frozen) { path = frozen.path; method = frozen.method; body = frozen.body; }
      else unresolved.set(options.key, { path, method, body });
    }
    let response: Response;
    try {
      response = await fetcher(base.replace(/\/$/, "") + path, {
        method, credentials: "include", signal, headers: {
          ...(body instanceof FormData ? {} : { "Content-Type": "application/json" }),
          ...(options ? { "Idempotency-Key": options.key } : {}),
        }, body: body === undefined ? undefined : body instanceof FormData ? body : JSON.stringify(body),
      });
    } catch (error) {
      if (signal?.aborted) throw error;
      throw new ApiError("NETWORK_ERROR", "无法连接服务，请检查网络后重试。", true);
    }
    let result: Envelope<T>;
    try { result = await response.json(); } catch {
      if (response.status === 401 || response.status === 403) {
        if (options) unresolved.delete(options.key);
        throw new ApiError(`HTTP_${response.status}`, response.status === 401 ? "登录状态失效，请重新登录。" : "无权执行此操作。");
      }
      const retryable = !!options || response.status >= 500;
      throw new ApiError(response.status >= 500 ? `HTTP_${response.status}` : "INVALID_RESPONSE", response.status >= 500 ? "服务暂时不可用，请稍后重试。" : "服务响应不完整，请重试确认操作结果。", retryable);
    }
    if (!result || typeof result !== "object") throw new ApiError("INVALID_RESPONSE", "服务响应结构不正确。", !!options);
    if (!response.ok || result.error) {
      const message = response.status === 401 ? "登录状态失效，请在接入身份方案后重新登录。" : response.status >= 500 ? "服务暂时不可用，请稍后重试。" : result.error?.message ?? "操作未完成。";
      const retryable = result.error?.retryable ?? response.status >= 500;
      if (options && !retryable) unresolved.delete(options.key);
      throw new ApiError(result.error?.code ?? `HTTP_${response.status}`, message, retryable);
    }
    if (!("data" in result)) throw new ApiError("INVALID_RESPONSE", "响应缺少业务数据。", !!options);
    if (options) unresolved.delete(options.key);
    return result.data;
  }
  function resume() { if (!snapshot.resume) throw new ApiError("NOT_FOUND", "请先保存简历。"); return snapshot.resume; }
  function task() { const value = latestTask(snapshot); if (!value) throw new ApiError("NOT_FOUND", "暂无任务。"); return value; }
  function profile() { if (!snapshot.profile) throw new ApiError("NOT_FOUND", "暂无画像。"); return snapshot.profile; }
  function ensureProfileCurrent() { if (snapshot.profile?.isStale || snapshot.profile?.resumeVersionId !== latestVersion(snapshot)?.id) throw new ApiError("STALE_INPUT", "画像输入已过期。"); }
  function ensureCurrent() { ensureProfileCurrent(); if (snapshot.recommendation?.isStale) throw new ApiError("STALE_INPUT", "推荐结果已过期。"); }
  return {
    mode: "api",
    async load(signal) {
      const startRevision = writeRevision, sequence = ++loadSequence;
      const commit = (next: Workspace) => {
        if (startRevision === writeRevision && sequence === loadSequence) snapshot = next;
        return structuredClone(snapshot);
      };
      const next: Workspace = { ...snapshot };
      if (snapshot.deletion) {
        next.deletion = await request(`/deletions/${encodeURIComponent(snapshot.deletion.id)}`, "GET", undefined, undefined, signal);
        return commit(next);
      }
      const resumes = await request<Page<ResumeResource>>("/resumes?pageSize=1", "GET", undefined, undefined, signal);
      if (!Array.isArray(resumes?.items)) throw new ApiError("INVALID_RESPONSE", "简历列表响应缺少 items。");
      next.resume = resumes.items[0] ?? null;
      next.versions = [];
      if (next.resume) {
        const detail = await request<ResumeResource & { versions: ResumeVersion[] }>(`/resumes/${encodeURIComponent(next.resume.id)}`, "GET", undefined, undefined, signal);
        next.resume = detail;
        next.versions = detail.versions ?? [];
        if (!next.versions.some(v => v.id === detail.currentVersionId)) next.versions.push(await request(`/resumes/${encodeURIComponent(detail.id)}/versions/${encodeURIComponent(detail.currentVersionId)}`, "GET", undefined, undefined, signal));
        next.tasks = (await request<Page<Workspace["tasks"][number]>>(`/analysis-tasks?resumeId=${encodeURIComponent(detail.id)}`, "GET", undefined, undefined, signal)).items;
        const active = latestTask(next);
        if (active?.clarificationRoundId) next.clarification = await request(`/analysis-tasks/${encodeURIComponent(active.id)}/clarifications/${encodeURIComponent(active.clarificationRoundId)}`, "GET", undefined, undefined, signal);
        const profileId = active?.status === "WAITING_CONFIRMATION" ? active.draftProfileVersionId
          : next.profile?.resumeVersionId === latestVersion(next)?.id ? next.profile?.id : active?.inputProfileVersionId ?? active?.draftProfileVersionId;
        if (profileId) next.profile = await request<Profile>(`/profiles/${encodeURIComponent(profileId)}`, "GET", undefined, undefined, signal);
        if (active?.recommendationId) {
          next.recommendation = await request(`/recommendations/${encodeURIComponent(active.recommendationId)}`, "GET", undefined, undefined, signal);
          next.catalog = await request<Catalog>(`/direction-catalog?catalogSnapshotId=${encodeURIComponent(next.recommendation!.catalogSnapshotId)}`, "GET", undefined, undefined, signal);
        }
      } else { next.tasks = []; next.profile = null; next.recommendation = null; next.catalog = null; next.selection = null; next.clarification = null; }
      if (next.import && ["UPLOADED", "PARSING", "READY"].includes(next.import.status)) {
        const state = await request<NonNullable<Workspace["import"]>>(`/resume-imports/${encodeURIComponent(next.import.id)}`, "GET", undefined, undefined, signal);
        next.import = state.status === "READY" ? { ...state, ...(await request<object>(`/resume-imports/${encodeURIComponent(state.id)}/draft`, "GET", undefined, undefined, signal)) } : state;
      }
      return commit(next);
    },
    async saveResume(content: ResumeContent, options) {
      writeRevision++;
      if (!snapshot.resume) await request("/resumes", "POST", { content }, options);
      else await request(`/resumes/${encodeURIComponent(resume().id)}/versions`, "POST", { content, expectedVersion: options.expectedVersion }, options);
      snapshot.deletion = null;
    },
    async startImport(file, options) {
      writeRevision++;
      if (!file) throw new ApiError("FILE_REQUIRED", "请选择 PDF 文件。");
      const body = new FormData(); body.append("file", file);
      if (snapshot.resume) body.append("resumeId", snapshot.resume.id);
      snapshot.import = await request("/resume-imports", "POST", body, options);
      snapshot.deletion = null;
    },
    async confirmImport(content, options) {
      writeRevision++;
      if (!snapshot.import) throw new ApiError("NOT_FOUND", "导入草稿不存在。");
      await request(`/resume-imports/${encodeURIComponent(snapshot.import.id)}/confirm`, "POST", { content, expectedRowVersion: options.expectedRowVersion, expectedVersion: options.expectedVersion }, options);
      snapshot.import = { ...snapshot.import, status: "CONFIRMED" };
    },
    getNotice: () => request("/analysis-notice"),
    async consent(version, options) { writeRevision++; await request("/analysis-consents", "POST", { noticeVersion: version }, options); },
    async startAnalysis(type, options) {
      writeRevision++;
      const version = latestVersion(snapshot);
      if (!version) throw new ApiError("NOT_FOUND", "请先保存简历。");
      const created = await request<Workspace["tasks"][number]>("/analysis-tasks", "POST", { type, resumeVersionId: version.id, ...(type === "DIRECTION_ONLY" ? { profileVersionId: profile().id } : {}) }, options);
      snapshot.tasks = [...snapshot.tasks, created];
    },
    async answer(answers, options) { writeRevision++; const active = task(); await request(`/analysis-tasks/${encodeURIComponent(active.id)}/clarifications/${encodeURIComponent(active.clarificationRoundId ?? "")}/answers`, "POST", { answers, expectedRowVersion: options.expectedRowVersion }, options); },
    async cancel(options) { writeRevision++; await request(`/analysis-tasks/${encodeURIComponent(task().id)}/cancel`, "POST", { expectedRowVersion: options.expectedRowVersion }, options); },
    async retry(options) { writeRevision++; await request(`/analysis-tasks/${encodeURIComponent(task().id)}/retry`, "POST", {}, options); },
    async reviseProfile(conclusions: Claim[], preferences: Preferences, options) {
      writeRevision++;
      ensureProfileCurrent();
      const waiting = latestTask(snapshot)?.status === "WAITING_CONFIRMATION";
      const revised = await request<Profile>(`/profiles/${encodeURIComponent(profile().id)}/revisions`, "POST", { conclusions: conclusions.map(({ id, statement, userConfirmation }) => ({ id, statement, userConfirmation })), preferences, expectedProfileHeadRowVersion: options.expectedRowVersion, ...(waiting ? { taskId: task().id, expectedRowVersion: task().rowVersion } : {}) }, options);
      snapshot.profile = revised;
    },
    async confirmProfile(options) {
      writeRevision++;
      ensureProfileCurrent(); const current = profile();
      snapshot.profile = await request(`/profiles/${encodeURIComponent(current.id)}/confirm`, "POST", { expectedDraftProfileVersionId: current.id, expectedConfirmedProfileVersionId: current.currentConfirmedProfileVersionId, expectedProfileHeadRowVersion: options.expectedRowVersion, ...(latestTask(snapshot)?.status === "WAITING_CONFIRMATION" ? { taskId: task().id, expectedRowVersion: task().rowVersion } : {}) }, options);
    },
    async select(decision, ids, options) {
      writeRevision++;
      ensureCurrent();
      if (!snapshot.recommendation) throw new ApiError("NOT_FOUND", "暂无方向结果。");
      snapshot.selection = await request("/direction-selections", "POST", { profileVersionId: profile().id, catalogSnapshotId: snapshot.recommendation.catalogSnapshotId, recommendationId: snapshot.recommendation.id, decision, selectedDirectionIds: decision === "SELECTED" ? ids : [] }, options);
    },
    async deleteData(options) {
      writeRevision++;
      if (snapshot.resume) {
        const deletion = await request<NonNullable<Workspace["deletion"]>>(`/resumes/${encodeURIComponent(resume().id)}`, "DELETE", undefined, options);
        unresolved.clear();
        snapshot = { ...emptyWorkspace(), deletion };
      } else if (snapshot.import) { await request(`/resume-imports/${encodeURIComponent(snapshot.import.id)}`, "DELETE", undefined, options); unresolved.clear(); snapshot = emptyWorkspace(); }
    },
  };
}

import { computed, inject, nextTick, onMounted, onUnmounted, ref, shallowRef, toRaw, watch } from "vue";
import type { InjectionKey, Ref, ShallowRef } from "vue";
import { currentUser, getIdentityEpoch, logout } from "../auth";
import type { User } from "../auth";
import { emptyContent, latestTask, latestVersion } from "../domain";
import type { Answer, Claim, Direction, Gateway, Notice, Preferences, ResumeContent, ResumeVersion, Source, Workspace, WriteOptions } from "../domain";
import { gateway } from "../services";
import { validateResume } from "../validation";
import { navigate, titles } from "./useRoute";
import type { Route } from "./useRoute";

export const statusNames = {
  QUEUED: "已排队", RUNNING: "处理中", WAITING_INPUT: "等待补充", WAITING_CONFIRMATION: "等待确认画像",
  SUCCEEDED: "分析已完成", FAILED: "分析失败", CANCELLED: "已取消",
};
export const sourceNames = {
  FILE_EXTRACT: "原文提取", USER_INPUT: "用户填写", USER_CORRECTION: "用户纠正", CLARIFICATION: "澄清回答",
};
export type Modal =
  | { type: "notice"; notice: Notice; versionId: string }
  | { type: "sources"; sources: Source[]; basis: string }
  | { type: "version"; version: ResumeVersion }
  | { type: "versions" }
  | { type: "claim"; index: number; claimId: string }
  | { type: "direction"; entry: Direction }
  | { type: "delete" };

interface AppBindings {
  workspace: ShallowRef<Workspace>;
  loading: Ref<boolean>;
  busy: Ref<boolean>;
  error: Ref<string>;
  mode: string;
  refresh: () => Promise<void>;
  reset: () => void;
  run: (
    operation: (service: Gateway, options: WriteOptions) => Promise<void>,
    name: string, body?: unknown, expected?: Omit<WriteOptions, "key">,
  ) => Promise<boolean>;
}

// JSON domain values can contain nested Vue proxies. toRaw alone only unwraps the root.
const copy = <T>(value: T): T => JSON.parse(JSON.stringify(toRaw(value))) as T;
const emptyPreferences = (): Preferences => ({ interests: [], locationPreference: null, jobIntent: null });
const failureText = (failure: unknown, fallback = "操作失败。") => failure instanceof Error ? failure.message : fallback;
const maxImportFileBytes = 2 * 1024 * 1024;

export function useCareerPilot(app: AppBindings, route: Ref<Route>) {
  const { workspace, loading, error: loadError, refresh, reset, run, mode } = app;
  const localOperation = ref<"notice" | "logout" | "login" | "write" | null>(null);
  const busy = computed(() => app.busy.value || localOperation.value !== null);
  const user = shallowRef<User | null | undefined>(mode === "api" ? undefined : null);
  const version = computed(() => latestVersion(workspace.value));
  const task = computed(() => latestTask(workspace.value));
  const profile = computed(() => workspace.value.profile);
  const draft = ref<ResumeContent>(emptyContent());
  const dirty = ref(false);
  const draftBase = ref<number>();
  const profileBase = ref<{ id: string; head: number } | null>(null);
  const conflict = ref(false);
  const importDraft = ref<ResumeContent | null>(null);
  const importDirty = ref(false);
  const importBase = ref<{ id: string; row: number } | null>(null);
  const errors = ref<Record<string, string>>({});
  const validationAttempt = ref(0);
  const message = ref("");
  const failed = ref(false);
  const modal = shallowRef<Modal | null>(null);
  const modalOrigin = shallowRef<HTMLElement | null>(null);
  const modalError = ref("");
  const claimText = ref("");
  const claimOriginal = ref("");
  const claims = ref<Claim[]>([]);
  const preferences = ref<Preferences>(emptyPreferences());
  const profileDirty = ref(false);
  const consentChecked = ref(false);
  const answers = ref<Record<string, string>>({});
  const selection = ref<string[]>([]);
  const selectionDirty = ref(false);
  const file = shallowRef<File | null>(null);
  let loadedVersion: string | null = null;
  let loadedProfile: string | null = null;
  let loadedImport: string | null = null;
  let noticeRequest = 0;
  let session = 0;
  let operationToken = 0;
  let localLock = false;
  let disposed = false;
  // A committed write may have failed to reload. Keep its local content until a new snapshot arrives.
  let resumeAwaitingSnapshot: Workspace | null = null;
  let profileAwaitingSnapshot: Workspace | null = null;

  const isProfileStale = computed(() => !!profile.value &&
    (profile.value.isStale || profile.value.resumeVersionId !== version.value?.id));
  const profileBaselineChanged = computed(() => !!profile.value &&
    (profileBase.value?.id !== profile.value.id || profileBase.value?.head !== profile.value.profileHeadRowVersion));
  const currentSelection = computed(() => {
    const state = workspace.value;
    return state.selection && state.recommendation && state.profile
      && state.selection.recommendationId === state.recommendation.id
      && state.selection.profileVersionId === state.profile.id
      && state.selection.catalogSnapshotId === state.recommendation.catalogSnapshotId
      && !state.recommendation.isStale && !state.profile.isStale ? state.selection : null;
  });
  const pending = computed(() => !!task.value && !["SUCCEEDED", "FAILED", "CANCELLED"].includes(task.value.status));
  const nextRoute = computed<Route>(() => task.value?.status === "WAITING_CONFIRMATION" ? "profile"
    : task.value?.status === "SUCCEEDED" ? "directions" : "task");
  const taskVersion = computed(() => workspace.value.versions.find(item => item.id === task.value?.resumeVersionId)?.versionNo);
  const directionStale = computed(() => !!workspace.value.recommendation?.isStale || isProfileStale.value);
  const modalCandidate = computed(() => {
    const value = modal.value;
    return value?.type === "direction"
      ? workspace.value.recommendation?.candidates.find(item => item.directionId === value.entry.directionId) : undefined;
  });
  const modalTitle = computed(() => {
    const value = modal.value;
    if (!value) return "";
    switch (value.type) {
      case "notice": return "分析告知";
      case "sources": return "证据";
      case "versions": return "版本记录";
      case "version": return `简历 v${value.version.versionNo}`;
      case "claim": return "纠正结论";
      case "direction": return `${value.entry.name} · 依据与未知项`;
      case "delete": return "删除资料？";
    }
  });
  const hasUnsaved = computed(() => dirty.value || profileDirty.value || importDirty.value || !!file.value
    || Object.values(answers.value).some(value => !!value.trim()) || selectionDirty.value
    || (modal.value?.type === "claim" && claimText.value !== claimOriginal.value));

  function report(text: string, error = false) { message.value = text; failed.value = error; }
  function invalidateNotice() {
    noticeRequest++;
    if (localOperation.value === "notice") {
      operationToken++;
      localLock = false;
      localOperation.value = null;
    }
  }
  function clearDrafts() {
    dirty.value = profileDirty.value = importDirty.value = selectionDirty.value = false;
    draft.value = emptyContent(); draftBase.value = undefined; conflict.value = false;
    claims.value = []; preferences.value = emptyPreferences(); profileBase.value = null;
    answers.value = {}; selection.value = []; file.value = null;
    importDraft.value = null; importBase.value = null;
    modal.value = null; modalOrigin.value = null; modalError.value = "";
    claimText.value = claimOriginal.value = ""; consentChecked.value = false;
    errors.value = {}; validationAttempt.value = 0; report("");
    loadedVersion = loadedProfile = loadedImport = null;
    resumeAwaitingSnapshot = profileAwaitingSnapshot = null;
  }
  function clearSession() {
    session++; operationToken++; invalidateNotice();
    localLock = false; localOperation.value = null;
    clearDrafts(); reset(); user.value = null;
  }
  const expire = () => { if (mode === "api") clearSession(); };

  watch([version, dirty, workspace], () => {
    if (dirty.value || (resumeAwaitingSnapshot && resumeAwaitingSnapshot === workspace.value)) return;
    resumeAwaitingSnapshot = null;
    if (version.value?.id !== loadedVersion) {
      draft.value = version.value ? copy(version.value.content) : emptyContent();
      draftBase.value = version.value?.versionNo;
      loadedVersion = version.value?.id ?? null;
    }
  }, { immediate: true });
  watch([profile, profileDirty, workspace, () => modal.value?.type === "claim" && claimText.value !== claimOriginal.value], () => {
    if (profileDirty.value || (modal.value?.type === "claim" && claimText.value !== claimOriginal.value)
      || (profileAwaitingSnapshot && profileAwaitingSnapshot === workspace.value)) return;
    profileAwaitingSnapshot = null;
    const value = profile.value;
    if (value?.id !== loadedProfile || value?.profileHeadRowVersion !== profileBase.value?.head) {
      claims.value = copy(value?.conclusions ?? []);
      preferences.value = copy(value?.preferences ?? emptyPreferences());
      profileBase.value = value ? { id: value.id, head: value.profileHeadRowVersion } : null;
      loadedProfile = value?.id ?? null;
    }
  }, { immediate: true });
  watch(() => workspace.value.import, resource => {
    if (!resource?.content || importDirty.value) return;
    if (resource.id !== loadedImport || resource.rowVersion !== importBase.value?.row) {
      importDraft.value = copy(resource.content);
      importBase.value = { id: resource.id, row: resource.rowVersion };
      loadedImport = resource.id;
    }
  }, { immediate: true });
  watch(() => workspace.value.deletion?.id, id => { if (id) clearDrafts(); });
  watch(() => workspace.value.clarification?.id, () => { answers.value = {}; });
  watch([() => currentSelection.value?.id, () => workspace.value.recommendation?.id], () => {
    selection.value = copy(currentSelection.value?.selectedDirectionIds ?? []);
    selectionDirty.value = false;
  }, { immediate: true });
  // A notice is valid only for the saved resume that initiated its request.
  watch(() => version.value?.id, () => {
    invalidateNotice();
    if (modal.value?.type === "notice") modal.value = null;
  });
  watch(route, async (value, previous) => {
    invalidateNotice();
    if (modal.value?.type === "notice") modal.value = null;
    document.title = `${titles[value]} · CareerPilot`;
    errors.value = {}; report("");
    if (previous === "resume" && dirty.value) report("未保存的简历草稿已保留，返回“我的简历”可继续编辑；分析使用已保存版本。");
    else if (previous === "profile" && profileDirty.value) report("未保存的画像修订已保留，请返回“能力画像”核对并保存。");
    else if (previous === "import" && importDirty.value) report("未确认的导入编辑已保留，返回“导入简历”可继续核对。");
    await nextTick();
    if (!modal.value) document.getElementById("main")?.focus({ preventScroll: true });
  });

  function showModal(value: Modal, origin?: HTMLElement | null) {
    if (!modal.value) modalOrigin.value = origin ?? (document.activeElement instanceof HTMLElement ? document.activeElement : null);
    modal.value = value; modalError.value = ""; consentChecked.value = false;
  }
  function closeModal() {
    if (busy.value) return;
    if (modal.value?.type === "claim" && claimText.value !== claimOriginal.value
      && !window.confirm("结论有未保存的修改，确定放弃？")) return;
    modal.value = null;
  }
  function acquire(operation: NonNullable<typeof localOperation.value>) {
    if (busy.value || localLock) return null;
    localLock = true; localOperation.value = operation;
    return ++operationToken;
  }
  function release(token: number) {
    if (token !== operationToken || disposed) return;
    localLock = false; localOperation.value = null;
  }
  async function write(
    operation: (service: Gateway, options: WriteOptions) => Promise<void>,
    name: string, body?: unknown, expected?: Omit<WriteOptions, "key">,
    success?: string, inModal = false,
  ) {
    const token = acquire("write");
    if (token === null) return false;
    const startSession = session;
    if (inModal) modalError.value = ""; else report("");
    try {
      const ok = await run(operation, name, body, expected);
      if (disposed || startSession !== session) return false;
      if (ok && success) report(success);
      return ok;
    } catch (failure) {
      if (disposed || startSession !== session) return false;
      if (inModal) modalError.value = failureText(failure); else report(failureText(failure), true);
      if (failure instanceof Error && "code" in failure && ["VERSION_CONFLICT", "RESUME_EXISTS"].includes(String(failure.code))) {
        conflict.value = true;
        await refresh();
      }
      return false;
    } finally { release(token); }
  }
  async function signIn(next: User) {
    // Login owns its request lock; this guards duplicate emitted successes and pending refreshes.
    if (mode !== "api" || user.value || localLock) return;
    const token = acquire("login");
    if (token === null) return;
    session++; invalidateNotice(); clearDrafts(); reset(); user.value = next;
    try { await refresh(); } finally { release(token); }
  }
  async function signOut() {
    if (busy.value || localLock) return;
    if (hasUnsaved.value && !window.confirm("退出登录将丢失未保存的简历、画像、导入编辑及其他草稿，是否继续？")) return;
    const token = acquire("logout");
    if (token === null) return;
    const startSession = session;
    try {
      await logout();
      if (!disposed && startSession === session) clearSession();
    } catch (failure) {
      if (!disposed && startSession === session) report(failureText(failure, "退出失败。"), true);
    } finally { release(token); }
  }
  function updateDraft(content: ResumeContent) {
    draft.value = copy(content); dirty.value = true;
    if (Object.keys(errors.value).length) errors.value = validateResume(draft.value);
  }
  async function save() {
    if (busy.value) return;
    const input = copy(draft.value);
    errors.value = validateResume(input);
    if (Object.keys(errors.value).length) {
      validationAttempt.value++; report("请修正标记的字段。", true); return;
    }
    const snapshot = workspace.value;
    const ok = await write((service, options) => service.saveResume(input, options), "save-resume", input, { expectedVersion: draftBase.value });
    if (ok) {
      resumeAwaitingSnapshot = workspace.value === snapshot ? snapshot : null;
      loadedVersion = null; dirty.value = false; conflict.value = false;
    }
  }
  function updateImport(content: ResumeContent) {
    importDraft.value = copy(content); importDirty.value = true;
    if (Object.keys(errors.value).length) errors.value = validateResume(importDraft.value);
  }
  async function confirmImport(form?: HTMLFormElement) {
    const resource = workspace.value.import;
    if (busy.value || !importDraft.value || !resource) return;
    if (resource.status !== "READY") { report("导入草稿当前不可确认，请重新读取并核对状态。", true); return; }
    const input = copy(importDraft.value);
    errors.value = validateResume(input);
    if (Object.keys(errors.value).length) {
      report("请修正标记的字段。", true);
      await nextTick();
      const invalid = form?.querySelector<HTMLElement>('[aria-invalid="true"]');
      const field = invalid?.matches("input,textarea,select") ? invalid
        : invalid?.querySelector<HTMLElement>("input,textarea,select,button:not(:disabled)");
      field?.focus();
      invalid?.scrollIntoView({ block: "nearest" });
      return;
    }
    if (importBase.value?.id !== resource.id) { report("导入资料已变化，当前编辑已保留，请先核对。", true); return; }
    if (dirty.value && !window.confirm("采用导入版本将放弃尚未保存的手填草稿，是否继续？")) return;
    const snapshot = workspace.value;
    const ok = await write((service, options) => service.confirmImport(input, options), "import-confirm", input,
      { expectedVersion: version.value?.versionNo, expectedRowVersion: importBase.value.row }, "导入内容已保存。");
    if (ok) {
      draft.value = copy(input);
      resumeAwaitingSnapshot = workspace.value === snapshot ? snapshot : null;
      loadedVersion = null; dirty.value = false; importDirty.value = false; file.value = null;
      navigate("resume");
    }
  }
  function selectFile(event: Event) { file.value = (event.target as HTMLInputElement).files?.[0] ?? null; }
  async function startImport() {
    if (busy.value) return;
    const input = mode === "demo" ? null : file.value;
    if (mode === "api" && (!input || !/\.pdf$/i.test(input.name) || (input.type && input.type !== "application/pdf"))) {
      report("请选择 PDF 文件。", true); return;
    }
    if (mode === "api" && input) {
      if (input.size === 0) { report("PDF 文件为空，请选择包含文字内容的文件。", true); return; }
      if (input.size > maxImportFileBytes) { report("PDF 文件不能超过 2 MiB（2,097,152 字节）。", true); return; }
    }
    const ok = await write((service, options) => service.startImport(input, options), "import",
      input ? { name: input.name, size: input.size, modified: input.lastModified } : null);
    if (ok) file.value = null;
  }
  async function beginAnalysis() {
    if (busy.value || localLock) return;
    if (workspace.value.capabilities?.analysis === false) {
      report("画像执行器尚未接入。请先在模型配置中保存服务参数。", true); return;
    }
    if (dirty.value && route.value === "resume") { report("有未保存的修改，请先保存。", true); return; }
    if (!version.value) { navigate("resume"); return; }
    const versionId = version.value.id;
    const origin = document.activeElement instanceof HTMLElement ? document.activeElement : null;
    const token = acquire("notice");
    if (token === null) return;
    const request = ++noticeRequest;
    try {
      const notice = await gateway.getNotice();
      if (!disposed && request === noticeRequest) showModal({ type: "notice", notice, versionId }, origin);
    } catch (failure) {
      if (!disposed && request === noticeRequest) report(failureText(failure, "告知读取失败。"), true);
    } finally { if (request === noticeRequest) release(token); }
  }
  async function start() {
    const value = modal.value;
    if (busy.value || value?.type !== "notice") return;
    if (!consentChecked.value) { modalError.value = "请确认已了解数据处理方式。"; return; }
    if (version.value?.id !== value.versionId) { modalError.value = "简历版本已变化，请重新读取分析告知。"; return; }
    const ok = await write(async (service, options) => {
      await service.consent(value.notice.version, { ...options, key: `${options.key}-consent` });
      await service.startAnalysis("FULL_ANALYSIS", options);
    }, "start-analysis", { notice: value.notice.version, versionId: value.versionId }, undefined, undefined, true);
    if (ok) { modal.value = null; navigate("task"); }
  }
  async function submitAnswers(unknown: boolean) {
    const clarification = workspace.value.clarification, currentTask = task.value;
    if (busy.value || !clarification || !currentTask) return;
    const input: Answer[] = clarification.questions.map(question => ({
      questionId: question.id, answerText: unknown ? "" : answers.value[question.id] ?? "",
      answerStatus: unknown ? "UNKNOWN" : "ANSWERED",
    }));
    if (input.some(answer => answer.answerStatus === "ANSWERED" && !answer.answerText.trim())) {
      report("请填写回答，或保留未知。", true); return;
    }
    const ok = await write((service, options) => service.answer(input, options), "answer", input, { expectedRowVersion: currentTask.rowVersion });
    if (ok) answers.value = {};
  }
  async function taskAction(name: "retry" | "cancel") {
    const current = task.value;
    if (!current || busy.value) return;
    await write((service, options) => service[name](options), name, current.id, { expectedRowVersion: current.rowVersion });
  }
  function changeClaim(index: number, state: Claim["userConfirmation"]) {
    if (busy.value || isProfileStale.value) return;
    claims.value = claims.value.map((claim, position) => position === index ? { ...claim, userConfirmation: state } : claim);
    profileDirty.value = true;
  }
  function editClaim(index: number) {
    const claim = claims.value[index];
    if (busy.value || !claim || isProfileStale.value) return;
    claimText.value = claimOriginal.value = claim.statement;
    showModal({ type: "claim", index, claimId: claim.id });
  }
  function saveClaim() {
    const value = modal.value;
    if (busy.value || value?.type !== "claim") return;
    if (!claimText.value.trim()) { modalError.value = "请填写结论。"; return; }
    if (claims.value[value.index]?.id !== value.claimId || isProfileStale.value) {
      modalError.value = "画像已变化，请重新核对结论。"; return;
    }
    claims.value = claims.value.map((claim, index) => index === value.index
      ? { ...claim, statement: claimText.value.trim(), userConfirmation: "CONFIRMED" } : claim);
    profileDirty.value = true; modal.value = null;
  }
  function changeInterest(id: string, checked: boolean) {
    if (busy.value || isProfileStale.value) return;
    preferences.value = { ...preferences.value, interests: checked
      ? [...new Set([...preferences.value.interests, id])] : preferences.value.interests.filter(value => value !== id) };
    profileDirty.value = true;
  }
  function changePreference(key: "locationPreference" | "jobIntent", value: string) {
    if (busy.value || isProfileStale.value) return;
    preferences.value = { ...preferences.value, [key]: value || null }; profileDirty.value = true;
  }
  async function persistProfile() {
    if (busy.value || !profile.value || isProfileStale.value) return false;
    if (!profileBase.value || profileBaselineChanged.value) {
      conflict.value = true; report("画像基线已变化，请先核对当前版本。", true); return false;
    }
    const inputClaims = copy(claims.value), inputPreferences = copy(preferences.value), snapshot = workspace.value;
    const ok = await write((service, options) => service.reviseProfile(inputClaims, inputPreferences, options),
      "profile-revision", { inputClaims, preferences: inputPreferences }, { expectedRowVersion: profileBase.value.head }, "画像修订已保存。");
    if (ok) {
      profileAwaitingSnapshot = workspace.value === snapshot ? snapshot : null;
      loadedProfile = null; profileDirty.value = false; conflict.value = false;
    }
    return ok;
  }
  function reviewProfile() {
    if (!profile.value) return;
    showModal({ type: "sources", sources: profile.value.sources, basis: profile.value.conclusions.map(claim => claim.statement).join("\n") });
  }
  function adoptProfileBaseline() {
    const current = profile.value;
    if (busy.value || !current) return;
    const ids = new Set(current.conclusions.map(claim => claim.id));
    const removed = claims.value.some(claim => !ids.has(claim.id));
    claims.value = copy(current.conclusions.map(claim => claims.value.find(draft => draft.id === claim.id) ?? claim));
    profileBase.value = { id: current.id, head: current.profileHeadRowVersion };
    profileDirty.value = true; conflict.value = false;
    if (removed) report("无法对应的旧结论已排除，请核对后保存。");
  }
  async function confirmProfile() {
    if (busy.value) return;
    if (profileDirty.value) { report("请先保存画像修订。", true); return; }
    const current = profile.value;
    if (!current || claims.value.some(claim => claim.userConfirmation === "PENDING")) {
      report("请逐条认可或拒绝结论。", true); return;
    }
    if (isProfileStale.value || profileBaselineChanged.value) { report("画像基线已变化，请先核对当前版本。", true); return; }
    const ok = await write((service, options) => service.confirmProfile(options), "confirm-profile", current.id,
      { expectedRowVersion: current.profileHeadRowVersion });
    if (ok) { loadedProfile = null; navigate("task"); }
  }
  async function recommendDirections() {
    const current = profile.value;
    if (busy.value || profileDirty.value || isProfileStale.value || !current) return;
    const ok = await write((service, options) => service.startAnalysis("DIRECTION_ONLY", options), "directions-only", current.id);
    if (ok) navigate("task");
  }
  function toggleDirection(id: string, checked: boolean) {
    if (busy.value || directionStale.value) return;
    selection.value = checked ? [...new Set([...selection.value, id])] : selection.value.filter(value => value !== id);
    selectionDirty.value = true;
  }
  async function choose(decision: "SELECTED" | "DECLINED" | "DEFERRED") {
    if (busy.value || directionStale.value || profileDirty.value) return;
    const input = copy(selection.value);
    const ok = await write((service, options) => service.select(decision, input, options), "selection",
      { decision, selection: input }, undefined, "选择已保存。");
    if (ok) selectionDirty.value = false;
  }
  function adoptResumeBaseline() {
    const value = modal.value;
    if (busy.value || value?.type !== "version" || value.version.id !== version.value?.id) return;
    draftBase.value = value.version.versionNo; conflict.value = false; modal.value = null;
    report("草稿已保留，请重新核对并保存。");
  }
  async function deleteData() {
    if (busy.value || modal.value?.type !== "delete") return;
    const ok = await write((service, options) => service.deleteData(options), "delete",
      workspace.value.resume?.id ?? workspace.value.import?.id, undefined, undefined, true);
    if (ok) { clearDrafts(); navigate("privacy"); }
  }
  const beforeUnload = (event: BeforeUnloadEvent) => {
    if (!hasUnsaved.value && !busy.value) return;
    event.preventDefault(); event.returnValue = "";
  };
  onMounted(() => {
    document.title = `${titles[route.value]} · CareerPilot`;
    window.addEventListener("beforeunload", beforeUnload);
    window.addEventListener("careerpilot:session-expired", expire);
    if (mode === "api") {
      const startSession = session, identity = getIdentityEpoch();
      void currentUser().then(value => {
        if (!disposed && startSession === session && identity === getIdentityEpoch()) user.value = value;
      }).catch(() => { if (!disposed && startSession === session) user.value = null; });
    }
  });
  onUnmounted(() => {
    disposed = true; session++; invalidateNotice();
    window.removeEventListener("beforeunload", beforeUnload);
    window.removeEventListener("careerpilot:session-expired", expire);
  });

  return {
    workspace, loading, loadError, refresh, mode, route, navigate, busy, localOperation, user, signIn, signOut,
    version, task, profile, draft, dirty, draftBase, profileBase, conflict, importDraft, importDirty, errors,
    validationAttempt, message, failed, modal, modalOrigin, modalError, modalTitle, modalCandidate, claimText,
    claims, preferences, profileDirty, consentChecked, answers, selection, file, currentSelection,
    isProfileStale, profileBaselineChanged, pending, nextRoute, taskVersion, directionStale,
    showModal, closeModal, updateDraft, save, updateImport, confirmImport, selectFile, startImport,
    beginAnalysis, start, submitAnswers, taskAction, changeClaim, editClaim, saveClaim, changeInterest,
    changePreference, persistProfile, reviewProfile, adoptProfileBaseline, confirmProfile, recommendDirections,
    toggleDirection, choose, adoptResumeBaseline, deleteData,
  };
}

export type CareerPilot = ReturnType<typeof useCareerPilot>;
export const careerPilotKey: InjectionKey<CareerPilot> = Symbol("careerpilot-pages");
export function useCareerPilotContext() {
  const context = inject(careerPilotKey);
  if (!context) throw new Error("CareerPilot pages must be mounted inside App.vue.");
  return context;
}

import { useEffect, useRef, useState } from "react";
import type { FormEvent } from "react";
import logo from "../../design/assets/logo.svg";
import mark from "../../design/assets/logo-mark.svg";
import { emptyContent, latestTask, latestVersion } from "./domain";
import type { Answer, Claim, Direction, Notice, Preferences, ResumeContent, ResumeVersion, Source } from "./domain";
import { useApp } from "./store";
import { gateway } from "./services";
import { validateResume } from "./validation";
import { ResumeEditor } from "./components/ResumeEditor";
import { ResumePreview } from "./components/ResumePreview";
import { ResumeWorkspace } from "./components/ResumeWorkspace";
import { Dialog } from "./components/Dialog";
import { Login } from "./components/Login";
import { ModelSettings } from "./components/ModelSettings";
import { currentUser, logout } from "./auth";
import type { User } from "./auth";

const titles: Record<string, string> = { home: "总览", resume: "我的简历", import: "导入简历", task: "分析进度", profile: "能力画像", directions: "方向探索", privacy: "资料与隐私", models: "模型配置" };
const statusNames = { QUEUED: "已排队", RUNNING: "处理中", WAITING_INPUT: "等待补充", WAITING_CONFIRMATION: "等待确认画像", SUCCEEDED: "分析已完成", FAILED: "分析失败", CANCELLED: "已取消" };
const sourceNames = { FILE_EXTRACT: "原文提取", USER_INPUT: "用户填写", USER_CORRECTION: "用户纠正", CLARIFICATION: "澄清回答" };
type Modal = { type: "notice"; notice: Notice } | { type: "sources"; sources: Source[]; basis: string } | { type: "version"; version: ResumeVersion }
  | { type: "versions" } | { type: "claim"; index: number } | { type: "direction"; entry: Direction } | { type: "delete" };

function useRoute() {
  const read = () => Object.hasOwn(titles, location.hash.slice(1)) ? location.hash.slice(1) : "home";
  const [route, setRoute] = useState(read);
  useEffect(() => {
    const update = () => { setRoute(read()); window.scrollTo(0, 0); };
    window.addEventListener("hashchange", update);
    return () => window.removeEventListener("hashchange", update);
  }, []);
  return route;
}
const navigate = (route: string) => { location.hash = route; };

export function App() {
  const route = useRoute();
  const { workspace, loading, busy, error: loadError, refresh, reset, run, mode } = useApp();
  const [user, setUser] = useState<User | null | undefined>(mode === "demo" ? null : undefined);
  useEffect(() => {
    if (mode !== "api") return;
    let cancelled = false;
    void currentUser().then(value => { if (!cancelled) setUser(value); }).catch(() => { if (!cancelled) setUser(null); });
    return () => { cancelled = true; };
  }, [mode]);
  useEffect(() => {
    if (mode !== "api") return;
    const expire = () => {
      reset(); setUser(null); setDirty(false); setProfileDirty(false); setDraft(emptyContent()); setDraftBase(undefined);
      setClaims([]); setPreferences({ interests: [], locationPreference: null, jobIntent: null }); setAnswers({}); setSelection([]);
      setFile(null); setImportDraft(null); setModal(null); setMessage("");
      loadedVersion.current = loadedProfile.current = loadedImport.current = null;
    };
    window.addEventListener("careerpilot:session-expired",expire);
    return () => window.removeEventListener("careerpilot:session-expired",expire);
  }, [mode]);
  const version = latestVersion(workspace), task = latestTask(workspace), profile = workspace.profile;
  const [draft, setDraft] = useState(emptyContent);
  const [dirty, setDirty] = useState(false);
  const [draftBase, setDraftBase] = useState<number | undefined>();
  const [profileBase, setProfileBase] = useState<{ id: string; head: number } | null>(null);
  const [conflict, setConflict] = useState(false);
  const [importDraft, setImportDraft] = useState<ResumeContent | null>(null);
  const [errors, setErrors] = useState<Record<string, string>>({});
  const [validationAttempt, setValidationAttempt] = useState(0);
  const [message, setMessage] = useState("");
  const [failed, setFailed] = useState(false);
  const [modal, setModal] = useState<Modal | null>(null);
  const [modalError, setModalError] = useState("");
  const [claimText, setClaimText] = useState("");
  const [claims, setClaims] = useState<Claim[]>([]);
  const [preferences, setPreferences] = useState<Preferences>({ interests: [], locationPreference: null, jobIntent: null });
  const [profileDirty, setProfileDirty] = useState(false);
  const [consentChecked, setConsentChecked] = useState(false);
  const [answers, setAnswers] = useState<Record<string, string>>({});
  const [selection, setSelection] = useState<string[]>([]);
  const [file, setFile] = useState<File | null>(null);
  const loadedVersion = useRef<string | null>(null);
  const loadedProfile = useRef<string | null>(null);
  const loadedImport = useRef<string | null>(null);
  useEffect(() => {
    document.title = `${titles[route]} · CareerPilot`;
    document.getElementById("main")?.focus({ preventScroll: true });
    setMessage(""); setErrors({});
  }, [route]);
  useEffect(() => {
    const link = document.createElement("link"); link.rel = "icon"; link.href = mark; link.type = "image/svg+xml";
    document.head.appendChild(link); return () => link.remove();
  }, []);
  useEffect(() => {
    if (version?.id !== loadedVersion.current && !dirty) {
      setDraft(version ? structuredClone(version.content) : emptyContent());
      setDraftBase(version?.versionNo);
      loadedVersion.current = version?.id ?? null;
    }
  }, [version, dirty]);
  useEffect(() => {
    if (profile?.id !== loadedProfile.current) {
      if (!profileDirty) {
        setClaims(structuredClone(profile?.conclusions ?? []));
        setPreferences(structuredClone(profile?.preferences ?? { interests: [], locationPreference: null, jobIntent: null }));
        setProfileBase(profile ? { id: profile.id, head: profile.profileHeadRowVersion } : null);
        loadedProfile.current = profile?.id ?? null;
      }
    }
  }, [profile, profileDirty]);
  useEffect(() => {
    if (workspace.import?.id !== loadedImport.current && workspace.import?.content) {
      setImportDraft(structuredClone(workspace.import.content)); loadedImport.current = workspace.import.id;
    }
  }, [workspace.import]);
  useEffect(() => {
    if (workspace.deletion) {
      setDirty(false); setProfileDirty(false); setDraft(emptyContent()); setDraftBase(undefined); setImportDraft(null); setClaims([]); setPreferences({ interests: [], locationPreference: null, jobIntent: null }); setSelection([]); setAnswers({}); setFile(null);
      loadedVersion.current = loadedProfile.current = loadedImport.current = null;
    }
  }, [workspace.deletion?.id]);
  const currentSelection = workspace.selection?.recommendationId === workspace.recommendation?.id
    && workspace.selection?.profileVersionId === workspace.profile?.id
    && workspace.selection?.catalogSnapshotId === workspace.recommendation?.catalogSnapshotId
    && !workspace.recommendation?.isStale && !workspace.profile?.isStale ? workspace.selection : null;
  useEffect(() => { setSelection(currentSelection?.selectedDirectionIds ?? []); }, [currentSelection?.id, workspace.recommendation?.id]);

  async function action(operation: () => Promise<boolean>, success?: string) {
    setMessage(""); setFailed(false);
    try { const ok = await operation(); if (ok && success) setMessage(success); return ok; }
    catch (failure) {
      setMessage(failure instanceof Error ? failure.message : "操作失败。"); setFailed(true);
      if (failure instanceof Error && "code" in failure && failure.code === "VERSION_CONFLICT") { setConflict(true); await refresh(); }
      return false;
    }
  }
  function showModal(value: Modal) { setModal(value); setModalError(""); setConsentChecked(false); }
  async function signOut() {
    try {
      await logout(); reset(); setUser(null); setDirty(false); setProfileDirty(false); setDraft(emptyContent());
      setClaims([]); setPreferences({ interests: [], locationPreference: null, jobIntent: null });
      setAnswers({}); setSelection([]); setFile(null); setImportDraft(null); setModal(null);
      loadedVersion.current = loadedProfile.current = loadedImport.current = null;
    } catch (failure) { setMessage(failure instanceof Error ? failure.message : "退出失败。"); setFailed(true); }
  }
  function updateDraft(content: ResumeContent) { setDraft(content); setDirty(true); setErrors(previous => Object.keys(previous).length ? validateResume(content) : previous); }
  async function save(event: FormEvent) {
    event.preventDefault();
    const validation = validateResume(draft); setErrors(validation);
    if (Object.keys(validation).length) {
      setValidationAttempt(previous => previous + 1); setMessage("请修正标记的字段。"); setFailed(true); return;
    }
    const ok = await action(() => run((service, options) => service.saveResume(draft, options), "save-resume", draft, { expectedVersion: draftBase }));
    if (ok) { setDirty(false); loadedVersion.current = null; }
  }
  async function beginAnalysis() {
    if (workspace.capabilities?.analysis === false) { setMessage("画像执行器尚未接入。请先在模型配置中保存服务参数。"); setFailed(true); return; }
    if (dirty && route === "resume") { setMessage("有未保存的修改，请先保存。"); setFailed(true); return; }
    if (!version) { navigate("resume"); return; }
    try { showModal({ type: "notice", notice: await gateway.getNotice() }); }
    catch (failure) { setMessage(failure instanceof Error ? failure.message : "告知读取失败。"); setFailed(true); }
  }
  async function start() {
    if (modal?.type !== "notice") return;
    if (!consentChecked) { setModalError("请确认已了解数据处理方式。"); return; }
    try {
      const ok = await run(async (service, options) => { await service.consent(modal.notice.version, { ...options, key: `${options.key}-consent` }); await service.startAnalysis("FULL_ANALYSIS", options); }, "start-analysis", { notice: modal.notice.version, versionId: version?.id });
      if (ok) { setModal(null); navigate("task"); }
    } catch (failure) { setModalError(failure instanceof Error ? failure.message : "创建任务失败。"); }
  }
  async function submitAnswers(unknown: boolean) {
    if (!workspace.clarification || !task) return;
    const input: Answer[] = workspace.clarification.questions.map(question => ({ questionId: question.id, answerText: unknown ? "" : answers[question.id] ?? "", answerStatus: unknown ? "UNKNOWN" : "ANSWERED" }));
    if (input.some(answer => answer.answerStatus === "ANSWERED" && !answer.answerText.trim())) { setMessage("请填写回答，或保留未知。"); setFailed(true); return; }
    await action(() => run((service, options) => service.answer(input, options), "answer", input, { expectedRowVersion: task.rowVersion }));
  }
  function changeClaim(index: number, state: Claim["userConfirmation"]) {
    setClaims(previous => previous.map((claim, position) => position === index ? { ...claim, userConfirmation: state } : claim)); setProfileDirty(true);
  }
  async function persistProfile(inputClaims = claims) {
    if (!profile) return false;
    if (!profileBase || profileBase.id !== profile.id || profileBase.head !== profile.profileHeadRowVersion) { setConflict(true); setMessage("画像基线已变化，请先核对当前版本。"); setFailed(true); return false; }
    const ok = await action(() => run((service, options) => service.reviseProfile(inputClaims, preferences, options), "profile-revision", { inputClaims, preferences }, { expectedRowVersion: profileBase.head }), "画像修订已保存。");
    if (ok) { setProfileDirty(false); loadedProfile.current = null; }
    return ok;
  }
  async function confirmProfile() {
    if (profileDirty) { setMessage("请先保存画像修订。"); setFailed(true); return; }
    if (!profile || claims.some(claim => claim.userConfirmation === "PENDING")) { setMessage("请逐条认可或拒绝结论。"); setFailed(true); return; }
    const ok = await action(() => run((service, options) => service.confirmProfile(options), "confirm-profile", profile.id, { expectedRowVersion: profile.profileHeadRowVersion }));
    if (ok) { loadedProfile.current = null; navigate("task"); }
  }
  async function choose(decision: "SELECTED" | "DECLINED" | "DEFERRED") {
    await action(() => run((service, options) => service.select(decision, selection, options), "selection", { decision, selection }), "选择已保存。");
  }
  const feedback = message ? <p className={`feedback ${failed ? "error" : ""}`} role={failed ? "alert" : "status"}>{message}</p> : null;
  const activeKey = route === "import" ? "resume" : route === "task" ? "profile" : route;
  const nav = (mobile = false) => <nav aria-label={mobile ? "移动导航" : "主导航"} className={mobile ? "mobile-nav" : "main-nav"}>{["home", "resume", "profile", "directions"].map(key => <a key={key} href={`#${key}`} aria-current={activeKey === key ? "page" : undefined}>{mobile ? ({ home: "总览", resume: "简历", profile: "画像", directions: "方向" })[key] : titles[key]}</a>)}</nav>;
  const button = (label: string, click: () => void, primary = false, disabled = busy) => <button className={`btn ${primary ? "btn-primary" : "btn-secondary"}`} type="button" onClick={click} disabled={disabled}>{label}</button>;
  const empty = (text: string, target: string, label: string) => <><p>{text}</p>{button(label, () => navigate(target), true)}</>;
  const isProfileStale = profile?.isStale || (profile && profile.resumeVersionId !== version?.id);
  const pending = task && !["SUCCEEDED", "FAILED", "CANCELLED"].includes(task.status);
  const nextRoute = task?.status === "WAITING_CONFIRMATION" ? "profile" : task?.status === "SUCCEEDED" ? "directions" : "task";

  function page() {
    if (route === "models") return mode === "api" ? <ModelSettings /> : <p>模型配置需要后端服务，请切换 API 模式。</p>;
    if (route === "home") return <>
      {task && <section className="current-task"><div><strong>简历 v{workspace.versions.find(v => v.id === task.resumeVersionId)?.versionNo ?? "—"}</strong><p>{task.isStale ? "输入已过期" : statusNames[task.status]}</p></div>{button(task.isStale ? "重新分析" : "继续", task.isStale ? () => void beginAnalysis() : () => navigate(nextRoute), true)}</section>}
      <div className="actions">{button("导入简历", () => navigate("import"), !task)}{button(version ? "编辑简历" : "制作简历", () => navigate("resume"))}</div>{feedback}
    </>;
    if (route === "resume") return <>
      {mode === "demo" && !version && <p className="input-note">仅填写合成资料，刷新后清除。</p>}
      {dirty && version?.versionNo !== draftBase && <p className="feedback error">服务器已有新版本，当前草稿保留；请查看版本记录后重新核对。</p>}
      <ResumeWorkspace content={draft} onChange={updateDraft} errors={errors} validationAttempt={validationAttempt} busy={busy} dirty={dirty} version={version?.versionNo}
        onSave={event => void save(event)} onVersions={workspace.versions.length ? () => showModal({ type: "versions" }) : undefined}
        onAnalyze={version ? () => void beginAnalysis() : undefined} feedback={feedback} />
    </>;
    if (route === "import") {
      if (workspace.capabilities?.resumeImport === false) return empty("文件解析尚未接入。", "resume", "手工填写");
      const resource = workspace.import;
      return <>
        {resource?.status === "FAILED" && <p className="feedback error" role="alert">{resource.safeMessage ?? "解析失败，请重试或手工填写。"}</p>}
        {resource && ["UPLOADED", "PARSING"].includes(resource.status) ? <p role="status">{resource.status === "UPLOADED" ? "已接收，等待解析。" : "正在提取内容…"}</p> : resource?.status === "READY" && importDraft ? <>
          <div className="editor-layout"><section><h2>原文片段</h2>{resource.sources.map(source => <blockquote key={source.id}><strong>{source.locator}</strong><p>{source.text}</p></blockquote>)}</section>
            <form onSubmit={event => {
              event.preventDefault(); const validation = validateResume(importDraft); setErrors(validation); if (Object.keys(validation).length) return;
              if (dirty && !window.confirm("采用导入版本将放弃尚未保存的手填草稿，是否继续？")) return;
              void action(() => run((service, options) => service.confirmImport(importDraft, options), "import-confirm", importDraft, { expectedVersion: version?.versionNo, expectedRowVersion: resource.rowVersion }), "导入内容已保存。").then(ok => { if (ok) { setDirty(false); loadedVersion.current = null; navigate("resume"); } });
            }}><h2>核对字段</h2><ResumeEditor content={importDraft} onChange={setImportDraft} errors={errors} disabled={busy} prefix="import" />{feedback}<button className="btn btn-primary" disabled={busy}>确认并保存</button></form>
          </div></> : resource?.status === "CONFIRMED" ? empty("简历已保存。", "resume", "查看简历") : <form onSubmit={event => {
            event.preventDefault();
            if (mode === "api" && (!file || !/\.pdf$/i.test(file.name) || (file.type && file.type !== "application/pdf"))) { setMessage("请选择 PDF 文件。"); setFailed(true); return; }
            void action(() => run((service, options) => service.startImport(mode === "demo" ? null : file, options), "import", mode === "demo" ? null : { name: file?.name, size: file?.size, modified: file?.lastModified }));
          }}>
            {mode === "demo" ? <p className="input-note">演示模式只使用合成 PDF，不读取设备文件。</p> : <label className="field"><span>PDF 文件</span><input type="file" accept=".pdf,application/pdf" onChange={event => setFile(event.target.files?.[0] ?? null)} disabled={busy} /></label>}
            {feedback}<div className="actions"><button className="btn btn-primary" type="submit" disabled={busy}>{busy ? "提交中…" : mode === "demo" ? "导入 PDF 样例" : "上传文件"}</button>{button("手工填写", () => navigate("resume"))}</div>
          </form>}
      </>;
    }
    if (route === "task") {
      if (!version) return empty("请先保存简历。", "resume", "填写简历");
      if (!task) return <>{button("开始分析", () => void beginAnalysis(), true)}{feedback}</>;
      return <><p className="meta" role="status">简历 v{workspace.versions.find(v => v.id === task.resumeVersionId)?.versionNo} · {statusNames[task.status]}</p>
        {task.isStale ? <>{empty("输入已过期。", "resume", "查看当前简历")}{button("重新分析", () => void beginAnalysis(), true)}</> : task.status === "WAITING_INPUT" && workspace.clarification ? <form onSubmit={event => { event.preventDefault(); void submitAnswers(false); }}>
          {workspace.clarification.questions.map(question => <label className="field" key={question.id}><span>{question.target}</span><textarea maxLength={4000} value={answers[question.id] ?? ""} onChange={event => setAnswers(previous => ({ ...previous, [question.id]: event.target.value }))} /><small>{question.reason}</small></label>)}
          {feedback}<div className="actions"><button className="btn btn-primary" disabled={busy}>提交并继续</button>{button("保留未知", () => void submitAnswers(true))}</div>
        </form> : task.status === "WAITING_CONFIRMATION" ? button("查看画像草稿", () => navigate("profile"), true)
          : task.status === "SUCCEEDED" ? button("查看方向建议", () => navigate("directions"), true)
          : task.status === "FAILED" ? <><p role="alert" className="feedback error">{task.safeMessage ?? "分析失败，未保存结果。"}</p>{button("重试", () => void action(() => run((service, options) => service.retry(options), "retry", task.id, { expectedRowVersion: task.rowVersion })), true)}</>
          : task.status === "CANCELLED" ? button("重新分析", () => void beginAnalysis(), true) : <p role="status">正在处理…</p>}
        {pending && !task.isStale && <div className="actions">{button("取消任务", () => void action(() => run((service, options) => service.cancel(options), "cancel", task.id, { expectedRowVersion: task.rowVersion })))}</div>}
        {task.status !== "WAITING_INPUT" && feedback}
      </>;
    }
    if (route === "profile") {
      if (!profile) return empty(version ? "尚未生成画像。" : "请先保存简历。", version ? "task" : "resume", version ? "查看分析进度" : "填写简历");
      return <>
        <p className="meta">{profile.status === "CONFIRMED" ? "已确认" : "待确认"}{isProfileStale ? " · 已过期" : ""}</p>
        {isProfileStale && <p className="feedback error">画像对应旧简历，不能作为当前推荐输入。</p>}
        <div className="profile-layout"><section>
          {claims.map((claim, index) => <article className={`claim ${claim.userConfirmation === "REJECTED" ? "rejected" : ""}`} key={claim.id}>
            <p className="meta">{claim.sourceTypes.map(type => sourceNames[type]).join("、")} · {claim.isInference ? "模型推断" : "明确自述"} · {({ PENDING: "待核对", CONFIRMED: "已认可", REJECTED: "已拒绝" })[claim.userConfirmation]}</p>
            <h3>{claim.statement}</h3><div className="claim-actions">
              <button className="btn btn-text" onClick={() => showModal({ type: "sources", sources: profile.sources.filter(source => claim.evidenceRefs.includes(source.id)), basis: claim.basis })}>证据</button>
              {!isProfileStale && <div className="actions">
                {button("认可", () => changeClaim(index, "CONFIRMED"), false, busy || claim.userConfirmation === "CONFIRMED")}
                {button("纠正", () => { setClaimText(claim.statement); showModal({ type: "claim", index }); })}
                {button(claim.userConfirmation === "REJECTED" ? "恢复" : "拒绝", () => changeClaim(index, claim.userConfirmation === "REJECTED" ? "PENDING" : "REJECTED"))}
              </div>}
            </div></article>)}
          {profile.unknowns.length > 0 && <section className="unknowns"><h2>未知项</h2>{profile.unknowns.map((text, index) => <p key={index}>{text}</p>)}</section>}
        </section><aside><h2>兴趣与偏好</h2>
          <fieldset className="interest-list" disabled={busy || !!isProfileStale}><legend>想了解的方向（可多选）</legend>{[{ id: "backend", name: "Java 后端" }, { id: "fullstack", name: "全栈开发" }, { id: "agent", name: "Agent 应用开发" }].map(entry => <label className="check-label" key={entry.id}><input type="checkbox" checked={preferences.interests.includes(entry.id)} onChange={event => { setPreferences(previous => ({ ...previous, interests: event.target.checked ? [...previous.interests, entry.id] : previous.interests.filter(id => id !== entry.id) })); setProfileDirty(true); }} />{entry.name}</label>)}</fieldset>
          <label className="field"><span>地点偏好（可选）</span><input value={preferences.locationPreference ?? ""} maxLength={4000} disabled={!!isProfileStale || busy} onChange={event => { setPreferences(previous => ({ ...previous, locationPreference: event.target.value || null })); setProfileDirty(true); }} /></label>
          <label className="field"><span>求职意愿（可选）</span><input value={preferences.jobIntent ?? ""} maxLength={4000} disabled={!!isProfileStale || busy} onChange={event => { setPreferences(previous => ({ ...previous, jobIntent: event.target.value || null })); setProfileDirty(true); }} /></label>
          {feedback}
          {conflict && (profileBase?.id !== profile.id || profileBase?.head !== profile.profileHeadRowVersion) && <div><p>草稿基线已变化。</p>{button("核对当前画像", () => { showModal({ type: "sources", sources: profile.sources, basis: profile.conclusions.map(claim => claim.statement).join("\n") }); })}{button("核对后重新采用当前基线", () => {
            const currentIds = new Set(profile.conclusions.map(claim => claim.id));
            setClaims(profile.conclusions.map(current => claims.find(draft => draft.id === current.id) ?? current));
            setProfileBase({ id: profile.id, head: profile.profileHeadRowVersion }); setConflict(false);
            if (claims.some(claim => !currentIds.has(claim.id))) setMessage("无法对应的旧结论已排除，请核对后保存。");
          })}</div>}
          <div className="actions">{!isProfileStale && button("保存画像修订", () => void persistProfile(), false, busy || !profileDirty)}
            {isProfileStale ? button("重新分析", () => void beginAnalysis(), true) : profile.status === "DRAFT" ? button("确认画像", () => void confirmProfile(), true) : button("重新推荐方向", () => void action(() => run((service, options) => service.startAnalysis("DIRECTION_ONLY", options), "directions-only", profile.id)).then(ok => { if (ok) navigate("task"); }), true, busy || profileDirty)}</div>
        </aside></div>
      </>;
    }
    if (route === "directions") {
      if (profileDirty) return empty("有未保存的画像修订，请先核对。", "profile", "查看画像");
      if (!profile || profile.status !== "CONFIRMED") return empty("请先确认画像。", profile ? "profile" : "task", profile ? "查看画像" : "查看分析进度");
      if (!workspace.recommendation || !workspace.catalog) return empty("方向建议尚未生成。", "task", "查看分析进度");
      const stale = workspace.recommendation.isStale || isProfileStale;
      return <><p className="input-note">{workspace.recommendation.disclaimer}</p>{stale && <p className="feedback error">结果已过期，不能保存当前选择。</p>}{workspace.recommendation.emptyReason && <p>{workspace.recommendation.emptyReason}</p>}
        <section className="direction-list">{workspace.catalog.entries.map(entry => {
          const candidate = workspace.recommendation!.candidates.find(c => c.directionId === entry.directionId);
          return <article className="direction-row" key={entry.directionId}><div className="row"><h2>{entry.name}</h2><span className="meta">{candidate ? "候选" : "目录方向"} · {entry.referenceStatus === "NEEDS_VERIFICATION" ? "参考待验证" : "有参考来源"}</span></div><p>{entry.description}</p>
            <div className="actions"><button className="btn btn-text" onClick={() => showModal({ type: "direction", entry })}>依据与未知项</button><label className="check-label"><input type="checkbox" checked={selection.includes(entry.directionId)} disabled={!!stale || busy} onChange={event => setSelection(previous => event.target.checked ? [...previous, entry.directionId] : previous.filter(id => id !== entry.directionId))} />感兴趣</label></div>
          </article>;
        })}</section>
        {feedback}{currentSelection && <p role="status" className="meta">已保存：{currentSelection.decision === "DEFERRED" ? "暂不选择" : currentSelection.decision === "DECLINED" ? "拒绝推荐" : currentSelection.selectedDirectionIds.map(id => workspace.catalog?.entries.find(e => e.directionId === id)?.name).join("、")}</p>}
        {!stale && <div className="selection-actions"><span>已选择 {selection.length} 个方向</span><div className="actions">{button("暂不选择", () => void choose("DEFERRED"))}{button("拒绝推荐", () => void choose("DECLINED"))}{button("保存选择", () => void choose("SELECTED"), true)}</div></div>}
      </>;
    }
    return <>
      {mode === "api" && user && <div className="row"><span className="meta">{user.username}</span>{button("退出登录", () => void signOut())}</div>}
      {mode === "demo" && <p className="input-note">当前为内存演示，刷新后清除。</p>}
      <dl className="data-list"><div><dt>简历</dt><dd>{version ? `v${version.versionNo}` : "未保存"}</dd></div><div><dt>画像</dt><dd>{profile ? profile.status === "CONFIRMED" ? "已确认" : "待确认" : "暂无"}</dd></div><div><dt>方向选择</dt><dd>{workspace.selection ? "已记录" : "未保存"}</dd></div></dl>
      {workspace.deletion && <p role="status">{workspace.deletion.status === "COMPLETED" ? "清理已完成。" : workspace.deletion.status === "FAILED" ? workspace.deletion.safeMessage ?? "清理失败，请稍后重试。" : "正在清理…"}</p>}
      {feedback}{(workspace.resume || workspace.import) && button("删除资料", () => showModal({ type: "delete" }))}
    </>;
  }
  function modalContent() {
    if (!modal) return null;
    if (modal.type === "notice") return <><p>用途：{modal.notice.purpose}</p><p>模型服务：{modal.notice.provider}</p><p>保留规则：{modal.notice.retention}</p><label className="check-label"><input type="checkbox" checked={consentChecked} onChange={event => setConsentChecked(event.target.checked)} />我已了解处理方式。</label>{modalError && <p role="alert" className="feedback error">{modalError}</p>}<div className="actions">{button("开始分析", () => void start(), true)}</div></>;
    if (modal.type === "sources") return <><p>用户自述，未独立核验。</p>{modal.sources.map(source => <blockquote key={source.id}><strong>{source.locator} · {sourceNames[source.originType]}</strong><p>{source.text}</p></blockquote>)}<p>{modal.basis}</p></>;
    if (modal.type === "versions") return <ul className="version-list">{workspace.versions.map(item => <li key={item.id}><div><strong>简历 v{item.versionNo}</strong><small>{item.content.basic.displayName}</small></div>{button("查看", () => showModal({ type: "version", version: item }))}</li>)}</ul>;
    if (modal.type === "version") return <><ResumePreview content={modal.version.content} />{conflict && dirty && modal.version.id === version?.id && button("核对后采用此版本为保存基线", () => { setDraftBase(modal.version.versionNo); setConflict(false); setModal(null); setMessage("草稿已保留，请重新核对并保存。"); })}</>;
    if (modal.type === "claim") return <><label className="field"><span>结论</span><textarea value={claimText} maxLength={4000} onChange={event => setClaimText(event.target.value)} /></label>{modalError && <p role="alert" className="feedback error">{modalError}</p>}{button("保存纠正", () => {
      if (!claimText.trim()) { setModalError("请填写结论。"); return; }
      const revised = claims.map((claim, index) => index === modal.index ? { ...claim, statement: claimText.trim(), userConfirmation: "CONFIRMED" as const } : claim);
      setClaims(revised); setProfileDirty(true); setModal(null);
    }, true)}</>;
    if (modal.type === "direction") {
      const candidate = workspace.recommendation?.candidates.find(c => c.directionId === modal.entry.directionId);
      return <><h3>支持依据</h3>{candidate?.supportingReasons.length ? candidate.supportingReasons.map((reason, index) => <p key={index}>{reason.text}</p>) : <p>暂无相关依据。</p>}<h3>缺口与未知项</h3>{[...(candidate?.gaps ?? []), ...(candidate?.unknowns ?? modal.entry.requirements)].map((value, index) => <p key={index}>{value}</p>)}<h3>目录来源</h3><p>版本 {modal.entry.version} · {modal.entry.referenceStatus === "NEEDS_VERIFICATION" ? "待验证" : "有参考来源"}</p>{modal.entry.references.map((reference, index) => <p key={index}>{reference.title}{reference.url ? ` · ${reference.url}` : ""}</p>)}</>;
    }
    return <><p>将删除简历全部版本、文件、画像、补充、推荐和选择，无法撤销。</p>{modalError && <p role="alert" className="feedback error">{modalError}</p>}<div className="actions"><button className="btn btn-danger" disabled={busy} onClick={() => {
      void run((service, options) => service.deleteData(options), "delete", workspace.resume?.id ?? workspace.import?.id).then(ok => { if (ok) { setModal(null); navigate("privacy"); } }).catch(failure => setModalError(failure instanceof Error ? failure.message : "删除请求失败。"));
    }}>确认删除</button></div></>;
  }
  const modalTitle = modal?.type === "notice" ? "分析告知" : modal?.type === "sources" ? "证据" : modal?.type === "versions" ? "版本记录" : modal?.type === "version" ? `简历 v${modal.version.versionNo}` : modal?.type === "claim" ? "纠正结论" : modal?.type === "direction" ? `${modal.entry.name} · 依据与未知项` : "删除资料？";
  if (mode === "api" && user === undefined) return <main><p role="status">正在检查会话…</p></main>;
  if (mode === "api" && !user) return <Login onLogin={next => {
    reset(); setDirty(false); setDraft(emptyContent()); setDraftBase(undefined); setClaims([]); setProfileDirty(false); setModal(null); setUser(next); loadedVersion.current = loadedProfile.current = loadedImport.current = null; void refresh();
  }} />;
  return <>
    <a className="skip-link" href="#main" onClick={event => { event.preventDefault(); document.getElementById("main")?.focus(); }}>跳到主要内容</a>
    <aside className="sidebar"><a className="brand" href="#home"><img src={logo} alt="CareerPilot" /></a>{nav()}<div className="sidebar-utilities"><a href="#models">模型配置</a><a className="privacy-link" href="#privacy">资料与隐私</a></div></aside>
    <div className="app-shell"><header className="topbar"><a className="mobile-brand" href="#home"><img src={logo} alt="CareerPilot" /></a>{mode === "demo" && <span className="mode-label">演示模式 · 内存数据 · 非真实 AI</span>}<div className="mobile-privacy"><a href="#models">模型配置</a><a href="#privacy">资料与隐私</a></div></header>
      <main id="main" className={route === "resume" ? "resume-page" : undefined} tabIndex={-1}><h1>{titles[route]}</h1>{loading ? <p role="status">正在读取…</p> : loadError ? <><p className="feedback error" role="alert">{loadError}</p>{button("重新读取", () => void refresh(), true)}</> : page()}</main>
    </div>{nav(true)}
    {modal && <Dialog title={modalTitle} onClose={() => { if (!busy) setModal(null); }}>{modalContent()}</Dialog>}
  </>;
}

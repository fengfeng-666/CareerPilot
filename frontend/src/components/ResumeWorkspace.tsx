import { useEffect, useId, useRef, useState } from "react";
import type { FormEvent, ReactNode } from "react";
import type { ResumeContent } from "../domain";
import { ResumeEditor } from "./ResumeEditor";
import { ResumePreview } from "./ResumePreview";

export const resumeSections = [
  { key: "basic", label: "基本信息" },
  { key: "education", label: "教育经历" },
  { key: "skills", label: "专业技能" },
  { key: "projects", label: "项目经历" },
  { key: "experiences", label: "实习与其他经历" },
  { key: "links", label: "作品链接" },
] as const;
export type ResumeSection = typeof resumeSections[number]["key"];

interface Props {
  content: ResumeContent;
  onChange: (content: ResumeContent) => void;
  errors: Record<string, string>;
  validationAttempt: number;
  onSave: (event: FormEvent) => void;
  busy: boolean;
  dirty: boolean;
  version?: number;
  onVersions?: () => void;
  onAnalyze?: () => void;
  feedback: ReactNode;
}
export function ResumeWorkspace({ content, onChange, errors, validationAttempt, onSave, busy, dirty, version, onVersions, onAnalyze, feedback }: Props) {
  const [section, setSection] = useState<ResumeSection>("basic");
  const [view, setView] = useState<"edit" | "preview">("edit");
  const formId = `resume-form-${useId()}`;
  const editor = useRef<HTMLDivElement>(null);
  const pendingFocus = useRef<ResumeSection | null>(null);
  useEffect(() => {
    const first = Object.keys(errors)[0];
    if (!first) return;
    const target = first.split(".")[0] as ResumeSection;
    if (resumeSections.some(item => item.key === target)) { pendingFocus.current = target; setSection(target); }
    setView("edit");
  }, [validationAttempt]);
  useEffect(() => {
    if (!pendingFocus.current || view !== "edit" || section !== pendingFocus.current) return;
    const frame = requestAnimationFrame(() => {
      const field = editor.current?.querySelector<HTMLElement>('[aria-invalid="true"]');
      field?.focus();
      field?.scrollIntoView({ block: "nearest" });
      pendingFocus.current = null;
    });
    return () => cancelAnimationFrame(frame);
  }, [section, view, validationAttempt]);
  return <section className="resume-workspace" data-view={view} aria-label="简历编辑工作区">
    <header className="resume-toolbar">
      <div className="resume-save-state" role="status">
        {version && <span>简历 v{version}</span>}
        <span>{busy ? "正在提交…" : dirty ? "有未保存修改" : version ? "已保存" : "未保存"}</span>
      </div>
      <div className="actions">
        <div className="resume-view-toggle" aria-label="编辑与预览">
          <button type="button" className="btn btn-secondary" aria-pressed={view === "edit"} onClick={() => setView("edit")}>编辑</button>
          <button type="button" className="btn btn-secondary" aria-pressed={view === "preview"} onClick={() => setView("preview")}>预览</button>
        </div>
        {onVersions && <button type="button" className="btn btn-secondary" onClick={onVersions} disabled={busy}>版本记录</button>}
        <button form={formId} type="submit" className="btn btn-primary" disabled={busy}>{busy ? "提交中…" : version ? "保存新版本" : "保存简历"}</button>
        {onAnalyze && <button type="button" className="btn btn-secondary" onClick={onAnalyze} disabled={busy}>开始画像分析</button>}
      </div>
    </header>
    {feedback && <div className="resume-workspace-feedback">{feedback}</div>}
    <div className="resume-columns">
      <nav className="resume-module-nav" aria-label="简历模块">
        {resumeSections.map(item => <button key={item.key} type="button" className="resume-module-button" aria-current={section === item.key ? "step" : undefined} onClick={() => {
          setSection(item.key); setView("edit");
          editor.current?.scrollTo({ top: 0 });
        }}>
          <span>{item.label}</span>{Object.keys(errors).some(key => key === item.key || key.startsWith(`${item.key}.`)) && <span className="module-error">需修正</span>}
        </button>)}
      </nav>
      <div className="resume-edit-pane" ref={editor}>
        <form id={formId} noValidate onSubmit={onSave}>
          <ResumeEditor content={content} onChange={onChange} errors={errors} disabled={busy} section={section} />
        </form>
      </div>
      <aside className="resume-preview-pane" aria-label="简历预览">
        <ResumePreview content={content} />
      </aside>
    </div>
  </section>;
}

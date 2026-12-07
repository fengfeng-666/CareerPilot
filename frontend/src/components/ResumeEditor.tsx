import { useId } from "react";
import type { ReactNode } from "react";
import { newId } from "../domain";
import type {
  Education,
  Experience,
  Project,
  ResumeContent,
  ResumeLink,
  Skill,
  StudyStatus,
} from "../domain";
import type { ResumeSection } from "./ResumeWorkspace";

export interface ResumeEditorProps {
  content: ResumeContent;
  onChange: (content: ResumeContent) => void;
  errors?: Record<string, string>;
  disabled?: boolean;
  prefix?: string;
  section?: ResumeSection;
}

type CollectionKey = "education" | "skills" | "projects" | "experiences" | "links";
type FieldType = "text" | "email" | "tel" | "url" | "date" | "textarea";
type FieldOptions = {
  type?: FieldType;
  required?: boolean;
  options?: readonly { value: string; label: string }[];
};

const studyStatusOptions: readonly { value: StudyStatus; label: string }[] = [
  { value: "UNKNOWN", label: "未知" },
  { value: "IN_STUDY", label: "在读" },
  { value: "GRADUATED", label: "已毕业" },
  { value: "OTHER", label: "其他" },
];

function isStudyStatus(value: string): value is StudyStatus {
  return studyStatusOptions.some((option) => option.value === value);
}

function hasText(value: string | null): boolean {
  return Boolean(value?.trim());
}

function patchItem<T extends object>(items: readonly T[], index: number, patch: Partial<T>): T[] {
  return items.map((item, itemIndex) => itemIndex === index ? { ...item, ...patch } : item);
}

function confirmRemoval(hasContent: boolean, label: string): boolean {
  return !hasContent || window.confirm(`删除${label}？仅移除当前未保存的编辑内容，不会删除已保存的简历。`);
}

function Field({
  id, label, value, onChange, error, disabled, type = "text", required = false, options,
}: FieldOptions & {
  id: string;
  label: string;
  value: string;
  onChange: (value: string) => void;
  error: string | undefined;
  disabled: boolean;
}) {
  const attributes = {
    id,
    value,
    disabled,
    required,
    "aria-invalid": error ? true as const : undefined,
    "aria-describedby": error ? `${id}-error` : undefined,
  };

  return (
    <div className="field">
      <label htmlFor={id}>{label}{required ? "（必填）" : ""}</label>
      {options ? (
        <select {...attributes} onChange={(event) => onChange(event.currentTarget.value)}>
          {options.map((option) => (
            <option key={option.value} value={option.value}>{option.label}</option>
          ))}
        </select>
      ) : type === "textarea" ? (
        <textarea {...attributes} maxLength={4000} onChange={(event) => onChange(event.currentTarget.value)} />
      ) : (
        <input {...attributes} type={type} maxLength={4000} onChange={(event) => onChange(event.currentTarget.value)} />
      )}
      {error && <p id={`${id}-error`} className="field-error">{error}</p>}
    </div>
  );
}

function EditorSection({
  id, title, onAdd, disabled, error, children,
}: {
  id: string;
  title: string;
  onAdd?: () => void;
  disabled: boolean;
  error: string | undefined;
  children: ReactNode;
}) {
  return (
    <section
      className="editor-section"
      aria-labelledby={`${id}-heading`}
      aria-invalid={error ? true : undefined}
      aria-describedby={error ? `${id}-error` : undefined}
    >
      <div className="entry-heading">
        <h2 id={`${id}-heading`}>{title}</h2>
        {onAdd && (
          <button type="button" className="btn btn-secondary" disabled={disabled} onClick={onAdd}>
            添加{title}
          </button>
        )}
      </div>
      {error && <p id={`${id}-error`} className="field-error">{error}</p>}
      {children}
    </section>
  );
}

function Entry({
  id, title, disabled, error, onRemove, children,
}: {
  id: string;
  title: string;
  disabled: boolean;
  error: string | undefined;
  onRemove: () => void;
  children: ReactNode;
}) {
  return (
    <div
      id={id}
      className="entry"
      role="group"
      aria-labelledby={`${id}-heading`}
      aria-invalid={error ? true : undefined}
      aria-describedby={error ? `${id}-error` : undefined}
    >
      <div className="entry-heading">
        <h3 id={`${id}-heading`}>{title}</h3>
        <button type="button" className="btn btn-text" disabled={disabled} onClick={onRemove}>
          删除{title}
        </button>
      </div>
      {error && <p id={`${id}-error`} className="field-error">{error}</p>}
      {children}
    </div>
  );
}

function StringListEditor({
  id, title, itemLabel, path, values, onChange, errors, disabled,
}: {
  id: string;
  title: string;
  itemLabel: string;
  path: string;
  values: readonly string[];
  onChange: (values: string[]) => void;
  errors: Record<string, string>;
  disabled: boolean;
}) {
  const error = errors[path];
  return (
    <div
      className="editor-section"
      role="group"
      aria-labelledby={`${id}-heading`}
      aria-invalid={error ? true : undefined}
      aria-describedby={error ? `${id}-error` : undefined}
    >
      <div className="entry-heading">
        <h4 id={`${id}-heading`}>{title}</h4>
        <button
          type="button"
          className="btn btn-secondary"
          disabled={disabled}
          onClick={() => { if (!disabled) onChange([...values, ""]); }}
        >
          添加{itemLabel}
        </button>
      </div>
      {error && <p id={`${id}-error`} className="field-error">{error}</p>}
      {values.map((value, index) => (
        <div className="entry" key={`${id}-${index}`}>
          <Field
            id={`${id}.${index}`}
            label={`${itemLabel} ${index + 1}`}
            value={value}
            type={itemLabel === "成果" ? "textarea" : "text"}
            disabled={disabled}
            error={errors[`${path}.${index}`]}
            onChange={(next) => {
              if (!disabled) onChange(values.map((item, itemIndex) => itemIndex === index ? next : item));
            }}
          />
          <button
            type="button"
            className="btn btn-text"
            disabled={disabled}
            onClick={() => {
              if (!disabled && confirmRemoval(hasText(value), `${itemLabel} ${index + 1}`)) {
                onChange(values.filter((_, itemIndex) => itemIndex !== index));
              }
            }}
          >
            删除{itemLabel} {index + 1}
          </button>
        </div>
      ))}
    </div>
  );
}

export function ResumeEditor({
  content, onChange, errors = {}, disabled = false, prefix, section,
}: ResumeEditorProps) {
  const instanceId = useId();
  const baseId = `${prefix ? `${prefix}-` : ""}resume-editor-${instanceId}`;
  const fieldId = (path: string) => `${baseId}-${path}`;

  const updateCollection = <K extends CollectionKey,>(key: K, values: ResumeContent[K]) => {
    if (!disabled) {
      const added = values.length > content[key].length;
      onChange({ ...content, [key]: values });
      if (added) requestAnimationFrame(() => {
        document.getElementById(fieldId(`${key}.${values.length - 1}`))?.querySelector<HTMLElement>("input,textarea,select")?.focus();
      });
    }
  };
  const changeEducation = (index: number, patch: Partial<Education>) =>
    updateCollection("education", patchItem(content.education, index, patch));
  const changeSkill = (index: number, patch: Partial<Skill>) =>
    updateCollection("skills", patchItem(content.skills, index, patch));
  const changeProject = (index: number, patch: Partial<Project>) =>
    updateCollection("projects", patchItem(content.projects, index, patch));
  const changeExperience = (index: number, patch: Partial<Experience>) =>
    updateCollection("experiences", patchItem(content.experiences, index, patch));
  const changeLink = (index: number, patch: Partial<ResumeLink>) =>
    updateCollection("links", patchItem(content.links, index, patch));

  const remove = (hasContent: boolean, label: string, action: () => void) => {
    if (!disabled && confirmRemoval(hasContent, label)) action();
  };
  const field = (
    path: string, label: string, value: string | null,
    onEdit: (value: string) => void, options: FieldOptions = {},
  ) => (
    <Field
      {...options}
      id={fieldId(path)}
      label={label}
      value={value ?? ""}
      onChange={onEdit}
      error={errors[path]}
      disabled={disabled}
    />
  );
  const stringList = (
    path: string, title: string, itemLabel: string, values: readonly string[],
    onEdit: (values: string[]) => void,
  ) => (
    <StringListEditor
      id={fieldId(path)}
      title={title}
      itemLabel={itemLabel}
      path={path}
      values={values}
      onChange={onEdit}
      errors={errors}
      disabled={disabled}
    />
  );

  return (
    <>
      {(!section || section === "basic") && <EditorSection id={fieldId("basic")} title="基本信息" disabled={disabled} error={errors.basic}>
        <div className="form-grid">
          {field("basic.displayName", "展示名", content.basic.displayName, (displayName) => {
            if (!disabled) onChange({ ...content, basic: { ...content.basic, displayName } });
          }, { required: true })}
          <div
            className="form-grid"
            role="group"
            aria-label="联系方式"
            aria-invalid={errors["basic.contact"] ? true : undefined}
            aria-describedby={errors["basic.contact"] ? fieldId("basic.contact-error") : undefined}
          >
            {field("basic.contact.email", "电子邮箱（选填）", content.basic.contact.email, (email) => {
              if (!disabled) onChange({
                ...content,
                basic: { ...content.basic, contact: { ...content.basic.contact, email: email || null } },
              });
            }, { type: "email" })}
            {field("basic.contact.phone", "电话（选填）", content.basic.contact.phone, (phone) => {
              if (!disabled) onChange({
                ...content,
                basic: { ...content.basic, contact: { ...content.basic.contact, phone: phone || null } },
              });
            }, { type: "tel" })}
            {errors["basic.contact"] && (
              <p id={fieldId("basic.contact-error")} className="field-error">{errors["basic.contact"]}</p>
            )}
          </div>
        </div>
      </EditorSection>}

      {(!section || section === "education") && <EditorSection
        id={fieldId("education")} title="教育经历" disabled={disabled} error={errors.education}
        onAdd={() => updateCollection("education", [...content.education, {
          id: newId(), school: "", major: "", degree: "", studyStatus: "UNKNOWN", startDate: null, endDate: null,
        }])}
      >
        {content.education.map((entry, index) => {
          const path = `education.${index}`;
          return (
            <Entry
              key={entry.id} id={fieldId(path)} title={`教育 ${index + 1}`} disabled={disabled} error={errors[path]}
              onRemove={() => remove(
                [entry.school, entry.major, entry.degree, entry.startDate, entry.endDate].some(hasText)
                  || entry.studyStatus !== "UNKNOWN",
                `教育 ${index + 1}`,
                () => updateCollection("education", content.education.filter((_, i) => i !== index)),
              )}
            >
              <div className="form-grid">
                {field(`${path}.school`, "学校", entry.school, (school) => changeEducation(index, { school }))}
                {field(`${path}.major`, "专业", entry.major, (major) => changeEducation(index, { major }))}
                {field(`${path}.degree`, "学历 / 学位", entry.degree, (degree) => changeEducation(index, { degree }))}
                {field(`${path}.studyStatus`, "就读状态", entry.studyStatus, (studyStatus) => {
                  if (isStudyStatus(studyStatus)) changeEducation(index, { studyStatus });
                }, { options: studyStatusOptions })}
                {field(`${path}.startDate`, "开始日期", entry.startDate, (startDate) =>
                  changeEducation(index, { startDate: startDate || null }), { type: "date" })}
                {field(`${path}.endDate`, "结束日期", entry.endDate, (endDate) =>
                  changeEducation(index, { endDate: endDate || null }), { type: "date" })}
              </div>
            </Entry>
          );
        })}
      </EditorSection>}

      {(!section || section === "skills") && <EditorSection
        id={fieldId("skills")} title="技能" disabled={disabled} error={errors.skills}
        onAdd={() => updateCollection("skills", [...content.skills, {
          id: newId(), name: "", selfReportedLevel: "", practiceDescription: "",
        }])}
      >
        {content.skills.map((entry, index) => {
          const path = `skills.${index}`;
          return (
            <Entry
              key={entry.id} id={fieldId(path)} title={`技能 ${index + 1}`} disabled={disabled} error={errors[path]}
              onRemove={() => remove(
                [entry.name, entry.selfReportedLevel, entry.practiceDescription].some(hasText),
                `技能 ${index + 1}`,
                () => updateCollection("skills", content.skills.filter((_, i) => i !== index)),
              )}
            >
              <div className="form-grid">
                {field(`${path}.name`, "技能名称", entry.name, (name) => changeSkill(index, { name }))}
                {field(`${path}.selfReportedLevel`, "自述熟练程度", entry.selfReportedLevel, (selfReportedLevel) =>
                  changeSkill(index, { selfReportedLevel }))}
                {field(`${path}.practiceDescription`, "实践说明", entry.practiceDescription, (practiceDescription) =>
                  changeSkill(index, { practiceDescription }), { type: "textarea" })}
              </div>
            </Entry>
          );
        })}
      </EditorSection>}

      {(!section || section === "projects") && <EditorSection
        id={fieldId("projects")} title="项目经历" disabled={disabled} error={errors.projects}
        onAdd={() => updateCollection("projects", [...content.projects, {
          id: newId(), name: "", goal: "", role: "", technologies: [], work: "", outcomes: [],
        }])}
      >
        {content.projects.map((entry, index) => {
          const path = `projects.${index}`;
          return (
            <Entry
              key={entry.id} id={fieldId(path)} title={`项目 ${index + 1}`} disabled={disabled} error={errors[path]}
              onRemove={() => remove(
                [entry.name, entry.goal, entry.role, entry.work, ...entry.technologies, ...entry.outcomes].some(hasText),
                `项目 ${index + 1}`,
                () => updateCollection("projects", content.projects.filter((_, i) => i !== index)),
              )}
            >
              <div className="form-grid">
                {field(`${path}.name`, "项目名称", entry.name, (name) => changeProject(index, { name }))}
                {field(`${path}.goal`, "项目目标", entry.goal, (goal) => changeProject(index, { goal }), { type: "textarea" })}
                {field(`${path}.role`, "承担角色", entry.role, (role) => changeProject(index, { role }))}
                {field(`${path}.work`, "实际工作", entry.work, (work) => changeProject(index, { work }), { type: "textarea" })}
              </div>
              {stringList(`${path}.technologies`, "使用技术", "技术", entry.technologies,
                (technologies) => changeProject(index, { technologies }))}
              {stringList(`${path}.outcomes`, "成果", "成果", entry.outcomes,
                (outcomes) => changeProject(index, { outcomes }))}
            </Entry>
          );
        })}
      </EditorSection>}

      {(!section || section === "experiences") && <EditorSection
        id={fieldId("experiences")} title="实践与工作经历" disabled={disabled} error={errors.experiences}
        onAdd={() => updateCollection("experiences", [...content.experiences, {
          id: newId(), type: "", organization: "", role: "", work: "", outcomes: [], startDate: null, endDate: null,
        }])}
      >
        {content.experiences.map((entry, index) => {
          const path = `experiences.${index}`;
          return (
            <Entry
              key={entry.id} id={fieldId(path)} title={`经历 ${index + 1}`} disabled={disabled} error={errors[path]}
              onRemove={() => remove(
                [entry.type, entry.organization, entry.role, entry.work, entry.startDate, entry.endDate,
                  ...entry.outcomes].some(hasText),
                `经历 ${index + 1}`,
                () => updateCollection("experiences", content.experiences.filter((_, i) => i !== index)),
              )}
            >
              <div className="form-grid">
                {field(`${path}.type`, "经历类型", entry.type, (type) => changeExperience(index, { type }))}
                {field(`${path}.organization`, "组织 / 单位", entry.organization, (organization) =>
                  changeExperience(index, { organization }))}
                {field(`${path}.role`, "承担角色", entry.role, (role) => changeExperience(index, { role }))}
                {field(`${path}.work`, "实际工作", entry.work, (work) => changeExperience(index, { work }), { type: "textarea" })}
                {field(`${path}.startDate`, "开始日期", entry.startDate, (startDate) =>
                  changeExperience(index, { startDate: startDate || null }), { type: "date" })}
                {field(`${path}.endDate`, "结束日期", entry.endDate, (endDate) =>
                  changeExperience(index, { endDate: endDate || null }), { type: "date" })}
              </div>
              {stringList(`${path}.outcomes`, "成果", "成果", entry.outcomes,
                (outcomes) => changeExperience(index, { outcomes }))}
            </Entry>
          );
        })}
      </EditorSection>}

      {(!section || section === "links") && <EditorSection
        id={fieldId("links")} title="链接" disabled={disabled} error={errors.links}
        onAdd={() => updateCollection("links", [...content.links, { id: newId(), label: "", url: "" }])}
      >
        {content.links.map((entry, index) => {
          const path = `links.${index}`;
          return (
            <Entry
              key={entry.id} id={fieldId(path)} title={`链接 ${index + 1}`} disabled={disabled} error={errors[path]}
              onRemove={() => remove(
                [entry.label, entry.url].some(hasText),
                `链接 ${index + 1}`,
                () => updateCollection("links", content.links.filter((_, i) => i !== index)),
              )}
            >
              <div className="form-grid">
                {field(`${path}.label`, "链接名称", entry.label, (label) => changeLink(index, { label }))}
                {field(`${path}.url`, "链接地址", entry.url, (url) => changeLink(index, { url }), { type: "url" })}
              </div>
            </Entry>
          );
        })}
      </EditorSection>}
    </>
  );
}

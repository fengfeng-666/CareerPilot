import type { ResumeContent, StudyStatus } from "../domain";

export interface ResumePreviewProps {
  content: ResumeContent;
}

const studyStatusLabels: Record<StudyStatus, string | null> = {
  IN_STUDY: "在读",
  GRADUATED: "已毕业",
  OTHER: "其他",
  UNKNOWN: null,
};

function hasText(value: string | null): boolean {
  return Boolean(value?.trim());
}

function safeLink(value: string): string | null {
  try {
    const url = new URL(value.trim());
    return url.protocol === "http:" || url.protocol === "https:" ? url.href : null;
  } catch {
    return null;
  }
}

function Fields({ values }: { values: readonly (readonly [string, string | null])[] }) {
  const visible = values.filter(([, value]) => hasText(value));
  if (visible.length === 0) return null;
  return (
    <dl>
      {visible.map(([label, value]) => (
        <div className="field" key={label}>
          <dt>{label}</dt>
          <dd>{value}</dd>
        </div>
      ))}
    </dl>
  );
}

function TextList({ title, values }: { title: string; values: readonly string[] }) {
  const visible = values.filter(hasText);
  if (visible.length === 0) return null;
  return (
    <div className="field">
      <h5>{title}</h5>
      <ul>
        {visible.map((value, index) => <li key={index}>{value}</li>)}
      </ul>
    </div>
  );
}

export function ResumePreview({ content }: ResumePreviewProps) {
  const education = content.education.filter((entry) =>
    [entry.school, entry.major, entry.degree, entry.startDate, entry.endDate,
      studyStatusLabels[entry.studyStatus]].some(hasText));
  const skills = content.skills.filter((entry) =>
    [entry.name, entry.selfReportedLevel, entry.practiceDescription].some(hasText));
  const projects = content.projects.filter((entry) =>
    [entry.name, entry.goal, entry.role, entry.work, ...entry.technologies, ...entry.outcomes].some(hasText));
  const experiences = content.experiences.filter((entry) =>
    [entry.type, entry.organization, entry.role, entry.work, entry.startDate, entry.endDate,
      ...entry.outcomes].some(hasText));
  const links = content.links.filter((entry) => [entry.label, entry.url].some(hasText));
  const hasBasic = [
    content.basic.displayName, content.basic.contact.email, content.basic.contact.phone,
  ].some(hasText);

  return (
    <article className="resume-preview">
      {hasBasic && (
        <section>
          {hasText(content.basic.displayName) && <h2>{content.basic.displayName}</h2>}
          <Fields values={[
            ["电子邮箱", content.basic.contact.email],
            ["电话", content.basic.contact.phone],
          ]} />
        </section>
      )}

      {education.length > 0 && (
        <section>
          <h3>教育经历</h3>
          {education.map((entry) => (
            <div className="entry" key={entry.id}>
              {hasText(entry.school) && <h4>{entry.school}</h4>}
              <Fields values={[
                ["专业", entry.major],
                ["学历 / 学位", entry.degree],
                ["就读状态", studyStatusLabels[entry.studyStatus]],
                ["开始日期", entry.startDate],
                ["结束日期", entry.endDate],
              ]} />
            </div>
          ))}
        </section>
      )}

      {skills.length > 0 && (
        <section>
          <h3>技能</h3>
          {skills.map((entry) => (
            <div className="entry" key={entry.id}>
              {hasText(entry.name) && <h4>{entry.name}</h4>}
              <Fields values={[
                ["自述熟练程度", entry.selfReportedLevel],
                ["实践说明", entry.practiceDescription],
              ]} />
            </div>
          ))}
        </section>
      )}

      {projects.length > 0 && (
        <section>
          <h3>项目经历</h3>
          {projects.map((entry) => (
            <div className="entry" key={entry.id}>
              {hasText(entry.name) && <h4>{entry.name}</h4>}
              <Fields values={[
                ["项目目标", entry.goal],
                ["承担角色", entry.role],
                ["实际工作", entry.work],
              ]} />
              <TextList title="使用技术" values={entry.technologies} />
              <TextList title="成果" values={entry.outcomes} />
            </div>
          ))}
        </section>
      )}

      {experiences.length > 0 && (
        <section>
          <h3>实践与工作经历</h3>
          {experiences.map((entry) => (
            <div className="entry" key={entry.id}>
              {hasText(entry.organization) && <h4>{entry.organization}</h4>}
              <Fields values={[
                ["经历类型", entry.type],
                ["承担角色", entry.role],
                ["实际工作", entry.work],
                ["开始日期", entry.startDate],
                ["结束日期", entry.endDate],
              ]} />
              <TextList title="成果" values={entry.outcomes} />
            </div>
          ))}
        </section>
      )}

      {links.length > 0 && (
        <section>
          <h3>链接</h3>
          {links.map((entry) => {
            const href = safeLink(entry.url);
            return (
              <div className="entry" key={entry.id}>
                {hasText(entry.label) && <h4>{entry.label}</h4>}
                {hasText(entry.url) && (
                  <dl>
                    <div className="field">
                      <dt>链接地址</dt>
                      <dd>
                        {href ? (
                          <a href={href} target="_blank" rel="noopener noreferrer">{entry.url}</a>
                        ) : entry.url}
                      </dd>
                    </div>
                  </dl>
                )}
              </div>
            );
          })}
        </section>
      )}
    </article>
  );
}

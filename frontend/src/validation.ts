import type { ResumeContent } from "./domain";

export function validateResume(content: ResumeContent): Record<string, string> {
  const errors: Record<string, string> = {};
  if (!content.basic.displayName.trim()) errors["basic.displayName"] = "请填写展示名。";
  if (content.basic.contact.email && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(content.basic.contact.email)) errors["basic.contact.email"] = "邮箱格式不正确。";
  function visit(value: unknown, path: string) {
    if (typeof value === "string" && value.length > 4000) errors[path] = "不得超过 4000 字。";
    if (Array.isArray(value)) value.forEach((item, index) => visit(item, `${path}.${index}`));
    else if (value && typeof value === "object") Object.entries(value).forEach(([key, item]) => visit(item, path ? `${path}.${key}` : key));
  }
  visit(content, "");
  content.links.forEach((link, index) => {
    if (link.url && !safeLink(link.url)) errors[`links.${index}.url`] = "仅支持 http 或 https 链接。";
  });
  content.education.forEach((entry, index) => {
    if (entry.startDate && entry.endDate && entry.endDate < entry.startDate) errors[`education.${index}.endDate`] = "结束日期不能早于开始日期。";
  });
  content.experiences.forEach((entry, index) => {
    if (entry.startDate && entry.endDate && entry.endDate < entry.startDate) errors[`experiences.${index}.endDate`] = "结束日期不能早于开始日期。";
  });
  return errors;
}
export function safeLink(value: string) {
  try { return ["http:", "https:"].includes(new URL(value).protocol); } catch { return false; }
}

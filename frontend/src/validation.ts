import type { ResumeContent } from "./domain";

export function validateCredentials(username: string, password: string): Record<string, string> {
  const errors: Record<string, string> = {};
  if (!/^[A-Za-z0-9_-]{3,40}$/.test(username)) errors.username = "用户名需为 3–40 位字母、数字、下划线或连字符。";
  if (password.length < 10) errors.password = "密码至少 10 位。";
  else if (new TextEncoder().encode(password).length > 72) errors.password = "密码不能超过 72 字节。";
  return errors;
}

export function validateResume(content: ResumeContent): Record<string, string> {
  const errors: Record<string, string> = {};
  if (!content.basic.displayName.trim()) errors["basic.displayName"] = "请填写展示名。";
  if (content.basic.contact.email && !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(content.basic.contact.email)) errors["basic.contact.email"] = "邮箱格式不正确。";
  function visit(value: unknown, path: string) {
    if (typeof value === "string" && value.length > 4000) errors[path] = "不得超过 4000 字。";
    if (Array.isArray(value)) {
      if (value.length > 50) errors[path] = "每组最多 50 项。";
      value.forEach((item, index) => visit(item, `${path}.${index}`));
    }
    else if (value && typeof value === "object") Object.entries(value).forEach(([key, item]) => visit(item, path ? `${path}.${key}` : key));
  }
  visit(content, "");
  content.links.forEach((link, index) => {
    if (link.url && !safeLink(link.url)) errors[`links.${index}.url`] = "仅支持 http 或 https 链接。";
  });
  content.education.forEach((entry, index) => {
    if (entry.startDate && !validDate(entry.startDate)) errors[`education.${index}.startDate`] = "请输入有效日期。";
    if (entry.endDate && !validDate(entry.endDate)) errors[`education.${index}.endDate`] = "请输入有效日期。";
    if (entry.startDate && entry.endDate && entry.endDate < entry.startDate) errors[`education.${index}.endDate`] = "结束日期不能早于开始日期。";
  });
  content.experiences.forEach((entry, index) => {
    if (entry.startDate && !validDate(entry.startDate)) errors[`experiences.${index}.startDate`] = "请输入有效日期。";
    if (entry.endDate && !validDate(entry.endDate)) errors[`experiences.${index}.endDate`] = "请输入有效日期。";
    if (entry.startDate && entry.endDate && entry.endDate < entry.startDate) errors[`experiences.${index}.endDate`] = "结束日期不能早于开始日期。";
  });
  return errors;
}
export function safeLink(value: string) {
  try {
    const url = new URL(value);
    return ["http:", "https:"].includes(url.protocol) && !!url.hostname;
  } catch { return false; }
}

function validDate(value: string) {
  if (!/^\d{4}-\d{2}-\d{2}$/.test(value)) return false;
  const date = new Date(`${value}T00:00:00Z`);
  return Number.isFinite(date.getTime()) && date.toISOString().slice(0, 10) === value;
}

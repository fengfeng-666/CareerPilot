import { ApiError } from "./domain";

export interface User { id: string; username: string }
let csrfToken: string | null = null;
let identity: string | null = null;
let identityEpoch = 0;
const channel = typeof window === "undefined" || typeof BroadcastChannel === "undefined" ? null : new BroadcastChannel("careerpilot-identity");
channel?.addEventListener("message", () => sessionExpired());
export const getIdentityEpoch = () => identityEpoch;
export const apiBase = import.meta.env.VITE_API_BASE ?? "/api/v1";
if (!apiBase.startsWith("/") || apiBase.startsWith("//")) throw new Error("API base must be a same-origin path.");
export function clearCsrf() { csrfToken = null; }
export function sessionExpired() {
  identityEpoch++; identity = null;
  clearCsrf();
  window.dispatchEvent(new Event("careerpilot:session-expired"));
}
export async function getCsrfToken(): Promise<string> {
  if (csrfToken) return csrfToken;
  const response = await fetch(`${apiBase}/auth/csrf`, { credentials: "include" });
  if (!response.ok) throw new ApiError("SESSION_ERROR", "无法建立会话，请重试。");
  const result = await response.json();
  if (typeof result.data?.token !== "string") throw new ApiError("SESSION_ERROR", "会话响应格式不正确。");
  csrfToken = result.data.token;
  return csrfToken!;
}
export async function accountRequest<T>(path: string, method = "GET", body?: unknown): Promise<T> {
  const epoch = identityEpoch;
  if (method !== "GET" && !path.startsWith("/auth/") && identity) {
    const me = await fetch(`${apiBase}/me`, { credentials: "include" });
    const current = await me.json();
    if (!me.ok || current.data?.id !== identity) { sessionExpired(); throw new ApiError("AUTH_CHANGED", "账号已变化，请重新登录。"); }
  }
  const token = method === "GET" ? null : await getCsrfToken();
  if (epoch !== identityEpoch) throw new ApiError("AUTH_CHANGED","会话已变化，请重新登录。");
  const response = await fetch(`${apiBase}${path}`, {
    method, credentials: "include", headers: { "Content-Type": "application/json", ...(token ? { "X-CSRF-TOKEN": token } : {}) },
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (epoch !== identityEpoch) throw new ApiError("AUTH_CHANGED", "会话已变化，请重新登录。");
  if (response.status === 401) sessionExpired(); else if (response.status === 403) clearCsrf();
  let result;
  try { result = await response.json(); } catch { throw new ApiError("INVALID_RESPONSE", "服务响应不完整，请先读取确认操作结果。", method !== "GET"); }
  if (!response.ok) {
    const code = result.error?.code ?? "REQUEST_FAILED";
    const safeConfigError = code === "MODEL_ALLOWED_HOSTS_UNAVAILABLE" || code === "MODEL_KEY_UNAVAILABLE";
    throw new ApiError(code, response.status >= 500 && !safeConfigError ? "服务暂时不可用。" : result.error?.message ?? "操作失败。", result.error?.retryable ?? response.status >= 500);
  }
  return result.data;
}
export async function currentUser() { const user = await accountRequest<User>("/me"); identity = user.id; return user; }
export async function login(username: string, password: string) {
  const user = await accountRequest<User>("/auth/login", "POST", { username, password });
  identityEpoch++; identity = user.id; clearCsrf(); channel?.postMessage("changed"); return user;
}
export const register = (username: string, password: string) => accountRequest<User>("/auth/register", "POST", { username, password });
export async function logout() { await accountRequest("/auth/logout", "POST", {}); identityEpoch++; identity=null; clearCsrf(); channel?.postMessage("changed"); }

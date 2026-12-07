import { useState } from "react";
import type { User } from "../auth";
import { login, register } from "../auth";
import logo from "../../../design/assets/logo.svg";

export function Login({ onLogin }: { onLogin: (user: User) => void }) {
  const [username, setUsername] = useState("");
  const [password, setPassword] = useState("");
  const [creating, setCreating] = useState(false);
  const [error, setError] = useState("");
  const [busy, setBusy] = useState(false);
  return <main className="login-page"><img src={logo} alt="CareerPilot" width="174" /><h1>{creating ? "创建账号" : "登录"}</h1>
    <form onSubmit={event => {
      event.preventDefault(); setBusy(true); setError("");
      void (async () => {
        try { if (creating) await register(username, password); onLogin(await login(username, password)); setPassword(""); }
        catch (failure) { setError(failure instanceof Error ? failure.message : "登录失败。"); }
        finally { setBusy(false); }
      })();
    }}>
      <label className="field"><span>用户名</span><input value={username} onChange={event => setUsername(event.target.value)} autoComplete="username" minLength={3} maxLength={40} pattern="[A-Za-z0-9_-]+" required disabled={busy} /></label>
      <label className="field"><span>密码</span><input value={password} type="password" onChange={event => setPassword(event.target.value)} autoComplete={creating ? "new-password" : "current-password"} minLength={10} maxLength={72} required disabled={busy} /></label>
      {creating && <p className="input-note">用户名 3–40 位字母、数字或下划线；密码至少 10 位，最多 72 字节。</p>}
      {error && <p className="feedback error" role="alert">{error}</p>}
      <div className="actions"><button className="btn btn-primary" disabled={busy}>{busy ? "提交中…" : creating ? "创建并登录" : "登录"}</button><button className="btn btn-text" type="button" disabled={busy} onClick={() => { setCreating(!creating); setError(""); }}>{creating ? "已有账号" : "创建账号"}</button></div>
    </form></main>;
}

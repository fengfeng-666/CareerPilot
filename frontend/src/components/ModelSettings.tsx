import { useEffect, useState } from "react";
import { accountRequest } from "../auth";

interface Config { id: string; name: string; provider: string; baseUrl: string; modelName: string; timeoutSeconds: number; maxRetries: number; enabled: boolean; rowVersion: number; hasApiKey: boolean; keyHint: string }
const blank = () => ({ name: "", provider: "OPENAI_COMPATIBLE", baseUrl: "", modelName: "", timeoutSeconds: 30, maxRetries: 1, enabled: false, apiKey: "", clearApiKey: false });
export function ModelSettings() {
  const [items, setItems] = useState<Config[]>([]);
  const [editing, setEditing] = useState<Config | null>(null);
  const [draft, setDraft] = useState(blank);
  const [showForm, setShowForm] = useState(false);
  const [message, setMessage] = useState("");
  const [busy, setBusy] = useState(false);
  const [loading, setLoading] = useState(true);
  const [failed, setFailed] = useState(false);
  const [uncertain, setUncertain] = useState(false);
  async function refresh() {
    setFailed(false);
    try { setItems((await accountRequest<{ items: Config[] }>("/model-configs")).items); }
    catch (failure) { setFailed(true); setMessage(failure instanceof Error ? failure.message : "读取失败。"); }
    finally { setLoading(false); }
  }
  useEffect(() => { void refresh(); }, []);
  return <section>
    {loading ? <p role="status">正在读取配置…</p> : <><button className="btn btn-secondary" onClick={() => { setEditing(null); setDraft(blank()); setShowForm(true); setMessage(""); }}>新增模型配置</button>
      {items.map(item => <article className="direction-row" key={item.id}><div className="row"><h2>{item.name}</h2><span className="meta">{item.enabled ? "启用" : "停用"} · v{item.rowVersion}</span></div><p>{item.modelName} · {item.baseUrl}</p><p className="meta">密钥：{item.hasApiKey ? "已配置" : "未配置"}</p><div className="actions">
        <button className="btn btn-text" onClick={() => { setEditing(item); setDraft({ ...blank(), name: item.name, provider: item.provider, baseUrl: item.baseUrl, modelName: item.modelName, timeoutSeconds: item.timeoutSeconds, maxRetries: item.maxRetries, enabled: item.enabled }); setShowForm(true); setMessage(""); }}>编辑</button>
        <button className="btn btn-text" disabled={busy} onClick={() => {
          if (!window.confirm("删除此模型配置及其历史版本？")) return;
          setBusy(true); void accountRequest(`/model-configs/${item.id}?expectedRowVersion=${item.rowVersion}`, "DELETE").then(() => refresh()).catch(failure => setMessage(failure instanceof Error ? failure.message : "删除失败。")).finally(() => setBusy(false));
        }}>删除</button>
      </div></article>)}</>}
    {showForm && <form className="model-form" onSubmit={event => {
      if (uncertain) { event.preventDefault(); return; }
      event.preventDefault(); setBusy(true); setMessage(""); setFailed(false);
      const payload = { ...draft, apiKey: draft.apiKey || null, ...(editing ? { expectedRowVersion: editing.rowVersion } : {}) };
      void accountRequest(editing ? `/model-configs/${editing.id}` : "/model-configs", editing ? "PATCH" : "POST", payload).then(async () => {
        setDraft(blank()); setEditing(null); setShowForm(false); await refresh(); setMessage("配置已保存；不会自动调用模型。");
      }).catch(failure => {
        setFailed(true);
        const code = failure && typeof failure === "object" && "code" in failure ? failure.code : "";
        if (!code || code === "INVALID_RESPONSE" || code === "NETWORK_ERROR" || (failure && typeof failure === "object" && "retryable" in failure && failure.retryable)) { setUncertain(true); setMessage("保存结果尚不确定，请先重新读取核对，避免重复创建。"); }
        else setMessage(failure instanceof Error ? failure.message : "保存失败。");
      }).finally(() => setBusy(false));
    }}>
      <fieldset className="model-fields" disabled={busy}><h2>{editing ? "编辑配置" : "新建配置"}</h2>
      <label className="field"><span>配置名称</span><input required maxLength={80} value={draft.name} onChange={event => setDraft(previous => ({ ...previous, name: event.target.value }))} /></label>
      <p className="meta">协议：OpenAI 兼容</p>
      <label className="field"><span>服务地址</span><input type="url" required placeholder="https://api.example.com/v1" maxLength={500} value={draft.baseUrl} onChange={event => setDraft(previous => ({ ...previous, baseUrl: event.target.value }))} /></label>
      <label className="field"><span>模型名称</span><input required maxLength={100} value={draft.modelName} onChange={event => setDraft(previous => ({ ...previous, modelName: event.target.value }))} /></label>
      <label className="field"><span>API 密钥{editing?.hasApiKey ? "（留空保留）" : ""}</span><input type="password" autoComplete="new-password" maxLength={2048} value={draft.apiKey} onChange={event => setDraft(previous => ({ ...previous, apiKey: event.target.value }))} /></label>
      {editing?.hasApiKey && <label className="check-label"><input type="checkbox" checked={draft.clearApiKey} onChange={event => setDraft(previous => ({ ...previous, clearApiKey: event.target.checked }))} />移除已保存密钥</label>}
      <div className="form-grid"><label className="field"><span>超时（秒）</span><input type="number" min={5} max={120} value={draft.timeoutSeconds} onChange={event => setDraft(previous => ({ ...previous, timeoutSeconds: Number(event.target.value) }))} /></label><label className="field"><span>最大重试次数</span><input type="number" min={0} max={3} value={draft.maxRetries} onChange={event => setDraft(previous => ({ ...previous, maxRetries: Number(event.target.value) }))} /></label></div>
      <label className="check-label"><input type="checkbox" checked={draft.enabled} onChange={event => setDraft(previous => ({ ...previous, enabled: event.target.checked }))} />启用此配置</label>
      <div className="actions"><button className="btn btn-primary" disabled={busy || uncertain}>{busy ? "保存中…" : "保存配置"}</button>{uncertain && <button type="button" className="btn btn-secondary" onClick={() => void refresh().then(() => { setDraft(blank()); setEditing(null); setShowForm(false); setUncertain(false); })}>重新读取配置</button>}<button type="button" className="btn btn-secondary" disabled={busy} onClick={() => { setDraft(blank()); setEditing(null); setShowForm(false); setUncertain(false); }}>取消</button></div>
      </fieldset>
    </form>}
    {message && <p className={`feedback ${failed ? "error" : ""}`} role={failed ? "alert" : "status"}>{message}</p>}
  </section>;
}

import { createContext, useCallback, useContext, useEffect, useRef, useState } from "react";
import type { ReactNode } from "react";
import { ApiError, emptyWorkspace, newId } from "./domain";
import type { Gateway, Workspace, WriteOptions } from "./domain";
import { gateway } from "./services";

interface AppContext {
  workspace: Workspace; loading: boolean; busy: boolean; error: string; mode: Gateway["mode"];
  refresh: () => Promise<void>;
  reset: () => void;
  run: (operation: (gateway: Gateway, options: WriteOptions) => Promise<void>, name: string, body?: unknown, expected?: Omit<WriteOptions, "key">) => Promise<boolean>;
}
const Context = createContext<AppContext | null>(null);
export function AppProvider({ children }: { children: ReactNode }) {
  const [workspace, setWorkspace] = useState(emptyWorkspace);
  const [loading, setLoading] = useState(true);
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState("");
  const lock = useRef(false);
  const retries = useRef(new Map<string, { digest: string; key: string }>());
  const revision = useRef(0);
  const mounted = useRef(true);
  const sessionEpoch = useRef(0);
  const refresh = useCallback(async () => {
    const start = revision.current;
    const session = sessionEpoch.current;
    try {
      const next = await gateway.load();
      if (mounted.current && start === revision.current && session === sessionEpoch.current) { setWorkspace(next); setError(""); }
    } catch (failure) {
      if (mounted.current && start === revision.current) setError(failure instanceof Error ? failure.message : "读取失败。");
    } finally { if (mounted.current) setLoading(false); }
  }, []);
  useEffect(() => {
    mounted.current = true;
    void refresh();
    // Polling is used only for task/import/deletion states; no UI demo controls.
    return () => { mounted.current = false; };
  }, [refresh]);
  useEffect(() => {
    const waiting = workspace.tasks.some(task => !task.isStale && ["QUEUED", "RUNNING"].includes(task.status))
      || (workspace.import && ["UPLOADED", "PARSING"].includes(workspace.import.status))
      || (workspace.deletion && ["PENDING", "RUNNING"].includes(workspace.deletion.status));
    if (!waiting) return;
    let pending = false;
    const timer = setInterval(() => { if (!pending && !lock.current) { pending = true; void refresh().finally(() => { pending = false; }); } }, 650);
    return () => clearInterval(timer);
  }, [workspace, refresh]);
  async function run(operation: (service: Gateway, options: WriteOptions) => Promise<void>, name: string, body?: unknown, expected: Omit<WriteOptions, "key"> = {}) {
    if (lock.current) return false;
    lock.current = true; setBusy(true);
    const session = sessionEpoch.current;
    const digest = JSON.stringify({ body, expected });
    const previous = retries.current.get(name);
    const key = previous?.digest === digest ? previous.key : newId();
    retries.current.set(name, { digest, key }); revision.current++;
    let committed = false;
    try {
      await operation(gateway, { ...expected, key });
      if (session !== sessionEpoch.current) return false;
      committed = true;
      retries.current.delete(name);
      revision.current++;
      const next = await gateway.load();
      if (mounted.current && session === sessionEpoch.current) { setWorkspace(next); setError(""); }
      retries.current.delete(name);
      return true;
    } catch (failure) {
      if (session !== sessionEpoch.current) return false;
      if (committed) {
        if (mounted.current) setError("操作已提交，但暂时无法读取结果。请重新读取，不要重复提交。");
        return true;
      }
      // Definitive validation/conflict failures are new actions on retry.
      if (failure instanceof ApiError && !failure.retryable) retries.current.delete(name);
      throw failure;
    } finally { if (session === sessionEpoch.current) { lock.current = false; if (mounted.current) setBusy(false); } }
  }
  function reset() { sessionEpoch.current++; revision.current++; retries.current.clear(); gateway.reset?.(); lock.current=false; setBusy(false); setWorkspace(emptyWorkspace()); setError(""); setLoading(true); }
  return <Context.Provider value={{ workspace, loading, busy, error, refresh, reset, run, mode: gateway.mode }}>{children}</Context.Provider>;
}
export function useApp() { const value = useContext(Context); if (!value) throw new Error("Missing AppProvider"); return value; }

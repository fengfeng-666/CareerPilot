import { onMounted, onUnmounted, ref, shallowRef, watch } from "vue";
import { ApiError, emptyWorkspace, newId } from "./domain";
import type { Gateway, WriteOptions } from "./domain";
import { gateway } from "./services";

/** One store per mounted app, with a replace-only server snapshot. */
export function createAppStore(service: Gateway) {
  const workspace = shallowRef(emptyWorkspace());
  const loading = ref(true);
  const busy = ref(false);
  const error = ref("");
  const retries = new Map<string, { digest: string; key: string }>();
  let revision = 0;
  let readSequence = 0;
  let sessionEpoch = 0;
  let disposed = false;
  let lock = false;
  let awaitingRead = false;

  async function refresh() {
    const start = revision;
    const session = sessionEpoch;
    const sequence = ++readSequence;
    const current = () => !disposed && start === revision && session === sessionEpoch && sequence === readSequence;
    try {
      const next = await service.load();
      if (current()) {
        workspace.value = next;
        error.value = "";
        awaitingRead = false;
      }
    } catch (failure) {
      if (current()) {
        error.value = failure instanceof Error ? failure.message : "读取失败。";
      }
    } finally {
      if (current()) loading.value = false;
    }
  }

  async function run(
    operation: (gateway: Gateway, options: WriteOptions) => Promise<void>,
    name: string,
    body?: unknown,
    expected: Omit<WriteOptions, "key"> = {},
  ) {
    if (disposed || lock || awaitingRead) return false;
    lock = true;
    busy.value = true;
    const session = sessionEpoch;
    const digest = JSON.stringify({ body, expected });
    const previous = retries.get(name);
    const key = previous?.digest === digest ? previous.key : newId();
    retries.set(name, { digest, key });
    revision++;
    let committed = false;
    try {
      await operation(service, { ...expected, key });
      if (disposed || session !== sessionEpoch) return false;
      committed = true;
      retries.delete(name);
      revision++;
      const next = await service.load();
      if (disposed || session !== sessionEpoch) return false;
      workspace.value = next;
      error.value = "";
      loading.value = false;
      return true;
    } catch (failure) {
      if (disposed || session !== sessionEpoch) return false;
      if (committed) {
        awaitingRead = true;
        error.value = "操作已提交，但暂时无法读取结果。请重新读取，不要重复提交。";
        loading.value = false;
        return true;
      }
      // A definitive rejection is a new action; ambiguous retries keep the same key.
      if (failure instanceof ApiError && !failure.retryable) retries.delete(name);
      throw failure;
    } finally {
      if (!disposed && session === sessionEpoch) {
        lock = false;
        busy.value = false;
      }
    }
  }

  function reset() {
    sessionEpoch++;
    revision++;
    readSequence++;
    retries.clear();
    service.reset?.();
    lock = false;
    awaitingRead = false;
    busy.value = false;
    workspace.value = emptyWorkspace();
    error.value = "";
    loading.value = true;
  }

  function dispose() {
    disposed = true;
    sessionEpoch++;
    retries.clear();
  }

  return { workspace, loading, busy, error, mode: service.mode, refresh, reset, run, dispose };
}

export function useApp() {
  const store = createAppStore(gateway);
  let timer: ReturnType<typeof setInterval> | undefined;
  let polling = false;
  const stopPolling = () => { if (timer) clearInterval(timer); timer = undefined; };
  const stopWatch = watch(store.workspace, workspace => {
    stopPolling();
    const waiting = workspace.tasks.some(task => !task.isStale && ["QUEUED", "RUNNING"].includes(task.status))
      || (workspace.import && ["UPLOADED", "PARSING"].includes(workspace.import.status))
      || (workspace.deletion && ["PENDING", "RUNNING"].includes(workspace.deletion.status));
    if (!waiting) return;
    timer = setInterval(() => {
      if (polling || store.busy.value) return;
      polling = true;
      void store.refresh().finally(() => { polling = false; });
    }, 650);
  });
  onMounted(() => { void store.refresh(); });
  onUnmounted(() => { stopWatch(); stopPolling(); store.dispose(); });
  return store;
}

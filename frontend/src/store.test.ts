import { describe, expect, it, vi } from "vitest";
import { ApiError, emptyWorkspace } from "./domain";
import type { Gateway, Workspace } from "./domain";
import { createAppStore } from "./store";

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason: unknown) => void;
  const promise = new Promise<T>((yes, no) => { resolve = yes; reject = no; });
  return { promise, resolve, reject };
}

function service(load = vi.fn(async () => emptyWorkspace())) {
  return { mode: "demo", load, reset: vi.fn() } as unknown as Gateway;
}

describe("Vue workspace store", () => {
  it("locks duplicate submissions synchronously", async () => {
    const pending = deferred<void>();
    const store = createAppStore(service());
    const write = vi.fn(() => pending.promise);
    const first = store.run(write, "save", {});
    expect(store.busy.value).toBe(true);
    expect(await store.run(write, "save", {})).toBe(false);
    expect(write).toHaveBeenCalledTimes(1);
    pending.resolve();
    expect(await first).toBe(true);
    expect(store.busy.value).toBe(false);
  });

  it("reuses the idempotency key for the same ambiguous request only", async () => {
    const store = createAppStore(service());
    const keys: string[] = [];
    const write = vi.fn(async (_service: Gateway, options: { key: string }) => {
      keys.push(options.key);
      throw new ApiError("NETWORK_ERROR", "响应丢失", true);
    });
    await expect(store.run(write, "save", { value: 1 }, { expectedVersion: 1 })).rejects.toThrow();
    await expect(store.run(write, "save", { value: 1 }, { expectedVersion: 1 })).rejects.toThrow();
    await expect(store.run(write, "save", { value: 2 }, { expectedVersion: 1 })).rejects.toThrow();
    expect(keys[0]).toBe(keys[1]);
    expect(keys[1]).not.toBe(keys[2]);
  });

  it("does not reuse a key after a definitive conflict", async () => {
    const store = createAppStore(service());
    const keys: string[] = [];
    const write = async (_service: Gateway, options: { key: string }) => {
      keys.push(options.key);
      throw new ApiError("VERSION_CONFLICT", "版本冲突");
    };
    await expect(store.run(write, "save", {})).rejects.toThrow();
    await expect(store.run(write, "save", {})).rejects.toThrow();
    expect(keys[0]).not.toBe(keys[1]);
  });

  it("blocks writes after a committed write with a failed read until recovery", async () => {
    const load = vi.fn().mockRejectedValueOnce(new Error("读取失败")).mockResolvedValue(emptyWorkspace());
    const store = createAppStore(service(load));
    const write = vi.fn(async () => {});
    expect(await store.run(write, "save")).toBe(true);
    expect(store.error.value).toContain("操作已提交");
    expect(await store.run(write, "save")).toBe(false);
    expect(write).toHaveBeenCalledTimes(1);
    await store.refresh();
    expect(store.error.value).toBe("");
    expect(await store.run(write, "save")).toBe(true);
  });

  it("ignores an old session's read, error and loading completion", async () => {
    const old = deferred<Workspace>();
    const load = vi.fn().mockImplementationOnce(() => old.promise).mockResolvedValue(emptyWorkspace());
    const store = createAppStore(service(load));
    const pending = store.refresh();
    store.reset();
    old.reject(new Error("旧会话失败"));
    await pending;
    expect(store.error.value).toBe("");
    expect(store.loading.value).toBe(true);
    await store.refresh();
    expect(store.loading.value).toBe(false);
  });

  it("does not apply a stale read over the result of a write", async () => {
    const old = deferred<Workspace>();
    const current = { ...emptyWorkspace(), resume: { id: "new", currentVersionId: "v1", rowVersion: 1 } };
    const load = vi.fn().mockImplementationOnce(() => old.promise).mockResolvedValue(current);
    const store = createAppStore(service(load));
    const pending = store.refresh();
    await store.run(async () => {}, "save");
    old.resolve(emptyWorkspace());
    await pending;
    expect(store.workspace.value.resume?.id).toBe("new");
  });

  it("does not complete a write into the next user session", async () => {
    const pending = deferred<void>();
    const store = createAppStore(service());
    const operation = store.run(() => pending.promise, "save");
    store.reset();
    pending.resolve();
    expect(await operation).toBe(false);
    expect(store.workspace.value).toEqual(emptyWorkspace());
    expect(store.busy.value).toBe(false);
  });

  it("ignores pending results after disposal", async () => {
    const pending = deferred<Workspace>();
    const store = createAppStore(service(vi.fn(() => pending.promise)));
    const read = store.refresh();
    store.dispose();
    pending.resolve({ ...emptyWorkspace(), resume: { id: "late", currentVersionId: "v1", rowVersion: 1 } });
    await read;
    expect(store.workspace.value.resume).toBeNull();
  });

  it("does not clear a recovery error with an out-of-order successful read", async () => {
    const first = deferred<Workspace>(), second = deferred<Workspace>();
    const load = vi.fn()
      .mockRejectedValueOnce(new Error("回读失败"))
      .mockImplementationOnce(() => first.promise)
      .mockImplementationOnce(() => second.promise);
    const store = createAppStore(service(load));
    const write = vi.fn(async () => {});
    await store.run(write, "save");
    const oldRead = store.refresh(), newRead = store.refresh();
    first.resolve({ ...emptyWorkspace(), resume: { id: "old-read", currentVersionId: "v1", rowVersion: 1 } });
    await oldRead;
    expect(store.error.value).toContain("操作已提交");
    expect(store.workspace.value.resume).toBeNull();
    second.reject(new Error("最新请求失败"));
    await newRead;
    expect(store.error.value).toBe("最新请求失败");
    expect(await store.run(write, "save")).toBe(false);
    expect(write).toHaveBeenCalledTimes(1);
  });
});

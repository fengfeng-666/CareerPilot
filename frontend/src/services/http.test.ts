import { describe, expect, it, vi } from "vitest";
import { createHttpGateway } from "./http";
import { emptyContent, emptyWorkspace } from "../domain";
import type { ImportResource } from "../domain";
import { createAppStore } from "../store";
const response = (data: unknown, status = 200) => new Response(JSON.stringify(data), { status, headers: { "Content-Type": "application/json" } });
const imported = (status: ImportResource["status"] = "READY"): ImportResource => ({
  id: "import/1", status, rowVersion: 3, content: status === "READY" ? emptyContent() : null,
  sources: [{ id: "source-1", originType: "FILE_EXTRACT", text: "原文", locator: "第 1 页", derivedFromSourceIds: [] }],
  safeMessage: "检测到双栏，部分信息未识别，请核对。",
  fieldSources: { "/basic/displayName": ["source-1"] },
});

describe("HTTP adapter", () => {
  it("uses cookies and an idempotency key without owner metadata", async () => {
    const fetcher = vi.fn().mockResolvedValue(response({ data: {} }));
    const gateway = createHttpGateway("/api/v1", fetcher, async () => "test-csrf");
    const content = emptyContent(); content.basic.displayName = "网络请求";
    await gateway.saveResume(content, { key: "same-request" });
    expect(fetcher).toHaveBeenCalledWith("/api/v1/resumes", expect.objectContaining({ credentials: "include", headers: expect.objectContaining({ "Idempotency-Key": "same-request" }) }));
    expect(JSON.parse(fetcher.mock.calls[0][1].body)).toEqual({ content });
  });
  it("does not fall back to demo on network errors", async () => {
    const gateway = createHttpGateway("/api/v1", vi.fn().mockRejectedValue(new TypeError("offline")));
    await expect(gateway.load()).rejects.toMatchObject({ code: "NETWORK_ERROR", retryable: true });
  });
  it("reports safe errors and rejects malformed responses", async () => {
    const gateway = createHttpGateway("/api/v1", vi.fn().mockResolvedValue(response({ error: { code: "SERVER_ERROR", message: "internal sensitive body" } }, 500)));
    await expect(gateway.load()).rejects.toMatchObject({ message: "服务暂时不可用，请稍后重试。" });
    await expect(createHttpGateway("/api/v1", vi.fn().mockResolvedValue(new Response("<html>"))).load()).rejects.toMatchObject({ code: "INVALID_RESPONSE" });
  });
  it("rejects cross-origin API bases", () => {
    expect(() => createHttpGateway("https://external.example")).toThrow();
    expect(() => createHttpGateway("//external.example")).toThrow();
  });
  it("retries ambiguous write responses with the original key and request", async () => {
    const fetcher = vi.fn().mockResolvedValueOnce(new Response("<html>", { status: 502 })).mockResolvedValueOnce(response({ data: {} }));
    const gateway = createHttpGateway("/api/v1", fetcher, async () => "test-csrf");
    const content = emptyContent(); content.basic.displayName = "重试";
    await expect(gateway.saveResume(content, { key: "stable-key" })).rejects.toMatchObject({ retryable: true, code: "HTTP_502" });
    await gateway.saveResume(content, { key: "stable-key" });
    expect(fetcher.mock.calls[0][0]).toBe(fetcher.mock.calls[1][0]);
    expect(fetcher.mock.calls[1][1].headers["Idempotency-Key"]).toBe("stable-key");
  });
  it("reports a non-JSON authentication error as definitive", async () => {
    const gateway = createHttpGateway("/api/v1", vi.fn().mockResolvedValue(new Response("login required", { status: 401 })));
    await expect(gateway.load()).rejects.toMatchObject({ code: "HTTP_401", retryable: false });
  });

  it("uploads multipart without a manual Content-Type and reads the workspace after 202", async () => {
    const initial = { ...emptyWorkspace(), resume: { id: "resume-1", currentVersionId: "version-1", rowVersion: 1 } };
    const ready = { ...initial, import: imported() };
    const fetcher = vi.fn()
      .mockResolvedValueOnce(response({ data: initial }))
      .mockResolvedValueOnce(response({ data: imported("UPLOADED") }, 202))
      .mockResolvedValueOnce(response({ data: ready }));
    const gateway = createHttpGateway("/api/v1", fetcher, async () => "test-csrf");
    const store = createAppStore(gateway);
    await store.refresh();
    const file = new File(["%PDF-text"], "resume.pdf", { type: "application/pdf" });
    try {
      expect(await store.run((service, options) => service.startImport(file, options), "import", { name: file.name, size: file.size })).toBe(true);
      const [path, request] = fetcher.mock.calls[1];
      expect(path).toBe("/api/v1/resume-imports");
      expect(request.method).toBe("POST");
      expect(request.credentials).toBe("include");
      const headers = new Headers(request.headers);
      expect(headers.has("Content-Type")).toBe(false);
      expect(headers.get("Idempotency-Key")).toBeTruthy();
      expect(headers.get("X-CSRF-TOKEN")).toBe("test-csrf");
      expect(request.body).toBeInstanceOf(FormData);
      const uploaded = request.body.get("file") as File;
      expect(uploaded.name).toBe("resume.pdf");
      expect(uploaded.type).toBe("application/pdf");
      expect(await uploaded.text()).toBe("%PDF-text");
      expect(request.body.get("resumeId")).toBe("resume-1");
      expect(fetcher.mock.calls[2][0]).toBe("/api/v1/workspace");
      expect(fetcher.mock.calls[2][1].method).toBe("GET");
      expect(fetcher).toHaveBeenCalledTimes(3);
      expect(store.workspace.value.import).toEqual(ready.import);
      expect(store.workspace.value.import?.status).toBe("READY");
    } finally { store.dispose(); }
  });

  it("accepts confirmation 200 with both expected versions and reads the saved workspace", async () => {
    const initial = { ...emptyWorkspace(), import: imported() };
    const confirmed = { ...initial, import: { ...imported(), status: "CONFIRMED" as const, rowVersion: 4 } };
    const fetcher = vi.fn()
      .mockResolvedValueOnce(response({ data: initial }))
      .mockResolvedValueOnce(response({ data: confirmed.import }, 200))
      .mockResolvedValueOnce(response({ data: confirmed }));
    const store = createAppStore(createHttpGateway("/api/v1", fetcher, async () => "test-csrf"));
    await store.refresh();
    const content = emptyContent(); content.basic.displayName = "核对内容";
    try {
      expect(await store.run((service, options) => service.confirmImport(content, options), "import-confirm", content,
        { expectedVersion: 7, expectedRowVersion: 3 })).toBe(true);
      const [path, request] = fetcher.mock.calls[1];
      expect(path).toBe("/api/v1/resume-imports/import%2F1/confirm");
      expect(request.method).toBe("POST");
      expect(new Headers(request.headers).get("Content-Type")).toBe("application/json");
      expect(JSON.parse(request.body)).toEqual({ content, expectedVersion: 7, expectedRowVersion: 3 });
      expect(fetcher.mock.calls[2][0]).toBe("/api/v1/workspace");
      expect(store.workspace.value.import?.status).toBe("CONFIRMED");
    } finally { store.dispose(); }
  });

  it.each([
    ["network", () => Promise.reject(new TypeError("offline"))],
    ["502", async () => new Response("<html>", { status: 502 })],
    ["malformed 202", async () => response({}, 202)],
  ])("keeps the original multipart request frozen after an ambiguous %s response", async (_name, fail) => {
    const initial = { ...emptyWorkspace(), resume: { id: "original-resume", currentVersionId: "v1", rowVersion: 1 } };
    const changed = { ...initial, resume: { ...initial.resume, id: "new-resume" } };
    const fetcher = vi.fn()
      .mockResolvedValueOnce(response({ data: initial }))
      .mockImplementationOnce(fail)
      .mockResolvedValueOnce(response({ data: changed }))
      .mockResolvedValueOnce(response({ data: imported("UPLOADED") }, 202));
    const gateway = createHttpGateway("/api/v1", fetcher, async () => "test-csrf");
    await gateway.load();
    const original = new File(["original text"], "original.pdf", { type: "application/pdf" });
    await expect(gateway.startImport(original, { key: "frozen-upload" })).rejects.toMatchObject({ retryable: true });
    await gateway.load();
    await gateway.startImport(new File(["new text"], "new.pdf", { type: "application/pdf" }), { key: "frozen-upload" });
    const first = fetcher.mock.calls[1], retry = fetcher.mock.calls[3];
    expect(retry[0]).toBe(first[0]);
    expect(retry[1].body).toBe(first[1].body);
    expect(retry[1].body.get("resumeId")).toBe("original-resume");
    expect((retry[1].body.get("file") as File).name).toBe("original.pdf");
    expect(await (retry[1].body.get("file") as File).text()).toBe("original text");
    expect(new Headers(retry[1].headers).get("Idempotency-Key")).toBe("frozen-upload");
    expect(new Headers(retry[1].headers).has("Content-Type")).toBe(false);
  });

  it("freezes the confirmation path, content and versions when an uncertain request is retried", async () => {
    const initial = { ...emptyWorkspace(), import: imported() };
    const changed = { ...initial, import: { ...imported(), id: "different-import", rowVersion: 9 } };
    const fetcher = vi.fn()
      .mockResolvedValueOnce(response({ data: initial }))
      .mockResolvedValueOnce(new Response("<html>", { status: 502 }))
      .mockResolvedValueOnce(response({ data: changed }))
      .mockResolvedValueOnce(response({ data: {} }, 200));
    const gateway = createHttpGateway("/api/v1", fetcher, async () => "test-csrf");
    await gateway.load();
    const original = emptyContent(); original.basic.displayName = "原确认内容";
    await expect(gateway.confirmImport(original, { key: "frozen-confirm", expectedVersion: 7, expectedRowVersion: 3 }))
      .rejects.toMatchObject({ retryable: true });
    await gateway.load();
    const changedContent = emptyContent(); changedContent.basic.displayName = "新确认内容";
    await gateway.confirmImport(changedContent, { key: "frozen-confirm", expectedVersion: 8, expectedRowVersion: 9 });
    const first = fetcher.mock.calls[1], retry = fetcher.mock.calls[3];
    expect(retry[0]).toBe("/api/v1/resume-imports/import%2F1/confirm");
    expect(retry[1].method).toBe(first[1].method);
    expect(retry[1].body).toBe(first[1].body);
    expect(JSON.parse(retry[1].body)).toEqual({ content: original, expectedVersion: 7, expectedRowVersion: 3 });
    expect(new Headers(retry[1].headers).get("Idempotency-Key")).toBe("frozen-confirm");
  });

  it("deletes an import without a saved resume and reloads an empty workspace", async () => {
    const initial = { ...emptyWorkspace(), import: imported() };
    const fetcher = vi.fn()
      .mockResolvedValueOnce(response({ data: initial }))
      .mockResolvedValueOnce(response({ data: {} }))
      .mockResolvedValueOnce(response({ data: emptyWorkspace() }));
    const store = createAppStore(createHttpGateway("/api/v1", fetcher, async () => "test-csrf"));
    await store.refresh();
    try {
      expect(await store.run((service, options) => service.deleteData(options), "delete", initial.import.id)).toBe(true);
      expect(fetcher.mock.calls[1][0]).toBe("/api/v1/resume-imports/import%2F1");
      expect(fetcher.mock.calls[1][1]).toMatchObject({ method: "DELETE", body: undefined });
      expect(new Headers(fetcher.mock.calls[1][1].headers).get("Idempotency-Key")).toBeTruthy();
      expect(fetcher.mock.calls[2][0]).toBe("/api/v1/workspace");
      expect(fetcher).toHaveBeenCalledTimes(3);
      expect(store.workspace.value).toEqual(emptyWorkspace());
    } finally { store.dispose(); }
  });
});

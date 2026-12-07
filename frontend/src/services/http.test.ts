import { describe, expect, it, vi } from "vitest";
import { createHttpGateway } from "./http";
import { emptyContent } from "../domain";
const response = (data: unknown, status = 200) => new Response(JSON.stringify(data), { status, headers: { "Content-Type": "application/json" } });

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
});

import { afterEach, describe, expect, it, vi } from "vitest";
import { accountRequest } from "../auth";
import {
  hasControlChars, normalizeModelConfigDraft, sanitizeModelConfigText,
} from "./modelConfigs";

describe("model configuration input sanitization", () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("strips invisible C0/C1 control and zero-width characters from URLs and names", () => {
    expect(sanitizeModelConfigText("\u0016https://api.openai.com/v1\u007f\u200b")).toBe("https://api.openai.com/v1");
    expect(sanitizeModelConfigText(" \thttps://api.openai.com/\tv1\u0085\uFEFF ")).toBe("https://api.openai.com/v1");
    expect(sanitizeModelConfigText("\u0016OpenAI 主力配置\t")).toBe("OpenAI 主力配置");
  });

  it("normalizes draft text fields without mutating apiKey", () => {
    const normalized = normalizeModelConfigDraft({
      name: "  测试配置\u0016 ",
      provider: "OPENAI_COMPATIBLE",
      baseUrl: "\u0016https://api.openai.com/v1\u001f",
      modelName: "gpt-4o\t",
      timeoutSeconds: 30,
      maxRetries: 1,
      enabled: false,
      apiKey: "\u0016sk-secret",
      clearApiKey: false,
    });
    expect(normalized.name).toBe("测试配置");
    expect(normalized.baseUrl).toBe("https://api.openai.com/v1");
    expect(normalized.modelName).toBe("gpt-4o");
    expect(normalized.apiKey).toBe("\u0016sk-secret");
    expect(hasControlChars(normalized.apiKey)).toBe(true);
    expect(hasControlChars("sk-clean-key")).toBe(false);
  });

  it("surfaces explicit server configuration guidance on 503 while masking generic 500 errors", async () => {
    const fetchMock = vi.fn()
      .mockResolvedValueOnce(new Response(JSON.stringify({ data: { token: "csrf-1" } }), { status: 200 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({
        error: {
          code: "MODEL_ALLOWED_HOSTS_UNAVAILABLE",
          message: "服务器尚未配置有效的 MODEL_ALLOWED_HOSTS 精确域名白名单，请配置后重启。",
          retryable: false,
        },
      }), { status: 503 }))
      .mockResolvedValueOnce(new Response(JSON.stringify({
        error: { code: "INTERNAL_ERROR", message: "sensitive stack detail", retryable: true },
      }), { status: 500 }));
    vi.stubGlobal("fetch", fetchMock);

    await expect(accountRequest("/model-configs", "POST", {})).rejects.toMatchObject({
      code: "MODEL_ALLOWED_HOSTS_UNAVAILABLE",
      message: "服务器尚未配置有效的 MODEL_ALLOWED_HOSTS 精确域名白名单，请配置后重启。",
      retryable: false,
    });
    await expect(accountRequest("/model-configs", "POST", {})).rejects.toMatchObject({
      code: "INTERNAL_ERROR",
      message: "服务暂时不可用。",
      retryable: true,
    });
  });
});

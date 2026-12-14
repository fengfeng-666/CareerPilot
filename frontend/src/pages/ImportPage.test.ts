import { describe, expect, it } from "vitest";
import { createSSRApp, ref, shallowRef } from "vue";
import { renderToString } from "vue/server-renderer";
import { careerPilotKey } from "../composables/useCareerPilot";
import type { CareerPilot } from "../composables/useCareerPilot";
import { emptyContent, emptyWorkspace } from "../domain";
import type { ImportResource } from "../domain";
import ImportPage from "./ImportPage.vue";

async function render(mode: "api" | "demo", resource: ImportResource | null = null, enabled = true) {
  const app = createSSRApp(ImportPage);
  app.provide(careerPilotKey, {
    mode, workspace: shallowRef({ ...emptyWorkspace(), import: resource,
      capabilities: { resume: true, modelConfig: true, analysis: false, resumeImport: enabled } }),
    importDraft: ref(resource?.content ?? null), errors: ref({}), busy: ref(false),
  } as unknown as CareerPilot);
  return renderToString(app);
}
const ready = (safeMessage: string | null): ImportResource => ({
  id: "import-1", status: "READY", rowVersion: 3, content: emptyContent(), sources: [], safeMessage,
});

describe("text PDF import page", () => {
  it("explains the supported format, limits, retention and server-side page validation", async () => {
    const html = await render("api");
    expect(html).toContain("可选中、复制文字");
    expect(html).toContain("2 MiB（2,097,152 字节）");
    expect(html).toContain("最多 10 页（页数由服务端校验）");
    expect(html).toContain("保守规则提取");
    expect(html).toContain("不支持扫描件 OCR，不调用 LLM");
    expect(html).toContain("24 小时后过期");
    expect(html).toContain("解析失败、确认保存或删除资料后清理原文件");
    expect(html).toContain('aria-describedby="import-support"');
  });

  it.each([
    "检测到双栏，阅读顺序可能错位，请核对。",
    "部分扫描页未提取，请补充。",
    "部分信息未识别，请核对并手工补充。",
  ])("displays a READY warning: %s", async safeMessage => {
    const html = await render("api", ready(safeMessage));
    expect(html).toContain('role="status"');
    expect(html).toContain(safeMessage);
    expect(html).toContain("提取结果仅为待核对草稿，可能遗漏或错位");
    expect(html).toContain("不确定的信息请保留未知");
    expect(html).toContain("确认并保存");
  });

  it("renders safeMessage as text rather than HTML", async () => {
    const html = await render("api", ready("<img src=x onerror=alert(1)>"));
    expect(html).toContain("&lt;img src=x onerror=alert(1)&gt;");
    expect(html).not.toContain("<img");
  });

  it("shows the review prompt without requiring the optional fieldSources or a warning", async () => {
    const html = await render("api", ready(null));
    expect(html).toContain("核对字段");
    expect(html).toContain("补充未识别内容");
    expect(html).not.toContain('role="status"');
  });

  it("preserves the demo sample UI without real-file upload or real retention promises", async () => {
    const html = await render("demo");
    expect(html).toContain("演示模式只使用合成 PDF，不读取设备文件");
    expect(html).toContain("导入 PDF 样例");
    expect(html).not.toContain('type="file"');
    expect(html).not.toContain("24 小时");
    expect(html).not.toContain("2 MiB");
  });

  it("keeps the disabled import capability fallback", async () => {
    const html = await render("api", null, false);
    expect(html).toContain("文件解析尚未接入");
    expect(html).toContain("手工填写");
    expect(html).not.toContain('type="file"');
  });
});

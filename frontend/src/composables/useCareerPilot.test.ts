import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { createRenderer, nextTick, reactive, ref } from "vue";
import { ApiError, emptyContent, emptyWorkspace } from "../domain";
import type { Gateway, Notice, Profile, ResumeContent } from "../domain";
import { createDemoGateway } from "../services/demo";
import { createAppStore } from "../store";
import { useCareerPilot } from "./useCareerPilot";
import type { CareerPilot } from "./useCareerPilot";
import type { Route } from "./useRoute";

const mocks = vi.hoisted(() => ({ notice: vi.fn(), logout: vi.fn(), me: vi.fn() }));
vi.mock("../services", () => ({ gateway: { getNotice: mocks.notice } }));
vi.mock("../auth", () => ({
  currentUser: mocks.me, logout: mocks.logout, getIdentityEpoch: () => 0,
}));

// A Vue renderer without a browser lets us exercise lifecycle and app-scoped refs.
interface Host { children: Host[]; parent?: Host }
const host = (): Host => ({ children: [] });
const renderer = createRenderer<Host, Host>({
  patchProp: () => {}, createElement: host, createText: host, createComment: host,
  setText: () => {}, setElementText: () => {},
  insert(node, parent) { node.parent = parent; parent.children.push(node); },
  remove: () => {}, parentNode: node => node.parent ?? null, nextSibling: () => null,
});
class FocusTarget { focus = vi.fn(); }
const cleanups: (() => void)[] = [];
let browser: EventTarget & { location: { hash: string }; confirm: ReturnType<typeof vi.fn> };
let origin: FocusTarget;
function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (failure: unknown) => void;
  const promise = new Promise<T>((ok, fail) => { resolve = ok; reject = fail; });
  return { promise, resolve, reject };
}
const content = (name: string): ResumeContent => ({ ...emptyContent(), basic: { displayName: name, contact: { email: null, phone: null } } });
const notice: Notice = { version: "notice-1", purpose: "分析", provider: "合成", retention: "内存" };
const sampleProfile = (): Profile => ({
  id: "profile-1", resumeVersionId: "version-1", previousVersionId: null, status: "DRAFT",
  conclusions: [{
    id: "claim-1", category: "实践", statement: "旧结论", basis: "自述", evidenceRefs: [], sourceTypes: ["USER_INPUT"],
    isInference: false, userConfirmation: "PENDING", verificationStatus: "NOT_INDEPENDENTLY_VERIFIED",
  }],
  preferences: { interests: [], locationPreference: null, jobIntent: null }, unknowns: [], sources: [],
  currentConfirmedProfileVersionId: null, profileHeadRowVersion: 1, isStale: false,
});
async function mount(service: Gateway, initialRoute: Route = "resume") {
  const app = createAppStore(service);
  await app.refresh();
  const route = ref<Route>(initialRoute);
  let context!: CareerPilot;
  const view = renderer.createApp({
    setup() { context = useCareerPilot(app, route); return () => null; },
  });
  view.mount(host());
  cleanups.push(() => { view.unmount(); app.dispose(); });
  await nextTick();
  return { context, app, route, unmount: () => view.unmount() };
}
function savedGateway() {
  const state = emptyWorkspace();
  state.resume = { id: "resume-1", currentVersionId: "version-1", rowVersion: 1 };
  state.versions = [{ id: "version-1", resumeId: "resume-1", versionNo: 1, content: content("服务器资料"), sources: [], createdAt: "" }];
  const service = createDemoGateway();
  service.load = vi.fn(async () => structuredClone(state));
  return { state, service };
}

beforeEach(() => {
  origin = new FocusTarget();
  browser = Object.assign(new EventTarget(), { location: { hash: "" }, confirm: vi.fn(() => true) });
  vi.stubGlobal("window", browser);
  vi.stubGlobal("HTMLElement", FocusTarget);
  vi.stubGlobal("document", { title: "", activeElement: origin, getElementById: () => origin });
  mocks.notice.mockReset().mockResolvedValue(notice);
  mocks.logout.mockReset().mockResolvedValue(undefined);
  mocks.me.mockReset().mockResolvedValue({ id: "user-1", username: "synthetic" });
});
afterEach(() => {
  cleanups.splice(0).forEach(cleanup => cleanup());
  vi.unstubAllGlobals();
});

describe("Vue business migration safeguards", () => {
  it("passes plain JSON to demo and keeps a resume draft across routes and version conflicts", async () => {
    const service = createDemoGateway();
    await service.saveResume(content("初始资料"), { key: "initial" });
    const { context, app, route } = await mount(service);
    context.updateDraft(reactive(content("保留的草稿")));
    route.value = "home";
    await nextTick();
    expect(context.dirty.value).toBe(true);
    expect(context.message.value).toContain("草稿已保留");
    await service.saveResume(content("另一个窗口"), { key: "other", expectedVersion: 1 });
    await app.refresh();
    await nextTick();
    expect(context.draft.value.basic.displayName).toBe("保留的草稿");
    expect(context.draftBase.value).toBe(1);
    await context.save();
    expect(context.conflict.value).toBe(true);
    expect(context.dirty.value).toBe(true);
    context.showModal({ type: "version", version: context.version.value! });
    context.adoptResumeBaseline();
    expect(context.draft.value.basic.displayName).toBe("保留的草稿");
    await context.save();
    await nextTick();
    expect(context.dirty.value).toBe(false);
    expect(context.version.value?.versionNo).toBe(3);
    expect(context.draftBase.value).toBe(3);
    expect(context.version.value?.content.basic.displayName).toBe("保留的草稿");
  });

  it("preserves claims and preference edits when the same profile ID gets a new head", async () => {
    const { state, service } = savedGateway();
    state.profile = sampleProfile();
    service.reviseProfile = vi.fn(async () => {});
    const { context, app } = await mount(service, "profile");
    context.changeClaim(0, "CONFIRMED");
    context.changePreference("locationPreference", "上海");
    state.profile.profileHeadRowVersion = 2;
    state.profile.conclusions[0].statement = "服务器新结论";
    await app.refresh();
    await nextTick();
    expect(context.claims.value[0].statement).toBe("旧结论");
    expect(context.preferences.value.locationPreference).toBe("上海");
    expect(context.profileBase.value?.head).toBe(1);
    expect(await context.persistProfile()).toBe(false);
    expect(service.reviseProfile).not.toHaveBeenCalled();
    context.adoptProfileBaseline();
    await context.persistProfile();
    expect(service.reviseProfile).toHaveBeenCalledWith(
      expect.any(Array), expect.objectContaining({ locationPreference: "上海" }),
      expect.objectContaining({ expectedRowVersion: 2 }),
    );
    // Both DTOs must be cloneable by the unchanged demo service.
    const [inputClaims, inputPreferences] = vi.mocked(service.reviseProfile).mock.calls[0];
    expect(() => structuredClone(inputClaims)).not.toThrow();
    expect(() => structuredClone(inputPreferences)).not.toThrow();
  });

  it("invalidates late notices on route changes without unlocking a newer request", async () => {
    const first = deferred<Notice>(), second = deferred<Notice>();
    mocks.notice.mockReturnValueOnce(first.promise).mockReturnValueOnce(second.promise);
    const { service } = savedGateway();
    const { context, route } = await mount(service);
    const firstRequest = context.beginAnalysis();
    await context.beginAnalysis();
    expect(mocks.notice).toHaveBeenCalledTimes(1);
    route.value = "home";
    await nextTick();
    expect(context.busy.value).toBe(false);
    const secondRequest = context.beginAnalysis();
    first.resolve(notice);
    await firstRequest;
    expect(context.modal.value).toBeNull();
    expect(context.busy.value).toBe(true);
    second.resolve(notice);
    await secondRequest;
    expect(context.modal.value?.type).toBe("notice");
    expect(context.modalOrigin.value).toBe(origin);
    expect(context.busy.value).toBe(false);
    context.showModal({ type: "versions" });
    context.showModal({ type: "version", version: context.version.value! });
    expect(context.modalOrigin.value).toBe(origin);
  });

  it("invalidates notices when the session expires and clears account-scoped drafts", async () => {
    const pending = deferred<Notice>();
    mocks.notice.mockReturnValue(pending.promise);
    const { service } = savedGateway();
    service.mode = "api";
    const { context } = await mount(service, "home");
    context.updateDraft(content("账号草稿"));
    const request = context.beginAnalysis();
    browser.dispatchEvent(new Event("careerpilot:session-expired"));
    pending.resolve(notice);
    await request;
    expect(context.user.value).toBeNull();
    expect(context.modal.value).toBeNull();
    expect(context.dirty.value).toBe(false);
    expect(context.busy.value).toBe(false);
    expect(context.draft.value.basic.displayName).toBe("");
  });

  it("protects beforeunload and requires confirmation before a synchronously locked logout", async () => {
    const pending = deferred<void>();
    const { service } = savedGateway();
    service.mode = "api";
    const { context } = await mount(service, "privacy");
    context.updateDraft(content("尚未保存"));
    const event = new Event("beforeunload", { cancelable: true });
    browser.dispatchEvent(event);
    expect(event.defaultPrevented).toBe(true);
    browser.confirm.mockReturnValue(false);
    await context.signOut();
    expect(mocks.logout).not.toHaveBeenCalled();
    expect(context.dirty.value).toBe(true);
    browser.confirm.mockReturnValue(true);
    mocks.logout.mockReturnValue(pending.promise);
    const request = context.signOut();
    await context.signOut();
    expect(mocks.logout).toHaveBeenCalledTimes(1);
    expect(context.localOperation.value).toBe("logout");
    pending.resolve();
    await request;
    expect(context.user.value).toBeNull();
    expect(context.dirty.value).toBe(false);
    const cleanEvent = new Event("beforeunload", { cancelable: true });
    browser.dispatchEvent(cleanEvent);
    expect(cleanEvent.defaultPrevented).toBe(false);
  });

  it("keeps import edits across routes, focuses invalid fields and confirms replacing a resume draft", async () => {
    const { state, service } = savedGateway();
    state.import = { id: "import-1", status: "READY", rowVersion: 2, content: content("导入资料"), sources: [], safeMessage: null };
    service.confirmImport = vi.fn(async () => {});
    const { context, route } = await mount(service, "import");
    context.updateImport(reactive(content("")));
    const invalid = { focus: vi.fn(), matches: () => true, scrollIntoView: vi.fn() }, form = { querySelector: vi.fn(() => invalid) };
    await context.confirmImport(form as unknown as HTMLFormElement);
    expect(invalid.focus).toHaveBeenCalledOnce();
    route.value = "home";
    await nextTick();
    expect(context.importDirty.value).toBe(true);
    const event = new Event("beforeunload", { cancelable: true });
    browser.dispatchEvent(event);
    expect(event.defaultPrevented).toBe(true);
    context.updateImport(reactive(content("核对后的导入资料")));
    context.updateDraft(content("手工草稿"));
    browser.confirm.mockReturnValue(false);
    await context.confirmImport();
    expect(service.confirmImport).not.toHaveBeenCalled();
    browser.confirm.mockReturnValue(true);
    await context.confirmImport();
    const [input, options] = vi.mocked(service.confirmImport).mock.calls[0];
    expect(() => structuredClone(input)).not.toThrow();
    expect(options.expectedVersion).toBe(1);
    expect(options.expectedRowVersion).toBe(2);
    expect(context.importDirty.value).toBe(false);
    expect(context.dirty.value).toBe(false);
  });

  it("keeps committed local content if reloading fails, then adopts the successfully reloaded version", async () => {
    const service = createDemoGateway();
    await service.saveResume(content("旧版本"), { key: "initial" });
    const { context, app } = await mount(service);
    const load = service.load;
    service.load = vi.fn().mockRejectedValue(new Error("读取中断"));
    context.updateDraft(content("已提交但未读回"));
    await context.save();
    await nextTick();
    expect(context.loadError.value).toContain("操作已提交");
    expect(context.draft.value.basic.displayName).toBe("已提交但未读回");
    expect(context.dirty.value).toBe(false);
    service.load = load;
    await app.refresh();
    await nextTick();
    expect(context.draft.value.basic.displayName).toBe("已提交但未读回");
    expect(context.draftBase.value).toBe(2);
  });

  it("locks duplicate successful login events through the workspace refresh", async () => {
    const { service } = savedGateway();
    service.mode = "api";
    mocks.me.mockRejectedValue(new Error("尚未登录"));
    const { context } = await mount(service);
    const pending = deferred<ReturnType<typeof emptyWorkspace>>();
    service.load = vi.fn(() => pending.promise);
    const request = context.signIn({ id: "user-2", username: "synthetic" });
    await context.signIn({ id: "user-2", username: "synthetic" });
    expect(service.load).toHaveBeenCalledTimes(1);
    expect(context.localOperation.value).toBe("login");
    pending.resolve(emptyWorkspace());
    await request;
    expect(context.busy.value).toBe(false);
    expect(context.user.value?.id).toBe("user-2");
  });

  it("does not adopt a newer profile head while an unsaved correction is open", async () => {
    const { state, service } = savedGateway();
    state.profile = sampleProfile();
    const { context, app } = await mount(service, "profile");
    context.editClaim(0);
    context.claimText.value = "弹窗里的修订";
    state.profile.profileHeadRowVersion = 2;
    state.profile.conclusions[0].statement = "另一处的新结论";
    await app.refresh();
    await nextTick();
    expect(context.profileBase.value?.head).toBe(1);
    context.saveClaim();
    expect(context.claims.value[0].statement).toBe("弹窗里的修订");
    expect(context.profileDirty.value).toBe(true);
    expect(context.profileBaselineChanged.value).toBe(true);
  });

  it("recovers a first-create conflict without discarding the local draft", async () => {
    let state = emptyWorkspace();
    const service = createDemoGateway();
    service.load = vi.fn(async () => structuredClone(state));
    service.saveResume = vi.fn(async () => {
      state = savedGateway().state;
      throw new ApiError("RESUME_EXISTS", "另一个窗口已创建简历");
    });
    const { context } = await mount(service);
    context.updateDraft(content("首次创建的本地草稿"));
    await context.save();
    await nextTick();
    expect(context.conflict.value).toBe(true);
    expect(context.dirty.value).toBe(true);
    expect(context.version.value?.versionNo).toBe(1);
    expect(context.draft.value.basic.displayName).toBe("首次创建的本地草稿");
    context.showModal({ type: "version", version: context.version.value! });
    context.adoptResumeBaseline();
    expect(context.draftBase.value).toBe(1);
    expect(context.draft.value.basic.displayName).toBe("首次创建的本地草稿");
  });

  it("asks before discarding an unsaved correction on every close path", async () => {
    const { state, service } = savedGateway();
    state.profile = sampleProfile();
    const { context } = await mount(service, "profile");
    context.editClaim(0);
    context.claimText.value = "尚未保存的纠正";
    browser.confirm.mockReturnValue(false);
    context.closeModal();
    expect(context.modal.value?.type).toBe("claim");
    expect(context.claimText.value).toBe("尚未保存的纠正");
    browser.confirm.mockReturnValue(true);
    context.closeModal();
    expect(context.modal.value).toBeNull();
  });
});

describe("text PDF import safeguards", () => {
  const select = (context: CareerPilot, file: File | null) =>
    context.selectFile({ target: { files: file ? [file] : [] } } as unknown as Event);

  it.each([
    ["missing", () => null, "请选择 PDF 文件"],
    ["wrong extension", () => new File(["text"], "resume.txt", { type: "application/pdf" }), "请选择 PDF 文件"],
    ["wrong MIME", () => new File(["text"], "resume.pdf", { type: "text/plain" }), "请选择 PDF 文件"],
    ["empty", () => new File([], "resume.pdf", { type: "application/pdf" }), "PDF 文件为空"],
    ["over 2 MiB", () => new File([new Uint8Array(2 * 1024 * 1024 + 1)], "resume.pdf", { type: "application/pdf" }), "2,097,152 字节"],
  ])("rejects %s files before sending a request and preserves dirty drafts", async (_name, makeFile, message) => {
    const { state, service } = savedGateway();
    service.mode = "api";
    service.startImport = vi.fn(async () => {});
    state.import = { id: "import-1", status: "READY", rowVersion: 2, content: content("原导入"), sources: [], safeMessage: null };
    const { context } = await mount(service, "import");
    context.updateDraft(content("未保存的手填"));
    context.updateImport(content("未确认的导入编辑"));
    const file = makeFile();
    select(context, file);
    await context.startImport();
    expect(service.startImport).not.toHaveBeenCalled();
    expect(context.failed.value).toBe(true);
    expect(context.message.value).toContain(message);
    expect(context.file.value).toBe(file);
    expect(context.dirty.value).toBe(true);
    expect(context.importDirty.value).toBe(true);
    expect(context.draft.value.basic.displayName).toBe("未保存的手填");
    expect(context.importDraft.value?.basic.displayName).toBe("未确认的导入编辑");
    expect(context.workspace.value.import?.id).toBe("import-1");
  });

  it.each([
    ["exactly 2 MiB", () => new File([new Uint8Array(2 * 1024 * 1024)], "resume.pdf", { type: "application/pdf" })],
    ["uppercase extension without MIME", () => new File(["text"], "resume.PDF")],
  ])("accepts %s and adopts the import from the post-upload workspace read", async (_name, makeFile) => {
    const { state, service } = savedGateway();
    service.mode = "api";
    service.startImport = vi.fn(async () => {
      state.import = { id: "import-1", status: "READY", rowVersion: 3, content: content("服务器提取草稿"), sources: [],
        safeMessage: "部分扫描页未提取，请补充。", fieldSources: { "/basic/displayName": [] } };
    });
    const { context } = await mount(service, "import");
    const reads = vi.mocked(service.load).mock.calls.length;
    const file = makeFile();
    select(context, file);
    await context.startImport();
    expect(service.startImport).toHaveBeenCalledWith(file, expect.objectContaining({ key: expect.any(String) }));
    expect(service.load).toHaveBeenCalledTimes(reads + 1);
    expect(context.workspace.value.import?.safeMessage).toBe("部分扫描页未提取，请补充。");
    expect(context.importDraft.value?.basic.displayName).toBe("服务器提取草稿");
    expect(context.file.value).toBeNull();
  });

  it("keeps the selected file and idempotency key for an unchanged ambiguous upload retry", async () => {
    const { service } = savedGateway();
    service.mode = "api";
    service.startImport = vi.fn()
      .mockRejectedValueOnce(new ApiError("NETWORK_ERROR", "响应丢失", true))
      .mockResolvedValueOnce(undefined);
    const { context } = await mount(service, "import");
    const file = new File(["text"], "resume.pdf", { type: "application/pdf" });
    select(context, file);
    await context.startImport();
    expect(context.file.value).toBe(file);
    expect(context.failed.value).toBe(true);
    await context.startImport();
    const first = vi.mocked(service.startImport).mock.calls[0], retry = vi.mocked(service.startImport).mock.calls[1];
    expect(retry[0]).toBe(first[0]);
    expect(retry[1].key).toBe(first[1].key);
    expect(context.file.value).toBeNull();
  });

  it("preserves dirty import content and its original row version across a conflicting refresh", async () => {
    const { state, service } = savedGateway();
    state.import = { id: "import-1", status: "READY", rowVersion: 2, content: content("原提取"), sources: [], safeMessage: null };
    service.confirmImport = vi.fn(async () => { throw new ApiError("VERSION_CONFLICT", "导入草稿已变化"); });
    const { context, app } = await mount(service, "import");
    context.updateImport(reactive(content("用户核对编辑")));
    state.import = { ...state.import, rowVersion: 3, content: content("服务端新提取") };
    await app.refresh();
    await nextTick();
    expect(context.importDraft.value?.basic.displayName).toBe("用户核对编辑");
    await context.confirmImport();
    expect(service.confirmImport).toHaveBeenCalledWith(content("用户核对编辑"),
      expect.objectContaining({ expectedVersion: 1, expectedRowVersion: 2 }));
    expect(context.importDirty.value).toBe(true);
    expect(context.importDraft.value?.basic.displayName).toBe("用户核对编辑");
    expect(context.conflict.value).toBe(true);
  });

  it("blocks confirmation of a different import without discarding dirty edits", async () => {
    const { state, service } = savedGateway();
    state.import = { id: "import-1", status: "READY", rowVersion: 2, content: content("原提取"), sources: [], safeMessage: null };
    service.confirmImport = vi.fn(async () => {});
    const { context, app } = await mount(service, "import");
    context.updateImport(content("用户核对编辑"));
    state.import = { ...state.import, id: "import-2" };
    await app.refresh();
    await nextTick();
    await context.confirmImport();
    expect(service.confirmImport).not.toHaveBeenCalled();
    expect(context.importDirty.value).toBe(true);
    expect(context.importDraft.value?.basic.displayName).toBe("用户核对编辑");
    expect(context.message.value).toContain("当前编辑已保留");
  });

  it.each(["UPLOADED", "PARSING", "FAILED", "CONFIRMED"] as const)("does not confirm a draft in %s state", async status => {
    const { state, service } = savedGateway();
    state.import = { id: "import-1", status: "READY", rowVersion: 2, content: content("原提取"), sources: [], safeMessage: null };
    service.confirmImport = vi.fn(async () => {});
    const { context, app } = await mount(service, "import");
    context.updateImport(content("保留编辑"));
    state.import = { ...state.import, status, content: null };
    await app.refresh();
    await nextTick();
    await context.confirmImport();
    expect(service.confirmImport).not.toHaveBeenCalled();
    expect(context.importDirty.value).toBe(true);
    expect(context.importDraft.value?.basic.displayName).toBe("保留编辑");
    expect(context.message.value).toContain("当前不可确认");
  });

  it("confirms a first resume without inventing an expected resume version", async () => {
    const state = emptyWorkspace();
    state.import = { id: "import-1", status: "READY", rowVersion: 2, content: content("首次导入"), sources: [], safeMessage: null };
    const service = createDemoGateway();
    service.mode = "api";
    service.load = vi.fn(async () => structuredClone(state));
    service.confirmImport = vi.fn(async () => {});
    const { context } = await mount(service, "import");
    await context.confirmImport();
    const options = vi.mocked(service.confirmImport).mock.calls[0][1];
    expect(options.expectedVersion).toBeUndefined();
    expect(options.expectedRowVersion).toBe(2);
  });

  it("clears local import edits after deleting data when no resume has been saved", async () => {
    let state = emptyWorkspace();
    state.import = { id: "import-1", status: "READY", rowVersion: 2, content: content("待删除导入"), sources: [], safeMessage: null };
    const service = createDemoGateway();
    service.mode = "api";
    service.load = vi.fn(async () => structuredClone(state));
    service.deleteData = vi.fn(async () => { state = emptyWorkspace(); });
    const { context } = await mount(service, "privacy");
    context.updateImport(content("未确认的修改"));
    select(context, new File(["text"], "resume.pdf", { type: "application/pdf" }));
    context.showModal({ type: "delete" });
    await context.deleteData();
    expect(service.deleteData).toHaveBeenCalledOnce();
    expect(context.workspace.value.import).toBeNull();
    expect(context.importDirty.value).toBe(false);
    expect(context.importDraft.value).toBeNull();
    expect(context.file.value).toBeNull();
  });

  it("continues to use only the synthetic sample in demo mode", async () => {
    const service = createDemoGateway();
    const startImport = vi.spyOn(service, "startImport");
    const { context } = await mount(service, "import");
    // Device files are never passed to the demo adapter, even if selected programmatically.
    select(context, new File([], "device.pdf", { type: "application/pdf" }));
    await context.startImport();
    expect(startImport).toHaveBeenCalledWith(null, expect.objectContaining({ key: expect.any(String) }));
    expect(context.workspace.value.import?.status).toBe("UPLOADED");
    expect(context.file.value).toBeNull();
    await service.deleteData({ key: "cleanup-import" });
  });
});

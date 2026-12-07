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

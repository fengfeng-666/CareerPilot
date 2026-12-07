import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { emptyContent, latestTask, latestVersion, newId } from "../domain";
import { createDemoGateway } from "./demo";
import type { Gateway } from "../domain";

let gateway: Gateway;
const options = (expectedRowVersion?: number) => ({ key: newId(), expectedRowVersion });
async function saved() {
  const content = emptyContent(); content.basic.displayName = "合成测试";
  content.skills = [{ id: newId(), name: "Java", selfReportedLevel: "课程学习过", practiceDescription: "" }];
  await gateway.saveResume(content, options());
  return content;
}
async function draftProfile() {
  await saved();
  const notice = await gateway.getNotice();
  await gateway.consent(notice.version, options());
  await gateway.startAnalysis("FULL_ANALYSIS", options());
  await vi.runAllTimersAsync();
  const snapshot = await gateway.load();
  await gateway.answer(snapshot.clarification!.questions.map(q => ({ questionId: q.id, answerText: "", answerStatus: "UNKNOWN" })), options(latestTask(snapshot)!.rowVersion));
  return gateway.load();
}
beforeEach(() => { vi.useFakeTimers(); gateway = createDemoGateway(10); });
afterEach(() => vi.useRealTimers());

describe("in-memory adapter constraints", () => {
  it("saves sparse content and creates immutable versions", async () => {
    const sparse = emptyContent(); sparse.basic.displayName = "稀疏";
    await gateway.saveResume(sparse, options());
    sparse.basic.displayName = "修改";
    await gateway.saveResume(sparse, { key: newId(), expectedVersion: 1 });
    const snapshot = await gateway.load();
    expect(snapshot.versions[0].content.basic.displayName).toBe("稀疏");
    expect(snapshot.versions).toHaveLength(2);
  });
  it("deduplicates the same request and rejects conflicts", async () => {
    const content = emptyContent(); content.basic.displayName = "同键";
    const key = newId();
    await gateway.saveResume(content, { key });
    await gateway.saveResume(content, { key });
    expect((await gateway.load()).versions).toHaveLength(1);
    await expect(gateway.saveResume({ ...content, basic: { ...content.basic, displayName: "不同内容" } }, { key })).rejects.toMatchObject({ code: "IDEMPOTENCY_CONFLICT" });
    await expect(gateway.saveResume(content, { key: newId(), expectedVersion: 0 })).rejects.toMatchObject({ code: "VERSION_CONFLICT" });
  });
  it("requires consent and prevents terminal cancellation", async () => {
    await saved();
    await expect(gateway.startAnalysis("FULL_ANALYSIS", options())).rejects.toMatchObject({ code: "CONSENT_REQUIRED" });
    await gateway.consent((await gateway.getNotice()).version, options());
    await gateway.startAnalysis("FULL_ANALYSIS", options());
    let snapshot = await gateway.load();
    await gateway.cancel(options(latestTask(snapshot)!.rowVersion));
    await vi.runAllTimersAsync();
    snapshot = await gateway.load();
    expect(latestTask(snapshot)!.status).toBe("CANCELLED");
    await expect(gateway.cancel(options(latestTask(snapshot)!.rowVersion))).rejects.toMatchObject({ code: "INVALID_TASK_STATE" });
  });
  it("binds sources without contact fields and preserves unknown answers", async () => {
    const snapshot = await draftProfile();
    expect(snapshot.profile!.sources.some(source => source.locator.startsWith("/basic"))).toBe(false);
    expect(snapshot.profile!.unknowns.length).toBeGreaterThan(0);
    expect(latestTask(snapshot)!.status).toBe("WAITING_CONFIRMATION");
    await expect(gateway.confirmProfile(options(snapshot.profile!.profileHeadRowVersion))).rejects.toMatchObject({ code: "CONFIRMATION_REQUIRED" });
  });
  it("corrected claims override old evidence and confirmation is a new version", async () => {
    let snapshot = await draftProfile();
    const originalId = snapshot.profile!.id;
    await gateway.reviseProfile(snapshot.profile!.conclusions.map(c => ({ ...c, statement: "仅学习过 Python", userConfirmation: "CONFIRMED" })), snapshot.profile!.preferences, options(snapshot.profile!.profileHeadRowVersion));
    snapshot = await gateway.load();
    expect(snapshot.profile!.id).not.toBe(originalId);
    expect(snapshot.profile!.sources.some(source => source.originType === "USER_CORRECTION")).toBe(true);
    const draftId = snapshot.profile!.id;
    await gateway.confirmProfile(options(snapshot.profile!.profileHeadRowVersion));
    await vi.runAllTimersAsync();
    snapshot = await gateway.load();
    expect(snapshot.profile!.id).not.toBe(draftId);
    expect(snapshot.recommendation!.candidates).toEqual([]);
    await gateway.select("DEFERRED", [], options());
    expect((await gateway.load()).selection!.decision).toBe("DEFERRED");
  });
  it("marks results stale on resume updates", async () => {
    let snapshot = await draftProfile();
    await gateway.reviseProfile(snapshot.profile!.conclusions.map(c => ({ ...c, userConfirmation: "CONFIRMED" })), snapshot.profile!.preferences, options(snapshot.profile!.profileHeadRowVersion));
    snapshot = await gateway.load();
    await gateway.confirmProfile(options(snapshot.profile!.profileHeadRowVersion));
    await vi.runAllTimersAsync();
    snapshot = await gateway.load();
    await gateway.saveResume(latestVersion(snapshot)!.content, { key: newId(), expectedVersion: 1 });
    await expect(gateway.select("SELECTED", ["backend"], options())).rejects.toMatchObject({ code: "STALE_INPUT" });
  });
  it("deletion invalidates pending analysis and import callbacks", async () => {
    await saved(); await gateway.consent((await gateway.getNotice()).version, options());
    await gateway.startAnalysis("FULL_ANALYSIS", options());
    await gateway.startImport(null, options());
    await gateway.deleteData(options());
    await vi.runAllTimersAsync();
    const snapshot = await gateway.load();
    expect(snapshot.resume).toBeNull(); expect(snapshot.import).toBeNull(); expect(snapshot.profile).toBeNull();
    expect(snapshot.deletion!.status).toBe("COMPLETED");
  });
  it("does not replay a saved resource after deletion", async () => {
    const content = emptyContent(); content.basic.displayName = "需删除";
    const key = newId(); await gateway.saveResume(content, { key }); await gateway.deleteData(options());
    await expect(gateway.saveResume(content, { key })).rejects.toMatchObject({ code: "RESOURCE_DELETED" });
  });
  it("does not let analysis execution invalidate independent imports", async () => {
    await saved(); await gateway.consent((await gateway.getNotice()).version, options());
    await gateway.startImport(null, options());
    await gateway.startAnalysis("FULL_ANALYSIS", options());
    await vi.runAllTimersAsync();
    expect((await gateway.load()).import!.status).toBe("READY");
    await expect(gateway.startAnalysis("FULL_ANALYSIS", options())).rejects.toMatchObject({ code: "TASK_IN_PROGRESS" });
  });
  it("does not replay old keys after creating new data following deletion", async () => {
    const content = emptyContent(); content.basic.displayName = "旧资料";
    const oldKey = newId(); await gateway.saveResume(content, { key: oldKey });
    await gateway.deleteData(options()); await vi.runAllTimersAsync();
    await gateway.saveResume({ ...content, basic: { ...content.basic, displayName: "新资料" } }, options());
    await expect(gateway.saveResume(content, { key: oldKey })).rejects.toMatchObject({ code: "RESOURCE_DELETED" });
  });
  it("retains original file sources when imported fields are corrected", async () => {
    await gateway.startImport(null, options()); await vi.runAllTimersAsync();
    const imported = (await gateway.load()).import!;
    const content = structuredClone(imported.content!);
    content.skills[0].name = "Python";
    await gateway.confirmImport(content, { key: newId(), expectedRowVersion: imported.rowVersion });
    const version = latestVersion(await gateway.load())!;
    expect(version.sources.some(source => source.originType === "FILE_EXTRACT")).toBe(true);
    expect(version.sources.find(source => source.text === "Python")!.derivedFromSourceIds).toContain(imported.sources[0].id);
  });
  it("independent old-profile edits cannot hijack a new clarification task", async () => {
    let snapshot = await draftProfile();
    await gateway.reviseProfile(snapshot.profile!.conclusions.map(c => ({ ...c, userConfirmation: "CONFIRMED" })), snapshot.profile!.preferences, options(snapshot.profile!.profileHeadRowVersion));
    snapshot = await gateway.load(); await gateway.confirmProfile(options(snapshot.profile!.profileHeadRowVersion)); await vi.runAllTimersAsync();
    await gateway.startAnalysis("FULL_ANALYSIS", options()); await vi.runAllTimersAsync();
    snapshot = await gateway.load();
    await gateway.reviseProfile(snapshot.profile!.conclusions, { ...snapshot.profile!.preferences, jobIntent: "用户补充" }, options(snapshot.profile!.profileHeadRowVersion));
    expect(latestTask(await gateway.load())!.status).toBe("WAITING_INPUT");
  });
});

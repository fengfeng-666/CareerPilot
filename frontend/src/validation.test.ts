import { describe, expect, it } from "vitest";
import { emptyContent } from "./domain";
import { safeLink, validateCredentials, validateResume } from "./validation";

describe("resume validation", () => {
  it("accepts sparse content with a display name", () => {
    const content = emptyContent(); content.basic.displayName = "合成";
    expect(validateResume(content)).toEqual({});
  });
  it("reports required and unsafe link fields", () => {
    const content = emptyContent(); content.links = [{ id: "link", label: "", url: "javascript:alert(1)" }];
    expect(validateResume(content)).toHaveProperty("basic.displayName");
    expect(validateResume(content)).toHaveProperty("links.0.url");
    expect(safeLink("https://example.com")).toBe(true);
  });
  it("reports reversed dates and invalid email", () => {
    const content = emptyContent(); content.basic.displayName = "测试"; content.basic.contact.email = "invalid";
    content.education = [{ id: "education", school: "", major: "", degree: "", studyStatus: "UNKNOWN", startDate: "2026-12-01", endDate: "2026-01-01" }];
    expect(validateResume(content)).toHaveProperty("education.0.endDate");
    expect(validateResume(content)).toHaveProperty("basic.contact.email");
  });
  it("rejects nonexistent calendar dates", () => {
    const content = emptyContent(); content.basic.displayName = "合成";
    content.education = [{ id: "education", school: "", major: "", degree: "", studyStatus: "UNKNOWN", startDate: "2026-02-30", endDate: null }];
    expect(validateResume(content)).toHaveProperty("education.0.startDate");
  });
  it("matches the server limit on repeated entries and nested lists", () => {
    const content = emptyContent(); content.basic.displayName = "合成";
    content.links = Array.from({ length: 51 }, (_, index) => ({ id: String(index), label: "", url: "" }));
    content.projects = [{ id: "project", name: "", goal: "", role: "", technologies: Array(51).fill("Java"), work: "", outcomes: [] }];
    expect(validateResume(content)).toHaveProperty("links");
    expect(validateResume(content)).toHaveProperty("projects.0.technologies");
  });
});

describe("credential validation", () => {
  it("accepts valid usernames including hyphens", () => {
    expect(validateCredentials("test-user_1", "test-password")).toEqual({});
  });
  it("reports username and short password fields independently", () => {
    expect(validateCredentials("名字", "short")).toHaveProperty("username");
    expect(validateCredentials("名字", "short")).toHaveProperty("password");
  });
  it("validates UTF-8 byte length rather than just character count", () => {
    expect(validateCredentials("test_user", "中".repeat(24))).toEqual({});
    expect(validateCredentials("test_user", "中".repeat(25))).toHaveProperty("password");
  });
});

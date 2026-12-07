import { describe, expect, it } from "vitest";
import { emptyContent } from "./domain";
import { safeLink, validateResume } from "./validation";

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
});

"""Check the reference-based editor layout without altering a running API service."""
import argparse
from pathlib import Path
from playwright.sync_api import sync_playwright


def run(url):
    output = Path(__file__).resolve().parents[1] / "test-results"
    with sync_playwright() as runner:
        browser = runner.chromium.launch(channel="msedge", headless=True)
        page = browser.new_page(viewport={"width": 1680, "height": 1050})
        errors = []
        page.on("pageerror", lambda error: errors.append(str(error)))
        page.goto(url + "#resume")
        assert page.locator(".resume-module-nav button").count() == 6
        assert page.locator(".resume-edit-pane .editor-section").count() == 1
        page.get_by_role("button", name="保存简历", exact=True).click()
        page.get_by_label("展示名（必填）", exact=True).wait_for()
        assert page.get_by_label("展示名（必填）", exact=True).get_attribute("aria-invalid") == "true"
        assert page.evaluate("document.activeElement.getAttribute('aria-invalid')") == "true"
        page.get_by_label("展示名（必填）", exact=True).fill("合成体验样例")
        page.get_by_role("button", name="项目经历", exact=True).click()
        page.get_by_role("button", name="添加项目经历", exact=True).click()
        assert page.evaluate("document.activeElement.tagName") == "INPUT"
        page.get_by_label("项目名称", exact=True).fill("课程报名系统")
        page.get_by_label("实际工作", exact=True).fill("本人实现报名接口与数据表；页面由队友完成。")
        page.get_by_role("button", name="基本信息", exact=True).click()
        assert page.get_by_label("展示名（必填）", exact=True).input_value() == "合成体验样例"
        page.get_by_role("button", name="项目经历", exact=True).click()
        assert page.get_by_label("项目名称", exact=True).input_value() == "课程报名系统"
        page.get_by_role("button", name="教育经历", exact=True).click()
        page.get_by_role("button", name="添加教育经历", exact=True).click()
        page.get_by_label("开始日期", exact=True).fill("2026-12-01")
        page.get_by_label("结束日期", exact=True).fill("2026-01-01")
        page.get_by_role("button", name="项目经历", exact=True).click()
        page.get_by_role("button", name="保存简历", exact=True).click()
        page.get_by_label("结束日期", exact=True).wait_for()
        assert page.get_by_label("结束日期", exact=True).get_attribute("aria-invalid") == "true"
        page.get_by_label("结束日期", exact=True).fill("2027-01-01")
        page.get_by_role("button", name="保存简历", exact=True).click()
        page.wait_for_function("document.querySelector('.resume-save-state')?.textContent.includes('已保存')")
        assert page.locator(".resume-save-state").inner_text().endswith("已保存")
        page.get_by_role("button", name="项目经历", exact=True).click()
        assert page.locator(".resume-preview-pane").is_visible()
        assert "课程报名系统" in page.locator(".resume-preview").inner_text()
        page.screenshot(path=str(output / "resume-workspace-desktop.png"))
        for width in (375, 390, 768, 1280, 1440, 1680):
            page.set_viewport_size({"width": width, "height": 950})
            assert page.evaluate("document.documentElement.scrollWidth <= innerWidth"), width
            if width <= 1280:
                page.get_by_role("button", name="预览", exact=True).click()
                assert page.locator(".resume-preview-pane").is_visible()
                assert not page.locator(".resume-edit-pane").is_visible()
                assert "课程报名系统" in page.locator(".resume-preview").inner_text()
                page.get_by_role("button", name="编辑", exact=True).click()
                assert page.get_by_label("项目名称", exact=True).input_value() == "课程报名系统"
        page.set_viewport_size({"width": 390, "height": 844})
        page.get_by_role("button", name="预览", exact=True).click()
        page.get_by_role("button", name="保存新版本", exact=True).click()
        page.wait_for_function("document.querySelector('.resume-save-state')?.textContent.includes('已保存')")
        page.screenshot(path=str(output / "resume-workspace-mobile-preview.png"))
        page.get_by_role("button", name="编辑", exact=True).click()
        page.screenshot(path=str(output / "resume-workspace-mobile-editor.png"))
        page.get_by_role("button", name="基本信息", exact=True).click()
        page.get_by_label("展示名（必填）", exact=True).fill("")
        page.get_by_label("电子邮箱（选填）", exact=True).fill("invalid-email")
        page.get_by_role("button", name="保存新版本", exact=True).click()
        page.get_by_label("展示名（必填）", exact=True).press_sequentially("继续填写")
        assert page.get_by_label("展示名（必填）", exact=True).input_value() == "继续填写"
        assert page.evaluate("document.activeElement.value") == "继续填写"
        for _ in range(2):
            page.get_by_role("button", name="预览", exact=True).click()
            page.get_by_role("button", name="保存新版本", exact=True).click()
            page.locator(".resume-edit-pane").wait_for(state="visible")
            assert page.get_by_label("电子邮箱（选填）", exact=True).get_attribute("aria-invalid") == "true"
            page.wait_for_function("document.activeElement.type === 'email'")
        assert not errors, errors
        print("PASS current-module editing, live preview, draft retention, new-entry focus and cross-module errors")
        print("PASS six widths, mobile edit/preview switching and save action in preview mode")
        print("PASS no typing focus theft and repeated invalid saves always reveal errors")
        browser.close()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--url", default="http://127.0.0.1:4175/")
    run(parser.parse_args().url)

"""Vue layout / unsaved-draft regression. Synthetic demo data only."""
import argparse
from pathlib import Path
from playwright.sync_api import sync_playwright


def run(url):
    output = Path(__file__).resolve().parents[1] / "test-results"
    output.mkdir(parents=True, exist_ok=True)
    with sync_playwright() as runner:
        browser = runner.chromium.launch(channel="msedge", headless=True)
        page = browser.new_page(viewport={"width": 1680, "height": 1000})
        errors = []
        page.on("pageerror", lambda error: errors.append(str(error)))
        page.goto(url + "#resume")
        page.get_by_role("heading", name="我的简历", exact=True).wait_for()
        assert page.locator("#main h1").count() == 1
        page.get_by_role("heading", name="简历预览", exact=True).wait_for()
        assert page.locator(".resume-preview-empty").inner_text().strip() == "暂无简历内容。"
        assert page.locator(".resume-preview").count() == 0

        # All route headings use the same content origin.
        origins = []
        heading_tops = []
        for route in ("home", "resume", "import", "task", "profile", "directions", "privacy", "models"):
            page.evaluate("(route) => location.hash = route", route)
            page.wait_for_function("(route) => location.hash === '#' + route", arg=route)
            page.locator("#main h1").wait_for()
            origins.append(page.locator("#main h1").bounding_box()["x"])
            heading_tops.append(page.locator("#main h1").bounding_box()["y"])
        assert max(origins) - min(origins) < 1, origins
        assert max(heading_tops) - min(heading_tops) < 1, heading_tops
        page.evaluate("location.hash = 'resume'")
        page.get_by_label("展示名（必填）", exact=True).fill("合成布局样例")
        assert page.evaluate("""() => {
          const event = new Event('beforeunload', {cancelable: true});
          window.dispatchEvent(event);
          return event.defaultPrevented;
        }""")
        page.get_by_role("button", name="保存简历", exact=True).click()
        page.wait_for_function("document.querySelector('.resume-save-state')?.dataset.state === 'saved'")
        assert not page.evaluate("""() => {
          const event = new Event('beforeunload', {cancelable: true});
          window.dispatchEvent(event);
          return event.defaultPrevented;
        }""")

        # Collapse is functional, widens content, retains accessible navigation.
        before = page.locator(".sidebar").bounding_box()["width"]
        toggle = page.locator(".sidebar-toggle")
        assert toggle.get_attribute("aria-expanded") == "true"
        toggle.click()
        assert toggle.get_attribute("aria-expanded") == "false"
        assert page.locator(".sidebar").bounding_box()["width"] < before
        page.get_by_role("navigation", name="主导航", exact=True).get_by_role("link", name="总览", exact=True).click()
        page.get_by_role("heading", name="总览", exact=True).wait_for()
        page.get_by_role("navigation", name="主导航", exact=True).get_by_role("link", name="我的简历", exact=True).click()
        toggle.click()

        # Populate one long section to force an editor scroll independent of paper.
        page.get_by_role("button", name="项目经历", exact=True).click()
        for index in range(4):
            page.get_by_role("button", name="添加项目经历", exact=True).click()
            page.get_by_label("项目名称", exact=True).nth(index).fill(f"合成项目 {index}")
            page.get_by_label("实际工作", exact=True).nth(index).fill("接口、测试与数据库实践。\n" * 30)
        assert page.evaluate("""() => {
          const edit = document.querySelector('.resume-edit-pane');
          const preview = document.querySelector('.resume-preview-pane');
          const doc = document.scrollingElement;
          return getComputedStyle(edit).overflowY === 'auto'
            && getComputedStyle(preview).overflowY === 'auto'
            && edit.scrollHeight > edit.clientHeight
            && preview.scrollHeight > preview.clientHeight
            && doc.scrollHeight <= innerHeight + 1;
        }""")
        page.locator(".resume-edit-pane").evaluate("(el) => el.scrollTop = 100")
        assert page.locator(".resume-preview-pane").evaluate("(el) => el.scrollTop") == 0
        page.screenshot(path=str(output / "vue-resume-desktop.png"))

        # The short desktop-height case remains one viewport with independent panes.
        page.set_viewport_size({"width": 1680, "height": 600})
        assert page.evaluate("document.scrollingElement.scrollHeight <= innerHeight + 1")
        for width in (320, 375, 390, 760, 768, 1024, 1280, 1440, 1680):
            page.set_viewport_size({"width": width, "height": 900})
            assert page.evaluate("document.documentElement.scrollWidth <= innerWidth"), width
            preview_button = page.get_by_role("button", name="预览", exact=True)
            if preview_button.is_visible():
                preview_button.click()
                assert page.locator(".resume-preview-pane").is_visible()
                assert not page.locator(".resume-edit-pane").is_visible()
                page.get_by_role("button", name="编辑", exact=True).click()
                assert page.get_by_label("项目名称", exact=True).first.input_value() == "合成项目 0"
        page.set_viewport_size({"width": 1440, "height": 900})
        for scale in (1.25, 1.5):
            # CSS zoom stresses available layout width; not an OS/browser zoom claim.
            page.evaluate("(scale) => document.documentElement.style.zoom = scale", scale)
            assert page.evaluate("document.documentElement.scrollWidth <= innerWidth"), scale
        page.evaluate("document.documentElement.style.zoom = ''")
        page.set_viewport_size({"width": 390, "height": 844})
        page.screenshot(path=str(output / "vue-resume-mobile.png"))
        assert not errors, errors
        print("PASS aligned headings, compact header, empty preview, collapse, unload guard")
        print("PASS independent desktop scroll, short height, nine widths, CSS zoom 125/150%, mobile preview")
        browser.close()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--url", default="http://127.0.0.1:4176/")
    run(parser.parse_args().url)

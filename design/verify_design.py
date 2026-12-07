"""Validate the minimal, local design prototype using Playwright and Edge."""
import argparse
from pathlib import Path
from playwright.sync_api import sync_playwright


def run(screenshots=False):
    base = Path(__file__).resolve().parent
    with sync_playwright() as runner:
        browser = runner.chromium.launch(channel="msedge", headless=True)
        # Production browsing must not expose scenario controls or test setup.
        plain = browser.new_context()
        ordinary = plain.new_page()
        ordinary.goto((base / "index.html").as_uri())
        assert ordinary.evaluate("typeof window.CareerPilotTest") == "undefined"
        assert ordinary.locator("[data-scenario], .demo-controls, .hero, .sidebar-note, .user-tile").count() == 0
        assert ordinary.locator('[href="#brand"], [data-action="help"]').count() == 0
        plain.close()

        context = browser.new_context(viewport={"width": 1440, "height": 1000})
        context.add_init_script("window.__CAREERPILOT_TEST__ = true")
        page = context.new_page()
        errors, external = [], []
        page.on("pageerror", lambda error: errors.append(str(error)))
        page.on("request", lambda request: external.append(request.url)
                if request.url.startswith(("https:", "http:")) else None)

        def capture(name):
            if screenshots:
                page.evaluate("document.activeElement.blur(); window.scrollTo(0, 0)")
                page.screenshot(path=str(base / "previews" / name),
                                style=".toast { opacity: 0 !important; }")

        def scenario(name):
            page.evaluate("(name) => window.CareerPilotTest.setScenario(name)", name)
            page.wait_for_function("document.getElementById('main').querySelector('h1')")

        def nav(route):
            page.locator(f'.main-nav [data-route="{route}"]').click()

        def privacy():
            page.locator('.utility-link[href="#privacy"]').click()

        page.goto((base / "index.html").as_uri())
        page.get_by_role("heading", name="总览", exact=True).wait_for()
        assert page.locator(".brand img").get_attribute("src") == page.locator(".mobile-brand img").get_attribute("src") == "assets/logo.svg"
        asset_page = context.new_page()
        asset_page.goto((base / "assets/logo.svg").as_uri())
        assert asset_page.locator("text, circle").count() == 0
        geometry = asset_page.locator("path").evaluate_all("(paths) => paths.slice(0, 2).map(path => path.getAttribute('d'))")
        assert asset_page.locator("path").nth(1).get_attribute("fill") == "#A0C94A"
        if screenshots:
            asset_page.locator("svg").screenshot(path=str(base / "previews/logo-reference-v2.png"), scale="css")
        for asset in ("logo-mark.svg", "logo-mono.svg", "app-icon.svg"):
            asset_page.goto((base / "assets" / asset).as_uri())
            assert asset_page.locator("path").evaluate_all("(paths) => paths.slice(0, 2).map(path => path.getAttribute('d'))") == geometry
            assert asset_page.locator("circle, text").count() == 0
        asset_page.close()
        print("PASS reference-based logo geometry, fixed wordmark and identical desktop/mobile source")
        assert page.locator("#main button").count() == 2
        assert page.locator(".main-nav a").count() == 4
        assert page.locator("img").evaluate_all(
            "(imgs) => imgs.every(img => img.complete && img.naturalWidth > 0)")
        page.keyboard.press("Tab")
        assert page.evaluate("document.activeElement.classList.contains('skip-link')")
        capture("home-desktop-v4.png")
        print("PASS minimum home, no demo/help/brand UI, test setup absent in normal browsing")

        page.locator('[data-action="go-resume"]').click()
        page.locator('[data-action="save-resume"]').click()
        assert page.locator('[name="displayName"]').get_attribute("aria-invalid") == "true"
        assert "请填写展示名" in page.locator(".field-error").inner_text()
        page.locator('[name="displayName"]').fill("合成样例同学")
        page.locator('[name="skills"]').fill("Java、Spring Boot、MySQL")
        page.locator('[name="responsibility"]').fill("参与团队完成报名接口。")
        page.locator('[data-action="save-resume"]').click()
        assert "已保存简历 v1" in page.locator("#resume-feedback").inner_text()
        nav("home")
        assert not page.locator(".current-task").count()
        assert page.locator("#main button").count() == 2
        nav("resume")
        page.locator('[data-action="analyze"]').click()
        page.locator('[data-action="start-task"]').click()
        assert "请确认" in page.locator("#dialog-feedback").inner_text()
        page.locator("#analysis-consent").check()
        page.locator('[data-action="start-task"]').click()
        page.locator("#clarification-form").wait_for()
        page.locator('[data-action="submit-answer"]').click()
        assert "请填写回答" in page.locator("#clarification-feedback").inner_text()
        page.locator('[data-action="answer-unknown"]').click()
        page.locator('[data-action="go-profile"]').click()
        current_hash = page.evaluate("location.hash")
        page.locator(".skip-link").focus()
        page.keyboard.press("Enter")
        assert page.evaluate("location.hash") == current_hash
        assert page.evaluate("document.activeElement.id") == "main"
        page.locator('[data-action="evidence"]').first.click()
        assert "未独立核验" in page.locator("#dialog").inner_text()
        page.keyboard.press("Escape")
        assert page.evaluate("document.activeElement.dataset.action") == "evidence"
        capture("profile-desktop-v4.png")
        page.locator('[data-action="confirm-profile"]').click()
        page.get_by_role("heading", name="方向探索", exact=True).wait_for()
        page.locator('[data-select-direction="backend"]').check()
        page.locator('[data-select-direction="fullstack"]').check()
        page.locator('[data-action="save-selection"]').click()
        assert "已保存：Java 后端、全栈开发" in page.locator("#selection-feedback").inner_text()
        capture("directions-desktop-v4.png")
        print("PASS field errors, local feedback, consent, unknown, evidence and single profile confirmation")

        scenario("zero")
        assert "暂无足够证据支持的候选" in page.locator("#main").inner_text()
        page.locator('[data-action="defer"]').click()
        assert "已保存：暂不选择" in page.locator("#selection-feedback").inner_text()
        scenario("stale")
        assert "旧简历" in page.locator("#main").inner_text()
        assert not page.locator('[data-action="confirm-profile"]').count()
        scenario("failure")
        assert "输出结构校验失败" in page.locator("#main").inner_text()
        page.locator('[data-action="retry"]').click()
        page.locator("#clarification-form").wait_for()
        page.locator('[data-action="cancel-task"]').click()
        assert "任务已取消" in page.locator("#main").inner_text()
        print("PASS zero candidates, defer, stale input, failure retry and cancel")

        scenario("draft")
        page.locator('[name="interest"]').select_option("全栈开发")
        page.locator('[data-action="confirm-profile"]').click()
        assert "偏好有未保存" in page.locator("#profile-feedback").inner_text()
        assert not page.locator("#dialog").evaluate("(dialog) => dialog.open")
        page.locator('[name="interest"]').select_option("未表达")
        page.locator('[data-action="reject-claim"]').nth(2).click()
        assert page.evaluate("document.activeElement.dataset.action") == "reject-claim"
        page.locator('[data-action="edit-claim"]').nth(1).click()
        page.locator('#dialog [name="statement"]').fill('<img src=x onerror="window.injected=true">仅接触过 Python。')
        page.locator('[data-action="save-claim"]').click()
        assert not page.locator(".claim img").count()
        assert not page.evaluate("Boolean(window.injected)")
        page.locator('[data-action="confirm-profile"]').click()
        page.get_by_role("heading", name="方向探索", exact=True).wait_for()
        assert "暂无足够证据支持的候选" in page.locator("#main").inner_text()
        print("PASS dirty preference guard, correction overrides old evidence, safe rendering and focus")

        scenario("draft")
        page.locator('[name="interest"]').select_option("Agent 应用开发")
        page.locator('[data-action="save-preferences"]').click()
        page.locator('[data-action="confirm-profile"]').click()
        nav("directions")
        page.locator(".direction-list").wait_for()
        assert "暂无符合所选兴趣的候选" in page.locator("#main").inner_text()
        assert "与所选兴趣不一致" in page.locator('[data-direction="backend"]').inner_text()
        print("PASS completed results update the open direction page and preference mismatch is distinct")

        scenario("draft")
        page.locator('[data-action="confirm-profile"]').click()
        nav("profile")
        page.locator('[data-action="save-preferences"]').click()
        page.wait_for_timeout(1200)
        assert "待确认" in page.locator("#main").inner_text()
        privacy()
        page.locator('[data-action="delete-dialog"]').click()
        assert "无法撤销" in page.locator("#dialog").inner_text()
        page.get_by_role("button", name="取消", exact=True).click()
        assert "当前简历 v1" in page.locator("#main").inner_text()
        page.locator('[data-action="delete-dialog"]').click()
        page.locator('[data-action="delete-now"]').click()
        page.get_by_text("演示内容已清除", exact=True).wait_for()
        assert "尚未保存资料" in page.locator("#main").inner_text()
        print("PASS revision invalidates pending execution and deletion requires confirmation")

        page.goto((base / "index.html").as_uri() + "#import")
        page.locator('[data-action="simulate-import"]').click()
        page.locator("#import-form").wait_for()
        page.locator('[name="skills"]').fill("Java、MySQL")
        page.locator('[data-action="confirm-import"]').click()
        page.locator("#resume-form").wait_for()
        assert page.locator('[name="school"]').input_value() == ""
        assert page.locator('[name="outcomes"]').input_value() == ""
        assert page.locator('[name="studyStatus"]').input_value() == "尚未填写"
        page.locator('[name="displayName"]').fill("A" * 80)
        nav("home")
        nav("resume")
        assert page.locator('[name="displayName"]').input_value() == "A" * 80
        page.locator('[data-action="analyze"]').click()
        assert "有尚未保存" in page.locator("#resume-feedback").inner_text()
        page.set_viewport_size({"width": 390, "height": 844})
        assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
        page.set_viewport_size({"width": 1440, "height": 1000})
        page.locator('[data-action="save-resume"]').click()
        page.locator('[data-action="versions"]').click()
        assert page.locator(".version-list li").count() == 2
        page.keyboard.press("Escape")
        print("PASS import correction, unsaved draft retention, long text and version snapshots")

        scenario("input")
        page.locator('[data-action="cancel-task"]').click()
        nav("resume")
        page.locator('[data-action="analyze"]').click()
        page.locator("#analysis-consent").check()
        page.locator('[data-action="start-task"]').click()
        privacy()
        page.locator('[data-action="delete-dialog"]').click()
        page.locator('[data-action="delete-now"]').click()
        page.get_by_text("演示内容已清除", exact=True).wait_for()
        page.wait_for_timeout(1000)
        assert "尚未保存资料" in page.locator("#main").inner_text()
        scenario("deleteFailure")
        page.locator('[data-action="retry-delete"]').click()
        assert "演示内容已清除" in page.locator("#main").inner_text()
        scenario("importFailure")
        assert "未提取到可用文本" in page.locator("#main").inner_text()
        print("PASS pending callback invalidation and required deletion/import failure feedback")

        for width in (375, 390, 768, 1440):
            page.set_viewport_size({"width": width, "height": 900})
            for route in ("home", "resume", "import", "task", "profile", "directions", "privacy"):
                page.goto((base / "index.html").as_uri() + "#" + route)
                page.locator("#main h1").wait_for()
                assert page.evaluate("document.documentElement.scrollWidth <= innerWidth"), (width, route)
            for mode in ("draft", "success"):
                scenario(mode)
                assert page.evaluate("document.documentElement.scrollWidth <= innerWidth"), (width, mode)
        page.set_viewport_size({"width": 390, "height": 844})
        scenario("empty")
        capture("home-mobile-v4.png")
        scenario("draft")
        capture("profile-mobile-v4.png")
        scenario("success")
        page.locator('[data-select-direction="backend"]').check()
        capture("directions-mobile-v4.png")
        assert page.locator(".mobile-nav a").evaluate_all(
            "(items) => items.every(item => item.getBoundingClientRect().height >= 44)")
        page.emulate_media(reduced_motion="reduce")
        assert page.evaluate("matchMedia('(prefers-reduced-motion: reduce)').matches")
        assert not errors, errors
        assert not external, external
        print("PASS seven routes and populated states at four widths, 44px targets, no JS errors or external requests")
        browser.close()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--screenshots", action="store_true")
    run(parser.parse_args().screenshots)

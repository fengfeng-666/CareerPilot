"""Check the running Vue application; requires Python Playwright and Edge."""
import argparse
from pathlib import Path
from playwright.sync_api import sync_playwright


def run(url):
    result_dir = Path(__file__).resolve().parents[1] / "test-results"
    with sync_playwright() as runner:
        browser = runner.chromium.launch(channel="msedge", headless=True)
        context = browser.new_context(viewport={"width": 1440, "height": 1000})
        page = context.new_page()
        errors = []
        page.on("pageerror", lambda error: errors.append(str(error)))
        page.goto(url)
        page.get_by_role("heading", name="总览", exact=True).wait_for()
        assert page.locator("#main button").count() == 2
        assert page.locator('.brand-logo').get_attribute("src") == page.locator('.mobile-brand img').get_attribute("src")
        page.screenshot(path=str(result_dir / "home-desktop.png"))
        page.get_by_role("button", name="制作简历", exact=True).click()
        page.get_by_label("展示名（必填）", exact=True).fill("合成前端测试同学")
        page.get_by_role("button", name="专业技能", exact=True).click()
        page.get_by_role("button", name="添加技能", exact=True).click()
        page.get_by_label("技能名称", exact=True).fill("Java")
        page.get_by_label("自述熟练程度", exact=True).fill("课程学习过")
        page.get_by_role("button", name="教育经历", exact=True).click()
        page.get_by_role("button", name="添加教育经历", exact=True).click()
        page.get_by_label("学校", exact=True).fill("合成大学")
        page.get_by_label("学历 / 学位", exact=True).fill("本科")
        page.get_by_role("button", name="保存简历", exact=True).click()
        page.wait_for_function("document.querySelector('.resume-save-state')?.textContent.includes('已保存')")
        page.get_by_role("button", name="开始画像分析", exact=True).click()
        page.get_by_label("我已了解处理方式。", exact=True).check()
        page.get_by_role("button", name="开始分析", exact=True).click()
        page.get_by_role("button", name="保留未知", exact=True).wait_for()
        page.get_by_role("button", name="保留未知", exact=True).click()
        page.get_by_role("button", name="查看画像草稿", exact=True).wait_for()
        page.get_by_role("button", name="查看画像草稿", exact=True).click()
        page.get_by_role("button", name="证据", exact=True).first.click()
        assert "未独立核验" in page.locator("dialog").inner_text()
        page.keyboard.press("Escape")
        assert not page.locator("dialog").count()
        for button in page.get_by_role("button", name="认可", exact=True).all():
            button.click()
        page.get_by_role("button", name="保存画像修订", exact=True).click()
        page.get_by_text("画像修订已保存。", exact=True).wait_for()
        page.screenshot(path=str(result_dir / "profile-desktop.png"))
        page.get_by_role("button", name="确认画像", exact=True).click()
        page.get_by_role("button", name="查看方向建议", exact=True).wait_for()
        page.get_by_role("button", name="查看方向建议", exact=True).click()
        page.get_by_label("感兴趣", exact=True).nth(0).check()
        page.get_by_label("感兴趣", exact=True).nth(1).check()
        page.get_by_role("button", name="保存选择", exact=True).click()
        page.get_by_text("已保存：Java 后端、全栈开发", exact=True).wait_for()
        print("PASS structured save, consent, clarification, evidence, individual confirmation and multi-selection")

        page.locator('.main-nav a[href="#resume"]').click()
        page.get_by_label("展示名（必填）", exact=True).fill("修改中的草稿")
        page.locator('.main-nav a[href="#home"]').click()
        page.get_by_role("heading", name="总览", exact=True).wait_for()
        page.locator('.main-nav a[href="#resume"]').click()
        page.get_by_role("heading", name="我的简历", exact=True).wait_for()
        assert page.get_by_label("展示名（必填）", exact=True).input_value() == "修改中的草稿"
        page.get_by_role("button", name="开始画像分析", exact=True).click()
        page.get_by_text("有未保存的修改，请先保存。", exact=True).wait_for()
        page.get_by_role("button", name="保存新版本", exact=True).click()
        page.wait_for_function("document.querySelector('.resume-save-state')?.textContent.includes('已保存')")
        page.get_by_role("button", name="版本记录", exact=True).click()
        assert page.locator(".version-list li").count() == 2
        page.keyboard.press("Escape")
        page.locator('.main-nav a[href="#directions"]').click()
        page.get_by_role("heading", name="方向探索", exact=True).wait_for()
        page.get_by_text("结果已过期，不能保存当前选择。", exact=True).wait_for()
        assert "结果已过期" in page.locator("#main").inner_text()
        print("PASS draft survives navigation, unsaved analysis guard, version history and stale results")

        page.locator('.privacy-link').click()
        page.get_by_role("heading", name="资料与隐私", exact=True).wait_for()
        page.get_by_role("button", name="删除资料", exact=True).click()
        assert "无法撤销" in page.locator("dialog").inner_text()
        page.get_by_role("button", name="确认删除", exact=True).click()
        page.get_by_text("清理已完成。", exact=True).wait_for()
        assert "未保存" in page.locator(".data-list").inner_text()
        page.locator('.main-nav a[href="#home"]').click()
        page.get_by_role("button", name="导入简历", exact=True).click()
        page.get_by_role("button", name="导入 PDF 样例", exact=True).click()
        page.get_by_role("heading", name="核对字段", exact=True).wait_for()
        assert page.get_by_label("学历 / 学位", exact=True).input_value() == "本科"
        page.get_by_role("button", name="确认并保存", exact=True).click()
        page.get_by_role("heading", name="我的简历", exact=True).wait_for()
        page.get_by_role("button", name="教育经历", exact=True).click()
        page.get_by_label("学校", exact=True).wait_for()
        print("PASS destructive confirmation, data reset, asynchronous import and full field review")

        for width in (375, 390, 768, 1440):
            page.set_viewport_size({"width": width, "height": 900})
            for route in ("home", "resume", "import", "task", "profile", "directions", "privacy"):
                page.goto(url + "#" + route)
                page.locator("#main h1").wait_for()
                assert page.evaluate("document.documentElement.scrollWidth <= innerWidth"), (width, route)
        page.set_viewport_size({"width": 390, "height": 844})
        page.goto(url + "#resume")
        page.get_by_label("展示名（必填）", exact=True).fill("A" * 80)
        page.get_by_role("button", name="预览", exact=True).click()
        assert page.locator(".resume-preview-pane").is_visible()
        assert "A" * 80 in page.locator(".resume-preview").inner_text()
        page.get_by_role("button", name="编辑", exact=True).click()
        assert page.get_by_label("展示名（必填）", exact=True).input_value() == "A" * 80
        assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
        page.screenshot(path=str(result_dir / "resume-mobile.png"))
        assert page.locator(".mobile-nav a").evaluate_all("(items) => items.every(item => item.getBoundingClientRect().height >= 44)")
        assert not errors, errors
        print("PASS seven routes at four sizes, long-text wrapping, mobile targets and no script errors")
        browser.close()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--url", default="http://127.0.0.1:5173/")
    run(parser.parse_args().url)

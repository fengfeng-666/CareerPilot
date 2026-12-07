"""Frontend/API integration checks against locally running services."""
import argparse
import uuid
from pathlib import Path
from playwright.sync_api import sync_playwright


def run(url):
    with sync_playwright() as runner:
        browser = runner.chromium.launch(channel="msedge", headless=True)
        context = browser.new_context(viewport={"width": 1440, "height": 1000})
        page = context.new_page()
        errors = []
        page.on("pageerror", lambda error: errors.append(str(error)))
        page.goto(url)
        page.get_by_role("button", name="创建账号", exact=True).click()
        username = "browser_" + uuid.uuid4().hex[:8]
        page.get_by_label("用户名", exact=True).fill(username)
        page.get_by_label("密码", exact=True).fill("browser-test-password-123")
        page.get_by_role("button", name="创建并登录", exact=True).click()
        page.get_by_role("heading", name="总览", exact=True).wait_for()
        page.get_by_role("button", name="制作简历", exact=True).click()
        page.get_by_label("展示名（必填）", exact=True).fill("后端联调合成资料")
        page.get_by_role("button", name="保存简历", exact=True).click()
        page.wait_for_function("document.querySelector('.resume-save-state')?.textContent.includes('已保存')")
        page.reload()
        page.get_by_label("展示名（必填）", exact=True).wait_for()
        assert page.get_by_label("展示名（必填）", exact=True).input_value() == "后端联调合成资料"
        page.get_by_label("展示名（必填）", exact=True).fill("后端联调第二版")
        page.get_by_role("button", name="保存新版本", exact=True).click()
        page.wait_for_function("document.querySelector('.resume-save-state')?.textContent.includes('已保存')")
        page.get_by_role("button", name="版本记录", exact=True).click()
        assert page.locator(".version-list li").count() == 2
        page.keyboard.press("Escape")
        page.get_by_role("button", name="开始画像分析", exact=True).click()
        assert "画像执行器尚未接入" in page.locator("#main").inner_text()
        print("PASS registration, session, persisted resume, reload, versions and explicit workflow boundary")

        page.locator('.sidebar-utilities a[href="#models"]').click()
        page.get_by_role("button", name="新增模型配置", exact=True).click()
        page.get_by_label("配置名称", exact=True).fill("联调模型配置")
        page.get_by_label("服务地址", exact=True).fill("https://api.openai.com/v1")
        page.get_by_label("模型名称", exact=True).fill("example-model")
        page.get_by_role("button", name="保存配置", exact=True).click()
        page.get_by_text("配置已保存；不会自动调用模型。", exact=True).wait_for()
        assert "密钥：未配置" in page.locator("#main").inner_text()
        page.get_by_role("button", name="编辑", exact=True).click()
        page.get_by_label("超时（秒）", exact=True).fill("45")
        page.get_by_role("button", name="保存配置", exact=True).click()
        page.get_by_text("配置已保存；不会自动调用模型。", exact=True).wait_for()
        page.reload()
        page.get_by_role("heading", name="模型配置", exact=True).wait_for()
        page.get_by_role("button", name="编辑", exact=True).click()
        assert page.get_by_label("超时（秒）", exact=True).input_value() == "45"
        assert page.get_by_label("API 密钥", exact=True).input_value() == ""
        page.get_by_role("button", name="取消", exact=True).click()
        print("PASS persistent model configuration, versioned update and no secret echo")

        page.set_viewport_size({"width": 390, "height": 844})
        assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")
        page.locator('.mobile-privacy a[href="#privacy"]').click()
        page.get_by_role("button", name="删除资料", exact=True).click()
        page.get_by_role("button", name="确认删除", exact=True).click()
        page.get_by_text("清理已完成。", exact=True).wait_for()
        page.set_viewport_size({"width": 1440, "height": 1000})
        page.get_by_role("button", name="退出登录", exact=True).click()
        page.get_by_role("heading", name="登录", exact=True).wait_for()
        assert not page.get_by_text("后端联调第二版", exact=True).count()
        assert not errors, errors
        print("PASS mobile layout, deletion confirmation, logout and cleared private view")
        browser.close()


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--url", default="http://127.0.0.1:5173/")
    run(parser.parse_args().url)

"""Interaction regression checks. API responses are mocked; no real account or model calls."""
import argparse
import json
from pathlib import Path
from urllib.parse import urlparse
from playwright.sync_api import sync_playwright


OUTPUT = Path(__file__).resolve().parents[1] / "test-results"


def no_overflow(page):
    assert page.evaluate("document.documentElement.scrollWidth <= innerWidth")


def demo_checks(browser, url):
    context = browser.new_context(viewport={"width": 1440, "height": 1000}, reduced_motion="no-preference")
    page = context.new_page()
    errors = []
    page.on("pageerror", lambda error: errors.append(str(error)))
    page.goto(url + "#import")
    page.get_by_role("button", name="导入 PDF 样例", exact=True).click()
    page.get_by_role("heading", name="核对字段", exact=True).wait_for()
    # Custom validation locates the first field and clears errors while correcting it.
    page.get_by_label("展示名（必填）", exact=True).fill("")
    page.get_by_role("button", name="确认并保存", exact=True).click()
    page.wait_for_function("document.activeElement.getAttribute('aria-invalid') === 'true'")
    page.get_by_label("展示名（必填）", exact=True).fill("合成交互回归样例")
    assert page.get_by_label("展示名（必填）", exact=True).get_attribute("aria-invalid") is None
    page.get_by_role("button", name="确认并保存", exact=True).click()
    page.get_by_role("button", name="开始画像分析", exact=True).click()
    page.locator("dialog").wait_for(state="visible")
    assert page.locator("dialog").evaluate("(el) => getComputedStyle(el).animationName") == "dialog-enter"
    assert page.locator("dialog").evaluate("(el) => getComputedStyle(el, '::backdrop').animationName") == "content-enter"
    # Native focus containment, real backdrop dismissal and focus restoration.
    for _ in range(10):
        page.keyboard.press("Tab")
        assert page.evaluate("document.querySelector('dialog').contains(document.activeElement)")
    page.mouse.click(4, 4)
    assert page.locator("dialog").count() == 0
    assert page.get_by_role("button", name="开始画像分析", exact=True).evaluate("(el) => el === document.activeElement")
    page.get_by_role("button", name="开始画像分析", exact=True).click()
    page.get_by_label("我已了解处理方式。", exact=True).check()
    page.get_by_role("button", name="开始分析", exact=True).click()
    page.get_by_role("button", name="保留未知", exact=True).wait_for()
    page.get_by_role("button", name="保留未知", exact=True).click()
    page.get_by_role("button", name="查看画像草稿", exact=True).click()
    for button in page.get_by_role("button", name="认可", exact=True).all():
        button.click()
    page.get_by_role("button", name="保存画像修订", exact=True).click()
    page.get_by_text("画像修订已保存。", exact=True).wait_for()
    page.get_by_role("button", name="确认画像", exact=True).click()
    page.get_by_role("button", name="查看方向建议", exact=True).wait_for()
    page.get_by_role("button", name="查看方向建议", exact=True).click()
    page.get_by_label("感兴趣", exact=True).first.check()
    assert page.locator('.direction-row[data-selected="true"]').count() == 1
    page.get_by_role("button", name="保存选择", exact=True).click()
    page.get_by_text("选择已保存。", exact=True).wait_for()
    page.screenshot(path=str(OUTPUT / "ui-directions-desktop.png"))
    # Keep populated data across routes instead of reloading the demo.
    for width in (320, 375, 390, 760, 768, 1100, 1280, 1440, 1680):
        page.set_viewport_size({"width": width, "height": 900})
        for route in ("home", "resume", "import", "task", "profile", "directions", "privacy", "models"):
            page.evaluate("(route) => location.hash = route", route)
            page.wait_for_function("(route) => location.hash === '#' + route", arg=route)
            page.get_by_role("heading", name={"home": "总览", "resume": "我的简历", "import": "导入简历", "task": "分析进度", "profile": "能力画像", "directions": "方向探索", "privacy": "资料与隐私", "models": "模型配置"}[route], exact=True).wait_for()
            assert page.locator(".page-view").evaluate("(el) => getComputedStyle(el).animationName") == "content-enter"
            no_overflow(page)
    page.set_viewport_size({"width": 390, "height": 844})
    page.evaluate("location.hash = 'directions'")
    page.get_by_role("heading", name="方向探索", exact=True).wait_for()
    page.screenshot(path=str(OUTPUT / "ui-directions-mobile.png"))
    page.get_by_role("button", name="保存选择", exact=True).scroll_into_view_if_needed()
    assert page.get_by_role("button", name="保存选择", exact=True).evaluate(
        "(button) => button.getBoundingClientRect().bottom <= document.querySelector('.mobile-nav').getBoundingClientRect().top")
    page.get_by_role("button", name="依据与未知项", exact=True).first.click()
    page.emulate_media(reduced_motion="reduce")
    assert page.locator("dialog").evaluate("(el) => getComputedStyle(el).animationName") == "none"
    assert page.locator("dialog").evaluate("(el) => getComputedStyle(el, '::backdrop').animationName") == "none"
    assert page.locator(".page-view").evaluate("(el) => getComputedStyle(el).animationName") == "none"
    page.keyboard.press("Escape")
    assert page.locator("dialog").count() == 0
    assert not errors, errors
    context.close()
    print("PASS import validation, modal focus/backdrop/Escape, selection state, populated routes at nine widths and reduced motion")


def api_checks(browser, url):
    context = browser.new_context(viewport={"width": 390, "height": 844})
    page = context.new_page()
    state = {"signed_in": False, "login_calls": 0, "save_calls": 0, "read_fails": 0, "ambiguous_save": True,
             "items": [], "resume_saved": False, "fail_after_patch": True, "expected_versions": [],
             "accept_dialogs": True, "workspace_fails": 0}
    page.on("dialog", lambda dialog: dialog.accept() if state["accept_dialogs"] else dialog.dismiss())
    errors = []
    page.on("pageerror", lambda error: errors.append(str(error)))
    user = {"id": "mock-user", "username": "synthetic-user"}

    def handle(route):
        path = urlparse(route.request.url).path.removeprefix("/api/v1")
        method = route.request.method
        status = 200
        data = {}
        if path == "/auth/csrf":
            data = {"token": "mock-csrf"}
        elif path == "/me":
            status = 200 if state["signed_in"] else 401
            data = user
        elif path == "/auth/login":
            state["signed_in"] = True
            state["login_calls"] += 1
            data = user
        elif path == "/workspace":
            if state["workspace_fails"]:
                state["workspace_fails"] -= 1
                status = 500
            data = {"resume": None, "versions": [], "tasks": [], "import": None, "profile": None, "clarification": None,
                    "catalog": None, "recommendation": None, "selection": None, "deletion": None}
            if state["resume_saved"]:
                content = {"basic": {"displayName": "合成接口样例", "contact": {"email": None, "phone": None}},
                           "education": [], "skills": [], "projects": [], "experiences": [], "links": []}
                data["resume"] = {"id": "mock-resume", "currentVersionId": "mock-version", "rowVersion": 1}
                data["versions"] = [{"id": "mock-version", "resumeId": "mock-resume", "versionNo": 1, "content": content,
                                     "sources": [], "createdAt": "2026-12-07T00:00:00Z"}]
        elif path == "/resumes/mock-resume/versions" and method == "POST":
            data = {"id": "mock-version-next", "versionNo": 2}
        elif path == "/analysis-notice":
            data = {"version": "mock-notice", "purpose": "受控交互测试", "provider": "未调用真实模型", "retention": "不保存"}
        elif path == "/resumes/mock-resume" and method == "DELETE":
            state["resume_saved"] = False
            data = {"id": "mock-deletion", "status": "COMPLETED", "safeMessage": None}
        elif path == "/deletions/mock-deletion":
            data = {"id": "mock-deletion", "status": "COMPLETED", "safeMessage": None}
        elif path == "/model-configs" and method == "GET":
            if state["read_fails"]:
                state["read_fails"] -= 1
                status = 500
            data = {"items": state["items"]}
        elif path == "/model-configs" and method == "POST":
            state["save_calls"] += 1
            payload = route.request.post_data_json
            state["items"] = [{**payload, "id": "mock-config", "rowVersion": 1, "hasApiKey": False, "keyHint": ""}]
            if state["ambiguous_save"]:
                state["ambiguous_save"] = False
                status = 502  # Simulate an accepted write whose response was lost.
        elif path == "/model-configs/mock-config" and method == "PATCH":
            state["save_calls"] += 1
            payload = route.request.post_data_json
            state["expected_versions"].append(payload["expectedRowVersion"])
            if payload["expectedRowVersion"] != state["items"][0]["rowVersion"]:
                route.fulfill(status=409, content_type="application/json", body=json.dumps(
                    {"error": {"code": "VERSION_CONFLICT", "message": "受控版本冲突", "retryable": False}}))
                return
            state["items"][0] = {**state["items"][0], **payload, "rowVersion": state["items"][0]["rowVersion"] + 1}
            state["read_fails"] = 1 if state["fail_after_patch"] else 0
        elif path.startswith("/model-configs/mock-config") and method == "DELETE":
            status = 400
        else:
            raise AssertionError(f"Unexpected mocked API path: {method} {path}")
        body = {"data": data} if status < 400 else {"error": {"code": "MOCK_ERROR", "message": "受控测试失败", "retryable": status >= 500}}
        route.fulfill(status=status, content_type="application/json", body=json.dumps(body))

    page.route("**/api/v1/**", handle)
    page.goto(url)
    page.get_by_role("heading", name="登录", exact=True).wait_for()
    page.get_by_role("button", name="登录", exact=True).click()
    page.wait_for_function("document.activeElement.id === 'login-username'")
    assert state["login_calls"] == 0
    assert page.locator(".field-error").count() == 2
    page.screenshot(path=str(OUTPUT / "ui-login-validation.png"))
    page.get_by_label("用户名", exact=True).fill("synthetic-user")
    page.get_by_label("密码", exact=True).fill("中" * 25)
    page.get_by_role("button", name="登录", exact=True).click()
    page.get_by_text("密码不能超过 72 字节。", exact=True).wait_for()
    assert state["login_calls"] == 0
    page.get_by_label("密码", exact=True).fill("synthetic-password")
    page.locator("form").evaluate("(form) => { form.requestSubmit(); form.requestSubmit(); }")
    page.get_by_role("heading", name="总览", exact=True).wait_for()
    assert state["login_calls"] == 1
    page.evaluate("location.hash = 'models'")
    page.get_by_role("button", name="新增模型配置", exact=True).click()
    page.wait_for_function("document.activeElement === document.querySelector('.model-form input')")
    page.get_by_label("配置名称", exact=True).fill("合成配置")
    page.get_by_label("服务地址", exact=True).fill("https://example.com/v1")
    page.get_by_label("模型名称", exact=True).fill("mock-model")
    page.locator(".model-form").evaluate("(form) => { form.requestSubmit(); form.requestSubmit(); }")
    page.get_by_text("保存结果尚不确定，请先重新读取核对，避免重复创建。", exact=True).wait_for()
    assert state["save_calls"] == 1
    assert page.get_by_role("button", name="保存配置", exact=True).is_disabled()
    assert page.get_by_role("button", name="新增模型配置", exact=True).is_disabled()
    state["read_fails"] = 1
    page.get_by_role("button", name="重新读取配置", exact=True).click()
    page.get_by_text("服务暂时不可用。", exact=True).wait_for()
    assert page.locator(".model-form").is_visible()
    assert page.get_by_role("button", name="保存配置", exact=True).is_disabled()
    page.get_by_role("button", name="重新读取配置", exact=True).click()
    page.locator(".model-form").wait_for(state="detached")
    assert page.locator(".direction-row").count() == 1
    page.get_by_role("button", name="编辑", exact=True).click()
    page.get_by_label("超时（秒）", exact=True).fill("45")
    page.get_by_role("button", name="保存配置", exact=True).click()
    page.get_by_text("配置已提交，但列表读取失败，请重新读取核对，不要重复保存。", exact=True).wait_for()
    assert page.locator(".feedback.error[role=alert]").is_visible()
    assert page.get_by_role("button", name="保存配置", exact=True).is_disabled()
    assert not page.get_by_text("配置已保存；不会自动调用模型。", exact=True).count()
    page.get_by_role("button", name="重新读取配置", exact=True).click()
    page.locator(".model-form").wait_for(state="detached")
    assert state["save_calls"] == 2
    # A concurrent revision must not silently reuse the old editing baseline.
    page.get_by_role("button", name="编辑", exact=True).click()
    page.get_by_label("超时（秒）", exact=True).fill("60")
    state["items"][0]["rowVersion"] = 3
    state["items"][0]["timeoutSeconds"] = 50
    page.get_by_role("button", name="保存配置", exact=True).click()
    page.get_by_text("受控版本冲突", exact=True).wait_for()
    page.get_by_role("button", name="重新读取配置", exact=True).click()
    page.get_by_text("配置版本已变化或已删除，当前草稿保留。请重新编辑当前配置并核对后保存。", exact=True).wait_for()
    assert page.get_by_label("超时（秒）", exact=True).input_value() == "60"
    assert page.get_by_role("button", name="保存配置", exact=True).is_disabled()
    page.get_by_role("button", name="编辑", exact=True).click()
    assert page.get_by_label("超时（秒）", exact=True).input_value() == "50"
    page.get_by_label("超时（秒）", exact=True).fill("60")
    state["fail_after_patch"] = False
    page.get_by_role("button", name="保存配置", exact=True).click()
    page.get_by_text("配置已保存；不会自动调用模型。", exact=True).wait_for()
    assert state["expected_versions"] == [1, 2, 3]
    page.screenshot(path=str(OUTPUT / "ui-models-mobile.png"))
    for width in (320, 390, 768, 1440):
        page.set_viewport_size({"width": width, "height": 900})
        no_overflow(page)
    page.get_by_role("button", name="删除", exact=True).click()
    page.locator(".feedback.error[role=alert]").wait_for()
    assert page.locator(".direction-row").count() == 1
    # Delay selected HTTP calls without sleep or touching a real service.
    state["resume_saved"] = True
    page.add_init_script("""
      const originalFetch = window.fetch.bind(window);
      window.fetch = (input, options) => {
        if (String(input).endsWith('/analysis-notice') || (String(input).endsWith('/resumes/mock-resume') && options?.method === 'DELETE')) {
          return new Promise((resolve, reject) => {
            window.__releaseRequest = () => originalFetch(input, options).then(resolve, reject);
          });
        }
        return originalFetch(input, options);
      };
    """)
    page.goto(url + "#resume")
    page.reload()  # Hash-only navigation does not re-run init scripts or reload workspace.
    page.get_by_role("button", name="开始画像分析", exact=True).click()
    page.get_by_text("正在读取分析告知…", exact=True).wait_for()
    assert page.get_by_role("button", name="开始画像分析", exact=True).is_disabled()
    page.evaluate("location.hash = 'home'")
    page.get_by_role("heading", name="总览", exact=True).wait_for()
    page.evaluate("window.__releaseRequest()")
    page.get_by_text("正在读取分析告知…", exact=True).wait_for(state="detached")
    assert page.locator("dialog").count() == 0
    page.evaluate("location.hash = 'resume'")
    page.get_by_role("button", name="开始画像分析", exact=True).click()
    page.get_by_text("正在读取分析告知…", exact=True).wait_for()
    page.evaluate("window.__releaseRequest()")
    page.locator("dialog").wait_for(state="visible")
    page.keyboard.press("Escape")
    assert page.get_by_role("button", name="开始画像分析", exact=True).evaluate("(el) => el === document.activeElement")
    page.evaluate("location.hash = 'privacy'")
    page.get_by_role("button", name="删除资料", exact=True).click()
    page.get_by_role("button", name="确认删除", exact=True).click()
    page.get_by_role("button", name="删除中…", exact=True).wait_for()
    assert page.get_by_role("button", name="关闭", exact=True).is_disabled()
    page.keyboard.press("Escape")
    page.mouse.click(4, 4)
    assert page.locator("dialog").is_visible()
    page.evaluate("window.__releaseRequest()")
    page.get_by_text("清理已完成。", exact=True).wait_for()
    assert page.locator("dialog").count() == 0
    # Model drafts are protected for both hash navigation and explicit cancellation.
    page.evaluate("location.hash = 'models'")
    page.get_by_role("button", name="编辑", exact=True).click()
    page.get_by_label("超时（秒）", exact=True).fill("75")
    state["accept_dialogs"] = False
    page.evaluate("location.hash = 'home'")
    page.wait_for_function("location.hash === '#models'")
    assert page.get_by_label("超时（秒）", exact=True).input_value() == "75"
    page.get_by_role("button", name="取消", exact=True).click()
    assert page.locator(".model-form").is_visible()
    assert page.evaluate("""() => {
      const event = new Event('beforeunload', {cancelable: true});
      window.dispatchEvent(event);
      return event.defaultPrevented;
    }""")
    state["accept_dialogs"] = True
    page.get_by_role("button", name="取消", exact=True).click()
    page.locator(".model-form").wait_for(state="detached")
    # A background workspace read failure must not unmount a model draft.
    state["resume_saved"] = True
    page.add_init_script("""
      const previousFetch = window.fetch.bind(window);
      window.fetch = (input, options) => {
        if (window.__holdWorkspace && String(input).endsWith('/workspace')) {
          return new Promise((resolve, reject) => {
            window.__releaseWorkspace = () => previousFetch(input, options).then(resolve, reject);
          });
        }
        return previousFetch(input, options);
      };
    """)
    page.goto(url + "#resume")
    page.reload()
    page.get_by_role("button", name="保存新版本", exact=True).wait_for()
    page.evaluate("window.__holdWorkspace = true")
    page.get_by_label("展示名（必填）", exact=True).fill("合成后台回读测试")
    page.get_by_role("button", name="保存新版本", exact=True).click()
    page.wait_for_function("typeof window.__releaseWorkspace === 'function'")
    page.evaluate("location.hash = 'models'")
    page.get_by_role("button", name="编辑", exact=True).click()
    page.get_by_label("超时（秒）", exact=True).fill("77")
    state["workspace_fails"] = 1
    page.evaluate("window.__releaseWorkspace()")
    page.get_by_text("操作已提交，但暂时无法读取结果。请重新读取，不要重复提交。", exact=True).wait_for()
    assert page.locator(".model-form").is_visible()
    assert page.get_by_label("超时（秒）", exact=True).input_value() == "77"
    assert not errors, errors
    context.close()
    print("PASS mocked API: login validation, duplicate locks, ambiguous write recovery, conflict baseline checks, delayed notices, busy modal, model draft guards and background read failure")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("--demo-url", default="http://127.0.0.1:4176/")
    parser.add_argument("--api-url", default="http://127.0.0.1:4177/")
    parser.add_argument("--only", choices=("demo", "api", "all"), default="all")
    args = parser.parse_args()
    with sync_playwright() as runner:
        browser = runner.chromium.launch(channel="msedge", headless=True)
        if args.only in ("demo", "all"):
            demo_checks(browser, args.demo_url)
        if args.only in ("api", "all"):
            api_checks(browser, args.api_url)
        browser.close()

/* Independent design prototype. No backend, model call, real upload or storage. */
(() => {
  "use strict";
  const $ = (selector) => document.querySelector(selector);
  const escape = (value) => String(value ?? "").replace(/[&<>"']/g, (character) =>
    ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[character]));
  const icons = {
    close: '<path d="m6 6 12 12M18 6 6 18"/>',
  };
  const icon = (name) => `<svg class="icon" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">${icons[name] || icons.file}</svg>`;
  const button = (label, action, kind = "", extra = "") =>
    `<button class="btn ${kind}" data-action="${action}" ${extra}>${label}</button>`;
  const tag = (label, kind = "") => `<span class="tag ${kind}">${label}</span>`;
  const field = (label, name, value, multiline = false, placeholder = "") =>
    `<label class="field"><span>${label}</span>${multiline
      ? `<textarea name="${name}" placeholder="${escape(placeholder)}">${escape(value)}</textarea>`
      : `<input name="${name}" value="${escape(value)}" placeholder="${escape(placeholder)}" maxlength="600">`}</label>`;
  const blankContent = () => ({
    displayName: "", school: "", major: "", studyStatus: "尚未填写",
    contact: "", skills: "", projectName: "", goal: "", responsibility: "",
    outcomes: "", experiences: "", links: "",
  });
  const sampleContent = () => ({
    displayName: "合成样例同学", school: "示例大学", major: "计算机科学与技术",
    studyStatus: "在读", contact: "", skills: "Java、Spring Boot、MySQL",
    projectName: "校园活动报名系统", goal: "让同学在线报名校园活动。",
    responsibility: "参与团队开发，使用 Spring Boot 完成报名功能。",
    outcomes: "完成报名和名额查询的功能演示，尚未提供测量数据。",
    experiences: "", links: "",
  });
  const state = {
    content: blankContent(), saved: false, version: 0, versions: [], task: "NONE",
    taskNumber: 0, taskInputVersion: 0, taskEpoch: 0, answer: "", profileVersion: 0,
    claims: [], interest: "未表达", preference: "未表达", selected: new Set(),
    decision: "", stale: false, importStatus: "EMPTY", importOriginal: null, importEpoch: 0,
    deletionEpoch: 0, importDraft: {}, preferenceDraft: { interest: "未表达", preference: "" },
    imported: false, deletion: "NONE", history: [], profileConfirmed: false,
  };
  const titles = {
    home: "总览", resume: "我的简历", import: "导入与核对", profile: "能力画像",
    directions: "方向探索", task: "分析进度", privacy: "资料与隐私",
  };
  let toastTimer;
  let route = "home";
  let restoreFocus = null;
  function toast(message) {
    $("#toast").textContent = message;
    $("#toast").classList.add("visible");
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => $("#toast").classList.remove("visible"), 3800);
  }
  function feedback(message, selector, isError = true) {
    const target = selector ? $(selector) : $("#dialog-feedback") || $("#profile-feedback") || $("#resume-feedback") || $("#import-feedback") || $("#selection-feedback") || $("#clarification-feedback");
    if (!target) { toast(message); return; }
    target.textContent = message;
    target.classList.toggle("error", isError);
  }
  function fieldError(name, message) {
    const input = $(`${$("#dialog").open ? "#dialog" : "#main"} [name="${name}"]`);
    if (!input) { feedback(message); return; }
    let error = input.parentElement.querySelector(".field-error");
    if (!error) { error = document.createElement("span"); error.className = "field-error"; error.id = `error-${name}`; input.after(error); }
    error.textContent = message;
    input.setAttribute("aria-invalid", "true");
    input.setAttribute("aria-describedby", error.id);
    input.focus();
  }
  function navigate(next) {
    if (location.hash === `#${next}`) render();
    else location.hash = next;
  }
  function openDialog(title, content, actions = "") {
    restoreFocus = document.activeElement;
    $("#dialog-content").innerHTML = `<header class="dialog-head"><h2 id="dialog-title">${title}</h2>${actions ? "" : `<button class="icon-button" data-action="close-dialog" aria-label="关闭">${icon("close")}</button>`}</header><div class="dialog-body">${content}</div>${actions ? `<div class="dialog-actions">${actions}</div>` : ""}`;
    $("#dialog").showModal();
  }
  function closeDialog() { $("#dialog").close(); }
  $("#dialog").addEventListener("close", () => {
    if (restoreFocus && restoreFocus.isConnected) restoreFocus.focus();
    else $("#main").focus({ preventScroll: true });
  });
  const heading = (title, subtitle = "", actions = "") =>
    `<div class="page-heading"><div><h1>${title}</h1>${subtitle ? `<p>${subtitle}</p>` : ""}</div>${actions ? `<div class="row">${actions}</div>` : ""}</div>`;
  const notice = (message, kind = "") => `<div class="notice ${kind}"><p>${message}</p></div>`;
  function taskLabel() {
    return ({
      NONE: "还未开始", QUEUED: "已排队", RUNNING: "正在整理证据",
      WAITING_INPUT: "需要你的补充", WAITING_CONFIRMATION: "等待你确认画像",
      SUCCEEDED: "方向建议已生成", FAILED: "本次分析未完成", CANCELLED: "任务已取消",
    })[state.task];
  }
  function nextAction() {
    if (state.stale) return { label: "基于新版本重新分析", action: "analyze" };
    if (state.claims.length && !state.profileConfirmed) return { label: "查看并确认画像", action: "go-profile" };
    if (state.task === "WAITING_INPUT") return { label: "补充一个问题", action: "go-task" };
    if (state.task === "WAITING_CONFIRMATION") return { label: "查看并确认画像", action: "go-profile" };
    if (state.task === "SUCCEEDED") return { label: "继续探索方向", action: "go-directions" };
    if (["QUEUED", "RUNNING"].includes(state.task)) return { label: "查看任务进度", action: "go-task" };
    if (state.task === "FAILED") return { label: "查看失败与重试", action: "go-task" };
    return { label: "开始画像分析", action: "analyze" };
  }
  function home() {
    const next = nextAction();
    return `${heading("总览")}
      ${state.saved && state.task !== "NONE" ? `<section class="current-task"><div><strong>简历 v${state.version}</strong><span>${state.stale ? "旧结果已过期" : taskLabel()}</span></div>${button(next.label, next.action, "primary")}</section>` : ""}
      <div class="row home-actions">${button("导入简历", "go-import", state.saved ? "" : "primary")}${button(state.saved ? "编辑简历" : "制作简历", "go-resume")}</div>`;
  }
  function resume() {
    const c = state.content;
    return `${heading("简历", "", state.versions.length ? button("版本记录", "versions") : "")}
      ${!state.saved ? `<p class="input-note">仅填写合成资料；刷新会清除输入。</p>` : ""}
      ${state.stale ? notice("简历已更新，旧结果已过期。保存后请重新分析。", "warning") : ""}
      <div class="editor-grid"><form id="resume-form" class="stack">
        <section class="form-section"><h2>基本与教育信息</h2>
          ${field("展示名 *", "displayName", c.displayName)}
          <div class="grid-two">${field("学校", "school", c.school)}${field("专业", "major", c.major)}</div>
          <label class="field"><span>在读／毕业情况</span><select name="studyStatus">${["在读", "已毕业", "其他", "尚未填写"].map((value) => `<option ${c.studyStatus === value ? "selected" : ""}>${value}</option>`).join("")}</select></label>
          ${field("联系方式（可选）", "contact", c.contact)}
        </section>
        <section class="form-section">${field("技能与自述掌握情况", "skills", c.skills, true)}</section>
        <section class="form-section"><h2>项目经历</h2>
          ${field("项目名称", "projectName", c.projectName)}
          ${field("项目目标", "goal", c.goal, true)}
          ${field("本人职责与做过的工作", "responsibility", c.responsibility, true, "区分团队成果与你亲自完成的内容。")}
          ${field("实际成果", "outcomes", c.outcomes, true)}
        </section>
        <section class="form-section"><h2>其他经历与作品</h2>
          ${field("实习或其他经历（可选）", "experiences", c.experiences, true)}
          ${field("作品或代码链接（可选）", "links", c.links)}
        </section>
        <p id="resume-feedback" class="inline-feedback" role="status"></p>
        <div class="row">${button(state.saved ? "保存新版本" : "保存简历", "save-resume", "primary")}${state.saved ? button("开始画像分析", "analyze") : ""}</div>
      </form><aside class="sticky-panel"><h2>预览</h2><div id="resume-preview">${preview(c)}</div></aside></div>`;
  }
  function preview(c) {
    const sections = [
      ["教育经历", [c.school, c.major, c.studyStatus !== "尚未填写" ? c.studyStatus : ""].filter(Boolean).join(" · ")],
      ["技能与实践", c.skills], ["项目", [c.projectName, c.goal, c.responsibility, c.outcomes].filter(Boolean).join("\n")],
      ["其他经历", c.experiences], ["作品", c.links],
    ];
    return `<article class="preview-sheet"><h2>${escape(c.displayName || "展示名")}</h2>${c.contact ? `<p>${escape(c.contact)}</p>` : ""}${sections.filter(([, value]) => value).map(([title, value]) => `<h3>${title}</h3><p>${escape(value)}</p>`).join("")}</article>`;
  }
  function importPage() {
    if (state.importStatus === "CONFIRMED") return empty("导入简历", "简历已保存。", "查看简历", "go-resume") + button("重新导入", "reset-import");
    if (state.importStatus === "EMPTY" || state.importStatus === "FAILED") {
      return `${heading("导入简历")}
        ${state.importStatus === "FAILED" ? notice("未提取到可用文本。请重试或手工填写。", "danger") : ""}
        <p class="input-note">当前原型仅导入合成 PDF 样例。</p>
        <div class="row">${button(state.importStatus === "FAILED" ? "重新导入样例" : "导入 PDF 样例", "simulate-import", "primary")}${button("手工填写", "go-resume")}</div>`;
    }
    if (["UPLOADED", "PARSING"].includes(state.importStatus)) {
      return `${heading("导入简历")}<p class="status-line" role="status"><span class="spinner"></span>${state.importStatus === "UPLOADED" ? "样例已接收，等待解析" : "正在提取字段"}</p>`;
    }
    return `${heading("核对简历")}
      <div class="editor-grid"><section><h2>原文</h2><div class="source-box">合成简历.pdf · 第 1 页

专业：计算机科学与技术，在读。
技能：Java、Spring Boot、MySQL。
项目：校园活动报名系统。
本人工作：参与团队开发报名功能。</div></section>
      <form id="import-form"><h2>提取字段</h2>
        ${field("展示名 *", "displayName", state.importDraft.displayName)}
        ${field("专业", "major", state.importDraft.major)}
        ${field("技能", "skills", state.importDraft.skills)}
        ${field("本人做过的工作", "responsibility", state.importDraft.responsibility, true)}
        <p id="import-feedback" class="inline-feedback" role="status"></p>
        <div class="row">${button("确认并保存", "confirm-import", "primary")}${button("重新导入", "reset-import")}</div>
      </form></div>`;
  }
  function taskPage() {
    if (!state.saved) return empty("分析进度", "请先保存简历。", "填写简历", "go-resume");
    let body = "";
    if (state.stale) {
      body = notice("输入已过期，请基于当前简历重新分析。", "warning") + button("重新分析", "analyze", "primary");
    } else if (state.task === "WAITING_INPUT") {
      body = `<form id="clarification-form">${field("哪些工作是你本人完成的？", "answer", state.answer, true)}
        <p class="input-note">用于区分个人职责与团队成果，不改写简历。</p><p id="clarification-feedback" class="inline-feedback" role="status"></p>
        <div class="row">${button("提交并继续", "submit-answer", "primary")}${button("保留未知", "answer-unknown")}</div></form>`;
    } else if (state.task === "WAITING_CONFIRMATION") {
      body = button("查看画像草稿", "go-profile", "primary");
    } else if (state.task === "FAILED") {
      body = notice("输出结构校验失败，未保存结果。", "danger") + button("重试", "retry", "primary");
    } else if (state.task === "SUCCEEDED") {
      body = button("查看方向建议", "go-directions", "primary");
    } else if (state.task === "CANCELLED") {
      body = button("重新分析", "analyze", "primary");
    } else if (state.task === "NONE") {
      body = button("开始分析", "analyze", "primary");
    } else {
      body = `<span class="spinner" aria-label="处理中"></span>`;
    }
    return `${heading("分析进度")}
      <p class="task-meta" role="status">简历 v${state.taskInputVersion || state.version} · ${taskLabel()}</p>
      <section class="task-content">${body}</section>
      ${!["NONE", "FAILED", "SUCCEEDED", "CANCELLED"].includes(state.task) ? button("取消任务", "cancel-task", "text") : ""}`;
  }
  function empty(title, subtitle, label, action) {
    return `${heading(title)}<section class="empty-state"><p>${subtitle}</p>${button(label, action, "primary")}</section>`;
  }
  function profilePage() {
    if (!state.saved) return empty("能力画像", "请先保存简历。", "填写简历", "go-resume");
    if (!state.claims.length && state.task !== "SUCCEEDED") return empty("能力画像", "尚未生成画像。", "查看分析进度", "go-task");
    const confirmed = state.profileConfirmed;
    return `${heading("能力画像", "", tag(`p${state.profileVersion} · ${confirmed ? "已确认" : "待确认"}`, confirmed ? "" : "warning"))}
      ${state.stale ? notice("画像对应旧简历，已过期。请重新分析。", "warning") : ""}
      <div class="panel-grid"><div class="stack">
        ${state.claims.map((claim, index) => `<article class="claim ${claim.rejected ? "rejected" : ""}"><div class="claim-meta">${tag(claim.rejected ? "已拒绝" : claim.corrected ? "用户纠正" : "用户自述", "neutral")}</div><h3>${escape(claim.statement)}</h3><div class="claim-actions">${button("证据", "evidence", "text", `data-index="${index}"`)}<div class="row">${!state.stale ? button("纠正", "edit-claim", "", `data-index="${index}"`) + button(claim.rejected ? "恢复" : "拒绝", "reject-claim", "", `data-index="${index}"`) : ""}</div></div></article>`).join("")}
      </div><aside class="stack"><form id="preference-form"><h2>兴趣与偏好</h2><label class="field"><span>想了解的方向</span><select name="interest">${["未表达", "Java 后端", "全栈开发", "Agent 应用开发"].map((name) => `<option ${state.preferenceDraft.interest === name ? "selected" : ""}>${name}</option>`).join("")}</select></label>${field("地点或求职意愿（可选）", "preference", state.preferenceDraft.preference)}<p id="profile-feedback" class="inline-feedback" role="status"></p>${button("保存偏好", "save-preferences")}</form>
      <div>${state.stale ? button("重新分析", "analyze", "primary") : confirmed ? button("查看方向建议", "go-directions", "primary") : button("确认画像", "confirm-profile", "primary")}</div></aside></div>`;
  }
  const catalog = [
    { id: "backend", name: "Java 后端", description: "设计服务接口、组织业务逻辑，处理数据存储与可靠性。", requirement: "可解释的服务开发、数据库和接口实践", keywords: /java|spring|接口|数据库|sql/i },
    { id: "fullstack", name: "全栈开发", description: "连接前端交互与后端服务，交付完整的小型产品流程。", requirement: "前端交互与后端服务的共同证据", keywords: /前端|react|vue|页面|全栈/i },
    { id: "agent", name: "Agent 应用开发", description: "把模型、工具与业务流程组合起来，验证结果和失败路径。", requirement: "模型应用、工具约束、结果评测与恢复实践", keywords: /agent|模型|llm|工具调用|ai/i },
  ];
  function matchingDirections() {
    return catalog.filter((item) => hasDirectionEvidence(item) && (state.interest === "未表达" || state.interest === item.name));
  }
  function hasDirectionEvidence(item) {
    return state.claims.some((claim) => !claim.rejected && item.keywords.test(claim.statement));
  }
  function directionsPage() {
    if (!state.saved) return empty("方向探索", "请先保存简历。", "填写简历", "go-resume");
    if (!state.profileConfirmed) return empty("方向探索", "请先确认画像。", state.claims.length ? "查看画像" : "查看分析进度", state.claims.length ? "go-profile" : "go-task");
    if (state.task !== "SUCCEEDED") return empty("方向探索", "方向建议尚未生成。", "查看分析进度", "go-task");
    const candidates = state.zeroCandidates ? [] : matchingDirections();
    return `${heading("方向探索", "", tag("目录 c0.1 · 待验证", "warning"))}
      ${state.stale ? notice("结果已过期，不能保存选择。请重新分析。", "warning") : ""}
      <p class="input-note">参考建议，不代表实时招聘需求或录用保证。</p>
      ${!candidates.length ? `<p>${catalog.some(hasDirectionEvidence) && state.interest !== "未表达" ? "暂无符合所选兴趣的候选。" : "暂无足够证据支持的候选。"}</p>${button("修改画像与偏好", "go-profile", "text")}` : ""}
      <div class="direction-list">${catalog.map((item) => {
        const supported = candidates.some((candidate) => candidate.id === item.id);
        const mismatch = hasDirectionEvidence(item) && state.interest !== "未表达" && state.interest !== item.name;
        const selected = state.selected.has(item.id);
        return `<article class="direction-row ${selected ? "selected" : ""}" data-direction="${item.id}">
          <div><div class="row"><h2>${item.name}</h2>${tag(supported ? "候选" : mismatch ? "与所选兴趣不一致" : "证据不足", supported ? "" : "neutral")}</div><p>${item.description}</p>
          <div class="row">${button("依据与未知项", "direction-detail", "text", `data-id="${item.id}"`)}<label class="check-label"><input type="checkbox" data-select-direction="${item.id}" ${selected ? "checked" : ""} ${state.stale ? "disabled" : ""}>感兴趣</label></div></div>
        </article>`;
      }).join("")}</div>
      <p id="selection-feedback" class="inline-feedback" role="status">${state.decision ? `已保存：${escape(state.decision)}` : ""}</p>
      ${!state.stale ? `<div class="selection-bar"><strong>已选择 ${state.selected.size} 个方向</strong><div class="row">${button("暂不选择", "defer")}${button("拒绝推荐", "decline")}${button("保存选择", "save-selection", "primary")}</div></div>` : button("重新分析", "analyze", "primary")}`;
  }
  function privacy() {
    const hasData = state.saved || state.profileVersion || state.importStatus !== "EMPTY"
      || Object.entries(state.content).some(([key, value]) => key !== "studyStatus" && value);
    return `${heading("资料与隐私")}
      <p class="input-note">资料只在当前页面内存中，刷新后清除。</p>
      <dl class="data-list"><div><dt>简历</dt><dd>${state.saved ? `当前简历 v${state.version}` : "尚未保存资料"}</dd></div><div><dt>画像</dt><dd>${state.profileVersion ? `p${state.profileVersion}` : "暂无"}</dd></div><div><dt>方向选择</dt><dd>${escape(state.decision || "未保存")}</dd></div></dl>
      ${state.versions.length ? button("版本记录", "versions", "text") : ""}
      ${hasData || state.deletion !== "NONE" ? `<section class="delete-section"><h2>删除资料</h2>
      ${state.deletion === "DONE" ? `<p role="status">演示内容已清除</p>` : state.deletion === "RUNNING" ? `<p class="status-line" role="status"><span class="spinner"></span>正在清理</p>` : state.deletion === "FAILED" ? notice("清理失败。资料已不可读，请重试。", "danger") : ""}
      ${state.deletion === "RUNNING" || state.deletion === "DONE" ? "" : button(state.deletion === "FAILED" ? "重试清理" : "删除演示资料", state.deletion === "FAILED" ? "retry-delete" : "delete-dialog", "danger")}
      </section>` : ""}`;
  }
  function render() {
    const focused = document.activeElement?.closest("[data-action], [data-select-direction], input[name], textarea[name], select[name]");
    const focusKey = focused && {
      action: focused.dataset.action, index: focused.dataset.index, direction: focused.dataset.selectDirection, name: focused.name,
    };
    route = location.hash.slice(1) || "home";
    if (!titles[route]) route = "home";
    document.title = `${titles[route]} · CareerPilot 设计原型`;
    document.querySelectorAll("[data-route]").forEach((item) => {
      const active = item.dataset.route === route || (route === "import" && item.dataset.route === "resume") || (route === "task" && item.dataset.route === "profile");
      item.classList.toggle("active", active);
      if (active) item.setAttribute("aria-current", "page"); else item.removeAttribute("aria-current");
    });
    const pages = { home, resume, import: importPage, task: taskPage, profile: profilePage, directions: directionsPage, privacy };
    $("#main").innerHTML = pages[route]();
    if (focusKey && !$("#dialog").open) {
      const selector = focusKey.action ? `[data-action="${focusKey.action}"]${focusKey.index !== undefined ? `[data-index="${focusKey.index}"]` : ""}`
        : focusKey.direction ? `[data-select-direction="${focusKey.direction}"]` : `[name="${focusKey.name}"]`;
      $(`#main ${selector}`)?.focus({ preventScroll: true });
    }
  }
  function redrawStatus() { if (["home", "task", "import", "privacy"].includes(route)) render(); }
  function invalidateProfile() {
    state.profileConfirmed = false;
    if (["QUEUED", "RUNNING"].includes(state.task)) {
      state.taskEpoch += 1;
      state.task = "CANCELLED";
    }
  }
  function collect(formId) {
    const form = $(formId);
    return form ? Object.fromEntries(new FormData(form).entries()) : {};
  }
  function saveResume(content, imported = false) {
    if (!content.displayName?.trim()) { fieldError("displayName", "请填写展示名。"); return false; }
    if (Object.values(content).some((value) => String(value).length > 4000)) { feedback("每个字段不得超过 4000 字。"); return false; }
    const hadSavedVersion = state.saved;
    state.content = { ...content };
    state.deletionEpoch += 1;
    state.saved = true;
    state.version += 1;
    state.versions.push({ version: state.version, content: { ...content }, origin: imported ? "导入核对" : "用户填写" });
    if (hadSavedVersion && state.task !== "NONE") state.stale = true;
    state.imported = imported;
    state.deletion = "NONE";
    return true;
  }
  function fillSample(save = false) {
    state.content = sampleContent();
    if (save) {
      state.saved = true; state.version = 1;
      state.versions = [{ version: 1, content: sampleContent(), origin: "合成演示" }];
    }
  }
  function makeClaims() {
    const c = state.versions.find((version) => version.version === state.version)?.content || state.content;
    const claims = [];
    if (c.school || c.major) claims.push({
      category: "明确背景", statement: `用户填写的教育背景：${[c.school, c.major, c.studyStatus].filter(Boolean).join(" · ")}。`,
      basis: "仅记录明确填写的背景，不据学校层次判断能力。", evidence: [c.school, c.major, c.studyStatus].filter(Boolean).join(" · "), source: "简历教育字段",
    });
    if (c.skills) claims.push({
      category: "技能与自述", statement: `用户自述接触过：${c.skills}。实际掌握范围待核对。`,
      basis: "技能名称来自用户填写，不直接推断熟练程度。", evidence: c.skills, source: "简历技能字段",
    });
    if (c.responsibility || state.answer) claims.push({
      category: "实践证据", statement: `用户描述的本人工作：${state.answer && state.answer !== "UNKNOWN" ? state.answer : c.responsibility || "尚未明确"}。`,
      basis: state.answer === "UNKNOWN" ? "补充被保留为未知，不将团队成果视为个人能力。" : "当前内容仍为用户自述，未独立核验项目成果。", evidence: state.answer && state.answer !== "UNKNOWN" ? state.answer : c.responsibility, source: state.answer && state.answer !== "UNKNOWN" ? "澄清回答" : "简历项目字段",
    });
    if (!claims.length) claims.push({ category: "尚待补充", statement: "当前材料不足以描述技能和实践范围。", basis: "信息不足不代表没有能力，不强行补成事实。", evidence: c.displayName ? "仅填写了展示名；展示名不作为能力依据。" : "尚无可分析材料。", source: "当前输入检查", unknown: true });
    state.claims = claims.map((claim) => ({ ...claim, rejected: false, corrected: false }));
    state.profileVersion += 1;
    state.profileConfirmed = false;
  }
  function startTask(retry = false) {
    if (!state.saved) { toast("先保存一份简历，再开始分析。"); navigate("resume"); return; }
    state.taskEpoch += 1;
    const epoch = state.taskEpoch;
    const inputVersion = state.version;
    state.taskNumber += 1;
    state.taskInputVersion = inputVersion;
    state.stale = false; state.zeroCandidates = false; state.task = "QUEUED";
    if (!retry) state.answer = "";
    state.selected.clear(); state.decision = ""; state.claims = []; state.profileConfirmed = false;
    navigate("task");
    setTimeout(() => {
      if (epoch !== state.taskEpoch || state.deletion !== "NONE" || inputVersion !== state.version) return;
      state.task = "RUNNING"; redrawStatus();
      setTimeout(() => {
        if (epoch !== state.taskEpoch || state.deletion !== "NONE" || inputVersion !== state.version) return;
        if (retry && state.answer) { makeClaims(); state.task = "WAITING_CONFIRMATION"; }
        else state.task = "WAITING_INPUT";
        redrawStatus();
      }, 900);
    }, 450);
  }
  function confirmDialog() {
    if (state.stale) { toast("输入已过期，请基于当前版本重新分析。"); return; }
    if (state.preferenceDraft.interest !== state.interest || (state.preferenceDraft.preference.trim() || "未表达") !== state.preference) {
      feedback("偏好有未保存的修改，请先保存偏好。", "#profile-feedback"); return;
    }
    state.profileVersion += 1;
    startDirections();
  }
  function startDirections() {
    state.taskEpoch += 1;
    const epoch = state.taskEpoch;
    const profileVersion = state.profileVersion;
    if (["SUCCEEDED", "FAILED", "CANCELLED"].includes(state.task)) state.taskNumber += 1;
    state.profileConfirmed = true;
    state.task = "QUEUED";
    navigate("task"); render();
    setTimeout(() => {
      if (epoch !== state.taskEpoch || state.deletion !== "NONE") return;
      if (profileVersion !== state.profileVersion || !state.profileConfirmed) return;
      state.task = "RUNNING"; redrawStatus();
      setTimeout(() => {
        if (epoch !== state.taskEpoch || state.deletion !== "NONE" || state.stale || profileVersion !== state.profileVersion || !state.profileConfirmed) return;
        state.task = "SUCCEEDED";
        if (route === "task") navigate("directions"); else if (route === "directions") render(); else redrawStatus();
      }, 600);
    }, 350);
  }
  function reset() {
    state.taskEpoch += 1;
    state.importEpoch += 1;
    state.deletionEpoch += 1;
    Object.assign(state, { content: blankContent(), saved: false, version: 0, versions: [], task: "NONE", taskInputVersion: 0, answer: "", profileVersion: 0, claims: [], interest: "未表达", preference: "未表达", preferenceDraft: { interest: "未表达", preference: "" }, importDraft: {}, selected: new Set(), decision: "", stale: false, importStatus: "EMPTY", importOriginal: null, imported: false, deletion: "NONE", history: [], zeroCandidates: false, profileConfirmed: false });
  }
  document.addEventListener("input", (event) => {
    if (event.target.hasAttribute("aria-invalid")) {
      event.target.removeAttribute("aria-invalid");
      event.target.removeAttribute("aria-describedby");
      event.target.parentElement.querySelector(".field-error")?.remove();
    }
    if (event.target.closest("#resume-form")) {
      state.content = { ...state.content, ...collect("#resume-form") };
      $("#resume-preview").innerHTML = preview(state.content);
    }
    if (event.target.closest("#import-form")) state.importDraft = { ...state.importDraft, ...collect("#import-form") };
    if (event.target.closest("#preference-form")) state.preferenceDraft = { ...state.preferenceDraft, ...collect("#preference-form") };
    if (event.target.closest("#clarification-form")) state.answer = collect("#clarification-form").answer || "";
  });
  document.addEventListener("change", (event) => {
    if (event.target.closest("#preference-form")) state.preferenceDraft = { ...state.preferenceDraft, ...collect("#preference-form") };
    const id = event.target.dataset.selectDirection;
    if (id && !state.stale) {
      if (event.target.checked) state.selected.add(id); else state.selected.delete(id);
      const focusedId = id; render();
      $(`[data-select-direction="${focusedId}"]`)?.focus();
    }
  });
  document.addEventListener("submit", (event) => event.preventDefault());
  document.addEventListener("click", (event) => {
    if (event.target.closest(".skip-link")) {
      event.preventDefault();
      $("#main").focus();
      $("#main").scrollIntoView({ block: "start" });
      return;
    }
    const trigger = event.target.closest("[data-action]");
    if (!trigger) return;
    const action = trigger.dataset.action;
    if (action.startsWith("go-")) { navigate(action.slice(3)); return; }
    switch (action) {
      case "close-dialog": closeDialog(); break;
      case "save-resume":
        if (saveResume({ ...state.content, ...collect("#resume-form") })) { render(); feedback(`已保存简历 v${state.version}。`, "#resume-feedback", false); }
        break;
      case "simulate-import": {
        state.deletionEpoch += 1; state.deletion = "NONE"; state.importStatus = "UPLOADED"; render();
        const epoch = ++state.importEpoch;
        setTimeout(() => { if (epoch !== state.importEpoch || state.deletion !== "NONE") return; state.importStatus = "PARSING"; redrawStatus(); }, 400);
        setTimeout(() => {
          if (epoch !== state.importEpoch || state.deletion !== "NONE") return;
          state.importStatus = "READY"; state.importOriginal = sampleContent();
          state.importDraft = { displayName: "合成样例同学", major: "计算机科学与技术", skills: "JavaScript、Spring Boot、MySQL", responsibility: "参与团队开发报名功能。" };
          redrawStatus();
        }, 1100);
        break;
      }
      case "reset-import": state.importEpoch += 1; state.importStatus = "EMPTY"; render(); break;
      case "confirm-import": {
        if (state.importStatus !== "READY") { toast("本次导入已确认或不在可确认状态。"); break; }
        const edited = { ...blankContent(), ...collect("#import-form") };
        if (saveResume(edited, true)) { state.importStatus = "CONFIRMED"; navigate("resume"); toast(`已保存简历 v${state.version}。`); }
        break;
      }
      case "analyze":
        if (!state.saved) { toast("请先保存简历。"); navigate("resume"); break; }
        if (route === "resume" && JSON.stringify({ ...state.content, ...collect("#resume-form") }) !== JSON.stringify(state.versions.at(-1)?.content)) { feedback("有尚未保存的修改，请先保存。", "#resume-feedback"); break; }
        openDialog("分析告知", `<p>用于画像与职业方向探索。当前原型不上传资料、不调用模型。</p><label class="check-label"><input id="analysis-consent" type="checkbox">我已了解本次演示范围。</label><p id="dialog-feedback" class="inline-feedback" role="status"></p>`, button("取消", "close-dialog") + button("开始分析", "start-task", "primary")); break;
      case "start-task":
        if (!$("#analysis-consent")?.checked) { feedback("请确认已了解演示范围。", "#dialog-feedback"); break; }
        closeDialog(); startTask(); break;
      case "submit-answer": {
        const answer = collect("#clarification-form").answer?.trim();
        if (!answer) { feedback("请填写回答，或选择保留未知。", "#clarification-feedback"); break; }
        if (state.stale) { toast("输入已过期，不能继续旧任务。"); break; }
        state.answer = answer; makeClaims(); state.task = "WAITING_CONFIRMATION"; render(); break;
      }
      case "answer-unknown":
        if (state.stale) { toast("输入已过期，不能继续旧任务。"); break; }
        state.answer = "UNKNOWN"; makeClaims(); state.task = "WAITING_CONFIRMATION"; render(); break;
      case "cancel-task": state.taskEpoch += 1; state.task = "CANCELLED"; render(); break;
      case "retry":
        if (state.profileConfirmed) startDirections(); else startTask(true);
        break;
      case "evidence": {
        const claim = state.claims[Number(trigger.dataset.index)];
        openDialog("证据", `<p>${escape(claim.source)} · 用户自述，未独立核验</p><div class="source-box">${escape(claim.evidence)}</div><p>${escape(claim.basis)}</p>${claim.corrected ? `<p>修改前结论：${escape(claim.previousStatement)}</p>` : ""}`); break;
      }
      case "edit-claim": {
        const index = Number(trigger.dataset.index);
        openDialog("纠正结论", `${field("结论", "statement", state.claims[index].statement, true)}<p id="dialog-feedback" class="inline-feedback" role="status"></p>`, button("取消", "close-dialog") + button("保存", "save-claim", "primary", `data-index="${index}"`)); break;
      }
      case "save-claim": {
        const value = $('#dialog textarea[name="statement"]').value.trim();
        if (!value || value.length > 4000) { fieldError("statement", "请填写不超过 4000 字的结论。"); break; }
        const claim = state.claims[Number(trigger.dataset.index)];
        claim.previousStatement = claim.statement; claim.statement = value; claim.corrected = true; claim.rejected = false;
        state.profileVersion += 1; invalidateProfile(); state.selected.clear(); state.decision = ""; closeDialog(); render(); feedback("已保存纠正，请重新确认画像。", "#profile-feedback", false); break;
      }
      case "reject-claim":
        state.claims[Number(trigger.dataset.index)].rejected = !state.claims[Number(trigger.dataset.index)].rejected;
        state.profileVersion += 1; invalidateProfile(); state.selected.clear(); state.decision = ""; render(); break;
      case "save-preferences": {
        if (state.stale) { toast("旧画像不能作为当前版本修订，请重新分析。"); break; }
        const preferences = collect("#preference-form");
        state.interest = preferences.interest || "未表达"; state.preference = preferences.preference?.trim() || "未表达";
        state.preferenceDraft = { interest: state.interest, preference: state.preference === "未表达" ? "" : state.preference };
        state.profileVersion += 1; invalidateProfile(); state.selected.clear(); state.decision = "";
        render(); feedback("偏好已保存，请重新确认画像。", "#profile-feedback", false); break;
      }
      case "confirm-profile": confirmDialog(); break;
      case "direction-detail": {
        const item = catalog.find((candidate) => candidate.id === trigger.dataset.id);
        const claims = state.claims.filter((claim) => !claim.rejected);
        const related = claims.filter((claim) => item.keywords.test(claim.statement));
        openDialog(`${item.name} · 依据与未知项`, `<h3>支持依据</h3><div class="source-box">${related.map((claim) => escape(claim.statement)).join("\n\n") || "暂无相关材料。"}</div><h3>需补充的证据</h3><p>${item.requirement}，当前验证情况未知。</p><p>目录 c0.1 · 来源待验证。</p>`); break;
      }
      case "save-selection":
        if (state.stale || state.task !== "SUCCEEDED") { toast("请使用当前已确认画像的结果。"); break; }
        if (!state.selected.size) { feedback("请选择方向，或选择暂不选择。", "#selection-feedback"); break; }
        state.decision = catalog.filter((item) => state.selected.has(item.id)).map((item) => item.name).join("、");
        state.history.push({ profile: state.profileVersion, decision: state.decision }); render(); break;
      case "defer": case "decline":
        if (state.stale || !state.profileConfirmed) { toast("请使用当前确认画像的结果。"); break; }
        state.selected.clear(); state.decision = action === "defer" ? "暂不选择" : "拒绝本次推荐";
        state.history.push({ profile: state.profileVersion, decision: state.decision }); render(); break;
      case "versions":
        openDialog("版本记录", state.versions.length ? `<ul class="version-list">${state.versions.map((item) => `<li><div><strong>简历 v${item.version} · ${escape(item.origin)}</strong><small>${escape(item.content.displayName)} · ${item.version === state.version ? "当前版本" : "历史只读"}</small></div>${button("查看", "version-detail", "", `data-version="${item.version}"`)}</li>`).join("")}</ul>` : "<p>暂无保存版本。</p>"); break;
      case "version-detail": {
        const version = state.versions.find((item) => item.version === Number(trigger.dataset.version));
        closeDialog(); openDialog(`简历 v${version.version}`, preview(version.content)); break;
      }
      case "delete-dialog":
        openDialog("删除演示资料？", `<p>将清除本页所有简历版本、画像、回答、推荐和选择，无法撤销。</p>`, button("取消", "close-dialog") + button("确认删除", "delete-now", "danger")); break;
      case "delete-now": {
        if ($("#dialog").open) closeDialog();
        reset(); state.deletion = "RUNNING"; navigate("privacy"); render();
        const epoch = state.deletionEpoch;
        setTimeout(() => { if (epoch !== state.deletionEpoch || state.deletion !== "RUNNING") return; state.deletion = "DONE"; redrawStatus(); }, 750);
        break;
      }
      case "retry-delete": state.deletion = "DONE"; render(); break;
      default: break;
    }
  });
  // Test setup exists only when injected by the browser test runner.
  if (window.__CAREERPILOT_TEST__ === true) {
    window.CareerPilotTest = {
      setScenario(scenario) {
        reset();
        if (scenario === "empty") { navigate("home"); render(); return; }
        if (scenario === "importFailure") { state.importStatus = "FAILED"; navigate("import"); render(); return; }
        if (scenario === "deleteFailure") { state.deletion = "FAILED"; navigate("privacy"); render(); return; }
        fillSample(true); state.taskNumber += 1; state.taskInputVersion = 1;
        if (scenario === "input") { state.task = "WAITING_INPUT"; navigate("task"); }
        else if (scenario === "failure") { state.task = "FAILED"; navigate("task"); }
        else {
          state.answer = "本人实现报名接口与数据表；其他页面由队友完成。";
          makeClaims(); state.task = scenario === "draft" ? "WAITING_CONFIRMATION" : "SUCCEEDED";
          state.profileConfirmed = scenario !== "draft";
          if (scenario === "stale") { state.version = 2; state.versions.push({ version: 2, content: sampleContent(), origin: "用户更新" }); state.stale = true; navigate("profile"); }
          else if (scenario === "zero") { state.zeroCandidates = true; state.claims = []; navigate("directions"); }
          else navigate(scenario === "draft" ? "profile" : "directions");
        }
        render();
      },
    };
  }
  window.addEventListener("hashchange", () => { render(); window.scrollTo(0, 0); $("#main").focus({ preventScroll: true }); });
  render();
})();

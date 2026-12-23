<script setup lang="ts">
import { computed } from "vue";
import { statusNames, useCareerPilotContext } from "../composables/useCareerPilot";

const {
  workspace, task, taskVersion, version, profile, currentSelection, busy,
  nextRoute, navigate, beginAnalysis, mode,
} = useCareerPilotContext();

const stats = computed(() => {
  const c = version.value?.content;
  const education = c?.education.length ?? 0;
  const skills = c?.skills.length ?? 0;
  const projects = c?.projects.length ?? 0;
  const experiences = c?.experiences.length ?? 0;
  const confirmedClaims = profile.value?.conclusions.filter(i => i.userConfirmation === "CONFIRMED").length ?? 0;
  const totalClaims = profile.value?.conclusions.length ?? 0;
  const candidates = workspace.value.recommendation?.candidates.length ?? 0;
  const selectedCount = currentSelection.value?.selectedDirectionIds.length ?? 0;
  return { education, skills, projects, experiences, confirmedClaims, totalClaims, candidates, selectedCount };
});

const journeySteps = computed(() => {
  const hasResume = Boolean(version.value);
  const taskDone = task.value?.status === "SUCCEEDED" && !task.value.isStale;
  const hasProfile = Boolean(profile.value && !profile.value.isStale);
  const profileConfirmed = profile.value?.status === "CONFIRMED" && !profile.value.isStale;
  const hasSelection = Boolean(currentSelection.value);
  return [
    {
      num: "01",
      title: "简历建档",
      desc: hasResume ? `已保存 v${version.value!.versionNo}` : "导入 PDF 或在线制作",
      state: hasResume ? "done" : "current",
      route: "resume" as const,
    },
    {
      num: "02",
      title: "AI 证据分析",
      desc: task.value
        ? (task.value.isStale ? "简历已更新，需重新分析" : statusNames[task.value.status])
        : "识别缺项并生成画像草稿",
      state: taskDone || hasProfile ? "done" : hasResume ? "current" : "pending",
      route: "task" as const,
    },
    {
      num: "03",
      title: "画像核对确认",
      desc: profileConfirmed
        ? `已确认 ${stats.value.confirmedClaims}/${stats.value.totalClaims} 条结论`
        : hasProfile ? "待您逐条核对并补充偏好" : "等待画像草稿生成",
      state: profileConfirmed ? "done" : hasProfile ? "current" : "pending",
      route: "profile" as const,
    },
    {
      num: "04",
      title: "方向探索决策",
      desc: hasSelection
        ? (currentSelection.value!.decision === "SELECTED" ? `已选 ${stats.value.selectedCount} 个方向` : "已记录探索决策")
        : stats.value.candidates > 0 ? `${stats.value.candidates} 个候选方向待探索` : "基于确认画像探索方向",
      state: hasSelection ? "done" : profileConfirmed ? "current" : "pending",
      route: "directions" as const,
    },
  ];
});

const previewSkills = computed(() =>
  (version.value?.content.skills ?? []).map(s => s.name.trim()).filter(Boolean).slice(0, 8));
</script>

<template>
  <div class="dashboard-stack">
    <!-- Hero Status & Journey Banner -->
    <section class="hero-card">
      <div class="hero-main">
        <div class="hero-eyebrow">
          <span class="hero-badge">{{ mode === "demo" ? "演示工作台" : "CareerPilot 工作台" }}</span>
          <span v-if="version" class="hero-meta">当前档案：{{ version.content.basic.displayName || "未命名简历" }} · v{{ version.versionNo }}</span>
        </div>
        <h2 class="hero-title">
          {{ !version ? "从一份结构化简历开始，探索清晰可验证的职业方向"
            : task && !task.isStale ? `当前分析进度：${statusNames[task.status]}`
              : "简历档案已就绪，可随时发起或更新能力画像分析" }}
        </h2>
        <p class="hero-subtitle">
          所有能力判断均绑定真实简历片段与澄清证据，保留未知项、拒绝虚假适配分，由您全程掌握确认与选择权。
        </p>
        <div class="hero-actions">
          <button
            v-if="task"
            type="button"
            class="btn btn-hero-primary"
            :disabled="busy"
            @click="task.isStale ? beginAnalysis() : navigate(nextRoute)"
          >
            {{ task.isStale ? "基于最新版本重新分析" : "继续当前流程" }}
          </button>
          <button
            v-else-if="version"
            type="button"
            class="btn btn-hero-primary"
            :disabled="busy"
            @click="beginAnalysis"
          >发起能力画像分析</button>
          <button
            type="button"
            class="btn"
            :class="!version ? 'btn-hero-primary' : 'btn-hero-ghost'"
            :disabled="busy"
            @click="navigate('import')"
          >导入 PDF 简历</button>
          <button
            type="button"
            class="btn btn-hero-ghost"
            :disabled="busy"
            @click="navigate('resume')"
          >{{ version ? "编辑与预览简历" : "在线制作简历" }}</button>
        </div>
      </div>

      <!-- 4-step journey progress -->
      <ol class="journey-rail" aria-label="职业探索流程进度">
        <li v-for="step in journeySteps" :key="step.num" class="journey-step" :data-state="step.state">
          <button type="button" class="journey-step-btn" @click="navigate(step.route)">
            <span class="journey-num">{{ step.num }}</span>
            <div class="journey-copy">
              <strong>{{ step.title }}</strong>
              <span>{{ step.desc }}</span>
            </div>
          </button>
        </li>
      </ol>
    </section>

    <!-- Active task highlight bar (when a task exists) -->
    <section v-if="task" class="card current-task-card">
      <div class="task-card-info">
        <span class="status-pill" :class="task.isStale ? 'status-pill-danger' : task.status === 'SUCCEEDED' ? 'status-pill-success' : 'status-pill-accent'">
          {{ task.isStale ? "输入已过期" : statusNames[task.status] }}
        </span>
        <div>
          <strong>分析任务 · 关联简历 v{{ taskVersion ?? "—" }}</strong>
          <p>{{ task.isStale ? "您已保存更新版本的简历，旧分析结果已标记为过期，请基于当前版本重新分析。"
            : task.status === "WAITING_INPUT" ? "AI 识别到关键信息缺口，等待您补充说明或保留未知。"
              : task.status === "WAITING_CONFIRMATION" ? "画像草稿已生成，请逐条核对证据并确认。"
                : task.status === "SUCCEEDED" ? "职业方向建议已就绪，前往对比依据与缺口并记录您的决策。"
                  : "任务正在按步骤执行，可随时查看实时状态。" }}</p>
        </div>
      </div>
      <button type="button" class="btn btn-primary" :disabled="busy" @click="task.isStale ? beginAnalysis() : navigate(nextRoute)">
        {{ task.isStale ? "重新分析" : "继续" }}
      </button>
    </section>

    <!-- 4-Column Workspace KPI Cards -->
    <section class="kpi-grid" aria-label="工作区数据概览">
      <article class="card kpi-card">
        <div class="kpi-top">
          <span class="kpi-label">简历版本</span>
          <span class="status-pill status-pill-neutral">{{ workspace.versions.length }} 个历史版本</span>
        </div>
        <strong class="kpi-value">{{ version ? `v${version.versionNo}` : "未建档" }}</strong>
        <p class="kpi-detail">
          {{ version ? `教育 ${stats.education} · 技能 ${stats.skills} · 项目 ${stats.projects} · 经历 ${stats.experiences}` : "支持导入文本型 PDF 或结构化在线编辑" }}
        </p>
      </article>

      <article class="card kpi-card">
        <div class="kpi-top">
          <span class="kpi-label">分析任务</span>
          <span class="status-pill" :class="task ? (task.isStale ? 'status-pill-danger' : 'status-pill-accent') : 'status-pill-neutral'">
            {{ task ? (task.isStale ? "已过期" : statusNames[task.status]) : "待发起" }}
          </span>
        </div>
        <strong class="kpi-value">{{ workspace.tasks.length }} 次记录</strong>
        <p class="kpi-detail">
          {{ task ? `当前阶段：${task.step}` : "保存简历后可启动受控证据分析工作流" }}
        </p>
      </article>

      <article class="card kpi-card">
        <div class="kpi-top">
          <span class="kpi-label">能力画像</span>
          <span class="status-pill" :class="profile?.status === 'CONFIRMED' ? 'status-pill-success' : 'status-pill-neutral'">
            {{ profile ? (profile.status === "CONFIRMED" ? "已确认" : "待核对") : "未生成" }}
          </span>
        </div>
        <strong class="kpi-value">{{ stats.totalClaims ? `${stats.confirmedClaims} / ${stats.totalClaims}` : "—" }}</strong>
        <p class="kpi-detail">
          {{ profile ? `保留 ${profile.unknowns.length} 条未知项，所有结论可溯源` : "核对模型推断与自述证据后确认" }}
        </p>
      </article>

      <article class="card kpi-card">
        <div class="kpi-top">
          <span class="kpi-label">方向探索</span>
          <span class="status-pill" :class="currentSelection ? 'status-pill-success' : 'status-pill-neutral'">
            {{ currentSelection ? "已保存决策" : "待探索" }}
          </span>
        </div>
        <strong class="kpi-value">{{ stats.candidates ? `${stats.candidates} 个候选` : "—" }}</strong>
        <p class="kpi-detail">
          {{ currentSelection
            ? (currentSelection.decision === "SELECTED" ? `已标记 ${stats.selectedCount} 个感兴趣方向`
              : currentSelection.decision === "DEFERRED" ? "当前选择：暂不选择" : "当前选择：拒绝推荐")
            : "结合已确认画像与显式偏好提供参考" }}
        </p>
      </article>
    </section>

    <!-- Bottom Action & Resume Snapshot Grid -->
    <section class="home-bottom-grid">
      <div class="card action-hub-card">
        <div class="card-header">
          <h3>快捷工作入口</h3>
          <span class="meta">选择下一步操作</span>
        </div>
        <div class="quick-links-grid">
          <button type="button" class="quick-tile" :disabled="busy" @click="navigate('import')">
            <div class="quick-tile-icon">
              <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
                <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M17 8l-5-5-5 5M12 3v12" />
              </svg>
            </div>
            <div>
              <strong>导入简历 PDF</strong>
              <span>保守规则提取文本型 PDF，逐项对照原文核对</span>
            </div>
          </button>

          <button type="button" class="quick-tile" :disabled="busy" @click="navigate('resume')">
            <div class="quick-tile-icon">
              <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
                <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8Z" /><path d="M14 2v6h6M8 13h8M8 17h5" />
              </svg>
            </div>
            <div>
              <strong>{{ version ? "编辑与 A4 预览简历" : "在线制作结构化简历" }}</strong>
              <span>支持现代简约 / 经典学术 / 双栏精排与打印导出</span>
            </div>
          </button>

          <button type="button" class="quick-tile" :disabled="busy" @click="navigate('profile')">
            <div class="quick-tile-icon">
              <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
                <path d="M16 7a4 4 0 1 1-8 0 4 4 0 0 1 8 0ZM4 21v-2a8 8 0 0 1 16 0v2" />
              </svg>
            </div>
            <div>
              <strong>核对能力画像</strong>
              <span>查看每条结论的证据来源，纠正偏差并填写个人偏好</span>
            </div>
          </button>

          <button type="button" class="quick-tile" :disabled="busy" @click="navigate('directions')">
            <div class="quick-tile-icon">
              <svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.8" aria-hidden="true">
                <circle cx="12" cy="12" r="9" /><path d="m16 8-3 5-5 3 3-5 5-3Z" />
              </svg>
            </div>
            <div>
              <strong>探索职业方向</strong>
              <span>透明对比支持依据、缺口与未知项，自主多选或暂不选</span>
            </div>
          </button>
        </div>
      </div>

      <aside class="card snapshot-card">
        <div class="card-header">
          <h3>当前简历快照</h3>
          <button v-if="version" type="button" class="btn btn-text btn-sm" @click="navigate('resume')">打开工作区</button>
        </div>
        <template v-if="version">
          <div class="snapshot-person">
            <div class="avatar-badge">{{ (version.content.basic.displayName || "简").slice(0, 1) }}</div>
            <div>
              <strong>{{ version.content.basic.displayName || "未填写展示名" }}</strong>
              <small v-if="version.content.education[0]">
                {{ [version.content.education[0].school, version.content.education[0].major, version.content.education[0].degree].filter(Boolean).join(" · ") }}
              </small>
              <small v-else>尚未填写教育经历</small>
            </div>
          </div>
          <div v-if="previewSkills.length" class="snapshot-block">
            <span class="snapshot-label">已记录技能</span>
            <div class="pill-row">
              <span v-for="skill in previewSkills" :key="skill" class="status-pill status-pill-accent">{{ skill }}</span>
            </div>
          </div>
          <div class="snapshot-principles">
            <span>系统原则</span>
            <ul>
              <li>“未提及”如实保留为未知，绝不推定为“不会”。</li>
              <li>所有分析结论均可追溯到具体简历字段或澄清片段。</li>
            </ul>
          </div>
        </template>
        <div v-else class="snapshot-empty">
          <p>当前工作区还没有保存任何简历版本。</p>
          <p class="meta">您可以先导入一份文本型 PDF 简历，或直接在“我的简历”中填写基本信息与项目经历。</p>
        </div>
      </aside>
    </section>
  </div>
</template>

<script setup lang="ts">
import { computed } from "vue";
import type { ResumeContent, StudyStatus } from "../domain";

export type ResumeTemplate = "modern" | "classic" | "editorial";

const props = withDefaults(defineProps<{
  content: ResumeContent;
  template?: ResumeTemplate;
}>(), {
  template: "modern",
});

const studyStatusLabels: Record<StudyStatus, string | null> = {
  IN_STUDY: "在读",
  GRADUATED: "已毕业",
  OTHER: "其他",
  UNKNOWN: null,
};

const hasText = (value: string | null | undefined) => Boolean(value?.trim());

function safeLink(value: string): string | null {
  try {
    const url = new URL(value.trim());
    return url.protocol === "http:" || url.protocol === "https:" ? url.href : null;
  } catch {
    return null;
  }
}

function dateRange(start: string | null, end: string | null): string {
  const s = start?.trim() || "";
  const e = end?.trim() || "";
  if (s && e) return `${s} – ${e}`;
  if (s) return `${s} – 至今`;
  if (e) return `至 ${e}`;
  return "";
}

const displayName = computed(() => props.content.basic.displayName.trim());
const email = computed(() => props.content.basic.contact.email?.trim() || "");
const phone = computed(() => props.content.basic.contact.phone?.trim() || "");
const hasBasic = computed(() => Boolean(displayName.value || email.value || phone.value));

const educationItems = computed(() => props.content.education
  .filter(e => hasText(e.school) || hasText(e.major) || hasText(e.degree) || hasText(e.startDate) || hasText(e.endDate))
  .map(e => ({
    ...e,
    statusLabel: studyStatusLabels[e.studyStatus],
    range: dateRange(e.startDate, e.endDate),
  })));

const skillItems = computed(() => props.content.skills
  .filter(s => hasText(s.name) || hasText(s.selfReportedLevel) || hasText(s.practiceDescription)));

const projectItems = computed(() => props.content.projects
  .filter(p => hasText(p.name) || hasText(p.goal) || hasText(p.role) || hasText(p.work)
    || p.technologies.some(hasText) || p.outcomes.some(hasText))
  .map(p => ({
    ...p,
    techs: p.technologies.filter(hasText),
    outcomeList: p.outcomes.filter(hasText),
  })));

const experienceItems = computed(() => props.content.experiences
  .filter(e => hasText(e.organization) || hasText(e.role) || hasText(e.type) || hasText(e.work)
    || e.outcomes.some(hasText) || hasText(e.startDate) || hasText(e.endDate))
  .map(e => ({
    ...e,
    range: dateRange(e.startDate, e.endDate),
    outcomeList: e.outcomes.filter(hasText),
  })));

const linkItems = computed(() => props.content.links
  .filter(l => hasText(l.label) || hasText(l.url))
  .map(l => ({ ...l, href: safeLink(l.url) })));

const isEmpty = computed(() =>
  !hasBasic.value && educationItems.value.length === 0 && skillItems.value.length === 0
  && projectItems.value.length === 0 && experienceItems.value.length === 0 && linkItems.value.length === 0);
</script>

<template>
  <div v-if="isEmpty" class="resume-sheet resume-sheet-empty" role="status">
    <div class="sheet-empty-inner">
      <svg width="40" height="40" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.4" aria-hidden="true">
        <path d="M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8Z" />
        <path d="M14 2v6h6M8 13h8M8 17h5M8 9h2" />
      </svg>
      <p class="resume-preview-empty">暂无简历内容</p>
      <small>在左侧填写基本信息、教育、技能或项目经历，此处将实时呈现出版级 A4 排版预览。</small>
    </div>
  </div>

  <article v-else class="resume-preview resume-sheet" :data-template="template">
    <!-- Top Identity Header -->
    <header v-if="hasBasic || (template !== 'editorial' && linkItems.length)" class="rs-header">
      <div class="rs-identity">
        <h2 v-if="displayName" class="rs-name">{{ displayName }}</h2>
        <h2 v-else class="rs-name rs-name-placeholder">未填写姓名</h2>
        <div v-if="email || phone || (template !== 'editorial' && linkItems.length)" class="rs-contact-row">
          <span v-if="email" class="rs-contact-item">
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
              <rect x="2" y="4" width="20" height="16" rx="2" /><path d="m22 7-10 6L2 7" />
            </svg>
            {{ email }}
          </span>
          <span v-if="phone" class="rs-contact-item">
            <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
              <path d="M22 16.92v3a2 2 0 0 1-2.18 2 19.79 19.79 0 0 1-8.63-3.07 19.5 19.5 0 0 1-6-6A19.79 19.79 0 0 1 2.12 4.18 2 2 0 0 1 4.11 2h3a2 2 0 0 1 2 1.72c.12.96.36 1.9.7 2.81a2 2 0 0 1-.45 2.11L8.09 9.91a16 16 0 0 0 6 6l1.27-1.27a2 2 0 0 1 2.11-.45c.91.34 1.85.58 2.81.7A2 2 0 0 1 22 16.92Z" />
            </svg>
            {{ phone }}
          </span>
          <template v-if="template !== 'editorial'">
            <span v-for="link in linkItems" :key="link.id" class="rs-contact-item">
              <svg width="13" height="13" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
                <path d="M10 13a5 5 0 0 0 7.54.54l3-3a5 5 0 0 0-7.07-7.07l-1.72 1.71" />
                <path d="M14 11a5 5 0 0 0-7.54-.54l-3 3a5 5 0 0 0 7.07 7.07l1.71-1.71" />
              </svg>
              <a v-if="link.href" :href="link.href" target="_blank" rel="noopener noreferrer">{{ link.label || link.url }}</a>
              <span v-else>{{ link.label ? `${link.label}：${link.url}` : link.url }}</span>
            </span>
          </template>
        </div>
      </div>
    </header>

    <div class="rs-body">
      <!-- Sidebar column for editorial 2-column layout (renders skills & links nicely) -->
      <div v-if="template === 'editorial' && (skillItems.length || linkItems.length)" class="rs-aside-col">
        <section v-if="skillItems.length" class="rs-section">
          <h3 class="rs-section-title">专业技能</h3>
          <div class="rs-skill-stack">
            <div v-for="skill in skillItems" :key="skill.id" class="rs-skill-card">
              <div class="rs-skill-head">
                <strong class="rs-skill-name">{{ skill.name || "未命名技能" }}</strong>
                <span v-if="hasText(skill.selfReportedLevel)" class="rs-badge">{{ skill.selfReportedLevel }}</span>
              </div>
              <p v-if="hasText(skill.practiceDescription)" class="rs-skill-desc">{{ skill.practiceDescription }}</p>
            </div>
          </div>
        </section>

        <section v-if="linkItems.length" class="rs-section">
          <h3 class="rs-section-title">作品与链接</h3>
          <ul class="rs-link-list">
            <li v-for="link in linkItems" :key="link.id">
              <strong v-if="hasText(link.label)">{{ link.label }}</strong>
              <a v-if="link.href" :href="link.href" target="_blank" rel="noopener noreferrer">{{ link.url }}</a>
              <span v-else>{{ link.url }}</span>
            </li>
          </ul>
        </section>
      </div>

      <!-- Main column -->
      <div class="rs-main-col">
        <!-- Education -->
        <section v-if="educationItems.length" class="rs-section">
          <h3 class="rs-section-title">教育经历</h3>
          <div class="rs-entry-list">
            <div v-for="edu in educationItems" :key="edu.id" class="rs-entry">
              <div class="rs-entry-top">
                <div class="rs-entry-title-group">
                  <h4 class="rs-entry-heading">{{ edu.school || "未填写院校" }}</h4>
                  <span v-if="edu.statusLabel" class="rs-badge rs-badge-soft">{{ edu.statusLabel }}</span>
                </div>
                <span v-if="edu.range" class="rs-date">{{ edu.range }}</span>
              </div>
              <p v-if="hasText(edu.major) || hasText(edu.degree)" class="rs-entry-subtitle">
                {{ [edu.major, edu.degree].filter(Boolean).join(" · ") }}
              </p>
            </div>
          </div>
        </section>

        <!-- Skills (for modern & classic templates) -->
        <section v-if="template !== 'editorial' && skillItems.length" class="rs-section">
          <h3 class="rs-section-title">专业技能</h3>
          <div class="rs-skill-grid">
            <div v-for="skill in skillItems" :key="skill.id" class="rs-skill-card">
              <div class="rs-skill-head">
                <strong class="rs-skill-name">{{ skill.name || "未命名技能" }}</strong>
                <span v-if="hasText(skill.selfReportedLevel)" class="rs-badge">{{ skill.selfReportedLevel }}</span>
              </div>
              <p v-if="hasText(skill.practiceDescription)" class="rs-skill-desc">{{ skill.practiceDescription }}</p>
            </div>
          </div>
        </section>

        <!-- Projects -->
        <section v-if="projectItems.length" class="rs-section">
          <h3 class="rs-section-title">项目经历</h3>
          <div class="rs-entry-list">
            <div v-for="proj in projectItems" :key="proj.id" class="rs-entry">
              <div class="rs-entry-top">
                <div class="rs-entry-title-group">
                  <h4 class="rs-entry-heading">{{ proj.name || "未命名项目" }}</h4>
                  <span v-if="hasText(proj.role)" class="rs-badge rs-badge-accent">{{ proj.role }}</span>
                </div>
              </div>
              <div v-if="proj.techs.length" class="rs-tech-tags">
                <span v-for="(tech, idx) in proj.techs" :key="idx" class="rs-tech-pill">{{ tech }}</span>
              </div>
              <p v-if="hasText(proj.goal)" class="rs-paragraph">
                <span class="rs-inline-label">项目目标：</span>{{ proj.goal }}
              </p>
              <p v-if="hasText(proj.work)" class="rs-paragraph">
                <span class="rs-inline-label">核心工作：</span>{{ proj.work }}
              </p>
              <ul v-if="proj.outcomeList.length" class="rs-outcomes">
                <li v-for="(item, idx) in proj.outcomeList" :key="idx">{{ item }}</li>
              </ul>
            </div>
          </div>
        </section>

        <!-- Experiences -->
        <section v-if="experienceItems.length" class="rs-section">
          <h3 class="rs-section-title">实践与工作经历</h3>
          <div class="rs-entry-list">
            <div v-for="exp in experienceItems" :key="exp.id" class="rs-entry">
              <div class="rs-entry-top">
                <div class="rs-entry-title-group">
                  <h4 class="rs-entry-heading">{{ exp.organization || "未填写单位" }}</h4>
                  <span v-if="hasText(exp.role)" class="rs-entry-role">{{ exp.role }}</span>
                  <span v-if="hasText(exp.type)" class="rs-badge rs-badge-soft">{{ exp.type }}</span>
                </div>
                <span v-if="exp.range" class="rs-date">{{ exp.range }}</span>
              </div>
              <p v-if="hasText(exp.work)" class="rs-paragraph">{{ exp.work }}</p>
              <ul v-if="exp.outcomeList.length" class="rs-outcomes">
                <li v-for="(item, idx) in exp.outcomeList" :key="idx">{{ item }}</li>
              </ul>
            </div>
          </div>
        </section>
      </div>
    </div>
  </article>
</template>

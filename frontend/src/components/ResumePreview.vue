<script setup lang="ts">
import { computed } from "vue";
import type { ResumeContent, StudyStatus } from "../domain";

const props = defineProps<{ content: ResumeContent }>();
const studyStatusLabels: Record<StudyStatus, string | null> = {
  IN_STUDY: "在读",
  GRADUATED: "已毕业",
  OTHER: "其他",
  UNKNOWN: null,
};
type PreviewField = readonly [label: string, value: string | null];
interface PreviewList { title: string; values: string[] }
interface PreviewEntry {
  id: string;
  heading: string;
  fields: PreviewField[];
  lists: PreviewList[];
}
interface PreviewSection { key: string; title: string; entries: PreviewEntry[] }

const hasText = (value: string | null) => Boolean(value?.trim());
const fields = (values: readonly PreviewField[]) => values.filter(([, value]) => hasText(value));
const textList = (title: string, values: readonly string[]): PreviewList => ({ title, values: values.filter(hasText) });
const visibleEntries = (entries: PreviewEntry[]) => entries.filter((entry) =>
  hasText(entry.heading) || entry.fields.length > 0 || entry.lists.some((list) => list.values.length > 0));
const contactFields = computed(() => fields([
  ["电子邮箱", props.content.basic.contact.email],
  ["电话", props.content.basic.contact.phone],
]));
const hasBasic = computed(() => hasText(props.content.basic.displayName) || contactFields.value.length > 0);
const sections = computed<PreviewSection[]>(() => [
  {
    key: "education", title: "教育经历",
    entries: visibleEntries(props.content.education.map((entry) => ({
      id: entry.id, heading: entry.school,
      fields: fields([
        ["专业", entry.major],
        ["学历 / 学位", entry.degree],
        ["就读状态", studyStatusLabels[entry.studyStatus]],
        ["开始日期", entry.startDate],
        ["结束日期", entry.endDate],
      ]),
      lists: [],
    }))),
  },
  {
    key: "skills", title: "技能",
    entries: visibleEntries(props.content.skills.map((entry) => ({
      id: entry.id, heading: entry.name,
      fields: fields([
        ["自述熟练程度", entry.selfReportedLevel],
        ["实践说明", entry.practiceDescription],
      ]),
      lists: [],
    }))),
  },
  {
    key: "projects", title: "项目经历",
    entries: visibleEntries(props.content.projects.map((entry) => ({
      id: entry.id, heading: entry.name,
      fields: fields([
        ["项目目标", entry.goal],
        ["承担角色", entry.role],
        ["实际工作", entry.work],
      ]),
      lists: [textList("使用技术", entry.technologies), textList("成果", entry.outcomes)],
    }))),
  },
  {
    key: "experiences", title: "实践与工作经历",
    entries: visibleEntries(props.content.experiences.map((entry) => ({
      id: entry.id, heading: entry.organization,
      fields: fields([
        ["经历类型", entry.type],
        ["承担角色", entry.role],
        ["实际工作", entry.work],
        ["开始日期", entry.startDate],
        ["结束日期", entry.endDate],
      ]),
      lists: [textList("成果", entry.outcomes)],
    }))),
  },
].filter((section) => section.entries.length > 0));

function safeLink(value: string): string | null {
  try {
    const url = new URL(value.trim());
    return url.protocol === "http:" || url.protocol === "https:" ? url.href : null;
  } catch {
    return null;
  }
}
const links = computed(() => props.content.links
  .filter((entry) => [entry.label, entry.url].some(hasText))
  .map((entry) => ({ ...entry, href: safeLink(entry.url) })));
const isEmpty = computed(() => !hasBasic.value && sections.value.length === 0 && links.value.length === 0);
</script>

<template>
  <p v-if="isEmpty" class="resume-preview-empty" role="status">暂无简历内容。</p>
  <article v-else class="resume-preview">
    <section v-if="hasBasic">
      <h2 v-if="hasText(content.basic.displayName)">{{ content.basic.displayName }}</h2>
      <dl v-if="contactFields.length">
        <div v-for="[label, value] in contactFields" :key="label" class="field">
          <dt>{{ label }}</dt>
          <dd>{{ value }}</dd>
        </div>
      </dl>
    </section>
    <section v-for="section in sections" :key="section.key">
      <h3>{{ section.title }}</h3>
      <div v-for="entry in section.entries" :key="entry.id" class="entry">
        <h4 v-if="hasText(entry.heading)">{{ entry.heading }}</h4>
        <dl v-if="entry.fields.length">
          <div v-for="[label, value] in entry.fields" :key="label" class="field">
            <dt>{{ label }}</dt>
            <dd>{{ value }}</dd>
          </div>
        </dl>
        <template v-for="list in entry.lists" :key="list.title">
          <div v-if="list.values.length" class="field">
            <h5>{{ list.title }}</h5>
            <ul>
              <li v-for="(value, index) in list.values" :key="index">{{ value }}</li>
            </ul>
          </div>
        </template>
      </div>
    </section>
    <section v-if="links.length">
      <h3>链接</h3>
      <div v-for="entry in links" :key="entry.id" class="entry">
        <h4 v-if="hasText(entry.label)">{{ entry.label }}</h4>
        <dl v-if="hasText(entry.url)">
          <div class="field">
            <dt>链接地址</dt>
            <dd>
              <a v-if="entry.href" :href="entry.href" target="_blank" rel="noopener noreferrer">{{ entry.url }}</a>
              <template v-else>{{ entry.url }}</template>
            </dd>
          </div>
        </dl>
      </div>
    </section>
  </article>
</template>

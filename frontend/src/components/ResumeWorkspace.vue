<script setup lang="ts">
import { computed, nextTick, ref, watch } from "vue";
import { newId } from "../domain";
import type { ResumeContent } from "../domain";
import { resumeSections } from "../resumeSections";
import type { ResumeSection } from "../resumeSections";
import ResumeEditor from "./ResumeEditor.vue";
import ResumePreview from "./ResumePreview.vue";
import type { ResumeTemplate } from "./ResumePreview.vue";

const props = withDefaults(defineProps<{
  content: ResumeContent;
  errors: Record<string, string>;
  validationAttempt: number;
  busy: boolean;
  dirty: boolean;
  version?: number;
  hasVersions?: boolean;
  hasAnalyze?: boolean;
}>(), {
  hasVersions: false,
  hasAnalyze: false,
});
const emit = defineEmits<{
  change: [content: ResumeContent];
  save: [];
  versions: [];
  analyze: [];
}>();
defineSlots<{ feedback?: () => unknown }>();

const section = ref<ResumeSection>("basic");
const view = ref<"edit" | "preview">("edit");
const template = ref<ResumeTemplate>("modern");
const formId = `resume-form-${newId()}`;
const previewTitleId = `${formId}-preview-title`;
const editor = ref<HTMLDivElement | null>(null);
const pendingFocus = ref<ResumeSection | null>(null);

const saveState = computed(() => props.busy ? "busy" : props.dirty ? "dirty" : props.version ? "saved" : "empty");
const saveStatus = computed(() => props.busy ? "正在提交…" : props.dirty ? "有未保存修改" : props.version ? "已保存" : "未保存");
const hasErrors = (key: ResumeSection) => Object.keys(props.errors)
  .some((path) => path === key || path.startsWith(`${key}.`));

const templateOptions: readonly { value: ResumeTemplate; label: string }[] = [
  { value: "modern", label: "现代简约" },
  { value: "classic", label: "经典学术" },
  { value: "editorial", label: "双栏精排" },
];

function sectionBadge(key: ResumeSection): string {
  switch (key) {
    case "basic": return props.content.basic.displayName.trim() ? "已填" : "必填";
    case "education": return String(props.content.education.length);
    case "skills": return String(props.content.skills.length);
    case "projects": return String(props.content.projects.length);
    case "experiences": return String(props.content.experiences.length);
    case "links": return String(props.content.links.length);
  }
}

const filledModuleCount = computed(() => {
  let count = 0;
  if (props.content.basic.displayName.trim()) count++;
  if (props.content.education.length > 0) count++;
  if (props.content.skills.length > 0) count++;
  if (props.content.projects.length > 0) count++;
  if (props.content.experiences.length > 0) count++;
  if (props.content.links.length > 0) count++;
  return count;
});

watch([section, view, () => props.busy, pendingFocus], async (_, __, onCleanup) => {
  if (!pendingFocus.value || view.value !== "edit" || section.value !== pendingFocus.value || props.busy) return;
  let cancelled = false;
  onCleanup(() => { cancelled = true; });
  await nextTick();
  if (cancelled || !editor.value) return;
  const invalid = editor.value.querySelector<HTMLElement>('[aria-invalid="true"]');
  const control = invalid?.matches("input,textarea,select")
    ? invalid : invalid?.querySelector<HTMLElement>('input[aria-invalid="true"],textarea[aria-invalid="true"],select[aria-invalid="true"]')
      ?? invalid?.querySelector<HTMLElement>("input:not(:disabled),textarea:not(:disabled),select:not(:disabled)")
      ?? invalid?.querySelector<HTMLElement>("button:not(:disabled)");
  control?.focus();
  control?.scrollIntoView({ block: "nearest" });
  pendingFocus.value = null;
}, { flush: "post" });

watch(() => props.validationAttempt, () => {
  const first = Object.keys(props.errors)[0];
  if (!first) return;
  const target = resumeSections.find((item) => item.key === first.split(".")[0]);
  if (target) {
    pendingFocus.value = target.key;
    section.value = target.key;
  }
  view.value = "edit";
}, { immediate: true, flush: "post" });

async function selectSection(key: ResumeSection): Promise<void> {
  pendingFocus.value = null;
  section.value = key;
  view.value = "edit";
  await nextTick();
  editor.value?.scrollTo({ top: 0 });
}
function change(content: ResumeContent): void {
  if (!props.busy) emit("change", JSON.parse(JSON.stringify(content)) as ResumeContent);
}
function save(): void {
  if (!props.busy) emit("save");
}
function printResume(): void {
  window.print();
}
</script>

<template>
  <section class="resume-workspace" :data-view="view" aria-label="简历编辑工作区">
    <header class="resume-toolbar page-header">
      <div class="resume-toolbar-title">
        <h1>我的简历</h1>
        <div class="resume-save-state" :data-state="saveState" role="status">
          <span v-if="version" class="status-pill status-pill-neutral">v{{ version }}</span>
          <span class="save-indicator">{{ saveStatus }}</span>
        </div>
      </div>
      <div class="actions">
        <div class="resume-view-toggle" role="group" aria-label="编辑与预览">
          <button
            type="button"
            class="btn btn-secondary"
            :aria-pressed="view === 'edit'"
            :aria-controls="formId"
            @click="view = 'edit'"
          >编辑</button>
          <button
            type="button"
            class="btn btn-secondary"
            :aria-pressed="view === 'preview'"
            :aria-controls="`${formId}-preview`"
            @click="view = 'preview'"
          >预览</button>
        </div>
        <button
          v-if="hasVersions"
          type="button"
          class="btn btn-secondary"
          :disabled="busy"
          @click="!busy && emit('versions')"
        >版本记录</button>
        <button :form="formId" type="submit" class="btn btn-primary" :disabled="busy">
          {{ busy ? "提交中…" : version ? "保存新版本" : "保存简历" }}
        </button>
        <button
          v-if="hasAnalyze"
          type="button"
          class="btn btn-accent"
          :disabled="busy"
          @click="!busy && emit('analyze')"
        >开始画像分析</button>
      </div>
    </header>
    <div v-if="$slots.feedback" class="resume-workspace-feedback"><slot name="feedback" /></div>
    <div class="resume-columns">
      <nav class="resume-module-nav" aria-label="简历模块">
        <div class="module-nav-summary">
          <span>已填写模块</span>
          <strong>{{ filledModuleCount }} / 6</strong>
        </div>
        <button
          v-for="item in resumeSections"
          :key="item.key"
          type="button"
          class="resume-module-button"
          :aria-current="section === item.key ? 'step' : undefined"
          :aria-controls="formId"
          @click="selectSection(item.key)"
        >
          <span class="module-label">{{ item.label }}</span>
          <span v-if="hasErrors(item.key)" class="module-error">需修正</span>
          <span v-else class="module-count" :data-filled="sectionBadge(item.key) !== '0' && sectionBadge(item.key) !== '必填'">
            {{ sectionBadge(item.key) }}
          </span>
        </button>
      </nav>
      <div ref="editor" class="resume-edit-pane">
        <form :id="formId" novalidate :aria-busy="busy" @submit.prevent="save">
          <ResumeEditor :content="content" :errors="errors" :disabled="busy" :section="section" @change="change" />
        </form>
      </div>
      <aside :id="`${formId}-preview`" class="resume-preview-pane" :aria-labelledby="previewTitleId">
        <div class="preview-toolbar">
          <h2 :id="previewTitleId" class="preview-region-title">A4 实时预览</h2>
          <div class="preview-controls">
            <div class="template-switcher" role="group" aria-label="简历排版样式">
              <button
                v-for="opt in templateOptions"
                :key="opt.value"
                type="button"
                class="template-chip"
                :aria-pressed="template === opt.value"
                @click="template = opt.value"
              >{{ opt.label }}</button>
            </div>
            <button type="button" class="btn btn-secondary btn-sm" @click="printResume">打印 / 导出 PDF</button>
          </div>
        </div>
        <div class="preview-canvas">
          <ResumePreview :content="content" :template="template" />
        </div>
      </aside>
    </div>
  </section>
</template>

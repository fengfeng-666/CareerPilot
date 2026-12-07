<script setup lang="ts">
import { computed, nextTick, ref, watch } from "vue";
import { newId } from "../domain";
import type { ResumeContent } from "../domain";
import { resumeSections } from "../resumeSections";
import type { ResumeSection } from "../resumeSections";
import ResumeEditor from "./ResumeEditor.vue";
import ResumePreview from "./ResumePreview.vue";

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
const formId = `resume-form-${newId()}`;
const previewTitleId = `${formId}-preview-title`;
const editor = ref<HTMLDivElement | null>(null);
const pendingFocus = ref<ResumeSection | null>(null);
const saveState = computed(() => props.busy ? "busy" : props.dirty ? "dirty" : props.version ? "saved" : "empty");
const saveStatus = computed(() => props.busy ? "正在提交…" : props.dirty ? "有未保存修改" : props.version ? "已保存" : "未保存");
const hasErrors = (key: ResumeSection) => Object.keys(props.errors)
  .some((path) => path === key || path.startsWith(`${key}.`));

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
</script>

<template>
  <section class="resume-workspace" :data-view="view" aria-label="简历编辑工作区">
    <header class="resume-toolbar page-header">
      <h1>我的简历</h1>
      <div class="resume-save-state" :data-state="saveState" role="status">
        <span v-if="version">简历 v{{ version }}</span>
        <span>{{ saveStatus }}</span>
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
          class="btn btn-secondary"
          :disabled="busy"
          @click="!busy && emit('analyze')"
        >开始画像分析</button>
      </div>
    </header>
    <div v-if="$slots.feedback" class="resume-workspace-feedback"><slot name="feedback" /></div>
    <div class="resume-columns">
      <nav class="resume-module-nav" aria-label="简历模块">
        <button
          v-for="item in resumeSections"
          :key="item.key"
          type="button"
          class="resume-module-button"
          :aria-current="section === item.key ? 'step' : undefined"
          :aria-controls="formId"
          @click="selectSection(item.key)"
        >
          <span>{{ item.label }}</span>
          <span v-if="hasErrors(item.key)" class="module-error">需修正</span>
        </button>
      </nav>
      <div ref="editor" class="resume-edit-pane">
        <form :id="formId" novalidate :aria-busy="busy" @submit.prevent="save">
          <ResumeEditor :content="content" :errors="errors" :disabled="busy" :section="section" @change="change" />
        </form>
      </div>
      <aside :id="`${formId}-preview`" class="resume-preview-pane" :aria-labelledby="previewTitleId">
        <h2 :id="previewTitleId" class="preview-region-title">简历预览</h2>
        <ResumePreview :content="content" />
      </aside>
    </div>
  </section>
</template>

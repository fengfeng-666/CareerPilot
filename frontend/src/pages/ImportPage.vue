<script setup lang="ts">
import { computed } from "vue";
import ResumeEditor from "../components/ResumeEditor.vue";
import { useCareerPilotContext } from "../composables/useCareerPilot";
const {
  workspace, mode, importDraft, errors, busy, navigate, updateImport, confirmImport, startImport, selectFile,
} = useCareerPilotContext();
function confirm(event: Event) { void confirmImport(event.currentTarget as HTMLFormElement); }

const currentStep = computed(() => {
  const status = workspace.value.import?.status;
  if (status === "CONFIRMED") return 3;
  if (status === "READY") return 2;
  if (status === "UPLOADED" || status === "PARSING") return 1;
  return 0;
});
</script>

<template>
  <div v-if="workspace.capabilities?.resumeImport === false" class="card empty-card">
    <h2>文件解析尚未接入</h2>
    <p>文件解析尚未接入。</p>
    <div class="actions">
      <button type="button" class="btn btn-primary" :disabled="busy" @click="navigate('resume')">手工填写</button>
    </div>
  </div>
  <div v-else class="page-stack">
    <!-- 3-step import pipeline indicator -->
    <ol class="step-strip card" aria-label="导入步骤">
      <li :data-state="currentStep > 0 ? 'done' : 'current'">
        <span class="step-dot">1</span>
        <div><strong>上传 PDF 文件</strong><span>选择文本型简历材料</span></div>
      </li>
      <li :data-state="currentStep > 1 ? 'done' : currentStep === 1 ? 'current' : 'pending'">
        <span class="step-dot">2</span>
        <div><strong>保守提取原文</strong><span>保留页码片段与出处</span></div>
      </li>
      <li :data-state="currentStep >= 3 ? 'done' : currentStep === 2 ? 'current' : 'pending'">
        <span class="step-dot">3</span>
        <div><strong>对照原文核对</strong><span>确认后生成简历版本</span></div>
      </li>
    </ol>

    <template v-if="mode === 'api'">
      <section class="card import-rules-card">
        <div class="import-rule-badges">
          <span class="status-pill status-pill-accent">仅支持文本型 PDF</span>
          <span class="status-pill status-pill-neutral">体积 ≤ 2 MiB</span>
          <span class="status-pill status-pill-neutral">页数 ≤ 10 页</span>
          <span class="status-pill status-pill-neutral">本地保守规则提取</span>
        </div>
        <p id="import-support" class="input-note">
          仅支持可选中、复制文字的文本型 PDF，文件不超过 2 MiB（2,097,152 字节），最多 10 页（页数由服务端校验）。
          使用保守规则提取，不支持扫描件 OCR，不调用 LLM。
        </p>
        <p class="input-note">未确认的导入草稿在 24 小时后过期；解析失败、确认保存或删除资料后清理原文件。</p>
      </section>
    </template>

    <p v-if="workspace.import?.status === 'FAILED'" class="feedback error" role="alert">
      {{ workspace.import.safeMessage ?? "解析失败，请重试或手工填写。" }}
    </p>
    <p v-if="workspace.import?.status === 'READY' && workspace.import.safeMessage" class="feedback" role="status">
      {{ workspace.import.safeMessage }}
    </p>
    <div v-if="workspace.import && ['UPLOADED', 'PARSING'].includes(workspace.import.status)" class="card status-card" role="status">
      <div class="pulse-dot" aria-hidden="true"></div>
      <div>
        <h3>{{ workspace.import.status === "UPLOADED" ? "已接收，等待解析。" : "正在提取内容…" }}</h3>
        <p class="meta">解析在受限隔离进程中运行，完成后将自动展示原文片段与可编辑草稿。</p>
      </div>
    </div>

    <div v-else-if="workspace.import?.status === 'READY' && importDraft" class="editor-layout import-review-grid">
      <section class="card source-panel">
        <div class="card-header">
          <h2>原文片段</h2>
          <span class="status-pill status-pill-neutral">{{ workspace.import.sources.length }} 条来源</span>
        </div>
        <div class="source-scroll">
          <blockquote v-for="source in workspace.import.sources" :key="source.id">
            <strong>{{ source.locator }}</strong>
            <p>{{ source.text }}</p>
          </blockquote>
        </div>
      </section>
      <form class="card review-form-card" novalidate :aria-busy="busy" @submit.prevent="confirm">
        <div class="card-header">
          <h2>核对字段</h2>
          <span class="status-pill status-pill-warn">待核对草稿</span>
        </div>
        <p class="input-note">提取结果仅为待核对草稿，可能遗漏或错位。请对照原文逐项核对姓名、联系方式、日期、教育及实践经历；补充未识别内容，不确定的信息请保留未知，不要当作已核实事实。</p>
        <ResumeEditor :content="importDraft" :errors="errors" :disabled="busy" prefix="import" @change="updateImport" />
        <div class="actions">
          <button type="submit" class="btn btn-primary" :disabled="busy">{{ busy ? "保存中…" : "确认并保存" }}</button>
        </div>
      </form>
    </div>

    <div v-else-if="workspace.import?.status === 'CONFIRMED'" class="card empty-card">
      <span class="status-pill status-pill-success">已确认入库</span>
      <h2>简历已保存</h2>
      <p>简历已保存。原文证据已按字段绑定至当前简历版本，暂存原文件已自动清理。</p>
      <div class="actions">
        <button type="button" class="btn btn-primary" :disabled="busy" @click="navigate('resume')">查看简历</button>
      </div>
    </div>

    <form v-else class="card upload-card" @submit.prevent="startImport">
      <div class="upload-dropzone">
        <div class="upload-icon" aria-hidden="true">
          <svg width="28" height="28" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="1.6">
            <path d="M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M17 8l-5-5-5 5M12 3v12" />
          </svg>
        </div>
        <div class="upload-copy">
          <h3>{{ mode === "demo" ? "加载合成 PDF 简历样例" : "选择本地 PDF 简历文件" }}</h3>
          <p v-if="mode === 'demo'" class="input-note">演示模式只使用合成 PDF，不读取设备文件。</p>
          <label v-else class="field upload-input-field">
            <span>PDF 文件</span>
            <input type="file" accept=".pdf,application/pdf" aria-describedby="import-support" :disabled="busy" @change="selectFile" />
          </label>
        </div>
      </div>
      <div class="actions">
        <button type="submit" class="btn btn-primary" :disabled="busy">{{ busy ? "提交中…" : mode === "demo" ? "导入 PDF 样例" : "上传文件" }}</button>
        <button type="button" class="btn btn-secondary" :disabled="busy" @click="navigate('resume')">手工填写</button>
      </div>
    </form>
  </div>
</template>

<script setup lang="ts">
import ResumeEditor from "../components/ResumeEditor.vue";
import { useCareerPilotContext } from "../composables/useCareerPilot";
const {
  workspace, mode, importDraft, errors, busy, navigate, updateImport, confirmImport, startImport, selectFile,
} = useCareerPilotContext();
function confirm(event: Event) { void confirmImport(event.currentTarget as HTMLFormElement); }
</script>

<template>
  <div v-if="workspace.capabilities?.resumeImport === false" class="empty-state">
    <p>文件解析尚未接入。</p>
    <button type="button" class="btn btn-primary" :disabled="busy" @click="navigate('resume')">手工填写</button>
  </div>
  <template v-else>
    <template v-if="mode === 'api'">
      <p id="import-support" class="input-note">
        仅支持可选中、复制文字的文本型 PDF，文件不超过 2 MiB（2,097,152 字节），最多 10 页（页数由服务端校验）。
        使用保守规则提取，不支持扫描件 OCR，不调用 LLM。
      </p>
      <p class="input-note">未确认的导入草稿在 24 小时后过期；解析失败、确认保存或删除资料后清理原文件。</p>
    </template>
    <p v-if="workspace.import?.status === 'FAILED'" class="feedback error" role="alert">
      {{ workspace.import.safeMessage ?? "解析失败，请重试或手工填写。" }}
    </p>
    <p v-if="workspace.import?.status === 'READY' && workspace.import.safeMessage" class="feedback" role="status">
      {{ workspace.import.safeMessage }}
    </p>
    <p v-if="workspace.import && ['UPLOADED', 'PARSING'].includes(workspace.import.status)" role="status">
      {{ workspace.import.status === "UPLOADED" ? "已接收，等待解析。" : "正在提取内容…" }}
    </p>
    <div v-else-if="workspace.import?.status === 'READY' && importDraft" class="editor-layout">
      <section>
        <h2>原文片段</h2>
        <blockquote v-for="source in workspace.import.sources" :key="source.id"><strong>{{ source.locator }}</strong><p>{{ source.text }}</p></blockquote>
      </section>
      <form novalidate :aria-busy="busy" @submit.prevent="confirm">
        <h2>核对字段</h2>
        <p class="input-note">提取结果仅为待核对草稿，可能遗漏或错位。请对照原文逐项核对姓名、联系方式、日期、教育及实践经历；补充未识别内容，不确定的信息请保留未知，不要当作已核实事实。</p>
        <ResumeEditor :content="importDraft" :errors="errors" :disabled="busy" prefix="import" @change="updateImport" />
        <button type="submit" class="btn btn-primary" :disabled="busy">{{ busy ? "保存中…" : "确认并保存" }}</button>
      </form>
    </div>
    <div v-else-if="workspace.import?.status === 'CONFIRMED'" class="empty-state">
      <p>简历已保存。</p>
      <button type="button" class="btn btn-primary" :disabled="busy" @click="navigate('resume')">查看简历</button>
    </div>
    <form v-else @submit.prevent="startImport">
      <p v-if="mode === 'demo'" class="input-note">演示模式只使用合成 PDF，不读取设备文件。</p>
      <label v-else class="field">
        <span>PDF 文件</span><input type="file" accept=".pdf,application/pdf" aria-describedby="import-support" :disabled="busy" @change="selectFile" />
      </label>
      <div class="actions">
        <button type="submit" class="btn btn-primary" :disabled="busy">{{ busy ? "提交中…" : mode === "demo" ? "导入 PDF 样例" : "上传文件" }}</button>
        <button type="button" class="btn btn-secondary" :disabled="busy" @click="navigate('resume')">手工填写</button>
      </div>
    </form>
  </template>
</template>

<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from "vue";
import {
  createModelConfig, deleteModelConfig, hasControlChars, listModelConfigs,
  normalizeModelConfigDraft, sanitizeModelConfigText, updateModelConfig,
} from "../services/modelConfigs";
import type { ModelConfig, ModelConfigDraft, ModelConfigInput } from "../services/modelConfigs";

const blank = (): ModelConfigDraft => ({
  name: "", provider: "OPENAI_COMPATIBLE", baseUrl: "", modelName: "",
  timeoutSeconds: 30, maxRetries: 1, enabled: false, apiKey: "", clearApiKey: false,
});
// Vue refs contain proxies; JSON cloning is safe for these JSON-only DTOs.
const clone = <T,>(value: T): T => JSON.parse(JSON.stringify(value)) as T;
const items = ref<ModelConfig[]>([]);
const editing = ref<ModelConfig | null>(null);
const draft = ref(blank());
const baseline = ref(JSON.stringify(draft.value));
const showForm = ref(false);
const message = ref("");
const busy = ref(false);
const loading = ref(true);
const failed = ref(false);
const uncertain = ref(false);
const errors = ref<Record<string, string>>({});
const form = ref<HTMLFormElement | null>(null);
const feedback = ref<HTMLParagraphElement | null>(null);
let lock = false;
let disposed = false;
let acceptedUrl = window.location.href;
let approvedHashUrl: string | null = null;

const outdated = computed(() => {
  const original = editing.value;
  return !!original && items.value.find(item => item.id === original.id)?.rowVersion !== original.rowVersion;
});
const dirty = computed(() => showForm.value && JSON.stringify(draft.value) !== baseline.value);
const needsProtection = computed(() => dirty.value || uncertain.value);

function acquire() {
  if (lock || disposed) return false;
  lock = true;
  busy.value = true;
  return true;
}

async function release() {
  lock = false;
  busy.value = false;
  await nextTick();
  if (disposed || !failed.value) return;
  const invalid = form.value?.querySelector<HTMLElement>('[aria-invalid="true"]:not(:disabled)');
  (invalid ?? feedback.value)?.focus();
}

function clearFeedback() {
  message.value = "";
  failed.value = false;
  errors.value = {};
}

function clearFieldError(field: string) {
  errors.value = { ...errors.value, [field]: "" };
}

function resetForm() {
  draft.value = blank();
  baseline.value = JSON.stringify(draft.value);
  editing.value = null;
  showForm.value = false;
  uncertain.value = false;
  errors.value = {};
}

function confirmDiscard() {
  return !needsProtection.value || window.confirm(uncertain.value
    ? "保存结果尚不确定，离开将放弃当前草稿；请重新进入后读取配置核对，不要重复创建。确定继续？"
    : "模型配置有未保存的修改，继续将放弃当前草稿。确定继续？");
}

function closeForm() {
  if (lock || uncertain.value || !confirmDiscard()) return;
  resetForm();
  clearFeedback();
}

async function openForm(item: ModelConfig | null) {
  if (lock || uncertain.value || !confirmDiscard()) return;
  editing.value = item ? clone(item) : null;
  draft.value = item ? {
    ...blank(), name: item.name, provider: item.provider, baseUrl: item.baseUrl,
    modelName: item.modelName, timeoutSeconds: item.timeoutSeconds,
    maxRetries: item.maxRetries, enabled: item.enabled,
  } : blank();
  baseline.value = JSON.stringify(draft.value);
  clearFeedback();
  showForm.value = true;
  await nextTick();
  if (!disposed) form.value?.querySelector<HTMLInputElement>("input")?.focus();
}

async function refresh(): Promise<ModelConfig[] | null> {
  try {
    const next = await listModelConfigs();
    if (disposed) return null;
    items.value = next;
    failed.value = false;
    return next;
  } catch (failure) {
    if (!disposed) {
      failed.value = true;
      message.value = failure instanceof Error ? failure.message : "读取失败。";
    }
    return null;
  } finally {
    if (!disposed) loading.value = false;
  }
}

async function reread() {
  if (lock || disposed) return;
  // Keep the original reconciliation flow, but never silently discard its draft.
  const resolving = uncertain.value;
  if (resolving && !window.confirm("重新读取成功后将关闭当前草稿，以便核对配置列表；读取失败则保留草稿。确定继续？")) return;
  if (!acquire()) return;
  try {
    const next = await refresh();
    if (!next) return;
    if (resolving) {
      busy.value = false;
      resetForm();
      clearFeedback();
    } else if (outdated.value) {
      failed.value = true;
      message.value = "配置版本已变化或已删除，当前草稿保留。请重新编辑当前配置并核对后保存。";
    } else {
      clearFeedback();
    }
  } finally {
    await release();
  }
}

function normalizeField(field: "name" | "baseUrl" | "modelName") {
  const cleaned = sanitizeModelConfigText(draft.value[field]);
  if (draft.value[field] !== cleaned) draft.value[field] = cleaned;
}

function validateDraft() {
  draft.value = normalizeModelConfigDraft(draft.value);
  const validation: Record<string, string> = {};
  form.value?.querySelectorAll<HTMLInputElement>("input[name]").forEach(input => {
    if (input.name === "name" || input.name === "baseUrl" || input.name === "modelName") {
      if (input.value !== draft.value[input.name]) input.value = draft.value[input.name];
    }
    if (!input.validity.valid) validation[input.name] = input.validationMessage;
  });
  for (const field of ["name", "baseUrl", "modelName"] as const) {
    if (!draft.value[field].trim()) validation[field] = "请填写此字段。";
  }
  if (hasControlChars(draft.value.apiKey)) {
    validation.apiKey = "API 密钥包含不可见控制字符，请重新粘贴或输入。";
  }
  if (draft.value.clearApiKey && draft.value.apiKey.trim()) {
    validation.apiKey = "移除已保存密钥时不能同时提交新密钥。";
    validation.clearApiKey = validation.apiKey;
  }
  if (draft.value.enabled && !draft.value.apiKey.trim() && (!editing.value?.hasApiKey || draft.value.clearApiKey)) {
    validation.apiKey = "启用配置前必须设置 API 密钥；移除密钥时须同时禁用配置。";
  }
  errors.value = validation;
  return Object.keys(validation).length === 0;
}

function locateServerError(text: string) {
  const fields = ["clearApiKey", "apiKey", "timeoutSeconds", "maxRetries", "baseUrl", "modelName", "name", "enabled"];
  const field = fields.find(key => new RegExp(`\\b${key}\\b`).test(text));
  if (field) errors.value = { ...errors.value, [field]: text };
}

function isUncertain(failure: unknown) {
  if (!failure || typeof failure !== "object") return true;
  const code = "code" in failure ? failure.code : "";
  return !code || code === "INVALID_RESPONSE" || code === "NETWORK_ERROR"
    || ("retryable" in failure && !!failure.retryable);
}

async function save() {
  if (lock || uncertain.value || outdated.value || disposed) return;
  clearFeedback();
  if (!validateDraft()) {
    failed.value = true;
    message.value = "请修正标记的字段。";
    await nextTick();
    if (!disposed) form.value?.querySelector<HTMLElement>('[aria-invalid="true"]')?.focus();
    return;
  }
  if (!acquire()) return;
  const original = editing.value ? clone(editing.value) : null;
  const payload: ModelConfigInput = { ...clone(draft.value), apiKey: draft.value.apiKey.trim() ? draft.value.apiKey : null };
  try {
    if (original) await updateModelConfig(original.id, { ...payload, expectedRowVersion: original.rowVersion });
    else await createModelConfig(payload);
    if (disposed) return;
    draft.value.apiKey = "";
    if (await refresh()) {
      busy.value = false;
      resetForm();
      message.value = "配置已保存；不会自动调用模型。";
    } else if (!disposed) {
      uncertain.value = true;
      message.value = "配置已提交，但列表读取失败，请重新读取核对，不要重复保存。";
    }
  } catch (failure) {
    if (disposed) return;
    failed.value = true;
    if (isUncertain(failure)) {
      uncertain.value = true;
      message.value = "保存结果尚不确定，请先重新读取核对，避免重复创建。";
    } else {
      message.value = failure instanceof Error ? failure.message : "保存失败。";
      locateServerError(message.value);
    }
  } finally {
    await release();
  }
}

async function remove(item: ModelConfig) {
  if (lock || uncertain.value || disposed) return;
  if (!window.confirm("删除此模型配置及其历史版本？")) return;
  if (editing.value?.id === item.id && !confirmDiscard()) return;
  if (!acquire()) return;
  clearFeedback();
  try {
    await deleteModelConfig(item.id, item.rowVersion);
    if (disposed) return;
    if (editing.value?.id === item.id) resetForm();
    if (await refresh()) message.value = "配置已删除。";
    else if (!disposed) message.value = "删除请求已提交，但列表读取失败，请重新读取核对。";
  } catch (failure) {
    if (!disposed) {
      failed.value = true;
      message.value = failure instanceof Error ? failure.message : "删除结果尚不确定，请重新读取核对。";
    }
  } finally {
    await release();
  }
}

function beforeUnload(event: BeforeUnloadEvent) {
  if (!needsProtection.value && !lock) return;
  event.preventDefault();
  event.returnValue = "";
}

function allowNavigation() {
  if (lock) {
    failed.value = true;
    message.value = "配置操作正在处理中，请等待完成后再离开。";
    void nextTick().then(() => { if (!disposed) feedback.value?.focus(); });
    return false;
  }
  return confirmDiscard();
}

function navigationClick(event: MouseEvent) {
  if (event.defaultPrevented || event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey) return;
  const anchor = event.target instanceof Element ? event.target.closest<HTMLAnchorElement>("a[href]") : null;
  if (!anchor || anchor.hasAttribute("download") || (anchor.target && anchor.target !== "_self")) return;
  if (anchor.classList.contains("skip-link")) return;
  const target = new URL(anchor.href, window.location.href);
  const current = new URL(acceptedUrl);
  if (target.origin !== current.origin || target.pathname !== current.pathname || target.search !== current.search
    || target.hash === current.hash) return;
  if (!allowNavigation()) {
    event.preventDefault();
    event.stopImmediatePropagation();
  } else {
    // Approve only this hash target; the hashchange must not ask a second time.
    approvedHashUrl = target.href;
    queueMicrotask(() => {
      if (event.defaultPrevented && approvedHashUrl === target.href) approvedHashUrl = null;
    });
  }
}

function hashChange(event: HashChangeEvent) {
  const target = window.location.href;
  // Ignore queued stale events rather than exposing a rejected route to the host.
  if (event.newURL !== target) {
    event.stopImmediatePropagation();
    return;
  }
  if (target === acceptedUrl) {
    approvedHashUrl = null;
    return;
  }
  const approved = approvedHashUrl === target;
  approvedHashUrl = null;
  if (!approved && !allowNavigation()) {
    event.stopImmediatePropagation();
    // replaceState emits no hashchange, so cancelling never recurses or loses the draft.
    window.history.replaceState(window.history.state, "", acceptedUrl);
    return;
  }
  acceptedUrl = target;
}

function popState(event: PopStateEvent) {
  // Fragment navigation/traversal emits popstate before hashchange. Window-only
  // hashchange listeners can run in registration order even with capture=true;
  // guard here too, before an already-mounted host hash listener can unmount us.
  const target = window.location.href;
  if (target === acceptedUrl) return;
  const approved = approvedHashUrl === target;
  approvedHashUrl = null;
  if (!approved && !allowNavigation()) {
    event.stopImmediatePropagation();
    window.history.replaceState(window.history.state, "", acceptedUrl);
    return;
  }
  acceptedUrl = target;
}

onMounted(() => {
  window.addEventListener("beforeunload", beforeUnload);
  window.addEventListener("popstate", popState, true);
  window.addEventListener("hashchange", hashChange, true);
  document.addEventListener("click", navigationClick, true);
  if (acquire()) void refresh().finally(release);
});

onBeforeUnmount(() => {
  disposed = true;
  approvedHashUrl = null;
  window.removeEventListener("beforeunload", beforeUnload);
  window.removeEventListener("popstate", popState, true);
  window.removeEventListener("hashchange", hashChange, true);
  document.removeEventListener("click", navigationClick, true);
  draft.value.apiKey = "";
});
</script>

<template>
  <section class="models-shell" :aria-busy="busy">
    <div class="section-banner card">
      <div>
        <h2>OpenAI 兼容模型接入</h2>
        <p>为您的独立账号配置外部大模型端点。密钥使用服务端 AES-256-GCM 加密存储，历史版本与接口响应永不回传明文。</p>
      </div>
      <button type="button" class="btn btn-primary" :disabled="busy || uncertain" @click="openForm(null)">
        新增模型配置
      </button>
    </div>

    <p v-if="loading" role="status" class="loading-box">正在读取配置…</p>
    <template v-else>
      <div v-if="!items.length && !showForm" class="card empty-card">
        <h3>尚未保存模型配置</h3>
        <p>未配置外部模型时，Python AI 服务端仍可使用内置保守证据分析器；接入 OpenAI 兼容模型可提升语义归纳质量。</p>
        <div class="actions">
          <button type="button" class="btn btn-primary" :disabled="busy || uncertain" @click="openForm(null)">立即添加配置</button>
        </div>
      </div>

      <div v-if="items.length" class="card-grid card-grid-2">
        <article v-for="item in items" :key="item.id" class="card model-card" :data-enabled="item.enabled">
          <div class="row">
            <div class="model-card-title">
              <h3>{{ item.name }}</h3>
              <span class="status-pill" :class="item.enabled ? 'status-pill-success' : 'status-pill-neutral'">
                {{ item.enabled ? "已启用" : "已停用" }}
              </span>
            </div>
            <span class="meta">v{{ item.rowVersion }}</span>
          </div>
          <div class="model-card-meta">
            <div><span>模型</span><strong>{{ item.modelName }}</strong></div>
            <div><span>服务地址</span><strong class="mono-text">{{ item.baseUrl }}</strong></div>
          </div>
          <div class="pill-row">
            <span class="status-pill status-pill-neutral">协议：OpenAI 兼容</span>
            <span class="status-pill" :class="item.hasApiKey ? 'status-pill-accent' : 'status-pill-warn'">
              密钥：{{ item.hasApiKey ? "已配置" : "未配置" }}
            </span>
            <span class="status-pill status-pill-neutral">超时 {{ item.timeoutSeconds }}s</span>
            <span class="status-pill status-pill-neutral">重试 {{ item.maxRetries }} 次</span>
          </div>
          <div class="card-footer-actions">
            <button type="button" class="btn btn-secondary btn-sm" :disabled="busy || uncertain" @click="openForm(item)">编辑配置</button>
            <button type="button" class="btn btn-text btn-sm" :disabled="busy || uncertain" @click="remove(item)">删除</button>
          </div>
        </article>
      </div>
    </template>
    <template v-if="!showForm">
      <p v-if="message" ref="feedback" :class="['feedback', { error: failed }]" :role="failed ? 'alert' : 'status'" :tabindex="failed ? 0 : -1">
        {{ message }}
      </p>
      <button v-if="failed" type="button" class="btn btn-secondary" :disabled="busy" @click="reread">重新读取配置</button>
    </template>
      <form v-if="showForm" ref="form" class="card model-form" novalidate :aria-busy="busy" @submit.prevent="save">
        <fieldset class="model-fields" :disabled="busy || uncertain">
          <div class="row">
            <h2>{{ editing ? "编辑模型配置" : "新建模型配置" }}</h2>
            <span class="status-pill status-pill-neutral">协议：OpenAI 兼容</span>
          </div>
          <div class="form-grid">
            <label class="field">
              <span>配置名称</span>
              <input v-model="draft.name" name="name" aria-label="配置名称" required placeholder="例如：DeepSeek 生产模型" maxlength="80" :aria-invalid="errors.name ? true : undefined" :aria-describedby="errors.name ? 'model-name-error' : undefined" @input="clearFieldError('name')" @blur="normalizeField('name')" />
              <p v-if="errors.name" id="model-name-error" class="field-error">{{ errors.name }}</p>
            </label>
            <label class="field">
              <span>模型名称</span>
              <input v-model="draft.modelName" name="modelName" aria-label="模型名称" required placeholder="例如：gpt-4o-mini / deepseek-chat" maxlength="100" :aria-invalid="errors.modelName ? true : undefined" :aria-describedby="errors.modelName ? 'model-model-error' : undefined" @input="clearFieldError('modelName')" @blur="normalizeField('modelName')" />
              <p v-if="errors.modelName" id="model-model-error" class="field-error">{{ errors.modelName }}</p>
            </label>
          </div>
          <label class="field">
            <span>服务地址</span>
            <input v-model="draft.baseUrl" name="baseUrl" aria-label="服务地址" type="url" required placeholder="https://api.example.com/v1" maxlength="500" :aria-invalid="errors.baseUrl ? true : undefined" :aria-describedby="errors.baseUrl ? 'model-url-error' : undefined" @input="clearFieldError('baseUrl')" @blur="normalizeField('baseUrl')" />
            <p v-if="errors.baseUrl" id="model-url-error" class="field-error">{{ errors.baseUrl }}</p>
          </label>
          <label class="field">
            <span>API 密钥{{ editing?.hasApiKey ? "（留空保留）" : "" }}</span>
            <input v-model="draft.apiKey" name="apiKey" :aria-label="editing?.hasApiKey ? 'API 密钥（留空保留）' : 'API 密钥'" type="password" autocomplete="new-password" placeholder="sk-..." maxlength="2048" :aria-invalid="errors.apiKey ? true : undefined" :aria-describedby="errors.apiKey ? 'model-key-error' : undefined" @input="clearFieldError('apiKey'); clearFieldError('clearApiKey')" />
            <p v-if="errors.apiKey" id="model-key-error" class="field-error">{{ errors.apiKey }}</p>
          </label>
          <template v-if="editing?.hasApiKey">
            <label class="check-label">
              <input v-model="draft.clearApiKey" name="clearApiKey" type="checkbox" :aria-invalid="errors.clearApiKey ? true : undefined" :aria-describedby="errors.clearApiKey ? 'model-clear-key-error' : undefined" @change="clearFieldError('clearApiKey'); clearFieldError('apiKey')" />
              移除已保存密钥
            </label>
            <p v-if="errors.clearApiKey" id="model-clear-key-error" class="field-error">{{ errors.clearApiKey }}</p>
          </template>
          <div class="form-grid">
            <label class="field">
              <span>超时（秒）</span>
              <input v-model.number="draft.timeoutSeconds" name="timeoutSeconds" aria-label="超时（秒）" required type="number" min="5" max="120" step="1" :aria-invalid="errors.timeoutSeconds ? true : undefined" :aria-describedby="errors.timeoutSeconds ? 'model-timeout-error' : undefined" @input="clearFieldError('timeoutSeconds')" />
              <p v-if="errors.timeoutSeconds" id="model-timeout-error" class="field-error">{{ errors.timeoutSeconds }}</p>
            </label>
            <label class="field">
              <span>最大重试次数</span>
              <input v-model.number="draft.maxRetries" name="maxRetries" aria-label="最大重试次数" required type="number" min="0" max="3" step="1" :aria-invalid="errors.maxRetries ? true : undefined" :aria-describedby="errors.maxRetries ? 'model-retries-error' : undefined" @input="clearFieldError('maxRetries')" />
              <p v-if="errors.maxRetries" id="model-retries-error" class="field-error">{{ errors.maxRetries }}</p>
            </label>
          </div>
          <label class="check-label">
            <input v-model="draft.enabled" name="enabled" type="checkbox" :aria-invalid="errors.enabled ? true : undefined" :aria-describedby="errors.enabled ? 'model-enabled-error' : undefined" @change="clearFieldError('enabled'); clearFieldError('apiKey')" />
            启用此配置
          </label>
          <p v-if="errors.enabled" id="model-enabled-error" class="field-error">{{ errors.enabled }}</p>
        </fieldset>
        <p v-if="message" ref="feedback" :class="['feedback', { error: failed }]" :role="failed ? 'alert' : 'status'" :tabindex="failed ? 0 : -1">
          {{ message }}
        </p>
        <div class="actions">
          <button type="submit" class="btn btn-primary" :disabled="busy || uncertain || outdated">{{ busy ? "处理中…" : "保存配置" }}</button>
          <button v-if="uncertain || failed" type="button" class="btn btn-secondary" :disabled="busy" @click="reread">重新读取配置</button>
          <button type="button" class="btn btn-secondary" :disabled="busy || uncertain" @click="closeForm">取消</button>
        </div>
      </form>
  </section>
</template>

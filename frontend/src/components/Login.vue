<script setup lang="ts">
import { nextTick, onBeforeUnmount, ref } from "vue";
import type { User } from "../auth";
import { login, register } from "../auth";
import { validateCredentials } from "../validation";
import logo from "../../../design/assets/logo.svg";

const emit = defineEmits<{ login: [user: User] }>();
const username = ref("");
const password = ref("");
const creating = ref(false);
const error = ref("");
const busy = ref(false);
const errors = ref<Record<string, string>>({});
const form = ref<HTMLFormElement | null>(null);
const feedback = ref<HTMLParagraphElement | null>(null);
let lock = false;
let disposed = false;

function clearError(field: string) {
  errors.value = { ...errors.value, [field]: "" };
  error.value = "";
}

function toggleCreating() {
  if (lock) return;
  creating.value = !creating.value;
  error.value = "";
  errors.value = {};
}

async function submit() {
  if (lock) return;
  errors.value = validateCredentials(username.value, password.value);
  error.value = "";
  if (Object.keys(errors.value).length) {
    await nextTick();
    if (!disposed) form.value?.querySelector<HTMLElement>('[aria-invalid="true"]')?.focus();
    return;
  }
  lock = true;
  busy.value = true;
  const credentials = { username: username.value, password: password.value, creating: creating.value };
  try {
    if (credentials.creating) await register(credentials.username, credentials.password);
    if (disposed) return;
    const user = await login(credentials.username, credentials.password);
    if (!disposed) {
      password.value = "";
      emit("login", user);
    }
  } catch (failure) {
    if (!disposed) error.value = failure instanceof Error ? failure.message : "登录失败。";
  } finally {
    lock = false;
    busy.value = false;
    await nextTick();
    if (!disposed && error.value) feedback.value?.focus();
  }
}

onBeforeUnmount(() => {
  disposed = true;
  password.value = "";
});
</script>

<template>
  <div class="login-viewport">
    <main class="login-shell">
      <section class="login-showcase" aria-hidden="true">
        <img :src="logo" alt="CareerPilot" width="180" />
        <p class="showcase-tagline">简历驱动的个人能力画像与职业方向探索系统</p>
        <ul class="showcase-points">
          <li><strong>结构化简历与版本管理</strong><span>支持文本型 PDF 导入核对、多风格 A4 排版预览与不可变版本追踪</span></li>
          <li><strong>可追溯证据能力画像</strong><span>每一条能力判断绑定真实简历片段，支持逐条认可、纠正与保留未知</span></li>
          <li><strong>可解释职业方向探索</strong><span>结合确认画像与显式个人偏好，拒绝虚假适配分与盲目定论</span></li>
        </ul>
      </section>
      <section class="login-card">
        <div class="login-card-mobile-brand"><img :src="logo" alt="CareerPilot" width="150" /></div>
        <span class="status-pill status-pill-accent">{{ creating ? "新用户注册" : "欢迎回来" }}</span>
        <h1>{{ creating ? "创建账号" : "登录 CareerPilot" }}</h1>
        <p class="login-lead">{{ creating ? "创建独立工作区，资料按账户严格隔离并持久化至 PostgreSQL。" : "使用您的账号登录，继续简历编辑、画像核对与方向探索。" }}</p>
        <form ref="form" novalidate :aria-busy="busy" @submit.prevent="submit">
          <div class="field">
            <label for="login-username">用户名</label>
            <input
              id="login-username"
              v-model="username"
              placeholder="3–40 位字母、数字、下划线或连字符"
              autocomplete="username"
              autocapitalize="none"
              :spellcheck="false"
              minlength="3"
              maxlength="40"
              required
              :disabled="busy"
              :aria-invalid="errors.username ? true : undefined"
              :aria-describedby="errors.username ? 'username-error' : undefined"
              @input="clearError('username')"
            />
            <p v-if="errors.username" id="username-error" class="field-error">{{ errors.username }}</p>
          </div>
          <div class="field">
            <label for="login-password">密码</label>
            <input
              id="login-password"
              v-model="password"
              type="password"
              placeholder="至少 10 位字符"
              :autocomplete="creating ? 'new-password' : 'current-password'"
              minlength="10"
              maxlength="72"
              required
              :disabled="busy"
              :aria-invalid="errors.password ? true : undefined"
              :aria-describedby="errors.password ? 'password-error' : undefined"
              @input="clearError('password')"
            />
            <p v-if="errors.password" id="password-error" class="field-error">{{ errors.password }}</p>
          </div>
          <p v-if="creating" class="input-note">用户名 3–40 位字母、数字、下划线或连字符；密码至少 10 位，最多 72 字节。</p>
          <p v-if="error" ref="feedback" class="feedback error" role="alert" tabindex="-1">{{ error }}</p>
          <div class="actions login-actions">
            <button type="submit" class="btn btn-primary" :disabled="busy">
              {{ busy ? "提交中…" : creating ? "创建并登录" : "登录" }}
            </button>
            <button type="button" class="btn btn-text" :disabled="busy" @click="toggleCreating">
              {{ creating ? "已有账号？去登录" : "没有账号？创建账号" }}
            </button>
          </div>
        </form>
      </section>
    </main>
  </div>
</template>

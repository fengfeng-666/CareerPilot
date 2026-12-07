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
  // Acquire synchronously, before either registration or login can yield.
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
  <main class="login-page">
    <img :src="logo" alt="CareerPilot" width="174" />
    <h1>{{ creating ? "创建账号" : "登录" }}</h1>
    <form ref="form" novalidate :aria-busy="busy" @submit.prevent="submit">
      <div class="field">
        <label for="login-username">用户名</label>
        <input
          id="login-username"
          v-model="username"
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
      <div class="actions">
        <button type="submit" class="btn btn-primary" :disabled="busy">
          {{ busy ? "提交中…" : creating ? "创建并登录" : "登录" }}
        </button>
        <button type="button" class="btn btn-text" :disabled="busy" @click="toggleCreating">
          {{ creating ? "已有账号" : "创建账号" }}
        </button>
      </div>
    </form>
  </main>
</template>

<script setup lang="ts">
import { computed, nextTick, onMounted, onUnmounted, provide, ref } from "vue";
import type { Component } from "vue";
import logo from "../../design/assets/logo.svg";
import mark from "../../design/assets/logo-mark.svg";
import Login from "./components/Login.vue";
import { useApp } from "./store";
import { careerPilotKey, useCareerPilot } from "./composables/useCareerPilot";
import { titles, useRoute } from "./composables/useRoute";
import type { Route } from "./composables/useRoute";
import HomePage from "./pages/HomePage.vue";
import ResumePage from "./pages/ResumePage.vue";
import ImportPage from "./pages/ImportPage.vue";
import TaskPage from "./pages/TaskPage.vue";
import ProfilePage from "./pages/ProfilePage.vue";
import DirectionsPage from "./pages/DirectionsPage.vue";
import PrivacyPage from "./pages/PrivacyPage.vue";
import ModelsPage from "./pages/ModelsPage.vue";
import AppDialogs from "./pages/AppDialogs.vue";

const route = useRoute();
// The store is created once, in App setup. Pages share only this app's business context.
const app = useApp();
const context = useCareerPilot(app, route);
provide(careerPilotKey, context);
const { mode, user, loading, loadError, busy, localOperation, message, failed, refresh, signIn } = context;
const collapsed = ref(false);
const activeKey = computed(() => route.value === "import" ? "resume" : route.value === "task" ? "profile" : route.value);
const pages: Record<Route, Component> = {
  home: HomePage, resume: ResumePage, import: ImportPage, task: TaskPage,
  profile: ProfilePage, directions: DirectionsPage, privacy: PrivacyPage, models: ModelsPage,
};
const primaryNav = [
  { key: "home", label: "总览", mobileLabel: "总览", path: "M3 10 12 3l9 7M5 9v12h5v-7h4v7h5V9" },
  { key: "resume", label: "我的简历", mobileLabel: "简历", path: "M14 3H5v18h14V8l-5-5Zm0 0v5h5M8 12h8M8 16h8" },
  { key: "profile", label: "能力画像", mobileLabel: "画像", path: "M16 7a4 4 0 1 1-8 0 4 4 0 0 1 8 0ZM4 21v-2a8 8 0 0 1 16 0v2M16 13l2 2 3-3" },
  { key: "directions", label: "方向探索", mobileLabel: "方向", path: "M21 12a9 9 0 1 1-18 0 9 9 0 0 1 18 0ZM16 8l-3 5-5 3 3-5 5-3Z" },
] as const;
const utilityNav = [
  { key: "models", label: "模型配置", path: "M4 6h16M4 12h16M4 18h16M8 3v6M16 9v6M10 15v6" },
  { key: "privacy", label: "资料与隐私", path: "M12 3 4 6v6c0 5 8 9 8 9s8-4 8-9V6l-8-3ZM9 12l2 2 4-4" },
] as const;
function focusMain() { document.getElementById("main")?.focus(); }
let favicon: HTMLLinkElement | null = null;
onMounted(async () => {
  favicon = document.createElement("link");
  favicon.rel = "icon"; favicon.href = mark; favicon.type = "image/svg+xml";
  document.head.appendChild(favicon);
  await nextTick(); focusMain();
});
onUnmounted(() => favicon?.remove());
</script>

<template>
  <div class="app-layout" :data-collapsed="collapsed">
    <main v-if="mode === 'api' && user === undefined"><p role="status">正在检查会话…</p></main>
    <Login v-else-if="mode === 'api' && !user" @login="signIn" />
    <template v-else>
      <a class="skip-link" href="#main" @click.prevent="focusMain">跳到主要内容</a>
      <aside class="sidebar" aria-label="应用侧栏">
        <a class="brand" href="#home" title="CareerPilot · 总览" aria-label="CareerPilot · 总览">
          <img class="brand-logo" :src="logo" alt="" aria-hidden="true" />
          <img class="brand-mark" :src="mark" alt="" aria-hidden="true" />
        </a>
        <button type="button" class="btn btn-text sidebar-toggle" :aria-expanded="!collapsed"
          aria-controls="sidebar-navigation sidebar-utilities" :title="collapsed ? '展开侧栏' : '折叠侧栏'"
          :aria-label="collapsed ? '展开侧栏' : '折叠侧栏'" @click="collapsed = !collapsed">
          <svg class="nav-icon" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor"
            stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" focusable="false">
            <path d="M3 4h18v16H3V4ZM9 4v16" /><path class="sidebar-chevron" d="m16 9-3 3 3 3" />
          </svg>
          <span class="nav-label" :hidden="collapsed">折叠侧栏</span>
        </button>
        <nav id="sidebar-navigation" aria-label="主导航" class="main-nav">
          <a v-for="item in primaryNav" :key="item.key" :href="`#${item.key}`" :title="item.label"
            :aria-label="item.label" :aria-current="activeKey === item.key ? 'page' : undefined">
            <svg class="nav-icon" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor"
              stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" focusable="false"><path :d="item.path" /></svg>
            <span class="nav-label" :aria-hidden="collapsed">{{ item.label }}</span>
          </a>
        </nav>
        <div id="sidebar-utilities" class="sidebar-utilities">
          <a v-for="item in utilityNav" :key="item.key" :href="`#${item.key}`" :class="{ 'privacy-link': item.key === 'privacy' }"
            :title="item.label" :aria-label="item.label" :aria-current="route === item.key ? 'page' : undefined">
            <svg class="nav-icon" width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor"
              stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" focusable="false"><path :d="item.path" /></svg>
            <span class="nav-label" :aria-hidden="collapsed">{{ item.label }}</span>
          </a>
        </div>
      </aside>
      <div class="app-shell">
        <header class="topbar">
          <a class="mobile-brand" href="#home" title="CareerPilot · 总览"><img :src="logo" alt="CareerPilot" /></a>
          <span v-if="mode === 'demo'" class="mode-label">演示模式 · 内存数据 · 非真实 AI</span>
          <div class="mobile-privacy">
            <a v-for="item in utilityNav" :key="item.key" :href="`#${item.key}`" :title="item.label" :aria-current="route === item.key ? 'page' : undefined">
              <svg class="nav-icon" width="16" height="16" viewBox="0 0 24 24" fill="none" stroke="currentColor"
                stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" focusable="false"><path :d="item.path" /></svg>
              <span class="nav-label">{{ item.label }}</span>
            </a>
          </div>
        </header>
        <main id="main" :class="{ 'resume-page': route === 'resume' }" tabindex="-1">
          <header v-if="route !== 'resume' || loading || loadError" class="page-header"><h1>{{ titles[route] }}</h1></header>
          <p v-if="localOperation === 'notice'" class="feedback" role="status">正在读取分析告知…</p>
          <p v-if="loading" role="status">正在读取…</p>
          <template v-if="loadError">
            <p class="feedback error" role="alert">{{ loadError }}</p>
            <button type="button" class="btn btn-primary" :disabled="busy" @click="refresh">重新读取</button>
          </template>
          <div v-if="!loading" v-show="!loadError || route === 'models'" :key="route" class="page-view">
            <p v-if="route !== 'resume' && message" class="feedback" :class="{ error: failed }" :role="failed ? 'alert' : 'status'">{{ message }}</p>
            <component :is="pages[route]" />
          </div>
        </main>
      </div>
      <nav aria-label="移动导航" class="mobile-nav">
        <a v-for="item in primaryNav" :key="item.key" :href="`#${item.key}`" :title="item.label" :aria-current="activeKey === item.key ? 'page' : undefined">
          <svg class="nav-icon" width="18" height="18" viewBox="0 0 24 24" fill="none" stroke="currentColor"
            stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true" focusable="false"><path :d="item.path" /></svg>
          <span class="nav-label">{{ item.mobileLabel }}</span>
        </a>
      </nav>
      <AppDialogs />
    </template>
  </div>
</template>

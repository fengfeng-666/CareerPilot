<script setup lang="ts">
import ModelSettings from "../components/ModelSettings.vue";
import { useCareerPilotContext } from "../composables/useCareerPilot";
const { mode } = useCareerPilotContext();
</script>

<template>
  <ModelSettings v-if="mode === 'api'" />
  <div v-else class="card empty-card">
    <span class="status-pill status-pill-neutral">演示模式提示</span>
    <h2>模型配置需要后端服务</h2>
    <p>模型配置需要后端服务，请切换 API 模式。在 API 模式下，您可以为独立账号安全配置 OpenAI 兼容模型（服务端 AES-256-GCM 加密存储并受域名白名单保护）。</p>
  </div>
</template>

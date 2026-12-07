<script setup lang="ts">
import ModelSettings from "../components/ModelSettings.vue";
import { useCareerPilotContext } from "../composables/useCareerPilot";
const { mode } = useCareerPilotContext();
</script>

<template>
  <ModelSettings v-if="mode === 'api'" />
  <p v-else>模型配置需要后端服务，请切换 API 模式。</p>
</template>

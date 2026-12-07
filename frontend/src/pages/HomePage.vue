<script setup lang="ts">
import { statusNames, useCareerPilotContext } from "../composables/useCareerPilot";
const { task, taskVersion, version, busy, nextRoute, navigate, beginAnalysis } = useCareerPilotContext();
</script>

<template>
  <section v-if="task" class="current-task">
    <div><strong>简历 v{{ taskVersion ?? "—" }}</strong><p>{{ task.isStale ? "输入已过期" : statusNames[task.status] }}</p></div>
    <button type="button" class="btn btn-primary" :disabled="busy" @click="task.isStale ? beginAnalysis() : navigate(nextRoute)">
      {{ task.isStale ? "重新分析" : "继续" }}
    </button>
  </section>
  <div class="actions">
    <button type="button" class="btn" :class="!task ? 'btn-primary' : 'btn-secondary'" :disabled="busy" @click="navigate('import')">导入简历</button>
    <button type="button" class="btn btn-secondary" :disabled="busy" @click="navigate('resume')">{{ version ? "编辑简历" : "制作简历" }}</button>
  </div>
</template>

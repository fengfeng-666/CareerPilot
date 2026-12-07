<script setup lang="ts">
import { statusNames, useCareerPilotContext } from "../composables/useCareerPilot";
const {
  workspace, task, taskVersion, version, busy, pending, answers, navigate, beginAnalysis, submitAnswers, taskAction,
} = useCareerPilotContext();
</script>

<template>
  <div v-if="!version" class="empty-state">
    <p>请先保存简历。</p>
    <button type="button" class="btn btn-primary" :disabled="busy" @click="navigate('resume')">填写简历</button>
  </div>
  <button v-else-if="!task" type="button" class="btn btn-primary" :disabled="busy" @click="beginAnalysis">开始分析</button>
  <template v-else>
    <p class="meta" role="status">简历 v{{ taskVersion }} · {{ statusNames[task.status] }}</p>
    <template v-if="task.isStale">
      <div class="empty-state">
        <p>输入已过期。</p>
        <button type="button" class="btn btn-primary" :disabled="busy" @click="navigate('resume')">查看当前简历</button>
      </div>
      <button type="button" class="btn btn-primary" :disabled="busy" @click="beginAnalysis">重新分析</button>
    </template>
    <form v-else-if="task.status === 'WAITING_INPUT' && workspace.clarification" @submit.prevent="submitAnswers(false)">
      <label v-for="question in workspace.clarification.questions" :key="question.id" class="field">
        <span>{{ question.target }}</span><textarea v-model="answers[question.id]" :disabled="busy" maxlength="4000" /><small>{{ question.reason }}</small>
      </label>
      <div class="actions">
        <button type="submit" class="btn btn-primary" :disabled="busy">{{ busy ? "提交中…" : "提交并继续" }}</button>
        <button type="button" class="btn btn-secondary" :disabled="busy" @click="submitAnswers(true)">保留未知</button>
      </div>
    </form>
    <button v-else-if="task.status === 'WAITING_CONFIRMATION'" type="button" class="btn btn-primary" :disabled="busy" @click="navigate('profile')">查看画像草稿</button>
    <button v-else-if="task.status === 'SUCCEEDED'" type="button" class="btn btn-primary" :disabled="busy" @click="navigate('directions')">查看方向建议</button>
    <template v-else-if="task.status === 'FAILED'">
      <p role="alert" class="feedback error">{{ task.safeMessage ?? "分析失败，未保存结果。" }}</p>
      <button type="button" class="btn btn-primary" :disabled="busy" @click="taskAction('retry')">重试</button>
    </template>
    <button v-else-if="task.status === 'CANCELLED'" type="button" class="btn btn-primary" :disabled="busy" @click="beginAnalysis">重新分析</button>
    <p v-else role="status">正在处理…</p>
    <div v-if="pending && !task.isStale" class="actions">
      <button type="button" class="btn btn-secondary" :disabled="busy" @click="taskAction('cancel')">取消任务</button>
    </div>
  </template>
</template>

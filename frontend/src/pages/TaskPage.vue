<script setup lang="ts">
import { computed } from "vue";
import { statusNames, useCareerPilotContext } from "../composables/useCareerPilot";
const {
  workspace, task, taskVersion, version, busy, pending, answers, navigate, beginAnalysis, submitAnswers, taskAction,
} = useCareerPilotContext();

const pipelineSteps = computed(() => {
  const status = task.value?.status;
  const step = task.value?.step ?? "";
  const isWaitingInput = status === "WAITING_INPUT";
  const isWaitingConfirm = status === "WAITING_CONFIRMATION";
  const isDone = status === "SUCCEEDED";
  const isDirStage = step === "LOAD_CATALOG" || step === "BUILD_DIRECTIONS" || step === "COMPLETE";
  return [
    { label: "证据读取与缺项检查", state: isWaitingInput || isWaitingConfirm || isDone || isDirStage ? "done" : status === "RUNNING" ? "current" : "pending" },
    { label: "补充澄清", state: isWaitingConfirm || isDone || isDirStage ? "done" : isWaitingInput ? "current" : "pending" },
    { label: "画像草稿与用户确认", state: isDone || isDirStage ? "done" : isWaitingConfirm ? "current" : "pending" },
    { label: "方向目录匹配与生成", state: isDone ? "done" : isDirStage && status === "RUNNING" ? "current" : "pending" },
  ];
});
</script>

<template>
  <div class="page-stack">
    <div v-if="!version" class="card empty-card">
      <span class="status-pill status-pill-neutral">前置条件</span>
      <h2>请先保存一份简历</h2>
      <p>请先保存简历。系统需要基于已保存的不可变简历版本执行证据整理与职业方向分析。</p>
      <div class="actions">
        <button type="button" class="btn btn-primary" :disabled="busy" @click="navigate('resume')">填写简历</button>
        <button type="button" class="btn btn-secondary" :disabled="busy" @click="navigate('import')">导入 PDF</button>
      </div>
    </div>

    <div v-else-if="!task" class="card empty-card">
      <span class="status-pill status-pill-accent">简历 v{{ version.versionNo }} 已就绪</span>
      <h2>发起能力画像与方向分析</h2>
      <p>分析任务将读取已保存的简历证据（自动剥离联系方式），在关键信息不足时邀请您澄清，并生成可追溯的能力画像草稿。</p>
      <div class="actions">
        <button type="button" class="btn btn-primary" :disabled="busy" @click="beginAnalysis">开始分析</button>
        <button type="button" class="btn btn-secondary" :disabled="busy" @click="navigate('resume')">检查简历内容</button>
      </div>
    </div>

    <template v-else>
      <!-- Pipeline header card -->
      <section class="card task-overview-card">
        <div class="row">
          <div class="task-overview-head">
            <span class="status-pill" :class="task.isStale ? 'status-pill-danger' : task.status === 'SUCCEEDED' ? 'status-pill-success' : task.status === 'FAILED' ? 'status-pill-danger' : 'status-pill-accent'">
              {{ task.isStale ? "输入已过期" : statusNames[task.status] }}
            </span>
            <p class="meta" role="status">简历 v{{ taskVersion }} · {{ statusNames[task.status] }}</p>
          </div>
          <span class="meta mono-text">阶段：{{ task.step }}</span>
        </div>

        <ol class="step-strip step-strip-4" aria-label="分析任务执行阶段">
          <li v-for="(s, idx) in pipelineSteps" :key="s.label" :data-state="s.state">
            <span class="step-dot">{{ idx + 1 }}</span>
            <div><strong>{{ s.label }}</strong></div>
          </li>
        </ol>
      </section>

      <template v-if="task.isStale">
        <div class="card empty-card">
          <span class="status-pill status-pill-danger">版本已变更</span>
          <h2>输入已过期</h2>
          <p>您已更新并保存了新的简历版本，当前任务绑定的旧版本不能继续推进。</p>
          <div class="actions">
            <button type="button" class="btn btn-primary" :disabled="busy" @click="beginAnalysis">重新分析</button>
            <button type="button" class="btn btn-secondary" :disabled="busy" @click="navigate('resume')">查看当前简历</button>
          </div>
        </div>
      </template>

      <form v-else-if="task.status === 'WAITING_INPUT' && workspace.clarification" class="card clarification-card" @submit.prevent="submitAnswers(false)">
        <div class="card-header">
          <div>
            <h2>补充关键信息</h2>
            <p class="meta">以下问题仅用于消除画像判断中的关键歧义；回答不会直接改写您的原始简历，您也可以选择“保留未知”。</p>
          </div>
          <span class="status-pill status-pill-warn">{{ workspace.clarification.questions.length }} 个待澄清问题</span>
        </div>

        <div v-for="(question, idx) in workspace.clarification.questions" :key="question.id" class="clarification-item">
          <label class="field">
            <span class="question-title"><em class="question-index">Q{{ idx + 1 }}</em> {{ question.target }}</span>
            <textarea v-model="answers[question.id]" :disabled="busy" maxlength="4000" placeholder="请输入补充说明，或点击下方“保留未知”跳过…" />
            <small class="question-reason">为什么需要了解：{{ question.reason }}</small>
          </label>
        </div>

        <div class="actions">
          <button type="submit" class="btn btn-primary" :disabled="busy">{{ busy ? "提交中…" : "提交并继续" }}</button>
          <button type="button" class="btn btn-secondary" :disabled="busy" @click="submitAnswers(true)">保留未知</button>
        </div>
      </form>

      <div v-else-if="task.status === 'WAITING_CONFIRMATION'" class="card action-callout-card">
        <div>
          <span class="status-pill status-pill-accent">等待人工核对</span>
          <h2>能力画像草稿已生成</h2>
          <p>请前往“能力画像”页面逐条核对证据来源，认可或纠正模型结论并补充个人偏好，确认后将自动进入职业方向匹配。</p>
        </div>
        <button type="button" class="btn btn-primary" :disabled="busy" @click="navigate('profile')">查看画像草稿</button>
      </div>

      <div v-else-if="task.status === 'SUCCEEDED'" class="card action-callout-card">
        <div>
          <span class="status-pill status-pill-success">全部步骤完成</span>
          <h2>职业方向建议已就绪</h2>
          <p>系统已结合您的已确认画像与方向目录快照生成候选参考，请前往查看支持依据、能力缺口并记录您的选择。</p>
        </div>
        <button type="button" class="btn btn-primary" :disabled="busy" @click="navigate('directions')">查看方向建议</button>
      </div>

      <div v-else-if="task.status === 'FAILED'" class="card empty-card">
        <p role="alert" class="feedback error">{{ task.safeMessage ?? "分析失败，未保存结果。" }}</p>
        <div class="actions">
          <button type="button" class="btn btn-primary" :disabled="busy" @click="taskAction('retry')">重试</button>
        </div>
      </div>

      <div v-else-if="task.status === 'CANCELLED'" class="card empty-card">
        <span class="status-pill status-pill-neutral">任务已取消</span>
        <h2>任务已终止</h2>
        <p>您可以随时基于当前已保存的简历版本重新发起分析。</p>
        <div class="actions">
          <button type="button" class="btn btn-primary" :disabled="busy" @click="beginAnalysis">重新分析</button>
        </div>
      </div>

      <div v-else class="card status-card" role="status">
        <div class="pulse-dot" aria-hidden="true"></div>
        <div>
          <h3>正在处理…</h3>
          <p class="meta">工作流正在受控读取证据并与 AI 模型服务交互，状态将自动刷新。</p>
        </div>
      </div>

      <div v-if="pending && !task.isStale" class="actions">
        <button type="button" class="btn btn-secondary" :disabled="busy" @click="taskAction('cancel')">取消任务</button>
      </div>
    </template>
  </div>
</template>

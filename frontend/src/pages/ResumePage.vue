<script setup lang="ts">
import ResumeWorkspace from "../components/ResumeWorkspace.vue";
import { useCareerPilotContext } from "../composables/useCareerPilot";
const {
  mode, workspace, version, draft, dirty, draftBase, errors, validationAttempt, busy,
  message, failed, updateDraft, save, showModal, beginAnalysis,
} = useCareerPilotContext();
</script>

<template>
  <ResumeWorkspace
    :content="draft" :errors="errors" :validation-attempt="validationAttempt" :busy="busy"
    :dirty="dirty" :version="version?.versionNo" :has-versions="workspace.versions.length > 0" :has-analyze="!!version"
    @change="updateDraft" @save="save" @versions="showModal({ type: 'versions' })" @analyze="beginAnalysis"
  >
    <template #feedback>
      <p v-if="mode === 'demo' && !version" class="input-note">仅填写合成资料，刷新后清除。</p>
      <p v-if="dirty && version?.versionNo !== draftBase" class="feedback error" role="alert">
        服务器已有新版本，当前草稿保留；请查看版本记录后重新核对。
      </p>
      <p v-if="message" class="feedback" :class="{ error: failed }" :role="failed ? 'alert' : 'status'">{{ message }}</p>
    </template>
  </ResumeWorkspace>
</template>

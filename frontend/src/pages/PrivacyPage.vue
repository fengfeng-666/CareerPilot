<script setup lang="ts">
import { useCareerPilotContext } from "../composables/useCareerPilot";
const { workspace, mode, user, version, profile, busy, localOperation, signOut, showModal } = useCareerPilotContext();
</script>

<template>
  <div v-if="mode === 'api' && user" class="row account-row">
    <span class="meta">{{ user.username }}</span>
    <button type="button" class="btn btn-secondary" :disabled="busy" @click="signOut">{{ localOperation === "logout" ? "退出中…" : "退出登录" }}</button>
  </div>
  <p v-if="mode === 'demo'" class="input-note">当前为内存演示，刷新后清除。</p>
  <dl class="data-list">
    <div><dt>简历</dt><dd>{{ version ? `v${version.versionNo}` : "未保存" }}</dd></div>
    <div><dt>画像</dt><dd>{{ profile ? profile.status === "CONFIRMED" ? "已确认" : "待确认" : "暂无" }}</dd></div>
    <div><dt>方向选择</dt><dd>{{ workspace.selection ? "已记录" : "未保存" }}</dd></div>
  </dl>
  <p v-if="workspace.deletion" role="status">{{ workspace.deletion.status === "COMPLETED" ? "清理已完成。" : workspace.deletion.status === "FAILED" ? workspace.deletion.safeMessage ?? "清理失败，请稍后重试。" : "正在清理…" }}</p>
  <button v-if="workspace.resume || workspace.import" type="button" class="btn btn-secondary" :disabled="busy" @click="showModal({ type: 'delete' })">删除资料</button>
</template>

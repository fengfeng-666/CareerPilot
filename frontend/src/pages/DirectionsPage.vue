<script setup lang="ts">
import { useCareerPilotContext } from "../composables/useCareerPilot";
const {
  workspace, profile, profileDirty, directionStale, selection, currentSelection, busy,
  navigate, showModal, toggleDirection, choose,
} = useCareerPilotContext();
function toggle(id: string, event: Event) { toggleDirection(id, (event.target as HTMLInputElement).checked); }
</script>

<template>
  <div v-if="profileDirty" class="empty-state">
    <p>有未保存的画像修订，请先核对。</p>
    <button type="button" class="btn btn-primary" :disabled="busy" @click="navigate('profile')">查看画像</button>
  </div>
  <div v-else-if="!profile || profile.status !== 'CONFIRMED'" class="empty-state">
    <p>请先确认画像。</p>
    <button type="button" class="btn btn-primary" :disabled="busy" @click="navigate(profile ? 'profile' : 'task')">{{ profile ? "查看画像" : "查看分析进度" }}</button>
  </div>
  <div v-else-if="!workspace.recommendation || !workspace.catalog" class="empty-state">
    <p>方向建议尚未生成。</p>
    <button type="button" class="btn btn-primary" :disabled="busy" @click="navigate('task')">查看分析进度</button>
  </div>
  <template v-else>
    <p class="input-note">{{ workspace.recommendation.disclaimer }}</p>
    <p v-if="directionStale" class="feedback error">结果已过期，不能保存当前选择。</p>
    <p v-if="workspace.recommendation.emptyReason">{{ workspace.recommendation.emptyReason }}</p>
    <section class="direction-list">
      <article v-for="entry in workspace.catalog.entries" :key="entry.directionId" class="direction-row" :data-selected="selection.includes(entry.directionId)">
        <div class="row">
          <h2>{{ entry.name }}</h2>
          <span class="meta">{{ workspace.recommendation.candidates.some(candidate => candidate.directionId === entry.directionId) ? "候选" : "目录方向" }} · {{ entry.referenceStatus === "NEEDS_VERIFICATION" ? "参考待验证" : "有参考来源" }}</span>
        </div>
        <p>{{ entry.description }}</p>
        <div class="actions">
          <button type="button" class="btn btn-text" @click="showModal({ type: 'direction', entry })">依据与未知项</button>
          <label class="check-label"><input type="checkbox" :checked="selection.includes(entry.directionId)" :disabled="directionStale || busy" @change="toggle(entry.directionId, $event)" />感兴趣</label>
        </div>
      </article>
    </section>
    <p v-if="currentSelection" role="status" class="meta">
      已保存：{{ currentSelection.decision === "DEFERRED" ? "暂不选择" : currentSelection.decision === "DECLINED" ? "拒绝推荐" : currentSelection.selectedDirectionIds.map(id => workspace.catalog?.entries.find(entry => entry.directionId === id)?.name).join("、") }}
    </p>
    <div v-if="!directionStale" class="selection-actions">
      <span>已选择 {{ selection.length }} 个方向</span>
      <div class="actions">
        <button type="button" class="btn btn-secondary" :disabled="busy" @click="choose('DEFERRED')">暂不选择</button>
        <button type="button" class="btn btn-secondary" :disabled="busy" @click="choose('DECLINED')">拒绝推荐</button>
        <button type="button" class="btn btn-primary" :disabled="busy" @click="choose('SELECTED')">保存选择</button>
      </div>
    </div>
  </template>
</template>

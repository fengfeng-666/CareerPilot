<script setup lang="ts">
import { computed } from "vue";
import { useCareerPilotContext } from "../composables/useCareerPilot";
const {
  workspace, profile, profileDirty, directionStale, selection, currentSelection, busy,
  navigate, showModal, toggleDirection, choose,
} = useCareerPilotContext();
function toggle(id: string, event: Event) { toggleDirection(id, (event.target as HTMLInputElement).checked); }

const candidateMap = computed(() => {
  const map = new Map<string, NonNullable<typeof workspace.value.recommendation>["candidates"][number]>();
  for (const cand of workspace.value.recommendation?.candidates ?? []) {
    map.set(cand.directionId, cand);
  }
  return map;
});
</script>

<template>
  <div v-if="profileDirty" class="card empty-card">
    <span class="status-pill status-pill-warn">待保存修订</span>
    <h2>有未保存的画像修订</h2>
    <p>有未保存的画像修订，请先核对并保存后再探索职业方向。</p>
    <div class="actions">
      <button type="button" class="btn btn-primary" :disabled="busy" @click="navigate('profile')">查看画像</button>
    </div>
  </div>
  <div v-else-if="!profile || profile.status !== 'CONFIRMED'" class="card empty-card">
    <span class="status-pill status-pill-neutral">前置步骤</span>
    <h2>请先确认能力画像</h2>
    <p>请先确认画像。职业方向建议必须基于您明确认可的能力画像生成。</p>
    <div class="actions">
      <button type="button" class="btn btn-primary" :disabled="busy" @click="navigate(profile ? 'profile' : 'task')">{{ profile ? "查看画像" : "查看分析进度" }}</button>
    </div>
  </div>
  <div v-else-if="!workspace.recommendation || !workspace.catalog" class="card empty-card">
    <span class="status-pill status-pill-neutral">等待生成</span>
    <h2>方向建议尚未生成</h2>
    <p>方向建议尚未生成。可前往分析任务查看实时执行进度。</p>
    <div class="actions">
      <button type="button" class="btn btn-primary" :disabled="busy" @click="navigate('task')">查看分析进度</button>
    </div>
  </div>

  <div v-else class="page-stack">
    <section class="card disclaimer-banner">
      <div>
        <span class="status-pill status-pill-accent">探索参考 · 非录用保证</span>
        <p class="input-note">{{ workspace.recommendation.disclaimer }}</p>
      </div>
      <div class="summary-counters">
        <div class="counter-chip" data-tone="success">
          <strong>{{ workspace.recommendation.candidates.length }}</strong><span>推荐候选</span>
        </div>
        <div class="counter-chip" data-tone="neutral">
          <strong>{{ workspace.catalog.entries.length }}</strong><span>目录总数</span>
        </div>
      </div>
    </section>

    <p v-if="directionStale" class="feedback error">结果已过期，不能保存当前选择。</p>
    <div v-if="workspace.recommendation.emptyReason" class="card empty-reason-card">
      <strong>零候选说明</strong>
      <p>{{ workspace.recommendation.emptyReason }}</p>
    </div>

    <section class="direction-grid">
      <article
        v-for="entry in workspace.catalog.entries"
        :key="entry.directionId"
        class="card direction-card direction-row"
        :data-selected="selection.includes(entry.directionId)"
        :data-candidate="candidateMap.has(entry.directionId)"
      >
        <div class="direction-card-head">
          <div class="pill-row">
            <span class="status-pill" :class="candidateMap.has(entry.directionId) ? 'status-pill-success' : 'status-pill-neutral'">
              {{ candidateMap.has(entry.directionId) ? "证据推荐候选" : "目录参考方向" }}
            </span>
            <span class="status-pill" :class="entry.referenceStatus === 'NEEDS_VERIFICATION' ? 'status-pill-warn' : 'status-pill-accent'">
              {{ entry.referenceStatus === "NEEDS_VERIFICATION" ? "参考待验证" : "有参考来源" }}
            </span>
          </div>
          <span class="meta">v{{ entry.version }}</span>
        </div>

        <h2 class="direction-title">{{ entry.name }}</h2>
        <p class="direction-desc">{{ entry.description }}</p>

        <div v-if="candidateMap.get(entry.directionId)?.supportingReasons.length" class="direction-detail-block">
          <span class="detail-label">支持依据摘要</span>
          <ul>
            <li v-for="(r, idx) in candidateMap.get(entry.directionId)!.supportingReasons.slice(0, 2)" :key="idx">{{ r.text }}</li>
          </ul>
        </div>

        <div v-if="entry.requirements.length" class="direction-detail-block">
          <span class="detail-label">核心要求与待补缺口</span>
          <div class="pill-row">
            <span v-for="(req, idx) in entry.requirements.slice(0, 3)" :key="idx" class="req-tag">{{ req }}</span>
          </div>
        </div>

        <div class="direction-card-footer">
          <button type="button" class="btn btn-text btn-sm" @click="showModal({ type: 'direction', entry })">查看完整依据与未知项</button>
          <label class="check-label interest-checkbox">
            <input type="checkbox" :checked="selection.includes(entry.directionId)" :disabled="directionStale || busy" @change="toggle(entry.directionId, $event)" />
            <span>感兴趣</span>
          </label>
        </div>
      </article>
    </section>

    <section class="card decision-bar">
      <div class="decision-status">
        <strong>已勾选 {{ selection.length }} 个方向</strong>
        <p v-if="currentSelection" role="status" class="meta">
          当前已保存决策：{{ currentSelection.decision === "DEFERRED" ? "暂不选择" : currentSelection.decision === "DECLINED" ? "拒绝推荐" : currentSelection.selectedDirectionIds.map(id => workspace.catalog?.entries.find(entry => entry.directionId === id)?.name).join("、") }}
        </p>
        <p v-else class="meta">您可多选感兴趣方向、选择目录中其他方向，或明确选择“暂不选择 / 拒绝推荐”。</p>
      </div>
      <div v-if="!directionStale" class="actions">
        <button type="button" class="btn btn-secondary" :disabled="busy" @click="choose('DEFERRED')">暂不选择</button>
        <button type="button" class="btn btn-secondary" :disabled="busy" @click="choose('DECLINED')">拒绝推荐</button>
        <button type="button" class="btn btn-primary" :disabled="busy" @click="choose('SELECTED')">保存选择</button>
      </div>
    </section>
  </div>
</template>

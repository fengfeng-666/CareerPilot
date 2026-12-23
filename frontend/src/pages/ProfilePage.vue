<script setup lang="ts">
import { computed } from "vue";
import { sourceNames, useCareerPilotContext } from "../composables/useCareerPilot";
const {
  profile, version, claims, preferences, profileDirty, isProfileStale, profileBaselineChanged,
  busy, conflict, navigate, showModal, changeClaim, editClaim, changeInterest, changePreference,
  persistProfile, confirmProfile, beginAnalysis, recommendDirections, reviewProfile, adoptProfileBaseline,
} = useCareerPilotContext();
const confirmations = { PENDING: "待核对", CONFIRMED: "已认可", REJECTED: "已拒绝" };
const interests = [
  { id: "backend", name: "Java 后端" },
  { id: "fullstack", name: "全栈开发" },
  { id: "agent", name: "Agent 应用开发" },
];
function interest(id: string, event: Event) { changeInterest(id, (event.target as HTMLInputElement).checked); }
function preference(key: "locationPreference" | "jobIntent", event: Event) { changePreference(key, (event.target as HTMLInputElement).value); }

const counts = computed(() => ({
  total: claims.value.length,
  confirmed: claims.value.filter(c => c.userConfirmation === "CONFIRMED").length,
  pending: claims.value.filter(c => c.userConfirmation === "PENDING").length,
  rejected: claims.value.filter(c => c.userConfirmation === "REJECTED").length,
}));
</script>

<template>
  <div v-if="!profile" class="card empty-card">
    <span class="status-pill status-pill-neutral">能力画像未就绪</span>
    <h2>{{ version ? "尚未生成画像" : "请先保存简历" }}</h2>
    <p>{{ version ? "尚未生成画像。发起分析任务后，系统将基于您的简历与澄清回答整理可追溯的能力结论。" : "请先保存简历。" }}</p>
    <div class="actions">
      <button type="button" class="btn btn-primary" :disabled="busy" @click="navigate(version ? 'task' : 'resume')">{{ version ? "查看分析进度" : "填写简历" }}</button>
    </div>
  </div>
  <div v-else class="page-stack">
    <!-- Top Profile Summary Strip -->
    <section class="card profile-summary-bar">
      <div class="profile-summary-status">
        <span class="status-pill" :class="isProfileStale ? 'status-pill-danger' : profile.status === 'CONFIRMED' ? 'status-pill-success' : 'status-pill-warn'">
          {{ profile.status === "CONFIRMED" ? "已确认" : "待确认" }}{{ isProfileStale ? " · 已过期" : "" }}
        </span>
        <span class="meta">共 {{ counts.total }} 条证据结论 · 未独立核验（用户自述与模型整理）</span>
      </div>
      <div class="summary-counters">
        <div class="counter-chip" data-tone="success"><strong>{{ counts.confirmed }}</strong><span>已认可</span></div>
        <div class="counter-chip" data-tone="warn"><strong>{{ counts.pending }}</strong><span>待核对</span></div>
        <div class="counter-chip" data-tone="muted"><strong>{{ counts.rejected }}</strong><span>已拒绝</span></div>
        <div class="counter-chip" data-tone="neutral"><strong>{{ profile.unknowns.length }}</strong><span>未知项</span></div>
      </div>
    </section>

    <p v-if="isProfileStale" class="feedback error">画像对应旧简历，不能作为当前推荐输入。</p>

    <div class="profile-layout">
      <section class="claims-column">
        <div v-if="!claims.length" class="card empty-card">
          <h3>暂无提取的能力结论</h3>
          <p>当前简历信息较为稀疏，可查看下方未知项说明，或补充简历项目与技能实践后重新分析。</p>
        </div>

        <article
          v-for="(claim, index) in claims"
          :key="claim.id"
          class="card claim-card claim"
          :class="{ rejected: claim.userConfirmation === 'REJECTED' }"
          :data-state="claim.userConfirmation.toLowerCase()"
        >
          <div class="claim-top">
            <div class="pill-row">
              <span class="status-pill status-pill-neutral">{{ claim.category || "能力结论" }}</span>
              <span class="status-pill" :class="claim.isInference ? 'status-pill-warn' : 'status-pill-accent'">
                {{ claim.isInference ? "模型推断" : "明确自述" }}
              </span>
              <span class="status-pill" :class="claim.userConfirmation === 'CONFIRMED' ? 'status-pill-success' : claim.userConfirmation === 'REJECTED' ? 'status-pill-danger' : 'status-pill-neutral'">
                {{ confirmations[claim.userConfirmation] }}
              </span>
            </div>
            <span class="meta">{{ claim.sourceTypes.map(type => sourceNames[type]).join("、") }}</span>
          </div>
          <h3 class="claim-statement">{{ claim.statement }}</h3>
          <p v-if="claim.basis" class="claim-basis">{{ claim.basis }}</p>
          <div class="claim-actions">
            <button type="button" class="btn btn-text btn-sm" @click="showModal({ type: 'sources', sources: profile.sources.filter(source => claim.evidenceRefs.includes(source.id)), basis: claim.basis })">
              查看证据来源（{{ claim.evidenceRefs.length }}）
            </button>
            <div v-if="!isProfileStale" class="actions">
              <button type="button" class="btn btn-secondary btn-sm" :disabled="busy || claim.userConfirmation === 'CONFIRMED'" @click="changeClaim(index, 'CONFIRMED')">认可</button>
              <button type="button" class="btn btn-secondary btn-sm" :disabled="busy" @click="editClaim(index)">纠正</button>
              <button type="button" class="btn btn-secondary btn-sm" :disabled="busy" @click="changeClaim(index, claim.userConfirmation === 'REJECTED' ? 'PENDING' : 'REJECTED')">
                {{ claim.userConfirmation === "REJECTED" ? "恢复" : "拒绝" }}
              </button>
            </div>
          </div>
        </article>

        <section v-if="profile.unknowns.length" class="card unknowns-card unknowns">
          <div class="card-header">
            <h2>保留的未知项</h2>
            <span class="status-pill status-pill-neutral">未提及 ≠ 不会</span>
          </div>
          <ul class="unknowns-list">
            <li v-for="(text, index) in profile.unknowns" :key="index">{{ text }}</li>
          </ul>
        </section>
      </section>

      <aside class="card preferences-panel">
        <h2>兴趣与偏好</h2>
        <p class="meta">系统不会从简历猜测您的职业偏好，请按个人真实意愿明确填写（可留空）。</p>
        <fieldset class="interest-list" :disabled="busy || isProfileStale">
          <legend>想了解的方向（可多选）</legend>
          <label
            v-for="entry in interests"
            :key="entry.id"
            class="check-label interest-tile"
            :data-checked="preferences.interests.includes(entry.id)"
          >
            <input type="checkbox" :checked="preferences.interests.includes(entry.id)" @change="interest(entry.id, $event)" />
            <span>{{ entry.name }}</span>
          </label>
        </fieldset>
        <label class="field">
          <span>地点偏好（可选）</span>
          <input :value="preferences.locationPreference ?? ''" placeholder="例如：北京 / 杭州 / 不限" maxlength="4000" :disabled="busy || isProfileStale" @input="preference('locationPreference', $event)" />
        </label>
        <label class="field">
          <span>求职意愿（可选）</span>
          <input :value="preferences.jobIntent ?? ''" placeholder="例如：2027 暑期实习 / 应届校招" maxlength="4000" :disabled="busy || isProfileStale" @input="preference('jobIntent', $event)" />
        </label>
        <div v-if="profileBaselineChanged && (conflict || profileDirty)" class="baseline-alert">
          <p>草稿基线已变化。</p>
          <div class="actions">
            <button type="button" class="btn btn-secondary btn-sm" :disabled="busy" @click="reviewProfile">核对当前画像</button>
            <button type="button" class="btn btn-secondary btn-sm" :disabled="busy" @click="adoptProfileBaseline">核对后重新采用当前基线</button>
          </div>
        </div>
        <div class="preferences-actions">
          <button v-if="!isProfileStale" type="button" class="btn btn-secondary" :disabled="busy || !profileDirty" @click="persistProfile">保存画像修订</button>
          <button v-if="isProfileStale" type="button" class="btn btn-primary" :disabled="busy" @click="beginAnalysis">重新分析</button>
          <button v-else-if="profile.status === 'DRAFT'" type="button" class="btn btn-primary" :disabled="busy" @click="confirmProfile">确认画像并推荐方向</button>
          <button v-else type="button" class="btn btn-primary" :disabled="busy || profileDirty" @click="recommendDirections">重新推荐方向</button>
        </div>
      </aside>
    </div>
  </div>
</template>

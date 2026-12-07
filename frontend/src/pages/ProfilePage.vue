<script setup lang="ts">
import { sourceNames, useCareerPilotContext } from "../composables/useCareerPilot";
const {
  profile, version, claims, preferences, profileDirty, isProfileStale, profileBaselineChanged,
  busy, conflict, navigate, showModal, changeClaim, editClaim, changeInterest, changePreference,
  persistProfile, confirmProfile, beginAnalysis, recommendDirections, reviewProfile, adoptProfileBaseline,
} = useCareerPilotContext();
const confirmations = { PENDING: "待核对", CONFIRMED: "已认可", REJECTED: "已拒绝" };
const interests = [{ id: "backend", name: "Java 后端" }, { id: "fullstack", name: "全栈开发" }, { id: "agent", name: "Agent 应用开发" }];
function interest(id: string, event: Event) { changeInterest(id, (event.target as HTMLInputElement).checked); }
function preference(key: "locationPreference" | "jobIntent", event: Event) { changePreference(key, (event.target as HTMLInputElement).value); }
</script>

<template>
  <div v-if="!profile" class="empty-state">
    <p>{{ version ? "尚未生成画像。" : "请先保存简历。" }}</p>
    <button type="button" class="btn btn-primary" :disabled="busy" @click="navigate(version ? 'task' : 'resume')">{{ version ? "查看分析进度" : "填写简历" }}</button>
  </div>
  <template v-else>
    <p class="meta">{{ profile.status === "CONFIRMED" ? "已确认" : "待确认" }}{{ isProfileStale ? " · 已过期" : "" }}</p>
    <p v-if="isProfileStale" class="feedback error">画像对应旧简历，不能作为当前推荐输入。</p>
    <div class="profile-layout">
      <section>
        <article v-for="(claim, index) in claims" :key="claim.id" class="claim" :class="{ rejected: claim.userConfirmation === 'REJECTED' }" :data-state="claim.userConfirmation.toLowerCase()">
          <p class="meta">{{ claim.sourceTypes.map(type => sourceNames[type]).join("、") }} · {{ claim.isInference ? "模型推断" : "明确自述" }} · {{ confirmations[claim.userConfirmation] }}</p>
          <h3>{{ claim.statement }}</h3>
          <div class="claim-actions">
            <button type="button" class="btn btn-text" @click="showModal({ type: 'sources', sources: profile.sources.filter(source => claim.evidenceRefs.includes(source.id)), basis: claim.basis })">证据</button>
            <div v-if="!isProfileStale" class="actions">
              <button type="button" class="btn btn-secondary" :disabled="busy || claim.userConfirmation === 'CONFIRMED'" @click="changeClaim(index, 'CONFIRMED')">认可</button>
              <button type="button" class="btn btn-secondary" :disabled="busy" @click="editClaim(index)">纠正</button>
              <button type="button" class="btn btn-secondary" :disabled="busy" @click="changeClaim(index, claim.userConfirmation === 'REJECTED' ? 'PENDING' : 'REJECTED')">{{ claim.userConfirmation === "REJECTED" ? "恢复" : "拒绝" }}</button>
            </div>
          </div>
        </article>
        <section v-if="profile.unknowns.length" class="unknowns">
          <h2>未知项</h2><p v-for="(text, index) in profile.unknowns" :key="index">{{ text }}</p>
        </section>
      </section>
      <aside>
        <h2>兴趣与偏好</h2>
        <fieldset class="interest-list" :disabled="busy || isProfileStale">
          <legend>想了解的方向（可多选）</legend>
          <label v-for="entry in interests" :key="entry.id" class="check-label">
            <input type="checkbox" :checked="preferences.interests.includes(entry.id)" @change="interest(entry.id, $event)" />{{ entry.name }}
          </label>
        </fieldset>
        <label class="field"><span>地点偏好（可选）</span><input :value="preferences.locationPreference ?? ''" maxlength="4000" :disabled="busy || isProfileStale" @input="preference('locationPreference', $event)" /></label>
        <label class="field"><span>求职意愿（可选）</span><input :value="preferences.jobIntent ?? ''" maxlength="4000" :disabled="busy || isProfileStale" @input="preference('jobIntent', $event)" /></label>
        <div v-if="profileBaselineChanged && (conflict || profileDirty)">
          <p>草稿基线已变化。</p>
          <button type="button" class="btn btn-secondary" :disabled="busy" @click="reviewProfile">核对当前画像</button>
          <button type="button" class="btn btn-secondary" :disabled="busy" @click="adoptProfileBaseline">核对后重新采用当前基线</button>
        </div>
        <div class="actions">
          <button v-if="!isProfileStale" type="button" class="btn btn-secondary" :disabled="busy || !profileDirty" @click="persistProfile">保存画像修订</button>
          <button v-if="isProfileStale" type="button" class="btn btn-primary" :disabled="busy" @click="beginAnalysis">重新分析</button>
          <button v-else-if="profile.status === 'DRAFT'" type="button" class="btn btn-primary" :disabled="busy" @click="confirmProfile">确认画像</button>
          <button v-else type="button" class="btn btn-primary" :disabled="busy || profileDirty" @click="recommendDirections">重新推荐方向</button>
        </div>
      </aside>
    </div>
  </template>
</template>

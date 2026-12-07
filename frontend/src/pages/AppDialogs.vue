<script setup lang="ts">
import Dialog from "../components/Dialog.vue";
import ResumePreview from "../components/ResumePreview.vue";
import { sourceNames, useCareerPilotContext } from "../composables/useCareerPilot";
const {
  workspace, version, dirty, draftBase, conflict, busy, modal, modalTitle, modalOrigin, modalError, modalCandidate,
  consentChecked, claimText, closeModal, showModal, start, saveClaim, adoptResumeBaseline, deleteData,
} = useCareerPilotContext();
</script>

<template>
  <!-- No key by modal type: replacing versions with a version must retain the original focus target. -->
  <Dialog v-if="modal" :title="modalTitle" :busy="busy" :return-focus="modalOrigin" @close="closeModal">
    <template v-if="modal.type === 'notice'">
      <p>用途：{{ modal.notice.purpose }}</p><p>模型服务：{{ modal.notice.provider }}</p><p>保留规则：{{ modal.notice.retention }}</p>
      <label class="check-label"><input v-model="consentChecked" type="checkbox" :disabled="busy" @change="modalError = ''" />我已了解处理方式。</label>
      <p v-if="modalError" role="alert" class="feedback error">{{ modalError }}</p>
      <div class="actions"><button type="button" class="btn btn-primary" :disabled="busy" @click="start">{{ busy ? "创建中…" : "开始分析" }}</button></div>
    </template>
    <template v-else-if="modal.type === 'sources'">
      <p>用户自述，未独立核验。</p>
      <blockquote v-for="source in modal.sources" :key="source.id"><strong>{{ source.locator }} · {{ sourceNames[source.originType] }}</strong><p>{{ source.text }}</p></blockquote>
      <p>{{ modal.basis }}</p>
    </template>
    <ul v-else-if="modal.type === 'versions'" class="version-list">
      <li v-for="item in workspace.versions" :key="item.id">
        <div><strong>简历 v{{ item.versionNo }}</strong><small>{{ item.content.basic.displayName }}</small></div>
        <button type="button" class="btn btn-secondary" :disabled="busy" @click="showModal({ type: 'version', version: item })">查看</button>
      </li>
    </ul>
    <template v-else-if="modal.type === 'version'">
      <ResumePreview :content="modal.version.content" />
      <button v-if="dirty && modal.version.id === version?.id && (conflict || draftBase !== version.versionNo)"
        type="button" class="btn btn-secondary" :disabled="busy" @click="adoptResumeBaseline">核对后采用此版本为保存基线</button>
    </template>
    <template v-else-if="modal.type === 'claim'">
      <label class="field"><span>结论</span><textarea v-model="claimText" autofocus :disabled="busy" :aria-invalid="modalError ? true : undefined" :aria-describedby="modalError ? 'claim-error' : undefined" maxlength="4000" @input="modalError = ''" /></label>
      <p v-if="modalError" id="claim-error" role="alert" class="feedback error">{{ modalError }}</p>
      <button type="button" class="btn btn-primary" :disabled="busy" @click="saveClaim">保存纠正</button>
    </template>
    <template v-else-if="modal.type === 'direction'">
      <h3>支持依据</h3>
      <template v-if="modalCandidate?.supportingReasons.length"><p v-for="(reason, index) in modalCandidate.supportingReasons" :key="index">{{ reason.text }}</p></template>
      <p v-else>暂无相关依据。</p>
      <h3>缺口与未知项</h3><p v-for="(value, index) in [...(modalCandidate?.gaps ?? []), ...(modalCandidate?.unknowns ?? modal.entry.requirements)]" :key="index">{{ value }}</p>
      <h3>目录来源</h3><p>版本 {{ modal.entry.version }} · {{ modal.entry.referenceStatus === "NEEDS_VERIFICATION" ? "待验证" : "有参考来源" }}</p>
      <p v-for="(reference, index) in modal.entry.references" :key="index">{{ reference.title }}{{ reference.url ? ` · ${reference.url}` : "" }}</p>
    </template>
    <template v-else>
      <p>将删除简历全部版本、文件、画像、补充、推荐和选择，无法撤销。</p>
      <p v-if="modalError" role="alert" class="feedback error">{{ modalError }}</p>
      <div class="actions"><button type="button" class="btn btn-danger" :disabled="busy" @click="deleteData">{{ busy ? "删除中…" : "确认删除" }}</button></div>
    </template>
  </Dialog>
</template>

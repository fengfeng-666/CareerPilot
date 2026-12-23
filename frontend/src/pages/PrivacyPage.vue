<script setup lang="ts">
import { useCareerPilotContext } from "../composables/useCareerPilot";
const { workspace, mode, user, version, profile, busy, localOperation, signOut, showModal } = useCareerPilotContext();
</script>

<template>
  <div class="page-stack">
    <!-- Account card -->
    <section class="card account-card">
      <div class="account-identity">
        <div class="avatar-badge">{{ (user?.username ?? "演").slice(0, 1).toUpperCase() }}</div>
        <div>
          <h2>{{ mode === "api" && user ? user.username : "演示模式访客" }}</h2>
          <p class="meta">
            {{ mode === "api" ? "已通过 Session + CSRF 鉴权，全部业务数据按独立账户隔离存储。" : "当前为内存演示，刷新后清除。" }}
          </p>
        </div>
      </div>
      <button v-if="mode === 'api' && user" type="button" class="btn btn-secondary" :disabled="busy" @click="signOut">
        {{ localOperation === "logout" ? "退出中…" : "退出登录" }}
      </button>
    </section>

    <!-- Data inventory & Privacy guarantees -->
    <div class="card-grid card-grid-2">
      <section class="card">
        <h3>个人数据资产清单</h3>
        <dl class="data-list">
          <div><dt>简历版本</dt><dd><strong>{{ version ? `v${version.versionNo}（共 ${workspace.versions.length} 版）` : "未保存" }}</strong></dd></div>
          <div><dt>能力画像</dt><dd><strong>{{ profile ? (profile.status === "CONFIRMED" ? "已确认" : "待确认草稿") : "暂无" }}</strong></dd></div>
          <div><dt>方向选择</dt><dd><strong>{{ workspace.selection ? "已记录" : "未保存" }}</strong></dd></div>
          <div><dt>PDF 导入缓存</dt><dd><strong>{{ workspace.import ? workspace.import.status : "无暂存文件" }}</strong></dd></div>
        </dl>
      </section>

      <section class="card">
        <h3>隐私保护机制</h3>
        <ul class="privacy-checklist">
          <li><strong>最小化脱敏发送</strong><span>调用 AI 模型前自动剥离邮箱与电话等个人联系方式，绝不传输原始 PDF 文件。</span></li>
          <li><strong>暂存文件即用即清</strong><span>上传的 PDF 仅暂存于私有库字段，解析完成或 24 小时过期后彻底清除字节。</span></li>
          <li><strong>密钥加密不回显</strong><span>自定义模型 API 密钥采用服务端 AES-256-GCM 加密，接口与历史快照永不暴露明文。</span></li>
        </ul>
      </section>
    </div>

    <p v-if="workspace.deletion" class="feedback" role="status">
      {{ workspace.deletion.status === "COMPLETED" ? "清理已完成。" : workspace.deletion.status === "FAILED" ? workspace.deletion.safeMessage ?? "清理失败，请稍后重试。" : "正在清理…" }}
    </p>

    <!-- Danger Zone -->
    <section v-if="workspace.resume || workspace.import" class="card danger-zone-card">
      <div>
        <h3>高危操作 · 彻底删除个人资料</h3>
        <p>删除将永久清除您的简历全部版本、导入草稿、分析任务、画像、推荐与方向选择记录，且无法撤销。</p>
      </div>
      <button type="button" class="btn btn-danger" :disabled="busy" @click="showModal({ type: 'delete' })">删除资料</button>
    </section>
  </div>
</template>

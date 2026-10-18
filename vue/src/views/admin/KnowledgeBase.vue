<template>
  <el-card class="knowledge-page">
    <template #header>
      <div class="page-head">
        <div>
          <div class="page-title">AI 知识库</div>
          <div class="page-subtitle">驾考题库索引与运行状态</div>
        </div>
        <el-button :icon="Refresh" text :loading="statusLoading" @click="refreshStatus">
          刷新状态
        </el-button>
      </div>
    </template>

    <section class="control-strip">
      <div class="control-group">
        <span class="control-label">索引科目</span>
        <el-radio-group v-model="subject" :disabled="busy">
          <el-radio-button :value="1">科目一</el-radio-button>
          <el-radio-button :value="4">科目四</el-radio-button>
        </el-radio-group>
      </div>
      <div class="actions">
        <el-button
          type="primary"
          :icon="Upload"
          :loading="indexing"
          :disabled="busy || !status.enabled"
          @click="runIndex(false)"
        >
          增量索引
        </el-button>
        <el-button
          type="danger"
          plain
          :icon="Delete"
          :loading="rebuilding"
          :disabled="busy || !status.enabled"
          @click="runIndex(true)"
        >
          重建当前科目
        </el-button>
      </div>
    </section>

    <el-alert
      v-if="status.status === 'RUNNING' || status.running"
      class="run-alert"
      type="warning"
      :closable="false"
      show-icon
      title="索引任务执行中，当前页会自动刷新状态"
    />
    <el-alert
      v-else-if="!status.enabled"
      class="run-alert"
      type="info"
      :closable="false"
      show-icon
      title="RAG 当前未启用，请先在后端配置 AI_RAG_ENABLED=true"
    />
    <el-alert
      v-if="status.firstFailure"
      class="run-alert"
      type="error"
      :closable="false"
      show-icon
      title="最近一次索引存在异常"
      :description="status.firstFailure"
    />

    <div class="status-line">
      <span>状态</span>
      <el-tag :type="statusType" effect="light">{{ statusLabel }}</el-tag>
      <span class="collection">Collection：{{ status.collection || '—' }}</span>
    </div>

    <el-row :gutter="12" class="stats-row">
      <el-col :xs="12" :sm="6">
        <div class="stat-block">
          <span>题目源</span>
          <strong>{{ status.sourceCount }}</strong>
        </div>
      </el-col>
      <el-col :xs="12" :sm="6">
        <div class="stat-block">
          <span>已索引</span>
          <strong class="success-text">{{ status.indexedCount }}</strong>
        </div>
      </el-col>
      <el-col :xs="12" :sm="6">
        <div class="stat-block">
          <span>失败</span>
          <strong :class="{ 'danger-text': status.failedCount > 0 }">{{ status.failedCount }}</strong>
        </div>
      </el-col>
      <el-col :xs="12" :sm="6">
        <div class="stat-block">
          <span>耗时</span>
          <strong>{{ status.durationMs }}<small> ms</small></strong>
        </div>
      </el-col>
    </el-row>

    <el-descriptions class="run-details" :column="2" border>
      <el-descriptions-item label="最近科目">{{ subjectLabel(status.lastSubject) }}</el-descriptions-item>
      <el-descriptions-item label="运行方式">{{ status.lastRebuild ? '重建索引' : '增量索引' }}</el-descriptions-item>
      <el-descriptions-item label="开始时间">{{ formatDate(status.lastStartedAt) }}</el-descriptions-item>
      <el-descriptions-item label="完成时间">{{ formatDate(status.lastCompletedAt) }}</el-descriptions-item>
    </el-descriptions>
  </el-card>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { Delete, Refresh, Upload } from '@element-plus/icons-vue'
import { ragIndex, ragStatus } from '@/api/ai'

const subject = ref(1)
const indexing = ref(false)
const rebuilding = ref(false)
const statusLoading = ref(false)
const timer = ref(null)

const status = reactive(defaultStatus())

const busy = computed(() => indexing.value || rebuilding.value || status.running)
const statusLabel = computed(() => ({
  IDLE: '未运行',
  RUNNING: '执行中',
  SUCCEEDED: '成功',
  PARTIAL: '部分成功',
  FAILED: '失败',
}[status.status] || status.status || '未知'))
const statusType = computed(() => ({
  IDLE: 'info',
  RUNNING: 'warning',
  SUCCEEDED: 'success',
  PARTIAL: 'warning',
  FAILED: 'danger',
}[status.status] || 'info'))

function defaultStatus() {
  return {
    enabled: false,
    collection: '',
    status: 'IDLE',
    running: false,
    lastSubject: null,
    lastRebuild: false,
    sourceCount: 0,
    indexedCount: 0,
    failedCount: 0,
    durationMs: 0,
    firstFailure: null,
    lastStartedAt: null,
    lastCompletedAt: null,
  }
}

async function refreshStatus() {
  statusLoading.value = true
  try {
    Object.assign(status, await ragStatus())
  } finally {
    statusLoading.value = false
  }
}

async function runIndex(rebuild) {
  if (busy.value) return
  if (rebuild) {
    try {
      await ElMessageBox.confirm(
        `将清理并重建${subjectLabel(subject.value)}的向量索引，是否继续？`,
        '确认重建',
        { type: 'warning', confirmButtonText: '继续重建', cancelButtonText: '取消' },
      )
    } catch {
      return
    }
  }
  indexing.value = !rebuild
  rebuilding.value = rebuild
  try {
    const result = await ragIndex({ subject: subject.value, rebuild })
    ElMessage.success(`索引完成：${result.indexedCount}/${result.sourceCount}`)
  } finally {
    indexing.value = false
    rebuilding.value = false
    await refreshStatus()
  }
}

function subjectLabel(value) {
  if (value === 1) return '科目一'
  if (value === 4) return '科目四'
  return '—'
}

function formatDate(value) {
  if (!value) return '—'
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString('zh-CN', { hour12: false })
}

onMounted(async () => {
  await refreshStatus()
  timer.value = window.setInterval(refreshStatus, 10000)
})

onBeforeUnmount(() => {
  if (timer.value) window.clearInterval(timer.value)
})
</script>

<style scoped>
.page-head,
.control-strip,
.status-line {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.page-title {
  font-size: 17px;
  font-weight: 600;
}

.page-subtitle {
  margin-top: 3px;
  color: var(--ydt-text-secondary);
  font-size: 12px;
}

.control-strip {
  padding: 4px 0 20px;
  border-bottom: 1px solid var(--ydt-border);
}

.control-group,
.actions,
.status-line {
  display: flex;
  align-items: center;
  gap: 12px;
}

.control-label,
.status-line > span:first-child {
  color: var(--ydt-text-secondary);
  font-size: 13px;
}

.run-alert {
  margin-top: 16px;
}

.status-line {
  justify-content: flex-start;
  margin-top: 20px;
}

.collection {
  color: var(--ydt-text-muted);
  font-size: 12px;
}

.stats-row {
  margin-top: 16px;
}

.stat-block {
  min-height: 82px;
  padding: 14px 16px;
  border: 1px solid var(--ydt-border);
  border-radius: 8px;
  background: var(--ydt-surface-muted);
}

.stat-block span {
  display: block;
  color: var(--ydt-text-secondary);
  font-size: 12px;
}

.stat-block strong {
  display: block;
  margin-top: 6px;
  color: var(--ydt-text);
  font-size: 22px;
  line-height: 1;
}

.stat-block small {
  color: var(--ydt-text-secondary);
  font-size: 11px;
  font-weight: 400;
}

.success-text {
  color: #198754 !important;
}

.danger-text {
  color: #d9485f !important;
}

.run-details {
  margin-top: 20px;
}

@media (max-width: 720px) {
  .page-head,
  .control-strip {
    align-items: flex-start;
    flex-direction: column;
  }

  .actions {
    width: 100%;
  }

  .actions .el-button {
    flex: 1;
  }
}
</style>

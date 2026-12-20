<template>
  <section
    v-loading="loading"
    data-testid="admin-run-diagnostics"
    class="admin-run-diagnostics"
    :aria-busy="loading"
    aria-label="运行诊断可视化"
  >
    <el-alert
      v-if="loadError"
      data-testid="diagnostics-load-error"
      type="warning"
      :title="loadError"
      :closable="false"
      show-icon
    />

    <el-alert
      v-if="safeErrorMessage"
      data-testid="diagnostics-run-error"
      type="error"
      :title="`运行异常：${safeErrorMessage}`"
      :closable="false"
      show-icon
    />

    <section data-testid="diagnostics-model-card" class="diag-card model-summary-card">
      <div class="model-card-head">
        <h4>模型与降级摘要</h4>
        <el-tag :type="statusTagType" size="small" effect="light">{{ runStatusLabel }}</el-tag>
      </div>
      <dl class="model-summary-grid">
        <div class="model-summary-item">
          <dt>生效模型</dt>
          <dd>{{ modelNameLabel }}</dd>
        </div>
        <div class="model-summary-item">
          <dt>配置来源</dt>
          <dd>{{ configSourceLabel }}</dd>
        </div>
        <div class="model-summary-item">
          <dt>配置修订</dt>
          <dd>{{ revisionLabel }}</dd>
        </div>
        <div class="model-summary-item">
          <dt>降级说明</dt>
          <dd>{{ degradedSummaryLabel }}</dd>
        </div>
        <div class="model-summary-item">
          <dt>排队等待</dt>
          <dd>{{ formatMs(metrics.queueWaitMs) }}</dd>
        </div>
        <div class="model-summary-item">
          <dt>首次反馈</dt>
          <dd>{{ formatMs(metrics.firstFeedbackMs) }}</dd>
        </div>
        <div class="model-summary-item">
          <dt>端到端耗时</dt>
          <dd>{{ formatMs(metrics.durationMs) }}</dd>
        </div>
      </dl>
    </section>

    <SpanWaterfallChart
      :spans="effectiveSpans"
      :total-duration-ms="metrics.durationMs ?? null"
      :queue-wait-ms="metrics.queueWaitMs ?? null"
    />

    <TokenBreakdownBar
      :input-tokens="metrics.inputTokens ?? null"
      :output-tokens="metrics.outputTokens ?? null"
      :cached-tokens="metrics.cachedTokens ?? null"
      :usage-source="metrics.usageSource ?? null"
      :llm-calls="metrics.llmCalls ?? null"
      :tool-calls="metrics.toolCalls ?? null"
    />

    <SimplifiedFlowGraph
      :spans="effectiveSpans"
      :orchestration="fallbackOrchestration"
    />

    <p v-if="observability?.spansTruncated" class="truncated-hint">
      提示：该次运行分段事件超过 200 条上限，已按上限截断展示。
    </p>
  </section>
</template>

<script setup>
import { computed, ref, watch } from 'vue'

import { adminAgentRunObservability } from '@/api/ai'
import { formatDegradedReason, formatResultState } from '@/utils/labelMaps'
import SimplifiedFlowGraph from './SimplifiedFlowGraph.vue'
import SpanWaterfallChart from './SpanWaterfallChart.vue'
import TokenBreakdownBar from './TokenBreakdownBar.vue'
import { finiteNumberOrNull, redactDiagnosticText } from './diagnosticsUtils'

const CONFIG_SOURCE_LABELS = {
  ENV: '环境变量',
  GLOBAL: '全局默认',
  ROLE: '角色覆盖',
}

const props = defineProps({
  runId: { type: [Number, String], default: null },
  fallbackOrchestration: { type: Object, default: null },
  fallbackTrajectory: { type: Array, default: () => [] },
})

const loading = ref(false)
const loadError = ref('')
const observability = ref(null)
let requestSeq = 0

watch(
  () => props.runId,
  (nextRunId) => {
    void loadObservability(nextRunId)
  },
  { immediate: true },
)

async function loadObservability(runId) {
  const token = ++requestSeq
  loadError.value = ''
  if (runId === null || runId === undefined || String(runId).trim() === '') {
    loading.value = false
    observability.value = null
    return
  }
  loading.value = true
  try {
    const data = await adminAgentRunObservability(runId)
    if (token !== requestSeq) return
    observability.value = data && typeof data === 'object' ? data : null
  } catch (error) {
    if (token !== requestSeq) return
    observability.value = null
    loadError.value = redactDiagnosticText(error?.message) || '观测明细暂不可用，已回落至历史摘要'
  } finally {
    if (token === requestSeq) loading.value = false
  }
}

const metrics = computed(() => {
  const raw = observability.value?.metrics
  return raw && typeof raw === 'object' ? raw : {}
})

const modelInfo = computed(() => {
  const raw = observability.value?.model
  return raw && typeof raw === 'object' ? raw : {}
})

const effectiveSpans = computed(() => {
  const spans = observability.value?.spans
  if (Array.isArray(spans) && spans.length) return spans
  return Array.isArray(props.fallbackTrajectory) ? props.fallbackTrajectory : []
})

const modelNameLabel = computed(() => {
  const name = redactDiagnosticText(modelInfo.value.modelName)
  return name || '未知'
})

const configSourceLabel = computed(() => {
  const src = String(modelInfo.value.configSource || '').trim().toUpperCase()
  return CONFIG_SOURCE_LABELS[src] || '未知'
})

const revisionLabel = computed(() => {
  const parts = []
  if (modelInfo.value.globalRevision !== null && modelInfo.value.globalRevision !== undefined) {
    parts.push(`全局 r${modelInfo.value.globalRevision}`)
  }
  if (modelInfo.value.roleRevision !== null && modelInfo.value.roleRevision !== undefined) {
    parts.push(`角色 r${modelInfo.value.roleRevision}`)
  }
  return parts.length ? parts.join(' / ') : '未知'
})

const isDegraded = computed(() => (
  Boolean(observability.value?.degraded) || Boolean(props.fallbackOrchestration?.degraded)
))

const runStatusLabel = computed(() => {
  const status = observability.value?.status
  if (status) return formatResultState(status) || '未知'
  if (isDegraded.value) return '已降级'
  return props.fallbackOrchestration ? '已完成' : '未知'
})

const statusTagType = computed(() => {
  const status = String(observability.value?.status || '').toUpperCase()
  if (status === 'FAILED') return 'danger'
  if (status === 'DEGRADED' || isDegraded.value) return 'warning'
  if (status === 'SUCCEEDED') return 'success'
  return 'info'
})

const degradedSummaryLabel = computed(() => {
  const label = redactDiagnosticText(observability.value?.degradedReasonLabel)
  if (label) return label
  const code = observability.value?.degradedReasonCode || props.fallbackOrchestration?.degradedReason
  const mapped = formatDegradedReason(code)
  if (mapped) return mapped
  return isDegraded.value ? '已降级' : '未降级'
})

const safeErrorMessage = computed(() => redactDiagnosticText(observability.value?.errorMessage))

function formatMs(value) {
  const num = finiteNumberOrNull(value)
  return num === null ? '未知' : `${num} ms`
}
</script>

<style scoped>
.admin-run-diagnostics {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  min-width: 0;
  max-width: 100%;
  gap: 14px;
  margin-top: 12px;
}

.diag-card {
  min-width: 0;
  max-width: 100%;
  overflow: hidden;
  padding: 14px 16px;
  border: 1px solid var(--ws-border, var(--ydt-border, #e4e4e7));
  border-radius: 12px;
  background: var(--ws-surface, #ffffff);
  box-shadow: 0 1px 2px rgba(9, 9, 11, 0.04);
}

.model-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 10px;
}

.model-card-head h4 {
  margin: 0;
  color: var(--ws-ink, var(--ydt-text, #09090b));
  font-size: 14px;
  font-weight: 600;
}

.model-summary-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(145px, 1fr));
  gap: 8px;
  margin: 0;
}

.model-summary-item {
  padding: 8px 10px;
  border: 1px solid var(--ws-border, var(--ydt-border, #e4e4e7));
  border-radius: 8px;
  background: var(--ws-surface-muted, #f4f4f5);
}

.model-summary-item dt {
  color: var(--ws-ink-muted, var(--ydt-text-muted, #71717a));
  font-size: 12px;
}

.model-summary-item dd {
  margin: 4px 0 0;
  color: var(--ws-ink, var(--ydt-text, #09090b));
  font-size: 13px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  overflow-wrap: anywhere;
}

.truncated-hint {
  margin: 0;
  color: var(--ws-ink-muted, var(--ydt-text-muted, #71717a));
  font-size: 12px;
}
</style>

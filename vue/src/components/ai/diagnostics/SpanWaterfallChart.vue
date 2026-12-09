<template>
  <section data-testid="span-waterfall-chart" class="diag-card waterfall-card" aria-label="阶段耗时瀑布条">
    <header class="diag-card-head">
      <div>
        <h4>阶段耗时瀑布条</h4>
        <p>按单调时钟偏移展示各阶段耗时与占比</p>
      </div>
      <span class="diag-card-meta">总耗时：{{ totalLabel }}</span>
    </header>

    <div v-if="rows.length" class="waterfall-list">
      <div
        v-for="row in rows"
        :key="row.id"
        data-testid="waterfall-row"
        class="waterfall-row"
        tabindex="0"
        :title="row.tooltip"
        :aria-label="row.tooltip"
      >
        <div class="waterfall-label">
          <span class="waterfall-stage">{{ row.stageLabel }}</span>
          <small class="waterfall-node">{{ row.nodeLabel }}</small>
        </div>

        <div class="waterfall-track" aria-hidden="true">
          <svg class="waterfall-svg" viewBox="0 0 1000 16" preserveAspectRatio="none">
            <rect x="0" y="3" width="1000" height="10" rx="5" class="track-bg" />
            <rect
              v-if="row.hasDuration"
              :x="row.barX"
              y="2"
              :width="row.barWidth"
              height="12"
              rx="4"
              :class="['track-bar', `track-bar--${row.tone}`]"
            />
          </svg>
        </div>

        <div class="waterfall-metrics">
          <span class="waterfall-ms">{{ row.durationLabel }}</span>
          <span class="waterfall-pct">{{ row.pctLabel }}</span>
          <span :class="['status-pill', `status-pill--${row.tone}`]">{{ row.statusLabel }}</span>
        </div>
      </div>
    </div>

    <p v-else class="diag-empty">暂无分段耗时明细（历史指标：未知）</p>
  </section>
</template>

<script setup>
import { computed } from 'vue'

import { formatAgentNode, formatSpanStatus, formatSpanType, formatToolName } from '@/utils/labelMaps'
import { finiteNumberOrNull, normalizeSpans } from './diagnosticsUtils'

const props = defineProps({
  spans: { type: Array, default: () => [] },
  totalDurationMs: { type: [Number, String], default: null },
  queueWaitMs: { type: [Number, String], default: null },
})

const normalized = computed(() => normalizeSpans(props.spans, props.queueWaitMs))

const maxEndMs = computed(() => {
  const explicitTotal = finiteNumberOrNull(props.totalDurationMs)
  let maxVal = explicitTotal !== null && explicitTotal > 0 ? explicitTotal : 0
  let sumDuration = 0
  for (const item of normalized.value) {
    const start = item.startedAtMs ?? 0
    const dur = item.durationMs ?? 0
    if (start + dur > maxVal) maxVal = start + dur
    if (item.durationMs !== null) sumDuration += dur
  }
  return maxVal > 0 ? maxVal : sumDuration
})

const totalLabel = computed(() => {
  const explicit = finiteNumberOrNull(props.totalDurationMs)
  if (explicit !== null) return `${explicit} ms`
  return maxEndMs.value > 0 ? `${maxEndMs.value} ms` : '未知'
})

function statusTone(status) {
  if (status === 'FAILED') return 'danger'
  if (status === 'SKIPPED' || status === 'STARTED') return 'warning'
  if (status === 'SUCCEEDED') return 'success'
  return 'neutral'
}

const rows = computed(() => {
  const total = maxEndMs.value
  return normalized.value.map((item) => {
    const stageLabel = formatSpanType(item.spanType, '未知')
    const nodeLabel = item.toolName
      ? formatToolName(item.toolName, '未知')
      : formatAgentNode(item.agent, '未知')
    const hasDuration = item.durationMs !== null
    const start = item.startedAtMs !== null ? Math.max(0, item.startedAtMs) : 0
    const dur = hasDuration ? Math.max(0, item.durationMs) : 0

    const leftRatio = total > 0 ? Math.min(1, start / total) : 0
    const widthRatio = total > 0 && hasDuration ? Math.min(1 - leftRatio, dur / total) : 0
    const barX = Math.round(leftRatio * 1000)
    const barWidth = hasDuration ? Math.max(12, Math.round(widthRatio * 1000)) : 0
    const clampedBarWidth = Math.min(1000 - barX, barWidth)

    const durationLabel = hasDuration ? `${item.durationMs} ms` : '未知'
    const pctLabel = total > 0 && hasDuration ? `${((dur / total) * 100).toFixed(1)}%` : '未知'
    const statusLabel = formatSpanStatus(item.status, '未知')
    const tone = statusTone(item.status)
    const tooltip = `${stageLabel}（${nodeLabel}）｜偏移 ${item.startedAtMs ?? '未知'} ms｜耗时 ${durationLabel}（占比 ${pctLabel}）｜状态 ${statusLabel}`

    return {
      id: item.id,
      stageLabel,
      nodeLabel,
      hasDuration,
      barX,
      barWidth: clampedBarWidth,
      durationLabel,
      pctLabel,
      statusLabel,
      tone,
      tooltip,
    }
  })
})
</script>

<style scoped>
.diag-card {
  padding: 14px 16px;
  border: 1px solid var(--ydt-border, #e5e7eb);
  border-radius: 8px;
  background: #fff;
}

.diag-card-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
}

.diag-card-head h4 {
  margin: 0;
  color: var(--ydt-text, #172033);
  font-size: 14px;
}

.diag-card-head p {
  margin: 3px 0 0;
  color: var(--ydt-text-muted, #7a8796);
  font-size: 12px;
}

.diag-card-meta {
  color: var(--ydt-text-secondary, #526071);
  font-size: 12px;
  font-weight: 600;
  white-space: nowrap;
}

.waterfall-list {
  display: grid;
  gap: 8px;
}

.waterfall-row {
  display: grid;
  grid-template-columns: minmax(130px, 180px) minmax(0, 1fr) auto;
  align-items: center;
  gap: 12px;
  padding: 6px 8px;
  border-radius: 6px;
  background: #f8fafc;
}

.waterfall-row:focus-visible {
  outline: 2px solid var(--ydt-primary, #2563eb);
  outline-offset: 1px;
}

.waterfall-label {
  display: grid;
  gap: 2px;
  min-width: 0;
}

.waterfall-stage {
  color: var(--ydt-text, #172033);
  font-size: 13px;
  font-weight: 600;
}

.waterfall-node {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  color: var(--ydt-text-secondary, #526071);
  font-size: 11px;
}

.waterfall-track {
  min-width: 80px;
}

.waterfall-svg {
  display: block;
  width: 100%;
  height: 16px;
}

.track-bg {
  fill: #e5e7eb;
}

.track-bar--success { fill: #22a06b; }
.track-bar--warning { fill: #e8a33d; }
.track-bar--danger { fill: #d9534f; }
.track-bar--neutral { fill: #64748b; }

.waterfall-metrics {
  display: flex;
  align-items: center;
  gap: 8px;
  white-space: nowrap;
}

.waterfall-ms {
  color: var(--ydt-text, #172033);
  font-size: 12px;
  font-weight: 600;
}

.waterfall-pct {
  color: var(--ydt-text-muted, #7a8796);
  font-size: 12px;
}

.status-pill {
  padding: 2px 7px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
}

.status-pill--success { background: #ecf8f1; color: #176b43; }
.status-pill--warning { background: #fff8e6; color: #8a5a00; }
.status-pill--danger { background: #fff0f0; color: #a43737; }
.status-pill--neutral { background: #f3f5f7; color: #526071; }

.diag-empty {
  margin: 0;
  color: var(--ydt-text-muted, #7a8796);
  font-size: 13px;
}

@media (max-width: 720px) {
  .waterfall-row {
    grid-template-columns: minmax(0, 1fr);
    gap: 6px;
  }
}
</style>

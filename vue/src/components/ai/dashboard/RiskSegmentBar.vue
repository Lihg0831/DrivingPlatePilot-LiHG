<template>
  <section
    data-testid="dashboard-risk-bar"
    class="risk-bar-card"
    :aria-label="chartAriaLabel"
  >
    <header v-if="cleanTitle" class="risk-head">
      <h4 class="risk-title">{{ cleanTitle }}</h4>
    </header>

    <template v-if="hasPositiveData">
      <div
        data-testid="risk-bar-track"
        class="risk-track"
        role="img"
        :aria-label="chartAriaLabel"
      >
        <span
          v-for="segment in visibleSegments"
          :key="segment.key"
          data-testid="risk-bar-segment"
          class="risk-segment"
          :class="`risk-segment--${segment.tone}`"
          :data-tone="segment.tone"
          :style="{ width: `${segment.visualPct}%` }"
          :title="segment.tooltip"
        />
      </div>

      <ul data-testid="risk-bar-legend" class="risk-legend">
        <li
          v-for="item in normalizedItems"
          :key="item.key"
          class="risk-legend-item"
        >
          <span class="risk-dot" :class="`risk-dot--${item.tone}`" aria-hidden="true" />
          <span class="risk-legend-label">{{ item.label }}</span>
          <strong class="risk-legend-count">{{ item.countText }}</strong>
          <span class="risk-legend-pct">({{ item.percentText }})</span>
        </li>
      </ul>
    </template>

    <p v-else data-testid="risk-bar-empty" class="risk-empty">
      {{ emptyText }}
    </p>
  </section>
</template>

<script setup>
import { computed } from 'vue'

const VALID_TONES = new Set(['danger', 'warning', 'good', 'info', 'neutral'])
const MIN_VISIBLE_SEGMENT_PCT = 4

const props = defineProps({
  title: {
    type: String,
    default: '学员风险分布',
  },
  items: {
    type: Array,
    default: () => [],
  },
  emptyText: {
    type: String,
    default: '暂无分布数据',
  },
})

function finiteNonNegative(value) {
  if (typeof value === 'number' && Number.isFinite(value)) return Math.max(0, value)
  if (typeof value === 'string' && value.trim() !== '') {
    const parsed = Number(value)
    return Number.isFinite(parsed) ? Math.max(0, parsed) : 0
  }
  return 0
}

function finiteRatioOrNull(value) {
  if (typeof value === 'number' && Number.isFinite(value)) return Math.max(0, Math.min(1, value))
  if (typeof value === 'string' && value.trim() !== '') {
    const parsed = Number(value)
    return Number.isFinite(parsed) ? Math.max(0, Math.min(1, parsed)) : null
  }
  return null
}

const cleanTitle = computed(() => (typeof props.title === 'string' ? props.title.trim() : ''))

const normalizedItems = computed(() => {
  if (!Array.isArray(props.items)) return []
  const valid = props.items
    .filter((item) => item && typeof item === 'object' && !Array.isArray(item) && typeof item.label === 'string' && item.label.trim())
    .map((item, index) => {
      const value = finiteNonNegative(item.value)
      const explicitRatio = finiteRatioOrNull(item.ratio)
      const rawTone = String(item.tone || 'neutral').trim().toLowerCase()
      const tone = VALID_TONES.has(rawTone) ? rawTone : 'neutral'
      const unit = typeof item.unit === 'string' ? item.unit.trim() : ''
      return {
        key: `${item.label.trim()}-${index}`,
        label: item.label.trim(),
        value,
        explicitRatio,
        tone,
        unit,
      }
    })

  const totalValue = valid.reduce((sum, item) => sum + item.value, 0)
  const rawList = valid.map((item) => {
    const ratio = item.explicitRatio !== null
      ? item.explicitRatio
      : (totalValue > 0 ? item.value / totalValue : 0)
    const exactPct = ratio * 100
    const roundedPct = Math.round(exactPct)
    return {
      ...item,
      ratio,
      exactPct,
      countText: `${item.value}${item.unit}`,
      percentText: `${roundedPct}%`,
      tooltip: `${item.label}：${item.value}${item.unit}（${roundedPct}%）`,
    }
  })

  // Apply minimum visual width floor for non-zero segments, then normalize to 100%
  const positiveIndices = rawList
    .map((item, idx) => (item.ratio > 0 ? idx : -1))
    .filter((idx) => idx >= 0)

  const visualWeights = rawList.map((item) => (
    item.ratio > 0 ? Math.max(MIN_VISIBLE_SEGMENT_PCT, item.exactPct) : 0
  ))
  const totalWeight = visualWeights.reduce((sum, w) => sum + w, 0)

  return rawList.map((item, idx) => ({
    ...item,
    visualPct: totalWeight > 0 && positiveIndices.includes(idx)
      ? Number(((visualWeights[idx] / totalWeight) * 100).toFixed(2))
      : 0,
  }))
})

const visibleSegments = computed(() => normalizedItems.value.filter((item) => item.visualPct > 0))
const hasPositiveData = computed(() => visibleSegments.value.length > 0)

const chartAriaLabel = computed(() => {
  const titlePart = cleanTitle.value || '风险分布'
  if (!hasPositiveData.value) return `${titlePart}：${props.emptyText}`
  const detail = normalizedItems.value
    .map((item) => `${item.label} ${item.countText}（${item.percentText}）`)
    .join('，')
  return `${titlePart}：${detail}`
})
</script>

<style scoped>
.risk-bar-card {
  padding: 14px 16px;
  border: 1px solid var(--ws-border, #e4e4e7);
  border-radius: 12px;
  background: var(--ws-surface, #ffffff);
  box-shadow: 0 1px 2px rgba(9, 9, 11, 0.04);
}

.risk-head {
  margin-bottom: 10px;
}

.risk-title {
  margin: 0;
  color: var(--ws-ink, #09090b);
  font-size: 14px;
  font-weight: 600;
}

.risk-track {
  display: flex;
  width: 100%;
  height: 16px;
  overflow: hidden;
  border-radius: 999px;
  background: var(--ws-surface-muted, #f4f4f5);
}

.risk-segment {
  display: block;
  height: 100%;
  transition: width 0.25s ease;
}

.risk-segment + .risk-segment {
  box-shadow: inset 2px 0 0 var(--ws-surface, #ffffff);
}

.risk-segment--danger {
  background: #dc2626;
}

.risk-segment--warning {
  background: #d97706;
}

.risk-segment--good {
  background: #059669;
}

.risk-segment--info {
  background: var(--ws-primary, #2563eb);
}

.risk-segment--neutral {
  background: var(--ws-ink-muted, #71717a);
}

.risk-legend {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 18px;
  margin: 12px 0 0;
  padding: 0;
  list-style: none;
}

.risk-legend-item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
}

.risk-dot {
  width: 10px;
  height: 10px;
  border-radius: 50%;
  flex-shrink: 0;
}

.risk-dot--danger {
  background: #dc2626;
}

.risk-dot--warning {
  background: #d97706;
}

.risk-dot--good {
  background: #059669;
}

.risk-dot--info {
  background: var(--ws-primary, #2563eb);
}

.risk-dot--neutral {
  background: var(--ws-ink-muted, #71717a);
}

.risk-legend-label {
  color: var(--ws-ink-secondary, #52525b);
}

.risk-legend-count {
  color: var(--ws-ink, #09090b);
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.risk-legend-pct {
  color: var(--ws-ink-muted, #71717a);
  font-size: 12px;
  font-variant-numeric: tabular-nums;
}

.risk-empty {
  margin: 0;
  color: var(--ws-ink-muted, #71717a);
  font-size: 13px;
}

:global([data-ws-theme="dark"]) .risk-segment--danger,
:global([data-ws-theme="dark"]) .risk-dot--danger {
  background: #ef4444;
}

:global([data-ws-theme="dark"]) .risk-segment--warning,
:global([data-ws-theme="dark"]) .risk-dot--warning {
  background: #f59e0b;
}

:global([data-ws-theme="dark"]) .risk-segment--good,
:global([data-ws-theme="dark"]) .risk-dot--good {
  background: #10b981;
}

@media (max-width: 768px) {
  .risk-bar-card {
    padding: 12px 14px;
  }

  .risk-legend {
    gap: 8px 12px;
  }
}
</style>

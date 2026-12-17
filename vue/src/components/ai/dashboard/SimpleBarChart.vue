<template>
  <section
    data-testid="dashboard-bar-chart"
    class="bar-chart-card"
    :aria-label="sectionAriaLabel"
  >
    <header v-if="cleanTitle" class="chart-head">
      <h4 class="chart-title">{{ cleanTitle }}</h4>
    </header>

    <ul v-if="rows.length" class="bar-list">
      <li
        v-for="row in rows"
        :key="row.key"
        data-testid="bar-chart-row"
        class="bar-row"
      >
        <div class="bar-label-wrap">
          <span class="bar-label">{{ row.label }}</span>
          <span
            v-if="row.toneLabel"
            class="bar-tone-tag"
            :class="`bar-tone-tag--${row.tone}`"
          >
            {{ row.toneLabel }}
          </span>
        </div>

        <div class="bar-track-wrap">
          <svg
            class="bar-svg"
            viewBox="0 0 400 14"
            preserveAspectRatio="none"
            role="img"
            :aria-label="row.svgAriaLabel"
          >
            <rect x="0" y="1" width="400" height="12" rx="6" class="bar-track-bg" />
            <rect
              v-if="row.barWidth > 0"
              data-testid="bar-fill"
              x="0"
              y="1"
              :width="row.barWidth"
              height="12"
              rx="6"
              :class="['bar-fill', `bar-fill--${row.tone}`]"
            />
          </svg>
        </div>

        <span class="bar-value">{{ row.valueText }}</span>
      </li>
    </ul>

    <p v-else data-testid="bar-chart-empty" class="chart-empty">
      {{ emptyText }}
    </p>
  </section>
</template>

<script setup>
import { computed } from 'vue'

const VALID_TONES = new Set(['good', 'info', 'warning', 'danger', 'neutral'])
const TONE_LABELS = {
  danger: '重点',
  warning: '需关注',
  good: '',
  info: '',
  neutral: '',
}
const VIEWBOX_WIDTH = 400

const props = defineProps({
  title: {
    type: String,
    default: '',
  },
  items: {
    type: Array,
    default: () => [],
  },
  emptyText: {
    type: String,
    default: '暂无统计数据',
  },
})

function finiteNumberOrNull(value) {
  if (typeof value === 'number' && Number.isFinite(value)) return value
  if (typeof value === 'string' && value.trim() !== '') {
    const parsed = Number(value)
    return Number.isFinite(parsed) ? parsed : null
  }
  return null
}

function clampRatio(value) {
  return Math.max(0, Math.min(1, value))
}

const cleanTitle = computed(() => (typeof props.title === 'string' ? props.title.trim() : ''))

const rows = computed(() => {
  if (!Array.isArray(props.items)) return []
  const validItems = props.items.filter(
    (item) => item && typeof item === 'object' && !Array.isArray(item) && typeof item.label === 'string' && item.label.trim(),
  )
  const maxValue = validItems.reduce((max, item) => {
    const num = finiteNumberOrNull(item.value)
    return num !== null && num > max ? num : max
  }, 0)

  return validItems.map((item, index) => {
    const label = item.label.trim()
    const numValue = finiteNumberOrNull(item.value)
    const explicitRatio = finiteNumberOrNull(item.ratio)
    let ratio = 0
    if (explicitRatio !== null) {
      ratio = clampRatio(explicitRatio)
    } else if (numValue !== null && maxValue > 0 && numValue > 0) {
      ratio = clampRatio(numValue / maxValue)
    }

    const barWidth = ratio > 0 ? Math.max(8, Math.round(ratio * VIEWBOX_WIDTH)) : 0
    const rawTone = String(item.tone || 'info').trim().toLowerCase()
    const tone = VALID_TONES.has(rawTone) ? rawTone : 'info'
    const unit = typeof item.unit === 'string' ? item.unit.trim() : ''
    const displayValue = numValue !== null ? String(numValue) : (item.value !== undefined && item.value !== null ? String(item.value).trim() : '0')
    const valueText = `${displayValue}${unit}`
    const pctText = `${Math.round(ratio * 100)}%`
    const toneLabel = TONE_LABELS[tone]
    const prefix = cleanTitle.value ? `${cleanTitle.value}：` : ''
    const statusSuffix = toneLabel ? `，状态${toneLabel}` : ''

    return {
      key: `${label}-${index}`,
      label,
      tone,
      toneLabel,
      barWidth,
      valueText,
      svgAriaLabel: `${prefix}${label} ${valueText}（比例 ${pctText}${statusSuffix}）`,
    }
  })
})

const sectionAriaLabel = computed(() => {
  const titlePart = cleanTitle.value || '横向统计条形图'
  if (!rows.value.length) return `${titlePart}：${props.emptyText}`
  const summary = rows.value.map((row) => `${row.label}${row.valueText}`).join('、')
  return `${titlePart}：${summary}`
})
</script>

<style scoped>
.bar-chart-card {
  padding: 14px 16px;
  border: 1px solid var(--ws-border, #e4e4e7);
  border-radius: 12px;
  background: var(--ws-surface, #ffffff);
  box-shadow: 0 1px 2px rgba(9, 9, 11, 0.04);
}

.chart-head {
  margin-bottom: 12px;
}

.chart-title {
  margin: 0;
  color: var(--ws-ink, #09090b);
  font-size: 14px;
  font-weight: 600;
}

.bar-list {
  display: grid;
  gap: 10px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.bar-row {
  display: grid;
  grid-template-columns: minmax(96px, 150px) minmax(0, 1fr) auto;
  align-items: center;
  gap: 12px;
}

.bar-label-wrap {
  display: flex;
  align-items: center;
  gap: 6px;
  min-width: 0;
}

.bar-label {
  color: var(--ws-ink, #09090b);
  font-size: 13px;
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.bar-tone-tag {
  flex-shrink: 0;
  padding: 1px 6px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
}

.bar-tone-tag--danger {
  background: #fef2f2;
  color: #991b1b;
}

.bar-tone-tag--warning {
  background: #fffbeb;
  color: #92400e;
}

.bar-track-wrap {
  min-width: 60px;
}

.bar-svg {
  display: block;
  width: 100%;
  height: 14px;
}

.bar-track-bg {
  fill: var(--ws-surface-muted, #f4f4f5);
}

.bar-fill--good {
  fill: #059669;
}

.bar-fill--info {
  fill: var(--ws-primary, #2563eb);
}

.bar-fill--warning {
  fill: #d97706;
}

.bar-fill--danger {
  fill: #dc2626;
}

.bar-fill--neutral {
  fill: var(--ws-ink-muted, #71717a);
}

.bar-value {
  color: var(--ws-ink, #09090b);
  font-size: 13px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
  text-align: right;
}

.chart-empty {
  margin: 0;
  color: var(--ws-ink-muted, #71717a);
  font-size: 13px;
}

:global([data-ws-theme="dark"]) .bar-tone-tag--danger {
  background: rgba(239, 68, 68, 0.18);
  color: #fca5a5;
}

:global([data-ws-theme="dark"]) .bar-tone-tag--warning {
  background: rgba(245, 158, 11, 0.18);
  color: #fcd34d;
}

:global([data-ws-theme="dark"]) .bar-fill--good {
  fill: #10b981;
}

:global([data-ws-theme="dark"]) .bar-fill--warning {
  fill: #f59e0b;
}

:global([data-ws-theme="dark"]) .bar-fill--danger {
  fill: #ef4444;
}

@media (max-width: 768px) {
  .bar-chart-card {
    padding: 12px 14px;
  }

  .bar-row {
    grid-template-columns: minmax(0, 1fr) auto;
    gap: 6px 10px;
  }

  .bar-track-wrap {
    grid-column: 1 / -1;
    order: 3;
  }
}
</style>

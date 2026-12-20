<template>
  <section
    data-testid="dashboard-trend-chart"
    class="trend-chart-card"
    :aria-label="sectionAriaLabel"
  >
    <header v-if="cleanTitle" class="chart-head">
      <h4 class="chart-title">{{ cleanTitle }}</h4>
      <span v-if="referenceLine && referenceLine.label" class="chart-ref-hint">
        {{ referenceLine.label }}
      </span>
    </header>

    <div v-if="plottedPoints.length >= 2" class="trend-svg-wrap">
      <svg
        class="trend-svg"
        viewBox="0 0 440 150"
        role="img"
        :aria-label="svgAriaLabel"
      >
        <line
          :x1="PAD_LEFT"
          :x2="VIEWBOX_WIDTH - PAD_RIGHT"
          :y1="PAD_TOP"
          :y2="PAD_TOP"
          class="trend-grid-line"
        />
        <line
          :x1="PAD_LEFT"
          :x2="VIEWBOX_WIDTH - PAD_RIGHT"
          :y1="PLOT_BOTTOM"
          :y2="PLOT_BOTTOM"
          class="trend-grid-line"
        />

        <text :x="PAD_LEFT - 6" :y="PAD_TOP + 3" text-anchor="end" class="trend-y-label">
          {{ yBounds.max }}
        </text>
        <text :x="PAD_LEFT - 6" :y="PLOT_BOTTOM + 3" text-anchor="end" class="trend-y-label">
          {{ yBounds.min }}
        </text>

        <polygon
          v-if="areaPoints"
          data-testid="trend-area"
          :points="areaPoints"
          class="trend-area"
        />

        <g v-if="referenceLine" class="trend-reference-group">
          <line
            data-testid="trend-reference-line"
            :x1="PAD_LEFT"
            :x2="VIEWBOX_WIDTH - PAD_RIGHT"
            :y1="referenceLine.y"
            :y2="referenceLine.y"
            stroke-dasharray="4 4"
            class="trend-reference-line"
          />
          <text
            v-if="referenceLine.label"
            data-testid="trend-reference-label"
            :x="VIEWBOX_WIDTH - PAD_RIGHT"
            :y="referenceLine.labelY"
            text-anchor="end"
            class="trend-reference-label"
          >
            {{ referenceLine.label }}
          </text>
        </g>

        <polyline
          data-testid="trend-polyline"
          :points="polylinePoints"
          fill="none"
          class="trend-polyline"
        />

        <g v-for="pt in plottedPoints" :key="pt.key" class="trend-point-group">
          <circle
            data-testid="trend-point"
            :data-tone="pt.tone"
            :cx="pt.x"
            :cy="pt.y"
            r="4"
            :class="['trend-point', `trend-point--${pt.tone}`]"
          />
          <text
            :x="pt.x"
            :y="pt.valueLabelY"
            text-anchor="middle"
            class="trend-value-label"
          >
            {{ pt.valueText }}
          </text>
          <text
            :x="pt.x"
            :y="AXIS_LABEL_Y"
            text-anchor="middle"
            class="trend-axis-label"
          >
            {{ pt.label }}
          </text>
        </g>
      </svg>
    </div>

    <p v-else data-testid="trend-chart-empty" class="chart-empty">
      {{ emptyText }}
    </p>
  </section>
</template>

<script setup>
import { computed } from 'vue'

const VIEWBOX_WIDTH = 440
const VIEWBOX_HEIGHT = 150
const PAD_LEFT = 32
const PAD_RIGHT = 24
const PAD_TOP = 24
const PAD_BOTTOM = 26
const PLOT_WIDTH = VIEWBOX_WIDTH - PAD_LEFT - PAD_RIGHT
const PLOT_HEIGHT = VIEWBOX_HEIGHT - PAD_TOP - PAD_BOTTOM
const PLOT_BOTTOM = VIEWBOX_HEIGHT - PAD_BOTTOM
const AXIS_LABEL_Y = VIEWBOX_HEIGHT - 8

const EXPLICIT_SCORE_TONES = new Set(['good', 'warning', 'danger'])

const props = defineProps({
  title: {
    type: String,
    default: '近期模拟成绩走势',
  },
  items: {
    type: Array,
    default: () => [],
  },
  referenceValue: {
    type: Number,
    default: 90,
  },
  referenceLabel: {
    type: String,
    default: '及格线 90 分',
  },
  emptyText: {
    type: String,
    default: '完成 2 次及以上模拟考试后展示成绩趋势',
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

function round1(value) {
  return Math.round(value * 10) / 10
}

function resolvePointTone(rawTone, score) {
  const normalized = typeof rawTone === 'string' ? rawTone.trim().toLowerCase() : ''
  if (EXPLICIT_SCORE_TONES.has(normalized)) return normalized
  if (score >= 90) return 'good'
  if (score >= 80) return 'warning'
  return 'danger'
}

const cleanTitle = computed(() => (typeof props.title === 'string' ? props.title.trim() : ''))

const validPoints = computed(() => {
  if (!Array.isArray(props.items)) return []
  return props.items
    .filter((item) => item && typeof item === 'object' && !Array.isArray(item))
    .map((item, index) => {
      const label = typeof item.label === 'string' ? item.label.trim() : ''
      const score = finiteNumberOrNull(item.value)
      if (!label || score === null) return null
      const unit = typeof item.unit === 'string' ? item.unit.trim() : ''
      return {
        key: `${label}-${index}`,
        label,
        score,
        unit,
        valueText: `${score}${unit}`,
        tone: resolvePointTone(item.tone, score),
      }
    })
    .filter(Boolean)
})

const safeReferenceValue = computed(() => finiteNumberOrNull(props.referenceValue))

const yBounds = computed(() => {
  const scores = validPoints.value.map((pt) => pt.score)
  if (!scores.length) return { min: 60, max: 100 }
  const minScore = Math.min(...scores)
  const floorCandidate = Math.min(60, Math.floor(minScore / 10) * 10)
  const min = Math.max(0, floorCandidate)
  const maxCandidates = [100, ...scores]
  if (safeReferenceValue.value !== null) maxCandidates.push(safeReferenceValue.value)
  const max = Math.max(...maxCandidates)
  return { min, max: max > min ? max : min + 10 }
})

function mapY(score) {
  const { min, max } = yBounds.value
  const clamped = Math.max(min, Math.min(max, score))
  const ratio = (max - clamped) / (max - min)
  return round1(PAD_TOP + ratio * PLOT_HEIGHT)
}

const plottedPoints = computed(() => {
  const list = validPoints.value
  const count = list.length
  if (count < 2) return []
  return list.map((pt, index) => {
    const x = round1(PAD_LEFT + (index / (count - 1)) * PLOT_WIDTH)
    const y = mapY(pt.score)
    const valueLabelY = round1(Math.max(12, y - 8))
    return {
      ...pt,
      x,
      y,
      valueLabelY,
    }
  })
})

const referenceLine = computed(() => {
  const val = safeReferenceValue.value
  if (val === null || plottedPoints.value.length < 2) return null
  const y = mapY(val)
  const label = typeof props.referenceLabel === 'string' ? props.referenceLabel.trim() : ''
  return {
    value: val,
    y,
    label,
    labelY: round1(Math.max(12, y - 5)),
  }
})

const polylinePoints = computed(() => (
  plottedPoints.value.map((pt) => `${pt.x},${pt.y}`).join(' ')
))

const areaPoints = computed(() => {
  const pts = plottedPoints.value
  if (pts.length < 2) return ''
  const first = pts[0]
  const last = pts[pts.length - 1]
  return [
    ...pts.map((pt) => `${pt.x},${pt.y}`),
    `${last.x},${PLOT_BOTTOM}`,
    `${first.x},${PLOT_BOTTOM}`,
  ].join(' ')
})

const svgAriaLabel = computed(() => {
  const titlePart = cleanTitle.value || '近期模拟成绩走势'
  const summary = plottedPoints.value.map((pt) => `${pt.label} ${pt.valueText}`).join('，')
  const refPart = referenceLine.value?.label ? `；参考线：${referenceLine.value.label}` : ''
  return `${titlePart}：${summary}${refPart}`
})

const sectionAriaLabel = computed(() => {
  const titlePart = cleanTitle.value || '近期模拟成绩走势'
  if (plottedPoints.value.length < 2) return `${titlePart}：${props.emptyText}`
  return svgAriaLabel.value
})
</script>

<style scoped>
.trend-chart-card {
  padding: 14px 16px;
  border: 1px solid var(--ws-border, #e4e4e7);
  border-radius: 12px;
  background: var(--ws-surface, #ffffff);
  box-shadow: 0 1px 2px rgba(9, 9, 11, 0.04);
}

.chart-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 10px;
}

.chart-title {
  margin: 0;
  color: var(--ws-ink, #09090b);
  font-size: 14px;
  font-weight: 600;
}

.chart-ref-hint {
  color: var(--ws-ink-muted, #71717a);
  font-size: 11.5px;
  font-weight: 500;
}

.trend-svg-wrap {
  width: 100%;
  overflow-x: auto;
}

.trend-svg {
  display: block;
  width: 100%;
  height: auto;
  min-width: 280px;
}

.trend-grid-line {
  stroke: var(--ws-border, #e4e4e7);
  stroke-width: 1;
}

.trend-y-label,
.trend-axis-label {
  fill: var(--ws-ink-muted, #71717a);
  font-size: 10px;
  font-variant-numeric: tabular-nums;
}

.trend-area {
  fill: color-mix(in srgb, var(--ws-primary, #2563eb) 10%, transparent);
}

.trend-reference-line {
  stroke: var(--ws-good-solid, #059669);
  stroke-width: 1.25;
  stroke-opacity: 0.72;
}

.trend-reference-label {
  fill: var(--ws-good-ink, #065f46);
  font-size: 9.5px;
  font-weight: 600;
}

.trend-polyline {
  stroke: var(--ws-primary, #2563eb);
  stroke-width: 2.25;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.trend-point {
  stroke: var(--ws-surface, #ffffff);
  stroke-width: 1.75;
}

.trend-point--good {
  fill: var(--ws-good-solid, #059669);
}

.trend-point--warning {
  fill: var(--ws-warning-solid, #d97706);
}

.trend-point--danger {
  fill: var(--ws-danger-solid, #dc2626);
}

.trend-value-label {
  fill: var(--ws-ink, #09090b);
  font-size: 10px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.chart-empty {
  margin: 0;
  color: var(--ws-ink-muted, #71717a);
  font-size: 13px;
}

@media (max-width: 768px) {
  .trend-chart-card {
    padding: 12px 14px;
  }

  .chart-head {
    flex-wrap: wrap;
  }
}
</style>

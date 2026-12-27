<template>
  <section
    data-testid="ai-review-trend-chart"
    :class="['review-trend-card', { 'is-embedded': embedded }]"
    :aria-label="ariaSummary"
  >
    <header v-if="showHeader" class="rt-header">
      <div class="rt-title-group">
        <h4 class="rt-title">{{ chartTitle }}</h4>
        <span v-if="scopeLabel" class="rt-scope-pill">{{ scopeLabel }}</span>
      </div>
      <div v-if="totalReviews > 0" class="rt-legend" aria-hidden="true">
        <span class="rt-legend-item">
          <i class="rt-swatch rt-swatch--bar" />
          <span>评价量</span>
        </span>
        <span class="rt-legend-item">
          <i class="rt-swatch rt-swatch--school" />
          <span>驾校均分</span>
        </span>
        <span class="rt-legend-item">
          <i class="rt-swatch rt-swatch--coach" />
          <span>教练均分</span>
        </span>
      </div>
    </header>

    <div class="rt-kpi-grid">
      <div class="rt-kpi-chip">
        <span class="rt-kpi-label">评价总数</span>
        <strong class="rt-kpi-value">{{ totalReviews }}<small>条</small></strong>
      </div>
      <div class="rt-kpi-chip">
        <span class="rt-kpi-label">驾校均分</span>
        <strong class="rt-kpi-value">{{ formatDecimal(chart?.avgSchoolStars) }}<small>★</small></strong>
      </div>
      <div class="rt-kpi-chip">
        <span class="rt-kpi-label">教练均分</span>
        <strong class="rt-kpi-value">{{ formatDecimal(chart?.avgCoachStars) }}<small>★</small></strong>
      </div>
      <div class="rt-kpi-chip">
        <span class="rt-kpi-label">双优好评率</span>
        <strong class="rt-kpi-value rt-kpi-value--good">{{ formatDecimal(chart?.positiveRatePct) }}<small>%</small></strong>
      </div>
    </div>

    <template v-if="totalReviews > 0 && plottedBuckets.length > 0">
      <div class="rt-svg-wrap">
        <svg
          class="rt-svg"
          :viewBox="`0 0 ${viewW} ${VIEW_H}`"
          :style="svgMinWidthStyle"
          role="img"
          :aria-label="ariaSummary"
        >
          <line
            v-for="tick in STAR_TICKS"
            :key="tick.star"
            :x1="PAD_L"
            :x2="viewW - PAD_R"
            :y1="tick.y"
            :y2="tick.y"
            class="rt-grid-line"
          />
          <text
            v-for="tick in STAR_TICKS"
            :key="`label-${tick.star}`"
            :x="PAD_L - 6"
            :y="tick.y + 3"
            text-anchor="end"
            class="rt-axis-text"
          >
            {{ tick.label }}
          </text>

          <g v-for="bucket in plottedBuckets" :key="bucket.key">
            <title v-if="bucket.fullLabel !== bucket.label">{{ bucket.fullLabel }}</title>
            <rect
              data-testid="review-trend-bar"
              :x="bucket.barX"
              :y="bucket.barY"
              :width="bucket.barWidth"
              :height="bucket.barHeight"
              rx="4"
              class="rt-bar"
            />
            <text
              v-if="bucket.reviewCount > 0"
              :x="bucket.x"
              :y="bucket.countLabelY"
              text-anchor="middle"
              class="rt-bar-count"
            >
              {{ bucket.reviewCount }}条
            </text>
            <text
              data-testid="review-trend-x-label"
              :x="bucket.x"
              :y="AXIS_Y"
              text-anchor="middle"
              class="rt-axis-text"
            >
              {{ bucket.label }}
            </text>
          </g>

          <polyline
            v-if="schoolRatedPoints.length >= 2"
            data-testid="review-school-line"
            :points="schoolPolyline"
            fill="none"
            class="rt-line rt-line--school"
          />
          <polyline
            v-if="coachRatedPoints.length >= 2"
            data-testid="review-coach-line"
            :points="coachPolyline"
            fill="none"
            class="rt-line rt-line--coach"
          />

          <circle
            v-for="pt in schoolRatedPoints"
            :key="`s-${pt.key}`"
            data-testid="review-school-point"
            :cx="pt.x"
            :cy="pt.schoolY"
            r="3.6"
            class="rt-dot rt-dot--school"
          />
          <circle
            v-for="pt in coachRatedPoints"
            :key="`c-${pt.key}`"
            data-testid="review-coach-point"
            :cx="pt.x"
            :cy="pt.coachY"
            r="3.6"
            class="rt-dot rt-dot--coach"
          />
        </svg>
      </div>

      <div v-if="starRows.length" class="rt-stars-strip" aria-label="综合星级分布">
        <div
          v-for="row in starRows"
          :key="row.stars"
          data-testid="review-star-bucket"
          class="rt-star-row"
        >
          <span class="rt-star-label">{{ row.stars }}星</span>
          <div class="rt-star-track">
            <div class="rt-star-fill" :style="{ width: `${row.widthPct}%` }" />
          </div>
          <span class="rt-star-meta">{{ row.count }}条 ({{ formatDecimal(row.ratioPct) }}%)</span>
        </div>
      </div>
    </template>

    <div v-else data-testid="review-trend-empty" class="rt-empty">
      当前统计周期内暂无学员评价记录
    </div>
  </section>
</template>

<script setup>
import { computed } from 'vue'

const BASE_VIEW_W = 500
const VIEW_H = 176
const PAD_L = 36
const PAD_R = 18
const PAD_T = 18
const PAD_B = 26
const MIN_DENSE_STEP = 46
const PLOT_H = VIEW_H - PAD_T - PAD_B
const PLOT_BOTTOM = VIEW_H - PAD_B
const AXIS_Y = VIEW_H - 8

const props = defineProps({
  chart: {
    type: Object,
    default: () => ({}),
  },
  showHeader: {
    type: Boolean,
    default: true,
  },
  embedded: {
    type: Boolean,
    default: false,
  },
})

function toFiniteNumber(val, fallback = 0) {
  const num = Number(val)
  return Number.isFinite(num) ? num : fallback
}

function round1(val) {
  return Math.round(val * 10) / 10
}

function formatDecimal(val) {
  const num = toFiniteNumber(val, 0)
  const rounded = Math.round((num + Number.EPSILON) * 100) / 100
  return String(rounded)
}

function mapStarY(stars) {
  const clamped = Math.max(1, Math.min(5, toFiniteNumber(stars, 5)))
  const ratio = (5 - clamped) / 4
  return round1(PAD_T + ratio * (PLOT_H - 12))
}

const STAR_TICKS = [
  { star: 5, label: '5★', y: mapStarY(5) },
  { star: 3, label: '3★', y: mapStarY(3) },
  { star: 1, label: '1★', y: mapStarY(1) },
]

const chartTitle = computed(() => {
  const raw = typeof props.chart?.title === 'string' ? props.chart.title.trim() : ''
  return raw || '近期学员评价趋势'
})

const scopeLabel = computed(() => (
  typeof props.chart?.scopeLabel === 'string' ? props.chart.scopeLabel.trim() : ''
))

const totalReviews = computed(() => Math.max(0, Math.trunc(toFiniteNumber(props.chart?.totalReviews, 0))))

function formatAxisLabel(rawLabel, dense) {
  const clean = typeof rawLabel === 'string' && rawLabel.trim() ? rawLabel.trim() : ''
  if (!clean) return ''
  if (dense) {
    const ymMatch = /^(\d{4})-(\d{2})$/.exec(clean)
    if (ymMatch) {
      return `${ymMatch[1].slice(2)}/${ymMatch[2]}`
    }
  }
  return clean
}

const rawPoints = computed(() => (
  Array.isArray(props.chart?.points)
    ? props.chart.points.filter((item) => item && typeof item === 'object')
    : []
))

const viewW = computed(() => {
  const count = rawPoints.value.length
  if (count <= 8) return BASE_VIEW_W
  return Math.max(BASE_VIEW_W, PAD_L + PAD_R + count * MIN_DENSE_STEP)
})

const plotW = computed(() => viewW.value - PAD_L - PAD_R)

const svgMinWidthStyle = computed(() => (
  viewW.value > BASE_VIEW_W ? { minWidth: `${Math.min(viewW.value, 640)}px` } : undefined
))

const plottedBuckets = computed(() => {
  const list = rawPoints.value
  if (!list.length) return []
  const dense = list.length > 8
  const maxCount = Math.max(1, ...list.map((item) => Math.max(0, toFiniteNumber(item.reviewCount, 0))))
  const step = plotW.value / list.length
  const barWidth = round1(Math.max(14, Math.min(34, step * 0.44)))
  const maxBarHeight = PLOT_H * 0.46

  return list.map((item, idx) => {
    const count = Math.max(0, Math.trunc(toFiniteNumber(item.reviewCount, 0)))
    const x = round1(PAD_L + step * idx + step / 2)
    const barHeight = count > 0 ? round1(Math.max(6, (count / maxCount) * maxBarHeight)) : 2
    const barY = round1(PLOT_BOTTOM - barHeight)
    const avgSchool = toFiniteNumber(item.avgSchoolStars, 0)
    const avgCoach = toFiniteNumber(item.avgCoachStars, 0)
    const schoolY = mapStarY(avgSchool > 0 ? avgSchool : avgCoach)
    const coachY = mapStarY(avgCoach > 0 ? avgCoach : avgSchool)
    const candidateTopY = Math.max(PAD_T + 10, barY - 4)
    const nearLine = count > 0
      && (avgSchool > 0 || avgCoach > 0)
      && (Math.abs(candidateTopY - schoolY) < 13 || Math.abs(candidateTopY - coachY) < 13)
    const countLabelY = nearLine ? round1(PLOT_BOTTOM - 3) : candidateTopY
    const fullLabel = typeof item.label === 'string' && item.label.trim() ? item.label.trim() : `#${idx + 1}`
    return {
      key: `${fullLabel}-${idx}`,
      fullLabel,
      label: formatAxisLabel(fullLabel, dense) || fullLabel,
      reviewCount: count,
      x,
      barX: round1(x - barWidth / 2),
      barY,
      barWidth,
      barHeight,
      countLabelY,
      hasRating: count > 0 && (avgSchool > 0 || avgCoach > 0),
      schoolY,
      coachY,
    }
  })
})

const schoolRatedPoints = computed(() => plottedBuckets.value.filter((b) => b.hasRating))
const coachRatedPoints = computed(() => plottedBuckets.value.filter((b) => b.hasRating))

const schoolPolyline = computed(() => (
  schoolRatedPoints.value.map((pt) => `${pt.x},${pt.schoolY}`).join(' ')
))
const coachPolyline = computed(() => (
  coachRatedPoints.value.map((pt) => `${pt.x},${pt.coachY}`).join(' ')
))

const starRows = computed(() => {
  const list = Array.isArray(props.chart?.starDistribution) ? props.chart.starDistribution : []
  if (!list.length) return []
  return list
    .filter((item) => item && typeof item === 'object')
    .map((item) => {
      const ratioPct = Math.max(0, Math.min(100, toFiniteNumber(item.ratioPct, 0)))
      return {
        stars: Math.max(1, Math.min(5, Math.trunc(toFiniteNumber(item.stars, 5)))),
        count: Math.max(0, Math.trunc(toFiniteNumber(item.count, 0))),
        ratioPct,
        widthPct: ratioPct > 0 ? Math.max(4, ratioPct) : 0,
      }
    })
})

const ariaSummary = computed(() => {
  if (totalReviews.value <= 0) {
    return `${chartTitle.value}：暂无学员评价记录`
  }
  return `${chartTitle.value}（${scopeLabel.value || '公开评价'}）：共 ${totalReviews.value} 条评价，驾校均分 ${formatDecimal(props.chart?.avgSchoolStars)} 星，教练均分 ${formatDecimal(props.chart?.avgCoachStars)} 星，好评率 ${formatDecimal(props.chart?.positiveRatePct)}%`
})
</script>

<style scoped>
.review-trend-card {
  display: grid;
  gap: 12px;
  padding: 14px 16px;
  border: 1px solid var(--border, var(--hp-border, #e2e8f0));
  border-radius: 12px;
  background: var(--card, var(--hp-surface, #ffffff));
  color: var(--foreground, var(--hp-ink, #0f172a));
}

.review-trend-card.is-embedded {
  padding: 0;
  border: 0;
  border-radius: 0;
  background: transparent;
}

.rt-header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.rt-title-group {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.rt-title {
  margin: 0;
  font-size: 13.5px;
  font-weight: 700;
  line-height: 1.4;
}

.rt-scope-pill {
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--ws-primary-soft, rgba(59, 130, 246, 0.14));
  color: var(--ws-primary, #2563eb);
  font-size: 11.5px;
  font-weight: 600;
}

.rt-legend {
  display: inline-flex;
  align-items: center;
  gap: 12px;
  color: var(--muted-foreground, #64748b);
  font-size: 11.5px;
}

.rt-legend-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.rt-swatch {
  display: inline-block;
  width: 10px;
  height: 10px;
  border-radius: 3px;
}

.rt-swatch--bar {
  background: rgba(37, 99, 235, 0.28);
  border: 1px solid rgba(37, 99, 235, 0.55);
}

.rt-swatch--school {
  height: 3px;
  border-radius: 999px;
  background: #2563eb;
}

.rt-swatch--coach {
  height: 3px;
  border-radius: 999px;
  background: #059669;
}

.rt-kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 8px;
}

.rt-kpi-chip {
  display: flex;
  flex-direction: column;
  gap: 2px;
  padding: 8px 10px;
  border: 1px solid var(--border, #e2e8f0);
  border-radius: 9px;
  background: rgba(148, 163, 184, 0.06);
}

.rt-kpi-label {
  color: var(--muted-foreground, #64748b);
  font-size: 11.5px;
}

.rt-kpi-value {
  font-size: 15px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
}

.rt-kpi-value small {
  margin-left: 2px;
  font-size: 11.5px;
  font-weight: 600;
  opacity: 0.8;
}

.rt-kpi-value--good {
  color: #059669;
}

.rt-svg-wrap {
  width: 100%;
  overflow-x: auto;
}

.rt-svg {
  display: block;
  width: 100%;
  height: auto;
  max-height: 190px;
  min-width: 300px;
}

.review-trend-card.is-embedded {
  gap: 8px;
  padding: 11px 13px;
}

.review-trend-card.is-embedded .rt-svg {
  max-height: 162px;
}

.rt-grid-line {
  stroke: rgba(148, 163, 184, 0.28);
  stroke-width: 1;
  stroke-dasharray: 3 3;
}

.rt-axis-text {
  fill: var(--muted-foreground, #64748b);
  font-size: 10.5px;
  font-variant-numeric: tabular-nums;
}

.rt-bar {
  fill: rgba(37, 99, 235, 0.2);
  stroke: rgba(37, 99, 235, 0.42);
  stroke-width: 1;
}

.rt-bar-count {
  fill: var(--muted-foreground, #475569);
  font-size: 10px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.rt-line {
  stroke-width: 2.2;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.rt-line--school {
  stroke: #2563eb;
}

.rt-line--coach {
  stroke: #059669;
}

.rt-dot {
  stroke: var(--card, var(--ws-surface, #ffffff));
  stroke-width: 1.5;
}

.rt-dot--school {
  fill: #2563eb;
}

.rt-dot--coach {
  fill: #059669;
}

.rt-stars-strip {
  display: grid;
  gap: 5px;
  padding-top: 4px;
  border-top: 1px solid rgba(148, 163, 184, 0.2);
}

.rt-star-row {
  display: grid;
  grid-template-columns: 32px minmax(0, 1fr) 96px;
  align-items: center;
  gap: 8px;
  font-size: 11.5px;
}

.rt-star-label {
  color: var(--muted-foreground, #64748b);
  font-weight: 600;
}

.rt-star-track {
  height: 6px;
  overflow: hidden;
  border-radius: 999px;
  background: rgba(148, 163, 184, 0.18);
}

.rt-star-fill {
  height: 100%;
  border-radius: 999px;
  background: linear-gradient(90deg, #f59e0b, #fbbf24);
}

.rt-star-meta {
  color: var(--muted-foreground, #64748b);
  text-align: right;
  font-variant-numeric: tabular-nums;
}

.rt-empty {
  padding: 18px 12px;
  border: 1px dashed rgba(148, 163, 184, 0.35);
  border-radius: 10px;
  color: var(--muted-foreground, #64748b);
  font-size: 12.5px;
  text-align: center;
}

@media (max-width: 640px) {
  .rt-kpi-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>

<script setup>
import { computed } from 'vue'
import { Badge } from '@/components/ui/badge'

const props = defineProps({
  baseline: { type: Object, default: null },
  candidate: { type: Object, default: null },
  executionMode: { type: String, default: 'DETERMINISTIC_SIM' },
})

const hasData = computed(() => Boolean(props.baseline))
const arms = computed(() => {
  const list = []
  if (props.baseline) list.push({ role: 'BASELINE', color: '#2563eb', softBg: 'rgba(37, 99, 235, 0.12)', data: props.baseline })
  if (props.candidate) list.push({ role: 'CANDIDATE', color: '#059669', softBg: 'rgba(5, 150, 105, 0.12)', data: props.candidate })
  return list
})

const anySmallSample = computed(() => Boolean(props.baseline?.p95SmallSample || props.candidate?.p95SmallSample))

// SVG plot box
const SVG_W = 640
const SVG_H = 300
const PAD = { top: 28, right: 32, bottom: 44, left: 58 }
const PLOT_W = SVG_W - PAD.left - PAD.right
const PLOT_H = SVG_H - PAD.top - PAD.bottom

function finiteNumberOrNull(val) {
  if (val === null || val === undefined || val === '') return null
  const num = Number(val)
  return Number.isFinite(num) ? num : null
}

const maxP95 = computed(() => {
  const vals = arms.value
    .map((a) => finiteNumberOrNull(a.data?.p95Ms))
    .filter((v) => v !== null && v > 0)
  const rawMax = vals.length ? Math.max(...vals) : 1000
  return Math.max(200, Math.ceil((rawMax * 1.25) / 100) * 100)
})

const maxCostPerCase = computed(() => {
  const vals = arms.value
    .map((a) => finiteNumberOrNull(a.data?.avgCostPerCaseYuan))
    .filter((v) => v !== null && v >= 0)
  const rawMax = vals.length ? Math.max(...vals) : 0.005
  return Math.max(0.0001, rawMax * 1.25)
})

function qualityScore(arm) {
  if (!arm) return 0
  const fact = clamp01(arm.factConsistencyRate)
  const zeroDeg = clamp01(arm.zeroDegradationRate)
  return ((fact + zeroDeg) / 2) * 100
}

function clamp01(v) {
  const num = finiteNumberOrNull(v)
  if (num === null) return 0
  return Math.max(0, Math.min(1, num))
}

function pointCoords(arm) {
  const p95 = finiteNumberOrNull(arm?.p95Ms)
  const safeP95 = p95 !== null && p95 >= 0 ? p95 : maxP95.value * 0.5
  const xRatio = Math.min(1, Math.max(0, safeP95 / maxP95.value))
  const x = PAD.left + xRatio * PLOT_W

  const qPct = qualityScore(arm)
  const yRatio = Math.min(1, Math.max(0, qPct / 100))
  const y = PAD.top + (1 - yRatio) * PLOT_H

  const cost = finiteNumberOrNull(arm?.avgCostPerCaseYuan)
  const costRatio = cost !== null && cost >= 0 && maxCostPerCase.value > 0
    ? Math.min(1, Math.max(0, cost / maxCostPerCase.value))
    : 0.3
  const r = 8 + Math.round(costRatio * 10)
  return { x: Math.round(x * 10) / 10, y: Math.round(y * 10) / 10, r, qPct }
}

const plotPoints = computed(() => arms.value.map((arm) => ({
  ...arm,
  ...pointCoords(arm.data),
})))

const metricRows = computed(() => {
  const base = props.baseline
  const cand = props.candidate
  if (!base) return []

  const p95Max = maxP95.value
  const costMax = maxCostPerCase.value

  return [
    {
      key: 'factConsistencyRate',
      label: '事实一致率',
      higherIsBetter: true,
      baseDisplay: formatPercent(base.factConsistencyRate),
      candDisplay: cand ? formatPercent(cand.factConsistencyRate) : null,
      basePct: clamp01(base.factConsistencyRate) * 100,
      candPct: cand ? clamp01(cand.factConsistencyRate) * 100 : 0,
      deltaText: cand ? formatDeltaPoints(cand.factConsistencyRate, base.factConsistencyRate) : '',
      deltaPositive: cand ? (Number(cand.factConsistencyRate) - Number(base.factConsistencyRate)) >= 0 : true,
    },
    {
      key: 'zeroDegradationRate',
      label: '零降级率',
      higherIsBetter: true,
      baseDisplay: formatPercent(base.zeroDegradationRate),
      candDisplay: cand ? formatPercent(cand.zeroDegradationRate) : null,
      basePct: clamp01(base.zeroDegradationRate) * 100,
      candPct: cand ? clamp01(cand.zeroDegradationRate) * 100 : 0,
      deltaText: cand ? formatDeltaPoints(cand.zeroDegradationRate, base.zeroDegradationRate) : '',
      deltaPositive: cand ? (Number(cand.zeroDegradationRate) - Number(base.zeroDegradationRate)) >= 0 : true,
    },
    {
      key: 'p95Ms',
      label: 'P95 延迟（越低越好）',
      higherIsBetter: false,
      baseDisplay: formatMs(base.p95Ms),
      candDisplay: cand ? formatMs(cand.p95Ms) : null,
      basePct: (() => {
        const v = finiteNumberOrNull(base.p95Ms)
        return v !== null && v >= 0 ? Math.min(100, (v / p95Max) * 100) : 0
      })(),
      candPct: (() => {
        const v = cand ? finiteNumberOrNull(cand.p95Ms) : null
        return v !== null && v >= 0 ? Math.min(100, (v / p95Max) * 100) : 0
      })(),
      deltaText: cand ? formatDeltaPercent(cand.p95Ms, base.p95Ms, true) : '',
      deltaPositive: (() => {
        const c = cand ? finiteNumberOrNull(cand.p95Ms) : null
        const b = finiteNumberOrNull(base.p95Ms)
        return (c !== null && b !== null) ? c <= b : true
      })(),
    },
    {
      key: 'avgCostPerCaseYuan',
      label: '单次 Token 成本（越低越好）',
      higherIsBetter: false,
      baseDisplay: formatYuan(base.avgCostPerCaseYuan),
      candDisplay: cand ? formatYuan(cand.avgCostPerCaseYuan) : null,
      basePct: (() => {
        const v = finiteNumberOrNull(base.avgCostPerCaseYuan)
        return v !== null && v >= 0 ? Math.min(100, (v / costMax) * 100) : 0
      })(),
      candPct: (() => {
        const v = cand ? finiteNumberOrNull(cand.avgCostPerCaseYuan) : null
        return v !== null && v >= 0 ? Math.min(100, (v / costMax) * 100) : 0
      })(),
      deltaText: cand ? formatDeltaPercent(cand.avgCostPerCaseYuan, base.avgCostPerCaseYuan, true) : '',
      deltaPositive: (() => {
        const c = cand ? finiteNumberOrNull(cand.avgCostPerCaseYuan) : null
        const b = finiteNumberOrNull(base.avgCostPerCaseYuan)
        return (c !== null && b !== null) ? c <= b : true
      })(),
    },
  ]
})

function formatPercent(val) {
  const num = finiteNumberOrNull(val)
  if (num === null) return '—'
  return `${(num * 100).toFixed(1)}%`
}

function formatMs(val) {
  const num = finiteNumberOrNull(val)
  if (num === null) return '—'
  return `${Math.round(num)} ms`
}

function formatYuan(val) {
  const num = finiteNumberOrNull(val)
  if (num === null) return '—'
  return `¥${num.toFixed(6)}`
}

function formatDeltaPoints(candVal, baseVal) {
  const c = finiteNumberOrNull(candVal)
  const b = finiteNumberOrNull(baseVal)
  if (c === null || b === null) return ''
  const diff = (c - b) * 100
  if (Math.abs(diff) < 0.05) return '持平'
  return `${diff > 0 ? '+' : ''}${diff.toFixed(1)} pct`
}

function formatDeltaPercent(candVal, baseVal, lowerBetter = false) {
  const c = finiteNumberOrNull(candVal)
  const b = finiteNumberOrNull(baseVal)
  if (c === null || b === null || b === 0) return ''
  const pct = ((c - b) / b) * 100
  if (Math.abs(pct) < 0.5) return '持平'
  const prefix = pct > 0 ? '+' : ''
  const label = lowerBetter && pct < 0 ? '降幅 ' : ''
  return `${label}${prefix}${pct.toFixed(0)}%`
}
</script>

<template>
  <section
    data-testid="eval-arena-quadrant-chart"
    class="rounded-xl border border-border bg-card p-4 space-y-4"
    aria-label="四象限评测对比图"
  >
    <div class="flex flex-wrap items-center justify-between gap-2">
      <div>
        <h3 class="text-sm font-semibold text-foreground">
          四象限质量-效率对比看板
        </h3>
        <p class="text-xs text-muted-foreground">
          纵轴：事实一致率与零降级率均值（越高越优）；横轴：经验 P95 延迟（越左越快）；气泡大小：单次 Token 成本
        </p>
      </div>
      <div class="flex flex-wrap items-center gap-2">
        <Badge
          v-if="anySmallSample"
          variant="outline"
          data-testid="p95-small-sample-badge"
          class="border-amber-300 bg-amber-50 text-amber-800 dark:border-amber-800 dark:bg-amber-950/40 dark:text-amber-300"
        >
          小样本参考(&lt;20)
        </Badge>
        <Badge variant="secondary" class="text-[11px]">
          {{ executionMode === 'LIVE_GEMINI' ? '真实 Gemini 模型' : '内置确定性模拟' }}
        </Badge>
      </div>
    </div>

    <div v-if="!hasData" class="py-8 text-center text-xs text-muted-foreground">
      暂无可视化评测数据，请先选择或触发一次黄金集回放。
    </div>

    <div v-else class="grid grid-cols-1 gap-4 lg:grid-cols-12">
      <!-- Pure SVG 4-Quadrant Scatter Plot -->
      <div class="lg:col-span-7 rounded-lg border border-border/80 bg-muted/20 p-3">
        <svg
          :viewBox="`0 0 ${SVG_W} ${SVG_H}`"
          class="w-full h-auto block"
          role="img"
          aria-label="四象限延迟与质量散点图"
          data-testid="quadrant-svg"
        >
          <!-- Quadrant backgrounds -->
          <!-- Top-Left: Ideal Zone (High Quality + Low Latency) -->
          <rect
            :x="PAD.left"
            :y="PAD.top"
            :width="PLOT_W / 2"
            :height="PLOT_H / 2"
            fill="rgba(16, 185, 129, 0.08)"
          />
          <rect
            :x="PAD.left + PLOT_W / 2"
            :y="PAD.top"
            :width="PLOT_W / 2"
            :height="PLOT_H / 2"
            fill="rgba(59, 130, 246, 0.04)"
          />
          <rect
            :x="PAD.left"
            :y="PAD.top + PLOT_H / 2"
            :width="PLOT_W / 2"
            :height="PLOT_H / 2"
            fill="rgba(245, 158, 11, 0.05)"
          />
          <rect
            :x="PAD.left + PLOT_W / 2"
            :y="PAD.top + PLOT_H / 2"
            :width="PLOT_W / 2"
            :height="PLOT_H / 2"
            fill="rgba(239, 68, 68, 0.05)"
          />

          <!-- Quadrant boundary crosshairs -->
          <line
            :x1="PAD.left"
            :y1="PAD.top + PLOT_H / 2"
            :x2="PAD.left + PLOT_W"
            :y2="PAD.top + PLOT_H / 2"
            stroke="#cbd5e1"
            stroke-dasharray="4 4"
            stroke-width="1"
          />
          <line
            :x1="PAD.left + PLOT_W / 2"
            :y1="PAD.top"
            :x2="PAD.left + PLOT_W / 2"
            :y2="PAD.top + PLOT_H"
            stroke="#cbd5e1"
            stroke-dasharray="4 4"
            stroke-width="1"
          />

          <!-- Outer Axes -->
          <rect
            :x="PAD.left"
            :y="PAD.top"
            :width="PLOT_W"
            :height="PLOT_H"
            fill="none"
            stroke="#94a3b8"
            stroke-width="1"
          />

          <!-- Quadrant Labels -->
          <text :x="PAD.left + 10" :y="PAD.top + 16" font-size="11" fill="#047857" font-weight="600">
            理想区：高质量 · 低延迟
          </text>
          <text :x="PAD.left + PLOT_W - 10" :y="PAD.top + 16" text-anchor="end" font-size="11" fill="#475569">
            高质量 · 较高延迟
          </text>
          <text :x="PAD.left + 10" :y="PAD.top + PLOT_H - 10" font-size="11" fill="#b45309">
            快速但质量待观察
          </text>
          <text :x="PAD.left + PLOT_W - 10" :y="PAD.top + PLOT_H - 10" text-anchor="end" font-size="11" fill="#b91c1c">
            待优化区
          </text>

          <!-- Y Axis Ticks -->
          <text :x="PAD.left - 8" :y="PAD.top + 4" text-anchor="end" font-size="10" fill="#64748b">100%</text>
          <text :x="PAD.left - 8" :y="PAD.top + PLOT_H / 2 + 4" text-anchor="end" font-size="10" fill="#64748b">50%</text>
          <text :x="PAD.left - 8" :y="PAD.top + PLOT_H" text-anchor="end" font-size="10" fill="#64748b">0%</text>

          <!-- X Axis Ticks -->
          <text :x="PAD.left" :y="PAD.top + PLOT_H + 16" text-anchor="middle" font-size="10" fill="#64748b">0 ms</text>
          <text :x="PAD.left + PLOT_W / 2" :y="PAD.top + PLOT_H + 16" text-anchor="middle" font-size="10" fill="#64748b">
            {{ Math.round(maxP95 / 2) }} ms
          </text>
          <text :x="PAD.left + PLOT_W" :y="PAD.top + PLOT_H + 16" text-anchor="middle" font-size="10" fill="#64748b">
            {{ maxP95 }} ms
          </text>
          <text :x="PAD.left + PLOT_W / 2" :y="SVG_H - 8" text-anchor="middle" font-size="11" fill="#475569" font-weight="500">
            经验 P95 延迟（ms）
          </text>

          <!-- Connector line if two arms -->
          <line
            v-if="plotPoints.length === 2"
            :x1="plotPoints[0].x"
            :y1="plotPoints[0].y"
            :x2="plotPoints[1].x"
            :y2="plotPoints[1].y"
            stroke="#94a3b8"
            stroke-width="1.5"
            stroke-dasharray="3 3"
          />

          <!-- Arm Bubbles -->
          <g v-for="(pt, idx) in plotPoints" :key="pt.role">
            <circle
              :cx="pt.x"
              :cy="pt.y"
              :r="pt.r + 5"
              :fill="pt.softBg"
            />
            <circle
              :cx="pt.x"
              :cy="pt.y"
              :r="pt.r"
              :fill="pt.color"
              stroke="#ffffff"
              stroke-width="2"
              :data-testid="`quadrant-point-${pt.role.toLowerCase()}`"
            />
            <text
              :x="pt.x"
              :y="idx === 0 ? pt.y - pt.r - 8 : pt.y + pt.r + 14"
              text-anchor="middle"
              font-size="11"
              font-weight="600"
              :fill="pt.color"
            >
              {{ pt.data.label }} ({{ pt.qPct.toFixed(1) }}% · {{ formatMs(pt.data.p95Ms) }})
            </text>
          </g>
        </svg>

        <!-- Legend -->
        <div class="mt-2 flex flex-wrap items-center gap-4 text-xs text-muted-foreground">
          <div v-for="arm in arms" :key="arm.role" class="flex items-center gap-1.5">
            <span class="inline-block size-2.5 rounded-full" :style="{ backgroundColor: arm.color }" />
            <span class="font-medium text-foreground">{{ arm.data.label }}</span>
            <span class="font-mono text-[11px]">({{ arm.data.orchestration }} · {{ arm.data.modelName }})</span>
          </div>
        </div>
      </div>

      <!-- 4-Dimension Metric Bars -->
      <div class="lg:col-span-5 space-y-3">
        <div
          v-for="row in metricRows"
          :key="row.key"
          :data-testid="`quadrant-metric-${row.key}`"
          class="rounded-lg border border-border bg-background p-3 space-y-2"
        >
          <div class="flex items-center justify-between gap-2 text-xs">
            <span class="font-medium text-foreground">{{ row.label }}</span>
            <span
              v-if="row.deltaText"
              class="rounded px-1.5 py-0.5 text-[11px] font-medium tabular-nums"
              :class="row.deltaPositive
                ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/50 dark:text-emerald-300'
                : 'bg-amber-50 text-amber-800 dark:bg-amber-950/50 dark:text-amber-300'"
            >
              {{ row.deltaText }}
            </span>
          </div>

          <!-- Baseline bar -->
          <div class="space-y-1">
            <div class="flex items-center justify-between text-[11px]">
              <span class="text-muted-foreground truncate max-w-[160px]">基准：{{ baseline?.label }}</span>
              <span class="font-mono font-semibold text-blue-600 dark:text-blue-400 tabular-nums">
                {{ row.baseDisplay }}
              </span>
            </div>
            <div class="h-2 w-full overflow-hidden rounded-full bg-muted">
              <div
                class="h-full rounded-full bg-blue-600 transition-all duration-300"
                :style="{ width: `${Math.max(4, Math.min(100, row.basePct))}%` }"
              />
            </div>
          </div>

          <!-- Candidate bar -->
          <div v-if="candidate" class="space-y-1">
            <div class="flex items-center justify-between text-[11px]">
              <span class="text-muted-foreground truncate max-w-[160px]">对比：{{ candidate?.label }}</span>
              <span class="font-mono font-semibold text-emerald-600 dark:text-emerald-400 tabular-nums">
                {{ row.candDisplay }}
              </span>
            </div>
            <div class="h-2 w-full overflow-hidden rounded-full bg-muted">
              <div
                class="h-full rounded-full bg-emerald-600 transition-all duration-300"
                :style="{ width: `${Math.max(4, Math.min(100, row.candPct))}%` }"
              />
            </div>
          </div>
        </div>
      </div>
    </div>
  </section>
</template>

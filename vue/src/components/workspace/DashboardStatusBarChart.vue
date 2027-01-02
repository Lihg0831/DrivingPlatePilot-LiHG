<template>
  <div
    class="relative w-full select-none"
    :data-theme="isDark ? 'dark' : 'light'"
    :style="{ color: palette.textColor }"
  >
    <div
      data-testid="status-bar-legend"
      class="mb-3 flex flex-wrap items-center justify-center gap-5 text-xs font-medium"
      :style="{ color: palette.textColor }"
    >
      <div
        v-for="(item, idx) in normalizedSeries"
        :key="item.name || idx"
        class="inline-flex items-center gap-1.5"
      >
        <span
          class="inline-block size-2.5 rounded-[3px]"
          :style="{ backgroundColor: resolveSeriesColor(item, idx) }"
          aria-hidden="true"
        />
        <span>{{ item.name }}</span>
      </div>
    </div>

    <div class="relative w-full overflow-x-auto">
      <svg
        data-testid="status-bar-svg"
        class="block h-[312px] w-full min-w-[420px]"
        :viewBox="`0 0 ${VIEW_W} ${VIEW_H}`"
        role="img"
        aria-label="招生、预约与报考状态分布柱状图"
        @mouseleave="clearActive"
      >
        <line
          v-for="tick in yTicks"
          :key="`grid-${tick.value}`"
          :x1="PAD_L"
          :x2="VIEW_W - PAD_R"
          :y1="tick.y"
          :y2="tick.y"
          :stroke="palette.splitLineColor"
          stroke-width="1"
          stroke-dasharray="4 4"
        />

        <line
          :x1="PAD_L"
          :x2="VIEW_W - PAD_R"
          :y1="PLOT_BOTTOM"
          :y2="PLOT_BOTTOM"
          :stroke="palette.axisLineColor"
          stroke-width="1"
        />

        <text
          v-for="tick in yTicks"
          :key="`y-label-${tick.value}`"
          :x="PAD_L - 10"
          :y="tick.y + 4"
          text-anchor="end"
          font-size="11.5"
          :fill="palette.textColor"
          class="tabular-nums"
        >
          {{ tick.value }}
        </text>

        <g
          v-for="(group, gIdx) in categoryGroups"
          :key="`group-${group.label}-${gIdx}`"
          :data-testid="`status-bar-group-${gIdx}`"
          tabindex="0"
          role="group"
          :aria-label="group.ariaLabel"
          class="cursor-pointer outline-none"
          @mouseenter="setActive(gIdx)"
          @focus="setActive(gIdx)"
          @blur="clearActiveIfLeaving(gIdx)"
          @keydown.escape="clearActive"
        >
          <rect
            :x="group.hitX"
            :y="PAD_T"
            :width="group.hitWidth"
            :height="PLOT_H"
            rx="6"
            :fill="activeIndex === gIdx ? palette.hoverBandColor : 'transparent'"
          />

          <path
            v-for="bar in group.bars"
            :key="`bar-${gIdx}-${bar.seriesIndex}`"
            :data-testid="`status-bar-rect-${gIdx}-${bar.seriesIndex}`"
            :d="bar.path"
            :fill="bar.color"
            :opacity="activeIndex === null || activeIndex === gIdx ? 1 : 0.72"
          />

          <text
            :x="group.centerX"
            :y="PLOT_BOTTOM + 18"
            :text-anchor="rotateLabels ? 'end' : 'middle'"
            :transform="rotateLabels ? `rotate(-24 ${group.centerX} ${PLOT_BOTTOM + 18})` : undefined"
            :font-size="rotateLabels ? 11 : 12"
            :fill="palette.axisLabelColor"
            data-testid="status-bar-x-label"
          >
            {{ group.label }}
          </text>
        </g>
      </svg>

      <div
        v-if="activeGroup"
        data-testid="status-bar-tooltip"
        role="status"
        class="pointer-events-none absolute top-3 z-10 min-w-36 rounded-lg border px-3 py-2 text-xs shadow-md transition-opacity"
        :style="{
          left: tooltipLeftPct,
          transform: tooltipTransform,
          backgroundColor: palette.tooltipBg,
          borderColor: palette.tooltipBorder,
          color: palette.tooltipText,
        }"
      >
        <div class="mb-1.5 font-semibold">{{ activeGroup.label }}</div>
        <div class="space-y-1">
          <div
            v-for="bar in activeGroup.bars"
            :key="`tip-${bar.seriesIndex}`"
            class="flex items-center justify-between gap-4 tabular-nums"
          >
            <span class="inline-flex items-center gap-1.5">
              <span
                class="inline-block size-2 rounded-full"
                :style="{ backgroundColor: bar.color }"
                aria-hidden="true"
              />
              <span>{{ bar.seriesName }}</span>
            </span>
            <span class="font-semibold">{{ bar.value }}</span>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, ref } from 'vue'

const VIEW_W = 720
const VIEW_H = 312
const PAD_L = 44
const PAD_R = 20
const PAD_T = 16

const DEFAULT_LIGHT_PALETTE = ['#2563eb', '#059669', '#d97706']
const DEFAULT_DARK_PALETTE = ['#3b82f6', '#10b981', '#f59e0b']

const props = defineProps({
  categories: { type: Array, default: () => [] },
  series: { type: Array, default: () => [] },
  isDark: { type: Boolean, default: false },
  empty: { type: Boolean, default: false },
})

const activeIndex = ref(null)

const safeCategories = computed(() => (
  Array.isArray(props.categories) ? props.categories.map((c) => String(c ?? '')) : []
))

const normalizedSeries = computed(() => (
  Array.isArray(props.series)
    ? props.series.filter((s) => s && typeof s === 'object')
    : []
))

const rotateLabels = computed(() => safeCategories.value.length > 6)
const PAD_B = computed(() => (rotateLabels.value ? 52 : 34))
const PLOT_BOTTOM = computed(() => VIEW_H - PAD_B.value)
const PLOT_H = computed(() => PLOT_BOTTOM.value - PAD_T)
const PLOT_W = VIEW_W - PAD_L - PAD_R

const palette = computed(() => (
  props.isDark
    ? {
        textColor: '#a1a1aa',
        axisLabelColor: '#d4d4d8',
        axisLineColor: '#27272a',
        splitLineColor: 'rgba(63, 63, 70, 0.72)',
        hoverBandColor: 'rgba(255, 255, 255, 0.05)',
        tooltipBg: '#18181f',
        tooltipBorder: '#27272a',
        tooltipText: '#fafafa',
      }
    : {
        textColor: '#52525b',
        axisLabelColor: '#3f3f46',
        axisLineColor: '#e4e4e7',
        splitLineColor: 'rgba(228, 228, 231, 0.9)',
        hoverBandColor: 'rgba(9, 9, 11, 0.04)',
        tooltipBg: '#ffffff',
        tooltipBorder: '#e4e4e7',
        tooltipText: '#09090b',
      }
))

function resolveSeriesColor(item, idx) {
  if (props.isDark) {
    return item.darkColor || DEFAULT_DARK_PALETTE[idx % DEFAULT_DARK_PALETTE.length]
  }
  return item.color || DEFAULT_LIGHT_PALETTE[idx % DEFAULT_LIGHT_PALETTE.length]
}

const maxValue = computed(() => {
  let max = 0
  for (const s of normalizedSeries.value) {
    const arr = Array.isArray(s.data) ? s.data : []
    for (const v of arr) {
      const n = Number(v)
      if (Number.isFinite(n) && n > max) max = n
    }
  }
  return max
})

const yMax = computed(() => {
  const m = maxValue.value
  if (m <= 0) return 4
  if (m <= 4) return 4
  const step = Math.max(1, Math.ceil(m / 4))
  return step * 4
})

const yTicks = computed(() => {
  const top = yMax.value
  const ticks = []
  for (let i = 0; i <= 4; i += 1) {
    const value = Math.round((top / 4) * i)
    const y = Math.round((PLOT_BOTTOM.value - (value / top) * PLOT_H.value) * 10) / 10
    ticks.push({ value, y })
  }
  return ticks
})

function topRoundedBarPath(x, y, width, height) {
  if (height <= 0 || width <= 0) return ''
  const r = Math.min(6, width / 2, height)
  const right = x + width
  const bottom = y + height
  return [
    `M ${x} ${bottom}`,
    `L ${x} ${y + r}`,
    `Q ${x} ${y} ${x + r} ${y}`,
    `L ${right - r} ${y}`,
    `Q ${right} ${y} ${right} ${y + r}`,
    `L ${right} ${bottom}`,
    'Z',
  ].join(' ')
}

const categoryGroups = computed(() => {
  const cats = safeCategories.value
  const seriesList = normalizedSeries.value
  if (!cats.length || !seriesList.length) return []

  const groupStep = PLOT_W / cats.length
  const seriesCount = seriesList.length
  const innerGroupWidth = Math.min(groupStep * 0.72, seriesCount * 36)
  const barGap = seriesCount > 1 ? Math.min(6, innerGroupWidth * 0.08) : 0
  const barWidth = Math.min(
    28,
    Math.max(8, (innerGroupWidth - barGap * (seriesCount - 1)) / seriesCount),
  )
  const totalBarsWidth = barWidth * seriesCount + barGap * (seriesCount - 1)
  const top = yMax.value

  return cats.map((label, cIdx) => {
    const centerX = PAD_L + groupStep * cIdx + groupStep / 2
    const startX = centerX - totalBarsWidth / 2
    const bars = seriesList.map((s, sIdx) => {
      const rawVal = Number(Array.isArray(s.data) ? s.data[cIdx] : 0)
      const value = Number.isFinite(rawVal) && rawVal > 0 ? rawVal : 0
      const ratio = top > 0 ? value / top : 0
      const height = value > 0 ? Math.max(3, ratio * PLOT_H.value) : 0
      const y = PLOT_BOTTOM.value - height
      const x = startX + sIdx * (barWidth + barGap)
      return {
        seriesIndex: sIdx,
        seriesName: s.name || `系列${sIdx + 1}`,
        color: resolveSeriesColor(s, sIdx),
        value,
        x,
        y,
        width: barWidth,
        height,
        path: topRoundedBarPath(x, y, barWidth, height),
      }
    })
    const ariaSummary = bars.map((b) => `${b.seriesName} ${b.value}`).join('，')
    return {
      label,
      centerX,
      hitX: PAD_L + groupStep * cIdx + 2,
      hitWidth: Math.max(8, groupStep - 4),
      bars,
      ariaLabel: `${label}：${ariaSummary}`,
    }
  })
})

const activeGroup = computed(() => {
  if (props.empty || activeIndex.value === null) return null
  return categoryGroups.value[activeIndex.value] || null
})

const tooltipLeftPct = computed(() => {
  const group = activeGroup.value
  if (!group) return '50%'
  const pct = (group.centerX / VIEW_W) * 100
  return `${Math.max(12, Math.min(88, pct)).toFixed(1)}%`
})

const tooltipTransform = computed(() => {
  const group = activeGroup.value
  if (!group) return 'translateX(-50%)'
  const pct = (group.centerX / VIEW_W) * 100
  if (pct < 24) return 'translateX(0%)'
  if (pct > 76) return 'translateX(-100%)'
  return 'translateX(-50%)'
})

function setActive(idx) {
  activeIndex.value = idx
}

function clearActive() {
  activeIndex.value = null
}

function clearActiveIfLeaving(idx) {
  if (activeIndex.value === idx) {
    activeIndex.value = null
  }
}
</script>

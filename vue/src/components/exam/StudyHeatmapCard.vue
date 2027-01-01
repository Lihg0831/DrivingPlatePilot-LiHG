<template>
  <section
    data-testid="study-heatmap-card"
    aria-label="学习打卡与 26 周热力图"
    class="rounded-2xl border border-border bg-card p-4 sm:p-5 text-card-foreground shadow-2xs space-y-4"
  >
    <div class="flex flex-wrap items-start justify-between gap-3">
      <div class="space-y-1">
        <div class="flex flex-wrap items-center gap-2">
          <h3 class="text-sm sm:text-base font-bold text-foreground flex items-center gap-1.5">
            <Flame class="size-4 text-amber-500" aria-hidden="true" />
            <span>每日打卡热力图</span>
          </h3>
          <span
            data-testid="heatmap-today-badge"
            class="inline-flex items-center gap-1 rounded-full px-2.5 py-0.5 text-[11px] font-semibold"
            :class="todayCheckedIn
              ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/45 dark:text-emerald-300'
              : 'bg-secondary text-muted-foreground'"
          >
            {{ todayCheckedIn ? '今日已打卡' : '今日未打卡' }}
          </span>
        </div>
        <p class="text-xs text-muted-foreground">
          近 26 周（182 天）练题与语音听题活跃分布
        </p>
      </div>

      <button
        v-if="showCheckinButton"
        type="button"
        data-testid="study-checkin-btn"
        :disabled="checkinBusy"
        class="inline-flex min-h-[38px] items-center gap-1.5 rounded-xl bg-primary px-3.5 text-xs font-semibold text-primary-foreground hover:opacity-95 disabled:opacity-50 cursor-pointer"
        @click="$emit('checkin')"
      >
        <CalendarCheck2 class="size-3.5" aria-hidden="true" />
        <span>{{ checkinBusy ? '打卡中…' : (todayCheckedIn ? '续记今日学习' : '立即打卡') }}</span>
      </button>
    </div>

    <div class="grid grid-cols-2 gap-2 sm:grid-cols-4">
      <div class="rounded-xl border border-border/70 bg-muted/35 px-3 py-2">
        <div class="text-[11px] text-muted-foreground">当前连续</div>
        <div data-testid="heatmap-current-streak" class="text-base font-bold tabular-nums text-foreground">
          {{ stats.currentStreak }} 天
        </div>
      </div>
      <div class="rounded-xl border border-border/70 bg-muted/35 px-3 py-2">
        <div class="text-[11px] text-muted-foreground">最长连续</div>
        <div class="text-base font-bold tabular-nums text-foreground">
          {{ stats.longestStreak }} 天
        </div>
      </div>
      <div class="rounded-xl border border-border/70 bg-muted/35 px-3 py-2">
        <div class="text-[11px] text-muted-foreground">累计练题</div>
        <div data-testid="heatmap-total-questions" class="text-base font-bold tabular-nums text-foreground">
          {{ stats.totalQuestions }} 题
        </div>
      </div>
      <div class="rounded-xl border border-border/70 bg-muted/35 px-3 py-2">
        <div class="text-[11px] text-muted-foreground">活跃天数</div>
        <div class="text-base font-bold tabular-nums text-foreground">
          {{ stats.activeDays }} 天
        </div>
      </div>
    </div>

    <div class="overflow-x-auto pb-1">
      <svg
        data-testid="study-heatmap-svg"
        viewBox="0 0 420 116"
        class="w-full min-w-[340px] max-w-full h-auto select-none"
        role="img"
        aria-label="最近26周每日学习热力图"
      >
        <text
          v-for="rowLabel in weekdayLabels"
          :key="rowLabel.row"
          x="2"
          :y="12 + rowLabel.row * 15"
          font-size="8.5"
          fill="currentColor"
          class="text-muted-foreground opacity-75"
        >
          {{ rowLabel.text }}
        </text>

        <rect
          v-for="cell in gridCells"
          :key="cell.date"
          data-testid="heatmap-cell"
          :data-date="cell.date"
          :data-level="cell.level"
          :x="24 + cell.col * 15"
          :y="4 + cell.row * 15"
          width="12"
          height="12"
          rx="2.5"
          :fill="levelFill(cell.level)"
          stroke="rgba(148, 163, 184, 0.22)"
          stroke-width="0.6"
        >
          <title>{{ cell.date }}：{{ cell.count }} 题 · {{ cell.studyMinutes }} 分钟</title>
        </rect>
      </svg>
    </div>

    <div class="flex items-center justify-between text-[11px] text-muted-foreground">
      <span>累计学习 {{ stats.totalStudyMinutes }} 分钟</span>
      <div class="flex items-center gap-1.5">
        <span>少</span>
        <span
          v-for="lvl in [0, 1, 2, 3, 4]"
          :key="lvl"
          class="inline-block size-3 rounded-[3px] border border-border/50"
          :style="{ backgroundColor: levelFill(lvl) }"
        />
        <span>多</span>
      </div>
    </div>
  </section>
</template>

<script setup>
import { computed } from 'vue'
import { CalendarCheck2, Flame } from 'lucide-vue-next'

const TOTAL_WEEKS = 26
const DAYS_PER_WEEK = 7
const TOTAL_CELLS = TOTAL_WEEKS * DAYS_PER_WEEK

const LEVEL_COLORS = [
  'var(--ws-neutral-soft, #e4e4e7)',
  '#bbf7d0',
  '#4ade80',
  '#16a34a',
  '#15803d',
]

const props = defineProps({
  heatmap: { type: Object, default: null },
  loading: { type: Boolean, default: false },
  checkinBusy: { type: Boolean, default: false },
  showCheckinButton: { type: Boolean, default: true },
})

defineEmits(['checkin'])

const weekdayLabels = [
  { row: 0, text: '一' },
  { row: 2, text: '三' },
  { row: 4, text: '五' },
  { row: 6, text: '日' },
]

const stats = computed(() => ({
  currentStreak: Number(props.heatmap?.currentStreak || 0),
  longestStreak: Number(props.heatmap?.longestStreak || 0),
  totalQuestions: Number(props.heatmap?.totalQuestions || 0),
  totalStudyMinutes: Number(props.heatmap?.totalStudyMinutes || 0),
  activeDays: Number(props.heatmap?.activeDays || 0),
}))

const todayCheckedIn = computed(() => Boolean(props.heatmap?.todayCheckedIn))

function formatIsoDate(date) {
  const y = date.getFullYear()
  const m = String(date.getMonth() + 1).padStart(2, '0')
  const d = String(date.getDate()).padStart(2, '0')
  return `${y}-${m}-${d}`
}

function buildFallbackCells() {
  const cells = []
  const today = new Date()
  for (let i = TOTAL_CELLS - 1; i >= 0; i -= 1) {
    const d = new Date(today)
    d.setDate(today.getDate() - i)
    cells.push({
      date: formatIsoDate(d),
      count: 0,
      correctCount: 0,
      studyMinutes: 0,
      level: 0,
    })
  }
  return cells
}

const gridCells = computed(() => {
  const raw = Array.isArray(props.heatmap?.cells) && props.heatmap.cells.length > 0
    ? props.heatmap.cells.slice(-TOTAL_CELLS)
    : buildFallbackCells()

  const padded = raw.length < TOTAL_CELLS
    ? [...buildFallbackCells().slice(0, TOTAL_CELLS - raw.length), ...raw]
    : raw

  return padded.map((cell, idx) => ({
    date: cell.date || `day-${idx}`,
    count: Number(cell.count || 0),
    studyMinutes: Number(cell.studyMinutes || 0),
    level: Math.max(0, Math.min(4, Number(cell.level ?? 0))),
    col: Math.floor(idx / DAYS_PER_WEEK),
    row: idx % DAYS_PER_WEEK,
  }))
})

function levelFill(level) {
  return LEVEL_COLORS[Math.max(0, Math.min(4, Number(level || 0)))]
}
</script>

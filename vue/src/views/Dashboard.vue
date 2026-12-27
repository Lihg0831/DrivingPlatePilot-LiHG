<template>
  <div class="space-y-6">
    <WsPageHeader
      title="数据看板"
      :description="pageDescription"
      :badge="store.isAdmin ? '全平台态势' : '本校态势'"
    >
      <template #actions>
        <RoleAgentShortcut
          v-if="store.isSchool"
          :suggestion="{ analysisType: 'OPERATIONS_PULSE', periodDays: 365, label: '智能分析' }"
        />
        <RoleAgentShortcut
          v-if="store.isAdmin"
          :suggestion="{ analysisType: 'PLATFORM_PULSE', periodDays: 365, label: '智能分析' }"
        />

        <Button
          type="button"
          variant="outline"
          size="sm"
          data-testid="dashboard-refresh"
          :disabled="loading || refreshing"
          @click="handleRefresh"
        >
          <RefreshCw
            class="size-3.5"
            :class="{ 'animate-spin': loading || refreshing }"
            aria-hidden="true"
          />
          <span>{{ refreshing ? '刷新中...' : '刷新' }}</span>
        </Button>

        <DropdownMenu>
          <DropdownMenuTrigger as-child>
            <Button
              type="button"
              size="sm"
              data-testid="dashboard-export-trigger"
            >
              <Download class="size-3.5" aria-hidden="true" />
              <span>导出报表</span>
              <ChevronDown class="size-3.5 opacity-80" aria-hidden="true" />
            </Button>
          </DropdownMenuTrigger>
          <DropdownMenuContent align="end" class="w-44">
            <DropdownMenuLabel>快速导出 CSV</DropdownMenuLabel>
            <DropdownMenuSeparator />
            <DropdownMenuItem
              v-for="item in QUICK_EXPORTS"
              :key="item.key"
              :disabled="exportingKeys.has(item.key)"
              @select="runQuickExport(item)"
            >
              <component :is="item.icon" class="size-4" aria-hidden="true" />
              <span>{{ item.label }}</span>
            </DropdownMenuItem>
          </DropdownMenuContent>
        </DropdownMenu>
      </template>
    </WsPageHeader>

    <WsErrorBanner
      v-if="error"
      :message="error"
      :loading="loading"
      test-id="dashboard-error"
      retry-test-id="dashboard-retry"
      @retry="handleRetry"
    />

    <template v-else>
      <section
        aria-label="核心运营指标"
        class="grid grid-cols-1 gap-4 sm:grid-cols-2 xl:grid-cols-4"
      >
        <WsStatCard
          label="学员总数"
          :value="data.studentTotal ?? 0"
          :hint="store.isAdmin ? '全平台在册学员规模' : '本校在册学员规模'"
          tone="primary"
          :loading="loading"
        >
          <template #icon>
            <Users class="size-4" aria-hidden="true" />
          </template>
        </WsStatCard>

        <WsStatCard
          label="模拟考试均分"
          :value="formattedAvgScore"
          hint="理论模拟考试平均得分"
          tone="success"
          :loading="loading"
        >
          <template #icon>
            <GraduationCap class="size-4" aria-hidden="true" />
          </template>
        </WsStatCard>

        <WsStatCard
          label="招生与预约总量"
          :value="enrollmentAndAppointmentTotal"
          :hint="`招生 ${enrollmentTotal} · 预约 ${appointmentTotal}`"
          tone="primary"
          :loading="loading"
        >
          <template #icon>
            <CalendarRange class="size-4" aria-hidden="true" />
          </template>
        </WsStatCard>

        <WsStatCard
          label="考场报考总量"
          :value="examRegTotal"
          hint="各环节考场报考累计"
          tone="warning"
          :loading="loading"
        >
          <template #icon>
            <FileCheck2 class="size-4" aria-hidden="true" />
          </template>
        </WsStatCard>
      </section>

      <Card class="gap-0 overflow-hidden py-0">
        <CardHeader class="flex flex-col gap-3 border-b border-border/70 px-5 py-4 sm:px-6 sm:py-5">
          <div class="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
            <div class="min-w-0 space-y-1">
              <div class="flex items-center gap-2">
                <span class="flex size-7 shrink-0 items-center justify-center rounded-md bg-blue-50 text-blue-700 dark:bg-blue-950/70 dark:text-blue-300">
                  <BarChart3 class="size-4" aria-hidden="true" />
                </span>
                <CardTitle class="text-base leading-snug">招生 / 预约 / 报考状态分布</CardTitle>
              </div>
              <CardDescription>
                按业务状态实时汇总报名审批、练车预约与考场报考处理进展
              </CardDescription>
            </div>

            <div class="flex flex-wrap items-center gap-1.5 sm:shrink-0 sm:justify-end">
              <Badge variant="outline" class="gap-1.5 font-medium tabular-nums">
                <span class="size-2 rounded-full bg-blue-600 dark:bg-blue-400" aria-hidden="true" />
                <span>招生</span>
                <span class="font-semibold">{{ enrollmentTotal }}</span>
              </Badge>
              <Badge variant="outline" class="gap-1.5 font-medium tabular-nums">
                <span class="size-2 rounded-full bg-emerald-600 dark:bg-emerald-400" aria-hidden="true" />
                <span>预约</span>
                <span class="font-semibold">{{ appointmentTotal }}</span>
              </Badge>
              <Badge variant="outline" class="gap-1.5 font-medium tabular-nums">
                <span class="size-2 rounded-full bg-amber-600 dark:bg-amber-400" aria-hidden="true" />
                <span>报考</span>
                <span class="font-semibold">{{ examRegTotal }}</span>
              </Badge>
            </div>
          </div>

          <div
            v-if="!loading && statusPills.length > 0"
            class="flex flex-wrap items-center gap-1.5 pt-1"
          >
            <Badge
              v-for="pill in statusPills"
              :key="pill.key"
              variant="secondary"
              class="gap-1.5 font-normal text-muted-foreground tabular-nums"
            >
              <span>{{ pill.label }}</span>
              <span class="font-semibold text-foreground">{{ pill.count }}</span>
            </Badge>
          </div>
        </CardHeader>

        <CardContent class="p-6">
          <div
            v-if="loading"
            data-testid="dashboard-chart-skeleton"
            class="space-y-4"
          >
            <div class="flex items-center justify-center gap-6">
              <Skeleton class="h-3.5 w-14" />
              <Skeleton class="h-3.5 w-14" />
              <Skeleton class="h-3.5 w-14" />
            </div>
            <Skeleton class="h-[316px] w-full rounded-lg" />
          </div>

          <div v-else class="relative">
            <div
              ref="chartRef"
              data-testid="dashboard-chart"
              class="h-[360px] w-full"
              aria-label="招生、预约与报考状态分布柱状图"
            />
            <WsEmptyState
              v-if="statusPills.length === 0"
              title="暂无状态分布数据"
              description="当前权限范围内尚未产生招生、预约或报考状态记录。"
              class="pointer-events-none absolute inset-0 rounded-lg bg-card/85 backdrop-blur-[1px]"
            />
          </div>
        </CardContent>
      </Card>

      <Card data-testid="dashboard-review-trend-card" class="gap-0 overflow-hidden py-0">
        <CardHeader class="flex flex-col gap-3 border-b border-border/70 px-5 py-4 sm:px-6 sm:py-5">
          <div class="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
            <div class="min-w-0 space-y-1">
              <div class="flex items-center gap-2">
                <span class="flex size-7 shrink-0 items-center justify-center rounded-md bg-amber-50 text-amber-700 dark:bg-amber-950/70 dark:text-amber-300">
                  <Star class="size-4" aria-hidden="true" />
                </span>
                <CardTitle class="text-base leading-snug">学员评价趋势</CardTitle>
              </div>
              <CardDescription>
                按时间窗口汇总学员对驾校与教练的真实星级走势及口碑分布
              </CardDescription>
            </div>

            <div v-if="!loading" class="flex flex-wrap items-center gap-1.5 sm:shrink-0 sm:justify-end">
              <Badge variant="outline" class="gap-1.5 font-medium tabular-nums">
                <span>窗口</span>
                <span class="font-semibold">近 {{ effectiveReviewTrend.windowDays }} 天</span>
              </Badge>
              <Badge variant="outline" class="gap-1.5 font-medium tabular-nums">
                <span>评价数</span>
                <span class="font-semibold">{{ effectiveReviewTrend.totalReviews }}</span>
              </Badge>
            </div>
          </div>
        </CardHeader>

        <CardContent class="p-6">
          <div v-if="loading" class="space-y-4">
            <div class="grid grid-cols-2 gap-3 sm:grid-cols-4">
              <Skeleton class="h-14 w-full rounded-lg" />
              <Skeleton class="h-14 w-full rounded-lg" />
              <Skeleton class="h-14 w-full rounded-lg" />
              <Skeleton class="h-14 w-full rounded-lg" />
            </div>
            <Skeleton class="h-[196px] w-full rounded-lg" />
          </div>
          <ReviewTrendChart
            v-else
            :chart="effectiveReviewTrend"
            embedded
          />
        </CardContent>
      </Card>

      <Card data-testid="dashboard-review-insight-card" class="gap-0 overflow-hidden py-0">
        <CardHeader class="border-b border-border/70 px-5 py-4 sm:px-6 sm:py-5">
          <div class="min-w-0 space-y-1">
            <div class="flex items-center gap-2">
              <span class="flex size-7 shrink-0 items-center justify-center rounded-md bg-blue-50 text-blue-700 dark:bg-blue-950/70 dark:text-blue-300">
                <Sparkles class="size-4" aria-hidden="true" />
              </span>
              <CardTitle class="text-base leading-snug">AI 口碑多维洞察</CardTitle>
            </div>
            <CardDescription>
              {{ store.isAdmin ? '提炼全平台学员评价的 5 维口碑与高频反馈' : '提炼本校学员评价 5 维口碑，快速定位亮点教练与待整改关注项' }}
            </CardDescription>
          </div>
        </CardHeader>

        <CardContent class="space-y-5 p-6">
          <ReviewInsightCard
            :insight="reviewInsight?.primary || null"
            :loading="insightLoading"
            :error="insightError"
            mode="full"
            title="口碑 5 维分析"
            :refreshable="true"
            :refreshing="insightRefreshing"
            :cooldown-seconds="insightCooldown"
            embedded
            @refresh="handleRefreshInsight"
          />

          <div
            v-if="store.isSchool && !insightLoading && (highlightCoaches.length || attentionCoaches.length)"
            data-testid="dashboard-coach-insights"
            class="grid grid-cols-1 gap-4 border-t border-border/70 pt-5 lg:grid-cols-2"
          >
            <div
              v-if="highlightCoaches.length"
              data-testid="dashboard-highlight-coaches"
              class="space-y-2.5 rounded-lg border border-emerald-200/80 bg-emerald-50/40 p-4 dark:border-emerald-900/60 dark:bg-emerald-950/20"
            >
              <h4 class="text-sm font-semibold text-emerald-800 dark:text-emerald-300">
                亮点教练（高星零槽点 Top {{ highlightCoaches.length }}）
              </h4>
              <ul class="space-y-2">
                <li
                  v-for="coach in highlightCoaches"
                  :key="coach.coachId"
                  class="flex flex-wrap items-center justify-between gap-2 rounded-md border border-border/60 bg-card px-3 py-2 text-xs"
                >
                  <div>
                    <span class="font-semibold text-foreground">{{ coach.coachName }}</span>
                    <span class="ml-2 text-muted-foreground tabular-nums">
                      {{ formatCoachStars(coach.avgStars) }}★ · {{ coach.reviewCount }} 条评价
                    </span>
                  </div>
                  <div v-if="coach.topTags?.length" class="flex flex-wrap gap-1">
                    <span
                      v-for="tag in coach.topTags"
                      :key="tag"
                      class="rounded-full bg-emerald-100 px-2 py-0.5 text-[11px] font-medium text-emerald-800 dark:bg-emerald-900/50 dark:text-emerald-200"
                    >{{ tag }}</span>
                  </div>
                </li>
              </ul>
            </div>

            <div
              v-if="attentionCoaches.length"
              data-testid="dashboard-attention-coaches"
              class="space-y-2.5 rounded-lg border border-amber-200/80 bg-amber-50/40 p-4 dark:border-amber-900/60 dark:bg-amber-950/20"
            >
              <h4 class="text-sm font-semibold text-amber-800 dark:text-amber-300">
                待整改关注（低星或含槽点 Top {{ attentionCoaches.length }}）
              </h4>
              <ul class="space-y-2">
                <li
                  v-for="coach in attentionCoaches"
                  :key="coach.coachId"
                  class="flex flex-wrap items-center justify-between gap-2 rounded-md border border-border/60 bg-card px-3 py-2 text-xs"
                >
                  <div>
                    <span class="font-semibold text-foreground">{{ coach.coachName }}</span>
                    <span class="ml-2 text-muted-foreground tabular-nums">
                      {{ formatCoachStars(coach.avgStars) }}★ · {{ coach.reviewCount }} 条评价
                    </span>
                  </div>
                  <div class="flex flex-wrap gap-1">
                    <span
                      v-for="tag in (coach.topTags?.length ? coach.topTags : ['评分偏低待关注'])"
                      :key="tag"
                      class="rounded-full bg-amber-100 px-2 py-0.5 text-[11px] font-medium text-amber-800 dark:bg-amber-900/50 dark:text-amber-200"
                    >{{ tag }}</span>
                  </div>
                </li>
              </ul>
            </div>
          </div>
        </CardContent>
      </Card>
    </template>
  </div>
</template>

<script setup>
import {
  computed,
  nextTick,
  onActivated,
  onBeforeUnmount,
  onDeactivated,
  onMounted,
  reactive,
  ref,
  watch,
} from 'vue'
import { init, use } from 'echarts/core'
import { BarChart } from 'echarts/charts'
import { GridComponent, LegendComponent, TooltipComponent } from 'echarts/components'
import { CanvasRenderer } from 'echarts/renderers'
import {
  BarChart3,
  CalendarClock,
  CalendarRange,
  ChevronDown,
  ClipboardCheck,
  Download,
  FileCheck2,
  GraduationCap,
  RefreshCw,
  Sparkles,
  Star,
  UserCog,
  UserPlus,
  Users,
} from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import {
  refreshWorkspaceReviewInsight,
  reportDashboard,
  reportExportAppointments,
  reportExportEnrollments,
  reportExportExamRegs,
  reportExportTrainings,
  reportExportUsers,
  workspaceReviewInsight,
} from '@/api/biz'
import { isHandledApiError } from '@/api/request'
import ReviewTrendChart from '@/components/ai/ReviewTrendChart.vue'
import RoleAgentShortcut from '@/components/ai/RoleAgentShortcut.vue'
import ReviewInsightCard from '@/components/review/ReviewInsightCard.vue'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import {
  DropdownMenu,
  DropdownMenuContent,
  DropdownMenuItem,
  DropdownMenuLabel,
  DropdownMenuSeparator,
  DropdownMenuTrigger,
} from '@/components/ui/dropdown-menu'
import { Skeleton } from '@/components/ui/skeleton'
import { WsEmptyState, WsErrorBanner, WsPageHeader, WsStatCard } from '@/components/workspace'
import { useWorkspaceTheme } from '@/features/workspace/useWorkspaceTheme'
import { useUserStore } from '@/stores/user'
import { downloadBlob } from '@/utils/download'
import { formatStatus } from '@/utils/labelMaps'

defineOptions({ name: 'WsDashboard' })

const QUICK_EXPORTS = [
  {
    key: 'enrollments',
    label: '导出招生',
    filename: 'enrollments.csv',
    request: reportExportEnrollments,
    icon: UserPlus,
  },
  {
    key: 'appointments',
    label: '导出预约',
    filename: 'appointments.csv',
    request: reportExportAppointments,
    icon: CalendarClock,
  },
  {
    key: 'trainings',
    label: '导出培训',
    filename: 'trainings.csv',
    request: reportExportTrainings,
    icon: ClipboardCheck,
  },
  {
    key: 'exam-regs',
    label: '导出报考',
    filename: 'exam_registrations.csv',
    request: reportExportExamRegs,
    icon: FileCheck2,
  },
  {
    key: 'users',
    label: '导出账号',
    filename: 'users.csv',
    request: reportExportUsers,
    icon: UserCog,
  },
]

const store = useUserStore()
const { isDark } = useWorkspaceTheme()

const chartRef = ref(null)
const loading = ref(true)
const refreshing = ref(false)
const error = ref('')
const exportingKeys = reactive(new Set())
const reviewInsight = ref(null)
const insightLoading = ref(false)
const insightRefreshing = ref(false)
const insightError = ref('')
const insightCooldown = ref(0)

const data = reactive({
  studentTotal: 0,
  mockAvgScore: 0,
  enrollmentByStatus: {},
  appointmentByStatus: {},
  examRegByStatus: {},
  reviewTrend: null,
})

let chart
let chartHostElement = null
let resizeObserver
let windowResizeAttached = false
let isMounted = false
let isActive = false
let hasLoadedOnce = false
let loadEpoch = 0
let insightLoadEpoch = 0
let insightCooldownTimer = null

const highlightCoaches = computed(() => (
  Array.isArray(reviewInsight.value?.highlightCoaches) ? reviewInsight.value.highlightCoaches : []
))
const attentionCoaches = computed(() => (
  Array.isArray(reviewInsight.value?.attentionCoaches) ? reviewInsight.value.attentionCoaches : []
))

function formatCoachStars(val) {
  const num = Number(val)
  return Number.isFinite(num) ? num.toFixed(2) : '0.00'
}

function stopInsightCooldownTimer() {
  if (insightCooldownTimer !== null) {
    clearInterval(insightCooldownTimer)
    insightCooldownTimer = null
  }
}

function startInsightCooldown(seconds) {
  stopInsightCooldownTimer()
  const next = Math.max(0, Math.ceil(Number(seconds) || 0))
  insightCooldown.value = next
  if (next <= 0) return
  insightCooldownTimer = setInterval(() => {
    if (insightCooldown.value <= 1) {
      insightCooldown.value = 0
      stopInsightCooldownTimer()
    } else {
      insightCooldown.value -= 1
    }
  }, 1000)
}

async function loadReviewInsight({ background = false } = {}) {
  if (typeof workspaceReviewInsight !== 'function') return
  const epoch = ++insightLoadEpoch
  if (!background) {
    insightLoading.value = true
    insightError.value = ''
  }
  try {
    const res = await workspaceReviewInsight({ silentError: true })
    if (!isMounted || epoch !== insightLoadEpoch) return
    reviewInsight.value = res && typeof res === 'object' ? res : null
    insightError.value = ''
    if (Number(res?.cooldownRemainingSeconds) > 0) {
      startInsightCooldown(res.cooldownRemainingSeconds)
    }
  } catch (e) {
    if (!isMounted || epoch !== insightLoadEpoch) return
    if (!background) {
      insightError.value = e?.message || '口碑洞察加载失败'
    }
  } finally {
    if (isMounted && epoch === insightLoadEpoch) {
      insightLoading.value = false
    }
  }
}

async function handleRefreshInsight() {
  if (typeof refreshWorkspaceReviewInsight !== 'function' || insightRefreshing.value || insightCooldown.value > 0) return
  const epoch = ++insightLoadEpoch
  insightLoading.value = false
  insightRefreshing.value = true
  insightError.value = ''
  try {
    const res = await refreshWorkspaceReviewInsight()
    if (!isMounted || epoch !== insightLoadEpoch) return
    if (res && typeof res === 'object') {
      reviewInsight.value = res
    }
    const cd = Number(res?.cooldownRemainingSeconds || 0)
    if (cd > 0) {
      startInsightCooldown(cd)
      ElMessage.info?.(`冷却中，请在 ${Math.ceil(cd)} 秒后再试`)
    } else {
      ElMessage.success('口碑洞察已更新')
    }
  } catch (e) {
    if (!isMounted || epoch !== insightLoadEpoch) return
    insightError.value = e?.displayMessage || e?.message || '重新提炼口碑失败'
    if (!isHandledApiError(e)) {
      ElMessage.error(insightError.value)
    }
  } finally {
    if (isMounted && epoch === insightLoadEpoch) {
      insightRefreshing.value = false
    }
  }
}

const pageDescription = computed(() =>
  store.isAdmin ? '全平台招生、培训与考务运行态势总览' : '本校招生、培训与考试准备运行总览',
)

function sumStatusMap(map) {
  return Object.values(map || {}).reduce((acc, value) => acc + (Number(value) || 0), 0)
}

const enrollmentTotal = computed(() => sumStatusMap(data.enrollmentByStatus))
const appointmentTotal = computed(() => sumStatusMap(data.appointmentByStatus))
const examRegTotal = computed(() => sumStatusMap(data.examRegByStatus))
const enrollmentAndAppointmentTotal = computed(() => enrollmentTotal.value + appointmentTotal.value)
const formattedAvgScore = computed(() => {
  const num = Number(data.mockAvgScore ?? 0)
  if (!Number.isFinite(num)) return '0'
  return String(Number(num.toFixed(2)))
})
const effectiveReviewTrend = computed(() => (
  data.reviewTrend && typeof data.reviewTrend === 'object'
    ? data.reviewTrend
    : {
        type: 'review_trend',
        title: '近 90 天学员评价趋势',
        scopeLabel: store.isAdmin ? '全平台学员评价' : '本校学员评价',
        windowDays: 90,
        totalReviews: 0,
        avgSchoolStars: 0,
        avgCoachStars: 0,
        positiveRatePct: 0,
        lowStarCount: 0,
        starDistribution: [],
        points: [],
      }
))

const statusKeys = computed(() => {
  const keys = new Set([
    ...Object.keys(data.enrollmentByStatus || {}),
    ...Object.keys(data.appointmentByStatus || {}),
    ...Object.keys(data.examRegByStatus || {}),
  ])
  return [...keys]
})

const statusPills = computed(() =>
  statusKeys.value.map((key) => ({
    key,
    label: formatStatus(key),
    count:
      Number(data.enrollmentByStatus?.[key] || 0) +
      Number(data.appointmentByStatus?.[key] || 0) +
      Number(data.examRegByStatus?.[key] || 0),
  })),
)

function buildChartOption(dark) {
  const keys = statusKeys.value
  const categories = keys.map((key) => formatStatus(key))
  const textColor = dark ? '#a1a1aa' : '#52525b'
  const axisLabelColor = dark ? '#d4d4d8' : '#3f3f46'
  const axisLineColor = dark ? '#27272a' : '#e4e4e7'
  const splitLineColor = dark ? 'rgba(39, 39, 42, 0.72)' : 'rgba(228, 228, 231, 0.85)'
  const tooltipBg = dark ? '#18181f' : '#ffffff'
  const tooltipBorder = dark ? '#27272a' : '#e4e4e7'
  const tooltipText = dark ? '#fafafa' : '#09090b'
  const palette = dark ? ['#3b82f6', '#10b981', '#f59e0b'] : ['#2563eb', '#059669', '#d97706']

  return {
    color: palette,
    tooltip: {
      trigger: 'axis',
      axisPointer: {
        type: 'shadow',
        shadowStyle: {
          color: dark ? 'rgba(255, 255, 255, 0.04)' : 'rgba(9, 9, 11, 0.04)',
        },
      },
      backgroundColor: tooltipBg,
      borderColor: tooltipBorder,
      borderWidth: 1,
      padding: [10, 14],
      textStyle: {
        color: tooltipText,
        fontSize: 12,
      },
    },
    legend: {
      top: 4,
      left: 'center',
      icon: 'roundRect',
      itemWidth: 10,
      itemHeight: 10,
      itemGap: 20,
      textStyle: {
        color: textColor,
        fontSize: 12,
        fontWeight: 500,
      },
      data: ['招生', '预约', '报考'],
    },
    grid: {
      top: 44,
      left: 40,
      right: 20,
      bottom: categories.length > 6 ? 44 : 28,
      containLabel: true,
    },
    xAxis: {
      type: 'category',
      data: categories,
      axisTick: { show: false },
      axisLine: {
        lineStyle: { color: axisLineColor },
      },
      axisLabel: {
        color: axisLabelColor,
        fontSize: categories.length > 6 ? 11.5 : 12,
        margin: 10,
        interval: 0,
        rotate: categories.length > 6 ? 24 : 0,
      },
    },
    yAxis: {
      type: 'value',
      minInterval: 1,
      axisLine: { show: false },
      axisTick: { show: false },
      axisLabel: {
        color: textColor,
        fontSize: 12,
      },
      splitLine: {
        lineStyle: {
          color: splitLineColor,
          type: 'dashed',
        },
      },
    },
    series: [
      {
        name: '招生',
        type: 'bar',
        barMaxWidth: 28,
        barGap: '24%',
        itemStyle: {
          color: palette[0],
          borderRadius: [6, 6, 0, 0],
        },
        data: keys.map((key) => Number(data.enrollmentByStatus?.[key] || 0)),
      },
      {
        name: '预约',
        type: 'bar',
        barMaxWidth: 28,
        itemStyle: {
          color: palette[1],
          borderRadius: [6, 6, 0, 0],
        },
        data: keys.map((key) => Number(data.appointmentByStatus?.[key] || 0)),
      },
      {
        name: '报考',
        type: 'bar',
        barMaxWidth: 28,
        itemStyle: {
          color: palette[2],
          borderRadius: [6, 6, 0, 0],
        },
        data: keys.map((key) => Number(data.examRegByStatus?.[key] || 0)),
      },
    ],
  }
}

function handleResize() {
  chart?.resize()
}

function detachResizeObserver() {
  if (resizeObserver) {
    resizeObserver.disconnect()
    resizeObserver = undefined
  }
  if (windowResizeAttached && typeof window !== 'undefined') {
    window.removeEventListener('resize', handleResize)
    windowResizeAttached = false
  }
}

function attachResizeObserver() {
  detachResizeObserver()
  if (typeof ResizeObserver === 'function' && chartRef.value) {
    resizeObserver = new ResizeObserver(() => {
      handleResize()
    })
    resizeObserver.observe(chartRef.value)
    return
  }
  if (typeof window !== 'undefined') {
    window.addEventListener('resize', handleResize)
    windowResizeAttached = true
  }
}

function disposeChart() {
  detachResizeObserver()
  if (chart) {
    chart.dispose()
    chart = undefined
  }
  chartHostElement = null
}

function renderChart() {
  if (!chartRef.value) return
  if (!chart || chartHostElement !== chartRef.value) {
    disposeChart()
    use([BarChart, GridComponent, TooltipComponent, LegendComponent, CanvasRenderer])
    chart = init(chartRef.value)
    chartHostElement = chartRef.value
    attachResizeObserver()
  }
  chart.setOption(buildChartOption(isDark.value))
}

function toSafeNumber(value) {
  const num = Number(value ?? 0)
  return Number.isFinite(num) ? num : 0
}

function applyDashboardData(payload) {
  const next = payload && typeof payload === 'object' ? payload : {}
  data.studentTotal = toSafeNumber(next.studentTotal)
  data.mockAvgScore = toSafeNumber(next.mockAvgScore)
  data.enrollmentByStatus =
    next.enrollmentByStatus && typeof next.enrollmentByStatus === 'object'
      ? next.enrollmentByStatus
      : {}
  data.appointmentByStatus =
    next.appointmentByStatus && typeof next.appointmentByStatus === 'object'
      ? next.appointmentByStatus
      : {}
  data.examRegByStatus =
    next.examRegByStatus && typeof next.examRegByStatus === 'object'
      ? next.examRegByStatus
      : {}
  data.reviewTrend =
    next.reviewTrend && typeof next.reviewTrend === 'object'
      ? next.reviewTrend
      : null
}

async function loadDashboard({ background = false, notifyOnError = false } = {}) {
  const epoch = ++loadEpoch
  if (background) {
    refreshing.value = true
  } else {
    error.value = ''
    loading.value = true
    disposeChart()
  }

  try {
    const payload = await reportDashboard()
    if (!isMounted || epoch !== loadEpoch) return
    applyDashboardData(payload)
    hasLoadedOnce = true
    error.value = ''
    loading.value = false
    refreshing.value = false

    await nextTick()
    if (!isMounted || !isActive || epoch !== loadEpoch) return
    renderChart()
  } catch (e) {
    if (!isMounted || epoch !== loadEpoch) return
    refreshing.value = false
    if (background) {
      if (notifyOnError && !isHandledApiError(e)) {
        ElMessage.error(e?.message || '刷新看板失败')
      }
      return
    }
    loading.value = false
    disposeChart()
    error.value = e?.message || '加载看板失败'
  }
}

function handleRetry() {
  void loadDashboard({ background: false })
}

function handleRefresh() {
  if (hasLoadedOnce && !error.value) {
    void loadDashboard({ background: true, notifyOnError: true })
    void loadReviewInsight({ background: true })
    return
  }
  void loadDashboard({ background: false })
  void loadReviewInsight({ background: false })
}

async function runQuickExport(item) {
  if (exportingKeys.has(item.key)) return
  exportingKeys.add(item.key)
  try {
    const blob = await item.request()
    downloadBlob(blob, item.filename)
    ElMessage.success('导出已开始')
  } catch (e) {
    if (!isHandledApiError(e)) {
      ElMessage.error(e?.message || '导出失败')
    }
  } finally {
    exportingKeys.delete(item.key)
  }
}

watch(isDark, (dark) => {
  if (chart && isMounted && isActive && !error.value && !loading.value) {
    chart.setOption(buildChartOption(dark))
  }
})

onMounted(() => {
  isMounted = true
  isActive = true
  void loadDashboard({ background: false })
  void loadReviewInsight({ background: false })
})

onActivated(() => {
  isActive = true
  if (hasLoadedOnce && !error.value) {
    void nextTick().then(() => {
      if (isMounted && isActive && !error.value && !loading.value && hasLoadedOnce) {
        renderChart()
        chart?.resize()
      }
    })
    void loadDashboard({ background: true, notifyOnError: false })
    void loadReviewInsight({ background: true })
  }
})

onDeactivated(() => {
  isActive = false
})

onBeforeUnmount(() => {
  isMounted = false
  isActive = false
  loadEpoch += 1
  insightLoadEpoch += 1
  stopInsightCooldownTimer()
  disposeChart()
})
</script>

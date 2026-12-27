<template>
  <section
    class="agent-panel rounded-xl border border-border bg-card p-5 shadow-xs sm:p-6"
    aria-labelledby="driving-agent-title"
  >
    <div class="panel-head">
      <div class="min-w-0 space-y-1">
        <h2 id="driving-agent-title" class="text-base font-semibold tracking-tight text-foreground sm:text-lg">
          驾考练习建议
        </h2>
        <p class="text-xs text-muted-foreground sm:text-sm">
          结合模拟考试、错题本和交规题库生成科目一/四练习计划
        </p>
      </div>
      <Badge variant="secondary" class="shrink-0 font-medium">数据仅限本人</Badge>
    </div>

    <form class="agent-form mt-5 grid grid-cols-1 gap-3.5 sm:grid-cols-12 sm:items-end" @submit.prevent="generateAsync">
      <div class="space-y-1.5 sm:col-span-4 lg:col-span-3">
        <Label class="text-xs font-medium text-muted-foreground">练习科目</Label>
        <div role="group" aria-label="练习科目" class="grid grid-cols-2 gap-1.5">
          <Button
            type="button"
            size="sm"
            :variant="form.subject === 1 ? 'default' : 'outline'"
            :aria-pressed="form.subject === 1"
            :disabled="entrancesLocked"
            @click="form.subject = 1"
          >
            科目一
          </Button>
          <Button
            type="button"
            size="sm"
            :variant="form.subject === 4 ? 'default' : 'outline'"
            :aria-pressed="form.subject === 4"
            :disabled="entrancesLocked"
            @click="form.subject = 4"
          >
            科目四
          </Button>
        </div>
      </div>

      <div class="space-y-1.5 sm:col-span-4 lg:col-span-2">
        <Label for="driving-agent-window" class="text-xs font-medium text-muted-foreground">统计范围</Label>
        <Select v-model="windowDaysModel" :disabled="entrancesLocked">
          <SelectTrigger id="driving-agent-window" class="h-9 w-full">
            <SelectValue placeholder="选择范围" />
          </SelectTrigger>
          <SelectContent>
            <SelectItem value="7">近 7 天</SelectItem>
            <SelectItem value="30">近 30 天</SelectItem>
            <SelectItem value="90">近 90 天</SelectItem>
            <SelectItem value="180">近 180 天</SelectItem>
            <SelectItem value="365">近 1 年</SelectItem>
          </SelectContent>
        </Select>
      </div>

      <div class="space-y-1.5 sm:col-span-4 lg:col-span-5">
        <div class="flex items-center justify-between gap-2">
          <Label for="driving-agent-goal" class="text-xs font-medium text-muted-foreground">本次目标</Label>
          <span class="text-[11px] text-muted-foreground tabular-nums">{{ form.goal.length }} / 200</span>
        </div>
        <Input
          id="driving-agent-goal"
          v-model="form.goal"
          maxlength="200"
          :disabled="entrancesLocked"
          placeholder="例如：重点练习高速公路和安全驾驶"
          class="h-9"
        />
      </div>

      <div class="sm:col-span-12 lg:col-span-2">
        <Button
          type="button"
          data-testid="driving-agent-async"
          class="generate-button h-9 w-full"
          :disabled="entrancesLocked"
          @click="generateAsync"
        >
          <Loader2 v-if="isActive" class="size-3.5 animate-spin" aria-hidden="true" />
          <Sparkles v-else class="size-3.5" aria-hidden="true" />
          <span>生成建议</span>
        </Button>
      </div>
    </form>

    <div class="prefs-shell mt-3.5 rounded-lg border border-border bg-muted/30">
      <button
        type="button"
        data-testid="student-preferences-toggle"
        class="prefs-toggle flex w-full items-center justify-between gap-3 px-3.5 py-2.5 text-left"
        :aria-expanded="String(prefsOpen)"
        aria-controls="student-preferences-panel"
        @click="prefsOpen = !prefsOpen"
      >
        <span class="flex min-w-0 flex-wrap items-center gap-2">
          <SlidersHorizontal class="size-3.5 shrink-0 text-muted-foreground" aria-hidden="true" />
          <span class="text-xs font-semibold text-foreground">个性化备考设置</span>
          <span class="prefs-summary-chip">{{ preferencesSubtitle }}</span>
        </span>
        <span class="flex shrink-0 items-center gap-1 text-xs text-muted-foreground">
          <span>{{ prefsOpen ? '收起' : '展开' }}</span>
          <ChevronUp v-if="prefsOpen" class="size-3.5" aria-hidden="true" />
          <ChevronDown v-else class="size-3.5" aria-hidden="true" />
        </span>
      </button>

      <div
        v-if="prefsOpen"
        id="student-preferences-panel"
        data-testid="student-preferences-panel"
        class="prefs-body space-y-3.5 border-t border-border px-3.5 py-3.5"
      >
        <div class="grid grid-cols-1 gap-3.5 lg:grid-cols-2">
          <div class="space-y-1.5">
            <div class="flex flex-wrap items-center justify-between gap-2">
              <Label for="student-pref-exam-date" class="text-xs font-medium text-muted-foreground">
                目标考试日期
              </Label>
              <span class="text-[11px] text-muted-foreground">留空自动读取报考日期</span>
            </div>
            <div class="flex flex-wrap items-center gap-2">
              <input
                id="student-pref-exam-date"
                data-testid="pref-exam-date-input"
                type="date"
                :value="preferences.targetExamDate"
                :min="todayStr"
                :max="maxExamDateStr"
                :disabled="entrancesLocked"
                class="prefs-date-input h-8 rounded-md border border-border bg-card px-2.5 text-xs text-foreground"
                @input="onExamDateInput"
              />
              <Button
                v-for="preset in COUNTDOWN_PRESETS"
                :key="preset.days"
                type="button"
                size="sm"
                class="h-7 px-2.5 text-xs"
                :variant="isCountdownPresetActive(preset.days) ? 'default' : 'outline'"
                :aria-pressed="isCountdownPresetActive(preset.days)"
                :data-testid="`pref-countdown-${preset.days}`"
                :disabled="entrancesLocked"
                @click="applyCountdownPreset(preset.days)"
              >
                {{ preset.label }}
              </Button>
              <Button
                v-if="preferences.targetExamDate"
                type="button"
                size="sm"
                variant="ghost"
                class="h-7 px-2 text-xs text-muted-foreground"
                data-testid="pref-exam-date-clear"
                :disabled="entrancesLocked"
                @click="clearExamDate"
              >
                清除日期
              </Button>
            </div>
          </div>

          <div class="space-y-1.5">
            <Label class="text-xs font-medium text-muted-foreground">每日学习时长</Label>
            <div role="group" aria-label="每日学习时长" class="flex flex-wrap gap-1.5">
              <Button
                v-for="minutes in DAILY_MINUTES_OPTIONS"
                :key="minutes"
                type="button"
                size="sm"
                class="h-7 px-2.5 text-xs"
                :variant="preferences.dailyMinutes === minutes ? 'default' : 'outline'"
                :aria-pressed="preferences.dailyMinutes === minutes"
                :data-testid="`pref-minutes-${minutes}`"
                :disabled="entrancesLocked"
                @click="selectDailyMinutes(minutes)"
              >
                {{ minutes }}分钟
              </Button>
            </div>
          </div>

          <div class="space-y-1.5">
            <Label class="text-xs font-medium text-muted-foreground">备考节奏</Label>
            <div role="group" aria-label="备考节奏" class="flex flex-wrap gap-1.5">
              <Button
                v-for="option in STUDY_PACE_CHOICES"
                :key="option.testId"
                type="button"
                size="sm"
                class="h-7 px-2.5 text-xs"
                :variant="preferences.studyPace === option.value ? 'default' : 'outline'"
                :aria-pressed="preferences.studyPace === option.value"
                :data-testid="option.testId"
                :disabled="entrancesLocked"
                @click="selectStudyPace(option.value)"
              >
                {{ option.label }}
              </Button>
            </div>
          </div>

          <div class="space-y-1.5">
            <Label class="text-xs font-medium text-muted-foreground">报告风格</Label>
            <div role="group" aria-label="报告风格" class="flex flex-wrap gap-1.5">
              <Button
                v-for="option in REPORT_STYLE_OPTIONS"
                :key="option.value"
                type="button"
                size="sm"
                class="h-7 px-2.5 text-xs"
                :variant="preferences.reportStyle === option.value ? 'default' : 'outline'"
                :aria-pressed="preferences.reportStyle === option.value"
                :data-testid="`pref-style-${option.value}`"
                :disabled="entrancesLocked"
                @click="selectReportStyle(option.value)"
              >
                {{ option.label }}
              </Button>
            </div>
          </div>
        </div>

        <div class="flex flex-wrap items-end justify-between gap-3 pt-1">
          <div class="space-y-1.5">
            <Label class="text-xs font-medium text-muted-foreground">关注侧重（可多选）</Label>
            <div role="group" aria-label="关注侧重" class="flex flex-wrap gap-1.5">
              <Button
                v-for="option in FOCUS_AREA_OPTIONS"
                :key="option.value"
                type="button"
                size="sm"
                class="h-7 px-2.5 text-xs"
                :variant="preferences.focusAreas.includes(option.value) ? 'default' : 'outline'"
                :aria-pressed="preferences.focusAreas.includes(option.value)"
                :data-testid="`pref-focus-${option.value}`"
                :disabled="entrancesLocked"
                @click="toggleFocusArea(option.value)"
              >
                {{ option.label }}
              </Button>
            </div>
          </div>

          <Button
            type="button"
            size="sm"
            variant="ghost"
            class="h-7 px-2.5 text-xs text-muted-foreground"
            data-testid="student-preferences-reset"
            :disabled="entrancesLocked"
            @click="handleResetPreferences"
          >
            <RotateCcw class="size-3" aria-hidden="true" />
            <span>恢复默认</span>
          </Button>
        </div>
      </div>
    </div>

    <WsErrorBanner
      v-if="errorMessage && mainState !== 'failed'"
      class="mt-4"
      :message="errorMessage"
      :loading="isActive"
      retry-test-id="driving-agent-retry"
      @retry="retryRun"
    />

    <!--
      两栏版式：1200px 以上分两栏（侧栏 320px、吸附），以下自动回落单栏，
      历史栏在 DOM 中排在主列之后，视觉顺序与读屏顺序一致。
    -->
    <div data-testid="driving-agent-layout" class="agent-layout">
      <div data-testid="driving-agent-main" class="agent-layout-main">
        <div
          v-if="mainState === 'loading'"
          class="loading-stage-stack"
        >
          <section
            data-testid="driving-agent-loading"
            class="agent-state-card agent-state-card--loading"
            :class="{ 'agent-state-card--compact': Boolean(dashboardPreview) }"
            aria-live="polite"
          >
            <h3>{{ dashboardPreview ? '实时数据已就绪，正在生成个性化练习建议…' : '正在生成个性化练习建议…' }}</h3>
            <p data-testid="driving-agent-progress-label" class="progress-label">
              {{ loadingProgressLabel }}
            </p>
            <ul
              v-if="recentProgressEvents.length"
              data-testid="driving-agent-progress-events"
              class="progress-steps"
            >
              <li
                v-for="evt in recentProgressEvents"
                :key="`student-progress-${evt.seq}`"
                class="progress-step-pill"
              >
                {{ evt.label }}
              </li>
            </ul>
          </section>

          <AgentDashboardResult
            v-if="dashboardPreview"
            :result="previewPayload"
            role-code="STUDENT"
            :subtitle="studentSubtitle"
            dashboard-test-id="driving-agent-dashboard-preview"
            :streaming-advice="true"
            progress-label="核心数据已就绪，正在结合你的目标生成练习建议…"
          />
        </div>

        <AgentDashboardResult
          v-else-if="mainState === 'result'"
          :result="result"
          role-code="STUDENT"
          :subtitle="studentSubtitle"
          dashboard-test-id="driving-agent-dashboard"
        >
          <template #extra>
            <details
              v-if="referenceSources.length"
              data-testid="driving-agent-references"
              class="references-details"
            >
              <summary class="references-summary">参考交规要点</summary>
              <ul class="references-list">
                <li
                  v-for="(item, index) in referenceSources"
                  :key="`student-ref-${index}`"
                  class="references-item"
                >
                  <span class="ref-subject">{{ item.subjectLabel }}</span>
                  <span class="ref-chapter">{{ item.chapter }}</span>
                </li>
              </ul>
            </details>
          </template>
        </AgentDashboardResult>

        <section
          v-else-if="mainState === 'failed'"
          data-testid="driving-agent-failed"
          class="agent-state-card agent-state-card--failed"
          role="alert"
        >
          <h3>建议生成失败</h3>
          <p class="failed-reason">{{ failureMessage }}</p>
          <p class="failed-guidance">
            下一步建议：请稍后重试，或调整统计范围与练习目标后重新生成；您也可以在右侧历史任务中查看过往练习建议。
          </p>
          <div class="failed-actions">
            <Button
              type="button"
              size="sm"
              data-testid="driving-agent-retry"
              :disabled="entrancesLocked"
              @click="retryRun"
            >
              <RefreshCw class="size-3.5" aria-hidden="true" />
              <span>重新生成</span>
            </Button>
          </div>
        </section>

        <WsEmptyState
          v-else
          title="提交练习目标后生成个性化建议"
          description="选择练习科目与统计范围，点击「生成建议」获取基于你个人错题与模考记录的备考计划。"
          class="rounded-xl border border-dashed border-border bg-muted/20"
        />
      </div>

      <aside data-testid="driving-agent-side" class="agent-layout-side">
        <AgentRunHistory
          agent-type="STUDENT_DRIVING"
          :refresh-key="historyRefreshKey"
          :active-run-id="displayRunId"
          @select="restoreHistoryResult"
          @select-run="selectHistoryRun"
          @select-failed="showHistoryFailure"
          @retry="retryRun"
        />
      </aside>
    </div>
  </section>
</template>

<script setup>
import { computed, inject, onActivated, onMounted, reactive, ref, watch } from 'vue'
import * as vueRouter from 'vue-router'
import { ChevronDown, ChevronUp, Loader2, RefreshCw, RotateCcw, SlidersHorizontal, Sparkles } from 'lucide-vue-next'

import { aiAgentRun } from '@/api/ai'
import AgentRunHistory from '@/components/ai/AgentRunHistory.vue'
import AgentDashboardResult from '@/components/ai/dashboard/AgentDashboardResult.vue'
import { hasAgentReportPayload } from '@/components/ai/dashboard/dashboardFallback'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select'
import { WsEmptyState, WsErrorBanner } from '@/components/workspace'
import {
  COUNTDOWN_PRESETS,
  DAILY_MINUTES_OPTIONS,
  FOCUS_AREA_OPTIONS,
  REPORT_STYLE_OPTIONS,
  STUDY_PACE_OPTIONS,
  buildPreferencesPayload,
  computeMaxExamDate,
  computePresetExamDate,
  formatLocalDate,
  formatPlanBudgetSubtitle,
  formatStudentPreferencesSubtitle,
  loadStudentPreferences,
  resetStudentPreferences,
  saveStudentPreferences,
} from '@/features/agent/studentPreferences'
import {
  publishRunDetailPayload,
  resetGlobalAgentRunTracker,
  useGlobalAgentRunTracker,
} from '@/features/agent/useGlobalAgentRunTracker'
import { STUDENT_DRIVING_AGENT_TYPE, useAgentRunSession } from '@/features/agent/useAgentRunSession'
import { useUserStore } from '@/stores/user'

function resolveOptionalRoute() {
  try {
    if (vueRouter.routeLocationKey) {
      return inject(vueRouter.routeLocationKey, null)
    }
    return typeof vueRouter.useRoute === 'function' ? vueRouter.useRoute() : null
  } catch {
    return null
  }
}

function resolveOptionalRouter() {
  try {
    return typeof vueRouter.useRouter === 'function' ? vueRouter.useRouter() : null
  } catch {
    return null
  }
}

const route = resolveOptionalRoute()
const router = resolveOptionalRouter()
const globalTracker = useGlobalAgentRunTracker()

const DEFAULT_LOADING_LABEL = '正在整理你的学习数据，请稍候…'
const STUDY_PACE_CHOICES = [
  { value: '', label: '自动', testId: 'pref-pace-AUTO' },
  ...STUDY_PACE_OPTIONS.map((item) => ({ ...item, testId: `pref-pace-${item.value}` })),
]

const userStore = useUserStore()
const userPrefsKey = computed(() => {
  const user = userStore.user
  return user?.id ?? user?.userId ?? user?.username ?? ''
})
const studentIdentityKey = computed(() => {
  const identity = userPrefsKey.value || 'anonymous'
  return `${userStore.token || 'anonymous'}:${identity}:STUDENT`
})

function getTodayStr() {
  return formatLocalDate()
}

const todayStr = computed(() => getTodayStr())
const maxExamDateStr = computed(() => computeMaxExamDate(todayStr.value))
const prefsOpen = ref(false)
const preferences = reactive(loadStudentPreferences(userPrefsKey.value, getTodayStr()))

function assignPreferences(next) {
  preferences.targetExamDate = next.targetExamDate
  preferences.dailyMinutes = next.dailyMinutes
  preferences.studyPace = next.studyPace
  preferences.focusAreas = [...next.focusAreas]
  preferences.reportStyle = next.reportStyle
}

function persistPreferences() {
  const saved = saveStudentPreferences(userPrefsKey.value, preferences, getTodayStr())
  assignPreferences(saved)
}

watch(userPrefsKey, (nextKey, prevKey) => {
  assignPreferences(loadStudentPreferences(nextKey, getTodayStr()))
  if (prevKey !== undefined && String(prevKey) !== String(nextKey)) {
    historyResult.value = null
    historyFailure.value = ''
    selectedResultRunId.value = null
    shownResult.value = null
    session.stop()
    resetGlobalAgentRunTracker()
  }
})

function isCountdownPresetActive(days) {
  return Boolean(preferences.targetExamDate) && preferences.targetExamDate === computePresetExamDate(days, getTodayStr())
}

function onExamDateInput(event) {
  const raw = String(event?.target?.value || '').trim()
  preferences.targetExamDate = raw
  persistPreferences()
}

function applyCountdownPreset(days) {
  preferences.targetExamDate = computePresetExamDate(days, getTodayStr())
  persistPreferences()
}

function clearExamDate() {
  preferences.targetExamDate = ''
  persistPreferences()
}

function selectDailyMinutes(minutes) {
  preferences.dailyMinutes = minutes
  persistPreferences()
}

function selectStudyPace(pace) {
  preferences.studyPace = pace
  persistPreferences()
}

function toggleFocusArea(area) {
  const idx = preferences.focusAreas.indexOf(area)
  if (idx >= 0) {
    preferences.focusAreas.splice(idx, 1)
  } else {
    preferences.focusAreas.push(area)
  }
  persistPreferences()
}

function selectReportStyle(style) {
  preferences.reportStyle = style
  persistPreferences()
}

function handleResetPreferences() {
  assignPreferences(resetStudentPreferences(userPrefsKey.value))
}

const preferencesSubtitle = computed(() => formatStudentPreferencesSubtitle(preferences, getTodayStr()))

const form = reactive({
  subject: 1,
  // 页面表单默认 365 天（= 全部历史）；后端缺省同样是 365 天，两者一致。
  windowDays: 365,
  goal: '提升理论考试通过率',
})

const windowDaysModel = computed({
  get: () => String(form.windowDays),
  set: (value) => {
    const parsed = Number(value)
    if (Number.isFinite(parsed) && parsed > 0) {
      form.windowDays = parsed
    }
  },
})

const historyRefreshKey = ref(0)
const historyResult = ref(null)
const historyFailure = ref('')
const selectedResultRunId = ref(null)

const session = useAgentRunSession({
  agentType: STUDENT_DRIVING_AGENT_TYPE,
  pageKey: 'student-driving',
  trackGlobal: true,
  title: () => (form.subject === 4 ? '科目四驾考练习建议' : '科目一驾考练习建议'),
  originPath: () => '/app/my-driving',
  roleCode: () => 'STUDENT',
  identityKey: () => studentIdentityKey.value,
  onHistoryRefresh: () => {
    historyRefreshKey.value += 1
  },
})

// 唯一入口的活动锁：只要有任务在跑或正在恢复，按钮与表单就禁用。
const entrancesLocked = computed(() => session.isActive.value || session.recovering.value)
const isActive = session.isActive
const errorMessage = session.error

const loadingProgressLabel = computed(() => (
  session.progressLabel?.value || DEFAULT_LOADING_LABEL
))
const recentProgressEvents = computed(() => (
  Array.isArray(session.progressEvents?.value) ? session.progressEvents.value.slice(-4) : []
))
const dashboardPreview = computed(() => session.dashboardPreview?.value || null)
const previewPayload = computed(() => (
  dashboardPreview.value
    ? {
        subject: form.subject,
        windowDays: form.windowDays,
        dashboard: dashboardPreview.value,
      }
    : null
))

const shownResult = ref(null)
watch(
  () => session.result.value,
  (payload) => {
    if (payload === undefined) return
    historyResult.value = null
    historyFailure.value = ''
    selectedResultRunId.value = null
    shownResult.value = payload
  },
  { immediate: true },
)
const result = computed(() => historyResult.value || shownResult.value)
const displayRunId = computed(() => (
  historyResult.value ? selectedResultRunId.value : session.activeRunId.value
))
const failureMessage = computed(() => historyFailure.value || errorMessage.value || '')
const mainState = computed(() => {
  if (isActive.value) return 'loading'
  if (result.value && (!failureMessage.value || hasAgentReportPayload(result.value))) return 'result'
  if (failureMessage.value) return 'failed'
  return 'idle'
})

const studentSubtitle = computed(() => {
  const subjectNum = Number(result.value?.subject ?? form.subject)
  const subjectLabel = subjectNum === 4 ? '科目四' : '科目一'
  const days = Number(result.value?.windowDays ?? form.windowDays)
  const windowText = Number.isFinite(days) && days > 0 ? `近 ${days} 天` : '近期'
  let prefSummary = ''
  if (mainState.value === 'loading') {
    prefSummary = preferencesSubtitle.value
  } else if (result.value?.planBudget) {
    prefSummary = formatPlanBudgetSubtitle(result.value.planBudget)
  }
  return prefSummary
    ? `${subjectLabel} · ${windowText}学习概览 · ${prefSummary}`
    : `${subjectLabel} · ${windowText}学习概览`
})

const referenceSources = computed(() => {
  const raw = Array.isArray(result.value?.sources) ? result.value.sources : []
  const seen = new Set()
  const list = []
  for (const entry of raw) {
    if (!entry || typeof entry !== 'object' || Array.isArray(entry)) continue
    const chapter = typeof entry.chapter === 'string' ? entry.chapter.trim() : ''
    const title = typeof entry.title === 'string' ? entry.title.trim() : ''
    const display = chapter || title
    if (!display) continue
    const subjectLabel = Number(entry.subject) === 4 ? '科目四' : '科目一'
    const key = `${subjectLabel}:${display}`
    if (seen.has(key)) continue
    seen.add(key)
    list.push({ subjectLabel, chapter: display })
    if (list.length >= 6) break
  }
  return list
})

/** 学生请求的公开字段集固定为四项基础字段及可选结构化偏好：身份、工具与重试字段一律由服务端推导。 */
function buildPayload() {
  const payload = {
    subject: form.subject,
    windowDays: form.windowDays,
    goal: form.goal.trim() || '提升理论考试通过率',
    topK: 3,
  }
  const prefsPayload = buildPreferencesPayload(preferences, getTodayStr())
  if (prefsPayload) {
    payload.preferences = prefsPayload
  }
  return payload
}

async function generateAsync() {
  if (entrancesLocked.value) return
  historyResult.value = null
  historyFailure.value = ''
  try {
    await session.submitAsync(buildPayload())
  } catch {
    // 错误已经落在 session.error 上，页面只负责展示。
  }
}

/** 显式手动重试：始终是一次新的提交（新 runId），终态绝不会自动重提。 */
async function retryRun() {
  if (entrancesLocked.value) return
  historyResult.value = null
  historyFailure.value = ''
  try {
    await session.retry(buildPayload())
  } catch {
    // 手动重试失败同样只展示错误。
  }
}

function restoreHistoryResult(historyPayload) {
  if (session.isActive.value) return
  historyFailure.value = ''
  if (!historyPayload) selectedResultRunId.value = null
  historyResult.value = historyPayload || null
}

function selectHistoryRun(runId) {
  if (session.isActive.value) return
  selectedResultRunId.value = runId ?? null
}

function showHistoryFailure(detail) {
  if (session.isActive.value) return
  historyResult.value = null
  shownResult.value = null
  selectedResultRunId.value = null
  historyFailure.value = detail?.errorMessage || '历史任务执行失败'
}

async function openTargetRun(runId, preloadedDetail = null) {
  const numericId = Number(runId)
  if (!Number.isInteger(numericId) || numericId <= 0) return
  let detail = preloadedDetail
  if (!detail) {
    try {
      detail = await aiAgentRun(numericId)
    } catch {
      return
    }
  }
  if (!detail) return
  const status = String(detail.status || '').trim().toUpperCase()
  const payload = publishRunDetailPayload(detail)
  if (status === 'FAILED' && Object.keys(payload).length === 0) {
    historyResult.value = null
    shownResult.value = null
    selectedResultRunId.value = null
    historyFailure.value = detail.errorMessage || '任务执行失败'
  } else if (Object.keys(payload).length > 0) {
    historyFailure.value = ''
    selectedResultRunId.value = numericId
    historyResult.value = payload
  }
  historyRefreshKey.value += 1
}

function clearRunIdQueryParam() {
  if (!route?.query?.runId || typeof router?.replace !== 'function') return
  const nextQuery = { ...route.query }
  delete nextQuery.runId
  void router.replace({ path: route.path, query: nextQuery })
}

async function consumeTargetRunIfAny() {
  const pending = globalTracker.consumePendingOpenRun(STUDENT_DRIVING_AGENT_TYPE, studentIdentityKey.value)
  if (pending?.runId) {
    clearRunIdQueryParam()
    await openTargetRun(pending.runId, pending.detail)
    return
  }
  const queryRunId = Number(route?.query?.runId)
  if (Number.isInteger(queryRunId) && queryRunId > 0) {
    clearRunIdQueryParam()
    await openTargetRun(queryRunId, null)
  }
}

watch(
  () => route?.query?.runId,
  () => {
    void consumeTargetRunIfAny()
  },
)

onMounted(() => {
  void session.restore()
  void consumeTargetRunIfAny()
})

onActivated(() => {
  void session.restore()
  void consumeTargetRunIfAny()
})
</script>

<style scoped>
.panel-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
}

.prefs-toggle {
  cursor: pointer;
  background: transparent;
  border: 0;
  font: inherit;
}

.prefs-toggle:focus-visible {
  outline: 2px solid var(--ws-primary, var(--primary));
  outline-offset: -2px;
  border-radius: 8px;
}

.prefs-summary-chip {
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--ws-surface, var(--card));
  border: 1px solid var(--ws-border, var(--border));
  color: var(--ws-ink-secondary, var(--muted-foreground));
  font-size: 11.5px;
  font-weight: 500;
}

.prefs-date-input:focus-visible {
  outline: 2px solid var(--ws-primary, var(--primary));
  outline-offset: 1px;
}

/* 两栏版式：默认单栏；只有 ≥1200px 才让历史进侧栏，窄屏上它仍然只是主列下方的一段。 */
.agent-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 20px;
  margin-top: 20px;
}

.agent-layout-side :deep(.run-history) {
  margin-top: 0;
  border-color: var(--ws-border, var(--border));
  border-radius: 12px;
  background: var(--ws-surface-muted, var(--muted));
}

.agent-layout-side :deep(.history-head h3),
.agent-layout-side :deep(.run-title) {
  color: var(--ws-ink, var(--foreground));
}

.agent-layout-side :deep(.history-head span),
.agent-layout-side :deep(.run-summary),
.agent-layout-side :deep(.run-meta time) {
  color: var(--ws-ink-secondary, var(--muted-foreground));
}

.agent-layout-side :deep(.run-item) {
  border-top-color: var(--ws-border, var(--border));
  border-right-color: var(--ws-border, var(--border));
  border-bottom-color: var(--ws-border, var(--border));
  background: var(--ws-surface, var(--card));
}

.agent-layout-side :deep(.run-item.selected) {
  border-top-color: var(--ws-primary, var(--primary));
  border-right-color: var(--ws-primary, var(--primary));
  border-bottom-color: var(--ws-primary, var(--primary));
  background: var(--ws-primary-soft, var(--accent));
  box-shadow: inset -3px 0 0 var(--ws-primary, var(--primary));
}

@media (min-width: 1200px) {
  .agent-layout {
    grid-template-columns: minmax(0, 1fr) 320px;
    align-items: start;
  }

  .agent-layout-side {
    position: sticky;
    top: 72px;
  }

  .agent-layout-side :deep(.run-list) {
    grid-template-columns: minmax(0, 1fr);
  }
}

.agent-layout-main,
.agent-layout-side {
  min-width: 0;
}

.agent-state-card {
  padding: 20px;
  border: 1px solid var(--ws-border, var(--border));
  border-radius: 12px;
  background: var(--ws-surface-muted, var(--muted));
}

.agent-state-card h3 {
  margin: 0;
  color: var(--ws-ink, var(--foreground));
  font-size: 15px;
  font-weight: 600;
}

.agent-state-card p {
  margin: 8px 0 0;
  color: var(--ws-ink-secondary, var(--muted-foreground));
  font-size: 13.5px;
  line-height: 1.7;
}

.progress-label {
  color: var(--ws-primary, var(--primary)) !important;
  font-weight: 500;
}

.progress-steps {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
  margin: 12px 0 0;
  padding: 0;
  list-style: none;
}

.progress-step-pill {
  padding: 3px 10px;
  border: 1px solid color-mix(in srgb, var(--ws-primary, var(--primary)) 28%, transparent);
  border-radius: 999px;
  background: var(--ws-primary-soft, var(--accent));
  color: var(--ws-primary, var(--primary));
  font-size: 12px;
  line-height: 1.5;
}

.loading-stage-stack {
  display: grid;
  gap: 14px;
}

.agent-state-card--compact {
  padding: 14px 18px;
}

.agent-state-card--failed {
  border-color: color-mix(in srgb, var(--destructive) 36%, transparent);
  background: color-mix(in srgb, var(--destructive) 7%, var(--ws-surface, var(--card)));
}

.failed-reason {
  color: var(--destructive) !important;
  font-weight: 500;
}

.failed-actions {
  margin-top: 14px;
}

.references-details {
  border: 1px solid var(--ws-border, var(--border));
  border-radius: 10px;
  background: var(--ws-surface, var(--card));
}

.references-summary {
  padding: 12px 16px;
  color: var(--ws-ink-secondary, var(--muted-foreground));
  cursor: pointer;
  font-size: 13px;
  font-weight: 600;
  list-style-position: inside;
}

.references-list {
  display: grid;
  gap: 8px;
  margin: 0;
  padding: 0 16px 14px;
  list-style: none;
  border-top: 1px solid var(--ws-border, var(--border));
}

.references-item {
  display: flex;
  align-items: center;
  gap: 10px;
  padding-top: 8px;
  font-size: 13px;
}

.ref-subject {
  flex-shrink: 0;
  padding: 2px 8px;
  border-radius: 999px;
  background: var(--ws-primary-soft, var(--accent));
  color: var(--ws-primary, var(--primary));
  font-size: 11px;
  font-weight: 600;
}

.ref-chapter {
  color: var(--ws-ink, var(--foreground));
}

@media (max-width: 560px) {
  .panel-head {
    flex-direction: column;
  }
}
</style>

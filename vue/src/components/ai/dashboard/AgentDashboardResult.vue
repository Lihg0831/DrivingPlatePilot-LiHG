<template>
  <section
    v-if="useRoleNoDataShell"
    :data-testid="noDataTestId"
    class="dashboard-stack no-data-stack"
  >
    <StatusBannerCard
      :badge="dashboard.statusBadge"
      :subtitle="resolvedSubtitle"
      :degraded="showDegradedBanner"
    />

    <HighlightActionList
      v-if="dashboard.plainActions.length"
      :plain-actions="dashboard.plainActions"
      actions-title="下一步建议"
    />

    <slot name="extra" />
  </section>

  <div
    v-else
    :data-testid="resolvedDashboardTestId"
    class="dashboard-stack"
  >
    <StatusBannerCard
      :badge="dashboard.statusBadge"
      :subtitle="resolvedSubtitle"
      :degraded="showDegradedBanner"
    />

    <template v-if="isCoach">
      <RiskSegmentBar
        v-for="(series, index) in riskSegmentSeries"
        :key="`coach-risk-${series.title}-${index}`"
        :title="series.title"
        :items="series.items"
      />

      <MetricCardStrip :cards="dashboard.metricCards" />

      <SimpleBarChart
        v-for="(series, index) in barChartSeries"
        :key="`coach-bar-${series.title}-${index}`"
        :title="series.title"
        :items="series.items"
      />
    </template>

    <template v-else>
      <MetricCardStrip :cards="dashboard.metricCards" />

      <template
        v-for="(series, index) in dashboard.chartSeries"
        :key="`dashboard-chart-${series.type}-${series.title}-${index}`"
      >
        <RiskSegmentBar
          v-if="series.type === 'risk-segment'"
          :title="series.title"
          :items="series.items"
        />
        <ScoreTrendChart
          v-else-if="series.type === 'line-trend'"
          :title="series.title"
          :items="series.items"
          :reference-value="series.referenceValue"
          :reference-label="series.referenceLabel"
        />
        <SimpleBarChart
          v-else
          :title="series.title"
          :items="series.items"
        />
      </template>
    </template>

    <section
      v-if="!streamingAdvice && quickActions.length"
      data-testid="dashboard-quick-actions"
      class="quick-actions-bar"
      :aria-label="quickActionsAria"
    >
      <span class="quick-actions-label">{{ quickActionsLabel }}</span>
      <div class="quick-actions-list">
        <button
          v-for="(action, index) in quickActions"
          :key="`quick-action-${action.path}-${index}`"
          type="button"
          data-testid="dashboard-quick-action"
          class="quick-action-btn"
          :class="{ 'quick-action-btn--primary': index === 0 }"
          @click="navigateToRoute(action)"
        >
          {{ action.label || quickActionFallback }}
        </button>
      </div>
    </section>

    <HighlightActionList
      v-if="!streamingAdvice"
      :highlights="dashboard.highlights"
      :highlights-title="highlightsTitle"
      :plain-actions="dashboard.plainActions"
      :actions-title="actionsTitle"
      :delivery="deliveryText"
      :delivery-title="deliveryTitle"
      @navigate="navigateToRoute"
      @remind="openRemindDialog"
    />

    <template v-else>
      <HighlightActionList
        v-if="dashboard.highlights.length"
        :highlights="dashboard.highlights"
        :highlights-title="highlightsTitle"
        @navigate="navigateToRoute"
        @remind="openRemindDialog"
      />
      <section
        data-testid="dashboard-ai-streaming"
        class="ai-streaming-card"
        aria-live="polite"
      >
        <div class="ai-streaming-head">
          <span class="ai-streaming-dot" aria-hidden="true" />
          <strong>{{ actionsTitle }}</strong>
          <span class="ai-streaming-status">
            {{ progressLabel || '正在结合以上实时数据生成个性化行动建议…' }}
          </span>
        </div>
        <div class="ai-streaming-skeleton" aria-hidden="true">
          <span class="skeleton-line skeleton-line--wide" />
          <span class="skeleton-line skeleton-line--mid" />
          <span class="skeleton-line skeleton-line--short" />
        </div>
      </section>
    </template>

    <slot name="extra" />
    <RemindDialog
      v-model:open="remindDialogOpen"
      :target="activeRemindTarget"
    />
  </div>
</template>

<script setup>
import { computed, getCurrentInstance, inject, ref } from 'vue'
import { routerKey, useRouter } from 'vue-router'

import RemindDialog from '@/components/workspace/RemindDialog.vue'
import HighlightActionList from './HighlightActionList.vue'
import MetricCardStrip from './MetricCardStrip.vue'
import RiskSegmentBar from './RiskSegmentBar.vue'
import ScoreTrendChart from './ScoreTrendChart.vue'
import SimpleBarChart from './SimpleBarChart.vue'
import StatusBannerCard from './StatusBannerCard.vue'
import { normalizeActionRoute, toAgentDashboardView } from './dashboardFallback'

const ROLE_COPY = {
  STUDENT: {
    highlightsTitle: '薄弱专项提醒',
    actionsTitle: '今天先练这 3 件事',
    deliveryTitle: '查看完整练习计划',
    quickActionsAria: '快捷练习入口',
    quickActionsLabel: '立即去练',
    quickActionFallback: '前往练习',
  },
  COACH: {
    highlightsTitle: '重点关注学员',
    actionsTitle: '近期带教建议',
    deliveryTitle: '查看完整分析说明',
    quickActionsAria: '带教快捷入口',
    quickActionsLabel: '带教快捷入口',
    quickActionFallback: '立即查看',
  },
  SCHOOL: {
    highlightsTitle: '重点异常预警',
    actionsTitle: '近期运营建议',
    deliveryTitle: '查看完整运营报告',
    quickActionsAria: '运营快捷入口',
    quickActionsLabel: '运营快捷入口',
    quickActionFallback: '立即处理',
  },
  ADMIN: {
    highlightsTitle: '平台重点预警',
    actionsTitle: '治理优先事项',
    deliveryTitle: '查看完整分析说明',
    quickActionsAria: '治理快捷入口',
    quickActionsLabel: '治理快捷入口',
    quickActionFallback: '立即查看',
  },
}

const props = defineProps({
  result: { type: Object, default: () => ({}) },
  roleCode: { type: String, default: '' },
  subtitle: { type: String, default: '' },
  dashboardTestId: { type: String, default: '' },
  noDataTestId: { type: String, default: 'role-agent-no-data' },
  streamingAdvice: { type: Boolean, default: false },
  progressLabel: { type: String, default: '' },
})

const emit = defineEmits(['navigate', 'remind'])
const remindDialogOpen = ref(false)
const activeRemindTarget = ref(null)

function openRemindDialog(target) {
  if (!target) return
  activeRemindTarget.value = target
  remindDialogOpen.value = true
  emit('remind', target)
}

function resolveOptionalRouter() {
  try {
    const injected = routerKey ? inject(routerKey, null) : null
    if (injected) return injected
    const mockedGlobal = getCurrentInstance()?.proxy?.$router
    if (mockedGlobal) return mockedGlobal
    if (typeof useRouter === 'function' && !String(useRouter).includes('inject(')) {
      return useRouter() || null
    }
    return null
  } catch {
    return null
  }
}

const router = resolveOptionalRouter()

const rawResult = computed(() => (
  props.result && typeof props.result === 'object' && !Array.isArray(props.result) ? props.result : {}
))

const effectivePayload = computed(() => {
  const raw = rawResult.value
  const inner = raw.result && typeof raw.result === 'object' && !Array.isArray(raw.result)
    ? raw.result
    : null
  if (!inner) return raw
  return {
    ...inner,
    delivery: inner.delivery ?? raw.delivery,
    degraded: inner.degraded ?? raw.degraded,
    status: inner.status ?? raw.status,
    scopeLabel: inner.scopeLabel ?? raw.scopeLabel,
    dataAsOf: inner.dataAsOf ?? raw.dataAsOf,
    generatedAt: inner.generatedAt ?? raw.generatedAt,
    subject: inner.subject ?? raw.subject,
    windowDays: inner.windowDays ?? raw.windowDays,
    agentType: inner.agentType ?? raw.agentType,
  }
})

const normalizedRole = computed(() => {
  const explicit = String(props.roleCode || '').trim().toUpperCase()
  if (explicit) return explicit
  const agentType = String(effectivePayload.value.agentType || '').trim().toUpperCase()
  if (agentType === 'STUDENT_DRIVING') return 'STUDENT'
  if (agentType === 'COACH_TEACHING') return 'COACH'
  if (agentType === 'SCHOOL_OPERATION') return 'SCHOOL'
  if (agentType === 'ADMIN_GOVERNANCE') return 'ADMIN'
  return ''
})

const isStudent = computed(() => normalizedRole.value === 'STUDENT')
const isCoach = computed(() => normalizedRole.value === 'COACH')

const dashboard = computed(() => toAgentDashboardView(rawResult.value, normalizedRole.value))

const quickActions = computed(() => (
  Array.isArray(dashboard.value.quickActions)
    ? dashboard.value.quickActions.map((item) => normalizeActionRoute(item)).filter(Boolean)
    : []
))

function navigateToRoute(route) {
  const safe = normalizeActionRoute(route)
  if (!safe) return
  emit('navigate', safe)
  if (router && typeof router.push === 'function') {
    router.push({ path: safe.path, query: safe.query })
  }
}

const deliveryText = computed(() => {
  const raw = typeof effectivePayload.value.delivery === 'string' ? effectivePayload.value.delivery : ''
  if (!raw) return ''
  return raw.replace(/^[ \t]*\[降级\][^\r\n]*(?:\r?\n)*/gm, '').trimStart()
})

const isNoData = computed(() => (
  effectivePayload.value.resultState === 'NO_DATA'
  || effectivePayload.value.status === 'NO_DATA'
  || dashboard.value.statusBadge?.level === 'NO_DATA'
))

const useRoleNoDataShell = computed(() => !isStudent.value && isNoData.value)

const resolvedDashboardTestId = computed(() => {
  if (props.dashboardTestId) return props.dashboardTestId
  return isStudent.value ? 'driving-agent-dashboard' : 'role-agent-dashboard'
})

const isDegraded = computed(() => (
  Boolean(effectivePayload.value.degraded)
  || effectivePayload.value.resultState === 'PARTIAL'
  || effectivePayload.value.status === 'DEGRADED'
))

const showDegradedBanner = computed(() => false)

const riskSegmentSeries = computed(() => (
  (dashboard.value.chartSeries || []).filter((series) => series.type === 'risk-segment')
))
const barChartSeries = computed(() => (
  (dashboard.value.chartSeries || []).filter((series) => series.type !== 'risk-segment')
))

const roleCopy = computed(() => ROLE_COPY[normalizedRole.value] || ROLE_COPY.COACH)
const highlightsTitle = computed(() => roleCopy.value.highlightsTitle)
const actionsTitle = computed(() => roleCopy.value.actionsTitle)
const deliveryTitle = computed(() => roleCopy.value.deliveryTitle)
const quickActionsAria = computed(() => roleCopy.value.quickActionsAria || '快捷操作入口')
const quickActionsLabel = computed(() => roleCopy.value.quickActionsLabel || '快捷入口')
const quickActionFallback = computed(() => roleCopy.value.quickActionFallback || '立即查看')

const resolvedSubtitle = computed(() => {
  const custom = typeof props.subtitle === 'string' ? props.subtitle.trim() : ''
  if (custom) return custom
  if (isStudent.value) {
    const subjectNum = Number(effectivePayload.value.subject)
    const subjectLabel = subjectNum === 4 ? '科目四' : '科目一'
    const days = Number(effectivePayload.value.windowDays)
    const windowText = Number.isFinite(days) && days > 0 ? `近 ${days} 天` : '近期'
    return `${subjectLabel} · ${windowText}学习概览`
  }
  const parts = []
  const scope = safePublicText(effectivePayload.value.scopeLabel)
  if (scope) parts.push(scope)
  const timestamp = effectivePayload.value.coverage?.dataAsOf
    || effectivePayload.value.dataAsOf
    || effectivePayload.value.generatedAt
  const formattedTime = formatDateTime(timestamp)
  if (formattedTime) parts.push(`更新于 ${formattedTime}`)
  return parts.join(' · ')
})

function safePublicText(value) {
  if (typeof value !== 'string') return ''
  const text = value.trim()
  if (!text) return ''
  if (/(?:手机号|手机号码|身份证|证件号码|驾驶证|提示词|原始(?:数据|json)?)/i.test(text)) return ''
  if (/\b(?:studentId|coachId|userId|phone|mobile|certificate|license|prompt|raw)\b/i.test(text)) return ''
  if (/1[3-9]\d{9}/.test(text)) return ''
  return text
}

function formatDateTime(value) {
  if (!value) return ''
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return ''
  return new Intl.DateTimeFormat('zh-CN', {
    year: 'numeric',
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  }).format(date)
}
</script>

<style scoped>
.dashboard-stack {
  display: grid;
  gap: 14px;
  min-width: 0;
}

.quick-actions-bar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px 14px;
  padding: 12px 16px;
  border: 1px solid var(--ws-border, #e4e4e7);
  border-radius: 12px;
  background: var(--ws-surface, #ffffff);
  box-shadow: 0 1px 2px rgba(9, 9, 11, 0.04);
}

.quick-actions-label {
  color: var(--ws-ink-secondary, #52525b);
  font-size: 13px;
  font-weight: 600;
}

.quick-actions-list {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.quick-action-btn {
  padding: 6px 12px;
  border: 1px solid var(--ws-border, #e4e4e7);
  border-radius: 8px;
  background: var(--ws-surface, #ffffff);
  color: var(--ws-ink, #09090b);
  cursor: pointer;
  font: inherit;
  font-size: 12.5px;
  font-weight: 600;
  line-height: 1.4;
  transition: border-color 0.15s ease, background-color 0.15s ease, color 0.15s ease;
}

.quick-action-btn:hover {
  border-color: var(--ws-primary, #2563eb);
  background: var(--ws-primary-soft, #eff6ff);
  color: var(--ws-primary, #2563eb);
}

.quick-action-btn--primary {
  border-color: var(--ws-primary, #2563eb);
  background: var(--ws-primary, #2563eb);
  color: #ffffff;
}

.quick-action-btn--primary:hover {
  background: color-mix(in srgb, var(--ws-primary, #2563eb) 88%, #000000);
  color: #ffffff;
}

.quick-action-btn:focus-visible {
  outline: 2px solid var(--ws-primary, #2563eb);
  outline-offset: 2px;
}

.ai-streaming-card {
  padding: 16px 18px;
  border: 1px dashed color-mix(in srgb, var(--ws-primary, #2563eb) 42%, transparent);
  border-radius: 12px;
  background: var(--ws-primary-soft, #eff6ff);
  display: grid;
  gap: 10px;
}

.ai-streaming-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  font-size: 14px;
  color: var(--ws-ink, #09090b);
}

.ai-streaming-dot {
  width: 8px;
  height: 8px;
  border-radius: 50%;
  background: var(--ws-primary, #2563eb);
  animation: ydt-pulse 1.4s ease-in-out infinite;
}

.ai-streaming-status {
  font-size: 13px;
  color: var(--ws-primary, #2563eb);
}

.ai-streaming-skeleton {
  display: grid;
  gap: 8px;
}

.skeleton-line {
  display: block;
  height: 11px;
  border-radius: 6px;
  background: linear-gradient(
    90deg,
    color-mix(in srgb, var(--ws-primary, #2563eb) 18%, transparent) 25%,
    color-mix(in srgb, var(--ws-primary, #2563eb) 8%, transparent) 50%,
    color-mix(in srgb, var(--ws-primary, #2563eb) 18%, transparent) 75%
  );
  background-size: 200% 100%;
  animation: ydt-shimmer 1.6s linear infinite;
}

.skeleton-line--wide {
  width: 92%;
}

.skeleton-line--mid {
  width: 76%;
}

.skeleton-line--short {
  width: 54%;
}

@keyframes ydt-pulse {
  0%, 100% { opacity: 1; transform: scale(1); }
  50% { opacity: 0.45; transform: scale(0.85); }
}

@keyframes ydt-shimmer {
  0% { background-position: 200% 0; }
  100% { background-position: -200% 0; }
}

@media (max-width: 768px) {
  .dashboard-stack {
    gap: 12px;
  }
}
</style>

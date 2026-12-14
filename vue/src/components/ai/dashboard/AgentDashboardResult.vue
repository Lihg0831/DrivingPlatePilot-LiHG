<template>
  <section
    v-if="useRoleNoDataShell"
    :data-testid="noDataTestId"
    class="dashboard-stack no-data-stack"
  >
    <StatusBannerCard
      :badge="dashboard.statusBadge"
      :subtitle="resolvedSubtitle"
      :degraded="isDegraded"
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
      :degraded="isDegraded"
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
        <SimpleBarChart
          v-else
          :title="series.title"
          :items="series.items"
        />
      </template>
    </template>

    <HighlightActionList
      :highlights="dashboard.highlights"
      :highlights-title="highlightsTitle"
      :plain-actions="dashboard.plainActions"
      :actions-title="actionsTitle"
      :delivery="deliveryText"
      :delivery-title="deliveryTitle"
    />

    <slot name="extra" />
  </div>
</template>

<script setup>
import { computed } from 'vue'

import HighlightActionList from './HighlightActionList.vue'
import MetricCardStrip from './MetricCardStrip.vue'
import RiskSegmentBar from './RiskSegmentBar.vue'
import SimpleBarChart from './SimpleBarChart.vue'
import StatusBannerCard from './StatusBannerCard.vue'
import { toAgentDashboardView } from './dashboardFallback'

const ROLE_COPY = {
  STUDENT: {
    highlightsTitle: '薄弱专项提醒',
    actionsTitle: '今天先练这 3 件事',
    deliveryTitle: '查看完整练习计划',
  },
  COACH: {
    highlightsTitle: '重点关注学员',
    actionsTitle: '近期带教建议',
    deliveryTitle: '查看完整分析说明',
  },
  SCHOOL: {
    highlightsTitle: '重点异常预警',
    actionsTitle: '近期运营建议',
    deliveryTitle: '查看完整运营报告',
  },
  ADMIN: {
    highlightsTitle: '平台重点预警',
    actionsTitle: '治理优先事项',
    deliveryTitle: '查看完整分析说明',
  },
}

const props = defineProps({
  result: { type: Object, default: () => ({}) },
  roleCode: { type: String, default: '' },
  subtitle: { type: String, default: '' },
  dashboardTestId: { type: String, default: '' },
  noDataTestId: { type: String, default: 'role-agent-no-data' },
})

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

const deliveryText = computed(() => (
  typeof effectivePayload.value.delivery === 'string' ? effectivePayload.value.delivery : ''
))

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

@media (max-width: 768px) {
  .dashboard-stack {
    gap: 12px;
  }
}
</style>

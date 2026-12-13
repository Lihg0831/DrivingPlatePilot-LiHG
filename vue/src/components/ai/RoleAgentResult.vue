<template>
  <section class="role-agent-result" aria-live="polite">
    <div
      v-if="isAdmin"
      role="tablist"
      data-testid="role-agent-admin-tabs"
      class="admin-result-tabs"
      aria-label="管理员结果视图切换"
    >
      <button
        type="button"
        role="tab"
        data-testid="admin-tab-report"
        class="admin-tab-btn"
        :class="{ 'is-active': activeTab === 'report' }"
        :aria-selected="activeTab === 'report'"
        @click="activeTab = 'report'"
      >
        平台经营概览
      </button>
      <button
        type="button"
        role="tab"
        data-testid="admin-tab-diagnostics"
        class="admin-tab-btn"
        :class="{ 'is-active': activeTab === 'diagnostics' }"
        :aria-selected="activeTab === 'diagnostics'"
        @click="activeTab = 'diagnostics'"
      >
        运行诊断可视化
      </button>
    </div>

    <AdminRunDiagnostics
      v-if="isAdmin && activeTab === 'diagnostics'"
      :run-id="runId"
      :fallback-orchestration="orchestration"
      :fallback-trajectory="trajectory"
    />

    <template v-else>
      <section
        v-if="isNoData"
        data-testid="role-agent-no-data"
        class="dashboard-stack no-data-stack"
      >
        <StatusBannerCard
          :badge="dashboard.statusBadge"
          :subtitle="plainScopeSubtitle"
          :degraded="isDegraded"
        />

        <HighlightActionList
          v-if="dashboard.plainActions.length"
          :plain-actions="dashboard.plainActions"
          actions-title="下一步建议"
        />
      </section>

      <div
        v-else
        data-testid="role-agent-dashboard"
        class="dashboard-stack"
      >
        <StatusBannerCard
          :badge="dashboard.statusBadge"
          :subtitle="plainScopeSubtitle"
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
            :key="`role-chart-${series.type}-${series.title}-${index}`"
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
          :highlights-title="highlightsTitleForRole"
          :plain-actions="dashboard.plainActions"
          :actions-title="actionsTitleForRole"
          :delivery="deliveryText"
          :delivery-title="deliveryTitleForRole"
        />
      </div>
    </template>
  </section>
</template>

<script setup>
import { computed, ref, watch } from 'vue'

import AdminRunDiagnostics from './diagnostics/AdminRunDiagnostics.vue'
import HighlightActionList from './dashboard/HighlightActionList.vue'
import MetricCardStrip from './dashboard/MetricCardStrip.vue'
import RiskSegmentBar from './dashboard/RiskSegmentBar.vue'
import SimpleBarChart from './dashboard/SimpleBarChart.vue'
import StatusBannerCard from './dashboard/StatusBannerCard.vue'
import { resolveRoleDashboard } from './dashboard/dashboardFallback'

const ROLE_COPY = {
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
  runId: { type: [Number, String], default: null },
})

const normalizedRole = computed(() => String(props.roleCode || '').trim().toUpperCase())
const isAdmin = computed(() => normalizedRole.value === 'ADMIN')
const isCoach = computed(() => normalizedRole.value === 'COACH')
const activeTab = ref('report')

watch(
  () => props.roleCode,
  () => {
    if (!isAdmin.value) activeTab.value = 'report'
  },
)

const result = computed(() => (props.result && typeof props.result === 'object' ? props.result : {}))
const dashboard = computed(() => resolveRoleDashboard(result.value, normalizedRole.value))
const deliveryText = computed(() => (typeof result.value.delivery === 'string' ? result.value.delivery : ''))
const orchestration = computed(() => (
  result.value.orchestration && typeof result.value.orchestration === 'object' && !Array.isArray(result.value.orchestration)
    ? result.value.orchestration
    : null
))
const trajectory = computed(() => (Array.isArray(result.value.trajectory) ? result.value.trajectory : []))

const isNoData = computed(() => (
  result.value.resultState === 'NO_DATA'
  || dashboard.value.statusBadge?.level === 'NO_DATA'
))
const isDegraded = computed(() => (
  Boolean(result.value.degraded)
  || result.value.resultState === 'PARTIAL'
))

const riskSegmentSeries = computed(() => (
  (dashboard.value.chartSeries || []).filter((series) => series.type === 'risk-segment')
))
const barChartSeries = computed(() => (
  (dashboard.value.chartSeries || []).filter((series) => series.type !== 'risk-segment')
))

const roleCopy = computed(() => ROLE_COPY[normalizedRole.value] || ROLE_COPY.COACH)
const highlightsTitleForRole = computed(() => roleCopy.value.highlightsTitle)
const actionsTitleForRole = computed(() => roleCopy.value.actionsTitle)
const deliveryTitleForRole = computed(() => roleCopy.value.deliveryTitle)

const plainScopeSubtitle = computed(() => {
  const parts = []
  const scope = safePublicText(result.value.scopeLabel)
  if (scope) parts.push(scope)
  const timestamp = result.value.coverage?.dataAsOf || result.value.dataAsOf || result.value.generatedAt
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
.role-agent-result {
  min-width: 0;
}

.admin-result-tabs {
  display: inline-flex;
  gap: 6px;
  padding: 4px;
  margin-bottom: 14px;
  border: 1px solid var(--ydt-border, #e5e7eb);
  border-radius: 8px;
  background: #f8fafc;
}

.admin-tab-btn {
  padding: 6px 14px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--ydt-text-secondary, #526071);
  cursor: pointer;
  font: inherit;
  font-size: 13px;
  font-weight: 600;
}

.admin-tab-btn.is-active {
  background: #fff;
  color: var(--ydt-primary, #2563eb);
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.08);
}

.admin-tab-btn:focus-visible {
  outline: 2px solid var(--ydt-primary, #2563eb);
  outline-offset: 2px;
}

.dashboard-stack {
  display: grid;
  gap: 14px;
}
</style>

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
        业务报告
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
    <!--
      U4：NO_DATA 收口为单一空态组件，展示范围、去重后的空态说明、覆盖 0 行与下一步提示，
      不重复渲染交付物空态 / 当前状态 / 摘要 / 优先级，也不在未启动图时渲染图轨迹。
    -->
    <template v-if="isNoData">
      <section data-testid="role-agent-scope" class="result-section result-scope">
        <div>
          <span class="section-label">分析范围</span>
          <strong>{{ result.scopeLabel || '当前身份允许的数据范围' }}</strong>
        </div>
        <time v-if="result.generatedAt" :datetime="String(result.generatedAt)">
          数据时间 {{ formatDateTime(result.generatedAt) }}
        </time>
      </section>

      <section data-testid="role-agent-no-data" class="result-section empty-state no-data-panel">
        <el-empty :description="noDataHeadline" :image-size="72" />
        <p v-if="noDataDetail" class="no-data-detail">{{ noDataDetail }}</p>
        <div data-testid="role-agent-coverage" class="no-data-coverage">
          <div class="section-heading-row">
            <span class="situation-label">数据覆盖</span>
            <time v-if="coverageDataAsOf" class="section-meta">数据截至 {{ formatDateTime(coverageDataAsOf) }}</time>
          </div>
          <p class="no-data-coverage-summary">覆盖 0 行（当前分析范围内暂无可汇总的业务事实）</p>
          <div v-if="coverageItems.length" class="coverage-grid">
            <div v-for="item in coverageItems" :key="item.key" class="coverage-item">
              <span>{{ item.label }} {{ item.value }} 行</span>
            </div>
          </div>
        </div>
        <div v-if="noDataActions.length" data-testid="role-agent-actions" class="no-data-actions">
          <span class="situation-label">下一步建议</span>
          <ul class="plain-list">
            <li v-for="(action, index) in noDataActions" :key="`no-data-action-${index}`">{{ action }}</li>
          </ul>
        </div>
      </section>

      <section v-if="showTrajectory" class="result-section trajectory-section">
        <AgentTrajectoryTimeline :trajectory="trajectory" />
      </section>
    </template>

    <!--
      非 NO_DATA 顺序合同：先完整安全交付物（唯一权威结论），再范围 / 情境 / 快速导航与概览，
      接着始终渲染优先级项（空时显式提示）、事实依据、行动、告警/降级、证据、编排摘要，
      最后仅在存在图执行或轨迹事件时渲染图轨迹。
    -->
    <template v-else>
      <section ref="deliverySectionRef" class="result-section delivery-section">
        <AgentDelivery :delivery="deliveryText" title="交付物" />
      </section>

      <section data-testid="role-agent-scope" class="result-section result-scope">
        <div>
          <span class="section-label">分析范围</span>
          <strong>{{ result.scopeLabel || '当前身份允许的数据范围' }}</strong>
        </div>
        <time v-if="result.generatedAt" :datetime="String(result.generatedAt)">
          数据时间 {{ formatDateTime(result.generatedAt) }}
        </time>
      </section>

      <section v-if="situation" ref="situationSectionRef" data-testid="role-agent-situation" class="result-section situation-section">
        <div class="situation-head">
          <div>
            <span class="section-label">当前状态</span>
            <h3 class="situation-headline">{{ situation.headline || '当前状态' }}</h3>
          </div>
          <span
            class="situation-status"
            :class="`situation-status--${situationStatus.toLowerCase()}`"
            :aria-label="`状态：${situationStatusLabel}`"
          >{{ situationStatusLabel }}</span>
        </div>
        <p v-if="situation.detail" class="situation-detail">{{ situation.detail }}</p>
        <div v-if="situationSignals.length" class="situation-block">
          <span class="situation-label">主要信号</span>
          <ul class="plain-list situation-signals">
            <li v-for="(signal, index) in situationSignals" :key="`situation-signal-${index}`">{{ signal }}</li>
          </ul>
        </div>
        <div v-if="showSituationActions" data-testid="role-agent-actions" class="situation-block">
          <span class="situation-label">下一步人工处理</span>
          <ul class="plain-list situation-actions">
            <li v-for="(action, index) in situationActions" :key="`situation-action-${index}`">{{ action }}</li>
          </ul>
        </div>
      </section>

      <!--
        U2：AgentDelivery 为唯一权威结论；摘要区转为「快速导航与概览」，仅展示范围元信息与分区跳转，
        有交付物时绝不重复输出 result.summary；仅对没有 delivery 的旧历史行保留摘要文本兼容。
      -->
      <section data-testid="role-agent-summary" class="result-section summary-overview-section">
        <div class="section-heading-row">
          <h3>快速导航与概览</h3>
          <el-tag v-if="result.resultState" effect="plain" size="small">{{ stateLabel(result.resultState) }}</el-tag>
        </div>
        <div class="summary-meta">
          <span>范围：{{ result.scopeLabel || '当前身份允许的数据范围' }}</span>
          <span v-if="totalCoveredRows !== null">覆盖事实 {{ totalCoveredRows }} 行</span>
          <time v-if="coverageDataAsOf || result.generatedAt" :datetime="String(coverageDataAsOf || result.generatedAt)">
            更新于 {{ formatDateTime(coverageDataAsOf || result.generatedAt) }}
          </time>
        </div>
        <nav
          v-if="quickNavItems.length"
          data-testid="role-agent-quick-nav"
          class="quick-nav"
          aria-label="报告分区快速导航"
        >
          <button
            v-for="item in quickNavItems"
            :key="item.key"
            type="button"
            class="quick-nav-item"
            @click="scrollToSection(item.key)"
          >
            {{ item.label }}
          </button>
        </nav>
        <p v-if="!hasDelivery && legacySummaryText" data-testid="role-agent-legacy-summary" class="legacy-summary">
          {{ legacySummaryText }}
        </p>
      </section>

      <!-- U3：优先级项区块始终渲染，为空时显式展示「暂无需要跟进的事项」，绝不静默消失。 -->
      <section ref="prioritiesSectionRef" data-testid="role-agent-priorities" class="result-section">
        <h3>优先级项</h3>
        <div v-if="priorities.length" class="priority-list">
          <article v-for="(item, index) in priorities" :key="`${item.displayName || item.name || 'priority'}-${index}`" class="priority-item">
            <div class="priority-head">
              <strong>{{ item.displayName || item.name || `优先项 ${index + 1}` }}</strong>
              <!-- 优先级等级是契约枚举（HIGH/MEDIUM/LOW），展示层经字典说「高/中/常规」；空值不渲染标签。 -->
              <el-tag v-if="item.priority" effect="plain" size="small">{{ formatPriorityLevel(item.priority) }}</el-tag>
            </div>
            <ul v-if="evidenceFor(item).length" class="evidence-list">
              <li v-for="(evidence, evidenceIndex) in evidenceFor(item)" :key="`${evidence}-${evidenceIndex}`">{{ evidence }}</li>
            </ul>
            <p v-else-if="item.basis || item.evidence">{{ item.basis || item.evidence }}</p>
            <div class="priority-foot">
              <time v-if="item.dataAsOf || item.dataTime">数据截至 {{ formatDateTime(item.dataAsOf || item.dataTime) }}</time>
              <span v-if="item.recommendation || item.suggestion">建议：{{ item.recommendation || item.suggestion }}</span>
            </div>
          </article>
        </div>
        <p v-else data-testid="role-agent-priorities-empty" class="priorities-empty">暂无需要跟进的事项</p>
      </section>

      <section v-if="showFacts" ref="factsSectionRef" data-testid="role-agent-facts" class="result-section facts-section">
        <div class="section-heading-row">
          <h3>事实依据</h3>
        </div>
        <div v-if="factGroups.length" class="fact-groups">
          <section v-for="group in factGroups" :key="group.label" class="fact-group">
            <h4>{{ group.label }}</h4>
            <ul class="fact-list">
              <li v-for="(item, index) in group.items" :key="`${group.label}-${item.title}-${index}`" class="fact-item">
                <strong>{{ item.title }}</strong>
                <span>{{ item.detail }}</span>
              </li>
            </ul>
          </section>
        </div>
        <p v-else class="facts-empty">本次没有可展示的业务事实。</p>
        <div v-if="hasCoverage" data-testid="role-agent-coverage" class="coverage-block">
          <div class="section-heading-row">
            <span class="situation-label">覆盖范围</span>
            <time v-if="coverageDataAsOf" class="section-meta">数据截至 {{ formatDateTime(coverageDataAsOf) }}</time>
          </div>
          <div class="coverage-grid">
            <div v-for="item in coverageItems" :key="item.key" class="coverage-item">
              <span>{{ item.label }} {{ item.value }} 行</span>
            </div>
          </div>
        </div>
      </section>

      <section v-if="showActionSection" ref="actionsSectionRef" data-testid="role-agent-recommendations" class="result-section">
        <h3>{{ topLevelActions.length ? '下一步行动' : '建议你先做' }}</h3>
        <div data-testid="role-agent-actions">
          <ul class="plain-list">
            <li v-for="(item, index) in actionItems" :key="`action-${index}`">
              <span v-if="item.priority" class="recommendation-priority">{{ formatPriorityLevel(item.priority) }}</span>
              {{ item.text }}
            </li>
          </ul>
        </div>
      </section>

      <section v-if="warningItems.length" ref="warningsSectionRef" data-testid="role-agent-warnings" class="result-section warning-section">
        <h3>数据告警</h3>
        <ul class="plain-list">
          <li v-for="(warning, index) in warningItems" :key="`warning-${index}`">{{ warning }}</li>
        </ul>
      </section>

      <section v-if="showCaveats" data-testid="role-agent-caveats" class="result-section caveat-section">
        <h3>数据不足 / 降级说明</h3>
        <ul class="plain-list">
          <li v-for="(caveat, index) in caveatItems" :key="`caveat-${index}`">{{ caveat }}</li>
          <li v-for="(caveat, index) in degradationItems" :key="`degradation-${index}`">{{ caveat }}</li>
        </ul>
      </section>

      <section v-if="sources.length" data-testid="role-agent-sources" class="result-section">
        <details>
          <summary>知识库检索证据</summary>
          <ul class="source-list">
            <li v-for="(source, index) in sources" :key="source.id || `${source.title || source.chapter || 'source'}-${index}`">
              <strong>{{ source.title || source.chapter || `来源 ${index + 1}` }}</strong>
              <span v-if="source.snippet || source.text">{{ source.snippet || source.text }}</span>
              <small v-if="source.score !== undefined">相关度 {{ Number(source.score).toFixed(2) }}</small>
            </li>
          </ul>
        </details>
      </section>

      <!--
        编排摘要（仅 ADMIN 可见，FR-03-09 非管理员彻底隐藏）：图身份、轮次/模型调用/token、final author 与护栏降级原因。
        U5：degradedReason 同样经共享字典转中文，不直出 TIMEOUT / BUDGET_EXCEEDED 等内部英文标识。
      -->
      <section v-if="isAdmin && orchestration" ref="orchestrationSectionRef" data-testid="role-agent-orchestration" class="result-section orchestration-section">
        <h3>图编排摘要</h3>
        <dl class="orchestration-grid">
          <div v-if="orchestration.graphId" class="orchestration-item">
            <dt>图</dt>
            <dd>{{ formatGraphId(orchestration.graphId) }}</dd>
          </div>
          <div v-if="orchestration.finalAuthor" class="orchestration-item">
            <dt>终稿节点</dt>
            <dd>{{ formatFinalAuthor(orchestration.finalAuthor) }}</dd>
          </div>
          <div class="orchestration-item">
            <dt>轮次</dt>
            <dd>{{ orchestration.turns ?? '—' }}</dd>
          </div>
          <div class="orchestration-item">
            <dt>模型调用</dt>
            <dd>{{ orchestration.llmCallCount ?? '—' }}</dd>
          </div>
          <div class="orchestration-item">
            <dt>Token</dt>
            <dd>{{ orchestration.totalTokens ?? '—' }}</dd>
          </div>
          <div v-if="orchestration.guardrailTripped" class="orchestration-item">
            <dt>护栏</dt>
            <dd>{{ formatGuardrailKind(orchestration.guardrailTripped) }}</dd>
          </div>
          <div v-if="orchestration.degraded" class="orchestration-item">
            <dt>状态</dt>
            <dd>已降级{{ formattedDegradedReason ? `：${formattedDegradedReason}` : '' }}</dd>
          </div>
        </dl>
      </section>

      <!-- U4：未启动图且无轨迹事件时隐藏图轨迹组件，避免误报「图轨迹为空」。 -->
      <section v-if="showTrajectory" ref="trajectorySectionRef" class="result-section trajectory-section">
        <AgentTrajectoryTimeline :trajectory="trajectory" />
      </section>

      <section v-if="steps.length" data-testid="role-agent-trace" class="result-section">
        <details>
          <summary>工具执行轨迹</summary>
          <ol class="trace-list">
            <li v-for="(step, index) in steps" :key="`${step.tool || step.name || 'step'}-${index}`">
              <span>{{ formatToolName(step.tool || step.name, `步骤 ${index + 1}`) }}</span>
              <small>{{ formatStepStatus(step.status || '已执行') }}</small>
            </li>
          </ol>
        </details>
      </section>
    </template>
    </template>
  </section>
</template>

<script setup>
import { computed, ref, watch } from 'vue'

import AdminRunDiagnostics from './diagnostics/AdminRunDiagnostics.vue'
import AgentDelivery from './AgentDelivery.vue'
import AgentTrajectoryTimeline from './AgentTrajectoryTimeline.vue'
import {
  formatAggregateCategory,
  formatAggregateValue,
  formatDegradedReason,
  formatFinalAuthor,
  formatGraphId,
  formatGuardrailKind,
  formatPriorityLevel,
  formatResultState,
  formatStepStatus,
  formatToolName,
} from '@/utils/labelMaps'

const props = defineProps({
  result: { type: Object, default: () => ({}) },
  roleCode: { type: String, default: '' },
  runId: { type: [Number, String], default: null },
})

const isAdmin = computed(() => props.roleCode === 'ADMIN')
const activeTab = ref('report')

watch(
  () => props.roleCode,
  () => {
    if (!isAdmin.value) activeTab.value = 'report'
  },
)

const deliverySectionRef = ref(null)
const situationSectionRef = ref(null)
const prioritiesSectionRef = ref(null)
const factsSectionRef = ref(null)
const actionsSectionRef = ref(null)
const warningsSectionRef = ref(null)
const orchestrationSectionRef = ref(null)
const trajectorySectionRef = ref(null)

const result = computed(() => props.result || {})
const deliveryText = computed(() => (typeof result.value.delivery === 'string' ? result.value.delivery : ''))
const hasDelivery = computed(() => deliveryText.value.trim().length > 0)
const legacySummaryText = computed(() => (typeof result.value.summary === 'string' ? result.value.summary.trim() : ''))
const orchestration = computed(() => asObject(result.value.orchestration))
const formattedDegradedReason = computed(() => formatDegradedReason(orchestration.value?.degradedReason))
const trajectory = computed(() => (Array.isArray(result.value.trajectory) ? result.value.trajectory : []))
const objectEntries = (value) => (Array.isArray(value)
  ? value.filter((entry) => entry && typeof entry === 'object' && !Array.isArray(entry))
  : [])
const priorities = computed(() => objectEntries(result.value.priorities))
const recommendations = computed(() => (Array.isArray(result.value.recommendations)
  ? result.value.recommendations.filter((entry) => typeof entry === 'string' || (entry && typeof entry === 'object' && !Array.isArray(entry)))
  : []))
const sources = computed(() => objectEntries(result.value.sources))
const steps = computed(() => objectEntries(result.value.steps))
const situation = computed(() => {
  const value = result.value.situation
  return value && typeof value === 'object' && !Array.isArray(value) ? value : null
})
const situationSignals = computed(() => (
  uniquePublicStrings(situation.value?.signals)
))
const situationActions = computed(() => (
  uniquePublicStrings(situation.value?.nextActions)
))
const situationStatus = computed(() => {
  const status = String(situation.value?.status || '').toUpperCase()
  return ['HEALTHY', 'ATTENTION', 'RISK', 'NO_DATA'].includes(status) ? status : 'NO_DATA'
})
const situationStatusLabel = computed(() => ({
  HEALTHY: '总体稳定',
  ATTENTION: '需要跟进',
  RISK: '高风险',
  NO_DATA: '暂无数据',
}[situationStatus.value]))
const isNoData = computed(() => result.value.resultState === 'NO_DATA')
const noDataHeadline = computed(() => (
  publicText(situation.value?.headline)
  || publicText(result.value.summary)
  || '当前范围暂无可分析数据'
))
const noDataDetail = computed(() => {
  const detail = publicText(situation.value?.detail)
  return detail && detail !== noDataHeadline.value ? detail : ''
})
const noDataActions = computed(() => (
  situationActions.value.length ? situationActions.value : ['补充业务记录或调整分析周期后重新分析']
))
const showTrajectory = computed(() => {
  if (!isAdmin.value) return false
  if (trajectory.value.length > 0) return true
  if (isNoData.value) return false
  const orch = orchestration.value
  if (!orch) return Boolean(result.value.graphId)
  const zeroGraph = orch.turns === 0 && (orch.llmCallCount === 0 || orch.llmCallCount === undefined)
  return !zeroGraph && Boolean(orch.graphId || orch.turns > 0 || orch.llmCallCount > 0)
})
const topLevelActions = computed(() => uniquePublicStrings(result.value.actions))
const recommendationItems = computed(() => {
  const seen = new Set()
  return recommendations.value.reduce((items, entry) => {
    const text = recommendationText(entry)
    if (!text || seen.has(text)) return items
    seen.add(text)
    items.push({
      text,
      priority: typeof entry === 'object' && entry ? publicText(entry.priority) : '',
    })
    return items
  }, [])
})
const actionSource = computed(() => {
  if (topLevelActions.value.length) return 'top-level'
  if (situationActions.value.length) return 'situation'
  if (recommendationItems.value.length) return 'legacy'
  return 'none'
})
const actionItems = computed(() => {
  if (actionSource.value === 'top-level') {
    return topLevelActions.value.map((text) => ({ text, priority: '' }))
  }
  if (actionSource.value === 'situation') {
    return situationActions.value.map((text) => ({ text, priority: '' }))
  }
  return recommendationItems.value
})
const showSituationActions = computed(() => (
  situationActions.value.length > 0 && (isNoData.value || topLevelActions.value.length === 0)
))
const showActionSection = computed(() => (
  !isNoData.value && actionSource.value !== 'situation' && actionItems.value.length > 0
))
const showRecommendations = computed(() => showActionSection.value)

const warningItems = computed(() => uniquePublicStrings(result.value.warnings))
const legacyCaveatItems = computed(() => uniquePublicStrings(result.value.dataCaveats))
const caveatItems = computed(() => legacyCaveatItems.value.filter((entry) => !warningItems.value.includes(entry)))
const degradationItems = computed(() => {
  if ((result.value.degraded || result.value.resultState === 'PARTIAL')
    && warningItems.value.length === 0 && caveatItems.value.length === 0) {
    return ['部分数据暂不可用，以上结论仅基于已取得的事实。']
  }
  return []
})
const caveats = computed(() => [...caveatItems.value, ...degradationItems.value])
const showCaveats = computed(() => caveats.value.length > 0)

const facts = computed(() => asObject(result.value.facts))
const factGroups = computed(() => {
  if (!facts.value) return []
  return [
    {
      key: 'studentRisks',
      label: '学员风险',
      items: objectEntries(facts.value.studentRisks).map(formatStudentRisk).filter(Boolean),
    },
    {
      key: 'coachLoads',
      label: '教练工作量',
      items: objectEntries(facts.value.coachLoads).map(formatCoachLoad).filter(Boolean),
    },
    {
      key: 'aggregates',
      label: '平台汇总',
      items: objectEntries(facts.value.aggregates).map(formatAggregate).filter(Boolean),
    },
    {
      key: 'theoryPractice',
      label: '理论练习',
      items: objectEntries(facts.value.theoryPractice).map(formatTheoryPractice).filter(Boolean),
    },
    {
      key: 'coachReviews',
      label: '教练评价',
      items: objectEntries(facts.value.coachReviews).map(formatCoachReview).filter(Boolean),
    },
  ].filter((group) => group.items.length > 0)
})
const coverage = computed(() => asObject(result.value.coverage))
const coverageDataAsOf = computed(() => (
  coverage.value?.dataAsOf || result.value.dataAsOf || ''
))
const coverageItems = computed(() => {
  if (!coverage.value) return []
  const definitions = [
    ['studentRiskRows', '学员风险'],
    ['coachLoadRows', '教练工作量'],
    ['aggregateRows', '平台汇总'],
    ['theoryPracticeRows', '理论练习'],
    ['coachReviewRows', '教练评价'],
    ['subjectOneRows', '科目一'],
    ['subjectFourRows', '科目四'],
  ]
  const items = definitions
    .map(([key, label]) => {
      const value = countValue(coverage.value[key])
      return value === null ? null : { key, label, value }
    })
    .filter(Boolean)
  const rowValues = definitions
    .slice(0, 5)
    .map(([key]) => countValue(coverage.value[key]))
    .filter((value) => value !== null)
  if (rowValues.length) {
    items.unshift({ key: 'totalRows', label: '覆盖事实', value: rowValues.reduce((sum, value) => sum + value, 0) })
  }
  return items
})
const hasCoverage = computed(() => coverageItems.value.length > 0 || Boolean(coverageDataAsOf.value))
const totalCoveredRows = computed(() => {
  const totalItem = coverageItems.value.find((item) => item.key === 'totalRows')
  return totalItem ? totalItem.value : null
})
const showFacts = computed(() => (
  !isNoData.value && (factGroups.value.length > 0 || hasCoverage.value)
))
const quickNavItems = computed(() => {
  if (isNoData.value) return []
  const items = []
  if (hasDelivery.value) items.push({ key: 'delivery', label: '交付物' })
  if (situation.value) items.push({ key: 'situation', label: '当前状态' })
  items.push({ key: 'priorities', label: '优先级项' })
  if (showFacts.value) items.push({ key: 'facts', label: '事实依据' })
  if (showActionSection.value) items.push({ key: 'actions', label: topLevelActions.value.length ? '下一步行动' : '建议你先做' })
  if (warningItems.value.length) items.push({ key: 'warnings', label: '数据告警' })
  if (isAdmin.value && orchestration.value) items.push({ key: 'orchestration', label: '图编排摘要' })
  if (isAdmin.value && showTrajectory.value) items.push({ key: 'trajectory', label: '图轨迹' })
  return items
})

function scrollToSection(key) {
  const refMap = {
    delivery: deliverySectionRef,
    situation: situationSectionRef,
    priorities: prioritiesSectionRef,
    facts: factsSectionRef,
    actions: actionsSectionRef,
    warnings: warningsSectionRef,
    orchestration: orchestrationSectionRef,
    trajectory: trajectorySectionRef,
  }
  const target = refMap[key]?.value
  if (target && typeof target.scrollIntoView === 'function') {
    target.scrollIntoView({ behavior: 'smooth', block: 'start' })
  }
}

function asObject(value) {
  return value && typeof value === 'object' && !Array.isArray(value) ? value : null
}

function uniquePublicStrings(value) {
  if (!Array.isArray(value)) return []
  const seen = new Set()
  return value.reduce((items, entry) => {
    const text = publicText(entry)
    if (!text || seen.has(text)) return items
    seen.add(text)
    items.push(text)
    return items
  }, [])
}

function publicText(value) {
  if (typeof value !== 'string') return ''
  const text = value.trim()
  if (!text || looksSensitive(text) || /^\s*[[{][\s\S]*[]} ]\s*$/.test(text)) return ''
  return text
}

function looksSensitive(value) {
  return /(?:手机号|手机号码|身份证|证件号码|驾驶证|提示词|原始(?:数据|json)?)/i.test(value)
    || /\b(?:studentId|coachId|userId|phone|mobile|certificate|license|prompt|raw)\b/i.test(value)
    || /1[3-9]\d{9}/.test(value)
}

function recommendationText(entry) {
  if (typeof entry === 'string') return publicText(entry)
  if (!entry || typeof entry !== 'object' || Array.isArray(entry)) return ''
  return publicText(entry.text) || publicText(entry.recommendation)
}

function numberValue(value) {
  if (typeof value === 'number' && Number.isFinite(value)) return value
  if (typeof value === 'string' && value.trim() && Number.isFinite(Number(value))) return Number(value)
  return null
}

function countValue(value) {
  const number = numberValue(value)
  return number === null ? null : Math.max(0, Math.trunc(number))
}

function metricValue(value, suffix = '') {
  const number = numberValue(value)
  if (number === null) return ''
  return `${Number.isInteger(number) ? number : number}${suffix}`
}

function knownField(row, fields) {
  return fields.some((field) => Object.prototype.hasOwnProperty.call(row, field))
}

function displayName(value, fallback) {
  return publicText(value) || fallback
}

function subjectLabel(value) {
  return {
    1: '科目一',
    4: '科目四',
    SUBJECT1: '科目一',
    SUBJECT2: '科目二',
    SUBJECT3: '科目三',
    SUBJECT4: '科目四',
  }[value] || ''
}

// 人员明细行里的状态枚举（`latestExamStatus`）：与服务端 `displayStatusValue` 用**同一份值字典**
// （个人明细的这个字段就是**考试**状态，因此 `REJECTED` 读「未通过」、`APPROVED` 读「已批准」）。
// 前端独有的 `WAITING` 没有服务端对应取值，保留自己的说法；其余未命中值原样透出（旧行为）。
function statusLabel(value) {
  const text = publicText(value)
  if (!text) return ''
  if (text.toUpperCase() === 'WAITING') return '待处理'
  return formatAggregateValue('exam_status', text) || text
}

function datePart(value) {
  if (typeof value === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(value.trim())) {
    return value.trim().replaceAll('-', '/')
  }
  return formatDateTime(value)
}

function formatStudentRisk(row) {
  if (!knownField(row, [
    'displayName', 'learningStage', 'lastAppointmentAt', 'lastTrainingDate',
    'latestTrainingSubject', 'latestMockScore', 'latestExamStatus', 'coachAssigned',
  ])) return null
  const details = []
  const learningStage = metricValue(row.learningStage, ' 阶段')
  const trainingSubject = subjectLabel(row.latestTrainingSubject)
  const mockScore = metricValue(row.latestMockScore, ' 分')
  const examStatus = statusLabel(row.latestExamStatus)
  if (learningStage) details.push(`学习${learningStage}`)
  if (trainingSubject) details.push(`最近训练 ${trainingSubject}`)
  if (mockScore) details.push(`最近模拟成绩 ${mockScore}`)
  if (examStatus) details.push(`报考状态 ${examStatus}`)
  if (row.coachAssigned === true) details.push('已分配教练')
  if (row.coachAssigned === false) details.push('未分配教练')
  const appointment = datePart(row.lastAppointmentAt)
  const trainingDate = datePart(row.lastTrainingDate)
  if (appointment) details.push(`最近预约 ${appointment}`)
  if (trainingDate) details.push(`最近培训 ${trainingDate}`)
  return { title: displayName(row.displayName, '学员'), detail: details.join('；') || '已记录' }
}

function formatCoachLoad(row) {
  if (!knownField(row, ['displayName', 'studentCount', 'upcomingAppointmentCount', 'trainingCount'])) return null
  const details = []
  const studentCount = metricValue(row.studentCount, ' 人')
  const appointmentCount = metricValue(row.upcomingAppointmentCount, ' 条')
  const trainingCount = metricValue(row.trainingCount, ' 条')
  if (studentCount) details.push(`名下学员 ${studentCount}`)
  if (appointmentCount) details.push(`未来预约 ${appointmentCount}`)
  if (trainingCount) details.push(`培训记录 ${trainingCount}`)
  return { title: displayName(row.displayName, '教练'), detail: details.join('；') || '已记录' }
}

// 聚合类别/值字典在 @/utils/labelMaps（与服务端白名单一一对应，漂移由服务端守卫用例逐条读该文件断言）。
// 未命中类别的行返回 null、由调用方过滤掉：白名单之外的类别**刻意不渲染**——这是防御，不是缺陷。
function formatAggregate(row) {
  const category = formatAggregateCategory(row.category)
  if (!category || !knownField(row, ['category', 'value', 'count'])) return null
  const details = []
  const value = formatAggregateValue(row.category, row.value)
  const count = metricValue(row.count, ' 条')
  if (value) details.push(`状态 ${value}`)
  if (count) details.push(`数量 ${count}`)
  return { title: category, detail: details.join('；') || '已记录' }
}

function formatTheoryPractice(row) {
  if (!knownField(row, [
    'displayName', 'subject', 'attempts', 'averageScore', 'latestScore',
    'passRate', 'wrongQuestionCount', 'lastPracticeAt',
  ])) return null
  const details = []
  const subject = subjectLabel(row.subject)
  const attempts = metricValue(row.attempts, ' 次')
  const averageScore = metricValue(row.averageScore, ' 分')
  const latestScore = metricValue(row.latestScore, ' 分')
  const passRate = metricValue(row.passRate, '%')
  const wrongQuestions = metricValue(row.wrongQuestionCount, ' 道')
  if (subject) details.push(subject)
  if (attempts) details.push(`练习 ${attempts}`)
  if (averageScore) details.push(`平均成绩 ${averageScore}`)
  if (latestScore) details.push(`最近成绩 ${latestScore}`)
  if (passRate) details.push(`通过率 ${passRate}`)
  if (wrongQuestions) details.push(`错题 ${wrongQuestions}`)
  const lastPractice = datePart(row.lastPracticeAt)
  if (lastPractice) details.push(`最近练习 ${lastPractice}`)
  return { title: displayName(row.displayName, '学员'), detail: details.join('；') || '已记录' }
}

function formatCoachReview(row) {
  if (!knownField(row, ['displayName', 'reviewCount', 'averageCoachStars', 'recentAverageCoachStars'])) return null
  const details = []
  const reviewCount = metricValue(row.reviewCount, ' 条')
  const averageStars = metricValue(row.averageCoachStars, ' 星')
  const recentStars = metricValue(row.recentAverageCoachStars, ' 星')
  if (reviewCount) details.push(`评价 ${reviewCount}`)
  if (averageStars) details.push(`平均 ${averageStars}`)
  if (recentStars) details.push(`近期 ${recentStars}`)
  return { title: displayName(row.displayName, '教练'), detail: details.join('；') || '已记录' }
}

function evidenceFor(item) {
  if (Array.isArray(item?.evidence)) return item.evidence.filter(Boolean)
  return []
}

function stateLabel(state) {
  return formatResultState(state)
}

function formatDateTime(value) {
  if (!value) return ''
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return String(value)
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
  margin-bottom: 10px;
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

.delivery-section :deep(.agent-delivery) {
  min-width: 0;
}

.orchestration-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: 7px;
  margin: 0;
}

.orchestration-item {
  min-width: 0;
  padding: 9px 10px;
  border: 1px solid var(--ydt-border, #e5e7eb);
  border-radius: 6px;
  background: #f8fafb;
}

.orchestration-item dt {
  color: var(--ydt-text-muted, #7a8796);
  font-size: 12px;
}

.orchestration-item dd {
  margin: 4px 0 0;
  color: var(--ydt-text, #172033);
  font-size: 13px;
  overflow-wrap: anywhere;
}

.result-section {
  padding: 16px 0;
  border-bottom: 1px solid var(--ydt-border, #e5e7eb);
}

.result-section h3 {
  margin: 0 0 9px;
  color: var(--ydt-text, #172033);
  font-size: 15px;
}

.result-section p {
  margin: 0;
  color: var(--ydt-text-secondary, #526071);
  line-height: 1.7;
  overflow-wrap: anywhere;
}

.result-scope,
.situation-head,
.priority-head,
.priority-foot,
.trace-list li,
.source-list li {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.result-scope strong,
.result-scope time,
.priority-foot,
.source-list small,
.trace-list small {
  color: var(--ydt-text-secondary, #526071);
  font-size: 12px;
}

.section-label {
  display: block;
  margin-bottom: 4px;
  color: var(--ydt-text-muted, #7a8796);
  font-size: 12px;
}

.section-heading-row,
.fact-item,
.coverage-item {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  flex-wrap: wrap;
}

.section-heading-row h3 {
  margin-bottom: 0;
}

.section-meta,
.coverage-item {
  color: var(--ydt-text-secondary, #526071);
  font-size: 12px;
}

.fact-groups {
  margin-top: 12px;
}

.fact-group {
  min-width: 0;
}

.fact-group + .fact-group {
  margin-top: 14px;
}

.fact-group h4 {
  margin: 0;
  color: var(--ydt-text, #172033);
  font-size: 13px;
}

.fact-list {
  display: grid;
  gap: 7px;
  margin: 7px 0 0;
  padding: 0;
  list-style: none;
}

.fact-item {
  display: grid;
  grid-template-columns: minmax(0, 120px) minmax(0, 1fr);
  padding: 9px 10px;
  border: 1px solid var(--ydt-border, #e5e7eb);
  border-radius: 6px;
  background: #fff;
}

.fact-item strong,
.fact-item span {
  min-width: 0;
  overflow-wrap: anywhere;
  line-height: 1.6;
}

.fact-item strong {
  color: var(--ydt-text, #172033);
}

.fact-item span {
  color: var(--ydt-text-secondary, #526071);
}

.facts-empty {
  margin-top: 10px !important;
}

.coverage-block {
  margin-top: 14px;
}

.coverage-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(108px, 1fr));
  gap: 7px;
  margin-top: 7px;
}

.coverage-item {
  min-width: 0;
  padding: 8px 9px;
  border: 1px solid var(--ydt-border, #e5e7eb);
  border-radius: 6px;
  background: #f8fafb;
  overflow-wrap: anywhere;
}

.coverage-item span {
  line-height: 1.5;
}

.situation-headline {
  margin: 0;
  color: var(--ydt-text, #172033);
  font-size: 15px;
  overflow-wrap: anywhere;
}

.situation-status {
  display: inline-flex;
  align-items: center;
  min-height: 24px;
  padding: 3px 9px;
  border: 1px solid transparent;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
  white-space: nowrap;
}

.situation-status--healthy {
  color: #176b43;
  background: #ecf8f1;
  border-color: #b7e4cb;
}

.situation-status--attention {
  color: #8a5a00;
  background: #fff8e6;
  border-color: #f3d48a;
}

.situation-status--risk {
  color: #a43737;
  background: #fff0f0;
  border-color: #efb4b4;
}

.situation-status--no_data {
  color: var(--ydt-text-secondary, #526071);
  background: #f3f5f7;
  border-color: var(--ydt-border, #e5e7eb);
}

.situation-detail {
  margin-top: 10px !important;
}

.situation-block {
  margin-top: 12px;
}

.situation-label {
  display: block;
  color: var(--ydt-text-muted, #7a8796);
  font-size: 12px;
}

.situation-block .plain-list {
  margin-top: 5px;
}

.summary-meta {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 16px;
  margin-top: 8px;
  color: var(--ydt-text-secondary, #526071);
  font-size: 12px;
}

.quick-nav {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  margin-top: 10px;
}

.quick-nav-item {
  max-width: 100%;
  min-height: 28px;
  padding: 0 10px;
  border: 1px solid var(--ydt-border, #e5e7eb);
  border-radius: 999px;
  background: #fff;
  color: var(--ydt-text-secondary, #526071);
  cursor: pointer;
  font: inherit;
  font-size: 12px;
}

.quick-nav-item:hover {
  border-color: var(--ydt-primary, #2563eb);
  color: var(--ydt-primary, #2563eb);
}

.quick-nav-item:focus-visible {
  outline: 3px solid var(--ydt-primary, #2563eb);
  outline-offset: 2px;
}

.legacy-summary {
  margin-top: 10px !important;
}

.priority-list {
  display: grid;
  gap: 8px;
}

.priorities-empty {
  color: var(--ydt-text-muted, #7a8796) !important;
  font-size: 13px;
}

.no-data-panel {
  display: grid;
  gap: 14px;
}

.no-data-detail {
  text-align: center;
}

.no-data-coverage,
.no-data-actions {
  padding: 12px 14px;
  border: 1px solid var(--ydt-border, #e5e7eb);
  border-radius: 8px;
  background: #f8fafb;
}

.no-data-coverage-summary {
  margin-top: 6px !important;
  font-size: 13px;
}

.priority-item {
  padding: 11px 12px;
  border: 1px solid var(--ydt-border, #e5e7eb);
  border-radius: 6px;
  background: #fff;
}

.priority-item + .priority-item {
  margin-top: 8px;
}

.priority-head strong {
  color: var(--ydt-text, #172033);
  overflow-wrap: anywhere;
}

.evidence-list,
.plain-list,
.source-list,
.trace-list {
  margin: 9px 0 0;
  padding-left: 18px;
  color: var(--ydt-text-secondary, #526071);
}

.evidence-list li,
.plain-list li,
.source-list li,
.trace-list li {
  overflow-wrap: anywhere;
  line-height: 1.6;
}

.priority-foot {
  margin-top: 9px;
}

.recommendation-priority {
  margin-right: 6px;
  color: var(--ydt-text, #172033);
  font-weight: 600;
}

.source-list li {
  justify-content: flex-start;
}

.source-list li span {
  flex: 1 1 240px;
  min-width: 0;
}

.source-list li small {
  flex: 0 0 auto;
}

.caveat-section {
  color: #8a5a00;
}

details summary {
  color: var(--ydt-text, #172033);
  cursor: pointer;
  font-size: 14px;
  font-weight: 600;
}

.empty-state {
  padding: 16px 0;
}

@media (max-width: 560px) {
  .fact-item {
    grid-template-columns: minmax(0, 1fr);
    gap: 3px;
  }

  .section-heading-row {
    display: block;
  }

  .section-meta {
    display: block;
    margin-top: 5px;
  }
}
</style>

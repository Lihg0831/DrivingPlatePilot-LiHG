<template>
  <section v-if="workspace" :key="identityKey" class="role-agent-workspace">
    <header class="workspace-header">
      <div>
        <h1>智能助手</h1>
        <p>{{ workspace.scopeLabel }}</p>
      </div>
      <el-tag type="info" effect="plain">{{ scopeBadgeLabel }}</el-tag>
    </header>

    <section class="analysis-controls" aria-labelledby="analysis-controls-title">
      <div class="section-heading">
        <h2 id="analysis-controls-title">分析任务</h2>
        <span class="selected-analysis-pill">{{ selectedAnalysis?.title }}</span>
      </div>
      <div class="form-grid">
        <label class="field-item field-item--type">
          <span>任务类型</span>
          <el-select v-model="analysisType" @change="resetPeriodForAnalysis">
            <el-option
              v-for="type in workspace.analyses"
              :key="type"
              :label="ANALYSES[type].title"
              :value="type"
            />
          </el-select>
        </label>
        <label class="field-item field-item--period">
          <span>分析周期</span>
          <el-select v-model="periodDays">
            <el-option v-for="days in ALLOWED_PERIOD_DAYS" :key="days" :label="`${days} 天`" :value="days" />
          </el-select>
        </label>
        <label class="field-item focus-field">
          <span>关注点</span>
          <el-input
            :model-value="focus"
            type="textarea"
            :rows="1"
            resize="none"
            @update:model-value="updateFocus"
            placeholder="可选，补充本次需要优先关注的业务问题"
          />
        </label>
        <div class="actions">
          <el-button
            data-testid="run-role-analysis-async"
            type="primary"
            :loading="isActive"
            :disabled="entrancesLocked"
            @click="submitAsync"
          >
            开始分析
          </el-button>
        </div>
      </div>
    </section>

    <el-alert
      v-if="errorMessage && mainState !== 'failed'"
      class="workspace-alert"
      type="error"
      :title="errorMessage"
      :closable="false"
      show-icon
    />

    <!--
      两栏版式（用户 2026-09-20）：结果在主列、历史在侧栏。历史栏在 DOM 里排在主列**之后**，
      视觉顺序与读屏顺序一致；<1200px 自动回落单栏。
      U1：主列改为显式状态分支（loading / result / failed / idle），失败且无 payload 时在主列展示
      失败原因、下一步建议与就近重试按钮，不再出现主列空白。
    -->
    <div
      data-testid="role-agent-layout"
      :class="['workspace-layout', { 'workspace-layout--diagnostics-wide': isDiagnosticsWide }]"
    >
      <div data-testid="role-agent-main" class="workspace-layout-main">
        <div
          v-if="mainState === 'loading'"
          class="loading-stage-stack"
        >
          <section
            data-testid="role-agent-loading"
            class="workspace-state-card workspace-state-card--loading"
            :class="{ 'workspace-state-card--compact': Boolean(dashboardPreview) }"
            aria-live="polite"
          >
            <h3>{{ dashboardPreview ? '实时业务数据已就绪，正在生成智能解读与建议…' : '正在分析中，请稍候…' }}</h3>
            <p data-testid="role-agent-progress-label" class="progress-label">
              {{ loadingProgressLabel }}
            </p>
            <ul
              v-if="recentProgressEvents.length"
              data-testid="role-agent-progress-events"
              class="progress-steps"
            >
              <li
                v-for="evt in recentProgressEvents"
                :key="`role-progress-${evt.seq}`"
                class="progress-step-pill"
              >
                {{ evt.label }}
              </li>
            </ul>
          </section>

          <AgentDashboardResult
            v-if="dashboardPreview"
            :result="previewPayload"
            :role-code="roleCode"
            dashboard-test-id="role-agent-dashboard-preview"
            :streaming-advice="true"
            progress-label="核心数据已就绪，正在撰写针对性行动建议…"
          />
        </div>

        <RoleAgentResult
          v-else-if="mainState === 'result'"
          :result="result"
          :role-code="roleCode"
          :run-id="displayRunId"
          :active-view="activeResultView"
          @view-change="handleResultViewChange"
        >
          <template #tab-actions>
            <el-button
              v-if="isDiagnosticsWide"
              data-testid="admin-diagnostics-history-toggle"
              class="diagnostics-history-btn"
              size="small"
              @click="historyDrawerOpen = true"
            >
              <History class="history-btn-icon" aria-hidden="true" />
              <span>切换历史任务</span>
            </el-button>
          </template>
        </RoleAgentResult>

        <section
          v-else-if="mainState === 'failed'"
          data-testid="role-agent-failed"
          class="workspace-state-card workspace-state-card--failed"
          role="alert"
        >
          <h3>本次分析未能完成</h3>
          <p class="failed-reason">{{ failureMessage }}</p>
          <p class="failed-guidance">
            下一步建议：请稍后点击下方按钮重新分析，或调整分析周期与关注点后再试；您也可以在右侧历史任务中查看过往成功报告。
          </p>
          <div class="failed-actions">
            <el-button
              data-testid="role-agent-retry"
              type="primary"
              :disabled="entrancesLocked"
              @click="submitAsync"
            >
              重新分析
            </el-button>
          </div>
          <AdminRunDiagnostics
            v-if="roleCode === 'ADMIN' && failedRunId"
            :run-id="failedRunId"
          />
        </section>

        <section v-else data-testid="role-agent-idle" class="workspace-state-card workspace-state-card--idle">
          <p>选择任务类型与分析周期后，点击「开始分析」即可查看经营与教学概览。</p>
        </section>
      </div>
      <aside v-if="!isDiagnosticsWide" data-testid="role-agent-side" class="workspace-layout-side">
        <AgentRunHistory
          :agent-type="workspace.agentType"
          :refresh-key="historyRefresh"
          :identity="identityKey"
          :active-run-id="displayRunId"
          @select="restoreResult"
          @select-run="selectHistoryRun"
          @select-failed="showHistoryFailure"
          @retry="submitAsync"
        />
      </aside>
    </div>

    <el-drawer
      v-if="roleCode === 'ADMIN'"
      v-model="historyDrawerOpen"
      title="历史任务"
      size="min(92vw, 380px)"
      class="admin-history-drawer"
    >
      <AgentRunHistory
        v-if="historyDrawerOpen"
        :compact="true"
        :agent-type="workspace.agentType"
        :refresh-key="historyRefresh"
        :identity="identityKey"
        :active-run-id="displayRunId"
        @select="restoreResult"
        @select-run="selectHistoryRun"
        @select-failed="showHistoryFailure"
        @retry="submitAsync"
      />
    </el-drawer>
  </section>

  <section v-else class="role-agent-workspace-empty">
    <el-empty description="当前角色无智能助手访问权限" />
  </section>
</template>

<script setup>
import { computed, onActivated, onMounted, ref, watch } from 'vue'
import * as vueRouter from 'vue-router'
import { History } from 'lucide-vue-next'

import { aiAgentRun } from '@/api/ai'
import AdminRunDiagnostics from '@/components/ai/diagnostics/AdminRunDiagnostics.vue'
import AgentDashboardResult from '@/components/ai/dashboard/AgentDashboardResult.vue'
import AgentRunHistory from '@/components/ai/AgentRunHistory.vue'
import RoleAgentResult from '@/components/ai/RoleAgentResult.vue'
import { hasAgentReportPayload } from '@/components/ai/dashboard/dashboardFallback'
import {
  ALLOWED_PERIOD_DAYS,
  ANALYSES,
  boundFocus,
  parseWorkspaceQuery,
  resolveWorkspace,
} from '@/features/role-agent/catalog'
import {
  publishRunDetailPayload,
  resetGlobalAgentRunTracker,
  useGlobalAgentRunTracker,
} from '@/features/agent/useGlobalAgentRunTracker'
import { useAgentRunSession } from '@/features/agent/useAgentRunSession'
import { useUserStore } from '@/stores/user'

function resolveOptionalRouter() {
  try {
    return typeof vueRouter.useRouter === 'function' ? vueRouter.useRouter() : null
  } catch {
    return null
  }
}

const route = vueRouter.useRoute()
const router = resolveOptionalRouter()
const store = useUserStore()
const globalTracker = useGlobalAgentRunTracker()
const analysisType = ref('')
const periodDays = ref(365)
const focus = ref('')
const historyResult = ref(null)
const historyFailure = ref('')
const selectedResultRunId = ref(null)
const selectedFailedRunId = ref(null)
const historyRefresh = ref(0)
const activeResultView = ref('report')
const historyDrawerOpen = ref(false)

const roleCode = computed(() => store.user?.roleCode || '')
const workspace = computed(() => resolveWorkspace(roleCode.value))
const scopeBadgeLabel = computed(() => ({
  COACH: '本人带教范围',
  SCHOOL: '本驾校范围',
  ADMIN: '平台汇总视角',
}[roleCode.value] || '当前权限范围'))
const identityKey = computed(() => {
  const user = store.user || {}
  const identity = user.id ?? user.userId ?? user.username ?? user.loginName ?? 'anonymous'
  return `${store.token || 'anonymous'}:${identity}:${roleCode.value || 'anonymous'}`
})
const selectedAnalysis = computed(() => ANALYSES[analysisType.value] || null)

// 会话身份：agentType/pageKey 都随登录身份变化（本页面**就地**换角色，不重新挂载组件），
// 因此以 getter 传入，让恢复查询在"查询那一刻"读到当前角色，而不是构造期快照。
const agentType = computed(() => workspace.value?.agentType || 'ROLE_AGENT')
const pageKey = computed(() => `role-agent:${identityKey.value}`)

const session = useAgentRunSession({
  agentType: () => agentType.value,
  pageKey: () => pageKey.value,
  trackGlobal: true,
  title: () => selectedAnalysis.value?.title || '智能助手分析',
  originPath: () => '/app/intelligent-assistant',
  roleCode: () => roleCode.value,
  identityKey: () => identityKey.value,
  // 终态（成功/降级/失败）都让历史列表重新拉取一次。
  onHistoryRefresh: () => {
    historyRefresh.value += 1
  },
})

// 唯一入口的活动锁：只要有任务在跑或正在恢复，按钮就禁用。
const entrancesLocked = computed(() => session.isActive.value || session.recovering.value)
const isActive = session.isActive
const loadingProgressLabel = computed(() => (
  session.progressLabel?.value || '正在分析业务数据，请稍候…'
))
const recentProgressEvents = computed(() => (
  Array.isArray(session.progressEvents?.value) ? session.progressEvents.value.slice(-4) : []
))
const dashboardPreview = computed(() => (
  identityEpoch.value === runEpoch.value ? (session.dashboardPreview?.value || null) : null
))
const previewPayload = computed(() => (
  dashboardPreview.value
    ? {
        agentType: workspace.value?.agentType,
        scopeLabel: workspace.value?.scopeLabel,
        dashboard: dashboardPreview.value,
      }
    : null
))

/**
 * 展示对象与身份世代：
 * - 会话（提交 / 轮询 / 恢复）每产出一个新的结果就清掉历史覆盖，切回当前运行；
 * - 历史行被显式选中时临时覆盖为历史载荷（详情已经带上 delivery/orchestration/trajectory）；
 * - 会话本身不认识登录身份，因此这里用一个世代号把"旧身份在途请求的迟到结果"整段挡掉：
 *   只有**运行发起的世代**与当前世代一致，结果与失败文案才允许展示。换身份时
 *   identity watcher 推进世代号并 `stop()` 会话，随后对齐世代并 restore 新角色。
 * 会话结果本身是只读引用，绝不被就地改写（就地写会静默失效）。
 */
const identityEpoch = ref(0)
const runEpoch = ref(0)
const shownResult = ref(null)
watch(
  () => session.result.value,
  (payload) => {
    if (payload === undefined) return
    if (identityEpoch.value !== runEpoch.value) return
    historyResult.value = null
    historyFailure.value = ''
    selectedResultRunId.value = null
    selectedFailedRunId.value = null
    shownResult.value = payload
  },
  { immediate: true },
)
const result = computed(() => {
  if (identityEpoch.value !== runEpoch.value) return null
  return historyResult.value || shownResult.value
})
const displayRunId = computed(() => (
  historyResult.value ? selectedResultRunId.value : session.activeRunId.value
))
// 错误文案同样按身份世代过滤：旧身份的失败提示不能出现在新身份的页面上。
const errorMessage = computed(() => (
  identityEpoch.value === runEpoch.value ? (session.error.value || '') : ''
))
const failureMessage = computed(() => (
  historyFailure.value || errorMessage.value || ''
))
const failedRunId = computed(() => (
  historyFailure.value ? selectedFailedRunId.value : session.activeRunId.value
))
const mainState = computed(() => {
  if (isActive.value) return 'loading'
  if (result.value && (!failureMessage.value || hasAgentReportPayload(result.value))) return 'result'
  if (failureMessage.value) return 'failed'
  return 'idle'
})
const isDiagnosticsWide = computed(() => (
  roleCode.value === 'ADMIN' && mainState.value === 'result' && activeResultView.value === 'diagnostics'
))

function handleResultViewChange(nextView) {
  activeResultView.value = nextView === 'diagnostics' ? 'diagnostics' : 'report'
  if (activeResultView.value !== 'diagnostics') {
    historyDrawerOpen.value = false
  }
}

watch(mainState, (nextState) => {
  if (nextState !== 'result') {
    activeResultView.value = 'report'
    historyDrawerOpen.value = false
  }
})

/**
 * 身份变化（含首次挂载）后的动作：
 * - 首次挂载（oldValue 为 undefined）：只加载表单字段，然后接管本页面最近一条 RUNNING；
 * - 就地换角色：清掉上一位身份的展示结果与历史选中、推进世代号、停掉旧会话，再接管新角色
 *   最近一条 RUNNING（这个页面是就地换角色的，不重新挂载，不重新 restore 就永远接管不到）。
 *
 * <p>世代号必须**在调用 restore() 之前同步对齐**：恢复查询可能在第一次详情轮询就拿到终态，
 * `finish()` 写 session.result 后结果投影 watcher 是 pre-flush 作业；若此刻世代还对不上，
 * 投影被守卫丢掉，之后又没有任何东西会重新触发它——恢复出来的结果就永远不渲染。</p>
 */
watch(
  identityKey,
  (next, previous) => {
    const identityChanged = previous !== undefined
    if (identityChanged) {
      identityEpoch.value += 1
      shownResult.value = null
      historyResult.value = null
      historyFailure.value = ''
      selectedResultRunId.value = null
      selectedFailedRunId.value = null
      activeResultView.value = 'report'
      historyDrawerOpen.value = false
      session.stop()
      resetGlobalAgentRunTracker()
    }
    historyRefresh.value += 1

    const parsed = parseWorkspaceQuery(roleCode.value, route.query)
    analysisType.value = parsed?.analysisType || ''
    periodDays.value = parsed?.periodDays || 365
    focus.value = parsed?.focus || ''

    // 恢复只针对当前身份 + 当前 agentType 的最近一条 RUNNING；终态不会被重新提交。
    // 对齐与 restore 之间不再有任何 await，所以这次恢复的投影一定发生在同一世代里。
    runEpoch.value = identityEpoch.value
    void session.restore()
  },
  { immediate: true },
)

// 路由查询变化只重算表单字段：它不是一次身份切换，不能把当前会话的结果清掉。
watch(
  () => route.query,
  () => {
    const parsed = parseWorkspaceQuery(roleCode.value, route.query)
    analysisType.value = parsed?.analysisType || ''
    periodDays.value = parsed?.periodDays || 365
    focus.value = parsed?.focus || ''
    void consumeTargetRunIfAny()
  },
  { deep: true },
)

async function openTargetRun(runId, preloadedDetail = null) {
  const numericId = Number(runId)
  if (!Number.isInteger(numericId) || numericId <= 0) return
  const expectedEpoch = identityEpoch.value
  let detail = preloadedDetail
  if (!detail) {
    try {
      detail = await aiAgentRun(numericId)
    } catch {
      return
    }
  }
  if (expectedEpoch !== identityEpoch.value || !detail) return
  runEpoch.value = identityEpoch.value
  const status = String(detail.status || '').trim().toUpperCase()
  const payload = publishRunDetailPayload(detail)
  if (status === 'FAILED' && Object.keys(payload).length === 0) {
    historyResult.value = null
    shownResult.value = null
    selectedResultRunId.value = null
    selectedFailedRunId.value = numericId
    activeResultView.value = 'report'
    historyDrawerOpen.value = false
    historyFailure.value = detail.errorMessage || '任务执行失败'
  } else if (Object.keys(payload).length > 0) {
    historyFailure.value = ''
    selectedFailedRunId.value = null
    activeResultView.value = 'report'
    historyDrawerOpen.value = false
    selectedResultRunId.value = numericId
    historyResult.value = payload
  }
  historyRefresh.value += 1
}

function clearRunIdQueryParam() {
  if (!route?.query?.runId || typeof router?.replace !== 'function') return
  const nextQuery = { ...route.query }
  delete nextQuery.runId
  void router.replace({ path: route.path, query: nextQuery })
}

async function consumeTargetRunIfAny() {
  const pending = globalTracker.consumePendingOpenRun(agentType.value, identityKey.value)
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

onMounted(() => {
  void consumeTargetRunIfAny()
})

onActivated(() => {
  runEpoch.value = identityEpoch.value
  void session.restore()
  void consumeTargetRunIfAny()
})

function resetPeriodForAnalysis() {
  const analysis = ANALYSES[analysisType.value]
  if (analysis) periodDays.value = analysis.defaultPeriodDays
}

function updateFocus(value) {
  focus.value = boundFocus(value)
}

function safeAnalysisType() {
  if (!workspace.value) return ''
  return workspace.value.analyses.includes(analysisType.value)
    ? analysisType.value
    : workspace.value.defaultAnalysisType
}

function safePeriodDays(type) {
  const numericPeriod = Number(periodDays.value)
  return ALLOWED_PERIOD_DAYS.includes(numericPeriod)
    ? numericPeriod
    : ANALYSES[type].defaultPeriodDays
}

/** 角色请求体的公开字段集固定为 analysisType/periodDays(+focus)：身份与范围由服务端推导。 */
function buildPayload() {
  const safeType = safeAnalysisType()
  const payload = {
    analysisType: safeType,
    periodDays: safePeriodDays(safeType),
  }
  const safeFocus = boundFocus(focus.value)
  if (safeFocus) payload.focus = safeFocus
  return payload
}

/**
 * <strong>唯一入口：异步分析</strong>（2026-09-18 切到异步，2026-09-20 去掉同步按钮）。
 *
 * <p>为什么走异步：一次完整图运行（3~4 个专家的 ReAct 工具循环 + Supervisor 路由 +
 * final author + 兼容格式化）实测需要 25~55 秒，而同步道整份预算是 40 秒——实测
 * run 92 用满 15 轮 / 39 次调用直接撞 {@code maxDeadline}，run 96（学员）在只剩 1607ms 时
 * 被拒，作者因此拿不到额度、交付物只剩兜底文案（页面上的"优先级项"随之只剩空数组）。
 * 异步道是 120 秒，也正是设计 §12.1 写的"长链路的主要推荐路径"；验收实测同步道四个角色
 * 全部降级（61~72 码点），异步道四个角色全部成功（315~980 码点），因此不再向用户暴露同步按钮。
 * {@code session.submitSync} 仍保留为模块级能力（见 useAgentRunSession）。</p>
 *
 * <p>提交只返回运行句柄，结果由每秒轮询落到同一个会话结果上；刷新/换角色时的接管逻辑
 * 共用（{@code session.restore()}）。</p>
 */
async function submitAsync() {
  if (entrancesLocked.value || !workspace.value) return
  historyResult.value = null
  historyFailure.value = ''
  selectedResultRunId.value = null
  selectedFailedRunId.value = null
  activeResultView.value = 'report'
  historyDrawerOpen.value = false
  runEpoch.value = identityEpoch.value
  try {
    await session.submitAsync(buildPayload())
  } catch {
    // 边界错误只落在 session.error 上，由页面统一展示，绝不呈现成一次降级结果。
  }
}

/** 历史行选中：直接展示详情载荷（含图字段），不触发任何提交。 */
function restoreResult(historyPayload) {
  if (session.isActive.value) return
  historyFailure.value = ''
  selectedFailedRunId.value = null
  historyDrawerOpen.value = false
  if (!historyPayload) {
    selectedResultRunId.value = null
    activeResultView.value = 'report'
  }
  historyResult.value = historyPayload || null
}

function selectHistoryRun(runId) {
  if (session.isActive.value) return
  selectedResultRunId.value = runId ?? null
}

/** 历史失败行选中（无载荷）：在主列切到显式失败态并给出重试入口。 */
function showHistoryFailure(detail) {
  if (session.isActive.value) return
  historyResult.value = null
  shownResult.value = null
  selectedResultRunId.value = null
  selectedFailedRunId.value = detail?.runId ?? null
  activeResultView.value = 'report'
  historyDrawerOpen.value = false
  historyFailure.value = detail?.errorMessage || '历史任务执行失败'
}
</script>

<style scoped>
.role-agent-workspace,
.role-agent-workspace-empty {
  display: flex;
  flex-direction: column;
  gap: 16px;
  min-width: 0;
}

.role-agent-workspace-empty {
  padding: 24px;
  border: 1px solid var(--ws-border, var(--ydt-border, #e4e4e7));
  border-radius: 12px;
  background: var(--ws-surface, #ffffff);
}

.workspace-header,
.section-heading {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
}

.workspace-header {
  padding: 0 0 14px;
  border-bottom: 1px solid var(--ws-border, var(--ydt-border, #e4e4e7));
}

.workspace-header h1,
.section-heading h2 {
  margin: 0;
  color: var(--ws-ink, var(--ydt-text, #09090b));
  letter-spacing: -0.01em;
}

.workspace-header h1 {
  font-size: 22px;
  font-weight: 600;
  line-height: 1.3;
}

.workspace-header p {
  margin: 4px 0 0;
  color: var(--ws-ink-secondary, var(--ydt-text-secondary, #52525b));
  font-size: 13.5px;
}

.analysis-controls {
  padding: 14px 18px;
  border: 1px solid var(--ws-border, var(--ydt-border, #e4e4e7));
  border-radius: 12px;
  background: var(--ws-surface, #ffffff);
  box-shadow: 0 1px 2px rgba(9, 9, 11, 0.04);
}

.section-heading h2 {
  font-size: 14px;
  font-weight: 600;
}

.selected-analysis-pill {
  margin: 0;
  padding: 2px 10px;
  border: 1px solid var(--ws-border, var(--ydt-border, #e4e4e7));
  border-radius: 999px;
  background: var(--ws-surface-muted, #f4f4f5);
  color: var(--ws-ink-secondary, var(--ydt-text-secondary, #52525b));
  font-size: 12px;
  font-weight: 500;
}

.form-grid {
  display: grid;
  grid-template-columns: minmax(176px, 216px) minmax(112px, 136px) minmax(0, 1fr) auto;
  align-items: end;
  gap: 12px;
  margin-top: 12px;
}

.form-grid label {
  display: grid;
  gap: 6px;
  min-width: 0;
  color: var(--ws-ink-secondary, var(--ydt-text-secondary, #52525b));
  font-size: 12px;
  font-weight: 500;
}

.focus-field {
  grid-column: auto;
}

.focus-field :deep(.el-textarea__inner) {
  min-height: 34px !important;
  height: auto;
  padding: 6px 11px;
  line-height: 1.5;
  overflow: hidden;
}

.actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  margin-top: 0;
}

.workspace-alert {
  margin-top: 0;
}

/* 两栏版式：默认单栏；只有 ≥1200px 才让历史进侧栏，窄屏上它仍然只是主列下方的一段。 */
.workspace-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 18px;
  margin-top: 0;
}

.workspace-layout-side :deep(.run-history) {
  margin-top: 0;
}

@media (min-width: 1200px) {
  .workspace-layout {
    grid-template-columns: minmax(0, 1fr) 320px;
    align-items: start;
  }

  .workspace-layout.workspace-layout--diagnostics-wide {
    grid-template-columns: minmax(0, 1fr);
  }

  /* 侧栏吸附：长报告滚动时历史仍在视野内。 */
  .workspace-layout-side {
    position: sticky;
    top: 72px;
  }

  /*
   * 侧栏只有 320px：历史区若维持两列，每张卡片分到 ~143px，扣掉删除按钮、间距、内边距和
   * 时间/状态那一列之后，nowrap + ellipsis 的标题只剩 ~20px。组件里那条"窄屏回落单列"的媒体
   * 查询按**视口**判断，在侧栏里永远不会触发，所以由宿主把它压成单列。
   */
  .workspace-layout-side :deep(.run-list) {
    grid-template-columns: minmax(0, 1fr);
  }
}

.diagnostics-history-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.history-btn-icon {
  width: 14px;
  height: 14px;
  margin-right: 4px;
  flex-shrink: 0;
}

.workspace-layout-main,
.workspace-layout-side {
  min-width: 0;
}

.workspace-state-card {
  padding: 20px;
  border: 1px solid var(--ws-border, var(--ydt-border, #e4e4e7));
  border-radius: 12px;
  background: var(--ws-surface, #ffffff);
}

.workspace-state-card--idle {
  border-style: dashed;
  background: var(--ws-surface-muted, #f4f4f5);
  text-align: center;
  padding: 28px 20px;
}

.workspace-state-card h3 {
  margin: 0;
  color: var(--ws-ink, var(--ydt-text, #09090b));
  font-size: 15px;
  font-weight: 600;
}

.workspace-state-card p {
  margin: 8px 0 0;
  color: var(--ws-ink-secondary, var(--ydt-text-secondary, #52525b));
  font-size: 13.5px;
  line-height: 1.7;
}

.workspace-state-card--idle p {
  margin-top: 0;
}

.progress-label {
  color: var(--ws-primary, #2563eb) !important;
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
  border: 1px solid color-mix(in srgb, var(--ws-primary, #2563eb) 28%, transparent);
  border-radius: 999px;
  background: var(--ws-primary-soft, #eff6ff);
  color: var(--ws-primary, #2563eb);
  font-size: 12px;
  line-height: 1.5;
}

.loading-stage-stack {
  display: grid;
  gap: 14px;
}

.workspace-state-card--compact {
  padding: 14px 18px;
}

.workspace-state-card--failed {
  border-color: color-mix(in srgb, var(--destructive, #dc2626) 36%, transparent);
  background: color-mix(in srgb, var(--destructive, #dc2626) 7%, var(--ws-surface, #ffffff));
}

.failed-reason {
  color: var(--destructive, #dc2626) !important;
  font-weight: 500;
}

.failed-actions {
  margin-top: 14px;
}

@media (max-width: 960px) {
  .form-grid {
    grid-template-columns: minmax(0, 1fr) minmax(0, 1fr);
  }

  .focus-field {
    grid-column: 1 / -1;
  }

  .actions {
    grid-column: 1 / -1;
    justify-content: flex-end;
  }
}

@media (max-width: 640px) {
  .workspace-header,
  .section-heading {
    align-items: flex-start;
    flex-direction: column;
    gap: 8px;
  }

  .analysis-controls {
    padding: 14px;
  }

  .form-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .focus-field,
  .actions {
    grid-column: auto;
  }

  .actions {
    justify-content: stretch;
  }

  .actions :deep(.el-button) {
    flex: 1;
  }
}
</style>

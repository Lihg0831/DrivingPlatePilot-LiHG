<template>
  <section class="agent-panel" aria-labelledby="driving-agent-title">
    <div class="panel-head">
      <div>
        <h2 id="driving-agent-title">驾考练习建议</h2>
        <p>结合模拟考试、错题本和题库依据生成科目一/四练习计划</p>
      </div>
      <el-tag type="info" effect="plain">数据仅限本人</el-tag>
    </div>

    <el-form class="agent-form" label-position="top">
      <el-row :gutter="14" align="bottom">
        <el-col :xs="24" :sm="8" :md="6">
          <el-form-item label="练习科目">
            <el-radio-group v-model="form.subject" class="subject-group" :disabled="entrancesLocked">
              <el-radio-button :value="1">科目一</el-radio-button>
              <el-radio-button :value="4">科目四</el-radio-button>
            </el-radio-group>
          </el-form-item>
        </el-col>
        <el-col :xs="24" :sm="8" :md="5">
          <el-form-item label="统计范围">
            <el-select v-model="form.windowDays" style="width: 100%" :disabled="entrancesLocked">
              <el-option :value="7" label="近 7 天" />
              <el-option :value="30" label="近 30 天" />
              <el-option :value="90" label="近 90 天" />
              <el-option :value="180" label="近 180 天" />
              <el-option :value="365" label="近 1 年" />
            </el-select>
          </el-form-item>
        </el-col>
        <el-col :xs="24" :sm="8" :md="9">
          <el-form-item label="本次目标">
            <el-input
              v-model="form.goal"
              maxlength="200"
              show-word-limit
              :disabled="entrancesLocked"
              placeholder="例如：重点练习高速公路和安全驾驶"
              @keyup.enter="generateAsync"
            />
          </el-form-item>
        </el-col>
        <el-col :xs="24" :md="4">
          <el-form-item>
            <el-button
              data-testid="driving-agent-async"
              class="generate-button"
              type="primary"
              :icon="MagicStick"
              :loading="isActive"
              :disabled="entrancesLocked"
              @click="generateAsync"
            >
              生成建议
            </el-button>
          </el-form-item>
        </el-col>
      </el-row>
    </el-form>

    <el-alert
      v-if="errorMessage && mainState !== 'failed'"
      class="agent-alert"
      type="error"
      show-icon
      :closable="false"
      title="建议生成失败"
    >
      <template #default>
        <div class="error-state">
          <span>{{ errorMessage }}</span>
          <el-button
            data-testid="driving-agent-retry"
            text
            type="danger"
            :icon="Refresh"
            :disabled="entrancesLocked"
            @click="retryRun"
          >
            重试
          </el-button>
        </div>
      </template>
    </el-alert>
    <el-alert
      v-if="result?.degraded"
      class="agent-alert"
      type="warning"
      show-icon
      :closable="false"
      :title="result.baseline ? '当前数据不足，已返回基础计划' : '部分 AI 服务不可用，已返回结构化建议'"
    />

    <!--
      两栏版式（用户 2026-09-20）：历史区原来是表单上方的一整块，20 条两列网格把视口占满，
      真正要读的结论被挤到折叠线以下。1200px 以上分两栏（侧栏 320px、吸附），以下自动回落单栏，
      且历史栏在 DOM 里**排在主列之后**，视觉顺序与读屏顺序一致。
    -->
    <div data-testid="driving-agent-layout" class="agent-layout">
      <div data-testid="driving-agent-main" class="agent-layout-main">
        <section
          v-if="mainState === 'loading'"
          data-testid="driving-agent-loading"
          class="agent-state-card agent-state-card--loading"
          aria-live="polite"
        >
          <h3>正在生成个性化练习建议…</h3>
          <p>系统正在结合您的模拟考试成绩、错题本和题库依据进行分析，请稍候。</p>
        </section>

        <template v-else-if="mainState === 'result'">
          <div class="summary-grid">
            <div class="summary-item">
              <span>模拟次数</span>
              <strong>{{ result.examCount }}</strong>
            </div>
            <div class="summary-item">
              <span>平均分</span>
              <strong>{{ score(result.averageScore) }}</strong>
            </div>
            <div class="summary-item">
              <span>最近分数</span>
              <strong>{{ result.latestScore ?? '—' }}</strong>
            </div>
            <div class="summary-item">
              <span>错题数</span>
              <strong>{{ result.wrongQuestionCount }}</strong>
            </div>
            <div class="summary-item">
              <span>通过率</span>
              <strong>{{ percent(result.passRate) }}</strong>
            </div>
            <div class="summary-item">
              <span>趋势</span>
              <strong class="trend">{{ result.trend || '数据不足' }}</strong>
            </div>
          </div>
    
          <!--
            这里**刻意不再**渲染 `result.advice`（2026-09-20 最终评审 Critical 1）。

            服务端的 `advice` 是 `delivery` 的**投影**，不是另一份内容：`summarize()`
            （AgentGraphExecutionService:1440-1443）先把换行压成空格，再按
            `MAX_ADVICE_PROJECTION_CODE_POINTS = 160` 硬截（:200）。
            实测 40 条学员落库行里 28 条的 `advice` 正好 160 码点、**0 个换行**，
            run 454 的尾巴是 `…ect 8  高速 19   ## 针对性练习`——截在一半的章节标题上。

            这一段曾被渲染成「练习建议」，于是用户看到的正是"输出没有换行 / 一长条 /
            最后被截断"：症状出在这个投影上，不在 `delivery`（后者从来没有一行过：
            run 432 = 16 个换行，452/453/454 = 29/31/37 个换行）。完整交付物在下面由
            AgentDelivery 按章节渲染，那才是唯一的阅读路径。DTO 字段为兼容保留，不在此渲染。
          -->

          <!-- 完整交付物：唯一权威来源，安全 Markdown 由 AgentDelivery 渲染。 -->
          <div class="delivery-section">
            <AgentDelivery :delivery="deliveryText" title="完整练习计划" />
          </div>
    
          <!--
            编排摘要：图身份、轮次/模型调用/token、final author 与护栏降级原因（缺省为空态）。
            与 RoleAgentResult.vue 的那一份是**真重复**：两处都经同一批 @/utils/labelMaps 输出。
            标识符值（graphId / finalAuthor）未命中时保留英文兜底；护栏分类值相反 —— 见 formatGuardrailKind。
          -->
          <section v-if="orchestration" data-testid="driving-agent-orchestration" class="orchestration-section">
            <div class="section-title">图编排摘要</div>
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
          <el-row :gutter="18" class="detail-row">
            <el-col :xs="24" :md="12">
              <div class="detail-section">
                <div class="section-title">薄弱章节</div>
                <div v-if="result.weakChapters?.length" class="tag-list">
                  <el-tag v-for="item in result.weakChapters" :key="item" type="warning" effect="plain">{{ item }}</el-tag>
                </div>
                <span v-else class="muted">暂无足够数据</span>
              </div>
            </el-col>
            <el-col :xs="24" :md="12">
              <div class="detail-section">
                <div class="section-title">薄弱题型</div>
                <div v-if="result.weakQuestionTypes?.length" class="tag-list">
                  <el-tag v-for="item in result.weakQuestionTypes" :key="item" type="info" effect="plain">{{ item }}</el-tag>
                </div>
                <span v-else class="muted">暂无足够数据</span>
              </div>
            </el-col>
          </el-row>
    
          <div class="source-section">
            <div class="section-title">题库依据</div>
            <el-table v-if="result.sources?.length" :data="result.sources" size="small" border>
              <el-table-column prop="questionId" label="题目 ID" width="100" />
              <el-table-column prop="subject" label="科目" width="80">
                <template #default="{ row }">{{ row.subject === 4 ? '科目四' : '科目一' }}</template>
              </el-table-column>
              <el-table-column prop="chapter" label="章节" min-width="150" />
              <el-table-column label="相关度" width="100">
                <template #default="{ row }">{{ score(row.score) }}</template>
              </el-table-column>
            </el-table>
            <span v-else class="muted">本次没有检索到题库依据，建议以错题和模拟成绩为准。</span>
          </div>
    
          <!-- U4：仅在存在图执行或轨迹事件时渲染图轨迹，未启动图时不误报「图轨迹为空」。 -->
          <div v-if="showTrajectory" class="trajectory-section">
            <div class="section-title">图轨迹</div>
            <AgentTrajectoryTimeline :trajectory="trajectory" />
          </div>

          <el-collapse class="trace-section">
            <el-collapse-item title="查看执行轨迹" name="trace">
              <el-table :data="result.steps || []" size="small">
                <el-table-column label="步骤" width="180">
                  <template #default="{ row }">{{ formatToolName(row.tool) }}</template>
                </el-table-column>
                <el-table-column label="状态" width="100">
                  <template #default="{ row }">{{ formatStepStatus(row.status) }}</template>
                </el-table-column>
                <el-table-column prop="error" label="备注" show-overflow-tooltip />
              </el-table>
            </el-collapse-item>
          </el-collapse>
        </template>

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
            <el-button
              data-testid="driving-agent-retry"
              type="primary"
              :icon="Refresh"
              :disabled="entrancesLocked"
              @click="retryRun"
            >
              重新生成
            </el-button>
          </div>
        </section>

        <el-empty v-else description="提交练习目标后生成个性化建议" :image-size="76" />
      </div>
      <aside data-testid="driving-agent-side" class="agent-layout-side">
        <AgentRunHistory
          agent-type="STUDENT_DRIVING"
          :refresh-key="historyRefreshKey"
          @select="restoreHistoryResult"
          @select-failed="showHistoryFailure"
          @retry="retryRun"
        />
      </aside>
    </div>
  </section>
</template>

<script setup>
import { computed, onMounted, reactive, ref, watch } from 'vue'
import { MagicStick, Refresh } from '@element-plus/icons-vue'

import AgentDelivery from '@/components/ai/AgentDelivery.vue'
import AgentRunHistory from '@/components/ai/AgentRunHistory.vue'
import AgentTrajectoryTimeline from '@/components/ai/AgentTrajectoryTimeline.vue'
import { STUDENT_DRIVING_AGENT_TYPE, useAgentRunSession } from '@/features/agent/useAgentRunSession'
import {
  formatDegradedReason,
  formatFinalAuthor,
  formatGraphId,
  formatGuardrailKind,
  formatStepStatus,
  formatToolName,
} from '@/utils/labelMaps'

const form = reactive({
  subject: 1,
  // 页面表单默认 365 天（= 全部历史）；后端缺省同样是 365 天，两者一致。
  windowDays: 365,
  goal: '提升理论考试通过率',
})

const historyRefreshKey = ref(0)
const historyResult = ref(null)
const historyFailure = ref('')

const session = useAgentRunSession({
  agentType: STUDENT_DRIVING_AGENT_TYPE,
  pageKey: 'student-driving',
  // 终态（成功/降级/失败）都让历史列表重新拉取一次。
  onHistoryRefresh: () => {
    historyRefreshKey.value += 1
  },
})

// 唯一入口的活动锁：只要有任务在跑或正在恢复，按钮与表单就禁用。
const entrancesLocked = computed(() => session.isActive.value || session.recovering.value)
const isActive = session.isActive
const errorMessage = session.error

/**
 * 展示对象只有一个真值来源：
 * - 会话（提交 / 轮询 / 恢复）每产出一个新的结果就清掉历史覆盖，切回当前运行；
 * - 历史行被显式选中时临时覆盖为历史载荷（详情已经带上 delivery/orchestration/trajectory）。
 * 会话结果本身是只读引用，绝不被就地改写（就地写会静默失效）。
 */
const shownResult = ref(null)
watch(
  () => session.result.value,
  (payload) => {
    if (payload === undefined) return
    historyResult.value = null
    historyFailure.value = ''
    shownResult.value = payload
  },
  { immediate: true },
)
const result = computed(() => historyResult.value || shownResult.value)
const failureMessage = computed(() => historyFailure.value || errorMessage.value || '')
const mainState = computed(() => {
  if (isActive.value) return 'loading'
  if (result.value) return 'result'
  if (failureMessage.value) return 'failed'
  return 'idle'
})

const deliveryText = computed(() => (typeof result.value?.delivery === 'string' ? result.value.delivery : ''))
const orchestration = computed(() => result.value?.orchestration || null)
const formattedDegradedReason = computed(() => formatDegradedReason(orchestration.value?.degradedReason))
const trajectory = computed(() => (Array.isArray(result.value?.trajectory) ? result.value.trajectory : []))
const showTrajectory = computed(() => {
  if (trajectory.value.length > 0) return true
  const orch = orchestration.value
  if (!orch) return Boolean(result.value?.graphId)
  const zeroGraph = orch.turns === 0 && (orch.llmCallCount === 0 || orch.llmCallCount === undefined)
  return !zeroGraph && Boolean(orch.graphId || orch.turns > 0 || orch.llmCallCount > 0)
})

/** 学生请求的公开字段集固定为四项：身份、工具与重试字段一律由服务端推导。 */
function buildPayload() {
  return {
    subject: form.subject,
    windowDays: form.windowDays,
    goal: form.goal.trim() || '提升理论考试通过率',
    topK: 3,
  }
}

/**
 * <strong>唯一入口：异步生成建议</strong>（2026-09-18 切到异步，2026-09-20 去掉同步按钮）。
 *
 * <p>为什么走异步：一次完整图运行（4 个专家的 ReAct 工具循环 + 路由 + final author +
 * 兼容格式化）实测需要 25~55 秒，而同步道整份预算是 40 秒——真实运行因此反复以
 * {@code maxDeadline} 收场，或者让 final author 拿不到额度、交付物只剩兜底文案。异步道是
 * 120 秒（设计 §12.1 自己写的"长链路的主要推荐路径"）；验收实测同步道四个角色全部降级，
 * 异步道四个角色全部成功，因此不再向用户暴露同步按钮。{@code session.submitSync} 仍保留为
 * 模块级能力（见 useAgentRunSession）。提交只返回运行句柄，结果由每秒轮询落到同一个会话结果上，
 * 用户看到的是"分析中…"而不是 40 秒后的一次降级。</p>
 */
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

/** 历史行选中：直接展示详情载荷（含图字段），不触发任何提交。 */
function restoreHistoryResult(historyPayload) {
  if (session.isActive.value) return
  historyFailure.value = ''
  historyResult.value = historyPayload || null
}

/** 历史失败行选中（无载荷）：在主列切到显式失败态并给出重试入口。 */
function showHistoryFailure(detail) {
  if (session.isActive.value) return
  historyResult.value = null
  shownResult.value = null
  historyFailure.value = detail?.errorMessage || '历史任务执行失败'
}

onMounted(() => {
  void session.restore()
})

function score(value) {
  if (value === null || value === undefined || Number.isNaN(Number(value))) return '—'
  return Number(value).toFixed(1)
}

function percent(value) {
  const formatted = score(value)
  return formatted === '—' ? formatted : `${formatted}%`
}
</script>

<style scoped>
.agent-panel {
  margin-top: 28px;
  padding-top: 24px;
  border-top: 1px solid var(--ydt-border);
}

.panel-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
}

.panel-head h2 {
  margin: 0;
  color: var(--ydt-text);
  font-size: 18px;
}

.panel-head p {
  margin: 4px 0 0;
  color: var(--ydt-text-secondary);
  font-size: 13px;
}

.agent-form {
  margin-top: 18px;
}

.subject-group,
.generate-button {
  width: 100%;
}

.agent-alert {
  margin-top: 14px;
}

.error-state {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

/* 两栏版式：默认单栏；只有 ≥1200px 才让历史进侧栏，窄屏上它仍然只是主列下方的一段。 */
.agent-layout {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 20px;
  margin-top: 20px;
}

@media (min-width: 1200px) {
  .agent-layout {
    grid-template-columns: minmax(0, 1fr) 320px;
    align-items: start;
  }

  /* 侧栏吸附：长报告滚动时历史与编排摘要仍在视野内。 */
  .agent-layout-side {
    position: sticky;
    top: 16px;
  }

  /*
   * 侧栏只有 320px：历史区若维持两列，每张卡片分到 ~143px，扣掉删除按钮、间距、内边距和
   * 时间/状态那一列之后，nowrap + ellipsis 的标题只剩 ~20px —— 两个字，正好把"卡片没有信息量"
   * 这件事做得更绝。组件里那条"窄屏回落单列"的媒体查询按**视口**判断，在 320px 的侧栏里
   * 永远不会触发，所以由宿主把它压成单列（只有宿主知道自己的栏宽）。
   */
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
  border: 1px solid var(--ydt-border);
  border-radius: 8px;
  background: #f8fafc;
}

.agent-state-card h3 {
  margin: 0;
  color: var(--ydt-text);
  font-size: 16px;
}

.agent-state-card p {
  margin: 8px 0 0;
  color: var(--ydt-text-secondary);
  font-size: 14px;
  line-height: 1.7;
}

.agent-state-card--failed {
  border-color: #f3c6c6;
  background: #fff7f7;
}

.failed-reason {
  color: #a43737 !important;
  font-weight: 500;
}

.failed-actions {
  margin-top: 14px;
}

.summary-grid {
  display: grid;
  grid-template-columns: repeat(6, minmax(0, 1fr));
  gap: 10px;
  margin-top: 20px;
}

.summary-item {
  min-height: 74px;
  padding: 12px;
  border: 1px solid var(--ydt-border);
  border-radius: 8px;
  background: #f8fafc;
}

.summary-item span {
  color: var(--ydt-text-secondary);
  font-size: 12px;
}

.summary-item strong {
  display: block;
  margin-top: 6px;
  color: var(--ydt-text);
  font-size: 20px;
  line-height: 1.1;
}

.summary-item .trend {
  color: #1450aa;
  font-size: 16px;
}

.delivery-section,
.orchestration-section,
.source-section,
.trajectory-section,
.trace-section {
  margin-top: 20px;
}

.orchestration-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(150px, 1fr));
  gap: 8px;
  margin: 0;
}

.orchestration-item {
  min-width: 0;
  padding: 9px 10px;
  border: 1px solid var(--ydt-border);
  border-radius: 6px;
  background: #f8fafc;
}

.orchestration-item dt {
  color: var(--ydt-text-muted);
  font-size: 12px;
}

.orchestration-item dd {
  margin: 4px 0 0;
  color: var(--ydt-text);
  font-size: 13px;
  overflow-wrap: anywhere;
}

.detail-row {
  margin-top: 18px;
}

.detail-section {
  height: 100%;
  padding: 14px 16px;
  border: 1px solid var(--ydt-border);
  border-radius: 8px;
}

.section-title {
  margin-bottom: 10px;
  color: var(--ydt-text);
  font-size: 14px;
  font-weight: 600;
}

.tag-list {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.muted {
  color: var(--ydt-text-muted);
  font-size: 13px;
}

.trace-section :deep(.el-collapse-item__header) {
  color: var(--ydt-text-secondary);
  font-size: 13px;
}

@media (max-width: 900px) {
  .summary-grid {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}

@media (max-width: 560px) {
  .panel-head {
    flex-direction: column;
  }

  .summary-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>

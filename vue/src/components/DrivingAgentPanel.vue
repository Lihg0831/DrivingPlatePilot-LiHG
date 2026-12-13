<template>
  <section class="agent-panel" aria-labelledby="driving-agent-title">
    <div class="panel-head">
      <div>
        <h2 id="driving-agent-title">驾考练习建议</h2>
        <p>结合模拟考试、错题本和交规题库生成科目一/四练习计划</p>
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

    <!--
      两栏版式：1200px 以上分两栏（侧栏 320px、吸附），以下自动回落单栏，
      历史栏在 DOM 中排在主列之后，视觉顺序与读屏顺序一致。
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

        <div
          v-else-if="mainState === 'result'"
          data-testid="driving-agent-dashboard"
          class="dashboard-stack"
        >
          <StatusBannerCard
            :badge="dashboard.statusBadge"
            :subtitle="studentSubtitle"
            :degraded="Boolean(result?.degraded)"
          />

          <MetricCardStrip :cards="dashboard.metricCards" />

          <template
            v-for="(series, index) in dashboard.chartSeries"
            :key="`student-chart-${series.type}-${series.title}-${index}`"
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

          <HighlightActionList
            :highlights="dashboard.highlights"
            highlights-title="薄弱专项提醒"
            :plain-actions="dashboard.plainActions"
            actions-title="今天先练这 3 件事"
            :delivery="deliveryText"
            delivery-title="查看完整练习计划"
          />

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
        </div>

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

import AgentRunHistory from '@/components/ai/AgentRunHistory.vue'
import HighlightActionList from '@/components/ai/dashboard/HighlightActionList.vue'
import MetricCardStrip from '@/components/ai/dashboard/MetricCardStrip.vue'
import RiskSegmentBar from '@/components/ai/dashboard/RiskSegmentBar.vue'
import SimpleBarChart from '@/components/ai/dashboard/SimpleBarChart.vue'
import StatusBannerCard from '@/components/ai/dashboard/StatusBannerCard.vue'
import { resolveStudentDashboard } from '@/components/ai/dashboard/dashboardFallback'
import { STUDENT_DRIVING_AGENT_TYPE, useAgentRunSession } from '@/features/agent/useAgentRunSession'

const DEFAULT_LOADING_LABEL = '正在整理你的学习数据，请稍候…'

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

const dashboard = computed(() => resolveStudentDashboard(result.value))
const deliveryText = computed(() => (typeof result.value?.delivery === 'string' ? result.value.delivery : ''))

const studentSubtitle = computed(() => {
  const subjectNum = Number(result.value?.subject ?? form.subject)
  const subjectLabel = subjectNum === 4 ? '科目四' : '科目一'
  const days = Number(result.value?.windowDays ?? form.windowDays)
  const windowText = Number.isFinite(days) && days > 0 ? `近 ${days} 天` : '近期'
  return `${subjectLabel} · ${windowText}学习概览`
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

/** 学生请求的公开字段集固定为四项：身份、工具与重试字段一律由服务端推导。 */
function buildPayload() {
  return {
    subject: form.subject,
    windowDays: form.windowDays,
    goal: form.goal.trim() || '提升理论考试通过率',
    topK: 3,
  }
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
  historyResult.value = historyPayload || null
}

function showHistoryFailure(detail) {
  if (session.isActive.value) return
  historyResult.value = null
  shownResult.value = null
  historyFailure.value = detail?.errorMessage || '历史任务执行失败'
}

onMounted(() => {
  void session.restore()
})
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

  .agent-layout-side {
    position: sticky;
    top: 16px;
  }

  .agent-layout-side :deep(.run-list) {
    grid-template-columns: minmax(0, 1fr);
  }
}

.agent-layout-main,
.agent-layout-side {
  min-width: 0;
}

.dashboard-stack {
  display: grid;
  gap: 14px;
}

.agent-state-card {
  padding: 20px;
  border: 1px solid var(--ydt-border);
  border-radius: 10px;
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

.progress-label {
  color: var(--el-color-primary, #2563eb) !important;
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
  border: 1px solid #dbeafe;
  border-radius: 999px;
  background: #eff6ff;
  color: #1d4ed8;
  font-size: 12px;
  line-height: 1.5;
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

.references-details {
  border: 1px solid var(--el-border-color, #dcdfe6);
  border-radius: 10px;
  background: var(--el-bg-color, #ffffff);
}

.references-summary {
  padding: 12px 16px;
  color: var(--el-text-color-regular, #475569);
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
  border-top: 1px solid var(--el-border-color-lighter, #eef2f6);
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
  padding: 1px 8px;
  border-radius: 999px;
  background: #eef2ff;
  color: #3730a3;
  font-size: 11px;
  font-weight: 600;
}

.ref-chapter {
  color: var(--el-text-color-primary, #1e293b);
}

@media (max-width: 560px) {
  .panel-head {
    flex-direction: column;
  }
}
</style>

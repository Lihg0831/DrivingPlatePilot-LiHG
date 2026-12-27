<template>
  <section :class="['run-history', { 'run-history--compact': compact }]" aria-labelledby="agent-history-title">
    <div class="history-head">
      <div>
        <h3 id="agent-history-title">历史任务</h3>
        <span>共 {{ total }} 条</span>
      </div>
      <el-tooltip content="刷新历史" placement="top">
        <el-button
          circle
          :icon="Refresh"
          :loading="loading"
          aria-label="刷新历史"
          @click="loadRuns"
        />
      </el-tooltip>
    </div>

    <el-alert
      v-if="loadError"
      class="history-alert"
      type="error"
      :title="loadError"
      show-icon
      :closable="false"
    >
      <template #default>
        <el-button text type="danger" :icon="Refresh" @click="loadRuns">重新加载</el-button>
      </template>
    </el-alert>

    <div v-loading="loading" class="run-list" aria-live="polite">
      <el-empty v-if="!loading && !runs.length" description="暂无历史任务" :image-size="58" />
      <div v-for="run in runs" v-else :key="run.id" class="run-row">
        <button
          :class="['run-item', `run-item--${statusType(run.status)}`, { selected: isRunSelected(run.id) }]"
          type="button"
          :data-run-id="run.id"
          @click="selectRun(run)"
        >
          <span class="run-main">
            <span class="run-title" :title="run.title || 'Agent 任务'">{{ run.title || 'Agent 任务' }}</span>
            <span class="run-summary">{{ plainSummary(run.summary) || statusLabel(run.status) }}</span>
          </span>
          <span class="run-meta">
            <el-tag :type="statusType(run.status)" effect="light" size="small">
              {{ statusLabel(run.status) }}
            </el-tag>
            <time class="run-time" :datetime="String(run.completedAt || run.startedAt || '')">
              {{ relativeTime(run.completedAt || run.startedAt) }}
            </time>
          </span>
        </button>
        <el-tooltip content="删除这条历史任务" placement="top">
          <el-button
            class="run-delete"
            text
            :icon="Delete"
            :loading="deletingId === run.id"
            aria-label="删除历史任务"
            data-testid="agent-run-delete"
            @click="handleDelete(run)"
          />
        </el-tooltip>
      </div>
    </div>

    <el-alert
      v-if="deleteError"
      data-testid="agent-run-delete-error"
      class="history-alert"
      type="error"
      :title="deleteError"
      show-icon
      :closable="false"
    />

    <div v-if="runs.length" class="history-pagination">
      <el-select
        v-model="pageSize"
        data-testid="agent-run-page-size"
        class="page-size-select"
        size="small"
        aria-label="每页条数"
        @change="changePageSize"
      >
        <el-option v-for="size in PAGE_SIZES" :key="size" :label="`每页 ${size} 条`" :value="size" />
      </el-select>
      <el-pagination
        v-if="total > pageSize"
        size="small"
        background
        layout="prev, pager, next"
        :pager-count="5"
        :current-page="page"
        :page-size="pageSize"
        :total="total"
        @current-change="changePage"
      />
    </div>

    <el-alert
      v-if="selectedError"
      class="history-alert"
      type="error"
      title="历史任务执行失败"
      show-icon
      :closable="false"
    >
      <template #default>
        <div class="history-error">
          <span>{{ selectedError }}</span>
          <el-button
            v-if="selectedStatus === 'FAILED'"
            data-history-retry
            text
            type="danger"
            :icon="Refresh"
            @click="$emit('retry')"
          >
            重试
          </el-button>
        </div>
      </template>
    </el-alert>
  </section>
</template>

<script setup>
import { ref, watch } from 'vue'
import { Delete, Refresh } from '@element-plus/icons-vue'
import { ElMessageBox } from 'element-plus'

import { aiAgentRun, aiAgentRuns, deleteAgentRun } from '@/api/ai'
import { DETAIL_RUN_KEYS } from '@/features/agent/runDetailKeys'

const props = defineProps({
  agentType: { type: String, required: true },
  refreshKey: { type: [Number, String], default: 0 },
  /**
   * 当前登录身份。列表本身按 agentType 过滤、由服务端推导身份，但**选中态是纯前端状态**：
   * 换了身份之后，上一位身份选中的行、以及它留下的"任务仍在执行中"/加载失败文案必须一起清掉，
   * 否则新身份的页面下会挂着旧身份的结论。默认空串表示调用方不区分身份。
   */
  identity: { type: String, default: '' },
  /** 紧凑单列模式（用于窄侧栏与管理员诊断抽屉，避免两列网格与分页条横向挤压）。 */
  compact: { type: Boolean, default: false },
  /** 宿主当前展示的运行 ID（用于抽屉重新挂载时同步高亮与删除当前展示任务）。 */
  activeRunId: { type: [Number, String], default: null },
})

const emit = defineEmits(['select', 'select-failed', 'select-run', 'retry'])

/**
 * 每页条数可切换。默认 8：历史区在宽屏是侧栏、在窄屏是列表上方的一段，
 * 20 条两列网格会把整个视口占满，真正要看的结论反而被挤到折叠线以下。
 */
const PAGE_SIZES = [8, 16, 32]
const pageSize = ref(PAGE_SIZES[0])
const page = ref(1)
const total = ref(0)
const runs = ref([])
const loading = ref(false)
const loadError = ref('')
const selectedRunId = ref(null)
const selectedStatus = ref('')
const selectedError = ref('')
const deletingId = ref(null)
const deleteError = ref('')
let requestToken = 0

watch(
  () => [props.agentType, props.refreshKey],
  () => {
    page.value = 1
    loadRuns()
  },
  { immediate: true },
)

// 身份变化：清掉选中行与它的错误文案（列表由上面的 watch 重新拉取）。
watch(
  () => props.identity,
  () => resetSelection(),
)

function isRunSelected(runId) {
  if (selectedRunId.value != null) {
    return String(selectedRunId.value) === String(runId)
  }
  return props.activeRunId != null && String(props.activeRunId) === String(runId)
}

function resetSelection() {
  selectedRunId.value = null
  selectedStatus.value = ''
  selectedError.value = ''
  loadError.value = ''
  deleteError.value = ''
}

async function loadRuns() {
  const current = ++requestToken
  loading.value = true
  loadError.value = ''
  // 换 agentType / 翻页 / 手动刷新都会走到这里：上一次删除的错误属于上一份列表，不能挂在新的上面。
  deleteError.value = ''
  try {
    const response = await aiAgentRuns({
      agentType: props.agentType,
      page: page.value,
      // 模板里 ref 会自动解包，这里不会：直接传 pageSize 会把 ref 对象发到请求体上。
      pageSize: pageSize.value,
    })
    if (current !== requestToken) return
    const items = Array.isArray(response?.items) ? response.items : []
    const loadedTotal = Number(response?.total || 0)
    runs.value = items
    total.value = loadedTotal
    // 删除是**第一个会让列表变短的操作**：删掉最后一页的最后一条之后，服务端仍按旧页码返回空数组，
    // 页面就会停在「暂无历史任务」而前面的页其实还有数据（分页条也随 total 缩小而消失，用户无法自救）。
    // 因此这里把页码收敛回最后一页并重新拉取一次；只在**页码真的需要变小**时收敛（严格递减），
    // 所以不存在反复重拉的可能。
    const lastPage = Math.max(1, Math.ceil(loadedTotal / pageSize.value))
    if (items.length === 0 && loadedTotal > 0 && page.value > lastPage) {
      page.value = lastPage
      await loadRuns()
      return
    }
  } catch (error) {
    if (current !== requestToken) return
    runs.value = []
    total.value = 0
    loadError.value = error?.message || '历史任务加载失败'
  } finally {
    if (current === requestToken) loading.value = false
  }
}

/**
 * 把详情顶层的图字段并进结果载荷。**不就地改写** detail.result：调用方（页面会话）的状态引用是
 * 深只读的，就地写入会静默失效，而且会污染后续读取同一对象的代码。旧历史行没有这些字段时，
 * 结果对象保持原样，兼容空态由展示组件负责。
 */
function withGraphFields(detail) {
  const payload = detail?.result && typeof detail.result === 'object' ? { ...detail.result } : null
  if (!payload) return null
  for (const key of DETAIL_RUN_KEYS) {
    const value = detail?.[key]
    if (value === undefined || value === null) continue
    if (payload[key] !== undefined) continue
    payload[key] = value
  }
  return payload
}

async function selectRun(run) {
  selectedRunId.value = run.id
  selectedStatus.value = run.status
  selectedError.value = ''
  try {
    const detail = await aiAgentRun(run.id)
    if (selectedRunId.value !== run.id) return
    selectedStatus.value = detail?.status || run.status
    const payload = withGraphFields(detail)
    if (payload) {
      emit('select-run', detail?.id ?? run.id)
      emit('select', payload)
      return
    }
    const errorMsg = detail?.errorMessage
      || (detail?.status === 'RUNNING' ? '任务仍在执行中' : '历史记录没有可恢复的结果')
    selectedError.value = errorMsg
    if (selectedStatus.value === 'FAILED') {
      emit('select-failed', {
        runId: run.id,
        status: selectedStatus.value,
        errorMessage: errorMsg,
      })
    }
  } catch (error) {
    if (selectedRunId.value === run.id) {
      selectedError.value = error?.message || '历史任务详情加载失败'
    }
  }
}

/**
 * 删除一条历史任务。二次确认沿用项目既有的 `ElMessageBox.confirm` 用法（QuestionList / AiChatPanel）：
 * 取消或关闭弹窗都不是错误，直接返回；真正的删除失败把原因留在页面上，绝不静默吞掉。
 *
 * **在飞锁在弹窗打开之前就上锁**（`deletingId`）：确认框本身的等待期也是一个窗口，两次快速点击
 * 会开出两个框、发两条 DELETE；第二条只会匹配 0 行，于是用户会收到"不存在或无权访问"——一条
 * 针对他刚刚自己删成功的记录的假消息。锁提前之后第二次点击根本进不来（`finally` 里释放）。
 *
 * 删掉的正是当前展示的那条时，除了清掉选中态，还 `emit('select', null)`：两个调用方
 * （RoleAgentWorkspace / DrivingAgentPanel）都把 falsy 载荷当成"没有可展示的结果"，于是
 * 已经不存在的那条不会继续挂在页面上（任务正在跑时调用方自己会忽略这次清空）。
 */
async function handleDelete(run) {
  if (deletingId.value != null) return
  deletingId.value = run.id
  deleteError.value = ''
  try {
    try {
      await ElMessageBox.confirm('删除后无法恢复这条历史任务。', '删除历史任务', {
        confirmButtonText: '删除',
        cancelButtonText: '取消',
        type: 'warning',
      })
    } catch {
      return
    }
    await deleteAgentRun(run.id)
    const deletedDisplayed = selectedRunId.value === run.id
      || (props.activeRunId != null && String(props.activeRunId) === String(run.id))
    if (deletedDisplayed) {
      resetSelection()
      emit('select-run', null)
      emit('select', null)
    }
    await loadRuns()
  } catch (error) {
    deleteError.value = error?.message || '删除失败，请稍后重试'
  } finally {
    deletingId.value = null
  }
}

function changePage(nextPage) {
  page.value = nextPage
  selectedRunId.value = null
  selectedStatus.value = ''
  selectedError.value = ''
  loadRuns()
}

/**
 * 换每页条数：页码必须先回到第 1 页（旧页码在新页长下可能越界），选中态则整份作废
 * —— 这里复用 resetSelection()，而不是只手清 selectedRunId：失败横幅挂在 selectedError 上、
 * 它的重试按钮还挂在 selectedStatus 上，只清 id 会让一条"历史任务执行失败"的横幅留在一个
 * 已经没有选中行的页面上（changePage 早就是整份清的）。
 */
function changePageSize() {
  page.value = 1
  resetSelection()
  loadRuns()
}

function plainSummary(raw) {
  if (typeof raw !== 'string') return ''
  return raw
    .replace(/^\s*#{1,6}\s*/gm, '')
    .replace(/\*\*([^*]+)\*\*/g, '$1')
    .replace(/`([^`]+)`/g, '$1')
    .replace(/^\s*[-*•]\s+/gm, '')
    .replace(/\s+/g, ' ')
    .trim()
}

function isAdminHistory() {
  return props.agentType === 'ADMIN_GOVERNANCE'
}

function statusLabel(status) {
  return {
    SUCCEEDED: '已完成',
    DEGRADED: isAdminHistory() ? '已降级' : '已完成',
    FAILED: '失败',
    RUNNING: '执行中',
  }[status] || status || '未知'
}

function statusType(status) {
  return {
    SUCCEEDED: 'success',
    DEGRADED: isAdminHistory() ? 'warning' : 'success',
    FAILED: 'danger',
    RUNNING: 'info',
  }[status] || 'info'
}

function formatTime(value) {
  if (!value) return ''
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return ''
  return new Intl.DateTimeFormat('zh-CN', {
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  }).format(date)
}

/**
 * 相对时间：历史列表是"最近发生了什么"的视图，绝对时间戳对判断新旧没有帮助。
 * 超过 7 天回落绝对日期；无法解析时返回空串（绝不显示 Invalid Date）。
 */
function relativeTime(value) {
  if (!value) return ''
  const target = new Date(value)
  if (Number.isNaN(target.getTime())) return ''
  const diffMinutes = Math.round((Date.now() - target.getTime()) / 60000)
  if (diffMinutes < 1) return '刚刚'
  if (diffMinutes < 60) return `${diffMinutes} 分钟前`
  const diffHours = Math.round(diffMinutes / 60)
  if (diffHours < 24) return `${diffHours} 小时前`
  const diffDays = Math.round(diffHours / 24)
  if (diffDays <= 7) return `${diffDays} 天前`
  return formatTime(value)
}
</script>

<style scoped>
.run-history {
  min-width: 0;
  overflow: hidden;
  margin-top: 0;
  padding: 14px;
  border: 1px solid var(--ws-border, var(--ydt-border, #e4e4e7));
  border-radius: 12px;
  background: var(--ws-surface-muted, #f4f4f5);
}

.run-history--compact .run-list {
  grid-template-columns: minmax(0, 1fr);
}

.history-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}

.history-head > div {
  display: flex;
  align-items: baseline;
  gap: 8px;
}

.history-head h3 {
  margin: 0;
  color: var(--ws-ink, var(--ydt-text, #09090b));
  font-size: 14.5px;
  font-weight: 600;
}

.history-head span {
  color: var(--ws-ink-muted, var(--ydt-text-muted, #71717a));
  font-size: 12px;
}

.run-list {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 6px;
  min-height: 90px;
  margin-top: 10px;
}

.run-row {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: 4px;
  min-width: 0;
}

.run-item {
  display: grid;
  grid-template-columns: minmax(0, 1fr) auto;
  align-items: center;
  gap: 10px;
  min-width: 0;
  min-height: 44px;
  padding: 8px 10px 8px 12px;
  border-top: 1px solid var(--ws-border, #e4e4e7);
  border-right: 1px solid var(--ws-border, #e4e4e7);
  border-bottom: 1px solid var(--ws-border, #e4e4e7);
  border-left: 3px solid transparent;
  border-radius: 8px;
  background: var(--ws-surface, #ffffff);
  color: inherit;
  cursor: pointer;
  text-align: left;
  transition: border-top-color 0.15s ease, border-right-color 0.15s ease, border-bottom-color 0.15s ease, background-color 0.15s ease;
}

/* 状态色条：一眼分得出成功 / 降级 / 失败 / 执行中。类名由 statusType 派生，见模板。 */
.run-item--success { border-left-color: #059669; }
.run-item--warning { border-left-color: #d97706; }
.run-item--danger { border-left-color: #dc2626; }
.run-item--info { border-left-color: #2563eb; }

/*
 * hover 与选中态只允许改**其余三条边**：border-color 简写会把 border-left-color 一起涂掉，
 * 于是状态色条恰好在这一行被高亮时消失，而选中态的蓝又与 RUNNING（info）的蓝一模一样 ——
 * 用户最需要"这行是什么状态"的时刻反而读不出来了。
 */
.run-item:hover {
  border-top-color: color-mix(in srgb, var(--ws-primary, #2563eb) 45%, var(--ws-border, #e4e4e7));
  border-right-color: color-mix(in srgb, var(--ws-primary, #2563eb) 45%, var(--ws-border, #e4e4e7));
  border-bottom-color: color-mix(in srgb, var(--ws-primary, #2563eb) 45%, var(--ws-border, #e4e4e7));
}

/* 选中态另走一个通道：右侧内色带 + 浅蓝底，左侧状态色条原样保留。
   （内色带不吃布局，也不会与 RUNNING 的蓝色左条混为一谈。） */
.run-item.selected {
  border-top-color: var(--ws-primary, #2563eb);
  border-right-color: var(--ws-primary, #2563eb);
  border-bottom-color: var(--ws-primary, #2563eb);
  background: var(--ws-primary-soft, #eff6ff);
  box-shadow: inset -3px 0 0 var(--ws-primary, #2563eb);
}

.run-main,
.run-meta {
  display: grid;
  gap: 4px;
  min-width: 0;
}

.run-title,
.run-summary {
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.run-title {
  color: var(--ws-ink, var(--ydt-text, #09090b));
  font-size: 13px;
  font-weight: 600;
}

.run-summary,
.run-meta time {
  color: var(--ws-ink-secondary, var(--ydt-text-secondary, #52525b));
  font-size: 12px;
}

.run-meta {
  justify-items: end;
}

.run-delete {
  width: 30px;
  height: 30px;
  padding: 0;
  color: var(--ws-ink-muted, #71717a);
}

.run-delete:hover,
.run-delete:focus-visible {
  background: color-mix(in srgb, var(--destructive, #dc2626) 14%, transparent);
  color: var(--destructive, #dc2626);
  outline: none;
}

.history-pagination {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  min-width: 0;
  margin-top: 10px;
}

.history-pagination :deep(.el-pagination) {
  max-width: 100%;
  flex-wrap: wrap;
  justify-content: flex-end;
  --el-pagination-button-width-small: 24px;
  --el-pagination-button-height-small: 24px;
  --el-pagination-font-size-small: 12px;
}

.history-pagination :deep(.el-pager) {
  flex-wrap: wrap;
  row-gap: 4px;
}

.run-history--compact :deep(.el-pagination.is-background .el-pager li),
.run-history--compact :deep(.el-pagination.is-background .btn-prev),
.run-history--compact :deep(.el-pagination.is-background .btn-next) {
  margin: 0 2px;
}

.page-size-select {
  width: 96px;
  flex-shrink: 0;
}

.history-alert {
  margin-top: 10px;
}

.history-error {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  width: 100%;
}

@media (max-width: 720px) {
  .run-list {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>

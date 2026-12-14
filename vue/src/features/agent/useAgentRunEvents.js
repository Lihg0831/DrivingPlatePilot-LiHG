import { getCurrentScope, onScopeDispose, readonly, ref } from 'vue'

import * as aiApi from '@/api/ai'

function resolveDefaultStreamFn() {
  try {
    return typeof aiApi.streamAgentRunEvents === 'function' ? aiApi.streamAgentRunEvents : null
  } catch {
    return null
  }
}

/**
 * 面向页面展示的通俗进度阶段枚举（SPEC-04 §14.3）。
 * 严禁把底层英文节点名、图编排或 Token 细节透传到非管理员视图。
 */
export const AGENT_PROGRESS_STAGE = Object.freeze({
  IDLE: 'IDLE',
  ACCEPTED: 'ACCEPTED',
  ANALYZING: 'ANALYZING',
  GENERATING: 'GENERATING',
  COMPLETED: 'COMPLETED',
  FAILED: 'FAILED',
})

const DEFAULT_STAGE_LABELS = Object.freeze({
  [AGENT_PROGRESS_STAGE.IDLE]: '',
  [AGENT_PROGRESS_STAGE.ACCEPTED]: '已受理，正在准备分析',
  [AGENT_PROGRESS_STAGE.ANALYZING]: '正在整理数据与事实',
  [AGENT_PROGRESS_STAGE.GENERATING]: '正在生成简洁建议',
  [AGENT_PROGRESS_STAGE.COMPLETED]: '分析已完成',
  [AGENT_PROGRESS_STAGE.FAILED]: '分析未能完成',
})

const HAS_CHINESE_RE = /[\u4e00-\u9fff]/
const SNAKE_OR_KEBAB_IDENTIFIER_RE = /[a-zA-Z]+[_-][a-zA-Z0-9_-]+/
const CAMEL_CASE_IDENTIFIER_RE = /[a-z]+[A-Z][a-zA-Z0-9]*/
const TECHNICAL_KEYWORD_RE = /\b(node|graph|expert|author|supervisor|tool|react|llm|token|prompt|exception|error|nullpointer)\b/i

function isAbortError(err) {
  return Boolean(err && (err.name === 'AbortError' || err.code === 'ERR_CANCELED'))
}

function normalizeUpper(value) {
  return typeof value === 'string' ? value.trim().toUpperCase() : ''
}

/**
 * 把后端事件名与载荷归一化为前端通俗阶段。
 */
function resolveStage(eventName, data) {
  if (eventName === 'run.accepted') return AGENT_PROGRESS_STAGE.ACCEPTED
  if (eventName === 'author.started') return AGENT_PROGRESS_STAGE.GENERATING
  if (eventName === 'run.completed') return AGENT_PROGRESS_STAGE.COMPLETED
  if (eventName === 'run.failed') return AGENT_PROGRESS_STAGE.FAILED

  const rawStage = normalizeUpper(data?.stage)
  if (rawStage === 'ACCEPTED' || rawStage === 'QUEUED') {
    return AGENT_PROGRESS_STAGE.ACCEPTED
  }
  if (
    rawStage === 'GENERATING'
    || rawStage === 'GENERATING_REPORT'
    || rawStage === 'AUTHOR'
    || rawStage === 'AUTHORING'
    || rawStage === 'WRITING'
  ) {
    return AGENT_PROGRESS_STAGE.GENERATING
  }
  if (rawStage === 'COMPLETED' || rawStage === 'SUCCEEDED' || rawStage === 'DEGRADED') {
    return AGENT_PROGRESS_STAGE.COMPLETED
  }
  if (rawStage === 'FAILED') {
    return AGENT_PROGRESS_STAGE.FAILED
  }

  const rawNode = typeof data?.node === 'string' ? data.node.toLowerCase() : ''
  if (rawNode.includes('author')) {
    return AGENT_PROGRESS_STAGE.GENERATING
  }

  return AGENT_PROGRESS_STAGE.ANALYZING
}

/**
 * 清洗并校验面向用户的中文进度文案：
 * 只要出现英文内部节点名、驼峰/下划线标识符、异常关键字或不含中文，一律回退到对应阶段的大白话默认文案。
 */
export function sanitizeProgressLabel(rawLabel, stage) {
  const fallback = DEFAULT_STAGE_LABELS[stage] ?? DEFAULT_STAGE_LABELS[AGENT_PROGRESS_STAGE.ANALYZING]
  if (typeof rawLabel !== 'string') return fallback
  const trimmed = rawLabel.trim()
  if (!trimmed) return fallback
  if (!HAS_CHINESE_RE.test(trimmed)) return fallback
  if (SNAKE_OR_KEBAB_IDENTIFIER_RE.test(trimmed)) return fallback
  if (CAMEL_CASE_IDENTIFIER_RE.test(trimmed)) return fallback
  if (TECHNICAL_KEYWORD_RE.test(trimmed)) return fallback
  return trimmed
}

/**
 * Agent 运行实时 SSE 进度订阅（SPEC-04 §14.3）。
 *
 * <p>职责边界：只负责实时进度展示与终态快速唤醒，不承载最终结果；
 * 任一传输错误/断线/非 2xx 均静默切换至 {@code fallbackActive = true}，由 1 秒轮询无缝兜底，绝不拖垮任务。</p>
 */
export function useAgentRunEvents(options = {}) {
  const streamFn =
    options.streamFn !== undefined ? options.streamFn : resolveDefaultStreamFn()
  const onTerminal = typeof options.onTerminal === 'function' ? options.onTerminal : null
  const onError = typeof options.onError === 'function' ? options.onError : null

  const connected = ref(false)
  const fallbackActive = ref(false)
  const stage = ref(AGENT_PROGRESS_STAGE.IDLE)
  const progressLabel = ref('')
  const events = ref([])
  const lastSeq = ref(0)
  const dashboardPreview = ref(null)

  let activeController = null
  let connectionToken = 0

  function abortActiveController() {
    if (!activeController) return
    const controller = activeController
    activeController = null
    controller.abort()
  }

  function disconnect() {
    connectionToken += 1
    abortActiveController()
    connected.value = false
  }

  function reset() {
    disconnect()
    fallbackActive.value = false
    stage.value = AGENT_PROGRESS_STAGE.IDLE
    progressLabel.value = ''
    events.value = []
    lastSeq.value = 0
    dashboardPreview.value = null
  }

  function notifyError(err) {
    if (!onError) return
    try {
      onError(err)
    } catch {
      // 错误回调异常不得冒泡破坏调用方轮询状态机。
    }
  }

  function notifyTerminal(payload) {
    if (!onTerminal) return
    try {
      onTerminal(payload)
    } catch {
      // 终态回调异常不得制造未处理拒绝。
    }
  }

  async function connect(runId) {
    disconnect()
    const validRunId = Number(runId)
    if (!Number.isInteger(validRunId) || validRunId <= 0) {
      fallbackActive.value = true
      return
    }
    if (typeof streamFn !== 'function') {
      fallbackActive.value = true
      return
    }

    const token = connectionToken
    fallbackActive.value = false
    stage.value = AGENT_PROGRESS_STAGE.IDLE
    progressLabel.value = ''
    events.value = []
    lastSeq.value = 0
    dashboardPreview.value = null

    const controller = new AbortController()
    activeController = controller
    connected.value = true

    let terminalReached = false

    const handleEvent = (parsed) => {
      if (token !== connectionToken || terminalReached) return
      const eventName = typeof parsed?.event === 'string' ? parsed.event.trim() : ''
      if (!eventName || eventName === 'heartbeat') return
      if (eventName === 'transport_error') return

      const data = parsed?.data && typeof parsed.data === 'object' ? parsed.data : {}
      const isTerminal = eventName === 'run.completed' || eventName === 'run.failed'

      const numericSeq = Number(data.seq)
      const hasValidSeq = Number.isInteger(numericSeq) && numericSeq > 0
      if (hasValidSeq && numericSeq <= lastSeq.value) {
        if (!isTerminal) return
      }

      const seq = hasValidSeq && numericSeq > lastSeq.value ? numericSeq : lastSeq.value + 1
      const nextStage = resolveStage(eventName, data)
      const rawText =
        eventName === 'run.failed'
          ? (data.label || data.message)
          : data.label
      const label = sanitizeProgressLabel(rawText, nextStage)
      const at = typeof data.at === 'string' && data.at.trim() ? data.at : new Date().toISOString()

      lastSeq.value = seq
      stage.value = nextStage
      progressLabel.value = label
      events.value = [...events.value, { seq, stage: nextStage, label, at }]
      if (data.dashboardPreview && typeof data.dashboardPreview === 'object' && !Array.isArray(data.dashboardPreview)) {
        dashboardPreview.value = data.dashboardPreview
      }

      if (isTerminal) {
        terminalReached = true
        connected.value = false
        fallbackActive.value = false
        if (activeController === controller) {
          activeController = null
          controller.abort()
        }
        notifyTerminal({ event: eventName, data, stage: nextStage, label, seq })
      }
    }

    try {
      await streamFn(validRunId, {
        signal: controller.signal,
        onEvent: handleEvent,
      })
      if (token !== connectionToken) return
      if (activeController === controller) activeController = null
      connected.value = false
      if (!terminalReached) {
        fallbackActive.value = true
      }
    } catch (err) {
      if (token !== connectionToken) return
      if (activeController === controller) activeController = null
      connected.value = false
      if (terminalReached || isAbortError(err) || controller.signal.aborted) {
        return
      }
      fallbackActive.value = true
      notifyError(err)
    }
  }

  if (getCurrentScope()) onScopeDispose(disconnect)

  return {
    connected: readonly(connected),
    fallbackActive: readonly(fallbackActive),
    stage: readonly(stage),
    progressLabel: readonly(progressLabel),
    events: readonly(events),
    lastSeq: readonly(lastSeq),
    dashboardPreview: readonly(dashboardPreview),
    connect,
    disconnect,
    reset,
  }
}

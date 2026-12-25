import { computed, effectScope, readonly, ref, watch } from 'vue'

import * as aiApi from '@/api/ai'
import { DETAIL_RUN_KEYS } from '@/features/agent/runDetailKeys'
import { AGENT_PROGRESS_STAGE, useAgentRunEvents } from '@/features/agent/useAgentRunEvents'

const DEFAULT_POLL_MS = 1000
const MAX_NOTIFIED_RUN_IDS = 50
const TERMINAL_STATUSES = Object.freeze(['SUCCEEDED', 'DEGRADED', 'FAILED'])

const ROLE_ROUTE_DEFAULTS = Object.freeze({
  STUDENT: Object.freeze({
    agentType: 'STUDENT_DRIVING',
    originPath: '/app/my-driving',
    title: '驾考练习建议',
  }),
  COACH: Object.freeze({
    agentType: 'COACH_TEACHING',
    originPath: '/app/intelligent-assistant',
    title: '教练智能助手分析',
  }),
  SCHOOL: Object.freeze({
    agentType: 'SCHOOL_OPERATION',
    originPath: '/app/intelligent-assistant',
    title: '驾校智能助手分析',
  }),
  ADMIN: Object.freeze({
    agentType: 'ADMIN_GOVERNANCE',
    originPath: '/app/intelligent-assistant',
    title: '平台治理智能分析',
  }),
})

function normalizeStatus(value) {
  return typeof value === 'string' ? value.trim().toUpperCase() : ''
}

function toRunId(value) {
  const num = Number(value)
  return Number.isInteger(num) && num > 0 ? num : null
}

function boundaryCodeOf(err) {
  return err && typeof err.code === 'number' ? err.code : null
}

function isDeterministicBoundary(code) {
  return code !== null && code >= 400 && code < 500
}

function messageOf(error, fallback) {
  if (!error) return fallback
  if (typeof error.displayMessage === 'string' && error.displayMessage.trim()) {
    return error.displayMessage.trim()
  }
  const raw = typeof error.message === 'string' ? error.message.trim() : ''
  if (error.code === 'ECONNABORTED' || /timeout/i.test(raw)) {
    return '请求超时，请检查网络后重试'
  }
  if (error.code === 'ERR_NETWORK' || /^network error$/i.test(raw)) {
    return '网络连接失败，请检查网络后重试'
  }
  return raw || fallback
}

function unwrapEnvelope(payload, fallbackMessage) {
  if (payload && typeof payload === 'object' && typeof payload.code === 'number' && payload.code !== 0) {
    const error = new Error(payload.message || fallbackMessage)
    error.code = payload.code
    throw error
  }
  return payload
}

export function publishRunDetailPayload(detail) {
  const source = detail?.result && typeof detail.result === 'object' ? detail.result : {}
  const payload = { ...source }
  for (const key of DETAIL_RUN_KEYS) {
    const value = detail?.[key]
    if (value === undefined || value === null) continue
    if (payload[key] !== undefined) continue
    payload[key] = value
  }
  return payload
}

function extractSummary(detail, published) {
  const candidates = [
    detail?.summary,
    published?.dashboard?.statusBadge?.headline,
    published?.summary,
    published?.advice,
  ]
  for (const item of candidates) {
    if (typeof item === 'string' && item.trim()) {
      return item.trim()
    }
  }
  return ''
}

export function resolveRoleTrackerDefaults(roleCode) {
  const key = normalizeStatus(roleCode)
  return ROLE_ROUTE_DEFAULTS[key] || null
}

// ------------------------------------------------------------------
// App-level detached singleton state (survives route & layout unmounts)
// ------------------------------------------------------------------

const activeRun = ref(null)
const latestNotification = ref(null)
const pendingOpenRun = ref(null)
const notifiedRunIds = new Set()

let trackerGeneration = 0
let pollTimer = null
let activePollMs = DEFAULT_POLL_MS
let customStreamFn = undefined

const detachedScope = effectScope(true)
let runEvents = null

detachedScope.run(() => {
  runEvents = useAgentRunEvents({
    streamFn: (runId, opts) => {
      const fn = customStreamFn !== undefined
        ? customStreamFn
        : (typeof aiApi.streamAgentRunEvents === 'function' ? aiApi.streamAgentRunEvents : null)
      if (typeof fn !== 'function') {
        return Promise.resolve()
      }
      return fn(runId, opts)
    },
    onTerminal() {
      if (!activeRun.value || activeRun.value.status !== 'RUNNING') return
      clearPollTimer()
      void pollOnce(trackerGeneration)
    },
  })

  watch(
    [
      () => runEvents.progressLabel.value,
      () => runEvents.stage.value,
      () => runEvents.events.value,
      () => runEvents.dashboardPreview.value,
      () => runEvents.connected.value,
      () => runEvents.fallbackActive.value,
    ],
    ([label, stage, events, preview, connected, fallbackActive]) => {
      const current = activeRun.value
      if (!current || current.status !== 'RUNNING') return
      activeRun.value = {
        ...current,
        progressLabel: label || current.progressLabel,
        progressStage: stage || current.progressStage,
        progressEvents: Array.isArray(events) ? events : current.progressEvents,
        dashboardPreview: preview || current.dashboardPreview,
        sseConnected: Boolean(connected),
        sseFallback: Boolean(fallbackActive),
        updatedAt: Date.now(),
      }
    },
  )
})

function clearPollTimer() {
  if (pollTimer !== null) {
    clearTimeout(pollTimer)
    pollTimer = null
  }
}

function scheduleNextPoll(gen) {
  if (gen !== trackerGeneration) return
  if (!activeRun.value || activeRun.value.status !== 'RUNNING') return
  clearPollTimer()
  pollTimer = setTimeout(() => {
    void pollOnce(gen)
  }, activePollMs)
}

function recordNotified(runId) {
  if (notifiedRunIds.has(runId)) return false
  if (notifiedRunIds.size >= MAX_NOTIFIED_RUN_IDS) {
    const oldest = notifiedRunIds.values().next().value
    if (oldest !== undefined) notifiedRunIds.delete(oldest)
  }
  notifiedRunIds.add(runId)
  return true
}

function finishActiveRun(gen, nextStatus, detail) {
  if (gen !== trackerGeneration) return
  const current = activeRun.value
  if (!current) return

  clearPollTimer()
  runEvents?.disconnect()

  const published = publishRunDetailPayload(detail)
  const isFailed = nextStatus === 'FAILED'
  const finalResult = isFailed
    ? (Object.keys(published).length > 0 ? published : null)
    : published
  const finalError = isFailed ? (detail?.errorMessage || '任务执行失败') : null
  const finalSummary = extractSummary(detail, published)
  const finalTitle = (typeof detail?.title === 'string' && detail.title.trim())
    ? detail.title.trim()
    : current.title

  const finished = {
    ...current,
    title: finalTitle,
    status: nextStatus,
    result: finalResult,
    error: finalError,
    summary: finalSummary,
    completedDetail: detail || null,
    sseConnected: false,
    updatedAt: Date.now(),
  }
  activeRun.value = finished

  if (recordNotified(finished.runId)) {
    latestNotification.value = {
      runId: finished.runId,
      agentType: finished.agentType,
      roleCode: finished.roleCode,
      title: finished.title,
      originPath: finished.originPath,
      identityKey: finished.identityKey,
      status: nextStatus,
      summary: finalSummary,
      error: finalError,
      detail: detail || null,
      emittedAt: Date.now(),
    }
  }
}

async function pollOnce(gen) {
  if (gen !== trackerGeneration) return null
  const current = activeRun.value
  if (!current || current.status !== 'RUNNING') return null
  const runId = current.runId

  let detail
  try {
    detail = unwrapEnvelope(await aiApi.aiAgentRun(runId), '运行详情读取失败')
  } catch (pollError) {
    if (gen !== trackerGeneration || !activeRun.value || activeRun.value.status !== 'RUNNING') {
      return null
    }
    if (isDeterministicBoundary(boundaryCodeOf(pollError))) {
      finishActiveRun(gen, 'FAILED', { errorMessage: messageOf(pollError, '运行详情读取失败') })
      return null
    }
    activeRun.value = {
      ...activeRun.value,
      error: messageOf(pollError, '运行详情读取失败'),
      updatedAt: Date.now(),
    }
    scheduleNextPoll(gen)
    return null
  }

  if (gen !== trackerGeneration || !activeRun.value || activeRun.value.status !== 'RUNNING') {
    return null
  }
  if (!detail || typeof detail !== 'object') {
    scheduleNextPoll(gen)
    return null
  }

  const nextStatus = normalizeStatus(detail.status)
  if (nextStatus === 'RUNNING') {
    const titleFromServer = typeof detail.title === 'string' && detail.title.trim() ? detail.title.trim() : ''
    activeRun.value = {
      ...activeRun.value,
      title: titleFromServer || activeRun.value.title,
      error: null,
      updatedAt: Date.now(),
    }
    scheduleNextPoll(gen)
    return detail
  }
  if (TERMINAL_STATUSES.includes(nextStatus)) {
    finishActiveRun(gen, nextStatus, detail)
    return detail
  }
  scheduleNextPoll(gen)
  return detail
}

async function trackRun(config = {}) {
  const runId = toRunId(config.runId)
  if (runId === null) return null

  const roleCode = normalizeStatus(config.roleCode)
  const defaults = resolveRoleTrackerDefaults(roleCode)
  const agentType = config.agentType || defaults?.agentType || ''
  const originPath = config.originPath || defaults?.originPath || '/app/intelligent-assistant'
  const title = (typeof config.title === 'string' && config.title.trim())
    ? config.title.trim()
    : (defaults?.title || '智能助手分析')
  const identityKey = typeof config.identityKey === 'string' ? config.identityKey : ''

  // Idempotent update if already actively tracking the exact same run for same identity
  if (
    activeRun.value
    && activeRun.value.runId === runId
    && activeRun.value.status === 'RUNNING'
    && (!identityKey || !activeRun.value.identityKey || activeRun.value.identityKey === identityKey)
  ) {
    activeRun.value = {
      ...activeRun.value,
      title: title || activeRun.value.title,
      originPath: originPath || activeRun.value.originPath,
      updatedAt: Date.now(),
    }
    return activeRun.value
  }

  clearPollTimer()
  runEvents?.reset()
  trackerGeneration += 1
  const gen = trackerGeneration
  activePollMs = Number.isFinite(config.pollMs) && config.pollMs > 0 ? config.pollMs : DEFAULT_POLL_MS
  customStreamFn = config.streamEvents

  activeRun.value = {
    runId,
    agentType,
    roleCode,
    title,
    originPath,
    identityKey,
    status: 'RUNNING',
    progressLabel: '',
    progressStage: AGENT_PROGRESS_STAGE.ACCEPTED,
    progressEvents: [],
    dashboardPreview: null,
    sseConnected: false,
    sseFallback: false,
    result: null,
    error: null,
    summary: '',
    completedDetail: null,
    updatedAt: Date.now(),
  }

  await pollOnce(gen)
  if (gen === trackerGeneration && activeRun.value?.status === 'RUNNING') {
    void runEvents?.connect(runId)
  }
  return activeRun.value
}

async function recoverActiveRun(identityKey, roleCode) {
  const defaults = resolveRoleTrackerDefaults(roleCode)
  if (!defaults) return null
  const normalizedIdentity = typeof identityKey === 'string' ? identityKey : ''

  if (
    activeRun.value?.status === 'RUNNING'
    && activeRun.value.agentType === defaults.agentType
    && (!normalizedIdentity || activeRun.value.identityKey === normalizedIdentity)
  ) {
    return activeRun.value
  }

  const genAtStart = trackerGeneration
  let response
  try {
    response = unwrapEnvelope(
      await aiApi.aiRecentAgentRun({
        agentType: defaults.agentType,
        status: 'RUNNING',
        pageSize: 1,
      }),
      '恢复最近任务失败',
    )
  } catch {
    return null
  }
  if (genAtStart !== trackerGeneration) return null

  const items = Array.isArray(response?.items) ? response.items : []
  const latest = items[0]
  const runId = toRunId(latest?.id ?? latest?.runId)
  if (runId === null || normalizeStatus(latest?.status) !== 'RUNNING') {
    return null
  }

  return trackRun({
    runId,
    agentType: defaults.agentType,
    roleCode,
    title: latest?.title || defaults.title,
    originPath: defaults.originPath,
    identityKey: normalizedIdentity,
  })
}

function matchesScope(run, agentType, identityKey) {
  if (!run) return false
  if (agentType && run.agentType && run.agentType !== agentType) return false
  if (identityKey && run.identityKey && run.identityKey !== identityKey) return false
  return true
}

function syncSessionState(agentType, identityKey) {
  const current = activeRun.value
  return matchesScope(current, agentType, identityKey) ? current : null
}

function requestOpenRun(runId, detail = null, agentType = '', identityKey = '') {
  const validId = toRunId(runId)
  if (validId === null) return
  pendingOpenRun.value = {
    runId: validId,
    detail: detail || null,
    agentType: agentType || activeRun.value?.agentType || '',
    identityKey: identityKey || activeRun.value?.identityKey || '',
  }
}

function consumePendingOpenRun(agentType = '', identityKey = '') {
  const pending = pendingOpenRun.value
  if (!pending) return null
  if (agentType && pending.agentType && pending.agentType !== agentType) return null
  if (identityKey && pending.identityKey && pending.identityKey !== identityKey) return null
  pendingOpenRun.value = null
  return pending
}

function acknowledgeNotification(runId) {
  if (!latestNotification.value) return
  if (runId === undefined || Number(latestNotification.value.runId) === Number(runId)) {
    latestNotification.value = null
  }
}

export function resetGlobalAgentRunTracker() {
  trackerGeneration += 1
  clearPollTimer()
  runEvents?.reset()
  activeRun.value = null
  latestNotification.value = null
  pendingOpenRun.value = null
  notifiedRunIds.clear()
  customStreamFn = undefined
  activePollMs = DEFAULT_POLL_MS
}

const hasRunningTask = computed(() => activeRun.value?.status === 'RUNNING')
const runningAgentType = computed(() => (hasRunningTask.value ? (activeRun.value?.agentType || '') : ''))
const runningOriginPath = computed(() => (hasRunningTask.value ? (activeRun.value?.originPath || '') : ''))

export function useGlobalAgentRunTracker() {
  return {
    activeRun: readonly(activeRun),
    latestNotification: readonly(latestNotification),
    pendingOpenRun: readonly(pendingOpenRun),
    hasRunningTask,
    runningAgentType,
    runningOriginPath,
    trackRun,
    recoverActiveRun,
    syncSessionState,
    requestOpenRun,
    consumePendingOpenRun,
    acknowledgeNotification,
    resetGlobalAgentRunTracker,
  }
}

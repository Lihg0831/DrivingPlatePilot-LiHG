import { computed, getCurrentScope, onScopeDispose, readonly, ref, watch } from 'vue'

import {
  aiAgentRun,
  aiRecentAgentRun,
  drivingAgentAdvice,
  drivingAgentAdviceAsync,
  roleAgentAnalysisAsync,
  runRoleAgentAnalysis,
} from '@/api/ai'
import { DETAIL_RUN_KEYS } from '@/features/agent/runDetailKeys'
import { AGENT_PROGRESS_STAGE, useAgentRunEvents } from '@/features/agent/useAgentRunEvents'
import { useGlobalAgentRunTracker } from '@/features/agent/useGlobalAgentRunTracker'

/**
 * 页面单活动任务、1 秒轮询与刷新恢复（设计 §9.3）。
 *
 * <p>状态机只有六个字段：{@code activeRunId/mode/status/pollingTimer/result/error}
 * （外加派生的 {@code isActive} 与恢复中的 {@code recovering}）。同步与异步入口共用同一个活动
 * 状态：只要 {@code status === 'RUNNING'}（已入队、正在跑、正在轮询都落在这一档），本页面的两个
 * 入口都被锁住；只有进入 {@code SUCCEEDED/DEGRADED/FAILED} 才解锁。</p>
 *
 * <p><b>边界错误不是运行结果</b>：队列满、参数校验、未装配入口、运行不存在在服务端都是
 * {@code R.fail(code, ...)}（HTTP 200 + 非零 {@code code}）。{@code api/request.js} 的拦截器
 * 把它拒绝成一个带数字 {@code code}（以及 {@code httpStatus}）的 Error，本模块
 * {@link unwrapEnvelope} 是同一形状的纵深防御；两者都不会被当成一次运行。</p>
 *
 * <p><b>失败分类</b>：带 4xx 数字 {@code code} 的拒绝是服务端的确定性回答（运行不存在/无权访问），
 * 轮询时直接终态失败并解锁；没有数字 code 的传输层失败、以及 5xx 信封（服务端暂不可用）才是
 * "瞬时错误"，保留活动状态并安排下一次轮询，绝不重复提交。</p>
 */

/** 固定的状态取值：IDLE 只属于"本次页面会话还没有活动任务"。 */
export const RUN_STATUS = Object.freeze({
  IDLE: 'IDLE',
  RUNNING: 'RUNNING',
  SUCCEEDED: 'SUCCEEDED',
  DEGRADED: 'DEGRADED',
  FAILED: 'FAILED',
})

/** 入口模式：决定本次运行由同步入口还是异步入口发起。 */
export const RUN_MODE = Object.freeze({ SYNC: 'SYNC', ASYNC: 'ASYNC' })

/** 终态只有三个；进入终态才解锁并停止轮询。 */
export const TERMINAL_RUN_STATUSES = Object.freeze([
  RUN_STATUS.SUCCEEDED,
  RUN_STATUS.DEGRADED,
  RUN_STATUS.FAILED,
])

/** 异步提交后的轮询间隔（设计 §9.3：每 1 秒查询运行详情）。 */
export const DEFAULT_POLL_MS = 1000

/** 活动任务存在时两个入口共用的拒绝文案。 */
export const RUN_ACTIVE_MESSAGE = '已有任务执行中，请等待当前任务完成'

/** 学生页的 agentType；其余角色 Agent 类型走角色入口。 */
export const STUDENT_DRIVING_AGENT_TYPE = 'STUDENT_DRIVING'

/** 恢复查询只要最近一条，因此固定 pageSize=1。 */
export const RECOVERY_PAGE_SIZE = 1

/** 从未提交过任何入口时，手动重试使用的显式默认入口。 */
export const DEFAULT_RETRY_MODE = RUN_MODE.ASYNC

export function isTerminalRunStatus(value) {
  return TERMINAL_RUN_STATUSES.includes(normalizeRunStatus(value))
}

function normalizeRunStatus(value) {
  return typeof value === 'string' ? value.trim().toUpperCase() : ''
}

function toRunId(value) {
  const runId = Number(value)
  return Number.isInteger(runId) && runId > 0 ? runId : null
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
  if (/^request failed with status code 5\d\d$/i.test(raw)) {
    return '服务暂时不可用，请稍后重试'
  }
  return raw || fallback
}

/** 诊断用：把非法 id 原样描述出来，避免把契约偏差误报成"字段缺失"。 */
function describeValue(value) {
  return typeof value === 'string' ? `"${value}"` : String(value)
}

/** 服务端确定性回答的标记：数字信封 code。传输层失败（axios 的字符串 code）不带它。 */
function boundaryCodeOf(value) {
  return value && typeof value.code === 'number' ? value.code : null
}

function isDeterministicBoundary(code) {
  return code !== null && code >= 400 && code < 500
}

/**
 * 纵深防御：即使某个调用点拿到了未解包的 {code, message, data}（正常路径不会，拦截器已经
 * reject），也不会被当成一次运行。抛出的形状与 {@code api/request.js} 的拦截器完全一致。
 */
function unwrapEnvelope(payload, fallbackMessage) {
  if (payload && typeof payload === 'object' && typeof payload.code === 'number' && payload.code !== 0) {
    const error = new Error(payload.message || fallbackMessage)
    error.code = payload.code
    throw error
  }
  return payload
}

function entrancesFor(agentType) {
  if (agentType === STUDENT_DRIVING_AGENT_TYPE) {
    return { sync: drivingAgentAdvice, async: drivingAgentAdviceAsync }
  }
  return { sync: runRoleAgentAnalysis, async: roleAgentAnalysisAsync }
}

/** 同步入口没有 status 字段：显式状态优先，其次 degraded 标记，再次旧 resultState。 */
function syncTerminalStatus(payload) {
  const declared = normalizeRunStatus(payload?.status)
  if (TERMINAL_RUN_STATUSES.includes(declared)) return declared
  if (payload?.degraded === true) return RUN_STATUS.DEGRADED
  const resultState = normalizeRunStatus(payload?.resultState)
  if (resultState === RUN_STATUS.DEGRADED || resultState === 'PARTIAL') return RUN_STATUS.DEGRADED
  return RUN_STATUS.SUCCEEDED
}

/**
 * 终态结果对象 = 运行记录里的 result 载荷，再补上只存在于运行详情顶层的图字段
 * （delivery/orchestration 是同一份真值的投影，trajectory 只落在详情里）。
 * 只有详情真的带值时才补，避免给旧历史行凭空造出字段。
 */
function publishDetailPayload(detail) {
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

/**
 * 选项取值：既接受普通值，也接受 getter / ref（`() => x.value`）。
 *
 * <p>角色页是**就地换角色**的（不重新挂载组件），而 `agentType` 与 `pageKey` 都随登录身份变化。
 * 如果在构造期把它们取成快照，换角色后的恢复查询仍会按上一个角色的 `agentType` 过滤——
 * 新角色最近一条 RUNNING 永远接管不到，旧角色的行反而可能被接管（§15.2 的自动恢复就不成立）。
 * 因此这两个身份字段一律"用到时再取"，构造期的快照只作为不支持 getter 时的兼容回退。</p>
 */
function readOption(value, fallback) {
  const resolved = typeof value === 'function' ? value() : value
  return resolved ?? fallback
}

export function useAgentRunSession(options = {}) {
  const agentTypeOption = options.agentType
  const agentType = readOption(agentTypeOption, undefined)
  const pageKeyOption = options.pageKey ?? agentTypeOption
  const trackGlobal = Boolean(options.trackGlobal)
  const titleOption = options.title
  const originPathOption = options.originPath
  const roleCodeOption = options.roleCode
  const identityKeyOption = options.identityKey
  const pollMs =
    Number.isFinite(options.pollMs) && options.pollMs > 0 ? options.pollMs : DEFAULT_POLL_MS
  const onHistoryRefresh =
    typeof options.onHistoryRefresh === 'function' ? options.onHistoryRefresh : null
  const entrances = entrancesFor(agentType)
  const globalTracker = trackGlobal ? useGlobalAgentRunTracker() : null

  /** 恢复查询要用的**当前** agentType（页面就地换角色时会变）。 */
  function resolvedAgentType() {
    return readOption(agentTypeOption, agentType)
  }

  /** 会话身份：只用于前端分桶与 onHistoryRefresh 回声，绝不发给服务端。 */
  function resolvedPageKey() {
    return readOption(pageKeyOption, resolvedAgentType() ?? 'agent-run')
  }

  function resolvedTitle() {
    return readOption(titleOption, '')
  }

  function resolvedOriginPath() {
    return readOption(originPathOption, '')
  }

  function resolvedRoleCode() {
    return readOption(roleCodeOption, '')
  }

  function resolvedIdentityKey() {
    return readOption(identityKeyOption, '')
  }

  const activeRunId = ref(null)
  const mode = ref(null)
  const status = ref(RUN_STATUS.IDLE)
  const pollingTimer = ref(null)
  const result = ref(null)
  const error = ref(null)
  const recoveryCount = ref(0)
  const globalProgressLabel = ref('')
  const globalProgressStage = ref(AGENT_PROGRESS_STAGE.IDLE)
  const globalProgressEvents = ref([])
  const globalDashboardPreview = ref(null)
  const globalSseConnected = ref(false)
  const globalSseFallback = ref(false)
  let lastRefreshedGlobalRunId = null

  /** 同步与异步共享的活动判定：只有 RUNNING 期间两个入口都被锁住。 */
  const isActive = computed(() => status.value === RUN_STATUS.RUNNING)

  /** 恢复查询进行中：页面应把 isActive || recovering 作为两个入口的禁用条件。 */
  const recovering = computed(() => recoveryCount.value > 0)

  // SSE 实时进度与终态唤醒：失败/断线时自动保持 1 秒轮询兜底，绝不拖垮任务。
  const runEventsOptions = {
    onTerminal() {
      if (stopped || !isActive.value || activeRunId.value === null) return
      clearTimer()
      void pollOnce()
    },
  }
  if (options.streamEvents !== undefined) {
    runEventsOptions.streamFn =
      typeof options.streamEvents === 'function' ? options.streamEvents : null
  }
  const runEvents = useAgentRunEvents(runEventsOptions)

  // 每次提交/恢复尝试都会推进的世代号：在途的旧尝试回来后据此放弃写入，
  // 避免恢复查询覆盖用户刚刚发起的提交（或刚完成的同步结果）。
  let sessionToken = 0
  // 页面卸载标记：置位后不再武装定时器，也不接受任何在途响应改写状态。
  let stopped = false

  function mirrorGlobalRun(gRun, emitRefreshOnTerminal = false) {
    if (!gRun) return false
    activeRunId.value = gRun.runId
    mode.value = RUN_MODE.ASYNC
    status.value = gRun.status
    result.value = gRun.result ?? null
    error.value = gRun.error ?? null
    globalProgressLabel.value = gRun.progressLabel || ''
    globalProgressStage.value = gRun.progressStage || AGENT_PROGRESS_STAGE.IDLE
    globalProgressEvents.value = Array.isArray(gRun.progressEvents) ? gRun.progressEvents : []
    globalDashboardPreview.value = gRun.dashboardPreview || null
    globalSseConnected.value = Boolean(gRun.sseConnected)
    globalSseFallback.value = Boolean(gRun.sseFallback)

    if (
      emitRefreshOnTerminal
      && isTerminalRunStatus(gRun.status)
      && lastRefreshedGlobalRunId !== gRun.runId
      && onHistoryRefresh
      && !stopped
    ) {
      lastRefreshedGlobalRunId = gRun.runId
      try {
        onHistoryRefresh({
          pageKey: resolvedPageKey(),
          agentType: resolvedAgentType(),
          runId: gRun.runId,
          status: gRun.status,
        })
      } catch {
        // 页面回调失败不能改变运行状态机的结果。
      }
    }
    return true
  }

  let stopGlobalWatch = null
  if (trackGlobal && globalTracker) {
    stopGlobalWatch = watch(
      () => globalTracker.activeRun.value,
      (gRun) => {
        if (stopped || !gRun) return
        const currentAgent = resolvedAgentType()
        const currentId = resolvedIdentityKey()
        if (currentAgent && gRun.agentType && gRun.agentType !== currentAgent) return
        if (currentId && gRun.identityKey && gRun.identityKey !== currentId) return
        mirrorGlobalRun(gRun, true)
      },
    )
  }

  function beginAttempt() {
    stopped = false
    sessionToken += 1
    return sessionToken
  }

  function clearTimer() {
    if (pollingTimer.value !== null) {
      clearTimeout(pollingTimer.value)
      pollingTimer.value = null
    }
  }

  function schedulePoll() {
    if (stopped) return
    clearTimer()
    pollingTimer.value = setTimeout(() => {
      void pollOnce()
    }, pollMs)
  }

  /** 解锁并清掉本次运行的痕迹；mode 保留为"最后一次提交走的入口"，供手动重试复用。 */
  function release() {
    clearTimer()
    runEvents.disconnect()
    activeRunId.value = null
    status.value = RUN_STATUS.IDLE
    result.value = null
  }

  function assertIdle() {
    if (isActive.value) throw new Error(RUN_ACTIVE_MESSAGE)
  }

  /** 终态：停表、断开 SSE、暴露结果、触发历史刷新，并且永不自动重新提交。 */
  function finish(nextStatus, detail) {
    clearTimer()
    runEvents.disconnect()
    status.value = nextStatus
    if (nextStatus === RUN_STATUS.FAILED) {
      // 失败也可能已经产出部分 delivery/trajectory/orchestration：保留它们，同时给出失败文案。
      const partial = publishDetailPayload(detail)
      result.value = Object.keys(partial).length > 0 ? partial : null
      error.value = detail?.errorMessage || '任务执行失败'
    } else {
      result.value = publishDetailPayload(detail)
      error.value = null
    }
    if (onHistoryRefresh && !stopped) {
      try {
        onHistoryRefresh({
          pageKey: resolvedPageKey(),
          agentType: resolvedAgentType(),
          runId: activeRunId.value,
          status: nextStatus,
        })
      } catch {
        // 页面回调失败不能改变运行状态机的结果。
      }
    }
  }

  /**
   * 读一次运行详情。没有数字信封 code 的传输层失败（以及 5xx 信封）是"瞬时错误"：
   * 保留活动状态并安排下一次轮询，既不重复 submit，也不释放锁。
   * 4xx 信封是确定性回答：终态失败并解锁，不会每秒重试到永远。
   */
  async function pollOnce() {
    const runId = activeRunId.value
    if (stopped || runId === null || !isActive.value) return null
    const token = sessionToken
    let detail
    try {
      detail = unwrapEnvelope(await aiAgentRun(runId), '运行详情读取失败')
    } catch (pollError) {
      if (stopped || token !== sessionToken || !isActive.value) return null
      if (isDeterministicBoundary(boundaryCodeOf(pollError))) {
        finish(RUN_STATUS.FAILED, { errorMessage: messageOf(pollError, '运行详情读取失败') })
        return null
      }
      error.value = messageOf(pollError, '运行详情读取失败')
      schedulePoll()
      return null
    }
    if (stopped || token !== sessionToken || !isActive.value) return null
    if (!detail || typeof detail !== 'object') {
      error.value = '运行详情响应为空'
      schedulePoll()
      return null
    }
    const nextStatus = normalizeRunStatus(detail.status)
    if (nextStatus === RUN_STATUS.RUNNING) {
      error.value = null
      status.value = RUN_STATUS.RUNNING
      schedulePoll()
      return detail
    }
    if (TERMINAL_RUN_STATUSES.includes(nextStatus)) {
      finish(nextStatus, detail)
      return detail
    }
    // 未知状态不是终态：继续轮询，避免页面被一个读不懂的状态永久锁住。
    status.value = RUN_STATUS.RUNNING
    error.value = `未知的运行状态：${detail.status ?? ''}`
    schedulePoll()
    return detail
  }

  /**
   * 提交的**写入纪律**（与 {@link pollOnce} 同一套守卫）：`await` 之后必须先校验这次尝试还是
   * "当前这次"（世代号）且本会话没有被 `stop()`，才允许写任何共享状态。
   *
   * <p>这不是理论问题：页面在换登录身份时会 `stop()` 旧会话并立刻用新身份提交，旧身份的请求随后
   * 才落地。若它照样调用 {@link finish}/{@code release()}，成功就会把旧结果渲染到新身份的页面上，
   * 失败则会 {@code release()} 掉**新运行**的锁——同一页面出现两个在途任务（单活动任务被破坏）。
   * 被顶替的一次只丢弃自己的写入，仍然按原样 resolve/reject 给调用方，让页面自己决定文案。</p>
   */
  function isCurrentAttempt(token) {
    return !stopped && token === sessionToken
  }

  async function submitWith(runMode, call) {
    assertIdle()
    // 让任何在途的恢复查询作废：用户显式提交的运行优先，恢复结果不得覆盖它。
    const token = beginAttempt()
    mode.value = runMode
    status.value = RUN_STATUS.RUNNING
    activeRunId.value = null
    result.value = null
    error.value = null
    clearTimer()
    runEvents.reset()
    try {
      const response = unwrapEnvelope(await call(), '任务提交失败')
      if (runMode === RUN_MODE.ASYNC) {
        const runId = toRunId(response?.runId)
        // 少了可用 runId 就是响应形状不对：明确失败并描述实际收到的值，绝不伪造一个运行继续轮询。
        if (runId === null) {
          throw new Error(`异步提交响应缺少可用的 runId：${describeValue(response?.runId)}`)
        }
        if (!isCurrentAttempt(token)) return response
        activeRunId.value = runId
        if (trackGlobal && globalTracker) {
          lastRefreshedGlobalRunId = null
          await globalTracker.trackRun({
            runId,
            agentType: resolvedAgentType(),
            roleCode: resolvedRoleCode(),
            title: resolvedTitle(),
            originPath: resolvedOriginPath(),
            identityKey: resolvedIdentityKey(),
            pollMs,
            streamEvents: options.streamEvents,
          })
          if (isCurrentAttempt(token)) {
            const synced = globalTracker.syncSessionState(resolvedAgentType(), resolvedIdentityKey())
            if (synced) mirrorGlobalRun(synced, true)
          }
        } else {
          await pollOnce()
          if (isCurrentAttempt(token) && isActive.value) {
            void runEvents.connect(runId)
          }
        }
      } else {
        // 同步响应的 data 一定是结果对象：空响应是契约偏差，不能伪装成一次成功。
        if (!response || typeof response !== 'object') throw new Error('同步提交未返回结果')
        if (!isCurrentAttempt(token)) return response
        const runId = toRunId(response?.runId)
        if (runId !== null) activeRunId.value = runId
        finish(syncTerminalStatus(response), { result: response })
      }
      return response
    } catch (submitError) {
      if (!isCurrentAttempt(token)) throw submitError
      release()
      error.value = messageOf(submitError, '任务提交失败')
      throw submitError
    }
  }

  /** 页面主按钮：同步入口；占用的活动状态与异步完全一致。 */
  function submitSync(payload) {
    return submitWith(RUN_MODE.SYNC, () => entrances.sync(payload))
  }

  /** 页面额外入口：异步提交成功后立即轮询，之后每 pollMs 一次。 */
  function submitAsync(payload) {
    return submitWith(RUN_MODE.ASYNC, () => entrances.async(payload))
  }

  /**
   * 进入页面时恢复：查**当前**身份 + **当前** agentType 的最近一条 RUNNING 并接管。
   * 终态（SUCCEEDED/DEGRADED/FAILED）不接管、也绝不重新提交。
   * 查询返回后会重新校验世代号：查询期间用户发起的提交（或已完成的同步结果）优先，恢复放弃接管。
   *
   * <p>agentType 在**查询那一刻**读取（`resolvedAgentType()`），不是构造期的快照：页面就地换角色后
   * 必须按新角色的 agentType 恢复，否则接管到的是上一个角色的运行。</p>
   */
  async function restore() {
    if (isActive.value) return null
    const token = beginAttempt()
    if (trackGlobal && globalTracker) {
      const existing = globalTracker.syncSessionState(resolvedAgentType(), resolvedIdentityKey())
      if (existing) {
        mirrorGlobalRun(existing, false)
        return existing
      }
    }
    recoveryCount.value += 1
    try {
      error.value = null
      let response
      try {
        response = unwrapEnvelope(
          await aiRecentAgentRun({
            agentType: resolvedAgentType(),
            status: RUN_STATUS.RUNNING,
            pageSize: RECOVERY_PAGE_SIZE,
          }),
          '恢复最近任务失败',
        )
      } catch (recoveryError) {
        if (stopped || token !== sessionToken) return null
        error.value = messageOf(recoveryError, '恢复最近任务失败')
        return null
      }
      if (stopped || token !== sessionToken || isActive.value) return null
      const items = Array.isArray(response?.items) ? response.items : []
      const latest = items[0]
      if (!latest) return null
      const runId = toRunId(latest.id ?? latest.runId)
      if (runId === null) {
        error.value = `最近运行缺少可用的 id：${describeValue(latest.id ?? latest.runId)}`
        return null
      }
      if (normalizeRunStatus(latest.status) !== RUN_STATUS.RUNNING) return null
      // 恢复出来的任务只能轮询：它是已经受理的后端运行（mode 记录为 ASYNC 的接管语义）。
      activeRunId.value = runId
      mode.value = RUN_MODE.ASYNC
      status.value = RUN_STATUS.RUNNING
      result.value = null
      error.value = null
      runEvents.reset()
      if (trackGlobal && globalTracker) {
        await globalTracker.trackRun({
          runId,
          agentType: resolvedAgentType(),
          roleCode: resolvedRoleCode(),
          title: latest.title || resolvedTitle(),
          originPath: resolvedOriginPath(),
          identityKey: resolvedIdentityKey(),
          pollMs,
          streamEvents: options.streamEvents,
        })
        if (isCurrentAttempt(token)) {
          const synced = globalTracker.syncSessionState(resolvedAgentType(), resolvedIdentityKey())
          if (synced) mirrorGlobalRun(synced, true)
        }
      } else {
        await pollOnce()
        if (isCurrentAttempt(token) && isActive.value) {
          void runEvents.connect(runId)
        }
      }
      return latest
    } finally {
      recoveryCount.value = Math.max(0, recoveryCount.value - 1)
    }
  }

  /**
   * 手动重试：始终是一次新的 submit（新 runId）。入口的选择是显式的：上次入口是 SYNC 就走同步，
   * 否则（ASYNC，或从未提交过）走 {@link DEFAULT_RETRY_MODE}。
   */
  function retry(payload) {
    const entrance = mode.value === RUN_MODE.SYNC ? RUN_MODE.SYNC : DEFAULT_RETRY_MODE
    return entrance === RUN_MODE.SYNC ? submitSync(payload) : submitAsync(payload)
  }

  /**
   * 卸载/离开页面：停止前端轮询并解除本页面会话的锁定，**只清理前端定时器**，
   * 后端任务继续运行（本模块不调用任何取消接口）。调用后再次 submit/restore 会重新启用本会话。
   */
  function stop() {
    stopped = true
    release()
  }

  function reset() {
    beginAttempt()
    release()
    mode.value = null
    error.value = null
    runEvents.reset()
    globalProgressLabel.value = ''
    globalProgressStage.value = AGENT_PROGRESS_STAGE.IDLE
    globalProgressEvents.value = []
    globalDashboardPreview.value = null
    globalSseConnected.value = false
    globalSseFallback.value = false
    lastRefreshedGlobalRunId = null
  }

  if (getCurrentScope()) {
    onScopeDispose(() => {
      stop()
      if (stopGlobalWatch) {
        stopGlobalWatch()
        stopGlobalWatch = null
      }
    })
  }

  const exposedProgressLabel = computed(() => (
    trackGlobal ? globalProgressLabel.value : runEvents.progressLabel.value
  ))
  const exposedProgressStage = computed(() => (
    trackGlobal ? globalProgressStage.value : runEvents.stage.value
  ))
  const exposedProgressEvents = computed(() => (
    trackGlobal ? globalProgressEvents.value : runEvents.events.value
  ))
  const exposedDashboardPreview = computed(() => (
    trackGlobal ? globalDashboardPreview.value : runEvents.dashboardPreview.value
  ))
  const exposedSseConnected = computed(() => (
    trackGlobal ? globalSseConnected.value : runEvents.connected.value
  ))
  const exposedSseFallback = computed(() => (
    trackGlobal ? globalSseFallback.value : runEvents.fallbackActive.value
  ))

  return {
    pageKey: resolvedPageKey(),
    agentType: resolvedAgentType(),
    pollMs,
    activeRunId: readonly(activeRunId),
    mode: readonly(mode),
    status: readonly(status),
    pollingTimer: readonly(pollingTimer),
    result: readonly(result),
    error: readonly(error),
    isActive,
    recovering,
    progressLabel: exposedProgressLabel,
    progressStage: exposedProgressStage,
    progressEvents: exposedProgressEvents,
    dashboardPreview: exposedDashboardPreview,
    sseConnected: exposedSseConnected,
    sseFallback: exposedSseFallback,
    submitSync,
    submitAsync,
    restore,
    retry,
    stop,
    reset,
  }
}

import { effectScope } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import * as api from '@/api/ai'
import request, { envelopeError } from '@/api/request'
import { DEFAULT_POLL_MS, RUN_ACTIVE_MESSAGE, useAgentRunSession } from './useAgentRunSession'

// 真实的 api/request.js 通过假的 axios 实例加载：既能断言包装发起的请求，又能在测试里直接调用
// 它注册的响应拦截器，用生产真实的拒绝形状驱动 composable。
const axiosBridge = vi.hoisted(() => {
  const responseHandlers = []
  const requestHandlers = []
  const instance = {
    interceptors: {
      request: { use: (fn) => requestHandlers.push(fn) },
      response: { use: (fulfilled, rejected) => responseHandlers.push({ fulfilled, rejected }) },
    },
    get: vi.fn(),
    post: vi.fn(),
    delete: vi.fn(),
    defaults: { headers: {} },
  }
  return { instance, responseHandlers, requestHandlers }
})

vi.mock('axios', () => ({ default: { create: () => axiosBridge.instance } }))
vi.mock('element-plus', () => ({ ElMessage: { error: vi.fn() } }))
vi.mock('@/stores/user', () => ({ useUserStore: () => ({ token: '', clearAuth: vi.fn() }) }))
vi.mock('@/router', () => ({ default: { push: vi.fn() } }))

vi.mock('@/api/ai', () => ({
  drivingAgentAdviceAsync: vi.fn(),
  roleAgentAnalysisAsync: vi.fn(),
  aiAgentRuns: vi.fn(),
  aiAgentRun: vi.fn(),
  aiRecentAgentRun: vi.fn(),
}))

const payload = { analysisType: 'STUDENT_RISK_REVIEW', periodDays: 30 }

function deferred() {
  let resolve
  let reject
  const promise = new Promise((onResolve, onReject) => {
    resolve = onResolve
    reject = onReject
  })
  return { promise, resolve, reject }
}

/** fake timers 下的微任务冲洗：让在途的 await 链推进到下一个可断言的阶段。 */
async function flushMicrotasks() {
  for (let i = 0; i < 8; i += 1) {
    await Promise.resolve()
  }
}

describe('useAgentRunSession', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    vi.resetAllMocks()
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('locks duplicate async submissions while one page run is active', async () => {
    api.roleAgentAnalysisAsync.mockResolvedValue({
      runId: 7,
      status: 'RUNNING',
      graphId: 'coach_teaching_graph',
    })
    api.aiAgentRun.mockResolvedValue({ id: 7, status: 'RUNNING' })

    const session = useAgentRunSession({ agentType: 'COACH_TEACHING', pollMs: 1000 })
    await session.submitAsync(payload)

    expect(session.isActive.value).toBe(true)
    await expect(session.submitAsync(payload)).rejects.toThrow('已有任务执行中')
    expect(api.roleAgentAnalysisAsync).toHaveBeenCalledTimes(1)
    expect(RUN_ACTIVE_MESSAGE).toContain('已有任务执行中')
  })

  it('rejects a second async submission while an earlier async submit is still awaiting runId', async () => {
    const pendingSubmit = deferred()
    api.roleAgentAnalysisAsync.mockReturnValueOnce(pendingSubmit.promise)
    api.aiAgentRun.mockResolvedValue({ id: 21, status: 'SUCCEEDED', result: { summary: '异步结果' } })

    const session = useAgentRunSession({ agentType: 'COACH_TEACHING' })
    const pending = session.submitAsync(payload)

    expect(session.mode.value).toBe('ASYNC')
    expect(session.isActive.value).toBe(true)
    await expect(session.submitAsync(payload)).rejects.toThrow(RUN_ACTIVE_MESSAGE)
    expect(api.roleAgentAnalysisAsync).toHaveBeenCalledTimes(1)

    pendingSubmit.resolve({ runId: 21, status: 'RUNNING' })
    await expect(pending).resolves.toMatchObject({ runId: 21 })
    expect(session.status.value).toBe('SUCCEEDED')
    expect(session.activeRunId.value).toBe(21)
    expect(session.isActive.value).toBe(false)
  })

  it('keeps the run state read-only so a page cannot write the lock away', async () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    api.roleAgentAnalysisAsync.mockResolvedValue({
      runId: 8,
      status: 'RUNNING',
      graphId: 'coach_teaching_graph',
    })
    api.aiAgentRun.mockResolvedValue({ id: 8, status: 'RUNNING' })

    const session = useAgentRunSession({ agentType: 'COACH_TEACHING' })
    await session.submitAsync(payload)

    session.status.value = 'IDLE'
    session.activeRunId.value = 999

    expect(session.status.value).toBe('RUNNING')
    expect(session.activeRunId.value).toBe(8)
    expect(session.isActive.value).toBe(true)
    warn.mockRestore()
  })

  it('polls the run detail immediately after the async submission and then every 1000 ms', async () => {
    api.roleAgentAnalysisAsync.mockResolvedValue({
      runId: 11,
      status: 'RUNNING',
      graphId: 'coach_teaching_graph',
    })
    api.aiAgentRun.mockResolvedValue({ id: 11, status: 'RUNNING' })

    const session = useAgentRunSession({ agentType: 'COACH_TEACHING' })
    await session.submitAsync(payload)

    expect(DEFAULT_POLL_MS).toBe(1000)
    expect(api.aiAgentRun).toHaveBeenCalledTimes(1)
    expect(api.aiAgentRun).toHaveBeenLastCalledWith(11)
    expect(session.status.value).toBe('RUNNING')
    expect(session.pollingTimer.value).not.toBeNull()

    await vi.advanceTimersByTimeAsync(999)
    expect(api.aiAgentRun).toHaveBeenCalledTimes(1)

    await vi.advanceTimersByTimeAsync(1)
    expect(api.aiAgentRun).toHaveBeenCalledTimes(2)

    await vi.advanceTimersByTimeAsync(1000)
    expect(api.aiAgentRun).toHaveBeenCalledTimes(3)
    expect(session.isActive.value).toBe(true)
  })

  it('stops the timer, exposes the result and refreshes history on a terminal status', async () => {
    const onHistoryRefresh = vi.fn()
    api.roleAgentAnalysisAsync.mockResolvedValue({
      runId: 12,
      status: 'RUNNING',
      graphId: 'coach_teaching_graph',
    })
    api.aiAgentRun
      .mockResolvedValueOnce({ id: 12, status: 'RUNNING' })
      .mockResolvedValueOnce({ id: 12, status: 'SUCCEEDED', result: { advice: '完成' } })

    const session = useAgentRunSession({
      agentType: 'COACH_TEACHING',
      pageKey: 'role-agent-coach',
      onHistoryRefresh,
    })
    await session.submitAsync(payload)
    expect(session.pollingTimer.value).not.toBeNull()

    await vi.advanceTimersByTimeAsync(1000)

    expect(session.status.value).toBe('SUCCEEDED')
    expect(session.result.value).toEqual({ advice: '完成' })
    expect(session.isActive.value).toBe(false)
    expect(session.pollingTimer.value).toBeNull()
    expect(onHistoryRefresh).toHaveBeenCalledTimes(1)
    expect(onHistoryRefresh).toHaveBeenCalledWith({
      pageKey: 'role-agent-coach',
      agentType: 'COACH_TEACHING',
      runId: 12,
      status: 'SUCCEEDED',
    })

    await vi.advanceTimersByTimeAsync(5000)
    expect(api.aiAgentRun).toHaveBeenCalledTimes(2)
  })

  it('unlocks on a DEGRADED terminal status and publishes delivery, orchestration and trajectory', async () => {
    const orchestration = { turns: 3, finalAuthor: 'COACH_EXPERT' }
    api.roleAgentAnalysisAsync.mockResolvedValue({
      runId: 51,
      status: 'RUNNING',
      graphId: 'coach_teaching_graph',
    })
    api.aiAgentRun
      .mockResolvedValueOnce({ id: 51, status: 'RUNNING' })
      .mockResolvedValueOnce({
        id: 51,
        status: 'DEGRADED',
        result: { advice: '降级建议' },
        graphId: 'coach_teaching_graph',
        delivery: '# 完整交付物',
        orchestration,
        trajectory: [{ seq: 1, type: 'route' }],
      })

    const session = useAgentRunSession({ agentType: 'COACH_TEACHING' })
    await session.submitAsync(payload)
    await vi.advanceTimersByTimeAsync(1000)

    expect(session.status.value).toBe('DEGRADED')
    expect(session.isActive.value).toBe(false)
    expect(session.result.value).toEqual({
      advice: '降级建议',
      graphId: 'coach_teaching_graph',
      delivery: '# 完整交付物',
      orchestration,
      trajectory: [{ seq: 1, type: 'route' }],
    })
  })

  it('keeps a partial delivery and trajectory when the run fails with a payload', async () => {
    api.roleAgentAnalysisAsync.mockResolvedValue({
      runId: 111,
      status: 'RUNNING',
      graphId: 'coach_teaching_graph',
    })
    api.aiAgentRun
      .mockResolvedValueOnce({ id: 111, status: 'RUNNING' })
      .mockResolvedValueOnce({
        id: 111,
        status: 'FAILED',
        errorMessage: '执行超时',
        result: { advice: '部分结果' },
        delivery: '# 部分交付物',
        trajectory: [{ seq: 1, type: 'tool' }],
      })

    const session = useAgentRunSession({ agentType: 'COACH_TEACHING' })
    await session.submitAsync(payload)
    await vi.advanceTimersByTimeAsync(1000)

    expect(session.status.value).toBe('FAILED')
    expect(session.error.value).toContain('执行超时')
    expect(session.result.value).toEqual({
      advice: '部分结果',
      delivery: '# 部分交付物',
      trajectory: [{ seq: 1, type: 'tool' }],
    })
  })

  it('keeps the active state and reschedules after a transient poll error without resubmitting', async () => {
    api.roleAgentAnalysisAsync.mockResolvedValue({
      runId: 13,
      status: 'RUNNING',
      graphId: 'coach_teaching_graph',
    })
    api.aiAgentRun
      .mockRejectedValueOnce(new Error('网络错误'))
      .mockResolvedValueOnce({ id: 13, status: 'SUCCEEDED', result: { advice: 'ok' } })

    const session = useAgentRunSession({ agentType: 'COACH_TEACHING' })
    await session.submitAsync(payload)

    expect(session.isActive.value).toBe(true)
    expect(session.status.value).toBe('RUNNING')
    expect(session.activeRunId.value).toBe(13)
    expect(session.pollingTimer.value).not.toBeNull()
    expect(session.error.value).toContain('网络错误')
    expect(api.roleAgentAnalysisAsync).toHaveBeenCalledTimes(1)

    await vi.advanceTimersByTimeAsync(1000)

    expect(api.aiAgentRun).toHaveBeenCalledTimes(2)
    expect(api.roleAgentAnalysisAsync).toHaveBeenCalledTimes(1)
    expect(session.status.value).toBe('SUCCEEDED')
    expect(session.isActive.value).toBe(false)
    expect(session.result.value).toEqual({ advice: 'ok' })
  })

  it('keeps polling on a 5xx envelope rejection from the detail endpoint', async () => {
    api.roleAgentAnalysisAsync.mockResolvedValue({
      runId: 19,
      status: 'RUNNING',
      graphId: 'coach_teaching_graph',
    })
    api.aiAgentRun
      .mockRejectedValueOnce(envelopeError(503, '服务暂时不可用'))
      .mockResolvedValueOnce({ id: 19, status: 'SUCCEEDED', result: { advice: 'ok' } })

    const session = useAgentRunSession({ agentType: 'COACH_TEACHING' })
    await session.submitAsync(payload)

    expect(session.isActive.value).toBe(true)
    expect(session.error.value).toContain('服务暂时不可用')
    expect(api.roleAgentAnalysisAsync).toHaveBeenCalledTimes(1)

    await vi.advanceTimersByTimeAsync(1000)
    expect(session.status.value).toBe('SUCCEEDED')
    expect(api.roleAgentAnalysisAsync).toHaveBeenCalledTimes(1)
  })

  it('fails the run on a deterministic 4xx envelope rejection instead of polling forever', async () => {
    api.roleAgentAnalysisAsync.mockResolvedValue({
      runId: 17,
      status: 'RUNNING',
      graphId: 'coach_teaching_graph',
    })
    api.aiAgentRun.mockRejectedValue(envelopeError(404, 'Agent 运行不存在或无权访问'))

    const session = useAgentRunSession({ agentType: 'COACH_TEACHING' })
    await session.submitAsync(payload)

    expect(session.status.value).toBe('FAILED')
    expect(session.isActive.value).toBe(false)
    expect(session.pollingTimer.value).toBeNull()
    expect(session.error.value).toContain('Agent 运行不存在或无权访问')

    await vi.advanceTimersByTimeAsync(5000)
    expect(api.aiAgentRun).toHaveBeenCalledTimes(1)
    expect(api.roleAgentAnalysisAsync).toHaveBeenCalledTimes(1)
  })

  it.each([
    [429, '当前排队任务已满，请稍后重试'],
    [400, '请求参数不合法'],
    [501, '当前装配未启用 Agent 异步入口'],
  ])('treats a rejected %i envelope as a boundary error, not as a run', async (code, message) => {
    api.drivingAgentAdviceAsync.mockRejectedValue(envelopeError(code, message))

    const session = useAgentRunSession({ agentType: 'STUDENT_DRIVING' })
    await expect(session.submitAsync({ subject: 1 })).rejects.toThrow(message)

    expect(session.isActive.value).toBe(false)
    expect(session.status.value).toBe('IDLE')
    expect(session.activeRunId.value).toBeNull()
    expect(session.result.value).toBeNull()
    expect(session.pollingTimer.value).toBeNull()
    expect(session.error.value).toContain(message)
    expect(api.aiAgentRun).not.toHaveBeenCalled()
  })

  it('still refuses an unexpectedly resolved envelope as defence in depth', async () => {
    api.roleAgentAnalysisAsync.mockResolvedValue({ code: 429, message: '当前排队任务已满' })

    const session = useAgentRunSession({ agentType: 'COACH_TEACHING' })
    await expect(session.submitAsync(payload)).rejects.toThrow('当前排队任务已满')

    expect(session.isActive.value).toBe(false)
    expect(api.aiAgentRun).not.toHaveBeenCalled()
  })

  it('rejects an async submission response without a usable runId and names the value', async () => {
    api.roleAgentAnalysisAsync.mockResolvedValue({
      runId: 'not-a-number',
      status: 'RUNNING',
      graphId: 'coach_teaching_graph',
    })

    const session = useAgentRunSession({ agentType: 'COACH_TEACHING' })
    await expect(session.submitAsync(payload)).rejects.toThrow('"not-a-number"')

    expect(session.isActive.value).toBe(false)
    expect(api.aiAgentRun).not.toHaveBeenCalled()
  })

  it('rejects an empty async response instead of faking a SUCCEEDED run', async () => {
    api.drivingAgentAdviceAsync.mockResolvedValue(undefined)

    const session = useAgentRunSession({ agentType: 'STUDENT_DRIVING' })
    await expect(session.submitAsync({ subject: 1 })).rejects.toThrow('异步提交响应缺少可用的 runId')

    expect(session.status.value).toBe('IDLE')
    expect(session.isActive.value).toBe(false)
    expect(session.result.value).toBeNull()
  })

  it('clears only the front-end timer when the page scope is disposed', async () => {
    api.roleAgentAnalysisAsync.mockResolvedValue({
      runId: 14,
      status: 'RUNNING',
      graphId: 'coach_teaching_graph',
    })
    api.aiAgentRun.mockResolvedValue({ id: 14, status: 'RUNNING' })

    const scope = effectScope()
    let session
    scope.run(() => {
      session = useAgentRunSession({ agentType: 'COACH_TEACHING' })
    })
    await session.submitAsync(payload)
    expect(api.aiAgentRun).toHaveBeenCalledTimes(1)

    scope.stop()

    expect(session.pollingTimer.value).toBeNull()
    expect(session.isActive.value).toBe(false)
    await vi.advanceTimersByTimeAsync(5000)
    expect(api.aiAgentRun).toHaveBeenCalledTimes(1)
    // Unmounting must not cancel the backend run nor submit anything else.
    expect(api.roleAgentAnalysisAsync).toHaveBeenCalledTimes(1)
    expect(api.aiAgentRuns).not.toHaveBeenCalled()
    expect(api.drivingAgentAdviceAsync).not.toHaveBeenCalled()
  })

  it('does not re-arm polling when the page unmounts while a detail request is in flight', async () => {
    const onHistoryRefresh = vi.fn()
    api.roleAgentAnalysisAsync.mockResolvedValue({
      runId: 81,
      status: 'RUNNING',
      graphId: 'coach_teaching_graph',
    })
    const inFlight = deferred()
    api.aiAgentRun.mockReturnValueOnce(inFlight.promise)

    const scope = effectScope()
    let session
    scope.run(() => {
      session = useAgentRunSession({ agentType: 'COACH_TEACHING', onHistoryRefresh })
    })
    const pending = session.submitAsync(payload)
    await flushMicrotasks()
    expect(api.aiAgentRun).toHaveBeenCalledTimes(1)

    scope.stop()
    inFlight.resolve({ id: 81, status: 'RUNNING' })
    await pending
    await flushMicrotasks()

    await vi.advanceTimersByTimeAsync(5000)
    expect(api.aiAgentRun).toHaveBeenCalledTimes(1)
    expect(api.roleAgentAnalysisAsync).toHaveBeenCalledTimes(1)
    expect(session.pollingTimer.value).toBeNull()
    expect(session.isActive.value).toBe(false)
    expect(onHistoryRefresh).not.toHaveBeenCalled()
  })

  it('restores the latest RUNNING run and polls to DEGRADED without resubmitting', async () => {
    api.aiRecentAgentRun.mockResolvedValue({ items: [{ id: 9, status: 'RUNNING' }] })
    api.aiAgentRun
      .mockResolvedValueOnce({ id: 9, status: 'RUNNING' })
      .mockResolvedValueOnce({ id: 9, status: 'DEGRADED', result: { advice: '降级结果' } })

    const session = useAgentRunSession({ agentType: 'COACH_TEACHING', pollMs: 1000 })
    await session.restore()

    expect(api.aiRecentAgentRun).toHaveBeenCalledWith({
      agentType: 'COACH_TEACHING',
      status: 'RUNNING',
      pageSize: 1,
    })
    expect(session.activeRunId.value).toBe(9)
    expect(session.isActive.value).toBe(true)

    await vi.advanceTimersByTimeAsync(1000)

    expect(api.roleAgentAnalysisAsync).not.toHaveBeenCalled()
    expect(api.aiAgentRun).toHaveBeenCalledTimes(2)
    expect(session.status.value).toBe('DEGRADED')
    expect(session.isActive.value).toBe(false)
    expect(session.result.value).toEqual({ advice: '降级结果' })
  })

  it('does not adopt a terminal run returned by the recovery query', async () => {
    api.aiRecentAgentRun.mockResolvedValue({ items: [{ id: 9, status: 'FAILED' }] })

    const session = useAgentRunSession({ agentType: 'COACH_TEACHING' })
    await session.restore()

    expect(session.activeRunId.value).toBeNull()
    expect(session.isActive.value).toBe(false)
    expect(api.aiAgentRun).not.toHaveBeenCalled()

    await vi.advanceTimersByTimeAsync(5000)
    expect(api.roleAgentAnalysisAsync).not.toHaveBeenCalled()
    expect(api.aiAgentRun).not.toHaveBeenCalled()
  })

  it('stops without resubmitting when the recovered run already finished FAILED', async () => {
    api.aiRecentAgentRun.mockResolvedValue({ items: [{ id: 9, status: 'RUNNING' }] })
    api.aiAgentRun.mockResolvedValue({ id: 9, status: 'FAILED', errorMessage: '执行超时' })

    const session = useAgentRunSession({ agentType: 'STUDENT_DRIVING' })
    await session.restore()

    expect(session.status.value).toBe('FAILED')
    expect(session.isActive.value).toBe(false)
    expect(session.pollingTimer.value).toBeNull()
    expect(session.error.value).toContain('执行超时')

    await vi.advanceTimersByTimeAsync(5000)
    expect(api.drivingAgentAdviceAsync).not.toHaveBeenCalled()
    expect(api.aiAgentRun).toHaveBeenCalledTimes(1)
  })

  it('flags the recovery query so pages can gate both entrances', async () => {
    const inFlight = deferred()
    api.aiRecentAgentRun.mockReturnValue(inFlight.promise)

    const session = useAgentRunSession({ agentType: 'COACH_TEACHING' })
    const restoring = session.restore()

    expect(session.recovering.value).toBe(true)
    expect(session.isActive.value).toBe(false)

    inFlight.resolve({ items: [] })
    await restoring

    expect(session.recovering.value).toBe(false)
  })

  it('does not clobber a submission that starts while the recovery query is in flight', async () => {
    const inFlight = deferred()
    api.aiRecentAgentRun.mockReturnValue(inFlight.promise)
    api.roleAgentAnalysisAsync.mockResolvedValue({
      runId: 90,
      status: 'RUNNING',
      graphId: 'coach_teaching_graph',
    })
    api.aiAgentRun.mockResolvedValue({ id: 90, status: 'RUNNING' })

    const session = useAgentRunSession({ agentType: 'COACH_TEACHING' })
    const restoring = session.restore()
    await session.submitAsync(payload)

    inFlight.resolve({ items: [{ id: 9, status: 'RUNNING' }] })
    await restoring

    expect(session.activeRunId.value).toBe(90)
    expect(session.recovering.value).toBe(false)
    expect(api.aiAgentRun).toHaveBeenCalledTimes(1)
    expect(api.aiAgentRun).toHaveBeenCalledWith(90)
    expect(session.isActive.value).toBe(true)
  })

  it('does not wipe an async submission result that completed during the recovery query', async () => {
    const inFlight = deferred()
    api.aiRecentAgentRun.mockReturnValue(inFlight.promise)
    api.roleAgentAnalysisAsync.mockResolvedValue({ runId: 91, status: 'RUNNING' })
    api.aiAgentRun.mockResolvedValueOnce({
      id: 91,
      status: 'SUCCEEDED',
      result: { summary: '异步完成' },
    })

    const session = useAgentRunSession({ agentType: 'COACH_TEACHING' })
    const restoring = session.restore()
    await session.submitAsync(payload)

    expect(session.status.value).toBe('SUCCEEDED')

    inFlight.resolve({ items: [{ id: 9, status: 'RUNNING' }] })
    await restoring

    expect(session.status.value).toBe('SUCCEEDED')
    expect(session.activeRunId.value).toBe(91)
    expect(session.result.value).toMatchObject({ summary: '异步完成' })
    expect(session.recovering.value).toBe(false)
    expect(api.aiAgentRun).toHaveBeenCalledTimes(1)
  })

  it('does not lock another page session', async () => {
    api.roleAgentAnalysisAsync.mockResolvedValueOnce({
      runId: 31,
      status: 'RUNNING',
      graphId: 'coach_teaching_graph',
    })
    api.aiAgentRun.mockResolvedValue({ id: 31, status: 'RUNNING' })

    const coach = useAgentRunSession({ agentType: 'COACH_TEACHING', pageKey: 'role-agent-coach' })
    const admin = useAgentRunSession({ agentType: 'ADMIN_GOVERNANCE', pageKey: 'role-agent-admin' })

    await coach.submitAsync(payload)

    expect(coach.isActive.value).toBe(true)
    expect(admin.isActive.value).toBe(false)

    api.roleAgentAnalysisAsync.mockResolvedValueOnce({
      runId: 32,
      status: 'RUNNING',
      graphId: 'admin_governance_graph',
    })
    await admin.submitAsync(payload)

    expect(admin.activeRunId.value).toBe(32)
    expect(coach.activeRunId.value).toBe(31)
    expect(admin.pageKey).toBe('role-agent-admin')
  })

  it('creates a new run with a new runId on manual retry', async () => {
    api.roleAgentAnalysisAsync
      .mockResolvedValueOnce({ runId: 41, status: 'RUNNING', graphId: 'coach_teaching_graph' })
      .mockResolvedValueOnce({ runId: 42, status: 'RUNNING', graphId: 'coach_teaching_graph' })
    api.aiAgentRun
      .mockResolvedValueOnce({ id: 41, status: 'FAILED', errorMessage: '执行超时' })
      .mockResolvedValueOnce({ id: 42, status: 'SUCCEEDED', result: { advice: '重试成功' } })

    const session = useAgentRunSession({ agentType: 'COACH_TEACHING' })
    await session.submitAsync(payload)

    expect(session.status.value).toBe('FAILED')
    expect(session.isActive.value).toBe(false)
    expect(session.activeRunId.value).toBe(41)

    await session.retry(payload)

    expect(api.roleAgentAnalysisAsync).toHaveBeenCalledTimes(2)
    expect(session.activeRunId.value).toBe(42)
    expect(session.status.value).toBe('SUCCEEDED')
    expect(session.result.value).toEqual({ advice: '重试成功' })
  })

  it('documents the default entrance retry uses before any submission', async () => {
    api.roleAgentAnalysisAsync.mockResolvedValue({
      runId: 101,
      status: 'RUNNING',
      graphId: 'coach_teaching_graph',
    })
    api.aiAgentRun.mockResolvedValue({ id: 101, status: 'RUNNING' })

    const session = useAgentRunSession({ agentType: 'COACH_TEACHING' })
    await session.retry(payload)

    expect(api.roleAgentAnalysisAsync).toHaveBeenCalledTimes(1)
    expect(session.activeRunId.value).toBe(101)
  })

  it('marks a degraded async result as DEGRADED and still unlocks', async () => {
    api.drivingAgentAdviceAsync.mockResolvedValue({ runId: 61, status: 'RUNNING' })
    api.aiAgentRun.mockResolvedValueOnce({
      id: 61,
      status: 'DEGRADED',
      result: { advice: '降级建议', degraded: true },
    })

    const session = useAgentRunSession({ agentType: 'STUDENT_DRIVING' })
    await session.submitAsync({ subject: 2 })

    expect(session.status.value).toBe('DEGRADED')
    expect(session.isActive.value).toBe(false)
    expect(session.result.value).toMatchObject({ advice: '降级建议', degraded: true })
    expect(session.pollingTimer.value).toBeNull()
  })

  it('keeps polling on an unknown detail status instead of faking a terminal state', async () => {
    api.roleAgentAnalysisAsync.mockResolvedValue({
      runId: 71,
      status: 'RUNNING',
      graphId: 'coach_teaching_graph',
    })
    api.aiAgentRun
      .mockResolvedValueOnce({ id: 71, status: 'QUEUED' })
      .mockResolvedValueOnce({ id: 71, status: 'SUCCEEDED', result: { advice: 'ok' } })

    const session = useAgentRunSession({ agentType: 'COACH_TEACHING' })
    await session.submitAsync(payload)

    expect(session.isActive.value).toBe(true)
    expect(session.status.value).toBe('RUNNING')
    expect(session.pollingTimer.value).not.toBeNull()

    await vi.advanceTimersByTimeAsync(1000)
    expect(session.status.value).toBe('SUCCEEDED')
  })

  it('reports a failed recovery query without locking the page', async () => {
    api.aiRecentAgentRun.mockRejectedValue(new Error('恢复失败'))

    const session = useAgentRunSession({ agentType: 'COACH_TEACHING' })
    await expect(session.restore()).resolves.toBeNull()

    expect(session.isActive.value).toBe(false)
    expect(session.recovering.value).toBe(false)
    expect(session.error.value).toContain('恢复失败')
    expect(api.aiAgentRun).not.toHaveBeenCalled()
  })

  it('reads the agentType at query time so an in-place role switch recovers the new role', async () => {
    // 角色页是就地换角色的：agentType 以 getter 传入，恢复查询必须用**当时**的值。
    let currentType = 'COACH_TEACHING'
    api.aiRecentAgentRun.mockResolvedValue({ items: [], total: 0 })

    const session = useAgentRunSession({ agentType: () => currentType, pageKey: () => `role:${currentType}` })

    await session.restore()
    expect(api.aiRecentAgentRun).toHaveBeenLastCalledWith({
      agentType: 'COACH_TEACHING',
      status: 'RUNNING',
      pageSize: 1,
    })

    currentType = 'SCHOOL_OPERATION'
    await session.restore()
    expect(api.aiRecentAgentRun).toHaveBeenLastCalledWith({
      agentType: 'SCHOOL_OPERATION',
      status: 'RUNNING',
      pageSize: 1,
    })
  })

  it('still accepts a plain agentType value for existing callers', async () => {
    api.aiRecentAgentRun.mockResolvedValue({ items: [], total: 0 })

    const session = useAgentRunSession({ agentType: 'STUDENT_DRIVING' })
    await session.restore()

    expect(session.agentType).toBe('STUDENT_DRIVING')
    expect(session.pageKey).toBe('STUDENT_DRIVING')
    expect(api.aiRecentAgentRun).toHaveBeenLastCalledWith({
      agentType: 'STUDENT_DRIVING',
      status: 'RUNNING',
      pageSize: 1,
    })
  })

  it('drops a superseded attempt that resolves after a newer submission took over', async () => {
    const older = deferred()
    api.roleAgentAnalysisAsync
      .mockReturnValueOnce(older.promise)
      .mockResolvedValueOnce({ runId: 88, status: 'RUNNING' })
    api.aiAgentRun.mockResolvedValue({ id: 88, status: 'RUNNING' })

    const session = useAgentRunSession({ agentType: 'COACH_TEACHING' })
    const pending = session.submitAsync(payload)
    // 换身份：页面 stop() 掉本会话，新身份立刻发起自己的运行。
    session.stop()
    await session.submitAsync(payload)

    expect(session.activeRunId.value).toBe(88)
    expect(session.status.value).toBe('RUNNING')

    // 旧尝试在新运行开始之后才落地：它绝不能改写新运行的状态或结果。
    older.resolve({ runId: 77, status: 'RUNNING' })
    await expect(pending).resolves.toMatchObject({ runId: 77 })

    expect(session.activeRunId.value).toBe(88)
    expect(session.status.value).toBe('RUNNING')
    expect(session.result.value).toBeNull()
    expect(session.error.value).toBeNull()
  })

  it('drops a superseded attempt that rejects after a newer submission took over', async () => {
    const older = deferred()
    api.roleAgentAnalysisAsync
      .mockReturnValueOnce(older.promise)
      .mockResolvedValueOnce({ runId: 89, status: 'RUNNING' })
    api.aiAgentRun.mockResolvedValue({ id: 89, status: 'RUNNING' })

    const session = useAgentRunSession({ agentType: 'COACH_TEACHING' })
    const pending = session.submitAsync(payload)
    session.stop()
    await session.submitAsync(payload)

    older.reject(new Error('旧身份失败'))
    await expect(pending).rejects.toThrow('旧身份失败')

    // 关键：release() 不能被旧尝试调用，否则新运行会被解锁成 IDLE，同页出现两个在途任务。
    expect(session.isActive.value).toBe(true)
    expect(session.status.value).toBe('RUNNING')
    expect(session.activeRunId.value).toBe(89)
    expect(session.error.value).toBeNull()
  })

  it('keeps a stopped session terminal-free when the in-flight attempt settles late', async () => {
    const pendingCall = deferred()
    api.roleAgentAnalysisAsync.mockReturnValueOnce(pendingCall.promise)

    const session = useAgentRunSession({ agentType: 'COACH_TEACHING' })
    const pending = session.submitAsync(payload)
    session.stop()

    pendingCall.resolve({ runId: 90, status: 'RUNNING' })
    await expect(pending).resolves.toMatchObject({ runId: 90 })

    expect(session.activeRunId.value).toBeNull()
    expect(session.status.value).toBe('IDLE')
    expect(session.result.value).toBeNull()
    expect(session.pollingTimer.value).toBeNull()
  })
})

describe('api/request envelope contract', () => {
  function responseInterceptor() {
    return axiosBridge.responseHandlers[0]
  }

  beforeEach(() => {
    vi.resetAllMocks()
  })

  it('unwraps a zero envelope to body.data', async () => {
    const { fulfilled } = responseInterceptor()
    expect(await fulfilled({ data: { code: 0, data: { runId: 5 } }, config: {} })).toEqual({
      runId: 5,
    })
  })

  it('rejects a non-zero envelope with the envelope code and HTTP status attached', async () => {
    const { fulfilled } = responseInterceptor()
    await expect(
      fulfilled({
        data: { code: 404, message: 'Agent 运行不存在或无权访问' },
        status: 404,
        config: {},
      }),
    ).rejects.toMatchObject({
      message: 'Agent 运行不存在或无权访问',
      code: 404,
      httpStatus: 404,
    })
  })

  it('keeps a transport failure rejected and attaches the HTTP status', async () => {
    const { rejected } = responseInterceptor()
    const transport = Object.assign(new Error('Network Error'), {
      code: 'ERR_NETWORK',
      response: { status: 502 },
    })

    await expect(rejected(transport)).rejects.toBe(transport)
    expect(transport.httpStatus).toBe(502)
    // 传输层失败的 code 是字符串，composable 只把数字信封 code 当作确定性边界回答。
    expect(typeof transport.code).toBe('string')
  })
})

describe('graph run API wrappers', () => {
  beforeEach(() => {
    vi.resetAllMocks()
  })

  it('posts to the async entrances with bounded role agent body and retires deprecated sync wrappers', async () => {
    const actual = await vi.importActual('@/api/ai')
    expect(actual.drivingAgentAdvice).toBeUndefined()
    expect(actual.runRoleAgentAnalysis).toBeUndefined()

    request.post.mockResolvedValue({ runId: 1, status: 'RUNNING', graphId: 'graph' })

    await actual.drivingAgentAdviceAsync({ subject: 1 })
    expect(request.post).toHaveBeenLastCalledWith('/ai/driving-agent/advice/async', { subject: 1 })

    await actual.roleAgentAnalysisAsync({
      analysisType: 'STUDENT_RISK_REVIEW',
      periodDays: 30,
      focus: `  跟进${'学'.repeat(210)}  `,
      agentType: 'ADMIN_GOVERNANCE',
      tools: ['write'],
    })
    const [, asyncBody] = request.post.mock.calls.at(-1)
    expect(request.post).toHaveBeenLastCalledWith('/ai/role-agent/analyses/async', asyncBody)
    expect(Object.keys(asyncBody)).toEqual(['analysisType', 'periodDays', 'focus'])
    expect(Array.from(asyncBody.focus)).toHaveLength(200)
  })

  it('reads the recent run through the run list with agentType, RUNNING and pageSize', async () => {
    const actual = await vi.importActual('@/api/ai')
    request.get.mockResolvedValue({ items: [], total: 0 })

    await actual.aiRecentAgentRun({ agentType: 'STUDENT_DRIVING' })
    expect(request.get).toHaveBeenLastCalledWith('/ai/agent-runs', {
      params: { agentType: 'STUDENT_DRIVING', status: 'RUNNING', pageSize: 1 },
    })

    await actual.aiRecentAgentRun({ agentType: 'COACH_TEACHING', status: 'FAILED', pageSize: 5 })
    expect(request.get).toHaveBeenLastCalledWith('/ai/agent-runs', {
      params: { agentType: 'COACH_TEACHING', status: 'FAILED', pageSize: 5 },
    })

    await actual.aiRecentAgentRun({ agentType: 'COACH_TEACHING', status: null })
    expect(request.get).toHaveBeenLastCalledWith('/ai/agent-runs', {
      params: { agentType: 'COACH_TEACHING', pageSize: 1 },
    })
  })
})

describe('useAgentRunSession SSE integration and polling fallback', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    vi.resetAllMocks()
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('connects SSE on async submission, updates plain-language progress, and triggers immediate detail fetch on terminal event', async () => {
    let emitEvent
    let capturedSignal
    const streamPending = deferred()
    const streamEvents = vi.fn((_runId, { onEvent, signal }) => {
      emitEvent = onEvent
      capturedSignal = signal
      return streamPending.promise
    })

    api.roleAgentAnalysisAsync.mockResolvedValue({
      runId: 201,
      status: 'RUNNING',
      graphId: 'coach_teaching_graph',
    })
    api.aiAgentRun
      .mockResolvedValueOnce({ id: 201, status: 'RUNNING' })
      .mockResolvedValueOnce({ id: 201, status: 'SUCCEEDED', result: { advice: '极速完成' } })

    const onHistoryRefresh = vi.fn()
    const session = useAgentRunSession({
      agentType: 'COACH_TEACHING',
      pollMs: 1000,
      streamEvents,
      onHistoryRefresh,
    })

    await session.submitAsync(payload)

    expect(streamEvents).toHaveBeenCalledTimes(1)
    expect(streamEvents.mock.calls[0][0]).toBe(201)
    expect(session.sseConnected.value).toBe(true)
    expect(session.sseFallback.value).toBe(false)
    expect(api.aiAgentRun).toHaveBeenCalledTimes(1)

    emitEvent({
      event: 'stage.progress',
      data: { runId: 201, stage: 'COLLECTING_FACTS', label: '正在整理学员风险记录', seq: 2 },
    })
    expect(session.progressStage.value).toBe('ANALYZING')
    expect(session.progressLabel.value).toBe('正在整理学员风险记录')
    expect(session.progressEvents.value).toHaveLength(1)

    // Only advance 200ms (well before 1000ms poll timer) and fire SSE terminal event
    await vi.advanceTimersByTimeAsync(200)
    expect(api.aiAgentRun).toHaveBeenCalledTimes(1)

    emitEvent({
      event: 'run.completed',
      data: { runId: 201, status: 'SUCCEEDED', degraded: false, seq: 5 },
    })
    await flushMicrotasks()

    // Detail fetch happened IMMEDIATELY without waiting the remaining 800ms
    expect(api.aiAgentRun).toHaveBeenCalledTimes(2)
    expect(session.status.value).toBe('SUCCEEDED')
    expect(session.result.value).toEqual({ advice: '极速完成' })
    expect(session.isActive.value).toBe(false)
    expect(session.pollingTimer.value).toBeNull()
    expect(session.sseConnected.value).toBe(false)
    expect(capturedSignal.aborted).toBe(true)
    expect(onHistoryRefresh).toHaveBeenCalledTimes(1)

    // No extra polling fires after terminal
    await vi.advanceTimersByTimeAsync(5000)
    expect(api.aiAgentRun).toHaveBeenCalledTimes(2)
  })

  it('falls back seamlessly to 1s polling without failing the run when SSE rejects', async () => {
    const streamEvents = vi.fn().mockRejectedValue(
      Object.assign(new Error('SSE 不可用'), { httpStatus: 503 }),
    )

    api.roleAgentAnalysisAsync.mockResolvedValue({
      runId: 202,
      status: 'RUNNING',
      graphId: 'coach_teaching_graph',
    })
    api.aiAgentRun
      .mockResolvedValueOnce({ id: 202, status: 'RUNNING' })
      .mockResolvedValueOnce({ id: 202, status: 'SUCCEEDED', result: { advice: '轮询兜底成功' } })

    const session = useAgentRunSession({
      agentType: 'COACH_TEACHING',
      pollMs: 1000,
      streamEvents,
    })

    await session.submitAsync(payload)
    await flushMicrotasks()

    expect(session.isActive.value).toBe(true)
    expect(session.status.value).toBe('RUNNING')
    expect(session.error.value).toBeNull()
    expect(session.sseConnected.value).toBe(false)
    expect(session.sseFallback.value).toBe(true)

    await vi.advanceTimersByTimeAsync(1000)

    expect(session.status.value).toBe('SUCCEEDED')
    expect(session.result.value).toEqual({ advice: '轮询兜底成功' })
    expect(session.isActive.value).toBe(false)
  })

  it('connects SSE on restore() when adopting a RUNNING run and aborts on stop() / reset()', async () => {
    let capturedSignal
    const streamEvents = vi.fn((_runId, { signal }) => {
      capturedSignal = signal
      return new Promise(() => {})
    })

    api.aiRecentAgentRun.mockResolvedValue({ items: [{ id: 203, status: 'RUNNING' }] })
    api.aiAgentRun.mockResolvedValue({ id: 203, status: 'RUNNING' })

    const session = useAgentRunSession({
      agentType: 'COACH_TEACHING',
      streamEvents,
    })

    await session.restore()
    expect(streamEvents).toHaveBeenCalledTimes(1)
    expect(streamEvents.mock.calls[0][0]).toBe(203)
    expect(session.sseConnected.value).toBe(true)
    expect(capturedSignal.aborted).toBe(false)

    session.stop()
    expect(capturedSignal.aborted).toBe(true)
    expect(session.sseConnected.value).toBe(false)

    session.reset()
    expect(session.progressStage.value).toBe('IDLE')
    expect(session.progressLabel.value).toBe('')
    expect(session.progressEvents.value).toEqual([])
  })

  it('surfaces Chinese network error copy instead of raw English "Network Error" when submit fails on transport', async () => {
    const netErr = Object.assign(new Error('Network Error'), { code: 'ERR_NETWORK' })
    api.drivingAgentAdviceAsync.mockRejectedValueOnce(netErr)

    const session = useAgentRunSession({ agentType: 'STUDENT_DRIVING' })
    await expect(session.submitAsync({ subject: 1 })).rejects.toBe(netErr)
    expect(session.error.value).toBe('网络连接失败，请检查网络后重试')
    expect(session.error.value).not.toContain('Network Error')
  })
})

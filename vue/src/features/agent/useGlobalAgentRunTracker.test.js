import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const aiApiMock = vi.hoisted(() => ({
  drivingAgentAdvice: vi.fn(),
  drivingAgentAdviceAsync: vi.fn(),
  runRoleAgentAnalysis: vi.fn(),
  roleAgentAnalysisAsync: vi.fn(),
  aiAgentRuns: vi.fn(),
  aiAgentRun: vi.fn(),
  aiRecentAgentRun: vi.fn(),
  streamAgentRunEvents: vi.fn(),
}))

const authApiMock = vi.hoisted(() => ({
  fetchMe: vi.fn(),
}))

vi.mock('@/api/ai', () => aiApiMock)
vi.mock('@/api/auth', () => authApiMock)

import { useUserStore } from '@/stores/user'
import { useAgentRunSession } from './useAgentRunSession'
import {
  resetGlobalAgentRunTracker,
  useGlobalAgentRunTracker,
} from './useGlobalAgentRunTracker'

async function flushMicrotasks() {
  for (let i = 0; i < 10; i += 1) {
    await Promise.resolve()
  }
}

describe('useGlobalAgentRunTracker & useAgentRunSession background synergy', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    vi.resetAllMocks()
    localStorage.clear()
    setActivePinia(createPinia())
    resetGlobalAgentRunTracker()
    aiApiMock.streamAgentRunEvents.mockImplementation(() => new Promise(() => {}))
  })

  afterEach(() => {
    resetGlobalAgentRunTracker()
    vi.useRealTimers()
  })

  it('continues tracking in background after session.stop() and emits latestNotification once on completion', async () => {
    const tracker = useGlobalAgentRunTracker()
    aiApiMock.roleAgentAnalysisAsync.mockResolvedValue({ runId: 501, status: 'RUNNING' })
    aiApiMock.aiAgentRun
      .mockResolvedValueOnce({ id: 501, status: 'RUNNING' })
      .mockResolvedValueOnce({
        id: 501,
        status: 'SUCCEEDED',
        summary: '平台指标核查完成',
        result: { summary: '平台指标核查完成', delivery: '## 治理结论\n完成。' },
      })

    const session = useAgentRunSession({
      agentType: () => 'ADMIN_GOVERNANCE',
      pageKey: () => 'role-agent:tok1:1:ADMIN',
      trackGlobal: true,
      title: () => '平台运营总览',
      originPath: () => '/app/intelligent-assistant',
      roleCode: () => 'ADMIN',
      identityKey: () => 'tok1:1:ADMIN',
      pollMs: 1000,
    })

    await session.submitAsync({ analysisType: 'PLATFORM_PULSE', periodDays: 90 })
    expect(session.isActive.value).toBe(true)
    expect(tracker.hasRunningTask.value).toBe(true)
    expect(tracker.activeRun.value?.runId).toBe(501)

    // User switches away to another route / HomePage -> session.stop() fires
    session.stop()
    expect(tracker.hasRunningTask.value).toBe(true)

    // Background polling continues and completes
    await vi.advanceTimersByTimeAsync(1000)
    await flushMicrotasks()

    expect(tracker.hasRunningTask.value).toBe(false)
    expect(tracker.activeRun.value?.status).toBe('SUCCEEDED')
    expect(tracker.latestNotification.value).toMatchObject({
      runId: 501,
      agentType: 'ADMIN_GOVERNANCE',
      roleCode: 'ADMIN',
      title: '平台运营总览',
      originPath: '/app/intelligent-assistant',
      status: 'SUCCEEDED',
    })

    // Dedup: acknowledging & re-checking same completed runId must not re-emit
    tracker.acknowledgeNotification(501)
    expect(tracker.latestNotification.value).toBeNull()
    tracker.trackRun({
      runId: 501,
      agentType: 'ADMIN_GOVERNANCE',
      roleCode: 'ADMIN',
      title: '平台运营总览',
      originPath: '/app/intelligent-assistant',
      identityKey: 'tok1:1:ADMIN',
    })
    aiApiMock.aiAgentRun.mockResolvedValueOnce({
      id: 501,
      status: 'SUCCEEDED',
      summary: '平台指标核查完成',
      result: { summary: '平台指标核查完成', delivery: '## 治理结论\n完成。' },
    })
    await flushMicrotasks()
    expect(tracker.latestNotification.value).toBeNull()
  })

  it('re-attaches running progress/dashboardPreview on return and adopts finished result on later mount', async () => {
    let pushSseEvent
    aiApiMock.streamAgentRunEvents.mockImplementation((_runId, { onEvent }) => {
      pushSseEvent = onEvent
      return new Promise(() => {})
    })
    aiApiMock.roleAgentAnalysisAsync.mockResolvedValue({ runId: 502, status: 'RUNNING' })
    aiApiMock.aiAgentRun
      .mockResolvedValueOnce({ id: 502, status: 'RUNNING' })
      .mockResolvedValueOnce({
        id: 502,
        status: 'SUCCEEDED',
        summary: '已完成结论',
        result: { summary: '已完成结论', delivery: '## 治理结论\n已就绪。' },
      })

    const opts = {
      agentType: () => 'ADMIN_GOVERNANCE',
      pageKey: () => 'role-agent:tok1:1:ADMIN',
      trackGlobal: true,
      title: () => '平台运营总览',
      originPath: () => '/app/intelligent-assistant',
      roleCode: () => 'ADMIN',
      identityKey: () => 'tok1:1:ADMIN',
      pollMs: 1000,
    }

    const sessionA = useAgentRunSession(opts)
    await sessionA.submitAsync({ analysisType: 'PLATFORM_PULSE', periodDays: 90 })
    pushSseEvent({
      event: 'stage.progress',
      data: {
        seq: 1,
        stage: 'GENERATING',
        label: '正在生成洞察',
        dashboardPreview: { metricCards: [{ key: 'k1', value: '80' }] },
      },
    })
    await flushMicrotasks()

    // Leave page
    sessionA.stop()

    // Return while still running -> immediately adopts progress & preview without extra aiRecentAgentRun call
    const sessionB = useAgentRunSession(opts)
    await sessionB.restore()
    expect(aiApiMock.aiRecentAgentRun).not.toHaveBeenCalled()
    expect(sessionB.isActive.value).toBe(true)
    expect(sessionB.activeRunId.value).toBe(502)
    expect(sessionB.progressLabel.value).toBe('正在生成洞察')
    expect(sessionB.dashboardPreview.value).toEqual({ metricCards: [{ key: 'k1', value: '80' }] })

    // Leave again; run finishes in background
    sessionB.stop()
    await vi.advanceTimersByTimeAsync(1000)
    await flushMicrotasks()

    // Return after completion -> adopts completed result seamlessly
    const sessionC = useAgentRunSession(opts)
    await sessionC.restore()
    expect(sessionC.isActive.value).toBe(false)
    expect(sessionC.status.value).toBe('SUCCEEDED')
    expect(sessionC.activeRunId.value).toBe(502)
    expect(sessionC.result.value?.summary).toBe('已完成结论')
  })

  it('recovers an in-flight backend RUNNING task on page reload and notifies when it finishes', async () => {
    const tracker = useGlobalAgentRunTracker()
    aiApiMock.aiRecentAgentRun.mockResolvedValueOnce({
      items: [{ id: 601, status: 'RUNNING', title: '数据质量检查' }],
      total: 1,
    })
    aiApiMock.aiAgentRun
      .mockResolvedValueOnce({ id: 601, status: 'RUNNING', title: '数据质量检查' })
      .mockResolvedValueOnce({
        id: 601,
        status: 'SUCCEEDED',
        title: '数据质量检查',
        summary: '检查通过',
        result: { summary: '检查通过' },
      })

    await tracker.recoverActiveRun('tok1:1:ADMIN', 'ADMIN')
    expect(tracker.hasRunningTask.value).toBe(true)
    expect(tracker.activeRun.value?.runId).toBe(601)
    expect(tracker.activeRun.value?.originPath).toBe('/app/intelligent-assistant')

    await vi.advanceTimersByTimeAsync(1000)
    await flushMicrotasks()

    expect(tracker.hasRunningTask.value).toBe(false)
    expect(tracker.latestNotification.value).toMatchObject({
      runId: 601,
      title: '数据质量检查',
      originPath: '/app/intelligent-assistant',
      status: 'SUCCEEDED',
    })
  })

  it('aborts background tracking and clears pending state immediately on userStore.clearAuth()', async () => {
    const userStore = useUserStore()
    userStore.setAuth('tokA', { id: 1, roleCode: 'ADMIN' })
    const tracker = useGlobalAgentRunTracker()

    aiApiMock.aiAgentRun.mockResolvedValue({ id: 701, status: 'RUNNING' })
    tracker.trackRun({
      runId: 701,
      agentType: 'ADMIN_GOVERNANCE',
      roleCode: 'ADMIN',
      title: '平台运营总览',
      originPath: '/app/intelligent-assistant',
      identityKey: 'tokA:1:ADMIN',
      pollMs: 1000,
    })
    await flushMicrotasks()
    expect(tracker.hasRunningTask.value).toBe(true)
    tracker.requestOpenRun(701, { id: 701 }, 'ADMIN_GOVERNANCE', 'tokA:1:ADMIN')

    const callsBeforeLogout = aiApiMock.aiAgentRun.mock.calls.length

    // Logout / account switch
    userStore.clearAuth()

    expect(tracker.hasRunningTask.value).toBe(false)
    expect(tracker.activeRun.value).toBeNull()
    expect(tracker.latestNotification.value).toBeNull()
    expect(tracker.consumePendingOpenRun('ADMIN_GOVERNANCE')).toBeNull()

    // No further polling happens after logout
    await vi.advanceTimersByTimeAsync(3000)
    await flushMicrotasks()
    expect(aiApiMock.aiAgentRun.mock.calls.length).toBe(callsBeforeLogout)
  })
})

import { effectScope } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const userStoreMock = vi.hoisted(() => ({
  token: 'test-jwt-token',
}))

vi.mock('@/stores/user', () => ({
  useUserStore: () => userStoreMock,
}))

import { streamAgentRunEvents } from '@/api/ai'
import { AGENT_PROGRESS_STAGE, useAgentRunEvents } from './useAgentRunEvents'

function sseResponseFrom(chunks, { ok = true, status = 200 } = {}) {
  const encoder = new TextEncoder()
  return {
    ok,
    status,
    body: new ReadableStream({
      start(controller) {
        for (const chunk of chunks) {
          controller.enqueue(encoder.encode(chunk))
        }
        controller.close()
      },
    }),
  }
}

function controlledSseResponse() {
  let controller
  let readyResolve
  const ready = new Promise((resolve) => {
    readyResolve = resolve
  })
  const encoder = new TextEncoder()
  const response = {
    ok: true,
    status: 200,
    body: new ReadableStream({
      start(next) {
        controller = next
        readyResolve()
      },
    }),
  }
  return {
    response,
    ready,
    push(chunk) {
      controller.enqueue(encoder.encode(chunk))
    },
    close() {
      controller.close()
    },
    fail(err) {
      controller.error(err)
    },
  }
}

describe('useAgentRunEvents', () => {
  const originalFetch = globalThis.fetch

  beforeEach(() => {
    userStoreMock.token = 'test-jwt-token'
  })

  afterEach(() => {
    globalThis.fetch = originalFetch
    vi.restoreAllMocks()
  })

  it('connects with Bearer auth and Accept text/event-stream, progresses stages monotonically, and ignores heartbeats', async () => {
    const fetchMock = vi.fn().mockResolvedValue(
      sseResponseFrom([
        'event: run.accepted\ndata: {"runId":123,"label":"已受理本次分析请求","stage":"ACCEPTED","seq":1,"at":"2026-12-13T10:00:00Z"}\n\n',
        'event: heartbeat\ndata: {"ts":1765620001000}\n\n',
        'event: stage.progress\ndata: {"runId":123,"stage":"COLLECTING_FACTS","label":"正在整理练习与错题记录","seq":2,"durationMs":320}\n\n',
        // Duplicate / out-of-order seq must be ignored
        'event: stage.progress\ndata: {"runId":123,"stage":"COLLECTING_FACTS","label":"过期的重复事件","seq":2}\n\n',
        'event: stage.progress\ndata: {"runId":123,"stage":"ACCEPTED","label":"旧序号事件","seq":1}\n\n',
        'event: heartbeat\ndata: {"ts":1765620015000}\n\n',
        'event: author.started\ndata: {"runId":123,"stage":"GENERATING_REPORT","label":"正在生成简洁建议","seq":5}\n\n',
        'event: run.completed\ndata: {"runId":123,"status":"SUCCEEDED","degraded":false,"durationMs":12000,"seq":9}\n\n',
      ]),
    )
    globalThis.fetch = fetchMock

    const onTerminal = vi.fn()
    const onError = vi.fn()
    const tracker = useAgentRunEvents({
      streamFn: streamAgentRunEvents,
      onTerminal,
      onError,
    })

    await tracker.connect(123)

    expect(fetchMock).toHaveBeenCalledTimes(1)
    const [url, init] = fetchMock.mock.calls[0]
    expect(url).toBe('/api/ai/agent-runs/123/events')
    expect(init.method).toBe('GET')
    expect(init.headers).toEqual({
      Accept: 'text/event-stream',
      Authorization: 'Bearer test-jwt-token',
    })
    expect(init.signal).toBeInstanceOf(AbortSignal)

    expect(tracker.connected.value).toBe(false)
    expect(tracker.fallbackActive.value).toBe(false)
    expect(tracker.stage.value).toBe(AGENT_PROGRESS_STAGE.COMPLETED)
    expect(tracker.progressLabel.value).toBe('分析已完成')
    expect(tracker.lastSeq.value).toBe(9)
    expect(tracker.events.value.map((e) => ({ seq: e.seq, stage: e.stage, label: e.label }))).toEqual([
      { seq: 1, stage: 'ACCEPTED', label: '已受理本次分析请求' },
      { seq: 2, stage: 'ANALYZING', label: '正在整理练习与错题记录' },
      { seq: 5, stage: 'GENERATING', label: '正在生成简洁建议' },
      { seq: 9, stage: 'COMPLETED', label: '分析已完成' },
    ])
    expect(onTerminal).toHaveBeenCalledTimes(1)
    expect(onTerminal.mock.calls[0][0]).toMatchObject({
      event: 'run.completed',
      stage: 'COMPLETED',
      seq: 9,
    })
    expect(onError).not.toHaveBeenCalled()
  })

  it('sanitizes unsafe English node names and falls back to plain Chinese stage labels', async () => {
    const streamFn = vi.fn(async (_runId, { onEvent }) => {
      onEvent({
        event: 'run.accepted',
        data: { runId: 55, label: 'coach_teaching_graph', seq: 1 },
      })
      onEvent({
        event: 'node.started',
        data: { runId: 55, node: 'coach_roster_expert', label: 'coach_roster_expert', seq: 2 },
      })
      onEvent({
        event: 'node.completed',
        data: { runId: 55, node: 'coach_roster_expert', status: 'SUCCEEDED', seq: 3 },
      })
      onEvent({
        event: 'node.started',
        data: { runId: 55, node: 'study_plan_author', label: 'Executing studyPlanAuthor', seq: 4 },
      })
      onEvent({
        event: 'run.failed',
        data: { runId: 55, status: 'FAILED', message: 'NullPointerException in coach_roster_expert', seq: 5 },
      })
    })

    const onTerminal = vi.fn()
    const tracker = useAgentRunEvents({ streamFn, onTerminal })
    await tracker.connect(55)

    expect(tracker.stage.value).toBe('FAILED')
    expect(tracker.events.value).toHaveLength(5)
    for (const item of tracker.events.value) {
      expect(item.label).not.toMatch(/coach_roster_expert|study_plan_author|studyPlanAuthor|coach_teaching_graph|NullPointerException/i)
      expect(item.label).toMatch(/[\u4e00-\u9fff]/)
    }
    expect(tracker.events.value[0]).toMatchObject({ stage: 'ACCEPTED', label: '已受理，正在准备分析' })
    expect(tracker.events.value[1]).toMatchObject({ stage: 'ANALYZING', label: '正在整理数据与事实' })
    expect(tracker.events.value[3]).toMatchObject({ stage: 'GENERATING', label: '正在生成简洁建议' })
    expect(tracker.events.value[4]).toMatchObject({ stage: 'FAILED', label: '分析未能完成' })
    expect(onTerminal).toHaveBeenCalledTimes(1)
  })

  it('sets fallbackActive on HTTP 503 or network error without throwing or failing the run', async () => {
    globalThis.fetch = vi.fn().mockResolvedValue({
      ok: false,
      status: 503,
      json: async () => ({ message: 'SSE 通道暂时不可用' }),
    })

    const onError = vi.fn()
    const onTerminal = vi.fn()
    const tracker = useAgentRunEvents({
      streamFn: streamAgentRunEvents,
      onError,
      onTerminal,
    })

    await expect(tracker.connect(77)).resolves.toBeUndefined()

    expect(tracker.connected.value).toBe(false)
    expect(tracker.fallbackActive.value).toBe(true)
    expect(tracker.stage.value).toBe('IDLE')
    expect(onTerminal).not.toHaveBeenCalled()
    expect(onError).toHaveBeenCalledTimes(1)
    expect(onError.mock.calls[0][0]).toMatchObject({
      httpStatus: 503,
      message: 'SSE 通道暂时不可用',
    })
  })

  it('activates fallback when stream drops before a terminal event', async () => {
    const controlled = controlledSseResponse()
    globalThis.fetch = vi.fn().mockResolvedValue(controlled.response)

    const onError = vi.fn()
    const tracker = useAgentRunEvents({
      streamFn: streamAgentRunEvents,
      onError,
    })

    const connecting = tracker.connect(88)
    await controlled.ready

    expect(tracker.connected.value).toBe(true)
    controlled.push('event: run.accepted\ndata: {"runId":88,"label":"已受理本次分析请求","seq":1}\n\n')
    controlled.push('event: heartbeat\ndata: {"ts":1765620002000}\n\n')

    await vi.waitFor(() => {
      expect(tracker.progressLabel.value).toBe('已受理本次分析请求')
    })

    // Stream disconnects abruptly without run.completed/run.failed
    controlled.fail(new Error('network reset'))
    await connecting

    expect(tracker.connected.value).toBe(false)
    expect(tracker.fallbackActive.value).toBe(true)
    expect(tracker.progressLabel.value).toBe('已受理本次分析请求')
    expect(onError).toHaveBeenCalledTimes(1)
  })

  it('captures deterministic dashboardPreview from dashboard.preview SSE event and clears it on reset()', async () => {
    const controlled = controlledSseResponse()
    globalThis.fetch = vi.fn().mockResolvedValue(controlled.response)

    const tracker = useAgentRunEvents({ streamFn: streamAgentRunEvents })
    const connecting = tracker.connect(91)
    await controlled.ready

    controlled.push(
      'event: dashboard.preview\ndata: {"runId":91,"stage":"GENERATING_REPORT","label":"正在生成驾校运营概览","seq":2,"dashboardPreview":{"statusBadge":{"level":"GOOD","label":"运行稳定","headline":"实时数据已就绪"},"metricCards":[{"key":"m1","label":"报名总数","value":"80","unit":"条"}]}}\n\n',
    )

    await vi.waitFor(() => {
      expect(tracker.dashboardPreview.value?.metricCards?.[0]?.value).toBe('80')
    })

    controlled.push('event: run.completed\ndata: {"runId":91,"status":"SUCCEEDED","label":"分析已完成","seq":3}\n\n')
    controlled.close()
    await connecting

    tracker.reset()
    expect(tracker.dashboardPreview.value).toBeNull()
  })

  it('aborts the AbortSignal on disconnect(), reset(), and scope unmount without flagging fallback', async () => {
    let capturedSignal = null
    const streamFn = vi.fn((_runId, { signal }) => {
      capturedSignal = signal
      return new Promise((_resolve, reject) => {
        signal.addEventListener('abort', () => {
          const err = new Error('The operation was aborted')
          err.name = 'AbortError'
          reject(err)
        })
      })
    })

    const onError = vi.fn()
    const scope = effectScope()
    let tracker
    scope.run(() => {
      tracker = useAgentRunEvents({ streamFn, onError })
    })

    const firstConn = tracker.connect(99)
    expect(tracker.connected.value).toBe(true)
    expect(capturedSignal.aborted).toBe(false)

    tracker.disconnect()
    await firstConn
    expect(capturedSignal.aborted).toBe(true)
    expect(tracker.connected.value).toBe(false)
    expect(tracker.fallbackActive.value).toBe(false)
    expect(onError).not.toHaveBeenCalled()

    // Reconnect and unmount scope -> must abort immediately
    const secondConn = tracker.connect(100)
    const secondSignal = capturedSignal
    expect(secondSignal.aborted).toBe(false)

    scope.stop()
    await secondConn
    expect(secondSignal.aborted).toBe(true)
    expect(tracker.connected.value).toBe(false)
    expect(tracker.fallbackActive.value).toBe(false)
    expect(onError).not.toHaveBeenCalled()
  })

  it('keeps state readonly and clears everything on reset()', async () => {
    const warn = vi.spyOn(console, 'warn').mockImplementation(() => {})
    const streamFn = vi.fn(async (_runId, { onEvent }) => {
      onEvent({
        event: 'stage.progress',
        data: { runId: 101, stage: 'COLLECTING_FACTS', label: '正在整理数据', seq: 1 },
      })
      onEvent({
        event: 'run.completed',
        data: { runId: 101, status: 'SUCCEEDED', seq: 2 },
      })
    })

    const tracker = useAgentRunEvents({ streamFn })
    await tracker.connect(101)

    tracker.stage.value = 'IDLE'
    tracker.progressLabel.value = 'tampered'
    expect(tracker.stage.value).toBe('COMPLETED')
    expect(tracker.progressLabel.value).toBe('分析已完成')

    tracker.reset()
    expect(tracker.stage.value).toBe('IDLE')
    expect(tracker.progressLabel.value).toBe('')
    expect(tracker.events.value).toEqual([])
    expect(tracker.lastSeq.value).toBe(0)
    expect(tracker.connected.value).toBe(false)
    expect(tracker.fallbackActive.value).toBe(false)
    warn.mockRestore()
  })
})

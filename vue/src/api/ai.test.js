import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  delete: vi.fn(),
  get: vi.fn(),
  post: vi.fn(),
  put: vi.fn(),
}))

const userStoreMock = vi.hoisted(() => ({
  token: 'jwt-abc-123',
}))

vi.mock('./request', () => ({ default: mocks }))
vi.mock('@/stores/user', () => ({ useUserStore: () => userStoreMock }))

import { deleteAgentRun, streamAgentRunEvents } from './ai'

function sseResponse(chunks, { ok = true, status = 200 } = {}) {
  const encoder = new TextEncoder()
  return {
    ok,
    status,
    body: new ReadableStream({
      start(controller) {
        chunks.forEach((chunk) => controller.enqueue(encoder.encode(chunk)))
        controller.close()
      },
    }),
  }
}

describe('agent run history API wrappers', () => {
  // 组件测试都把 deleteAgentRun 整只 mock 掉了，所以"用的是哪个 HTTP 动词"只有这里能证明：
  // 一旦退回 post/put，685 条组件用例全绿，线上却会以 405 收场。
  it('deletes a run through the DELETE verb and its own path', () => {
    deleteAgentRun(91)

    expect(mocks.delete).toHaveBeenCalledWith('/ai/agent-runs/91')
    expect(mocks.post).not.toHaveBeenCalled()
    expect(mocks.put).not.toHaveBeenCalled()
    expect(mocks.get).not.toHaveBeenCalled()
  })
})

describe('streamAgentRunEvents', () => {
  const originalFetch = globalThis.fetch

  beforeEach(() => {
    userStoreMock.token = 'jwt-abc-123'
  })

  afterEach(() => {
    globalThis.fetch = originalFetch
    vi.restoreAllMocks()
  })

  it('streams GET /api/ai/agent-runs/{runId}/events with Bearer header, Accept SSE and signal', async () => {
    const controller = new AbortController()
    const fetchMock = vi.fn().mockResolvedValue(
      sseResponse([
        'event: run.accepted\ndata: {"runId":42,"label":"已受理本次分析请求","stage":"ACCEPTED","seq":1}\n\n',
        'event: heartbeat\ndata: {"ts":1765620001000}\n\n',
        'event: run.completed\ndata: {"runId":42,"status":"SUCCEEDED","degraded":false,"seq":2}\n\n',
      ]),
    )
    globalThis.fetch = fetchMock

    const received = []
    const terminal = await streamAgentRunEvents(42, {
      onEvent: (event) => received.push(event),
      signal: controller.signal,
    })

    expect(fetchMock).toHaveBeenCalledWith('/api/ai/agent-runs/42/events', {
      method: 'GET',
      headers: {
        Accept: 'text/event-stream',
        Authorization: 'Bearer jwt-abc-123',
      },
      signal: controller.signal,
    })
    expect(received.map((e) => e.event)).toEqual(['run.accepted', 'heartbeat', 'run.completed'])
    expect(terminal).toEqual({ runId: 42, status: 'SUCCEEDED', degraded: false, seq: 2 })
  })

  it('omits Authorization header when token is empty and resolves on run.failed terminal', async () => {
    userStoreMock.token = ''
    const fetchMock = vi.fn().mockResolvedValue(
      sseResponse([
        'event: run.failed\ndata: {"runId":43,"status":"FAILED","message":"分析失败","seq":1}\n\n',
      ]),
    )
    globalThis.fetch = fetchMock

    const terminal = await streamAgentRunEvents(43, { onEvent: vi.fn() })

    expect(fetchMock).toHaveBeenCalledWith('/api/ai/agent-runs/43/events', {
      method: 'GET',
      headers: {
        Accept: 'text/event-stream',
      },
      signal: undefined,
    })
    expect(terminal).toEqual({ runId: 43, status: 'FAILED', message: '分析失败', seq: 1 })
  })

  it('throws an error preserving httpStatus when the SSE endpoint returns non-OK', async () => {
    globalThis.fetch = vi.fn().mockResolvedValue({
      ok: false,
      status: 503,
      json: async () => ({ message: '流式进度未开启' }),
    })

    await expect(streamAgentRunEvents(44)).rejects.toMatchObject({
      message: '流式进度未开启',
      httpStatus: 503,
    })

    globalThis.fetch = vi.fn().mockResolvedValue({
      ok: false,
      status: 403,
      json: async () => {
        throw new Error('non-json')
      },
    })

    await expect(streamAgentRunEvents(44)).rejects.toMatchObject({
      httpStatus: 403,
    })
  })
})

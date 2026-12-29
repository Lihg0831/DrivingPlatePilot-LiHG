import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  delete: vi.fn(),
  get: vi.fn(),
  post: vi.fn(),
  put: vi.fn(),
}))

const userStoreMock = vi.hoisted(() => ({
  token: 'jwt-abc-123',
  refreshToken: '',
  clearAuth: vi.fn(),
}))

const ensureFreshAccessTokenMock = vi.hoisted(() => vi.fn())

vi.mock('./request', () => ({ default: mocks }))
vi.mock('@/stores/user', () => ({ useUserStore: () => userStoreMock }))
vi.mock('@/api/authSession', () => ({ ensureFreshAccessToken: ensureFreshAccessTokenMock }))

import {
  deleteAgentRun,
  fetchExamResultReview,
  streamAgentRunEvents,
  streamExamQuestionTutor,
} from './ai'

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
    userStoreMock.refreshToken = ''
    ensureFreshAccessTokenMock.mockReset()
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

  it('refreshes expired JWT via ensureFreshAccessToken before opening SSE connection when refreshToken exists', async () => {
    const encode = (obj) => Buffer.from(JSON.stringify(obj), 'utf8')
      .toString('base64')
      .replace(/\+/g, '-')
      .replace(/\//g, '_')
      .replace(/=+$/g, '')
    userStoreMock.token = `${encode({ alg: 'HS256', typ: 'JWT' })}.${encode({ sub: '1', exp: 1 })}.sig`
    userStoreMock.refreshToken = 'rt-sse-1'
    ensureFreshAccessTokenMock.mockResolvedValueOnce('jwt-refreshed-sse')

    const fetchMock = vi.fn().mockResolvedValue(
      sseResponse(['event: run.completed\ndata: {"runId":55,"status":"SUCCEEDED","seq":1}\n\n']),
    )
    globalThis.fetch = fetchMock

    await streamAgentRunEvents(55, { onEvent: vi.fn() })

    expect(ensureFreshAccessTokenMock).toHaveBeenCalledTimes(1)
    expect(fetchMock).toHaveBeenCalledWith('/api/ai/agent-runs/55/events', expect.objectContaining({
      headers: expect.objectContaining({ Authorization: 'Bearer jwt-refreshed-sse' }),
    }))
  })
})

describe('exam tutor & exam review API wrappers', () => {
  const originalFetch = globalThis.fetch

  beforeEach(() => {
    vi.clearAllMocks()
    userStoreMock.token = 'jwt-coach-token'
  })

  afterEach(() => {
    globalThis.fetch = originalFetch
    vi.restoreAllMocks()
  })

  it('streamExamQuestionTutor omits Authorization when guest=true even if user store has a token and terminates on done', async () => {
    const controller = new AbortController()
    const fetchMock = vi.fn().mockResolvedValue(
      sseResponse([
        'event: meta\ndata: {"questionId":10,"cacheHit":false}\n\n',
        'event: delta\ndata: {"content":"讲解正文"}\n\n',
        'event: done\ndata: {"cached":false,"degraded":false,"remainingFollowUps":3}\n\n',
      ]),
    )
    globalThis.fetch = fetchMock

    const received = []
    const terminal = await streamExamQuestionTutor(
      { questionId: 10, sourceContext: 'PRACTICE_FEEDBACK', sessionId: 'guest-s1', userAnswer: 'B' },
      { guest: true, onEvent: (ev) => received.push(ev), signal: controller.signal },
    )

    expect(fetchMock).toHaveBeenCalledWith('/api/ai/exam-tutor/public/stream', {
      method: 'POST',
      headers: {
        Accept: 'text/event-stream',
        'Content-Type': 'application/json',
      },
      body: JSON.stringify({ questionId: 10, sourceContext: 'PRACTICE_FEEDBACK', sessionId: 'guest-s1', userAnswer: 'B' }),
      signal: controller.signal,
    })
    expect(fetchMock.mock.calls[0][1].headers.Authorization).toBeUndefined()
    expect(received.map((e) => e.event)).toEqual(['meta', 'delta', 'done'])
    expect(terminal).toEqual({ cached: false, degraded: false, remainingFollowUps: 3 })
  })

  it('streamExamQuestionTutor sends Bearer token to student endpoint when guest=false', async () => {
    userStoreMock.token = 'jwt-student-token'
    const fetchMock = vi.fn().mockResolvedValue(
      sseResponse([
        'event: done\ndata: {"cached":true,"degraded":false,"remainingFollowUps":3}\n\n',
      ]),
    )
    globalThis.fetch = fetchMock

    const terminal = await streamExamQuestionTutor(
      { questionId: 10, sourceContext: 'WRONG_BOOK', userAnswer: '' },
      { guest: false, onEvent: vi.fn() },
    )

    expect(fetchMock).toHaveBeenCalledWith('/api/ai/exam-tutor/stream', {
      method: 'POST',
      headers: {
        Accept: 'text/event-stream',
        'Content-Type': 'application/json',
        Authorization: 'Bearer jwt-student-token',
      },
      body: JSON.stringify({ questionId: 10, sourceContext: 'WRONG_BOOK', userAnswer: '' }),
      signal: undefined,
    })
    expect(terminal).toEqual({ cached: true, degraded: false, remainingFollowUps: 3 })
  })

  it('fetchExamResultReview routes to public endpoint with skipAuth when guest=true and student endpoint when guest=false', () => {
    const controller = new AbortController()
    const guestPayload = { sessionId: 'guest-s1', durationSec: 120, wrongQuestionIds: [1, 2] }
    fetchExamResultReview(guestPayload, { guest: true, signal: controller.signal })

    expect(mocks.post).toHaveBeenCalledWith(
      '/ai/exam-review/public',
      guestPayload,
      expect.objectContaining({ skipAuth: true, signal: controller.signal }),
    )

    mocks.post.mockClear()
    const studentPayload = { examId: 88 }
    fetchExamResultReview(studentPayload, { guest: false, signal: controller.signal })

    expect(mocks.post).toHaveBeenCalledWith(
      '/ai/exam-review',
      studentPayload,
      expect.objectContaining({ signal: controller.signal }),
    )
    expect(mocks.post.mock.calls[0][2].skipAuth).toBeUndefined()
  })
})

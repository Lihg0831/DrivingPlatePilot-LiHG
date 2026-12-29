import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const storeMock = vi.hoisted(() => ({ token: 'test-token', refreshToken: '', clearAuth: vi.fn() }))
const ensureFreshAccessTokenMock = vi.hoisted(() => vi.fn())

vi.mock('@/api/request', () => ({
  default: { get: vi.fn(), post: vi.fn(), put: vi.fn() },
}))
vi.mock('@/stores/user', () => ({ useUserStore: () => storeMock }))
vi.mock('@/api/authSession', () => ({ ensureFreshAccessToken: ensureFreshAccessTokenMock }))

import { streamAlerts } from './alerts'

describe('api/alerts streamAlerts', () => {
  const originalFetch = globalThis.fetch

  beforeEach(() => {
    vi.clearAllMocks()
    storeMock.token = 'test-token'
    storeMock.refreshToken = ''
  })

  afterEach(() => {
    globalThis.fetch = originalFetch
  })

  it('rejects Spring Security HTTP 200 JSON 401 envelope with httpStatus 401 so SSE stops reconnecting', async () => {
    globalThis.fetch = vi.fn().mockResolvedValue({
      ok: true,
      status: 200,
      headers: {
        get: (name) => (String(name).toLowerCase() === 'content-type' ? 'application/json;charset=UTF-8' : null),
      },
      json: async () => ({ code: 401, message: '未登录或令牌无效', data: null }),
    })

    await expect(streamAlerts({})).rejects.toMatchObject({
      message: '未登录或令牌无效',
      httpStatus: 401,
    })
  })

  it('refreshes expired JWT via ensureFreshAccessToken before connecting alerts SSE when refreshToken exists', async () => {
    const encode = (obj) => Buffer.from(JSON.stringify(obj), 'utf8')
      .toString('base64')
      .replace(/\+/g, '-')
      .replace(/\//g, '_')
      .replace(/=+$/g, '')
    storeMock.token = `${encode({ alg: 'HS256', typ: 'JWT' })}.${encode({ sub: '1', exp: 1 })}.sig`
    storeMock.refreshToken = 'rt-alerts-1'
    ensureFreshAccessTokenMock.mockResolvedValueOnce('jwt-fresh-alerts')

    const fetchMock = vi.fn().mockResolvedValue({
      ok: false,
      status: 503,
    })
    globalThis.fetch = fetchMock

    await expect(streamAlerts({})).rejects.toMatchObject({ httpStatus: 503 })
    expect(ensureFreshAccessTokenMock).toHaveBeenCalledTimes(1)
    expect(fetchMock).toHaveBeenCalledWith('/api/alerts/stream', expect.objectContaining({
      headers: expect.objectContaining({ Authorization: 'Bearer jwt-fresh-alerts' }),
    }))
  })
})

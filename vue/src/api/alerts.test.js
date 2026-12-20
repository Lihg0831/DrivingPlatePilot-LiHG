import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const storeMock = vi.hoisted(() => ({ token: 'test-token' }))

vi.mock('@/api/request', () => ({
  default: { get: vi.fn(), post: vi.fn(), put: vi.fn() },
}))
vi.mock('@/stores/user', () => ({ useUserStore: () => storeMock }))

import { streamAlerts } from './alerts'

describe('api/alerts streamAlerts', () => {
  const originalFetch = globalThis.fetch

  beforeEach(() => {
    vi.clearAllMocks()
    storeMock.token = 'test-token'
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
})

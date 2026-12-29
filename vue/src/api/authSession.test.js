import { beforeEach, describe, expect, it, vi } from 'vitest'

const axiosPostMock = vi.hoisted(() => vi.fn())
const axiosCreateMock = vi.hoisted(() => vi.fn(() => ({ post: axiosPostMock })))

const storeMock = vi.hoisted(() => ({
  token: '',
  refreshToken: '',
  user: null,
  setAuth: vi.fn((token, user, refreshToken) => {
    storeMock.token = token || ''
    if (user !== undefined) storeMock.user = user
    if (refreshToken !== undefined) storeMock.refreshToken = refreshToken || ''
  }),
  clearAuth: vi.fn(() => {
    storeMock.token = ''
    storeMock.refreshToken = ''
    storeMock.user = null
  }),
}))

vi.mock('axios', () => ({
  default: {
    create: axiosCreateMock,
  },
}))

vi.mock('@/stores/user', () => ({
  useUserStore: () => storeMock,
}))

import {
  ensureFreshAccessToken,
  refreshAccessTokenSingleFlight,
  resetAuthSessionState,
} from './authSession'

function makeJwt(payload) {
  const encode = (obj) => Buffer.from(JSON.stringify(obj), 'utf8')
    .toString('base64')
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/g, '')
  return `${encode({ alg: 'HS256', typ: 'JWT' })}.${encode(payload)}.sig`
}

describe('api/authSession single-flight refresh', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    resetAuthSessionState()
    storeMock.token = ''
    storeMock.refreshToken = ''
    storeMock.user = null
  })

  it('returns existing unexpired token without calling /auth/refresh', async () => {
    const validJwt = makeJwt({ sub: '1', exp: Math.floor(Date.now() / 1000) + 3600 })
    storeMock.token = validJwt
    storeMock.refreshToken = 'rt-valid'

    const token = await ensureFreshAccessToken()

    expect(token).toBe(validJwt)
    expect(axiosPostMock).not.toHaveBeenCalled()
  })

  it('deduplicates 5 concurrent ensureFreshAccessToken calls into a single POST /auth/refresh request', async () => {
    const expiredJwt = makeJwt({ sub: '1', exp: Math.floor(Date.now() / 1000) - 60 })
    const freshJwt = makeJwt({ sub: '1', exp: Math.floor(Date.now() / 1000) + 7200 })
    storeMock.token = expiredJwt
    storeMock.refreshToken = 'rt-old-1'

    let resolvePost
    axiosPostMock.mockReturnValueOnce(new Promise((resolve) => {
      resolvePost = resolve
    }))

    const calls = Array.from({ length: 5 }, () => ensureFreshAccessToken())
    expect(axiosPostMock).toHaveBeenCalledTimes(1)
    expect(axiosPostMock).toHaveBeenCalledWith('/auth/refresh', { refreshToken: 'rt-old-1' })

    resolvePost({
      status: 200,
      data: {
        code: 0,
        message: 'ok',
        data: {
          token: freshJwt,
          refreshToken: 'rt-new-2',
          user: { id: 1, username: 'stu1', roleCode: 'STUDENT' },
        },
      },
    })

    const results = await Promise.all(calls)
    expect(results).toEqual([freshJwt, freshJwt, freshJwt, freshJwt, freshJwt])
    expect(storeMock.setAuth).toHaveBeenCalledTimes(1)
    expect(storeMock.setAuth).toHaveBeenCalledWith(
      freshJwt,
      { id: 1, username: 'stu1', roleCode: 'STUDENT' },
      'rt-new-2',
    )
    expect(storeMock.token).toBe(freshJwt)
    expect(storeMock.refreshToken).toBe('rt-new-2')
  })

  it('refreshes silently on cold start when access token is missing but refreshToken exists', async () => {
    const freshJwt = makeJwt({ sub: '9', exp: Math.floor(Date.now() / 1000) + 7200 })
    storeMock.token = ''
    storeMock.refreshToken = 'rt-cold-start'
    axiosPostMock.mockResolvedValueOnce({
      status: 200,
      data: {
        code: 0,
        data: {
          token: freshJwt,
          refreshToken: 'rt-rotated',
          user: { id: 9, roleCode: 'ADMIN' },
        },
      },
    })

    const token = await ensureFreshAccessToken()

    expect(token).toBe(freshJwt)
    expect(storeMock.token).toBe(freshJwt)
    expect(storeMock.refreshToken).toBe('rt-rotated')
  })

  it('clears dual tokens when /auth/refresh returns non-zero envelope or rejects', async () => {
    storeMock.token = makeJwt({ sub: '1', exp: 1 })
    storeMock.refreshToken = 'rt-revoked'
    axiosPostMock.mockResolvedValueOnce({
      status: 200,
      data: { code: 401, message: '登录会话已失效', data: null },
    })

    const token = await ensureFreshAccessToken()

    expect(token).toBe('')
    expect(storeMock.clearAuth).toHaveBeenCalledTimes(1)
    expect(storeMock.token).toBe('')
    expect(storeMock.refreshToken).toBe('')

    storeMock.refreshToken = 'rt-net-err'
    axiosPostMock.mockRejectedValueOnce(new Error('Network Error'))
    await expect(refreshAccessTokenSingleFlight()).rejects.toThrow('Network Error')
    expect(storeMock.clearAuth).toHaveBeenCalledTimes(2)
  })

  it('clears expired token without calling /auth/refresh when no refreshToken is stored', async () => {
    storeMock.token = makeJwt({ sub: '1', exp: 1 })
    storeMock.refreshToken = ''

    const token = await ensureFreshAccessToken()

    expect(token).toBe('')
    expect(axiosPostMock).not.toHaveBeenCalled()
    expect(storeMock.clearAuth).toHaveBeenCalledTimes(1)
  })
})

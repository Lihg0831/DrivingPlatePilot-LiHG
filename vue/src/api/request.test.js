import { beforeEach, describe, expect, it, vi } from 'vitest'

const axiosBridge = vi.hoisted(() => {
  const requestHandlers = []
  const responseHandlers = []
  const instance = {
    interceptors: {
      request: { use: (fn) => requestHandlers.push(fn) },
      response: { use: (fulfilled, rejected) => responseHandlers.push({ fulfilled, rejected }) },
    },
    get: vi.fn(),
    post: vi.fn(),
    put: vi.fn(),
    delete: vi.fn(),
    request: vi.fn(),
    defaults: { headers: {} },
  }
  return { instance, requestHandlers, responseHandlers }
})

const messageMock = vi.hoisted(() => ({
  error: vi.fn(),
}))

const storeMock = vi.hoisted(() => ({
  token: 'test-token',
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

const routerMock = vi.hoisted(() => ({
  currentRoute: { value: { name: 'Dashboard' } },
  push: vi.fn(),
}))

vi.mock('axios', () => ({
  default: {
    create: () => axiosBridge.instance,
    isCancel: (err) => Boolean(err && (err.code === 'ERR_CANCELED' || err.name === 'CanceledError')),
  },
}))
vi.mock('element-plus', () => ({ ElMessage: messageMock }))
vi.mock('@/stores/user', () => ({ useUserStore: () => storeMock }))
vi.mock('@/router', () => ({ default: routerMock }))

import { envelopeError, isHandledApiError } from './request'

function responseInterceptor() {
  return axiosBridge.responseHandlers[0]
}

function requestInterceptor() {
  return axiosBridge.requestHandlers[0]
}

describe('api/request hardening', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    storeMock.token = 'test-token'
    storeMock.refreshToken = ''
    storeMock.user = null
    routerMock.currentRoute = { value: { name: 'Dashboard' } }
  })

  it('injects Authorization Bearer token when user store has token', () => {
    const config = requestInterceptor()({ headers: {} })
    expect(config.headers.Authorization).toBe('Bearer test-token')
  })

  it('marks non-zero envelope errors as interceptor-handled and calls ElMessage.error once', async () => {
    const { fulfilled } = responseInterceptor()

    let caught
    try {
      await fulfilled({
        status: 200,
        config: {},
        data: { code: 500, message: '业务异常' },
      })
    } catch (err) {
      caught = err
    }

    expect(caught).toBeInstanceOf(Error)
    expect(caught.message).toBe('业务异常')
    expect(caught.code).toBe(500)
    expect(caught.httpStatus).toBe(200)
    expect(caught.__handledByInterceptor).toBe(true)
    expect(isHandledApiError(caught)).toBe(true)
    expect(messageMock.error).toHaveBeenCalledTimes(1)
    expect(messageMock.error).toHaveBeenCalledWith('业务异常')
  })

  it('suppresses ElMessage.error and leaves isHandledApiError false when silentError is true', async () => {
    const { fulfilled, rejected } = responseInterceptor()

    let envErr
    try {
      await fulfilled({
        status: 200,
        config: { silentError: true },
        data: { code: 400, message: '静默校验失败' },
      })
    } catch (err) {
      envErr = err
    }

    expect(envErr.code).toBe(400)
    expect(envErr.__handledByInterceptor).not.toBe(true)
    expect(isHandledApiError(envErr)).toBe(false)

    const httpErr = Object.assign(new Error('Request failed with status code 500'), {
      config: { silentError: true },
      response: { status: 500, data: {} },
    })

    let rejectedErr
    try {
      await rejected(httpErr)
    } catch (err) {
      rejectedErr = err
    }

    expect(rejectedErr).toBe(httpErr)
    expect(rejectedErr.httpStatus).toBe(500)
    expect(rejectedErr.__handledByInterceptor).not.toBe(true)
    expect(isHandledApiError(rejectedErr)).toBe(false)
    expect(messageMock.error).not.toHaveBeenCalled()
  })

  it('clears auth, redirects to Login, and toasts Chinese copy on HTTP 401 transport error', async () => {
    const { rejected } = responseInterceptor()
    const err = Object.assign(new Error('Request failed with status code 401'), {
      config: {},
      response: { status: 401, data: {} },
    })

    let caught
    try {
      await rejected(err)
    } catch (e) {
      caught = e
    }

    expect(caught).toBe(err)
    expect(caught.httpStatus).toBe(401)
    expect(caught.__handledByInterceptor).toBe(true)
    expect(isHandledApiError(caught)).toBe(true)
    expect(storeMock.clearAuth).toHaveBeenCalledTimes(1)
    expect(routerMock.push).toHaveBeenCalledWith({ name: 'Login' })
    expect(messageMock.error).toHaveBeenCalledTimes(1)
    expect(messageMock.error.mock.calls[0][0]).toMatch(/[\u4e00-\u9fa5]/)
  })

  it('still clears auth and redirects on HTTP 401 when silentError is true without toasting', async () => {
    const { rejected } = responseInterceptor()
    const err = Object.assign(new Error('Request failed with status code 401'), {
      config: { silentError: true },
      response: { status: 401, data: {} },
    })

    let caught
    try {
      await rejected(err)
    } catch (e) {
      caught = e
    }

    expect(caught).toBe(err)
    expect(caught.httpStatus).toBe(401)
    expect(isHandledApiError(caught)).toBe(false)
    expect(storeMock.clearAuth).toHaveBeenCalledTimes(1)
    expect(routerMock.push).toHaveBeenCalledWith({ name: 'Login' })
    expect(messageMock.error).not.toHaveBeenCalled()
  })

  it('maps HTTP 500 transport error to Chinese copy instead of raw English axios text', async () => {
    const { rejected } = responseInterceptor()
    const err = Object.assign(new Error('Request failed with status code 500'), {
      config: {},
      response: { status: 500, data: {} },
    })

    let caught
    try {
      await rejected(err)
    } catch (e) {
      caught = e
    }

    expect(caught).toBe(err)
    expect(caught.httpStatus).toBe(500)
    expect(caught.__handledByInterceptor).toBe(true)
    expect(isHandledApiError(caught)).toBe(true)
    expect(messageMock.error).toHaveBeenCalledTimes(1)
    expect(messageMock.error).toHaveBeenCalledWith('服务暂时不可用，请稍后重试')
  })

  it('maps HTTP 403 and 404 transport errors to Chinese copy', async () => {
    const { rejected } = responseInterceptor()

    const err403 = Object.assign(new Error('Request failed with status code 403'), {
      config: {},
      response: { status: 403, data: {} },
    })
    await expect(rejected(err403)).rejects.toBe(err403)
    expect(messageMock.error).toHaveBeenLastCalledWith('暂无权限执行此操作')

    const err404 = Object.assign(new Error('Request failed with status code 404'), {
      config: {},
      response: { status: 404, data: {} },
    })
    await expect(rejected(err404)).rejects.toBe(err404)
    expect(messageMock.error).toHaveBeenLastCalledWith('请求的资源不存在')
  })

  it('maps network timeout and offline errors to Chinese copy and ignores ERR_CANCELED silently', async () => {
    const { rejected } = responseInterceptor()

    const timeoutErr = Object.assign(new Error('timeout of 30000ms exceeded'), {
      code: 'ECONNABORTED',
      config: {},
    })
    await expect(rejected(timeoutErr)).rejects.toBe(timeoutErr)
    expect(isHandledApiError(timeoutErr)).toBe(true)
    expect(messageMock.error).toHaveBeenLastCalledWith('请求超时，请检查网络后重试')

    const networkErr = Object.assign(new Error('Network Error'), {
      code: 'ERR_NETWORK',
      config: {},
    })
    await expect(rejected(networkErr)).rejects.toBe(networkErr)
    expect(isHandledApiError(networkErr)).toBe(true)
    expect(networkErr.displayMessage).toBe('网络连接失败，请检查网络后重试')
    expect(messageMock.error).toHaveBeenLastCalledWith('网络连接失败，请检查网络后重试')

    messageMock.error.mockClear()
    const controller = new AbortController()
    controller.abort()
    const canceledErr = Object.assign(new Error('canceled'), {
      code: 'ERR_CANCELED',
      name: 'CanceledError',
      config: { signal: controller.signal },
    })
    await expect(rejected(canceledErr)).rejects.toBe(canceledErr)
    expect(isHandledApiError(canceledErr)).toBe(false)
    expect(messageMock.error).not.toHaveBeenCalled()
  })

  it('returns false from isHandledApiError for unhandled values', () => {
    expect(isHandledApiError(null)).toBe(false)
    expect(isHandledApiError(undefined)).toBe(false)
    expect(isHandledApiError(envelopeError(400, 'raw'))).toBe(false)
    expect(isHandledApiError(new Error('raw'))).toBe(false)
  })

  it('omits Authorization header for strictly public endpoints and skipAuth requests', () => {
    const publicUrls = [
      '/schools/public/list',
      '/schools/public/rankings',
      '/schools/public/12/detail',
      '/coaches/public/rankings',
      '/coaches/public/by-school',
      '/reviews/public/recent',
      '/auth/login',
      '/auth/register/student',
      '/auth/captcha',
      '/auth/refresh',
      '/auth/password/reset-code',
      '/auth/password/reset',
      '/ai/exam-tutor/public/stream',
      '/ai/exam-review/public',
    ]

    for (const url of publicUrls) {
      const config = requestInterceptor()({ url, headers: {} })
      expect(config.headers.Authorization).toBeUndefined()
    }

    // PUT /auth/password (authenticated password change) MUST still receive Authorization
    const changePwdCfg = requestInterceptor()({ url: '/auth/password', headers: {} })
    expect(changePwdCfg.headers.Authorization).toBe('Bearer test-token')

    const skipped = requestInterceptor()({ url: '/custom/open', skipAuth: true, headers: {} })
    expect(skipped.headers.Authorization).toBeUndefined()
  })

  it('clears an expired JWT and omits Authorization before dispatching the request', () => {
    const encode = (obj) => Buffer.from(JSON.stringify(obj), 'utf8')
      .toString('base64')
      .replace(/\+/g, '-')
      .replace(/\//g, '_')
      .replace(/=+$/g, '')
    storeMock.token = `${encode({ alg: 'HS256', typ: 'JWT' })}.${encode({ sub: '1', exp: 1 })}.sig`

    const config = requestInterceptor()({ url: '/auth/me', headers: {} })

    expect(config.headers.Authorization).toBeUndefined()
    expect(storeMock.clearAuth).toHaveBeenCalledTimes(1)
  })

  it('deduplicates concurrent 401 envelope responses to a single toast and single redirect', async () => {
    vi.useFakeTimers()
    try {
      vi.setSystemTime(new Date('2026-12-23T20:00:00Z'))
      const { fulfilled } = responseInterceptor()

      const results = await Promise.allSettled(
        Array.from({ length: 7 }, () =>
          fulfilled({
            status: 200,
            config: { url: '/auth/me' },
            data: { code: 401, message: '登录已过期，请重新登录' },
          }),
        ),
      )

      expect(results).toHaveLength(7)
      results.forEach((entry) => {
        expect(entry.status).toBe('rejected')
        expect(entry.reason.code).toBe(401)
        expect(isHandledApiError(entry.reason)).toBe(true)
      })
      expect(messageMock.error).toHaveBeenCalledTimes(1)
      expect(messageMock.error).toHaveBeenCalledWith('登录已过期，请重新登录')
      expect(routerMock.push).toHaveBeenCalledTimes(1)

      vi.advanceTimersByTime(3500)
      await expect(
        fulfilled({
          status: 200,
          config: { url: '/auth/me' },
          data: { code: 401, message: '登录已过期，请重新登录' },
        }),
      ).rejects.toThrow('登录已过期，请重新登录')
      expect(messageMock.error).toHaveBeenCalledTimes(2)
    } finally {
      vi.useRealTimers()
    }
  })

  it('deduplicates concurrent HTTP 401 transport errors to a single toast', async () => {
    vi.useFakeTimers()
    try {
      vi.setSystemTime(new Date('2026-12-23T20:05:00Z'))
      const { rejected } = responseInterceptor()

      const errors = Array.from({ length: 4 }, () =>
        Object.assign(new Error('Request failed with status code 401'), {
          config: { url: '/users' },
          response: { status: 401, data: { message: '登录已过期，请重新登录' } },
        }),
      )

      const settled = await Promise.allSettled(errors.map((err) => rejected(err)))
      settled.forEach((entry) => {
        expect(entry.status).toBe('rejected')
        expect(isHandledApiError(entry.reason)).toBe(true)
      })
      expect(messageMock.error).toHaveBeenCalledTimes(1)
      expect(routerMock.push).toHaveBeenCalledTimes(1)
    } finally {
      vi.useRealTimers()
    }
  })

  it('clears auth without redirecting to Login when skipUnauthorizedRedirect is true', async () => {
    routerMock.currentRoute = { value: { name: 'Home', meta: { public: true } } }
    const { fulfilled } = responseInterceptor()

    await expect(
      fulfilled({
        status: 200,
        config: { url: '/auth/me', silentError: true, skipUnauthorizedRedirect: true },
        data: { code: 401, message: '登录已过期，请重新登录' },
      }),
    ).rejects.toThrow('登录已过期，请重新登录')

    expect(storeMock.clearAuth).toHaveBeenCalledTimes(1)
    expect(routerMock.push).not.toHaveBeenCalled()
    expect(messageMock.error).not.toHaveBeenCalled()
  })

  it('does NOT trigger clearAuth or redirect to Login on business codes 4011 (captcha required) and 423 (locked)', async () => {
    const { fulfilled } = responseInterceptor()

    await expect(
      fulfilled({
        status: 200,
        config: { url: '/auth/login' },
        data: { code: 4011, message: '请输入图形验证码', data: null },
      }),
    ).rejects.toMatchObject({ code: 4011, message: '请输入图形验证码' })

    await expect(
      fulfilled({
        status: 200,
        config: { url: '/auth/login' },
        data: { code: 423, message: '登录失败次数过多，请 15 分钟后再试', data: null },
      }),
    ).rejects.toMatchObject({ code: 423 })

    expect(storeMock.clearAuth).not.toHaveBeenCalled()
    expect(routerMock.push).not.toHaveBeenCalled()
  })

  it('refreshes access token via single-flight when JWT expired + refreshToken present before request dispatch', async () => {
    const encode = (obj) => Buffer.from(JSON.stringify(obj), 'utf8')
      .toString('base64')
      .replace(/\+/g, '-')
      .replace(/\//g, '_')
      .replace(/=+$/g, '')
    const expiredJwt = `${encode({ alg: 'HS256', typ: 'JWT' })}.${encode({ sub: '1', exp: 1 })}.sig`
    const freshJwt = `${encode({ alg: 'HS256', typ: 'JWT' })}.${encode({ sub: '1', exp: Math.floor(Date.now() / 1000) + 7200 })}.sig`

    storeMock.token = expiredJwt
    storeMock.refreshToken = 'rt-valid-1'
    axiosBridge.instance.post.mockResolvedValueOnce({
      status: 200,
      data: {
        code: 0,
        data: { token: freshJwt, refreshToken: 'rt-rotated-2', user: { id: 1, roleCode: 'ADMIN' } },
      },
    })

    const nextConfig = await requestInterceptor()({ url: '/schools', headers: {} })
    expect(axiosBridge.instance.post).toHaveBeenCalledWith('/auth/refresh', { refreshToken: 'rt-valid-1' })
    expect(nextConfig.headers.Authorization).toBe(`Bearer ${freshJwt}`)
    expect(storeMock.clearAuth).not.toHaveBeenCalled()
  })

  it('refreshes and replays original request once on envelope 401 when refreshToken exists', async () => {
    const encode = (obj) => Buffer.from(JSON.stringify(obj), 'utf8')
      .toString('base64')
      .replace(/\+/g, '-')
      .replace(/\//g, '_')
      .replace(/=+$/g, '')
    const freshJwt = `${encode({ alg: 'HS256', typ: 'JWT' })}.${encode({ sub: '1', exp: Math.floor(Date.now() / 1000) + 7200 })}.sig`

    storeMock.token = 'stale-token'
    storeMock.refreshToken = 'rt-replay-1'
    axiosBridge.instance.post.mockResolvedValueOnce({
      status: 200,
      data: {
        code: 0,
        data: { token: freshJwt, refreshToken: 'rt-replay-2', user: { id: 1, roleCode: 'ADMIN' } },
      },
    })
    axiosBridge.instance.request.mockResolvedValueOnce({ records: [{ id: 1 }], total: 1 })

    const { fulfilled } = responseInterceptor()
    const result = await fulfilled({
      status: 200,
      config: { url: '/schools', method: 'get', headers: { Authorization: 'Bearer stale-token' } },
      data: { code: 401, message: '登录已过期', data: null },
    })

    expect(result).toEqual({ records: [{ id: 1 }], total: 1 })
    expect(axiosBridge.instance.request).toHaveBeenCalledWith(
      expect.objectContaining({
        url: '/schools',
        _retriedAfterRefresh: true,
        headers: expect.objectContaining({ Authorization: `Bearer ${freshJwt}` }),
      }),
    )
    expect(routerMock.push).not.toHaveBeenCalled()
  })

  it('treats /auth/sms/send as strictly public while injecting Authorization on /files/private/', () => {
    storeMock.token = 'valid-jwt'
    storeMock.refreshToken = 'rt-1'

    const smsCfg = requestInterceptor()({ url: '/auth/sms/send', headers: {} })
    expect(smsCfg.headers.Authorization).toBeUndefined()
    expect(axiosBridge.instance.post).not.toHaveBeenCalled()

    const fileCfg = requestInterceptor()({ url: '/files/private/9001?exp=1&sig=s', headers: {} })
    expect(fileCfg.headers.Authorization).toBe('Bearer valid-jwt')
  })
})

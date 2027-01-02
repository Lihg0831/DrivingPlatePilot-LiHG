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
  token: 'test-jwt',
  refreshToken: '',
  user: { id: 12, roleCode: 'STUDENT' },
  clearAuth: vi.fn(),
}))

const routerMock = vi.hoisted(() => ({
  currentRoute: { value: { name: 'BillingCenter' } },
  push: vi.fn(),
}))

vi.mock('axios', () => ({
  default: {
    create: () => axiosBridge.instance,
    isCancel: () => false,
  },
}))
vi.mock('element-plus', () => ({ ElMessage: messageMock }))
vi.mock('@/stores/user', () => ({ useUserStore: () => storeMock }))
vi.mock('@/router', () => ({ default: routerMock }))

import './request'

function requestInterceptor() {
  return axiosBridge.requestHandlers[0]
}

function responseInterceptor() {
  return axiosBridge.responseHandlers[0]
}

describe('api/request 40301 compliance consent event dispatch', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('dispatches ydt:compliance-consent-required with code and message on envelope 40301 without clearing auth', async () => {
    const { fulfilled } = responseInterceptor()
    const listener = vi.fn()
    window.addEventListener('ydt:compliance-consent-required', listener)

    try {
      await expect(
        fulfilled({
          status: 200,
          config: { url: '/billing/orders' },
          data: { code: 40301, message: '请先阅读并同意最新隐私政策与服务协议', data: null },
        }),
      ).rejects.toMatchObject({
        code: 40301,
        message: '请先阅读并同意最新隐私政策与服务协议',
      })

      expect(listener).toHaveBeenCalledTimes(1)
      const evt = listener.mock.calls[0][0]
      expect(evt.detail).toEqual({
        code: 40301,
        message: '请先阅读并同意最新隐私政策与服务协议',
      })
      expect(storeMock.clearAuth).not.toHaveBeenCalled()
      expect(routerMock.push).not.toHaveBeenCalled()
    } finally {
      window.removeEventListener('ydt:compliance-consent-required', listener)
    }
  })

  it('still dispatches ydt:compliance-consent-required even when silentError is true', async () => {
    const { fulfilled } = responseInterceptor()
    const listener = vi.fn()
    window.addEventListener('ydt:compliance-consent-required', listener)

    try {
      await expect(
        fulfilled({
          status: 200,
          config: { url: '/billing/orders', silentError: true },
          data: { code: 40301, message: '需要更新同意最新协议', data: null },
        }),
      ).rejects.toMatchObject({ code: 40301 })

      expect(listener).toHaveBeenCalledTimes(1)
      expect(messageMock.error).not.toHaveBeenCalled()
    } finally {
      window.removeEventListener('ydt:compliance-consent-required', listener)
    }
  })

  it('treats /auth/sms/send as strictly public and omits Authorization even without skipAuth', () => {
    storeMock.token = 'valid-or-stale-jwt'
    const cfg = requestInterceptor()({ url: '/auth/sms/send', headers: {} })
    expect(cfg.headers.Authorization).toBeUndefined()
    expect(storeMock.clearAuth).not.toHaveBeenCalled()
  })
})

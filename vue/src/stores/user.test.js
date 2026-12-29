import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const authApiMock = vi.hoisted(() => ({
  fetchMe: vi.fn(),
  logoutApi: vi.fn(),
}))

vi.mock('@/api/auth', () => authApiMock)

import { useUserStore } from './user'

function makeJwt(payload) {
  const encode = (obj) => Buffer.from(JSON.stringify(obj), 'utf8')
    .toString('base64')
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/g, '')
  return `${encode({ alg: 'HS256', typ: 'JWT' })}.${encode(payload)}.sig`
}

describe('stores/user JWT expiry hygiene', () => {
  beforeEach(() => {
    localStorage.clear()
    vi.clearAllMocks()
    setActivePinia(createPinia())
  })

  afterEach(() => {
    localStorage.clear()
  })

  it('purges an expired JWT from localStorage on store initialization', () => {
    const expired = makeJwt({ sub: '1', exp: Math.floor(Date.now() / 1000) - 10 })
    localStorage.setItem('ydt_token', expired)

    const store = useUserStore()

    expect(store.token).toBe('')
    expect(localStorage.getItem('ydt_token')).toBeNull()
  })

  it('keeps an unexpired JWT from localStorage on store initialization', () => {
    const valid = makeJwt({ sub: '1', exp: Math.floor(Date.now() / 1000) + 3600 })
    localStorage.setItem('ydt_token', valid)

    const store = useUserStore()

    expect(store.token).toBe(valid)
    expect(localStorage.getItem('ydt_token')).toBe(valid)
  })

  it('clears auth and rejects without calling fetchMe when token expired before loadProfile', async () => {
    const store = useUserStore()
    const expired = makeJwt({ sub: '1', exp: Math.floor(Date.now() / 1000) - 5 })
    store.token = expired
    localStorage.setItem('ydt_token', expired)

    await expect(store.loadProfile()).rejects.toThrow(/过期/)
    expect(authApiMock.fetchMe).not.toHaveBeenCalled()
    expect(store.token).toBe('')
    expect(localStorage.getItem('ydt_token')).toBeNull()
  })

  it('forwards request config to fetchMe', async () => {
    const valid = makeJwt({ sub: '1', exp: Math.floor(Date.now() / 1000) + 3600 })
    localStorage.setItem('ydt_token', valid)
    authApiMock.fetchMe.mockResolvedValue({ id: 1, roleCode: 'ADMIN' })
    const store = useUserStore()

    await store.loadProfile({ silentError: true, skipUnauthorizedRedirect: true })

    expect(authApiMock.fetchMe).toHaveBeenCalledWith({
      silentError: true,
      skipUnauthorizedRedirect: true,
    })
    expect(store.user).toEqual({ id: 1, roleCode: 'ADMIN' })
  })

  it('persists ydt_refresh_token via setAuth, clears dual tokens on clearAuth, and revokes on logout()', async () => {
    const valid = makeJwt({ sub: '7', exp: Math.floor(Date.now() / 1000) + 3600 })
    const store = useUserStore()

    store.setAuth(valid, { id: 7, roleCode: 'STUDENT' }, 'rt-7days-token')
    expect(store.token).toBe(valid)
    expect(store.refreshToken).toBe('rt-7days-token')
    expect(localStorage.getItem('ydt_token')).toBe(valid)
    expect(localStorage.getItem('ydt_refresh_token')).toBe('rt-7days-token')

    authApiMock.logoutApi.mockResolvedValueOnce(null)
    await store.logout()

    expect(authApiMock.logoutApi).toHaveBeenCalledWith('rt-7days-token')
    expect(store.token).toBe('')
    expect(store.refreshToken).toBe('')
    expect(store.user).toBeNull()
    expect(localStorage.getItem('ydt_token')).toBeNull()
    expect(localStorage.getItem('ydt_refresh_token')).toBeNull()
  })

  it('still clears local dual tokens when logoutApi rejects with a network error', async () => {
    const valid = makeJwt({ sub: '8', exp: Math.floor(Date.now() / 1000) + 3600 })
    const store = useUserStore()
    store.setAuth(valid, { id: 8, roleCode: 'COACH' }, 'rt-offline')
    authApiMock.logoutApi.mockRejectedValueOnce(new Error('Network Error'))

    await store.logout()

    expect(store.token).toBe('')
    expect(store.refreshToken).toBe('')
    expect(localStorage.getItem('ydt_token')).toBeNull()
    expect(localStorage.getItem('ydt_refresh_token')).toBeNull()
  })
})

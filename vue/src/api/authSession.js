import axios from 'axios'
import { useUserStore } from '@/stores/user'
import { isJwtExpired } from '@/utils/jwt'

let refreshClient = null
let inFlightRefresh = null

function getRefreshClient() {
  if (!refreshClient) {
    refreshClient = axios.create({
      baseURL: '/api',
      timeout: 15000,
    })
  }
  return refreshClient
}

export function resetAuthSessionState() {
  inFlightRefresh = null
  refreshClient = null
}

function unwrapRefreshPayload(response) {
  const body = response?.data
  if (body && typeof body === 'object' && 'code' in body) {
    if (body.code !== 0) {
      throw new Error(body.message || '登录状态已失效，请重新登录')
    }
    return body.data
  }
  if (body && typeof body === 'object' && body.token) {
    return body
  }
  if (response && typeof response === 'object' && response.token) {
    return response
  }
  return null
}

export async function refreshAccessTokenSingleFlight() {
  const store = useUserStore()
  const currentRefreshToken = store?.refreshToken || ''
  if (!currentRefreshToken) {
    return ''
  }
  if (inFlightRefresh) {
    return inFlightRefresh
  }
  inFlightRefresh = (async () => {
    try {
      const response = await getRefreshClient().post('/auth/refresh', {
        refreshToken: currentRefreshToken,
      })
      const payload = unwrapRefreshPayload(response)
      if (!payload?.token) {
        throw new Error('刷新令牌响应无效')
      }
      const nextUser = payload.user !== undefined ? payload.user : store.user
      const nextRefreshToken = payload.refreshToken !== undefined ? payload.refreshToken : currentRefreshToken
      if (typeof store.setAuth === 'function') {
        store.setAuth(payload.token, nextUser, nextRefreshToken)
      } else {
        store.token = payload.token
        if (nextUser !== undefined) store.user = nextUser
        store.refreshToken = nextRefreshToken
      }
      return payload.token
    } catch (err) {
      store?.clearAuth?.()
      throw err
    } finally {
      inFlightRefresh = null
    }
  })()
  return inFlightRefresh
}

/**
 * 统一确保当前会话具备可用的 Access Token：
 * 1. 未强制刷新且当前 Access Token 未过期 → 直接返回；
 * 2. Access Token 缺失/已过期且存在 7 天 Refresh Token → 走单飞 POST /api/auth/refresh 无感续签；
 * 3. 无 Refresh Token 且 Access Token 已过期 → 立即清理本地令牌并返回空串。
 */
export async function ensureFreshAccessToken({ forceRefresh = false } = {}) {
  const store = useUserStore()
  const currentToken = store?.token || ''
  const currentRefreshToken = store?.refreshToken || ''

  if (!forceRefresh && currentToken && !isJwtExpired(currentToken)) {
    return currentToken
  }
  if (currentRefreshToken) {
    try {
      return await refreshAccessTokenSingleFlight()
    } catch {
      return ''
    }
  }
  if (currentToken && isJwtExpired(currentToken)) {
    store?.clearAuth?.()
  }
  return ''
}

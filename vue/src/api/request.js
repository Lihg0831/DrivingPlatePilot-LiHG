import axios from 'axios'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/user'
import router from '@/router'
import { isJwtExpired } from '@/utils/jwt'
import { ensureFreshAccessToken } from '@/api/authSession'

const UNAUTHORIZED_TOAST_COOLDOWN_MS = 3000

const STRICTLY_PUBLIC_PREFIXES = [
  '/schools/public/',
  '/coaches/public/',
  '/reviews/public/',
  '/auth/login',
  '/auth/sms/send',
  '/auth/register',
  '/auth/captcha',
  '/auth/refresh',
  '/auth/password/',
  '/compliance/documents/current',
  '/compliance/site-info',
  '/ai/exam-tutor/public/',
  '/ai/exam-review/public',
]

const REFRESH_EXCLUDED_PREFIXES = [
  '/auth/refresh',
  '/auth/login',
  '/auth/logout',
]

let lastUnauthorizedToastAt = 0
let unauthorizedRedirectInFlight = false

const request = axios.create({
  baseURL: '/api',
  timeout: 30000,
})

function isHandledApiError(error) {
  return Boolean(error && error.__handledByInterceptor === true)
}

function normalizeApiPath(rawUrl) {
  if (typeof rawUrl !== 'string' || !rawUrl.trim()) return ''
  const stripped = rawUrl.trim().split(/[?#]/)[0]
  const normalized = stripped.startsWith('/api/') ? stripped.slice(4) : stripped
  return normalized.startsWith('/') ? normalized : `/${normalized}`
}

function isStrictlyPublicUrl(rawUrl) {
  const withSlash = normalizeApiPath(rawUrl)
  if (!withSlash) return false
  return STRICTLY_PUBLIC_PREFIXES.some((prefix) => withSlash === prefix || withSlash.startsWith(prefix))
}

function isRefreshExcludedUrl(rawUrl) {
  const withSlash = normalizeApiPath(rawUrl)
  if (!withSlash) return false
  return REFRESH_EXCLUDED_PREFIXES.some((prefix) => withSlash === prefix || withSlash.startsWith(prefix))
}

function canAttemptRefreshReplay(config) {
  if (!config || config._retriedAfterRefresh || config.skipAuth) return false
  if (isRefreshExcludedUrl(config.url) || isStrictlyPublicUrl(config.url)) return false
  const store = useUserStore()
  return Boolean(store?.refreshToken)
}

async function replayWithRefreshedToken(originalConfig) {
  const store = useUserStore()
  const sentAuth = originalConfig?.headers?.Authorization || ''
  let freshToken = ''
  if (
    store?.token
    && !isJwtExpired(store.token)
    && sentAuth
    && sentAuth !== `Bearer ${store.token}`
  ) {
    freshToken = store.token
  } else {
    freshToken = await ensureFreshAccessToken({ forceRefresh: true })
  }
  if (!freshToken) {
    return { replayed: false, value: null }
  }
  const nextConfig = {
    ...originalConfig,
    _retriedAfterRefresh: true,
    headers: {
      ...(originalConfig.headers || {}),
      Authorization: `Bearer ${freshToken}`,
    },
  }
  if (typeof request === 'function') {
    return { replayed: true, value: await request(nextConfig) }
  }
  if (typeof request.request === 'function') {
    return { replayed: true, value: await request.request(nextConfig) }
  }
  return { replayed: false, value: null }
}

function showUnauthorizedToastOnce(message) {
  const now = Date.now()
  if (Math.abs(now - lastUnauthorizedToastAt) >= UNAUTHORIZED_TOAST_COOLDOWN_MS) {
    lastUnauthorizedToastAt = now
    ElMessage.error(message)
  }
}

function handleUnauthorized(config) {
  const store = useUserStore()
  if (typeof store.clearAuth === 'function') {
    store.clearAuth()
  }
  if (config?.skipUnauthorizedRedirect) {
    return
  }
  if (
    !unauthorizedRedirectInFlight
    && router.currentRoute?.value?.name !== 'Login'
    && typeof router.push === 'function'
  ) {
    unauthorizedRedirectInFlight = true
    try {
      const nav = router.push({ name: 'Login' })
      Promise.resolve(nav)
        .catch(() => {})
        .finally(() => {
          unauthorizedRedirectInFlight = false
        })
    } catch {
      unauthorizedRedirectInFlight = false
    }
  }
}

function isCanceledError(err) {
  if (!err) return false
  if (typeof axios.isCancel === 'function' && axios.isCancel(err)) {
    return true
  }
  return err.code === 'ERR_CANCELED' || err.name === 'CanceledError' || Boolean(err.config?.signal?.aborted)
}

function hasChineseText(text) {
  return typeof text === 'string' && /[\u4e00-\u9fa5]/.test(text)
}

function mapTransportErrorMessage(err, status) {
  const serverMessage = err?.response?.data?.message
  if (status === 401) {
    return hasChineseText(serverMessage) ? serverMessage : '登录状态已失效，请重新登录'
  }
  if (status === 403) {
    return hasChineseText(serverMessage) ? serverMessage : '暂无权限执行此操作'
  }
  if (status === 404) {
    return hasChineseText(serverMessage) ? serverMessage : '请求的资源不存在'
  }
  if (status === 423) {
    return hasChineseText(serverMessage) ? serverMessage : '登录失败次数过多，请稍后再试'
  }
  if (status === 429) {
    return hasChineseText(serverMessage) ? serverMessage : '请求过于频繁，请稍后再试'
  }
  if (status >= 500) {
    return '服务暂时不可用，请稍后重试'
  }
  if (status >= 400 && status < 500) {
    return hasChineseText(serverMessage) ? serverMessage : '请求参数有误，请检查后重试'
  }
  if (err?.code === 'ECONNABORTED' || /timeout/i.test(err?.message || '')) {
    return '请求超时，请检查网络后重试'
  }
  if (err?.code === 'ERR_NETWORK' || err?.message === 'Network Error' || !err?.response) {
    return '网络连接失败，请检查网络后重试'
  }
  return hasChineseText(err?.message) ? err.message : '请求失败，请稍后重试'
}

// 严格保留同步契约：有效 token 或无 refreshToken 时同步返回 config；
// 仅当存在 refreshToken 且 JWT 已过期/缺失时返回 Promise 走单飞刷新。
request.interceptors.request.use((config) => {
  const store = useUserStore()
  if (!config?.skipAuth && !isStrictlyPublicUrl(config?.url)) {
    if (store.token) {
      if (isJwtExpired(store.token)) {
        if (store.refreshToken) {
          return ensureFreshAccessToken().then((freshToken) => {
            if (freshToken) {
              config.headers = config.headers || {}
              config.headers.Authorization = `Bearer ${freshToken}`
            }
            return config
          })
        }
        if (typeof store.clearAuth === 'function') {
          store.clearAuth()
        }
      } else {
        config.headers = config.headers || {}
        config.headers.Authorization = `Bearer ${store.token}`
      }
    } else if (store.refreshToken && !config?._retriedAfterRefresh) {
      return ensureFreshAccessToken().then((freshToken) => {
        if (freshToken) {
          config.headers = config.headers || {}
          config.headers.Authorization = `Bearer ${freshToken}`
        }
        return config
      })
    }
  }
  return config
})

request.interceptors.response.use(
  async (res) => {
    if (res.config?.responseType === 'blob') {
      return res.data
    }
    const body = res.data
    if (body.code !== 0) {
      if (body.code === 401 && canAttemptRefreshReplay(res.config)) {
        const outcome = await replayWithRefreshedToken(res.config)
        if (outcome.replayed) {
          return outcome.value
        }
      }
      const silent = Boolean(res.config?.silentError)
      const message = body.message || '请求失败'
      const error = envelopeError(body.code, message, res.status)
      if (body.code === 40301 && typeof window !== 'undefined' && typeof window.dispatchEvent === 'function') {
        try {
          window.dispatchEvent(new CustomEvent('ydt:compliance-consent-required', {
            detail: { code: body.code, message },
          }))
        } catch {
          // ignore CustomEvent errors in constrained test environments
        }
      }
      // 4011（需图形验证码）与 423（临时锁定）按普通业务错透传，绝不触发 401 登出跳转
      const isUnauthorized = body.code === 401
      if (!silent) {
        if (isUnauthorized) {
          showUnauthorizedToastOnce(message)
        } else {
          ElMessage.error(message)
        }
        error.__handledByInterceptor = true
      }
      if (isUnauthorized) {
        handleUnauthorized(res.config)
      }
      // 边界错误契约：被拒绝的 Error 带上信封 code 与服务端状态码，调用方（例如
      // features/agent/useAgentRunSession.js）据此区分"确定性边界回答"与"传输层瞬时错误"，
      // 而不是把所有失败都当成可重试的网络错误。message 逐字保持原样，既有调用点不受影响。
      return Promise.reject(error)
    }
    return body.data
  },
  async (err) => {
    if (isCanceledError(err)) {
      return Promise.reject(err)
    }

    const status = err?.response?.status
    if (status === 401 && canAttemptRefreshReplay(err?.config)) {
      const outcome = await replayWithRefreshedToken(err.config)
      if (outcome.replayed) {
        return outcome.value
      }
    }

    // 传输层失败保留原始 axios 错误（其 code 是 'ERR_NETWORK' 一类的字符串），只附加 HTTP
    // 状态用于诊断；没有数字信封 code 的失败才算"瞬时错误"。
    if (err && status !== undefined && err.httpStatus === undefined) {
      err.httpStatus = status
    }

    const message = mapTransportErrorMessage(err, status)
    if (err && typeof err === 'object' && !err.displayMessage) {
      err.displayMessage = message
    }

    if (err?.config?.silentError) {
      if (status === 401) {
        handleUnauthorized(err.config)
      }
      return Promise.reject(err)
    }

    if (status === 401) {
      showUnauthorizedToastOnce(message)
    } else {
      ElMessage.error(message)
    }
    if (err && typeof err === 'object') {
      err.__handledByInterceptor = true
    }

    if (status === 401) {
      handleUnauthorized(err?.config)
    }

    return Promise.reject(err)
  },
)

function envelopeError(code, message, httpStatus) {
  const error = new Error(message || '请求失败')
  error.code = code
  if (httpStatus !== undefined) {
    error.httpStatus = httpStatus
  }
  return error
}

export default request

/**
 * 非零信封（{@code R.fail(code, message)}）会被拒绝成一个带 {@code code}/{@code httpStatus}
 * 的普通 Error。这是 api 层对外的稳定形状：{@code code} 是数字时代表服务端的确定性回答，
 * 调用方可以据此终态失败；没有数字 code 的拒绝一律视为可重试的传输层错误。
 */
export { envelopeError, isHandledApiError }

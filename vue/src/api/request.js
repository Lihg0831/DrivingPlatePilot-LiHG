import axios from 'axios'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/user'
import router from '@/router'

const request = axios.create({
  baseURL: '/api',
  timeout: 30000,
})

function isHandledApiError(error) {
  return Boolean(error && error.__handledByInterceptor === true)
}

function handleUnauthorized() {
  const store = useUserStore()
  if (typeof store.clearAuth === 'function') {
    store.clearAuth()
  }
  if (router.currentRoute?.value?.name !== 'Login' && typeof router.push === 'function') {
    try {
      const nav = router.push({ name: 'Login' })
      if (nav && typeof nav.catch === 'function') {
        nav.catch(() => {})
      }
    } catch {
      // ignore navigation errors in detached unit tests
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

request.interceptors.request.use((config) => {
  const store = useUserStore()
  if (store.token) {
    config.headers = config.headers || {}
    config.headers.Authorization = `Bearer ${store.token}`
  }
  return config
})

request.interceptors.response.use(
  (res) => {
    if (res.config?.responseType === 'blob') {
      return res.data
    }
    const body = res.data
    if (body.code !== 0) {
      const silent = Boolean(res.config?.silentError)
      const message = body.message || '请求失败'
      const error = envelopeError(body.code, message, res.status)
      if (!silent) {
        ElMessage.error(message)
        error.__handledByInterceptor = true
      }
      if (body.code === 401) {
        handleUnauthorized()
      }
      // 边界错误契约：被拒绝的 Error 带上信封 code 与服务端状态码，调用方（例如
      // features/agent/useAgentRunSession.js）据此区分"确定性边界回答"与"传输层瞬时错误"，
      // 而不是把所有失败都当成可重试的网络错误。message 逐字保持原样，既有调用点不受影响。
      return Promise.reject(error)
    }
    return body.data
  },
  (err) => {
    if (isCanceledError(err)) {
      return Promise.reject(err)
    }

    const status = err?.response?.status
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
        handleUnauthorized()
      }
      return Promise.reject(err)
    }

    ElMessage.error(message)
    if (err && typeof err === 'object') {
      err.__handledByInterceptor = true
    }

    if (status === 401) {
      handleUnauthorized()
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

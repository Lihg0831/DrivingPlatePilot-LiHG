import axios from 'axios'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/user'
import router from '@/router'

const request = axios.create({
  baseURL: '/api',
  timeout: 30000,
})

request.interceptors.request.use((config) => {
  const store = useUserStore()
  if (store.token) {
    config.headers.Authorization = `Bearer ${store.token}`
  }
  return config
})

request.interceptors.response.use(
  (res) => {
    if (res.config.responseType === 'blob') {
      return res.data
    }
    const body = res.data
    if (body.code !== 0) {
      ElMessage.error(body.message || '请求失败')
      if (body.code === 401) {
        const store = useUserStore()
        store.clearAuth()
        router.push({ name: 'Login' })
      }
      // 边界错误契约：被拒绝的 Error 带上信封 code 与服务端状态码，调用方（例如
      // features/agent/useAgentRunSession.js）据此区分"确定性边界回答"与"传输层瞬时错误"，
      // 而不是把所有失败都当成可重试的网络错误。message 逐字保持原样，既有调用点不受影响。
      return Promise.reject(envelopeError(body.code, body.message, res.status))
    }
    return body.data
  },
  (err) => {
    ElMessage.error(err.message || '网络错误')
    // 传输层失败保留原始 axios 错误（其 code 是 'ERR_NETWORK' 一类的字符串），只附加 HTTP
    // 状态用于诊断；没有数字信封 code 的失败才算"瞬时错误"。
    if (err && err.response && err.httpStatus === undefined) {
      err.httpStatus = err.response.status
    }
    return Promise.reject(err)
  }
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
export { envelopeError }

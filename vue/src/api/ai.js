import request from '@/api/request'
import { ensureFreshAccessToken } from '@/api/authSession'
import { useUserStore } from '@/stores/user'
import { consumeSse } from '@/features/ai/sseClient'
import { isJwtExpired } from '@/utils/jwt'

async function resolveSseBearerToken(store) {
  if (store?.token) {
    if (isJwtExpired(store.token)) {
      if (store.refreshToken) {
        return await ensureFreshAccessToken()
      }
      store.clearAuth?.()
      return ''
    }
    return store.token
  }
  if (store?.refreshToken) {
    return await ensureFreshAccessToken()
  }
  return ''
}

export const DRIVING_AGENT_TIMEOUT_MS = 45_000

export function aiChat(payload) {
  return request.post('/ai/chat', payload)
}

export function aiInitialSuggestions() {
  return request.get('/ai/chat/suggestions/initial', {
    silentError: true,
    skipUnauthorizedRedirect: true,
  })
}

export async function aiChatStream(payload, { onEvent, signal } = {}) {
  const store = useUserStore()
  const headers = {
    Accept: 'text/event-stream',
    'Content-Type': 'application/json',
  }
  const token = await resolveSseBearerToken(store)
  if (token) {
    headers.Authorization = `Bearer ${token}`
  }

  const handleEvent = (event) => {
    if (event?.event === 'transport_error' && payload?.turnId) {
      onEvent?.({
        ...event,
        data: { ...(event.data || {}), turnId: event.data?.turnId || payload.turnId },
      })
      return
    }
    onEvent?.(event)
  }

  const response = await fetch('/api/ai/chat/stream', {
    method: 'POST',
    headers,
    body: JSON.stringify(payload),
    signal,
  })
  return consumeSse(response, handleEvent)
}

export const EXAM_TUTOR_TERMINAL_EVENTS = Object.freeze(['done'])

export async function streamExamQuestionTutor(payload, { guest = false, onEvent, signal } = {}) {
  const headers = {
    Accept: 'text/event-stream',
    'Content-Type': 'application/json',
  }
  if (!guest) {
    const store = useUserStore()
    const token = await resolveSseBearerToken(store)
    if (token) {
      headers.Authorization = `Bearer ${token}`
    }
  }
  const url = guest ? '/api/ai/exam-tutor/public/stream' : '/api/ai/exam-tutor/stream'
  const response = await fetch(url, {
    method: 'POST',
    headers,
    body: JSON.stringify(payload),
    signal,
  })
  return consumeSse(response, onEvent, { terminalEvents: EXAM_TUTOR_TERMINAL_EVENTS })
}

export function fetchExamResultReview(payload, { guest = false, signal } = {}) {
  const config = { silentError: true }
  if (signal) config.signal = signal
  if (guest) {
    config.skipAuth = true
    config.skipUnauthorizedRedirect = true
    return request.post('/ai/exam-review/public', payload, config)
  }
  return request.post('/ai/exam-review', payload, config)
}

export function createAiConversation() {
  return request.post('/ai/conversations')
}

export function aiConversations(params = {}) {
  return request.get('/ai/conversations', {
    params,
    silentError: true,
    skipUnauthorizedRedirect: true,
  })
}

export function aiConversationMessages(id, params = {}) {
  return request.get(`/ai/conversations/${id}/messages`, { params })
}

export function deleteAiConversation(id) {
  return request.delete(`/ai/conversations/${id}`)
}

export function ragStatus(config = {}) {
  return request.get('/ai/rag/status', config)
}

export function ragIndex(payload) {
  return request.post('/ai/rag/index', payload, { timeout: 120000 })
}

export function ragIndexAsync(payload) {
  return request.post('/ai/rag/index/async', payload)
}

export function ragSearch(payload) {
  return request.post('/ai/rag/search', payload)
}

export function ragDocumentsPage(params = {}) {
  return request.get('/ai/rag/documents', { params })
}

export function ragDocumentUpload(formData) {
  return request.post('/ai/rag/documents', formData, { timeout: 120000 })
}

export function ragDocumentChunks(id, params = {}) {
  return request.get(`/ai/rag/documents/${id}/chunks`, { params })
}

export function ragDocumentToggleEnabled(id, enabled) {
  return request.put(`/ai/rag/documents/${id}/enabled`, { enabled })
}

export function ragDocumentReindex(id) {
  return request.post(`/ai/rag/documents/${id}/reindex`, null, { timeout: 120000 })
}

export function ragDocumentDelete(id) {
  return request.delete(`/ai/rag/documents/${id}`)
}

export function drivingAgentAdvice(payload) {
  return request.post('/ai/driving-agent/advice', payload, { timeout: DRIVING_AGENT_TIMEOUT_MS })
}

/**
 * 学生异步入口：只返回已受理的运行句柄（{@code runId}/{@code status}/{@code graphId}），
 * 结果统一从运行详情读取，因此不需要同步入口的 45 秒预算。
 */
export function drivingAgentAdviceAsync(payload) {
  return request.post('/ai/driving-agent/advice/async', payload)
}

export function runRoleAgentAnalysis(payload) {
  return request.post(
    '/ai/role-agent/analyses',
    roleAgentAnalysisBody(payload),
    { timeout: DRIVING_AGENT_TIMEOUT_MS },
  )
}

/** 角色异步入口：请求体与同步入口逐字相同（同一份边界规范化），响应只有运行句柄。 */
export function roleAgentAnalysisAsync(payload) {
  return request.post('/ai/role-agent/analyses/async', roleAgentAnalysisBody(payload))
}

export function aiAgentRuns(params) {
  return request.get('/ai/agent-runs', { params })
}

export function aiAgentRun(id) {
  return request.get(`/ai/agent-runs/${id}`)
}

export const AGENT_RUN_TERMINAL_EVENTS = Object.freeze(['run.completed', 'run.failed'])

/**
 * 订阅单次 Agent 运行的 SSE 实时进度流（SPEC-04 §14）。
 * 使用 fetch + Bearer 认证头 + ReadableStream，复用 {@link consumeSse} 解析事件帧；
 * 仅推送安全元数据与大白话阶段文案，最终权威结果仍由运行详情接口读取。
 */
export async function streamAgentRunEvents(runId, { onEvent, signal } = {}) {
  const store = useUserStore()
  const headers = {
    Accept: 'text/event-stream',
  }
  const token = await resolveSseBearerToken(store)
  if (token) {
    headers.Authorization = `Bearer ${token}`
  }

  const response = await fetch(`/api/ai/agent-runs/${runId}/events`, {
    method: 'GET',
    headers,
    signal,
  })

  if (!response?.ok) {
    let message = `AI 进度流连接失败（${response?.status || '网络'}）`
    try {
      const body = await response.json()
      if (body?.message) message = body.message
    } catch {
      // The server may return an empty body or a non-JSON gateway response.
    }
    const err = new Error(message)
    if (typeof response?.status === 'number') err.httpStatus = response.status
    throw err
  }

  return consumeSse(response, onEvent, { terminalEvents: AGENT_RUN_TERMINAL_EVENTS })
}

export function adminAgentRunObservability(runId) {
  return request.get(`/admin/agent-observability/runs/${runId}`)
}

/**
 * 删除一条历史运行（设计 §5-W6）。归属身份由服务端从登录主体推导，客户端只传运行 ID；
 * 不在本人名下、或仍在运行的记录由服务端拒绝，错误消息经统一响应体原样抛出。
 */
export function deleteAgentRun(id) {
  return request.delete(`/ai/agent-runs/${id}`)
}

/**
 * 页面恢复用的"最近一条运行"查询：复用运行列表接口的
 * {@code agentType + status + pageSize} 过滤，默认取最近一条 {@code RUNNING}。
 * 身份过滤始终由服务端从登录主体推导，客户端不传 ownerId/roleCode。
 */
export function aiRecentAgentRun({ agentType, status = 'RUNNING', pageSize = 1 } = {}) {
  const params = { agentType, pageSize }
  if (status) params.status = status
  return request.get('/ai/agent-runs', { params })
}

/** 角色 Agent 请求体的唯一规范化实现：同步与异步入口共用，字段集固定为三项。 */
function roleAgentAnalysisBody(payload) {
  const source = payload && typeof payload === 'object' && !Array.isArray(payload) ? payload : {}
  const body = {
    analysisType: typeof source.analysisType === 'string' ? source.analysisType : '',
    periodDays: Number.isInteger(source.periodDays) ? source.periodDays : null,
  }
  const focus = boundedFocus(source.focus)
  if (focus) body.focus = focus
  return body
}

function boundedFocus(value) {
  if (typeof value !== 'string') return ''
  const trimmed = value.trim()
  return trimmed ? Array.from(trimmed).slice(0, 200).join('') : ''
}

import request from '@/api/request'
import { ensureFreshAccessToken } from '@/api/authSession'
import { useUserStore } from '@/stores/user'
import { isJwtExpired } from '@/utils/jwt'

export function alertsPage(params = {}) {
  return request.get('/alerts', { params })
}

export function alertsUnreadCount() {
  return request.get('/alerts/unread-count')
}

export function alertMarkRead(id) {
  return request.put(`/alerts/${id}/read`)
}

export function alertMarkAllRead() {
  return request.put('/alerts/read-all')
}

export function alertSendRemind(payload) {
  return request.post('/alerts/remind', payload)
}

export function alertGetPreferences() {
  return request.get('/alerts/preferences')
}

export function alertUpdatePreferences(payload) {
  return request.put('/alerts/preferences', payload)
}

function parseSseFrame(frame) {
  let event = 'message'
  const dataLines = []
  for (const line of frame.split('\n')) {
    if (!line || line.startsWith(':')) continue
    if (line.startsWith('event:')) {
      event = line.slice(6).trim() || 'message'
    } else if (line.startsWith('data:')) {
      const value = line.slice(5)
      dataLines.push(value.startsWith(' ') ? value.slice(1) : value)
    }
  }
  if (!dataLines.length) return null
  const raw = dataLines.join('\n').trim()
  if (!raw) return null
  try {
    return { event, data: JSON.parse(raw) }
  } catch {
    return { event, data: raw }
  }
}

/**
 * 订阅工作台站内实时预警与提醒 SSE 流（长连接 + Bearer 鉴权）。
 * 正常关闭或 Abort 返回，连接失败抛出错误供调用方降级轮询或退避重连。
 */
export async function streamAlerts({ onEvent, signal } = {}) {
  const store = useUserStore()
  const headers = { Accept: 'text/event-stream' }
  let token = store?.token || ''
  if (token && isJwtExpired(token)) {
    if (store?.refreshToken) {
      token = await ensureFreshAccessToken()
    } else {
      store?.clearAuth?.()
      token = ''
    }
  } else if (!token && store?.refreshToken) {
    token = await ensureFreshAccessToken()
  }
  if (token) {
    headers.Authorization = `Bearer ${token}`
  }

  const response = await fetch('/api/alerts/stream', {
    method: 'GET',
    headers,
    signal,
  })
  if (!response?.ok) {
    const err = new Error(`预警推送连接失败（${response?.status || '网络'}）`)
    if (typeof response?.status === 'number') err.httpStatus = response.status
    throw err
  }
  const contentType = String(response.headers?.get?.('content-type') || '').toLowerCase()
  if (contentType.includes('application/json')) {
    let body = null
    try {
      body = await response.json()
    } catch {
      body = null
    }
    const err = new Error(body?.message || '预警推送鉴权失败')
    const code = Number(body?.code)
    if (Number.isInteger(code) && code >= 400) {
      err.httpStatus = code
    }
    throw err
  }
  const reader = response.body?.getReader?.()
  if (!reader) {
    throw new Error('当前环境不支持流式推送')
  }

  const decoder = new TextDecoder()
  let buffer = ''
  try {
    while (true) {
      const { done, value } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true })
      buffer = buffer.replace(/\r\n/g, '\n').replace(/\r/g, '\n')
      while (true) {
        const sep = buffer.indexOf('\n\n')
        if (sep < 0) break
        const parsed = parseSseFrame(buffer.slice(0, sep))
        buffer = buffer.slice(sep + 2)
        if (parsed) onEvent?.(parsed)
      }
    }
  } finally {
    try {
      reader.releaseLock?.()
    } catch {
      // Ignore cleanup errors
    }
  }
}

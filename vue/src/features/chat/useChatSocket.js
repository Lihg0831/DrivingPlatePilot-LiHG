/**
 * Spring 原生 WebSocket 客户端封装（一次性 Ticket 鉴权、25s 心跳、指数退避重连与断线补拉钩子）。
 */
export function createChatSocket({
  fetchTicket,
  onFrame,
  onStatusChange,
  onReconnect,
  WebSocketImpl = typeof WebSocket !== 'undefined' ? WebSocket : null,
} = {}) {
  let socket = null
  let closedManually = false
  let heartbeatTimer = null
  let reconnectTimer = null
  let backoffMs = 2000
  let hasConnectedOnce = false

  function buildWsUrl(wsPath, ticket) {
    const loc = typeof window !== 'undefined' ? window.location : { protocol: 'http:', host: 'localhost:5173' }
    const protocol = loc.protocol === 'https:' ? 'wss:' : 'ws:'
    const path = wsPath || '/api/ws/chat'
    return `${protocol}//${loc.host}${path}?ticket=${encodeURIComponent(ticket)}`
  }

  function clearTimers() {
    if (heartbeatTimer !== null) {
      globalThis.clearInterval(heartbeatTimer)
      heartbeatTimer = null
    }
    if (reconnectTimer !== null) {
      globalThis.clearTimeout(reconnectTimer)
      reconnectTimer = null
    }
  }

  function startHeartbeat() {
    if (heartbeatTimer !== null) globalThis.clearInterval(heartbeatTimer)
    heartbeatTimer = globalThis.setInterval(() => {
      send({ type: 'PING' })
    }, 25_000)
  }

  function scheduleReconnect() {
    if (closedManually || reconnectTimer !== null) return
    const delay = backoffMs
    backoffMs = Math.min(30_000, backoffMs * 2)
    reconnectTimer = globalThis.setTimeout(() => {
      reconnectTimer = null
      void connect()
    }, delay)
  }

  async function connect() {
    if (!WebSocketImpl || typeof fetchTicket !== 'function') return
    closedManually = false
    clearTimers()
    if (socket) {
      try {
        socket.close()
      } catch {
        // ignore
      }
      socket = null
    }
    onStatusChange?.('connecting')
    try {
      const ticketRes = await fetchTicket()
      const ticket = ticketRes?.ticket
      if (!ticket) {
        onStatusChange?.('disconnected')
        scheduleReconnect()
        return
      }
      const url = buildWsUrl(ticketRes.wsPath, ticket)
      const ws = new WebSocketImpl(url)
      socket = ws

      ws.onopen = () => {
        backoffMs = 2000
        onStatusChange?.('connected')
        startHeartbeat()
        if (hasConnectedOnce) {
          onReconnect?.()
        }
        hasConnectedOnce = true
      }

      ws.onmessage = (event) => {
        try {
          const frame = JSON.parse(event.data)
          onFrame?.(frame)
        } catch {
          // ignore malformed frame
        }
      }

      ws.onerror = () => {
        onStatusChange?.('error')
      }

      ws.onclose = (evt) => {
        clearTimers()
        socket = null
        onStatusChange?.('disconnected')
        // 4001 indicates account disabled / evicted -> do not reconnect endlessly
        if (evt?.code === 4001) {
          closedManually = true
          return
        }
        scheduleReconnect()
      }
    } catch {
      onStatusChange?.('disconnected')
      scheduleReconnect()
    }
  }

  function send(frame) {
    if (!socket || socket.readyState !== 1) return false
    try {
      socket.send(JSON.stringify(frame))
      return true
    } catch {
      return false
    }
  }

  function disconnect() {
    closedManually = true
    clearTimers()
    if (socket) {
      try {
        socket.close()
      } catch {
        // ignore
      }
      socket = null
    }
    onStatusChange?.('disconnected')
  }

  return {
    connect,
    disconnect,
    send,
  }
}

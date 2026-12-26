function parseEventFrame(frame) {
  let event = 'message'
  const dataLines = []

  for (const line of frame.split('\n')) {
    if (line.startsWith(':')) continue
    if (line.startsWith('event:')) {
      event = line.slice(6).trim() || 'message'
    } else if (line.startsWith('data:')) {
      const value = line.slice(5)
      dataLines.push(value.startsWith(' ') ? value.slice(1) : value)
    }
  }

  if (!dataLines.length) return null
  const rawData = dataLines.join('\n').trim()
  if (rawData === '[DONE]') return null

  let data
  try {
    data = JSON.parse(rawData)
  } catch {
    throw new Error('流式响应数据解析失败')
  }
  return { event, data }
}

async function responseError(response) {
  let message = `AI 请求失败（${response?.status || '网络'}）`
  try {
    const body = await response.json()
    if (body?.message) message = body.message
  } catch {
    // The server may return an empty body or a non-JSON gateway response.
  }
  const error = new Error(message)
  if (typeof response?.status === 'number') error.httpStatus = response.status
  throw error
}

const DEFAULT_TERMINAL_EVENTS = Object.freeze(['complete', 'partial'])

function readContentType(headers) {
  if (!headers) return ''
  if (typeof headers.get === 'function') {
    return headers.get('content-type') || headers.get('Content-Type') || ''
  }
  return headers['content-type'] || headers['Content-Type'] || ''
}

export async function consumeSse(response, onEvent = () => {}, options = {}) {
  if (!response?.ok) return responseError(response)
  const contentType = readContentType(response.headers)
  if (typeof contentType === 'string' && contentType.toLowerCase().includes('application/json')) {
    let message = 'AI 请求失败'
    let code
    try {
      const body = await response.json()
      if (body?.message) message = body.message
      if (body?.code !== undefined) code = body.code
    } catch {
      // Ignore malformed JSON envelope
    }
    const error = new Error(message)
    if (code !== undefined) error.code = code
    if (typeof response?.status === 'number') error.httpStatus = response.status
    throw error
  }
  const reader = response.body?.getReader?.()
  if (!reader) throw new Error('浏览器不支持流式响应')

  const terminalSet = new Set(
    Array.isArray(options?.terminalEvents) && options.terminalEvents.length > 0
      ? options.terminalEvents
      : DEFAULT_TERMINAL_EVENTS,
  )

  const decoder = new TextDecoder()
  let buffer = ''
  let terminalEvent = null
  let resolveTerminal
  let rejectTerminal
  let terminalSettled = false

  const terminal = new Promise((resolve, reject) => {
    resolveTerminal = resolve
    rejectTerminal = reject
  })

  function notifyTerminal(parsed) {
    if (terminalSettled) return
    terminalEvent = parsed
    terminalSettled = true
    resolveTerminal(parsed.data)
  }

  function processFrame(frame) {
    const parsed = parseEventFrame(frame)
    if (!parsed) return
    if (parsed.event === 'error') {
      const error = new Error(parsed.data?.message || 'AI 服务暂时不可用，请稍后重试')
      if (parsed.data?.code !== undefined) error.code = parsed.data.code
      if (parsed.data?.errorCode !== undefined) error.errorCode = parsed.data.errorCode
      throw error
    }
    onEvent(parsed)
    if (terminalSet.has(parsed.event)) notifyTerminal(parsed)
  }

  function processBuffer(flush = false) {
    while (true) {
      const separator = buffer.indexOf('\n\n')
      if (separator < 0) break
      processFrame(buffer.slice(0, separator))
      buffer = buffer.slice(separator + 2)
    }
    if (flush && buffer.trim()) {
      processFrame(buffer)
      buffer = ''
    }
  }

  // The content promise may resolve while persistence status frames are still
  // in flight. Keep this reader as the sole owner of the stream until EOF.
  void (async () => {
    try {
      while (true) {
        const { done, value } = await reader.read()
        if (done) break
        buffer += decoder.decode(value, { stream: true })
        buffer = buffer.replace(/\r\n/g, '\n').replace(/\r/g, '\n')
        processBuffer()
      }
      buffer += decoder.decode()
      buffer = buffer.replace(/\r\n/g, '\n').replace(/\r/g, '\n')
      processBuffer(true)
      if (!terminalSettled) rejectTerminal(new Error('流式响应未完成'))
    } catch (error) {
      if (!terminalSettled) rejectTerminal(error)
      if (terminalSettled) {
        try {
          onEvent({
            event: 'transport_error',
            data: { message: '流式连接在内容完成后中断' },
          })
        } catch {
          // The content terminal is already settled; callback failures must
          // not create an unhandled background rejection.
        }
      }
    }
  })()

  return terminal
}

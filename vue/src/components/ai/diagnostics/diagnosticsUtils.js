export function finiteNumberOrNull(value) {
  if (typeof value === 'boolean' || value === null || value === undefined) return null
  if (typeof value === 'string' && value.trim() === '') return null
  const num = Number(value)
  return Number.isFinite(num) ? num : null
}

export function redactDiagnosticText(value) {
  if (value === null || value === undefined) return ''
  let text = String(value).trim()
  if (!text) return ''
  text = text
    .replace(/\bsk-[A-Za-z0-9_-]{6,}\b/g, '[REDACTED_KEY]')
    .replace(/\bBearer\s+[A-Za-z0-9._~+/=-]{8,}(?![A-Za-z0-9._~+/=-])/gi, 'Bearer [REDACTED_TOKEN]')
    .replace(/\beyJ[A-Za-z0-9_-]{6,}\.[A-Za-z0-9._-]{6,}(?:\.[A-Za-z0-9._-]*)?(?![A-Za-z0-9._-])/g, '[REDACTED_JWT]')
    .replace(/\b(?:jdbc|mongodb(?:\+srv)?|redis):[^\s"'<>]+/gi, '[REDACTED_DB_URL]')
    .replace(/###\s*SQL:[^\r\n]*/gi, '[REDACTED_SQL]')
    .replace(/\b(?:SELECT\b[^\r\n;]*?\bFROM|INSERT\s+INTO|UPDATE\s+\S+\s+SET|DELETE\s+FROM)\b[^\r\n;]*/gi, '[REDACTED_SQL]')
    .replace(/\bat\s+[A-Za-z0-9_.$]+\([^)\r\n]*\)/g, '[REDACTED_STACK]')
    .replace(/\bCaused by:\s*[^\r\n]*/gi, '[REDACTED_STACK]')
    .replace(/(?<![A-Za-z0-9._%+-])[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\.[A-Za-z]{2,}(?![A-Za-z0-9._%+-])/g, '[REDACTED_EMAIL]')
    .replace(/(?<![0-9A-Za-z])\d{17}[0-9Xx](?![0-9A-Za-z])/g, '[REDACTED_ID_CARD]')
    .replace(/(?<!\d)1[3-9]\d{9}(?!\d)/g, '[REDACTED_PHONE]')
  return text
}

export function inferSpanType(item) {
  const explicit = typeof item?.spanType === 'string' ? item.spanType.trim().toUpperCase() : ''
  if (explicit) return explicit
  const event = typeof item?.event === 'string' ? item.event.trim().toLowerCase() : ''
  return {
    route: 'ROUTE',
    model: 'EXPERT',
    tool: 'TOOL',
    guardrail: 'VERIFY',
    finalize: 'FINAL_AUTHOR',
  }[event] || ''
}

export function inferSpanStatus(item) {
  const explicit = typeof item?.status === 'string' ? item.status.trim().toUpperCase() : ''
  if (explicit) return explicit
  if (item?.degraded === true) return 'FAILED'
  return item?.durationMs != null ? 'SUCCEEDED' : ''
}

export function normalizeSpans(rawSpans, queueWaitMs = null) {
  const list = Array.isArray(rawSpans)
    ? rawSpans.filter((entry) => entry && typeof entry === 'object' && !Array.isArray(entry))
    : []
  if (!list.length) return []

  const consolidated = []
  const bySpanId = new Map()
  let fallbackCursorMs = finiteNumberOrNull(queueWaitMs) ?? 0

  list.forEach((item, index) => {
    const spanId = typeof item.spanId === 'string' ? item.spanId.trim() : ''
    const spanType = inferSpanType(item)
    const status = inferSpanStatus(item)
    const startedAtMs = finiteNumberOrNull(item.startedAtMs)
    const durationMs = finiteNumberOrNull(item.durationMs)
    const summary = redactDiagnosticText(item.summary)
    const errorCategory = redactDiagnosticText(item.errorCategory)
    const toolName = typeof item.toolName === 'string' && item.toolName.trim()
      ? item.toolName.trim()
      : (typeof item.tool === 'string' ? item.tool.trim() : '')
    const agent = typeof item.agent === 'string' ? item.agent.trim() : ''

    if (spanId && bySpanId.has(spanId)) {
      const existing = bySpanId.get(spanId)
      if (existing.startedAtMs === null && startedAtMs !== null) {
        existing.startedAtMs = startedAtMs
      }
      if (status && (status !== 'STARTED' || !existing.status)) {
        existing.status = status
      }
      if (durationMs !== null && (status !== 'STARTED' || existing.durationMs === null)) {
        existing.durationMs = durationMs
      }
      if (!existing.spanType && spanType) existing.spanType = spanType
      if (!existing.agent && agent) existing.agent = agent
      if (!existing.toolName && toolName) existing.toolName = toolName
      if (summary) existing.summary = summary
      if (errorCategory) existing.errorCategory = errorCategory
      if (existing.promptTokens === null) existing.promptTokens = finiteNumberOrNull(item.promptTokens)
      if (existing.completionTokens === null) existing.completionTokens = finiteNumberOrNull(item.completionTokens)
      if (!existing.usageSource && item.usageSource) existing.usageSource = String(item.usageSource)
      if (item.degraded === true) existing.degraded = true
      return
    }

    let resolvedStart = startedAtMs
    if (!spanId && resolvedStart === null && durationMs !== null) {
      resolvedStart = fallbackCursorMs
      fallbackCursorMs += durationMs
    }

    const record = {
      id: spanId || `legacy-${item.seq ?? index}-${index}`,
      spanId,
      parentSpanId: typeof item.parentSpanId === 'string' ? item.parentSpanId.trim() : '',
      spanType,
      agent,
      toolName,
      status,
      startedAtMs: resolvedStart,
      durationMs,
      errorCategory,
      summary,
      promptTokens: finiteNumberOrNull(item.promptTokens),
      completionTokens: finiteNumberOrNull(item.completionTokens),
      usageSource: item.usageSource ? String(item.usageSource) : '',
      degraded: item.degraded === true,
    }
    if (spanId) bySpanId.set(spanId, record)
    consolidated.push(record)
  })

  return consolidated
}

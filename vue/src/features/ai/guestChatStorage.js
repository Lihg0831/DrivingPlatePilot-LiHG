const KEY = 'ydt.ai.guest.v1'
const VERSION = 1
const MAX_MESSAGES = 50
const MAX_CHARS = 64000
const ACTION_CARD_TYPES = new Set(['SCHOOL_COMPARE', 'APPOINTMENT_PREFILL', 'SMART_DRILL_LAUNCH'])

function valid(row) {
  return row
    && ['user', 'assistant'].includes(row.role)
    && typeof row.content === 'string'
}

function sanitizeStringList(list, limit) {
  return list
    .filter((item) => typeof item === 'string' && item.trim())
    .map((item) => item.trim())
    .slice(0, limit)
}

function sanitizeCharts(list) {
  if (!Array.isArray(list)) return []
  return list
    .filter((item) => item && typeof item === 'object' && item.type === 'review_trend')
    .slice(0, 2)
}

function sanitizeActionCards(list) {
  if (!Array.isArray(list)) return []
  return list
    .filter((item) => item && typeof item === 'object' && ACTION_CARD_TYPES.has(item.type))
    .slice(0, 2)
}

function sanitizeRow(row) {
  const hasDataSources = Object.prototype.hasOwnProperty.call(row, 'dataSources')
  const hasSuggestions = Object.prototype.hasOwnProperty.call(row, 'suggestions')
  const hasCharts = Object.prototype.hasOwnProperty.call(row, 'charts')
  const hasActionCards = Object.prototype.hasOwnProperty.call(row, 'actionCards')
  if (!hasDataSources && !hasSuggestions && !hasCharts && !hasActionCards) return row
  const next = { ...row }
  if (hasDataSources) {
    const cleaned = Array.isArray(row.dataSources) ? sanitizeStringList(row.dataSources, 12) : []
    if (cleaned.length) next.dataSources = cleaned
    else delete next.dataSources
  }
  if (hasSuggestions) {
    const cleaned = Array.isArray(row.suggestions) ? sanitizeStringList(row.suggestions, 4) : []
    if (cleaned.length) next.suggestions = cleaned
    else delete next.suggestions
  }
  if (hasCharts) {
    const cleaned = sanitizeCharts(row.charts)
    if (cleaned.length) next.charts = cleaned
    else delete next.charts
  }
  if (hasActionCards) {
    const cleaned = sanitizeActionCards(row.actionCards)
    if (cleaned.length) next.actionCards = cleaned
    else delete next.actionCards
  }
  return next
}

function rowBudgetSize(row) {
  let size = row.content.length
  if (Array.isArray(row.charts) && row.charts.length) {
    try {
      size += JSON.stringify(row.charts).length
    } catch {
      size += 1024
    }
  }
  if (Array.isArray(row.actionCards) && row.actionCards.length) {
    try {
      size += JSON.stringify(row.actionCards).length
    } catch {
      size += 1024
    }
  }
  if (Array.isArray(row.dataSources) && row.dataSources.length) {
    size += row.dataSources.join(',').length + 32
  }
  if (Array.isArray(row.suggestions) && row.suggestions.length) {
    size += row.suggestions.join(',').length + 32
  }
  return size
}

function bounded(messages) {
  const source = Array.isArray(messages) ? messages : []
  const rows = source.filter(valid).map(sanitizeRow).slice(-MAX_MESSAGES)
  let used = 0
  const kept = []
  for (let index = rows.length - 1; index >= 0; index -= 1) {
    const row = rows[index]
    const size = rowBudgetSize(row)
    if (used + size > MAX_CHARS) continue
    kept.unshift(row)
    used += size
  }
  return kept
}

export function loadGuestChat() {
  try {
    const parsed = JSON.parse(localStorage.getItem(KEY) || 'null')
    if (!parsed || parsed.version !== VERSION || !Array.isArray(parsed.messages)) {
      throw new Error('invalid guest conversation')
    }
    if (!parsed.messages.every(valid)) {
      throw new Error('invalid guest message')
    }
    return bounded(parsed.messages)
  } catch {
    localStorage.removeItem(KEY)
    return []
  }
}

export function saveGuestChat(messages) {
  localStorage.setItem(KEY, JSON.stringify({
    version: VERSION,
    messages: bounded(messages),
    updatedAt: new Date().toISOString(),
  }))
}

export function clearGuestChat() {
  localStorage.removeItem(KEY)
}

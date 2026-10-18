const KEY = 'ydt.ai.guest.v1'
const VERSION = 1
const MAX_MESSAGES = 50
const MAX_CHARS = 64000

function valid(row) {
  return row
    && ['user', 'assistant'].includes(row.role)
    && typeof row.content === 'string'
}

function bounded(messages) {
  const source = Array.isArray(messages) ? messages : []
  const rows = source.filter(valid).slice(-MAX_MESSAGES)
  let used = 0
  const kept = []
  for (let index = rows.length - 1; index >= 0; index -= 1) {
    const row = rows[index]
    if (used + row.content.length > MAX_CHARS) continue
    kept.unshift(row)
    used += row.content.length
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

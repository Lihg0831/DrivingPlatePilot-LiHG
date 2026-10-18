export const GUEST_ACTIONS_KEY = 'ydt_question_actions_v1'

const emptyAction = () => ({ favorite: false, marked: false })
const isRecord = (value) => value !== null && typeof value === 'object' && !Array.isArray(value)

export function createGuestActions(storage) {
  if (storage === undefined) storage = getDefaultStorage()
  let state = read(storage)

  const persist = () => {
    try {
      storage?.setItem(GUEST_ACTIONS_KEY, JSON.stringify(state))
    } catch {
      // Browser storage is optional for the exam flow.
    }
  }

  const get = (id) => ({ ...emptyAction(), ...(state[String(id)] || {}) })
  const set = (id, next = {}) => {
    state = read(storage, state)
    const value = { favorite: next.favorite === true, marked: next.marked === true }
    if (!value.favorite && !value.marked) delete state[String(id)]
    else state[String(id)] = value
    persist()
    return value
  }

  return {
    get,
    set,
    toggle(id, field) {
      if (field !== 'favorite' && field !== 'marked') throw new Error('Unsupported question action')
      state = read(storage, state)
      const current = get(id)
      return set(id, { ...current, [field]: !current[field] })
    },
    snapshot() {
      return JSON.parse(JSON.stringify(state))
    },
  }
}

function getDefaultStorage() {
  try {
    return typeof window !== 'undefined' ? window.localStorage : null
  } catch {
    return null
  }
}

function read(storage, fallback = {}) {
  try {
    if (!storage) return fallback
    const parsed = JSON.parse(storage.getItem(GUEST_ACTIONS_KEY) || '{}')
    if (!isRecord(parsed)) throw new Error('Invalid actions')
    return Object.fromEntries(Object.entries(parsed).flatMap(([id, value]) => {
      if (!isRecord(value)) return []
      return [[String(id), { favorite: value.favorite === true, marked: value.marked === true }]]
    }))
  } catch {
    try { storage?.removeItem(GUEST_ACTIONS_KEY) } catch { /* optional storage */ }
    return fallback
  }
}

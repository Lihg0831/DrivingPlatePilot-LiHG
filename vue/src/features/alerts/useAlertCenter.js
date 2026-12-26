import { computed, ref } from 'vue'
import {
  alertGetPreferences,
  alertMarkAllRead,
  alertMarkRead,
  alertsPage,
  alertsUnreadCount,
  alertUpdatePreferences,
  streamAlerts,
} from '@/api/alerts'
import { useUserStore } from '@/stores/user'

const unreadCount = ref(0)
const highUnreadCount = ref(0)
const items = ref([])
const total = ref(0)
const loading = ref(false)
const connected = ref(false)
const statusFilter = ref('ALL')
const typeFilter = ref('ALL')
const preferences = ref({ autoForwardEnabled: 0, cooldownHours: 24 })
const prefsLoading = ref(false)
const prefsSaving = ref(false)
const lastToastAlert = ref(null)

let activeSubscribers = 0
let abortController = null
let reconnectTimer = null
let pollTimer = null
let backoffMs = 3000
let runningSessionKey = ''

function currentSessionKey(store) {
  if (!store?.token || !store?.user?.id) return ''
  return `${store.user.id}:${store.user.roleCode || ''}:${store.token.slice(-8)}`
}

function clearTimers() {
  if (reconnectTimer !== null) {
    globalThis.clearTimeout(reconnectTimer)
    reconnectTimer = null
  }
  if (pollTimer !== null) {
    globalThis.clearInterval(pollTimer)
    pollTimer = null
  }
}

function stopStream() {
  connected.value = false
  if (abortController) {
    try {
      abortController.abort()
    } catch {
      // Ignore abort errors
    }
    abortController = null
  }
}

export function resetAlertCenterState() {
  clearTimers()
  stopStream()
  activeSubscribers = 0
  runningSessionKey = ''
  unreadCount.value = 0
  highUnreadCount.value = 0
  items.value = []
  total.value = 0
  loading.value = false
  statusFilter.value = 'ALL'
  typeFilter.value = 'ALL'
  preferences.value = { autoForwardEnabled: 0, cooldownHours: 24 }
  lastToastAlert.value = null
}

async function refreshUnread() {
  const store = useUserStore()
  if (!store?.token || !store?.user?.id) {
    unreadCount.value = 0
    highUnreadCount.value = 0
    return
  }
  try {
    const data = await alertsUnreadCount()
    if (data && typeof data === 'object') {
      unreadCount.value = Number(data.unreadCount) || 0
      highUnreadCount.value = Number(data.highUnreadCount) || 0
    }
  } catch {
    // Keep last known count quietly on transient network error
  }
}

async function loadAlerts(page = 1, size = 20) {
  const store = useUserStore()
  if (!store?.token || !store?.user?.id) {
    items.value = []
    total.value = 0
    return
  }
  loading.value = true
  try {
    const params = { current: page, size }
    if (statusFilter.value && statusFilter.value !== 'ALL') {
      params.status = statusFilter.value
    }
    if (typeFilter.value && typeFilter.value !== 'ALL') {
      params.alertType = typeFilter.value
    }
    const res = await alertsPage(params)
    items.value = Array.isArray(res?.records) ? res.records : []
    total.value = Number(res?.total) || items.value.length
    if ((!statusFilter.value || statusFilter.value === 'ALL')
      && (!typeFilter.value || typeFilter.value === 'ALL')
      && page === 1) {
      const loadedUnread = items.value.filter((it) => it?.status === 'UNREAD').length
      if (loadedUnread > unreadCount.value) {
        unreadCount.value = loadedUnread
      }
    }
  } catch {
    // Leave previous items visible on transient failure
  } finally {
    loading.value = false
  }
}

async function loadPreferences() {
  const store = useUserStore()
  const role = String(store?.user?.roleCode || '').toUpperCase()
  if (!store?.token || (role !== 'SCHOOL' && role !== 'COACH')) {
    return
  }
  prefsLoading.value = true
  try {
    const data = await alertGetPreferences()
    if (data && typeof data === 'object') {
      preferences.value = {
        autoForwardEnabled: Number(data.autoForwardEnabled) === 1 ? 1 : 0,
        cooldownHours: Number(data.cooldownHours) || 24,
      }
    }
  } catch {
    // Keep defaults silently
  } finally {
    prefsLoading.value = false
  }
}

async function savePreferences({ autoForwardEnabled, cooldownHours }) {
  prefsSaving.value = true
  try {
    const saved = await alertUpdatePreferences({
      autoForwardEnabled: Boolean(autoForwardEnabled),
      cooldownHours: Number(cooldownHours) || 24,
    })
    if (saved && typeof saved === 'object') {
      preferences.value = {
        autoForwardEnabled: Number(saved.autoForwardEnabled) === 1 ? 1 : 0,
        cooldownHours: Number(saved.cooldownHours) || 24,
      }
    }
    return preferences.value
  } finally {
    prefsSaving.value = false
  }
}

async function markRead(id) {
  if (!id) return
  await alertMarkRead(id)
  const target = items.value.find((item) => item.id === id)
  if (target && target.status === 'UNREAD') {
    target.status = 'READ'
    unreadCount.value = Math.max(0, unreadCount.value - 1)
    if (target.severity === 'HIGH') {
      highUnreadCount.value = Math.max(0, highUnreadCount.value - 1)
    }
  }
}

async function markAllRead() {
  await alertMarkAllRead()
  items.value = items.value.map((item) => (
    item.status === 'UNREAD' ? { ...item, status: 'READ' } : item
  ))
  unreadCount.value = 0
  highUnreadCount.value = 0
}

function handleSseEvent(evt) {
  if (!evt || !evt.event) return
  if (evt.event === 'connected') {
    connected.value = true
    backoffMs = 3000
    return
  }
  if (evt.event === 'alert.unread' && evt.data && typeof evt.data === 'object') {
    unreadCount.value = Number(evt.data.unreadCount) || 0
    highUnreadCount.value = Number(evt.data.highUnreadCount) || 0
    return
  }
  if (evt.event === 'alert.new' && evt.data && typeof evt.data === 'object') {
    const incoming = evt.data
    unreadCount.value += 1
    if (incoming.severity === 'HIGH') {
      highUnreadCount.value += 1
    }
    lastToastAlert.value = incoming
    if (!items.value.some((it) => it.id === incoming.id)) {
      items.value = [incoming, ...items.value].slice(0, 50)
      total.value += 1
    }
  }
}

function connectStream(sessionKey) {
  if (activeSubscribers <= 0 || sessionKey !== runningSessionKey) return
  if (typeof fetch !== 'function') return

  stopStream()
  const controller = new AbortController()
  abortController = controller

  void streamAlerts({
    onEvent: handleSseEvent,
    signal: controller.signal,
  })
    .then(() => {
      connected.value = false
      scheduleReconnect(sessionKey)
    })
    .catch((err) => {
      connected.value = false
      if (controller.signal.aborted) return
      if (err?.httpStatus === 401 || err?.httpStatus === 403) return
      scheduleReconnect(sessionKey)
    })
}

function scheduleReconnect(sessionKey) {
  if (activeSubscribers <= 0 || sessionKey !== runningSessionKey) return
  if (reconnectTimer !== null) return
  const delay = backoffMs
  backoffMs = Math.min(30_000, backoffMs * 2)
  reconnectTimer = globalThis.setTimeout(() => {
    reconnectTimer = null
    connectStream(sessionKey)
  }, delay)
}

function startAlertConnection() {
  const store = useUserStore()
  const nextKey = currentSessionKey(store)
  activeSubscribers += 1
  if (!nextKey) {
    stopStream()
    clearTimers()
    runningSessionKey = ''
    return
  }
  if (runningSessionKey === nextKey && pollTimer !== null) {
    return
  }
  runningSessionKey = nextKey
  backoffMs = 3000
  clearTimers()
  void refreshUnread()
  connectStream(nextKey)
  pollTimer = globalThis.setInterval(() => {
    void refreshUnread()
  }, 30_000)
}

function stopAlertConnection() {
  activeSubscribers = Math.max(0, activeSubscribers - 1)
  if (activeSubscribers === 0) {
    runningSessionKey = ''
    clearTimers()
    stopStream()
  }
}

export function useAlertCenter() {
  const store = useUserStore()
  const canConfigurePreferences = computed(() => {
    const role = String(store?.user?.roleCode || '').toUpperCase()
    return role === 'SCHOOL' || role === 'COACH'
  })

  return {
    unreadCount,
    highUnreadCount,
    items,
    total,
    loading,
    connected,
    statusFilter,
    typeFilter,
    preferences,
    prefsLoading,
    prefsSaving,
    lastToastAlert,
    canConfigurePreferences,
    refreshUnread,
    loadAlerts,
    loadPreferences,
    savePreferences,
    markRead,
    markAllRead,
    startAlertConnection,
    stopAlertConnection,
  }
}

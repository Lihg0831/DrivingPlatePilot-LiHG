import { appChildRoutes } from '@/router/routes'

const LAYOUT_CACHE_KEY = '__layout__/MainLayout'
const prewarmedKeys = new Set()
const pendingIdleIds = new Set()
const pendingTimerIds = new Set()

function normalizeAppPath(fullPath) {
  if (typeof fullPath !== 'string') return ''
  const bare = fullPath.split(/[?#]/)[0].trim()
  if (!bare) return ''
  const trimmed = bare.replace(/^\/+|\/+$/g, '')
  if (!trimmed) return ''
  return trimmed.startsWith('app/') ? trimmed.slice(4) : trimmed
}

function scheduleIdle(task) {
  if (typeof globalThis.requestIdleCallback === 'function') {
    const id = globalThis.requestIdleCallback(() => {
      pendingIdleIds.delete(id)
      task()
    })
    pendingIdleIds.add(id)
    return
  }
  const timerId = globalThis.setTimeout(() => {
    pendingTimerIds.delete(timerId)
    task()
  }, 0)
  pendingTimerIds.add(timerId)
}

export function useRoutePrewarm() {
  function prewarmMainLayout() {
    if (prewarmedKeys.has(LAYOUT_CACHE_KEY)) {
      return Promise.resolve(null)
    }
    prewarmedKeys.add(LAYOUT_CACHE_KEY)
    try {
      return Promise.resolve(import('@/layout/MainLayout.vue')).catch(() => null)
    } catch {
      return Promise.resolve(null)
    }
  }

  function prewarmRoute(fullPath) {
    const normalized = normalizeAppPath(fullPath)
    if (!normalized) return Promise.resolve(null)

    const matched = appChildRoutes.find((route) => route?.path === normalized)
    if (!matched || typeof matched.component !== 'function') {
      return Promise.resolve(null)
    }

    const cacheKey = `route:${matched.path}`
    if (prewarmedKeys.has(cacheKey)) {
      return Promise.resolve(null)
    }
    prewarmedKeys.add(cacheKey)

    try {
      return Promise.resolve(matched.component()).catch(() => null)
    } catch {
      return Promise.resolve(null)
    }
  }

  function prewarmRoleRoutes(roleCode) {
    const role = typeof roleCode === 'string' ? roleCode.trim().toUpperCase() : ''
    if (!role) return

    const targets = appChildRoutes.filter(
      (route) =>
        Array.isArray(route?.meta?.roles) &&
        route.meta.roles.includes(role) &&
        !prewarmedKeys.has(`route:${route.path}`),
    )
    if (!targets.length) return

    scheduleIdle(() => {
      for (const route of targets) {
        prewarmRoute(route.path)
      }
    })
  }

  function resetPrewarmCache() {
    prewarmedKeys.clear()
    for (const id of pendingIdleIds) {
      if (typeof globalThis.cancelIdleCallback === 'function') {
        globalThis.cancelIdleCallback(id)
      }
    }
    pendingIdleIds.clear()
    for (const timerId of pendingTimerIds) {
      globalThis.clearTimeout(timerId)
    }
    pendingTimerIds.clear()
  }

  return {
    prewarmMainLayout,
    prewarmRoute,
    prewarmRoleRoutes,
    resetPrewarmCache,
  }
}

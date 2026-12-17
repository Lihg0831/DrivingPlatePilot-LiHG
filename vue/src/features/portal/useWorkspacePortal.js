import { reactive } from 'vue'
import { defaultWorkspacePath } from '@/router'
import { appChildRoutes } from '@/router/routes'
import { formatRole } from '@/utils/labelMaps'
import { useRoutePrewarm } from '@/features/workspace/useRoutePrewarm'

const MIN_EXPAND_MS = 260
const READY_PULSE_MS = 60
const REVEAL_SWEEP_MS = 260
const SAFETY_TIMEOUT_MS = 1800

const WORKSPACE_ROLE_LABELS = {
  STUDENT: '学员工作台',
  COACH: '教练工作台',
  SCHOOL: '驾校工作台',
  ADMIN: '平台管理工作台',
}

const state = reactive({
  active: false,
  phase: 'idle',
  originX: 0,
  originY: 0,
  roleCode: '',
  roleLabel: '',
  targetTitle: '',
  revealReady: false,
})

let launchToken = 0
const activeTimers = new Set()

function normalizeRoleCode(roleCode) {
  return typeof roleCode === 'string' ? roleCode.trim().toUpperCase() : ''
}

function resolveRoleLabel(roleCode) {
  const normalized = normalizeRoleCode(roleCode)
  if (!normalized) return '工作台'
  if (WORKSPACE_ROLE_LABELS[normalized]) {
    return WORKSPACE_ROLE_LABELS[normalized]
  }
  const formatted = formatRole(normalized)
  if (formatted && formatted !== '—' && formatted !== normalized) {
    return `${formatted}工作台`
  }
  return '工作台'
}

function normalizeAppPath(fullPath) {
  if (typeof fullPath !== 'string') return ''
  const bare = fullPath.split(/[?#]/)[0].trim()
  if (!bare) return ''
  const trimmed = bare.replace(/^\/+|\/+$/g, '')
  if (!trimmed) return ''
  return trimmed.startsWith('app/') ? trimmed.slice(4) : trimmed
}

function resolveTargetTitle(targetPath) {
  const normalized = normalizeAppPath(targetPath)
  if (!normalized) return '工作台'
  const matched = appChildRoutes.find((route) => route?.path === normalized)
  return matched?.meta?.title || '工作台'
}

function resolveClickOrigin(event) {
  const fallbackX =
    typeof window !== 'undefined' && Number.isFinite(window.innerWidth) && window.innerWidth > 0
      ? Math.round(window.innerWidth / 2)
      : 640
  const fallbackY =
    typeof window !== 'undefined' && Number.isFinite(window.innerHeight) && window.innerHeight > 0
      ? Math.round(window.innerHeight / 2)
      : 360

  if (!event) {
    return { originX: fallbackX, originY: fallbackY }
  }

  const isKeyboardActivation =
    event.detail === 0 && event.clientX === 0 && event.clientY === 0

  if (
    !isKeyboardActivation &&
    typeof event.clientX === 'number' &&
    Number.isFinite(event.clientX) &&
    typeof event.clientY === 'number' &&
    Number.isFinite(event.clientY)
  ) {
    return {
      originX: Math.round(event.clientX),
      originY: Math.round(event.clientY),
    }
  }

  const targetEl = event.currentTarget || event.target
  if (targetEl && typeof targetEl.getBoundingClientRect === 'function') {
    const rect = targetEl.getBoundingClientRect()
    if (rect && (rect.width > 0 || rect.height > 0)) {
      return {
        originX: Math.round(rect.left + rect.width / 2),
        originY: Math.round(rect.top + rect.height / 2),
      }
    }
  }

  return { originX: fallbackX, originY: fallbackY }
}

function isReducedMotion() {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') {
    return false
  }
  return Boolean(window.matchMedia('(prefers-reduced-motion: reduce)').matches)
}

function isNonInteractiveEnvironment() {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') {
    return true
  }
  return typeof navigator !== 'undefined' && /jsdom/i.test(navigator.userAgent)
}

function scheduleTimer(callback, ms) {
  const id = globalThis.setTimeout(() => {
    activeTimers.delete(id)
    callback()
  }, ms)
  activeTimers.add(id)
  return id
}

function cancelTimer(id) {
  if (id == null) return
  if (activeTimers.has(id)) {
    activeTimers.delete(id)
    globalThis.clearTimeout(id)
  }
}

function waitMs(ms) {
  return new Promise((resolve) => {
    scheduleTimer(resolve, ms)
  })
}

function safePromise(fn) {
  try {
    return Promise.resolve(fn()).catch(() => null)
  } catch {
    return Promise.resolve(null)
  }
}

function safePush(router, targetPath) {
  try {
    return Promise.resolve(router.push(targetPath))
  } catch (error) {
    return Promise.reject(error)
  }
}

function isWorkspacePath(path) {
  return typeof path === 'string' && (path === '/app' || path.startsWith('/app/'))
}

function didFailWorkspaceNavigation(navResult, router) {
  const currentPath = router?.currentRoute?.value?.path
  if (typeof currentPath === 'string' && currentPath.length > 0 && !isWorkspacePath(currentPath)) {
    return true
  }
  if (navResult) {
    if (typeof currentPath === 'string' && currentPath.length > 0) {
      return false
    }
    const failureTargetPath = navResult?.to?.path
    if (typeof failureTargetPath === 'string' && isWorkspacePath(failureTargetPath)) {
      return false
    }
    return true
  }
  return false
}

function raceWithTimeout(workPromise, timeoutMs) {
  return new Promise((resolve, reject) => {
    let settled = false
    const timerId = scheduleTimer(() => {
      if (settled) return
      settled = true
      resolve({ timedOut: true })
    }, timeoutMs)

    Promise.resolve(workPromise).then(
      (value) => {
        if (settled) return
        settled = true
        cancelTimer(timerId)
        resolve({ timedOut: false, value })
      },
      (error) => {
        if (settled) return
        settled = true
        cancelTimer(timerId)
        reject(error)
      },
    )
  })
}

function clearAllTimers() {
  for (const id of activeTimers) {
    globalThis.clearTimeout(id)
  }
  activeTimers.clear()
}

export function useWorkspacePortal() {
  async function launchWorkspace({
    event,
    roleCode,
    targetPath,
    router,
    authenticated = true,
    forceMotion = false,
  } = {}) {
    if (!router || typeof router.push !== 'function') {
      return undefined
    }

    if (!authenticated) {
      return router.push({ path: '/login', query: { redirect: '/' } })
    }

    if (state.active) {
      return undefined
    }

    const normalizedRole = normalizeRoleCode(roleCode)
    const resolvedTargetPath = targetPath || defaultWorkspacePath(normalizedRole)

    if (isReducedMotion() || (!forceMotion && isNonInteractiveEnvironment())) {
      return router.push(resolvedTargetPath)
    }

    const token = ++launchToken
    const startedAt = Date.now()
    const { originX, originY } = resolveClickOrigin(event)

    state.active = true
    state.phase = 'expand'
    state.originX = originX
    state.originY = originY
    state.roleCode = normalizedRole
    state.roleLabel = resolveRoleLabel(normalizedRole)
    state.targetTitle = resolveTargetTitle(resolvedTargetPath)
    state.revealReady = false

    const { prewarmMainLayout, prewarmRoute } = useRoutePrewarm()

    try {
      const prewarmWork = Promise.allSettled([
        safePromise(() => prewarmMainLayout()),
        safePromise(() => prewarmRoute(resolvedTargetPath)),
      ])

      await raceWithTimeout(
        Promise.all([waitMs(MIN_EXPAND_MS), prewarmWork]),
        SAFETY_TIMEOUT_MS,
      )
      if (token !== launchToken) return undefined

      state.phase = 'ready'
      const elapsedMs = Math.max(0, Date.now() - startedAt)
      const pushTimeoutMs = Math.max(READY_PULSE_MS + 60, SAFETY_TIMEOUT_MS - elapsedMs)
      const pushPromise = safePush(router, resolvedTargetPath)
      const pulsePromise = waitMs(READY_PULSE_MS)

      const { timedOut, value } = await raceWithTimeout(
        Promise.all([pushPromise, pulsePromise]),
        pushTimeoutMs,
      )
      if (token !== launchToken) return undefined

      if (timedOut) {
        return undefined
      }

      const [navResult] = Array.isArray(value) ? value : [undefined]
      if (didFailWorkspaceNavigation(navResult, router)) {
        resetPortal()
        return undefined
      }

      state.revealReady = true
      state.phase = 'reveal'
      await waitMs(REVEAL_SWEEP_MS)
      return undefined
    } catch {
      if (token === launchToken) {
        state.revealReady = false
      }
      return undefined
    } finally {
      if (token === launchToken) {
        state.active = false
        state.phase = 'idle'
      }
    }
  }

  function consumeRevealFlag() {
    const ready = Boolean(state.revealReady)
    state.revealReady = false
    return ready
  }

  function resetPortal() {
    launchToken += 1
    clearAllTimers()
    state.active = false
    state.phase = 'idle'
    state.originX = 0
    state.originY = 0
    state.roleCode = ''
    state.roleLabel = ''
    state.targetTitle = ''
    state.revealReady = false
  }

  return {
    state,
    launchWorkspace,
    consumeRevealFlag,
    resetPortal,
  }
}

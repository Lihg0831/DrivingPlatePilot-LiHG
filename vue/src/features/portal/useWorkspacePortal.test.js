import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const prewarmMainLayoutMock = vi.fn()
const prewarmRouteMock = vi.fn()

vi.mock('@/features/workspace/useRoutePrewarm', () => ({
  useRoutePrewarm: () => ({
    prewarmMainLayout: prewarmMainLayoutMock,
    prewarmRoute: prewarmRouteMock,
  }),
}))

vi.mock('@/router/routes', () => ({
  default: [],
  routes: [],
  appChildRoutes: [
    { path: 'dashboard', name: 'Dashboard', meta: { title: '数据看板', roles: ['ADMIN', 'SCHOOL'] } },
    { path: 'my-students', name: 'CoachStudents', meta: { title: '我的学员', roles: ['COACH'] } },
    { path: 'appointments', name: 'Appointments', meta: { title: '练车预约', roles: ['ADMIN', 'SCHOOL', 'COACH', 'STUDENT'] } },
  ],
}))

function stubMatchMedia(matches) {
  vi.stubGlobal(
    'matchMedia',
    vi.fn().mockImplementation(() => ({
      matches,
      media: '(prefers-reduced-motion: reduce)',
      addListener: vi.fn(),
      removeListener: vi.fn(),
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
      dispatchEvent: vi.fn(),
    })),
  )
}

describe('useWorkspacePortal', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.useFakeTimers()
    prewarmMainLayoutMock.mockResolvedValue(null)
    prewarmRouteMock.mockResolvedValue(null)
    stubMatchMedia(false)
  })

  afterEach(async () => {
    const { useWorkspacePortal } = await import('./useWorkspacePortal')
    useWorkspacePortal().resetPortal()
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  it('bypasses overlay under prefers-reduced-motion: reduce and calls router.push(targetPath) directly', async () => {
    stubMatchMedia(true)
    const router = { push: vi.fn().mockResolvedValue(undefined) }
    const { useWorkspacePortal } = await import('./useWorkspacePortal')
    const { state, launchWorkspace, consumeRevealFlag } = useWorkspacePortal()

    await launchWorkspace({
      event: { clientX: 120, clientY: 48 },
      roleCode: 'STUDENT',
      targetPath: '/app/appointments',
      router,
      authenticated: true,
      forceMotion: true,
    })

    expect(router.push).toHaveBeenCalledTimes(1)
    expect(router.push).toHaveBeenCalledWith('/app/appointments')
    expect(prewarmMainLayoutMock).not.toHaveBeenCalled()
    expect(prewarmRouteMock).not.toHaveBeenCalled()
    expect(state.active).toBe(false)
    expect(state.phase).toBe('idle')
    expect(consumeRevealFlag()).toBe(false)
  })

  it('bypasses overlay cleanly in jsdom without forceMotion', async () => {
    const router = { push: vi.fn().mockResolvedValue(undefined) }
    const { useWorkspacePortal } = await import('./useWorkspacePortal')
    const { state, launchWorkspace } = useWorkspacePortal()

    await launchWorkspace({
      event: { clientX: 120, clientY: 48 },
      roleCode: 'COACH',
      targetPath: '/app/my-students',
      router,
      authenticated: true,
    })

    expect(router.push).toHaveBeenCalledTimes(1)
    expect(router.push).toHaveBeenCalledWith('/app/my-students')
    expect(prewarmMainLayoutMock).not.toHaveBeenCalled()
    expect(state.active).toBe(false)
    expect(state.phase).toBe('idle')
  })

  it('routes unauthenticated clicks directly to /login without activating overlay', async () => {
    const router = { push: vi.fn().mockResolvedValue(undefined) }
    const { useWorkspacePortal } = await import('./useWorkspacePortal')
    const { state, launchWorkspace } = useWorkspacePortal()

    await launchWorkspace({
      event: { clientX: 120, clientY: 48 },
      roleCode: '',
      targetPath: '/app/appointments',
      router,
      authenticated: false,
      forceMotion: true,
    })

    expect(router.push).toHaveBeenCalledTimes(1)
    expect(router.push).toHaveBeenCalledWith({ path: '/login', query: { redirect: '/' } })
    expect(prewarmMainLayoutMock).not.toHaveBeenCalled()
    expect(state.active).toBe(false)
    expect(state.phase).toBe('idle')
  })

  it('captures click origin, prewarms chunks, transitions expand -> ready -> reveal -> idle, and exposes one-shot reveal flag', async () => {
    const router = { push: vi.fn().mockResolvedValue(undefined) }
    const { useWorkspacePortal } = await import('./useWorkspacePortal')
    const { state, launchWorkspace, consumeRevealFlag } = useWorkspacePortal()

    const observedPhases = []
    const launchPromise = launchWorkspace({
      event: { clientX: 120, clientY: 48 },
      roleCode: 'STUDENT',
      targetPath: '/app/appointments',
      router,
      authenticated: true,
      forceMotion: true,
    })

    observedPhases.push(state.phase)
    expect(state.active).toBe(true)
    expect(state.phase).toBe('expand')
    expect(state.originX).toBe(120)
    expect(state.originY).toBe(48)
    expect(state.roleCode).toBe('STUDENT')
    expect(state.roleLabel).toBe('学员工作台')
    expect(state.targetTitle).toBe('练车预约')
    expect(prewarmMainLayoutMock).toHaveBeenCalledTimes(1)
    expect(prewarmRouteMock).toHaveBeenCalledWith('/app/appointments')

    await vi.advanceTimersByTimeAsync(260)
    observedPhases.push(state.phase)
    expect(state.phase).toBe('ready')
    expect(router.push).toHaveBeenCalledWith('/app/appointments')

    await vi.advanceTimersByTimeAsync(60)
    observedPhases.push(state.phase)
    expect(state.phase).toBe('reveal')
    expect(state.revealReady).toBe(true)

    await vi.advanceTimersByTimeAsync(260)
    await launchPromise
    observedPhases.push(state.phase)

    expect(observedPhases).toEqual(['expand', 'ready', 'reveal', 'idle'])
    expect(state.active).toBe(false)
    expect(state.phase).toBe('idle')
    expect(consumeRevealFlag()).toBe(true)
    expect(consumeRevealFlag()).toBe(false)
  })

  it('maps role labels for all four workbench roles and resolves bounding rect center on keyboard activation', async () => {
    const router = { push: vi.fn().mockResolvedValue(undefined) }
    const { useWorkspacePortal } = await import('./useWorkspacePortal')
    const { state, launchWorkspace, resetPortal } = useWorkspacePortal()

    const roleCases = [
      ['ADMIN', '/app/dashboard', '平台管理工作台', '数据看板'],
      ['SCHOOL', '/app/dashboard', '驾校工作台', '数据看板'],
      ['COACH', '/app/my-students', '教练工作台', '我的学员'],
      ['STUDENT', '/app/appointments', '学员工作台', '练车预约'],
    ]

    for (const [roleCode, targetPath, expectedLabel, expectedTitle] of roleCases) {
      resetPortal()
      const promise = launchWorkspace({
        event: {
          clientX: 0,
          clientY: 0,
          detail: 0,
          currentTarget: {
            getBoundingClientRect: () => ({ left: 100, top: 200, width: 80, height: 40 }),
          },
        },
        roleCode,
        targetPath,
        router,
        authenticated: true,
        forceMotion: true,
      })

      expect(state.originX).toBe(140)
      expect(state.originY).toBe(220)
      expect(state.roleLabel).toBe(expectedLabel)
      expect(state.targetTitle).toBe(expectedTitle)

      await vi.runAllTimersAsync()
      await promise
    }
  })

  it('ignores concurrent double-clicks while active === true', async () => {
    const router = { push: vi.fn().mockResolvedValue(undefined) }
    const { useWorkspacePortal } = await import('./useWorkspacePortal')
    const { state, launchWorkspace } = useWorkspacePortal()

    const first = launchWorkspace({
      event: { clientX: 120, clientY: 48 },
      roleCode: 'STUDENT',
      targetPath: '/app/appointments',
      router,
      authenticated: true,
      forceMotion: true,
    })

    expect(state.active).toBe(true)

    const second = launchWorkspace({
      event: { clientX: 300, clientY: 90 },
      roleCode: 'ADMIN',
      targetPath: '/app/dashboard',
      router,
      authenticated: true,
      forceMotion: true,
    })

    expect(state.originX).toBe(120)
    expect(state.originY).toBe(48)
    expect(state.roleCode).toBe('STUDENT')
    expect(prewarmMainLayoutMock).toHaveBeenCalledTimes(1)
    expect(prewarmRouteMock).toHaveBeenCalledTimes(1)

    await vi.runAllTimersAsync()
    await Promise.all([first, second])
    expect(router.push).toHaveBeenCalledTimes(1)
    expect(router.push).toHaveBeenCalledWith('/app/appointments')
  })

  it('resets active = false and phase = idle inside finally if router.push rejects', async () => {
    const router = { push: vi.fn().mockRejectedValue(new Error('navigation aborted')) }
    const { useWorkspacePortal } = await import('./useWorkspacePortal')
    const { state, launchWorkspace, consumeRevealFlag } = useWorkspacePortal()

    const launchPromise = launchWorkspace({
      event: { clientX: 120, clientY: 48 },
      roleCode: 'STUDENT',
      targetPath: '/app/appointments',
      router,
      authenticated: true,
      forceMotion: true,
    })

    await vi.runAllTimersAsync()
    await expect(launchPromise).resolves.toBeUndefined()

    expect(router.push).toHaveBeenCalledTimes(1)
    expect(state.active).toBe(false)
    expect(state.phase).toBe('idle')
    expect(consumeRevealFlag()).toBe(false)
  })

  it('hits 1800ms safety cap when prewarm stalls and still completes navigation and clears overlay', async () => {
    prewarmMainLayoutMock.mockReturnValue(new Promise(() => {}))
    prewarmRouteMock.mockReturnValue(new Promise(() => {}))
    const router = { push: vi.fn().mockResolvedValue(undefined) }
    const { useWorkspacePortal } = await import('./useWorkspacePortal')
    const { state, launchWorkspace, consumeRevealFlag } = useWorkspacePortal()

    const launchPromise = launchWorkspace({
      event: { clientX: 120, clientY: 48 },
      roleCode: 'ADMIN',
      targetPath: '/app/dashboard',
      router,
      authenticated: true,
      forceMotion: true,
    })

    await vi.advanceTimersByTimeAsync(1700)
    expect(state.active).toBe(true)
    expect(state.phase).toBe('expand')
    expect(router.push).not.toHaveBeenCalled()

    await vi.advanceTimersByTimeAsync(100)
    expect(state.phase).toBe('ready')
    expect(router.push).toHaveBeenCalledWith('/app/dashboard')

    await vi.runAllTimersAsync()
    await launchPromise

    expect(state.active).toBe(false)
    expect(state.phase).toBe('idle')
    expect(consumeRevealFlag()).toBe(true)
  })

  it('clears overlay inside finally if router.push stalls past 1800ms safety timeout', async () => {
    const router = { push: vi.fn().mockImplementation(() => new Promise(() => {})) }
    const { useWorkspacePortal } = await import('./useWorkspacePortal')
    const { state, launchWorkspace, consumeRevealFlag } = useWorkspacePortal()

    const launchPromise = launchWorkspace({
      event: { clientX: 120, clientY: 48 },
      roleCode: 'SCHOOL',
      targetPath: '/app/dashboard',
      router,
      authenticated: true,
      forceMotion: true,
    })

    await vi.advanceTimersByTimeAsync(260)
    expect(state.phase).toBe('ready')
    expect(router.push).toHaveBeenCalledWith('/app/dashboard')

    await vi.advanceTimersByTimeAsync(1540)
    await launchPromise

    expect(state.active).toBe(false)
    expect(state.phase).toBe('idle')
    expect(consumeRevealFlag()).toBe(false)
  })

  it('aborts reveal and resets portal cleanly when router.push redirects to /login outside /app', async () => {
    const currentRoute = { value: { path: '/' } }
    const router = {
      currentRoute,
      push: vi.fn().mockImplementation(async () => {
        currentRoute.value = { path: '/login' }
        return {
          type: 8,
          from: { path: '/' },
          to: { path: '/login' },
        }
      }),
    }
    const { useWorkspacePortal } = await import('./useWorkspacePortal')
    const { state, launchWorkspace, consumeRevealFlag } = useWorkspacePortal()

    const observedPhases = []
    const launchPromise = launchWorkspace({
      event: { clientX: 120, clientY: 48 },
      roleCode: 'ADMIN',
      targetPath: '/app/dashboard',
      router,
      authenticated: true,
      forceMotion: true,
    })

    observedPhases.push(state.phase)
    await vi.advanceTimersByTimeAsync(260)
    observedPhases.push(state.phase)
    await vi.advanceTimersByTimeAsync(60)
    observedPhases.push(state.phase)
    await launchPromise

    expect(observedPhases).toEqual(['expand', 'ready', 'idle'])
    expect(state.active).toBe(false)
    expect(state.phase).toBe('idle')
    expect(state.revealReady).toBe(false)
    expect(consumeRevealFlag()).toBe(false)
  })

  it('still plays reveal when router redirects inside /app workspace (e.g. role fallback)', async () => {
    const currentRoute = { value: { path: '/' } }
    const router = {
      currentRoute,
      push: vi.fn().mockImplementation(async () => {
        currentRoute.value = { path: '/app/appointments' }
        return {
          type: 8,
          from: { path: '/' },
          to: { path: '/app/appointments' },
        }
      }),
    }
    const { useWorkspacePortal } = await import('./useWorkspacePortal')
    const { state, launchWorkspace, consumeRevealFlag } = useWorkspacePortal()

    const launchPromise = launchWorkspace({
      event: { clientX: 120, clientY: 48 },
      roleCode: 'STUDENT',
      targetPath: '/app/dashboard',
      router,
      authenticated: true,
      forceMotion: true,
    })

    await vi.advanceTimersByTimeAsync(320)
    expect(state.phase).toBe('reveal')
    expect(state.revealReady).toBe(true)

    await vi.advanceTimersByTimeAsync(260)
    await launchPromise
    expect(state.active).toBe(false)
    expect(consumeRevealFlag()).toBe(true)
  })
})

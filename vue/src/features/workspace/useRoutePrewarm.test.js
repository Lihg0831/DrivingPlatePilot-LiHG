import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const dashboardLoader = vi.fn(() => Promise.resolve({ default: {} }))
const schoolsLoader = vi.fn(() => Promise.resolve({ default: {} }))
const studentLoader = vi.fn(() => Promise.resolve({ default: {} }))
const brokenLoader = vi.fn(() => Promise.reject(new Error('chunk load failed')))
const mainLayoutSpy = vi.fn()

vi.mock('@/layout/MainLayout.vue', () => {
  mainLayoutSpy()
  return { default: {} }
})

vi.mock('@/router/routes', () => ({
  appChildRoutes: [
    { path: 'dashboard', name: 'Dashboard', component: dashboardLoader, meta: { title: '数据看板', roles: ['ADMIN', 'SCHOOL'] } },
    { path: 'schools', name: 'Schools', component: schoolsLoader, meta: { title: '驾校管理', roles: ['ADMIN'] } },
    { path: 'my-driving', name: 'MyDriving', component: studentLoader, meta: { title: '我的学车', roles: ['STUDENT'] } },
    { path: 'broken', name: 'Broken', component: brokenLoader, meta: { title: '异常路由', roles: ['COACH'] } },
  ],
}))

describe('useRoutePrewarm', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  afterEach(() => {
    vi.useRealTimers()
    vi.unstubAllGlobals()
  })

  it('prewarms MainLayout once until resetPrewarmCache is called', async () => {
    const { useRoutePrewarm } = await import('./useRoutePrewarm')
    const { prewarmMainLayout, resetPrewarmCache } = useRoutePrewarm()
    resetPrewarmCache()

    await expect(prewarmMainLayout()).resolves.not.toThrow()
    await expect(prewarmMainLayout()).resolves.not.toThrow()
    expect(mainLayoutSpy).toHaveBeenCalledTimes(1)
  })

  it('matches appChildRoutes, deduplicates repeat calls, handles unknown paths, and swallows loader rejections', async () => {
    const { useRoutePrewarm } = await import('./useRoutePrewarm')
    const { prewarmRoute, resetPrewarmCache } = useRoutePrewarm()
    resetPrewarmCache()

    await prewarmRoute('/app/dashboard')
    await prewarmRoute('/app/dashboard?tab=overview')
    await prewarmRoute('dashboard')
    expect(dashboardLoader).toHaveBeenCalledTimes(1)

    await expect(prewarmRoute('/app/non-existent')).resolves.not.toThrow()
    await expect(prewarmRoute('')).resolves.not.toThrow()

    await expect(prewarmRoute('/app/broken')).resolves.not.toThrow()
    expect(brokenLoader).toHaveBeenCalledTimes(1)

    resetPrewarmCache()
    await prewarmRoute('/app/dashboard')
    expect(dashboardLoader).toHaveBeenCalledTimes(2)
  })

  it('prewarmRoleRoutes schedules via requestIdleCallback and filters strictly by role', async () => {
    const idleQueue = []
    vi.stubGlobal('requestIdleCallback', vi.fn((cb) => {
      idleQueue.push(cb)
      return idleQueue.length
    }))
    vi.stubGlobal('cancelIdleCallback', vi.fn())

    const { useRoutePrewarm } = await import('./useRoutePrewarm')
    const { prewarmRoleRoutes, resetPrewarmCache } = useRoutePrewarm()
    resetPrewarmCache()

    prewarmRoleRoutes('SCHOOL')
    expect(window.requestIdleCallback).toHaveBeenCalledTimes(1)
    expect(dashboardLoader).not.toHaveBeenCalled()

    idleQueue.forEach((cb) => cb())
    await Promise.resolve()

    expect(dashboardLoader).toHaveBeenCalledTimes(1)
    expect(schoolsLoader).not.toHaveBeenCalled()
    expect(studentLoader).not.toHaveBeenCalled()
  })

  it('falls back to setTimeout when requestIdleCallback is unavailable', async () => {
    vi.useFakeTimers()
    vi.stubGlobal('requestIdleCallback', undefined)

    const { useRoutePrewarm } = await import('./useRoutePrewarm')
    const { prewarmRoleRoutes, resetPrewarmCache } = useRoutePrewarm()
    resetPrewarmCache()

    prewarmRoleRoutes('STUDENT')
    expect(studentLoader).not.toHaveBeenCalled()

    await vi.runAllTimersAsync()
    expect(studentLoader).toHaveBeenCalledTimes(1)
    expect(dashboardLoader).not.toHaveBeenCalled()
    expect(schoolsLoader).not.toHaveBeenCalled()
  })
})

import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const userStore = vi.hoisted(() => ({
  token: '',
  user: null,
  loadProfile: vi.fn(),
  clearAuth: vi.fn(),
}))

vi.mock('@/stores/user', () => ({
  useUserStore: () => userStore,
}))

import router from './index'
import routes, { appChildRoutes } from './routes'

describe('Router 404 fallback & menu group contract (AC-S1-01)', () => {
  beforeEach(async () => {
    vi.stubGlobal('scrollTo', vi.fn())
    setActivePinia(createPinia())
    userStore.token = ''
    userStore.user = null
    userStore.loadProfile.mockReset()
    userStore.clearAuth.mockReset()
    await router.replace('/')
  }, 30000)

  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('appends public NotFound catch-all route at the very end of top-level routes', () => {
    const lastRoute = routes.at(-1)
    expect(lastRoute).toMatchObject({
      path: '/:pathMatch(.*)*',
      name: 'NotFound',
      meta: { public: true },
    })
    expect(typeof lastRoute.component).toBe('function')
  })

  it('preserves the 4 contiguous semantic groups of appChildRoutes untouched', () => {
    const groups = []
    for (const item of appChildRoutes) {
      const group = item.meta?.group
      expect(group).toBeTruthy()
      if (groups.at(-1) !== group) {
        expect(groups).not.toContain(group)
        groups.push(group)
      }
    }
    expect(groups).toEqual(['概览与智能', '教学与招生', '考试与题库', '平台与治理'])
  })

  it.each([
    '/does-not-exist',
    '/a/b/c/unknown',
    '/app/non-existent-module',
  ])('matches unknown path %s to public NotFound for guests without redirecting to login', async (unknownPath) => {
    await router.push(unknownPath)

    expect(router.currentRoute.value.name).toBe('NotFound')
    expect(router.currentRoute.value.fullPath).toBe(unknownPath)
  })

  it('matches unknown path to NotFound for authenticated users too', async () => {
    userStore.token = 'student-token'
    userStore.user = { id: 7, roleCode: 'STUDENT' }

    await router.push('/app/unknown-feature')

    expect(router.currentRoute.value.name).toBe('NotFound')
    expect(router.currentRoute.value.fullPath).toBe('/app/unknown-feature')
  })

  it('does not hijack existing public or authenticated workspace routes', async () => {
    await router.push('/login')
    expect(router.currentRoute.value.name).toBe('Login')

    userStore.token = 'student-token'
    userStore.user = { id: 7, roleCode: 'STUDENT' }
    await router.push('/app/my-driving')
    expect(router.currentRoute.value.name).toBe('MyDriving')
  })
})

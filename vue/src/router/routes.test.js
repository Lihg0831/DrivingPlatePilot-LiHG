import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const userStore = vi.hoisted(() => ({
  token: '',
  refreshToken: '',
  user: null,
  loadProfile: vi.fn(),
  clearAuth: vi.fn(),
}))

const ensureFreshAccessTokenMock = vi.hoisted(() => vi.fn())

vi.mock('@/stores/user', () => ({
  useUserStore: () => userStore,
}))

vi.mock('@/api/authSession', () => ({
  ensureFreshAccessToken: ensureFreshAccessTokenMock,
}))

import router from './index'
import routes, { appChildRoutes } from './routes'

describe('Router 404 fallback & menu group contract (AC-S1-01)', () => {
  beforeEach(async () => {
    vi.stubGlobal('scrollTo', vi.fn())
    setActivePinia(createPinia())
    userStore.token = ''
    userStore.refreshToken = ''
    userStore.user = null
    userStore.loadProfile.mockReset()
    userStore.clearAuth.mockReset()
    ensureFreshAccessTokenMock.mockReset()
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
  }, 30000)

  it('registers /app/audit-logs inside 平台与治理 for ADMIN & SCHOOL and restores cold-start sessions via refreshToken', async () => {
    const auditRoute = appChildRoutes.find((r) => r.path === 'audit-logs')
    expect(auditRoute).toMatchObject({
      path: 'audit-logs',
      name: 'AuditAndModeration',
      meta: {
        title: '审计与风控',
        roles: ['ADMIN', 'SCHOOL'],
        group: '平台与治理',
        icon: 'ShieldCheck',
      },
    })

    // Cold-start recovery: access token missing, 7-day refreshToken present -> silent refresh before loadProfile
    userStore.token = ''
    userStore.refreshToken = 'rt-7days'
    userStore.user = null
    ensureFreshAccessTokenMock.mockImplementationOnce(async () => {
      userStore.token = 'recovered-jwt'
      return 'recovered-jwt'
    })
    userStore.loadProfile.mockImplementationOnce(async () => {
      userStore.user = { id: 1, roleCode: 'ADMIN' }
    })

    await router.push('/app/audit-logs')
    expect(ensureFreshAccessTokenMock).toHaveBeenCalledTimes(1)
    expect(userStore.loadProfile).toHaveBeenCalledTimes(1)
    expect(router.currentRoute.value.name).toBe('AuditAndModeration')
  }, 30000)

  it('registers /app/subject2-sim in 考试与题库 and public /subject2-sim before NotFound', async () => {
    const simRoute = appChildRoutes.find((r) => r.path === 'subject2-sim')
    expect(simRoute).toMatchObject({
      path: 'subject2-sim',
      name: 'Subject2Sim',
      meta: {
        title: '科二点位模拟',
        roles: ['STUDENT', 'COACH', 'SCHOOL', 'ADMIN'],
        group: '考试与题库',
        icon: 'Compass',
      },
    })

    const publicSimIdx = routes.findIndex((r) => r.path === '/subject2-sim')
    const notFoundIdx = routes.findIndex((r) => r.name === 'NotFound')
    expect(publicSimIdx).toBeGreaterThanOrEqual(0)
    expect(publicSimIdx).toBeLessThan(notFoundIdx)
    expect(routes[publicSimIdx]).toMatchObject({
      path: '/subject2-sim',
      name: 'PublicSubject2Sim',
      meta: { public: true },
    })

    userStore.token = ''
    userStore.user = null
    await router.push('/subject2-sim')
    expect(router.currentRoute.value.name).toBe('PublicSubject2Sim')
  }, 30000)

  it('registers public /legal/privacy and /legal/terms before NotFound', async () => {
    const notFoundIdx = routes.findIndex((r) => r.name === 'NotFound')
    const privacyIdx = routes.findIndex((r) => r.path === '/legal/privacy')
    const termsIdx = routes.findIndex((r) => r.path === '/legal/terms')
    expect(privacyIdx).toBeGreaterThanOrEqual(0)
    expect(termsIdx).toBeGreaterThanOrEqual(0)
    expect(privacyIdx).toBeLessThan(notFoundIdx)
    expect(termsIdx).toBeLessThan(notFoundIdx)

    userStore.token = ''
    userStore.user = null
    await router.push('/legal/privacy')
    expect(router.currentRoute.value.name).toBe('LegalPrivacy')
    await router.push('/legal/terms')
    expect(router.currentRoute.value.name).toBe('LegalTerms')
  }, 30000)
})

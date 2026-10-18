import { createPinia, setActivePinia } from 'pinia'
import { beforeEach, describe, expect, it, vi } from 'vitest'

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

function routeForRole(role) {
  userStore.token = 'role-token'
  userStore.user = { id: 1, roleCode: role }
  return router.push('/app/intelligent-assistant')
}

describe('RoleAgentWorkspace route', () => {
  beforeEach(async () => {
    setActivePinia(createPinia())
    userStore.token = ''
    userStore.user = null
    userStore.loadProfile.mockReset()
    userStore.clearAuth.mockReset()
    await router.replace('/')
  }, 30000)

  it('declares the protected intelligent assistant route for exactly admin, school, and coach roles', () => {
    const route = router.getRoutes().find((entry) => entry.name === 'RoleAgentWorkspace')

    expect(route).toMatchObject({
      path: '/app/intelligent-assistant',
      meta: { title: '智能助手', roles: ['ADMIN', 'SCHOOL', 'COACH'] },
    })
    expect(route.meta.roles).toEqual(['ADMIN', 'SCHOOL', 'COACH'])
  })

  it.each(['ADMIN', 'SCHOOL', 'COACH'])('allows %s to enter the workspace', async (role) => {
    await routeForRole(role)

    expect(router.currentRoute.value.name).toBe('RoleAgentWorkspace')
  })

  it('redirects students away from the workspace', async () => {
    await routeForRole('STUDENT')

    expect(router.currentRoute.value.path).toBe('/app/appointments')
  })

  it('redirects unauthenticated access to login', async () => {
    await router.push('/app/intelligent-assistant')

    expect(router.currentRoute.value.name).toBe('Login')
    expect(router.currentRoute.value.query.redirect).toBe('/app/intelligent-assistant')
  })
})

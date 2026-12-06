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
import routes from './routes'

function routeForRole(role) {
  userStore.token = 'role-token'
  userStore.user = { id: 1, roleCode: role }
  return router.push('/app/agent-model-settings')
}

describe('AgentModelSettings route', () => {
  beforeEach(async () => {
    setActivePinia(createPinia())
    userStore.token = ''
    userStore.user = null
    userStore.loadProfile.mockReset()
    userStore.clearAuth.mockReset()
    await router.replace('/')
  }, 30000)

  it('declares AgentModelSettings in router-free routes.js for ADMIN only', () => {
    const appRoute = routes.find((entry) => entry.path === '/app')
    const child = appRoute?.children?.find((entry) => entry.name === 'AgentModelSettings')

    expect(child).toMatchObject({
      path: 'agent-model-settings',
      name: 'AgentModelSettings',
      meta: { title: 'Agent 模型配置', roles: ['ADMIN'] },
    })
  })

  it('allows ADMIN to enter AgentModelSettings', async () => {
    await routeForRole('ADMIN')

    expect(router.currentRoute.value.name).toBe('AgentModelSettings')
  })

  it.each([
    ['SCHOOL', '/app/dashboard'],
    ['COACH', '/app/my-students'],
    ['STUDENT', '/app/appointments'],
  ])('redirects %s away from AgentModelSettings to %s', async (role, fallbackPath) => {
    await routeForRole(role)

    expect(router.currentRoute.value.path).toBe(fallbackPath)
  })

  it('redirects unauthenticated access to login', async () => {
    await router.push('/app/agent-model-settings')

    expect(router.currentRoute.value.name).toBe('Login')
    expect(router.currentRoute.value.query.redirect).toBe('/app/agent-model-settings')
  })
})

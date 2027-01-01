import { createPinia, setActivePinia } from 'pinia'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import SandboxRoleBar from './SandboxRoleBar.vue'

const mocks = vi.hoisted(() => ({
  router: { push: vi.fn().mockResolvedValue(undefined) },
  sandboxApi: {
    switchSandboxRole: vi.fn(),
    resetSandboxData: vi.fn(),
  },
  userStore: null,
  chatStore: {
    resetAll: vi.fn(),
    disconnect: vi.fn(),
  },
  resetGlobalAgentRunTracker: vi.fn(),
  resetAlertCenterState: vi.fn(),
  message: {
    success: vi.fn(),
    error: vi.fn(),
  },
}))

vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal()),
  useRouter: () => mocks.router,
}))

vi.mock('@/api/sandbox', () => mocks.sandboxApi)

vi.mock('@/stores/user', () => ({
  useUserStore: () => mocks.userStore,
}))

vi.mock('@/stores/chat', () => ({
  useChatStore: () => mocks.chatStore,
}))

vi.mock('@/features/agent/useGlobalAgentRunTracker', () => ({
  resetGlobalAgentRunTracker: mocks.resetGlobalAgentRunTracker,
}))

vi.mock('@/features/alerts/useAlertCenter', () => ({
  resetAlertCenterState: mocks.resetAlertCenterState,
}))

vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: mocks.message,
}))

enableAutoUnmount(afterEach)

describe('SandboxRoleBar.vue (AC-S5-09 / AC-S5-10)', () => {
  let pinia
  beforeEach(() => {
    vi.clearAllMocks()
    vi.unstubAllEnvs()
    vi.unstubAllGlobals()
    pinia = createPinia()
    setActivePinia(pinia)
    mocks.userStore = reactive({
      token: '',
      refreshToken: '',
      user: null,
      setAuth: vi.fn((t, u, rt) => {
        mocks.userStore.token = t
        mocks.userStore.user = u
        mocks.userStore.refreshToken = rt
      }),
      clearAuth: vi.fn(() => {
        mocks.userStore.token = ''
        mocks.userStore.user = null
        mocks.userStore.refreshToken = ''
      }),
    })
  })

  afterEach(() => {
    vi.unstubAllEnvs()
    vi.unstubAllGlobals()
  })

  it('makes zero network requests and renders zero DOM when DEV is false and VITE_SANDBOX_ENABLED is not true', async () => {
    vi.stubEnv('DEV', false)
    vi.stubEnv('VITE_SANDBOX_ENABLED', 'false')
    const fetchMock = vi.fn()
    vi.stubGlobal('fetch', fetchMock)

    const wrapper = mount(SandboxRoleBar, { global: { plugins: [pinia] } })
    await flushPromises()

    expect(fetchMock).not.toHaveBeenCalled()
    expect(wrapper.find('[data-testid="sandbox-role-bar"]').exists()).toBe(false)
    expect(wrapper.html()).toBe('<!--v-if-->')
  })

  it('stays hidden when /api/actuator/info does not report sandbox.enabled=true', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({}),
    })
    vi.stubGlobal('fetch', fetchMock)

    const wrapper = mount(SandboxRoleBar, { global: { plugins: [pinia] } })
    await flushPromises()

    expect(fetchMock).toHaveBeenCalledWith('/api/actuator/info', expect.any(Object))
    expect(wrapper.find('[data-testid="sandbox-role-bar"]').exists()).toBe(false)
  })

  it('renders 5-role bar when sandbox is enabled and cleanly clears auth/WS/trackers on role switch', async () => {
    const fetchMock = vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({ sandbox: { enabled: true } }),
    })
    vi.stubGlobal('fetch', fetchMock)

    const wrapper = mount(SandboxRoleBar, { global: { plugins: [pinia] } })
    await flushPromises()

    expect(wrapper.find('[data-testid="sandbox-role-bar"]').exists()).toBe(true)

    const targets = [
      { code: 'STUDENT', route: '/app/my-driving', guest: false },
      { code: 'COACH', route: '/app/my-students', guest: false },
      { code: 'SCHOOL', route: '/app/dashboard', guest: false },
      { code: 'ADMIN', route: '/app/dashboard', guest: false },
      { code: 'GUEST', route: '/', guest: true },
    ]

    for (const target of targets) {
      mocks.sandboxApi.switchSandboxRole.mockResolvedValueOnce({
        roleCode: target.code,
        guest: target.guest,
        token: target.guest ? null : `jwt-${target.code}`,
        refreshToken: target.guest ? null : `rt-${target.code}`,
        user: target.guest ? null : { id: 10, roleCode: target.code, nickname: target.code },
        defaultRoute: target.route,
      })

      await wrapper.get(`[data-testid="sandbox-role-${target.code}"]`).trigger('click')
      await flushPromises()

      expect(mocks.chatStore.resetAll).toHaveBeenCalled()
      expect(mocks.userStore.clearAuth).toHaveBeenCalled()
      expect(mocks.resetGlobalAgentRunTracker).toHaveBeenCalled()
      expect(mocks.resetAlertCenterState).toHaveBeenCalled()
      expect(mocks.sandboxApi.switchSandboxRole).toHaveBeenLastCalledWith(target.code)

      if (target.guest) {
        expect(mocks.userStore.token).toBe('')
      } else {
        expect(mocks.userStore.setAuth).toHaveBeenLastCalledWith(
          `jwt-${target.code}`,
          expect.objectContaining({ roleCode: target.code }),
          `rt-${target.code}`,
        )
      }
      expect(mocks.router.push).toHaveBeenLastCalledWith(target.route)
    }
  })

  it('resets sandbox data via inline confirmation, clears session, and navigates home', async () => {
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({
      ok: true,
      json: async () => ({ sandbox: { enabled: true } }),
    }))
    mocks.sandboxApi.resetSandboxData.mockResolvedValue({
      reset: true,
      message: '沙箱演示数据已重置',
    })

    const wrapper = mount(SandboxRoleBar, { global: { plugins: [pinia] } })
    await flushPromises()

    await wrapper.get('[data-testid="sandbox-reset-btn"]').trigger('click')
    expect(wrapper.find('[data-testid="sandbox-reset-confirm-group"]').exists()).toBe(true)

    await wrapper.get('[data-testid="sandbox-reset-confirm-btn"]').trigger('click')
    await flushPromises()

    expect(mocks.sandboxApi.resetSandboxData).toHaveBeenCalledTimes(1)
    expect(mocks.chatStore.resetAll).toHaveBeenCalled()
    expect(mocks.userStore.clearAuth).toHaveBeenCalled()
    expect(mocks.message.success).toHaveBeenCalledWith('沙箱演示数据已重置')
    expect(mocks.router.push).toHaveBeenLastCalledWith('/')
  })
})

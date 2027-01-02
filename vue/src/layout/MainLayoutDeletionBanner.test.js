import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import MainLayout from './MainLayout.vue'

const mocks = vi.hoisted(() => ({
  route: { path: '/app/my-driving', fullPath: '/app/my-driving', meta: { title: '我的学车' } },
  router: { push: vi.fn() },
  store: {
    token: 'test-token',
    user: { id: 1, nickname: '测试学员', roleCode: 'STUDENT' },
    clearAuth: vi.fn(),
  },
  getDeletionStatus: vi.fn(),
  cancelAccountDeletion: vi.fn(),
  messageSuccess: vi.fn(),
}))

vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal()),
  useRoute: () => mocks.route,
  useRouter: () => mocks.router,
}))

vi.mock('@/stores/user', () => ({ useUserStore: () => mocks.store }))
vi.mock('@/api/compliance', () => ({
  getDeletionStatus: mocks.getDeletionStatus,
  cancelAccountDeletion: mocks.cancelAccountDeletion,
}))
vi.mock('@/api/alerts', () => ({
  alertsPage: vi.fn().mockResolvedValue({ records: [], total: 0 }),
  alertsUnreadCount: vi.fn().mockResolvedValue({ unreadCount: 0, highUnreadCount: 0 }),
  streamAlerts: vi.fn(() => new Promise(() => {})),
}))
vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: { success: mocks.messageSuccess, error: vi.fn() },
}))

const stubs = {
  RouterView: true,
  UserProfileDialog: { template: '<div />', props: ['open'] },
  AlertCenterDrawer: { template: '<div />', props: ['open'] },
  MobileBottomTabBar: { template: '<div />' },
}

describe('MainLayout account deletion cooldown banner (FEAT-04)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.stubGlobal('matchMedia', vi.fn(() => ({
      matches: false,
      media: '(max-width: 900px)',
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
    })))
  })

  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('renders cooldown banner when status is PENDING_COOLDOWN and cancels via one-click button', async () => {
    mocks.getDeletionStatus.mockResolvedValueOnce({
      status: 'PENDING_COOLDOWN',
      cooldownUntil: '2027-01-09 10:00:00',
    })
    mocks.cancelAccountDeletion.mockResolvedValueOnce({ status: 'CANCELLED' })

    const wrapper = mount(MainLayout, { global: { stubs } })
    await flushPromises()

    const banner = wrapper.find('[data-testid="workspace-deletion-cooldown-banner"]')
    expect(banner.exists()).toBe(true)
    expect(banner.text()).toContain('2027-01-09 10:00:00')

    await wrapper.get('[data-testid="workspace-deletion-cancel-btn"]').trigger('click')
    await flushPromises()

    expect(mocks.cancelAccountDeletion).toHaveBeenCalledOnce()
    expect(wrapper.find('[data-testid="workspace-deletion-cooldown-banner"]').exists()).toBe(false)
    expect(mocks.messageSuccess).toHaveBeenCalled()
  })

  it('fails silently without rendering banner when getDeletionStatus rejects', async () => {
    mocks.getDeletionStatus.mockRejectedValueOnce(new Error('network error'))

    const wrapper = mount(MainLayout, { global: { stubs } })
    await flushPromises()

    expect(wrapper.find('[data-testid="workspace-deletion-cooldown-banner"]').exists()).toBe(false)
  })
})

import { enableAutoUnmount, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { nextTick, reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import MobileBottomTabBar from './MobileBottomTabBar.vue'

const mocks = vi.hoisted(() => ({
  route: { path: '/', fullPath: '/' },
  router: { push: vi.fn() },
  userStore: {
    token: '',
    user: null,
    logout: vi.fn(),
    clearAuth: vi.fn(),
  },
  chatStore: {
    totalUnreadBadge: 0,
    totalChatUnread: 0,
  },
}))

vi.mock('vue-router', () => ({
  useRoute: () => mocks.route,
  useRouter: () => mocks.router,
}))

vi.mock('@/stores/user', () => ({
  useUserStore: () => reactive(mocks.userStore),
}))

vi.mock('@/stores/chat', () => ({
  useChatStore: () => reactive(mocks.chatStore),
}))

enableAutoUnmount(afterEach)

afterEach(() => {
  document.body.innerHTML = ''
})

describe('MobileBottomTabBar', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    setActivePinia(createPinia())
    mocks.route.path = '/'
    mocks.route.fullPath = '/'
    mocks.userStore.token = ''
    mocks.userStore.user = null
    mocks.chatStore.totalUnreadBadge = 0
    mocks.chatStore.totalChatUnread = 0
  })

  it('renders 5 primary tabs and routes guest users appropriately', async () => {
    const wrapper = mount(MobileBottomTabBar, { attachTo: document.body })
    expect(wrapper.find('[data-testid="mobile-tab-home"]').text()).toContain('首页')
    expect(wrapper.find('[data-testid="mobile-tab-practice"]').text()).toContain('刷题模拟')
    expect(wrapper.find('[data-testid="mobile-tab-appointments"]').text()).toContain('约车报考')
    expect(wrapper.find('[data-testid="mobile-tab-messages"]').text()).toContain('消息')
    expect(wrapper.find('[data-testid="mobile-tab-mine"]').text()).toContain('我的')

    await wrapper.get('[data-testid="mobile-tab-practice"]').trigger('click')
    expect(mocks.router.push).toHaveBeenCalledWith('/subject2-sim')

    await wrapper.get('[data-testid="mobile-tab-appointments"]').trigger('click')
    expect(mocks.router.push).toHaveBeenCalledWith('/login?redirect=%2Fapp%2Fappointments')

    await wrapper.get('[data-testid="mobile-tab-mine"]').trigger('click')
    await nextTick()
    expect(document.body.querySelector('[data-testid="mobile-mine-drawer"]')).not.toBeNull()
    expect(document.body.querySelector('[data-testid="mobile-drawer-link-login"]')).not.toBeNull()
  })

  it('routes STUDENT to /app/mock-exam, shows unread message badge, and emits workspace actions from drawer', async () => {
    mocks.userStore.token = 'stu-jwt'
    mocks.userStore.user = { id: 12, nickname: '小王', roleCode: 'STUDENT' }
    mocks.chatStore.totalUnreadBadge = 5

    const wrapper = mount(MobileBottomTabBar, {
      props: { inWorkspace: true },
      attachTo: document.body,
    })

    expect(wrapper.get('[data-testid="mobile-tab-messages-badge"]').text()).toBe('5')

    await wrapper.get('[data-testid="mobile-tab-practice"]').trigger('click')
    expect(mocks.router.push).toHaveBeenCalledWith('/app/mock-exam')

    await wrapper.get('[data-testid="mobile-tab-messages"]').trigger('click')
    expect(mocks.router.push).toHaveBeenCalledWith('/app/messages')

    await wrapper.get('[data-testid="mobile-tab-mine"]').trigger('click')
    await nextTick()

    const drawer = document.body.querySelector('[data-testid="mobile-mine-drawer"]')
    expect(drawer.textContent).toContain('小王')
    expect(drawer.textContent).toContain('我的学车')
    expect(drawer.textContent).toContain('班型与学费')
    expect(drawer.textContent).toContain('科二点位模拟')

    drawer.querySelector('[data-testid="mobile-drawer-link-profile"]').click()
    expect(wrapper.emitted('open-profile')).toHaveLength(1)

    await wrapper.get('[data-testid="mobile-tab-mine"]').trigger('click')
    await nextTick()
    document.body.querySelector('[data-testid="mobile-drawer-link-all-menu"]').click()
    expect(wrapper.emitted('open-workspace-menu')).toHaveLength(1)

    await wrapper.get('[data-testid="mobile-tab-mine"]').trigger('click')
    await nextTick()
    document.body.querySelector('[data-testid="mobile-drawer-link-logout"]').click()
    expect(wrapper.emitted('logout')).toHaveLength(1)
  })

  it('routes non-student authenticated roles to /app/subject2-sim on 刷题模拟 tab', async () => {
    mocks.userStore.token = 'coach-jwt'
    mocks.userStore.user = { id: 8, nickname: '李教练', roleCode: 'COACH' }

    const wrapper = mount(MobileBottomTabBar)
    await wrapper.get('[data-testid="mobile-tab-practice"]').trigger('click')
    expect(mocks.router.push).toHaveBeenCalledWith('/app/subject2-sim')
  })
})

import { mount } from '@vue/test-utils'
import { nextTick, reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import NotFound from './NotFound.vue'
import { useWorkspaceTheme } from '@/features/workspace/useWorkspaceTheme'

const mocks = vi.hoisted(() => ({
  router: { push: vi.fn() },
  route: { fullPath: '/missing-page' },
  store: {
    token: '',
    user: null,
  },
}))

vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal()),
  useRouter: () => mocks.router,
  useRoute: () => mocks.route,
}))

vi.mock('@/stores/user', () => ({
  useUserStore: () => mocks.store,
}))

describe('NotFound.vue (AC-S1-01)', () => {
  let wrapper

  beforeEach(() => {
    localStorage.clear()
    useWorkspaceTheme().setTheme('light')
    mocks.router.push.mockReset()
    mocks.route = reactive({ fullPath: '/some/unknown/page' })
    mocks.store = reactive({
      token: '',
      user: null,
    })
  })

  afterEach(() => {
    wrapper?.unmount()
    wrapper = null
    useWorkspaceTheme().setTheme('light')
    localStorage.clear()
  })

  it('renders 404 heading, missing path, and both action buttons in light theme by default', () => {
    wrapper = mount(NotFound)

    const root = wrapper.get('[data-testid="not-found-page"]')
    expect(root.attributes('data-theme')).toBe('light')
    expect(wrapper.text()).toContain('404')
    expect(wrapper.text()).toContain('页面未找到')
    expect(wrapper.text()).toContain('/some/unknown/page')
    expect(wrapper.get('[data-testid="not-found-home-btn"]').text()).toContain('返回首页')
    expect(wrapper.get('[data-testid="not-found-workspace-btn"]').text()).toContain('返回工作台')
  })

  it('adapts data-theme attribute when workspace theme switches to dark', async () => {
    useWorkspaceTheme().setTheme('dark')
    wrapper = mount(NotFound)

    expect(wrapper.get('[data-testid="not-found-page"]').attributes('data-theme')).toBe('dark')

    useWorkspaceTheme().setTheme('light')
    await nextTick()
    expect(wrapper.get('[data-testid="not-found-page"]').attributes('data-theme')).toBe('light')
  })

  it('navigates to / when clicking 返回首页', async () => {
    wrapper = mount(NotFound)

    await wrapper.get('[data-testid="not-found-home-btn"]').trigger('click')
    expect(mocks.router.push).toHaveBeenCalledWith('/')
  })

  it.each([
    ['STUDENT', '/app/my-driving'],
    ['COACH', '/app/my-students'],
    ['SCHOOL', '/app/dashboard'],
    ['ADMIN', '/app/dashboard'],
  ])('navigates authenticated %s user to %s when clicking 返回工作台', async (roleCode, expectedPath) => {
    mocks.store.token = 'valid-token'
    mocks.store.user = { id: 1, roleCode }
    wrapper = mount(NotFound)

    await wrapper.get('[data-testid="not-found-workspace-btn"]').trigger('click')
    expect(mocks.router.push).toHaveBeenCalledWith(expectedPath)
  })

  it('navigates unauthenticated visitor to /app when clicking 返回工作台', async () => {
    mocks.store.token = ''
    mocks.store.user = null
    wrapper = mount(NotFound)

    await wrapper.get('[data-testid="not-found-workspace-btn"]').trigger('click')
    expect(mocks.router.push).toHaveBeenCalledWith('/app')
  })
})

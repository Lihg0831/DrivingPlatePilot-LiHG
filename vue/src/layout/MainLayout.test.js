import { mount } from '@vue/test-utils'
import { nextTick, reactive } from 'vue'
import MainLayout from './MainLayout.vue'

const mocks = vi.hoisted(() => ({
  route: null,
  router: { push: vi.fn() },
  store: {
    user: { nickname: '测试学员', roleCode: 'STUDENT' },
    clearAuth: vi.fn(),
  },
}))

vi.mock('vue-router', () => ({
  useRoute: () => mocks.route,
  useRouter: () => mocks.router,
}))

vi.mock('@/stores/user', () => ({
  useUserStore: () => mocks.store,
}))

const stubs = {
  ElContainer: { template: '<div><slot /></div>' },
  ElAside: { template: '<aside><slot /></aside>' },
  ElHeader: { template: '<header><slot /></header>' },
  ElMain: { template: '<main><slot /></main>' },
  ElMenu: { template: '<nav><slot /></nav>' },
  ElMenuItem: { template: '<div><slot /></div>' },
  ElButton: { template: '<button><slot /></button>' },
  ElDivider: true,
  ElTooltip: { template: '<div><slot /></div>' },
  ElIcon: { template: '<span><slot /></span>' },
  RouterView: true,
}

let mobileViewport
let wrapper

function mountLayout() {
  wrapper = mount(MainLayout, {
    attachTo: document.body,
    global: { stubs },
  })
  return wrapper
}

describe('MainLayout mobile navigation', () => {
  beforeEach(() => {
    mobileViewport = true
    mocks.store.user = { nickname: '测试学员', roleCode: 'STUDENT' }
    vi.stubGlobal('matchMedia', vi.fn(() => ({
      matches: mobileViewport,
      media: '(max-width: 900px)',
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
    })))
    mocks.route = reactive({
      path: '/app/my-driving',
      fullPath: '/app/my-driving',
      meta: { title: '我的学车' },
    })
    mocks.router.push.mockReset()
  })

  afterEach(() => {
    wrapper?.unmount()
    wrapper = null
    document.body.replaceChildren()
    vi.unstubAllGlobals()
  })

  it('keeps the closed mobile navigation out of the accessibility tree', () => {
    const wrapper = mountLayout()
    const aside = wrapper.get('.aside')

    expect(aside.attributes('inert')).toBe('')
    expect(aside.attributes('aria-hidden')).toBe('true')
  })

  it('keeps desktop navigation available when the drawer state is closed', () => {
    mobileViewport = false
    const aside = mountLayout().get('.aside')

    expect(aside.attributes('inert')).toBeUndefined()
    expect(aside.attributes('aria-hidden')).toBeUndefined()
  })

  it('focuses the close control when opened and restores the toggle after overlay close', async () => {
    const wrapper = mountLayout()
    const toggle = wrapper.get('[data-testid="mobile-nav-toggle"]')

    expect(toggle.attributes('aria-expanded')).toBe('false')
    expect(wrapper.get('.aside').classes()).not.toContain('is-open')
    expect(wrapper.find('.mobile-nav-overlay').exists()).toBe(false)

    await toggle.trigger('click')
    await nextTick()

    expect(toggle.attributes('aria-expanded')).toBe('true')
    expect(wrapper.get('.aside').classes()).toContain('is-open')
    expect(wrapper.find('.mobile-nav-overlay').exists()).toBe(true)
    expect(wrapper.get('.aside').attributes('inert')).toBeUndefined()
    expect(document.activeElement).toBe(wrapper.get('.mobile-nav-close').element)

    await wrapper.get('.mobile-nav-overlay').trigger('click')
    await nextTick()

    expect(toggle.attributes('aria-expanded')).toBe('false')
    expect(wrapper.get('.aside').classes()).not.toContain('is-open')
    expect(document.activeElement).toBe(toggle.element)
  })

  it('restores the toggle after the close button is clicked', async () => {
    const wrapper = mountLayout()
    const toggle = wrapper.get('[data-testid="mobile-nav-toggle"]')

    await toggle.trigger('click')
    await nextTick()
    await wrapper.get('.mobile-nav-close').trigger('click')
    await nextTick()

    expect(wrapper.get('.aside').classes()).not.toContain('is-open')
    expect(document.activeElement).toBe(toggle.element)
  })

  it('closes on Escape after focus leaves the drawer and restores the toggle', async () => {
    const wrapper = mountLayout()
    const toggle = wrapper.get('[data-testid="mobile-nav-toggle"]')

    await toggle.trigger('click')
    await nextTick()
    const overlay = wrapper.get('.mobile-nav-overlay')
    overlay.element.focus()
    await overlay.trigger('keydown', { key: 'Escape' })
    await nextTick()

    expect(wrapper.get('.aside').classes()).not.toContain('is-open')
    expect(wrapper.find('.mobile-nav-overlay').exists()).toBe(false)
    expect(document.activeElement).toBe(toggle.element)
  })

  it('lets Escape bubble without preventing default while navigation is closed', () => {
    const wrapper = mountLayout()
    const onEscape = vi.fn()
    const event = new KeyboardEvent('keydown', {
      key: 'Escape',
      bubbles: true,
      cancelable: true,
    })
    document.addEventListener('keydown', onEscape)

    try {
      wrapper.get('[data-testid="mobile-nav-toggle"]').element.dispatchEvent(event)

      expect(event.defaultPrevented).toBe(false)
      expect(onEscape).toHaveBeenCalledOnce()
    } finally {
      document.removeEventListener('keydown', onEscape)
    }
  })

  it('closes after the route changes without restoring toggle focus', async () => {
    const wrapper = mountLayout()
    const toggle = wrapper.get('[data-testid="mobile-nav-toggle"]')

    await toggle.trigger('click')
    await nextTick()
    mocks.route.fullPath = '/app/appointments'
    await nextTick()

    expect(wrapper.get('.aside').classes()).not.toContain('is-open')
    expect(wrapper.find('.mobile-nav-overlay').exists()).toBe(false)
    expect(document.activeElement).not.toBe(toggle.element)
  })

  it.each(['ADMIN', 'SCHOOL', 'COACH'])('shows 智能助手 to %s users', (roleCode) => {
    mocks.store.user = { nickname: '当前用户', roleCode }

    expect(mountLayout().text()).toContain('智能助手')
  })

  it('does not show 智能助手 to students', () => {
    mocks.store.user = { nickname: '测试学员', roleCode: 'STUDENT' }

    expect(mountLayout().text()).not.toContain('智能助手')
  })

  it('shows Agent 模型配置 only to ADMIN users', () => {
    mocks.store.user = { nickname: '管理员', roleCode: 'ADMIN' }
    const adminLayout = mountLayout()
    expect(adminLayout.text()).toContain('Agent 模型配置')
  })

  it.each(['SCHOOL', 'COACH', 'STUDENT'])('does not show Agent 模型配置 to %s users', (roleCode) => {
    mocks.store.user = { nickname: '非管理员', roleCode }

    expect(mountLayout().text()).not.toContain('Agent 模型配置')
  })
})

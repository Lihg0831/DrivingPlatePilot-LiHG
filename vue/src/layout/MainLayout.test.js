import { mount } from '@vue/test-utils'
import { nextTick, reactive } from 'vue'
import MainLayout from './MainLayout.vue'
import mainLayoutSource from './MainLayout.vue?raw'
import { appChildRoutes } from '@/router/routes'
import { ROLE_LABELS } from '@/utils/labelMaps'

const mocks = vi.hoisted(() => ({
  route: null,
  router: { push: vi.fn() },
  store: {
    token: 'test-token',
    user: { nickname: '测试学员', roleCode: 'STUDENT' },
    clearAuth: vi.fn(),
  },
}))

vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal()),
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
  ElMenuItem: { props: ['index'], template: '<div data-testid="menu-item" :data-index="index"><slot /></div>' },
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

  it('derives menus exclusively from appChildRoutes and uses formatRole from labelMaps (T6-8)', () => {
    expect(mainLayoutSource).toContain('formatRole')
    expect(mainLayoutSource).not.toMatch(/const\s+menus\s*=\s*\[/)
    expect(mainLayoutSource).not.toMatch(/function\s+roleLabel\s*\(/)
  })

  it.each(['STUDENT', 'COACH', 'SCHOOL', 'ADMIN'])(
    'guarantees "menu visible == route accessible" and shared role label for %s (AC-06-07)',
    (roleCode) => {
      mocks.store.user = { nickname: '测试用户', roleCode }
      const layoutWrapper = mountLayout()

      expect(layoutWrapper.get('.nick').text()).toBe(`测试用户（${ROLE_LABELS[roleCode]}）`)

      const renderedItems = layoutWrapper
        .findAll('[data-testid="menu-item"]')
        .map((el) => ({ path: el.attributes('data-index'), title: el.text().trim() }))

      const expectedMenuRoutes = appChildRoutes
        .filter((routeItem) => routeItem.meta?.title && Array.isArray(routeItem.meta?.roles) && !routeItem.meta?.hidden)
        .filter((routeItem) => routeItem.meta.roles.includes(roleCode))
        .map((routeItem) => ({ path: `/app/${routeItem.path}`, title: routeItem.meta.title }))

      expect(renderedItems).toEqual(expectedMenuRoutes)

      const renderedPathSet = new Set(renderedItems.map((item) => item.path))
      for (const routeItem of appChildRoutes) {
        const fullPath = `/app/${routeItem.path}`
        const accessible = !routeItem.meta?.roles?.length || routeItem.meta.roles.includes(roleCode)
        const shouldBeVisibleInMenu = accessible && !routeItem.meta?.hidden && Boolean(routeItem.meta?.title)
        expect(renderedPathSet.has(fullPath), `${roleCode} route ${fullPath} visibility mismatch`).toBe(shouldBeVisibleInMenu)
      }
    },
  )
})

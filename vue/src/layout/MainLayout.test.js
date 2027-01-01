import { mount } from '@vue/test-utils'
import { defineComponent, nextTick, reactive, ref } from 'vue'
import { createMemoryHistory, createRouter } from 'vue-router'
import MainLayout from './MainLayout.vue'
import mainLayoutSource from './MainLayout.vue?raw'
import { appChildRoutes } from '@/router/routes'
import { ROLE_LABELS } from '@/utils/labelMaps'
import { useWorkspaceTheme } from '@/features/workspace/useWorkspaceTheme'
import { useWorkspacePortal } from '@/features/portal/useWorkspacePortal'
import {
  resetGlobalAgentRunTracker,
  useGlobalAgentRunTracker,
} from '@/features/agent/useGlobalAgentRunTracker'

const mocks = vi.hoisted(() => ({
  route: null,
  router: { push: vi.fn() },
  store: {
    token: 'test-token',
    user: { id: 1, nickname: '测试学员', roleCode: 'STUDENT' },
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

vi.mock('@/api/ai', () => ({
  aiAgentRun: vi.fn().mockResolvedValue({ id: 777, status: 'RUNNING' }),
  aiRecentAgentRun: vi.fn().mockResolvedValue({ items: [], total: 0 }),
  streamAgentRunEvents: vi.fn(() => new Promise(() => {})),
}))

vi.mock('@/api/alerts', () => ({
  alertsPage: vi.fn().mockResolvedValue({ records: [], total: 0 }),
  alertsUnreadCount: vi.fn().mockResolvedValue({ unreadCount: 0, highUnreadCount: 0 }),
  alertMarkRead: vi.fn().mockResolvedValue(null),
  alertMarkAllRead: vi.fn().mockResolvedValue(null),
  alertSendRemind: vi.fn().mockResolvedValue({}),
  alertGetPreferences: vi.fn().mockResolvedValue({ autoForwardEnabled: 0, cooldownHours: 24 }),
  alertUpdatePreferences: vi.fn().mockResolvedValue({ autoForwardEnabled: 0, cooldownHours: 24 }),
  streamAlerts: vi.fn(() => new Promise(() => {})),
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
  UserProfileDialog: {
    name: 'UserProfileDialog',
    props: ['open'],
    emits: ['update:open'],
    template: '<div data-stub-profile-dialog :data-open="String(open)" />',
  },
  AlertCenterDrawer: {
    name: 'AlertCenterDrawer',
    props: ['open'],
    emits: ['update:open'],
    template: '<div data-stub-alert-drawer :data-open="String(open)" />',
  },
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
    localStorage.clear()
    document.documentElement.removeAttribute('data-ws-theme')
    useWorkspaceTheme().setTheme('light')
    useWorkspacePortal().resetPortal()
    mocks.store = reactive({
      token: 'test-token',
      user: { id: 1, nickname: '测试学员', roleCode: 'STUDENT' },
      clearAuth: vi.fn(),
    })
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
    document.documentElement.removeAttribute('data-ws-theme')
    localStorage.clear()
    useWorkspaceTheme().setTheme('light')
    useWorkspacePortal().resetPortal()
    vi.useRealTimers()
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

  it('orders appChildRoutes into 4 contiguous semantic groups with icons and renders only non-empty group headings per role', () => {
    const groupOrder = []
    for (const routeItem of appChildRoutes) {
      expect(routeItem.meta?.icon).toBeTruthy()
      const group = routeItem.meta?.group
      expect(group).toBeTruthy()
      if (groupOrder.at(-1) !== group) {
        expect(groupOrder).not.toContain(group)
        groupOrder.push(group)
      }
    }
    expect(groupOrder).toEqual(['概览与智能', '教学与招生', '考试与题库', '平台与治理'])

    mobileViewport = false
    mocks.store.user = { id: 1, nickname: '测试学员', roleCode: 'STUDENT' }
    const studentWrapper = mountLayout()
    const studentGroupTitles = studentWrapper
      .findAll('[data-testid="sidebar-group-label"]')
      .map((el) => el.text().trim())

    expect(studentGroupTitles).toEqual(['概览与智能', '教学与招生', '考试与题库'])
    expect(studentWrapper.text()).not.toContain('平台与治理')

    studentWrapper.unmount()
    mocks.store.user = { id: 2, nickname: '管理员', roleCode: 'ADMIN' }
    const adminWrapper = mountLayout()
    const adminGroupTitles = adminWrapper
      .findAll('[data-testid="sidebar-group-label"]')
      .map((el) => el.text().trim())
    expect(adminGroupTitles).toEqual(['概览与智能', '教学与招生', '考试与题库', '平台与治理'])
  })

  it('toggles desktop sidebar collapse, persists to localStorage, and preserves accessible menu titles', async () => {
    mobileViewport = false
    const layoutWrapper = mountLayout()
    const collapseBtn = layoutWrapper.get('[data-testid="sidebar-collapse-toggle"]')
    const aside = layoutWrapper.get('.aside')

    expect(aside.classes()).not.toContain('is-collapsed')
    expect(localStorage.getItem('ydt_ws_sidebar_collapsed')).toBeNull()

    await collapseBtn.trigger('click')
    await nextTick()

    expect(aside.classes()).toContain('is-collapsed')
    expect(localStorage.getItem('ydt_ws_sidebar_collapsed')).toBe('true')
    expect(collapseBtn.attributes('aria-expanded')).toBe('false')

    const collapsedItems = layoutWrapper
      .findAll('[data-testid="menu-item"]')
      .map((el) => el.text().trim())
    expect(collapsedItems.length).toBeGreaterThan(0)
    expect(collapsedItems).toContain('我的学车')

    layoutWrapper.unmount()
    const restoredWrapper = mountLayout()
    expect(restoredWrapper.get('.aside').classes()).toContain('is-collapsed')

    await restoredWrapper.get('[data-testid="sidebar-collapse-toggle"]').trigger('click')
    await nextTick()
    expect(restoredWrapper.get('.aside').classes()).not.toContain('is-collapsed')
    expect(localStorage.getItem('ydt_ws_sidebar_collapsed')).toBe('false')
  })

  it('switches workspace data-ws-theme and cleans up documentElement attribute on unmount', async () => {
    const layoutWrapper = mountLayout()
    const root = layoutWrapper.get('.ws-root')
    const themeToggle = layoutWrapper.get('[data-testid="ws-theme-toggle"]')

    expect(root.attributes('data-ws-theme')).toBe('light')
    expect(document.documentElement.getAttribute('data-ws-theme')).toBe('light')

    await themeToggle.trigger('click')
    await nextTick()

    expect(root.attributes('data-ws-theme')).toBe('dark')
    expect(document.documentElement.getAttribute('data-ws-theme')).toBe('dark')

    layoutWrapper.unmount()
    expect(document.documentElement.hasAttribute('data-ws-theme')).toBe(false)
  })

  it('updates session cache boundary data-session-key and discards KeepAlive views when store.user changes', async () => {
    const layoutWrapper = mountLayout()
    expect(layoutWrapper.get('[data-session-key]').attributes('data-session-key')).toBe('STUDENT:1')

    mocks.store.user = { id: 88, roleCode: 'COACH', nickname: '新教练' }
    await nextTick()
    expect(layoutWrapper.get('[data-session-key]').attributes('data-session-key')).toBe('COACH:88')

    mocks.store.user = null
    await nextTick()
    expect(layoutWrapper.get('[data-session-key]').attributes('data-session-key')).toBe('ANON:0')
    layoutWrapper.unmount()

    let mountCount = 0
    const StudentDrivingStub = defineComponent({
      name: 'WsStudentDriving',
      setup() {
        mountCount += 1
        const count = ref(0)
        return { count }
      },
      template: '<button data-testid="inc-btn" @click="count++">count={{ count }}</button>',
    })
    const AppointmentListStub = defineComponent({
      name: 'WsAppointmentList',
      template: '<div data-testid="appointments-stub">appointments</div>',
    })

    const realRouter = createRouter({
      history: createMemoryHistory(),
      routes: [
        {
          path: '/app',
          component: MainLayout,
          children: [
            { path: 'my-driving', component: StudentDrivingStub, meta: { title: '我的学车', roles: ['STUDENT'] } },
            { path: 'appointments', component: AppointmentListStub, meta: { title: '练车预约', roles: ['STUDENT'] } },
          ],
        },
      ],
    })

    await realRouter.push('/app/my-driving')
    await realRouter.isReady()

    mocks.store.user = { id: 1, roleCode: 'STUDENT', nickname: '学员甲' }
    const RouterHost = defineComponent({ template: '<RouterView />' })
    wrapper = mount(RouterHost, {
      attachTo: document.body,
      global: { plugins: [realRouter] },
    })

    expect(mountCount).toBe(1)
    await wrapper.get('[data-testid="inc-btn"]').trigger('click')
    expect(wrapper.get('[data-testid="inc-btn"]').text()).toBe('count=1')

    await realRouter.push('/app/appointments')
    await nextTick()
    expect(wrapper.find('[data-testid="appointments-stub"]').exists()).toBe(true)

    await realRouter.push('/app/my-driving')
    await nextTick()
    expect(mountCount).toBe(1)
    expect(wrapper.get('[data-testid="inc-btn"]').text()).toBe('count=1')

    mocks.store.user = { id: 2, roleCode: 'STUDENT', nickname: '学员乙' }
    await nextTick()
    expect(mountCount).toBe(2)
    expect(wrapper.get('[data-testid="inc-btn"]').text()).toBe('count=0')

    mocks.store.user = null
    await nextTick()
    expect(mountCount).toBe(2)
    expect(wrapper.find('[data-testid="inc-btn"]').exists()).toBe(false)
    expect(wrapper.get('[data-session-key]').attributes('data-session-key')).toBe('ANON:0')
  })

  it('reuses the same KeepAlive component instance when only route.query changes on the same /app/* path', async () => {
    let mountCount = 0
    const RoleAgentWorkspaceStub = defineComponent({
      name: 'WsRoleAgentWorkspace',
      setup() {
        mountCount += 1
        const localCounter = ref(0)
        return { localCounter }
      },
      template: '<button data-testid="agent-state-btn" @click="localCounter++">state={{ localCounter }}</button>',
    })

    const realRouter = createRouter({
      history: createMemoryHistory(),
      routes: [
        {
          path: '/app',
          component: MainLayout,
          children: [
            { path: 'ai-assistant', component: RoleAgentWorkspaceStub, meta: { title: '智能助手', roles: ['ADMIN'] } },
          ],
        },
      ],
    })

    await realRouter.push('/app/ai-assistant?analysisType=PLATFORM_PULSE')
    await realRouter.isReady()

    mocks.store.user = { id: 10, roleCode: 'ADMIN', nickname: '管理员' }
    const RouterHost = defineComponent({ template: '<RouterView />' })
    wrapper = mount(RouterHost, {
      attachTo: document.body,
      global: { plugins: [realRouter] },
    })

    expect(mountCount).toBe(1)
    await wrapper.get('[data-testid="agent-state-btn"]').trigger('click')
    expect(wrapper.get('[data-testid="agent-state-btn"]').text()).toBe('state=1')

    await realRouter.push('/app/ai-assistant?analysisType=COACH_LOAD_REVIEW')
    await nextTick()
    await nextTick()

    expect(mountCount).toBe(1)
    expect(wrapper.get('[data-testid="agent-state-btn"]').text()).toBe('state=1')
  })

  it('keeps closed mobile drawer transform intact under prefers-reduced-motion', () => {
    const reducedMotionMatch = mainLayoutSource.match(/@media\s*\(\s*prefers-reduced-motion:\s*reduce\s*\)\s*\{([\s\S]*)\}\s*<\/style>/)
    expect(reducedMotionMatch).not.toBeNull()
    const reducedMotionBlock = reducedMotionMatch[1]
    const transformNoneRule = reducedMotionBlock.match(/([^{}]+)\{[^}]*transform:\s*none\s*!important[^}]*\}/)
    expect(transformNoneRule).not.toBeNull()
    expect(transformNoneRule[1]).not.toContain('.ws-sidebar')
  })

  it('moves focus to #workspace-main on route change while preserving active dialog focus', async () => {
    const layoutWrapper = mountLayout()
    const mainRegion = layoutWrapper.get('#workspace-main').element

    expect(document.activeElement).not.toBe(mainRegion)

    mocks.route.fullPath = '/app/appointments'
    await nextTick()
    await nextTick()
    expect(document.activeElement).toBe(mainRegion)

    const dialog = document.createElement('div')
    dialog.setAttribute('role', 'dialog')
    const dialogBtn = document.createElement('button')
    dialogBtn.textContent = '对话框操作'
    dialog.appendChild(dialogBtn)
    document.body.appendChild(dialog)
    dialogBtn.focus()
    expect(document.activeElement).toBe(dialogBtn)

    mocks.route.fullPath = '/app/trainings'
    await nextTick()
    await nextTick()
    expect(document.activeElement).toBe(dialogBtn)
  })

  it('updates transition direction between ws-route-forward and ws-route-backward by appChildRoutes order', async () => {
    mocks.route.path = '/app/my-driving'
    mocks.route.fullPath = '/app/my-driving'
    const layoutWrapper = mountLayout()
    const region = layoutWrapper.get('.ws-main-region')

    expect(region.attributes('data-route-transition')).toBe('ws-route-forward')

    mocks.route.path = '/app/mock-exam'
    mocks.route.fullPath = '/app/mock-exam'
    await nextTick()
    expect(region.attributes('data-route-transition')).toBe('ws-route-forward')

    mocks.route.path = '/app/appointments'
    mocks.route.fullPath = '/app/appointments'
    await nextTick()
    expect(region.attributes('data-route-transition')).toBe('ws-route-backward')

    mocks.route.path = '/app/wrong-book'
    mocks.route.fullPath = '/app/wrong-book'
    await nextTick()
    expect(region.attributes('data-route-transition')).toBe('ws-route-forward')
  })

  it('applies staggered cockpit reveal when portal reveal flag is active on mount', async () => {
    vi.useFakeTimers()
    const portal = useWorkspacePortal()
    portal.state.revealReady = true

    const layoutWrapper = mountLayout()
    const root = layoutWrapper.get('.ws-root')
    expect(root.attributes('data-portal-reveal')).toBe('true')
    expect(portal.state.revealReady).toBe(false)

    await vi.advanceTimersByTimeAsync(520)
    await nextTick()
    expect(root.attributes('data-portal-reveal')).toBeUndefined()
  })

  it('AC-PF-01: opens UserProfileDialog when clicking the bottom-left workspace user card', async () => {
    mobileViewport = false
    const layoutWrapper = mountLayout()
    const userCard = layoutWrapper.get('[data-testid="workspace-user-card"]')
    expect(userCard.element.tagName).toBe('BUTTON')
    expect(layoutWrapper.findComponent({ name: 'UserProfileDialog' }).props('open')).toBe(false)

    await userCard.trigger('click')
    await nextTick()

    expect(layoutWrapper.findComponent({ name: 'UserProfileDialog' }).props('open')).toBe(true)
  })

  it('opens AlertCenterDrawer when clicking the header alert bell', async () => {
    mobileViewport = false
    const layoutWrapper = mountLayout()
    const bell = layoutWrapper.get('[data-testid="workspace-alert-bell"]')
    expect(layoutWrapper.findComponent({ name: 'AlertCenterDrawer' }).props('open')).toBe(false)

    await bell.trigger('click')
    await nextTick()

    expect(layoutWrapper.findComponent({ name: 'AlertCenterDrawer' }).props('open')).toBe(true)
  })

  it('AC-UI-05: navigates to the current role default home when clicking breadcrumb 工作台 and marks current page aria-current', async () => {
    mobileViewport = false
    mocks.store.user = { id: 1, nickname: '测试学员', roleCode: 'STUDENT' }
    mocks.route.path = '/app/wrong-book'
    mocks.route.fullPath = '/app/wrong-book'
    mocks.route.meta = { title: '错题本', group: '考试与题库' }

    const layoutWrapper = mountLayout()
    const homeBtn = layoutWrapper.get('[data-testid="breadcrumb-home"]')
    expect(homeBtn.element.tagName).toBe('BUTTON')
    expect(layoutWrapper.get('.ws-header-title').attributes('aria-current')).toBe('page')

    await homeBtn.trigger('click')
    expect(mocks.router.push).toHaveBeenCalledWith('/app/my-driving')

    layoutWrapper.unmount()
    mocks.router.push.mockReset()
    mocks.store.user = { id: 9, nickname: '管理员', roleCode: 'ADMIN' }
    mocks.route.path = '/app/users'
    mocks.route.fullPath = '/app/users'
    mocks.route.meta = { title: '账号管理', group: '平台与治理' }

    const adminWrapper = mountLayout()
    await adminWrapper.get('[data-testid="breadcrumb-home"]').trigger('click')
    expect(mocks.router.push).toHaveBeenCalledWith('/app/dashboard')
  })

  it('AC-UI-05: opens role-scoped navigation menu from breadcrumb group button and jumps to selected route', async () => {
    mobileViewport = false
    mocks.store.user = { id: 1, nickname: '测试学员', roleCode: 'STUDENT' }
    mocks.route.path = '/app/my-driving'
    mocks.route.fullPath = '/app/my-driving'
    mocks.route.meta = { title: '我的学车', group: '概览与智能' }

    const layoutWrapper = mountLayout()
    const groupTrigger = layoutWrapper.get('[data-testid="breadcrumb-group-trigger"]')
    expect(groupTrigger.text()).toContain('概览与智能')

    await groupTrigger.trigger('keydown', { key: 'Enter' })
    await nextTick()
    await nextTick()

    const menuItems = Array.from(document.body.querySelectorAll('[data-testid="breadcrumb-group-item"]'))
    expect(menuItems.length).toBeGreaterThan(1)
    const menuTexts = menuItems.map((el) => el.textContent.trim())
    expect(menuTexts).toContain('我的学车')
    expect(menuTexts).toContain('模拟考试')
    expect(menuTexts).not.toContain('驾校管理')
    expect(menuTexts).not.toContain('Agent 模型配置')

    const mockExamItem = menuItems.find((el) => el.textContent.includes('模拟考试'))
    mockExamItem.click()
    await nextTick()
    expect(mocks.router.push).toHaveBeenCalledWith('/app/mock-exam')
  })

  it('AC-BG-02: displays breathing pulse indicator on sidebar entry while a background agent run is active', async () => {
    resetGlobalAgentRunTracker()
    mobileViewport = false
    mocks.store.user = { id: 9, nickname: '管理员', roleCode: 'ADMIN' }
    mocks.route.path = '/app/schools'
    mocks.route.fullPath = '/app/schools'
    mocks.route.meta = { title: '驾校管理', group: '平台与治理' }

    const layoutWrapper = mountLayout()
    expect(layoutWrapper.find('[data-testid="agent-bg-running-dot"]').exists()).toBe(false)

    const tracker = useGlobalAgentRunTracker()
    const pendingTrack = tracker.trackRun({
      runId: 777,
      agentType: 'ADMIN_GOVERNANCE',
      roleCode: 'ADMIN',
      title: '平台运营总览',
      originPath: '/app/intelligent-assistant',
      identityKey: 'test-token:9:ADMIN',
      streamEvents: null,
    })
    await nextTick()

    const assistantItem = layoutWrapper.find('[data-testid="menu-item"][data-index="/app/intelligent-assistant"]')
    expect(assistantItem.find('[data-testid="agent-bg-running-dot"]').exists()).toBe(true)

    resetGlobalAgentRunTracker()
    await pendingTrack.catch(() => {})
    await nextTick()
    expect(layoutWrapper.find('[data-testid="agent-bg-running-dot"]').exists()).toBe(false)
  })

  it('registers WsSubject2Simulator in KEEP_ALIVE_VIEWS and mounts MobileBottomTabBar', () => {
    expect(mainLayoutSource).toContain("'WsSubject2Simulator'")
    expect(mainLayoutSource).toContain('Compass')
    const layoutWrapper = mountLayout()
    expect(layoutWrapper.find('[data-testid="mobile-bottom-tabbar"]').exists()).toBe(true)
  })
})

import { mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it } from 'vitest'
import BrandMark from '@/components/BrandMark.vue'
import WorkspacePortalOverlay from './WorkspacePortalOverlay.vue'
import portalOverlaySource from './WorkspacePortalOverlay.vue?raw'
import { useWorkspacePortal } from '@/features/portal/useWorkspacePortal'
import { useWorkspaceTheme } from '@/features/workspace/useWorkspaceTheme'

describe('WorkspacePortalOverlay', () => {
  beforeEach(() => {
    useWorkspacePortal().resetPortal()
    useWorkspaceTheme().setTheme('light')
  })

  afterEach(() => {
    useWorkspacePortal().resetPortal()
    useWorkspaceTheme().setTheme('light')
  })

  it('renders nothing when state.active === false', () => {
    const { state } = useWorkspacePortal()
    state.active = false

    const wrapper = mount(WorkspacePortalOverlay)

    expect(wrapper.find('[role="status"]').exists()).toBe(false)
    expect(wrapper.text()).toBe('')
  })

  it('renders status region, BrandMark, role badge, target subtitle, and origin CSS vars when active', () => {
    const { state } = useWorkspacePortal()
    Object.assign(state, {
      active: true,
      phase: 'expand',
      originX: 120,
      originY: 48,
      roleCode: 'STUDENT',
      roleLabel: '学员工作台',
      targetTitle: '练车预约',
    })

    const wrapper = mount(WorkspacePortalOverlay)
    const overlay = wrapper.get('[role="status"]')

    expect(overlay.attributes('aria-live')).toBe('polite')
    expect(overlay.classes()).toContain('is-phase-expand')
    expect(overlay.attributes('style')).toContain('--portal-x: 120px')
    expect(overlay.attributes('style')).toContain('--portal-y: 48px')
    expect(wrapper.findComponent(BrandMark).exists()).toBe(true)
    expect(wrapper.text()).toContain('学员工作台')
    expect(wrapper.text()).toContain('正在进入 · 练车预约')
  })

  it('renders admin workbench badge and tracks phase class transitions', async () => {
    const { state } = useWorkspacePortal()
    Object.assign(state, {
      active: true,
      phase: 'ready',
      originX: 640,
      originY: 360,
      roleCode: 'ADMIN',
      roleLabel: '平台管理工作台',
      targetTitle: '数据看板',
    })

    const wrapper = mount(WorkspacePortalOverlay)
    const overlay = wrapper.get('[role="status"]')

    expect(overlay.classes()).toContain('is-phase-ready')
    expect(wrapper.text()).toContain('平台管理工作台')
    expect(wrapper.text()).toContain('正在进入 · 数据看板')

    state.phase = 'reveal'
    await wrapper.vm.$nextTick()
    expect(overlay.classes()).toContain('is-phase-reveal')
  })

  it('overrides .is-phase-reveal .portal-hud specificity inside prefers-reduced-motion: reduce', () => {
    const reducedBlockMatch = portalOverlaySource.match(/@media\s*\(\s*prefers-reduced-motion:\s*reduce\s*\)\s*\{([\s\S]*)\}\s*<\/style>/)
    expect(reducedBlockMatch).not.toBeNull()
    const reducedBlock = reducedBlockMatch[1]
    expect(reducedBlock).toMatch(/\.is-phase-reveal\s+\.portal-hud\s*\{[^}]*transition:\s*none;[^}]*transform:\s*none;[^}]*opacity:\s*1;[^}]*\}/)
  })

  it('defaults to light portal theme matching page canvas and switches to dark only when workspace dark mode is enabled', async () => {
    const { state } = useWorkspacePortal()
    const { setTheme } = useWorkspaceTheme()
    Object.assign(state, {
      active: true,
      phase: 'expand',
      originX: 200,
      originY: 80,
      roleCode: 'STUDENT',
      roleLabel: '学员工作台',
      targetTitle: '我的学车',
    })

    const wrapper = mount(WorkspacePortalOverlay)
    const overlay = wrapper.get('[role="status"]')

    expect(overlay.attributes('data-portal-theme')).toBe('light')

    setTheme('dark')
    await wrapper.vm.$nextTick()
    expect(overlay.attributes('data-portal-theme')).toBe('dark')

    setTheme('light')
    await wrapper.vm.$nextTick()
    expect(overlay.attributes('data-portal-theme')).toBe('light')

    expect(portalOverlaySource).toMatch(/\.portal-overlay\s*\{[\s\S]*?color-scheme:\s*light;[\s\S]*?background-color:\s*#f7f8fa;/)
    expect(portalOverlaySource).toMatch(/\.portal-overlay\[data-portal-theme="dark"\]\s*\{[\s\S]*?color-scheme:\s*dark;[\s\S]*?background-color:\s*#09090b;/)
  })
})

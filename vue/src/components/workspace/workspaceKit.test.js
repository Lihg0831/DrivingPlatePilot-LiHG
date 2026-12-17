import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { nextTick } from 'vue'
import {
  WsConfirmDialog,
  WsDataTable,
  WsEmptyState,
  WsErrorBanner,
  WsFilterBar,
  WsPageHeader,
  WsPagination,
  WsStatCard,
  WsStatusBadge,
} from './index'

// Register body cleanup before enableAutoUnmount so Vitest's stack-ordered afterEach unmounts portals first.
afterEach(() => {
  document.body.innerHTML = ''
})

enableAutoUnmount(afterEach)

describe('Workspace Composite Kit (Ws*)', () => {

  it('barrel exports all 9 Ws* components', () => {
    expect(WsPageHeader).toBeTruthy()
    expect(WsStatCard).toBeTruthy()
    expect(WsFilterBar).toBeTruthy()
    expect(WsDataTable).toBeTruthy()
    expect(WsStatusBadge).toBeTruthy()
    expect(WsPagination).toBeTruthy()
    expect(WsErrorBanner).toBeTruthy()
    expect(WsEmptyState).toBeTruthy()
    expect(WsConfirmDialog).toBeTruthy()
  })

  it('renders WsPageHeader with title, description, badge, actions, and extra slots', () => {
    const wrapper = mount(WsPageHeader, {
      props: {
        title: '学员名册管理',
        description: '查看所负责学员训练状态与科目进度',
        badge: '教练端',
      },
      slots: {
        actions: '<button type="button" data-testid="header-action">刷新列表</button>',
        extra: '<div data-testid="header-extra">今日更新 12 条</div>',
      },
    })

    expect(wrapper.text()).toContain('学员名册管理')
    expect(wrapper.text()).toContain('查看所负责学员训练状态与科目进度')
    expect(wrapper.text()).toContain('教练端')
    expect(wrapper.get('[data-testid="header-action"]').text()).toBe('刷新列表')
    expect(wrapper.get('[data-testid="header-extra"]').text()).toBe('今日更新 12 条')
  })

  it('renders WsStatCard with tabular-nums, hint, icon, and loading skeleton', () => {
    const wrapper = mount(WsStatCard, {
      props: {
        label: '在培学员',
        value: 0,
        hint: '较上周持平',
        tone: 'primary',
      },
      slots: {
        icon: '<span data-testid="stat-icon">icon</span>',
      },
    })

    expect(wrapper.text()).toContain('在培学员')
    expect(wrapper.text()).toContain('0')
    expect(wrapper.text()).toContain('较上周持平')
    expect(wrapper.get('[data-testid="stat-icon"]').exists()).toBe(true)
    expect(wrapper.find('.tabular-nums').exists()).toBe(true)

    const defaultIconCard = mount(WsStatCard, {
      props: { label: '总数量', value: 12 },
      slots: { icon: '<span data-testid="default-stat-icon">icon</span>' },
    })
    const iconBox = defaultIconCard.get('[data-testid="default-stat-icon"]').element.parentElement
    expect(iconBox.classList.contains('text-zinc-600')).toBe(true)
    expect(iconBox.classList.contains('dark:text-zinc-300')).toBe(true)

    const loadingWrapper = mount(WsStatCard, {
      props: {
        label: '在培学员',
        value: 42,
        loading: true,
      },
    })

    expect(loadingWrapper.find('[data-slot="skeleton"]').exists()).toBe(true)
    expect(loadingWrapper.text()).not.toContain('42')
  })

  it('renders WsFilterBar default and actions slots', () => {
    const wrapper = mount(WsFilterBar, {
      slots: {
        default: '<input aria-label="关键字" placeholder="搜索姓名" />',
        actions: '<button type="button">重置</button>',
      },
    })

    expect(wrapper.find('input[aria-label="关键字"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('重置')
  })

  it('maps WsStatusBadge labels and tones across all supported kinds', () => {
    const statusCases = [
      { value: 'APPROVED', label: '已通过', tone: 'success' },
      { value: 'PASSED', label: '考试通过', tone: 'success' },
      { value: 'COMPLETED', label: '已完成', tone: 'success' },
      { value: 'ACTIVE', label: '正常', tone: 'success' },
      { value: 'ENABLED', label: '正常', tone: 'success' },
      { value: 1, label: '正常', tone: 'success' },
      { value: 'PENDING', label: '待审核', tone: 'warning' },
      { value: 'SUBMITTED', label: '已提交', tone: 'warning' },
      { value: 'REJECTED', label: '已拒绝', tone: 'danger' },
      { value: 'FAILED', label: '失败', tone: 'danger' },
      { value: 'ERROR', label: '异常', tone: 'danger' },
      { value: 'TIMEOUT', label: '超时', tone: 'warning' },
      { value: 'BOOKED', label: '已预约', tone: 'info' },
      { value: 'CHECKED_IN', label: '已签到', tone: 'info' },
      { value: 'CANCELLED', label: '已取消', tone: 'neutral' },
      { value: 0, label: '停用', tone: 'neutral' },
      { value: 'DISABLED', label: '已停用', tone: 'neutral' },
    ]
    for (const item of statusCases) {
      const w = mount(WsStatusBadge, { props: { value: item.value, kind: 'status' } })
      expect(w.text()).toBe(item.label)
      expect(w.attributes('data-tone')).toBe(item.tone)
    }

    const roleCases = [
      { value: 'ADMIN', label: '管理员', tone: 'primary' },
      { value: 'SCHOOL', label: '驾校', tone: 'info' },
      { value: 'COACH', label: '教练', tone: 'success' },
      { value: 'STUDENT', label: '学员', tone: 'neutral' },
    ]
    for (const item of roleCases) {
      const w = mount(WsStatusBadge, { props: { value: item.value, kind: 'role' } })
      expect(w.text()).toBe(item.label)
      expect(w.attributes('data-tone')).toBe(item.tone)
    }

    expect(mount(WsStatusBadge, { props: { value: 1, kind: 'subject' } }).text()).toBe('科目一')
    expect(mount(WsStatusBadge, { props: { value: 'SUBJECT2', kind: 'subject' } }).text()).toBe('科目二')
    expect(mount(WsStatusBadge, { props: { value: 'SUBJECT3', kind: 'subject' } }).text()).toBe('科目三')
    expect(mount(WsStatusBadge, { props: { value: '4', kind: 'subject' } }).text()).toBe('科目四')

    const passOk = mount(WsStatusBadge, { props: { value: 1, kind: 'pass' } })
    expect(passOk.text()).toBe('及格')
    expect(passOk.attributes('data-tone')).toBe('success')
    const passFail = mount(WsStatusBadge, { props: { value: 0, kind: 'pass' } })
    expect(passFail.text()).toBe('不及格')
    expect(passFail.attributes('data-tone')).toBe('danger')

    const stage1 = mount(WsStatusBadge, { props: { value: 1, kind: 'stage' } })
    expect(stage1.text()).toBe('科目一')
    expect(stage1.attributes('data-tone')).toBe('neutral')
    const stage3 = mount(WsStatusBadge, { props: { value: 3, kind: 'stage' } })
    expect(stage3.text()).toBe('科目三')
    expect(stage3.attributes('data-tone')).toBe('info')
    const stage5 = mount(WsStatusBadge, { props: { value: 5, kind: 'stage' } })
    expect(stage5.text()).toBe('已结业')
    expect(stage5.attributes('data-tone')).toBe('success')

    const enabledOn = mount(WsStatusBadge, { props: { value: true, kind: 'enabled' } })
    expect(enabledOn.text()).toBe('启用')
    expect(enabledOn.attributes('data-tone')).toBe('success')
    const enabledOff = mount(WsStatusBadge, { props: { value: 0, kind: 'enabled' } })
    expect(enabledOff.text()).toBe('停用')
    expect(enabledOff.attributes('data-tone')).toBe('neutral')

    const custom = mount(WsStatusBadge, { props: { kind: 'custom', label: 'VIP', tone: 'primary' } })
    expect(custom.text()).toBe('VIP')
    expect(custom.attributes('data-tone')).toBe('primary')
  })

  it('handles WsPagination boundaries, emits update:current & change, and honors disabled', async () => {
    const firstPage = mount(WsPagination, {
      props: { current: 1, size: 10, total: 35 },
    })

    const prevBtn = firstPage.get('[data-testid="ws-pagination-prev"]')
    const nextBtn = firstPage.get('[data-testid="ws-pagination-next"]')
    expect(prevBtn.get('svg').attributes('aria-hidden')).toBe('true')
    expect(nextBtn.get('svg').attributes('aria-hidden')).toBe('true')
    expect(prevBtn.attributes('disabled')).toBeDefined()
    expect(nextBtn.attributes('disabled')).toBeUndefined()

    await nextBtn.trigger('click')
    expect(firstPage.emitted('update:current')).toEqual([[2]])
    expect(firstPage.emitted('change')).toEqual([[2]])

    const lastPage = mount(WsPagination, {
      props: { current: 4, size: 10, total: 35 },
    })
    expect(lastPage.get('[data-testid="ws-pagination-next"]').attributes('disabled')).toBeDefined()
    await lastPage.get('[data-testid="ws-pagination-prev"]').trigger('click')
    expect(lastPage.emitted('update:current')).toEqual([[3]])
    expect(lastPage.emitted('change')).toEqual([[3]])

    const disabledPager = mount(WsPagination, {
      props: { current: 2, size: 10, total: 35, disabled: true },
    })
    await disabledPager.get('[data-testid="ws-pagination-next"]').trigger('click')
    expect(disabledPager.emitted('update:current')).toBeUndefined()
  })

  it('renders WsErrorBanner with role="alert", retryTestId, and retry emission', async () => {
    const wrapper = mount(WsErrorBanner, {
      props: {
        message: '获取驾校列表超时',
        testId: 'school-error-banner',
        retryTestId: 'school-retry-btn',
      },
    })

    const alert = wrapper.get('[data-testid="school-error-banner"]')
    expect(alert.attributes('role')).toBe('alert')
    expect(alert.text()).toContain('获取驾校列表超时')

    await wrapper.get('[data-testid="school-retry-btn"]').trigger('click')
    expect(wrapper.emitted('retry')).toHaveLength(1)
  })

  it('renders WsEmptyState with title, description, icon, and action slots', () => {
    const wrapper = mount(WsEmptyState, {
      props: {
        title: '暂无预约记录',
        description: '请先选择教练和时段',
      },
      slots: {
        action: '<button type="button" data-testid="empty-cta">立即预约</button>',
      },
    })

    expect(wrapper.text()).toContain('暂无预约记录')
    expect(wrapper.text()).toContain('请先选择教练和时段')
    expect(wrapper.get('[data-testid="empty-cta"]').text()).toBe('立即预约')
  })

  it('renders WsDataTable loading, empty, and content states with accessible scroll region', () => {
    const loadingTable = mount(WsDataTable, {
      props: {
        loading: true,
        skeletonRows: 4,
        ariaLabel: '学员列表',
      },
      slots: {
        header: '<tr><th>姓名</th></tr>',
      },
    })

    const region = loadingTable.get('[role="region"]')
    expect(region.attributes('tabindex')).toBe('0')
    expect(region.attributes('aria-label')).toBe('学员列表')
    expect(loadingTable.findAll('[data-slot="ws-table-skeleton-row"]')).toHaveLength(4)

    const emptyTable = mount(WsDataTable, {
      props: {
        empty: true,
        emptyTitle: '暂无学员',
        emptyDescription: '等待分配',
      },
    })
    expect(emptyTable.text()).toContain('暂无学员')
    expect(emptyTable.text()).toContain('等待分配')

    const contentTable = mount(WsDataTable, {
      props: {
        minWidth: '640px',
      },
      slots: {
        header: '<tr><th>学员</th><th>状态</th></tr>',
        default: '<tr><td>张三</td><td>正常</td></tr>',
        footer: '<div data-testid="table-footer">分页栏</div>',
      },
    })
    const headerClasses = contentTable.get('thead').classes()
    expect(headerClasses).toContain('[&_th]:text-zinc-600')
    expect(headerClasses).toContain('dark:[&_th]:text-zinc-300')
    expect(contentTable.find('thead').text()).toContain('学员')
    expect(contentTable.find('tbody').text()).toContain('张三')
    expect(contentTable.get('[data-testid="table-footer"]').text()).toBe('分页栏')
  })

  it('renders WsConfirmDialog in portal and emits confirm and update:open cleanly in jsdom', async () => {
    const warnSpy = vi.spyOn(console, 'warn').mockImplementation(() => {})
    try {
      const wrapper = mount(WsConfirmDialog, {
        attachTo: document.body,
        props: {
          open: false,
          title: '确认删除题库题目',
          confirmText: '确认删除',
          cancelText: '再想想',
          variant: 'destructive',
        },
      })

      expect(document.body.querySelector('[data-slot="ws-confirm-dialog"]')).toBeNull()

      await wrapper.setProps({ open: true, description: '删除后不可恢复，请谨慎操作。' })
      await flushPromises()
      await nextTick()
      await flushPromises()

      const portal = document.body.querySelector('[data-ws-portal]')
      expect(portal).toBeTruthy()
      expect(document.body.textContent).toContain('确认删除题库题目')
      expect(document.body.textContent).toContain('删除后不可恢复，请谨慎操作。')

      const confirmBtn = document.body.querySelector('[data-testid="ws-confirm-submit"]')
      const cancelBtn = document.body.querySelector('[data-testid="ws-confirm-cancel"]')
      expect(confirmBtn).toBeTruthy()
      expect(cancelBtn).toBeTruthy()

      confirmBtn.click()
      await nextTick()
      expect(wrapper.emitted('confirm')).toHaveLength(1)

      cancelBtn.click()
      await nextTick()
      expect(wrapper.emitted('update:open')).toEqual([[false]])

      // Loading blocks repeat confirm/cancel
      await wrapper.setProps({ loading: true })
      await nextTick()
      expect(confirmBtn.hasAttribute('disabled')).toBe(true)
      expect(cancelBtn.hasAttribute('disabled')).toBe(true)
      confirmBtn.click()
      cancelBtn.click()
      await nextTick()
      expect(wrapper.emitted('confirm')).toHaveLength(1)
      expect(wrapper.emitted('update:open')).toEqual([[false]])

      // Omitting description emits no reka-ui accessibility warning
      await wrapper.setProps({ loading: false, description: '' })
      await flushPromises()
      await nextTick()
      expect(warnSpy).not.toHaveBeenCalled()

      wrapper.unmount()
      await flushPromises()
    } finally {
      warnSpy.mockRestore()
    }
  })

  it('opens WsConfirmDialog immediately when open=true without attachTo, closes via X button, and auto-unmounts cleanly', async () => {
    const wrapper = mount(WsConfirmDialog, {
      props: {
        open: true,
        title: '确认退出登录',
        description: '退出后需要重新验证身份。',
      },
    })

    await flushPromises()
    await nextTick()
    await flushPromises()

    const closeBtn = document.body.querySelector('[data-slot="dialog-close"]')
    expect(closeBtn).toBeTruthy()
    closeBtn.click()
    await nextTick()
    expect(wrapper.emitted('update:open')).toEqual([[false]])
  })
})

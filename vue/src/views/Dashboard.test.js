import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { KeepAlive, defineComponent, h, nextTick, reactive, ref } from 'vue'
import Dashboard from './Dashboard.vue'
import { useWorkspaceTheme } from '@/features/workspace/useWorkspaceTheme'

const api = vi.hoisted(() => ({
  reportDashboard: vi.fn(),
  reportExportEnrollments: vi.fn(),
  reportExportAppointments: vi.fn(),
  reportExportTrainings: vi.fn(),
  reportExportExamRegs: vi.fn(),
  reportExportUsers: vi.fn(),
  workspaceReviewInsight: vi.fn(),
  refreshWorkspaceReviewInsight: vi.fn(),
}))

const download = vi.hoisted(() => ({
  downloadBlob: vi.fn(),
}))

const message = vi.hoisted(() => ({
  success: vi.fn(),
  error: vi.fn(),
}))

const store = reactive({
  isAdmin: true,
  isSchool: false,
  user: { roleCode: 'ADMIN' },
})

vi.mock('@/api/biz', () => api)
vi.mock('@/utils/download', () => download)
vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: message,
}))
vi.mock('@/stores/user', () => ({
  useUserStore: () => store,
}))

function deferred() {
  let resolve
  let reject
  const promise = new Promise((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

function mountDashboard(options = {}) {
  return mount(Dashboard, {
    attachTo: document.body,
    global: {
      stubs: {
        RoleAgentShortcut: {
          props: ['suggestion'],
          template: '<button data-testid="role-agent-shortcut">{{ suggestion?.label || "智能分析" }}</button>',
        },
        ...(options.stubs || {}),
      },
    },
  })
}

afterEach(() => {
  document.body.innerHTML = ''
})

enableAutoUnmount(afterEach)

describe('Dashboard workspace (WsDashboard)', () => {
  beforeEach(() => {
    store.isAdmin = true
    store.isSchool = false
    store.user = { roleCode: 'ADMIN' }

    api.reportDashboard.mockReset()
    api.reportExportEnrollments.mockReset()
    api.reportExportAppointments.mockReset()
    api.reportExportTrainings.mockReset()
    api.reportExportExamRegs.mockReset()
    api.reportExportUsers.mockReset()
    api.workspaceReviewInsight.mockReset()
    api.refreshWorkspaceReviewInsight.mockReset()
    api.workspaceReviewInsight.mockResolvedValue({
      primary: { status: 'EMPTY', reviewCount: 0, dimensions: [], pros: [], cons: [] },
      highlightCoaches: [],
      attentionCoaches: [],
      cooldownRemainingSeconds: 0,
    })
    download.downloadBlob.mockReset()
    message.success.mockReset()
    message.error.mockReset()

    useWorkspaceTheme().setTheme('light')
  })

  it('registers WsDashboard name for KeepAlive and displays loading skeletons while pending', async () => {
    expect(Dashboard.name).toBe('WsDashboard')

    const pending = deferred()
    api.reportDashboard.mockReturnValueOnce(pending.promise)

    const wrapper = mountDashboard()
    await nextTick()

    expect(wrapper.findAll('[data-slot="skeleton"]').length).toBeGreaterThanOrEqual(4)
    expect(wrapper.find('[data-testid="status-bar-svg"]').exists()).toBe(false)

    pending.resolve({
      studentTotal: 12,
      mockAvgScore: 91.5,
      enrollmentByStatus: { APPROVED: 3 },
      appointmentByStatus: { COMPLETED: 2 },
      examRegByStatus: { PASSED: 1 },
    })
    await flushPromises()
    await nextTick()

    expect(wrapper.find('[data-slot="ws-stat-card"] [data-slot="skeleton"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="status-bar-svg"]').exists()).toBe(true)
  })

  it('renders 4 KPI stat cards with tabular-nums and role-scoped page header descriptions', async () => {
    api.reportDashboard.mockResolvedValue({
      studentTotal: 48,
      mockAvgScore: 92.34,
      enrollmentByStatus: { APPROVED: 10, PENDING: 5 },
      appointmentByStatus: { BOOKED: 7, COMPLETED: 8 },
      examRegByStatus: { PASSED: 6, PENDING: 3 },
    })

    const adminWrapper = mountDashboard()
    await flushPromises()

    expect(adminWrapper.text()).toContain('数据看板')
    expect(adminWrapper.text()).toContain('全平台招生、培训与考务运行态势总览')

    const statCards = adminWrapper.findAll('[data-slot="ws-stat-card"]')
    expect(statCards).toHaveLength(4)
    expect(statCards[0].text()).toContain('学员总数')
    expect(statCards[0].text()).toContain('48')
    expect(statCards[1].text()).toContain('模拟考试均分')
    expect(statCards[1].text()).toContain('92.34')
    expect(statCards[2].text()).toContain('招生与预约总量')
    expect(statCards[2].text()).toContain('30')
    expect(statCards[3].text()).toContain('考场报考总量')
    expect(statCards[3].text()).toContain('9')
    expect(adminWrapper.findAll('.tabular-nums').length).toBeGreaterThanOrEqual(4)

    adminWrapper.unmount()

    store.isAdmin = false
    store.isSchool = true
    store.user = { roleCode: 'SCHOOL' }
    const schoolWrapper = mountDashboard()
    await flushPromises()

    expect(schoolWrapper.text()).toContain('本校招生、培训与考试准备运行总览')
    expect(schoolWrapper.get('[data-testid="role-agent-shortcut"]').text()).toBe('智能分析')
  })

  it('passes role-appropriate analysisType to RoleAgentShortcut and refreshes smoothly via header button', async () => {
    api.reportDashboard
      .mockResolvedValueOnce({
        studentTotal: 10,
        mockAvgScore: 85,
        enrollmentByStatus: { PENDING: 2 },
        appointmentByStatus: {},
        examRegByStatus: {},
      })
      .mockResolvedValueOnce({
        studentTotal: 14,
        mockAvgScore: 89.5,
        enrollmentByStatus: { PENDING: 1, APPROVED: 4 },
        appointmentByStatus: {},
        examRegByStatus: {},
      })

    const wrapper = mount(Dashboard, {
      attachTo: document.body,
      global: {
        stubs: {
          RoleAgentShortcut: {
            props: ['suggestion'],
            template: '<button data-testid="role-agent-shortcut" :data-analysis="suggestion?.analysisType">{{ suggestion?.label }}</button>',
          },
        },
      },
    })
    await flushPromises()

    expect(wrapper.get('[data-testid="role-agent-shortcut"]').attributes('data-analysis')).toBe('PLATFORM_PULSE')
    expect(wrapper.text()).toContain('10')

    await wrapper.get('[data-testid="dashboard-refresh"]').trigger('click')
    await flushPromises()

    expect(api.reportDashboard).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).toContain('14')
    expect(wrapper.text()).toContain('89.5')
    expect(wrapper.find('[data-testid="status-bar-svg"]').exists()).toBe(true)
  })

  it('renders pure SVG grouped status bar chart with legend, rounded top paths, and interactive hover/focus tooltip', async () => {
    api.reportDashboard.mockResolvedValue({
      studentTotal: 12,
      mockAvgScore: 91.5,
      enrollmentByStatus: { APPROVED: 3 },
      appointmentByStatus: { COMPLETED: 2 },
      examRegByStatus: { PASSED: 1 },
    })

    const wrapper = mountDashboard()
    await flushPromises()
    await nextTick()

    const chart = wrapper.get('[data-testid="dashboard-chart"]')
    expect(chart.find('[data-testid="status-bar-svg"]').exists()).toBe(true)
    expect(chart.get('[data-testid="status-bar-legend"]').text()).toContain('招生')
    expect(chart.get('[data-testid="status-bar-legend"]').text()).toContain('预约')
    expect(chart.get('[data-testid="status-bar-legend"]').text()).toContain('报考')

    const xLabels = chart.findAll('[data-testid="status-bar-x-label"]').map((el) => el.text())
    expect(xLabels).toEqual(['已通过', '已完成', '考试通过'])

    // Hover & keyboard focus interaction displays tooltip
    expect(chart.find('[data-testid="status-bar-tooltip"]').exists()).toBe(false)
    await chart.get('[data-testid="status-bar-group-0"]').trigger('mouseenter')
    await nextTick()
    expect(chart.get('[data-testid="status-bar-tooltip"]').text()).toContain('已通过')
    expect(chart.get('[data-testid="status-bar-tooltip"]').text()).toContain('招生')
    expect(chart.get('[data-testid="status-bar-tooltip"]').text()).toContain('3')

    await chart.get('[data-testid="status-bar-svg"]').trigger('mouseleave')
    await nextTick()
    expect(chart.find('[data-testid="status-bar-tooltip"]').exists()).toBe(false)

    await chart.get('[data-testid="status-bar-group-1"]').trigger('focus')
    await nextTick()
    expect(chart.get('[data-testid="status-bar-tooltip"]').text()).toContain('已完成')
    expect(chart.get('[data-testid="status-bar-tooltip"]').text()).toContain('2')

    expect(wrapper.text()).toContain('招生 / 预约 / 报考状态分布')
  })

  it('reactively updates pure SVG chart and tooltip palette when workspace theme toggles between light and dark', async () => {
    api.reportDashboard.mockResolvedValue({
      studentTotal: 12,
      mockAvgScore: 91.5,
      enrollmentByStatus: { APPROVED: 3 },
      appointmentByStatus: { COMPLETED: 2 },
      examRegByStatus: { PASSED: 1 },
    })

    const wrapper = mountDashboard()
    await flushPromises()
    await nextTick()

    const chart = wrapper.get('[data-testid="dashboard-chart"]')
    await chart.get('[data-testid="status-bar-group-0"]').trigger('mouseenter')
    await nextTick()

    const lightBarFill = chart.get('[data-testid="status-bar-rect-0-0"]').attributes('fill')
    const lightTooltipBg = chart.get('[data-testid="status-bar-tooltip"]').attributes('style')
    expect(chart.attributes('data-theme')).toBe('light')

    useWorkspaceTheme().setTheme('dark')
    await nextTick()

    expect(chart.attributes('data-theme')).toBe('dark')
    expect(chart.get('[data-testid="status-bar-rect-0-0"]').attributes('fill')).not.toBe(lightBarFill)
    expect(chart.get('[data-testid="status-bar-tooltip"]').attributes('style')).not.toBe(lightTooltipBg)
  })

  it('tilts X-axis labels cleanly when there are more than 6 status categories', async () => {
    api.reportDashboard.mockResolvedValue({
      studentTotal: 20,
      mockAvgScore: 90,
      enrollmentByStatus: { PENDING: 1, APPROVED: 2, REJECTED: 1, CANCELLED: 1 },
      appointmentByStatus: { BOOKED: 2, COMPLETED: 3, NO_SHOW: 1 },
      examRegByStatus: { SUBMITTED: 2, PASSED: 4 },
    })

    const wrapper = mountDashboard()
    await flushPromises()
    await nextTick()

    const labels = wrapper.findAll('[data-testid="status-bar-x-label"]')
    expect(labels.length).toBeGreaterThan(6)
    expect(labels[0].attributes('transform')).toContain('rotate(-24')
  })

  it('supports KeepAlive onActivated gentle background refresh without skeleton flicker', async () => {
    api.reportDashboard
      .mockResolvedValueOnce({
        studentTotal: 12,
        mockAvgScore: 90,
        enrollmentByStatus: { APPROVED: 3 },
        appointmentByStatus: {},
        examRegByStatus: {},
      })
      .mockResolvedValueOnce({
        studentTotal: 15,
        mockAvgScore: 93,
        enrollmentByStatus: { APPROVED: 5 },
        appointmentByStatus: {},
        examRegByStatus: {},
      })

    const activeView = ref('dashboard')
    const DummyOther = defineComponent({
      name: 'DummyOther',
      render: () => h('div', 'other-view'),
    })

    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, null, {
            default: () =>
              activeView.value === 'dashboard'
                ? h(Dashboard, { key: 'dash' })
                : h(DummyOther, { key: 'other' }),
          })
      },
    })

    const hostWrapper = mount(Host, {
      attachTo: document.body,
      global: {
        stubs: {
          RoleAgentShortcut: true,
        },
      },
    })
    await flushPromises()
    expect(api.reportDashboard).toHaveBeenCalledTimes(1)
    expect(hostWrapper.text()).toContain('12')

    activeView.value = 'other'
    await nextTick()
    activeView.value = 'dashboard'
    await nextTick()

    expect(hostWrapper.find('[data-slot="ws-stat-card"] [data-slot="skeleton"]').exists()).toBe(false)
    expect(hostWrapper.text()).toContain('12')

    await flushPromises()
    expect(api.reportDashboard).toHaveBeenCalledTimes(2)
    expect(hostWrapper.text()).toContain('15')
    expect(hostWrapper.find('[data-testid="status-bar-svg"]').exists()).toBe(true)
  })

  it('re-syncs theme colors immediately on KeepAlive reactivation when theme changed while inactive', async () => {
    const refreshDeferred = deferred()
    api.reportDashboard
      .mockResolvedValueOnce({
        studentTotal: 12,
        mockAvgScore: 90,
        enrollmentByStatus: { APPROVED: 3 },
        appointmentByStatus: {},
        examRegByStatus: {},
      })
      .mockReturnValueOnce(refreshDeferred.promise)

    const activeView = ref('dashboard')
    const DummyOther = defineComponent({
      name: 'DummyOther',
      render: () => h('div', 'other-view'),
    })
    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, null, {
            default: () =>
              activeView.value === 'dashboard'
                ? h(Dashboard, { key: 'dash' })
                : h(DummyOther, { key: 'other' }),
          })
      },
    })

    const hostWrapper = mount(Host, {
      attachTo: document.body,
      global: { stubs: { RoleAgentShortcut: true } },
    })
    await flushPromises()
    await nextTick()

    const lightFill = hostWrapper.get('[data-testid="status-bar-rect-0-0"]').attributes('fill')

    activeView.value = 'other'
    await nextTick()

    useWorkspaceTheme().setTheme('dark')
    await nextTick()

    activeView.value = 'dashboard'
    await nextTick()
    await nextTick()

    expect(hostWrapper.get('[data-testid="dashboard-chart"]').attributes('data-theme')).toBe('dark')
    expect(hostWrapper.get('[data-testid="status-bar-rect-0-0"]').attributes('fill')).not.toBe(lightFill)

    refreshDeferred.reject(new Error('后台刷新失败'))
    await flushPromises()
  })

  it('renders deferred chart on KeepAlive reactivation when initial request resolved while inactive', async () => {
    const initialDeferred = deferred()
    api.reportDashboard
      .mockReturnValueOnce(initialDeferred.promise)
      .mockRejectedValueOnce(new Error('后台刷新失败'))

    const activeView = ref('dashboard')
    const DummyOther = defineComponent({
      name: 'DummyOther',
      render: () => h('div', 'other-view'),
    })
    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, null, {
            default: () =>
              activeView.value === 'dashboard'
                ? h(Dashboard, { key: 'dash' })
                : h(DummyOther, { key: 'other' }),
          })
      },
    })

    const hostWrapper = mount(Host, {
      attachTo: document.body,
      global: { stubs: { RoleAgentShortcut: true } },
    })
    await nextTick()

    activeView.value = 'other'
    await nextTick()

    initialDeferred.resolve({
      studentTotal: 19,
      mockAvgScore: 94.2,
      enrollmentByStatus: { APPROVED: 4 },
      appointmentByStatus: {},
      examRegByStatus: {},
    })
    await flushPromises()

    activeView.value = 'dashboard'
    await nextTick()
    await flushPromises()

    expect(hostWrapper.find('[data-testid="status-bar-svg"]').exists()).toBe(true)
    expect(hostWrapper.text()).toContain('19')
  })

  it('recovers from an initial failure when the dashboard is retried', async () => {
    api.reportDashboard
      .mockRejectedValueOnce(new Error('首次请求失败'))
      .mockResolvedValueOnce({
        studentTotal: 8,
        mockAvgScore: 88,
        enrollmentByStatus: { APPROVED: 2 },
        appointmentByStatus: {},
        examRegByStatus: {},
      })

    const wrapper = mountDashboard()
    await flushPromises()
    expect(wrapper.text()).toContain('首次请求失败')
    expect(wrapper.find('[data-testid="status-bar-svg"]').exists()).toBe(false)

    await wrapper.get('[data-testid="dashboard-retry"]').trigger('click')
    await flushPromises()
    await nextTick()

    expect(wrapper.text()).not.toContain('首次请求失败')
    expect(wrapper.text()).toContain('8')
    expect(wrapper.find('[data-testid="status-bar-svg"]').exists()).toBe(true)
  })

  it('does not update state if the request completes after unmount', async () => {
    let resolveRequest
    api.reportDashboard.mockReturnValue(new Promise((resolve) => { resolveRequest = resolve }))
    const wrapper = mountDashboard()

    wrapper.unmount()
    resolveRequest({
      studentTotal: 20,
      mockAvgScore: 90,
      enrollmentByStatus: {},
      appointmentByStatus: {},
      examRegByStatus: {},
    })
    await flushPromises()

    expect(document.body.querySelector('[data-testid="status-bar-svg"]')).toBeNull()
  })

  it('keeps the workspace usable and offers retry when dashboard data fails', async () => {
    api.reportDashboard.mockRejectedValueOnce(new Error('看板服务暂时不可用'))
    const wrapper = mountDashboard()
    await flushPromises()

    expect(wrapper.text()).toContain('数据看板')
    expect(wrapper.text()).toContain('看板服务暂时不可用')
    expect(wrapper.get('[data-testid="dashboard-retry"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="status-bar-svg"]').exists()).toBe(false)
  })

  it('exports reports from the header DropdownMenu and suppresses duplicate interceptor error toasts', async () => {
    api.reportDashboard.mockResolvedValue({
      studentTotal: 12,
      mockAvgScore: 91.5,
      enrollmentByStatus: { APPROVED: 3 },
      appointmentByStatus: {},
      examRegByStatus: {},
    })
    const blob = new Blob(['id\n1'])
    api.reportExportEnrollments.mockResolvedValueOnce(blob)
    const handledError = Object.assign(new Error('服务端拒绝'), { __handledByInterceptor: true })
    api.reportExportUsers.mockRejectedValueOnce(handledError)

    const wrapper = mountDashboard()
    await flushPromises()

    const trigger = wrapper.get('[data-testid="dashboard-export-trigger"]')
    await trigger.trigger('keydown', { key: 'Enter' })
    await flushPromises()
    await nextTick()

    const items = Array.from(document.body.querySelectorAll('[data-slot="dropdown-menu-item"]'))
    expect(items.map((el) => el.textContent.trim())).toEqual([
      '导出招生',
      '导出预约',
      '导出培训',
      '导出报考',
      '导出账号',
    ])

    items[0].click()
    await flushPromises()
    expect(api.reportExportEnrollments).toHaveBeenCalledTimes(1)
    expect(download.downloadBlob).toHaveBeenCalledWith(blob, 'enrollments.csv')
    expect(message.success).toHaveBeenCalledWith('导出已开始')

    await trigger.trigger('keydown', { key: 'Enter' })
    await flushPromises()
    await nextTick()
    const itemsReopened = Array.from(document.body.querySelectorAll('[data-slot="dropdown-menu-item"]'))
    itemsReopened[4].click()
    await flushPromises()
    expect(api.reportExportUsers).toHaveBeenCalledTimes(1)
    expect(message.error).not.toHaveBeenCalled()
  })

  it('renders pure-SVG student review trend card from reportDashboard payload', async () => {
    api.reportDashboard.mockResolvedValue({
      studentTotal: 32,
      mockAvgScore: 90.25,
      enrollmentByStatus: { APPROVED: 12 },
      appointmentByStatus: { COMPLETED: 18 },
      examRegByStatus: { PASSED: 9 },
      reviewTrend: {
        type: 'review_trend',
        title: '近 90 天学员评价趋势',
        scopeLabel: '全平台学员评价',
        windowDays: 90,
        totalReviews: 16,
        avgSchoolStars: 4.69,
        avgCoachStars: 4.81,
        positiveRatePct: 93.75,
        lowStarCount: 1,
        starDistribution: [
          { stars: 5, count: 12, ratioPct: 75 },
          { stars: 4, count: 3, ratioPct: 18.75 },
          { stars: 3, count: 0, ratioPct: 0 },
          { stars: 2, count: 1, ratioPct: 6.25 },
          { stars: 1, count: 0, ratioPct: 0 },
        ],
        points: [
          { label: '10-24', reviewCount: 5, avgSchoolStars: 4.6, avgCoachStars: 4.8, positiveRatePct: 100 },
          { label: '11-23', reviewCount: 4, avgSchoolStars: 4.5, avgCoachStars: 4.75, positiveRatePct: 75 },
          { label: '12-23', reviewCount: 7, avgSchoolStars: 4.86, avgCoachStars: 4.86, positiveRatePct: 100 },
        ],
      },
    })

    const wrapper = mountDashboard()
    await flushPromises()
    await nextTick()

    expect(wrapper.find('[data-testid="status-bar-svg"]').exists()).toBe(true)
    const trendCard = wrapper.get('[data-testid="dashboard-review-trend-card"]')
    expect(trendCard.text()).toContain('学员评价趋势')
    expect(trendCard.text()).toContain('16')
    expect(trendCard.text()).toContain('4.69')
    expect(trendCard.text()).toContain('93.75%')
    expect(trendCard.find('[data-testid="ai-review-trend-chart"]').exists()).toBe(true)
  })

  it('renders ReviewInsightCard below review trend card with school highlight/attention coaches and supports cooldown refresh without extra WsStatCard', async () => {
    store.isAdmin = false
    store.isSchool = true
    store.user = { roleCode: 'SCHOOL' }
    api.reportDashboard.mockResolvedValue({
      studentTotal: 20,
      mockAvgScore: 90,
      enrollmentByStatus: { APPROVED: 8 },
      appointmentByStatus: { COMPLETED: 10 },
      examRegByStatus: { PASSED: 5 },
    })
    api.workspaceReviewInsight.mockResolvedValue({
      primary: {
        targetType: 'SCHOOL',
        targetId: 1,
        status: 'READY',
        reviewCount: 16,
        avgStars: 4.75,
        summaryText: '本校教练耐心细致，仅周末约车存在轻微排队。',
        dimensions: [
          { key: 'PATIENCE', label: '教学耐心', score: 4.9, mentionCount: 10 },
          { key: 'BOOKING', label: '约车响应', score: 4.1, mentionCount: 6 },
          { key: 'FACILITY', label: '场地车况', score: null, mentionCount: 0 },
          { key: 'PRICING', label: '收费透明', score: 4.8, mentionCount: 5 },
          { key: 'EFFICIENCY', label: '拿证效率', score: 4.6, mentionCount: 4 },
        ],
        pros: [{ label: '教学耐心', count: 10 }],
        cons: [{ label: '周末约车紧张', count: 2 }],
        aiGenerated: true,
        generatedAt: '2026-12-26 18:00:00',
      },
      highlightCoaches: [
        { coachId: 3, coachName: '张教练', reviewCount: 10, avgStars: 4.9, topTags: ['教学耐心', '一把过'] },
      ],
      attentionCoaches: [
        { coachId: 5, coachName: '王教练', reviewCount: 4, avgStars: 3.5, topTags: ['约车难'] },
      ],
      cooldownRemainingSeconds: 0,
    })
    api.refreshWorkspaceReviewInsight.mockResolvedValueOnce({
      primary: {
        targetType: 'SCHOOL',
        targetId: 1,
        status: 'READY',
        reviewCount: 16,
        avgStars: 4.75,
        summaryText: '重新提炼后的本校口碑结论。',
        dimensions: [{ key: 'PATIENCE', label: '教学耐心', score: 4.9, mentionCount: 10 }],
        pros: [{ label: '教学耐心', count: 10 }],
        cons: [],
        aiGenerated: true,
        generatedAt: '2026-12-26 18:05:00',
      },
      highlightCoaches: [
        { coachId: 3, coachName: '张教练', reviewCount: 10, avgStars: 4.9, topTags: ['教学耐心'] },
      ],
      attentionCoaches: [],
      cooldownRemainingSeconds: 25,
    })

    const wrapper = mountDashboard()
    await flushPromises()
    await nextTick()

    expect(wrapper.find('[data-testid="status-bar-svg"]').exists()).toBe(true)
    expect(wrapper.findAll('[data-slot="ws-stat-card"]')).toHaveLength(4)

    const insightCard = wrapper.get('[data-testid="dashboard-review-insight-card"]')
    expect(insightCard.text()).toContain('本校教练耐心细致')
    expect(insightCard.get('[data-testid="dashboard-highlight-coaches"]').text()).toContain('张教练')
    expect(insightCard.get('[data-testid="dashboard-attention-coaches"]').text()).toContain('王教练')

    const refreshBtn = insightCard.get('[data-testid="review-insight-refresh-btn"]')
    expect(refreshBtn.text()).toBe('重新提炼口碑')
    await refreshBtn.trigger('click')
    await flushPromises()

    expect(api.refreshWorkspaceReviewInsight).toHaveBeenCalledTimes(1)
    expect(insightCard.text()).toContain('重新提炼后的本校口碑结论。')
    expect(refreshBtn.element.disabled).toBe(true)
    expect(refreshBtn.text()).toContain('25')
  })
})

import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { nextTick, reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

import DrivingAgentPanel from './DrivingAgentPanel.vue'
import { resetGlobalAgentRunTracker } from '@/features/agent/useGlobalAgentRunTracker'
import {
  computePresetExamDate,
  storageKeyForUser,
} from '@/features/agent/studentPreferences'

const storeState = vi.hoisted(() => ({
  user: { id: 42, username: 'stu42', roleCode: 'STUDENT' },
}))
const store = reactive(storeState)

const agentApi = vi.hoisted(() => ({
  drivingAgentAdvice: vi.fn(),
  drivingAgentAdviceAsync: vi.fn(),
  aiAgentRuns: vi.fn(),
  aiAgentRun: vi.fn(),
  aiRecentAgentRun: vi.fn(),
  streamAgentRunEvents: vi.fn(),
}))

const routerMock = vi.hoisted(() => ({
  push: vi.fn(),
}))

vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('@/api/ai', () => agentApi)
vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal()),
  useRouter: () => routerMock,
}))

const stubs = {
  AgentRunHistory: {
    template: '<div data-history>key={{ refreshKey }}</div>',
    props: ['agentType', 'refreshKey'],
  },
  AgentDelivery: {
    template: '<div data-delivery>{{ delivery }}</div>',
    props: ['delivery', 'title'],
  },
}

enableAutoUnmount(afterEach)

function mountPanel() {
  return mount(DrivingAgentPanel, { global: { stubs } })
}

describe('DrivingAgentPanel.vue personalization & v2 dashboard integration', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    resetGlobalAgentRunTracker()
    store.user = { id: 42, username: 'stu42', roleCode: 'STUDENT' }
    agentApi.aiRecentAgentRun.mockResolvedValue({ items: [], total: 0 })
    agentApi.aiAgentRuns.mockResolvedValue({ items: [], total: 0 })
    agentApi.drivingAgentAdviceAsync.mockResolvedValue({ runId: 801, status: 'RUNNING' })
    agentApi.aiAgentRun.mockResolvedValue({ id: 801, status: 'RUNNING' })
    agentApi.streamAgentRunEvents.mockResolvedValue(undefined)
  })

  afterEach(() => {
    resetGlobalAgentRunTracker()
    localStorage.clear()
  })

  it('starts with preferences collapsed, omits preferences on untouched default submit, and expands on click', async () => {
    const wrapper = mountPanel()
    await flushPromises()

    const toggle = wrapper.get('[data-testid="student-preferences-toggle"]')
    expect(toggle.attributes('aria-expanded')).toBe('false')
    expect(toggle.text()).toContain('个性化备考设置')
    expect(toggle.text()).toContain('每日 30 分钟 · 精简清单')
    expect(wrapper.find('[data-testid="student-preferences-panel"]').exists()).toBe(false)

    await wrapper.get('[data-testid="driving-agent-async"]').trigger('click')
    await flushPromises()

    expect(agentApi.drivingAgentAdviceAsync).toHaveBeenCalledWith({
      subject: 1,
      windowDays: 365,
      goal: '提升理论考试通过率',
      topK: 3,
    })
  })

  it('submits structured preferences, persists per user in localStorage, isolates across users, and resets cleanly', async () => {
    const wrapper = mountPanel()
    await flushPromises()

    // Open preference panel
    await wrapper.get('[data-testid="student-preferences-toggle"]').trigger('click')
    await nextTick()
    expect(wrapper.get('[data-testid="student-preferences-panel"]').exists()).toBe(true)

    // Pick 7-day countdown, 60 min, SPRINT pace, 2 focus areas, DETAILED style
    await wrapper.get('[data-testid="pref-countdown-7"]').trigger('click')
    await wrapper.get('[data-testid="pref-minutes-60"]').trigger('click')
    await wrapper.get('[data-testid="pref-pace-SPRINT"]').trigger('click')
    await wrapper.get('[data-testid="pref-focus-WRONG_BOOK"]').trigger('click')
    await wrapper.get('[data-testid="pref-focus-TRICKY_RULES"]').trigger('click')
    await wrapper.get('[data-testid="pref-style-DETAILED"]').trigger('click')
    await nextTick()

    const expectedDate = computePresetExamDate(7)
    expect(wrapper.get('[data-testid="student-preferences-toggle"]').text()).toContain('每日 60 分钟')
    expect(wrapper.get('[data-testid="student-preferences-toggle"]').text()).toContain('冲刺')

    // Saved under user 42
    const storedRaw = localStorage.getItem(storageKeyForUser(42))
    expect(storedRaw).toBeTruthy()
    expect(JSON.parse(storedRaw)).toEqual({
      targetExamDate: expectedDate,
      dailyMinutes: 60,
      studyPace: 'SPRINT',
      focusAreas: ['WRONG_BOOK', 'TRICKY_RULES'],
      reportStyle: 'DETAILED',
    })

    // Submit includes structured preferences
    await wrapper.get('[data-testid="driving-agent-async"]').trigger('click')
    await flushPromises()

    expect(agentApi.drivingAgentAdviceAsync).toHaveBeenCalledWith({
      subject: 1,
      windowDays: 365,
      goal: '提升理论考试通过率',
      topK: 3,
      preferences: {
        targetExamDate: expectedDate,
        dailyMinutes: 60,
        studyPace: 'SPRINT',
        focusAreas: ['WRONG_BOOK', 'TRICKY_RULES'],
        reportStyle: 'DETAILED',
      },
    })

    // Switching user isolates stored preferences
    store.user = { id: 99, username: 'stu99', roleCode: 'STUDENT' }
    await nextTick()
    expect(wrapper.get('[data-testid="student-preferences-toggle"]').text()).toContain('每日 30 分钟 · 精简清单')
    expect(localStorage.getItem(storageKeyForUser(99))).toBeNull()

    // Switching back restores user 42 preferences
    store.user = { id: 42, username: 'stu42', roleCode: 'STUDENT' }
    await nextTick()
    expect(wrapper.get('[data-testid="student-preferences-toggle"]').text()).toContain('每日 60 分钟')

    // Reset button restores defaults and removes localStorage entry
    agentApi.aiAgentRun.mockResolvedValueOnce({ id: 801, status: 'SUCCEEDED', result: { delivery: '## 计划\n完成。' } })
    wrapper.unmount()

    const freshWrapper = mountPanel()
    await flushPromises()
    await freshWrapper.get('[data-testid="student-preferences-toggle"]').trigger('click')
    await freshWrapper.get('[data-testid="student-preferences-reset"]').trigger('click')
    await nextTick()

    expect(localStorage.getItem(storageKeyForUser(42))).toBeNull()
    expect(freshWrapper.get('[data-testid="student-preferences-toggle"]').text()).toContain('每日 30 分钟 · 精简清单')

    agentApi.drivingAgentAdviceAsync.mockClear()
    await freshWrapper.get('[data-testid="driving-agent-async"]').trigger('click')
    await flushPromises()

    expect(agentApi.drivingAgentAdviceAsync).toHaveBeenCalledWith({
      subject: 1,
      windowDays: 365,
      goal: '提升理论考试通过率',
      topK: 3,
    })
  })

  it('renders v2 5-card dashboard with ScoreTrendChart and routes highlight/quick action clicks through vue-router', async () => {
    agentApi.drivingAgentAdviceAsync.mockResolvedValueOnce({ runId: 802, status: 'RUNNING' })
    agentApi.aiAgentRun.mockResolvedValueOnce({
      id: 802,
      status: 'SUCCEEDED',
      delivery: '## 学情诊断与现状定位\n\n继续巩固。',
      result: {
        subject: 1,
        windowDays: 30,
        contractVersion: 'v2',
        planBudget: {
          dailyMinutes: 30,
          effectivePace: 'SPRINT',
          daysToExam: 7,
          dailyTotalQuestions: 50,
        },
        delivery: '## 学情诊断与现状定位\n\n继续巩固。',
        dashboard: {
          statusBadge: {
            level: 'ATTENTION',
            label: '冲刺查漏',
            headline: '科目一 · 每日 30 分钟冲刺方案 · 距考 7 天',
          },
          metricCards: [
            { key: 'readiness', label: '备考就绪度', value: '查漏补缺', unit: '', tone: 'warning', hint: '最近 88 分' },
            { key: 'average_score', label: '模拟平均分', value: '84', unit: '分', tone: 'warning', hint: '平均每题 18 秒' },
            { key: 'pass_rate', label: '模拟通过率', value: '50', unit: '%', tone: 'danger', hint: '累计模拟 4 次' },
            { key: 'wrong_count', label: '积压错题', value: '23', unit: '题', tone: 'danger', hint: '顽固错题 6 题' },
            { key: 'daily_plan', label: '今日计划', value: '50', unit: '题', tone: 'info', hint: '约 30 分钟 · 距考 7 天' },
          ],
          chartSeries: [
            {
              type: 'line-trend',
              title: '近期模拟成绩走势',
              referenceValue: 90,
              referenceLabel: '及格线 90 分',
              items: [
                { label: '12-08', value: 78, unit: '分', tone: 'danger' },
                { label: '12-12', value: 86, unit: '分', tone: 'warning' },
                { label: '12-16', value: 92, unit: '分', tone: 'good' },
              ],
            },
          ],
          highlights: [
            {
              title: '交通标志',
              level: 'HIGH',
              levelLabel: '高危交集',
              reason: '错题 8 题 · 顽固错题 3 题',
              action: '优先刷完该章错题',
              actionRoute: {
                path: '/app/wrong-book',
                query: { subject: '1', chapter: '交通标志' },
                label: '去练该章错题',
              },
            },
          ],
          plainActions: ['今天先练 15 题交通标志错题'],
          quickActions: [
            { path: '/app/mock-exam', query: { subject: '1', mode: 'wrong-book' }, label: '开始错题巩固' },
            { path: '/app/mock-exam', query: { subject: '1', mode: 'simulation' }, label: '开始全真模拟' },
          ],
        },
      },
    })

    const wrapper = mountPanel()
    await flushPromises()
    await wrapper.get('[data-testid="driving-agent-async"]').trigger('click')
    await flushPromises()

    expect(wrapper.findAll('[data-testid="dashboard-metric-card"]')).toHaveLength(5)
    expect(wrapper.get('[data-testid="dashboard-trend-chart"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="dashboard-quick-actions"]').exists()).toBe(true)

    await wrapper.get('[data-testid="highlight-action-route"]').trigger('click')
    expect(routerMock.push).toHaveBeenCalledWith({
      path: '/app/wrong-book',
      query: { subject: '1', chapter: '交通标志' },
    })

    const quickBtns = wrapper.findAll('[data-testid="dashboard-quick-action"]')
    expect(quickBtns).toHaveLength(2)
    await quickBtns[1].trigger('click')
    expect(routerMock.push).toHaveBeenCalledWith({
      path: '/app/mock-exam',
      query: { subject: '1', mode: 'simulation' },
    })

    // Editing form preferences after a report is shown must not mutate the displayed report subtitle.
    expect(wrapper.text()).toContain('科目一 · 近 30 天学习概览 · 每日 30 分钟 · 冲刺 · 距考 7 天')
    await wrapper.get('[data-testid="student-preferences-toggle"]').trigger('click')
    await wrapper.get('[data-testid="pref-minutes-90"]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('科目一 · 近 30 天学习概览 · 每日 30 分钟 · 冲刺 · 距考 7 天')
    expect(wrapper.text()).not.toContain('科目一 · 近 30 天学习概览 · 每日 90 分钟')
  })
})

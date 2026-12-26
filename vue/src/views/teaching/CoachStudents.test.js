import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { KeepAlive, defineComponent, h, nextTick, ref } from 'vue'
import CoachStudents from './CoachStudents.vue'

const api = vi.hoisted(() => ({
  coachMyStudents: vi.fn(),
  rosterLearningStage: vi.fn(),
  workspaceReviewInsight: vi.fn(),
  refreshWorkspaceReviewInsight: vi.fn(),
}))
const copilotApi = vi.hoisted(() => ({
  coachStudentPrepCard: vi.fn(),
}))
const message = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn(), warning: vi.fn() }))

vi.mock('@/api/biz', () => ({
  coachMyStudents: api.coachMyStudents,
  rosterLearningStage: api.rosterLearningStage,
  workspaceReviewInsight: api.workspaceReviewInsight,
  refreshWorkspaceReviewInsight: api.refreshWorkspaceReviewInsight,
}))
vi.mock('@/api/copilot', () => copilotApi)
vi.mock('@/stores/user', () => ({ useUserStore: () => ({ isCoach: true }) }))
vi.mock('element-plus', async (importOriginal) => ({ ...(await importOriginal()), ElMessage: message }))

const stubs = {
  RoleAgentShortcut: {
    props: ['suggestion'],
    template: '<button data-testid="role-agent-shortcut" :data-analysis-type="suggestion?.analysisType">{{ suggestion?.label || "智能分析" }}</button>',
  },
}

afterEach(() => {
  document.body.innerHTML = ''
})

enableAutoUnmount(afterEach)

describe('CoachStudents resilience', () => {
  beforeEach(() => {
    api.coachMyStudents.mockReset()
    api.rosterLearningStage.mockReset()
    api.rosterLearningStage.mockResolvedValue({})
    api.workspaceReviewInsight.mockReset()
    api.refreshWorkspaceReviewInsight.mockReset()
    api.workspaceReviewInsight.mockResolvedValue({
      primary: { status: 'EMPTY', reviewCount: 0, dimensions: [], pros: [], cons: [] },
      highlightCoaches: [],
      attentionCoaches: [],
      cooldownRemainingSeconds: 0,
    })
    message.success.mockReset()
    message.error.mockReset()
  })

  it('keeps the page usable and recovers after a failed student request', async () => {
    api.coachMyStudents
      .mockRejectedValueOnce(new Error('学员服务暂时不可用'))
      .mockResolvedValueOnce([{ nickname: '李学员' }])
      .mockResolvedValue([{ nickname: '李学员' }])

    const wrapper = mount(CoachStudents, { attachTo: document.body, global: { stubs } })
    await flushPromises()
    expect(api.coachMyStudents).toHaveBeenCalledTimes(1)

    expect(wrapper.text()).toContain('我的学员')
    expect(wrapper.text()).toContain('学员服务暂时不可用')
    expect(wrapper.get('[data-testid="coach-students-retry"]').exists()).toBe(true)

    await wrapper.get('[data-testid="coach-students-retry"]').trigger('click')
    await flushPromises()

    expect(wrapper.text()).not.toContain('学员服务暂时不可用')
    expect(wrapper.text()).toContain('李学员')
  })

  it('stops loading when the latest refresh completes even if an older request is still pending', async () => {
    const requests = []
    api.coachMyStudents.mockImplementation(() => new Promise((resolve) => requests.push(resolve)))
    const wrapper = mount(CoachStudents, { attachTo: document.body, global: { stubs } })
    expect(api.coachMyStudents).toHaveBeenCalledTimes(1)

    const refresh = wrapper.findAll('button').find((button) => button.text() === '刷新')
    await refresh.trigger('click')
    await flushPromises()
    await wrapper.vm.$nextTick()
    expect(refresh.attributes('data-loading')).toBe('true')

    expect(api.coachMyStudents).toHaveBeenCalledTimes(2)
    requests[1]([{ nickname: '手工刷新结果' }])
    await flushPromises()
    expect(refresh.attributes('data-loading')).toBe('false')
    expect(wrapper.text()).toContain('手工刷新结果')
  })

  it('starts a new request immediately during an active load and keeps the latest response', async () => {
    const requests = []
    api.coachMyStudents.mockImplementation(() => new Promise((resolve) => requests.push(resolve)))
    const wrapper = mount(CoachStudents, { attachTo: document.body, global: { stubs } })
    expect(api.coachMyStudents).toHaveBeenCalledTimes(1)
    const refresh = wrapper.vm.load()

    expect(api.coachMyStudents).toHaveBeenCalledTimes(2)
    requests[1]([{ nickname: '新学员' }])
    await flushPromises()

    requests[0]([{ nickname: '旧学员' }])
    await refresh
    await flushPromises()

    expect(wrapper.text()).toContain('新学员')
    expect(wrapper.text()).not.toContain('旧学员')
    expect(wrapper.vm.loading).toBe(false)
    expect(api.coachMyStudents).toHaveBeenCalledTimes(2)
  })

  it('does not update state when a request completes after unmount', async () => {
    let resolveRequest
    api.coachMyStudents.mockImplementation(() => new Promise((resolve) => {
      resolveRequest = resolve
    }))
    const wrapper = mount(CoachStudents, { attachTo: document.body, global: { stubs } })

    await wrapper.vm.$nextTick()
    expect(wrapper.vm.loading).toBe(true)
    wrapper.unmount()

    resolveRequest([{ nickname: '卸载后结果' }])
    await flushPromises()

    expect(wrapper.vm.list).toEqual([])
    expect(wrapper.vm.error).toBe('')
    expect(wrapper.vm.loading).toBe(true)
  })
})

describe('CoachStudents Precision Zinc Studio workspace (WsCoachStudents)', () => {
  const wsStubs = {
    RoleAgentShortcut: {
      props: ['suggestion'],
      template: '<button data-testid="role-agent-shortcut" :data-analysis-type="suggestion?.analysisType">{{ suggestion?.label || "智能分析" }}</button>',
    },
  }

  function mountWs() {
    return mount(CoachStudents, { attachTo: document.body, global: { stubs: wsStubs } })
  }

  beforeEach(() => {
    api.coachMyStudents.mockReset()
    api.rosterLearningStage.mockReset()
    api.rosterLearningStage.mockResolvedValue({})
    api.workspaceReviewInsight.mockReset()
    api.refreshWorkspaceReviewInsight.mockReset()
    api.workspaceReviewInsight.mockResolvedValue({
      primary: {
        targetType: 'COACH',
        targetId: 3,
        status: 'READY',
        reviewCount: 12,
        avgStars: 4.92,
        summaryText: '讲解耐心细致，科二点位指导清晰。',
        dimensions: [
          { key: 'PATIENCE', label: '教学耐心', score: 4.9, mentionCount: 8 },
          { key: 'BOOKING', label: '约车响应', score: 4.7, mentionCount: 5 },
          { key: 'FACILITY', label: '场地车况', score: null, mentionCount: 0 },
          { key: 'PRICING', label: '收费透明', score: 4.8, mentionCount: 3 },
          { key: 'EFFICIENCY', label: '拿证效率', score: 4.8, mentionCount: 4 },
        ],
        pros: [{ label: '教学耐心', count: 8 }, { label: '点位清晰', count: 5 }],
        cons: [],
        aiGenerated: true,
        generatedAt: '2026-12-26 18:00:00',
      },
      highlightCoaches: [],
      attentionCoaches: [],
      cooldownRemainingSeconds: 0,
    })
    message.success.mockReset()
    message.error.mockReset()
    api.coachMyStudents.mockResolvedValue([
      {
        studentId: 101,
        nickname: '张理论',
        phone: '13800001001',
        email: 'zhang@example.com',
        learningStage: 1,
        appointmentBooked: 1,
        appointmentCheckedIn: 0,
        appointmentCompleted: 2,
        trainingCount: 3,
        recentAppointments: [{ id: 11, subjectType: 'SUBJECT2', appointmentTime: '2026-12-20 09:00:00', status: 'BOOKED' }],
        recentTrainings: [{ id: 21, subjectType: 'SUBJECT2', trainingDate: '2026-12-18', durationHours: '2', score: 92 }],
      },
      {
        studentId: 102,
        nickname: '李实操',
        phone: '13800001002',
        email: 'li@example.com',
        learningStage: 2,
        appointmentBooked: 2,
        appointmentCheckedIn: 1,
        appointmentCompleted: 4,
        trainingCount: 5,
        recentAppointments: [],
        recentTrainings: [],
      },
      {
        studentId: 103,
        nickname: '王科三',
        phone: '13800001003',
        email: 'wang@example.com',
        learningStage: 3,
        appointmentBooked: 0,
        appointmentCheckedIn: 0,
        appointmentCompleted: 6,
        trainingCount: 8,
      },
      {
        studentId: 104,
        nickname: '赵科四',
        phone: '13800001004',
        email: 'zhao@example.com',
        learningStage: 4,
        appointmentBooked: 0,
        appointmentCheckedIn: 0,
        appointmentCompleted: 8,
        trainingCount: 10,
      },
      {
        studentId: 105,
        nickname: '周结业',
        phone: '13800001005',
        email: 'zhou@example.com',
        learningStage: 5,
        appointmentBooked: 0,
        appointmentCheckedIn: 0,
        appointmentCompleted: 12,
        trainingCount: 14,
      },
    ])
  })

  it('registers WsCoachStudents name, renders RoleAgentShortcut, 3 KPI WsStatCards, stage badges, and count pills', async () => {
    expect(CoachStudents.name).toBe('WsCoachStudents')

    const wrapper = mountWs()
    await flushPromises()

    expect(api.coachMyStudents).toHaveBeenCalledTimes(1)
    expect(wrapper.get('[data-testid="role-agent-shortcut"]').attributes('data-analysis-type')).toBe('STUDENT_RISK_REVIEW')

    const cards = wrapper.findAll('[data-slot="ws-stat-card"]')
    expect(cards).toHaveLength(3)
    expect(cards[0].text()).toContain('名下学员总数')
    expect(cards[0].text()).toContain('5')
    expect(cards[1].text()).toContain('科一·科四理论备考')
    expect(cards[1].text()).toContain('2')
    expect(cards[2].text()).toContain('科二·科三实操训练')
    expect(cards[2].text()).toContain('2')
    expect(cards[2].text()).toContain('已结业 1 人')

    const badges = wrapper.findAll('[data-slot="ws-status-badge"]')
    expect(badges.map((b) => b.text())).toEqual(['科目一', '科目二', '科目三', '科目四', '已结业'])
    expect(wrapper.text()).toContain('待练 1')
    expect(wrapper.text()).toContain('培训 3 次')
  })

  it('filters 100% client-side by keyword and stage 1~5 without extra API requests and renders a single empty state', async () => {
    const wrapper = mountWs()
    await flushPromises()

    for (const key of ['ALL', '1', '2', '3', '4', '5']) {
      expect(wrapper.find(`[data-testid="stage-filter-${key}"]`).exists()).toBe(true)
    }

    await wrapper.get('[data-testid="stage-filter-2"]').trigger('click')
    expect(wrapper.text()).toContain('李实操')
    expect(wrapper.text()).not.toContain('张理论')
    expect(api.coachMyStudents).toHaveBeenCalledTimes(1)

    await wrapper.get('[data-testid="stage-filter-ALL"]').trigger('click')
    await wrapper.get('[data-testid="coach-students-search"]').setValue('13800001003')
    expect(wrapper.text()).toContain('王科三')
    expect(wrapper.text()).not.toContain('李实操')
    expect(api.coachMyStudents).toHaveBeenCalledTimes(1)

    await wrapper.get('[data-testid="coach-students-search"]').setValue('不存在的学员')
    expect(wrapper.findAll('[data-slot="ws-empty-state"]')).toHaveLength(1)
    expect(wrapper.find('.el-empty').exists()).toBe(false)

    api.coachMyStudents.mockResolvedValueOnce([])
    const emptyWrapper = mountWs()
    await flushPromises()
    expect(emptyWrapper.findAll('[data-slot="ws-empty-state"]')).toHaveLength(1)
    expect(emptyWrapper.find('.el-empty').exists()).toBe(false)
  })

  it('opens responsive detail Sheet with profile, recent appointments, and trainings, and supports KeepAlive background refresh', async () => {
    const wrapper = mountWs()
    await flushPromises()

    await wrapper.get('[data-testid="student-detail-101"]').trigger('click')
    await flushPromises()
    await nextTick()

    const sheet = document.body.querySelector('[data-slot="sheet-content"]')
    expect(sheet).toBeTruthy()
    expect(sheet.textContent).toContain('张理论 · 学车详情')
    expect(sheet.textContent).toContain('13800001001')
    expect(sheet.textContent).toContain('2026-12-20 09:00:00')
    expect(sheet.textContent).toContain('2026-12-18')

    api.coachMyStudents
      .mockResolvedValueOnce([{ studentId: 1, nickname: '初始学员', learningStage: 1 }])
      .mockResolvedValueOnce([{ studentId: 1, nickname: '后台刷新学员', learningStage: 2 }])

    const activeView = ref('students')
    const OtherView = defineComponent({ name: 'OtherView', render: () => h('div', 'other') })
    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, null, {
            default: () =>
              activeView.value === 'students'
                ? h(CoachStudents, { key: 'students' })
                : h(OtherView, { key: 'other' }),
          })
      },
    })

    const hostWrapper = mount(Host, { attachTo: document.body, global: { stubs: wsStubs } })
    await flushPromises()
    expect(hostWrapper.text()).toContain('初始学员')

    activeView.value = 'other'
    await nextTick()
    activeView.value = 'students'
    await nextTick()

    expect(hostWrapper.find('[data-slot="ws-table-skeleton-row"]').exists()).toBe(false)
    await flushPromises()
    expect(hostWrapper.text()).toContain('后台刷新学员')
  })

  it('closes open detail Sheet and releases body scroll lock when deactivated inside KeepAlive', async () => {
    const activeView = ref('students')
    const studentsRef = ref(null)
    const OtherView = defineComponent({ name: 'OtherView', render: () => h('div', 'other') })
    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, null, {
            default: () =>
              activeView.value === 'students'
                ? h(CoachStudents, { key: 'students', ref: studentsRef })
                : h(OtherView, { key: 'other' }),
          })
      },
    })

    const hostWrapper = mount(Host, { attachTo: document.body, global: { stubs: wsStubs } })
    try {
      await flushPromises()
      await hostWrapper.get('[data-testid="student-detail-101"]').trigger('click')
      await flushPromises()
      await nextTick()
      await flushPromises()
      await nextTick()

      const studentsVm = studentsRef.value
      expect(studentsVm.detailDlg).toBe(true)
      expect(document.body.querySelector('[data-slot="sheet-content"]')).toBeTruthy()
      expect(document.body.style.overflow).toBe('hidden')

      activeView.value = 'other'
      await flushPromises()
      await nextTick()
      await flushPromises()
      await nextTick()

      expect(studentsVm.detailDlg).toBe(false)
      expect(document.body.querySelector('[data-slot="sheet-content"]')).toBeNull()
      expect(document.body.style.overflow).toBe('')
      expect(document.body.style.pointerEvents).toBe('')
    } finally {
      hostWrapper.unmount()
      document.body.removeAttribute('style')
    }
  })

  it('allows coach to update a bound student learningStage inside the detail Sheet (DEF-11 / COACH-UX-01)', async () => {
    const wrapper = mountWs()
    await flushPromises()

    await wrapper.get('[data-testid="student-detail-101"]').trigger('click')
    await flushPromises()
    await nextTick()

    const stageBtn = document.body.querySelector('[data-testid="coach-stage-option-2"]')
    expect(stageBtn).toBeTruthy()
    stageBtn.click()
    await nextTick()

    const saveBtn = document.body.querySelector('[data-testid="coach-stage-save-btn"]')
    expect(saveBtn).toBeTruthy()
    saveBtn.click()
    await flushPromises()

    expect(api.rosterLearningStage).toHaveBeenCalledWith(101, 2)
    expect(wrapper.vm.current.learningStage).toBe(2)
    expect(message.success).toHaveBeenCalledWith('学车阶段已更新')
  })

  it('renders collapsible personal teaching review insight card below stat cards without adding WsStatCard, WsStatusBadge, WsEmptyState, or duplicate 刷新 button', async () => {
    api.refreshWorkspaceReviewInsight.mockResolvedValueOnce({
      primary: {
        targetType: 'COACH',
        targetId: 3,
        status: 'READY',
        reviewCount: 12,
        avgStars: 4.92,
        summaryText: '最新提炼的本人教学口碑摘要。',
        dimensions: [{ key: 'PATIENCE', label: '教学耐心', score: 5.0, mentionCount: 9 }],
        pros: [{ label: '教学耐心', count: 9 }],
        cons: [],
        aiGenerated: true,
      },
      cooldownRemainingSeconds: 0,
    })

    const wrapper = mountWs()
    await flushPromises()

    // Exact existing stat card and refresh button counts stay intact
    expect(wrapper.findAll('[data-slot="ws-stat-card"]')).toHaveLength(3)
    expect(wrapper.findAll('button').filter((b) => b.text() === '刷新')).toHaveLength(1)

    const panel = wrapper.get('[data-testid="coach-review-insight-panel"]')
    expect(panel.text()).toContain('我的教学口碑 AI 洞察')
    expect(panel.text()).toContain('教学耐心')

    // Expand full 5-dimension insight card and trigger 重新提炼口碑
    await panel.get('[data-testid="coach-insight-toggle"]').trigger('click')
    await nextTick()
    expect(panel.text()).toContain('讲解耐心细致，科二点位指导清晰。')
    expect(panel.findAll('[data-slot="ws-status-badge"]')).toHaveLength(0)

    await panel.get('[data-testid="review-insight-refresh-btn"]').trigger('click')
    await flushPromises()
    expect(api.refreshWorkspaceReviewInsight).toHaveBeenCalledTimes(1)
    expect(panel.text()).toContain('最新提炼的本人教学口碑摘要。')
  })

  it('embeds StudentPrepCardPanel on-demand inside detail Sheet, resets stale card after saving learningStage, and preserves stat/badge/refresh counts (#7B)', async () => {
    copilotApi.coachStudentPrepCard.mockResolvedValue({
      studentId: 101,
      studentName: '张理论',
      learningStage: 1,
      learningStageLabel: '科目一',
      readinessLevel: 'READY',
      readinessLabel: '状态良好',
      headline: '科一基础扎实，建议准备进入科目二倒库入门。',
      metrics: {
        subject1AvgScore: 95.0,
        subject1WrongCount: 4,
        recent14dTrainingCount: 2,
        recent14dTrainingHours: '4.0',
        latestTrainingScore: 92,
        daysSinceLastActivity: 2,
      },
      recommendedSubject: 'SUBJECT2',
      recommendedMinutes: 60,
      todayFocus: ['离合半联动与慢速控车'],
      cautionPoints: ['起步平稳防熄火'],
      drillSequence: ['15分钟离合练习', '45分钟基础倒库'],
      coachScript: '张理论同学科一考得很好，今天咱们开始熟悉科二基本功！',
      source: 'LLM',
      cached: false,
      cooldownRemainingSeconds: 0,
      generatedAt: '2026-12-26 19:00:00',
    })

    const wrapper = mountWs()
    await flushPromises()

    await wrapper.get('[data-testid="student-detail-101"]').trigger('click')
    await flushPromises()
    await nextTick()

    // On-demand: not called until button clicked
    expect(copilotApi.coachStudentPrepCard).not.toHaveBeenCalled()
    expect(wrapper.findAll('[data-slot="ws-stat-card"]')).toHaveLength(3)
    expect(wrapper.findAll('button').filter((b) => b.text() === '刷新')).toHaveLength(1)

    const genBtn = document.body.querySelector('[data-testid="prep-card-generate-btn"]')
    expect(genBtn).not.toBeNull()
    genBtn.click()
    await flushPromises()
    await nextTick()

    expect(copilotApi.coachStudentPrepCard).toHaveBeenCalledWith(101, { forceRefresh: false }, { silentError: true })
    expect(document.body.querySelector('[data-testid="prep-card-content"]').textContent).toContain('科一基础扎实')

    // Updating learningStage in Sheet resets outdated prep card and prompts regeneration
    document.body.querySelector('[data-testid="coach-stage-option-2"]').click()
    await nextTick()
    document.body.querySelector('[data-testid="coach-stage-save-btn"]').click()
    await flushPromises()
    await nextTick()

    expect(document.body.querySelector('[data-testid="prep-card-content"]')).toBeNull()
    expect(document.body.querySelector('[data-testid="prep-card-stage-notice"]').textContent).toContain('学车阶段已变更')
  })
})

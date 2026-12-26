import { readFileSync } from 'node:fs'
import { flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import AiActionCardList from './AiActionCardList.vue'

const api = vi.hoisted(() => ({
  appointmentCreate: vi.fn(),
}))

const message = vi.hoisted(() => ({
  success: vi.fn(),
  error: vi.fn(),
  warning: vi.fn(),
}))

vi.mock('@/api/biz', () => ({
  appointmentCreate: api.appointmentCreate,
}))

vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: message,
}))

describe('AiActionCardList', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('never imports or calls vue-router directly', () => {
    const source = readFileSync('src/components/ai/AiActionCardList.vue', 'utf8')
    expect(source).not.toContain('useRouter')
    expect(source).not.toContain('vue-router')
  })

  it('renders SCHOOL_COMPARE with review pros/cons tags and emits prefill-enroll and inquire-school', async () => {
    const wrapper = mount(AiActionCardList, {
      props: {
        messageId: 'm-compare',
        cards: [
          {
            type: 'SCHOOL_COMPARE',
            title: '为你整理了 2 家在营驾校横向对比',
            subtitle: '可直接预选报名驾校，或发起在线咨询',
            schools: [
              {
                schoolId: 11,
                name: '光谷星辰驾校',
                city: '武汉',
                priceC1: 3280,
                priceC2: 3580,
                ratingAvg: 4.85,
                ratingCount: 18,
                pros: ['教学耐心', '约车响应快'],
                cons: ['周末练车排队'],
                summary: '教练讲解细致、约车响应快，适合稳步拿证。',
              },
              {
                schoolId: 12,
                name: '江夏阳光驾校',
                city: '武汉',
                priceC1: 2980,
                priceC2: 3380,
                ratingAvg: 4.6,
                ratingCount: 9,
                pros: ['收费透明'],
                cons: [],
                summary: '明码标价无隐形收费。',
              },
            ],
          },
        ],
      },
    })

    expect(wrapper.text()).toContain('光谷星辰驾校')
    expect(wrapper.text()).toContain('江夏阳光驾校')
    expect(wrapper.text()).toContain('¥3280')
    expect(wrapper.text()).toContain('教学耐心')
    expect(wrapper.text()).toContain('周末练车排队')

    await wrapper.get('[data-testid="action-prefill-enroll-11"]').trigger('click')
    expect(wrapper.emitted('prefill-enroll')).toEqual([[{ schoolId: 11, schoolName: '光谷星辰驾校' }]])

    await wrapper.get('[data-testid="action-inquire-school-12"]').trigger('click')
    expect(wrapper.emitted('inquire-school')).toEqual([[{ schoolId: 12, coachId: null }]])
  })

  it('submits APPOINTMENT_PREFILL with SUBJECT2/SUBJECT3, transitions to persisted green receipt, and reloads confirmed state from localStorage', async () => {
    api.appointmentCreate.mockResolvedValueOnce(undefined)
    const futureCard = {
      type: 'APPOINTMENT_PREFILL',
      title: '练车预约确认卡',
      subtitle: '核对教练、科目与时间后点击确认',
      schoolId: 1,
      schoolName: '光谷星辰驾校',
      defaultCoachId: 3,
      defaultCoachName: '张教练',
      defaultSubjectType: 'SUBJECT2',
      suggestedTime: '2099-05-10 09:00:00',
      hasConflict: true,
      conflictReason: '该时段与教练排期相邻，建议选择下方空闲时段',
      candidateSlots: ['2099-05-10 14:00:00', '2099-05-11 09:00:00', '2099-05-11 14:00:00'],
      coaches: [
        { coachId: 3, name: '张教练', isBound: true },
        { coachId: 4, name: '李教练', isBound: false },
      ],
      defaultRemark: '首页 AI 助手快捷预约',
    }

    const wrapper = mount(AiActionCardList, {
      props: {
        userId: 88,
        messageId: 501,
        cards: [futureCard],
      },
    })

    expect(wrapper.get('[data-testid="appt-conflict-notice"]').text()).toContain('建议选择下方空闲时段')
    const slotChips = wrapper.findAll('[data-testid="appt-slot-chip"]')
    expect(slotChips).toHaveLength(3)

    // Switch coach, subject to SUBJECT3, click second candidate slot, tweak remark
    await wrapper.get('[data-testid="appt-coach-select"]').setValue('4')
    await wrapper.get('[data-testid="appt-subject-SUBJECT3"]').trigger('click')
    await slotChips[1].trigger('click')
    await wrapper.get('[data-testid="appt-remark-input"]').setValue('重点练直线行驶')

    await wrapper.get('[data-testid="appt-confirm-btn"]').trigger('click')
    await flushPromises()

    expect(api.appointmentCreate).toHaveBeenCalledWith({
      coachId: 4,
      subjectType: 'SUBJECT3',
      appointmentTime: '2099-05-11 09:00:00',
      remark: '重点练直线行驶',
    })
    expect(wrapper.find('[data-testid="appt-confirmed-receipt"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="appt-confirmed-receipt"]').text()).toContain('李教练')
    expect(wrapper.get('[data-testid="appt-confirmed-receipt"]').text()).toContain('科目三')
    expect(wrapper.get('[data-testid="appt-confirmed-receipt"]').text()).toContain('2099-05-11 09:00:00')
    expect(wrapper.find('[data-testid="appt-confirm-btn"]').exists()).toBe(false)

    // Fresh remount with same (userId, messageId) restores green receipt from localStorage
    const remounted = mount(AiActionCardList, {
      props: {
        userId: 88,
        messageId: 501,
        cards: [futureCard],
      },
    })
    expect(remounted.find('[data-testid="appt-confirmed-receipt"]').exists()).toBe(true)
    expect(remounted.find('[data-testid="appt-confirm-btn"]').exists()).toBe(false)
  })

  it('shows inline error when appointmentCreate fails and keeps form interactive for retry', async () => {
    api.appointmentCreate.mockRejectedValueOnce(new Error('预约时间冲突，请选择其他时间'))
    const wrapper = mount(AiActionCardList, {
      props: {
        userId: 88,
        messageId: 502,
        cards: [
          {
            type: 'APPOINTMENT_PREFILL',
            title: '练车预约确认卡',
            defaultCoachId: 3,
            defaultCoachName: '张教练',
            defaultSubjectType: 'SUBJECT2',
            suggestedTime: '2099-05-10 09:00:00',
            hasConflict: false,
            candidateSlots: ['2099-05-10 09:00:00'],
            coaches: [{ coachId: 3, name: '张教练', isBound: true }],
            defaultRemark: '测试备注',
          },
        ],
      },
    })

    await wrapper.get('[data-testid="appt-confirm-btn"]').trigger('click')
    await flushPromises()

    expect(wrapper.get('[data-testid="appt-submit-error"]').text()).toContain('预约时间冲突')
    expect(wrapper.find('[data-testid="appt-confirm-btn"]').exists()).toBe(true)
  })

  it('renders expired APPOINTMENT_PREFILL cards as read-only without a confirm button', () => {
    const wrapper = mount(AiActionCardList, {
      props: {
        userId: 88,
        messageId: 503,
        cards: [
          {
            type: 'APPOINTMENT_PREFILL',
            title: '练车预约确认卡',
            schoolName: '光谷星辰驾校',
            defaultCoachId: 3,
            defaultCoachName: '张教练',
            defaultSubjectType: 'SUBJECT2',
            suggestedTime: '2020-01-01 09:00:00',
            candidateSlots: [],
            coaches: [{ coachId: 3, name: '张教练', isBound: true }],
          },
        ],
      },
    })

    expect(wrapper.find('[data-testid="appt-expired-card"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('历史预约建议（已过期）')
    expect(wrapper.find('[data-testid="appt-confirm-btn"]').exists()).toBe(false)
  })

  it('renders SMART_DRILL_LAUNCH and emits start-smart-drill payload', async () => {
    const wrapper = mount(AiActionCardList, {
      props: {
        messageId: 'm-drill',
        cards: [
          {
            type: 'SMART_DRILL_LAUNCH',
            title: '交通信号与标志 · AI 靶向特训',
            subtitle: '已定位你的薄弱考点，跳转预填 15 题举一反三特训',
            subject: 1,
            mode: 'SMART_DRILL',
            chapter: '交通信号与标志',
            questionCount: 15,
            routePath: '/app/mock-exam',
            buttonLabel: '去开启 AI 靶向特训',
          },
        ],
      },
    })

    expect(wrapper.text()).toContain('交通信号与标志')
    expect(wrapper.text()).toContain('15 题')
    await wrapper.get('[data-testid="action-start-smart-drill"]').trigger('click')
    expect(wrapper.emitted('start-smart-drill')).toEqual([[
      {
        subject: 1,
        mode: 'smart-drill',
        chapter: '交通信号与标志',
        questionCount: 15,
        routePath: '/app/mock-exam',
      },
    ]])
  })

  it('caps rendered cards at 2 and ignores unknown card types', () => {
    const wrapper = mount(AiActionCardList, {
      props: {
        messageId: 'm-cap',
        cards: [
          { type: 'UNKNOWN', title: '未知' },
          { type: 'SMART_DRILL_LAUNCH', title: '特训1', subject: 1, questionCount: 10 },
          { type: 'SMART_DRILL_LAUNCH', title: '特训2', subject: 4, questionCount: 15 },
          { type: 'SMART_DRILL_LAUNCH', title: '特训3', subject: 1, questionCount: 20 },
        ],
      },
    })

    expect(wrapper.findAll('[data-testid="ai-action-card"]')).toHaveLength(2)
    expect(wrapper.text()).toContain('特训1')
    expect(wrapper.text()).toContain('特训2')
    expect(wrapper.text()).not.toContain('特训3')
  })

  it('clears confirmed state and does not leak localStorage across user logout or account switch', async () => {
    api.appointmentCreate.mockResolvedValueOnce(null)
    const apptCard = {
      type: 'APPOINTMENT_PREFILL',
      title: '练车预约确认卡',
      schoolName: '光谷星辰驾校',
      defaultCoachId: 3,
      defaultCoachName: '张教练',
      defaultSubjectType: 'SUBJECT2',
      suggestedTime: '2099-05-10 09:00:00',
      hasConflict: false,
      candidateSlots: ['2099-05-10 09:00:00'],
      coaches: [{ coachId: 3, name: '张教练', isBound: true }],
      defaultRemark: 'A学员私密备注',
    }
    const wrapper = mount(AiActionCardList, {
      props: {
        userId: 88,
        messageId: 700,
        cards: [apptCard],
      },
    })

    await wrapper.get('[data-testid="appt-confirm-btn"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-testid="appt-confirmed-receipt"]').exists()).toBe(true)

    // Switch userId (logout to null or switch to user 99) -> must clear confirmed state and NOT write to anon:/99:
    await wrapper.setProps({ userId: null })
    await flushPromises()
    expect(wrapper.find('[data-testid="appt-confirmed-receipt"]').exists()).toBe(false)

    await wrapper.setProps({ userId: 99 })
    await flushPromises()
    expect(wrapper.find('[data-testid="appt-confirmed-receipt"]').exists()).toBe(false)

    const saved = JSON.parse(localStorage.getItem('ydt.ai.appt.confirmed.v1') || '{}')
    expect(saved['88:700:0']).toBeTruthy()
    expect(saved['anon:700:0']).toBeUndefined()
    expect(saved['99:700:0']).toBeUndefined()
  })
})

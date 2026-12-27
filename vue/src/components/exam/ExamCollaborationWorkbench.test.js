import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import ExamCollaborationWorkbench from './ExamCollaborationWorkbench.vue'
import ExamOfficialSyncDialog from './ExamOfficialSyncDialog.vue'

afterEach(() => {
  vi.restoreAllMocks()
  document.body.innerHTML = ''
})

enableAutoUnmount(afterEach)

const readySnapshot = {
  examSubject: 'SUBJECT2',
  subjectLabel: '科目二',
  enrolled: true,
  currentLearningStage: 2,
  readyToSubmit: true,
  overallLevel: 'READY',
  summary: '科目二考前自检全部通过，可直接发起校内报考并在过审后前往交管 12123 完成实名约考。',
  earliestRecommendedDate: '2026-12-30',
  cooldownDaysRemaining: 0,
  hasActiveRegistration: false,
  checks: [
    { key: 'ENROLLMENT_AND_STAGE', title: '驾校建档与科目进度', status: 'PASS', detail: '已完成建档' },
    { key: 'RETEST_COOLDOWN', title: '挂科 10 日重约冷却期', status: 'PASS', detail: '无近期挂科' },
    { key: 'ACTIVE_REGISTRATION', title: '同科目进行中申报去重', status: 'PASS', detail: '无冲突申请' },
    { key: 'PREPARATION_EVIDENCE', title: '实操培训学时自检', status: 'PASS', detail: '已完成 4 次训练' },
  ],
  preparationChecklist: ['携带本人有效二代居民身份证原件'],
}

describe('ExamCollaborationWorkbench', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('renders 4-step workflow, readiness checks, and emits prefilled submit action', async () => {
    const wrapper = mount(ExamCollaborationWorkbench, {
      props: {
        selectedSubject: 'SUBJECT2',
        readiness: readySnapshot,
        readinessLoading: false,
        readinessError: '',
        records: [],
        officialUrl: 'https://hb.122.gov.cn',
        remoteReachable: true,
      },
    })

    expect(wrapper.findAll('[data-testid="workbench-step"]')).toHaveLength(4)
    expect(wrapper.text()).toContain('挂科 10 日重约冷却期')
    expect(wrapper.text()).toContain('2026-12-30')

    await wrapper.get('[data-testid="workbench-subject-SUBJECT1"]').trigger('click')
    expect(wrapper.emitted('select-subject')).toEqual([['SUBJECT1']])

    await wrapper.get('[data-testid="workbench-start-submit"]').trigger('click')
    expect(wrapper.emitted('start-submit')).toEqual([[{ examSubject: 'SUBJECT2', suggestedDate: '2026-12-30' }]])
  })

  it('disables submit action when blocked and surfaces approved 12123 cheat-sheet with accessible clipboard copy', async () => {
    const writeText = vi.fn().mockResolvedValue(undefined)
    Object.defineProperty(navigator, 'clipboard', {
      configurable: true,
      value: { writeText },
    })

    const approvedRecord = {
      id: 42,
      examSubject: 'SUBJECT2',
      venueName: '光谷科二考场',
      examDate: '2026-12-31',
      status: 'APPROVED',
      officialBookingStatus: 'BOOKED',
      officialReceiptNo: '12123-202612270088',
    }

    const wrapper = mount(ExamCollaborationWorkbench, {
      props: {
        selectedSubject: 'SUBJECT2',
        readiness: { ...readySnapshot, readyToSubmit: false, overallLevel: 'BLOCKED' },
        readinessLoading: false,
        readinessError: '',
        records: [approvedRecord],
        officialUrl: 'https://hb.122.gov.cn',
        remoteReachable: true,
      },
    })

    expect(wrapper.get('[data-testid="workbench-start-submit"]').attributes('disabled')).toBeDefined()
    expect(wrapper.text()).toContain('光谷科二考场')
    expect(wrapper.text()).toContain('12123-202612270088')

    await wrapper.get('[data-testid="workbench-copy-summary"]').trigger('click')
    await flushPromises()

    expect(writeText).toHaveBeenCalledTimes(1)
    expect(writeText.mock.calls[0][0]).toContain('光谷科二考场')
    expect(writeText.mock.calls[0][0]).toContain('2026-12-31')
    expect(wrapper.get('[data-testid="copy-feedback-status"]').text()).toContain('已复制')

    await wrapper.get('[data-testid="workbench-open-sync"]').trigger('click')
    expect(wrapper.emitted('open-official-sync')).toEqual([[approvedRecord]])
  })

  it('submits updated 12123 booking status and receipt number from ExamOfficialSyncDialog', async () => {
    const record = {
      id: 42,
      examSubject: 'SUBJECT3',
      venueName: '江夏科三考场',
      examDate: '2027-01-05',
      status: 'APPROVED',
      officialBookingStatus: 'NOT_BOOKED',
      officialReceiptNo: '',
    }

    const wrapper = mount(ExamOfficialSyncDialog, {
      attachTo: document.body,
      props: {
        open: true,
        record,
        officialUrl: 'https://hb.122.gov.cn',
        saving: false,
      },
    })
    await flushPromises()

    const body = document.body
    const confirmedBtn = body.querySelector('[data-testid="official-status-CONFIRMED"]')
    expect(confirmedBtn).not.toBeNull()
    confirmedBtn.click()
    await flushPromises()

    const receiptInput = body.querySelector('[data-testid="official-receipt-input"]')
    expect(receiptInput).not.toBeNull()
    receiptInput.value = 'HB-20261227-999'
    receiptInput.dispatchEvent(new Event('input'))
    await flushPromises()

    const form = body.querySelector('[data-testid="official-sync-form"]')
    form.dispatchEvent(new Event('submit', { cancelable: true }))
    await flushPromises()

    expect(wrapper.emitted('save')).toEqual([[{
      id: 42,
      officialBookingStatus: 'CONFIRMED',
      officialReceiptNo: 'HB-20261227-999',
    }]])
  })
})

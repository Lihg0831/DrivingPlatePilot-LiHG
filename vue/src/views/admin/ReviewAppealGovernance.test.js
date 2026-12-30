import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { nextTick, reactive } from 'vue'
import EnrollmentList from '@/views/enrollment/EnrollmentList.vue'
import AuditAndModeration from '@/views/admin/AuditAndModeration.vue'
import Dashboard from '@/views/Dashboard.vue'

const bizApi = vi.hoisted(() => ({
  enrollmentsPage: vi.fn(),
  enrollmentCreate: vi.fn(),
  enrollmentStatus: vi.fn(),
  reportExportEnrollments: vi.fn(),
  reportDashboard: vi.fn(),
  reportExportAppointments: vi.fn(),
  reportExportTrainings: vi.fn(),
  reportExportExamRegs: vi.fn(),
  reportExportUsers: vi.fn(),
  workspaceReviewInsight: vi.fn(),
  refreshWorkspaceReviewInsight: vi.fn(),
}))

const securityApi = vi.hoisted(() => ({
  fetchAuditLogs: vi.fn(),
  fetchContentReports: vi.fn(),
  handleContentReport: vi.fn(),
  backfillPiiIdCards: vi.fn(),
}))

const reviewOpsApi = vi.hoisted(() => ({
  fetchStudentTransfers: vi.fn(),
  handleStudentTransfer: vi.fn(),
  fetchSchoolManageReviews: vi.fn(),
  replyToFinalReview: vi.fn(),
  replyToStageReview: vi.fn(),
  uploadAppealEvidence: vi.fn(),
  createReviewAppeal: vi.fn(),
  fetchReviewAppeals: vi.fn(),
  handleReviewAppeal: vi.fn(),
}))

const message = vi.hoisted(() => ({
  success: vi.fn(),
  error: vi.fn(),
  warning: vi.fn(),
}))

const echartsCore = vi.hoisted(() => ({
  use: vi.fn(),
  init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })),
}))

const store = reactive({
  isAdmin: true,
  isSchool: false,
  user: { id: 1, roleCode: 'ADMIN', schoolId: null },
})

vi.mock('@/api/biz', () => bizApi)
vi.mock('@/api/security', () => securityApi)
vi.mock('@/api/reviewOps', () => reviewOpsApi)
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('@/utils/download', () => ({ downloadBlob: vi.fn() }))
vi.mock('element-plus', async (importOriginal) => ({ ...(await importOriginal()), ElMessage: message }))
vi.mock('echarts/core', () => echartsCore)
vi.mock('echarts/charts', () => ({ BarChart: {} }))
vi.mock('echarts/components', () => ({ GridComponent: {}, TooltipComponent: {}, LegendComponent: {} }))
vi.mock('echarts/renderers', () => ({ CanvasRenderer: {} }))

afterEach(() => {
  document.body.innerHTML = ''
})
enableAutoUnmount(afterEach)

describe('EnrollmentList transfer approval & AuditAndModeration appeal governance & Dashboard school review ops', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    store.isAdmin = true
    store.isSchool = false
    store.user = { id: 1, roleCode: 'ADMIN', schoolId: null }

    bizApi.enrollmentsPage.mockResolvedValue({ records: [], total: 0 })
    bizApi.reportDashboard.mockResolvedValue({
      studentTotal: 15,
      mockAvgScore: 91,
      enrollmentByStatus: {},
      appointmentByStatus: {},
      examRegByStatus: {},
    })
    bizApi.workspaceReviewInsight.mockResolvedValue({
      primary: { status: 'EMPTY', reviewCount: 0, dimensions: [], pros: [], cons: [] },
      highlightCoaches: [],
      attentionCoaches: [],
      cooldownRemainingSeconds: 0,
    })

    securityApi.fetchAuditLogs.mockResolvedValue({ records: [], total: 0 })
    securityApi.fetchContentReports.mockResolvedValue({ records: [], total: 0 })

    reviewOpsApi.fetchStudentTransfers.mockResolvedValue({
      records: [
        {
          id: 701,
          studentName: '林同学',
          schoolName: '南湖驾校',
          requestType: 'CHANGE_COACH',
          fromCoachName: '张教练',
          toCoachName: '李教练',
          reason: '晚间时间匹配',
          status: 'PENDING',
          createTime: '2026-12-29 09:00:00',
        },
      ],
      total: 1,
    })
    reviewOpsApi.handleStudentTransfer.mockResolvedValue({ id: 701, status: 'APPROVED' })

    reviewOpsApi.fetchSchoolManageReviews.mockResolvedValue({
      records: [
        {
          id: 801,
          reviewType: 'FINAL_REVIEW',
          reviewerLabel: '林**',
          coachName: '张教练',
          schoolStars: 3,
          coachStars: 4,
          content: '排队时间偏长',
          hidden: 0,
          schoolReply: null,
          hasPendingAppeal: false,
          createTime: '2026-12-28 18:00:00',
        },
      ],
      total: 1,
    })
    reviewOpsApi.replyToFinalReview.mockResolvedValue(undefined)
    reviewOpsApi.uploadAppealEvidence.mockResolvedValue({
      fileId: 991,
      previewUrl: '/api/files/private/991?exp=999&sig=ok',
    })
    reviewOpsApi.createReviewAppeal.mockResolvedValue({ id: 901, status: 'PENDING' })

    reviewOpsApi.fetchReviewAppeals.mockResolvedValue({
      records: [
        {
          id: 901,
          reviewType: 'FINAL_REVIEW',
          reviewId: 801,
          schoolId: 10,
          schoolName: '南湖驾校',
          appellantName: '南湖驾校管理员',
          reviewContentSnapshot: '排队时间偏长',
          reviewSchoolStars: 3,
          reviewCoachStars: 4,
          reason: '存在明显事实偏差，附本校完整约车记录截图作为佐证',
          evidenceFileId: 991,
          evidenceUrl: '/api/files/private/991?exp=999&sig=ok',
          status: 'PENDING',
          createTime: '2026-12-29 10:30:00',
        },
      ],
      total: 1,
    })
    reviewOpsApi.handleReviewAppeal.mockResolvedValue({ id: 901, status: 'UPHELD_HIDDEN' })
  })

  it('EnrollmentList does NOT call transfer API on mount and lazy-loads + approves/rejects on tab switch', async () => {
    const wrapper = mount(EnrollmentList, {
      attachTo: document.body,
      global: { stubs: { RoleAgentShortcut: true } },
    })
    await flushPromises()

    expect(reviewOpsApi.fetchStudentTransfers).not.toHaveBeenCalled()

    await wrapper.get('[data-testid="enrollment-tab-transfers"]').trigger('click')
    await flushPromises()
    await nextTick()

    expect(reviewOpsApi.fetchStudentTransfers).toHaveBeenCalledWith({ current: 1, size: 10 })
    expect(wrapper.text()).toContain('林同学')
    expect(wrapper.text()).toContain('张教练')
    expect(wrapper.text()).toContain('李教练')

    await wrapper.get('[data-testid="transfer-approve-701"]').trigger('click')
    await flushPromises()
    await nextTick()

    wrapper.vm.transferHandleForm.handleRemark = '同意换教练'
    await wrapper.vm.submitTransferHandle()
    await flushPromises()

    expect(reviewOpsApi.handleStudentTransfer).toHaveBeenCalledWith(701, {
      decision: 'APPROVE',
      handleRemark: '同意换教练',
    })
    expect(message.success).toHaveBeenCalled()
  })

  it('AuditAndModeration lazy-loads 3rd appeals tab, lets ADMIN adjudicate, and keeps SCHOOL strictly read-only with zero adjudicate buttons', async () => {
    const adminWrapper = mount(AuditAndModeration, { attachTo: document.body })
    await flushPromises()

    // Strictly lazy: zero calls to fetchReviewAppeals on mount
    expect(reviewOpsApi.fetchReviewAppeals).not.toHaveBeenCalled()

    adminWrapper.vm.activeTab = 'appeals'
    await flushPromises()
    await nextTick()

    expect(reviewOpsApi.fetchReviewAppeals).toHaveBeenCalledWith({ current: 1, size: 10 })
    expect(adminWrapper.text()).toContain('存在明显事实偏差')
    expect(adminWrapper.find('[data-testid="appeal-evidence-link-901"]').exists()).toBe(true)
    expect(adminWrapper.find('[data-testid="appeal-uphold-btn-901"]').exists()).toBe(true)
    expect(adminWrapper.find('[data-testid="appeal-reject-btn-901"]').exists()).toBe(true)

    await adminWrapper.get('[data-testid="appeal-uphold-btn-901"]').trigger('click')
    await flushPromises()
    await nextTick()

    adminWrapper.vm.appealHandleForm.handleRemark = '佐证充分，裁决屏蔽'
    await adminWrapper.vm.submitHandleAppeal()
    await flushPromises()

    expect(reviewOpsApi.handleReviewAppeal).toHaveBeenCalledWith(901, {
      decision: 'UPHELD_HIDDEN',
      handleRemark: '佐证充分，裁决屏蔽',
    })
    adminWrapper.unmount()

    // SCHOOL role: read-only view with ZERO adjudicate buttons
    store.isAdmin = false
    store.isSchool = true
    store.user = { id: 2, roleCode: 'SCHOOL', schoolId: 10 }
    reviewOpsApi.fetchReviewAppeals.mockClear()

    const schoolWrapper = mount(AuditAndModeration, { attachTo: document.body })
    await flushPromises()
    expect(reviewOpsApi.fetchReviewAppeals).not.toHaveBeenCalled()

    schoolWrapper.vm.activeTab = 'appeals'
    await flushPromises()
    await nextTick()

    expect(reviewOpsApi.fetchReviewAppeals).toHaveBeenCalledTimes(1)
    expect(schoolWrapper.find('[data-testid="school-appeal-readonly-notice"]').exists()).toBe(true)
    expect(schoolWrapper.find('[data-testid="appeal-uphold-btn-901"]').exists()).toBe(false)
    expect(schoolWrapper.find('[data-testid="appeal-reject-btn-901"]').exists()).toBe(false)
    expect(schoolWrapper.text()).not.toContain('裁决成立并屏蔽')
    expect(schoolWrapper.text()).not.toContain('裁决驳回')
    expect(schoolWrapper.text()).not.toContain('裁决操作')
  })

  it('Dashboard exposes school review reply and appeal-with-evidence workflow for SCHOOL without breaking mount', async () => {
    store.isAdmin = false
    store.isSchool = true
    store.user = { id: 2, roleCode: 'SCHOOL', schoolId: 10 }

    const wrapper = mount(Dashboard, {
      attachTo: document.body,
      global: { stubs: { RoleAgentShortcut: true } },
    })
    await flushPromises()

    // Must stay lazy on mount
    expect(reviewOpsApi.fetchSchoolManageReviews).not.toHaveBeenCalled()
    expect(wrapper.find('[data-testid="dashboard-school-reviews-card"]').exists()).toBe(true)

    await wrapper.get('[data-testid="dashboard-toggle-review-manage"]').trigger('click')
    await flushPromises()
    await nextTick()

    expect(reviewOpsApi.fetchSchoolManageReviews).toHaveBeenCalledWith({
      reviewType: 'FINAL_REVIEW',
      current: 1,
      size: 10,
    })
    expect(wrapper.text()).toContain('排队时间偏长')

    // Reply once
    await wrapper.get('[data-testid="school-review-reply-btn-801"]').trigger('click')
    await flushPromises()
    wrapper.vm.replyForm.reply = '感谢反馈，本校已加开周末练车时段！'
    await wrapper.vm.submitSchoolReply()
    await flushPromises()

    expect(reviewOpsApi.replyToFinalReview).toHaveBeenCalledWith(801, {
      reply: '感谢反馈，本校已加开周末练车时段！',
    })

    // File appeal with evidence upload
    await wrapper.get('[data-testid="school-review-appeal-btn-801"]').trigger('click')
    await flushPromises()
    const file = new File(['png-bytes'], 'evidence.png', { type: 'image/png' })
    await wrapper.vm.uploadAppealEvidenceFile(file)
    await flushPromises()
    expect(reviewOpsApi.uploadAppealEvidence).toHaveBeenCalledWith(file)

    wrapper.vm.appealForm.reason = '该评价描述与本校真实练车签到记录不符，附系统签到截图为证'
    await wrapper.vm.submitReviewAppeal()
    await flushPromises()

    expect(reviewOpsApi.createReviewAppeal).toHaveBeenCalledWith({
      reviewType: 'FINAL_REVIEW',
      reviewId: 801,
      reason: '该评价描述与本校真实练车签到记录不符，附系统签到截图为证',
      evidenceFileId: 991,
    })
  })
})

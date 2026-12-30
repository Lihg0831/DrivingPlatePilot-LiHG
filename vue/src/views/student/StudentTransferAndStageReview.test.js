import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { nextTick, reactive } from 'vue'
import StudentDriving from './StudentDriving.vue'
import SchoolDiscoverySection from '@/components/home/SchoolDiscoverySection.vue'

const bizApi = vi.hoisted(() => ({
  studentEnrollment: vi.fn(),
  studentReview: vi.fn(),
}))

const reviewOpsApi = vi.hoisted(() => ({
  createStudentTransfer: vi.fn(),
  fetchStudentTransfers: vi.fn(),
  cancelStudentTransfer: vi.fn(),
  fetchSameSchoolCoaches: vi.fn(),
  submitStageReview: vi.fn(),
  fetchMyStageReviews: vi.fn(),
}))

const agentApi = vi.hoisted(() => ({
  drivingAgentAdvice: vi.fn(),
  drivingAgentAdviceAsync: vi.fn(),
  aiAgentRuns: vi.fn(),
  aiAgentRun: vi.fn(),
  aiRecentAgentRun: vi.fn(),
  streamAgentRunEvents: vi.fn(),
}))

const store = reactive({
  user: { learningStage: 2, canSubmitReview: true, schoolId: 10 },
  loadProfile: vi.fn(),
})

const message = vi.hoisted(() => ({
  success: vi.fn(),
  error: vi.fn(),
  warning: vi.fn(),
}))

const routerMock = vi.hoisted(() => ({
  push: vi.fn(),
}))

const FORBIDDEN_STUDENT_TERMS = [
  '交付物',
  '只读分析',
  '只读业务事实',
  '覆盖事实',
  '图编排',
  '终稿节点',
  '轮次',
  'Token',
  '护栏',
  '图轨迹',
  '工具执行轨迹',
  '查看执行轨迹',
]

vi.mock('@/api/biz', () => bizApi)
vi.mock('@/api/reviewOps', () => reviewOpsApi)
vi.mock('@/api/ai', () => agentApi)
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('element-plus', async (importOriginal) => ({ ...(await importOriginal()), ElMessage: message }))
vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal()),
  useRoute: () => ({ query: {} }),
  useRouter: () => routerMock,
}))

afterEach(() => {
  document.body.innerHTML = ''
})
enableAutoUnmount(afterEach)

describe('StudentDriving transfer & stage review + SchoolDiscoverySection official reply (AC-S2-09 / AC-S2-10)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    store.user = { learningStage: 2, canSubmitReview: true, schoolId: 10 }
    store.loadProfile.mockResolvedValue(undefined)
    bizApi.studentEnrollment.mockResolvedValue({
      enrolled: true,
      schoolId: 10,
      schoolName: '南湖驾校',
      coachId: 201,
      coachName: '张教练',
      canSubmitReview: true,
      reviewSubmitted: false,
    })
    agentApi.aiAgentRuns.mockResolvedValue({ items: [], total: 0 })
    agentApi.aiRecentAgentRun.mockResolvedValue({ items: [], total: 0 })
    reviewOpsApi.fetchMyStageReviews.mockResolvedValue({
      enrolled: true,
      currentStage: 2,
      stages: [
        { stageCode: 'SUBJECT2', label: '科目二阶段评价', minStage: 2, eligible: true, submitted: false, review: null },
        { stageCode: 'SUBJECT3', label: '科目三阶段评价', minStage: 3, eligible: false, submitted: false, review: null },
        { stageCode: 'GRADUATION', label: '结业综合评价', minStage: 5, eligible: false, submitted: false, review: null },
      ],
      reviews: [],
    })
    reviewOpsApi.submitStageReview.mockResolvedValue({
      id: 301,
      stageCode: 'SUBJECT2',
      schoolStars: 5,
      coachStars: 5,
      content: '倒车入库讲解很清晰',
    })
    reviewOpsApi.fetchStudentTransfers.mockResolvedValue({
      records: [
        {
          id: 501,
          requestType: 'CHANGE_COACH',
          fromCoachId: 201,
          fromCoachName: '张教练',
          toCoachId: 202,
          toCoachName: '李教练',
          reason: '晚间练车更方便',
          status: 'PENDING',
          createTime: '2026-12-29 10:00:00',
        },
      ],
      total: 1,
    })
    reviewOpsApi.fetchSameSchoolCoaches.mockResolvedValue([
      { coachId: 201, nickname: '张教练', specialty: '科二' },
      { coachId: 202, nickname: '李教练', specialty: '科二科三' },
    ])
    reviewOpsApi.createStudentTransfer.mockResolvedValue({ id: 502, status: 'PENDING' })
    reviewOpsApi.cancelStudentTransfer.mockResolvedValue({ id: 501, status: 'CANCELLED' })
  })

  it('lazy-loads stage reviews on click, submits SUBJECT2 review, and stays free of FORBIDDEN_STUDENT_TERMS', async () => {
    const wrapper = mount(StudentDriving, {
      global: {
        stubs: {
          DrivingAgentPanel: { template: '<div data-testid="agent-stub" />' },
          ElRate: { props: ['modelValue'], template: '<div class="rate-stub" />' },
        },
      },
    })
    await flushPromises()

    // Must NOT fire stage review or transfer requests on initial mount
    expect(reviewOpsApi.fetchMyStageReviews).not.toHaveBeenCalled()
    expect(reviewOpsApi.fetchStudentTransfers).not.toHaveBeenCalled()

    await wrapper.get('[data-testid="student-open-stage-review"]').trigger('click')
    await flushPromises()
    await nextTick()

    expect(reviewOpsApi.fetchMyStageReviews).toHaveBeenCalledTimes(1)
    expect(wrapper.get('[data-testid="student-stage-review-panel"]').text()).toContain('科目二阶段评价')

    await wrapper.get('[data-testid="stage-review-content-input"]').setValue('倒车入库点位非常准确，教练很有耐心')
    await wrapper.get('[data-testid="stage-review-submit-btn"]').trigger('click')
    await flushPromises()

    expect(reviewOpsApi.submitStageReview).toHaveBeenCalledWith({
      stageCode: 'SUBJECT2',
      schoolStars: 5,
      coachStars: 5,
      content: '倒车入库点位非常准确，教练很有耐心',
    })
    expect(message.success).toHaveBeenCalled()

    const fullText = wrapper.text()
    for (const term of FORBIDDEN_STUDENT_TERMS) {
      expect(fullText, `学员端不得出现禁词「${term}」`).not.toContain(term)
    }
  })

  it('lazy-loads transfer panel on click, supports CHANGE_COACH, WITHDRAW, and cancelling PENDING request', async () => {
    const wrapper = mount(StudentDriving, {
      global: {
        stubs: {
          DrivingAgentPanel: { template: '<div data-testid="agent-stub" />' },
          ElRate: { props: ['modelValue'], template: '<div class="rate-stub" />' },
        },
      },
    })
    await flushPromises()

    await wrapper.get('[data-testid="student-open-transfer"]').trigger('click')
    await flushPromises()
    await nextTick()

    expect(reviewOpsApi.fetchStudentTransfers).toHaveBeenCalledTimes(1)
    expect(reviewOpsApi.fetchSameSchoolCoaches).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('李教练')

    // Cancel existing PENDING request
    await wrapper.get('[data-testid="student-transfer-cancel-501"]').trigger('click')
    await flushPromises()
    expect(reviewOpsApi.cancelStudentTransfer).toHaveBeenCalledWith(501)

    // Submit CHANGE_COACH
    await wrapper.get('[data-testid="transfer-coach-select"]').setValue('202')
    await wrapper.get('[data-testid="transfer-reason-input"]').setValue('希望调整到晚上可练车的李教练名下')
    await wrapper.get('[data-testid="student-transfer-submit-btn"]').trigger('click')
    await flushPromises()

    expect(reviewOpsApi.createStudentTransfer).toHaveBeenCalledWith({
      requestType: 'CHANGE_COACH',
      toCoachId: 202,
      reason: '希望调整到晚上可练车的李教练名下',
    })

    // Switch to WITHDRAW and submit
    await wrapper.get('[data-testid="transfer-type-WITHDRAW"]').trigger('click')
    await nextTick()
    await wrapper.get('[data-testid="transfer-reason-input"]').setValue('因工作调动需办理退学手续')
    await wrapper.get('[data-testid="student-transfer-submit-btn"]').trigger('click')
    await flushPromises()

    expect(reviewOpsApi.createStudentTransfer).toHaveBeenLastCalledWith({
      requestType: 'WITHDRAW',
      toCoachId: null,
      reason: '因工作调动需办理退学手续',
    })

    const fullText = wrapper.text()
    for (const term of FORBIDDEN_STUDENT_TERMS) {
      expect(fullText, `学员端不得出现禁词「${term}」`).not.toContain(term)
    }
  })

  it('renders schoolReply official reply block in SchoolDiscoverySection purely from props', () => {
    const wrapper = mount(SchoolDiscoverySection, {
      props: {
        reviews: [
          {
            id: 11,
            reviewerLabel: '林**',
            schoolName: '南湖驾校',
            coachName: '张教练',
            schoolStars: 5,
            coachStars: 5,
            content: '练车氛围非常好，一次过！',
            schoolReply: '感谢林同学的认可，祝您安全驾驶一路顺风！',
            schoolReplyAt: '2026-12-29 12:00:00',
            createTime: '2026-12-28 10:00:00',
          },
          {
            id: 12,
            reviewerLabel: '王**',
            schoolName: '南湖驾校',
            coachName: '李教练',
            schoolStars: 4,
            coachStars: 5,
            content: '场地宽敞',
            createTime: '2026-12-28 09:00:00',
          },
        ],
      },
      global: { stubs: { ElDialog: { template: '<div />' } } },
    })

    const replyBox = wrapper.get('[data-testid="review-school-reply-0"]')
    expect(replyBox.text()).toContain('驾校回复')
    expect(replyBox.text()).toContain('感谢林同学的认可，祝您安全驾驶一路顺风！')
    expect(wrapper.find('[data-testid="review-school-reply-1"]').exists()).toBe(false)
  })
})

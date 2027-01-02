import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { nextTick, reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import BillingCenter from '@/views/billing/BillingCenter.vue'
import InsuranceAdminPanel from './InsuranceAdminPanel.vue'

const insuranceApi = vi.hoisted(() => ({
  fetchCalibrationStats: vi.fn(),
  listInsuranceClaims: vi.fn(),
  reviewInsuranceClaim: vi.fn(),
}))

const billingApi = vi.hoisted(() => ({
  fetchPublicPackages: vi.fn(),
  fetchBillingPackages: vi.fn(),
  fetchAgreementTemplates: vi.fn(),
  fetchTuitionOrders: vi.fn(),
  fetchRefundRequests: vi.fn(),
  fetchSchoolLedger: vi.fn(),
  fetchSchoolLedgerSummary: vi.fn(),
}))

const bizApi = vi.hoisted(() => ({
  schoolsPublic: vi.fn(),
}))

const authSessionApi = vi.hoisted(() => ({
  ensureFreshAccessToken: vi.fn(),
}))

const userStore = reactive({
  token: 'admin-jwt',
  isStudent: false,
  isSchool: false,
  isAdmin: true,
  user: { id: 1, roleCode: 'ADMIN', nickname: '平台管理员' },
  loadProfile: vi.fn(),
})

const messageMock = vi.hoisted(() => ({
  success: vi.fn(),
  error: vi.fn(),
  warning: vi.fn(),
  info: vi.fn(),
}))

vi.mock('@/api/insurance', () => insuranceApi)
vi.mock('@/api/billing', () => billingApi)
vi.mock('@/api/biz', () => bizApi)
vi.mock('@/api/authSession', () => authSessionApi)
vi.mock('@/stores/user', () => ({ useUserStore: () => userStore }))
vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal()),
  useRoute: () => ({ query: {} }),
  useRouter: () => ({ push: vi.fn() }),
}))
vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: messageMock,
}))

afterEach(() => {
  document.body.innerHTML = ''
})

enableAutoUnmount(afterEach)

describe('InsuranceAdminPanel.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    userStore.isAdmin = true
    userStore.isStudent = false
    userStore.isSchool = false

    insuranceApi.fetchCalibrationStats.mockResolvedValue({
      totalEvaluatedSamples: 18,
      overallBrierScore: 0.1425,
      overallAvgPredictedRate: 84.5,
      overallActualPassRate: 83.3,
      overallCalibrationBias: 1.2,
      overallIntervalHitRate: 88.9,
      subjects: [
        {
          subject: 'SUBJECT1',
          subjectLabel: '科目一',
          sampleCount: 10,
          brierScore: 0.112,
          avgPredictedRate: 89.0,
          actualPassRate: 90.0,
          calibrationBias: -1.0,
          intervalHitRate: 90.0,
        },
        {
          subject: 'SUBJECT2',
          subjectLabel: '科目二',
          sampleCount: 8,
          brierScore: 0.1806,
          avgPredictedRate: 78.9,
          actualPassRate: 75.0,
          calibrationBias: 3.9,
          intervalHitRate: 87.5,
        },
      ],
    })

    insuranceApi.listInsuranceClaims.mockResolvedValue([
      {
        id: 301,
        claimNo: 'CLM20270102001',
        policyId: 11,
        policyNo: 'POL20270102001',
        studentId: 10,
        studentName: '王小明',
        examSubject: 'SUBJECT2',
        examSubjectLabel: '科目二',
        examDate: '2027-01-02',
        evidenceMediaId: 901,
        evidenceUrl: '/api/files/private/901?sig=abc',
        claimCents: 50000,
        claimYuan: 500.0,
        status: 'SUBMITTED',
      },
    ])
    insuranceApi.reviewInsuranceClaim.mockResolvedValue({ id: 301, status: 'PAID' })

    bizApi.schoolsPublic.mockResolvedValue([])
    billingApi.fetchTuitionOrders.mockResolvedValue([])
  })

  it('renders Brier Score calibration metrics, pure SVG comparison chart, and handles claim review', async () => {
    const wrapper = mount(InsuranceAdminPanel, { attachTo: document.body })
    await flushPromises()

    expect(wrapper.get('[data-testid="calibration-total-samples"]').text()).toBe('18')
    expect(wrapper.get('[data-testid="calibration-brier-score"]').text()).toBe('0.1425')
    expect(wrapper.get('[data-testid="calibration-hit-rate"]').text()).toBe('88.9%')
    expect(wrapper.get('[data-testid="calibration-overall-bias"]').text()).toBe('+1.2%')

    const svgChart = wrapper.get('[data-testid="calibration-svg-chart"]')
    expect(svgChart.element.tagName.toLowerCase()).toBe('svg')
    expect(svgChart.text()).toContain('科目一')
    expect(svgChart.text()).toContain('科目二')
    expect(svgChart.findAll('rect').length).toBeGreaterThanOrEqual(8)

    // Filter by status
    await wrapper.get('[data-testid="claim-filter-SUBMITTED"]').trigger('click')
    await flushPromises()
    expect(insuranceApi.listInsuranceClaims).toHaveBeenLastCalledWith({ status: 'SUBMITTED' }, { silentError: true })

    // Open review dialog and submit PAID decision with reviewerNote
    await wrapper.get('[data-testid="claim-pay-btn-301"]').trigger('click')
    await flushPromises()
    await nextTick()

    const noteInput = document.body.querySelector('[data-testid="claim-review-note-input"]')
    noteInput.value = '补考费凭证核验通过，已安排赔付'
    noteInput.dispatchEvent(new Event('input'))
    await nextTick()

    document.body.querySelector('[data-testid="claim-review-submit-btn"]').click()
    await flushPromises()

    expect(insuranceApi.reviewInsuranceClaim).toHaveBeenCalledWith(301, {
      decision: 'PAID',
      reviewerNote: '补考费凭证核验通过，已安排赔付',
    })
  })

  it('mounts lazily in BillingCenter only when ADMIN selects tab-insurance-admin', async () => {
    const wrapper = mount(BillingCenter, { attachTo: document.body })
    await flushPromises()

    expect(wrapper.find('[data-testid="tab-insurance-admin"]').exists()).toBe(true)
    expect(insuranceApi.fetchCalibrationStats).not.toHaveBeenCalled()
    expect(insuranceApi.listInsuranceClaims).not.toHaveBeenCalled()

    wrapper.vm.activeTab = 'insurance-admin'
    await flushPromises()
    await nextTick()
    await vi.waitFor(() => expect(insuranceApi.fetchCalibrationStats).toHaveBeenCalledTimes(1))
    expect(insuranceApi.listInsuranceClaims).toHaveBeenCalledTimes(1)
    expect(wrapper.get('[data-testid="insurance-admin-panel"]').exists()).toBe(true)
  })
})

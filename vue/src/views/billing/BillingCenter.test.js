import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { nextTick, reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import BillingCenter from './BillingCenter.vue'

const billingApi = vi.hoisted(() => ({
  fetchPublicPackages: vi.fn(),
  fetchBillingPackages: vi.fn(),
  createBillingPackage: vi.fn(),
  updateBillingPackage: vi.fn(),
  updateBillingPackageStatus: vi.fn(),
  deleteBillingPackage: vi.fn(),
  fetchAgreementTemplates: vi.fn(),
  createAgreementTemplate: vi.fn(),
  updateAgreementTemplate: vi.fn(),
  fetchAgreementDetail: vi.fn(),
  downloadAgreementArchive: vi.fn(),
  createTuitionOrder: vi.fn(),
  fetchTuitionOrders: vi.fn(),
  cancelTuitionOrder: vi.fn(),
  launchBillPayment: vi.fn(),
  syncBillPaymentStatus: vi.fn(),
  runBillingReconcile: vi.fn(),
  createRefundRequest: vi.fn(),
  fetchRefundRequests: vi.fn(),
  reviewRefundRequest: vi.fn(),
  retryRefundRequest: vi.fn(),
  cancelRefundRequest: vi.fn(),
  fetchSchoolLedger: vi.fn(),
  fetchSchoolLedgerSummary: vi.fn(),
  settleSchoolLedger: vi.fn(),
}))

const bizApi = vi.hoisted(() => ({
  schoolsPublic: vi.fn(),
  coachesPublicBySchool: vi.fn(),
}))

const authSessionApi = vi.hoisted(() => ({
  ensureFreshAccessToken: vi.fn(),
}))

const routerMock = vi.hoisted(() => ({
  push: vi.fn(),
}))

const routeMock = reactive({
  query: {},
})

const userStore = reactive({
  token: 'student-jwt',
  isStudent: true,
  isSchool: false,
  isAdmin: false,
  user: { id: 11, roleCode: 'STUDENT', schoolId: 5, nickname: '小林' },
  loadProfile: vi.fn(),
})

const messageMock = vi.hoisted(() => ({
  success: vi.fn(),
  error: vi.fn(),
  warning: vi.fn(),
  info: vi.fn(),
}))

vi.mock('@/api/billing', () => billingApi)
vi.mock('@/api/biz', () => bizApi)
vi.mock('@/api/authSession', () => authSessionApi)
vi.mock('@/stores/user', () => ({ useUserStore: () => userStore }))
vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal()),
  useRoute: () => routeMock,
  useRouter: () => routerMock,
}))
vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: messageMock,
}))

afterEach(() => {
  document.body.innerHTML = ''
  vi.unstubAllGlobals()
})

enableAutoUnmount(afterEach)

function makeInstallmentOrder(overrides = {}) {
  return {
    id: 100,
    orderNo: 'ORD20261230100',
    schoolId: 5,
    schoolName: '星辰驾校',
    packageId: 2,
    packageName: 'C1 分期特惠班',
    licenseType: 'C1',
    paymentMode: 'INSTALLMENT',
    totalAmount: 4000,
    paidAmount: 0,
    refundedAmount: 0,
    status: 'PENDING_PAY',
    agreementId: 300,
    agreementNo: 'AGR20261230300',
    autoEnrolled: 0,
    bills: [
      { id: 201, billNo: 'BIL001', phaseNo: 1, phaseTitle: '第1期定金', amount: 1600, paidAmount: 0, refundedAmount: 0, status: 'UNPAID' },
      { id: 202, billNo: 'BIL002', phaseNo: 2, phaseTitle: '第2期尾款', amount: 2400, paidAmount: 0, refundedAmount: 0, status: 'UNPAID' },
    ],
    ...overrides,
  }
}

describe('BillingCenter.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    routeMock.query = {}
    userStore.token = 'student-jwt'
    userStore.isStudent = true
    userStore.isSchool = false
    userStore.isAdmin = false
    userStore.user = { id: 11, roleCode: 'STUDENT', schoolId: 5, nickname: '小林' }
    userStore.loadProfile.mockResolvedValue(userStore.user)
    authSessionApi.ensureFreshAccessToken.mockResolvedValue('fresh-jwt')

    bizApi.schoolsPublic.mockResolvedValue([{ id: 5, name: '星辰驾校', shortName: '星辰' }])
    bizApi.coachesPublicBySchool.mockResolvedValue([])
    billingApi.fetchTuitionOrders.mockResolvedValue([makeInstallmentOrder()])
    billingApi.fetchPublicPackages.mockResolvedValue([])
    billingApi.fetchBillingPackages.mockResolvedValue([])
    billingApi.fetchAgreementTemplates.mockResolvedValue([])
    billingApi.fetchRefundRequests.mockResolvedValue({ records: [], total: 0 })
    billingApi.fetchSchoolLedger.mockResolvedValue({ records: [], total: 0 })
    billingApi.fetchSchoolLedgerSummary.mockResolvedValue({
      totalGrossIncome: 4000,
      totalRefundDeduct: 0,
      totalPlatformFee: 0,
      totalSchoolNet: 4000,
      pendingSettlementAmount: 4000,
      settledAmount: 0,
      pendingCount: 1,
      settledCount: 0,
      schoolSummaries: [{ schoolId: 5, schoolName: '星辰', totalIncome: 4000, totalRefund: 0, pendingAmount: 4000, pendingCount: 1 }],
    })
  })

  it('enforces sequential installment bill payment, launches MOCK_CASHIER redirect, and supports WAP_H5 HTML_FORM launch', async () => {
    billingApi.launchBillPayment.mockResolvedValueOnce({
      outTradeNo: 'PAY001',
      payActionType: 'MOCK_CASHIER',
      payUrl: '/mock-cashier?outTradeNo=PAY001&sig=abc',
    })

    const wrapper = mount(BillingCenter, { attachTo: document.body })
    await flushPromises()

    expect(BillingCenter.name).toBe('WsBillingCenter')
    expect(wrapper.find('[data-testid="bill-pay-btn-201"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="bill-pay-btn-202"]').exists()).toBe(false)

    await wrapper.get('[data-testid="bill-pay-btn-201"]').trigger('click')
    await flushPromises()

    expect(billingApi.launchBillPayment).toHaveBeenCalledWith(201, {
      channel: 'PC_PAGE',
      returnUrl: '/app/billing?billId=201',
    })
    expect(routerMock.push).toHaveBeenCalledWith('/mock-cashier?outTradeNo=PAY001&sig=abc')

    // Now simulate WAP_H5 HTML_FORM submission on phase 2 after phase 1 PAID
    billingApi.fetchTuitionOrders.mockResolvedValueOnce([
      makeInstallmentOrder({
        status: 'PARTIAL_PAID',
        paidAmount: 1600,
        bills: [
          { id: 201, billNo: 'BIL001', phaseNo: 1, phaseTitle: '第1期定金', amount: 1600, paidAmount: 1600, refundedAmount: 0, status: 'PAID' },
          { id: 202, billNo: 'BIL002', phaseNo: 2, phaseTitle: '第2期尾款', amount: 2400, paidAmount: 0, refundedAmount: 0, status: 'UNPAID' },
        ],
      }),
    ])
    await wrapper.get('[data-testid="billing-refresh-btn"]').trigger('click')
    await flushPromises()

    expect(wrapper.find('[data-testid="bill-pay-btn-202"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="bill-refund-btn-201"]').exists()).toBe(true)

    const submitSpy = vi.spyOn(HTMLFormElement.prototype, 'submit').mockImplementation(() => {})
    billingApi.launchBillPayment.mockResolvedValueOnce({
      outTradeNo: 'PAY002',
      payActionType: 'HTML_FORM',
      formHtml: '<form name="punchout_form" method="post" action="https://openapi-sandbox.dl.alipaydev.com/gateway.do"><input type="hidden" name="biz_content" value="{}"/></form>',
    })

    await wrapper.get('[data-testid="billing-pay-channel"]').setValue('WAP_H5')
    await wrapper.get('[data-testid="bill-pay-btn-202"]').trigger('click')
    await flushPromises()

    expect(billingApi.launchBillPayment).toHaveBeenLastCalledWith(202, {
      channel: 'WAP_H5',
      returnUrl: '/app/billing?billId=202',
    })
    expect(submitSpy).toHaveBeenCalledTimes(1)
  })

  it('refreshes stale JWT & profile when Alipay return query params (out_trade_no/trade_no) are present on mount', async () => {
    routeMock.query = { out_trade_no: 'PAY20261230001', trade_no: '202612300001', billId: '201' }
    billingApi.syncBillPaymentStatus.mockResolvedValue({ billId: 201, billStatus: 'PAID', synced: true })

    mount(BillingCenter, { attachTo: document.body })
    await flushPromises()

    expect(billingApi.syncBillPaymentStatus).toHaveBeenCalledWith(201)
    expect(authSessionApi.ensureFreshAccessToken).toHaveBeenCalledWith({ forceRefresh: true })
    expect(userStore.loadProfile).toHaveBeenCalledTimes(1)
  })

  it('refreshes stale JWT & profile when fetched orders reveal autoEnrolled === 1 while student user.schoolId is still null', async () => {
    userStore.user = { id: 11, roleCode: 'STUDENT', schoolId: null, nickname: '小林' }
    billingApi.fetchTuitionOrders.mockResolvedValueOnce([
      makeInstallmentOrder({ status: 'PAID', paidAmount: 4000, autoEnrolled: 1 }),
    ])

    mount(BillingCenter, { attachTo: document.body })
    await flushPromises()

    expect(authSessionApi.ensureFreshAccessToken).toHaveBeenCalledWith({ forceRefresh: true })
    expect(userStore.loadProfile).toHaveBeenCalledTimes(1)
  })

  it('supports SCHOOL package management & refund approval and ADMIN reconcile & ledger settlement', async () => {
    userStore.isStudent = false
    userStore.isSchool = false
    userStore.isAdmin = true
    userStore.user = { id: 1, roleCode: 'ADMIN', schoolId: null, nickname: '平台管理员' }

    billingApi.runBillingReconcile.mockResolvedValue({
      checkedTxCount: 3,
      compensatedCount: 1,
      closedTxCount: 1,
      mismatchCount: 0,
      expiredOrdersClosedCount: 2,
    })
    billingApi.settleSchoolLedger.mockResolvedValue({
      settlementBatchNo: 'STL20261230001',
      settledCount: 1,
      settledNetAmount: 4000,
    })

    const wrapper = mount(BillingCenter, { attachTo: document.body })
    await flushPromises()

    await wrapper.get('[data-testid="admin-reconcile-btn"]').trigger('click')
    await flushPromises()
    expect(billingApi.runBillingReconcile).toHaveBeenCalledTimes(1)
    expect(wrapper.get('[data-testid="reconcile-summary-banner"]').text()).toContain('补单入账 1 笔')

    wrapper.vm.activeTab = 'ledger'
    await flushPromises()
    await nextTick()

    expect(wrapper.get('[data-testid="ledger-summary-cards"]').text()).toContain('4000.00')
    await wrapper.get('[data-testid="ledger-settle-school-btn-5"]').trigger('click')
    await flushPromises()

    expect(billingApi.settleSchoolLedger).toHaveBeenCalledWith({ schoolId: 5 })
  })

  it('supports SCHOOL package toggle/delete and refund approve/retry actions', async () => {
    userStore.isStudent = false
    userStore.isSchool = true
    userStore.isAdmin = false
    userStore.user = { id: 2, roleCode: 'SCHOOL', schoolId: 5, nickname: '星辰驾校' }

    billingApi.fetchBillingPackages.mockResolvedValue([
      {
        id: 12,
        schoolId: 5,
        schoolName: '星辰驾校',
        packageCode: 'C1_VIP',
        name: 'C1 VIP 班',
        licenseType: 'C1',
        trainingMode: 'VIP',
        price: 4500,
        status: 'ACTIVE',
        allowInstallment: 0,
        features: ['专车接送'],
      },
    ])
    billingApi.updateBillingPackageStatus.mockResolvedValue({ id: 12, status: 'INACTIVE' })
    billingApi.fetchRefundRequests.mockResolvedValue({
      records: [
        {
          id: 71,
          refundNo: 'RF2026123071',
          orderId: 100,
          orderNo: 'ORD20261230100',
          schoolId: 5,
          studentName: '小林',
          refundAmount: 1600,
          reason: '个人原因退学',
          status: 'PENDING',
        },
        {
          id: 72,
          refundNo: 'RF2026123072',
          orderId: 101,
          orderNo: 'ORD20261230101',
          schoolId: 5,
          studentName: '小王',
          refundAmount: 1200,
          reason: '原路退款重试测试',
          status: 'FAILED',
          failureReason: '网络超时',
        },
      ],
      total: 2,
    })
    billingApi.reviewRefundRequest.mockResolvedValue({ id: 71, status: 'REFUNDED' })
    billingApi.retryRefundRequest.mockResolvedValue({ id: 72, status: 'REFUNDED' })

    const wrapper = mount(BillingCenter, { attachTo: document.body })
    await flushPromises()

    wrapper.vm.activeTab = 'packages'
    await flushPromises()
    await nextTick()

    expect(wrapper.text()).toContain('C1 VIP 班')
    await wrapper.get('[data-testid="package-toggle-status-btn-12"]').trigger('click')
    await flushPromises()
    expect(billingApi.updateBillingPackageStatus).toHaveBeenCalledWith(12, 'INACTIVE')

    wrapper.vm.activeTab = 'refunds'
    await flushPromises()
    await nextTick()

    await wrapper.get('[data-testid="refund-approve-btn-71"]').trigger('click')
    await flushPromises()
    await nextTick()
    document.body.querySelector('[data-testid="refund-review-submit-btn"]').click()
    await flushPromises()
    expect(billingApi.reviewRefundRequest).toHaveBeenCalledWith(71, { decision: 'APPROVE', reviewRemark: undefined })

    await wrapper.get('[data-testid="refund-retry-btn-72"]').trigger('click')
    await flushPromises()
    expect(billingApi.retryRefundRequest).toHaveBeenCalledWith(72)

    // Preserves INACTIVE status when editing an inactive package
    billingApi.fetchBillingPackages.mockResolvedValue([
      {
        id: 13,
        schoolId: 5,
        schoolName: '星辰驾校',
        packageCode: 'C2_OFF',
        name: 'C2 停售班',
        licenseType: 'C2',
        trainingMode: 'STANDARD',
        price: 3800,
        status: 'INACTIVE',
        allowInstallment: 0,
        features: [],
      },
    ])
    billingApi.updateBillingPackage.mockResolvedValueOnce({ id: 13, status: 'INACTIVE' })
    wrapper.vm.activeTab = 'packages'
    await flushPromises()
    await nextTick()
    await wrapper.get('[data-testid="package-edit-btn-13"]').trigger('click')
    await flushPromises()
    await nextTick()
    document.body.querySelector('[data-testid="package-save-submit-btn"]').click()
    await flushPromises()
    expect(billingApi.updateBillingPackage).toHaveBeenCalledWith(
      13,
      expect.objectContaining({ packageCode: 'C2_OFF', status: 'INACTIVE' }),
    )
  })
})

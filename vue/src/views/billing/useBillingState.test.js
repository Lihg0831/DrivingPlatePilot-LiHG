import { defineComponent, nextTick, reactive } from 'vue'
import { mount, flushPromises } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import {
  buildPackagePayload,
  canPayBill,
  canRefundBill,
  createPackageFormDefaults,
  formatMoney,
  refundableAmountOf,
} from './billingFormatters'
import { useBillingState } from './useBillingState'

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
}))

const authSessionApi = vi.hoisted(() => ({
  ensureFreshAccessToken: vi.fn(),
}))

const routerMock = vi.hoisted(() => ({ push: vi.fn() }))
const routeMock = reactive({ query: {} })
const userStore = reactive({
  token: 'jwt-1',
  isStudent: true,
  isSchool: false,
  isAdmin: false,
  user: { id: 10, roleCode: 'STUDENT', schoolId: 5 },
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

function mountComposable() {
  let exposed
  const Host = defineComponent({
    setup() {
      exposed = useBillingState()
      return () => null
    },
  })
  mount(Host)
  return exposed
}

describe('useBillingState & billingFormatters', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    routeMock.query = {}
    userStore.isStudent = true
    userStore.isSchool = false
    userStore.isAdmin = false
    userStore.user = { id: 10, roleCode: 'STUDENT', schoolId: 5 }
    bizApi.schoolsPublic.mockResolvedValue([])
    billingApi.fetchTuitionOrders.mockResolvedValue([])
    billingApi.fetchPublicPackages.mockResolvedValue([])
    billingApi.fetchBillingPackages.mockResolvedValue([])
    billingApi.fetchAgreementTemplates.mockResolvedValue([])
    billingApi.fetchRefundRequests.mockResolvedValue({ records: [], total: 0 })
    billingApi.fetchSchoolLedger.mockResolvedValue({ records: [], total: 0 })
    billingApi.fetchSchoolLedgerSummary.mockResolvedValue(null)
  })

  it('computes pure money, sequential bill payment, and refundable predicates accurately', () => {
    expect(formatMoney('1234.5')).toBe('1234.50')
    expect(formatMoney(null)).toBe('0.00')

    const order = {
      status: 'PARTIAL_PAID',
      bills: [
        { id: 1, phaseNo: 1, status: 'PAID', paidAmount: 1000, refundedAmount: 200 },
        { id: 2, phaseNo: 2, status: 'UNPAID', paidAmount: 0, refundedAmount: 0 },
        { id: 3, phaseNo: 3, status: 'UNPAID', paidAmount: 0, refundedAmount: 0 },
      ],
    }
    expect(canPayBill(order, order.bills[0])).toBe(false)
    expect(canPayBill(order, order.bills[1])).toBe(true)
    expect(canPayBill(order, order.bills[2])).toBe(false)
    expect(refundableAmountOf(order.bills[0])).toBe(800)
    expect(canRefundBill(order.bills[0])).toBe(true)
    expect(canRefundBill(order.bills[1])).toBe(false)
  })

  it('builds and defaults installment package payloads cleanly', () => {
    const defaults = createPackageFormDefaults(null)
    expect(defaults.licenseType).toBe('C1')
    expect(defaults.installmentPlan).toHaveLength(2)

    defaults.schoolId = '8'
    defaults.packageCode = ' C1_STD '
    defaults.name = ' C1标准班 '
    defaults.price = '3500'
    defaults.featuresText = '接送，一对一'
    defaults.allowInstallment = true
    const payload = buildPackagePayload(defaults, true)
    expect(payload).toMatchObject({
      schoolId: 8,
      packageCode: 'C1_STD',
      name: 'C1标准班',
      price: 3500,
      features: ['接送', '一对一'],
      allowInstallment: 1,
    })
    expect(payload.installmentPlan).toHaveLength(2)
  })

  it('switches tabs reactively and executes order/refund/package actions', async () => {
    userStore.isStudent = false
    userStore.isSchool = true
    userStore.user = { id: 2, roleCode: 'SCHOOL', schoolId: 5 }

    const state = mountComposable()
    state.activeTab.value = 'packages'
    await nextTick()
    await flushPromises()
    expect(billingApi.fetchBillingPackages).toHaveBeenCalledTimes(1)

    billingApi.createBillingPackage.mockResolvedValue({ id: 99 })
    state.openPackageDialog(null)
    state.packageForm.packageCode = 'C1_TEST'
    state.packageForm.name = '测试班型'
    state.packageForm.price = '3200'
    await state.savePackage()
    expect(billingApi.createBillingPackage).toHaveBeenCalledTimes(1)
    expect(state.packageDlgOpen.value).toBe(false)

    billingApi.reviewRefundRequest.mockResolvedValue({ id: 50, status: 'REFUNDED' })
    state.openRefundReviewDialog({ id: 50 }, 'APPROVE')
    state.refundReviewForm.reviewRemark = '同意'
    await state.submitRefundReview()
    expect(billingApi.reviewRefundRequest).toHaveBeenCalledWith(50, { decision: 'APPROVE', reviewRemark: '同意' })
  })
})

import { beforeEach, describe, expect, it, vi } from 'vitest'

const requestMock = vi.hoisted(() => ({
  get: vi.fn(),
  post: vi.fn(),
  put: vi.fn(),
  delete: vi.fn(),
}))

vi.mock('./request', () => ({
  default: requestMock,
}))

import {
  cancelRefundRequest,
  cancelTuitionOrder,
  confirmMockCashier,
  createAgreementTemplate,
  createBillingPackage,
  createRefundRequest,
  createTuitionOrder,
  deleteBillingPackage,
  downloadAgreementArchive,
  fetchAgreementDetail,
  fetchAgreementTemplates,
  fetchBillingPackages,
  fetchMockCashierInfo,
  fetchPublicPackageDetail,
  fetchPublicPackages,
  fetchRefundRequests,
  fetchSchoolLedger,
  fetchSchoolLedgerSummary,
  fetchTuitionOrderDetail,
  fetchTuitionOrders,
  launchBillPayment,
  retryRefundRequest,
  reviewRefundRequest,
  runBillingReconcile,
  settleSchoolLedger,
  syncBillPaymentStatus,
  updateAgreementTemplate,
  updateBillingPackage,
  updateBillingPackageStatus,
} from './billing'

describe('api/billing endpoints contract', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    requestMock.get.mockResolvedValue({})
    requestMock.post.mockResolvedValue({})
    requestMock.put.mockResolvedValue({})
    requestMock.delete.mockResolvedValue({})
  })

  it('calls package public & workspace endpoints with exact paths and params', async () => {
    await fetchPublicPackages({ schoolId: 5, licenseType: 'C1' })
    expect(requestMock.get).toHaveBeenCalledWith('/packages/public', { params: { schoolId: 5, licenseType: 'C1' } })

    await fetchPublicPackageDetail(9)
    expect(requestMock.get).toHaveBeenCalledWith('/packages/public/9', {})

    await fetchBillingPackages({ status: 'ACTIVE' })
    expect(requestMock.get).toHaveBeenCalledWith('/billing/packages', { params: { status: 'ACTIVE' } })

    await createBillingPackage({ name: 'VIP班', price: 4200 })
    expect(requestMock.post).toHaveBeenCalledWith('/billing/packages', { name: 'VIP班', price: 4200 }, {})

    await updateBillingPackage(9, { name: 'VIP班2' })
    expect(requestMock.put).toHaveBeenCalledWith('/billing/packages/9', { name: 'VIP班2' }, {})

    await updateBillingPackageStatus(9, 'INACTIVE')
    expect(requestMock.put).toHaveBeenCalledWith('/billing/packages/9/status', { status: 'INACTIVE' }, {})

    await deleteBillingPackage(9)
    expect(requestMock.delete).toHaveBeenCalledWith('/billing/packages/9', {})
  })

  it('calls agreement template, detail, and archive blob endpoints correctly', async () => {
    await fetchAgreementTemplates({ schoolId: 5 })
    expect(requestMock.get).toHaveBeenCalledWith('/billing/agreement-templates', { params: { schoolId: 5 } })

    await createAgreementTemplate({ title: '协议', version: 'v1', contentHtml: '<p>ok</p>' })
    expect(requestMock.post).toHaveBeenCalledWith('/billing/agreement-templates', { title: '协议', version: 'v1', contentHtml: '<p>ok</p>' }, {})

    await updateAgreementTemplate(3, { title: '协议2' })
    expect(requestMock.put).toHaveBeenCalledWith('/billing/agreement-templates/3', { title: '协议2' }, {})

    await fetchAgreementDetail(11)
    expect(requestMock.get).toHaveBeenCalledWith('/agreements/11', {})

    await downloadAgreementArchive(11)
    expect(requestMock.get).toHaveBeenCalledWith('/agreements/11/archive', { responseType: 'blob' })
  })

  it('calls order, payment launch, sync, mock cashier (skipAuth), and reconcile endpoints correctly', async () => {
    await createTuitionOrder({ packageId: 1, agreedToTerms: true })
    expect(requestMock.post).toHaveBeenCalledWith('/billing/orders', { packageId: 1, agreedToTerms: true }, {})

    await fetchTuitionOrders({ status: 'PAID' })
    expect(requestMock.get).toHaveBeenCalledWith('/billing/orders', { params: { status: 'PAID' } })

    await fetchTuitionOrderDetail(12)
    expect(requestMock.get).toHaveBeenCalledWith('/billing/orders/12', {})

    await cancelTuitionOrder(12)
    expect(requestMock.post).toHaveBeenCalledWith('/billing/orders/12/cancel', null, {})

    await launchBillPayment(21, { channel: 'WAP_H5' })
    expect(requestMock.post).toHaveBeenCalledWith('/billing/bills/21/pay', { channel: 'WAP_H5' }, {})

    await syncBillPaymentStatus(21)
    expect(requestMock.post).toHaveBeenCalledWith('/billing/bills/21/sync-status', null, {})

    const cashierQuery = { outTradeNo: 'PAY1', amount: '1000.00', channel: 'PC_PAGE', exp: 999999, sig: 'abc' }
    await fetchMockCashierInfo(cashierQuery)
    expect(requestMock.get).toHaveBeenCalledWith('/payments/mock-cashier/info', {
      skipAuth: true,
      skipUnauthorizedRedirect: true,
      params: cashierQuery,
    })

    await confirmMockCashier({ ...cashierQuery, result: 'SUCCESS' })
    expect(requestMock.post).toHaveBeenCalledWith('/payments/mock-cashier/confirm', { ...cashierQuery, result: 'SUCCESS' }, {
      skipAuth: true,
      skipUnauthorizedRedirect: true,
    })

    await runBillingReconcile()
    expect(requestMock.post).toHaveBeenCalledWith('/billing/reconcile/run', null, {})
  })

  it('calls refund and school ledger endpoints correctly', async () => {
    await createRefundRequest({ billId: 21, reason: '退学退款' })
    expect(requestMock.post).toHaveBeenCalledWith('/billing/refunds', { billId: 21, reason: '退学退款' }, {})

    await fetchRefundRequests({ current: 1, size: 10, status: 'PENDING' })
    expect(requestMock.get).toHaveBeenCalledWith('/billing/refunds', { params: { current: 1, size: 10, status: 'PENDING' } })

    await reviewRefundRequest(8, { decision: 'APPROVE', reviewRemark: '同意' })
    expect(requestMock.put).toHaveBeenCalledWith('/billing/refunds/8/review', { decision: 'APPROVE', reviewRemark: '同意' }, {})

    await retryRefundRequest(8)
    expect(requestMock.post).toHaveBeenCalledWith('/billing/refunds/8/retry', null, {})

    await cancelRefundRequest(8)
    expect(requestMock.post).toHaveBeenCalledWith('/billing/refunds/8/cancel', null, {})

    await fetchSchoolLedger({ current: 1, size: 10, schoolId: 5 })
    expect(requestMock.get).toHaveBeenCalledWith('/billing/ledger', { params: { current: 1, size: 10, schoolId: 5 } })

    await fetchSchoolLedgerSummary({ schoolId: 5 })
    expect(requestMock.get).toHaveBeenCalledWith('/billing/ledger/summary', { params: { schoolId: 5 } })

    await settleSchoolLedger({ schoolId: 5, settlementRemark: '月末结算' })
    expect(requestMock.post).toHaveBeenCalledWith('/billing/ledger/settle', { schoolId: 5, settlementRemark: '月末结算' }, {})
  })
})

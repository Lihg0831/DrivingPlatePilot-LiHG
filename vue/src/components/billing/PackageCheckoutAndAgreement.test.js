import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { nextTick, reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import EnrollmentSection from '@/components/home/EnrollmentSection.vue'
import router from '@/router'
import routes, { appChildRoutes } from '@/router/routes'
import AgreementPreviewDialog from './AgreementPreviewDialog.vue'
import PackageCheckoutDialog from './PackageCheckoutDialog.vue'

const billingApi = vi.hoisted(() => ({
  fetchPublicPackages: vi.fn(),
  createTuitionOrder: vi.fn(),
  launchBillPayment: vi.fn(),
  fetchAgreementDetail: vi.fn(),
  downloadAgreementArchive: vi.fn(),
}))

const bizApi = vi.hoisted(() => ({
  coachesPublicBySchool: vi.fn(),
}))

const routerMock = vi.hoisted(() => ({
  push: vi.fn(),
}))

const userStore = reactive({
  token: 'student-jwt',
  user: { id: 11, roleCode: 'STUDENT', nickname: '林同学', phone: '13800138000', email: 'lin@example.com' },
})

const messageMock = vi.hoisted(() => ({
  success: vi.fn(),
  error: vi.fn(),
  warning: vi.fn(),
  info: vi.fn(),
}))

vi.mock('@/api/billing', () => billingApi)
vi.mock('@/api/biz', () => bizApi)
vi.mock('@/stores/user', () => ({ useUserStore: () => userStore }))
vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal()),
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

describe('PackageCheckoutDialog & AgreementPreviewDialog', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    billingApi.fetchPublicPackages.mockResolvedValue([
      {
        id: 2,
        schoolId: 5,
        schoolName: '星辰驾校',
        schoolShortName: '星辰',
        packageCode: 'C1_SPLIT',
        name: 'C1 分期特惠班',
        licenseType: 'C1',
        trainingMode: 'STANDARD',
        price: 3680,
        originalPrice: 4200,
        allowInstallment: 1,
        installmentPlan: [
          { phaseNo: 1, title: '定金', ratio: 0.4, dueDays: 0 },
          { phaseNo: 2, title: '尾款', ratio: 0.6, dueDays: 30 },
        ],
        includedHours: 40,
        features: ['一对一教学', '含模拟考场'],
      },
    ])
    bizApi.coachesPublicBySchool.mockResolvedValue([{ coachId: 9, coachName: '张教练' }])
    billingApi.createTuitionOrder.mockResolvedValue({
      id: 100,
      orderNo: 'ORD20261230100',
      schoolId: 5,
      schoolName: '星辰驾校',
      packageName: 'C1 分期特惠班',
      licenseType: 'C1',
      paymentMode: 'INSTALLMENT',
      totalAmount: 3680,
      agreementId: 300,
      agreementNo: 'AGR20261230300',
      bills: [
        { id: 201, phaseNo: 1, phaseTitle: '定金', amount: 1472, status: 'UNPAID' },
        { id: 202, phaseNo: 2, phaseTitle: '尾款', amount: 2208, status: 'UNPAID' },
      ],
      agreement: {
        id: 300,
        agreementNo: 'AGR20261230300',
        title: '机动车驾驶培训电子服务协议',
        contentHtml: '<div><h1>协议正文</h1></div>',
        contentSha256: 'a'.repeat(64),
      },
    })
    billingApi.launchBillPayment.mockResolvedValue({
      payActionType: 'MOCK_CASHIER',
      payUrl: '/mock-cashier?outTradeNo=PAY1&sig=xyz',
    })
  })

  it('lazy-loads /api/packages/public ONLY when PackageCheckoutDialog open becomes true and completes checkout -> pay flow', async () => {
    const wrapper = mount(PackageCheckoutDialog, {
      attachTo: document.body,
      props: { open: false, schoolId: 5, schools: [{ id: 5, name: '星辰驾校' }] },
    })
    await flushPromises()
    expect(billingApi.fetchPublicPackages).not.toHaveBeenCalled()

    await wrapper.setProps({ open: true })
    await flushPromises()
    await nextTick()

    expect(billingApi.fetchPublicPackages).toHaveBeenCalledWith({ schoolId: 5 })
    expect(bizApi.coachesPublicBySchool).toHaveBeenCalledWith(5)
    expect(document.body.textContent).toContain('C1 分期特惠班')

    const paymentModeSelect = document.body.querySelector('[data-testid="checkout-payment-mode"]')
    paymentModeSelect.value = 'INSTALLMENT'
    paymentModeSelect.dispatchEvent(new Event('change'))
    await nextTick()
    expect(document.body.querySelector('[data-testid="checkout-installment-preview"]').textContent).toContain('1472.00')

    const agreeBox = document.body.querySelector('[data-testid="checkout-agree-checkbox"]')
    agreeBox.checked = true
    agreeBox.dispatchEvent(new Event('change'))
    await nextTick()

    document.body.querySelector('[data-testid="checkout-submit-btn"]').click()
    await flushPromises()

    expect(billingApi.createTuitionOrder).toHaveBeenCalledWith(expect.objectContaining({
      packageId: 2,
      paymentMode: 'INSTALLMENT',
      agreedToTerms: true,
    }))
    expect(wrapper.emitted('order-created')).toHaveLength(1)
    expect(document.body.querySelector('[data-testid="checkout-created-summary"]').textContent).toContain('ORD20261230100')

    document.body.querySelector('[data-testid="checkout-pay-now-btn"]').click()
    await flushPromises()
    expect(billingApi.launchBillPayment).toHaveBeenCalledWith(201, {
      channel: 'PC_PAGE',
      returnUrl: '/app/billing?billId=201',
    })
    expect(routerMock.push).toHaveBeenCalledWith('/mock-cashier?outTradeNo=PAY1&sig=xyz')
  })

  it('renders AgreementPreviewDialog contentHtml safely in sandbox="" iframe, supports print, and downloads archive blob', async () => {
    const printSpy = vi.fn()
    vi.stubGlobal('print', printSpy)
    const createObjectUrlSpy = vi.fn(() => 'blob:agreement-1')
    const revokeObjectUrlSpy = vi.fn()
    vi.stubGlobal('URL', { createObjectURL: createObjectUrlSpy, revokeObjectURL: revokeObjectUrlSpy })
    const anchorClickSpy = vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(() => {})

    billingApi.downloadAgreementArchive.mockResolvedValue(new Blob(['<html>ok</html>'], { type: 'text/html' }))

    mount(AgreementPreviewDialog, {
      attachTo: document.body,
      props: {
        open: true,
        agreement: {
          id: 300,
          agreementNo: 'AGR20261230300',
          title: '机动车驾驶培训电子服务协议',
          templateVersion: 'v1.0',
          signedAt: '2026-12-30 10:00:00',
          contentSha256: '1234567890abcdef1234567890abcdef1234567890abcdef1234567890abcdef',
          status: 'SIGNED',
          contentHtml: '<div><h1>安全电子协议</h1><p>内容</p></div>',
        },
      },
    })
    await flushPromises()

    const iframe = document.body.querySelector('[data-testid="agreement-preview-iframe"]')
    expect(iframe).not.toBeNull()
    expect(iframe.getAttribute('sandbox')).toBe('')
    expect(iframe.getAttribute('srcdoc')).toContain('安全电子协议')
    // Must not inject raw HTML outside the sandboxed iframe
    expect(document.body.querySelector('[data-testid="agreement-preview-dialog"] h1')).toBeNull()

    document.body.querySelector('[data-testid="agreement-print-btn"]').click()
    expect(printSpy).toHaveBeenCalledTimes(1)

    document.body.querySelector('[data-testid="agreement-download-btn"]').click()
    await flushPromises()
    expect(billingApi.downloadAgreementArchive).toHaveBeenCalledWith(300)
    expect(createObjectUrlSpy).toHaveBeenCalledTimes(1)
    expect(anchorClickSpy).toHaveBeenCalledTimes(1)
    anchorClickSpy.mockRestore()
  })

  it('registers /app/billing in 教学与招生 and /mock-cashier before NotFound, and emits open-paid-checkout from EnrollmentSection', async () => {
    const billingRoute = appChildRoutes.find((r) => r.path === 'billing')
    expect(billingRoute).toMatchObject({
      path: 'billing',
      name: 'BillingCenter',
      meta: {
        title: '班型与学费',
        roles: ['ADMIN', 'SCHOOL', 'STUDENT'],
        group: '教学与招生',
        icon: 'Receipt',
      },
    })
    const enrollmentsIdx = appChildRoutes.findIndex((r) => r.path === 'enrollments')
    const billingIdx = appChildRoutes.findIndex((r) => r.path === 'billing')
    const appointmentsIdx = appChildRoutes.findIndex((r) => r.path === 'appointments')
    expect(billingIdx).toBe(enrollmentsIdx + 1)
    expect(appointmentsIdx).toBe(billingIdx + 1)

    const cashierIdx = routes.findIndex((r) => r.path === '/mock-cashier')
    const notFoundIdx = routes.findIndex((r) => r.name === 'NotFound')
    expect(cashierIdx).toBeGreaterThan(-1)
    expect(cashierIdx).toBeLessThan(notFoundIdx)
    expect(routes[cashierIdx].meta).toEqual({ public: true })
    expect(router).toBeTruthy()

    const enrollWrapper = mount(EnrollmentSection, {
      props: {
        persona: { kind: 'GUEST' },
        schools: [{ id: 5, name: '星辰驾校' }],
        initialSchoolId: 5,
      },
    })
    await enrollWrapper.get('[data-testid="open-paid-checkout"]').trigger('click')
    expect(enrollWrapper.emitted('open-paid-checkout')).toEqual([[{ schoolId: 5 }]])
  })

  it('uses integer-safe arithmetic in installment split preview so 100.00 * 0.29 renders ¥29.00 instead of ¥28.99', async () => {
    billingApi.fetchPublicPackages.mockResolvedValueOnce([
      {
        id: 99,
        schoolId: 5,
        schoolName: '星辰驾校',
        packageCode: 'C1_FLOAT_SAFE',
        name: '精度校验班',
        licenseType: 'C1',
        trainingMode: 'STANDARD',
        price: 100,
        allowInstallment: 1,
        installmentPlan: [
          { phaseNo: 1, title: '首期', ratio: 0.29, dueDays: 0 },
          { phaseNo: 2, title: '尾款', ratio: 0.71, dueDays: 30 },
        ],
      },
    ])

    const wrapper = mount(PackageCheckoutDialog, {
      attachTo: document.body,
      props: { open: false, schoolId: 5, schools: [{ id: 5, name: '星辰驾校' }] },
    })
    await wrapper.setProps({ open: true })
    await flushPromises()
    await nextTick()

    const modeSelect = document.body.querySelector('[data-testid="checkout-payment-mode"]')
    modeSelect.value = 'INSTALLMENT'
    modeSelect.dispatchEvent(new Event('change'))
    await nextTick()

    const previewText = document.body.querySelector('[data-testid="checkout-installment-preview"]').textContent
    expect(previewText).toContain('¥29.00')
    expect(previewText).toContain('¥71.00')
  })
})

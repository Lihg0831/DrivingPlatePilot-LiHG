import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { nextTick, reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import PackageCheckoutDialog from '@/components/billing/PackageCheckoutDialog.vue'
import BillingPackagesTab from '@/views/billing/components/BillingPackagesTab.vue'
import ExamInsuranceCard from './ExamInsuranceCard.vue'

const insuranceApi = vi.hoisted(() => ({
  fetchInsuranceQuote: vi.fn(),
  purchaseInsurancePolicy: vi.fn(),
  fetchMyInsurancePolicies: vi.fn(),
  submitInsuranceClaim: vi.fn(),
}))

const storageApi = vi.hoisted(() => ({
  uploadMediaFile: vi.fn(),
}))

const sandboxApi = vi.hoisted(() => ({
  seedDemoPackages: vi.fn(),
}))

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

vi.mock('@/api/insurance', () => insuranceApi)
vi.mock('@/api/storage', () => storageApi)
vi.mock('@/api/sandbox', () => sandboxApi)
vi.mock('@/api/billing', () => billingApi)
vi.mock('@/api/biz', () => bizApi)
vi.mock('@/stores/user', () => ({ useUserStore: () => userStore }))
vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal()),
  useRouter: () => ({ push: vi.fn() }),
}))
vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: messageMock,
}))

enableAutoUnmount(afterEach)

describe('ExamInsuranceCard.vue & BillingPackagesTab OPT-07 Seed Button', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    insuranceApi.fetchInsuranceQuote.mockResolvedValue({
      providerCode: 'LOCAL_MOCK',
      subject: 'SUBJECT2',
      subjectLabel: '科目二',
      premiumCents: 9900,
      premiumYuan: 99.0,
      coverageCents: 50000,
      coverageYuan: 500.0,
      validDays: 180,
      waitingDays: 0,
      termsSummary: '保障期内挂科最高赔付 ¥500.00',
      disclaimer: '考试险为自愿加购增值服务，绝不默认勾选',
    })
    insuranceApi.fetchMyInsurancePolicies.mockResolvedValue({
      policies: [
        {
          id: 11,
          policyNo: 'POL20270102001',
          subject: 'SUBJECT2',
          subjectLabel: '科目二',
          coverageYuan: 500,
          status: 'ACTIVE',
          expiresAt: '2027-07-01 12:00:00',
        },
      ],
      claims: [
        {
          id: 21,
          claimNo: 'CLM20270102001',
          policyId: 11,
          policyNo: 'POL20270102001',
          examSubject: 'SUBJECT2',
          examSubjectLabel: '科目二',
          examDate: '2027-01-02',
          claimYuan: 500,
          status: 'TODO',
        },
      ],
    })
    insuranceApi.purchaseInsurancePolicy.mockResolvedValue({
      id: 12,
      policyNo: 'POL20270102002',
      status: 'ACTIVE',
    })
    storageApi.uploadMediaFile.mockResolvedValue({ fileId: 901 })
    insuranceApi.submitInsuranceClaim.mockResolvedValue({ id: 21, status: 'SUBMITTED' })
  })

  it('keeps insurance checkbox unchecked by default, requires manual consent before purchase, and submits claim evidence', async () => {
    const wrapper = mount(ExamInsuranceCard, {
      props: { subject: 'SUBJECT2', predictedPassRate: 74.5 },
    })
    await flushPromises()

    expect(wrapper.get('[data-testid="insurance-low-rate-advisory"]').text()).toContain('低于 80%')
    const checkbox = wrapper.get('[data-testid="insurance-agree-checkbox"]')
    expect(checkbox.element.checked).toBe(false)
    expect(wrapper.get('[data-testid="insurance-purchase-btn"]').attributes('disabled')).toBeDefined()

    await checkbox.setValue(true)
    await nextTick()
    expect(wrapper.get('[data-testid="insurance-purchase-btn"]').attributes('disabled')).toBeUndefined()

    await wrapper.get('[data-testid="insurance-purchase-btn"]').trigger('click')
    await flushPromises()
    expect(insuranceApi.purchaseInsurancePolicy).toHaveBeenCalledWith(expect.objectContaining({
      subject: 'SUBJECT2',
      agreedToTerms: true,
      paymentConfirmed: true,
    }))

    // Upload evidence & submit TODO claim
    const fileInput = wrapper.get('[data-testid="insurance-claim-file-21"]')
    const fakeFile = new File(['png'], 'receipt.png', { type: 'image/png' })
    Object.defineProperty(fileInput.element, 'files', { value: [fakeFile] })
    await fileInput.trigger('change')
    await flushPromises()

    expect(storageApi.uploadMediaFile).toHaveBeenCalledWith(fakeFile, 'CHAT_MEDIA')
    await wrapper.get('[data-testid="insurance-claim-submit-21"]').trigger('click')
    await flushPromises()
    expect(insuranceApi.submitInsuranceClaim).toHaveBeenCalledWith(21, expect.objectContaining({
      evidenceMediaId: 901,
    }))
  })

  it('renders admin-seed-demo-packages-btn in BillingPackagesTab for ADMIN and calls seedDemoPackages ONLY on click', async () => {
    sandboxApi.seedDemoPackages.mockResolvedValue({
      schoolsSeeded: 2,
      packagesCreated: 4,
      message: '已初始化 2 所驾校 4 个套餐',
    })
    const loadPackages = vi.fn().mockResolvedValue(undefined)
    const state = {
      userStore: reactive({ isAdmin: true, isStudent: false, isSchool: false }),
      canManageBilling: true,
      schoolOptions: [],
      packagesLoading: false,
      packagesError: '',
      packages: [],
      packageFilter: reactive({ schoolId: '', licenseType: '' }),
      packageDlgOpen: false,
      packageSaving: false,
      packageForm: reactive({}),
      templates: [],
      loadPackages,
      openCheckoutDialog: vi.fn(),
      openPackageDialog: vi.fn(),
      addInstallmentPhase: vi.fn(),
      savePackage: vi.fn(),
      handleTogglePackageStatus: vi.fn(),
      handleDeletePackage: vi.fn(),
    }

    const wrapper = mount(BillingPackagesTab, { props: { state } })
    await flushPromises()
    expect(sandboxApi.seedDemoPackages).not.toHaveBeenCalled()

    const seedBtn = wrapper.get('[data-testid="admin-seed-demo-packages-btn"]')
    await seedBtn.trigger('click')
    await flushPromises()

    expect(sandboxApi.seedDemoPackages).toHaveBeenCalledWith(true, { silentError: true })
    expect(loadPackages).toHaveBeenCalledTimes(1)
  })

  it('keeps checkout-insurance-checkbox unchecked by default in PackageCheckoutDialog and adds premium when selected', async () => {
    billingApi.fetchPublicPackages.mockResolvedValue([
      {
        id: 2,
        schoolId: 5,
        schoolName: '星辰驾校',
        packageCode: 'C1_INS',
        name: 'C1 分期特惠班',
        licenseType: 'C1',
        trainingMode: 'STANDARD',
        price: 3000,
        allowInstallment: 1,
        installmentPlan: [
          { phaseNo: 1, title: '首期', ratio: 0.5, dueDays: 0 },
          { phaseNo: 2, title: '尾款', ratio: 0.5, dueDays: 30 },
        ],
        insuranceOptional: 1,
        insurancePremiumCents: 9900,
        insuranceCoverageCents: 50000,
      },
    ])
    bizApi.coachesPublicBySchool.mockResolvedValue([])
    billingApi.createTuitionOrder.mockResolvedValue({
      id: 201,
      orderNo: 'ORD201',
      packageName: 'C1 分期特惠班',
      licenseType: 'C1',
      paymentMode: 'INSTALLMENT',
      totalAmount: 3099,
      bills: [],
    })

    const wrapper = mount(PackageCheckoutDialog, {
      attachTo: document.body,
      props: { open: false, schoolId: 5, schools: [{ id: 5, name: '星辰驾校' }] },
    })
    await flushPromises()
    await wrapper.setProps({ open: true })
    await flushPromises()
    await nextTick()

    const insBox = document.body.querySelector('[data-testid="checkout-insurance-checkbox"]')
    expect(insBox).toBeTruthy()
    expect(insBox.checked).toBe(false)
    expect(document.body.querySelector('[data-testid="checkout-submit-btn"]').textContent).toContain('3000.00')

    insBox.checked = true
    insBox.dispatchEvent(new Event('change'))
    await nextTick()
    expect(document.body.querySelector('[data-testid="checkout-submit-btn"]').textContent).toContain('3099.00')

    const agreeBox = document.body.querySelector('[data-testid="checkout-agree-checkbox"]')
    agreeBox.checked = true
    agreeBox.dispatchEvent(new Event('change'))
    await nextTick()

    document.body.querySelector('[data-testid="checkout-submit-btn"]').click()
    await flushPromises()
    expect(billingApi.createTuitionOrder).toHaveBeenCalledWith(expect.objectContaining({
      packageId: 2,
      insuranceSelected: true,
    }))
    wrapper.unmount()
  })
})

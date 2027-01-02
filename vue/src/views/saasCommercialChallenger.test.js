import { existsSync, readdirSync, readFileSync } from 'node:fs'
import { join, resolve } from 'node:path'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { createPinia, setActivePinia } from 'pinia'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { nextTick, reactive } from 'vue'

import BillingCenter from '@/views/billing/BillingCenter.vue'
import UserList from '@/views/admin/UserList.vue'
import Login from '@/views/Login.vue'
import OcrRecognizeAction from '@/components/common/OcrRecognizeAction.vue'
import OcrAuditComparePanel from '@/components/common/OcrAuditComparePanel.vue'
import PassRateGaugeCard from '@/components/exam/PassRateGaugeCard.vue'
import ExamInsuranceCard from '@/components/billing/ExamInsuranceCard.vue'
import InsuranceAdminPanel from '@/components/billing/InsuranceAdminPanel.vue'
import ConsentPromptDialog from '@/components/compliance/ConsentPromptDialog.vue'
import routes, { appChildRoutes } from '@/router/routes'

const REPO_ROOT = resolve(process.cwd(), '..')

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
  usersPage: vi.fn(),
  userCreateCoach: vi.fn(),
  userCreateStudent: vi.fn(),
  userStatus: vi.fn(),
  coachAudit: vi.fn(),
  schoolsPage: vi.fn(),
  schoolInviteCodes: vi.fn(),
  schoolInviteCodeCreate: vi.fn(),
  schoolInviteCodeRevoke: vi.fn(),
  coachOptions: vi.fn(),
  rosterLearningStage: vi.fn(),
  reportExportUsers: vi.fn(),
}))

const authApi = vi.hoisted(() => ({
  login: vi.fn(),
  fetchCaptcha: vi.fn(),
  sendPasswordResetCode: vi.fn(),
  resetPasswordByEmail: vi.fn(),
}))

const smsApi = vi.hoisted(() => ({
  sendSmsCode: vi.fn(),
  loginBySms: vi.fn(),
}))

const ocrApi = vi.hoisted(() => ({
  recognizeOcr: vi.fn(),
  fetchOcrAuditCompare: vi.fn(),
}))

const storageApi = vi.hoisted(() => ({
  uploadMediaFile: vi.fn(),
  uploadOnboardingFile: vi.fn(),
  getSignedFileUrl: vi.fn(),
  deleteMediaFile: vi.fn(),
}))

const insuranceApi = vi.hoisted(() => ({
  fetchMyPrediction: vi.fn(),
  fetchStudentPrediction: vi.fn(),
  fetchCalibrationStats: vi.fn(),
  listInsuranceClaims: vi.fn(),
  reviewInsuranceClaim: vi.fn(),
  fetchInsuranceQuote: vi.fn(),
  purchaseInsurancePolicy: vi.fn(),
  fetchMyInsurancePolicies: vi.fn(),
  submitInsuranceClaim: vi.fn(),
}))

const complianceApi = vi.hoisted(() => ({
  getCurrentLegalDocuments: vi.fn(),
  getSiteInfo: vi.fn(),
  getConsentStatus: vi.fn(),
  getConsentLogs: vi.fn(),
  submitConsent: vi.fn(),
}))

const chatApi = vi.hoisted(() => ({
  chatClaimGuest: vi.fn(),
}))

const routerMock = vi.hoisted(() => ({
  push: vi.fn(),
  replace: vi.fn(),
}))

const routeState = reactive({
  query: {},
  path: '/login',
})

const userStore = reactive({
  token: 'student-jwt',
  refreshToken: '',
  isStudent: true,
  isSchool: false,
  isAdmin: false,
  isCoach: false,
  user: { id: 11, roleCode: 'STUDENT', schoolId: 5, nickname: '测试学员' },
  setAuth: vi.fn(),
  clearAuth: vi.fn(),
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
vi.mock('@/api/auth', () => authApi)
vi.mock('@/api/sms', () => smsApi)
vi.mock('@/api/ocr', () => ocrApi)
vi.mock('@/api/storage', () => storageApi)
vi.mock('@/api/insurance', () => insuranceApi)
vi.mock('@/api/compliance', () => complianceApi)
vi.mock('@/api/chat', () => chatApi)
vi.mock('@/api/authSession', () => ({ ensureFreshAccessToken: vi.fn().mockResolvedValue('fresh-jwt') }))
vi.mock('@/api/request', () => ({ isHandledApiError: () => false }))
vi.mock('@/features/chat/guestChatIdentity', () => ({
  loadGuestIdentity: () => null,
  clearGuestIdentity: vi.fn(),
}))
vi.mock('@/utils/download', () => ({ downloadBlob: vi.fn() }))
vi.mock('@/stores/user', () => ({ useUserStore: () => userStore }))
vi.mock('@/router', () => ({
  default: routerMock,
  defaultWorkspacePath: (role) => (role === 'ADMIN' ? '/app/dashboard' : '/app/my-driving'),
}))
vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal()),
  useRouter: () => routerMock,
  useRoute: () => routeState,
}))
vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: messageMock,
}))

enableAutoUnmount(afterEach)

function countLines(relPath) {
  const abs = join(REPO_ROOT, relPath)
  expect(existsSync(abs), `Expected file to exist: ${relPath}`).toBe(true)
  const raw = readFileSync(abs, 'utf8')
  return raw.split(/\r?\n/).length
}

function listFilesRecursive(dir) {
  if (!existsSync(dir)) return []
  const out = []
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = join(dir, entry.name)
    if (entry.isDirectory()) out.push(...listFilesRecursive(full))
    else if (entry.isFile()) out.push(full)
  }
  return out
}

function assertSvgHasNoInvalidNumbers(svgEl) {
  const attrs = ['d', 'x', 'y', 'width', 'height', 'x1', 'x2', 'y1', 'y2', 'stroke-dasharray', 'stroke-dashoffset', 'viewBox']
  for (const node of [svgEl, ...svgEl.querySelectorAll('*')]) {
    for (const attr of attrs) {
      const val = node.getAttribute(attr)
      if (val !== null) {
        expect(val, `${node.tagName} ${attr}="${val}"`).not.toMatch(/NaN|Infinity/i)
      }
    }
  }
}

describe('Gate 2 Empirical Challenger: OPT-01..07 & FEAT-01..04 Contracts', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    setActivePinia(createPinia())
    document.body.innerHTML = ''
    routeState.query = {}
    routeState.path = '/login'

    userStore.token = 'student-jwt'
    userStore.isStudent = true
    userStore.isSchool = false
    userStore.isAdmin = false
    userStore.isCoach = false
    userStore.user = { id: 11, roleCode: 'STUDENT', schoolId: 5, nickname: '测试学员' }

    bizApi.schoolsPublic.mockResolvedValue([])
    bizApi.coachesPublicBySchool.mockResolvedValue([])
    bizApi.usersPage.mockResolvedValue({ records: [], total: 0 })
    bizApi.schoolsPage.mockResolvedValue({ records: [], total: 0 })
    bizApi.coachOptions.mockResolvedValue([])
    billingApi.fetchTuitionOrders.mockResolvedValue([])
    billingApi.fetchPublicPackages.mockResolvedValue([])
    billingApi.fetchBillingPackages.mockResolvedValue([])
    billingApi.fetchAgreementTemplates.mockResolvedValue([])
    billingApi.fetchRefundRequests.mockResolvedValue({ records: [], total: 0 })
    billingApi.fetchSchoolLedger.mockResolvedValue({ records: [], total: 0 })
    billingApi.fetchSchoolLedgerSummary.mockResolvedValue({})
    complianceApi.getSiteInfo.mockResolvedValue({ icpBeianNo: '', publicSecurityBeianNo: '' })
  })

  describe('OPT-01 line limits, component contracts, and banned dependency hygiene', () => {
    it('keeps every OPT-01 split file and collaborator <= 550 lines', () => {
      const opt01Files = [
        'springboot/src/main/java/com/jiakao/ydt/chat/service/ChatAiCopilotService.java',
        'springboot/src/main/java/com/jiakao/ydt/chat/service/ChatCopilotFactBuilder.java',
        'springboot/src/main/java/com/jiakao/ydt/chat/service/ChatReplyDraftService.java',
        'springboot/src/main/java/com/jiakao/ydt/chat/service/ChatGroupSummaryService.java',
        'springboot/src/main/java/com/jiakao/ydt/service/MockExamService.java',
        'springboot/src/main/java/com/jiakao/ydt/service/MockExamSessionService.java',
        'springboot/src/main/java/com/jiakao/ydt/service/MockExamScoringService.java',
        'springboot/src/main/java/com/jiakao/ydt/service/MockExamHistoryHydrator.java',
        'vue/src/views/billing/BillingCenter.vue',
        'vue/src/views/billing/useBillingState.js',
        'vue/src/views/billing/billingFormatters.js',
        'vue/src/views/billing/components/BillingOrdersTab.vue',
        'vue/src/views/billing/components/BillingPackagesTab.vue',
        'vue/src/views/billing/components/BillingTemplatesTab.vue',
        'vue/src/views/billing/components/BillingRefundsTab.vue',
        'vue/src/views/billing/components/BillingLedgerTab.vue',
        'vue/src/views/admin/UserList.vue',
        'vue/src/views/admin/useUserListState.js',
        'vue/src/views/admin/userListFormatters.js',
        'vue/src/views/admin/components/UserTablePanel.vue',
        'vue/src/views/admin/components/UserFormDialogs.vue',
        'vue/src/views/admin/components/CoachAuditAndInviteDrawers.vue',
      ]

      for (const file of opt01Files) {
        const lineCount = countLines(file)
        expect(lineCount, `${file} (${lineCount} lines)`).toBeLessThanOrEqual(550)
      }
    })

    it('preserves WsBillingCenter component name and exposed activeTab & payChannel contract', async () => {
      expect(BillingCenter.name).toBe('WsBillingCenter')
      const wrapper = mount(BillingCenter, { attachTo: document.body })
      await flushPromises()

      expect(wrapper.vm.activeTab).toBe('orders')
      expect(wrapper.vm.payChannel).toBe('PC_PAGE')
      for (const fn of ['refreshActiveTab', 'loadOrders', 'loadPackages', 'loadTemplates', 'loadRefunds', 'loadLedger']) {
        expect(typeof wrapper.vm[fn], `WsBillingCenter.${fn}`).toBe('function')
      }

      wrapper.vm.activeTab = 'packages'
      wrapper.vm.payChannel = 'WAP_H5'
      await flushPromises()
      expect(wrapper.vm.activeTab).toBe('packages')
      expect(wrapper.vm.payChannel).toBe('WAP_H5')
      expect(billingApi.fetchPublicPackages).toHaveBeenCalled()
    })

    it('preserves WsUserList component name and all 37 exposed members', async () => {
      expect(UserList.name).toBe('WsUserList')
      userStore.isAdmin = true
      userStore.isStudent = false
      userStore.user = { id: 1, roleCode: 'ADMIN', schoolId: null }

      const wrapper = mount(UserList, { attachTo: document.body })
      await flushPromises()

      const requiredMembers = [
        'openCoach', 'openStudent', 'openStageDialog', 'saveStudentStage',
        'openCoachAuditDialog', 'submitCoachAudit', 'openInviteDrawer',
        'loadInviteCodes', 'createInviteCode', 'revokeInviteCode',
        'openStatusConfirm', 'confirmToggleStatus', 'saveCoach', 'saveStudent',
        'exportUsers', 'selectRole', 'togglePendingCoachesFilter',
        'selectCoachAuditStatus', 'handleSearch', 'resetFilters',
        'coachDlg', 'stuDlg', 'stageDlg', 'stageForm', 'coachAuditDlg',
        'coachAuditForm', 'inviteDrawerOpen', 'inviteCodes', 'statusConfirmOpen',
        'coachForm', 'stuForm', 'submitting', 'table', 'loading', 'loadError',
        'query', 'load',
      ]
      expect(requiredMembers.length).toBeGreaterThanOrEqual(31)
      for (const key of requiredMembers) {
        expect(wrapper.vm[key], `WsUserList.${key} must be defined`).not.toBeUndefined()
      }
    })

    it('contains zero echarts/zrender in frontend deps/source and zero hutool-all in backend pom.xml', () => {
      const pkg = JSON.parse(readFileSync(join(REPO_ROOT, 'vue/package.json'), 'utf8'))
      const allDeps = { ...(pkg.dependencies || {}), ...(pkg.devDependencies || {}) }
      expect(allDeps.echarts).toBeUndefined()
      expect(allDeps.zrender).toBeUndefined()

      const prodSourceFiles = listFilesRecursive(join(REPO_ROOT, 'vue/src'))
        .filter((f) => /\.(vue|js|ts)$/.test(f) && !/\.(test|spec)\.[jt]s$/.test(f))
      for (const file of prodSourceFiles) {
        const content = readFileSync(file, 'utf8')
        expect(content, `${file} imports echarts/zrender`).not.toMatch(/\bfrom\s+['"](echarts|zrender)/)
      }

      const pomXml = readFileSync(join(REPO_ROOT, 'springboot/pom.xml'), 'utf8')
      expect(pomXml).not.toContain('hutool-all')
      expect(pomXml).not.toContain('cn.hutool')
    })
  })

  describe('FEAT-01 Login.vue dual-tab safety & SMS countdown', () => {
    const loginStubs = {
      RouterLink: { props: ['to'], template: '<a><slot /></a>' },
      ElForm: { props: ['model', 'rules'], methods: { validate: () => Promise.resolve(true) }, template: '<form @submit.prevent="$emit(\'submit\', $event)"><slot /></form>' },
      ElFormItem: { template: '<div><slot /></div>' },
      ElInput: { props: ['modelValue', 'type'], emits: ['update:modelValue'], template: '<input :type="type || \'text\'" :value="modelValue" @input="$emit(\'update:modelValue\', $event.target.value)" />' },
      ElButton: { props: ['nativeType', 'loading'], template: '<button :type="nativeType || \'button\'"><slot /></button>' },
    }

    it('defaults to password login tab, enforces phone/captcha validation and 60s SMS countdown, and keeps autoRegister unchecked', async () => {
      vi.useFakeTimers()
      try {
        authApi.fetchCaptcha.mockResolvedValue({
          captchaId: 'sms-cap-1',
          svgDataUri: 'data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=',
        })
        smsApi.sendSmsCode.mockResolvedValue({ maskedPhone: '138****8000', cooldownSeconds: 60 })

        const wrapper = mount(Login, { global: { stubs: loginStubs } })
        await flushPromises()

        // Default tab MUST be password login
        expect(wrapper.get('[data-testid="login-tab-password"]').attributes('aria-selected')).toBe('true')
        expect(wrapper.get('[data-testid="login-tab-sms"]').attributes('aria-selected')).toBe('false')
        expect(wrapper.find('[data-testid="sms-login-form"]').exists()).toBe(false)

        // Switch to SMS tab
        await wrapper.get('[data-testid="login-tab-sms"]').trigger('click')
        await flushPromises()
        expect(wrapper.find('[data-testid="sms-login-form"]').exists()).toBe(true)
        expect(authApi.fetchCaptcha).toHaveBeenCalledTimes(1)
        expect(wrapper.get('[data-testid="sms-auto-register-checkbox"]').element.checked).toBe(false)

        // Reject invalid phone client-side
        await wrapper.get('[data-testid="sms-phone-input"]').setValue('12345')
        await wrapper.get('[data-testid="sms-send-code-btn"]').trigger('click')
        await flushPromises()
        expect(smsApi.sendSmsCode).not.toHaveBeenCalled()
        expect(wrapper.get('[data-testid="sms-login-error"]').text()).toContain('手机号')

        // Reject missing captcha client-side
        await wrapper.get('[data-testid="sms-phone-input"]').setValue('13800138000')
        await wrapper.get('[data-testid="sms-send-code-btn"]').trigger('click')
        await flushPromises()
        expect(smsApi.sendSmsCode).not.toHaveBeenCalled()
        expect(wrapper.get('[data-testid="sms-login-error"]').text()).toContain('图形验证码')

        // Valid phone + captcha -> triggers 60s countdown and disables button
        await wrapper.get('[data-testid="sms-captcha-input"]').setValue('ABCD')
        await wrapper.get('[data-testid="sms-send-code-btn"]').trigger('click')
        await flushPromises()

        expect(smsApi.sendSmsCode).toHaveBeenCalledWith({
          phone: '13800138000',
          bizType: 'LOGIN',
          captchaId: 'sms-cap-1',
          captchaCode: 'ABCD',
        })
        const sendBtn = wrapper.get('[data-testid="sms-send-code-btn"]')
        expect(sendBtn.attributes('disabled')).toBeDefined()
        expect(sendBtn.text()).toBe('60s 后重发')

        // Countdown ticks down and re-enables at 0
        vi.advanceTimersByTime(59000)
        await nextTick()
        expect(sendBtn.text()).toBe('1s 后重发')
        expect(sendBtn.attributes('disabled')).toBeDefined()

        vi.advanceTimersByTime(1000)
        await nextTick()
        expect(sendBtn.text()).toBe('获取验证码')
        expect(sendBtn.attributes('disabled')).toBeUndefined()

        // Submit rejects non-6-digit OTP
        await wrapper.get('[data-testid="sms-code-input"]').setValue('12')
        await wrapper.get('[data-testid="sms-login-form"]').trigger('submit')
        await flushPromises()
        expect(smsApi.loginBySms).not.toHaveBeenCalled()
        expect(wrapper.get('[data-testid="sms-login-error"]').text()).toContain('6 位数字')
      } finally {
        vi.useRealTimers()
      }
    })
  })

  describe('FEAT-02 OCR review warning, non-removable SVG watermark, and diff badges', () => {
    it('flags < 85% confidence fields for review while keeping >= 85% fields normal', async () => {
      storageApi.uploadOnboardingFile.mockResolvedValueOnce({
        fileId: 77,
        bindToken: 'bind-77',
        previewUrl: '/api/files/private/77?exp=1&sig=x',
      })
      ocrApi.recognizeOcr.mockResolvedValueOnce({
        taskId: 701,
        docType: 'ID_CARD_FRONT',
        provider: 'LOCAL_MOCK',
        degradedMock: true,
        avgConfidence: 84.9,
        hasLowConfidence: true,
        fields: {
          name: { label: '姓名', value: '张三', confidence: 85.0, needsReview: false },
          idCardNo: { label: '身份证号', value: '420100199501011234', confidence: 84.9, needsReview: true },
        },
      })

      const wrapper = mount(OcrRecognizeAction, {
        props: { docType: 'ID_CARD_FRONT', onboarding: true, testIdPrefix: 'idcard', uploadTestIdPrefix: 'idcard-up' },
      })
      const fileInput = wrapper.get('[data-testid="idcard-up-input"]')
      const file = new File([new Uint8Array([0x89, 0x50, 0x4e, 0x47])], 'id.png', { type: 'image/png' })
      Object.defineProperty(fileInput.element, 'files', { value: [file] })
      await fileInput.trigger('change')
      await flushPromises()

      await wrapper.get('[data-testid="idcard-ocr-btn"]').trigger('click')
      await flushPromises()

      expect(wrapper.find('[data-testid="idcard-ocr-review-name"]').exists()).toBe(false)
      expect(wrapper.get('[data-testid="idcard-ocr-review-idCardNo"]').text()).toBe('需人工复核')
      expect(wrapper.get('[data-testid="idcard-ocr-field-idCardNo"]').classes()).toContain('border-amber-400')
    })

    it('renders non-removable CSS/SVG watermark overlay and 一致 vs 存疑 badges in OcrAuditComparePanel', async () => {
      ocrApi.fetchOcrAuditCompare.mockResolvedValueOnce({
        targetType: 'COACH',
        targetId: 171,
        ocrTaskId: 801,
        avgConfidence: 91.5,
        extractedDiffFlag: 1,
        reviewerLabel: 'auditor_1',
        reviewedAt: '2027-01-02 15:00:00',
        images: [{ label: '教练证', fileId: 95, url: '/api/files/private/95?exp=9&sig=ok' }],
        items: [
          { fieldKey: 'coachName', label: '教练姓名', ocrValue: '李四', confidence: 95.0, needsReview: false, submittedValue: '李四', matched: true, statusLabel: '一致' },
          { fieldKey: 'licenseNo', label: '教练证号', ocrValue: 'JL-1001', confidence: 81.2, needsReview: true, submittedValue: 'JL-9999', matched: false, statusLabel: '存疑' },
        ],
      })

      const wrapper = mount(OcrAuditComparePanel, {
        props: { targetType: 'COACH', targetId: 171, active: true },
      })
      await flushPromises()

      const overlay = wrapper.get('[data-testid="ocr-watermark-overlay"]')
      expect(overlay.classes()).toContain('pointer-events-none')
      expect(overlay.classes()).toContain('select-none')
      expect(overlay.find('svg pattern text').text()).toContain('auditor_1')

      const img = wrapper.get('[data-testid="ocr-watermark-container"] img')
      expect(img.attributes('draggable')).toBe('false')
      expect(img.classes()).toContain('pointer-events-none')

      expect(wrapper.get('[data-testid="ocr-compare-status-coachName"]').text()).toBe('一致')
      expect(wrapper.get('[data-testid="ocr-compare-status-licenseNo"]').text()).toBe('存疑')
      expect(wrapper.get('[data-testid="ocr-compare-diff-summary"]').text()).toBe('存在存疑差异')
    })

    it('generates unique SVG pattern IDs across multiple images & lightbox and removes legacy unwatermarked duplicate thumbnails', async () => {
      ocrApi.fetchOcrAuditCompare.mockResolvedValueOnce({
        targetType: 'ENROLLMENT',
        targetId: 99,
        ocrTaskId: 901,
        avgConfidence: 93.0,
        extractedDiffFlag: 0,
        reviewerLabel: 'auditor_2',
        images: [
          { label: '身份证正面', fileId: 10, url: '/api/files/private/10?sig=a' },
          { label: '体检表', fileId: 11, url: '/api/files/private/11?sig=b' },
        ],
        items: [],
      })

      const wrapper = mount(OcrAuditComparePanel, {
        attachTo: document.body,
        props: { targetType: 'ENROLLMENT', targetId: 99, active: true },
      })
      await flushPromises()

      const patterns = wrapper.findAll('svg defs pattern')
      expect(patterns).toHaveLength(2)
      const ids = patterns.map((p) => p.attributes('id'))
      expect(new Set(ids).size).toBe(2)

      await wrapper.findAll('[data-testid="ocr-compare-zoom-btn"]')[0].trigger('click')
      await nextTick()
      const lightboxPattern = document.body.querySelector('[data-testid="ocr-compare-lightbox"] svg defs pattern')
      expect(lightboxPattern).toBeTruthy()
      expect(lightboxPattern.id).toMatch(/-zoom$/)
      expect(ids).not.toContain(lightboxPattern.id)

      const drawersSrc = readFileSync(join(REPO_ROOT, 'vue/src/views/admin/components/CoachAuditAndInviteDrawers.vue'), 'utf8')
      const schoolListSrc = readFileSync(join(REPO_ROOT, 'vue/src/views/admin/SchoolList.vue'), 'utf8')
      expect(drawersSrc).not.toContain('coach-audit-license-thumb')
      expect(schoolListSrc).not.toContain('school-audit-license-thumb')
      expect(drawersSrc).toContain('OcrAuditComparePanel')
      expect(schoolListSrc).toContain('OcrAuditComparePanel')
    })
  })

  describe('FEAT-03 PassRateGaugeCard cold-start/disclaimer & ExamInsuranceCard opt-in safety', () => {
    it('shows 数据积累中 and hides numeric gauge for < 3 samples, and always renders disclaimer on predictions', async () => {
      insuranceApi.fetchMyPrediction
        .mockResolvedValueOnce({
          studentId: 11,
          subject: 'SUBJECT1',
          subjectLabel: '科目一',
          coldStart: true,
          sampleCount: 2,
          requiredSampleCount: 3,
          predictedPassRate: null,
          confidenceLevel: 'INSUFFICIENT_DATA',
          dataCompleteness: 66,
          riskLevel: 'UNKNOWN',
          notice: '数据积累中，完成 3 次模拟考试后解锁预测',
          disclaimer: '预测结果基于历史学情数据计算，仅供参考，不构成官方考试通过承诺',
          factors: [],
          tips: ['再完成 1 次全真模考解锁预测'],
        })
        .mockResolvedValueOnce({
          studentId: 11,
          subject: 'SUBJECT2',
          subjectLabel: '科目二',
          coldStart: false,
          sampleCount: 4,
          requiredSampleCount: 3,
          predictedPassRate: 135,
          ciLow: 82,
          ciHigh: 98,
          confidenceLevel: 'HIGH',
          dataCompleteness: 95,
          riskLevel: 'LOW',
          disclaimer: '',
          factors: [],
          tips: [],
        })

      const wrapper = mount(PassRateGaugeCard, { props: { subject: 'SUBJECT1' } })
      await flushPromises()

      expect(wrapper.get('[data-testid="pass-rate-cold-start"]').text()).toContain('数据积累中')
      const coldSvg = wrapper.get('[data-testid="pass-rate-svg-gauge"]')
      expect(coldSvg.findAll('path')).toHaveLength(1)
      expect(coldSvg.text()).toContain('待解锁')
      expect(coldSvg.text()).not.toMatch(/\d+\.\d%/)
      expect(wrapper.get('[data-testid="pass-rate-disclaimer"]').text()).toContain('仅供参考，不构成官方考试通过承诺')
      assertSvgHasNoInvalidNumbers(coldSvg.element)

      // Switch to SUBJECT2: clamps >100% cleanly and falls back to DEFAULT_DISCLAIMER
      await wrapper.get('[data-testid="pass-rate-subject-SUBJECT2"]').trigger('click')
      await flushPromises()
      const warmSvg = wrapper.get('[data-testid="pass-rate-svg-gauge"]')
      expect(warmSvg.findAll('path')).toHaveLength(2)
      expect(warmSvg.text()).toContain('100.0%')
      assertSvgHasNoInvalidNumbers(warmSvg.element)
      expect(wrapper.get('[data-testid="pass-rate-disclaimer"]').text()).toContain('仅供参考，不构成官方考试通过承诺')
    })

    it('never pre-checks insurance checkbox initially or after subject change', async () => {
      insuranceApi.fetchMyInsurancePolicies.mockResolvedValue({ policies: [], claims: [] })
      insuranceApi.fetchInsuranceQuote.mockResolvedValue({
        subject: 'SUBJECT2',
        subjectLabel: '科目二',
        premiumYuan: 99,
        coverageYuan: 500,
        validDays: 180,
        waitingDays: 0,
        termsSummary: '自愿投保',
        disclaimer: '不默认勾选',
      })

      const wrapper = mount(ExamInsuranceCard, { props: { subject: 'SUBJECT2' } })
      await flushPromises()

      const checkbox = wrapper.get('[data-testid="insurance-agree-checkbox"]')
      expect(checkbox.element.checked).toBe(false)
      expect(wrapper.get('[data-testid="insurance-purchase-btn"]').attributes('disabled')).toBeDefined()

      await checkbox.setValue(true)
      expect(checkbox.element.checked).toBe(true)

      await wrapper.setProps({ subject: 'SUBJECT3' })
      await flushPromises()
      expect(wrapper.get('[data-testid="insurance-agree-checkbox"]').element.checked).toBe(false)
    })

    it('renders InsuranceAdminPanel pure SVG calibration chart cleanly without invalid SVG numbers', async () => {
      insuranceApi.fetchCalibrationStats.mockResolvedValueOnce({
        totalEvaluatedSamples: 5,
        overallBrierScore: 0.125,
        overallIntervalHitRate: 80.0,
        overallCalibrationBias: 0.5,
        subjects: [
          { subject: 'SUBJECT1', subjectLabel: '科目一', sampleCount: 5, brierScore: 0.125, avgPredictedRate: 86, actualPassRate: 85.5, calibrationBias: 0.5 },
        ],
      })
      insuranceApi.listInsuranceClaims.mockResolvedValueOnce([])

      const wrapper = mount(InsuranceAdminPanel)
      await flushPromises()

      const svgEl = wrapper.get('[data-testid="calibration-svg-chart"]').element
      assertSvgHasNoInvalidNumbers(svgEl)
      expect(countLines('vue/src/components/billing/InsuranceAdminPanel.vue')).toBeLessThanOrEqual(550)
    })
  })

  describe('FEAT-04 ConsentPromptDialog opt-in & routes.js navigation contract', () => {
    const dialogStubs = {
      RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' },
      Dialog: { props: ['open'], emits: ['update:open'], template: '<div v-if="open"><slot /></div>' },
      DialogContent: { template: '<div><slot /></div>' },
      DialogHeader: { template: '<div><slot /></div>' },
      DialogTitle: { template: '<h2><slot /></h2>' },
      DialogDescription: { template: '<p><slot /></p>' },
      DialogFooter: { template: '<div><slot /></div>' },
    }

    it('never pre-checks consent checkbox on 40301 open or re-open', async () => {
      complianceApi.getConsentStatus.mockResolvedValue({
        pendingRequired: true,
        pendingDocuments: [
          { docType: 'PRIVACY_POLICY', version: 'v2.0', title: '隐私政策', contentMd: '正文' },
        ],
        currentDocuments: [],
      })

      const wrapper = mount(ConsentPromptDialog, { global: { stubs: dialogStubs } })
      await flushPromises()

      window.dispatchEvent(new CustomEvent('ydt:compliance-consent-required', { detail: { code: 40301 } }))
      await flushPromises()

      const checkbox = wrapper.get('[data-testid="consent-agree-checkbox"]')
      expect(checkbox.element.checked).toBe(false)
      expect(wrapper.get('[data-testid="consent-submit-btn"]').attributes('disabled')).toBeDefined()

      // Check, close, and re-open -> must reset to false
      await checkbox.setValue(true)
      expect(checkbox.element.checked).toBe(true)
      wrapper.vm.open = false
      await nextTick()

      window.dispatchEvent(new CustomEvent('ydt:compliance-consent-required', { detail: { code: 40301 } }))
      await flushPromises()
      expect(wrapper.get('[data-testid="consent-agree-checkbox"]').element.checked).toBe(false)
    })

    it('registers /legal/privacy and /legal/terms before NotFound and preserves 4 contiguous appChildRoutes groups', () => {
      const privacyIdx = routes.findIndex((r) => r.path === '/legal/privacy')
      const termsIdx = routes.findIndex((r) => r.path === '/legal/terms')
      const notFoundIdx = routes.findIndex((r) => r.name === 'NotFound')

      expect(privacyIdx).toBeGreaterThan(-1)
      expect(termsIdx).toBeGreaterThan(-1)
      expect(notFoundIdx).toBeGreaterThan(-1)
      expect(privacyIdx).toBeLessThan(notFoundIdx)
      expect(termsIdx).toBeLessThan(notFoundIdx)
      expect(routes[privacyIdx].meta?.public).toBe(true)
      expect(routes[termsIdx].meta?.public).toBe(true)

      const seenGroups = []
      for (const route of appChildRoutes) {
        const group = route.meta?.group
        expect(group).toBeTruthy()
        if (seenGroups.length === 0 || seenGroups[seenGroups.length - 1] !== group) {
          seenGroups.push(group)
        }
      }
      expect(seenGroups).toEqual([
        '概览与智能',
        '教学与招生',
        '考试与题库',
        '平台与治理',
      ])
    })

    it('verifies ComplianceProfileTab authenticated blob download, UserProfileDialog unique phone-bind panel, and MainLayout deletion cooldown banner', () => {
      const complianceTabSrc = readFileSync(join(REPO_ROOT, 'vue/src/components/compliance/ComplianceProfileTab.vue'), 'utf8')
      expect(complianceTabSrc).toContain('compliance-export-download-btn')
      expect(complianceTabSrc).toContain("responseType: 'blob'")
      expect(complianceTabSrc).toContain('downloadBlob')

      const profileDlgSrc = readFileSync(join(REPO_ROOT, 'vue/src/components/workspace/UserProfileDialog.vue'), 'utf8')
      const matches = profileDlgSrc.match(/data-testid="profile-phone-bind-panel"/g) || []
      expect(matches).toHaveLength(1)

      const mainLayoutSrc = readFileSync(join(REPO_ROOT, 'vue/src/layout/MainLayout.vue'), 'utf8')
      expect(mainLayoutSrc).toContain('workspace-deletion-cooldown-banner')
      expect(mainLayoutSrc).toContain('workspace-deletion-cancel-btn')
      expect(mainLayoutSrc).toContain('getDeletionStatus')
    })
  })

  describe('OPT-03..06 Gateway, Observability & Ops Static Probes', () => {
    it('preserves all 4 security headers inside host-nginx.conf SSE location block (not shadowed by X-Accel-Buffering)', () => {
      const hostConf = readFileSync(join(REPO_ROOT, 'deploy/host-nginx.conf'), 'utf8')
      const requiredHeaders = [
        'add_header X-Content-Type-Options "nosniff" always;',
        'add_header X-Frame-Options "SAMEORIGIN" always;',
        'add_header Referrer-Policy "strict-origin-when-cross-origin" always;',
        'add_header Permissions-Policy "camera=(), geolocation=()" always;',
      ]

      const sseMatch = hostConf.match(/location\s+~\s+\S+\s*\{[\s\S]*?\n\s*\}/)
      expect(sseMatch).toBeTruthy()
      const sseBlock = sseMatch[0]
      expect(sseBlock).toContain('add_header X-Accel-Buffering no always;')
      for (const header of requiredHeaders) {
        expect(hostConf).toContain(header)
        expect(sseBlock, `host-nginx.conf SSE block missing ${header}`).toContain(header)
      }

      const tlsConf = readFileSync(join(REPO_ROOT, 'deploy/nginx-tls.conf.template'), 'utf8')
      expect(tlsConf).toMatch(/ssl_protocols\s+[^;]*TLSv1\.2\s+TLSv1\.3\s*;/)
      expect(tlsConf).toContain('return 301 https://$host$request_uri;')
      expect(tlsConf).toContain('Strict-Transport-Security')
      expect(tlsConf).toContain('Content-Security-Policy')
      expect(tlsConf).toContain('zone=auth_strict')
      expect(tlsConf).toContain('zone=payment_notify')

      const filesBlockMatch = tlsConf.match(/location \/api\/files\/\s*\{[\s\S]*?\n\s*\}/)
      expect(filesBlockMatch).toBeTruthy()
      expect(filesBlockMatch[0]).toContain('Content-Security-Policy')
      expect(filesBlockMatch[0]).toContain('Strict-Transport-Security')
    })

    it('aligns alerts.yml and prometheus.yml with real backend Micrometer metrics and /api/actuator/prometheus', () => {
      const alertsYml = readFileSync(join(REPO_ROOT, 'deploy/observability/alerts.yml'), 'utf8')
      const promYml = readFileSync(join(REPO_ROOT, 'deploy/observability/prometheus.yml'), 'utf8')

      const expectedAlertMetrics = [
        'ydt_api_responses_total',
        'ydt_agent_degraded_ratio',
        'ydt_payment_reconcile_failures_total',
        'hikaricp_connections_',
        'ydt_finops_daily_budget_ratio',
      ]
      for (const metric of expectedAlertMetrics) {
        expect(alertsYml, `alerts.yml missing ${metric}`).toContain(metric)
      }

      expect(promYml).toContain('metrics_path: /api/actuator/prometheus')
      expect(promYml).toContain('/etc/prometheus/alerts.yml')

      // Cross-check Java Micrometer meter definitions match Prometheus exported names
      const apiFilterJava = readFileSync(
        join(REPO_ROOT, 'springboot/src/main/java/com/jiakao/ydt/observability/ApiEnvelopeMetricsFilter.java'),
        'utf8',
      )
      const aiMetricsJava = readFileSync(
        join(REPO_ROOT, 'springboot/src/main/java/com/jiakao/ydt/observability/AiObservabilityMetrics.java'),
        'utf8',
      )
      const reconcileJava = readFileSync(
        join(REPO_ROOT, 'springboot/src/main/java/com/jiakao/ydt/billing/service/PaymentReconcileService.java'),
        'utf8',
      )
      const finopsJava = readFileSync(
        join(REPO_ROOT, 'springboot/src/main/java/com/jiakao/ydt/finops/service/FinopsBudgetGuard.java'),
        'utf8',
      )

      expect(apiFilterJava).toContain('"ydt.api.responses"')
      expect(apiFilterJava).toContain('"SERVER_ERROR"')
      expect(aiMetricsJava).toContain('"ydt.agent.degraded.ratio"')
      expect(reconcileJava).toContain('"ydt.payment.reconcile.failures"')
      expect(finopsJava).toContain('"ydt.finops.daily.budget.ratio"')
    })

    it('verifies CI workflow jobs, Compose prod Redis isolation, and ops backup/restore scripts', () => {
      const ciYml = readFileSync(join(REPO_ROOT, '.github/workflows/ci.yml'), 'utf8')
      for (const job of ['backend-test:', 'frontend-test-build:', 'migration-hygiene:', 'mysql-flyway-it:', 'playwright-smoke:', 'security-scan:']) {
        expect(ciYml).toContain(job)
      }
      expect(ciYml).toContain('kill -0 "${backend_pid}"')

      const prodCompose = readFileSync(join(REPO_ROOT, 'deploy/docker-compose.prod.yml'), 'utf8')
      expect(prodCompose).toContain('allkeys-lru')
      expect(prodCompose).toContain('redis-state:')
      expect(prodCompose).toContain('noeviction')
      expect(prodCompose).toContain('-XX:+UseG1GC')
      expect(prodCompose).toContain('OBJECT_STORAGE_PROVIDER')

      const backupSh = readFileSync(join(REPO_ROOT, 'scripts/ops/mysql-backup.sh'), 'utf8')
      const restoreSh = readFileSync(join(REPO_ROOT, 'scripts/ops/mysql-restore-drill.sh'), 'utf8')
      expect(backupSh).toContain('--single-transaction')
      expect(backupSh).toContain('-aes-256-cbc')
      expect(backupSh).toContain('aws_endpoint_args')
      expect(backupSh).not.toContain('${S3_ENDPOINT:+--endpoint-url')
      expect(restoreSh).toContain('flyway_schema_history')
      expect(restoreSh).toContain('sha256sum')
    })
  })
})

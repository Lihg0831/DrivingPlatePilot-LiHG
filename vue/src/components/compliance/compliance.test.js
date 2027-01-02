import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import ConsentPromptDialog from './ConsentPromptDialog.vue'
import ComplianceProfileTab from './ComplianceProfileTab.vue'
import LegalDocumentsTab from './LegalDocumentsTab.vue'
import LegalDocumentPage from '@/views/legal/LegalDocumentPage.vue'

const complianceApi = vi.hoisted(() => ({
  getCurrentLegalDocuments: vi.fn(),
  getSiteInfo: vi.fn(),
  getConsentStatus: vi.fn(),
  getConsentLogs: vi.fn(),
  submitConsent: vi.fn(),
  createDataExport: vi.fn(),
  getLatestDataExport: vi.fn(),
  sendDeletionCode: vi.fn(),
  requestAccountDeletion: vi.fn(),
  cancelAccountDeletion: vi.fn(),
  getDeletionStatus: vi.fn(),
  listAdminLegalDocuments: vi.fn(),
  publishLegalDocument: vi.fn(),
}))

const userStore = vi.hoisted(() => ({
  token: 'test-jwt',
  user: { id: 12, username: 'stu12', roleCode: 'STUDENT' },
}))

const routeState = vi.hoisted(() => ({ path: '/legal/privacy' }))
const routerReplace = vi.hoisted(() => vi.fn())
const messageMock = vi.hoisted(() => ({
  success: vi.fn(),
  error: vi.fn(),
  warning: vi.fn(),
}))

const requestMock = vi.hoisted(() => ({
  get: vi.fn(),
}))

const downloadMock = vi.hoisted(() => ({
  downloadBlob: vi.fn(),
}))

vi.mock('@/api/compliance', () => complianceApi)
vi.mock('@/api/request', () => ({ default: requestMock }))
vi.mock('@/utils/download', () => downloadMock)
vi.mock('@/stores/user', () => ({ useUserStore: () => userStore }))
vi.mock('vue-router', () => ({
  useRoute: () => routeState,
  useRouter: () => ({ replace: routerReplace }),
}))
vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: messageMock,
}))

const dialogStubs = {
  RouterLink: {
    props: ['to'],
    template: '<a :href="to"><slot /></a>',
  },
  Dialog: {
    props: ['open'],
    emits: ['update:open'],
    template: '<div v-if="open" data-stub-dialog><slot /></div>',
  },
  DialogContent: { template: '<div><slot /></div>' },
  DialogHeader: { template: '<div><slot /></div>' },
  DialogTitle: { template: '<h2><slot /></h2>' },
  DialogDescription: { template: '<p><slot /></p>' },
  DialogFooter: { template: '<div><slot /></div>' },
}

afterEach(() => {
  document.body.innerHTML = ''
})
enableAutoUnmount(afterEach)

describe('PIPL Compliance Center Frontend (FEAT-04)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    userStore.token = 'test-jwt'
    userStore.user = { id: 12, username: 'stu12', roleCode: 'STUDENT' }
    routeState.path = '/legal/privacy'

    complianceApi.getConsentStatus.mockResolvedValue({
      gateEnforced: true,
      seededInDb: true,
      pendingRequired: true,
      pendingDocuments: [
        {
          docType: 'PRIVACY_POLICY',
          version: 'v2.0',
          title: '驾考直通车隐私政策',
          contentMd: '包含高德地图、支付宝、短信、OCR、考试险第三方共享说明。',
          isMajor: true,
          isCurrent: true,
        },
      ],
      currentDocuments: [],
      recentLogs: [],
    })
    complianceApi.submitConsent.mockResolvedValue({ pendingRequired: false, recentLogs: [] })
    complianceApi.getCurrentLegalDocuments.mockResolvedValue([
      {
        docType: 'PRIVACY_POLICY',
        version: 'v1.0',
        title: '驾考直通车隐私政策',
        contentMd: '隐私政策内容',
        isMajor: true,
        isCurrent: true,
        builtInFallback: true,
      },
      {
        docType: 'TERMS_OF_SERVICE',
        version: 'v1.0',
        title: '驾考直通车用户服务协议',
        contentMd: '用户服务协议内容',
        isMajor: true,
        isCurrent: true,
        builtInFallback: true,
      },
    ])
  })

  it('ConsentPromptDialog opens on 40301 event with checkbox UNCHECKED and submits only after explicit check', async () => {
    const wrapper = mount(ConsentPromptDialog, { global: { stubs: dialogStubs } })
    await flushPromises()
    expect(wrapper.find('[data-testid="consent-agree-checkbox"]').exists()).toBe(false)

    window.dispatchEvent(new CustomEvent('ydt:compliance-consent-required', {
      detail: { code: 40301, message: '请先阅读并同意最新隐私政策与服务协议' },
    }))
    await flushPromises()

    const checkbox = wrapper.get('[data-testid="consent-agree-checkbox"]')
    const submitBtn = wrapper.get('[data-testid="consent-submit-btn"]')
    expect(checkbox.element.checked).toBe(false)
    expect(submitBtn.attributes('disabled')).toBeDefined()

    await checkbox.setValue(true)
    await flushPromises()
    expect(submitBtn.attributes('disabled')).toBeUndefined()

    await submitBtn.trigger('click')
    await flushPromises()

    expect(complianceApi.submitConsent).toHaveBeenCalledWith([
      { docType: 'PRIVACY_POLICY', version: 'v2.0', action: 'ACCEPT' },
    ])
  })

  it('LegalDocumentPage loads current documents and switches between privacy and terms', async () => {
    const wrapper = mount(LegalDocumentPage, {
      global: {
        stubs: {
          BrandMark: true,
          RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' },
        },
      },
    })
    await flushPromises()

    expect(complianceApi.getCurrentLegalDocuments).toHaveBeenCalledOnce()
    expect(wrapper.text()).toContain('驾考直通车隐私政策')
    expect(wrapper.text()).toContain('隐私政策内容')

    await wrapper.get('[data-testid="legal-tab-TERMS_OF_SERVICE"]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('用户服务协议内容')
    expect(routerReplace).toHaveBeenCalledWith('/legal/terms')
  })

  it('ComplianceProfileTab exports masked ZIP, requests deletion, and cancels cooldown', async () => {
    complianceApi.getLatestDataExport.mockResolvedValue(null)
    complianceApi.createDataExport.mockResolvedValue({
      id: 71,
      status: 'READY',
      mediaFileId: 9001,
      downloadUrl: '/api/files/private/9001?exp=1800000000&sig=abc',
      expiresAt: '2027-01-03 10:00:00',
    })
    complianceApi.getDeletionStatus.mockResolvedValue({
      status: 'NONE',
      phoneBound: true,
      emailBound: false,
      maskedPhone: '138****0001',
    })
    complianceApi.sendDeletionCode.mockResolvedValue({
      channel: 'SMS_OTP',
      maskedTarget: '138****0001',
      cooldownSeconds: 60,
    })
    complianceApi.requestAccountDeletion.mockResolvedValue({
      status: 'PENDING_COOLDOWN',
      requestId: 88,
      cooldownUntil: '2027-01-09 10:00:00',
      phoneBound: true,
      emailBound: false,
      maskedPhone: '138****0001',
      canCancel: true,
    })
    complianceApi.cancelAccountDeletion.mockResolvedValue({
      status: 'CANCELLED',
      requestId: 88,
      phoneBound: true,
      emailBound: false,
      maskedPhone: '138****0001',
      canCancel: false,
    })

    const wrapper = mount(ComplianceProfileTab, {
      global: {
        stubs: {
          RouterLink: { props: ['to'], template: '<a :href="to"><slot /></a>' },
        },
      },
    })
    await flushPromises()

    await wrapper.get('[data-testid="compliance-export-btn"]').trigger('click')
    await flushPromises()
    expect(complianceApi.createDataExport).toHaveBeenCalledOnce()
    const downloadBtn = wrapper.get('[data-testid="compliance-export-download-btn"]')
    const fakeBlob = new Blob(['PK\x03\x04'], { type: 'application/zip' })
    requestMock.get.mockResolvedValueOnce(fakeBlob)
    await downloadBtn.trigger('click')
    await flushPromises()
    expect(requestMock.get).toHaveBeenCalledWith(
      '/files/private/9001?exp=1800000000&sig=abc',
      { responseType: 'blob' },
    )
    expect(downloadMock.downloadBlob).toHaveBeenCalledWith(fakeBlob, 'ydt-personal-data-71.zip')

    await wrapper.get('[data-testid="deletion-send-code-btn"]').trigger('click')
    await flushPromises()
    expect(complianceApi.sendDeletionCode).toHaveBeenCalledWith('SMS_OTP')

    await wrapper.get('[data-testid="deletion-code-input"]').setValue('123456')
    await wrapper.get('[data-testid="deletion-submit-btn"]').trigger('submit')
    await flushPromises()
    expect(complianceApi.requestAccountDeletion).toHaveBeenCalledWith({
      channel: 'SMS_OTP',
      code: '123456',
      reason: undefined,
    })
    expect(wrapper.find('[data-testid="deletion-cooldown-banner"]').exists()).toBe(true)

    await wrapper.get('[data-testid="deletion-cancel-btn"]').trigger('click')
    await flushPromises()
    expect(complianceApi.cancelAccountDeletion).toHaveBeenCalledOnce()
    expect(wrapper.find('[data-testid="deletion-cooldown-banner"]').exists()).toBe(false)
  })

  it('LegalDocumentsTab lists and publishes legal document versions', async () => {
    complianceApi.listAdminLegalDocuments.mockResolvedValue([])
    complianceApi.publishLegalDocument.mockResolvedValue({ id: 5, version: 'v2.0' })

    const wrapper = mount(LegalDocumentsTab, { global: { stubs: dialogStubs } })
    await flushPromises()
    expect(complianceApi.listAdminLegalDocuments).toHaveBeenCalledOnce()

    await wrapper.get('[data-testid="legal-open-publish-btn"]').trigger('click')
    await flushPromises()

    await wrapper.get('[data-testid="legal-pub-version"]').setValue('v2.0')
    await wrapper.get('[data-testid="legal-pub-title"]').setValue('隐私政策 v2.0')
    await wrapper.get('[data-testid="legal-pub-content"]').setValue('新版隐私条款正文')
    await wrapper.get('[data-testid="legal-pub-submit"]').trigger('click')
    await flushPromises()

    expect(complianceApi.publishLegalDocument).toHaveBeenCalledWith({
      docType: 'PRIVACY_POLICY',
      version: 'v2.0',
      title: '隐私政策 v2.0',
      contentMd: '新版隐私条款正文',
      isMajor: true,
      isCurrent: true,
    })
  })
})

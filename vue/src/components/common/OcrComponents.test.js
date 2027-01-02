import { createPinia, setActivePinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import OcrRecognizeAction from './OcrRecognizeAction.vue'
import OcrAuditComparePanel from './OcrAuditComparePanel.vue'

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

vi.mock('@/api/ocr', () => ocrApi)
vi.mock('@/api/storage', () => storageApi)

describe('FEAT-02 OCR frontend components', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    setActivePinia(createPinia())
  })

  it('OcrRecognizeAction triggers recognition, highlights < 85% fields in amber, and emits @recognized without auto-submitting', async () => {
    storageApi.uploadOnboardingFile.mockResolvedValueOnce({
      fileId: 88,
      bindToken: 'bind-tok-88',
      previewUrl: '/api/files/private/88?exp=1&sig=x',
    })
    ocrApi.recognizeOcr.mockResolvedValueOnce({
      taskId: 501,
      docType: 'BUSINESS_LICENSE',
      provider: 'LOCAL_MOCK',
      degradedMock: true,
      avgConfidence: 87.9,
      hasLowConfidence: true,
      fields: {
        companyName: { label: '驾校全称', value: '启航驾校有限公司', confidence: 96.2, needsReview: false },
        creditCode: { label: '统一社会信用代码', value: '91420100MA4K998877', confidence: 79.6, needsReview: true },
      },
    })

    const wrapper = mount(OcrRecognizeAction, {
      props: {
        docType: 'BUSINESS_LICENSE',
        onboarding: true,
        testIdPrefix: 'school-license',
        uploadTestIdPrefix: 'school-license-upload',
      },
    })

    const ocrBtn = wrapper.get('[data-testid="school-license-ocr-btn"]')
    expect(ocrBtn.attributes('disabled')).toBeDefined()

    const fileInput = wrapper.get('[data-testid="school-license-upload-input"]')
    const mockFile = new File([new Uint8Array([0x89, 0x50, 0x4e, 0x47])], 'blur_license.png', { type: 'image/png' })
    Object.defineProperty(fileInput.element, 'files', { value: [mockFile] })
    await fileInput.trigger('change')
    await flushPromises()

    expect(storageApi.uploadOnboardingFile).toHaveBeenCalledTimes(1)
    expect(ocrBtn.attributes('disabled')).toBeUndefined()

    await ocrBtn.trigger('click')
    await flushPromises()

    expect(ocrApi.recognizeOcr).toHaveBeenCalledWith({
      docType: 'BUSINESS_LICENSE',
      mediaFileId: 88,
      onboardingBindToken: 'bind-tok-88',
    })
    expect(wrapper.get('[data-testid="school-license-ocr-review-banner"]').text()).toContain('85%')
    expect(wrapper.get('[data-testid="school-license-ocr-review-creditCode"]').text()).toBe('需人工复核')
    expect(wrapper.get('[data-testid="school-license-ocr-field-creditCode"]').classes()).toContain('border-amber-400')
    expect(wrapper.emitted('recognized')?.[0]?.[0]?.taskId).toBe(501)
  })

  it('OcrAuditComparePanel renders non-removable diagonal SVG watermark and consistent vs doubt badges', async () => {
    ocrApi.fetchOcrAuditCompare.mockResolvedValueOnce({
      targetType: 'SCHOOL',
      targetId: 31,
      ocrTaskId: 501,
      docType: 'BUSINESS_LICENSE',
      provider: 'LOCAL_MOCK',
      avgConfidence: 92.4,
      extractedDiffFlag: 1,
      reviewerLabel: 'admin_reviewer',
      reviewedAt: '2027-01-02 12:30:00',
      images: [
        { label: '营业执照', fileId: 88, url: '/api/files/private/88?exp=9&sig=ok' },
      ],
      items: [
        {
          fieldKey: 'companyName',
          label: '驾校全称',
          ocrValue: '武汉启航驾校',
          confidence: 96.2,
          needsReview: false,
          submittedValue: '武汉新航驾校',
          matched: false,
          statusLabel: '存疑',
        },
        {
          fieldKey: 'creditCode',
          label: '统一社会信用代码',
          ocrValue: '91420100MA4K998877',
          confidence: 97.1,
          needsReview: false,
          submittedValue: '91420100MA4K998877',
          matched: true,
          statusLabel: '一致',
        },
      ],
    })

    const wrapper = mount(OcrAuditComparePanel, {
      props: {
        targetType: 'SCHOOL',
        targetId: 31,
        active: true,
      },
    })
    await flushPromises()

    expect(ocrApi.fetchOcrAuditCompare).toHaveBeenCalledWith('SCHOOL', 31, expect.any(Object))
    const watermark = wrapper.get('[data-testid="ocr-watermark-overlay"]')
    expect(watermark.classes()).toContain('pointer-events-none')
    expect(watermark.classes()).toContain('select-none')
    expect(watermark.text()).toContain('admin_reviewer')
    expect(watermark.text()).toContain('2027-01-02 12:30:00')

    expect(wrapper.get('[data-testid="ocr-compare-diff-summary"]').text()).toBe('存在存疑差异')
    expect(wrapper.get('[data-testid="ocr-compare-status-companyName"]').text()).toBe('存疑')
    expect(wrapper.get('[data-testid="ocr-compare-status-creditCode"]').text()).toBe('一致')
  })

  it('OcrAuditComparePanel assigns unique SVG pattern IDs when rendering multiple images (ENROLLMENT)', async () => {
    ocrApi.fetchOcrAuditCompare.mockResolvedValueOnce({
      targetType: 'ENROLLMENT',
      targetId: 77,
      ocrTaskId: 602,
      docType: 'ID_CARD_FRONT',
      provider: 'LOCAL_MOCK',
      avgConfidence: 95.0,
      extractedDiffFlag: 0,
      reviewerLabel: 'school_admin',
      reviewedAt: '2027-01-02 14:00:00',
      images: [
        { label: '身份证正面', fileId: 101, url: '/api/files/private/101?exp=9&sig=a' },
        { label: '体检证明', fileId: 102, url: '/api/files/private/102?exp=9&sig=b' },
      ],
      items: [],
    })

    const wrapper = mount(OcrAuditComparePanel, {
      props: {
        targetType: 'ENROLLMENT',
        targetId: 77,
        active: true,
      },
    })
    await flushPromises()

    const patterns = wrapper.findAll('pattern')
    expect(patterns).toHaveLength(2)
    const ids = patterns.map((p) => p.attributes('id'))
    expect(ids[0]).toBeTruthy()
    expect(ids[1]).toBeTruthy()
    expect(new Set(ids).size).toBe(2)
  })

  it('RegisterSchool auto-fills companyName and licenseNo from OCR without auto-submitting and sends ocrTaskId on submit', async () => {
    const authModule = await import('@/api/auth')
    const regSpy = vi.spyOn(authModule, 'registerSchool').mockResolvedValueOnce({
      pendingReview: true,
      message: '待审核',
    })
    storageApi.uploadOnboardingFile.mockResolvedValueOnce({
      fileId: 91,
      bindToken: 'tok-91',
      previewUrl: '/api/files/private/91?exp=1&sig=y',
    })
    ocrApi.recognizeOcr.mockResolvedValueOnce({
      taskId: 601,
      docType: 'BUSINESS_LICENSE',
      provider: 'LOCAL_MOCK',
      degradedMock: true,
      avgConfidence: 96.0,
      hasLowConfidence: false,
      fields: {
        companyName: { label: '驾校全称', value: '武汉启航机动车驾驶员培训有限公司', confidence: 96.2, needsReview: false },
        creditCode: { label: '统一社会信用代码', value: '91420100MA4K998877', confidence: 97.1, needsReview: false },
      },
    })

    const RegisterSchool = (await import('@/views/RegisterSchool.vue')).default
    const wrapper = mount(RegisterSchool, {
      global: {
        stubs: {
          RouterLink: { props: ['to'], template: '<a><slot /></a>' },
          AuthSplitLayout: { template: '<div><slot /><slot name="footer" /></div>' },
          ElForm: {
            props: ['model', 'rules'],
            methods: { validate: () => Promise.resolve(true) },
            template: '<form @submit.prevent="$emit(\'submit\', $event)"><slot /></form>',
          },
          ElFormItem: { template: '<div><slot /></div>' },
          ElInput: {
            props: ['modelValue', 'placeholder'],
            emits: ['update:modelValue'],
            template: '<input :value="modelValue" @input="$emit(\'update:modelValue\', $event.target.value)" />',
          },
          ElButton: {
            props: ['nativeType', 'loading'],
            template: '<button :type="nativeType || \'button\'"><slot /></button>',
          },
        },
      },
    })

    const fileInput = wrapper.get('[data-testid="school-license-upload-input"]')
    const mockFile = new File([new Uint8Array([0x89, 0x50, 0x4e, 0x47])], 'lic.png', { type: 'image/png' })
    Object.defineProperty(fileInput.element, 'files', { value: [mockFile] })
    await fileInput.trigger('change')
    await flushPromises()

    await wrapper.get('[data-testid="school-license-ocr-btn"]').trigger('click')
    await flushPromises()

    // Human-in-the-loop: NOT auto-submitted, form fields auto-filled
    expect(regSpy).not.toHaveBeenCalled()
    expect(wrapper.get('[data-testid="school-register-licenseNo"]').element.value).toBe('91420100MA4K998877')

    const inputs = wrapper.findAll('input')
    await inputs[0].setValue('武汉市')
    await inputs[1].setValue('启航驾校')
    await inputs[6].setValue('qihang_admin')
    await inputs[7].setValue('pass1234')

    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(regSpy).toHaveBeenCalledWith(expect.objectContaining({
      city: '武汉市',
      shortName: '启航驾校',
      name: '武汉启航机动车驾驶员培训有限公司',
      licenseNo: '91420100MA4K998877',
      licenseAttachmentFileId: 91,
      licenseAttachmentBindToken: 'tok-91',
      ocrTaskId: 601,
    }))
    regSpy.mockRestore()
  })
})

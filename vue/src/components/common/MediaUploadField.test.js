import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import MediaUploadField from './MediaUploadField.vue'

const storageApi = vi.hoisted(() => ({
  uploadMediaFile: vi.fn(),
  uploadOnboardingFile: vi.fn(),
}))

vi.mock('@/api/storage', () => storageApi)

enableAutoUnmount(afterEach)

function dispatchFile(inputWrapper, file) {
  Object.defineProperty(inputWrapper.element, 'files', {
    value: [file],
    configurable: true,
  })
  return inputWrapper.trigger('change')
}

describe('MediaUploadField.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('validates file size and rejects SVG locally without calling upload API', async () => {
    const wrapper = mount(MediaUploadField, {
      props: { scope: 'AVATAR', maxSizeMb: 2 },
    })

    const svgFile = new File(['<svg><script>alert(1)</script></svg>'], 'evil.svg', { type: 'image/svg+xml' })
    await dispatchFile(wrapper.get('[data-testid="media-upload-input"]'), svgFile)
    await flushPromises()
    expect(storageApi.uploadMediaFile).not.toHaveBeenCalled()
    expect(wrapper.get('[data-testid="media-upload-error"]').text()).toContain('不支持')

    const bigFile = new File([new Uint8Array(3 * 1024 * 1024)], 'big.png', { type: 'image/png' })
    await dispatchFile(wrapper.get('[data-testid="media-upload-input"]'), bigFile)
    await flushPromises()
    expect(storageApi.uploadMediaFile).not.toHaveBeenCalled()
    expect(wrapper.get('[data-testid="media-upload-error"]').text()).toContain('2 MB')
  })

  it('uploads via uploadMediaFile, renders preview thumbnail, and clears cleanly', async () => {
    storageApi.uploadMediaFile.mockResolvedValueOnce({
      fileId: 101,
      scope: 'QUESTION_IMAGE',
      visibility: 'PUBLIC',
      url: '/api/files/public/101',
      previewUrl: '/api/files/public/101',
      mimeType: 'image/png',
      sizeBytes: 1024,
    })

    const wrapper = mount(MediaUploadField, {
      props: { scope: 'QUESTION_IMAGE', maxSizeMb: 5 },
    })

    const pngFile = new File([new Uint8Array([0x89, 0x50, 0x4e, 0x47])], 'q1.png', { type: 'image/png' })
    await dispatchFile(wrapper.get('[data-testid="media-upload-input"]'), pngFile)
    await flushPromises()

    expect(storageApi.uploadMediaFile).toHaveBeenCalledWith(pngFile, 'QUESTION_IMAGE')
    expect(wrapper.emitted('update:modelValue')?.[0]).toEqual(['/api/files/public/101'])
    expect(wrapper.emitted('uploaded')?.[0]?.[0]?.fileId).toBe(101)
    const img = wrapper.get('[data-testid="media-upload-preview"]')
    expect(img.attributes('src')).toBe('/api/files/public/101')

    await wrapper.get('[data-testid="media-upload-clear"]').trigger('click')
    expect(wrapper.emitted('update:modelValue')?.[1]).toEqual([''])
    expect(wrapper.emitted('cleared')).toHaveLength(1)
    expect(wrapper.find('[data-testid="media-upload-preview"]').exists()).toBe(false)
  })

  it('uses uploadOnboardingFile in onboarding mode and emits fileId + bindToken', async () => {
    storageApi.uploadOnboardingFile.mockResolvedValueOnce({
      fileId: 509,
      scope: 'QUALIFICATION_DOC',
      visibility: 'PRIVATE',
      url: '/api/files/private/509?exp=9&sig=s',
      previewUrl: '/api/files/private/509?exp=9&sig=s',
      mimeType: 'image/jpeg',
      sizeBytes: 2048,
      bindToken: 'hmac-bind-tok-509',
    })

    const wrapper = mount(MediaUploadField, {
      props: {
        onboarding: true,
        valueMode: 'fileId',
        maxSizeMb: 5,
        testIdPrefix: 'qual-upload',
      },
    })

    const jpgFile = new File([new Uint8Array([0xff, 0xd8, 0xff, 0xe0])], 'license.jpg', { type: 'image/jpeg' })
    await dispatchFile(wrapper.get('[data-testid="qual-upload-input"]'), jpgFile)
    await flushPromises()

    expect(storageApi.uploadOnboardingFile).toHaveBeenCalledWith(jpgFile)
    expect(storageApi.uploadMediaFile).not.toHaveBeenCalled()
    expect(wrapper.emitted('update:modelValue')?.[0]).toEqual([509])
    expect(wrapper.emitted('uploaded')?.[0]?.[0]).toMatchObject({
      fileId: 509,
      bindToken: 'hmac-bind-tok-509',
    })
    expect(wrapper.get('[data-testid="qual-upload-preview"]').attributes('src'))
      .toBe('/api/files/private/509?exp=9&sig=s')
  })
})

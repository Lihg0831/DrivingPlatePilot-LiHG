import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import ChatComposer from './ChatComposer.vue'
import ChatMessageStream from './ChatMessageStream.vue'

const storageApi = vi.hoisted(() => ({
  uploadMediaFile: vi.fn(),
}))

const elMessage = vi.hoisted(() => ({
  success: vi.fn(),
  warning: vi.fn(),
  error: vi.fn(),
  info: vi.fn(),
}))

vi.mock('@/api/storage', () => storageApi)
vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: elMessage,
}))

enableAutoUnmount(afterEach)

function dispatchFile(inputWrapper, file) {
  Object.defineProperty(inputWrapper.element, 'files', {
    value: [file],
    configurable: true,
  })
  return inputWrapper.trigger('change')
}

describe('IM Rich Media (ChatComposer & ChatMessageStream)', () => {
  const originalMediaRecorder = globalThis.MediaRecorder

  beforeEach(() => {
    vi.clearAllMocks()
    document.body.innerHTML = ''
  })

  afterEach(() => {
    if (originalMediaRecorder === undefined) {
      delete globalThis.MediaRecorder
    } else {
      globalThis.MediaRecorder = originalMediaRecorder
    }
  })

  it('ChatComposer shows image upload for all, hides voice for guest, uploads image & fallback audio file', async () => {
    delete globalThis.MediaRecorder

    const guestWrapper = mount(ChatComposer, {
      props: { conversationId: 100, isGuest: true, userRole: 'GUEST' },
    })
    expect(guestWrapper.find('[data-testid="composer-image-btn"]').exists()).toBe(true)
    expect(guestWrapper.find('[data-testid="composer-voice-btn"]').exists()).toBe(false)

    // Guest image > 3MB rejected locally
    const guestTooBig = new File([new Uint8Array(4 * 1024 * 1024)], 'huge.jpg', { type: 'image/jpeg' })
    await dispatchFile(guestWrapper.get('[data-testid="composer-image-input"]'), guestTooBig)
    await flushPromises()
    expect(storageApi.uploadMediaFile).not.toHaveBeenCalled()
    expect(elMessage.warning).toHaveBeenCalled()

    // Logged-in user: image upload + fallback audio upload when MediaRecorder absent
    storageApi.uploadMediaFile
      .mockResolvedValueOnce({
        fileId: 801,
        mimeType: 'image/png',
        sizeBytes: 4096,
        width: 640,
        height: 480,
      })
      .mockResolvedValueOnce({
        fileId: 802,
        mimeType: 'audio/mpeg',
        sizeBytes: 32000,
        durationSec: 8,
      })

    const userWrapper = mount(ChatComposer, {
      props: { conversationId: 100, isGuest: false, userRole: 'STUDENT' },
    })
    expect(userWrapper.find('[data-testid="composer-image-btn"]').exists()).toBe(true)
    expect(userWrapper.find('[data-testid="composer-voice-btn"]').exists()).toBe(true)

    const imgFile = new File([new Uint8Array([0x89, 0x50, 0x4e, 0x47])], 'shot.png', { type: 'image/png' })
    await dispatchFile(userWrapper.get('[data-testid="composer-image-input"]'), imgFile)
    await flushPromises()
    expect(storageApi.uploadMediaFile).toHaveBeenNthCalledWith(1, imgFile, 'CHAT_MEDIA')
    expect(userWrapper.emitted('send-image')?.[0]?.[0]).toMatchObject({ fileId: 801, mimeType: 'image/png' })

    const audioFile = new File([new Uint8Array(32000)], 'voice.mp3', { type: 'audio/mpeg' })
    await dispatchFile(userWrapper.get('[data-testid="composer-audio-file-input"]'), audioFile)
    await flushPromises()
    expect(storageApi.uploadMediaFile).toHaveBeenNthCalledWith(
      2,
      audioFile,
      'CHAT_MEDIA',
      expect.objectContaining({ durationSec: expect.any(Number) }),
    )
    expect(userWrapper.emitted('send-audio')?.[0]?.[0]).toMatchObject({ fileId: 802, durationSec: 8 })
  })

  it('ChatMessageStream renders IMAGE with Esc-closable lightbox, AUDIO with controls, allows IMAGE forward and blocks AUDIO forward', async () => {
    const conv = {
      id: 100,
      convType: 'DIRECT',
      status: 'ACTIVE',
      membershipStatus: 'ACTIVE',
    }
    const messages = [
      {
        id: 201,
        conversationId: 100,
        senderName: '张教练',
        senderRole: 'COACH',
        mine: false,
        msgType: 'IMAGE',
        content: '[图片]',
        payload: {
          fileId: 701,
          mimeType: 'image/png',
          sizeBytes: 10240,
          url: '/api/files/private/701?exp=999&sig=img&msgId=201',
        },
        recalled: false,
        reactions: [],
        createTime: '2026-12-29 12:00:00',
      },
      {
        id: 202,
        conversationId: 100,
        senderName: '张教练',
        senderRole: 'COACH',
        mine: false,
        msgType: 'AUDIO',
        content: '[语音 14"]',
        payload: {
          fileId: 702,
          mimeType: 'audio/webm',
          sizeBytes: 16000,
          durationSec: 14,
          url: '/api/files/private/702?exp=999&sig=aud&msgId=202',
        },
        recalled: false,
        reactions: [],
        createTime: '2026-12-29 12:01:00',
      },
    ]

    const wrapper = mount(ChatMessageStream, {
      attachTo: document.body,
      props: {
        conversation: conv,
        messages,
        userRole: 'STUDENT',
        isGuest: false,
      },
    })
    await flushPromises()

    // IMAGE thumbnail + lightbox open/close on Esc
    const imgTrigger = wrapper.get('[data-testid="msg-image-trigger-201"]')
    expect(imgTrigger.find('img').attributes('src')).toBe('/api/files/private/701?exp=999&sig=img&msgId=201')
    await imgTrigger.trigger('click')
    await flushPromises()
    expect(document.body.querySelector('[data-testid="chat-image-lightbox"]')).not.toBeNull()

    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }))
    await flushPromises()
    expect(document.body.querySelector('[data-testid="chat-image-lightbox"]')).toBeNull()

    // AUDIO duration badge + native <audio controls>
    expect(wrapper.get('[data-testid="msg-audio-duration-202"]').text()).toContain('14')
    const audioEl = wrapper.get('[data-testid="msg-audio-player-202"]')
    expect(audioEl.element.tagName).toBe('AUDIO')
    expect(audioEl.attributes('controls')).toBeDefined()
    expect(audioEl.attributes('src')).toBe('/api/files/private/702?exp=999&sig=aud&msgId=202')

    // Context menu on IMAGE -> forward enabled
    await wrapper.get('[data-testid="chat-msg-bubble-201"]').trigger('contextmenu', { clientX: 120, clientY: 120 })
    await flushPromises()
    const imgFwdBtn = document.body.querySelector('[data-testid="msg-forward-201"]')
    expect(imgFwdBtn).not.toBeNull()
    imgFwdBtn.click()
    await flushPromises()
    expect(wrapper.emitted('forward')?.[0]?.[0]?.id).toBe(201)

    // Context menu on AUDIO -> forward disabled hint, no forward button
    await wrapper.get('[data-testid="chat-msg-bubble-202"]').trigger('contextmenu', { clientX: 120, clientY: 120 })
    await flushPromises()
    expect(document.body.querySelector('[data-testid="msg-forward-202"]')).toBeNull()
    const audioNoFwd = document.body.querySelector('[data-testid="msg-forward-disabled-audio"]')
    expect(audioNoFwd).not.toBeNull()
    expect(audioNoFwd.textContent).toContain('语音消息暂不支持转发')
  })

  it('ChatComposer records audio via native MediaRecorder and uploads on stop', async () => {
    const trackStop = vi.fn()
    const origMediaDevices = navigator.mediaDevices
    Object.defineProperty(navigator, 'mediaDevices', {
      configurable: true,
      value: {
        getUserMedia: vi.fn().mockResolvedValue({
          getTracks: () => [{ stop: trackStop }],
        }),
      },
    })

    let activeRecorder = null
    class MockMediaRecorder {
      static isTypeSupported(type) {
        return type === 'audio/webm;codecs=opus'
      }
      constructor(_stream, opts) {
        this.mimeType = opts?.mimeType || 'audio/webm'
        this.state = 'inactive'
        activeRecorder = this
      }
      start() {
        this.state = 'recording'
      }
      stop() {
        this.state = 'inactive'
        this.ondataavailable?.({ data: new Blob([new Uint8Array([0x1a, 0x45, 0xdf, 0xa3])], { type: this.mimeType }) })
        this.onstop?.()
      }
    }
    globalThis.MediaRecorder = MockMediaRecorder

    storageApi.uploadMediaFile.mockResolvedValueOnce({
      fileId: 809,
      mimeType: 'audio/webm',
      sizeBytes: 1200,
      durationSec: 2,
    })

    try {
      const wrapper = mount(ChatComposer, {
        props: { conversationId: 100, isGuest: false, userRole: 'COACH' },
      })
      await wrapper.get('[data-testid="composer-voice-btn"]').trigger('click')
      await flushPromises()

      expect(activeRecorder?.state).toBe('recording')
      expect(wrapper.find('[data-testid="composer-recording-bar"]').exists()).toBe(true)

      await wrapper.get('[data-testid="composer-recording-stop-btn"]').trigger('click')
      await flushPromises()

      expect(trackStop).toHaveBeenCalled()
      expect(storageApi.uploadMediaFile).toHaveBeenCalledWith(
        expect.any(File),
        'CHAT_MEDIA',
        expect.objectContaining({ durationSec: expect.any(Number) }),
      )
      expect(wrapper.emitted('send-audio')?.[0]?.[0]).toMatchObject({ fileId: 809, durationSec: 2 })
    } finally {
      Object.defineProperty(navigator, 'mediaDevices', {
        configurable: true,
        value: origMediaDevices,
      })
    }
  })
})

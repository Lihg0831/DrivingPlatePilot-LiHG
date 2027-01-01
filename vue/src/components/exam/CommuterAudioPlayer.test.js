import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import CommuterAudioPlayer from './CommuterAudioPlayer.vue'

enableAutoUnmount(afterEach)

const SAMPLE_QUESTIONS = [
  {
    id: 1,
    title: '驾驶机动车在高速公路加速车道上行驶，以下做法正确的是什么？',
    optionA: '加速汇入行车道',
    optionB: '停车等待',
    answer: 'A',
    mnemonic: '加速车道先提速，确认安全再并线。',
  },
  {
    id: 2,
    title: '夜间在没有路灯的道路行驶应开启什么灯光？',
    optionA: '近光灯',
    optionB: '远光灯',
    answer: 'B',
    mnemonic: '无灯道路开远光，会车跟车切近光。',
  },
]

describe('CommuterAudioPlayer', () => {
  let originalSpeechSynthesis
  let originalUtterance

  beforeEach(() => {
    vi.useFakeTimers()
    originalSpeechSynthesis = window.speechSynthesis
    originalUtterance = window.SpeechSynthesisUtterance
  })

  afterEach(() => {
    vi.useRealTimers()
    Object.defineProperty(window, 'speechSynthesis', {
      configurable: true,
      writable: true,
      value: originalSpeechSynthesis,
    })
    Object.defineProperty(window, 'SpeechSynthesisUtterance', {
      configurable: true,
      writable: true,
      value: originalUtterance,
    })
  })

  function stubSpeech({ fireOnEnd = false } = {}) {
    const cancel = vi.fn()
    const speak = vi.fn((utt) => {
      if (fireOnEnd) {
        setTimeout(() => utt.onend?.(), 300)
      }
    })
    function FakeUtterance(text) {
      this.text = text
      this.lang = ''
      this.rate = 1
      this.onend = null
      this.onerror = null
    }
    Object.defineProperty(window, 'speechSynthesis', {
      configurable: true,
      writable: true,
      value: { speak, cancel },
    })
    Object.defineProperty(window, 'SpeechSynthesisUtterance', {
      configurable: true,
      writable: true,
      value: FakeUtterance,
    })
    return { speak, cancel }
  }

  it('speaks via Web Speech API, recovers via fallback timer if onend hangs, and advances to next item', async () => {
    const { speak, cancel } = stubSpeech({ fireOnEnd: false })
    const wrapper = mount(CommuterAudioPlayer, {
      props: {
        questions: SAMPLE_QUESTIONS,
        currentIndex: 0,
        autoAdvance: true,
      },
    })

    await wrapper.find('[data-testid="audio-play-btn"]').trigger('click')
    expect(speak).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.isPlaying).toBe(true)

    // Advance past max fallback duration (12s + 100ms) -> auto-advances to index 1
    await vi.advanceTimersByTimeAsync(12200)
    await nextTick()
    expect(wrapper.emitted('update:currentIndex')?.[0]).toEqual([1])
    expect(wrapper.emitted('spoken-item')?.[0]?.[0]?.id).toBe(1)

    await wrapper.find('[data-testid="audio-play-btn"]').trigger('click')
    expect(cancel).toHaveBeenCalled()
    expect(wrapper.vm.isPlaying).toBe(false)
  })

  it('falls back cleanly to silent text rhythm mode when speechSynthesis is unavailable', async () => {
    Object.defineProperty(window, 'speechSynthesis', { configurable: true, writable: true, value: undefined })
    Object.defineProperty(window, 'SpeechSynthesisUtterance', { configurable: true, writable: true, value: undefined })

    const wrapper = mount(CommuterAudioPlayer, {
      props: {
        questions: SAMPLE_QUESTIONS,
        currentIndex: 0,
      },
    })

    expect(wrapper.find('[data-testid="audio-speech-fallback-hint"]').exists()).toBe(true)
    await wrapper.find('[data-testid="audio-mode-toggle"]').trigger('click')
    expect(wrapper.vm.playMode).toBe('MNEMONIC_ONLY')

    await wrapper.find('[data-testid="audio-rate-toggle"]').trigger('click')
    expect(wrapper.vm.rate).toBe(1.25)

    await wrapper.find('[data-testid="audio-play-btn"]').trigger('click')
    expect(wrapper.vm.isPlaying).toBe(true)
    await vi.advanceTimersByTimeAsync(10000)
    expect(wrapper.emitted('update:currentIndex')?.[0]).toEqual([1])
  })
})

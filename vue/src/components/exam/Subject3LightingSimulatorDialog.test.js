import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import Subject3LightingSimulatorDialog from './Subject3LightingSimulatorDialog.vue'

enableAutoUnmount(afterEach)

describe('Subject3LightingSimulatorDialog (#6B)', () => {
  let originalSpeechSynthesis
  let originalUtterance

  beforeEach(() => {
    vi.useFakeTimers()
    originalSpeechSynthesis = window.speechSynthesis
    originalUtterance = window.SpeechSynthesisUtterance
    document.body.innerHTML = ''
    document.body.style.overflow = ''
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
    document.body.innerHTML = ''
    document.body.style.overflow = ''
  })

  function stubSpeechApi({ fireOnEnd = false } = {}) {
    const cancel = vi.fn()
    const speak = vi.fn((utterance) => {
      if (fireOnEnd) {
        setTimeout(() => utterance.onend?.(), 200)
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

  it('teleports nothing to body when closed and mounts data-ws-portal z-1000 dialog when opened', async () => {
    stubSpeechApi()
    const wrapper = mount(Subject3LightingSimulatorDialog, {
      attachTo: document.body,
      props: { open: false },
    })
    expect(document.body.querySelector('[role="dialog"]')).toBeNull()
    expect(document.body.style.overflow).toBe('')

    await wrapper.setProps({ open: true })
    await nextTick()

    const dialog = document.body.querySelector('[data-testid="lighting-simulator-dialog"]')
    expect(dialog).not.toBeNull()
    expect(dialog.getAttribute('role')).toBe('dialog')
    expect(dialog.hasAttribute('data-ws-portal')).toBe(true)
    expect(dialog.style.zIndex).toBe('1000')
    expect(document.body.style.overflow).toBe('hidden')

    await wrapper.setProps({ open: false })
    await nextTick()
    expect(document.body.querySelector('[role="dialog"]')).toBeNull()
    expect(document.body.style.overflow).toBe('')
  })

  it('recovers from deadlocked utterance.onend via fallback timer, supports 5s timeout grading, and cancels speech on early answer', async () => {
    const { speak, cancel } = stubSpeechApi({ fireOnEnd: false })
    const wrapper = mount(Subject3LightingSimulatorDialog, {
      attachTo: document.body,
      props: { open: true },
    })
    await nextTick()

    // Start EXAM_5 session
    document.body.querySelector('[data-testid="lighting-sim-start"]').click()
    await nextTick()

    expect(speak).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.phase).toBe('SPEAKING')
    expect(document.body.querySelector('[data-testid="lighting-sim-prompt"]').textContent).toContain('请开启前照灯')

    // Early answer while speaking immediately cancels speech and grades correctly
    document.body.querySelector('[data-testid="lighting-action-LOW_BEAM"]').click()
    await nextTick()
    expect(cancel).toHaveBeenCalled()
    expect(wrapper.vm.phase).toBe('FEEDBACK')
    expect(document.body.querySelector('[data-testid="lighting-sim-feedback"]').textContent).toContain('操作正确')

    // Go to question 2; utterance.onend never fires -> fallback timer transitions SPEAKING -> WAITING_ANSWER
    document.body.querySelector('[data-testid="lighting-sim-next"]').click()
    await nextTick()
    expect(wrapper.vm.phase).toBe('SPEAKING')

    await vi.advanceTimersByTimeAsync(4600)
    await nextTick()
    expect(wrapper.vm.phase).toBe('WAITING_ANSWER')
    expect(document.body.querySelector('[data-testid="lighting-sim-countdown"]')).not.toBeNull()

    // Let 5s countdown expire -> auto timeout grading
    await vi.advanceTimersByTimeAsync(5200)
    await nextTick()
    expect(wrapper.vm.phase).toBe('FEEDBACK')
    expect(document.body.querySelector('[data-testid="lighting-sim-feedback"]').textContent).toContain('操作超时')
  })

  it('falls back cleanly to silent text mode when Web Speech API is unavailable and handles Escape + opener focus restore', async () => {
    Object.defineProperty(window, 'speechSynthesis', { configurable: true, writable: true, value: undefined })
    Object.defineProperty(window, 'SpeechSynthesisUtterance', { configurable: true, writable: true, value: undefined })

    const opener = document.createElement('button')
    opener.textContent = '触发按钮'
    document.body.appendChild(opener)
    opener.focus()

    document.body.style.overflow = 'auto'
    const wrapper = mount(Subject3LightingSimulatorDialog, {
      attachTo: document.body,
      props: { open: false },
    })
    await wrapper.setProps({ open: true })
    await nextTick()

    expect(document.body.querySelector('[data-testid="lighting-sim-speech-fallback-hint"]')).not.toBeNull()
    document.body.querySelector('[data-testid="lighting-sim-start"]').click()
    await nextTick()
    // Enters WAITING_ANSWER directly without speech
    expect(wrapper.vm.phase).toBe('WAITING_ANSWER')

    // Escape closes dialog and restores body overflow & opener focus
    const dialog = document.body.querySelector('[data-testid="lighting-simulator-dialog"]')
    dialog.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }))
    await nextTick()
    await nextTick()

    expect(wrapper.emitted('update:open')?.[0]).toEqual([false])
    expect(document.body.style.overflow).toBe('auto')
    expect(document.activeElement).toBe(opener)
  })

  it('cancels speech and timers when props.open becomes false or component unmounts', async () => {
    const { cancel } = stubSpeechApi({ fireOnEnd: false })
    const wrapper = mount(Subject3LightingSimulatorDialog, {
      attachTo: document.body,
      props: { open: true },
    })
    await nextTick()

    document.body.querySelector('[data-testid="lighting-sim-start"]').click()
    await nextTick()
    expect(wrapper.vm.phase).toBe('SPEAKING')
    cancel.mockClear()

    await wrapper.setProps({ open: false })
    await nextTick()
    expect(cancel).toHaveBeenCalled()
    expect(wrapper.vm.phase).toBe('IDLE')
    expect(document.body.style.overflow).toBe('')
  })

  it('still closes on document Escape when lighting button becomes disabled in FEEDBACK phase', async () => {
    delete window.speechSynthesis
    delete window.SpeechSynthesisUtterance
    const wrapper = mount(Subject3LightingSimulatorDialog, {
      attachTo: document.body,
      props: { open: true },
    })
    await nextTick()

    document.body.querySelector('[data-testid="lighting-sim-start"]').click()
    await nextTick()
    const actionBtn = document.body.querySelector('[data-testid="lighting-action-LOW_BEAM"]')
    actionBtn.focus()
    actionBtn.click()
    await nextTick()
    await nextTick()

    expect(wrapper.vm.phase).toBe('FEEDBACK')
    expect(document.activeElement).toBe(document.body.querySelector('[data-testid="lighting-sim-next"]'))

    // Simulate Escape dispatched from document.body
    document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true }))
    await nextTick()
    expect(wrapper.emitted('update:open')?.[0]).toEqual([false])
    expect(document.body.style.overflow).toBe('')
  })
})

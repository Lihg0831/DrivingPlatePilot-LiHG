import { flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { afterEach, describe, expect, it, vi } from 'vitest'
import ExamHub from './ExamHub.vue'

describe('ExamHub', () => {
  const wrappers = []
  const deferred = () => {
    let resolve
    let reject
    const promise = new Promise((res, rej) => { resolve = res; reject = rej })
    return { promise, resolve, reject }
  }
  const global = {
    stubs: {
      MockExamPanel: {
        props: ['guest', 'subject', 'focusMode', 'startConfig'],
        template: '<div data-real-panel :data-subject="subject" :data-focus-mode="String(focusMode)" :data-start-mode="startConfig?.mode" :data-start-wrong-count="startConfig?.wrongCount"><button data-testid="panel-start" type="button" @click="$emit(\'start\', { subject, guest, mode: startConfig?.mode === \'SIMULATION\' ? \'SIMULATION\' : \'SEQUENTIAL\', questionCount: 6 })">{{ startConfig?.mode === \'SIMULATION\' ? \'开始实战模拟\' : \'开始练习\' }}</button></div>',
        setup(_, { expose }) {
          expose({ getPhase: () => 'SETUP', requestAbandon: vi.fn().mockResolvedValue(true) })
        },
      },
    },
  }

  const mountHub = (options = {}) => mount(ExamHub, { ...options, global: { ...global, ...options.global } })

  afterEach(() => {
    wrappers.splice(0).forEach((wrapper) => wrapper.unmount())
    document.body.innerHTML = ''
  })

  it('preserves wrong-book context from opening through starting practice', async () => {
    const wrapper = mountHub({ attachTo: document.body, props: { persona: { kind: 'STUDENT' } } })
    wrappers.push(wrapper)

    await wrapper.vm.openPractice(1, { mode: 'WRONG_BOOK', wrongCount: 7 })
    await wrapper.vm.$nextTick()
    expect(wrapper.emitted('open-practice')[0][0]).toMatchObject({
      subject: 1,
      guest: false,
      mode: 'WRONG_BOOK',
      wrongCount: 7,
    })

    const dialog = document.body.querySelector('[role="dialog"]')
    expect(dialog).not.toBeNull()
    expect(dialog.getAttribute('aria-modal')).toBe('true')
    expect(dialog.getAttribute('aria-labelledby')).toBe('focused-exam-title')
    const title = dialog.querySelector('h2')
    expect(title).not.toBeNull()
    expect(title.textContent).toBe('科目一练习')
    const panel = document.body.querySelector('[data-real-panel]')
    expect(panel).not.toBeNull()
    expect(panel.getAttribute('data-focus-mode')).toBe('true')
    expect(panel.getAttribute('data-subject')).toBe('1')
    expect(panel.getAttribute('data-start-mode')).toBe('RANDOM')
    expect(panel.getAttribute('data-start-wrong-count')).toBe('7')

    const startButton = panel.querySelector('[data-testid="panel-start"]')
    expect(startButton).not.toBeNull()
    startButton.click()
    expect(wrapper.emitted('start-practice')).toHaveLength(1)
    expect(wrapper.emitted('start-practice')[0][0]).toMatchObject({
      subject: 1,
      guest: false,
      mode: 'SEQUENTIAL',
      wrongCount: 7,
      boundaryMode: 'WRONG_BOOK',
      questionCount: 6,
    })
  })

  it('defers simulation start until the panel reports a successful start', async () => {
    const wrapper = mountHub({ props: { persona: { kind: 'GUEST' } } })
    wrappers.push(wrapper)

    await wrapper.get('[data-testid="open-simulation-4"]').trigger('click')

    expect(wrapper.emitted('open-simulation')[0][0]).toMatchObject({ subject: 4, guest: true, mode: 'SIMULATION' })
    const dialog = document.body.querySelector('[role="dialog"]')
    expect(dialog).not.toBeNull()
    expect(dialog.getAttribute('aria-label')).toBe('科目四实战模拟')
    expect(wrapper.emitted('start-simulation') ?? []).toHaveLength(0)

    const panel = document.body.querySelector('[data-real-panel]')
    expect(panel).not.toBeNull()
    const startButton = panel.querySelector('[data-testid="panel-start"]')
    expect(startButton).not.toBeNull()
    expect(startButton.textContent).toBe('开始实战模拟')
    startButton.click()
    expect(wrapper.emitted('start-simulation')).toHaveLength(1)
    expect(wrapper.emitted('start-simulation')[0][0]).toMatchObject({ subject: 4, guest: true, mode: 'SIMULATION' })

    startButton.click()
    expect(wrapper.emitted('start-simulation')).toHaveLength(1)
  })

  it('moves focus into the practice dialog, closes on Escape, and restores the opener focus', async () => {
    const wrapper = mountHub({ attachTo: document.body })
    wrappers.push(wrapper)
    const opener = wrapper.get('[data-testid="open-practice-1"]').element
    opener.focus()

    wrapper.vm.openPractice(1)
    await wrapper.vm.$nextTick()
    await flushPromises()

    expect(document.body.querySelector('[role="dialog"] button')).toBe(document.activeElement)

    document.body.querySelector('[role="dialog"]').dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))
    await wrapper.vm.$nextTick()
    await wrapper.vm.$nextTick()
    await new Promise((resolve) => setTimeout(resolve, 0))

    expect(document.body.querySelector('[role="dialog"]')).toBeNull()
    expect(document.activeElement).toBe(opener)
  })

  it('traps Tab at the focused exam dialog boundary without blocking ordinary Tab', async () => {
    const wrapper = mountHub({ attachTo: document.body })
    wrappers.push(wrapper)

    await wrapper.vm.openPractice(1)
    await nextTick()

    const dialog = document.body.querySelector('[role="dialog"]')
    const first = dialog.querySelector('[data-testid="close-focused-exam"]')
    const last = dialog.querySelector('[data-testid="panel-start"]')
    expect(first).not.toBeNull()
    expect(last).not.toBeNull()

    first.focus()
    const ordinary = new KeyboardEvent('keydown', { key: 'Tab', bubbles: true, cancelable: true })
    first.dispatchEvent(ordinary)
    expect(ordinary.defaultPrevented).toBe(false)

    const backwards = new KeyboardEvent('keydown', { key: 'Tab', shiftKey: true, bubbles: true, cancelable: true })
    first.dispatchEvent(backwards)
    expect(backwards.defaultPrevented).toBe(true)
    expect(document.activeElement).toBe(last)

    last.focus()
    const forwards = new KeyboardEvent('keydown', { key: 'Tab', bubbles: true, cancelable: true })
    last.dispatchEvent(forwards)
    expect(forwards.defaultPrevented).toBe(true)
    expect(document.activeElement).toBe(first)
  })

  it('filters unavailable outer controls and delegates Tab from a nested alertdialog', async () => {
    const wrapper = mountHub({
      attachTo: document.body,
      global: {
        stubs: {
          MockExamPanel: {
            props: ['subject', 'startConfig'],
            template: `<div data-real-panel>
              <button data-testid="panel-start" type="button">开始练习</button>
              <div role="alertdialog" data-testid="inner-alertdialog">
                <button data-testid="inner-first" type="button">内层首项</button>
                <button data-testid="inner-last" type="button">内层尾项</button>
              </div>
            </div>`,
          },
        },
      },
    })
    wrappers.push(wrapper)

    await wrapper.vm.openPractice(1)
    await nextTick()

    const dialog = document.body.querySelector('[role="dialog"]')
    const first = dialog.querySelector('[data-testid="close-focused-exam"]')
    const panelStart = dialog.querySelector('[data-testid="panel-start"]')
    const inner = dialog.querySelector('[data-testid="inner-alertdialog"]')
    const innerFirst = dialog.querySelector('[data-testid="inner-first"]')
    const innerLast = dialog.querySelector('[data-testid="inner-last"]')
    expect(first).not.toBeNull()
    expect(panelStart).not.toBeNull()
    expect(inner).not.toBeNull()
    expect(innerFirst).not.toBeNull()
    expect(innerLast).not.toBeNull()

    inner.addEventListener('keydown', (event) => {
      if (event.key !== 'Tab') return
      event.preventDefault()
      innerFirst.focus()
    })
    innerLast.focus()
    const innerTab = new KeyboardEvent('keydown', { key: 'Tab', bubbles: true, cancelable: true })
    innerLast.dispatchEvent(innerTab)
    expect(innerTab.defaultPrevented).toBe(true)
    expect(document.activeElement).toBe(innerFirst)

    panelStart.focus()
    const outerTab = new KeyboardEvent('keydown', { key: 'Tab', bubbles: true, cancelable: true })
    panelStart.dispatchEvent(outerTab)
    expect(outerTab.defaultPrevented).toBe(true)
    expect(document.activeElement).toBe(first)

    const unavailable = [
      (() => { const element = document.createElement('button'); element.disabled = true; return element })(),
      (() => { const element = document.createElement('button'); element.hidden = true; return element })(),
      (() => { const element = document.createElement('button'); element.setAttribute('aria-hidden', 'true'); return element })(),
      (() => { const element = document.createElement('button'); element.setAttribute('aria-disabled', 'true'); return element })(),
      (() => {
        const fieldset = document.createElement('fieldset')
        fieldset.disabled = true
        fieldset.appendChild(document.createElement('button'))
        return fieldset
      })(),
      (() => {
        const inert = document.createElement('div')
        inert.setAttribute('inert', '')
        inert.appendChild(document.createElement('button'))
        return inert
      })(),
      (() => {
        const hidden = document.createElement('div')
        hidden.setAttribute('aria-hidden', 'true')
        hidden.appendChild(document.createElement('button'))
        return hidden
      })(),
    ]
    unavailable.forEach((element) => dialog.appendChild(element))

    const disconnected = document.createElement('button')
    const originalQuerySelectorAll = dialog.querySelectorAll.bind(dialog)
    const querySelectorAllSpy = vi.spyOn(dialog, 'querySelectorAll').mockImplementation((selector) => [
      ...originalQuerySelectorAll(selector),
      disconnected,
    ])

    let filteredTab
    try {
      panelStart.focus()
      filteredTab = new KeyboardEvent('keydown', { key: 'Tab', bubbles: true, cancelable: true })
      panelStart.dispatchEvent(filteredTab)
    } finally {
      querySelectorAllSpy.mockRestore()
    }

    expect(filteredTab.defaultPrevented).toBe(true)
    expect(document.activeElement).toBe(first)
  })

  it('does not let the outer dialog consume Escape from a nested alertdialog', async () => {
    const wrapper = mountHub({
      attachTo: document.body,
      global: {
        stubs: {
          MockExamPanel: {
            template: `<div data-real-panel>
              <div role="alertdialog" data-testid="inner-alertdialog">
                <button data-testid="inner-close" type="button">关闭确认框</button>
              </div>
            </div>`,
          },
        },
      },
    })
    wrappers.push(wrapper)

    await wrapper.vm.openPractice(1)
    await nextTick()

    const dialog = document.body.querySelector('[role="dialog"]')
    const inner = dialog.querySelector('[data-testid="inner-alertdialog"]')
    const innerClose = dialog.querySelector('[data-testid="inner-close"]')
    let innerEscapeHandled = false
    inner.addEventListener('keydown', (event) => {
      if (event.key !== 'Escape') return
      innerEscapeHandled = true
      event.preventDefault()
    })

    innerClose.focus()
    const escape = new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true })
    innerClose.dispatchEvent(escape)
    await flushPromises()

    expect(innerEscapeHandled).toBe(true)
    expect(escape.defaultPrevented).toBe(true)
    expect(document.body.querySelector('[role="dialog"]')).toBe(dialog)
  })

  it('does not close the focused exam when Escape belongs to an external message box', async () => {
    const wrapper = mountHub({ attachTo: document.body })
    wrappers.push(wrapper)
    await wrapper.get('[data-testid="open-practice-1"]').trigger('click')

    const messageBox = document.createElement('div')
    messageBox.className = 'el-message-box'
    document.body.appendChild(messageBox)
    messageBox.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape', bubbles: true }))
    await flushPromises()

    expect(document.body.querySelector('[role="dialog"]')).not.toBeNull()
  })

  it('closes from the backdrop and restores the opener focus and inert state', async () => {
    const wrapper = mountHub({ attachTo: document.body })
    wrappers.push(wrapper)
    const opener = wrapper.get('[data-testid="open-practice-1"]').element
    opener.focus()

    await wrapper.get('[data-testid="open-practice-1"]').trigger('click')

    const dialog = document.body.querySelector('[role="dialog"]')
    expect(dialog).not.toBeNull()
    expect(dialog.getAttribute('aria-modal')).toBe('true')
    expect(wrapper.get('[data-testid="exam-content"]').attributes('inert')).toBeDefined()

    const backdrop = dialog.querySelector('[data-testid="focused-exam-backdrop"]')
    expect(backdrop).not.toBeNull()
    backdrop.dispatchEvent(new MouseEvent('click', { bubbles: true }))
    await wrapper.vm.$nextTick()
    await flushPromises()
    expect(document.body.querySelector('[role="dialog"]')).toBeNull()
    expect(wrapper.get('[data-testid="exam-content"]').attributes('inert')).toBeUndefined()
    expect(document.activeElement).toBe(opener)
  })

  it('closes from the close button and restores the opener focus and inert state', async () => {
    const wrapper = mountHub({ attachTo: document.body })
    wrappers.push(wrapper)
    const opener = wrapper.get('[data-testid="open-practice-1"]').element
    opener.focus()

    await wrapper.get('[data-testid="open-practice-1"]').trigger('click')
    const dialog = document.body.querySelector('[role="dialog"]')
    expect(dialog).not.toBeNull()
    expect(dialog.getAttribute('aria-modal')).toBe('true')
    expect(wrapper.get('[data-testid="exam-content"]').attributes('inert')).toBeDefined()

    const closeButton = dialog.querySelector('[data-testid="close-focused-exam"]')
    expect(closeButton).not.toBeNull()
    closeButton.dispatchEvent(new MouseEvent('click', { bubbles: true }))
    await wrapper.vm.$nextTick()
    await flushPromises()

    expect(document.body.querySelector('[role="dialog"]')).toBeNull()
    expect(wrapper.get('[data-testid="exam-content"]').attributes('inert')).toBeUndefined()
    expect(document.activeElement).toBe(opener)
  })

  it('isolates the whole homepage background and restores its original inert state', async () => {
    const page = document.createElement('div')
    page.className = 'home-page'
    const backgroundButton = document.createElement('button')
    backgroundButton.type = 'button'
    backgroundButton.textContent = '背景操作'
    page.appendChild(backgroundButton)
    document.body.appendChild(page)
    const wrapper = mountHub({ attachTo: page })
    wrappers.push(wrapper)

    expect(page.hasAttribute('inert')).toBe(false)
    await wrapper.get('[data-testid="open-practice-1"]').trigger('click')
    await flushPromises()

    const dialog = document.body.querySelector('[role="dialog"]')
    expect(dialog).not.toBeNull()
    expect(dialog.getAttribute('aria-modal')).toBe('true')
    expect(dialog && page.contains(dialog)).toBe(false)

    const backdrop = dialog.querySelector('[data-testid="focused-exam-backdrop"]')
    expect(backdrop).not.toBeNull()
    backdrop.dispatchEvent(new MouseEvent('click', { bubbles: true }))
    await wrapper.vm.$nextTick()
    await flushPromises()

    expect(page.hasAttribute('inert')).toBe(false)
    expect(backgroundButton.isConnected).toBe(true)
  })

  it('restores the original homepage inert attribute on unmount', async () => {
    const page = document.createElement('div')
    page.className = 'home-page'
    page.setAttribute('inert', 'original-value')
    document.body.appendChild(page)
    const wrapper = mountHub({ attachTo: page })
    wrappers.push(wrapper)

    await wrapper.get('[data-testid="open-practice-1"]').trigger('click')
    expect(page.getAttribute('inert')).toBe('')

    wrapper.unmount()
    expect(page.hasAttribute('inert')).toBe(true)
    expect(page.getAttribute('inert')).toBe('original-value')
  })

  it('restores an opener focus after confirming practice', async () => {
    const page = document.createElement('div')
    page.className = 'home-page'
    document.body.appendChild(page)
    const wrapper = mountHub({ attachTo: page })
    wrappers.push(wrapper)
    const opener = wrapper.get('[data-testid="open-practice-1"]').element
    opener.focus()

    await wrapper.get('[data-testid="open-practice-1"]').trigger('click')
    await flushPromises()

    const dialog = document.body.querySelector('[role="dialog"]')
    expect(page.hasAttribute('inert')).toBe(true)
    expect(dialog).not.toBeNull()
    expect(dialog.getAttribute('aria-modal')).toBe('true')
    const closeButton = dialog.querySelector('[data-testid="close-focused-exam"]')
    expect(closeButton).not.toBeNull()
    closeButton.click()
    await wrapper.vm.$nextTick()
    await flushPromises()

    expect(document.activeElement).toBe(opener)
  })

  it('locks body scrolling while focused and restores its original overflow', async () => {
    const wrapper = mountHub({ attachTo: document.body })
    wrappers.push(wrapper)
    document.body.style.overflow = 'scroll'

    await wrapper.get('[data-testid="open-practice-1"]').trigger('click')
    expect(document.body.style.overflow).toBe('hidden')

    const closeButton = document.body.querySelector('[data-testid="close-focused-exam"]')
    expect(closeButton).not.toBeNull()
    closeButton.dispatchEvent(new MouseEvent('click', { bubbles: true }))
    await flushPromises()
    await wrapper.vm.$nextTick()
    await wrapper.vm.$nextTick()
    expect(document.body.style.overflow).toBe('scroll')
  })

  it('does not overwrite another component body overflow when it never acquired the lock', async () => {
    const wrapper = mountHub()
    wrappers.push(wrapper)
    document.body.style.overflow = 'var(--other-lock)'
    wrapper.unmount()
    expect(document.body.style.overflow).toBe('var(--other-lock)')
  })

  it('confirms before abandoning an active panel and remounts when switching exams', async () => {
    const requestAbandon = vi.fn().mockResolvedValue(true)
    const wrapper = mountHub({
      global: {
        stubs: {
          MockExamPanel: {
            props: ['subject', 'startConfig'],
            setup(_, { expose }) { expose({ getPhase: () => 'ACTIVE', requestAbandon }) },
            template: '<div data-real-panel :data-subject="subject" :data-start-mode="startConfig?.mode" />',
          },
        },
      },
    })
    wrappers.push(wrapper)
    wrapper.vm.openPractice(1)
    await wrapper.vm.$nextTick()
    await wrapper.vm.openPractice(4)
    expect(requestAbandon).toHaveBeenCalledOnce()
    const dialog = document.body.querySelector('[role="dialog"]')
    expect(dialog).toBeTruthy()
    const panel = dialog.querySelector('[data-real-panel]')
    expect(panel).not.toBeNull()
    expect(panel.getAttribute('data-subject')).toBe('4')
  })

  it('confirms abandonment before switching from practice to simulation', async () => {
    const requestAbandon = vi.fn().mockResolvedValue(true)
    const wrapper = mountHub({
      global: {
        stubs: {
          MockExamPanel: {
            props: ['subject', 'startConfig'],
            setup(_, { expose }) { expose({ getPhase: () => 'ACTIVE', requestAbandon }) },
            template: '<div data-real-panel :data-subject="subject" :data-start-mode="startConfig?.mode" />',
          },
        },
      },
    })
    wrappers.push(wrapper)

    await wrapper.vm.openPractice(1)
    await wrapper.vm.$nextTick()
    await wrapper.vm.openSimulation(4)
    await wrapper.vm.$nextTick()

    expect(requestAbandon).toHaveBeenCalledOnce()
    const dialog = document.body.querySelector('[role="dialog"]')
    expect(dialog).not.toBeNull()
    const panel = dialog.querySelector('[data-real-panel]')
    expect(panel).not.toBeNull()
    expect(panel.getAttribute('data-subject')).toBe('4')
    expect(panel.getAttribute('data-start-mode')).toBe('SIMULATION')
  })

  it('shares one abandon confirmation across rapid replacements and applies only the latest request', async () => {
    const abandon = deferred()
    const requestAbandon = vi.fn().mockReturnValue(abandon.promise)
    const wrapper = mountHub({
      global: {
        stubs: {
          MockExamPanel: {
            props: ['subject', 'startConfig'],
            setup(_, { expose }) { expose({ getPhase: () => 'ACTIVE', requestAbandon }) },
            template: '<div data-real-panel :data-subject="subject" :data-start-mode="startConfig?.mode" />',
          },
        },
      },
    })
    wrappers.push(wrapper)

    await wrapper.vm.openPractice(1)
    const first = wrapper.vm.openPractice(4)
    const second = wrapper.vm.openSimulation(1)
    await flushPromises()
    expect(requestAbandon).toHaveBeenCalledOnce()

    abandon.resolve(true)
    await Promise.all([first, second])
    await wrapper.vm.$nextTick()
    const panel = document.body.querySelector('[data-real-panel]')
    expect(panel?.getAttribute('data-subject')).toBe('1')
    expect(panel?.getAttribute('data-start-mode')).toBe('SIMULATION')
    expect(requestAbandon).toHaveBeenCalledOnce()
  })

  it('does not re-prompt a superseded open-open-close batch after the first abandon is cancelled', async () => {
    const firstAbandon = deferred()
    const independentCloseAbandon = deferred()
    const requestAbandon = vi.fn()
      .mockReturnValueOnce(firstAbandon.promise)
      .mockReturnValueOnce(independentCloseAbandon.promise)
    const wrapper = mountHub({
      global: {
        stubs: {
          MockExamPanel: {
            props: ['subject', 'startConfig'],
            setup(_, { expose }) { expose({ getPhase: () => 'ACTIVE', requestAbandon }) },
            template: '<div data-real-panel :data-subject="subject" :data-start-mode="startConfig?.mode" />',
          },
        },
      },
    })
    wrappers.push(wrapper)

    expect(await wrapper.vm.openPractice(1)).toBe(true)
    const replaceResult = wrapper.vm.openPractice(4)
    const simulationResult = wrapper.vm.openSimulation(1)
    const batchCloseResult = wrapper.vm.closeExam()
    await flushPromises()
    expect(requestAbandon).toHaveBeenCalledOnce()

    firstAbandon.resolve(false)
    const replaceValue = await replaceResult
    const simulationValue = await simulationResult
    const batchCloseValue = await batchCloseResult
    const focusedSubjectAfterBatch = document.body.querySelector('[data-real-panel]')?.getAttribute('data-subject')
    const callsAfterBatch = requestAbandon.mock.calls.length

    const independentCloseResult = wrapper.vm.closeExam()
    await vi.waitFor(() => expect(requestAbandon).toHaveBeenCalledTimes(2))
    const callsBeforeIndependentCloseSettles = requestAbandon.mock.calls.length
    independentCloseAbandon.resolve(false)
    const independentCloseValue = await independentCloseResult

    expect({
      replaceValue,
      simulationValue,
      batchCloseValue,
      independentCloseValue,
      callsAfterBatch,
      callsBeforeIndependentCloseSettles,
      focusedSubjectAfterBatch,
    }).toEqual({
      replaceValue: false,
      simulationValue: false,
      batchCloseValue: false,
      independentCloseValue: false,
      callsAfterBatch: 1,
      callsBeforeIndependentCloseSettles: 2,
      focusedSubjectAfterBatch: '1',
    })
  })

  it('resolves failed abandon operations without unhandled rejection or focus/state mutation', async () => {
    const unhandled = []
    const onUnhandled = (event) => unhandled.push(event.reason)
    window.addEventListener('unhandledrejection', onUnhandled)
    const requestAbandon = vi.fn().mockRejectedValue(new Error('确认框异常'))
    const wrapper = mountHub({
      attachTo: document.body,
      global: {
        stubs: {
          MockExamPanel: {
            props: ['subject', 'startConfig'],
            setup(_, { expose }) { expose({ getPhase: () => 'ACTIVE', requestAbandon }) },
            template: '<div data-real-panel :data-subject="subject" />',
          },
        },
      },
    })
    wrappers.push(wrapper)
    const opener = wrapper.get('[data-testid="open-practice-1"]').element
    opener.focus()
    await wrapper.vm.openPractice(1)
    await nextTick()
    const focusedBeforeFailure = document.activeElement
    const result = await wrapper.vm.openPractice(4)
    await wrapper.vm.closeExam()
    await flushPromises()
    window.removeEventListener('unhandledrejection', onUnhandled)

    expect(result).toBe(false)
    expect(unhandled).toEqual([])
    expect(document.body.querySelector('[data-real-panel]')?.getAttribute('data-subject')).toBe('1')
    expect(document.activeElement).toBe(focusedBeforeFailure)
  })

  it('AC-UI-02: sizes the focused exam dialog compactly during SETUP, widens on ACTIVE/RESULT, and resets to SETUP on reopen', async () => {
    const { readFileSync } = await import('node:fs')
    const source = readFileSync('src/components/home/ExamHub.vue', 'utf8')
    const wrapper = mountHub({
      attachTo: document.body,
      global: {
        stubs: {
          MockExamPanel: {
            props: ['subject', 'startConfig'],
            emits: ['start', 'close', 'phase-change'],
            template: `<div data-real-panel>
              <button data-testid="emit-active" type="button" @click="$emit('phase-change', 'ACTIVE')">进入答题</button>
              <button data-testid="emit-result" type="button" @click="$emit('phase-change', 'RESULT')">交卷</button>
            </div>`,
            setup(_, { expose }) {
              expose({ getPhase: () => 'SETUP', requestAbandon: vi.fn().mockResolvedValue(true) })
            },
          },
        },
      },
    })
    wrappers.push(wrapper)

    await wrapper.vm.openPractice(1)
    await nextTick()

    const panelEl = document.body.querySelector('.focused-exam-panel')
    expect(panelEl).not.toBeNull()
    expect(panelEl.classList.contains('focused-exam-panel--setup')).toBe(true)

    document.body.querySelector('[data-testid="emit-active"]').click()
    await nextTick()
    expect(panelEl.classList.contains('focused-exam-panel--active')).toBe(true)
    expect(panelEl.classList.contains('focused-exam-panel--setup')).toBe(false)

    document.body.querySelector('[data-testid="emit-result"]').click()
    await nextTick()
    expect(panelEl.classList.contains('focused-exam-panel--result')).toBe(true)

    await wrapper.vm.closeExam()
    await nextTick()
    await wrapper.vm.openPractice(4)
    await nextTick()

    const reopenedPanel = document.body.querySelector('.focused-exam-panel')
    expect(reopenedPanel.classList.contains('focused-exam-panel--setup')).toBe(true)
    expect(source).toMatch(/\.focused-exam-panel--setup\s*\{[^}]*inline-size:\s*min\(92vw,\s*540px\)/)
  })

  it('renders Subject3 lighting pre-warm card outside .exam-grid and closes lighting dialog when opening practice or simulation (#6B)', async () => {
    document.body.style.overflow = ''
    const wrapper = mountHub({ attachTo: document.body, props: { persona: { kind: 'GUEST' } } })
    wrappers.push(wrapper)

    const examContent = wrapper.get('[data-testid="exam-content"]').element
    const examGrid = wrapper.get('.exam-grid').element
    const triggerBtn = wrapper.get('[data-testid="open-home-lighting-sim"]')
    expect(examContent.contains(triggerBtn.element)).toBe(true)
    expect(examGrid.contains(triggerBtn.element)).toBe(false)
    expect(document.body.querySelector('[role="dialog"]')).toBeNull()

    // Open lighting simulator
    await triggerBtn.trigger('click')
    await nextTick()
    const lightDialog = document.body.querySelector('[data-testid="lighting-simulator-dialog"]')
    expect(lightDialog).not.toBeNull()
    expect(lightDialog.hasAttribute('data-ws-portal')).toBe(true)
    expect(lightDialog.style.zIndex).toBe('1000')

    // Opening practice closes lighting simulator first (no stacked dialogs) and keeps scroll lock clean
    await wrapper.vm.openPractice(1)
    await nextTick()
    await nextTick()
    expect(document.body.querySelector('[data-testid="lighting-simulator-dialog"]')).toBeNull()
    expect(document.body.querySelectorAll('[role="dialog"]')).toHaveLength(1)
    expect(document.body.style.overflow).toBe('hidden')

    await wrapper.vm.closeExam()
    await nextTick()
    await nextTick()
    expect(document.body.querySelector('[role="dialog"]')).toBeNull()
    expect(document.body.style.overflow).toBe('')

    // Reopen lighting simulator, then openSimulation closes it cleanly
    await triggerBtn.trigger('click')
    await nextTick()
    expect(document.body.querySelector('[data-testid="lighting-simulator-dialog"]')).not.toBeNull()
    expect(document.body.style.overflow).toBe('hidden')

    await wrapper.vm.openSimulation(4)
    await nextTick()
    await nextTick()
    expect(document.body.querySelector('[data-testid="lighting-simulator-dialog"]')).toBeNull()
    expect(document.body.querySelectorAll('[role="dialog"]')).toHaveLength(1)
    expect(document.body.style.overflow).toBe('hidden')

    await wrapper.vm.closeExam()
    await nextTick()
    await nextTick()
    expect(document.body.style.overflow).toBe('')
  })
})

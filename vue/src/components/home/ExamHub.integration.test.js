import { flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  mockPublicStart: vi.fn(),
  confirm: vi.fn(),
}))

vi.mock('@/api/biz', () => ({
  mockPublicStart: mocks.mockPublicStart,
  mockPublicCheck: vi.fn(),
  mockPublicSubmit: vi.fn(),
  mockPublicProgress: vi.fn(),
  mockStart: vi.fn(),
  mockCheck: vi.fn(),
  mockSubmit: vi.fn(),
  mockProgress: vi.fn(),
  mockQuestionAction: vi.fn(),
}))

vi.mock('element-plus', () => ({
    ElMessage: { error: vi.fn(), info: vi.fn() },
    ElMessageBox: { confirm: mocks.confirm },
    ElButton: {
      props: ['disabled', 'loading', 'nativeType'],
      template: '<button :type="nativeType || \'button\'" :disabled="disabled"><slot /></button>',
    },
    ElProgress: { template: '<div />' },
    ElDrawer: { template: '<div><slot /></div>' },
    ElForm: {
      template: '<form @submit="$emit(\'submit\', $event)"><slot /></form>',
      emits: ['submit'],
    },
    ElFormItem: { template: '<div><slot /></div>' },
    ElSelect: { template: '<div><slot /></div>' },
    ElOption: { template: '<span />' },
    ElRadioGroup: { template: '<div><slot /></div>' },
    ElRadioButton: { template: '<button type="button"><slot /></button>' },
    ElInputNumber: { template: '<input />' },
    ElAlert: { template: '<div><slot /></div>' },
}))

import ExamHub from './ExamHub.vue'

const deferred = () => {
  let resolve
  let reject
  const promise = new Promise((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

const realPanelStubs = {
  'el-button': {
    props: ['disabled', 'loading', 'nativeType'],
    template: '<button :type="nativeType || \'button\'" :disabled="disabled"><slot /></button>',
  },
  'el-drawer': { template: '<div><slot /></div>' },
  'el-progress': { template: '<div />' },
  'el-form': {
    template: '<form @submit="$emit(\'submit\', $event)"><slot /></form>',
    emits: ['submit'],
  },
  'el-form-item': { template: '<div><slot /></div>' },
  'el-select': { template: '<div><slot /></div>' },
  'el-option': { template: '<span />' },
  ElOption: { template: '<span />' },
  'el-radio-group': { template: '<div><slot /></div>' },
  'el-radio-button': { template: '<button type="button"><slot /></button>' },
  'el-input-number': { template: '<input />' },
  'el-alert': { template: '<div><slot /></div>' },
  ExamQuestion: { template: '<div data-real-question />' },
  ExamAnswerSheet: { template: '<div data-real-answer-sheet />' },
}

describe('ExamHub real panel integration', () => {
  const wrappers = []

  beforeEach(() => {
    vi.clearAllMocks()
    mocks.mockPublicStart.mockResolvedValue({
      sessionId: 'guest-simulation-session',
      questions: [{ id: 1, title: '题目一' }],
    })
    document.body.innerHTML = ''
  })

  afterEach(() => {
    wrappers.splice(0).forEach((wrapper) => wrapper.unmount())
    vi.restoreAllMocks()
    document.body.innerHTML = ''
  })

  const settle = async () => {
    await flushPromises()
    await nextTick()
    await nextTick()
  }

  it('starts the real MockExamPanel session and emits the actual simulation mode', async () => {
    const wrapper = mount(ExamHub, {
      attachTo: document.body,
      props: { persona: { kind: 'GUEST' } },
      global: {
        stubs: {
          MockExamSetup: {
            props: ['subject', 'mode', 'questionCount', 'startQuestionNo', 'actionLabel'],
            template: '<button data-real-setup @click="$emit(\'start\', { subject, mode, questionCount, startQuestionNo })">{{ actionLabel }}</button>',
            emits: ['start'],
          },
          ExamWorkspace: { template: '<div data-real-workspace />' },
          ExamResult: { template: '<div data-real-result />' },
        },
      },
    })
    wrappers.push(wrapper)

    await wrapper.get('[data-testid="open-simulation-4"]').trigger('click')
    const setupButton = document.body.querySelector('[data-real-setup]')
    expect(setupButton).not.toBeNull()
    setupButton.click()
    await settle()

    expect(mocks.mockPublicStart).toHaveBeenCalledWith(expect.objectContaining({
      subject: 4,
      mode: 'SIMULATION',
      questionCount: 50,
    }), expect.objectContaining({ signal: expect.any(AbortSignal) }))
    expect(wrapper.emitted('start-simulation')).toEqual([[
      expect.objectContaining({ subject: 4, mode: 'SIMULATION', questionCount: 50 }),
    ]])
  })

  it('passes wrong-book context into the real session start while normalizing only the session mode', async () => {
    const wrapper = mount(ExamHub, {
      attachTo: document.body,
      props: { persona: { kind: 'GUEST' } },
      global: { stubs: realPanelStubs },
    })
    wrappers.push(wrapper)

    await wrapper.vm.openPractice(1, { mode: 'WRONG_BOOK', wrongCount: 7 })
    const dialog = () => document.body.querySelector('[role="dialog"]')
    dialog().querySelector('form').dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }))
    await settle()

    expect(mocks.mockPublicStart).toHaveBeenCalledWith({
      subject: 1,
      mode: 'RANDOM',
      questionCount: 7,
      startQuestionNo: 1,
      wrongBook: true,
    }, expect.objectContaining({ signal: expect.any(AbortSignal) }))
    expect(wrapper.emitted('start-practice')).toEqual([[
      expect.objectContaining({ mode: 'RANDOM', boundaryMode: 'WRONG_BOOK', wrongBook: true, wrongCount: 7 }),
    ]])
  })

  it('keeps the real active panel open after cancel and closes it after confirm', async () => {
    mocks.mockPublicStart.mockResolvedValue({
      sessionId: 'guest-active-session',
      questions: [{ id: 1, title: '题目一' }],
    })
    const wrapper = mount(ExamHub, {
      attachTo: document.body,
      props: { persona: { kind: 'GUEST' } },
      global: { stubs: realPanelStubs },
    })
    wrappers.push(wrapper)
    const setIntervalSpy = vi.spyOn(globalThis, 'setInterval')
    const clearIntervalSpy = vi.spyOn(globalThis, 'clearInterval')

    await wrapper.get('[data-testid="open-simulation-4"]').trigger('click')
    const dialog = () => document.body.querySelector('[role="dialog"]')
    dialog().querySelector('form').dispatchEvent(new Event('submit', { bubbles: true, cancelable: true }))
    await settle()

    expect(dialog().querySelector('.exam-workspace')).not.toBeNull()
    expect(setIntervalSpy).toHaveBeenCalled()
    expect(clearIntervalSpy).not.toHaveBeenCalled()

    const cancelConfirmation = deferred()
    mocks.confirm.mockReturnValueOnce(cancelConfirmation.promise)
    dialog().querySelector('[data-testid="close-focused-exam"]').click()
    await settle()
    expect(mocks.confirm).toHaveBeenCalledWith(
      '确定放弃本次考试吗？当前进度不会提交。',
      '放弃考试',
      expect.objectContaining({ confirmButtonText: '放弃', cancelButtonText: '继续答题' }),
    )
    expect(dialog()).not.toBeNull()
    cancelConfirmation.reject(new Error('cancel'))
    await settle()
    expect(dialog()).not.toBeNull()
    expect(clearIntervalSpy).not.toHaveBeenCalled()

    mocks.confirm.mockResolvedValueOnce(true)
    dialog().querySelector('[data-testid="close-focused-exam"]').click()
    await settle()
    expect(dialog()).toBeNull()
    expect(clearIntervalSpy).toHaveBeenCalled()
  })

  it('dynamically updates the focused dialog title when MockExamPanel switches to SMART_DRILL in-place', async () => {
    const wrapper = mount(ExamHub, {
      attachTo: document.body,
      props: { persona: { kind: 'GUEST' } },
      global: {
        stubs: {
          MockExamPanel: {
            emits: ['start', 'phase-change', 'mode-change', 'close'],
            template: `<div>
              <button data-testid="emit-start" @click="$emit('start', { subject: 1, mode: 'RANDOM', questionCount: 10 })">start</button>
              <button data-testid="emit-drill" @click="$emit('mode-change', 'SMART_DRILL')">drill</button>
            </div>`,
            setup(_, { expose }) {
              expose({ getPhase: () => 'RESULT', requestAbandon: vi.fn().mockResolvedValue(true) })
            },
          },
        },
      },
    })
    wrappers.push(wrapper)

    await wrapper.get('[data-testid="open-practice-1"]').trigger('click')
    await settle()

    const titleEl = () => document.body.querySelector('#focused-exam-title')
    expect(titleEl().textContent).toBe('科目一练习')

    document.body.querySelector('[data-testid="emit-start"]').click()
    await settle()
    expect(titleEl().textContent).toBe('科目一练习')

    document.body.querySelector('[data-testid="emit-drill"]').click()
    await settle()
    expect(titleEl().textContent).toBe('科目一 AI 靶向巩固')
  })
})

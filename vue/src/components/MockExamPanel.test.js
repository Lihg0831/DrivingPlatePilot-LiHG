import { readFileSync } from 'node:fs'
import { nextTick, reactive } from 'vue'
import { mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  useMockExamSession: vi.fn(),
  messageError: vi.fn(),
  messageInfo: vi.fn(),
  confirm: vi.fn(),
  mockStart: vi.fn(),
  mockPublicStart: vi.fn(),
  mockProgress: vi.fn(),
  mockSubmit: vi.fn(),
  mockQuestionAction: vi.fn(),
}))

vi.mock('@/features/mock/useMockExamSession', () => ({
  useMockExamSession: mocks.useMockExamSession,
}))

vi.mock('element-plus', () => ({
  ElMessage: { error: mocks.messageError, info: mocks.messageInfo },
  ElMessageBox: { confirm: mocks.confirm },
}))

vi.mock('@/api/biz', () => ({
  mockCheck: vi.fn(),
  mockPublicCheck: vi.fn(),
  mockPublicStart: mocks.mockPublicStart,
  mockPublicSubmit: vi.fn(),
  mockQuestionAction: mocks.mockQuestionAction,
  mockProgress: mocks.mockProgress,
  mockPublicProgress: vi.fn(),
  mockStart: mocks.mockStart,
  mockSubmit: mocks.mockSubmit,
}))

import MockExamPanel from './MockExamPanel.vue'

const stubs = {
  MockExamSetup: {
    name: 'MockExamSetup',
    props: ['subject', 'mode', 'questionCount', 'startQuestionNo', 'actionLabel'],
    template: `<div>
      <span data-action-label>{{ actionLabel }}</span>
      <button data-setup @click="$emit('start', { subject: 1, mode: 'RANDOM', questionCount: 2, startQuestionNo: 1 })">开始</button>
      <button data-simulation-start @click="$emit('start', { subject: 1, mode: 'SIMULATION', questionCount: 100, startQuestionNo: 1 })">实战开始</button>
    </div>`,
    emits: ['start'],
  },
  ExamWorkspace: {
    template: `<div data-workspace>
      <button data-update-answer @click="$emit('update-answer', 'B')" />
      <button data-previous @click="$emit('previous')" />
      <button data-confirm @click="$emit('confirm')" />
      <button data-next @click="$emit('next')" />
      <button data-jump @click="$emit('jump', 1)" />
      <button data-retry @click="$emit('retry')" />
      <button data-favorite @click="$emit('toggle-favorite')" />
      <button data-marked @click="$emit('toggle-marked')" />
      <button data-abandon @click="$emit('abandon')" />
    </div>`,
    emits: ['update-answer', 'previous', 'confirm', 'next', 'jump', 'retry', 'toggle-favorite', 'toggle-marked', 'abandon'],
  },
  ExamResult: { template: '<div data-result><button data-restart @click="$emit(\'restart\')" /><button data-close @click="$emit(\'close\')" /></div>', emits: ['restart', 'close'] },
}

const deferred = () => {
  let resolve
  let reject
  const promise = new Promise((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

const createSession = () => {
  const state = reactive({
    phase: 'SETUP', subject: 1, mode: 'RANDOM', error: null, questions: [],
    currentIndex: 0, answers: {}, confirmed: {}, feedbackByQuestion: {},
    favoriteByQuestion: {}, markedByQuestion: {}, submitting: false, checking: false,
    startedMode: 'RANDOM', remainingSec: 0, result: null, submissionFailed: false,
  })
  return {
    state,
    start: vi.fn(),
    selectAnswer: vi.fn(),
    previous: vi.fn(),
    confirmAnswer: vi.fn(),
    next: vi.fn(),
    jumpTo: vi.fn(),
    retryCurrent: vi.fn(),
    toggleFavorite: vi.fn(),
    toggleMarked: vi.fn(),
    abandon: vi.fn(),
  }
}

const createActiveSession = (overrides = {}) => ({
  ...(() => {
    const session = createSession()
    session.state = reactive({
      ...session.state,
      phase: 'ACTIVE',
      startedMode: 'SIMULATION',
      sessionId: 'active-session',
      questions: [{ id: 1, title: '题目1' }, { id: 2, title: '题目2' }],
      ...overrides,
    })
    return session
  })(),
})

describe('MockExamPanel', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    mocks.confirm.mockResolvedValue(true)
  })

  it('uses the session start method and routes setup, active, and result phases', async () => {
    const session = createSession()
    mocks.useMockExamSession.mockReturnValue(session)
    const wrapper = mount(MockExamPanel, { props: { subject: 1 }, global: { stubs } })

    await wrapper.get('[data-setup]').trigger('click')
    expect(session.start).toHaveBeenCalledWith({ subject: 1, mode: 'RANDOM', questionCount: 2, startQuestionNo: 1 })

    session.state.phase = 'ACTIVE'
    await nextTick()
    expect(wrapper.find('[data-workspace]').exists()).toBe(true)

    session.state.phase = 'RESULT'
    await nextTick()
    expect(wrapper.find('[data-result]').exists()).toBe(true)
  })

  it('passes focus start configuration to setup and uses the simulation action label', () => {
    const session = createSession()
    mocks.useMockExamSession.mockReturnValue(session)
    const wrapper = mount(MockExamPanel, {
      props: { subject: 4, focusMode: true, startConfig: { subject: 4, mode: 'SIMULATION', questionCount: 50, startQuestionNo: 1 } },
      global: { stubs },
    })

    const setup = wrapper.findComponent({ name: 'MockExamSetup' })
    expect(setup.props()).toMatchObject({ subject: 4, mode: 'SIMULATION', questionCount: 50, actionLabel: '开始实战模拟' })
    expect(wrapper.get('[data-action-label]').text()).toBe('开始实战模拟')
  })

  it('injects a display-layer simulation fail callback with continue and terminate outcomes', async () => {
    const session = createSession()
    mocks.useMockExamSession.mockReturnValue(session)
    mount(MockExamPanel, { props: { subject: 1 }, global: { stubs } })

    const options = mocks.useMockExamSession.mock.calls[0][0]
    expect(options.onSimulationFail).toEqual(expect.any(Function))

    await expect(options.onSimulationFail({ progress: { wrongCount: 11 } })).resolves.toBe('continue')
    expect(mocks.confirm).toHaveBeenCalledWith(
      '当前已错 11 题，已低于90分及格线。是否继续答题？',
      '实战演练判负',
      expect.objectContaining({ confirmButtonText: '继续答题', cancelButtonText: '终止考试' }),
    )

    mocks.confirm.mockRejectedValueOnce(new Error('cancel'))
    await expect(options.onSimulationFail({ progress: { wrongCount: 12 } })).resolves.toBe('terminate')
    expect(mocks.messageInfo).toHaveBeenCalledWith('已终止考试')
    expect(session.abandon).not.toHaveBeenCalled()
  })

  it('forwards every workspace action through the Panel handlers with event payloads', async () => {
    const session = createSession()
    mocks.useMockExamSession.mockReturnValue(session)
    const wrapper = mount(MockExamPanel, { props: { subject: 1 }, global: { stubs } })
    session.state.phase = 'ACTIVE'
    await nextTick()

    await wrapper.get('[data-update-answer]').trigger('click')
    await wrapper.get('[data-previous]').trigger('click')
    await wrapper.get('[data-confirm]').trigger('click')
    await wrapper.get('[data-next]').trigger('click')
    await wrapper.get('[data-jump]').trigger('click')
    await wrapper.get('[data-retry]').trigger('click')
    await wrapper.get('[data-favorite]').trigger('click')
    await wrapper.get('[data-marked]').trigger('click')

    expect(session.selectAnswer).toHaveBeenCalledWith('B')
    expect(session.previous).toHaveBeenCalledOnce()
    expect(session.confirmAnswer).toHaveBeenCalledOnce()
    expect(session.next).toHaveBeenCalledOnce()
    expect(session.jumpTo).toHaveBeenCalledWith(1)
    expect(session.retryCurrent).toHaveBeenCalledOnce()
    expect(session.toggleFavorite).toHaveBeenCalledOnce()
    expect(session.toggleMarked).toHaveBeenCalledOnce()

    await wrapper.get('[data-abandon]').trigger('click')
    expect(session.abandon).toHaveBeenCalledOnce()
    expect(wrapper.emitted('close')).toHaveLength(1)
  })

  it('routes result restart and close through abandon and emits close once per action', async () => {
    const session = createSession()
    mocks.useMockExamSession.mockReturnValue(session)
    const wrapper = mount(MockExamPanel, { props: { subject: 1 }, global: { stubs } })
    session.state.phase = 'RESULT'
    await nextTick()

    await wrapper.get('[data-restart]').trigger('click')
    expect(session.abandon).toHaveBeenCalledOnce()
    expect(wrapper.emitted('close')).toBeUndefined()

    await wrapper.get('[data-close]').trigger('click')
    expect(session.abandon).toHaveBeenCalledTimes(2)
    expect(wrapper.emitted('close')).toHaveLength(1)
  })

  it('shows an Element Plus error when an active next handler rejects', async () => {
    const session = createSession()
    session.next.mockRejectedValue(new Error('当前操作失败'))
    mocks.useMockExamSession.mockReturnValue(session)
    const wrapper = mount(MockExamPanel, { props: { subject: 1 }, global: { stubs } })
    session.state.phase = 'ACTIVE'
    await nextTick()

    await wrapper.get('[data-next]').trigger('click')
    await vi.waitFor(() => expect(mocks.messageError).toHaveBeenCalledWith('当前操作失败'))
  })

  it('offers an explicit restart action after the session becomes invalid', () => {
    const session = createSession()
    session.state.error = '考试会话已过期，请重新开始'
    session.state.submissionFailed = true
    mocks.useMockExamSession.mockReturnValue(session)
    const wrapper = mount(MockExamPanel, { props: { subject: 1 }, global: { stubs } })

    expect(wrapper.get('[data-action-label]').text()).toBe('重新开始')
  })

  it('emits the actual normalized session start payload after a successful start', async () => {
    const session = createSession()
    session.start.mockImplementation(async (payload) => {
      session.state.subject = 4
      session.state.startedMode = 'SEQUENTIAL'
      session.state.phase = 'ACTIVE'
      return { ...payload, subject: 4, mode: 'SEQUENTIAL' }
    })
    mocks.useMockExamSession.mockReturnValue(session)
    const wrapper = mount(MockExamPanel, {
      props: { subject: 1, focusMode: true, startConfig: { subject: 1, mode: 'RANDOM' } },
      global: { stubs },
    })

    await wrapper.get('[data-setup]').trigger('click')
    expect(wrapper.emitted('start')).toEqual([[expect.objectContaining({ subject: 4, mode: 'SEQUENTIAL' })]])
  })

  it('exposes the confirmed abandon flow for an owning modal', async () => {
    const session = createActiveSession()
    mocks.useMockExamSession.mockReturnValue(session)
    const wrapper = mount(MockExamPanel, { props: { subject: 1 }, global: { stubs } })

    await wrapper.vm.requestAbandon()
    expect(mocks.confirm).toHaveBeenCalledOnce()
    expect(session.abandon).toHaveBeenCalledOnce()
  })

  it.each([
    ['confirm', 'confirmAnswer'],
    ['favorite', 'toggleFavorite'],
    ['marked', 'toggleMarked'],
  ])('shows an Element Plus error when the %s handler rejects', async (button, method) => {
    const session = createActiveSession()
    session[method].mockRejectedValue(new Error(`${button} failed`))
    mocks.useMockExamSession.mockReturnValue(session)
    const wrapper = mount(MockExamPanel, { props: { subject: 1 }, global: { stubs } })

    await wrapper.get(`[data-${button}]`).trigger('click')
    await vi.waitFor(() => expect(mocks.messageError).toHaveBeenCalledWith(`${button} failed`))
    expect(mocks.messageError).toHaveBeenCalledWith(expect.any(String))
  })

  it('does not show an expired progress error after the active session is abandoned', async () => {
    const pendingNext = deferred()
    const session = createActiveSession({ error: null })
    session.next.mockReturnValue(pendingNext.promise)
    mocks.useMockExamSession.mockReturnValue(session)
    const wrapper = mount(MockExamPanel, { props: { subject: 1 }, global: { stubs } })

    await wrapper.get('[data-next]').trigger('click')
    await wrapper.get('[data-abandon]').trigger('click')
    pendingNext.resolve(false)
    await nextTick()

    expect(mocks.messageError).not.toHaveBeenCalled()
    expect(wrapper.emitted('close')).toHaveLength(1)
  })

  it('does not surface a stale progress rejection through the real Panel handler chain', async () => {
    const pendingProgress = deferred()
    const oldSession = { sessionId: 'old-session', questions: [{ id: 1 }, { id: 2 }] }
    const newSession = { sessionId: 'new-session', questions: [{ id: 3 }, { id: 4 }] }
    mocks.mockStart.mockResolvedValueOnce(oldSession).mockResolvedValueOnce(newSession)
    mocks.mockProgress.mockReturnValue(pendingProgress.promise)
    const { useMockExamSession: realUseMockExamSession } = await vi.importActual('@/features/mock/useMockExamSession')
    let activeSession
    mocks.useMockExamSession.mockImplementation((options) => {
      activeSession = realUseMockExamSession(options)
      return activeSession
    })
    const wrapper = mount(MockExamPanel, { props: { subject: 1 }, global: { stubs } })

    await wrapper.get('[data-simulation-start]').trigger('click')
    activeSession.selectAnswer('A')
    const oldNext = wrapper.get('[data-next]').trigger('click')
    await vi.waitFor(() => expect(mocks.mockProgress).toHaveBeenCalledOnce())
    await activeSession.start({ mode: 'SIMULATION' })
    pendingProgress.reject(new Error('旧进度请求失败'))

    await oldNext
    await vi.waitFor(() => expect(activeSession.state.sessionId).toBe('new-session'))
    expect(mocks.messageError).not.toHaveBeenCalled()
    expect(activeSession.state.error).toBeNull()
  })

  it('ends an existing guest session when identity changes instead of using private APIs', async () => {
    mocks.mockPublicStart.mockResolvedValue({ sessionId: 'guest-session', questions: [{ id: 1, title: '题目1' }] })
    mocks.mockStart.mockResolvedValue({ sessionId: 'student-session', questions: [{ id: 2, title: '题目2' }] })
    mocks.mockQuestionAction.mockResolvedValue({})
    const { useMockExamSession: realUseMockExamSession } = await vi.importActual('@/features/mock/useMockExamSession')
    let activeSession
    mocks.useMockExamSession.mockImplementation((options) => {
      activeSession = realUseMockExamSession(options)
      return activeSession
    })
    const wrapper = mount(MockExamPanel, { props: { guest: true, subject: 1 }, global: { stubs } })

    await wrapper.get('[data-setup]').trigger('click')
    expect(mocks.mockPublicStart).toHaveBeenCalledOnce()

    await wrapper.setProps({ guest: false })
    expect(activeSession.state.phase).toBe('SETUP')
    expect(activeSession.state.sessionId).toBe('')
    expect(activeSession.state.error).toContain('登录状态')
    await expect(activeSession.toggleFavorite()).resolves.toBe(false)
    expect(mocks.mockQuestionAction).not.toHaveBeenCalled()

    await wrapper.get('[data-setup]').trigger('click')
    expect(mocks.mockStart).toHaveBeenCalledOnce()
    expect(mocks.mockPublicStart).toHaveBeenCalledOnce()
  })

  it('ends an active student session when the account identity key changes', async () => {
    mocks.mockStart.mockResolvedValue({ sessionId: 'student-a-session', questions: [{ id: 1, title: '题目1' }] })
    mocks.mockQuestionAction.mockResolvedValue({})
    const { useMockExamSession: realUseMockExamSession } = await vi.importActual('@/features/mock/useMockExamSession')
    let activeSession
    mocks.useMockExamSession.mockImplementation((options) => {
      activeSession = realUseMockExamSession(options)
      return activeSession
    })
    const wrapper = mount(MockExamPanel, { props: { guest: false, identityKey: 'student-a', subject: 1 }, global: { stubs } })

    await wrapper.get('[data-setup]').trigger('click')
    expect(mocks.mockStart).toHaveBeenCalledOnce()

    await wrapper.setProps({ identityKey: 'student-b' })
    expect(activeSession.state.phase).toBe('SETUP')
    expect(activeSession.state.sessionId).toBe('')
    expect(activeSession.state.error).toContain('登录状态')
    await expect(activeSession.toggleFavorite()).resolves.toBe(false)
    expect(mocks.mockQuestionAction).not.toHaveBeenCalled()
  })

  it('bridges dual-theme --exam-* tokens: warm parchment/emerald defaults outside .ws-root and Precision Zinc Studio light/dark overrides inside .ws-root', () => {
    const tailwindCss = readFileSync('src/assets/css/tailwind.css', 'utf8')
    const panelSource = readFileSync('src/components/MockExamPanel.vue', 'utf8')
    const subcomponents = [
      'src/components/mock/MockExamSetup.vue',
      'src/components/mock/ExamWorkspace.vue',
      'src/components/mock/ExamQuestion.vue',
      'src/components/mock/ExamAnswerSheet.vue',
      'src/components/mock/ExamFeedback.vue',
      'src/components/mock/ExamResult.vue',
    ]

    expect(tailwindCss).toContain('--exam-surface: var(--ws-surface)')
    expect(tailwindCss).toContain('--exam-primary: var(--ws-primary)')
    expect(panelSource).toContain('--exam-primary')
    expect(panelSource).toContain('--hp-green')
    expect(panelSource).toContain('#0e6b4b')
    expect(panelSource).toContain('#fffdf9')
    expect(panelSource).toContain('--el-color-error-light-9')
    expect(panelSource).toContain('--el-color-danger-light-9')

    for (const file of subcomponents) {
      const source = readFileSync(file, 'utf8')
      expect(source, `${file} should consume semantic --exam-* tokens`).toContain('var(--exam-')
    }
  })

  it('suppresses duplicate ElMessage.error when errors are already handled by the API interceptor', async () => {
    const handled = Object.assign(new Error('服务已由拦截器提示'), { __handledByInterceptor: true })
    const session = createActiveSession()
    session.start.mockRejectedValueOnce(handled)
    session.confirmAnswer.mockRejectedValueOnce(handled)
    session.next.mockRejectedValueOnce(handled)
    session.toggleFavorite.mockRejectedValueOnce(handled)
    session.toggleMarked.mockRejectedValueOnce(handled)
    mocks.useMockExamSession.mockReturnValue(session)

    const wrapper = mount(MockExamPanel, { props: { subject: 1 }, global: { stubs } })

    await wrapper.get('[data-confirm]').trigger('click')
    await wrapper.get('[data-next]').trigger('click')
    await wrapper.get('[data-favorite]').trigger('click')
    await wrapper.get('[data-marked]').trigger('click')
    await nextTick()

    session.state.phase = 'SETUP'
    await nextTick()
    await wrapper.get('[data-setup]').trigger('click')
    await nextTick()

    // Also cover session.start() catching an interceptor-handled error and setting state.errorHandled
    mocks.mockStart.mockRejectedValueOnce(handled)
    const { useMockExamSession: realUseMockExamSession } = await vi.importActual('@/features/mock/useMockExamSession')
    mocks.useMockExamSession.mockImplementation((options) => realUseMockExamSession(options))
    const realWrapper = mount(MockExamPanel, { props: { subject: 1 }, global: { stubs } })
    await realWrapper.get('[data-setup]').trigger('click')
    await nextTick()

    expect(mocks.messageError).not.toHaveBeenCalled()
  })

  it('AC-UI-02: emits phase-change on mount and whenever state.phase transitions', async () => {
    const session = createSession()
    mocks.useMockExamSession.mockReturnValue(session)

    const wrapper = mount(MockExamPanel, { props: { subject: 1 }, global: { stubs } })

    expect(wrapper.emitted('phase-change')).toEqual([['SETUP']])

    session.state.phase = 'ACTIVE'
    await nextTick()
    session.state.phase = 'RESULT'
    await nextTick()

    expect(wrapper.emitted('phase-change')).toEqual([['SETUP'], ['ACTIVE'], ['RESULT']])
  })

  it('handles start-targeted-drill from ExamResult in-place, clears wrongBook/boundaryMode, and emits mode-change SMART_DRILL', async () => {
    const session = createSession()
    session.state.phase = 'RESULT'
    session.state.wrongBook = true
    session.state.boundaryMode = 'WRONG_BOOK'
    session.start.mockImplementation(async (payload) => {
      session.state.subject = payload.subject
      session.state.startedMode = payload.mode
      session.state.phase = 'ACTIVE'
      return { sessionId: 'drill-sess', questions: [{ id: 10 }] }
    })
    mocks.useMockExamSession.mockReturnValue(session)

    const resultStubs = {
      ...stubs,
      ExamResult: {
        props: ['reviewEnabled', 'guest', 'sessionId', 'subject'],
        emits: ['restart', 'close', 'start-targeted-drill', 'practice-similar'],
        template: '<div data-result :data-review-enabled="String(reviewEnabled)"><button data-targeted-drill @click="$emit(\'start-targeted-drill\', { subject: 1, mode: \'SMART_DRILL\', questionCount: 10, seedQuestionIds: [11, 12] })" /></div>',
      },
    }
    const wrapper = mount(MockExamPanel, {
      props: { subject: 1, guest: true, startConfig: { subject: 1, mode: 'RANDOM', wrongBook: true, boundaryMode: 'WRONG_BOOK' } },
      global: { stubs: resultStubs },
    })
    await nextTick()

    expect(wrapper.get('[data-result]').attributes('data-review-enabled')).toBe('true')
    await wrapper.get('[data-targeted-drill]').trigger('click')
    await nextTick()

    expect(session.start).toHaveBeenCalledWith(expect.objectContaining({
      subject: 1,
      mode: 'SMART_DRILL',
      questionCount: 10,
      seedQuestionIds: [11, 12],
      wrongBook: false,
      boundaryMode: null,
    }))
    expect(wrapper.emitted('mode-change')).toEqual([['SMART_DRILL']])
  })
})

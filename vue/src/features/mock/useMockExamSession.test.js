import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, ref } from 'vue'
import { mount } from '@vue/test-utils'
import { useMockExamSession } from './useMockExamSession'

const question = (id, qType = 1) => ({
  id,
  qType,
  title: `题目${id}`,
  optionA: '选项 A',
  optionB: '选项 B',
})

const startApi = (questions, actions = {}) => vi.fn().mockResolvedValue({
  sessionId: 'session-1',
  expiresAt: null,
  questions,
  actions,
})

const deferred = () => {
  let resolve
  let reject
  const promise = new Promise((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

beforeEach(() => localStorage.clear())
afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
})

describe('useMockExamSession', () => {
  it('sends only the backend wrongBook flag while retaining boundary metadata in session state', async () => {
    const start = startApi([question(1)])
    const session = useMockExamSession({ guest: false, subject: 1, api: { start, check: vi.fn(), submit: vi.fn() } })

    await session.start({ mode: 'RANDOM', boundaryMode: 'WRONG_BOOK', wrongBook: true, wrongCount: 7 })

    expect(start).toHaveBeenCalledWith({
      subject: 1, mode: 'RANDOM', questionCount: 10, startQuestionNo: 1, wrongBook: true,
    }, expect.objectContaining({ signal: expect.any(AbortSignal) }))
    expect(session.state).toMatchObject({ boundaryMode: 'WRONG_BOOK', wrongBook: true, wrongCount: 7 })
  })

  it('keeps sequential mode when starting a wrong-book session', async () => {
    const start = startApi([question(1)])
    const session = useMockExamSession({ guest: false, subject: 1, api: { start, check: vi.fn(), submit: vi.fn() } })

    await session.start({ mode: 'SEQUENTIAL', boundaryMode: 'WRONG_BOOK', wrongBook: true })

    expect(start).toHaveBeenCalledWith({
      subject: 1, mode: 'SEQUENTIAL', questionCount: 10, startQuestionNo: 1, wrongBook: true,
    }, expect.objectContaining({ signal: expect.any(AbortSignal) }))
    expect(session.state.boundaryMode).toBe('WRONG_BOOK')
  })

  it('keeps an in-flight submit as the timeout submission instead of losing its result', async () => {
    vi.useFakeTimers()
    const pendingSubmit = deferred()
    const submit = vi.fn().mockReturnValue(pendingSubmit.promise)
    const session = useMockExamSession({ guest: true, subject: 1, api: {
      start: startApi([question(1)]), progress: vi.fn().mockResolvedValue({ failed: false }), submit, check: vi.fn(),
    } })
    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    const ordinary = session.submit()
    await vi.waitFor(() => expect(submit).toHaveBeenCalledOnce())
    await vi.advanceTimersByTimeAsync(45 * 60 * 1000)
    expect(submit).toHaveBeenCalledOnce()
    pendingSubmit.resolve({ score: 88 })
    await expect(ordinary).resolves.toEqual({ score: 88 })
    expect(session.state.phase).toBe('RESULT')
    expect(session.state.submitting).toBe(false)
  })

  it('starts a timeout submit when an ordinary submit is waiting for progress that rejects', async () => {
    vi.useFakeTimers()
    const pendingProgress = deferred()
    const progress = vi.fn().mockReturnValue(pendingProgress.promise)
    const submit = vi.fn().mockResolvedValue({ score: 80 })
    const session = useMockExamSession({ guest: true, subject: 1, api: {
      start: startApi([question(1)]), progress, submit, check: vi.fn(),
    } })

    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    const ordinary = session.submit()
    await vi.waitFor(() => expect(progress).toHaveBeenCalledOnce())
    await vi.advanceTimersByTimeAsync(45 * 60 * 1000)
    await vi.waitFor(() => expect(submit).toHaveBeenCalledOnce())

    pendingProgress.reject(new Error('进度请求已过期'))
    await ordinary.catch(() => {})
    await vi.waitFor(() => expect(session.state.phase).toBe('RESULT'))
    expect(session.state.result).toEqual({ score: 80 })
    expect(session.state.submitting).toBe(false)
    expect(submit).toHaveBeenCalledOnce()
  })

  it('starts a timeout submit when an ordinary submit is waiting for progress that resolves', async () => {
    vi.useFakeTimers()
    const pendingProgress = deferred()
    const progress = vi.fn().mockReturnValue(pendingProgress.promise)
    const submit = vi.fn().mockResolvedValue({ score: 81 })
    const session = useMockExamSession({ guest: true, subject: 1, api: {
      start: startApi([question(1)]), progress, submit, check: vi.fn(),
    } })

    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    const ordinary = session.submit()
    await vi.waitFor(() => expect(progress).toHaveBeenCalledOnce())
    await vi.advanceTimersByTimeAsync(45 * 60 * 1000)
    await vi.waitFor(() => expect(submit).toHaveBeenCalledOnce())

    pendingProgress.resolve({ failed: false })
    await ordinary
    await vi.waitFor(() => expect(session.state.phase).toBe('RESULT'))
    expect(session.state.result).toEqual({ score: 81 })
    expect(session.state.submitting).toBe(false)
    expect(submit).toHaveBeenCalledOnce()
  })

  it('aborts a pending progress request when timeout starts automatic submit', async () => {
    vi.useFakeTimers()
    const pendingProgress = deferred()
    let progressOptions
    const progress = vi.fn((payload, options) => {
      progressOptions = options
      return pendingProgress.promise
    })
    const submit = vi.fn().mockResolvedValue({ score: 83 })
    const session = useMockExamSession({ guest: true, subject: 1, api: {
      start: startApi([question(1)]), progress, submit, check: vi.fn(),
    } })

    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    const ordinary = session.submit()
    await vi.waitFor(() => expect(progress).toHaveBeenCalledOnce())

    await vi.advanceTimersByTimeAsync(45 * 60 * 1000)

    expect(progressOptions.signal).toBeInstanceOf(AbortSignal)
    expect(progressOptions.signal.aborted).toBe(true)
    await vi.waitFor(() => expect(submit).toHaveBeenCalledOnce())
    pendingProgress.reject(new Error('进度请求被取消'))
    await ordinary.catch(() => {})
    await vi.waitFor(() => expect(session.state.phase).toBe('RESULT'))
    expect(session.state.result).toEqual({ score: 83 })
  })

  it('reuses an ordinary submitApi request when timeout occurs and preserves its result', async () => {
    vi.useFakeTimers()
    const pendingSubmit = deferred()
    const submit = vi.fn().mockReturnValue(pendingSubmit.promise)
    const session = useMockExamSession({ guest: true, subject: 1, api: {
      start: startApi([question(1)]), progress: vi.fn().mockResolvedValue({ failed: false }), submit, check: vi.fn(),
    } })

    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    const ordinary = session.submit()
    await vi.waitFor(() => expect(submit).toHaveBeenCalledOnce())
    await vi.advanceTimersByTimeAsync(45 * 60 * 1000)
    expect(submit).toHaveBeenCalledOnce()

    pendingSubmit.resolve({ score: 82 })
    await expect(ordinary).resolves.toEqual({ score: 82 })
    expect(session.state.phase).toBe('RESULT')
    expect(session.state.submitting).toBe(false)
  })

  it('keeps a reused ordinary submitApi failure active after timeout', async () => {
    vi.useFakeTimers()
    const pendingSubmit = deferred()
    const submit = vi.fn().mockReturnValue(pendingSubmit.promise)
    const session = useMockExamSession({ guest: true, subject: 1, api: {
      start: startApi([question(1)]), progress: vi.fn().mockResolvedValue({ failed: false }), submit, check: vi.fn(),
    } })

    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    const ordinary = session.submit()
    await vi.waitFor(() => expect(submit).toHaveBeenCalledOnce())
    await vi.advanceTimersByTimeAsync(45 * 60 * 1000)

    pendingSubmit.reject(new Error('交卷请求失败'))
    await expect(ordinary).rejects.toThrow('交卷请求失败')
    expect(session.state.phase).toBe('ACTIVE')
    expect(session.state.submissionFailed).toBe(false)
    expect(session.state.error).toBe('交卷请求失败')
    expect(session.state.submitting).toBe(false)
    expect(submit).toHaveBeenCalledOnce()
  })

  it('serializes mixed next and submit calls without moving twice or submitting twice', async () => {
    const pendingProgress = deferred()
    const progress = vi.fn().mockReturnValue(pendingProgress.promise)
    const submit = vi.fn().mockResolvedValue({ score: 90 })
    const session = useMockExamSession({ guest: true, subject: 1, api: {
      start: startApi([question(1), question(2)]), progress, submit, check: vi.fn(),
    } })
    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    session.jumpTo(1)
    session.selectAnswer('B')
    session.jumpTo(0)
    const next = session.next()
    const direct = session.submit()
    await vi.waitFor(() => expect(progress).toHaveBeenCalledOnce())
    pendingProgress.resolve({ failed: false })
    await Promise.all([next, direct])
    expect(session.state.currentIndex).toBe(1)
    expect(submit).not.toHaveBeenCalled()
  })

  it('shares an in-flight submit with next without moving or submitting again', async () => {
    const pendingSubmit = deferred()
    const submit = vi.fn().mockReturnValue(pendingSubmit.promise)
    const session = useMockExamSession({ guest: true, subject: 1, api: {
      start: startApi([question(1), question(2)]), progress: vi.fn().mockResolvedValue({ failed: false }), submit, check: vi.fn(),
    } })
    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    session.jumpTo(1)
    session.selectAnswer('B')
    session.jumpTo(0)

    const direct = session.submit()
    await vi.waitFor(() => expect(submit).toHaveBeenCalledOnce())
    const next = session.next()

    expect(session.state.currentIndex).toBe(0)
    pendingSubmit.resolve({ score: 90 })
    await expect(Promise.all([direct, next])).resolves.toEqual(expect.arrayContaining([
      expect.objectContaining({ score: 90 }),
    ]))
    expect(session.state.currentIndex).toBe(0)
    expect(submit).toHaveBeenCalledOnce()
  })

  it('clears the progress gate when the simulation fail callback throws and allows retry', async () => {
    const progress = vi.fn()
      .mockResolvedValueOnce({ failed: true, wrongCount: 11 })
      .mockResolvedValueOnce({ failed: false })
    const onSimulationFail = vi.fn().mockRejectedValueOnce(new Error('确认框异常'))
    const session = useMockExamSession({ guest: true, subject: 1, onSimulationFail, api: {
      start: startApi([question(1), question(2)]), progress, submit: vi.fn(), check: vi.fn(),
    } })
    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    await expect(session.next()).rejects.toThrow('确认框异常')
    expect(session.state.phase).toBe('ACTIVE')
    await expect(session.next()).resolves.toMatchObject({ id: 2 })
    expect(progress).toHaveBeenCalledTimes(2)
  })

  it('invalidates pending navigation when timeout submission succeeds', async () => {
    vi.useFakeTimers()
    const pendingProgress = deferred()
    const progress = vi.fn().mockReturnValue(pendingProgress.promise)
    const submit = vi.fn().mockResolvedValue({ score: 80 })
    const onSimulationFail = vi.fn()
    const session = useMockExamSession({ guest: true, subject: 1, onSimulationFail, api: {
      start: startApi([question(1), question(2)]), progress, submit, check: vi.fn(),
    } })
    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    const pendingNext = session.next()
    await vi.waitFor(() => expect(progress).toHaveBeenCalledOnce())
    await vi.advanceTimersByTimeAsync(45 * 60 * 1000)
    await vi.waitFor(() => expect(session.state.phase).toBe('RESULT'))
    pendingProgress.resolve({ failed: true, wrongCount: 11 })
    await expect(pendingNext).resolves.toBe(false)
    expect(session.state.phase).toBe('RESULT')
    expect(session.state.result).toEqual({ score: 80 })
    expect(session.state.currentIndex).toBe(0)
    expect(onSimulationFail).not.toHaveBeenCalled()
  })
  it('does not let an old next completion clear a new session next lock', async () => {
    const oldProgress = deferred()
    const progress = vi.fn().mockReturnValueOnce(oldProgress.promise).mockResolvedValue({ failed: false })
    const start = vi.fn()
      .mockResolvedValueOnce({ sessionId: 'old', questions: [question(1), question(2)] })
      .mockResolvedValueOnce({ sessionId: 'new', questions: [question(3), question(4)] })
    const session = useMockExamSession({ guest: true, subject: 1, api: { start, progress, submit: vi.fn(), check: vi.fn() } })
    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    const oldNext = session.next()
    await vi.waitFor(() => expect(progress).toHaveBeenCalledOnce())
    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('B')
    const newNext = session.next()
    oldProgress.resolve({ failed: false })
    await oldNext
    expect(progress).toHaveBeenCalledTimes(2)
    await newNext
    expect(session.state.currentIndex).toBe(1)
  })

  it('keeps the new progress gate when an old session request resolves', async () => {
    const oldProgress = deferred()
    const newProgress = deferred()
    const progress = vi.fn().mockReturnValueOnce(oldProgress.promise).mockReturnValueOnce(newProgress.promise)
    const start = vi.fn()
      .mockResolvedValueOnce({ sessionId: 'old', questions: [question(1), question(2)] })
      .mockResolvedValueOnce({ sessionId: 'new', questions: [question(3), question(4)] })
    const session = useMockExamSession({ guest: true, subject: 1, api: { start, progress, submit: vi.fn(), check: vi.fn() } })
    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    const oldNext = session.next()
    await vi.waitFor(() => expect(progress).toHaveBeenCalledOnce())
    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('B')
    const newNext = session.next()
    await vi.waitFor(() => expect(progress).toHaveBeenCalledTimes(2))
    oldProgress.resolve({ failed: false })
    await oldNext
    newProgress.resolve({ failed: false })
    await newNext
    expect(progress).toHaveBeenCalledTimes(2)
  })
  it('shares one progress request when next is invoked concurrently', async () => {
    const pending = deferred()
    const progress = vi.fn().mockReturnValue(pending.promise)
    const session = useMockExamSession({ guest: true, subject: 1, api: {
      start: startApi([question(1), question(2), question(3)]), progress, submit: vi.fn(), check: vi.fn(),
    } })
    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    const first = session.next()
    const second = session.next()
    await vi.waitFor(() => expect(progress).toHaveBeenCalledOnce())
    pending.resolve({ failed: false })
    await expect(Promise.all([first, second])).resolves.toEqual(expect.arrayContaining([expect.objectContaining({ id: 2 })]))
    expect(progress).toHaveBeenCalledOnce()
  })

  it('shares progress and submit when direct submit is invoked concurrently', async () => {
    const pendingProgress = deferred()
    const progress = vi.fn().mockReturnValue(pendingProgress.promise)
    const submit = vi.fn().mockResolvedValue({ score: 90 })
    const session = useMockExamSession({ guest: true, subject: 1, api: {
      start: startApi([question(1)]), progress, submit, check: vi.fn(),
    } })
    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    const first = session.submit()
    const second = session.submit()
    await vi.waitFor(() => expect(progress).toHaveBeenCalledOnce())
    pendingProgress.resolve({ failed: false })
    await Promise.all([first, second])
    expect(progress).toHaveBeenCalledOnce()
    expect(submit).toHaveBeenCalledOnce()
  })

  it('clears the progress gate after failure so the active session can retry', async () => {
    const progress = vi.fn()
      .mockRejectedValueOnce(new Error('进度暂不可用'))
      .mockResolvedValueOnce({ failed: false })
    const submit = vi.fn().mockResolvedValue({ score: 90 })
    const session = useMockExamSession({ guest: true, subject: 1, api: {
      start: startApi([question(1)]), progress, submit, check: vi.fn(),
    } })
    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    await expect(session.submit()).rejects.toThrow('进度暂不可用')
    expect(session.state.phase).toBe('ACTIVE')
    await session.submit()
    expect(progress).toHaveBeenCalledTimes(2)
    expect(submit).toHaveBeenCalledOnce()
  })

  it('starts practice, checks the answer, and clears confirmation after a change', async () => {
    const check = vi.fn().mockResolvedValue({
      questionId: 1, userAnswer: 'A', correct: true, correctAnswer: 'A', analysis: '解析',
    })
    const session = useMockExamSession({
      guest: true,
      subject: 1,
      api: { start: startApi([question(1), question(2)]), check, submit: vi.fn() },
    })

    await session.start({ mode: 'RANDOM', questionCount: 2 })
    expect(session.state.phase).toBe('ACTIVE')
    session.selectAnswer('A')
    await session.confirmAnswer()
    expect(check).toHaveBeenCalledWith(expect.objectContaining({
      sessionId: 'session-1', subject: 1, questionId: 1, userAnswer: 'A',
    }), expect.objectContaining({ signal: expect.any(AbortSignal) }))
    expect(session.state.feedbackByQuestion[1].correct).toBe(true)
    expect(session.state.confirmed[1]).toBe(true)

    session.selectAnswer('B')
    expect(session.state.confirmed[1]).toBe(false)
    expect(session.state.feedbackByQuestion[1]).toBeUndefined()
  })

  it('does not check simulation answers and starts a 45-minute timer', async () => {
    vi.useFakeTimers()
    const check = vi.fn()
    const submit = vi.fn().mockResolvedValue({ score: 100 })
    const session = useMockExamSession({
      guest: true,
      subject: 4,
      api: { start: startApi([question(1)]), check, submit },
    })

    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    await session.confirmAnswer()
    expect(check).not.toHaveBeenCalled()
    expect(session.state.remainingSec).toBe(45 * 60)
    vi.advanceTimersByTime(1000)
    expect(session.state.remainingSec).toBe(45 * 60 - 1)
    session.abandon()
    expect(session.state.remainingSec).toBe(0)
  })

  it('checks simulation progress before advancing and only prompts once after a failure', async () => {
    const progress = vi.fn().mockResolvedValue({ failed: true, wrongCount: 11 })
    const onSimulationFail = vi.fn().mockResolvedValue('continue')
    const session = useMockExamSession({
      guest: true,
      subject: 1,
      onSimulationFail,
      api: { start: startApi([question(1), question(2), question(3)]), progress, check: vi.fn(), submit: vi.fn() },
    })

    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    await expect(session.next()).resolves.toMatchObject({ id: 2 })

    expect(progress).toHaveBeenCalledOnce()
    expect(progress).toHaveBeenCalledWith({
      sessionId: 'session-1',
      subject: 1,
      answers: [{ questionId: 1, userAnswer: 'A' }],
    }, expect.objectContaining({ signal: expect.any(AbortSignal) }))
    expect(onSimulationFail).toHaveBeenCalledWith(expect.objectContaining({
      progress: { failed: true, wrongCount: 11 },
    }))

    session.selectAnswer('B')
    await expect(session.next()).resolves.toMatchObject({ id: 3 })
    expect(progress).toHaveBeenCalledOnce()
    expect(onSimulationFail).toHaveBeenCalledOnce()
  })

  it('returns to setup and does not submit when the simulation fail callback terminates', async () => {
    const progress = vi.fn().mockResolvedValue({ failed: true, wrongCount: 12 })
    const submit = vi.fn()
    const session = useMockExamSession({
      guest: true,
      subject: 4,
      onSimulationFail: vi.fn().mockResolvedValue('terminate'),
      api: { start: startApi([question(1), question(2)]), progress, check: vi.fn(), submit },
    })

    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    await expect(session.next()).resolves.toBe(false)

    expect(session.state.phase).toBe('SETUP')
    expect(session.state.sessionId).toBe('')
    expect(session.state.questions).toEqual([])
    expect(submit).not.toHaveBeenCalled()
  })

  it('keeps an active simulation recoverable and exposes progress errors without submitting', async () => {
    const progress = vi.fn().mockRejectedValue(new Error('进度服务不可用'))
    const submit = vi.fn()
    const session = useMockExamSession({
      guest: true,
      subject: 1,
      api: { start: startApi([question(1), question(2)]), progress, check: vi.fn(), submit },
    })

    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    await expect(session.next()).rejects.toThrow('进度服务不可用')

    expect(session.state.phase).toBe('ACTIVE')
    expect(session.state.currentIndex).toBe(0)
    expect(session.state.answers[1]).toBe('A')
    expect(session.state.error).toBe('进度服务不可用')
    expect(submit).not.toHaveBeenCalled()
  })

  it.each([
    '考试会话不存在或已失效',
    '考试会话已提交或已失效',
    '考试会话已提交或已过期，不能重复交卷',
    '考试会话已过期，请重新开始',
    '考试会话不属于当前用户',
  ])('returns to setup for identifiable submit session errors: %s', async (message) => {
    const submit = vi.fn().mockRejectedValue(new Error(message))
    const session = useMockExamSession({
      guest: true,
      subject: 4,
      api: { start: startApi([question(1)]), submit, check: vi.fn() },
    })

    await session.start({ mode: 'SEQUENTIAL', boundaryMode: 'WRONG_BOOK', wrongBook: true, wrongCount: 3 })
    session.selectAnswer('A')

    await expect(session.submit()).rejects.toThrow(message)
    expect(session.state).toMatchObject({
      phase: 'SETUP', sessionId: '', subject: 4, mode: 'SEQUENTIAL',
      boundaryMode: 'WRONG_BOOK', wrongBook: true, wrongCount: 3,
      submissionFailed: true, error: message,
    })
  })

  it('returns to setup for an identifiable check session error and cancels the active request', async () => {
    const check = vi.fn().mockRejectedValue(new Error('考试会话已过期，请重新开始'))
    const session = useMockExamSession({
      guest: true,
      subject: 1,
      api: { start: startApi([question(1)]), check, submit: vi.fn() },
    })

    await session.start({ mode: 'RANDOM' })
    session.selectAnswer('A')
    await expect(session.confirmAnswer()).rejects.toThrow('考试会话已过期，请重新开始')

    expect(session.state.phase).toBe('SETUP')
    expect(session.state.sessionId).toBe('')
    expect(session.state.questions).toEqual([])
    expect(session.state.submissionFailed).toBe(true)
  })

  it('returns to setup for an identifiable progress session error', async () => {
    const progress = vi.fn().mockRejectedValue(new Error('考试会话不存在或已失效'))
    const session = useMockExamSession({
      guest: true,
      subject: 1,
      api: { start: startApi([question(1), question(2)]), progress, submit: vi.fn(), check: vi.fn() },
    })

    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    await expect(session.next()).rejects.toThrow('考试会话不存在或已失效')

    expect(session.state.phase).toBe('SETUP')
    expect(session.state.sessionId).toBe('')
    expect(session.state.submissionFailed).toBe(true)
  })

  it('keeps an ordinary timeout submit failure active and retryable', async () => {
    vi.useFakeTimers()
    const pendingSubmit = deferred()
    const submit = vi.fn()
      .mockReturnValueOnce(pendingSubmit.promise)
      .mockResolvedValueOnce({ score: 90 })
    const session = useMockExamSession({
      guest: true,
      subject: 1,
      api: {
        start: startApi([question(1)]),
        progress: vi.fn().mockResolvedValue({ failed: false }),
        submit,
        check: vi.fn(),
      },
    })

    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    const firstSubmit = session.submit()
    await vi.waitFor(() => expect(submit).toHaveBeenCalledOnce())
    await vi.advanceTimersByTimeAsync(45 * 60 * 1000)
    pendingSubmit.reject(new Error('服务暂时不可用'))

    await expect(firstSubmit).rejects.toThrow('服务暂时不可用')
    expect(session.state).toMatchObject({
      phase: 'ACTIVE', answers: { 1: 'A' }, submissionFailed: false, error: '服务暂时不可用',
    })
    await expect(session.submit()).resolves.toMatchObject({ score: 90 })
    expect(submit).toHaveBeenCalledTimes(2)
  })

  it('keeps the complete setup configuration visible and reuses it after session expiry', async () => {
    const start = vi.fn().mockResolvedValue({ sessionId: 'session-1', questions: [question(1)] })
    const submit = vi.fn().mockRejectedValue(new Error('考试会话已过期，请重新开始'))
    const session = useMockExamSession({
      guest: true,
      subject: 4,
      api: { start, submit, check: vi.fn() },
    })
    const config = {
      subject: 4, mode: 'SEQUENTIAL', questionCount: 7, startQuestionNo: 3,
      boundaryMode: 'WRONG_BOOK', wrongBook: true, wrongCount: 2,
    }

    await session.start(config)
    expect(session.state).toMatchObject({
      subject: 4, mode: 'SEQUENTIAL', questionCount: 7, startQuestionNo: 3,
      boundaryMode: 'WRONG_BOOK', wrongBook: true, wrongCount: 2,
    })
    session.selectAnswer('A')
    await expect(session.submit()).rejects.toThrow('考试会话已过期，请重新开始')
    await session.start()

    expect(start).toHaveBeenLastCalledWith({
      subject: 4, mode: 'SEQUENTIAL', questionCount: 7, startQuestionNo: 3, wrongBook: true,
    }, expect.objectContaining({ signal: expect.any(AbortSignal) }))
  })

  it('aborts the active submit request when an identifiable session error resets the session', async () => {
    const pendingSubmit = deferred()
    let submitOptions
    const submit = vi.fn((payload, options) => {
      submitOptions = options
      return pendingSubmit.promise
    })
    const abort = vi.spyOn(AbortController.prototype, 'abort')
    const session = useMockExamSession({
      guest: true,
      subject: 1,
      api: { start: startApi([question(1)]), submit, check: vi.fn() },
    })

    await session.start({ mode: 'RANDOM' })
    session.selectAnswer('A')
    const submission = session.submit()
    await vi.waitFor(() => expect(submit).toHaveBeenCalledOnce())
    pendingSubmit.reject(new Error('考试会话不存在或已失效'))

    await expect(submission).rejects.toThrow('考试会话不存在或已失效')
    expect(submitOptions.signal).toBeInstanceOf(AbortSignal)
    expect(submitOptions.signal.aborted).toBe(true)
    expect(abort).toHaveBeenCalled()
  })

  it('passes a signal to start and aborts a superseded start request', async () => {
    const pendingStart = deferred()
    let startOptions
    const start = vi.fn()
      .mockImplementationOnce((payload, options) => {
        startOptions = options
        return pendingStart.promise
      })
      .mockResolvedValueOnce({ sessionId: 'session-2', questions: [question(2)] })
    const session = useMockExamSession({ guest: true, subject: 1, api: { start, check: vi.fn(), submit: vi.fn() } })

    const oldStart = session.start({ mode: 'RANDOM' })
    await vi.waitFor(() => expect(start).toHaveBeenCalledOnce())
    await session.start({ mode: 'SEQUENTIAL' })

    expect(startOptions.signal).toBeInstanceOf(AbortSignal)
    expect(startOptions.signal.aborted).toBe(true)
    pendingStart.resolve({ sessionId: 'session-1', questions: [question(1)] })
    await expect(oldStart).resolves.toBe(false)
    expect(session.state.sessionId).toBe('session-2')
  })

  it('aborts an active request when abandoning the session', async () => {
    const pendingSubmit = deferred()
    let submitOptions
    const submit = vi.fn((payload, options) => {
      submitOptions = options
      return pendingSubmit.promise
    })
    const session = useMockExamSession({
      guest: true,
      subject: 1,
      api: { start: startApi([question(1)]), submit, check: vi.fn() },
    })

    await session.start({ mode: 'RANDOM' })
    session.selectAnswer('A')
    const oldSubmit = session.submit()
    await vi.waitFor(() => expect(submit).toHaveBeenCalledOnce())

    session.abandon()

    expect(submitOptions.signal.aborted).toBe(true)
    pendingSubmit.resolve({ score: 100 })
    await expect(oldSubmit).resolves.toBe(false)
    expect(session.state.phase).toBe('SETUP')
    expect(session.state.result).toBeNull()
  })

  it('aborts an active request and ignores its result when the composable unmounts', async () => {
    const pendingStart = deferred()
    let startOptions
    const start = vi.fn((payload, options) => {
      startOptions = options
      return pendingStart.promise
    })
    let session
    const wrapper = mount(defineComponent({
      setup() {
        session = useMockExamSession({ guest: true, api: { start, check: vi.fn(), submit: vi.fn() } })
        return () => null
      },
    }))

    const oldStart = session.start({ mode: 'RANDOM' })
    await vi.waitFor(() => expect(start).toHaveBeenCalledOnce())

    wrapper.unmount()

    expect(startOptions.signal.aborted).toBe(true)
    pendingStart.resolve({ sessionId: 'old-session', questions: [question(1)] })
    await expect(oldStart).resolves.toBe(false)
    expect(session.state.phase).toBe('SETUP')
    expect(session.state.sessionId).toBe('')
  })

  it('invalidates a pending start when the guest identity changes', async () => {
    const identity = ref(true)
    const pendingStart = deferred()
    let startOptions
    const start = vi.fn((payload, options) => {
      startOptions = options
      return pendingStart.promise
    })
    const session = useMockExamSession({
      guest: identity,
      subject: 4,
      api: { start, check: vi.fn(), submit: vi.fn() },
    })

    const oldStart = session.start({ mode: 'SIMULATION', questionCount: 50 })
    await vi.waitFor(() => expect(start).toHaveBeenCalledOnce())

    identity.value = false

    expect(startOptions.signal.aborted).toBe(true)
    expect(session.state).toMatchObject({
      phase: 'SETUP', sessionId: '', subject: 4, mode: 'SIMULATION', questionCount: 50,
      submissionFailed: true,
    })
    expect(session.state.error).toContain('登录状态')
    pendingStart.resolve({ sessionId: 'old-session', questions: [question(1)] })
    await expect(oldStart).resolves.toBe(false)
    expect(session.state.sessionId).toBe('')
  })

  it('invalidates an active session when the authenticated identity key changes', async () => {
    const identityKey = ref('student-a')
    const session = useMockExamSession({
      guest: false,
      identityKey,
      subject: 1,
      api: { start: startApi([question(1)]), check: vi.fn(), submit: vi.fn() },
    })

    await session.start({ mode: 'RANDOM' })
    session.selectAnswer('A')
    identityKey.value = 'student-b'

    expect(session.state).toMatchObject({
      phase: 'SETUP', sessionId: '', questions: [], answers: {}, submissionFailed: true,
    })
    expect(session.state.error).toContain('登录状态')
  })

  it('keeps ordinary check network errors retryable in the active session', async () => {
    const check = vi.fn().mockRejectedValue(new Error('网络暂时不可用'))
    const session = useMockExamSession({
      guest: true,
      subject: 1,
      api: { start: startApi([question(1)]), check, submit: vi.fn() },
    })

    await session.start({ mode: 'RANDOM' })
    session.selectAnswer('A')
    await expect(session.confirmAnswer()).resolves.toBe(false)

    expect(session.state.phase).toBe('ACTIVE')
    expect(session.state.sessionId).toBe('session-1')
    expect(session.state.error).toBe('网络暂时不可用')
  })

  it('resolves an old next as false when its progress request rejects after abandon', async () => {
    const pendingProgress = deferred()
    const progress = vi.fn().mockReturnValue(pendingProgress.promise)
    const session = useMockExamSession({
      guest: true,
      subject: 1,
      api: { start: startApi([question(1), question(2)]), progress, check: vi.fn(), submit: vi.fn() },
    })

    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    const oldNext = session.next()
    await vi.waitFor(() => expect(progress).toHaveBeenCalledOnce())

    session.abandon()
    pendingProgress.reject(new Error('旧进度请求失败'))

    await expect(oldNext).resolves.toBe(false)
    expect(session.state.phase).toBe('SETUP')
    expect(session.state.error).toBeNull()
  })

  it('resolves an old submit as false when timeout invalidates its rejecting progress request', async () => {
    vi.useFakeTimers()
    const pendingProgress = deferred()
    const progress = vi.fn().mockReturnValue(pendingProgress.promise)
    const submit = vi.fn().mockResolvedValue({ score: 80 })
    const session = useMockExamSession({
      guest: true,
      subject: 1,
      api: { start: startApi([question(1)]), progress, submit, check: vi.fn() },
    })

    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    const oldSubmit = session.submit()
    await vi.waitFor(() => expect(progress).toHaveBeenCalledOnce())
    await vi.advanceTimersByTimeAsync(45 * 60 * 1000)
    await vi.waitFor(() => expect(submit).toHaveBeenCalledOnce())

    pendingProgress.reject(new Error('超时前的旧进度请求失败'))

    await expect(oldSubmit).resolves.toBe(false)
    expect(session.state.phase).toBe('RESULT')
    expect(session.state.error).toBeNull()
    expect(submit).toHaveBeenCalledOnce()
  })

  it('resolves an old next as false when its progress request rejects after a new session starts', async () => {
    const pendingProgress = deferred()
    const progress = vi.fn().mockReturnValue(pendingProgress.promise)
    const start = vi.fn()
      .mockResolvedValueOnce({ sessionId: 'old-session', questions: [question(1), question(2)] })
      .mockResolvedValueOnce({ sessionId: 'new-session', questions: [question(3), question(4)] })
    const session = useMockExamSession({
      guest: true,
      subject: 1,
      api: { start, progress, check: vi.fn(), submit: vi.fn() },
    })

    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    const oldNext = session.next()
    await vi.waitFor(() => expect(progress).toHaveBeenCalledOnce())

    await session.start({ mode: 'SIMULATION' })
    pendingProgress.reject(new Error('旧会话进度请求失败'))

    await expect(oldNext).resolves.toBe(false)
    expect(session.state.phase).toBe('ACTIVE')
    expect(session.state.sessionId).toBe('new-session')
    expect(session.state.error).toBeNull()
  })

  it('resolves an old next as false when a stale simulation fail callback rejects', async () => {
    const pendingOutcome = deferred()
    const progress = vi.fn().mockResolvedValue({ failed: true, wrongCount: 11 })
    const start = vi.fn()
      .mockResolvedValueOnce({ sessionId: 'old-session', questions: [question(1), question(2)] })
      .mockResolvedValueOnce({ sessionId: 'new-session', questions: [question(3), question(4)] })
    const onSimulationFail = vi.fn().mockReturnValue(pendingOutcome.promise)
    const session = useMockExamSession({
      guest: true,
      subject: 1,
      onSimulationFail,
      api: { start, progress, check: vi.fn(), submit: vi.fn() },
    })

    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    const oldNext = session.next()
    await vi.waitFor(() => expect(onSimulationFail).toHaveBeenCalledOnce())

    await session.start({ mode: 'SIMULATION' })
    pendingOutcome.reject(new Error('旧判负确认失败'))

    await expect(oldNext).resolves.toBe(false)
    expect(session.state.phase).toBe('ACTIVE')
    expect(session.state.sessionId).toBe('new-session')
    expect(session.state.error).toBeNull()
  })

  it('ignores a stale simulation progress response after a new session starts', async () => {
    const pendingProgress = deferred()
    const progress = vi.fn().mockReturnValue(pendingProgress.promise)
    const start = vi.fn()
      .mockResolvedValueOnce({ sessionId: 'old-session', questions: [question(1), question(2)] })
      .mockResolvedValueOnce({ sessionId: 'new-session', questions: [question(3), question(4)] })
    const onSimulationFail = vi.fn().mockResolvedValue('terminate')
    const session = useMockExamSession({
      guest: true,
      subject: 1,
      onSimulationFail,
      api: { start, progress, check: vi.fn(), submit: vi.fn() },
    })

    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    const oldNext = session.next()
    await vi.waitFor(() => expect(progress).toHaveBeenCalledOnce())

    const newStart = session.start({ mode: 'SIMULATION' })
    await newStart
    pendingProgress.resolve({ failed: true, wrongCount: 20 })

    await expect(oldNext).resolves.toBe(false)
    expect(onSimulationFail).not.toHaveBeenCalled()
    expect(session.state.phase).toBe('ACTIVE')
    expect(session.state.sessionId).toBe('new-session')
    expect(session.state.currentIndex).toBe(0)
  })

  it('moves through two questions and submits after the confirmed last answer', async () => {
    const submit = vi.fn().mockResolvedValue({ score: 90, totalCount: 2, correctCount: 2, details: [] })
    const session = useMockExamSession({
      guest: true,
      subject: 1,
      api: { start: startApi([question(1), question(2)]), check: vi.fn().mockResolvedValue({ correct: true }), submit },
    })

    await session.start({ mode: 'RANDOM', questionCount: 2 })
    session.selectAnswer('A')
    await session.confirmAnswer()
    await session.next()
    session.selectAnswer('A')
    await session.confirmAnswer()
    await session.next()

    expect(submit).toHaveBeenCalledOnce()
    expect(session.state.phase).toBe('RESULT')
    expect(session.state.result.score).toBe(90)
    await expect(session.submit()).resolves.toEqual(session.state.result)
    expect(submit).toHaveBeenCalledOnce()
  })

  it('checks simulation progress before direct submit with the active session id', async () => {
    const progress = vi.fn().mockResolvedValue({ failed: false })
    const submit = vi.fn().mockResolvedValue({ score: 90 })
    const session = useMockExamSession({ guest: true, subject: 1, api: {
      start: startApi([question(1)]), progress, submit, check: vi.fn(),
    } })
    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    await session.submit()
    expect(progress).toHaveBeenCalledWith({ sessionId: 'session-1', subject: 1, answers: [{ questionId: 1, userAnswer: 'A' }] }, expect.objectContaining({ signal: expect.any(AbortSignal) }))
    expect(progress).toHaveBeenCalledOnce()
    expect(submit).toHaveBeenCalledOnce()
  })

  it('checks progress once through the final-question submit path and continues after failure', async () => {
    const progress = vi.fn().mockResolvedValue({ failed: true, wrongCount: 11 })
    const submit = vi.fn().mockResolvedValue({ score: 90 })
    const onSimulationFail = vi.fn().mockResolvedValue('continue')
    const session = useMockExamSession({ guest: true, subject: 4, onSimulationFail, api: {
      start: startApi([question(1)]), progress, submit, check: vi.fn(),
    } })
    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    await session.next()
    await session.submit()
    expect(progress).toHaveBeenCalledOnce()
    expect(onSimulationFail).toHaveBeenCalledOnce()
    expect(submit).toHaveBeenCalledOnce()
  })

  it('terminates through direct submit without submitting when progress fails', async () => {
    const progress = vi.fn().mockResolvedValue({ failed: true, wrongCount: 11 })
    const submit = vi.fn()
    const session = useMockExamSession({ guest: true, subject: 1, onSimulationFail: vi.fn().mockResolvedValue('terminate'), api: {
      start: startApi([question(1)]), progress, submit, check: vi.fn(),
    } })
    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    await expect(session.submit()).resolves.toBe(false)
    expect(session.state.phase).toBe('SETUP')
    expect(submit).not.toHaveBeenCalled()
  })

  it('rejects an unanswered confirmation and submission with readable errors', async () => {
    const session = useMockExamSession({
      guest: true,
      api: { start: startApi([question(1)]), check: vi.fn(), submit: vi.fn() },
    })
    await session.start({ mode: 'SIMULATION' })

    await expect(session.confirmAnswer()).resolves.toBe(false)
    expect(session.state.error).toContain('请选择')
    await expect(session.submit()).rejects.toThrow('未完成')
    expect(session.state.error).toContain('未完成')
  })

  it('sorts and deduplicates multi-choice answers', async () => {
    const session = useMockExamSession({
      guest: true,
      api: { start: startApi([question(3, 3)]), check: vi.fn(), submit: vi.fn() },
    })

    await session.start({ mode: 'SIMULATION' })
    expect(session.selectAnswer(['C', 'A', 'C', 'B'])).toBe('ABC')
    expect(session.state.answers[3]).toBe('ABC')
  })

  it('normalizes single and multi-choice answers before storing them', async () => {
    const session = useMockExamSession({
      guest: true,
      api: { start: startApi([question(1), question(3, 3)]), progress: vi.fn().mockResolvedValue({ failed: false }), check: vi.fn(), submit: vi.fn() },
    })

    await session.start({ mode: 'SIMULATION' })
    expect(session.selectAnswer(' b ')).toBe('B')
    await session.next()
    expect(session.selectAnswer([' d ', 'x', 'A', 'D', 'b'])).toBe('ABD')
  })

  it('does not let an older start response replace a newer session or start its timer', async () => {
    vi.useFakeTimers()
    const first = deferred()
    const second = deferred()
    const start = vi.fn()
      .mockImplementationOnce(() => first.promise)
      .mockImplementationOnce(() => second.promise)
    const session = useMockExamSession({
      guest: true,
      api: { start, check: vi.fn(), submit: vi.fn() },
    })

    const oldStart = session.start({ mode: 'SIMULATION' })
    const newStart = session.start({ mode: 'RANDOM' })
    second.resolve({ sessionId: 'new-session', questions: [question(2)] })
    await expect(newStart).resolves.toMatchObject({ sessionId: 'new-session' })
    first.resolve({ sessionId: 'old-session', questions: [question(1)] })
    await expect(oldStart).resolves.toBe(false)

    expect(session.state.sessionId).toBe('new-session')
    expect(session.state.questions[0].id).toBe(2)
    expect(session.state.phase).toBe('ACTIVE')
    vi.advanceTimersByTime(1000)
    expect(session.state.remainingSec).toBe(0)
  })

  it('ignores an old checking response after the answer version changes', async () => {
    const firstCheck = deferred()
    const secondCheck = deferred()
    const check = vi.fn()
      .mockImplementationOnce(() => firstCheck.promise)
      .mockImplementationOnce(() => secondCheck.promise)
    const session = useMockExamSession({
      guest: true,
      api: { start: startApi([question(1)]), check, submit: vi.fn() },
    })

    await session.start({ mode: 'RANDOM' })
    session.selectAnswer('A')
    const oldConfirmation = session.confirmAnswer()
    session.selectAnswer('B')
    const newConfirmation = session.confirmAnswer()
    firstCheck.resolve({ correct: true, marker: 'old' })
    await oldConfirmation

    expect(session.state.feedbackByQuestion[1]).toBeUndefined()
    expect(session.state.confirmed[1]).toBe(false)
    expect(session.state.checking).toBe(true)

    secondCheck.resolve({ correct: false, marker: 'new' })
    await newConfirmation
    expect(session.state.feedbackByQuestion[1].marker).toBe('new')
    expect(session.state.confirmed[1]).toBe(true)
  })

  it('automatically submits when the simulation timer reaches zero', async () => {
    vi.useFakeTimers()
    const submit = vi.fn().mockResolvedValue({ score: 80 })
    const session = useMockExamSession({
      guest: true,
      api: { start: startApi([question(1)]), check: vi.fn(), submit },
    })

    await session.start({ mode: 'SIMULATION' })
    await vi.advanceTimersByTimeAsync(45 * 60 * 1000)
    expect(submit).toHaveBeenCalledOnce()
    expect(submit).toHaveBeenCalledWith(expect.objectContaining({
      sessionId: 'session-1', subject: 1, answers: [{ questionId: 1, userAnswer: '' }],
    }), expect.objectContaining({ signal: expect.any(AbortSignal) }))
    expect(session.state.phase).toBe('RESULT')
  })

  it('keeps a timeout submission valid when the answer changes while the request is pending', async () => {
    vi.useFakeTimers()
    const pendingSubmit = deferred()
    const submitResult = { score: 80, totalCount: 1, correctCount: 1 }
    const submit = vi.fn().mockReturnValue(pendingSubmit.promise)
    const session = useMockExamSession({
      guest: true,
      subject: 1,
      api: { start: startApi([question(1)]), check: vi.fn(), submit },
    })

    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    await vi.advanceTimersByTimeAsync(45 * 60 * 1000)
    await vi.waitFor(() => expect(submit).toHaveBeenCalledOnce())

    session.selectAnswer('B')
    pendingSubmit.resolve(submitResult)

    await vi.waitFor(() => expect(session.state.phase).toBe('RESULT'))
    expect(session.state.result).toEqual(submitResult)
    expect(submit).toHaveBeenCalledWith(expect.objectContaining({
      answers: [{ questionId: 1, userAnswer: 'A' }],
    }), expect.objectContaining({ signal: expect.any(AbortSignal) }))
  })

  it('keeps an ordinary timed-out submission failure active and retryable', async () => {
    vi.useFakeTimers()
    const failed = deferred()
    const submit = vi.fn().mockImplementationOnce(() => failed.promise)
    const session = useMockExamSession({
      guest: true,
      api: { start: startApi([question(1)]), check: vi.fn(), submit },
    })

    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    await vi.advanceTimersByTimeAsync(45 * 60 * 1000)
    failed.reject(new Error('网络暂时不可用'))
    await vi.runAllTicks()

    expect(session.state.phase).toBe('ACTIVE')
    expect(session.state.submissionFailed).toBe(false)
    expect(session.state.error).toBe('网络暂时不可用')
    expect(submit).toHaveBeenCalledOnce()

    await expect(session.start({ mode: 'SIMULATION' })).resolves.toMatchObject({ sessionId: 'session-1' })
    expect(session.state.phase).toBe('ACTIVE')
    expect(session.state.submissionFailed).toBe(false)
  })

  it('does not let an old submit response change a newly started session', async () => {
    const oldSubmit = deferred()
    const submit = vi.fn().mockImplementationOnce(() => oldSubmit.promise)
    const start = vi.fn()
      .mockResolvedValueOnce({ sessionId: 'old-session', questions: [question(1)] })
      .mockResolvedValueOnce({ sessionId: 'new-session', questions: [question(2)] })
    const session = useMockExamSession({
      guest: true,
      api: { start, progress: vi.fn().mockResolvedValue({ failed: false }), check: vi.fn(), submit },
    })

    await session.start({ mode: 'RANDOM' })
    session.selectAnswer('A')
    const oldSubmission = session.submit()
    const newStart = session.start({ mode: 'RANDOM' })
    await newStart
    oldSubmit.resolve({ score: 100 })
    await expect(oldSubmission).resolves.toBe(false)

    expect(session.state.phase).toBe('ACTIVE')
    expect(session.state.sessionId).toBe('new-session')
    expect(session.state.result).toBeNull()
    expect(session.state.submitting).toBe(false)
  })

  it('ignores a submit response when an answer changes while submitting', async () => {
    const pendingSubmit = deferred()
    const submit = vi.fn().mockReturnValue(pendingSubmit.promise)
    const session = useMockExamSession({
      guest: true,
      api: { start: startApi([question(1)]), progress: vi.fn().mockResolvedValue({ failed: false }), check: vi.fn(), submit },
    })

    await session.start({ mode: 'SIMULATION' })
    session.selectAnswer('A')
    const submission = session.submit()
    session.selectAnswer('B')
    pendingSubmit.resolve({ score: 100 })

    await expect(submission).resolves.toBe(false)
    expect(session.state.phase).toBe('ACTIVE')
    expect(session.state.result).toBeNull()
    expect(session.state.submitting).toBe(false)
  })

  it('initializes student actions and rolls back a failed optimistic action', async () => {
    const action = vi.fn().mockRejectedValue(new Error('动作保存失败'))
    const session = useMockExamSession({
      guest: false,
      subject: 1,
      api: { start: startApi([question(1)], { 1: { favorite: true, marked: false } }), action, check: vi.fn(), submit: vi.fn() },
    })

    await session.start({ mode: 'RANDOM' })
    expect(session.state.favoriteByQuestion[1]).toBe(true)
    expect(session.state.markedByQuestion[1]).toBeUndefined()
    await expect(session.toggleFavorite()).resolves.toBe(false)
    expect(action).toHaveBeenCalledWith(expect.objectContaining({
      sessionId: 'session-1', questionId: 1, favorite: false, marked: false,
    }), expect.objectContaining({ signal: expect.any(AbortSignal) }))
    expect(session.state.favoriteByQuestion[1]).toBe(true)
    expect(session.state.error).toBe('动作保存失败')
    expect(session.state.phase).toBe('ACTIVE')
  })

  it.each(['考试会话已过期', '不能重复交卷'])('resets an active session for an identifiable action error: %s', async (message) => {
    const action = vi.fn().mockRejectedValue(new Error(message))
    const session = useMockExamSession({
      guest: false,
      subject: 4,
      api: { start: startApi([question(1)]), action, check: vi.fn(), submit: vi.fn() },
    })
    const config = {
      subject: 4, mode: 'SEQUENTIAL', questionCount: 7, startQuestionNo: 3,
      boundaryMode: 'WRONG_BOOK', wrongBook: true, wrongCount: 2,
    }

    await session.start(config)
    await expect(session.toggleFavorite()).resolves.toBe(false)

    expect(session.state).toMatchObject({
      phase: 'SETUP', sessionId: '', questions: [], subject: 4, mode: 'SEQUENTIAL',
      questionCount: 7, startQuestionNo: 3, boundaryMode: 'WRONG_BOOK', wrongBook: true,
      wrongCount: 2, submissionFailed: true, error: message,
    })
  })

  it('aborts an active action request when a session error resets the session', async () => {
    const pendingAction = deferred()
    let actionOptions
    const action = vi.fn((payload, options) => {
      actionOptions = options
      return pendingAction.promise
    })
    const check = vi.fn().mockRejectedValue(new Error('考试会话已过期，请重新开始'))
    const session = useMockExamSession({
      guest: false,
      subject: 1,
      api: { start: startApi([question(1)]), action, check, submit: vi.fn() },
    })

    await session.start({ mode: 'RANDOM' })
    const toggle = session.toggleFavorite()
    await vi.waitFor(() => expect(action).toHaveBeenCalledOnce())
    session.selectAnswer('A')
    await expect(session.confirmAnswer()).rejects.toThrow('考试会话已过期，请重新开始')

    expect(actionOptions.signal).toBeInstanceOf(AbortSignal)
    expect(actionOptions.signal.aborted).toBe(true)
    pendingAction.resolve({})
    await expect(toggle).resolves.toBe(false)
  })

  it('clears a previous action error after the same action succeeds on retry', async () => {
    const action = vi.fn()
      .mockRejectedValueOnce(new Error('第一次保存失败'))
      .mockResolvedValueOnce({})
    const session = useMockExamSession({
      guest: false,
      subject: 1,
      api: { start: startApi([question(1)]), action, check: vi.fn(), submit: vi.fn() },
    })

    await session.start({ mode: 'RANDOM' })
    await expect(session.toggleFavorite()).resolves.toBe(false)
    expect(session.state.error).toBe('第一次保存失败')
    await expect(session.toggleFavorite()).resolves.toBe(true)

    expect(session.state.error).toBeNull()
    expect(session.state.favoriteByQuestion[1]).toBe(true)
  })

  it('serializes same-question actions and sends the latest complete snapshot', async () => {
    const first = deferred()
    const action = vi.fn()
      .mockImplementationOnce(() => first.promise)
      .mockResolvedValueOnce({})
    const session = useMockExamSession({
      guest: false,
      subject: 1,
      api: { start: startApi([question(1)]), action, check: vi.fn(), submit: vi.fn() },
    })

    await session.start({ mode: 'RANDOM' })
    const favorite = session.toggleFavorite()
    const marked = session.toggleMarked()
    await vi.waitFor(() => expect(action).toHaveBeenCalledTimes(1))
    expect(action).toHaveBeenNthCalledWith(1, expect.objectContaining({
      questionId: 1, favorite: true, marked: false,
    }), expect.objectContaining({ signal: expect.any(AbortSignal) }))
    first.reject(new Error('第一次保存失败'))
    await favorite
    await marked

    expect(action).toHaveBeenNthCalledWith(2, expect.objectContaining({
      questionId: 1, favorite: true, marked: true,
    }), expect.objectContaining({ signal: expect.any(AbortSignal) }))
    expect(session.state.favoriteByQuestion[1]).toBe(true)
    expect(session.state.markedByQuestion[1]).toBe(true)
  })

  it('does not let an older action failure roll back a later update', async () => {
    const first = deferred()
    const second = deferred()
    const action = vi.fn()
      .mockImplementationOnce(() => first.promise)
      .mockImplementationOnce(() => second.promise)
    const session = useMockExamSession({
      guest: false,
      subject: 1,
      api: { start: startApi([question(1)]), action, check: vi.fn(), submit: vi.fn() },
    })

    await session.start({ mode: 'RANDOM' })
    const favorite = session.toggleFavorite()
    const marked = session.toggleMarked()
    first.reject(new Error('旧请求保存失败'))
    await favorite
    second.resolve({})
    await marked

    expect(session.state.favoriteByQuestion[1]).toBe(true)
    expect(session.state.markedByQuestion[1]).toBe(true)
    expect(session.state.error).toBeNull()
  })

  it('restores the last confirmed complete snapshot after a failed favorite and marked action', async () => {
    const first = deferred()
    const second = deferred()
    const action = vi.fn()
      .mockImplementationOnce(() => first.promise)
      .mockImplementationOnce(() => second.promise)
    const session = useMockExamSession({
      guest: false,
      subject: 1,
      api: {
        start: startApi([question(1)], { 1: { favorite: true, marked: false } }),
        action,
        check: vi.fn(),
        submit: vi.fn(),
      },
    })

    await session.start({ mode: 'RANDOM' })
    const favorite = session.toggleFavorite()
    const marked = session.toggleMarked()
    await vi.waitFor(() => expect(action).toHaveBeenCalledTimes(1))
    expect(action).toHaveBeenNthCalledWith(1, expect.objectContaining({
      questionId: 1, favorite: false, marked: false,
    }), expect.objectContaining({ signal: expect.any(AbortSignal) }))
    first.reject(new Error('收藏保存失败'))
    await favorite
    await vi.waitFor(() => expect(action).toHaveBeenCalledTimes(2))
    expect(action).toHaveBeenNthCalledWith(2, expect.objectContaining({
      questionId: 1, favorite: false, marked: true,
    }), expect.objectContaining({ signal: expect.any(AbortSignal) }))
    second.reject(new Error('标记保存失败'))
    await marked

    expect(session.state.favoriteByQuestion[1]).toBe(true)
    expect(session.state.markedByQuestion[1]).toBeUndefined()
    expect(session.state.error).toBe('标记保存失败')
  })

  it('does not let a stale action queue block actions in a new session', async () => {
    const oldAction = deferred()
    const newAction = deferred()
    const action = vi.fn()
      .mockImplementationOnce(() => oldAction.promise)
      .mockImplementationOnce(() => newAction.promise)
    const start = vi.fn()
      .mockResolvedValueOnce({ sessionId: 'old-session', questions: [question(1)] })
      .mockResolvedValueOnce({ sessionId: 'new-session', questions: [question(1)] })
    const session = useMockExamSession({
      guest: false,
      subject: 1,
      api: { start, action, check: vi.fn(), submit: vi.fn() },
    })

    await session.start({ mode: 'RANDOM' })
    const oldToggle = session.toggleFavorite()
    await vi.waitFor(() => expect(action).toHaveBeenCalledTimes(1))
    const newStart = session.start({ mode: 'RANDOM' })
    await newStart
    const newToggle = session.toggleFavorite()
    await vi.waitFor(() => expect(action).toHaveBeenCalledTimes(2))

    oldAction.resolve({})
    newAction.resolve({})
    await expect(oldToggle).resolves.toBe(false)
    await expect(newToggle).resolves.toBe(true)
  })

  it('keeps the answer and current question when checking fails', async () => {
    const check = vi.fn().mockRejectedValue(new Error('判题服务不可用'))
    const session = useMockExamSession({
      guest: true,
      api: { start: startApi([question(1), question(2)]), check, submit: vi.fn() },
    })

    await session.start({ mode: 'RANDOM' })
    session.selectAnswer('B')
    await expect(session.confirmAnswer()).resolves.toBe(false)
    expect(session.state.answers[1]).toBe('B')
    expect(session.state.currentIndex).toBe(0)
    expect(session.state.error).toBe('判题服务不可用')
    expect(session.state.confirmed[1]).not.toBe(true)
  })

  it('navigates with previous and jumpTo and exposes result detail selection', async () => {
    const session = useMockExamSession({
      guest: true,
      api: { start: startApi([question(1), question(2), question(3)]), check: vi.fn(), submit: vi.fn() },
    })

    await session.start({ mode: 'SIMULATION' })
    expect(session.jumpTo(2).id).toBe(3)
    expect(session.previous().id).toBe(2)
    expect(session.jumpTo(99).id).toBe(2)
    expect(session.openResultDetail(1)).toBe(1)
    expect(session.state.resultDetailIndex).toBe(1)
    expect(session.state.selectedResultIndex).toBe(1)
  })

  it('supports SMART_DRILL with conditional chapter/seedQuestionIds, stores drillPlan, forces wrongBook off, and allows check()', async () => {
    const drillPlan = {
      strategyLabel: '高频错题 + 相似变体',
      focusChapters: ['交通标志'],
      vectorEngineUsed: true,
      bucketCounts: { wrong: 6, similar: 6, weak: 3 },
    }
    const start = vi.fn().mockResolvedValue({
      sessionId: 'drill-sess-1',
      drillPlan,
      questions: [{ ...question(10), drillTag: '高频错题', drillReason: '曾错 3 次' }],
      actions: {},
    })
    const check = vi.fn().mockResolvedValue({ questionId: 10, userAnswer: 'A', correct: true, correctAnswer: 'A' })
    const session = useMockExamSession({ guest: false, subject: 1, api: { start, check, submit: vi.fn() } })

    await session.start({
      mode: 'SMART_DRILL',
      questionCount: 15,
      chapter: '交通标志',
      seedQuestionIds: [101, 102],
      wrongBook: true,
      boundaryMode: 'WRONG_BOOK',
    })

    expect(start).toHaveBeenCalledWith({
      subject: 1,
      mode: 'SMART_DRILL',
      questionCount: 15,
      startQuestionNo: 1,
      chapter: '交通标志',
      seedQuestionIds: [101, 102],
    }, expect.objectContaining({ signal: expect.any(AbortSignal) }))
    expect(session.state.wrongBook).toBe(false)
    expect(session.state.boundaryMode).toBeNull()
    expect(session.state.startedMode).toBe('SMART_DRILL')
    expect(session.state.drillPlan).toEqual(drillPlan)

    session.selectAnswer('A')
    await session.confirmAnswer()
    expect(check).toHaveBeenCalledOnce()

    // Non-SMART_DRILL must NOT leak chapter/seedQuestionIds into payload
    await session.start({ mode: 'RANDOM', questionCount: 10 })
    expect(start).toHaveBeenLastCalledWith({
      subject: 1,
      mode: 'RANDOM',
      questionCount: 10,
      startQuestionNo: 1,
    }, expect.objectContaining({ signal: expect.any(AbortSignal) }))
    expect(session.state.drillPlan).toBeNull()
  })
})

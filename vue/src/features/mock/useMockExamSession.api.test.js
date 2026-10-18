import { describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  mockCheck: vi.fn(),
  mockPublicCheck: vi.fn(),
  mockPublicStart: vi.fn(),
  mockPublicSubmit: vi.fn(),
  mockQuestionAction: vi.fn(),
  mockProgress: vi.fn(),
  mockPublicProgress: vi.fn(),
  mockStart: vi.fn(),
  mockSubmit: vi.fn(),
}))

vi.mock('@/api/biz', () => mocks)

import { useMockExamSession } from './useMockExamSession'

const question = (id) => ({ id, qType: 1, title: `题目${id}`, optionA: 'A', optionB: 'B' })

describe('useMockExamSession default API call chain', () => {
  it('passes the abort signal through default check, submit, and progress APIs', async () => {
    mocks.mockStart.mockResolvedValue({ sessionId: 'session-1', questions: [question(1), question(2)] })
    mocks.mockCheck.mockResolvedValue({ correct: true })
    mocks.mockSubmit.mockResolvedValue({ score: 90 })
    mocks.mockProgress.mockResolvedValue({ failed: false })

    const practice = useMockExamSession({ guest: false, subject: 1 })
    await practice.start({ mode: 'RANDOM' })
    practice.selectAnswer('A')
    await practice.confirmAnswer()
    expect(mocks.mockCheck).toHaveBeenCalledWith(expect.any(Object), expect.objectContaining({ signal: expect.any(AbortSignal) }))

    const simulation = useMockExamSession({ guest: false, subject: 1 })
    await simulation.start({ mode: 'SIMULATION' })
    simulation.selectAnswer('A')
    await simulation.next()
    expect(mocks.mockProgress).toHaveBeenCalledWith(expect.any(Object), expect.objectContaining({ signal: expect.any(AbortSignal) }))
    simulation.selectAnswer('B')
    await simulation.submit()
    expect(mocks.mockSubmit).toHaveBeenCalledWith(expect.any(Object), expect.objectContaining({ signal: expect.any(AbortSignal) }))
  })
})

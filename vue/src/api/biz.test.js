import { describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn(), put: vi.fn() }))

vi.mock('./request', () => ({ default: mocks }))

import {
  mockCheck,
  mockExamChapters,
  mockProgress,
  mockPublicStart,
  mockPublicCheck,
  mockPublicProgress,
  mockPublicSubmit,
  mockQuestionAction,
  mockStart,
  mockSubmit,
} from './biz'

describe('mock exam API wrappers', () => {
  it.each([
    [mockPublicStart, '/mock-exams/public/start'],
    [mockPublicCheck, '/mock-exams/public/check'],
    [mockPublicProgress, '/mock-exams/public/progress'],
    [mockPublicSubmit, '/mock-exams/public/submit'],
    [mockCheck, '/mock-exams/check'],
    [mockProgress, '/mock-exams/progress'],
    [mockSubmit, '/mock-exams/submit'],
    [mockStart, '/mock-exams/start'],
  ])('passes axios config through %s', (request, path) => {
    const payload = { sessionId: 'session-1' }
    const config = { signal: new AbortController().signal }

    request(payload, config)

    expect(mocks.post).toHaveBeenCalledWith(path, payload, config)
    mocks.post.mockClear()
  })

  it('passes axios config through the question action wrapper', () => {
    const payload = { sessionId: 'session-1', questionId: 1, favorite: true, marked: false }
    const config = { signal: new AbortController().signal }

    mockQuestionAction(payload, config)

    expect(mocks.put).toHaveBeenCalledWith('/mock-exams/actions', payload, config)
    mocks.put.mockClear()
  })

  it('fetches normalized student chapters via GET /mock-exams/chapters', () => {
    mockExamChapters(1)

    expect(mocks.get).toHaveBeenCalledWith('/mock-exams/chapters', { params: { subject: 1 } })
    mocks.get.mockClear()
  })
})

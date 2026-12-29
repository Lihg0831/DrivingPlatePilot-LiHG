import { describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({ get: vi.fn(), post: vi.fn(), put: vi.fn() }))

vi.mock('./request', () => ({ default: mocks }))

import {
  coachAudit,
  examRegOfficialBooking,
  examRegReadiness,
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
  publicReviewInsight,
  publicReviewInsightsBatch,
  refreshWorkspaceReviewInsight,
  schoolAudit,
  schoolInviteCodeCreate,
  schoolInviteCodeRevoke,
  schoolInviteCodes,
  workspaceReviewInsight,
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

describe('review insight API wrappers', () => {
  it('fetches single public review insight via GET /reviews/public/insights', () => {
    publicReviewInsight('SCHOOL', 7)

    expect(mocks.get).toHaveBeenCalledWith('/reviews/public/insights', {
      params: { targetType: 'SCHOOL', targetId: 7 },
    })
    mocks.get.mockClear()

    publicReviewInsight('COACH', 3, { silentError: true })
    expect(mocks.get).toHaveBeenCalledWith('/reviews/public/insights', {
      silentError: true,
      params: { targetType: 'COACH', targetId: 3 },
    })
    mocks.get.mockClear()
  })

  it('fetches batch public review insights via GET /reviews/public/insights/batch', () => {
    publicReviewInsightsBatch('SCHOOL', [1, 2, 3])

    expect(mocks.get).toHaveBeenCalledWith('/reviews/public/insights/batch', {
      params: { targetType: 'SCHOOL', ids: '1,2,3' },
    })
    mocks.get.mockClear()
  })

  it('fetches and refreshes workspace review insights via workspace endpoints', () => {
    workspaceReviewInsight()
    expect(mocks.get).toHaveBeenCalledWith('/reviews/insights/workspace')
    mocks.get.mockClear()

    workspaceReviewInsight({ silentError: true })
    expect(mocks.get).toHaveBeenCalledWith('/reviews/insights/workspace', { silentError: true })
    mocks.get.mockClear()

    refreshWorkspaceReviewInsight()
    expect(mocks.post).toHaveBeenCalledWith('/reviews/insights/workspace/refresh')
    mocks.post.mockClear()
  })
})

describe('exam 12123 collaboration API wrappers', () => {
  it('calls readiness and official booking sync endpoints', () => {
    examRegReadiness('SUBJECT2')
    expect(mocks.get).toHaveBeenCalledWith('/exam-registrations/readiness', {
      params: { examSubject: 'SUBJECT2' },
    })
    mocks.get.mockClear()

    examRegOfficialBooking(42, { officialBookingStatus: 'CONFIRMED', officialReceiptNo: 'R-001' })
    expect(mocks.put).toHaveBeenCalledWith('/exam-registrations/42/official-booking', {
      officialBookingStatus: 'CONFIRMED',
      officialReceiptNo: 'R-001',
    })
    mocks.put.mockClear()
  })
})

describe('onboarding audit and invite code API wrappers', () => {
  it('calls school audit, coach audit, and invite-code endpoints', () => {
    schoolAudit(12, { decision: 'APPROVE', remark: '通过' })
    expect(mocks.put).toHaveBeenCalledWith('/schools/12/audit', { decision: 'APPROVE', remark: '通过' })
    mocks.put.mockClear()

    coachAudit(34, { decision: 'REJECT', remark: '信息不符' })
    expect(mocks.put).toHaveBeenCalledWith('/users/coaches/34/audit', { decision: 'REJECT', remark: '信息不符' })
    mocks.put.mockClear()

    schoolInviteCodes({ schoolId: 9 })
    expect(mocks.get).toHaveBeenCalledWith('/schools/invite-codes', { params: { schoolId: 9 } })
    mocks.get.mockClear()

    schoolInviteCodeCreate({ schoolId: 9, maxUses: 20, expireDays: 30 })
    expect(mocks.post).toHaveBeenCalledWith('/schools/invite-codes', { schoolId: 9, maxUses: 20, expireDays: 30 })
    mocks.post.mockClear()

    schoolInviteCodeRevoke(77)
    expect(mocks.put).toHaveBeenCalledWith('/schools/invite-codes/77/revoke')
    mocks.put.mockClear()
  })
})

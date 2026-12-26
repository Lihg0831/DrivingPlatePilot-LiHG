import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  get: vi.fn(),
  post: vi.fn(),
  put: vi.fn(),
  delete: vi.fn(),
}))

vi.mock('./request', () => ({ default: mocks }))

import {
  chatAiGroupSummary,
  chatAiReplyDraft,
  coachStudentPrepCard,
  coachTrainingCommentExpand,
  venueRouteTips,
} from './copilot'

describe('copilot API wrappers', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('calls POST /ai/venues/routes/{routeId}/tips with payload and optional config', () => {
    venueRouteTips(12, { forceRefresh: true })
    expect(mocks.post).toHaveBeenCalledWith('/ai/venues/routes/12/tips', { forceRefresh: true })

    mocks.post.mockClear()
    venueRouteTips(12)
    expect(mocks.post).toHaveBeenCalledWith('/ai/venues/routes/12/tips', {})

    mocks.post.mockClear()
    venueRouteTips(12, { forceRefresh: false }, { silentError: true })
    expect(mocks.post).toHaveBeenCalledWith(
      '/ai/venues/routes/12/tips',
      { forceRefresh: false },
      { silentError: true },
    )
  })

  it('calls POST /ai/coach/training-comment/expand', () => {
    const payload = { subjectType: 'SUBJECT2', tags: ['倒库稳'], tone: 'BALANCED' }
    coachTrainingCommentExpand(payload)
    expect(mocks.post).toHaveBeenCalledWith('/ai/coach/training-comment/expand', payload)
  })

  it('calls POST /ai/coach/students/{studentId}/prep-card', () => {
    coachStudentPrepCard(4, { forceRefresh: true })
    expect(mocks.post).toHaveBeenCalledWith('/ai/coach/students/4/prep-card', { forceRefresh: true })

    mocks.post.mockClear()
    coachStudentPrepCard(4)
    expect(mocks.post).toHaveBeenCalledWith('/ai/coach/students/4/prep-card', {})
  })

  it('calls POST /chat/conversations/{convId}/ai/reply-draft', () => {
    const payload = { replyToMsgId: 88, tone: 'PROFESSIONAL' }
    chatAiReplyDraft(500, payload, { silentError: true })
    expect(mocks.post).toHaveBeenCalledWith(
      '/chat/conversations/500/ai/reply-draft',
      payload,
      { silentError: true },
    )
  })

  it('calls POST /chat/conversations/{convId}/ai/group-summary', () => {
    const payload = { limit: 50, forceRefresh: false }
    chatAiGroupSummary(501, payload)
    expect(mocks.post).toHaveBeenCalledWith('/chat/conversations/501/ai/group-summary', payload)
  })
})

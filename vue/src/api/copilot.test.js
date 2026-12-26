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
  feedbackAiClusters,
  feedbackAiReplyDraft,
  feedbackAiTriage,
  opsBriefGenerate,
  questionAiAssist,
  questionAiAudit,
  questionAiBatchAnalysisDrafts,
  questionAiDetail,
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

  it('calls GET /ai/feedback/clusters with optional params and config', () => {
    feedbackAiClusters()
    expect(mocks.get).toHaveBeenCalledWith('/ai/feedback/clusters')

    mocks.get.mockClear()
    feedbackAiClusters({ days: 30, limit: 6 })
    expect(mocks.get).toHaveBeenCalledWith('/ai/feedback/clusters', { params: { days: 30, limit: 6 } })

    mocks.get.mockClear()
    feedbackAiClusters({ days: 14 }, { silentError: true })
    expect(mocks.get).toHaveBeenCalledWith('/ai/feedback/clusters', {
      silentError: true,
      params: { days: 14 },
    })
  })

  it('calls POST /ai/feedback/{id}/triage', () => {
    feedbackAiTriage(88, { forceRefresh: true })
    expect(mocks.post).toHaveBeenCalledWith('/ai/feedback/88/triage', { forceRefresh: true })

    mocks.post.mockClear()
    feedbackAiTriage(88)
    expect(mocks.post).toHaveBeenCalledWith('/ai/feedback/88/triage', {})

    mocks.post.mockClear()
    feedbackAiTriage(88, { forceRefresh: false }, { silentError: true })
    expect(mocks.post).toHaveBeenCalledWith(
      '/ai/feedback/88/triage',
      { forceRefresh: false },
      { silentError: true },
    )
  })

  it('calls POST /ai/feedback/{id}/reply-draft', () => {
    feedbackAiReplyDraft(88, { tone: 'EMPATHETIC' }, { silentError: true })
    expect(mocks.post).toHaveBeenCalledWith(
      '/ai/feedback/88/reply-draft',
      { tone: 'EMPATHETIC' },
      { silentError: true },
    )
  })

  it('calls GET /ai/questions/{id} with optional config', () => {
    questionAiDetail(42)
    expect(mocks.get).toHaveBeenCalledWith('/ai/questions/42')

    mocks.get.mockClear()
    questionAiDetail(42, { silentError: true })
    expect(mocks.get).toHaveBeenCalledWith('/ai/questions/42', { silentError: true })
  })

  it('calls POST /ai/questions/assist', () => {
    const payload = { subject: 1, qType: 1, title: '高速倒车扣几分？', answer: 'A' }
    questionAiAssist(payload, { silentError: true })
    expect(mocks.post).toHaveBeenCalledWith('/ai/questions/assist', payload, { silentError: true })
  })

  it('calls POST /ai/questions/audit', () => {
    questionAiAudit({ subject: 1 })
    expect(mocks.post).toHaveBeenCalledWith('/ai/questions/audit', { subject: 1 })

    mocks.post.mockClear()
    questionAiAudit()
    expect(mocks.post).toHaveBeenCalledWith('/ai/questions/audit', {})
  })

  it('calls POST /ai/questions/batch-analysis-drafts', () => {
    const payload = { questionIds: [101, 102] }
    questionAiBatchAnalysisDrafts(payload, { silentError: true })
    expect(mocks.post).toHaveBeenCalledWith(
      '/ai/questions/batch-analysis-drafts',
      payload,
      { silentError: true },
    )
  })

  it('calls POST /ai/reports/brief', () => {
    const payload = { periodType: 'WEEKLY', focus: '通过率', forceRefresh: false }
    opsBriefGenerate(payload, { silentError: true })
    expect(mocks.post).toHaveBeenCalledWith('/ai/reports/brief', payload, { silentError: true })
  })
})

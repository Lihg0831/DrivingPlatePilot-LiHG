import request from './request'

function getWithOptionalConfig(url, params, config) {
  const opts = config ? { ...config } : {}
  if (params != null) {
    opts.params = params
  }
  return Object.keys(opts).length > 0 ? request.get(url, opts) : request.get(url)
}

function postWithOptionalConfig(url, payload, config) {
  const body = payload ?? {}
  return config ? request.post(url, body, config) : request.post(url, body)
}

export const venueRouteTips = (routeId, payload = {}, config) =>
  postWithOptionalConfig(`/ai/venues/routes/${routeId}/tips`, payload, config)

export const coachTrainingCommentExpand = (payload = {}, config) =>
  postWithOptionalConfig('/ai/coach/training-comment/expand', payload, config)

export const coachStudentPrepCard = (studentId, payload = {}, config) =>
  postWithOptionalConfig(`/ai/coach/students/${studentId}/prep-card`, payload, config)

export const chatAiReplyDraft = (convId, payload = {}, config) =>
  postWithOptionalConfig(`/chat/conversations/${convId}/ai/reply-draft`, payload, config)

export const chatAiGroupSummary = (convId, payload = {}, config) =>
  postWithOptionalConfig(`/chat/conversations/${convId}/ai/group-summary`, payload, config)

// 包 4：平台反馈智能分诊、题库 AI 质检与经营简报
export const feedbackAiClusters = (params, config) =>
  getWithOptionalConfig('/ai/feedback/clusters', params, config)

export const feedbackAiTriage = (id, payload = {}, config) =>
  postWithOptionalConfig(`/ai/feedback/${id}/triage`, payload, config)

export const feedbackAiReplyDraft = (id, payload = {}, config) =>
  postWithOptionalConfig(`/ai/feedback/${id}/reply-draft`, payload, config)

export const questionAiDetail = (id, config) =>
  config ? request.get(`/ai/questions/${id}`, config) : request.get(`/ai/questions/${id}`)

export const questionAiAssist = (payload = {}, config) =>
  postWithOptionalConfig('/ai/questions/assist', payload, config)

export const questionAiAudit = (payload = {}, config) =>
  postWithOptionalConfig('/ai/questions/audit', payload, config)

export const questionAiBatchAnalysisDrafts = (payload = {}, config) =>
  postWithOptionalConfig('/ai/questions/batch-analysis-drafts', payload, config)

export const opsBriefGenerate = (payload = {}, config) =>
  postWithOptionalConfig('/ai/reports/brief', payload, config)

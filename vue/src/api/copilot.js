import request from './request'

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

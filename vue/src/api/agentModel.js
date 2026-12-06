import request from '@/api/request'

export function getAgentModelOverview() {
  return request.get('/admin/ai-agent-models')
}

export function saveAgentModelConfig(scope, payload) {
  return request.put(`/admin/ai-agent-models/${encodeURIComponent(scope)}`, payload)
}

export function testAgentModelConnection(scope, payload) {
  return request.post(`/admin/ai-agent-models/${encodeURIComponent(scope)}/test`, payload)
}

export function getAgentModelRevisions(scope, params = { page: 1, pageSize: 20 }) {
  return request.get(`/admin/ai-agent-models/${encodeURIComponent(scope)}/revisions`, { params })
}

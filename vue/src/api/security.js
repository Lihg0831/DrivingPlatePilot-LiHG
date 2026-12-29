import request from './request'

export function fetchAuditLogs(params = {}) {
  return request.get('/audit-logs', { params })
}

export function submitContentReport(payload) {
  return request.post('/moderation/reports', payload)
}

export function fetchContentReports(params = {}) {
  return request.get('/moderation/reports', { params })
}

export function handleContentReport(id, payload) {
  return request.put(`/moderation/reports/${id}/handle`, payload)
}

export function backfillPiiIdCards(params) {
  return params
    ? request.post('/admin/security/backfill-pii', null, { params })
    : request.post('/admin/security/backfill-pii')
}

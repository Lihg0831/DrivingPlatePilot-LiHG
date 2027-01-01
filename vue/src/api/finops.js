import request from '@/api/request'

export function getFinopsOverview(days = 30) {
  return request.get('/admin/ai-finops/overview', { params: { days } })
}

export function updateFinopsConfig(payload) {
  return request.put('/admin/ai-finops/config', payload)
}

export function upsertModelPricing(payload) {
  return request.put('/admin/ai-finops/pricing', payload)
}

export function deleteModelPricing(id) {
  return request.delete(`/admin/ai-finops/pricing/${encodeURIComponent(id)}`)
}

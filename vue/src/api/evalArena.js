import request from './request'

/**
 * 管理员黄金评测竞技场独立 API 模块
 */

export function fetchEvalArenaMeta(config = {}) {
  return request.get('/admin/eval-arena/meta', config)
}

export function startEvalArenaRun(payload, config = {}) {
  return request.post('/admin/eval-arena/runs', payload, config)
}

export function fetchEvalArenaRuns(params = {}, config = {}) {
  return request.get('/admin/eval-arena/runs', { params, ...config })
}

export function fetchEvalArenaRunDetail(id, config = {}) {
  return request.get(`/admin/eval-arena/runs/${id}`, config)
}

export function fetchEvalArenaRunCases(id, params = {}, config = {}) {
  return request.get(`/admin/eval-arena/runs/${id}/cases`, { params, ...config })
}

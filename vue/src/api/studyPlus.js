import request from './request'

function getWithOptionalConfig(url, params, config) {
  const opts = config ? { ...config } : {}
  if (params != null) {
    opts.params = { ...(opts.params || {}), ...params }
  }
  return Object.keys(opts).length > 0 ? request.get(url, opts) : request.get(url)
}

function postWithOptionalConfig(url, payload, config) {
  const body = payload ?? {}
  return config ? request.post(url, body, config) : request.post(url, body)
}

function putWithOptionalConfig(url, payload, config) {
  const body = payload ?? {}
  return config ? request.put(url, body, config) : request.put(url, body)
}

export const fetchStudyCatalog = (config) =>
  getWithOptionalConfig('/study-plus/catalog', null, config)

export const fetchStudyQuestions = (params = {}, config) =>
  getWithOptionalConfig('/study-plus/questions', params, config)

export const fetchQuestionMnemonic = (payload = {}, config) =>
  postWithOptionalConfig('/study-plus/mnemonic', payload, config)

export const fetchPracticeProgress = (params = {}, config) =>
  getWithOptionalConfig('/study-plus/progress', params, config)

export const savePracticeProgress = (payload = {}, config) =>
  putWithOptionalConfig('/study-plus/progress', payload, config)

export const submitStudyCheckin = (payload = {}, config) =>
  postWithOptionalConfig('/study-plus/checkin', payload, config)

export const fetchStudyHeatmap = (params = {}, config) =>
  getWithOptionalConfig('/study-plus/heatmap', params, config)

export const downloadOfflinePack = (params = {}, config) =>
  getWithOptionalConfig('/study-plus/offline-pack', params, config)

export const syncOfflineProgress = (payload = {}, config) =>
  postWithOptionalConfig('/study-plus/offline-sync', payload, config)

export const batchImportQuestions = (payload = {}, config) =>
  postWithOptionalConfig('/questions/batch-import', payload, config)

export const seedBuiltinQuestions = (config) =>
  postWithOptionalConfig('/questions/seed-builtin', null, config)

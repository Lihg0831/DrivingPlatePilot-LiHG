import request from './request'

export function fetchMyPrediction(params = {}, config = {}) {
  return request.get('/prediction/my', { ...config, params })
}

export function fetchStudentPrediction(studentId, params = {}, config = {}) {
  return request.get(`/prediction/students/${studentId}`, { ...config, params })
}

export function fetchCalibrationStats(config = {}) {
  return request.get('/prediction/admin/calibration', config)
}

export function fetchInsuranceQuote(params = {}, config = {}) {
  return request.get('/insurance/quote', { ...config, params })
}

export function purchaseInsurancePolicy(data, config = {}) {
  return request.post('/insurance/policies', data, config)
}

export function fetchMyInsurancePolicies(config = {}) {
  return request.get('/insurance/policies/my', config)
}

export function listInsuranceClaims(params = {}, config = {}) {
  return request.get('/insurance/claims', { ...config, params })
}

export function createInsuranceClaim(data, config = {}) {
  return request.post('/insurance/claims', data, config)
}

export function submitInsuranceClaim(claimId, data, config = {}) {
  return request.post(`/insurance/claims/${claimId}/submit`, data, config)
}

export function reviewInsuranceClaim(claimId, data, config = {}) {
  return request.put(`/insurance/claims/${claimId}/review`, data, config)
}

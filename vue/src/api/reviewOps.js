import request from './request'

// -------------------- 学员换教练 / 退学流转 --------------------

export function createStudentTransfer(payload) {
  return request.post('/student-transfers', payload)
}

export function fetchStudentTransfers(params = {}) {
  return request.get('/student-transfers', { params })
}

export function cancelStudentTransfer(id) {
  return request.put(`/student-transfers/${id}/cancel`)
}

export function handleStudentTransfer(id, payload) {
  return request.put(`/student-transfers/${id}/handle`, payload)
}

export function fetchSameSchoolCoaches() {
  return request.get('/coaches/options')
}

// -------------------- 分阶段评价 & 驾校回复 --------------------

export function submitStageReview(payload) {
  return request.post('/reviews/stage', payload)
}

export function fetchMyStageReviews() {
  return request.get('/reviews/stage/mine')
}

export function fetchPublicStageReviews(params = {}) {
  return request.get('/reviews/public/stages', { params })
}

export function fetchSchoolManageReviews(params = {}) {
  return request.get('/reviews/school/manage', { params })
}

export function replyToFinalReview(reviewId, payload) {
  return request.post(`/reviews/${reviewId}/reply`, payload)
}

export function replyToStageReview(stageReviewId, payload) {
  return request.post(`/reviews/stage/${stageReviewId}/reply`, payload)
}

// -------------------- 评价申诉与佐证图上传 --------------------

export function uploadAppealEvidence(file) {
  const formData = new FormData()
  formData.append('file', file)
  formData.append('scope', 'APPEAL_EVIDENCE')
  return request.post('/files/upload', formData, {
    headers: { 'Content-Type': 'multipart/form-data' },
  })
}

export function createReviewAppeal(payload) {
  return request.post('/reviews/appeals', payload)
}

export function fetchReviewAppeals(params = {}) {
  return request.get('/reviews/appeals', { params })
}

export function handleReviewAppeal(id, payload) {
  return request.put(`/reviews/appeals/${id}/handle`, payload)
}

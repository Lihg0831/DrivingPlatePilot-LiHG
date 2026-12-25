import request from './request'

export const feedbackCategories = () =>
  request.get('/feedback/categories')

export const feedbackUnreadCount = () =>
  request.get('/feedback/unread-count')

export const feedbackSubmit = (payload) =>
  request.post('/feedback', payload)

export const feedbackListMine = (params = { current: 1, size: 20 }) =>
  request.get('/feedback/my', { params })

export const feedbackListAdmin = (params = { current: 1, size: 20 }) =>
  request.get('/feedback/admin', { params })

export const feedbackDetail = (id) =>
  request.get(`/feedback/${id}`)

export const feedbackAddReply = (id, payload) =>
  request.post(`/feedback/${id}/replies`, payload)

export const feedbackResolve = (id) =>
  request.patch(`/feedback/${id}/resolve`, {})

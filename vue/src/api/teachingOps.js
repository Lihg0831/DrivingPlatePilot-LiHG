import request from './request'

export const fetchCoachSchedules = (params) =>
  request.get('/teaching-ops/schedules', { params })

export const saveCoachSchedules = (coachId, slots) =>
  request.put('/teaching-ops/schedules', slots, {
    params: coachId != null && coachId !== '' ? { coachId } : {},
  })

export const fetchCoachLeaves = (params) =>
  request.get('/teaching-ops/leaves', { params })

export const submitCoachLeave = (data) =>
  request.post('/teaching-ops/leaves', data)

export const reviewCoachLeave = (id, data) =>
  request.put(`/teaching-ops/leaves/${id}/review`, data)

export const cancelCoachLeave = (id) =>
  request.put(`/teaching-ops/leaves/${id}/cancel`)

export const fetchVehicles = (params) =>
  request.get('/teaching-ops/vehicles', { params })

export const createVehicle = (data) =>
  request.post('/teaching-ops/vehicles', data)

export const updateVehicle = (id, data) =>
  request.put(`/teaching-ops/vehicles/${id}`, data)

export const updateVehicleStatus = (id, status) =>
  request.put(`/teaching-ops/vehicles/${id}/status`, null, { params: { status } })

export const deleteVehicle = (id) =>
  request.delete(`/teaching-ops/vehicles/${id}`)

export const fetchAvailableSlots = (params) =>
  request.get('/appointments/available-slots', { params })

export const fetchSchoolExamPolicy = (params) =>
  request.get('/schools/my/exam-policy', { params })

export const updateSchoolExamPolicy = (data, params) =>
  request.put('/schools/my/exam-policy', data, { params })

export const updateStudentLearningPermit = (studentId, data) =>
  request.put(`/exam-registrations/students/${studentId}/learning-permit`, data)

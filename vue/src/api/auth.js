import request from './request'

export function login(data) {
  return request.post('/auth/login', data)
}

export function registerStudent(data) {
  return request.post('/auth/register/student', data)
}

export function registerCoach(data) {
  return request.post('/auth/register/coach', data)
}

export function registerSchool(data) {
  return request.post('/auth/register/school', data)
}

export function fetchMe(config) {
  return config !== undefined ? request.get('/auth/me', config) : request.get('/auth/me')
}

export function updateMyProfile(data) {
  return request.put('/auth/me', data)
}

export function changeMyPassword(data) {
  return request.put('/auth/password', data)
}

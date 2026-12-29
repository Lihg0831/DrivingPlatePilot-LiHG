import request from './request'

export function login(data) {
  return request.post('/auth/login', data)
}

export function fetchCaptcha(config) {
  return request.get('/auth/captcha', config ? { skipAuth: true, ...config } : { skipAuth: true })
}

export function refreshAuthToken(refreshToken, config) {
  return request.post(
    '/auth/refresh',
    { refreshToken },
    config ? { skipAuth: true, ...config } : { skipAuth: true },
  )
}

export function logoutApi(refreshToken) {
  const payload = refreshToken ? { refreshToken } : {}
  return request.post('/auth/logout', payload, {
    silentError: true,
    skipUnauthorizedRedirect: true,
  })
}

export function sendPasswordResetCode(payload) {
  return request.post('/auth/password/reset-code', payload, { skipAuth: true })
}

export function resetPasswordByEmail(payload) {
  return request.post('/auth/password/reset', payload, { skipAuth: true })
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

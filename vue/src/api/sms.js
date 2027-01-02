import request from './request'

export function fetchSmsCaptcha(config) {
  return request.get('/auth/captcha', config ? { skipAuth: true, ...config } : { skipAuth: true })
}

export function sendSmsCode(payload) {
  return request.post('/auth/sms/send', payload, { skipAuth: true })
}

export function loginBySms(payload) {
  return request.post('/auth/login/sms', payload, { skipAuth: true })
}

export function bindPhone(payload) {
  return request.post('/auth/phone/bind', payload)
}

import { beforeEach, describe, expect, it, vi } from 'vitest'

const requestMock = vi.hoisted(() => ({
  get: vi.fn(),
  post: vi.fn(),
}))

vi.mock('./request', () => ({
  default: requestMock,
}))

import { bindPhone, fetchSmsCaptcha, loginBySms, sendSmsCode } from './sms'

describe('sms api module', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('calls sms endpoints with proper skipAuth flags', async () => {
    requestMock.get.mockResolvedValueOnce({ captchaId: 'c1' })
    await fetchSmsCaptcha({ silentError: true })
    expect(requestMock.get).toHaveBeenCalledWith('/auth/captcha', { skipAuth: true, silentError: true })

    requestMock.post.mockResolvedValueOnce({ maskedPhone: '138****5678' })
    await sendSmsCode({ phone: '13812345678', bizType: 'LOGIN', captchaId: 'c1', captchaCode: '12' })
    expect(requestMock.post).toHaveBeenCalledWith(
      '/auth/sms/send',
      { phone: '13812345678', bizType: 'LOGIN', captchaId: 'c1', captchaCode: '12' },
      { skipAuth: true },
    )

    requestMock.post.mockResolvedValueOnce({ token: 'jwt-1' })
    await loginBySms({ phone: '13812345678', code: '654321', autoRegisterStudent: true })
    expect(requestMock.post).toHaveBeenCalledWith(
      '/auth/login/sms',
      { phone: '13812345678', code: '654321', autoRegisterStudent: true },
      { skipAuth: true },
    )

    requestMock.post.mockResolvedValueOnce({ phone: '13812345678' })
    await bindPhone({ newPhone: '13812345678', newPhoneCode: '654321', currentPassword: 'Pass1234' })
    expect(requestMock.post).toHaveBeenCalledWith(
      '/auth/phone/bind',
      { newPhone: '13812345678', newPhoneCode: '654321', currentPassword: 'Pass1234' },
    )
  })
})

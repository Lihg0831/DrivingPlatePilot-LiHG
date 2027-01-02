import { readFileSync } from 'node:fs'
import { createPinia, setActivePinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import Login from './Login.vue'
import { useUserStore } from '@/stores/user'

const routerPush = vi.hoisted(() => vi.fn())
const routeState = vi.hoisted(() => ({ query: {} }))
const loginApi = vi.hoisted(() => vi.fn())
const fetchCaptchaApi = vi.hoisted(() => vi.fn())
const sendPasswordResetCodeApi = vi.hoisted(() => vi.fn())
const resetPasswordByEmailApi = vi.hoisted(() => vi.fn())
const sendSmsCodeApi = vi.hoisted(() => vi.fn())
const loginBySmsApi = vi.hoisted(() => vi.fn())

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: routerPush }),
  useRoute: () => routeState,
}))

vi.mock('@/api/auth', () => ({
  login: loginApi,
  fetchCaptcha: fetchCaptchaApi,
  sendPasswordResetCode: sendPasswordResetCodeApi,
  resetPasswordByEmail: resetPasswordByEmailApi,
}))

vi.mock('@/api/sms', () => ({
  sendSmsCode: sendSmsCodeApi,
  loginBySms: loginBySmsApi,
}))

vi.mock('@/api/request', () => ({
  isHandledApiError: () => false,
}))

vi.mock('@/router', () => ({
  defaultWorkspacePath: (role) => (role === 'COACH' ? '/app/coach-students' : '/app/student-driving'),
}))

const loginStubs = {
  RouterLink: {
    props: ['to'],
    template: '<a :href="typeof to === \'string\' ? to : to.path"><slot /></a>',
  },
  ElForm: {
    props: ['model', 'rules'],
    methods: {
      validate: () => Promise.resolve(true),
    },
    template: '<form @submit.prevent="$emit(\'submit\', $event)"><slot /></form>',
  },
  ElFormItem: {
    props: ['prop'],
    template: '<div class="form-item"><slot /></div>',
  },
  ElInput: {
    props: ['modelValue', 'type', 'placeholder', 'autocomplete', 'size', 'showPassword', 'prefixIcon'],
    emits: ['update:modelValue'],
    template: '<input :type="type || \'text\'" :value="modelValue" :placeholder="placeholder" :autocomplete="autocomplete" @input="$emit(\'update:modelValue\', $event.target.value)" />',
  },
  ElButton: {
    props: ['loading', 'nativeType', 'type'],
    template: '<button :type="nativeType || \'button\'" :disabled="loading"><slot /></button>',
  },
  ElCard: {
    template: '<div class="el-card"><slot /></div>',
  },
}

function mountLogin() {
  const pinia = createPinia()
  setActivePinia(pinia)
  return mount(Login, {
    global: {
      plugins: [pinia],
      stubs: loginStubs,
    },
  })
}

describe('Login page architectural light split-screen redesign', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    routeState.query = {}
    localStorage.clear()
  })

  it('renders left showcase with low-opacity decorative home-hero background, AI preview card, and graceful error fallback', async () => {
    const wrapper = mountLogin()

    const showcase = wrapper.get('.login-showcase')
    const bgImg = showcase.get('img.showcase-bg-img')
    expect(bgImg.attributes('alt')).toBe('')
    expect(bgImg.attributes('aria-hidden')).toBe('true')
    expect(bgImg.attributes('src')).toBeTruthy()

    expect(showcase.text()).toContain('驾考直通车')
    expect(showcase.text()).toContain('261、145、520')
    expect(showcase.text()).toContain('能力示例：科一/科四交规解析')
    expect(showcase.text()).not.toContain('兰剑')
    expect(showcase.text()).not.toContain('2980')

    await bgImg.trigger('error')
    expect(showcase.find('img.showcase-bg-img').exists()).toBe(false)
  })

  it('renders explicit labels, BrandMark mono variant, and all four navigation routes', () => {
    const wrapper = mountLogin()

    expect(wrapper.findComponent({ name: 'BrandMark' }).exists() || wrapper.find('svg[aria-label="驾考直通车"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('用户名')
    expect(wrapper.text()).toContain('密码')

    const hrefs = wrapper.findAll('.links a').map((a) => a.attributes('href'))
    expect(hrefs).toEqual(['/register', '/register/coach', '/register/school', '/'])
  })

  it('submits credentials, stores auth, and redirects to query redirect or role default path', async () => {
    loginApi.mockResolvedValueOnce({
      token: 'jwt-123',
      user: { id: 7, username: 'stu1', roleCode: 'STUDENT' },
    })
    routeState.query = { redirect: '/' }

    const wrapper = mountLogin()
    const inputs = wrapper.findAll('input')
    await inputs[0].setValue('stu1')
    await inputs[1].setValue('pass123')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    const store = useUserStore()
    expect(loginApi).toHaveBeenCalledWith({ username: 'stu1', password: 'pass123' })
    expect(store.token).toBe('jwt-123')
    expect(routerPush).toHaveBeenCalledWith('/')
  })

  it('uses an atmospheric daylight backdrop and higher-contrast showcase background photo while preserving readability', () => {
    const source = readFileSync('src/views/Login.vue', 'utf8')

    expect(source).not.toContain('#10261f')
    expect(source).not.toContain('#164436')
    expect(source).toContain('home-hero.jpg')
    expect(source).toContain('variant="mono"')
    expect(source).toMatch(/\.showcase-bg-img\s*\{[^}]*opacity:\s*0\.[4-6]\d?;/)
    expect(source).toMatch(/\.showcase-bg-img\s*\{[^}]*contrast\(1\.[1-3]\d?\)/)
    expect(source).toMatch(/\.login-page::before\s*\{[^}]*radial-gradient/)
    expect(source).toMatch(/\.login-page\s*\{[^}]*radial-gradient/)
    expect(source).toContain('login-page-foot')
  })

  it('auto-reveals SVG captcha on 4011 error, submits captchaId/captchaCode, and shows lockout banner on 423', async () => {
    fetchCaptchaApi.mockResolvedValueOnce({
      captchaId: 'cap-101',
      svgDataUri: 'data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=',
      expireSeconds: 180,
    })
    loginApi.mockRejectedValueOnce(Object.assign(new Error('请输入图形验证码'), { code: 4011 }))

    const wrapper = mountLogin()
    const inputs = wrapper.findAll('input')
    await inputs[0].setValue('stu1')
    await inputs[1].setValue('wrong1')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(fetchCaptchaApi).toHaveBeenCalledTimes(1)
    expect(wrapper.find('[data-testid="login-captcha-box"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="login-captcha-refresh"] img').attributes('src')).toBe(
      'data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=',
    )

    // Submit with captcha -> succeeds with refreshToken
    loginApi.mockResolvedValueOnce({
      token: 'jwt-with-cap',
      refreshToken: 'rt-with-cap',
      user: { id: 7, username: 'stu1', roleCode: 'STUDENT' },
    })
    await wrapper.get('[data-testid="login-captcha-input"]').setValue('12')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(loginApi).toHaveBeenLastCalledWith({
      username: 'stu1',
      password: 'wrong1',
      captchaId: 'cap-101',
      captchaCode: '12',
    })
    expect(useUserStore().refreshToken).toBe('rt-with-cap')

    // 423 lockout banner
    loginApi.mockRejectedValueOnce(Object.assign(new Error('连续失败 5 次，已锁定 15 分钟'), { code: 423 }))
    await wrapper.get('form').trigger('submit')
    await flushPromises()
    expect(wrapper.get('[data-testid="login-lockout-banner"]').text()).toContain('锁定 15 分钟')
  })

  it('supports forgot-password dialog with SVG captcha, 60s email code cooldown, and strong password reset', async () => {
    fetchCaptchaApi.mockResolvedValueOnce({
      captchaId: 'cap-reset-1',
      svgDataUri: 'data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=',
      expireSeconds: 180,
    })
    sendPasswordResetCodeApi.mockResolvedValueOnce(null)
    resetPasswordByEmailApi.mockResolvedValueOnce(null)

    const wrapper = mountLogin()
    await wrapper.get('[data-testid="forgot-password-btn"]').trigger('click')
    await flushPromises()

    expect(wrapper.find('[data-testid="password-reset-dialog"]').exists()).toBe(true)
    expect(fetchCaptchaApi).toHaveBeenCalledTimes(1)

    await wrapper.get('[data-testid="reset-username"]').setValue('stu_mail')
    await wrapper.get('[data-testid="reset-email"]').setValue('stu@qq.com')
    await wrapper.get('[data-testid="reset-captcha-input"]').setValue('15')
    await wrapper.get('[data-testid="reset-send-code-btn"]').trigger('click')
    await flushPromises()

    expect(sendPasswordResetCodeApi).toHaveBeenCalledWith({
      username: 'stu_mail',
      email: 'stu@qq.com',
      captchaId: 'cap-reset-1',
      captchaCode: '15',
    })
    expect(wrapper.get('[data-testid="reset-send-code-btn"]').text()).toContain('60s')

    // Weak password blocked client-side
    await wrapper.get('[data-testid="reset-email-code"]').setValue('123456')
    await wrapper.get('[data-testid="reset-new-password"]').setValue('12345678')
    await wrapper.get('[data-testid="reset-confirm-password"]').setValue('12345678')
    await wrapper.get('[data-testid="password-reset-dialog"] form').trigger('submit')
    await flushPromises()
    expect(resetPasswordByEmailApi).not.toHaveBeenCalled()
    expect(wrapper.get('[data-testid="reset-error"]').text()).toContain('字母和数字')

    // Strong password succeeds
    await wrapper.get('[data-testid="reset-new-password"]').setValue('Abcd1234')
    await wrapper.get('[data-testid="reset-confirm-password"]').setValue('Abcd1234')
    await wrapper.get('[data-testid="password-reset-dialog"] form').trigger('submit')
    await flushPromises()

    expect(resetPasswordByEmailApi).toHaveBeenCalledWith({
      username: 'stu_mail',
      email: 'stu@qq.com',
      code: '123456',
      newPassword: 'Abcd1234',
    })
    expect(wrapper.find('[data-testid="password-reset-dialog"]').exists()).toBe(false)
  })

  it('supports SMS OTP tab login with SVG captcha, 60s countdown, and SMS password reset', async () => {
    fetchCaptchaApi.mockResolvedValue({
      captchaId: 'cap-sms-1',
      svgDataUri: 'data:image/svg+xml;base64,PHN2Zz48L3N2Zz4=',
      expireSeconds: 180,
    })
    sendSmsCodeApi.mockResolvedValueOnce({ maskedPhone: '138****5678', cooldownSeconds: 60 })
    loginBySmsApi.mockResolvedValueOnce({
      token: 'jwt-sms-1',
      refreshToken: 'rt-sms-1',
      user: { id: 9, username: 'stu_5678', roleCode: 'STUDENT' },
    })

    const wrapper = mountLogin()
    await wrapper.get('[data-testid="login-tab-sms"]').trigger('click')
    await flushPromises()

    expect(fetchCaptchaApi).toHaveBeenCalledTimes(1)
    expect(wrapper.find('[data-testid="sms-login-form"]').exists()).toBe(true)

    await wrapper.get('[data-testid="sms-phone-input"]').setValue('13812345678')
    await wrapper.get('[data-testid="sms-captcha-input"]').setValue('14')
    await wrapper.get('[data-testid="sms-send-code-btn"]').trigger('click')
    await flushPromises()

    expect(sendSmsCodeApi).toHaveBeenCalledWith({
      phone: '13812345678',
      bizType: 'LOGIN',
      captchaId: 'cap-sms-1',
      captchaCode: '14',
    })
    expect(wrapper.get('[data-testid="sms-send-code-btn"]').text()).toContain('60s')

    await wrapper.get('[data-testid="sms-code-input"]').setValue('654321')
    await wrapper.get('[data-testid="sms-auto-register-checkbox"]').setValue(true)
    await wrapper.get('[data-testid="sms-login-form"]').trigger('submit')
    await flushPromises()

    expect(loginBySmsApi).toHaveBeenCalledWith({
      phone: '13812345678',
      code: '654321',
      autoRegisterStudent: true,
    })
    expect(useUserStore().token).toBe('jwt-sms-1')
    expect(routerPush).toHaveBeenCalledWith('/app/student-driving')

    // SMS password reset channel
    sendPasswordResetCodeApi.mockResolvedValueOnce(null)
    resetPasswordByEmailApi.mockResolvedValueOnce(null)

    await wrapper.get('[data-testid="login-tab-password"]').trigger('click')
    await wrapper.get('[data-testid="forgot-password-btn"]').trigger('click')
    await flushPromises()

    await wrapper.get('[data-testid="reset-channel-sms"]').trigger('click')
    await wrapper.get('[data-testid="reset-username"]').setValue('stu_sms')
    await wrapper.get('[data-testid="reset-phone"]').setValue('13911112222')
    await wrapper.get('[data-testid="reset-captcha-input"]').setValue('9')
    await wrapper.get('[data-testid="reset-send-code-btn"]').trigger('click')
    await flushPromises()

    expect(sendPasswordResetCodeApi).toHaveBeenCalledWith({
      channel: 'SMS',
      username: 'stu_sms',
      phone: '13911112222',
      captchaId: 'cap-sms-1',
      captchaCode: '9',
    })

    await wrapper.get('[data-testid="reset-email-code"]').setValue('778899')
    await wrapper.get('[data-testid="reset-new-password"]').setValue('StrongPass99')
    await wrapper.get('[data-testid="reset-confirm-password"]').setValue('StrongPass99')
    await wrapper.get('[data-testid="password-reset-dialog"] form').trigger('submit')
    await flushPromises()

    expect(resetPasswordByEmailApi).toHaveBeenCalledWith({
      channel: 'SMS',
      username: 'stu_sms',
      phone: '13911112222',
      code: '778899',
      newPassword: 'StrongPass99',
    })
  })
})

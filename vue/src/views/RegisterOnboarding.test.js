import { createPinia, setActivePinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import Register from './Register.vue'
import RegisterCoach from './RegisterCoach.vue'
import RegisterSchool from './RegisterSchool.vue'

const routerPush = vi.hoisted(() => vi.fn())
const routeState = vi.hoisted(() => ({ query: {} }))
const authMocks = vi.hoisted(() => ({
  login: vi.fn(),
  registerStudent: vi.fn(),
  registerCoach: vi.fn(),
  registerSchool: vi.fn(),
}))
const bizMocks = vi.hoisted(() => ({
  schoolsPublic: vi.fn(),
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: routerPush }),
  useRoute: () => routeState,
}))
vi.mock('@/api/auth', () => authMocks)
vi.mock('@/api/biz', () => bizMocks)
vi.mock('@/api/request', () => ({ isHandledApiError: () => false }))
vi.mock('@/router', () => ({ defaultWorkspacePath: () => '/app/dashboard' }))

const formStubs = {
  RouterLink: {
    props: ['to'],
    template: '<a :href="typeof to === \'string\' ? to : to.path"><slot /></a>',
  },
  AuthSplitLayout: {
    template: '<div><slot /><slot name="footer" /></div>',
  },
  ElForm: {
    props: ['model', 'rules'],
    methods: { validate: () => Promise.resolve(true) },
    template: '<form @submit.prevent="$emit(\'submit\', $event)"><slot /></form>',
  },
  ElFormItem: { template: '<div><slot /></div>' },
  ElInput: {
    props: ['modelValue', 'type', 'placeholder', 'size', 'autocomplete'],
    emits: ['update:modelValue'],
    template: '<input :value="modelValue" :placeholder="placeholder" @input="$emit(\'update:modelValue\', $event.target.value)" />',
  },
  ElSelect: {
    props: ['modelValue'],
    emits: ['update:modelValue'],
    template: '<select :value="modelValue" @change="$emit(\'update:modelValue\', Number($event.target.value))"><slot /></select>',
  },
  ElOption: {
    props: ['label', 'value'],
    template: '<option :value="value">{{ label }}</option>',
  },
  ElButton: {
    props: ['nativeType', 'loading'],
    template: '<button :type="nativeType || \'button\'" :disabled="loading"><slot /></button>',
  },
}

function mountView(Comp) {
  const pinia = createPinia()
  setActivePinia(pinia)
  return mount(Comp, {
    global: {
      plugins: [pinia],
      stubs: formStubs,
    },
  })
}

describe('Tri-role registration onboarding views (AC-S1-02 / AC-S1-03)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    routeState.query = {}
    bizMocks.schoolsPublic.mockResolvedValue([{ id: 9, name: '南湖驾校' }])
  })

  it('RegisterSchool submits licenseNo + optional email and shows pending-review card without auto-login', async () => {
    authMocks.registerSchool.mockResolvedValueOnce({
      pendingReview: true,
      message: '驾校入驻申请已提交，请等待平台管理员审核通过后登录',
    })

    const wrapper = mountView(RegisterSchool)
    const inputs = wrapper.findAll('input')
    await inputs[0].setValue('武汉市')
    await inputs[1].setValue('新星驾校')
    await inputs[2].setValue('武汉新星驾驶培训有限公司')
    await wrapper.get('[data-testid="school-register-licenseNo"]').setValue('91420100MA4K998877')
    await wrapper.get('[data-testid="school-register-contactPhone"]').setValue('13800138000')
    await wrapper.get('[data-testid="school-register-email"]').setValue('school@qq.com')
    await inputs[6].setValue('school_new')
    await inputs[7].setValue('pass1234')

    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(authMocks.registerSchool).toHaveBeenCalledWith({
      city: '武汉市',
      shortName: '新星驾校',
      name: '武汉新星驾驶培训有限公司',
      licenseNo: '91420100MA4K998877',
      contactPhone: '13800138000',
      email: 'school@qq.com',
      username: 'school_new',
      password: 'pass1234',
    })
    expect(authMocks.login).not.toHaveBeenCalled()
    expect(wrapper.get('[data-testid="school-pending-review-card"]').text()).toContain('等待平台管理员审核')
  })

  it('RegisterCoach shows pending card without inviteCode, and auto-logs in when inviteCode activates immediately', async () => {
    authMocks.registerCoach.mockResolvedValueOnce({
      pendingReview: true,
      message: '教练入驻申请已提交，等待所属驾校或管理员审核通过后登录',
    })

    const wrapper1 = mountView(RegisterCoach)
    await flushPromises()
    await wrapper1.get('select').setValue('9')
    const inputs1 = wrapper1.findAll('input')
    await inputs1[0].setValue('coach_pending')
    await inputs1[1].setValue('pass1234')
    await wrapper1.get('[data-testid="coach-register-licenseNo"]').setValue('JL-2026-01')
    await wrapper1.get('form').trigger('submit')
    await flushPromises()

    expect(authMocks.registerCoach).toHaveBeenCalledWith({
      schoolId: 9,
      username: 'coach_pending',
      password: 'pass1234',
      licenseNo: 'JL-2026-01',
    })
    expect(authMocks.login).not.toHaveBeenCalled()
    expect(wrapper1.get('[data-testid="coach-pending-review-card"]').text()).toContain('待所属驾校或管理员审核')

    // With valid inviteCode -> pendingReview=false -> auto-login
    authMocks.registerCoach.mockResolvedValueOnce({ pendingReview: false, message: '已激活' })
    authMocks.login.mockResolvedValueOnce({
      token: 'jwt-coach',
      refreshToken: 'rt-coach',
      user: { id: 50, roleCode: 'COACH', username: 'coach_fast' },
    })

    const wrapper2 = mountView(RegisterCoach)
    await flushPromises()
    await wrapper2.get('select').setValue('9')
    const inputs2 = wrapper2.findAll('input')
    await inputs2[0].setValue('coach_fast')
    await inputs2[1].setValue('pass1234')
    await wrapper2.get('[data-testid="coach-register-inviteCode"]').setValue('abcd2345')
    await wrapper2.get('form').trigger('submit')
    await flushPromises()

    expect(authMocks.registerCoach).toHaveBeenLastCalledWith({
      schoolId: 9,
      username: 'coach_fast',
      password: 'pass1234',
      inviteCode: 'ABCD2345',
    })
    expect(authMocks.login).toHaveBeenCalledWith({ username: 'coach_fast', password: 'pass1234' })
    expect(routerPush).toHaveBeenCalledWith('/app/dashboard')
  })

  it('Register student submits optional email and stores dual tokens on auto-login', async () => {
    authMocks.registerStudent.mockResolvedValueOnce({ pendingReview: false, message: 'ok' })
    authMocks.login.mockResolvedValueOnce({
      token: 'jwt-stu',
      refreshToken: 'rt-stu',
      user: { id: 88, roleCode: 'STUDENT', username: 'stu_mail' },
    })

    const wrapper = mountView(Register)
    const inputs = wrapper.findAll('input')
    await inputs[0].setValue('stu_mail')
    await inputs[1].setValue('pass1234')
    await wrapper.get('[data-testid="student-register-email"]').setValue('stu@qq.com')
    await wrapper.get('form').trigger('submit')
    await flushPromises()

    expect(authMocks.registerStudent).toHaveBeenCalledWith({
      username: 'stu_mail',
      password: 'pass1234',
      email: 'stu@qq.com',
    })
    expect(localStorage.getItem('ydt_refresh_token')).toBe('rt-stu')
  })
})

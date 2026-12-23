import { readFileSync } from 'node:fs'
import { createPinia, setActivePinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import Login from './Login.vue'
import { useUserStore } from '@/stores/user'

const routerPush = vi.hoisted(() => vi.fn())
const routeState = vi.hoisted(() => ({ query: {} }))
const loginApi = vi.hoisted(() => vi.fn())

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: routerPush }),
  useRoute: () => routeState,
}))

vi.mock('@/api/auth', () => ({
  login: loginApi,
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
})

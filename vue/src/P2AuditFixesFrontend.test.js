import { readFileSync, existsSync } from 'node:fs'
import { resolve } from 'node:path'
import { createPinia, setActivePinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { nextTick, reactive } from 'vue'
import { describe, expect, it, vi, beforeEach, afterEach } from 'vitest'

import { buildTestPayload } from '@/features/agent-model/agentModelForm'
import AgentModelScopeCard from '@/components/admin/AgentModelScopeCard.vue'
import MockExamSetup from '@/components/mock/MockExamSetup.vue'
import ExamResult from '@/components/mock/ExamResult.vue'
import HomeHero from '@/components/home/HomeHero.vue'
import SchoolDiscoverySection from '@/components/home/SchoolDiscoverySection.vue'
import { useUserStore } from '@/stores/user'
import { resetOfficialInfoCache } from '@/views/exam/ExamRegistration.vue'
import { useHomeMotion } from '@/features/home/useHomeMotion'

describe('P2 Frontend Audit Fixes', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
  })

  afterEach(() => {
    vi.restoreAllMocks()
    document.body.innerHTML = ''
  })

  it('DEF-07: GLOBAL card shows ENV key status and buildTestPayload falls back to KEEP when testing ENV fallback', () => {
    const form = reactive({
      providerType: 'DASHSCOPE_NATIVE',
      baseUrl: '',
      modelName: '',
      useConfig: true,
      apiKeyAction: 'REPLACE',
      apiKey: '',
      changeNote: '',
    })

    const wrapper = mount(AgentModelScopeCard, {
      props: {
        scope: 'GLOBAL',
        title: '全局默认 (GLOBAL)',
        scopeView: { revision: 0, useConfig: false, apiKeyConfigured: false },
        inheritedView: {
          providerType: 'DASHSCOPE_NATIVE',
          baseUrl: 'https://dashscope.aliyuncs.com',
          modelName: 'qwen-plus',
          apiKeyConfigured: true,
        },
        form,
        masterKeyConfigured: true,
      },
      global: {
        stubs: {
          ElCard: { template: '<div><slot name="header" /><slot /></div>' },
          ElTag: { template: '<span><slot /></span>' },
          ElButton: { template: '<button><slot /></button>' },
          ElForm: { template: '<form><slot /></form>' },
          ElFormItem: { template: '<div><slot /></div>' },
          ElSwitch: true,
          ElSelect: true,
          ElOption: true,
          ElInput: true,
          ElRadioGroup: { template: '<div><slot /></div>' },
          ElRadio: { template: '<label><slot /></label>' },
          ElAlert: true,
        },
      },
    })

    expect(wrapper.get('[data-testid="key-status-GLOBAL"]').text()).toContain('已配置')
    expect(wrapper.get('[data-testid="key-status-GLOBAL"]').text()).not.toContain('未配置')

    const payload = buildTestPayload('GLOBAL', form, { canFallbackEnvKey: true })
    expect(payload.apiKeyAction).toBe('KEEP')
    expect(payload.apiKey).toBeNull()
  })

  it('DEF-08 & STUDENT-UX-01: MockExamSetup hides SIMULATION in wrongBook mode and supports wrongBook toggle in app mode', async () => {
    const stubs = {
      'el-form': { template: '<form @submit.prevent="$emit(\'submit\')"><slot /></form>', emits: ['submit'] },
      'el-form-item': { template: '<div><slot /></div>' },
      'el-select': { template: '<div><slot /></div>' },
      'el-option': { template: '<option><slot /></option>' },
      'el-radio-group': { template: '<div><slot /></div>' },
      'el-radio-button': { props: ['value'], template: '<button type="button" :data-mode-btn="value"><slot /></button>' },
      'el-input-number': { props: ['modelValue', 'min'], template: '<input type="number" :min="min" :value="modelValue" />' },
      'el-alert': { template: '<div role="alert"><slot /></div>' },
      'el-button': { template: '<button type="submit"><slot /></button>' },
    }

    const wbWrapper = mount(MockExamSetup, {
      props: { subject: 1, mode: 'SIMULATION', questionCount: 37, wrongBook: true, wrongCount: 37 },
      global: { stubs },
    })
    expect(wbWrapper.find('[data-testid="wrong-book-mode-banner"]').exists()).toBe(true)
    expect(wbWrapper.find('[data-mode-btn="SIMULATION"]').exists()).toBe(false)

    await wbWrapper.get('form').trigger('submit')
    expect(wbWrapper.emitted('start')[0][0]).toMatchObject({
      subject: 1,
      mode: 'RANDOM',
      wrongBook: true,
    })

    const appWrapper = mount(MockExamSetup, {
      props: { subject: 1, mode: 'RANDOM', questionCount: 10, allowWrongBookToggle: true },
      global: { stubs },
    })
    const toggle = appWrapper.get('[data-testid="setup-wrong-book-toggle"]')
    await toggle.trigger('click')
    await nextTick()
    expect(appWrapper.find('[data-mode-btn="SIMULATION"]').exists()).toBe(false)
    await appWrapper.get('form').trigger('submit')
    expect(appWrapper.emitted('start')[0][0]).toMatchObject({ wrongBook: true })
  })

  it('DEF-09: SchoolDiscoverySection detail dialog uses responsive width instead of hardcoded 680px', () => {
    const src = readFileSync(resolve('src/components/home/SchoolDiscoverySection.vue'), 'utf8')
    expect(src).not.toContain('width="680px"')
    expect(src).toContain('min(92vw, 680px)')
  })

  it('DEF-10: local subject2 schematic SVG exists and database SQL has zero phototourl links', () => {
    expect(existsSync(resolve('public/images/exam-routes/subject2-schematic.svg'))).toBe(true)
    const sql = readFileSync(resolve('../database/jiakao_yidiantong.sql'), 'utf8')
    expect(sql).not.toContain('cdn.phototourl.com')
    const venueSrc = readFileSync(resolve('src/views/exam/VenueList.vue'), 'utf8')
    expect(venueSrc).toContain('#error')
  })

  it('DEF-14: ExamResult renders duration without duplicating 用时 label', () => {
    const wrapper = mount(ExamResult, {
      props: {
        result: { score: 90, passed: true, correctCount: 9, totalCount: 10, durationSec: 65, details: [] },
      },
    })
    expect(wrapper.get('.duration-value').text()).toBe('01:05')
    expect(wrapper.get('.duration-value').text()).not.toContain('用时')
  })

  it('DEF-15: HomeHero shows 进入工作台 for authenticated non-student roles instead of 登录 / 注册', () => {
    const coachHero = mount(HomeHero, {
      props: { persona: { kind: 'COACH', displayName: '李志强' }, stats: { schools: 8, coaches: 42, reviews: 10 } },
    })
    expect(coachHero.get('[data-testid="open-workspace"]').text().trim()).toBe('进入工作台')

    const guestHero = mount(HomeHero, {
      props: { persona: { kind: 'GUEST', displayName: '游客' }, stats: { schools: 8, coaches: 42, reviews: 10 } },
    })
    expect(guestHero.get('[data-testid="open-workspace"]').text().trim()).toBe('登录 / 注册')

    const studentHero = mount(HomeHero, {
      props: { persona: { kind: 'STUDENT', displayName: '金萱' }, stats: { schools: 8, coaches: 42, reviews: 10 } },
    })
    expect(studentHero.get('[data-testid="open-workspace"]').text().trim()).toBe('进入学习工作台')
  })

  it('DEF-17: useUserStore.clearAuth resets official exam info cache', async () => {
    const cacheMod = await import('@/utils/officialInfoCache')
    cacheMod.setOfficialInfoCache({ title: 'Cached Title' })
    expect(cacheMod.getOfficialInfoCache()?.title).toBe('Cached Title')

    const store = useUserStore()
    store.setAuth('tok', { id: 1, roleCode: 'STUDENT' })
    store.clearAuth()

    expect(cacheMod.getOfficialInfoCache()).toBeNull()
    expect(typeof resetOfficialInfoCache).toBe('function')
  })

  it('GUEST-UX-03: useHomeMotion locks spy overrides briefly during programmatic scrollTo', async () => {
    let observerCallback = null
    class FakeIO {
      constructor(cb) { observerCallback = cb }
      observe() {}
      disconnect() {}
    }
    vi.stubGlobal('IntersectionObserver', FakeIO)

    const root = document.createElement('div')
    for (const id of ['top', 'flow', 'exam']) {
      const el = document.createElement('section')
      el.id = id
      root.appendChild(el)
    }
    document.body.appendChild(root)

    let api
    const Host = {
      setup() {
        api = useHomeMotion({ value: root }, ['top', 'flow', 'exam'])
        return () => null
      },
    }
    mount(Host)
    await flushPromises()

    api.setActiveSection('exam', { lockMs: 900 })
    expect(api.activeSection.value).toBe('exam')

    // Intermediate intersection callback during smooth scroll must NOT override locked target
    observerCallback?.([{ target: { id: 'flow' }, isIntersecting: true, intersectionRatio: 0.8 }])
    expect(api.activeSection.value).toBe('exam')
  })
})

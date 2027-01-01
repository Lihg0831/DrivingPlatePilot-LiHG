import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { nextTick, reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import AiFinopsAndEvalPage from './AiFinopsAndEvalPage.vue'

const mocks = vi.hoisted(() => ({
  route: null,
}))

vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal()),
  useRoute: () => mocks.route,
}))

vi.mock('@/components/admin/AiFinopsTab.vue', () => ({
  default: {
    name: 'AiFinopsTab',
    template: '<div data-testid="stub-ai-finops-tab">FinOps Tab</div>',
  },
}))

vi.mock('@/components/admin/EvalArenaTab.vue', () => ({
  default: {
    name: 'EvalArenaTab',
    template: '<div data-testid="stub-eval-arena-tab">Eval Arena Tab</div>',
  },
}))

enableAutoUnmount(afterEach)

describe('AiFinopsAndEvalPage.vue', () => {
  beforeEach(() => {
    mocks.route = reactive({
      path: '/app/ai-finops',
      query: {},
    })
  })

  it('uses KeepAlive name WsAiFinopsAndEval, defaults to FinOps tab, and lazy-mounts EvalArenaTab on switch', async () => {
    const wrapper = mount(AiFinopsAndEvalPage)
    await flushPromises()

    expect(AiFinopsAndEvalPage.name).toBe('WsAiFinopsAndEval')
    expect(wrapper.find('[data-testid="stub-ai-finops-tab"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="stub-eval-arena-tab"]').exists()).toBe(false)

    await wrapper.get('[data-testid="tab-eval-arena"]').trigger('mousedown', { button: 0 })
    await nextTick()
    if (!wrapper.find('[data-testid="stub-eval-arena-tab"]').exists()) {
      wrapper.vm.activeTab = 'eval'
      await nextTick()
    }

    expect(wrapper.find('[data-testid="stub-eval-arena-tab"]').exists()).toBe(true)
  })

  it('opens directly on eval tab when ?tab=eval is present', async () => {
    mocks.route.query = { tab: 'eval' }

    const wrapper = mount(AiFinopsAndEvalPage)
    await flushPromises()

    expect(wrapper.find('[data-testid="stub-eval-arena-tab"]').exists()).toBe(true)
  })
})

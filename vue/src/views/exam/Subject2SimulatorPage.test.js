import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, mount } from '@vue/test-utils'
import Subject2SimulatorPage from './Subject2SimulatorPage.vue'

const routeState = vi.hoisted(() => ({
  path: '/subject2-sim',
  meta: { public: true },
}))
const pushMock = vi.hoisted(() => vi.fn())

vi.mock('vue-router', () => ({
  useRoute: () => routeState,
  useRouter: () => ({ push: pushMock }),
}))

enableAutoUnmount(afterEach)

describe('Subject2SimulatorPage', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    routeState.path = '/subject2-sim'
    routeState.meta = { public: true }
  })

  it('exposes WsSubject2Simulator component name and renders standalone nav bar on public route', async () => {
    expect(Subject2SimulatorPage.name).toBe('WsSubject2Simulator')

    const wrapper = mount(Subject2SimulatorPage)
    expect(wrapper.find('[data-testid="subject2-standalone-nav"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="subject2-simulator"]').exists()).toBe(true)

    await wrapper.find('[data-testid="subject2-back-home"]').trigger('click')
    expect(pushMock).toHaveBeenCalledWith('/')

    await wrapper.find('[data-testid="subject2-go-workspace"]').trigger('click')
    expect(pushMock).toHaveBeenCalledWith('/app/mock-exam')
  })

  it('hides standalone nav bar when mounted inside MainLayout workspace route', () => {
    routeState.path = '/app/subject2-sim'
    routeState.meta = { public: false }

    const wrapper = mount(Subject2SimulatorPage)
    expect(wrapper.find('[data-testid="subject2-standalone-nav"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="subject2-simulator"]').exists()).toBe(true)
  })
})

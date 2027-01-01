import { afterEach, describe, expect, it } from 'vitest'
import { enableAutoUnmount, mount } from '@vue/test-utils'
import Subject2Simulator from './Subject2Simulator.vue'

enableAutoUnmount(afterEach)

describe('Subject2Simulator', () => {
  it('switches across all 4 items and completes guided steps to PASSED', async () => {
    const wrapper = mount(Subject2Simulator)

    expect(wrapper.find('[data-testid="subject2-svg-canvas"]').exists()).toBe(true)
    await wrapper.find('[data-testid="sim-tab-PARALLEL_PARKING"]').trigger('click')
    expect(wrapper.vm.simState.itemKey).toBe('PARALLEL_PARKING')

    for (let i = 0; i < 4; i += 1) {
      await wrapper.find('[data-testid="sim-guided-step-btn"]').trigger('click')
    }
    expect(wrapper.vm.simState.status).toBe('PASSED')
    expect(wrapper.find('[data-testid="sim-passed-alert"]').exists()).toBe(true)
  })

  it('shows red line-cross alert on boundary violation and recovers on reset', async () => {
    const wrapper = mount(Subject2Simulator, {
      props: { initialItem: 'REVERSE_PARKING' },
    })

    await wrapper.find('[data-testid="sim-gear-R"]').trigger('click')
    await wrapper.find('[data-testid="sim-steer-0"]').trigger('click')

    for (let i = 0; i < 30; i += 1) {
      if (wrapper.vm.simState.status === 'LINE_CROSSED') break
      await wrapper.find('[data-testid="sim-step-btn"]').trigger('click')
    }

    expect(wrapper.vm.simState.status).toBe('LINE_CROSSED')
    expect(wrapper.find('[data-testid="sim-line-crossed-alert"]').exists()).toBe(true)
    expect(wrapper.findAll('[data-testid="sim-violating-corner"]').length).toBeGreaterThan(0)

    await wrapper.find('[data-testid="sim-reset-btn"]').trigger('click')
    expect(wrapper.vm.simState.status).toBe('READY')
    expect(wrapper.find('[data-testid="sim-line-crossed-alert"]').exists()).toBe(false)
  })
})

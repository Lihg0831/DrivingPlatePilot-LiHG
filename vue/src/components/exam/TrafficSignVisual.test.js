import { afterEach, describe, expect, it } from 'vitest'
import { enableAutoUnmount, mount } from '@vue/test-utils'
import TrafficSignVisual from './TrafficSignVisual.vue'

enableAutoUnmount(afterEach)

describe('TrafficSignVisual', () => {
  it('renders catalog metadata and memory tip for known sign SVG', async () => {
    const wrapper = mount(TrafficSignVisual, {
      props: {
        imageUrl: '/signs/stop-yield.svg',
        showName: true,
        showTip: true,
      },
    })

    expect(wrapper.find('[data-testid="traffic-sign-visual"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('禁令标志')
    expect(wrapper.text()).toContain('停车让行')
    expect(wrapper.text()).toContain('八角形')

    await wrapper.find('img').trigger('error')
    expect(wrapper.find('[data-testid="traffic-sign-fallback"]').exists()).toBe(true)
  })
})

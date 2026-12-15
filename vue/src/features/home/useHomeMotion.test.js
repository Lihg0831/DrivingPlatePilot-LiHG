import { mount } from '@vue/test-utils'
import { afterEach, describe, expect, it, vi } from 'vitest'
import { defineComponent, ref } from 'vue'
import { useHomeMotion } from './useHomeMotion'

const Harness = defineComponent({
  setup() {
    const rootRef = ref(null)
    const state = useHomeMotion(rootRef, ['top', 'flow'])
    return { rootRef, ...state }
  },
  template: '<div ref="rootRef"><section id="top" data-reveal></section><section id="flow" data-reveal></section></div>',
})

describe('useHomeMotion', () => {
  afterEach(() => {
    vi.unstubAllGlobals()
  })

  it('skips scroll-reveal hiding when prefers-reduced-motion is enabled', () => {
    vi.stubGlobal('matchMedia', vi.fn().mockReturnValue({ matches: true }))
    const observerSpy = vi.fn(() => ({ observe: vi.fn(), unobserve: vi.fn(), disconnect: vi.fn() }))
    vi.stubGlobal('IntersectionObserver', observerSpy)

    const wrapper = mount(Harness)

    expect(wrapper.classes()).not.toContain('motion-ready')
    wrapper.unmount()
  })

  it('activates motion-ready and reveals sections when IntersectionObserver triggers', () => {
    vi.stubGlobal('matchMedia', vi.fn().mockReturnValue({ matches: false }))
    const callbacks = []
    class MockObserver {
      constructor(cb) { callbacks.push(cb) }
      observe() {}
      unobserve() {}
      disconnect() {}
    }
    vi.stubGlobal('IntersectionObserver', MockObserver)

    const wrapper = mount(Harness)
    const flowEl = wrapper.get('#flow').element
    flowEl.getBoundingClientRect = () => ({ top: 2000 })

    expect(wrapper.classes()).toContain('motion-ready')
    callbacks[callbacks.length - 1]([{ target: flowEl, isIntersecting: true }])
    expect(flowEl.classList.contains('is-revealed')).toBe(true)

    wrapper.vm.setActiveSection('flow')
    expect(wrapper.vm.activeSection).toBe('flow')
    wrapper.unmount()
  })
})

import { readFileSync } from 'node:fs'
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
    document.body.innerHTML = ''
    Object.defineProperty(window, 'scrollY', { configurable: true, value: 0 })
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

  it('defaults to AI-first section order with ai right after top', () => {
    vi.stubGlobal('matchMedia', vi.fn().mockReturnValue({ matches: true }))
    const observedIds = []
    class MockObserver {
      observe(el) { observedIds.push(el.id) }
      unobserve() {}
      disconnect() {}
    }
    vi.stubGlobal('IntersectionObserver', MockObserver)

    const DefaultOrderHarness = defineComponent({
      setup() {
        const rootRef = ref(null)
        return { rootRef, ...useHomeMotion(rootRef) }
      },
      template: `
        <div ref="rootRef">
          <section id="top"></section>
          <section id="ai"></section>
          <section id="flow"></section>
          <section id="exam"></section>
          <section id="schools"></section>
          <section id="enroll"></section>
        </div>
      `,
    })

    const wrapper = mount(DefaultOrderHarness, { attachTo: document.body })
    expect(observedIds).toEqual(['top', 'ai', 'flow', 'exam', 'schools', 'enroll'])
    wrapper.unmount()
  })

  it('keeps top active near scrollY = 0 unless explicitly locked, then activates ai once scrolled past top', () => {
    vi.stubGlobal('matchMedia', vi.fn().mockReturnValue({ matches: true }))
    let spyCallback = null
    class MockObserver {
      constructor(cb) { spyCallback = cb }
      observe() {}
      unobserve() {}
      disconnect() {}
    }
    vi.stubGlobal('IntersectionObserver', MockObserver)

    const TopPriorityHarness = defineComponent({
      setup() {
        const rootRef = ref(null)
        return { rootRef, ...useHomeMotion(rootRef, ['top', 'ai', 'flow']) }
      },
      template: '<div ref="rootRef"><section id="top"></section><section id="ai"></section><section id="flow"></section></div>',
    })

    Object.defineProperty(window, 'scrollY', { configurable: true, value: 0 })
    const wrapper = mount(TopPriorityHarness, { attachTo: document.body })
    const aiEl = wrapper.get('#ai').element

    // At top of page, #ai dominating the observer band must not steal highlight from 首页 (#top)
    spyCallback([{ target: aiEl, isIntersecting: true, intersectionRatio: 0.9 }])
    expect(wrapper.vm.activeSection).toBe('top')

    // Explicit click lock on AI must not be overwritten by top scroll event
    wrapper.vm.setActiveSection('ai', { lockMs: 900 })
    window.dispatchEvent(new Event('scroll'))
    expect(wrapper.vm.activeSection).toBe('ai')

    // Once scrolled down past threshold and unlocked, #ai becomes active normally
    wrapper.vm.setActiveSection('top', { lockMs: 0 })
    Object.defineProperty(window, 'scrollY', { configurable: true, value: 160 })
    window.dispatchEvent(new Event('scroll'))
    spyCallback([{ target: aiEl, isIntersecting: true, intersectionRatio: 0.9 }])
    expect(wrapper.vm.activeSection).toBe('ai')

    // Scrolling back to top restores #top
    Object.defineProperty(window, 'scrollY', { configurable: true, value: 0 })
    window.dispatchEvent(new Event('scroll'))
    expect(wrapper.vm.activeSection).toBe('top')
    wrapper.unmount()
  })

  it('uses clean daylight theme-color in vue/index.html', () => {
    const indexHtml = readFileSync('index.html', 'utf8')
    expect(indexHtml).toContain('<meta name="theme-color" content="#f7f8fa">')
  })
})

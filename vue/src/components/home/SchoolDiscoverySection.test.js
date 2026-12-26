import { enableAutoUnmount, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { readFileSync } from 'node:fs'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import SchoolDiscoverySection from './SchoolDiscoverySection.vue'

const dialogStub = {
  template: '<div v-if="modelValue" role="dialog"><slot /></div>',
  props: {
    modelValue: Boolean,
    appendToBody: Boolean,
  },
}

function mountDiscovery(props = {}, options = {}) {
  return mount(SchoolDiscoverySection, {
    props,
    global: { stubs: { ElDialog: dialogStub } },
    ...options,
  })
}

function createReviews(count, prefix = '评价') {
  return Array.from({ length: count }, (_, index) => ({
    id: index + 1,
    reviewerLabel: `学员${index + 1}`,
    schoolName: '安心驾校',
    coachName: '李教练',
    schoolStars: 5,
    coachStars: 4.5,
    createTime: '2026-12-01 10:00:00',
    content: `${prefix}${index + 1}`,
  }))
}

function createRafController() {
  let nextId = 1
  let now = 0
  const callbacks = new Map()
  const requestSpy = vi.fn((callback) => {
    const id = nextId++
    callbacks.set(id, callback)
    return id
  })
  const cancelSpy = vi.fn((id) => {
    callbacks.delete(id)
  })
  globalThis.requestAnimationFrame = requestSpy
  globalThis.cancelAnimationFrame = cancelSpy
  return {
    requestSpy,
    cancelSpy,
    get pendingCount() {
      return callbacks.size
    },
    step(deltaMs = 16) {
      now += deltaMs
      const batch = Array.from(callbacks.entries())
      callbacks.clear()
      for (const [, cb] of batch) {
        cb(now)
      }
    },
    runFrames(count, deltaMs = 16) {
      for (let i = 0; i < count; i += 1) {
        this.step(deltaMs)
      }
    },
  }
}

function setElementGeometry(element, { clientHeight, offsetHeight }) {
  if (clientHeight !== undefined) {
    Object.defineProperty(element, 'clientHeight', { value: clientHeight, configurable: true })
  }
  if (offsetHeight !== undefined) {
    Object.defineProperty(element, 'offsetHeight', { value: offsetHeight, configurable: true })
  }
}

enableAutoUnmount(afterEach)

let originalMatchMedia
let originalRequestAnimationFrame
let originalCancelAnimationFrame
let originalResizeObserver

beforeEach(() => {
  originalMatchMedia = globalThis.matchMedia
  originalRequestAnimationFrame = globalThis.requestAnimationFrame
  originalCancelAnimationFrame = globalThis.cancelAnimationFrame
  originalResizeObserver = globalThis.ResizeObserver
})

afterEach(() => {
  vi.useRealTimers()
  vi.restoreAllMocks()
  globalThis.matchMedia = originalMatchMedia
  globalThis.requestAnimationFrame = originalRequestAnimationFrame
  globalThis.cancelAnimationFrame = originalCancelAnimationFrame
  globalThis.ResizeObserver = originalResizeObserver
})

describe('SchoolDiscoverySection', () => {
  it('renders the public review API fields and separate school and coach scores', () => {
    const wrapper = mountDiscovery({
      reviews: [{
        reviewerLabel: '王同学',
        schoolName: '安心驾校',
        coachName: '李教练',
        schoolStars: 5,
        coachStars: 4,
        createTime: '2026-09-01',
      }],
    })

    expect(wrapper.text()).toContain('王同学')
    expect(wrapper.text()).toContain('安心驾校 · 李教练')
    expect(wrapper.text()).toContain('驾校评分：★★★★★ 5.0 分')
    expect(wrapper.text()).toContain('教练评分：★★★★★ 4.0 分')
    expect(wrapper.text()).toContain('2026-09-01')
  })

  it('keeps the explicit empty review copy when review content is missing', () => {
    const wrapper = mountDiscovery({
      reviews: [{ reviewerLabel: '赵同学', schoolStars: 4, coachStars: 4 }],
    })

    expect(wrapper.text()).toContain('暂无文字评价')
  })

  it('renders an explicit review error without leaving an empty carousel region', () => {
    const retryReviews = vi.fn()
    const wrapper = mountDiscovery({
      reviews: [],
      reviewError: '评价服务暂时不可用',
      retryReviews,
    })

    expect(wrapper.text()).toContain('评价服务暂时不可用')
    expect(wrapper.find('[data-testid="reviews-carousel"]').exists()).toBe(false)
    expect(wrapper.findAll('.review-item')).toHaveLength(0)
    expect(wrapper.findAll('button').filter((button) => button.text() === '重试')).toHaveLength(1)
  })

  it('handles an empty-to-single review transition without creating an animation loop or blank track', async () => {
    const raf = createRafController()
    const wrapper = mountDiscovery({ reviews: [] })

    expect(wrapper.find('[data-testid="reviews-carousel"]').exists()).toBe(false)
    expect(raf.pendingCount).toBe(0)

    await wrapper.setProps({ reviews: [{ id: 1, content: '恢复后的评价' }] })

    expect(wrapper.find('[data-testid="reviews-carousel"]').exists()).toBe(true)
    expect(wrapper.find('.review-item').isVisible()).toBe(true)
    expect(wrapper.text()).toContain('恢复后的评价')
    expect(wrapper.find('[data-testid="review-group-clone"]').exists()).toBe(false)
    expect(raf.pendingCount).toBe(0)
  })

  it('handles a single-to-empty review transition without leaving a blank track or animation frame', async () => {
    const raf = createRafController()
    const wrapper = mountDiscovery({ reviews: [{ id: 1, content: '即将移除的评价' }] })

    expect(wrapper.find('[data-testid="reviews-carousel"]').exists()).toBe(true)
    expect(raf.pendingCount).toBe(0)

    await wrapper.setProps({ reviews: [] })

    expect(wrapper.find('[data-testid="reviews-carousel"]').exists()).toBe(false)
    expect(wrapper.findAll('.review-item')).toHaveLength(0)
    expect(wrapper.vm.reviewScrollOffset).toBe(0)
    expect(raf.pendingCount).toBe(0)
  })

  it('renders a seamless vertical marquee with an aria-hidden clone group and scrolls smoothly upward via requestAnimationFrame', async () => {
    const raf = createRafController()
    const wrapper = mountDiscovery({
      reviews: createReviews(8),
      reviewScrollSpeedPxPerSec: 30,
    }, { attachTo: document.body })

    const carousel = wrapper.get('[data-testid="reviews-carousel"]')
    const viewport = wrapper.get('[data-testid="review-viewport"]')
    const track = wrapper.get('[data-testid="review-track"]')
    const primaryGroup = wrapper.get('[data-testid="review-group-primary"]')
    const cloneGroup = wrapper.get('[data-testid="review-group-clone"]')

    expect(carousel.attributes('data-scroll-mode')).toBe('marquee')
    expect(carousel.attributes('data-scroll-state')).toBe('scrolling')
    expect(carousel.attributes('data-review-count')).toBe('8')
    expect(viewport.classes()).toContain('is-looping')
    expect(primaryGroup.findAll('.review-item')).toHaveLength(8)
    expect(cloneGroup.attributes('aria-hidden')).toBe('true')
    expect(cloneGroup.findAll('.review-item')).toHaveLength(8)
    expect(wrapper.get('[data-testid="review-slide-0"]').attributes('aria-label')).toBe('第 1 条评价，共 8 条')
    expect(wrapper.get('[data-testid="review-stream-status"]').text()).toContain('自动滚动中')
    expect(wrapper.get('[data-testid="review-stream-status"]').text()).toContain('共 8 条')

    // First frame establishes timestamp baseline, subsequent frames advance smoothly at 30px/s
    raf.step(16)
    raf.runFrames(10, 50) // 500ms at 30px/s = 15px
    await nextTick()

    expect(wrapper.vm.reviewScrollOffset).toBeCloseTo(15, 1)
    expect(track.attributes('style')).toContain('translate3d(0, -15px, 0)')
    expect(Number(carousel.attributes('data-scroll-offset'))).toBe(15)
  })

  it('wraps the scroll offset seamlessly modulo loop height without jumping back to zero early', async () => {
    const raf = createRafController()
    const wrapper = mountDiscovery({
      reviews: createReviews(6),
      reviewScrollSpeedPxPerSec: 100,
    }, { attachTo: document.body })

    setElementGeometry(wrapper.get('[data-testid="review-viewport"]').element, { clientHeight: 300 })
    setElementGeometry(wrapper.get('[data-testid="review-group-primary"]').element, { offsetHeight: 600 })
    wrapper.vm.measureReviewLayout()
    await nextTick()

    raf.step(16) // baseline
    // Advance 6.5 seconds (in 100ms chunks, respecting max frame dt clamp) -> 650px mod 600px = 50px
    raf.runFrames(65, 100)
    await nextTick()

    expect(wrapper.vm.reviewScrollOffset).toBeCloseTo(50, 1)
    expect(wrapper.get('[data-testid="review-track"]').attributes('style')).toContain('translate3d(0, -50px, 0)')
  })

  it('stays static without cloning or running animation when reviews fit inside the viewport', async () => {
    const raf = createRafController()
    const wrapper = mountDiscovery({
      reviews: createReviews(3),
    }, { attachTo: document.body })

    setElementGeometry(wrapper.get('[data-testid="review-viewport"]').element, { clientHeight: 480 })
    setElementGeometry(wrapper.get('[data-testid="review-group-primary"]').element, { offsetHeight: 310 })
    wrapper.vm.measureReviewLayout()
    await nextTick()

    const carousel = wrapper.get('[data-testid="reviews-carousel"]')
    expect(carousel.attributes('data-scroll-mode')).toBe('static')
    expect(carousel.attributes('data-scroll-state')).toBe('static')
    expect(wrapper.get('[data-testid="review-viewport"]').classes()).toContain('is-static')
    expect(wrapper.find('[data-testid="review-group-clone"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="review-toggle-pause"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="review-prev"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="review-next"]').exists()).toBe(false)
    expect(raf.pendingCount).toBe(0)
  })

  it('starts looping when measured height overflows the viewport even with fewer than 6 long reviews', async () => {
    const raf = createRafController()
    const wrapper = mountDiscovery({
      reviews: createReviews(4, '这是一段内容较长的真实学员评价'),
    }, { attachTo: document.body })

    // Before layout measurement, 4 items default to static
    expect(wrapper.get('[data-testid="reviews-carousel"]').attributes('data-scroll-mode')).toBe('static')

    setElementGeometry(wrapper.get('[data-testid="review-viewport"]').element, { clientHeight: 360 })
    setElementGeometry(wrapper.get('[data-testid="review-group-primary"]').element, { offsetHeight: 520 })
    wrapper.vm.measureReviewLayout()
    await nextTick()

    expect(wrapper.get('[data-testid="reviews-carousel"]').attributes('data-scroll-mode')).toBe('marquee')
    expect(wrapper.find('[data-testid="review-group-clone"]').exists()).toBe(true)
    expect(raf.pendingCount).toBeGreaterThan(0)
  })

  it('pauses in place on hover and resumes from the exact same pixel offset on mouseleave', async () => {
    const raf = createRafController()
    const wrapper = mountDiscovery({
      reviews: createReviews(8),
      reviewScrollSpeedPxPerSec: 40,
    }, { attachTo: document.body })
    const carousel = wrapper.get('[data-testid="reviews-carousel"]')

    raf.step(16) // baseline
    raf.runFrames(10, 50) // 500ms -> 20px
    await nextTick()
    expect(wrapper.vm.reviewScrollOffset).toBeCloseTo(20, 1)

    await carousel.trigger('mouseenter')
    expect(carousel.attributes('data-scroll-state')).toBe('paused')
    expect(raf.pendingCount).toBe(0)

    // Offset stays pinned at 20px while paused
    raf.runFrames(10, 50)
    await nextTick()
    expect(wrapper.vm.reviewScrollOffset).toBeCloseTo(20, 1)

    // Resumes smoothly from 20px instead of resetting to 0
    await carousel.trigger('mouseleave')
    expect(carousel.attributes('data-scroll-state')).toBe('scrolling')
    raf.step(16) // fresh baseline after resume
    raf.runFrames(5, 50) // 250ms -> +10px = 30px
    await nextTick()
    expect(wrapper.vm.reviewScrollOffset).toBeCloseTo(30, 1)
  })

  it('provides an accessible pause/resume toggle button without aria-pressed (WCAG 2.2.2) that stays paused after hover leaves', async () => {
    const raf = createRafController()
    const wrapper = mountDiscovery({
      reviews: createReviews(8),
      reviewScrollSpeedPxPerSec: 40,
    }, { attachTo: document.body })
    const carousel = wrapper.get('[data-testid="reviews-carousel"]')
    const toggleBtn = wrapper.get('[data-testid="review-toggle-pause"]')

    expect(toggleBtn.text()).toContain('暂停滚动')
    expect(toggleBtn.attributes('aria-pressed')).toBeUndefined()

    await carousel.trigger('mouseenter')
    await toggleBtn.trigger('click')
    expect(toggleBtn.text()).toContain('继续滚动')
    expect(toggleBtn.attributes('aria-pressed')).toBeUndefined()

    // Leaving hover must keep manual pause active
    await carousel.trigger('mouseleave')
    expect(carousel.attributes('data-scroll-state')).toBe('paused')
    expect(raf.pendingCount).toBe(0)

    // Clicking again resumes scrolling
    await toggleBtn.trigger('click')
    expect(toggleBtn.text()).toContain('暂停滚动')
    expect(carousel.attributes('data-scroll-state')).toBe('scrolling')
    expect(raf.pendingCount).toBeGreaterThan(0)
  })

  it('resumes scrolling immediately when clicking continue while the pointer stays hovered over the controls', async () => {
    const raf = createRafController()
    const wrapper = mountDiscovery({
      reviews: createReviews(8),
      reviewScrollSpeedPxPerSec: 40,
    }, { attachTo: document.body })
    const carousel = wrapper.get('[data-testid="reviews-carousel"]')
    const toggleBtn = wrapper.get('[data-testid="review-toggle-pause"]')

    await carousel.trigger('mouseenter')
    await toggleBtn.trigger('pointerdown', { pointerId: 1 })
    await toggleBtn.trigger('focusin')
    await toggleBtn.trigger('pointerup', { pointerId: 1 })
    await toggleBtn.trigger('click')
    expect(toggleBtn.text()).toContain('继续滚动')
    expect(carousel.attributes('data-scroll-state')).toBe('paused')

    // User clicks "继续滚动" while cursor is still hovering over the button
    await toggleBtn.trigger('pointerdown', { pointerId: 2 })
    await toggleBtn.trigger('pointerup', { pointerId: 2 })
    await toggleBtn.trigger('click')

    expect(toggleBtn.text()).toContain('暂停滚动')
    expect(carousel.attributes('data-scroll-state')).toBe('scrolling')
    expect(raf.pendingCount).toBeGreaterThan(0)
  })

  it('does not leave the marquee stuck in focus pause after mouse-clicking step buttons and leaving the carousel', async () => {
    const raf = createRafController()
    const wrapper = mountDiscovery({
      reviews: createReviews(8),
      reviewScrollSpeedPxPerSec: 40,
    }, { attachTo: document.body })
    const carousel = wrapper.get('[data-testid="reviews-carousel"]')
    const nextBtn = wrapper.get('[data-testid="review-next"]')

    await carousel.trigger('mouseenter')
    await nextBtn.trigger('pointerdown', { pointerId: 3 })
    nextBtn.element.focus()
    await nextBtn.trigger('focusin')
    await nextBtn.trigger('pointerup', { pointerId: 3 })
    await nextBtn.trigger('click')
    raf.step(16)
    raf.runFrames(20, 20)

    await carousel.trigger('mouseleave')

    expect(carousel.attributes('data-scroll-state')).toBe('scrolling')
    expect(raf.pendingCount).toBeGreaterThan(0)
  })

  it('keeps focus pause active when focus moves to an internal control and resumes after focus leaves', async () => {
    const raf = createRafController()
    const wrapper = mountDiscovery({
      reviews: createReviews(8),
      reviewScrollSpeedPxPerSec: 40,
    }, { attachTo: document.body })
    const carousel = wrapper.get('[data-testid="reviews-carousel"]')
    const nextBtn = wrapper.get('[data-testid="review-next"]')

    carousel.element.focus()
    await carousel.trigger('focusin')
    expect(carousel.attributes('data-scroll-state')).toBe('paused')
    expect(raf.pendingCount).toBe(0)

    await carousel.trigger('focusout', { relatedTarget: nextBtn.element })
    expect(carousel.attributes('data-scroll-state')).toBe('paused')
    expect(raf.pendingCount).toBe(0)

    await carousel.trigger('focusout', { relatedTarget: null })
    expect(carousel.attributes('data-scroll-state')).toBe('scrolling')
    expect(raf.pendingCount).toBeGreaterThan(0)
  })

  it.each(['touchend', 'touchcancel'])('pauses touch interaction until %s', async (releaseEvent) => {
    const raf = createRafController()
    const wrapper = mountDiscovery({
      reviews: createReviews(8),
    }, { attachTo: document.body })
    const carousel = wrapper.get('[data-testid="reviews-carousel"]')

    await carousel.trigger('touchstart')
    expect(carousel.attributes('data-scroll-state')).toBe('paused')
    expect(raf.pendingCount).toBe(0)

    await carousel.trigger(releaseEvent)
    expect(carousel.attributes('data-scroll-state')).toBe('scrolling')
    expect(raf.pendingCount).toBeGreaterThan(0)
  })

  it.each(['pointerup', 'pointercancel'])('pauses pointer interaction until %s', async (releaseEvent) => {
    const raf = createRafController()
    const wrapper = mountDiscovery({
      reviews: createReviews(8),
    }, { attachTo: document.body })
    const carousel = wrapper.get('[data-testid="reviews-carousel"]')

    await carousel.trigger('pointerdown')
    expect(carousel.attributes('data-scroll-state')).toBe('paused')
    expect(raf.pendingCount).toBe(0)

    await carousel.trigger(releaseEvent)
    expect(carousel.attributes('data-scroll-state')).toBe('scrolling')
    expect(raf.pendingCount).toBeGreaterThan(0)
  })

  it('resumes pointer interaction when the pointer is released outside the carousel', async () => {
    const raf = createRafController()
    const wrapper = mountDiscovery({
      reviews: createReviews(8),
    }, { attachTo: document.body })
    const carousel = wrapper.get('[data-testid="reviews-carousel"]')

    await carousel.trigger('pointerdown', { pointerId: 17 })
    expect(carousel.attributes('data-scroll-state')).toBe('paused')

    const externalPointerUp = new Event('pointerup', { bubbles: true })
    Object.defineProperty(externalPointerUp, 'pointerId', { value: 17 })
    document.dispatchEvent(externalPointerUp)
    await nextTick()

    expect(carousel.attributes('data-scroll-state')).toBe('scrolling')
    expect(raf.pendingCount).toBeGreaterThan(0)
  })

  it('removes document pointer listeners when unmounted during pointer interaction', async () => {
    createRafController()
    const removeEventListenerSpy = vi.spyOn(document, 'removeEventListener')
    const wrapper = mountDiscovery({
      reviews: createReviews(8),
    })
    const carousel = wrapper.get('[data-testid="reviews-carousel"]')

    await carousel.trigger('pointerdown', { pointerId: 17 })
    wrapper.unmount()

    expect(removeEventListenerSpy).toHaveBeenCalledWith('pointerup', expect.any(Function), true)
    expect(removeEventListenerSpy).toHaveBeenCalledWith('pointercancel', expect.any(Function), true)
  })

  it('steps smoothly backward and forward with manual buttons while preserving pause reasons', async () => {
    const raf = createRafController()
    const wrapper = mountDiscovery({
      reviews: createReviews(8),
    }, { attachTo: document.body })
    const carousel = wrapper.get('[data-testid="reviews-carousel"]')
    const prevBtn = wrapper.get('[data-testid="review-prev"]')
    const nextBtn = wrapper.get('[data-testid="review-next"]')

    setElementGeometry(wrapper.get('[data-testid="review-viewport"]').element, { clientHeight: 300 })
    setElementGeometry(wrapper.get('[data-testid="review-group-primary"]').element, { offsetHeight: 800 })
    wrapper.vm.measureReviewLayout()
    await nextTick()

    await carousel.trigger('mouseenter')
    expect(wrapper.vm.reviewScrollOffset).toBe(0)

    await nextBtn.trigger('click')
    raf.step(16)
    raf.runFrames(20, 20) // complete glide (400ms > 280ms)
    await nextTick()
    const afterNext = wrapper.vm.reviewScrollOffset
    expect(afterNext).toBeGreaterThan(50)
    // Glide finishes and stops rAF because hover pause is still active
    expect(carousel.attributes('data-scroll-state')).toBe('paused')
    expect(raf.pendingCount).toBe(0)

    await prevBtn.trigger('click')
    raf.step(16)
    raf.runFrames(20, 20)
    await nextTick()
    expect(wrapper.vm.reviewScrollOffset).toBeCloseTo(0, 1)
    expect(raf.pendingCount).toBe(0)
  })

  it('supports keyboard stepping, Home/End jumps, and Space pause toggling on the carousel region', async () => {
    const raf = createRafController()
    const wrapper = mountDiscovery({
      reviews: createReviews(8),
    }, { attachTo: document.body })
    const carousel = wrapper.get('[data-testid="reviews-carousel"]')

    setElementGeometry(wrapper.get('[data-testid="review-viewport"]').element, { clientHeight: 300 })
    setElementGeometry(wrapper.get('[data-testid="review-group-primary"]').element, { offsetHeight: 800 })
    wrapper.vm.measureReviewLayout()
    await nextTick()

    carousel.element.focus()
    await carousel.trigger('focusin')

    await carousel.trigger('keydown', { key: 'ArrowDown' })
    raf.step(16)
    raf.runFrames(20, 20)
    await nextTick()
    expect(wrapper.vm.reviewScrollOffset).toBeGreaterThan(50)

    await carousel.trigger('keydown', { key: 'Home' })
    raf.step(16)
    raf.runFrames(20, 20)
    await nextTick()
    expect(wrapper.vm.reviewScrollOffset).toBeCloseTo(0, 1)

    await carousel.trigger('keydown', { key: 'End' })
    raf.step(16)
    raf.runFrames(20, 20)
    await nextTick()
    expect(wrapper.vm.reviewScrollOffset).toBeCloseTo(500, 1)

    await carousel.trigger('keydown', { key: ' ' })
    expect(wrapper.get('[data-testid="review-toggle-pause"]').text()).toContain('继续滚动')
  })

  it('supports bounded wheel browsing inside the viewport without trapping page scroll at boundaries', async () => {
    createRafController()
    const wrapper = mountDiscovery({
      reviews: createReviews(8),
    }, { attachTo: document.body })

    const viewport = wrapper.get('[data-testid="review-viewport"]')
    setElementGeometry(viewport.element, { clientHeight: 300 })
    setElementGeometry(wrapper.get('[data-testid="review-group-primary"]').element, { offsetHeight: 800 })
    wrapper.vm.measureReviewLayout()
    await nextTick()

    // At offset 0, wheeling UP should NOT preventDefault so the homepage can scroll up freely
    const upAtTop = new WheelEvent('wheel', { deltaY: -80, cancelable: true })
    viewport.element.dispatchEvent(upAtTop)
    expect(upAtTop.defaultPrevented).toBe(false)
    expect(wrapper.vm.reviewScrollOffset).toBe(0)

    // Wheeling DOWN from 0 moves smoothly inside the stream and prevents page jump
    const downMid = new WheelEvent('wheel', { deltaY: 120, cancelable: true })
    viewport.element.dispatchEvent(downMid)
    expect(downMid.defaultPrevented).toBe(true)
    expect(wrapper.vm.reviewScrollOffset).toBe(120)

    // Wheeling DOWN past loopHeight clamps at loopHeight; subsequent wheel down releases to page
    const downToEnd = new WheelEvent('wheel', { deltaY: 900, cancelable: true })
    viewport.element.dispatchEvent(downToEnd)
    expect(downToEnd.defaultPrevented).toBe(true)
    expect(wrapper.vm.reviewScrollOffset).toBe(800)

    const downPastEnd = new WheelEvent('wheel', { deltaY: 60, cancelable: true })
    viewport.element.dispatchEvent(downPastEnd)
    expect(downPastEnd.defaultPrevented).toBe(false)
  })

  it('respects prefers-reduced-motion dynamically and cleans up modern matchMedia listeners', async () => {
    const raf = createRafController()
    let mediaListener
    const mediaQuery = {
      matches: true,
      addEventListener: vi.fn((_type, listener) => { mediaListener = listener }),
      removeEventListener: vi.fn(),
    }
    globalThis.matchMedia = vi.fn(() => mediaQuery)
    const reviews = createReviews(8)
    const wrapper = mountDiscovery({ reviews })

    expect(globalThis.matchMedia).toHaveBeenCalledWith('(prefers-reduced-motion: reduce)')
    expect(wrapper.get('[data-testid="reviews-carousel"]').attributes('data-scroll-mode')).toBe('static')
    expect(wrapper.find('[data-testid="review-group-clone"]').exists()).toBe(false)
    expect(raf.pendingCount).toBe(0)

    mediaQuery.matches = false
    mediaListener({ matches: false })
    await nextTick()
    expect(wrapper.get('[data-testid="reviews-carousel"]').attributes('data-scroll-mode')).toBe('marquee')
    expect(wrapper.find('[data-testid="review-group-clone"]').exists()).toBe(true)
    expect(raf.pendingCount).toBeGreaterThan(0)

    mediaQuery.matches = true
    mediaListener({ matches: true })
    await nextTick()
    expect(wrapper.get('[data-testid="reviews-carousel"]').attributes('data-scroll-mode')).toBe('static')
    expect(raf.pendingCount).toBe(0)

    wrapper.unmount()
    expect(mediaQuery.removeEventListener).toHaveBeenCalledWith('change', mediaListener)
  })

  it('supports legacy matchMedia listeners and removes them on unmount', async () => {
    const raf = createRafController()
    let mediaListener
    const mediaQuery = {
      matches: true,
      addListener: vi.fn((listener) => { mediaListener = listener }),
      removeListener: vi.fn(),
    }
    globalThis.matchMedia = vi.fn(() => mediaQuery)
    const wrapper = mountDiscovery({ reviews: createReviews(8) })

    expect(mediaQuery.addListener).toHaveBeenCalledWith(mediaListener)
    expect(raf.pendingCount).toBe(0)

    mediaQuery.matches = false
    mediaListener({ matches: false })
    await nextTick()
    expect(raf.pendingCount).toBeGreaterThan(0)

    mediaQuery.matches = true
    mediaListener({ matches: true })
    await nextTick()
    expect(raf.pendingCount).toBe(0)

    wrapper.unmount()
    expect(mediaQuery.removeListener).toHaveBeenCalledWith(mediaListener)
  })

  it('keeps the exact scroll offset for same-identity content-only prop updates', async () => {
    const raf = createRafController()
    const reviews = createReviews(8)
    const wrapper = mountDiscovery({ reviews, reviewScrollSpeedPxPerSec: 40 }, { attachTo: document.body })
    const originalCollectionKey = wrapper.vm.reviewCollectionKey

    raf.step(16)
    raf.runFrames(10, 50) // 20px
    await nextTick()
    expect(wrapper.vm.reviewScrollOffset).toBeCloseTo(20, 1)

    await wrapper.setProps({
      reviews: [
        { ...reviews[0], content: '更新后的第一条评价' },
        ...reviews.slice(1),
      ],
    })

    expect(wrapper.vm.reviewCollectionKey).toBe(originalCollectionKey)
    expect(wrapper.vm.reviewScrollOffset).toBeCloseTo(20, 1)
  })

  it('assigns unique keys when id-less reviews have the same stable fingerprint', () => {
    const duplicateReview = { reviewerLabel: '重复学员', content: '内容相同' }
    const wrapper = mountDiscovery({ reviews: [duplicateReview, { ...duplicateReview }] })
    const reviewKeys = wrapper.vm.reviewItems?.map(({ key }) => key)

    expect(reviewKeys).toHaveLength(2)
    expect(new Set(reviewKeys).size).toBe(2)
  })

  it('does not restart animation when reviews shrink during a pause, and resets pause reasons after empty recovery', async () => {
    const raf = createRafController()
    const reviews = createReviews(10)
    const wrapper = mountDiscovery({ reviews })
    const carousel = wrapper.get('[data-testid="reviews-carousel"]')

    await carousel.trigger('mouseenter')
    expect(raf.pendingCount).toBe(0)

    await wrapper.setProps({ reviews: reviews.slice(0, 7) })
    expect(raf.pendingCount).toBe(0)

    await wrapper.setProps({ reviews: [] })
    await wrapper.setProps({ reviews: createReviews(8) })
    await nextTick()

    expect(wrapper.get('[data-testid="reviews-carousel"]').attributes('data-scroll-state')).toBe('scrolling')
    expect(raf.pendingCount).toBeGreaterThan(0)
  })

  it('cancels animation frames, visibility listener, and ResizeObserver on unmount', () => {
    const raf = createRafController()
    const disconnectSpy = vi.fn()
    globalThis.ResizeObserver = vi.fn(() => ({
      observe: vi.fn(),
      disconnect: disconnectSpy,
    }))
    const removeDocListenerSpy = vi.spyOn(document, 'removeEventListener')
    const wrapper = mountDiscovery({ reviews: createReviews(8) })

    expect(raf.pendingCount).toBeGreaterThan(0)
    wrapper.unmount()

    expect(raf.cancelSpy).toHaveBeenCalled()
    expect(raf.pendingCount).toBe(0)
    expect(disconnectSpy).toHaveBeenCalled()
    expect(removeDocListenerSpy).toHaveBeenCalledWith('visibilitychange', expect.any(Function))
  })

  it('uses a height-locked track with top/bottom mask fade on viewport and unclipped focus ring on parent carousel (AC-UI-04)', () => {
    const longReviewer = '甲同学甲同学甲同学甲同学甲同学甲同学'
    const longMetadata = '驾校名称很长很长很长很长很长很长 · 教练名称很长很长很长很长很长很长'
    const longContent = '这是一段很长的评价内容，用来确认窄屏下 reviewer、元数据和正文都能在受限高度的评价轨道内断行显示，而不会把页面横向或纵向撑开。'
    const wrapper = mountDiscovery({
      reviews: [{
        id: 1,
        reviewerLabel: longReviewer,
        schoolName: longMetadata,
        coachName: '教练名称很长很长很长很长很长很长',
        content: longContent,
      }],
    }, { attachTo: document.body })

    const slide = wrapper.get('[data-testid="review-slide-0"]')
    const source = readFileSync('src/components/home/SchoolDiscoverySection.vue', 'utf8')

    expect(wrapper.find('.reviews-panel-inner').exists()).toBe(true)
    expect(slide.text()).toContain(longReviewer)
    expect(slide.text()).toContain(longMetadata)
    expect(slide.text()).toContain(longContent)
    expect(source).toMatch(/\.review-carousel\s*\{[^}]*display:\s*grid;[^}]*flex:\s*1;[^}]*min-height:\s*0;/)
    expect(source).toMatch(/\.review-carousel:focus-visible\s*\{[^}]*outline:/)
    expect(source).toMatch(/\.review-viewport\.is-looping\s*\{[^}]*mask-image:\s*linear-gradient/)
    expect(source).toMatch(/@media\s*\(min-width:\s*981px\)[\s\S]*\.reviews-panel-inner\s*\{[^}]*position:\s*absolute;[^}]*inset:\s*0;/)
    expect(source).toMatch(/\.review-top\s*>\s*\*\s*\{[^}]*min-width:\s*0;[^}]*overflow-wrap:\s*anywhere;/)
    expect(source).toMatch(/\.review-item p\s*\{[^}]*overflow-wrap:\s*anywhere;/)
  })

  it('renders every school detail and coach rating field in the dialog', () => {
    const wrapper = mountDiscovery({
      detailVisible: true,
      schoolDetail: {
        name: '安心驾校',
        shortName: '安心',
        city: '上海',
        licenseNo: '沪驾培字001',
        address: '浦东新区练车路1号',
        contactPhone: '021-12345678',
        contactEmail: 'contact@example.com',
        workHours: '08:00-18:00',
        priceC1: 3880,
        priceC2: 4280,
        ratingAvg: 4.8,
        ratingCount: 128,
        coaches: [{
          nickname: '李教练',
          username: 'li_coach',
          specialty: '科目二场地训练',
          ratingAvg: 4.9,
          ratingCount: 36,
        }],
      },
    })

    expect(wrapper.get('[role="dialog"]').text()).toContain('安心驾校')
    expect(wrapper.text()).toContain('安心 · 上海')
    expect(wrapper.text()).toContain('备案号')
    expect(wrapper.text()).toContain('浦东新区练车路1号')
    expect(wrapper.text()).toContain('021-12345678')
    expect(wrapper.text()).toContain('contact@example.com')
    expect(wrapper.text()).toContain('08:00-18:00')
    expect(wrapper.text()).toContain('¥3880')
    expect(wrapper.text()).toContain('¥4280')
    expect(wrapper.get('[role="dialog"]').text()).toContain('4.8')
    expect(wrapper.get('[role="dialog"]').text()).toContain('128 条评价')
    expect(wrapper.get('[role="dialog"]').text()).toContain('李教练')
    expect(wrapper.get('[role="dialog"]').text()).toContain('科目二场地训练')
    expect(wrapper.get('[role="dialog"]').text()).toContain('4.9 分 · 36 条评价')
  })

  it('provides a retry action when school detail loading fails', async () => {
    const retrySchoolDetail = vi.fn()
    const wrapper = mountDiscovery({
      detailVisible: true,
      detailError: '详情服务离线',
      retrySchoolDetail,
    })

    const retryButton = wrapper.get('[data-testid="retry-school-detail"]')
    expect(retryButton.text()).toBe('重试')
    await retryButton.trigger('click')

    expect(retrySchoolDetail).toHaveBeenCalledOnce()
  })

  it('uses the open-school event as the single school-opening communication contract', async () => {
    const openSchool = vi.fn()
    const wrapper = mountDiscovery({ schoolRank: [{ id: 7, name: '统一通信驾校' }], openSchool })

    await wrapper.get('.rank-panel li .text-button').trigger('click')

    expect(wrapper.emitted('open-school')).toEqual([[7]])
    expect(openSchool).not.toHaveBeenCalled()
  })

  it('paginates the complete school ranking after showing the first three', async () => {
    const schoolRank = Array.from({ length: 5 }, (_, index) => ({
      id: index + 1,
      name: `驾校${index + 1}`,
      ratingAvg: 4.5,
      ratingCount: index + 10,
    }))
    const wrapper = mountDiscovery({ schoolRank })

    expect(wrapper.findAll('.rank-panel')[0].findAll('li')).toHaveLength(3)
    expect(wrapper.text()).not.toContain('驾校4')

    await wrapper.get('.rank-panel .text-button').trigger('click')
    expect(wrapper.find('[data-testid="school-pagination"]').exists()).toBe(true)
    expect(wrapper.findAll('.rank-panel')[0].findAll('li')).toHaveLength(3)

    await wrapper.get('[data-testid="school-page-2"]').trigger('click')
    expect(wrapper.findAll('.rank-panel')[0].findAll('li')).toHaveLength(2)
    expect(wrapper.findAll('.rank-panel')[0].text()).toContain('驾校4')
    expect(wrapper.findAll('.rank-panel')[0].text()).toContain('驾校5')
  })

  it('renders public rankings and reviews while keeping the review refresh action', async () => {
    const retryReviews = vi.fn()
    const schoolRank = Array.from({ length: 4 }, (_, index) => ({
      id: index + 1,
      name: `公开驾校${index + 1}`,
      ratingAvg: 4.5,
      ratingCount: index + 10,
    }))
    const coachRank = Array.from({ length: 4 }, (_, index) => ({
      coachId: index + 1,
      coachName: `公开教练${index + 1}`,
      schoolName: '安心驾校',
      ratingAvg: 4.8,
      ratingCount: index + 5,
    }))
    const wrapper = mountDiscovery({
      schoolRank,
      coachRank,
      reviews: [{ reviewerLabel: '王同学', schoolName: '安心驾校', coachName: '李教练', schoolStars: 5, coachStars: 4 }],
      retryReviews,
    })

    expect(wrapper.text()).toContain('公开驾校1')
    expect(wrapper.text()).toContain('公开教练1')
    expect(wrapper.text()).toContain('王同学')

    await wrapper.get('.rank-panel:nth-child(1) header .text-button').trigger('click')
    await wrapper.get('[data-testid="school-page-2"]').trigger('click')
    expect(wrapper.find('.rank-panel:nth-child(1)').text()).toContain('公开驾校4')

    await wrapper.get('.reviews-panel header .text-button').trigger('click')
    expect(retryReviews).toHaveBeenCalledOnce()
  })

  it('keeps each ranking retry action isolated', async () => {
    const retrySchools = vi.fn()
    const retryCoaches = vi.fn()
    const retryReviews = vi.fn()
    const wrapper = mountDiscovery({
      schoolError: '驾校榜单离线',
      coachError: '教练榜单离线',
      reviewError: '评价服务离线',
      retrySchools,
      retryCoaches,
      retryReviews,
    })

    const retryButtons = wrapper.findAll('button').filter((button) => button.text() === '重试')
    expect(retryButtons).toHaveLength(3)
    await retryButtons[0].trigger('click')
    await retryButtons[1].trigger('click')
    await retryButtons[2].trigger('click')
    expect(retrySchools).toHaveBeenCalledOnce()
    expect(retryCoaches).toHaveBeenCalledOnce()
    expect(retryReviews).toHaveBeenCalledOnce()
  })

  it('clamps expanded ranking pages when school and coach data shrink', async () => {
    const schoolRank = Array.from({ length: 5 }, (_, index) => ({ id: index + 1, name: `驾校${index + 1}`, ratingAvg: 4.5, ratingCount: 10 }))
    const coachRank = Array.from({ length: 5 }, (_, index) => ({ id: index + 1, name: `教练${index + 1}`, ratingAvg: 4.5, ratingCount: 10 }))
    const wrapper = mountDiscovery({ schoolRank, coachRank })

    await wrapper.get('.rank-panel:nth-child(1) .text-button').trigger('click')
    await wrapper.get('.rank-panel:nth-child(2) .text-button').trigger('click')
    await wrapper.get('[data-testid="school-page-2"]').trigger('click')
    await wrapper.get('[aria-label="教练榜单分页"] button:nth-child(2)').trigger('click')
    expect(wrapper.text()).toContain('驾校4')
    expect(wrapper.text()).toContain('教练4')

    await wrapper.setProps({ schoolRank: schoolRank.slice(0, 2), coachRank: coachRank.slice(0, 2) })

    expect(wrapper.findAll('.rank-panel')[0].text()).toContain('驾校1')
    expect(wrapper.findAll('.rank-panel')[0].text()).not.toContain('驾校4')
    expect(wrapper.findAll('.rank-panel')[1].text()).toContain('教练1')
    expect(wrapper.findAll('.rank-panel')[1].text()).not.toContain('教练4')
  })

  it('renders visible skeleton rows for each public loading state', () => {
    const wrapper = mountDiscovery({ schoolLoading: true, coachLoading: true, reviewLoading: true })

    expect(wrapper.findAll('.state-skeleton > span').length).toBeGreaterThanOrEqual(9)
    expect(wrapper.text()).toContain('正在加载...')
  })

  it('teleports the school detail dialog to document body so ancestor reveal transforms cannot clip the overlay', () => {
    const wrapper = mountDiscovery({
      detailVisible: true,
      schoolDetail: { name: '兰剑驾校', city: '武汉市' },
    })

    const dialog = wrapper.findComponent(dialogStub)
    expect(dialog.exists()).toBe(true)
    expect(dialog.props('appendToBody')).toBe(true)
  })

  it('stays a pure display component with zero API imports, renders span-only ranking insight tags, and displays detail insight card without retry buttons', () => {
    const source = readFileSync('src/components/home/SchoolDiscoverySection.vue', 'utf8')
    expect(source).not.toContain('@/api/')

    const wrapper = mountDiscovery({
      schoolRank: [{ id: 1, name: '光谷星辰驾校', city: '武汉', ratingAvg: 4.85, ratingCount: 18 }],
      schoolInsights: {
        1: {
          status: 'READY',
          reviewCount: 18,
          pros: [
            { label: '教学耐心', count: 9 },
            { label: '约车快', count: 5 },
            { label: '溢出项', count: 1 },
          ],
        },
      },
      detailVisible: true,
      schoolDetail: { id: 1, name: '光谷星辰驾校', city: '武汉', ratingAvg: 4.85, ratingCount: 18 },
      detailInsight: {
        targetType: 'SCHOOL',
        targetId: 1,
        status: 'READY',
        reviewCount: 18,
        avgStars: 4.85,
        summaryText: '整体教学耐心细致，约车流程顺畅。',
        dimensions: [
          { key: 'PATIENCE', label: '教学耐心', score: 4.9, mentionCount: 9 },
          { key: 'BOOKING', label: '约车响应', score: 4.7, mentionCount: 5 },
          { key: 'FACILITY', label: '场地车况', score: null, mentionCount: 0 },
          { key: 'PRICING', label: '收费透明', score: 4.8, mentionCount: 4 },
          { key: 'EFFICIENCY', label: '拿证效率', score: 4.6, mentionCount: 3 },
        ],
        pros: [{ label: '教学耐心', count: 9 }],
        cons: [],
        aiGenerated: true,
      },
    })

    // Ranking insight tags MUST be spans (never buttons), protecting rank-panel li button lookup
    const rankButtons = wrapper.findAll('#schools .rank-panel li button')
    expect(rankButtons).toHaveLength(1)
    expect(rankButtons[0].text()).toBe('查看详情')

    const rankTags = wrapper.findAll('[data-testid="school-rank-tags-1"] span')
    expect(rankTags.map((el) => el.text())).toEqual(['教学耐心', '约车快'])

    // Detail dialog displays ReviewInsightCard without introducing any 重试 or 刷新 button
    expect(wrapper.get('[data-testid="school-detail-insight"]').text()).toContain('整体教学耐心细致')
    expect(wrapper.findAll('button').filter((b) => b.text() === '重试')).toHaveLength(0)
    expect(wrapper.findAll('button').filter((b) => b.text() === '刷新')).toHaveLength(0)
  })
})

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

enableAutoUnmount(afterEach)

let originalMatchMedia
let originalSetInterval
let originalClearInterval

beforeEach(() => {
  originalMatchMedia = globalThis.matchMedia
  originalSetInterval = globalThis.setInterval
  originalClearInterval = globalThis.clearInterval
})

afterEach(() => {
  vi.useRealTimers()
  globalThis.matchMedia = originalMatchMedia
  globalThis.setInterval = originalSetInterval
  globalThis.clearInterval = originalClearInterval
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

  it('handles an empty-to-single review transition without creating a timer or blank track', async () => {
    vi.useFakeTimers()
    const wrapper = mountDiscovery({ reviews: [] })

    expect(wrapper.find('[data-testid="reviews-carousel"]').exists()).toBe(false)
    expect(vi.getTimerCount()).toBe(0)

    await wrapper.setProps({ reviews: [{ id: 1, content: '恢复后的评价' }] })

    expect(wrapper.find('[data-testid="reviews-carousel"]').exists()).toBe(true)
    expect(wrapper.find('.review-item').isVisible()).toBe(true)
    expect(wrapper.text()).toContain('恢复后的评价')
    expect(vi.getTimerCount()).toBe(0)
  })

  it('handles a single-to-empty review transition without leaving a blank track or timer', async () => {
    vi.useFakeTimers()
    const wrapper = mountDiscovery({ reviews: [{ id: 1, content: '即将移除的评价' }] })

    expect(wrapper.find('[data-testid="reviews-carousel"]').exists()).toBe(true)
    expect(vi.getTimerCount()).toBe(0)

    await wrapper.setProps({ reviews: [] })

    expect(wrapper.find('[data-testid="reviews-carousel"]').exists()).toBe(false)
    expect(wrapper.findAll('.review-item')).toHaveLength(0)
    expect(wrapper.vm.activeReviewIndex).toBe(0)
    expect(vi.getTimerCount()).toBe(0)
  })

  it('review carousel shows the first page of reviews and advances after the default interval', async () => {
    vi.useFakeTimers()
    const wrapper = mountDiscovery({
      reviews: Array.from({ length: 6 }, (_, index) => ({ id: index + 1, content: `评价${index + 1}` })),
    }, { attachTo: document.body })

    const carousel = wrapper.get('[data-testid="reviews-carousel"]')
    const visibleSlides = () => wrapper.findAll('.review-item').filter((slide) => slide.isVisible())
    expect(carousel.attributes('data-page-count')).toBe('2')
    expect(visibleSlides()).toHaveLength(5)
    expect(visibleSlides()[0].text()).toContain('评价1')

    vi.advanceTimersByTime(8000)
    await nextTick()

    expect(carousel.attributes('data-active-index')).toBe('1')
    expect(visibleSlides()).toHaveLength(1)
    expect(visibleSlides()[0].text()).toContain('评价6')
  })

  it('shows five reviews per page and advances by page', async () => {
    vi.useFakeTimers()
    const wrapper = mountDiscovery({
      reviews: Array.from({ length: 10 }, (_, index) => ({ id: index + 1, content: `评价${index + 1}` })),
    }, { attachTo: document.body })

    const visibleSlides = () => wrapper.findAll('.review-item').filter((slide) => slide.isVisible())
    expect(visibleSlides()).toHaveLength(5)
    expect(visibleSlides()[0].text()).toContain('评价1')
    expect(visibleSlides()[4].text()).toContain('评价5')

    vi.advanceTimersByTime(8000)
    await nextTick()

    expect(wrapper.get('[data-testid="reviews-carousel"]').attributes('data-active-index')).toBe('1')
    expect(visibleSlides()).toHaveLength(5)
    expect(visibleSlides()[0].text()).toContain('评价6')
    expect(visibleSlides()[4].text()).toContain('评价10')
  })

  it('uses the configured interval when advancing review pages', async () => {
    vi.useFakeTimers()
    const wrapper = mountDiscovery({
      reviewRotationIntervalMs: 3000,
      reviews: Array.from({ length: 6 }, (_, index) => ({ id: index + 1, content: `评价${index + 1}` })),
    })

    vi.advanceTimersByTime(2999)
    await nextTick()
    expect(wrapper.get('[data-testid="reviews-carousel"]').attributes('data-active-index')).toBe('0')

    vi.advanceTimersByTime(1)
    await nextTick()
    expect(wrapper.get('[data-testid="reviews-carousel"]').attributes('data-active-index')).toBe('1')
  })

  it('review carousel keeps one review visible without an automatic timer', async () => {
    vi.useFakeTimers()
    const wrapper = mountDiscovery({
      reviews: [{ id: 1, reviewerLabel: '甲同学', content: '唯一一条评价' }],
    }, { attachTo: document.body })

    expect(wrapper.text()).toContain('唯一一条评价')
    expect(wrapper.find('.review-item').isVisible()).toBe(true)
    expect(vi.getTimerCount()).toBe(0)

    vi.advanceTimersByTime(5000)
    await nextTick()

    expect(wrapper.text()).toContain('唯一一条评价')
    expect(wrapper.find('.review-item').isVisible()).toBe(true)
  })

  it('review carousel uses a stable readable track that stretches without dead space (AC-UI-04)', () => {
    const wrapper = mountDiscovery({
      reviews: [
        { id: 1, reviewerLabel: '甲同学', content: '短评价' },
        { id: 2, reviewerLabel: '乙同学', content: '一条较长的评价内容，应该在自适应轨道内保持完整可读。' },
      ],
    }, { attachTo: document.body })

    const source = readFileSync('src/components/home/SchoolDiscoverySection.vue', 'utf8')

    expect(wrapper.find('.reviews-panel-inner').exists()).toBe(true)
    expect(source).toMatch(/\.review-carousel\s*\{[^}]*display:\s*grid;[^}]*flex:\s*1;[^}]*min-height:\s*0;/)
    expect(source).not.toMatch(/\.review-carousel\s*\{[^}]*(?:^|[;\s])height:\s*420px;/)
    expect(source).toContain('.review-slide { min-width: 0; }')
    expect(source).not.toMatch(/\.reviews-trust-note\s*\{[^}]*margin:\s*auto\s+0\s+0;/)
  })

  it('keeps long review metadata and content inside the bounded scrollable carousel track without inflating the grid row', () => {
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

    const carousel = wrapper.get('[data-testid="reviews-carousel"]')
    const slide = wrapper.get('[data-testid="review-slide-0"]')
    const source = readFileSync('src/components/home/SchoolDiscoverySection.vue', 'utf8')

    expect(carousel.classes()).toContain('review-carousel')
    expect(slide.classes()).toContain('review-slide')
    expect(slide.text()).toContain(longReviewer)
    expect(slide.text()).toContain(longMetadata)
    expect(slide.text()).toContain(longContent)
    expect(source).toMatch(/@media\s*\(min-width:\s*981px\)[\s\S]*\.reviews-panel-inner\s*\{[^}]*position:\s*absolute;[^}]*inset:\s*0;/)
    expect(source).toMatch(/\.review-pages\s*\{[^}]*min-height:\s*0;[^}]*overflow-y:\s*auto;/)
    expect(source).toMatch(/\.review-top\s*>\s*\*\s*\{[^}]*min-width:\s*0;[^}]*overflow-wrap:\s*anywhere;/)
    expect(source).toMatch(/\.review-item p\s*\{[^}]*overflow-wrap:\s*anywhere;/)
  })

  it('keeps the timer deadline for same-identity content-only prop updates', async () => {
    vi.useFakeTimers()
    const reviews = [
      { id: 1, reviewerLabel: '甲同学', content: '第一条评价' },
      { id: 2, reviewerLabel: '乙同学', content: '第二条评价' },
      { id: 3, reviewerLabel: '丙同学', content: '第三条评价' },
      { id: 4, reviewerLabel: '丁同学', content: '第四条评价' },
      { id: 5, reviewerLabel: '戊同学', content: '第五条评价' },
      { id: 6, reviewerLabel: '己同学', content: '第六条评价' },
    ]
    const wrapper = mountDiscovery({ reviews }, { attachTo: document.body })
    const originalCollectionKey = wrapper.vm.reviewCollectionKey

    vi.advanceTimersByTime(7000)
    await wrapper.setProps({
      reviews: [
        { ...reviews[0], content: '更新后的第一条评价' },
        reviews[1],
        reviews[2],
        reviews[3],
        reviews[4],
        reviews[5],
      ],
    })

    expect(wrapper.vm.reviewCollectionKey).toBe(originalCollectionKey)
    expect(wrapper.vm.activeReviewIndex).toBe(0)
    vi.advanceTimersByTime(1000)
    await nextTick()

    expect(wrapper.vm.activeReviewIndex).toBe(1)
  })

  it('preserves the active no-id review when same-length data reorders', async () => {
    vi.useFakeTimers()
    const firstReview = { reviewerLabel: '甲同学', content: '第一条无编号评价' }
    const secondReview = { reviewerLabel: '乙同学', content: '第二条无编号评价' }
    const thirdReview = { reviewerLabel: '丙同学', content: '第三条无编号评价' }
    const fourthReview = { reviewerLabel: '丁同学', content: '第四条无编号评价' }
    const fifthReview = { reviewerLabel: '戊同学', content: '第五条无编号评价' }
    const sixthReview = { reviewerLabel: '己同学', content: '第六条无编号评价' }
    const seventhReview = { reviewerLabel: '庚同学', content: '第七条无编号评价' }
    const eighthReview = { reviewerLabel: '辛同学', content: '第八条无编号评价' }
    const ninthReview = { reviewerLabel: '壬同学', content: '第九条无编号评价' }
    const tenthReview = { reviewerLabel: '癸同学', content: '第十条无编号评价' }
    const eleventhReview = { reviewerLabel: '子同学', content: '第十一条无编号评价' }
    const twelfthReview = { reviewerLabel: '丑同学', content: '第十二条无编号评价' }
    const thirteenthReview = { reviewerLabel: '寅同学', content: '第十三条无编号评价' }
    const wrapper = mountDiscovery({
      reviews: [
        firstReview, secondReview, thirdReview, fourthReview, fifthReview, sixthReview, seventhReview,
        eighthReview, ninthReview, tenthReview, eleventhReview, twelfthReview, thirteenthReview,
      ],
    })

    await wrapper.get('[data-testid="review-next"]').trigger('click')
    const activeReviewKey = wrapper.vm.reviewItems[5].key

    await wrapper.setProps({
      reviews: [
        secondReview, thirdReview, fourthReview, firstReview, twelfthReview, ninthReview, seventhReview,
        eighthReview, fifthReview, tenthReview, eleventhReview, sixthReview, thirteenthReview,
      ],
    })

    // 无 id 评价按字段指纹识别，重排后原评价依然唯一存在，且仍停留在第 2 页
    expect(wrapper.vm.reviewItems.map(({ key }) => key).filter((key) => key === activeReviewKey)).toHaveLength(1)
    expect(wrapper.vm.reviewItems.findIndex(({ key }) => key === activeReviewKey)).toBe(11)
    expect(wrapper.vm.activeReviewIndex).toBe(1)
    expect(wrapper.vm.reviewPages[1].items.map(({ index }) => index)).toEqual([5, 6, 7, 8, 9])
    // 新顺序中索引 5 换成「壬同学」，被跟踪的「己同学」移动到索引 11
    expect(wrapper.get('[data-testid="review-slide-5"]').text()).toContain('第九条无编号评价')
    expect(wrapper.get('[data-testid="review-slide-11"]').text()).toContain('第六条无编号评价')
  })

  it('assigns unique keys when id-less reviews have the same stable fingerprint', () => {
    const duplicateReview = { reviewerLabel: '重复学员', content: '内容相同' }
    const wrapper = mountDiscovery({ reviews: [duplicateReview, { ...duplicateReview }] })
    const reviewKeys = wrapper.vm.reviewItems?.map(({ key }) => key)

    expect(reviewKeys).toHaveLength(2)
    expect(new Set(reviewKeys).size).toBe(2)
  })

  it('keeps a valid index through same-length replacement, empty data, and recovery', async () => {
    vi.useFakeTimers()
    const wrapper = mountDiscovery({
      reviews: Array.from({ length: 6 }, (_, index) => ({ id: index + 1, content: `评价${index + 1}` })),
    })
    const next = wrapper.get('[data-testid="review-next"]')

    await next.trigger('click')
    expect(wrapper.vm.activeReviewIndex).toBe(1)

    await wrapper.setProps({ reviews: [{ id: 21, content: '替换一' }, { id: 22, content: '替换二' }, { id: 23, content: '替换三' }, { id: 24, content: '替换四' }, { id: 25, content: '替换五' }, { id: 26, content: '替换六' }] })
    expect(wrapper.vm.activeReviewIndex).toBe(1)

    await wrapper.setProps({ reviews: [] })
    expect(wrapper.find('[data-testid="reviews-carousel"]').exists()).toBe(false)
    expect(wrapper.vm.activeReviewIndex).toBe(0)
    expect(vi.getTimerCount()).toBe(0)

    await wrapper.setProps({ reviews: [{ id: 31, content: '恢复评价一' }, { id: 32, content: '恢复评价二' }] })
    expect(wrapper.vm.activeReviewIndex).toBe(0)
    expect(vi.getTimerCount()).toBe(0)

    await wrapper.setProps({ reviews: [{ id: 41, content: '再次恢复一' }, { id: 42, content: '再次恢复二' }, { id: 43, content: '再次恢复三' }, { id: 44, content: '再次恢复四' }, { id: 45, content: '再次恢复五' }, { id: 46, content: '再次恢复六' }] })
    expect(vi.getTimerCount()).toBe(1)

    vi.advanceTimersByTime(8000)
    await nextTick()
    expect(wrapper.vm.activeReviewIndex).toBe(1)
  })

  it('review carousel clamps to the first page and clears its timer when reviews shrink to one', async () => {
    vi.useFakeTimers()
    const reviews = [
      { id: 1, reviewerLabel: '甲同学', content: '第一条评价' },
      { id: 2, reviewerLabel: '乙同学', content: '第二条评价' },
      { id: 3, reviewerLabel: '丙同学', content: '第三条评价' },
      { id: 4, reviewerLabel: '丁同学', content: '第四条评价' },
      { id: 5, reviewerLabel: '戊同学', content: '第五条评价' },
      { id: 6, reviewerLabel: '己同学', content: '第六条评价' },
    ]
    const wrapper = mountDiscovery({ reviews }, { attachTo: document.body })

    vi.advanceTimersByTime(8000)
    await nextTick()
    expect(wrapper.vm.activeReviewIndex).toBe(1)

    await wrapper.setProps({ reviews: [reviews[0]] })

    expect(wrapper.vm.activeReviewIndex).toBe(0)
    expect(vi.getTimerCount()).toBe(0)
    vi.advanceTimersByTime(8000)
    await nextTick()
    expect(wrapper.vm.activeReviewIndex).toBe(0)
    expect(wrapper.get('[data-testid="review-slide-0"]').isVisible()).toBe(true)
  })

  it('respects reduced motion changes, cleans up the modern listener, and clamps after a shrink', async () => {
    vi.useFakeTimers()
    const setIntervalSpy = vi.spyOn(globalThis, 'setInterval')
    const clearIntervalSpy = vi.spyOn(globalThis, 'clearInterval')
    let mediaListener
    const mediaQuery = {
      matches: true,
      addEventListener: vi.fn((_type, listener) => { mediaListener = listener }),
      removeEventListener: vi.fn(),
    }
    globalThis.matchMedia = vi.fn(() => mediaQuery)
    const reviews = [
      { id: 1, content: '第一条评价' },
      { id: 2, content: '第二条评价' },
      { id: 3, content: '第三条评价' },
      { id: 4, content: '第四条评价' },
      { id: 5, content: '第五条评价' },
      { id: 6, content: '第六条评价' },
    ]
    const wrapper = mountDiscovery({ reviews })

    expect(globalThis.matchMedia).toHaveBeenCalledWith('(prefers-reduced-motion: reduce)')
    expect(setIntervalSpy).not.toHaveBeenCalled()
    await wrapper.get('[data-testid="review-next"]').trigger('click')
    expect(wrapper.get('[data-testid="reviews-carousel"]').attributes('data-active-index')).toBe('1')

    mediaQuery.matches = false
    mediaListener({ matches: false })
    expect(setIntervalSpy).toHaveBeenCalledTimes(1)

    await wrapper.setProps({ reviews: [reviews[0]] })
    expect(wrapper.vm.activeReviewIndex).toBe(0)
    expect(wrapper.get('[data-testid="review-slide-0"]').isVisible()).toBe(true)
    expect(clearIntervalSpy).toHaveBeenCalledTimes(1)
    expect(vi.getTimerCount()).toBe(0)

    mediaQuery.matches = true
    mediaListener({ matches: true })
    expect(clearIntervalSpy).toHaveBeenCalledTimes(1)

    wrapper.unmount()
    expect(mediaQuery.removeEventListener).toHaveBeenCalledWith('change', mediaListener)
  })

  it('supports legacy matchMedia listeners and removes them on unmount', () => {
    vi.useFakeTimers()
    const setIntervalSpy = vi.spyOn(globalThis, 'setInterval')
    let mediaListener
    const mediaQuery = {
      matches: true,
      addListener: vi.fn((listener) => { mediaListener = listener }),
      removeListener: vi.fn(),
    }
    globalThis.matchMedia = vi.fn(() => mediaQuery)
    const wrapper = mountDiscovery({
      reviews: [
        { id: 1, content: '第一条评价' },
        { id: 2, content: '第二条评价' },
        { id: 3, content: '第三条评价' },
        { id: 4, content: '第四条评价' },
        { id: 5, content: '第五条评价' },
        { id: 6, content: '第六条评价' },
      ],
    })

    expect(mediaQuery.addListener).toHaveBeenCalledWith(mediaListener)
    expect(setIntervalSpy).not.toHaveBeenCalled()

    mediaQuery.matches = false
    mediaListener({ matches: false })
    expect(setIntervalSpy).toHaveBeenCalledTimes(1)

    mediaQuery.matches = true
    mediaListener({ matches: true })
    expect(vi.getTimerCount()).toBe(0)

    wrapper.unmount()
    expect(mediaQuery.removeListener).toHaveBeenCalledWith(mediaListener)
  })

  it('exposes accessible carousel semantics and hides navigation for a single page', () => {
    const wrapper = mountDiscovery({
      reviews: [
        { id: 1, reviewerLabel: '甲同学', content: '第一条评价' },
        { id: 2, reviewerLabel: '乙同学', content: '第二条评价' },
        { id: 3, reviewerLabel: '丙同学', content: '第三条评价' },
        { id: 4, reviewerLabel: '丁同学', content: '第四条评价' },
        { id: 5, reviewerLabel: '戊同学', content: '第五条评价' },
        { id: 6, reviewerLabel: '己同学', content: '第六条评价' },
      ],
    })

    const carousel = wrapper.get('[data-testid="reviews-carousel"]')
    expect(carousel.attributes('data-page-count')).toBe('2')
    expect(wrapper.get('[data-testid="review-prev"]').attributes('aria-label')).toBe('上一页评价')
    expect(wrapper.get('[data-testid="review-next"]').attributes('aria-label')).toBe('下一页评价')
    expect(wrapper.findAll('.review-page').filter((page) => page.isVisible())).toHaveLength(1)

    const singlePageWrapper = mountDiscovery({
      reviews: [
        { id: 1, content: '第一条评价' },
        { id: 2, content: '第二条评价' },
      ],
    })
    expect(singlePageWrapper.get('[data-testid="reviews-carousel"]').attributes('data-page-count')).toBe('1')
    expect(singlePageWrapper.find('[data-testid="review-prev"]').exists()).toBe(false)
    expect(singlePageWrapper.find('[data-testid="review-next"]').exists()).toBe(false)

    const singleReviewWrapper = mountDiscovery({ reviews: [{ id: 1, content: '唯一一条评价' }] })
    expect(singleReviewWrapper.get('[data-testid="reviews-carousel"]').attributes('aria-roledescription')).toBeUndefined()
    expect(singleReviewWrapper.find('[data-testid="review-prev"]').exists()).toBe(false)
    expect(singleReviewWrapper.find('[data-testid="review-next"]').exists()).toBe(false)
    expect(singleReviewWrapper.find('.review-item').isVisible()).toBe(true)
  })

  it('exposes only the active page to assistive technology and marks the current page', async () => {
    vi.useFakeTimers()
    const wrapper = mountDiscovery({
      reviews: Array.from({ length: 6 }, (_, index) => ({ id: index + 1, content: `评价${index + 1}` })),
    }, { attachTo: document.body })

    const slides = wrapper.findAll('.review-slide')
    expect(slides[0].attributes('aria-hidden')).toBe('false')
    expect(slides[0].attributes('aria-current')).toBe('true')
    expect(slides[0].attributes('aria-label')).toBe('第 1 条评价，共 6 条')
    expect(slides[5].attributes('aria-hidden')).toBe('true')
    expect(slides[5].attributes('aria-current')).toBe('false')

    vi.advanceTimersByTime(8000)
    await nextTick()

    expect(wrapper.findAll('.review-slide')[5].attributes('aria-hidden')).toBe('false')
    expect(wrapper.findAll('.review-slide')[5].attributes('aria-current')).toBe('true')
    expect(wrapper.findAll('.review-slide')[0].attributes('aria-hidden')).toBe('true')
    expect(wrapper.findAll('.review-slide')[0].attributes('aria-current')).toBe('false')
  })

  it('pauses on hover and resumes only after hover leaves', async () => {
    vi.useFakeTimers()
    const wrapper = mountDiscovery({
      reviews: Array.from({ length: 6 }, (_, index) => ({ id: index + 1, content: `评价${index + 1}` })),
    }, { attachTo: document.body })
    const carousel = wrapper.get('[data-testid="reviews-carousel"]')

    await carousel.trigger('mouseenter')
    vi.advanceTimersByTime(8000)
    await nextTick()
    expect(carousel.attributes('data-active-index')).toBe('0')

    await carousel.trigger('mouseleave')
    vi.advanceTimersByTime(8000)
    await nextTick()
    expect(carousel.attributes('data-active-index')).toBe('1')
  })

  it('keeps focus pause active when focus moves to an internal control and resumes after focus leaves', async () => {
    vi.useFakeTimers()
    const wrapper = mountDiscovery({
      reviews: Array.from({ length: 6 }, (_, index) => ({ id: index + 1, content: `评价${index + 1}` })),
    }, { attachTo: document.body })
    const carousel = wrapper.get('[data-testid="reviews-carousel"]')
    const next = wrapper.get('[data-testid="review-next"]')
    carousel.element.focus()

    await carousel.trigger('focusin')
    vi.advanceTimersByTime(8000)
    await nextTick()
    expect(carousel.attributes('data-active-index')).toBe('0')

    await carousel.trigger('focusout', { relatedTarget: next.element })
    vi.advanceTimersByTime(8000)
    await nextTick()
    expect(carousel.attributes('data-active-index')).toBe('0')

    await carousel.trigger('focusout', { relatedTarget: null })
    vi.advanceTimersByTime(8000)
    await nextTick()
    expect(carousel.attributes('data-active-index')).toBe('1')
  })

  it.each([
    ['ArrowLeft', 2],
    ['ArrowRight', 1],
    ['Home', 0],
    ['End', 2],
  ])('supports %s keyboard navigation on the carousel region', async (key, expectedIndex) => {
    vi.useFakeTimers()
    const wrapper = mountDiscovery({
      reviews: Array.from({ length: 13 }, (_, index) => ({ id: index + 1, content: `评价${index + 1}` })),
    }, { attachTo: document.body })
    const carousel = wrapper.get('[data-testid="reviews-carousel"]')
    carousel.element.focus()

    await carousel.trigger('focusin')
    await carousel.trigger('keydown', { key })
    expect(carousel.attributes('data-active-index')).toBe(String(expectedIndex))

    vi.advanceTimersByTime(8000)
    await nextTick()
    expect(carousel.attributes('data-active-index')).toBe(String(expectedIndex))
  })

  it.each(['touchend', 'touchcancel'])('pauses touch interaction until %s', async (releaseEvent) => {
    vi.useFakeTimers()
    const wrapper = mountDiscovery({
      reviews: Array.from({ length: 6 }, (_, index) => ({ id: index + 1, content: `评价${index + 1}` })),
    }, { attachTo: document.body })
    const carousel = wrapper.get('[data-testid="reviews-carousel"]')

    await carousel.trigger('touchstart')
    vi.advanceTimersByTime(8000)
    await nextTick()
    expect(carousel.attributes('data-active-index')).toBe('0')

    await carousel.trigger(releaseEvent)
    vi.advanceTimersByTime(8000)
    await nextTick()
    expect(carousel.attributes('data-active-index')).toBe('1')
  })

  it.each(['pointerup', 'pointercancel'])('pauses pointer interaction until %s', async (releaseEvent) => {
    vi.useFakeTimers()
    const wrapper = mountDiscovery({
      reviews: Array.from({ length: 6 }, (_, index) => ({ id: index + 1, content: `评价${index + 1}` })),
    }, { attachTo: document.body })
    const carousel = wrapper.get('[data-testid="reviews-carousel"]')

    await carousel.trigger('pointerdown')
    vi.advanceTimersByTime(8000)
    await nextTick()
    expect(carousel.attributes('data-active-index')).toBe('0')

    await carousel.trigger(releaseEvent)
    vi.advanceTimersByTime(8000)
    await nextTick()
    expect(carousel.attributes('data-active-index')).toBe('1')
  })

  it('resumes pointer interaction when the pointer is released outside the carousel', async () => {
    vi.useFakeTimers()
    const wrapper = mountDiscovery({
      reviews: Array.from({ length: 6 }, (_, index) => ({ id: index + 1, content: `评价${index + 1}` })),
    }, { attachTo: document.body })
    const carousel = wrapper.get('[data-testid="reviews-carousel"]')

    await carousel.trigger('pointerdown', { pointerId: 17 })
    vi.advanceTimersByTime(8000)
    await nextTick()
    expect(carousel.attributes('data-active-index')).toBe('0')

    const externalPointerUp = new Event('pointerup', { bubbles: true })
    Object.defineProperty(externalPointerUp, 'pointerId', { value: 17 })
    document.dispatchEvent(externalPointerUp)

    vi.advanceTimersByTime(8000)
    await nextTick()
    expect(carousel.attributes('data-active-index')).toBe('1')
  })

  it('removes document pointer listeners when unmounted during pointer interaction', async () => {
    vi.useFakeTimers()
    const removeEventListenerSpy = vi.spyOn(document, 'removeEventListener')
    const wrapper = mountDiscovery({
      reviews: [
        { id: 1, content: '第一条评价' },
        { id: 2, content: '第二条评价' },
      ],
    })
    const carousel = wrapper.get('[data-testid="reviews-carousel"]')

    await carousel.trigger('pointerdown', { pointerId: 17 })
    wrapper.unmount()

    expect(removeEventListenerSpy).toHaveBeenCalledWith('pointerup', expect.any(Function), true)
    expect(removeEventListenerSpy).toHaveBeenCalledWith('pointercancel', expect.any(Function), true)
  })

  it('keeps pause reasons while manually switching review pages', async () => {
    vi.useFakeTimers()
    const wrapper = mountDiscovery({
      reviews: Array.from({ length: 6 }, (_, index) => ({ id: index + 1, content: `评价${index + 1}` })),
    })
    const carousel = wrapper.get('[data-testid="reviews-carousel"]')
    const next = wrapper.get('[data-testid="review-next"]')
    const previous = wrapper.get('[data-testid="review-prev"]')

    await carousel.trigger('mouseenter')
    await next.trigger('click')
    expect(carousel.attributes('data-active-index')).toBe('1')
    expect(document.activeElement).not.toBe(next.element)

    await previous.trigger('click')
    expect(carousel.attributes('data-active-index')).toBe('0')
    vi.advanceTimersByTime(8000)
    await nextTick()
    expect(carousel.attributes('data-active-index')).toBe('0')
  })

  it('does not restart the timer when review data shrinks during a pause', async () => {
    vi.useFakeTimers()
    const reviews = Array.from({ length: 11 }, (_, index) => ({ id: index + 1, content: `评价${index + 1}` }))
    const wrapper = mountDiscovery({ reviews })
    const carousel = wrapper.get('[data-testid="reviews-carousel"]')

    await carousel.trigger('mouseenter')
    await wrapper.setProps({ reviews: reviews.slice(0, 7) })
    expect(vi.getTimerCount()).toBe(0)

    vi.advanceTimersByTime(8000)
    await nextTick()
    expect(carousel.attributes('data-active-index')).toBe('0')

    await carousel.trigger('mouseleave')
    vi.advanceTimersByTime(8000)
    await nextTick()
    expect(carousel.attributes('data-active-index')).toBe('1')
  })

  it('resets pause reasons when reviews disappear and return during a pause', async () => {
    vi.useFakeTimers()
    const reviews = Array.from({ length: 6 }, (_, index) => ({ id: index + 1, content: `评价${index + 1}` }))
    const wrapper = mountDiscovery({ reviews })
    const carousel = wrapper.get('[data-testid="reviews-carousel"]')

    await carousel.trigger('mouseenter')
    expect(vi.getTimerCount()).toBe(0)

    await wrapper.setProps({ reviews: [] })
    await wrapper.setProps({ reviews })

    expect(vi.getTimerCount()).toBe(1)
    vi.advanceTimersByTime(8000)
    await nextTick()
    expect(wrapper.get('[data-testid="reviews-carousel"]').attributes('data-active-index')).toBe('1')
  })

  it('clears the active timer and media listener on unmount', () => {
    vi.useFakeTimers()
    const clearIntervalSpy = vi.spyOn(globalThis, 'clearInterval')
    let mediaListener
    const mediaQuery = {
      matches: false,
      addEventListener: vi.fn((_type, listener) => { mediaListener = listener }),
      removeEventListener: vi.fn(),
    }
    globalThis.matchMedia = vi.fn(() => mediaQuery)
    const wrapper = mountDiscovery({
      reviews: Array.from({ length: 6 }, (_, index) => ({ id: index + 1, content: `评价${index + 1}` })),
    })

    expect(mediaQuery.addEventListener).toHaveBeenCalledWith('change', mediaListener)
    expect(vi.getTimerCount()).toBe(1)

    wrapper.unmount()

    expect(clearIntervalSpy).toHaveBeenCalledTimes(1)
    expect(vi.getTimerCount()).toBe(0)
    expect(mediaQuery.removeEventListener).toHaveBeenCalledWith('change', mediaListener)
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
})

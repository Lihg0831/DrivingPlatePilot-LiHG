# 首页近期评价自动轮播 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 让首页近期评价在有多条数据时自动切换，同时支持暂停、键盘操作、触摸操作和减少动态效果设置。

**Architecture:** 只扩展现有 `SchoolDiscoverySection` 的评价展示层，不改变 `HomePage` 的加载、刷新和评价提交流程。组件内部维护当前评价索引和定时器，使用固定高度/布局避免页面跳动；鼠标悬停、键盘聚焦、触摸交互和 `prefers-reduced-motion` 共同控制是否自动切换。评价内容仍完全来自现有公开评价接口。

**Tech Stack:** Vue 3 Composition API, browser timers, `matchMedia`, Vitest, Vue Test Utils.

---

## Scope and File Map

当前首页由 `HomePage.vue` 请求公开评价，再通过 props 传给 `SchoolDiscoverySection.vue`。本计划不改后端接口、不改评价提交、不改公开评价数据格式。

**Files:**

- Modify: `vue/src/components/home/SchoolDiscoverySection.vue` - 轮播状态、控制事件、可访问标记和样式。
- Modify: `vue/src/components/home/SchoolDiscoverySection.test.js` - 定时器、暂停、键盘、触摸、数据变化和减少动态效果测试。
- Verify: `vue/src/views/HomePage.vue` - 确认评价 props 和刷新回调保持不变。
- Verify: `vue/src/views/HomePage.test.js` - 确认评价提交/刷新行为不受组件轮播影响。

工作区已有大量未提交修改。执行时只编辑上述组件和测试文件，不重置或清理其他文件。

## Task 1: Define the Carousel State Contract

**Files:**
- Modify: `vue/src/components/home/SchoolDiscoverySection.test.js`
- Modify: `vue/src/components/home/SchoolDiscoverySection.vue`

- [x] **Step 1: Write the failing timer and rendering tests**

Use fake timers and mount two reviews. Assert one review is visible initially, the next review becomes active after the interval, and a single review does not create an active carousel:

~~~js
vi.useFakeTimers()
const wrapper = mountDiscovery({ reviews: [
  { id: 1, reviewerLabel: '甲同学', content: '第一条评价' },
  { id: 2, reviewerLabel: '乙同学', content: '第二条评价' },
] })
expect(wrapper.get('[data-testid="review-slide-0"]').isVisible()).toBe(true)
vi.advanceTimersByTime(5000)
await nextTick()
expect(wrapper.get('[data-testid="review-slide-1"]').isVisible()).toBe(true)
~~~

The exact interval must be a named component constant, set to 5000 milliseconds. Add a one-review test that expects no interval registration or auto-advance.

- [x] **Step 2: Run the RED test**

~~~powershell
Set-Location 'C:\Users\ASUS\IdeaProjects\DrivingTest\vue'
npm test -- --run src/components/home/SchoolDiscoverySection.test.js -t "review carousel"
~~~

Expected: failure because the current component renders every review and has no slide state or timer.

- [x] **Step 3: Implement minimal slide state**

Use `ref`, `computed`, `watch`, `onMounted` and `onBeforeUnmount`. Derive `reviewCount` from props, keep `activeReviewIndex` within bounds, and create the timer only when `reviewCount > 1` and reduced motion is not enabled. Keep the review shell mounted for one review so the existing content remains visible; hide only the navigation controls and automatic behavior when `reviewCount <= 1`.

The component must expose no timer handle in the template. On unmount, clear the interval and remove any media-query listener. When the reviews prop changes, clamp the active index and restart or stop the timer according to the new count.

- [x] **Step 4: Run the focused test**

~~~powershell
npm test -- --run src/components/home/SchoolDiscoverySection.test.js -t "review carousel"
~~~

Expected: PASS for two-review auto-advance and one-review no-timer behavior.

## Task 2: Add Pause, Keyboard and Touch Controls

**Files:**
- Modify: `vue/src/components/home/SchoolDiscoverySection.vue`
- Modify: `vue/src/components/home/SchoolDiscoverySection.test.js`

- [x] **Step 1: Write failing interaction tests**

Add tests for each independent pause source:

~~~js
await wrapper.get('[data-testid="reviews-carousel"]').trigger('mouseenter')
vi.advanceTimersByTime(5000)
expect(wrapper.get('[data-testid="reviews-carousel"]').attributes('data-active-index')).toBe('0')

await wrapper.get('[data-testid="reviews-carousel"]').trigger('mouseleave')
await wrapper.get('[data-testid="review-next"]').trigger('click')
expect(wrapper.get('[data-testid="reviews-carousel"]').attributes('data-active-index')).toBe('1')

await wrapper.get('[data-testid="reviews-carousel"]').trigger('focusin')
await wrapper.get('[data-testid="review-prev"]').trigger('keydown.enter')
await wrapper.get('[data-testid="reviews-carousel"]').trigger('focusout', { relatedTarget: null })
await wrapper.get('[data-testid="reviews-carousel"]').trigger('keydown', { key: 'Home' })

const carousel = wrapper.get('[data-testid="reviews-carousel"]')
await carousel.trigger('touchstart')
vi.advanceTimersByTime(5000)
expect(carousel.attributes('data-active-index')).toBe('0')
await carousel.trigger('touchcancel')
vi.advanceTimersByTime(5000)
expect(carousel.attributes('data-active-index')).toBe('1')

await carousel.trigger('pointerdown')
vi.advanceTimersByTime(5000)
expect(carousel.attributes('data-active-index')).toBe('1')
await carousel.trigger('pointercancel')
vi.advanceTimersByTime(5000)
expect(carousel.attributes('data-active-index')).toBe('0')

const next = wrapper.get('[data-testid="review-next"]')
await carousel.trigger('focusin')
await carousel.trigger('focusout', { relatedTarget: next.element })
vi.advanceTimersByTime(5000)
expect(carousel.attributes('data-active-index')).toBe('0')
await carousel.trigger('focusout', { relatedTarget: null })
vi.advanceTimersByTime(5000)
expect(carousel.attributes('data-active-index')).toBe('1')
~~~

Also test `ArrowLeft`, `ArrowRight`, `Home`, and `End` on the focusable carousel region. Test `touchstart`/`touchend`, `touchcancel`, `pointerdown`/`pointerup`, and `pointercancel` independently so every interaction source pauses automatic rotation until it ends. Test a focus move from the region to its own next button and assert that this internal focus change does not resume the timer.

- [x] **Step 2: Run the RED test**

~~~powershell
npm test -- --run src/components/home/SchoolDiscoverySection.test.js -t "pause|keyboard|touch"
~~~

Expected: failure because the required data attributes, controls and event handlers do not exist.

- [x] **Step 3: Implement accessible controls**

Render the review shell whenever there is at least one review; render navigation buttons and carousel-specific announcements only when there are at least two reviews:

~~~vue
<div
  data-testid="reviews-carousel"
  class="reviews-carousel"
  tabindex="0"
  role="region"
  :aria-roledescription="reviewCount > 1 ? '轮播' : undefined"
  aria-label="近期评价"
  :data-active-index="activeReviewIndex"
  @mouseenter="pause('hover')"
  @mouseleave="resume('hover')"
  @focusin="pause('focus')"
  @focusout="handleFocusOut"
  @pointerdown="pause('pointer')"
  @pointerup="resume('pointer')"
  @pointercancel="resume('pointer')"
  @touchstart.passive="pause('touch')"
  @touchend="resume('touch')"
  @touchcancel="resume('touch')"
  @keydown="handleCarouselKeydown"
>
  <article v-for="(review, index) in reviews" :key="review.id || index"
           v-show="index === activeReviewIndex" :data-testid="`review-slide-${index}`">
    ...existing review content...
  </article>
  <button v-if="reviewCount > 1" type="button" data-testid="review-prev" aria-label="上一条评价" @click="showPrevious">上一条</button>
  <button v-if="reviewCount > 1" type="button" data-testid="review-next" aria-label="下一条评价" @click="showNext">下一条</button>
</div>
~~~

Use `v-show` and a stable slide shell (`min-height` plus a grid/stacked slide region) so hidden/visible changes do not remove the section height. Pause reasons are represented as a `Set` so leaving hover does not restart the timer while focus, touch or pointer interaction is still active. Implement `handleFocusOut(event)` as `if (!event.currentTarget.contains(event.relatedTarget)) resume('focus')`; a null `relatedTarget` counts as leaving the region. A manual next/previous action changes the index without stealing focus and leaves the current pause reasons unchanged.

Use familiar text/icon controls already supported by the project; buttons must remain keyboard reachable and must not steal focus during automatic advance.

- [x] **Step 4: Run interaction tests**

~~~powershell
npm test -- --run src/components/home/SchoolDiscoverySection.test.js
~~~

Expected: existing review/ranking/detail tests plus pause, keyboard and touch tests pass.

## Task 3: Respect Reduced Motion and Prop Lifecycle

**Files:**
- Modify: `vue/src/components/home/SchoolDiscoverySection.vue`
- Modify: `vue/src/components/home/SchoolDiscoverySection.test.js`
- Verify: `vue/src/views/HomePage.test.js`

- [x] **Step 1: Write the reduced-motion and lifecycle tests**

Mock `window.matchMedia` with a mutable query object whose `matches` value starts as `true`. Capture the callback passed to `addEventListener` (or `addListener` in the legacy branch), flip `query.matches` to `false`, invoke that callback, and assert an interval is registered; flip it back to `true`, invoke the callback again, and assert the interval is cleared. Assert manual next still works in reduced-motion mode. Update the `reviews` prop from two items to one and assert the index is clamped, the single review remains visible, and timers are cleared.

~~~js
const originalMatchMedia = window.matchMedia
let mediaListener
const mediaQuery = {
  matches: true,
  addEventListener: vi.fn((_type, listener) => { mediaListener = listener }),
  removeEventListener: vi.fn(),
}
const setIntervalSpy = vi.spyOn(globalThis, 'setInterval')
const clearIntervalSpy = vi.spyOn(globalThis, 'clearInterval')
window.matchMedia = vi.fn(() => mediaQuery)
const wrapper = mountDiscovery({ reviews: [review(1), review(2)] })
expect(setIntervalSpy).not.toHaveBeenCalled()
await wrapper.get('[data-testid="review-next"]').trigger('click')
expect(wrapper.get('[data-testid="reviews-carousel"]').attributes('data-active-index')).toBe('1')
mediaQuery.matches = false
mediaListener({ matches: false })
expect(setIntervalSpy).toHaveBeenCalledTimes(1)
await wrapper.setProps({ reviews: [review(1)] })
expect(wrapper.get('[data-testid="reviews-carousel"]').attributes('data-active-index')).toBe('0')
expect(wrapper.get('[data-testid="review-slide-0"]').isVisible()).toBe(true)
expect(clearIntervalSpy).toHaveBeenCalled()
mediaQuery.matches = true
mediaListener({ matches: true })
expect(clearIntervalSpy).toHaveBeenCalled()
wrapper.unmount()
window.matchMedia = originalMatchMedia
~~~

Save the original `window.matchMedia`, `setInterval` and `clearInterval` implementations in `beforeEach`, restore them in `afterEach`, and call `wrapper.unmount()` before restoring the media query. Test the legacy `addListener/removeListener` branch with a second query fixture. Do not modify HomePage's review request mocks except to prove the child still receives the same array.

- [x] **Step 2: Run the RED lifecycle tests**

~~~powershell
npm test -- --run src/components/home/SchoolDiscoverySection.test.js src/views/HomePage.test.js -t "motion|clamp|review"
~~~

Expected: failure until reduced-motion detection and prop lifecycle cleanup are implemented.

- [x] **Step 3: Implement media-query handling and cleanup**

Use `window.matchMedia('(prefers-reduced-motion: reduce)')` only when `window` is available. Support both modern `addEventListener/removeEventListener` and the older `addListener/removeListener` fallback. `syncTimer()` must clear an existing timer before deciding whether to create one. Call it on mount, review-count changes, and media-query changes; clear timer and listeners on unmount.

Do not use a CSS animation as the primary rotation mechanism, because JavaScript state must control accessibility, manual navigation and exact pause behavior. Keep `@media (prefers-reduced-motion: reduce)` as a visual transition safeguard.

- [x] **Step 4: Run lifecycle and regression tests**

~~~powershell
npm test -- --run src/components/home/SchoolDiscoverySection.test.js src/views/HomePage.test.js
~~~

Expected: PASS with existing review refresh and submission behavior unchanged.

## Task 4: Cross-Layer Verification

- [x] **Step 1: Run all affected frontend tests**

~~~powershell
Set-Location 'C:\Users\ASUS\IdeaProjects\DrivingTest\vue'
npm test -- --run src/components/home/SchoolDiscoverySection.test.js src/views/HomePage.test.js src/components/home/EnrollmentSection.test.js
~~~

Expected: all affected tests pass.

- [x] **Step 2: Build the frontend**

~~~powershell
npm run build
~~~

Expected: production build succeeds. Do not stage generated `vue/dist` files unless explicitly requested.

- [ ] **Step 3: Browser acceptance**

With the dev server running, verify two or more recent evaluations rotate every five seconds; hover/focus/touch pauses; keyboard arrows switch slides; reduced-motion disables automatic changes; one evaluation stays static; and refreshing evaluations does not break the carousel. Check desktop and narrow mobile widths for no layout shift or text overflow.

- [x] **Step 4: Review the targeted diff**

> Verification note: all component/home regression tests and the mocked home-exam E2E flow pass. Manual reduced-motion and real-device touch/browser acceptance remains pending.

~~~powershell
Set-Location 'C:\Users\ASUS\IdeaProjects\DrivingTest'
git diff -- vue/src/components/home/SchoolDiscoverySection.vue vue/src/components/home/SchoolDiscoverySection.test.js
git status --short
~~~

Expected: only the intended component and test changes are part of this plan.

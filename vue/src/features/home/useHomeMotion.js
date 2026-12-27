import { onBeforeUnmount, onMounted, ref } from 'vue'

/**
 * 首页动效与滚动联动（Modern Web Guidance 渐进增强规范）：
 * 1. Scroll-spy：跟踪当前视口主区块，驱动顶栏导航胶囊平滑高亮。
 * 2. Scroll-reveal：仅在真实浏览器且未开启 prefers-reduced-motion 时渐进启用，
 *    绝不让元素在 SSR、单测或减弱动态偏好下停留在不可见状态。
 */
export function useHomeMotion(rootRef, sectionIds = ['top', 'ai', 'flow', 'exam', 'schools', 'enroll']) {
  const activeSection = ref(sectionIds[0] || 'top')
  const scrolled = ref(false)
  let revealObserver = null
  let spyObserver = null
  let scrollListenerAttached = false
  let lockSpyUntil = 0

  function prefersReducedMotion() {
    if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return true
    return Boolean(window.matchMedia('(prefers-reduced-motion: reduce)').matches)
  }

  function computeActiveByViewport() {
    if (typeof window === 'undefined' || typeof document === 'undefined') return
    if (Date.now() < lockSpyUntil) return
    if (window.scrollY <= 24 && sectionIds.includes('top')) {
      activeSection.value = 'top'
      return
    }
    const anchorY = Math.min(180, Math.round((window.innerHeight || 800) * 0.24))
    let bestId = ''
    let bestTop = -Infinity
    for (const id of sectionIds) {
      const el = document.getElementById(id)
      if (!el || typeof el.getBoundingClientRect !== 'function') continue
      const rect = el.getBoundingClientRect()
      if (rect.height <= 0 && rect.width <= 0) continue
      if (rect.top <= anchorY && rect.top >= bestTop) {
        bestTop = rect.top
        bestId = id
      }
    }
    if (bestId) {
      activeSection.value = bestId
    }
  }

  function handleScroll() {
    if (typeof window === 'undefined') return
    scrolled.value = window.scrollY > 18
    if (window.scrollY <= 24 && Date.now() >= lockSpyUntil && sectionIds.includes('top')) {
      activeSection.value = 'top'
      return
    }
    computeActiveByViewport()
  }

  function setActiveSection(id, { lockMs = 0 } = {}) {
    if (sectionIds.includes(id)) {
      activeSection.value = id
      lockSpyUntil = lockMs > 0 ? Date.now() + lockMs : 0
    }
  }

  function setupScrollSpy() {
    if (typeof window === 'undefined' || typeof document === 'undefined' || typeof window.IntersectionObserver !== 'function') return
    const ratios = new Map()
    spyObserver = new window.IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          ratios.set(entry.target.id, entry.isIntersecting ? entry.intersectionRatio : 0)
        }
        let bestId = ''
        let bestRatio = 0
        for (const id of sectionIds) {
          const ratio = ratios.get(id) || 0
          if (ratio > bestRatio) {
            bestRatio = ratio
            bestId = id
          }
        }
        if (Date.now() < lockSpyUntil) return
        if (typeof window !== 'undefined' && window.scrollY <= 24 && sectionIds.includes('top')) {
          activeSection.value = 'top'
          return
        }
        if (bestId) activeSection.value = bestId
      },
      { rootMargin: '-18% 0px -52% 0px', threshold: [0, 0.12, 0.3, 0.6] },
    )
    for (const id of sectionIds) {
      const el = document.getElementById(id)
      if (el) spyObserver.observe(el)
    }
  }

  function setupScrollReveal() {
    const root = rootRef.value
    if (!root || typeof window === 'undefined' || typeof window.IntersectionObserver !== 'function') return
    if (prefersReducedMotion()) return

    const targets = Array.from(root.querySelectorAll('[data-reveal]'))
    if (!targets.length) return

    root.classList.add('motion-ready')

    const viewportHeight = window.innerHeight || 900
    revealObserver = new window.IntersectionObserver(
      (entries) => {
        for (const entry of entries) {
          if (entry.isIntersecting) {
            entry.target.classList.add('is-revealed')
            revealObserver?.unobserve(entry.target)
          }
        }
      },
      { rootMargin: '0px 0px -8% 0px', threshold: 0.08 },
    )

    for (const target of targets) {
      const rect = typeof target.getBoundingClientRect === 'function' ? target.getBoundingClientRect() : null
      if (!rect || rect.top < viewportHeight * 0.92) {
        target.classList.add('is-revealed')
      } else {
        revealObserver.observe(target)
      }
    }
  }

  onMounted(() => {
    if (typeof window !== 'undefined') {
      handleScroll()
      window.addEventListener('scroll', handleScroll, { passive: true })
      scrollListenerAttached = true
    }
    setupScrollSpy()
    setupScrollReveal()
  })

  onBeforeUnmount(() => {
    if (scrollListenerAttached && typeof window !== 'undefined') {
      window.removeEventListener('scroll', handleScroll)
      scrollListenerAttached = false
    }
    revealObserver?.disconnect()
    revealObserver = null
    spyObserver?.disconnect()
    spyObserver = null
  })

  return {
    activeSection,
    scrolled,
    setActiveSection,
  }
}

import { computed, nextTick, onBeforeUnmount, onMounted, ref, watch } from 'vue'

export const DEFAULT_REVIEW_SCROLL_SPEED_PX_PER_SEC = 26
const REVIEW_STATIC_FALLBACK_THRESHOLD = 5
const FALLBACK_CARD_HEIGHT_PX = 104
const REVIEW_ITEM_GAP_PX = 10
const STEP_GLIDE_DURATION_MS = 280
const MAX_FRAME_DELTA_MS = 100
const OVERFLOW_TOLERANCE_PX = 2
const REVIEW_FINGERPRINT_FIELDS = [
  'reviewerLabel',
  'schoolName',
  'coachName',
  'schoolStars',
  'coachStars',
  'createTime',
  'content',
]

function queryReducedMotionMedia() {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return null
  return window.matchMedia('(prefers-reduced-motion: reduce)')
}

function hasReviewId(review) {
  return review?.id !== undefined && review?.id !== null && review.id !== ''
}

function reviewIdentity(review) {
  if (hasReviewId(review)) return `id:${JSON.stringify(review.id)}`
  const fingerprint = REVIEW_FINGERPRINT_FIELDS.map((field) => [field, review?.[field] ?? null])
  return `fields:${JSON.stringify(fingerprint)}`
}

function easeOutCubic(t) {
  return 1 - Math.pow(1 - t, 3)
}

export function useReviewMarquee(reviewsSource, speedSource) {
  let reviewMotionQuery = queryReducedMotionMedia()
  const reviewViewportRef = ref(null)
  const reviewGroupRef = ref(null)
  const measuredViewportHeight = ref(0)
  const measuredGroupHeight = ref(0)
  const measuredStepHeight = ref(FALLBACK_CARD_HEIGHT_PX)
  const reviewScrollOffset = ref(0)
  const reviewUserPaused = ref(false)
  const reviewReducedMotion = ref(Boolean(reviewMotionQuery?.matches))
  const reviewDocumentHidden = ref(false)
  const reviewPauseRevision = ref(0)

  const reviewCount = computed(() => reviewsSource.value.length)
  const reviewItems = computed(() => {
    const occurrences = new Map()
    return reviewsSource.value.map((review) => {
      const baseKey = reviewIdentity(review)
      const occurrence = occurrences.get(baseKey) ?? 0
      occurrences.set(baseKey, occurrence + 1)
      return { review, key: `${baseKey}:${occurrence}` }
    })
  })
  const reviewCollectionKey = computed(() => JSON.stringify(reviewItems.value.map(({ key }) => key)))

  const hasMeasuredGeometry = computed(
    () => measuredViewportHeight.value > 0 && measuredGroupHeight.value > 0,
  )
  const reviewOverflowsViewport = computed(() => {
    if (reviewCount.value <= 1) return false
    if (hasMeasuredGeometry.value) {
      return measuredGroupHeight.value > measuredViewportHeight.value + OVERFLOW_TOLERANCE_PX
    }
    return reviewCount.value > REVIEW_STATIC_FALLBACK_THRESHOLD
  })
  const shouldLoopReviews = computed(
    () => reviewOverflowsViewport.value && !reviewReducedMotion.value,
  )
  const effectiveLoopHeight = computed(() => {
    if (measuredGroupHeight.value > 0) return measuredGroupHeight.value
    return Math.max(FALLBACK_CARD_HEIGHT_PX, reviewCount.value * FALLBACK_CARD_HEIGHT_PX)
  })
  const effectiveViewportHeight = computed(() => {
    if (measuredViewportHeight.value > 0) return measuredViewportHeight.value
    return Math.min(
      effectiveLoopHeight.value,
      REVIEW_STATIC_FALLBACK_THRESHOLD * FALLBACK_CARD_HEIGHT_PX,
    )
  })

  const reviewPauseReasons = new Set()
  const activeReviewPointerIds = new Set()
  let reviewPointerListenersAttached = false
  let lastReviewInteractionWasPointer = false
  let reviewRafId = null
  let lastFrameTimestamp = null
  let activeGlide = null
  let reviewMotionListener = null
  let reviewMotionListenerMode = null
  let reviewResizeObserver = null

  const isReviewPaused = computed(() => {
    void reviewPauseRevision.value
    return reviewUserPaused.value || reviewPauseReasons.size > 0 || reviewDocumentHidden.value
  })
  const isAutoScrolling = computed(() => {
    const speed = Number(speedSource.value)
    return shouldLoopReviews.value && !isReviewPaused.value && Number.isFinite(speed) && speed > 0
  })
  const reviewScrollMode = computed(() => (shouldLoopReviews.value ? 'marquee' : 'static'))
  const reviewScrollState = computed(() => {
    if (!shouldLoopReviews.value) return 'static'
    return isAutoScrolling.value ? 'scrolling' : 'paused'
  })
  const reviewStreamStatusText = computed(() => {
    if (reviewReducedMotion.value && reviewOverflowsViewport.value) {
      return `已按系统偏好关闭自动滚动 · 共 ${reviewCount.value} 条`
    }
    if (!shouldLoopReviews.value) {
      return `共 ${reviewCount.value} 条评价`
    }
    return isAutoScrolling.value
      ? `自动滚动中 · 共 ${reviewCount.value} 条`
      : `已暂停 · 共 ${reviewCount.value} 条`
  })
  const reviewTrackStyle = computed(() => {
    if (!shouldLoopReviews.value) return undefined
    const rounded = Math.round(reviewScrollOffset.value * 100) / 100
    const y = rounded === 0 ? '0px' : `${-rounded}px`
    return { transform: `translate3d(0, ${y}, 0)` }
  })

  function normalizeLoopOffset(offset, loopHeight = effectiveLoopHeight.value) {
    if (!Number.isFinite(offset) || loopHeight <= 0) return 0
    const mod = offset % loopHeight
    return mod < 0 ? mod + loopHeight : mod
  }

  function cancelReviewRaf() {
    if (reviewRafId !== null && typeof cancelAnimationFrame === 'function') {
      cancelAnimationFrame(reviewRafId)
    }
    reviewRafId = null
    lastFrameTimestamp = null
  }

  function needsAnimationFrame() {
    return Boolean(activeGlide) || isAutoScrolling.value
  }

  function syncReviewAnimation() {
    if (!needsAnimationFrame()) {
      cancelReviewRaf()
      return
    }
    if (reviewRafId === null && typeof requestAnimationFrame === 'function') {
      lastFrameTimestamp = null
      reviewRafId = requestAnimationFrame(stepReviewFrame)
    }
  }

  function stepReviewFrame(timestamp) {
    reviewRafId = null
    if (!needsAnimationFrame()) {
      lastFrameTimestamp = null
      return
    }
    if (lastFrameTimestamp === null) {
      lastFrameTimestamp = timestamp
      reviewRafId = requestAnimationFrame(stepReviewFrame)
      return
    }
    const rawDelta = timestamp - lastFrameTimestamp
    lastFrameTimestamp = timestamp
    const deltaMs = Math.min(Math.max(0, rawDelta), MAX_FRAME_DELTA_MS)
    const loopHeight = effectiveLoopHeight.value

    if (activeGlide) {
      activeGlide.elapsedMs += deltaMs
      const progress = Math.min(1, activeGlide.elapsedMs / activeGlide.durationMs)
      const nextRaw = activeGlide.startOffset + activeGlide.delta * easeOutCubic(progress)
      reviewScrollOffset.value = activeGlide.wrap
        ? normalizeLoopOffset(nextRaw, loopHeight)
        : Math.max(0, Math.min(loopHeight, nextRaw))
      if (progress >= 1) {
        activeGlide = null
      }
    } else if (isAutoScrolling.value && loopHeight > 0) {
      const speed = Number(speedSource.value)
      const distance = (speed * deltaMs) / 1000
      reviewScrollOffset.value = normalizeLoopOffset(reviewScrollOffset.value + distance, loopHeight)
    }

    if (needsAnimationFrame()) {
      reviewRafId = requestAnimationFrame(stepReviewFrame)
    } else {
      lastFrameTimestamp = null
    }
  }

  function measureReviewLayout() {
    const viewport = reviewViewportRef.value
    const group = reviewGroupRef.value
    measuredViewportHeight.value = viewport ? viewport.clientHeight : 0
    measuredGroupHeight.value = group ? group.offsetHeight : 0
    const firstCard = group?.querySelector?.('.review-item')
    const cardHeight = firstCard?.offsetHeight || 0
    measuredStepHeight.value = cardHeight > 0 ? cardHeight + REVIEW_ITEM_GAP_PX : FALLBACK_CARD_HEIGHT_PX

    if (!shouldLoopReviews.value) {
      activeGlide = null
      reviewScrollOffset.value = 0
    } else if (measuredGroupHeight.value > 0 && reviewScrollOffset.value > measuredGroupHeight.value) {
      reviewScrollOffset.value = normalizeLoopOffset(reviewScrollOffset.value, measuredGroupHeight.value)
    }
    syncReviewAnimation()
  }

  function disconnectResizeObserver() {
    if (reviewResizeObserver) {
      reviewResizeObserver.disconnect()
      reviewResizeObserver = null
    }
  }

  function reconnectResizeObserver() {
    disconnectResizeObserver()
    if (typeof ResizeObserver !== 'function') return
    const viewport = reviewViewportRef.value
    const group = reviewGroupRef.value
    if (!viewport && !group) return
    reviewResizeObserver = new ResizeObserver(() => {
      measureReviewLayout()
    })
    if (viewport) reviewResizeObserver.observe(viewport)
    if (group) reviewResizeObserver.observe(group)
  }

  function handleVisibilityChange() {
    reviewDocumentHidden.value = typeof document !== 'undefined' && Boolean(document.hidden)
    syncReviewAnimation()
  }

  function handleReviewMotionChange(event) {
    const nextReduced = Boolean(event.matches)
    const prevReduced = reviewReducedMotion.value
    reviewReducedMotion.value = nextReduced
    if (nextReduced && !prevReduced) {
      const currentOffset = reviewScrollOffset.value
      activeGlide = null
      reviewScrollOffset.value = 0
      syncReviewAnimation()
      nextTick(() => {
        if (reviewViewportRef.value) {
          reviewViewportRef.value.scrollTop = currentOffset
        }
      })
    } else if (!nextReduced && prevReduced) {
      const currentScrollTop = reviewViewportRef.value?.scrollTop || 0
      if (reviewViewportRef.value) {
        reviewViewportRef.value.scrollTop = 0
      }
      reviewScrollOffset.value = normalizeLoopOffset(currentScrollTop)
      nextTick(() => {
        measureReviewLayout()
      })
    } else {
      syncReviewAnimation()
    }
  }

  function setupReviewMotionPreference() {
    if (!reviewMotionQuery) reviewMotionQuery = queryReducedMotionMedia()
    if (!reviewMotionQuery) return
    reviewReducedMotion.value = Boolean(reviewMotionQuery.matches)
    reviewMotionListener = handleReviewMotionChange
    if (typeof reviewMotionQuery.addEventListener === 'function') {
      reviewMotionQuery.addEventListener('change', reviewMotionListener)
      reviewMotionListenerMode = 'event'
    } else if (typeof reviewMotionQuery.addListener === 'function') {
      reviewMotionQuery.addListener(reviewMotionListener)
      reviewMotionListenerMode = 'listener'
    }
  }

  function cleanupReviewMotionPreference() {
    if (!reviewMotionQuery || !reviewMotionListener) return
    if (reviewMotionListenerMode === 'event' && typeof reviewMotionQuery.removeEventListener === 'function') {
      reviewMotionQuery.removeEventListener('change', reviewMotionListener)
    } else if (reviewMotionListenerMode === 'listener' && typeof reviewMotionQuery.removeListener === 'function') {
      reviewMotionQuery.removeListener(reviewMotionListener)
    }
    reviewMotionQuery = null
    reviewMotionListener = null
    reviewMotionListenerMode = null
  }

  function attachReviewPointerListeners() {
    if (reviewPointerListenersAttached || typeof document === 'undefined') return
    document.addEventListener('pointerup', handlePointerRelease, true)
    document.addEventListener('pointercancel', handlePointerRelease, true)
    reviewPointerListenersAttached = true
  }

  function detachReviewPointerListeners() {
    if (!reviewPointerListenersAttached || typeof document === 'undefined') return
    document.removeEventListener('pointerup', handlePointerRelease, true)
    document.removeEventListener('pointercancel', handlePointerRelease, true)
    reviewPointerListenersAttached = false
  }

  function clearReviewPointerTracking() {
    activeReviewPointerIds.clear()
    detachReviewPointerListeners()
  }

  function pauseReview(reason) {
    if (!reviewPauseReasons.has(reason)) {
      reviewPauseReasons.add(reason)
      reviewPauseRevision.value += 1
    }
    syncReviewAnimation()
  }

  function resumeReview(reason) {
    if (reviewPauseReasons.delete(reason)) {
      reviewPauseRevision.value += 1
    }
    syncReviewAnimation()
  }

  function toggleManualPause() {
    if (!shouldLoopReviews.value) return
    const nextPaused = !reviewUserPaused.value
    reviewUserPaused.value = nextPaused
    if (!nextPaused) {
      let changed = false
      if (reviewPauseReasons.delete('hover')) changed = true
      if (reviewPauseReasons.delete('focus')) changed = true
      if (changed) reviewPauseRevision.value += 1
    }
    syncReviewAnimation()
  }

  function handlePointerDown(event) {
    lastReviewInteractionWasPointer = true
    activeReviewPointerIds.add(event.pointerId ?? 'unknown')
    pauseReview('pointer')
    attachReviewPointerListeners()
  }

  function handlePointerRelease(event) {
    if (activeReviewPointerIds.size === 0 && !reviewPauseReasons.has('pointer')) return
    if (event.pointerId === undefined || event.pointerId === null) activeReviewPointerIds.clear()
    else activeReviewPointerIds.delete(event.pointerId)
    if (activeReviewPointerIds.size > 0) return
    detachReviewPointerListeners()
    resumeReview('pointer')
  }

  function handleFocusIn() {
    if (lastReviewInteractionWasPointer) return
    pauseReview('focus')
  }

  function handleFocusOut(event) {
    if (!event.currentTarget.contains(event.relatedTarget)) {
      lastReviewInteractionWasPointer = false
      resumeReview('focus')
    }
  }

  function startGlideTo(delta, { wrap = true } = {}) {
    if (!shouldLoopReviews.value) return
    const loopHeight = effectiveLoopHeight.value
    const current = wrap ? normalizeLoopOffset(reviewScrollOffset.value, loopHeight) : reviewScrollOffset.value
    if (typeof requestAnimationFrame !== 'function') {
      reviewScrollOffset.value = wrap
        ? normalizeLoopOffset(current + delta, loopHeight)
        : Math.max(0, Math.min(loopHeight, current + delta))
      return
    }
    activeGlide = {
      startOffset: current,
      delta,
      elapsedMs: 0,
      durationMs: STEP_GLIDE_DURATION_MS,
      wrap,
    }
    syncReviewAnimation()
  }

  function showPrevious() {
    if (!shouldLoopReviews.value) return
    startGlideTo(-measuredStepHeight.value, { wrap: true })
  }

  function showNext() {
    if (!shouldLoopReviews.value) return
    startGlideTo(measuredStepHeight.value, { wrap: true })
  }

  function handleReviewWheel(event) {
    if (!shouldLoopReviews.value) return
    const deltaY = Number(event.deltaY)
    if (!Number.isFinite(deltaY) || deltaY === 0) return
    const loopHeight = effectiveLoopHeight.value
    if (loopHeight <= 0) return

    const current = reviewScrollOffset.value
    if (deltaY < 0 && current <= 0.5) return
    if (deltaY > 0 && current >= loopHeight - 0.5) return

    event.preventDefault()
    activeGlide = null
    reviewScrollOffset.value = Math.max(0, Math.min(loopHeight, current + deltaY))
  }

  function handleCarouselKeydown(event) {
    lastReviewInteractionWasPointer = false
    if (!shouldLoopReviews.value) return
    if (event.key === 'ArrowUp' || event.key === 'ArrowLeft') {
      event.preventDefault()
      showPrevious()
    } else if (event.key === 'ArrowDown' || event.key === 'ArrowRight') {
      event.preventDefault()
      showNext()
    } else if (event.key === 'Home') {
      event.preventDefault()
      startGlideTo(-reviewScrollOffset.value, { wrap: false })
    } else if (event.key === 'End') {
      event.preventDefault()
      const target = Math.max(0, effectiveLoopHeight.value - effectiveViewportHeight.value)
      startGlideTo(target - reviewScrollOffset.value, { wrap: false })
    } else if (event.key === ' ' && !event.target?.closest?.('button, a, input, textarea, select')) {
      event.preventDefault()
      toggleManualPause()
    }
  }

  watch(reviewCollectionKey, () => {
    if (reviewCount.value === 0) {
      reviewPauseReasons.clear()
      reviewUserPaused.value = false
      reviewPauseRevision.value += 1
      clearReviewPointerTracking()
      activeGlide = null
      reviewScrollOffset.value = 0
      measuredViewportHeight.value = 0
      measuredGroupHeight.value = 0
      disconnectResizeObserver()
      cancelReviewRaf()
      return
    }
    activeGlide = null
    if (!shouldLoopReviews.value) {
      reviewScrollOffset.value = 0
    } else {
      reviewScrollOffset.value = normalizeLoopOffset(reviewScrollOffset.value)
    }
    syncReviewAnimation()
    nextTick(() => {
      reconnectResizeObserver()
      measureReviewLayout()
    })
  })

  watch(speedSource, () => {
    syncReviewAnimation()
  })

  onMounted(() => {
    setupReviewMotionPreference()
    if (typeof document !== 'undefined') {
      reviewDocumentHidden.value = Boolean(document.hidden)
      document.addEventListener('visibilitychange', handleVisibilityChange)
    }
    reconnectResizeObserver()
    measureReviewLayout()
  })

  onBeforeUnmount(() => {
    clearReviewPointerTracking()
    activeGlide = null
    cancelReviewRaf()
    disconnectResizeObserver()
    cleanupReviewMotionPreference()
    if (typeof document !== 'undefined') {
      document.removeEventListener('visibilitychange', handleVisibilityChange)
    }
  })

  return {
    reviewViewportRef,
    reviewGroupRef,
    reviewItems,
    reviewCollectionKey,
    reviewCount,
    reviewScrollOffset,
    reviewUserPaused,
    reviewReducedMotion,
    reviewOverflowsViewport,
    shouldLoopReviews,
    isReviewPaused,
    isAutoScrolling,
    reviewScrollMode,
    reviewScrollState,
    reviewStreamStatusText,
    reviewTrackStyle,
    measureReviewLayout,
    pauseReview,
    resumeReview,
    toggleManualPause,
    handlePointerDown,
    handlePointerRelease,
    handleFocusIn,
    handleFocusOut,
    showPrevious,
    showNext,
    handleReviewWheel,
    handleCarouselKeydown,
  }
}

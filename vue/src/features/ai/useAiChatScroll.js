import { nextTick, onBeforeUnmount, ref, watch } from 'vue'

const AUTO_SCROLL_THRESHOLD_PX = 48

export function useAiChatScroll({ messages, sending }) {
  const messageViewport = ref(null)
  const scrollToBottomBtnRef = ref(null)
  const shouldAutoScroll = ref(true)
  const showScrollToBottom = ref(false)
  let programmaticScrolling = false
  let programmaticScrollFrame = null
  let lastScrollTop = 0

  function isNearViewportBottom(viewport) {
    if (!viewport) return true
    const remaining = viewport.scrollHeight - viewport.scrollTop - viewport.clientHeight
    return remaining <= AUTO_SCROLL_THRESHOLD_PX
  }

  function cancelProgrammaticLock() {
    if (programmaticScrollFrame !== null) {
      if (typeof cancelAnimationFrame === 'function') {
        cancelAnimationFrame(programmaticScrollFrame)
      } else {
        clearTimeout(programmaticScrollFrame)
      }
      programmaticScrollFrame = null
    }
    programmaticScrolling = false
  }

  function scrollViewportToBottom() {
    const viewport = messageViewport.value
    if (!viewport) return
    cancelProgrammaticLock()
    programmaticScrolling = true
    viewport.scrollTop = viewport.scrollHeight
    lastScrollTop = viewport.scrollTop
    showScrollToBottom.value = false
    if (typeof requestAnimationFrame === 'function') {
      programmaticScrollFrame = requestAnimationFrame(() => {
        programmaticScrollFrame = null
        programmaticScrolling = false
      })
    } else {
      programmaticScrollFrame = setTimeout(() => {
        programmaticScrollFrame = null
        programmaticScrolling = false
      }, 0)
    }
  }

  function handleViewportScroll() {
    const viewport = messageViewport.value
    if (!viewport) return
    const currentTop = viewport.scrollTop
    const scrolledUp = currentTop < lastScrollTop
    if (programmaticScrolling) {
      if (!scrolledUp) {
        lastScrollTop = currentTop
        return
      }
      cancelProgrammaticLock()
    }
    if (shouldAutoScroll.value && sending.value && !scrolledUp) {
      lastScrollTop = currentTop
      return
    }
    lastScrollTop = currentTop
    const nearBottom = isNearViewportBottom(viewport)
    shouldAutoScroll.value = nearBottom
    if (nearBottom && showScrollToBottom.value) {
      const hadFocus = typeof document !== 'undefined' && document.activeElement === scrollToBottomBtnRef.value
      showScrollToBottom.value = false
      if (hadFocus) viewport.focus?.({ preventScroll: true })
    } else if (!nearBottom && messages.value.length > 0) {
      showScrollToBottom.value = true
    }
  }

  async function jumpToBottom() {
    const hadFocus = typeof document !== 'undefined' && document.activeElement === scrollToBottomBtnRef.value
    shouldAutoScroll.value = true
    await nextTick()
    scrollViewportToBottom()
    if (hadFocus) messageViewport.value?.focus?.({ preventScroll: true })
  }

  function resetScrollState() {
    shouldAutoScroll.value = true
    showScrollToBottom.value = false
  }

  watch(
    messages,
    async () => {
      await nextTick()
      const viewport = messageViewport.value
      if (!viewport) return
      if (!messages.value.length) {
        resetScrollState()
        return
      }
      if (shouldAutoScroll.value) {
        scrollViewportToBottom()
      } else if (!isNearViewportBottom(viewport)) {
        showScrollToBottom.value = true
      }
    },
    { deep: true },
  )

  onBeforeUnmount(() => {
    cancelProgrammaticLock()
  })

  return {
    messageViewport,
    scrollToBottomBtnRef,
    showScrollToBottom,
    handleViewportScroll,
    jumpToBottom,
    resetScrollState,
  }
}

import { computed, onActivated, onDeactivated, ref, watch } from 'vue'

/**
 * Wraps Reka UI root open state so that `<KeepAlive>` deactivation closes both
 * controlled (`v-model:open` / `:open`) and uncontrolled (`defaultOpen` / internal)
 * overlays, ensuring `useBodyScrollLock` and `useHideOthers` release cleanly.
 */
export function useKeepAliveOpenState(props, emits) {
  const isControlled = computed(() => props.open !== undefined)
  const internalOpen = ref(Boolean(props.open ?? props.defaultOpen ?? false))
  const deactivated = ref(false)

  watch(
    () => props.open,
    (next) => {
      if (next !== undefined) {
        internalOpen.value = Boolean(next)
      }
    },
  )

  const effectiveOpen = computed(() => {
    if (deactivated.value) return false
    return isControlled.value ? Boolean(props.open) : internalOpen.value
  })

  function handleOpenUpdate(next) {
    const normalized = Boolean(next)
    if (!isControlled.value) {
      internalOpen.value = normalized
    }
    emits('update:open', normalized)
  }

  onActivated(() => {
    deactivated.value = false
  })

  onDeactivated(() => {
    const wasOpen = isControlled.value ? Boolean(props.open) : internalOpen.value
    deactivated.value = true
    internalOpen.value = false
    if (wasOpen) {
      emits('update:open', false)
    }
  })

  return {
    effectiveOpen,
    handleOpenUpdate,
  }
}

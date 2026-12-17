<script setup>
import { computed } from 'vue'
import { DialogRoot, useForwardProps } from 'reka-ui'
import { useKeepAliveOpenState } from '../useKeepAliveOpenState'

const props = defineProps({
  open: { type: Boolean, default: undefined },
  defaultOpen: { type: Boolean, default: undefined },
  modal: { type: Boolean, default: undefined },
  unmountOnHide: { type: Boolean, default: undefined },
})

const emits = defineEmits(['update:open'])

const forwardedProps = useForwardProps(props)
const rootProps = computed(() => {
  const { open: _open, defaultOpen: _defaultOpen, ...rest } = forwardedProps.value
  return rest
})

const { effectiveOpen, handleOpenUpdate } = useKeepAliveOpenState(props, emits)
</script>

<template>
  <DialogRoot
    v-slot="slotProps"
    data-slot="dialog"
    v-bind="rootProps"
    :open="effectiveOpen"
    @update:open="handleOpenUpdate"
  >
    <slot v-bind="slotProps" />
  </DialogRoot>
</template>

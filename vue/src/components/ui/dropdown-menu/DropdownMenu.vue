<script setup>
import { computed } from 'vue'
import { DropdownMenuRoot, useForwardProps } from 'reka-ui'
import { useKeepAliveOpenState } from '../useKeepAliveOpenState'

const props = defineProps({
  defaultOpen: { type: Boolean, default: undefined },
  open: { type: Boolean, default: undefined },
  dir: { type: String, default: undefined },
  modal: { type: Boolean, default: undefined },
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
  <DropdownMenuRoot
    v-slot="slotProps"
    data-slot="dropdown-menu"
    v-bind="rootProps"
    :open="effectiveOpen"
    @update:open="handleOpenUpdate"
  >
    <slot v-bind="slotProps" />
  </DropdownMenuRoot>
</template>

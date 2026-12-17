<script setup>
import { computed } from 'vue'
import { SelectRoot, useForwardProps } from 'reka-ui'
import { useKeepAliveOpenState } from '../useKeepAliveOpenState'

const props = defineProps({
  open: { type: Boolean, default: undefined },
  defaultOpen: { type: Boolean, default: undefined },
  defaultValue: { type: null, default: undefined },
  modelValue: { type: null, default: undefined },
  by: { type: [String, Function], default: undefined },
  dir: { type: String, default: undefined },
  multiple: { type: Boolean, default: undefined },
  autocomplete: { type: String, default: undefined },
  disabled: { type: Boolean, default: undefined },
  name: { type: String, default: undefined },
  required: { type: Boolean, default: undefined },
})

const emits = defineEmits(['update:modelValue', 'update:open'])

const forwardedProps = useForwardProps(props)
const rootProps = computed(() => {
  const { open: _open, defaultOpen: _defaultOpen, ...rest } = forwardedProps.value
  return rest
})

const { effectiveOpen, handleOpenUpdate } = useKeepAliveOpenState(props, emits)
</script>

<template>
  <SelectRoot
    v-slot="slotProps"
    data-slot="select"
    v-bind="rootProps"
    :open="effectiveOpen"
    @update:open="handleOpenUpdate"
    @update:model-value="emits('update:modelValue', $event)"
  >
    <slot v-bind="slotProps" />
  </SelectRoot>
</template>

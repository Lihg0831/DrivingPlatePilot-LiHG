<script setup>
import { SelectValue } from 'reka-ui'

const props = defineProps({
  placeholder: { type: String, default: undefined },
  asChild: { type: Boolean, default: undefined },
  as: { type: [String, Object], default: undefined },
})
</script>

<template>
  <SelectValue data-slot="select-value" v-bind="props">
    <slot />
  </SelectValue>
</template>

<script setup>
import { cn } from '@/lib/utils'

const props = defineProps({
  class: { type: [String, Array, Object], default: '' },
})
</script>

<template>
  <tr
    data-slot="table-row"
    :class="cn('hover:bg-muted/50 data-[state=selected]:bg-muted border-b border-border transition-colors', props.class)"
  >
    <slot />
  </tr>
</template>

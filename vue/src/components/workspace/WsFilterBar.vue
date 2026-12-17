<script setup>
import { cn } from '@/lib/utils'

const props = defineProps({
  class: { type: [String, Array, Object], default: '' },
})
</script>

<template>
  <div
    data-slot="ws-filter-bar"
    :class="cn('flex flex-wrap items-center justify-between gap-3 rounded-xl border border-border bg-card px-4 py-3', props.class)"
  >
    <div class="flex min-w-0 flex-1 flex-wrap items-center gap-2.5">
      <slot />
    </div>
    <div v-if="$slots.actions" class="flex shrink-0 flex-wrap items-center gap-2">
      <slot name="actions" />
    </div>
  </div>
</template>

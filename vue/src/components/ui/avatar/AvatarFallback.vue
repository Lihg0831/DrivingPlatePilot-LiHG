<script setup>
import { computed } from 'vue'
import { AvatarFallback, useForwardProps } from 'reka-ui'
import { cn } from '@/lib/utils'

const props = defineProps({
  delayMs: { type: Number, default: undefined },
  asChild: { type: Boolean, default: undefined },
  as: { type: [String, Object], default: undefined },
  class: { type: [String, Array, Object], default: '' },
})

const delegatedProps = computed(() => {
  const { class: _, ...delegated } = props
  return delegated
})

const forwarded = useForwardProps(delegatedProps)
</script>

<template>
  <AvatarFallback
    data-slot="avatar-fallback"
    v-bind="forwarded"
    :class="cn('bg-muted flex size-full items-center justify-center rounded-full text-xs font-medium', props.class)"
  >
    <slot />
  </AvatarFallback>
</template>

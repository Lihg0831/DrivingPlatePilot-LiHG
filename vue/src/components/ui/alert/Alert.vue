<script setup>
import { alertVariants } from './index'
import { cn } from '@/lib/utils'

const props = defineProps({
  variant: { type: String, default: undefined },
  class: { type: [String, Array, Object], default: '' },
})
</script>

<template>
  <div
    data-slot="alert"
    role="alert"
    :class="cn(alertVariants({ variant: props.variant }), props.class)"
  >
    <slot />
  </div>
</template>

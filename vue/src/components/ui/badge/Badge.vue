<script setup>
import { Primitive } from 'reka-ui'
import { badgeVariants } from './index'
import { cn } from '@/lib/utils'

const props = defineProps({
  variant: { type: String, default: undefined },
  class: { type: [String, Array, Object], default: '' },
  as: { type: [String, Object], default: 'span' },
  asChild: { type: Boolean, default: undefined },
})
</script>

<template>
  <Primitive
    data-slot="badge"
    :as="props.as"
    :as-child="props.asChild"
    :class="cn(badgeVariants({ variant: props.variant }), props.class)"
  >
    <slot />
  </Primitive>
</template>

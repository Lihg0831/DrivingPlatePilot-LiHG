<script setup>
import { computed } from 'vue'
import { AvatarImage, useForwardPropsEmits } from 'reka-ui'
import { cn } from '@/lib/utils'

const props = defineProps({
  src: { type: String, required: true },
  referrerPolicy: { type: String, default: undefined },
  crossOrigin: { type: String, default: undefined },
  asChild: { type: Boolean, default: undefined },
  as: { type: [String, Object], default: undefined },
  class: { type: [String, Array, Object], default: '' },
})

const emits = defineEmits(['loadingStatusChange'])

const delegatedProps = computed(() => {
  const { class: _, ...delegated } = props
  return delegated
})

const forwarded = useForwardPropsEmits(delegatedProps, emits)
</script>

<template>
  <AvatarImage
    data-slot="avatar-image"
    v-bind="forwarded"
    :class="cn('aspect-square size-full object-cover', props.class)"
  >
    <slot />
  </AvatarImage>
</template>

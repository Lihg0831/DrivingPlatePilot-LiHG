<script setup>
import { computed } from 'vue'
import { ProgressIndicator, ProgressRoot, useForwardProps } from 'reka-ui'
import { cn } from '@/lib/utils'

const props = defineProps({
  modelValue: { type: null, default: 0 },
  max: { type: Number, default: 100 },
  getValueLabel: { type: Function, default: undefined },
  getValueText: { type: Function, default: undefined },
  asChild: { type: Boolean, default: undefined },
  as: { type: [String, Object], default: undefined },
  class: { type: [String, Array, Object], default: '' },
})

const delegatedProps = computed(() => {
  const { class: _, ...delegated } = props
  return delegated
})

const forwarded = useForwardProps(delegatedProps)

const offsetPercent = computed(() => {
  const max = props.max > 0 ? props.max : 100
  const numericValue = typeof props.modelValue === 'number' && Number.isFinite(props.modelValue) ? props.modelValue : 0
  const raw = (numericValue / max) * 100
  const clamped = Math.min(100, Math.max(0, raw))
  return 100 - clamped
})
</script>

<template>
  <ProgressRoot
    data-slot="progress"
    v-bind="forwarded"
    :class="cn('bg-primary/20 relative h-2 w-full overflow-hidden rounded-full', props.class)"
  >
    <ProgressIndicator
      data-slot="progress-indicator"
      class="bg-primary h-full w-full flex-1 transition-all"
      :style="`transform: translateX(-${offsetPercent}%);`"
    />
  </ProgressRoot>
</template>

<script setup>
import { computed } from 'vue'
import { Card, CardContent } from '@/components/ui/card'
import { Skeleton } from '@/components/ui/skeleton'
import { cn } from '@/lib/utils'

const TONE_BORDER = {
  default: '',
  primary: 'border-l-2 border-l-blue-600 dark:border-l-blue-400',
  success: 'border-l-2 border-l-emerald-600 dark:border-l-emerald-400',
  warning: 'border-l-2 border-l-amber-600 dark:border-l-amber-400',
  danger: 'border-l-2 border-l-red-600 dark:border-l-red-400',
}

const TONE_ICON = {
  default: 'bg-muted text-zinc-600 dark:text-zinc-300',
  primary: 'bg-blue-50 text-blue-700 dark:bg-blue-950/70 dark:text-blue-300',
  success: 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/70 dark:text-emerald-300',
  warning: 'bg-amber-50 text-amber-800 dark:bg-amber-950/70 dark:text-amber-300',
  danger: 'bg-red-50 text-red-700 dark:bg-red-950/70 dark:text-red-300',
}

const props = defineProps({
  label: { type: String, default: '' },
  value: { type: [String, Number], default: '—' },
  hint: { type: String, default: '' },
  tone: {
    type: String,
    default: 'default',
    validator: (v) => ['default', 'primary', 'success', 'warning', 'danger'].includes(v),
  },
  loading: { type: Boolean, default: false },
  class: { type: [String, Array, Object], default: '' },
})

const displayValue = computed(() => {
  if (props.value === null || props.value === undefined || props.value === '') {
    return '—'
  }
  return props.value
})
</script>

<template>
  <Card
    data-slot="ws-stat-card"
    :data-tone="props.tone"
    :aria-busy="props.loading ? 'true' : undefined"
    :class="cn('gap-0 py-4 transition-colors', TONE_BORDER[props.tone], props.class)"
  >
    <CardContent class="flex items-start justify-between gap-3 px-5">
      <div v-if="props.loading" class="w-full space-y-2.5">
        <Skeleton class="h-3.5 w-20" />
        <Skeleton class="h-7 w-24" />
        <Skeleton v-if="props.hint" class="h-3 w-28" />
      </div>

      <template v-else>
        <div class="min-w-0 space-y-1">
          <p class="text-xs font-medium text-muted-foreground truncate">
            {{ props.label }}
          </p>
          <p class="text-2xl font-semibold tracking-tight text-foreground tabular-nums">
            {{ displayValue }}
          </p>
          <p v-if="props.hint" class="text-xs text-muted-foreground">
            {{ props.hint }}
          </p>
        </div>

        <div
          v-if="$slots.icon"
          :class="cn('flex size-9 shrink-0 items-center justify-center rounded-lg', TONE_ICON[props.tone])"
        >
          <slot name="icon" />
        </div>
      </template>
    </CardContent>
  </Card>
</template>

<script setup>
import { Inbox } from 'lucide-vue-next'
import { cn } from '@/lib/utils'

const props = defineProps({
  title: { type: String, default: '暂无数据' },
  description: { type: String, default: '当前没有符合条件的数据记录。' },
  class: { type: [String, Array, Object], default: '' },
})
</script>

<template>
  <div
    data-slot="ws-empty-state"
    :class="cn('flex flex-col items-center justify-center gap-3 px-6 py-12 text-center', props.class)"
  >
    <div class="flex size-12 items-center justify-center rounded-full bg-muted text-muted-foreground">
      <slot name="icon">
        <Inbox class="size-6" aria-hidden="true" />
      </slot>
    </div>
    <div class="space-y-1">
      <p class="text-sm font-medium text-foreground">
        {{ props.title }}
      </p>
      <p v-if="props.description" class="max-w-sm text-xs text-muted-foreground">
        {{ props.description }}
      </p>
    </div>
    <div v-if="$slots.action" class="mt-1 flex flex-wrap items-center justify-center gap-2">
      <slot name="action" />
    </div>
  </div>
</template>

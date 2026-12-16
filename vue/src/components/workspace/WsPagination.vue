<script setup>
import { computed } from 'vue'
import { ChevronLeft, ChevronRight } from 'lucide-vue-next'
import { Button } from '@/components/ui/button'
import { cn } from '@/lib/utils'

const props = defineProps({
  current: { type: Number, default: 1 },
  size: { type: Number, default: 10 },
  total: { type: Number, default: 0 },
  disabled: { type: Boolean, default: false },
  class: { type: [String, Array, Object], default: '' },
})

const emit = defineEmits(['update:current', 'change'])

const safeSize = computed(() => (props.size > 0 ? props.size : 10))
const safeTotal = computed(() => (props.total > 0 ? props.total : 0))
const totalPages = computed(() => Math.max(1, Math.ceil(safeTotal.value / safeSize.value)))
const safeCurrent = computed(() => Math.min(Math.max(1, Number(props.current) || 1), totalPages.value))
const isFirstPage = computed(() => props.disabled || safeCurrent.value <= 1)
const isLastPage = computed(() => props.disabled || safeCurrent.value >= totalPages.value)

const pageItems = computed(() => {
  const total = totalPages.value
  const current = safeCurrent.value
  if (total <= 7) {
    return Array.from({ length: total }, (_, idx) => idx + 1)
  }
  const items = [1]
  const start = Math.max(2, current - 1)
  const end = Math.min(total - 1, current + 1)
  if (start > 2) items.push('ellipsis-start')
  for (let p = start; p <= end; p += 1) {
    items.push(p)
  }
  if (end < total - 1) items.push('ellipsis-end')
  items.push(total)
  return items
})

function goToPage(page) {
  if (props.disabled) return
  const target = Math.min(Math.max(1, page), totalPages.value)
  if (target === safeCurrent.value) return
  emit('update:current', target)
  emit('change', target)
}
</script>

<template>
  <nav
    data-slot="ws-pagination"
    aria-label="分页导航"
    :class="cn('flex flex-wrap items-center justify-between gap-3 text-sm text-muted-foreground', props.class)"
  >
    <p class="text-xs sm:text-sm">
      共 <span class="font-medium text-foreground tabular-nums">{{ safeTotal }}</span> 条 · 第
      <span class="font-medium text-foreground tabular-nums">{{ safeCurrent }}</span> /
      <span class="tabular-nums">{{ totalPages }}</span> 页
    </p>

    <div class="flex flex-wrap items-center gap-1.5">
      <Button
        type="button"
        variant="outline"
        size="sm"
        :disabled="isFirstPage"
        aria-label="上一页"
        data-testid="ws-pagination-prev"
        @click="goToPage(safeCurrent - 1)"
      >
        <ChevronLeft class="size-4" aria-hidden="true" />
        <span>上一页</span>
      </Button>

      <template v-for="item in pageItems" :key="item">
        <span
          v-if="typeof item === 'string'"
          class="px-1.5 text-xs text-muted-foreground select-none"
          aria-hidden="true"
        >
          …
        </span>
        <Button
          v-else
          type="button"
          :variant="item === safeCurrent ? 'default' : 'outline'"
          size="sm"
          :disabled="props.disabled"
          :aria-current="item === safeCurrent ? 'page' : undefined"
          :aria-label="`第 ${item} 页`"
          class="min-w-8 px-2 tabular-nums"
          @click="goToPage(item)"
        >
          {{ item }}
        </Button>
      </template>

      <Button
        type="button"
        variant="outline"
        size="sm"
        :disabled="isLastPage"
        aria-label="下一页"
        data-testid="ws-pagination-next"
        @click="goToPage(safeCurrent + 1)"
      >
        <span>下一页</span>
        <ChevronRight class="size-4" aria-hidden="true" />
      </Button>
    </div>
  </nav>
</template>

<template>
  <figure
    v-if="resolvedSrc"
    data-testid="traffic-sign-visual"
    class="inline-flex flex-col items-center gap-2 rounded-xl border border-border/80 bg-card/90 p-3 text-center shadow-2xs"
    :class="compact ? 'p-2' : 'p-3.5'"
  >
    <div
      class="flex items-center justify-center overflow-hidden rounded-lg bg-slate-50/90 dark:bg-slate-900/50 border border-border/60"
      :class="compact ? 'size-20 p-1.5' : 'size-28 sm:size-32 p-2'"
    >
      <img
        v-if="!imgFailed"
        :src="resolvedSrc"
        :alt="resolvedAlt"
        class="max-h-full max-w-full object-contain select-none"
        loading="lazy"
        @error="imgFailed = true"
      />
      <div
        v-else
        data-testid="traffic-sign-fallback"
        class="flex flex-col items-center justify-center gap-1 px-2 text-xs text-muted-foreground"
      >
        <ShieldAlert class="size-6 text-amber-500" aria-hidden="true" />
        <span class="font-medium">{{ catalogItem?.name || '交通图示' }}</span>
      </div>
    </div>

    <figcaption v-if="showMeta && catalogItem" class="max-w-[220px] space-y-1">
      <div class="flex flex-wrap items-center justify-center gap-1.5">
        <span class="rounded-full bg-primary/10 px-2 py-0.5 text-[10px] font-semibold text-primary">
          {{ catalogItem.category }}
        </span>
        <span v-if="showName" class="text-xs font-semibold text-foreground">
          {{ catalogItem.name }}
        </span>
      </div>
      <p v-if="showTip && catalogItem.memoryTip" class="text-[11px] leading-relaxed text-muted-foreground">
        {{ catalogItem.memoryTip }}
      </p>
    </figcaption>
  </figure>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { ShieldAlert } from 'lucide-vue-next'
import {
  findSignOrGestureByCode,
  findSignOrGestureByImageUrl,
} from '@/features/exam/signAndGestureCatalog'

const props = defineProps({
  imageUrl: { type: String, default: '' },
  code: { type: String, default: '' },
  alt: { type: String, default: '' },
  compact: { type: Boolean, default: false },
  showMeta: { type: Boolean, default: true },
  showName: { type: Boolean, default: false },
  showTip: { type: Boolean, default: false },
})

const imgFailed = ref(false)

const catalogItem = computed(() => {
  if (props.code) {
    const byCode = findSignOrGestureByCode(props.code)
    if (byCode) return byCode
  }
  if (props.imageUrl) {
    return findSignOrGestureByImageUrl(props.imageUrl)
  }
  return null
})

const resolvedSrc = computed(() => {
  const url = String(props.imageUrl || '').trim()
  if (url) return url
  return catalogItem.value?.imageUrl || ''
})

const resolvedAlt = computed(() => {
  if (props.alt) return props.alt
  if (catalogItem.value) return `${catalogItem.value.category}：${catalogItem.value.name}`
  return '交通标志或交警手势示意图'
})

watch(resolvedSrc, () => {
  imgFailed.value = false
})
</script>

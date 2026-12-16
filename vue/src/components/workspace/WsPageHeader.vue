<script setup>
import { Badge } from '@/components/ui/badge'
import { cn } from '@/lib/utils'

const props = defineProps({
  title: { type: String, default: '' },
  description: { type: String, default: '' },
  badge: { type: String, default: '' },
  class: { type: [String, Array, Object], default: '' },
})
</script>

<template>
  <header
    data-slot="ws-page-header"
    :class="cn('flex flex-col gap-3 border-b border-border pb-4', props.class)"
  >
    <div class="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
      <div class="min-w-0 space-y-1">
        <div class="flex flex-wrap items-center gap-2.5">
          <h1 class="text-xl font-semibold tracking-tight text-foreground sm:text-2xl">
            {{ props.title }}
          </h1>
          <slot name="badge">
            <Badge
              v-if="props.badge"
              variant="secondary"
              data-slot="ws-page-header-badge"
              class="font-medium"
            >
              {{ props.badge }}
            </Badge>
          </slot>
        </div>
        <p v-if="props.description" class="text-sm text-muted-foreground">
          {{ props.description }}
        </p>
      </div>

      <div
        v-if="$slots.actions"
        data-slot="ws-page-header-actions"
        class="flex flex-wrap items-center gap-2 shrink-0"
      >
        <slot name="actions" />
      </div>
    </div>

    <div v-if="$slots.extra" data-slot="ws-page-header-extra">
      <slot name="extra" />
    </div>
  </header>
</template>

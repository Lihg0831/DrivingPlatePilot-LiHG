<template>
  <Dialog :open="open" @update:open="emit('update:open', $event)">
    <DialogContent class="max-w-[92vw] sm:max-w-4xl max-h-[90vh] overflow-y-auto">
      <DialogHeader>
        <DialogTitle>{{ target ? `地图 · ${target.name}` : '地图' }}</DialogTitle>
        <DialogDescription>
          {{ target?.address || '查看考场在地图上的位置标注与周边路网。' }}
        </DialogDescription>
      </DialogHeader>

      <div class="space-y-3">
        <div
          :ref="setContainer"
          class="h-[360px] w-full overflow-hidden rounded-lg border border-border bg-muted/40 sm:h-[440px]"
        />

        <div
          v-if="target"
          data-testid="venue-map-info-bar"
          class="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-border bg-muted/35 px-3.5 py-2.5 text-xs"
        >
          <div class="min-w-0 space-y-0.5">
            <p class="font-medium text-foreground">{{ target.address || target.name }}</p>
            <p v-if="target.longitude != null && target.latitude != null" class="font-mono text-[11px] text-muted-foreground tabular-nums">
              坐标：{{ fmtCoord(target.longitude) }}, {{ fmtCoord(target.latitude) }}
            </p>
          </div>
          <a
            v-if="target.longitude != null && target.latitude != null"
            :href="`https://uri.amap.com/marker?position=${encodeURIComponent(`${target.longitude},${target.latitude}`)}&name=${encodeURIComponent(target.name || '考场')}`"
            target="_blank"
            rel="noopener noreferrer"
            class="inline-flex items-center gap-1 rounded-md border border-primary/30 bg-primary/10 px-2.5 py-1 text-xs font-medium text-primary hover:bg-primary/15 shrink-0"
          >
            在高德地图中打开导航 ↗
          </a>
        </div>

        <WsErrorBanner
          v-if="mapError && mapHint"
          :message="mapHint"
          test-id="venue-map-error"
          retry-test-id="retry-venue-map"
          @retry="emit('retry')"
        />

        <div
          v-else-if="mapHint"
          class="flex items-center gap-2 rounded-lg border border-border bg-muted/30 px-3 py-2 text-xs text-muted-foreground"
        >
          <Loader2 class="size-3.5 animate-spin text-primary" aria-hidden="true" />
          <span>{{ mapHint }}</span>
        </div>
      </div>

      <DialogFooter>
        <Button
          type="button"
          variant="outline"
          data-testid="close-venue-map-dialog"
          @click="emit('update:open', false)"
        >
          关闭
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>

<script setup>
import { Loader2 } from 'lucide-vue-next'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { WsErrorBanner } from '@/components/workspace'
import { fmtCoord } from '@/features/exam/useVenueManagement'

defineProps({
  open: Boolean,
  target: { type: Object, default: null },
  mapHint: { type: String, default: '' },
  mapError: Boolean,
  setContainer: { type: Function, required: true },
})

const emit = defineEmits(['update:open', 'retry'])
</script>

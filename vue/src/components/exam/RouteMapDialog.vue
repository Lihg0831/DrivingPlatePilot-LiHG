<template>
  <Dialog :open="open" @update:open="emit('update:open', $event)">
    <DialogContent class="max-w-[92vw] sm:max-w-4xl max-h-[90vh] overflow-y-auto">
      <DialogHeader>
        <DialogTitle>{{ routeItem ? `路线 · ${routeItem.routeName}` : '路线地图' }}</DialogTitle>
        <DialogDescription>
          {{ routeItem?.routeDesc || '基于高德路径规划渲染考试起终点与行驶轨迹。' }}
        </DialogDescription>
      </DialogHeader>

      <div class="space-y-3">
        <div
          :ref="setContainer"
          class="h-[360px] w-full overflow-hidden rounded-lg border border-border bg-muted/40 sm:h-[440px]"
        />

        <WsErrorBanner
          v-if="routeMapError && routeMapHint"
          :message="routeMapHint"
          test-id="route-map-error"
          retry-test-id="retry-route-map"
          @retry="emit('retry')"
        />

        <div
          v-else-if="routeMapHint"
          class="flex items-center gap-2 rounded-lg border border-border bg-muted/30 px-3 py-2 text-xs text-muted-foreground"
        >
          <Route class="size-3.5 text-primary" aria-hidden="true" />
          <span>{{ routeMapHint }}</span>
        </div>
      </div>

      <DialogFooter>
        <Button
          type="button"
          variant="outline"
          data-testid="close-route-map-dialog"
          @click="emit('update:open', false)"
        >
          关闭
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>

<script setup>
import { Route } from 'lucide-vue-next'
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

defineProps({
  open: Boolean,
  routeItem: { type: Object, default: null },
  routeMapHint: { type: String, default: '' },
  routeMapError: Boolean,
  setContainer: { type: Function, required: true },
})

const emit = defineEmits(['update:open', 'retry'])
</script>

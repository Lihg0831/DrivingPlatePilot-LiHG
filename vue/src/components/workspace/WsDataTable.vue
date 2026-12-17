<script setup>
import { computed } from 'vue'
import { TableBody, TableCell, TableHeader, TableRow } from '@/components/ui/table'
import { Skeleton } from '@/components/ui/skeleton'
import WsEmptyState from './WsEmptyState.vue'
import { cn } from '@/lib/utils'

const props = defineProps({
  loading: { type: Boolean, default: false },
  empty: { type: Boolean, default: false },
  emptyTitle: { type: String, default: '暂无数据' },
  emptyDescription: { type: String, default: '当前筛选条件下没有可展示的记录。' },
  ariaLabel: { type: String, default: '数据表格' },
  minWidth: { type: String, default: '' },
  skeletonRows: { type: Number, default: 5 },
  class: { type: [String, Array, Object], default: '' },
})

const safeSkeletonCount = computed(() => (props.skeletonRows > 0 ? Math.floor(props.skeletonRows) : 5))
const tableStyle = computed(() => (props.minWidth ? { minWidth: props.minWidth } : undefined))
</script>

<template>
  <div
    data-slot="ws-data-table"
    :class="cn('overflow-hidden rounded-xl border border-border bg-card shadow-xs', props.class)"
  >
    <div
      data-slot="ws-data-table-region"
      role="region"
      tabindex="0"
      :aria-label="props.ariaLabel"
      :aria-busy="props.loading ? 'true' : undefined"
      class="ws-table-region relative w-full overflow-auto focus-visible:outline-2 focus-visible:outline-ring focus-visible:-outline-offset-2"
    >
      <slot v-if="!props.loading && props.empty" name="empty">
        <WsEmptyState :title="props.emptyTitle" :description="props.emptyDescription" />
      </slot>

      <table
        v-else
        data-slot="table"
        class="w-full caption-bottom text-sm"
        :style="tableStyle"
      >
        <TableHeader
          v-if="$slots.header"
          class="sticky top-0 z-10 bg-muted/95 backdrop-blur-xs [&_th]:sticky [&_th]:top-0 [&_th]:z-10 [&_th]:bg-muted/95 [&_th]:text-zinc-600 dark:[&_th]:text-zinc-300"
        >
          <slot name="header" />
        </TableHeader>

        <TableBody v-if="props.loading">
          <TableRow
            v-for="rowIndex in safeSkeletonCount"
            :key="rowIndex"
            data-slot="ws-table-skeleton-row"
            class="hover:bg-transparent"
          >
            <TableCell colspan="99" class="py-3">
              <div class="flex items-center gap-3">
                <Skeleton class="h-4 w-24 shrink-0" />
                <Skeleton class="h-4 flex-1" />
                <Skeleton class="h-4 w-20 shrink-0" />
              </div>
            </TableCell>
          </TableRow>
        </TableBody>

        <TableBody v-else>
          <slot />
        </TableBody>
      </table>
    </div>

    <div
      v-if="$slots.footer"
      data-slot="ws-data-table-footer"
      class="border-t border-border bg-card px-4 py-3"
    >
      <slot name="footer" />
    </div>
  </div>
</template>

<style scoped>
.ws-table-region {
  container-type: inline-size;
  scrollbar-gutter: stable;
}
</style>

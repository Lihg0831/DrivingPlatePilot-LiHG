<template>
  <section
    data-testid="official-info-banner"
    aria-label="12123 官方考试公告提示"
    class="rounded-xl border border-border bg-card px-4 py-3 shadow-xs"
  >
    <div class="flex flex-wrap items-center justify-between gap-2.5">
      <div class="flex min-w-0 items-center gap-2.5">
        <span
          class="flex size-7 shrink-0 items-center justify-center rounded-lg bg-primary/10 text-primary"
          aria-hidden="true"
        >
          <Globe class="size-4" />
        </span>
        <div class="flex min-w-0 flex-wrap items-center gap-2">
          <span class="truncate text-sm font-medium text-foreground">
            {{ official.title || '12123 官方考试能力 / 时间查询' }}
          </span>
          <WsStatusBadge
            v-if="official.remoteReachable === true"
            kind="custom"
            tone="success"
            label="官方站点可访问"
          />
          <span
            v-if="infoLoading"
            class="inline-flex items-center gap-1 text-xs text-muted-foreground"
          >
            <Loader2 class="size-3 animate-spin" aria-hidden="true" />
            <span>查询官方状态中...</span>
          </span>
        </div>
      </div>

      <div class="flex shrink-0 flex-wrap items-center gap-1.5">
        <Button
          type="button"
          variant="ghost"
          size="sm"
          class="h-7 px-2.5 text-xs"
          data-testid="refresh-official-info"
          :disabled="infoLoading"
          @click="emit('refresh')"
        >
          <RefreshCw class="size-3" :class="{ 'animate-spin': infoLoading }" aria-hidden="true" />
          <span>刷新官方状态</span>
        </Button>

        <Button
          v-if="official.officialPageUrl"
          type="button"
          variant="outline"
          size="sm"
          class="h-7 px-2.5 text-xs"
          data-testid="open-official-page"
          @click="emit('open-portal')"
        >
          <ExternalLink class="size-3" aria-hidden="true" />
          <span>在交管平台打开</span>
        </Button>

        <Button
          type="button"
          variant="ghost"
          size="sm"
          class="h-7 px-2 text-xs text-muted-foreground"
          data-testid="toggle-official-info"
          :aria-expanded="expanded"
          @click="emit('update:expanded', !expanded)"
        >
          <ChevronUp v-if="expanded" class="size-3.5" aria-hidden="true" />
          <ChevronDown v-else class="size-3.5" aria-hidden="true" />
          <span>{{ expanded ? '收起' : '说明' }}</span>
        </Button>
      </div>
    </div>

    <div
      v-if="expanded"
      data-testid="official-info-details"
      class="mt-2.5 space-y-1 border-t border-border/70 pt-2.5 text-xs leading-5 text-muted-foreground"
    >
      <p v-if="official.description">{{ official.description }}</p>
      <p>考试计划与预约能力以湖北省交通安全综合服务管理平台实时公布为准；本系统仅管理驾校内部报考流程。</p>
    </div>
  </section>
</template>

<script setup>
import { ChevronDown, ChevronUp, ExternalLink, Globe, Loader2, RefreshCw } from 'lucide-vue-next'
import { Button } from '@/components/ui/button'
import { WsStatusBadge } from '@/components/workspace'

defineProps({
  official: { type: Object, required: true },
  infoLoading: Boolean,
  expanded: Boolean,
})

const emit = defineEmits(['refresh', 'open-portal', 'update:expanded'])
</script>

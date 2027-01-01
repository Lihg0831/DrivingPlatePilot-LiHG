<template>
  <div
    data-testid="subject2-simulator-page"
    class="subject2-sim-page min-h-full bg-[var(--ws-canvas,#f4f4f5)] text-[var(--ws-ink,#09090b)]"
  >
    <!-- Standalone / PWA top navigation bar when outside MainLayout or running in PWA standalone mode -->
    <header
      v-if="showStandaloneNav"
      data-testid="subject2-standalone-nav"
      class="sticky top-0 z-20 border-b border-[var(--ws-border,#e4e4e7)] bg-[var(--ws-surface,#ffffff)]/95 backdrop-blur-xs"
    >
      <div class="mx-auto flex h-14 max-w-6xl items-center justify-between gap-3 px-4">
        <div class="flex items-center gap-2 min-w-0">
          <button
            type="button"
            data-testid="subject2-back-home"
            class="inline-flex min-h-[38px] items-center gap-1.5 rounded-lg border border-[var(--ws-border,#e4e4e7)] bg-[var(--ws-surface,#ffffff)] px-3 text-xs font-semibold text-[var(--ws-ink,#09090b)] hover:bg-[var(--ws-surface-muted,#f4f4f5)] cursor-pointer"
            @click="goHome"
          >
            <ArrowLeft class="size-3.5" aria-hidden="true" />
            <span>返回首页</span>
          </button>
          <span class="truncate text-sm font-bold text-[var(--ws-ink,#09090b)]">
            科目二点位模拟器
          </span>
        </div>

        <button
          type="button"
          data-testid="subject2-go-workspace"
          class="inline-flex min-h-[38px] items-center gap-1 rounded-lg bg-[var(--ws-primary,#2563eb)] px-3.5 text-xs font-semibold text-white hover:opacity-95 cursor-pointer"
          @click="goWorkspace"
        >
          <span>进入刷题工作台</span>
        </button>
      </div>
    </header>

    <div class="mx-auto max-w-6xl space-y-4 p-3 sm:p-5">
      <div class="rounded-2xl border border-[var(--ws-border,#e4e4e7)] bg-[var(--ws-surface,#ffffff)] p-4 sm:p-5 shadow-2xs space-y-1.5">
        <div class="flex flex-wrap items-center gap-2">
          <span class="inline-flex items-center gap-1 rounded-full bg-[var(--ws-primary-soft,#eff6ff)] px-2.5 py-0.5 text-[11px] font-semibold text-[var(--ws-primary,#2563eb)]">
            <Compass class="size-3" aria-hidden="true" />
            纯 SVG 二维运动学引擎
          </span>
          <span class="text-xs text-[var(--ws-ink-muted,#71717a)]">
            支持倒车入库 · 侧方停车 · 直角转弯 · 曲线行驶
          </span>
        </div>
        <h1 class="text-lg sm:text-xl font-bold tracking-tight text-[var(--ws-ink,#09090b)]">
          科目二场地驾驶点位模拟器
        </h1>
        <p class="text-xs text-[var(--ws-ink-secondary,#52525b)] leading-relaxed">
          通过实时方向盘打角、D/R 挡位切换与步进控制，直观体验后视镜点位变化、车身走线与四角压线判定。
        </p>
      </div>

      <Subject2Simulator />
    </div>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ArrowLeft, Compass } from 'lucide-vue-next'
import Subject2Simulator from '@/components/exam/Subject2Simulator.vue'
import { detectStandaloneMode } from '@/features/pwa/usePwaOffline'

defineOptions({
  name: 'WsSubject2Simulator',
})

const route = useRoute()
const router = useRouter()

const isPublicStandaloneRoute = computed(() => {
  const path = String(route?.path || '')
  return path === '/subject2-sim' || Boolean(route?.meta?.public)
})

const showStandaloneNav = computed(() => isPublicStandaloneRoute.value || detectStandaloneMode())

function goHome() {
  router?.push?.('/')
}

function goWorkspace() {
  router?.push?.('/app/mock-exam')
}
</script>

<style scoped>
.subject2-sim-page {
  --background: var(--ws-canvas, #f4f4f5);
  --foreground: var(--ws-ink, #09090b);
  --card: var(--ws-surface, #ffffff);
  --card-foreground: var(--ws-ink, #09090b);
  --primary: var(--ws-primary, #2563eb);
  --primary-foreground: #ffffff;
  --secondary: var(--ws-surface-muted, #f4f4f5);
  --secondary-foreground: var(--ws-ink, #09090b);
  --muted: var(--ws-surface-muted, #f4f4f5);
  --muted-foreground: var(--ws-ink-muted, #71717a);
  --accent: var(--ws-surface-muted, #f4f4f5);
  --accent-foreground: var(--ws-ink, #09090b);
  --border: var(--ws-border, #e4e4e7);
  --destructive: #dc2626;
}
</style>

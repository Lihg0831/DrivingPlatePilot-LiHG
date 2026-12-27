<template>
  <Sheet :open="open" @update:open="handleOpenChange">
    <SheetContent side="right" class="w-full max-w-[100vw] flex flex-col overflow-hidden p-0 gap-0 sm:max-w-xl" data-testid="venue-route-tips-drawer">
      <SheetHeader class="shrink-0 border-b border-border px-6 pt-5 pb-4">
        <div class="flex flex-wrap items-center gap-2 pr-8">
          <SheetTitle class="flex items-center gap-1.5">
            <Sparkles class="size-4 text-primary" aria-hidden="true" />
            <span>考场线路 AI 3 分钟避坑清单</span>
          </SheetTitle>
          <span
            v-if="tips?.subjectHint"
            class="rounded-full bg-primary/10 px-2 py-0.5 text-[11px] font-semibold text-primary"
          >
            {{ subjectHintLabel(tips.subjectHint) }}
          </span>
        </div>
        <SheetDescription>
          {{ headerSubtitle }}
        </SheetDescription>
      </SheetHeader>

      <div class="flex-1 min-h-0 overflow-y-auto space-y-4 px-6 py-4">
        <!-- Toolbar: source info & refresh -->
        <div class="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-border bg-muted/35 px-3 py-2 text-xs">
          <div class="flex flex-wrap items-center gap-2 text-muted-foreground">
            <span
              v-if="tips?.source"
              data-testid="venue-tips-source"
              class="rounded-md border border-border bg-background px-2 py-0.5 font-medium text-foreground"
            >
              {{ tips.source === 'LLM' ? 'AI 深度提炼' : '162 号令规则底座' }}
            </span>
            <span
              v-if="tips?.cached"
              data-testid="venue-tips-cached-badge"
              class="rounded-md bg-emerald-50 px-2 py-0.5 font-medium text-emerald-700 dark:bg-emerald-950/40 dark:text-emerald-300"
            >
              极速缓存命中
            </span>
            <span v-if="tips?.generatedAt" class="tabular-nums">{{ tips.generatedAt }}</span>
            <span v-else-if="loading">正在结合考场线路与 162 号令生成避坑建议…</span>
          </div>

          <Button
            type="button"
            variant="outline"
            size="sm"
            class="h-7 px-2.5 text-xs"
            data-testid="venue-tips-refresh"
            :disabled="loading || !route?.id || cooldownRemaining > 0"
            @click="loadTips({ forceRefresh: true })"
          >
            <Loader2 v-if="loading" class="size-3 animate-spin" aria-hidden="true" />
            <RefreshCw v-else class="size-3" aria-hidden="true" />
            <span>{{ cooldownRemaining > 0 ? `冷却中 (${cooldownRemaining}s)` : '重新分析' }}</span>
          </Button>
        </div>

        <!-- Loading state -->
        <div
          v-if="loading && !tips"
          data-testid="venue-tips-loading"
          class="space-y-3 rounded-xl border border-border bg-card p-5"
        >
          <div class="flex items-center gap-2 text-sm font-medium text-foreground">
            <Loader2 class="size-4 animate-spin text-primary" aria-hidden="true" />
            <span>正在生成该线路高频扣分点与上车检查清单…</span>
          </div>
          <div class="space-y-2">
            <div class="h-3 w-4/5 animate-pulse rounded bg-muted" />
            <div class="h-3 w-3/5 animate-pulse rounded bg-muted" />
            <div class="h-16 w-full animate-pulse rounded-lg bg-muted/70" />
          </div>
        </div>

        <!-- Error state -->
        <div
          v-else-if="error && !tips"
          data-testid="venue-tips-error"
          class="rounded-xl border border-destructive/30 bg-destructive/5 p-4 space-y-2.5 text-xs"
        >
          <div class="flex items-center gap-2 font-semibold text-destructive">
            <AlertTriangle class="size-4 shrink-0" aria-hidden="true" />
            <span>避坑清单加载失败</span>
          </div>
          <p class="text-muted-foreground">{{ error }}</p>
          <Button
            type="button"
            variant="outline"
            size="sm"
            data-testid="venue-tips-retry"
            @click="loadTips({ forceRefresh: false })"
          >
            重试
          </Button>
        </div>

        <!-- Inline refresh error when tips already displayed -->
        <div
          v-if="error && tips"
          data-testid="venue-tips-inline-error"
          class="rounded-lg border border-amber-200 bg-amber-50/80 px-3 py-2 text-xs text-amber-800 dark:border-amber-800/60 dark:bg-amber-950/35 dark:text-amber-200"
        >
          刷新失败（已保留上次分析结果）：{{ error }}
        </div>

        <!-- Content -->
        <template v-if="tips">
          <!-- Summary -->
          <section class="rounded-xl border border-primary/20 bg-primary/5 p-4 space-y-1.5" data-testid="venue-tips-summary">
            <h3 class="text-xs font-semibold text-primary">线路总览与核心失分预警</h3>
            <p class="text-sm leading-relaxed text-foreground">{{ tips.summary || '请结合现场标志标线谨慎驾驶。' }}</p>
          </section>

          <!-- Pitfalls -->
          <section class="space-y-2.5" aria-label="高频避坑点">
            <div class="flex items-center justify-between">
              <h3 class="text-sm font-semibold text-foreground">
                高频避坑清单（{{ (tips.pitfalls || []).length }} 项）
              </h3>
            </div>

            <div class="space-y-2.5">
              <article
                v-for="(item, idx) in tips.pitfalls || []"
                :key="`${item.title}-${idx}`"
                :data-testid="`venue-pitfall-${idx}`"
                class="rounded-xl border p-3.5 space-y-1.5 text-xs"
                :class="pitfallCardClass(item.severity)"
              >
                <div class="flex flex-wrap items-center justify-between gap-2">
                  <h4 class="text-sm font-semibold text-foreground">{{ item.title }}</h4>
                  <span
                    class="rounded-full px-2 py-0.5 text-[11px] font-semibold"
                    :class="severityPillClass(item.severity)"
                  >
                    {{ severityLabel(item.severity) }}
                  </span>
                </div>
                <p class="leading-relaxed text-foreground/90">
                  <strong class="font-medium">实操要点：</strong>{{ item.actionTip }}
                </p>
                <p v-if="item.deductionHint" class="font-medium text-rose-700 dark:text-rose-300">
                  扣分警示：{{ item.deductionHint }}
                </p>
              </article>
            </div>
          </section>

          <!-- Pre-exam checklist -->
          <section v-if="(tips.preExamChecklist || []).length" class="space-y-2" aria-label="上车检查清单">
            <h3 class="text-sm font-semibold text-foreground">上车前 30 秒检查清单</h3>
            <ol class="space-y-1.5 rounded-xl border border-border bg-card p-3.5 text-xs">
              <li
                v-for="(step, idx) in tips.preExamChecklist"
                :key="idx"
                class="flex items-start gap-2 leading-relaxed text-foreground"
              >
                <span class="mt-0.5 flex size-4 shrink-0 items-center justify-center rounded-full bg-primary/12 text-[10px] font-bold text-primary tabular-nums">
                  {{ idx + 1 }}
                </span>
                <span>{{ step }}</span>
              </li>
            </ol>
          </section>

          <!-- RAG Evidence -->
          <section
            v-if="(tips.ragEvidence || []).length"
            data-testid="venue-tips-rag-badges"
            class="space-y-1.5"
            aria-label="知识库参考依据"
          >
            <div class="flex items-center gap-1.5 text-xs font-medium text-muted-foreground">
              <BookOpen class="size-3.5 text-primary" aria-hidden="true" />
              <span>知识库文档依据</span>
            </div>
            <div class="flex flex-wrap gap-1.5">
              <span
                v-for="(doc, idx) in tips.ragEvidence"
                :key="idx"
                class="rounded-full border border-blue-200 bg-blue-50 px-2.5 py-0.5 text-[11px] font-medium text-blue-700 dark:border-blue-800/60 dark:bg-blue-950/40 dark:text-blue-300"
              >
                {{ doc }}
              </span>
            </div>
          </section>
        </template>
      </div>
    </SheetContent>
  </Sheet>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { AlertTriangle, BookOpen, Loader2, RefreshCw, Sparkles } from 'lucide-vue-next'
import { venueRouteTips } from '@/api/copilot'
import { Button } from '@/components/ui/button'
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetHeader,
  SheetTitle,
} from '@/components/ui/sheet'

const props = defineProps({
  open: { type: Boolean, default: false },
  route: { type: Object, default: null },
  venueName: { type: String, default: '' },
})

const emit = defineEmits(['update:open'])

const loading = ref(false)
const error = ref('')
const tips = ref(null)
const cooldownRemaining = ref(0)

const cooldownDeadlineByRoute = new Map()
let requestSeq = 0
let cooldownTimer = null
let disposed = false

const headerSubtitle = computed(() => {
  const vName = tips.value?.venueName || props.venueName || '合作考场'
  const rName = tips.value?.routeName || props.route?.routeName || '考试线路'
  return `${vName} · ${rName}`
})

function subjectHintLabel(hint) {
  if (hint === 'SUBJECT2') return '科目二场地'
  if (hint === 'SUBJECT3') return '科目三路考'
  return '综合线路'
}

function severityLabel(severity) {
  if (severity === 'HIGH') return '高风险 · 易挂科'
  if (severity === 'MEDIUM') return '中风险 · 易扣分'
  return '常规注意'
}

function severityPillClass(severity) {
  if (severity === 'HIGH') {
    return 'bg-rose-100 text-rose-700 dark:bg-rose-950/60 dark:text-rose-300'
  }
  if (severity === 'MEDIUM') {
    return 'bg-amber-100 text-amber-800 dark:bg-amber-950/60 dark:text-amber-300'
  }
  return 'bg-slate-100 text-slate-700 dark:bg-slate-800 dark:text-slate-300'
}

function pitfallCardClass(severity) {
  if (severity === 'HIGH') {
    return 'border-rose-200/90 bg-rose-50/40 dark:border-rose-900/60 dark:bg-rose-950/20'
  }
  if (severity === 'MEDIUM') {
    return 'border-amber-200/90 bg-amber-50/40 dark:border-amber-900/60 dark:bg-amber-950/20'
  }
  return 'border-border bg-card'
}

function stopCooldownTimer() {
  if (cooldownTimer !== null) {
    globalThis.clearInterval(cooldownTimer)
    cooldownTimer = null
  }
}

function syncCooldownForRoute(routeId) {
  stopCooldownTimer()
  if (routeId == null) {
    cooldownRemaining.value = 0
    return
  }
  const deadline = cooldownDeadlineByRoute.get(routeId) || 0
  const update = () => {
    const left = Math.max(0, Math.ceil((deadline - Date.now()) / 1000))
    cooldownRemaining.value = left
    if (left <= 0) {
      cooldownDeadlineByRoute.delete(routeId)
      stopCooldownTimer()
    }
  }
  update()
  if (cooldownRemaining.value > 0) {
    cooldownTimer = globalThis.setInterval(update, 1000)
  }
}

function setRouteCooldown(routeId, seconds) {
  const sec = Math.max(0, Math.ceil(Number(seconds) || 0))
  if (routeId == null || sec <= 0) return
  cooldownDeadlineByRoute.set(routeId, Date.now() + sec * 1000)
  syncCooldownForRoute(routeId)
}

async function loadTips({ forceRefresh = false } = {}) {
  const routeId = props.route?.id
  if (!routeId) return
  const seq = ++requestSeq
  loading.value = true
  error.value = ''
  if (!forceRefresh && tips.value?.routeId !== routeId) {
    tips.value = null
  }

  try {
    const res = await venueRouteTips(routeId, { forceRefresh }, { silentError: true })
    if (disposed || seq !== requestSeq || !props.open || props.route?.id !== routeId) return
    tips.value = res && typeof res === 'object' ? res : null
    if (Number(res?.cooldownRemainingSeconds) > 0) {
      setRouteCooldown(routeId, res.cooldownRemainingSeconds)
    }
  } catch (err) {
    if (disposed || seq !== requestSeq || !props.open || props.route?.id !== routeId) return
    error.value = err?.displayMessage || err?.message || '避坑清单暂时无法获取，请稍后重试'
  } finally {
    if (!disposed && seq === requestSeq) {
      loading.value = false
    }
  }
}

function handleOpenChange(nextOpen) {
  emit('update:open', Boolean(nextOpen))
}

watch(
  [() => props.open, () => props.route?.id],
  ([isOpen, routeId], [wasOpen, prevRouteId]) => {
    if (!isOpen) {
      requestSeq += 1
      loading.value = false
      stopCooldownTimer()
      return
    }
    if (routeId == null) {
      tips.value = null
      error.value = ''
      cooldownRemaining.value = 0
      return
    }
    syncCooldownForRoute(routeId)
    if (!wasOpen || routeId !== prevRouteId || tips.value?.routeId !== routeId) {
      void loadTips({ forceRefresh: false })
    }
  },
  { immediate: true },
)

onBeforeUnmount(() => {
  disposed = true
  requestSeq += 1
  stopCooldownTimer()
})

defineExpose({ loadTips, tips, loading, error, cooldownRemaining })
</script>

<template>
  <section
    data-testid="student-prep-card-panel"
    aria-label="AI 带教备课卡"
    class="rounded-xl border border-primary/20 bg-card p-4 space-y-3"
  >
    <div class="flex flex-wrap items-center justify-between gap-2">
      <div class="flex items-center gap-2 min-w-0">
        <span class="flex size-7 shrink-0 items-center justify-center rounded-lg bg-primary/10 text-primary">
          <Sparkles class="size-4" aria-hidden="true" />
        </span>
        <div class="min-w-0">
          <h3 class="text-sm font-semibold text-foreground">AI 带教备课卡</h3>
          <p class="text-[11px] text-muted-foreground">
            聚合理论薄弱项、近 14 天学时与待练预约，10 秒规划本节练车方案
          </p>
        </div>
      </div>

      <Button
        v-if="!card"
        type="button"
        size="sm"
        class="h-7 px-3 text-xs shrink-0"
        data-testid="prep-card-generate-btn"
        :disabled="loading"
        @click="generate({ forceRefresh: false })"
      >
        <Loader2 v-if="loading" class="size-3.5 animate-spin" aria-hidden="true" />
        <Sparkles v-else class="size-3.5" aria-hidden="true" />
        <span>{{ loading ? '生成中...' : '生成备课卡' }}</span>
      </Button>

      <Button
        v-else
        type="button"
        variant="outline"
        size="sm"
        class="h-7 px-2.5 text-xs shrink-0"
        data-testid="prep-card-regenerate-btn"
        :disabled="loading || cooldownRemaining > 0"
        @click="generate({ forceRefresh: true })"
      >
        <Loader2 v-if="loading" class="size-3 animate-spin" aria-hidden="true" />
        <RotateCw v-else class="size-3" aria-hidden="true" />
        <span>{{ cooldownRemaining > 0 ? `冷却中 (${cooldownRemaining}s)` : '重新生成' }}</span>
      </Button>
    </div>

    <div
      v-if="stageStaleNotice"
      data-testid="prep-card-stage-notice"
      class="rounded-lg border border-amber-200 bg-amber-50/80 px-3 py-2 text-xs text-amber-800 dark:border-amber-800/60 dark:bg-amber-950/35 dark:text-amber-200"
    >
      {{ stageStaleNotice }}
    </div>

    <div
      v-if="error"
      data-testid="prep-card-error"
      class="rounded-lg border border-destructive/30 bg-destructive/5 px-3 py-2.5 text-xs text-destructive space-y-1.5"
    >
      <p>{{ error }}</p>
      <Button
        type="button"
        variant="outline"
        size="sm"
        class="h-7 px-2.5 text-xs"
        data-testid="prep-card-retry-btn"
        @click="generate({ forceRefresh: false })"
      >
        重试
      </Button>
    </div>

    <div
      v-if="loading && !card"
      data-testid="prep-card-loading"
      class="space-y-2 rounded-lg border border-border bg-muted/30 p-3.5 text-xs text-muted-foreground"
    >
      <div class="flex items-center gap-2 font-medium text-foreground">
        <Loader2 class="size-3.5 animate-spin text-primary" aria-hidden="true" />
        <span>正在综合 {{ studentName || '该学员' }} 的理论、培训与预约画像生成备课卡…</span>
      </div>
      <div class="h-3 w-5/6 animate-pulse rounded bg-muted" />
      <div class="h-3 w-2/3 animate-pulse rounded bg-muted" />
    </div>

    <div v-if="card" data-testid="prep-card-content" class="space-y-3 text-xs">
      <!-- Readiness + Headline -->
      <div class="rounded-lg border border-border bg-muted/30 p-3 space-y-1.5">
        <div class="flex flex-wrap items-center justify-between gap-2">
          <div class="flex flex-wrap items-center gap-1.5">
            <span
              data-testid="prep-card-readiness"
              class="rounded-full px-2 py-0.5 text-[11px] font-semibold"
              :class="readinessPillClass(card.readinessLevel)"
            >
              {{ card.readinessLabel || readinessFallbackLabel(card.readinessLevel) }}
            </span>
            <span
              v-if="card.recommendedSubject"
              class="rounded-full border border-primary/25 bg-primary/8 px-2 py-0.5 text-[11px] font-medium text-primary"
            >
              建议：{{ subjectLabel(card.recommendedSubject) }} · {{ card.recommendedMinutes || 60 }} 分钟
            </span>
          </div>
          <span class="text-[11px] text-muted-foreground">
            {{ card.source === 'LLM' ? 'AI 定制' : '规则画像' }}
            <template v-if="card.cached"> · 缓存命中</template>
          </span>
        </div>
        <p class="text-sm font-medium leading-relaxed text-foreground">{{ card.headline }}</p>
      </div>

      <!-- Compact metrics grid (plain div grid, zero WsStatCard) -->
      <div v-if="card.metrics" class="grid grid-cols-2 gap-2 sm:grid-cols-4">
        <div class="rounded-lg border border-border bg-background px-2.5 py-2">
          <div class="text-[10.5px] text-muted-foreground">科一均分 / 错题</div>
          <div class="mt-0.5 font-semibold text-foreground tabular-nums">
            {{ formatMetricScore(card.metrics.subject1AvgScore) }} / {{ card.metrics.subject1WrongCount ?? 0 }} 题
          </div>
        </div>
        <div class="rounded-lg border border-border bg-background px-2.5 py-2">
          <div class="text-[10.5px] text-muted-foreground">近 14 天培训</div>
          <div class="mt-0.5 font-semibold text-foreground tabular-nums">
            {{ card.metrics.recent14dTrainingCount ?? 0 }} 次 · {{ card.metrics.recent14dTrainingHours ?? '0' }}h
          </div>
        </div>
        <div class="rounded-lg border border-border bg-background px-2.5 py-2">
          <div class="text-[10.5px] text-muted-foreground">最近实车评分</div>
          <div class="mt-0.5 font-semibold text-foreground tabular-nums">
            {{ card.metrics.latestTrainingScore != null ? `${card.metrics.latestTrainingScore} 分` : '暂无' }}
          </div>
        </div>
        <div class="rounded-lg border border-border bg-background px-2.5 py-2">
          <div class="text-[10.5px] text-muted-foreground">距上次活跃</div>
          <div class="mt-0.5 font-semibold text-foreground tabular-nums">
            {{ card.metrics.daysSinceLastActivity != null ? `${card.metrics.daysSinceLastActivity} 天` : '暂无' }}
          </div>
        </div>
      </div>

      <!-- Today focus & caution points -->
      <div class="grid grid-cols-1 gap-2.5 sm:grid-cols-2">
        <div v-if="(card.todayFocus || []).length" class="rounded-lg border border-border bg-background p-3 space-y-1.5">
          <div class="font-semibold text-foreground">本节带教重点</div>
          <ul class="space-y-1 text-muted-foreground">
            <li v-for="(item, idx) in card.todayFocus" :key="idx" class="flex items-start gap-1.5">
              <span class="mt-0.5 text-primary font-bold">•</span>
              <span>{{ item }}</span>
            </li>
          </ul>
        </div>

        <div v-if="(card.cautionPoints || []).length" class="rounded-lg border border-amber-200/80 bg-amber-50/40 dark:border-amber-900/50 dark:bg-amber-950/20 p-3 space-y-1.5">
          <div class="font-semibold text-amber-800 dark:text-amber-300">纠偏提醒</div>
          <ul class="space-y-1 text-amber-900/90 dark:text-amber-200/90">
            <li v-for="(item, idx) in card.cautionPoints" :key="idx" class="flex items-start gap-1.5">
              <span class="mt-0.5 font-bold">!</span>
              <span>{{ item }}</span>
            </li>
          </ul>
        </div>
      </div>

      <!-- Drill sequence -->
      <div v-if="(card.drillSequence || []).length" class="rounded-lg border border-border bg-background p-3 space-y-1.5">
        <div class="font-semibold text-foreground">建议课表安排</div>
        <ol class="space-y-1 text-muted-foreground">
          <li v-for="(step, idx) in card.drillSequence" :key="idx" class="flex items-start gap-2">
            <span class="mt-0.5 flex size-4 shrink-0 items-center justify-center rounded-full bg-primary/10 text-[10px] font-bold text-primary tabular-nums">
              {{ idx + 1 }}
            </span>
            <span>{{ step }}</span>
          </li>
        </ol>
      </div>

      <!-- Coach opening script + safe copy -->
      <div v-if="card.coachScript" class="rounded-lg border border-primary/20 bg-primary/5 p-3 space-y-2">
        <div class="flex items-center justify-between gap-2">
          <span class="font-semibold text-primary">课前沟通话术</span>
          <button
            type="button"
            data-testid="prep-card-copy-script"
            class="inline-flex items-center gap-1 rounded-md border border-primary/30 bg-background px-2 py-0.5 text-[11px] font-medium text-primary hover:bg-primary/10 cursor-pointer"
            @click="copyCoachScript"
          >
            <Check v-if="copied" class="size-3" aria-hidden="true" />
            <Copy v-else class="size-3" aria-hidden="true" />
            <span>{{ copied ? '已复制' : '复制话术' }}</span>
          </button>
        </div>
        <p class="leading-relaxed text-foreground">{{ card.coachScript }}</p>
        <p v-if="copyFallbackHint" data-testid="prep-card-copy-fallback" class="text-[11px] text-muted-foreground">
          {{ copyFallbackHint }}
        </p>
      </div>
    </div>

    <PassRateGaugeCard
      :student-id="studentId"
      :subject="prepPredictionSubject"
      :auto-load="false"
      :compact="true"
    />
  </section>
</template>

<script>
const cooldownDeadlineByStudent = new Map()

function pruneExpiredCooldowns(now = Date.now()) {
  if (cooldownDeadlineByStudent.size <= 200) return
  for (const [key, deadline] of cooldownDeadlineByStudent.entries()) {
    if (deadline <= now) {
      cooldownDeadlineByStudent.delete(key)
    }
  }
}
</script>

<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { Check, Copy, Loader2, RotateCw, Sparkles } from 'lucide-vue-next'
import { coachStudentPrepCard } from '@/api/copilot'
import PassRateGaugeCard from '@/components/exam/PassRateGaugeCard.vue'
import { Button } from '@/components/ui/button'

const props = defineProps({
  studentId: { type: [Number, String], required: true },
  studentName: { type: String, default: '' },
  learningStage: { type: [Number, String], default: null },
})

const loading = ref(false)
const error = ref('')
const card = ref(null)
const cooldownRemaining = ref(0)
const stageStaleNotice = ref('')
const copied = ref(false)
const copyFallbackHint = ref('')

const prepPredictionSubject = computed(() => {
  const stage = Number(props.learningStage)
  if (stage === 1) return 'SUBJECT1'
  if (stage === 2) return 'SUBJECT2'
  if (stage === 3) return 'SUBJECT3'
  if (stage >= 4) return 'SUBJECT4'
  return 'SUBJECT2'
})

let requestSeq = 0
let cooldownTimer = null
let copyResetTimer = null
let disposed = false

function readinessFallbackLabel(level) {
  if (level === 'READY') return '状态良好'
  if (level === 'HIGH_RISK') return '高风险跟进'
  return '需重点纠偏'
}

function readinessPillClass(level) {
  if (level === 'READY') {
    return 'bg-emerald-100 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300'
  }
  if (level === 'HIGH_RISK') {
    return 'bg-rose-100 text-rose-700 dark:bg-rose-950/60 dark:text-rose-300'
  }
  return 'bg-amber-100 text-amber-800 dark:bg-amber-950/60 dark:text-amber-300'
}

function subjectLabel(code) {
  return {
    SUBJECT1: '科目一',
    SUBJECT2: '科目二',
    SUBJECT3: '科目三',
    SUBJECT4: '科目四',
  }[code] || code
}

function formatMetricScore(score) {
  if (score === null || score === undefined || score === '') return '暂无'
  const num = Number(score)
  return Number.isFinite(num) ? `${num.toFixed(1)} 分` : '暂无'
}

function stopCooldownTimer() {
  if (cooldownTimer !== null) {
    globalThis.clearInterval(cooldownTimer)
    cooldownTimer = null
  }
}

function syncCooldownForStudent(sid) {
  stopCooldownTimer()
  const key = String(sid ?? '')
  if (!key) {
    cooldownRemaining.value = 0
    return
  }
  const deadline = cooldownDeadlineByStudent.get(key) || 0
  const tick = () => {
    const left = Math.max(0, Math.ceil((deadline - Date.now()) / 1000))
    cooldownRemaining.value = left
    if (left <= 0) {
      cooldownDeadlineByStudent.delete(key)
      stopCooldownTimer()
    }
  }
  tick()
  if (cooldownRemaining.value > 0) {
    cooldownTimer = globalThis.setInterval(tick, 1000)
  }
}

function recordCooldown(sid, seconds) {
  const sec = Math.max(0, Math.ceil(Number(seconds) || 0))
  const key = String(sid ?? '')
  if (!key || sec <= 0) return
  const now = Date.now()
  pruneExpiredCooldowns(now)
  cooldownDeadlineByStudent.set(key, now + sec * 1000)
  syncCooldownForStudent(sid)
}

async function generate({ forceRefresh = false } = {}) {
  const sid = props.studentId
  if (sid === null || sid === undefined || sid === '') return
  const seq = ++requestSeq
  loading.value = true
  error.value = ''
  stageStaleNotice.value = ''

  try {
    const res = await coachStudentPrepCard(sid, { forceRefresh }, { silentError: true })
    if (disposed || seq !== requestSeq || String(props.studentId) !== String(sid)) return
    card.value = res && typeof res === 'object' ? res : null
    if (Number(res?.cooldownRemainingSeconds) > 0) {
      recordCooldown(sid, res.cooldownRemainingSeconds)
    }
  } catch (err) {
    if (disposed || seq !== requestSeq || String(props.studentId) !== String(sid)) return
    error.value = err?.displayMessage || err?.message || '带教备课卡生成失败，请稍后重试'
  } finally {
    if (!disposed && seq === requestSeq) {
      loading.value = false
    }
  }
}

async function copyCoachScript() {
  const text = card.value?.coachScript
  if (!text) return
  copyFallbackHint.value = ''
  if (typeof navigator !== 'undefined' && typeof navigator.clipboard?.writeText === 'function') {
    try {
      await navigator.clipboard.writeText(text)
      copied.value = true
      if (copyResetTimer) globalThis.clearTimeout(copyResetTimer)
      copyResetTimer = globalThis.setTimeout(() => {
        copied.value = false
        copyResetTimer = null
      }, 2000)
      return
    } catch {
      // fall through to manual hint
    }
  }
  copyFallbackHint.value = '当前浏览器不支持一键复制，请手动选中上方话术文本复制'
}

watch(
  () => props.studentId,
  (nextSid) => {
    requestSeq += 1
    loading.value = false
    error.value = ''
    card.value = null
    stageStaleNotice.value = ''
    copied.value = false
    copyFallbackHint.value = ''
    syncCooldownForStudent(nextSid)
  },
  { immediate: true },
)

watch(
  () => props.learningStage,
  (nextStage, prevStage) => {
    if (prevStage === undefined || nextStage === prevStage) return
    requestSeq += 1
    loading.value = false
    if (card.value) {
      card.value = null
      stageStaleNotice.value = '学员学车阶段已变更，请重新生成最新带教备课卡。'
    }
  },
)

onBeforeUnmount(() => {
  disposed = true
  requestSeq += 1
  stopCooldownTimer()
  if (copyResetTimer) {
    globalThis.clearTimeout(copyResetTimer)
    copyResetTimer = null
  }
})

defineExpose({ generate, card, loading, error, cooldownRemaining, stageStaleNotice })
</script>

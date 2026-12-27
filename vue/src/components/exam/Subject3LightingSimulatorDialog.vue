<template>
  <Teleport v-if="open && canTeleport" to="body">
    <div
      ref="overlayRef"
      data-ws-portal=""
      data-testid="lighting-simulator-dialog"
      role="dialog"
      aria-modal="true"
      aria-labelledby="lighting-sim-title"
      class="lighting-sim-overlay fixed inset-0 flex items-center justify-center p-3 sm:p-5"
      style="z-index: 1000"
      tabindex="-1"
      @keydown="handleDialogKeydown"
    >
      <div
        data-testid="lighting-sim-backdrop"
        class="lighting-sim-backdrop fixed inset-0 bg-slate-950/55 backdrop-blur-[2px]"
        aria-hidden="true"
        @click="requestClose"
      />

      <div
        ref="panelRef"
        class="lighting-sim-panel relative z-10 flex w-full max-w-[92vw] sm:max-w-2xl max-h-[90dvh] flex-col overflow-y-auto rounded-2xl border border-border bg-card text-card-foreground shadow-2xl"
        @click.stop
      >
        <!-- Header -->
        <header class="flex items-start justify-between gap-3 border-b border-border px-5 py-4">
          <div class="min-w-0 space-y-1">
            <div class="flex flex-wrap items-center gap-2">
              <span class="inline-flex items-center gap-1 rounded-full bg-primary/10 px-2.5 py-0.5 text-[11px] font-semibold text-primary">
                162 号令实操预热
              </span>
              <span class="text-[11px] text-muted-foreground">每题限时 5 秒 · 零费用随时练</span>
            </div>
            <h2 id="lighting-sim-title" class="text-lg font-bold tracking-tight text-foreground">
              科三语音考官模拟灯光盲测
            </h2>
          </div>

          <div class="flex items-center gap-1.5 shrink-0">
            <button
              type="button"
              data-testid="lighting-sim-mute-toggle"
              class="inline-flex min-h-[36px] items-center gap-1.5 rounded-lg border border-border bg-secondary/70 px-2.5 text-xs font-medium text-foreground transition-colors hover:bg-accent cursor-pointer"
              :aria-pressed="String(muted)"
              @click="toggleMute"
            >
              <VolumeX v-if="muted || !speechSupported" class="size-3.5 text-muted-foreground" aria-hidden="true" />
              <Volume2 v-else class="size-3.5 text-primary" aria-hidden="true" />
              <span>{{ muted || !speechSupported ? '静音文字' : '语音播报' }}</span>
            </button>

            <button
              type="button"
              data-testid="lighting-sim-close"
              aria-label="关闭模拟灯光盲测"
              class="inline-flex size-9 items-center justify-center rounded-lg border border-border bg-secondary/70 text-muted-foreground transition-colors hover:bg-accent hover:text-foreground cursor-pointer"
              @click="requestClose"
            >
              <X class="size-4" aria-hidden="true" />
            </button>
          </div>
        </header>

        <!-- Polite live region ONLY for prompt and grading announcements (never for countdown) -->
        <div class="sr-only" aria-live="polite" aria-atomic="true" data-testid="lighting-sim-live">
          {{ liveAnnouncement }}
        </div>

        <!-- Body -->
        <div class="space-y-4 px-5 py-4">
          <div
            v-if="!speechSupported"
            data-testid="lighting-sim-speech-fallback-hint"
            class="rounded-lg border border-amber-200 bg-amber-50/80 px-3 py-2 text-xs text-amber-800 dark:border-amber-800/60 dark:bg-amber-950/35 dark:text-amber-200"
          >
            当前浏览器暂不支持语音合成，已自动切换为「静音文字盲测」模式，同样具备 5 秒倒计时训练。
          </div>

          <!-- IDLE: Mode selector & start -->
          <div v-if="phase === 'IDLE'" class="space-y-4">
            <div class="grid grid-cols-1 gap-3 sm:grid-cols-2" role="group" aria-label="选择盲测模式">
              <button
                v-for="m in modeList"
                :key="m.code"
                type="button"
                :data-testid="`lighting-mode-${m.code}`"
                :aria-pressed="String(selectedMode === m.code)"
                class="flex min-h-[44px] flex-col items-start gap-1 rounded-xl border p-3.5 text-left transition-colors cursor-pointer"
                :class="selectedMode === m.code
                  ? 'border-primary bg-primary/8 ring-1 ring-primary/30'
                  : 'border-border bg-muted/35 hover:bg-accent/70'"
                @click="selectedMode = m.code"
              >
                <div class="flex w-full items-center justify-between gap-2">
                  <span class="text-sm font-semibold text-foreground">{{ m.label }}</span>
                  <span class="rounded-full bg-background/80 px-2 py-0.5 text-[11px] font-medium text-primary border border-border">
                    {{ m.code === 'EXAM_5' ? '5 场景+关灯' : '12 题全考点' }}
                  </span>
                </div>
                <span class="text-xs font-medium text-muted-foreground">{{ m.subtitle }}</span>
                <span class="text-xs leading-relaxed text-muted-foreground/90">{{ m.description }}</span>
              </button>
            </div>

            <div class="rounded-xl border border-border bg-muted/30 p-3.5 text-xs leading-relaxed text-muted-foreground space-y-1.5">
              <div class="font-semibold text-foreground">考场规则提示</div>
              <p>1. 语音播报或题干出现后即可直接作答，播报结束后进入 <strong>5 秒</strong> 倒计时，超时自动判扣 100 分。</p>
              <p>2. 电脑端支持数字键 <kbd class="rounded border border-border bg-background px-1 py-0.5 font-mono text-[11px]">1</kbd>–<kbd class="rounded border border-border bg-background px-1 py-0.5 font-mono text-[11px]">5</kbd> 快速盲操。</p>
            </div>

            <div class="flex justify-end">
              <button
                type="button"
                data-testid="lighting-sim-start"
                class="inline-flex min-h-[44px] items-center justify-center gap-2 rounded-xl bg-primary px-6 text-sm font-semibold text-primary-foreground transition-colors hover:opacity-95 cursor-pointer"
                @click="startSession()"
              >
                <Play class="size-4" aria-hidden="true" />
                <span>开始模拟灯光盲测</span>
              </button>
            </div>
          </div>

          <!-- ACTIVE: SPEAKING / WAITING_ANSWER / FEEDBACK -->
          <div v-else-if="phase !== 'SUMMARY'" class="space-y-4">
            <!-- Top progress bar -->
            <div class="flex flex-wrap items-center justify-between gap-2 text-xs">
              <div class="flex items-center gap-2">
                <span class="font-semibold text-foreground tabular-nums" data-testid="lighting-sim-progress">
                  第 {{ currentIndex + 1 }} / {{ questions.length }} 项
                </span>
                <span class="rounded-full bg-secondary px-2 py-0.5 text-[11px] text-secondary-foreground">
                  {{ selectedMode === 'EXAM_5' ? '全真盲测' : '12 题强化' }}
                </span>
                <button
                  type="button"
                  data-testid="lighting-sim-toggle-hints"
                  class="rounded-full border border-border bg-background px-2 py-0.5 text-[11px] text-muted-foreground hover:text-foreground cursor-pointer"
                  @click="showActionHints = !showActionHints"
                >
                  {{ showActionHints ? '隐藏操作提示（纯盲测）' : '显示操作提示' }}
                </button>
              </div>

              <div class="flex items-center gap-3 tabular-nums">
                <span class="text-emerald-600 dark:text-emerald-400 font-medium">正确 {{ correctCount }}</span>
                <span class="text-rose-600 dark:text-rose-400 font-medium">失误 {{ wrongCount }}</span>
              </div>
            </div>

            <!-- Examiner Prompt Panel + Dashboard Lamp Indicator -->
            <div class="rounded-xl border border-border bg-muted/35 p-4 space-y-3">
              <div class="flex flex-wrap items-center justify-between gap-2">
                <span
                  data-testid="lighting-sim-phase-badge"
                  class="inline-flex items-center gap-1.5 rounded-full px-2.5 py-0.5 text-xs font-semibold"
                  :class="phaseBadgeClass"
                >
                  <span
                    class="size-2 rounded-full"
                    :class="phase === 'SPEAKING'
                      ? 'bg-blue-500 lighting-sim-pulse'
                      : phase === 'WAITING_ANSWER'
                        ? 'bg-amber-500'
                        : (currentResult && !currentResult.correct ? 'bg-rose-500' : 'bg-emerald-500')"
                  />
                  {{ phaseLabel }}
                </span>

                <!-- Countdown bar (explicitly NOT aria-live) -->
                <div
                  v-if="phase === 'WAITING_ANSWER'"
                  data-testid="lighting-sim-countdown"
                  class="flex items-center gap-2 text-xs font-semibold tabular-nums"
                  :class="remainingMs <= 2000 ? 'text-rose-600 dark:text-rose-400' : 'text-amber-700 dark:text-amber-300'"
                >
                  <span>剩余 {{ (remainingMs / 1000).toFixed(1) }}s</span>
                  <div class="h-1.5 w-24 overflow-hidden rounded-full bg-border">
                    <div
                      class="h-full rounded-full transition-[width] duration-100"
                      :class="remainingMs <= 2000 ? 'bg-rose-500' : 'bg-amber-500'"
                      :style="{ width: `${countdownPercent}%` }"
                    />
                  </div>
                </div>

                <button
                  v-else-if="phase === 'SPEAKING'"
                  type="button"
                  data-testid="lighting-sim-replay-voice"
                  class="text-xs text-primary hover:underline cursor-pointer"
                  @click="replayCurrentVoice"
                >重播语音</button>
              </div>

              <p
                data-testid="lighting-sim-prompt"
                class="text-base sm:text-lg font-bold leading-snug text-foreground"
              >
                「{{ currentQuestion?.prompt }}」
              </p>

              <!-- Minimal SVG dashboard indicator strip -->
              <div class="flex flex-wrap items-center gap-2 pt-1 text-[11px] text-muted-foreground">
                <span class="inline-flex items-center gap-1 rounded-md border border-border bg-background px-2 py-1">
                  <svg class="size-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
                    <path d="M9 6a6 6 0 0 1 0 12H5V6h4Z" />
                    <path d="M15 8l5 2M15 12l5 2M15 16l5 2" />
                  </svg>
                  <span :class="activeLampHighlight === 'LOW_BEAM' ? 'font-semibold text-emerald-600 dark:text-emerald-400' : ''">近光</span>
                </span>
                <span class="inline-flex items-center gap-1 rounded-md border border-border bg-background px-2 py-1">
                  <svg class="size-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
                    <path d="M9 6a6 6 0 0 1 0 12H5V6h4Z" />
                    <path d="M15 8h6M15 12h6M15 16h6" />
                  </svg>
                  <span :class="activeLampHighlight === 'HIGH_BEAM' ? 'font-semibold text-blue-600 dark:text-blue-400' : ''">远光</span>
                </span>
                <span class="inline-flex items-center gap-1 rounded-md border border-border bg-background px-2 py-1">
                  <svg class="size-3.5" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true">
                    <polygon points="12 4 21 19 3 19" />
                  </svg>
                  <span :class="activeLampHighlight === 'PARKING_HAZARD' ? 'font-semibold text-rose-600 dark:text-rose-400' : ''">示廓+双闪</span>
                </span>
                <span v-if="phase === 'SPEAKING'" class="ml-auto text-[11px] text-primary">
                  题干已就绪，可直接按键提前作答
                </span>
              </div>
            </div>

            <!-- 5 Lighting Action Buttons -->
            <div class="grid grid-cols-2 gap-2.5 sm:grid-cols-3" role="group" aria-label="灯光操作指令按键">
              <button
                v-for="action in LIGHTING_ACTIONS"
                :key="action.code"
                type="button"
                :data-testid="`lighting-action-${action.code}`"
                :disabled="phase === 'FEEDBACK'"
                class="flex min-h-[44px] flex-col items-start justify-center gap-0.5 rounded-xl border px-3 py-2.5 text-left transition-colors cursor-pointer disabled:cursor-default"
                :class="actionButtonClass(action.code)"
                @click="submitAnswer(action.code)"
              >
                <div class="flex w-full items-center justify-between gap-1">
                  <span class="text-xs sm:text-sm font-semibold leading-tight">{{ action.shortLabel }}</span>
                  <kbd class="hidden sm:inline-block rounded border border-border/80 bg-background/70 px-1 text-[10px] font-mono text-muted-foreground">
                    {{ action.hotkey }}
                  </kbd>
                </div>
                <span v-if="showActionHints" class="text-[11px] text-muted-foreground leading-snug">{{ action.hint }}</span>
              </button>
            </div>

            <!-- Feedback Panel -->
            <div
              v-if="phase === 'FEEDBACK' && currentResult"
              data-testid="lighting-sim-feedback"
              class="rounded-xl border p-3.5 space-y-2 text-xs"
              :class="currentResult.correct
                ? 'border-emerald-200 bg-emerald-50/80 text-emerald-900 dark:border-emerald-800/60 dark:bg-emerald-950/35 dark:text-emerald-200'
                : 'border-rose-200 bg-rose-50/80 text-rose-900 dark:border-rose-800/60 dark:bg-rose-950/35 dark:text-rose-200'"
            >
              <div class="flex flex-wrap items-center justify-between gap-2">
                <div class="font-semibold text-sm">
                  <template v-if="currentResult.correct">✓ 操作正确：{{ currentResult.expectedLabel }}</template>
                  <template v-else-if="currentResult.timedOut">✗ 操作超时（扣 100 分）· 正确操作：{{ currentResult.expectedLabel }}</template>
                  <template v-else>✗ 操作有误（扣 100 分）· 你选了「{{ currentResult.selectedLabel }}」，应为「{{ currentResult.expectedLabel }}」</template>
                </div>
                <button
                  type="button"
                  data-testid="lighting-sim-next"
                  class="inline-flex min-h-[36px] items-center gap-1 rounded-lg bg-primary px-3.5 text-xs font-semibold text-primary-foreground hover:opacity-95 cursor-pointer"
                  @click="goNextQuestion"
                >
                  <span>{{ isLastQuestion ? '查看成绩报告' : '下一条指令' }}</span>
                </button>
              </div>
              <p v-if="!currentResult.correct" class="font-medium">{{ currentResult.deductionRule }}</p>
              <p class="opacity-90">记忆技巧：{{ currentResult.tip }}</p>
            </div>
          </div>

          <!-- SUMMARY -->
          <div v-else data-testid="lighting-sim-summary" class="space-y-4">
            <div
              class="rounded-xl border p-4 flex flex-wrap items-center justify-between gap-3"
              :class="wrongCount === 0
                ? 'border-emerald-200 bg-emerald-50/80 dark:border-emerald-800/60 dark:bg-emerald-950/35'
                : 'border-amber-200 bg-amber-50/80 dark:border-amber-800/60 dark:bg-amber-950/35'"
            >
              <div class="space-y-1">
                <div class="text-base font-bold text-foreground">
                  {{ wrongCount === 0 ? '🎉 模拟灯光合格（满分通过）' : `本次出现 ${wrongCount} 处失误（实考将扣 100 分）` }}
                </div>
                <p class="text-xs text-muted-foreground tabular-nums">
                  共完成 {{ results.length }} 项指令 · 正确 {{ correctCount }} 项 · 正确率 {{ accuracyPercent }}%
                </p>
              </div>
              <div class="text-2xl font-extrabold tabular-nums" :class="wrongCount === 0 ? 'text-emerald-600 dark:text-emerald-400' : 'text-amber-700 dark:text-amber-300'">
                {{ wrongCount === 0 ? '100 分' : '0 分' }}
              </div>
            </div>

            <div v-if="wrongResults.length > 0" class="space-y-2">
              <div class="text-xs font-semibold text-foreground">本次错题复盘（{{ wrongResults.length }} 项）</div>
              <div
                v-for="(item, idx) in wrongResults"
                :key="`${item.questionId}-${idx}`"
                class="rounded-lg border border-border bg-muted/30 p-3 text-xs space-y-1"
              >
                <div class="font-semibold text-foreground">{{ item.prompt }}</div>
                <div class="flex flex-wrap items-center gap-3 text-muted-foreground">
                  <span>你的操作：<strong class="text-rose-600 dark:text-rose-400">{{ item.selectedLabel }}</strong></span>
                  <span>正确操作：<strong class="text-emerald-600 dark:text-emerald-400">{{ item.expectedLabel }}</strong></span>
                </div>
                <p class="text-muted-foreground">{{ item.tip }}</p>
              </div>
            </div>

            <div class="flex flex-wrap items-center justify-end gap-2">
              <button
                type="button"
                data-testid="lighting-sim-switch-mode"
                class="inline-flex min-h-[44px] items-center justify-center rounded-xl border border-border bg-secondary px-4 text-xs font-semibold text-secondary-foreground hover:bg-accent cursor-pointer"
                @click="switchModeAndRestart"
              >
                {{ selectedMode === 'EXAM_5' ? '挑战 12 题专项强化' : '返回全真随机盲测' }}
              </button>
              <button
                type="button"
                data-testid="lighting-sim-restart"
                class="inline-flex min-h-[44px] items-center justify-center gap-1.5 rounded-xl bg-primary px-5 text-xs font-semibold text-primary-foreground hover:opacity-95 cursor-pointer"
                @click="startSession()"
              >
                <RotateCcw class="size-3.5" aria-hidden="true" />
                <span>再来一轮</span>
              </button>
            </div>
          </div>
        </div>
      </div>
    </div>
  </Teleport>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { Play, RotateCcw, Volume2, VolumeX, X } from 'lucide-vue-next'
import {
  LIGHTING_ACTIONS,
  LIGHTING_MODES,
  buildLightingSession,
  computeSpeechFallbackMs,
  evaluateLightingAnswer,
} from '@/features/exam/subject3LightingBank'

const ANSWER_LIMIT_MS = 5000
const TICK_INTERVAL_MS = 100

const props = defineProps({
  open: { type: Boolean, default: false },
  defaultMode: { type: String, default: 'EXAM_5' },
})

const emit = defineEmits(['update:open', 'close'])

const canTeleport = typeof document !== 'undefined' && !!document.body
const modeList = [LIGHTING_MODES.EXAM_5, LIGHTING_MODES.DRILL_12]

const overlayRef = ref(null)
const panelRef = ref(null)
const selectedMode = ref(props.defaultMode === 'DRILL_12' ? 'DRILL_12' : 'EXAM_5')
const muted = ref(false)
const showActionHints = ref(selectedMode.value === 'DRILL_12')
const phase = ref('IDLE') // IDLE | SPEAKING | WAITING_ANSWER | FEEDBACK | SUMMARY
const questions = ref([])
const currentIndex = ref(0)
const results = ref([])
const currentResult = ref(null)
const remainingMs = ref(ANSWER_LIMIT_MS)
const liveAnnouncement = ref('')

let speechFallbackTimer = null
let countdownTimer = null
let countdownDeadline = 0
let speechRunToken = 0
let openerElement = null
let originalBodyOverflow = ''
let bodyOverflowLocked = false

const speechSupported = computed(() => {
  if (typeof window === 'undefined') return false
  return Boolean(
    window.speechSynthesis
    && typeof window.speechSynthesis.speak === 'function'
    && typeof window.SpeechSynthesisUtterance === 'function',
  )
})

const currentQuestion = computed(() => questions.value[currentIndex.value] || null)
const isLastQuestion = computed(() => currentIndex.value >= questions.value.length - 1)
const correctCount = computed(() => results.value.filter((r) => r.correct).length)
const wrongCount = computed(() => results.value.filter((r) => !r.correct).length)
const wrongResults = computed(() => results.value.filter((r) => !r.correct))
const accuracyPercent = computed(() =>
  results.value.length ? Math.round((correctCount.value / results.value.length) * 100) : 0,
)
const countdownPercent = computed(() =>
  Math.max(0, Math.min(100, (remainingMs.value / ANSWER_LIMIT_MS) * 100)),
)

const activeLampHighlight = computed(() => {
  if (phase.value === 'FEEDBACK' && currentResult.value) {
    return currentResult.value.expectedAction
  }
  return ''
})

const phaseLabel = computed(() => {
  if (phase.value === 'SPEAKING') return '考官语音播报中…'
  if (phase.value === 'WAITING_ANSWER') return '请在 5 秒内完成灯光操作'
  if (phase.value === 'FEEDBACK') return currentResult.value?.correct ? '操作判定：通过' : '操作判定：扣 100 分'
  return '准备就绪'
})

const phaseBadgeClass = computed(() => {
  if (phase.value === 'SPEAKING') {
    return 'bg-blue-50 text-blue-700 dark:bg-blue-950/50 dark:text-blue-300'
  }
  if (phase.value === 'WAITING_ANSWER') {
    return 'bg-amber-50 text-amber-800 dark:bg-amber-950/50 dark:text-amber-300'
  }
  return currentResult.value?.correct
    ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/50 dark:text-emerald-300'
    : 'bg-rose-50 text-rose-700 dark:bg-rose-950/50 dark:text-rose-300'
})

function actionButtonClass(code) {
  if (phase.value === 'FEEDBACK' && currentResult.value) {
    if (code === currentResult.value.expectedAction) {
      return 'border-emerald-500 bg-emerald-50/90 text-emerald-900 dark:bg-emerald-950/45 dark:text-emerald-200'
    }
    if (code === currentResult.value.selectedAction && !currentResult.value.correct) {
      return 'border-rose-500 bg-rose-50/90 text-rose-900 dark:bg-rose-950/45 dark:text-rose-200'
    }
    return 'border-border bg-muted/20 text-muted-foreground opacity-65'
  }
  return 'border-border bg-background hover:border-primary hover:bg-primary/6 text-foreground'
}

function clearTimers() {
  if (speechFallbackTimer !== null) {
    globalThis.clearTimeout(speechFallbackTimer)
    speechFallbackTimer = null
  }
  if (countdownTimer !== null) {
    globalThis.clearInterval(countdownTimer)
    countdownTimer = null
  }
}

function cancelSpeech() {
  speechRunToken += 1
  if (typeof window !== 'undefined' && typeof window.speechSynthesis?.cancel === 'function') {
    try {
      window.speechSynthesis.cancel()
    } catch {
      // ignore browser speech synthesis errors
    }
  }
}

function lockBodyScroll() {
  if (bodyOverflowLocked || typeof document === 'undefined' || document.body.style.overflow === 'hidden') return
  originalBodyOverflow = document.body.style.overflow
  document.body.style.overflow = 'hidden'
  bodyOverflowLocked = true
}

function unlockBodyScroll() {
  if (!bodyOverflowLocked || typeof document === 'undefined') return
  document.body.style.overflow = originalBodyOverflow
  originalBodyOverflow = ''
  bodyOverflowLocked = false
}

let docEscapeBound = false

function handleDocumentKeydown(event) {
  if (!props.open) return
  if (event.key === 'Escape') {
    event.preventDefault()
    event.stopPropagation()
    requestClose()
    return
  }
  const tag = String(event.target?.tagName || '').toUpperCase()
  if (tag === 'INPUT' || tag === 'TEXTAREA' || tag === 'SELECT') return
  if (
    (phase.value === 'SPEAKING' || phase.value === 'WAITING_ANSWER')
    && !event.ctrlKey
    && !event.metaKey
    && !event.altKey
  ) {
    const matched = LIGHTING_ACTIONS.find((a) => a.hotkey === event.key)
    if (matched) {
      event.preventDefault()
      event.stopPropagation()
      submitAnswer(matched.code)
    }
  }
}

function bindDocumentEscape() {
  if (docEscapeBound || typeof document === 'undefined') return
  document.addEventListener('keydown', handleDocumentKeydown)
  docEscapeBound = true
}

function unbindDocumentEscape() {
  if (!docEscapeBound || typeof document === 'undefined') return
  document.removeEventListener('keydown', handleDocumentKeydown)
  docEscapeBound = false
}

function focusFeedbackAction() {
  nextTick(() => {
    if (!props.open || phase.value !== 'FEEDBACK') return
    const target = panelRef.value?.querySelector('[data-testid="lighting-sim-next"]') || overlayRef.value
    target?.focus?.()
  })
}

function stopAndCleanup({ restoreFocus = false } = {}) {
  clearTimers()
  cancelSpeech()
  unbindDocumentEscape()
  phase.value = 'IDLE'
  currentResult.value = null
  remainingMs.value = ANSWER_LIMIT_MS
  unlockBodyScroll()
  if (restoreFocus && openerElement?.focus) {
    const target = openerElement
    openerElement = null
    nextTick(() => {
      if (target?.isConnected) target.focus()
    })
  } else {
    openerElement = null
  }
}

function requestClose() {
  stopAndCleanup({ restoreFocus: true })
  emit('update:open', false)
  emit('close')
}

function toggleMute() {
  muted.value = !muted.value
  if (muted.value && phase.value === 'SPEAKING') {
    cancelSpeech()
    clearTimers()
    enterWaitingAnswer()
  }
}

function startSession(modeOverride) {
  if (modeOverride === 'EXAM_5' || modeOverride === 'DRILL_12') {
    selectedMode.value = modeOverride
  }
  showActionHints.value = selectedMode.value === 'DRILL_12'
  clearTimers()
  cancelSpeech()
  questions.value = buildLightingSession(selectedMode.value)
  currentIndex.value = 0
  results.value = []
  currentResult.value = null
  presentCurrentQuestion()
  nextTick(() => {
    if (!props.open) return
    panelRef.value?.querySelector('[data-testid="lighting-action-LOW_BEAM"]')?.focus?.()
  })
}

function switchModeAndRestart() {
  const nextMode = selectedMode.value === 'EXAM_5' ? 'DRILL_12' : 'EXAM_5'
  startSession(nextMode)
}

function presentCurrentQuestion() {
  const q = currentQuestion.value
  if (!q) {
    phase.value = 'SUMMARY'
    return
  }
  clearTimers()
  cancelSpeech()
  currentResult.value = null
  remainingMs.value = ANSWER_LIMIT_MS
  liveAnnouncement.value = `第 ${currentIndex.value + 1} 项指令：${q.prompt}`

  if (muted.value || !speechSupported.value) {
    enterWaitingAnswer()
    return
  }

  speakQuestion(q)
}

function speakQuestion(question) {
  phase.value = 'SPEAKING'
  const token = ++speechRunToken
  const text = question.voiceText || question.prompt || ''
  const fallbackMs = computeSpeechFallbackMs(text)

  const finishSpeaking = () => {
    if (token !== speechRunToken || phase.value !== 'SPEAKING') return
    clearTimers()
    enterWaitingAnswer()
  }

  // Always arm fallback timeout so missing utterance.onend can never deadlock the exam
  speechFallbackTimer = globalThis.setTimeout(finishSpeaking, fallbackMs)

  try {
    window.speechSynthesis.cancel?.()
    const utterance = new window.SpeechSynthesisUtterance(text)
    utterance.lang = 'zh-CN'
    utterance.rate = 1
    utterance.onend = finishSpeaking
    utterance.onerror = finishSpeaking
    window.speechSynthesis.speak(utterance)
  } catch {
    finishSpeaking()
  }
}

function replayCurrentVoice() {
  const q = currentQuestion.value
  if (!q || muted.value || !speechSupported.value || phase.value !== 'SPEAKING') return
  clearTimers()
  cancelSpeech()
  speakQuestion(q)
}

function enterWaitingAnswer() {
  clearTimers()
  phase.value = 'WAITING_ANSWER'
  remainingMs.value = ANSWER_LIMIT_MS
  countdownDeadline = Date.now() + ANSWER_LIMIT_MS

  countdownTimer = globalThis.setInterval(() => {
    const left = Math.max(0, countdownDeadline - Date.now())
    remainingMs.value = left
    if (left <= 0) {
      clearTimers()
      handleTimeout()
    }
  }, TICK_INTERVAL_MS)
}

function handleTimeout() {
  if (phase.value !== 'WAITING_ANSWER') return
  const q = currentQuestion.value
  if (!q) return
  const evaluation = evaluateLightingAnswer(q, null, { timedOut: true })
  results.value = [...results.value, evaluation]
  currentResult.value = evaluation
  phase.value = 'FEEDBACK'
  liveAnnouncement.value = `操作超时，正确操作为${evaluation.expectedLabel}`
  focusFeedbackAction()
}

function submitAnswer(actionCode) {
  if (phase.value !== 'SPEAKING' && phase.value !== 'WAITING_ANSWER') return
  const q = currentQuestion.value
  if (!q) return
  clearTimers()
  cancelSpeech()
  const evaluation = evaluateLightingAnswer(q, actionCode, { timedOut: false })
  results.value = [...results.value, evaluation]
  currentResult.value = evaluation
  phase.value = 'FEEDBACK'
  liveAnnouncement.value = evaluation.correct
    ? `操作正确：${evaluation.expectedLabel}`
    : `操作有误，正确操作为${evaluation.expectedLabel}`
  focusFeedbackAction()
}

function goNextQuestion() {
  if (phase.value !== 'FEEDBACK') return
  if (isLastQuestion.value) {
    clearTimers()
    cancelSpeech()
    phase.value = 'SUMMARY'
    liveAnnouncement.value = wrongCount.value === 0
      ? '模拟灯光盲测全部通过'
      : `模拟灯光盲测结束，共 ${wrongCount.value} 处失误`
    return
  }
  currentIndex.value += 1
  presentCurrentQuestion()
  nextTick(() => {
    if (!props.open) return
    panelRef.value?.querySelector('[data-testid="lighting-action-LOW_BEAM"]')?.focus?.()
  })
}

function isFocusable(element) {
  if (
    !element?.isConnected
    || element.hidden
    || element.hasAttribute?.('disabled')
    || element.getAttribute?.('aria-disabled') === 'true'
    || element.closest?.('[hidden], [aria-hidden="true"], [inert]')
  ) {
    return false
  }
  return true
}

function handleDialogKeydown(event) {
  if (event.key === 'Escape') {
    event.preventDefault()
    event.stopPropagation()
    requestClose()
    return
  }

  // Hotkeys 1-5 during answering
  if (
    (phase.value === 'SPEAKING' || phase.value === 'WAITING_ANSWER')
    && !event.ctrlKey
    && !event.metaKey
    && !event.altKey
  ) {
    const matched = LIGHTING_ACTIONS.find((a) => a.hotkey === event.key)
    if (matched) {
      event.preventDefault()
      submitAnswer(matched.code)
      return
    }
  }

  if (event.key !== 'Tab') return
  const dialog = panelRef.value
  if (!dialog) return
  const focusables = Array.from(
    dialog.querySelectorAll('button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])'),
  ).filter(isFocusable)
  if (!focusables.length) return
  const first = focusables[0]
  const last = focusables[focusables.length - 1]
  const active = document.activeElement
  if (event.shiftKey && (active === first || !dialog.contains(active))) {
    event.preventDefault()
    last.focus?.()
  } else if (!event.shiftKey && active === last) {
    event.preventDefault()
    first.focus?.()
  }
}

watch(
  () => props.open,
  (isOpen, wasOpen) => {
    if (isOpen) {
      if (typeof document !== 'undefined') {
        openerElement = document.activeElement
      }
      lockBodyScroll()
      bindDocumentEscape()
      nextTick(() => {
        if (!props.open) return
        const target = panelRef.value?.querySelector('button') || overlayRef.value
        target?.focus?.()
      })
    } else if (wasOpen) {
      stopAndCleanup({ restoreFocus: true })
    }
  },
  { immediate: true },
)

onBeforeUnmount(() => {
  stopAndCleanup({ restoreFocus: false })
})

defineExpose({
  startSession,
  submitAnswer,
  goNextQuestion,
  stopAndCleanup,
  phase,
  questions,
  currentIndex,
  remainingMs,
  muted,
})
</script>

<style scoped>
.lighting-sim-pulse {
  animation: lightingSimPulse 1.2s ease-in-out infinite;
}

@keyframes lightingSimPulse {
  0%, 100% { opacity: 1; transform: scale(1); }
  50% { opacity: 0.45; transform: scale(0.85); }
}

@media (prefers-reduced-motion: reduce) {
  .lighting-sim-pulse {
    animation: none;
  }

  .lighting-sim-backdrop {
    backdrop-filter: none;
  }

  .lighting-sim-panel,
  .lighting-sim-panel * {
    transition: none !important;
  }
}
</style>

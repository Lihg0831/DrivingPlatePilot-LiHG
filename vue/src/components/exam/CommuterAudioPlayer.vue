<template>
  <section
    data-testid="commuter-audio-player"
    aria-label="通勤语音听题与 AI 口诀播报"
    class="rounded-2xl border border-border bg-card p-4 sm:p-5 text-card-foreground shadow-2xs space-y-4"
  >
    <div class="flex flex-wrap items-center justify-between gap-2">
      <div class="flex items-center gap-2 min-w-0">
        <span class="inline-flex size-9 shrink-0 items-center justify-center rounded-xl bg-primary/10 text-primary">
          <Headphones class="size-4.5" aria-hidden="true" />
        </span>
        <div class="min-w-0">
          <h3 class="text-sm sm:text-base font-bold text-foreground truncate">
            通勤语音听题 · 口诀连播
          </h3>
          <p class="text-xs text-muted-foreground truncate">
            {{ currentItem ? `第 ${safeIndex + 1} / ${questions.length} 题` : '暂无可播报题目' }}
            <span v-if="isPlaying" class="ml-1.5 text-primary font-medium">
              {{ muted || !speechSupported ? '· 静音文字节奏推进中' : '· 正在语音播报' }}
            </span>
          </p>
        </div>
      </div>

      <div class="flex flex-wrap items-center gap-1.5">
        <button
          type="button"
          data-testid="audio-mode-toggle"
          class="inline-flex min-h-[36px] items-center gap-1 rounded-lg border border-border bg-secondary/70 px-2.5 text-xs font-medium text-foreground hover:bg-accent cursor-pointer"
          @click="togglePlayMode"
        >
          <span>{{ playMode === 'FULL' ? '全题+口诀' : '纯口诀速听' }}</span>
        </button>

        <button
          type="button"
          data-testid="audio-rate-toggle"
          class="inline-flex min-h-[36px] items-center rounded-lg border border-border bg-secondary/70 px-2.5 text-xs font-semibold tabular-nums text-foreground hover:bg-accent cursor-pointer"
          @click="cycleRate"
        >
          {{ rate }}x
        </button>

        <button
          type="button"
          data-testid="audio-mute-toggle"
          :aria-pressed="String(muted)"
          class="inline-flex min-h-[36px] items-center gap-1 rounded-lg border border-border bg-secondary/70 px-2.5 text-xs font-medium text-foreground hover:bg-accent cursor-pointer"
          @click="toggleMute"
        >
          <VolumeX v-if="muted || !speechSupported" class="size-3.5 text-muted-foreground" aria-hidden="true" />
          <Volume2 v-else class="size-3.5 text-primary" aria-hidden="true" />
          <span>{{ muted || !speechSupported ? '静音文字' : '语音开启' }}</span>
        </button>
      </div>
    </div>

    <div
      v-if="!speechSupported"
      data-testid="audio-speech-fallback-hint"
      class="rounded-xl border border-amber-200 bg-amber-50/80 px-3 py-2 text-xs text-amber-800 dark:border-amber-800/60 dark:bg-amber-950/35 dark:text-amber-200"
    >
      当前环境不支持原生语音合成，已自动降级为「静音文字随行滚动 + 节奏推进」模式。
    </div>

    <div
      v-if="currentItem"
      data-testid="audio-script-card"
      class="rounded-xl border border-border/80 bg-muted/35 p-3.5 sm:p-4 space-y-2.5"
    >
      <div class="flex flex-wrap items-center justify-between gap-2 text-xs">
        <span class="rounded-full bg-primary/10 px-2.5 py-0.5 font-semibold text-primary">
          {{ playMode === 'MNEMONIC_ONLY' ? '速记口诀精华' : '完整听题文稿' }}
        </span>
        <span v-if="currentItem.answer" class="font-semibold text-emerald-600 dark:text-emerald-400">
          正确答案：{{ currentItem.answer }}
        </span>
      </div>

      <p class="text-sm font-semibold leading-relaxed text-foreground">
        {{ currentItem.title }}
      </p>

      <div
        v-if="playMode === 'FULL' && optionLines.length"
        class="grid grid-cols-1 gap-1 sm:grid-cols-2 text-xs text-muted-foreground"
      >
        <div v-for="opt in optionLines" :key="opt.key" class="rounded-lg bg-background/75 px-2.5 py-1.5 border border-border/60">
          <strong class="text-foreground mr-1">{{ opt.key }}.</strong>{{ opt.text }}
        </div>
      </div>

      <div
        v-if="resolvedMnemonic"
        data-testid="audio-mnemonic-box"
        class="rounded-lg border border-primary/25 bg-primary/5 px-3 py-2 text-xs leading-relaxed text-foreground"
      >
        <span class="font-semibold text-primary">速记口诀：</span>{{ resolvedMnemonic }}
      </div>
    </div>

    <div class="flex flex-wrap items-center justify-between gap-2 pt-1">
      <div class="flex items-center gap-2">
        <button
          type="button"
          data-testid="audio-prev-btn"
          :disabled="!questions.length || safeIndex <= 0"
          class="inline-flex min-h-[44px] items-center gap-1 rounded-xl border border-border bg-background px-3.5 text-xs font-semibold text-foreground hover:bg-accent disabled:opacity-45 cursor-pointer disabled:cursor-not-allowed"
          @click="prevItem"
        >
          <SkipBack class="size-4" aria-hidden="true" />
          <span>上一题</span>
        </button>

        <button
          type="button"
          data-testid="audio-play-btn"
          :disabled="!questions.length"
          class="inline-flex min-h-[44px] items-center gap-1.5 rounded-xl bg-primary px-5 text-xs sm:text-sm font-semibold text-primary-foreground hover:opacity-95 disabled:opacity-45 cursor-pointer disabled:cursor-not-allowed"
          @click="togglePlay"
        >
          <Pause v-if="isPlaying" class="size-4" aria-hidden="true" />
          <Play v-else class="size-4" aria-hidden="true" />
          <span>{{ isPlaying ? '暂停播报' : '开始听题' }}</span>
        </button>

        <button
          type="button"
          data-testid="audio-next-btn"
          :disabled="!questions.length || safeIndex >= questions.length - 1"
          class="inline-flex min-h-[44px] items-center gap-1 rounded-xl border border-border bg-background px-3.5 text-xs font-semibold text-foreground hover:bg-accent disabled:opacity-45 cursor-pointer disabled:cursor-not-allowed"
          @click="nextItem"
        >
          <span>下一题</span>
          <SkipForward class="size-4" aria-hidden="true" />
        </button>
      </div>

      <label class="inline-flex min-h-[44px] items-center gap-2 text-xs text-muted-foreground cursor-pointer select-none">
        <input
          v-model="autoPlayNext"
          type="checkbox"
          data-testid="audio-auto-advance"
          class="size-4 accent-primary rounded"
        />
        <span>自动连播下一题</span>
      </label>
    </div>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { Headphones, Pause, Play, SkipBack, SkipForward, Volume2, VolumeX } from 'lucide-vue-next'

const RATE_OPTIONS = [0.9, 1.0, 1.25]

const props = defineProps({
  questions: { type: Array, default: () => [] },
  currentIndex: { type: Number, default: 0 },
  autoAdvance: { type: Boolean, default: true },
})

const emit = defineEmits(['update:currentIndex', 'spoken-item', 'playback-change'])

const isPlaying = ref(false)
const muted = ref(false)
const rate = ref(1.0)
const playMode = ref('FULL') // FULL | MNEMONIC_ONLY
const autoPlayNext = ref(props.autoAdvance)

let fallbackTimer = null
let runToken = 0

const speechSupported = computed(() => {
  if (typeof window === 'undefined') return false
  return Boolean(
    window.speechSynthesis
    && typeof window.speechSynthesis.speak === 'function'
    && typeof window.SpeechSynthesisUtterance === 'function',
  )
})

const safeIndex = computed(() => {
  const len = props.questions.length
  if (!len) return 0
  return Math.max(0, Math.min(len - 1, Number(props.currentIndex) || 0))
})

const currentItem = computed(() => props.questions[safeIndex.value] || null)

const optionLines = computed(() => {
  const q = currentItem.value
  if (!q) return []
  return ['A', 'B', 'C', 'D']
    .map((key) => ({ key, text: q[`option${key}`] }))
    .filter((item) => Boolean(item.text))
})

const resolvedMnemonic = computed(() => {
  const q = currentItem.value
  if (!q) return ''
  return String(q.mnemonic || q.mnemonicHint || q.analysis || '').trim()
})

function buildSpeechText(q) {
  if (!q) return ''
  if (playMode.value === 'MNEMONIC_ONLY') {
    const tip = q.mnemonic || q.mnemonicHint || q.analysis || `答案选 ${q.answer || ''}`
    return `${q.title}。速记口诀：${tip}`
  }
  const opts = ['A', 'B', 'C', 'D']
    .map((key) => (q[`option${key}`] ? `${key}，${q[`option${key}`]}` : ''))
    .filter(Boolean)
    .join('。')
  const ans = q.answer ? `正确答案是 ${q.answer}。` : ''
  const tip = q.mnemonic || q.mnemonicHint || q.analysis || ''
  return [q.title, opts, ans, tip ? `解析口诀：${tip}` : ''].filter(Boolean).join(' ')
}

function computeAudioFallbackMs(text, playbackRate = 1.0) {
  const base = Math.min(12000, Math.max(4500, String(text || '').length * 200))
  return Math.round(base / Math.max(0.75, playbackRate))
}

function clearFallbackTimer() {
  if (fallbackTimer !== null) {
    globalThis.clearTimeout(fallbackTimer)
    fallbackTimer = null
  }
}

function cancelSpeech() {
  runToken += 1
  if (typeof window !== 'undefined' && typeof window.speechSynthesis?.cancel === 'function') {
    try {
      window.speechSynthesis.cancel()
    } catch {
      // ignore
    }
  }
}

function stopPlayback() {
  clearFallbackTimer()
  cancelSpeech()
  isPlaying.value = false
  emit('playback-change', false)
}

function handleItemFinished(token) {
  if (token !== runToken || !isPlaying.value) return
  clearFallbackTimer()
  const finishedItem = currentItem.value
  if (finishedItem) {
    emit('spoken-item', finishedItem)
  }
  if (autoPlayNext.value && safeIndex.value < props.questions.length - 1) {
    const nextIdx = safeIndex.value + 1
    emit('update:currentIndex', nextIdx)
    // Wait a tick or speak next directly using explicit question
    globalThis.setTimeout(() => {
      if (token === runToken && isPlaying.value) {
        speakQuestion(props.questions[nextIdx])
      }
    }, 50)
  } else {
    isPlaying.value = false
    emit('playback-change', false)
  }
}

function speakQuestion(item = currentItem.value) {
  if (!item) {
    stopPlayback()
    return
  }
  clearFallbackTimer()
  cancelSpeech()
  const token = ++runToken
  isPlaying.value = true
  emit('playback-change', true)

  const text = buildSpeechText(item)
  const fallbackMs = computeAudioFallbackMs(text, rate.value)

  // Always schedule fallback timer so hung Web Speech onend or silent text mode advances reliably
  fallbackTimer = globalThis.setTimeout(() => {
    handleItemFinished(token)
  }, fallbackMs)

  if (muted.value || !speechSupported.value) {
    return
  }

  try {
    const utterance = new window.SpeechSynthesisUtterance(text)
    utterance.lang = 'zh-CN'
    utterance.rate = rate.value
    utterance.onend = () => handleItemFinished(token)
    utterance.onerror = () => handleItemFinished(token)
    window.speechSynthesis.speak(utterance)
  } catch {
    // fallback timer remains armed for graceful text progression
  }
}

function togglePlay() {
  if (isPlaying.value) {
    stopPlayback()
  } else {
    speakQuestion(currentItem.value)
  }
}

function prevItem() {
  if (safeIndex.value <= 0) return
  const nextIdx = safeIndex.value - 1
  emit('update:currentIndex', nextIdx)
  if (isPlaying.value) {
    speakQuestion(props.questions[nextIdx])
  }
}

function nextItem() {
  if (safeIndex.value >= props.questions.length - 1) return
  const nextIdx = safeIndex.value + 1
  emit('update:currentIndex', nextIdx)
  if (isPlaying.value) {
    speakQuestion(props.questions[nextIdx])
  }
}

function toggleMute() {
  muted.value = !muted.value
  if (isPlaying.value) {
    speakQuestion(currentItem.value)
  }
}

function togglePlayMode() {
  playMode.value = playMode.value === 'FULL' ? 'MNEMONIC_ONLY' : 'FULL'
  if (isPlaying.value) {
    speakQuestion(currentItem.value)
  }
}

function cycleRate() {
  const idx = RATE_OPTIONS.indexOf(rate.value)
  rate.value = RATE_OPTIONS[(idx + 1) % RATE_OPTIONS.length]
  if (isPlaying.value) {
    speakQuestion(currentItem.value)
  }
}

watch(
  () => props.questions.length,
  (len) => {
    if (!len && isPlaying.value) {
      stopPlayback()
    }
  },
)

onBeforeUnmount(() => {
  stopPlayback()
})

defineExpose({
  isPlaying,
  muted,
  rate,
  playMode,
  speechSupported,
  togglePlay,
  stopPlayback,
  speakQuestion,
  buildSpeechText,
  computeAudioFallbackMs,
})
</script>

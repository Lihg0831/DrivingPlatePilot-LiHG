<template>
  <div
    data-testid="training-comment-ai-helper"
    class="rounded-xl border border-primary/20 bg-primary/4 p-3 space-y-2.5"
  >
    <div class="flex flex-wrap items-center justify-between gap-2">
      <div class="flex items-center gap-1.5">
        <Sparkles class="size-3.5 text-primary shrink-0" aria-hidden="true" />
        <span class="text-xs font-semibold text-foreground">AI 评语快捷助手</span>
        <span class="text-[11px] text-muted-foreground tabular-nums">
          已选 {{ selectedTags.length }}/8
        </span>
      </div>

      <div class="flex items-center gap-1" role="group" aria-label="评语语气">
        <button
          v-for="item in TONE_OPTIONS"
          :key="item.value"
          type="button"
          :data-testid="`ai-comment-tone-${item.value}`"
          :aria-pressed="String(tone === item.value)"
          class="rounded-md border px-2 py-0.5 text-[11px] font-medium transition-colors cursor-pointer"
          :class="tone === item.value
            ? 'border-primary bg-primary text-primary-foreground'
            : 'border-border bg-background text-muted-foreground hover:text-foreground'"
          @click="tone = item.value"
        >
          {{ item.label }}
        </button>
      </div>
    </div>

    <!-- Subject-specific quick tags (independent aria-label, zero WsStatusBadge) -->
    <div role="group" aria-label="实操快捷标签" class="flex flex-wrap gap-1.5">
      <button
        v-for="tag in availableTags"
        :key="tag"
        type="button"
        :data-testid="`ai-comment-tag-${tag}`"
        :aria-pressed="String(selectedTags.includes(tag))"
        class="rounded-full border px-2.5 py-0.5 text-[11px] font-medium transition-colors cursor-pointer"
        :class="selectedTags.includes(tag)
          ? 'border-primary bg-primary/15 text-primary'
          : 'border-border bg-background text-muted-foreground hover:border-primary/40 hover:text-foreground'"
        @click="toggleTag(tag)"
      >
        {{ selectedTags.includes(tag) ? `✓ ${tag}` : `+ ${tag}` }}
      </button>
    </div>

    <div class="flex flex-col gap-2 sm:flex-row sm:items-center">
      <input
        v-model="rawNotes"
        type="text"
        maxlength="200"
        data-testid="ai-comment-raw-notes"
        aria-label="补充课堂观察备注"
        placeholder="可选：补充课堂细节，例如“右倒库后视镜压线偏早”"
        class="h-8 flex-1 rounded-lg border border-border bg-background px-2.5 text-xs text-foreground outline-none focus-visible:ring-2 focus-visible:ring-primary"
      />
      <Button
        type="button"
        size="sm"
        class="h-8 shrink-0 px-3 text-xs"
        data-testid="ai-comment-expand-btn"
        :disabled="expanding"
        @click="handleExpand"
      >
        <Loader2 v-if="expanding" class="size-3.5 animate-spin" aria-hidden="true" />
        <Sparkles v-else class="size-3.5" aria-hidden="true" />
        <span>{{ expanding ? '生成中...' : 'AI 扩写评语' }}</span>
      </Button>
    </div>

    <p v-if="errorMsg" data-testid="ai-comment-error" class="text-[11px] text-destructive">
      {{ errorMsg }}
    </p>

    <div
      v-if="lastResult && lastResult.nextFocus?.length"
      data-testid="ai-comment-next-focus"
      class="rounded-lg border border-border/80 bg-background/80 px-2.5 py-2 space-y-1 text-[11px]"
    >
      <div class="flex items-center justify-between gap-2">
        <span class="font-semibold text-foreground">下次练车建议重点</span>
        <span class="text-[10px] text-muted-foreground">
          {{ lastResult.source === 'LLM' ? 'AI 润色' : '规范模板' }}
        </span>
      </div>
      <ul class="space-y-0.5 text-muted-foreground">
        <li v-for="(item, idx) in lastResult.nextFocus" :key="idx">
          {{ idx + 1 }}. {{ item }}
        </li>
      </ul>
    </div>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { Loader2, Sparkles } from 'lucide-vue-next'
import { coachTrainingCommentExpand } from '@/api/copilot'
import { Button } from '@/components/ui/button'

const TAG_BANK = Object.freeze({
  SUBJECT2: [
    '倒库点位稳',
    '倒库易压线',
    '侧方位顺畅',
    '半坡起步防熄火',
    '直角转弯压角',
    '曲线行驶平稳',
    '离合半联动需稳',
    '车速控制偏快',
  ],
  SUBJECT3: [
    '直线行驶稳',
    '变道打灯足3秒',
    '路口减速观察好',
    '靠边30cm精准',
    '模拟灯光熟练',
    '档位速度不匹配',
    '起步细节易漏',
    '路口观察不足',
  ],
})

const TONE_OPTIONS = Object.freeze([
  { value: 'BALANCED', label: '客观平衡' },
  { value: 'ENCOURAGING', label: '鼓励肯定' },
  { value: 'STRICT', label: '严格纠偏' },
])

const props = defineProps({
  subjectType: { type: String, default: 'SUBJECT2' },
  studentId: { type: [Number, String], default: null },
  score: { type: [Number, String], default: null },
  durationHours: { type: [Number, String], default: null },
  resetGeneration: { type: Number, default: 0 },
})

const emit = defineEmits(['apply-comment'])

const selectedTags = ref([])
const tone = ref('BALANCED')
const rawNotes = ref('')
const expanding = ref(false)
const errorMsg = ref('')
const lastResult = ref(null)

let localRequestId = 0
let disposed = false

const availableTags = computed(() => TAG_BANK[props.subjectType] || TAG_BANK.SUBJECT2)

watch(
  () => props.subjectType,
  () => {
    const valid = new Set(availableTags.value)
    selectedTags.value = selectedTags.value.filter((tag) => valid.has(tag))
    errorMsg.value = ''
  },
)

watch(
  () => props.resetGeneration,
  () => {
    resetState()
  },
)

function toggleTag(tag) {
  errorMsg.value = ''
  if (selectedTags.value.includes(tag)) {
    selectedTags.value = selectedTags.value.filter((t) => t !== tag)
    return
  }
  if (selectedTags.value.length >= 8) {
    errorMsg.value = '最多选择 8 个快捷标签'
    return
  }
  selectedTags.value = [...selectedTags.value, tag]
}

function toFiniteNumber(val) {
  if (val === null || val === undefined || val === '') return undefined
  const num = Number(val)
  return Number.isFinite(num) ? num : undefined
}

async function handleExpand() {
  if (expanding.value) return
  const trimmedNotes = rawNotes.value.trim()
  if (selectedTags.value.length === 0 && !trimmedNotes) {
    errorMsg.value = '请至少选择 1 个快捷标签或填写补充备注'
    return
  }

  const reqId = ++localRequestId
  expanding.value = true
  errorMsg.value = ''

  const payload = {
    subjectType: props.subjectType === 'SUBJECT3' ? 'SUBJECT3' : 'SUBJECT2',
    tone: tone.value,
    tags: [...selectedTags.value],
  }
  const sid = toFiniteNumber(props.studentId)
  if (sid !== undefined) payload.studentId = sid
  const sc = toFiniteNumber(props.score)
  if (sc !== undefined && sc >= 0 && sc <= 100) payload.score = sc
  const dur = toFiniteNumber(props.durationHours)
  if (dur !== undefined && dur > 0 && dur <= 12) payload.durationHours = dur
  if (trimmedNotes) payload.rawNotes = trimmedNotes

  try {
    const res = await coachTrainingCommentExpand(payload, { silentError: true })
    if (disposed || reqId !== localRequestId) return
    const content = String(res?.content || '').trim()
    const nextFocus = Array.isArray(res?.nextFocus) ? res.nextFocus : []
    const imMessageDraft = String(res?.imMessageDraft || '').trim()
    const source = res?.source || 'FALLBACK'
    lastResult.value = { content, nextFocus, imMessageDraft, source }
    emit('apply-comment', { content, nextFocus, imMessageDraft, source })
  } catch (err) {
    if (disposed || reqId !== localRequestId) return
    errorMsg.value = err?.displayMessage || err?.message || '评语生成失败，请稍后重试'
  } finally {
    if (!disposed && reqId === localRequestId) {
      expanding.value = false
    }
  }
}

function cancelPending() {
  localRequestId += 1
  expanding.value = false
}

function resetState() {
  cancelPending()
  selectedTags.value = []
  tone.value = 'BALANCED'
  rawNotes.value = ''
  errorMsg.value = ''
  lastResult.value = null
}

onBeforeUnmount(() => {
  disposed = true
  cancelPending()
})

defineExpose({
  resetState,
  cancelPending,
  selectedTags,
  tone,
  rawNotes,
  expanding,
  lastResult,
})
</script>

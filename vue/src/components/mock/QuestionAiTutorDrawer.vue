<template>
  <section
    v-if="open"
    class="tutor-drawer"
    data-testid="question-ai-tutor-drawer"
    aria-label="AI 秒懂解析"
    aria-live="polite"
  >
    <header class="tutor-header">
      <div class="tutor-title-group">
        <span class="tutor-spark" aria-hidden="true">✨</span>
        <strong class="tutor-title">AI 秒懂解析</strong>
        <span
          v-if="cached || meta?.cacheHit"
          class="tutor-pill tutor-pill--cache"
          data-testid="tutor-cache-badge"
        >
          秒开缓存
        </span>
        <span
          v-if="answerContrastText"
          class="tutor-pill"
          :class="answerContrastToneClass"
          data-testid="tutor-contrast-badge"
        >
          {{ answerContrastText }}
        </span>
        <span
          v-if="meta?.chapter"
          class="tutor-pill tutor-pill--neutral"
          data-testid="tutor-chapter-badge"
        >
          {{ meta.chapter }}
        </span>
      </div>

      <div class="tutor-actions">
        <button
          v-if="streaming"
          type="button"
          class="tutor-icon-btn"
          data-testid="tutor-stop-btn"
          @click="handleStop"
        >
          停止
        </button>
        <button
          v-else
          type="button"
          class="tutor-icon-btn"
          data-testid="tutor-refresh-btn"
          @click="startInitialStream({ refresh: hasLoaded })"
        >
          {{ hasLoaded ? '重新生成' : '开始解析' }}
        </button>
        <button
          type="button"
          class="tutor-icon-btn"
          data-testid="tutor-close-btn"
          aria-label="收起 AI 秒懂解析"
          @click="handleClose"
        >
          收起
        </button>
      </div>
    </header>

    <div v-if="error" class="tutor-error" data-testid="tutor-error" role="alert">
      <p>{{ error }}</p>
      <button
        v-if="!isSimulationBlocked"
        type="button"
        class="tutor-retry-btn"
        data-testid="tutor-retry-btn"
        @click="startInitialStream({ refresh: false })"
      >
        重试
      </button>
    </div>

    <div v-else class="tutor-body">
      <div
        v-if="streaming && !initialContent"
        class="tutor-skeleton"
        data-testid="tutor-loading"
      >
        <span class="tutor-pulse-dot" aria-hidden="true" />
        <span>正在结合交规条文与本题选项为您剖析…</span>
      </div>

      <div
        v-if="initialHtml"
        class="tutor-markdown"
        data-testid="tutor-initial-answer"
        v-html="initialHtml"
      />

      <p v-if="degraded" class="tutor-degraded-note" data-testid="tutor-degraded-note">
        当前已根据题库解析与交规资料为您整理基础速查要点。
      </p>

      <details
        v-if="ragEvidenceList.length"
        class="tutor-rag-details"
        data-testid="tutor-rag-evidence"
      >
        <summary class="tutor-rag-summary">
          参考交规依据（{{ ragEvidenceList.length }} 条）
        </summary>
        <ul class="tutor-rag-list">
          <li v-for="(item, idx) in ragEvidenceList" :key="`${item.title || 'rag'}-${idx}`" class="tutor-rag-item">
            <strong class="tutor-rag-title">{{ item.title || '交规参考条文' }}</strong>
            <p v-if="item.snippet" class="tutor-rag-snippet">{{ item.snippet }}</p>
          </li>
        </ul>
      </details>

      <section
        v-if="similarList.length"
        class="tutor-similar"
        data-testid="tutor-similar-section"
        aria-label="同类相似题预览"
      >
        <div class="tutor-similar-head">
          <span class="tutor-similar-title">举一反三 · 同类相似题预览</span>
          <button
            v-if="canPracticeSimilar"
            type="button"
            class="tutor-similar-cta"
            data-testid="tutor-practice-similar-btn"
            @click="emitPracticeSimilar"
          >
            🎯 练同类相似题（10 题）
          </button>
        </div>
        <div class="tutor-similar-chips">
          <div
            v-for="item in similarList"
            :key="item.id"
            class="tutor-similar-chip"
            data-testid="tutor-similar-chip"
          >
            <span class="tutor-similar-chip-text" :title="item.title">{{ item.title }}</span>
            <span class="tutor-similar-chip-source">
              {{ item.matchSource === 'VECTOR' ? '语义相似' : '同章变体' }}
            </span>
          </div>
        </div>
      </section>

      <div v-if="followUps.length" class="tutor-followups" data-testid="tutor-followups">
        <div
          v-for="turn in followUps"
          :key="turn.id"
          class="tutor-turn"
          data-testid="tutor-followup-turn"
        >
          <div class="tutor-user-bubble">
            <span class="tutor-role-tag">追问</span>
            <span>{{ turn.question }}</span>
          </div>
          <div class="tutor-assistant-bubble">
            <div v-if="turn.streaming && !turn.answer" class="tutor-skeleton tutor-skeleton--inline">
              <span class="tutor-pulse-dot" aria-hidden="true" />
              <span>正在思考回答…</span>
            </div>
            <div v-else-if="turn.error" class="tutor-turn-error" role="alert">
              {{ turn.error }}
            </div>
            <div
              v-else-if="turn.answer"
              class="tutor-markdown"
              v-html="renderSafeMarkdown(turn.answer)"
            />
          </div>
        </div>
      </div>

      <form
        v-if="showFollowUpForm"
        class="tutor-followup-form"
        data-testid="tutor-followup-form"
        @submit.prevent="submitFollowUp"
      >
        <input
          v-model="followUpInput"
          type="text"
          class="tutor-followup-input"
          data-testid="tutor-followup-input"
          maxlength="200"
          :disabled="followUpDisabled"
          :placeholder="followUpPlaceholder"
          aria-label="围绕本题继续追问"
        />
        <button
          type="submit"
          class="tutor-followup-submit"
          data-testid="tutor-followup-submit"
          :disabled="followUpDisabled || !followUpInput.trim()"
        >
          发送追问
        </button>
      </form>
    </div>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onDeactivated, ref, watch } from 'vue'
import { streamExamQuestionTutor } from '@/api/ai'
import { renderSafeMarkdown } from '@/features/agent/safeMarkdown'

const MAX_FOLLOW_UP_CHARS = 200
const MAX_HISTORY_ITEM_CHARS = 800
const MAX_HISTORY_ENTRIES = 6

const props = defineProps({
  question: { type: Object, default: () => ({}) },
  userAnswer: { type: [String, Array], default: '' },
  sourceContext: { type: String, default: 'PRACTICE_FEEDBACK' },
  sessionId: { type: String, default: '' },
  examId: { type: Number, default: null },
  guest: { type: Boolean, default: false },
  identityKey: { type: [String, Number], default: '' },
  open: { type: Boolean, default: false },
})

const emit = defineEmits(['update:open', 'practice-similar'])

const meta = ref(null)
const initialContent = ref('')
const cached = ref(false)
const degraded = ref(false)
const streaming = ref(false)
const hasLoaded = ref(false)
const error = ref('')
const errorCode = ref('')
const remainingFollowUps = ref(3)
const followUps = ref([])
const followUpInput = ref('')

let activeController = null
let streamSeq = 0
let turnUid = 0

function normalizeAnswerValue(raw) {
  if (Array.isArray(raw)) {
    return [...new Set(raw.map((v) => String(v ?? '').trim().toUpperCase()).filter(Boolean))]
      .sort()
      .join('')
  }
  return String(raw ?? '').trim().toUpperCase()
}

function truncateText(text, maxChars) {
  const chars = Array.from(String(text || '').trim())
  return chars.length > maxChars ? chars.slice(0, maxChars).join('') : chars.join('')
}

const normalizedUserAnswer = computed(() => normalizeAnswerValue(props.userAnswer))
const initialHtml = computed(() => renderSafeMarkdown(initialContent.value))
const ragEvidenceList = computed(() => (Array.isArray(meta.value?.ragEvidence) ? meta.value.ragEvidence : []))
const similarList = computed(() => (Array.isArray(meta.value?.similarQuestions) ? meta.value.similarQuestions : []))
const canPracticeSimilar = computed(
  () => props.sourceContext === 'EXAM_RESULT' || props.sourceContext === 'WRONG_BOOK',
)
const isSimulationBlocked = computed(
  () => errorCode.value === 'EXAM_TUTOR_FORBIDDEN_DURING_SIMULATION',
)

const answerContrastText = computed(() => {
  if (!meta.value) return ''
  const correct = meta.value.correctAnswer || ''
  const chosen = meta.value.userAnswer || normalizedUserAnswer.value
  if (meta.value.isCorrect === true && correct) return `答对巩固 · 正确 ${correct}`
  if (chosen && correct && chosen !== correct) return `误选 ${chosen} → 正确 ${correct}`
  if (correct) return `正确答案 ${correct}`
  return ''
})

const answerContrastToneClass = computed(() => {
  if (!meta.value) return 'tutor-pill--neutral'
  const correct = meta.value.correctAnswer || ''
  const chosen = meta.value.userAnswer || normalizedUserAnswer.value
  if (chosen && correct && chosen !== correct) return 'tutor-pill--danger'
  return 'tutor-pill--good'
})

const showFollowUpForm = computed(
  () => !isSimulationBlocked.value && (Boolean(initialContent.value) || followUps.value.length > 0),
)

const followUpDisabled = computed(
  () => streaming.value || remainingFollowUps.value <= 0 || isSimulationBlocked.value,
)

const followUpPlaceholder = computed(() => {
  if (remainingFollowUps.value <= 0) return '本题已达 3 轮追问上限'
  return `围绕本题继续追问，如“为什么不能选这个？”（还可追问 ${remainingFollowUps.value} 轮）`
})

function abortActive() {
  streamSeq += 1
  if (activeController) {
    activeController.abort()
    activeController = null
  }
  streaming.value = false
  if (!initialContent.value && !meta.value && !error.value) {
    hasLoaded.value = false
  }
  followUps.value.forEach((turn) => {
    if (turn.streaming) turn.streaming = false
  })
}

function resetState() {
  meta.value = null
  initialContent.value = ''
  cached.value = false
  degraded.value = false
  hasLoaded.value = false
  error.value = ''
  errorCode.value = ''
  remainingFollowUps.value = 3
  followUps.value = []
  followUpInput.value = ''
}

function buildBasePayload(extra = {}) {
  const payload = {
    questionId: props.question?.id,
    sourceContext: props.sourceContext,
    userAnswer: normalizedUserAnswer.value,
    followUpQuestion: null,
    history: [],
    refresh: false,
    ...extra,
  }
  if (props.sessionId) payload.sessionId = props.sessionId
  if (props.examId != null) payload.examId = props.examId
  return payload
}

async function startInitialStream({ refresh = false } = {}) {
  if (!props.question?.id) return
  abortActive()
  if (refresh) {
    followUps.value = []
    followUpInput.value = ''
    remainingFollowUps.value = 3
  }
  const seq = ++streamSeq
  const controller = new AbortController()
  activeController = controller
  streaming.value = true
  hasLoaded.value = true
  error.value = ''
  errorCode.value = ''
  initialContent.value = ''
  cached.value = false
  degraded.value = false

  const payload = buildBasePayload({ refresh: Boolean(refresh) })

  try {
    await streamExamQuestionTutor(payload, {
      guest: props.guest,
      signal: controller.signal,
      onEvent(event) {
        if (seq !== streamSeq) return
        if (event?.event === 'meta') {
          meta.value = event.data || null
          if (typeof event.data?.remainingFollowUps === 'number') {
            remainingFollowUps.value = event.data.remainingFollowUps
          }
          if (event.data?.cacheHit === true) {
            cached.value = true
          }
        } else if (event?.event === 'delta') {
          if (typeof event.data?.content === 'string') {
            initialContent.value += event.data.content
          }
        } else if (event?.event === 'done') {
          if (typeof event.data?.cached === 'boolean') cached.value = event.data.cached
          if (typeof event.data?.degraded === 'boolean') degraded.value = event.data.degraded
          if (typeof event.data?.remainingFollowUps === 'number') {
            remainingFollowUps.value = event.data.remainingFollowUps
          }
        }
      },
    })
  } catch (err) {
    if (seq !== streamSeq || controller.signal.aborted || err?.name === 'AbortError') return
    error.value = err?.message || 'AI 讲题暂时不可用，请稍后重试'
    errorCode.value = err?.errorCode || ''
  } finally {
    if (seq === streamSeq) {
      streaming.value = false
      if (activeController === controller) activeController = null
    }
  }
}

function buildConversationHistory() {
  const entries = []
  if (initialContent.value.trim()) {
    entries.push({
      role: 'assistant',
      content: truncateText(initialContent.value, MAX_HISTORY_ITEM_CHARS),
    })
  }
  for (const turn of followUps.value) {
    if (turn.error || !turn.answer || !turn.answer.trim()) continue
    if (turn.question) {
      entries.push({
        role: 'user',
        content: truncateText(turn.question, MAX_HISTORY_ITEM_CHARS),
      })
    }
    entries.push({
      role: 'assistant',
      content: truncateText(turn.answer, MAX_HISTORY_ITEM_CHARS),
    })
  }
  return entries.slice(-MAX_HISTORY_ENTRIES)
}

async function submitFollowUp() {
  const trimmed = truncateText(followUpInput.value, MAX_FOLLOW_UP_CHARS)
  if (!trimmed || followUpDisabled.value || !props.question?.id) return

  const history = buildConversationHistory()
  const turn = {
    id: ++turnUid,
    question: trimmed,
    answer: '',
    streaming: true,
    error: '',
  }
  followUps.value.push(turn)
  followUpInput.value = ''

  abortActive()
  const reactiveTurn = followUps.value[followUps.value.length - 1]
  reactiveTurn.streaming = true

  const seq = ++streamSeq
  const controller = new AbortController()
  activeController = controller
  streaming.value = true

  const payload = buildBasePayload({
    followUpQuestion: trimmed,
    history,
    refresh: false,
  })

  try {
    let serverRemaining = null
    await streamExamQuestionTutor(payload, {
      guest: props.guest,
      signal: controller.signal,
      onEvent(event) {
        if (seq !== streamSeq) return
        if (event?.event === 'delta' && typeof event.data?.content === 'string') {
          reactiveTurn.answer += event.data.content
        } else if (event?.event === 'done') {
          if (typeof event.data?.remainingFollowUps === 'number') {
            serverRemaining = event.data.remainingFollowUps
          }
        }
      },
    })
    if (seq === streamSeq) {
      remainingFollowUps.value = serverRemaining !== null
        ? Math.max(0, serverRemaining)
        : Math.max(0, remainingFollowUps.value - 1)
    }
  } catch (err) {
    if (seq !== streamSeq || controller.signal.aborted || err?.name === 'AbortError') return
    reactiveTurn.error = err?.message || '追问暂时失败，请稍后重试'
    if (err?.errorCode) errorCode.value = err.errorCode
  } finally {
    if (seq === streamSeq) {
      reactiveTurn.streaming = false
      streaming.value = false
      if (activeController === controller) activeController = null
    }
  }
}

function handleStop() {
  abortActive()
}

function handleClose() {
  abortActive()
  emit('update:open', false)
}

function emitPracticeSimilar() {
  if (!props.question?.id) return
  emit('practice-similar', {
    subject: Number(meta.value?.subject || props.question?.subject) || 1,
    seedQuestionIds: [props.question.id],
    questionCount: 10,
  })
}

watch(
  [() => props.question?.id, () => props.identityKey, normalizedUserAnswer],
  () => {
    abortActive()
    resetState()
    if (props.open && props.question?.id) {
      void startInitialStream({ refresh: false })
    }
  },
)

watch(
  () => props.open,
  (isOpen) => {
    if (!isOpen) {
      abortActive()
      return
    }
    if (!hasLoaded.value && props.question?.id) {
      void startInitialStream({ refresh: false })
    }
  },
  { immediate: true },
)

onDeactivated(() => {
  abortActive()
})

onBeforeUnmount(() => {
  abortActive()
})
</script>

<style scoped>
.tutor-drawer {
  margin-top: 12px;
  padding: 14px 16px;
  border: 1px solid var(--exam-primary-border, #bfdbfe);
  border-radius: 12px;
  background: var(--exam-surface, #ffffff);
  color: var(--exam-ink, #0f172a);
}

.tutor-header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 12px;
  padding-bottom: 10px;
  border-bottom: 1px solid var(--exam-border, #e5e7eb);
}

.tutor-title-group {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 8px;
  min-width: 0;
}

.tutor-spark {
  font-size: 14px;
  line-height: 1;
}

.tutor-title {
  color: var(--exam-ink, #0f172a);
  font-size: 13.5px;
  font-weight: 700;
}

.tutor-pill {
  display: inline-flex;
  align-items: center;
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  line-height: 1.4;
}

.tutor-pill--cache {
  border: 1px solid var(--exam-primary-border, #bfdbfe);
  background: var(--exam-primary-soft, #eff6ff);
  color: var(--exam-primary, #2563eb);
}

.tutor-pill--good {
  border: 1px solid var(--exam-success-border, #a7f3d0);
  background: var(--exam-success-soft, #ecfdf5);
  color: var(--exam-success, #059669);
}

.tutor-pill--danger {
  border: 1px solid var(--exam-danger-border, #fecaca);
  background: var(--exam-danger-soft, #fef2f2);
  color: var(--exam-danger, #dc2626);
}

.tutor-pill--neutral {
  border: 1px solid var(--exam-border, #e5e7eb);
  background: var(--exam-surface-soft, #f8fafc);
  color: var(--exam-ink-secondary, #475569);
}

.tutor-actions {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex-shrink: 0;
}

.tutor-icon-btn,
.tutor-retry-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 28px;
  padding: 0 10px;
  border: 1px solid var(--exam-border, #e5e7eb);
  border-radius: 7px;
  background: var(--exam-surface-soft, #f8fafc);
  color: var(--exam-ink-secondary, #334155);
  font: inherit;
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  transition: border-color 150ms ease, background-color 150ms ease, color 150ms ease;
}

.tutor-icon-btn:hover,
.tutor-retry-btn:hover {
  border-color: var(--exam-primary, #2563eb);
  background: var(--exam-primary-soft, #eff6ff);
  color: var(--exam-primary, #2563eb);
}

.tutor-body {
  display: grid;
  gap: 12px;
  margin-top: 12px;
}

.tutor-error {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  margin-top: 12px;
  padding: 10px 12px;
  border: 1px solid var(--exam-danger-border, #fecaca);
  border-radius: 8px;
  background: var(--exam-danger-soft, #fef2f2);
  color: var(--exam-danger, #dc2626);
  font-size: 13px;
}

.tutor-error p {
  margin: 0;
  line-height: 1.5;
}

.tutor-skeleton {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 12px;
  border-radius: 8px;
  background: var(--exam-surface-soft, #f8fafc);
  color: var(--exam-ink-muted, #64748b);
  font-size: 13px;
}

.tutor-skeleton--inline {
  padding: 6px 10px;
  font-size: 12.5px;
}

.tutor-pulse-dot {
  width: 8px;
  height: 8px;
  border-radius: 999px;
  background: var(--exam-primary, #2563eb);
  animation: tutor-pulse 1.2s ease-in-out infinite;
}

.tutor-markdown {
  color: var(--exam-ink, #0f172a);
  font-size: 13.5px;
  line-height: 1.7;
  overflow-wrap: anywhere;
}

.tutor-markdown :deep(p) {
  margin: 0 0 8px;
}

.tutor-markdown :deep(p:last-child) {
  margin-bottom: 0;
}

.tutor-markdown :deep(strong) {
  color: var(--exam-primary, #2563eb);
  font-weight: 700;
}

.tutor-markdown :deep(ul),
.tutor-markdown :deep(ol) {
  margin: 0 0 8px;
  padding-left: 20px;
}

.tutor-markdown :deep(ul) {
  list-style: disc;
}

.tutor-markdown :deep(ol) {
  list-style: decimal;
}

.tutor-markdown :deep(li) {
  margin-bottom: 4px;
}

.tutor-markdown :deep(code) {
  padding: 1px 5px;
  border-radius: 4px;
  background: var(--exam-surface-soft, #f8fafc);
  font-size: 12px;
}

.tutor-degraded-note {
  margin: 0;
  padding: 7px 10px;
  border: 1px solid var(--exam-warning-border, #fde68a);
  border-radius: 8px;
  background: var(--exam-warning-soft, #fffbeb);
  color: var(--exam-warning, #b45309);
  font-size: 12px;
}

.tutor-rag-details {
  border: 1px solid var(--exam-border, #e5e7eb);
  border-radius: 8px;
  background: var(--exam-surface-muted, #fafafa);
  padding: 8px 12px;
}

.tutor-rag-summary {
  cursor: pointer;
  color: var(--exam-ink-secondary, #334155);
  font-size: 12.5px;
  font-weight: 600;
}

.tutor-rag-list {
  display: grid;
  gap: 8px;
  margin: 8px 0 0;
  padding: 0;
  list-style: none;
}

.tutor-rag-item {
  padding-top: 6px;
  border-top: 1px dashed var(--exam-border, #e5e7eb);
}

.tutor-rag-title {
  display: block;
  color: var(--exam-ink, #0f172a);
  font-size: 12px;
  font-weight: 600;
}

.tutor-rag-snippet {
  margin: 4px 0 0;
  color: var(--exam-ink-muted, #64748b);
  font-size: 12px;
  line-height: 1.55;
}

.tutor-similar {
  padding: 10px 12px;
  border: 1px solid var(--exam-border, #e5e7eb);
  border-radius: 10px;
  background: var(--exam-surface-soft, #f8fafc);
}

.tutor-similar-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 8px;
}

.tutor-similar-title {
  color: var(--exam-ink-secondary, #334155);
  font-size: 12.5px;
  font-weight: 600;
}

.tutor-similar-cta {
  display: inline-flex;
  align-items: center;
  gap: 4px;
  min-height: 28px;
  padding: 0 10px;
  border: 1px solid var(--exam-primary, #2563eb);
  border-radius: 8px;
  background: var(--exam-primary, #2563eb);
  color: var(--exam-primary-fg, #ffffff);
  font: inherit;
  font-size: 12px;
  font-weight: 600;
  cursor: pointer;
  transition: background-color 150ms ease, border-color 150ms ease;
}

.tutor-similar-cta:hover {
  border-color: var(--exam-primary-hover, #1d4ed8);
  background: var(--exam-primary-hover, #1d4ed8);
}

.tutor-similar-chips {
  display: grid;
  gap: 6px;
}

.tutor-similar-chip {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 10px;
  padding: 7px 10px;
  border: 1px solid var(--exam-border, #e5e7eb);
  border-radius: 8px;
  background: var(--exam-surface, #ffffff);
  font-size: 12.5px;
}

.tutor-similar-chip-text {
  color: var(--exam-ink, #0f172a);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.tutor-similar-chip-source {
  flex-shrink: 0;
  padding: 1px 7px;
  border-radius: 999px;
  background: var(--exam-primary-soft, #eff6ff);
  color: var(--exam-primary, #2563eb);
  font-size: 11px;
  font-weight: 600;
}

.tutor-followups {
  display: grid;
  gap: 10px;
  padding-top: 8px;
  border-top: 1px dashed var(--exam-border, #e5e7eb);
}

.tutor-turn {
  display: grid;
  gap: 6px;
}

.tutor-user-bubble {
  display: flex;
  align-items: baseline;
  gap: 6px;
  padding: 7px 10px;
  border-radius: 8px;
  background: var(--exam-primary-soft, #eff6ff);
  color: var(--exam-ink, #0f172a);
  font-size: 13px;
}

.tutor-role-tag {
  flex-shrink: 0;
  color: var(--exam-primary, #2563eb);
  font-size: 11px;
  font-weight: 700;
}

.tutor-assistant-bubble {
  padding: 8px 10px;
  border: 1px solid var(--exam-border, #e5e7eb);
  border-radius: 8px;
  background: var(--exam-surface-muted, #fafafa);
}

.tutor-turn-error {
  color: var(--exam-danger, #dc2626);
  font-size: 12.5px;
}

.tutor-followup-form {
  display: flex;
  gap: 8px;
  align-items: center;
}

.tutor-followup-input {
  flex: 1;
  min-width: 0;
  min-height: 34px;
  padding: 0 12px;
  border: 1px solid var(--exam-border, #e5e7eb);
  border-radius: 8px;
  background: var(--exam-surface, #ffffff);
  color: var(--exam-ink, #0f172a);
  font: inherit;
  font-size: 13px;
}

.tutor-followup-input:focus {
  outline: none;
  border-color: var(--exam-primary, #2563eb);
}

.tutor-followup-input:disabled {
  background: var(--exam-surface-soft, #f8fafc);
  color: var(--exam-ink-muted, #64748b);
  cursor: not-allowed;
}

.tutor-followup-submit {
  flex-shrink: 0;
  min-height: 34px;
  padding: 0 14px;
  border: 1px solid var(--exam-primary, #2563eb);
  border-radius: 8px;
  background: var(--exam-primary, #2563eb);
  color: var(--exam-primary-fg, #ffffff);
  font: inherit;
  font-size: 12.5px;
  font-weight: 600;
  cursor: pointer;
}

.tutor-followup-submit:disabled {
  opacity: 0.5;
  cursor: not-allowed;
}

@keyframes tutor-pulse {
  50% {
    opacity: 0.35;
  }
}

@media (max-width: 600px) {
  .tutor-followup-form {
    flex-direction: column;
    align-items: stretch;
  }
}

@media (prefers-reduced-motion: reduce) {
  .tutor-pulse-dot {
    animation: none;
  }
}
</style>

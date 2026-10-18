<template>
  <section class="exam-workspace" aria-label="模拟考试答题区">
    <header class="workspace-header" :inert="submitConfirming || undefined">
      <div>
        <strong>科目{{ state.subject }}</strong>
        <span class="mode-label">{{ modeLabel }}</span>
      </div>
      <div class="workspace-meta">
        <span>进度 {{ state.currentIndex + 1 }} / {{ state.questions.length }}</span>
        <span v-if="state.startedMode === 'SIMULATION'" :class="{ urgent: state.remainingSec <= 300 }">剩余 {{ remainText }}</span>
      </div>
      <span v-if="state.startedMode === 'SIMULATION'" class="sr-only" data-countdown-live aria-live="assertive" aria-atomic="true">{{ countdownAnnouncement }}</span>
      <el-button type="danger" link @click="$emit('abandon')">放弃</el-button>
    </header>
    <el-progress :inert="submitConfirming || undefined" :percentage="progress" :stroke-width="12" :show-text="true" class="workspace-progress" />
    <div v-if="state.error" :inert="submitConfirming || undefined" class="workspace-error" role="alert" aria-live="assertive">{{ state.error }}</div>
    <div v-if="submitConfirming" class="submit-confirmation-backdrop" aria-hidden="true"></div>
    <div
      v-if="submitConfirming"
      ref="submitDialogRef"
      class="submit-confirmation"
      role="alertdialog"
      aria-modal="true"
      aria-labelledby="submit-confirmation-title"
      aria-describedby="submit-confirmation-description"
      tabindex="-1"
      @keydown="handleConfirmationKeydown"
    >
      <p id="submit-confirmation-title">确认交卷</p>
      <p id="submit-confirmation-description">提交后将结束本次考试。</p>
      <div class="submit-confirmation-actions">
        <el-button type="primary" data-submit-confirm @click="confirmSubmit">确认交卷</el-button>
        <el-button @click="cancelSubmit">继续答题</el-button>
      </div>
    </div>
    <div class="workspace-body" :inert="submitConfirming || undefined">
      <main class="question-column">
        <ExamQuestion
          :question="currentQuestion"
          :answer="currentAnswer"
          :confirmed="currentConfirmed"
          :feedback="currentFeedback"
          :favorite="currentFavorite"
          :marked="currentMarked"
          :submitting="state.submitting"
          @update-answer="$emit('update-answer', $event)"
          @retry="$emit('retry')"
          @toggle-favorite="$emit('toggle-favorite')"
          @toggle-marked="$emit('toggle-marked')"
        />
        <footer class="workspace-nav">
          <el-button :disabled="state.currentIndex === 0" @click="$emit('previous')">上一题</el-button>
          <el-button v-if="state.startedMode !== 'SIMULATION'" type="primary" :loading="state.checking" :disabled="state.checking || currentConfirmed" @click="$emit('confirm')">确认答案</el-button>
          <el-button type="primary" :loading="state.submitting" :disabled="state.submitting || nextDisabled" @click="handleNextClick">{{ isLastQuestion ? '交卷' : '下一题' }}</el-button>
        </footer>
      </main>
      <div class="desktop-sheet">
        <ExamAnswerSheet v-bind="sheetProps" @jump="$emit('jump', $event)" />
      </div>
    </div>
    <el-button class="mobile-sheet-button" :disabled="submitConfirming" @click="sheetOpen = true">打开答题卡</el-button>
    <el-drawer v-model="sheetOpen" title="答题卡" direction="rtl" size="min(88vw, 320px)" :close-on-press-escape="true" @keydown.esc.stop="sheetOpen = false">
      <ExamAnswerSheet v-bind="sheetProps" @jump="jumpAndClose" @close="sheetOpen = false" />
    </el-drawer>
  </section>
</template>

<script setup>
import { computed, nextTick, ref } from 'vue'
import ExamAnswerSheet from './ExamAnswerSheet.vue'
import ExamQuestion from './ExamQuestion.vue'

const props = defineProps({
  state: { type: Object, required: true },
})
const emit = defineEmits(['update-answer', 'previous', 'confirm', 'next', 'jump', 'retry', 'toggle-favorite', 'toggle-marked', 'abandon'])
const sheetOpen = ref(false)
const submitConfirming = ref(false)
const submitDialogRef = ref(null)
const submitTriggerRef = ref(null)
const submissionRequested = ref(false)
const submitSnapshot = ref(null)
const currentQuestion = computed(() => props.state.questions[props.state.currentIndex])
const currentId = computed(() => currentQuestion.value?.id)
const lookup = (map) => map?.[currentId.value] ?? map?.[String(currentId.value)]
const currentAnswer = computed(() => lookup(props.state.answers) || '')
const currentConfirmed = computed(() => Boolean(lookup(props.state.confirmed)))
const currentFeedback = computed(() => lookup(props.state.feedbackByQuestion) || null)
const currentFavorite = computed(() => Boolean(lookup(props.state.favoriteByQuestion)))
const currentMarked = computed(() => Boolean(lookup(props.state.markedByQuestion)))
const isLastQuestion = computed(() => props.state.currentIndex >= props.state.questions.length - 1)
const nextDisabled = computed(() => props.state.startedMode !== 'SIMULATION' && !currentConfirmed.value)
const progress = computed(() => props.state.questions.length ? Math.round(((props.state.currentIndex + 1) / props.state.questions.length) * 100) : 0)
const modeLabel = computed(() => ({ RANDOM: '随机做题', SEQUENTIAL: '顺序做题', SIMULATION: '实战模拟' }[props.state.startedMode] || props.state.startedMode))
const remainText = computed(() => {
  const sec = Math.max(0, Number(props.state.remainingSec) || 0)
  return `${String(Math.floor(sec / 60)).padStart(2, '0')}:${String(sec % 60).padStart(2, '0')}`
})
const countdownAnnouncement = computed(() => ({
  300: '倒计时提醒：还剩5分钟',
  60: '倒计时提醒：还剩1分钟',
  0: '考试时间已结束，请重新开始',
}[Math.max(0, Number(props.state.remainingSec) || 0)] || ''))
const sheetProps = computed(() => ({
  questions: props.state.questions,
  currentIndex: props.state.currentIndex,
  answers: props.state.answers,
  confirmed: props.state.confirmed,
  feedbackByQuestion: props.state.feedbackByQuestion,
  markedByQuestion: props.state.markedByQuestion,
}))

function handleNextClick() {
  if (isLastQuestion.value && props.state.startedMode === 'SIMULATION') {
    submitTriggerRef.value = document.activeElement
    submissionRequested.value = false
    submitSnapshot.value = {
      phase: props.state.phase,
      index: props.state.currentIndex,
      questionId: currentId.value,
      questionCount: props.state.questions.length,
    }
    submitConfirming.value = true
    nextTick(() => submitDialogRef.value?.focus?.())
    return
  }
  emit('next')
}

function confirmSubmit() {
  if (submissionRequested.value) return
  if (!isSubmissionSnapshotCurrent()) {
    cancelSubmit()
    return
  }
  submissionRequested.value = true
  submitConfirming.value = false
  restoreSubmitTrigger()
  emit('next')
}

function isSubmissionSnapshotCurrent() {
  const snapshot = submitSnapshot.value
  if (!snapshot || !isLastQuestion.value || props.state.currentIndex !== snapshot.index
    || currentId.value !== snapshot.questionId || props.state.questions.length !== snapshot.questionCount
    || (props.state.phase != null && props.state.phase !== 'ACTIVE')) return false
  return true
}

function restoreSubmitTrigger() {
  const trigger = submitTriggerRef.value
  if (trigger?.isConnected && typeof trigger.focus === 'function') nextTick(() => trigger.focus())
  submitTriggerRef.value = null
}

function cancelSubmit() {
  submitConfirming.value = false
  submitSnapshot.value = null
  submissionRequested.value = false
  restoreSubmitTrigger()
}

function handleConfirmationKeydown(event) {
  if (event.key === 'Escape') {
    event.stopPropagation()
    event.preventDefault()
    cancelSubmit()
    return
  }
  if (event.key !== 'Tab') return
  const dialog = submitDialogRef.value
  if (!dialog) return
  const focusables = Array.from(dialog.querySelectorAll(
    'button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])',
  )).filter(isFocusableForTrap)
  if (!focusables.length) return
  const active = document.activeElement
  const first = focusables[0]
  const last = focusables[focusables.length - 1]
  if (event.shiftKey && active === first) {
    event.preventDefault()
    last.focus()
  } else if (!event.shiftKey && active === last) {
    event.preventDefault()
    first.focus()
  }
}

function isFocusableForTrap(element) {
  if (!element.isConnected || element.hidden || element.closest('[hidden], [aria-hidden="true"]')
    || element.getAttribute('aria-disabled') === 'true' || element.hasAttribute('disabled')
    || element.closest('fieldset[disabled]') || element.closest('[inert], [aria-hidden="true"]')) return false
  return true
}

function jumpAndClose(index) {
  sheetOpen.value = false
  emit('jump', index)
}
</script>

<style scoped>
.exam-workspace { position: relative; min-width: 0; }
.workspace-header { display: flex; align-items: center; gap: 18px; padding-bottom: 12px; }
.mode-label { margin-left: 10px; color: var(--el-text-color-secondary); } .workspace-meta { display: flex; gap: 14px; flex: 1; color: var(--el-text-color-regular); } .urgent { color: var(--el-color-danger); font-weight: 600; }
.workspace-progress { margin-bottom: 18px; } .workspace-error { margin-bottom: 14px; color: var(--el-color-danger); } .submit-confirmation-backdrop { position: absolute; z-index: 2; inset: 0; background: rgb(15 23 42 / 40%); } .submit-confirmation { position: absolute; z-index: 3; top: 50%; left: 50%; width: min(90%, 420px); margin: 0; padding: 18px; border: 1px solid var(--el-color-warning); background: var(--el-color-warning-light-9); box-shadow: 0 12px 32px rgb(15 23 42 / 24%); transform: translate(-50%, -50%); } .submit-confirmation p { margin: 0 0 10px; } .submit-confirmation-actions { display: flex; gap: 10px; }
.workspace-body { display: flex; min-height: 450px; } .question-column { flex: 1; min-width: 0; padding-right: 28px; } .desktop-sheet { flex: 0 0 248px; }
.workspace-nav { display: flex; gap: 10px; margin-top: 28px; } .mobile-sheet-button { display: none; }
.sr-only { position: absolute; width: 1px; height: 1px; padding: 0; margin: -1px; overflow: hidden; clip: rect(0, 0, 0, 0); white-space: nowrap; border: 0; }
@keyframes countdown-pulse { 50% { opacity: .62; } }
.urgent { animation: countdown-pulse 1.4s ease-in-out infinite; }
@media (max-width: 767px) { .workspace-header { flex-wrap: wrap; gap: 10px; } .workspace-meta { order: 3; flex-basis: 100%; } .workspace-body { display: block; } .question-column { padding-right: 0; padding-bottom: calc(84px + env(safe-area-inset-bottom)); } .desktop-sheet { display: none; } .workspace-nav { position: sticky; bottom: 0; z-index: 1; margin-top: 28px; padding: 10px 0 calc(10px + env(safe-area-inset-bottom)); background: var(--el-bg-color); } .mobile-sheet-button { position: sticky; bottom: 0; z-index: 1; display: inline-flex; margin-top: 18px; padding-bottom: env(safe-area-inset-bottom); background: var(--el-bg-color); } }
@media (prefers-reduced-motion: reduce) { .urgent { animation: none; } }
</style>

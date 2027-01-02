<template>
  <section class="exam-workspace" aria-label="模拟考试答题区">
    <header class="workspace-header" :inert="submitConfirming || undefined">
      <div>
        <strong>{{ Number(state.subject) === 4 ? '科目四' : '科目一' }}</strong>
        <span class="mode-label">{{ modeLabel }}</span>
      </div>
      <div class="workspace-meta">
        <span>第 {{ state.currentIndex + 1 }} 题</span>
        <span data-testid="workspace-progress-count">进度 {{ completedCount }} / {{ state.questions.length }}</span>
        <span v-if="state.startedMode === 'SIMULATION'" :class="{ urgent: state.remainingSec <= 300 }">剩余 {{ remainText }}</span>
      </div>
      <span v-if="state.startedMode === 'SIMULATION'" class="sr-only" data-countdown-live aria-live="assertive" aria-atomic="true">{{ countdownAnnouncement }}</span>
      <el-button type="danger" link @click="$emit('abandon')">放弃</el-button>
    </header>
    <div
      v-if="state.startedMode === 'SMART_DRILL' && state.drillPlan"
      class="drill-plan-banner"
      data-testid="workspace-drill-plan"
      :inert="submitConfirming || undefined"
    >
      <span class="drill-plan-label">{{ state.drillPlan.strategyLabel || 'AI 靶向举一反三特训' }}</span>
      <span v-if="drillFocusText" class="drill-plan-focus">聚焦：{{ drillFocusText }}</span>
      <span class="drill-plan-engine">
        {{ state.drillPlan.vectorEngineUsed ? 'AI 语义召回' : '智能考点匹配' }}
      </span>
    </div>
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
      <div class="question-column">
        <ExamQuestion
          :question="currentQuestion"
          :answer="currentAnswer"
          :confirmed="currentConfirmed"
          :feedback="currentFeedback"
          :favorite="currentFavorite"
          :marked="currentMarked"
          :submitting="state.submitting"
          :allow-tutor="state.startedMode !== 'SIMULATION'"
          :session-id="state.sessionId || ''"
          :guest="guest"
          :identity-key="identityKey"
          @update-answer="$emit('update-answer', $event)"
          @retry="$emit('retry')"
          @toggle-favorite="$emit('toggle-favorite')"
          @toggle-marked="$emit('toggle-marked')"
        />
        <footer class="workspace-nav">
          <el-button :disabled="state.currentIndex === 0" @click="$emit('previous')">上一题</el-button>
          <el-button v-if="state.startedMode !== 'SIMULATION'" type="primary" :loading="state.checking" :disabled="state.checking || currentConfirmed" @click="$emit('confirm')">确认答案</el-button>
          <el-button type="primary" :loading="state.submitting" :disabled="state.submitting || nextDisabled" @click="handleNextClick">{{ isLastQuestion ? '交卷' : '下一题' }}</el-button>
          <el-button class="mobile-sheet-button" :disabled="submitConfirming" @click="sheetOpen = true">打开答题卡</el-button>
        </footer>
      </div>
      <div class="desktop-sheet">
        <ExamAnswerSheet v-bind="sheetProps" @jump="$emit('jump', $event)" />
      </div>
    </div>
    <el-drawer v-model="sheetOpen" title="答题卡" direction="rtl" size="min(88vw, 320px)" :close-on-press-escape="true" @keydown.esc.stop="sheetOpen = false">
      <ExamAnswerSheet v-bind="sheetProps" @jump="jumpAndClose" @close="sheetOpen = false" />
    </el-drawer>
  </section>
</template>

<script setup>
import { computed, nextTick, onDeactivated, ref } from 'vue'
import ExamAnswerSheet from './ExamAnswerSheet.vue'
import ExamQuestion from './ExamQuestion.vue'

const props = defineProps({
  state: { type: Object, required: true },
  guest: { type: Boolean, default: false },
  identityKey: { type: [String, Number], default: '' },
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
const completedCount = computed(() => {
  const questions = props.state.questions || []
  if (!questions.length) return 0
  if (props.state.startedMode === 'SIMULATION') {
    return questions.filter((q) => {
      const ans = props.state.answers?.[q.id] ?? props.state.answers?.[String(q.id)]
      return Array.isArray(ans) ? ans.length > 0 : String(ans || '').trim().length > 0
    }).length
  }
  return questions.filter((q) => Boolean(props.state.confirmed?.[q.id] ?? props.state.confirmed?.[String(q.id)])).length
})
const nextDisabled = computed(() => props.state.startedMode !== 'SIMULATION' && !currentConfirmed.value)
const progress = computed(() => props.state.questions.length ? Math.round((completedCount.value / props.state.questions.length) * 100) : 0)
const modeLabel = computed(() => {
  const base = {
    RANDOM: '随机做题',
    SEQUENTIAL: '顺序做题',
    SIMULATION: '实战模拟',
    SMART_DRILL: 'AI 靶向特训',
  }[props.state.startedMode] || props.state.startedMode
  return props.state.wrongBook ? `错题巩固 · ${base}` : base
})
const drillFocusText = computed(() => {
  const chapters = props.state.drillPlan?.focusChapters
  return Array.isArray(chapters) && chapters.length ? chapters.slice(0, 3).join('、') : ''
})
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

onDeactivated(() => {
  sheetOpen.value = false
  if (submitConfirming.value) cancelSubmit()
})
</script>

<style scoped>
.exam-workspace {
  position: relative;
  min-width: 0;
  color: var(--exam-ink, var(--hp-ink, #17231e));
}

.workspace-header {
  display: flex;
  align-items: center;
  gap: 16px;
  padding-bottom: 14px;
}

.workspace-header strong {
  color: var(--exam-ink, var(--hp-ink, #17231e));
  font-size: 16px;
  font-weight: 700;
}

.mode-label {
  display: inline-flex;
  align-items: center;
  margin-left: 10px;
  padding: 2px 9px;
  border: 1px solid var(--exam-border, var(--hp-border, #e2d9c8));
  border-radius: 999px;
  background: var(--exam-surface-soft, var(--hp-surface-soft, #f5efe2));
  color: var(--exam-ink-secondary, var(--hp-ink-secondary, #485850));
  font-size: 12px;
  font-weight: 500;
}

.workspace-meta {
  display: flex;
  flex: 1;
  align-items: center;
  gap: 14px;
  color: var(--exam-ink-secondary, var(--hp-ink-secondary, #485850));
  font-size: 13px;
  font-variant-numeric: tabular-nums;
}

.urgent {
  color: var(--exam-danger, var(--hp-danger, #c94a4a));
  font-weight: 600;
  animation: countdown-pulse 1.4s ease-in-out infinite;
}

.workspace-progress {
  margin-bottom: 18px;
}

.drill-plan-banner {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
  margin-bottom: 12px;
  padding: 8px 12px;
  border: 1px solid var(--exam-primary-border, var(--hp-green-line, #b5dfcc));
  border-radius: 9px;
  background: var(--exam-primary-soft, var(--hp-green-tint, #eaf7f1));
  color: var(--exam-ink, var(--hp-ink, #17231e));
  font-size: 12.5px;
}

.drill-plan-label {
  color: var(--exam-primary, var(--hp-green, #0e6b4b));
  font-weight: 600;
}

.drill-plan-focus {
  color: var(--exam-ink-secondary, var(--hp-ink-secondary, #485850));
}

.drill-plan-engine {
  margin-left: auto;
  padding: 1px 8px;
  border-radius: 999px;
  border: 1px solid var(--exam-border, var(--hp-border, #e2d9c8));
  background: var(--exam-surface, var(--hp-surface, #fffdf9));
  color: var(--exam-ink-muted, var(--hp-ink-muted, #62716a));
  font-size: 11px;
  font-weight: 600;
}

.workspace-error {
  margin-bottom: 14px;
  padding: 10px 14px;
  border: 1px solid var(--exam-danger-border, var(--hp-coral-line, #f8c6b4));
  border-radius: 8px;
  background: var(--exam-danger-soft, var(--hp-coral-tint, #fff1eb));
  color: var(--exam-danger, var(--hp-danger, #c94a4a));
  font-size: 13px;
}

.submit-confirmation-backdrop {
  position: fixed;
  z-index: 1100;
  inset: 0;
  background: var(--exam-overlay, rgba(20, 36, 30, 0.56));
  backdrop-filter: blur(2px);
}

.submit-confirmation {
  position: fixed;
  z-index: 1101;
  top: 50%;
  left: 50%;
  width: min(92vw, 420px);
  margin: 0;
  padding: 22px;
  border: 1px solid var(--exam-border, var(--hp-border, #e2d9c8));
  border-radius: 14px;
  background: var(--exam-surface, var(--hp-surface, #fffdf9));
  color: var(--exam-ink, var(--hp-ink, #17231e));
  box-shadow: var(--exam-shadow, 0 18px 42px rgba(20, 36, 30, 0.24));
  transform: translate(-50%, -50%);
}

.submit-confirmation p {
  margin: 0 0 10px;
}

#submit-confirmation-title {
  color: var(--exam-ink, var(--hp-ink, #17231e));
  font-size: 16px;
  font-weight: 600;
}

#submit-confirmation-description {
  color: var(--exam-ink-secondary, var(--hp-ink-secondary, #485850));
  font-size: 13px;
  line-height: 1.6;
}

.submit-confirmation-actions {
  display: flex;
  justify-content: flex-end;
  gap: 10px;
  margin-top: 16px;
}

.submit-confirmation-actions :deep(.el-button + .el-button),
.workspace-nav :deep(.el-button + .el-button) {
  margin-left: 0;
}

.workspace-body {
  display: flex;
  min-height: 450px;
}

.question-column {
  flex: 1;
  min-width: 0;
  padding-right: 28px;
}

.desktop-sheet {
  flex: 0 0 248px;
}

.workspace-nav {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
  margin-top: 28px;
}

.mobile-sheet-button {
  display: none;
}

.sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  padding: 0;
  margin: -1px;
  overflow: hidden;
  clip: rect(0, 0, 0, 0);
  white-space: nowrap;
  border: 0;
}

@keyframes countdown-pulse {
  50% {
    opacity: 0.62;
  }
}

@media (max-width: 767px) {
  .workspace-header {
    flex-wrap: wrap;
    gap: 10px;
  }

  .workspace-meta {
    order: 3;
    flex-basis: 100%;
  }

  .workspace-body {
    display: block;
  }

  .question-column {
    padding-right: 0;
    padding-bottom: calc(84px + env(safe-area-inset-bottom));
  }

  .desktop-sheet {
    display: none;
  }

  .workspace-nav {
    position: sticky;
    bottom: 0;
    z-index: 2;
    margin-top: 28px;
    padding: 10px 0 calc(10px + env(safe-area-inset-bottom));
    border-top: 1px solid var(--exam-border, var(--hp-border, #e2d9c8));
    background: var(--exam-surface, var(--hp-surface, #fffdf9));
  }

  .workspace-nav :deep(.el-button + .mobile-sheet-button),
  .mobile-sheet-button {
    display: inline-flex;
    margin-left: auto;
  }
}

@media (prefers-reduced-motion: reduce) {
  .urgent {
    animation: none;
  }
}
</style>

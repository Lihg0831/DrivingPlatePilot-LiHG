<template>
  <aside class="answer-sheet" aria-label="答题卡">
    <div class="sheet-header">
      <h2>答题卡</h2>
      <button type="button" aria-label="关闭答题卡" class="close-button" @click="$emit('close')">×</button>
    </div>
    <div class="question-grid">
      <button
        v-for="(question, index) in questions"
        :key="question?.id ?? index"
        type="button"
        class="question-number"
        :class="{
          current: index === currentIndex,
          answered: hasAnswer(question),
          confirmed: isConfirmed(question),
          feedback: hasFeedback(question),
          'feedback-correct': isFeedbackCorrect(question),
          'feedback-wrong': isFeedbackWrong(question),
          marked: isMarked(question),
        }"
        :data-question-index="index"
        :aria-label="questionLabel(index, question)"
        @click="$emit('jump', index)"
      >
        {{ index + 1 }}
      </button>
      <span v-if="!questions.length" class="empty-sheet">暂无题目</span>
    </div>
    <div class="sheet-legend" aria-label="答题卡状态说明">
      <span class="legend-item"><i class="legend-swatch legend-swatch--current" aria-hidden="true" />当前</span>
      <span class="legend-item"><i class="legend-swatch legend-swatch--answered" aria-hidden="true" />已作答</span>
      <span class="legend-item"><i class="legend-swatch legend-swatch--correct" aria-hidden="true" />答对</span>
      <span class="legend-item"><i class="legend-swatch legend-swatch--wrong" aria-hidden="true" />答错</span>
      <span class="legend-item"><i class="legend-swatch legend-swatch--marked" aria-hidden="true" />已标记</span>
    </div>
  </aside>
</template>

<script setup>
const props = defineProps({
  questions: { type: Array, default: () => [] },
  currentIndex: { type: Number, default: 0 },
  answers: { type: Object, default: () => ({}) },
  confirmed: { type: Object, default: () => ({}) },
  feedbackByQuestion: { type: Object, default: () => ({}) },
  markedByQuestion: { type: Object, default: () => ({}) },
})

defineEmits(['jump', 'close'])

const idOf = (question) => question?.id == null ? '' : String(question.id)
const hasAnswer = (question) => Boolean(props.answers[idOf(question)] || props.answers[question?.id])
const isConfirmed = (question) => Boolean(props.confirmed[idOf(question)] || props.confirmed[question?.id])
const feedbackOf = (question) => props.feedbackByQuestion[idOf(question)] || props.feedbackByQuestion[question?.id] || null
const hasFeedback = (question) => Boolean(feedbackOf(question))
const isFeedbackCorrect = (question) => {
  const fb = feedbackOf(question)
  return Boolean(fb) && fb.correct !== false
}
const isFeedbackWrong = (question) => {
  const fb = feedbackOf(question)
  return Boolean(fb) && fb.correct === false
}
const isMarked = (question) => Boolean(props.markedByQuestion[idOf(question)] || props.markedByQuestion[question?.id])

function questionLabel(index, question) {
  const feedbackText = hasFeedback(question)
    ? (isFeedbackWrong(question) ? '已反馈 答错' : '已反馈 答对')
    : ''
  const states = [index === props.currentIndex ? '当前' : '', hasAnswer(question) ? '已作答' : '未作答', feedbackText, isMarked(question) ? '已标记' : '']
  return `第${index + 1}题 ${states.filter(Boolean).join(' ')}`
}
</script>

<style scoped>
.answer-sheet {
  box-sizing: border-box;
  width: 248px;
  min-width: 248px;
  padding: 16px;
  border-left: 1px solid var(--exam-border, var(--hp-border, #e2d9c8));
  background: var(--exam-surface, var(--hp-surface, #fffdf9));
  color: var(--exam-ink, var(--hp-ink, #17231e));
}

.sheet-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 16px;
}

h2 {
  margin: 0;
  color: var(--exam-ink, var(--hp-ink, #17231e));
  font-size: 15px;
  font-weight: 600;
}

.close-button {
  display: none;
  border: 1px solid var(--exam-border, var(--hp-border, #e2d9c8));
  border-radius: 6px;
  padding: 2px 8px;
  background: transparent;
  color: var(--exam-ink-secondary, var(--hp-ink-secondary, #485850));
  font-size: 20px;
  line-height: 1;
  cursor: pointer;
}

.close-button:hover {
  border-color: var(--exam-primary, var(--hp-green, #0e6b4b));
  color: var(--exam-primary, var(--hp-green, #0e6b4b));
}

.question-grid {
  display: grid;
  grid-template-columns: repeat(5, 1fr);
  gap: 8px;
}

.question-number {
  aspect-ratio: 1;
  border: 1px solid var(--exam-border, var(--hp-border, #e2d9c8));
  border-radius: 8px;
  background: var(--exam-surface, var(--hp-surface, #fffdf9));
  color: var(--exam-ink, var(--hp-ink, #17231e));
  font: inherit;
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  cursor: pointer;
  transition: border-color 140ms ease, background-color 140ms ease, color 140ms ease;
}

.question-number:hover {
  border-color: var(--exam-primary, var(--hp-green, #0e6b4b));
}

.question-number:focus-visible {
  outline: 2px solid var(--exam-primary, var(--hp-green, #0e6b4b));
  outline-offset: 2px;
}

.question-number.current {
  border-color: var(--exam-primary, var(--hp-green, #0e6b4b));
  box-shadow: inset 0 0 0 1px var(--exam-primary, var(--hp-green, #0e6b4b));
}

.question-number.answered {
  background: var(--exam-primary-soft, var(--hp-green-tint, #eaf7f1));
  color: var(--exam-primary, var(--hp-green, #0e6b4b));
}

.question-number.feedback,
.question-number.feedback-correct {
  border-color: var(--exam-success-border, #a7f3d0);
  background: var(--exam-success-soft, #ecfdf5);
  color: var(--exam-success, #059669);
}

.question-number.feedback-wrong {
  border-color: var(--exam-danger-border, #fecaca);
  background: var(--exam-danger-soft, #fef2f2);
  color: var(--exam-danger, #dc2626);
}

.question-number.marked {
  border-color: var(--exam-warning, var(--hp-amber-text, #8a5600));
  background: var(--exam-warning-soft, var(--hp-amber-tint, #fff6df));
  color: var(--exam-warning, var(--hp-amber-text, #8a5600));
}

.empty-sheet {
  grid-column: 1 / -1;
  color: var(--exam-ink-muted, var(--hp-ink-muted, #62716a));
  font-size: 13px;
}

.sheet-legend {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 12px;
  margin-top: 16px;
  padding-top: 12px;
  border-top: 1px solid var(--exam-border, var(--hp-border, #e2d9c8));
  color: var(--exam-ink-muted, var(--hp-ink-muted, #62716a));
  font-size: 12px;
}

.legend-item {
  display: inline-flex;
  align-items: center;
  gap: 5px;
}

.legend-swatch {
  display: inline-block;
  width: 10px;
  height: 10px;
  border-radius: 3px;
  border: 1px solid var(--exam-border, #cbd5e1);
}

.legend-swatch--current {
  border-color: var(--exam-primary, #2563eb);
  box-shadow: inset 0 0 0 1px var(--exam-primary, #2563eb);
  background: var(--exam-surface, #ffffff);
}

.legend-swatch--answered {
  border-color: var(--exam-primary-border, #bfdbfe);
  background: var(--exam-primary-soft, #eff6ff);
}

.legend-swatch--correct {
  border-color: var(--exam-success-border, #a7f3d0);
  background: var(--exam-success-soft, #ecfdf5);
}

.legend-swatch--wrong {
  border-color: var(--exam-danger-border, #fecaca);
  background: var(--exam-danger-soft, #fef2f2);
}

.legend-swatch--marked {
  border-color: var(--exam-warning-border, #fde68a);
  background: var(--exam-warning-soft, #fffbeb);
}

@media (max-width: 767px) {
  .answer-sheet {
    width: 100%;
    min-width: 0;
    border-left: 0;
  }

  .close-button {
    display: inline-flex;
    align-items: center;
    justify-content: center;
  }
}
</style>

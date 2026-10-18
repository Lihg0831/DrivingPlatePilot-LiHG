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
        :class="{ current: index === currentIndex, answered: hasAnswer(question), confirmed: isConfirmed(question), feedback: hasFeedback(question), marked: isMarked(question) }"
        :data-question-index="index"
        :aria-label="questionLabel(index, question)"
        @click="$emit('jump', index)"
      >
        {{ index + 1 }}
      </button>
      <span v-if="!questions.length" class="empty-sheet">暂无题目</span>
    </div>
    <div class="sheet-legend" aria-label="答题卡状态说明">
      <span>当前</span><span>已作答</span><span>已反馈</span><span>已标记</span>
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
const hasFeedback = (question) => Boolean(props.feedbackByQuestion[idOf(question)] || props.feedbackByQuestion[question?.id])
const isMarked = (question) => Boolean(props.markedByQuestion[idOf(question)] || props.markedByQuestion[question?.id])

function questionLabel(index, question) {
  const states = [index === props.currentIndex ? '当前' : '', hasAnswer(question) ? '已作答' : '未作答', hasFeedback(question) ? '已反馈' : '', isMarked(question) ? '已标记' : '']
  return `第${index + 1}题 ${states.filter(Boolean).join(' ')}`
}
</script>

<style scoped>
.answer-sheet { box-sizing: border-box; width: 248px; min-width: 248px; padding: 16px; border-left: 1px solid var(--el-border-color-light); background: var(--el-bg-color); }
.sheet-header { display: flex; align-items: center; justify-content: space-between; margin-bottom: 16px; }
h2 { margin: 0; font-size: 16px; }
.close-button { display: none; border: 0; background: transparent; font-size: 22px; cursor: pointer; }
.question-grid { display: grid; grid-template-columns: repeat(5, 1fr); gap: 8px; }
.question-number { aspect-ratio: 1; border: 1px solid var(--el-border-color); border-radius: 4px; background: var(--el-fill-color-blank); color: var(--el-text-color-primary); cursor: pointer; }
.question-number.current { border-color: var(--el-color-primary); box-shadow: inset 0 0 0 1px var(--el-color-primary); }
.question-number.answered { background: var(--el-color-primary-light-9); }
.question-number.feedback { color: var(--el-color-success); }
.question-number.marked { border-color: var(--el-color-warning); }
.empty-sheet { grid-column: 1 / -1; color: var(--el-text-color-secondary); }
.sheet-legend { display: flex; flex-wrap: wrap; gap: 8px; margin-top: 16px; color: var(--el-text-color-secondary); font-size: 12px; }
@media (max-width: 767px) { .answer-sheet { width: 100%; min-width: 0; border-left: 0; } .close-button { display: block; } }
</style>

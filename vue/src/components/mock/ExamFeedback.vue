<template>
  <section class="exam-feedback" aria-live="polite">
    <div class="feedback-heading" :class="feedback?.correct ? 'is-correct' : 'is-wrong'">
      {{ feedback?.correct ? '回答正确' : '回答错误' }}
    </div>
    <dl class="feedback-fields">
      <div><dt>用户答案：</dt><dd>{{ value(userAnswer) }}</dd></div>
      <div><dt>正确答案：</dt><dd>{{ value(feedback?.correctAnswer || question?.answer) }}</dd></div>
      <div><dt>解析：</dt><dd>{{ value(feedback?.analysis, '暂无解析') }}</dd></div>
      <div><dt>章节：</dt><dd>{{ value(feedback?.chapter || question?.chapter) }}</dd></div>
    </dl>
    <button type="button" class="retry-button" aria-label="重新作答" @click="$emit('retry')">重新作答</button>
  </section>
</template>

<script setup>
defineProps({
  feedback: { type: Object, default: () => ({}) },
  userAnswer: { type: [String, Array], default: '' },
  question: { type: Object, default: () => ({}) },
})
defineEmits(['retry'])
const value = (input, fallback = '—') => {
  if (Array.isArray(input)) return input.join('') || fallback
  return input == null || input === '' ? fallback : String(input)
}
</script>

<style scoped>
.exam-feedback {
  margin-top: 20px;
  padding: 16px;
  border: 1px solid var(--exam-border, var(--hp-border, #e2d9c8));
  border-radius: 10px;
  background: var(--exam-surface-muted, #faf7f0);
  color: var(--exam-ink, var(--hp-ink, #17231e));
}

.feedback-heading {
  font-size: 14px;
  font-weight: 600;
}

.is-correct {
  color: var(--exam-success, var(--hp-green, #0e6b4b));
}

.is-wrong {
  color: var(--exam-danger, var(--hp-danger, #c94a4a));
}

.feedback-fields {
  margin: 12px 0;
  font-size: 13px;
}

.feedback-fields > div {
  display: grid;
  grid-template-columns: 74px 1fr;
  gap: 10px;
  margin-top: 8px;
}

dt {
  color: var(--exam-ink-muted, var(--hp-ink-muted, #62716a));
}

dd {
  margin: 0;
  color: var(--exam-ink, var(--hp-ink, #17231e));
  white-space: pre-wrap;
  overflow-wrap: anywhere;
  line-height: 1.6;
}

.retry-button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 32px;
  padding: 0 14px;
  border: 1px solid var(--exam-primary-border, var(--hp-green-line, #b5dfcc));
  border-radius: 8px;
  background: var(--exam-surface, var(--hp-surface, #fffdf9));
  color: var(--exam-primary, var(--hp-green, #0e6b4b));
  font: inherit;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  transition: background-color 150ms ease, border-color 150ms ease;
}

.retry-button:hover {
  border-color: var(--exam-primary, var(--hp-green, #0e6b4b));
  background: var(--exam-primary-soft, var(--hp-green-tint, #eaf7f1));
}

.retry-button:focus-visible {
  outline: 2px solid var(--exam-primary, var(--hp-green, #0e6b4b));
  outline-offset: 2px;
}
</style>

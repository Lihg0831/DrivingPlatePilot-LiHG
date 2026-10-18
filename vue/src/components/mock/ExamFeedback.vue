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
.exam-feedback { margin-top: 20px; padding: 16px; border: 1px solid var(--el-border-color-light); border-radius: 6px; background: var(--el-fill-color-lighter); }
.feedback-heading { font-weight: 600; }
.is-correct { color: var(--el-color-success); }
.is-wrong { color: var(--el-color-danger); }
.feedback-fields { margin: 12px 0; }
.feedback-fields > div { display: grid; grid-template-columns: 72px 1fr; gap: 12px; margin-top: 8px; }
dt { color: var(--el-text-color-secondary); } dd { margin: 0; white-space: pre-wrap; overflow-wrap: anywhere; }
.retry-button { border: 1px solid var(--el-color-primary); border-radius: 4px; padding: 6px 12px; color: var(--el-color-primary); background: transparent; cursor: pointer; }
</style>

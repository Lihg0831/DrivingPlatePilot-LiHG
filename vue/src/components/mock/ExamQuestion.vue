<template>
  <article class="exam-question" :aria-labelledby="questionTitleId">
    <header class="question-header">
      <h2 :id="questionTitleId">{{ question?.title || '暂无题目' }}</h2>
      <div class="question-actions">
        <button type="button" :aria-label="favorite ? '取消收藏' : '收藏题目'" :title="favorite ? '取消收藏' : '收藏题目'" @click="$emit('toggle-favorite')">
          {{ favorite ? '已收藏' : '收藏' }}
        </button>
        <button type="button" :aria-label="marked ? '取消标记' : '标记题目'" :title="marked ? '取消标记' : '标记题目'" @click="$emit('toggle-marked')">
          {{ marked ? '已标记' : '标记' }}
        </button>
      </div>
    </header>
    <div v-if="question?.imageUrl" class="question-image">
      <img :src="question.imageUrl" :alt="`${question.title || '题目'}配图`" />
    </div>
    <div class="question-options">
      <el-checkbox-group v-if="question?.qType === 3" :model-value="multiValue" :disabled="optionsDisabled" @update:model-value="updateAnswer">
        <el-checkbox v-for="option in options" :key="option.value" :label="option.value" :data-answer="option.value">{{ option.value }}. {{ option.label }}</el-checkbox>
      </el-checkbox-group>
      <el-radio-group v-else :model-value="singleValue" :disabled="optionsDisabled" @update:model-value="updateAnswer">
        <el-radio v-for="option in booleanOptions" :key="option.value" :label="option.value" :data-answer="option.value">{{ option.label }}</el-radio>
      </el-radio-group>
    </div>
    <ExamFeedback v-if="feedback" :feedback="feedback" :user-answer="answer" :question="question" @retry="$emit('retry')" />
  </article>
</template>

<script setup>
import { computed } from 'vue'
import ExamFeedback from './ExamFeedback.vue'

const props = defineProps({
  question: { type: Object, default: () => ({}) },
  answer: { type: [String, Array], default: '' },
  confirmed: { type: Boolean, default: false },
  feedback: { type: Object, default: null },
  favorite: { type: Boolean, default: false },
  marked: { type: Boolean, default: false },
  submitting: { type: Boolean, default: false },
})
const emit = defineEmits(['update-answer', 'retry', 'toggle-favorite', 'toggle-marked'])
const questionTitleId = computed(() => `exam-question-${props.question?.id ?? 'current'}`)
const options = computed(() => ['A', 'B', 'C', 'D'].flatMap((value) => props.question?.[`option${value}`] ? [{ value, label: props.question[`option${value}`] }] : []))
const booleanOptions = computed(() => props.question?.qType === 2 ? [{ value: 'A', label: '正确' }, { value: 'B', label: '错误' }] : options.value)
const singleValue = computed(() => Array.isArray(props.answer) ? (props.answer[0] || '') : props.answer || '')
const multiValue = computed(() => Array.isArray(props.answer) ? props.answer : String(props.answer || '').split('').filter(Boolean))
const optionsDisabled = computed(() => Boolean(props.feedback || props.submitting))

function updateAnswer(value) {
  emit('update-answer', props.question?.qType === 3 ? value : (Array.isArray(value) ? value[0] : value))
}
</script>

<style scoped>
.exam-question { min-width: 0; }
.question-header { display: flex; align-items: flex-start; justify-content: space-between; gap: 16px; }
h2 { margin: 0; font-size: 18px; line-height: 1.6; }
.question-actions { display: flex; gap: 8px; flex: 0 0 auto; }
.question-actions button { border: 1px solid var(--el-border-color); border-radius: 4px; padding: 5px 9px; background: var(--el-bg-color); color: var(--el-text-color-regular); cursor: pointer; }
.question-image { display: flex; align-items: center; justify-content: center; width: 100%; height: 220px; margin: 18px 0; overflow: hidden; background: var(--el-fill-color-lighter); }
.question-image img { max-width: 100%; max-height: 100%; object-fit: contain; }
.question-options { margin: 22px 0; }
/*
 * Element Plus 的 .el-radio-group 是 inline-flex + wrap，所以下面那条
 * "display: flex + margin: 12px 0" 并不会让选项竖排，四个选项会挤在一行贴左。
 * 改成单列网格，每个选项占满整行、带边框，选中态用主色描边。
 */
.question-options :deep(.el-radio-group), .question-options :deep(.el-checkbox-group) { display: grid; grid-template-columns: 1fr; gap: 10px; }
.question-options :deep(.el-radio), .question-options :deep(.el-checkbox) { display: flex; align-items: center; width: 100%; height: auto; margin: 0; padding: 12px 14px; border: 1px solid var(--el-border-color); border-radius: 8px; background: var(--el-bg-color); white-space: normal; line-height: 1.6; transition: border-color .15s ease, background-color .15s ease; }
.question-options :deep(.el-radio:not(.is-disabled):hover), .question-options :deep(.el-checkbox:not(.is-disabled):hover) { border-color: var(--el-color-primary); }
.question-options :deep(.el-radio.is-checked), .question-options :deep(.el-checkbox.is-checked) { border-color: var(--el-color-primary); background: var(--el-color-primary-light-9); }
.question-options :deep(.el-radio.is-disabled), .question-options :deep(.el-checkbox.is-disabled) { background: var(--el-fill-color-light); }
.question-options :deep(.el-radio__label), .question-options :deep(.el-checkbox__label) { white-space: normal; }
@media (max-width: 600px) { .question-header { display: block; } .question-actions { margin-top: 12px; } .question-image { height: 180px; } }
</style>

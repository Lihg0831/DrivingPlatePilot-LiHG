<template>
  <article class="exam-question" :aria-labelledby="questionTitleId">
    <div v-if="question?.drillTag" class="drill-tag-row" data-testid="question-drill-badge">
      <span class="drill-tag-pill">{{ question.drillTag }}</span>
      <span v-if="question?.drillReason" class="drill-tag-reason">{{ question.drillReason }}</span>
    </div>
    <header class="question-header">
      <h2 :id="questionTitleId">
        <span
          class="qtype-pill"
          :class="`qtype-pill--${resolvedQType}`"
          data-testid="question-type-badge"
        >{{ qTypeLabel }}</span>
        {{ question?.title || '暂无题目' }}
      </h2>
      <div class="question-actions">
        <button
          type="button"
          class="question-action-btn"
          :class="{ 'is-active': favorite }"
          :aria-pressed="favorite"
          :aria-label="favorite ? '取消收藏' : '收藏题目'"
          :title="favorite ? '取消收藏' : '收藏题目'"
          @click="$emit('toggle-favorite')"
        >
          {{ favorite ? '已收藏' : '收藏' }}
        </button>
        <button
          type="button"
          class="question-action-btn"
          :class="{ 'is-marked': marked }"
          :aria-pressed="marked"
          :aria-label="marked ? '取消标记' : '标记题目'"
          :title="marked ? '取消标记' : '标记题目'"
          @click="$emit('toggle-marked')"
        >
          {{ marked ? '已标记' : '标记' }}
        </button>
      </div>
    </header>
    <div v-if="question?.imageUrl" class="question-image">
      <TrafficSignVisual
        v-if="isSignOrGestureImage"
        :image-url="question.imageUrl"
        :alt="`${question.title || '题目'}配图`"
        :show-meta="Boolean(feedback)"
        :show-name="Boolean(feedback)"
        :show-tip="Boolean(feedback)"
        compact
      />
      <img v-else :src="question.imageUrl" :alt="`${question.title || '题目'}配图`" />
    </div>
    <div v-else-if="missingImageNotice" class="question-image-missing" role="note" data-testid="question-image-missing-notice">
      <span class="missing-image-tag">配图暂缺</span>
      <span>本题原题配图暂未录入，请结合题干关键词与官方解析理解考点。</span>
    </div>
    <div class="question-options">
      <el-checkbox-group v-if="resolvedQType === 3" :model-value="multiValue" :disabled="optionsDisabled" @update:model-value="updateAnswer">
        <el-checkbox v-for="option in options" :key="option.value" :value="option.value" :data-answer="option.value">{{ option.value }}. {{ option.label }}</el-checkbox>
      </el-checkbox-group>
      <el-radio-group v-else :model-value="singleValue" :disabled="optionsDisabled" @update:model-value="updateAnswer">
        <el-radio v-for="option in booleanOptions" :key="option.value" :value="option.value" :data-answer="option.value">{{ `${option.value}. ${option.label}` }}</el-radio>
      </el-radio-group>
    </div>
    <ExamFeedback
      v-if="feedback"
      :feedback="feedback"
      :user-answer="answer"
      :question="question"
      :allow-tutor="allowTutor"
      :session-id="sessionId"
      :guest="guest"
      :identity-key="identityKey"
      @retry="$emit('retry')"
    />
  </article>
</template>

<script setup>
import { computed } from 'vue'
import TrafficSignVisual from '@/components/exam/TrafficSignVisual.vue'
import { findSignOrGestureByImageUrl } from '@/features/exam/signAndGestureCatalog'
import ExamFeedback from './ExamFeedback.vue'

const props = defineProps({
  question: { type: Object, default: () => ({}) },
  answer: { type: [String, Array], default: '' },
  confirmed: { type: Boolean, default: false },
  feedback: { type: Object, default: null },
  favorite: { type: Boolean, default: false },
  marked: { type: Boolean, default: false },
  submitting: { type: Boolean, default: false },
  allowTutor: { type: Boolean, default: true },
  sessionId: { type: String, default: '' },
  guest: { type: Boolean, default: false },
  identityKey: { type: [String, Number], default: '' },
})
const emit = defineEmits(['update-answer', 'retry', 'toggle-favorite', 'toggle-marked'])
const IMAGE_DEPENDENT_STEM_RE = /如图|图中|下图|上图|图中所示|图示|这种(?:情况|情形|路段|路口|现象|标志|标线|山区)|遇到这样|这条|这辆|这个(?:标志|标线|仪表|指示灯|图标|手势)|(?:上方|下方|前方|右侧|左侧|路侧|路边|路口|隧道|地面|路面)的?(?:标志|标线|标记)|哪种(?:标志|标线|灯光|手势)|交警(?:手势|发出)|交通警察.*发出|仪表板.*(?:亮|指示灯)|指示灯(?:亮|表示)/
const questionTitleId = computed(() => `exam-question-${props.question?.id ?? 'current'}`)
const resolvedQType = computed(() => Number(props.question?.qType ?? props.question?.qtype ?? 1))
const qTypeLabel = computed(() => {
  if (resolvedQType.value === 2) return '判断题'
  if (resolvedQType.value === 3) return '多选题'
  return '单选题'
})
const missingImageNotice = computed(() => {
  if (props.question?.imageUrl) return false
  return IMAGE_DEPENDENT_STEM_RE.test(String(props.question?.title || ''))
})
const isSignOrGestureImage = computed(() => {
  const url = String(props.question?.imageUrl || '').trim()
  if (!url) return false
  return url.startsWith('/signs/') || Boolean(findSignOrGestureByImageUrl(url))
})
const options = computed(() => ['A', 'B', 'C', 'D'].flatMap((value) => props.question?.[`option${value}`] ? [{ value, label: props.question[`option${value}`] }] : []))
const booleanOptions = computed(() => resolvedQType.value === 2 ? [{ value: 'A', label: '正确' }, { value: 'B', label: '错误' }] : options.value)
const singleValue = computed(() => Array.isArray(props.answer) ? (props.answer[0] || '') : props.answer || '')
const multiValue = computed(() => Array.isArray(props.answer) ? props.answer : String(props.answer || '').split('').filter(Boolean))
const optionsDisabled = computed(() => Boolean(props.feedback || props.submitting))

function updateAnswer(value) {
  emit('update-answer', resolvedQType.value === 3 ? value : (Array.isArray(value) ? value[0] : value))
}
</script>

<style scoped>
.exam-question {
  min-width: 0;
  color: var(--exam-ink, var(--hp-ink, #17231e));
}

.drill-tag-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 10px;
}

.drill-tag-pill {
  display: inline-flex;
  align-items: center;
  padding: 2px 9px;
  border: 1px solid var(--exam-primary-border, var(--hp-green-line, #b5dfcc));
  border-radius: 999px;
  background: var(--exam-primary-soft, var(--hp-green-tint, #eaf7f1));
  color: var(--exam-primary, var(--hp-green, #0e6b4b));
  font-size: 11.5px;
  font-weight: 600;
}

.drill-tag-reason {
  color: var(--exam-ink-muted, var(--hp-ink-muted, #62716a));
  font-size: 12px;
}

.question-header {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px 16px;
}

h2 {
  flex: 1 1 260px;
  min-width: 0;
  margin: 0;
  color: var(--exam-ink, var(--hp-ink, #17231e));
  font-size: 17px;
  font-weight: 600;
  line-height: 1.65;
}

.qtype-pill {
  display: inline-flex;
  align-items: center;
  margin-right: 8px;
  padding: 1px 7px;
  border-radius: 6px;
  font-size: 11.5px;
  font-weight: 700;
  line-height: 1.5;
  vertical-align: 1px;
  background: var(--exam-primary-soft, #eff6ff);
  color: var(--exam-primary, #2563eb);
  border: 1px solid var(--exam-primary-border, #bfdbfe);
}

.qtype-pill--3 {
  background: #fff7ed;
  color: #c2410c;
  border-color: #fed7aa;
}

.qtype-pill--2 {
  background: #f0fdf4;
  color: #15803d;
  border-color: #bbf7d0;
}

.question-actions {
  display: flex;
  gap: 8px;
  flex: 0 0 auto;
}

.question-action-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 32px;
  padding: 0 11px;
  border: 1px solid var(--exam-border, var(--hp-border, #e2d9c8));
  border-radius: 8px;
  background: var(--exam-surface, var(--hp-surface, #fffdf9));
  color: var(--exam-ink-secondary, var(--hp-ink-secondary, #485850));
  font: inherit;
  font-size: 12px;
  font-weight: 500;
  cursor: pointer;
  transition: border-color 150ms ease, background-color 150ms ease, color 150ms ease;
}

.question-action-btn:hover {
  border-color: var(--exam-primary, var(--hp-green, #0e6b4b));
  color: var(--exam-primary, var(--hp-green, #0e6b4b));
  background: var(--exam-primary-soft, var(--hp-green-tint, #eaf7f1));
}

.question-action-btn:focus-visible {
  outline: 2px solid var(--exam-primary, var(--hp-green, #0e6b4b));
  outline-offset: 2px;
}

.question-action-btn.is-active {
  border-color: var(--exam-primary-border, var(--hp-green-line, #b5dfcc));
  background: var(--exam-primary-soft, var(--hp-green-tint, #eaf7f1));
  color: var(--exam-primary, var(--hp-green, #0e6b4b));
  font-weight: 600;
}

.question-action-btn.is-marked {
  border-color: var(--exam-warning-border, var(--hp-amber-line, #f0d188));
  background: var(--exam-warning-soft, var(--hp-amber-tint, #fff6df));
  color: var(--exam-warning, var(--hp-amber-text, #8a5600));
  font-weight: 600;
}

.question-image {
  display: flex;
  align-items: center;
  justify-content: center;
  width: 100%;
  height: 220px;
  margin: 18px 0;
  overflow: hidden;
  border: 1px solid var(--exam-border, var(--hp-border, #e2d9c8));
  border-radius: 10px;
  background: var(--exam-surface-muted, #faf7f0);
}

.question-image img {
  max-width: 100%;
  max-height: 100%;
  object-fit: contain;
}

.question-image-missing {
  display: flex;
  align-items: center;
  gap: 8px;
  margin: 12px 0;
  padding: 9px 12px;
  border: 1px dashed var(--exam-warning-border, #fde68a);
  border-radius: 9px;
  background: var(--exam-warning-soft, #fffbeb);
  color: var(--exam-warning, #b45309);
  font-size: 12.5px;
  line-height: 1.5;
}

.missing-image-tag {
  flex: 0 0 auto;
  padding: 1px 7px;
  border-radius: 999px;
  background: rgba(180, 83, 9, 0.12);
  font-size: 11px;
  font-weight: 700;
}

.question-options {
  margin: 20px 0;
}

.question-options :deep(.el-radio-group),
.question-options :deep(.el-checkbox-group) {
  display: grid;
  grid-template-columns: 1fr;
  gap: 10px;
}

.question-options :deep(.el-radio),
.question-options :deep(.el-checkbox) {
  display: flex;
  align-items: center;
  width: 100%;
  height: auto;
  margin: 0;
  padding: 12px 14px;
  border: 1px solid var(--exam-border, var(--hp-border, #e2d9c8));
  border-radius: 10px;
  background: var(--exam-surface, var(--hp-surface, #fffdf9));
  color: var(--exam-ink, var(--hp-ink, #17231e));
  white-space: normal;
  line-height: 1.6;
  cursor: pointer;
  transition: border-color 150ms ease, background-color 150ms ease;
}

.question-options :deep(.el-radio:not(.is-disabled):hover),
.question-options :deep(.el-checkbox:not(.is-disabled):hover) {
  border-color: var(--exam-primary, var(--hp-green, #0e6b4b));
  background: var(--exam-surface-muted, #faf7f0);
}

.question-options :deep(.el-radio.is-checked),
.question-options :deep(.el-checkbox.is-checked) {
  border-color: var(--exam-primary, var(--hp-green, #0e6b4b));
  background: var(--exam-primary-soft, var(--hp-green-tint, #eaf7f1));
}

.question-options :deep(.el-radio.is-disabled),
.question-options :deep(.el-checkbox.is-disabled) {
  background: var(--exam-surface-soft, var(--hp-surface-soft, #f5efe2));
  cursor: not-allowed;
}

.question-options :deep(.el-radio__label),
.question-options :deep(.el-checkbox__label) {
  white-space: normal;
  color: var(--exam-ink, var(--hp-ink, #17231e));
}

@media (max-width: 600px) {
  .question-header {
    display: block;
  }

  .question-actions {
    margin-top: 12px;
  }

  .question-image {
    height: 180px;
  }
}
</style>

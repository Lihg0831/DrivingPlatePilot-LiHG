<template>
  <section class="exam-result" aria-live="polite">
    <header class="result-header">
      <div class="result-score-block">
        <p class="eyebrow">考试完成</p>
        <div class="score-line">
          <h2>{{ display(result?.score) }} 分</h2>
          <strong class="pass-badge" :class="result?.passed ? 'passed' : 'failed'">
            {{ result?.passed ? '及格' : '不及格' }}
          </strong>
        </div>
      </div>
      <dl class="result-summary">
        <div>
          <dt>正确数</dt>
          <dd>{{ display(result?.correctCount) }} / {{ display(result?.totalCount) }}</dd>
        </div>
        <div>
          <dt>用时</dt>
          <dd class="duration-value">{{ formatDuration(result?.durationSec) }}</dd>
        </div>
      </dl>
    </header>

    <ExamResultAiReviewCard
      :result="result"
      :session-id="sessionId"
      :subject="subject"
      :guest="guest"
      :identity-key="identityKey"
      :review-enabled="reviewEnabled"
      @start-targeted-drill="$emit('start-targeted-drill', $event)"
    />

    <div class="result-toolbar">
      <h3 ref="resultHeadingRef" class="result-title" data-result-heading tabindex="-1">逐题结果</h3>
      <nav class="result-filters" aria-label="结果筛选">
        <button
          v-for="item in filters"
          :key="item.id"
          type="button"
          :data-filter="item.id"
          :aria-pressed="filter === item.id"
          :class="{ active: filter === item.id }"
          @click="filter = item.id"
        >
          {{ item.label }}
        </button>
      </nav>
    </div>

    <div class="result-details">
      <article
        v-for="(detail, index) in filteredDetails"
        :key="detailKey(detail, index)"
        data-result-detail
        class="result-detail"
        :class="detail.correct === false ? 'is-wrong' : 'is-correct'"
      >
        <h4>{{ text(detailTitle(detail)) }}</h4>
        <p>用户答案：{{ text(detail.userAnswer) }}</p>
        <p>正确答案：{{ text(detail.correctAnswer) }}</p>
        <p>解析：{{ text(detailAnalysis(detail), '暂无解析') }}</p>
        <p v-if="detail.chapter || sourceQuestion(detail)?.chapter">章节：{{ text(detail.chapter || sourceQuestion(detail)?.chapter) }}</p>
        <div v-if="detail.correct === false && detail.questionId != null" class="detail-tutor-wrap">
          <button
            type="button"
            class="detail-tutor-btn"
            data-testid="result-detail-tutor-btn"
            :data-question-id="detail.questionId"
            :aria-expanded="isTutorOpen(detail.questionId)"
            @click="toggleTutor(detail.questionId)"
          >
            {{ isTutorOpen(detail.questionId) ? '收起 AI 解析' : '✨ AI 秒懂解析' }}
          </button>
          <QuestionAiTutorDrawer
            v-if="isTutorOpen(detail.questionId)"
            :open="true"
            :question="tutorQuestionFor(detail)"
            :user-answer="detail.userAnswer || ''"
            source-context="EXAM_RESULT"
            :session-id="sessionId"
            :exam-id="result?.id ?? null"
            :guest="guest"
            :identity-key="identityKey"
            @update:open="(next) => { if (!next) closeTutor(detail.questionId) }"
            @practice-similar="$emit('practice-similar', $event)"
          />
        </div>
      </article>
      <p v-if="!filteredDetails.length" class="empty-result">暂无符合条件的题目</p>
    </div>

    <footer class="result-actions">
      <button type="button" class="action-primary" @click="$emit('restart')">重新开始</button>
      <button type="button" class="action-secondary" @click="$emit('close')">返回</button>
    </footer>
  </section>
</template>

<script setup>
import { computed, nextTick, onMounted, reactive, ref, watch } from 'vue'
import ExamResultAiReviewCard from './ExamResultAiReviewCard.vue'
import QuestionAiTutorDrawer from './QuestionAiTutorDrawer.vue'

const props = defineProps({
  result: { type: Object, default: () => ({}) },
  markedIds: { type: [Array, Object, Set], default: () => [] },
  questions: { type: Array, default: () => [] },
  guest: { type: Boolean, default: false },
  sessionId: { type: String, default: '' },
  subject: { type: Number, default: null },
  identityKey: { type: [String, Number], default: '' },
  reviewEnabled: { type: Boolean, default: false },
})
defineEmits(['restart', 'close', 'start-targeted-drill', 'practice-similar'])

const filters = [{ id: 'all', label: '全部' }, { id: 'wrong', label: '错题' }, { id: 'marked', label: '标记题' }]
const filter = ref('all')
const resultHeadingRef = ref(null)
const openTutorIds = reactive(new Set())
const details = computed(() => Array.isArray(props.result?.details) ? props.result.details : [])
const markedSet = computed(() => {
  if (props.markedIds instanceof Set) return new Set([...props.markedIds].map(String))
  if (Array.isArray(props.markedIds)) return new Set(props.markedIds.map(String))
  return new Set(Object.keys(props.markedIds || {}).filter((id) => props.markedIds[id]).map(String))
})
const filteredDetails = computed(() => details.value.filter((detail) => {
  if (filter.value === 'wrong') return detail.correct === false
  if (filter.value === 'marked') return markedSet.value.has(String(detail.questionId))
  return true
}))
const display = (input) => input == null || input === '' ? '—' : String(input)
const text = (input, fallback = '—') => input == null || input === '' ? fallback : String(input)
const sourceQuestion = (detail) => props.questions.find((question) => String(question?.id) === String(detail?.questionId))
const detailTitle = (detail) => detail?.title || sourceQuestion(detail)?.title
const detailAnalysis = (detail) => detail?.analysis || sourceQuestion(detail)?.analysis
const detailKey = (detail, index) => detail.questionId ?? detail.title ?? index
function isTutorOpen(questionId) {
  return openTutorIds.has(String(questionId))
}
function toggleTutor(questionId) {
  const key = String(questionId)
  if (openTutorIds.has(key)) openTutorIds.delete(key)
  else openTutorIds.add(key)
}
function closeTutor(questionId) {
  openTutorIds.delete(String(questionId))
}
function tutorQuestionFor(detail) {
  const source = sourceQuestion(detail) || {}
  return {
    ...source,
    id: detail.questionId ?? source.id,
    subject: props.subject ?? props.result?.subject ?? source.subject ?? 1,
    chapter: detail.chapter || source.chapter || '',
    title: detailTitle(detail) || '',
    analysis: detailAnalysis(detail) || '',
  }
}
watch(() => props.result, () => {
  openTutorIds.clear()
})
function formatDuration(input) {
  if (input == null || input === '') return '—'
  const sec = Math.max(0, Number(input) || 0)
  return `${String(Math.floor(sec / 60)).padStart(2, '0')}:${String(sec % 60).padStart(2, '0')}`
}

onMounted(() => nextTick(() => resultHeadingRef.value?.focus?.({ preventScroll: true })))
</script>

<style scoped>
.exam-result {
  padding: 4px 0;
  color: var(--exam-ink, var(--hp-ink, #17231e));
}

.result-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 24px;
  padding: 18px 20px;
  border: 1px solid var(--exam-border, var(--hp-border, #e2d9c8));
  border-radius: 12px;
  background: var(--exam-surface-muted, #faf7f0);
}

.eyebrow {
  margin: 0;
  color: var(--exam-ink-muted, var(--hp-ink-muted, #62716a));
  font-size: 12px;
  font-weight: 600;
  letter-spacing: 0.04em;
}

.score-line {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 6px;
}

h2 {
  margin: 0;
  color: var(--exam-ink, var(--hp-ink, #17231e));
  font-size: 32px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  line-height: 1.15;
}

.pass-badge {
  display: inline-flex;
  align-items: center;
  padding: 3px 10px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
}

.passed {
  border: 1px solid var(--exam-success-border, var(--hp-green-line, #b5dfcc));
  background: var(--exam-success-soft, var(--hp-green-tint, #eaf7f1));
  color: var(--exam-success, var(--hp-green, #0e6b4b));
}

.failed {
  border: 1px solid var(--exam-danger-border, var(--hp-coral-line, #f8c6b4));
  background: var(--exam-danger-soft, var(--hp-coral-tint, #fff1eb));
  color: var(--exam-danger, var(--hp-danger, #c94a4a));
}

.result-summary {
  display: flex;
  gap: 28px;
  margin: 0;
}

.result-summary dt {
  color: var(--exam-ink-muted, var(--hp-ink-muted, #62716a));
  font-size: 12px;
}

.result-summary dd {
  margin: 4px 0 0;
  color: var(--exam-ink, var(--hp-ink, #17231e));
  font-size: 15px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.result-toolbar {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 18px 0 12px;
}

.result-title {
  margin: 0;
  color: var(--exam-ink, var(--hp-ink, #17231e));
  font-size: 16px;
  font-weight: 600;
  outline: none;
}

.result-filters {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.result-filters button,
.result-actions button {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 34px;
  padding: 0 14px;
  border: 1px solid var(--exam-border, var(--hp-border, #e2d9c8));
  border-radius: 8px;
  background: var(--exam-surface, var(--hp-surface, #fffdf9));
  color: var(--exam-ink-secondary, var(--hp-ink-secondary, #485850));
  font: inherit;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
  transition: border-color 150ms ease, background-color 150ms ease, color 150ms ease;
}

.result-filters button:hover,
.result-actions button:hover {
  border-color: var(--exam-primary, var(--hp-green, #0e6b4b));
  color: var(--exam-primary, var(--hp-green, #0e6b4b));
}

.result-filters button:focus-visible,
.result-actions button:focus-visible {
  outline: 2px solid var(--exam-primary, var(--hp-green, #0e6b4b));
  outline-offset: 2px;
}

.result-filters button.active {
  border-color: var(--exam-primary, var(--hp-green, #0e6b4b));
  background: var(--exam-primary-soft, var(--hp-green-tint, #eaf7f1));
  color: var(--exam-primary, var(--hp-green, #0e6b4b));
  font-weight: 600;
}

.result-details {
  display: grid;
  gap: 10px;
}

.result-detail {
  padding: 14px 16px;
  border: 1px solid var(--exam-border, var(--hp-border, #e2d9c8));
  border-left-width: 3px;
  border-radius: 10px;
  background: var(--exam-surface, var(--hp-surface, #fffdf9));
}

.result-detail.is-correct {
  border-left-color: var(--exam-success, var(--hp-green, #0e6b4b));
}

.result-detail.is-wrong {
  border-left-color: var(--exam-danger, var(--hp-danger, #c94a4a));
}

.result-detail h4 {
  margin: 0 0 8px;
  color: var(--exam-ink, var(--hp-ink, #17231e));
  font-size: 14px;
  font-weight: 600;
  line-height: 1.55;
}

.result-detail p {
  margin: 4px 0;
  color: var(--exam-ink-secondary, var(--hp-ink-secondary, #485850));
  font-size: 13px;
  line-height: 1.6;
}

.detail-tutor-wrap {
  margin-top: 10px;
}

.detail-tutor-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 30px;
  padding: 0 12px;
  border: 1px solid var(--exam-primary-border, var(--hp-green-line, #b5dfcc));
  border-radius: 8px;
  background: var(--exam-primary-soft, var(--hp-green-tint, #eaf7f1));
  color: var(--exam-primary, var(--hp-green, #0e6b4b));
  font: inherit;
  font-size: 12.5px;
  font-weight: 600;
  cursor: pointer;
  transition: background-color 150ms ease, border-color 150ms ease, color 150ms ease;
}

.detail-tutor-btn:hover {
  border-color: var(--exam-primary, var(--hp-green, #0e6b4b));
  background: var(--exam-primary, var(--hp-green, #0e6b4b));
  color: var(--exam-primary-fg, #ffffff);
}

.result-actions {
  display: flex;
  gap: 12px;
  margin-top: 20px;
}

.result-actions .action-primary {
  border-color: var(--exam-primary, var(--hp-green, #0e6b4b));
  background: var(--exam-primary, var(--hp-green, #0e6b4b));
  color: var(--exam-primary-fg, #ffffff);
  font-weight: 600;
}

.result-actions .action-primary:hover {
  border-color: var(--exam-primary-hover, var(--hp-green-vivid, #158f64));
  background: var(--exam-primary-hover, var(--hp-green-vivid, #158f64));
  color: var(--exam-primary-fg, #ffffff);
}

.empty-result {
  padding: 20px 0;
  color: var(--exam-ink-muted, var(--hp-ink-muted, #62716a));
  font-size: 13px;
  text-align: center;
}

@media (max-width: 600px) {
  .result-header {
    display: block;
  }

  .result-summary {
    margin-top: 14px;
  }
}
</style>

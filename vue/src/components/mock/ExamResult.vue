<template>
  <section class="exam-result" aria-live="polite">
    <header class="result-header">
      <div>
        <p class="eyebrow">考试完成</p>
        <h3 ref="resultHeadingRef" class="result-title" data-result-heading tabindex="-1">逐题结果</h3>
        <p class="result-context">考试结果</p>
        <h2>{{ display(result?.score) }} 分</h2>
        <strong :class="result?.passed ? 'passed' : 'failed'">{{ result?.passed ? '及格' : '不及格' }}</strong>
      </div>
      <dl class="result-summary">
        <div><dt>正确数</dt><dd>{{ display(result?.correctCount) }} / {{ display(result?.totalCount) }}</dd></div>
        <div><dt>用时</dt><dd class="duration-value">用时 {{ formatDuration(result?.durationSec) }}</dd></div>
      </dl>
    </header>
    <nav class="result-filters" aria-label="结果筛选">
      <button v-for="item in filters" :key="item.id" type="button" :data-filter="item.id" :class="{ active: filter === item.id }" @click="filter = item.id">{{ item.label }}</button>
    </nav>
    <div class="result-details">
      <article v-for="(detail, index) in filteredDetails" :key="detailKey(detail, index)" data-result-detail class="result-detail">
        <h3>{{ text(detailTitle(detail)) }}</h3>
        <p>用户答案：{{ text(detail.userAnswer) }}</p>
        <p>正确答案：{{ text(detail.correctAnswer) }}</p>
        <p>解析：{{ text(detailAnalysis(detail), '暂无解析') }}</p>
        <p v-if="detail.chapter || sourceQuestion(detail)?.chapter">章节：{{ text(detail.chapter || sourceQuestion(detail)?.chapter) }}</p>
      </article>
      <p v-if="!filteredDetails.length" class="empty-result">暂无符合条件的题目</p>
    </div>
    <footer class="result-actions">
      <button type="button" @click="$emit('restart')">重新开始</button>
      <button type="button" @click="$emit('close')">返回</button>
    </footer>
  </section>
</template>

<script setup>
import { computed, nextTick, onMounted, ref } from 'vue'

const props = defineProps({
  result: { type: Object, default: () => ({}) },
  markedIds: { type: [Array, Object, Set], default: () => [] },
  questions: { type: Array, default: () => [] },
})
defineEmits(['restart', 'close'])

const filters = [{ id: 'all', label: '全部' }, { id: 'wrong', label: '错题' }, { id: 'marked', label: '标记题' }]
const filter = ref('all')
const resultHeadingRef = ref(null)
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
function formatDuration(input) {
  if (input == null || input === '') return '—'
  const sec = Math.max(0, Number(input) || 0)
  return `${String(Math.floor(sec / 60)).padStart(2, '0')}:${String(sec % 60).padStart(2, '0')}`
}

onMounted(() => nextTick(() => resultHeadingRef.value?.focus?.()))
</script>

<style scoped>
.exam-result { padding: 8px 0; }
.result-header { display: flex; justify-content: space-between; gap: 24px; padding-bottom: 20px; border-bottom: 1px solid var(--el-border-color-light); }
.eyebrow { margin: 0; color: var(--el-text-color-secondary); font-size: 13px; }
h2 { margin: 6px 0; font-size: 32px; } h3 { margin: 0 0 8px; font-size: 16px; }
.passed { color: var(--el-color-success); } .failed { color: var(--el-color-danger); }
.result-summary { display: flex; gap: 24px; margin: 0; } .result-summary dt { color: var(--el-text-color-secondary); font-size: 12px; } .result-summary dd { margin: 4px 0; font-weight: 600; }
.result-filters { display: flex; gap: 8px; padding: 16px 0; } .result-filters button, .result-actions button { border: 1px solid var(--el-border-color); border-radius: 4px; padding: 7px 14px; background: var(--el-bg-color); cursor: pointer; } .result-filters button.active { border-color: var(--el-color-primary); color: var(--el-color-primary); }
.result-detail { padding: 14px 0; border-bottom: 1px solid var(--el-border-color-lighter); } .result-detail p { margin: 5px 0; color: var(--el-text-color-regular); }
.result-actions { display: flex; gap: 12px; margin-top: 20px; } .result-actions button:first-child { border-color: var(--el-color-primary); color: var(--el-color-primary); }
.empty-result { color: var(--el-text-color-secondary); }
@media (max-width: 600px) { .result-header { display: block; } .result-summary { margin-top: 16px; } }
</style>

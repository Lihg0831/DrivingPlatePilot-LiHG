<template>
  <section
    v-if="visible"
    class="review-card"
    data-testid="exam-result-ai-review-card"
    aria-label="本场失分归因"
  >
    <header class="review-head">
      <div class="review-title-wrap">
        <span class="review-spark" aria-hidden="true">✦</span>
        <h3 class="review-title">本场失分归因</h3>
        <span
          v-if="activeSummary && activeSummary.wrongCount === 0"
          class="review-badge review-badge--good"
        >
          全对满分
        </span>
        <span
          v-else-if="activeSummary && activeSummary.wrongCount > 0"
          class="review-badge review-badge--warn"
        >
          失分 {{ activeSummary.wrongCount }} 题
        </span>
      </div>
      <span v-if="activeSummary?.aiDegraded" class="review-degraded-tag">即时统计归因</span>
    </header>

    <div v-if="loading" class="review-loading" data-testid="review-loading">
      <span class="review-pulse" aria-hidden="true" />
      <span>正在分析本场章节失分分布与答题节奏…</span>
    </div>

    <div v-else-if="activeSummary" class="review-body">
      <div
        v-if="hasMetaPills"
        class="review-pills"
        data-testid="review-meta-pills"
      >
        <span v-if="pacePillText" class="review-pill review-pill--pace">
          {{ pacePillText }}
        </span>
        <span
          v-for="item in qTypeItems"
          :key="item.qType ?? item.label"
          class="review-pill"
          :class="item.wrongCount > 0 ? 'review-pill--danger' : 'review-pill--good'"
        >
          {{ item.label }} 错 {{ item.wrongCount }}/{{ item.totalInExam }}
        </span>
      </div>

      <div
        v-if="wrongChapterBars.length"
        class="review-chart"
        data-testid="review-chapter-chart"
        aria-label="章节失分分布图"
      >
        <p class="review-section-label">章节失分分布</p>
        <ul class="review-bar-list">
          <li
            v-for="row in wrongChapterBars"
            :key="row.chapter"
            class="review-bar-row"
            data-testid="review-chapter-row"
          >
            <span class="review-bar-label" :title="row.chapter">{{ row.chapter }}</span>
            <div class="review-bar-track">
              <svg
                class="review-bar-svg"
                viewBox="0 0 240 12"
                preserveAspectRatio="none"
                role="img"
                :aria-label="row.ariaLabel"
              >
                <rect x="0" y="1" width="240" height="10" rx="5" class="review-bar-bg" />
                <rect
                  x="0"
                  y="1"
                  :width="row.barWidth"
                  height="10"
                  rx="5"
                  :class="['review-bar-fill', row.toneClass]"
                />
              </svg>
            </div>
            <span class="review-bar-value">
              错 {{ row.wrongCount }}/{{ row.totalInExam }} 题（{{ row.rateText }}）
            </span>
          </li>
        </ul>
      </div>

      <p
        v-if="activeSummary.aiSummary"
        class="review-ai-summary"
        data-testid="review-ai-summary"
      >
        {{ activeSummary.aiSummary }}
      </p>

      <div v-if="canStartTargetedDrill" class="review-cta-row">
        <button
          type="button"
          class="review-drill-btn"
          data-testid="review-start-drill-btn"
          @click="handleStartDrill"
        >
          🎯 针对本场失分考点再来 {{ drillQuestionCount }} 题变体巩固
        </button>
      </div>
    </div>
  </section>
</template>

<script setup>
import { getActivePinia } from 'pinia'
import { computed, getCurrentInstance, onBeforeUnmount, onDeactivated, ref, watch } from 'vue'
import { fetchExamResultReview } from '@/api/ai'

const VIEWBOX_WIDTH = 240

const props = defineProps({
  result: { type: Object, default: () => ({}) },
  sessionId: { type: String, default: '' },
  subject: { type: Number, default: null },
  guest: { type: Boolean, default: false },
  identityKey: { type: [String, Number], default: '' },
  reviewEnabled: { type: Boolean, default: false },
})

const emit = defineEmits(['start-targeted-drill'])

const loading = ref(false)
const remoteSummary = ref(null)
const failed = ref(false)

let activeController = null
let fetchSeq = 0
let lastRequestKey = ''

const resolvedSubject = computed(() => {
  const raw = props.subject ?? props.result?.subject
  const num = Number(raw)
  return num === 1 || num === 4 ? num : null
})

const instance = getCurrentInstance()

function hasActivePinia() {
  try {
    if (instance?.appContext?.config?.globalProperties?.$pinia) return true
    return Boolean(getActivePinia())
  } catch {
    return false
  }
}

const details = computed(() => (Array.isArray(props.result?.details) ? props.result.details : []))

const localWrongQuestionIds = computed(() => {
  const seen = new Set()
  const ids = []
  for (const item of details.value) {
    if (item?.correct === false && item?.questionId != null) {
      const id = Number(item.questionId)
      if (Number.isFinite(id) && id > 0 && !seen.has(id)) {
        seen.add(id)
        ids.push(id)
      }
    }
  }
  return ids
})

const canAttemptFetch = computed(() => {
  if (!props.reviewEnabled) return false
  if (resolvedSubject.value === null) return false
  return props.guest ? Boolean(props.sessionId) : props.result?.id != null
})

const visible = computed(() => canAttemptFetch.value && (loading.value || remoteSummary.value != null || failed.value))

const localFallbackSummary = computed(() => {
  const totalCount = Number(props.result?.totalCount) || details.value.length
  const wrongFromDetails = localWrongQuestionIds.value.length
  const correctCount = props.result?.correctCount != null
    ? Number(props.result.correctCount)
    : Math.max(0, totalCount - wrongFromDetails)
  const wrongCount = wrongFromDetails || Math.max(0, totalCount - correctCount)
  const durationSec = props.result?.durationSec != null ? Number(props.result.durationSec) : null
  const avgSecondsPerQuestion = durationSec != null && totalCount > 0
    ? Number((durationSec / totalCount).toFixed(1))
    : null

  const chapterMap = new Map()
  for (const item of details.value) {
    const chapter = typeof item?.chapter === 'string' && item.chapter.trim() ? item.chapter.trim() : ''
    if (!chapter) continue
    const entry = chapterMap.get(chapter) || { chapter, totalInExam: 0, wrongCount: 0 }
    entry.totalInExam += 1
    if (item.correct === false) entry.wrongCount += 1
    chapterMap.set(chapter, entry)
  }

  const chapterBreakdown = Array.from(chapterMap.values())
    .map((entry) => ({
      ...entry,
      wrongRate: entry.totalInExam > 0
        ? Number(((entry.wrongCount / entry.totalInExam) * 100).toFixed(1))
        : 0,
    }))
    .sort((a, b) => b.wrongCount - a.wrongCount || b.wrongRate - a.wrongRate)

  const focusChapters = chapterBreakdown
    .filter((item) => item.wrongCount > 0)
    .slice(0, 3)
    .map((item) => item.chapter)

  const aiSummary = wrongCount === 0
    ? '本场全部答对，保持这个好状态！'
    : focusChapters.length
      ? `本场共失分 ${wrongCount} 题，主要集中在「${focusChapters.join('、')}」，建议趁热进行变体巩固。`
      : `本场共失分 ${wrongCount} 题，建议立即复盘错题并进行变体巩固练习。`

  return {
    subject: resolvedSubject.value || 1,
    score: Number(props.result?.score) || 0,
    totalCount,
    correctCount,
    wrongCount,
    durationSec,
    avgSecondsPerQuestion,
    paceLabel: '',
    chapterBreakdown,
    qTypeBreakdown: [],
    aiSummary,
    aiDegraded: true,
    recommendedDrill: localWrongQuestionIds.value.length > 0
      ? {
          subject: resolvedSubject.value || 1,
          mode: 'SMART_DRILL',
          questionCount: 10,
          seedQuestionIds: localWrongQuestionIds.value.slice(0, 20),
          focusChapters,
        }
      : null,
  }
})

const activeSummary = computed(() => {
  if (remoteSummary.value) return remoteSummary.value
  if (failed.value) return localFallbackSummary.value
  return null
})

const pacePillText = computed(() => {
  const s = activeSummary.value
  if (!s) return ''
  const parts = []
  if (s.paceLabel) {
    const label = String(s.paceLabel).trim()
    parts.push(label.startsWith('答题节奏') ? label : `答题节奏：${label}`)
  }
  if (s.avgSecondsPerQuestion != null && Number.isFinite(Number(s.avgSecondsPerQuestion))) {
    parts.push(`均耗 ${Number(s.avgSecondsPerQuestion).toFixed(1)} 秒/题`)
  }
  return parts.join(' · ')
})

const qTypeItems = computed(() => {
  const list = activeSummary.value?.qTypeBreakdown
  return Array.isArray(list) ? list.filter((item) => item && item.label) : []
})

const hasMetaPills = computed(() => Boolean(pacePillText.value) || qTypeItems.value.length > 0)

const wrongChapterBars = computed(() => {
  const list = activeSummary.value?.chapterBreakdown
  if (!Array.isArray(list)) return []
  const wrongOnly = list
    .filter((item) => item && item.chapter && Number(item.wrongCount) > 0)
    .sort((a, b) => Number(b.wrongCount) - Number(a.wrongCount) || Number(b.wrongRate) - Number(a.wrongRate))
    .slice(0, 5)

  return wrongOnly.map((item) => {
    const rate = Math.max(0, Math.min(100, Number(item.wrongRate) || 0))
    const barWidth = Math.max(12, Math.round((rate / 100) * VIEWBOX_WIDTH))
    const rateText = `${Number.isInteger(rate) ? rate : rate.toFixed(1)}%`
    const toneClass = rate >= 50 ? 'review-bar-fill--danger' : 'review-bar-fill--warn'
    return {
      chapter: item.chapter,
      wrongCount: item.wrongCount,
      totalInExam: item.totalInExam,
      rateText,
      barWidth,
      toneClass,
      ariaLabel: `${item.chapter} 错 ${item.wrongCount} / ${item.totalInExam} 题，失分率 ${rateText}`,
    }
  })
})

const drillConfig = computed(() => {
  const s = activeSummary.value
  if (!s || Number(s.wrongCount) <= 0) return null
  const drill = s.recommendedDrill
  const seedIds = Array.isArray(drill?.seedQuestionIds) && drill.seedQuestionIds.length
    ? drill.seedQuestionIds
    : localWrongQuestionIds.value.slice(0, 20)
  if (!seedIds.length) return null
  const focusChapters = Array.isArray(drill?.focusChapters) && drill.focusChapters.length
    ? drill.focusChapters
    : wrongChapterBars.value.map((row) => row.chapter)
  return {
    subject: Number(drill?.subject || s.subject || resolvedSubject.value) || 1,
    mode: 'SMART_DRILL',
    questionCount: Number(drill?.questionCount) || 10,
    seedQuestionIds: seedIds,
    focusChapters,
  }
})

const canStartTargetedDrill = computed(() => Boolean(drillConfig.value))
const drillQuestionCount = computed(() => drillConfig.value?.questionCount || 10)

function abortActive() {
  fetchSeq += 1
  if (activeController) {
    activeController.abort()
    activeController = null
  }
  loading.value = false
}

function buildRequestKey() {
  if (!canAttemptFetch.value) return ''
  const target = props.guest ? `g:${props.sessionId}` : `u:${props.result?.id}`
  return `${target}|${resolvedSubject.value ?? ''}|${props.identityKey ?? ''}`
}

async function loadReview() {
  const requestKey = buildRequestKey()
  if (!requestKey) {
    lastRequestKey = ''
    abortActive()
    remoteSummary.value = null
    failed.value = false
    return
  }
  if (requestKey === lastRequestKey && (loading.value || remoteSummary.value || failed.value)) {
    return
  }
  lastRequestKey = requestKey
  abortActive()
  remoteSummary.value = null
  failed.value = false
  if (!instance?.appContext?.config?.globalProperties?.$pinia) {
    await Promise.resolve()
  }
  if (!hasActivePinia()) return

  const seq = ++fetchSeq
  const controller = new AbortController()
  activeController = controller
  loading.value = true

  const payload = props.guest
    ? {
        sessionId: props.sessionId,
        durationSec: Math.max(0, Number(props.result?.durationSec) || 0),
        wrongQuestionIds: localWrongQuestionIds.value,
      }
    : {
        examId: props.result.id,
      }

  try {
    const data = await fetchExamResultReview(payload, {
      guest: props.guest,
      signal: controller.signal,
    })
    if (seq !== fetchSeq) return
    remoteSummary.value = data || null
  } catch (err) {
    if (seq !== fetchSeq || controller.signal.aborted || err?.name === 'AbortError' || err?.code === 'ERR_CANCELED') {
      return
    }
    failed.value = true
  } finally {
    if (seq === fetchSeq) {
      loading.value = false
      if (activeController === controller) activeController = null
    }
  }
}

function handleStartDrill() {
  if (!drillConfig.value) return
  emit('start-targeted-drill', { ...drillConfig.value })
}

watch(
  [
    () => props.reviewEnabled,
    () => props.result?.id,
    () => props.sessionId,
    () => props.guest,
    () => props.identityKey,
    resolvedSubject,
  ],
  () => {
    void loadReview()
  },
  { immediate: true, flush: 'post' },
)

onDeactivated(() => {
  lastRequestKey = ''
  abortActive()
})

onBeforeUnmount(() => {
  lastRequestKey = ''
  abortActive()
})
</script>

<style scoped>
.review-card {
  margin-bottom: 16px;
  padding: 16px 18px;
  border: 1px solid var(--exam-primary-border, #bfdbfe);
  border-radius: 12px;
  background: var(--exam-surface, #ffffff);
  color: var(--exam-ink, #0f172a);
}

.review-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 12px;
}

.review-title-wrap {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.review-spark {
  color: var(--exam-primary, #2563eb);
  font-size: 14px;
}

.review-title {
  margin: 0;
  color: var(--exam-ink, #0f172a);
  font-size: 15px;
  font-weight: 700;
}

.review-badge {
  display: inline-flex;
  align-items: center;
  padding: 2px 9px;
  border-radius: 999px;
  font-size: 11.5px;
  font-weight: 600;
}

.review-badge--good {
  border: 1px solid var(--exam-success-border, #a7f3d0);
  background: var(--exam-success-soft, #ecfdf5);
  color: var(--exam-success, #059669);
}

.review-badge--warn {
  border: 1px solid var(--exam-danger-border, #fecaca);
  background: var(--exam-danger-soft, #fef2f2);
  color: var(--exam-danger, #dc2626);
}

.review-degraded-tag {
  color: var(--exam-ink-muted, #64748b);
  font-size: 11.5px;
}

.review-loading {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 12px;
  border-radius: 8px;
  background: var(--exam-surface-soft, #f8fafc);
  color: var(--exam-ink-muted, #64748b);
  font-size: 13px;
}

.review-pulse {
  width: 8px;
  height: 8px;
  border-radius: 999px;
  background: var(--exam-primary, #2563eb);
  animation: review-pulse 1.2s ease-in-out infinite;
}

.review-body {
  display: grid;
  gap: 12px;
}

.review-pills {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 8px;
}

.review-pill {
  display: inline-flex;
  align-items: center;
  padding: 3px 10px;
  border-radius: 999px;
  border: 1px solid var(--exam-border, #e5e7eb);
  background: var(--exam-surface-soft, #f8fafc);
  color: var(--exam-ink-secondary, #334155);
  font-size: 12px;
  font-weight: 500;
  font-variant-numeric: tabular-nums;
}

.review-pill--pace {
  border-color: var(--exam-primary-border, #bfdbfe);
  background: var(--exam-primary-soft, #eff6ff);
  color: var(--exam-primary, #2563eb);
}

.review-pill--good {
  border-color: var(--exam-success-border, #a7f3d0);
  background: var(--exam-success-soft, #ecfdf5);
  color: var(--exam-success, #059669);
}

.review-pill--danger {
  border-color: var(--exam-danger-border, #fecaca);
  background: var(--exam-danger-soft, #fef2f2);
  color: var(--exam-danger, #dc2626);
}

.review-chart {
  padding: 10px 12px;
  border: 1px solid var(--exam-border, #e5e7eb);
  border-radius: 10px;
  background: var(--exam-surface-muted, #fafafa);
}

.review-section-label {
  margin: 0 0 8px;
  color: var(--exam-ink-secondary, #334155);
  font-size: 12px;
  font-weight: 600;
}

.review-bar-list {
  display: grid;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.review-bar-row {
  display: grid;
  grid-template-columns: minmax(90px, 160px) minmax(60px, 1fr) auto;
  align-items: center;
  gap: 10px;
}

.review-bar-label {
  color: var(--exam-ink, #0f172a);
  font-size: 12.5px;
  font-weight: 500;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.review-bar-track {
  min-width: 50px;
}

.review-bar-svg {
  display: block;
  width: 100%;
  height: 12px;
}

.review-bar-bg {
  fill: var(--exam-surface-soft, #e5e7eb);
}

.review-bar-fill--warn {
  fill: var(--exam-warning, #d97706);
}

.review-bar-fill--danger {
  fill: var(--exam-danger, #dc2626);
}

.review-bar-value {
  color: var(--exam-ink-secondary, #334155);
  font-size: 12px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  white-space: nowrap;
}

.review-ai-summary {
  margin: 0;
  padding: 10px 12px;
  border-left: 3px solid var(--exam-primary, #2563eb);
  border-radius: 0 8px 8px 0;
  background: var(--exam-surface-soft, #f8fafc);
  color: var(--exam-ink, #0f172a);
  font-size: 13.5px;
  line-height: 1.65;
}

.review-cta-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}

.review-drill-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  gap: 6px;
  min-height: 36px;
  padding: 0 16px;
  border: 1px solid var(--exam-primary, #2563eb);
  border-radius: 9px;
  background: var(--exam-primary, #2563eb);
  color: var(--exam-primary-fg, #ffffff);
  font: inherit;
  font-size: 13px;
  font-weight: 600;
  cursor: pointer;
  transition: background-color 150ms ease, border-color 150ms ease;
}

.review-drill-btn:hover {
  border-color: var(--exam-primary-hover, #1d4ed8);
  background: var(--exam-primary-hover, #1d4ed8);
}

.review-drill-btn:focus-visible {
  outline: 2px solid var(--exam-primary, #2563eb);
  outline-offset: 2px;
}

@keyframes review-pulse {
  50% {
    opacity: 0.35;
  }
}

@media (max-width: 600px) {
  .review-bar-row {
    grid-template-columns: minmax(0, 1fr) auto;
    gap: 5px 8px;
  }

  .review-bar-track {
    grid-column: 1 / -1;
    order: 3;
  }
}

@media (prefers-reduced-motion: reduce) {
  .review-pulse {
    animation: none;
  }
}
</style>

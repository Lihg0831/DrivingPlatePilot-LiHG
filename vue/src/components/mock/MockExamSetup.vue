<template>
  <section class="exam-setup" aria-labelledby="exam-setup-title">
    <div class="setup-header">
      <h2 id="exam-setup-title">{{ localWrongBook ? '错题巩固练习' : '开始模拟考试' }}</h2>
      <span
        v-if="localWrongBook"
        data-testid="wrong-book-mode-banner"
        class="wrong-book-badge"
      >
        错题巩固模式{{ wrongCount != null && wrongCount > 0 ? ` · ${wrongCount} 题待巩固` : '' }}
      </span>
    </div>
    <el-form class="setup-form" label-position="top" @submit="start">
      <el-form-item v-if="!subjectLocked" label="科目" class="field-subject">
        <div data-testid="setup-subject-field">
          <el-select v-model="localSubject" aria-label="选择科目">
            <el-option :value="1" label="科目一" />
            <el-option :value="4" label="科目四" />
          </el-select>
        </div>
      </el-form-item>
      <el-form-item v-if="allowWrongBookToggle" label="题库范围" class="field-wide">
        <div class="source-toggle-row" role="group" aria-label="题库范围">
          <button
            type="button"
            class="source-chip"
            :class="{ 'is-active': !localWrongBook }"
            :aria-pressed="!localWrongBook"
            data-testid="setup-normal-bank-toggle"
            @click="setWrongBook(false)"
          >
            全部题库
          </button>
          <button
            type="button"
            class="source-chip"
            :class="{ 'is-active': localWrongBook }"
            :aria-pressed="localWrongBook"
            data-testid="setup-wrong-book-toggle"
            @click="setWrongBook(true)"
          >
            错题巩固
          </button>
        </div>
      </el-form-item>
      <el-form-item label="模式" class="field-wide">
        <el-radio-group v-model="localMode" class="mode-group" aria-label="选择考试模式">
          <el-radio-button value="RANDOM">随机做题</el-radio-button>
          <el-radio-button value="SEQUENTIAL">顺序做题</el-radio-button>
          <el-radio-button v-if="!localWrongBook" value="SIMULATION">实战模拟</el-radio-button>
          <el-radio-button v-if="!guest && !localWrongBook" value="SMART_DRILL">AI 靶向特训</el-radio-button>
        </el-radio-group>
        <span v-if="localWrongBook" class="field-hint field-hint--block">
          错题巩固支持随机做题与顺序做题，答题后立即核对解析
        </span>
        <span v-else-if="localMode === 'SMART_DRILL'" class="field-hint field-hint--block">
          按 40% 高频错题 + 40% 相似变体 + 20% 薄弱强化智能组卷
        </span>
      </el-form-item>
      <el-form-item v-if="localMode === 'SMART_DRILL'" label="聚焦章节（可选）" class="field-wide">
        <div data-testid="setup-chapter-field">
          <el-select
            v-model="localChapter"
            clearable
            filterable
            placeholder="智能综合全科薄弱点（可指定章节）"
            aria-label="选择聚焦章节"
          >
            <el-option value="" label="智能综合全科薄弱点" />
            <el-option v-for="item in chapterOptions" :key="item" :value="item" :label="item" />
          </el-select>
        </div>
      </el-form-item>
      <el-form-item v-if="localMode === 'SEQUENTIAL'" label="起始题号">
        <el-input-number v-model="localStartQuestionNo" :min="1" :max="9999" aria-label="起始题号" />
      </el-form-item>
      <el-form-item v-if="allowStudyFilters" label="车型 / 地区 / 专项过滤（可选）" class="field-wide">
        <div data-testid="setup-study-filters" class="study-filters-grid">
          <label class="study-filter-cell">
            <span>准驾车型</span>
            <select
              v-model="localLicenseType"
              data-testid="setup-license-type-select"
              aria-label="选择准驾车型"
              class="study-filter-select"
            >
              <option value="ALL">通用（默认 C1/C2）</option>
              <option v-for="opt in LICENSE_TYPE_OPTIONS" :key="opt.code" :value="opt.code">
                {{ opt.label }}
              </option>
            </select>
          </label>
          <label class="study-filter-cell">
            <span>地区题库</span>
            <select
              v-model="localRegionCode"
              data-testid="setup-region-code-select"
              aria-label="选择地区题库"
              class="study-filter-select"
            >
              <option v-for="opt in REGION_OPTIONS" :key="opt.code" :value="opt.code">
                {{ opt.label }}
              </option>
            </select>
          </label>
          <label class="study-filter-cell">
            <span>专项分类</span>
            <select
              v-model="localSpecialTopic"
              data-testid="setup-special-topic-select"
              aria-label="选择专项分类"
              class="study-filter-select"
            >
              <option v-for="opt in SPECIAL_TOPIC_OPTIONS" :key="opt.code" :value="opt.code">
                {{ opt.label }}
              </option>
            </select>
          </label>
        </div>
      </el-form-item>
      <el-form-item label="题量">
        <div class="question-count-row">
          <el-input-number
            :key="localMode === 'SIMULATION' ? 'sim' : 'free'"
            v-model="displayedQuestionCount"
            :min="localWrongBook ? 1 : 5"
            :max="localMode === 'SMART_DRILL' ? 50 : 100"
            :disabled="localMode === 'SIMULATION'"
            aria-label="题量"
          />
          <div
            v-if="visibleCountPresets.length"
            class="count-presets"
            role="group"
            aria-label="常用题量快捷选择"
          >
            <button
              v-for="preset in visibleCountPresets"
              :key="preset.value"
              type="button"
              data-testid="question-count-preset"
              class="preset-chip"
              :class="{ 'is-active': localQuestionCount === preset.value }"
              :aria-pressed="localQuestionCount === preset.value"
              @click="localQuestionCount = preset.value"
            >
              {{ preset.label }}
            </button>
          </div>
          <span v-else-if="localMode === 'SIMULATION'" class="field-hint">实战模拟题量固定（{{ fixedSimulationCount }} 题）</span>
        </div>
      </el-form-item>
      <el-alert v-if="error" class="field-wide" :title="error" type="error" show-icon role="alert" />
      <el-button class="field-wide submit-button" native-type="submit" type="primary" :loading="loading" :disabled="loading">{{ resolvedActionLabel }}</el-button>
    </el-form>
  </section>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import {
  LICENSE_TYPE_OPTIONS,
  REGION_OPTIONS,
  SPECIAL_TOPIC_OPTIONS,
} from '@/features/exam/signAndGestureCatalog'

const props = defineProps({
  subject: { type: Number, default: 1 },
  mode: { type: String, default: 'RANDOM' },
  questionCount: { type: Number, default: 10 },
  startQuestionNo: { type: Number, default: 1 },
  wrongBook: { type: Boolean, default: false },
  wrongCount: { type: Number, default: null },
  allowWrongBookToggle: { type: Boolean, default: false },
  allowStudyFilters: { type: Boolean, default: true },
  guest: { type: Boolean, default: false },
  chapters: { type: Array, default: () => [] },
  chapter: { type: String, default: '' },
  licenseType: { type: String, default: '' },
  regionCode: { type: String, default: '' },
  specialTopic: { type: String, default: '' },
  actionLabel: { type: String, default: '开始考试' },
  loading: { type: Boolean, default: false },
  error: { type: String, default: '' },
})
const emit = defineEmits(['start'])
const QUESTION_COUNT_PRESETS = [10, 20, 50]
const SMART_DRILL_COUNT_PRESETS = [10, 15, 20, 30]

function sanitizeMode(mode, wrongBook, guest) {
  if (wrongBook && (mode === 'SIMULATION' || mode === 'SMART_DRILL')) return 'RANDOM'
  if (guest && mode === 'SMART_DRILL') return 'RANDOM'
  return mode
}

const localSubject = ref(props.subject || 1)
const localWrongBook = ref(Boolean(props.wrongBook))
const localMode = ref(sanitizeMode(props.mode, localWrongBook.value, props.guest))
const localQuestionCount = ref(props.questionCount)
const localStartQuestionNo = ref(props.startQuestionNo)
const localChapter = ref(typeof props.chapter === 'string' ? props.chapter.trim() : '')
const localLicenseType = ref(String(props.licenseType || 'ALL').trim().toUpperCase() || 'ALL')
const localRegionCode = ref(String(props.regionCode || 'ALL').trim().toUpperCase() || 'ALL')
const localSpecialTopic = ref(String(props.specialTopic || 'ALL').trim().toUpperCase() || 'ALL')
let syncingFromProps = false

const subjectLocked = computed(() => props.subject === 1 || props.subject === 4)
const fixedSimulationCount = computed(() => (localSubject.value === 4 ? 50 : 100))
const resolvedActionLabel = computed(() => {
  if (props.actionLabel === '重新开始' || props.actionLabel === '开始考试') return props.actionLabel
  if (localMode.value === 'SIMULATION') return '开始实战模拟'
  if (localMode.value === 'SMART_DRILL') return '开始靶向特训'
  if (localWrongBook.value) return '开始错题巩固'
  return props.actionLabel === '开始实战模拟' || props.actionLabel === '开始靶向特训' ? '开始练习' : props.actionLabel
})
const chapterOptions = computed(() => {
  const list = Array.isArray(props.chapters)
    ? props.chapters.map((item) => (typeof item === 'string' ? item.trim() : '')).filter(Boolean)
    : []
  const unique = [...new Set(list)]
  if (localChapter.value && !unique.includes(localChapter.value)) {
    unique.unshift(localChapter.value)
  }
  return unique
})
const displayedQuestionCount = computed({
  get: () => (localMode.value === 'SIMULATION' ? fixedSimulationCount.value : localQuestionCount.value),
  set: (value) => {
    if (localMode.value !== 'SIMULATION') {
      localQuestionCount.value = value
    }
  },
})
const visibleCountPresets = computed(() => {
  if (localMode.value === 'SIMULATION') return []
  if (localMode.value === 'SMART_DRILL') {
    return SMART_DRILL_COUNT_PRESETS.map((count) => ({ value: count, label: `${count} 题` }))
  }
  const wrongPool = Number(props.wrongCount)
  if (localWrongBook.value && Number.isFinite(wrongPool) && wrongPool > 0) {
    const cappedPool = Math.min(100, Math.floor(wrongPool))
    const presets = QUESTION_COUNT_PRESETS
      .filter((count) => count < cappedPool)
      .map((count) => ({ value: count, label: `${count} 题` }))
    presets.push({ value: cappedPool, label: `全部 ${cappedPool} 题` })
    return presets
  }
  return QUESTION_COUNT_PRESETS.map((count) => ({ value: count, label: `${count} 题` }))
})

watch(() => props.subject, (value) => { if (value) localSubject.value = value })
watch(
  [() => props.wrongBook, () => props.guest, () => props.mode, () => props.questionCount, () => props.chapter],
  ([nextWrongBook, nextGuest, nextMode, nextCount, nextChapter], [prevWrongBook, prevGuest, prevMode, prevCount, prevChapter]) => {
    syncingFromProps = true
    try {
      if (nextWrongBook !== prevWrongBook) {
        localWrongBook.value = Boolean(nextWrongBook)
      }
      if (nextCount && nextCount !== prevCount) {
        localQuestionCount.value = nextCount
      }
      if (nextChapter !== prevChapter) {
        localChapter.value = typeof nextChapter === 'string' ? nextChapter.trim() : ''
      }
      if (nextMode && nextMode !== prevMode) {
        localMode.value = sanitizeMode(nextMode, localWrongBook.value, nextGuest)
      } else if (nextWrongBook !== prevWrongBook || nextGuest !== prevGuest) {
        localMode.value = sanitizeMode(localMode.value, localWrongBook.value, nextGuest)
      }
    } finally {
      syncingFromProps = false
    }
  },
)
watch(
  localMode,
  (next, prev) => {
    if (syncingFromProps) return
    if (next === 'SMART_DRILL' && prev !== 'SMART_DRILL') {
      localQuestionCount.value = 15
    } else if (prev === 'SIMULATION' && next !== 'SIMULATION' && localQuestionCount.value === fixedSimulationCount.value) {
      localQuestionCount.value = 10
    }
  },
  { flush: 'sync' },
)
watch(() => props.startQuestionNo, (value) => { if (value) localStartQuestionNo.value = value })
watch(() => props.licenseType, (val) => {
  localLicenseType.value = String(val || 'ALL').trim().toUpperCase() || 'ALL'
})
watch(() => props.regionCode, (val) => {
  localRegionCode.value = String(val || 'ALL').trim().toUpperCase() || 'ALL'
})
watch(() => props.specialTopic, (val) => {
  localSpecialTopic.value = String(val || 'ALL').trim().toUpperCase() || 'ALL'
})

function setWrongBook(next) {
  localWrongBook.value = Boolean(next)
  localMode.value = sanitizeMode(localMode.value, localWrongBook.value, props.guest)
}

function start(event) {
  event?.preventDefault?.()
  const effectiveMode = sanitizeMode(localMode.value, localWrongBook.value, props.guest)
  const effectiveQuestionCount = effectiveMode === 'SIMULATION'
    ? (localSubject.value === 1 ? 100 : 50)
    : (effectiveMode === 'SMART_DRILL'
      ? Math.min(50, Math.max(5, Number(localQuestionCount.value) || 15))
      : localQuestionCount.value)
  const payload = {
    subject: localSubject.value,
    mode: effectiveMode,
    questionCount: effectiveQuestionCount,
    startQuestionNo: effectiveMode === 'SEQUENTIAL' ? localStartQuestionNo.value : 1,
  }
  if (localWrongBook.value) {
    payload.wrongBook = true
  }
  const trimmedChapter = typeof localChapter.value === 'string' ? localChapter.value.trim() : ''
  if (effectiveMode === 'SMART_DRILL' && trimmedChapter) {
    payload.chapter = trimmedChapter
  }
  if (localLicenseType.value && localLicenseType.value !== 'ALL') {
    payload.licenseType = localLicenseType.value
  }
  if (localRegionCode.value && localRegionCode.value !== 'ALL') {
    payload.regionCode = localRegionCode.value
  }
  if (localSpecialTopic.value && localSpecialTopic.value !== 'ALL') {
    payload.specialTopic = localSpecialTopic.value
  }
  emit('start', payload)
}
</script>

<style scoped>
.exam-setup {
  min-width: 0;
  color: var(--exam-ink, var(--hp-ink, #17231e));
}

h2 {
  margin: 0 0 20px;
  color: var(--exam-ink, var(--hp-ink, #17231e));
  font-size: 19px;
  font-weight: 600;
  letter-spacing: -0.01em;
}

.setup-form {
  display: grid;
  grid-template-columns: minmax(0, 1fr);
  gap: 2px;
  align-items: start;
}

.setup-form :deep(.el-form-item) {
  margin-bottom: 18px;
}

.setup-form :deep(.el-form-item__label) {
  color: var(--exam-ink-secondary, var(--hp-ink-secondary, #485850));
  font-weight: 600;
}

[data-testid="setup-chapter-field"],
[data-testid="setup-subject-field"] {
  width: 100%;
}

.setup-form :deep(.el-select) {
  width: 100%;
  max-width: 360px;
}

.setup-form :deep(.el-input-number) {
  width: 168px;
  max-width: 100%;
}

.question-count-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px 12px;
  width: 100%;
}

.count-presets {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.preset-chip {
  min-height: 32px;
  padding: 0 12px;
  border: 1px solid var(--exam-border, var(--hp-border, #e2d9c8));
  border-radius: 8px;
  background: var(--exam-surface, var(--hp-surface, #fffdf9));
  color: var(--exam-ink-secondary, var(--hp-ink-secondary, #485850));
  font: inherit;
  font-size: 12.5px;
  font-weight: 600;
  cursor: pointer;
  transition: border-color 160ms ease, background-color 160ms ease, color 160ms ease;
}

.preset-chip:hover {
  border-color: var(--exam-primary, var(--hp-green, #0e6b4b));
  color: var(--exam-primary, var(--hp-green, #0e6b4b));
}

.preset-chip.is-active {
  border-color: var(--exam-primary, var(--hp-green, #0e6b4b));
  background: var(--exam-primary-soft, var(--hp-green-tint, #eaf7f1));
  color: var(--exam-primary, var(--hp-green, #0e6b4b));
}

.preset-chip:focus-visible {
  outline: 2px solid var(--exam-primary, var(--hp-green, #0e6b4b));
  outline-offset: 2px;
}

.field-wide {
  grid-column: 1 / -1;
}

.submit-button {
  justify-self: start;
  min-width: 148px;
  min-height: 40px;
  margin-top: 4px;
  border-radius: 10px;
  font-weight: 600;
}

.mode-group {
  display: flex;
  width: 100%;
}

.mode-group :deep(.el-radio-button) {
  flex: 1 1 0;
}

.mode-group :deep(.el-radio-button__inner) {
  width: 100%;
  border-color: var(--exam-border, var(--hp-border, #e2d9c8));
  background: var(--exam-surface, var(--hp-surface, #fffdf9));
  color: var(--exam-ink-secondary, var(--hp-ink-secondary, #485850));
  transition: background-color 160ms ease, border-color 160ms ease, color 160ms ease;
}

.mode-group :deep(.el-radio-button__original-radio:checked + .el-radio-button__inner) {
  border-color: var(--exam-primary, var(--hp-green, #0e6b4b));
  background: var(--exam-primary, var(--hp-green, #0e6b4b));
  color: var(--exam-primary-fg, #ffffff);
  box-shadow: -1px 0 0 0 var(--exam-primary, var(--hp-green, #0e6b4b));
}

.setup-header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 12px;
  margin-bottom: 20px;
}

.setup-header h2 {
  margin: 0;
}

.wrong-book-badge {
  display: inline-flex;
  align-items: center;
  padding: 3px 10px;
  border-radius: 999px;
  border: 1px solid var(--exam-primary-border, var(--hp-green-line, #b5dfcc));
  background: var(--exam-primary-soft, var(--hp-green-tint, #eaf7f1));
  color: var(--exam-primary, var(--hp-green, #0e6b4b));
  font-size: 12px;
  font-weight: 600;
}

.source-toggle-row {
  display: inline-flex;
  flex-wrap: wrap;
  gap: 8px;
}

.source-chip {
  min-height: 32px;
  padding: 0 14px;
  border: 1px solid var(--exam-border, var(--hp-border, #e2d9c8));
  border-radius: 8px;
  background: var(--exam-surface, var(--hp-surface, #fffdf9));
  color: var(--exam-ink-secondary, var(--hp-ink-secondary, #485850));
  font: inherit;
  font-size: 13px;
  font-weight: 500;
  cursor: pointer;
}

.source-chip.is-active {
  border-color: var(--exam-primary, var(--hp-green, #0e6b4b));
  background: var(--exam-primary-soft, var(--hp-green-tint, #eaf7f1));
  color: var(--exam-primary, var(--hp-green, #0e6b4b));
  font-weight: 600;
}

.question-count-row .field-hint {
  margin-left: 0;
}

.field-hint--block {
  display: block;
  margin: 6px 0 0;
}

.field-hint {
  margin-left: 10px;
  color: var(--exam-ink-muted, var(--hp-ink-muted, #62716a));
  font-size: 12px;
}

.setup-form :deep(.el-alert) {
  margin-bottom: 16px;
}

.study-filters-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 8px;
  width: 100%;
}

.study-filter-cell {
  display: flex;
  flex-direction: column;
  gap: 4px;
  min-width: 0;
  font-size: 11.5px;
  color: var(--exam-ink-muted, var(--hp-ink-muted, #62716a));
}

.study-filter-select {
  height: 36px;
  width: 100%;
  min-width: 0;
  padding: 0 8px;
  border: 1px solid var(--exam-border, var(--hp-border, #e2d9c8));
  border-radius: 8px;
  background: var(--exam-surface, var(--hp-surface, #fffdf9));
  color: var(--exam-ink, var(--hp-ink, #17231e));
  font: inherit;
  font-size: 12.5px;
  font-weight: 500;
}

@media (max-width: 640px) {
  .setup-form {
    grid-template-columns: 1fr;
  }

  .study-filters-grid {
    grid-template-columns: 1fr;
  }
}
</style>

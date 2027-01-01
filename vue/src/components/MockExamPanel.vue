<template>
  <div class="mock-exam-panel" :class="`phase-${state.phase}`">
    <MockExamSetup
      v-if="state.phase === 'SETUP'"
      :subject="setupConfig.subject"
      :mode="setupConfig.mode"
      :question-count="setupConfig.questionCount || defaultQuestionCount"
      :start-question-no="setupConfig.startQuestionNo || 1"
      :wrong-book="Boolean(setupConfig.wrongBook)"
      :wrong-count="setupConfig.wrongCount"
      :allow-wrong-book-toggle="!guest && !focusMode"
      :guest="guest"
      :chapters="chapters"
      :chapter="setupConfig.chapter"
      :license-type="setupConfig.licenseType"
      :region-code="setupConfig.regionCode"
      :special-topic="setupConfig.specialTopic"
      :action-label="setupActionLabel"
      :loading="starting"
      :error="state.error"
      @start="handleStart"
    />
    <ExamWorkspace
      v-else-if="state.phase === 'ACTIVE'"
      :state="state"
      :guest="guest"
      :identity-key="identityKey"
      @update-answer="session.selectAnswer"
      @previous="session.previous"
      @confirm="handleConfirm"
      @next="handleNext"
      @jump="session.jumpTo"
      @retry="session.retryCurrent"
      @toggle-favorite="handleFavorite"
      @toggle-marked="handleMarked"
      @abandon="handleAbandon"
    />
    <ExamResult
      v-else-if="state.phase === 'RESULT'"
      :result="state.result"
      :marked-ids="state.markedByQuestion"
      :questions="state.questions"
      :guest="guest"
      :session-id="state.sessionId"
      :subject="state.subject"
      :identity-key="identityKey"
      :review-enabled="true"
      @restart="handleRestart"
      @close="handleAbandon"
      @start-targeted-drill="handleStartTargetedDrill"
      @practice-similar="handleStartTargetedDrill"
    />
  </div>
</template>

<script setup>
import { computed, ref, toRef, watch } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
import { mockPublicStart, mockStart } from '@/api/biz'
import { isHandledApiError } from '@/api/request'
import ExamResult from './mock/ExamResult.vue'
import ExamWorkspace from './mock/ExamWorkspace.vue'
import MockExamSetup from './mock/MockExamSetup.vue'
import { useMockExamSession } from '@/features/mock/useMockExamSession'

const props = defineProps({
  guest: { type: Boolean, default: false },
  subject: { type: Number, default: null },
  identityKey: { type: [String, Number], default: '' },
  focusMode: { type: Boolean, default: false },
  startConfig: { type: Object, default: null },
  chapters: { type: Array, default: () => [] },
})
const emit = defineEmits(['close', 'start', 'phase-change', 'mode-change'])
async function onSimulationFail({ progress }) {
  try {
    await ElMessageBox.confirm(
      `当前已错 ${progress?.wrongCount ?? 0} 题，已低于90分及格线。是否继续答题？`,
      '实战演练判负',
      { confirmButtonText: '继续答题', cancelButtonText: '终止考试', type: 'warning' },
    )
    ElMessage.info('已低于及格线，可继续作答')
    return 'continue'
  } catch {
    ElMessage.info('已终止考试')
    return 'terminate'
  }
}
const pendingStartFilters = ref({
  licenseType: '',
  regionCode: '',
  specialTopic: '',
})
const session = useMockExamSession({
  guest: toRef(props, 'guest'),
  identityKey: toRef(props, 'identityKey'),
  subject: toRef(props, 'subject'),
  onSimulationFail,
  api: {
    start: (basePayload, reqConfig) => {
      const filters = pendingStartFilters.value || {}
      const merged = {
        ...basePayload,
        ...(filters.licenseType ? { licenseType: filters.licenseType } : {}),
        ...(filters.regionCode ? { regionCode: filters.regionCode } : {}),
        ...(filters.specialTopic ? { specialTopic: filters.specialTopic } : {}),
      }
      const fn = props.guest ? mockPublicStart : mockStart
      return fn(merged, reqConfig)
    },
  },
})
const { state } = session
watch(
  () => state.phase,
  (phase) => {
    emit('phase-change', phase || 'SETUP')
  },
  { immediate: true },
)
const starting = ref(false)
const setupConfig = computed(() => ({
  subject: props.startConfig?.subject ?? props.subject ?? state.subject,
  mode: ['RANDOM', 'SEQUENTIAL', 'SIMULATION', 'SMART_DRILL'].includes(props.startConfig?.mode) ? props.startConfig.mode : state.mode,
  questionCount: props.startConfig?.questionCount ?? state.questionCount,
  startQuestionNo: props.startConfig?.startQuestionNo ?? state.startQuestionNo,
  boundaryMode: props.startConfig?.boundaryMode ?? state.boundaryMode,
  wrongBook: props.startConfig?.wrongBook ?? state.wrongBook,
  wrongCount: props.startConfig?.wrongCount ?? state.wrongCount,
  chapter: props.startConfig?.chapter ?? state.chapter ?? '',
  licenseType: props.startConfig?.licenseType ?? '',
  regionCode: props.startConfig?.regionCode ?? '',
  specialTopic: props.startConfig?.specialTopic ?? '',
}))
const defaultQuestionCount = computed(() => {
  const mode = setupConfig.value.mode
  if (mode === 'SIMULATION') return setupConfig.value.subject === 1 ? 100 : 50
  if (mode === 'SMART_DRILL') return 15
  return 10
})
const setupActionLabel = computed(() => {
  if (state.submissionFailed) return '重新开始'
  if (!props.focusMode) return '开始考试'
  if (setupConfig.value.mode === 'SIMULATION') return '开始实战模拟'
  if (setupConfig.value.mode === 'SMART_DRILL') return '开始靶向特训'
  return '开始练习'
})

async function handleStart(payload) {
  if (starting.value) return
  starting.value = true
  try {
    const context = {}
    const isSmartDrill = payload.mode === 'SMART_DRILL'
    const isWrongBook = isSmartDrill
      ? false
      : (payload.wrongBook !== undefined
        ? Boolean(payload.wrongBook)
        : Boolean(setupConfig.value.wrongBook))
    if (isSmartDrill) {
      context.wrongBook = false
      context.boundaryMode = null
    } else if (isWrongBook) {
      context.boundaryMode = setupConfig.value.boundaryMode || 'WRONG_BOOK'
      context.wrongBook = true
      if (setupConfig.value.wrongCount != null) context.wrongCount = setupConfig.value.wrongCount
    } else if (setupConfig.value.boundaryMode && setupConfig.value.boundaryMode !== 'WRONG_BOOK') {
      context.boundaryMode = setupConfig.value.boundaryMode
    }
    const startPayload = { ...payload, ...context }
    pendingStartFilters.value = {
      licenseType: payload.licenseType && payload.licenseType !== 'ALL' ? payload.licenseType : '',
      regionCode: payload.regionCode && payload.regionCode !== 'ALL' ? payload.regionCode : '',
      specialTopic: payload.specialTopic && payload.specialTopic !== 'ALL' ? payload.specialTopic : '',
    }
    const response = await session.start(startPayload)
    if (state.error) {
      if (!state.errorHandled) ElMessage.error(state.error)
    } else if (response !== false && state.phase === 'ACTIVE') {
      emit('mode-change', state.startedMode)
      emit('start', { ...startPayload, subject: state.subject, mode: state.startedMode,
        ...(state.boundaryMode ? { boundaryMode: state.boundaryMode } : {}),
        ...(state.wrongBook ? { wrongBook: true } : {}),
        ...(state.wrongCount != null ? { wrongCount: state.wrongCount } : {}),
      })
    }
  } catch (error) {
    if (!isHandledApiError(error)) ElMessage.error(error?.message || '考试开始失败')
  } finally {
    starting.value = false
  }
}

async function handleStartTargetedDrill(drillPayload = {}) {
  const seedQuestionIds = Array.isArray(drillPayload.seedQuestionIds)
    ? drillPayload.seedQuestionIds.map((id) => Number(id)).filter((id) => Number.isFinite(id) && id > 0)
    : []
  const chapter = typeof drillPayload.chapter === 'string' ? drillPayload.chapter.trim() : ''
  const nextPayload = {
    subject: Number(drillPayload.subject ?? state.subject ?? props.subject) || 1,
    mode: 'SMART_DRILL',
    questionCount: Number(drillPayload.questionCount) || 10,
    startQuestionNo: 1,
    wrongBook: false,
    boundaryMode: null,
    ...(seedQuestionIds.length ? { seedQuestionIds } : {}),
    ...(chapter ? { chapter } : {}),
  }
  await handleStart(nextPayload)
}

async function handleConfirm() {
  try {
    await session.confirmAnswer()
  } catch (error) {
    if (!isHandledApiError(error)) ElMessage.error(error?.message || '判题失败，请重试')
  }
}

async function handleNext() {
  try {
    await session.next()
  } catch (error) {
    if (!isHandledApiError(error)) ElMessage.error(error?.message || state.error || '操作失败，请重试')
  }
}

async function handleFavorite() {
  try {
    await session.toggleFavorite()
  } catch (error) {
    if (!isHandledApiError(error)) ElMessage.error(error?.message || '收藏保存失败')
  }
}

async function handleMarked() {
  try {
    await session.toggleMarked()
  } catch (error) {
    if (!isHandledApiError(error)) ElMessage.error(error?.message || '标记保存失败')
  }
}

async function requestAbandon() {
  if (state.phase === 'ACTIVE') {
    try {
      await ElMessageBox.confirm('确定放弃本次考试吗？当前进度不会提交。', '放弃考试', {
        confirmButtonText: '放弃', cancelButtonText: '继续答题', type: 'warning',
      })
    } catch {
      return false
    }
  }
  session.abandon()
  return true
}

async function handleAbandon() {
  if (!await requestAbandon()) return
  emit('close')
}

function handleRestart() {
  session.abandon()
}

defineExpose({
  abandon: () => session.abandon(),
  requestAbandon,
  startTargetedDrill: handleStartTargetedDrill,
  getPhase: () => state.phase,
})
</script>

<style scoped>
.mock-exam-panel {
  min-width: 0;
  color: var(--exam-ink, var(--hp-ink, #17231e));
  --el-color-primary: var(--exam-primary, var(--hp-green, #0e6b4b));
  --el-color-primary-light-3: var(--exam-primary-hover, var(--hp-green-vivid, #158f64));
  --el-color-primary-light-5: var(--exam-primary-border, var(--hp-green-line, #b5dfcc));
  --el-color-primary-light-7: var(--exam-primary-border, var(--hp-green-line, #b5dfcc));
  --el-color-primary-light-8: var(--exam-primary-soft, var(--hp-green-tint, #eaf7f1));
  --el-color-primary-light-9: var(--exam-primary-soft, var(--hp-green-tint, #eaf7f1));
  --el-color-primary-dark-2: var(--exam-primary-hover, var(--hp-green-vivid, #158f64));
  --el-bg-color: var(--exam-surface, var(--hp-surface, #fffdf9));
  --el-bg-color-overlay: var(--exam-surface, var(--hp-surface, #fffdf9));
  --el-fill-color: var(--exam-surface-soft, var(--hp-surface-soft, #f5efe2));
  --el-fill-color-blank: var(--exam-surface, var(--hp-surface, #fffdf9));
  --el-fill-color-light: var(--exam-surface-soft, var(--hp-surface-soft, #f5efe2));
  --el-fill-color-lighter: var(--exam-surface-muted, #faf7f0);
  --el-border-color: var(--exam-border, var(--hp-border, #e2d9c8));
  --el-border-color-light: var(--exam-border, var(--hp-border, #e2d9c8));
  --el-border-color-lighter: var(--exam-surface-soft, var(--hp-surface-soft, #f5efe2));
  --el-text-color-primary: var(--exam-ink, var(--hp-ink, #17231e));
  --el-text-color-regular: var(--exam-ink-secondary, var(--hp-ink-secondary, #485850));
  --el-text-color-secondary: var(--exam-ink-muted, var(--hp-ink-muted, #62716a));
  --el-color-success: var(--exam-success, var(--hp-green, #0e6b4b));
  --el-color-warning: var(--exam-warning, var(--hp-amber-text, #8a5600));
  --el-color-warning-light-9: var(--exam-warning-soft, var(--hp-amber-tint, #fff6df));
  --el-color-error: var(--exam-danger, var(--hp-danger, #c94a4a));
  --el-color-error-light-9: var(--exam-danger-soft, var(--hp-coral-tint, #fff1eb));
  --el-color-danger: var(--exam-danger, var(--hp-danger, #c94a4a));
  --el-color-danger-light-9: var(--exam-danger-soft, var(--hp-coral-tint, #fff1eb));
}
</style>

<template>
  <div class="mock-exam-panel" :class="`phase-${state.phase}`">
    <MockExamSetup
      v-if="state.phase === 'SETUP'"
      :subject="setupConfig.subject"
      :mode="setupConfig.mode"
      :question-count="setupConfig.questionCount || defaultQuestionCount"
      :start-question-no="setupConfig.startQuestionNo || 1"
      :action-label="setupActionLabel"
      :loading="starting"
      :error="state.error"
      @start="handleStart"
    />
    <ExamWorkspace
      v-else-if="state.phase === 'ACTIVE'"
      :state="state"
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
      @restart="handleRestart"
      @close="handleAbandon"
    />
  </div>
</template>

<script setup>
import { computed, ref, toRef } from 'vue'
import { ElMessage, ElMessageBox } from 'element-plus'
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
})
const emit = defineEmits(['close', 'start'])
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
const session = useMockExamSession({ guest: toRef(props, 'guest'), identityKey: toRef(props, 'identityKey'), subject: toRef(props, 'subject'), onSimulationFail })
const { state } = session
const starting = ref(false)
const defaultQuestionCount = computed(() => state.mode === 'SIMULATION' ? (state.subject === 1 ? 100 : 50) : 10)
const setupConfig = computed(() => ({
  subject: props.startConfig?.subject ?? props.subject ?? state.subject,
  mode: ['RANDOM', 'SEQUENTIAL', 'SIMULATION'].includes(props.startConfig?.mode) ? props.startConfig.mode : state.mode,
  questionCount: props.startConfig?.questionCount ?? state.questionCount,
  startQuestionNo: props.startConfig?.startQuestionNo ?? state.startQuestionNo,
  boundaryMode: props.startConfig?.boundaryMode ?? state.boundaryMode,
  wrongBook: props.startConfig?.wrongBook ?? state.wrongBook,
  wrongCount: props.startConfig?.wrongCount ?? state.wrongCount,
}))
const setupActionLabel = computed(() => {
  if (state.submissionFailed) return '重新开始'
  if (!props.focusMode) return '开始考试'
  return setupConfig.value.mode === 'SIMULATION' ? '开始实战模拟' : '开始练习'
})

async function handleStart(payload) {
  if (starting.value) return
  starting.value = true
  try {
    const context = {}
    if (setupConfig.value.boundaryMode) context.boundaryMode = setupConfig.value.boundaryMode
    if (setupConfig.value.wrongBook) context.wrongBook = true
    if (setupConfig.value.wrongCount != null) context.wrongCount = setupConfig.value.wrongCount
    const startPayload = { ...payload, ...context }
    const response = await session.start(startPayload)
    if (state.error) ElMessage.error(state.error)
    else if (response !== false && state.phase === 'ACTIVE') {
      emit('start', { ...startPayload, subject: state.subject, mode: state.startedMode,
        ...(state.boundaryMode ? { boundaryMode: state.boundaryMode } : {}),
        ...(state.wrongBook ? { wrongBook: true } : {}),
        ...(state.wrongCount != null ? { wrongCount: state.wrongCount } : {}),
      })
    }
  } catch (error) {
    ElMessage.error(error?.message || '考试开始失败')
  } finally {
    starting.value = false
  }
}

async function handleConfirm() {
  try {
    await session.confirmAnswer()
  } catch (error) {
    ElMessage.error(error?.message || '判题失败，请重试')
  }
}

async function handleNext() {
  try {
    await session.next()
  } catch (error) {
    ElMessage.error(error?.message || state.error || '操作失败，请重试')
  }
}

async function handleFavorite() {
  try {
    await session.toggleFavorite()
  } catch (error) {
    ElMessage.error(error?.message || '收藏保存失败')
  }
}

async function handleMarked() {
  try {
    await session.toggleMarked()
  } catch (error) {
    ElMessage.error(error?.message || '标记保存失败')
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
  getPhase: () => state.phase,
})
</script>

<style scoped>
.mock-exam-panel { min-width: 0; }
</style>

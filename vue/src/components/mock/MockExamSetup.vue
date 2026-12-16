<template>
  <section class="exam-setup" aria-labelledby="exam-setup-title">
    <h2 id="exam-setup-title">开始模拟考试</h2>
    <el-form class="setup-form" label-position="top" @submit="start">
      <el-form-item v-if="!subjectLocked" label="科目" class="field-subject">
        <div data-testid="setup-subject-field">
          <el-select v-model="localSubject" aria-label="选择科目">
            <el-option :value="1" label="科目一" />
            <el-option :value="4" label="科目四" />
          </el-select>
        </div>
      </el-form-item>
      <el-form-item label="模式" class="field-wide">
        <el-radio-group v-model="localMode" class="mode-group" aria-label="选择考试模式">
          <el-radio-button value="RANDOM">随机做题</el-radio-button>
          <el-radio-button value="SEQUENTIAL">顺序做题</el-radio-button>
          <el-radio-button value="SIMULATION">实战模拟</el-radio-button>
        </el-radio-group>
      </el-form-item>
      <el-form-item v-if="localMode === 'SEQUENTIAL'" label="起始题号">
        <el-input-number v-model="localStartQuestionNo" :min="1" :max="9999" aria-label="起始题号" />
      </el-form-item>
      <el-form-item label="题量">
        <el-input-number v-model="localQuestionCount" :min="5" :max="100" :disabled="localMode === 'SIMULATION'" aria-label="题量" />
        <span v-if="localMode === 'SIMULATION'" class="field-hint">实战模拟题量固定</span>
      </el-form-item>
      <el-alert v-if="error" class="field-wide" :title="error" type="error" show-icon role="alert" />
      <el-button class="field-wide submit-button" native-type="submit" type="primary" :loading="loading" :disabled="loading">{{ actionLabel }}</el-button>
    </el-form>
  </section>
</template>

<script setup>
import { computed, ref, watch } from 'vue'

const props = defineProps({
  subject: { type: Number, default: 1 },
  mode: { type: String, default: 'RANDOM' },
  questionCount: { type: Number, default: 10 },
  startQuestionNo: { type: Number, default: 1 },
  actionLabel: { type: String, default: '开始考试' },
  loading: { type: Boolean, default: false },
  error: { type: String, default: '' },
})
const emit = defineEmits(['start'])
const localSubject = ref(props.subject || 1)
const localMode = ref(props.mode)
const localQuestionCount = ref(props.questionCount)
const localStartQuestionNo = ref(props.startQuestionNo)
const subjectLocked = computed(() => props.subject === 1 || props.subject === 4)

watch(() => props.subject, (value) => { if (value) localSubject.value = value })
watch(() => props.mode, (value) => { if (value) localMode.value = value })
watch(() => props.questionCount, (value) => { if (value) localQuestionCount.value = value })
watch(() => props.startQuestionNo, (value) => { if (value) localStartQuestionNo.value = value })

function start(event) {
  event?.preventDefault?.()
  emit('start', {
    subject: localSubject.value,
    mode: localMode.value,
    questionCount: localMode.value === 'SIMULATION'
      ? (localSubject.value === 1 ? 100 : 50)
      : localQuestionCount.value,
    startQuestionNo: localMode.value === 'SEQUENTIAL' ? localStartQuestionNo.value : 1,
  })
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
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 20px;
  align-items: start;
}

.setup-form :deep(.el-form-item) {
  margin-bottom: 18px;
}

.setup-form :deep(.el-form-item__label) {
  color: var(--exam-ink-secondary, var(--hp-ink-secondary, #485850));
  font-weight: 500;
}

.setup-form :deep(.el-select),
.setup-form :deep(.el-input-number) {
  width: 100%;
}

.field-wide {
  grid-column: 1 / -1;
}

.submit-button {
  justify-self: start;
  min-width: 128px;
  border-radius: 8px;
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

.field-hint {
  margin-left: 10px;
  color: var(--exam-ink-muted, var(--hp-ink-muted, #62716a));
  font-size: 12px;
}

.setup-form :deep(.el-alert) {
  margin-bottom: 16px;
}

@media (max-width: 640px) {
  .setup-form {
    grid-template-columns: 1fr;
  }
}
</style>

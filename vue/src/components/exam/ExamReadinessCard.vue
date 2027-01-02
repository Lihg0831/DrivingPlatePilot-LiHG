<template>
  <ExamCollaborationWorkbench
    :selected-subject="selectedSubject"
    :readiness="readiness"
    :readiness-loading="readinessLoading"
    :readiness-error="readinessError"
    :records="records"
    :official-url="officialUrl"
    :remote-reachable="remoteReachable"
    @select-subject="emit('select-subject', $event)"
    @retry-readiness="emit('retry-readiness')"
    @start-submit="emit('start-submit', $event)"
    @go-mock-exam="emit('go-mock-exam', $event)"
    @open-official-sync="emit('open-official-sync', $event)"
    @open-official-portal="emit('open-official-portal')"
  />
</template>

<script setup>
import ExamCollaborationWorkbench from '@/components/exam/ExamCollaborationWorkbench.vue'

defineProps({
  selectedSubject: { type: String, required: true },
  readiness: { type: Object, default: null },
  readinessLoading: Boolean,
  readinessError: { type: String, default: '' },
  records: { type: Array, default: () => [] },
  officialUrl: { type: String, default: '' },
  remoteReachable: { type: Boolean, default: null },
})

const emit = defineEmits([
  'select-subject',
  'retry-readiness',
  'start-submit',
  'go-mock-exam',
  'open-official-sync',
  'open-official-portal',
])
</script>

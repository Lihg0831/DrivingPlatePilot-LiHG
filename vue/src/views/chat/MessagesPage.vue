<template>
  <div class="h-[calc(100vh-110px)] min-h-[560px]">
    <ChatWorkspace
      mode="WORKSPACE"
      :initial-tab="initialTab"
      :initial-conv-id="initialConvId"
      :initial-feedback-id="initialFeedbackId"
    />
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { useRoute } from 'vue-router'
import ChatWorkspace from '@/components/chat/ChatWorkspace.vue'

defineOptions({ name: 'WsMessages' })

const route = useRoute()

const initialTab = computed(() => (route.query.tab === 'feedback' ? 'feedback' : 'chat'))
const initialConvId = computed(() => {
  const v = Number(route.query.convId)
  return Number.isFinite(v) && v > 0 ? v : null
})
const initialFeedbackId = computed(() => {
  const v = Number(route.query.feedbackId)
  return Number.isFinite(v) && v > 0 ? v : null
})
</script>

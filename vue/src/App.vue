<template>
  <RouterView />
  <WorkspacePortalOverlay />
  <AgentRunNotificationHost />
</template>

<script setup>
import AgentRunNotificationHost from '@/components/ai/AgentRunNotificationHost.vue'
import WorkspacePortalOverlay from '@/components/portal/WorkspacePortalOverlay.vue'
</script>
<template>
  <RouterView />
  <WorkspacePortalOverlay />
  <AgentRunNotificationHost />
  <SandboxRoleBar />
</template>

<script setup>
import AgentRunNotificationHost from '@/components/ai/AgentRunNotificationHost.vue'
import SandboxRoleBar from '@/components/common/SandboxRoleBar.vue'
import WorkspacePortalOverlay from '@/components/portal/WorkspacePortalOverlay.vue'
</script>
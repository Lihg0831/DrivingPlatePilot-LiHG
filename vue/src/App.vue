<template>
  <RouterView />
  <WorkspacePortalOverlay />
  <AgentRunNotificationHost />
  <SandboxRoleBar />
  <ConsentPromptDialog />
</template>

<script setup>
import { defineAsyncComponent } from 'vue'
import AgentRunNotificationHost from '@/components/ai/AgentRunNotificationHost.vue'
import SandboxRoleBar from '@/components/common/SandboxRoleBar.vue'
import WorkspacePortalOverlay from '@/components/portal/WorkspacePortalOverlay.vue'

const ConsentPromptDialog = defineAsyncComponent(() => import('@/components/compliance/ConsentPromptDialog.vue'))
</script>

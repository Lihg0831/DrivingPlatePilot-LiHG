<template>
  <section id="ai" class="home-section" aria-labelledby="ai-title">
    <div class="ai-heading"><div><p class="eyebrow">AI SUPPORT</p><h2 id="ai-title">AI 学车助手</h2></div><span class="role-badge">{{ props.roleLabel }}模式</span></div>
    <p class="ai-description">{{ props.description }}</p>
    <AiChatPanel v-bind="props" :show-header="false" />
  </section>
</template>

<script setup>
import AiChatPanel from '@/components/ai/AiChatPanel.vue'

const props = defineProps({
  roleLabel: { type: String, required: true },
  description: { type: String, required: true },
  prompts: { type: Array, default: () => [] },
})
</script>

<style scoped>
.home-section { padding: 76px 0; }.ai-heading { display: flex; align-items: center; justify-content: space-between; gap: 16px; }.eyebrow { margin: 0 0 8px; color: var(--ydt-blue); font-size: 12px; font-weight: 800; letter-spacing: .08em; } h2 { margin: 0; color: var(--ydt-navy); font-size: 32px; }.role-badge { padding: 6px 10px; border: 1px solid #b8e5d8; border-radius: 999px; background: #effbf7; color: #168468; font-size: 12px; font-weight: 700; }.ai-description { margin: 10px 0 22px; color: var(--ydt-muted); }
</style>

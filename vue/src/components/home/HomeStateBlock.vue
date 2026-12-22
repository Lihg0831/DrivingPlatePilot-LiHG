<template>
  <div class="home-state-block">
    <div v-if="loading" class="state-skeleton">
      <span></span><span></span><span></span><p>正在加载...</p>
    </div>
    <div v-else-if="error" class="state-error">
      加载失败：{{ error }}
      <button type="button" class="text-button" @click="emit('retry')">重试</button>
    </div>
    <div v-else-if="!items.length" class="state-empty">暂无数据</div>
    <slot v-else />
  </div>
</template>

<script setup>
defineProps({
  loading: Boolean,
  error: { type: String, default: '' },
  items: { type: Array, default: () => [] },
})
const emit = defineEmits(['retry'])
</script>

<style scoped>
.text-button {
  min-block-size: 30px;
  padding: 0 4px;
  border: 0;
  border-radius: 6px;
  background: transparent;
  color: var(--hp-primary, #2563eb);
  cursor: pointer;
  font: inherit;
  font-size: 12px;
  font-weight: 600;
}

.text-button:focus-visible {
  outline: 2px solid var(--hp-primary, #2563eb);
  outline-offset: 2px;
}

.state-error {
  padding: 16px 0;
  color: var(--hp-danger, #dc2626);
  font-size: 13px;
  font-weight: 600;
}

.state-empty {
  padding: 24px 0;
  color: var(--hp-ink-muted, #64748b);
  font-size: 13px;
}

.state-error .text-button {
  margin-inline-start: 12px;
}

.state-skeleton {
  display: grid;
  gap: 10px;
  padding: 16px 0;
}

.state-skeleton span {
  display: block;
  inline-size: 100%;
  block-size: 14px;
  border-radius: 6px;
  background: #e2e8f0;
}

.state-skeleton span:nth-child(2) { inline-size: 82%; }
.state-skeleton span:nth-child(3) { inline-size: 58%; }

.state-skeleton p {
  margin: 2px 0 0;
  color: var(--hp-ink-muted, #64748b);
  font-size: 12px;
}

@media (prefers-reduced-motion: no-preference) {
  .state-skeleton span {
    animation: hp-state-pulse 1.5s ease-in-out infinite;
  }
}

@keyframes hp-state-pulse {
  0%, 100% { opacity: 0.55; }
  50% { opacity: 1; }
}
</style>

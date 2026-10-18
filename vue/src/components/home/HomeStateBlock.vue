<template>
  <div>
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
.text-button { min-height: 30px; padding: 0; border: 0; background: transparent; color: var(--ydt-blue); cursor: pointer; font: inherit; font-size: 12px; font-weight: 700; }
.text-button:focus-visible { outline: 3px solid var(--ydt-blue); outline-offset: 3px; }
.state-error { padding: 16px 0; color: var(--ydt-danger); }
.state-empty { padding: 24px 0; color: var(--ydt-muted); }
.state-error .text-button { margin-left: 12px; }
.state-skeleton { display: grid; gap: 10px; padding: 16px 0; }
.state-skeleton span { display: block; width: 100%; height: 14px; border-radius: 4px; background: var(--ydt-surface-muted); animation: ydt-skeleton-pulse 1.4s ease-in-out infinite; }
.state-skeleton span:nth-child(2) { width: 82%; }
.state-skeleton span:nth-child(3) { width: 58%; }
.state-skeleton p { margin: 2px 0 0; color: var(--ydt-muted); }
@keyframes ydt-skeleton-pulse { 0%, 100% { opacity: .55; } 50% { opacity: 1; } }
@media (prefers-reduced-motion: reduce) { .state-skeleton span { animation: none; } }
</style>

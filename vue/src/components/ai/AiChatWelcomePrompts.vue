<template>
  <div class="ai-welcome" data-testid="ai-welcome">
    <div class="ai-welcome-badge" aria-hidden="true">
      <MessageSquareText class="ai-welcome-icon" />
    </div>
    <h3 class="ai-welcome-title">有什么驾考或选校问题，直接问我</h3>
    <p class="ai-welcome-sub">支持实时查询公开驾校评分与收费、科一/科四交规解析及备考规划</p>
    <div v-if="prompts.length" class="ai-welcome-grid">
      <button
        v-for="prompt in prompts"
        :key="prompt"
        type="button"
        class="ai-welcome-card"
        :disabled="sending"
        @click="emit('select', prompt)"
      >
        <span class="ai-welcome-card-text">{{ prompt }}</span>
        <ArrowUpRight class="ai-welcome-card-arrow" aria-hidden="true" />
      </button>
    </div>
  </div>
</template>

<script setup>
import { ArrowUpRight, MessageSquareText } from 'lucide-vue-next'

defineProps({
  prompts: { type: Array, default: () => [] },
  sending: Boolean,
})

const emit = defineEmits(['select'])
</script>

<style scoped>
.ai-welcome {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  text-align: center;
  margin: auto 0;
  padding: 20px 8px 28px;
}

.ai-welcome-badge {
  display: inline-grid;
  place-items: center;
  width: 48px;
  height: 48px;
  margin-bottom: 16px;
  border: 1px solid var(--hp-primary-line, #bfdbfe);
  border-radius: 14px;
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
}

.ai-welcome-icon {
  width: 24px;
  height: 24px;
}

.ai-welcome-title {
  margin: 0;
  color: var(--hp-ink, #0f172a);
  font-size: clamp(20px, 2vw, 26px);
  font-weight: 800;
  letter-spacing: -0.02em;
  line-height: 1.3;
  text-wrap: balance;
}

.ai-welcome-sub {
  max-width: 560px;
  margin: 8px 0 0;
  color: var(--hp-ink-muted, #64748b);
  font-size: 14px;
  line-height: 1.65;
}

.ai-welcome-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
  width: min(100%, 760px);
  margin-top: 26px;
}

.ai-welcome-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  min-width: 0;
  padding: 15px 18px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 14px;
  background: var(--hp-surface, #ffffff);
  color: var(--hp-ink, #0f172a);
  cursor: pointer;
  font: inherit;
  font-size: 14px;
  font-weight: 500;
  line-height: 1.5;
  text-align: left;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.03);
  transition: border-color 180ms ease, background-color 180ms ease, transform 180ms ease, box-shadow 180ms ease;
}

.ai-welcome-card:hover:not(:disabled) {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: #f8fbff;
  box-shadow: 0 6px 18px rgba(37, 99, 235, 0.08);
  transform: translateY(-1px);
}

.ai-welcome-card:focus-visible {
  outline: 2px solid var(--hp-primary, #2563eb);
  outline-offset: 2px;
}

.ai-welcome-card:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.ai-welcome-card-text {
  min-width: 0;
  overflow-wrap: anywhere;
}

.ai-welcome-card-arrow {
  width: 16px;
  height: 16px;
  flex: none;
  color: #94a3b8;
  transition: color 180ms ease, transform 180ms ease;
}

.ai-welcome-card:hover:not(:disabled) .ai-welcome-card-arrow {
  color: var(--hp-primary, #2563eb);
  transform: translate(1px, -1px);
}

@media (max-width: 900px) {
  .ai-welcome-grid {
    grid-template-columns: 1fr;
    margin-top: 18px;
  }
}

@media (prefers-reduced-motion: reduce) {
  .ai-welcome-card,
  .ai-welcome-card-arrow {
    transition: none;
  }

  .ai-welcome-card:hover:not(:disabled) {
    transform: none;
  }
}
</style>

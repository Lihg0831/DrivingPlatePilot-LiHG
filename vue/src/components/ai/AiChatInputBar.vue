<template>
  <div ref="barRootRef" class="ai-composer-dock">
    <div
      v-if="showGuestHeroFollowups"
      class="ai-hero-followups"
      data-testid="ai-hero-followups"
    >
      <span class="ai-inline-label" data-testid="ai-prompts-title">推荐追问</span>
      <div class="ai-hero-followup-list">
        <button
          v-for="prompt in displayPrompts"
          :key="prompt"
          type="button"
          class="ai-followup-chip"
          :title="prompt"
          :disabled="sending"
          @click="emit('prompt-click', prompt)"
        >
          {{ prompt }}
        </button>
      </div>
    </div>

    <div class="ai-input-area">
      <div class="ai-composer-shell">
        <el-input
          ref="inputRef"
          :model-value="modelValue"
          type="textarea"
          :autosize="{ minRows: 2, maxRows: isHero ? 5 : 4 }"
          placeholder="输入驾考或选校问题，例如：武汉哪家驾校评分最高、C1怎么收费？（Enter 发送，Shift+Enter 换行）"
          @update:model-value="emit('update:modelValue', $event)"
          @keydown="handleKeydown"
        />
        <div class="ai-composer-footer">
          <span class="ai-composer-hint">
            <template v-if="isHero && !authenticated">Enter 发送 · Shift+Enter 换行 · AI 建议仅供参考</template>
            <template v-else>Enter 发送 · Shift+Enter 换行</template>
          </span>
          <div class="ai-actions">
            <el-button v-if="!authenticated && hasMessages" text :icon="Delete" @click="emit('clear-guest')">
              清空
            </el-button>
            <el-button
              type="primary"
              :icon="Promotion"
              :loading="sending"
              :disabled="sending || !modelValue.trim()"
              @click="emit('send')"
            >
              发送
            </el-button>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { ref } from 'vue'
import { Delete, Promotion } from '@element-plus/icons-vue'

defineProps({
  modelValue: { type: String, default: '' },
  isHero: Boolean,
  authenticated: Boolean,
  hasMessages: Boolean,
  sending: Boolean,
  showGuestHeroFollowups: Boolean,
  displayPrompts: { type: Array, default: () => [] },
})

const emit = defineEmits(['update:modelValue', 'send', 'clear-guest', 'prompt-click'])

const barRootRef = ref(null)
const inputRef = ref(null)

function focusInput(options) {
  const textarea = inputRef.value?.textarea || barRootRef.value?.querySelector?.('textarea')
  if (typeof textarea?.focus === 'function') {
    if (options && typeof options === 'object') textarea.focus(options)
    else textarea.focus()
    return
  }
  inputRef.value?.focus?.()
}

function handleKeydown(event) {
  if (event.isComposing || event.keyCode === 229) return
  if (event.key === 'Enter' && !event.shiftKey && !event.altKey) {
    event.preventDefault()
    emit('send')
  }
}

defineExpose({ focusInput })
</script>

<style scoped>
.ai-composer-dock {
  flex: none;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.ai-hero-followups {
  display: flex;
  align-items: flex-start;
  gap: 8px;
  width: min(100%, 880px);
  margin-inline: auto;
  min-width: 0;
}

.ai-inline-label {
  flex: 0 0 auto;
  color: var(--hp-primary, #2563eb);
  font-size: 12px;
  font-weight: 700;
  white-space: nowrap;
}

.ai-hero-followup-list {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  flex: 1;
  min-width: 0;
}

.ai-followup-chip {
  flex: 0 1 auto;
  max-width: 100%;
  min-width: 0;
  padding: 5px 12px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 999px;
  background: var(--hp-surface, #ffffff);
  color: var(--hp-ink-secondary, #334155);
  cursor: pointer;
  font: inherit;
  font-size: 12.5px;
  line-height: 1.45;
  text-align: left;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  transition: border-color 160ms ease, background-color 160ms ease, color 160ms ease;
}

.ai-followup-chip:hover:not(:disabled) {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
}

.ai-followup-chip:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.ai-followup-chip:focus-visible {
  outline: 2px solid var(--hp-primary, #2563eb);
  outline-offset: 2px;
}

.ai-input-area {
  width: 100%;
}

.ai-composer-shell {
  display: grid;
  gap: 4px;
  padding: 6px 8px 8px;
  border: 1.5px solid var(--hp-border-strong, #cbd5e1);
  border-radius: 16px;
  background: var(--hp-surface, #ffffff);
  box-shadow: 0 2px 10px rgba(15, 23, 42, 0.04);
  transition: border-color 180ms ease, box-shadow 180ms ease;
}

.ai-composer-shell:hover {
  border-color: var(--hp-border-control, #94a3b8);
}

.ai-composer-shell:focus-within {
  border-color: var(--hp-primary, #2563eb);
  box-shadow: 0 0 0 3px rgba(37, 99, 235, 0.12);
}

.ai-composer-shell :deep(.el-textarea__inner) {
  padding: 8px 10px 4px;
  border: 0;
  border-radius: 10px;
  background: transparent;
  box-shadow: none;
  color: var(--hp-ink, #0f172a);
  font-size: 14.5px;
  line-height: 1.6;
  resize: none;
}

.ai-composer-shell :deep(.el-textarea__inner:focus),
.ai-composer-shell :deep(.el-textarea__inner:hover) {
  box-shadow: none;
}

.ai-composer-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 2px 6px 0 10px;
}

.ai-composer-hint {
  color: var(--hp-ink-muted, #64748b);
  font-size: 12px;
  line-height: 1.4;
}

.ai-actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 6px;
  flex: none;
}

.ai-actions :deep(.el-button--primary) {
  border-radius: 10px;
  font-weight: 600;
}

@media (max-width: 900px) {
  .ai-composer-hint {
    display: none;
  }

  .ai-composer-footer {
    justify-content: flex-end;
  }
}

@media (prefers-reduced-motion: reduce) {
  .ai-composer-shell,
  .ai-followup-chip {
    transition: none;
  }
}
</style>

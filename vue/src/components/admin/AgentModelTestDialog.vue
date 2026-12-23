<template>
  <el-dialog
    :model-value="modelValue"
    :title="`连接测试结果 — ${scopeTitle}`"
    width="min(520px, 94vw)"
    data-testid="agent-model-test-dialog"
    @update:model-value="$emit('update:modelValue', $event)"
  >
    <div v-if="loading" class="test-loading">
      {{ scope === 'RAG_EMBEDDING'
        ? '正在执行 Embedding 向量化与维度一致探活（短超时非重定向），请稍候...'
        : '正在执行对话与工具调用探活（短超时非重定向），请稍候...' }}
    </div>

    <div v-else-if="errorMessage" class="test-error">
      <el-alert type="error" :title="errorMessage" show-icon :closable="false" />
    </div>

    <div v-else-if="result" class="test-result">
      <div class="result-summary">
        <el-tag :type="result.success ? 'success' : 'danger'" effect="dark">
          {{ result.success ? '连接可用' : '测试失败' }}
        </el-tag>
        <el-tag type="info" effect="plain">{{ result.category }}</el-tag>
        <span class="meta-item">模型：{{ result.model || '—' }}</span>
        <span class="meta-item">耗时：{{ result.latencyMs ?? 0 }} ms</span>
      </div>

      <dl class="result-grid">
        <div class="result-row">
          <dt>{{ scope === 'RAG_EMBEDDING' ? '向量化探测' : '对话测试' }}</dt>
          <dd>
            <el-tag :type="stepTagType(result.chat)" size="small">{{ result.chat || '—' }}</el-tag>
          </dd>
        </div>
        <div v-if="scope !== 'RAG_EMBEDDING'" class="result-row">
          <dt>工具调用</dt>
          <dd>
            <el-tag :type="stepTagType(result.toolCall)" size="small">{{ result.toolCall || '—' }}</el-tag>
          </dd>
        </div>
        <div class="result-row">
          <dt>诊断说明</dt>
          <dd class="result-message">{{ result.message || '—' }}</dd>
        </div>
      </dl>
    </div>

    <template #footer>
      <div class="dialog-footer-actions">
        <el-button
          :loading="loading"
          :disabled="loading"
          data-testid="test-dialog-retry"
          @click="$emit('retest')"
        >
          再次测试
        </el-button>
        <el-button type="primary" @click="$emit('update:modelValue', false)">关闭</el-button>
      </div>
    </template>
  </el-dialog>
</template>

<script setup>
import { computed } from 'vue'
import { SCOPE_META } from '@/features/agent-model/agentModelForm'

const props = defineProps({
  modelValue: { type: Boolean, default: false },
  scope: { type: String, default: 'GLOBAL' },
  loading: { type: Boolean, default: false },
  result: { type: Object, default: null },
  errorMessage: { type: String, default: '' },
})

defineEmits(['update:modelValue', 'retest'])

const scopeTitle = computed(() => SCOPE_META[props.scope]?.title || props.scope)

function stepTagType(value) {
  if (value === 'OK') return 'success'
  if (value === 'SKIPPED') return 'info'
  return 'danger'
}
</script>

<style scoped>
.test-loading {
  padding: 20px 0;
  color: var(--ws-ink-secondary, var(--ydt-text-secondary, #52525b));
  font-size: 13.5px;
}

.result-summary {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 14px;
}

.meta-item {
  font-size: 13px;
  color: var(--ws-ink-secondary, var(--ydt-text-secondary, #52525b));
  font-variant-numeric: tabular-nums;
}

.result-grid {
  display: grid;
  gap: 8px;
  margin: 0;
}

.result-row {
  display: grid;
  grid-template-columns: 88px minmax(0, 1fr);
  align-items: start;
  gap: 12px;
  padding: 9px 12px;
  border: 1px solid var(--ws-border, var(--ydt-border, #e4e4e7));
  border-radius: 8px;
  background: var(--ws-surface-muted, #f4f4f5);
}

.result-row dt {
  color: var(--ws-ink-muted, var(--ydt-text-secondary, #71717a));
  font-size: 12px;
  font-weight: 500;
}

.result-row dd {
  margin: 0;
  color: var(--ws-ink, var(--ydt-text, #09090b));
  font-size: 13px;
  overflow-wrap: anywhere;
}

.result-message {
  line-height: 1.5;
}

.dialog-footer-actions {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 8px;
}
</style>

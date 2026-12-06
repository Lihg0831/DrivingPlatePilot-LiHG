<template>
  <el-dialog
    :model-value="modelValue"
    :title="`连接测试结果 — ${scopeTitle}`"
    width="520px"
    data-testid="agent-model-test-dialog"
    @update:model-value="$emit('update:modelValue', $event)"
  >
    <div v-if="loading" class="test-loading">
      正在执行对话与工具调用探活（短超时非重定向），请稍候...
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

      <el-descriptions :column="1" border class="result-descriptions">
        <el-descriptions-item label="对话测试">
          <el-tag :type="stepTagType(result.chat)" size="small">{{ result.chat || '—' }}</el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="工具调用">
          <el-tag :type="stepTagType(result.toolCall)" size="small">{{ result.toolCall || '—' }}</el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="诊断说明">
          <span>{{ result.message || '—' }}</span>
        </el-descriptions-item>
      </el-descriptions>
    </div>

    <template #footer>
      <el-button
        :loading="loading"
        :disabled="loading"
        data-testid="test-dialog-retry"
        @click="$emit('retest')"
      >
        再次测试
      </el-button>
      <el-button type="primary" @click="$emit('update:modelValue', false)">关闭</el-button>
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
  color: var(--ydt-text-secondary);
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
  color: var(--ydt-text-secondary);
}

.result-descriptions {
  margin-top: 8px;
}
</style>

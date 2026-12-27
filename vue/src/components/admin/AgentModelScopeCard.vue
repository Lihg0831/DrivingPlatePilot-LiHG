<template>
  <el-card class="scope-card" :data-testid="`scope-card-${scope}`">
    <template #header>
      <div class="card-head">
        <div class="card-title-group">
          <div class="card-title-row">
            <span class="card-title">{{ title }}</span>
            <el-tag :type="sourceTagType" size="small" effect="light">
              来源: {{ effectiveSource }}
            </el-tag>
            <el-tag type="info" size="small" effect="plain">
              修订 #{{ scopeView?.revision ?? 0 }}
            </el-tag>
            <el-tag :type="keyBadgeType" size="small" effect="light" :data-testid="`key-status-${scope}`">
              Key: {{ keyBadgeLabel }}
            </el-tag>
          </div>
          <div class="card-subtitle">{{ subtitle }}</div>
        </div>
        <div class="card-head-actions">
          <el-button
            v-if="scope !== 'GLOBAL'"
            size="small"
            text
            class="collapse-trigger"
            :data-testid="`toggle-collapse-${scope}`"
            @click="expanded = !expanded"
          >
            {{ expanded ? '收起表单' : '展开编辑' }}
          </el-button>
          <el-button
            size="small"
            text
            type="primary"
            class="history-trigger"
            :data-testid="`history-btn-${scope}`"
            @click="$emit('history')"
          >
            变更历史
          </el-button>
        </div>
      </div>
    </template>

    <el-alert
      v-if="scopeError"
      class="scope-alert"
      type="error"
      :title="scopeError"
      show-icon
      :closable="false"
      :data-testid="`scope-error-${scope}`"
    />

    <div v-if="scope !== 'GLOBAL'" class="effective-strip">
      <span class="effective-label">当前生效：</span>
      <span class="effective-chip">{{ scopeView?.effectiveProviderType || '—' }}</span>
      <span class="effective-chip effective-chip--url">{{ scopeView?.effectiveBaseUrl || '—' }}</span>
      <span class="effective-chip">{{ scopeView?.effectiveModelName || '—' }}</span>
      <span v-if="scopeView?.overrides?.length" class="override-note">
        已覆盖字段：{{ scopeView.overrides.join('、') }}
      </span>
      <span v-else class="override-note">全部继承上级配置</span>
    </div>

    <el-form v-show="scope === 'GLOBAL' || expanded" label-position="top" class="scope-form" @submit.prevent>
      <el-form-item label="启用数据库配置">
        <div class="switch-row">
          <el-switch
            v-model="form.useConfig"
            :disabled="!masterKeyConfigured || saving"
            :data-testid="`use-config-switch-${scope}`"
          />
          <span class="field-hint">
            {{
              scope === 'GLOBAL'
                ? '关闭后回退环境变量'
                : (scope === 'HOME_CHAT'
                  ? '关闭后回退全局或首页环境变量'
                  : (scope === 'RAG_EMBEDDING'
                    ? '关闭后回退全局地址/密钥或向量环境变量'
                    : '关闭后回退全局或环境变量'))
            }}
          </span>
        </div>
      </el-form-item>

      <div class="scope-fields-grid">
        <el-form-item label="协议类型">
          <el-select
            v-model="form.providerType"
            :clearable="scope !== 'GLOBAL'"
            :placeholder="scope === 'GLOBAL' ? '请选择协议' : `继承（${inheritedView?.providerType || 'ENV'}）`"
            :disabled="!masterKeyConfigured || saving"
            :data-testid="`provider-select-${scope}`"
            class="full-width"
          >
            <el-option
              v-for="opt in PROVIDER_OPTIONS"
              :key="opt.value"
              :value="opt.value"
              :label="opt.label"
            />
          </el-select>
        </el-form-item>

        <el-form-item label="模型名称">
          <el-input
            v-model="form.modelName"
            :placeholder="scope === 'GLOBAL'
              ? '例如 qwen-plus'
              : (scope === 'RAG_EMBEDDING'
                ? `留空使用向量默认模型（${inheritedView?.modelName || 'text-embedding-v4'}）`
                : `留空继承（${inheritedView?.modelName || '未配置'}）`)"
            :disabled="!masterKeyConfigured || saving"
            :data-testid="`model-name-input-${scope}`"
          />
        </el-form-item>
      </div>

      <el-form-item label="模型服务地址">
        <el-input
          v-model="form.baseUrl"
          :placeholder="scope === 'GLOBAL' ? '例如 https://dashscope.aliyuncs.com' : `留空继承（${inheritedView?.baseUrl || '未配置'}）`"
          :disabled="!masterKeyConfigured || saving"
          :data-testid="`base-url-input-${scope}`"
        />
        <div
          v-if="originChanged"
          class="origin-warning"
          :data-testid="`origin-changed-hint-${scope}`"
        >
          地址 Origin 已变更，已禁用“保留现有密钥”，请重新输入新地址对应的 API Key。
        </div>
      </el-form-item>

      <el-form-item label="密钥策略">
        <el-radio-group
          v-model="form.apiKeyAction"
          class="key-action-group"
          :disabled="!masterKeyConfigured || saving"
        >
          <el-radio
            value="KEEP"
            :disabled="!masterKeyConfigured || !allowedActions.includes('KEEP')"
            :data-testid="`key-action-keep-${scope}`"
          >
            {{ KEY_ACTION_LABELS.KEEP }}
          </el-radio>
          <el-radio
            value="REPLACE"
            :disabled="!masterKeyConfigured || !allowedActions.includes('REPLACE')"
            :data-testid="`key-action-replace-${scope}`"
          >
            {{ KEY_ACTION_LABELS.REPLACE }}
          </el-radio>
          <el-radio
            v-if="scope !== 'GLOBAL' || allowedActions.includes('CLEAR')"
            value="CLEAR"
            :disabled="!masterKeyConfigured || !allowedActions.includes('CLEAR')"
            :data-testid="`key-action-clear-${scope}`"
          >
            {{ KEY_ACTION_LABELS.CLEAR }}
          </el-radio>
        </el-radio-group>
      </el-form-item>

      <el-form-item label="API Key">
        <el-input
          v-model="form.apiKey"
          type="password"
          show-password
          autocomplete="new-password"
          :disabled="!masterKeyConfigured || saving || form.apiKeyAction !== 'REPLACE'"
          :placeholder="keyInputPlaceholder"
          :data-testid="`api-key-input-${scope}`"
        />
        <span class="field-hint field-hint--block">只写不读，页面永不回显；保存成功后立即从内存清空。</span>
      </el-form-item>

      <el-form-item label="变更说明">
        <el-input
          v-model="form.changeNote"
          placeholder="可选，记录本次调整原因（便于审计与回滚）"
          :disabled="!masterKeyConfigured || saving"
          :data-testid="`change-note-input-${scope}`"
        />
      </el-form-item>
    </el-form>

    <div v-show="scope === 'GLOBAL' || expanded" class="card-footer">
      <div class="audit-meta">
        <span v-if="scopeView?.updatedBy">最近修改：{{ scopeView.updatedBy }}</span>
        <span v-if="scopeView?.updatedAt"> · {{ formatTime(scopeView.updatedAt) }}</span>
      </div>
      <div class="card-actions">
        <el-button
          :disabled="!masterKeyConfigured || testing || saving"
          :loading="testing"
          :data-testid="`test-btn-${scope}`"
          @click="$emit('test')"
        >
          测试连接
        </el-button>
        <el-button
          type="primary"
          :disabled="!masterKeyConfigured || saving || testing"
          :loading="saving"
          :data-testid="`save-btn-${scope}`"
          @click="$emit('save')"
        >
          保存配置
        </el-button>
      </div>
    </div>
  </el-card>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import {
  KEY_ACTION_LABELS,
  PROVIDER_OPTIONS,
  allowedKeyActions,
  isOriginChanged,
} from '@/features/agent-model/agentModelForm'

const props = defineProps({
  scope: { type: String, required: true },
  title: { type: String, required: true },
  subtitle: { type: String, default: '' },
  scopeView: { type: Object, default: () => ({}) },
  inheritedView: { type: Object, default: () => ({}) },
  form: { type: Object, required: true },
  masterKeyConfigured: { type: Boolean, default: true },
  saving: { type: Boolean, default: false },
  testing: { type: Boolean, default: false },
  scopeError: { type: String, default: '' },
})

defineEmits(['save', 'test', 'history'])

const expanded = ref(
  props.scope === 'GLOBAL'
  || Boolean(props.scopeView?.useConfig)
  || Boolean(props.scopeView?.overrides?.length),
)

const effectiveSource = computed(() => {
  if (props.scope === 'GLOBAL') {
    return Number(props.scopeView?.revision || 0) > 0 && props.scopeView?.useConfig
      ? 'GLOBAL'
      : 'ENV'
  }
  return props.scopeView?.source || 'GLOBAL'
})

const sourceTagType = computed(() => {
  if (effectiveSource.value === 'ROLE' || effectiveSource.value === 'HOME_CHAT' || effectiveSource.value === 'RAG_EMBEDDING') {
    return 'primary'
  }
  if (effectiveSource.value === 'GLOBAL') return 'success'
  return 'info'
})

const hasStoredKey = computed(() => Boolean(props.scopeView?.apiKeyConfigured))

const effectiveKeyConfigured = computed(() => {
  if (props.scope === 'GLOBAL') {
    if (effectiveSource.value === 'ENV') {
      return Boolean(props.scopeView?.apiKeyConfigured || props.inheritedView?.apiKeyConfigured)
    }
    return Boolean(props.scopeView?.apiKeyConfigured)
  }
  return Boolean(props.scopeView?.effectiveApiKeyConfigured)
})

const isGlobalUsingEnvFallbackKey = computed(() => (
  props.scope === 'GLOBAL'
  && effectiveSource.value === 'ENV'
  && !props.scopeView?.apiKeyConfigured
  && Boolean(props.inheritedView?.apiKeyConfigured)
))

const keyBadgeLabel = computed(() => {
  if (!props.masterKeyConfigured) return '不可用'
  if (isGlobalUsingEnvFallbackKey.value) return '已配置 (ENV)'
  return effectiveKeyConfigured.value ? '已配置' : '未配置'
})

const keyBadgeType = computed(() => {
  if (!props.masterKeyConfigured) return 'danger'
  return effectiveKeyConfigured.value ? 'success' : 'warning'
})

const baselineKeyUrl = computed(() => {
  if (props.scope === 'GLOBAL') {
    return props.scopeView?.baseUrl || ''
  }
  if (props.scopeView?.apiKeyConfigured) {
    return props.scopeView?.baseUrl || props.inheritedView?.baseUrl || ''
  }
  return props.inheritedView?.baseUrl || ''
})

const draftEffectiveUrl = computed(() => {
  const own = String(props.form.baseUrl ?? '').trim()
  return own || props.inheritedView?.baseUrl || ''
})

const originChanged = computed(() => {
  if (props.scope === 'GLOBAL') {
    return hasStoredKey.value && isOriginChanged(baselineKeyUrl.value, draftEffectiveUrl.value)
  }
  if (!hasStoredKey.value && !String(props.form.baseUrl ?? '').trim()) {
    return false
  }
  return isOriginChanged(baselineKeyUrl.value, draftEffectiveUrl.value)
})

const allowedActions = computed(() => allowedKeyActions({
  scope: props.scope,
  masterKeyConfigured: props.masterKeyConfigured,
  hasStoredKey: hasStoredKey.value,
  originChanged: originChanged.value,
  draftBaseUrl: props.form.baseUrl,
  useConfig: props.form.useConfig,
}))

watch(
  allowedActions,
  (nextAllowed) => {
    if (!nextAllowed.length) return
    if (!nextAllowed.includes(props.form.apiKeyAction)) {
      props.form.apiKeyAction = nextAllowed[0]
    }
  },
  { immediate: true },
)

const keyInputPlaceholder = computed(() => {
  if (!props.masterKeyConfigured) return '主密钥未配置，不可录入'
  if (props.form.apiKeyAction === 'KEEP') return '保留服务端已加密存储的密钥'
  if (props.form.apiKeyAction === 'CLEAR') {
    if (props.scope === 'HOME_CHAT') return '将清除首页对话单独密钥，改为继承上级密钥'
    if (props.scope === 'RAG_EMBEDDING') return '将清除向量模型单独密钥，改为继承上级密钥'
    return '将清除角色单独密钥，改为继承上级密钥'
  }
  return '请输入新的 API Key（仅提交时加密发送）'
})

function formatTime(value) {
  if (!value) return ''
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? value : date.toLocaleString('zh-CN', { hour12: false })
}
</script>

<style scoped>
.scope-card {
  height: 100%;
  display: flex;
  flex-direction: column;
  border: 1px solid var(--ws-border, var(--ydt-border, #e4e4e7));
  border-radius: 12px;
  background: var(--ws-surface, #ffffff);
  box-shadow: 0 1px 2px rgba(9, 9, 11, 0.04);
}

.scope-card :deep(.el-card__header) {
  padding: 14px 18px;
  border-bottom: 1px solid var(--ws-border, var(--ydt-border, #e4e4e7));
}

.scope-card :deep(.el-card__body) {
  flex: 1;
  display: flex;
  flex-direction: column;
  padding: 16px 18px;
}

.card-head {
  display: flex;
  flex-wrap: wrap;
  align-items: flex-start;
  justify-content: space-between;
  gap: 10px 12px;
}

.card-title-group {
  min-width: 0;
  flex: 1;
}

.card-title-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 8px;
}

.card-title {
  font-size: 15px;
  font-weight: 600;
  color: var(--ws-ink, var(--ydt-text, #09090b));
}

.card-subtitle {
  margin-top: 4px;
  font-size: 12px;
  color: var(--ws-ink-secondary, var(--ydt-text-secondary, #52525b));
}

.history-trigger {
  flex-shrink: 0;
}

.scope-alert {
  margin-bottom: 12px;
}

.effective-strip {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  margin-bottom: 14px;
  padding: 9px 12px;
  border: 1px solid var(--ws-border, var(--ydt-border, #e4e4e7));
  border-radius: 8px;
  background: var(--ws-surface-muted, #f4f4f5);
  font-size: 12px;
  color: var(--ws-ink-secondary, var(--ydt-text-secondary, #52525b));
}

.effective-label {
  font-weight: 500;
}

.effective-chip {
  padding: 2px 7px;
  border-radius: 6px;
  background: var(--ws-surface, #ffffff);
  border: 1px solid var(--ws-border, var(--ydt-border, #e4e4e7));
  color: var(--ws-ink, var(--ydt-text, #09090b));
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 11.5px;
}

.effective-chip--url {
  word-break: break-all;
}

.override-note {
  margin-left: auto;
  color: var(--ws-ink-muted, #71717a);
}

.scope-form {
  flex: 1;
}

.scope-form :deep(.el-form-item) {
  margin-bottom: 14px;
}

.scope-form :deep(.el-form-item__label) {
  padding-bottom: 4px;
  font-size: 12.5px;
  font-weight: 500;
  color: var(--ws-ink-secondary, var(--ydt-text-secondary, #52525b));
  line-height: 1.4;
}

.scope-fields-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 0 12px;
}

.switch-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}

.key-action-group {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 14px;
}

.full-width {
  width: 100%;
}

.field-hint {
  font-size: 12px;
  color: var(--ws-ink-muted, var(--ydt-text-secondary, #71717a));
  line-height: 1.45;
}

.field-hint--block {
  display: block;
  margin-top: 4px;
}

.origin-warning {
  margin-top: 6px;
  font-size: 12px;
  line-height: 1.45;
  color: var(--ws-warning-accent, #b45309);
}

.card-footer {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 10px 12px;
  margin-top: auto;
  padding-top: 12px;
  border-top: 1px solid var(--ws-border, var(--ydt-border, #e4e4e7));
}

.audit-meta {
  font-size: 12px;
  color: var(--ws-ink-muted, var(--ydt-text-secondary, #71717a));
}

.card-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

@media (max-width: 640px) {
  .scope-fields-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>

<template>
  <div class="agent-model-settings">
    <div class="page-head">
      <div>
        <h2 class="page-title">四角色 Agent 模型配置</h2>
        <p class="page-subtitle">
          集中管理 GLOBAL 与 STUDENT / COACH / SCHOOL / ADMIN 模型网关、协议及加密密钥；不影响首页普通问答与 RAG。
        </p>
      </div>
      <el-button :loading="loading" data-testid="refresh-overview-btn" @click="loadOverview({ preserveDrafts: false })">
        刷新配置
      </el-button>
    </div>

    <el-alert
      v-if="loadError"
      class="top-banner"
      type="error"
      :title="loadError"
      show-icon
      :closable="false"
      data-testid="load-error-banner"
    >
      <template #default>
        <el-button text type="danger" :loading="loading" @click="loadOverview({ preserveDrafts: false })">重试</el-button>
      </template>
    </el-alert>

    <el-alert
      v-if="conflictMessage"
      class="top-banner"
      type="error"
      :title="conflictMessage"
      show-icon
      :closable="false"
      data-testid="conflict-banner"
    >
      <template #default>
        <el-button text type="danger" @click="loadOverview({ preserveDrafts: false })">刷新最新配置</el-button>
      </template>
    </el-alert>

    <el-alert
      v-if="overview && !overview.masterKeyConfigured"
      class="top-banner"
      type="error"
      title="主密钥未配置（AI_AGENT_CONFIG_MASTER_KEY），无法读取、保存或测试密钥"
      description="当前仅可查看非敏感字段（模型名、Base URL、生效来源、修订号），密钥状态显示为“不可用”；保存与连接测试已禁用。"
      show-icon
      :closable="false"
      data-testid="master-key-missing-banner"
    />

    <el-alert
      v-if="overview && !overview.enabled"
      class="top-banner"
      type="info"
      title="当前总开关未开启（AI_AGENT_MODEL_CONFIG_ENABLED=false），运行时使用环境变量回退"
      description="仍可查看并保存数据库修订；保存后的配置将在总开关开启后对新任务生效。"
      show-icon
      :closable="false"
      data-testid="switch-disabled-banner"
    />

    <el-alert
      v-if="overview && !overview.allowedHostsConfigured"
      class="top-banner"
      type="warning"
      title="域名白名单未配置（默认值，待负责人确认）：当前仅校验公网 HTTPS 地址；生产建议配置 AI_AGENT_MODEL_ALLOWED_HOSTS"
      show-icon
      :closable="false"
      data-testid="allowed-hosts-warning"
    />

    <el-card v-if="overview" class="ydt-card env-card" data-testid="env-fallback-card">
      <template #header>
        <div class="env-head">
          <span>环境变量回退（ENV Fallback）</span>
          <el-tag :type="overview.environmentFallback?.configured ? 'success' : 'warning'" size="small">
            {{ overview.environmentFallback?.configured ? '已配置' : '未配置' }}
          </el-tag>
        </div>
      </template>
      <el-descriptions :column="4" border>
        <el-descriptions-item label="协议">
          {{ overview.environmentFallback?.provider || '—' }}
        </el-descriptions-item>
        <el-descriptions-item label="Base URL">
          {{ overview.environmentFallback?.baseUrl || '—' }}
        </el-descriptions-item>
        <el-descriptions-item label="模型名">
          {{ overview.environmentFallback?.modelName || '—' }}
        </el-descriptions-item>
        <el-descriptions-item label="API Key">
          {{ overview.environmentFallback?.apiKeyConfigured ? '已配置' : '未配置' }}
        </el-descriptions-item>
      </el-descriptions>
    </el-card>

    <template v-if="overview">
      <div class="section-block">
        <AgentModelScopeCard
          scope="GLOBAL"
          :title="SCOPE_META.GLOBAL.title"
          :subtitle="SCOPE_META.GLOBAL.subtitle"
          :scope-view="overview.global"
          :inherited-view="envInheritedView"
          :form="forms.GLOBAL"
          :master-key-configured="overview.masterKeyConfigured"
          :saving="savingScope === 'GLOBAL'"
          :testing="testingScope === 'GLOBAL'"
          :scope-error="scopeErrors.GLOBAL"
          @save="handleSave('GLOBAL')"
          @test="handleTest('GLOBAL')"
          @history="openHistory('GLOBAL')"
        />
      </div>

      <div class="roles-grid">
        <AgentModelScopeCard
          v-for="role in ROLE_SCOPES"
          :key="role"
          :scope="role"
          :title="SCOPE_META[role].title"
          :subtitle="SCOPE_META[role].subtitle"
          :scope-view="overview.roles?.[role]"
          :inherited-view="roleInheritedView"
          :form="forms[role]"
          :master-key-configured="overview.masterKeyConfigured"
          :saving="savingScope === role"
          :testing="testingScope === role"
          :scope-error="scopeErrors[role]"
          @save="handleSave(role)"
          @test="handleTest(role)"
          @history="openHistory(role)"
        />
      </div>
    </template>

    <AgentModelTestDialog
      v-model="testDialogVisible"
      :scope="testDialogScope"
      :loading="Boolean(testingScope)"
      :result="testResult"
      :error-message="testError"
      @retest="handleTest(testDialogScope)"
    />

    <el-drawer
      v-model="historyVisible"
      :title="`${SCOPE_META[historyScope]?.title || historyScope} — 变更历史`"
      size="680px"
      data-testid="revision-history-drawer"
    >
      <el-alert
        v-if="pendingRollback"
        class="rollback-confirm-box"
        type="warning"
        :closable="false"
        show-icon
        data-testid="rollback-confirm-box"
        :title="`确认回滚至修订 #${pendingRollback.revision}？`"
      >
        <template #default>
          <p class="rollback-detail">
            将复制修订 #{{ pendingRollback.revision }} 的协议（{{ pendingRollback.providerType || '继承' }}）、地址（{{ pendingRollback.baseUrl || '继承' }}）与模型（{{ pendingRollback.modelName || '继承' }}）并保存为新修订。
          </p>
          <div class="rollback-actions">
            <el-button
              size="small"
              type="primary"
              :loading="Boolean(savingScope)"
              data-testid="rollback-confirm-submit"
              @click="confirmRollback"
            >
              确认回滚
            </el-button>
            <el-button size="small" data-testid="rollback-confirm-cancel" @click="pendingRollback = null">
              取消
            </el-button>
          </div>
        </template>
      </el-alert>

      <el-alert
        v-if="historyError"
        class="top-banner"
        type="error"
        :title="historyError"
        show-icon
        :closable="false"
      />

      <el-table v-if="revisions.length" :data="revisions" border>
        <el-table-column prop="revision" label="修订" width="76">
          <template #default="{ row }">#{{ row.revision }}</template>
        </el-table-column>
        <el-table-column prop="modelName" label="模型" min-width="110">
          <template #default="{ row }">{{ row.modelName || '继承' }}</template>
        </el-table-column>
        <el-table-column prop="baseUrl" label="地址" min-width="150" show-overflow-tooltip>
          <template #default="{ row }">{{ row.baseUrl || '继承' }}</template>
        </el-table-column>
        <el-table-column prop="changeNote" label="说明" min-width="120" show-overflow-tooltip />
        <el-table-column prop="updatedBy" label="操作者" width="90" />
        <el-table-column label="操作" width="120">
          <template #default="{ row }">
            <el-button
              size="small"
              type="primary"
              link
              :disabled="!overview?.masterKeyConfigured"
              :data-testid="`rollback-btn-${row.revision}`"
              @click="pendingRollback = row"
            >
              回滚到此版本
            </el-button>
          </template>
        </el-table-column>
      </el-table>
      <el-empty v-else-if="!historyLoading" description="暂无修订记录" />

      <div v-if="historyTotal > historyPageSize" class="drawer-pager">
        <el-pagination
          background
          layout="prev, pager, next, total"
          :current-page="historyPage"
          :page-size="historyPageSize"
          :total="historyTotal"
          @current-change="loadRevisions"
        />
      </div>
    </el-drawer>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  getAgentModelOverview,
  getAgentModelRevisions,
  saveAgentModelConfig,
  testAgentModelConnection,
} from '@/api/agentModel'
import AgentModelScopeCard from '@/components/admin/AgentModelScopeCard.vue'
import AgentModelTestDialog from '@/components/admin/AgentModelTestDialog.vue'
import {
  ROLE_SCOPES,
  SCOPE_META,
  buildRollbackFormPatch,
  buildSavePayload,
  buildTestPayload,
  clearSecretFields,
  createScopeFormState,
  isOriginChanged,
  validateScopeForm,
} from '@/features/agent-model/agentModelForm'

const ALL_SCOPES = ['GLOBAL', ...ROLE_SCOPES]

const loading = ref(false)
const loadError = ref('')
const conflictMessage = ref('')
const overview = ref(null)

const forms = reactive({
  GLOBAL: createScopeFormState('GLOBAL', null),
  STUDENT: createScopeFormState('STUDENT', null),
  COACH: createScopeFormState('COACH', null),
  SCHOOL: createScopeFormState('SCHOOL', null),
  ADMIN: createScopeFormState('ADMIN', null),
})

const scopeErrors = reactive({
  GLOBAL: '',
  STUDENT: '',
  COACH: '',
  SCHOOL: '',
  ADMIN: '',
})

const savingScope = ref('')
const testingScope = ref('')

const testDialogVisible = ref(false)
const testDialogScope = ref('GLOBAL')
const testResult = ref(null)
const testError = ref('')

const historyVisible = ref(false)
const historyScope = ref('GLOBAL')
const historyLoading = ref(false)
const historyError = ref('')
const revisions = ref([])
const historyTotal = ref(0)
const historyPage = ref(1)
const historyPageSize = 20
const pendingRollback = ref(null)

const envInheritedView = computed(() => {
  const env = overview.value?.environmentFallback || {}
  return {
    providerType: env.provider || 'DASHSCOPE_NATIVE',
    baseUrl: env.baseUrl || '',
    modelName: env.modelName || '',
    apiKeyConfigured: Boolean(env.apiKeyConfigured),
  }
})

const roleInheritedView = computed(() => {
  const g = overview.value?.global
  if (g && g.revision > 0 && g.useConfig) {
    return {
      providerType: g.providerType || envInheritedView.value.providerType,
      baseUrl: g.baseUrl || envInheritedView.value.baseUrl,
      modelName: g.modelName || envInheritedView.value.modelName,
      apiKeyConfigured: Boolean(g.apiKeyConfigured || envInheritedView.value.apiKeyConfigured),
    }
  }
  return envInheritedView.value
})

function syncForms(data, targetScopes = ALL_SCOPES) {
  for (const scope of targetScopes) {
    forms[scope] = createScopeFormState(scope, data)
    scopeErrors[scope] = ''
  }
}

async function loadOverview({ preserveDrafts = false, onlySyncScope = null } = {}) {
  loading.value = true
  loadError.value = ''
  if (!preserveDrafts) {
    conflictMessage.value = ''
  }
  try {
    const data = await getAgentModelOverview()
    overview.value = data
    if (onlySyncScope) {
      syncForms(data, [onlySyncScope])
    } else if (!preserveDrafts) {
      syncForms(data, ALL_SCOPES)
    }
  } catch (err) {
    loadError.value = err?.message || '加载 Agent 模型配置失败'
  } finally {
    loading.value = false
  }
}

function getBaselineContext(scope) {
  const form = forms[scope]
  if (scope === 'GLOBAL') {
    const g = overview.value?.global
    const hasStoredKey = Boolean(g?.apiKeyConfigured)
    const originChanged = hasStoredKey && isOriginChanged(g?.baseUrl || '', form.baseUrl)
    return {
      masterKeyConfigured: Boolean(overview.value?.masterKeyConfigured),
      hasStoredKey,
      originChanged,
      baselineUrl: g?.baseUrl || '',
    }
  }
  const r = overview.value?.roles?.[scope]
  const hasStoredKey = Boolean(r?.apiKeyConfigured)
  const baselineUrl = hasStoredKey
    ? (r?.baseUrl || roleInheritedView.value.baseUrl)
    : roleInheritedView.value.baseUrl
  const draftEffectiveUrl = String(form.baseUrl ?? '').trim() || roleInheritedView.value.baseUrl
  const originChanged = (hasStoredKey || Boolean(String(form.baseUrl ?? '').trim()))
    && isOriginChanged(baselineUrl, draftEffectiveUrl)
  return {
    masterKeyConfigured: Boolean(overview.value?.masterKeyConfigured),
    hasStoredKey,
    originChanged,
    baselineUrl,
  }
}

async function handleSave(scope) {
  if (savingScope.value) return
  scopeErrors[scope] = ''
  conflictMessage.value = ''

  const ctx = getBaselineContext(scope)
  const check = validateScopeForm(scope, forms[scope], ctx)
  if (!check.valid) {
    scopeErrors[scope] = check.message
    ElMessage.error(check.message)
    return
  }

  savingScope.value = scope
  try {
    await saveAgentModelConfig(scope, buildSavePayload(scope, forms[scope]))
    clearSecretFields(forms[scope])
    const notice = overview.value?.enabled
      ? '已保存配置，将对新提交的任务生效'
      : '已保存，总开关开启后对新任务生效'
    ElMessage.success(notice)
    await loadOverview({ preserveDrafts: true, onlySyncScope: scope })
  } catch (err) {
    if (err?.code === 409) {
      conflictMessage.value = err?.message || '配置已被其他管理员修改，请刷新后重试'
    } else {
      scopeErrors[scope] = err?.message || '保存配置失败'
    }
  } finally {
    savingScope.value = ''
  }
}

async function handleTest(scope) {
  if (testingScope.value) return
  scopeErrors[scope] = ''
  if (!overview.value?.masterKeyConfigured) return

  testDialogScope.value = scope
  testDialogVisible.value = true
  testResult.value = null
  testError.value = ''
  testingScope.value = scope

  try {
    const res = await testAgentModelConnection(scope, buildTestPayload(scope, forms[scope]))
    testResult.value = res
  } catch (err) {
    testError.value = err?.message || '连接测试失败'
  } finally {
    testingScope.value = ''
  }
}

async function openHistory(scope) {
  historyScope.value = scope
  historyVisible.value = true
  pendingRollback.value = null
  await loadRevisions(1)
}

async function loadRevisions(page = 1) {
  historyPage.value = page
  historyLoading.value = true
  historyError.value = ''
  try {
    const res = await getAgentModelRevisions(historyScope.value, {
      page,
      pageSize: historyPageSize,
    })
    revisions.value = Array.isArray(res?.items) ? res.items : []
    historyTotal.value = Number(res?.total || 0)
  } catch (err) {
    revisions.value = []
    historyTotal.value = 0
    historyError.value = err?.message || '加载修订历史失败'
  } finally {
    historyLoading.value = false
  }
}

async function confirmRollback() {
  if (!pendingRollback.value || savingScope.value) return
  const scope = historyScope.value
  const target = pendingRollback.value
  const ctx = getBaselineContext(scope)
  const patch = buildRollbackFormPatch(scope, target, ctx.baselineUrl, ctx.hasStoredKey)

  if (patch.requiresKeyReentry) {
    Object.assign(forms[scope], {
      providerType: patch.providerType,
      baseUrl: patch.baseUrl,
      modelName: patch.modelName,
      useConfig: patch.useConfig,
      apiKeyAction: patch.apiKeyAction,
      apiKey: '',
      changeNote: patch.changeNote,
    })
    pendingRollback.value = null
    historyVisible.value = false
    ElMessage.warning('目标修订地址 Origin 与当前密钥不一致，已回填到表单，请重新输入 API Key 后保存')
    return
  }

  savingScope.value = scope
  try {
    const expectedRevision = scope === 'GLOBAL'
      ? Number(overview.value?.global?.revision ?? 0)
      : Number(overview.value?.roles?.[scope]?.revision ?? 0)
    await saveAgentModelConfig(scope, {
      expectedRevision,
      providerType: patch.providerType || null,
      baseUrl: patch.baseUrl || null,
      modelName: patch.modelName || null,
      apiKeyAction: patch.apiKeyAction,
      apiKey: null,
      useConfig: patch.useConfig,
      changeNote: patch.changeNote,
    })
    pendingRollback.value = null
    ElMessage.success(overview.value?.enabled ? '已回滚为新修订，将对新任务生效' : '已保存回滚修订，总开关开启后对新任务生效')
    await loadOverview({ preserveDrafts: true, onlySyncScope: scope })
    await loadRevisions(1)
  } catch (err) {
    if (err?.code === 409) {
      conflictMessage.value = err?.message || '配置已被其他管理员修改，请刷新后重试'
      pendingRollback.value = null
    } else {
      historyError.value = err?.message || '回滚保存失败'
    }
  } finally {
    savingScope.value = ''
  }
}

onMounted(() => {
  loadOverview({ preserveDrafts: false })
})
</script>

<style scoped>
.agent-model-settings {
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.page-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 16px;
}

.page-title {
  margin: 0;
  font-size: 20px;
  font-weight: 600;
  color: var(--ydt-text);
}

.page-subtitle {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--ydt-text-secondary);
}

.top-banner {
  margin: 0;
}

.env-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  font-weight: 600;
}

.roles-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 16px;
}

.rollback-confirm-box {
  margin-bottom: 14px;
}

.rollback-detail {
  margin: 4px 0 10px;
  font-size: 13px;
}

.rollback-actions {
  display: flex;
  gap: 8px;
}

.drawer-pager {
  margin-top: 16px;
  display: flex;
  justify-content: flex-end;
}

@media (max-width: 960px) {
  .roles-grid {
    grid-template-columns: 1fr;
  }
}
</style>

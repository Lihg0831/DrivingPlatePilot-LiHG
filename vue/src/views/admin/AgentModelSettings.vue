<template>
  <div class="agent-model-settings space-y-5">
    <WsPageHeader
      title="AI 智能体模型配置"
      description="集中管理全局默认、首页对话智能体（HOME_CHAT）、RAG 向量模型（RAG_EMBEDDING）与工作台四角色 Agent 模型网关、协议及加密密钥。"
      badge="平台治理"
    >
      <template #actions>
        <Button
          type="button"
          variant="outline"
          size="sm"
          :disabled="loading || refreshing"
          data-testid="refresh-overview-btn"
          @click="loadOverview({ preserveDrafts: false })"
        >
          <RefreshCw
            class="size-3.5"
            :class="{ 'animate-spin': loading || refreshing }"
            aria-hidden="true"
          />
          <span>{{ refreshing ? '刷新中...' : '刷新配置' }}</span>
        </Button>
      </template>
    </WsPageHeader>

    <WsErrorBanner
      v-if="loadError"
      :message="loadError"
      :loading="loading"
      test-id="load-error-banner"
      retry-test-id="load-error-retry"
      @retry="loadOverview({ preserveDrafts: false })"
    />

    <div
      v-if="conflictMessage"
      role="alert"
      data-testid="conflict-banner"
      class="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-red-200 bg-red-50/90 px-4 py-3 text-sm text-red-800 dark:border-red-900/70 dark:bg-red-950/50 dark:text-red-200"
    >
      <div class="flex items-center gap-2 min-w-0">
        <AlertTriangle class="size-4 shrink-0" aria-hidden="true" />
        <span class="font-medium">{{ conflictMessage }}</span>
      </div>
      <Button
        type="button"
        variant="outline"
        size="sm"
        @click="loadOverview({ preserveDrafts: false })"
      >
        刷新最新配置
      </Button>
    </div>

    <section
      v-if="overview"
      data-testid="model-status-bar"
      aria-label="模型配置运行与安全状态"
      class="rounded-xl border border-[var(--ws-border)] bg-[var(--ws-surface)] p-4 shadow-xs space-y-2.5"
    >
      <div class="flex flex-wrap items-center gap-2">
        <span
          v-if="overview.enabled"
          class="inline-flex items-center gap-1.5 rounded-full border border-emerald-200 bg-emerald-50 px-3 py-1 text-xs font-medium text-emerald-800 dark:border-emerald-800/80 dark:bg-emerald-950/60 dark:text-emerald-200"
        >
          <CheckCircle2 class="size-3.5 shrink-0" aria-hidden="true" />
          <span>总开关已开启 · 新任务读取数据库配置</span>
        </span>
        <span
          v-else
          data-testid="switch-disabled-banner"
          class="inline-flex items-center gap-1.5 rounded-lg border border-sky-200 bg-sky-50 px-3 py-1.5 text-xs font-medium text-sky-900 dark:border-sky-800/80 dark:bg-sky-950/60 dark:text-sky-200"
        >
          <Info class="size-3.5 shrink-0" aria-hidden="true" />
          <span>当前总开关未开启（AI_AGENT_MODEL_CONFIG_ENABLED=false），运行时使用环境变量回退；仍可查看并保存数据库修订</span>
        </span>

        <span
          v-if="overview.masterKeyConfigured"
          class="inline-flex items-center gap-1.5 rounded-full border border-emerald-200 bg-emerald-50 px-3 py-1 text-xs font-medium text-emerald-800 dark:border-emerald-800/80 dark:bg-emerald-950/60 dark:text-emerald-200"
        >
          <ShieldCheck class="size-3.5 shrink-0" aria-hidden="true" />
          <span>主密钥已就绪 · AES-GCM 加密存储</span>
        </span>

        <span
          v-if="overview.allowedHostsConfigured"
          class="inline-flex items-center gap-1.5 rounded-full border border-emerald-200 bg-emerald-50 px-3 py-1 text-xs font-medium text-emerald-800 dark:border-emerald-800/80 dark:bg-emerald-950/60 dark:text-emerald-200"
        >
          <Globe class="size-3.5 shrink-0" aria-hidden="true" />
          <span>域名白名单已配置</span>
        </span>
      </div>

      <div
        v-if="!overview.masterKeyConfigured"
        role="alert"
        data-testid="master-key-missing-banner"
        class="flex items-start gap-2.5 rounded-lg border border-red-200 bg-red-50/90 px-3.5 py-2.5 text-xs text-red-800 dark:border-red-900/70 dark:bg-red-950/50 dark:text-red-200"
      >
        <ShieldAlert class="mt-0.5 size-4 shrink-0" aria-hidden="true" />
        <div class="space-y-0.5 leading-relaxed">
          <p class="font-semibold">主密钥未配置（AI_AGENT_CONFIG_MASTER_KEY），无法读取、保存或测试密钥</p>
          <p class="opacity-90">
            当前仅可查看非敏感字段（模型名、Base URL、生效来源、修订号），密钥状态显示为“不可用”；保存与连接测试已禁用。
          </p>
        </div>
      </div>

      <div
        v-if="!overview.allowedHostsConfigured"
        data-testid="allowed-hosts-warning"
        class="flex items-start gap-2.5 rounded-lg border border-amber-200 bg-amber-50/90 px-3.5 py-2 text-xs text-amber-900 dark:border-amber-800/80 dark:bg-amber-950/50 dark:text-amber-200"
      >
        <AlertTriangle class="mt-0.5 size-3.5 shrink-0" aria-hidden="true" />
        <span class="leading-relaxed">
          域名白名单未配置（默认值，待负责人确认）：当前仅校验公网 HTTPS 地址；生产建议配置 AI_AGENT_MODEL_ALLOWED_HOSTS
        </span>
      </div>
    </section>

    <div v-if="loading && !overview" class="space-y-4" aria-busy="true">
      <Skeleton class="h-28 w-full rounded-xl" />
      <Skeleton class="h-64 w-full rounded-xl" />
    </div>

    <section
      v-if="overview"
      data-testid="env-fallback-card"
      class="rounded-xl border border-[var(--ws-border)] bg-[var(--ws-surface)] p-4 sm:p-5 shadow-xs space-y-3"
    >
      <div class="flex flex-wrap items-center justify-between gap-2">
        <div class="flex items-center gap-2">
          <Server class="size-4 text-[var(--ws-ink-secondary)]" aria-hidden="true" />
          <h2 class="text-sm font-semibold text-[var(--ws-ink)]">环境变量回退（ENV Fallback）</h2>
        </div>
        <WsStatusBadge
          :value="overview.environmentFallback?.configured ? 'ENABLED' : 'PENDING'"
          :label="overview.environmentFallback?.configured ? '已配置' : '未配置'"
          :tone="overview.environmentFallback?.configured ? 'success' : 'warning'"
        />
      </div>

      <dl
        data-testid="env-fallback-grid"
        class="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-3"
      >
        <div class="rounded-lg border border-[var(--ws-border)] bg-[var(--ws-surface-muted)]/70 px-2.5 py-2.5 min-w-0">
          <dt class="text-[11px] font-medium text-[var(--ws-ink-muted)]">协议</dt>
          <dd class="mt-1 text-[11px] font-semibold tracking-tight text-[var(--ws-ink)] whitespace-nowrap" :title="overview.environmentFallback?.provider || ''">
            {{ overview.environmentFallback?.provider || '—' }}
          </dd>
        </div>
        <div class="rounded-lg border border-[var(--ws-border)] bg-[var(--ws-surface-muted)]/70 px-3.5 py-2.5 min-w-0">
          <dt class="text-[11px] font-medium text-[var(--ws-ink-muted)]">Base URL</dt>
          <dd class="mt-1 font-mono text-xs text-[var(--ws-ink)] truncate" :title="overview.environmentFallback?.baseUrl || ''">
            {{ overview.environmentFallback?.baseUrl || '—' }}
          </dd>
        </div>
        <div class="rounded-lg border border-[var(--ws-border)] bg-[var(--ws-surface-muted)]/70 px-3.5 py-2.5 min-w-0">
          <dt class="text-[11px] font-medium text-[var(--ws-ink-muted)]">模型名</dt>
          <dd class="mt-1 text-xs font-semibold text-[var(--ws-ink)] break-words">
            {{ overview.environmentFallback?.modelName || '—' }}
          </dd>
        </div>
        <div class="rounded-lg border border-[var(--ws-border)] bg-[var(--ws-surface-muted)]/70 px-3.5 py-2.5 min-w-0">
          <dt class="text-[11px] font-medium text-[var(--ws-ink-muted)]">API Key</dt>
          <dd class="mt-1 text-xs font-semibold text-[var(--ws-ink)]">
            {{ overview.environmentFallback?.apiKeyConfigured ? '已配置' : '未配置' }}
          </dd>
        </div>
      </dl>
    </section>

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

      <div class="section-block space-y-3">
        <div
          v-if="overview.homeChatAgentEnabled === false"
          data-testid="home-chat-switch-disabled-banner"
          class="flex items-start gap-2.5 rounded-xl border border-sky-200 bg-sky-50 px-4 py-3 text-xs text-sky-900 dark:border-sky-800/80 dark:bg-sky-950/60 dark:text-sky-200"
        >
          <Info class="mt-0.5 size-4 shrink-0" aria-hidden="true" />
          <span class="leading-relaxed">
            当前首页只读智能体开关未开启（AI_CHAT_AGENT_ENABLED=false），首页对话暂使用传统问答路径；您仍可提前配置、保存、测试连接或查看修订历史，开启开关后对新对话立即生效。
          </span>
        </div>

        <AgentModelScopeCard
          :scope="HOME_CHAT_SCOPE"
          :title="SCOPE_META.HOME_CHAT.title"
          :subtitle="SCOPE_META.HOME_CHAT.subtitle"
          :scope-view="overview.homeChat"
          :inherited-view="homeChatInheritedView"
          :form="forms.HOME_CHAT"
          :master-key-configured="overview.masterKeyConfigured"
          :saving="savingScope === HOME_CHAT_SCOPE"
          :testing="testingScope === HOME_CHAT_SCOPE"
          :scope-error="scopeErrors.HOME_CHAT"
          @save="handleSave(HOME_CHAT_SCOPE)"
          @test="handleTest(HOME_CHAT_SCOPE)"
          @history="openHistory(HOME_CHAT_SCOPE)"
        />
      </div>

      <div class="section-block space-y-3">
        <div
          v-if="overview.ragEnabled === false"
          data-testid="rag-embedding-switch-disabled-banner"
          class="flex items-start gap-2.5 rounded-xl border border-sky-200 bg-sky-50 px-4 py-3 text-xs text-sky-900 dark:border-sky-800/80 dark:bg-sky-950/60 dark:text-sky-200"
        >
          <Info class="mt-0.5 size-4 shrink-0" aria-hidden="true" />
          <span class="leading-relaxed">
            当前 RAG 知识库开关未开启（AI_RAG_ENABLED=false）；您仍可提前配置、保存、测试向量模型连接与维度一致性，开启开关后对知识库索引与检索立即生效。
          </span>
        </div>

        <AgentModelScopeCard
          :scope="RAG_EMBEDDING_SCOPE"
          :title="SCOPE_META.RAG_EMBEDDING.title"
          :subtitle="SCOPE_META.RAG_EMBEDDING.subtitle"
          :scope-view="overview.ragEmbedding"
          :inherited-view="ragEmbeddingInheritedView"
          :form="forms.RAG_EMBEDDING"
          :master-key-configured="overview.masterKeyConfigured"
          :saving="savingScope === RAG_EMBEDDING_SCOPE"
          :testing="testingScope === RAG_EMBEDDING_SCOPE"
          :scope-error="scopeErrors.RAG_EMBEDDING"
          @save="handleSave(RAG_EMBEDDING_SCOPE)"
          @test="handleTest(RAG_EMBEDDING_SCOPE)"
          @history="openHistory(RAG_EMBEDDING_SCOPE)"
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
      :model-value="testDialogVisible"
      :scope="testDialogScope"
      :loading="Boolean(testingScope)"
      :result="testResult"
      :error-message="testError"
      @update:model-value="handleTestDialogOpenChange"
      @retest="handleTest(testDialogScope)"
    />

    <el-drawer
      :model-value="historyVisible"
      :title="`${SCOPE_META[historyScope]?.title || historyScope} — 变更历史`"
      size="min(680px, 94vw)"
      data-testid="revision-history-drawer"
      @update:model-value="handleHistoryOpenChange"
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
import { computed, onActivated, onBeforeUnmount, onDeactivated, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  AlertTriangle,
  CheckCircle2,
  Globe,
  Info,
  RefreshCw,
  Server,
  ShieldAlert,
  ShieldCheck,
} from 'lucide-vue-next'
import {
  getAgentModelOverview,
  getAgentModelRevisions,
  saveAgentModelConfig,
  testAgentModelConnection,
} from '@/api/agentModel'
import { isHandledApiError } from '@/api/request'
import AgentModelScopeCard from '@/components/admin/AgentModelScopeCard.vue'
import AgentModelTestDialog from '@/components/admin/AgentModelTestDialog.vue'
import { Button } from '@/components/ui/button'
import { Skeleton } from '@/components/ui/skeleton'
import { WsErrorBanner, WsPageHeader, WsStatusBadge } from '@/components/workspace'
import {
  HOME_CHAT_SCOPE,
  RAG_EMBEDDING_SCOPE,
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

defineOptions({ name: 'WsAgentModelSettings' })

const ALL_SCOPES = ['GLOBAL', HOME_CHAT_SCOPE, RAG_EMBEDDING_SCOPE, ...ROLE_SCOPES]

const loading = ref(false)
const refreshing = ref(false)
const loadError = ref('')
const conflictMessage = ref('')
const overview = ref(null)

let latestOverviewSeq = 0
let latestRevisionsSeq = 0
let latestTestSeq = 0
let hasLoadedOnce = false
let disposed = false

const forms = reactive({
  GLOBAL: createScopeFormState('GLOBAL', null),
  HOME_CHAT: createScopeFormState(HOME_CHAT_SCOPE, null),
  RAG_EMBEDDING: createScopeFormState(RAG_EMBEDDING_SCOPE, null),
  STUDENT: createScopeFormState('STUDENT', null),
  COACH: createScopeFormState('COACH', null),
  SCHOOL: createScopeFormState('SCHOOL', null),
  ADMIN: createScopeFormState('ADMIN', null),
})

const scopeErrors = reactive({
  GLOBAL: '',
  HOME_CHAT: '',
  RAG_EMBEDDING: '',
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

const homeChatEnvInheritedView = computed(() => {
  const env = overview.value?.homeChatEnvironmentFallback || overview.value?.environmentFallback || {}
  return {
    providerType: env.provider || 'OPENAI_COMPATIBLE',
    baseUrl: env.baseUrl || '',
    modelName: env.modelName || '',
    apiKeyConfigured: Boolean(env.apiKeyConfigured),
  }
})

const homeChatInheritedView = computed(() => {
  const g = overview.value?.global
  if (g && g.revision > 0 && g.useConfig) {
    return {
      providerType: g.providerType || homeChatEnvInheritedView.value.providerType,
      baseUrl: g.baseUrl || homeChatEnvInheritedView.value.baseUrl,
      modelName: g.modelName || homeChatEnvInheritedView.value.modelName,
      apiKeyConfigured: Boolean(g.apiKeyConfigured || homeChatEnvInheritedView.value.apiKeyConfigured),
    }
  }
  return homeChatEnvInheritedView.value
})

const ragEmbeddingEnvInheritedView = computed(() => {
  const env = overview.value?.ragEmbeddingEnvironmentFallback || {}
  return {
    providerType: env.provider || 'DASHSCOPE_NATIVE',
    baseUrl: env.baseUrl || 'https://dashscope.aliyuncs.com',
    modelName: env.modelName || 'text-embedding-v4',
    apiKeyConfigured: Boolean(env.apiKeyConfigured),
  }
})

const ragEmbeddingInheritedView = computed(() => {
  const g = overview.value?.global
  if (g && g.revision > 0 && g.useConfig) {
    return {
      providerType: g.providerType || ragEmbeddingEnvInheritedView.value.providerType,
      baseUrl: g.baseUrl || ragEmbeddingEnvInheritedView.value.baseUrl,
      modelName: ragEmbeddingEnvInheritedView.value.modelName,
      apiKeyConfigured: Boolean(g.apiKeyConfigured || ragEmbeddingEnvInheritedView.value.apiKeyConfigured),
    }
  }
  return ragEmbeddingEnvInheritedView.value
})

function syncForms(data, targetScopes = ALL_SCOPES) {
  for (const scope of targetScopes) {
    forms[scope] = createScopeFormState(scope, data)
    scopeErrors[scope] = ''
  }
}

async function loadOverview({ preserveDrafts = false, onlySyncScope = null, background = false } = {}) {
  if (disposed) return
  const seq = ++latestOverviewSeq
  if (background && overview.value) {
    refreshing.value = true
  } else {
    loading.value = true
    loadError.value = ''
  }
  if (!preserveDrafts) {
    conflictMessage.value = ''
  }
  try {
    const data = await getAgentModelOverview()
    if (disposed || seq !== latestOverviewSeq) return
    overview.value = data
    hasLoadedOnce = true
    loadError.value = ''
    if (onlySyncScope) {
      syncForms(data, [onlySyncScope])
    } else if (!preserveDrafts) {
      syncForms(data, ALL_SCOPES)
    }
  } catch (err) {
    if (disposed || seq !== latestOverviewSeq) return
    const msg = err?.message || '加载 Agent 模型配置失败'
    if (!background || !overview.value) {
      loadError.value = msg
      if (!isHandledApiError(err)) {
        ElMessage.error(msg)
      }
    }
  } finally {
    if (!disposed && seq === latestOverviewSeq) {
      loading.value = false
      refreshing.value = false
    }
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
  const isHomeChat = scope === HOME_CHAT_SCOPE
  const isRagEmbedding = scope === RAG_EMBEDDING_SCOPE
  const r = isHomeChat
    ? overview.value?.homeChat
    : (isRagEmbedding ? overview.value?.ragEmbedding : overview.value?.roles?.[scope])
  const inherited = isHomeChat
    ? homeChatInheritedView.value
    : (isRagEmbedding ? ragEmbeddingInheritedView.value : roleInheritedView.value)
  const hasStoredKey = Boolean(r?.apiKeyConfigured)
  const baselineUrl = hasStoredKey
    ? (r?.baseUrl || inherited.baseUrl)
    : inherited.baseUrl
  const draftEffectiveUrl = String(form.baseUrl ?? '').trim() || inherited.baseUrl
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
    if (disposed) return
    clearSecretFields(forms[scope])
    const notice = scope === HOME_CHAT_SCOPE
      ? (overview.value?.enabled && overview.value?.homeChatAgentEnabled !== false
        ? '已保存首页对话智能体配置，将对新对话生效'
        : '已保存配置，总开关与首页智能体开关开启后对新对话生效')
      : (scope === RAG_EMBEDDING_SCOPE
        ? (overview.value?.enabled && overview.value?.ragEnabled !== false
          ? '已保存 RAG 向量模型配置，将对新的知识库索引与检索生效'
          : '已保存配置，总开关与 RAG 开关开启后对知识库索引与检索生效')
        : (overview.value?.enabled
          ? '已保存配置，将对新提交的任务生效'
          : '已保存，总开关开启后对新任务生效'))
    ElMessage.success(notice)
    await loadOverview({ preserveDrafts: true, onlySyncScope: scope, background: true })
  } catch (err) {
    if (disposed) return
    if (err?.code === 409) {
      conflictMessage.value = err?.message || '配置已被其他管理员修改，请刷新后重试'
    } else {
      const msg = err?.message || '保存配置失败'
      scopeErrors[scope] = msg
      if (!isHandledApiError(err)) {
        ElMessage.error(msg)
      }
    }
  } finally {
    if (!disposed) {
      savingScope.value = ''
    }
  }
}

async function handleTest(scope) {
  if (testingScope.value) return
  scopeErrors[scope] = ''
  if (!overview.value?.masterKeyConfigured) return

  const seq = ++latestTestSeq
  testDialogScope.value = scope
  testDialogVisible.value = true
  testResult.value = null
  testError.value = ''
  testingScope.value = scope

  const canFallbackEnvKey = scope === 'GLOBAL'
    && Boolean(envInheritedView.value.apiKeyConfigured)
    && !isOriginChanged(
      envInheritedView.value.baseUrl,
      String(forms[scope]?.baseUrl ?? '').trim() || envInheritedView.value.baseUrl,
    )

  try {
    const res = await testAgentModelConnection(
      scope,
      buildTestPayload(scope, forms[scope], { canFallbackEnvKey }),
    )
    if (disposed || seq !== latestTestSeq) return
    testResult.value = res
  } catch (err) {
    if (disposed || seq !== latestTestSeq) return
    const msg = err?.message || '连接测试失败'
    testError.value = msg
    if (!isHandledApiError(err)) {
      ElMessage.error(msg)
    }
  } finally {
    if (!disposed && seq === latestTestSeq) {
      testingScope.value = ''
    }
  }
}

function handleTestDialogOpenChange(nextOpen) {
  if (!nextOpen) {
    testDialogVisible.value = false
    testingScope.value = ''
    latestTestSeq += 1
    return
  }
  testDialogVisible.value = true
}

function handleHistoryOpenChange(nextOpen) {
  if (!nextOpen) {
    historyVisible.value = false
    historyLoading.value = false
    pendingRollback.value = null
    latestRevisionsSeq += 1
    return
  }
  historyVisible.value = true
}

async function openHistory(scope) {
  historyScope.value = scope
  historyVisible.value = true
  pendingRollback.value = null
  await loadRevisions(1)
}

async function loadRevisions(page = 1) {
  if (disposed) return
  const seq = ++latestRevisionsSeq
  const scope = historyScope.value
  historyPage.value = page
  historyLoading.value = true
  historyError.value = ''
  try {
    const res = await getAgentModelRevisions(scope, {
      page,
      pageSize: historyPageSize,
    })
    if (disposed || seq !== latestRevisionsSeq) return
    revisions.value = Array.isArray(res?.items) ? res.items : []
    historyTotal.value = Number(res?.total || 0)
  } catch (err) {
    if (disposed || seq !== latestRevisionsSeq) return
    revisions.value = []
    historyTotal.value = 0
    const msg = err?.message || '加载修订历史失败'
    historyError.value = msg
    if (!isHandledApiError(err)) {
      ElMessage.error(msg)
    }
  } finally {
    if (!disposed && seq === latestRevisionsSeq) {
      historyLoading.value = false
    }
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
    handleHistoryOpenChange(false)
    ElMessage.warning('目标修订地址 Origin 与当前密钥不一致，已回填到表单，请重新输入 API Key 后保存')
    return
  }

  savingScope.value = scope
  try {
    const expectedRevision = scope === 'GLOBAL'
      ? Number(overview.value?.global?.revision ?? 0)
      : (scope === HOME_CHAT_SCOPE
        ? Number(overview.value?.homeChat?.revision ?? 0)
        : (scope === RAG_EMBEDDING_SCOPE
          ? Number(overview.value?.ragEmbedding?.revision ?? 0)
          : Number(overview.value?.roles?.[scope]?.revision ?? 0)))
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
    if (disposed) return
    pendingRollback.value = null
    const rollbackNotice = scope === HOME_CHAT_SCOPE
      ? (overview.value?.enabled && overview.value?.homeChatAgentEnabled !== false
        ? '已回滚为新修订，将对新对话生效'
        : '已保存回滚修订，总开关与首页智能体开关开启后对新对话生效')
      : (scope === RAG_EMBEDDING_SCOPE
        ? (overview.value?.enabled && overview.value?.ragEnabled !== false
          ? '已回滚为新修订，将对新的知识库索引与检索生效'
          : '已保存回滚修订，总开关与 RAG 开关开启后对知识库索引与检索生效')
        : (overview.value?.enabled
          ? '已回滚为新修订，将对新任务生效'
          : '已保存回滚修订，总开关开启后对新任务生效'))
    ElMessage.success(rollbackNotice)
    await loadOverview({ preserveDrafts: true, onlySyncScope: scope, background: true })
    if (disposed || !historyVisible.value) return
    await loadRevisions(1)
  } catch (err) {
    if (disposed) return
    if (err?.code === 409) {
      conflictMessage.value = err?.message || '配置已被其他管理员修改，请刷新后重试'
      pendingRollback.value = null
    } else {
      const msg = err?.message || '回滚保存失败'
      historyError.value = msg
      if (!isHandledApiError(err)) {
        ElMessage.error(msg)
      }
    }
  } finally {
    if (!disposed) {
      savingScope.value = ''
    }
  }
}

onMounted(() => {
  disposed = false
  void loadOverview({ preserveDrafts: false })
})

onActivated(() => {
  if (!disposed && hasLoadedOnce) {
    void loadOverview({ preserveDrafts: true, background: true })
  }
})

onDeactivated(() => {
  handleHistoryOpenChange(false)
  handleTestDialogOpenChange(false)
})

onBeforeUnmount(() => {
  disposed = true
  latestOverviewSeq += 1
  latestRevisionsSeq += 1
  latestTestSeq += 1
})

defineExpose({
  loadOverview,
  loadRevisions,
  openHistory,
  handleTest,
  overview,
})
</script>

<style scoped>
.agent-model-settings {
  min-width: 0;
}

.top-banner {
  margin-bottom: 12px;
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
  flex-wrap: wrap;
  gap: 8px;
}

.drawer-pager {
  margin-top: 16px;
  display: flex;
  justify-content: flex-end;
}

@media (max-width: 1024px) {
  .roles-grid {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>

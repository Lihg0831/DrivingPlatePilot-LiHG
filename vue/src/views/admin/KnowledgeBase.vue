<template>
  <div class="space-y-6">
    <WsPageHeader
      title="AI 知识库"
      description="管理驾考题库向量索引、通用文档知识库与在线召回质量，支持真增量异步同步与双集合融合检索。"
    >
      <template #badge>
        <WsStatusBadge
          data-testid="kb-status-badge"
          :value="status.status"
          :label="statusLabel"
          :tone="statusBadgeTone"
        />
      </template>

      <template #actions>
        <Button
          type="button"
          variant="outline"
          size="sm"
          :disabled="statusLoading || refreshing"
          data-testid="kb-refresh-btn"
          @click="handleManualRefresh"
        >
          <RefreshCw
            class="size-3.5"
            :class="{ 'animate-spin': statusLoading || refreshing }"
            aria-hidden="true"
          />
          <span>{{ refreshing ? '刷新中...' : '刷新状态' }}</span>
        </Button>

        <Button
          type="button"
          variant="secondary"
          size="sm"
          :disabled="busy || !status.enabled"
          data-testid="kb-incremental-btn"
          @click="openIncrementalConfirm"
        >
          <Loader2 v-if="indexing" class="size-3.5 animate-spin" aria-hidden="true" />
          <Upload v-else class="size-3.5" aria-hidden="true" />
          <span>增量索引</span>
        </Button>

        <Button
          type="button"
          size="sm"
          :disabled="busy || !status.enabled"
          data-testid="kb-rebuild-btn"
          @click="openRebuildConfirm"
        >
          <Loader2 v-if="rebuilding" class="size-3.5 animate-spin" aria-hidden="true" />
          <RotateCcw v-else class="size-3.5" aria-hidden="true" />
          <span>重建索引</span>
        </Button>
      </template>
    </WsPageHeader>

    <WsErrorBanner
      v-if="loadError"
      :message="loadError"
      :loading="statusLoading"
      test-id="kb-error-banner"
      retry-test-id="kb-retry-btn"
      @retry="refreshStatus({ background: false })"
    />

    <section
      v-if="hasLoadedOnceRef"
      aria-label="向量底座与模型状态"
      class="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-[var(--ws-border)] bg-[var(--ws-surface)] px-4 py-3 text-xs shadow-xs"
    >
      <div class="flex flex-wrap items-center gap-2.5">
        <span
          data-testid="kb-provider-badge"
          class="inline-flex items-center gap-1.5 rounded-full border border-sky-200 bg-sky-50 px-2.5 py-0.5 font-medium text-sky-800 dark:border-sky-800/80 dark:bg-sky-950/60 dark:text-sky-200"
        >
          <span>向量引擎：{{ providerLabel }}</span>
        </span>

        <span
          data-testid="kb-milvus-health"
          class="inline-flex items-center gap-1.5 rounded-full border px-2.5 py-0.5 font-medium"
          :class="status.milvusConnected
            ? 'border-emerald-200 bg-emerald-50 text-emerald-800 dark:border-emerald-800/80 dark:bg-emerald-950/60 dark:text-emerald-200'
            : 'border-red-200 bg-red-50 text-red-800 dark:border-red-900/70 dark:bg-red-950/50 dark:text-red-200'"
        >
          <span
            class="size-1.5 rounded-full"
            :class="status.milvusConnected ? 'bg-emerald-500' : 'bg-red-500'"
            aria-hidden="true"
          />
          <span>{{ providerLabel }}：{{ status.milvusMessage || (status.milvusConnected ? '已连接' : '未连接') }}</span>
        </span>

        <span
          v-if="status.embeddingInfo"
          data-testid="kb-embedding-info"
          class="inline-flex items-center gap-1.5 rounded-full border border-[var(--ws-border)] bg-[var(--ws-surface-muted)] px-2.5 py-0.5 text-[var(--ws-ink-secondary)]"
        >
          <span>向量模型：</span>
          <strong class="font-mono text-[var(--ws-ink)]">{{ status.embeddingInfo.model || '—' }}</strong>
          <span class="tabular-nums">· {{ status.embeddingInfo.vectorDimension || 1024 }} 维</span>
          <span class="opacity-75">({{ status.embeddingInfo.source || 'ENV' }})</span>
        </span>
      </div>

      <Button
        type="button"
        variant="ghost"
        size="sm"
        class="h-7 px-2 text-xs"
        data-testid="kb-goto-model-settings-btn"
        @click="goToModelSettings"
      >
        <span>配置向量模型</span>
      </Button>
    </section>

    <div
      v-if="pendingSyncCount > 0"
      role="status"
      data-testid="kb-pending-sync-banner"
      class="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-amber-200 bg-amber-50/90 px-4 py-3 text-xs text-amber-900 dark:border-amber-800/80 dark:bg-amber-950/50 dark:text-amber-200"
    >
      <div class="flex items-center gap-2">
        <AlertCircle class="size-4 shrink-0" aria-hidden="true" />
        <span>
          检测到题库存在 <strong class="tabular-nums">{{ pendingSyncCount }}</strong> 条待同步变更
          <span v-if="status.questionStats" class="opacity-85 tabular-nums">
            （新增 {{ status.questionStats.pendingAddCount }} · 修改 {{ status.questionStats.pendingUpdateCount }} · 删除 {{ status.questionStats.pendingDeleteCount }}）
          </span>
        </span>
      </div>
      <Button
        type="button"
        size="sm"
        variant="outline"
        class="h-7 px-2.5 text-xs"
        :disabled="busy || !status.enabled"
        data-testid="kb-sync-pending-btn"
        @click="triggerQuickSyncAll"
      >
        一键增量同步
      </Button>
    </div>

    <div class="kb-tabs">
      <div
        role="tablist"
        aria-label="知识库功能视图"
        class="kb-tablist"
      >
        <button
          v-for="(tab, idx) in TABS"
          :key="tab.key"
          :id="tab.id"
          type="button"
          role="tab"
          :aria-selected="activeTab === tab.key"
          :tabindex="activeTab === tab.key ? 0 : -1"
          :data-testid="`kb-tab-${tab.key}`"
          class="kb-tab"
          @click="selectTab(tab.key)"
          @keydown="handleTabKeydown($event, idx)"
        >
          <span>{{ tab.label }}</span>
          <span
            v-if="tab.key === 'documents' && status.documentStats?.totalDocs > 0"
            class="kb-tab-count tabular-nums"
          >
            {{ status.documentStats.totalDocs }}
          </span>
        </button>
      </div>

      <div
        role="tabpanel"
        :aria-labelledby="TABS[0].id"
        :hidden="activeTab !== 'index'"
      >
        <div class="space-y-6 pt-5">
          <section
            aria-label="索引控制栏"
            class="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-[var(--ws-border)] bg-[var(--ws-surface)] px-4 py-3 shadow-xs"
          >
            <div class="flex flex-wrap items-center gap-2.5">
              <span class="text-xs font-medium text-[var(--ws-ink-secondary)]">目标科目</span>
              <div
                role="group"
                aria-label="索引科目"
                data-testid="kb-subject-group"
                class="inline-flex items-center gap-1.5"
              >
                <Button
                  type="button"
                  size="sm"
                  :variant="subject === null ? 'default' : 'outline'"
                  :aria-pressed="subject === null"
                  :disabled="busy"
                  data-testid="kb-subject-all"
                  @click="subject = null"
                >
                  全部科目
                </Button>
                <Button
                  type="button"
                  size="sm"
                  :variant="subject === 1 ? 'default' : 'outline'"
                  :aria-pressed="subject === 1"
                  :disabled="busy"
                  data-testid="kb-subject-1"
                  @click="subject = 1"
                >
                  科目一
                </Button>
                <Button
                  type="button"
                  size="sm"
                  :variant="subject === 4 ? 'default' : 'outline'"
                  :aria-pressed="subject === 4"
                  :disabled="busy"
                  data-testid="kb-subject-4"
                  @click="subject = 4"
                >
                  科目四
                </Button>
              </div>
            </div>

            <div class="flex flex-wrap items-center gap-2 text-xs text-[var(--ws-ink-secondary)]">
              <span class="font-medium">向量集合：</span>
              <code class="rounded-md border border-[var(--ws-border)] bg-[var(--ws-surface-muted)] px-2 py-0.5 font-mono text-[11.5px] text-[var(--ws-ink)] break-all">
                {{ status.collection || '—' }}
              </code>
            </div>
          </section>

          <div
            v-if="isRunning"
            role="status"
            data-testid="kb-running-banner"
            class="flex items-center gap-2.5 rounded-xl border border-amber-200 bg-amber-50/90 px-4 py-3 text-xs font-medium text-amber-900 dark:border-amber-800/80 dark:bg-amber-950/50 dark:text-amber-200"
          >
            <Loader2 class="size-4 shrink-0 animate-spin" aria-hidden="true" />
            <span>索引任务执行中，页面可见时将每 5 秒自动刷新最新状态</span>
          </div>

          <div
            v-else-if="hasLoadedOnceRef && !status.enabled && !loadError"
            data-testid="kb-disabled-banner"
            class="flex items-center gap-2.5 rounded-xl border border-sky-200 bg-sky-50/90 px-4 py-3 text-xs font-medium text-sky-900 dark:border-sky-800/80 dark:bg-sky-950/50 dark:text-sky-200"
          >
            <Info class="size-4 shrink-0" aria-hidden="true" />
            <span>RAG 当前未启用，请先在后端配置 AI_RAG_ENABLED=true</span>
          </div>

          <section
            v-if="showProgressPanel"
            data-testid="kb-async-progress"
            aria-label="索引实时进度"
            class="rounded-xl border border-[var(--ws-border)] bg-[var(--ws-surface)] p-4 shadow-xs space-y-2.5"
          >
            <div class="flex flex-wrap items-center justify-between gap-2 text-xs">
              <span class="font-semibold text-[var(--ws-ink)]">
                {{ isRunning ? '异步索引进度' : '最近一次索引执行明细' }}
              </span>
              <span class="font-mono text-[var(--ws-ink-secondary)] tabular-nums">
                {{ status.processedCount }} / {{ status.sourceCount }}（{{ progressPercent }}%）
              </span>
            </div>
            <div class="h-2 w-full overflow-hidden rounded-full bg-[var(--ws-surface-muted)]">
              <div
                class="h-full rounded-full transition-all"
                :class="status.status === 'FAILED' ? 'bg-red-500' : 'bg-blue-600'"
                :style="{ width: `${progressPercent}%` }"
              />
            </div>
            <div class="flex flex-wrap items-center gap-3 text-xs text-[var(--ws-ink-secondary)] tabular-nums">
              <span>写入 {{ status.indexedCount }}</span>
              <span>跳过 {{ status.skippedCount }}</span>
              <span>清理 {{ status.deletedCount }}</span>
              <span :class="status.failedCount > 0 ? 'text-red-600 dark:text-red-400 font-semibold' : ''">
                失败 {{ status.failedCount }}
              </span>
            </div>
          </section>

          <div
            v-if="status.firstFailure"
            role="alert"
            data-testid="kb-first-failure-alert"
            class="flex items-start gap-2.5 rounded-xl border border-red-200 bg-red-50/90 px-4 py-3 text-xs text-red-800 dark:border-red-900/70 dark:bg-red-950/50 dark:text-red-200"
          >
            <AlertCircle class="mt-0.5 size-4 shrink-0" aria-hidden="true" />
            <div class="space-y-0.5 leading-relaxed">
              <p class="font-semibold">最近一次索引存在异常</p>
              <p class="break-words opacity-90">{{ status.firstFailure }}</p>
            </div>
          </div>

          <section
            aria-label="知识库核心指标"
            class="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4"
          >
            <WsStatCard
              label="索引状态"
              :value="statusLabel"
              :hint="status.enabled ? 'RAG 检索已启用' : 'RAG 检索未启用'"
              :tone="statusCardTone"
              :loading="statusLoading && !hasLoadedOnceRef"
            >
              <template #icon>
                <Activity class="size-4" aria-hidden="true" />
              </template>
            </WsStatCard>

            <WsStatCard
              label="文档总数"
              :value="status.sourceCount"
              hint="题库待索引源文档数"
              tone="primary"
              :loading="statusLoading && !hasLoadedOnceRef"
            >
              <template #icon>
                <FileText class="size-4" aria-hidden="true" />
              </template>
            </WsStatCard>

            <WsStatCard
              label="分片总数"
              :value="status.indexedCount"
              :hint="chunkCardHint"
              :tone="chunkCardTone"
              :loading="statusLoading && !hasLoadedOnceRef"
            >
              <template #icon>
                <Layers class="size-4" aria-hidden="true" />
              </template>
            </WsStatCard>

            <WsStatCard
              label="最近重建时间"
              :value="shortLastUpdated"
              :hint="status.durationMs > 0 ? `最近耗时 ${status.durationMs} ms` : '尚未完成索引任务'"
              tone="default"
              :loading="statusLoading && !hasLoadedOnceRef"
            >
              <template #icon>
                <Clock class="size-4" aria-hidden="true" />
              </template>
            </WsStatCard>
          </section>

          <section
            aria-label="知识库运行元数据"
            class="rounded-xl border border-[var(--ws-border)] bg-[var(--ws-surface)] p-5 shadow-xs space-y-4"
          >
            <div class="flex flex-wrap items-center justify-between gap-2">
              <div class="space-y-0.5">
                <h2 class="text-sm font-semibold text-[var(--ws-ink)]">索引运行明细与向量库配置</h2>
                <p class="text-xs text-[var(--ws-ink-muted)]">
                  实时同步后端题库向量索引状态快照，不含任何连接密钥与敏感凭据。
                </p>
              </div>
              <WsStatusBadge
                :value="status.enabled ? 'ENABLED' : 'DISABLED'"
                :label="status.enabled ? 'RAG 已启用' : 'RAG 未启用'"
                :tone="status.enabled ? 'success' : 'neutral'"
              />
            </div>

            <dl
              data-testid="kb-metadata-grid"
              class="grid grid-cols-1 gap-3 md:grid-cols-2"
            >
              <div class="rounded-lg border border-[var(--ws-border)] bg-[var(--ws-surface-muted)]/60 px-4 py-3">
                <dt class="text-xs font-medium text-[var(--ws-ink-muted)]">向量库状态与集合</dt>
                <dd class="mt-1 flex flex-wrap items-center gap-2 text-sm font-medium text-[var(--ws-ink)]">
                  <span class="font-mono text-xs break-all">{{ status.collection || '—' }}</span>
                  <span v-if="status.docCollection" class="text-xs text-[var(--ws-ink-muted)]">
                    / 文档集合 <code class="font-mono">{{ status.docCollection }}</code>
                  </span>
                </dd>
              </div>

              <div class="rounded-lg border border-[var(--ws-border)] bg-[var(--ws-surface-muted)]/60 px-4 py-3">
                <dt class="text-xs font-medium text-[var(--ws-ink-muted)]">最近索引科目与方式</dt>
                <dd class="mt-1 text-sm font-medium text-[var(--ws-ink)]">
                  {{ lastRunSummary }}
                </dd>
              </div>

              <div class="rounded-lg border border-[var(--ws-border)] bg-[var(--ws-surface-muted)]/60 px-4 py-3">
                <dt class="text-xs font-medium text-[var(--ws-ink-muted)]">开始时间</dt>
                <dd class="mt-1 text-sm font-medium text-[var(--ws-ink)] tabular-nums">
                  {{ formatDate(status.lastStartedAt) }}
                </dd>
              </div>

              <div class="rounded-lg border border-[var(--ws-border)] bg-[var(--ws-surface-muted)]/60 px-4 py-3">
                <dt class="text-xs font-medium text-[var(--ws-ink-muted)]">完成时间</dt>
                <dd class="mt-1 text-sm font-medium text-[var(--ws-ink)] tabular-nums">
                  {{ formatDate(status.lastCompletedAt) }}
                </dd>
              </div>

              <div class="rounded-lg border border-[var(--ws-border)] bg-[var(--ws-surface-muted)]/60 px-4 py-3">
                <dt class="text-xs font-medium text-[var(--ws-ink-muted)]">分科目索引覆盖</dt>
                <dd class="mt-1 text-xs font-medium text-[var(--ws-ink)] tabular-nums">
                  <template v-if="status.questionStats">
                    科目一 {{ status.questionStats.subject1IndexedCount }} / {{ status.questionStats.subject1SourceCount }}
                    <span class="mx-1.5 text-[var(--ws-ink-muted)]">·</span>
                    科目四 {{ status.questionStats.subject4IndexedCount }} / {{ status.questionStats.subject4SourceCount }}
                  </template>
                  <template v-else>—</template>
                </dd>
              </div>

              <div class="rounded-lg border border-[var(--ws-border)] bg-[var(--ws-surface-muted)]/60 px-4 py-3">
                <dt class="text-xs font-medium text-[var(--ws-ink-muted)]">失败条数 / 最近耗时</dt>
                <dd class="mt-1 text-sm font-medium tabular-nums">
                  <span :class="status.failedCount > 0 ? 'text-red-600 dark:text-red-400 font-semibold' : 'text-[var(--ws-ink)]'">
                    失败 {{ status.failedCount }} 条
                  </span>
                  <span class="mx-1.5 text-[var(--ws-ink-muted)]">·</span>
                  <span class="text-[var(--ws-ink)]">{{ status.durationMs }} ms</span>
                </dd>
              </div>
            </dl>
          </section>
        </div>
      </div>

      <div
        role="tabpanel"
        :aria-labelledby="TABS[1].id"
        :hidden="activeTab !== 'documents'"
      >
        <div v-if="visitedTabs.documents" class="pt-5">
          <KbDocumentsTab
            :rag-enabled="Boolean(status.enabled)"
            :milvus-connected="Boolean(status.milvusConnected)"
            :doc-collection="status.docCollection || ''"
            @changed="refreshStatus({ background: true })"
          />
        </div>
      </div>

      <div
        role="tabpanel"
        :aria-labelledby="TABS[2].id"
        :hidden="activeTab !== 'search'"
      >
        <div v-if="visitedTabs.search" class="pt-5">
          <KbSearchTestTab
            :rag-enabled="Boolean(status.enabled)"
            :milvus-connected="Boolean(status.milvusConnected)"
          />
        </div>
      </div>
    </div>

    <WsConfirmDialog
      :open="incrementalConfirmOpen"
      title="确认增量索引"
      :description="`将对${subjectLabel(subject)}题库发起真增量异步向量索引任务，仅重新编码新增/变更题目并清理已删向量，是否继续？`"
      confirm-text="确认增量索引"
      cancel-text="取消"
      :loading="indexing"
      @update:open="handleIncrementalOpenChange"
      @confirm="confirmIncremental"
    />

    <WsConfirmDialog
      :open="rebuildConfirmOpen"
      title="确认重建索引"
      :description="`将清理并重建${subjectLabel(subject)}的向量索引，重建期间可能短暂影响检索命中率，是否继续？`"
      confirm-text="继续重建"
      cancel-text="取消"
      variant="destructive"
      :loading="rebuilding"
      @update:open="handleRebuildOpenChange"
      @confirm="confirmRebuild"
    />
  </div>
</template>

<script setup>
import {
  computed,
  getCurrentInstance,
  onActivated,
  onBeforeUnmount,
  onDeactivated,
  onMounted,
  reactive,
  ref,
} from 'vue'
import { ElMessage } from 'element-plus'
import {
  Activity,
  AlertCircle,
  Clock,
  FileText,
  Info,
  Layers,
  Loader2,
  RefreshCw,
  RotateCcw,
  Upload,
} from 'lucide-vue-next'
import { ragIndex, ragIndexAsync, ragStatus } from '@/api/ai'
import { isHandledApiError } from '@/api/request'
import KbDocumentsTab from '@/components/admin/KbDocumentsTab.vue'
import KbSearchTestTab from '@/components/admin/KbSearchTestTab.vue'
import { Button } from '@/components/ui/button'
import {
  WsConfirmDialog,
  WsErrorBanner,
  WsPageHeader,
  WsStatCard,
  WsStatusBadge,
} from '@/components/workspace'

defineOptions({ name: 'WsKnowledgeBase' })

const POLL_INTERVAL_MS = 5000

const TABS = [
  { key: 'index', id: 'kb-tab-panel-index', label: '题库向量索引' },
  { key: 'documents', id: 'kb-tab-panel-documents', label: '通用文档知识库' },
  { key: 'search', id: 'kb-tab-panel-search', label: '在线召回测试' },
]

const instance = getCurrentInstance()
const activeTab = ref('index')
const visitedTabs = reactive({ index: true, documents: false, search: false })

const subject = ref(1)
const indexing = ref(false)
const rebuilding = ref(false)
const statusLoading = ref(false)
const refreshing = ref(false)
const loadError = ref('')
const incrementalConfirmOpen = ref(false)
const rebuildConfirmOpen = ref(false)
const hasLoadedOnceRef = ref(false)

let pollTimer = null
let latestStatusSeq = 0
let disposed = false
let isActive = true

const status = reactive(defaultStatus())

const providerLabel = computed(() => {
  const raw = String(status.vectorStoreProvider || '').trim().toLowerCase()
  if (raw === 'milvus') return 'Milvus'
  if (raw === 'qdrant') return 'Qdrant'
  return status.vectorStoreProvider || 'Qdrant'
})

const isRunning = computed(() => Boolean(status.running) || status.status === 'RUNNING')
const busy = computed(() => indexing.value || rebuilding.value || isRunning.value)
const pendingSyncCount = computed(() => Number(status.questionStats?.pendingSyncCount || 0))
const showProgressPanel = computed(() => (
  isRunning.value
  || Number(status.processedCount || 0) > 0
  || Number(status.skippedCount || 0) > 0
  || Number(status.deletedCount || 0) > 0
))
const progressPercent = computed(() => {
  const total = Number(status.sourceCount || 0)
  if (total <= 0) return isRunning.value ? 0 : 100
  const processed = Number(status.processedCount || 0)
  return Math.max(0, Math.min(100, Math.round((processed / total) * 100)))
})

const statusLabel = computed(() => ({
  IDLE: '未运行',
  RUNNING: '执行中',
  SUCCEEDED: '成功',
  PARTIAL: '部分成功',
  FAILED: '失败',
}[status.status] || status.status || '未知'))

const statusBadgeTone = computed(() => ({
  IDLE: 'neutral',
  RUNNING: 'warning',
  SUCCEEDED: 'success',
  PARTIAL: 'warning',
  FAILED: 'danger',
}[status.status] || 'neutral'))

const statusCardTone = computed(() => ({
  IDLE: 'default',
  RUNNING: 'warning',
  SUCCEEDED: 'success',
  PARTIAL: 'warning',
  FAILED: 'danger',
}[status.status] || 'default'))

const chunkCardTone = computed(() => {
  if (status.status === 'FAILED') return 'danger'
  if (status.failedCount > 0) return 'warning'
  if (status.indexedCount > 0) return 'success'
  return 'default'
})

const chunkCardHint = computed(() => {
  if (status.status === 'FAILED') return '最近一次任务失败'
  if (status.failedCount > 0) return `写入失败 ${status.failedCount} 条`
  if (status.indexedCount > 0) return '已全部完成向量写入'
  return '尚未写入向量分片'
})

const shortLastUpdated = computed(() => {
  const value = status.lastCompletedAt || status.lastStartedAt
  if (!value) return '—'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return String(value)
  const pad = (n) => String(n).padStart(2, '0')
  return `${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}`
})

const lastRunSummary = computed(() => {
  if (!status.lastStartedAt && !status.lastCompletedAt && status.status === 'IDLE') return '尚未运行'
  const subj = subjectLabel(status.lastSubject)
  const mode = status.lastRebuild ? '重建索引' : '增量索引'
  return `${subj} · ${mode}`
})

function defaultStatus() {
  return {
    enabled: false,
    collection: '',
    docCollection: '',
    status: 'IDLE',
    running: false,
    lastSubject: null,
    lastRebuild: false,
    sourceCount: 0,
    indexedCount: 0,
    failedCount: 0,
    processedCount: 0,
    skippedCount: 0,
    deletedCount: 0,
    durationMs: 0,
    firstFailure: null,
    lastStartedAt: null,
    lastCompletedAt: null,
    milvusConnected: false,
    milvusMessage: '',
    questionStats: null,
    documentStats: null,
    embeddingInfo: null,
    vectorStoreProvider: 'qdrant',
  }
}

function selectTab(key) {
  activeTab.value = key
  visitedTabs[key] = true
}

function handleTabKeydown(event, idx) {
  let nextIdx = null
  if (event.key === 'ArrowRight') nextIdx = (idx + 1) % TABS.length
  else if (event.key === 'ArrowLeft') nextIdx = (idx - 1 + TABS.length) % TABS.length
  else if (event.key === 'Home') nextIdx = 0
  else if (event.key === 'End') nextIdx = TABS.length - 1
  if (nextIdx === null) return
  event.preventDefault()
  selectTab(TABS[nextIdx].key)
  const el = typeof document !== 'undefined' ? document.getElementById(TABS[nextIdx].id) : null
  el?.focus?.()
}

function goToModelSettings() {
  const router = instance?.appContext?.config?.globalProperties?.$router
  router?.push?.('/app/agent-model-settings')
}

function isPageVisible() {
  return typeof document === 'undefined' || document.visibilityState === 'visible'
}

function stopPolling() {
  if (pollTimer !== null) {
    window.clearInterval(pollTimer)
    pollTimer = null
  }
}

function syncPolling() {
  const shouldPoll = !disposed && isActive && isRunning.value && isPageVisible()
  if (!shouldPoll) {
    stopPolling()
    return
  }
  if (pollTimer === null) {
    pollTimer = window.setInterval(() => {
      void refreshStatus({ background: true })
    }, POLL_INTERVAL_MS)
  }
}

function handleVisibilityChange() {
  if (disposed || !isActive) return
  if (isPageVisible() && isRunning.value) {
    syncPolling()
    void refreshStatus({ background: true })
  } else {
    stopPolling()
  }
}

async function refreshStatus({ background = false, preserveError = false } = {}) {
  const seq = ++latestStatusSeq
  if (background && hasLoadedOnceRef.value) {
    refreshing.value = true
  } else {
    statusLoading.value = true
    if (!preserveError) loadError.value = ''
  }

  try {
    const data = await ragStatus()
    if (disposed || seq !== latestStatusSeq) return
    if (data && typeof data === 'object') {
      Object.assign(status, defaultStatus(), data)
    }
    hasLoadedOnceRef.value = true
    if (!preserveError) {
      loadError.value = ''
    }
  } catch (err) {
    if (disposed || seq !== latestStatusSeq) return
    const msg = err?.message || '获取知识库状态失败，请稍后重试'
    loadError.value = msg
    if (!background && !isHandledApiError(err)) {
      ElMessage.error(msg)
    }
  } finally {
    if (!disposed && seq === latestStatusSeq) {
      statusLoading.value = false
      refreshing.value = false
      syncPolling()
    }
  }
}

function handleManualRefresh() {
  void refreshStatus({ background: hasLoadedOnceRef.value && !loadError.value })
}

function openIncrementalConfirm() {
  if (busy.value || !status.enabled) return
  incrementalConfirmOpen.value = true
}

function handleIncrementalOpenChange(nextOpen) {
  if (indexing.value && !nextOpen) return
  incrementalConfirmOpen.value = nextOpen
}

async function confirmIncremental() {
  await runIndex(false)
}

function openRebuildConfirm() {
  if (busy.value || !status.enabled) return
  rebuildConfirmOpen.value = true
}

function handleRebuildOpenChange(nextOpen) {
  if (rebuilding.value && !nextOpen) return
  rebuildConfirmOpen.value = nextOpen
}

async function confirmRebuild() {
  await runIndex(true)
}

async function triggerQuickSyncAll() {
  subject.value = null
  await runIndex(false)
}

async function runIndex(rebuild) {
  if (busy.value || !status.enabled) return
  indexing.value = !rebuild
  rebuilding.value = rebuild
  loadError.value = ''
  let indexFailed = false
  try {
    const payload = { subject: subject.value, rebuild }
    if (typeof ragIndexAsync === 'function') {
      const snapshot = await ragIndexAsync(payload)
      if (disposed) return
      if (snapshot && typeof snapshot === 'object') {
        Object.assign(status, defaultStatus(), snapshot)
      }
      if (snapshot?.running || snapshot?.status === 'RUNNING') {
        ElMessage.success('已启动异步索引任务，正在后台更新进度')
        syncPolling()
      } else {
        ElMessage.success(`索引完成：${snapshot?.indexedCount ?? 0}/${snapshot?.sourceCount ?? 0}`)
      }
    } else {
      const result = await ragIndex(payload)
      if (disposed) return
      ElMessage.success(`索引完成：${result?.indexedCount ?? 0}/${result?.sourceCount ?? 0}`)
    }
  } catch (err) {
    if (disposed) return
    indexFailed = true
    const msg = err?.message || (rebuild ? '重建索引失败，请稍后重试' : '增量索引失败，请稍后重试')
    loadError.value = msg
    if (!isHandledApiError(err)) {
      ElMessage.error(msg)
    }
  } finally {
    if (!disposed) {
      indexing.value = false
      rebuilding.value = false
      if (rebuild) {
        rebuildConfirmOpen.value = false
      } else {
        incrementalConfirmOpen.value = false
      }
      if (!isRunning.value) {
        await refreshStatus({ background: true, preserveError: indexFailed })
      }
    }
  }
}

function subjectLabel(value) {
  if (value === 1) return '科目一'
  if (value === 4) return '科目四'
  return '全部科目'
}

function formatDate(value) {
  if (!value) return '—'
  const date = new Date(value)
  return Number.isNaN(date.getTime()) ? String(value) : date.toLocaleString('zh-CN', { hour12: false })
}

onMounted(() => {
  disposed = false
  isActive = true
  if (typeof document !== 'undefined') {
    document.addEventListener('visibilitychange', handleVisibilityChange)
  }
  void refreshStatus({ background: false })
})

onActivated(() => {
  isActive = true
  if (!disposed && hasLoadedOnceRef.value) {
    syncPolling()
    void refreshStatus({ background: true })
  }
})

onDeactivated(() => {
  isActive = false
  incrementalConfirmOpen.value = false
  rebuildConfirmOpen.value = false
  stopPolling()
})

onBeforeUnmount(() => {
  disposed = true
  isActive = false
  latestStatusSeq += 1
  stopPolling()
  if (typeof document !== 'undefined') {
    document.removeEventListener('visibilitychange', handleVisibilityChange)
  }
})

defineExpose({
  refreshStatus,
  runIndex,
  selectTab,
  activeTab,
  status,
  loadError,
  incrementalConfirmOpen,
  rebuildConfirmOpen,
})
</script>

<style scoped>
.kb-tablist {
  display: flex;
  flex-wrap: nowrap;
  align-items: center;
  gap: 4px;
  overflow-x: auto;
  border-bottom: 1px solid var(--ws-border);
  scrollbar-width: none;
}

.kb-tablist::-webkit-scrollbar {
  display: none;
}

.kb-tab {
  position: relative;
  flex: none;
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 10px 14px;
  background: transparent;
  border: 0;
  color: var(--ws-ink-secondary);
  font-size: 13.5px;
  font-weight: 500;
  cursor: pointer;
  white-space: nowrap;
}

.kb-tab:hover {
  color: var(--ws-ink);
}

.kb-tab[aria-selected='true'] {
  color: var(--ws-ink);
}

.kb-tab[aria-selected='true']::after {
  content: '';
  position: absolute;
  inset: auto 0 0;
  border-block-end: 2.5px solid currentColor;
}

.kb-tab-count {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 18px;
  height: 18px;
  padding: 0 5px;
  border-radius: 999px;
  background: var(--ws-surface-muted);
  color: var(--ws-ink-secondary);
  font-size: 11px;
}
</style>

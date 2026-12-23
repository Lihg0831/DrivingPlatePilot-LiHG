<template>
  <div class="space-y-4">
    <div
      v-if="!ragEnabled || !milvusConnected"
      data-testid="kb-doc-offline-hint"
      class="flex items-start gap-2.5 rounded-xl border border-amber-200 bg-amber-50/90 px-4 py-3 text-xs text-amber-900 dark:border-amber-800/80 dark:bg-amber-950/50 dark:text-amber-200"
    >
      <Info class="mt-0.5 size-4 shrink-0" aria-hidden="true" />
      <span>
        {{ !ragEnabled ? 'RAG 当前未启用' : 'Milvus 向量库暂未连接' }}：上传文档仍会完成解析、分块并保存至数据库，可随时预览切片；待环境就绪后点击「重建索引」即可同步向量。
      </span>
    </div>

    <WsFilterBar>
      <div class="flex flex-wrap items-center gap-2">
        <form class="flex items-center gap-1.5" @submit.prevent="searchDocs">
          <div class="relative w-44 sm:w-56">
            <Search
              class="pointer-events-none absolute top-1/2 left-2.5 size-3.5 -translate-y-1/2 text-muted-foreground"
              aria-hidden="true"
            />
            <Input
              v-model="query.keyword"
              data-testid="kb-doc-keyword-input"
              aria-label="按文档标题或文件名搜索"
              placeholder="搜索文档标题或文件名..."
              class="h-8 pl-8"
            />
          </div>
          <Button type="submit" size="sm" variant="outline" :disabled="loading">
            查询
          </Button>
        </form>

        <select
          v-model="query.category"
          aria-label="按分类筛选"
          data-testid="kb-doc-filter-category"
          class="h-8 rounded-md border border-input bg-background px-2.5 text-xs text-foreground"
          @change="searchDocs"
        >
          <option value="">全部分类</option>
          <option v-for="opt in CATEGORY_OPTIONS" :key="opt.value" :value="opt.value">
            {{ opt.label }}
          </option>
        </select>

        <select
          v-model="query.subject"
          aria-label="按适用科目筛选"
          data-testid="kb-doc-filter-subject"
          class="h-8 rounded-md border border-input bg-background px-2.5 text-xs text-foreground"
          @change="searchDocs"
        >
          <option value="">全部科目</option>
          <option value="0">通用</option>
          <option value="1">科目一</option>
          <option value="4">科目四</option>
        </select>

        <select
          v-model="query.status"
          aria-label="按索引状态筛选"
          data-testid="kb-doc-filter-status"
          class="h-8 rounded-md border border-input bg-background px-2.5 text-xs text-foreground"
          @change="searchDocs"
        >
          <option value="">全部状态</option>
          <option value="INDEXED">已索引</option>
          <option value="INDEXING">索引中</option>
          <option value="UPLOADED">待索引</option>
          <option value="FAILED">失败</option>
        </select>
      </div>

      <template #actions>
        <div class="flex flex-wrap items-center gap-2">
          <Button
            type="button"
            variant="outline"
            size="sm"
            :disabled="loading"
            data-testid="kb-doc-refresh-btn"
            @click="loadDocs({ background: false })"
          >
            <RefreshCw class="size-3.5" :class="{ 'animate-spin': loading }" aria-hidden="true" />
            <span>刷新</span>
          </Button>
          <Button
            type="button"
            size="sm"
            data-testid="kb-doc-upload-btn"
            @click="openUploadDialog"
          >
            <Upload class="size-3.5" aria-hidden="true" />
            <span>上传文档</span>
          </Button>
        </div>
      </template>
    </WsFilterBar>

    <WsErrorBanner
      v-if="loadError"
      :message="loadError"
      :loading="loading"
      test-id="kb-doc-error-banner"
      retry-test-id="kb-doc-retry-btn"
      @retry="loadDocs({ background: false })"
    />

    <WsDataTable
      data-testid="kb-doc-table"
      aria-label="通用知识文档列表"
      min-width="860px"
      :loading="loading"
      :empty="!loading && records.length === 0"
      empty-title="暂无知识文档"
      empty-description="支持上传 PDF、DOCX、Markdown、TXT 驾考资料与政策手册，自动分块并向量化。"
    >
      <template #header>
        <TableRow>
          <TableHead class="min-w-56">文档标题 / 文件</TableHead>
          <TableHead class="w-28">分类 / 科目</TableHead>
          <TableHead class="w-28">切片覆盖</TableHead>
          <TableHead class="w-36">索引状态</TableHead>
          <TableHead class="w-24">参与检索</TableHead>
          <TableHead class="w-48 text-right">操作</TableHead>
        </TableRow>
      </template>

      <TableRow v-for="row in records" :key="row.id">
        <TableCell>
          <div class="space-y-0.5 min-w-0">
            <div class="flex items-center gap-1.5">
              <span class="font-medium text-foreground truncate max-w-xs" :title="row.title">
                {{ row.title }}
              </span>
              <Badge variant="outline" class="font-mono text-[10.5px] uppercase shrink-0">
                {{ row.fileType }}
              </Badge>
            </div>
            <div class="text-xs text-muted-foreground flex items-center gap-2">
              <span class="truncate max-w-xs" :title="row.fileName">{{ row.fileName }}</span>
              <span class="tabular-nums shrink-0">{{ formatBytes(row.fileSize) }}</span>
            </div>
          </div>
        </TableCell>

        <TableCell>
          <div class="flex flex-col gap-1 items-start">
            <Badge variant="secondary" class="font-normal text-[11px]">
              {{ categoryLabel(row.category) }}
            </Badge>
            <span class="text-xs text-muted-foreground">{{ subjectLabel(row.subject) }}</span>
          </div>
        </TableCell>

        <TableCell class="tabular-nums text-xs">
          <div class="font-medium text-foreground">
            {{ row.indexedChunkCount ?? 0 }} / {{ row.chunkCount ?? 0 }}
          </div>
          <div class="text-[11px] text-muted-foreground">
            {{ row.chunkSize || 500 }}字 · 重叠{{ row.chunkOverlap ?? 80 }}
          </div>
        </TableCell>

        <TableCell>
          <div class="space-y-1">
            <WsStatusBadge
              :value="row.status"
              :label="docStatusLabel(row.status)"
              :tone="docStatusTone(row.status)"
            />
            <p
              v-if="row.lastError"
              class="text-[11px] text-red-600 dark:text-red-400 break-words max-w-44"
              :title="row.lastError"
            >
              {{ row.lastError }}
            </p>
          </div>
        </TableCell>

        <TableCell>
          <button
            type="button"
            role="switch"
            :aria-checked="Boolean(row.enabled)"
            :aria-label="`切换 ${row.title} 检索启用状态`"
            :disabled="togglingId === row.id"
            :data-testid="`kb-doc-toggle-${row.id}`"
            class="inline-flex h-5 w-9 shrink-0 items-center rounded-full border transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ring disabled:opacity-50"
            :class="row.enabled ? 'border-emerald-600 bg-emerald-600' : 'border-input bg-muted'"
            @click="handleToggleEnabled(row)"
          >
            <span
              class="pointer-events-none block size-3.5 rounded-full bg-white shadow-xs transition-transform"
              :class="row.enabled ? 'translate-x-4' : 'translate-x-0.5'"
            />
          </button>
        </TableCell>

        <TableCell class="text-right">
          <div class="inline-flex items-center justify-end gap-1">
            <Button
              type="button"
              variant="ghost"
              size="sm"
              class="h-7 px-2 text-xs"
              :data-testid="`kb-doc-chunks-btn-${row.id}`"
              @click="openChunksDialog(row)"
            >
              预览切片
            </Button>
            <Button
              type="button"
              variant="ghost"
              size="sm"
              class="h-7 px-2 text-xs"
              :disabled="reindexingId === row.id || row.status === 'INDEXING'"
              :data-testid="`kb-doc-reindex-btn-${row.id}`"
              @click="handleReindex(row)"
            >
              重建索引
            </Button>
            <Button
              type="button"
              variant="ghost"
              size="sm"
              class="h-7 px-2 text-xs text-destructive hover:bg-destructive/10 hover:text-destructive"
              :disabled="deletingId === row.id"
              :data-testid="`kb-doc-delete-btn-${row.id}`"
              @click="openDeleteConfirm(row)"
            >
              删除
            </Button>
          </div>
        </TableCell>
      </TableRow>

      <template #footer>
        <WsPagination
          v-model:current="query.current"
          :size="query.size"
          :total="total"
          :disabled="loading"
          @change="loadDocs({ background: false })"
        />
      </template>
    </WsDataTable>

    <Dialog v-model:open="uploadDialogOpen">
      <DialogContent
        data-testid="kb-doc-upload-dialog"
        class="max-w-[92vw] sm:max-w-lg max-h-[90vh] overflow-y-auto"
      >
        <DialogHeader>
          <DialogTitle>上传通用知识文档</DialogTitle>
          <DialogDescription>
            支持文本型 PDF、DOCX、Markdown、TXT（单文件 ≤ 10MB）。解析后的分块将存入数据库并同步至向量集合
            <code class="font-mono text-[11px]">{{ docCollection || 'ydt_driving_documents' }}</code>。
          </DialogDescription>
        </DialogHeader>

        <form class="space-y-4" @submit.prevent="submitUpload">
          <div class="space-y-1.5">
            <Label for="kb-doc-file">选择文件 <span class="text-destructive">*</span></Label>
            <input
              id="kb-doc-file"
              type="file"
              accept=".pdf,.docx,.md,.txt"
              data-testid="kb-doc-file-input"
              class="block w-full rounded-md border border-input bg-background px-3 py-2 text-xs text-foreground file:mr-3 file:rounded file:border-0 file:bg-primary/10 file:px-2.5 file:py-1 file:text-xs file:font-medium file:text-primary"
              @change="handleFileChange"
            />
            <p v-if="uploadForm.file" class="text-xs text-muted-foreground">
              已选择：{{ uploadForm.file.name }}（{{ formatBytes(uploadForm.file.size) }}）
            </p>
          </div>

          <div class="space-y-1.5">
            <Label for="kb-doc-title">文档标题</Label>
            <Input
              id="kb-doc-title"
              v-model="uploadForm.title"
              data-testid="kb-doc-title-input"
              placeholder="默认取文件名，可自定义更清晰标题"
            />
          </div>

          <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <div class="space-y-1.5">
              <Label for="kb-doc-category">文档分类</Label>
              <select
                id="kb-doc-category"
                v-model="uploadForm.category"
                data-testid="kb-doc-category-select"
                class="h-9 w-full rounded-md border border-input bg-background px-3 text-xs text-foreground"
              >
                <option v-for="opt in CATEGORY_OPTIONS" :key="opt.value" :value="opt.value">
                  {{ opt.label }}
                </option>
              </select>
            </div>

            <div class="space-y-1.5">
              <Label for="kb-doc-subject">适用科目</Label>
              <select
                id="kb-doc-subject"
                v-model.number="uploadForm.subject"
                data-testid="kb-doc-subject-select"
                class="h-9 w-full rounded-md border border-input bg-background px-3 text-xs text-foreground"
              >
                <option :value="0">通用（全科目）</option>
                <option :value="1">科目一</option>
                <option :value="4">科目四</option>
              </select>
            </div>

            <div class="space-y-1.5">
              <Label for="kb-doc-chunk-size">单块上限（字符）</Label>
              <Input
                id="kb-doc-chunk-size"
                v-model.number="uploadForm.chunkSize"
                type="number"
                min="100"
                max="2000"
                data-testid="kb-doc-chunk-size-input"
              />
            </div>

            <div class="space-y-1.5">
              <Label for="kb-doc-chunk-overlap">滑窗重叠（字符）</Label>
              <Input
                id="kb-doc-chunk-overlap"
                v-model.number="uploadForm.chunkOverlap"
                type="number"
                min="0"
                max="400"
                data-testid="kb-doc-chunk-overlap-input"
              />
            </div>
          </div>

          <label class="flex items-center gap-2 text-xs text-foreground cursor-pointer">
            <input
              v-model="uploadForm.autoIndex"
              type="checkbox"
              data-testid="kb-doc-auto-index-checkbox"
              class="size-3.5 rounded border-input"
            />
            <span>解析入库后立即异步向量化写入 Milvus</span>
          </label>

          <DialogFooter>
            <Button type="button" variant="outline" :disabled="uploading" @click="uploadDialogOpen = false">
              取消
            </Button>
            <Button
              type="submit"
              :disabled="uploading || !uploadForm.file"
              data-testid="kb-doc-upload-submit"
            >
              <Loader2 v-if="uploading" class="size-3.5 animate-spin" aria-hidden="true" />
              <span>{{ uploading ? '上传解析中...' : '确认上传' }}</span>
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>

    <Dialog v-model:open="chunksDialogOpen">
      <DialogContent
        data-testid="kb-doc-chunks-dialog"
        class="max-w-[94vw] sm:max-w-3xl max-h-[88vh] flex flex-col"
      >
        <DialogHeader>
          <DialogTitle>切片预览 — {{ activeChunkDoc?.title || '' }}</DialogTitle>
          <DialogDescription>
            共 {{ chunksTotal }} 个分块（已向量化 {{ activeChunkDoc?.indexedChunkCount ?? 0 }} / {{ activeChunkDoc?.chunkCount ?? 0 }}）
          </DialogDescription>
        </DialogHeader>

        <div class="flex-1 overflow-y-auto space-y-3 pr-1">
          <div v-if="chunksLoading" class="py-8 text-center text-xs text-muted-foreground">
            正在加载切片内容...
          </div>
          <div v-else-if="chunks.length === 0" class="py-8 text-center text-xs text-muted-foreground">
            暂无可预览切片
          </div>
          <article
            v-for="chunk in chunks"
            :key="chunk.id || chunk.chunkIndex"
            class="rounded-lg border border-[var(--ws-border)] bg-[var(--ws-surface-muted)]/40 p-3.5 space-y-2"
          >
            <div class="flex flex-wrap items-center justify-between gap-2 text-xs">
              <div class="flex flex-wrap items-center gap-1.5">
                <Badge variant="outline" class="font-mono text-[11px]">
                  #{{ (chunk.chunkIndex ?? 0) + 1 }}
                </Badge>
                <Badge v-if="chunk.heading" variant="secondary" class="font-normal">
                  {{ chunk.heading }}
                </Badge>
                <span class="text-muted-foreground tabular-nums">{{ chunk.charCount ?? 0 }} 字</span>
              </div>
              <WsStatusBadge
                :value="chunk.indexed ? 'INDEXED' : 'PENDING'"
                :label="chunk.indexed ? '已向量化' : '未向量化'"
                :tone="chunk.indexed ? 'success' : 'neutral'"
              />
            </div>
            <p class="whitespace-pre-wrap text-xs leading-relaxed text-foreground break-words">
              {{ chunk.content }}
            </p>
          </article>
        </div>

        <div v-if="chunksTotal > chunksSize" class="pt-3 border-t border-[var(--ws-border)]">
          <WsPagination
            v-model:current="chunksPage"
            :size="chunksSize"
            :total="chunksTotal"
            :disabled="chunksLoading"
            @change="loadChunks"
          />
        </div>
      </DialogContent>
    </Dialog>

    <WsConfirmDialog
      :open="deleteConfirmOpen"
      title="确认删除文档"
      :description="`将删除文档「${pendingDeleteDoc?.title || ''}」的全部切片并同步清理其 Milvus 向量，操作不可恢复，是否继续？`"
      confirm-text="确认删除"
      cancel-text="取消"
      variant="destructive"
      :loading="Boolean(deletingId)"
      @update:open="(v) => { if (!deletingId) deleteConfirmOpen = v }"
      @confirm="confirmDelete"
    />
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Info, Loader2, RefreshCw, Search, Upload } from 'lucide-vue-next'
import {
  ragDocumentChunks,
  ragDocumentDelete,
  ragDocumentReindex,
  ragDocumentsPage,
  ragDocumentToggleEnabled,
  ragDocumentUpload,
} from '@/api/ai'
import { isHandledApiError } from '@/api/request'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { TableCell, TableHead, TableRow } from '@/components/ui/table'
import {
  WsConfirmDialog,
  WsDataTable,
  WsErrorBanner,
  WsFilterBar,
  WsPagination,
  WsStatusBadge,
} from '@/components/workspace'

defineProps({
  ragEnabled: { type: Boolean, default: false },
  milvusConnected: { type: Boolean, default: false },
  docCollection: { type: String, default: '' },
})

const emit = defineEmits(['changed'])

const CATEGORY_OPTIONS = [
  { value: 'GENERAL', label: '通用资料' },
  { value: 'REGULATION', label: '法规条例' },
  { value: 'EXAM_GUIDE', label: '考规指南' },
  { value: 'POLICY', label: '平台政策' },
  { value: 'FAQ', label: '常见问题' },
]

const CATEGORY_LABELS = Object.fromEntries(CATEGORY_OPTIONS.map((c) => [c.value, c.label]))
const MAX_FILE_BYTES = 10 * 1024 * 1024

const query = reactive({
  current: 1,
  size: 10,
  keyword: '',
  category: '',
  subject: '',
  status: '',
})

const loading = ref(false)
const loadError = ref('')
const records = ref([])
const total = ref(0)

const uploadDialogOpen = ref(false)
const uploading = ref(false)
const uploadForm = reactive({
  file: null,
  title: '',
  category: 'GENERAL',
  subject: 0,
  chunkSize: 500,
  chunkOverlap: 80,
  autoIndex: true,
})

const chunksDialogOpen = ref(false)
const chunksLoading = ref(false)
const activeChunkDoc = ref(null)
const chunks = ref([])
const chunksPage = ref(1)
const chunksSize = 20
const chunksTotal = ref(0)

const togglingId = ref(null)
const reindexingId = ref(null)
const deletingId = ref(null)
const deleteConfirmOpen = ref(false)
const pendingDeleteDoc = ref(null)

let pollTimer = null
let disposed = false

const hasIndexingDocs = computed(() => records.value.some((r) => r.status === 'INDEXING'))

function stopPolling() {
  if (pollTimer !== null) {
    window.clearInterval(pollTimer)
    pollTimer = null
  }
}

function syncPolling() {
  const visible = typeof document === 'undefined' || document.visibilityState === 'visible'
  if (!disposed && visible && hasIndexingDocs.value) {
    if (pollTimer === null) {
      pollTimer = window.setInterval(() => {
        void loadDocs({ background: true })
      }, 5000)
    }
  } else {
    stopPolling()
  }
}

async function loadDocs({ background = false } = {}) {
  if (!background) {
    loading.value = true
    loadError.value = ''
  }
  try {
    const params = { current: query.current, size: query.size }
    const kw = String(query.keyword || '').trim()
    if (kw) params.keyword = kw
    if (query.category) params.category = query.category
    if (query.subject !== '') params.subject = Number(query.subject)
    if (query.status) params.status = query.status

    const page = await ragDocumentsPage(params)
    if (disposed) return
    records.value = Array.isArray(page?.records) ? page.records : []
    total.value = Number(page?.total || 0)
    loadError.value = ''
  } catch (err) {
    if (disposed) return
    if (!background) {
      loadError.value = err?.message || '加载知识文档列表失败'
    }
  } finally {
    if (!disposed) {
      loading.value = false
      syncPolling()
    }
  }
}

function searchDocs() {
  query.current = 1
  void loadDocs({ background: false })
}

function openUploadDialog() {
  uploadForm.file = null
  uploadForm.title = ''
  uploadForm.category = 'GENERAL'
  uploadForm.subject = 0
  uploadForm.chunkSize = 500
  uploadForm.chunkOverlap = 80
  uploadForm.autoIndex = true
  uploadDialogOpen.value = true
}

function handleFileChange(event) {
  const file = event?.target?.files?.[0] || null
  if (!file) {
    uploadForm.file = null
    return
  }
  if (file.size > MAX_FILE_BYTES) {
    ElMessage.error('单文件大小不能超过 10MB')
    uploadForm.file = null
    return
  }
  uploadForm.file = file
  if (!uploadForm.title.trim()) {
    uploadForm.title = file.name.replace(/\.[^.]+$/, '')
  }
}

async function submitUpload() {
  if (!uploadForm.file || uploading.value) return
  uploading.value = true
  try {
    const fd = new FormData()
    fd.append('file', uploadForm.file)
    if (uploadForm.title.trim()) fd.append('title', uploadForm.title.trim())
    fd.append('category', uploadForm.category)
    fd.append('subject', String(uploadForm.subject))
    fd.append('chunkSize', String(uploadForm.chunkSize || 500))
    fd.append('chunkOverlap', String(uploadForm.chunkOverlap ?? 80))
    fd.append('autoIndex', String(Boolean(uploadForm.autoIndex)))

    await ragDocumentUpload(fd)
    if (disposed) return
    ElMessage.success('文档上传并分块成功')
    uploadDialogOpen.value = false
    emit('changed')
    await loadDocs({ background: false })
  } catch (err) {
    if (!disposed && !isHandledApiError(err)) {
      ElMessage.error(err?.message || '上传文档失败')
    }
  } finally {
    if (!disposed) uploading.value = false
  }
}

async function handleToggleEnabled(row) {
  if (togglingId.value != null) return
  togglingId.value = row.id
  const nextEnabled = !row.enabled
  try {
    await ragDocumentToggleEnabled(row.id, nextEnabled)
    if (disposed) return
    ElMessage.success(nextEnabled ? '已启用并触发同步' : '已停用并清理对应向量')
    emit('changed')
    await loadDocs({ background: true })
  } catch (err) {
    if (!disposed && !isHandledApiError(err)) {
      ElMessage.error(err?.message || '更新启用状态失败')
    }
  } finally {
    if (!disposed) togglingId.value = null
  }
}

async function openChunksDialog(row) {
  activeChunkDoc.value = row
  chunksPage.value = 1
  chunks.value = []
  chunksTotal.value = 0
  chunksDialogOpen.value = true
  await loadChunks()
}

async function loadChunks() {
  if (!activeChunkDoc.value) return
  chunksLoading.value = true
  try {
    const page = await ragDocumentChunks(activeChunkDoc.value.id, {
      current: chunksPage.value,
      size: chunksSize,
    })
    if (disposed) return
    chunks.value = Array.isArray(page?.records) ? page.records : []
    chunksTotal.value = Number(page?.total || 0)
  } catch (err) {
    if (!disposed && !isHandledApiError(err)) {
      ElMessage.error(err?.message || '加载切片列表失败')
    }
  } finally {
    if (!disposed) chunksLoading.value = false
  }
}

async function handleReindex(row) {
  if (reindexingId.value != null) return
  reindexingId.value = row.id
  try {
    await ragDocumentReindex(row.id)
    if (disposed) return
    ElMessage.success('已触发文档重建索引')
    emit('changed')
    await loadDocs({ background: true })
  } catch (err) {
    if (!disposed && !isHandledApiError(err)) {
      ElMessage.error(err?.message || '触发文档重建失败')
    }
  } finally {
    if (!disposed) reindexingId.value = null
  }
}

function openDeleteConfirm(row) {
  pendingDeleteDoc.value = row
  deleteConfirmOpen.value = true
}

async function confirmDelete() {
  const row = pendingDeleteDoc.value
  if (!row || deletingId.value != null) return
  deletingId.value = row.id
  try {
    await ragDocumentDelete(row.id)
    if (disposed) return
    ElMessage.success('文档及相关向量已删除')
    deleteConfirmOpen.value = false
    pendingDeleteDoc.value = null
    emit('changed')
    await loadDocs({ background: false })
  } catch (err) {
    if (!disposed && !isHandledApiError(err)) {
      ElMessage.error(err?.message || '删除文档失败')
    }
  } finally {
    if (!disposed) deletingId.value = null
  }
}

function categoryLabel(value) {
  return CATEGORY_LABELS[value] || value || '通用资料'
}

function subjectLabel(value) {
  if (value === 1) return '科目一'
  if (value === 4) return '科目四'
  return '通用'
}

function docStatusLabel(value) {
  return {
    UPLOADED: '待索引',
    INDEXING: '索引中',
    INDEXED: '已索引',
    FAILED: '失败',
  }[value] || value || '未知'
}

function docStatusTone(value) {
  return {
    UPLOADED: 'neutral',
    INDEXING: 'warning',
    INDEXED: 'success',
    FAILED: 'danger',
  }[value] || 'neutral'
}

function formatBytes(bytes) {
  const num = Number(bytes || 0)
  if (num < 1024) return `${num} B`
  if (num < 1024 * 1024) return `${(num / 1024).toFixed(1)} KB`
  return `${(num / (1024 * 1024)).toFixed(2)} MB`
}

onMounted(() => {
  disposed = false
  void loadDocs({ background: false })
})

onBeforeUnmount(() => {
  disposed = true
  stopPolling()
})

defineExpose({ loadDocs })
</script>

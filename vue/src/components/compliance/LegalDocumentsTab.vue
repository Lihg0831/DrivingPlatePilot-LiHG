<template>
  <div data-testid="legal-documents-tab" class="space-y-4">
    <div class="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-border bg-card p-4">
      <div>
        <h3 class="text-sm font-semibold text-foreground">PIPL 合规协议版本发布与管理</h3>
        <p class="mt-0.5 text-xs text-muted-foreground">
          发布新版《隐私政策》《用户服务协议》或《第三方数据共享清单》。标记为「重大变更」后，已登录用户执行受保护写操作时将触发明示重签门禁。
        </p>
      </div>
      <Button
        type="button"
        size="sm"
        data-testid="legal-open-publish-btn"
        @click="publishOpen = true"
      >
        发布新版本协议
      </Button>
    </div>

    <WsErrorBanner
      v-if="loadError"
      :message="loadError"
      :loading="loading"
      test-id="legal-docs-error"
      retry-test-id="legal-docs-retry"
      @retry="loadDocuments"
    />

    <WsDataTable
      data-testid="legal-docs-table"
      aria-label="合规协议版本历史"
      min-width="760px"
      :loading="loading"
      :empty="!loading && documents.length === 0"
      empty-title="暂未在数据库中发布自定义协议"
      empty-description="当前门户与弹窗自动使用内置标准中文合规文案兜底；点击「发布新版本协议」可正式入库并启用强版本门禁。"
    >
      <template #header>
        <TableRow>
          <TableHead class="w-36">协议类型</TableHead>
          <TableHead class="w-24">版本号</TableHead>
          <TableHead class="min-w-48">协议标题</TableHead>
          <TableHead class="w-24">变更级别</TableHead>
          <TableHead class="w-24">生效状态</TableHead>
          <TableHead class="w-40">生效时间</TableHead>
        </TableRow>
      </template>

      <TableRow v-for="doc in documents" :key="`${doc.id || 'fb'}:${doc.docType}:${doc.version}`">
        <TableCell class="text-xs font-medium">{{ docTypeLabel(doc.docType) }}</TableCell>
        <TableCell class="font-mono text-xs">{{ doc.version }}</TableCell>
        <TableCell class="text-xs">{{ doc.title }}</TableCell>
        <TableCell class="text-xs">
          <span
            class="inline-flex rounded-md border px-2 py-0.5 text-[11px] font-medium"
            :class="doc.isMajor
              ? 'border-amber-200 bg-amber-50 text-amber-800'
              : 'border-slate-200 bg-slate-50 text-slate-600'"
          >
            {{ doc.isMajor ? '重大变更' : '一般修订' }}
          </span>
        </TableCell>
        <TableCell class="text-xs">
          <span
            class="inline-flex rounded-md border px-2 py-0.5 text-[11px] font-medium"
            :class="doc.isCurrent
              ? 'border-emerald-200 bg-emerald-50 text-emerald-700'
              : 'border-zinc-200 bg-zinc-50 text-zinc-500'"
          >
            {{ doc.isCurrent ? '当前生效' : '历史归档' }}
          </span>
        </TableCell>
        <TableCell class="text-xs tabular-nums text-muted-foreground">
          {{ doc.effectiveAt || '—' }}
        </TableCell>
      </TableRow>
    </WsDataTable>

    <Dialog v-model:open="publishOpen">
      <DialogContent class="max-w-[94vw] sm:max-w-xl">
        <DialogHeader>
          <DialogTitle>发布合规协议新版本</DialogTitle>
          <DialogDescription>
            发布记录将不可篡改写入操作审计日志（COMPLIANCE / LEGAL_DOC_PUBLISH）。
          </DialogDescription>
        </DialogHeader>

        <div class="space-y-3">
          <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <div class="space-y-1">
              <Label for="legal-pub-type">协议类型</Label>
              <select
                id="legal-pub-type"
                v-model="form.docType"
                data-testid="legal-pub-type"
                class="h-9 w-full rounded-md border border-border bg-background px-2.5 text-xs"
              >
                <option value="PRIVACY_POLICY">隐私政策</option>
                <option value="TERMS_OF_SERVICE">用户服务协议</option>
                <option value="THIRD_PARTY_SHARING">第三方数据共享清单</option>
              </select>
            </div>
            <div class="space-y-1">
              <Label for="legal-pub-ver">版本号</Label>
              <Input
                id="legal-pub-ver"
                v-model="form.version"
                data-testid="legal-pub-version"
                placeholder="例如 v2.0"
              />
            </div>
          </div>

          <div class="space-y-1">
            <Label for="legal-pub-title">协议标题</Label>
            <Input
              id="legal-pub-title"
              v-model="form.title"
              data-testid="legal-pub-title"
              placeholder="例如 驾考直通车隐私政策（2027版）"
            />
          </div>

          <div class="space-y-1">
            <Label for="legal-pub-content">协议正文（Markdown）</Label>
            <Textarea
              id="legal-pub-content"
              v-model="form.contentMd"
              data-testid="legal-pub-content"
              rows="6"
              placeholder="请输入完整协议正文内容…"
            />
          </div>

          <div class="flex flex-wrap items-center gap-4 text-xs">
            <label class="inline-flex items-center gap-1.5 cursor-pointer">
              <input v-model="form.isMajor" data-testid="legal-pub-major" type="checkbox" />
              <span>重大变更（要求用户重新勾选同意）</span>
            </label>
            <label class="inline-flex items-center gap-1.5 cursor-pointer">
              <input v-model="form.isCurrent" data-testid="legal-pub-current" type="checkbox" />
              <span>立即设为当前生效版本</span>
            </label>
          </div>
        </div>

        <DialogFooter>
          <Button type="button" variant="outline" :disabled="submitting" @click="publishOpen = false">
            取消
          </Button>
          <Button
            type="button"
            data-testid="legal-pub-submit"
            :disabled="submitting"
            @click="handlePublish"
          >
            {{ submitting ? '发布中…' : '确认发布' }}
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  </div>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { listAdminLegalDocuments, publishLegalDocument } from '@/api/compliance'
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
import { Textarea } from '@/components/ui/textarea'
import { WsDataTable, WsErrorBanner } from '@/components/workspace'

const DOC_LABELS = {
  PRIVACY_POLICY: '隐私政策',
  TERMS_OF_SERVICE: '用户服务协议',
  THIRD_PARTY_SHARING: '第三方数据共享清单',
}

const loading = ref(false)
const loadError = ref('')
const documents = ref([])
const publishOpen = ref(false)
const submitting = ref(false)

const form = reactive({
  docType: 'PRIVACY_POLICY',
  version: '',
  title: '',
  contentMd: '',
  isMajor: true,
  isCurrent: true,
})

function docTypeLabel(type) {
  return DOC_LABELS[type] || type
}

async function loadDocuments() {
  loading.value = true
  loadError.value = ''
  try {
    const rows = await listAdminLegalDocuments()
    documents.value = Array.isArray(rows) ? rows : []
  } catch (err) {
    loadError.value = err?.message || '协议列表加载失败'
  } finally {
    loading.value = false
  }
}

async function handlePublish() {
  if (submitting.value) return
  if (!form.version.trim() || !form.title.trim() || !form.contentMd.trim()) {
    ElMessage.warning('请填写版本号、协议标题和正文内容')
    return
  }
  submitting.value = true
  try {
    await publishLegalDocument({
      docType: form.docType,
      version: form.version.trim(),
      title: form.title.trim(),
      contentMd: form.contentMd.trim(),
      isMajor: form.isMajor,
      isCurrent: form.isCurrent,
    })
    ElMessage.success('协议新版本已发布')
    publishOpen.value = false
    form.version = ''
    form.title = ''
    form.contentMd = ''
    await loadDocuments()
  } catch (err) {
    ElMessage.error(err?.message || '协议发布失败')
  } finally {
    submitting.value = false
  }
}

onMounted(() => {
  void loadDocuments()
})

defineExpose({ loadDocuments, handlePublish, documents, publishOpen, form })
</script>

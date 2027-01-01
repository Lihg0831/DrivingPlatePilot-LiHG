<template>
  <Dialog :open="open" @update:open="handleOpenChange">
    <DialogContent
      class="agreement-preview-dialog max-w-[95vw] sm:max-w-4xl max-h-[92vh] flex flex-col gap-3 p-5"
      data-testid="agreement-preview-dialog"
    >
      <DialogHeader class="shrink-0">
        <div class="flex flex-wrap items-center gap-2 pr-8">
          <DialogTitle class="text-base font-semibold">
            {{ activeAgreement?.title || '电子培训协议预览' }}
          </DialogTitle>
          <Badge v-if="activeAgreement?.templateVersion" variant="secondary" class="text-[11px]">
            {{ activeAgreement.templateVersion }}
          </Badge>
          <Badge
            v-if="activeAgreement?.status"
            variant="outline"
            class="text-[11px]"
            :class="activeAgreement.status === 'SIGNED'
              ? 'border-emerald-200 bg-emerald-50 text-emerald-700 dark:border-emerald-800 dark:bg-emerald-950/60 dark:text-emerald-300'
              : ''"
          >
            {{ activeAgreement.status === 'SIGNED' ? '已签署存证' : activeAgreement.status }}
          </Badge>
        </div>
        <DialogDescription class="text-xs">
          电子培训协议不可变快照，含双方脱敏信息与 SHA-256 防篡改摘要；支持纯净打印与离线附件下载。
        </DialogDescription>
      </DialogHeader>

      <div
        v-if="activeAgreement"
        class="grid grid-cols-1 sm:grid-cols-3 gap-2 rounded-lg border border-border bg-muted/40 px-3 py-2 text-xs shrink-0"
      >
        <div class="min-w-0 truncate">
          <span class="text-muted-foreground">协议编号：</span>
          <span class="font-mono font-medium text-foreground" data-testid="agreement-no-text">
            {{ activeAgreement.agreementNo || '—' }}
          </span>
        </div>
        <div class="min-w-0 truncate">
          <span class="text-muted-foreground">签署时间：</span>
          <span class="tabular-nums text-foreground">{{ activeAgreement.signedAt || '—' }}</span>
        </div>
        <div class="min-w-0 truncate">
          <span class="text-muted-foreground">SHA-256：</span>
          <span
            class="font-mono text-[11px] text-foreground"
            :title="activeAgreement.contentSha256 || ''"
            data-testid="agreement-sha-text"
          >
            {{ activeAgreement.contentSha256 ? `${activeAgreement.contentSha256.slice(0, 16)}…` : '—' }}
          </span>
        </div>
      </div>

      <div v-if="loading" class="space-y-3 py-6" aria-busy="true">
        <Skeleton class="h-6 w-2/3" />
        <Skeleton class="h-4 w-full" />
        <Skeleton class="h-4 w-5/6" />
        <Skeleton class="h-64 w-full rounded-lg" />
      </div>

      <WsErrorBanner
        v-else-if="loadError"
        :message="loadError"
        :loading="loading"
        test-id="agreement-load-error"
        @retry="loadAgreement"
      />

      <div v-else-if="activeAgreement" class="flex-1 min-h-0 overflow-hidden rounded-lg border border-border bg-white">
        <iframe
          ref="previewFrameRef"
          data-testid="agreement-preview-iframe"
          title="电子培训协议安全预览"
          :srcdoc="activeAgreement.contentHtml || ''"
          sandbox=""
          class="agreement-iframe w-full h-[420px] sm:h-[480px] border-0 bg-white"
        />
      </div>

      <DialogFooter class="shrink-0 gap-2 pt-1 print:hidden">
        <Button
          type="button"
          variant="outline"
          size="sm"
          :disabled="!activeAgreement || downloading"
          data-testid="agreement-download-btn"
          @click="handleDownloadArchive"
        >
          <Loader2 v-if="downloading" class="size-3.5 animate-spin" aria-hidden="true" />
          <Download v-else class="size-3.5" aria-hidden="true" />
          <span>{{ downloading ? '下载中...' : '下载归档副本' }}</span>
        </Button>

        <Button
          type="button"
          variant="outline"
          size="sm"
          :disabled="!activeAgreement"
          data-testid="agreement-print-btn"
          @click="handlePrint"
        >
          <Printer class="size-3.5" aria-hidden="true" />
          <span>打印协议</span>
        </Button>

        <Button type="button" size="sm" @click="handleOpenChange(false)">
          关闭
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>

<script setup>
import { ref, watch } from 'vue'
import { Download, Loader2, Printer } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import { downloadAgreementArchive, fetchAgreementDetail } from '@/api/billing'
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
import { Skeleton } from '@/components/ui/skeleton'
import { WsErrorBanner } from '@/components/workspace'

const props = defineProps({
  open: { type: Boolean, default: false },
  agreement: { type: Object, default: null },
  agreementId: { type: [Number, String], default: null },
})

const emit = defineEmits(['update:open'])

const previewFrameRef = ref(null)
const activeAgreement = ref(null)
const loading = ref(false)
const loadError = ref('')
const downloading = ref(false)

let latestRequestId = 0

function handleOpenChange(val) {
  emit('update:open', Boolean(val))
}

async function loadAgreement() {
  const targetId = props.agreementId || props.agreement?.id
  if (props.agreement?.contentHtml) {
    activeAgreement.value = props.agreement
    loadError.value = ''
    loading.value = false
    return
  }
  if (!targetId) {
    activeAgreement.value = props.agreement || null
    loadError.value = ''
    return
  }
  const reqId = ++latestRequestId
  loading.value = true
  loadError.value = ''
  try {
    const res = await fetchAgreementDetail(targetId)
    if (reqId === latestRequestId) {
      activeAgreement.value = res || null
    }
  } catch (err) {
    if (reqId === latestRequestId) {
      loadError.value = err?.message || '电子培训协议加载失败，请重试'
    }
  } finally {
    if (reqId === latestRequestId) {
      loading.value = false
    }
  }
}

watch(
  [() => props.open, () => props.agreementId, () => props.agreement],
  ([isOpen]) => {
    if (!isOpen) return
    void loadAgreement()
  },
  { immediate: true },
)

function handlePrint() {
  if (!activeAgreement.value) return
  if (typeof window !== 'undefined' && typeof window.print === 'function') {
    window.print()
  }
}

async function handleDownloadArchive() {
  const target = activeAgreement.value
  if (!target?.id || downloading.value) return
  downloading.value = true
  try {
    const raw = await downloadAgreementArchive(target.id)
    const blob = raw instanceof Blob
      ? raw
      : new Blob([typeof raw === 'string' ? raw : (target.contentHtml || '')], {
          type: 'text/html;charset=utf-8',
        })
    const safeNo = String(target.agreementNo || target.id).replace(/[^A-Za-z0-9_-]/g, '')
    const url = URL.createObjectURL(blob)
    const anchor = document.createElement('a')
    anchor.href = url
    anchor.download = `agreement-${safeNo}.html`
    document.body.appendChild(anchor)
    anchor.click()
    anchor.remove()
    window.setTimeout(() => URL.revokeObjectURL(url), 1000)
    ElMessage.success('协议归档副本已开始下载')
  } catch (err) {
    if (!isHandledApiError(err)) {
      ElMessage.error(err?.message || '协议归档下载失败')
    }
  } finally {
    downloading.value = false
  }
}
</script>

<style>
@media print {
  body > *:not([data-slot="dialog-content"]) {
    display: none !important;
  }
  .agreement-preview-dialog {
    position: static !important;
    transform: none !important;
    max-width: 100% !important;
    max-height: none !important;
    border: none !important;
    box-shadow: none !important;
  }
  .agreement-iframe {
    height: auto !important;
    min-height: 760px !important;
  }
}
</style>

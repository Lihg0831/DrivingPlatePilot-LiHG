<template>
  <Dialog :open="open" @update:open="handleOpenChange">
    <DialogContent
      data-testid="consent-prompt-dialog"
      class="max-w-[94vw] sm:max-w-xl max-h-[86vh] flex flex-col overflow-hidden bg-[var(--ws-surface,#ffffff)] text-[var(--ws-ink,#0f172a)] border-[var(--ws-border,#e2e8f0)]"
    >
      <DialogHeader class="shrink-0">
        <DialogTitle class="text-[17px] font-semibold">
          隐私政策与服务协议更新确认
        </DialogTitle>
        <DialogDescription class="text-[13px] text-[var(--ws-ink-secondary,#475569)]">
          依据《中华人民共和国个人信息保护法》（PIPL），请仔细阅读以下协议条款与第三方数据共享说明并明示同意后继续使用相关写操作功能。
        </DialogDescription>
      </DialogHeader>

      <div v-if="loading" class="py-8 text-center text-sm text-[var(--ws-ink-muted,#64748b)]">
        正在加载最新合规协议…
      </div>

      <div v-else class="flex-1 min-h-0 flex flex-col gap-3 overflow-hidden">
        <div v-if="loadError" data-testid="consent-error" class="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-xs text-red-700">
          {{ loadError }}
        </div>

        <div class="flex flex-wrap gap-1.5 border-b border-[var(--ws-border,#e2e8f0)] pb-2">
          <button
            v-for="doc in displayDocuments"
            :key="`${doc.docType}:${doc.version}`"
            type="button"
            :data-testid="`consent-doc-tab-${doc.docType}`"
            class="rounded-lg px-3 py-1.5 text-xs font-medium transition-colors cursor-pointer"
            :class="activeDocType === doc.docType
              ? 'bg-blue-600 text-white'
              : 'bg-slate-100 text-slate-700 hover:bg-slate-200'"
            @click="activeDocType = doc.docType"
          >
            {{ docTypeLabel(doc.docType) }}（{{ doc.version }}）
          </button>
        </div>

        <div
          v-if="activeDoc"
          data-testid="consent-doc-content"
          class="flex-1 min-h-[180px] overflow-y-auto rounded-lg border border-[var(--ws-border,#e2e8f0)] bg-slate-50/70 p-3.5 text-xs leading-6 text-slate-700 whitespace-pre-wrap"
        >
          <div class="mb-2 flex items-center justify-between border-b border-slate-200 pb-1.5">
            <span class="font-semibold text-slate-900">{{ activeDoc.title }}</span>
            <span class="text-[11px] text-slate-500">版本 {{ activeDoc.version }}</span>
          </div>
          {{ activeDoc.contentMd }}
        </div>

        <div class="flex flex-wrap items-center justify-between gap-2 text-xs text-slate-500">
          <div class="flex items-center gap-3">
            <router-link to="/legal/privacy" class="text-blue-600 hover:underline" @click="open = false">
              查看完整《隐私政策》
            </router-link>
            <router-link to="/legal/terms" class="text-blue-600 hover:underline" @click="open = false">
              查看完整《用户服务协议》
            </router-link>
          </div>
        </div>

        <label class="flex items-start gap-2 rounded-lg border border-blue-200 bg-blue-50/60 px-3 py-2.5 text-xs text-slate-800 cursor-pointer select-none">
          <input
            v-model="agreed"
            data-testid="consent-agree-checkbox"
            type="checkbox"
            class="mt-0.5 size-4 rounded border-slate-300"
          />
          <span>
            我已完整阅读并充分理解上述《隐私政策》《用户服务协议》及《第三方数据共享清单》，明示同意平台按约定处理我的个人信息。
          </span>
        </label>
      </div>

      <DialogFooter class="shrink-0 pt-2 gap-2">
        <Button type="button" variant="outline" :disabled="submitting" @click="handleOpenChange(false)">
          暂不处理
        </Button>
        <Button
          type="button"
          data-testid="consent-submit-btn"
          :disabled="loading || submitting || !agreed || displayDocuments.length === 0"
          @click="handleSubmit"
        >
          {{ submitting ? '提交中…' : '同意并继续' }}
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import { getConsentStatus, getCurrentLegalDocuments, submitConsent } from '@/api/compliance'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { useUserStore } from '@/stores/user'

const DOC_TYPE_LABELS = {
  PRIVACY_POLICY: '隐私政策',
  TERMS_OF_SERVICE: '用户服务协议',
  THIRD_PARTY_SHARING: '第三方共享清单',
}

const store = useUserStore()
const open = ref(false)
const loading = ref(false)
const submitting = ref(false)
const agreed = ref(false)
const loadError = ref('')
const pendingDocs = ref([])
const currentDocs = ref([])
const activeDocType = ref('PRIVACY_POLICY')

const displayDocuments = computed(() =>
  pendingDocs.value.length > 0 ? pendingDocs.value : currentDocs.value,
)

const activeDoc = computed(() =>
  displayDocuments.value.find((d) => d.docType === activeDocType.value)
  || displayDocuments.value[0]
  || null,
)

function docTypeLabel(type) {
  return DOC_TYPE_LABELS[type] || type
}

function handleOpenChange(val) {
  open.value = Boolean(val)
  if (!open.value) {
    agreed.value = false
  }
}

async function openAndLoadDocuments() {
  agreed.value = false
  loadError.value = ''
  open.value = true
  loading.value = true
  try {
    if (store?.token) {
      const status = await getConsentStatus()
      pendingDocs.value = Array.isArray(status?.pendingDocuments) ? status.pendingDocuments : []
      currentDocs.value = Array.isArray(status?.currentDocuments) ? status.currentDocuments : []
    } else {
      const docs = await getCurrentLegalDocuments()
      pendingDocs.value = []
      currentDocs.value = Array.isArray(docs) ? docs : []
    }
    const first = displayDocuments.value[0]
    if (first?.docType) {
      activeDocType.value = first.docType
    }
  } catch (err) {
    loadError.value = err?.message || '协议内容加载失败，请稍后重试'
  } finally {
    loading.value = false
  }
}

async function handleConsentRequiredEvent() {
  await openAndLoadDocuments()
}

async function handleSubmit() {
  if (!agreed.value || submitting.value || displayDocuments.value.length === 0) return
  submitting.value = true
  loadError.value = ''
  try {
    const items = displayDocuments.value.map((doc) => ({
      docType: doc.docType,
      version: doc.version,
      action: 'ACCEPT',
    }))
    await submitConsent(items)
    ElMessage.success('感谢您的确认，已记录最新合规同意流水')
    agreed.value = false
    open.value = false
  } catch (err) {
    loadError.value = err?.message || '提交协议确认失败，请稍后重试'
  } finally {
    submitting.value = false
  }
}

watch(
  () => store?.token,
  async (nextToken, prevToken) => {
    if (!nextToken || nextToken === prevToken) return
    try {
      const status = await getConsentStatus()
      if (status?.pendingRequired) {
        pendingDocs.value = Array.isArray(status.pendingDocuments) ? status.pendingDocuments : []
        currentDocs.value = Array.isArray(status.currentDocuments) ? status.currentDocuments : []
        agreed.value = false
        if (displayDocuments.value[0]?.docType) {
          activeDocType.value = displayDocuments.value[0].docType
        }
        open.value = true
      }
    } catch {
      // Do not disturb login flow if compliance check fails transiently
    }
  },
)

onMounted(() => {
  if (typeof window !== 'undefined') {
    window.addEventListener('ydt:compliance-consent-required', handleConsentRequiredEvent)
  }
})

onBeforeUnmount(() => {
  if (typeof window !== 'undefined') {
    window.removeEventListener('ydt:compliance-consent-required', handleConsentRequiredEvent)
  }
})

defineExpose({ open, agreed, openAndLoadDocuments, handleSubmit })
</script>

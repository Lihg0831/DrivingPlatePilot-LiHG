<template>
  <div data-testid="compliance-profile-tab" class="space-y-4">
    <div v-if="loading" class="py-6 text-center text-[13px] text-[var(--ws-ink-muted)]">
      正在加载隐私与合规档案…
    </div>

    <template v-else>
      <div v-if="errorMsg" data-testid="compliance-tab-error" class="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-[12.5px] text-red-700">
        {{ errorMsg }}
      </div>
      <div v-if="successMsg" data-testid="compliance-tab-success" class="rounded-lg border border-emerald-200 bg-emerald-50 px-3 py-2 text-[12.5px] text-emerald-700">
        {{ successMsg }}
      </div>

      <!-- 1. 协议授权与同意流水 -->
      <section class="space-y-2.5 rounded-lg border border-[var(--ws-border)] p-3.5">
        <div class="flex flex-wrap items-center justify-between gap-2">
          <div>
            <h4 class="text-[13px] font-semibold text-[var(--ws-ink)]">隐私政策与服务协议授权</h4>
            <p class="text-[11.5px] text-[var(--ws-ink-muted)]">
              {{ consentStatus?.pendingRequired ? '存在待确认的新版协议，请阅读后确认。' : '当前生效核心协议授权状态正常。' }}
            </p>
          </div>
          <Button
            v-if="consentStatus?.pendingRequired"
            type="button"
            size="sm"
            data-testid="compliance-accept-pending-btn"
            :disabled="acceptingConsent"
            @click="acceptPendingConsents"
          >
            {{ acceptingConsent ? '确认中…' : '同意最新协议' }}
          </Button>
        </div>

        <div class="flex flex-wrap gap-3 text-xs">
          <router-link to="/legal/privacy" class="text-[var(--ws-primary)] hover:underline">
            《隐私政策》
          </router-link>
          <router-link to="/legal/terms" class="text-[var(--ws-primary)] hover:underline">
            《用户服务协议》
          </router-link>
        </div>

        <div v-if="consentLogs.length > 0" class="max-h-32 overflow-y-auto rounded-md border border-[var(--ws-border)] bg-[var(--ws-surface-muted)]/50 p-2 text-[11.5px] space-y-1">
          <div
            v-for="log in consentLogs.slice(0, 6)"
            :key="log.id"
            class="flex items-center justify-between gap-2 text-[var(--ws-ink-secondary)]"
          >
            <span>{{ docTypeLabel(log.docType) }} {{ log.version }}（{{ log.action === 'ACCEPT' ? '已同意' : '已撤回' }}）</span>
            <span class="tabular-nums text-[var(--ws-ink-muted)]">{{ log.createdAt || '—' }}</span>
          </div>
        </div>
        <p v-else class="text-[11.5px] text-[var(--ws-ink-muted)]">暂无历史同意流水记录。</p>
      </section>

      <!-- 2. 个人数据脱敏可携带导出 -->
      <section class="space-y-2.5 rounded-lg border border-[var(--ws-border)] p-3.5">
        <div class="flex flex-wrap items-center justify-between gap-2">
          <div>
            <h4 class="text-[13px] font-semibold text-[var(--ws-ink)]">个人数据脱敏导出（数据可携带权）</h4>
            <p class="text-[11.5px] text-[var(--ws-ink-muted)]">
              生成包含脱敏资料、报名、预约、培训、模考与协议记录的 JSON ZIP 包（下载链接 24 小时有效，不含密码与加密密钥）。
            </p>
          </div>
          <Button
            type="button"
            variant="outline"
            size="sm"
            data-testid="compliance-export-btn"
            :disabled="exporting"
            @click="handleCreateExport"
          >
            {{ exporting ? '打包中…' : '导出个人数据 (ZIP)' }}
          </Button>
        </div>

        <div
          v-if="exportTask"
          data-testid="compliance-export-result"
          class="flex flex-wrap items-center justify-between gap-2 rounded-md border border-[var(--ws-border)] bg-[var(--ws-surface-muted)]/60 px-3 py-2 text-xs"
        >
          <div class="space-y-0.5">
            <div class="font-medium text-[var(--ws-ink)]">
              最近导出状态：{{ exportStatusLabel(exportTask.status) }}
            </div>
            <div v-if="exportTask.expiresAt" class="text-[11px] text-[var(--ws-ink-muted)]">
              链接有效期至：{{ exportTask.expiresAt }}
            </div>
          </div>
          <Button
            v-if="exportTask.status === 'READY' && exportTask.downloadUrl"
            type="button"
            size="sm"
            data-testid="compliance-export-download-btn"
            :disabled="downloadingExport"
            @click="handleDownloadExport"
          >
            {{ downloadingExport ? '下载中…' : '下载数据包' }}
          </Button>
        </div>
      </section>

      <!-- 3. 账号注销与 7 天冷静期 -->
      <section class="space-y-3 rounded-lg border border-red-200/80 bg-red-50/30 p-3.5 dark:border-red-900/50 dark:bg-red-950/20">
        <div>
          <h4 class="text-[13px] font-semibold text-red-700 dark:text-red-300">账号注销与 7 天冷静期</h4>
          <p class="text-[11.5px] text-[var(--ws-ink-muted)]">
            注销申请需通过已绑定手机或邮箱二次核验，并确保无未结清学费账单、进行中退款或考试险理赔。提交后设 7 天冷静期，冷静期内可随时撤销；到期后将不可逆匿名化个人数据并吊销所有会话。
          </p>
        </div>

        <div
          v-if="deletionStatus?.status === 'PENDING_COOLDOWN'"
          data-testid="deletion-cooldown-banner"
          class="flex flex-wrap items-center justify-between gap-3 rounded-lg border border-amber-300 bg-amber-50 px-3 py-2.5 text-xs text-amber-900"
        >
          <div class="space-y-0.5">
            <div class="font-semibold">账号处于注销冷静期中</div>
            <div>冷静期截止时间：{{ deletionStatus.cooldownUntil || '7 天后' }}</div>
          </div>
          <Button
            type="button"
            variant="outline"
            size="sm"
            data-testid="deletion-cancel-btn"
            :disabled="cancellingDeletion"
            @click="handleCancelDeletion"
          >
            {{ cancellingDeletion ? '撤销中…' : '撤销注销申请' }}
          </Button>
        </div>

        <div v-else-if="isAdminRole" class="rounded-md border border-[var(--ws-border)] bg-[var(--ws-surface)] px-3 py-2 text-xs text-[var(--ws-ink-muted)]">
          平台管理员账号不支持自助注销，请联系系统超级管理员处理。
        </div>

        <div
          v-else-if="!deletionStatus?.phoneBound && !deletionStatus?.emailBound"
          data-testid="deletion-unbound-notice"
          class="rounded-md border border-amber-200 bg-amber-50/70 px-3 py-2 text-xs text-amber-800"
        >
          您的账号尚未绑定手机号或邮箱，请先在「基本资料」中绑定手机号或邮箱后再申请注销。
        </div>

        <form v-else class="space-y-2.5" @submit.prevent="handleRequestDeletion">
          <div class="grid grid-cols-1 gap-2.5 sm:grid-cols-2">
            <div class="space-y-1">
              <Label for="del-channel">二次核验渠道</Label>
              <select
                id="del-channel"
                v-model="delForm.channel"
                data-testid="deletion-channel-select"
                class="h-9 w-full rounded-md border border-[var(--ws-border)] bg-[var(--ws-surface)] px-2.5 text-xs text-[var(--ws-ink)]"
              >
                <option v-if="deletionStatus?.phoneBound" value="SMS_OTP">
                  绑定手机短信（{{ deletionStatus.maskedPhone }}）
                </option>
                <option v-if="deletionStatus?.emailBound" value="EMAIL_OTP">
                  绑定邮箱验证码（{{ deletionStatus.maskedEmail }}）
                </option>
              </select>
            </div>
            <div class="space-y-1">
              <Label for="del-code">验证码</Label>
              <div class="flex items-center gap-2">
                <Input
                  id="del-code"
                  v-model="delForm.code"
                  data-testid="deletion-code-input"
                  maxlength="6"
                  placeholder="6 位数字验证码"
                />
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  data-testid="deletion-send-code-btn"
                  :disabled="sendingCode || codeCooldown > 0"
                  @click="handleSendDeletionCode"
                >
                  {{ sendingCode ? '发送中…' : (codeCooldown > 0 ? `${codeCooldown}s` : '获取验证码') }}
                </Button>
              </div>
            </div>
          </div>

          <div class="space-y-1">
            <Label for="del-reason">注销原因（可选）</Label>
            <Input
              id="del-reason"
              v-model="delForm.reason"
              data-testid="deletion-reason-input"
              maxlength="255"
              placeholder="例如：已完成拿证不再使用"
            />
          </div>

          <div class="flex justify-end">
            <Button
              type="submit"
              variant="destructive"
              size="sm"
              data-testid="deletion-submit-btn"
              :disabled="submittingDeletion"
            >
              {{ submittingDeletion ? '提交中…' : '提交注销申请（7 天冷静期）' }}
            </Button>
          </div>
        </form>
      </section>
    </template>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import request from '@/api/request'
import {
  cancelAccountDeletion,
  createDataExport,
  getConsentStatus,
  getDeletionStatus,
  getLatestDataExport,
  requestAccountDeletion,
  sendDeletionCode,
  submitConsent,
} from '@/api/compliance'
import { downloadBlob } from '@/utils/download'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { Label } from '@/components/ui/label'
import { useUserStore } from '@/stores/user'

const DOC_LABELS = {
  PRIVACY_POLICY: '隐私政策',
  TERMS_OF_SERVICE: '用户服务协议',
  THIRD_PARTY_SHARING: '第三方共享清单',
}

const store = useUserStore()
const isAdminRole = computed(() => store?.user?.roleCode === 'ADMIN')

const loading = ref(false)
const errorMsg = ref('')
const successMsg = ref('')

const consentStatus = ref(null)
const acceptingConsent = ref(false)

const exportTask = ref(null)
const exporting = ref(false)
const downloadingExport = ref(false)

const deletionStatus = ref(null)
const sendingCode = ref(false)
const codeCooldown = ref(0)
const submittingDeletion = ref(false)
const cancellingDeletion = ref(false)
let timerId = null

const delForm = reactive({
  channel: 'SMS_OTP',
  code: '',
  reason: '',
})

const consentLogs = computed(() =>
  Array.isArray(consentStatus.value?.recentLogs) ? consentStatus.value.recentLogs : [],
)

function docTypeLabel(type) {
  return DOC_LABELS[type] || type
}

function exportStatusLabel(status) {
  if (status === 'READY') return '已就绪（可下载）'
  if (status === 'EXPIRED') return '已过期，请重新生成'
  if (status === 'FAILED') return '生成失败'
  return '处理中'
}

function stopTimer() {
  if (timerId !== null) {
    globalThis.clearInterval(timerId)
    timerId = null
  }
  codeCooldown.value = 0
}

function startTimer(sec = 60) {
  stopTimer()
  codeCooldown.value = sec
  timerId = globalThis.setInterval(() => {
    if (codeCooldown.value <= 1) {
      stopTimer()
    } else {
      codeCooldown.value -= 1
    }
  }, 1000)
}

async function loadAll() {
  loading.value = true
  errorMsg.value = ''
  try {
    const [consent, latestExp, del] = await Promise.all([
      getConsentStatus().catch(() => null),
      getLatestDataExport().catch(() => null),
      getDeletionStatus().catch(() => null),
    ])
    consentStatus.value = consent
    exportTask.value = latestExp
    deletionStatus.value = del
    if (del) {
      if (del.phoneBound) {
        delForm.channel = 'SMS_OTP'
      } else if (del.emailBound) {
        delForm.channel = 'EMAIL_OTP'
      }
    }
  } catch (err) {
    errorMsg.value = err?.message || '合规状态加载失败'
  } finally {
    loading.value = false
  }
}

async function acceptPendingConsents() {
  const docs = consentStatus.value?.pendingDocuments || []
  if (!docs.length || acceptingConsent.value) return
  acceptingConsent.value = true
  errorMsg.value = ''
  successMsg.value = ''
  try {
    consentStatus.value = await submitConsent(docs.map((d) => ({
      docType: d.docType,
      version: d.version,
      action: 'ACCEPT',
    })))
    successMsg.value = '已记录最新合规协议同意流水'
  } catch (err) {
    errorMsg.value = err?.message || '确认协议失败'
  } finally {
    acceptingConsent.value = false
  }
}

async function handleCreateExport() {
  if (exporting.value) return
  exporting.value = true
  errorMsg.value = ''
  successMsg.value = ''
  try {
    exportTask.value = await createDataExport()
    successMsg.value = '个人脱敏数据包已生成，下载链接 24 小时内有效'
    ElMessage.success('个人数据导出包已生成')
  } catch (err) {
    errorMsg.value = err?.message || '导出失败，请稍后重试'
  } finally {
    exporting.value = false
  }
}

function normalizeExportDownloadPath(rawUrl) {
  if (typeof rawUrl !== 'string') return ''
  const trimmed = rawUrl.trim()
  if (trimmed.startsWith('/api/')) {
    return trimmed.slice(4)
  }
  return trimmed
}

async function handleDownloadExport() {
  const url = normalizeExportDownloadPath(exportTask.value?.downloadUrl)
  if (!url || downloadingExport.value) return
  downloadingExport.value = true
  errorMsg.value = ''
  try {
    const blob = await request.get(url, { responseType: 'blob' })
    const taskId = exportTask.value?.id || 'latest'
    downloadBlob(blob, `ydt-personal-data-${taskId}.zip`)
  } catch (err) {
    errorMsg.value = err?.message || '下载数据包失败，请重新导出后重试'
  } finally {
    downloadingExport.value = false
  }
}

async function handleSendDeletionCode() {
  if (sendingCode.value || codeCooldown.value > 0) return
  sendingCode.value = true
  errorMsg.value = ''
  successMsg.value = ''
  try {
    const res = await sendDeletionCode(delForm.channel)
    successMsg.value = `注销验证码已发送至 ${res?.maskedTarget || '绑定渠道'}`
    startTimer(Number(res?.cooldownSeconds || 60))
  } catch (err) {
    errorMsg.value = err?.message || '验证码发送失败'
  } finally {
    sendingCode.value = false
  }
}

async function handleRequestDeletion() {
  if (submittingDeletion.value) return
  if (!delForm.code.trim()) {
    errorMsg.value = '请输入 6 位验证码后再提交注销申请'
    return
  }
  submittingDeletion.value = true
  errorMsg.value = ''
  successMsg.value = ''
  try {
    deletionStatus.value = await requestAccountDeletion({
      channel: delForm.channel,
      code: delForm.code.trim(),
      reason: delForm.reason.trim() || undefined,
    })
    delForm.code = ''
    successMsg.value = '账号注销申请已提交，现进入 7 天冷静期'
    ElMessage.success('已提交注销申请，进入 7 天冷静期')
  } catch (err) {
    errorMsg.value = err?.message || '注销申请提交失败'
  } finally {
    submittingDeletion.value = false
  }
}

async function handleCancelDeletion() {
  if (cancellingDeletion.value) return
  cancellingDeletion.value = true
  errorMsg.value = ''
  successMsg.value = ''
  try {
    deletionStatus.value = await cancelAccountDeletion()
    successMsg.value = '已成功撤销账号注销申请，账号恢复正常使用'
    ElMessage.success('已撤销注销申请')
  } catch (err) {
    errorMsg.value = err?.message || '撤销注销失败'
  } finally {
    cancellingDeletion.value = false
  }
}

onMounted(() => {
  void loadAll()
})

onBeforeUnmount(() => {
  stopTimer()
})

defineExpose({
  loadAll,
  handleCreateExport,
  handleDownloadExport,
  handleSendDeletionCode,
  handleRequestDeletion,
  handleCancelDeletion,
})
</script>

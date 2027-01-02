<template>
  <section
    data-testid="external-reminder-card"
    aria-label="站外邮件与 Webhook 提醒设置"
    class="rounded-2xl border border-border bg-card p-4 sm:p-5 text-card-foreground shadow-2xs space-y-4"
  >
    <div class="flex flex-wrap items-start justify-between gap-2">
      <div class="space-y-1">
        <div class="flex items-center gap-2">
          <BellRing class="size-4 text-primary" aria-hidden="true" />
          <h3 class="text-sm sm:text-base font-bold text-foreground">
            站外邮件与 Webhook 提醒
          </h3>
        </div>
        <p class="text-xs text-muted-foreground">
          支持考前 24 小时与约车前 2 小时自动提醒；未配置外部凭据时将安全降级为站内日志记录。
        </p>
      </div>

      <div class="flex items-center gap-2">
        <button
          type="button"
          data-testid="ext-reminder-test-btn"
          :disabled="testing || loading"
          class="inline-flex min-h-[38px] items-center gap-1.5 rounded-xl border border-border bg-secondary/75 px-3 text-xs font-semibold text-foreground hover:bg-accent disabled:opacity-50 cursor-pointer"
          @click="handleTestSend"
        >
          <Send class="size-3.5" aria-hidden="true" />
          <span>{{ testing ? '测试发送中…' : '发送测试提醒' }}</span>
        </button>

        <button
          type="button"
          data-testid="ext-reminder-save-btn"
          :disabled="saving || loading"
          class="inline-flex min-h-[38px] items-center gap-1.5 rounded-xl bg-primary px-3.5 text-xs font-semibold text-primary-foreground hover:opacity-95 disabled:opacity-50 cursor-pointer"
          @click="handleSave"
        >
          <Save class="size-3.5" aria-hidden="true" />
          <span>{{ saving ? '保存中…' : '保存配置' }}</span>
        </button>
      </div>
    </div>

    <div
      v-if="feedbackMsg"
      data-testid="ext-reminder-feedback"
      class="rounded-xl border px-3 py-2 text-xs"
      :class="feedbackIsError
        ? 'border-rose-200 bg-rose-50/80 text-rose-800 dark:border-rose-800/60 dark:bg-rose-950/35 dark:text-rose-200'
        : 'border-emerald-200 bg-emerald-50/80 text-emerald-800 dark:border-emerald-800/60 dark:bg-emerald-950/35 dark:text-emerald-200'"
    >
      {{ feedbackMsg }}
    </div>

    <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
      <!-- Trigger toggles -->
      <label class="flex min-h-[44px] items-center justify-between gap-3 rounded-xl border border-border/80 bg-muted/30 px-3.5 py-2.5 text-xs cursor-pointer">
        <div>
          <div class="font-semibold text-foreground">考前 24 小时提醒</div>
          <div class="text-[11px] text-muted-foreground">校内报考过审且含考试日期时触发</div>
        </div>
        <input
          v-model="form.remindExam24h"
          type="checkbox"
          data-testid="ext-remind-exam-24h"
          class="size-4 accent-primary"
        />
      </label>

      <label class="flex min-h-[44px] items-center justify-between gap-3 rounded-xl border border-border/80 bg-muted/30 px-3.5 py-2.5 text-xs cursor-pointer">
        <div>
          <div class="font-semibold text-foreground">约车前 2 小时提醒</div>
          <div class="text-[11px] text-muted-foreground">预约练车开练前 2 小时推送</div>
        </div>
        <input
          v-model="form.remindAppt2h"
          type="checkbox"
          data-testid="ext-remind-appt-2h"
          class="size-4 accent-primary"
        />
      </label>
    </div>

    <!-- Email channel -->
    <div class="rounded-xl border border-border/80 bg-muted/20 p-3.5 space-y-2.5">
      <label class="flex items-center justify-between gap-2 text-xs font-semibold text-foreground cursor-pointer">
        <span class="flex items-center gap-1.5">
          <Mail class="size-3.5 text-primary" aria-hidden="true" />
          <span>邮件提醒通道（SMTP）</span>
        </span>
        <input
          v-model="form.emailEnabled"
          type="checkbox"
          data-testid="ext-email-enabled"
          class="size-4 accent-primary"
        />
      </label>
      <input
        v-model.trim="form.emailAddress"
        type="email"
        data-testid="ext-email-address"
        placeholder="接收提醒邮箱（留空则使用账号绑定邮箱）"
        class="w-full min-h-[40px] rounded-lg border border-border bg-background px-3 text-xs text-foreground placeholder:text-muted-foreground focus:outline-none focus:ring-2 focus:ring-primary/40"
      />
    </div>

    <!-- SMS channel -->
    <div class="rounded-xl border border-border/80 bg-muted/20 p-3.5 space-y-2">
      <label class="flex items-center justify-between gap-2 text-xs font-semibold text-foreground cursor-pointer">
        <span class="flex items-center gap-1.5">
          <MessageSquare class="size-3.5 text-primary" aria-hidden="true" />
          <span>短信提醒通道（SMS）</span>
        </span>
        <input
          v-model="form.smsEnabled"
          type="checkbox"
          data-testid="ext-sms-enabled"
          class="size-4 accent-primary"
        />
      </label>
      <p class="text-[11px] text-muted-foreground">
        开启后将在报名成功、练车预约确认、考前 24h 与约车前 2h 通过账号绑定手机号发送短信（未配置外部密钥时安全降级为脱敏日志）。
      </p>
    </div>

    <!-- Webhook channel -->
    <div class="rounded-xl border border-border/80 bg-muted/20 p-3.5 space-y-2.5">
      <div class="flex flex-wrap items-center justify-between gap-2">
        <label class="flex items-center gap-2 text-xs font-semibold text-foreground cursor-pointer">
          <Webhook class="size-3.5 text-primary" aria-hidden="true" />
          <span>Webhook 通知通道（HTTPS）</span>
          <input
            v-model="form.webhookEnabled"
            type="checkbox"
            data-testid="ext-webhook-enabled"
            class="size-4 accent-primary"
          />
        </label>
        <span
          v-if="hasWebhookSecret"
          data-testid="ext-webhook-secret-badge"
          class="rounded-full bg-emerald-50 px-2 py-0.5 text-[10px] font-semibold text-emerald-700 dark:bg-emerald-950/45 dark:text-emerald-300"
        >
          已配置 HMAC 密钥（不回显）
        </span>
      </div>

      <input
        v-model.trim="form.webhookUrl"
        type="url"
        data-testid="ext-webhook-url"
        placeholder="https://example.com/hooks/driving-reminder（仅允许公网 HTTPS）"
        class="w-full min-h-[40px] rounded-lg border border-border bg-background px-3 text-xs text-foreground placeholder:text-muted-foreground focus:outline-none focus:ring-2 focus:ring-primary/40"
      />

      <input
        v-model="form.webhookSecret"
        type="password"
        autocomplete="new-password"
        data-testid="ext-webhook-secret-input"
        :placeholder="hasWebhookSecret ? '留空保持原有密钥不变，输入新值则覆盖更新' : '可选：HMAC-SHA256 签名密钥'"
        class="w-full min-h-[40px] rounded-lg border border-border bg-background px-3 text-xs text-foreground placeholder:text-muted-foreground focus:outline-none focus:ring-2 focus:ring-primary/40"
      />
    </div>

    <!-- Recent delivery logs -->
    <div class="space-y-2">
      <div class="flex items-center justify-between text-xs">
        <span class="font-semibold text-foreground">最近投递记录</span>
        <button
          type="button"
          data-testid="ext-logs-refresh-btn"
          class="text-primary hover:underline cursor-pointer"
          @click="loadLogs"
        >
          刷新记录
        </button>
      </div>

      <div v-if="logs.length > 0" class="space-y-1.5" data-testid="ext-reminder-logs-list">
        <div
          v-for="log in logs"
          :key="log.id || log.dedupKey"
          class="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-border/70 bg-background/80 px-3 py-2 text-xs"
        >
          <div class="min-w-0 space-y-0.5">
            <div class="flex flex-wrap items-center gap-1.5">
              <span class="font-semibold text-foreground">{{ channelLabel(log.channelType) }}</span>
              <span class="text-muted-foreground">· {{ reminderTypeLabel(log.reminderType) }}</span>
              <span v-if="log.targetMasked" class="text-muted-foreground truncate max-w-[200px]">
                ({{ log.targetMasked }})
              </span>
            </div>
            <p v-if="log.errorMessage" class="text-[11px] text-rose-600 dark:text-rose-400">
              {{ log.errorMessage }}
            </p>
          </div>

          <div class="flex items-center gap-2 shrink-0">
            <span
              class="rounded-full px-2 py-0.5 text-[10px] font-semibold"
              :class="statusBadgeClass(log.status)"
            >
              {{ statusLabel(log.status) }}
            </span>
            <span v-if="log.sentAt" class="text-[11px] tabular-nums text-muted-foreground">
              {{ formatTime(log.sentAt) }}
            </span>
          </div>
        </div>
      </div>

      <p v-else data-testid="ext-reminder-logs-empty" class="text-xs text-muted-foreground">
        暂无站外投递记录，可点击上方「发送测试提醒」立即验证通道。
      </p>
    </div>
  </section>
</template>

<script setup>
import { onMounted, reactive, ref } from 'vue'
import { BellRing, Mail, MessageSquare, Save, Send, Webhook } from 'lucide-vue-next'
import {
  fetchExternalReminderLogs,
  fetchExternalReminderPrefs,
  sendTestExternalReminder,
  updateExternalReminderPrefs,
} from '@/api/externalNotify'

const loading = ref(false)
const saving = ref(false)
const testing = ref(false)
const hasWebhookSecret = ref(false)
const feedbackMsg = ref('')
const feedbackIsError = ref(false)
const logs = ref([])

const form = reactive({
  emailEnabled: true,
  emailAddress: '',
  smsEnabled: false,
  webhookEnabled: false,
  webhookUrl: '',
  webhookSecret: '',
  remindExam24h: true,
  remindAppt2h: true,
})

function applyPrefData(data) {
  if (!data || typeof data !== 'object') return
  form.emailEnabled = data.emailEnabled !== false
  form.emailAddress = data.emailAddress || ''
  form.smsEnabled = Boolean(data.smsEnabled)
  form.webhookEnabled = Boolean(data.webhookEnabled)
  form.webhookUrl = data.webhookUrl || ''
  form.remindExam24h = data.remindExam24h !== false
  form.remindAppt2h = data.remindAppt2h !== false
  hasWebhookSecret.value = Boolean(data.hasWebhookSecret)
  form.webhookSecret = ''
}

async function loadPrefs() {
  loading.value = true
  try {
    const data = await fetchExternalReminderPrefs()
    applyPrefData(data)
  } catch (err) {
    feedbackIsError.value = true
    feedbackMsg.value = err?.message || '读取站外提醒配置失败'
  } finally {
    loading.value = false
  }
}

async function loadLogs() {
  try {
    const res = await fetchExternalReminderLogs({ page: 1, size: 5 })
    logs.value = Array.isArray(res?.records) ? res.records : (Array.isArray(res) ? res : [])
  } catch {
    logs.value = []
  }
}

async function handleSave() {
  saving.value = true
  feedbackMsg.value = ''
  feedbackIsError.value = false
  try {
    const payload = {
      emailEnabled: form.emailEnabled,
      emailAddress: form.emailAddress || null,
      smsEnabled: form.smsEnabled,
      webhookEnabled: form.webhookEnabled,
      webhookUrl: form.webhookUrl || null,
      remindExam24h: form.remindExam24h,
      remindAppt2h: form.remindAppt2h,
    }
    if (form.webhookSecret && form.webhookSecret.trim()) {
      payload.webhookSecret = form.webhookSecret.trim()
    }
    const updated = await updateExternalReminderPrefs(payload)
    applyPrefData(updated)
    feedbackMsg.value = '站外提醒配置已保存'
  } catch (err) {
    feedbackIsError.value = true
    feedbackMsg.value = err?.message || '保存站外提醒配置失败'
  } finally {
    saving.value = false
  }
}

async function handleTestSend() {
  testing.value = true
  feedbackMsg.value = ''
  feedbackIsError.value = false
  try {
    const res = await sendTestExternalReminder({})
    const statuses = Array.isArray(res?.results)
      ? res.results.map((r) => `${channelLabel(r.channelType)}:${statusLabel(r.status)}`).join('，')
      : ''
    feedbackMsg.value = res?.message || (statuses ? `测试提醒已完成（${statuses}）` : '测试提醒已发出')
    await loadLogs()
  } catch (err) {
    feedbackIsError.value = true
    feedbackMsg.value = err?.message || '测试提醒发送失败'
  } finally {
    testing.value = false
  }
}

function channelLabel(type) {
  const t = String(type || '').toUpperCase()
  if (t === 'EMAIL') return '邮件'
  if (t === 'SMS') return '短信'
  if (t === 'WEBHOOK') return 'Webhook'
  if (t === 'DEV_LOG') return '开发日志降级'
  return t || '未知通道'
}

function reminderTypeLabel(type) {
  const t = String(type || '').toUpperCase()
  if (t === 'EXAM_24H') return '考前 24h'
  if (t === 'APPT_2H') return '约车前 2h'
  if (t === 'ENROLLMENT_SUCCESS') return '报名成功'
  if (t === 'APPOINTMENT_CONFIRMED') return '预约确认'
  if (t === 'TEST') return '测试提醒'
  return t || '提醒'
}

function statusLabel(status) {
  const s = String(status || '').toUpperCase()
  if (s === 'SENT') return '已送达'
  if (s === 'DEGRADED_DEV_LOG') return '开发降级记录'
  if (s === 'FAILED') return '投递失败'
  return s || '未知'
}

function statusBadgeClass(status) {
  const s = String(status || '').toUpperCase()
  if (s === 'SENT') return 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/45 dark:text-emerald-300'
  if (s === 'DEGRADED_DEV_LOG') return 'bg-amber-50 text-amber-800 dark:bg-amber-950/45 dark:text-amber-300'
  return 'bg-rose-50 text-rose-700 dark:bg-rose-950/45 dark:text-rose-300'
}

function formatTime(val) {
  return String(val || '').replace('T', ' ').slice(0, 16)
}

onMounted(async () => {
  await Promise.all([loadPrefs(), loadLogs()])
})

defineExpose({
  form,
  hasWebhookSecret,
  logs,
  loadPrefs,
  loadLogs,
  handleSave,
  handleTestSend,
})
</script>

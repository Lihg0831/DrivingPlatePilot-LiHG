<template>
  <Teleport to="body">
    <div
      v-if="open"
      data-ws-portal
      data-testid="content-report-dialog"
      role="dialog"
      aria-modal="true"
      aria-labelledby="content-report-title"
      class="fixed inset-0 z-[1300] grid place-items-center bg-slate-950/45 p-4 backdrop-blur-[2px]"
      @keydown.esc="close"
    >
      <div class="w-full max-w-md rounded-2xl border border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface,#ffffff)] p-5 text-[var(--ws-ink,#0f172a)] shadow-2xl">
        <div class="flex items-start justify-between gap-3">
          <div>
            <h3 id="content-report-title" class="text-base font-bold">
              举报违规{{ targetType === 'CHAT_MESSAGE' ? '聊天消息' : '公开评价' }}
            </h3>
            <p class="mt-1 text-xs text-[var(--ws-ink-muted,#64748b)]">
              提交后将固化原文快照，交由平台管理员核查处置。
            </p>
          </div>
          <button
            type="button"
            class="grid size-7 place-items-center rounded-lg text-sm text-[var(--ws-ink-muted,#64748b)] hover:bg-slate-100 dark:hover:bg-slate-800 cursor-pointer"
            aria-label="关闭举报弹窗"
            @click="close"
          >
            ✕
          </button>
        </div>

        <div
          v-if="previewText"
          class="mt-3 rounded-lg border border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface-muted,#f8fafc)] px-3 py-2 text-xs text-[var(--ws-ink-secondary,#334155)] break-words line-clamp-3"
        >
          {{ previewText }}
        </div>

        <form class="mt-4 space-y-3.5" @submit.prevent="submit">
          <div class="space-y-1.5">
            <span class="block text-xs font-semibold text-[var(--ws-ink-secondary,#334155)]">举报原因</span>
            <div class="grid grid-cols-1 gap-1.5 sm:grid-cols-2">
              <button
                v-for="opt in REASON_OPTIONS"
                :key="opt.value"
                type="button"
                :data-testid="`report-reason-${opt.value}`"
                class="rounded-lg border px-2.5 py-2 text-left text-xs font-medium transition-colors cursor-pointer"
                :class="reasonCode === opt.value
                  ? 'border-blue-500 bg-blue-50 text-blue-700 dark:border-blue-500 dark:bg-blue-950/60 dark:text-blue-200'
                  : 'border-[var(--ws-border,#e2e8f0)] bg-transparent text-[var(--ws-ink-secondary,#334155)] hover:bg-slate-50 dark:hover:bg-slate-800'"
                @click="reasonCode = opt.value"
              >
                {{ opt.label }}
              </button>
            </div>
          </div>

          <div class="space-y-1.5">
            <label for="content-report-detail" class="block text-xs font-semibold text-[var(--ws-ink-secondary,#334155)]">
              补充说明（可选）
            </label>
            <textarea
              id="content-report-detail"
              v-model="detail"
              data-testid="content-report-detail"
              rows="3"
              maxlength="300"
              placeholder="可补充说明违规细节，便于管理员快速核查"
              class="w-full rounded-lg border border-[var(--ws-border,#cbd5e1)] bg-[var(--ws-surface,#ffffff)] px-3 py-2 text-xs text-[var(--ws-ink,#0f172a)] outline-none focus:border-blue-500"
            />
          </div>

          <div class="flex justify-end gap-2 pt-1">
            <button
              type="button"
              class="rounded-lg border border-[var(--ws-border,#cbd5e1)] px-3.5 py-1.5 text-xs font-medium text-[var(--ws-ink-secondary,#334155)] hover:bg-slate-50 dark:hover:bg-slate-800 cursor-pointer"
              :disabled="submitting"
              @click="close"
            >
              取消
            </button>
            <button
              type="submit"
              data-testid="content-report-submit"
              class="rounded-lg bg-red-600 px-3.5 py-1.5 text-xs font-semibold text-white hover:bg-red-700 disabled:opacity-60 cursor-pointer"
              :disabled="submitting"
            >
              {{ submitting ? '提交中...' : '提交举报' }}
            </button>
          </div>
        </form>
      </div>
    </div>
  </Teleport>
</template>

<script setup>
import { ref, watch } from 'vue'
import { ElMessage } from 'element-plus'

const REASON_OPTIONS = [
  { value: 'FRAUD_SOLICITATION', label: '涉诈 / 包过违规引流' },
  { value: 'ABUSE', label: '辱骂 / 人身攻击' },
  { value: 'SPAM', label: '垃圾广告 / 刷屏' },
  { value: 'FALSE_INFO', label: '虚假不实信息' },
  { value: 'OTHER', label: '其他违规内容' },
]

const props = defineProps({
  open: { type: Boolean, default: false },
  targetType: { type: String, default: 'REVIEW' },
  targetId: { type: [Number, String], default: null },
  previewText: { type: String, default: '' },
})

const emit = defineEmits(['update:open', 'submitted'])

const reasonCode = ref('FRAUD_SOLICITATION')
const detail = ref('')
const submitting = ref(false)

watch(
  () => props.open,
  (isOpen) => {
    if (isOpen) {
      reasonCode.value = 'FRAUD_SOLICITATION'
      detail.value = ''
    }
  },
)

function close() {
  if (submitting.value) return
  emit('update:open', false)
}

async function submit() {
  if (submitting.value || !props.targetId) return
  submitting.value = true
  try {
    const { submitContentReport } = await import('@/api/security')
    await submitContentReport({
      targetType: props.targetType,
      targetId: Number(props.targetId),
      reasonCode: reasonCode.value,
      detail: detail.value.trim() || undefined,
    })
    ElMessage.success('举报已提交，平台管理员将尽快核查')
    emit('submitted')
    emit('update:open', false)
  } catch (err) {
    const { isHandledApiError } = await import('@/api/request')
    if (!isHandledApiError(err)) {
      ElMessage.error(err?.message || '举报提交失败，请稍后重试')
    }
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <Dialog :open="open" @update:open="handleOpenChange">
    <DialogContent
      data-testid="remind-dialog"
      class="max-w-[500px] bg-[var(--ws-surface)] text-[var(--ws-ink)] border-[var(--ws-border)]"
    >
      <DialogHeader>
        <DialogTitle class="text-[16px] font-semibold text-[var(--ws-ink)]">
          {{ dialogTitle }}
        </DialogTitle>
        <DialogDescription class="text-[13px] text-[var(--ws-ink-secondary)]">
          发送后对方将在工作台顶栏铃铛实时收到站内提醒（10 分钟内同一对象仅可发送 1 次）。
        </DialogDescription>
      </DialogHeader>

      <form class="space-y-3.5" @submit.prevent="submit">
        <div
          v-if="errorMsg"
          data-testid="remind-error"
          class="rounded-lg border border-red-200 bg-red-50 px-3 py-2 text-[12.5px] text-red-700"
        >
          {{ errorMsg }}
        </div>
        <div
          v-if="successMsg"
          data-testid="remind-success"
          class="rounded-lg border border-emerald-200 bg-emerald-50 px-3 py-2 text-[12.5px] text-emerald-700"
        >
          {{ successMsg }}
        </div>

        <div class="rounded-lg border border-[var(--ws-border)] bg-[var(--ws-surface-muted)]/70 px-3 py-2 text-[13px]">
          <span class="text-[var(--ws-ink-muted)]">提醒对象：</span>
          <strong class="text-[var(--ws-ink)]">{{ target?.targetName || '—' }}</strong>
          <span class="ml-1.5 rounded bg-[var(--ws-surface)] px-1.5 py-0.5 text-[11px] text-[var(--ws-ink-secondary)] border border-[var(--ws-border)]">
            {{ target?.targetType === 'COACH' ? '教练' : '学员' }}
          </span>
        </div>

        <div class="space-y-1.5">
          <Label for="ws-remind-title">提醒标题 <span class="text-red-500">*</span></Label>
          <Input
            id="ws-remind-title"
            v-model="form.title"
            data-testid="remind-input-title"
            maxlength="128"
            placeholder="例如：科目一模拟成绩提升提醒"
          />
        </div>

        <div class="space-y-1.5">
          <Label for="ws-remind-content">提醒内容 <span class="text-red-500">*</span></Label>
          <Textarea
            id="ws-remind-content"
            v-model="form.content"
            data-testid="remind-input-content"
            rows="4"
            maxlength="512"
            placeholder="请输入清晰、可执行的练习或整改建议"
          />
        </div>

        <DialogFooter class="gap-2 pt-1">
          <Button type="button" variant="outline" @click="handleOpenChange(false)">取消</Button>
          <Button type="submit" data-testid="remind-submit-btn" :disabled="sending">
            {{ sending ? '发送中…' : '确认发送提醒' }}
          </Button>
        </DialogFooter>
      </form>
    </DialogContent>
  </Dialog>
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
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
import { Textarea } from '@/components/ui/textarea'

const props = defineProps({
  open: { type: Boolean, default: false },
  target: { type: Object, default: null },
  sourceAlertId: { type: Number, default: null },
})

const emit = defineEmits(['update:open', 'sent'])

const form = reactive({
  title: '',
  content: '',
})
const sending = ref(false)
const errorMsg = ref('')
const successMsg = ref('')

const dialogTitle = computed(() => (
  props.target?.targetType === 'COACH' ? '向教练发送整改提醒' : '向学员发送学习提醒'
))

watch(
  () => [props.open, props.target],
  ([isOpen, nextTarget]) => {
    if (isOpen && nextTarget) {
      errorMsg.value = ''
      successMsg.value = ''
      form.title = nextTarget.defaultTitle || (nextTarget.targetType === 'COACH' ? '教学质量整改提醒' : '学车进度提醒')
      form.content = nextTarget.defaultContent || ''
    }
  },
  { immediate: true },
)

function handleOpenChange(nextOpen) {
  emit('update:open', Boolean(nextOpen))
}

async function submit() {
  if (sending.value) return
  errorMsg.value = ''
  successMsg.value = ''

  if (!props.target?.targetType || !props.target?.targetId) {
    errorMsg.value = '缺少有效的提醒对象'
    return
  }
  const title = form.title.trim()
  const content = form.content.trim()
  if (!title || !content) {
    errorMsg.value = '请填写提醒标题和内容'
    return
  }

  sending.value = true
  try {
    const { alertSendRemind } = await import('@/api/alerts')
    const res = await alertSendRemind({
      targetType: props.target.targetType,
      targetId: props.target.targetId,
      ruleCode: props.target.ruleCode || 'MANUAL_REMINDER',
      title,
      content,
      sourceAlertId: props.sourceAlertId || undefined,
    })
    successMsg.value = `已向「${props.target.targetName || '对方'}」发送站内提醒`
    emit('sent', res)
    handleOpenChange(false)
  } catch (err) {
    errorMsg.value = err?.message || '发送提醒失败，请稍后重试'
  } finally {
    sending.value = false
  }
}
</script>

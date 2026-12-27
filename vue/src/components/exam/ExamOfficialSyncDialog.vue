<template>
  <Dialog :open="open" @update:open="emit('update:open', $event)">
    <DialogContent class="max-w-[94vw] sm:max-w-xl">
      <DialogHeader>
        <DialogTitle>交管 12123 约考指引与回执登记</DialogTitle>
        <DialogDescription>
          按公安部规定，实名考试预约须由本人在官方「交管 12123」完成；预约后可在此登记进度与受理编号，方便驾校与教练同步跟进。
        </DialogDescription>
      </DialogHeader>

      <div v-if="record" class="space-y-4">
        <div class="rounded-xl border border-border bg-muted/30 p-3.5 space-y-2.5 text-xs">
          <div class="flex flex-wrap items-center justify-between gap-2">
            <span class="font-semibold text-foreground">本条过审报考速查卡</span>
            <div class="flex items-center gap-1.5">
              <Button
                type="button"
                size="sm"
                variant="outline"
                class="h-7 px-2.5 text-xs"
                data-testid="sync-dialog-copy"
                @click="copyCard"
              >
                <Check v-if="copyState === 'copied'" class="size-3 text-emerald-600" aria-hidden="true" />
                <Copy v-else class="size-3" aria-hidden="true" />
                <span>{{ copyState === 'copied' ? '已复制' : '复制考场与日期' }}</span>
              </Button>
              <Button
                v-if="officialUrl"
                type="button"
                size="sm"
                variant="outline"
                class="h-7 px-2.5 text-xs"
                @click="openOfficial"
              >
                <ExternalLink class="size-3" aria-hidden="true" />
                <span>打开 122 官网</span>
              </Button>
            </div>
          </div>

          <div class="grid grid-cols-2 gap-2 rounded-lg border border-border/80 bg-card p-2.5">
            <div>
              <span class="text-muted-foreground">考试科目：</span>
              <strong class="text-foreground">{{ formatSubject(record.examSubject) }}</strong>
            </div>
            <div>
              <span class="text-muted-foreground">意向日期：</span>
              <strong class="text-foreground tabular-nums">{{ record.examDate || '按官方放号自选' }}</strong>
            </div>
            <div class="col-span-2">
              <span class="text-muted-foreground">目标考场：</span>
              <strong class="text-foreground">{{ record.venueName || '—' }}</strong>
            </div>
          </div>

          <span
            role="status"
            aria-live="polite"
            class="block min-h-[14px] text-[11px] font-medium"
            :class="copyState === 'failed' ? 'text-destructive' : 'text-emerald-700 dark:text-emerald-300'"
          >
            {{ copyMessage }}
          </span>

          <ol class="grid grid-cols-1 gap-1.5 sm:grid-cols-2 text-[11.5px] leading-5 text-muted-foreground">
            <li><strong class="text-foreground">① 打开官方 App：</strong>登录「交管 12123」完成本人实名认证。</li>
            <li><strong class="text-foreground">② 进入考试预约：</strong>点击「业务中心 → 驾驶证业务 → 考试预约」。</li>
            <li><strong class="text-foreground">③ 核对考场日期：</strong>选择上方科目与考场，按需选自主/服从系统安排。</li>
            <li><strong class="text-foreground">④ 回填受理编号：</strong>提交短信验证后，把预约状态与受理号记在下方。</li>
          </ol>
        </div>

        <form data-testid="official-sync-form" class="space-y-3.5" @submit.prevent="submit">
          <div class="space-y-1.5">
            <Label>当前交管 12123 预约进度</Label>
            <div role="group" aria-label="交管 12123 预约进度" class="grid grid-cols-2 gap-2">
              <Button
                v-for="opt in STATUS_OPTIONS"
                :key="opt.value"
                type="button"
                size="sm"
                :variant="localStatus === opt.value ? 'default' : 'outline'"
                :aria-pressed="localStatus === opt.value"
                :data-testid="`official-status-${opt.value}`"
                @click="localStatus = opt.value"
              >
                {{ opt.label }}
              </Button>
            </div>
          </div>

          <div class="space-y-1.5">
            <Label for="official-receipt-input">12123 预约受理编号 / 凭证号（可选）</Label>
            <Input
              id="official-receipt-input"
              v-model="localReceipt"
              data-testid="official-receipt-input"
              maxlength="64"
              :disabled="localStatus === 'NOT_BOOKED'"
              placeholder="例如 20261227001234（仅作站内进度核对，请勿填写密码）"
            />
          </div>

          <DialogFooter>
            <Button type="button" variant="outline" :disabled="saving" @click="emit('update:open', false)">
              取消
            </Button>
            <Button type="submit" data-testid="official-sync-submit" :disabled="saving">
              <Loader2 v-if="saving" class="size-4 animate-spin" aria-hidden="true" />
              <span>保存 12123 协同进度</span>
            </Button>
          </DialogFooter>
        </form>
      </div>
    </DialogContent>
  </Dialog>
</template>

<script setup>
import { onBeforeUnmount, ref, watch } from 'vue'
import { Check, Copy, ExternalLink, Loader2 } from 'lucide-vue-next'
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
import { formatSubject } from '@/utils/labelMaps'

const STATUS_OPTIONS = [
  { value: 'NOT_BOOKED', label: '待去 12123 预约' },
  { value: 'BOOKED', label: '已在 12123 提交' },
  { value: 'CONFIRMED', label: '12123 已受理确认' },
  { value: 'CANCELLED', label: '已在 12123 取消' },
]

const props = defineProps({
  open: { type: Boolean, default: false },
  record: { type: Object, default: null },
  officialUrl: { type: String, default: '' },
  saving: { type: Boolean, default: false },
})

const emit = defineEmits(['update:open', 'save'])

const localStatus = ref('NOT_BOOKED')
const localReceipt = ref('')
const copyState = ref('idle')
const copyMessage = ref('')
let copyTimer = null

watch(
  () => [props.open, props.record],
  ([isOpen, rec]) => {
    if (!isOpen || !rec) return
    const current = String(rec.officialBookingStatus || 'NOT_BOOKED').toUpperCase()
    localStatus.value = STATUS_OPTIONS.some((o) => o.value === current) ? current : 'NOT_BOOKED'
    localReceipt.value = rec.officialReceiptNo || ''
    copyState.value = 'idle'
    copyMessage.value = ''
  },
  { immediate: true },
)

function openOfficial() {
  if (!props.officialUrl) return
  window.open(props.officialUrl, '_blank', 'noopener,noreferrer')
}

function legacyCopy(text) {
  if (typeof document === 'undefined') return false
  const prev = document.activeElement
  const area = Object.assign(document.createElement('textarea'), { value: text })
  area.setAttribute('readonly', '')
  area.style.cssText = 'position:fixed;inset-block-start:0;opacity:0'
  document.body.append(area)
  area.select()
  try {
    return document.execCommand('copy')
  } catch {
    return false
  } finally {
    area.remove()
    prev?.focus?.({ preventScroll: true })
  }
}

async function copyCard() {
  const rec = props.record
  if (!rec) return
  const text = `${formatSubject(rec.examSubject)} | 考场：${rec.venueName || ''} | 意向日期：${rec.examDate || ''}`
  let ok = false
  try {
    if (navigator?.clipboard?.writeText) {
      await navigator.clipboard.writeText(text)
      ok = true
    } else {
      ok = legacyCopy(text)
    }
  } catch {
    ok = legacyCopy(text)
  }
  if (copyTimer) clearTimeout(copyTimer)
  copyState.value = ok ? 'copied' : 'failed'
  copyMessage.value = ok ? '已复制考场与日期信息' : '复制失败，请手动选中复制'
  copyTimer = setTimeout(() => {
    copyState.value = 'idle'
    copyMessage.value = ''
  }, 2000)
}

function submit() {
  if (!props.record?.id || props.saving) return
  emit('save', {
    id: props.record.id,
    officialBookingStatus: localStatus.value,
    officialReceiptNo: localStatus.value === 'NOT_BOOKED' ? '' : String(localReceipt.value || '').trim(),
  })
}

onBeforeUnmount(() => {
  if (copyTimer) clearTimeout(copyTimer)
})
</script>

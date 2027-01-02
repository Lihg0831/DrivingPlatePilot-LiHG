<template>
  <!-- 教练入驻审核弹窗 -->
  <Dialog v-model:open="coachAuditDlg">
    <DialogContent class="max-w-[94vw] sm:max-w-3xl max-h-[90vh] overflow-y-auto">
      <DialogHeader>
        <DialogTitle>审核教练入驻申请</DialogTitle>
        <DialogDescription>
          审核通过后将启用该教练账号并自动同步加入本校教练协同群；驳回后教练登录时将看到驳回原因。
        </DialogDescription>
      </DialogHeader>

      <div v-if="coachAuditTarget" class="space-y-4">
        <div class="rounded-lg border border-border/80 bg-[var(--ws-surface-muted,#f8fafc)] p-3 text-xs space-y-1.5">
          <div class="flex justify-between gap-2">
            <span class="text-muted-foreground">教练账号</span>
            <span class="font-medium text-foreground">
              {{ coachAuditTarget.nickname || coachAuditTarget.username }}（{{ coachAuditTarget.username }}）
            </span>
          </div>
          <div class="flex justify-between gap-2">
            <span class="text-muted-foreground">所属驾校</span>
            <span class="text-foreground">{{ coachAuditTarget.schoolName || (coachAuditTarget.schoolId ? `驾校 #${coachAuditTarget.schoolId}` : '—') }}</span>
          </div>
        </div>

        <OcrAuditComparePanel
          target-type="COACH"
          :target-id="coachAuditTarget.coachId ?? coachAuditTarget.id"
          :fallback-image-url="coachAuditTarget.licenseAttachmentUrl || ''"
          :active="coachAuditDlg"
        />

        <div class="space-y-2">
          <Label>审核结论</Label>
          <div class="grid grid-cols-2 gap-2">
            <Button
              type="button"
              size="sm"
              :variant="coachAuditForm.decision === 'APPROVE' ? 'default' : 'outline'"
              data-testid="coach-audit-approve-option"
              @click="coachAuditForm.decision = 'APPROVE'"
            >
              审核通过
            </Button>
            <Button
              type="button"
              size="sm"
              :variant="coachAuditForm.decision === 'REJECT' ? 'destructive' : 'outline'"
              data-testid="coach-audit-reject-option"
              @click="coachAuditForm.decision = 'REJECT'"
            >
              驳回申请
            </Button>
          </div>
        </div>

        <div class="space-y-1.5">
          <Label for="coach-audit-remark">
            审核备注{{ coachAuditForm.decision === 'REJECT' ? '（请填写驳回原因）' : '（可选）' }}
          </Label>
          <Textarea
            id="coach-audit-remark"
            v-model="coachAuditForm.remark"
            data-testid="coach-audit-remark"
            rows="3"
            maxlength="255"
            :placeholder="coachAuditForm.decision === 'REJECT' ? '例如：未查到本校在职记录，请核对后联系驾校管理员' : '可选，填写审核备注'"
          />
        </div>
      </div>

      <DialogFooter>
        <Button type="button" variant="outline" :disabled="coachAuditSubmitting" @click="coachAuditDlg = false">
          取消
        </Button>
        <Button
          type="button"
          :variant="coachAuditForm.decision === 'REJECT' ? 'destructive' : 'default'"
          :disabled="coachAuditSubmitting"
          data-testid="coach-audit-submit-btn"
          @click="submitCoachAudit"
        >
          <Loader2 v-if="coachAuditSubmitting" class="size-4 animate-spin" aria-hidden="true" />
          <span>{{ coachAuditSubmitting ? '提交中...' : (coachAuditForm.decision === 'REJECT' ? '确认驳回' : '确认通过') }}</span>
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>

  <!-- 驾校教练邀请码管理抽屉 -->
  <Sheet v-model:open="inviteDrawerOpen">
    <SheetContent side="right" class="w-full sm:max-w-lg flex flex-col bg-[var(--ws-surface)] text-[var(--ws-ink)]">
      <SheetHeader class="pr-10">
        <SheetTitle>驾校教练邀请码管理</SheetTitle>
        <SheetDescription>
          生成邀请码发给本校在职教练，注册时填写有效邀请码即可免审直接激活并加入本校教练协同群。
        </SheetDescription>
      </SheetHeader>

      <div class="flex-1 min-h-0 overflow-y-auto px-4 pb-6 space-y-5">
        <div class="rounded-xl border border-border bg-[var(--ws-surface-muted,#f8fafc)] p-4 space-y-3">
          <div v-if="store.isAdmin" class="space-y-1.5">
            <Label for="invite-school-select">目标驾校</Label>
            <Select
              :model-value="inviteSchoolId != null ? String(inviteSchoolId) : ''"
              :disabled="schoolsLoading"
              @update:model-value="handleInviteSchoolChange($event)"
            >
              <SelectTrigger id="invite-school-select" class="w-full" data-testid="invite-school-select">
                <SelectValue :placeholder="schoolsLoading ? '加载驾校中...' : '请选择驾校'">
                  {{ selectedSchoolLabel(inviteSchoolId) }}
                </SelectValue>
              </SelectTrigger>
              <SelectContent>
                <SelectItem v-for="s in schoolOpts" :key="s.id" :value="String(s.id)">
                  {{ s.name }} (#{{ s.id }})
                </SelectItem>
              </SelectContent>
            </Select>
          </div>

          <div class="grid grid-cols-2 gap-3">
            <div class="space-y-1.5">
              <Label for="invite-max-uses">最大可用次数</Label>
              <Input
                id="invite-max-uses"
                type="number"
                min="1"
                max="500"
                :model-value="inviteCreateForm.maxUses"
                data-testid="invite-max-uses-input"
                @update:model-value="inviteCreateForm.maxUses = Math.max(1, Number($event) || 1)"
              />
            </div>
            <div class="space-y-1.5">
              <Label for="invite-expire-days">有效期</Label>
              <Select
                :model-value="String(inviteCreateForm.expireDays)"
                @update:model-value="inviteCreateForm.expireDays = Number($event)"
              >
                <SelectTrigger id="invite-expire-days" class="w-full" data-testid="invite-expire-select">
                  <SelectValue>{{ expireDaysLabel(inviteCreateForm.expireDays) }}</SelectValue>
                </SelectTrigger>
                <SelectContent>
                  <SelectItem value="0">长期有效</SelectItem>
                  <SelectItem value="7">7 天内有效</SelectItem>
                  <SelectItem value="30">30 天内有效</SelectItem>
                  <SelectItem value="90">90 天内有效</SelectItem>
                </SelectContent>
              </Select>
            </div>
          </div>

          <Button
            type="button"
            size="sm"
            class="w-full"
            data-testid="invite-create-btn"
            :disabled="inviteCreating"
            @click="createInviteCode"
          >
            <Loader2 v-if="inviteCreating" class="size-3.5 animate-spin" aria-hidden="true" />
            <KeyRound v-else class="size-3.5" aria-hidden="true" />
            <span>{{ inviteCreating ? '生成中...' : '一键生成邀请码' }}</span>
          </Button>
        </div>

        <div class="space-y-2.5">
          <div class="flex items-center justify-between">
            <h3 class="text-xs font-semibold text-muted-foreground">已生成邀请码（{{ inviteCodes.length }}）</h3>
            <Button
              type="button"
              variant="ghost"
              size="sm"
              class="h-7 px-2 text-xs"
              :disabled="inviteLoading"
              @click="loadInviteCodes"
            >
              刷新
            </Button>
          </div>

          <div v-if="inviteLoading" class="py-8 text-center text-xs text-muted-foreground">
            正在加载邀请码...
          </div>
          <div v-else-if="!inviteCodes.length" class="rounded-lg border border-dashed border-border py-8 text-center text-xs text-muted-foreground">
            暂无邀请码，点击上方按钮即可生成。
          </div>
          <div v-else class="space-y-2">
            <div
              v-for="item in inviteCodes"
              :key="item.id"
              :data-testid="`invite-code-row-${item.id}`"
              class="rounded-xl border border-border bg-[var(--ws-surface)] p-3 space-y-2"
            >
              <div class="flex items-center justify-between gap-2">
                <div class="flex items-center gap-2 min-w-0">
                  <span class="font-mono text-sm font-bold tracking-wider text-foreground">
                    {{ item.code }}
                  </span>
                  <span
                    class="inline-flex items-center rounded px-1.5 py-0.5 text-[10.5px] font-medium"
                    :class="inviteStatusClass(item)"
                  >
                    {{ inviteStatusLabel(item) }}
                  </span>
                </div>
                <div class="flex items-center gap-1 shrink-0">
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    class="h-7 px-2 text-xs"
                    :data-testid="`invite-copy-${item.id}`"
                    @click="copyInviteCode(item.code)"
                  >
                    <Copy class="size-3" aria-hidden="true" />
                    <span>复制</span>
                  </Button>
                  <Button
                    v-if="Number(item.status) === 1"
                    type="button"
                    variant="ghost"
                    size="sm"
                    class="h-7 px-2 text-xs text-destructive hover:bg-destructive/10 hover:text-destructive"
                    :data-testid="`invite-revoke-${item.id}`"
                    :disabled="inviteRevokingId === item.id"
                    @click="revokeInviteCode(item)"
                  >
                    作废
                  </Button>
                </div>
              </div>
              <div class="flex flex-wrap items-center justify-between gap-2 text-[11.5px] text-muted-foreground tabular-nums">
                <span>使用进度：{{ item.usedCount ?? 0 }} / {{ item.maxUses ?? 0 }}</span>
                <span>有效期：{{ item.expiresAt || '长期有效' }}</span>
              </div>
            </div>
          </div>
        </div>
      </div>
    </SheetContent>
  </Sheet>

  <Dialog :open="Boolean(licensePreviewUrl)" @update:open="(val) => { if (!val) closeLicensePreview() }">
    <DialogContent class="max-w-[94vw] sm:max-w-2xl max-h-[90vh] overflow-y-auto">
      <DialogHeader>
        <DialogTitle>教练证附件核验预览</DialogTitle>
        <DialogDescription>
          已叠加审核人防泄露水印，点击证件图片可放大查看。
        </DialogDescription>
      </DialogHeader>
      <OcrAuditComparePanel
        v-if="licensePreviewUrl"
        target-type="COACH"
        :target-id="null"
        :fallback-image-url="licensePreviewUrl"
        :active="Boolean(licensePreviewUrl)"
      />
      <DialogFooter>
        <Button type="button" variant="outline" @click="closeLicensePreview">
          关闭
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>
</template>

<script setup>
import { Copy, KeyRound, Loader2 } from 'lucide-vue-next'
import OcrAuditComparePanel from '@/components/common/OcrAuditComparePanel.vue'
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
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from '@/components/ui/select'
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetHeader,
  SheetTitle,
} from '@/components/ui/sheet'
import { Textarea } from '@/components/ui/textarea'
import { expireDaysLabel, inviteStatusClass, inviteStatusLabel } from '../useUserListState'

const props = defineProps({
  state: { type: Object, required: true },
})

const {
  store,
  schoolOpts,
  schoolsLoading,
  coachAuditDlg,
  coachAuditTarget,
  coachAuditSubmitting,
  coachAuditForm,
  licensePreviewUrl,
  inviteDrawerOpen,
  inviteSchoolId,
  inviteCodes,
  inviteLoading,
  inviteCreating,
  inviteRevokingId,
  inviteCreateForm,
  selectedSchoolLabel,
  closeLicensePreview,
  submitCoachAudit,
  handleInviteSchoolChange,
  loadInviteCodes,
  createInviteCode,
  copyInviteCode,
  revokeInviteCode,
} = props.state
</script>

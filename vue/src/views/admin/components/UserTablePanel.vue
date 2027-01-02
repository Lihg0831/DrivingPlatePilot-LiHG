<template>
  <WsDataTable
    data-testid="user-table"
    aria-label="账号列表"
    min-width="720px"
    :loading="loading"
    :empty="!loading && table.records.length === 0"
    empty-title="暂无匹配账号"
    empty-description="尝试切换角色/审核筛选条件或清空用户名关键字。"
  >
    <template #header>
      <TableRow>
        <TableHead class="min-w-28">昵称与账号</TableHead>
        <TableHead class="w-20">角色</TableHead>
        <TableHead class="w-32">手机号</TableHead>
        <TableHead v-if="store.isAdmin" class="min-w-28">所属驾校</TableHead>
        <TableHead class="min-w-32">阶段 / 绑定与审核</TableHead>
        <TableHead class="w-20">状态</TableHead>
        <TableHead class="w-36 text-right ws-sticky-action">操作</TableHead>
      </TableRow>
    </template>

    <TableRow v-for="row in table.records" :key="row.id">
      <TableCell>
        <div class="flex flex-col">
          <span class="font-medium text-foreground">{{ row.nickname || '—' }}</span>
          <span class="font-mono text-xs text-muted-foreground">{{ row.username || '—' }}</span>
        </div>
      </TableCell>
      <TableCell class="whitespace-nowrap">
        <WsStatusBadge :value="row.roleCode" kind="role" />
      </TableCell>
      <TableCell class="text-muted-foreground tabular-nums whitespace-nowrap">
        {{ row.phone || '—' }}
      </TableCell>
      <TableCell v-if="store.isAdmin" class="text-xs text-muted-foreground">
        {{ row.schoolName || (row.schoolId ? `驾校 #${row.schoolId}` : '—') }}
      </TableCell>
      <TableCell>
        <div v-if="row.roleCode === 'STUDENT'" class="flex flex-wrap items-center gap-1.5">
          <WsStatusBadge :value="row.learningStage || 1" kind="stage" />
          <span v-if="row.coachNickname" class="text-xs text-muted-foreground">
            {{ row.coachNickname }}
          </span>
        </div>
        <div
          v-else-if="row.roleCode === 'COACH' && (row.auditStatus || row.invitedByCode)"
          class="flex flex-col items-start gap-1"
        >
          <div class="flex flex-wrap items-center gap-1.5">
            <span
              v-if="row.auditStatus"
              :data-testid="`coach-audit-badge-${row.id}`"
              class="inline-flex items-center rounded-md border px-2 py-0.5 text-[11px] font-medium whitespace-nowrap"
              :class="coachAuditBadgeClass(row.auditStatus)"
            >
              {{ formatCoachAuditStatus(row.auditStatus) }}
            </span>
            <span
              v-if="row.invitedByCode"
              class="inline-flex items-center rounded border border-blue-200 bg-blue-50 px-1.5 py-0.5 font-mono text-[10px] text-blue-700 dark:border-blue-800 dark:bg-blue-950/60 dark:text-blue-200"
            >
              邀请码 {{ row.invitedByCode }}
            </span>
          </div>
          <span
            v-if="row.auditRemark"
            class="max-w-44 truncate text-[11px] text-muted-foreground"
            :title="row.auditRemark"
          >
            {{ row.auditRemark }}
          </span>
          <button
            v-if="row.licenseAttachmentUrl"
            type="button"
            :data-testid="`coach-license-preview-${row.id}`"
            class="text-[11px] font-medium text-primary hover:underline cursor-pointer"
            @click="openLicensePreview(row.licenseAttachmentUrl)"
          >
            查看教练证
          </button>
        </div>
        <span v-else class="text-xs text-muted-foreground">—</span>
      </TableCell>
      <TableCell class="whitespace-nowrap">
        <WsStatusBadge :value="row.status" kind="enabled" />
      </TableCell>
      <TableCell class="text-right ws-sticky-action whitespace-nowrap">
        <div class="inline-flex items-center justify-end gap-1">
          <Button
            v-if="canAuditCoach(row)"
            type="button"
            variant="ghost"
            size="sm"
            class="h-7 px-2 text-xs text-amber-700 hover:bg-amber-50 dark:text-amber-300 dark:hover:bg-amber-950/40"
            :data-testid="`coach-audit-btn-${row.id}`"
            @click="openCoachAuditDialog(row)"
          >
            审核
          </Button>
          <Button
            v-if="row.roleCode === 'STUDENT' && row.studentRowId"
            type="button"
            variant="ghost"
            size="sm"
            class="h-7 px-2 text-xs text-primary hover:bg-primary/10 hover:text-primary"
            :data-testid="`user-stage-edit-${row.id}`"
            @click="openStageDialog(row)"
          >
            调整阶段
          </Button>
          <Button
            v-if="store.isAdmin"
            type="button"
            variant="ghost"
            size="sm"
            class="h-7 px-2 text-xs"
            :class="isEnabledFlag(row.status) ? 'text-destructive hover:bg-destructive/10 hover:text-destructive' : 'text-emerald-700 hover:bg-emerald-50 dark:text-emerald-300 dark:hover:bg-emerald-950/40'"
            :data-testid="`user-toggle-status-${row.id}`"
            :disabled="isSelfUser(row) || statusUpdatingId === row.id"
            :title="isSelfUser(row) ? '不能停用当前登录账号' : ''"
            @click="openStatusConfirm(row)"
          >
            {{ isEnabledFlag(row.status) ? '停用' : '启用' }}
          </Button>
          <span
            v-if="!canAuditCoach(row) && !(row.roleCode === 'STUDENT' && row.studentRowId) && !store.isAdmin"
            class="text-xs text-muted-foreground"
          >
            —
          </span>
        </div>
      </TableCell>
    </TableRow>

    <template #footer>
      <WsPagination
        v-model:current="query.current"
        :size="query.size"
        :total="table.total"
        :disabled="loading"
        @change="load()"
      />
    </template>
  </WsDataTable>

  <Dialog v-model:open="stageDlg">
    <DialogContent class="max-w-[92vw] sm:max-w-md">
      <DialogHeader>
        <DialogTitle>调整学车阶段</DialogTitle>
        <DialogDescription>
          为学员「{{ stageForm.nickname || stageForm.username }}」更新当前学车阶段（1-4 对应科目一至科目四，5 为已结业）。
        </DialogDescription>
      </DialogHeader>

      <div class="space-y-3 py-1">
        <div role="group" aria-label="学车阶段选项" class="grid grid-cols-2 gap-2 sm:grid-cols-3">
          <Button
            v-for="opt in STAGE_OPTIONS"
            :key="opt.value"
            type="button"
            size="sm"
            :variant="stageForm.stage === opt.value ? 'default' : 'outline'"
            :aria-pressed="stageForm.stage === opt.value"
            :data-testid="`user-stage-option-${opt.value}`"
            @click="stageForm.stage = opt.value"
          >
            {{ opt.label }}
          </Button>
        </div>
      </div>

      <DialogFooter>
        <Button type="button" variant="outline" :disabled="stageSubmitting" @click="stageDlg = false">
          取消
        </Button>
        <Button
          type="button"
          data-testid="user-stage-save-btn"
          :disabled="stageSubmitting"
          @click="saveStudentStage"
        >
          <Loader2 v-if="stageSubmitting" class="size-4 animate-spin" aria-hidden="true" />
          <span>{{ stageSubmitting ? '保存中...' : '确认调整' }}</span>
        </Button>
      </DialogFooter>
    </DialogContent>
  </Dialog>

  <WsConfirmDialog
    :open="statusConfirmOpen"
    :title="statusConfirmTitle"
    :description="statusConfirmDescription"
    :confirm-text="statusConfirmTarget && isEnabledFlag(statusConfirmTarget.status) ? '确认停用' : '确认启用'"
    cancel-text="取消"
    :variant="statusConfirmTarget && isEnabledFlag(statusConfirmTarget.status) ? 'destructive' : 'default'"
    :loading="statusUpdatingId !== null"
    @update:open="handleStatusConfirmOpenChange"
    @confirm="confirmToggleStatus"
  />
</template>

<script setup>
import { Loader2 } from 'lucide-vue-next'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { TableCell, TableHead, TableRow } from '@/components/ui/table'
import {
  WsConfirmDialog,
  WsDataTable,
  WsPagination,
  WsStatusBadge,
} from '@/components/workspace'
import {
  STAGE_OPTIONS,
  coachAuditBadgeClass,
  formatCoachAuditStatus,
  isEnabledFlag,
} from '../useUserListState'

const props = defineProps({
  state: { type: Object, required: true },
})

const {
  store,
  loading,
  table,
  query,
  stageDlg,
  stageSubmitting,
  stageForm,
  statusConfirmOpen,
  statusConfirmTarget,
  statusUpdatingId,
  statusConfirmTitle,
  statusConfirmDescription,
  isSelfUser,
  canAuditCoach,
  openLicensePreview,
  openCoachAuditDialog,
  openStageDialog,
  saveStudentStage,
  openStatusConfirm,
  handleStatusConfirmOpenChange,
  confirmToggleStatus,
  load,
} = props.state
</script>

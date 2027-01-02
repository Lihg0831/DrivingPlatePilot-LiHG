<template>
  <div class="space-y-6">
    <WsPageHeader
      title="账号管理"
      :description="pageDescription"
      :badge="store.isAdmin ? '全平台范围' : '本校范围'"
    >
      <template v-if="store.isSchool || store.isAdmin" #actions>
        <Button
          type="button"
          variant="outline"
          size="sm"
          data-testid="user-invite-codes-btn"
          @click="openInviteDrawer"
        >
          <KeyRound class="size-3.5" aria-hidden="true" />
          <span>教练邀请码</span>
        </Button>

        <Button
          type="button"
          variant="outline"
          size="sm"
          data-testid="user-export-btn"
          :disabled="exporting"
          @click="exportUsers"
        >
          <Loader2 v-if="exporting" class="size-3.5 animate-spin" aria-hidden="true" />
          <Download v-else class="size-3.5" aria-hidden="true" />
          <span>{{ exporting ? '导出中...' : '导出账号' }}</span>
        </Button>

        <Button
          type="button"
          variant="outline"
          size="sm"
          data-testid="user-add-coach-btn"
          @click="openCoach"
        >
          <UserCog class="size-3.5" aria-hidden="true" />
          <span>新增教练</span>
        </Button>

        <Button
          type="button"
          size="sm"
          data-testid="user-add-student-btn"
          @click="openStudent"
        >
          <UserPlus class="size-3.5" aria-hidden="true" />
          <span>新增学员</span>
        </Button>
      </template>
    </WsPageHeader>

    <WsFilterBar>
      <div class="flex flex-wrap items-center gap-2">
        <div role="group" aria-label="按角色筛选" class="flex flex-wrap items-center gap-1.5">
          <Button
            v-for="item in visibleRoleFilters"
            :key="item.testId"
            type="button"
            size="sm"
            :variant="query.roleCode === item.value && !query.auditStatus ? 'default' : 'outline'"
            :aria-pressed="query.roleCode === item.value && !query.auditStatus"
            :data-testid="item.testId"
            @click="selectRole(item.value)"
          >
            {{ item.label }}
          </Button>
        </div>

        <Button
          v-if="store.isAdmin || store.isSchool"
          type="button"
          size="sm"
          :variant="query.roleCode === 'COACH' && query.auditStatus === 'PENDING_REVIEW' ? 'default' : 'outline'"
          :aria-pressed="query.roleCode === 'COACH' && query.auditStatus === 'PENDING_REVIEW'"
          data-testid="filter-pending-coaches"
          @click="togglePendingCoachesFilter"
        >
          待审教练
        </Button>

        <div
          v-if="(store.isAdmin || store.isSchool) && query.roleCode === 'COACH'"
          role="group"
          aria-label="按教练审核状态筛选"
          class="flex flex-wrap items-center gap-1"
        >
          <Button
            v-for="opt in COACH_AUDIT_FILTERS"
            :key="opt.testId"
            type="button"
            size="sm"
            class="h-7 px-2 text-xs"
            :variant="query.auditStatus === opt.value ? 'secondary' : 'ghost'"
            :data-testid="opt.testId"
            @click="selectCoachAuditStatus(opt.value)"
          >
            {{ opt.label }}
          </Button>
        </div>
      </div>

      <template #actions>
        <form class="flex flex-wrap items-center gap-2" @submit.prevent="handleSearch">
          <div class="relative">
            <Search
              class="pointer-events-none absolute top-1/2 left-2.5 size-3.5 -translate-y-1/2 text-muted-foreground"
              aria-hidden="true"
            />
            <Input
              v-model="query.username"
              data-testid="user-search-input"
              aria-label="按用户名搜索"
              placeholder="按用户名搜索..."
              class="h-8 w-44 pl-8 sm:w-56"
            />
          </div>
          <Button
            type="submit"
            variant="outline"
            size="sm"
            data-testid="user-search-btn"
            :disabled="loading"
          >
            搜索
          </Button>
          <Button
            v-if="hasActiveFilter"
            type="button"
            variant="ghost"
            size="sm"
            data-testid="user-filter-reset"
            :disabled="loading"
            @click="resetFilters"
          >
            重置
          </Button>
        </form>
      </template>
    </WsFilterBar>

    <WsErrorBanner
      v-if="loadError"
      :message="loadError"
      :loading="loading"
      test-id="users-error"
      retry-test-id="users-retry"
      @retry="load()"
    />

    <UserTablePanel :state="state" />
    <UserFormDialogs :state="state" />
    <CoachAuditAndInviteDrawers :state="state" />
  </div>
</template>

<script setup>
import { onActivated, onBeforeUnmount, onDeactivated, onMounted } from 'vue'
import { Download, KeyRound, Loader2, Search, UserCog, UserPlus } from 'lucide-vue-next'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { WsErrorBanner, WsFilterBar, WsPageHeader } from '@/components/workspace'
import CoachAuditAndInviteDrawers from './components/CoachAuditAndInviteDrawers.vue'
import UserFormDialogs from './components/UserFormDialogs.vue'
import UserTablePanel from './components/UserTablePanel.vue'
import { COACH_AUDIT_FILTERS, useUserListState } from './useUserListState'

defineOptions({ name: 'WsUserList' })

const state = useUserListState()
const {
  store,
  loading,
  loadError,
  submitting,
  exporting,
  query,
  table,
  coachDlg,
  stuDlg,
  coachForm,
  stuForm,
  stageDlg,
  stageForm,
  statusConfirmOpen,
  coachAuditDlg,
  coachAuditForm,
  inviteDrawerOpen,
  inviteCodes,
  visibleRoleFilters,
  pageDescription,
  hasActiveFilter,
  load,
  selectRole,
  togglePendingCoachesFilter,
  selectCoachAuditStatus,
  handleSearch,
  resetFilters,
  openCoachAuditDialog,
  submitCoachAudit,
  openInviteDrawer,
  loadInviteCodes,
  createInviteCode,
  revokeInviteCode,
  openCoach,
  openStudent,
  openStageDialog,
  saveStudentStage,
  openStatusConfirm,
  confirmToggleStatus,
  saveCoach,
  saveStudent,
  exportUsers,
  handleMounted,
  handleActivated,
  handleDeactivated,
  handleBeforeUnmount,
} = state

onMounted(handleMounted)
onActivated(handleActivated)
onDeactivated(handleDeactivated)
onBeforeUnmount(handleBeforeUnmount)

defineExpose({
  openCoach,
  openStudent,
  openStageDialog,
  saveStudentStage,
  openCoachAuditDialog,
  submitCoachAudit,
  openInviteDrawer,
  loadInviteCodes,
  createInviteCode,
  revokeInviteCode,
  openStatusConfirm,
  confirmToggleStatus,
  saveCoach,
  saveStudent,
  exportUsers,
  selectRole,
  togglePendingCoachesFilter,
  selectCoachAuditStatus,
  handleSearch,
  resetFilters,
  coachDlg,
  stuDlg,
  stageDlg,
  stageForm,
  coachAuditDlg,
  coachAuditForm,
  inviteDrawerOpen,
  inviteCodes,
  statusConfirmOpen,
  coachForm,
  stuForm,
  submitting,
  table,
  loading,
  loadError,
  query,
  load,
})
</script>

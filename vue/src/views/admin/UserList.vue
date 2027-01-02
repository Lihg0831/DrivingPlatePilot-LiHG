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

    <Dialog v-model:open="coachDlg">
      <DialogContent class="max-w-[92vw] sm:max-w-xl max-h-[90vh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>新增教练</DialogTitle>
          <DialogDescription>
            创建教练登录账号并绑定所属驾校与执教资质信息。
          </DialogDescription>
        </DialogHeader>

        <form class="space-y-4" @submit.prevent="saveCoach">
          <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <div v-if="store.isAdmin" class="space-y-1.5">
              <Label for="coach-school-id">所属驾校 <span class="text-destructive">*</span></Label>
              <Select
                :model-value="coachForm.schoolId != null ? String(coachForm.schoolId) : ''"
                :disabled="schoolsLoading"
                @update:model-value="coachForm.schoolId = parseOptionalNumber($event)"
              >
                <SelectTrigger id="coach-school-id" class="w-full" data-testid="coach-field-schoolId">
                  <SelectValue :placeholder="schoolsLoading ? '加载驾校中...' : '请选择驾校'">
                    {{ selectedSchoolLabel(coachForm.schoolId) }}
                  </SelectValue>
                </SelectTrigger>
                <SelectContent>
                  <SelectItem
                    v-for="s in schoolOpts"
                    :key="s.id"
                    :value="String(s.id)"
                  >
                    {{ s.name }} (#{{ s.id }})
                  </SelectItem>
                </SelectContent>
              </Select>
            </div>
            <div class="space-y-1.5">
              <Label for="coach-nickname">昵称</Label>
              <Input
                id="coach-nickname"
                v-model="coachForm.nickname"
                data-testid="coach-field-nickname"
                placeholder="例如：张教练"
              />
            </div>
            <div class="space-y-1.5">
              <Label for="coach-username">用户名 <span class="text-destructive">*</span></Label>
              <Input
                id="coach-username"
                v-model="coachForm.username"
                autocomplete="off"
                data-testid="coach-field-username"
                placeholder="登录账号"
              />
            </div>
            <div class="space-y-1.5">
              <Label for="coach-password">密码 <span class="text-destructive">*</span></Label>
              <div class="relative">
                <Input
                  id="coach-password"
                  v-model="coachForm.password"
                  :type="showCoachPassword ? 'text' : 'password'"
                  autocomplete="new-password"
                  data-testid="coach-field-password"
                  class="pr-9"
                  placeholder="初始登录密码"
                />
                <button
                  type="button"
                  class="absolute inset-y-0 right-0 flex items-center px-2.5 text-muted-foreground hover:text-foreground cursor-pointer"
                  :aria-label="showCoachPassword ? '隐藏密码' : '显示密码'"
                  @click="showCoachPassword = !showCoachPassword"
                >
                  <EyeOff v-if="showCoachPassword" class="size-4" aria-hidden="true" />
                  <Eye v-else class="size-4" aria-hidden="true" />
                </button>
              </div>
            </div>
            <div class="space-y-1.5">
              <Label for="coach-phone">手机</Label>
              <Input
                id="coach-phone"
                v-model="coachForm.phone"
                data-testid="coach-field-phone"
                placeholder="联系电话"
              />
            </div>
            <div class="space-y-1.5">
              <Label for="coach-license">教练证号</Label>
              <Input
                id="coach-license"
                v-model="coachForm.licenseNo"
                data-testid="coach-field-licenseNo"
                placeholder="教练员证编号"
              />
            </div>
            <div class="space-y-1.5 sm:col-span-2">
              <Label for="coach-specialty">擅长科目</Label>
              <Input
                id="coach-specialty"
                v-model="coachForm.specialty"
                data-testid="coach-field-specialty"
                placeholder="例如：科目二倒车入库、坡道起步"
              />
            </div>
            <div class="space-y-1.5 sm:col-span-2">
              <Label for="coach-intro">个人简介</Label>
              <Textarea
                id="coach-intro"
                v-model="coachForm.intro"
                data-testid="coach-field-intro"
                placeholder="可选，教学经验或带教风格说明"
                rows="2"
              />
            </div>
          </div>

          <DialogFooter>
            <Button type="button" variant="outline" :disabled="submitting" @click="coachDlg = false">
              取消
            </Button>
            <Button type="submit" :disabled="submitting" data-testid="coach-save-btn">
              <Loader2 v-if="submitting" class="size-4 animate-spin" aria-hidden="true" />
              <span>{{ submitting ? '保存中...' : '保存教练' }}</span>
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>

    <Dialog v-model:open="stuDlg">
      <DialogContent class="max-w-[92vw] sm:max-w-xl max-h-[90vh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>新增学员</DialogTitle>
          <DialogDescription>
            创建学员账号并按需关联所属驾校与带教教练。
          </DialogDescription>
        </DialogHeader>

        <form class="space-y-4" @submit.prevent="saveStudent">
          <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <div v-if="store.isAdmin" class="space-y-1.5">
              <Label for="stu-school-id">所属驾校 <span class="text-destructive">*</span></Label>
              <Select
                :model-value="stuForm.schoolId != null ? String(stuForm.schoolId) : ''"
                :disabled="schoolsLoading"
                @update:model-value="handleStudentSchoolChange($event)"
              >
                <SelectTrigger id="stu-school-id" class="w-full" data-testid="student-field-schoolId">
                  <SelectValue :placeholder="schoolsLoading ? '加载驾校中...' : '请选择驾校'">
                    {{ selectedSchoolLabel(stuForm.schoolId) }}
                  </SelectValue>
                </SelectTrigger>
                <SelectContent>
                  <SelectItem
                    v-for="s in schoolOpts"
                    :key="s.id"
                    :value="String(s.id)"
                  >
                    {{ s.name }} (#{{ s.id }})
                  </SelectItem>
                </SelectContent>
              </Select>
            </div>
            <div class="space-y-1.5">
              <Label for="stu-coach-id">绑定教练</Label>
              <Select
                :model-value="stuForm.coachId != null ? String(stuForm.coachId) : NO_COACH_VALUE"
                :disabled="coachesLoading"
                @update:model-value="handleStudentCoachChange($event)"
              >
                <SelectTrigger id="stu-coach-id" class="w-full" data-testid="student-field-coachId">
                  <SelectValue :placeholder="coachesLoading ? '加载教练中...' : '可选，暂不绑定'">
                    {{ selectedCoachLabel(stuForm.coachId) }}
                  </SelectValue>
                </SelectTrigger>
                <SelectContent>
                  <SelectItem :value="NO_COACH_VALUE">暂不绑定教练</SelectItem>
                  <SelectItem
                    v-for="c in coachOpts"
                    :key="c.coachId"
                    :value="String(c.coachId)"
                  >
                    {{ c.nickname || c.username || `教练 #${c.coachId}` }}（{{ c.username || `#${c.coachId}` }}）
                  </SelectItem>
                </SelectContent>
              </Select>
            </div>
            <div class="space-y-1.5">
              <Label for="stu-username">用户名 <span class="text-destructive">*</span></Label>
              <Input
                id="stu-username"
                v-model="stuForm.username"
                autocomplete="off"
                data-testid="student-field-username"
                placeholder="登录账号"
              />
            </div>
            <div class="space-y-1.5">
              <Label for="stu-password">密码 <span class="text-destructive">*</span></Label>
              <div class="relative">
                <Input
                  id="stu-password"
                  v-model="stuForm.password"
                  :type="showStuPassword ? 'text' : 'password'"
                  autocomplete="new-password"
                  data-testid="student-field-password"
                  class="pr-9"
                  placeholder="初始登录密码"
                />
                <button
                  type="button"
                  class="absolute inset-y-0 right-0 flex items-center px-2.5 text-muted-foreground hover:text-foreground cursor-pointer"
                  :aria-label="showStuPassword ? '隐藏密码' : '显示密码'"
                  @click="showStuPassword = !showStuPassword"
                >
                  <EyeOff v-if="showStuPassword" class="size-4" aria-hidden="true" />
                  <Eye v-else class="size-4" aria-hidden="true" />
                </button>
              </div>
            </div>
            <div class="space-y-1.5">
              <Label for="stu-nickname">昵称</Label>
              <Input
                id="stu-nickname"
                v-model="stuForm.nickname"
                data-testid="student-field-nickname"
                placeholder="学员姓名或昵称"
              />
            </div>
            <div class="space-y-1.5">
              <Label for="stu-phone">手机</Label>
              <Input
                id="stu-phone"
                v-model="stuForm.phone"
                data-testid="student-field-phone"
                placeholder="联系电话"
              />
            </div>
            <div class="space-y-1.5 sm:col-span-2">
              <Label for="stu-id-card">身份证号</Label>
              <Input
                id="stu-id-card"
                v-model="stuForm.idCardNo"
                data-testid="student-field-idCardNo"
                placeholder="可选，用于报名及考务建档"
              />
            </div>
          </div>

          <DialogFooter>
            <Button type="button" variant="outline" :disabled="submitting" @click="stuDlg = false">
              取消
            </Button>
            <Button type="submit" :disabled="submitting" data-testid="student-save-btn">
              <Loader2 v-if="submitting" class="size-4 animate-spin" aria-hidden="true" />
              <span>{{ submitting ? '保存中...' : '保存学员' }}</span>
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>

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

    <!-- 教练入驻审核弹窗 -->
    <Dialog v-model:open="coachAuditDlg">
      <DialogContent class="max-w-[92vw] sm:max-w-lg">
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
            <div v-if="coachAuditTarget.licenseAttachmentUrl" class="pt-2 border-t border-border/70 space-y-1.5">
              <div class="flex items-center justify-between gap-2">
                <span class="text-muted-foreground">教练证附件</span>
                <button
                  type="button"
                  data-testid="coach-audit-license-zoom"
                  class="text-[11px] font-medium text-primary hover:underline cursor-pointer"
                  @click="openLicensePreview(coachAuditTarget.licenseAttachmentUrl)"
                >
                  查看大图
                </button>
              </div>
              <button
                type="button"
                class="block overflow-hidden rounded-lg border border-border bg-white cursor-zoom-in"
                @click="openLicensePreview(coachAuditTarget.licenseAttachmentUrl)"
              >
                <img
                  :src="coachAuditTarget.licenseAttachmentUrl"
                  alt="教练证附件"
                  data-testid="coach-audit-license-thumb"
                  class="max-h-40 w-full object-contain"
                />
              </button>
            </div>
          </div>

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

    <Teleport v-if="licensePreviewUrl && canTeleport" to="body">
      <div
        data-ws-portal
        data-testid="coach-license-lightbox"
        role="dialog"
        aria-modal="true"
        aria-label="教练证附件预览"
        class="fixed inset-0 z-[2700] flex items-center justify-center bg-slate-950/80 p-4"
        @click.self="closeLicensePreview"
      >
        <div class="relative max-w-[92vw] max-h-[88vh]">
          <img
            :src="licensePreviewUrl"
            alt="教练证附件大图"
            class="max-w-[90vw] max-h-[84vh] rounded-xl object-contain shadow-2xl bg-white"
          />
          <button
            type="button"
            aria-label="关闭预览"
            class="absolute -top-3 -right-3 size-8 rounded-full bg-slate-900/90 text-white text-sm font-bold shadow-lg hover:bg-slate-800 cursor-pointer"
            @click="closeLicensePreview"
          >
            ✕
          </button>
        </div>
      </div>
    </Teleport>
  </div>
</template>

<script setup>
import { computed, onActivated, onBeforeUnmount, onDeactivated, onMounted, reactive, ref } from 'vue'
import { Copy, Download, Eye, EyeOff, KeyRound, Loader2, Search, UserCog, UserPlus } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import {
  coachAudit,
  coachOptions,
  reportExportUsers,
  rosterLearningStage,
  schoolInviteCodeCreate,
  schoolInviteCodeRevoke,
  schoolInviteCodes,
  schoolsPage,
  userCreateCoach,
  userCreateStudent,
  usersPage,
  userStatus,
} from '@/api/biz'
import { isHandledApiError } from '@/api/request'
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
import { TableCell, TableHead, TableRow } from '@/components/ui/table'
import { Textarea } from '@/components/ui/textarea'
import {
  WsConfirmDialog,
  WsDataTable,
  WsErrorBanner,
  WsFilterBar,
  WsPageHeader,
  WsPagination,
  WsStatusBadge,
} from '@/components/workspace'
import { useUserStore } from '@/stores/user'
import { downloadBlob } from '@/utils/download'

defineOptions({ name: 'WsUserList' })

const ROLE_FILTERS = [
  { value: '', label: '全部', testId: 'role-filter-ALL' },
  { value: 'ADMIN', label: '管理员', testId: 'role-filter-ADMIN' },
  { value: 'SCHOOL', label: '驾校', testId: 'role-filter-SCHOOL' },
  { value: 'COACH', label: '教练', testId: 'role-filter-COACH' },
  { value: 'STUDENT', label: '学员', testId: 'role-filter-STUDENT' },
]

const COACH_AUDIT_FILTERS = [
  { value: '', label: '全部状态', testId: 'coach-audit-filter-ALL' },
  { value: 'PENDING_REVIEW', label: '待审核', testId: 'coach-audit-filter-PENDING_REVIEW' },
  { value: 'APPROVED', label: '已通过', testId: 'coach-audit-filter-APPROVED' },
  { value: 'REJECTED', label: '已驳回', testId: 'coach-audit-filter-REJECTED' },
]

const STAGE_OPTIONS = [
  { value: 1, label: '科目一' },
  { value: 2, label: '科目二' },
  { value: 3, label: '科目三' },
  { value: 4, label: '科目四' },
  { value: 5, label: '已结业' },
]

const NO_COACH_VALUE = '__NONE__'

function isEnabledFlag(val) {
  if (typeof val === 'string') {
    const normalized = val.trim().toLowerCase()
    return Boolean(normalized) && normalized !== '0' && normalized !== 'false' && normalized !== 'disabled'
  }
  return Boolean(val)
}

function createCoachDefaults(schoolId) {
  return {
    schoolId,
    username: '',
    password: '',
    phone: '',
    nickname: '',
    licenseNo: '',
    specialty: '',
    intro: '',
  }
}

function createStudentDefaults(schoolId) {
  return {
    schoolId,
    coachId: null,
    username: '',
    password: '',
    phone: '',
    nickname: '',
    idCardNo: '',
  }
}

function parseOptionalNumber(val) {
  if (val === '' || val === null || val === undefined) return undefined
  const num = Number(val)
  return Number.isFinite(num) ? num : undefined
}

function parseNullableNumber(val) {
  if (val === '' || val === null || val === undefined) return null
  const num = Number(val)
  return Number.isFinite(num) ? num : null
}

function formatCoachAuditStatus(raw) {
  const val = String(raw || '').trim().toUpperCase()
  if (val === 'PENDING_REVIEW') return '待审核'
  if (val === 'REJECTED') return '已驳回'
  if (val === 'APPROVED') return '已通过'
  return raw || '—'
}

function coachAuditBadgeClass(raw) {
  const val = String(raw || '').trim().toUpperCase()
  if (val === 'PENDING_REVIEW') {
    return 'border-amber-200 bg-amber-50 text-amber-800 dark:border-amber-800 dark:bg-amber-950/70 dark:text-amber-200'
  }
  if (val === 'REJECTED') {
    return 'border-red-200 bg-red-50 text-red-700 dark:border-red-800 dark:bg-red-950/70 dark:text-red-200'
  }
  return 'border-emerald-200 bg-emerald-50 text-emerald-800 dark:border-emerald-800 dark:bg-emerald-950/70 dark:text-emerald-200'
}

function expireDaysLabel(days) {
  const n = Number(days)
  if (!n) return '长期有效'
  return `${n} 天内有效`
}

function inviteStatusLabel(item) {
  if (Number(item?.status) !== 1) return '已作废'
  if (item?.maxUses != null && Number(item?.usedCount || 0) >= Number(item.maxUses)) return '已用完'
  if (item?.expiresAt) {
    const expMs = new Date(String(item.expiresAt).replace(' ', 'T')).getTime()
    if (!Number.isNaN(expMs) && expMs < Date.now()) return '已过期'
  }
  return '有效'
}

function inviteStatusClass(item) {
  const label = inviteStatusLabel(item)
  if (label === '有效') return 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300'
  if (label === '已用完') return 'bg-amber-50 text-amber-700 dark:bg-amber-950/60 dark:text-amber-300'
  return 'bg-zinc-100 text-zinc-600 dark:bg-zinc-800 dark:text-zinc-300'
}

const store = useUserStore()
const loading = ref(false)
const refreshing = ref(false)
const loadError = ref('')
const submitting = ref(false)
const exporting = ref(false)
const showCoachPassword = ref(false)
const showStuPassword = ref(false)
const query = reactive({ current: 1, size: 10, roleCode: '', username: '', auditStatus: '' })
const table = reactive({ records: [], total: 0 })
const coachDlg = ref(false)
const stuDlg = ref(false)
const coachForm = reactive(createCoachDefaults(1))
const stuForm = reactive(createStudentDefaults(1))
const schoolOpts = ref([])
const schoolsLoading = ref(false)
const coachOpts = ref([])
const coachesLoading = ref(false)
const stageDlg = ref(false)
const stageSubmitting = ref(false)
const stageForm = reactive({ userId: null, studentRowId: null, nickname: '', username: '', stage: 1 })
const statusConfirmOpen = ref(false)
const statusConfirmTarget = ref(null)
const statusUpdatingId = ref(null)

// 教练审核弹窗状态
const coachAuditDlg = ref(false)
const coachAuditTarget = ref(null)
const coachAuditSubmitting = ref(false)
const coachAuditForm = reactive({ decision: 'APPROVE', remark: '' })
const licensePreviewUrl = ref('')
const canTeleport = typeof document !== 'undefined' && !!document.body

function handleLicensePreviewKeydown(event) {
  if (licensePreviewUrl.value && event.key === 'Escape') {
    event.preventDefault()
    closeLicensePreview()
  }
}

function openLicensePreview(url) {
  if (!url) return
  licensePreviewUrl.value = url
  if (typeof window !== 'undefined') {
    window.addEventListener('keydown', handleLicensePreviewKeydown)
  }
}

function closeLicensePreview() {
  licensePreviewUrl.value = ''
  if (typeof window !== 'undefined') {
    window.removeEventListener('keydown', handleLicensePreviewKeydown)
  }
}

// 驾校教练邀请码抽屉状态
const inviteDrawerOpen = ref(false)
const inviteSchoolId = ref(null)
const inviteCodes = ref([])
const inviteLoading = ref(false)
const inviteCreating = ref(false)
const inviteRevokingId = ref(null)
const inviteCreateForm = reactive({ maxUses: 20, expireDays: 30 })

let latestLoadId = 0
let latestCoachOptsId = 0
let pendingForegroundLoads = 0
let pendingBackgroundLoads = 0
let hasLoadedOnce = false
let disposed = false

const visibleRoleFilters = computed(() =>
  store.isAdmin
    ? ROLE_FILTERS
    : ROLE_FILTERS.filter((item) => item.value !== 'ADMIN' && item.value !== 'SCHOOL'),
)

const statusConfirmTitle = computed(() => {
  const target = statusConfirmTarget.value
  if (!target) return '确认操作'
  return isEnabledFlag(target.status) ? '确认停用账号' : '确认启用账号'
})

const statusConfirmDescription = computed(() => {
  const target = statusConfirmTarget.value
  if (!target) return ''
  const label = target.nickname || target.username || `#${target.id}`
  return isEnabledFlag(target.status)
    ? `停用「${label}」后将立即失效其登录会话，是否继续？`
    : `启用「${label}」后将恢复该账号登录与使用权限，是否继续？`
})

function isSelfUser(row) {
  return store.user?.id != null && Number(row?.id) === Number(store.user.id)
}

function canAuditCoach(row) {
  if (!(store.isAdmin || store.isSchool)) return false
  if (row?.roleCode !== 'COACH') return false
  const auditStatus = String(row?.auditStatus || '').trim().toUpperCase()
  return (auditStatus === 'PENDING_REVIEW' || auditStatus === 'REJECTED') && Boolean(row?.coachId || row?.id)
}

function selectedSchoolLabel(schoolId) {
  if (schoolId == null || schoolId === '') return ''
  const match = schoolOpts.value.find((s) => Number(s.id) === Number(schoolId))
  return match ? `${match.name} (#${match.id})` : `驾校 #${schoolId}`
}

function selectedCoachLabel(coachId) {
  if (coachId == null || coachId === '') return '暂不绑定教练'
  const match = coachOpts.value.find((c) => Number(c.coachId) === Number(coachId))
  return match ? `${match.nickname || match.username}（${match.username || `#${match.coachId}`}）` : `教练 #${coachId}`
}

async function loadSchoolOptions() {
  if (!store.isAdmin || schoolsLoading.value) return
  schoolsLoading.value = true
  try {
    const res = await schoolsPage({ current: 1, size: 200 })
    if (!disposed) {
      schoolOpts.value = Array.isArray(res?.records) ? res.records : []
    }
  } catch {
    if (!disposed) {
      schoolOpts.value = []
    }
  } finally {
    if (!disposed) schoolsLoading.value = false
  }
}

async function loadCoachOptionsForSchool(schoolId) {
  const reqId = ++latestCoachOptsId
  coachesLoading.value = true
  try {
    const params = store.isAdmin && schoolId ? { schoolId } : undefined
    const res = await coachOptions(params)
    if (!disposed && reqId === latestCoachOptsId) {
      coachOpts.value = Array.isArray(res) ? res : []
    }
  } catch {
    if (!disposed && reqId === latestCoachOptsId) {
      coachOpts.value = []
    }
  } finally {
    if (!disposed && reqId === latestCoachOptsId) {
      coachesLoading.value = false
    }
  }
}

function handleStudentSchoolChange(val) {
  stuForm.schoolId = parseOptionalNumber(val)
  stuForm.coachId = null
  void loadCoachOptionsForSchool(stuForm.schoolId)
}

function handleStudentCoachChange(val) {
  stuForm.coachId = val === NO_COACH_VALUE ? null : parseNullableNumber(val)
}

const pageDescription = computed(() =>
  store.isAdmin
    ? '管理全平台管理员、驾校、教练与学员账号，支持角色筛选、待审教练审批与邀请码管理。'
    : '管理本校教练与学员账号，支持待审教练审批、教练邀请码管理与用户名检索。',
)

const hasActiveFilter = computed(() => Boolean(query.roleCode || query.username.trim() || query.auditStatus))

async function load({ background = false } = {}) {
  const loadId = ++latestLoadId
  if (background) {
    pendingBackgroundLoads += 1
    refreshing.value = true
  } else {
    pendingForegroundLoads += 1
    loading.value = true
    loadError.value = ''
  }

  try {
    const params = { current: query.current, size: query.size }
    if (query.roleCode) params.roleCode = query.roleCode
    const trimmedUsername = query.username.trim()
    if (trimmedUsername) params.username = trimmedUsername
    if (query.auditStatus) params.auditStatus = query.auditStatus

    const res = await usersPage(params)
    if (!disposed && loadId === latestLoadId) {
      table.records = Array.isArray(res?.records) ? res.records : []
      table.total = Number(res?.total || 0)
      hasLoadedOnce = true
      loadError.value = ''
    }
  } catch (e) {
    if (!disposed && loadId === latestLoadId && !background) {
      loadError.value = e?.message || '账号列表加载失败，请重试'
    }
  } finally {
    if (background) {
      pendingBackgroundLoads = Math.max(0, pendingBackgroundLoads - 1)
      if (!disposed && pendingBackgroundLoads === 0) refreshing.value = false
    } else {
      pendingForegroundLoads = Math.max(0, pendingForegroundLoads - 1)
      if (!disposed && pendingForegroundLoads === 0) loading.value = false
    }
  }
}

function selectRole(roleCode) {
  query.roleCode = roleCode
  if (roleCode !== 'COACH') {
    query.auditStatus = ''
  }
  query.current = 1
  void load()
}

function togglePendingCoachesFilter() {
  if (query.roleCode === 'COACH' && query.auditStatus === 'PENDING_REVIEW') {
    query.auditStatus = ''
  } else {
    query.roleCode = 'COACH'
    query.auditStatus = 'PENDING_REVIEW'
  }
  query.current = 1
  void load()
}

function selectCoachAuditStatus(status) {
  query.roleCode = 'COACH'
  query.auditStatus = status
  query.current = 1
  void load()
}

function handleSearch() {
  query.current = 1
  void load()
}

function resetFilters() {
  query.roleCode = ''
  query.username = ''
  query.auditStatus = ''
  query.current = 1
  void load()
}

function openCoachAuditDialog(row) {
  if (!row) return
  coachAuditTarget.value = row
  coachAuditForm.decision = 'APPROVE'
  coachAuditForm.remark = row.auditRemark || ''
  coachAuditDlg.value = true
}

async function submitCoachAudit() {
  const target = coachAuditTarget.value
  if (!target || coachAuditSubmitting.value) return
  const remark = String(coachAuditForm.remark || '').trim()
  if (coachAuditForm.decision === 'REJECT' && !remark) {
    ElMessage.warning('请填写驳回原因')
    return
  }
  const targetCoachId = target.coachId ?? target.id
  coachAuditSubmitting.value = true
  try {
    await coachAudit(targetCoachId, {
      decision: coachAuditForm.decision,
      remark: remark || undefined,
    })
    if (disposed) return
    ElMessage.success(coachAuditForm.decision === 'APPROVE' ? '已审核通过并激活教练账号' : '已驳回教练入驻申请')
    coachAuditDlg.value = false
    coachAuditTarget.value = null
    await load()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '教练审核提交失败')
    }
  } finally {
    coachAuditSubmitting.value = false
  }
}

async function openInviteDrawer() {
  inviteDrawerOpen.value = true
  if (store.isAdmin) {
    if (!schoolOpts.value.length) {
      await loadSchoolOptions()
    }
    if (!inviteSchoolId.value) {
      inviteSchoolId.value = store.user?.schoolId || schoolOpts.value[0]?.id || null
    }
  } else {
    inviteSchoolId.value = store.user?.schoolId || null
  }
  await loadInviteCodes()
}

function handleInviteSchoolChange(val) {
  inviteSchoolId.value = parseOptionalNumber(val) ?? null
  void loadInviteCodes()
}

async function loadInviteCodes() {
  if (inviteLoading.value) return
  inviteLoading.value = true
  try {
    const params = store.isAdmin && inviteSchoolId.value ? { schoolId: inviteSchoolId.value } : undefined
    const res = await schoolInviteCodes(params)
    if (!disposed) {
      inviteCodes.value = Array.isArray(res) ? res : (Array.isArray(res?.records) ? res.records : [])
    }
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '邀请码加载失败')
    }
  } finally {
    if (!disposed) inviteLoading.value = false
  }
}

async function createInviteCode() {
  if (inviteCreating.value) return
  if (store.isAdmin && !inviteSchoolId.value) {
    ElMessage.warning('请先选择目标驾校')
    return
  }
  inviteCreating.value = true
  try {
    const payload = {
      maxUses: Math.max(1, Number(inviteCreateForm.maxUses) || 20),
    }
    if (store.isAdmin && inviteSchoolId.value) {
      payload.schoolId = inviteSchoolId.value
    }
    if (Number(inviteCreateForm.expireDays) > 0) {
      payload.expireDays = Number(inviteCreateForm.expireDays)
    }
    const created = await schoolInviteCodeCreate(payload)
    if (disposed) return
    ElMessage.success(created?.code ? `已生成邀请码：${created.code}` : '邀请码已生成')
    await loadInviteCodes()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '生成邀请码失败')
    }
  } finally {
    inviteCreating.value = false
  }
}

async function copyInviteCode(code) {
  if (!code) return
  try {
    if (typeof navigator !== 'undefined' && navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(code)
    }
    ElMessage.success(`已复制邀请码 ${code}`)
  } catch {
    ElMessage.warning('复制失败，请手动选中复制')
  }
}

async function revokeInviteCode(item) {
  if (!item?.id || inviteRevokingId.value !== null) return
  inviteRevokingId.value = item.id
  try {
    await schoolInviteCodeRevoke(item.id)
    if (disposed) return
    ElMessage.success('邀请码已作废')
    await loadInviteCodes()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '作废邀请码失败')
    }
  } finally {
    inviteRevokingId.value = null
  }
}

function openCoach() {
  Object.assign(coachForm, createCoachDefaults(store.user?.schoolId || 1))
  showCoachPassword.value = false
  coachDlg.value = true
  if (store.isAdmin) {
    void loadSchoolOptions()
  }
}

function openStudent() {
  const defaultSchoolId = store.user?.schoolId || 1
  Object.assign(stuForm, createStudentDefaults(defaultSchoolId))
  showStuPassword.value = false
  stuDlg.value = true
  if (store.isAdmin) {
    void loadSchoolOptions()
  }
  void loadCoachOptionsForSchool(defaultSchoolId)
}

function openStageDialog(row) {
  if (!row?.studentRowId) return
  stageForm.userId = row.id
  stageForm.studentRowId = row.studentRowId
  stageForm.nickname = row.nickname || ''
  stageForm.username = row.username || ''
  stageForm.stage = Number(row.learningStage || 1)
  stageDlg.value = true
}

async function saveStudentStage() {
  if (stageSubmitting.value || !stageForm.studentRowId) return
  stageSubmitting.value = true
  try {
    await rosterLearningStage(stageForm.studentRowId, stageForm.stage)
    if (disposed) return
    ElMessage.success('学车阶段已更新')
    stageDlg.value = false
    await load()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '学车阶段更新失败')
    }
  } finally {
    stageSubmitting.value = false
  }
}

function openStatusConfirm(row) {
  if (!store.isAdmin || !row || isSelfUser(row) || statusUpdatingId.value !== null) return
  statusConfirmTarget.value = row
  statusConfirmOpen.value = true
}

function handleStatusConfirmOpenChange(nextOpen) {
  if (statusUpdatingId.value !== null && !nextOpen) return
  statusConfirmOpen.value = Boolean(nextOpen)
  if (!nextOpen) {
    statusConfirmTarget.value = null
  }
}

async function confirmToggleStatus() {
  const target = statusConfirmTarget.value
  if (!target || statusUpdatingId.value !== null) return
  const nextStatus = isEnabledFlag(target.status) ? 0 : 1
  statusUpdatingId.value = target.id
  try {
    await userStatus(target.id, nextStatus)
    if (disposed) return
    ElMessage.success(nextStatus === 1 ? '已启用' : '已停用')
    statusConfirmOpen.value = false
    statusConfirmTarget.value = null
    await load()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '状态更新失败')
    }
  } finally {
    statusUpdatingId.value = null
  }
}

async function saveCoach() {
  if (submitting.value) return
  if (store.isAdmin && !parseOptionalNumber(coachForm.schoolId)) {
    ElMessage.warning('请选择所属驾校')
    return
  }
  if (!String(coachForm.username || '').trim()) {
    ElMessage.warning('请填写用户名')
    return
  }
  if (!String(coachForm.password || '').trim()) {
    ElMessage.warning('请填写密码')
    return
  }
  submitting.value = true
  try {
    await userCreateCoach({
      ...coachForm,
      schoolId: parseOptionalNumber(coachForm.schoolId),
    })
    if (disposed) return
    ElMessage.success('已创建')
    coachDlg.value = false
    await load()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '教练创建失败')
    }
  } finally {
    submitting.value = false
  }
}

async function saveStudent() {
  if (submitting.value) return
  if (store.isAdmin && !parseOptionalNumber(stuForm.schoolId)) {
    ElMessage.warning('请选择所属驾校')
    return
  }
  if (!String(stuForm.username || '').trim()) {
    ElMessage.warning('请填写用户名')
    return
  }
  if (!String(stuForm.password || '').trim()) {
    ElMessage.warning('请填写密码')
    return
  }
  submitting.value = true
  try {
    await userCreateStudent({
      ...stuForm,
      schoolId: parseOptionalNumber(stuForm.schoolId),
      coachId: parseNullableNumber(stuForm.coachId),
    })
    if (disposed) return
    ElMessage.success('已创建')
    stuDlg.value = false
    await load()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '学员创建失败')
    }
  } finally {
    submitting.value = false
  }
}

async function exportUsers() {
  if (exporting.value) return
  exporting.value = true
  try {
    const blob = await reportExportUsers()
    if (disposed) return
    downloadBlob(blob, 'users.csv')
    ElMessage.success('导出已开始')
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '导出失败')
    }
  } finally {
    exporting.value = false
  }
}

onMounted(() => {
  disposed = false
  void load()
})

onActivated(() => {
  if (!disposed && hasLoadedOnce && !loadError.value) {
    void load({ background: true })
  }
})

onDeactivated(() => {
  coachDlg.value = false
  stuDlg.value = false
  stageDlg.value = false
  coachAuditDlg.value = false
  inviteDrawerOpen.value = false
  statusConfirmOpen.value = false
  closeLicensePreview()
})

onBeforeUnmount(() => {
  disposed = true
  latestLoadId += 1
  closeLicensePreview()
})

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

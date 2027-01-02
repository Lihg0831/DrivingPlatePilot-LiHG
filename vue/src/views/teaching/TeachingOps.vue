<template>
  <div class="space-y-6">
    <WsPageHeader
      title="排班与车队"
      :description="pageDescription"
      :badge="roleScopeBadge"
    >
      <template #actions>
        <Button
          type="button"
          variant="outline"
          size="sm"
          data-testid="teaching-ops-refresh-btn"
          :disabled="refreshing"
          @click="refreshActiveTab"
        >
          <RefreshCw class="size-3.5" :class="{ 'animate-spin': refreshing }" aria-hidden="true" />
          <span>刷新</span>
        </Button>
      </template>
    </WsPageHeader>

    <Tabs v-model="activeTab" class="space-y-4">
      <TabsList class="grid w-full max-w-xl" :class="canManageFleet ? 'grid-cols-3' : 'grid-cols-2'">
        <TabsTrigger value="schedules" data-testid="tab-schedules">
          教练排班与请假
        </TabsTrigger>
        <TabsTrigger value="vehicles" data-testid="tab-vehicles">
          教练车台账
        </TabsTrigger>
        <TabsTrigger v-if="canManageFleet" value="policy" data-testid="tab-exam-policy">
          162 学时策略
        </TabsTrigger>
      </TabsList>

      <!-- Tab 1: 教练周排班与请假审批 -->
      <TabsContent value="schedules" class="space-y-5">
        <section
          data-testid="weekly-schedule-panel"
          class="rounded-xl border border-border bg-card p-4 sm:p-5 space-y-4"
        >
          <div class="flex flex-wrap items-center justify-between gap-3">
            <div>
              <h2 class="text-sm font-semibold text-foreground">教练周排班模板</h2>
              <p class="text-xs text-muted-foreground">
                未配置排班的教练默认按 08:00–20:00 接单；配置后学员仅可预约排班窗口内的空闲时段。
              </p>
            </div>
            <div class="flex flex-wrap items-center gap-2">
              <Select
                v-if="canManageFleet && coaches.length > 0"
                :model-value="selectedCoachId ? String(selectedCoachId) : ''"
                @update:model-value="handleCoachChange(Number($event))"
              >
                <SelectTrigger class="h-8 w-44 text-xs" data-testid="schedule-coach-select">
                  <SelectValue placeholder="选择教练" />
                </SelectTrigger>
                <SelectContent>
                  <SelectItem v-for="c in coaches" :key="c.coachId" :value="String(c.coachId)">
                    {{ c.nickname || c.username || `教练#${c.coachId}` }}
                  </SelectItem>
                </SelectContent>
              </Select>

              <Button
                type="button"
                variant="outline"
                size="sm"
                data-testid="add-schedule-slot-btn"
                @click="addScheduleRow"
              >
                <Plus class="size-3.5" aria-hidden="true" />
                <span>新增时段</span>
              </Button>

              <Button
                type="button"
                size="sm"
                data-testid="save-schedules-btn"
                :disabled="scheduleSaving"
                @click="saveSchedules"
              >
                <Loader2 v-if="scheduleSaving" class="size-3.5 animate-spin" aria-hidden="true" />
                <Save v-else class="size-3.5" aria-hidden="true" />
                <span>保存排班</span>
              </Button>
            </div>
          </div>

          <WsErrorBanner
            v-if="scheduleError"
            :message="scheduleError"
            :loading="scheduleLoading"
            test-id="schedule-error"
            @retry="loadSchedules()"
          />

          <div
            v-if="scheduleRows.length === 0 && !scheduleLoading"
            data-testid="schedule-empty-hint"
            class="rounded-lg border border-dashed border-border px-4 py-6 text-center text-xs text-muted-foreground"
          >
            当前暂未配置自定义周排班（系统按默认 08:00–20:00 放行预约），可点击「新增时段」自定义每日带教窗口。
          </div>

          <div v-else class="space-y-2">
            <div
              v-for="(slot, idx) in scheduleRows"
              :key="idx"
              data-testid="schedule-slot-row"
              class="grid grid-cols-2 gap-2 rounded-lg border border-border/80 bg-muted/20 p-2.5 sm:grid-cols-12 sm:items-center"
            >
              <div class="sm:col-span-2">
                <select
                  v-model.number="slot.dayOfWeek"
                  aria-label="星期"
                  class="h-8 w-full rounded-md border border-input bg-background px-2 text-xs text-foreground"
                >
                  <option v-for="d in DAY_OPTIONS" :key="d.value" :value="d.value">
                    {{ d.label }}
                  </option>
                </select>
              </div>
              <div class="sm:col-span-3">
                <input
                  v-model="slot.startTime"
                  type="time"
                  aria-label="开始时间"
                  class="h-8 w-full rounded-md border border-input bg-background px-2 text-xs tabular-nums text-foreground"
                />
              </div>
              <div class="sm:col-span-3">
                <input
                  v-model="slot.endTime"
                  type="time"
                  aria-label="结束时间"
                  class="h-8 w-full rounded-md border border-input bg-background px-2 text-xs tabular-nums text-foreground"
                />
              </div>
              <div class="sm:col-span-2">
                <select
                  v-model.number="slot.slotMinutes"
                  aria-label="单节时长"
                  class="h-8 w-full rounded-md border border-input bg-background px-2 text-xs text-foreground"
                >
                  <option v-for="m in DURATION_OPTIONS" :key="m" :value="m">
                    {{ m }} 分钟/节
                  </option>
                </select>
              </div>
              <div class="col-span-2 flex items-center justify-end gap-2 sm:col-span-2">
                <label class="inline-flex items-center gap-1 text-xs text-muted-foreground cursor-pointer">
                  <input
                    type="checkbox"
                    :checked="slot.enabled !== 0"
                    @change="slot.enabled = $event.target.checked ? 1 : 0"
                  />
                  <span>启用</span>
                </label>
                <Button
                  type="button"
                  variant="ghost"
                  size="sm"
                  class="h-7 px-2 text-xs text-destructive hover:bg-destructive/10 hover:text-destructive"
                  @click="removeScheduleRow(idx)"
                >
                  删除
                </Button>
              </div>
            </div>
          </div>
        </section>

        <!-- 请假与调休列表 -->
        <section
          data-testid="coach-leave-panel"
          class="rounded-xl border border-border bg-card p-4 sm:p-5 space-y-4"
        >
          <div class="flex flex-wrap items-center justify-between gap-2">
            <div>
              <h2 class="text-sm font-semibold text-foreground">教练请假与调休屏蔽</h2>
              <p class="text-xs text-muted-foreground">
                批准请假后自动阻断该区间新约车，并向已受影响预约的学员推送站内改约提醒。
              </p>
            </div>
            <div class="flex flex-wrap items-center gap-2">
              <div role="group" aria-label="按请假状态筛选" class="flex flex-wrap items-center gap-1">
                <Button
                  v-for="st in LEAVE_STATUS_FILTERS"
                  :key="st.value || 'ALL'"
                  type="button"
                  size="sm"
                  class="h-7 px-2 text-xs"
                  :variant="leaveStatusFilter === st.value ? 'default' : 'outline'"
                  @click="leaveStatusFilter = st.value; loadLeaves()"
                >
                  {{ st.label }}
                </Button>
              </div>
              <Button
                type="button"
                size="sm"
                data-testid="open-leave-dlg-btn"
                @click="openLeaveDialog"
              >
                <CalendarOff class="size-3.5" aria-hidden="true" />
                <span>{{ store.isCoach ? '提交请假' : '登记请假' }}</span>
              </Button>
            </div>
          </div>

          <WsErrorBanner
            v-if="leaveError"
            :message="leaveError"
            :loading="leaveLoading"
            test-id="leave-error"
            @retry="loadLeaves()"
          />

          <WsDataTable
            data-testid="coach-leaves-table"
            aria-label="教练请假列表"
            min-width="680px"
            :loading="leaveLoading"
            :empty="!leaveLoading && leaves.length === 0"
            empty-title="暂无教练请假记录"
            empty-description="教练提交请假申请或驾校代登记调休后将在此展示。"
          >
            <template #header>
              <TableRow>
                <TableHead class="w-28">教练</TableHead>
                <TableHead class="min-w-48">请假时间段</TableHead>
                <TableHead class="min-w-40">事由与备注</TableHead>
                <TableHead class="w-24">状态</TableHead>
                <TableHead class="w-40 text-right ws-sticky-action">操作</TableHead>
              </TableRow>
            </template>

            <TableRow v-for="row in leaves" :key="row.id">
              <TableCell class="text-xs font-medium text-foreground whitespace-nowrap">
                {{ coachNameById(row.coachId) }}
              </TableCell>
              <TableCell class="text-xs text-muted-foreground tabular-nums">
                <div>{{ formatDateTime(row.leaveStart) }}</div>
                <div>至 {{ formatDateTime(row.leaveEnd) }}</div>
              </TableCell>
              <TableCell class="text-xs text-foreground">
                <div>{{ row.reason || '—' }}</div>
                <div v-if="row.reviewRemark" class="mt-0.5 text-[11px] text-muted-foreground">
                  审批备注：{{ row.reviewRemark }}
                </div>
              </TableCell>
              <TableCell class="whitespace-nowrap">
                <span
                  class="inline-flex items-center rounded-md border px-2 py-0.5 text-[11px] font-medium"
                  :class="leaveStatusClass(row.status)"
                >
                  {{ formatLeaveStatus(row.status) }}
                </span>
              </TableCell>
              <TableCell class="text-right ws-sticky-action whitespace-nowrap">
                <div class="inline-flex items-center justify-end gap-1">
                  <template v-if="canManageFleet && row.status === 'PENDING'">
                    <Button
                      type="button"
                      variant="ghost"
                      size="sm"
                      class="h-7 px-2 text-xs text-emerald-700 hover:bg-emerald-500/10"
                      :data-testid="`approve-leave-${row.id}`"
                      @click="handleReviewLeave(row, 'APPROVE')"
                    >
                      批准
                    </Button>
                    <Button
                      type="button"
                      variant="ghost"
                      size="sm"
                      class="h-7 px-2 text-xs text-destructive hover:bg-destructive/10"
                      :data-testid="`reject-leave-${row.id}`"
                      @click="handleReviewLeave(row, 'REJECT')"
                    >
                      驳回
                    </Button>
                  </template>
                  <Button
                    v-if="row.status === 'PENDING' || row.status === 'APPROVED'"
                    type="button"
                    variant="ghost"
                    size="sm"
                    class="h-7 px-2 text-xs text-muted-foreground hover:text-foreground"
                    :data-testid="`cancel-leave-${row.id}`"
                    @click="handleCancelLeave(row)"
                  >
                    撤销
                  </Button>
                </div>
              </TableCell>
            </TableRow>
          </WsDataTable>
        </section>
      </TabsContent>

      <!-- Tab 2: 教练车资产台账 -->
      <TabsContent value="vehicles" class="space-y-4">
        <div
          v-if="store.isCoach"
          data-testid="coach-fleet-readonly-notice"
          class="rounded-xl border border-blue-200 bg-blue-50/70 px-4 py-2.5 text-xs text-blue-800 dark:border-blue-800 dark:bg-blue-950/40 dark:text-blue-200"
        >
          当前为教练只读视图：可查看本校教练车状态与年检保险有效期；车辆增删与维保状态变更由驾校端统一维护。
        </div>

        <WsFilterBar>
          <div class="flex flex-wrap items-center gap-2">
            <div role="group" aria-label="按车辆状态筛选" class="flex flex-wrap items-center gap-1">
              <Button
                v-for="item in VEHICLE_STATUS_FILTERS"
                :key="item.value || 'ALL'"
                type="button"
                size="sm"
                class="h-8 px-2.5 text-xs"
                :variant="vehicleFilter.status === item.value ? 'default' : 'outline'"
                @click="vehicleFilter.status = item.value; loadVehicles()"
              >
                {{ item.label }}
              </Button>
            </div>
            <div role="group" aria-label="按准驾车型筛选" class="flex items-center gap-1">
              <Button
                v-for="t in TRANSMISSION_FILTERS"
                :key="t.value || 'ALL'"
                type="button"
                size="sm"
                class="h-7 px-2 text-xs"
                :variant="vehicleFilter.transmissionType === t.value ? 'secondary' : 'ghost'"
                @click="vehicleFilter.transmissionType = t.value; loadVehicles()"
              >
                {{ t.label }}
              </Button>
            </div>
          </div>

          <template #actions>
            <div class="flex flex-wrap items-center gap-2">
              <Input
                v-model="vehicleFilter.keyword"
                placeholder="搜索车牌/车型..."
                class="h-8 w-40 text-xs"
                data-testid="vehicle-keyword-input"
                @keyup.enter="loadVehicles()"
              />
              <Button type="button" variant="outline" size="sm" @click="loadVehicles()">
                查询
              </Button>
              <Button
                v-if="canManageFleet"
                type="button"
                size="sm"
                data-testid="open-vehicle-dlg-btn"
                @click="openVehicleDialog(null)"
              >
                <Plus class="size-3.5" aria-hidden="true" />
                <span>新增教练车</span>
              </Button>
            </div>
          </template>
        </WsFilterBar>

        <WsErrorBanner
          v-if="vehicleError"
          :message="vehicleError"
          :loading="vehicleLoading"
          test-id="vehicle-error"
          @retry="loadVehicles()"
        />

        <WsDataTable
          data-testid="vehicles-table"
          aria-label="教练车台账列表"
          min-width="760px"
          :loading="vehicleLoading"
          :empty="!vehicleLoading && vehicles.length === 0"
          empty-title="暂无教练车资产"
          :empty-description="canManageFleet
            ? '点击右上角「新增教练车」录入本校教练车与年检保险日期。'
            : '当前本校暂未录入教练车档案，请联系驾校管理员统一维护。'"
        >
          <template #header>
            <TableRow>
              <TableHead class="w-32">车牌号</TableHead>
              <TableHead class="min-w-32">车型与准驾</TableHead>
              <TableHead class="w-28">默认绑定教练</TableHead>
              <TableHead class="w-24">状态</TableHead>
              <TableHead class="min-w-44">年检 / 保险到期</TableHead>
              <TableHead v-if="canManageFleet" class="w-44 text-right ws-sticky-action">操作</TableHead>
            </TableRow>
          </template>

          <TableRow v-for="v in vehicles" :key="v.id">
            <TableCell class="font-mono text-xs font-semibold text-foreground whitespace-nowrap">
              {{ v.plateNo }}
            </TableCell>
            <TableCell class="text-xs">
              <span class="font-medium text-foreground">{{ v.modelName || '标准教练车' }}</span>
              <span class="ml-1.5 rounded border border-border bg-muted px-1.5 py-0.5 text-[10.5px] font-semibold">
                {{ v.transmissionType }}
              </span>
            </TableCell>
            <TableCell class="text-xs text-muted-foreground whitespace-nowrap">
              {{ v.coachId ? coachNameById(v.coachId) : '未绑定' }}
            </TableCell>
            <TableCell class="whitespace-nowrap">
              <span
                class="inline-flex items-center rounded-md border px-2 py-0.5 text-[11px] font-medium"
                :class="vehicleStatusClass(v.status)"
              >
                {{ formatVehicleStatus(v.status) }}
              </span>
            </TableCell>
            <TableCell class="text-xs tabular-nums">
              <div :class="isExpiringSoon(v.inspectionExpireDate) ? 'font-semibold text-red-600 dark:text-red-400' : 'text-muted-foreground'">
                年检：{{ v.inspectionExpireDate || '未登记' }}
              </div>
              <div :class="isExpiringSoon(v.insuranceExpireDate) ? 'font-semibold text-red-600 dark:text-red-400' : 'text-muted-foreground'">
                保险：{{ v.insuranceExpireDate || '未登记' }}
              </div>
            </TableCell>
            <TableCell v-if="canManageFleet" class="text-right ws-sticky-action whitespace-nowrap">
              <div class="inline-flex items-center justify-end gap-1">
                <Button
                  type="button"
                  variant="ghost"
                  size="sm"
                  class="h-7 px-2 text-xs"
                  :data-testid="`edit-vehicle-${v.id}`"
                  @click="openVehicleDialog(v)"
                >
                  编辑
                </Button>
                <Button
                  v-if="v.status === 'AVAILABLE'"
                  type="button"
                  variant="ghost"
                  size="sm"
                  class="h-7 px-2 text-xs text-amber-700"
                  :data-testid="`maintain-vehicle-${v.id}`"
                  @click="changeVehicleStatus(v, 'MAINTENANCE')"
                >
                  设维修
                </Button>
                <Button
                  v-else-if="v.status === 'MAINTENANCE'"
                  type="button"
                  variant="ghost"
                  size="sm"
                  class="h-7 px-2 text-xs text-emerald-700"
                  :data-testid="`enable-vehicle-${v.id}`"
                  @click="changeVehicleStatus(v, 'AVAILABLE')"
                >
                  恢复可用
                </Button>
                <Button
                  type="button"
                  variant="ghost"
                  size="sm"
                  class="h-7 px-2 text-xs text-destructive hover:bg-destructive/10"
                  :data-testid="`delete-vehicle-${v.id}`"
                  @click="requestDeleteVehicle(v)"
                >
                  删除
                </Button>
              </div>
            </TableCell>
          </TableRow>
        </WsDataTable>
      </TabsContent>

      <!-- Tab 3: 公安部 162 号令本校实操学时策略（仅 SCHOOL / ADMIN） -->
      <TabsContent v-if="canManageFleet" value="policy" class="space-y-4">
        <section
          data-testid="exam-policy-panel"
          class="rounded-xl border border-border bg-card p-5 space-y-4 max-w-2xl"
        >
          <div>
            <h2 class="text-sm font-semibold text-foreground">公安部 162 号令 · 本校实操学时门槛策略</h2>
            <p class="mt-1 text-xs leading-5 text-muted-foreground">
              系统已全站启用学习驾驶证明 {{ policyInfo.permitValidityYears || 3 }} 年有效期与科二/科三 {{ policyInfo.maxPracticalAttempts || 5 }} 次约考上限硬守卫。
              您可在此配置本校实操学时门槛（留空沿用平台默认：科二 {{ policyInfo.platformDefaultMinHoursSubject2 ?? '16.0' }}h / 科三 {{ policyInfo.platformDefaultMinHoursSubject3 ?? '24.0' }}h）。
            </p>
          </div>

          <WsErrorBanner
            v-if="policyError"
            :message="policyError"
            :loading="policyLoading"
            test-id="policy-error"
            @retry="loadExamPolicy()"
          />

          <form class="space-y-4" @submit.prevent="saveExamPolicy">
            <div v-if="store.isAdmin" class="space-y-1.5">
              <Label for="policy-school">目标驾校 <span class="text-destructive">*</span></Label>
              <select
                id="policy-school"
                v-model.number="selectedPolicySchoolId"
                data-testid="policy-school-select"
                class="h-9 w-full rounded-md border border-input bg-background px-2.5 text-xs text-foreground"
                @change="loadExamPolicy()"
              >
                <option :value="null" disabled>请选择驾校</option>
                <option v-for="s in schools" :key="s.id" :value="s.id">
                  {{ s.name || `驾校#${s.id}` }}
                </option>
              </select>
            </div>

            <div class="grid grid-cols-1 gap-4 sm:grid-cols-2">
              <div class="space-y-1.5">
                <Label for="policy-sub2">科目二最低实操学时（小时）</Label>
                <Input
                  id="policy-sub2"
                  v-model="policyForm.minHoursSubject2"
                  type="number"
                  step="0.5"
                  min="0"
                  max="200"
                  data-testid="policy-sub2-input"
                  :placeholder="`平台默认 ${policyInfo.platformDefaultMinHoursSubject2 ?? '16.0'}`"
                />
              </div>
              <div class="space-y-1.5">
                <Label for="policy-sub3">科目三最低实操学时（小时）</Label>
                <Input
                  id="policy-sub3"
                  v-model="policyForm.minHoursSubject3"
                  type="number"
                  step="0.5"
                  min="0"
                  max="200"
                  data-testid="policy-sub3-input"
                  :placeholder="`平台默认 ${policyInfo.platformDefaultMinHoursSubject3 ?? '24.0'}`"
                />
              </div>
            </div>

            <div class="flex items-start justify-between gap-4 rounded-lg border border-border/80 bg-muted/25 p-3">
              <div class="space-y-0.5">
                <div class="text-xs font-semibold text-foreground">学时未达标严格拦截开关</div>
                <p class="text-[11.5px] text-muted-foreground">
                  关闭时（默认）：学时不足仅在自检台黄色提醒（WARN），允许提交报考；开启后：学时不足直接红牌阻断（BLOCK）并禁止提交。
                </p>
              </div>
              <input
                v-model="policyForm.strictHoursEnforcement"
                type="checkbox"
                data-testid="policy-strict-toggle"
                aria-label="开启严格学时阻断"
                class="mt-1 size-4 cursor-pointer"
              />
            </div>

            <div class="flex justify-end">
              <Button
                type="submit"
                size="sm"
                data-testid="save-policy-btn"
                :disabled="policySaving"
              >
                <Loader2 v-if="policySaving" class="size-3.5 animate-spin" aria-hidden="true" />
                <Save v-else class="size-3.5" aria-hidden="true" />
                <span>保存学时策略</span>
              </Button>
            </div>
          </form>
        </section>
      </TabsContent>
    </Tabs>

    <!-- 提交请假弹窗 -->
    <Dialog v-model:open="leaveDlg">
      <DialogContent class="max-w-[92vw] sm:max-w-md">
        <DialogHeader>
          <DialogTitle>{{ store.isCoach ? '提交请假申请' : '代教练登记调休/请假' }}</DialogTitle>
          <DialogDescription>
            单次请假不超过 30 天；{{ store.isCoach ? '提交后由驾校审批生效。' : '驾校登记后立即生效并通知冲突预约学员。' }}
          </DialogDescription>
        </DialogHeader>
        <form class="space-y-3" @submit.prevent="submitLeaveForm">
          <div v-if="canManageFleet" class="space-y-1.5">
            <Label>目标教练 <span class="text-destructive">*</span></Label>
            <select
              v-model.number="leaveForm.coachId"
              data-testid="leave-coach-select"
              class="h-9 w-full rounded-md border border-input bg-background px-2.5 text-xs text-foreground"
            >
              <option :value="null" disabled>请选择教练</option>
              <option v-for="c in coaches" :key="c.coachId" :value="c.coachId">
                {{ c.nickname || c.username || `教练#${c.coachId}` }}
              </option>
            </select>
          </div>
          <div class="space-y-1.5">
            <Label for="leave-start">开始时间 <span class="text-destructive">*</span></Label>
            <Input id="leave-start" v-model="leaveForm.leaveStart" type="datetime-local" data-testid="leave-start-input" />
          </div>
          <div class="space-y-1.5">
            <Label for="leave-end">结束时间 <span class="text-destructive">*</span></Label>
            <Input id="leave-end" v-model="leaveForm.leaveEnd" type="datetime-local" data-testid="leave-end-input" />
          </div>
          <div class="space-y-1.5">
            <Label for="leave-reason">请假事由 <span class="text-destructive">*</span></Label>
            <Textarea id="leave-reason" v-model="leaveForm.reason" rows="2" maxlength="255" data-testid="leave-reason-input" placeholder="如：车辆年检、个人事假等" />
          </div>
          <DialogFooter>
            <Button type="button" variant="outline" :disabled="leaveSubmitting" @click="leaveDlg = false">取消</Button>
            <Button type="submit" :disabled="leaveSubmitting" data-testid="leave-submit-btn">提交</Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>

    <!-- 新增/编辑教练车弹窗 -->
    <Dialog v-if="canManageFleet" v-model:open="vehicleDlg">
      <DialogContent class="max-w-[92vw] sm:max-w-lg">
        <DialogHeader>
          <DialogTitle>{{ editingVehicleId ? '编辑教练车' : '新增教练车' }}</DialogTitle>
          <DialogDescription>登记车牌号、准驾车型、绑定教练及年检保险到期日，到期前 30 天系统自动预警。</DialogDescription>
        </DialogHeader>
        <form class="space-y-3" @submit.prevent="saveVehicle">
          <div v-if="store.isAdmin && !editingVehicleId" class="space-y-1.5">
            <Label for="veh-school">所属驾校 <span class="text-destructive">*</span></Label>
            <select
              id="veh-school"
              v-model.number="vehicleForm.schoolId"
              data-testid="vehicle-school-select"
              class="h-9 w-full rounded-md border border-input bg-background px-2.5 text-xs text-foreground"
            >
              <option :value="null" disabled>请选择所属驾校</option>
              <option v-for="s in schools" :key="s.id" :value="s.id">
                {{ s.name || `驾校#${s.id}` }}
              </option>
            </select>
          </div>
          <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <div class="space-y-1.5">
              <Label for="veh-plate">车牌号 <span class="text-destructive">*</span></Label>
              <Input id="veh-plate" v-model="vehicleForm.plateNo" maxlength="24" data-testid="vehicle-plate-input" placeholder="如：鄂A8899学" />
            </div>
            <div class="space-y-1.5">
              <Label for="veh-model">车型名称</Label>
              <Input id="veh-model" v-model="vehicleForm.modelName" maxlength="64" data-testid="vehicle-model-input" placeholder="如：大众新桑塔纳" />
            </div>
            <div class="space-y-1.5">
              <Label for="veh-trans">准驾车型 <span class="text-destructive">*</span></Label>
              <select
                id="veh-trans"
                v-model="vehicleForm.transmissionType"
                data-testid="vehicle-trans-select"
                class="h-9 w-full rounded-md border border-input bg-background px-2.5 text-xs text-foreground"
              >
                <option value="C1">C1 手动挡</option>
                <option value="C2">C2 自动挡</option>
              </select>
            </div>
            <div class="space-y-1.5">
              <Label for="veh-coach">默认绑定教练</Label>
              <select
                id="veh-coach"
                v-model="vehicleForm.coachId"
                data-testid="vehicle-coach-select"
                class="h-9 w-full rounded-md border border-input bg-background px-2.5 text-xs text-foreground"
              >
                <option :value="null">不指定</option>
                <option v-for="c in coaches" :key="c.coachId" :value="c.coachId">
                  {{ c.nickname || c.username || `教练#${c.coachId}` }}
                </option>
              </select>
            </div>
            <div class="space-y-1.5">
              <Label for="veh-insp">年检到期日</Label>
              <Input id="veh-insp" v-model="vehicleForm.inspectionExpireDate" type="date" data-testid="vehicle-inspection-input" />
            </div>
            <div class="space-y-1.5">
              <Label for="veh-ins">保险到期日</Label>
              <Input id="veh-ins" v-model="vehicleForm.insuranceExpireDate" type="date" data-testid="vehicle-insurance-input" />
            </div>
          </div>
          <div class="space-y-1.5">
            <Label for="veh-remark">备注</Label>
            <Textarea id="veh-remark" v-model="vehicleForm.remark" rows="2" maxlength="255" placeholder="可选备注" />
          </div>
          <DialogFooter>
            <Button type="button" variant="outline" :disabled="vehicleSubmitting" @click="vehicleDlg = false">取消</Button>
            <Button type="submit" :disabled="vehicleSubmitting" data-testid="vehicle-submit-btn">保存</Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>

    <WsConfirmDialog
      v-if="canManageFleet"
      v-model:open="deleteConfirm.open"
      title="确认删除该教练车？"
      :description="`删除车牌「${deleteConfirm.vehicle?.plateNo || ''}」后无法恢复；若车辆存在未完成的练车预约，系统将自动拦截删除。`"
      confirm-text="确认删除"
      variant="destructive"
      :loading="deleteConfirm.loading"
      @confirm="confirmDeleteVehicle"
    />
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onDeactivated, onMounted, reactive, ref, watch } from 'vue'
import { CalendarOff, Loader2, Plus, RefreshCw, Save } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import { coachOptions, schoolsPage } from '@/api/biz'
import {
  cancelCoachLeave,
  createVehicle,
  deleteVehicle,
  fetchCoachLeaves,
  fetchCoachSchedules,
  fetchSchoolExamPolicy,
  fetchVehicles,
  reviewCoachLeave,
  saveCoachSchedules,
  submitCoachLeave,
  updateSchoolExamPolicy,
  updateVehicle,
  updateVehicleStatus,
} from '@/api/teachingOps'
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
import { TableCell, TableHead, TableRow } from '@/components/ui/table'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import { Textarea } from '@/components/ui/textarea'
import {
  WsConfirmDialog,
  WsDataTable,
  WsErrorBanner,
  WsFilterBar,
  WsPageHeader,
} from '@/components/workspace'
import { useUserStore } from '@/stores/user'

defineOptions({ name: 'WsTeachingOps' })

const DAY_OPTIONS = [
  { value: 1, label: '周一' },
  { value: 2, label: '周二' },
  { value: 3, label: '周三' },
  { value: 4, label: '周四' },
  { value: 5, label: '周五' },
  { value: 6, label: '周六' },
  { value: 7, label: '周日' },
]

const DURATION_OPTIONS = [60, 90, 120, 180]

const LEAVE_STATUS_FILTERS = [
  { value: '', label: '全部' },
  { value: 'PENDING', label: '待审批' },
  { value: 'APPROVED', label: '已批准' },
  { value: 'REJECTED', label: '已驳回' },
]

const VEHICLE_STATUS_FILTERS = [
  { value: '', label: '全部状态' },
  { value: 'AVAILABLE', label: '可用' },
  { value: 'MAINTENANCE', label: '维修中' },
  { value: 'RETIRED', label: '已退役' },
]

const TRANSMISSION_FILTERS = [
  { value: '', label: '全部车型' },
  { value: 'C1', label: 'C1' },
  { value: 'C2', label: 'C2' },
]

const store = useUserStore()
const activeTab = ref('schedules')
const canManageFleet = computed(() => Boolean(store.isSchool || store.isAdmin))

const roleScopeBadge = computed(() => {
  if (store.isCoach) return '我的排班与请假'
  if (store.isSchool) return '本校教务运营'
  return '全平台教务运营'
})

const pageDescription = computed(() =>
  store.isCoach
    ? '维护本人周排班时间窗口、提交请假/调休申请，并查看本校教练车状态与年检保险有效期。'
    : '统一管理教练周排班与请假审批、维护教练车台账与年检保险预警，并配置 162 号令实操学时门槛。',
)

const coaches = ref([])
const schools = ref([])
const selectedCoachId = ref(null)
const selectedPolicySchoolId = ref(null)

const scheduleLoading = ref(false)
const scheduleSaving = ref(false)
const scheduleError = ref('')
const scheduleRows = ref([])

const leaveLoading = ref(false)
const leaveError = ref('')
const leaveStatusFilter = ref('')
const leaves = ref([])
const leaveDlg = ref(false)
const leaveSubmitting = ref(false)
const leaveForm = reactive({ coachId: null, leaveStart: '', leaveEnd: '', reason: '' })

const vehicleLoading = ref(false)
const vehicleError = ref('')
const vehicles = ref([])
const vehicleFilter = reactive({ status: '', transmissionType: '', keyword: '' })
const vehicleDlg = ref(false)
const editingVehicleId = ref(null)
const vehicleSubmitting = ref(false)
const vehicleForm = reactive({
  schoolId: null,
  plateNo: '',
  modelName: '',
  transmissionType: 'C1',
  coachId: null,
  status: 'AVAILABLE',
  inspectionExpireDate: '',
  insuranceExpireDate: '',
  remark: '',
})
const deleteConfirm = reactive({ open: false, vehicle: null, loading: false })

const policyLoading = ref(false)
const policySaving = ref(false)
const policyError = ref('')
const policyInfo = reactive({
  schoolId: null,
  platformDefaultMinHoursSubject2: '16.0',
  platformDefaultMinHoursSubject3: '24.0',
  permitValidityYears: 3,
  maxPracticalAttempts: 5,
})
const policyForm = reactive({
  minHoursSubject2: '',
  minHoursSubject3: '',
  strictHoursEnforcement: false,
})

let vehiclesLoadedOnce = false
let policyLoadedOnce = false
let disposed = false

const refreshing = computed(() => scheduleLoading.value || leaveLoading.value || vehicleLoading.value || policyLoading.value)

function coachNameById(id) {
  if (!id) return '—'
  const match = coaches.value.find((c) => Number(c.coachId) === Number(id))
  return match ? (match.nickname || match.username || `教练#${id}`) : `教练#${id}`
}

function formatDateTime(val) {
  return val ? String(val).replace('T', ' ').slice(0, 16) : '—'
}

function formatLeaveStatus(status) {
  return { PENDING: '待审批', APPROVED: '已批准', REJECTED: '已驳回', CANCELLED: '已撤销' }[status] || status || '—'
}

function leaveStatusClass(status) {
  if (status === 'PENDING') return 'border-amber-200 bg-amber-50 text-amber-800 dark:border-amber-800 dark:bg-amber-950/50 dark:text-amber-200'
  if (status === 'APPROVED') return 'border-emerald-200 bg-emerald-50 text-emerald-800 dark:border-emerald-800 dark:bg-emerald-950/50 dark:text-emerald-200'
  if (status === 'REJECTED') return 'border-red-200 bg-red-50 text-red-700 dark:border-red-800 dark:bg-red-950/50 dark:text-red-200'
  return 'border-border bg-muted text-muted-foreground'
}

function formatVehicleStatus(status) {
  return { AVAILABLE: '可用', MAINTENANCE: '维修中', RETIRED: '已退役' }[status] || status || '—'
}

function vehicleStatusClass(status) {
  if (status === 'AVAILABLE') return 'border-emerald-200 bg-emerald-50 text-emerald-800 dark:border-emerald-800 dark:bg-emerald-950/50 dark:text-emerald-200'
  if (status === 'MAINTENANCE') return 'border-amber-200 bg-amber-50 text-amber-800 dark:border-amber-800 dark:bg-amber-950/50 dark:text-amber-200'
  return 'border-border bg-muted text-muted-foreground'
}

function isExpiringSoon(dateStr) {
  if (!dateStr) return false
  const target = new Date(`${dateStr}T00:00:00`)
  if (Number.isNaN(target.getTime())) return false
  const diffDays = (target.getTime() - Date.now()) / 86400000
  return diffDays <= 30
}

function normalizeTimeStr(t) {
  if (!t) return '08:00'
  return String(t).slice(0, 5)
}

async function loadCoaches() {
  if (!canManageFleet.value) return
  try {
    const list = await coachOptions()
    if (!disposed) {
      coaches.value = Array.isArray(list) ? list : []
      if (!selectedCoachId.value && coaches.value.length > 0) {
        selectedCoachId.value = coaches.value[0].coachId
      }
    }
  } catch {
    // non-fatal
  }
}

async function loadSchools() {
  if (!store.isAdmin) return
  try {
    const res = await schoolsPage({ current: 1, size: 200 })
    const records = Array.isArray(res?.records) ? res.records : (Array.isArray(res) ? res : [])
    if (!disposed) {
      schools.value = records
      if (!selectedPolicySchoolId.value && schools.value.length > 0) {
        selectedPolicySchoolId.value = schools.value[0].id
      }
    }
  } catch {
    // non-fatal
  }
}

async function loadSchedules() {
  scheduleLoading.value = true
  scheduleError.value = ''
  try {
    const params = selectedCoachId.value ? { coachId: selectedCoachId.value } : {}
    const res = await fetchCoachSchedules(params)
    if (!disposed) {
      scheduleRows.value = (Array.isArray(res) ? res : []).map((s) => ({
        dayOfWeek: Number(s.dayOfWeek || 1),
        startTime: normalizeTimeStr(s.startTime),
        endTime: normalizeTimeStr(s.endTime),
        slotMinutes: Number(s.slotMinutes || 120),
        enabled: s.enabled === 0 ? 0 : 1,
      }))
    }
  } catch (e) {
    if (!disposed) scheduleError.value = e?.message || '排班加载失败'
  } finally {
    if (!disposed) scheduleLoading.value = false
  }
}

function handleCoachChange(coachId) {
  selectedCoachId.value = coachId
  void loadSchedules()
}

function addScheduleRow() {
  scheduleRows.value.push({
    dayOfWeek: 1,
    startTime: '08:00',
    endTime: '12:00',
    slotMinutes: 120,
    enabled: 1,
  })
}

function removeScheduleRow(idx) {
  scheduleRows.value.splice(idx, 1)
}

async function saveSchedules() {
  if (scheduleSaving.value) return
  if (canManageFleet.value && !selectedCoachId.value) {
    ElMessage.error('请先选择教练')
    return
  }
  scheduleSaving.value = true
  try {
    const payload = scheduleRows.value.map((s) => ({
      dayOfWeek: Number(s.dayOfWeek),
      startTime: s.startTime.length === 5 ? `${s.startTime}:00` : s.startTime,
      endTime: s.endTime.length === 5 ? `${s.endTime}:00` : s.endTime,
      slotMinutes: Number(s.slotMinutes || 120),
      enabled: s.enabled === 0 ? 0 : 1,
    }))
    await saveCoachSchedules(canManageFleet.value ? selectedCoachId.value : null, payload)
    if (!disposed) {
      ElMessage.success('排班模板已保存')
      await loadSchedules()
    }
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '排班保存失败')
    }
  } finally {
    if (!disposed) scheduleSaving.value = false
  }
}

async function loadLeaves() {
  leaveLoading.value = true
  leaveError.value = ''
  try {
    const params = {}
    if (leaveStatusFilter.value) params.status = leaveStatusFilter.value
    const res = await fetchCoachLeaves(params)
    if (!disposed) leaves.value = Array.isArray(res) ? res : []
  } catch (e) {
    if (!disposed) leaveError.value = e?.message || '请假列表加载失败'
  } finally {
    if (!disposed) leaveLoading.value = false
  }
}

function openLeaveDialog() {
  leaveForm.coachId = canManageFleet.value ? (selectedCoachId.value || coaches.value[0]?.coachId || null) : null
  leaveForm.leaveStart = ''
  leaveForm.leaveEnd = ''
  leaveForm.reason = ''
  leaveDlg.value = true
}

function toIsoDateTime(val) {
  if (!val) return ''
  const s = String(val).trim().replace(' ', 'T')
  return s.length === 16 ? `${s}:00` : s
}

async function submitLeaveForm() {
  if (leaveSubmitting.value) return
  if (!leaveForm.leaveStart || !leaveForm.leaveEnd || !leaveForm.reason.trim()) {
    ElMessage.error('请填写完整的请假时间与事由')
    return
  }
  leaveSubmitting.value = true
  try {
    const payload = {
      leaveStart: toIsoDateTime(leaveForm.leaveStart),
      leaveEnd: toIsoDateTime(leaveForm.leaveEnd),
      reason: leaveForm.reason.trim(),
    }
    if (canManageFleet.value && leaveForm.coachId) {
      payload.coachId = leaveForm.coachId
    }
    await submitCoachLeave(payload)
    if (!disposed) {
      ElMessage.success(store.isCoach ? '请假申请已提交，等待驾校审批' : '请假记录已登记生效')
      leaveDlg.value = false
      await loadLeaves()
    }
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '提交请假失败')
    }
  } finally {
    if (!disposed) leaveSubmitting.value = false
  }
}

async function handleReviewLeave(row, decision) {
  try {
    const res = await reviewCoachLeave(row.id, {
      decision,
      reviewRemark: decision === 'APPROVE' ? '已批准调休' : '已驳回申请',
    })
    if (!disposed) {
      const affected = Number(res?.affectedAppointmentCount || 0)
      if (decision === 'APPROVE' && affected > 0) {
        ElMessage.warning(`请假已批准，已自动提醒 ${affected} 条冲突预约的学员改约`)
      } else {
        ElMessage.success(decision === 'APPROVE' ? '已批准请假' : '已驳回请假')
      }
      await loadLeaves()
    }
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '审批失败')
    }
  }
}

async function handleCancelLeave(row) {
  try {
    await cancelCoachLeave(row.id)
    if (!disposed) {
      ElMessage.success('已撤销请假记录')
      await loadLeaves()
    }
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '撤销失败')
    }
  }
}

async function loadVehicles() {
  vehicleLoading.value = true
  vehicleError.value = ''
  try {
    const params = {}
    if (vehicleFilter.status) params.status = vehicleFilter.status
    if (vehicleFilter.transmissionType) params.transmissionType = vehicleFilter.transmissionType
    if (vehicleFilter.keyword.trim()) params.keyword = vehicleFilter.keyword.trim()
    const res = await fetchVehicles(params)
    if (!disposed) {
      vehicles.value = Array.isArray(res) ? res : []
      vehiclesLoadedOnce = true
    }
  } catch (e) {
    if (!disposed) vehicleError.value = e?.message || '教练车台账加载失败'
  } finally {
    if (!disposed) vehicleLoading.value = false
  }
}

function openVehicleDialog(v) {
  editingVehicleId.value = v?.id || null
  vehicleForm.schoolId = v?.schoolId ?? (store.isAdmin ? (selectedPolicySchoolId.value || schools.value[0]?.id || null) : null)
  vehicleForm.plateNo = v?.plateNo || ''
  vehicleForm.modelName = v?.modelName || ''
  vehicleForm.transmissionType = v?.transmissionType || 'C1'
  vehicleForm.coachId = v?.coachId ?? null
  vehicleForm.status = v?.status || 'AVAILABLE'
  vehicleForm.inspectionExpireDate = v?.inspectionExpireDate || ''
  vehicleForm.insuranceExpireDate = v?.insuranceExpireDate || ''
  vehicleForm.remark = v?.remark || ''
  vehicleDlg.value = true
}

async function saveVehicle() {
  if (vehicleSubmitting.value) return
  if (store.isAdmin && !editingVehicleId.value && !vehicleForm.schoolId) {
    ElMessage.error('请先选择所属驾校')
    return
  }
  if (!vehicleForm.plateNo.trim()) {
    ElMessage.error('请填写车牌号')
    return
  }
  vehicleSubmitting.value = true
  try {
    const payload = {
      plateNo: vehicleForm.plateNo.trim(),
      modelName: vehicleForm.modelName.trim() || null,
      transmissionType: vehicleForm.transmissionType,
      coachId: vehicleForm.coachId || null,
      status: vehicleForm.status || 'AVAILABLE',
      inspectionExpireDate: vehicleForm.inspectionExpireDate || null,
      insuranceExpireDate: vehicleForm.insuranceExpireDate || null,
      remark: vehicleForm.remark.trim() || null,
    }
    if (store.isAdmin && !editingVehicleId.value) {
      payload.schoolId = Number(vehicleForm.schoolId)
    }
    if (editingVehicleId.value) {
      await updateVehicle(editingVehicleId.value, payload)
      ElMessage.success('教练车信息已更新')
    } else {
      await createVehicle(payload)
      ElMessage.success('教练车已新增')
    }
    if (!disposed) {
      vehicleDlg.value = false
      await loadVehicles()
    }
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '保存教练车失败')
    }
  } finally {
    if (!disposed) vehicleSubmitting.value = false
  }
}

async function changeVehicleStatus(v, status) {
  try {
    await updateVehicleStatus(v.id, status)
    if (!disposed) {
      ElMessage.success('车辆状态已更新')
      await loadVehicles()
    }
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '更新车辆状态失败')
    }
  }
}

function requestDeleteVehicle(v) {
  deleteConfirm.vehicle = v
  deleteConfirm.open = true
}

async function confirmDeleteVehicle() {
  const target = deleteConfirm.vehicle
  if (!target || deleteConfirm.loading) return
  deleteConfirm.loading = true
  try {
    await deleteVehicle(target.id)
    if (!disposed) {
      ElMessage.success('教练车已删除')
      deleteConfirm.open = false
      deleteConfirm.vehicle = null
      await loadVehicles()
    }
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '删除教练车失败')
    }
  } finally {
    if (!disposed) deleteConfirm.loading = false
  }
}

async function loadExamPolicy() {
  if (!canManageFleet.value) return
  policyLoading.value = true
  policyError.value = ''
  try {
    const targetSchoolId = store.isAdmin ? selectedPolicySchoolId.value : null
    const params = targetSchoolId ? { schoolId: targetSchoolId } : undefined
    const res = await fetchSchoolExamPolicy(params)
    if (!disposed && res) {
      policyInfo.schoolId = res.schoolId ?? targetSchoolId ?? null
      policyInfo.platformDefaultMinHoursSubject2 = res.platformDefaultMinHoursSubject2 ?? '16.0'
      policyInfo.platformDefaultMinHoursSubject3 = res.platformDefaultMinHoursSubject3 ?? '24.0'
      policyInfo.permitValidityYears = res.permitValidityYears ?? 3
      policyInfo.maxPracticalAttempts = res.maxPracticalAttempts ?? 5
      policyForm.minHoursSubject2 = res.minHoursSubject2 != null ? String(res.minHoursSubject2) : ''
      policyForm.minHoursSubject3 = res.minHoursSubject3 != null ? String(res.minHoursSubject3) : ''
      policyForm.strictHoursEnforcement = Boolean(res.strictHoursEnforcement)
      policyLoadedOnce = true
    }
  } catch (e) {
    if (!disposed) policyError.value = e?.message || '学时策略加载失败'
  } finally {
    if (!disposed) policyLoading.value = false
  }
}

async function saveExamPolicy() {
  if (policySaving.value) return
  const targetSchoolId = store.isAdmin ? selectedPolicySchoolId.value : policyInfo.schoolId
  if (store.isAdmin && !targetSchoolId) {
    ElMessage.error('请先选择目标驾校')
    return
  }
  policySaving.value = true
  try {
    const payload = {
      minHoursSubject2: policyForm.minHoursSubject2 === '' ? null : Number(policyForm.minHoursSubject2),
      minHoursSubject3: policyForm.minHoursSubject3 === '' ? null : Number(policyForm.minHoursSubject3),
      strictHoursEnforcement: Boolean(policyForm.strictHoursEnforcement),
    }
    const params = targetSchoolId ? { schoolId: targetSchoolId } : undefined
    await updateSchoolExamPolicy(payload, params)
    if (!disposed) {
      ElMessage.success('162 号令实操学时策略已保存')
      await loadExamPolicy()
    }
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '保存学时策略失败')
    }
  } finally {
    if (!disposed) policySaving.value = false
  }
}

function refreshActiveTab() {
  if (activeTab.value === 'vehicles') {
    void loadVehicles()
  } else if (activeTab.value === 'policy') {
    void loadExamPolicy()
  } else {
    void Promise.all([loadSchedules(), loadLeaves()])
  }
}

watch(activeTab, (tab) => {
  if (tab === 'vehicles' && !vehiclesLoadedOnce) {
    void loadVehicles()
  } else if (tab === 'policy' && !policyLoadedOnce) {
    void loadExamPolicy()
  }
})

onMounted(async () => {
  disposed = false
  await Promise.all([loadCoaches(), loadSchools()])
  await Promise.all([loadSchedules(), loadLeaves()])
})

onDeactivated(() => {
  leaveDlg.value = false
  vehicleDlg.value = false
  deleteConfirm.open = false
})

onBeforeUnmount(() => {
  disposed = true
})

defineExpose({
  activeTab,
  selectedCoachId,
  selectedPolicySchoolId,
  schools,
  scheduleRows,
  leaves,
  vehicles,
  vehicleDlg,
  vehicleForm,
  leaveDlg,
  deleteConfirm,
  policyForm,
  openVehicleDialog,
  loadSchedules,
  loadLeaves,
  loadVehicles,
  loadExamPolicy,
  saveSchedules,
  submitLeaveForm,
  handleReviewLeave,
  saveVehicle,
  saveExamPolicy,
})
</script>

<template>
  <div class="space-y-6">
    <section
      v-if="!store.isCoach"
      data-testid="official-info-banner"
      aria-label="12123 官方考试公告提示"
      class="rounded-xl border border-border bg-card px-4 py-3 shadow-xs"
    >
      <div class="flex flex-wrap items-center justify-between gap-2.5">
        <div class="flex min-w-0 items-center gap-2.5">
          <span
            class="flex size-7 shrink-0 items-center justify-center rounded-lg bg-primary/10 text-primary"
            aria-hidden="true"
          >
            <Globe class="size-4" />
          </span>
          <div class="flex min-w-0 flex-wrap items-center gap-2">
            <span class="truncate text-sm font-medium text-foreground">
              {{ official.title || '12123 官方考试能力 / 时间查询' }}
            </span>
            <WsStatusBadge
              v-if="official.remoteReachable === true"
              kind="custom"
              tone="success"
              label="官方站点可访问"
            />
            <span
              v-if="infoLoading"
              class="inline-flex items-center gap-1 text-xs text-muted-foreground"
            >
              <Loader2 class="size-3 animate-spin" aria-hidden="true" />
              <span>查询官方状态中...</span>
            </span>
          </div>
        </div>

        <div class="flex shrink-0 flex-wrap items-center gap-1.5">
          <Button
            type="button"
            variant="ghost"
            size="sm"
            class="h-7 px-2.5 text-xs"
            data-testid="refresh-official-info"
            :disabled="infoLoading"
            @click="loadOfficial({ force: true })"
          >
            <RefreshCw class="size-3" :class="{ 'animate-spin': infoLoading }" aria-hidden="true" />
            <span>刷新官方状态</span>
          </Button>

          <Button
            v-if="official.officialPageUrl"
            type="button"
            variant="outline"
            size="sm"
            class="h-7 px-2.5 text-xs"
            data-testid="open-official-page"
            @click="openOfficial"
          >
            <ExternalLink class="size-3" aria-hidden="true" />
            <span>在交管平台打开</span>
          </Button>

          <Button
            type="button"
            variant="ghost"
            size="sm"
            class="h-7 px-2 text-xs text-muted-foreground"
            data-testid="toggle-official-info"
            :aria-expanded="officialExpanded"
            @click="officialExpanded = !officialExpanded"
          >
            <ChevronUp v-if="officialExpanded" class="size-3.5" aria-hidden="true" />
            <ChevronDown v-else class="size-3.5" aria-hidden="true" />
            <span>{{ officialExpanded ? '收起' : '说明' }}</span>
          </Button>
        </div>
      </div>

      <div
        v-if="officialExpanded"
        data-testid="official-info-details"
        class="mt-2.5 space-y-1 border-t border-border/70 pt-2.5 text-xs leading-5 text-muted-foreground"
      >
        <p v-if="official.description">{{ official.description }}</p>
        <p>考试计划与预约能力以湖北省交通安全综合服务管理平台实时公布为准；本系统仅管理驾校内部报考流程。</p>
      </div>
    </section>

    <WsPageHeader
      :title="store.isCoach ? '学员考场报考' : '考场报考'"
      :description="pageDescription"
      :badge="roleScopeBadge"
    >
      <template #actions>
        <RoleAgentShortcut
          v-if="store.isCoach"
          :suggestion="{ analysisType: 'EXAM_READINESS', periodDays: 365, label: '智能分析' }"
        />
        <RoleAgentShortcut
          v-if="store.isSchool"
          :suggestion="{ analysisType: 'STUDENT_PROGRESS_RISK', periodDays: 365, label: '智能分析' }"
        />
        <RoleAgentShortcut
          v-if="store.isAdmin"
          :suggestion="{ analysisType: 'DATA_QUALITY_REVIEW', periodDays: 365, label: '智能分析' }"
        />

        <Button
          v-if="store.isCoach"
          type="button"
          variant="outline"
          size="sm"
          data-testid="exam-reg-refresh"
          :disabled="loading || refreshing"
          @click="load()"
        >
          <RefreshCw
            class="size-3.5"
            :class="{ 'animate-spin': loading || refreshing }"
            aria-hidden="true"
          />
          <span>刷新</span>
        </Button>

        <Button
          v-if="store.isAdmin || store.isSchool"
          type="button"
          variant="outline"
          size="sm"
          data-testid="exam-reg-export-btn"
          :disabled="exporting"
          @click="exportExamRegs"
        >
          <Loader2 v-if="exporting" class="size-3.5 animate-spin" aria-hidden="true" />
          <Download v-else class="size-3.5" aria-hidden="true" />
          <span>{{ exporting ? '导出中...' : '导出报考' }}</span>
        </Button>

        <Button
          v-if="store.isStudent"
          type="button"
          size="sm"
          data-testid="exam-reg-add-btn"
          @click="openDlg()"
        >
          <FilePlus2 class="size-3.5" aria-hidden="true" />
          <span>提交报考</span>
        </Button>
      </template>
    </WsPageHeader>

    <ExamCollaborationWorkbench
      v-if="store.isStudent"
      :selected-subject="readinessSubject"
      :readiness="readiness"
      :readiness-loading="readinessLoading"
      :readiness-error="readinessError"
      :records="table.records"
      :official-url="official.officialPageUrl"
      :remote-reachable="official.remoteReachable"
      @select-subject="selectReadinessSubject"
      @retry-readiness="loadReadiness({ force: true })"
      @start-submit="openDlg($event)"
      @go-mock-exam="goMockExam"
      @open-official-sync="openOfficialSyncDlg"
      @open-official-portal="openOfficial"
    />

    <WsFilterBar v-if="!store.isStudent">
      <div class="flex flex-wrap items-center gap-2">
        <span
          data-testid="coach-local-filter-label"
          class="text-xs font-medium text-muted-foreground"
        >
          筛选（按学员/科目/状态）
        </span>

        <div role="group" aria-label="按报考状态筛选" class="flex flex-wrap items-center gap-1.5">
          <Button
            v-for="item in COACH_STATUS_FILTERS"
            :key="item.testId"
            type="button"
            size="sm"
            :variant="coachFilter.status === item.value ? 'default' : 'outline'"
            :aria-pressed="coachFilter.status === item.value"
            :data-testid="item.testId"
            @click="selectCoachStatus(item.value)"
          >
            {{ item.label }}
          </Button>
        </div>

        <select
          v-model="coachFilter.examSubject"
          data-testid="exam-reg-subject-filter"
          aria-label="按科目筛选"
          class="h-8 rounded-md border border-input bg-background px-2 text-xs text-foreground"
          @change="query.current = 1; load()"
        >
          <option value="">全部科目</option>
          <option v-for="s in SUBJECT_OPTIONS" :key="s.value" :value="s.value">{{ s.label }}</option>
        </select>

        <form class="flex items-center gap-1.5" @submit.prevent="submitCoachKeyword">
          <div class="relative w-44 sm:w-52">
            <Search
              class="pointer-events-none absolute top-1/2 left-2.5 size-3.5 -translate-y-1/2 text-muted-foreground"
              aria-hidden="true"
            />
            <Input
              v-model="coachFilter.studentName"
              data-testid="coach-student-search"
              aria-label="按学员姓名或账号搜索"
              placeholder="按学员姓名/账号搜索..."
              class="h-8 pl-8"
              @update:model-value="scheduleCoachKeywordSearch"
            />
          </div>
          <Button type="submit" size="sm" variant="outline" data-testid="coach-search-submit" :disabled="loading">
            查询
          </Button>
        </form>
      </div>

      <template #actions>
        <div class="flex flex-wrap items-center gap-2 text-xs text-muted-foreground tabular-nums">
          <span>
            共 {{ table.total }} 条 · 上次刷新 {{ lastRefreshText }}
          </span>
          <Button
            v-if="hasActiveCoachFilter"
            type="button"
            variant="ghost"
            size="sm"
            data-testid="coach-filter-reset"
            @click="resetCoachFilter"
          >
            重置
          </Button>
        </div>
      </template>
    </WsFilterBar>

    <WsErrorBanner
      v-if="listError"
      :message="listError"
      :loading="loading"
      test-id="exam-reg-error"
      retry-test-id="retry-exam-regs"
      @retry="load()"
    />

    <WsDataTable
      data-testid="exam-reg-table"
      aria-label="考场报考列表"
      min-width="680px"
      :loading="loading && table.records.length === 0"
      :empty="!loading && displayRecords.length === 0"
      :empty-title="emptyStateCopy.title"
      :empty-description="emptyStateCopy.description"
    >
      <template #header>
        <TableRow>
          <TableHead class="w-10">#</TableHead>
          <TableHead class="min-w-24">学员</TableHead>
          <TableHead class="min-w-32">考场</TableHead>
          <TableHead class="w-20">科目</TableHead>
          <TableHead class="w-28">考试日</TableHead>
          <TableHead class="w-28">报考状态</TableHead>
          <TableHead v-if="store.isCoach" class="w-36">更新时间与备注</TableHead>
          <TableHead v-if="store.isStudent" class="w-32 text-right ws-sticky-action">12123 协同</TableHead>
          <TableHead v-if="store.isAdmin || store.isSchool" class="w-56 text-right ws-sticky-action">审核</TableHead>
        </TableRow>
      </template>

      <TableRow v-for="(row, index) in displayRecords" :key="row.id ?? index">
        <TableCell class="font-mono text-xs text-muted-foreground tabular-nums whitespace-nowrap">
          {{ (query.current - 1) * query.size + index + 1 }}
        </TableCell>
        <TableCell class="font-medium text-foreground whitespace-nowrap">
          {{ row.studentNickname || '—' }}
        </TableCell>
        <TableCell class="max-w-44 text-muted-foreground" :title="row.venueName || ''">
          <div class="line-clamp-2 text-xs leading-snug">{{ row.venueName || '—' }}</div>
        </TableCell>
        <TableCell class="whitespace-nowrap">
          <WsStatusBadge :value="row.examSubject" kind="subject" />
        </TableCell>
        <TableCell class="text-xs text-muted-foreground tabular-nums whitespace-nowrap">
          {{ row.examDate || '—' }}
        </TableCell>
        <TableCell class="whitespace-nowrap">
          <div class="flex flex-col items-start gap-1">
            <div class="inline-flex items-center gap-1.5">
              <WsStatusBadge
                :value="row.status"
                :label="row.status === 'FAILED' ? '考试未通过' : ''"
                kind="status"
              />
              <span
                v-if="row.examScore !== null && row.examScore !== undefined"
                data-testid="exam-reg-score"
                class="rounded bg-muted px-1.5 py-0.5 text-[11px] font-medium text-foreground tabular-nums"
              >
                {{ row.examScore }} 分
              </span>
            </div>
            <div
              v-if="showOfficialSyncMeta(row)"
              :data-testid="`exam-reg-official-sync-${row.id}`"
              class="inline-flex flex-wrap items-center gap-1 text-[11px]"
            >
              <span :class="officialSyncPillClass(row.officialBookingStatus)">
                {{ formatOfficialBookingStatus(row.officialBookingStatus) }}
              </span>
              <span
                v-if="row.officialReceiptNo"
                class="font-mono text-[10.5px] text-muted-foreground"
                :title="`12123 受理号：${row.officialReceiptNo}`"
              >
                #{{ row.officialReceiptNo }}
              </span>
            </div>
          </div>
        </TableCell>
        <TableCell v-if="store.isCoach" class="text-xs text-muted-foreground">
          <div class="tabular-nums whitespace-nowrap">{{ row.updateTime || '—' }}</div>
          <div v-if="row.remark" class="mt-0.5 max-w-40 truncate text-[11px]" :title="row.remark">
            {{ row.remark }}
          </div>
          <Button
            v-if="canExportExamIcs(row)"
            type="button"
            variant="ghost"
            size="sm"
            class="mt-1 h-6 px-1.5 text-[11px] text-primary hover:bg-primary/10"
            :data-testid="`exam-ics-btn-${row.id}`"
            :disabled="icsDownloadingIds.has(row.id)"
            @click="exportExamIcs(row)"
          >
            <Calendar class="size-3" aria-hidden="true" />
            <span>导出考试日历</span>
          </Button>
        </TableCell>
        <TableCell v-if="store.isStudent" class="text-right ws-sticky-action whitespace-nowrap">
          <div v-if="isApprovedStatus(row)" class="inline-flex items-center justify-end gap-1">
            <Button
              v-if="canExportExamIcs(row)"
              type="button"
              variant="ghost"
              size="sm"
              class="h-7 px-2 text-xs text-primary hover:bg-primary/10"
              :data-testid="`exam-ics-btn-${row.id}`"
              :disabled="icsDownloadingIds.has(row.id)"
              @click="exportExamIcs(row)"
            >
              <Calendar class="size-3.5" aria-hidden="true" />
              <span>导出考试日历</span>
            </Button>
            <Button
              type="button"
              variant="outline"
              size="sm"
              class="h-7 px-2 text-xs"
              :data-testid="`open-official-sync-${row.id}`"
              @click="openOfficialSyncDlg(row)"
            >
              {{ row.officialReceiptNo || row.officialBookingStatus === 'CONFIRMED' ? '更新回执' : '12123 指引' }}
            </Button>
          </div>
          <span v-else class="text-xs text-muted-foreground">—</span>
        </TableCell>
        <TableCell v-if="store.isAdmin || store.isSchool" class="text-right ws-sticky-action whitespace-nowrap">
          <div class="inline-flex flex-wrap items-center justify-end gap-1">
            <Button
              v-if="canExportExamIcs(row)"
              type="button"
              variant="ghost"
              size="sm"
              class="h-7 px-2 text-xs text-primary hover:bg-primary/10"
              :data-testid="`exam-ics-btn-${row.id}`"
              :disabled="icsDownloadingIds.has(row.id)"
              @click="exportExamIcs(row)"
            >
              <Calendar class="size-3.5" aria-hidden="true" />
              <span>导出考试日历</span>
            </Button>
            <Button
              type="button"
              variant="ghost"
              size="sm"
              class="h-7 px-2 text-xs text-primary hover:bg-primary/10 hover:text-primary"
              :data-testid="`approve-exam-status-${row.id}`"
              :data-loading="String(Boolean(statusUpdating[row.id]))"
              :disabled="isAuditClosed(row) || Boolean(statusUpdating[row.id])"
              @click="requestStatusChange(row, 'APPROVED')"
            >
              通过
            </Button>
            <Button
              type="button"
              variant="ghost"
              size="sm"
              class="h-7 px-2 text-xs text-destructive hover:bg-destructive/10 hover:text-destructive"
              :data-testid="`reject-exam-status-${row.id}`"
              :data-loading="String(Boolean(statusUpdating[row.id]))"
              :disabled="isAuditClosed(row) || Boolean(statusUpdating[row.id])"
              @click="requestStatusChange(row, 'REJECTED')"
            >
              拒绝
            </Button>
            <Button
              v-if="isApprovedStatus(row)"
              type="button"
              variant="outline"
              size="sm"
              class="h-7 px-2 text-xs text-emerald-700 border-emerald-200 hover:bg-emerald-50 dark:text-emerald-300 dark:border-emerald-800 dark:hover:bg-emerald-950/40"
              :data-testid="`pass-exam-status-${row.id}`"
              :data-loading="String(Boolean(statusUpdating[row.id]))"
              :disabled="Boolean(statusUpdating[row.id])"
              @click="requestStatusChange(row, 'PASSED')"
            >
              考试通过
            </Button>
            <Button
              v-if="isApprovedStatus(row)"
              type="button"
              variant="outline"
              size="sm"
              class="h-7 px-2 text-xs text-red-700 border-red-200 hover:bg-red-50 dark:text-red-300 dark:border-red-800 dark:hover:bg-red-950/40"
              :data-testid="`fail-exam-status-${row.id}`"
              :data-loading="String(Boolean(statusUpdating[row.id]))"
              :disabled="Boolean(statusUpdating[row.id])"
              @click="requestStatusChange(row, 'FAILED')"
            >
              考试未通过
            </Button>
            <Button
              v-if="isApprovedStatus(row)"
              type="button"
              variant="ghost"
              size="sm"
              class="h-7 px-2 text-xs text-muted-foreground hover:text-foreground"
              :data-testid="`score-exam-status-${row.id}`"
              :disabled="Boolean(statusUpdating[row.id])"
              @click="openResultDlg(row)"
            >
              录分
            </Button>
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

    <Dialog :open="dlg" @update:open="handleDlgOpenChange">
      <DialogContent
        class="max-w-[92vw] sm:max-w-lg overflow-visible"
        @interact-outside="preventElPopperDismiss"
        @pointer-down-outside="preventElPopperDismiss"
      >
        <DialogHeader>
          <DialogTitle>提交报考</DialogTitle>
          <DialogDescription>
            选择目标考场、考试科目与计划考试日期，提交后等待驾校或平台审核确认。
          </DialogDescription>
        </DialogHeader>

        <form class="space-y-4" @submit.prevent="save">
          <div class="max-h-[calc(90vh-11rem)] space-y-3 overflow-y-auto pr-1">
            <WsErrorBanner
              v-if="venueError"
              :message="venueError"
              :loading="venuesLoading"
              test-id="exam-venues-error"
              retry-test-id="retry-venues"
              @retry="retryVenues"
            />

            <div class="space-y-1.5">
              <div class="flex items-center justify-between gap-2">
                <Label>考场 <span class="text-destructive">*</span></Label>
                <span
                  v-if="venuesLoading"
                  data-testid="exam-venues-loading"
                  class="inline-flex items-center gap-1 text-xs text-muted-foreground"
                >
                  <Loader2 class="size-3 animate-spin" aria-hidden="true" />
                  <span>加载考场列表中...</span>
                </span>
                <span v-else class="text-xs text-muted-foreground tabular-nums">
                  可选 {{ filteredVenues.length }} / {{ venueOpts.length }} 个考场
                </span>
              </div>

              <div class="grid grid-cols-1 gap-2 sm:grid-cols-2">
                <div class="relative">
                  <Search
                    class="pointer-events-none absolute top-1/2 left-2.5 size-3.5 -translate-y-1/2 text-muted-foreground"
                    aria-hidden="true"
                  />
                  <Input
                    v-model="venueKeyword"
                    data-testid="exam-venue-search"
                    aria-label="筛选考场"
                    placeholder="输入关键字筛选考场..."
                    class="pl-8"
                  />
                </div>

                <Select v-model="form.venueName" :disabled="venuesLoading">
                  <SelectTrigger class="w-full" data-testid="exam-reg-field-venueName">
                    <SelectValue :placeholder="venuesLoading ? '正在加载考场...' : '选择考场'">
                      <span v-if="form.venueName" class="text-foreground">{{ form.venueName }}</span>
                      <span v-else>{{ venuesLoading ? '正在加载考场...' : '选择考场' }}</span>
                    </SelectValue>
                  </SelectTrigger>
                  <SelectContent>
                    <SelectItem
                      v-for="v in filteredVenues"
                      :key="v.id"
                      :value="v.name"
                    >
                      {{ v.name }}
                    </SelectItem>
                    <div
                      v-if="filteredVenues.length === 0"
                      data-testid="exam-venue-empty"
                      class="px-2 py-3 text-center text-xs text-muted-foreground"
                    >
                      暂无匹配考场
                    </div>
                  </SelectContent>
                </Select>
              </div>
            </div>

            <div class="space-y-1.5">
              <Label>科目 <span class="text-destructive">*</span></Label>
              <div role="group" aria-label="考试科目" class="grid grid-cols-2 gap-2 sm:grid-cols-4">
                <Button
                  v-for="item in SUBJECT_OPTIONS"
                  :key="item.value"
                  type="button"
                  size="sm"
                  :variant="form.examSubject === item.value ? 'default' : 'outline'"
                  :aria-pressed="form.examSubject === item.value"
                  :data-testid="`exam-subject-${item.value}`"
                  @click="form.examSubject = item.value"
                >
                  {{ item.label }}
                </Button>
              </div>
            </div>

            <div class="space-y-1.5">
              <Label>考试日</Label>
              <el-date-picker
                v-model="form.examDate"
                type="date"
                value-format="YYYY-MM-DD"
                placeholder="请选择计划考试日期"
                :disabled-date="disablePastDates"
                :append-to="datePopperHostRef || undefined"
                class="w-full!"
                data-testid="exam-reg-field-date"
              />
            </div>

            <div class="space-y-1.5">
              <Label for="exam-reg-remark">备注</Label>
              <Textarea
                id="exam-reg-remark"
                v-model="form.remark"
                rows="2"
                data-testid="exam-reg-field-remark"
                placeholder="可选，填写备考说明或场次偏好"
              />
            </div>
          </div>

          <DialogFooter>
            <Button
              type="button"
              variant="outline"
              data-testid="close-exam-dialog"
              :disabled="saveLoading"
              @click="handleDlgOpenChange(false)"
            >
              取消
            </Button>
            <Button
              type="submit"
              data-testid="exam-reg-submit-btn"
              :data-loading="String(saveLoading)"
              :disabled="saveLoading"
            >
              <Loader2 v-if="saveLoading" class="size-4 animate-spin" aria-hidden="true" />
              <span>提交</span>
            </Button>
          </DialogFooter>
        </form>

        <div
          ref="datePopperHostRef"
          data-testid="exam-reg-date-popper-host"
          class="absolute top-0 left-0 h-0 w-0 overflow-visible"
        />
      </DialogContent>
    </Dialog>

    <Dialog :open="resultDlg.open" @update:open="handleResultDlgOpen">
      <DialogContent class="max-w-[92vw] sm:max-w-md">
        <DialogHeader>
          <DialogTitle>录入真实考试结果</DialogTitle>
          <DialogDescription>
            选择考试结果并可选填写实考分数（科目二 80 分及格，其余科目 90 分及格）。
          </DialogDescription>
        </DialogHeader>
        <form class="space-y-4" @submit.prevent="submitResultDlg">
          <div class="space-y-1.5">
            <Label>考试结果</Label>
            <div class="grid grid-cols-2 gap-2">
              <Button
                type="button"
                size="sm"
                :variant="resultDlg.status === 'PASSED' ? 'default' : 'outline'"
                data-testid="result-dlg-passed"
                @click="resultDlg.status = 'PASSED'"
              >
                考试通过
              </Button>
              <Button
                type="button"
                size="sm"
                :variant="resultDlg.status === 'FAILED' ? 'destructive' : 'outline'"
                data-testid="result-dlg-failed"
                @click="resultDlg.status = 'FAILED'"
              >
                考试未通过
              </Button>
            </div>
          </div>
          <div class="space-y-1.5">
            <Label for="exam-result-score">实考成绩（0–100，可选）</Label>
            <Input
              id="exam-result-score"
              v-model="resultDlg.score"
              data-testid="result-dlg-score"
              type="number"
              min="0"
              max="100"
              placeholder="留空表示不录入具体分数"
            />
          </div>
          <DialogFooter>
            <Button type="button" variant="outline" @click="handleResultDlgOpen(false)">取消</Button>
            <Button type="submit" data-testid="result-dlg-submit">确认保存</Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>

    <WsConfirmDialog
      v-model:open="confirmDlg.open"
      :title="confirmDlg.title"
      :description="confirmDlg.description"
      :confirm-text="confirmDlg.confirmText"
      :variant="confirmDlg.variant"
      :loading="Boolean(confirmDlg.row && statusUpdating[confirmDlg.row.id])"
      @confirm="confirmStatusChange"
    />

    <ExamOfficialSyncDialog
      v-model:open="officialSyncDlg.open"
      :record="officialSyncDlg.row"
      :official-url="official.officialPageUrl"
      :saving="officialSyncDlg.saving"
      @save="saveOfficialBooking"
    />
  </div>
</template>

<script>
import {
  getOfficialInfoCache,
  resetOfficialInfoCache,
  setOfficialInfoCache,
} from '@/utils/officialInfoCache'

export { resetOfficialInfoCache }
</script>

<script setup>
import { computed, onActivated, onDeactivated, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import {
  Calendar,
  ChevronDown,
  ChevronUp,
  Download,
  ExternalLink,
  FilePlus2,
  Globe,
  Loader2,
  RefreshCw,
  Search,
} from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import { downloadExamRegistrationIcs } from '@/api/externalNotify'
import {
  examRegCreate,
  examRegOfficialBooking,
  examRegPage,
  examRegReadiness,
  examRegStatus,
  officialExamScheduleInfo,
  reportExportExamRegs,
  venuesPage,
} from '@/api/biz'
import { isHandledApiError } from '@/api/request'
import RoleAgentShortcut from '@/components/ai/RoleAgentShortcut.vue'
import ExamCollaborationWorkbench from '@/components/exam/ExamCollaborationWorkbench.vue'
import ExamOfficialSyncDialog from '@/components/exam/ExamOfficialSyncDialog.vue'
import router from '@/router'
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

defineOptions({ name: 'WsExamRegistration' })

const COACH_STATUS_FILTERS = [
  { value: '', label: '全部', testId: 'coach-status-ALL' },
  { value: 'SUBMITTED', label: '已提交', testId: 'coach-status-SUBMITTED' },
  { value: 'APPROVED', label: '已通过', testId: 'coach-status-APPROVED' },
  { value: 'REJECTED', label: '已拒绝', testId: 'coach-status-REJECTED' },
  { value: 'PASSED', label: '考试通过', testId: 'coach-status-PASSED' },
  { value: 'FAILED', label: '考试未通过', testId: 'coach-status-FAILED' },
]

const SUBJECT_OPTIONS = [
  { value: 'SUBJECT1', label: '科目一' },
  { value: 'SUBJECT2', label: '科目二' },
  { value: 'SUBJECT3', label: '科目三' },
  { value: 'SUBJECT4', label: '科目四' },
]

const TERMINAL_STATUSES = new Set(['REJECTED', 'PASSED', 'FAILED'])
const AUDIT_CLOSED_STATUSES = new Set(['APPROVED', 'REJECTED', 'PASSED', 'FAILED'])

function resolveDefaultExamSubject(stage) {
  const num = Number(stage)
  if (num === 1) return 'SUBJECT1'
  if (num === 2) return 'SUBJECT2'
  if (num === 3) return 'SUBJECT3'
  if (num === 4) return 'SUBJECT4'
  return 'SUBJECT2'
}

function createEmptyForm(stage) {
  return {
    venueName: '',
    examSubject: resolveDefaultExamSubject(stage),
    examDate: '',
    remark: '',
  }
}

function disablePastDates(date) {
  if (!date) return false
  const startOfToday = new Date()
  startOfToday.setHours(0, 0, 0, 0)
  return date.getTime() < startOfToday.getTime()
}

function preventElPopperDismiss(event) {
  const target = event?.target || event?.detail?.originalEvent?.target
  if (target?.closest?.('.el-popper, .el-picker-panel, .el-select-dropdown')) {
    event.preventDefault()
  }
}

const store = useUserStore()
const loading = ref(false)
const refreshing = ref(false)
const exporting = ref(false)
const listError = ref('')
const infoLoading = ref(false)
const officialExpanded = ref(false)
const query = reactive({ current: 1, size: 10 })
const table = reactive({ records: [], total: 0 })
const filteredRecords = ref([])
const dlg = ref(false)
const datePopperHostRef = ref(null)
const venueOpts = ref([])
const venueKeyword = ref('')
const venueError = ref('')
const venuesLoading = ref(false)
const venuesLoaded = ref(false)
const saveLoading = ref(false)
const lastRefreshAt = ref(null)
const coachFilter = reactive({ status: '', studentName: '', examSubject: '' })
const form = reactive(createEmptyForm(store.user?.learningStage))
const statusUpdating = reactive({})
const icsDownloadingIds = reactive(new Set())
const readinessSubject = ref(resolveDefaultExamSubject(store.user?.learningStage))
const readiness = ref(null)
const readinessLoading = ref(false)
const readinessError = ref('')
const officialSyncDlg = reactive({ open: false, row: null, saving: false })
const resultDlg = reactive({ open: false, row: null, status: 'PASSED', score: '' })
const confirmDlg = reactive({
  open: false,
  row: null,
  status: '',
  title: '',
  description: '',
  confirmText: '确认',
  variant: 'default',
})

let refreshTimer = null
let coachKeywordTimer = null
let disposed = false
let hasLoadedOnce = false
let latestLoadId = 0
let officialRequestId = 0
let readinessRequestId = 0
let venuesRequestId = 0
let registrationContextId = 0
const statusRequestIds = {}

const official = reactive({
  title: '',
  description: '',
  officialPageUrl: '',
  remoteReachable: null,
})

const displayRecords = computed(() => table.records)

const hasActiveCoachFilter = computed(() => Boolean(coachFilter.status || coachFilter.studentName?.trim() || coachFilter.examSubject))

function matchesVenueSubject(venue, subject) {
  const name = String(venue?.name || '')
  if (subject === 'SUBJECT2' && name.includes('科目三') && !name.includes('科目二')) {
    return false
  }
  if (subject === 'SUBJECT3' && name.includes('科目二') && !name.includes('科目三')) {
    return false
  }
  return true
}

const filteredVenues = computed(() => {
  const kw = venueKeyword.value.trim().toLowerCase()
  const bySubject = venueOpts.value.filter((v) => matchesVenueSubject(v, form.examSubject))
  const pool = bySubject.length ? bySubject : venueOpts.value
  if (!kw) return pool
  return pool.filter((v) => String(v?.name || '').toLowerCase().includes(kw))
})

watch(
  () => form.examSubject,
  () => {
    if (form.venueName && !filteredVenues.value.some((v) => v?.name === form.venueName)) {
      form.venueName = ''
    }
  },
)

const roleScopeBadge = computed(() => {
  if (store.isStudent) return '我的报考'
  if (store.isCoach) return '带教报考'
  if (store.isSchool) return '本校范围'
  return '全平台范围'
})

const pageDescription = computed(() => {
  if (store.isCoach) {
    return '实时查看本人名下学员的报考记录与审核状态（页面可见时约每 30 秒自动刷新）。'
  }
  if (store.isStudent) {
    return '提交个人考场报考记录并追踪审核进度；考试日期请结合上方 12123 官方公布能力合理填报。'
  }
  return '集中审核驾校内部考场报考申请并支持一键导出报考明细。'
})

const emptyStateCopy = computed(() => {
  if (store.isCoach && hasActiveCoachFilter.value) {
    return {
      title: '暂无匹配报考记录',
      description: '当前筛选条件下未找到匹配记录，可调整或清空筛选条件后重试。',
    }
  }
  if (store.isCoach) {
    return {
      title: '暂无学员报考记录',
      description: '名下学员提交考场报考后将自动汇总展示（每 30 秒自动刷新）。',
    }
  }
  if (store.isStudent) {
    return {
      title: '暂无报考记录',
      description: '点击右上角「提交报考」填报考试科目与计划日期。',
    }
  }
  return {
    title: '暂无考场报考记录',
    description: '待学员提交报考申请后，可在此集中完成审核或导出台账。',
  }
})

const lastRefreshText = computed(() => {
  if (!lastRefreshAt.value) return '—'
  return lastRefreshAt.value.toLocaleTimeString('zh-CN', {
    hour: '2-digit',
    minute: '2-digit',
    second: '2-digit',
  })
})

function isTerminalStatus(row) {
  return TERMINAL_STATUSES.has(String(row?.status || '').toUpperCase())
}

function isAuditClosed(row) {
  return AUDIT_CLOSED_STATUSES.has(String(row?.status || '').toUpperCase())
}

function isApprovedStatus(row) {
  return String(row?.status || '').toUpperCase() === 'APPROVED'
}

function canExportExamIcs(row) {
  return Boolean(row?.id) && isApprovedStatus(row) && Boolean(row?.examDate)
}

async function exportExamIcs(row) {
  if (!row?.id || icsDownloadingIds.has(row.id)) return
  icsDownloadingIds.add(row.id)
  try {
    const blob = await downloadExamRegistrationIcs(row.id)
    if (disposed) return
    downloadBlob(blob, `exam-${row.id}.ics`)
    ElMessage.success('已导出考试日历日程（.ics）')
  } catch (err) {
    if (!disposed && !isHandledApiError(err)) {
      ElMessage.error(err?.message || '导出考试日历失败，请稍后重试')
    }
  } finally {
    icsDownloadingIds.delete(row.id)
  }
}

const OFFICIAL_BOOKING_LABELS = {
  NOT_BOOKED: '待 12123 预约',
  BOOKED: '12123 已提交',
  CONFIRMED: '12123 已受理',
  CANCELLED: '12123 已取消',
}

function showOfficialSyncMeta(row) {
  if (!row) return false
  return isApprovedStatus(row) || Boolean(row.officialBookingStatus && row.officialBookingStatus !== 'NOT_BOOKED')
}

function formatOfficialBookingStatus(status) {
  const key = String(status || 'NOT_BOOKED').toUpperCase()
  return OFFICIAL_BOOKING_LABELS[key] || OFFICIAL_BOOKING_LABELS.NOT_BOOKED
}

function officialSyncPillClass(status) {
  const key = String(status || 'NOT_BOOKED').toUpperCase()
  const base = 'inline-flex items-center rounded px-1.5 py-0.5 text-[10.5px] font-medium'
  if (key === 'CONFIRMED') {
    return `${base} bg-emerald-500/15 text-emerald-700 dark:text-emerald-300`
  }
  if (key === 'BOOKED') {
    return `${base} bg-blue-500/15 text-blue-700 dark:text-blue-300`
  }
  if (key === 'CANCELLED') {
    return `${base} bg-muted text-muted-foreground`
  }
  return `${base} bg-amber-500/15 text-amber-700 dark:text-amber-300`
}

async function loadReadiness({ subject = readinessSubject.value } = {}) {
  if (!store.isStudent || disposed || typeof examRegReadiness !== 'function') return
  const reqId = ++readinessRequestId
  readinessLoading.value = true
  readinessError.value = ''
  try {
    const data = await examRegReadiness(subject)
    if (!disposed && reqId === readinessRequestId) {
      readiness.value = data || null
    }
  } catch (e) {
    if (!disposed && reqId === readinessRequestId) {
      readinessError.value = e?.message || '考前资格自检加载失败'
    }
  } finally {
    if (!disposed && reqId === readinessRequestId) {
      readinessLoading.value = false
    }
  }
}

function selectReadinessSubject(subject) {
  readinessSubject.value = subject
  void loadReadiness({ subject })
}

function goMockExam(subjectNum) {
  router?.push?.({ path: '/app/mock-exam', query: { subject: String(subjectNum === 4 ? 4 : 1) } })
}

function openOfficialSyncDlg(row) {
  if (!row || !isApprovedStatus(row)) return
  officialSyncDlg.row = row
  officialSyncDlg.open = true
}

async function saveOfficialBooking(payload) {
  if (!payload?.id || officialSyncDlg.saving || typeof examRegOfficialBooking !== 'function') return
  officialSyncDlg.saving = true
  try {
    await examRegOfficialBooking(payload.id, {
      officialBookingStatus: payload.officialBookingStatus,
      officialReceiptNo: payload.officialReceiptNo || '',
    })
    if (disposed) return
    ElMessage.success('已保存交管 12123 约考进度')
    officialSyncDlg.open = false
    officialSyncDlg.row = null
    await load()
    void loadReadiness()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '保存 12123 约考进度失败')
    }
  } finally {
    if (!disposed) {
      officialSyncDlg.saving = false
    }
  }
}

function canTransitionStatus(row, targetStatus) {
  const current = String(row?.status || '').toUpperCase()
  const target = String(targetStatus || '').toUpperCase()
  if (!current) return true
  if (current === 'SUBMITTED') return target === 'APPROVED' || target === 'REJECTED'
  if (current === 'APPROVED') return target === 'PASSED' || target === 'FAILED'
  return false
}

function openResultDlg(row, initialStatus = 'PASSED') {
  resultDlg.row = row
  resultDlg.status = initialStatus
  resultDlg.score = row?.examScore != null ? String(row.examScore) : ''
  resultDlg.open = true
}

function handleResultDlgOpen(nextOpen) {
  resultDlg.open = Boolean(nextOpen)
  if (!resultDlg.open) {
    resultDlg.row = null
    resultDlg.score = ''
  }
}

async function submitResultDlg() {
  if (!resultDlg.row) return
  const scoreRaw = String(resultDlg.score ?? '').trim()
  let parsedScore
  if (scoreRaw !== '') {
    const n = Number(scoreRaw)
    if (!Number.isInteger(n) || n < 0 || n > 100) {
      ElMessage.warning('考试成绩需为 0 到 100 的整数')
      return
    }
    parsedScore = n
  }
  const targetRow = resultDlg.row
  const targetStatus = resultDlg.status
  handleResultDlgOpen(false)
  await setS(targetRow, targetStatus, parsedScore)
}

function applyCoachFilter() {
  filteredRecords.value = [...table.records]
}

function selectCoachStatus(status) {
  coachFilter.status = status
  query.current = 1
  void load()
}

function submitCoachKeyword() {
  if (coachKeywordTimer) {
    clearTimeout(coachKeywordTimer)
    coachKeywordTimer = null
  }
  query.current = 1
  void load()
}

function scheduleCoachKeywordSearch() {
  if (coachKeywordTimer) clearTimeout(coachKeywordTimer)
  coachKeywordTimer = setTimeout(() => {
    coachKeywordTimer = null
    query.current = 1
    void load()
  }, 260)
}

function resetCoachFilter() {
  if (coachKeywordTimer) {
    clearTimeout(coachKeywordTimer)
    coachKeywordTimer = null
  }
  coachFilter.status = ''
  coachFilter.studentName = ''
  coachFilter.examSubject = ''
  query.current = 1
  void load()
}

function openOfficial() {
  if (!official.officialPageUrl) return
  window.open(official.officialPageUrl, '_blank', 'noopener,noreferrer')
}

async function loadOfficial({ force = false } = {}) {
  if (store.isCoach || disposed) return
  const cached = getOfficialInfoCache()
  if (!force && cached) {
    Object.assign(official, cached)
    infoLoading.value = false
    return
  }
  const requestId = ++officialRequestId
  infoLoading.value = true
  try {
    const data = await officialExamScheduleInfo()
    if (!disposed && requestId === officialRequestId) {
      const normalized = {
        title: data?.title || '12123 官方考试能力 / 时间查询',
        description: data?.description || '',
        officialPageUrl: data?.officialPageUrl || '',
        remoteReachable: data?.remoteReachable ?? null,
      }
      setOfficialInfoCache(normalized)
      Object.assign(official, normalized)
    }
  } catch {
    if (!disposed && requestId === officialRequestId) {
      official.title = '12123 官方考试能力 / 时间查询'
      official.description =
        '暂时无法获取官方链接配置，请联系管理员检查后端 ydt.integration.official-exam-schedule-url。'
      official.officialPageUrl = ''
      official.remoteReachable = false
    }
  } finally {
    if (!disposed && requestId === officialRequestId) {
      infoLoading.value = false
    }
  }
}

async function load({ background = false } = {}) {
  if (disposed) return
  const loadId = ++latestLoadId
  if (background) {
    refreshing.value = true
  } else {
    loading.value = true
  }
  try {
    const params = { current: query.current, size: query.size }
    if (!store.isStudent) {
      if (coachFilter.status) params.status = coachFilter.status
      if (coachFilter.examSubject) params.examSubject = coachFilter.examSubject
      const kw = coachFilter.studentName?.trim()
      if (kw) params.keyword = kw
    }
    const res = await examRegPage(params)
    if (!disposed && loadId === latestLoadId) {
      table.records = Array.isArray(res?.records) ? res.records : []
      table.total = Number(res?.total || 0)
      hasLoadedOnce = true
      listError.value = ''
      lastRefreshAt.value = new Date()
      if (store.isCoach) {
        applyCoachFilter()
      }
    }
  } catch (e) {
    if (!disposed && loadId === latestLoadId && !background) {
      listError.value = e?.message || '报考记录加载失败'
    }
  } finally {
    if (!disposed && loadId === latestLoadId) {
      loading.value = false
      refreshing.value = false
    }
  }
}

async function openDlg(preset) {
  registrationContextId += 1
  saveLoading.value = false
  venueKeyword.value = ''
  const base = createEmptyForm(store.user?.learningStage)
  if (preset && typeof preset === 'object' && !('target' in preset)) {
    if (preset.examSubject) base.examSubject = preset.examSubject
    if (preset.suggestedDate) base.examDate = preset.suggestedDate
  }
  Object.assign(form, base)
  dlg.value = true
  if (!venuesLoaded.value) {
    await loadVenues()
  }
}

function onDlgClose() {
  registrationContextId += 1
  venuesLoading.value = false
  saveLoading.value = false
}

function handleDlgOpenChange(nextOpen) {
  dlg.value = Boolean(nextOpen)
  if (!nextOpen) {
    onDlgClose()
  }
}

async function loadVenues({ force = false } = {}) {
  if (disposed) return
  if (!force && venuesLoaded.value && !venueError.value) return
  const requestId = ++venuesRequestId
  const contextId = registrationContextId
  venuesLoading.value = true
  venueError.value = ''
  try {
    const res = await venuesPage({ current: 1, size: 200 })
    if (!disposed && contextId === registrationContextId && requestId === venuesRequestId) {
      venueOpts.value = Array.isArray(res?.records) ? res.records : []
      venuesLoaded.value = true
    }
  } catch (e) {
    if (!disposed && contextId === registrationContextId && requestId === venuesRequestId) {
      venueError.value = e?.message || '考场列表加载失败'
    }
  } finally {
    if (!disposed && contextId === registrationContextId && requestId === venuesRequestId) {
      venuesLoading.value = false
    }
  }
}

async function retryVenues() {
  await loadVenues({ force: true })
}

async function save() {
  if (saveLoading.value) return
  if (!form.venueName) {
    ElMessage.warning('请选择考场')
    return
  }
  const contextId = registrationContextId
  saveLoading.value = true
  try {
    await examRegCreate(form)
    if (disposed || contextId !== registrationContextId) return
    ElMessage.success('已提交')
    handleDlgOpenChange(false)
    void load()
    void loadReadiness()
  } catch (e) {
    if (!disposed && contextId === registrationContextId && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '提交失败')
    }
  } finally {
    if (!disposed && contextId === registrationContextId) {
      saveLoading.value = false
    }
  }
}

function requestStatusChange(row, status) {
  if (!row || row.id == null || !canTransitionStatus(row, status) || statusUpdating[row.id]) return
  const who = row.studentNickname || '该学员'
  const subjMap = { SUBJECT1: '科目一', SUBJECT2: '科目二', SUBJECT3: '科目三', SUBJECT4: '科目四' }
  const subj = subjMap[row.examSubject] || row.examSubject || '考试'
  const meta = {
    APPROVED: {
      title: '确认审核通过该报考申请？',
      description: `同意「${who}」报考 ${subj}（${row.examDate || ''} · ${row.venueName || ''}）。`,
      confirmText: '确认通过',
      variant: 'default',
    },
    REJECTED: {
      title: '确认拒绝该报考申请？',
      description: `拒绝「${who}」的 ${subj} 报考申请后，学员需重新提交报考。`,
      confirmText: '确认拒绝',
      variant: 'destructive',
    },
    PASSED: {
      title: '确认标记为「考试通过」？',
      description: `将「${who}」的 ${subj} 标记为考试通过，系统会自动推进该学员的学习阶段（不可自动回退）。`,
      confirmText: '确认考试通过',
      variant: 'default',
    },
    FAILED: {
      title: '确认标记为「考试未通过」？',
      description: `将「${who}」的 ${subj} 标记为未通过，并同步纳入补考预警关注。`,
      confirmText: '确认未通过',
      variant: 'destructive',
    },
  }[status]
  confirmDlg.row = row
  confirmDlg.status = status
  confirmDlg.title = meta?.title || '确认操作'
  confirmDlg.description = meta?.description || '确定执行该状态变更吗？'
  confirmDlg.confirmText = meta?.confirmText || '确认'
  confirmDlg.variant = meta?.variant || 'default'
  confirmDlg.open = true
}

async function confirmStatusChange() {
  const targetRow = confirmDlg.row
  const targetStatus = confirmDlg.status
  confirmDlg.open = false
  if (targetRow && targetStatus) {
    await setS(targetRow, targetStatus)
  }
}

async function setS(row, status, examScore) {
  const recordId = row?.id
  if (recordId == null || !canTransitionStatus(row, status) || statusUpdating[recordId]) return
  const requestId = (statusRequestIds[recordId] || 0) + 1
  statusRequestIds[recordId] = requestId
  statusUpdating[recordId] = true
  try {
    if (examScore !== undefined && examScore !== null && examScore !== '') {
      await examRegStatus(recordId, status, examScore)
    } else {
      await examRegStatus(recordId, status)
    }
  } catch (e) {
    if (!disposed && requestId === statusRequestIds[recordId]) {
      delete statusUpdating[recordId]
      if (!isHandledApiError(e)) {
        ElMessage.error(e?.message || '状态更新失败')
      }
    }
    return
  }
  if (disposed || requestId !== statusRequestIds[recordId]) return
  delete statusUpdating[recordId]
  ElMessage.success('已更新')
  await load()
}

function startAutoRefresh() {
  if (!store.isCoach) return
  stopAutoRefresh()
  refreshTimer = setInterval(() => {
    if (document.visibilityState === 'visible') {
      void load({ background: true })
    }
  }, 30000)
}

function stopAutoRefresh() {
  if (refreshTimer) {
    clearInterval(refreshTimer)
    refreshTimer = null
  }
  if (coachKeywordTimer) {
    clearTimeout(coachKeywordTimer)
    coachKeywordTimer = null
  }
}

async function exportExamRegs() {
  if (exporting.value) return
  exporting.value = true
  try {
    const blob = await reportExportExamRegs()
    if (disposed) return
    downloadBlob(blob, 'exam_registrations.csv')
    ElMessage.success('导出已开始')
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '导出失败')
    }
  } finally {
    if (!disposed) {
      exporting.value = false
    }
  }
}

onMounted(() => {
  disposed = false
  if (store.isCoach) {
    query.size = 50
  }
  void loadOfficial()
  void load()
  if (store.isStudent) {
    void loadReadiness()
  }
  startAutoRefresh()
})

onActivated(() => {
  if (!disposed) {
    startAutoRefresh()
    if (hasLoadedOnce && !listError.value) {
      void load({ background: true })
    }
  }
})

onDeactivated(() => {
  stopAutoRefresh()
  if (dlg.value) {
    handleDlgOpenChange(false)
  }
  if (officialSyncDlg.open) {
    officialSyncDlg.open = false
  }
})

onUnmounted(() => {
  disposed = true
  latestLoadId += 1
  officialRequestId += 1
  readinessRequestId += 1
  venuesRequestId += 1
  stopAutoRefresh()
})

defineExpose({
  load,
  loadOfficial,
  openOfficial,
  openDlg,
  onDlgClose,
  loadVenues,
  retryVenues,
  save,
  setS,
  applyCoachFilter,
  exportExamRegs,
  isTerminalStatus,
  table,
  displayRecords,
  filteredRecords,
  query,
  loading,
  listError,
  infoLoading,
  official,
  officialExpanded,
  dlg,
  form,
  venueOpts,
  venueError,
  venuesLoading,
  venuesLoaded,
  saveLoading,
  statusUpdating,
  coachFilter,
  lastRefreshAt,
  lastRefreshText,
})
</script>

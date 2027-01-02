<template>
  <div class="space-y-6">
    <ExamOfficialInfoCard
      v-if="!store.isCoach"
      v-model:expanded="officialExpanded"
      :official="official"
      :info-loading="infoLoading"
      @refresh="loadOfficial({ force: true })"
      @open-portal="openOfficial"
    />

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

    <ExamReadinessCard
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

    <div v-if="store.isStudent" class="grid grid-cols-1 gap-4 xl:grid-cols-12">
      <div class="xl:col-span-7">
        <PassRateGaugeCard
          :subject="readinessSubject"
          @loaded="onPredictionLoaded"
        />
      </div>
      <div class="xl:col-span-5">
        <ExamInsuranceCard
          :subject="readinessSubject"
          :predicted-pass-rate="latestPredictedPassRate"
        />
      </div>
    </div>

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

    <ExamCreateDialog
      v-model:venue-keyword="venueKeyword"
      :open="dlg"
      :form="form"
      :venue-opts="venueOpts"
      :filtered-venues="filteredVenues"
      :venue-error="venueError"
      :venues-loading="venuesLoading"
      :save-loading="saveLoading"
      :subject-options="SUBJECT_OPTIONS"
      @update:open="handleDlgOpenChange"
      @retry-venues="retryVenues"
      @save="save"
    />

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
import { resetOfficialInfoCache } from '@/utils/officialInfoCache'

export { resetOfficialInfoCache }
</script>

<script setup>
import { ref } from 'vue'
import { Calendar, Download, FilePlus2, Loader2, RefreshCw, Search } from 'lucide-vue-next'
import RoleAgentShortcut from '@/components/ai/RoleAgentShortcut.vue'
import ExamInsuranceCard from '@/components/billing/ExamInsuranceCard.vue'
import ExamCreateDialog from '@/components/exam/ExamCreateDialog.vue'
import ExamOfficialInfoCard from '@/components/exam/ExamOfficialInfoCard.vue'
import ExamOfficialSyncDialog from '@/components/exam/ExamOfficialSyncDialog.vue'
import ExamReadinessCard from '@/components/exam/ExamReadinessCard.vue'
import PassRateGaugeCard from '@/components/exam/PassRateGaugeCard.vue'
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
import { TableCell, TableHead, TableRow } from '@/components/ui/table'
import {
  WsConfirmDialog,
  WsDataTable,
  WsErrorBanner,
  WsFilterBar,
  WsPageHeader,
  WsPagination,
  WsStatusBadge,
} from '@/components/workspace'
import {
  COACH_STATUS_FILTERS,
  SUBJECT_OPTIONS,
  useExamRegistrations,
} from '@/features/exam/useExamRegistrations'

defineOptions({ name: 'WsExamRegistration' })

const {
  store,
  loading,
  refreshing,
  exporting,
  listError,
  infoLoading,
  officialExpanded,
  query,
  table,
  filteredRecords,
  dlg,
  venueOpts,
  venueKeyword,
  filteredVenues,
  venueError,
  venuesLoading,
  venuesLoaded,
  saveLoading,
  lastRefreshAt,
  lastRefreshText,
  coachFilter,
  hasActiveCoachFilter,
  form,
  statusUpdating,
  icsDownloadingIds,
  readinessSubject,
  readiness,
  readinessLoading,
  readinessError,
  officialSyncDlg,
  resultDlg,
  confirmDlg,
  official,
  displayRecords,
  roleScopeBadge,
  pageDescription,
  emptyStateCopy,
  isTerminalStatus,
  isAuditClosed,
  isApprovedStatus,
  canExportExamIcs,
  exportExamIcs,
  showOfficialSyncMeta,
  formatOfficialBookingStatus,
  officialSyncPillClass,
  loadReadiness,
  selectReadinessSubject,
  goMockExam,
  openOfficialSyncDlg,
  saveOfficialBooking,
  openResultDlg,
  handleResultDlgOpen,
  submitResultDlg,
  applyCoachFilter,
  selectCoachStatus,
  submitCoachKeyword,
  scheduleCoachKeywordSearch,
  resetCoachFilter,
  openOfficial,
  loadOfficial,
  load,
  openDlg,
  onDlgClose,
  handleDlgOpenChange,
  loadVenues,
  retryVenues,
  save,
  requestStatusChange,
  confirmStatusChange,
  setS,
  exportExamRegs,
} = useExamRegistrations()

const latestPredictedPassRate = ref(null)

function onPredictionLoaded(prediction) {
  latestPredictedPassRate.value = prediction?.coldStart ? null : (prediction?.predictedPassRate ?? null)
}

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

<template>
  <div class="space-y-6">
    <WsPageHeader
      title="培训签到"
      description="记录与查看科目二、科目三实车培训签到、学时分布与训练评分。"
      :badge="roleScopeBadge"
    >
      <template #actions>
        <RoleAgentShortcut
          v-if="store.isCoach"
          :suggestion="{ analysisType: 'TEACHING_PLAN', periodDays: 365, label: '智能分析' }"
        />
        <RoleAgentShortcut
          v-if="store.isSchool"
          :suggestion="{ analysisType: 'COACH_LOAD_REVIEW', periodDays: 365, label: '智能分析' }"
        />
        <RoleAgentShortcut
          v-if="store.isAdmin"
          :suggestion="{ analysisType: 'PLATFORM_PULSE', periodDays: 365, label: '智能分析' }"
        />

        <Button
          v-if="store.isAdmin || store.isSchool"
          type="button"
          variant="outline"
          size="sm"
          data-testid="training-export-btn"
          :disabled="exporting"
          @click="exportTrainings"
        >
          <Loader2 v-if="exporting" class="size-3.5 animate-spin" aria-hidden="true" />
          <Download v-else class="size-3.5" aria-hidden="true" />
          <span>{{ exporting ? '导出中...' : '导出培训' }}</span>
        </Button>

        <Button
          v-if="canAdd"
          type="button"
          size="sm"
          data-testid="training-add-btn"
          @click="openDlg"
        >
          <Plus class="size-3.5" aria-hidden="true" />
          <span>登记培训</span>
        </Button>
      </template>
    </WsPageHeader>

    <div
      data-testid="training-summary-strip"
      class="flex flex-wrap items-center justify-between gap-3 rounded-xl border border-border bg-card px-4 py-3 text-sm"
    >
      <div class="flex flex-wrap items-center gap-3 text-muted-foreground">
        <span class="inline-flex items-center gap-1.5 font-medium text-foreground">
          <Clock class="size-4 text-primary" aria-hidden="true" />
          <span>本页培训概览</span>
        </span>
        <span class="tabular-nums">
          本页记录 <strong class="font-semibold text-foreground">{{ table.records.length }}</strong> 条
          <span class="text-xs">（总计 {{ table.total }} 条）</span>
        </span>
      </div>

      <div class="flex flex-wrap items-center gap-2 tabular-nums">
        <Badge variant="secondary" class="font-medium">
          本页累计 {{ formattedPageHours }} 学时
        </Badge>
        <Badge variant="outline" class="font-mono text-xs font-semibold">
          {{ pageTotalMinutes }} 分钟
        </Badge>
      </div>
    </div>

    <WsErrorBanner
      v-if="loadError"
      :message="loadError"
      :loading="loading"
      test-id="trainings-error"
      retry-test-id="trainings-retry"
      @retry="load()"
    />

    <WsDataTable
      data-testid="training-table"
      aria-label="培训签到记录列表"
      min-width="720px"
      :loading="loading"
      :empty="!loading && table.records.length === 0"
      empty-title="暂无培训签到记录"
      empty-description="点击右上角「登记培训」录入实车训练记录，或通过已完成预约自动归档。"
    >
      <template #header>
        <TableRow>
          <TableHead class="w-10">#</TableHead>
          <TableHead class="w-24">学员</TableHead>
          <TableHead class="w-24">教练</TableHead>
          <TableHead class="w-20">科目</TableHead>
          <TableHead class="w-36">培训与签到时间</TableHead>
          <TableHead class="w-24">时长 / 评分</TableHead>
          <TableHead class="min-w-44">课堂内容与评语</TableHead>
        </TableRow>
      </template>

      <TableRow v-for="(row, index) in table.records" :key="row.id ?? index">
        <TableCell class="font-mono text-xs text-muted-foreground tabular-nums whitespace-nowrap">
          {{ (query.current - 1) * query.size + index + 1 }}
        </TableCell>
        <TableCell class="font-medium text-foreground whitespace-nowrap">
          {{ row.studentNickname || '—' }}
        </TableCell>
        <TableCell class="text-muted-foreground whitespace-nowrap">
          {{ row.coachNickname || '—' }}
        </TableCell>
        <TableCell class="whitespace-nowrap">
          <WsStatusBadge :value="row.subjectType" kind="subject" />
        </TableCell>
        <TableCell class="text-xs text-muted-foreground tabular-nums">
          <div class="font-medium text-foreground/85">{{ row.trainingDate || '—' }}</div>
          <div v-if="row.checkInTime" class="text-[11px] text-muted-foreground">{{ row.checkInTime }}</div>
        </TableCell>
        <TableCell class="whitespace-nowrap">
          <div class="flex flex-col items-start gap-1">
            <Badge
              variant="secondary"
              class="font-mono text-xs font-medium tabular-nums"
              :title="formatHoursHint(row.durationHours)"
            >
              {{ formatDurationPill(row.durationHours) }}
            </Badge>
            <span class="text-xs font-medium tabular-nums text-muted-foreground">
              评分：{{ row.score ?? '—' }}
            </span>
          </div>
        </TableCell>
        <TableCell class="max-w-xs text-muted-foreground">
          <div class="space-y-1">
            <p class="line-clamp-2 break-words text-xs leading-relaxed text-foreground/90" :title="row.content || ''">
              {{ row.content || '—' }}
            </p>
            <button
              v-if="row.content && String(row.content).length > 24"
              type="button"
              :data-testid="`training-content-detail-${row.id ?? index}`"
              class="text-[11px] font-medium text-primary hover:underline cursor-pointer"
              @click="openDetailRow(row)"
            >
              查看完整评语
            </button>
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

    <Dialog v-model:open="dlg" @update:open="handleDialogOpenChange">
      <DialogContent
        class="max-w-[92vw] sm:max-w-xl overflow-visible"
        @interact-outside="preventElPopperDismiss"
        @pointer-down-outside="preventElPopperDismiss"
      >
        <DialogHeader>
          <DialogTitle>登记培训</DialogTitle>
          <DialogDescription>
            选择学员与训练科目，登记本次实车培训日期、学时及课堂表现评分。
          </DialogDescription>
        </DialogHeader>

        <form class="space-y-4" @submit.prevent="save">
          <div class="max-h-[calc(90vh-11rem)] space-y-4 overflow-y-auto pr-1">
            <Alert v-if="optionsError" variant="destructive" data-testid="training-options-error">
              <AlertCircle class="size-4" aria-hidden="true" />
              <div class="col-start-2 flex flex-wrap items-center justify-between gap-2">
                <div class="space-y-0.5">
                  <AlertTitle>候选项加载失败</AlertTitle>
                  <AlertDescription>{{ optionsError }}</AlertDescription>
                </div>
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  data-testid="training-options-retry"
                  :disabled="optionsLoading"
                  @click="loadOptions"
                >
                  重试
                </Button>
              </div>
            </Alert>

            <Alert
              v-if="store.isCoach && !optionsLoading && !optionsError && studentOpts.length === 0"
              data-testid="training-empty-roster-alert"
              class="border-amber-200 bg-amber-50/80 text-amber-900 dark:border-amber-800 dark:bg-amber-950/40 dark:text-amber-200"
            >
              <AlertCircle class="size-4 text-amber-600 dark:text-amber-400" aria-hidden="true" />
              <AlertTitle>暂无绑定学员</AlertTitle>
              <AlertDescription>
                当前名下暂无绑定学员，无法登记培训，请联系驾校分配学员。
              </AlertDescription>
            </Alert>

            <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <div class="space-y-1.5 sm:col-span-2">
                <div class="flex items-center justify-between gap-2">
                  <Label>学员 <span class="text-destructive">*</span></Label>
                  <span class="text-xs text-muted-foreground tabular-nums">
                    可选 {{ filteredStudents.length }} / {{ studentOpts.length }} 人
                  </span>
                </div>
                <div class="grid grid-cols-1 gap-2 sm:grid-cols-2">
                  <div class="relative">
                    <Search
                      class="pointer-events-none absolute top-1/2 left-2.5 size-3.5 -translate-y-1/2 text-muted-foreground"
                      aria-hidden="true"
                    />
                    <Input
                      v-model="studentKeyword"
                      data-testid="training-student-search"
                      aria-label="筛选学员"
                      placeholder="输入姓名关键字筛选学员..."
                      class="pl-8"
                    />
                  </div>
                  <Select v-model="form.studentId" :disabled="optionsLoading">
                    <SelectTrigger class="w-full" data-testid="training-field-studentId">
                      <SelectValue :placeholder="optionsLoading ? '加载学员中...' : '请选择学员'">
                        <span v-if="selectedStudentLabel" class="text-foreground">{{ selectedStudentLabel }}</span>
                        <span v-else>{{ optionsLoading ? '加载学员中...' : '请选择学员' }}</span>
                      </SelectValue>
                    </SelectTrigger>
                    <SelectContent>
                      <SelectItem
                        v-for="s in filteredStudents"
                        :key="s.id"
                        :value="s.id"
                      >
                        {{ formatStudentOptionLabel(s) }}
                      </SelectItem>
                      <div
                        v-if="filteredStudents.length === 0"
                        data-testid="training-student-empty"
                        class="px-2 py-3 text-center text-xs text-muted-foreground"
                      >
                        未找到匹配学员
                      </div>
                    </SelectContent>
                  </Select>
                </div>
              </div>

              <div v-if="store.isAdmin || store.isSchool" class="space-y-1.5">
                <Label>教练</Label>
                <Select v-model="form.coachId" :disabled="optionsLoading">
                  <SelectTrigger class="w-full" data-testid="training-field-coachId">
                    <SelectValue placeholder="请选择带教教练" />
                  </SelectTrigger>
                  <SelectContent>
                    <SelectItem
                      v-for="c in coachOpts"
                      :key="c.coachId"
                      :value="c.coachId"
                    >
                      {{ c.nickname || c.username || `教练#${c.coachId}` }}
                    </SelectItem>
                    <div
                      v-if="coachOpts.length === 0"
                      data-testid="training-coach-empty"
                      class="px-2 py-3 text-center text-xs text-muted-foreground"
                    >
                      暂无可选教练
                    </div>
                  </SelectContent>
                </Select>
              </div>

              <div class="space-y-1.5" :class="{ 'sm:col-span-2': !(store.isAdmin || store.isSchool) }">
                <Label>科目 <span class="text-destructive">*</span></Label>
                <div role="group" aria-label="培训科目" class="grid grid-cols-2 gap-2">
                  <Button
                    v-for="item in SUBJECT_OPTIONS"
                    :key="item.value"
                    type="button"
                    size="sm"
                    :variant="form.subjectType === item.value ? 'default' : 'outline'"
                    :aria-pressed="form.subjectType === item.value"
                    :data-testid="`training-subject-${item.value}`"
                    @click="form.subjectType = item.value"
                  >
                    {{ item.label }}
                  </Button>
                </div>
              </div>

              <div class="space-y-1.5">
                <Label>培训日期 <span class="text-destructive">*</span></Label>
                <el-date-picker
                  v-model="form.trainingDate"
                  type="date"
                  value-format="YYYY-MM-DD"
                  placeholder="选择培训日期"
                  :append-to="datePopperHostRef || undefined"
                  class="w-full!"
                  data-testid="training-field-date"
                />
              </div>

              <div class="space-y-1.5">
                <div class="flex items-center justify-between gap-2">
                  <Label for="training-duration">学时（小时）</Label>
                  <span class="text-xs text-muted-foreground tabular-nums">
                    约 {{ formDurationMinutes }} 分钟
                  </span>
                </div>
                <Input
                  id="training-duration"
                  type="number"
                  min="0.5"
                  max="12"
                  step="0.5"
                  :model-value="form.durationHours ?? ''"
                  data-testid="training-field-durationHours"
                  class="tabular-nums"
                  @update:model-value="form.durationHours = parseOptionalNumber($event, 0)"
                />
              </div>

              <div class="space-y-1.5">
                <Label for="training-score">评分（0–100）</Label>
                <Input
                  id="training-score"
                  type="number"
                  min="0"
                  max="100"
                  :model-value="form.score ?? ''"
                  data-testid="training-field-score"
                  class="tabular-nums"
                  @update:model-value="form.score = parseOptionalNumber($event, null)"
                />
              </div>

              <div class="space-y-2 sm:col-span-2">
                <TrainingCommentAiHelper
                  :subject-type="form.subjectType"
                  :student-id="form.studentId"
                  :score="form.score"
                  :duration-hours="form.durationHours"
                  :reset-generation="expandRequestId"
                  @apply-comment="handleApplyAiComment"
                />

                <div class="flex items-center justify-between gap-2">
                  <Label for="training-content">培训内容</Label>
                  <span
                    data-testid="training-content-counter"
                    class="text-xs text-muted-foreground tabular-nums"
                  >
                    {{ (form.content || '').length }} / 512
                  </span>
                </div>
                <Textarea
                  id="training-content"
                  v-model="form.content"
                  rows="3"
                  maxlength="512"
                  data-testid="training-field-content"
                  placeholder="例如：倒车入库、侧方位停车与坡道起步综合练习"
                />

                <div
                  v-if="canSyncImToStudent"
                  data-testid="training-sync-im-box"
                  class="rounded-lg border border-border bg-muted/35 px-3 py-2 space-y-1"
                >
                  <label class="flex items-center gap-2 text-xs font-medium text-foreground cursor-pointer">
                    <input
                      v-model="syncImToStudent"
                      type="checkbox"
                      data-testid="training-sync-im-checkbox"
                      class="accent-blue-600"
                    />
                    <span>保存后同步将课堂评语发给学员（站内 IM）</span>
                  </label>
                  <p v-if="syncImToStudent && (aiImDraft || form.content)" class="pl-5 text-[11px] text-muted-foreground line-clamp-2">
                    将发送：{{ (aiImDraft || form.content || '').trim() }}
                  </p>
                </div>
              </div>
            </div>
          </div>

          <DialogFooter>
            <Button type="button" variant="outline" :disabled="submitting" @click="handleDialogOpenChange(false)">
              取消
            </Button>
            <Button
              type="submit"
              :data-loading="String(submitting)"
              :disabled="submitting || (store.isCoach && !optionsLoading && !optionsError && studentOpts.length === 0)"
              data-testid="training-save-btn"
            >
              <Loader2 v-if="submitting" class="size-4 animate-spin" aria-hidden="true" />
              <span>保存</span>
            </Button>
          </DialogFooter>
        </form>

        <div
          ref="datePopperHostRef"
          data-testid="training-date-popper-host"
          class="absolute top-0 left-0 h-0 w-0 overflow-visible"
        />
      </DialogContent>
    </Dialog>

    <Dialog :open="Boolean(detailRow)" @update:open="(val) => { if (!val) detailRow = null }">
      <DialogContent class="max-w-[92vw] sm:max-w-lg" data-testid="training-detail-dialog">
        <DialogHeader>
          <DialogTitle>培训课堂评语详情</DialogTitle>
          <DialogDescription>
            {{ detailRow ? `${detailRow.studentNickname || '学员'} · ${detailRow.coachNickname || '教练'} · ${detailRow.trainingDate || ''}` : '' }}
          </DialogDescription>
        </DialogHeader>
        <div v-if="detailRow" class="space-y-3 text-sm">
          <div class="flex flex-wrap items-center gap-2 text-xs text-muted-foreground">
            <WsStatusBadge :value="detailRow.subjectType" kind="subject" />
            <Badge variant="secondary" class="font-mono">{{ formatDurationPill(detailRow.durationHours) }}</Badge>
            <span>评分：<strong class="text-foreground">{{ detailRow.score ?? '—' }}</strong></span>
            <span v-if="detailRow.checkInTime">签到：{{ detailRow.checkInTime }}</span>
          </div>
          <div class="rounded-lg border border-border bg-[var(--ws-surface-muted,#f8fafc)] p-3.5 text-sm leading-relaxed whitespace-pre-wrap text-foreground">
            {{ detailRow.content || '暂无评语' }}
          </div>
        </div>
        <DialogFooter>
          <Button type="button" variant="outline" @click="detailRow = null">关闭</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  </div>
</template>

<script setup>
import { computed, onActivated, onBeforeUnmount, onDeactivated, onMounted, reactive, ref, watch } from 'vue'
import { AlertCircle, Clock, Download, Loader2, Plus, Search } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import {
  coachOptions,
  reportExportTrainings,
  studentsOptions,
  trainingCreate,
  trainingsPage,
} from '@/api/biz'
import { chatOpenDirect, chatSendMessage } from '@/api/chat'
import { isHandledApiError } from '@/api/request'
import RoleAgentShortcut from '@/components/ai/RoleAgentShortcut.vue'
import TrainingCommentAiHelper from '@/components/teaching/TrainingCommentAiHelper.vue'
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert'
import { Badge } from '@/components/ui/badge'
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
  WsDataTable,
  WsErrorBanner,
  WsPageHeader,
  WsPagination,
  WsStatusBadge,
} from '@/components/workspace'
import { useUserStore } from '@/stores/user'
import { downloadBlob } from '@/utils/download'

defineOptions({ name: 'WsTrainingList' })

const SUBJECT_OPTIONS = [
  { value: 'SUBJECT2', label: '科目二' },
  { value: 'SUBJECT3', label: '科目三' },
]

function createEmptyForm() {
  return {
    studentId: null,
    coachId: null,
    subjectType: 'SUBJECT2',
    trainingDate: '',
    durationHours: 2,
    score: 100,
    content: '',
  }
}

function parseOptionalNumber(val, fallback) {
  if (val === '' || val === null || val === undefined) return fallback
  const num = Number(val)
  return Number.isFinite(num) ? num : fallback
}

function toDurationMinutes(durationHours) {
  if (durationHours === null || durationHours === undefined || durationHours === '') return null
  const num = Number(durationHours)
  if (!Number.isFinite(num) || num < 0) return null
  return Math.round(num * 60)
}

function formatDurationPill(durationHours) {
  const minutes = toDurationMinutes(durationHours)
  return minutes === null ? '—' : `${minutes} 分钟`
}

function formatHoursHint(durationHours) {
  if (durationHours === null || durationHours === undefined || durationHours === '') return ''
  return `${durationHours} 学时`
}

function formatStudentOptionLabel(student) {
  if (!student) return ''
  return `${student.nickname || `学员#${student.id}`}${student.coachNickname ? `（${student.coachNickname}）` : ''}`
}

function preventElPopperDismiss(event) {
  const target = event?.target || event?.detail?.originalEvent?.target
  if (target?.closest?.('.el-popper, .el-picker-panel, .el-select-dropdown')) {
    event.preventDefault()
  }
}

function makeTrainingClientMsgId() {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return `train-${crypto.randomUUID()}`
  }
  return `train-${Date.now()}-${Math.random().toString(16).slice(2, 10)}`
}

const store = useUserStore()
const canAdd = computed(() => store.isAdmin || store.isSchool || store.isCoach)
const loading = ref(false)
const refreshing = ref(false)
const loadError = ref('')
const exporting = ref(false)
const query = reactive({ current: 1, size: 10 })
const table = reactive({ records: [], total: 0 })
const dlg = ref(false)
const detailRow = ref(null)

function openDetailRow(row) {
  detailRow.value = row || null
}
const datePopperHostRef = ref(null)
const studentOpts = ref([])
const coachOpts = ref([])
const studentKeyword = ref('')
const optionsLoading = ref(false)
const optionsError = ref('')
const submitting = ref(false)
const form = reactive(createEmptyForm())
const syncImToStudent = ref(false)
const aiImDraft = ref('')
const expandRequestId = ref(0)

let latestLoadId = 0
let latestOptionsLoadId = 0
let hasLoadedOnce = false
let disposed = false

const roleScopeBadge = computed(() => {
  if (store.isStudent) return '我的培训'
  if (store.isCoach) return '带教培训'
  if (store.isSchool) return '本校范围'
  return '全平台范围'
})

const pageTotalMinutes = computed(() =>
  table.records.reduce((sum, row) => sum + (toDurationMinutes(row?.durationHours) ?? 0), 0),
)

const formattedPageHours = computed(() => {
  const hours = table.records.reduce((sum, row) => {
    const val = Number(row?.durationHours)
    return sum + (Number.isFinite(val) && val > 0 ? val : 0)
  }, 0)
  const rounded = Math.round(hours * 10) / 10
  return Number.isInteger(rounded) ? String(rounded) : rounded.toFixed(1)
})

const formDurationMinutes = computed(() => toDurationMinutes(form.durationHours) ?? 0)

const selectedStudent = computed(() => {
  if (form.studentId === null || form.studentId === undefined || form.studentId === '') return null
  return studentOpts.value.find((s) => s.id === form.studentId) || null
})

const canSyncImToStudent = computed(() => Boolean(store.isCoach && selectedStudent.value?.userId))

const selectedStudentLabel = computed(() => {
  if (form.studentId === null || form.studentId === undefined || form.studentId === '') return ''
  return selectedStudent.value ? formatStudentOptionLabel(selectedStudent.value) : `学员#${form.studentId}`
})

watch(
  [() => form.studentId, () => form.subjectType],
  () => {
    aiImDraft.value = ''
    if (!canSyncImToStudent.value) {
      syncImToStudent.value = false
    }
  },
)

function handleApplyAiComment(result) {
  if (!result) return
  if (typeof result.content === 'string' && result.content.trim()) {
    form.content = result.content.trim().slice(0, 512)
  }
  aiImDraft.value = typeof result.imMessageDraft === 'string' ? result.imMessageDraft.trim() : ''
}

const filteredStudents = computed(() => {
  const kw = studentKeyword.value.trim().toLowerCase()
  if (!kw) return studentOpts.value
  return studentOpts.value.filter((s) =>
    [s?.nickname, s?.username, s?.phone, s?.coachNickname].some((v) =>
      String(v || '').toLowerCase().includes(kw),
    ),
  )
})

async function loadStudents(optionsLoadId) {
  try {
    const res = await studentsOptions({ limit: 100 })
    if (!disposed && optionsLoadId === latestOptionsLoadId) {
      studentOpts.value = Array.isArray(res) ? res : []
    }
  } catch (err) {
    if (!disposed && optionsLoadId === latestOptionsLoadId) {
      optionsError.value = err?.message || '学员加载失败，请重试'
    }
  }
}

async function loadCoaches(optionsLoadId) {
  if (!(store.isAdmin || store.isSchool)) return
  try {
    const res = await coachOptions()
    if (!disposed && optionsLoadId === latestOptionsLoadId) {
      coachOpts.value = Array.isArray(res) ? res : []
    }
  } catch (err) {
    if (!disposed && optionsLoadId === latestOptionsLoadId) {
      optionsError.value = err?.message || '教练加载失败，请重试'
    }
  }
}

async function loadOptions() {
  const optionsLoadId = ++latestOptionsLoadId
  optionsLoading.value = true
  optionsError.value = ''
  try {
    await Promise.all([loadStudents(optionsLoadId), loadCoaches(optionsLoadId)])
    if (
      !disposed &&
      dlg.value &&
      optionsLoadId === latestOptionsLoadId &&
      store.isCoach &&
      studentOpts.value.length === 1 &&
      !form.studentId
    ) {
      form.studentId = studentOpts.value[0].id
    }
  } finally {
    if (!disposed && optionsLoadId === latestOptionsLoadId) {
      optionsLoading.value = false
    }
  }
}

function resetForm() {
  Object.assign(form, createEmptyForm())
  studentKeyword.value = ''
  syncImToStudent.value = false
  aiImDraft.value = ''
  expandRequestId.value += 1
}

function handleDialogOpenChange(open) {
  if (!open) {
    dlg.value = false
    resetForm()
  }
}

async function openDlg() {
  resetForm()
  dlg.value = true
  await loadOptions()
}

async function load({ background = false } = {}) {
  const loadId = ++latestLoadId
  if (background) {
    refreshing.value = true
  } else {
    loading.value = true
    loadError.value = ''
  }

  try {
    const res = await trainingsPage({ current: query.current, size: query.size })
    if (!disposed && loadId === latestLoadId) {
      table.records = Array.isArray(res?.records) ? res.records : []
      table.total = Number(res?.total || 0)
      hasLoadedOnce = true
      loadError.value = ''
    }
  } catch (err) {
    if (!disposed && loadId === latestLoadId && !background) {
      loadError.value = err?.message || '培训记录加载失败，请重试'
    }
  } finally {
    if (!disposed && loadId === latestLoadId) {
      loading.value = false
      refreshing.value = false
    }
  }
}

async function save() {
  if (submitting.value) return
  if (!form.studentId) {
    ElMessage.warning('请选择学员')
    return
  }
  if (!form.trainingDate) {
    ElMessage.warning('请选择培训日期')
    return
  }
  const payload = { ...form }
  if (store.isCoach) {
    delete payload.coachId
  }
  const shouldSyncIm = Boolean(store.isCoach && syncImToStudent.value && selectedStudent.value?.userId)
  const targetStudentUserId = selectedStudent.value?.userId ?? null
  const imText = String(aiImDraft.value || form.content || '').trim()

  submitting.value = true
  try {
    await trainingCreate(payload)
    if (disposed) return
    syncImToStudent.value = false
    aiImDraft.value = ''
    if (shouldSyncIm && targetStudentUserId && imText) {
      try {
        const conv = await chatOpenDirect(targetStudentUserId, { silentError: true })
        if (!conv?.id) throw new Error('未能打开学员私聊会话')
        await chatSendMessage(
          conv.id,
          {
            clientMsgId: makeTrainingClientMsgId(),
            msgType: 'TEXT',
            content: imText,
          },
          { silentError: true },
        )
        if (!disposed) {
          ElMessage.success('培训已保存，并已同步发送课堂评语给学员')
        }
      } catch {
        if (!disposed) {
          ElMessage.warning('培训已保存，但站内 IM 同步发送失败，可在消息中心手动联系学员')
        }
      }
    } else {
      ElMessage.success('已保存')
    }
    dlg.value = false
    await load()
  } catch (err) {
    if (!disposed && !isHandledApiError(err)) {
      ElMessage.error(err?.message || '培训保存失败，请重试')
    }
  } finally {
    submitting.value = false
  }
}

async function exportTrainings() {
  if (exporting.value) return
  exporting.value = true
  try {
    const blob = await reportExportTrainings()
    if (disposed) return
    downloadBlob(blob, 'trainings.csv')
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
  if (dlg.value) {
    dlg.value = false
    resetForm()
  } else {
    syncImToStudent.value = false
    aiImDraft.value = ''
    expandRequestId.value += 1
  }
  latestOptionsLoadId += 1
  optionsLoading.value = false
})

onBeforeUnmount(() => {
  disposed = true
  latestLoadId += 1
  latestOptionsLoadId += 1
})

defineExpose({
  openDlg,
  loadOptions,
  resetForm,
  load,
  save,
  exportTrainings,
  dlg,
  form,
  studentOpts,
  coachOpts,
  studentKeyword,
  filteredStudents,
  optionsLoading,
  optionsError,
  submitting,
  table,
  loading,
  loadError,
  query,
  syncImToStudent,
  aiImDraft,
  expandRequestId,
  selectedStudent,
})
</script>

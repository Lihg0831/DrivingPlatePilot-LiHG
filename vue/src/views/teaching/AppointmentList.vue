<template>
  <div class="space-y-6">
    <WsPageHeader
      title="练车预约"
      :description="pageDescription"
      :badge="roleScopeBadge"
    >
      <template #actions>
        <RoleAgentShortcut
          v-if="store.isCoach"
          :suggestion="{ analysisType: 'TEACHING_PLAN', periodDays: 365, label: '智能分析' }"
        />
        <RoleAgentShortcut
          v-if="store.isSchool"
          :suggestion="{ analysisType: 'OPERATIONS_PULSE', periodDays: 365, label: '智能分析' }"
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
          data-testid="appointment-export-btn"
          :disabled="exporting"
          @click="exportAppointments"
        >
          <Loader2 v-if="exporting" class="size-3.5 animate-spin" aria-hidden="true" />
          <Download v-else class="size-3.5" aria-hidden="true" />
          <span>{{ exporting ? '导出中...' : '导出预约' }}</span>
        </Button>

        <Button
          v-if="store.isStudent"
          type="button"
          size="sm"
          data-testid="appointment-add-btn"
          @click="openDlg"
        >
          <CalendarPlus class="size-3.5" aria-hidden="true" />
          <span>预约练车</span>
        </Button>
      </template>
    </WsPageHeader>

    <WsFilterBar>
      <div role="group" aria-label="按预约状态筛选" class="flex flex-wrap items-center gap-1.5">
        <Button
          v-for="item in STATUS_FILTERS"
          :key="item.testId"
          type="button"
          size="sm"
          :variant="query.status === item.value ? 'default' : 'outline'"
          :aria-pressed="query.status === item.value"
          :data-testid="item.testId"
          @click="selectStatus(item.value)"
        >
          {{ item.label }}
        </Button>
      </div>

      <template #actions>
        <div class="flex items-center gap-2 text-xs text-muted-foreground tabular-nums">
          <span>共 {{ table.total }} 条预约</span>
          <Button
            v-if="query.status"
            type="button"
            variant="ghost"
            size="sm"
            data-testid="appointment-filter-reset"
            :disabled="loading"
            @click="selectStatus('')"
          >
            重置
          </Button>
        </div>
      </template>
    </WsFilterBar>

    <WsErrorBanner
      v-if="loadError"
      :message="loadError"
      :loading="loading"
      test-id="appointments-error"
      retry-test-id="appointments-retry"
      @retry="load()"
    />

    <WsDataTable
      data-testid="appointment-table"
      aria-label="练车预约列表"
      min-width="680px"
      :loading="loading"
      :empty="!loading && table.records.length === 0"
      empty-title="暂无练车预约"
      :empty-description="emptyDescription"
    >
      <template #header>
        <TableRow>
          <TableHead class="w-10">#</TableHead>
          <TableHead class="min-w-24">学员</TableHead>
          <TableHead class="min-w-24">教练</TableHead>
          <TableHead class="w-20">科目</TableHead>
          <TableHead class="min-w-36">预约时间与备注</TableHead>
          <TableHead class="min-w-24">教练车</TableHead>
          <TableHead class="w-20">状态</TableHead>
          <TableHead class="w-48 text-right ws-sticky-action">操作</TableHead>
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
          <div class="flex flex-wrap items-center gap-1.5 font-medium text-foreground/90 whitespace-nowrap">
            <span>{{ row.appointmentTime || '—' }}</span>
            <span
              v-if="row.durationMinutes"
              class="rounded bg-muted px-1.5 py-0.5 text-[10.5px] font-normal text-muted-foreground"
            >
              {{ row.durationMinutes }}分钟
            </span>
          </div>
          <div v-if="row.remark" class="mt-0.5 max-w-44 truncate text-[11px] text-muted-foreground" :title="row.remark">
            备注：{{ row.remark }}
          </div>
        </TableCell>
        <TableCell class="text-xs text-muted-foreground whitespace-nowrap">
          <span :data-testid="`appt-vehicle-${row.id}`">{{ row.vehiclePlateNo || '—' }}</span>
        </TableCell>
        <TableCell class="whitespace-nowrap">
          <WsStatusBadge :value="row.status" kind="status" />
        </TableCell>
        <TableCell class="text-right ws-sticky-action whitespace-nowrap">
          <div class="inline-flex items-center justify-end gap-1">
            <Button
              v-if="canExportIcs(row)"
              type="button"
              variant="ghost"
              size="sm"
              class="h-7 px-2 text-xs text-primary hover:bg-primary/10 hover:text-primary"
              :data-testid="`appt-ics-btn-${row.id}`"
              :disabled="icsDownloadingIds.has(row.id)"
              @click="exportIcs(row)"
            >
              <Calendar class="size-3.5" aria-hidden="true" />
              <span>导出日历</span>
            </Button>
            <Button
              v-if="canContactRow(row)"
              type="button"
              variant="ghost"
              size="sm"
              class="h-7 px-2 text-xs text-blue-600 hover:bg-blue-500/10 hover:text-blue-700"
              :data-testid="`appt-contact-${row.id}`"
              :disabled="contactingIds.has(row.id)"
              @click="contactParty(row)"
            >
              <MessageCircle class="size-3.5" aria-hidden="true" />
              <span>{{ store.isStudent ? '联系教练' : '联系学员' }}</span>
            </Button>
            <Button
              v-if="store.isStudent && String(row.status || '').toUpperCase() === 'BOOKED'"
              type="button"
              variant="ghost"
              size="sm"
              class="h-7 px-2 text-xs text-destructive hover:bg-destructive/10 hover:text-destructive"
              :data-testid="`student-cancel-appt-${row.id}`"
              :disabled="isRowStatusUpdating(row.id)"
              @click="requestStatusChange(row, 'CANCELLED')"
            >
              取消预约
            </Button>
            <template v-if="!store.isStudent">
              <Button
                type="button"
                variant="ghost"
                size="sm"
                class="h-7 px-2 text-xs text-primary hover:bg-primary/10 hover:text-primary"
                :data-testid="`status-${row.id}-CHECKED_IN`"
                :data-loading="String(isStatusUpdating(row.id, 'CHECKED_IN'))"
                :disabled="!canChangeStatus(row, 'CHECKED_IN') || isRowStatusUpdating(row.id)"
                @click="requestStatusChange(row, 'CHECKED_IN')"
              >
                签到
              </Button>
              <Button
                type="button"
                variant="ghost"
                size="sm"
                class="h-7 px-2 text-xs text-emerald-700 hover:bg-emerald-500/10 hover:text-emerald-700 dark:text-emerald-300"
                :data-testid="`status-${row.id}-COMPLETED`"
                :data-loading="String(isStatusUpdating(row.id, 'COMPLETED'))"
                :disabled="!canChangeStatus(row, 'COMPLETED') || isRowStatusUpdating(row.id)"
                @click="requestStatusChange(row, 'COMPLETED')"
              >
                完成
              </Button>
              <Button
                type="button"
                variant="ghost"
                size="sm"
                class="h-7 px-2 text-xs text-destructive hover:bg-destructive/10 hover:text-destructive"
                :data-testid="`status-${row.id}-CANCELLED`"
                :data-loading="String(isStatusUpdating(row.id, 'CANCELLED'))"
                :disabled="!canChangeStatus(row, 'CANCELLED') || isRowStatusUpdating(row.id)"
                @click="requestStatusChange(row, 'CANCELLED')"
              >
                取消
              </Button>
            </template>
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

    <Dialog v-model:open="dlg">
      <DialogContent
        class="max-w-[92vw] sm:max-w-lg overflow-visible"
        @interact-outside="preventElPopperDismiss"
        @pointer-down-outside="preventElPopperDismiss"
      >
        <DialogHeader>
          <DialogTitle>预约练车</DialogTitle>
          <DialogDescription>
            选择带教教练、练习科目与练车时间，提交后可在列表中追踪签到与完成状态。
          </DialogDescription>
        </DialogHeader>

        <form class="space-y-4" @submit.prevent="saveAppt">
          <div class="max-h-[calc(90vh-11rem)] space-y-3 overflow-y-auto pr-1">
            <Alert v-if="coachError" variant="destructive" data-testid="coach-options-error">
              <AlertCircle class="size-4" aria-hidden="true" />
              <div class="col-start-2 flex flex-wrap items-center justify-between gap-2">
                <div class="space-y-0.5">
                  <AlertTitle>教练列表加载失败</AlertTitle>
                  <AlertDescription>{{ coachError }}</AlertDescription>
                </div>
                <Button
                  type="button"
                  variant="outline"
                  size="sm"
                  data-testid="coach-options-retry"
                  :disabled="coachLoading"
                  @click="loadCoaches"
                >
                  重试
                </Button>
              </div>
            </Alert>

            <div class="space-y-1.5">
              <div class="flex items-center justify-between gap-2">
                <Label>教练 <span class="text-destructive">*</span></Label>
                <span
                  v-if="coachLoading"
                  data-testid="coach-loading-indicator"
                  class="inline-flex items-center gap-1 text-xs text-muted-foreground"
                >
                  <Loader2 class="size-3 animate-spin" aria-hidden="true" />
                  <span>加载教练列表中...</span>
                </span>
              </div>
              <Select v-model="form.coachId" :disabled="coachLoading">
                <SelectTrigger class="w-full" data-testid="appointment-field-coachId">
                  <SelectValue :placeholder="coachLoading ? '正在加载教练...' : '请选择带教教练'" />
                </SelectTrigger>
                <SelectContent>
                  <SelectItem
                    v-for="c in coaches"
                    :key="c.coachId"
                    :value="c.coachId"
                  >
                    {{ c.nickname || c.username || `教练#${c.coachId}` }}（{{ c.specialty || '-' }}）
                  </SelectItem>
                  <div
                    v-if="coaches.length === 0"
                    data-testid="appointment-coach-empty"
                    class="px-2 py-3 text-center text-xs text-muted-foreground"
                  >
                    暂无可选教练
                  </div>
                </SelectContent>
              </Select>
            </div>

            <div class="space-y-1.5">
              <Label>科目 <span class="text-destructive">*</span></Label>
              <div role="group" aria-label="练习科目" class="grid grid-cols-2 gap-2">
                <Button
                  v-for="item in SUBJECT_OPTIONS"
                  :key="item.value"
                  type="button"
                  size="sm"
                  :variant="form.subjectType === item.value ? 'default' : 'outline'"
                  :aria-pressed="form.subjectType === item.value"
                  :data-testid="`appointment-subject-${item.value}`"
                  @click="form.subjectType = item.value"
                >
                  {{ item.label }}
                </Button>
              </div>
            </div>

            <div class="space-y-1.5">
              <Label>练车时长</Label>
              <div role="group" aria-label="练车时长" class="grid grid-cols-4 gap-1.5">
                <Button
                  v-for="mins in DURATION_OPTIONS"
                  :key="mins"
                  type="button"
                  size="sm"
                  :variant="durationMinutes === mins ? 'default' : 'outline'"
                  :aria-pressed="durationMinutes === mins"
                  :data-testid="`appointment-duration-${mins}`"
                  @click="durationMinutes = mins"
                >
                  {{ mins }}分钟
                </Button>
              </div>
            </div>

            <div class="space-y-1.5">
              <Label>预约时间 <span class="text-destructive">*</span></Label>
              <el-date-picker
                v-model="form.appointmentTime"
                type="datetime"
                value-format="YYYY-MM-DD HH:mm:ss"
                placeholder="请选择预约练车时间"
                :disabled-date="disablePastDates"
                :placement="isCompactViewport ? 'top-start' : 'bottom-start'"
                popper-class="ydt-appointment-date-popper"
                :append-to="datePopperHostRef || undefined"
                class="w-full!"
                data-testid="appointment-field-time"
              />
              <div
                v-if="form.coachId && (slotsLoading || availableSlots.length > 0)"
                data-testid="appointment-available-slots"
                class="rounded-lg border border-border/70 bg-muted/25 p-2 space-y-1.5"
              >
                <div class="flex items-center justify-between text-[11px] text-muted-foreground">
                  <span>推荐空闲时段（{{ slotQueryDate }}）</span>
                  <span v-if="slotsLoading">查询中...</span>
                </div>
                <div v-if="availableSlots.length > 0" class="flex flex-wrap gap-1.5">
                  <button
                    v-for="slot in availableSlots"
                    :key="slot.startTime"
                    type="button"
                    :disabled="!slot.available"
                    :title="slot.available ? `点击选择 ${slot.label}` : (slot.unavailableReason || '不可预约')"
                    class="rounded-md border px-2 py-1 text-[11px] tabular-nums transition-colors"
                    :class="slot.available
                      ? (form.appointmentTime === slot.startTime
                        ? 'border-primary bg-primary text-primary-foreground cursor-pointer'
                        : 'border-border bg-card text-foreground hover:border-primary/60 cursor-pointer')
                      : 'border-border/50 bg-muted text-muted-foreground/60 line-through cursor-not-allowed'"
                    @click="slot.available && (form.appointmentTime = slot.startTime)"
                  >
                    {{ slot.label }}
                    <span v-if="!slot.available && slot.unavailableReason" class="ml-0.5 text-[10px]">
                      ({{ slot.unavailableReason }})
                    </span>
                  </button>
                </div>
              </div>
            </div>

            <div v-if="vehicles.length > 0" class="space-y-1.5">
              <Label>可选教练车（不选则自动匹配教练默认车辆）</Label>
              <Select
                :model-value="selectedVehicleId ? String(selectedVehicleId) : AUTO_VEHICLE_VALUE"
                @update:model-value="selectedVehicleId = $event === AUTO_VEHICLE_VALUE ? null : Number($event)"
              >
                <SelectTrigger class="w-full" data-testid="appointment-field-vehicleId">
                  <SelectValue placeholder="自动匹配教练默认车辆" />
                </SelectTrigger>
                <SelectContent>
                  <SelectItem :value="AUTO_VEHICLE_VALUE">自动匹配教练默认车辆</SelectItem>
                  <SelectItem
                    v-for="v in vehicles"
                    :key="v.id"
                    :value="String(v.id)"
                  >
                    {{ v.plateNo }}（{{ v.transmissionType }} · {{ v.modelName || '标准教练车' }}）
                  </SelectItem>
                </SelectContent>
              </Select>
            </div>

            <div class="space-y-1.5">
              <Label for="appointment-remark">备注</Label>
              <Textarea
                id="appointment-remark"
                v-model="form.remark"
                rows="2"
                data-testid="appointment-field-remark"
                placeholder="可选，填写练车项目或时间说明"
              />
            </div>
          </div>

          <DialogFooter>
            <Button type="button" variant="outline" :disabled="submitting" @click="dlg = false">
              取消
            </Button>
            <Button
              type="submit"
              :data-loading="String(submitting)"
              :disabled="submitting"
              data-testid="appointment-submit-btn"
            >
              <Loader2 v-if="submitting" class="size-4 animate-spin" aria-hidden="true" />
              <span>提交</span>
            </Button>
          </DialogFooter>
        </form>

        <div
          ref="datePopperHostRef"
          data-testid="appointment-date-popper-host"
          class="absolute top-0 left-0 h-0 w-0 overflow-visible"
        />
      </DialogContent>
    </Dialog>

    <WsConfirmDialog
      v-model:open="confirmDlg.open"
      :title="confirmDlg.title"
      :description="confirmDlg.description"
      :confirm-text="confirmDlg.confirmText"
      :variant="confirmDlg.variant"
      :loading="Boolean(confirmDlg.row && isRowStatusUpdating(confirmDlg.row.id))"
      @confirm="confirmStatusChange"
    />
  </div>
</template>

<script setup>
import { computed, onActivated, onBeforeUnmount, onDeactivated, onMounted, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { AlertCircle, Calendar, CalendarPlus, Download, Loader2, MessageCircle } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import { downloadAppointmentIcs } from '@/api/externalNotify'
import {
  appointmentCreate,
  appointmentsPage,
  appointmentStatus,
  coachOptions,
  reportExportAppointments,
} from '@/api/biz'
import { fetchAvailableSlots, fetchVehicles } from '@/api/teachingOps'
import { chatListContacts, chatOpenDirect, chatSendMessage } from '@/api/chat'
import { isHandledApiError } from '@/api/request'
import RoleAgentShortcut from '@/components/ai/RoleAgentShortcut.vue'
import { Alert, AlertDescription, AlertTitle } from '@/components/ui/alert'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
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

defineOptions({ name: 'WsAppointmentList' })

const STATUS_FILTERS = [
  { value: '', label: '全部', testId: 'status-filter-ALL' },
  { value: 'BOOKED', label: '已预约', testId: 'status-filter-BOOKED' },
  { value: 'CHECKED_IN', label: '已签到', testId: 'status-filter-CHECKED_IN' },
  { value: 'COMPLETED', label: '已完成', testId: 'status-filter-COMPLETED' },
  { value: 'CANCELLED', label: '已取消', testId: 'status-filter-CANCELLED' },
]

const SUBJECT_OPTIONS = [
  { value: 'SUBJECT2', label: '科目二' },
  { value: 'SUBJECT3', label: '科目三' },
]

const DURATION_OPTIONS = [60, 90, 120, 180]
const AUTO_VEHICLE_VALUE = '__AUTO__'

const ALLOWED_TRANSITIONS = {
  BOOKED: ['CHECKED_IN', 'COMPLETED', 'CANCELLED'],
  CHECKED_IN: ['COMPLETED', 'CANCELLED'],
}

function createEmptyForm() {
  return {
    coachId: null,
    subjectType: 'SUBJECT2',
    appointmentTime: '',
    remark: '',
  }
}

function preventElPopperDismiss(event) {
  const target = event?.target || event?.detail?.originalEvent?.target
  if (target?.closest?.('.el-popper, .el-picker-panel, .el-select-dropdown')) {
    event.preventDefault()
  }
}

function disablePastDates(date) {
  if (!date) return false
  const startOfToday = new Date()
  startOfToday.setHours(0, 0, 0, 0)
  return date.getTime() < startOfToday.getTime()
}

const store = useUserStore()
const router = useRouter()
const contactingIds = reactive(new Set())
const icsDownloadingIds = reactive(new Set())
const isCompactViewport = ref(typeof window !== 'undefined' && window.innerWidth <= 640)
function syncViewport() {
  if (typeof window !== 'undefined') {
    isCompactViewport.value = window.innerWidth <= 640
  }
}
const loading = ref(false)
const refreshing = ref(false)
const loadError = ref('')
const exporting = ref(false)
const query = reactive({ current: 1, size: 10, status: '' })
const table = reactive({ records: [], total: 0 })
const dlg = ref(false)
const datePopperHostRef = ref(null)
const coaches = ref([])
const coachLoading = ref(false)
const coachError = ref('')
const submitting = ref(false)
const statusUpdating = ref(new Set())
const form = reactive(createEmptyForm())
const durationMinutes = ref(120)
const selectedVehicleId = ref(null)
const vehicles = ref([])
const availableSlots = ref([])
const slotsLoading = ref(false)

let latestLoadId = 0
let latestCoachLoadId = 0
let latestSlotsLoadId = 0
let hasLoadedOnce = false
let disposed = false

const slotQueryDate = computed(() => {
  const raw = String(form.appointmentTime || '').trim()
  if (/^\d{4}-\d{2}-\d{2}/.test(raw)) {
    return raw.slice(0, 10)
  }
  const tomorrow = new Date(Date.now() + 86400000)
  const y = tomorrow.getFullYear()
  const m = String(tomorrow.getMonth() + 1).padStart(2, '0')
  const d = String(tomorrow.getDate()).padStart(2, '0')
  return `${y}-${m}-${d}`
})

const roleScopeBadge = computed(() => {
  if (store.isStudent) return '我的预约'
  if (store.isCoach) return '带教预约'
  if (store.isSchool) return '本校范围'
  return '全平台范围'
})

const pageDescription = computed(() => {
  if (store.isStudent) return '查看个人练车预约进展，并按教练排期发起新的科目二/科目三练车预约。'
  if (store.isCoach) return '管理名下学员练车预约，完成现场签到核验与训练完结登记。'
  return '管理练车预约时段、现场签到状态与完课流转，支持导出预约明细。'
})

const emptyDescription = computed(() => {
  if (store.isStudent) return '可切换状态筛选条件，或点击右上角「预约练车」发起新预约。'
  return '当前筛选条件下暂无练车预约记录，可切换上方状态筛选查看。'
})

async function load({ background = false } = {}) {
  const loadId = ++latestLoadId
  if (background) {
    refreshing.value = true
  } else {
    loading.value = true
    loadError.value = ''
  }

  try {
    const params = { current: query.current, size: query.size }
    if (query.status) params.status = query.status
    const res = await appointmentsPage(params)
    if (!disposed && loadId === latestLoadId) {
      table.records = Array.isArray(res?.records) ? res.records : []
      table.total = Number(res?.total || 0)
      hasLoadedOnce = true
      loadError.value = ''
    }
  } catch (err) {
    if (!disposed && loadId === latestLoadId && !background) {
      loadError.value = err?.message || '预约加载失败，请重试'
    }
  } finally {
    if (!disposed && loadId === latestLoadId) {
      loading.value = false
      refreshing.value = false
    }
  }
}

function selectStatus(status) {
  query.status = status
  query.current = 1
  void load()
}

async function openDlg() {
  Object.assign(form, createEmptyForm())
  durationMinutes.value = 120
  selectedVehicleId.value = null
  availableSlots.value = []
  dlg.value = true
  void loadVehicles()
  await loadCoaches()
}

async function loadVehicles() {
  try {
    const res = await fetchVehicles()
    if (!disposed) {
      vehicles.value = Array.isArray(res) ? res : []
    }
  } catch {
    if (!disposed) {
      vehicles.value = []
    }
  }
}

async function loadAvailableSlots() {
  if (!dlg.value || !form.coachId) {
    availableSlots.value = []
    return
  }
  const reqId = ++latestSlotsLoadId
  slotsLoading.value = true
  try {
    const res = await fetchAvailableSlots({
      coachId: form.coachId,
      date: slotQueryDate.value,
      durationMinutes: durationMinutes.value,
    })
    if (!disposed && reqId === latestSlotsLoadId) {
      availableSlots.value = Array.isArray(res) ? res : []
    }
  } catch {
    if (!disposed && reqId === latestSlotsLoadId) {
      availableSlots.value = []
    }
  } finally {
    if (!disposed && reqId === latestSlotsLoadId) {
      slotsLoading.value = false
    }
  }
}

watch(
  [() => dlg.value, () => form.coachId, slotQueryDate, durationMinutes],
  ([open, coachId]) => {
    if (open && coachId) {
      void loadAvailableSlots()
    } else {
      availableSlots.value = []
    }
  },
)

async function loadCoaches() {
  const coachLoadId = ++latestCoachLoadId
  coachLoading.value = true
  coachError.value = ''
  try {
    const res = await coachOptions()
    if (!disposed && coachLoadId === latestCoachLoadId) {
      coaches.value = Array.isArray(res) ? res : []
    }
  } catch (err) {
    if (!disposed && coachLoadId === latestCoachLoadId) {
      coachError.value = err?.message || '教练加载失败，请重试'
    }
  } finally {
    if (!disposed && coachLoadId === latestCoachLoadId) {
      coachLoading.value = false
    }
  }
}

async function saveAppt() {
  if (submitting.value) return
  if (!form.coachId) {
    ElMessage.error('请选择教练')
    return
  }
  if (!form.appointmentTime) {
    ElMessage.error('请选择预约时间')
    return
  }
  const payload = {
    ...form,
    appointmentTime: String(form.appointmentTime).replace(' ', 'T'),
    durationMinutes: durationMinutes.value,
  }
  if (selectedVehicleId.value != null) {
    payload.vehicleId = selectedVehicleId.value
  }
  submitting.value = true
  try {
    await appointmentCreate(payload)
    if (disposed) return
    ElMessage.success('预约成功')
    dlg.value = false
    await load()
  } catch (err) {
    if (!disposed && !isHandledApiError(err)) {
      ElMessage.error(err?.message || '预约失败，请重试')
    }
  } finally {
    submitting.value = false
  }
}

const confirmDlg = reactive({
  open: false,
  row: null,
  status: '',
  title: '',
  description: '',
  confirmText: '确认',
  variant: 'default',
})

function requestStatusChange(row, status) {
  if (!canChangeStatus(row, status) || isRowStatusUpdating(row.id)) return
  const who = store.isStudent ? (row.coachNickname || '教练') : (row.studentNickname || '学员')
  const subj = row.subjectType === 'SUBJECT3' ? '科目三' : '科目二'
  const meta = {
    CHECKED_IN: {
      title: '确认学员已到场签到？',
      description: `将「${who}」的 ${subj}（${row.appointmentTime || ''}）标记为已签到。`,
      confirmText: '确认签到',
      variant: 'default',
    },
    COMPLETED: {
      title: '确认完成本次练车核销？',
      description: `将「${who}」的 ${subj}（${row.appointmentTime || ''}）标记为已完成，系统将自动归档一条培训签到记录。`,
      confirmText: '确认完成',
      variant: 'default',
    },
    CANCELLED: {
      title: '确认取消该练车预约？',
      description: `取消「${who}」在 ${row.appointmentTime || ''} 的 ${subj} 练车预约后无法恢复。`,
      confirmText: '确认取消',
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
    await chg(targetRow, targetStatus)
  }
}

async function chg(row, status) {
  if (!canChangeStatus(row, status) || isRowStatusUpdating(row.id)) return
  const updatingKey = statusKey(row.id, status)
  statusUpdating.value = new Set(statusUpdating.value).add(updatingKey)
  try {
    await appointmentStatus(row.id, status)
    if (disposed) return
    ElMessage.success('已更新')
    await load()
  } catch (err) {
    if (!disposed && !isHandledApiError(err)) {
      ElMessage.error(err?.message || '状态更新失败，请重试')
    }
  } finally {
    const next = new Set(statusUpdating.value)
    next.delete(updatingKey)
    statusUpdating.value = next
  }
}

function canChangeStatus(row, target) {
  return ALLOWED_TRANSITIONS[String(row?.status || '').toUpperCase()]?.includes(target) || false
}

function canExportIcs(row) {
  const status = String(row?.status || '').toUpperCase()
  return Boolean(row?.id) && (status === 'BOOKED' || status === 'CHECKED_IN' || status === 'COMPLETED')
}

async function exportIcs(row) {
  if (!row?.id || icsDownloadingIds.has(row.id)) return
  icsDownloadingIds.add(row.id)
  try {
    const blob = await downloadAppointmentIcs(row.id)
    if (disposed) return
    downloadBlob(blob, `appointment-${row.id}.ics`)
    ElMessage.success('已导出练车日历日程（.ics）')
  } catch (err) {
    if (!disposed && !isHandledApiError(err)) {
      ElMessage.error(err?.message || '导出日历失败，请稍后重试')
    }
  } finally {
    icsDownloadingIds.delete(row.id)
  }
}

function canContactRow(row) {
  if (!row) return false
  const status = String(row.status || '').toUpperCase()
  const active = status === 'BOOKED' || status === 'CHECKED_IN'
  if (store.isStudent) {
    return Boolean(row.coachUserId || row.coachId) && (Boolean(row.boundRelation) || active)
  }
  if (store.isCoach) {
    return Boolean(row.studentUserId || row.studentId) && (Boolean(row.boundRelation) || active)
  }
  return false
}

async function contactParty(row) {
  if (!row?.id || contactingIds.has(row.id)) return
  contactingIds.add(row.id)
  try {
    let targetUserId = store.isStudent ? row.coachUserId : row.studentUserId
    if (!targetUserId) {
      const contacts = await chatListContacts()
      const expectedRole = store.isStudent ? 'COACH' : 'STUDENT'
      const expectedName = store.isStudent ? row.coachNickname : row.studentNickname
      const matched = (Array.isArray(contacts) ? contacts : []).find(
        (c) => c.roleCode === expectedRole && (!expectedName || c.displayName === expectedName),
      )
      targetUserId = matched?.userId
    }
    if (!targetUserId) {
      ElMessage.warning('暂未找到对方消息账号，请前往消息中心联系')
      return
    }
    const conv = await chatOpenDirect(targetUserId)
    if (!conv?.id) return
    await chatSendMessage(conv.id, {
      clientMsgId: `appt-${row.id}-${Date.now()}`,
      msgType: 'CARD_APPOINTMENT',
      payload: { appointmentId: row.id },
    })
    await router?.push?.({ path: '/app/messages', query: { convId: String(conv.id) } })
  } catch (err) {
    if (!disposed && !isHandledApiError(err)) {
      ElMessage.error(err?.message || '发起约车沟通失败，请稍后重试')
    }
  } finally {
    contactingIds.delete(row.id)
  }
}

function statusKey(id, status) {
  return `${id}:${status}`
}

function isStatusUpdating(id, status) {
  return statusUpdating.value.has(statusKey(id, status))
}

function isRowStatusUpdating(id) {
  const prefix = `${id}:`
  return Array.from(statusUpdating.value).some((key) => key.startsWith(prefix))
}

async function exportAppointments() {
  if (exporting.value) return
  exporting.value = true
  try {
    const blob = await reportExportAppointments()
    if (disposed) return
    downloadBlob(blob, 'appointments.csv')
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
  syncViewport()
  if (typeof window !== 'undefined') {
    window.addEventListener('resize', syncViewport, { passive: true })
  }
  void load()
})

onActivated(() => {
  if (!disposed && hasLoadedOnce && !loadError.value) {
    void load({ background: true })
  }
})

onDeactivated(() => {
  dlg.value = false
  latestCoachLoadId += 1
  coachLoading.value = false
})

onBeforeUnmount(() => {
  disposed = true
  latestLoadId += 1
  latestCoachLoadId += 1
  if (typeof window !== 'undefined') {
    window.removeEventListener('resize', syncViewport)
  }
})

defineExpose({
  openDlg,
  loadCoaches,
  saveAppt,
  chg,
  canChangeStatus,
  exportAppointments,
  selectStatus,
  load,
  dlg,
  form,
  coaches,
  coachLoading,
  coachError,
  submitting,
  table,
  loading,
  loadError,
  query,
  statusUpdating,
})
</script>

<style>
@media (max-width: 640px) {
  .ydt-appointment-date-popper {
    max-width: calc(100vw - 24px) !important;
  }

  .ydt-appointment-date-popper .el-picker-panel {
    max-height: 58dvh;
    overflow-y: auto;
  }
}
</style>

<template>
  <div class="space-y-6">
    <WsPageHeader
      title="招生管理"
      description="审核学员报名线索、跟进来源渠道与处理进度，并支持导出招生台账。"
      :badge="store.isAdmin ? '全平台范围' : '本校范围'"
    >
      <template #actions>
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
          data-testid="enrollment-export-btn"
          :disabled="exporting"
          @click="exportEnrollments"
        >
          <Loader2 v-if="exporting" class="size-3.5 animate-spin" aria-hidden="true" />
          <Download v-else class="size-3.5" aria-hidden="true" />
          <span>{{ exporting ? '导出中...' : '导出招生' }}</span>
        </Button>

        <Button
          v-if="store.isAdmin || store.isSchool"
          type="button"
          size="sm"
          data-testid="enrollment-add-btn"
          @click="openAdd"
        >
          <Plus class="size-3.5" aria-hidden="true" />
          <span>新增线索</span>
        </Button>
      </template>
    </WsPageHeader>

    <div
      v-if="store.isAdmin || store.isSchool"
      role="tablist"
      aria-label="招生与学籍异动视图切换"
      class="inline-flex items-center rounded-lg border border-border bg-muted/40 p-1 gap-1"
    >
      <button
        type="button"
        role="tab"
        data-testid="enrollment-tab-enrollments"
        :aria-selected="activeTab === 'enrollments'"
        class="rounded-md px-3 py-1.5 text-xs font-medium transition-colors"
        :class="activeTab === 'enrollments' ? 'bg-background text-foreground shadow-xs' : 'text-muted-foreground hover:text-foreground'"
        @click="switchTab('enrollments')"
      >
        招生线索
      </button>
      <button
        type="button"
        role="tab"
        data-testid="enrollment-tab-transfers"
        :aria-selected="activeTab === 'transfers'"
        class="rounded-md px-3 py-1.5 text-xs font-medium transition-colors"
        :class="activeTab === 'transfers' ? 'bg-background text-foreground shadow-xs' : 'text-muted-foreground hover:text-foreground'"
        @click="switchTab('transfers')"
      >
        学籍异动审批
      </button>
    </div>

    <template v-if="activeTab === 'enrollments'">
    <WsFilterBar>
      <div role="group" aria-label="按审核状态筛选" class="flex flex-wrap items-center gap-1.5">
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
          <span>共 {{ table.total }} 条线索</span>
          <Button
            v-if="query.status"
            type="button"
            variant="ghost"
            size="sm"
            data-testid="enrollment-filter-reset"
            :disabled="loading"
            @click="selectStatus('')"
          >
            重置
          </Button>
        </div>
      </template>
    </WsFilterBar>

    <WsErrorBanner
      v-if="error"
      :message="error"
      :loading="loading"
      test-id="enrollments-error"
      retry-test-id="enrollment-retry"
      @retry="load()"
    />

    <WsDataTable
      data-testid="enrollment-table"
      aria-label="招生线索列表"
      min-width="640px"
      :loading="loading && table.records.length === 0"
      :empty="!loading && table.records.length === 0"
      empty-title="暂无招生线索"
      empty-description="可切换审核状态筛选，或点击右上角「新增线索」录入报名学员。"
    >
      <template #header>
        <TableRow>
          <TableHead class="w-10">#</TableHead>
          <TableHead class="min-w-20">姓名</TableHead>
          <TableHead class="w-28">手机</TableHead>
          <TableHead class="min-w-20">来源</TableHead>
          <TableHead class="w-20">状态</TableHead>
          <TableHead class="min-w-32">创建时间</TableHead>
          <TableHead v-if="store.isAdmin || store.isSchool" class="w-28 text-right">操作</TableHead>
        </TableRow>
      </template>

      <TableRow v-for="(row, index) in table.records" :key="row.id ?? index">
        <TableCell class="font-mono text-xs text-muted-foreground tabular-nums">
          {{ (query.current - 1) * query.size + index + 1 }}
        </TableCell>
        <TableCell class="font-medium text-foreground">
          {{ row.applicantName || '—' }}
        </TableCell>
        <TableCell class="text-muted-foreground tabular-nums">
          {{ row.phone || '—' }}
        </TableCell>
        <TableCell class="text-muted-foreground">
          {{ row.source || '—' }}
        </TableCell>
        <TableCell>
          <WsStatusBadge :value="row.status" kind="status" />
        </TableCell>
        <TableCell class="text-xs text-muted-foreground tabular-nums">
          {{ row.createTime || '—' }}
        </TableCell>
        <TableCell v-if="store.isAdmin || store.isSchool" class="text-right">
          <div class="inline-flex items-center justify-end gap-1">
            <Button
              type="button"
              variant="ghost"
              size="sm"
              class="h-7 px-2 text-xs text-muted-foreground hover:text-foreground"
              :data-testid="`enrollment-ocr-compare-${row.id ?? index}`"
              @click="openCompareDialog(row)"
            >
              证件核验
            </Button>
            <Button
              type="button"
              variant="ghost"
              size="sm"
              class="h-7 px-2 text-xs text-primary hover:bg-primary/10 hover:text-primary"
              :data-testid="`enrollment-approve-${row.id ?? index}`"
              :data-loading="String(isStatusLoading(row.id, 'APPROVED'))"
              :disabled="isStatusDisabled(row, 'APPROVED')"
              @click="setStatus(row, 'APPROVED')"
            >
              通过
            </Button>
            <Button
              type="button"
              variant="ghost"
              size="sm"
              class="h-7 px-2 text-xs text-destructive hover:bg-destructive/10 hover:text-destructive"
              :data-testid="`enrollment-reject-${row.id ?? index}`"
              :data-loading="String(isStatusLoading(row.id, 'REJECTED'))"
              :disabled="isStatusDisabled(row, 'REJECTED')"
              @click="setStatus(row, 'REJECTED')"
            >
              拒绝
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
    </template>

    <!-- Tab 2: 学员换教练 / 退学审批（严格切 Tab 懒加载） -->
    <template v-else>
      <WsFilterBar>
        <div class="flex flex-wrap items-center gap-2">
          <div role="group" aria-label="按异动审批状态筛选" class="flex flex-wrap items-center gap-1.5">
            <Button
              v-for="item in TRANSFER_STATUS_FILTERS"
              :key="item.value || 'ALL'"
              type="button"
              size="sm"
              :variant="transferQuery.status === item.value ? 'default' : 'outline'"
              :data-testid="`transfer-status-filter-${item.value || 'ALL'}`"
              @click="selectTransferStatus(item.value)"
            >
              {{ item.label }}
            </Button>
          </div>
          <div role="group" aria-label="按异动类型筛选" class="flex items-center gap-1">
            <Button
              v-for="item in TRANSFER_TYPE_FILTERS"
              :key="item.value || 'ALL'"
              type="button"
              size="sm"
              class="h-7 px-2.5 text-xs"
              :variant="transferQuery.requestType === item.value ? 'secondary' : 'ghost'"
              :data-testid="`transfer-type-filter-${item.value || 'ALL'}`"
              @click="selectTransferType(item.value)"
            >
              {{ item.label }}
            </Button>
          </div>
        </div>
        <template #actions>
          <span class="text-xs text-muted-foreground tabular-nums">共 {{ transferTable.total }} 条异动申请</span>
        </template>
      </WsFilterBar>

      <WsErrorBanner
        v-if="transferError"
        :message="transferError"
        :loading="transferLoading"
        test-id="transfers-error"
        retry-test-id="transfers-retry"
        @retry="loadTransfers()"
      />

      <WsDataTable
        data-testid="transfer-table"
        aria-label="学员换教练与退学审批列表"
        min-width="840px"
        :loading="transferLoading && transferTable.records.length === 0"
        :empty="!transferLoading && transferTable.records.length === 0"
        empty-title="暂无学籍异动申请"
        empty-description="学员提交换教练或退学申请后将进入此处待驾校审批。"
      >
        <template #header>
          <TableRow>
            <TableHead class="w-28">学员</TableHead>
            <TableHead class="w-28">异动类型</TableHead>
            <TableHead class="min-w-40">教练变更</TableHead>
            <TableHead class="min-w-52">申请原因与说明</TableHead>
            <TableHead class="w-24">状态</TableHead>
            <TableHead class="w-36">提交时间</TableHead>
            <TableHead class="w-36 text-right">审批操作</TableHead>
          </TableRow>
        </template>

        <TableRow v-for="row in transferTable.records" :key="row.id">
          <TableCell class="text-xs">
            <div class="font-medium text-foreground">{{ row.studentName || `学员 #${row.studentId}` }}</div>
            <div v-if="row.schoolName" class="text-[11px] text-muted-foreground">{{ row.schoolName }}</div>
          </TableCell>
          <TableCell class="text-xs font-medium">
            <span
              class="inline-flex items-center rounded border px-2 py-0.5 text-[11px]"
              :class="row.requestType === 'WITHDRAW'
                ? 'border-red-200 bg-red-50 text-red-700 dark:border-red-800 dark:bg-red-950/60 dark:text-red-300'
                : 'border-blue-200 bg-blue-50 text-blue-700 dark:border-blue-800 dark:bg-blue-950/60 dark:text-blue-300'"
            >
              {{ row.requestType === 'CHANGE_COACH' ? '更换教练' : '申请退学' }}
            </span>
          </TableCell>
          <TableCell class="text-xs text-muted-foreground">
            <span v-if="row.requestType === 'CHANGE_COACH'">
              {{ row.fromCoachName || '原教练' }} → <strong class="text-foreground">{{ row.toCoachName || `教练 #${row.toCoachId}` }}</strong>
            </span>
            <span v-else>{{ row.fromCoachName ? `原教练：${row.fromCoachName}` : '退学解绑' }}</span>
          </TableCell>
          <TableCell class="text-xs max-w-72">
            <div class="text-foreground break-words">{{ row.reason || '—' }}</div>
            <div v-if="row.handleRemark" class="mt-0.5 text-[11px] text-muted-foreground break-words">
              审批说明：{{ row.handleRemark }}
            </div>
          </TableCell>
          <TableCell class="text-xs whitespace-nowrap">
            <span class="inline-flex items-center rounded-md border border-border bg-muted/60 px-2 py-0.5 text-[11px] font-medium">
              {{ formatTransferStatus(row.status) }}
            </span>
          </TableCell>
          <TableCell class="text-xs text-muted-foreground tabular-nums whitespace-nowrap">
            {{ row.createTime || '—' }}
          </TableCell>
          <TableCell class="text-right whitespace-nowrap">
            <div v-if="row.status === 'PENDING'" class="inline-flex items-center justify-end gap-1">
              <Button
                type="button"
                variant="ghost"
                size="sm"
                class="h-7 px-2 text-xs text-primary hover:bg-primary/10 hover:text-primary"
                :data-testid="`transfer-approve-${row.id}`"
                @click="openTransferHandle(row, 'APPROVE')"
              >
                通过
              </Button>
              <Button
                type="button"
                variant="ghost"
                size="sm"
                class="h-7 px-2 text-xs text-destructive hover:bg-destructive/10 hover:text-destructive"
                :data-testid="`transfer-reject-${row.id}`"
                @click="openTransferHandle(row, 'REJECT')"
              >
                驳回
              </Button>
            </div>
            <span v-else class="text-xs text-muted-foreground">已处理</span>
          </TableCell>
        </TableRow>

        <template #footer>
          <WsPagination
            v-model:current="transferQuery.current"
            :size="transferQuery.size"
            :total="transferTable.total"
            :disabled="transferLoading"
            @change="loadTransfers()"
          />
        </template>
      </WsDataTable>
    </template>

    <Dialog v-model:open="transferHandleDlg">
      <DialogContent class="max-w-[92vw] sm:max-w-lg">
        <DialogHeader>
          <DialogTitle>
            {{ transferHandleForm.decision === 'APPROVE' ? '确认通过学籍异动申请' : '确认驳回学籍异动申请' }}
          </DialogTitle>
          <DialogDescription>
            {{
              transferHandleForm.decision === 'APPROVE'
                ? (transferHandleTarget?.requestType === 'WITHDRAW'
                  ? '通过退学后将自动取消未开始预约、关闭待审报考、清空学籍归属并归档原 IM 群组与私聊。'
                  : '通过换教练后将即时切换学员绑定教练并自动同步 IM 练车群。')
                : '驳回后将通知学员并维持原学籍与带教关系不变。'
            }}
          </DialogDescription>
        </DialogHeader>
        <div class="space-y-3">
          <div class="space-y-1.5">
            <Label for="transfer-handle-remark">审批说明</Label>
            <Textarea
              id="transfer-handle-remark"
              v-model="transferHandleForm.handleRemark"
              data-testid="transfer-handle-remark-input"
              rows="3"
              maxlength="255"
              placeholder="选填，向学员展示审批意见并留存审计"
            />
          </div>
        </div>
        <DialogFooter>
          <Button type="button" variant="outline" :disabled="transferHandling" @click="transferHandleDlg = false">
            取消
          </Button>
          <Button
            type="button"
            :variant="transferHandleForm.decision === 'REJECT' ? 'destructive' : 'default'"
            :disabled="transferHandling"
            data-testid="transfer-handle-submit-btn"
            @click="submitTransferHandle"
          >
            <Loader2 v-if="transferHandling" class="size-4 animate-spin" aria-hidden="true" />
            <span>确认提交</span>
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>

    <Dialog v-model:open="dlg">
      <DialogContent class="max-w-[92vw] sm:max-w-lg max-h-[90vh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>新增招生线索</DialogTitle>
          <DialogDescription>
            录入意向学员联系方式与线索来源，提交后将进入待审核队列。
          </DialogDescription>
        </DialogHeader>

        <form class="space-y-4" @submit.prevent="save">
          <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <div v-if="store.isAdmin" class="space-y-1.5 sm:col-span-2">
              <Label for="enrollment-school-id">驾校 ID <span class="text-destructive">*</span></Label>
              <Input
                id="enrollment-school-id"
                type="number"
                min="1"
                :model-value="form.schoolId ?? ''"
                data-testid="enrollment-field-schoolId"
                class="tabular-nums"
                placeholder="请输入归属驾校 ID"
                @update:model-value="form.schoolId = parseOptionalNumber($event)"
              />
            </div>

            <div class="space-y-1.5">
              <Label for="enrollment-applicant-name">姓名 <span class="text-destructive">*</span></Label>
              <Input
                id="enrollment-applicant-name"
                v-model="form.applicantName"
                data-testid="enrollment-field-applicantName"
                placeholder="学员姓名"
              />
            </div>

            <div class="space-y-1.5">
              <Label for="enrollment-phone">手机 <span class="text-destructive">*</span></Label>
              <Input
                id="enrollment-phone"
                v-model="form.phone"
                data-testid="enrollment-field-phone"
                class="tabular-nums"
                placeholder="联系电话"
              />
            </div>

            <div class="space-y-1.5">
              <Label for="enrollment-id-card">身份证</Label>
              <Input
                id="enrollment-id-card"
                v-model="form.idCard"
                data-testid="enrollment-field-idCard"
                class="font-mono text-xs sm:text-sm"
                placeholder="可选"
              />
            </div>

            <div class="space-y-1.5">
              <Label for="enrollment-source">来源</Label>
              <Input
                id="enrollment-source"
                v-model="form.source"
                data-testid="enrollment-field-source"
                placeholder="例如：官网 / 门店 / 推荐"
              />
            </div>

            <div class="space-y-1.5 sm:col-span-2">
              <Label for="enrollment-remark">备注</Label>
              <Textarea
                id="enrollment-remark"
                v-model="form.remark"
                data-testid="enrollment-field-remark"
                rows="2"
                placeholder="可选，记录意向车型或沟通情况"
              />
            </div>

            <div class="space-y-2 sm:col-span-2 rounded-lg border border-border/80 bg-[var(--ws-surface-muted,#f8fafc)] p-3">
              <div class="text-xs font-semibold text-foreground">证件上传与智能识别回填（可选）</div>
              <div class="space-y-2">
                <OcrRecognizeAction
                  doc-type="ID_CARD_FRONT"
                  :file-id="ocrUploadState.idCardFileId"
                  :preview-url="ocrUploadState.idCardPreviewUrl"
                  upload-label="上传身份证正面"
                  label="智能识别自动填表"
                  hint="识别姓名与身份证号，提交后自动加密脱敏落库"
                  test-id-prefix="enrollment-idcard"
                  upload-test-id-prefix="enrollment-idcard-upload"
                  @uploaded="handleIdCardUploaded"
                  @cleared="clearIdCardUpload"
                  @recognized="handleIdCardRecognized"
                />
                <OcrRecognizeAction
                  doc-type="MEDICAL_CERT"
                  :file-id="ocrUploadState.medicalCertFileId"
                  :preview-url="ocrUploadState.medicalCertPreviewUrl"
                  upload-label="上传体检证明"
                  label="识别体检表"
                  hint="识别体检机构与合格结论，仅用于审核归档"
                  test-id-prefix="enrollment-medical"
                  upload-test-id-prefix="enrollment-medical-upload"
                  @uploaded="handleMedicalUploaded"
                  @cleared="clearMedicalUpload"
                  @recognized="handleMedicalRecognized"
                />
              </div>
            </div>
          </div>

          <DialogFooter>
            <Button type="button" variant="outline" :disabled="saveLoading" @click="dlg = false">
              取消
            </Button>
            <Button
              type="submit"
              :data-loading="String(saveLoading)"
              :disabled="saveLoading"
              data-testid="enrollment-save-btn"
            >
              <Loader2 v-if="saveLoading" class="size-4 animate-spin" aria-hidden="true" />
              <span>保存</span>
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>

    <Dialog v-model:open="compareDlg">
      <DialogContent class="max-w-[94vw] sm:max-w-3xl max-h-[90vh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>招生证件审核与 OCR 对比</DialogTitle>
          <DialogDescription>
            核对学员证件原图、OCR 识别提取值与报名提交值是否一致。
          </DialogDescription>
        </DialogHeader>
        <div v-if="compareTarget" class="space-y-3">
          <div class="rounded-lg border border-border/80 bg-[var(--ws-surface-muted,#f8fafc)] px-3 py-2 text-xs flex flex-wrap gap-4">
            <span>姓名：<strong>{{ compareTarget.applicantName || '—' }}</strong></span>
            <span>手机：<strong>{{ compareTarget.phone || '—' }}</strong></span>
            <span>证件号：<strong>{{ compareTarget.idCardMasked || compareTarget.idCard || '—' }}</strong></span>
          </div>
          <OcrAuditComparePanel
            target-type="ENROLLMENT"
            :target-id="compareTarget.id"
            :active="compareDlg"
          />
        </div>
        <DialogFooter>
          <Button type="button" variant="outline" @click="compareDlg = false">关闭</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  </div>
</template>

<script setup>
import { onActivated, onBeforeUnmount, onDeactivated, onMounted, reactive, ref } from 'vue'
import { Download, Loader2, Plus } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import { enrollmentCreate, enrollmentStatus, enrollmentsPage, reportExportEnrollments } from '@/api/biz'
import { fetchStudentTransfers, handleStudentTransfer } from '@/api/reviewOps'
import { isHandledApiError } from '@/api/request'
import RoleAgentShortcut from '@/components/ai/RoleAgentShortcut.vue'
import OcrAuditComparePanel from '@/components/common/OcrAuditComparePanel.vue'
import OcrRecognizeAction from '@/components/common/OcrRecognizeAction.vue'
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
import { Textarea } from '@/components/ui/textarea'
import {
  WsDataTable,
  WsErrorBanner,
  WsFilterBar,
  WsPageHeader,
  WsPagination,
  WsStatusBadge,
} from '@/components/workspace'
import { useUserStore } from '@/stores/user'
import { downloadBlob } from '@/utils/download'

defineOptions({ name: 'WsEnrollmentList' })

const STATUS_FILTERS = [
  { value: '', label: '全部', testId: 'status-filter-ALL' },
  { value: 'PENDING', label: '待审核', testId: 'status-filter-PENDING' },
  { value: 'APPROVED', label: '已通过', testId: 'status-filter-APPROVED' },
  { value: 'REJECTED', label: '已拒绝', testId: 'status-filter-REJECTED' },
]

const TRANSFER_STATUS_FILTERS = [
  { value: '', label: '全部' },
  { value: 'PENDING', label: '待审批' },
  { value: 'APPROVED', label: '已通过' },
  { value: 'REJECTED', label: '已驳回' },
]

const TRANSFER_TYPE_FILTERS = [
  { value: '', label: '全部类型' },
  { value: 'CHANGE_COACH', label: '更换教练' },
  { value: 'WITHDRAW', label: '申请退学' },
]

const store = useUserStore()

function resolveDefaultSchoolId() {
  if (store.isSchool) {
    return store.user?.schoolId ?? null
  }
  return store.user?.schoolId ?? 1
}

function createEmptyForm() {
  return {
    schoolId: resolveDefaultSchoolId(),
    applicantName: '',
    phone: '',
    idCard: '',
    source: '',
    remark: '',
  }
}

function parseOptionalNumber(val) {
  if (val === '' || val === null || val === undefined) return null
  const num = Number(val)
  return Number.isFinite(num) ? num : null
}

function isTerminalRow(row) {
  const status = String(row?.status || '').trim().toUpperCase()
  return status === 'APPROVED' || status === 'REJECTED'
}

const loading = ref(false)
const refreshing = ref(false)
const error = ref('')
const saveLoading = ref(false)
const exporting = ref(false)
const statusLoading = ref(null)
const query = reactive({ current: 1, size: 10, status: '' })
const table = reactive({ records: [], total: 0 })
const dlg = ref(false)
const form = reactive(createEmptyForm())
const ocrUploadState = reactive({
  idCardFileId: null,
  idCardPreviewUrl: '',
  medicalCertFileId: null,
  medicalCertPreviewUrl: '',
  ocrTaskId: null,
})
const compareDlg = ref(false)
const compareTarget = ref(null)

const activeTab = ref('enrollments')
const transferLoading = ref(false)
const transferError = ref('')
const transferQuery = reactive({ current: 1, size: 10, status: '', requestType: '' })
const transferTable = reactive({ records: [], total: 0 })
const transferHandleDlg = ref(false)
const transferHandleTarget = ref(null)
const transferHandling = ref(false)
const transferHandleForm = reactive({ decision: 'APPROVE', handleRemark: '' })

let latestLoadId = 0
let latestTransferLoadId = 0
let transfersLoadedOnce = false
let hasLoadedOnce = false
let disposed = false

async function load({ background = false } = {}) {
  const loadId = ++latestLoadId
  if (background) {
    refreshing.value = true
  } else {
    loading.value = true
    error.value = ''
  }

  try {
    const params = { current: query.current, size: query.size }
    if (query.status) params.status = query.status
    const res = await enrollmentsPage(params)
    if (!disposed && loadId === latestLoadId) {
      table.records = Array.isArray(res?.records) ? res.records : []
      table.total = Number(res?.total || 0)
      hasLoadedOnce = true
      error.value = ''
    }
  } catch (e) {
    if (!disposed && loadId === latestLoadId && !background) {
      error.value = e?.message || '招生数据加载失败'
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

function formatTransferStatus(status) {
  if (status === 'PENDING') return '待审批'
  if (status === 'APPROVED') return '已通过'
  if (status === 'REJECTED') return '已驳回'
  if (status === 'CANCELLED') return '已撤销'
  return status || '—'
}

async function loadTransfers() {
  const loadId = ++latestTransferLoadId
  transferLoading.value = true
  transferError.value = ''
  try {
    const params = { current: transferQuery.current, size: transferQuery.size }
    if (transferQuery.status) params.status = transferQuery.status
    if (transferQuery.requestType) params.requestType = transferQuery.requestType
    const res = await fetchStudentTransfers(params)
    if (!disposed && loadId === latestTransferLoadId) {
      transferTable.records = Array.isArray(res?.records) ? res.records : []
      transferTable.total = Number(res?.total || 0)
      transfersLoadedOnce = true
      transferError.value = ''
    }
  } catch (e) {
    if (!disposed && loadId === latestTransferLoadId) {
      transferError.value = e?.message || '学籍异动申请加载失败'
    }
  } finally {
    if (!disposed && loadId === latestTransferLoadId) {
      transferLoading.value = false
    }
  }
}

function switchTab(tab) {
  activeTab.value = tab
  if (tab === 'transfers' && !transfersLoadedOnce) {
    void loadTransfers()
  }
}

function selectTransferStatus(status) {
  transferQuery.status = status
  transferQuery.current = 1
  void loadTransfers()
}

function selectTransferType(requestType) {
  transferQuery.requestType = requestType
  transferQuery.current = 1
  void loadTransfers()
}

function openTransferHandle(row, decision) {
  if (!row || row.status !== 'PENDING') return
  transferHandleTarget.value = row
  transferHandleForm.decision = decision
  transferHandleForm.handleRemark = ''
  transferHandleDlg.value = true
}

async function submitTransferHandle() {
  const target = transferHandleTarget.value
  if (!target || transferHandling.value) return
  transferHandling.value = true
  try {
    await handleStudentTransfer(target.id, {
      decision: transferHandleForm.decision,
      handleRemark: transferHandleForm.handleRemark.trim() || undefined,
    })
    if (disposed) return
    ElMessage.success(transferHandleForm.decision === 'APPROVE' ? '已审批通过并同步通知相关方' : '已驳回该异动申请')
    transferHandleDlg.value = false
    transferHandleTarget.value = null
    await loadTransfers()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '审批提交失败')
    }
  } finally {
    transferHandling.value = false
  }
}

function reset() {
  Object.assign(form, createEmptyForm())
  Object.assign(ocrUploadState, {
    idCardFileId: null,
    idCardPreviewUrl: '',
    medicalCertFileId: null,
    medicalCertPreviewUrl: '',
    ocrTaskId: null,
  })
}

function handleIdCardUploaded(vo) {
  ocrUploadState.idCardFileId = vo?.fileId ?? null
  ocrUploadState.idCardPreviewUrl = vo?.previewUrl || vo?.url || ''
}

function clearIdCardUpload() {
  ocrUploadState.idCardFileId = null
  ocrUploadState.idCardPreviewUrl = ''
}

function handleIdCardRecognized(ocrRes) {
  ocrUploadState.ocrTaskId = ocrRes?.taskId ?? null
  const fields = ocrRes?.fields || {}
  if (fields.name?.value) form.applicantName = fields.name.value
  if (fields.idCardNo?.value) form.idCard = fields.idCardNo.value
  if (ocrRes?.hasLowConfidence) {
    ElMessage.warning('身份证部分字段置信度低于 85%，请人工核对后再保存')
  } else {
    ElMessage.success('已自动回填身份信息，请核对后保存')
  }
}

function handleMedicalUploaded(vo) {
  ocrUploadState.medicalCertFileId = vo?.fileId ?? null
  ocrUploadState.medicalCertPreviewUrl = vo?.previewUrl || vo?.url || ''
}

function clearMedicalUpload() {
  ocrUploadState.medicalCertFileId = null
  ocrUploadState.medicalCertPreviewUrl = ''
}

function handleMedicalRecognized(ocrRes) {
  const conclusion = ocrRes?.fields?.conclusion?.value
  const hospital = ocrRes?.fields?.hospitalName?.value
  if (conclusion) {
    const note = hospital ? `体检：${hospital}（${conclusion}）` : `体检：${conclusion}`
    form.remark = form.remark ? `${form.remark}；${note}` : note
  }
}

function openCompareDialog(row) {
  if (!row?.id) return
  compareTarget.value = row
  compareDlg.value = true
}

function openAdd() {
  reset()
  dlg.value = true
}

async function save() {
  if (saveLoading.value) return
  if (store.isAdmin && !parseOptionalNumber(form.schoolId)) {
    ElMessage.warning('请填写所属驾校 ID')
    return
  }
  if (!String(form.applicantName || '').trim()) {
    ElMessage.warning('请输入学员姓名')
    return
  }
  if (!String(form.phone || '').trim()) {
    ElMessage.warning('请输入联系电话')
    return
  }
  saveLoading.value = true
  try {
    const payload = {
      ...form,
      applicantName: String(form.applicantName).trim(),
      phone: String(form.phone).trim(),
      schoolId: parseOptionalNumber(form.schoolId),
    }
    if (ocrUploadState.idCardFileId) payload.idCardFileId = ocrUploadState.idCardFileId
    if (ocrUploadState.medicalCertFileId) payload.medicalCertFileId = ocrUploadState.medicalCertFileId
    if (ocrUploadState.ocrTaskId) payload.ocrTaskId = ocrUploadState.ocrTaskId

    await enrollmentCreate(payload)
    if (disposed) return
    ElMessage.success('已保存')
    dlg.value = false
    await load()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '保存失败')
    }
  } finally {
    saveLoading.value = false
  }
}

async function setStatus(row, status) {
  if (isTerminalRow(row) || statusLoading.value !== null) return
  statusLoading.value = { rowId: row.id, status }
  try {
    await enrollmentStatus(row.id, status)
    if (disposed) return
    ElMessage.success('已更新')
    await load()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '状态更新失败')
    }
  } finally {
    statusLoading.value = null
  }
}

function isStatusLoading(rowId, status) {
  return statusLoading.value?.rowId === rowId && statusLoading.value?.status === status
}

function isStatusDisabled(row, status) {
  if (isTerminalRow(row)) return true
  return statusLoading.value !== null && !isStatusLoading(row?.id, status)
}

async function exportEnrollments() {
  if (exporting.value) return
  exporting.value = true
  try {
    const blob = await reportExportEnrollments()
    if (disposed) return
    downloadBlob(blob, 'enrollments.csv')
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
  if (!disposed && hasLoadedOnce && !error.value) {
    void load({ background: true })
  }
})

onDeactivated(() => {
  dlg.value = false
  compareDlg.value = false
  transferHandleDlg.value = false
})

onBeforeUnmount(() => {
  disposed = true
  latestLoadId += 1
  latestTransferLoadId += 1
})

defineExpose({
  openAdd,
  reset,
  save,
  setStatus,
  exportEnrollments,
  selectStatus,
  load,
  dlg,
  form,
  saveLoading,
  loading,
  error,
  query,
  table,
  statusLoading,
  isStatusLoading,
  isStatusDisabled,
  activeTab,
  switchTab,
  loadTransfers,
  openTransferHandle,
  submitTransferHandle,
  transferQuery,
  transferTable,
  transferHandleDlg,
  transferHandleForm,
})
</script>

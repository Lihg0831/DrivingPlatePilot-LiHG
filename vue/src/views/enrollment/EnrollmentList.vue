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
      min-width="820px"
      :loading="loading && table.records.length === 0"
      :empty="!loading && table.records.length === 0"
      empty-title="暂无招生线索"
      empty-description="可切换审核状态筛选，或点击右上角「新增线索」录入报名学员。"
    >
      <template #header>
        <TableRow>
          <TableHead class="w-14">#</TableHead>
          <TableHead class="min-w-28">姓名</TableHead>
          <TableHead class="w-36">手机</TableHead>
          <TableHead class="min-w-28">来源</TableHead>
          <TableHead class="w-28">状态</TableHead>
          <TableHead class="w-44">创建时间</TableHead>
          <TableHead v-if="store.isAdmin || store.isSchool" class="w-36 text-right">操作</TableHead>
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
  </div>
</template>

<script setup>
import { onActivated, onBeforeUnmount, onDeactivated, onMounted, reactive, ref } from 'vue'
import { Download, Loader2, Plus } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import { enrollmentCreate, enrollmentStatus, enrollmentsPage, reportExportEnrollments } from '@/api/biz'
import { isHandledApiError } from '@/api/request'
import RoleAgentShortcut from '@/components/ai/RoleAgentShortcut.vue'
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

let latestLoadId = 0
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

function reset() {
  Object.assign(form, createEmptyForm())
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
    await enrollmentCreate({
      ...form,
      applicantName: String(form.applicantName).trim(),
      phone: String(form.phone).trim(),
      schoolId: parseOptionalNumber(form.schoolId),
    })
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
})

onBeforeUnmount(() => {
  disposed = true
  latestLoadId += 1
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
})
</script>

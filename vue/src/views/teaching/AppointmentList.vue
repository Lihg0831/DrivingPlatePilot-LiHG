<template>
  <el-card>
    <template #header>
      <div class="toolbar">
        <span>练车预约</span>
        <div class="toolbar-actions">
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
          <el-button v-if="store.isStudent" type="primary" @click="openDlg">预约练车</el-button>
          <el-button v-if="store.isAdmin || store.isSchool" type="default" @click="exportAppointments">导出预约</el-button>
        </div>
      </div>
    </template>
    <el-table :data="table.records" v-loading="loading" border>
      <el-table-column type="index" label="#" width="50" />
      <el-table-column label="学员" min-width="120">
        <template #default="{ row }">{{ row.studentNickname || '—' }}</template>
      </el-table-column>
      <el-table-column label="教练" min-width="120">
        <template #default="{ row }">{{ row.coachNickname || '—' }}</template>
      </el-table-column>
      <el-table-column label="科目" width="100">
        <template #default="{ row }">{{ formatSubject(row.subjectType) }}</template>
      </el-table-column>
      <el-table-column prop="appointmentTime" label="预约时间" width="170" />
      <el-table-column label="状态" width="120">
        <template #default="{ row }">{{ formatStatus(row.status) }}</template>
      </el-table-column>
      <el-table-column label="操作" width="280" v-if="!store.isStudent">
        <template #default="{ row }">
          <el-button :data-testid="`status-${row.id}-CHECKED_IN`" :loading="isStatusUpdating(row.id, 'CHECKED_IN')" :disabled="!canChangeStatus(row, 'CHECKED_IN') || isRowStatusUpdating(row.id)" link type="primary" @click="chg(row, 'CHECKED_IN')">签到</el-button>
          <el-button :data-testid="`status-${row.id}-COMPLETED`" :loading="isStatusUpdating(row.id, 'COMPLETED')" :disabled="!canChangeStatus(row, 'COMPLETED') || isRowStatusUpdating(row.id)" link type="success" @click="chg(row, 'COMPLETED')">完成</el-button>
          <el-button :data-testid="`status-${row.id}-CANCELLED`" :loading="isStatusUpdating(row.id, 'CANCELLED')" :disabled="!canChangeStatus(row, 'CANCELLED') || isRowStatusUpdating(row.id)" link type="danger" @click="chg(row, 'CANCELLED')">取消</el-button>
        </template>
      </el-table-column>
    </el-table>
    <div v-if="loadError" class="inline-error" role="alert">
      {{ loadError }}
      <el-button data-testid="appointments-retry" link type="primary" @click="load">重试</el-button>
    </div>
    <el-pagination
      class="pager"
      background
      layout="prev, pager, next, total"
      :total="table.total"
      v-model:current-page="query.current"
      :page-size="query.size"
      @current-change="load"
    />
    <el-dialog v-model="dlg" title="预约练车" width="480px">
      <div v-if="coachError" class="inline-error" role="alert">
        {{ coachError }}
        <el-button data-testid="coach-options-retry" link type="primary" @click="loadCoaches">重试</el-button>
      </div>
      <el-form :model="form" label-width="100px">
        <el-form-item label="教练">
          <el-select v-model="form.coachId" placeholder="选择教练" style="width: 100%">
            <el-option v-for="c in coaches" :key="c.coachId" :label="`${c.nickname}(${c.specialty || '-'})`" :value="c.coachId" />
          </el-select>
        </el-form-item>
        <el-form-item label="科目">
          <el-select v-model="form.subjectType" style="width: 100%">
            <el-option label="科目二" value="SUBJECT2" />
            <el-option label="科目三" value="SUBJECT3" />
          </el-select>
        </el-form-item>
        <el-form-item label="时间">
          <el-date-picker v-model="form.appointmentTime" type="datetime" value-format="YYYY-MM-DD HH:mm:ss" style="width: 100%" />
        </el-form-item>
        <el-form-item label="备注"><el-input v-model="form.remark" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dlg = false">取消</el-button>
        <el-button type="primary" :loading="submitting" :disabled="submitting" @click="saveAppt">提交</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>

import { reactive, ref, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { appointmentsPage, appointmentCreate, appointmentStatus, coachOptions, reportExportAppointments } from '@/api/biz'
import { useUserStore } from '@/stores/user'
import { formatStatus, formatSubject } from '@/utils/labelMaps'
import { downloadBlob } from '@/utils/download'
import RoleAgentShortcut from '@/components/ai/RoleAgentShortcut.vue'

const store = useUserStore()
const loading = ref(false)
const loadError = ref('')
const query = reactive({ current: 1, size: 10 })
const table = reactive({ records: [], total: 0 })
const dlg = ref(false)
const coaches = ref([])
const coachError = ref('')
const submitting = ref(false)
const statusUpdating = ref(new Set())
const form = reactive({
  coachId: null,
  subjectType: 'SUBJECT2',
  appointmentTime: '',
  remark: '',
})

async function load() {
  loading.value = true
  loadError.value = ''
  try {
    const res = await appointmentsPage(query)
    table.records = res.records
    table.total = res.total
  } catch (err) {
    loadError.value = err?.message || '预约加载失败，请重试'
  } finally {
    loading.value = false
  }
}

async function openDlg() {
  dlg.value = true
  await loadCoaches()
}

async function loadCoaches() {
  coachError.value = ''
  try {
    coaches.value = await coachOptions()
  } catch (err) {
    coachError.value = err?.message || '教练加载失败，请重试'
  }
}

async function saveAppt() {
  if (submitting.value) return
  try {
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
    }
    submitting.value = true
    await appointmentCreate(payload)
    ElMessage.success('预约成功')
    dlg.value = false
    await load()
  } catch (err) {
    ElMessage.error(err?.message || '预约失败，请重试')
  } finally {
    submitting.value = false
  }
}

async function chg(row, status) {
  if (!canChangeStatus(row, status) || isRowStatusUpdating(row.id)) return
  const updatingKey = statusKey(row.id, status)
  statusUpdating.value = new Set(statusUpdating.value).add(updatingKey)
  try {
    await appointmentStatus(row.id, status)
    ElMessage.success('已更新')
    await load()
  } catch (err) {
    ElMessage.error(err?.message || '状态更新失败，请重试')
  } finally {
    const next = new Set(statusUpdating.value)
    next.delete(updatingKey)
    statusUpdating.value = next
  }
}

function canChangeStatus(row, target) {
  const transitions = {
    BOOKED: ['CHECKED_IN', 'COMPLETED', 'CANCELLED'],
    CHECKED_IN: ['COMPLETED', 'CANCELLED'],
  }
  return transitions[String(row?.status || '').toUpperCase()]?.includes(target) || false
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

onMounted(load)

async function exportAppointments() {
  try {
    const blob = await reportExportAppointments()
    downloadBlob(blob, 'appointments.csv')
    ElMessage.success('导出已开始')
  } catch (e) {
    ElMessage.error(e?.message || '导出失败')
  }
}
</script>

<style scoped>
.toolbar {
  display: flex;
  justify-content: space-between;
  align-items: center;
}
.toolbar-actions {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
.pager {
  margin-top: 16px;
  justify-content: flex-end;
}
.inline-error {
  color: var(--el-color-danger);
  margin-top: 8px;
}
</style>

<template>
  <el-card>
    <template #header>
      <div class="toolbar">
        <span>招生管理</span>
        <div class="toolbar-actions">
          <RoleAgentShortcut
            v-if="store.isSchool"
            :suggestion="{ analysisType: 'OPERATIONS_PULSE', periodDays: 365, label: '智能分析' }"
          />
          <RoleAgentShortcut
            v-if="store.isAdmin"
            :suggestion="{ analysisType: 'PLATFORM_PULSE', periodDays: 365, label: '智能分析' }"
          />
          <el-button v-if="store.isAdmin || store.isSchool" type="primary" @click="openAdd">新增线索</el-button>
          <el-button v-if="store.isAdmin || store.isSchool" type="default" @click="exportEnrollments">导出招生</el-button>
        </div>
      </div>
    </template>
    <el-alert v-if="error" type="error" :title="error" show-icon class="load-error">
      <template #default>
        <el-button data-testid="enrollment-retry" type="primary" size="small" :loading="loading" @click="load">重试</el-button>
      </template>
    </el-alert>
    <el-table :data="table.records" v-loading="loading" border>
      <el-table-column type="index" label="#" width="50" />
      <el-table-column prop="applicantName" label="姓名" />
      <el-table-column prop="phone" label="手机" />
      <el-table-column prop="source" label="来源" />
      <el-table-column label="状态" width="100">
        <template #default="{ row }">{{ formatStatus(row.status) }}</template>
      </el-table-column>
      <el-table-column prop="createTime" label="创建时间" width="170" />
      <el-table-column v-if="store.isAdmin || store.isSchool" label="操作" width="220">
        <template #default="{ row }">
          <el-button link type="primary" :loading="isStatusLoading(row.id, 'APPROVED')" :disabled="isStatusDisabled(row.id, 'APPROVED')" @click="setStatus(row, 'APPROVED')">通过</el-button>
          <el-button link type="danger" :loading="isStatusLoading(row.id, 'REJECTED')" :disabled="isStatusDisabled(row.id, 'REJECTED')" @click="setStatus(row, 'REJECTED')">拒绝</el-button>
        </template>
      </el-table-column>
    </el-table>
    <el-pagination
      class="pager"
      background
      layout="prev, pager, next, total"
      :total="table.total"
      v-model:current-page="query.current"
      :page-size="query.size"
      @current-change="load"
    />
    <el-dialog v-model="dlg" title="新增招生线索" width="480px" @close="reset">
      <el-form :model="form" label-width="100px">
        <el-form-item v-if="store.isAdmin" label="驾校ID">
          <el-input-number v-model="form.schoolId" :min="1" />
        </el-form-item>
        <el-form-item label="姓名"><el-input v-model="form.applicantName" /></el-form-item>
        <el-form-item label="手机"><el-input v-model="form.phone" /></el-form-item>
        <el-form-item label="身份证"><el-input v-model="form.idCard" /></el-form-item>
        <el-form-item label="来源"><el-input v-model="form.source" /></el-form-item>
        <el-form-item label="备注"><el-input v-model="form.remark" type="textarea" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="dlg = false">取消</el-button>
        <el-button type="primary" :loading="saveLoading" @click="save">保存</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
import { reactive, ref, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { enrollmentsPage, enrollmentCreate, enrollmentStatus, reportExportEnrollments } from '@/api/biz'
import { useUserStore } from '@/stores/user'
import { formatStatus } from '@/utils/labelMaps'
import { downloadBlob } from '@/utils/download'
import RoleAgentShortcut from '@/components/ai/RoleAgentShortcut.vue'

const store = useUserStore()
const loading = ref(false)
const error = ref('')
const saveLoading = ref(false)
const statusLoading = ref(null)
const query = reactive({ current: 1, size: 10 })
const table = reactive({ records: [], total: 0 })
const dlg = ref(false)
const form = reactive({
  schoolId: 1,
  applicantName: '',
  phone: '',
  idCard: '',
  source: '',
  remark: '',
})
let latestLoadId = 0
let pendingLoads = 0

async function load() {
  const loadId = ++latestLoadId
  pendingLoads += 1
  loading.value = true
  error.value = ''
  try {
    const res = await enrollmentsPage(query)
    if (loadId === latestLoadId) {
      table.records = res.records
      table.total = res.total
    }
  } catch (e) {
    if (loadId === latestLoadId) error.value = e?.message || '招生数据加载失败'
  } finally {
    pendingLoads -= 1
    if (pendingLoads === 0) loading.value = false
  }
}

function openAdd() {
  dlg.value = true
}

function reset() {
  Object.assign(form, { schoolId: store.user?.schoolId || 1, applicantName: '', phone: '', idCard: '', source: '', remark: '' })
}

async function save() {
  if (saveLoading.value) return
  saveLoading.value = true
  try {
    await enrollmentCreate(form)
    ElMessage.success('已保存')
    dlg.value = false
    await load()
  } catch (e) {
    ElMessage.error(e?.message || '保存失败')
  } finally {
    saveLoading.value = false
  }
}

async function setStatus(row, status) {
  if (statusLoading.value !== null) return
  statusLoading.value = { rowId: row.id, status }
  try {
    await enrollmentStatus(row.id, status)
    ElMessage.success('已更新')
    await load()
  } catch (e) {
    ElMessage.error(e?.message || '状态更新失败')
  } finally {
    statusLoading.value = null
  }
}

function isStatusLoading(rowId, status) {
  return statusLoading.value?.rowId === rowId && statusLoading.value?.status === status
}

function isStatusDisabled(rowId, status) {
  return statusLoading.value !== null && !isStatusLoading(rowId, status)
}

onMounted(load)

async function exportEnrollments() {
  try {
    const blob = await reportExportEnrollments()
    downloadBlob(blob, 'enrollments.csv')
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
.pager {
  margin-top: 16px;
  justify-content: flex-end;
}
.load-error {
  margin-bottom: 12px;
}
</style>

<template>
  <el-card>
    <template #header>
      <div class="toolbar">
        <span>账号管理</span>
        <div>
          <el-button v-if="store.isSchool || store.isAdmin" @click="openCoach">新增教练</el-button>
          <el-button v-if="store.isSchool || store.isAdmin" type="primary" @click="openStudent">新增学员</el-button>
          <el-button v-if="store.isSchool || store.isAdmin" type="default" @click="exportUsers">导出账号</el-button>
        </div>
      </div>
    </template>
    <el-form inline class="filter">
      <el-form-item label="角色">
        <el-select v-model="query.roleCode" clearable placeholder="全部" style="width: 140px" @change="load">
          <el-option value="COACH" label="教练" />
          <el-option value="STUDENT" label="学员" />
        </el-select>
      </el-form-item>
    </el-form>
    <el-table :data="table.records" v-loading="loading" border>
      <el-table-column prop="nickname" label="昵称" min-width="120" />
      <el-table-column prop="username" label="用户名" min-width="120" />
      <el-table-column prop="roleCode" label="角色" width="100" />
      <el-table-column prop="schoolId" label="驾校ID" width="90" />
      <el-table-column prop="status" label="状态" width="80" />
    </el-table>
    <div v-if="loadError" class="list-error" data-testid="users-error">
      {{ loadError }}
      <el-button data-testid="users-retry" size="small" :loading="loading" @click="load">重试</el-button>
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
    <el-dialog v-model="coachDlg" title="新增教练" width="520px">
      <el-form :model="coachForm" label-width="100px">
        <el-form-item v-if="store.isAdmin" label="驾校ID"><el-input-number v-model="coachForm.schoolId" :min="1" /></el-form-item>
        <el-form-item label="用户名"><el-input v-model="coachForm.username" /></el-form-item>
        <el-form-item label="密码"><el-input v-model="coachForm.password" type="password" show-password /></el-form-item>
        <el-form-item label="手机"><el-input v-model="coachForm.phone" /></el-form-item>
        <el-form-item label="昵称"><el-input v-model="coachForm.nickname" /></el-form-item>
        <el-form-item label="教练证"><el-input v-model="coachForm.licenseNo" /></el-form-item>
        <el-form-item label="擅长"><el-input v-model="coachForm.specialty" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="coachDlg = false">取消</el-button>
        <el-button type="primary" :loading="submitting" :disabled="submitting" @click="saveCoach">保存</el-button>
      </template>
    </el-dialog>
    <el-dialog v-model="stuDlg" title="新增学员" width="520px">
      <el-form :model="stuForm" label-width="100px">
        <el-form-item v-if="store.isAdmin" label="驾校ID"><el-input-number v-model="stuForm.schoolId" :min="1" /></el-form-item>
        <el-form-item label="绑定教练ID"><el-input-number v-model="stuForm.coachId" :min="0" /></el-form-item>
        <el-form-item label="用户名"><el-input v-model="stuForm.username" /></el-form-item>
        <el-form-item label="密码"><el-input v-model="stuForm.password" type="password" show-password /></el-form-item>
        <el-form-item label="手机"><el-input v-model="stuForm.phone" /></el-form-item>
        <el-form-item label="昵称"><el-input v-model="stuForm.nickname" /></el-form-item>
        <el-form-item label="身份证"><el-input v-model="stuForm.idCardNo" /></el-form-item>
      </el-form>
      <template #footer>
        <el-button @click="stuDlg = false">取消</el-button>
        <el-button type="primary" :loading="submitting" :disabled="submitting" @click="saveStudent">保存</el-button>
      </template>
    </el-dialog>
  </el-card>
</template>

<script setup>
import { reactive, ref, onMounted } from 'vue'
import { ElMessage } from 'element-plus'
import { usersPage, userCreateCoach, userCreateStudent, reportExportUsers } from '@/api/biz'
import { downloadBlob } from '@/utils/download'
import { useUserStore } from '@/stores/user'

const store = useUserStore()
const loading = ref(false)
const loadError = ref('')
const submitting = ref(false)
const query = reactive({ current: 1, size: 10, roleCode: '' })
const table = reactive({ records: [], total: 0 })
const coachDlg = ref(false)
const stuDlg = ref(false)
const coachForm = reactive({
  schoolId: 1,
  username: '',
  password: '',
  phone: '',
  nickname: '',
  licenseNo: '',
  specialty: '',
})
const stuForm = reactive({
  schoolId: 1,
  coachId: null,
  username: '',
  password: '',
  phone: '',
  nickname: '',
  idCardNo: '',
})
let latestLoadId = 0
let pendingLoads = 0

async function load() {
  const loadId = ++latestLoadId
  pendingLoads += 1
  loading.value = true
  loadError.value = ''
  try {
    const params = { current: query.current, size: query.size }
    if (query.roleCode) params.roleCode = query.roleCode
    const res = await usersPage(params)
    if (loadId === latestLoadId) {
      table.records = res.records
      table.total = res.total
    }
  } catch (e) {
    if (loadId === latestLoadId) loadError.value = e?.message || '账号列表加载失败，请重试'
  } finally {
    pendingLoads -= 1
    if (pendingLoads === 0) loading.value = false
  }
}

function openCoach() {
  coachForm.schoolId = store.user?.schoolId || 1
  coachDlg.value = true
}

function openStudent() {
  stuForm.schoolId = store.user?.schoolId || 1
  stuDlg.value = true
}

async function saveCoach() {
  if (submitting.value) return
  submitting.value = true
  try {
    await userCreateCoach(coachForm)
    ElMessage.success('已创建')
    coachDlg.value = false
    await load()
  } catch (e) {
    ElMessage.error(e?.message || '教练创建失败')
  } finally {
    submitting.value = false
  }
}

async function saveStudent() {
  if (submitting.value) return
  submitting.value = true
  try {
    await userCreateStudent(stuForm)
    ElMessage.success('已创建')
    stuDlg.value = false
    await load()
  } catch (e) {
    ElMessage.error(e?.message || '学员创建失败')
  } finally {
    submitting.value = false
  }
}

onMounted(() => { void load() })

async function exportUsers() {
  try {
    const blob = await reportExportUsers()
    downloadBlob(blob, 'users.csv')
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
.filter {
  margin-bottom: 12px;
}
.pager {
  margin-top: 16px;
  justify-content: flex-end;
}
</style>

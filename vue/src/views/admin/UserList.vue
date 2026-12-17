<template>
  <div class="space-y-6">
    <WsPageHeader
      title="账号管理"
      :description="pageDescription"
      :badge="store.isAdmin ? '全平台范围' : '本校范围'"
    >
      <template v-if="store.isSchool || store.isAdmin" #actions>
        <Button
          type="button"
          variant="outline"
          size="sm"
          data-testid="user-export-btn"
          :disabled="exporting"
          @click="exportUsers"
        >
          <Loader2 v-if="exporting" class="size-3.5 animate-spin" aria-hidden="true" />
          <Download v-else class="size-3.5" aria-hidden="true" />
          <span>{{ exporting ? '导出中...' : '导出账号' }}</span>
        </Button>

        <Button
          type="button"
          variant="outline"
          size="sm"
          data-testid="user-add-coach-btn"
          @click="openCoach"
        >
          <UserCog class="size-3.5" aria-hidden="true" />
          <span>新增教练</span>
        </Button>

        <Button
          type="button"
          size="sm"
          data-testid="user-add-student-btn"
          @click="openStudent"
        >
          <UserPlus class="size-3.5" aria-hidden="true" />
          <span>新增学员</span>
        </Button>
      </template>
    </WsPageHeader>

    <WsFilterBar>
      <div role="group" aria-label="按角色筛选" class="flex flex-wrap items-center gap-1.5">
        <Button
          v-for="item in ROLE_FILTERS"
          :key="item.testId"
          type="button"
          size="sm"
          :variant="query.roleCode === item.value ? 'default' : 'outline'"
          :aria-pressed="query.roleCode === item.value"
          :data-testid="item.testId"
          @click="selectRole(item.value)"
        >
          {{ item.label }}
        </Button>
      </div>

      <template #actions>
        <form class="flex flex-wrap items-center gap-2" @submit.prevent="handleSearch">
          <div class="relative">
            <Search
              class="pointer-events-none absolute top-1/2 left-2.5 size-3.5 -translate-y-1/2 text-muted-foreground"
              aria-hidden="true"
            />
            <Input
              v-model="query.username"
              data-testid="user-search-input"
              aria-label="按用户名搜索"
              placeholder="按用户名搜索..."
              class="h-8 w-44 pl-8 sm:w-56"
            />
          </div>
          <Button
            type="submit"
            variant="outline"
            size="sm"
            data-testid="user-search-btn"
            :disabled="loading"
          >
            搜索
          </Button>
          <Button
            v-if="hasActiveFilter"
            type="button"
            variant="ghost"
            size="sm"
            data-testid="user-filter-reset"
            :disabled="loading"
            @click="resetFilters"
          >
            重置
          </Button>
        </form>
      </template>
    </WsFilterBar>

    <WsErrorBanner
      v-if="loadError"
      :message="loadError"
      :loading="loading"
      test-id="users-error"
      retry-test-id="users-retry"
      @retry="load()"
    />

    <WsDataTable
      data-testid="user-table"
      aria-label="账号列表"
      min-width="760px"
      :loading="loading"
      :empty="!loading && table.records.length === 0"
      empty-title="暂无匹配账号"
      empty-description="尝试切换角色筛选条件或清空用户名关键字。"
    >
      <template #header>
        <TableRow>
          <TableHead class="min-w-32">昵称</TableHead>
          <TableHead class="min-w-36">用户名</TableHead>
          <TableHead class="w-28">角色</TableHead>
          <TableHead class="w-36">手机号</TableHead>
          <TableHead class="w-24">驾校 ID</TableHead>
          <TableHead class="w-24">状态</TableHead>
        </TableRow>
      </template>

      <TableRow v-for="row in table.records" :key="row.id">
        <TableCell class="font-medium text-foreground">
          {{ row.nickname || '—' }}
        </TableCell>
        <TableCell class="font-mono text-xs text-muted-foreground">
          {{ row.username || '—' }}
        </TableCell>
        <TableCell>
          <WsStatusBadge :value="row.roleCode" kind="role" />
        </TableCell>
        <TableCell class="text-muted-foreground tabular-nums">
          {{ row.phone || '—' }}
        </TableCell>
        <TableCell class="text-muted-foreground tabular-nums">
          {{ row.schoolId ?? '—' }}
        </TableCell>
        <TableCell>
          <WsStatusBadge :value="row.status" kind="enabled" />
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

    <Dialog v-model:open="coachDlg">
      <DialogContent class="max-w-[92vw] sm:max-w-xl max-h-[90vh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>新增教练</DialogTitle>
          <DialogDescription>
            创建教练登录账号并绑定所属驾校与执教资质信息。
          </DialogDescription>
        </DialogHeader>

        <form class="space-y-4" @submit.prevent="saveCoach">
          <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <div v-if="store.isAdmin" class="space-y-1.5">
              <Label for="coach-school-id">驾校 ID <span class="text-destructive">*</span></Label>
              <Input
                id="coach-school-id"
                type="number"
                min="1"
                :model-value="coachForm.schoolId ?? ''"
                data-testid="coach-field-schoolId"
                class="tabular-nums"
                @update:model-value="coachForm.schoolId = parseOptionalNumber($event)"
              />
            </div>
            <div class="space-y-1.5">
              <Label for="coach-nickname">昵称</Label>
              <Input
                id="coach-nickname"
                v-model="coachForm.nickname"
                data-testid="coach-field-nickname"
                placeholder="例如：张教练"
              />
            </div>
            <div class="space-y-1.5">
              <Label for="coach-username">用户名 <span class="text-destructive">*</span></Label>
              <Input
                id="coach-username"
                v-model="coachForm.username"
                autocomplete="off"
                data-testid="coach-field-username"
                placeholder="登录账号"
              />
            </div>
            <div class="space-y-1.5">
              <Label for="coach-password">密码 <span class="text-destructive">*</span></Label>
              <div class="relative">
                <Input
                  id="coach-password"
                  v-model="coachForm.password"
                  :type="showCoachPassword ? 'text' : 'password'"
                  autocomplete="new-password"
                  data-testid="coach-field-password"
                  class="pr-9"
                  placeholder="初始登录密码"
                />
                <button
                  type="button"
                  class="absolute inset-y-0 right-0 flex items-center px-2.5 text-muted-foreground hover:text-foreground cursor-pointer"
                  :aria-label="showCoachPassword ? '隐藏密码' : '显示密码'"
                  @click="showCoachPassword = !showCoachPassword"
                >
                  <EyeOff v-if="showCoachPassword" class="size-4" aria-hidden="true" />
                  <Eye v-else class="size-4" aria-hidden="true" />
                </button>
              </div>
            </div>
            <div class="space-y-1.5">
              <Label for="coach-phone">手机</Label>
              <Input
                id="coach-phone"
                v-model="coachForm.phone"
                data-testid="coach-field-phone"
                placeholder="联系电话"
              />
            </div>
            <div class="space-y-1.5">
              <Label for="coach-license">教练证号</Label>
              <Input
                id="coach-license"
                v-model="coachForm.licenseNo"
                data-testid="coach-field-licenseNo"
                placeholder="教练员证编号"
              />
            </div>
            <div class="space-y-1.5 sm:col-span-2">
              <Label for="coach-specialty">擅长科目</Label>
              <Input
                id="coach-specialty"
                v-model="coachForm.specialty"
                data-testid="coach-field-specialty"
                placeholder="例如：科目二倒车入库、坡道起步"
              />
            </div>
            <div class="space-y-1.5 sm:col-span-2">
              <Label for="coach-intro">个人简介</Label>
              <Textarea
                id="coach-intro"
                v-model="coachForm.intro"
                data-testid="coach-field-intro"
                placeholder="可选，教学经验或带教风格说明"
                rows="2"
              />
            </div>
          </div>

          <DialogFooter>
            <Button type="button" variant="outline" :disabled="submitting" @click="coachDlg = false">
              取消
            </Button>
            <Button type="submit" :disabled="submitting" data-testid="coach-save-btn">
              <Loader2 v-if="submitting" class="size-4 animate-spin" aria-hidden="true" />
              <span>{{ submitting ? '保存中...' : '保存教练' }}</span>
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>

    <Dialog v-model:open="stuDlg">
      <DialogContent class="max-w-[92vw] sm:max-w-xl max-h-[90vh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>新增学员</DialogTitle>
          <DialogDescription>
            创建学员账号并按需关联所属驾校与带教教练。
          </DialogDescription>
        </DialogHeader>

        <form class="space-y-4" @submit.prevent="saveStudent">
          <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <div v-if="store.isAdmin" class="space-y-1.5">
              <Label for="stu-school-id">驾校 ID <span class="text-destructive">*</span></Label>
              <Input
                id="stu-school-id"
                type="number"
                min="1"
                :model-value="stuForm.schoolId ?? ''"
                data-testid="student-field-schoolId"
                class="tabular-nums"
                @update:model-value="stuForm.schoolId = parseOptionalNumber($event)"
              />
            </div>
            <div class="space-y-1.5">
              <Label for="stu-coach-id">绑定教练 ID</Label>
              <Input
                id="stu-coach-id"
                type="number"
                min="1"
                :model-value="stuForm.coachId ?? ''"
                data-testid="student-field-coachId"
                class="tabular-nums"
                placeholder="可选"
                @update:model-value="stuForm.coachId = parseNullableNumber($event)"
              />
            </div>
            <div class="space-y-1.5">
              <Label for="stu-username">用户名 <span class="text-destructive">*</span></Label>
              <Input
                id="stu-username"
                v-model="stuForm.username"
                autocomplete="off"
                data-testid="student-field-username"
                placeholder="登录账号"
              />
            </div>
            <div class="space-y-1.5">
              <Label for="stu-password">密码 <span class="text-destructive">*</span></Label>
              <div class="relative">
                <Input
                  id="stu-password"
                  v-model="stuForm.password"
                  :type="showStuPassword ? 'text' : 'password'"
                  autocomplete="new-password"
                  data-testid="student-field-password"
                  class="pr-9"
                  placeholder="初始登录密码"
                />
                <button
                  type="button"
                  class="absolute inset-y-0 right-0 flex items-center px-2.5 text-muted-foreground hover:text-foreground cursor-pointer"
                  :aria-label="showStuPassword ? '隐藏密码' : '显示密码'"
                  @click="showStuPassword = !showStuPassword"
                >
                  <EyeOff v-if="showStuPassword" class="size-4" aria-hidden="true" />
                  <Eye v-else class="size-4" aria-hidden="true" />
                </button>
              </div>
            </div>
            <div class="space-y-1.5">
              <Label for="stu-nickname">昵称</Label>
              <Input
                id="stu-nickname"
                v-model="stuForm.nickname"
                data-testid="student-field-nickname"
                placeholder="学员姓名或昵称"
              />
            </div>
            <div class="space-y-1.5">
              <Label for="stu-phone">手机</Label>
              <Input
                id="stu-phone"
                v-model="stuForm.phone"
                data-testid="student-field-phone"
                placeholder="联系电话"
              />
            </div>
            <div class="space-y-1.5 sm:col-span-2">
              <Label for="stu-id-card">身份证号</Label>
              <Input
                id="stu-id-card"
                v-model="stuForm.idCardNo"
                data-testid="student-field-idCardNo"
                placeholder="可选，用于报名及考务建档"
              />
            </div>
          </div>

          <DialogFooter>
            <Button type="button" variant="outline" :disabled="submitting" @click="stuDlg = false">
              取消
            </Button>
            <Button type="submit" :disabled="submitting" data-testid="student-save-btn">
              <Loader2 v-if="submitting" class="size-4 animate-spin" aria-hidden="true" />
              <span>{{ submitting ? '保存中...' : '保存学员' }}</span>
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>
  </div>
</template>

<script setup>
import { computed, onActivated, onBeforeUnmount, onDeactivated, onMounted, reactive, ref } from 'vue'
import { Download, Eye, EyeOff, Loader2, Search, UserCog, UserPlus } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import { reportExportUsers, userCreateCoach, userCreateStudent, usersPage } from '@/api/biz'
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

defineOptions({ name: 'WsUserList' })

const ROLE_FILTERS = [
  { value: '', label: '全部', testId: 'role-filter-ALL' },
  { value: 'ADMIN', label: '管理员', testId: 'role-filter-ADMIN' },
  { value: 'SCHOOL', label: '驾校', testId: 'role-filter-SCHOOL' },
  { value: 'COACH', label: '教练', testId: 'role-filter-COACH' },
  { value: 'STUDENT', label: '学员', testId: 'role-filter-STUDENT' },
]

function createCoachDefaults(schoolId) {
  return {
    schoolId,
    username: '',
    password: '',
    phone: '',
    nickname: '',
    licenseNo: '',
    specialty: '',
    intro: '',
  }
}

function createStudentDefaults(schoolId) {
  return {
    schoolId,
    coachId: null,
    username: '',
    password: '',
    phone: '',
    nickname: '',
    idCardNo: '',
  }
}

function parseOptionalNumber(val) {
  if (val === '' || val === null || val === undefined) return undefined
  const num = Number(val)
  return Number.isFinite(num) ? num : undefined
}

function parseNullableNumber(val) {
  if (val === '' || val === null || val === undefined) return null
  const num = Number(val)
  return Number.isFinite(num) ? num : null
}

const store = useUserStore()
const loading = ref(false)
const refreshing = ref(false)
const loadError = ref('')
const submitting = ref(false)
const exporting = ref(false)
const showCoachPassword = ref(false)
const showStuPassword = ref(false)
const query = reactive({ current: 1, size: 10, roleCode: '', username: '' })
const table = reactive({ records: [], total: 0 })
const coachDlg = ref(false)
const stuDlg = ref(false)
const coachForm = reactive(createCoachDefaults(1))
const stuForm = reactive(createStudentDefaults(1))

let latestLoadId = 0
let pendingForegroundLoads = 0
let pendingBackgroundLoads = 0
let hasLoadedOnce = false
let disposed = false

const pageDescription = computed(() =>
  store.isAdmin
    ? '管理全平台管理员、驾校、教练与学员账号，支持角色筛选与用户名检索。'
    : '管理本校教练与学员账号，支持角色筛选与用户名检索。',
)

const hasActiveFilter = computed(() => Boolean(query.roleCode || query.username.trim()))

async function load({ background = false } = {}) {
  const loadId = ++latestLoadId
  if (background) {
    pendingBackgroundLoads += 1
    refreshing.value = true
  } else {
    pendingForegroundLoads += 1
    loading.value = true
    loadError.value = ''
  }

  try {
    const params = { current: query.current, size: query.size }
    if (query.roleCode) params.roleCode = query.roleCode
    const trimmedUsername = query.username.trim()
    if (trimmedUsername) params.username = trimmedUsername

    const res = await usersPage(params)
    if (!disposed && loadId === latestLoadId) {
      table.records = Array.isArray(res?.records) ? res.records : []
      table.total = Number(res?.total || 0)
      hasLoadedOnce = true
      loadError.value = ''
    }
  } catch (e) {
    if (!disposed && loadId === latestLoadId && !background) {
      loadError.value = e?.message || '账号列表加载失败，请重试'
    }
  } finally {
    if (background) {
      pendingBackgroundLoads = Math.max(0, pendingBackgroundLoads - 1)
      if (!disposed && pendingBackgroundLoads === 0) refreshing.value = false
    } else {
      pendingForegroundLoads = Math.max(0, pendingForegroundLoads - 1)
      if (!disposed && pendingForegroundLoads === 0) loading.value = false
    }
  }
}

function selectRole(roleCode) {
  query.roleCode = roleCode
  query.current = 1
  void load()
}

function handleSearch() {
  query.current = 1
  void load()
}

function resetFilters() {
  query.roleCode = ''
  query.username = ''
  query.current = 1
  void load()
}

function openCoach() {
  Object.assign(coachForm, createCoachDefaults(store.user?.schoolId || 1))
  showCoachPassword.value = false
  coachDlg.value = true
}

function openStudent() {
  Object.assign(stuForm, createStudentDefaults(store.user?.schoolId || 1))
  showStuPassword.value = false
  stuDlg.value = true
}

async function saveCoach() {
  if (submitting.value) return
  submitting.value = true
  try {
    await userCreateCoach({
      ...coachForm,
      schoolId: parseOptionalNumber(coachForm.schoolId),
    })
    if (disposed) return
    ElMessage.success('已创建')
    coachDlg.value = false
    await load()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '教练创建失败')
    }
  } finally {
    submitting.value = false
  }
}

async function saveStudent() {
  if (submitting.value) return
  submitting.value = true
  try {
    await userCreateStudent({
      ...stuForm,
      schoolId: parseOptionalNumber(stuForm.schoolId),
      coachId: parseNullableNumber(stuForm.coachId),
    })
    if (disposed) return
    ElMessage.success('已创建')
    stuDlg.value = false
    await load()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '学员创建失败')
    }
  } finally {
    submitting.value = false
  }
}

async function exportUsers() {
  if (exporting.value) return
  exporting.value = true
  try {
    const blob = await reportExportUsers()
    if (disposed) return
    downloadBlob(blob, 'users.csv')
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
  coachDlg.value = false
  stuDlg.value = false
})

onBeforeUnmount(() => {
  disposed = true
  latestLoadId += 1
})

defineExpose({
  openCoach,
  openStudent,
  saveCoach,
  saveStudent,
  exportUsers,
  selectRole,
  handleSearch,
  resetFilters,
  coachDlg,
  stuDlg,
  coachForm,
  stuForm,
  submitting,
  table,
  loading,
  loadError,
  query,
  load,
})
</script>

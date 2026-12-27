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
          v-for="item in visibleRoleFilters"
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
      min-width="680px"
      :loading="loading"
      :empty="!loading && table.records.length === 0"
      empty-title="暂无匹配账号"
      empty-description="尝试切换角色筛选条件或清空用户名关键字。"
    >
      <template #header>
        <TableRow>
          <TableHead class="min-w-28">昵称与账号</TableHead>
          <TableHead class="w-20">角色</TableHead>
          <TableHead class="w-32">手机号</TableHead>
          <TableHead v-if="store.isAdmin" class="min-w-28">所属驾校</TableHead>
          <TableHead class="min-w-28">阶段 / 绑定教练</TableHead>
          <TableHead class="w-20">状态</TableHead>
          <TableHead class="w-32 text-right ws-sticky-action">操作</TableHead>
        </TableRow>
      </template>

      <TableRow v-for="row in table.records" :key="row.id">
        <TableCell>
          <div class="flex flex-col">
            <span class="font-medium text-foreground">{{ row.nickname || '—' }}</span>
            <span class="font-mono text-xs text-muted-foreground">{{ row.username || '—' }}</span>
          </div>
        </TableCell>
        <TableCell class="whitespace-nowrap">
          <WsStatusBadge :value="row.roleCode" kind="role" />
        </TableCell>
        <TableCell class="text-muted-foreground tabular-nums whitespace-nowrap">
          {{ row.phone || '—' }}
        </TableCell>
        <TableCell v-if="store.isAdmin" class="text-xs text-muted-foreground">
          {{ row.schoolName || (row.schoolId ? `驾校 #${row.schoolId}` : '—') }}
        </TableCell>
        <TableCell>
          <div v-if="row.roleCode === 'STUDENT'" class="flex flex-wrap items-center gap-1.5">
            <WsStatusBadge :value="row.learningStage || 1" kind="stage" />
            <span v-if="row.coachNickname" class="text-xs text-muted-foreground">
              {{ row.coachNickname }}
            </span>
          </div>
          <span v-else class="text-xs text-muted-foreground">—</span>
        </TableCell>
        <TableCell class="whitespace-nowrap">
          <WsStatusBadge :value="row.status" kind="enabled" />
        </TableCell>
        <TableCell class="text-right ws-sticky-action whitespace-nowrap">
          <div class="inline-flex items-center justify-end gap-1">
            <Button
              v-if="row.roleCode === 'STUDENT' && row.studentRowId"
              type="button"
              variant="ghost"
              size="sm"
              class="h-7 px-2 text-xs text-primary hover:bg-primary/10 hover:text-primary"
              :data-testid="`user-stage-edit-${row.id}`"
              @click="openStageDialog(row)"
            >
              调整阶段
            </Button>
            <Button
              v-if="store.isAdmin"
              type="button"
              variant="ghost"
              size="sm"
              class="h-7 px-2 text-xs"
              :class="isEnabledFlag(row.status) ? 'text-destructive hover:bg-destructive/10 hover:text-destructive' : 'text-emerald-700 hover:bg-emerald-50 dark:text-emerald-300 dark:hover:bg-emerald-950/40'"
              :data-testid="`user-toggle-status-${row.id}`"
              :disabled="isSelfUser(row) || statusUpdatingId === row.id"
              :title="isSelfUser(row) ? '不能停用当前登录账号' : ''"
              @click="openStatusConfirm(row)"
            >
              {{ isEnabledFlag(row.status) ? '停用' : '启用' }}
            </Button>
            <span
              v-if="!(row.roleCode === 'STUDENT' && row.studentRowId) && !store.isAdmin"
              class="text-xs text-muted-foreground"
            >
              —
            </span>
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
              <Label for="coach-school-id">所属驾校 <span class="text-destructive">*</span></Label>
              <Select
                :model-value="coachForm.schoolId != null ? String(coachForm.schoolId) : ''"
                :disabled="schoolsLoading"
                @update:model-value="coachForm.schoolId = parseOptionalNumber($event)"
              >
                <SelectTrigger id="coach-school-id" class="w-full" data-testid="coach-field-schoolId">
                  <SelectValue :placeholder="schoolsLoading ? '加载驾校中...' : '请选择驾校'">
                    {{ selectedSchoolLabel(coachForm.schoolId) }}
                  </SelectValue>
                </SelectTrigger>
                <SelectContent>
                  <SelectItem
                    v-for="s in schoolOpts"
                    :key="s.id"
                    :value="String(s.id)"
                  >
                    {{ s.name }} (#{{ s.id }})
                  </SelectItem>
                </SelectContent>
              </Select>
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
              <Label for="stu-school-id">所属驾校 <span class="text-destructive">*</span></Label>
              <Select
                :model-value="stuForm.schoolId != null ? String(stuForm.schoolId) : ''"
                :disabled="schoolsLoading"
                @update:model-value="handleStudentSchoolChange($event)"
              >
                <SelectTrigger id="stu-school-id" class="w-full" data-testid="student-field-schoolId">
                  <SelectValue :placeholder="schoolsLoading ? '加载驾校中...' : '请选择驾校'">
                    {{ selectedSchoolLabel(stuForm.schoolId) }}
                  </SelectValue>
                </SelectTrigger>
                <SelectContent>
                  <SelectItem
                    v-for="s in schoolOpts"
                    :key="s.id"
                    :value="String(s.id)"
                  >
                    {{ s.name }} (#{{ s.id }})
                  </SelectItem>
                </SelectContent>
              </Select>
            </div>
            <div class="space-y-1.5">
              <Label for="stu-coach-id">绑定教练</Label>
              <Select
                :model-value="stuForm.coachId != null ? String(stuForm.coachId) : NO_COACH_VALUE"
                :disabled="coachesLoading"
                @update:model-value="handleStudentCoachChange($event)"
              >
                <SelectTrigger id="stu-coach-id" class="w-full" data-testid="student-field-coachId">
                  <SelectValue :placeholder="coachesLoading ? '加载教练中...' : '可选，暂不绑定'">
                    {{ selectedCoachLabel(stuForm.coachId) }}
                  </SelectValue>
                </SelectTrigger>
                <SelectContent>
                  <SelectItem :value="NO_COACH_VALUE">暂不绑定教练</SelectItem>
                  <SelectItem
                    v-for="c in coachOpts"
                    :key="c.coachId"
                    :value="String(c.coachId)"
                  >
                    {{ c.nickname || c.username || `教练 #${c.coachId}` }}（{{ c.username || `#${c.coachId}` }}）
                  </SelectItem>
                </SelectContent>
              </Select>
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

    <Dialog v-model:open="stageDlg">
      <DialogContent class="max-w-[92vw] sm:max-w-md">
        <DialogHeader>
          <DialogTitle>调整学车阶段</DialogTitle>
          <DialogDescription>
            为学员「{{ stageForm.nickname || stageForm.username }}」更新当前学车阶段（1-4 对应科目一至科目四，5 为已结业）。
          </DialogDescription>
        </DialogHeader>

        <div class="space-y-3 py-1">
          <div role="group" aria-label="学车阶段选项" class="grid grid-cols-2 gap-2 sm:grid-cols-3">
            <Button
              v-for="opt in STAGE_OPTIONS"
              :key="opt.value"
              type="button"
              size="sm"
              :variant="stageForm.stage === opt.value ? 'default' : 'outline'"
              :aria-pressed="stageForm.stage === opt.value"
              :data-testid="`user-stage-option-${opt.value}`"
              @click="stageForm.stage = opt.value"
            >
              {{ opt.label }}
            </Button>
          </div>
        </div>

        <DialogFooter>
          <Button type="button" variant="outline" :disabled="stageSubmitting" @click="stageDlg = false">
            取消
          </Button>
          <Button
            type="button"
            data-testid="user-stage-save-btn"
            :disabled="stageSubmitting"
            @click="saveStudentStage"
          >
            <Loader2 v-if="stageSubmitting" class="size-4 animate-spin" aria-hidden="true" />
            <span>{{ stageSubmitting ? '保存中...' : '确认调整' }}</span>
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>

    <WsConfirmDialog
      :open="statusConfirmOpen"
      :title="statusConfirmTitle"
      :description="statusConfirmDescription"
      :confirm-text="statusConfirmTarget && isEnabledFlag(statusConfirmTarget.status) ? '确认停用' : '确认启用'"
      cancel-text="取消"
      :variant="statusConfirmTarget && isEnabledFlag(statusConfirmTarget.status) ? 'destructive' : 'default'"
      :loading="statusUpdatingId !== null"
      @update:open="handleStatusConfirmOpenChange"
      @confirm="confirmToggleStatus"
    />
  </div>
</template>

<script setup>
import { computed, onActivated, onBeforeUnmount, onDeactivated, onMounted, reactive, ref } from 'vue'
import { Download, Eye, EyeOff, Loader2, Search, UserCog, UserPlus } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import {
  coachOptions,
  reportExportUsers,
  rosterLearningStage,
  schoolsPage,
  userCreateCoach,
  userCreateStudent,
  usersPage,
  userStatus,
} from '@/api/biz'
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

defineOptions({ name: 'WsUserList' })

const ROLE_FILTERS = [
  { value: '', label: '全部', testId: 'role-filter-ALL' },
  { value: 'ADMIN', label: '管理员', testId: 'role-filter-ADMIN' },
  { value: 'SCHOOL', label: '驾校', testId: 'role-filter-SCHOOL' },
  { value: 'COACH', label: '教练', testId: 'role-filter-COACH' },
  { value: 'STUDENT', label: '学员', testId: 'role-filter-STUDENT' },
]

const STAGE_OPTIONS = [
  { value: 1, label: '科目一' },
  { value: 2, label: '科目二' },
  { value: 3, label: '科目三' },
  { value: 4, label: '科目四' },
  { value: 5, label: '已结业' },
]

const NO_COACH_VALUE = '__NONE__'

function isEnabledFlag(val) {
  if (typeof val === 'string') {
    const normalized = val.trim().toLowerCase()
    return Boolean(normalized) && normalized !== '0' && normalized !== 'false' && normalized !== 'disabled'
  }
  return Boolean(val)
}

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
const schoolOpts = ref([])
const schoolsLoading = ref(false)
const coachOpts = ref([])
const coachesLoading = ref(false)
const stageDlg = ref(false)
const stageSubmitting = ref(false)
const stageForm = reactive({ userId: null, studentRowId: null, nickname: '', username: '', stage: 1 })
const statusConfirmOpen = ref(false)
const statusConfirmTarget = ref(null)
const statusUpdatingId = ref(null)

let latestLoadId = 0
let latestCoachOptsId = 0
let pendingForegroundLoads = 0
let pendingBackgroundLoads = 0
let hasLoadedOnce = false
let disposed = false

const visibleRoleFilters = computed(() =>
  store.isAdmin
    ? ROLE_FILTERS
    : ROLE_FILTERS.filter((item) => item.value !== 'ADMIN' && item.value !== 'SCHOOL'),
)

const statusConfirmTitle = computed(() => {
  const target = statusConfirmTarget.value
  if (!target) return '确认操作'
  return isEnabledFlag(target.status) ? '确认停用账号' : '确认启用账号'
})

const statusConfirmDescription = computed(() => {
  const target = statusConfirmTarget.value
  if (!target) return ''
  const label = target.nickname || target.username || `#${target.id}`
  return isEnabledFlag(target.status)
    ? `停用「${label}」后将立即失效其登录会话，是否继续？`
    : `启用「${label}」后将恢复该账号登录与使用权限，是否继续？`
})

function isSelfUser(row) {
  return store.user?.id != null && Number(row?.id) === Number(store.user.id)
}

function selectedSchoolLabel(schoolId) {
  if (schoolId == null || schoolId === '') return ''
  const match = schoolOpts.value.find((s) => Number(s.id) === Number(schoolId))
  return match ? `${match.name} (#${match.id})` : `驾校 #${schoolId}`
}

function selectedCoachLabel(coachId) {
  if (coachId == null || coachId === '') return '暂不绑定教练'
  const match = coachOpts.value.find((c) => Number(c.coachId) === Number(coachId))
  return match ? `${match.nickname || match.username}（${match.username || `#${match.coachId}`}）` : `教练 #${coachId}`
}

async function loadSchoolOptions() {
  if (!store.isAdmin || schoolsLoading.value) return
  schoolsLoading.value = true
  try {
    const res = await schoolsPage({ current: 1, size: 200 })
    if (!disposed) {
      schoolOpts.value = Array.isArray(res?.records) ? res.records : []
    }
  } catch {
    if (!disposed) {
      schoolOpts.value = []
    }
  } finally {
    if (!disposed) schoolsLoading.value = false
  }
}

async function loadCoachOptionsForSchool(schoolId) {
  const reqId = ++latestCoachOptsId
  coachesLoading.value = true
  try {
    const params = store.isAdmin && schoolId ? { schoolId } : undefined
    const res = await coachOptions(params)
    if (!disposed && reqId === latestCoachOptsId) {
      coachOpts.value = Array.isArray(res) ? res : []
    }
  } catch {
    if (!disposed && reqId === latestCoachOptsId) {
      coachOpts.value = []
    }
  } finally {
    if (!disposed && reqId === latestCoachOptsId) {
      coachesLoading.value = false
    }
  }
}

function handleStudentSchoolChange(val) {
  stuForm.schoolId = parseOptionalNumber(val)
  stuForm.coachId = null
  void loadCoachOptionsForSchool(stuForm.schoolId)
}

function handleStudentCoachChange(val) {
  stuForm.coachId = val === NO_COACH_VALUE ? null : parseNullableNumber(val)
}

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
  if (store.isAdmin) {
    void loadSchoolOptions()
  }
}

function openStudent() {
  const defaultSchoolId = store.user?.schoolId || 1
  Object.assign(stuForm, createStudentDefaults(defaultSchoolId))
  showStuPassword.value = false
  stuDlg.value = true
  if (store.isAdmin) {
    void loadSchoolOptions()
  }
  void loadCoachOptionsForSchool(defaultSchoolId)
}

function openStageDialog(row) {
  if (!row?.studentRowId) return
  stageForm.userId = row.id
  stageForm.studentRowId = row.studentRowId
  stageForm.nickname = row.nickname || ''
  stageForm.username = row.username || ''
  stageForm.stage = Number(row.learningStage || 1)
  stageDlg.value = true
}

async function saveStudentStage() {
  if (stageSubmitting.value || !stageForm.studentRowId) return
  stageSubmitting.value = true
  try {
    await rosterLearningStage(stageForm.studentRowId, stageForm.stage)
    if (disposed) return
    ElMessage.success('学车阶段已更新')
    stageDlg.value = false
    await load()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '学车阶段更新失败')
    }
  } finally {
    stageSubmitting.value = false
  }
}

function openStatusConfirm(row) {
  if (!store.isAdmin || !row || isSelfUser(row) || statusUpdatingId.value !== null) return
  statusConfirmTarget.value = row
  statusConfirmOpen.value = true
}

function handleStatusConfirmOpenChange(nextOpen) {
  if (statusUpdatingId.value !== null && !nextOpen) return
  statusConfirmOpen.value = Boolean(nextOpen)
  if (!nextOpen) {
    statusConfirmTarget.value = null
  }
}

async function confirmToggleStatus() {
  const target = statusConfirmTarget.value
  if (!target || statusUpdatingId.value !== null) return
  const nextStatus = isEnabledFlag(target.status) ? 0 : 1
  statusUpdatingId.value = target.id
  try {
    await userStatus(target.id, nextStatus)
    if (disposed) return
    ElMessage.success(nextStatus === 1 ? '已启用' : '已停用')
    statusConfirmOpen.value = false
    statusConfirmTarget.value = null
    await load()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '状态更新失败')
    }
  } finally {
    statusUpdatingId.value = null
  }
}

async function saveCoach() {
  if (submitting.value) return
  if (store.isAdmin && !parseOptionalNumber(coachForm.schoolId)) {
    ElMessage.warning('请选择所属驾校')
    return
  }
  if (!String(coachForm.username || '').trim()) {
    ElMessage.warning('请填写用户名')
    return
  }
  if (!String(coachForm.password || '').trim()) {
    ElMessage.warning('请填写密码')
    return
  }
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
  if (store.isAdmin && !parseOptionalNumber(stuForm.schoolId)) {
    ElMessage.warning('请选择所属驾校')
    return
  }
  if (!String(stuForm.username || '').trim()) {
    ElMessage.warning('请填写用户名')
    return
  }
  if (!String(stuForm.password || '').trim()) {
    ElMessage.warning('请填写密码')
    return
  }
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
  stageDlg.value = false
  statusConfirmOpen.value = false
})

onBeforeUnmount(() => {
  disposed = true
  latestLoadId += 1
})

defineExpose({
  openCoach,
  openStudent,
  openStageDialog,
  saveStudentStage,
  openStatusConfirm,
  confirmToggleStatus,
  saveCoach,
  saveStudent,
  exportUsers,
  selectRole,
  handleSearch,
  resetFilters,
  coachDlg,
  stuDlg,
  stageDlg,
  stageForm,
  statusConfirmOpen,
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

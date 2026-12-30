<template>
  <div class="space-y-6">
    <WsPageHeader
      title="驾校管理"
      description="统一管理平台入驻驾校档案、入驻审核、收费标准及初始管理员账号。"
      badge="平台管理"
    >
      <template #actions>
        <Button
          type="button"
          variant="outline"
          size="sm"
          data-testid="schools-refresh"
          :disabled="loading || refreshing"
          @click="handleRefresh"
        >
          <RefreshCw
            class="size-3.5"
            :class="{ 'animate-spin': loading || refreshing }"
            aria-hidden="true"
          />
          <span>{{ refreshing ? '刷新中...' : '刷新' }}</span>
        </Button>

        <Button
          type="button"
          size="sm"
          data-testid="school-add-btn"
          @click="openAdd"
        >
          <Plus class="size-3.5" aria-hidden="true" />
          <span>新增驾校</span>
        </Button>
      </template>
    </WsPageHeader>

    <section
      aria-label="驾校规模概览"
      class="grid grid-cols-1 gap-4 sm:grid-cols-2"
    >
      <WsStatCard
        label="总驾校数"
        :value="table.total"
        hint="当前筛选条件下驾校总数量"
        tone="primary"
        :loading="loading && table.records.length === 0"
      >
        <template #icon>
          <Building2 class="size-4" aria-hidden="true" />
        </template>
      </WsStatCard>

      <WsStatCard
        label="本页正常营业"
        :value="activeSchoolCount"
        :hint="`本页共 ${table.records.length} 家驾校`"
        tone="success"
        :loading="loading && table.records.length === 0"
      >
        <template #icon>
          <CheckCircle2 class="size-4" aria-hidden="true" />
        </template>
      </WsStatCard>
    </section>

    <WsFilterBar>
      <div role="group" aria-label="按入驻审核状态筛选" class="flex flex-wrap items-center gap-1.5">
        <Button
          v-for="item in AUDIT_STATUS_FILTERS"
          :key="item.testId"
          type="button"
          size="sm"
          :variant="query.auditStatus === item.value ? 'default' : 'outline'"
          :aria-pressed="query.auditStatus === item.value"
          :data-testid="item.testId"
          @click="selectAuditStatus(item.value)"
        >
          {{ item.label }}
        </Button>
      </div>
    </WsFilterBar>

    <WsErrorBanner
      v-if="loadError"
      :message="loadError"
      :loading="loading"
      test-id="schools-error"
      retry-test-id="schools-retry"
      @retry="load()"
    />

    <WsDataTable
      data-testid="school-table"
      aria-label="驾校列表"
      min-width="780px"
      :loading="loading"
      :empty="!loading && table.records.length === 0"
      empty-title="暂无驾校数据"
      empty-description="尝试切换审核状态筛选，或点击右上角「新增驾校」登记合作驾校。"
    >
      <template #header>
        <TableRow>
          <TableHead class="w-12">ID</TableHead>
          <TableHead class="min-w-40">驾校名称</TableHead>
          <TableHead class="min-w-40">地址与电话</TableHead>
          <TableHead class="w-28">C1 / C2 收费</TableHead>
          <TableHead class="w-32">审核状态</TableHead>
          <TableHead class="w-20">状态</TableHead>
          <TableHead class="w-36 text-right ws-sticky-action">操作</TableHead>
        </TableRow>
      </template>

      <TableRow v-for="row in table.records" :key="row.id">
        <TableCell class="font-mono text-xs text-muted-foreground tabular-nums">
          {{ row.id ?? '—' }}
        </TableCell>
        <TableCell>
          <div class="flex flex-col">
            <span class="font-medium text-foreground">{{ row.name || '—' }}</span>
            <span v-if="row.shortName || row.city || row.contactName" class="text-xs text-muted-foreground">
              {{ [row.shortName, row.city, row.contactName].filter(Boolean).join(' · ') }}
            </span>
            <span v-if="row.licenseNo" class="font-mono text-[11px] text-muted-foreground/80">
              证号 {{ row.licenseNo }}
            </span>
          </div>
        </TableCell>
        <TableCell class="max-w-52 text-muted-foreground" :title="row.address || ''">
          <div class="line-clamp-2 text-xs leading-snug">{{ row.address || '—' }}</div>
          <div class="mt-0.5 text-xs tabular-nums text-foreground/80">{{ row.contactPhone || '—' }}</div>
        </TableCell>
        <TableCell class="tabular-nums whitespace-nowrap">
          <div class="flex flex-col text-xs leading-5">
            <span>C1 {{ formatPrice(row.priceC1) }}</span>
            <span class="text-muted-foreground">C2 {{ formatPrice(row.priceC2) }}</span>
          </div>
        </TableCell>
        <TableCell>
          <div class="flex flex-col items-start gap-1">
            <span
              :data-testid="`school-audit-badge-${row.id}`"
              class="inline-flex items-center rounded-md border px-2 py-0.5 text-[11px] font-medium whitespace-nowrap"
              :class="auditStatusBadgeClass(row.auditStatus)"
            >
              {{ formatAuditStatus(row.auditStatus) }}
            </span>
            <span
              v-if="row.auditRemark"
              class="max-w-36 truncate text-[11px] text-muted-foreground"
              :title="row.auditRemark"
            >
              {{ row.auditRemark }}
            </span>
            <button
              v-if="row.licenseAttachmentUrl"
              type="button"
              :data-testid="`school-license-preview-${row.id}`"
              class="text-[11px] font-medium text-primary hover:underline cursor-pointer"
              @click="openLicensePreview(row.licenseAttachmentUrl)"
            >
              查看资质证件
            </button>
          </div>
        </TableCell>
        <TableCell class="whitespace-nowrap">
          <WsStatusBadge :value="row.status" kind="enabled" />
        </TableCell>
        <TableCell class="text-right ws-sticky-action whitespace-nowrap">
          <div class="inline-flex items-center justify-end gap-1">
            <Button
              v-if="canAuditSchool(row)"
              type="button"
              variant="ghost"
              size="sm"
              class="h-7 px-2 text-xs text-amber-700 hover:bg-amber-50 dark:text-amber-300 dark:hover:bg-amber-950/40"
              :data-testid="`school-audit-btn-${row.id}`"
              @click="openAuditDialog(row)"
            >
              审核
            </Button>
            <Button
              type="button"
              variant="ghost"
              size="sm"
              class="h-7 px-2 text-xs text-primary hover:bg-primary/10 hover:text-primary"
              :data-testid="`school-edit-${row.id}`"
              @click="openEdit(row)"
            >
              编辑
            </Button>
            <Button
              type="button"
              variant="ghost"
              size="sm"
              class="h-7 px-2 text-xs"
              :class="isEnabledFlag(row.status) ? 'text-destructive hover:bg-destructive/10 hover:text-destructive' : 'text-emerald-700 hover:bg-emerald-50 dark:text-emerald-300 dark:hover:bg-emerald-950/40'"
              :data-testid="`school-toggle-status-${row.id}`"
              :disabled="statusUpdatingId === row.id"
              @click="openToggleStatus(row)"
            >
              {{ isEnabledFlag(row.status) ? '停用' : '启用' }}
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
      <DialogContent class="max-w-[92vw] sm:max-w-2xl max-h-[90vh] overflow-y-auto">
        <DialogHeader>
          <DialogTitle>{{ isEditing ? '编辑驾校' : '新增驾校' }}</DialogTitle>
          <DialogDescription>
            {{ isEditing ? '更新驾校基础档案、联系方式与收费标准。' : '填写驾校基础档案、收费标准，并同步创建该驾校的初始管理员登录账号。' }}
          </DialogDescription>
        </DialogHeader>

        <form class="space-y-4" @submit.prevent="save">
          <section class="space-y-3 rounded-lg border border-border/80 bg-[var(--ws-surface-muted,#f8fafc)] p-4">
            <h3 class="text-xs font-semibold tracking-wide text-muted-foreground">基本信息</h3>
            <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <div class="space-y-1.5">
                <Label for="school-name">驾校名称 <span class="text-destructive">*</span></Label>
                <Input
                  id="school-name"
                  v-model="form.name"
                  data-testid="school-field-name"
                  placeholder="请输入与营业执照一致的名称"
                />
              </div>
              <div class="space-y-1.5">
                <Label for="school-short-name">简称</Label>
                <Input
                  id="school-short-name"
                  v-model="form.shortName"
                  data-testid="school-field-shortName"
                  placeholder="可选"
                />
              </div>
              <div class="space-y-1.5">
                <Label for="school-city">城市</Label>
                <Input
                  id="school-city"
                  v-model="form.city"
                  data-testid="school-field-city"
                  placeholder="例如：武汉市"
                />
              </div>
              <div class="space-y-1.5">
                <Label for="school-license">许可证号</Label>
                <Input
                  id="school-license"
                  v-model="form.licenseNo"
                  data-testid="school-field-licenseNo"
                  placeholder="驾培经营许可证编号"
                />
              </div>
            </div>
          </section>

          <section class="space-y-3 rounded-lg border border-border/80 bg-[var(--ws-surface-muted,#f8fafc)] p-4">
            <h3 class="text-xs font-semibold tracking-wide text-muted-foreground">联系与营业</h3>
            <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <div class="space-y-1.5">
                <Label for="school-contact-name">联系人</Label>
                <Input
                  id="school-contact-name"
                  v-model="form.contactName"
                  data-testid="school-field-contactName"
                  placeholder="负责人姓名"
                />
              </div>
              <div class="space-y-1.5">
                <Label for="school-contact-phone">联系电话</Label>
                <Input
                  id="school-contact-phone"
                  v-model="form.contactPhone"
                  data-testid="school-field-contactPhone"
                  placeholder="手机或座机号"
                />
              </div>
              <div class="space-y-1.5">
                <Label for="school-contact-email">联系邮箱</Label>
                <Input
                  id="school-contact-email"
                  v-model="form.contactEmail"
                  type="email"
                  data-testid="school-field-contactEmail"
                  placeholder="可选"
                />
              </div>
              <div class="space-y-1.5">
                <Label for="school-work-hours">工作时间</Label>
                <Input
                  id="school-work-hours"
                  v-model="form.workHours"
                  data-testid="school-field-workHours"
                  placeholder="例如：08:00-18:00"
                />
              </div>
              <div class="space-y-1.5 sm:col-span-2">
                <Label for="school-address">详细地址</Label>
                <Input
                  id="school-address"
                  v-model="form.address"
                  data-testid="school-field-address"
                  placeholder="训练场或总部地址"
                />
              </div>
            </div>
          </section>

          <section class="space-y-3 rounded-lg border border-border/80 bg-[var(--ws-surface-muted,#f8fafc)] p-4">
            <h3 class="text-xs font-semibold tracking-wide text-muted-foreground">收费标准</h3>
            <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <div class="space-y-1.5">
                <Label for="school-price-c1">C1 价格（元）</Label>
                <Input
                  id="school-price-c1"
                  type="number"
                  min="0"
                  step="100"
                  :model-value="form.priceC1 ?? ''"
                  data-testid="school-field-priceC1"
                  class="tabular-nums"
                  placeholder="例如：3800"
                  @update:model-value="form.priceC1 = parseOptionalNumber($event)"
                />
              </div>
              <div class="space-y-1.5">
                <Label for="school-price-c2">C2 价格（元）</Label>
                <Input
                  id="school-price-c2"
                  type="number"
                  min="0"
                  step="100"
                  :model-value="form.priceC2 ?? ''"
                  data-testid="school-field-priceC2"
                  class="tabular-nums"
                  placeholder="例如：4200"
                  @update:model-value="form.priceC2 = parseOptionalNumber($event)"
                />
              </div>
            </div>
          </section>

          <section v-if="!isEditing" class="space-y-3 rounded-lg border border-border/80 bg-[var(--ws-surface-muted,#f8fafc)] p-4">
            <h3 class="text-xs font-semibold tracking-wide text-muted-foreground">初始驾校管理员账号</h3>
            <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <div class="space-y-1.5">
                <Label for="school-username">登录名 <span class="text-destructive">*</span></Label>
                <Input
                  id="school-username"
                  v-model="form.username"
                  autocomplete="off"
                  data-testid="school-field-username"
                  placeholder="用于登录工作台"
                />
              </div>
              <div class="space-y-1.5">
                <Label for="school-password">登录密码 <span class="text-destructive">*</span></Label>
                <div class="relative">
                  <Input
                    id="school-password"
                    v-model="form.password"
                    :type="showPassword ? 'text' : 'password'"
                    autocomplete="new-password"
                    data-testid="school-field-password"
                    class="pr-9"
                    placeholder="请设置初始密码"
                  />
                  <button
                    type="button"
                    class="absolute inset-y-0 right-0 flex items-center px-2.5 text-muted-foreground hover:text-foreground cursor-pointer"
                    :aria-label="showPassword ? '隐藏密码' : '显示密码'"
                    @click="showPassword = !showPassword"
                  >
                    <EyeOff v-if="showPassword" class="size-4" aria-hidden="true" />
                    <Eye v-else class="size-4" aria-hidden="true" />
                  </button>
                </div>
              </div>
            </div>
          </section>

          <DialogFooter>
            <Button type="button" variant="outline" :disabled="submitting" @click="dlg = false">
              取消
            </Button>
            <Button type="submit" :disabled="submitting" data-testid="school-save-btn">
              <Loader2 v-if="submitting" class="size-4 animate-spin" aria-hidden="true" />
              <span>{{ submitting ? '保存中...' : '保存驾校' }}</span>
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>

    <!-- 驾校入驻审核弹窗 -->
    <Dialog v-model:open="auditDlg">
      <DialogContent class="max-w-[92vw] sm:max-w-lg">
        <DialogHeader>
          <DialogTitle>审核驾校入驻申请</DialogTitle>
          <DialogDescription>
            核对驾校资质编号后决定通过或驳回；通过后将自动激活管理员账号、上架公开榜并创建教练协同群。
          </DialogDescription>
        </DialogHeader>

        <div v-if="auditTarget" class="space-y-4">
          <div class="rounded-lg border border-border/80 bg-[var(--ws-surface-muted,#f8fafc)] p-3 text-xs space-y-1.5">
            <div class="flex justify-between gap-2">
              <span class="text-muted-foreground">驾校名称</span>
              <span class="font-medium text-foreground">{{ auditTarget.name }}</span>
            </div>
            <div class="flex justify-between gap-2">
              <span class="text-muted-foreground">经营许可证号</span>
              <span class="font-mono text-foreground">{{ auditTarget.licenseNo || '—' }}</span>
            </div>
            <div class="flex justify-between gap-2">
              <span class="text-muted-foreground">城市 / 电话</span>
              <span class="text-foreground">{{ [auditTarget.city, auditTarget.contactPhone].filter(Boolean).join(' · ') || '—' }}</span>
            </div>
            <div v-if="auditTarget.licenseAttachmentUrl" class="pt-2 border-t border-border/70 space-y-1.5">
              <div class="flex items-center justify-between gap-2">
                <span class="text-muted-foreground">资质证件附件</span>
                <button
                  type="button"
                  data-testid="school-audit-license-zoom"
                  class="text-[11px] font-medium text-primary hover:underline cursor-pointer"
                  @click="openLicensePreview(auditTarget.licenseAttachmentUrl)"
                >
                  查看大图
                </button>
              </div>
              <button
                type="button"
                class="block overflow-hidden rounded-lg border border-border bg-white cursor-zoom-in"
                @click="openLicensePreview(auditTarget.licenseAttachmentUrl)"
              >
                <img
                  :src="auditTarget.licenseAttachmentUrl"
                  alt="驾校资质证件"
                  data-testid="school-audit-license-thumb"
                  class="max-h-40 w-full object-contain"
                />
              </button>
            </div>
          </div>

          <div class="space-y-2">
            <Label>审核结论</Label>
            <div class="grid grid-cols-2 gap-2">
              <Button
                type="button"
                size="sm"
                :variant="auditForm.decision === 'APPROVE' ? 'default' : 'outline'"
                data-testid="school-audit-approve-option"
                @click="auditForm.decision = 'APPROVE'"
              >
                审核通过
              </Button>
              <Button
                type="button"
                size="sm"
                :variant="auditForm.decision === 'REJECT' ? 'destructive' : 'outline'"
                data-testid="school-audit-reject-option"
                @click="auditForm.decision = 'REJECT'"
              >
                驳回申请
              </Button>
            </div>
          </div>

          <div class="space-y-1.5">
            <Label for="school-audit-remark">
              审核备注{{ auditForm.decision === 'REJECT' ? '（驳回时建议填写具体原因）' : '（可选）' }}
            </Label>
            <Textarea
              id="school-audit-remark"
              v-model="auditForm.remark"
              data-testid="school-audit-remark"
              rows="3"
              maxlength="255"
              :placeholder="auditForm.decision === 'REJECT' ? '例如：经营许可证编号核验不通过，请补充完整后重新提交' : '可选，填写审核说明'"
            />
          </div>
        </div>

        <DialogFooter>
          <Button type="button" variant="outline" :disabled="auditSubmitting" @click="auditDlg = false">
            取消
          </Button>
          <Button
            type="button"
            :variant="auditForm.decision === 'REJECT' ? 'destructive' : 'default'"
            :disabled="auditSubmitting"
            data-testid="school-audit-submit-btn"
            @click="submitSchoolAudit"
          >
            <Loader2 v-if="auditSubmitting" class="size-4 animate-spin" aria-hidden="true" />
            <span>{{ auditSubmitting ? '提交中...' : (auditForm.decision === 'REJECT' ? '确认驳回' : '确认通过') }}</span>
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

    <Teleport v-if="licensePreviewUrl && canTeleport" to="body">
      <div
        data-ws-portal
        data-testid="school-license-lightbox"
        role="dialog"
        aria-modal="true"
        aria-label="驾校资质证件预览"
        class="fixed inset-0 z-[2700] flex items-center justify-center bg-slate-950/80 p-4"
        @click.self="closeLicensePreview"
      >
        <div class="relative max-w-[92vw] max-h-[88vh]">
          <img
            :src="licensePreviewUrl"
            alt="驾校资质证件大图"
            class="max-w-[90vw] max-h-[84vh] rounded-xl object-contain shadow-2xl bg-white"
          />
          <button
            type="button"
            aria-label="关闭预览"
            class="absolute -top-3 -right-3 size-8 rounded-full bg-slate-900/90 text-white text-sm font-bold shadow-lg hover:bg-slate-800 cursor-pointer"
            @click="closeLicensePreview"
          >
            ✕
          </button>
        </div>
      </div>
    </Teleport>
  </div>
</template>

<script setup>
import { computed, onActivated, onBeforeUnmount, onDeactivated, onMounted, reactive, ref } from 'vue'
import { Building2, CheckCircle2, Eye, EyeOff, Loader2, Plus, RefreshCw } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import { schoolAudit, schoolCreate, schoolsPage, schoolUpdate } from '@/api/biz'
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
  WsConfirmDialog,
  WsDataTable,
  WsErrorBanner,
  WsFilterBar,
  WsPageHeader,
  WsPagination,
  WsStatCard,
  WsStatusBadge,
} from '@/components/workspace'

defineOptions({ name: 'WsSchoolList' })

const AUDIT_STATUS_FILTERS = [
  { value: '', label: '全部', testId: 'school-audit-filter-ALL' },
  { value: 'PENDING_REVIEW', label: '待审核', testId: 'school-audit-filter-PENDING_REVIEW' },
  { value: 'APPROVED', label: '已通过', testId: 'school-audit-filter-APPROVED' },
  { value: 'REJECTED', label: '已驳回', testId: 'school-audit-filter-REJECTED' },
]

function createEmptyForm() {
  return {
    name: '',
    city: '',
    shortName: '',
    licenseNo: '',
    address: '',
    contactName: '',
    contactPhone: '',
    contactEmail: '',
    workHours: '',
    priceC1: undefined,
    priceC2: undefined,
    username: '',
    password: '',
  }
}

function parseOptionalNumber(val) {
  if (val === '' || val === null || val === undefined) return undefined
  const num = Number(val)
  return Number.isFinite(num) ? num : undefined
}

function isEnabledFlag(val) {
  if (typeof val === 'string') {
    const normalized = val.trim().toLowerCase()
    return Boolean(normalized) && normalized !== '0' && normalized !== 'false' && normalized !== 'no' && normalized !== 'disabled' && normalized !== 'inactive'
  }
  return Boolean(val)
}

function formatPrice(value) {
  if (value === null || value === undefined || value === '') return '—'
  const num = Number(value)
  if (!Number.isFinite(num)) return `¥${value}`
  return `¥${Number.isInteger(num) ? num : num.toFixed(2)}`
}

function normalizeAuditStatus(raw) {
  const value = String(raw || '').trim().toUpperCase()
  if (value === 'PENDING_REVIEW' || value === 'REJECTED' || value === 'APPROVED') return value
  return 'APPROVED'
}

function formatAuditStatus(raw) {
  const normalized = normalizeAuditStatus(raw)
  if (normalized === 'PENDING_REVIEW') return '待审核'
  if (normalized === 'REJECTED') return '已驳回'
  return '已通过'
}

function auditStatusBadgeClass(raw) {
  const normalized = normalizeAuditStatus(raw)
  if (normalized === 'PENDING_REVIEW') {
    return 'border-amber-200 bg-amber-50 text-amber-800 dark:border-amber-800 dark:bg-amber-950/70 dark:text-amber-200'
  }
  if (normalized === 'REJECTED') {
    return 'border-red-200 bg-red-50 text-red-700 dark:border-red-800 dark:bg-red-950/70 dark:text-red-200'
  }
  return 'border-emerald-200 bg-emerald-50 text-emerald-800 dark:border-emerald-800 dark:bg-emerald-950/70 dark:text-emerald-200'
}

function canAuditSchool(row) {
  const status = String(row?.auditStatus || '').trim().toUpperCase()
  return status === 'PENDING_REVIEW' || status === 'REJECTED'
}

const loading = ref(false)
const refreshing = ref(false)
const loadError = ref('')
const submitting = ref(false)
const showPassword = ref(false)
const query = reactive({ current: 1, size: 10, auditStatus: '' })
const table = reactive({ records: [], total: 0 })
const dlg = ref(false)
const editingId = ref(null)
const form = reactive(createEmptyForm())
const statusConfirmOpen = ref(false)
const statusConfirmTarget = ref(null)
const statusUpdatingId = ref(null)

const auditDlg = ref(false)
const auditTarget = ref(null)
const auditSubmitting = ref(false)
const auditForm = reactive({ decision: 'APPROVE', remark: '' })
const licensePreviewUrl = ref('')
const canTeleport = typeof document !== 'undefined' && !!document.body

function handleLicensePreviewKeydown(event) {
  if (licensePreviewUrl.value && event.key === 'Escape') {
    event.preventDefault()
    closeLicensePreview()
  }
}

function openLicensePreview(url) {
  if (!url) return
  licensePreviewUrl.value = url
  if (typeof window !== 'undefined') {
    window.addEventListener('keydown', handleLicensePreviewKeydown)
  }
}

function closeLicensePreview() {
  licensePreviewUrl.value = ''
  if (typeof window !== 'undefined') {
    window.removeEventListener('keydown', handleLicensePreviewKeydown)
  }
}

let latestLoadId = 0
let pendingForegroundLoads = 0
let pendingBackgroundLoads = 0
let hasLoadedOnce = false
let disposed = false

const isEditing = computed(() => editingId.value !== null)
const activeSchoolCount = computed(() =>
  table.records.filter((row) => isEnabledFlag(row?.status)).length,
)
const statusConfirmTitle = computed(() => {
  const target = statusConfirmTarget.value
  if (!target) return '确认操作'
  return isEnabledFlag(target.status) ? '确认停用驾校' : '确认启用驾校'
})
const statusConfirmDescription = computed(() => {
  const target = statusConfirmTarget.value
  if (!target) return ''
  return isEnabledFlag(target.status)
    ? `停用「${target.name || `#${target.id}`}」后，该驾校将从门户榜单与报名列表中隐藏，是否继续？`
    : `启用「${target.name || `#${target.id}`}」后，该驾校将恢复展示在门户列表与榜单中，是否继续？`
})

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
    if (query.auditStatus) {
      params.auditStatus = query.auditStatus
    }
    const res = await schoolsPage(params)
    if (!disposed && loadId === latestLoadId) {
      table.records = Array.isArray(res?.records) ? res.records : []
      table.total = Number(res?.total || 0)
      hasLoadedOnce = true
      loadError.value = ''
    }
  } catch (e) {
    if (!disposed && loadId === latestLoadId && !background) {
      loadError.value = e?.message || '驾校列表加载失败，请重试'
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

function selectAuditStatus(status) {
  query.auditStatus = status
  query.current = 1
  void load()
}

function handleRefresh() {
  if (hasLoadedOnce && !loadError.value) {
    void load({ background: true })
    return
  }
  void load()
}

function openAdd() {
  editingId.value = null
  Object.assign(form, createEmptyForm())
  showPassword.value = false
  dlg.value = true
}

function openEdit(row) {
  editingId.value = row?.id ?? null
  Object.assign(form, createEmptyForm(), {
    name: row?.name ?? '',
    city: row?.city ?? '',
    shortName: row?.shortName ?? '',
    licenseNo: row?.licenseNo ?? '',
    address: row?.address ?? '',
    contactName: row?.contactName ?? '',
    contactPhone: row?.contactPhone ?? '',
    contactEmail: row?.contactEmail ?? '',
    workHours: row?.workHours ?? '',
    priceC1: parseOptionalNumber(row?.priceC1),
    priceC2: parseOptionalNumber(row?.priceC2),
  })
  showPassword.value = false
  dlg.value = true
}

function openAuditDialog(row) {
  if (!row) return
  auditTarget.value = row
  auditForm.decision = 'APPROVE'
  auditForm.remark = row.auditRemark || ''
  auditDlg.value = true
}

async function submitSchoolAudit() {
  const target = auditTarget.value
  if (!target || auditSubmitting.value) return
  const remark = String(auditForm.remark || '').trim()
  if (auditForm.decision === 'REJECT' && !remark) {
    ElMessage.warning('请填写驳回原因')
    return
  }
  auditSubmitting.value = true
  try {
    await schoolAudit(target.id, {
      decision: auditForm.decision,
      remark: remark || undefined,
    })
    if (disposed) return
    ElMessage.success(auditForm.decision === 'APPROVE' ? '已审核通过并启用驾校' : '已驳回入驻申请')
    auditDlg.value = false
    auditTarget.value = null
    await load()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '审核提交失败')
    }
  } finally {
    auditSubmitting.value = false
  }
}

function openToggleStatus(row) {
  if (!row || statusUpdatingId.value !== null) return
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
    await schoolUpdate(target.id, { status: nextStatus })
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

async function save() {
  if (submitting.value) return
  if (!String(form.name || '').trim()) {
    ElMessage.warning('请填写驾校名称')
    return
  }
  if (!isEditing.value) {
    if (!String(form.username || '').trim()) {
      ElMessage.warning('请填写登录名')
      return
    }
    if (!String(form.password || '').trim()) {
      ElMessage.warning('请填写登录密码')
      return
    }
  }
  submitting.value = true
  try {
    if (isEditing.value) {
      await schoolUpdate(editingId.value, {
        name: form.name,
        city: form.city,
        shortName: form.shortName,
        licenseNo: form.licenseNo,
        address: form.address,
        contactName: form.contactName,
        contactPhone: form.contactPhone,
        contactEmail: form.contactEmail,
        workHours: form.workHours,
        priceC1: parseOptionalNumber(form.priceC1),
        priceC2: parseOptionalNumber(form.priceC2),
      })
      if (disposed) return
      ElMessage.success('已保存')
    } else {
      await schoolCreate({
        ...form,
        priceC1: parseOptionalNumber(form.priceC1),
        priceC2: parseOptionalNumber(form.priceC2),
      })
      if (disposed) return
      ElMessage.success('已创建')
    }
    dlg.value = false
    await load()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || (isEditing.value ? '保存失败' : '创建失败'))
    }
  } finally {
    submitting.value = false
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
  dlg.value = false
  auditDlg.value = false
  statusConfirmOpen.value = false
  closeLicensePreview()
})

onBeforeUnmount(() => {
  disposed = true
  latestLoadId += 1
  closeLicensePreview()
})

defineExpose({
  openAdd,
  openEdit,
  openAuditDialog,
  submitSchoolAudit,
  selectAuditStatus,
  openToggleStatus,
  confirmToggleStatus,
  save,
  dlg,
  auditDlg,
  auditForm,
  editingId,
  statusConfirmOpen,
  form,
  submitting,
  table,
  loading,
  loadError,
  query,
  load,
})
</script>

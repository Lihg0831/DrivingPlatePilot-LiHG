<template>
  <Dialog :open="open" @update:open="handleOpenChange">
    <DialogContent
      class="max-w-[95vw] sm:max-w-3xl max-h-[92vh] overflow-y-auto p-5 sm:p-6"
      data-testid="package-checkout-dialog"
    >
      <DialogHeader>
        <DialogTitle class="text-base sm:text-lg font-semibold">
          {{ createdOrder ? '学费订单已生成 · 电子协议已签署' : '选班报名与在线签约下单' }}
        </DialogTitle>
        <DialogDescription class="text-xs">
          {{
            createdOrder
              ? '完成首期或全款支付后，系统将自动完成学籍建档并同步练车群组；您也可随时在「班型与学费」中心继续付款或查看协议。'
              : '选择驾校班型、核对分期明细与电子培训协议快照后提交下单；支持支付宝电脑/手机收银台及本地沙箱模拟支付。'
          }}
        </DialogDescription>
      </DialogHeader>

      <!-- Step 2: Order Created & Ready to Pay -->
      <div v-if="createdOrder" class="space-y-4" data-testid="checkout-created-summary">
        <div class="rounded-xl border border-emerald-200 bg-emerald-50/70 p-4 text-xs text-emerald-900 dark:border-emerald-800 dark:bg-emerald-950/40 dark:text-emerald-200 space-y-1.5">
          <div class="flex flex-wrap items-center justify-between gap-2">
            <span class="font-semibold text-sm">订单号：{{ createdOrder.orderNo }}</span>
            <Badge variant="outline" class="border-emerald-300 bg-white/80 text-emerald-800">
              {{ createdOrder.paymentMode === 'INSTALLMENT' ? '分期付款' : '全款支付' }}
            </Badge>
          </div>
          <p>
            班型：<strong>{{ createdOrder.packageName }}</strong>（{{ createdOrder.licenseType }}） ·
            所属驾校：<strong>{{ createdOrder.schoolName || `驾校 #${createdOrder.schoolId}` }}</strong>
          </p>
          <p>
            订单总额：<strong class="text-sm tabular-nums">¥{{ formatMoney(createdOrder.totalAmount) }}</strong>
            <span v-if="createdOrder.agreementNo" class="ml-2 text-emerald-800/80">
              · 电子协议：{{ createdOrder.agreementNo }}
            </span>
          </p>
        </div>

        <div v-if="Array.isArray(createdOrder.bills) && createdOrder.bills.length" class="space-y-2">
          <h4 class="text-xs font-semibold text-foreground">账单期次明细</h4>
          <div class="divide-y divide-border rounded-lg border border-border bg-card">
            <div
              v-for="bill in createdOrder.bills"
              :key="bill.id"
              class="flex flex-wrap items-center justify-between gap-2 px-3 py-2 text-xs"
            >
              <div>
                <span class="font-medium text-foreground">第 {{ bill.phaseNo }} 期 · {{ bill.phaseTitle }}</span>
                <span v-if="bill.dueDate" class="ml-2 text-muted-foreground">建议缴费日：{{ bill.dueDate }}</span>
              </div>
              <span class="font-semibold tabular-nums text-foreground">¥{{ formatMoney(bill.amount) }}</span>
            </div>
          </div>
        </div>

        <div class="flex flex-wrap items-center gap-3 rounded-lg border border-border bg-muted/30 px-3 py-2.5 text-xs">
          <span class="font-medium text-foreground">支付终端：</span>
          <label class="inline-flex items-center gap-1.5 cursor-pointer">
            <input v-model="payChannel" type="radio" value="PC_PAGE" class="accent-blue-600" />
            <span>支付宝电脑网页（PC）</span>
          </label>
          <label class="inline-flex items-center gap-1.5 cursor-pointer">
            <input v-model="payChannel" type="radio" value="WAP_H5" class="accent-blue-600" />
            <span>支付宝手机网页（H5）</span>
          </label>
        </div>

        <div class="flex flex-wrap items-center justify-end gap-2 pt-1">
          <Button
            v-if="createdOrder.agreement || createdOrder.agreementId"
            type="button"
            variant="outline"
            size="sm"
            data-testid="checkout-view-agreement-btn"
            @click="previewAgreementOpen = true"
          >
            <FileText class="size-3.5" aria-hidden="true" />
            <span>查看电子协议</span>
          </Button>

          <Button
            type="button"
            variant="outline"
            size="sm"
            data-testid="checkout-go-billing-btn"
            @click="goToBillingCenter"
          >
            <span>前往班型与学费中心</span>
          </Button>

          <Button
            v-if="firstPayableBill"
            type="button"
            size="sm"
            :disabled="paying"
            data-testid="checkout-pay-now-btn"
            @click="payFirstBill"
          >
            <Loader2 v-if="paying" class="size-3.5 animate-spin" aria-hidden="true" />
            <CreditCard v-else class="size-3.5" aria-hidden="true" />
            <span>{{ paying ? '跳转收银台...' : `立即支付 ¥${formatMoney(firstPayableBill.amount)}` }}</span>
          </Button>
        </div>
      </div>

      <!-- Step 1: Select Package & Fill Order -->
      <div v-else class="space-y-4">
        <div class="flex flex-wrap items-center gap-2">
          <select
            v-model="filterSchoolId"
            data-testid="checkout-school-filter"
            aria-label="按驾校筛选班型"
            class="h-8 rounded-md border border-input bg-background px-2.5 text-xs focus-visible:outline-none focus-visible:ring-1 focus-visible:ring-ring"
            @change="loadPackages"
          >
            <option value="">全部已入驻驾校</option>
            <option v-for="s in schoolOptions" :key="s.id" :value="String(s.id)">
              {{ s.shortName || s.name }}
            </option>
          </select>

          <div role="group" aria-label="按驾照类型筛选" class="flex items-center gap-1">
            <Button
              v-for="lt in ['', 'C1', 'C2']"
              :key="lt || 'ALL'"
              type="button"
              size="sm"
              class="h-8 px-2.5 text-xs"
              :variant="filterLicenseType === lt ? 'default' : 'outline'"
              @click="filterLicenseType = lt; loadPackages()"
            >
              {{ lt || '全部车型' }}
            </Button>
          </div>
        </div>

        <div v-if="loading" class="grid grid-cols-1 sm:grid-cols-2 gap-3" aria-busy="true">
          <Skeleton v-for="idx in 2" :key="idx" class="h-28 w-full rounded-xl" />
        </div>

        <WsErrorBanner
          v-else-if="loadError"
          :message="loadError"
          :loading="loading"
          test-id="checkout-packages-error"
          @retry="loadPackages"
        />

        <div
          v-else-if="packages.length === 0"
          data-testid="checkout-packages-empty"
          class="rounded-xl border border-dashed border-border bg-muted/20 px-4 py-6 text-center text-xs text-muted-foreground"
        >
          当前筛选条件下暂无在售班型套餐，请联系驾校发布班型或切换其他驾校查看。
        </div>

        <div v-else class="grid grid-cols-1 sm:grid-cols-2 gap-3" data-testid="checkout-package-list">
          <button
            v-for="pkg in packages"
            :key="pkg.id"
            type="button"
            :data-testid="`checkout-pkg-card-${pkg.id}`"
            class="rounded-xl border p-3.5 text-left transition-all cursor-pointer outline-none focus-visible:ring-2 focus-visible:ring-ring"
            :class="selectedPackage?.id === pkg.id
              ? 'border-blue-600 bg-blue-50/70 shadow-xs dark:border-blue-500 dark:bg-blue-950/35'
              : 'border-border bg-card hover:border-blue-300'"
            @click="selectPackage(pkg)"
          >
            <div class="flex items-start justify-between gap-2">
              <div class="min-w-0">
                <div class="flex items-center gap-1.5 flex-wrap">
                  <span class="font-semibold text-sm text-foreground">{{ pkg.name }}</span>
                  <Badge variant="secondary" class="text-[10px] px-1.5 py-0">{{ pkg.licenseType || 'C1' }}</Badge>
                  <Badge variant="outline" class="text-[10px] px-1.5 py-0">{{ modeLabel(pkg.trainingMode) }}</Badge>
                </div>
                <p class="mt-0.5 text-[11px] text-muted-foreground truncate">
                  {{ pkg.schoolShortName || pkg.schoolName || `驾校 #${pkg.schoolId}` }}
                  <span v-if="pkg.includedHours"> · 含 {{ pkg.includedHours }} 学时</span>
                </p>
              </div>
              <div class="text-right shrink-0">
                <div class="text-base font-bold tabular-nums text-blue-600 dark:text-blue-400">
                  ¥{{ formatMoney(pkg.price) }}
                </div>
                <div
                  v-if="pkg.originalPrice && Number(pkg.originalPrice) > Number(pkg.price)"
                  class="text-[11px] line-through tabular-nums text-muted-foreground"
                >
                  ¥{{ formatMoney(pkg.originalPrice) }}
                </div>
              </div>
            </div>
            <p v-if="pkg.description" class="mt-1.5 line-clamp-2 text-[11.5px] text-muted-foreground">
              {{ pkg.description }}
            </p>
            <div class="mt-2 flex flex-wrap items-center gap-1">
              <span
                v-if="pkg.allowInstallment === 1"
                class="rounded bg-amber-100/80 px-1.5 py-0.5 text-[10px] font-medium text-amber-800 dark:bg-amber-950/60 dark:text-amber-300"
              >
                支持分期（{{ (pkg.installmentPlan || []).length || 2 }} 期）
              </span>
              <span
                v-for="(feat, fIdx) in (pkg.features || []).slice(0, 3)"
                :key="fIdx"
                class="rounded bg-muted px-1.5 py-0.5 text-[10px] text-muted-foreground"
              >
                {{ feat }}
              </span>
            </div>
          </button>
        </div>

        <!-- Selected Package Checkout Form -->
        <div v-if="selectedPackage" class="space-y-3 border-t border-border pt-3">
          <div class="grid grid-cols-1 sm:grid-cols-2 gap-3 text-xs">
            <div class="space-y-1">
              <Label for="checkout-payment-mode" class="text-xs">付款方式</Label>
              <select
                id="checkout-payment-mode"
                v-model="form.paymentMode"
                data-testid="checkout-payment-mode"
                class="flex h-9 w-full rounded-md border border-input bg-background px-2.5 text-xs focus-visible:outline-none focus-visible:ring-1 focus-visible:ring-ring"
              >
                <option value="FULL">全款一次性支付（¥{{ formatMoney(selectedPackage.price) }}）</option>
                <option
                  v-if="selectedPackage.allowInstallment === 1 && installmentPreview.length >= 2"
                  value="INSTALLMENT"
                >
                  分期付款（{{ installmentPreview.length }} 期）
                </option>
              </select>
            </div>

            <div class="space-y-1">
              <Label for="checkout-coach" class="text-xs">意向教练（选填）</Label>
              <select
                id="checkout-coach"
                v-model="form.coachId"
                data-testid="checkout-coach-select"
                :disabled="coachesLoading"
                class="flex h-9 w-full rounded-md border border-input bg-background px-2.5 text-xs focus-visible:outline-none focus-visible:ring-1 focus-visible:ring-ring"
              >
                <option value="">{{ coachesLoading ? '加载教练中...' : '由驾校统筹分配（默认）' }}</option>
                <option
                  v-for="c in coaches"
                  :key="c.coachId || c.id"
                  :value="String(c.coachId || c.id)"
                >
                  {{ c.coachName || c.nickname || c.name }}
                </option>
              </select>
            </div>
          </div>

          <div
            v-if="form.paymentMode === 'INSTALLMENT' && installmentPreview.length >= 2"
            data-testid="checkout-installment-preview"
            class="rounded-lg border border-amber-200 bg-amber-50/70 px-3 py-2 text-xs text-amber-900 dark:border-amber-800 dark:bg-amber-950/35 dark:text-amber-200"
          >
            <div class="font-semibold mb-1">分期账单拆期预览：</div>
            <div class="flex flex-wrap gap-3">
              <span v-for="phase in installmentPreview" :key="phase.phaseNo" class="tabular-nums">
                第 {{ phase.phaseNo }} 期「{{ phase.title }}」：<strong>¥{{ formatMoney(phase.amount) }}</strong>
              </span>
            </div>
          </div>

          <div class="grid grid-cols-1 sm:grid-cols-2 gap-3 text-xs">
            <div class="space-y-1">
              <Label for="checkout-name" class="text-xs">学员姓名 *</Label>
              <Input
                id="checkout-name"
                v-model="form.applicantName"
                data-testid="checkout-applicant-name"
                placeholder="请输入真实姓名（用于电子协议与建档）"
                class="h-9 text-xs"
              />
            </div>

            <div class="space-y-1">
              <Label for="checkout-phone" class="text-xs">联系电话 *</Label>
              <Input
                id="checkout-phone"
                v-model="form.phone"
                data-testid="checkout-phone"
                placeholder="11 位手机号"
                class="h-9 text-xs"
              />
            </div>

            <div class="space-y-1">
              <Label for="checkout-email" class="text-xs">电子邮箱（选填）</Label>
              <Input
                id="checkout-email"
                v-model="form.email"
                data-testid="checkout-email"
                placeholder="name@example.com"
                class="h-9 text-xs"
              />
            </div>

            <div class="space-y-1">
              <Label for="checkout-idcard" class="text-xs">身份证号（选填，仅脱敏留存协议）</Label>
              <Input
                id="checkout-idcard"
                v-model="form.idCardNo"
                data-testid="checkout-idcard"
                placeholder="用于电子协议脱敏展示，不会明文留存"
                class="h-9 text-xs"
              />
            </div>
          </div>

          <label
            v-if="selectedPackage.insuranceOptional !== 0"
            class="flex items-start gap-2 rounded-lg border border-blue-200/80 bg-blue-50/40 px-3 py-2 text-xs cursor-pointer dark:border-blue-900/60 dark:bg-blue-950/25"
          >
            <input
              v-model="form.insuranceSelected"
              type="checkbox"
              data-testid="checkout-insurance-checkbox"
              class="mt-0.5 size-4 accent-blue-600"
            />
            <span class="leading-relaxed text-foreground">
              自愿加购「不过包赔」考试险（+¥{{ formatMoney(insurancePremiumYuan) }}，挂科最高赔付 ¥{{ formatMoney(insuranceCoverageYuan) }}；首期账单一并收取，绝不默认勾选）
            </span>
          </label>

          <label class="flex items-start gap-2 rounded-lg border border-border bg-muted/25 px-3 py-2 text-xs cursor-pointer">
            <input
              v-model="form.agreedToTerms"
              type="checkbox"
              data-testid="checkout-agree-checkbox"
              class="mt-0.5 size-4 accent-blue-600"
            />
            <span class="leading-relaxed text-foreground">
              我已阅读并同意签署《机动车驾驶培训电子服务协议》，确认报名信息真实有效，知晓支付成功后自动完成学籍建档并按协议条款保障退费权益。
            </span>
          </label>

          <p v-if="formError" role="alert" class="text-xs font-medium text-destructive" data-testid="checkout-form-error">
            {{ formError }}
          </p>

          <DialogFooter class="gap-2 pt-1">
            <Button type="button" variant="outline" size="sm" @click="handleOpenChange(false)">
              取消
            </Button>
            <Button
              type="button"
              size="sm"
              :disabled="submitting"
              data-testid="checkout-submit-btn"
              @click="submitOrder"
            >
              <Loader2 v-if="submitting" class="size-3.5 animate-spin" aria-hidden="true" />
              <span>{{ submitting ? '生成订单与协议中...' : `确认下单（¥${formatMoney(checkoutTotalAmount)}）` }}</span>
            </Button>
          </DialogFooter>
        </div>
      </div>
    </DialogContent>
  </Dialog>

  <AgreementPreviewDialog
    v-if="createdOrder"
    v-model:open="previewAgreementOpen"
    :agreement="createdOrder.agreement"
    :agreement-id="createdOrder.agreementId"
  />
</template>

<script setup>
import { computed, reactive, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { CreditCard, FileText, Loader2 } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import { coachesPublicBySchool } from '@/api/biz'
import { createTuitionOrder, fetchPublicPackages, launchBillPayment } from '@/api/billing'
import { isHandledApiError } from '@/api/request'
import AgreementPreviewDialog from '@/components/billing/AgreementPreviewDialog.vue'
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
import { Skeleton } from '@/components/ui/skeleton'
import { WsErrorBanner } from '@/components/workspace'
import { useUserStore } from '@/stores/user'

const props = defineProps({
  open: { type: Boolean, default: false },
  schoolId: { type: [Number, String], default: null },
  schools: { type: Array, default: () => [] },
})

const emit = defineEmits(['update:open', 'order-created'])

const router = useRouter()
const userStore = useUserStore()

const loading = ref(false)
const loadError = ref('')
const packages = ref([])
const selectedPackage = ref(null)
const filterSchoolId = ref('')
const filterLicenseType = ref('')
const coaches = ref([])
const coachesLoading = ref(false)
const submitting = ref(false)
const paying = ref(false)
const formError = ref('')
const createdOrder = ref(null)
const payChannel = ref('PC_PAGE')
const previewAgreementOpen = ref(false)

const form = reactive({
  paymentMode: 'FULL',
  coachId: '',
  applicantName: '',
  phone: '',
  email: '',
  idCardNo: '',
  agreedToTerms: false,
  insuranceSelected: false,
  remark: '',
})

const schoolOptions = computed(() => {
  if (Array.isArray(props.schools) && props.schools.length) {
    return props.schools
  }
  const map = new Map()
  for (const pkg of packages.value) {
    if (pkg?.schoolId && !map.has(pkg.schoolId)) {
      map.set(pkg.schoolId, {
        id: pkg.schoolId,
        name: pkg.schoolName || `驾校 #${pkg.schoolId}`,
        shortName: pkg.schoolShortName || pkg.schoolName,
      })
    }
  }
  return Array.from(map.values())
})

const insurancePremiumYuan = computed(() => {
  const pkg = selectedPackage.value
  if (!pkg || pkg.insuranceOptional === 0) return 0
  const cents = pkg.insurancePremiumCents != null ? Number(pkg.insurancePremiumCents) : 9900
  return Number.isFinite(cents) && cents > 0 ? cents / 100 : 0
})

const insuranceCoverageYuan = computed(() => {
  const pkg = selectedPackage.value
  if (!pkg) return 500
  const cents = pkg.insuranceCoverageCents != null ? Number(pkg.insuranceCoverageCents) : 50000
  return Number.isFinite(cents) && cents > 0 ? cents / 100 : 500
})

const checkoutTotalAmount = computed(() => {
  const base = Number(selectedPackage.value?.price || 0)
  const ins = form.insuranceSelected ? insurancePremiumYuan.value : 0
  return base + ins
})

const installmentPreview = computed(() => {
  const pkg = selectedPackage.value
  if (!pkg || pkg.allowInstallment !== 1 || !Array.isArray(pkg.installmentPlan) || pkg.installmentPlan.length < 2) {
    return []
  }
  const totalCents = Math.round(Number(pkg.price || 0) * 100)
  const insCents = form.insuranceSelected ? Math.round(insurancePremiumYuan.value * 100) : 0
  let sumCents = 0
  return pkg.installmentPlan.map((phase, idx) => {
    const isLast = idx === pkg.installmentPlan.length - 1
    let cents = isLast
      ? Math.max(0, totalCents - sumCents)
      : Math.floor((totalCents * Math.round(Number(phase.ratio || 0) * 10000)) / 10000)
    if (!isLast) sumCents += cents
    if (idx === 0 && insCents > 0) cents += insCents
    return {
      phaseNo: phase.phaseNo || idx + 1,
      title: phase.title || `第${idx + 1}期`,
      amount: (cents / 100).toFixed(2),
    }
  })
})

const firstPayableBill = computed(() => {
  const bills = createdOrder.value?.bills
  if (!Array.isArray(bills) || !bills.length) return null
  return bills.find((b) => b.status === 'UNPAID' || b.status === 'PAYING') || bills[0]
})

function formatMoney(val) {
  const num = Number(val ?? 0)
  return Number.isFinite(num) ? num.toFixed(2) : '0.00'
}

function modeLabel(mode) {
  const labels = { STANDARD: '标准班', VIP: 'VIP 尊享', EXPRESS: '速成班', NIGHT: '夜训班' }
  return labels[String(mode || '').toUpperCase()] || mode || '标准班'
}

function handleOpenChange(val) {
  emit('update:open', Boolean(val))
}

function prefillFromUser() {
  if (!form.applicantName && userStore.user) {
    form.applicantName = userStore.user.nickname || userStore.user.username || ''
  }
  if (!form.phone && userStore.user?.phone) {
    form.phone = userStore.user.phone
  }
  if (!form.email && userStore.user?.email) {
    form.email = userStore.user.email
  }
}

async function selectPackage(pkg) {
  selectedPackage.value = pkg
  form.paymentMode = 'FULL'
  form.coachId = ''
  form.insuranceSelected = false
  formError.value = ''
  if (!pkg?.schoolId) {
    coaches.value = []
    return
  }
  coachesLoading.value = true
  try {
    const list = await coachesPublicBySchool(pkg.schoolId)
    coaches.value = Array.isArray(list) ? list : []
  } catch {
    coaches.value = []
  } finally {
    coachesLoading.value = false
  }
}

async function loadPackages() {
  loading.value = true
  loadError.value = ''
  try {
    const params = {}
    const sid = Number(filterSchoolId.value)
    if (Number.isFinite(sid) && sid > 0) params.schoolId = sid
    if (filterLicenseType.value) params.licenseType = filterLicenseType.value
    const list = await fetchPublicPackages(params)
    packages.value = Array.isArray(list) ? list : []
    if (packages.value.length > 0) {
      const stillExists = packages.value.find((p) => p.id === selectedPackage.value?.id)
      await selectPackage(stillExists || packages.value[0])
    } else {
      selectedPackage.value = null
      coaches.value = []
    }
  } catch (err) {
    loadError.value = err?.message || '班型套餐加载失败，请重试'
    packages.value = []
  } finally {
    loading.value = false
  }
}

watch(
  () => props.open,
  (isOpen) => {
    if (!isOpen) return
    createdOrder.value = null
    formError.value = ''
    form.agreedToTerms = false
    form.insuranceSelected = false
    const sid = Number(props.schoolId)
    filterSchoolId.value = Number.isFinite(sid) && sid > 0 ? String(sid) : ''
    prefillFromUser()
    void loadPackages()
  },
)

async function submitOrder() {
  if (submitting.value || !selectedPackage.value) return
  formError.value = ''
  const name = form.applicantName.trim()
  const phone = form.phone.trim()
  if (!name) {
    formError.value = '请填写学员姓名'
    return
  }
  if (!/^1\d{10}$/.test(phone)) {
    formError.value = '请填写正确的 11 位手机号'
    return
  }
  if (!form.agreedToTerms) {
    formError.value = '请先阅读并勾选同意电子培训协议'
    return
  }

  submitting.value = true
  try {
    const order = await createTuitionOrder({
      packageId: selectedPackage.value.id,
      coachId: form.coachId ? Number(form.coachId) : null,
      applicantName: name,
      phone,
      email: form.email.trim() || null,
      idCardNo: form.idCardNo.trim() || null,
      paymentMode: form.paymentMode,
      agreedToTerms: true,
      insuranceSelected: Boolean(form.insuranceSelected),
      remark: form.remark.trim() || null,
    })
    createdOrder.value = order
    emit('order-created', order)
    ElMessage.success('订单已生成并完成电子协议签署')
  } catch (err) {
    formError.value = err?.message || '下单失败，请稍后重试'
    if (!isHandledApiError(err)) {
      ElMessage.error(formError.value)
    }
  } finally {
    submitting.value = false
  }
}

function submitPaymentFormHtml(html) {
  const parser = new DOMParser()
  const doc = parser.parseFromString(String(html || ''), 'text/html')
  const parsedForm = doc.querySelector('form')
  if (!parsedForm) return false
  const clone = document.importNode(parsedForm, true)
  clone.style.display = 'none'
  document.body.appendChild(clone)
  clone.submit()
  return true
}

async function payFirstBill() {
  const bill = firstPayableBill.value
  if (!bill?.id || paying.value) return
  paying.value = true
  try {
    const launch = await launchBillPayment(bill.id, {
      channel: payChannel.value,
      returnUrl: `/app/billing?billId=${bill.id}`,
    })
    const actionType = launch?.payActionType || launch?.launchType
    const targetUrl = launch?.payUrl || launch?.redirectUrl
    const html = launch?.formHtml
    if ((actionType === 'MOCK_CASHIER' || actionType === 'REDIRECT_URL') && targetUrl) {
      handleOpenChange(false)
      if (targetUrl.startsWith('/')) {
        await router.push(targetUrl)
      } else {
        window.location.assign(targetUrl)
      }
      return
    }
    if ((actionType === 'HTML_FORM' || actionType === 'FORM_HTML') && html) {
      if (submitPaymentFormHtml(html)) {
        return
      }
    }
    ElMessage.info('支付单已创建，请前往班型与学费中心查看状态')
    await goToBillingCenter()
  } catch (err) {
    if (!isHandledApiError(err)) {
      ElMessage.error(err?.message || '发起支付失败，请前往账单中心重试')
    }
  } finally {
    paying.value = false
  }
}

async function goToBillingCenter() {
  handleOpenChange(false)
  await router.push('/app/billing')
}
</script>

export const ORDER_STATUS_FILTERS = [
  { value: '', label: '全部' },
  { value: 'PENDING_PAY', label: '待支付' },
  { value: 'PARTIAL_PAID', label: '分期中' },
  { value: 'PAID', label: '已付清' },
  { value: 'REFUNDING', label: '退款中' },
  { value: 'REFUNDED', label: '已退款' },
  { value: 'CANCELLED', label: '已取消' },
]

export const REFUND_STATUS_FILTERS = [
  { value: '', label: '全部' },
  { value: 'PENDING', label: '待审核' },
  { value: 'REFUNDED', label: '已退款' },
  { value: 'FAILED', label: '退款失败' },
  { value: 'REJECTED', label: '已驳回' },
]

export function formatMoney(val) {
  const num = Number(val ?? 0)
  return Number.isFinite(num) ? num.toFixed(2) : '0.00'
}

export function trainingModeLabel(mode) {
  return ({ STANDARD: '标准班', VIP: 'VIP 班', EXPRESS: '速成班', NIGHT: '夜训班' })[mode] || mode || '标准班'
}

export function formatOrderStatus(status) {
  return ({
    PENDING_PAY: '待支付',
    PARTIAL_PAID: '分期支付中',
    PAID: '已付清',
    PARTIAL_REFUNDED: '部分退款',
    REFUNDING: '退款处理中',
    REFUNDED: '已全额退款',
    CANCELLED: '已取消',
    CLOSED: '已关闭',
  })[status] || status || '—'
}

export function orderStatusBadgeClass(status) {
  if (status === 'PAID') {
    return 'border-emerald-200 bg-emerald-50 text-emerald-800 dark:border-emerald-800 dark:bg-emerald-950/60 dark:text-emerald-200'
  }
  if (status === 'PARTIAL_PAID' || status === 'PENDING_PAY') {
    return 'border-blue-200 bg-blue-50 text-blue-700 dark:border-blue-800 dark:bg-blue-950/60 dark:text-blue-200'
  }
  if (status === 'REFUNDING' || status === 'PARTIAL_REFUNDED') {
    return 'border-amber-200 bg-amber-50 text-amber-800'
  }
  return 'border-zinc-200 bg-zinc-100 text-zinc-700'
}

export function formatBillStatus(status) {
  return ({
    UNPAID: '待支付',
    PAYING: '支付中',
    PAID: '已支付',
    PARTIAL_REFUNDED: '部分退款',
    REFUNDED: '已退款',
    CLOSED: '已关闭',
  })[status] || status || '—'
}

export function billStatusBadgeClass(status) {
  if (status === 'PAID') return 'border-emerald-200 bg-emerald-50 text-emerald-800'
  if (status === 'UNPAID' || status === 'PAYING') return 'border-amber-200 bg-amber-50 text-amber-800'
  return 'border-zinc-200 bg-zinc-100 text-zinc-600'
}

export function formatRefundStatus(status) {
  return ({
    PENDING: '待审核',
    APPROVED: '已同意',
    REFUNDING: '退款中',
    REFUNDED: '已退款',
    REJECTED: '已驳回',
    FAILED: '退款失败',
    CANCELLED: '已撤销',
  })[status] || status || '—'
}

export function refundStatusBadgeClass(status) {
  if (status === 'REFUNDED') return 'border-emerald-200 bg-emerald-50 text-emerald-800'
  if (status === 'PENDING' || status === 'REFUNDING') return 'border-amber-200 bg-amber-50 text-amber-800'
  if (status === 'FAILED' || status === 'REJECTED') return 'border-red-200 bg-red-50 text-red-700'
  return 'border-zinc-200 bg-zinc-100 text-zinc-600'
}

export function canPayBill(order, bill) {
  if (!order || !bill) return false
  if (order.status !== 'PENDING_PAY' && order.status !== 'PARTIAL_PAID') return false
  if (bill.status !== 'UNPAID' && bill.status !== 'PAYING') return false
  const phase = Number(bill.phaseNo || 1)
  if (phase <= 1) return true
  const prev = (order.bills || []).find((b) => Number(b.phaseNo) === phase - 1)
  return prev?.status === 'PAID'
}

export function refundableAmountOf(bill) {
  return Math.max(0, Number(bill?.paidAmount || 0) - Number(bill?.refundedAmount || 0))
}

export function canRefundBill(bill) {
  return (bill?.status === 'PAID' || bill?.status === 'PARTIAL_REFUNDED') && refundableAmountOf(bill) > 0
}

export function resolveDefaultPayChannel() {
  if (typeof window !== 'undefined' && window.innerWidth <= 768) {
    return 'WAP_H5'
  }
  return 'PC_PAGE'
}

export function submitPaymentFormHtml(html) {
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

export function createPackageFormDefaults(pkg) {
  const defaultPlan = [
    { phaseNo: 1, title: '第1期定金', ratio: '0.40', dueDays: '0' },
    { phaseNo: 2, title: '第2期尾款', ratio: '0.60', dueDays: '30' },
  ]
  if (!pkg) {
    return {
      id: null, schoolId: '', packageCode: '', name: '', licenseType: 'C1',
      trainingMode: 'STANDARD', price: '', originalPrice: '', includedHours: '',
      agreementTemplateId: '', featuresText: '', description: '',
      allowInstallment: false, status: 'ACTIVE', installmentPlan: defaultPlan,
    }
  }
  return {
    id: pkg.id,
    schoolId: pkg.schoolId ? String(pkg.schoolId) : '',
    packageCode: pkg.packageCode || '',
    name: pkg.name || '',
    licenseType: pkg.licenseType || 'C1',
    trainingMode: pkg.trainingMode || 'STANDARD',
    price: pkg.price != null ? String(pkg.price) : '',
    originalPrice: pkg.originalPrice != null ? String(pkg.originalPrice) : '',
    includedHours: pkg.includedHours != null ? String(pkg.includedHours) : '',
    agreementTemplateId: pkg.agreementTemplateId ? String(pkg.agreementTemplateId) : '',
    featuresText: Array.isArray(pkg.features) ? pkg.features.join(', ') : '',
    description: pkg.description || '',
    allowInstallment: pkg.allowInstallment === 1,
    status: pkg.status || 'ACTIVE',
    installmentPlan: Array.isArray(pkg.installmentPlan) && pkg.installmentPlan.length >= 2
      ? pkg.installmentPlan.map((p) => ({
          phaseNo: p.phaseNo,
          title: p.title,
          ratio: String(p.ratio),
          dueDays: String(p.dueDays ?? 0),
        }))
      : defaultPlan,
  }
}

export function buildPackagePayload(packageForm, isAdmin) {
  const features = packageForm.featuresText.split(/[,，\n]/).map((s) => s.trim()).filter(Boolean)
  return {
    schoolId: isAdmin && packageForm.schoolId ? Number(packageForm.schoolId) : undefined,
    packageCode: packageForm.packageCode.trim(),
    name: packageForm.name.trim(),
    licenseType: packageForm.licenseType,
    trainingMode: packageForm.trainingMode,
    price: Number(packageForm.price),
    originalPrice: packageForm.originalPrice ? Number(packageForm.originalPrice) : null,
    includedHours: packageForm.includedHours ? Number(packageForm.includedHours) : null,
    agreementTemplateId: packageForm.agreementTemplateId ? Number(packageForm.agreementTemplateId) : null,
    features,
    description: packageForm.description.trim() || null,
    allowInstallment: packageForm.allowInstallment ? 1 : 0,
    installmentPlan: packageForm.allowInstallment
      ? packageForm.installmentPlan.map((p, idx) => ({
          phaseNo: idx + 1,
          title: String(p.title || `第${idx + 1}期`).trim(),
          ratio: Number(p.ratio),
          dueDays: Number(p.dueDays || 0),
        }))
      : null,
    status: packageForm.status || 'ACTIVE',
  }
}

import { computed, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { ensureFreshAccessToken } from '@/api/authSession'
import { schoolsPublic } from '@/api/biz'
import {
  cancelRefundRequest,
  cancelTuitionOrder,
  createAgreementTemplate,
  createBillingPackage,
  createRefundRequest,
  deleteBillingPackage,
  fetchAgreementTemplates,
  fetchBillingPackages,
  fetchPublicPackages,
  fetchRefundRequests,
  fetchSchoolLedger,
  fetchSchoolLedgerSummary,
  fetchTuitionOrders,
  launchBillPayment,
  retryRefundRequest,
  reviewRefundRequest,
  runBillingReconcile,
  settleSchoolLedger,
  syncBillPaymentStatus,
  updateAgreementTemplate,
  updateBillingPackage,
  updateBillingPackageStatus,
} from '@/api/billing'
import { isHandledApiError } from '@/api/request'
import { useUserStore } from '@/stores/user'
import {
  ORDER_STATUS_FILTERS,
  REFUND_STATUS_FILTERS,
  billStatusBadgeClass,
  buildPackagePayload,
  canPayBill,
  canRefundBill,
  createPackageFormDefaults,
  formatBillStatus,
  formatMoney,
  formatOrderStatus,
  formatRefundStatus,
  orderStatusBadgeClass,
  refundStatusBadgeClass,
  refundableAmountOf,
  resolveDefaultPayChannel,
  submitPaymentFormHtml,
  trainingModeLabel,
} from './billingFormatters'

export {
  ORDER_STATUS_FILTERS, REFUND_STATUS_FILTERS, billStatusBadgeClass, canPayBill, canRefundBill,
  formatBillStatus, formatMoney, formatOrderStatus, formatRefundStatus, orderStatusBadgeClass,
  refundStatusBadgeClass, refundableAmountOf, trainingModeLabel,
}

export function useBillingState() {
  const route = useRoute()
  const router = useRouter()
  const userStore = useUserStore()

  const canManageBilling = computed(() => userStore.isAdmin || userStore.isSchool)
  const roleBadge = computed(() => (userStore.isAdmin ? '平台财务治理' : userStore.isSchool ? '驾校班型与台账' : '学员选班与账单'))
  const pageDescription = computed(() => {
    if (userStore.isAdmin) return '统筹全平台班型套餐、电子培训协议、订单对账、退款复核与校级分账结算。'
    if (userStore.isSchool) return '管理本校驾培班型、分期方案、电子协议模板、退费审核与分账收支台账。'
    return '在线选班签约、分期或全款缴费、下载电子培训协议副本及申请原路退款。'
  })

  const activeTab = ref('orders')
  const payChannel = ref(resolveDefaultPayChannel())
  const schoolOptions = ref([])

  const ordersLoading = ref(false)
  const ordersError = ref('')
  const orders = ref([])
  const orderFilter = reactive({ status: '', schoolId: '' })
  const payingBillId = ref(null)
  const syncingBillId = ref(null)

  const packagesLoading = ref(false)
  const packagesError = ref('')
  const packages = ref([])
  const packageFilter = reactive({ schoolId: '', licenseType: '' })
  const packageDlgOpen = ref(false)
  const packageSaving = ref(false)
  const packageForm = reactive(createPackageFormDefaults(null))

  const templatesLoading = ref(false)
  const templates = ref([])
  const templateDlgOpen = ref(false)
  const templateSaving = ref(false)
  const templateForm = reactive({ id: null, title: '', version: 'v1.0', contentHtml: '', isDefault: false, status: 'ACTIVE' })

  const refundsLoading = ref(false)
  const refundsError = ref('')
  const refundFilter = reactive({ current: 1, size: 10, status: '' })
  const refundTable = reactive({ records: [], total: 0 })
  const refundCreateDlgOpen = ref(false)
  const refundTargetBill = ref(null)
  const refundSubmitting = ref(false)
  const refundCreateForm = reactive({ refundAmount: '', reason: '' })
  const refundReviewDlgOpen = ref(false)
  const refundReviewTarget = ref(null)
  const refundReviewing = ref(false)
  const refundReviewForm = reactive({ decision: 'APPROVE', reviewRemark: '' })

  const ledgerLoading = ref(false)
  const ledgerSummary = ref(null)
  const ledgerFilter = reactive({ current: 1, size: 10, schoolId: '', settlementStatus: '' })
  const ledgerTable = reactive({ records: [], total: 0 })
  const settling = ref(false)
  const reconciling = ref(false)
  const reconcileSummary = ref(null)

  const checkoutOpen = ref(false)
  const checkoutSchoolId = ref(null)
  const agreementPreviewOpen = ref(false)
  const selectedAgreement = ref(null)
  const selectedAgreementId = ref(null)
  let staleTokenRefreshedOnce = false

  function notifyError(err, fallback) {
    if (!isHandledApiError(err)) ElMessage.error(err?.message || fallback)
  }

  async function refreshJwtIfAutoEnrolled(orderList) {
    if (staleTokenRefreshedOnce || !userStore.token || !userStore.isStudent || userStore.user?.schoolId) return
    if (!Array.isArray(orderList) || !orderList.some((o) => Number(o?.autoEnrolled) === 1)) return
    staleTokenRefreshedOnce = true
    await ensureFreshAccessToken({ forceRefresh: true })
    await userStore.loadProfile?.()
  }

  async function loadSchoolsIfNeeded() {
    if (schoolOptions.value.length > 0) return
    try { const res = await schoolsPublic(); schoolOptions.value = Array.isArray(res) ? res : [] } catch { schoolOptions.value = [] }
  }

  async function loadOrders() {
    ordersLoading.value = true; ordersError.value = ''
    try {
      const params = {}
      if (orderFilter.status) params.status = orderFilter.status
      if (userStore.isAdmin && orderFilter.schoolId) params.schoolId = Number(orderFilter.schoolId)
      const list = await fetchTuitionOrders(params)
      orders.value = Array.isArray(list) ? list : []
      await refreshJwtIfAutoEnrolled(orders.value)
    } catch (err) { ordersError.value = err?.message || '学费订单加载失败，请重试' } finally { ordersLoading.value = false }
  }

  async function loadPackages() {
    packagesLoading.value = true; packagesError.value = ''
    try {
      const params = {}
      if (packageFilter.schoolId) params.schoolId = Number(packageFilter.schoolId)
      if (packageFilter.licenseType) params.licenseType = packageFilter.licenseType
      const list = canManageBilling.value ? await fetchBillingPackages(params) : await fetchPublicPackages(params)
      packages.value = Array.isArray(list) ? list : []
    } catch (err) { packagesError.value = err?.message || '班型套餐加载失败，请重试' } finally { packagesLoading.value = false }
  }

  async function loadTemplates() {
    if (!canManageBilling.value) return
    templatesLoading.value = true
    try { const list = await fetchAgreementTemplates(); templates.value = Array.isArray(list) ? list : [] }
    catch (err) { notifyError(err, '协议模板加载失败') } finally { templatesLoading.value = false }
  }

  async function loadRefunds() {
    refundsLoading.value = true; refundsError.value = ''
    try {
      const params = { current: refundFilter.current, size: refundFilter.size }
      if (refundFilter.status) params.status = refundFilter.status
      const page = await fetchRefundRequests(params)
      refundTable.records = Array.isArray(page?.records) ? page.records : []
      refundTable.total = Number(page?.total || 0)
    } catch (err) { refundsError.value = err?.message || '退款列表加载失败' } finally { refundsLoading.value = false }
  }

  async function loadLedger() {
    if (!canManageBilling.value) return
    ledgerLoading.value = true
    try {
      const summaryParams = {}, listParams = { current: ledgerFilter.current, size: ledgerFilter.size }
      if (userStore.isAdmin && ledgerFilter.schoolId) { summaryParams.schoolId = Number(ledgerFilter.schoolId); listParams.schoolId = Number(ledgerFilter.schoolId) }
      if (ledgerFilter.settlementStatus) listParams.settlementStatus = ledgerFilter.settlementStatus
      const [summaryRes, pageRes] = await Promise.all([fetchSchoolLedgerSummary(summaryParams), fetchSchoolLedger(listParams)])
      ledgerSummary.value = summaryRes || null
      ledgerTable.records = Array.isArray(pageRes?.records) ? pageRes.records : []
      ledgerTable.total = Number(pageRes?.total || 0)
    } catch (err) { notifyError(err, '台账加载失败') } finally { ledgerLoading.value = false }
  }

  async function handlePayBill(bill) {
    if (!bill?.id || payingBillId.value) return
    payingBillId.value = bill.id
    try {
      const launch = await launchBillPayment(bill.id, { channel: payChannel.value, returnUrl: `/app/billing?billId=${bill.id}` })
      const actionType = launch?.payActionType || launch?.launchType
      const targetUrl = launch?.payUrl || launch?.redirectUrl
      if ((actionType === 'MOCK_CASHIER' || actionType === 'REDIRECT_URL') && targetUrl) {
        if (targetUrl.startsWith('/')) await router.push(targetUrl); else window.location.assign(targetUrl)
        return
      }
      if ((actionType === 'HTML_FORM' || actionType === 'FORM_HTML') && launch?.formHtml && submitPaymentFormHtml(launch.formHtml)) return
      ElMessage.info('支付单已发起，如未跳转请点击同步状态'); await loadOrders()
    } catch (err) { notifyError(err, '发起支付失败') } finally { payingBillId.value = null }
  }

  async function handleSyncBill(billId) {
    if (!billId || syncingBillId.value) return
    syncingBillId.value = billId
    try {
      const res = await syncBillPaymentStatus(billId)
      if (Number(res?.autoEnrolled) === 1 && userStore.isStudent && !userStore.user?.schoolId && userStore.token) {
        staleTokenRefreshedOnce = true; await ensureFreshAccessToken({ forceRefresh: true }); await userStore.loadProfile?.()
      }
      ElMessage.success(res?.synced ? '已同步最新支付结果' : '状态已刷新'); await loadOrders()
    } catch (err) { notifyError(err, '同步支付状态失败') } finally { syncingBillId.value = null }
  }

  async function handleCancelOrder(order) {
    try { await cancelTuitionOrder(order.id); ElMessage.success('订单已取消'); await loadOrders() }
    catch (err) { notifyError(err, '取消订单失败') }
  }

  function openCheckoutDialog(schoolId = null) { checkoutSchoolId.value = schoolId; checkoutOpen.value = true }
  function handleOrderCreated() { activeTab.value = 'orders'; void loadOrders() }
  function openAgreementPreview(order) { selectedAgreement.value = order?.agreement || null; selectedAgreementId.value = order?.agreementId || null; agreementPreviewOpen.value = true }

  function openPackageDialog(pkg) {
    Object.assign(packageForm, createPackageFormDefaults(pkg))
    if (canManageBilling.value && templates.value.length === 0) void loadTemplates()
    packageDlgOpen.value = true
  }

  function addInstallmentPhase() {
    if (packageForm.installmentPlan.length >= 6) return
    packageForm.installmentPlan.push({ phaseNo: packageForm.installmentPlan.length + 1, title: `第${packageForm.installmentPlan.length + 1}期`, ratio: '0.20', dueDays: String(packageForm.installmentPlan.length * 15) })
  }

  async function savePackage() {
    if (packageSaving.value) return
    packageSaving.value = true
    try {
      const payload = buildPackagePayload(packageForm, userStore.isAdmin)
      if (packageForm.id) { await updateBillingPackage(packageForm.id, payload); ElMessage.success('班型套餐已更新') }
      else { await createBillingPackage(payload); ElMessage.success('班型套餐已创建') }
      packageDlgOpen.value = false; await loadPackages()
    } catch (err) { notifyError(err, '保存班型失败') } finally { packageSaving.value = false }
  }

  async function handleTogglePackageStatus(pkg) {
    const nextStatus = pkg.status === 'ACTIVE' ? 'INACTIVE' : 'ACTIVE'
    try { await updateBillingPackageStatus(pkg.id, nextStatus); ElMessage.success(nextStatus === 'ACTIVE' ? '班型已上架' : '班型已下架'); await loadPackages() }
    catch (err) { notifyError(err, '切换状态失败') }
  }

  async function handleDeletePackage(pkg) {
    try { await deleteBillingPackage(pkg.id); ElMessage.success('班型已删除'); await loadPackages() }
    catch (err) { notifyError(err, '删除班型失败') }
  }

  function openTemplateDialog(tpl) {
    Object.assign(templateForm, tpl
      ? { id: tpl.id, title: tpl.title || '', version: tpl.version || 'v1.0', contentHtml: tpl.contentHtml || '', isDefault: tpl.isDefault === 1, status: tpl.status || 'ACTIVE' }
      : { id: null, title: '机动车驾驶培训电子服务协议', version: 'v1.0', contentHtml: '<div><h1>{{title}}</h1><p>甲方：{{schoolName}} 乙方：{{studentName}}</p><p>班型：{{packageName}} 总金额：¥{{totalAmount}}</p></div>', isDefault: true, status: 'ACTIVE' })
    templateDlgOpen.value = true
  }

  async function saveTemplate() {
    if (templateSaving.value) return
    templateSaving.value = true
    try {
      const payload = { title: templateForm.title.trim(), version: templateForm.version.trim(), contentHtml: templateForm.contentHtml, isDefault: templateForm.isDefault ? 1 : 0, status: templateForm.status }
      if (templateForm.id) { await updateAgreementTemplate(templateForm.id, payload); ElMessage.success('协议模板已更新') }
      else { await createAgreementTemplate(payload); ElMessage.success('协议模板已创建') }
      templateDlgOpen.value = false; await loadTemplates()
    } catch (err) { notifyError(err, '保存协议模板失败') } finally { templateSaving.value = false }
  }

  function openRefundDialog(_order, bill) {
    refundTargetBill.value = bill; refundCreateForm.refundAmount = String(refundableAmountOf(bill).toFixed(2)); refundCreateForm.reason = ''; refundCreateDlgOpen.value = true
  }

  async function submitRefundCreate() {
    if (!refundTargetBill.value || refundSubmitting.value) return
    refundSubmitting.value = true
    try {
      await createRefundRequest({ billId: refundTargetBill.value.id, refundAmount: refundCreateForm.refundAmount ? Number(refundCreateForm.refundAmount) : undefined, reason: refundCreateForm.reason.trim() })
      ElMessage.success('退款申请已提交，请等待审核'); refundCreateDlgOpen.value = false; activeTab.value = 'refunds'
      await Promise.all([loadOrders(), loadRefunds()])
    } catch (err) { notifyError(err, '提交退款申请失败') } finally { refundSubmitting.value = false }
  }

  function openRefundReviewDialog(row, decision) { refundReviewTarget.value = row; refundReviewForm.decision = decision; refundReviewForm.reviewRemark = ''; refundReviewDlgOpen.value = true }

  async function submitRefundReview() {
    if (!refundReviewTarget.value || refundReviewing.value) return
    refundReviewing.value = true
    try {
      await reviewRefundRequest(refundReviewTarget.value.id, { decision: refundReviewForm.decision, reviewRemark: refundReviewForm.reviewRemark.trim() || undefined })
      ElMessage.success(refundReviewForm.decision === 'APPROVE' ? '退款处理已完成' : '已驳回退款申请'); refundReviewDlgOpen.value = false
      await Promise.all([loadRefunds(), loadOrders()])
    } catch (err) { notifyError(err, '退款审核失败') } finally { refundReviewing.value = false }
  }

  async function handleRetryRefund(id) { try { await retryRefundRequest(id); ElMessage.success('已重新发起原路退款'); await loadRefunds() } catch (err) { notifyError(err, '重试退款失败') } }
  async function handleCancelRefund(id) { try { await cancelRefundRequest(id); ElMessage.success('已撤销退款申请'); await loadRefunds() } catch (err) { notifyError(err, '撤销退款申请失败') } }

  async function handleSettleSchool(schoolId) {
    if (settling.value) return
    settling.value = true
    try { const res = await settleSchoolLedger({ schoolId }); ElMessage.success(`结算成功，批次号 ${res?.settlementBatchNo || ''}`); await loadLedger() }
    catch (err) { notifyError(err, '分账结算失败') } finally { settling.value = false }
  }

  async function handleRunReconcile() {
    if (reconciling.value) return
    reconciling.value = true
    try { reconcileSummary.value = await runBillingReconcile(); ElMessage.success('支付对账已执行完成'); await loadOrders() }
    catch (err) { notifyError(err, '支付对账执行失败') } finally { reconciling.value = false }
  }

  function refreshActiveTab() {
    if (activeTab.value === 'packages') return void loadPackages()
    if (activeTab.value === 'templates') return void loadTemplates()
    if (activeTab.value === 'refunds') return void loadRefunds()
    if (activeTab.value === 'ledger') return void loadLedger()
    if (activeTab.value === 'insurance-admin') return
    return void loadOrders()
  }

  watch(activeTab, () => refreshActiveTab())

  async function handleAlipayReturnIfPresent() {
    const hasReturnParams = Boolean(route.query?.out_trade_no || route.query?.trade_no)
    const billIdParam = Number(route.query?.billId)
    if (!hasReturnParams && !(Number.isFinite(billIdParam) && billIdParam > 0)) return
    if (Number.isFinite(billIdParam) && billIdParam > 0) { try { await syncBillPaymentStatus(billIdParam) } catch { /* ignore */ } }
    if (hasReturnParams && userStore.token) { staleTokenRefreshedOnce = true; await ensureFreshAccessToken({ forceRefresh: true }); await userStore.loadProfile?.() }
  }

  async function initBillingCenter() { void loadSchoolsIfNeeded(); await handleAlipayReturnIfPresent(); await loadOrders() }

  return {
    userStore, canManageBilling, roleBadge, pageDescription, activeTab, payChannel, schoolOptions,
    ordersLoading, ordersError, orders, orderFilter, payingBillId, syncingBillId,
    packagesLoading, packagesError, packages, packageFilter, packageDlgOpen, packageSaving, packageForm,
    templatesLoading, templates, templateDlgOpen, templateSaving, templateForm,
    refundsLoading, refundsError, refundFilter, refundTable, refundCreateDlgOpen, refundTargetBill,
    refundSubmitting, refundCreateForm, refundReviewDlgOpen, refundReviewTarget, refundReviewing, refundReviewForm,
    ledgerLoading, ledgerSummary, ledgerFilter, ledgerTable, settling, reconciling, reconcileSummary,
    checkoutOpen, checkoutSchoolId, agreementPreviewOpen, selectedAgreement, selectedAgreementId,
    loadSchoolsIfNeeded, loadOrders, loadPackages, loadTemplates, loadRefunds, loadLedger,
    handlePayBill, handleSyncBill, handleCancelOrder, openCheckoutDialog, handleOrderCreated,
    openAgreementPreview, openPackageDialog, addInstallmentPhase, savePackage, handleTogglePackageStatus,
    handleDeletePackage, openTemplateDialog, saveTemplate, openRefundDialog, submitRefundCreate,
    openRefundReviewDialog, submitRefundReview, handleRetryRefund, handleCancelRefund,
    handleSettleSchool, handleRunReconcile, refreshActiveTab, handleAlipayReturnIfPresent, initBillingCenter,
  }
}

import { computed, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import {
  coachAudit, coachOptions, reportExportUsers, rosterLearningStage,
  schoolInviteCodeCreate, schoolInviteCodeRevoke, schoolInviteCodes,
  schoolsPage, userCreateCoach, userCreateStudent, usersPage, userStatus,
} from '@/api/biz'
import { isHandledApiError } from '@/api/request'
import { useUserStore } from '@/stores/user'
import { downloadBlob } from '@/utils/download'
import {
  COACH_AUDIT_FILTERS, NO_COACH_VALUE, ROLE_FILTERS, STAGE_OPTIONS,
  coachAuditBadgeClass, createCoachDefaults, createStudentDefaults,
  expireDaysLabel, formatCoachAuditStatus, inviteStatusClass,
  inviteStatusLabel, isEnabledFlag, parseNullableNumber, parseOptionalNumber,
} from './userListFormatters'

export {
  COACH_AUDIT_FILTERS, NO_COACH_VALUE, ROLE_FILTERS, STAGE_OPTIONS,
  coachAuditBadgeClass, expireDaysLabel, formatCoachAuditStatus,
  inviteStatusClass, inviteStatusLabel, isEnabledFlag, parseOptionalNumber,
}

export function useUserListState() {
  const store = useUserStore()
  const loading = ref(false), refreshing = ref(false), loadError = ref(''), submitting = ref(false), exporting = ref(false)
  const showCoachPassword = ref(false), showStuPassword = ref(false)
  const query = reactive({ current: 1, size: 10, roleCode: '', username: '', auditStatus: '' })
  const table = reactive({ records: [], total: 0 })
  const coachDlg = ref(false), stuDlg = ref(false)
  const coachForm = reactive(createCoachDefaults(1)), stuForm = reactive(createStudentDefaults(1))
  const schoolOpts = ref([]), schoolsLoading = ref(false), coachOpts = ref([]), coachesLoading = ref(false)
  const stageDlg = ref(false), stageSubmitting = ref(false)
  const stageForm = reactive({ userId: null, studentRowId: null, nickname: '', username: '', stage: 1 })
  const statusConfirmOpen = ref(false), statusConfirmTarget = ref(null), statusUpdatingId = ref(null)
  const coachAuditDlg = ref(false), coachAuditTarget = ref(null), coachAuditSubmitting = ref(false)
  const coachAuditForm = reactive({ decision: 'APPROVE', remark: '' })
  const licensePreviewUrl = ref(''), canTeleport = typeof document !== 'undefined' && !!document.body
  const inviteDrawerOpen = ref(false), inviteSchoolId = ref(null), inviteCodes = ref([])
  const inviteLoading = ref(false), inviteCreating = ref(false), inviteRevokingId = ref(null)
  const inviteCreateForm = reactive({ maxUses: 20, expireDays: 30 })
  let latestLoadId = 0, latestCoachOptsId = 0, pendingForegroundLoads = 0, pendingBackgroundLoads = 0, hasLoadedOnce = false, disposed = false

  function notifyError(e, fallback) { if (!disposed && !isHandledApiError(e)) ElMessage.error(e?.message || fallback) }
  function handleLicensePreviewKeydown(e) { if (licensePreviewUrl.value && e.key === 'Escape') { e.preventDefault(); closeLicensePreview() } }
  function openLicensePreview(url) { if (!url) return; licensePreviewUrl.value = url; if (typeof window !== 'undefined') window.addEventListener('keydown', handleLicensePreviewKeydown) }
  function closeLicensePreview() { licensePreviewUrl.value = ''; if (typeof window !== 'undefined') window.removeEventListener('keydown', handleLicensePreviewKeydown) }

  const visibleRoleFilters = computed(() => store.isAdmin ? ROLE_FILTERS : ROLE_FILTERS.filter((i) => i.value !== 'ADMIN' && i.value !== 'SCHOOL'))
  const statusConfirmTitle = computed(() => (!statusConfirmTarget.value ? '确认操作' : isEnabledFlag(statusConfirmTarget.value.status) ? '确认停用账号' : '确认启用账号'))
  const statusConfirmDescription = computed(() => {
    const t = statusConfirmTarget.value; if (!t) return ''
    const label = t.nickname || t.username || `#${t.id}`
    return isEnabledFlag(t.status) ? `停用「${label}」后将立即失效其登录会话，是否继续？` : `启用「${label}」后将恢复该账号登录与使用权限，是否继续？`
  })
  const pageDescription = computed(() => store.isAdmin
    ? '管理全平台管理员、驾校、教练与学员账号，支持角色筛选、待审教练审批与邀请码管理。'
    : '管理本校教练与学员账号，支持待审教练审批、教练邀请码管理与用户名检索。')
  const hasActiveFilter = computed(() => Boolean(query.roleCode || query.username.trim() || query.auditStatus))

  function isSelfUser(row) { return store.user?.id != null && Number(row?.id) === Number(store.user.id) }
  function canAuditCoach(row) {
    if (!(store.isAdmin || store.isSchool) || row?.roleCode !== 'COACH') return false
    const s = String(row?.auditStatus || '').trim().toUpperCase()
    return (s === 'PENDING_REVIEW' || s === 'REJECTED') && Boolean(row?.coachId || row?.id)
  }
  function selectedSchoolLabel(id) {
    if (id == null || id === '') return ''
    const m = schoolOpts.value.find((s) => Number(s.id) === Number(id))
    return m ? `${m.name} (#${m.id})` : `驾校 #${id}`
  }
  function selectedCoachLabel(id) {
    if (id == null || id === '') return '暂不绑定教练'
    const m = coachOpts.value.find((c) => Number(c.coachId) === Number(id))
    return m ? `${m.nickname || m.username}（${m.username || `#${m.coachId}`}）` : `教练 #${id}`
  }

  async function loadSchoolOptions() {
    if (!store.isAdmin || schoolsLoading.value) return
    schoolsLoading.value = true
    try { const res = await schoolsPage({ current: 1, size: 200 }); if (!disposed) schoolOpts.value = Array.isArray(res?.records) ? res.records : [] }
    catch { if (!disposed) schoolOpts.value = [] } finally { if (!disposed) schoolsLoading.value = false }
  }

  async function loadCoachOptionsForSchool(schoolId) {
    const reqId = ++latestCoachOptsId; coachesLoading.value = true
    try {
      const res = await coachOptions(store.isAdmin && schoolId ? { schoolId } : undefined)
      if (!disposed && reqId === latestCoachOptsId) coachOpts.value = Array.isArray(res) ? res : []
    } catch { if (!disposed && reqId === latestCoachOptsId) coachOpts.value = [] } finally { if (!disposed && reqId === latestCoachOptsId) coachesLoading.value = false }
  }

  function handleStudentSchoolChange(val) { stuForm.schoolId = parseOptionalNumber(val); stuForm.coachId = null; void loadCoachOptionsForSchool(stuForm.schoolId) }
  function handleStudentCoachChange(val) { stuForm.coachId = val === NO_COACH_VALUE ? null : parseNullableNumber(val) }

  async function load({ background = false } = {}) {
    const loadId = ++latestLoadId
    if (background) { pendingBackgroundLoads += 1; refreshing.value = true }
    else { pendingForegroundLoads += 1; loading.value = true; loadError.value = '' }
    try {
      const params = { current: query.current, size: query.size }
      if (query.roleCode) params.roleCode = query.roleCode
      if (query.username.trim()) params.username = query.username.trim()
      if (query.auditStatus) params.auditStatus = query.auditStatus
      const res = await usersPage(params)
      if (!disposed && loadId === latestLoadId) {
        table.records = Array.isArray(res?.records) ? res.records : []; table.total = Number(res?.total || 0)
        hasLoadedOnce = true; loadError.value = ''
      }
    } catch (e) { if (!disposed && loadId === latestLoadId && !background) loadError.value = e?.message || '账号列表加载失败，请重试' }
    finally {
      if (background) { pendingBackgroundLoads = Math.max(0, pendingBackgroundLoads - 1); if (!disposed && pendingBackgroundLoads === 0) refreshing.value = false }
      else { pendingForegroundLoads = Math.max(0, pendingForegroundLoads - 1); if (!disposed && pendingForegroundLoads === 0) loading.value = false }
    }
  }

  function selectRole(roleCode) { query.roleCode = roleCode; if (roleCode !== 'COACH') query.auditStatus = ''; query.current = 1; void load() }
  function togglePendingCoachesFilter() {
    if (query.roleCode === 'COACH' && query.auditStatus === 'PENDING_REVIEW') query.auditStatus = ''
    else { query.roleCode = 'COACH'; query.auditStatus = 'PENDING_REVIEW' }
    query.current = 1; void load()
  }
  function selectCoachAuditStatus(status) { query.roleCode = 'COACH'; query.auditStatus = status; query.current = 1; void load() }
  function handleSearch() { query.current = 1; void load() }
  function resetFilters() { query.roleCode = ''; query.username = ''; query.auditStatus = ''; query.current = 1; void load() }

  function openCoachAuditDialog(row) {
    if (!row) return; coachAuditTarget.value = row; coachAuditForm.decision = 'APPROVE'; coachAuditForm.remark = row.auditRemark || ''; coachAuditDlg.value = true
  }

  async function submitCoachAudit() {
    const target = coachAuditTarget.value; if (!target || coachAuditSubmitting.value) return
    const remark = String(coachAuditForm.remark || '').trim()
    if (coachAuditForm.decision === 'REJECT' && !remark) { ElMessage.warning('请填写驳回原因'); return }
    coachAuditSubmitting.value = true
    try {
      await coachAudit(target.coachId ?? target.id, { decision: coachAuditForm.decision, remark: remark || undefined })
      if (disposed) return
      ElMessage.success(coachAuditForm.decision === 'APPROVE' ? '已审核通过并激活教练账号' : '已驳回教练入驻申请')
      coachAuditDlg.value = false; coachAuditTarget.value = null; await load()
    } catch (e) { notifyError(e, '教练审核提交失败') } finally { coachAuditSubmitting.value = false }
  }

  async function openInviteDrawer() {
    inviteDrawerOpen.value = true
    if (store.isAdmin) {
      if (!schoolOpts.value.length) await loadSchoolOptions()
      if (!inviteSchoolId.value) inviteSchoolId.value = store.user?.schoolId || schoolOpts.value[0]?.id || null
    } else { inviteSchoolId.value = store.user?.schoolId || null }
    await loadInviteCodes()
  }
  function handleInviteSchoolChange(val) { inviteSchoolId.value = parseOptionalNumber(val) ?? null; void loadInviteCodes() }

  async function loadInviteCodes() {
    if (inviteLoading.value) return; inviteLoading.value = true
    try {
      const res = await schoolInviteCodes(store.isAdmin && inviteSchoolId.value ? { schoolId: inviteSchoolId.value } : undefined)
      if (!disposed) inviteCodes.value = Array.isArray(res) ? res : (Array.isArray(res?.records) ? res.records : [])
    } catch (e) { notifyError(e, '邀请码加载失败') } finally { if (!disposed) inviteLoading.value = false }
  }

  async function createInviteCode() {
    if (inviteCreating.value) return
    if (store.isAdmin && !inviteSchoolId.value) { ElMessage.warning('请先选择目标驾校'); return }
    inviteCreating.value = true
    try {
      const payload = { maxUses: Math.max(1, Number(inviteCreateForm.maxUses) || 20) }
      if (store.isAdmin && inviteSchoolId.value) payload.schoolId = inviteSchoolId.value
      if (Number(inviteCreateForm.expireDays) > 0) payload.expireDays = Number(inviteCreateForm.expireDays)
      const created = await schoolInviteCodeCreate(payload); if (disposed) return
      ElMessage.success(created?.code ? `已生成邀请码：${created.code}` : '邀请码已生成'); await loadInviteCodes()
    } catch (e) { notifyError(e, '生成邀请码失败') } finally { inviteCreating.value = false }
  }

  async function copyInviteCode(code) {
    if (!code) return
    try { if (typeof navigator !== 'undefined' && navigator.clipboard?.writeText) await navigator.clipboard.writeText(code); ElMessage.success(`已复制邀请码 ${code}`) }
    catch { ElMessage.warning('复制失败，请手动选中复制') }
  }

  async function revokeInviteCode(item) {
    if (!item?.id || inviteRevokingId.value !== null) return; inviteRevokingId.value = item.id
    try { await schoolInviteCodeRevoke(item.id); if (disposed) return; ElMessage.success('邀请码已作废'); await loadInviteCodes() }
    catch (e) { notifyError(e, '作废邀请码失败') } finally { inviteRevokingId.value = null }
  }

  function openCoach() { Object.assign(coachForm, createCoachDefaults(store.user?.schoolId || 1)); showCoachPassword.value = false; coachDlg.value = true; if (store.isAdmin) void loadSchoolOptions() }
  function openStudent() { const sid = store.user?.schoolId || 1; Object.assign(stuForm, createStudentDefaults(sid)); showStuPassword.value = false; stuDlg.value = true; if (store.isAdmin) void loadSchoolOptions(); void loadCoachOptionsForSchool(sid) }
  function openStageDialog(row) { if (!row?.studentRowId) return; Object.assign(stageForm, { userId: row.id, studentRowId: row.studentRowId, nickname: row.nickname || '', username: row.username || '', stage: Number(row.learningStage || 1) }); stageDlg.value = true }

  async function saveStudentStage() {
    if (stageSubmitting.value || !stageForm.studentRowId) return; stageSubmitting.value = true
    try { await rosterLearningStage(stageForm.studentRowId, stageForm.stage); if (disposed) return; ElMessage.success('学车阶段已更新'); stageDlg.value = false; await load() }
    catch (e) { notifyError(e, '学车阶段更新失败') } finally { stageSubmitting.value = false }
  }

  function openStatusConfirm(row) { if (!store.isAdmin || !row || isSelfUser(row) || statusUpdatingId.value !== null) return; statusConfirmTarget.value = row; statusConfirmOpen.value = true }
  function handleStatusConfirmOpenChange(nextOpen) { if (statusUpdatingId.value !== null && !nextOpen) return; statusConfirmOpen.value = Boolean(nextOpen); if (!nextOpen) statusConfirmTarget.value = null }

  async function confirmToggleStatus() {
    const target = statusConfirmTarget.value; if (!target || statusUpdatingId.value !== null) return
    const nextStatus = isEnabledFlag(target.status) ? 0 : 1; statusUpdatingId.value = target.id
    try {
      await userStatus(target.id, nextStatus); if (disposed) return
      ElMessage.success(nextStatus === 1 ? '已启用' : '已停用'); statusConfirmOpen.value = false; statusConfirmTarget.value = null; await load()
    } catch (e) { notifyError(e, '状态更新失败') } finally { statusUpdatingId.value = null }
  }

  function validateUserCredentials(form) {
    if (store.isAdmin && !parseOptionalNumber(form.schoolId)) { ElMessage.warning('请选择所属驾校'); return false }
    if (!String(form.username || '').trim()) { ElMessage.warning('请填写用户名'); return false }
    if (!String(form.password || '').trim()) { ElMessage.warning('请填写密码'); return false }
    return true
  }

  async function saveCoach() {
    if (submitting.value || !validateUserCredentials(coachForm)) return; submitting.value = true
    try { await userCreateCoach({ ...coachForm, schoolId: parseOptionalNumber(coachForm.schoolId) }); if (disposed) return; ElMessage.success('已创建'); coachDlg.value = false; await load() }
    catch (e) { notifyError(e, '教练创建失败') } finally { submitting.value = false }
  }

  async function saveStudent() {
    if (submitting.value || !validateUserCredentials(stuForm)) return; submitting.value = true
    try { await userCreateStudent({ ...stuForm, schoolId: parseOptionalNumber(stuForm.schoolId), coachId: parseNullableNumber(stuForm.coachId) }); if (disposed) return; ElMessage.success('已创建'); stuDlg.value = false; await load() }
    catch (e) { notifyError(e, '学员创建失败') } finally { submitting.value = false }
  }

  async function exportUsers() {
    if (exporting.value) return; exporting.value = true
    try { const blob = await reportExportUsers(); if (disposed) return; downloadBlob(blob, 'users.csv'); ElMessage.success('导出已开始') }
    catch (e) { notifyError(e, '导出失败') } finally { exporting.value = false }
  }

  function handleMounted() { disposed = false; void load() }
  function handleActivated() { if (!disposed && hasLoadedOnce && !loadError.value) void load({ background: true }) }
  function handleDeactivated() { coachDlg.value = stuDlg.value = stageDlg.value = coachAuditDlg.value = inviteDrawerOpen.value = statusConfirmOpen.value = false; closeLicensePreview() }
  function handleBeforeUnmount() { disposed = true; latestLoadId += 1; closeLicensePreview() }

  return {
    store, loading, refreshing, loadError, submitting, exporting, showCoachPassword, showStuPassword,
    query, table, coachDlg, stuDlg, coachForm, stuForm, schoolOpts, schoolsLoading, coachOpts, coachesLoading,
    stageDlg, stageSubmitting, stageForm, statusConfirmOpen, statusConfirmTarget, statusUpdatingId,
    coachAuditDlg, coachAuditTarget, coachAuditSubmitting, coachAuditForm, licensePreviewUrl, canTeleport,
    inviteDrawerOpen, inviteSchoolId, inviteCodes, inviteLoading, inviteCreating, inviteRevokingId, inviteCreateForm,
    visibleRoleFilters, statusConfirmTitle, statusConfirmDescription, pageDescription, hasActiveFilter,
    isSelfUser, canAuditCoach, selectedSchoolLabel, selectedCoachLabel, handleStudentSchoolChange, handleStudentCoachChange,
    openLicensePreview, closeLicensePreview, load, selectRole, togglePendingCoachesFilter, selectCoachAuditStatus,
    handleSearch, resetFilters, openCoachAuditDialog, submitCoachAudit, openInviteDrawer, handleInviteSchoolChange,
    loadInviteCodes, createInviteCode, copyInviteCode, revokeInviteCode, openCoach, openStudent, openStageDialog,
    saveStudentStage, openStatusConfirm, handleStatusConfirmOpenChange, confirmToggleStatus, saveCoach, saveStudent,
    exportUsers, handleMounted, handleActivated, handleDeactivated, handleBeforeUnmount,
  }
}

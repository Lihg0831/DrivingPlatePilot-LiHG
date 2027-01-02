export const ROLE_FILTERS = [
  { value: '', label: '全部', testId: 'role-filter-ALL' },
  { value: 'ADMIN', label: '管理员', testId: 'role-filter-ADMIN' },
  { value: 'SCHOOL', label: '驾校', testId: 'role-filter-SCHOOL' },
  { value: 'COACH', label: '教练', testId: 'role-filter-COACH' },
  { value: 'STUDENT', label: '学员', testId: 'role-filter-STUDENT' },
]

export const COACH_AUDIT_FILTERS = [
  { value: '', label: '全部状态', testId: 'coach-audit-filter-ALL' },
  { value: 'PENDING_REVIEW', label: '待审核', testId: 'coach-audit-filter-PENDING_REVIEW' },
  { value: 'APPROVED', label: '已通过', testId: 'coach-audit-filter-APPROVED' },
  { value: 'REJECTED', label: '已驳回', testId: 'coach-audit-filter-REJECTED' },
]

export const STAGE_OPTIONS = [
  { value: 1, label: '科目一' },
  { value: 2, label: '科目二' },
  { value: 3, label: '科目三' },
  { value: 4, label: '科目四' },
  { value: 5, label: '已结业' },
]

export const NO_COACH_VALUE = '__NONE__'

export function isEnabledFlag(val) {
  if (typeof val === 'string') {
    const normalized = val.trim().toLowerCase()
    return Boolean(normalized) && normalized !== '0' && normalized !== 'false' && normalized !== 'disabled'
  }
  return Boolean(val)
}

export function createCoachDefaults(schoolId) {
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

export function createStudentDefaults(schoolId) {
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

export function parseOptionalNumber(val) {
  if (val === '' || val === null || val === undefined) return undefined
  const num = Number(val)
  return Number.isFinite(num) ? num : undefined
}

export function parseNullableNumber(val) {
  if (val === '' || val === null || val === undefined) return null
  const num = Number(val)
  return Number.isFinite(num) ? num : null
}

export function formatCoachAuditStatus(raw) {
  const val = String(raw || '').trim().toUpperCase()
  if (val === 'PENDING_REVIEW') return '待审核'
  if (val === 'REJECTED') return '已驳回'
  if (val === 'APPROVED') return '已通过'
  return raw || '—'
}

export function coachAuditBadgeClass(raw) {
  const val = String(raw || '').trim().toUpperCase()
  if (val === 'PENDING_REVIEW') {
    return 'border-amber-200 bg-amber-50 text-amber-800 dark:border-amber-800 dark:bg-amber-950/70 dark:text-amber-200'
  }
  if (val === 'REJECTED') {
    return 'border-red-200 bg-red-50 text-red-700 dark:border-red-800 dark:bg-red-950/70 dark:text-red-200'
  }
  return 'border-emerald-200 bg-emerald-50 text-emerald-800 dark:border-emerald-800 dark:bg-emerald-950/70 dark:text-emerald-200'
}

export function expireDaysLabel(days) {
  const n = Number(days)
  if (!n) return '长期有效'
  return `${n} 天内有效`
}

export function inviteStatusLabel(item) {
  if (Number(item?.status) !== 1) return '已作废'
  if (item?.maxUses != null && Number(item?.usedCount || 0) >= Number(item.maxUses)) return '已用完'
  if (item?.expiresAt) {
    const expMs = new Date(String(item.expiresAt).replace(' ', 'T')).getTime()
    if (!Number.isNaN(expMs) && expMs < Date.now()) return '已过期'
  }
  return '有效'
}

export function inviteStatusClass(item) {
  const label = inviteStatusLabel(item)
  if (label === '有效') return 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300'
  if (label === '已用完') return 'bg-amber-50 text-amber-700 dark:bg-amber-950/60 dark:text-amber-300'
  return 'bg-zinc-100 text-zinc-600 dark:bg-zinc-800 dark:text-zinc-300'
}

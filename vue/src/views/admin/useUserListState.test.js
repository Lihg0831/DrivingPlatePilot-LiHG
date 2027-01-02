import { defineComponent, reactive } from 'vue'
import { mount, flushPromises } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import {
  coachAuditBadgeClass,
  formatCoachAuditStatus,
  inviteStatusLabel,
  isEnabledFlag,
  parseNullableNumber,
  parseOptionalNumber,
} from './userListFormatters'
import { useUserListState } from './useUserListState'

const bizApi = vi.hoisted(() => ({
  usersPage: vi.fn(),
  userCreateCoach: vi.fn(),
  userCreateStudent: vi.fn(),
  userStatus: vi.fn(),
  coachAudit: vi.fn(),
  schoolsPage: vi.fn(),
  schoolInviteCodes: vi.fn(),
  schoolInviteCodeCreate: vi.fn(),
  schoolInviteCodeRevoke: vi.fn(),
  coachOptions: vi.fn(),
  rosterLearningStage: vi.fn(),
  reportExportUsers: vi.fn(),
}))

const store = reactive({ isAdmin: true, isSchool: false, user: { id: 999, schoolId: 9, roleCode: 'ADMIN' } })
const message = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn(), warning: vi.fn() }))

vi.mock('@/api/biz', () => bizApi)
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('@/utils/download', () => ({ downloadBlob: vi.fn() }))
vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: message,
}))

function mountComposable() {
  let exposed
  const Host = defineComponent({
    setup() {
      exposed = useUserListState()
      return () => null
    },
  })
  mount(Host)
  return exposed
}

describe('useUserListState & userListFormatters', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    store.isAdmin = true
    store.isSchool = false
    store.user = { id: 999, schoolId: 9, roleCode: 'ADMIN' }
    bizApi.usersPage.mockResolvedValue({ records: [], total: 0 })
    bizApi.schoolsPage.mockResolvedValue({ records: [{ id: 9, name: '南湖驾校' }], total: 1 })
    bizApi.coachOptions.mockResolvedValue([])
    bizApi.schoolInviteCodes.mockResolvedValue([])
    bizApi.schoolInviteCodeCreate.mockResolvedValue({ id: 1, code: 'INV999' })
    bizApi.coachAudit.mockResolvedValue({})
    bizApi.userStatus.mockResolvedValue({})
  })

  it('formats status flags, coach audit badges, and invite code lifecycle labels', () => {
    expect(isEnabledFlag('1')).toBe(true)
    expect(isEnabledFlag('0')).toBe(false)
    expect(isEnabledFlag('disabled')).toBe(false)
    expect(parseOptionalNumber('')).toBeUndefined()
    expect(parseOptionalNumber('12')).toBe(12)
    expect(parseNullableNumber('')).toBeNull()

    expect(formatCoachAuditStatus('PENDING_REVIEW')).toBe('待审核')
    expect(formatCoachAuditStatus('REJECTED')).toBe('已驳回')
    expect(coachAuditBadgeClass('APPROVED')).toContain('emerald')

    expect(inviteStatusLabel({ status: 0, maxUses: 10, usedCount: 0 })).toBe('已作废')
    expect(inviteStatusLabel({ status: 1, maxUses: 5, usedCount: 5 })).toBe('已用完')
    expect(inviteStatusLabel({ status: 1, maxUses: 10, usedCount: 2, expiresAt: '2020-01-01 00:00:00' })).toBe('已过期')
    expect(inviteStatusLabel({ status: 1, maxUses: 10, usedCount: 2, expiresAt: '2099-01-01 00:00:00' })).toBe('有效')
  })

  it('handles coach audit validation, status confirmation, and invite drawer workflow', async () => {
    const state = mountComposable()
    state.openCoachAuditDialog({ id: 51, coachId: 151, nickname: '王教练' })
    state.coachAuditForm.decision = 'REJECT'
    state.coachAuditForm.remark = ''
    await state.submitCoachAudit()
    expect(bizApi.coachAudit).not.toHaveBeenCalled()
    expect(message.warning).toHaveBeenCalledWith('请填写驳回原因')

    state.coachAuditForm.remark = '证件不清晰'
    await state.submitCoachAudit()
    expect(bizApi.coachAudit).toHaveBeenCalledWith(151, { decision: 'REJECT', remark: '证件不清晰' })
    expect(state.coachAuditDlg.value).toBe(false)

    state.openStatusConfirm({ id: 52, nickname: '李学员', status: 1 })
    expect(state.statusConfirmOpen.value).toBe(true)
    await state.confirmToggleStatus()
    expect(bizApi.userStatus).toHaveBeenCalledWith(52, 0)
    expect(state.statusConfirmOpen.value).toBe(false)

    await state.openInviteDrawer()
    await flushPromises()
    expect(state.inviteSchoolId.value).toBe(9)
    await state.createInviteCode()
    expect(bizApi.schoolInviteCodeCreate).toHaveBeenCalledWith({ maxUses: 20, schoolId: 9, expireDays: 30 })
  })
})

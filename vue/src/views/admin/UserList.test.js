import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { KeepAlive, defineComponent, h, nextTick, reactive, ref } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import UserList from './UserList.vue'

const api = vi.hoisted(() => ({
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
const message = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn(), warning: vi.fn() }))
const store = reactive({ isAdmin: true, isSchool: false, user: { id: 999, schoolId: 9 } })

vi.mock('@/api/biz', () => api)
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('@/utils/download', () => ({ downloadBlob: vi.fn() }))
vi.mock('element-plus', async (importOriginal) => ({ ...(await importOriginal()), ElMessage: message }))

function deferred() {
  let resolve
  let reject
  const promise = new Promise((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

afterEach(() => {
  document.body.innerHTML = ''
})

enableAutoUnmount(afterEach)

function mountPage() {
  return mount(UserList, { attachTo: document.body })
}

describe('UserList resilience', () => {
  beforeEach(() => {
    api.usersPage.mockReset()
    api.userCreateCoach.mockReset()
    api.userCreateStudent.mockReset()
    api.userStatus.mockReset()
    api.coachAudit.mockReset()
    api.schoolsPage.mockReset()
    api.schoolInviteCodes.mockReset()
    api.schoolInviteCodeCreate.mockReset()
    api.schoolInviteCodeRevoke.mockReset()
    api.coachOptions.mockReset()
    api.rosterLearningStage.mockReset()
    api.reportExportUsers.mockReset()
    message.success.mockReset()
    message.error.mockReset()
    message.warning.mockReset()
    api.usersPage.mockResolvedValue({ records: [{ id: 1, nickname: '张三' }], total: 1 })
    api.userCreateCoach.mockResolvedValue({})
    api.userCreateStudent.mockResolvedValue({})
    api.userStatus.mockResolvedValue({})
    api.coachAudit.mockResolvedValue({})
    api.schoolInviteCodes.mockResolvedValue([])
    api.schoolInviteCodeCreate.mockResolvedValue({ id: 90, code: 'ABCD2345', maxUses: 20, usedCount: 0, status: 1 })
    api.schoolInviteCodeRevoke.mockResolvedValue({ id: 90, status: 0 })
    api.schoolsPage.mockResolvedValue({ records: [{ id: 9, name: '南湖驾校' }], total: 1 })
    api.coachOptions.mockResolvedValue([{ coachId: 2, schoolId: 9, nickname: '李志强', username: 'coach_102' }])
    api.rosterLearningStage.mockResolvedValue({})
  })

  it('keeps the table and retries a failed page load without an unhandled rejection', async () => {
    api.usersPage.mockRejectedValueOnce(new Error('账号服务暂时不可用'))
    const wrapper = mountPage()
    await flushPromises()

    expect(wrapper.get('[data-testid="user-table"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('账号服务暂时不可用')
    await wrapper.get('[data-testid="users-retry"]').trigger('click')
    await flushPromises()

    expect(wrapper.text()).not.toContain('账号服务暂时不可用')
    expect(wrapper.text()).toContain('张三')
  })

  it('reports coach creation failures while retaining the form state', async () => {
    api.userCreateCoach.mockRejectedValueOnce(new Error('教练创建失败'))
    const wrapper = mountPage()
    await flushPromises()
    wrapper.vm.openCoach()
    wrapper.vm.coachForm.username = 'coach_keep'
    wrapper.vm.coachForm.password = '123456'
    wrapper.vm.coachForm.nickname = '保留教练'

    await expect(wrapper.vm.saveCoach()).resolves.toBeUndefined()

    expect(message.error).toHaveBeenCalledWith('教练创建失败')
    expect(wrapper.vm.coachDlg).toBe(true)
    expect(wrapper.vm.coachForm.nickname).toBe('保留教练')
    expect(wrapper.vm.submitting).toBe(false)
  })

  it('prevents duplicate student submissions and reports failure', async () => {
    let resolveCreate
    api.userCreateStudent.mockReturnValueOnce(new Promise((resolve) => { resolveCreate = resolve }))
    const wrapper = mountPage()
    await flushPromises()
    wrapper.vm.openStudent()
    wrapper.vm.stuForm.username = 'stu_dup'
    wrapper.vm.stuForm.password = '123456'
    const first = wrapper.vm.saveStudent()
    const second = wrapper.vm.saveStudent()

    expect(api.userCreateStudent).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.submitting).toBe(true)
    resolveCreate()
    await Promise.all([first, second])

    api.userCreateStudent.mockRejectedValueOnce(new Error('学员创建失败'))
    wrapper.vm.openStudent()
    wrapper.vm.stuForm.username = 'stu_keep'
    wrapper.vm.stuForm.password = '123456'
    wrapper.vm.stuForm.nickname = '保留学员'
    await expect(wrapper.vm.saveStudent()).resolves.toBeUndefined()

    expect(message.error).toHaveBeenCalledWith('学员创建失败')
    expect(wrapper.vm.stuDlg).toBe(true)
    expect(wrapper.vm.stuForm.nickname).toBe('保留学员')
    expect(wrapper.vm.submitting).toBe(false)
  })

  it('does not let an older page response overwrite a newer refresh', async () => {
    const requests = []
    api.usersPage.mockImplementation(() => new Promise((resolve, reject) => requests.push({ resolve, reject })))
    const wrapper = mountPage()
    await flushPromises()
    const refresh = wrapper.vm.load()
    requests[1].resolve({ records: [{ id: 2, nickname: '新账号' }], total: 1 })
    await flushPromises()
    requests[0].resolve({ records: [{ id: 1, nickname: '旧账号' }], total: 1 })
    await refresh
    await flushPromises()

    expect(wrapper.vm.table.records[0].nickname).toBe('新账号')
    expect(wrapper.vm.loading).toBe(false)
  })

  it('keeps existing rows visible when a refresh fails', async () => {
    const wrapper = mountPage()
    await flushPromises()
    api.usersPage.mockRejectedValueOnce(new Error('刷新失败'))
    await wrapper.vm.load()

    expect(wrapper.vm.table.records[0].nickname).toBe('张三')
    expect(wrapper.get('[data-testid="users-error"]').exists()).toBe(true)
  })
})

describe('UserList Precision Zinc Studio workspace (WsUserList)', () => {
  beforeEach(() => {
    api.usersPage.mockReset()
    api.userCreateCoach.mockReset()
    api.userCreateStudent.mockReset()
    api.userStatus.mockReset()
    api.coachAudit.mockReset()
    api.schoolsPage.mockReset()
    api.schoolInviteCodes.mockReset()
    api.schoolInviteCodeCreate.mockReset()
    api.schoolInviteCodeRevoke.mockReset()
    api.coachOptions.mockReset()
    api.rosterLearningStage.mockReset()
    api.reportExportUsers.mockReset()
    message.success.mockReset()
    message.error.mockReset()
    message.warning.mockReset()
    store.isAdmin = true
    store.isSchool = false
    store.user = { id: 999, schoolId: 9, roleCode: 'ADMIN' }
    api.usersPage.mockResolvedValue({
      records: [
        { id: 1, nickname: '张教练', username: 'coach_1', phone: '13800001111', roleCode: 'COACH', schoolId: 9, status: 1 },
        { id: 2, nickname: '管理员', username: 'admin_1', phone: '13800002222', roleCode: 'ADMIN', schoolId: null, status: 0 },
      ],
      total: 25,
    })
    api.userCreateCoach.mockResolvedValue({})
    api.userCreateStudent.mockResolvedValue({})
    api.userStatus.mockResolvedValue({})
    api.coachAudit.mockResolvedValue({})
    api.schoolInviteCodes.mockResolvedValue([])
    api.schoolInviteCodeCreate.mockResolvedValue({ id: 90, code: 'ABCD2345', maxUses: 20, usedCount: 0, status: 1 })
    api.schoolInviteCodeRevoke.mockResolvedValue({ id: 90, status: 0 })
    api.schoolsPage.mockResolvedValue({ records: [{ id: 9, name: '南湖驾校' }, { id: 2, name: '兰剑驾校' }], total: 2 })
    api.coachOptions.mockResolvedValue([{ coachId: 2, schoolId: 9, nickname: '李志强', username: 'coach_102' }])
    api.rosterLearningStage.mockResolvedValue({})
    api.reportExportUsers.mockResolvedValue(new Blob(['csv']))
  })

  it('registers WsUserList name, renders role/enabled WsStatusBadge, and filters by all 4 roles & username resetting current=1', async () => {
    expect(UserList.name).toBe('WsUserList')

    const wrapper = mountPage()
    await flushPromises()

    expect(api.usersPage).toHaveBeenCalledWith({ current: 1, size: 10 })
    expect(wrapper.text()).toContain('账号管理')

    const badges = wrapper.findAll('[data-slot="ws-status-badge"]')
    expect(badges.map((b) => b.text())).toEqual(['教练', '启用', '管理员', '停用'])

    for (const role of ['ALL', 'ADMIN', 'SCHOOL', 'COACH', 'STUDENT']) {
      expect(wrapper.find(`[data-testid="role-filter-${role}"]`).exists()).toBe(true)
    }

    await wrapper.get('[data-testid="ws-pagination-next"]').trigger('click')
    await flushPromises()
    expect(api.usersPage).toHaveBeenLastCalledWith({ current: 2, size: 10 })

    await wrapper.get('[data-testid="role-filter-ADMIN"]').trigger('click')
    await flushPromises()
    expect(wrapper.vm.query.current).toBe(1)
    expect(api.usersPage).toHaveBeenLastCalledWith({ current: 1, size: 10, roleCode: 'ADMIN' })

    await wrapper.get('[data-testid="ws-pagination-next"]').trigger('click')
    await flushPromises()
    expect(wrapper.vm.query.current).toBe(2)

    await wrapper.get('[data-testid="user-search-input"]').setValue('alice')
    await wrapper.get('[data-testid="user-search-btn"]').trigger('click')
    await flushPromises()
    expect(wrapper.vm.query.current).toBe(1)
    expect(api.usersPage).toHaveBeenLastCalledWith({ current: 1, size: 10, roleCode: 'ADMIN', username: 'alice' })
  })

  it('resets coachForm and stuForm completely on every openCoach() and openStudent()', async () => {
    const wrapper = mountPage()
    await flushPromises()

    wrapper.vm.openCoach()
    Object.assign(wrapper.vm.coachForm, {
      schoolId: 3,
      username: 'old_coach',
      password: 'secret',
      phone: '13800138000',
      nickname: '旧教练',
      licenseNo: 'L-01',
      specialty: '科目二',
      intro: '旧简介',
    })
    wrapper.vm.coachDlg = false
    wrapper.vm.openCoach()

    expect(wrapper.vm.coachForm).toEqual({
      schoolId: 9,
      username: '',
      password: '',
      phone: '',
      nickname: '',
      licenseNo: '',
      specialty: '',
      intro: '',
    })

    wrapper.vm.openStudent()
    Object.assign(wrapper.vm.stuForm, {
      schoolId: 3,
      coachId: 12,
      username: 'old_stu',
      password: 'secret',
      phone: '13900139000',
      nickname: '旧学员',
      idCardNo: '420100199001011234',
    })
    wrapper.vm.stuDlg = false
    wrapper.vm.openStudent()

    expect(wrapper.vm.stuForm).toEqual({
      schoolId: 9,
      coachId: null,
      username: '',
      password: '',
      phone: '',
      nickname: '',
      idCardNo: '',
    })
  })

  it('suppresses duplicate ElMessage.error when interceptor already handled errors', async () => {
    const wrapper = mountPage()
    await flushPromises()

    const handled = Object.assign(new Error('已处理异常'), { __handledByInterceptor: true })
    api.userCreateCoach.mockRejectedValueOnce(handled)
    wrapper.vm.openCoach()
    wrapper.vm.coachForm.username = 'coach_err'
    wrapper.vm.coachForm.password = '123456'
    await wrapper.vm.saveCoach()

    api.userCreateStudent.mockRejectedValueOnce(handled)
    wrapper.vm.openStudent()
    wrapper.vm.stuForm.username = 'stu_err'
    wrapper.vm.stuForm.password = '123456'
    await wrapper.vm.saveStudent()

    api.reportExportUsers.mockRejectedValueOnce(handled)
    await wrapper.vm.exportUsers()

    expect(message.error).not.toHaveBeenCalled()
  })

  it('supports KeepAlive onActivated background refresh and guards against post-unmount updates', async () => {
    api.usersPage
      .mockResolvedValueOnce({ records: [{ id: 1, nickname: '初始账号', roleCode: 'COACH', status: 1 }], total: 1 })
      .mockResolvedValueOnce({ records: [{ id: 2, nickname: '后台更新账号', roleCode: 'STUDENT', status: 1 }], total: 1 })

    const activeView = ref('users')
    const OtherView = defineComponent({ name: 'OtherView', render: () => h('div', 'other') })
    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, null, {
            default: () =>
              activeView.value === 'users'
                ? h(UserList, { key: 'users' })
                : h(OtherView, { key: 'other' }),
          })
      },
    })

    const hostWrapper = mount(Host, { attachTo: document.body })
    await flushPromises()
    expect(hostWrapper.text()).toContain('初始账号')

    activeView.value = 'other'
    await nextTick()
    activeView.value = 'users'
    await nextTick()

    expect(hostWrapper.find('[data-slot="ws-table-skeleton-row"]').exists()).toBe(false)
    await flushPromises()
    expect(hostWrapper.text()).toContain('后台更新账号')

    const pending = deferred()
    api.usersPage.mockReturnValueOnce(pending.promise)
    const detached = mountPage()
    detached.unmount()
    pending.resolve({ records: [{ id: 9, nickname: '卸载后数据' }], total: 1 })
    await flushPromises()
    expect(detached.vm.table.records).toEqual([])
  })

  it('wires user status toggle for ADMIN, student stage adjustment, school/coach selectors, client validation, and hides ADMIN/SCHOOL chips for SCHOOL (DEF-05 / DEF-11 / SCHOOL-UX-03)', async () => {
    api.usersPage.mockResolvedValue({
      records: [
        { id: 521, nickname: '金萱', username: 'student_521', roleCode: 'STUDENT', schoolId: 9, status: 1, studentRowId: 21, learningStage: 2 },
        { id: 999, nickname: '当前管理员', username: 'admin', roleCode: 'ADMIN', schoolId: null, status: 1 },
      ],
      total: 2,
    })

    const wrapper = mountPage()
    await flushPromises()

    // Admin cannot disable self, can toggle other user
    expect(wrapper.get('[data-testid="user-toggle-status-999"]').element.disabled).toBe(true)
    await wrapper.get('[data-testid="user-toggle-status-521"]').trigger('click')
    await flushPromises()
    await nextTick()
    document.body.querySelector('[data-testid="ws-confirm-submit"]').click()
    await flushPromises()
    expect(api.userStatus).toHaveBeenCalledWith(521, 0)

    // Adjust student learning stage from UserList
    await wrapper.get('[data-testid="user-stage-edit-521"]').trigger('click')
    await flushPromises()
    await nextTick()
    wrapper.vm.stageForm.stage = 3
    await wrapper.vm.saveStudentStage()
    await flushPromises()
    expect(api.rosterLearningStage).toHaveBeenCalledWith(21, 3)

    // Empty submit blocked client-side
    wrapper.vm.openCoach()
    await flushPromises()
    await wrapper.vm.saveCoach()
    expect(api.userCreateCoach).not.toHaveBeenCalled()
    expect(message.warning).toHaveBeenCalledWith(expect.stringContaining('用户名'))
    expect(api.schoolsPage).toHaveBeenCalled()
    wrapper.vm.coachDlg = false

    // Student modal loads coachOptions
    wrapper.vm.openStudent()
    await flushPromises()
    expect(api.coachOptions).toHaveBeenCalled()
    wrapper.vm.stuDlg = false

    // SCHOOL hides ADMIN & SCHOOL role filter chips and cannot toggle user status
    store.isAdmin = false
    store.isSchool = true
    store.user = { id: 1, schoolId: 1, roleCode: 'SCHOOL' }
    await nextTick()
    expect(wrapper.find('[data-testid="role-filter-ADMIN"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="role-filter-SCHOOL"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="role-filter-COACH"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="role-filter-STUDENT"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="user-toggle-status-521"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="user-stage-edit-521"]').exists()).toBe(true)
  })

  it('filters pending coaches, submits coach audit decisions, and manages school invite codes in drawer (AC-S1-03)', async () => {
    store.isAdmin = false
    store.isSchool = true
    store.user = { id: 10, schoolId: 9, roleCode: 'SCHOOL' }
    api.usersPage.mockResolvedValue({
      records: [
        {
          id: 71,
          coachId: 171,
          nickname: '待审教练',
          username: 'coach_pending_1',
          roleCode: 'COACH',
          schoolId: 9,
          status: 0,
          auditStatus: 'PENDING_REVIEW',
        },
      ],
      total: 1,
    })
    api.schoolInviteCodes.mockResolvedValue([
      { id: 88, schoolId: 9, code: 'NH2026AB', maxUses: 20, usedCount: 3, status: 1, expiresAt: null },
    ])

    const wrapper = mountPage()
    await flushPromises()

    await wrapper.get('[data-testid="filter-pending-coaches"]').trigger('click')
    await flushPromises()
    expect(api.usersPage).toHaveBeenLastCalledWith({
      current: 1,
      size: 10,
      roleCode: 'COACH',
      auditStatus: 'PENDING_REVIEW',
    })

    expect(wrapper.get('[data-testid="coach-audit-badge-71"]').text()).toBe('待审核')
    await wrapper.get('[data-testid="coach-audit-btn-71"]').trigger('click')
    await flushPromises()
    wrapper.vm.coachAuditForm.decision = 'APPROVE'
    wrapper.vm.coachAuditForm.remark = '本校在职教练确认'
    await wrapper.vm.submitCoachAudit()
    await flushPromises()
    expect(api.coachAudit).toHaveBeenCalledWith(171, {
      decision: 'APPROVE',
      remark: '本校在职教练确认',
    })

    // Open invite code drawer, create & revoke
    await wrapper.vm.openInviteDrawer()
    await flushPromises()
    expect(api.schoolInviteCodes).toHaveBeenCalled()
    expect(wrapper.vm.inviteCodes[0].code).toBe('NH2026AB')

    await wrapper.vm.createInviteCode()
    await flushPromises()
    expect(api.schoolInviteCodeCreate).toHaveBeenCalledWith({ maxUses: 20, expireDays: 30 })

    await wrapper.vm.revokeInviteCode({ id: 88 })
    await flushPromises()
    expect(api.schoolInviteCodeRevoke).toHaveBeenCalledWith(88)
  })
})

import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { KeepAlive, defineComponent, h, nextTick, reactive, ref } from 'vue'
import AppointmentList from './AppointmentList.vue'

const { api, message, store } = vi.hoisted(() => ({
  api: {
    appointmentsPage: vi.fn(),
    appointmentCreate: vi.fn(),
    appointmentStatus: vi.fn(),
    coachOptions: vi.fn(),
    reportExportAppointments: vi.fn(),
  },
  message: { error: vi.fn(), success: vi.fn() },
  store: { isStudent: true, isCoach: false, isSchool: false, isAdmin: false },
}))

function deferred() {
  let resolve
  let reject
  const promise = new Promise((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

vi.mock('@/api/biz', () => api)
vi.mock('element-plus', async (importOriginal) => ({ ...(await importOriginal()), ElMessage: message }))
vi.mock('@/stores/user', () => ({ useUserStore: () => reactive(store) }))
vi.mock('@/utils/download', () => ({ downloadBlob: vi.fn() }))

afterEach(() => {
  document.body.innerHTML = ''
})

enableAutoUnmount(afterEach)

const stubs = {
  RoleAgentShortcut: {
    props: ['suggestion'],
    template: '<button data-testid="role-agent-shortcut" :data-analysis-type="suggestion?.analysisType">{{ suggestion?.label || "智能分析" }}</button>',
  },
}

function mountPage() {
  return mount(AppointmentList, { attachTo: document.body, global: { stubs } })
}

beforeEach(() => {
  vi.clearAllMocks()
  Object.assign(store, { isStudent: true, isCoach: false, isSchool: false, isAdmin: false })
  api.appointmentsPage.mockResolvedValue({ records: [{ id: 1, status: 'BOOKED' }], total: 1 })
  api.coachOptions.mockResolvedValue([{ coachId: 7, nickname: '教练' }])
  api.appointmentCreate.mockResolvedValue({})
  api.appointmentStatus.mockResolvedValue({})
})

describe('AppointmentList', () => {
  it('keeps the table and exposes a retry button when loading appointments fails', async () => {
    api.appointmentsPage.mockRejectedValueOnce(new Error('网络错误'))
    const wrapper = mountPage()

    await flushPromises()

    expect(wrapper.get('[data-testid="appointment-table"]')).toBeTruthy()
    expect(wrapper.get('[data-testid="appointments-retry"]')).toBeTruthy()
    await wrapper.get('[data-testid="appointments-retry"]').trigger('click')
    await flushPromises()
    expect(api.appointmentsPage).toHaveBeenCalledTimes(2)
    expect(wrapper.find('[data-testid="appointments-retry"]').exists()).toBe(false)
  })

  it('shows coach loading errors inside the dialog without discarding form content', async () => {
    api.coachOptions.mockRejectedValueOnce(new Error('教练加载失败'))
    const wrapper = mountPage()
    await flushPromises()
    await wrapper.vm.openDlg()
    wrapper.vm.form.remark = '保留内容'
    await flushPromises()

    expect(document.body.querySelector('[data-testid="coach-options-retry"]')).toBeTruthy()
    expect(wrapper.vm.dlg).toBe(true)
    expect(wrapper.vm.form.remark).toBe('保留内容')
  })

  it('prevents duplicate appointment submissions and reports failures', async () => {
    let resolveCreate
    api.appointmentCreate.mockReturnValueOnce(new Promise((resolve) => { resolveCreate = resolve }))
    const wrapper = mountPage()
    await flushPromises()
    wrapper.vm.dlg = true
    wrapper.vm.form.coachId = 7
    wrapper.vm.form.appointmentTime = '2026-09-06 10:00:00'

    const first = wrapper.vm.saveAppt()
    const second = wrapper.vm.saveAppt()
    expect(api.appointmentCreate).toHaveBeenCalledTimes(1)
    resolveCreate({})
    await Promise.all([first, second])

    api.appointmentCreate.mockRejectedValueOnce(new Error('创建失败'))
    await wrapper.vm.saveAppt()
    expect(message.error).toHaveBeenCalledWith('创建失败')
    expect(wrapper.vm.submitting).toBe(false)
  })

  it('only enables legal appointment status transitions', async () => {
    const wrapper = mountPage()
    await flushPromises()
    store.isStudent = false
    await wrapper.vm.$nextTick()
    wrapper.vm.table.records = [
      { id: 1, status: 'BOOKED' },
      { id: 2, status: 'CANCELLED' },
    ]
    await wrapper.vm.$nextTick()

    expect(wrapper.vm.canChangeStatus(wrapper.vm.table.records[0], 'CHECKED_IN')).toBe(true)
    expect(wrapper.vm.canChangeStatus(wrapper.vm.table.records[1], 'COMPLETED')).toBe(false)
    expect(api.appointmentStatus).not.toHaveBeenCalled()
  })

  it('shows pending status loading on the target action, disables the row, and reports failure', async () => {
    store.isStudent = false
    const wrapper = mountPage()
    await flushPromises()
    const row = wrapper.vm.table.records[0]
    let rejectStatus
    api.appointmentStatus.mockReturnValueOnce(new Promise((_, reject) => { rejectStatus = reject }))

    const request = wrapper.vm.chg(row, 'CHECKED_IN')
    await wrapper.vm.$nextTick()

    expect(wrapper.get('[data-testid="status-1-CHECKED_IN"]').attributes('data-loading')).toBe('true')
    expect(wrapper.get('[data-testid="status-1-COMPLETED"]').element.disabled).toBe(true)

    rejectStatus(new Error('状态更新失败'))
    await request
    await flushPromises()

    expect(message.error).toHaveBeenCalledWith('状态更新失败')
    expect(wrapper.get('[data-testid="status-1-CHECKED_IN"]').attributes('data-loading')).toBe('false')
  })
})

describe('AppointmentList Precision Zinc Studio workspace (WsAppointmentList)', () => {
  const wsStubs = {
    RoleAgentShortcut: {
      props: ['suggestion'],
      template: '<button data-testid="role-agent-shortcut" :data-analysis-type="suggestion?.analysisType">{{ suggestion?.label || "智能分析" }}</button>',
    },
  }

  function mountWs() {
    return mount(AppointmentList, { attachTo: document.body, global: { stubs: wsStubs } })
  }

  beforeEach(() => {
    vi.clearAllMocks()
    Object.assign(store, { isStudent: false, isCoach: true, isSchool: false, isAdmin: false })
    api.appointmentsPage.mockResolvedValue({
      records: [
        { id: 1, studentNickname: '张学员', coachNickname: '李教练', subjectType: 'SUBJECT2', appointmentTime: '2026-12-20 09:00:00', status: 'BOOKED' },
        { id: 2, studentNickname: '王学员', coachNickname: '李教练', subjectType: 'SUBJECT3', appointmentTime: '2026-12-20 10:00:00', status: 'CHECKED_IN' },
        { id: 3, studentNickname: '赵学员', coachNickname: '李教练', subjectType: 'SUBJECT2', appointmentTime: '2026-12-20 11:00:00', status: 'COMPLETED' },
        { id: 4, studentNickname: '周学员', coachNickname: '李教练', subjectType: 'SUBJECT3', appointmentTime: '2026-12-20 14:00:00', status: 'CANCELLED' },
      ],
      total: 25,
    })
    api.coachOptions.mockResolvedValue([{ coachId: 7, nickname: '李教练', specialty: '科目二' }])
    api.appointmentCreate.mockResolvedValue({})
    api.appointmentStatus.mockResolvedValue({})
    api.reportExportAppointments.mockResolvedValue(new Blob(['csv']))
  })

  it('registers WsAppointmentList name, renders RoleAgentShortcut, WsStatusBadge, WsErrorBanner above WsDataTable, and server status filters', async () => {
    expect(AppointmentList.name).toBe('WsAppointmentList')

    const wrapper = mountWs()
    await flushPromises()

    expect(api.appointmentsPage).toHaveBeenCalledWith({ current: 1, size: 10 })
    expect(wrapper.get('[data-testid="role-agent-shortcut"]').attributes('data-analysis-type')).toBe('TEACHING_PLAN')
    expect(wrapper.findAll('[data-slot="ws-status-badge"]').map((b) => b.text())).toEqual([
      '科目二', '已预约',
      '科目三', '已签到',
      '科目二', '已完成',
      '科目三', '已取消',
    ])

    for (const key of ['ALL', 'BOOKED', 'CHECKED_IN', 'COMPLETED', 'CANCELLED']) {
      expect(wrapper.find(`[data-testid="status-filter-${key}"]`).exists()).toBe(true)
    }

    await wrapper.get('[data-testid="ws-pagination-next"]').trigger('click')
    await flushPromises()
    expect(api.appointmentsPage).toHaveBeenLastCalledWith({ current: 2, size: 10 })

    await wrapper.get('[data-testid="status-filter-CHECKED_IN"]').trigger('click')
    await flushPromises()
    expect(wrapper.vm.query.current).toBe(1)
    expect(api.appointmentsPage).toHaveBeenLastCalledWith({ current: 1, size: 10, status: 'CHECKED_IN' })

    api.appointmentsPage.mockRejectedValueOnce(new Error('预约加载异常'))
    await wrapper.vm.load()
    await flushPromises()
    const errorEl = wrapper.get('[data-testid="appointments-error"]').element
    const tableEl = wrapper.get('[data-testid="appointment-table"]').element
    expect(Boolean(errorEl.compareDocumentPosition(tableEl) & Node.DOCUMENT_POSITION_FOLLOWING)).toBe(true)
  })

  it('enforces legal transition button disabling across BOOKED, CHECKED_IN, COMPLETED, and CANCELLED rows', async () => {
    const wrapper = mountWs()
    await flushPromises()

    expect(wrapper.get('[data-testid="status-1-CHECKED_IN"]').element.disabled).toBe(false)
    expect(wrapper.get('[data-testid="status-1-COMPLETED"]').element.disabled).toBe(false)
    expect(wrapper.get('[data-testid="status-1-CANCELLED"]').element.disabled).toBe(false)

    expect(wrapper.get('[data-testid="status-2-CHECKED_IN"]').element.disabled).toBe(true)
    expect(wrapper.get('[data-testid="status-2-COMPLETED"]').element.disabled).toBe(false)
    expect(wrapper.get('[data-testid="status-2-CANCELLED"]').element.disabled).toBe(false)

    for (const rowId of [3, 4]) {
      for (const target of ['CHECKED_IN', 'COMPLETED', 'CANCELLED']) {
        expect(wrapper.get(`[data-testid="status-${rowId}-${target}"]`).element.disabled).toBe(true)
      }
    }
  })

  it('guards against out-of-order responses (latestLoadId) and post-unmount writes (disposed)', async () => {
    const requests = []
    api.appointmentsPage.mockImplementation(() => new Promise((resolve, reject) => requests.push({ resolve, reject })))
    const wrapper = mountWs()
    await flushPromises()

    const refresh = wrapper.vm.load()
    requests[1].resolve({ records: [{ id: 9, studentNickname: '最新预约', status: 'BOOKED' }], total: 1 })
    await flushPromises()
    requests[0].resolve({ records: [{ id: 8, studentNickname: '陈旧预约', status: 'BOOKED' }], total: 1 })
    await refresh
    await flushPromises()

    expect(wrapper.vm.table.records[0].studentNickname).toBe('最新预约')
    expect(wrapper.vm.loading).toBe(false)

    const lateResolve = deferred()
    api.appointmentsPage.mockReturnValueOnce(lateResolve.promise)
    const detached = mountWs()
    detached.unmount()
    lateResolve.resolve({ records: [{ id: 99, studentNickname: '卸载后预约' }], total: 1 })
    await flushPromises()
    expect(detached.vm.table.records).toEqual([])
    expect(detached.vm.loadError).toBe('')

    const lateReject = deferred()
    api.appointmentsPage.mockReturnValueOnce(lateReject.promise)
    const detached2 = mountWs()
    detached2.unmount()
    lateReject.reject(new Error('卸载后错误'))
    await flushPromises()
    expect(detached2.vm.loadError).toBe('')
  })

  it('shows coachLoading in booking Dialog, resets form on openDlg(), suppresses handled errors, and supports KeepAlive refresh', async () => {
    Object.assign(store, { isStudent: true, isCoach: false, isSchool: false, isAdmin: false })
    const coachReq = deferred()
    api.coachOptions.mockReturnValueOnce(coachReq.promise)

    const wrapper = mountWs()
    await flushPromises()

    wrapper.vm.form.remark = '上次残留备注'
    wrapper.vm.form.coachId = 99
    const openPromise = wrapper.vm.openDlg()
    await nextTick()
    expect(wrapper.vm.coachLoading).toBe(true)
    expect(wrapper.vm.form).toEqual({
      coachId: null,
      subjectType: 'SUBJECT2',
      appointmentTime: '',
      remark: '',
    })
    expect(document.body.querySelector('[data-testid="coach-loading-indicator"]')).toBeTruthy()
    coachReq.resolve([{ coachId: 7, nickname: '李教练', specialty: '科目二' }])
    await openPromise
    expect(wrapper.vm.coachLoading).toBe(false)

    const handled = Object.assign(new Error('拦截器已提示'), { __handledByInterceptor: true })
    api.appointmentCreate.mockRejectedValueOnce(handled)
    wrapper.vm.form.coachId = 7
    wrapper.vm.form.appointmentTime = '2026-12-22 10:00:00'
    await wrapper.vm.saveAppt()

    Object.assign(store, { isStudent: false, isCoach: true })
    api.appointmentStatus.mockRejectedValueOnce(handled)
    await wrapper.vm.chg({ id: 1, status: 'BOOKED' }, 'CHECKED_IN')

    Object.assign(store, { isCoach: false, isSchool: true })
    api.reportExportAppointments.mockRejectedValueOnce(handled)
    await wrapper.vm.exportAppointments()
    expect(message.error).not.toHaveBeenCalled()

    api.appointmentsPage
      .mockResolvedValueOnce({ records: [{ id: 1, studentNickname: '初始预约', status: 'BOOKED' }], total: 1 })
      .mockResolvedValueOnce({ records: [{ id: 2, studentNickname: '后台更新预约', status: 'CHECKED_IN' }], total: 1 })

    const activeView = ref('appointments')
    const OtherView = defineComponent({ name: 'OtherView', render: () => h('div', 'other') })
    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, null, {
            default: () =>
              activeView.value === 'appointments'
                ? h(AppointmentList, { key: 'appointments' })
                : h(OtherView, { key: 'other' }),
          })
      },
    })

    const hostWrapper = mount(Host, { attachTo: document.body, global: { stubs: wsStubs } })
    await flushPromises()
    expect(hostWrapper.text()).toContain('初始预约')

    activeView.value = 'other'
    await nextTick()
    activeView.value = 'appointments'
    await nextTick()

    expect(hostWrapper.find('[data-slot="ws-table-skeleton-row"]').exists()).toBe(false)
    await flushPromises()
    expect(hostWrapper.text()).toContain('后台更新预约')
  })

  it('keeps el-date-picker popper inside DialogContent and shows empty-options feedback when no coaches exist', async () => {
    Object.assign(store, { isStudent: true, isCoach: false, isSchool: false, isAdmin: false })
    api.coachOptions.mockResolvedValueOnce([])

    const wrapper = mountWs()
    await flushPromises()

    await wrapper.vm.openDlg()
    await flushPromises()
    await nextTick()
    await nextTick()

    const dialogContent = document.body.querySelector('[data-slot="dialog-content"]')
    expect(dialogContent).toBeTruthy()
    expect(dialogContent.className).toContain('overflow-visible')
    expect(dialogContent.querySelector('[role="group"][aria-label="练习科目"]')).toBeTruthy()

    const popperHost = dialogContent.querySelector('[data-testid="appointment-date-popper-host"]')
    expect(popperHost).toBeTruthy()
    const poppers = Array.from(document.body.querySelectorAll('.el-picker__popper'))
    expect(poppers.length).toBeGreaterThanOrEqual(1)
    for (const popper of poppers) {
      expect(dialogContent.contains(popper)).toBe(true)
      expect(popperHost.contains(popper)).toBe(true)
    }

    const trigger = dialogContent.querySelector('[data-testid="appointment-field-coachId"]')
    trigger.dispatchEvent(new KeyboardEvent('keydown', { key: 'Enter', bubbles: true }))
    await flushPromises()
    await nextTick()

    const emptyRow = document.body.querySelector('[data-testid="appointment-coach-empty"]')
    expect(emptyRow).toBeTruthy()
    expect(emptyRow.textContent).toContain('暂无可选教练')
  })
})

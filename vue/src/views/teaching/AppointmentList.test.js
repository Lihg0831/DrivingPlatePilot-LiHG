import { describe, expect, it, beforeEach, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import { inject, provide } from 'vue'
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

vi.mock('@/api/biz', () => api)
vi.mock('element-plus', async (importOriginal) => ({ ...(await importOriginal()), ElMessage: message }))
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('@/utils/labelMaps', () => ({ formatStatus: (value) => value, formatSubject: (value) => value }))
vi.mock('@/utils/download', () => ({ downloadBlob: vi.fn() }))

const stubs = {
  RoleAgentShortcut: true,
  'el-card': { template: '<div><slot name="header" /><slot /></div>' },
  'el-table': {
    props: ['data'],
    setup(props) {
      provide('testTableData', props)
    },
    template: '<div data-testid="table"><slot /></div>',
  },
  'el-table-column': {
    setup() {
      return { tableData: inject('testTableData') }
    },
    template: '<div v-for="row in tableData.data"><slot name="default" :row="row" /></div>',
  },
  'el-pagination': true,
  'el-dialog': { template: '<div v-if="modelValue"><slot /><slot name="footer" /></div>', props: ['modelValue'] },
  'el-form': { template: '<form><slot /></form>' },
  'el-form-item': { template: '<div><slot /></div>' },
  'el-select': { template: '<select><slot /></select>' },
  'el-option': { template: '<option />' },
  'el-date-picker': true,
  'el-input': true,
  'el-button': {
    inheritAttrs: false,
    props: { loading: Boolean, disabled: Boolean },
    template: '<button :data-testid="$attrs[\'data-testid\']" :disabled="disabled" :loading="loading" @click="$emit(\'click\')"><slot /></button>',
  },
}

function mountPage() {
  return mount(AppointmentList, { global: { stubs } })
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

    expect(wrapper.get('[data-testid="table"]')).toBeTruthy()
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

    expect(wrapper.get('[data-testid="coach-options-retry"]')).toBeTruthy()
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

    expect(wrapper.get('[data-testid="status-1-CHECKED_IN"]').attributes('loading')).toBe('true')
    expect(wrapper.get('[data-testid="status-1-COMPLETED"]').element.disabled).toBe(true)

    rejectStatus(new Error('状态更新失败'))
    await request
    await flushPromises()

    expect(message.error).toHaveBeenCalledWith('状态更新失败')
    expect(wrapper.get('[data-testid="status-1-CHECKED_IN"]').attributes('loading')).toBe('false')
  })
})

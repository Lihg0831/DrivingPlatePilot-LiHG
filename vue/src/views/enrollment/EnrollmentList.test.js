import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import EnrollmentList from './EnrollmentList.vue'

const api = vi.hoisted(() => ({
  enrollmentsPage: vi.fn(),
  enrollmentCreate: vi.fn(),
  enrollmentStatus: vi.fn(),
  reportExportEnrollments: vi.fn(),
}))
const message = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn() }))

function deferred() {
  let resolve
  let reject
  const promise = new Promise((promiseResolve, promiseReject) => {
    resolve = promiseResolve
    reject = promiseReject
  })
  return { promise, resolve, reject }
}

vi.mock('@/api/biz', () => api)
vi.mock('@/stores/user', () => ({ useUserStore: () => ({ isAdmin: true, isSchool: false, user: { schoolId: 9 } }) }))
vi.mock('element-plus', async (importOriginal) => ({ ...(await importOriginal()), ElMessage: message }))

const stubs = {
  RoleAgentShortcut: true,
  ElCard: { template: '<section><slot name="header" /><slot /></section>' },
  ElButton: { props: ['loading', 'disabled'], emits: ['click'], template: '<button :data-loading="loading" :disabled="disabled" @click="$emit(\'click\')"><slot /></button>' },
  ElTable: { props: ['data'], template: '<div><span v-for="row in data" :key="row.applicantName">{{ row.applicantName }}</span><slot /></div>' },
  ElTableColumn: true,
  ElPagination: true,
  ElAlert: { props: ['title'], template: '<div>{{ title }}<slot /></div>' },
  ElDialog: { props: ['modelValue'], template: '<div v-if="modelValue" role="dialog"><slot /><slot name="footer" /></div>' },
  ElForm: { template: '<form><slot /></form>' },
  ElFormItem: { template: '<div><slot /></div>' },
  ElInput: true,
  ElInputNumber: true,
}
const tableStubs = { ...stubs }
delete tableStubs.ElTable
delete tableStubs.ElTableColumn

describe('EnrollmentList resilience', () => {
  enableAutoUnmount(afterEach)
  beforeEach(() => {
    vi.clearAllMocks()
    api.enrollmentsPage.mockResolvedValue({ records: [], total: 0 })
  })

  it('keeps the page usable and recovers after a failed enrollment request', async () => {
    api.enrollmentsPage.mockRejectedValueOnce(new Error('招生服务暂时不可用')).mockResolvedValueOnce({ records: [{ applicantName: '王线索' }], total: 1 })
    const wrapper = mount(EnrollmentList, { global: { stubs } })
    await flushPromises()
    await nextTick()

    expect(wrapper.text()).toContain('招生管理')
    expect(wrapper.text()).toContain('招生服务暂时不可用')
    expect(wrapper.get('[data-testid="enrollment-retry"]').exists()).toBe(true)

    await wrapper.get('[data-testid="enrollment-retry"]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).not.toContain('招生服务暂时不可用')
    expect(wrapper.text()).toContain('王线索')
  })

  it('keeps form data and reports a failed lead creation while preventing duplicate saves', async () => {
    const create = deferred()
    api.enrollmentCreate.mockReturnValue(create.promise)
    const wrapper = mount(EnrollmentList, { global: { stubs } })
    await flushPromises()
    wrapper.vm.dlg = true
    Object.assign(wrapper.vm.form, { applicantName: '张三', phone: '13800000000' })
    await nextTick()
    const save = wrapper.findAll('button').find((button) => button.text() === '保存')
    const request = save.trigger('click')
    await flushPromises()

    expect(save.attributes('data-loading')).toBe('true')
    expect(wrapper.vm.form.applicantName).toBe('张三')
    expect(wrapper.vm.form.phone).toBe('13800000000')
    expect(api.enrollmentCreate).toHaveBeenCalledTimes(1)

    await save.trigger('click')
    expect(api.enrollmentCreate).toHaveBeenCalledTimes(1)
    create.resolve()
    await request
    await flushPromises()
    expect(wrapper.vm.saveLoading).toBe(false)
  })

  it('waits for a queued list refresh after creating a lead', async () => {
    const requests = []
    api.enrollmentsPage.mockImplementation(() => new Promise((resolve) => requests.push(resolve)))
    api.enrollmentCreate.mockResolvedValue({})
    const wrapper = mount(EnrollmentList, { global: { stubs } })
    wrapper.vm.dlg = true
    wrapper.vm.form.applicantName = '张三'
    const save = wrapper.vm.save()

    await flushPromises()
    expect(api.enrollmentsPage).toHaveBeenCalledTimes(2)
    requests[0]({ records: [{ applicantName: '旧线索' }], total: 1 })
    await flushPromises()

    expect(api.enrollmentsPage).toHaveBeenCalledTimes(2)
    requests[1]({ records: [{ applicantName: '新线索' }], total: 1 })
    await save
    await flushPromises()

    expect(wrapper.text()).toContain('新线索')
    expect(wrapper.text()).not.toContain('旧线索')
    expect(wrapper.vm.saveLoading).toBe(false)
  })

  it('tracks status loading by row and status and releases it after refresh', async () => {
    api.enrollmentsPage.mockResolvedValue({ records: [{ id: 3, applicantName: '张三', status: 'PENDING' }], total: 1 })
    const status = deferred()
    api.enrollmentStatus.mockReturnValue(status.promise)
    const wrapper = mount(EnrollmentList, { global: { stubs: tableStubs } })
    await flushPromises()

    const approve = wrapper.findAll('button').find((button) => button.text() === '通过')
    const reject = wrapper.findAll('button').find((button) => button.text() === '拒绝')
    const statusRequest = approve.trigger('click')
    await flushPromises()

    expect(approve.attributes('data-loading')).toBe('true')
    expect(reject.attributes('disabled')).toBeDefined()

    status.resolve()
    await statusRequest
    await flushPromises()
    expect(approve.attributes('data-loading')).toBe('false')
    expect(reject.attributes('disabled')).toBeUndefined()
    expect(api.enrollmentsPage).toHaveBeenCalledTimes(2)
  })

  it('prevents a second status action while the first row/status request is pending', async () => {
    api.enrollmentsPage.mockResolvedValue({ records: [{ id: 3, applicantName: '张三', status: 'PENDING' }], total: 1 })
    const status = deferred()
    api.enrollmentStatus.mockReturnValue(status.promise)
    const wrapper = mount(EnrollmentList, { global: { stubs: tableStubs } })
    await flushPromises()

    const approve = wrapper.findAll('button').find((button) => button.text() === '通过')
    const reject = wrapper.findAll('button').find((button) => button.text() === '拒绝')
    await approve.trigger('click')

    await flushPromises()
    expect(api.enrollmentStatus).toHaveBeenCalledTimes(1)
    expect(approve.attributes('data-loading')).toBe('true')
    expect(reject.attributes('disabled')).toBeDefined()

    status.resolve()
    await flushPromises()
    expect(approve.attributes('data-loading')).toBe('false')
  })

  it('reports lead creation and status update failures without an unhandled rejection', async () => {
    api.enrollmentCreate.mockRejectedValueOnce(new Error('保存失败'))
    api.enrollmentStatus.mockRejectedValueOnce(new Error('状态更新失败'))
    const wrapper = mount(EnrollmentList, { global: { stubs } })
    await flushPromises()
    wrapper.vm.dlg = true
    wrapper.vm.form.applicantName = '张三'

    await expect(wrapper.vm.save()).resolves.toBeUndefined()
    expect(message.error).toHaveBeenCalledWith('保存失败')
    expect(wrapper.vm.dlg).toBe(true)
    expect(wrapper.vm.form.applicantName).toBe('张三')

    await expect(wrapper.vm.setStatus({ id: 3 }, 'APPROVED')).resolves.toBeUndefined()
    expect(message.error).toHaveBeenCalledWith('状态更新失败')
  })
})

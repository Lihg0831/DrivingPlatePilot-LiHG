import { DOMWrapper, enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { KeepAlive, defineComponent, h, nextTick, reactive, ref } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import EnrollmentList from './EnrollmentList.vue'

const api = vi.hoisted(() => ({
  enrollmentsPage: vi.fn(),
  enrollmentCreate: vi.fn(),
  enrollmentStatus: vi.fn(),
  reportExportEnrollments: vi.fn(),
}))
const message = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn(), warning: vi.fn() }))
const store = reactive({ isAdmin: true, isSchool: false, user: { schoolId: 9, roleCode: 'ADMIN' } })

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
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('@/utils/download', () => ({ downloadBlob: vi.fn() }))
vi.mock('element-plus', async (importOriginal) => ({ ...(await importOriginal()), ElMessage: message }))

const stubs = {
  RoleAgentShortcut: {
    props: ['suggestion'],
    template: '<button data-testid="role-agent-shortcut" :data-analysis-type="suggestion?.analysisType">{{ suggestion?.label || "智能分析" }}</button>',
  },
}

afterEach(() => {
  document.body.innerHTML = ''
})

enableAutoUnmount(afterEach)

function mountPage() {
  return mount(EnrollmentList, { attachTo: document.body, global: { stubs } })
}

describe('EnrollmentList resilience', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    store.isAdmin = true
    store.isSchool = false
    store.user = { schoolId: 9, roleCode: 'ADMIN' }
    api.enrollmentsPage.mockResolvedValue({ records: [], total: 0 })
  })

  it('keeps the page usable and recovers after a failed enrollment request', async () => {
    api.enrollmentsPage.mockRejectedValueOnce(new Error('招生服务暂时不可用')).mockResolvedValueOnce({ records: [{ applicantName: '王线索' }], total: 1 })
    const wrapper = mountPage()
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
    const wrapper = mountPage()
    await flushPromises()
    wrapper.vm.dlg = true
    Object.assign(wrapper.vm.form, { applicantName: '张三', phone: '13800000000' })
    await flushPromises()
    await nextTick()
    const save = new DOMWrapper(document.body.querySelector('[data-testid="enrollment-save-btn"]'))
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
    const wrapper = mountPage()
    wrapper.vm.dlg = true
    wrapper.vm.form.applicantName = '张三'
    wrapper.vm.form.phone = '13800000001'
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
    const wrapper = mountPage()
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
    const wrapper = mountPage()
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
    const wrapper = mountPage()
    await flushPromises()
    wrapper.vm.dlg = true
    wrapper.vm.form.applicantName = '张三'
    wrapper.vm.form.phone = '13800000001'

    await expect(wrapper.vm.save()).resolves.toBeUndefined()
    expect(message.error).toHaveBeenCalledWith('保存失败')
    expect(wrapper.vm.dlg).toBe(true)
    expect(wrapper.vm.form.applicantName).toBe('张三')

    await expect(wrapper.vm.setStatus({ id: 3 }, 'APPROVED')).resolves.toBeUndefined()
    expect(message.error).toHaveBeenCalledWith('状态更新失败')
  })
})

describe('EnrollmentList Precision Zinc Studio workspace (WsEnrollmentList)', () => {
  const wsStubs = {
    RoleAgentShortcut: {
      props: ['suggestion'],
      template: '<button data-testid="role-agent-shortcut" :data-analysis-type="suggestion?.analysisType">{{ suggestion?.label || "智能分析" }}</button>',
    },
  }

  function mountWs() {
    return mount(EnrollmentList, { attachTo: document.body, global: { stubs: wsStubs } })
  }

  beforeEach(() => {
    vi.clearAllMocks()
    store.isAdmin = true
    store.isSchool = false
    store.user = { schoolId: 9, roleCode: 'ADMIN' }
    api.enrollmentsPage.mockResolvedValue({
      records: [
        { id: 1, applicantName: '待审学员', phone: '13800000001', source: '官网', status: 'PENDING', createTime: '2026-12-01 10:00:00' },
        { id: 2, applicantName: '已过学员', phone: '13800000002', source: '门店', status: 'APPROVED', createTime: '2026-12-01 11:00:00' },
        { id: 3, applicantName: '已拒学员', phone: '13800000003', source: '抖音', status: 'REJECTED', createTime: '2026-12-01 12:00:00' },
      ],
      total: 25,
    })
    api.enrollmentCreate.mockResolvedValue({})
    api.enrollmentStatus.mockResolvedValue({})
    api.reportExportEnrollments.mockResolvedValue(new Blob(['csv']))
  })

  it('registers WsEnrollmentList name, renders RoleAgentShortcut, WsStatusBadge, and filters by server status resetting current=1', async () => {
    expect(EnrollmentList.name).toBe('WsEnrollmentList')

    const wrapper = mountWs()
    await flushPromises()

    expect(api.enrollmentsPage).toHaveBeenCalledWith({ current: 1, size: 10 })
    expect(wrapper.get('[data-testid="role-agent-shortcut"]').attributes('data-analysis-type')).toBe('PLATFORM_PULSE')
    expect(wrapper.findAll('[data-slot="ws-status-badge"]').map((b) => b.text())).toEqual(['待审核', '已通过', '已拒绝'])

    for (const key of ['ALL', 'PENDING', 'APPROVED', 'REJECTED']) {
      expect(wrapper.find(`[data-testid="status-filter-${key}"]`).exists()).toBe(true)
    }

    await wrapper.get('[data-testid="ws-pagination-next"]').trigger('click')
    await flushPromises()
    expect(api.enrollmentsPage).toHaveBeenLastCalledWith({ current: 2, size: 10 })

    await wrapper.get('[data-testid="status-filter-PENDING"]').trigger('click')
    await flushPromises()
    expect(wrapper.vm.query.current).toBe(1)
    expect(api.enrollmentsPage).toHaveBeenLastCalledWith({ current: 1, size: 10, status: 'PENDING' })

    store.isAdmin = false
    store.isSchool = true
    store.user = { schoolId: 7, roleCode: 'SCHOOL' }
    await nextTick()
    expect(wrapper.get('[data-testid="role-agent-shortcut"]').attributes('data-analysis-type')).toBe('OPERATIONS_PULSE')
  })

  it('disables approve and reject actions on terminal rows (APPROVED/REJECTED) while preserving data-loading on PENDING rows', async () => {
    const wrapper = mountWs()
    await flushPromises()

    expect(wrapper.get('[data-testid="enrollment-approve-1"]').attributes('disabled')).toBeUndefined()
    expect(wrapper.get('[data-testid="enrollment-reject-1"]').attributes('disabled')).toBeUndefined()
    expect(wrapper.get('[data-testid="enrollment-approve-2"]').attributes('disabled')).toBeDefined()
    expect(wrapper.get('[data-testid="enrollment-reject-2"]').attributes('disabled')).toBeDefined()
    expect(wrapper.get('[data-testid="enrollment-approve-3"]').attributes('disabled')).toBeDefined()
    expect(wrapper.get('[data-testid="enrollment-reject-3"]').attributes('disabled')).toBeDefined()

    const pending = deferred()
    api.enrollmentStatus.mockReturnValueOnce(pending.promise)
    const click = wrapper.get('[data-testid="enrollment-approve-1"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="enrollment-approve-1"]').attributes('data-loading')).toBe('true')
    expect(wrapper.get('[data-testid="enrollment-reject-1"]').attributes('disabled')).toBeDefined()

    pending.resolve()
    await click
    await flushPromises()
    expect(wrapper.get('[data-testid="enrollment-approve-1"]').attributes('data-loading')).toBe('false')
  })

  it('resets form cleanly in openAdd() using store.user?.schoolId for SCHOOL instead of hardcoded 1', async () => {
    store.isAdmin = false
    store.isSchool = true
    store.user = { schoolId: null, roleCode: 'SCHOOL' }
    const wrapper = mountWs()
    await flushPromises()

    wrapper.vm.openAdd()
    expect(wrapper.vm.form.schoolId).toBeNull()

    store.user = { schoolId: 7, roleCode: 'SCHOOL' }
    Object.assign(wrapper.vm.form, { applicantName: '脏数据', phone: '13900000000', source: '旧来源', remark: '旧备注' })
    wrapper.vm.dlg = false
    wrapper.vm.openAdd()
    await flushPromises()
    await nextTick()

    expect(wrapper.vm.form).toEqual({
      schoolId: 7,
      applicantName: '',
      phone: '',
      idCard: '',
      source: '',
      remark: '',
    })
    expect(document.body.querySelector('[data-ws-portal]')).toBeTruthy()
    expect(document.body.querySelector('[data-testid="enrollment-field-applicantName"]')).toBeTruthy()
    expect(document.body.querySelector('[data-testid="enrollment-field-schoolId"]')).toBeFalsy()
  })

  it('suppresses handled interceptor errors, supports KeepAlive refresh, and guards unmount', async () => {
    const wrapper = mountWs()
    await flushPromises()

    const handled = Object.assign(new Error('已处理'), { __handledByInterceptor: true })
    api.enrollmentCreate.mockRejectedValueOnce(handled)
    wrapper.vm.openAdd()
    wrapper.vm.form.applicantName = '李四'
    wrapper.vm.form.phone = '13900000001'
    await wrapper.vm.save()

    // DEF-12: empty submit blocked client-side before hitting backend
    wrapper.vm.openAdd()
    await wrapper.vm.save()
    expect(message.warning).toHaveBeenCalledWith('请输入学员姓名')
    expect(api.enrollmentCreate).toHaveBeenCalledTimes(1)

    api.enrollmentStatus.mockRejectedValueOnce(handled)
    await wrapper.vm.setStatus({ id: 1, status: 'PENDING' }, 'APPROVED')

    api.reportExportEnrollments.mockRejectedValueOnce(handled)
    await wrapper.vm.exportEnrollments()
    expect(message.error).not.toHaveBeenCalled()

    const pending = deferred()
    api.enrollmentsPage.mockReturnValueOnce(pending.promise)
    const detached = mountWs()
    detached.unmount()
    pending.resolve({ records: [{ id: 9, applicantName: '卸载后' }], total: 1 })
    await flushPromises()
    expect(detached.vm.table.records).toEqual([])

    api.enrollmentsPage
      .mockResolvedValueOnce({ records: [{ id: 1, applicantName: '首轮线索', status: 'PENDING' }], total: 1 })
      .mockResolvedValueOnce({ records: [{ id: 2, applicantName: '后台刷新线索', status: 'APPROVED' }], total: 1 })

    const activeView = ref('enrollments')
    const OtherView = defineComponent({ name: 'OtherView', render: () => h('div', 'other') })
    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, null, {
            default: () =>
              activeView.value === 'enrollments'
                ? h(EnrollmentList, { key: 'enrollments' })
                : h(OtherView, { key: 'other' }),
          })
      },
    })

    const hostWrapper = mount(Host, { attachTo: document.body, global: { stubs: wsStubs } })
    await flushPromises()
    expect(hostWrapper.text()).toContain('首轮线索')

    activeView.value = 'other'
    await nextTick()
    activeView.value = 'enrollments'
    await nextTick()

    expect(hostWrapper.find('[data-slot="ws-table-skeleton-row"]').exists()).toBe(false)
    await flushPromises()
    expect(hostWrapper.text()).toContain('后台刷新线索')
  })
})

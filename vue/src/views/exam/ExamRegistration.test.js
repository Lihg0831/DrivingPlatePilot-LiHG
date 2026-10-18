import { flushPromises, mount } from '@vue/test-utils'
import { reactive } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import ExamRegistration from './ExamRegistration.vue'

const api = vi.hoisted(() => ({
  examRegPage: vi.fn(),
  examRegCreate: vi.fn(),
  examRegStatus: vi.fn(),
  officialExamScheduleInfo: vi.fn(),
  reportExportExamRegs: vi.fn(),
  venuesPage: vi.fn(),
}))
const download = vi.hoisted(() => ({ downloadBlob: vi.fn() }))
const message = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn(), warning: vi.fn() }))
const store = reactive({
  isCoach: false,
  isStudent: true,
  isAdmin: false,
  isSchool: false,
})

vi.mock('@/api/biz', () => api)
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('@/utils/download', () => download)
vi.mock('element-plus', async (importOriginal) => ({ ...(await importOriginal()), ElMessage: message }))

const stubs = {
  RoleAgentShortcut: true,
  ElCard: { template: '<section><slot name="header" /><slot /></section>' },
  ElButton: { props: ['loading', 'disabled'], template: '<button :disabled="disabled" :data-loading="loading" @click="$emit(\'click\')"><slot /></button>' },
  ElAlert: { template: '<div><slot /></div>' },
  ElTable: {
    props: ['data'],
    template: '<div data-testid="exam-reg-table"><span v-for="row in data" :key="row.id">{{ row.studentNickname || row.venueName || row.status }}</span><slot /></div>',
  },
  ElTableColumn: {
    props: ['label'],
    template: '<div v-if="label === \'审核\'"><slot name="default" :row="{ id: 3, status: \'SUBMITTED\' }" /></div>',
  },
  ElEmpty: true,
  ElPagination: true,
  ElDialog: {
    props: ['modelValue', 'title'],
    emits: ['update:modelValue', 'close', 'closed'],
    methods: {
      close() {
        this.$emit('close')
        this.$emit('update:modelValue', false)
        this.$emit('closed')
      },
    },
    template: '<div v-if="modelValue" role="dialog"><button v-if="title === \'提交报考\'" data-testid="close-exam-dialog" @click="close">关闭</button><slot /><slot name="footer" /></div>',
  },
  ElForm: { template: '<form><slot /></form>' },
  ElFormItem: { template: '<div><slot /></div>' },
  ElSelect: { template: '<select><slot /></select>' },
  ElOption: { template: '<option><slot /></option>' },
  ElInput: true,
  ElDatePicker: true,
  ElTag: true,
}

describe('ExamRegistration resilience', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    Object.assign(store, { isCoach: false, isStudent: true, isAdmin: false, isSchool: false })
    api.examRegPage.mockResolvedValue({ records: [], total: 0 })
    api.examRegCreate.mockResolvedValue({})
    api.examRegStatus.mockResolvedValue({})
    api.officialExamScheduleInfo.mockResolvedValue({
      title: '官方考试能力 / 时间查询',
      description: '以官方公布为准',
      officialPageUrl: '',
    })
    api.venuesPage.mockRejectedValue(new Error('考场服务暂时不可用'))
  })

  it('opens the student registration form with a retry state when venues fail', async () => {
    const wrapper = mount(ExamRegistration, { global: { stubs } })
    await flushPromises()

    await wrapper.get('button').trigger('click')
    await flushPromises()

    expect(wrapper.find('[role="dialog"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('考场服务暂时不可用')
    expect(wrapper.get('[data-testid="retry-venues"]').exists()).toBe(true)
  })

  it('keeps the latest successful venues retry state when the stale request resolves later', async () => {
    const firstRequest = deferred()
    const secondRequest = deferred()
    api.venuesPage.mockReturnValueOnce(firstRequest.promise).mockReturnValueOnce(secondRequest.promise)
    const wrapper = mount(ExamRegistration, { global: { stubs } })
    await flushPromises()

    const firstLoad = wrapper.vm.openDlg()
    await flushPromises()
    const secondLoad = wrapper.vm.retryVenues()
    await flushPromises()

    secondRequest.resolve({ records: [{ id: 2, name: '最新考场' }] })
    await secondLoad
    expect(wrapper.vm.venueOpts).toEqual([{ id: 2, name: '最新考场' }])
    expect(wrapper.vm.venueError).toBe('')
    expect(wrapper.vm.venuesLoading).toBe(false)

    firstRequest.resolve({ records: [{ id: 1, name: '旧考场' }] })
    await firstLoad
    expect(wrapper.vm.venueOpts).toEqual([{ id: 2, name: '最新考场' }])
    expect(wrapper.vm.venueError).toBe('')
    expect(wrapper.vm.venuesLoading).toBe(false)
  })

  it('keeps the latest failed venues retry state when the stale request resolves later', async () => {
    const firstRequest = deferred()
    const secondRequest = deferred()
    api.venuesPage.mockReturnValueOnce(firstRequest.promise).mockReturnValueOnce(secondRequest.promise)
    const wrapper = mount(ExamRegistration, { global: { stubs } })
    await flushPromises()

    const firstLoad = wrapper.vm.openDlg()
    await flushPromises()
    const secondLoad = wrapper.vm.retryVenues()
    await flushPromises()

    secondRequest.reject(new Error('最新考场服务不可用'))
    await secondLoad
    expect(wrapper.vm.venueOpts).toEqual([])
    expect(wrapper.vm.venueError).toBe('最新考场服务不可用')
    expect(wrapper.vm.venuesLoading).toBe(false)

    firstRequest.resolve({ records: [{ id: 1, name: '旧考场' }] })
    await firstLoad
    expect(wrapper.vm.venueOpts).toEqual([])
    expect(wrapper.vm.venueError).toBe('最新考场服务不可用')
    expect(wrapper.vm.venuesLoading).toBe(false)
  })

  it('ignores a successful venues response after the registration dialog closes', async () => {
    const venueRequest = deferred()
    api.venuesPage.mockReturnValue(venueRequest.promise)
    const wrapper = mount(ExamRegistration, { global: { stubs } })
    await flushPromises()

    const openRequest = wrapper.vm.openDlg()
    await flushPromises()
    expect(wrapper.vm.venueOpts).toEqual([])
    expect(wrapper.vm.venueError).toBe('')
    expect(wrapper.vm.venuesLoading).toBe(true)

    await wrapper.get('[data-testid="close-exam-dialog"]').trigger('click')
    expect(wrapper.vm.venuesLoading).toBe(false)
    venueRequest.resolve({ records: [{ id: 3, name: '关闭后不应写入' }] })
    await openRequest

    expect(wrapper.vm.venueOpts).toEqual([])
    expect(wrapper.vm.venueError).toBe('')
    expect(wrapper.vm.venuesLoading).toBe(false)
  })

  it('ignores a failed venues response after the registration dialog closes', async () => {
    const venueRequest = deferred()
    api.venuesPage.mockReturnValue(venueRequest.promise)
    const wrapper = mount(ExamRegistration, { global: { stubs } })
    await flushPromises()

    const openRequest = wrapper.vm.openDlg()
    await flushPromises()
    expect(wrapper.vm.venueOpts).toEqual([])
    expect(wrapper.vm.venueError).toBe('')
    expect(wrapper.vm.venuesLoading).toBe(true)

    await wrapper.get('[data-testid="close-exam-dialog"]').trigger('click')
    expect(wrapper.vm.venuesLoading).toBe(false)
    venueRequest.reject(new Error('关闭后不应写入错误'))
    await openRequest

    expect(wrapper.vm.venueOpts).toEqual([])
    expect(wrapper.vm.venueError).toBe('')
    expect(wrapper.vm.venuesLoading).toBe(false)
  })

  it('does not write venue state after the component is unmounted', async () => {
    const venueRequest = deferred()
    api.venuesPage.mockReturnValue(venueRequest.promise)
    const wrapper = mount(ExamRegistration, { global: { stubs } })
    await flushPromises()

    const loadRequest = wrapper.vm.openDlg()
    await flushPromises()
    expect(wrapper.vm.venuesLoading).toBe(true)

    wrapper.unmount()
    venueRequest.resolve({ records: [{ id: 9, name: '不应写入' }] })
    await loadRequest
    await flushPromises()

    expect(wrapper.vm.venueOpts).toEqual([])
    expect(wrapper.vm.venueError).toBe('')
    expect(wrapper.vm.venuesLoading).toBe(true)
  })

  it('keeps the list page usable and recovers after a failed list request', async () => {
    api.examRegPage
      .mockRejectedValueOnce(new Error('报考记录服务暂时不可用'))
      .mockResolvedValue({ records: [{ id: 7, studentNickname: '最新学员' }], total: 1 })
    const wrapper = mount(ExamRegistration, { global: { stubs } })
    await flushPromises()

    expect(wrapper.text()).toContain('考场报考')
    expect(wrapper.text()).toContain('报考记录服务暂时不可用')
    expect(wrapper.get('[data-testid="retry-exam-regs"]').exists()).toBe(true)

    await wrapper.get('[data-testid="retry-exam-regs"]').trigger('click')
    await flushPromises()

    expect(wrapper.text()).not.toContain('报考记录服务暂时不可用')
    expect(wrapper.find('[data-testid="retry-exam-regs"]').exists()).toBe(false)
    expect(api.examRegPage.mock.calls.length).toBeGreaterThanOrEqual(2)
    expect(wrapper.text()).toContain('最新学员')
  })

  it('reports status update failures without an unhandled rejection', async () => {
    store.isStudent = false
    store.isAdmin = true
    api.examRegStatus.mockRejectedValueOnce(new Error('状态更新服务暂时不可用'))
    const wrapper = mount(ExamRegistration, { global: { stubs } })
    await flushPromises()

    await expect(wrapper.vm.setS({ id: 3 }, 'APPROVED')).resolves.toBeUndefined()
    expect(message.error).toHaveBeenCalledWith('状态更新服务暂时不可用')
    expect(api.examRegPage).toHaveBeenCalledTimes(1)
  })

  it('shows per-record status loading, ignores duplicate clicks, and releases after success', async () => {
    store.isStudent = false
    store.isAdmin = true
    const statusRequest = deferred()
    api.examRegPage.mockResolvedValueOnce({ records: [{ id: 3, status: 'SUBMITTED' }], total: 1 })
    api.examRegStatus.mockReturnValueOnce(statusRequest.promise)
    const wrapper = mount(ExamRegistration, { global: { stubs } })
    await flushPromises()

    const first = wrapper.vm.setS({ id: 3 }, 'APPROVED')
    const second = wrapper.vm.setS({ id: 3 }, 'REJECTED')
    await wrapper.vm.$nextTick()

    expect(api.examRegStatus).toHaveBeenCalledTimes(1)
    expect(api.examRegStatus).toHaveBeenCalledWith(3, 'APPROVED')
    expect(wrapper.vm.statusUpdating[3]).toBe(true)
    expect(wrapper.get('[data-testid="approve-exam-status-3"]').attributes('disabled')).toBeDefined()
    expect(wrapper.get('[data-testid="approve-exam-status-3"]').attributes('data-loading')).toBe('true')

    statusRequest.resolve({})
    await Promise.all([first, second])

    expect(wrapper.vm.statusUpdating?.[3]).toBeUndefined()
    expect(message.success).toHaveBeenCalledWith('已更新')
  })

  it('releases status loading after a failed update and allows a retry', async () => {
    store.isStudent = false
    store.isAdmin = true
    api.examRegStatus.mockRejectedValueOnce(new Error('审核失败')).mockResolvedValueOnce({})
    const wrapper = mount(ExamRegistration, { global: { stubs } })
    await flushPromises()

    await wrapper.vm.setS({ id: 3 }, 'APPROVED')
    expect(wrapper.vm.statusUpdating[3]).toBeUndefined()
    expect(message.error).toHaveBeenCalledWith('审核失败')

    await wrapper.vm.setS({ id: 3 }, 'APPROVED')
    expect(api.examRegStatus).toHaveBeenCalledTimes(2)
  })

  it('ignores a status response after the component is unmounted', async () => {
    store.isStudent = false
    store.isAdmin = true
    const statusRequest = deferred()
    api.examRegStatus.mockReturnValueOnce(statusRequest.promise)
    const wrapper = mount(ExamRegistration, { global: { stubs } })
    await flushPromises()

    const pending = wrapper.vm.setS({ id: 3 }, 'APPROVED')
    expect(wrapper.vm.statusUpdating?.[3]).toBe(true)
    wrapper.unmount()

    statusRequest.resolve({})
    await pending

    expect(message.success).not.toHaveBeenCalled()
    expect(wrapper.vm.statusUpdating?.[3]).toBe(true)
  })

  it('refreshes after a status update and ignores stale list responses', async () => {
    store.isStudent = false
    store.isAdmin = true
    api.examRegPage.mockResolvedValueOnce({ records: [{ id: 3, status: 'SUBMITTED' }], total: 1 })
    const wrapper = mount(ExamRegistration, { global: { stubs } })
    await flushPromises()

    const requests = []
    api.examRegPage.mockImplementation(() => new Promise((resolve) => requests.push(resolve)))
    const staleLoad = wrapper.vm.load()
    const statusUpdate = wrapper.vm.setS({ id: 3 }, 'APPROVED')
    await flushPromises()

    expect(requests).toHaveLength(2)
    requests[1]({ records: [{ id: 3, status: 'APPROVED' }], total: 1 })
    await flushPromises()
    expect(wrapper.vm.table.records[0].status).toBe('APPROVED')

    requests[0]({ records: [{ id: 3, status: 'SUBMITTED' }], total: 1 })
    await Promise.all([staleLoad, statusUpdate])
    await flushPromises()
    expect(wrapper.vm.table.records[0].status).toBe('APPROVED')
  })

  it('does not write list or official state after the component is unmounted', async () => {
    const officialRequest = deferred()
    const listRequest = deferred()
    api.officialExamScheduleInfo.mockReturnValue(officialRequest.promise)
    api.examRegPage.mockReturnValue(listRequest.promise)
    const wrapper = mount(ExamRegistration, { global: { stubs } })
    await flushPromises()

    wrapper.unmount()
    officialRequest.resolve({ title: '不应写入', description: '不应写入', officialPageUrl: '' })
    listRequest.resolve({ records: [{ id: 8, studentNickname: '不应写入' }], total: 1 })
    await flushPromises()

    expect(wrapper.vm.official.title).toBe('')
    expect(wrapper.vm.table.records).toEqual([])
    expect(wrapper.vm.infoLoading).toBe(true)
    expect(wrapper.vm.loading).toBe(true)
  })

  it('does not close the form or clear saving state after registration resolves post-unmount', async () => {
    const createRequest = deferred()
    api.examRegCreate.mockReturnValue(createRequest.promise)
    const wrapper = mount(ExamRegistration, { global: { stubs } })
    await flushPromises()

    wrapper.vm.dlg = true
    wrapper.vm.form.venueName = '一号考场'
    const saveRequest = wrapper.vm.save()
    await flushPromises()
    expect(wrapper.vm.saveLoading).toBe(true)

    wrapper.unmount()
    createRequest.resolve()
    await saveRequest
    await flushPromises()

    expect(wrapper.vm.dlg).toBe(true)
    expect(wrapper.vm.saveLoading).toBe(true)
  })

  it('ignores a registration save from a closed form after the form is reopened', async () => {
    const oldSave = deferred()
    const newSave = deferred()
    api.examRegCreate.mockReturnValueOnce(oldSave.promise).mockReturnValueOnce(newSave.promise)
    const wrapper = mount(ExamRegistration, { global: { stubs } })
    await flushPromises()

    wrapper.vm.dlg = true
    wrapper.vm.form.venueName = '旧考场'
    const oldRequest = wrapper.vm.save()
    await flushPromises()

    wrapper.vm.dlg = false
    const reopenRequest = wrapper.vm.openDlg()
    await flushPromises()
    wrapper.vm.form.venueName = '新考场'
    const newRequest = wrapper.vm.save()
    await flushPromises()

    oldSave.resolve()
    await oldRequest
    await flushPromises()

    expect(message.success).not.toHaveBeenCalled()
    expect(wrapper.vm.dlg).toBe(true)
    expect(wrapper.vm.saveLoading).toBe(true)
    expect(api.examRegPage).toHaveBeenCalledTimes(1)

    newSave.resolve()
    await Promise.all([newRequest, reopenRequest])
    await flushPromises()

    expect(message.success).toHaveBeenCalledWith('已提交')
    expect(wrapper.vm.dlg).toBe(false)
    expect(wrapper.vm.saveLoading).toBe(false)
    expect(api.examRegPage).toHaveBeenCalledTimes(2)
  })

  it('releases registration saving before a pending list refresh settles', async () => {
    let resolveRefresh
    const wrapper = mount(ExamRegistration, { global: { stubs } })
    await flushPromises()
    api.examRegPage.mockReturnValueOnce(new Promise((resolve) => { resolveRefresh = resolve }))

    wrapper.vm.dlg = true
    wrapper.vm.form.venueName = '一号考场'
    const saveRequest = wrapper.vm.save()
    await flushPromises()

    expect(api.examRegCreate).toHaveBeenCalledTimes(1)
    expect(api.examRegPage).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.saveLoading).toBe(false)
    expect(wrapper.vm.dlg).toBe(false)
    expect(message.success).toHaveBeenCalledWith('已提交')

    resolveRefresh({ records: [], total: 0 })
    await saveRequest
  })

  it('does not download or show a success message when export resolves after unmount', async () => {
    const exportRequest = deferred()
    api.reportExportExamRegs.mockReturnValue(exportRequest.promise)
    const wrapper = mount(ExamRegistration, { global: { stubs } })
    await flushPromises()

    const exportPromise = wrapper.vm.exportExamRegs()
    await flushPromises()
    wrapper.unmount()
    exportRequest.resolve(new Blob(['csv']))
    await exportPromise

    expect(download.downloadBlob).not.toHaveBeenCalled()
    expect(message.success).not.toHaveBeenCalled()
    expect(message.error).not.toHaveBeenCalled()
  })

  it('does not show an error message when export fails after unmount', async () => {
    const exportRequest = deferred()
    api.reportExportExamRegs.mockReturnValue(exportRequest.promise)
    const wrapper = mount(ExamRegistration, { global: { stubs } })
    await flushPromises()

    const exportPromise = wrapper.vm.exportExamRegs()
    await flushPromises()
    wrapper.unmount()
    exportRequest.reject(new Error('导出服务暂时不可用'))
    await exportPromise

    expect(download.downloadBlob).not.toHaveBeenCalled()
    expect(message.success).not.toHaveBeenCalled()
    expect(message.error).not.toHaveBeenCalled()
  })
})

function deferred() {
  let resolve
  let reject
  const promise = new Promise((promiseResolve, promiseReject) => {
    resolve = promiseResolve
    reject = promiseReject
  })
  return { promise, resolve, reject }
}

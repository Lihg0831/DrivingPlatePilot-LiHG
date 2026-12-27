import { DOMWrapper, enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { KeepAlive, defineComponent, h, nextTick, reactive, ref } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import ExamRegistration, { resetOfficialInfoCache } from './ExamRegistration.vue'

const api = vi.hoisted(() => ({
  examRegPage: vi.fn(),
  examRegCreate: vi.fn(),
  examRegReadiness: vi.fn(),
  examRegOfficialBooking: vi.fn(),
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

afterEach(() => {
  vi.useRealTimers()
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
  return mount(ExamRegistration, { attachTo: document.body, global: { stubs } })
}

function bodyWrapper() {
  return new DOMWrapper(document.body)
}

describe('ExamRegistration resilience', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    resetOfficialInfoCache()
    Object.assign(store, { isCoach: false, isStudent: true, isAdmin: false, isSchool: false })
    api.examRegPage.mockResolvedValue({ records: [], total: 0 })
    api.examRegCreate.mockResolvedValue({})
    api.examRegReadiness.mockResolvedValue({
      examSubject: 'SUBJECT2',
      subjectLabel: '科目二',
      enrolled: true,
      currentLearningStage: 2,
      readyToSubmit: true,
      overallLevel: 'READY',
      summary: '科目二考前自检全部通过',
      earliestRecommendedDate: '2026-12-30',
      cooldownDaysRemaining: 0,
      hasActiveRegistration: false,
      checks: [],
      preparationChecklist: [],
    })
    api.examRegOfficialBooking.mockResolvedValue({})
    api.examRegStatus.mockResolvedValue({})
    api.officialExamScheduleInfo.mockResolvedValue({
      title: '官方考试能力 / 时间查询',
      description: '以官方公布为准',
      officialPageUrl: '',
    })
    api.venuesPage.mockRejectedValue(new Error('考场服务暂时不可用'))
  })

  it('opens the student registration form with a retry state when venues fail', async () => {
    const wrapper = mountPage()
    await flushPromises()

    await wrapper.get('[data-testid="exam-reg-add-btn"]').trigger('click')
    await flushPromises()
    await nextTick()

    expect(bodyWrapper().find('[role="dialog"]').exists()).toBe(true)
    expect(bodyWrapper().text()).toContain('考场服务暂时不可用')
    expect(bodyWrapper().get('[data-testid="retry-venues"]').exists()).toBe(true)
  })

  it('keeps the latest successful venues retry state when the stale request resolves later', async () => {
    const firstRequest = deferred()
    const secondRequest = deferred()
    api.venuesPage.mockReturnValueOnce(firstRequest.promise).mockReturnValueOnce(secondRequest.promise)
    const wrapper = mountPage()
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
    const wrapper = mountPage()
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
    const wrapper = mountPage()
    await flushPromises()

    const openRequest = wrapper.vm.openDlg()
    await flushPromises()
    await nextTick()
    expect(wrapper.vm.venueOpts).toEqual([])
    expect(wrapper.vm.venueError).toBe('')
    expect(wrapper.vm.venuesLoading).toBe(true)

    await bodyWrapper().get('[data-testid="close-exam-dialog"]').trigger('click')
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
    const wrapper = mountPage()
    await flushPromises()

    const openRequest = wrapper.vm.openDlg()
    await flushPromises()
    await nextTick()
    expect(wrapper.vm.venueOpts).toEqual([])
    expect(wrapper.vm.venueError).toBe('')
    expect(wrapper.vm.venuesLoading).toBe(true)

    await bodyWrapper().get('[data-testid="close-exam-dialog"]').trigger('click')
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
    const wrapper = mountPage()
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
    const wrapper = mountPage()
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
    const wrapper = mountPage()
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
    const wrapper = mountPage()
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
    const wrapper = mountPage()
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
    const wrapper = mountPage()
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
    const wrapper = mountPage()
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
    const wrapper = mountPage()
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
    const wrapper = mountPage()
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
    const wrapper = mountPage()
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
    const wrapper = mountPage()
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
    const wrapper = mountPage()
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
    const wrapper = mountPage()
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

describe('ExamRegistration Precision Zinc Studio workspace (WsExamRegistration)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    resetOfficialInfoCache()
    Object.assign(store, { isCoach: false, isStudent: true, isAdmin: false, isSchool: false })
    api.examRegPage.mockResolvedValue({ records: [], total: 0 })
    api.examRegCreate.mockResolvedValue({})
    api.examRegReadiness.mockResolvedValue({
      examSubject: 'SUBJECT2',
      subjectLabel: '科目二',
      enrolled: true,
      currentLearningStage: 2,
      readyToSubmit: true,
      overallLevel: 'READY',
      summary: '科目二考前自检全部通过',
      earliestRecommendedDate: '2026-12-30',
      cooldownDaysRemaining: 0,
      hasActiveRegistration: false,
      checks: [],
      preparationChecklist: [],
    })
    api.examRegOfficialBooking.mockResolvedValue({})
    api.examRegStatus.mockResolvedValue({})
    api.officialExamScheduleInfo.mockResolvedValue({
      title: '12123 官方考试能力 / 时间查询',
      description: '以湖北交管平台实时公布为准',
      officialPageUrl: 'https://hb.122.gov.cn/',
      remoteReachable: true,
    })
    api.venuesPage.mockResolvedValue({
      records: [
        { id: 1, name: '东城考场' },
        { id: 2, name: '光谷考场' },
      ],
      total: 2,
    })
    api.reportExportExamRegs.mockResolvedValue(new Blob(['csv']))
  })

  it('registers WsExamRegistration name, caches official info across remounts, and supports collapse toggle + explicit refresh', async () => {
    expect(ExamRegistration.name).toBe('WsExamRegistration')
    expect(typeof resetOfficialInfoCache).toBe('function')

    const first = mountPage()
    await flushPromises()

    expect(api.officialExamScheduleInfo).toHaveBeenCalledTimes(1)
    expect(first.get('[data-testid="official-info-banner"]').text()).toContain('12123 官方考试能力 / 时间查询')
    expect(first.find('[data-testid="official-info-details"]').exists()).toBe(false)

    await first.get('[data-testid="toggle-official-info"]').trigger('click')
    await nextTick()
    expect(first.get('[data-testid="official-info-details"]').text()).toContain('以湖北交管平台实时公布为准')

    first.unmount()

    const second = mountPage()
    await flushPromises()
    expect(api.officialExamScheduleInfo).toHaveBeenCalledTimes(1)
    expect(second.get('[data-testid="official-info-banner"]').text()).toContain('12123 官方考试能力 / 时间查询')

    await second.get('[data-testid="refresh-official-info"]').trigger('click')
    await flushPromises()
    expect(api.officialExamScheduleInfo).toHaveBeenCalledTimes(2)
  })

  it('renders single WsEmptyState (no duplicate el-empty) and supports server-side coach status/keyword filtering', async () => {
    Object.assign(store, { isCoach: true, isStudent: false, isAdmin: false, isSchool: false })
    const wrapper = mountPage()
    await flushPromises()

    expect(api.examRegPage).toHaveBeenCalledWith({ current: 1, size: 50 })
    expect(wrapper.find('.el-empty').exists()).toBe(false)
    expect(wrapper.findAll('[data-slot="ws-empty-state"]')).toHaveLength(1)
    expect(wrapper.get('[data-testid="coach-local-filter-label"]').text()).toContain('筛选（按学员/科目/状态）')

    await wrapper.get('[data-testid="coach-status-PASSED"]').trigger('click')
    await flushPromises()
    expect(api.examRegPage).toHaveBeenLastCalledWith({ current: 1, size: 50, status: 'PASSED' })

    await wrapper.get('[data-testid="coach-student-search"]').setValue('金萱')
    await wrapper.get('[data-testid="coach-search-submit"]').trigger('click')
    await flushPromises()
    expect(api.examRegPage).toHaveBeenLastCalledWith({
      current: 1,
      size: 50,
      status: 'PASSED',
      keyword: '金萱',
    })
  })

  it('disables approve/reject buttons on terminal statuses (APPROVED, REJECTED, PASSED) while enabling SUBMITTED', async () => {
    Object.assign(store, { isCoach: false, isStudent: false, isAdmin: true, isSchool: false })
    api.examRegPage.mockResolvedValueOnce({
      records: [
        { id: 1, studentNickname: '甲学员', venueName: '东城考场', examSubject: 'SUBJECT2', examDate: '2026-12-20', status: 'SUBMITTED' },
        { id: 2, studentNickname: '乙学员', venueName: '东城考场', examSubject: 'SUBJECT2', examDate: '2026-12-21', status: 'APPROVED' },
        { id: 3, studentNickname: '丙学员', venueName: '东城考场', examSubject: 'SUBJECT3', examDate: '2026-12-22', status: 'REJECTED' },
        { id: 4, studentNickname: '丁学员', venueName: '东城考场', examSubject: 'SUBJECT3', examDate: '2026-12-23', status: 'PASSED' },
      ],
      total: 4,
    })

    const wrapper = mountPage()
    await flushPromises()

    expect(wrapper.get('[data-testid="approve-exam-status-1"]').element.disabled).toBe(false)
    expect(wrapper.get('[data-testid="reject-exam-status-1"]').element.disabled).toBe(false)

    for (const id of [2, 3, 4]) {
      expect(wrapper.get(`[data-testid="approve-exam-status-${id}"]`).element.disabled).toBe(true)
      expect(wrapper.get(`[data-testid="reject-exam-status-${id}"]`).element.disabled).toBe(true)
    }

    // APPROVED row (id=2) exposes enabled "考试通过" action -> PASSED (DEF-04)
    expect(wrapper.find('[data-testid="pass-exam-status-1"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="pass-exam-status-3"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="pass-exam-status-4"]').exists()).toBe(false)
    const passBtn = wrapper.get('[data-testid="pass-exam-status-2"]')
    expect(passBtn.element.disabled).toBe(false)
    expect(passBtn.text()).toContain('考试通过')

    await wrapper.vm.setS({ id: 2, status: 'APPROVED' }, 'REJECTED')
    expect(api.examRegStatus).not.toHaveBeenCalled()

    await passBtn.trigger('click')
    await nextTick()
    await bodyWrapper().get('[data-testid="ws-confirm-submit"]').trigger('click')
    await flushPromises()
    expect(api.examRegStatus).toHaveBeenCalledWith(2, 'PASSED')
  })

  it('caches venue options across booking dialog openings, keeps el-date-picker popper inside DialogContent, uses WsErrorBanner, and suppresses handled API errors', async () => {
    const wrapper = mountPage()
    await flushPromises()

    await wrapper.vm.openDlg()
    await flushPromises()
    await nextTick()
    await nextTick()

    expect(api.venuesPage).toHaveBeenCalledTimes(1)
    expect(api.venuesPage).toHaveBeenCalledWith({ current: 1, size: 200 })

    const dialogContent = document.body.querySelector('[data-slot="dialog-content"]')
    expect(dialogContent).toBeTruthy()
    expect(dialogContent.className).toContain('overflow-visible')
    const popperHost = dialogContent.querySelector('[data-testid="exam-reg-date-popper-host"]')
    expect(popperHost).toBeTruthy()
    const poppers = Array.from(document.body.querySelectorAll('.el-picker__popper'))
    expect(poppers.length).toBeGreaterThanOrEqual(1)
    for (const popper of poppers) {
      expect(dialogContent.contains(popper)).toBe(true)
      expect(popperHost.contains(popper)).toBe(true)
    }

    wrapper.vm.dlg = false
    await nextTick()
    await wrapper.vm.openDlg()
    await flushPromises()
    expect(api.venuesPage).toHaveBeenCalledTimes(1)

    const handled = Object.assign(new Error('拦截器已提示'), { __handledByInterceptor: true })
    api.examRegCreate.mockRejectedValueOnce(handled)
    wrapper.vm.form.venueName = '东城考场'
    await wrapper.vm.save()

    Object.assign(store, { isStudent: false, isAdmin: true })
    api.examRegStatus.mockRejectedValueOnce(handled)
    await wrapper.vm.setS({ id: 9, status: 'SUBMITTED' }, 'APPROVED')

    api.reportExportExamRegs.mockRejectedValueOnce(handled)
    await wrapper.vm.exportExamRegs()
    expect(message.error).not.toHaveBeenCalled()

    api.examRegPage.mockRejectedValueOnce(new Error('列表接口故障'))
    await wrapper.vm.load()
    await flushPromises()
    expect(wrapper.find('.local-error').exists()).toBe(false)
    expect(wrapper.get('[data-testid="exam-reg-error"]').attributes('data-slot')).toBe('ws-error-banner')
  })

  it('keeps coach 30s visibility-aware auto-refresh active and cleans up timer on unmount', async () => {
    vi.useFakeTimers()
    Object.assign(store, { isCoach: true, isStudent: false, isAdmin: false, isSchool: false })
    Object.defineProperty(document, 'visibilityState', { value: 'visible', configurable: true })

    const wrapper = mountPage()
    await flushPromises()
    expect(api.examRegPage).toHaveBeenCalledTimes(1)

    await vi.advanceTimersByTimeAsync(30000)
    await flushPromises()
    expect(api.examRegPage).toHaveBeenCalledTimes(2)

    wrapper.unmount()
    await vi.advanceTimersByTimeAsync(60000)
    await flushPromises()
    expect(api.examRegPage).toHaveBeenCalledTimes(2)
  })

  it('closes an open booking dialog cleanly on KeepAlive deactivation', async () => {
    const activeView = ref('exam-reg')
    const examRegRef = ref(null)
    const OtherView = defineComponent({ name: 'OtherView', render: () => h('div', 'other') })
    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, null, {
            default: () =>
              activeView.value === 'exam-reg'
                ? h(ExamRegistration, { key: 'exam-reg', ref: examRegRef })
                : h(OtherView, { key: 'other' }),
          })
      },
    })

    mount(Host, { attachTo: document.body, global: { stubs } })
    await flushPromises()

    const vm = examRegRef.value
    await vm.openDlg()
    await nextTick()
    expect(vm.dlg).toBe(true)

    activeView.value = 'other'
    await nextTick()
    await flushPromises()

    expect(vm.dlg).toBe(false)
  })

  it('allows recording FAILED exam result with score via the score entry dialog', async () => {
    Object.assign(store, { isCoach: false, isStudent: false, isAdmin: false, isSchool: true })
    api.examRegPage.mockResolvedValue({
      records: [
        {
          id: 88,
          studentNickname: '林明',
          examSubject: 'SUBJECT2',
          venueName: '第一考场',
          examDate: '2026-12-20',
          status: 'APPROVED',
          examScore: null,
        },
      ],
      total: 1,
    })

    const wrapper = mountPage()
    await flushPromises()
    await nextTick()

    const failBtn = wrapper.get('[data-testid="fail-exam-status-88"]')
    expect(failBtn.text()).toContain('未通过')
    await failBtn.trigger('click')
    await nextTick()
    await bodyWrapper().get('[data-testid="ws-confirm-submit"]').trigger('click')
    await flushPromises()
    expect(api.examRegStatus).toHaveBeenCalledWith(88, 'FAILED')

    await wrapper.get('[data-testid="score-exam-status-88"]').trigger('click')
    await nextTick()
    expect(bodyWrapper().find('[data-testid="result-dlg-failed"]').exists()).toBe(true)

    await bodyWrapper().get('[data-testid="result-dlg-failed"]').trigger('click')
    const scoreInput = bodyWrapper().get('[data-testid="result-dlg-score"]')
    await scoreInput.setValue('72')
    await bodyWrapper().get('[data-testid="result-dlg-submit"]').trigger('click')
    await flushPromises()

    expect(api.examRegStatus).toHaveBeenLastCalledWith(88, 'FAILED', 72)
  })

  it('loads student 12123 readiness workbench, prefills registration from self-check, and syncs official 12123 receipt', async () => {
    api.examRegPage.mockResolvedValue({
      records: [
        {
          id: 95,
          studentNickname: '小陈',
          examSubject: 'SUBJECT2',
          venueName: '光谷考场',
          examDate: '2026-12-31',
          status: 'APPROVED',
          officialBookingStatus: 'NOT_BOOKED',
          officialReceiptNo: null,
        },
      ],
      total: 1,
    })

    const wrapper = mountPage()
    await flushPromises()
    await nextTick()

    expect(api.examRegReadiness).toHaveBeenCalledTimes(1)
    expect(wrapper.get('[data-testid="exam-collaboration-workbench"]').text()).toContain('光谷考场')
    expect(wrapper.get('[data-testid="exam-reg-official-sync-95"]').text()).toContain('待 12123 预约')

    await wrapper.get('[data-testid="open-official-sync-95"]').trigger('click')
    await flushPromises()
    await nextTick()

    const bookedBtn = document.body.querySelector('[data-testid="official-status-BOOKED"]')
    expect(bookedBtn).toBeTruthy()
    bookedBtn.click()
    await nextTick()

    const receiptInput = document.body.querySelector('[data-testid="official-receipt-input"]')
    receiptInput.value = '12123-889900'
    receiptInput.dispatchEvent(new Event('input'))
    await nextTick()

    document.body.querySelector('[data-testid="official-sync-form"]').dispatchEvent(new Event('submit', { cancelable: true }))
    await flushPromises()

    expect(api.examRegOfficialBooking).toHaveBeenCalledWith(95, {
      officialBookingStatus: 'BOOKED',
      officialReceiptNo: '12123-889900',
    })
    expect(message.success).toHaveBeenCalledWith('已保存交管 12123 约考进度')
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

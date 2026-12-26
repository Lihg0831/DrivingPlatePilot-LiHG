import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { reactive } from 'vue'
import ReportExport from './ReportExport.vue'

const api = vi.hoisted(() => ({
  reportExportEnrollments: vi.fn(),
  reportExportAppointments: vi.fn(),
  reportExportTrainings: vi.fn(),
  reportExportExamRegs: vi.fn(),
  reportExportUsers: vi.fn(),
  reportExportQuestions: vi.fn(),
}))
const download = vi.hoisted(() => ({ downloadBlob: vi.fn() }))
const message = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn() }))
const store = reactive({ isAdmin: true, isSchool: false })

vi.mock('@/api/biz', () => api)
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('@/utils/download', () => download)
vi.mock('element-plus', async (importOriginal) => ({ ...(await importOriginal()), ElMessage: message }))

/** 角色可导出集合：[testid, api 名, 文件名, 卡片标题]。题库不在其中：它仅全局 ADMIN 可导。 */
const SHARED_EXPORTS = [
  ['export-enrollments', 'reportExportEnrollments', 'enrollments.csv', '招生报表'],
  ['export-appointments', 'reportExportAppointments', 'appointments.csv', '练车预约'],
  ['export-trainings', 'reportExportTrainings', 'trainings.csv', '培训签到'],
  ['export-exam-regs', 'reportExportExamRegs', 'exam_registrations.csv', '考场报考'],
  ['export-users', 'reportExportUsers', 'users.csv', '账号名录'],
]
const ADMIN_ONLY_EXPORT = ['export-questions', 'reportExportQuestions', 'questions.csv', '题库数据']

function mountPage() {
  return mount(ReportExport)
}

function deferred() {
  let resolve
  let reject
  const promise = new Promise((promiseResolve, promiseReject) => {
    resolve = promiseResolve
    reject = promiseReject
  })
  return { promise, resolve, reject }
}

enableAutoUnmount(afterEach)

describe('ReportExport workspace (WsReportExport)', () => {
  beforeEach(() => {
    store.isAdmin = true
    store.isSchool = false
    for (const spy of Object.values(api)) {
      spy.mockReset()
      spy.mockResolvedValue(new Blob(['csv']))
    }
    download.downloadBlob.mockReset()
    message.success.mockReset()
    message.error.mockReset()
  })

  it('registers WsReportExport name and renders Precision Zinc Studio header with role scope badge', () => {
    expect(ReportExport.name).toBe('WsReportExport')

    const adminWrapper = mountPage()
    expect(adminWrapper.text()).toContain('报表导出')
    expect(adminWrapper.text()).toContain('导出当前角色权限范围内的业务数据为 UTF-8 CSV 文件，可直接用 Excel 打开。')
    expect(adminWrapper.get('[data-slot="ws-page-header-badge"]').text()).toBe('全平台范围')

    store.isAdmin = false
    store.isSchool = true
    const schoolWrapper = mountPage()
    expect(schoolWrapper.get('[data-slot="ws-page-header-badge"]').text()).toBe('本校范围')
  })

  it('offers an admin 6 export cards including question bank with titles, descriptions, and filename pills', () => {
    const wrapper = mountPage()
    const cards = wrapper.findAll('[data-testid="export-card"]')
    expect(cards).toHaveLength(6)

    for (const [testid, , filename, title] of [...SHARED_EXPORTS, ADMIN_ONLY_EXPORT]) {
      expect(wrapper.find(`[data-testid="${testid}"]`).exists()).toBe(true)
      expect(wrapper.text()).toContain(title)
      expect(wrapper.text()).toContain(filename)
    }
  })

  it('offers a school account 5 school-scoped export cards and no question bank', () => {
    store.isAdmin = false
    store.isSchool = true
    const wrapper = mountPage()
    const cards = wrapper.findAll('[data-testid="export-card"]')
    expect(cards).toHaveLength(5)

    for (const [testid] of SHARED_EXPORTS) {
      expect(wrapper.find(`[data-testid="${testid}"]`).exists()).toBe(true)
    }
    expect(wrapper.find(`[data-testid="${ADMIN_ONLY_EXPORT[0]}"]`).exists()).toBe(false)
  })

  it('never requests the admin-only question bank for a school account', async () => {
    store.isAdmin = false
    store.isSchool = true
    const wrapper = mountPage()

    for (const [testid] of SHARED_EXPORTS) {
      await wrapper.get(`[data-testid="${testid}"]`).trigger('click')
    }
    await flushPromises()

    expect(api.reportExportQuestions).not.toHaveBeenCalled()
    expect(download.downloadBlob).toHaveBeenCalledTimes(SHARED_EXPORTS.length)
  })

  it.each(SHARED_EXPORTS)('downloads %s via %s, saves it as %s, and records in-session feedback', async (testid, apiName, filename) => {
    const blob = new Blob(['csv'])
    api[apiName].mockResolvedValueOnce(blob)
    const wrapper = mountPage()

    await wrapper.get(`[data-testid="${testid}"]`).trigger('click')
    await flushPromises()

    expect(api[apiName]).toHaveBeenCalledTimes(1)
    expect(download.downloadBlob).toHaveBeenCalledWith(blob, filename)
    expect(message.success).toHaveBeenCalledWith('导出已开始')
    expect(wrapper.text()).toContain('已于')
  })

  it('downloads the question bank for an admin', async () => {
    const [testid, apiName, filename] = ADMIN_ONLY_EXPORT
    const blob = new Blob(['csv'])
    api[apiName].mockResolvedValueOnce(blob)
    const wrapper = mountPage()

    await wrapper.get(`[data-testid="${testid}"]`).trigger('click')
    await flushPromises()

    expect(api[apiName]).toHaveBeenCalledTimes(1)
    expect(download.downloadBlob).toHaveBeenCalledWith(blob, filename)
  })

  it('reports an unhandled export failure instead of downloading a broken file', async () => {
    api.reportExportEnrollments.mockRejectedValueOnce(new Error('导出服务暂时不可用'))
    const wrapper = mountPage()

    await wrapper.get('[data-testid="export-enrollments"]').trigger('click')
    await flushPromises()

    expect(message.error).toHaveBeenCalledWith('导出服务暂时不可用')
    expect(download.downloadBlob).not.toHaveBeenCalled()
    expect(message.success).not.toHaveBeenCalled()
  })

  it('suppresses duplicate ElMessage.error when interceptor already handled the error', async () => {
    const handledError = Object.assign(new Error('权限不足'), { __handledByInterceptor: true })
    api.reportExportEnrollments.mockRejectedValueOnce(handledError)
    const wrapper = mountPage()

    await wrapper.get('[data-testid="export-enrollments"]').trigger('click')
    await flushPromises()

    expect(message.error).not.toHaveBeenCalled()
    expect(download.downloadBlob).not.toHaveBeenCalled()
  })

  it('falls back to a generic message when the failure carries none', async () => {
    api.reportExportUsers.mockRejectedValueOnce({})
    const wrapper = mountPage()

    await wrapper.get('[data-testid="export-users"]').trigger('click')
    await flushPromises()

    expect(message.error).toHaveBeenCalledWith('导出失败')
  })

  it('ignores a second click while the same export is still in flight without locking other cards', async () => {
    const pending = deferred()
    api.reportExportTrainings.mockReturnValueOnce(pending.promise)
    const wrapper = mountPage()
    const button = wrapper.get('[data-testid="export-trainings"]')
    const otherButton = wrapper.get('[data-testid="export-enrollments"]')

    await button.trigger('click')
    expect(button.attributes('disabled')).toBeDefined()
    expect(button.attributes('data-loading')).toBe('true')
    expect(otherButton.attributes('disabled')).toBeUndefined()

    await button.trigger('click')
    expect(api.reportExportTrainings).toHaveBeenCalledTimes(1)

    pending.resolve(new Blob(['csv']))
    await flushPromises()

    expect(download.downloadBlob).toHaveBeenCalledTimes(1)
    expect(button.attributes('data-loading')).toBe('false')
    expect(button.attributes('disabled')).toBeUndefined()
  })

  it('embeds OperatingBriefCard above CSV cards without changing export-card count or reading store.user', () => {
    const adminWrapper = mountPage()
    expect(adminWrapper.find('[data-testid="operating-brief-card"]').exists()).toBe(true)
    expect(adminWrapper.text()).toContain('AI 平台治理经营简报')
    expect(adminWrapper.findAll('[data-testid="export-card"]')).toHaveLength(6)

    store.isAdmin = false
    store.isSchool = true
    const schoolWrapper = mountPage()
    expect(schoolWrapper.find('[data-testid="operating-brief-card"]').exists()).toBe(true)
    expect(schoolWrapper.text()).toContain('AI 本校经营简报')
    expect(schoolWrapper.findAll('[data-testid="export-card"]')).toHaveLength(5)
  })
})

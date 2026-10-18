import { flushPromises, mount } from '@vue/test-utils'
import { reactive } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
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

const stubs = {
  ElCard: { template: '<section><slot name="header" /><slot /></section>' },
  ElButton: {
    props: ['loading', 'disabled'],
    template: '<button :disabled="disabled" :data-loading="loading" @click="$emit(\'click\')"><slot /></button>',
  },
}

/** 角色可导出集合：[testid, api 名, 文件名]。题库不在其中：它仅全局 ADMIN 可导。 */
const SHARED_EXPORTS = [
  ['export-enrollments', 'reportExportEnrollments', 'enrollments.csv'],
  ['export-appointments', 'reportExportAppointments', 'appointments.csv'],
  ['export-trainings', 'reportExportTrainings', 'trainings.csv'],
  ['export-exam-regs', 'reportExportExamRegs', 'exam_registrations.csv'],
  ['export-users', 'reportExportUsers', 'users.csv'],
]
const ADMIN_ONLY_EXPORT = ['export-questions', 'reportExportQuestions', 'questions.csv']

function mountPage() {
  return mount(ReportExport, { global: { stubs } })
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

describe('ReportExport role-scoped export list', () => {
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

  it('offers an admin every export the backend authorizes, including the question bank', () => {
    const wrapper = mountPage()

    for (const [testid] of [...SHARED_EXPORTS, ADMIN_ONLY_EXPORT]) {
      expect(wrapper.find(`[data-testid="${testid}"]`).exists()).toBe(true)
    }
  })

  it('offers a school account its five school-scoped exports and no question bank', () => {
    store.isAdmin = false
    store.isSchool = true
    const wrapper = mountPage()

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

  it.each(SHARED_EXPORTS)('downloads %s via %s and saves it as %s', async (testid, apiName, filename) => {
    const blob = new Blob(['csv'])
    api[apiName].mockResolvedValueOnce(blob)
    const wrapper = mountPage()

    await wrapper.get(`[data-testid="${testid}"]`).trigger('click')
    await flushPromises()

    expect(api[apiName]).toHaveBeenCalledTimes(1)
    expect(download.downloadBlob).toHaveBeenCalledWith(blob, filename)
    expect(message.success).toHaveBeenCalledWith('导出已开始')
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

  it('reports an export failure instead of downloading a broken file', async () => {
    api.reportExportEnrollments.mockRejectedValueOnce(new Error('导出服务暂时不可用'))
    const wrapper = mountPage()

    await wrapper.get('[data-testid="export-enrollments"]').trigger('click')
    await flushPromises()

    expect(message.error).toHaveBeenCalledWith('导出服务暂时不可用')
    expect(download.downloadBlob).not.toHaveBeenCalled()
    expect(message.success).not.toHaveBeenCalled()
  })

  it('falls back to a generic message when the failure carries none', async () => {
    api.reportExportUsers.mockRejectedValueOnce({})
    const wrapper = mountPage()

    await wrapper.get('[data-testid="export-users"]').trigger('click')
    await flushPromises()

    expect(message.error).toHaveBeenCalledWith('导出失败')
  })

  it('ignores a second click while the same export is still in flight', async () => {
    const pending = deferred()
    api.reportExportTrainings.mockReturnValueOnce(pending.promise)
    const wrapper = mountPage()
    const button = wrapper.get('[data-testid="export-trainings"]')

    await button.trigger('click')
    await button.trigger('click')

    expect(api.reportExportTrainings).toHaveBeenCalledTimes(1)
    pending.resolve(new Blob(['csv']))
    await flushPromises()

    expect(download.downloadBlob).toHaveBeenCalledTimes(1)
    expect(button.attributes('data-loading')).toBe('false')
  })
})

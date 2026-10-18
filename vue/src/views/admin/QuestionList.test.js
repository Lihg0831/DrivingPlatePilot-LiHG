import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import QuestionList from './QuestionList.vue'

const api = vi.hoisted(() => ({
  questionsPage: vi.fn(),
  questionCreate: vi.fn(),
  questionUpdate: vi.fn(),
  questionDelete: vi.fn(),
  questionImport: vi.fn(),
  questionChapters: vi.fn(),
  reportExportQuestions: vi.fn(),
}))
const message = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn(), warning: vi.fn() }))
const messageBox = vi.hoisted(() => ({ confirm: vi.fn() }))

vi.mock('@/api/biz', () => api)
vi.mock('@/utils/download', () => ({ downloadBlob: vi.fn() }))
vi.mock('element-plus', async (importOriginal) => ({ ...(await importOriginal()), ElMessage: message, ElMessageBox: messageBox }))

const stubs = {
  ElCard: { template: '<section><slot name="header" /><slot /></section>' },
  ElButton: {
    props: ['loading', 'disabled'],
    template: '<button :data-loading="loading" :disabled="disabled" @click="$emit(\'click\')"><slot /></button>',
  },
  ElUpload: { template: '<div><slot /></div>' },
  ElTable: {
    props: ['data'],
    template: '<div data-testid="question-table"><span v-for="row in data" :key="row.id">{{ row.title }}</span><slot /></div>',
  },
  ElTableColumn: true,
  ElPagination: true,
  ElDialog: { props: ['modelValue'], template: '<div v-if="modelValue" role="dialog"><slot /><slot name="footer" /></div>' },
  ElForm: { template: '<form><slot /></form>' },
  ElFormItem: { template: '<div><slot /></div>' },
  ElSelect: true,
  ElOption: true,
  ElInput: true,
  ElInputNumber: true,
}

function mountPage() {
  return mount(QuestionList, { global: { stubs } })
}

describe('QuestionList resilience', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.questionsPage.mockResolvedValue({ records: [{ id: 1, title: '测试题目' }], total: 1 })
    api.questionChapters.mockResolvedValue(['安全驾驶'])
    api.questionCreate.mockResolvedValue({})
    api.questionUpdate.mockResolvedValue({})
    api.questionDelete.mockResolvedValue({})
    api.questionImport.mockResolvedValue({})
    messageBox.confirm.mockResolvedValue()
  })

  it('keeps questions usable when chapters fail and gives an understandable warning', async () => {
    api.questionChapters.mockRejectedValueOnce(new Error('章节服务不可用'))
    const wrapper = mountPage()
    await flushPromises()

    expect(wrapper.text()).toContain('测试题目')
    expect(message.warning).toHaveBeenCalledWith('章节加载失败，题目列表仍可用')
  })

  it('keeps the table and retries a failed question page load without an unhandled rejection', async () => {
    api.questionsPage.mockRejectedValueOnce(new Error('题目服务暂时不可用'))
    const wrapper = mountPage()
    await flushPromises()

    expect(wrapper.get('[data-testid="question-table"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('题目服务暂时不可用')
    await wrapper.get('[data-testid="questions-retry"]').trigger('click')
    await flushPromises()

    expect(wrapper.text()).not.toContain('题目服务暂时不可用')
    expect(wrapper.text()).toContain('测试题目')
  })

  it('retains the form after a failed edit and prevents duplicate saves', async () => {
    let resolveUpdate
    api.questionUpdate.mockReturnValueOnce(new Promise((resolve) => { resolveUpdate = resolve }))
    const wrapper = mountPage()
    await flushPromises()
    wrapper.vm.edit({ id: 7, title: '原题目' })
    wrapper.vm.form.title = '修改后的题目'
    const first = wrapper.vm.save()
    const second = wrapper.vm.save()

    expect(api.questionUpdate).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.submitting).toBe(true)
    resolveUpdate()
    await Promise.all([first, second])

    api.questionUpdate.mockRejectedValueOnce(new Error('编辑失败'))
    wrapper.vm.edit({ id: 8, title: '待保留题目' })
    wrapper.vm.form.title = '保留编辑内容'
    await expect(wrapper.vm.save()).resolves.toBeUndefined()

    expect(message.error).toHaveBeenCalledWith('编辑失败')
    expect(wrapper.vm.dlg).toBe(true)
    expect(wrapper.vm.form.title).toBe('保留编辑内容')
    expect(wrapper.vm.submitting).toBe(false)
  })

  it('reports delete failures without an unhandled rejection', async () => {
    api.questionDelete.mockRejectedValueOnce(new Error('删除失败'))
    const wrapper = mountPage()
    await flushPromises()

    await expect(wrapper.vm.del({ id: 3 })).resolves.toBeUndefined()
    expect(message.error).toHaveBeenCalledWith('删除失败')
  })

  it('ignores a cancelled delete confirmation without an unhandled rejection', async () => {
    messageBox.confirm.mockRejectedValueOnce(new Error('cancelled'))
    const wrapper = mountPage()
    await flushPromises()

    await expect(wrapper.vm.del({ id: 3 })).resolves.toBeUndefined()
    expect(api.questionDelete).not.toHaveBeenCalled()
  })

  it('reports import failures and calls the upload error callback', async () => {
    api.questionImport.mockRejectedValueOnce(new Error('导入失败'))
    const wrapper = mountPage()
    await flushPromises()
    const onError = vi.fn()

    await expect(wrapper.vm.doImport({ file: { raw: new Blob(['data']) }, onError })).resolves.toBeUndefined()

    expect(message.error).toHaveBeenCalledWith('导入失败')
    expect(onError).toHaveBeenCalledWith(expect.any(Error))
    expect(wrapper.vm.importing).toBe(false)
  })

  it('uses a fallback message when an import rejects without an error object', async () => {
    api.questionImport.mockRejectedValueOnce(undefined)
    const wrapper = mountPage()
    await flushPromises()
    const onError = vi.fn()

    await expect(wrapper.vm.doImport({ file: { raw: new Blob(['data']) }, onError })).resolves.toBeUndefined()

    expect(message.error).toHaveBeenCalledWith('导入失败')
    expect(onError).toHaveBeenCalledWith(undefined)
  })

  it('does not let an older question response overwrite a newer refresh', async () => {
    const questionRequests = []
    api.questionChapters.mockResolvedValue([])
    api.questionsPage.mockImplementation(() => new Promise((resolve, reject) => questionRequests.push({ resolve, reject })))
    const wrapper = mountPage()
    await flushPromises()
    const refresh = wrapper.vm.load()
    await flushPromises()
    expect(questionRequests).toHaveLength(2)
    questionRequests[1].resolve({ records: [{ id: 2, title: '新题目' }], total: 1 })
    await flushPromises()
    questionRequests[0].resolve({ records: [{ id: 1, title: '旧题目' }], total: 1 })
    await refresh
    await flushPromises()

    expect(wrapper.vm.table.records[0].title).toBe('新题目')
    expect(wrapper.vm.loading).toBe(false)
  })

  it('keeps existing questions visible when a refresh fails', async () => {
    const wrapper = mountPage()
    await flushPromises()
    api.questionsPage.mockRejectedValueOnce(new Error('刷新失败'))
    await wrapper.vm.load()

    expect(wrapper.vm.table.records[0].title).toBe('测试题目')
    expect(wrapper.get('[data-testid="questions-error"]').exists()).toBe(true)
  })
})

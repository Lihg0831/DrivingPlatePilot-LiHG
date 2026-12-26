import { DOMWrapper, enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { KeepAlive, defineComponent, h, nextTick, ref } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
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
const aiApi = vi.hoisted(() => ({
  ragStatus: vi.fn(),
  ragIndexAsync: vi.fn(),
}))
const copilotApi = vi.hoisted(() => ({
  questionAiDetail: vi.fn(),
  questionAiAssist: vi.fn(),
  questionAiAudit: vi.fn(),
  questionAiBatchAnalysisDrafts: vi.fn(),
}))
const message = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn(), warning: vi.fn() }))
const messageBox = vi.hoisted(() => ({ confirm: vi.fn() }))

vi.mock('@/api/biz', () => api)
vi.mock('@/api/ai', () => aiApi)
vi.mock('@/api/copilot', () => copilotApi)
vi.mock('@/utils/download', () => ({ downloadBlob: vi.fn() }))
vi.mock('element-plus', async (importOriginal) => ({ ...(await importOriginal()), ElMessage: message, ElMessageBox: messageBox }))

const stubs = {
  ElUpload: { template: '<div data-testid="question-upload"><slot /></div>' },
}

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
  return mount(QuestionList, { attachTo: document.body, global: { stubs } })
}

describe('QuestionList resilience', () => {
  beforeEach(() => {
    for (const spy of Object.values(api)) spy.mockReset()
    message.success.mockReset()
    message.error.mockReset()
    message.warning.mockReset()
    messageBox.confirm.mockReset()
    api.questionsPage.mockResolvedValue({ records: [{ id: 1, title: '测试题目' }], total: 1 })
    api.questionChapters.mockResolvedValue(['安全驾驶'])
    api.questionCreate.mockResolvedValue({})
    api.questionUpdate.mockResolvedValue({})
    api.questionDelete.mockResolvedValue({})
    api.questionImport.mockResolvedValue({})
    aiApi.ragStatus.mockReset()
    aiApi.ragIndexAsync.mockReset()
    aiApi.ragStatus.mockResolvedValue({ enabled: false, questionStats: { pendingSyncCount: 0 } })
    aiApi.ragIndexAsync.mockResolvedValue({ running: true, status: 'RUNNING' })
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

describe('QuestionList Precision Zinc Studio workspace (WsQuestionList)', () => {
  beforeEach(() => {
    for (const spy of Object.values(api)) spy.mockReset()
    message.success.mockReset()
    message.error.mockReset()
    message.warning.mockReset()
    messageBox.confirm.mockReset()
    api.questionsPage.mockResolvedValue({
      records: [{ id: 1, subject: 1, qType: 1, chapter: '安全驾驶', title: '测试题目', answer: 'A' }],
      total: 1,
    })
    api.questionChapters.mockResolvedValue(['安全驾驶', '交通信号'])
    api.questionCreate.mockResolvedValue({})
    api.questionUpdate.mockResolvedValue({})
    api.questionDelete.mockResolvedValue({})
    api.questionImport.mockResolvedValue({})
    api.reportExportQuestions.mockResolvedValue(new Blob(['csv']))
    aiApi.ragStatus.mockReset()
    aiApi.ragIndexAsync.mockReset()
    aiApi.ragStatus.mockResolvedValue({ enabled: false, questionStats: { pendingSyncCount: 0 } })
    aiApi.ragIndexAsync.mockResolvedValue({ running: true, status: 'RUNNING' })
    messageBox.confirm.mockResolvedValue()
  })

  it('registers WsQuestionList name, renders aligned header actions, subject WsStatusBadge, and chapters-error banner', async () => {
    expect(QuestionList.name).toBe('WsQuestionList')
    api.questionChapters.mockRejectedValueOnce(new Error('章节不可用'))

    const wrapper = mountPage()
    await flushPromises()

    const actions = wrapper.get('[data-slot="ws-page-header-actions"]')
    expect(actions.find('[data-testid="question-import-btn"]').exists()).toBe(true)
    expect(actions.find('[data-testid="question-export-btn"]').exists()).toBe(true)
    expect(actions.find('[data-testid="question-add-btn"]').exists()).toBe(true)

    expect(wrapper.find('[data-testid="subject-filter-ALL"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="subject-filter-1"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="subject-filter-4"]').exists()).toBe(true)

    expect(wrapper.get('[data-slot="ws-status-badge"]').text()).toBe('科目一')
    expect(wrapper.get('[data-testid="chapters-error"]').text()).toContain('章节加载失败，题目列表仍可用')
    expect(wrapper.text()).toContain('测试题目')
  })

  it('fetches chapters and questions in parallel, caches chapters across pagination, and resets current=1 on subject change', async () => {
    const ch1 = deferred()
    const page1 = deferred()
    api.questionChapters.mockReturnValueOnce(ch1.promise)
    api.questionsPage.mockReturnValueOnce(page1.promise)

    const wrapper = mountPage()
    // Both requests must be dispatched concurrently before either resolves
    expect(api.questionChapters).toHaveBeenCalledTimes(1)
    expect(api.questionsPage).toHaveBeenCalledTimes(1)

    ch1.resolve(['安全驾驶', '法规基础'])
    page1.resolve({
      records: [{ id: 1, subject: 1, chapter: '安全驾驶', title: '第1页题目', answer: 'A' }],
      total: 25,
    })
    await flushPromises()

    // Pagination click reuses cached chapters for ALL without calling questionChapters again
    api.questionsPage.mockResolvedValueOnce({
      records: [{ id: 11, subject: 1, chapter: '安全驾驶', title: '第2页题目', answer: 'B' }],
      total: 25,
    })
    await wrapper.get('[data-testid="ws-pagination-next"]').trigger('click')
    await flushPromises()

    expect(api.questionsPage).toHaveBeenCalledTimes(2)
    expect(api.questionsPage).toHaveBeenLastCalledWith({ current: 2, size: 10 })
    expect(api.questionChapters).toHaveBeenCalledTimes(1)

    // Subject filter change resets current=1 and fetches chapters for subject 1
    api.questionChapters.mockResolvedValueOnce(['科一专章'])
    api.questionsPage.mockResolvedValueOnce({
      records: [{ id: 21, subject: 1, chapter: '科一专章', title: '科目一题目', answer: 'A' }],
      total: 5,
    })
    await wrapper.get('[data-testid="subject-filter-1"]').trigger('click')
    await flushPromises()

    expect(wrapper.vm.query.current).toBe(1)
    expect(api.questionChapters).toHaveBeenCalledTimes(2)
    expect(api.questionChapters).toHaveBeenLastCalledWith({ subject: 1 })
    expect(api.questionsPage).toHaveBeenLastCalledWith({ current: 1, size: 10, subject: 1 })

    // Switching back to ALL restores cached chapters without re-fetching questionChapters
    api.questionsPage.mockResolvedValueOnce({
      records: [{ id: 1, subject: 1, chapter: '安全驾驶', title: '全部题目', answer: 'A' }],
      total: 25,
    })
    await wrapper.get('[data-testid="subject-filter-ALL"]').trigger('click')
    await flushPromises()

    expect(api.questionChapters).toHaveBeenCalledTimes(2)
    expect(wrapper.vm.chapters).toEqual(['安全驾驶', '法规基础'])
  })

  it('fixes duplicate form.chapter binding in create/edit Dialog with single chapter field and subject/qType selectors', async () => {
    const wrapper = mountPage()
    await flushPromises()

    await wrapper.get('[data-testid="question-add-btn"]').trigger('click')
    await flushPromises()
    await nextTick()
    await flushPromises()

    const chapterInputs = document.body.querySelectorAll('[data-testid="question-chapter-input"]')
    expect(chapterInputs).toHaveLength(1)

    await new DOMWrapper(chapterInputs[0]).setValue('夜间灯光')
    expect(wrapper.vm.form.chapter).toBe('夜间灯光')

    const subj4 = document.body.querySelector('[data-testid="question-subject-option-4"]')
    expect(subj4).toBeTruthy()
    await new DOMWrapper(subj4).trigger('click')
    expect(wrapper.vm.form.subject).toBe(4)

    const qtype2 = document.body.querySelector('[data-testid="question-qtype-option-2"]')
    expect(qtype2).toBeTruthy()
    await new DOMWrapper(qtype2).trigger('click')
    expect(wrapper.vm.form.qType).toBe(2)

    const dialogContent = document.body.querySelector('[data-slot="dialog-content"]')
    expect(dialogContent.querySelector('[role="group"][aria-label="所属科目"]')).toBeTruthy()
    expect(dialogContent.querySelector('[role="group"][aria-label="题型"]')).toBeTruthy()
    expect(dialogContent.querySelectorAll('[role="radiogroup"]')).toHaveLength(0)
  })

  it('suppresses duplicate ElMessage.error on handled errors, supports KeepAlive refresh, and guards unmount', async () => {
    const wrapper = mountPage()
    await flushPromises()

    const handled = Object.assign(new Error('拦截器已提示'), { __handledByInterceptor: true })
    api.questionCreate.mockRejectedValueOnce(handled)
    wrapper.vm.openAdd()
    await wrapper.vm.save()

    api.questionDelete.mockRejectedValueOnce(handled)
    await wrapper.vm.del({ id: 1, title: '题目' })

    api.questionImport.mockRejectedValueOnce(handled)
    await wrapper.vm.doImport({ file: { raw: new Blob(['x']) }, onError: vi.fn() })

    api.reportExportQuestions.mockRejectedValueOnce(handled)
    await wrapper.vm.exportQuestions()

    expect(message.error).not.toHaveBeenCalled()

    // Disposed guard prevents post-unmount state writes or warnings
    const pendingCh = deferred()
    const pendingPg = deferred()
    api.questionChapters.mockReturnValueOnce(pendingCh.promise)
    api.questionsPage.mockReturnValueOnce(pendingPg.promise)
    const detached = mountPage()
    detached.unmount()

    pendingCh.reject(new Error('晚到章节失败'))
    pendingPg.resolve({ records: [{ id: 8, title: '晚到题目' }], total: 1 })
    await flushPromises()

    expect(detached.vm.table.records).toEqual([])
    expect(detached.vm.chapterError).toBe('')
    expect(message.warning).not.toHaveBeenCalled()

    // KeepAlive reactivation background refresh
    api.questionChapters.mockResolvedValueOnce(['安全驾驶'])
    api.questionsPage
      .mockResolvedValueOnce({ records: [{ id: 1, subject: 1, title: '初始题', answer: 'A' }], total: 1 })
      .mockResolvedValueOnce({ records: [{ id: 2, subject: 4, title: '后台刷新题', answer: 'AB' }], total: 1 })

    const activeView = ref('questions')
    const OtherView = defineComponent({ name: 'OtherView', render: () => h('div', 'other') })
    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, null, {
            default: () =>
              activeView.value === 'questions'
                ? h(QuestionList, { key: 'questions' })
                : h(OtherView, { key: 'other' }),
          })
      },
    })

    const hostWrapper = mount(Host, { attachTo: document.body, global: { stubs } })
    await flushPromises()
    expect(hostWrapper.text()).toContain('初始题')

    activeView.value = 'other'
    await nextTick()
    activeView.value = 'questions'
    await nextTick()

    expect(hostWrapper.find('[data-slot="ws-table-skeleton-row"]').exists()).toBe(false)
    await flushPromises()
    expect(hostWrapper.text()).toContain('后台刷新题')
  })

  it('displays pending RAG sync banner when ragStatus reports pendingSyncCount > 0 and triggers async incremental sync on click', async () => {
    aiApi.ragStatus.mockResolvedValue({
      enabled: true,
      questionStats: { pendingSyncCount: 5, pendingAddCount: 2, pendingUpdateCount: 3, pendingDeleteCount: 0 },
    })

    const wrapper = mountPage()
    await flushPromises()

    const banner = wrapper.get('[data-testid="question-rag-sync-banner"]')
    expect(banner.text()).toContain('5')

    await wrapper.get('[data-testid="question-rag-sync-now-btn"]').trigger('click')
    await flushPromises()

    expect(aiApi.ragIndexAsync).toHaveBeenCalledWith({ subject: null, rebuild: false })
    expect(message.success).toHaveBeenCalledWith(expect.stringContaining('同步'))
  })

  it('integrates AI quality audit drawer, fetches fresh question detail before opening edit dialog, preserves imageUrl, and adopts AI assist fields', async () => {
    copilotApi.questionAiDetail.mockReset()
    copilotApi.questionAiAssist.mockReset()
    copilotApi.questionAiAudit.mockReset()
    copilotApi.questionAiAudit.mockResolvedValue({
      subject: null,
      scannedCount: 10,
      totalCount: 10,
      truncated: false,
      healthScore: 90,
      missingAnalysisCount: 0,
      dirtyChapterCount: 0,
      formatAnomalyCount: 0,
      duplicatePairCount: 0,
      missingAnalysisItems: [],
      dirtyChapterItems: [],
      formatAnomalyItems: [],
      duplicatePairs: [],
    })
    copilotApi.questionAiDetail.mockResolvedValue({
      id: 42,
      subject: 4,
      qType: 1,
      title: '完整最新题干',
      optionA: '选项A内容',
      optionB: '选项B内容',
      optionC: '选项C内容',
      optionD: '选项D内容',
      answer: 'B',
      analysis: '原有解析',
      chapter: '安全行车',
      imageUrl: 'https://cdn.example.com/q42.jpg',
    })
    copilotApi.questionAiAssist.mockResolvedValue({
      suggestedAnalysis: 'AI 生成的规范解析',
      suggestedChapter: '文明驾驶',
      answerAudit: { status: 'MISMATCH', currentAnswer: 'B', suggestedAnswer: 'C', reason: 'C 更准确' },
      formatWarnings: [],
      duplicateCandidates: [],
      ragEvidence: [],
      source: 'LLM',
    })

    const wrapper = mountPage()
    await flushPromises()

    // Audit button exists and opening add dialog does NOT auto-trigger /assist
    expect(wrapper.find('[data-testid="question-audit-btn"]').exists()).toBe(true)
    await wrapper.get('[data-testid="question-audit-btn"]').trigger('click')
    await flushPromises()
    expect(wrapper.vm.auditDrawerOpen).toBe(true)

    // Jump from audit drawer to edit -> closes drawer first, fetches fresh full detail, preserves imageUrl
    await wrapper.vm.editFromAuditDrawer({ id: 42, snapshot: { id: 42, title: '旧摘要' } })
    await flushPromises()
    await nextTick()

    expect(wrapper.vm.auditDrawerOpen).toBe(false)
    expect(copilotApi.questionAiDetail).toHaveBeenCalledWith(42, { silentError: true })
    expect(wrapper.vm.dlg).toBe(true)
    expect(wrapper.vm.form.optionA).toBe('选项A内容')
    expect(wrapper.vm.form.imageUrl).toBe('https://cdn.example.com/q42.jpg')
    expect(copilotApi.questionAiAssist).not.toHaveBeenCalled()

    // Manually click AI assist inside edit dialog and adopt suggestions
    const assistBtn = document.body.querySelector('[data-testid="question-ai-assist-btn"]')
    expect(assistBtn).toBeTruthy()
    await new DOMWrapper(assistBtn).trigger('click')
    await flushPromises()

    await new DOMWrapper(document.body.querySelector('[data-testid="ai-assist-apply-chapter"]')).trigger('click')
    await new DOMWrapper(document.body.querySelector('[data-testid="ai-assist-apply-analysis"]')).trigger('click')
    await new DOMWrapper(document.body.querySelector('[data-testid="ai-assist-apply-answer"]')).trigger('click')

    expect(wrapper.vm.form.chapter).toBe('文明驾驶')
    expect(wrapper.vm.form.analysis).toBe('AI 生成的规范解析')
    expect(wrapper.vm.form.answer).toBe('C')
    expect(api.questionUpdate).not.toHaveBeenCalled()
  })

  it('closes auditDrawerOpen on KeepAlive deactivation', async () => {
    copilotApi.questionAiAudit.mockResolvedValue({
      subject: null,
      scannedCount: 1,
      totalCount: 1,
      truncated: false,
      healthScore: 100,
      missingAnalysisCount: 0,
      dirtyChapterCount: 0,
      formatAnomalyCount: 0,
      duplicatePairCount: 0,
      missingAnalysisItems: [],
      dirtyChapterItems: [],
      formatAnomalyItems: [],
      duplicatePairs: [],
    })

    const activeView = ref('questions')
    const OtherView = defineComponent({ name: 'OtherView', render: () => h('div', 'other') })
    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, null, {
            default: () =>
              activeView.value === 'questions'
                ? h(QuestionList, { key: 'questions', ref: 'qRef' })
                : h(OtherView, { key: 'other' }),
          })
      },
    })

    const host = mount(Host, { attachTo: document.body, global: { stubs } })
    await flushPromises()
    const qComp = host.vm.$refs.qRef
    await host.get('[data-testid="question-audit-btn"]').trigger('click')
    await flushPromises()
    expect(qComp.auditDrawerOpen).toBe(true)

    activeView.value = 'other'
    await nextTick()
    expect(qComp.auditDrawerOpen).toBe(false)
  })

  it('aborts editFromAuditDrawer on 404 or concurrent openAdd/KeepAlive deactivation', async () => {
    const wrapper = mountPage()
    await flushPromises()

    // 1. 404 on questionAiDetail -> warns and does NOT open stale snapshot dialog
    copilotApi.questionAiDetail.mockRejectedValueOnce(Object.assign(new Error('not found'), { code: 404 }))
    await wrapper.vm.editFromAuditDrawer({ id: 999, snapshot: { id: 999, title: '已删除题' } })
    await flushPromises()
    expect(wrapper.vm.dlg).toBe(false)
    expect(message.warning).toHaveBeenCalledWith('该题目已不存在，请刷新列表')

    // 2. In-flight questionAiDetail superseded by openAdd -> late response MUST NOT overwrite add dialog
    const slowDetail = deferred()
    copilotApi.questionAiDetail.mockReturnValueOnce(slowDetail.promise)
    const pendingJump = wrapper.vm.editFromAuditDrawer({ id: 42, snapshot: { id: 42, title: '旧题' } })
    await nextTick()
    wrapper.vm.openAdd()
    slowDetail.resolve({ id: 42, subject: 1, qType: 1, title: '迟到题目', answer: 'A' })
    await pendingJump
    await flushPromises()
    expect(wrapper.vm.form.id).toBeNull()
    expect(wrapper.vm.form.title).toBe('')
  })
})

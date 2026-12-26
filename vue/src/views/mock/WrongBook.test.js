import { DOMWrapper, enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { KeepAlive, defineComponent, h, nextTick, reactive, ref } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import WrongBook from './WrongBook.vue'

const { api, message, routerMock } = vi.hoisted(() => ({
  api: { wrongBookPage: vi.fn(), wrongBookDelete: vi.fn() },
  message: { success: vi.fn(), error: vi.fn() },
  routerMock: { push: vi.fn(), replace: vi.fn() },
}))
const routeMock = reactive({ path: '/app/wrong-book', query: {} })

vi.mock('@/api/biz', () => api)
vi.mock('element-plus', async (importOriginal) => ({ ...(await importOriginal()), ElMessage: message }))
vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal()),
  useRoute: () => routeMock,
  useRouter: () => routerMock,
}))

afterEach(() => {
  document.body.innerHTML = ''
})
enableAutoUnmount(afterEach)

function mountPage() {
  return mount(WrongBook, { attachTo: document.body })
}

function bodyWrapper() {
  return new DOMWrapper(document.body)
}

beforeEach(() => {
  vi.clearAllMocks()
  routeMock.path = '/app/wrong-book'
  routeMock.query = {}
  routerMock.replace.mockReset()
  api.wrongBookPage.mockReset().mockResolvedValue({ records: [], total: 0 })
  api.wrongBookDelete.mockReset().mockResolvedValue({})
})

describe('WrongBook resilience', () => {
  it('keeps the title and table, then recovers after a failed list request', async () => {
    api.wrongBookPage
      .mockRejectedValueOnce(new Error('错题服务离线'))
      .mockResolvedValue({ records: [{ wrong: { id: 1, questionId: 101, wrongTimes: 2 }, question: { title: '恢复题目' } }], total: 1 })
    const wrapper = mountPage()

    await flushPromises()

    expect(wrapper.text()).toContain('错题本')
    expect(wrapper.get('[data-testid="wrong-book-table"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('错题服务离线')
    expect(wrapper.get('[data-testid="wrong-book-retry"]').exists()).toBe(true)

    await wrapper.get('[data-testid="wrong-book-retry"]').trigger('click')
    await flushPromises()

    expect(wrapper.text()).not.toContain('错题服务离线')
    expect(wrapper.find('[data-testid="wrong-book-retry"]').exists()).toBe(false)
    expect(wrapper.vm.table.records).toHaveLength(1)
  })

  it('reports delete failures while preserving the existing records and row', async () => {
    api.wrongBookPage.mockResolvedValue({
      records: [{ wrong: { id: 7, questionId: 77, wrongTimes: 1 }, question: { title: '保留题目' } }],
      total: 1,
    })
    const wrapper = mountPage()
    await flushPromises()
    const recordsBeforeDelete = wrapper.vm.table.records
    expect(recordsBeforeDelete).toHaveLength(1)
    expect(wrapper.get('[data-testid="wrong-book-row-7"]').exists()).toBe(true)
    api.wrongBookDelete.mockRejectedValueOnce(new Error('移除失败'))

    await expect(wrapper.vm.remove(7)).resolves.toBeUndefined()
    expect(message.error).toHaveBeenCalledWith('移除失败')
    expect(wrapper.vm.table.records).toBe(recordsBeforeDelete)
    expect(wrapper.vm.table.records[0].wrong.id).toBe(7)
    expect(wrapper.get('[data-testid="wrong-book-row-7"]').exists()).toBe(true)
  })

  it('refreshes after successful delete and prevents duplicate deletes for the same ID', async () => {
    const wrapper = mountPage()
    await flushPromises()
    api.wrongBookDelete.mockClear()
    let resolveDelete
    api.wrongBookDelete.mockReturnValueOnce(new Promise((resolve) => { resolveDelete = resolve }))
    const first = wrapper.vm.remove(8)
    const second = wrapper.vm.remove(8)
    expect(api.wrongBookDelete).toHaveBeenCalledTimes(1)
    expect(api.wrongBookDelete).toHaveBeenCalledWith(8)
    resolveDelete({})
    await first
    await second
    await flushPromises()

    expect(message.success).toHaveBeenCalledWith('已移除')
    expect(api.wrongBookPage).toHaveBeenCalledTimes(2)
  })
})

describe('WrongBook Precision Zinc Studio workspace (WsWrongBook)', () => {
  const SAMPLE_ITEM = {
    wrong: { id: 21, questionId: 501, wrongTimes: 3, lastWrongAt: '2026-12-12 09:30:00' },
    question: {
      id: 501,
      subject: 1,
      qType: 1,
      chapter: '高速公路安全驾驶',
      title: '在高速公路上遇到浓雾天气时应如何操作？',
      optionA: '开启雾灯和危险报警闪光灯并尽快驶离',
      optionB: '继续保持最高限速行驶',
      optionC: '在行车道内紧急停车',
      optionD: '开启远光灯加速通过',
      answer: 'A',
      analysis: '浓雾天气能见度低，应开启雾灯、近光灯和危险报警闪光灯，减速并就近驶离高速。',
    },
  }

  it('declares WsWrongBook name, renders header CTA + total stats, and expands WrongItemVO options with emerald correct-answer highlight & analysis', async () => {
    expect(WrongBook.name).toBe('WsWrongBook')
    api.wrongBookPage.mockResolvedValueOnce({ records: [SAMPLE_ITEM], total: 14 })

    const wrapper = mountPage()
    await flushPromises()

    expect(wrapper.text()).toContain('错题总数')
    expect(wrapper.text()).toContain('14')
    expect(wrapper.text()).toContain('高速公路安全驾驶')

    await wrapper.get('[data-testid="wrong-book-go-exam"]').trigger('click')
    expect(routerMock.push).toHaveBeenCalledWith('/app/mock-exam')

    // Initially collapsed; row itself is not a clickable <tr>
    const rowEl = wrapper.get('[data-testid="wrong-book-row-21"]')
    expect(rowEl.classes()).not.toContain('cursor-pointer')
    expect(wrapper.find('[data-testid="wrong-book-detail-21"]').exists()).toBe(false)

    // Chevron toggle button is accessible with aria-expanded + aria-controls
    const chevronBtn = wrapper.get('[data-testid="wrong-book-chevron-21"]')
    expect(chevronBtn.attributes('aria-expanded')).toBe('false')
    expect(chevronBtn.attributes('aria-controls')).toBe('wrong-book-detail-21')
    expect(chevronBtn.attributes('aria-label')).toBe('展开错题解析')
    expect(wrapper.get('[data-testid="wrong-book-toggle-21"]').attributes('aria-controls')).toBe('wrong-book-detail-21')

    // Click chevron button to expand
    await chevronBtn.trigger('click')
    await nextTick()

    expect(chevronBtn.attributes('aria-expanded')).toBe('true')
    expect(chevronBtn.attributes('aria-label')).toBe('收起错题解析')
    const detail = wrapper.get('[data-testid="wrong-book-detail-21"]')
    expect(detail.attributes('id')).toBe('wrong-book-detail-21')
    expect(detail.text()).toContain('开启雾灯和危险报警闪光灯并尽快驶离')
    expect(detail.text()).toContain('继续保持最高限速行驶')
    expect(detail.text()).toContain('浓雾天气能见度低')
    const correctOption = detail.get('[data-option-key="A"]')
    expect(correctOption.attributes('data-correct-option')).toBe('true')
    expect(correctOption.classes().join(' ')).toContain('emerald')
    expect(detail.get('[data-option-key="B"]').attributes('data-correct-option')).toBe('false')

    // Click 查看解析 / 收起解析 button to collapse
    await wrapper.get('[data-testid="wrong-book-toggle-21"]').trigger('click')
    await nextTick()
    expect(wrapper.find('[data-testid="wrong-book-detail-21"]').exists()).toBe(false)
  })

  it('requires WsConfirmDialog confirmation before deleting a wrong question from the UI', async () => {
    api.wrongBookPage
      .mockResolvedValueOnce({ records: [SAMPLE_ITEM], total: 1 })
      .mockResolvedValueOnce({ records: [], total: 0 })

    const wrapper = mountPage()
    await flushPromises()

    await wrapper.get('[data-testid="wrong-book-delete-btn-21"]').trigger('click')
    await nextTick()

    expect(api.wrongBookDelete).not.toHaveBeenCalled()
    expect(bodyWrapper().find('[data-slot="ws-confirm-dialog"]').exists()).toBe(true)

    await bodyWrapper().get('[data-testid="ws-confirm-cancel"]').trigger('click')
    await nextTick()
    expect(api.wrongBookDelete).not.toHaveBeenCalled()
    expect(wrapper.vm.pendingDeleteRow).toBeNull()

    await wrapper.get('[data-testid="wrong-book-delete-btn-21"]').trigger('click')
    await nextTick()
    await bodyWrapper().get('[data-testid="ws-confirm-submit"]').trigger('click')
    await flushPromises()

    expect(api.wrongBookDelete).toHaveBeenCalledWith(21)
    expect(message.success).toHaveBeenCalledWith('已移除')
  })

  it('Review Focus #4: steps back to current - 1 and reloads when deleting the last remaining row on page > 1', async () => {
    api.wrongBookPage
      .mockResolvedValueOnce({ records: [SAMPLE_ITEM], total: 11 })
      .mockResolvedValueOnce({ records: [{ wrong: { id: 10, questionId: 100, wrongTimes: 1 }, question: { title: '第一页错题' } }], total: 10 })

    const wrapper = mountPage()
    await flushPromises()

    // Simulate being on page 2 with only 1 remaining row
    wrapper.vm.query.current = 2
    await wrapper.vm.remove(21)
    await flushPromises()

    expect(wrapper.vm.query.current).toBe(1)
    expect(api.wrongBookPage).toHaveBeenLastCalledWith({ current: 1, size: 10 })
    expect(wrapper.text()).toContain('第一页错题')
  })

  it('keeps current page when deleting one of multiple rows on page > 1', async () => {
    const secondItem = {
      wrong: { id: 22, questionId: 502, wrongTimes: 1, lastWrongAt: '2026-12-12 09:35:00' },
      question: { id: 502, subject: 4, title: '另一道错题', answer: 'B' },
    }
    api.wrongBookPage
      .mockResolvedValueOnce({ records: [SAMPLE_ITEM, secondItem], total: 12 })
      .mockResolvedValueOnce({ records: [secondItem], total: 11 })

    const wrapper = mountPage()
    await flushPromises()

    wrapper.vm.query.current = 2
    await wrapper.vm.remove(21)
    await flushPromises()

    expect(wrapper.vm.query.current).toBe(2)
    expect(api.wrongBookPage).toHaveBeenLastCalledWith({ current: 2, size: 10 })
  })

  it('uses WsErrorBanner, suppresses handled API errors, ignores stale loads, and closes confirm dialog on KeepAlive deactivation', async () => {
    const first = deferred()
    const second = deferred()
    api.wrongBookPage
      .mockReturnValueOnce(first.promise)
      .mockReturnValueOnce(second.promise)

    const wrapper = mountPage()
    await flushPromises()
    const reload = wrapper.vm.load()

    second.resolve({ records: [SAMPLE_ITEM], total: 1 })
    await reload
    await flushPromises()
    expect(wrapper.vm.table.records[0].wrong.id).toBe(21)

    first.resolve({ records: [{ wrong: { id: 99 }, question: { title: '旧响应' } }], total: 1 })
    await flushPromises()
    expect(wrapper.vm.table.records[0].wrong.id).toBe(21)

    const handled = Object.assign(new Error('已处理'), { __handledByInterceptor: true })
    api.wrongBookDelete.mockRejectedValueOnce(handled)
    await wrapper.vm.remove(21)
    expect(message.error).not.toHaveBeenCalled()

    api.wrongBookPage.mockRejectedValueOnce(new Error('错题本接口超时'))
    wrapper.vm.table.records = []
    await wrapper.vm.load()
    await flushPromises()
    expect(wrapper.find('.local-error').exists()).toBe(false)
    expect(wrapper.get('[data-testid="wrong-book-error"]').attributes('data-slot')).toBe('ws-error-banner')
    expect(wrapper.find('[data-slot="ws-empty-state"]').exists()).toBe(false)

    wrapper.unmount()

    // KeepAlive deactivation closes open confirm dialog and onActivated triggers silent background refresh
    const bgRefresh = deferred()
    api.wrongBookPage
      .mockResolvedValueOnce({ records: [SAMPLE_ITEM], total: 1 })
      .mockReturnValueOnce(bgRefresh.promise)
    const activeView = ref('wrong-book')
    const wrongBookRef = ref(null)
    const OtherView = defineComponent({ name: 'OtherView', render: () => h('div', 'other') })
    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, null, {
            default: () =>
              activeView.value === 'wrong-book'
                ? h(WrongBook, { key: 'wrong-book', ref: wrongBookRef })
                : h(OtherView, { key: 'other' }),
          })
      },
    })

    const hostWrapper = mount(Host, { attachTo: document.body })
    await flushPromises()
    await hostWrapper.get('[data-testid="wrong-book-delete-btn-21"]').trigger('click')
    await nextTick()
    expect(bodyWrapper().find('[data-slot="ws-confirm-dialog"]').exists()).toBe(true)

    activeView.value = 'other'
    await nextTick()
    await flushPromises()
    expect(bodyWrapper().find('[data-slot="ws-confirm-dialog"]').exists()).toBe(false)

    activeView.value = 'wrong-book'
    await nextTick()
    expect(hostWrapper.text()).toContain('高速公路安全驾驶')
    expect(hostWrapper.find('[data-slot="ws-table-skeleton-row"]').exists()).toBe(false)

    bgRefresh.resolve({
      records: [{ wrong: { id: 33, questionId: 900, wrongTimes: 1 }, question: { title: '新增错题' } }],
      total: 1,
    })
    await flushPromises()
    expect(hostWrapper.text()).toContain('新增错题')
  })

  it('auto-applies route.query.subject & chapter on load, shows removable chapter chip, and reacts to route query updates', async () => {
    routeMock.query = { subject: '1', chapter: '交通标志' }
    api.wrongBookPage.mockResolvedValue({ records: [SAMPLE_ITEM], total: 1 })

    const wrapper = mountPage()
    await flushPromises()

    expect(api.wrongBookPage).toHaveBeenCalledWith({
      current: 1,
      size: 10,
      subject: 1,
      chapter: '交通标志',
    })
    const chip = wrapper.get('[data-testid="wrong-book-chapter-chip"]')
    expect(chip.text()).toContain('章节筛选：交通标志')

    // Clicking clear button clears chapter filter, updates route query, and reloads
    api.wrongBookPage.mockClear()
    await wrapper.get('[data-testid="wrong-book-clear-chapter"]').trigger('click')
    await flushPromises()

    expect(wrapper.find('[data-testid="wrong-book-chapter-chip"]').exists()).toBe(false)
    expect(routerMock.replace).toHaveBeenCalledWith({ query: { subject: '1' } })
    expect(api.wrongBookPage).toHaveBeenCalledWith({
      current: 1,
      size: 10,
      subject: 1,
    })

    // Navigating from Agent dashboard to another chapter updates filter reactively
    api.wrongBookPage.mockClear()
    routeMock.query = { subject: '4', chapter: '安全文明驾驶' }
    await nextTick()
    await flushPromises()

    expect(wrapper.get('[data-testid="wrong-book-chapter-chip"]').text()).toContain('章节筛选：安全文明驾驶')
    expect(api.wrongBookPage).toHaveBeenCalledWith({
      current: 1,
      size: 10,
      subject: 4,
      chapter: '安全文明驾驶',
    })
  })

  it('ignores route query changes while KeepAlive-deactivated on another route, and syncs cleanly once on reactivation', async () => {
    routeMock.path = '/app/wrong-book'
    routeMock.query = { subject: '1', chapter: '交通标志' }
    api.wrongBookPage.mockResolvedValue({ records: [SAMPLE_ITEM], total: 1 })

    const activeView = ref('wrong-book')
    const OtherView = defineComponent({ name: 'OtherView', render: () => h('div', 'other') })
    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, null, {
            default: () =>
              activeView.value === 'wrong-book'
                ? h(WrongBook, { key: 'wrong-book' })
                : h(OtherView, { key: 'other' }),
          })
      },
    })

    const hostWrapper = mount(Host, { attachTo: document.body })
    await flushPromises()
    expect(api.wrongBookPage).toHaveBeenCalledTimes(1)

    // Deactivate WrongBook and navigate to another route whose query also uses `subject`
    activeView.value = 'other'
    await nextTick()
    api.wrongBookPage.mockClear()

    routeMock.path = '/app/mock-exam'
    routeMock.query = { subject: '4', mode: 'simulation' }
    await nextTick()
    await flushPromises()

    expect(api.wrongBookPage).not.toHaveBeenCalled()

    // Navigate back to WrongBook with a new chapter filter: triggers exactly one load
    routeMock.path = '/app/wrong-book'
    routeMock.query = { subject: '4', chapter: '灯光使用' }
    activeView.value = 'wrong-book'
    await nextTick()
    await flushPromises()

    expect(api.wrongBookPage).toHaveBeenCalledTimes(1)
    expect(api.wrongBookPage).toHaveBeenCalledWith({
      current: 1,
      size: 10,
      subject: 4,
      chapter: '灯光使用',
    })
    expect(hostWrapper.get('[data-testid="wrong-book-chapter-chip"]').text()).toContain('章节筛选：灯光使用')
  })

  it('keeps subject=null without snapping back when switching to 全部 then clearing chapter filter', async () => {
    routeMock.path = '/app/wrong-book'
    routeMock.query = { subject: '1', chapter: '交通标志' }
    routerMock.replace.mockImplementation(({ query: nextQuery }) => {
      routeMock.query = { ...nextQuery }
    })
    api.wrongBookPage.mockResolvedValue({ records: [SAMPLE_ITEM], total: 1 })

    const wrapper = mountPage()
    await flushPromises()
    api.wrongBookPage.mockClear()

    // Switch subject from 科目一 -> 全部
    await wrapper.get('[data-testid="wrong-book-subject-ALL"]').trigger('click')
    await nextTick()
    await flushPromises()

    expect(wrapper.vm.query.subject).toBeNull()
    expect(routeMock.query).toEqual({ chapter: '交通标志' })
    expect(api.wrongBookPage).toHaveBeenCalledTimes(1)
    expect(api.wrongBookPage).toHaveBeenCalledWith({
      current: 1,
      size: 10,
      chapter: '交通标志',
    })

    // Now clear the chapter chip: subject must stay null and no duplicate fetch occurs
    api.wrongBookPage.mockClear()
    await wrapper.get('[data-testid="wrong-book-clear-chapter"]').trigger('click')
    await nextTick()
    await flushPromises()

    expect(wrapper.vm.query.subject).toBeNull()
    expect(wrapper.vm.query.chapter).toBe('')
    expect(routeMock.query).toEqual({})
    expect(api.wrongBookPage).toHaveBeenCalledTimes(1)
    expect(api.wrongBookPage).toHaveBeenCalledWith({
      current: 1,
      size: 10,
    })
  })

  it('offers AI tutor drawer toggle and targeted 10-question similar-practice jump inside expanded wrong-book detail', async () => {
    api.wrongBookPage.mockResolvedValueOnce({ records: [SAMPLE_ITEM], total: 1 })

    const wrapper = mount(WrongBook, {
      attachTo: document.body,
      global: {
        stubs: {
          QuestionAiTutorDrawer: {
            props: ['open', 'question', 'sourceContext', 'guest'],
            emits: ['update:open', 'practice-similar'],
            template: '<div v-if="open" data-testid="stub-wrong-tutor" :data-ctx="sourceContext" :data-qid="String(question?.id)" :data-guest="String(guest)" />',
          },
        },
      },
    })
    await flushPromises()

    await wrapper.get('[data-testid="wrong-book-chevron-21"]').trigger('click')
    await nextTick()

    const tutorBtn = wrapper.get('[data-testid="wrong-book-ai-tutor-21"]')
    const drillBtn = wrapper.get('[data-testid="wrong-book-practice-similar-21"]')
    expect(tutorBtn.text()).toContain('AI 秒懂解析')
    expect(drillBtn.text()).toContain('举一反三')

    await tutorBtn.trigger('click')
    await nextTick()
    const drawer = wrapper.get('[data-testid="stub-wrong-tutor"]')
    expect(drawer.attributes('data-ctx')).toBe('WRONG_BOOK')
    expect(drawer.attributes('data-qid')).toBe('501')
    expect(drawer.attributes('data-guest')).toBe('false')

    await drillBtn.trigger('click')
    expect(routerMock.push).toHaveBeenCalledWith({
      path: '/app/mock-exam',
      query: {
        subject: '1',
        mode: 'smart-drill',
        seedIds: '501',
        count: '10',
        autoStart: '1',
      },
    })
  })
})

function deferred() {
  let resolve
  let reject
  const promise = new Promise((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { KeepAlive, defineComponent, h, nextTick, reactive, ref } from 'vue'
import MockRecords from './MockRecords.vue'

const { api, routerMock } = vi.hoisted(() => ({
  api: { mockRecords: vi.fn() },
  routerMock: { push: vi.fn() },
}))
const store = reactive({ isCoach: false, isStudent: true })

vi.mock('@/api/biz', () => api)
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal()),
  useRouter: () => routerMock,
}))

afterEach(() => {
  document.body.innerHTML = ''
})
enableAutoUnmount(afterEach)

function mountPage() {
  return mount(MockRecords, { attachTo: document.body })
}

beforeEach(() => {
  vi.clearAllMocks()
  store.isCoach = false
  store.isStudent = true
  api.mockRecords.mockResolvedValue({ records: [], total: 0 })
})

describe('MockRecords resilience', () => {
  it('keeps the title and table, then recovers after a failed list request', async () => {
    api.mockRecords
      .mockRejectedValueOnce(new Error('记录服务离线'))
      .mockResolvedValue({ records: [{ id: 1, subject: 1, score: 95, correctCount: 95, totalCount: 100, durationSec: 75 }], total: 1 })
    const wrapper = mountPage()

    await flushPromises()

    expect(wrapper.text()).toContain('模拟考试记录')
    expect(wrapper.get('[data-testid="mock-records-table"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('记录服务离线')
    expect(wrapper.get('[data-testid="mock-records-retry"]').exists()).toBe(true)

    await wrapper.get('[data-testid="mock-records-retry"]').trigger('click')
    await flushPromises()

    expect(wrapper.text()).not.toContain('记录服务离线')
    expect(wrapper.find('[data-testid="mock-records-retry"]').exists()).toBe(false)
    expect(wrapper.vm.table.records).toHaveLength(1)
  })
})

describe('MockRecords Precision Zinc Studio workspace (WsMockRecords)', () => {
  it('declares WsMockRecords name, computes 4 KPI stats, and formats subject, pass badge, and duration', async () => {
    expect(MockRecords.name).toBe('WsMockRecords')
    api.mockRecords.mockResolvedValueOnce({
      records: [
        { id: 1, subject: 1, score: 96, correctCount: 96, totalCount: 100, durationSec: 75, createTime: '2026-12-10 10:00:00' },
        { id: 2, subject: 4, score: 84, correctCount: 42, totalCount: 50, durationSec: 45, createTime: '2026-12-11 11:00:00' },
      ],
      total: 12,
    })

    const wrapper = mountPage()
    await flushPromises()

    const cards = wrapper.findAll('[data-slot="ws-stat-card"]')
    expect(cards).toHaveLength(4)
    expect(cards[0].text()).toContain('本页考试次数')
    expect(cards[0].text()).toContain('2')
    expect(cards[1].text()).toContain('及格率')
    expect(cards[1].text()).toContain('50%')
    expect(cards[2].text()).toContain('最高分')
    expect(cards[2].text()).toContain('96')
    expect(cards[3].text()).toContain('平均分')
    expect(cards[3].text()).toContain('90')

    const text = wrapper.text()
    expect(text).toContain('科目一')
    expect(text).toContain('科目四')
    expect(text).toContain('及格')
    expect(text).toContain('不及格')
    expect(text).toContain('1分15秒')
    expect(text).toContain('45秒')
  })

  it('filters by server subject pills, resets current page to 1, and forwards subject to mockRecords', async () => {
    api.mockRecords.mockResolvedValue({ records: [], total: 25 })
    const wrapper = mountPage()
    await flushPromises()

    wrapper.vm.query.current = 3
    await wrapper.get('[data-testid="mock-records-subject-1"]').trigger('click')
    await flushPromises()

    expect(wrapper.vm.query.current).toBe(1)
    expect(api.mockRecords).toHaveBeenLastCalledWith({ current: 1, size: 10, subject: 1 })
    expect(wrapper.get('[data-testid="mock-records-subject-1"]').attributes('aria-pressed')).toBe('true')

    await wrapper.get('[data-testid="mock-records-subject-4"]').trigger('click')
    await flushPromises()
    expect(api.mockRecords).toHaveBeenLastCalledWith({ current: 1, size: 10, subject: 4 })

    await wrapper.get('[data-testid="mock-records-subject-all"]').trigger('click')
    await flushPromises()
    expect(api.mockRecords).toHaveBeenLastCalledWith({ current: 1, size: 10, subject: undefined })
  })

  it('renders WsErrorBanner above WsDataTable, empty state CTA, and ignores stale or post-unmount responses', async () => {
    const first = deferred()
    const second = deferred()
    api.mockRecords
      .mockReturnValueOnce(first.promise)
      .mockReturnValueOnce(second.promise)

    const wrapper = mountPage()
    await flushPromises()
    const reload = wrapper.vm.load()

    second.resolve({ records: [{ id: 2, subject: 4, score: 92, correctCount: 46, totalCount: 50, durationSec: 120 }], total: 1 })
    await reload
    await flushPromises()
    expect(wrapper.vm.table.records[0].id).toBe(2)

    first.resolve({ records: [{ id: 1, subject: 1, score: 60, correctCount: 60, totalCount: 100, durationSec: 30 }], total: 1 })
    await flushPromises()
    expect(wrapper.vm.table.records[0].id).toBe(2)

    api.mockRecords.mockResolvedValueOnce({ records: [], total: 0 })
    await wrapper.vm.load()
    await flushPromises()
    await wrapper.get('[data-testid="mock-records-empty-go-exam"]').trigger('click')
    expect(routerMock.push).toHaveBeenCalledWith('/app/mock-exam')

    api.mockRecords.mockRejectedValueOnce(new Error('接口超时'))
    await wrapper.vm.load()
    await flushPromises()
    const errorBanner = wrapper.get('[data-testid="mock-records-error"]')
    const tableEl = wrapper.get('[data-testid="mock-records-table"]')
    expect(errorBanner.attributes('data-slot')).toBe('ws-error-banner')
    expect(errorBanner.element.compareDocumentPosition(tableEl.element)).toBe(Node.DOCUMENT_POSITION_FOLLOWING)
    // Minor #4: Do not stack WsEmptyState directly below WsErrorBanner when error is present
    expect(wrapper.find('[data-slot="ws-empty-state"]').exists()).toBe(false)
  })

  it('ignores null/undefined/empty scores when computing max and average KPI stats', async () => {
    api.mockRecords.mockResolvedValueOnce({
      records: [
        { id: 1, subject: 1, score: 94, correctCount: 94, totalCount: 100, durationSec: 60 },
        { id: 2, subject: 1, score: null, correctCount: null, totalCount: 100, durationSec: null },
        { id: 3, subject: 4, score: '', correctCount: undefined, totalCount: 50, durationSec: '' },
      ],
      total: 3,
    })

    const wrapper = mountPage()
    await flushPromises()

    const cards = wrapper.findAll('[data-slot="ws-stat-card"]')
    expect(cards[2].text()).toContain('94 分')
    expect(cards[3].text()).toContain('94 分')
  })

  it('formats fractional average score up to 2 decimal places without trailing zeros', async () => {
    api.mockRecords.mockResolvedValueOnce({
      records: [
        { id: 1, subject: 1, score: 90, correctCount: 90, totalCount: 100, durationSec: 60 },
        { id: 2, subject: 1, score: 86, correctCount: 86, totalCount: 100, durationSec: 60 },
        { id: 3, subject: 1, score: 84, correctCount: 84, totalCount: 100, durationSec: 60 },
      ],
      total: 3,
    })

    const wrapper = mountPage()
    await flushPromises()

    const cards = wrapper.findAll('[data-slot="ws-stat-card"]')
    expect(cards[3].text()).toContain('86.67 分')
  })

  it('silently refreshes records on KeepAlive onActivated without flashing loading skeleton', async () => {
    const refreshDeferred = deferred()
    api.mockRecords
      .mockResolvedValueOnce({ records: [{ id: 1, subject: 1, score: 88, correctCount: 88, totalCount: 100, durationSec: 80 }], total: 1 })
      .mockReturnValueOnce(refreshDeferred.promise)

    const activeView = ref('records')
    const OtherView = defineComponent({ name: 'OtherView', render: () => h('div', 'other') })
    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, null, {
            default: () =>
              activeView.value === 'records'
                ? h(MockRecords, { key: 'records' })
                : h(OtherView, { key: 'other' }),
          })
      },
    })

    const wrapper = mount(Host, { attachTo: document.body })
    await flushPromises()
    expect(wrapper.text()).toContain('88')

    activeView.value = 'other'
    await nextTick()
    activeView.value = 'records'
    await nextTick()

    expect(api.mockRecords).toHaveBeenCalledTimes(2)
    // Existing row stays visible (no skeleton flash) while background refresh is in flight
    expect(wrapper.text()).toContain('88')
    expect(wrapper.find('[data-slot="ws-table-skeleton-row"]').exists()).toBe(false)

    refreshDeferred.resolve({
      records: [
        { id: 2, subject: 4, score: 98, correctCount: 49, totalCount: 50, durationSec: 95 },
        { id: 1, subject: 1, score: 88, correctCount: 88, totalCount: 100, durationSec: 80 },
      ],
      total: 2,
    })
    await flushPromises()
    expect(wrapper.text()).toContain('98')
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

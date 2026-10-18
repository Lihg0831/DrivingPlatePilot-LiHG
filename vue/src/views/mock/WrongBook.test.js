import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import WrongBook from './WrongBook.vue'

const { api, message } = vi.hoisted(() => ({
  api: { wrongBookPage: vi.fn(), wrongBookDelete: vi.fn() },
  message: { success: vi.fn(), error: vi.fn() },
}))

vi.mock('@/api/biz', () => api)
vi.mock('element-plus', async (importOriginal) => ({ ...(await importOriginal()), ElMessage: message }))

const stubs = {
  ElCard: { template: '<section><header><slot name="header" /></header><slot /></section>' },
  ElTable: { props: ['data'], template: '<div data-testid="wrong-book-table"><div v-for="row in data" :key="row.wrong.id" :data-testid="`wrong-book-row-${row.wrong.id}`">{{ row.question.title }}</div><slot /></div>' },
  ElTableColumn: true,
  ElPagination: true,
  ElButton: { props: ['disabled'], template: '<button :disabled="disabled" @click="$emit(\'click\')"><slot /></button>' },
}

beforeEach(() => {
  vi.clearAllMocks()
  api.wrongBookPage.mockResolvedValue({ records: [], total: 0 })
  api.wrongBookDelete.mockResolvedValue({})
})

describe('WrongBook resilience', () => {
  it('keeps the title and table, then recovers after a failed list request', async () => {
    api.wrongBookPage.mockRejectedValueOnce(new Error('错题服务离线')).mockResolvedValue({ records: [{ wrong: { id: 1 }, question: { title: '恢复题目' } }], total: 1 })
    const wrapper = mount(WrongBook, { global: { stubs } })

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
    api.wrongBookPage.mockResolvedValue({ records: [{ wrong: { id: 7 }, question: { title: '保留题目' } }], total: 1 })
    const wrapper = mount(WrongBook, { global: { stubs } })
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
    const wrapper = mount(WrongBook, { global: { stubs } })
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

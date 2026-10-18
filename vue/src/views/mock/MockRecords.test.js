import { beforeEach, describe, expect, it, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import MockRecords from './MockRecords.vue'

const { api, store } = vi.hoisted(() => ({
  api: { mockRecords: vi.fn() },
  store: { isCoach: false },
}))

vi.mock('@/api/biz', () => api)
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))

const stubs = {
  ElCard: { template: '<section><header><slot name="header" /></header><slot /></section>' },
  ElTable: { template: '<div data-testid="mock-records-table"><slot /></div>' },
  ElTableColumn: true,
  ElPagination: true,
  ElButton: { template: '<button @click="$emit(\'click\')"><slot /></button>' },
}

beforeEach(() => {
  vi.clearAllMocks()
  api.mockRecords.mockResolvedValue({ records: [], total: 0 })
})

describe('MockRecords resilience', () => {
  it('keeps the title and table, then recovers after a failed list request', async () => {
    api.mockRecords.mockRejectedValueOnce(new Error('记录服务离线')).mockResolvedValue({ records: [{ score: 95 }], total: 1 })
    const wrapper = mount(MockRecords, { global: { stubs } })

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

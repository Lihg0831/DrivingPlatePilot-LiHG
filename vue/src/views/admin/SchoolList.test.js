import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import SchoolList from './SchoolList.vue'

const api = vi.hoisted(() => ({
  schoolsPage: vi.fn(),
  schoolCreate: vi.fn(),
}))
const message = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn() }))

vi.mock('@/api/biz', () => api)
vi.mock('element-plus', async (importOriginal) => ({ ...(await importOriginal()), ElMessage: message }))

const stubs = {
  ElCard: { template: '<section><slot name="header" /><slot /></section>' },
  ElButton: {
    props: ['loading', 'disabled'],
    template: '<button :data-loading="loading" :disabled="disabled" @click="$emit(\'click\')"><slot /></button>',
  },
  ElTable: {
    props: ['data'],
    template: '<div data-testid="school-table"><span v-for="row in data" :key="row.id">{{ row.name }}</span><slot /></div>',
  },
  ElTableColumn: true,
  ElPagination: true,
  ElDialog: { props: ['modelValue'], template: '<div v-if="modelValue" role="dialog"><slot /><slot name="footer" /></div>' },
  ElForm: { template: '<form><slot /></form>' },
  ElFormItem: { template: '<div><slot /></div>' },
  ElInput: true,
  ElInputNumber: true,
}

function mountPage() {
  return mount(SchoolList, { global: { stubs } })
}

describe('SchoolList resilience', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.schoolsPage.mockResolvedValue({ records: [{ id: 1, name: '平安驾校' }], total: 1 })
    api.schoolCreate.mockResolvedValue({})
  })

  it('keeps the table and retries a failed page load without an unhandled rejection', async () => {
    api.schoolsPage.mockRejectedValueOnce(new Error('驾校服务暂时不可用'))
    const wrapper = mountPage()
    await flushPromises()

    expect(wrapper.get('[data-testid="school-table"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('驾校服务暂时不可用')
    await wrapper.get('[data-testid="schools-retry"]').trigger('click')
    await flushPromises()

    expect(wrapper.text()).not.toContain('驾校服务暂时不可用')
    expect(wrapper.text()).toContain('平安驾校')
  })

  it('keeps the form open after a failed create and prevents duplicate submits', async () => {
    let resolveCreate
    api.schoolCreate.mockReturnValueOnce(new Promise((resolve) => { resolveCreate = resolve }))
    const wrapper = mountPage()
    await flushPromises()
    wrapper.vm.openAdd()
    wrapper.vm.form.name = '待创建驾校'

    const first = wrapper.vm.save()
    const second = wrapper.vm.save()
    expect(api.schoolCreate).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.submitting).toBe(true)
    resolveCreate()
    await Promise.all([first, second])

    api.schoolCreate.mockRejectedValueOnce(new Error('创建失败'))
    wrapper.vm.openAdd()
    wrapper.vm.form.name = '保留表单'
    await expect(wrapper.vm.save()).resolves.toBeUndefined()

    expect(message.error).toHaveBeenCalledWith('创建失败')
    expect(wrapper.vm.dlg).toBe(true)
    expect(wrapper.vm.form.name).toBe('保留表单')
    expect(wrapper.vm.submitting).toBe(false)
  })

  it('does not let an older page response overwrite a newer refresh', async () => {
    const requests = []
    api.schoolsPage.mockImplementation(() => new Promise((resolve, reject) => requests.push({ resolve, reject })))
    const wrapper = mountPage()
    await flushPromises()
    const refresh = wrapper.vm.load()
    requests[1].resolve({ records: [{ id: 2, name: '新数据' }], total: 1 })
    await flushPromises()
    requests[0].resolve({ records: [{ id: 1, name: '旧数据' }], total: 1 })
    await refresh
    await flushPromises()

    expect(wrapper.vm.table.records[0].name).toBe('新数据')
    expect(wrapper.vm.loading).toBe(false)
  })

  it('keeps existing rows visible when a refresh fails', async () => {
    const wrapper = mountPage()
    await flushPromises()
    api.schoolsPage.mockRejectedValueOnce(new Error('刷新失败'))
    await wrapper.vm.load()

    expect(wrapper.vm.table.records[0].name).toBe('平安驾校')
    expect(wrapper.get('[data-testid="schools-error"]').exists()).toBe(true)
  })
})

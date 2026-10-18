import { flushPromises, mount } from '@vue/test-utils'
import { reactive } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import UserList from './UserList.vue'

const api = vi.hoisted(() => ({
  usersPage: vi.fn(),
  userCreateCoach: vi.fn(),
  userCreateStudent: vi.fn(),
  reportExportUsers: vi.fn(),
}))
const message = vi.hoisted(() => ({ success: vi.fn(), error: vi.fn() }))
const store = reactive({ isAdmin: true, isSchool: false, user: { schoolId: 9 } })

vi.mock('@/api/biz', () => api)
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('@/utils/download', () => ({ downloadBlob: vi.fn() }))
vi.mock('element-plus', async (importOriginal) => ({ ...(await importOriginal()), ElMessage: message }))

const stubs = {
  ElCard: { template: '<section><slot name="header" /><slot /></section>' },
  ElButton: {
    props: ['loading', 'disabled'],
    template: '<button :data-loading="loading" :disabled="disabled" @click="$emit(\'click\')"><slot /></button>',
  },
  ElTable: {
    props: ['data'],
    template: '<div data-testid="user-table"><span v-for="row in data" :key="row.id">{{ row.nickname }}</span><slot /></div>',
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
  return mount(UserList, { global: { stubs } })
}

describe('UserList resilience', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.usersPage.mockResolvedValue({ records: [{ id: 1, nickname: '张三' }], total: 1 })
    api.userCreateCoach.mockResolvedValue({})
    api.userCreateStudent.mockResolvedValue({})
  })

  it('keeps the table and retries a failed page load without an unhandled rejection', async () => {
    api.usersPage.mockRejectedValueOnce(new Error('账号服务暂时不可用'))
    const wrapper = mountPage()
    await flushPromises()

    expect(wrapper.get('[data-testid="user-table"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('账号服务暂时不可用')
    await wrapper.get('[data-testid="users-retry"]').trigger('click')
    await flushPromises()

    expect(wrapper.text()).not.toContain('账号服务暂时不可用')
    expect(wrapper.text()).toContain('张三')
  })

  it('reports coach creation failures while retaining the form state', async () => {
    api.userCreateCoach.mockRejectedValueOnce(new Error('教练创建失败'))
    const wrapper = mountPage()
    await flushPromises()
    wrapper.vm.openCoach()
    wrapper.vm.coachForm.nickname = '保留教练'

    await expect(wrapper.vm.saveCoach()).resolves.toBeUndefined()

    expect(message.error).toHaveBeenCalledWith('教练创建失败')
    expect(wrapper.vm.coachDlg).toBe(true)
    expect(wrapper.vm.coachForm.nickname).toBe('保留教练')
    expect(wrapper.vm.submitting).toBe(false)
  })

  it('prevents duplicate student submissions and reports failure', async () => {
    let resolveCreate
    api.userCreateStudent.mockReturnValueOnce(new Promise((resolve) => { resolveCreate = resolve }))
    const wrapper = mountPage()
    await flushPromises()
    wrapper.vm.openStudent()
    const first = wrapper.vm.saveStudent()
    const second = wrapper.vm.saveStudent()

    expect(api.userCreateStudent).toHaveBeenCalledTimes(1)
    expect(wrapper.vm.submitting).toBe(true)
    resolveCreate()
    await Promise.all([first, second])

    api.userCreateStudent.mockRejectedValueOnce(new Error('学员创建失败'))
    wrapper.vm.openStudent()
    wrapper.vm.stuForm.nickname = '保留学员'
    await expect(wrapper.vm.saveStudent()).resolves.toBeUndefined()

    expect(message.error).toHaveBeenCalledWith('学员创建失败')
    expect(wrapper.vm.stuDlg).toBe(true)
    expect(wrapper.vm.stuForm.nickname).toBe('保留学员')
    expect(wrapper.vm.submitting).toBe(false)
  })

  it('does not let an older page response overwrite a newer refresh', async () => {
    const requests = []
    api.usersPage.mockImplementation(() => new Promise((resolve, reject) => requests.push({ resolve, reject })))
    const wrapper = mountPage()
    await flushPromises()
    const refresh = wrapper.vm.load()
    requests[1].resolve({ records: [{ id: 2, nickname: '新账号' }], total: 1 })
    await flushPromises()
    requests[0].resolve({ records: [{ id: 1, nickname: '旧账号' }], total: 1 })
    await refresh
    await flushPromises()

    expect(wrapper.vm.table.records[0].nickname).toBe('新账号')
    expect(wrapper.vm.loading).toBe(false)
  })

  it('keeps existing rows visible when a refresh fails', async () => {
    const wrapper = mountPage()
    await flushPromises()
    api.usersPage.mockRejectedValueOnce(new Error('刷新失败'))
    await wrapper.vm.load()

    expect(wrapper.vm.table.records[0].nickname).toBe('张三')
    expect(wrapper.get('[data-testid="users-error"]').exists()).toBe(true)
  })
})

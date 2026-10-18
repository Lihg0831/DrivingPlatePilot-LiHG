import { describe, expect, it, beforeEach, vi } from 'vitest'
import { flushPromises, mount } from '@vue/test-utils'
import TrainingList from './TrainingList.vue'

const { api, message, store } = vi.hoisted(() => ({
  api: {
  trainingsPage: vi.fn(),
  trainingCreate: vi.fn(),
  reportExportTrainings: vi.fn(),
  studentsOptions: vi.fn(),
  coachOptions: vi.fn(),
  },
  message: { error: vi.fn(), warning: vi.fn(), success: vi.fn() },
  store: { isStudent: false, isCoach: true, isSchool: false, isAdmin: false },
}))

vi.mock('@/api/biz', () => api)
vi.mock('element-plus', async (importOriginal) => ({ ...(await importOriginal()), ElMessage: message }))
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('@/utils/labelMaps', () => ({ formatSubject: (value) => value }))
vi.mock('@/utils/download', () => ({ downloadBlob: vi.fn() }))

const stubs = {
  RoleAgentShortcut: true,
  'el-card': { template: '<div><slot name="header" /><slot /></div>' },
  'el-table': { template: '<div data-testid="table"><slot /></div>' },
  'el-table-column': { template: '<div />' },
  'el-pagination': true,
  'el-dialog': { template: '<div v-if="modelValue"><slot /><slot name="footer" /></div>', props: ['modelValue'] },
  'el-form': { template: '<form><slot /></form>' },
  'el-form-item': { template: '<div><slot /></div>' },
  'el-select': { template: '<select><slot /></select>' },
  'el-option': { template: '<option />' },
  'el-date-picker': true,
  'el-input-number': true,
  'el-input': true,
  'el-button': { template: '<button :data-testid="$attrs[\'data-testid\']" :disabled="$attrs.disabled" @click="$emit(\'click\')"><slot /></button>' },
}

beforeEach(() => {
  vi.clearAllMocks()
  api.trainingsPage.mockResolvedValue({ records: [{ id: 1 }], total: 1 })
  api.studentsOptions.mockResolvedValue([{ id: 4, nickname: '学员' }])
  api.coachOptions.mockResolvedValue([])
  api.trainingCreate.mockResolvedValue({})
})

describe('TrainingList', () => {
  it('keeps the table and retries a failed page load', async () => {
    api.trainingsPage.mockRejectedValueOnce(new Error('培训加载失败'))
    const wrapper = mount(TrainingList, { global: { stubs } })
    await flushPromises()
    expect(wrapper.get('[data-testid="table"]')).toBeTruthy()
    await wrapper.get('[data-testid="trainings-retry"]').trigger('click')
    await flushPromises()
    expect(api.trainingsPage).toHaveBeenCalledTimes(3)
    expect(wrapper.find('[data-testid="trainings-retry"]').exists()).toBe(false)
  })

  it('prevents duplicate training submissions and reports failures', async () => {
    const wrapper = mount(TrainingList, { global: { stubs } })
    await flushPromises()
    wrapper.vm.form.studentId = 4
    wrapper.vm.form.trainingDate = '2026-09-06'
    let resolveCreate
    api.trainingCreate.mockReturnValueOnce(new Promise((resolve) => { resolveCreate = resolve }))
    const first = wrapper.vm.save()
    const second = wrapper.vm.save()
    expect(api.trainingCreate).toHaveBeenCalledTimes(1)
    resolveCreate({})
    await Promise.all([first, second])

    api.trainingCreate.mockRejectedValueOnce(new Error('保存失败'))
    await wrapper.vm.save()
    expect(message.error).toHaveBeenCalledWith('保存失败')
    expect(wrapper.vm.submitting).toBe(false)
  })
})

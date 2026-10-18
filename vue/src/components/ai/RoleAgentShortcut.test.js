import { mount } from '@vue/test-utils'
import { reactive } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  push: vi.fn(),
  store: null,
}))

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: mocks.push }),
}))

vi.mock('@/stores/user', () => ({
  useUserStore: () => mocks.store,
}))

import RoleAgentShortcut from './RoleAgentShortcut.vue'

const stubs = {
  ElButton: { template: '<button @click="$emit(\'click\')"><slot /></button>' },
}

describe('RoleAgentShortcut', () => {
  beforeEach(() => {
    mocks.push.mockReset()
    mocks.store = reactive({ user: { roleCode: 'SCHOOL' } })
  })

  it('navigates with only the fixed catalog analysis and period', async () => {
    const wrapper = mount(RoleAgentShortcut, {
      props: { suggestion: { analysisType: 'OPERATIONS_PULSE', periodDays: 30, label: '智能分析' } },
      global: { stubs },
    })

    await wrapper.get('[data-testid="role-agent-shortcut"]').trigger('click')
    expect(mocks.push).toHaveBeenCalledWith({
      name: 'RoleAgentWorkspace',
      query: { analysisType: 'OPERATIONS_PULSE', periodDays: 30 },
    })
  })

  it.each([
    { analysisType: 'OPERATIONS_PULSE', periodDays: 30, studentId: 8 },
    { analysisType: 'STUDENT_RISK_REVIEW', periodDays: 30 },
    { analysisType: 'OPERATIONS_PULSE', periodDays: 31 },
    { analysisType: 'OPERATIONS_PULSE', periodDays: 30, filters: { status: 'ACTIVE' } },
  ])('does not render for an unsanitized or unsupported suggestion: %o', (suggestion) => {
    const wrapper = mount(RoleAgentShortcut, {
      props: { suggestion },
      global: { stubs },
    })

    expect(wrapper.find('[data-testid="role-agent-shortcut"]').exists()).toBe(false)
    expect(mocks.push).not.toHaveBeenCalled()
  })

  it('rejects inherited catalog fields instead of treating them as a sanitized suggestion', () => {
    const suggestion = Object.create({ analysisType: 'OPERATIONS_PULSE', periodDays: 30 })
    const wrapper = mount(RoleAgentShortcut, { props: { suggestion }, global: { stubs } })

    expect(wrapper.find('[data-testid="role-agent-shortcut"]').exists()).toBe(false)
  })
})

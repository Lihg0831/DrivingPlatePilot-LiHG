import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import Dashboard from './Dashboard.vue'

const api = vi.hoisted(() => ({
  reportDashboard: vi.fn(),
}))

const chart = vi.hoisted(() => ({
  init: vi.fn(() => ({ setOption: vi.fn(), resize: vi.fn(), dispose: vi.fn() })),
}))

vi.mock('@/api/biz', () => ({
  reportDashboard: api.reportDashboard,
  reportExportEnrollments: vi.fn(),
  reportExportAppointments: vi.fn(),
  reportExportTrainings: vi.fn(),
  reportExportExamRegs: vi.fn(),
  reportExportUsers: vi.fn(),
}))
vi.mock('echarts', () => ({ default: chart }))
vi.mock('@/stores/user', () => ({
  useUserStore: () => ({ isAdmin: true, isSchool: false }),
}))

describe('Dashboard resilience', () => {
  beforeEach(() => {
    api.reportDashboard.mockReset()
    chart.init.mockClear()
  })

  it('loads chart data and initializes ECharts after the dashboard request succeeds', async () => {
    api.reportDashboard.mockResolvedValue({
      studentTotal: 12,
      mockAvgScore: 91.5,
      enrollmentByStatus: { APPROVED: 3 },
      appointmentByStatus: { COMPLETED: 2 },
      examRegByStatus: { PASSED: 1 },
    })

    const wrapper = mount(Dashboard, { global: { stubs: {
      RoleAgentShortcut: true,
      ElCard: { template: '<section><slot name="header" /><slot /></section>' },
      ElButton: { template: '<button @click="$emit(\'click\')"><slot /></button>' },
      ElDropdown: { template: '<div><slot /><slot name="dropdown" /></div>' },
      ElDropdownMenu: { template: '<div><slot /></div>' },
      ElDropdownItem: { template: '<button><slot /></button>' },
    } } })
    await flushPromises()

    expect(wrapper.text()).toContain('12')
    expect(chart.init).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('recovers from an initial failure when the dashboard is retried', async () => {
    api.reportDashboard
      .mockRejectedValueOnce(new Error('首次请求失败'))
      .mockResolvedValueOnce({
        studentTotal: 8,
        mockAvgScore: 88,
        enrollmentByStatus: {},
        appointmentByStatus: {},
        examRegByStatus: {},
      })

    const wrapper = mount(Dashboard, { global: { stubs: {
      RoleAgentShortcut: true,
      ElCard: { template: '<section><slot name="header" /><slot /></section>' },
      ElButton: { template: '<button @click="$emit(\'click\')"><slot /></button>' },
      ElDropdown: { template: '<div><slot /><slot name="dropdown" /></div>' },
      ElDropdownMenu: { template: '<div><slot /></div>' },
      ElDropdownItem: { template: '<button><slot /></button>' },
    } } })
    await flushPromises()
    expect(wrapper.text()).toContain('首次请求失败')

    await wrapper.get('[data-testid="dashboard-retry"]').trigger('click')
    await flushPromises()

    expect(wrapper.text()).not.toContain('首次请求失败')
    expect(chart.init).toHaveBeenCalledTimes(1)
    wrapper.unmount()
  })

  it('does not initialize a chart if the request completes after unmount', async () => {
    let resolveRequest
    api.reportDashboard.mockReturnValue(new Promise((resolve) => { resolveRequest = resolve }))
    const wrapper = mount(Dashboard, { global: { stubs: {
      RoleAgentShortcut: true,
      ElCard: { template: '<section><slot name="header" /><slot /></section>' },
      ElButton: { template: '<button @click="$emit(\'click\')"><slot /></button>' },
      ElDropdown: { template: '<div><slot /><slot name="dropdown" /></div>' },
      ElDropdownMenu: { template: '<div><slot /></div>' },
      ElDropdownItem: { template: '<button><slot /></button>' },
    } } })

    wrapper.unmount()
    resolveRequest({
      studentTotal: 20,
      mockAvgScore: 90,
      enrollmentByStatus: {},
      appointmentByStatus: {},
      examRegByStatus: {},
    })
    await flushPromises()

    expect(chart.init).not.toHaveBeenCalled()
  })

  it('keeps the workspace usable and offers retry when dashboard data fails', async () => {
    api.reportDashboard.mockRejectedValueOnce(new Error('看板服务暂时不可用'))
    const wrapper = mount(Dashboard, {
      global: {
        stubs: {
          RoleAgentShortcut: true,
          ElCard: { template: '<section><slot name="header" /><slot /></section>' },
          ElButton: { template: '<button @click="$emit(\'click\')"><slot /></button>' },
          ElDropdown: { template: '<div><slot /><slot name="dropdown" /></div>' },
          ElDropdownMenu: { template: '<div><slot /></div>' },
          ElDropdownItem: { template: '<button><slot /></button>' },
        },
      },
    })
    await flushPromises()

    expect(wrapper.text()).toContain('数据看板')
    expect(wrapper.text()).toContain('看板服务暂时不可用')
    expect(wrapper.get('[data-testid="dashboard-retry"]').exists()).toBe(true)
    expect(chart.init).not.toHaveBeenCalled()
  })
})

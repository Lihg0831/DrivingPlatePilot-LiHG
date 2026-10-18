import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach } from 'vitest'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import CoachStudents from './CoachStudents.vue'

const api = vi.hoisted(() => ({ coachMyStudents: vi.fn() }))

vi.mock('@/api/biz', () => ({ coachMyStudents: api.coachMyStudents }))
vi.mock('@/stores/user', () => ({ useUserStore: () => ({ isCoach: true }) }))

const stubs = {
  RoleAgentShortcut: true,
  ElCard: { template: '<section><slot name="header" /><slot /></section>' },
  ElButton: {
    props: ['loading'],
    emits: ['click'],
    template: '<button :data-loading="loading" @click="$emit(\'click\')"><slot /></button>',
  },
  ElTable: { props: ['data', 'loading'], template: '<div><span v-for="row in data" :key="row.nickname">{{ row.nickname }}</span><slot /></div>' },
  ElTableColumn: true,
  ElEmpty: true,
  ElAlert: { props: ['title'], template: '<div>{{ title }}<slot /></div>' },
  ElDialog: { template: '<div><slot /></div>' },
  ElDescriptions: { template: '<div><slot /></div>' },
  ElDescriptionsItem: { template: '<div><slot /></div>' },
}

describe('CoachStudents resilience', () => {
  enableAutoUnmount(afterEach)
  beforeEach(() => {
    api.coachMyStudents.mockReset()
  })

  it('keeps the page usable and recovers after a failed student request', async () => {
    api.coachMyStudents
      .mockRejectedValueOnce(new Error('学员服务暂时不可用'))
      .mockResolvedValueOnce([{ nickname: '李学员' }])
      .mockResolvedValue([{ nickname: '李学员' }])

    const wrapper = mount(CoachStudents, { global: { stubs } })
    await flushPromises()
    expect(api.coachMyStudents).toHaveBeenCalledTimes(1)

    expect(wrapper.text()).toContain('我的学员')
    expect(wrapper.text()).toContain('学员服务暂时不可用')
    expect(wrapper.get('[data-testid="coach-students-retry"]').exists()).toBe(true)

    await wrapper.get('[data-testid="coach-students-retry"]').trigger('click')
    await flushPromises()

    expect(wrapper.text()).not.toContain('学员服务暂时不可用')
    expect(wrapper.text()).toContain('李学员')
  })

  it('stops loading when the latest refresh completes even if an older request is still pending', async () => {
    const requests = []
    api.coachMyStudents.mockImplementation(() => new Promise((resolve) => requests.push(resolve)))
    const wrapper = mount(CoachStudents, { global: { stubs } })
    expect(api.coachMyStudents).toHaveBeenCalledTimes(1)

    const refresh = wrapper.findAll('button').find((button) => button.text() === '刷新')
    await refresh.trigger('click')
    await flushPromises()
    await wrapper.vm.$nextTick()
    expect(refresh.attributes('data-loading')).toBe('true')

    expect(api.coachMyStudents).toHaveBeenCalledTimes(2)
    requests[1]([{ nickname: '手工刷新结果' }])
    await flushPromises()
    expect(refresh.attributes('data-loading')).toBe('false')
    expect(wrapper.text()).toContain('手工刷新结果')
  })

  it('starts a new request immediately during an active load and keeps the latest response', async () => {
    const requests = []
    api.coachMyStudents.mockImplementation(() => new Promise((resolve) => requests.push(resolve)))
    const wrapper = mount(CoachStudents, { global: { stubs } })
    expect(api.coachMyStudents).toHaveBeenCalledTimes(1)
    const refresh = wrapper.vm.load()

    expect(api.coachMyStudents).toHaveBeenCalledTimes(2)
    requests[1]([{ nickname: '新学员' }])
    await flushPromises()

    requests[0]([{ nickname: '旧学员' }])
    await refresh
    await flushPromises()

    expect(wrapper.text()).toContain('新学员')
    expect(wrapper.text()).not.toContain('旧学员')
    expect(wrapper.vm.loading).toBe(false)
    expect(api.coachMyStudents).toHaveBeenCalledTimes(2)
  })

  it('does not update state when a request completes after unmount', async () => {
    let resolveRequest
    api.coachMyStudents.mockImplementation(() => new Promise((resolve) => {
      resolveRequest = resolve
    }))
    const wrapper = mount(CoachStudents, { global: { stubs } })

    await wrapper.vm.$nextTick()
    expect(wrapper.vm.loading).toBe(true)
    wrapper.unmount()

    resolveRequest([{ nickname: '卸载后结果' }])
    await flushPromises()

    expect(wrapper.vm.list).toEqual([])
    expect(wrapper.vm.error).toBe('')
    expect(wrapper.vm.loading).toBe(true)
  })
})

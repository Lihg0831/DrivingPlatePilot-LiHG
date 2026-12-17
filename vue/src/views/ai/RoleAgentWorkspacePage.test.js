import { flushPromises, mount } from '@vue/test-utils'
import { reactive } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  route: null,
  store: null,
  runRoleAgentAnalysis: vi.fn(),
  roleAgentAnalysisAsync: vi.fn(),
  aiAgentRun: vi.fn(),
  aiAgentRuns: vi.fn(),
  aiRecentAgentRun: vi.fn(),
}))

vi.mock('vue-router', () => ({
  useRoute: () => mocks.route,
}))

vi.mock('@/stores/user', () => ({
  useUserStore: () => mocks.store,
}))

// useAgentRunSession 在 setup 期就取用整个入口面（同步 + 异步 + 详情 + 恢复查询），
// 因此这里必须把它的依赖面一起 mock 掉，否则组件在挂载阶段就会失败。
vi.mock('@/api/ai', () => ({
  runRoleAgentAnalysis: (...args) => mocks.runRoleAgentAnalysis(...args),
  roleAgentAnalysisAsync: (...args) => mocks.roleAgentAnalysisAsync(...args),
  aiAgentRun: (...args) => mocks.aiAgentRun(...args),
  aiAgentRuns: (...args) => mocks.aiAgentRuns(...args),
  aiRecentAgentRun: (...args) => mocks.aiRecentAgentRun(...args),
}))

import RoleAgentWorkspacePage from './RoleAgentWorkspacePage.vue'

const stubs = {
  ElCard: { template: '<section><slot name="header" /><slot /></section>' },
  ElTag: { template: '<span><slot /></span>' },
  ElAlert: { template: '<div><slot /><span>{{ title }}</span></div>', props: ['title'] },
  ElButton: { template: '<button :disabled="disabled" @click="$emit(\'click\')"><slot /></button>', props: ['disabled', 'loading'] },
  ElSelect: {
    template: '<select :value="modelValue" @change="$emit(\'update:modelValue\', $event.target.value)"><slot /></select>',
    props: ['modelValue'],
  },
  ElOption: { template: '<option :value="value"><slot /></option>', props: ['value', 'label'] },
  ElInput: {
    template: '<textarea :value="modelValue" @input="$emit(\'update:modelValue\', $event.target.value)" />',
    props: ['modelValue'],
  },
  AgentRunHistory: true,
}

function deferred() {
  let resolve
  let reject
  const promise = new Promise((onResolve, onReject) => {
    resolve = onResolve
    reject = onReject
  })
  return { promise, resolve, reject }
}

describe('RoleAgentWorkspacePage', () => {
  it('declares WsRoleAgentWorkspace KeepAlive component name', () => {
    expect(RoleAgentWorkspacePage.name).toBe('WsRoleAgentWorkspace')
  })

  beforeEach(() => {
    mocks.route = reactive({
      query: { role: 'ADMIN', analysisType: 'PLATFORM_PULSE', periodDays: '90' },
    })
    mocks.store = reactive({
      token: 'coach-token',
      user: { id: 8, nickname: '教练', roleCode: 'COACH' },
    })
    mocks.runRoleAgentAnalysis.mockReset()
    mocks.roleAgentAnalysisAsync.mockReset()
    mocks.aiAgentRun.mockReset().mockResolvedValue({ id: 1, status: 'RUNNING' })
    mocks.aiAgentRuns.mockReset().mockResolvedValue({ items: [], total: 0 })
    mocks.aiRecentAgentRun.mockReset().mockResolvedValue({ items: [], total: 0 })
  })

  it('uses the authenticated role, sends only catalog-owned fields, and clears old identity state', async () => {
    // 提交吊在 runId 落地之前：换身份时它仍然在途，投影必须被世代守卫挡掉。
    const pendingCoachRequest = deferred()
    mocks.roleAgentAnalysisAsync.mockReturnValueOnce(pendingCoachRequest.promise)
    const wrapper = mount(RoleAgentWorkspacePage, { global: { stubs } })

    expect(wrapper.text()).toContain('本人名下且同校的报名学员')
    expect(wrapper.text()).not.toContain('平台聚合数据（不含个人明细）')
    expect(wrapper.text()).toContain('学员风险盘点')

    await wrapper.get('textarea').setValue('  只看近期风险  ')
    await wrapper.get('[data-testid="run-role-analysis-async"]').trigger('click')
    await flushPromises()

    expect(mocks.roleAgentAnalysisAsync).toHaveBeenCalledWith({
      analysisType: 'STUDENT_RISK_REVIEW',
      periodDays: 90,
      focus: '只看近期风险',
    })

    mocks.store.token = 'school-token'
    mocks.store.user = { id: 9, nickname: '驾校', roleCode: 'SCHOOL' }
    // 换身份会就地接管新角色最近一条 RUNNING（恢复查询期间入口是锁着的），先冲洗掉它。
    await flushPromises()

    expect(wrapper.text()).toContain('本驾校教练与报名学员')
    expect(wrapper.text()).not.toContain('旧身份结果')
    // 旧身份的提交在新身份接管之后才返回一个**形状合法**的异步句柄：
    // 结果仍必须被世代守卫丢掉，而不是靠"响应形状不对"才没渲染出来。
    pendingCoachRequest.resolve({ runId: 62, status: 'RUNNING' })
    await flushPromises()
    expect(wrapper.text()).not.toContain('旧身份结果')
    expect(mocks.aiAgentRun).not.toHaveBeenCalled()
    expect(wrapper.get('textarea').element.value).toBe('')
    // 换角色后的恢复查询必须按**新**角色的 agentType 过滤，而不是构造期快照。
    expect(mocks.aiRecentAgentRun).toHaveBeenLastCalledWith({
      agentType: 'SCHOOL_OPERATION',
      status: 'RUNNING',
      pageSize: 1,
    })
    expect(mocks.aiRecentAgentRun).not.toHaveBeenLastCalledWith({
      agentType: 'COACH_TEACHING',
      status: 'RUNNING',
      pageSize: 1,
    })
  })

  it('ignores a coach request that succeeds after switching to a school identity', async () => {
    const pendingCoachRequest = deferred()
    mocks.roleAgentAnalysisAsync.mockReturnValueOnce(pendingCoachRequest.promise)
    const wrapper = mount(RoleAgentWorkspacePage, { global: { stubs } })
    // 组件挂载时会先做一次本页面的恢复查询，冲洗它之后才能确定"没有活动任务"。
    await flushPromises()

    await wrapper.get('[data-testid="run-role-analysis-async"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="run-role-analysis-async"]').attributes('disabled')).toBeDefined()

    mocks.store.token = 'school-token'
    mocks.store.user = { id: 9, nickname: '驾校', roleCode: 'SCHOOL' }
    // 换身份会就地接管新角色最近一条 RUNNING（恢复查询期间两个入口是锁着的），先冲洗掉它。
    await flushPromises()

    expect(wrapper.text()).toContain('本驾校教练与报名学员')
    const blocked = wrapper.find('[data-testid="run-role-analysis-async"]').attributes('disabled')
    expect(blocked).toBeUndefined()

    pendingCoachRequest.resolve({ summary: '教练迟到成功结果' })
    await flushPromises()

    expect(wrapper.text()).toContain('本驾校教练与报名学员')
    expect(wrapper.text()).not.toContain('教练迟到成功结果')
    expect(wrapper.get('[data-testid="run-role-analysis-async"]').attributes('disabled')).toBeUndefined()
  })

  it('ignores a coach request that fails after switching to a school identity', async () => {
    const pendingCoachRequest = deferred()
    mocks.roleAgentAnalysisAsync.mockReturnValueOnce(pendingCoachRequest.promise)
    const wrapper = mount(RoleAgentWorkspacePage, { global: { stubs } })
    await flushPromises()

    await wrapper.get('[data-testid="run-role-analysis-async"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="run-role-analysis-async"]').attributes('disabled')).toBeDefined()

    mocks.store.token = 'school-token'
    mocks.store.user = { id: 9, nickname: '驾校', roleCode: 'SCHOOL' }
    // 换身份会就地接管新角色最近一条 RUNNING（恢复查询期间两个入口是锁着的），先冲洗掉它。
    await flushPromises()

    expect(wrapper.text()).toContain('本驾校教练与报名学员')
    expect(wrapper.get('[data-testid="run-role-analysis-async"]').attributes('disabled')).toBeUndefined()

    pendingCoachRequest.reject(new Error('教练迟到失败结果'))
    await flushPromises()

    expect(wrapper.text()).toContain('本驾校教练与报名学员')
    expect(wrapper.text()).not.toContain('教练迟到失败结果')
    expect(wrapper.get('[data-testid="run-role-analysis-async"]').attributes('disabled')).toBeUndefined()
  })
})

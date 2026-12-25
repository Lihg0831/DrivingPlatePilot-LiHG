import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { nextTick, reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  route: null,
  store: null,
  runRoleAgentAnalysis: vi.fn(),
  roleAgentAnalysisAsync: vi.fn(),
  aiAgentRun: vi.fn(),
  aiAgentRuns: vi.fn(),
  aiRecentAgentRun: vi.fn(),
  streamAgentRunEvents: vi.fn(),
}))

const FORBIDDEN_WORKSPACE_TERMS = [
  '交付物',
  '只读分析',
  '只读业务事实',
  '覆盖事实',
  '图编排',
  '终稿节点',
  '轮次',
  'Token',
  '护栏',
  '图轨迹',
  '工具执行轨迹',
]

vi.mock('vue-router', () => ({
  useRoute: () => mocks.route,
}))

vi.mock('@/stores/user', () => ({
  useUserStore: () => mocks.store,
}))

vi.mock('@/api/ai', () => ({
  runRoleAgentAnalysis: (...args) => mocks.runRoleAgentAnalysis(...args),
  roleAgentAnalysisAsync: (...args) => mocks.roleAgentAnalysisAsync(...args),
  aiAgentRun: (...args) => mocks.aiAgentRun(...args),
  aiAgentRuns: (...args) => mocks.aiAgentRuns(...args),
  aiRecentAgentRun: (...args) => mocks.aiRecentAgentRun(...args),
  streamAgentRunEvents: (...args) => mocks.streamAgentRunEvents(...args),
}))

import RoleAgentWorkspace from './RoleAgentWorkspace.vue'
import workspaceSource from './RoleAgentWorkspace.vue?raw'
import { resetGlobalAgentRunTracker } from '@/features/agent/useGlobalAgentRunTracker'
const stubs = {
  ElTag: { template: '<span><slot /></span>' },
  ElAlert: { template: '<div><slot /><span>{{ title }}</span></div>', props: ['title'] },
  ElButton: {
    template: '<button :disabled="disabled" @click="$emit(\'click\')"><slot /></button>',
    props: ['disabled', 'loading'],
  },
  ElSelect: {
    template: '<select :value="modelValue" @change="$emit(\'update:modelValue\', $event.target.value)"><slot /></select>',
    props: ['modelValue'],
  },
  ElOption: { template: '<option :value="value">{{ label }}</option>', props: ['value', 'label'] },
  ElInput: {
    template: '<textarea :value="modelValue" @input="$emit(\'update:modelValue\', $event.target.value)" />',
    props: ['modelValue'],
  },
  RoleAgentResult: {
    template: `<div data-result :data-role-code="roleCode" :data-run-id="runId" :data-active-view="activeView">
      <div data-tab-actions><slot name="tab-actions" /></div>
      <button data-testid="stub-switch-diagnostics" type="button" @click="$emit('view-change', 'diagnostics')">诊断</button>
      <button data-testid="stub-switch-report" type="button" @click="$emit('view-change', 'report')">概览</button>
      {{ result?.summary }}
    </div>`,
    props: ['result', 'roleCode', 'runId', 'activeView'],
    emits: ['view-change'],
  },
  ElDrawer: {
    template: '<div v-if="modelValue" data-testid="admin-history-drawer"><slot /></div>',
    props: ['modelValue', 'title', 'size'],
    emits: ['update:modelValue'],
  },
  AdminRunDiagnostics: {
    template: '<div data-testid="admin-failed-diagnostics" :data-run-id="runId" />',
    props: ['runId'],
  },
  AgentRunHistory: {
    template: '<div data-history-agent :data-active-run-id="activeRunId ?? \'\'">{{ agentType }}<i data-history-refresh>{{ refreshKey }}</i><button data-history-select @click="$emit(\'select-run\', 404); $emit(\'select\', { resultState: \'ANALYZED\', summary: \'历史结果\' })">恢复</button><button data-history-clear @click="$emit(\'select-run\', null); $emit(\'select\', null)">清空</button><button data-history-select-failed @click="$emit(\'select-failed\', { runId: 505, status: \'FAILED\', errorMessage: \'历史运行失败\' })">失败历史</button></div>',
    props: ['agentType', 'refreshKey', 'identity', 'compact', 'activeRunId'],
  },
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

async function flushMicrotasks(rounds = 12) {
  for (let index = 0; index < rounds; index += 1) await Promise.resolve()
}

/** 反复冲洗微任务与 DOM，直到会话里层层 await 的链全部落到状态机上。 */
async function flush(rounds = 6) {
  for (let round = 0; round < rounds; round += 1) {
    await flushPromises()
    await flushMicrotasks()
    await nextTick()
  }
}

/**
 * 假定时器下推进一轮：既冲洗挂载时的恢复查询，也让一次在途的提交/轮询真正结算。
 * 只 flushPromises 不够——被 mock 的 api 承诺与会话里层层 await 的链需要多个微任务回合，
 * 而每次 settle 只会顺带触发一次 1 秒轮询。
 * @vue/test-utils 的 flushPromises 用 setImmediate（不在 vi 假定的定时器集合里），
 * 因此这里显式推进定时器再反复冲洗微任务与 DOM。
 */
async function settle() {
  await vi.advanceTimersByTimeAsync(1000)
  await flush()
}

/** 推进一次 1 秒轮询并冲洗它唤起的 await 链。 */
async function advancePoll() {
  await settle()
}

// 整个文件只注册一次自动卸载（@vue/test-utils 不允许重复调用）：每个 wrapper 结束后卸载，
// 面板的 onScopeDispose → session.stop() 才会生效，测试之间不会互相留定时器与在途轮询。
enableAutoUnmount(afterEach)

describe('RoleAgentWorkspace', () => {
  beforeEach(() => {
    resetGlobalAgentRunTracker()
    mocks.route = reactive({ query: { analysisType: 'PLATFORM_PULSE', periodDays: '90' } })
    mocks.store = reactive({
      token: 'coach-token',
      user: { id: 8, nickname: '教练', roleCode: 'COACH' },
    })
    mocks.runRoleAgentAnalysis.mockReset()
    mocks.roleAgentAnalysisAsync.mockReset()
    mocks.aiAgentRun.mockReset().mockResolvedValue({ id: 1, status: 'RUNNING' })
    mocks.aiAgentRuns.mockReset().mockResolvedValue({ items: [], total: 0 })
    mocks.aiRecentAgentRun.mockReset().mockResolvedValue({ items: [], total: 0 })
    mocks.streamAgentRunEvents.mockReset().mockResolvedValue(undefined)
  })

  it.each([
    ['COACH', 'STUDENT_RISK_REVIEW', 30, 'COACH_TEACHING'],
    ['SCHOOL', 'OPERATIONS_PULSE', 30, 'SCHOOL_OPERATION'],
    ['ADMIN', 'PLATFORM_PULSE', 30, 'ADMIN_GOVERNANCE'],
  ])('uses the %s catalog task and fixed history type', async (roleCode, analysisType, periodDays, agentType) => {
    mocks.store.user = { id: 8, nickname: roleCode, roleCode }
    mocks.route.query = {
      analysisType,
      periodDays,
      studentId: '8',
      schoolId: '9',
      filters: 'spoofed',
    }
    mocks.roleAgentAnalysisAsync.mockResolvedValue({ runId: 21, status: 'RUNNING' })
    const wrapper = mount(RoleAgentWorkspace, { global: { stubs } })

    await wrapper.get('textarea').setValue('  只看近期风险  ')
    await wrapper.get('[data-testid="run-role-analysis-async"]').trigger('click')
    await flushPromises()

    expect(mocks.roleAgentAnalysisAsync).toHaveBeenCalledWith({
      analysisType,
      periodDays,
      focus: '只看近期风险',
    })
    expect(wrapper.get('[data-history-agent]').text()).toContain(agentType)
  })

  it('sends only the bounded analysis payload and ignores a duplicate submit while loading', async () => {
    const request = deferred()
    mocks.roleAgentAnalysisAsync.mockReturnValue(request.promise)
    const wrapper = mount(RoleAgentWorkspace, { global: { stubs } })
    // 挂载时的恢复查询会短暂占用入口：冲洗掉它，才能确定按钮在"没有活动任务"时的行为。
    await flushPromises()

    expect(wrapper.text()).toContain('本人名下且同校的报名学员')
    await wrapper.get('textarea').setValue(`  只看近期风险${'学'.repeat(220)}  `)
    const submit = wrapper.get('[data-testid="run-role-analysis-async"]')
    await submit.trigger('click')
    await submit.trigger('click')

    expect(mocks.roleAgentAnalysisAsync).toHaveBeenCalledTimes(1)
    expect(mocks.roleAgentAnalysisAsync).toHaveBeenCalledWith({
      analysisType: 'STUDENT_RISK_REVIEW',
      periodDays: 90,
      focus: expect.any(String),
    })
    expect(Object.keys(mocks.roleAgentAnalysisAsync.mock.calls[0][0])).toEqual([
      'analysisType',
      'periodDays',
      'focus',
    ])
    expect(Array.from(mocks.roleAgentAnalysisAsync.mock.calls[0][0].focus)).toHaveLength(200)
    expect(submit.attributes('disabled')).toBeDefined()

    // 提交返回运行句柄：锁保持到轮询落到终态才释放（RUNNING 仍算活动）。
    mocks.aiAgentRun.mockResolvedValueOnce({
      id: 22,
      status: 'SUCCEEDED',
      result: { resultState: 'ANALYZED' },
    })
    request.resolve({ runId: 22, status: 'RUNNING' })
    await flushPromises()
    expect(mocks.aiAgentRun).toHaveBeenCalledWith(22)
    expect(submit.attributes('disabled')).toBeUndefined()
  })

  it('bounds astral-character focus input to 200 code points before submission', async () => {
    mocks.roleAgentAnalysisAsync.mockResolvedValue({ runId: 23, status: 'RUNNING' })
    const wrapper = mount(RoleAgentWorkspace, { global: { stubs } })
    await flushPromises()
    const expectedFocus = '😀'.repeat(200)
    const textarea = wrapper.get('textarea')

    expect(textarea.attributes('maxlength')).toBeUndefined()
    await textarea.setValue(`${expectedFocus}😀`)

    expect(Array.from(textarea.element.value)).toHaveLength(200)
    expect(textarea.element.value).toBe(expectedFocus)

    await wrapper.get('[data-testid="run-role-analysis-async"]').trigger('click')
    await flushPromises()

    expect(mocks.roleAgentAnalysisAsync).toHaveBeenCalledWith({
      analysisType: 'STUDENT_RISK_REVIEW',
      periodDays: 90,
      focus: expectedFocus,
    })
  })

  it('does not apply a late success or failure after the authenticated identity changes', async () => {
    const first = deferred()
    mocks.roleAgentAnalysisAsync.mockReturnValueOnce(first.promise)
    const wrapper = mount(RoleAgentWorkspace, { global: { stubs } })
    await flushPromises()
    await wrapper.get('[data-testid="run-role-analysis-async"]').trigger('click')
    mocks.store.token = 'school-token'
    mocks.store.user = { id: 9, nickname: '驾校', roleCode: 'SCHOOL' }
    await nextTick()

    expect(wrapper.text()).toContain('本驾校教练与报名学员')
    first.resolve({ runId: 61, status: 'RUNNING' })
    await flushPromises()
    expect(wrapper.text()).not.toContain('旧身份结果')

    const second = deferred()
    mocks.roleAgentAnalysisAsync.mockReturnValueOnce(second.promise)
    await wrapper.get('[data-testid="run-role-analysis-async"]').trigger('click')
    mocks.store.token = 'admin-token'
    mocks.store.user = { id: 10, nickname: '管理员', roleCode: 'ADMIN' }
    await nextTick()
    second.reject(new Error('旧身份失败'))
    await flushPromises()

    expect(wrapper.text()).toContain('平台聚合数据（不含个人明细）')
    expect(wrapper.text()).not.toContain('旧身份结果')
    expect(wrapper.text()).not.toContain('旧身份失败')
  })

  it('keeps the new identity run locked when the old identity attempt rejects after the new submit', async () => {
    const oldAttempt = deferred()
    mocks.roleAgentAnalysisAsync
      .mockReturnValueOnce(oldAttempt.promise)
      .mockResolvedValue({ runId: 78, status: 'RUNNING' })
    mocks.aiAgentRun.mockResolvedValue({ id: 78, status: 'RUNNING' })

    const wrapper = mount(RoleAgentWorkspace, { global: { stubs } })
    await flushPromises()
    await wrapper.get('[data-testid="run-role-analysis-async"]').trigger('click')

    mocks.store.token = 'admin-token'
    mocks.store.user = { id: 10, nickname: '管理员', roleCode: 'ADMIN' }
    await flushPromises()
    await wrapper.get('[data-testid="run-role-analysis-async"]').trigger('click')
    await flushPromises()

    oldAttempt.reject(new Error('旧身份失败'))
    await flushPromises()

    // 旧尝试的失败不能 release() 掉新运行的锁，否则同一页面会出现两个在途任务。
    expect(wrapper.text()).not.toContain('旧身份失败')
    expect(wrapper.get('[data-testid="run-role-analysis-async"]').attributes('disabled')).toBeDefined()
  })

  it('keeps a current analysis failure separate from history state', async () => {
    mocks.roleAgentAnalysisAsync.mockRejectedValue(new Error('分析服务暂不可用'))
    const wrapper = mount(RoleAgentWorkspace, { global: { stubs } })
    await flushPromises()

    await wrapper.get('[data-testid="run-role-analysis-async"]').trigger('click')
    await flushPromises()

    expect(wrapper.text()).toContain('分析服务暂不可用')
    expect(wrapper.get('[data-history-agent]').text()).toContain('COACH_TEACHING')
  })

  it('wraps the result and the history in a two-column layout, keeping the result first', async () => {
    // Task 5：这是同一套两栏网格的角色页版本。两栏是网格兄弟，DOM 顺序必须与视觉顺序一致
    // ——结果在前、历史在后；历史被挪到主列前面（哪怕只是 CSS 的顺序）都是回归。
    const wrapper = mount(RoleAgentWorkspace, { global: { stubs } })

    const layout = wrapper.get('[data-testid="role-agent-layout"]')
    const main = layout.get('[data-testid="role-agent-main"]').element
    const side = layout.get('[data-testid="role-agent-side"]').element

    expect(main.compareDocumentPosition(side)).toBe(Node.DOCUMENT_POSITION_FOLLOWING)
  })

  it('hosts the history in the side column and pins that column to a single list column', async () => {
    // 侧栏固定 320px：历史区若仍是两列，卡片标题会被挤成两个字；"窄屏回落单列"的 viewport 媒体
    // 查询在侧栏里永远不会触发。jsdom 不计算 CSS，所以这里钉的是：历史真的挂在侧栏里，
    // 且宿主作用域里的单列规则存在（几何量在组件测试里断言不了）。
    const wrapper = mount(RoleAgentWorkspace, { global: { stubs } })

    const side = wrapper.get('[data-testid="role-agent-side"]')
    expect(side.find('[data-history-agent]').exists()).toBe(true)
    expect(workspaceSource).toMatch(
      /\.workspace-layout-side\s+:deep\(\.run-list\)\s*\{[^}]*grid-template-columns:\s*minmax\(0,\s*1fr\)/,
    )
  })
})

describe('RoleAgentWorkspace graph entrances', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    resetGlobalAgentRunTracker()
    mocks.route = reactive({ query: { analysisType: 'PLATFORM_PULSE', periodDays: '90' } })
    mocks.store = reactive({
      token: 'coach-token',
      user: { id: 8, nickname: '教练', roleCode: 'COACH' },
    })
    mocks.runRoleAgentAnalysis.mockReset()
    mocks.roleAgentAnalysisAsync.mockReset()
    mocks.aiAgentRun.mockReset().mockResolvedValue({ id: 1, status: 'RUNNING' })
    mocks.aiAgentRuns.mockReset().mockResolvedValue({ items: [], total: 0 })
    mocks.aiRecentAgentRun.mockReset().mockResolvedValue({ items: [], total: 0 })
    mocks.streamAgentRunEvents.mockReset().mockResolvedValue(undefined)
  })

  afterEach(() => {
    resetGlobalAgentRunTracker()
    vi.useRealTimers()
  })

  it('disables the entrance while the async run is active and unlocks it on the terminal state', async () => {
    mocks.roleAgentAnalysisAsync.mockResolvedValue({ runId: 32, status: 'RUNNING' })
    mocks.aiAgentRun.mockResolvedValueOnce({ id: 32, status: 'RUNNING' })

    const wrapper = mount(RoleAgentWorkspace, { global: { stubs } })
    await settle()
    await wrapper.get('[data-testid="run-role-analysis-async"]').trigger('click')
    await flush()

    expect(wrapper.get('[data-testid="run-role-analysis-async"]').attributes('disabled')).toBeDefined()

    mocks.aiAgentRun.mockResolvedValueOnce({
      id: 32,
      status: 'SUCCEEDED',
      result: { resultState: 'ANALYZED', summary: '异步结果' },
      delivery: '## 异步交付物',
    })
    await advancePoll()

    expect(wrapper.get('[data-testid="run-role-analysis-async"]').attributes('disabled')).toBeUndefined()
    expect(wrapper.get('[data-result]').text()).toContain('异步结果')
  })

  it('renders the selected history payload after the run reaches a terminal state', async () => {
    // restoreResult 开头就是 `if (session.isActive.value) return`，所以"选中历史行"必须发生在
    // 一个终态之后：真实定时器下跑不到这一步，这就是本条必须留在这个假定时器 describe 里的原因。
    mocks.roleAgentAnalysisAsync.mockResolvedValue({ runId: 41, status: 'RUNNING' })
    mocks.aiAgentRun
      .mockResolvedValueOnce({ id: 41, status: 'RUNNING' })
      .mockResolvedValueOnce({ id: 41, status: 'SUCCEEDED', result: { resultState: 'ANALYZED', summary: '本次结果' } })

    const wrapper = mount(RoleAgentWorkspace, { global: { stubs } })
    await settle()
    await wrapper.get('[data-testid="run-role-analysis-async"]').trigger('click')
    await settle()

    // 终态之后入口解锁，历史行选中才允许覆盖当前展示。
    expect(wrapper.get('[data-testid="run-role-analysis-async"]').attributes('disabled')).toBeUndefined()
    await wrapper.get('[data-history-select]').trigger('click')
    // stub 的历史行 emit `{ resultState: 'ANALYZED', summary: '历史结果' }`：选中的载荷必须真的渲染出来。
    expect(wrapper.get('[data-result]').text()).toContain('历史结果')
  })

  it('restores the most recent RUNNING run for the current role and agent type on mount', async () => {
    mocks.store.user = { id: 9, nickname: '驾校', roleCode: 'SCHOOL' }
    mocks.aiRecentAgentRun.mockResolvedValue({
      items: [{ id: 512, status: 'RUNNING', agentType: 'SCHOOL_OPERATION' }],
      total: 1,
    })
    mocks.aiAgentRun.mockResolvedValueOnce({ id: 512, status: 'RUNNING' })

    const wrapper = mount(RoleAgentWorkspace, { global: { stubs } })
    await settle()

    expect(mocks.aiRecentAgentRun).toHaveBeenCalledWith({
      agentType: 'SCHOOL_OPERATION',
      status: 'RUNNING',
      pageSize: 1,
    })
    expect(mocks.aiAgentRun).toHaveBeenCalledWith(512)
    expect(mocks.runRoleAgentAnalysis).not.toHaveBeenCalled()
    expect(mocks.roleAgentAnalysisAsync).not.toHaveBeenCalled()
    expect(wrapper.get('[data-testid="run-role-analysis-async"]').attributes('disabled')).toBeDefined()

    mocks.aiAgentRun.mockResolvedValueOnce({
      id: 512,
      status: 'SUCCEEDED',
      result: { resultState: 'ANALYZED', summary: '恢复的结果' },
    })
    await advancePoll()

    expect(wrapper.get('[data-result]').text()).toContain('恢复的结果')
  })

  it('renders a run recovered during the identity change when its first detail poll is already terminal', async () => {
    // 挂载时（COACH）没有可恢复的运行；换到 SCHOOL 之后恢复查询返回一条运行，
    // 且它的**第一次**详情轮询就是终态——投影必须在这一世代里落地。
    mocks.aiRecentAgentRun
      .mockResolvedValueOnce({ items: [], total: 0 })
      .mockResolvedValueOnce({
        items: [{ id: 733, status: 'RUNNING', agentType: 'SCHOOL_OPERATION' }],
        total: 1,
      })
    mocks.aiAgentRun
      .mockResolvedValueOnce({ id: 733, status: 'SUCCEEDED', result: { resultState: 'ANALYZED', summary: '换角色后立刻终态' } })
    mocks.aiAgentRun.mockResolvedValue({ id: 733, status: 'SUCCEEDED', result: { resultState: 'ANALYZED', summary: '换角色后立刻终态' } })

    const wrapper = mount(RoleAgentWorkspace, { global: { stubs } })
    await settle()
    expect(wrapper.find('[data-result]').exists()).toBe(false)

    mocks.store.user = { id: 9, nickname: '驾校', roleCode: 'SCHOOL' }
    await flush()

    expect(mocks.aiRecentAgentRun).toHaveBeenLastCalledWith({
      agentType: 'SCHOOL_OPERATION',
      status: 'RUNNING',
      pageSize: 1,
    })
    expect(mocks.aiAgentRun).toHaveBeenCalledWith(733)
    expect(wrapper.get('[data-result]').text()).toContain('换角色后立刻终态')
  })

  it('surfaces a boundary error as an error instead of a degraded result and unlocks the page', async () => {
    const boundary = new Error('异步入口尚未装配')
    boundary.code = 501
    mocks.roleAgentAnalysisAsync.mockRejectedValue(boundary)

    const wrapper = mount(RoleAgentWorkspace, { global: { stubs } })
    await settle()
    await wrapper.get('[data-testid="run-role-analysis-async"]').trigger('click')
    await flush()

    expect(wrapper.text()).toContain('异步入口尚未装配')
    expect(wrapper.find('[data-result]').exists()).toBe(false)
    expect(wrapper.get('[data-testid="run-role-analysis-async"]').attributes('disabled')).toBeUndefined()
    expect(mocks.aiAgentRun).not.toHaveBeenCalled()
  })

  it('advances the history refresh key after a terminal state and never resubmits', async () => {
    mocks.roleAgentAnalysisAsync.mockResolvedValue({ runId: 34, status: 'RUNNING' })

    const wrapper = mount(RoleAgentWorkspace, { global: { stubs } })
    await settle()
    const before = wrapper.get('[data-history-refresh]').text()

    await wrapper.get('[data-testid="run-role-analysis-async"]').trigger('click')
    await flush()

    // 轮询落到终态：历史刷新必须发生（RUNNING 期间不算终态）。
    mocks.aiAgentRun.mockResolvedValueOnce({ id: 34, status: 'RUNNING' })
    await advancePoll()
    mocks.aiAgentRun.mockResolvedValueOnce({ id: 34, status: 'SUCCEEDED', result: { resultState: 'ANALYZED' } })
    await advancePoll()

    const after = wrapper.get('[data-history-refresh]').text()
    expect(after).not.toBe(before)

    // 终态保持不动：再时间推进也不会自动重提。
    await advancePoll()
    expect(mocks.roleAgentAnalysisAsync).toHaveBeenCalledTimes(1)
    expect(wrapper.get('[data-history-refresh]').text()).toBe(after)
  })

  // ------------------------------------------------------------------
  // Stage 2A T2A-8 (U1): 失败且无 payload 时主列显式状态分支
  // ------------------------------------------------------------------

  it('renders a loading state in the main column while an async run is active', async () => {
    mocks.roleAgentAnalysisAsync.mockResolvedValue({ runId: 801, status: 'RUNNING' })
    mocks.aiAgentRun.mockResolvedValue({ id: 801, status: 'RUNNING' })

    const wrapper = mount(RoleAgentWorkspace, { global: { stubs } })
    await settle()
    await wrapper.get('[data-testid="run-role-analysis-async"]').trigger('click')
    await flush()

    const main = wrapper.get('[data-testid="role-agent-main"]')
    expect(main.find('[data-testid="role-agent-loading"]').exists()).toBe(true)
    expect(main.text()).toContain('正在分析')
    expect(main.find('[data-result]').exists()).toBe(false)
    expect(main.find('[data-testid="role-agent-failed"]').exists()).toBe(false)
  })

  it('renders failure explanation, next-step guidance, and a nearby retry button in the main column when a run fails without payload', async () => {
    mocks.roleAgentAnalysisAsync.mockResolvedValueOnce({ runId: 802, status: 'RUNNING' })
    mocks.aiAgentRun.mockResolvedValueOnce({
      id: 802,
      status: 'FAILED',
      result: null,
      errorMessage: '模型服务暂时不可用',
    })

    const wrapper = mount(RoleAgentWorkspace, { global: { stubs } })
    await settle()
    await wrapper.get('[data-testid="run-role-analysis-async"]').trigger('click')
    await flush()

    const main = wrapper.get('[data-testid="role-agent-main"]')
    const failedPanel = main.get('[data-testid="role-agent-failed"]')
    expect(failedPanel.text()).toContain('模型服务暂时不可用')
    expect(failedPanel.text()).toMatch(/重试|历史任务|分析周期/)
    const retryBtn = failedPanel.get('[data-testid="role-agent-retry"]')
    expect(retryBtn.attributes('disabled')).toBeUndefined()

    // 点击主列就近重试按钮必须发起一次新的异步运行
    mocks.roleAgentAnalysisAsync.mockResolvedValueOnce({ runId: 803, status: 'RUNNING' })
    mocks.aiAgentRun.mockResolvedValueOnce({
      id: 803,
      status: 'SUCCEEDED',
      result: { resultState: 'ANALYZED', summary: '重试成功结果' },
    })
    await retryBtn.trigger('click')
    await flush()

    expect(mocks.roleAgentAnalysisAsync).toHaveBeenCalledTimes(2)
    expect(main.find('[data-testid="role-agent-failed"]').exists()).toBe(false)
    expect(main.get('[data-result]').text()).toContain('重试成功结果')
  })

  it('shows the main column failed state on a submit boundary error instead of leaving main blank', async () => {
    const boundary = new Error('当前队列已满，请稍后再试')
    boundary.code = 429
    mocks.roleAgentAnalysisAsync.mockRejectedValueOnce(boundary)

    const wrapper = mount(RoleAgentWorkspace, { global: { stubs } })
    await settle()
    await wrapper.get('[data-testid="run-role-analysis-async"]').trigger('click')
    await flush()

    const main = wrapper.get('[data-testid="role-agent-main"]')
    const failedPanel = main.get('[data-testid="role-agent-failed"]')
    expect(failedPanel.text()).toContain('当前队列已满，请稍后再试')
    expect(failedPanel.find('[data-testid="role-agent-retry"]').exists()).toBe(true)
  })

  it('FR-03-08 / FR-03-09: passes roleCode and out-of-band runId to RoleAgentResult and renders failed diagnostics for ADMIN only', async () => {
    mocks.store.user = { id: 10, nickname: '管理员', roleCode: 'ADMIN' }
    mocks.roleAgentAnalysisAsync.mockResolvedValueOnce({ runId: 901, status: 'RUNNING' })
    mocks.aiAgentRun.mockResolvedValueOnce({
      id: 901,
      status: 'SUCCEEDED',
      result: { resultState: 'ANALYZED', summary: '管理员报告' },
    })

    const wrapper = mount(RoleAgentWorkspace, { global: { stubs } })
    await settle()
    await wrapper.get('[data-testid="run-role-analysis-async"]').trigger('click')
    await flush()

    const resultEl = wrapper.get('[data-result]')
    expect(resultEl.attributes('data-role-code')).toBe('ADMIN')
    expect(resultEl.attributes('data-run-id')).toBe('901')

    // 选中历史成功行时，out-of-band runId 切换为选中的历史 runId
    await wrapper.get('[data-history-select]').trigger('click')
    expect(wrapper.get('[data-result]').attributes('data-run-id')).toBe('404')

    // 选中历史失败行时，ADMIN 在 failed 面板中看到 AdminRunDiagnostics
    await wrapper.get('[data-history-select-failed]').trigger('click')
    expect(wrapper.get('[data-testid="role-agent-failed"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="admin-failed-diagnostics"]').attributes('data-run-id')).toBe('505')

    // 切换为非 ADMIN 角色后，失败态绝不渲染 AdminRunDiagnostics
    mocks.store.user = { id: 8, nickname: '教练', roleCode: 'COACH' }
    await flush()
    await wrapper.get('[data-history-select-failed]').trigger('click')
    expect(wrapper.get('[data-testid="role-agent-failed"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="admin-failed-diagnostics"]').exists()).toBe(false)
  })

  // ------------------------------------------------------------------
  // Stage 4 T4-9 (AC-04-09 / AC-04-13): 通俗化工作台文案与 SSE 实时进度展示
  // ------------------------------------------------------------------

  it.each(['COACH', 'SCHOOL'])(
    'AC-04-13: removes all forbidden engineering jargon from the %s workspace chrome in idle and loading states',
    async (roleCode) => {
      mocks.store.user = { id: 18, nickname: roleCode, roleCode }
      mocks.roleAgentAnalysisAsync.mockResolvedValue({ runId: 910, status: 'RUNNING' })
      mocks.aiAgentRun.mockResolvedValue({ id: 910, status: 'RUNNING' })

      const wrapper = mount(RoleAgentWorkspace, { global: { stubs } })
      await settle()

      const idleText = wrapper.text()
      for (const term of FORBIDDEN_WORKSPACE_TERMS) {
        expect(idleText, `${roleCode} 空闲态不得包含「${term}」`).not.toContain(term)
      }

      await wrapper.get('[data-testid="run-role-analysis-async"]').trigger('click')
      await flush()

      const loadingText = wrapper.text()
      for (const term of FORBIDDEN_WORKSPACE_TERMS) {
        expect(loadingText, `${roleCode} 加载态不得包含「${term}」`).not.toContain(term)
      }
      expect(wrapper.get('[data-testid="role-agent-progress-label"]').text()).toContain('正在分析业务数据')
    },
  )

  it('AC-04-09: renders live plain-language SSE progress label and milestones while loading', async () => {
    let emitEvent
    mocks.streamAgentRunEvents.mockImplementation(async (_runId, { onEvent }) => {
      emitEvent = onEvent
      await new Promise(() => {})
    })
    mocks.roleAgentAnalysisAsync.mockResolvedValue({ runId: 911, status: 'RUNNING' })
    mocks.aiAgentRun.mockResolvedValue({ id: 911, status: 'RUNNING' })

    const wrapper = mount(RoleAgentWorkspace, { global: { stubs } })
    await settle()
    await wrapper.get('[data-testid="run-role-analysis-async"]').trigger('click')
    await flush()

    const loading = wrapper.get('[data-testid="role-agent-loading"]')
    expect(loading.get('[data-testid="role-agent-progress-label"]').text()).toContain('正在分析业务数据')

    emitEvent({ event: 'node.started', data: { seq: 1, node: 'coach_roster_expert', label: '正在核对带教学员近况' } })
    emitEvent({ event: 'author.started', data: { seq: 2, node: 'teaching_plan_author', label: '正在整理重点带教建议' } })
    await nextTick()

    expect(loading.get('[data-testid="role-agent-progress-label"]').text()).toBe('正在整理重点带教建议')
    const eventsEl = loading.get('[data-testid="role-agent-progress-events"]')
    expect(eventsEl.text()).toContain('正在核对带教学员近况')
    expect(eventsEl.text()).toContain('正在整理重点带教建议')
    expect(loading.text()).not.toContain('coach_roster_expert')
    expect(loading.text()).not.toContain('teaching_plan_author')
  })

  it('regression: renders failed panel (not result dashboard) when FAILED run has null result with graph metadata', async () => {
    mocks.roleAgentAnalysisAsync.mockResolvedValueOnce({ runId: 912, status: 'RUNNING' })
    mocks.aiAgentRun.mockResolvedValueOnce({
      id: 912,
      status: 'FAILED',
      result: null,
      errorMessage: '模型服务暂时不可用',
      graphId: 'coach_teaching_graph',
      orchestration: { graphId: 'coach_teaching_graph', degraded: true },
      trajectory: [{ seq: 0, event: 'route', agent: 'coach_supervisor' }],
    })

    const wrapper = mount(RoleAgentWorkspace, { global: { stubs } })
    await settle()
    await wrapper.get('[data-testid="run-role-analysis-async"]').trigger('click')
    await flush()

    const main = wrapper.get('[data-testid="role-agent-main"]')
    expect(main.find('[data-testid="role-agent-failed"]').exists()).toBe(true)
    expect(main.get('[data-testid="role-agent-failed"]').text()).toContain('模型服务暂时不可用')
    expect(main.find('[data-result]').exists()).toBe(false)
  })

  it('AC-UI-06: switches ADMIN diagnostics view to full-width layout with history drawer and resets cleanly on new run or failed selection', async () => {
    mocks.store.user = { id: 10, nickname: '管理员', roleCode: 'ADMIN' }
    mocks.roleAgentAnalysisAsync.mockResolvedValueOnce({ runId: 950, status: 'RUNNING' })
    mocks.aiAgentRun.mockResolvedValueOnce({
      id: 950,
      status: 'SUCCEEDED',
      result: { resultState: 'ANALYZED', summary: '管理员概览' },
    })

    const wrapper = mount(RoleAgentWorkspace, { global: { stubs } })
    await settle()
    await wrapper.get('[data-testid="run-role-analysis-async"]').trigger('click')
    await flush()

    const layout = wrapper.get('[data-testid="role-agent-layout"]')
    expect(layout.classes()).not.toContain('workspace-layout--diagnostics-wide')
    expect(wrapper.find('[data-testid="role-agent-side"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="admin-diagnostics-history-toggle"]').exists()).toBe(false)

    // Switch to diagnostics tab -> full-width layout + drawer button
    await wrapper.get('[data-testid="stub-switch-diagnostics"]').trigger('click')
    expect(layout.classes()).toContain('workspace-layout--diagnostics-wide')
    expect(wrapper.find('[data-testid="role-agent-side"]').exists()).toBe(false)

    const toggleBtn = wrapper.get('[data-testid="admin-diagnostics-history-toggle"]')
    await toggleBtn.trigger('click')
    const drawer = wrapper.get('[data-testid="admin-history-drawer"]')

    // Selecting a history run inside the drawer updates result and auto-closes the drawer
    await drawer.get('[data-history-select]').trigger('click')
    expect(wrapper.find('[data-testid="admin-history-drawer"]').exists()).toBe(false)
    expect(wrapper.get('[data-result]').attributes('data-run-id')).toBe('404')

    // Reopen drawer and select a FAILED history run -> closes drawer and displays failed panel with diagnostics
    await wrapper.get('[data-testid="admin-diagnostics-history-toggle"]').trigger('click')
    await wrapper.get('[data-testid="admin-history-drawer"] [data-history-select-failed]').trigger('click')
    expect(wrapper.find('[data-testid="admin-history-drawer"]').exists()).toBe(false)
    expect(wrapper.get('[data-testid="role-agent-failed"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="admin-failed-diagnostics"]').attributes('data-run-id')).toBe('505')
    expect(layout.classes()).not.toContain('workspace-layout--diagnostics-wide')
  })

  it('Review Focus #5: closes drawer, passes activeRunId, and syncs activeView back to report on drawer delete, new analysis submit, and role switch', async () => {
    mocks.store.user = { id: 10, nickname: '管理员', roleCode: 'ADMIN' }
    mocks.roleAgentAnalysisAsync.mockResolvedValueOnce({ runId: 951, status: 'RUNNING' })
    mocks.aiAgentRun.mockResolvedValueOnce({
      id: 951,
      status: 'SUCCEEDED',
      result: { resultState: 'ANALYZED', summary: '管理员首轮概览' },
    })

    const wrapper = mount(RoleAgentWorkspace, { global: { stubs } })
    await settle()
    await wrapper.get('[data-testid="run-role-analysis-async"]').trigger('click')
    await flush()

    await wrapper.get('[data-testid="stub-switch-diagnostics"]').trigger('click')
    expect(wrapper.get('[data-result]').attributes('data-active-view')).toBe('diagnostics')

    // Open drawer: activeRunId is forwarded; deleting active history run resets activeView to report
    await wrapper.get('[data-testid="admin-diagnostics-history-toggle"]').trigger('click')
    const drawer = wrapper.get('[data-testid="admin-history-drawer"]')
    expect(drawer.get('[data-history-agent]').attributes('data-active-run-id')).toBe('951')

    await drawer.get('[data-history-clear]').trigger('click')
    expect(wrapper.find('[data-testid="admin-history-drawer"]').exists()).toBe(false)
    expect(wrapper.get('[data-result]').attributes('data-active-view')).toBe('report')

    // Re-enter diagnostics + open drawer, then submit a new analysis -> closes drawer & resets view
    await wrapper.get('[data-testid="stub-switch-diagnostics"]').trigger('click')
    await wrapper.get('[data-testid="admin-diagnostics-history-toggle"]').trigger('click')
    expect(wrapper.find('[data-testid="admin-history-drawer"]').exists()).toBe(true)

    mocks.roleAgentAnalysisAsync.mockResolvedValueOnce({ runId: 952, status: 'RUNNING' })
    mocks.aiAgentRun.mockResolvedValueOnce({ id: 952, status: 'RUNNING' })
    await wrapper.get('[data-testid="run-role-analysis-async"]').trigger('click')
    await flush()
    expect(wrapper.find('[data-testid="admin-history-drawer"]').exists()).toBe(false)
    expect(wrapper.get('[data-testid="role-agent-layout"]').classes()).not.toContain('workspace-layout--diagnostics-wide')

    // Finish run 952, switch back to diagnostics + open drawer, then switch role -> resets view & closes drawer
    mocks.aiAgentRun.mockResolvedValueOnce({
      id: 952,
      status: 'SUCCEEDED',
      result: { resultState: 'ANALYZED', summary: '管理员二轮概览' },
    })
    await advancePoll()
    expect(wrapper.get('[data-result]').attributes('data-active-view')).toBe('report')
    await wrapper.get('[data-testid="stub-switch-diagnostics"]').trigger('click')
    await wrapper.get('[data-testid="admin-diagnostics-history-toggle"]').trigger('click')

    mocks.store.user = { id: 8, nickname: '教练', roleCode: 'COACH' }
    await flush()
    expect(wrapper.find('[data-testid="admin-history-drawer"]').exists()).toBe(false)
    expect(wrapper.get('[data-testid="role-agent-layout"]').classes()).not.toContain('workspace-layout--diagnostics-wide')
  })
})

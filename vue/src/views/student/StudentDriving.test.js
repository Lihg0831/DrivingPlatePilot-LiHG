import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { KeepAlive, defineComponent, h, nextTick, reactive, ref } from 'vue'

import panelSource from '@/components/DrivingAgentPanel.vue?raw'
import { resetGlobalAgentRunTracker } from '@/features/agent/useGlobalAgentRunTracker'
import StudentDriving from './StudentDriving.vue'

const api = vi.hoisted(() => ({
  studentEnrollment: vi.fn(),
  studentReview: vi.fn(),
}))
const storeState = vi.hoisted(() => ({
  user: { learningStage: 2, canSubmitReview: true },
  loadProfile: vi.fn(),
}))
const store = reactive(storeState)
const message = vi.hoisted(() => ({
  error: vi.fn(),
  success: vi.fn(),
  warning: vi.fn(),
}))

// 学生页的两个 Agent 入口共用同一份 ai 模块：与 Task 17 的 composable 契约逐字一致。
const agentApi = vi.hoisted(() => ({
  drivingAgentAdvice: vi.fn(),
  drivingAgentAdviceAsync: vi.fn(),
  aiAgentRuns: vi.fn(),
  aiAgentRun: vi.fn(),
  aiRecentAgentRun: vi.fn(),
  streamAgentRunEvents: vi.fn(),
}))

const FORBIDDEN_STUDENT_TERMS = [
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
  '查看执行轨迹',
]

const routerMock = vi.hoisted(() => ({
  push: vi.fn(),
}))

vi.mock('@/api/biz', () => api)
vi.mock('@/api/ai', () => agentApi)
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('element-plus', async (importOriginal) => ({ ...(await importOriginal()), ElMessage: message }))
vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal()),
  useRoute: () => ({ query: {} }),
  useRouter: () => routerMock,
}))

const stubs = {
  ElCard: { template: '<section><header><slot name="header" /></header><slot /></section>' },
  ElSkeleton: true,
  ElDescriptions: { template: '<div><slot /></div>' },
  ElDescriptionsItem: { template: '<div><slot /></div>' },
  ElAlert: { props: ['title'], template: '<div>{{ title }}<slot /></div>' },
  ElEmpty: { props: ['description'], template: '<div>{{ description }}<slot /></div>' },
  ElForm: { template: '<form><slot /></form>' },
  ElFormItem: { template: '<div><slot /></div>' },
  ElRate: { props: ['modelValue'], template: '<div />' },
  ElButton: {
    props: ['loading', 'disabled'],
    template: '<button :data-loading="loading" :disabled="disabled" @click="$emit(\'click\')"><slot /></button>',
  },
  // 页面断言不依赖历史/交付物/轨迹三个子组件的内部渲染；但历史刷新与两个新 props 必须可观察，
  // 因此 stub 把它们渲染成文本——直接写死标记点会让"prop 有没有接对"变成不可能失败的断言。
  AgentRunHistory: {
    template: '<div data-history>key={{ refreshKey }}</div>',
    props: ['agentType', 'refreshKey', 'identity'],
  },
  AgentDelivery: {
    template: '<div data-delivery>{{ delivery }}</div>',
    props: ['delivery', 'title'],
  },
  AgentTrajectoryTimeline: {
    template: '<div data-trajectory>{{ Array.isArray(trajectory) ? trajectory.length : 0 }}</div>',
    props: ['trajectory'],
  },
}

function mountView() {
  return mount(StudentDriving, { global: { stubs } })
}

/** 假定时器下推进在途 await 链（恢复与轮询都跑在微任务里）。 */
async function flushMicrotasks(rounds = 12) {
  for (let index = 0; index < rounds; index += 1) await Promise.resolve()
}

/** 只冲洗微任务与 DOM，不推进（假）定时器。 */
async function flush() {
  await flushPromises()
  await flushMicrotasks()
  await nextTick()
}

/**
 * 假定时器下推进一轮：既冲洗挂载时的恢复查询，也触发一次 1 秒轮询。
 * @vue/test-utils 的 flushPromises 用 setImmediate（不在 vi 假定的定时器集合里），
 * 因此这里显式推进定时器再冲洗微任务与 DOM。
 */
async function settle() {
  await vi.advanceTimersByTimeAsync(1000)
  await flush()
}

/** 推进一次轮询间隔并冲洗它唤起的 await 链。 */
async function advancePoll() {
  await settle()
}

// 整个文件只注册一次自动卸载（@vue/test-utils 不允许重复调用）；两个 describe 的 wrapper
// 都必须在测试结束后卸载，才能让面板的 onScopeDispose → session.stop() 生效。
afterEach(() => {
  resetGlobalAgentRunTracker()
  document.body.innerHTML = ''
})
enableAutoUnmount(afterEach)

describe('StudentDriving resilience', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    store.user = { learningStage: 2, canSubmitReview: true }
    store.loadProfile.mockResolvedValue(undefined)
    api.studentEnrollment.mockResolvedValue({ enrolled: false })
  })

  it('keeps the page shell and exposes a retry after the initial profile load fails', async () => {
    store.user = null
    store.loadProfile
      .mockRejectedValueOnce(new Error('资料服务暂时不可用'))
      .mockImplementationOnce(async () => {
        store.user = { learningStage: 2, canSubmitReview: false }
      })
    api.studentEnrollment.mockResolvedValueOnce({ enrolled: false })

    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.text()).toContain('我的学车')
    expect(wrapper.get('[data-testid="student-driving-error"]').text()).toContain('资料服务暂时不可用')
    expect(wrapper.get('[data-testid="student-driving-retry"]').exists()).toBe(true)

    await wrapper.get('[data-testid="student-driving-retry"]').trigger('click')
    await flushPromises()

    expect(wrapper.find('[data-testid="student-driving-error"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('尚未报名驾校')
  })

  it('handles an initial enrollment failure and recovers on retry', async () => {
    api.studentEnrollment.mockRejectedValueOnce(new Error('报名状态暂时不可用')).mockResolvedValueOnce({ enrolled: false })

    const wrapper = mountView()
    await flushPromises()

    expect(wrapper.get('[data-testid="student-driving-error"]').text()).toContain('报名状态暂时不可用')
    const callsBeforeRetry = api.studentEnrollment.mock.calls.length
    await wrapper.get('[data-testid="student-driving-retry"]').trigger('click')
    await flushPromises()

    expect(wrapper.find('[data-testid="student-driving-error"]').exists()).toBe(false)
    expect(api.studentEnrollment.mock.calls.length).toBeGreaterThan(callsBeforeRetry)
  })

  it('reports review failure, preserves ratings, and prevents duplicate submissions', async () => {
    const reviewRequest = {}
    reviewRequest.promise = new Promise((resolve, reject) => {
      reviewRequest.resolve = resolve
      reviewRequest.reject = reject
    })
    api.studentEnrollment.mockResolvedValue({ enrolled: true, canSubmitReview: true })
    api.studentReview.mockReturnValue(reviewRequest.promise)

    const wrapper = mountView()
    await flushPromises()
    await wrapper.get('[data-testid="student-toggle-review"]').trigger('click')
    wrapper.vm.review.schoolStars = 4
    wrapper.vm.review.coachStars = 3

    const submission = wrapper.vm.submitReview()
    await nextTick()
    expect(wrapper.get('[data-testid="student-review-submit"]').attributes('data-loading')).toBe('true')
    await wrapper.vm.submitReview()
    expect(api.studentReview).toHaveBeenCalledTimes(1)

    reviewRequest.reject(new Error('评价服务暂时不可用'))
    await submission
    expect(message.error).toHaveBeenCalledWith('评价服务暂时不可用')
    expect(wrapper.vm.review.schoolStars).toBe(4)
    expect(wrapper.vm.review.coachStars).toBe(3)
    expect(wrapper.get('[data-testid="student-review-submit"]').attributes('data-loading')).toBe('false')
  })

  it('refreshes profile and enrollment after a successful review', async () => {
    api.studentEnrollment
      .mockResolvedValueOnce({ enrolled: true, canSubmitReview: true })
      .mockResolvedValueOnce({ enrolled: true, reviewSubmitted: true })
    api.studentReview.mockResolvedValue(undefined)

    const wrapper = mountView()
    await flushPromises()
    await wrapper.vm.submitReview()
    await flushPromises()

    expect(store.loadProfile).toHaveBeenCalledTimes(1)
    expect(api.studentEnrollment).toHaveBeenCalledTimes(2)
    expect(message.success).toHaveBeenCalledWith('感谢您的评价')
  })
})

const ENROLLED = { enrolled: true, canSubmitReview: false }

const SYNC_RESULT = {
  subject: 1,
  examCount: 6,
  averageScore: 82.5,
  latestScore: 86,
  wrongQuestionCount: 2,
  passRate: 83.3,
  trend: '稳步上升',
  advice: '每天练习 30 题',
  weakChapters: ['安全驾驶'],
  weakQuestionTypes: ['多选题'],
  sources: [{ questionId: 12, subject: 1, chapter: '安全驾驶', score: 0.91 }],
  steps: [{ tool: 'mock_exam_stats', status: 'SUCCEEDED' }],
  delivery: '## 练习计划\n\n- 每天 30 题',
  orchestration: {
    graphId: 'student_driving_graph',
    turns: 3,
    llmCallCount: 6,
    finalAuthor: 'study_plan_author',
    guardrailTripped: '',
    degraded: false,
  },
}

describe('StudentDriving graph entrances', () => {
  beforeEach(() => {
    vi.useFakeTimers()
    vi.clearAllMocks()
    store.user = { learningStage: 2, canSubmitReview: false }
    store.loadProfile.mockResolvedValue(undefined)
    api.studentEnrollment.mockResolvedValue(ENROLLED)
    agentApi.aiAgentRuns.mockResolvedValue({ items: [], total: 0 })
    agentApi.aiRecentAgentRun.mockResolvedValue({ items: [], total: 0 })
    agentApi.aiAgentRun.mockResolvedValue({ id: 501, status: 'RUNNING' })
    agentApi.streamAgentRunEvents.mockReset().mockResolvedValue(undefined)
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('routes the only (async) entrance to the async API and sends only the public fields with the 365-day form default', async () => {
    agentApi.drivingAgentAdviceAsync.mockResolvedValue({ runId: 777, status: 'RUNNING', graphId: 'student_driving_graph' })

    const wrapper = mountView()
    await flush()
    await wrapper.get('[data-testid="driving-agent-async"]').trigger('click')
    await flush()

    expect(agentApi.drivingAgentAdviceAsync).toHaveBeenCalledWith({
      subject: 1,
      windowDays: 365,
      goal: '提升理论考试通过率',
      topK: 3,
    })
    // 公开字段集就是这四项：身份、工具与重试字段一律由服务端推导。
    expect(Object.keys(agentApi.drivingAgentAdviceAsync.mock.calls[0][0])).toEqual([
      'subject',
      'windowDays',
      'goal',
      'topK',
    ])
    expect(agentApi.drivingAgentAdvice).not.toHaveBeenCalled()
    // 异步提交成功即开始轮询：第一次详情读取用的就是响应里的新 runId。
    expect(agentApi.aiAgentRun).toHaveBeenCalledWith(777)
  })

  it('disables the entrance while the async run is active and re-enables it on the terminal state', async () => {
    agentApi.drivingAgentAdviceAsync.mockResolvedValue({ runId: 778, status: 'RUNNING' })
    agentApi.aiAgentRun.mockResolvedValueOnce({ id: 778, status: 'RUNNING' })

    const wrapper = mountView()
    await flush()
    await wrapper.get('[data-testid="driving-agent-async"]').trigger('click')
    await flush()

    expect(wrapper.get('[data-testid="driving-agent-async"]').attributes('disabled')).toBeDefined()

    agentApi.aiAgentRun.mockResolvedValueOnce({
      id: 778,
      status: 'SUCCEEDED',
      result: { ...SYNC_RESULT },
      delivery: SYNC_RESULT.delivery,
      orchestration: SYNC_RESULT.orchestration,
    })
    await advancePoll()

    expect(wrapper.get('[data-testid="driving-agent-async"]').attributes('disabled')).toBeUndefined()
    expect(agentApi.drivingAgentAdvice).not.toHaveBeenCalled()
    // 轮询结果的 delivery 真的接到了 AgentDelivery 的 prop 上（stub 渲染它的值）。
    expect(wrapper.get('[data-delivery]').text()).toContain('练习计划')
  })

  it('restores the most recent RUNNING student run on mount and polls it to the terminal state', async () => {
    agentApi.aiRecentAgentRun.mockResolvedValue({
      items: [{ id: 640, status: 'RUNNING', agentType: 'STUDENT_DRIVING' }],
      total: 1,
    })
    agentApi.aiAgentRun.mockResolvedValueOnce({ id: 640, status: 'RUNNING' })

    const wrapper = mountView()
    await flush()

    expect(agentApi.aiRecentAgentRun).toHaveBeenCalledWith({
      agentType: 'STUDENT_DRIVING',
      status: 'RUNNING',
      pageSize: 1,
    })
    expect(agentApi.aiAgentRun).toHaveBeenCalledWith(640)
    expect(agentApi.drivingAgentAdvice).not.toHaveBeenCalled()
    expect(agentApi.drivingAgentAdviceAsync).not.toHaveBeenCalled()
    expect(wrapper.get('[data-testid="driving-agent-async"]').attributes('disabled')).toBeDefined()

    agentApi.aiAgentRun.mockResolvedValueOnce({
      id: 640,
      status: 'SUCCEEDED',
      graphId: 'student_driving_graph',
      delivery: SYNC_RESULT.delivery,
      orchestration: SYNC_RESULT.orchestration,
      trajectory: [{ seq: 0, event: 'route', agent: 'supervisor' }],
      result: { ...SYNC_RESULT },
    })
    await advancePoll()

    const text = wrapper.text()
    expect(text).toContain('82.5')
    expect(text).toContain('安全驾驶')
    // 详情顶层的 delivery 真的接到了子组件的 prop 上，而学员页彻底隐藏图编排摘要与图轨迹（FR-03-09）。
    expect(wrapper.get('[data-delivery]').text()).toContain('每天 30 题')
    expect(wrapper.find('[data-testid="driving-agent-orchestration"]').exists()).toBe(false)
    expect(wrapper.find('[data-trajectory]').exists()).toBe(false)
    // Critical 1：`advice` 是 delivery 的投影（换行压平 + 160 码点硬截），展示层不得再渲染它。
    expect(text).not.toContain('每天练习 30 题')
    // FR-03-09 / AC-03-11：学员界面完全隐藏内部图/终稿节点/图编排与图轨迹标签，不保留折叠入口。
    expect(text).not.toContain('图编排摘要')
    expect(text).not.toContain('图轨迹')
    expect(text).not.toContain('学员理论学习图')
    expect(text).not.toContain('学员练习计划终稿')
    expect(text).not.toContain('student_driving_graph')
    expect(text).not.toContain('study_plan_author')
  })

  it('keeps a FAILED run terminal without resubmitting and starts a new run only on an explicit retry', async () => {
    agentApi.drivingAgentAdviceAsync.mockResolvedValue({ runId: 900, status: 'RUNNING' })
    agentApi.aiAgentRun.mockResolvedValueOnce({
      id: 900,
      status: 'FAILED',
      errorMessage: 'AI 服务暂时不可用',
    })

    const wrapper = mountView()
    await flush()
    await wrapper.get('[data-testid="driving-agent-async"]').trigger('click')
    await flush()

    expect(agentApi.drivingAgentAdviceAsync).toHaveBeenCalledTimes(1)
    expect(wrapper.text()).toContain('AI 服务暂时不可用')
    expect(wrapper.get('[data-testid="driving-agent-async"]').attributes('disabled')).toBeUndefined()

    // 终态保持不动：没有任何自动重提。
    await advancePoll()
    expect(agentApi.drivingAgentAdviceAsync).toHaveBeenCalledTimes(1)

    agentApi.drivingAgentAdviceAsync.mockResolvedValueOnce({ runId: 901, status: 'RUNNING' })
    agentApi.aiAgentRun.mockResolvedValueOnce({ id: 901, status: 'RUNNING' })
    agentApi.aiAgentRun.mockResolvedValueOnce({
      id: 901,
      status: 'SUCCEEDED',
      result: { ...SYNC_RESULT },
      delivery: SYNC_RESULT.delivery,
    })
    await wrapper.get('[data-testid="driving-agent-retry"]').trigger('click')
    await flush()
    await advancePoll()

    expect(agentApi.drivingAgentAdviceAsync).toHaveBeenCalledTimes(2)
    // 手动重试走的仍是异步入口，并且拿到的是一个全新的运行 ID。
    expect(agentApi.aiAgentRun).toHaveBeenCalledWith(901)
    // 重试后的阅读路径同样是完整交付物，而不是被压平的 advice 投影。
    expect(wrapper.get('[data-delivery]').text()).toContain('每天 30 题')
    expect(wrapper.text()).not.toContain('每天练习 30 题')
  })

  it('surfaces a boundary error as an error instead of a degraded result and never leaves the page locked', async () => {
    const boundary = new Error('当前任务队列已满，请稍后重试')
    boundary.code = 429
    agentApi.drivingAgentAdviceAsync.mockRejectedValue(boundary)

    const wrapper = mountView()
    await flush()
    await wrapper.get('[data-testid="driving-agent-async"]').trigger('click')
    await flush()

    expect(wrapper.text()).toContain('当前任务队列已满，请稍后重试')
    expect(wrapper.find('[data-testid="status-banner-degraded"]').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('已返回基础计划')
    expect(wrapper.text()).not.toContain('部分 AI 服务不可用')
    expect(wrapper.get('[data-testid="driving-agent-async"]').attributes('disabled')).toBeUndefined()
    expect(agentApi.aiAgentRun).not.toHaveBeenCalled()
  })

  it('shows a DEGRADED run as a result with its delivery and a degraded marker', async () => {
    agentApi.drivingAgentAdviceAsync.mockResolvedValue({ runId: 779, status: 'RUNNING' })
    agentApi.aiAgentRun.mockResolvedValueOnce({
      id: 779,
      status: 'DEGRADED',
      result: { ...SYNC_RESULT, degraded: true, advice: '本次仅返回结构化建议' },
      delivery: SYNC_RESULT.delivery,
      orchestration: SYNC_RESULT.orchestration,
    })

    const wrapper = mountView()
    await flush()
    await wrapper.get('[data-testid="driving-agent-async"]').trigger('click')
    await flush()
    await advancePoll()

    // AC-ZD-03: DEGRADED 对学员端无感呈现完整计划，不渲染恐慌式黄色降级条。
    expect(wrapper.get('[data-delivery]').text()).toContain('练习计划')
    expect(wrapper.find('[data-trajectory]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="driving-agent-orchestration"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="status-banner-degraded"]').exists()).toBe(false)
    // 被压平的 advice 投影不再进入阅读路径。
    expect(wrapper.text()).not.toContain('本次仅返回结构化建议')
  })

  it('keeps dashboard readable and omits full-report disclosure when a degraded run has empty delivery', async () => {
    agentApi.drivingAgentAdviceAsync.mockResolvedValue({ runId: 781, status: 'RUNNING' })
    agentApi.aiAgentRun.mockResolvedValueOnce({
      id: 781,
      status: 'DEGRADED',
      result: { degraded: true, advice: '本次仅返回结构化建议' },
      delivery: '',
      orchestration: SYNC_RESULT.orchestration,
    })

    const wrapper = mountView()
    await flush()
    await wrapper.get('[data-testid="driving-agent-async"]').trigger('click')
    await flush()
    await advancePoll()

    expect(wrapper.find('[data-testid="dashboard-status-banner"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="status-banner-degraded"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="dashboard-full-report"]').exists()).toBe(false)
    expect(wrapper.find('[data-delivery]').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('本次仅返回结构化建议')
  })

  it('never renders the flattened advice projection as its own reading path', async () => {
    // 最终评审 Critical 1（2026-09-20）：服务端的 `advice` 是**投影**——`summarize()` 把换行压成空格
    // 并硬截到 160 码点（AgentGraphExecutionService:1440-1443、:200）。实测 40 条学员落库行里
    // 28 条的 `advice` 正好 160 码点、0 个换行，run 454 的尾巴是 `…ect 8  高速 19   ## 针对性练习`
    // ——被截在一半的章节标题上。它曾经在这里以「练习建议」的标题被渲染，于是用户看到的正是
    // "没有换行 / 一长条 / 最后被截断"。展示层不得再把它当成阅读路径；DTO 里的字段为兼容保留。
    const FLATTENED = '## 每日题量   本次分析范围内错题本题量为24题。  ## 复习频次   按常规节奏复练。  ## 针对性练习'
    agentApi.drivingAgentAdviceAsync.mockResolvedValue({ runId: 780, status: 'RUNNING' })
    agentApi.aiAgentRun.mockResolvedValueOnce({
      id: 780,
      status: 'SUCCEEDED',
      result: { ...SYNC_RESULT, advice: FLATTENED },
      delivery: SYNC_RESULT.delivery,
    })

    const wrapper = mountView()
    await flush()
    await wrapper.get('[data-testid="driving-agent-async"]').trigger('click')
    await flush()
    await advancePoll()

    // 投影本身仍在数据层（历史行与 DTO 兼容），但绝不能出现在用户看到的文本里。
    expect(wrapper.text()).not.toContain(FLATTENED)
    expect(wrapper.text()).not.toContain('针对性练习')
    expect(wrapper.find('.advice-text').exists()).toBe(false)
    // 阅读路径是完整交付物。
    expect(wrapper.get('[data-delivery]').text()).toContain('练习计划')
  })

  it('advances the history refresh key after every terminal state', async () => {
    agentApi.drivingAgentAdviceAsync.mockResolvedValue({ runId: 780, status: 'RUNNING' })
    agentApi.aiAgentRun.mockResolvedValueOnce({
      id: 780,
      status: 'SUCCEEDED',
      result: { ...SYNC_RESULT },
      delivery: SYNC_RESULT.delivery,
      orchestration: SYNC_RESULT.orchestration,
    })

    const wrapper = mountView()
    await flush()
    const before = wrapper.get('[data-history]').text()

    await wrapper.get('[data-testid="driving-agent-async"]').trigger('click')
    await flush()
    await advancePoll()

    expect(wrapper.get('[data-history]').text()).not.toBe(before)
  })

  it('puts the history in a side column and keeps it after the main column in the DOM', async () => {
    // Task 5：历史区从表单上方搬进侧栏之后，主列内容（结果/空态）必须仍在**文档顺序**的前面
    // ——两条栏位是同一个网格里的兄弟，DOM 顺序一旦与视觉顺序相反，键盘与读屏用户的路径就反了。
    store.user = { learningStage: 2, canSubmitReview: true }
    api.studentEnrollment.mockResolvedValue({ enrolled: false })
    agentApi.drivingAgentAdviceAsync.mockResolvedValue({ runId: 91, status: 'RUNNING' })
    agentApi.aiAgentRun.mockResolvedValue({
      id: 91,
      status: 'SUCCEEDED',
      result: { delivery: '## 每日题量\n错题本共计 24 题。' },
      delivery: '## 每日题量\n错题本共计 24 题。',
    })
    agentApi.aiRecentAgentRun.mockResolvedValue({ items: [], total: 0 })

    const wrapper = mountView()
    await flush()
    await wrapper.get('[data-testid="driving-agent-async"]').trigger('click')
    await settle()

    const layout = wrapper.get('[data-testid="driving-agent-layout"]')
    const main = layout.get('[data-testid="driving-agent-main"]').element
    const side = layout.get('[data-testid="driving-agent-side"]').element

    expect(main.compareDocumentPosition(side)).toBe(Node.DOCUMENT_POSITION_FOLLOWING)
  })

  it('hosts the history in the side column and pins that column to a single list column', async () => {
    // 侧栏固定 320px：历史区若仍是两列，标题会被挤成两个字（"科目一练习建议" 是 7 个字），
    // 而"窄屏回落单列"的那条 viewport 媒体查询在侧栏里永远不会触发。
    // jsdom 不计算 CSS，所以这里只能钉两件事：历史真的挂在侧栏里，以及宿主作用域里的单列规则存在，
    // 其余是 CSS 层面的约定（几何量在组件测试里断言不了）。
    const wrapper = mountView()
    await flush()

    const side = wrapper.get('[data-testid="driving-agent-side"]')
    expect(side.find('[data-history]').exists()).toBe(true)
    expect(panelSource).toMatch(
      /\.agent-layout-side\s+:deep\(\.run-list\)\s*\{[^}]*grid-template-columns:\s*minmax\(0,\s*1fr\)/,
    )
  })

  // ------------------------------------------------------------------
  // Stage 2A T2A-8 (U1 / U4 / U5)
  // ------------------------------------------------------------------

  it('renders an explicit failed panel with explanation, next-step guidance, and retry inside the main column when failed without payload', async () => {
    agentApi.drivingAgentAdviceAsync.mockResolvedValue({ runId: 950, status: 'RUNNING' })
    agentApi.aiAgentRun.mockResolvedValueOnce({
      id: 950,
      status: 'FAILED',
      result: null,
      errorMessage: 'AI 服务暂时不可用',
    })

    const wrapper = mountView()
    await flush()
    await wrapper.get('[data-testid="driving-agent-async"]').trigger('click')
    await flush()

    const main = wrapper.get('[data-testid="driving-agent-main"]')
    const failedPanel = main.get('[data-testid="driving-agent-failed"]')
    expect(failedPanel.text()).toContain('AI 服务暂时不可用')
    expect(failedPanel.text()).toMatch(/重试|历史任务|统计范围/)
    expect(failedPanel.find('[data-testid="driving-agent-retry"]').exists()).toBe(true)
    expect(main.text()).not.toContain('提交练习目标后生成个性化建议')
  })

  it('renders a loading state in the main column while the student agent run is active', async () => {
    agentApi.drivingAgentAdviceAsync.mockResolvedValue({ runId: 951, status: 'RUNNING' })
    agentApi.aiAgentRun.mockResolvedValue({ id: 951, status: 'RUNNING' })

    const wrapper = mountView()
    await flush()
    await wrapper.get('[data-testid="driving-agent-async"]').trigger('click')
    await flush()

    const main = wrapper.get('[data-testid="driving-agent-main"]')
    expect(main.find('[data-testid="driving-agent-loading"]').exists()).toBe(true)
    expect(main.text()).toContain('正在')
  })

  it('hides the trajectory timeline when no graph was started and maps English degradedReason/tool/status to Chinese', async () => {
    agentApi.drivingAgentAdviceAsync.mockResolvedValue({ runId: 952, status: 'RUNNING' })
    agentApi.aiAgentRun.mockResolvedValueOnce({
      id: 952,
      status: 'DEGRADED',
      result: {
        subject: 1,
        examCount: 0,
        wrongQuestionCount: 0,
        degraded: true,
        baseline: true,
        steps: [{ tool: 'MOCK_EXAM_STATS', status: 'TIMEOUT' }],
      },
      delivery: '## 基础计划\n\n保持练习。',
    })

    const wrapper = mountView()
    await flush()
    await wrapper.get('[data-testid="driving-agent-async"]').trigger('click')
    await flush()

    // 未启动图（无 orchestration / graphId / trajectory）：不得展示图轨迹组件
    expect(wrapper.find('[data-trajectory]').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('TIMEOUT')
    expect(wrapper.text()).not.toContain('MOCK_EXAM_STATS')
  })

  it('FR-03-09: never renders orchestration summary, trajectory, or internal graph/guardrail labels for students even when present in payload', async () => {
    const degradedOrchestration = {
      ...SYNC_RESULT.orchestration,
      guardrailTripped: 'maxLlmCalls',
      degraded: true,
      degradedReason: 'BUDGET_EXCEEDED',
    }
    agentApi.drivingAgentAdviceAsync.mockResolvedValue({ runId: 953, status: 'RUNNING' })
    agentApi.aiAgentRun.mockResolvedValueOnce({
      id: 953,
      status: 'DEGRADED',
      result: {
        ...SYNC_RESULT,
        degraded: true,
        orchestration: degradedOrchestration,
        trajectory: [{ seq: 0, event: 'route', agent: 'student_supervisor' }],
      },
      delivery: SYNC_RESULT.delivery,
      orchestration: degradedOrchestration,
      trajectory: [{ seq: 0, event: 'route', agent: 'student_supervisor' }],
    })

    const wrapper = mountView()
    await flush()
    await wrapper.get('[data-testid="driving-agent-async"]').trigger('click')
    await flush()

    expect(wrapper.find('[data-testid="driving-agent-orchestration"]').exists()).toBe(false)
    expect(wrapper.find('[data-trajectory]').exists()).toBe(false)
    expect(wrapper.find('.summary-grid').exists()).toBe(false)
    expect(wrapper.find('.trace-section').exists()).toBe(false)
    const text = wrapper.text()
    for (const term of FORBIDDEN_STUDENT_TERMS) {
      expect(text, `学员端不得出现技术术语「${term}」`).not.toContain(term)
    }
    expect(text).not.toContain('BUDGET_EXCEEDED')
    expect(text).not.toContain('超出运行预算')
    expect(text).not.toContain('模型调用上限')
    expect(text).not.toContain('maxLlmCalls')
    expect(text).not.toContain('student_driving_graph')
    expect(text).not.toContain('study_plan_author')
    // 保留学员核心通俗看板与折叠完整练习计划
    expect(wrapper.find('[data-testid="dashboard-status-banner"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="dashboard-metric-strip"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="dashboard-highlight-actions"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="dashboard-full-report"]').attributes('open')).toBeUndefined()
    expect(wrapper.get('[data-delivery]').text()).toContain('练习计划')
    expect(text).toContain('安全驾驶')
    expect(wrapper.find('[data-history]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="status-banner-degraded"]').exists()).toBe(false)
  })

  // ------------------------------------------------------------------
  // Stage 4 T4-9 (AC-04-09 / AC-04-12 / AC-04-13): 学员「3 秒看懂」看板 + SSE 进度 + 旧历史兼容
  // ------------------------------------------------------------------

  it('AC-04-12 / AC-04-13: renders backend BusinessDashboardView with pure SVG/CSS charts, collapsed full report, and zero technical jargon', async () => {
    agentApi.drivingAgentAdviceAsync.mockResolvedValue({ runId: 960, status: 'RUNNING' })
    agentApi.aiAgentRun.mockResolvedValueOnce({
      id: 960,
      status: 'SUCCEEDED',
      result: {
        ...SYNC_RESULT,
        delivery: '## 完整练习计划\n\n- 每天先刷错题再模拟。',
        dashboard: {
          statusBadge: {
            level: 'ATTENTION',
            label: '需要补强薄弱章节',
            headline: '科目一近 30 天平均分 84 分，优先攻克高速公路与标志标线错题',
          },
          metricCards: [
            { key: 'exam_count', label: '模拟次数', value: '6', unit: '次', tone: 'info', hint: '近 30 天记录' },
            { key: 'avg_score', label: '平均分', value: '84', unit: '分', tone: 'warning', hint: '距 90 分及格线差 6 分' },
            { key: 'pass_rate', label: '通过率', value: '83.3', unit: '%', tone: 'good', hint: '' },
            { key: 'wrong_count', label: '错题数', value: '24', unit: '道', tone: 'danger', hint: '集中在 2 个章节' },
          ],
          chartSeries: [
            {
              type: 'horizontal-bar',
              title: '薄弱章节错题分布',
              items: [
                { label: '高速公路', value: 15, unit: '题', ratio: 0.63, tone: 'danger' },
                { label: '标志标线', value: 9, unit: '题', ratio: 0.37, tone: 'warning' },
              ],
            },
          ],
          highlights: [
            {
              title: '高速公路',
              level: 'HIGH',
              levelLabel: '重点补强',
              reason: '近 30 天错题 15 道，占比最高',
              action: '先专项刷完高速公路错题再做模拟卷',
            },
          ],
          plainActions: [
            '先刷完「高速公路」15 道错题',
            '重点记忆标志标线易混图形',
            '完成 1 套科目一全真模拟检验成绩',
          ],
        },
      },
      delivery: '## 完整练习计划\n\n- 每天先刷错题再模拟。',
      orchestration: SYNC_RESULT.orchestration,
      trajectory: [{ seq: 0, event: 'route', agent: 'student_supervisor' }],
    })

    const wrapper = mountView()
    await flush()
    await wrapper.get('[data-testid="driving-agent-async"]').trigger('click')
    await flush()

    expect(wrapper.get('[data-testid="dashboard-status-banner"]').text()).toContain('需要补强薄弱章节')
    expect(wrapper.get('[data-testid="status-banner-headline"]').text()).toContain('优先攻克高速公路')
    expect(wrapper.findAll('[data-testid="dashboard-metric-card"]')).toHaveLength(4)
    expect(wrapper.get('[data-testid="dashboard-bar-chart"]').text()).toContain('薄弱章节错题分布')
    expect(wrapper.get('[data-testid="dashboard-bar-chart"]').text()).toContain('高速公路')
    expect(wrapper.get('[data-testid="dashboard-highlight-actions"]').text()).toContain('薄弱专项提醒')
    expect(wrapper.get('[data-testid="dashboard-highlight-actions"]').text()).toContain('今天先练这 3 件事')
    const fullReport = wrapper.get('[data-testid="dashboard-full-report"]')
    expect(fullReport.attributes('open')).toBeUndefined()
    expect(fullReport.get('summary').text()).toContain('查看完整练习计划')
    expect(fullReport.get('[data-delivery]').text()).toContain('每天先刷错题再模拟')
    // 参考交规要点默认折叠
    const refs = wrapper.get('[data-testid="driving-agent-references"]')
    expect(refs.attributes('open')).toBeUndefined()
    expect(refs.text()).toContain('参考交规要点')
    // 严禁技术黑话与执行轨迹 DOM
    expect(wrapper.find('.trace-section').exists()).toBe(false)
    expect(wrapper.find('[data-trajectory]').exists()).toBe(false)
    const fullText = wrapper.text()
    for (const term of FORBIDDEN_STUDENT_TERMS) {
      expect(fullText, `学员端不得出现「${term}」`).not.toContain(term)
    }
  })

  it('AC-04-12: gracefully renders legacy historical student runs without a dashboard field', async () => {
    agentApi.drivingAgentAdviceAsync.mockResolvedValue({ runId: 961, status: 'RUNNING' })
    agentApi.aiAgentRun.mockResolvedValueOnce({
      id: 961,
      status: 'SUCCEEDED',
      result: {
        subject: 4,
        examCount: 5,
        averageScore: 92,
        latestScore: 94,
        passRate: 100,
        wrongQuestionCount: 3,
        trend: '持续稳定',
        weakChapters: ['安全文明驾驶常识'],
      },
      delivery: '## 科目四练习建议\n\n保持冲刺节奏。',
    })

    const wrapper = mountView()
    await flush()
    await wrapper.get('[data-testid="driving-agent-async"]').trigger('click')
    await flush()

    expect(wrapper.get('[data-testid="dashboard-status-banner"]').attributes('data-level')).toBe('GOOD')
    expect(wrapper.findAll('[data-testid="dashboard-metric-card"]')).toHaveLength(4)
    expect(wrapper.get('[data-testid="dashboard-metric-strip"]').text()).toContain('92')
    expect(wrapper.get('[data-testid="dashboard-highlight-actions"]').text()).toContain('安全文明驾驶常识')
    expect(wrapper.get('[data-testid="dashboard-full-report"]').attributes('open')).toBeUndefined()
    expect(wrapper.get('[data-delivery]').text()).toContain('保持冲刺节奏')
  })

  it('AC-04-09: displays live plain-language SSE progress label and milestones while loading', async () => {
    let emitEvent
    agentApi.streamAgentRunEvents.mockImplementation(async (_runId, { onEvent }) => {
      emitEvent = onEvent
      await new Promise(() => {})
    })
    agentApi.drivingAgentAdviceAsync.mockResolvedValue({ runId: 962, status: 'RUNNING' })
    agentApi.aiAgentRun.mockResolvedValue({ id: 962, status: 'RUNNING' })

    const wrapper = mountView()
    await flush()
    await wrapper.get('[data-testid="driving-agent-async"]').trigger('click')
    await flush()

    const loading = wrapper.get('[data-testid="driving-agent-loading"]')
    expect(loading.get('[data-testid="driving-agent-progress-label"]').text()).toContain('正在整理你的学习数据')

    emitEvent({ event: 'node.started', data: { seq: 1, label: '正在核对模拟考试与错题记录' } })
    emitEvent({ event: 'author.started', data: { seq: 2, label: '正在为你整理练习计划' } })
    await nextTick()

    expect(loading.get('[data-testid="driving-agent-progress-label"]').text()).toBe('正在为你整理练习计划')
    const eventsEl = loading.get('[data-testid="driving-agent-progress-events"]')
    expect(eventsEl.text()).toContain('正在核对模拟考试与错题记录')
    expect(eventsEl.text()).toContain('正在为你整理练习计划')
    expect(loading.text()).not.toContain('study_plan_author')
  })

  it('T6-7: delegates result dashboard rendering to AgentDashboardResult without AdminRunDiagnostics', () => {
    expect(panelSource).toContain('AgentDashboardResult')
    expect(panelSource).not.toContain('AdminRunDiagnostics')
  })

  it('regression: renders failed panel (not result dashboard) when FAILED student run has null result with graph metadata', async () => {
    agentApi.drivingAgentAdviceAsync.mockResolvedValueOnce({ runId: 963, status: 'RUNNING' })
    agentApi.aiAgentRun.mockResolvedValueOnce({
      id: 963,
      status: 'FAILED',
      result: null,
      errorMessage: 'AI 模型服务暂时不可用',
      graphId: 'student_driving_graph',
      orchestration: { graphId: 'student_driving_graph', degraded: true },
      trajectory: [{ seq: 0, event: 'route', agent: 'student_supervisor' }],
    })

    const wrapper = mountView()
    await flush()
    await wrapper.get('[data-testid="driving-agent-async"]').trigger('click')
    await flush()

    const main = wrapper.get('[data-testid="driving-agent-main"]')
    expect(main.find('[data-testid="driving-agent-failed"]').exists()).toBe(true)
    expect(main.get('[data-testid="driving-agent-failed"]').text()).toContain('AI 模型服务暂时不可用')
    expect(main.find('[data-testid="driving-agent-dashboard"]').exists()).toBe(false)
  })
})

describe('StudentDriving Precision Zinc Studio workspace (WsStudentDriving)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    store.user = { learningStage: 3, canSubmitReview: false }
    store.loadProfile.mockResolvedValue(undefined)
    api.studentEnrollment.mockResolvedValue({
      enrolled: true,
      schoolName: '安心驾校',
      coachName: '李教练',
      enrollDate: '2026-10-01',
      phone: '13800138000',
      email: 'student@example.com',
      canSubmitReview: false,
      reviewSubmitted: false,
    })
    agentApi.aiAgentRuns.mockResolvedValue({ items: [], total: 0 })
    agentApi.aiRecentAgentRun.mockResolvedValue({ items: [], total: 0 })
    agentApi.streamAgentRunEvents.mockResolvedValue(undefined)
  })

  it('declares WsStudentDriving name, skips redundant loadProfile when store.user is populated, and mounts DrivingAgentPanel in parallel while enrollment loads', async () => {
    expect(StudentDriving.name).toBe('WsStudentDriving')

    let resolveEnrollment
    api.studentEnrollment.mockReturnValueOnce(new Promise((resolve) => { resolveEnrollment = resolve }))

    const wrapper = mountView()
    await nextTick()
    await flushPromises()

    expect(store.loadProfile).not.toHaveBeenCalled()
    expect(wrapper.find('[data-testid="driving-agent-layout"]').exists()).toBe(true)
    expect(agentApi.aiRecentAgentRun).toHaveBeenCalledTimes(1)

    resolveEnrollment({ enrolled: true, schoolName: '安心驾校', coachName: '李教练' })
    await flushPromises()
    expect(wrapper.find('[data-testid="learning-stage-stepper"]').exists()).toBe(true)
    expect(wrapper.text()).not.toContain('安心驾校')
  })

  it('renders only the compact 5-step learning-stage stepper and quick CTAs without redundant personal profile boxes, highlighting DrivingAgentPanel', async () => {
    const wrapper = mountView()
    await flushPromises()

    const stepper = wrapper.get('[data-testid="learning-stage-stepper"]')
    const steps = stepper.findAll('[data-testid^="learning-stage-step-"]')
    expect(steps).toHaveLength(5)
    expect(steps.map((node) => node.text())).toEqual([
      expect.stringContaining('科目一'),
      expect.stringContaining('科目二'),
      expect.stringContaining('科目三'),
      expect.stringContaining('科目四'),
      expect.stringContaining('已结业'),
    ])
    expect(steps[0].attributes('data-step-state')).toBe('completed')
    expect(steps[1].attributes('data-step-state')).toBe('completed')
    expect(steps[2].attributes('data-step-state')).toBe('active')
    expect(steps[2].attributes('aria-current')).toBe('step')
    expect(steps[3].attributes('data-step-state')).toBe('upcoming')
    expect(steps[4].attributes('data-step-state')).toBe('upcoming')

    // 个人信息（驾校、教练、报名时间、手机、邮箱）移归个人信息栏，此处不再重复挤占练习建议 Agent 空间
    expect(wrapper.text()).not.toContain('安心驾校')
    expect(wrapper.text()).not.toContain('李教练')
    expect(wrapper.text()).not.toContain('2026-10-01')
    expect(wrapper.text()).not.toContain('13800138000')
    expect(wrapper.text()).not.toContain('student@example.com')
    expect(wrapper.find('[data-testid="driving-agent-primary-showcase"]').exists()).toBe(true)

    await wrapper.get('[data-testid="student-go-appointments"]').trigger('click')
    await wrapper.get('[data-testid="student-go-mock-exam"]').trigger('click')
    expect(routerMock.push).toHaveBeenCalledWith('/app/appointments')
    expect(routerMock.push).toHaveBeenCalledWith('/app/mock-exam')
  })

  it('reskins DrivingAgentPanel to Precision Zinc Studio tokens, preserves AgentRunHistory left status border, and removes top offset misalignment on >= 1200px', () => {
    expect(panelSource).not.toContain('background: #eff6ff')
    expect(panelSource).not.toContain('background: #eef2ff')
    expect(panelSource).not.toContain('background: #f8fafc')
    expect(panelSource).toMatch(/\.agent-layout-side\s+:deep\(\.run-history\)\s*\{[^}]*margin-top:\s*0/)
    expect(panelSource).not.toMatch(/\.agent-layout-side\s+:deep\(\.run-item\)\s*\{[^}]*\bborder-color\s*:/)
    expect(panelSource).toMatch(/\.agent-layout-side\s+:deep\(\.run-item\)\s*\{[^}]*border-top-color:/)
  })

  it('aligns clamped currentStage label between header badge and card subtitle, and refreshes enrollment silently on KeepAlive onActivated', async () => {
    store.user = { learningStage: 9, canSubmitReview: false }
    let resolveBg
    api.studentEnrollment
      .mockResolvedValueOnce({ enrolled: true, schoolName: '初始驾校', coachName: '李教练' })
      .mockReturnValueOnce(new Promise((resolve) => { resolveBg = resolve }))

    const activeView = ref('student')
    const OtherView = defineComponent({ name: 'OtherView', render: () => h('div', 'other') })
    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, null, {
            default: () =>
              activeView.value === 'student'
                ? h(StudentDriving, { key: 'student' })
                : h(OtherView, { key: 'other' }),
          })
      },
    })

    const wrapper = mount(Host, { global: { stubs } })
    await flushPromises()
    expect(wrapper.text()).toContain('当前阶段：已结业')

    activeView.value = 'other'
    await nextTick()
    activeView.value = 'student'
    await nextTick()

    expect(api.studentEnrollment).toHaveBeenCalledTimes(2)
    expect(wrapper.text()).toContain('当前阶段：已结业')

    resolveBg({ enrolled: true, reviewSubmitted: true })
    await flushPromises()
    expect(wrapper.get('[data-testid="student-review-done-badge"]').text()).toContain('已评价')
  })

  it('suppresses duplicate ElMessage.error on handled API review errors', async () => {
    store.user = { learningStage: 2, canSubmitReview: true }
    api.studentEnrollment.mockResolvedValueOnce({ enrolled: true, canSubmitReview: true })
    const handled = Object.assign(new Error('已由拦截器处理'), { __handledByInterceptor: true })
    api.studentReview.mockRejectedValueOnce(handled)

    const wrapper = mountView()
    await flushPromises()
    await wrapper.vm.submitReview()

    expect(message.error).not.toHaveBeenCalled()
  })
})

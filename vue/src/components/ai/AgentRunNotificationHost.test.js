import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { nextTick, reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  route: null,
  router: { push: vi.fn(), replace: vi.fn() },
  store: null,
  notifyHandles: [],
  elNotification: vi.fn(),
  aiAgentRun: vi.fn(),
  aiRecentAgentRun: vi.fn(),
  streamAgentRunEvents: vi.fn(),
}))

vi.mock('vue-router', () => ({
  useRoute: () => mocks.route,
  useRouter: () => mocks.router,
}))

vi.mock('@/stores/user', () => ({
  useUserStore: () => mocks.store,
}))

vi.mock('element-plus', () => ({
  ElNotification: (...args) => mocks.elNotification(...args),
}))

vi.mock('@/api/ai', () => ({
  aiAgentRun: (...args) => mocks.aiAgentRun(...args),
  aiRecentAgentRun: (...args) => mocks.aiRecentAgentRun(...args),
  streamAgentRunEvents: (...args) => mocks.streamAgentRunEvents(...args),
}))

import {
  resetGlobalAgentRunTracker,
  useGlobalAgentRunTracker,
} from '@/features/agent/useGlobalAgentRunTracker'
import AgentRunNotificationHost from './AgentRunNotificationHost.vue'

enableAutoUnmount(afterEach)

describe('AgentRunNotificationHost.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    resetGlobalAgentRunTracker()
    mocks.notifyHandles = []
    mocks.route = reactive({ path: '/app/schools', query: {} })
    mocks.store = reactive({
      token: 'tok-admin',
      user: { id: 1, username: 'admin', roleCode: 'ADMIN' },
    })
    mocks.aiRecentAgentRun.mockResolvedValue({ items: [], total: 0 })
    mocks.streamAgentRunEvents.mockImplementation(() => new Promise(() => {}))
    mocks.elNotification.mockImplementation((opts) => {
      const handle = { close: vi.fn(), opts }
      mocks.notifyHandles.push(handle)
      return handle
    })
  })

  afterEach(() => {
    resetGlobalAgentRunTracker()
  })

  it('pops ElNotification when task finishes while user is on /app/schools or / HomePage and jumps on click', async () => {
    mount(AgentRunNotificationHost)
    await flushPromises()

    // User navigated to HomePage '/'
    mocks.route.path = '/'
    await nextTick()

    const tracker = useGlobalAgentRunTracker()
    const detail = {
      id: 901,
      status: 'SUCCEEDED',
      title: '平台运营总览',
      summary: '平台共 8 家驾校，发现 2 项高优先事项',
      result: { summary: '平台共 8 家驾校，发现 2 项高优先事项' },
    }
    mocks.aiAgentRun.mockResolvedValueOnce(detail)

    await tracker.trackRun({
      runId: 901,
      agentType: 'ADMIN_GOVERNANCE',
      roleCode: 'ADMIN',
      title: '平台运营总览',
      originPath: '/app/intelligent-assistant',
      identityKey: 'tok-admin:1:ADMIN',
    })
    await flushPromises()
    await nextTick()

    expect(mocks.elNotification).toHaveBeenCalledTimes(1)
    const call = mocks.elNotification.mock.calls[0][0]
    expect(call.type).toBe('success')
    expect(call.title).toContain('平台运营总览')
    expect(call.title).toContain('已完成')

    // Click the action button rendered inside the notification VNode
    const btnVNode = call.message?.children?.find?.(
      (child) => child?.props?.['data-testid'] === 'agent-notify-open-btn',
    )
    expect(btnVNode).toBeTruthy()
    btnVNode.props.onClick()

    expect(mocks.notifyHandles[0].close).toHaveBeenCalledTimes(1)
    expect(mocks.router.push).toHaveBeenCalledWith({
      path: '/app/intelligent-assistant',
      query: { runId: '901' },
    })
    expect(tracker.consumePendingOpenRun('ADMIN_GOVERNANCE')).toMatchObject({
      runId: 901,
      detail,
    })
  })

  it('hides degraded wording for non-admin roles while honestly warning admin on DEGRADED and erroring on FAILED', async () => {
    const tracker = useGlobalAgentRunTracker()

    // 1. STUDENT DEGRADED -> type 'success', no '降级'
    mocks.store.token = 'tok-stu'
    mocks.store.user = { id: 20, username: 'stu20', roleCode: 'STUDENT' }
    mocks.route.path = '/app/wrong-book'
    mount(AgentRunNotificationHost)
    await flushPromises()

    mocks.aiAgentRun.mockResolvedValueOnce({
      id: 902,
      status: 'DEGRADED',
      title: '科目一驾考练习建议',
      summary: '[降级] 已为你整理科目一学习方案',
      result: { advice: '已为你整理科目一学习方案' },
    })
    await tracker.trackRun({
      runId: 902,
      agentType: 'STUDENT_DRIVING',
      roleCode: 'STUDENT',
      title: '科目一驾考练习建议',
      originPath: '/app/my-driving',
      identityKey: 'tok-stu:20:STUDENT',
    })
    await flushPromises()
    await nextTick()

    expect(mocks.elNotification).toHaveBeenCalledTimes(1)
    const stuCall = mocks.elNotification.mock.calls[0][0]
    expect(stuCall.type).toBe('success')
    expect(stuCall.title).not.toContain('降级')

    // 2. ADMIN DEGRADED -> type 'warning', mentions '已降级'
    mocks.store.token = 'tok-admin'
    mocks.store.user = { id: 1, username: 'admin', roleCode: 'ADMIN' }
    mocks.route.path = '/app/schools'
    await nextTick()
    mocks.aiAgentRun.mockResolvedValueOnce({
      id: 903,
      status: 'DEGRADED',
      title: '平台运营总览',
      summary: '模型超时已切换降级输出',
      result: { summary: '模型超时已切换降级输出' },
    })
    await tracker.trackRun({
      runId: 903,
      agentType: 'ADMIN_GOVERNANCE',
      roleCode: 'ADMIN',
      title: '平台运营总览',
      originPath: '/app/intelligent-assistant',
      identityKey: 'tok-admin:1:ADMIN',
    })
    await flushPromises()
    await nextTick()

    expect(mocks.elNotification).toHaveBeenCalledTimes(2)
    const adminDegCall = mocks.elNotification.mock.calls[1][0]
    expect(adminDegCall.type).toBe('warning')
    expect(adminDegCall.title).toContain('已降级')

    // 3. FAILED -> type 'error'
    mocks.aiAgentRun.mockResolvedValueOnce({
      id: 904,
      status: 'FAILED',
      title: '数据质量检查',
      errorMessage: '上游服务暂不可用',
    })
    await tracker.trackRun({
      runId: 904,
      agentType: 'ADMIN_GOVERNANCE',
      roleCode: 'ADMIN',
      title: '数据质量检查',
      originPath: '/app/intelligent-assistant',
      identityKey: 'tok-admin:1:ADMIN',
    })
    await flushPromises()
    await nextTick()

    expect(mocks.elNotification).toHaveBeenCalledTimes(3)
    expect(mocks.elNotification.mock.calls[2][0].type).toBe('error')
  })

  it('suppresses notification when user is already on originPath and closes open popups on logout', async () => {
    mocks.route.path = '/app/intelligent-assistant'
    mount(AgentRunNotificationHost)
    await flushPromises()

    const tracker = useGlobalAgentRunTracker()
    mocks.aiAgentRun.mockResolvedValueOnce({
      id: 905,
      status: 'SUCCEEDED',
      title: '平台运营总览',
      summary: '完成',
      result: { summary: '完成' },
    })
    await tracker.trackRun({
      runId: 905,
      agentType: 'ADMIN_GOVERNANCE',
      roleCode: 'ADMIN',
      title: '平台运营总览',
      originPath: '/app/intelligent-assistant',
      identityKey: 'tok-admin:1:ADMIN',
    })
    await flushPromises()
    await nextTick()

    expect(mocks.elNotification).not.toHaveBeenCalled()

    // Now move away, trigger a notification, then logout -> open popup must close immediately
    mocks.route.path = '/app/schools'
    await nextTick()
    mocks.aiAgentRun.mockResolvedValueOnce({
      id: 906,
      status: 'SUCCEEDED',
      title: '平台运营总览',
      summary: '完成',
      result: { summary: '完成' },
    })
    await tracker.trackRun({
      runId: 906,
      agentType: 'ADMIN_GOVERNANCE',
      roleCode: 'ADMIN',
      title: '平台运营总览',
      originPath: '/app/intelligent-assistant',
      identityKey: 'tok-admin:1:ADMIN',
    })
    await flushPromises()
    await nextTick()
    expect(mocks.notifyHandles).toHaveLength(1)

    mocks.store.token = ''
    mocks.store.user = null
    await nextTick()
    expect(mocks.notifyHandles[0].close).toHaveBeenCalledTimes(1)
  })
})

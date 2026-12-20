import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import * as api from '@/api/ai'
import { DETAIL_RUN_KEYS } from '@/features/agent/runDetailKeys'
import AgentRunHistory from './AgentRunHistory.vue'
import historySource from './AgentRunHistory.vue?raw'

const messageBox = vi.hoisted(() => ({ confirm: vi.fn() }))

vi.mock('@/api/ai', () => ({
  aiAgentRuns: vi.fn(),
  aiAgentRun: vi.fn(),
  deleteAgentRun: vi.fn(),
}))

vi.mock('element-plus', async (importOriginal) => {
  const actual = await importOriginal()
  return { ...actual, ElMessageBox: { ...actual.ElMessageBox, confirm: messageBox.confirm } }
})

const RUNNING_ROW = { id: 91, title: '科目一练习建议', status: 'SUCCEEDED', summary: '保持每日练习' }

describe('AgentRunHistory', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.aiAgentRuns.mockResolvedValue({ items: [], total: 0, page: 1, pageSize: 8 })
  })

  it('restores the graph keys through the single shared declaration', async () => {
    // 历史详情合并的字段集必须与会话结果投影的字段集是同一份声明（此前是两处手抄）。
    expect(DETAIL_RUN_KEYS).toEqual(['graphId', 'delivery', 'orchestration', 'trajectory'])
    expect(Object.isFrozen(DETAIL_RUN_KEYS)).toBe(true)

    api.aiAgentRuns.mockResolvedValue({ items: [RUNNING_ROW], total: 1, page: 1, pageSize: 8 })
    api.aiAgentRun.mockResolvedValue({
      id: 91,
      status: 'SUCCEEDED',
      result: { advice: '共享常量' },
      graphId: 'student_driving_graph',
      delivery: '交付物',
      orchestration: { graphId: 'student_driving_graph' },
      trajectory: [{ seq: 0, event: 'route' }],
    })

    const wrapper = mount(AgentRunHistory, { props: { agentType: 'STUDENT_DRIVING' } })
    await flushPromises()
    await wrapper.get('[data-run-id="91"]').trigger('click')
    await flushPromises()

    const payload = wrapper.emitted('select')[0][0]
    for (const key of DETAIL_RUN_KEYS) {
      expect(payload[key]).toBeDefined()
    }
    expect(wrapper.emitted('select-run')).toEqual([[91]])
  })

  it('loads student runs and emits the selected structured result', async () => {
    api.aiAgentRuns.mockResolvedValue({
      items: [RUNNING_ROW],
      total: 1,
      page: 1,
      pageSize: 8,
    })
    api.aiAgentRun.mockResolvedValue({
      id: 91,
      status: 'SUCCEEDED',
      result: { subject: 1, advice: '每天练习 30 题' },
      toolTrace: [{ tool: 'mock_exam_stats', status: 'SUCCEEDED' }],
    })

    const wrapper = mount(AgentRunHistory, { props: { agentType: 'STUDENT_DRIVING' } })
    await flushPromises()
    await wrapper.get('[data-run-id="91"]').trigger('click')
    await flushPromises()

    expect(api.aiAgentRuns).toHaveBeenCalledWith({ agentType: 'STUDENT_DRIVING', page: 1, pageSize: 8 })
    expect(api.aiAgentRun).toHaveBeenCalledWith(91)
    expect(wrapper.emitted('select')[0][0].advice).toContain('30 题')
  })

  it('shows a failed run without emitting a fabricated result and offers retry', async () => {
    api.aiAgentRuns.mockResolvedValue({
      items: [{ id: 92, title: '科目四练习建议', status: 'FAILED', summary: '生成失败' }],
      total: 1,
      page: 1,
      pageSize: 8,
    })
    api.aiAgentRun.mockResolvedValue({
      id: 92,
      status: 'FAILED',
      result: null,
      errorMessage: 'AI 服务暂时不可用',
    })

    const wrapper = mount(AgentRunHistory, { props: { agentType: 'STUDENT_DRIVING' } })
    await flushPromises()
    await wrapper.get('[data-run-id="92"]').trigger('click')
    await flushPromises()

    expect(wrapper.emitted('select')).toBeUndefined()
    expect(wrapper.emitted('select-failed')).toEqual([[{
      runId: 92,
      status: 'FAILED',
      errorMessage: 'AI 服务暂时不可用',
    }]])
    expect(wrapper.text()).toContain('AI 服务暂时不可用')
    await wrapper.get('[data-history-retry]').trigger('click')
    expect(wrapper.emitted('retry')).toHaveLength(1)
  })

  it('merges the detail-level graph fields into the selected result without mutating the source payload', async () => {
    api.aiAgentRuns.mockResolvedValue({ items: [RUNNING_ROW], total: 1, page: 1, pageSize: 8 })
    const storedResult = { subject: 1, advice: '每天练习 30 题' }
    api.aiAgentRun.mockResolvedValue({
      id: 91,
      status: 'SUCCEEDED',
      graphId: 'student_driving_graph',
      delivery: '## 交付物',
      orchestration: { graphId: 'student_driving_graph', finalAuthor: 'study_plan_author' },
      trajectory: [{ seq: 0, event: 'route' }],
      result: storedResult,
    })

    const wrapper = mount(AgentRunHistory, { props: { agentType: 'STUDENT_DRIVING' } })
    await flushPromises()
    await wrapper.get('[data-run-id="91"]').trigger('click')
    await flushPromises()

    const payload = wrapper.emitted('select')[0][0]
    expect(payload.advice).toContain('30 题')
    expect(payload.delivery).toBe('## 交付物')
    expect(payload.graphId).toBe('student_driving_graph')
    expect(payload.orchestration.finalAuthor).toBe('study_plan_author')
    expect(payload.trajectory).toHaveLength(1)
    // 详情载荷没有被就地改写：会话的状态引用是深只读的，就地写入会静默失效。
    expect(storedResult.delivery).toBeUndefined()
    expect(storedResult.trajectory).toBeUndefined()
  })

  it('clears the previous identity selection and its error text when the identity changes', async () => {
    api.aiAgentRuns.mockResolvedValue({
      items: [{ id: 93, title: '旧身份任务', status: 'FAILED', summary: '生成失败' }],
      total: 1,
      page: 1,
      pageSize: 8,
    })
    api.aiAgentRun.mockResolvedValue({
      id: 93,
      status: 'FAILED',
      result: null,
      errorMessage: '旧身份的执行失败',
    })

    const wrapper = mount(AgentRunHistory, {
      props: { agentType: 'STUDENT_DRIVING', identity: 'token-a:1:STUDENT' },
    })
    await flushPromises()
    await wrapper.get('[data-run-id="93"]').trigger('click')
    await flushPromises()

    // 选中态是纯前端状态：先确认它真的存在，否则下面"清掉"的断言是空的。
    expect(wrapper.text()).toContain('旧身份的执行失败')
    expect(wrapper.get('[data-run-id="93"]').classes()).toContain('selected')

    await wrapper.setProps({ identity: 'token-b:2:COACH' })
    await flushPromises()

    expect(wrapper.text()).not.toContain('旧身份的执行失败')
    expect(wrapper.get('[data-run-id="93"]').classes()).not.toContain('selected')
  })

  it('emits a compatible legacy payload for old rows without any graph field', async () => {
    api.aiAgentRuns.mockResolvedValue({ items: [RUNNING_ROW], total: 1, page: 1, pageSize: 8 })
    api.aiAgentRun.mockResolvedValue({
      id: 91,
      status: 'SUCCEEDED',
      result: { subject: 1, advice: '旧历史建议' },
    })

    const wrapper = mount(AgentRunHistory, { props: { agentType: 'STUDENT_DRIVING' } })
    await flushPromises()
    await wrapper.get('[data-run-id="91"]').trigger('click')
    await flushPromises()

    const payload = wrapper.emitted('select')[0][0]
    expect(payload.advice).toBe('旧历史建议')
    // 旧行不该被凭空造出图字段：兼容空态由展示组件负责。
    expect(payload.delivery).toBeUndefined()
    expect(payload.orchestration).toBeUndefined()
    expect(payload.trajectory).toBeUndefined()
    expect(payload.graphId).toBeUndefined()
  })

  // ------------------------------------------------------------------
  // Task 7（设计 §3-D6 / §5-W6）：历史删除。
  // ------------------------------------------------------------------

  it('asks before deleting, then deletes the row and refreshes the list', async () => {
    api.aiAgentRuns.mockResolvedValue({ items: [RUNNING_ROW], total: 1, page: 1, pageSize: 8 })
    api.deleteAgentRun.mockResolvedValue(undefined)
    messageBox.confirm.mockResolvedValue('confirm')

    const wrapper = mount(AgentRunHistory, { props: { agentType: 'STUDENT_DRIVING' } })
    await flushPromises()
    expect(api.aiAgentRuns).toHaveBeenCalledTimes(1)

    await wrapper.get('[data-testid="agent-run-delete"]').trigger('click')
    await flushPromises()

    // 二次确认必须真的问过，而且文案说明了不可恢复。
    expect(messageBox.confirm).toHaveBeenCalledTimes(1)
    expect(messageBox.confirm.mock.calls[0][0]).toContain('删除后无法恢复')
    expect(api.deleteAgentRun).toHaveBeenCalledWith(91)
    // 删完必须重新拉列表：被删的行不能继续挂在页面上。
    expect(api.aiAgentRuns).toHaveBeenCalledTimes(2)
  })

  it('never deletes when the confirmation is cancelled', async () => {
    api.aiAgentRuns.mockResolvedValue({ items: [RUNNING_ROW], total: 1, page: 1, pageSize: 8 })
    messageBox.confirm.mockRejectedValue('cancel')

    const wrapper = mount(AgentRunHistory, { props: { agentType: 'STUDENT_DRIVING' } })
    await flushPromises()
    await wrapper.get('[data-testid="agent-run-delete"]').trigger('click')
    await flushPromises()

    expect(api.deleteAgentRun).not.toHaveBeenCalled()
    expect(api.aiAgentRuns).toHaveBeenCalledTimes(1)
    // 用户自己取消不是失败，不该报错。
    expect(wrapper.find('[data-testid="agent-run-delete-error"]').exists()).toBe(false)
  })

  it('shows why the deletion was refused instead of failing silently', async () => {
    api.aiAgentRuns.mockResolvedValue({ items: [RUNNING_ROW], total: 1, page: 1, pageSize: 8 })
    api.deleteAgentRun.mockRejectedValue(new Error('本次分析仍在进行中，无法删除'))
    messageBox.confirm.mockResolvedValue('confirm')

    const wrapper = mount(AgentRunHistory, { props: { agentType: 'STUDENT_DRIVING' } })
    await flushPromises()
    await wrapper.get('[data-testid="agent-run-delete"]').trigger('click')
    await flushPromises()

    expect(wrapper.get('[data-testid="agent-run-delete-error"]').text())
      .toContain('本次分析仍在进行中，无法删除')
  })

  it('drops the displayed result when the deleted row is the selected one', async () => {
    api.aiAgentRuns.mockResolvedValue({ items: [RUNNING_ROW], total: 1, page: 1, pageSize: 8 })
    api.aiAgentRun.mockResolvedValue({
      id: 91,
      status: 'SUCCEEDED',
      result: { subject: 1, advice: '每天练习 30 题' },
    })
    api.deleteAgentRun.mockResolvedValue(undefined)
    messageBox.confirm.mockResolvedValue('confirm')

    const wrapper = mount(AgentRunHistory, { props: { agentType: 'STUDENT_DRIVING' } })
    await flushPromises()
    await wrapper.get('[data-run-id="91"]').trigger('click')
    await flushPromises()
    expect(wrapper.emitted('select')).toHaveLength(1)

    await wrapper.get('[data-testid="agent-run-delete"]').trigger('click')
    await flushPromises()

    // 删掉的正是展示中的那条：清掉选中态，并让调用方清空结果（两个调用方都把 falsy 载荷当"清空"）。
    expect(wrapper.get('[data-run-id="91"]').classes()).not.toContain('selected')
    expect(wrapper.emitted('select')).toHaveLength(2)
    expect(wrapper.emitted('select')[1][0]).toBeNull()
    expect(wrapper.emitted('select-run')).toEqual([[91], [null]])
  })

  it('keeps the displayed result when another row is deleted', async () => {
    api.aiAgentRuns.mockResolvedValue({
      items: [RUNNING_ROW, { id: 92, title: '另一条', status: 'SUCCEEDED', summary: '无关' }],
      total: 2,
      page: 1,
      pageSize: 8,
    })
    api.aiAgentRun.mockResolvedValue({
      id: 91,
      status: 'SUCCEEDED',
      result: { subject: 1, advice: '每天练习 30 题' },
    })
    api.deleteAgentRun.mockResolvedValue(undefined)
    messageBox.confirm.mockResolvedValue('confirm')

    const wrapper = mount(AgentRunHistory, { props: { agentType: 'STUDENT_DRIVING' } })
    await flushPromises()
    await wrapper.get('[data-run-id="91"]').trigger('click')
    await flushPromises()

    const deleteButtons = wrapper.findAll('[data-testid="agent-run-delete"]')
    expect(deleteButtons).toHaveLength(2)
    await deleteButtons[1].trigger('click')
    await flushPromises()

    expect(api.deleteAgentRun).toHaveBeenCalledWith(92)
    // 展示的还是 91 的结果：删别的行不该把它清掉。
    expect(wrapper.emitted('select')).toHaveLength(1)
    expect(wrapper.get('[data-run-id="91"]').classes()).toContain('selected')
  })

  it('ignores a second click while the confirmation is still open', async () => {
    api.aiAgentRuns.mockResolvedValue({ items: [RUNNING_ROW], total: 1, page: 1, pageSize: 8 })
    api.deleteAgentRun.mockResolvedValue(undefined)
    let resolveConfirm
    messageBox.confirm.mockImplementation(
      () => new Promise((resolve) => { resolveConfirm = resolve }),
    )

    const wrapper = mount(AgentRunHistory, { props: { agentType: 'STUDENT_DRIVING' } })
    await flushPromises()
    const button = wrapper.get('[data-testid="agent-run-delete"]')
    // 同一帧里的两次点击：确认框还开着。第二次绝不能再开一个确认框、更不能发第二条 DELETE
    // —— 第二次只会匹配 0 行，用户就会看到"不存在或无权访问"，而他刚刚自己才删成功过。
    button.trigger('click')
    button.trigger('click')
    await flushPromises()

    expect(messageBox.confirm).toHaveBeenCalledTimes(1)

    resolveConfirm('confirm')
    await flushPromises()

    expect(api.deleteAgentRun).toHaveBeenCalledTimes(1)
    expect(api.aiAgentRuns).toHaveBeenCalledTimes(2)
    expect(wrapper.find('[data-testid="agent-run-delete-error"]').exists()).toBe(false)
  })

  it('reconciles the page when deleting the last row of the last page', async () => {
    // 删除是**第一个会让列表变短的操作**：删掉最后一页的最后一条之后，服务端仍按旧页码返回空数组，
    // 页面就停在「暂无历史任务」而前面的页其实还有数据（page/total 此前从不互相校对）。
    // 分页默认值从 20 改成 8 之后，这份分页 fixture 必须按同一页长构造：组件是用**自己的**
    // pageSize 计算 lastPage 的，9 条 / 每页 8 条才是"第二页只有 1 条"的场景。
    const pageOne = Array.from({ length: 8 }, (_, index) => ({
      id: index + 1,
      title: `第${index + 1}条`,
      status: 'SUCCEEDED',
      summary: '',
    }))
    const lastRow = { id: 9, title: '最后一条', status: 'SUCCEEDED', summary: '' }
    let deleted = false
    api.aiAgentRuns.mockImplementation(({ page: requested }) => Promise.resolve(
      requested === 2
        ? { items: deleted ? [] : [lastRow], total: deleted ? 8 : 9, page: 2, pageSize: 8 }
        : { items: pageOne, total: deleted ? 8 : 9, page: 1, pageSize: 8 },
    ))
    api.deleteAgentRun.mockImplementation(() => {
      deleted = true
      return Promise.resolve(undefined)
    })
    messageBox.confirm.mockResolvedValue('confirm')

    const wrapper = mount(AgentRunHistory, { props: { agentType: 'STUDENT_DRIVING' } })
    await flushPromises()
    await wrapper.findComponent({ name: 'ElPagination' }).vm.$emit('current-change', 2)
    await flushPromises()
    expect(wrapper.get('[data-run-id="9"]')).toBeTruthy()

    await wrapper.get('[data-testid="agent-run-delete"]').trigger('click')
    await flushPromises()

    // 必须收敛回最后一页并重新拉取，而不是停在空列表上。
    expect(api.aiAgentRuns).toHaveBeenLastCalledWith({ agentType: 'STUDENT_DRIVING', page: 1, pageSize: 8 })
    expect(wrapper.text()).toContain('第1条')
    expect(wrapper.text()).not.toContain('暂无历史任务')
  })

  it('clears a stale delete error when the agent type changes', async () => {
    api.aiAgentRuns.mockResolvedValue({ items: [RUNNING_ROW], total: 1, page: 1, pageSize: 8 })
    api.deleteAgentRun.mockRejectedValue(new Error('本次分析仍在进行中，无法删除'))
    messageBox.confirm.mockResolvedValue('confirm')

    const wrapper = mount(AgentRunHistory, { props: { agentType: 'STUDENT_DRIVING' } })
    await flushPromises()
    await wrapper.get('[data-testid="agent-run-delete"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-testid="agent-run-delete-error"]').exists()).toBe(true)

    await wrapper.setProps({ agentType: 'COACH_TEACHING' })
    await flushPromises()

    // 上一个列表的错误不能挂到新列表上。
    expect(wrapper.find('[data-testid="agent-run-delete-error"]').exists()).toBe(false)
  })

  it('AC-ZD-03: labels DEGRADED as 已完成 (success) for non-admin histories while keeping 已降级 (warning) for ADMIN', async () => {
    api.aiAgentRuns.mockResolvedValue({
      items: [{ id: 101, title: '备考计划', status: 'DEGRADED', summary: '每日刷题计划' }],
      total: 1,
      page: 1,
      pageSize: 8,
    })

    for (const agentType of ['STUDENT_DRIVING', 'COACH_TEACHING', 'SCHOOL_OPERATION']) {
      const wrapper = mount(AgentRunHistory, { props: { agentType } })
      await flushPromises()
      const row = wrapper.get('[data-run-id="101"]')
      expect(row.classes()).toContain('run-item--success')
      expect(row.text()).toContain('已完成')
      expect(row.text()).not.toContain('基础报告')
      expect(row.text()).not.toContain('已降级')
    }

    const adminWrapper = mount(AgentRunHistory, { props: { agentType: 'ADMIN_GOVERNANCE' } })
    await flushPromises()
    const adminRow = adminWrapper.get('[data-run-id="101"]')
    expect(adminRow.classes()).toContain('run-item--warning')
    expect(adminRow.text()).toContain('已降级')
  })
})

// ------------------------------------------------------------------
// Task 5：历史区紧凑化与分页（用户 2026-09-20：20 条两列网格把视口占满，结果被挤到折叠线以下）。
// ------------------------------------------------------------------

describe('AgentRunHistory 版式与分页', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.aiAgentRuns.mockResolvedValue({ items: [], total: 0, page: 1, pageSize: 8 })
  })

  it('asks for eight rows per page so the list cannot fill the viewport', async () => {
    mount(AgentRunHistory, { props: { agentType: 'STUDENT_DRIVING' } })
    await flushPromises()

    expect(api.aiAgentRuns).toHaveBeenCalledWith({ agentType: 'STUDENT_DRIVING', page: 1, pageSize: 8 })
  })

  it('offers a page-size switch even when the history fits on one page', async () => {
    // R15：只有一页历史时也必须能改每页条数——"一页就被填满"正是要修的状态。
    api.aiAgentRuns.mockResolvedValue({ items: [RUNNING_ROW], total: 1, page: 1, pageSize: 8 })

    const wrapper = mount(AgentRunHistory, { props: { agentType: 'STUDENT_DRIVING' } })
    await flushPromises()

    expect(wrapper.find('[data-testid="agent-run-page-size"]').exists()).toBe(true)
  })

  it('shows a relative time instead of an absolute one for a recent run', async () => {
    api.aiAgentRuns.mockResolvedValue({
      items: [{
        id: 93,
        title: '科目一练习建议',
        status: 'SUCCEEDED',
        summary: '',
        completedAt: new Date(Date.now() - 5 * 60 * 1000).toISOString(),
      }],
      total: 1,
      page: 1,
      pageSize: 8,
    })

    const wrapper = mount(AgentRunHistory, { props: { agentType: 'STUDENT_DRIVING' } })
    await flushPromises()

    expect(wrapper.get('.run-time').text()).toContain('前')
  })

  it('never prints an unparseable timestamp as Invalid Date', async () => {
    // 相对时间的所有分支都建立在 Date 可解析之上：解析不了就必须留白，绝不能让
    // "Invalid Date" 出现在用户界面里（旧行/脏数据的 completedAt 不在契约内）。
    api.aiAgentRuns.mockResolvedValue({
      items: [{ id: 94, title: '时间戳坏了', status: 'SUCCEEDED', summary: '', completedAt: '不是时间' }],
      total: 1,
      page: 1,
      pageSize: 8,
    })

    const wrapper = mount(AgentRunHistory, { props: { agentType: 'STUDENT_DRIVING' } })
    await flushPromises()

    expect(wrapper.get('.run-time').text()).toBe('')
    expect(wrapper.text()).not.toContain('Invalid Date')
  })

  it('resets to the first page and clears the selected row when the page size changes', async () => {
    // 换页长之后旧页码可能已经越界（8 条/页的第 2 页在 16 条/页下不存在），
    // 选中的那一行也不属于新视图：两者都必须跟着重置。
    const firstPage = Array.from({ length: 8 }, (_, index) => ({
      id: index + 1,
      title: `第${index + 1}条`,
      status: 'SUCCEEDED',
      summary: '',
    }))
    const secondPage = [{ id: 9, title: '最后一条', status: 'SUCCEEDED', summary: '' }]
    api.aiAgentRuns.mockImplementation(({ page: requested, pageSize: size }) => Promise.resolve(
      size === 16
        ? { items: [...firstPage, ...secondPage], total: 9, page: 1, pageSize: 16 }
        : requested === 2
          ? { items: secondPage, total: 9, page: 2, pageSize: 8 }
          : { items: firstPage, total: 9, page: 1, pageSize: 8 },
    ))
    api.aiAgentRun.mockResolvedValue({ id: 9, status: 'SUCCEEDED', result: { subject: 1, advice: '历史建议' } })

    const wrapper = mount(AgentRunHistory, { props: { agentType: 'STUDENT_DRIVING' } })
    await flushPromises()
    await wrapper.findComponent({ name: 'ElPagination' }).vm.$emit('current-change', 2)
    await flushPromises()
    await wrapper.get('[data-run-id="9"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-run-id="9"]').classes()).toContain('selected')

    // el-select 的真实顺序是先 update:modelValue 再 change（Element Plus useSelect 的 emitChange）。
    const select = wrapper.findComponent({ name: 'ElSelect' })
    select.vm.$emit('update:modelValue', 16)
    select.vm.$emit('change', 16)
    await flushPromises()

    expect(api.aiAgentRuns).toHaveBeenLastCalledWith({ agentType: 'STUDENT_DRIVING', page: 1, pageSize: 16 })
    expect(wrapper.get('[data-run-id="9"]').classes()).not.toContain('selected')
  })

  it('clears the stale failure banner when the page size changes', async () => {
    // 换页长之后没有任何行是"选中的"，那份失败横幅（含它的重试按钮）属于上一份视图，
    // 不能继续挂在页面上：它描述的是一条用户已经不再选中、甚至可能不在当前列表里的运行。
    api.aiAgentRuns.mockResolvedValue({
      items: [{ id: 95, title: '失败任务', status: 'FAILED', summary: '生成失败' }],
      total: 1,
      page: 1,
      pageSize: 8,
    })
    api.aiAgentRun.mockResolvedValue({ id: 95, status: 'FAILED', result: null, errorMessage: 'AI 服务暂时不可用' })

    const wrapper = mount(AgentRunHistory, { props: { agentType: 'STUDENT_DRIVING' } })
    await flushPromises()
    await wrapper.get('[data-run-id="95"]').trigger('click')
    await flushPromises()
    expect(wrapper.text()).toContain('AI 服务暂时不可用')

    const select = wrapper.findComponent({ name: 'ElSelect' })
    select.vm.$emit('update:modelValue', 16)
    select.vm.$emit('change', 16)
    await flushPromises()

    expect(wrapper.text()).not.toContain('AI 服务暂时不可用')
  })

  it('keeps hover and selection from repainting the status colour bar', () => {
    // jsdom 不计算 CSS，所以这条钉的是源级契约（与宿主里的侧栏单列契约同一手法）：
    // 1) 四条状态色条都在；2) hover / 选中态绝不碰 border-left-color —— border-color 简写会把
    // 左侧色条一起涂掉，而选中态的蓝与 RUNNING 的蓝完全一样，用户就再也分不出状态；
    // 3) 选中态必须另有一个通道（内色带 / 描边），不能只靠"把边框涂蓝"。
    for (const status of ['success', 'warning', 'danger', 'info']) {
      expect(historySource).toMatch(new RegExp(`\\.run-item--${status}\\s*\\{\\s*border-left-color:`))
    }
    expect(historySource).not.toMatch(/\.run-item:hover\s*\{[^}]*border-color:/)
    expect(historySource).not.toMatch(/\.run-item\.selected\s*\{[^}]*border-color:/)
    expect(historySource).toMatch(/\.run-item\.selected\s*\{[^}]*(box-shadow|outline):/)
  })

  it('AC-UI-06: supports compact single-column mode and wraps narrow pagination without left overflow', async () => {
    api.aiAgentRuns.mockResolvedValue({
      items: [RUNNING_ROW],
      total: 61,
      page: 1,
      pageSize: 8,
    })

    const wrapper = mount(AgentRunHistory, {
      props: { agentType: 'ADMIN_GOVERNANCE', compact: true },
    })
    await flushPromises()

    expect(wrapper.get('.run-history').classes()).toContain('run-history--compact')
    expect(historySource).toMatch(/\.run-history\s*\{[^}]*min-width:\s*0;[^}]*overflow:\s*hidden;/)
    expect(historySource).toMatch(/\.run-history--compact\s+\.run-list\s*\{[^}]*grid-template-columns:\s*minmax\(0,\s*1fr\);/)
    expect(historySource).toMatch(/\.history-pagination\s*\{[^}]*flex-wrap:\s*wrap;/)
    expect(historySource).toContain(':pager-count="5"')
    expect(historySource).toMatch(/--el-pagination-button-width-small:\s*24px;/)
    expect(historySource).toMatch(/\.el-pager\)\s*\{[^}]*flex-wrap:\s*wrap;/)
  })

  it('highlights activeRunId passed from host and clears display when deleting that active run in a fresh drawer mount', async () => {
    api.aiAgentRuns
      .mockResolvedValueOnce({ items: [RUNNING_ROW], total: 1, page: 1, pageSize: 8 })
      .mockResolvedValueOnce({ items: [], total: 0, page: 1, pageSize: 8 })
    api.deleteAgentRun.mockResolvedValueOnce(null)
    messageBox.confirm.mockResolvedValueOnce('confirm')

    const wrapper = mount(AgentRunHistory, {
      props: { agentType: 'ADMIN_GOVERNANCE', compact: true, activeRunId: 91 },
    })
    await flushPromises()

    expect(wrapper.get('[data-run-id="91"]').classes()).toContain('selected')

    await wrapper.get('[data-testid="agent-run-delete"]').trigger('click')
    await flushPromises()

    expect(api.deleteAgentRun).toHaveBeenCalledWith(91)
    expect(wrapper.emitted('select-run')).toEqual([[null]])
    expect(wrapper.emitted('select')).toEqual([[null]])
  })
})

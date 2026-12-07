import { mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { describe, expect, it } from 'vitest'

import AgentTrajectoryTimeline from './AgentTrajectoryTimeline.vue'

/**
 * 一条脱敏轨迹事件（形状与后端 {@code AgentTrajectoryEvent} 的 JSON 投影一致：
 * seq/event/turn/llmCallIndex/agent/model/decision/outputKey/durationMs/token 计数/
 * usageSource/degraded/summary/toolCalls）。注意事件里**没有**顶层 {@code tool} 字段，
 * 工具名按后端 {@code TrajectoryReplayService.toolName} 的规则取自 {@code toolCalls[0].name}。
 */
function event(overrides = {}) {
  return {
    seq: 0,
    event: 'route',
    runId: 91,
    graphId: 'student_driving_graph',
    role: 'STUDENT',
    agent: 'supervisor',
    model: null,
    turn: 1,
    llmCallIndex: 0,
    systemPromptHash: '',
    decision: 'fact_expert',
    inputChars: 12,
    inputHash: 'a'.repeat(64),
    outputChars: 0,
    outputHash: '',
    promptTokens: 120,
    completionTokens: 8,
    totalTokens: 128,
    usageSource: 'provider',
    outputKey: '',
    durationMs: 12,
    summary: 'route -> fact_expert',
    toolCalls: [],
    degraded: false,
    ...overrides,
  }
}

function mountTimeline(trajectory) {
  return mount(AgentTrajectoryTimeline, { props: { trajectory } })
}

function fieldText(wrapper, index, field) {
  return wrapper.findAll('[data-seq]')[index].get(`[data-field="${field}"]`).text()
}

describe('AgentTrajectoryTimeline 折叠契约', () => {
  it('is collapsed by default and only opened after a click on the summary', async () => {
    const wrapper = mountTimeline([event()])
    const details = wrapper.get('details')

    expect(details.attributes('open')).toBeUndefined()
    expect(details.element.open).toBe(false)
    expect(wrapper.get('summary').text()).toContain('图轨迹')

    await wrapper.get('summary').trigger('click')

    expect(wrapper.get('details').attributes('open')).toBeDefined()
    expect(wrapper.get('details').element.open).toBe(true)

    await wrapper.get('summary').trigger('click')

    expect(wrapper.get('details').attributes('open')).toBeUndefined()
    expect(wrapper.get('details').element.open).toBe(false)
  })

  it('still renders the steps in the DOM while collapsed so the page can assert on them', () => {
    const wrapper = mountTimeline([event(), event({ seq: 1 })])

    expect(wrapper.findAll('[data-seq]')).toHaveLength(2)
  })

  /**
   * `open` 有两个写入者：Vue 的响应式 patch 与 `<summary>` 的原生默认激活行为。真实浏览器里默认动作
   * 在 Vue patch 之后执行，会把刚打开的面板翻回去（面板"永远打不开"）。唯一的结构性对策是阻止点击的
   * 默认动作；jsdom 不实现该默认动作，所以这里断言"默认动作已被阻止"这个可观察前提，
   * 真实引擎里的完整时序由 e2e/agent-trajectory-timeline.spec.js 守护。
   */
  it('prevents the click default action so the native summary activation cannot run', async () => {
    const wrapper = mountTimeline([event()])
    const click = new Event('click', { bubbles: true, cancelable: true })

    wrapper.get('summary').element.dispatchEvent(click)
    await nextTick()

    expect(click.defaultPrevented).toBe(true)
    expect(wrapper.get('details').element.open).toBe(true)
  })

  it('stays open when the browser runs the native activation after the reactive patch', async () => {
    // 显式模拟真实浏览器的时序：① 派发过程中 Vue 的 patch 先写入 open；② 浏览器随后执行默认动作，
    // 且只有未被 preventDefault 时才允许它翻转 open。旧实现（没有 .prevent）会在这里被翻成收起。
    const wrapper = mountTimeline([event()])
    const details = wrapper.get('details')
    const click = new Event('click', { bubbles: true, cancelable: true })

    wrapper.get('summary').element.dispatchEvent(click)
    await nextTick()
    if (!click.defaultPrevented) details.element.open = !details.element.open

    expect(details.element.open).toBe(true)
  })
})

describe('AgentTrajectoryTimeline 排序与事件类型', () => {
  it('sorts by seq without mutating the incoming array', () => {
    const source = [
      event({ seq: 2, agent: 'final_author' }),
      event({ seq: 0, agent: 'supervisor' }),
      event({ seq: 1, agent: 'fact_expert' }),
    ]
    const wrapper = mountTimeline(source)

    expect(wrapper.findAll('[data-seq]').map((step) => step.attributes('data-seq')))
      .toEqual(['0', '1', '2'])
    // U5：内部节点名映射为中文，不直出 supervisor / fact_expert / final_author
    expect(wrapper.findAll('[data-field="agent"]').map((cell) => cell.text()))
      .toEqual(['主调度器', '事实核查专家', '终稿生成节点'])
    expect(source.map((item) => item.seq)).toEqual([2, 0, 1])
  })

  it('keeps the incoming order for duplicate seq values instead of dropping events', () => {
    const wrapper = mountTimeline([
      event({ seq: 3, summary: '第一条' }),
      event({ seq: 3, summary: '第二条' }),
    ])

    expect(wrapper.findAll('[data-seq]')).toHaveLength(2)
    expect(wrapper.findAll('[data-field="summary"]').map((cell) => cell.text()))
      .toEqual(['第一条', '第二条'])
  })

  it('labels route, model, tool, guardrail and finalize', () => {
    const wrapper = mountTimeline([
      event({ seq: 0, event: 'route' }),
      event({ seq: 1, event: 'model', agent: 'fact_expert', llmCallIndex: 1 }),
      event({ seq: 2, event: 'tool', agent: 'tool_node', toolCalls: [{ name: 'mock_exam_stats', argsHash: 'h', ok: true, resultChars: 20 }] }),
      event({ seq: 3, event: 'guardrail', decision: 'unsafe_output' }),
      event({ seq: 4, event: 'finalize', outputKey: 'final_output', degraded: true }),
    ])

    expect(wrapper.findAll('[data-event]').map((step) => step.attributes('data-event')))
      .toEqual(['route', 'model', 'tool', 'guardrail', 'finalize'])
    const labels = wrapper.findAll('[data-field="event"]').map((cell) => cell.text())
    expect(labels).toEqual(['路由', '模型', '工具', '护栏', '终稿'])
  })

  it('renders a gated run with two finalize events without collapsing them', () => {
    const wrapper = mountTimeline([
      event({ seq: 5, event: 'finalize', outputKey: 'final_output' }),
      event({ seq: 6, event: 'finalize', outputKey: 'compat_output', degraded: true }),
    ])

    expect(wrapper.findAll('[data-event="finalize"]')).toHaveLength(2)
    expect(wrapper.findAll('[data-field="degraded"]').map((cell) => cell.text()))
      .toEqual(['未降级', '已降级'])
  })
})

describe('AgentTrajectoryTimeline 脱敏元数据', () => {
  it('shows turn, agent, decision, tool, outputKey, duration, tokens and degraded per event', () => {
    const wrapper = mountTimeline([event({
      seq: 7,
      event: 'tool',
      turn: 2,
      llmCallIndex: 3,
      agent: 'tool_node',
      model: 'qwen-plus',
      decision: '',
      outputKey: '',
      durationMs: 34,
      promptTokens: 0,
      completionTokens: 0,
      totalTokens: 0,
      usageSource: '',
      toolCalls: [{ name: 'mock_exam_stats', argsHash: 'b'.repeat(64), ok: true, resultChars: 40 }],
      degraded: false,
    })])

    expect(fieldText(wrapper, 0, 'seq')).toBe('7')
    expect(fieldText(wrapper, 0, 'turn')).toBe('2')
    expect(fieldText(wrapper, 0, 'llmCallIndex')).toBe('3')
    expect(fieldText(wrapper, 0, 'agent')).toBe('工具执行节点')
    expect(fieldText(wrapper, 0, 'model')).toBe('qwen-plus')
    expect(fieldText(wrapper, 0, 'decision')).toBe('-')
    expect(fieldText(wrapper, 0, 'tool')).toBe('模拟考试统计')
    expect(fieldText(wrapper, 0, 'outputKey')).toBe('-')
    expect(fieldText(wrapper, 0, 'duration')).toBe('34ms')
    expect(fieldText(wrapper, 0, 'tokens')).toBe('0/0')
    expect(fieldText(wrapper, 0, 'totalTokens')).toBe('0')
    expect(fieldText(wrapper, 0, 'usageSource')).toBe('-')
    expect(fieldText(wrapper, 0, 'degraded')).toBe('未降级')
  })

  it('reads the tool name from toolCalls[0], never inventing one', () => {
    const fromToolCalls = mountTimeline([event({
      event: 'tool',
      toolCalls: [{ name: 'student_progress', argsHash: 'h', ok: false, resultChars: 0 }],
    })])
    const fromAgent = mountTimeline([event({ event: 'tool', agent: 'tool_node', toolCalls: [] })])
    const explicit = mountTimeline([event({
      event: 'tool',
      tool: 'KNOWLEDGE_SEARCH',
      agent: 'tool_node',
      toolCalls: [{ name: 'mock_exam_stats', argsHash: 'h', ok: true, resultChars: 1 }],
    })])

    expect(fieldText(fromToolCalls, 0, 'tool')).toBe('学员进度查询')
    expect(fieldText(fromAgent, 0, 'tool')).toBe('工具执行节点')
    expect(fieldText(explicit, 0, 'tool')).toBe('题库知识检索')
  })

  it('shows prompt/completion tokens with their usage source', () => {
    const wrapper = mountTimeline([event({ promptTokens: 120, completionTokens: 8, totalTokens: 128, usageSource: 'estimate' })])

    expect(fieldText(wrapper, 0, 'tokens')).toBe('120/8')
    expect(fieldText(wrapper, 0, 'totalTokens')).toBe('128')
    expect(fieldText(wrapper, 0, 'usageSource')).toBe('本地估算')
  })

  it('U5: maps internal supervisor, expert, tool, and decision identifiers to Chinese without leaking raw keys', () => {
    const wrapper = mountTimeline([
      event({
        seq: 0,
        event: 'route',
        agent: 'student_supervisor',
        decision: 'wrongbook_expert',
        usageSource: 'provider',
        summary: '路由到错题本专家',
      }),
      event({
        seq: 1,
        event: 'tool',
        agent: 'wrongbook_expert',
        decision: 'FINISH',
        outputKey: 'wrongbook_digest',
        toolCalls: [{ name: 'WRONG_BOOK', argsHash: 'h', ok: true, resultChars: 30 }],
        summary: '完成错题本统计',
      }),
    ])

    expect(fieldText(wrapper, 0, 'agent')).toBe('学员学习调度器')
    expect(fieldText(wrapper, 0, 'decision')).toBe('错题本分析专家')
    expect(fieldText(wrapper, 0, 'usageSource')).toBe('模型返回')
    expect(fieldText(wrapper, 1, 'agent')).toBe('错题本分析专家')
    expect(fieldText(wrapper, 1, 'decision')).toBe('完成调度')
    expect(fieldText(wrapper, 1, 'tool')).toBe('错题本统计')
    expect(fieldText(wrapper, 1, 'outputKey')).toBe('错题本摘要')
    expect(wrapper.text()).not.toContain('student_supervisor')
    expect(wrapper.text()).not.toContain('wrongbook_expert')
    expect(wrapper.text()).not.toContain('WRONG_BOOK')
    expect(wrapper.text()).not.toContain('FINISH')
  })

  it('renders absent numbers as the empty marker instead of fabricating zero', () => {
    const wrapper = mountTimeline([event({
      event: 'model',
      turn: undefined,
      llmCallIndex: undefined,
      durationMs: undefined,
      promptTokens: undefined,
      completionTokens: undefined,
      totalTokens: undefined,
      degraded: undefined,
    })])

    expect(fieldText(wrapper, 0, 'turn')).toBe('-')
    expect(fieldText(wrapper, 0, 'llmCallIndex')).toBe('-')
    expect(fieldText(wrapper, 0, 'duration')).toBe('-')
    expect(fieldText(wrapper, 0, 'tokens')).toBe('-/-')
    expect(fieldText(wrapper, 0, 'totalTokens')).toBe('-')
    expect(fieldText(wrapper, 0, 'degraded')).toBe('-')
  })

  it('renders a non-numeric number and a half-missing token pair honestly', () => {
    const wrapper = mountTimeline([event({ durationMs: '不是数字', promptTokens: 120, completionTokens: undefined })])

    expect(fieldText(wrapper, 0, 'duration')).toBe('-')
    expect(fieldText(wrapper, 0, 'tokens')).toBe('120/-')
  })

  it('still shows a real zero and a real false as data', () => {
    const wrapper = mountTimeline([event({
      turn: 0,
      llmCallIndex: 0,
      durationMs: 0,
      promptTokens: 0,
      completionTokens: 0,
      totalTokens: 0,
      degraded: false,
    })])

    expect(fieldText(wrapper, 0, 'turn')).toBe('0')
    expect(fieldText(wrapper, 0, 'llmCallIndex')).toBe('0')
    expect(fieldText(wrapper, 0, 'duration')).toBe('0ms')
    expect(fieldText(wrapper, 0, 'tokens')).toBe('0/0')
    expect(fieldText(wrapper, 0, 'totalTokens')).toBe('0')
    expect(fieldText(wrapper, 0, 'degraded')).toBe('未降级')
  })
})

describe('AgentTrajectoryTimeline 摘要与 hash 只作为文本', () => {
  it('renders a hostile summary as escaped code text, never as markup', () => {
    const wrapper = mountTimeline([event({ summary: '<img src=x onerror=alert(1)>' })])

    expect(wrapper.find('img').exists()).toBe(false)
    expect(wrapper.html()).not.toContain('<img')
    const cell = wrapper.get('[data-field="summary"]')
    expect(cell.find('code').exists()).toBe(true)
    expect(cell.text()).toContain('<img src=x onerror=alert(1)>')
  })

  it('renders input, output and system prompt hashes as code text', () => {
    const wrapper = mountTimeline([event({
      inputHash: 'c'.repeat(64),
      outputHash: 'd'.repeat(64),
      systemPromptHash: 'e'.repeat(64),
    })])

    expect(wrapper.get('[data-field="inputHash"] code').text()).toBe('c'.repeat(64))
    expect(wrapper.get('[data-field="outputHash"] code').text()).toBe('d'.repeat(64))
    expect(wrapper.get('[data-field="systemPromptHash"] code').text()).toBe('e'.repeat(64))
  })

  it('renders absent hashes and summaries as the shared empty marker', () => {
    const wrapper = mountTimeline([event({ summary: '', inputHash: '', outputHash: '', systemPromptHash: '' })])

    expect(fieldText(wrapper, 0, 'summary')).toBe('-')
    expect(fieldText(wrapper, 0, 'inputHash')).toBe('-')
  })

  it('does not build a tag out of a hostile agent or outputKey value', () => {
    const wrapper = mountTimeline([event({
      agent: '<iframe src="https://evil.example"></iframe>',
      outputKey: 'x"><script>alert(1)</script>',
      decision: 'javascript:alert(1)',
    })])

    expect(wrapper.find('iframe').exists()).toBe(false)
    expect(wrapper.find('script').exists()).toBe(false)
    expect(wrapper.html()).not.toMatch(/<iframe|<script|onerror/i)
  })
})

describe('AgentTrajectoryTimeline 空态兼容', () => {
  it.each([
    ['empty array', []],
    ['absent field', undefined],
    ['null field', null],
    ['non-array payload', {}],
  ])('shows the compatible empty state for %s', (_label, trajectory) => {
    const wrapper = mountTimeline(trajectory)

    expect(wrapper.get('[data-testid="agent-trajectory-empty"]').text()).toBe('该历史任务暂无图轨迹')
    expect(wrapper.find('details').exists()).toBe(false)
  })

  it('ignores non-object entries instead of crashing', () => {
    const wrapper = mountTimeline([null, 'nope', 42, event({ seq: 1 })])

    expect(wrapper.findAll('[data-seq]')).toHaveLength(1)
    expect(fieldText(wrapper, 0, 'seq')).toBe('1')
  })
})

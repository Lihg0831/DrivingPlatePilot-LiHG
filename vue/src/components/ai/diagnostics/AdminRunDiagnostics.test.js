import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const mocks = vi.hoisted(() => ({
  adminAgentRunObservability: vi.fn(),
}))

vi.mock('@/api/ai', () => ({
  adminAgentRunObservability: (...args) => mocks.adminAgentRunObservability(...args),
}))

import {
  formatAgentNode,
  formatSpanStatus,
  formatSpanType,
  formatUsageSource,
} from '@/utils/labelMaps'
import AdminRunDiagnostics from './AdminRunDiagnostics.vue'
import adminRunDiagnosticsSource from './AdminRunDiagnostics.vue?raw'
import { redactDiagnosticText } from './diagnosticsUtils'
import SpanWaterfallChart from './SpanWaterfallChart.vue'
import spanWaterfallSource from './SpanWaterfallChart.vue?raw'
import TokenBreakdownBar from './TokenBreakdownBar.vue'
import tokenBreakdownSource from './TokenBreakdownBar.vue?raw'
import SimplifiedFlowGraph from './SimplifiedFlowGraph.vue'
import simplifiedFlowGraphSource from './SimplifiedFlowGraph.vue?raw'

const FULL_OBSERVABILITY = {
  runId: 301,
  roleCode: 'ADMIN',
  agentType: 'ADMIN_GOVERNANCE',
  graphId: 'admin_governance_graph',
  status: 'DEGRADED',
  degraded: true,
  degradedReasonCode: 'MAX_ROUNDS',
  degradedReasonLabel: '轮次上限',
  model: {
    modelName: 'qwen-plus-latest',
    configSource: 'ROLE',
    scopeCode: 'ADMIN',
    globalRevision: 3,
    roleRevision: 7,
  },
  metrics: {
    queuedAt: '2026-12-08 10:00:00',
    startedAt: '2026-12-08 10:00:01',
    completedAt: '2026-12-08 10:00:11',
    queueWaitMs: 850,
    firstFeedbackMs: 1200,
    durationMs: 10000,
    llmCalls: 6,
    toolCalls: 3,
    inputTokens: 1800,
    outputTokens: 600,
    cachedTokens: 400,
    usageSource: 'MIXED',
  },
  spans: [
    {
      seq: 0,
      spanId: 'sp-1',
      parentSpanId: '',
      spanType: 'QUEUE',
      event: 'span',
      agent: 'async_queue',
      status: 'STARTED',
      startedAtMs: 0,
      durationMs: 0,
      summary: '已入队等待执行',
    },
    {
      seq: 1,
      spanId: 'sp-1',
      parentSpanId: '',
      spanType: 'QUEUE',
      event: 'span',
      agent: 'async_queue',
      status: 'SUCCEEDED',
      startedAtMs: 0,
      durationMs: 850,
      summary: '排队完成',
    },
    {
      seq: 2,
      spanId: 'sp-2',
      parentSpanId: '',
      spanType: 'ROUTE',
      event: 'span',
      agent: 'admin_supervisor',
      status: 'SUCCEEDED',
      startedAtMs: 850,
      durationMs: 1150,
      turn: 1,
      llmCallIndex: 1,
      promptTokens: 300,
      completionTokens: 80,
      usageSource: 'provider',
      summary: '调度至平台运营总览专家',
    },
    {
      seq: 3,
      spanId: 'sp-3',
      parentSpanId: '',
      spanType: 'EXPERT',
      event: 'span',
      agent: 'platform_pulse_expert',
      status: 'SUCCEEDED',
      startedAtMs: 2000,
      durationMs: 3600,
      turn: 2,
      llmCallIndex: 2,
      promptTokens: 700,
      completionTokens: 220,
      usageSource: 'provider',
      summary: '完成聚合数据核对',
    },
    {
      seq: 4,
      spanId: 'sp-4',
      parentSpanId: 'sp-3',
      spanType: 'TOOL',
      event: 'span',
      agent: 'platform_pulse_expert',
      toolName: 'ADMIN_FACTS',
      status: 'FAILED',
      startedAtMs: 2400,
      durationMs: 900,
      errorCategory: 'TOOL_ERROR',
      summary: '工具查询超时后降级 sk-secret1234567890abcdef',
    },
    {
      seq: 5,
      spanId: 'sp-5',
      parentSpanId: '',
      spanType: 'FINAL_AUTHOR',
      event: 'span',
      agent: 'governance_author',
      status: 'SUCCEEDED',
      startedAtMs: 5600,
      durationMs: 3200,
      turn: 3,
      llmCallIndex: 3,
      promptTokens: 800,
      completionTokens: 300,
      usageSource: 'estimate',
      summary: '终稿生成完成',
    },
    {
      seq: 6,
      spanId: 'sp-6',
      parentSpanId: '',
      spanType: 'VERIFY',
      event: 'span',
      agent: 'narrative_verifier',
      status: 'SKIPPED',
      startedAtMs: 8800,
      durationMs: 200,
      summary: '降级路径跳过核验',
    },
  ],
  errorType: '',
  errorMessage: '',
}

describe('labelMaps observability dictionaries (FR-03-08)', () => {
  it('maps span types, span statuses, and MIXED usageSource to Chinese', () => {
    expect(formatSpanType('QUEUE')).toBe('异步排队')
    expect(formatSpanType('ROUTE')).toBe('调度路由')
    expect(formatSpanType('EXPERT')).toBe('专家分析')
    expect(formatSpanType('TOOL')).toBe('工具调用')
    expect(formatSpanType('FINAL_AUTHOR')).toBe('终稿撰写')
    expect(formatSpanType('FORMAT')).toBe('兼容格式化')
    expect(formatSpanType('VERIFY')).toBe('事实核验')
    expect(formatSpanType('PERSIST')).toBe('结果落库')
    expect(formatSpanType(null)).toBe('未知')

    expect(formatSpanStatus('STARTED')).toBe('已开始')
    expect(formatSpanStatus('SUCCEEDED')).toBe('成功')
    expect(formatSpanStatus('FAILED')).toBe('失败')
    expect(formatSpanStatus('SKIPPED')).toBe('已跳过')
    expect(formatSpanStatus(undefined)).toBe('未知')

    expect(formatUsageSource('PROVIDER', '未知')).toBe('模型返回')
    expect(formatUsageSource('ESTIMATE', '未知')).toBe('本地估算')
    expect(formatUsageSource('MIXED', '未知')).toBe('混合口径')
    expect(formatUsageSource(null)).toBe('-')
    expect(formatUsageSource(null, '未知')).toBe('未知')

    expect(formatAgentNode('async_queue')).toBe('异步排队')
    expect(formatAgentNode('run_store')).toBe('结果持久化')
  })
})

describe('Admin pure SVG/CSS diagnostics components (FR-03-08, AC-03-10)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('imports zero external charting libraries in diagnostics components', () => {
    for (const source of [
      adminRunDiagnosticsSource,
      spanWaterfallSource,
      tokenBreakdownSource,
      simplifiedFlowGraphSource,
    ]) {
      expect(source).not.toMatch(/from\s+['"]echarts['"]/)
      expect(source).not.toMatch(/from\s+['"]chart\.js['"]/)
      expect(source).not.toMatch(/from\s+['"]d3['"]/)
    }
  })

  it('renders Model & Degradation card, SpanWaterfallChart, TokenBreakdownBar, and SimplifiedFlowGraph with pure SVG/CSS', async () => {
    mocks.adminAgentRunObservability.mockResolvedValue(FULL_OBSERVABILITY)

    const wrapper = mount(AdminRunDiagnostics, {
      props: { runId: 301 },
    })
    await flushPromises()

    expect(mocks.adminAgentRunObservability).toHaveBeenCalledWith(301)

    const modelCard = wrapper.get('[data-testid="diagnostics-model-card"]')
    expect(modelCard.text()).toContain('qwen-plus-latest')
    expect(modelCard.text()).toContain('角色覆盖')
    expect(modelCard.text()).toContain('轮次上限')
    expect(modelCard.text()).toContain('850 ms')
    expect(modelCard.text()).toContain('1200 ms')

    const waterfall = wrapper.get('[data-testid="span-waterfall-chart"]')
    expect(waterfall.findAll('[data-testid="waterfall-row"]').length).toBeGreaterThanOrEqual(5)
    expect(waterfall.text()).toContain('异步排队')
    expect(waterfall.text()).toContain('调度路由')
    expect(waterfall.text()).toContain('终稿撰写')
    expect(waterfall.text()).toContain('3600 ms')

    const tokenBar = wrapper.get('[data-testid="token-breakdown-bar"]')
    expect(tokenBar.find('svg').exists()).toBe(true)
    expect(tokenBar.text()).toContain('1800')
    expect(tokenBar.text()).toContain('600')
    expect(tokenBar.text()).toContain('400')
    expect(tokenBar.text()).toContain('混合口径')
    expect(tokenBar.text()).toContain('6')
    expect(tokenBar.text()).toContain('3')

    const flowGraph = wrapper.get('[data-testid="simplified-flow-graph"]')
    expect(flowGraph.find('svg').exists()).toBe(true)
    const nodes = flowGraph.findAll('[data-testid="flow-node"]')
    expect(nodes.length).toBeGreaterThanOrEqual(4)
    // 默认收起明细，不直接展开节点摘要
    expect(flowGraph.find('[data-testid="flow-node-detail"]').exists()).toBe(false)

    // 点击失败节点，展开脱敏详情且密钥被脱敏
    const failedNode = nodes.find((node) => node.attributes('data-status') === 'FAILED')
    expect(failedNode).toBeTruthy()
    await failedNode.trigger('click')

    const detail = flowGraph.get('[data-testid="flow-node-detail"]')
    expect(detail.text()).toContain('工具调用')
    expect(detail.text()).toContain('900 ms')
    expect(detail.text()).not.toContain('sk-secret1234567890abcdef')
    expect(wrapper.text()).not.toContain('sk-secret1234567890abcdef')
  })

  it('displays "未知" for historical NULL metrics and never fabricates 0', async () => {
    mocks.adminAgentRunObservability.mockResolvedValue({
      runId: 12,
      roleCode: 'ADMIN',
      agentType: 'ADMIN_GOVERNANCE',
      graphId: 'admin_governance_graph',
      status: 'SUCCEEDED',
      degraded: false,
      model: {
        modelName: null,
        configSource: null,
        globalRevision: null,
        roleRevision: null,
      },
      metrics: {
        queueWaitMs: null,
        firstFeedbackMs: null,
        durationMs: null,
        llmCalls: null,
        toolCalls: null,
        inputTokens: null,
        outputTokens: null,
        cachedTokens: null,
        usageSource: null,
      },
      spans: [],
    })

    const wrapper = mount(AdminRunDiagnostics, {
      props: {
        runId: 12,
        fallbackOrchestration: {
          graphId: 'admin_governance_graph',
          finalAuthor: 'governance_author',
          turns: 2,
        },
        fallbackTrajectory: [{ seq: 0, event: 'route', agent: 'admin_supervisor', durationMs: 420 }],
      },
    })
    await flushPromises()

    const modelCard = wrapper.get('[data-testid="diagnostics-model-card"]')
    expect(modelCard.text()).toContain('未知')

    const tokenBar = wrapper.get('[data-testid="token-breakdown-bar"]')
    expect(tokenBar.get('[data-testid="token-input-value"]').text()).toBe('未知')
    expect(tokenBar.get('[data-testid="token-output-value"]').text()).toBe('未知')
    expect(tokenBar.get('[data-testid="token-cached-value"]').text()).toBe('未知')
    expect(tokenBar.get('[data-testid="token-usage-source"]').text()).toBe('未知')
    expect(tokenBar.get('[data-testid="token-llm-calls"]').text()).toBe('未知')
    expect(tokenBar.get('[data-testid="token-tool-calls"]').text()).toBe('未知')

    // 当 observability spans 为空时，可优雅回落到历史 trajectory
    const waterfall = wrapper.get('[data-testid="span-waterfall-chart"]')
    expect(waterfall.text()).toContain('420 ms')
  })

  it('keeps cachedTokens as "未知" when null even if input/output tokens are present', () => {
    const wrapper = mount(TokenBreakdownBar, {
      props: {
        inputTokens: 500,
        outputTokens: 120,
        cachedTokens: null,
        usageSource: 'PROVIDER',
        llmCalls: 2,
        toolCalls: 0,
      },
    })

    expect(wrapper.get('[data-testid="token-input-value"]').text()).toBe('500')
    expect(wrapper.get('[data-testid="token-output-value"]').text()).toBe('120')
    expect(wrapper.get('[data-testid="token-cached-value"]').text()).toBe('未知')
    expect(wrapper.get('[data-testid="token-usage-source"]').text()).toBe('模型返回')
    expect(wrapper.get('[data-testid="token-llm-calls"]').text()).toBe('2')
    expect(wrapper.get('[data-testid="token-tool-calls"]').text()).toBe('0')
    expect(wrapper.find('.seg-cached').exists()).toBe(false)
  })

  it('clears loading immediately when runId becomes null while a request is in flight', async () => {
    let resolveInFlight
    mocks.adminAgentRunObservability.mockImplementationOnce(
      () => new Promise((resolve) => { resolveInFlight = resolve }),
    )

    const wrapper = mount(AdminRunDiagnostics, {
      props: { runId: 301 },
    })
    await flushPromises()
    expect(wrapper.get('[data-testid="admin-run-diagnostics"]').attributes('aria-busy')).toBe('true')

    await wrapper.setProps({ runId: null })
    await flushPromises()
    expect(wrapper.get('[data-testid="admin-run-diagnostics"]').attributes('aria-busy')).toBe('false')

    resolveInFlight(FULL_OBSERVABILITY)
    await flushPromises()
    expect(wrapper.get('[data-testid="admin-run-diagnostics"]').attributes('aria-busy')).toBe('false')
    expect(wrapper.get('[data-testid="diagnostics-model-card"]').text()).toContain('未知')
  })

  it('renders SpanWaterfallChart bars with proportional widths and tooltips and SimplifiedFlowGraph toggle', async () => {
    const waterfall = mount(SpanWaterfallChart, {
      props: {
        spans: [
          { spanId: 'a', spanType: 'ROUTE', agent: 'admin_supervisor', status: 'SUCCEEDED', startedAtMs: 0, durationMs: 200 },
          { spanId: 'b', spanType: 'FINAL_AUTHOR', agent: 'governance_author', status: 'SUCCEEDED', startedAtMs: 200, durationMs: 800 },
        ],
        totalDurationMs: 1000,
      },
    })

    const rows = waterfall.findAll('[data-testid="waterfall-row"]')
    expect(rows).toHaveLength(2)
    expect(rows[0].text()).toContain('20.0%')
    expect(rows[1].text()).toContain('80.0%')

    const flow = mount(SimplifiedFlowGraph, {
      props: {
        spans: [
          { spanId: 'a', spanType: 'ROUTE', agent: 'admin_supervisor', status: 'SUCCEEDED', startedAtMs: 0, durationMs: 200, summary: '路由完成' },
          { spanId: 'b', spanType: 'FINAL_AUTHOR', agent: 'governance_author', status: 'SUCCEEDED', startedAtMs: 200, durationMs: 800, summary: '终稿完成' },
        ],
      },
    })

    const flowNodes = flow.findAll('[data-testid="flow-node"]')
    expect(flowNodes).toHaveLength(2)
    await flowNodes[0].trigger('click')
    expect(flow.get('[data-testid="flow-node-detail"]').text()).toContain('路由完成')
    // 再次点击同一节点收起
    await flowNodes[0].trigger('click')
    expect(flow.find('[data-testid="flow-node-detail"]').exists()).toBe(false)
  })

  it('redacts sensitive patterns including ID cards, emails, DB URLs, SQL, and Java stack traces while preserving Chinese labels and timestamps', () => {
    const sample = [
      '2026-12-08 10:00:01 调度至平台运营总览专家（耗时 3600 ms）',
      'key=sk-secret1234567890abcdef',
      'auth=Bearer tok_abcdef123456',
      'jwt=eyJhbGciOiJIUzI1NiJ9.eyJzdWIiOiIxMjM0NTYifQ.signature123',
      'phone=13812345678',
      'idCard=11010119900307123X',
      'idCardNum=110101199003071234',
      'email=driver.admin@example.com',
      'jdbc=jdbc:mysql://10.0.0.5:3306/jiakao_yidiantong?useSSL=false',
      'mongo=mongodb+srv://user:pass@cluster.example.com/db',
      'redis=redis://:secret@127.0.0.1:6379/0',
      '### SQL: SELECT id, phone FROM sys_user WHERE id = 1',
      'rawSql=SELECT name, id_card FROM biz_student WHERE status = 1; UPDATE biz_student SET status = 0 WHERE id = 2; DELETE FROM biz_student WHERE id = 3; INSERT INTO sys_user (name) VALUES (\'a\')',
      'Caused by: java.sql.SQLException: Access denied for user',
      '    at com.example.Foo.bar(Foo.java:10)',
    ].join('\n')

    const redacted = redactDiagnosticText(sample)

    expect(redacted).toContain('2026-12-08 10:00:01 调度至平台运营总览专家（耗时 3600 ms）')
    expect(redacted).not.toContain('sk-secret1234567890abcdef')
    expect(redacted).not.toContain('tok_abcdef123456')
    expect(redacted).not.toContain('eyJhbGciOiJIUzI1NiJ9')
    expect(redacted).not.toContain('13812345678')
    expect(redacted).not.toContain('11010119900307123X')
    expect(redacted).not.toContain('110101199003071234')
    expect(redacted).not.toContain('driver.admin@example.com')
    expect(redacted).not.toContain('jdbc:mysql://')
    expect(redacted).not.toContain('mongodb+srv://')
    expect(redacted).not.toContain('redis://')
    expect(redacted).not.toContain('### SQL:')
    expect(redacted).not.toContain('SELECT name, id_card FROM')
    expect(redacted).not.toContain('UPDATE biz_student SET')
    expect(redacted).not.toContain('DELETE FROM biz_student')
    expect(redacted).not.toContain('INSERT INTO sys_user')
    expect(redacted).not.toContain('Caused by:')
    expect(redacted).not.toContain('at com.example.Foo.bar(Foo.java:10)')
  })

  it('redacts sensitive errorMessage and loadError rendered by AdminRunDiagnostics', async () => {
    mocks.adminAgentRunObservability.mockResolvedValueOnce({
      ...FULL_OBSERVABILITY,
      status: 'FAILED',
      errorType: 'DataAccessException',
      errorMessage: [
        '2026-12-08 10:00:01 执行失败 jdbc:mysql://10.0.0.5:3306/jiakao_yidiantong',
        '### SQL: SELECT * FROM sys_user',
        'Caused by: java.sql.SQLException: denied',
        'at com.example.Foo.bar(Foo.java:10)',
        '联系 driver.admin@example.com 11010119900307123X',
      ].join('\n'),
    })

    const wrapper = mount(AdminRunDiagnostics, {
      props: { runId: 302 },
    })
    await flushPromises()

    const errorBanner = wrapper.get('[data-testid="diagnostics-run-error"]')
    expect(errorBanner.text()).toContain('2026-12-08 10:00:01 执行失败')
    expect(errorBanner.text()).toContain('联系 [REDACTED_EMAIL] [REDACTED_ID_CARD]')
    expect(errorBanner.text()).not.toContain('jdbc:mysql://')
    expect(errorBanner.text()).not.toContain('SELECT * FROM sys_user')
    expect(errorBanner.text()).not.toContain('Caused by:')
    expect(errorBanner.text()).not.toContain('at com.example.Foo.bar(Foo.java:10)')
    expect(errorBanner.text()).not.toContain('driver.admin@example.com')
    expect(errorBanner.text()).not.toContain('11010119900307123X')

    mocks.adminAgentRunObservability.mockRejectedValueOnce(
      new Error('2026-12-08 10:00:02 观测接口异常 redis://:secret@127.0.0.1:6379/0 联系 ops@example.com'),
    )
    await wrapper.setProps({ runId: 303 })
    await flushPromises()

    const loadErrorBanner = wrapper.get('[data-testid="diagnostics-load-error"]')
    expect(loadErrorBanner.text()).toContain('2026-12-08 10:00:02 观测接口异常')
    expect(loadErrorBanner.text()).toContain('[REDACTED_DB_URL]')
    expect(loadErrorBanner.text()).toContain('[REDACTED_EMAIL]')
    expect(loadErrorBanner.text()).not.toContain('redis://')
    expect(loadErrorBanner.text()).not.toContain('ops@example.com')
  })

  it('AC-UI-06: constrains grid columns and child cards with min-width: 0 so wide flow SVGs never blow out parent layouts', () => {
    expect(adminRunDiagnosticsSource).toMatch(/\.admin-run-diagnostics\s*\{[^}]*grid-template-columns:\s*minmax\(0,\s*1fr\);[^}]*min-width:\s*0;/)
    expect(adminRunDiagnosticsSource).toMatch(/\.diag-card\s*\{[^}]*min-width:\s*0;/)
    expect(spanWaterfallSource).toMatch(/\.diag-card\s*\{[^}]*min-width:\s*0;/)
    expect(tokenBreakdownSource).toMatch(/\.diag-card\s*\{[^}]*min-width:\s*0;/)
    expect(simplifiedFlowGraphSource).toMatch(/\.diag-card\s*\{[^}]*min-width:\s*0;/)
    expect(simplifiedFlowGraphSource).toMatch(/\.flow-svg-scroll\s*\{[^}]*max-width:\s*100%;[^}]*overflow-x:\s*auto;/)

    const graph = mount(SimplifiedFlowGraph, {
      props: { spans: FULL_OBSERVABILITY.spans },
    })
    const svgStyle = graph.get('.flow-svg').attributes('style') || ''
    expect(svgStyle).toContain('px')
  })
})

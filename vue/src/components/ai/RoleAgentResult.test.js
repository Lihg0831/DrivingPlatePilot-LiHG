import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'

import RoleAgentResult from './RoleAgentResult.vue'
import roleAgentResultSource from './RoleAgentResult.vue?raw'
import { formatGuardrailKind } from '@/utils/labelMaps'

const FORBIDDEN_TECHNICAL_TERMS = [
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

const stubs = {
  ElTag: { template: '<span><slot /></span>' },
  AgentDelivery: {
    template: '<section data-delivery :data-title="title">{{ delivery }}</section>',
    props: ['delivery', 'title'],
  },
  AgentTrajectoryTimeline: {
    template: '<section data-trajectory>{{ Array.isArray(trajectory) ? trajectory.length : 0 }}</section>',
    props: ['trajectory'],
  },
  AdminRunDiagnostics: {
    template: '<div data-testid="admin-run-diagnostics-stub" :data-run-id="runId" :data-has-orch="Boolean(fallbackOrchestration)" :data-traj-len="Array.isArray(fallbackTrajectory) ? fallbackTrajectory.length : 0" />',
    props: ['runId', 'fallbackOrchestration', 'fallbackTrajectory'],
  },
}

const ORCHESTRATION = {
  graphId: 'coach_teaching_graph',
  roleCode: 'COACH',
  turns: 4,
  llmCallCount: 9,
  promptTokens: 100,
  completionTokens: 200,
  totalTokens: 300,
  finalAuthor: 'teaching_plan_author',
  guardrailTripped: '',
  degraded: false,
  degradedReason: '',
}

function assertZeroForbiddenTerms(text, context) {
  for (const term of FORBIDDEN_TECHNICAL_TERMS) {
    expect(text, `${context} 不得出现技术术语「${term}」`).not.toContain(term)
  }
}

describe('RoleAgentResult — Stage 4 T4-9 通俗化看板与管理员双 Tab', () => {
  it('AC-04-12 / AC-04-13: renders COACH dashboard with prominent RiskSegmentBar, MetricCardStrip, SimpleBarChart, collapsed full report, and zero technical DOM', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        roleCode: 'COACH',
        runId: 301,
        result: {
          resultState: 'ANALYZED',
          scopeLabel: '本人名下且同校的报名学员',
          generatedAt: '2026-12-10T09:30:00Z',
          delivery: '## 近期带教计划\n\n重点安排 2 名学员加练科目二倒车入库。',
          orchestration: ORCHESTRATION,
          trajectory: [{ seq: 0, event: 'route', agent: 'coach_supervisor' }],
          steps: [{ tool: 'COACH_READINESS', status: 'SUCCEEDED' }],
          dashboard: {
            statusBadge: {
              level: 'WARNING',
              label: '需尽快跟进高风险学员',
              headline: '名下 12 名学员中有 2 人近期未约车且模考未及格',
            },
            metricCards: [
              { key: 'total', label: '在培学员', value: '12', unit: '人', tone: 'info', hint: '近 30 天记录' },
              { key: 'high_risk', label: '重点关注', value: '2', unit: '人', tone: 'danger', hint: '需本周电话回访' },
              { key: 'upcoming', label: '近期约车', value: '8', unit: '次', tone: 'good', hint: '' },
            ],
            chartSeries: [
              {
                type: 'risk-segment',
                title: '学员风险分布',
                items: [
                  { label: '高风险', value: 2, unit: '人', tone: 'danger' },
                  { label: '需关注', value: 3, unit: '人', tone: 'warning' },
                  { label: '状态稳定', value: 7, unit: '人', tone: 'good' },
                ],
              },
              {
                type: 'horizontal-bar',
                title: '各阶段学员分布',
                items: [
                  { label: '科目二在练', value: 7, unit: '人', tone: 'info' },
                  { label: '科目三待考', value: 5, unit: '人', tone: 'good' },
                ],
              },
            ],
            highlights: [
              {
                title: '张三',
                level: 'HIGH',
                levelLabel: '重点关注',
                reason: '最近一次模考 56 分且 14 天未预约练车',
                action: '本周内电话回访并安排专项补训',
              },
            ],
            plainActions: [
              '优先联系张三、李四确认本周练车档期',
              '为科目二薄弱学员集中安排坡道定点加练',
              '提醒待考学员考前完成 2 套全真模拟',
            ],
          },
        },
      },
      global: { stubs },
    })

    const banner = wrapper.get('[data-testid="dashboard-status-banner"]')
    const riskBar = wrapper.get('[data-testid="dashboard-risk-bar"]')
    const metricStrip = wrapper.get('[data-testid="dashboard-metric-strip"]')
    const barChart = wrapper.get('[data-testid="dashboard-bar-chart"]')
    const highlightActions = wrapper.get('[data-testid="dashboard-highlight-actions"]')

    // 教练视图：晴雨表 -> 风险分段条 -> 指标卡 -> 横向条形图 -> 重点学员与建议
    expect(banner.element.compareDocumentPosition(riskBar.element) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    expect(riskBar.element.compareDocumentPosition(metricStrip.element) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    expect(metricStrip.element.compareDocumentPosition(barChart.element) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    expect(barChart.element.compareDocumentPosition(highlightActions.element) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()

    expect(banner.text()).toContain('需尽快跟进高风险学员')
    expect(riskBar.text()).toContain('学员风险分布')
    expect(wrapper.findAll('[data-testid="dashboard-metric-card"]')).toHaveLength(3)
    expect(highlightActions.text()).toContain('重点关注学员')
    expect(highlightActions.text()).toContain('近期带教建议')
    expect(highlightActions.text()).toContain('张三')

    const fullReport = wrapper.get('[data-testid="dashboard-full-report"]')
    expect(fullReport.attributes('open')).toBeUndefined()
    expect(fullReport.get('summary').text()).toBe('查看完整分析说明')
    expect(fullReport.get('[data-delivery]').text()).toContain('重点安排 2 名学员加练科目二倒车入库')

    // 非管理员红线：零技术元素与零工程术语
    expect(wrapper.find('[data-testid="role-agent-admin-tabs"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="admin-run-diagnostics-stub"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="role-agent-orchestration"]').exists()).toBe(false)
    expect(wrapper.find('[data-trajectory]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="role-agent-trace"]').exists()).toBe(false)
    assertZeroForbiddenTerms(wrapper.text(), 'COACH 结果页')
  })

  it('AC-04-12 / AC-04-13: renders SCHOOL dashboard with MetricCardStrip, SimpleBarChart, role-specific titles, and zero technical DOM', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        roleCode: 'SCHOOL',
        runId: 302,
        result: {
          resultState: 'ANALYZED',
          scopeLabel: '本驾校教练与报名学员',
          delivery: '## 驾校运营报告\n\n建议平衡教练排班负载。',
          orchestration: ORCHESTRATION,
          trajectory: [{ seq: 0, event: 'route', agent: 'school_supervisor' }],
          steps: [{ tool: 'SCHOOL_COACH_LOAD', status: 'SUCCEEDED' }],
          dashboard: {
            statusBadge: {
              level: 'ATTENTION',
              label: '教练负载存在波动',
              headline: '2 位教练带教人数偏高，建议调配新报名学员分配',
            },
            metricCards: [
              { key: 'coaches', label: '在岗教练', value: '6', unit: '位', tone: 'info' },
              { key: 'risk', label: '滞留风险学员', value: '4', unit: '人', tone: 'warning' },
              { key: 'rating', label: '近期好评均分', value: '4.7', unit: '星', tone: 'good' },
            ],
            chartSeries: [
              {
                type: 'horizontal-bar',
                title: '教练带教人数对比',
                items: [
                  { label: '王教练', value: 18, unit: '人', tone: 'danger' },
                  { label: '李教练', value: 9, unit: '人', tone: 'good' },
                ],
              },
            ],
            highlights: [
              {
                title: '王教练负载偏高',
                level: 'HIGH',
                levelLabel: '重点异常',
                reason: '名下 18 名学员，高于本校均值',
                action: '将近期新报名学员优先分流至空闲教练',
              },
            ],
            plainActions: [
              '将新报名学员优先分流至带教人数少于 10 人的教练',
              '回访 4 名长期未约车学员了解原因',
            ],
          },
        },
      },
      global: { stubs },
    })

    const metricStrip = wrapper.get('[data-testid="dashboard-metric-strip"]')
    const barChart = wrapper.get('[data-testid="dashboard-bar-chart"]')
    const highlightActions = wrapper.get('[data-testid="dashboard-highlight-actions"]')

    expect(metricStrip.element.compareDocumentPosition(barChart.element) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    expect(barChart.element.compareDocumentPosition(highlightActions.element) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    expect(highlightActions.text()).toContain('重点异常预警')
    expect(highlightActions.text()).toContain('近期运营建议')
    expect(wrapper.get('[data-testid="dashboard-full-report"] summary').text()).toBe('查看完整运营报告')
    expect(wrapper.get('[data-testid="dashboard-full-report"]').attributes('open')).toBeUndefined()

    expect(wrapper.find('[data-testid="role-agent-admin-tabs"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="admin-run-diagnostics-stub"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="role-agent-orchestration"]').exists()).toBe(false)
    expect(wrapper.find('[data-trajectory]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="role-agent-trace"]').exists()).toBe(false)
    assertZeroForbiddenTerms(wrapper.text(), 'SCHOOL 结果页')
  })

  it('AC-04-14: renders ADMIN dual-Tab (平台经营概览 | 运行诊断可视化) and switches cleanly without cluttering Tab 1', async () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        roleCode: 'ADMIN',
        runId: 777,
        result: {
          resultState: 'ANALYZED',
          scopeLabel: '平台聚合数据（不含个人明细）',
          delivery: '## 平台治理结论\n\n整体运行平稳。',
          orchestration: ORCHESTRATION,
          trajectory: [{ seq: 0, event: 'route', agent: 'admin_supervisor' }],
          dashboard: {
            statusBadge: {
              level: 'GOOD',
              label: '平台运行平稳',
              headline: '近 30 天报名审批通过率 92%，整体指标健康',
            },
            metricCards: [
              { key: 'schools', label: '活跃驾校', value: '14', unit: '所', tone: 'good' },
              { key: 'approval', label: '审批通过率', value: '92', unit: '%', tone: 'good' },
            ],
            chartSeries: [
              {
                type: 'horizontal-bar',
                title: '报名状态分布',
                items: [
                  { label: '已批准', value: 110, unit: '条', tone: 'good' },
                  { label: '待审核', value: 9, unit: '条', tone: 'warning' },
                ],
              },
            ],
            highlights: [
              {
                title: '待审核积压提醒',
                level: 'MEDIUM',
                levelLabel: '建议关注',
                reason: '仍有 9 条报名待审核',
                action: '督促对应驾校在 48 小时内完成审核',
              },
            ],
            plainActions: ['督促驾校按时处理待审核报名'],
          },
        },
      },
      global: { stubs },
    })

    const tabs = wrapper.get('[data-testid="role-agent-admin-tabs"]')
    expect(tabs.get('[data-testid="admin-tab-report"]').text()).toBe('平台经营概览')
    expect(tabs.get('[data-testid="admin-tab-diagnostics"]').text()).toBe('运行诊断可视化')

    // Tab 1 默认展示干净的业务看板，不混入旧编排/轨迹块
    expect(wrapper.get('[data-testid="dashboard-status-banner"]').text()).toContain('平台运行平稳')
    expect(wrapper.get('[data-testid="dashboard-metric-strip"]').text()).toContain('活跃驾校')
    expect(wrapper.get('[data-testid="dashboard-bar-chart"]').text()).toContain('报名状态分布')
    expect(wrapper.get('[data-testid="dashboard-highlight-actions"]').text()).toContain('平台重点预警')
    expect(wrapper.get('[data-testid="dashboard-highlight-actions"]').text()).toContain('治理优先事项')
    expect(wrapper.get('[data-testid="dashboard-full-report"] summary').text()).toBe('查看完整分析说明')
    expect(wrapper.find('[data-testid="admin-run-diagnostics-stub"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="role-agent-orchestration"]').exists()).toBe(false)
    expect(wrapper.find('[data-trajectory]').exists()).toBe(false)

    // 切换至 Tab 2：挂载 AdminRunDiagnostics，隐藏 Tab 1 业务看板
    await wrapper.get('[data-testid="admin-tab-diagnostics"]').trigger('click')
    const diag = wrapper.get('[data-testid="admin-run-diagnostics-stub"]')
    expect(diag.attributes('data-run-id')).toBe('777')
    expect(diag.attributes('data-has-orch')).toBe('true')
    expect(diag.attributes('data-traj-len')).toBe('1')
    expect(wrapper.find('[data-testid="dashboard-status-banner"]').exists()).toBe(false)

    // 切回 Tab 1
    await wrapper.get('[data-testid="admin-tab-report"]').trigger('click')
    expect(wrapper.get('[data-testid="dashboard-status-banner"]').text()).toContain('平台运行平稳')
    expect(wrapper.find('[data-testid="admin-run-diagnostics-stub"]').exists()).toBe(false)
  })

  it.each(['COACH', 'SCHOOL', 'ADMIN'])(
    'AC-04-13: renders a clean plain-language NO_DATA empty state for %s without forbidden technical copy or fabricated recommendations',
    (roleCode) => {
      const wrapper = mount(RoleAgentResult, {
        props: {
          roleCode,
          runId: 400,
          result: {
            resultState: 'NO_DATA',
            scopeLabel: '当前业务范围',
            summary: '当前范围暂无可分析数据',
            situation: {
              status: 'NO_DATA',
              headline: '当前范围暂无可分析记录',
              detail: '本次范围内暂无近期业务记录。',
              nextActions: ['补充近期业务记录后重新查看'],
            },
            recommendations: ['不要编造这条建议'],
            orchestration: ORCHESTRATION,
            trajectory: [{ seq: 0, event: 'route', agent: 'supervisor' }],
          },
        },
        global: { stubs },
      })

      const noData = wrapper.get('[data-testid="role-agent-no-data"]')
      expect(noData.get('[data-testid="dashboard-status-banner"]').attributes('data-level')).toBe('NO_DATA')
      expect(noData.text()).toContain('当前范围暂无可分析记录')
      expect(noData.text()).toContain('补充近期业务记录后重新查看')
      expect(wrapper.text()).not.toContain('不要编造这条建议')
      expect(wrapper.text()).not.toContain('覆盖 0 行')
      expect(wrapper.find('[data-trajectory]').exists()).toBe(false)
      expect(wrapper.find('[data-testid="role-agent-orchestration"]').exists()).toBe(false)
      if (roleCode !== 'ADMIN') {
        assertZeroForbiddenTerms(wrapper.text(), `${roleCode} NO_DATA`)
      }
    },
  )

  it('AC-04-12: gracefully renders legacy COACH / SCHOOL / ADMIN runs without result.dashboard', () => {
    const coachWrapper = mount(RoleAgentResult, {
      props: {
        roleCode: 'COACH',
        result: {
          resultState: 'ANALYZED',
          scopeLabel: '本人名下且同校的报名学员',
          summary: '2 名学员需要跟进。',
          situation: {
            status: 'ATTENTION',
            headline: '当前带教状态需要关注',
            nextActions: ['核对近期预约与培训安排'],
          },
          priorities: [
            { displayName: '学员甲', priority: 'HIGH', evidence: ['连续 14 天未练车'], recommendation: '优先联系复训' },
            { displayName: '学员乙', priority: 'LOW', recommendation: '按常规节奏复练' },
          ],
          facts: {
            studentRisks: [{ displayName: '学员甲', learningStage: 2 }, { displayName: '学员乙', learningStage: 2 }],
          },
          delivery: '## 历史带教说明\n\n请及时跟进。',
        },
      },
      global: { stubs },
    })

    expect(coachWrapper.get('[data-testid="dashboard-status-banner"]').attributes('data-level')).toBe('ATTENTION')
    expect(coachWrapper.get('[data-testid="dashboard-risk-bar"]').text()).toContain('学员风险分布')
    expect(coachWrapper.get('[data-testid="dashboard-metric-strip"]').text()).toContain('重点关注学员')
    expect(coachWrapper.get('[data-testid="dashboard-highlight-actions"]').text()).toContain('学员甲')
    expect(coachWrapper.get('[data-testid="dashboard-highlight-actions"]').text()).toContain('核对近期预约与培训安排')
    expect(coachWrapper.get('[data-testid="dashboard-full-report"]').attributes('open')).toBeUndefined()
    expect(coachWrapper.get('[data-delivery]').text()).toContain('请及时跟进')
    assertZeroForbiddenTerms(coachWrapper.text(), 'COACH 历史运行')

    const schoolWrapper = mount(RoleAgentResult, {
      props: {
        roleCode: 'SCHOOL',
        result: {
          resultState: 'ANALYZED',
          summary: '历史驾校报告',
          facts: {
            coachLoads: [
              { displayName: '教练甲', studentCount: 12 },
              { displayName: '教练乙', studentCount: 6 },
            ],
          },
          recommendations: [{ text: '适当均衡排班', priority: 'MEDIUM' }],
        },
      },
      global: { stubs },
    })

    expect(schoolWrapper.get('[data-testid="dashboard-status-banner"]').text()).toContain('历史驾校报告')
    expect(schoolWrapper.get('[data-testid="dashboard-bar-chart"]').text()).toContain('教练带教学员分布')
    expect(schoolWrapper.get('[data-testid="dashboard-bar-chart"]').text()).toContain('教练甲')
    expect(schoolWrapper.get('[data-testid="dashboard-plain-actions"]').text()).toContain('适当均衡排班')
    expect(schoolWrapper.find('[data-testid="dashboard-full-report"]').exists()).toBe(false)
    assertZeroForbiddenTerms(schoolWrapper.text(), 'SCHOOL 历史运行')

    const adminWrapper = mount(RoleAgentResult, {
      props: {
        roleCode: 'ADMIN',
        result: {
          resultState: 'ANALYZED',
          summary: '历史平台汇总',
          facts: {
            aggregates: [
              { category: 'enrollment_status', value: 'APPROVED', count: 5 },
              { category: 'biz_secret_metric', value: 'ALL', count: 99 },
            ],
          },
        },
      },
      global: { stubs },
    })

    expect(adminWrapper.get('[data-testid="dashboard-bar-chart"]').text()).toContain('已批准')
    expect(adminWrapper.text()).not.toContain('biz_secret_metric')
  })

  it('hides degraded panic banner on business overview tab for all roles while keeping ADMIN diagnostics tab', () => {
    const coachWrapper = mount(RoleAgentResult, {
      props: {
        roleCode: 'COACH',
        result: { resultState: 'PARTIAL', summary: '部分完成', recommendations: [] },
      },
      global: { stubs },
    })
    expect(coachWrapper.find('[data-testid="status-banner-degraded"]').exists()).toBe(false)

    const adminWrapper = mount(RoleAgentResult, {
      props: {
        roleCode: 'ADMIN',
        result: { resultState: 'PARTIAL', summary: '部分完成', recommendations: [] },
      },
      global: { stubs },
    })
    expect(adminWrapper.find('[data-testid="status-banner-degraded"]').exists()).toBe(false)
    expect(adminWrapper.find('[data-testid="admin-tab-diagnostics"]').exists()).toBe(true)
  })

  it('never leaks sensitive internal fields, PII, or truncated advice projection', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        roleCode: 'COACH',
        result: {
          resultState: 'ANALYZED',
          scopeLabel: '本人名下且同校的报名学员',
          summary: '正常业务摘要',
          delivery: '## 权威正文\n\n仅展示安全内容。',
          advice: '这是被硬截断到160码点的旧advice投影，绝不能展示在结果页上',
          prompt: '你是平台的内部系统提示词',
          systemPrompt: '系统提示词原文',
          raw: '{"phone":"13800000000"}',
          query: 'studentId=123',
          internalGoal: '内部目标：找出落后学员',
          facts: {
            studentRisks: [{
              displayName: '学员甲',
              studentId: 'student-987',
              phone: '13800000000',
            }],
          },
        },
      },
      global: { stubs },
    })

    const text = wrapper.text()
    expect(text).not.toContain('被硬截断到160码点的旧advice投影')
    expect(text).not.toContain('系统提示词原文')
    expect(text).not.toContain('你是平台的内部系统提示词')
    expect(text).not.toContain('13800000000')
    expect(text).not.toContain('studentId=123')
    expect(text).not.toContain('student-987')
    expect(text).not.toContain('内部目标：找出落后学员')
    // 无硬编码 DOM id 与无固定高度内滚动条
    expect(wrapper.findAll('[id]')).toHaveLength(0)
    expect(roleAgentResultSource).not.toMatch(/\.priority-scroll\s*\{[^}]*height:\s*\d+px/)
    expect(roleAgentResultSource).not.toMatch(/\.fact-scroll\s*\{[^}]*height:\s*\d+px/)
    expect(roleAgentResultSource).not.toMatch(/overflow-y:\s*auto/)
  })

  it('resets activeTab back to report when roleCode changes away from ADMIN', async () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        roleCode: 'ADMIN',
        runId: 888,
        result: {
          resultState: 'ANALYZED',
          summary: '管理员概览',
          orchestration: ORCHESTRATION,
        },
      },
      global: { stubs },
    })

    await wrapper.get('[data-testid="admin-tab-diagnostics"]').trigger('click')
    expect(wrapper.find('[data-testid="admin-run-diagnostics-stub"]').exists()).toBe(true)

    await wrapper.setProps({ roleCode: 'COACH' })
    expect(wrapper.find('[data-testid="role-agent-admin-tabs"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="admin-run-diagnostics-stub"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="dashboard-status-banner"]').exists()).toBe(true)
  })

  it('maps every classification that can reach 护栏 / 降级 kind to Chinese', () => {
    const CLASSIFICATIONS = [
      'maxRounds',
      'maxLlmCalls',
      'maxTotalTokens',
      'maxDeadline',
      'provider',
      'routing',
      'unknown',
      'DELIVERY_FACT_CONSTRAINT',
      'FORMATTER_FAILURE',
    ]

    CLASSIFICATIONS.forEach((value) => {
      expect(formatGuardrailKind(value)).not.toBe(value)
      expect(formatGuardrailKind(value)).toBeTruthy()
    })

    const UNRECOGNISED = [
      'WeirdNewKind',
      'budget_exceeded',
      'Exception',
      'Error',
      'Throwable',
      'IllegalStateException',
      'OutOfMemoryError',
    ]
    UNRECOGNISED.forEach((value) => {
      expect(formatGuardrailKind(value)).toBe('未识别的运行失败')
    })
    expect(formatGuardrailKind('')).toBe('—')
    expect(formatGuardrailKind(null)).toBe('—')
    expect(formatGuardrailKind(undefined)).toBe('—')
  })

  it('T6-7: delegates Tab 1 dashboard rendering to AgentDashboardResult and mounts AdminRunDiagnostics in Tab 2 only', () => {
    expect(roleAgentResultSource).toContain('AgentDashboardResult')
    expect(roleAgentResultSource).toContain('AdminRunDiagnostics')
  })

  it('AC-UI-06: emits view-change when ADMIN switches result tabs and renders tab-actions slot', async () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        roleCode: 'ADMIN',
        runId: 777,
        result: { resultState: 'ANALYZED', summary: '管理员概览', orchestration: ORCHESTRATION },
      },
      slots: {
        'tab-actions': '<button data-testid="slot-history-btn" type="button">历史任务</button>',
      },
      global: { stubs },
    })

    expect(wrapper.get('[data-testid="slot-history-btn"]').text()).toBe('历史任务')

    await wrapper.get('[data-testid="admin-tab-diagnostics"]').trigger('click')
    expect(wrapper.emitted('view-change')?.at(-1)).toEqual(['diagnostics'])

    await wrapper.get('[data-testid="admin-tab-report"]').trigger('click')
    expect(wrapper.emitted('view-change')?.at(-1)).toEqual(['report'])
  })

  it('syncs activeTab when parent updates the controlled activeView prop', async () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        roleCode: 'ADMIN',
        runId: 777,
        activeView: 'diagnostics',
        result: { resultState: 'ANALYZED', summary: '管理员概览', orchestration: ORCHESTRATION },
      },
      global: { stubs },
    })

    expect(wrapper.find('[data-testid="admin-run-diagnostics-stub"]').exists()).toBe(true)

    await wrapper.setProps({ activeView: 'report' })
    expect(wrapper.find('[data-testid="admin-run-diagnostics-stub"]').exists()).toBe(false)
    expect(wrapper.get('[data-testid="admin-tab-report"]').attributes('aria-selected')).toBe('true')
  })
})

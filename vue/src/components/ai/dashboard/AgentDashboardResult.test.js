import { mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import { createMemoryHistory, createRouter } from 'vue-router'

import AgentDashboardResult from './AgentDashboardResult.vue'
import agentDashboardResultSource from './AgentDashboardResult.vue?raw'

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
  AgentDelivery: {
    template: '<section data-delivery :data-title="title">{{ delivery }}</section>',
    props: ['delivery', 'title'],
  },
}

describe('AgentDashboardResult.vue (T6-7 shared dashboard skeleton)', () => {
  it('imports zero charting libraries, zero diagnostics components, and zero technical jargon', () => {
    expect(agentDashboardResultSource).not.toMatch(/from\s+['"]echarts['"]/)
    expect(agentDashboardResultSource).not.toMatch(/from\s+['"]chart\.js['"]/)
    expect(agentDashboardResultSource).not.toMatch(/from\s+['"]d3['"]/)
    expect(agentDashboardResultSource).not.toContain('AdminRunDiagnostics')
    expect(agentDashboardResultSource).not.toContain('AgentTrajectoryTimeline')
    expect(agentDashboardResultSource).not.toMatch(/overflow-y:\s*auto/)
    for (const term of FORBIDDEN_TECHNICAL_TERMS) {
      expect(agentDashboardResultSource).not.toContain(term)
    }
  })

  it('renders unified Stage 4+ dashboard for STUDENT with extra slot and zero technical DOM', () => {
    const wrapper = mount(AgentDashboardResult, {
      props: {
        roleCode: 'STUDENT',
        subtitle: '科目一 · 近 30 天学习概览',
        dashboardTestId: 'driving-agent-dashboard',
        result: {
          subject: 1,
          windowDays: 30,
          delivery: '## 练习计划\n\n每天先做错题再模拟。',
          advice: '被截断的旧advice投影绝不能出现',
          orchestration: { graphId: 'student_driving_graph', turns: 2 },
          trajectory: [{ seq: 0, event: 'route', agent: 'student_supervisor' }],
          dashboard: {
            statusBadge: {
              level: 'ATTENTION',
              label: '需针对性巩固',
              headline: '平均分 84 分，优先攻克高速公路错题',
            },
            metricCards: [
              { key: 'exam_count', label: '模拟次数', value: '6', unit: '次', tone: 'info' },
              { key: 'avg_score', label: '平均分', value: '84', unit: '分', tone: 'warning' },
            ],
            chartSeries: [
              {
                type: 'horizontal-bar',
                title: '错题集中章节',
                items: [{ label: '高速公路', value: 15, unit: '题', tone: 'danger' }],
              },
            ],
            highlights: [
              { title: '高速公路', level: 'HIGH', levelLabel: '重点补强', reason: '错题 15 道', action: '先刷完错题' },
            ],
            plainActions: ['先刷完高速公路错题'],
          },
        },
      },
      slots: {
        extra: '<div data-testid="student-extra-slot">参考交规要点</div>',
      },
      global: { stubs },
    })

    const root = wrapper.get('[data-testid="driving-agent-dashboard"]')
    expect(root.get('[data-testid="status-banner-subtitle"]').text()).toBe('科目一 · 近 30 天学习概览')
    expect(root.get('[data-testid="dashboard-metric-strip"]').text()).toContain('84')
    expect(root.get('[data-testid="dashboard-bar-chart"]').text()).toContain('高速公路')
    expect(root.get('[data-testid="dashboard-highlight-actions"]').text()).toContain('薄弱专项提醒')
    expect(root.get('[data-testid="dashboard-highlight-actions"]').text()).toContain('今天先练这 3 件事')
    expect(root.get('[data-testid="dashboard-full-report"] summary').text()).toBe('查看完整练习计划')
    expect(root.get('[data-delivery]').text()).toContain('每天先做错题再模拟')
    expect(root.get('[data-testid="student-extra-slot"]').text()).toBe('参考交规要点')
    expect(wrapper.findAll('[id]')).toHaveLength(0)
    expect(wrapper.text()).not.toContain('被截断的旧advice投影绝不能出现')
    expect(wrapper.text()).not.toContain('student_driving_graph')
  })

  it('orders RiskSegmentBar before MetricCardStrip for COACH and renders AiAgentRunDetail history rows cleanly', () => {
    const historyRunDetail = {
      id: 404,
      agentType: 'COACH_TEACHING',
      status: 'DEGRADED',
      degraded: true,
      delivery: '## 历史带教报告\n\n重点回访张三。',
      result: {
        resultState: 'PARTIAL',
        scopeLabel: '本人名下且同校的报名学员',
        situation: {
          status: 'RISK',
          headline: '有 1 名高风险学员需优先回访',
          nextActions: ['本周电话回访张三'],
        },
        priorities: [
          { displayName: '张三', priority: 'HIGH', evidence: ['14天未练车'], recommendation: '电话回访' },
        ],
        facts: {
          studentRisks: [{ displayName: '张三' }],
        },
      },
    }

    const wrapper = mount(AgentDashboardResult, {
      props: {
        roleCode: 'COACH',
        result: historyRunDetail,
      },
      global: { stubs },
    })

    const banner = wrapper.get('[data-testid="dashboard-status-banner"]')
    const riskBar = wrapper.get('[data-testid="dashboard-risk-bar"]')
    const metricStrip = wrapper.get('[data-testid="dashboard-metric-strip"]')
    expect(banner.element.compareDocumentPosition(riskBar.element) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    expect(riskBar.element.compareDocumentPosition(metricStrip.element) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    // AC-ZD-03: 非管理员不渲染恐慌式黄色降级条，也不暴露 [降级] 前缀
    expect(wrapper.find('[data-testid="status-banner-degraded"]').exists()).toBe(false)
    expect(wrapper.get('[data-testid="dashboard-highlight-actions"]').text()).toContain('张三')
    expect(wrapper.get('[data-delivery]').text()).toContain('重点回访张三')

    // 非管理员若直出包含 [降级] 前缀行，展示层兜底剥离
    const strippedWrapper = mount(AgentDashboardResult, {
      props: {
        roleCode: 'STUDENT',
        result: {
          degraded: true,
          delivery: '[降级]模型服务调用失败，已切换降级汇总输出\n\n## 学情诊断\n平均分84分。',
        },
      },
      global: { stubs },
    })
    expect(strippedWrapper.find('[data-testid="status-banner-degraded"]').exists()).toBe(false)
    expect(strippedWrapper.get('[data-delivery]').text()).not.toContain('[降级]')
    expect(strippedWrapper.get('[data-delivery]').text()).toContain('## 学情诊断')

    // 管理员「平台经营概览」业务视图同样剥离裸 [降级] 技术前缀与恐慌黄条（真实遥测保留于「运行诊断可视化」Tab）
    const adminDegradedWrapper = mount(AgentDashboardResult, {
      props: {
        roleCode: 'ADMIN',
        result: {
          status: 'DEGRADED',
          degraded: true,
          resultState: 'PARTIAL',
          summary: '平台降级概览',
          delivery: '[降级]交付物未通过事实约束\n\n## 治理结论\n已批准35条。',
        },
      },
      global: { stubs },
    })
    expect(adminDegradedWrapper.find('[data-testid="status-banner-degraded"]').exists()).toBe(false)
    expect(adminDegradedWrapper.get('[data-delivery]').text()).not.toContain('[降级]')
    expect(adminDegradedWrapper.get('[data-delivery]').text()).toContain('## 治理结论')

    // 历史记录中存在长浮点数均分/通过率时，展示卡片自动收敛至最多两位小数
    const unroundedHistoryWrapper = mount(AgentDashboardResult, {
      props: {
        roleCode: 'STUDENT',
        result: {
          dashboard: {
            statusBadge: { level: 'GOOD', label: '备考稳态', headline: '继续保持' },
            metricCards: [
              { key: 'average_score', label: '模拟平均分', value: '86.57142857142857', unit: '分', tone: 'warning' },
              { key: 'pass_rate', label: '模拟通过率', value: '42.857142857142854', unit: '%', tone: 'danger' },
            ],
            chartSeries: [],
            highlights: [],
            plainActions: [],
          },
        },
      },
      global: { stubs },
    })
    const stripText = unroundedHistoryWrapper.get('[data-testid="dashboard-metric-strip"]').text()
    expect(stripText).toContain('86.57')
    expect(stripText).toContain('42.86')
    expect(stripText).not.toContain('86.5714')
    expect(stripText).not.toContain('42.8571')
  })

  it.each(['COACH', 'SCHOOL', 'ADMIN'])('renders role NO_DATA view consistently for %s', (roleCode) => {
    const wrapper = mount(AgentDashboardResult, {
      props: {
        roleCode,
        result: {
          resultState: 'NO_DATA',
          scopeLabel: '当前业务范围',
          situation: {
            status: 'NO_DATA',
            headline: '当前范围暂无可分析记录',
            nextActions: ['补充近期业务记录后重新查看'],
          },
        },
      },
      global: { stubs },
    })

    const noData = wrapper.get('[data-testid="role-agent-no-data"]')
    expect(noData.get('[data-testid="dashboard-status-banner"]').attributes('data-level')).toBe('NO_DATA')
    expect(noData.text()).toContain('当前范围暂无可分析记录')
    expect(noData.text()).toContain('补充近期业务记录后重新查看')
  })

  it('regression: maps status=NO_DATA with empty/flat result to NO_DATA instead of GOOD', () => {
    const noDataWithEmptyResult = mount(AgentDashboardResult, {
      props: {
        roleCode: 'COACH',
        result: {
          id: 501,
          agentType: 'COACH_TEACHING',
          status: 'NO_DATA',
          summary: '近30天暂无带教记录',
          result: {},
        },
      },
      global: { stubs },
    })

    const noDataShell = noDataWithEmptyResult.get('[data-testid="role-agent-no-data"]')
    expect(noDataShell.get('[data-testid="dashboard-status-banner"]').attributes('data-level')).toBe('NO_DATA')
    expect(noDataShell.get('[data-testid="status-banner-label"]').text()).toBe('暂无数据')
  })

  it('regression: maps status=FAILED with empty/flat result to WARNING instead of GOOD', () => {
    const failedWithEmptyResult = mount(AgentDashboardResult, {
      props: {
        roleCode: 'COACH',
        result: {
          id: 502,
          agentType: 'COACH_TEACHING',
          status: 'FAILED',
          errorMessage: '模型服务暂时不可用',
          result: {},
        },
      },
      global: { stubs },
    })

    expect(failedWithEmptyResult.get('[data-testid="dashboard-status-banner"]').attributes('data-level')).toBe('WARNING')
    expect(failedWithEmptyResult.get('[data-testid="status-banner-label"]').text()).toBe('分析未完成')
    expect(failedWithEmptyResult.get('[data-testid="status-banner-headline"]').text()).toContain('模型服务暂时不可用')
  })

  it('renders instant deterministic KPIs and charts with AI advice skeleton when streamingAdvice is true', () => {
    const wrapper = mount(AgentDashboardResult, {
      props: {
        roleCode: 'SCHOOL',
        streamingAdvice: true,
        progressLabel: '正在生成驾校运营概览',
        result: {
          dashboard: {
            statusBadge: { level: 'ATTENTION', label: '运营有待关注事项', headline: '实时数据已汇总' },
            metricCards: [{ key: 'coaches', label: '在编教练', value: '5', unit: '名', tone: 'primary' }],
            chartSeries: [],
            highlights: [{ title: '待分配教练', subtitle: '2名', tone: 'warning' }],
            plainActions: [],
          },
        },
      },
      global: { stubs },
    })

    expect(wrapper.get('[data-testid="dashboard-metric-strip"]').text()).toContain('在编教练')
    expect(wrapper.get('[data-testid="dashboard-ai-streaming"]').text()).toContain('正在生成驾校运营概览')
    expect(wrapper.get('[data-testid="dashboard-ai-streaming"]').text()).toContain('近期运营建议')
  })

  it('renders ScoreTrendChart for line-trend series and safely navigates quickActions & highlight actionRoute without crashing when router is absent', async () => {
    const v2Result = {
      subject: 1,
      windowDays: 30,
      delivery: '## 学情诊断与现状定位\n\n成绩稳步提升。',
      dashboard: {
        statusBadge: { level: 'ATTENTION', label: '查漏补缺', headline: '每日 50 题稳步提分' },
        metricCards: [
          { key: 'readiness', label: '备考就绪度', value: '查漏补缺', tone: 'warning' },
          { key: 'average_score', label: '模拟平均分', value: '86', unit: '分', tone: 'warning' },
          { key: 'pass_rate', label: '模拟通过率', value: '66.7', unit: '%', tone: 'warning' },
          { key: 'wrong_count', label: '积压错题', value: '12', unit: '题', tone: 'warning' },
          { key: 'daily_plan', label: '今日计划', value: '50', unit: '题', tone: 'info' },
        ],
        chartSeries: [
          {
            type: 'line-trend',
            title: '近期模拟成绩走势',
            referenceValue: 90,
            referenceLabel: '及格线 90 分',
            items: [
              { label: '12-08', value: 80, unit: '分', tone: 'warning' },
              { label: '12-12', value: 88, unit: '分', tone: 'warning' },
              { label: '12-16', value: 94, unit: '分', tone: 'good' },
            ],
          },
        ],
        highlights: [
          {
            title: '交通标志',
            level: 'HIGH',
            reason: '错题 6 题',
            action: '专项复练',
            actionRoute: { path: '/app/wrong-book', query: { subject: '1', chapter: '交通标志' }, label: '去练该章错题' },
          },
        ],
        plainActions: ['今日先刷 15 道错题'],
        quickActions: [
          { path: '/app/mock-exam', query: { subject: '1', mode: 'wrong-book' }, label: '开始错题巩固' },
          { path: '/app/mock-exam', query: { subject: '1', mode: 'simulation' }, label: '开始全真模拟' },
          { path: '/app/agent-models', query: {}, label: '越权入口应丢弃' },
        ],
      },
    }

    // 1. Standalone mount WITHOUT router: emits navigate and does not throw
    const noRouterWrapper = mount(AgentDashboardResult, {
      props: { roleCode: 'STUDENT', result: v2Result },
      global: { stubs },
    })
    expect(noRouterWrapper.get('[data-testid="dashboard-trend-chart"]').exists()).toBe(true)
    expect(noRouterWrapper.findAll('[id]')).toHaveLength(0)

    const quickBtns = noRouterWrapper.findAll('[data-testid="dashboard-quick-action"]')
    expect(quickBtns).toHaveLength(2)
    expect(noRouterWrapper.text()).not.toContain('越权入口应丢弃')

    await quickBtns[0].trigger('click')
    expect(noRouterWrapper.emitted('navigate')[0][0]).toEqual({
      path: '/app/mock-exam',
      query: { mode: 'wrong-book', subject: '1' },
      label: '开始错题巩固',
    })

    // 2. Mount WITH router plugin: pushes route on quick action and highlight route click
    const router = createRouter({
      history: createMemoryHistory(),
      routes: [
        { path: '/', component: { template: '<div />' } },
        { path: '/app/wrong-book', component: { template: '<div />' } },
        { path: '/app/mock-exam', component: { template: '<div />' } },
      ],
    })
    const pushSpy = vi.spyOn(router, 'push')

    const routedWrapper = mount(AgentDashboardResult, {
      props: { roleCode: 'STUDENT', result: v2Result },
      global: { stubs, plugins: [router] },
    })

    await routedWrapper.get('[data-testid="highlight-action-route"]').trigger('click')
    expect(pushSpy).toHaveBeenCalledWith({
      path: '/app/wrong-book',
      query: { chapter: '交通标志', subject: '1' },
    })

    await routedWrapper.findAll('[data-testid="dashboard-quick-action"]')[1].trigger('click')
    expect(pushSpy).toHaveBeenCalledWith({
      path: '/app/mock-exam',
      query: { mode: 'simulation', subject: '1' },
    })

    // 3. Hides quickActions while streamingAdvice is true
    const streamingWrapper = mount(AgentDashboardResult, {
      props: { roleCode: 'STUDENT', result: v2Result, streamingAdvice: true },
      global: { stubs },
    })
    expect(streamingWrapper.find('[data-testid="dashboard-quick-actions"]').exists()).toBe(false)
  })

  it('renders one-click remind button on highlight cards with remindTarget and emits remind', async () => {
    const coachResult = {
      dashboard: {
        statusBadge: { level: 'WARNING', label: '有 1 名学员需重点提醒', headline: '林明科目二复考受阻' },
        metricCards: [{ key: 'student_total', label: '名下学员', value: '1', unit: '人', tone: 'info' }],
        chartSeries: [],
        highlights: [
          {
            title: '林明（科目二）',
            level: 'HIGH',
            levelLabel: '重点提醒',
            reason: '科目二实考已累计 3 次且未通过 2 次',
            action: '暂停盲目约考，一对一复盘失分点',
            actionRoute: { path: '/app/exam-reg', query: {}, label: '查看考场报考' },
            remindTarget: {
              targetType: 'STUDENT',
              targetId: 101,
              targetName: '林明',
              ruleCode: 'STUDENT_EXAM_REPEAT_FAIL',
              defaultTitle: '关于科目二复考提醒',
              defaultContent: '建议先暂停盲目约考并与教练复盘',
            },
          },
        ],
        plainActions: ['优先提醒林明复盘科目二失分点'],
        quickActions: [{ path: '/app/my-students', query: {}, label: '我的学员' }],
      },
    }

    const wrapper = mount(AgentDashboardResult, {
      props: { roleCode: 'COACH', result: coachResult },
      global: {
        stubs: {
          ...stubs,
          RemindDialog: {
            name: 'RemindDialog',
            props: ['open', 'target'],
            template: '<div data-stub-remind-dialog :data-open="String(open)" :data-target="target?.targetName || \'\'" />',
          },
        },
      },
    })

    const remindBtn = wrapper.get('[data-testid="highlight-remind-btn"]')
    expect(remindBtn.text()).toBe('发送提醒')
    await remindBtn.trigger('click')

    expect(wrapper.emitted('remind')[0][0]).toMatchObject({
      targetType: 'STUDENT',
      targetId: 101,
      targetName: '林明',
    })
    expect(wrapper.get('[data-stub-remind-dialog]').attributes('data-open')).toBe('true')
    expect(wrapper.get('[data-stub-remind-dialog]').attributes('data-target')).toBe('林明')

    const schoolWrapper = mount(AgentDashboardResult, {
      props: {
        roleCode: 'SCHOOL',
        result: {
          dashboard: {
            statusBadge: { level: 'WARNING', label: '1 名教练触发重点预警', headline: '王教练评分与复考需督导' },
            metricCards: [{ key: 'coach_total', label: '在职教练', value: '1', unit: '名', tone: 'info' }],
            chartSeries: [],
            highlights: [
              {
                title: '王教练',
                level: 'HIGH',
                levelLabel: '重点预警',
                reason: '学员评价均星 3.0 分，2 名学员科目二复考',
                action: '一对一复盘教学方法',
                actionRoute: { path: '/app/exam-reg', query: {}, label: '查看考场报考' },
                remindTarget: {
                  targetType: 'COACH',
                  targetId: 10,
                  targetName: '王教练',
                  ruleCode: 'COACH_LOW_RATING',
                  defaultTitle: '学员评价质量整改提醒',
                  defaultContent: '请及时复盘近期低星评价与科目二带教质量',
                },
              },
            ],
            plainActions: ['优先督导王教练整改'],
            quickActions: [{ path: '/app/users', query: {}, label: '账号与教练管理' }],
          },
        },
      },
      global: {
        stubs: {
          ...stubs,
          RemindDialog: {
            name: 'RemindDialog',
            props: ['open', 'target'],
            template: '<div data-stub-remind-dialog :data-open="String(open)" :data-target="target?.targetName || \'\'" />',
          },
        },
      },
    })
    const schoolRemindBtn = schoolWrapper.get('[data-testid="highlight-remind-btn"]')
    expect(schoolRemindBtn.text()).toBe('提醒教练整改')
    await schoolRemindBtn.trigger('click')
    expect(schoolWrapper.emitted('remind')[0][0]).toMatchObject({
      targetType: 'COACH',
      targetId: 10,
      targetName: '王教练',
    })
  })
})

import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'

import HighlightActionList from './HighlightActionList.vue'
import highlightActionListSource from './HighlightActionList.vue?raw'
import MetricCardStrip from './MetricCardStrip.vue'
import metricCardStripSource from './MetricCardStrip.vue?raw'
import RiskSegmentBar from './RiskSegmentBar.vue'
import riskSegmentBarSource from './RiskSegmentBar.vue?raw'
import SimpleBarChart from './SimpleBarChart.vue'
import simpleBarChartSource from './SimpleBarChart.vue?raw'
import StatusBannerCard from './StatusBannerCard.vue'
import statusBannerCardSource from './StatusBannerCard.vue?raw'
import {
  normalizeActionRoute,
  resolveRoleDashboard,
  resolveStudentDashboard,
  toAgentDashboardView,
} from './dashboardFallback'
import dashboardFallbackSource from './dashboardFallback.js?raw'

const FORBIDDEN_JARGON = [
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
]

describe('Dashboard component library guardrails (NFR-04-09, FR-04-11)', () => {
  it('imports zero external charting libraries across all dashboard modules', () => {
    const sources = [
      statusBannerCardSource,
      metricCardStripSource,
      simpleBarChartSource,
      riskSegmentBarSource,
      highlightActionListSource,
      dashboardFallbackSource,
    ]
    for (const source of sources) {
      expect(source).not.toMatch(/from\s+['"]echarts['"]/)
      expect(source).not.toMatch(/from\s+['"]chart\.js['"]/)
      expect(source).not.toMatch(/from\s+['"]d3['"]/)
      expect(source).not.toMatch(/from\s+['"]apexcharts['"]/)
      expect(source).not.toMatch(/from\s+['"]highcharts['"]/)
      expect(source).not.toMatch(/from\s+['"]plotly/)
    }
  })

  it('contains zero engineering jargon in dashboard component UI copy', () => {
    const sources = [
      statusBannerCardSource,
      metricCardStripSource,
      simpleBarChartSource,
      riskSegmentBarSource,
      highlightActionListSource,
      dashboardFallbackSource,
    ]
    for (const source of sources) {
      for (const word of FORBIDDEN_JARGON) {
        expect(source).not.toContain(word)
      }
    }
  })

  it('defines responsive mobile breakpoints for dashboard components', () => {
    for (const source of [
      statusBannerCardSource,
      metricCardStripSource,
      simpleBarChartSource,
      riskSegmentBarSource,
      highlightActionListSource,
    ]) {
      expect(source).toMatch(/@media\s*\(max-width:\s*768px\)/)
    }
  })
})

describe('StatusBannerCard.vue', () => {
  it('renders status badge, headline, and subtitle with explicit Chinese status text', () => {
    const wrapper = mount(StatusBannerCard, {
      props: {
        badge: {
          level: 'ATTENTION',
          label: '需要补强薄弱章节',
          headline: '科目一近30天平均分84分，优先攻克高速公路与标志标线错题',
        },
        subtitle: '统计范围：近 30 天 · 科目一',
        degraded: false,
      },
    })

    const banner = wrapper.get('[data-testid="dashboard-status-banner"]')
    expect(banner.attributes('data-level')).toBe('ATTENTION')
    expect(wrapper.get('[data-testid="status-banner-label"]').text()).toContain('需要补强薄弱章节')
    expect(wrapper.get('[data-testid="status-banner-headline"]').text()).toBe(
      '科目一近30天平均分84分，优先攻克高速公路与标志标线错题',
    )
    expect(wrapper.get('[data-testid="status-banner-subtitle"]').text()).toBe('统计范围：近 30 天 · 科目一')
    expect(wrapper.find('[data-testid="status-banner-degraded"]').exists()).toBe(false)
  })

  it('falls back to level-based Chinese labels and displays gentle degraded notice when degraded', () => {
    const cases = [
      ['GOOD', '良好'],
      ['ATTENTION', '需关注'],
      ['WARNING', '需尽快处理'],
      ['NO_DATA', '暂无数据'],
    ]

    for (const [level, expectedLabel] of cases) {
      const wrapper = mount(StatusBannerCard, {
        props: {
          badge: { level, headline: `状态结论-${level}` },
          degraded: level === 'WARNING',
        },
      })
      expect(wrapper.get('[data-testid="status-banner-label"]').text()).toBe(expectedLabel)
      expect(wrapper.find('[data-testid="status-banner-degraded"]').exists()).toBe(level === 'WARNING')
      if (level === 'WARNING') {
        expect(wrapper.get('[data-testid="status-banner-degraded"]').text()).toContain(
          '基于实时业务数据整理的基础概览',
        )
      }
    }
  })

  it('handles missing badge prop gracefully without throwing', () => {
    const wrapper = mount(StatusBannerCard)
    expect(wrapper.get('[data-testid="dashboard-status-banner"]').attributes('data-level')).toBe('NO_DATA')
    expect(wrapper.get('[data-testid="status-banner-label"]').text()).toBe('暂无数据')
  })
})

describe('MetricCardStrip.vue', () => {
  it('renders KPI cards with prominent value, unit, hint, and Chinese status text for warning/danger tones', () => {
    const wrapper = mount(MetricCardStrip, {
      props: {
        cards: [
          { key: 'exam_count', label: '模拟次数', value: '6', unit: '次', tone: 'info', hint: '近30天完成' },
          { key: 'avg_score', label: '近30天平均分', value: '84', unit: '分', tone: 'warning', hint: '距90分及格线差6分' },
          { key: 'wrong_count', label: '累计错题', value: '42', unit: '道', tone: 'danger', hint: '集中在2个章节' },
          { key: 'pass_rate', label: '通过率', value: '92', unit: '%', tone: 'good', hint: '稳定在及格线以上' },
        ],
      },
    })

    const strip = wrapper.get('[data-testid="dashboard-metric-strip"]')
    const cards = strip.findAll('[data-testid="dashboard-metric-card"]')
    expect(cards).toHaveLength(4)

    expect(cards[1].attributes('data-tone')).toBe('warning')
    expect(cards[1].get('[data-testid="metric-card-value"]').text()).toBe('84')
    expect(cards[1].text()).toContain('分')
    expect(cards[1].get('[data-testid="metric-card-hint"]').text()).toBe('距90分及格线差6分')
    expect(cards[1].get('[data-testid="metric-card-tone-label"]').text()).toBe('需关注')

    expect(cards[2].attributes('data-tone')).toBe('danger')
    expect(cards[2].get('[data-testid="metric-card-tone-label"]').text()).toBe('需尽快处理')

    expect(cards[3].attributes('data-tone')).toBe('good')
    expect(cards[3].get('[data-testid="metric-card-tone-label"]').text()).toBe('良好')
  })

  it('renders nothing when cards array is empty', () => {
    const wrapper = mount(MetricCardStrip, { props: { cards: [] } })
    expect(wrapper.find('[data-testid="dashboard-metric-strip"]').exists()).toBe(false)
  })

  it('supports 5-card student v2 desktop layout cleanly while preserving <= 4 card columns', () => {
    const fiveWrapper = mount(MetricCardStrip, {
      props: {
        cards: [
          { key: 'readiness', label: '备考就绪度', value: '查漏补缺', tone: 'warning' },
          { key: 'average_score', label: '模拟平均分', value: '84', unit: '分', tone: 'warning' },
          { key: 'pass_rate', label: '模拟通过率', value: '50', unit: '%', tone: 'danger' },
          { key: 'wrong_count', label: '积压错题', value: '23', unit: '题', tone: 'danger' },
          { key: 'daily_plan', label: '今日计划', value: '50', unit: '题', tone: 'info' },
        ],
      },
    })
    const strip = fiveWrapper.get('[data-testid="dashboard-metric-strip"]')
    expect(strip.findAll('[data-testid="dashboard-metric-card"]')).toHaveLength(5)
    expect(strip.attributes('style')).toContain('--metric-cols: 5')
    expect(strip.classes()).toContain('metric-strip--five')

    const fourWrapper = mount(MetricCardStrip, {
      props: {
        cards: [
          { key: 'a', label: 'A', value: '1' },
          { key: 'b', label: 'B', value: '2' },
          { key: 'c', label: 'C', value: '3' },
          { key: 'd', label: 'D', value: '4' },
        ],
      },
    })
    const fourStrip = fourWrapper.get('[data-testid="dashboard-metric-strip"]')
    expect(fourStrip.attributes('style')).toContain('--metric-cols: 4')
    expect(fourStrip.classes()).not.toContain('metric-strip--five')
  })
})

describe('SimpleBarChart.vue', () => {
  it('renders pure SVG bars with role="img", descriptive aria-label, exact values, and clamped/computed widths', () => {
    const wrapper = mount(SimpleBarChart, {
      props: {
        title: '错题集中章节',
        items: [
          { label: '高速公路', value: 19, unit: '题', ratio: 1.4, tone: 'danger' },
          { label: '标志标线', value: 10, unit: '题', tone: 'warning' },
          { label: '灯光使用', value: 0, unit: '题', ratio: -0.2, tone: 'neutral' },
        ],
      },
    })

    const chart = wrapper.get('[data-testid="dashboard-bar-chart"]')
    expect(chart.text()).toContain('错题集中章节')

    const rows = chart.findAll('[data-testid="bar-chart-row"]')
    expect(rows).toHaveLength(3)
    expect(rows[0].text()).toContain('高速公路')
    expect(rows[0].text()).toContain('19题')
    expect(rows[0].text()).toContain('重点')

    expect(rows[1].text()).toContain('标志标线')
    expect(rows[1].text()).toContain('10题')
    expect(rows[1].text()).toContain('需关注')

    const svgs = chart.findAll('svg')
    expect(svgs.length).toBeGreaterThanOrEqual(3)
    for (const svg of svgs) {
      expect(svg.attributes('role')).toBe('img')
      expect(svg.attributes('aria-label')).toContain('错题集中章节')
    }

    // ratio=1.4 clamped to 1 => full bar width 400 in viewBox 0 0 400 14
    const firstBar = rows[0].get('rect[data-testid="bar-fill"]')
    expect(Number(firstBar.attributes('width'))).toBe(400)

    // ratio missing => 10 / 19 ~= 0.526 => ~211
    const secondBar = rows[1].get('rect[data-testid="bar-fill"]')
    expect(Number(secondBar.attributes('width'))).toBeGreaterThan(200)
    expect(Number(secondBar.attributes('width'))).toBeLessThan(220)

    // ratio=-0.2 clamped to 0 => no fill bar or width 0
    expect(rows[2].find('rect[data-testid="bar-fill"]').exists()).toBe(false)
  })

  it('renders empty state cleanly when items are empty', () => {
    const wrapper = mount(SimpleBarChart, {
      props: { title: '错题集中章节', items: [], emptyText: '暂无薄弱章节数据' },
    })
    expect(wrapper.get('[data-testid="bar-chart-empty"]').text()).toBe('暂无薄弱章节数据')
  })

  it('allocates wider label track with tooltip for Chinese status labels + warning badges and normalizes percentage decimals in fallback', () => {
    const wrapper = mount(SimpleBarChart, {
      props: {
        title: '平台核心指标分布',
        items: [{ label: '报名状态：待处理', value: 17, unit: '条', tone: 'warning' }],
      },
    })
    const labelEl = wrapper.get('.bar-label')
    expect(labelEl.attributes('title')).toBe('报名状态：待处理')
    expect(simpleBarChartSource).toContain('minmax(120px, 210px)')

    const normalized = toAgentDashboardView({
      dashboard: {
        statusBadge: { level: 'ATTENTION', headline: '概览' },
        metricCards: [
          { key: 'rate', label: '模拟通过率', value: '42.8571428571%', tone: 'warning' },
          { key: 'avg', label: '模拟平均分', value: '86.5714285714', unit: '分', tone: 'warning' },
        ],
      },
    }, 'STUDENT')
    expect(normalized.metricCards[0].value).toBe('42.86%')
    expect(normalized.metricCards[1].value).toBe('86.57')
  })
})

describe('RiskSegmentBar.vue', () => {
  it('renders pure CSS 3-segment proportional bar with role="img", aria-label, and accessible legend', () => {
    const wrapper = mount(RiskSegmentBar, {
      props: {
        title: '学员风险分布',
        items: [
          { label: '高风险', value: 1, unit: '人', tone: 'danger' },
          { label: '需关注', value: 4, unit: '人', tone: 'warning' },
          { label: '状态良好', value: 15, unit: '人', tone: 'good' },
        ],
      },
    })

    const bar = wrapper.get('[data-testid="dashboard-risk-bar"]')
    const track = bar.get('[data-testid="risk-bar-track"]')
    expect(track.attributes('role')).toBe('img')
    expect(track.attributes('aria-label')).toContain('学员风险分布')
    expect(track.attributes('aria-label')).toContain('高风险')
    expect(track.attributes('aria-label')).toContain('1人')

    const segments = bar.findAll('[data-testid="risk-bar-segment"]')
    expect(segments).toHaveLength(3)
    expect(segments[0].attributes('data-tone')).toBe('danger')
    expect(segments[1].attributes('data-tone')).toBe('warning')
    expect(segments[2].attributes('data-tone')).toBe('good')

    const legend = bar.get('[data-testid="risk-bar-legend"]')
    expect(legend.text()).toContain('高风险')
    expect(legend.text()).toContain('1人')
    expect(legend.text()).toContain('5%')
    expect(legend.text()).toContain('需关注')
    expect(legend.text()).toContain('4人')
    expect(legend.text()).toContain('20%')
    expect(legend.text()).toContain('状态良好')
    expect(legend.text()).toContain('15人')
    expect(legend.text()).toContain('75%')
  })

  it('renders empty state when items are empty or all zero', () => {
    const wrapper = mount(RiskSegmentBar, {
      props: {
        items: [
          { label: '高风险', value: 0, unit: '人', tone: 'danger' },
          { label: '状态良好', value: 0, unit: '人', tone: 'good' },
        ],
      },
    })
    expect(wrapper.get('[data-testid="risk-bar-empty"]').text()).toBe('暂无分布数据')
  })
})

describe('HighlightActionList.vue', () => {
  const sampleHighlights = [
    { title: '张三', level: 'HIGH', levelLabel: '重点关注', reason: '最近一次模考56分', action: '本周电话回访' },
    { title: '李四', level: 'HIGH', reason: '14天未预约练车', action: '协助安排约车' },
    { title: '王五', level: 'MEDIUM', levelLabel: '建议关注', reason: '科目二倒库通过率偏低', action: '增加基础练习' },
    { title: '赵六', level: 'MEDIUM', reason: '错题集中于标志标线', action: '推送专项练习' },
    { title: '钱七', level: 'LOW', reason: '进度正常', action: '保持每周练习节奏' },
  ]

  it('limits initial highlights, expands/collapses overflow, caps plain actions to 3, and collapses full report by default', async () => {
    const wrapper = mount(HighlightActionList, {
      props: {
        highlights: sampleHighlights,
        initialVisibleCount: 3,
        plainActions: [
          '先电话回访张三和李四',
          '为王五安排倒库专项课',
          '检查本周约车空余时段',
          '第四条不应展示在精简清单中',
        ],
        delivery: '## 一、教学总览\n\n本周重点跟进 2 名高风险学员。',
      },
    })

    // Initially shows top 3
    expect(wrapper.findAll('[data-testid="dashboard-highlight-card"]')).toHaveLength(3)
    expect(wrapper.findAll('[data-testid="dashboard-highlight-card"]')[1].text()).toContain('重点关注')

    // Toggle expand
    const toggleBtn = wrapper.get('[data-testid="highlights-toggle-more"]')
    expect(toggleBtn.text()).toContain('2')
    await toggleBtn.trigger('click')
    expect(wrapper.findAll('[data-testid="dashboard-highlight-card"]')).toHaveLength(5)
    expect(toggleBtn.text()).toContain('收起')

    // Toggle collapse
    await toggleBtn.trigger('click')
    expect(wrapper.findAll('[data-testid="dashboard-highlight-card"]')).toHaveLength(3)

    // Plain actions capped at 3
    const actionsBox = wrapper.get('[data-testid="dashboard-plain-actions"]')
    expect(actionsBox.findAll('li')).toHaveLength(3)
    expect(actionsBox.text()).not.toContain('第四条不应展示在精简清单中')

    // Full report disclosure collapsed by default and contains AgentDelivery
    const details = wrapper.get('[data-testid="dashboard-full-report"]')
    expect(details.attributes('open')).toBeUndefined()
    expect(details.get('summary').text()).toBe('查看完整分析说明')
    expect(details.find('[data-testid="agent-delivery"]').exists()).toBe(true)
    expect(details.text()).toContain('本周重点跟进 2 名高风险学员')
  })

  it('hides full report disclosure when delivery is blank and supports defaultDeliveryOpen', () => {
    const emptyWrapper = mount(HighlightActionList, {
      props: { highlights: [], plainActions: ['完成1套科目一模拟'], delivery: '   ' },
    })
    expect(emptyWrapper.find('[data-testid="dashboard-full-report"]').exists()).toBe(false)

    const openWrapper = mount(HighlightActionList, {
      props: { delivery: '详细说明正文', defaultDeliveryOpen: true },
    })
    expect(openWrapper.get('[data-testid="dashboard-full-report"]').attributes('open')).toBeDefined()
  })

  it('renders allowlisted highlight actionRoute button, emits navigate, and strips disallowed routes', async () => {
    const wrapper = mount(HighlightActionList, {
      props: {
        highlights: [
          {
            title: '交通标志',
            level: 'HIGH',
            reason: '错题 8 题',
            action: '优先复练',
            actionRoute: {
              path: '/app/wrong-book',
              query: { subject: '1', chapter: '交通标志', evil: 'drop-me' },
              label: '去练该章错题',
            },
          },
          {
            title: '安全行车',
            level: 'MEDIUM',
            reason: '错题 4 题',
            actionRoute: {
              path: '/app/mock-exam',
              query: { subject: '1', mode: 'wrong-book' },
            },
          },
          {
            title: '非法路径测试',
            level: 'LOW',
            reason: '不应显示按钮',
            actionRoute: {
              path: '/app/agent-models',
              query: {},
              label: '越权菜单',
            },
          },
          {
            title: '脚本注入测试',
            level: 'LOW',
            reason: '不应显示按钮',
            actionRoute: {
              path: 'javascript:alert(1)',
              label: '恶意链接',
            },
          },
        ],
      },
    })

    const buttons = wrapper.findAll('[data-testid="highlight-action-route"]')
    expect(buttons).toHaveLength(2)
    expect(buttons[0].text()).toBe('去练该章错题')
    expect(buttons[1].text()).toBe('去练习')

    await buttons[0].trigger('click')
    expect(wrapper.emitted('navigate')).toHaveLength(1)
    expect(wrapper.emitted('navigate')[0][0]).toEqual({
      path: '/app/wrong-book',
      query: { chapter: '交通标志', subject: '1' },
      label: '去练该章错题',
    })
  })
})

describe('dashboardFallback.js (AC-04-12)', () => {
  it('passes through backend BusinessDashboardView verbatim while capping plainActions to 3', () => {
    const backendDashboard = {
      statusBadge: {
        level: 'ATTENTION',
        label: '需要补强薄弱章节',
        headline: '科目一近30天平均分84分，优先攻克高速公路与标志标线错题',
      },
      metricCards: [
        { key: 'avg_score', label: '近30天平均分', value: '84', unit: '分', tone: 'warning', hint: '距90分及格线差6分' },
      ],
      chartSeries: [
        {
          type: 'horizontal-bar',
          title: '错题集中章节',
          items: [{ label: '高速公路', value: 19, unit: '题', ratio: 0.45, tone: 'danger' }],
        },
      ],
      highlights: [
        { title: '高速公路', level: 'HIGH', levelLabel: '重点攻克', reason: '错题19道', action: '先刷完错题' },
      ],
      plainActions: ['动作1', '动作2', '动作3', '动作4'],
    }

    const studentResolved = resolveStudentDashboard({ dashboard: backendDashboard, averageScore: 50 })
    expect(studentResolved.statusBadge).toEqual(backendDashboard.statusBadge)
    expect(studentResolved.metricCards).toEqual(backendDashboard.metricCards)
    expect(studentResolved.chartSeries).toEqual(backendDashboard.chartSeries)
    expect(studentResolved.highlights).toEqual(backendDashboard.highlights)
    expect(studentResolved.plainActions).toEqual(['动作1', '动作2', '动作3'])

    const roleResolved = resolveRoleDashboard({ dashboard: backendDashboard }, 'COACH')
    expect(roleResolved.metricCards[0].value).toBe('84')
    expect(roleResolved.plainActions).toHaveLength(3)
  })

  it('deterministically builds fallback dashboard for legacy student runs without dashboard field', () => {
    const legacyStudent = {
      subject: 1,
      examCount: 5,
      averageScore: 82.5,
      latestScore: 88,
      passRate: 60,
      wrongQuestionCount: 24,
      trend: '稳步上升',
      weakChapters: ['高速公路', '交通信号'],
      degraded: false,
    }

    const view = resolveStudentDashboard(legacyStudent)
    expect(view.statusBadge.level).toBe('ATTENTION')
    expect(view.statusBadge.headline).toContain('82.5')
    expect(view.metricCards).toHaveLength(4)
    expect(view.metricCards.find((c) => c.key === 'exam_count').value).toBe('5')
    expect(view.metricCards.find((c) => c.key === 'avg_score').value).toBe('82.5')
    expect(view.metricCards.find((c) => c.key === 'pass_rate').value).toBe('60')
    expect(view.metricCards.find((c) => c.key === 'wrong_count').value).toBe('24')
    expect(view.highlights.map((h) => h.title)).toEqual(['高速公路', '交通信号'])
    expect(view.plainActions.length).toBeGreaterThan(0)
    expect(view.plainActions.length).toBeLessThanOrEqual(3)
  })

  it('builds NO_DATA fallback for legacy student runs with zero records', () => {
    const emptyStudent = {
      examCount: 0,
      averageScore: null,
      passRate: null,
      wrongQuestionCount: 0,
      weakChapters: [],
      baseline: true,
    }
    const view = resolveStudentDashboard(emptyStudent)
    expect(view.statusBadge.level).toBe('NO_DATA')
    expect(view.plainActions.length).toBeGreaterThan(0)
  })

  it('deterministically builds fallback dashboard for legacy COACH, SCHOOL, ADMIN, and NO_DATA role runs', () => {
    const legacyCoach = {
      resultState: 'OK',
      situation: {
        status: 'RISK',
        headline: '有2名学员近期模考未通过且久未练车',
        nextActions: ['电话联系高风险学员', '安排周末补训'],
      },
      priorities: [
        { displayName: '张三', priority: 'HIGH', evidence: ['最近模考56分'], recommendation: '本周回访' },
        { displayName: '李四', priority: 'MEDIUM', basis: '10天未约车', suggestion: '提醒预约' },
      ],
      facts: {
        studentRisks: [{ displayName: '张三' }, { displayName: '李四' }],
        theoryPractice: [{ displayName: '张三', attempts: 3 }],
      },
      actions: ['优先联系张三安排补训', '提醒李四预约实操课'],
    }

    const coachView = resolveRoleDashboard(legacyCoach, 'COACH')
    expect(coachView.statusBadge.level).toBe('WARNING')
    expect(coachView.statusBadge.headline).toContain('2名学员')
    expect(coachView.chartSeries.some((s) => s.type === 'risk-segment')).toBe(true)
    expect(coachView.highlights).toHaveLength(2)
    expect(coachView.highlights[0].title).toBe('张三')
    expect(coachView.plainActions).toEqual(['优先联系张三安排补训', '提醒李四预约实操课'])

    const legacySchool = {
      resultState: 'PARTIAL',
      degraded: true,
      situation: { status: 'ATTENTION', headline: '部分教练近期带教负荷偏高' },
      facts: {
        coachLoads: [
          { displayName: '王教练', studentCount: 18 },
          { displayName: '陈教练', studentCount: 9 },
        ],
        coachReviews: [{ displayName: '王教练', reviewCount: 12 }],
      },
      priorities: [{ displayName: '王教练', priority: 'HIGH', basis: '名下学员18人', recommendation: '均衡分流' }],
    }
    const schoolView = resolveRoleDashboard(legacySchool, 'SCHOOL')
    expect(schoolView.statusBadge.level).toBe('ATTENTION')
    expect(schoolView.chartSeries.some((s) => s.type === 'horizontal-bar')).toBe(true)
    expect(schoolView.metricCards.length).toBeGreaterThan(0)

    const legacyAdmin = {
      resultState: 'OK',
      situation: {
        status: 'HEALTHY',
        headline: '平台整体报名与审批运行平稳',
        nextActions: ['持续关注滞留报名项'],
      },
      facts: {
        aggregates: [
          { category: 'enrollment_status', value: 'APPROVED', count: 42 },
          { category: 'enrollment_status', value: 'PENDING', count: 6 },
        ],
      },
      priorities: [],
    }
    const adminView = resolveRoleDashboard(legacyAdmin, 'ADMIN')
    expect(adminView.statusBadge.level).toBe('GOOD')
    expect(adminView.chartSeries).toHaveLength(1)
    expect(adminView.chartSeries[0].type).toBe('horizontal-bar')
    expect(adminView.chartSeries[0].items[0].value).toBe(42)
    expect(adminView.plainActions).toEqual(['持续关注滞留报名项'])

    const legacyNoData = {
      resultState: 'NO_DATA',
      situation: { status: 'NO_DATA', headline: '近30天暂无业务记录' },
    }
    const noDataView = resolveRoleDashboard(legacyNoData, 'ADMIN')
    expect(noDataView.statusBadge.level).toBe('NO_DATA')
    expect(noDataView.metricCards).toEqual([])
    expect(noDataView.highlights).toEqual([])
    expect(noDataView.plainActions.length).toBeGreaterThan(0)
  })

  it('toAgentDashboardView normalizes Stage 4+ dashboard, legacy student/role DTOs, and AiAgentRunDetail history rows uniformly', () => {
    const studentFromRunDetail = toAgentDashboardView({
      id: 101,
      agentType: 'STUDENT_DRIVING',
      status: 'SUCCEEDED',
      degraded: false,
      result: {
        subject: 1,
        examCount: 4,
        averageScore: 86,
        passRate: 75,
        wrongQuestionCount: 10,
        weakChapters: ['交通标志'],
      },
    })
    expect(studentFromRunDetail.statusBadge.level).toBe('ATTENTION')
    expect(studentFromRunDetail.metricCards.find((c) => c.key === 'avg_score')?.value).toBe('86')
    expect(studentFromRunDetail.highlights[0].title).toBe('交通标志')

    const coachFromRunDetail = toAgentDashboardView({
      id: 102,
      agentType: 'COACH_TEACHING',
      status: 'SUCCEEDED',
      result: {
        resultState: 'ANALYZED',
        dashboard: {
          statusBadge: { level: 'GOOD', label: '带教平稳', headline: '全部学员状态稳定' },
          metricCards: [{ key: 'total', label: '在培学员', value: '8', unit: '人', tone: 'good' }],
          chartSeries: [],
          highlights: [],
          plainActions: ['保持现有练车频次'],
        },
      },
    })
    expect(coachFromRunDetail.statusBadge.level).toBe('GOOD')
    expect(coachFromRunDetail.metricCards[0].value).toBe('8')
    expect(coachFromRunDetail.plainActions).toEqual(['保持现有练车频次'])

    const emptyLegacyHistory = toAgentDashboardView({
      id: 103,
      agentType: 'SCHOOL_OPERATION',
      status: 'SUCCEEDED',
      summary: '历史驾校概览摘要',
      result: null,
    }, 'SCHOOL')
    expect(emptyLegacyHistory.statusBadge.headline).toContain('历史驾校概览摘要')

    const failedHistory = toAgentDashboardView({
      id: 104,
      agentType: 'ADMIN_GOVERNANCE',
      status: 'FAILED',
      errorMessage: '模型服务暂时不可用',
      result: null,
    }, 'ADMIN')
    expect(failedHistory.statusBadge.level).toBe('WARNING')
    expect(failedHistory.statusBadge.headline).toContain('模型服务暂时不可用')

    const flatNoDataRole = toAgentDashboardView({ status: 'NO_DATA', summary: '近期无带教数据' }, 'COACH')
    expect(flatNoDataRole.statusBadge.level).toBe('NO_DATA')
    expect(flatNoDataRole.statusBadge.headline).toBe('近期无带教数据')

    const flatFailedRole = toAgentDashboardView({ status: 'FAILED', errorMessage: '上游超时' }, 'SCHOOL')
    expect(flatFailedRole.statusBadge.level).toBe('WARNING')
    expect(flatFailedRole.statusBadge.label).toBe('分析未完成')
    expect(flatFailedRole.statusBadge.headline).toBe('上游超时')

    const flatFailedStudent = toAgentDashboardView({ status: 'FAILED', errorMessage: '模型繁忙' }, 'STUDENT')
    expect(flatFailedStudent.statusBadge.level).toBe('WARNING')
    expect(flatFailedStudent.statusBadge.label).toBe('分析未完成')
    expect(flatFailedStudent.statusBadge.headline).toBe('模型繁忙')

    const emptyResultNoDataStudent = toAgentDashboardView({
      id: 105,
      agentType: 'STUDENT_DRIVING',
      status: 'NO_DATA',
      summary: '近7天暂无模拟考试记录',
      result: {},
    }, 'STUDENT')
    expect(emptyResultNoDataStudent.statusBadge.level).toBe('NO_DATA')
    expect(emptyResultNoDataStudent.statusBadge.headline).toBe('近7天暂无模拟考试记录')
    expect(emptyResultNoDataStudent.quickActions).toEqual([])
  })

  it('normalizeActionRoute enforces path & query key allowlists and rejects unsafe routes', () => {
    expect(
      normalizeActionRoute({
        path: '/app/wrong-book',
        query: { subject: '1', chapter: '交通标志', injected: 'x', empty: '   ' },
        label: '去练该章错题',
      }),
    ).toEqual({
      path: '/app/wrong-book',
      query: { chapter: '交通标志', subject: '1' },
      label: '去练该章错题',
    })

    expect(
      normalizeActionRoute({
        path: '/app/mock-exam',
        query: { subject: 1, mode: 'smart-drill', count: 20, chapter: '交通标志' },
        label: '按今日方案 AI 靶向开练',
      }),
    ).toEqual({
      path: '/app/mock-exam',
      query: { chapter: '交通标志', count: '20', mode: 'smart-drill', subject: '1' },
      label: '按今日方案 AI 靶向开练',
    })

    // Non-primitive query values (objects, arrays, booleans, NaN) must be dropped
    expect(
      normalizeActionRoute({
        path: '/app/wrong-book',
        query: { subject: 4, chapter: { nested: 'bad' }, mode: ['arr'] },
        label: '仅保留基本类型参数',
      }),
    ).toEqual({
      path: '/app/wrong-book',
      query: { subject: '4' },
      label: '仅保留基本类型参数',
    })

    expect(normalizeActionRoute({ path: '/app/agent-models', query: {}, label: '模型管理' })).toBeNull()
    expect(normalizeActionRoute({ path: 'javascript:alert(1)', label: 'XSS' })).toBeNull()
    expect(normalizeActionRoute({ path: 'https://evil.example/app/mock-exam', label: '外链' })).toBeNull()
    expect(normalizeActionRoute(null)).toBeNull()
  })

  it('preserves line-trend reference props, sanitized highlight actionRoute, and deduplicated quickActions (max 3)', () => {
    const view = resolveStudentDashboard({
      dashboard: {
        statusBadge: { level: 'ATTENTION', label: '冲刺查漏', headline: '距考 7 天' },
        metricCards: [{ key: 'daily_plan', label: '今日计划', value: '50', unit: '题', tone: 'info' }],
        chartSeries: [
          {
            type: 'line-trend',
            title: '近期模拟成绩走势',
            referenceValue: 90,
            referenceLabel: '及格线 90 分',
            items: [
              { label: '12-10', value: 84, unit: '分', tone: 'warning' },
              { label: '12-12', value: 92, unit: '分', tone: 'good' },
            ],
          },
        ],
        highlights: [
          {
            title: '交通标志',
            level: 'HIGH',
            reason: '错题 8 题',
            action: '先刷错题',
            actionRoute: { path: '/app/wrong-book', query: { subject: '1', chapter: '交通标志', bad: '1' }, label: '去练该章错题' },
          },
          {
            title: '越权测试',
            level: 'LOW',
            reason: '丢弃非法路由',
            actionRoute: { path: '/app/agent-models', query: {}, label: '越权' },
          },
        ],
        plainActions: ['今日练 50 题'],
        quickActions: [
          { path: '/app/mock-exam', query: { subject: '1', mode: 'wrong-book' }, label: '开始错题巩固' },
          { path: '/app/mock-exam', query: { mode: 'wrong-book', subject: '1' }, label: '重复去重' },
          { path: '/app/agent-models', query: {}, label: '越权拦截' },
          { path: '/app/mock-exam', query: { subject: '1', mode: 'simulation' }, label: '开始全真模拟' },
          { path: '/app/exam-reg', query: {}, label: '查看考场报考' },
          { path: '/app/appointments', query: {}, label: '超出3项截断' },
        ],
      },
    })

    expect(view.chartSeries[0].referenceValue).toBe(90)
    expect(view.chartSeries[0].referenceLabel).toBe('及格线 90 分')
    expect(view.highlights[0].actionRoute).toEqual({
      path: '/app/wrong-book',
      query: { chapter: '交通标志', subject: '1' },
      label: '去练该章错题',
    })
    expect(view.highlights[1].actionRoute).toBeUndefined()
    expect(view.quickActions).toEqual([
      { path: '/app/mock-exam', query: { mode: 'wrong-book', subject: '1' }, label: '开始错题巩固' },
      { path: '/app/mock-exam', query: { mode: 'simulation', subject: '1' }, label: '开始全真模拟' },
      { path: '/app/exam-reg', query: {}, label: '查看考场报考' },
    ])
  })
})

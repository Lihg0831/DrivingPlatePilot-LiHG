import { enableAutoUnmount, mount } from '@vue/test-utils'
import { afterEach, describe, expect, it } from 'vitest'

import ExamQuestion from '@/components/mock/ExamQuestion.vue'
import ExamAnswerSheet from '@/components/mock/ExamAnswerSheet.vue'
import AgentDashboardResult from '@/components/ai/dashboard/AgentDashboardResult.vue'
import SimplifiedFlowGraph from '@/components/ai/diagnostics/SimplifiedFlowGraph.vue'
import { renderSafeMarkdown } from '@/features/agent/safeMarkdown'

enableAutoUnmount(afterEach)

describe('Five-role UX P0-P3 polish regressions', () => {
  it('UX-P0-01 & UX-P0-02 & UX-P2-04: ExamQuestion supports qType/qtype multi-select checkboxes, A-D single-choice labels, and missing-image notice', () => {
    const multi = mount(ExamQuestion, {
      props: {
        question: {
          id: 901,
          qtype: 3,
          chapter: '安全文明',
          title: '如图中所示，夜间行车遇到以下哪些情况需要减速？',
          optionA: '前方急弯',
          optionB: '通过人行横道',
          optionC: '通过拱桥',
          optionD: '窄路会车',
          imageUrl: null,
        },
        index: 0,
        total: 10,
        answer: 'AB',
      },
    })

    expect(multi.findAll('input[type="checkbox"]')).toHaveLength(4)
    expect(multi.find('[data-testid="question-image-missing-notice"]').exists()).toBe(true)

    const contextStem = mount(ExamQuestion, {
      props: {
        question: {
          id: 903,
          qType: 2,
          chapter: '交通标志',
          title: '隧道上方标志表示限制高度3.5米。',
          imageUrl: null,
        },
        index: 0,
        total: 10,
        answer: '',
      },
    })
    expect(contextStem.find('[data-testid="question-image-missing-notice"]').exists()).toBe(true)

    const situationStem = mount(ExamQuestion, {
      props: {
        question: {
          id: 904,
          qType: 1,
          chapter: '安全驾驶',
          title: '驾驶机动车在这种情况下正确的做法是什么？',
          optionA: '减速慢行',
          optionB: '加速通过',
          imageUrl: null,
        },
        index: 0,
        total: 10,
        answer: '',
      },
    })
    expect(situationStem.find('[data-testid="question-image-missing-notice"]').exists()).toBe(true)

    const single = mount(ExamQuestion, {
      props: {
        question: {
          id: 902,
          qType: 1,
          chapter: '交通信号',
          title: '红灯亮时车辆应当如何通行？',
          optionA: '停车等待',
          optionB: '加速通过',
          optionC: '鸣笛通过',
          optionD: '左转绕行',
        },
        index: 1,
        total: 10,
        answer: '',
      },
    })

    expect(single.findAll('input[type="radio"]')).toHaveLength(4)
    expect(single.text()).toContain('A. 停车等待')
    expect(single.text()).toContain('B. 加速通过')
    expect(single.find('[data-testid="question-image-missing-notice"]').exists()).toBe(false)
  })

  it('UX-P1-05: ExamAnswerSheet distinguishes green correct vs red wrong feedback states', () => {
    const wrapper = mount(ExamAnswerSheet, {
      props: {
        questions: [
          { id: 1, title: 'Q1' },
          { id: 2, title: 'Q2' },
        ],
        answers: { 1: 'A', 2: 'B' },
        feedbackByQuestion: {
          1: { correct: true },
          2: { correct: false },
        },
        currentIndex: 0,
      },
    })

    const buttons = wrapper.findAll('.question-grid button')
    expect(buttons[0].classes()).toContain('feedback-correct')
    expect(buttons[1].classes()).toContain('feedback-wrong')
    expect(wrapper.get('.sheet-legend').text()).toContain('答对')
    expect(wrapper.get('.sheet-legend').text()).toContain('答错')
  })

  it('UX-P1-11: AgentDashboardResult uses role-specific quick actions labels instead of student 立即去练', () => {
    const schoolWrapper = mount(AgentDashboardResult, {
      props: {
        roleCode: 'SCHOOL',
        result: {
          dashboard: {
            statusBadge: { level: 'GOOD', label: '运行平稳', headline: '整体平稳' },
            metricCards: [{ key: 'c', label: '教练', value: '5', unit: '名', tone: 'info' }],
            chartSeries: [],
            highlights: [],
            plainActions: ['常规巡检'],
            quickActions: [{ path: '/app/users', query: {}, label: '账号与教练管理' }],
          },
        },
      },
    })

    const quickBar = schoolWrapper.get('[data-testid="dashboard-quick-actions"]')
    expect(quickBar.text()).toContain('运营快捷入口')
    expect(quickBar.text()).not.toContain('立即去练')
  })

  it('UX-P2-13: SimplifiedFlowGraph wraps 8 nodes into 2 rows (4x2) to prevent 1280px horizontal clipping', () => {
    const spans = Array.from({ length: 8 }, (_, idx) => ({
      id: `span-${idx + 1}`,
      spanType: idx === 7 ? 'AUTHOR' : 'TOOL',
      toolName: `tool_${idx + 1}`,
      status: 'SUCCEEDED',
      durationMs: 120,
      summary: `阶段 ${idx + 1}`,
    }))

    const wrapper = mount(SimplifiedFlowGraph, {
      props: { spans },
    })

    expect(wrapper.findAll('[data-testid="flow-node"]')).toHaveLength(8)
    const svg = wrapper.get('svg.flow-svg')
    const [, , vbW, vbH] = svg.attributes('viewBox').split(' ').map(Number)
    expect(vbW).toBeLessThanOrEqual(720)
    expect(vbH).toBeGreaterThan(120)
  })

  it('UX-P1-04: renderSafeMarkdown preserves ordered list starting number and bold with inner star', () => {
    const html = renderSafeMarkdown('1. 第一项\n\n2. 第二项\n\n**注意*重点*内容**')
    expect(html).toContain('<ol start="2">')
    expect(html).toContain('<strong>注意*重点*内容</strong>')
  })
})

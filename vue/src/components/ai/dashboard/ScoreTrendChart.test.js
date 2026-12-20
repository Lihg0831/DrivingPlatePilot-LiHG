import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'

import ScoreTrendChart from './ScoreTrendChart.vue'
import scoreTrendChartSource from './ScoreTrendChart.vue?raw'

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

describe('ScoreTrendChart.vue', () => {
  it('uses pure SVG/CSS with zero external charting libraries, zero jargon, and mobile media breakpoint', () => {
    expect(scoreTrendChartSource).not.toMatch(/from\s+['"](?:echarts|chart\.js|d3|apexcharts|highcharts|plotly)/)
    expect(scoreTrendChartSource).toMatch(/@media\s*\(max-width:\s*768px\)/)
    for (const term of FORBIDDEN_JARGON) {
      expect(scoreTrendChartSource).not.toContain(term)
    }
  })

  it('renders pure SVG polyline, tone-styled points, 90-point dashed reference line, and accessible aria-label', () => {
    const wrapper = mount(ScoreTrendChart, {
      props: {
        title: '近期模拟成绩走势',
        referenceValue: 90,
        referenceLabel: '及格线 90 分',
        items: [
          { label: '12-01', value: 74, unit: '分', tone: 'danger' },
          { label: '12-05', value: 84, unit: '分', tone: 'warning' },
          { label: '12-10', value: 92, unit: '分', tone: 'good' },
          { label: '12-15', value: 96, unit: '分', tone: 'good' },
        ],
      },
    })

    const card = wrapper.get('[data-testid="dashboard-trend-chart"]')
    expect(card.text()).toContain('近期模拟成绩走势')
    expect(card.find('[data-testid="trend-chart-empty"]').exists()).toBe(false)
    expect(wrapper.findAll('[id]')).toHaveLength(0)

    const svg = card.get('svg')
    expect(svg.attributes('viewBox')).toBe('0 0 440 150')
    expect(svg.attributes('role')).toBe('img')
    expect(svg.attributes('aria-label')).toContain('近期模拟成绩走势')
    expect(svg.attributes('aria-label')).toContain('12-01')
    expect(svg.attributes('aria-label')).toContain('74分')
    expect(svg.attributes('aria-label')).toContain('96分')
    expect(svg.attributes('aria-label')).toContain('及格线 90 分')

    const refLine = card.get('[data-testid="trend-reference-line"]')
    expect(refLine.attributes('stroke-dasharray')).toBeTruthy()
    expect(card.text()).toContain('及格线 90 分')
    const refLabel = card.get('[data-testid="trend-reference-label"]')
    expect(refLabel.attributes('text-anchor')).toBe('start')
    expect(Number(refLabel.attributes('x'))).toBeLessThan(60)

    const polyline = card.get('[data-testid="trend-polyline"]')
    const pointPairs = polyline.attributes('points').trim().split(/\s+/)
    expect(pointPairs).toHaveLength(4)

    const circles = card.findAll('[data-testid="trend-point"]')
    expect(circles).toHaveLength(4)
    expect(circles[0].attributes('data-tone')).toBe('danger')
    expect(circles[1].attributes('data-tone')).toBe('warning')
    expect(circles[2].attributes('data-tone')).toBe('good')
    expect(circles[3].attributes('data-tone')).toBe('good')

    // Higher score sits higher (smaller cy) than lower score
    expect(Number(circles[3].attributes('cy'))).toBeLessThan(Number(circles[0].attributes('cy')))
    // X coordinates progress monotonically left-to-right
    expect(Number(circles[0].attributes('cx'))).toBeLessThan(Number(circles[3].attributes('cx')))
    // 90-point reference line lies between score 84 and score 92
    const refY = Number(refLine.attributes('y1'))
    expect(refY).toBeLessThan(Number(circles[1].attributes('cy')))
    expect(refY).toBeGreaterThan(Number(circles[2].attributes('cy')))
  })

  it('derives score tones automatically when tone prop is omitted or generic info', () => {
    const wrapper = mount(ScoreTrendChart, {
      props: {
        items: [
          { label: '第1次', value: 72 },
          { label: '第2次', value: 85, tone: 'info' },
          { label: '第3次', value: 90 },
        ],
      },
    })

    const circles = wrapper.findAll('[data-testid="trend-point"]')
    expect(circles).toHaveLength(3)
    expect(circles[0].attributes('data-tone')).toBe('danger')
    expect(circles[1].attributes('data-tone')).toBe('warning')
    expect(circles[2].attributes('data-tone')).toBe('good')
  })

  it('expands Y-axis floor cleanly for very low scores while keeping 90-point line visible', () => {
    const wrapper = mount(ScoreTrendChart, {
      props: {
        items: [
          { label: '第1次', value: 35, unit: '分' },
          { label: '第2次', value: 95, unit: '分' },
        ],
      },
    })

    const circles = wrapper.findAll('[data-testid="trend-point"]')
    const lowY = Number(circles[0].attributes('cy'))
    const highY = Number(circles[1].attributes('cy'))
    const refY = Number(wrapper.get('[data-testid="trend-reference-line"]').attributes('y1'))

    expect(lowY).toBeGreaterThan(highY)
    expect(lowY).toBeLessThanOrEqual(130)
    expect(refY).toBeGreaterThan(highY)
    expect(refY).toBeLessThan(lowY)
  })

  it('renders empty state when fewer than 2 valid numeric points are provided', () => {
    const singlePoint = mount(ScoreTrendChart, {
      props: {
        items: [{ label: '12-10', value: 88, unit: '分' }],
      },
    })
    expect(singlePoint.find('svg').exists()).toBe(false)
    expect(singlePoint.get('[data-testid="trend-chart-empty"]').text()).toBe(
      '完成 2 次及以上模拟考试后展示成绩趋势',
    )

    const invalidItems = mount(ScoreTrendChart, {
      props: {
        items: [
          { label: '12-10', value: 'NaN' },
          { label: '12-11', value: null },
        ],
        emptyText: '暂无趋势样本',
      },
    })
    expect(invalidItems.find('svg').exists()).toBe(false)
    expect(invalidItems.get('[data-testid="trend-chart-empty"]').text()).toBe('暂无趋势样本')
  })
})

import { readFileSync } from 'node:fs'
import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import ReviewTrendChart from './ReviewTrendChart.vue'

const sampleTrend = {
  type: 'review_trend',
  title: '近 90 天学员评价趋势',
  scopeLabel: '全平台公开评价',
  windowDays: 90,
  totalReviews: 14,
  avgSchoolStars: 4.71,
  avgCoachStars: 4.86,
  positiveRatePct: 92.86,
  lowStarCount: 1,
  starDistribution: [
    { stars: 5, count: 10, ratioPct: 71.43 },
    { stars: 4, count: 3, ratioPct: 21.43 },
    { stars: 3, count: 0, ratioPct: 0 },
    { stars: 2, count: 1, ratioPct: 7.14 },
    { stars: 1, count: 0, ratioPct: 0 },
  ],
  points: [
    { label: '10-09', reviewCount: 2, avgSchoolStars: 4.5, avgCoachStars: 4.5, positiveRatePct: 100 },
    { label: '10-24', reviewCount: 0, avgSchoolStars: 0, avgCoachStars: 0, positiveRatePct: 0 },
    { label: '11-08', reviewCount: 4, avgSchoolStars: 4.75, avgCoachStars: 5.0, positiveRatePct: 100 },
    { label: '11-23', reviewCount: 3, avgSchoolStars: 4.33, avgCoachStars: 4.67, positiveRatePct: 66.67 },
    { label: '12-08', reviewCount: 5, avgSchoolStars: 4.9, avgCoachStars: 4.9, positiveRatePct: 100 },
  ],
}

describe('ReviewTrendChart (pure SVG zero-dependency)', () => {
  it('renders KPI chips, pure SVG volume bars, school/coach rating polylines, and star distribution', () => {
    const wrapper = mount(ReviewTrendChart, {
      props: { chart: sampleTrend },
    })

    expect(wrapper.attributes('data-testid')).toBe('ai-review-trend-chart')
    expect(wrapper.text()).toContain('近 90 天学员评价趋势')
    expect(wrapper.text()).toContain('全平台公开评价')
    expect(wrapper.text()).toContain('14')
    expect(wrapper.text()).toContain('4.71')
    expect(wrapper.text()).toContain('4.86')
    expect(wrapper.text()).toContain('92.86%')

    const bars = wrapper.findAll('[data-testid="review-trend-bar"]')
    expect(bars).toHaveLength(5)
    expect(wrapper.find('[data-testid="review-school-line"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="review-coach-line"]').exists()).toBe(true)

    // Zero-review bucket (10-24) must not drag the 1..5 rating line to zero: only 4 non-zero points plotted on rating line
    expect(wrapper.findAll('[data-testid="review-coach-point"]')).toHaveLength(4)
    expect(wrapper.findAll('[data-testid="review-star-bucket"]')).toHaveLength(5)

    const source = readFileSync('src/components/ai/ReviewTrendChart.vue', 'utf8')
    expect(source).not.toContain('echarts')
    expect(source).not.toContain('chart.js')
  })

  it('renders a clean empty state when totalReviews is 0', () => {
    const wrapper = mount(ReviewTrendChart, {
      props: {
        chart: {
          type: 'review_trend',
          title: '近 90 天学员评价趋势',
          scopeLabel: '本校学员评价',
          windowDays: 90,
          totalReviews: 0,
          avgSchoolStars: 0,
          avgCoachStars: 0,
          positiveRatePct: 0,
          lowStarCount: 0,
          starDistribution: [],
          points: [],
        },
      },
    })

    expect(wrapper.find('[data-testid="review-trend-empty"]').exists()).toBe(true)
    expect(wrapper.text()).toContain('暂无学员评价记录')
  })
})

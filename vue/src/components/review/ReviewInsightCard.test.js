import { readFileSync } from 'node:fs'
import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import ReviewInsightCard from './ReviewInsightCard.vue'

const sampleInsight = {
  targetType: 'SCHOOL',
  targetId: 1,
  status: 'READY',
  reviewCount: 18,
  textReviewCount: 14,
  avgStars: 4.85,
  summaryText: '学员普遍认可教练教学耐心与约车响应速度，仅少数反馈周末练车略需排队。',
  dimensions: [
    { key: 'PATIENCE', label: '教学耐心', score: 4.8, mentionCount: 9 },
    { key: 'BOOKING', label: '约车响应', score: 4.5, mentionCount: 6 },
    { key: 'FACILITY', label: '场地车况', score: null, mentionCount: 0 },
    { key: 'PRICING', label: '收费透明', score: 4.7, mentionCount: 5 },
    { key: 'EFFICIENCY', label: '拿证效率', score: 4.6, mentionCount: 4 },
  ],
  pros: [
    { label: '教学耐心', count: 9 },
    { label: '一次过率高', count: null },
  ],
  cons: [
    { label: '周末排队久', count: 2 },
  ],
  aiGenerated: true,
  generatedAt: '2026-12-26 18:00:00',
}

describe('ReviewInsightCard', () => {
  it('stays pure SVG/CSS without WsStatCard, WsEmptyState, WsStatusBadge, ECharts, or forbidden button labels', () => {
    const source = readFileSync('src/components/review/ReviewInsightCard.vue', 'utf8')
    expect(source).not.toContain('WsStatCard')
    expect(source).not.toContain('WsEmptyState')
    expect(source).not.toContain('WsStatusBadge')
    expect(source).not.toContain('echarts')
  })

  it('renders full mode with 5 pure-SVG dimension bars, null-score unmentioned label, and pros/cons tags', () => {
    const wrapper = mount(ReviewInsightCard, {
      props: {
        insight: sampleInsight,
        mode: 'full',
      },
    })

    expect(wrapper.get('[data-testid="review-insight-summary"]').text()).toContain('教练教学耐心')
    expect(wrapper.text()).toContain('AI 语义提炼')
    expect(wrapper.text()).toContain('18 条评价')
    expect(wrapper.text()).toContain('4.85')

    const dimEl = wrapper.get('[data-testid="review-insight-dimensions"]')
    expect(dimEl.findAll('svg').length).toBe(5)
    expect(wrapper.get('[data-testid="review-insight-dim-PATIENCE"]').text()).toContain('4.8')
    expect(wrapper.get('[data-testid="review-insight-dim-FACILITY"]').text()).toContain('暂无提及')

    const prosText = wrapper.get('[data-testid="review-insight-pros"]').text()
    expect(prosText).toContain('教学耐心')
    expect(prosText).toContain('9')
    expect(prosText).toContain('一次过率高')
    expect(prosText).not.toContain('null')

    expect(wrapper.get('[data-testid="review-insight-cons"]').text()).toContain('周末排队久')
    expect(wrapper.findAll('button')).toHaveLength(0)
  })

  it('renders compact mode with up to 2 pros spans and zero button elements', () => {
    const wrapper = mount(ReviewInsightCard, {
      props: {
        insight: {
          ...sampleInsight,
          pros: [
            { label: '教学耐心', count: 9 },
            { label: '约车快', count: 5 },
            { label: '第三条溢出', count: 2 },
          ],
        },
        mode: 'compact',
      },
    })

    const tags = wrapper.findAll('[data-testid="review-insight-compact-tag"]')
    expect(tags).toHaveLength(2)
    expect(tags.every((tag) => tag.element.tagName === 'SPAN')).toBe(true)
    expect(tags.map((tag) => tag.text())).toEqual(['教学耐心', '约车快'])
    expect(wrapper.findAll('button')).toHaveLength(0)
  })

  it('renders empty state cleanly without WsEmptyState', () => {
    const wrapper = mount(ReviewInsightCard, {
      props: {
        insight: { status: 'EMPTY', reviewCount: 0, dimensions: [], pros: [], cons: [] },
        mode: 'full',
      },
    })

    expect(wrapper.find('[data-testid="review-insight-empty"]').exists()).toBe(true)
    expect(wrapper.find('[data-slot="ws-empty-state"]').exists()).toBe(false)
  })

  it('renders 重新提炼口碑 button (never 刷新 or 重试) when refreshable and enforces cooldown state', async () => {
    const wrapper = mount(ReviewInsightCard, {
      props: {
        insight: sampleInsight,
        mode: 'full',
        refreshable: true,
        cooldownSeconds: 0,
      },
    })

    const buttons = wrapper.findAll('button')
    expect(buttons.some((b) => b.text() === '刷新')).toBe(false)
    expect(buttons.some((b) => b.text() === '重试')).toBe(false)

    const refreshBtn = wrapper.get('[data-testid="review-insight-refresh-btn"]')
    expect(refreshBtn.text()).toBe('重新提炼口碑')
    await refreshBtn.trigger('click')
    expect(wrapper.emitted('refresh')).toHaveLength(1)

    await wrapper.setProps({ cooldownSeconds: 18 })
    expect(refreshBtn.element.disabled).toBe(true)
    expect(refreshBtn.text()).toContain('18')
  })

  it('renders zero buttons on public error state when refreshable is false', () => {
    const wrapper = mount(ReviewInsightCard, {
      props: {
        insight: null,
        error: '暂时无法获取口碑洞察',
        refreshable: false,
      },
    })

    expect(wrapper.get('[data-testid="review-insight-error"]').text()).toContain('暂时无法获取口碑洞察')
    expect(wrapper.findAll('button')).toHaveLength(0)
  })
})

import { afterEach, describe, expect, it } from 'vitest'
import { enableAutoUnmount, mount } from '@vue/test-utils'
import StudyHeatmapCard from './StudyHeatmapCard.vue'

enableAutoUnmount(afterEach)

describe('StudyHeatmapCard', () => {
  it('renders 182-day pure SVG heatmap grid, streak stats, and emits checkin', async () => {
    const cells = Array.from({ length: 182 }, (_, idx) => ({
      date: `2026-07-${String((idx % 28) + 1).padStart(2, '0')}`,
      count: idx === 181 ? 15 : 0,
      studyMinutes: idx === 181 ? 12 : 0,
      level: idx === 181 ? 3 : 0,
    }))

    const wrapper = mount(StudyHeatmapCard, {
      props: {
        heatmap: {
          currentStreak: 5,
          longestStreak: 12,
          totalQuestions: 240,
          totalStudyMinutes: 180,
          activeDays: 22,
          todayCheckedIn: true,
          cells,
        },
      },
    })

    expect(wrapper.find('[data-testid="study-heatmap-svg"]').exists()).toBe(true)
    expect(wrapper.findAll('[data-testid="heatmap-cell"]')).toHaveLength(182)
    expect(wrapper.find('[data-testid="heatmap-current-streak"]').text()).toContain('5 天')
    expect(wrapper.find('[data-testid="heatmap-total-questions"]').text()).toContain('240 题')
    expect(wrapper.find('[data-testid="heatmap-today-badge"]').text()).toContain('今日已打卡')

    await wrapper.find('[data-testid="study-checkin-btn"]').trigger('click')
    expect(wrapper.emitted('checkin')).toHaveLength(1)
  })
})

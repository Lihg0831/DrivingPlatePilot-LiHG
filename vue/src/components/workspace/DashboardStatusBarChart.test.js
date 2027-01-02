import { enableAutoUnmount, mount } from '@vue/test-utils'
import { afterEach, describe, expect, it } from 'vitest'
import { nextTick } from 'vue'
import { readFileSync } from 'node:fs'
import DashboardStatusBarChart from './DashboardStatusBarChart.vue'

enableAutoUnmount(afterEach)

const SAMPLE_CATEGORIES = ['已通过', '已完成', '考试通过']
const SAMPLE_SERIES = [
  { name: '招生', color: '#2563eb', darkColor: '#3b82f6', data: [12, 0, 0] },
  { name: '预约', color: '#059669', darkColor: '#10b981', data: [0, 8, 0] },
  { name: '报考', color: '#d97706', darkColor: '#f59e0b', data: [0, 0, 5] },
]

describe('DashboardStatusBarChart (pure SVG)', () => {
  it('renders pure SVG bars, legend, axes, and rounded top paths without ECharts or zrender', () => {
    const wrapper = mount(DashboardStatusBarChart, {
      props: {
        categories: SAMPLE_CATEGORIES,
        series: SAMPLE_SERIES,
        isDark: false,
      },
    })

    const svg = wrapper.get('[data-testid="status-bar-svg"]')
    expect(svg.attributes('role')).toBe('img')
    expect(svg.attributes('viewBox')).toBe('0 0 720 312')

    const legend = wrapper.get('[data-testid="status-bar-legend"]')
    expect(legend.text()).toContain('招生')
    expect(legend.text()).toContain('预约')
    expect(legend.text()).toContain('报考')

    const xLabels = wrapper.findAll('[data-testid="status-bar-x-label"]')
    expect(xLabels.map((el) => el.text())).toEqual(SAMPLE_CATEGORIES)
    expect(xLabels[0].attributes('transform')).toBeUndefined()
    expect(xLabels[0].attributes('text-anchor')).toBe('middle')

    const nonZeroBarPath = wrapper.get('[data-testid="status-bar-rect-0-0"]').attributes('d')
    expect(nonZeroBarPath).toContain('M ')
    expect(nonZeroBarPath).toContain('Q ')
    expect(nonZeroBarPath).toContain('Z')

    const zeroBarPath = wrapper.get('[data-testid="status-bar-rect-0-1"]').attributes('d')
    expect(zeroBarPath).toBe('')

    const sfcSource = readFileSync('src/components/workspace/DashboardStatusBarChart.vue', 'utf8')
    const pkgJson = readFileSync('package.json', 'utf8')
    const viteCfg = readFileSync('vite.config.js', 'utf8')
    expect(sfcSource).not.toMatch(/echarts|zrender/i)
    expect(pkgJson).not.toMatch(/echarts|zrender/i)
    expect(viteCfg).not.toMatch(/echarts|zrender/i)
  })

  it('adapts bar, axis, legend, and tooltip palettes between light and dark themes', async () => {
    const wrapper = mount(DashboardStatusBarChart, {
      props: {
        categories: SAMPLE_CATEGORIES,
        series: SAMPLE_SERIES,
        isDark: false,
      },
    })

    expect(wrapper.attributes('data-theme')).toBe('light')
    const lightLegendStyle = wrapper.get('[data-testid="status-bar-legend"]').attributes('style')
    const lightBarFill = wrapper.get('[data-testid="status-bar-rect-0-0"]').attributes('fill')
    expect(lightBarFill).toBe('#2563eb')

    await wrapper.get('[data-testid="status-bar-group-0"]').trigger('mouseenter')
    await nextTick()
    const lightTooltipStyle = wrapper.get('[data-testid="status-bar-tooltip"]').attributes('style')
    expect(lightTooltipStyle).toContain('rgb(255, 255, 255)')

    await wrapper.setProps({ isDark: true })
    await nextTick()

    expect(wrapper.attributes('data-theme')).toBe('dark')
    expect(wrapper.get('[data-testid="status-bar-legend"]').attributes('style')).not.toBe(lightLegendStyle)
    expect(wrapper.get('[data-testid="status-bar-rect-0-0"]').attributes('fill')).toBe('#3b82f6')
    const darkTooltipStyle = wrapper.get('[data-testid="status-bar-tooltip"]').attributes('style')
    expect(darkTooltipStyle).not.toBe(lightTooltipStyle)
    expect(darkTooltipStyle).toContain('rgb(24, 24, 31)')
  })

  it('rotates X-axis labels cleanly when categories.length > 6', () => {
    const manyCategories = ['待审核', '已通过', '已驳回', '已取消', '已预约', '已完成', '缺考']
    const wrapper = mount(DashboardStatusBarChart, {
      props: {
        categories: manyCategories,
        series: [
          { name: '招生', data: [1, 2, 3, 4, 5, 6, 7] },
        ],
        isDark: false,
      },
    })

    const labels = wrapper.findAll('[data-testid="status-bar-x-label"]')
    expect(labels).toHaveLength(7)
    for (const label of labels) {
      expect(label.attributes('text-anchor')).toBe('end')
      expect(label.attributes('transform')).toContain('rotate(-24 ')
    }
  })

  it('displays and dismisses interactive tooltip on mouseover/mouseleave and keyboard Tab focus/blur/Escape', async () => {
    const wrapper = mount(DashboardStatusBarChart, {
      props: {
        categories: SAMPLE_CATEGORIES,
        series: SAMPLE_SERIES,
        isDark: false,
      },
    })

    expect(wrapper.find('[data-testid="status-bar-tooltip"]').exists()).toBe(false)

    // Mouse hover
    const group0 = wrapper.get('[data-testid="status-bar-group-0"]')
    await group0.trigger('mouseenter')
    await nextTick()
    const tip0 = wrapper.get('[data-testid="status-bar-tooltip"]')
    expect(tip0.text()).toContain('已通过')
    expect(tip0.text()).toContain('招生')
    expect(tip0.text()).toContain('12')

    await wrapper.get('[data-testid="status-bar-svg"]').trigger('mouseleave')
    await nextTick()
    expect(wrapper.find('[data-testid="status-bar-tooltip"]').exists()).toBe(false)

    // Keyboard focus & Escape dismissal
    const group2 = wrapper.get('[data-testid="status-bar-group-2"]')
    expect(group2.attributes('tabindex')).toBe('0')
    await group2.trigger('focus')
    await nextTick()
    const tip2 = wrapper.get('[data-testid="status-bar-tooltip"]')
    expect(tip2.text()).toContain('考试通过')
    expect(tip2.text()).toContain('报考')
    expect(tip2.text()).toContain('5')

    await group2.trigger('keydown.escape')
    await nextTick()
    expect(wrapper.find('[data-testid="status-bar-tooltip"]').exists()).toBe(false)

    // Keyboard focus & blur dismissal
    const group1 = wrapper.get('[data-testid="status-bar-group-1"]')
    await group1.trigger('focus')
    await nextTick()
    expect(wrapper.get('[data-testid="status-bar-tooltip"]').text()).toContain('已完成')

    await group1.trigger('blur')
    await nextTick()
    expect(wrapper.find('[data-testid="status-bar-tooltip"]').exists()).toBe(false)
  })

  it('handles empty prop and empty categories gracefully without rendering tooltips', async () => {
    const emptyPropWrapper = mount(DashboardStatusBarChart, {
      props: {
        categories: SAMPLE_CATEGORIES,
        series: SAMPLE_SERIES,
        empty: true,
      },
    })

    await emptyPropWrapper.get('[data-testid="status-bar-group-0"]').trigger('mouseenter')
    await nextTick()
    expect(emptyPropWrapper.find('[data-testid="status-bar-tooltip"]').exists()).toBe(false)

    const emptyDataWrapper = mount(DashboardStatusBarChart, {
      props: {
        categories: [],
        series: [],
        empty: true,
      },
    })
    expect(emptyDataWrapper.find('[data-testid="status-bar-svg"]').exists()).toBe(true)
    expect(emptyDataWrapper.findAll('[data-testid^="status-bar-group-"]')).toHaveLength(0)
    expect(emptyDataWrapper.find('[data-testid="status-bar-tooltip"]').exists()).toBe(false)
  })
})

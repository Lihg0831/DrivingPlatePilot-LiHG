import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import VenueRouteTipsDrawer from './VenueRouteTipsDrawer.vue'

const copilotApi = vi.hoisted(() => ({
  venueRouteTips: vi.fn(),
}))

vi.mock('@/api/copilot', () => copilotApi)

afterEach(() => {
  vi.useRealTimers()
  document.body.innerHTML = ''
})

enableAutoUnmount(afterEach)

function deferred() {
  let resolve
  let reject
  const promise = new Promise((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

const sampleTips = {
  routeId: 12,
  venueId: 7,
  venueName: '东城考场',
  routeName: '科三 1 号线',
  subjectHint: 'SUBJECT3',
  summary: '该线路包含学校区域与连续变更车道，重点防范未提前减速。',
  pitfalls: [
    {
      title: '学校区域未点刹减速',
      severity: 'HIGH',
      actionTip: '提前 30 米松油门轻踩刹车至 30km/h 以下。',
      deductionHint: '未按规定减速，直接扣 100 分',
    },
    {
      title: '转向灯开启不足 3 秒',
      severity: 'MEDIUM',
      actionTip: '打灯后默数 3 秒再观察后视镜动方向。',
      deductionHint: '转向灯不足 3 秒扣 100 分',
    },
  ],
  preExamChecklist: ['逆时针绕车一周', '核对灯光归零与空挡'],
  ragEvidence: ['科目三道路驾驶考试扣分标准（162号令）'],
  source: 'LLM',
  cached: true,
  cooldownRemainingSeconds: 0,
  generatedAt: '2026-12-26 18:30:00',
}

describe('VenueRouteTipsDrawer (#6A)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('loads and renders overview, pitfalls, pre-exam checklist, RAG badges, and refresh cooldown', async () => {
    vi.useFakeTimers()
    copilotApi.venueRouteTips
      .mockResolvedValueOnce(sampleTips)
      .mockResolvedValueOnce({ ...sampleTips, cached: false, cooldownRemainingSeconds: 25 })

    const wrapper = mount(VenueRouteTipsDrawer, {
      attachTo: document.body,
      props: {
        open: true,
        venueName: '东城考场',
        route: { id: 12, routeName: '科三 1 号线' },
      },
    })
    await flushPromises()
    await nextTick()

    const drawer = document.body.querySelector('[data-testid="venue-route-tips-drawer"]')
    expect(drawer).not.toBeNull()
    expect(drawer.textContent).toContain('学校区域未点刹减速')
    expect(drawer.textContent).toContain('逆时针绕车一周')
    expect(drawer.querySelector('[data-testid="venue-tips-rag-badges"]').textContent).toContain('162号令')
    expect(drawer.querySelector('[data-testid="venue-tips-cached-badge"]')).not.toBeNull()

    // Trigger force refresh -> enters cooldown
    const refreshBtn = drawer.querySelector('[data-testid="venue-tips-refresh"]')
    refreshBtn.click()
    await flushPromises()
    await nextTick()

    expect(copilotApi.venueRouteTips).toHaveBeenLastCalledWith(12, { forceRefresh: true }, { silentError: true })
    expect(refreshBtn.disabled).toBe(true)
    expect(refreshBtn.textContent).toContain('冷却中 (25s)')

    await vi.advanceTimersByTimeAsync(2000)
    await nextTick()
    expect(refreshBtn.textContent).toContain('冷却中 (23s)')
  })

  it('prevents stale response overwrite when switching routes quickly (代际防串态)', async () => {
    const req1 = deferred()
    const req2 = deferred()
    copilotApi.venueRouteTips
      .mockReturnValueOnce(req1.promise)
      .mockReturnValueOnce(req2.promise)

    const wrapper = mount(VenueRouteTipsDrawer, {
      attachTo: document.body,
      props: {
        open: true,
        venueName: '东城考场',
        route: { id: 11, routeName: '一号线' },
      },
    })
    await nextTick()

    await wrapper.setProps({ route: { id: 12, routeName: '二号线' } })
    await nextTick()

    req2.resolve({ ...sampleTips, routeId: 12, routeName: '二号线', summary: '二号线最新避坑' })
    await flushPromises()
    req1.resolve({ ...sampleTips, routeId: 11, routeName: '一号线', summary: '一号线过期避坑' })
    await flushPromises()
    await nextTick()

    const drawer = document.body.querySelector('[data-testid="venue-route-tips-drawer"]')
    expect(drawer.textContent).toContain('二号线最新避坑')
    expect(drawer.textContent).not.toContain('一号线过期避坑')
  })

  it('shows retryable error state on failure', async () => {
    copilotApi.venueRouteTips
      .mockRejectedValueOnce(new Error('线路分析暂不可用'))
      .mockResolvedValueOnce(sampleTips)

    const wrapper = mount(VenueRouteTipsDrawer, {
      attachTo: document.body,
      props: {
        open: true,
        venueName: '东城考场',
        route: { id: 12, routeName: '科三 1 号线' },
      },
    })
    await flushPromises()
    await nextTick()

    const errBox = document.body.querySelector('[data-testid="venue-tips-error"]')
    expect(errBox).not.toBeNull()
    expect(errBox.textContent).toContain('线路分析暂不可用')

    document.body.querySelector('[data-testid="venue-tips-retry"]').click()
    await flushPromises()
    await nextTick()

    expect(document.body.querySelector('[data-testid="venue-tips-summary"]').textContent).toContain('学校区域')
  })
})

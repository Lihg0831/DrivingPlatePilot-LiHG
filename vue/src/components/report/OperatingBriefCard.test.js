import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import OperatingBriefCard from './OperatingBriefCard.vue'

const copilotApi = vi.hoisted(() => ({
  opsBriefGenerate: vi.fn(),
}))
const download = vi.hoisted(() => ({
  downloadBlob: vi.fn(),
}))
const message = vi.hoisted(() => ({
  success: vi.fn(),
  error: vi.fn(),
  // Intentionally omit `warning` in one suite or keep optional chain tested!
}))

vi.mock('@/api/copilot', () => copilotApi)
vi.mock('@/utils/download', () => download)
vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: message,
}))

function deferred() {
  let resolve
  const promise = new Promise((res) => { resolve = res })
  return { promise, resolve }
}

function makeBrief(overrides = {}) {
  return {
    scopeType: 'SCHOOL',
    scopeName: '安心/驾校:旗舰店',
    periodType: 'WEEKLY',
    periodDays: 7,
    periodLabel: '近 7 天周报',
    startDate: '2026-12-20',
    endDate: '2026-12-26',
    headline: '本周新增报名环比提升 20%，实车签到率稳定保持高位。',
    facts: [
      {
        factId: 'F1',
        label: '新增报名',
        currentValue: '18 人',
        previousValue: '15 人',
        deltaText: '+20.00%',
        trend: 'UP',
        detail: '待审核 2 · 已通过 16',
      },
      {
        factId: 'F4',
        label: '考场报考通过率',
        currentValue: '85.00%',
        previousValue: '88.00%',
        deltaText: '-3.00pp',
        trend: 'DOWN',
        detail: '通过 17 · 未通过 3',
      },
    ],
    highlights: [
      { title: '招生增长稳健', detail: '新增报名较上周期增加 3 人', factIds: ['F1'] },
    ],
    risks: [
      { title: '通过率小幅回落', detail: '需关注科二模拟考薄弱学员', factIds: ['F4'] },
    ],
    actions: [
      { priority: 'P0', action: '安排科二薄弱学员集中加练 2 学时', ownerHint: '教学主管', factIds: ['F4'] },
    ],
    reviewTags: {
      avgStars: 4.8,
      reviewCount: 15,
      pros: ['教学耐心', '约车方便'],
      cons: ['周末排队'],
      summaryText: '整体口碑优秀，建议优化周末错峰排班。',
    },
    markdownReport: '# 安心驾校 · 近 7 天周报\n\n- 新增报名：18 人（+20.00%）',
    source: 'LLM',
    cached: false,
    cooldownRemainingSeconds: 30,
    generatedAt: '2026-12-26 16:00:00',
    ...overrides,
  }
}

enableAutoUnmount(afterEach)

describe('OperatingBriefCard (#10B)', () => {
  const originalClipboard = navigator.clipboard
  const originalPrint = window.print

  beforeEach(() => {
    vi.clearAllMocks()
    copilotApi.opsBriefGenerate.mockReset()
    document.body.innerHTML = ''
    document.body.className = ''
    copilotApi.opsBriefGenerate.mockResolvedValue(makeBrief())
  })

  afterEach(() => {
    Object.defineProperty(navigator, 'clipboard', {
      value: originalClipboard,
      configurable: true,
    })
    window.print = originalPrint
    document.body.classList.remove('ydt-printing-ops-brief')
    vi.useRealTimers()
  })

  it('never auto-requests on mount, never uses data-testid="export-card", and generates weekly/monthly brief on click', async () => {
    const wrapper = mount(OperatingBriefCard, {
      attachTo: document.body,
      props: { isAdmin: false, isSchool: true },
    })
    await flushPromises()

    expect(copilotApi.opsBriefGenerate).not.toHaveBeenCalled()
    expect(wrapper.find('[data-testid="export-card"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('AI 本校经营简报')

    await wrapper.get('[data-testid="brief-focus-input"]').setValue('通过率与口碑')
    await wrapper.get('[data-testid="brief-generate-btn"]').trigger('click')
    await flushPromises()

    expect(copilotApi.opsBriefGenerate).toHaveBeenCalledWith(
      { periodType: 'WEEKLY', focus: '通过率与口碑', forceRefresh: false },
      { silentError: true },
    )
    expect(wrapper.get('[data-testid="brief-headline"]').text()).toContain('环比提升 20%')
    expect(wrapper.get('[data-testid="brief-fact-F1"]').text()).toContain('18 人')
    expect(wrapper.get('[data-testid="brief-highlights"]').text()).toContain('新增报名')
    expect(wrapper.get('[data-testid="brief-actions"]').text()).toContain('P0')
    expect(wrapper.get('[data-testid="brief-refresh-btn"]').attributes('disabled')).toBeDefined()
    expect(document.body.querySelector('[data-testid="ops-brief-print-sheet"]')).not.toBeNull()
  })

  it('prevents stale response overwrite when switching period while request is in flight', async () => {
    const pendingWeekly = deferred()
    copilotApi.opsBriefGenerate
      .mockReturnValueOnce(pendingWeekly.promise)
      .mockResolvedValueOnce(makeBrief({ periodType: 'MONTHLY', periodLabel: '近 30 天月报', headline: '月报最新结论' }))

    const wrapper = mount(OperatingBriefCard, {
      attachTo: document.body,
      props: { isAdmin: true, isSchool: false },
    })

    await wrapper.get('[data-testid="brief-generate-btn"]').trigger('click')
    await wrapper.get('[data-testid="brief-period-MONTHLY"]').trigger('click')

    // Resolve stale weekly response after switching to MONTHLY
    pendingWeekly.resolve(makeBrief({ headline: '过期周报结论' }))
    await flushPromises()
    expect(wrapper.find('[data-testid="brief-content"]').exists()).toBe(false)

    // Now trigger monthly generation
    await wrapper.get('[data-testid="brief-generate-btn"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="brief-headline"]').text()).toBe('月报最新结论')
  })

  it('handles clipboard copy + fallback to raw markdown, sanitized .md download, and clean print mode lifecycle', async () => {
    const wrapper = mount(OperatingBriefCard, {
      attachTo: document.body,
      props: { isAdmin: false, isSchool: true },
    })
    await wrapper.get('[data-testid="brief-generate-btn"]').trigger('click')
    await flushPromises()

    // 1. Copy succeeds via navigator.clipboard
    const writeText = vi.fn().mockResolvedValue(undefined)
    Object.defineProperty(navigator, 'clipboard', {
      value: { writeText },
      configurable: true,
    })
    await wrapper.get('[data-testid="brief-copy-md-btn"]').trigger('click')
    await flushPromises()
    expect(writeText).toHaveBeenCalledWith(expect.stringContaining('# 安心驾校'))
    expect(message.success).toHaveBeenCalledWith('简报 Markdown 已复制到剪贴板')

    // 2. Copy fails when clipboard & execCommand unavailable -> expands raw Markdown without throwing even if ElMessage.warning is undefined
    Object.defineProperty(navigator, 'clipboard', {
      value: undefined,
      configurable: true,
    })
    const origExec = document.execCommand
    document.execCommand = undefined
    try {
      await wrapper.get('[data-testid="brief-copy-md-btn"]').trigger('click')
      await flushPromises()
      expect(wrapper.find('[data-testid="brief-markdown-raw"]').exists()).toBe(true)
      expect(wrapper.get('[data-testid="brief-copy-fallback-hint"]').exists()).toBe(true)
    } finally {
      document.execCommand = origExec
    }

    // 3. Download .md sanitizes forbidden filename characters
    await wrapper.get('[data-testid="brief-download-md-btn"]').trigger('click')
    expect(download.downloadBlob).toHaveBeenCalledWith(
      expect.any(Blob),
      '安心_驾校_旗舰店_经营周报_2026-12-26.md',
    )

    // 4. Print adds body.ydt-printing-ops-brief, invokes window.print, and removes class on afterprint
    let hadPrintClassDuringPrint = false
    window.print = vi.fn(() => {
      hadPrintClassDuringPrint = document.body.classList.contains('ydt-printing-ops-brief')
    })

    await wrapper.get('[data-testid="brief-print-btn"]').trigger('click')
    expect(window.print).toHaveBeenCalledTimes(1)
    expect(hadPrintClassDuringPrint).toBe(true)
    expect(document.body.classList.contains('ydt-printing-ops-brief')).toBe(true)

    window.dispatchEvent(new Event('afterprint'))
    expect(document.body.classList.contains('ydt-printing-ops-brief')).toBe(false)
  })

  it('cleans up print body class and cooldown timer on KeepAlive deactivation', async () => {
    const { KeepAlive, defineComponent, h, nextTick, ref } = await import('vue')
    const active = ref(true)
    const Other = defineComponent({ name: 'Other', render: () => h('div', 'other') })
    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, null, {
            default: () =>
              active.value
                ? h(OperatingBriefCard, { key: 'brief', isAdmin: true, isSchool: false })
                : h(Other, { key: 'other' }),
          })
      },
    })

    window.print = vi.fn()
    const wrapper = mount(Host, { attachTo: document.body })
    await wrapper.get('[data-testid="brief-generate-btn"]').trigger('click')
    await flushPromises()

    await wrapper.get('[data-testid="brief-print-btn"]').trigger('click')
    expect(document.body.classList.contains('ydt-printing-ops-brief')).toBe(true)

    // Deactivate KeepAlive view before afterprint fires -> MUST clean up body class immediately
    active.value = false
    await nextTick()
    expect(document.body.classList.contains('ydt-printing-ops-brief')).toBe(false)
  })

  it('hides refresh button across period switch, warns on cooldown, unlocks on KeepAlive reactivation, and prints reviewTags', async () => {
    vi.useFakeTimers()
    message.warning = vi.fn()
    try {
      const { KeepAlive, defineComponent, h, nextTick, ref } = await import('vue')
      const active = ref(true)
      const Other = defineComponent({ name: 'Other', render: () => h('div', 'other') })
      const Host = defineComponent({
        setup() {
          return () =>
            h(KeepAlive, null, {
              default: () =>
                active.value
                  ? h(OperatingBriefCard, { key: 'brief', isAdmin: true, isSchool: false })
                  : h(Other, { key: 'other' }),
            })
        },
      })

      copilotApi.opsBriefGenerate
        .mockResolvedValueOnce(makeBrief({ periodType: 'WEEKLY', cooldownRemainingSeconds: 0 }))
        .mockResolvedValueOnce(makeBrief({ periodType: 'WEEKLY', cooldownRemainingSeconds: 30 }))

      const wrapper = mount(Host, { attachTo: document.body })
      await wrapper.get('[data-testid="brief-generate-btn"]').trigger('click')
      await flushPromises()

      // Print sheet includes reviewTags snapshot for 3-way parity
      const printSheet = document.body.querySelector('[data-testid="ops-brief-print-sheet"]')
      expect(printSheet?.textContent).toContain('口碑标签快照')
      expect(printSheet?.textContent).toContain('教学耐心')

      // Switching period to MONTHLY hides refresh button for mismatched WEEKLY brief
      await wrapper.get('[data-testid="brief-period-MONTHLY"]').trigger('click')
      expect(wrapper.find('[data-testid="brief-refresh-btn"]').exists()).toBe(false)

      // Switching back to WEEKLY restores refresh button; hitting cooldown warns and disables button
      await wrapper.get('[data-testid="brief-period-WEEKLY"]').trigger('click')
      await wrapper.get('[data-testid="brief-refresh-btn"]').trigger('click')
      await flushPromises()
      expect(message.warning).toHaveBeenCalledWith('强制重算冷却中，请 30 秒后再试')
      expect(wrapper.get('[data-testid="brief-refresh-btn"]').attributes('disabled')).toBeDefined()

      // Deactivate, let 30s cooldown expire, reactivate -> button unlocks
      active.value = false
      await nextTick()
      vi.advanceTimersByTime(31_000)
      active.value = true
      await nextTick()
      await flushPromises()
      expect(wrapper.get('[data-testid="brief-refresh-btn"]').attributes('disabled')).toBeUndefined()
    } finally {
      delete message.warning
      vi.useRealTimers()
    }
  })
})

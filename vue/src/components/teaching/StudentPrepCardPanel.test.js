import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import StudentPrepCardPanel from './StudentPrepCardPanel.vue'

const copilotApi = vi.hoisted(() => ({
  coachStudentPrepCard: vi.fn(),
}))

vi.mock('@/api/copilot', () => copilotApi)

enableAutoUnmount(afterEach)

function deferred() {
  let resolve
  const promise = new Promise((res) => { resolve = res })
  return { promise, resolve }
}

const sampleCard = {
  studentId: 101,
  studentName: '张理论',
  learningStage: 2,
  learningStageLabel: '科目二',
  readinessLevel: 'ATTENTION',
  readinessLabel: '需重点纠偏',
  headline: '近两周未实车训练，本节优先巩固倒库与半坡起步。',
  metrics: {
    subject1AvgScore: 91.5,
    subject1WrongCount: 14,
    recent14dTrainingCount: 1,
    recent14dTrainingHours: '2.0',
    latestTrainingScore: 76,
    daysSinceLastActivity: 16,
  },
  recommendedSubject: 'SUBJECT2',
  recommendedMinutes: 90,
  todayFocus: ['倒车入库右后视镜点位'],
  cautionPoints: ['已 16 天未练车，先做 10 分钟离合热身'],
  drillSequence: ['10分钟热身', '40分钟左右倒库'],
  coachScript: '张同学今天别急，咱们先找回半联动脚感。',
  source: 'LLM',
  cached: false,
  cooldownRemainingSeconds: 20,
  generatedAt: '2026-12-26 18:35:00',
}

describe('StudentPrepCardPanel (#7B)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('stays on-demand until clicked, uses no WsStatCard/WsStatusBadge/WsEmptyState or 刷新 text, and maintains per-student cooldown Map', async () => {
    vi.useFakeTimers()
    copilotApi.coachStudentPrepCard.mockResolvedValueOnce(sampleCard)

    const wrapper = mount(StudentPrepCardPanel, {
      props: { studentId: 101, studentName: '张理论', learningStage: 2 },
    })
    expect(copilotApi.coachStudentPrepCard).not.toHaveBeenCalled()
    expect(wrapper.findAll('[data-slot="ws-stat-card"]')).toHaveLength(0)
    expect(wrapper.findAll('[data-slot="ws-status-badge"]')).toHaveLength(0)
    expect(wrapper.findAll('[data-slot="ws-empty-state"]')).toHaveLength(0)
    expect(wrapper.findAll('button').some((b) => b.text().trim() === '刷新')).toBe(false)

    await wrapper.get('[data-testid="prep-card-generate-btn"]').trigger('click')
    await flushPromises()
    await nextTick()

    expect(copilotApi.coachStudentPrepCard).toHaveBeenCalledWith(101, { forceRefresh: false }, { silentError: true })
    expect(wrapper.get('[data-testid="prep-card-content"]').text()).toContain('近两周未实车训练')
    expect(wrapper.get('[data-testid="prep-card-regenerate-btn"]').attributes('disabled')).toBeDefined()
    expect(wrapper.get('[data-testid="prep-card-regenerate-btn"]').text()).toContain('冷却中 (20s)')

    // Switching to another student resets card and does NOT inherit student 101's cooldown
    await wrapper.setProps({ studentId: 102, studentName: '李实操', learningStage: 3 })
    await nextTick()
    expect(wrapper.find('[data-testid="prep-card-content"]').exists()).toBe(false)
    expect(wrapper.vm.cooldownRemaining).toBe(0)

    // Switching back to 101 restores student 101's independent cooldown
    await wrapper.setProps({ studentId: 101, studentName: '张理论', learningStage: 2 })
    await nextTick()
    expect(wrapper.vm.cooldownRemaining).toBeGreaterThan(0)
  })

  it('discards stale response on student switch and resets stale card when learningStage changes', async () => {
    const req1 = deferred()
    copilotApi.coachStudentPrepCard
      .mockReturnValueOnce(req1.promise)
      .mockResolvedValueOnce({ ...sampleCard, studentId: 102, headline: '李实操最新备课卡' })

    const wrapper = mount(StudentPrepCardPanel, {
      props: { studentId: 101, studentName: '张理论', learningStage: 2 },
    })

    await wrapper.get('[data-testid="prep-card-generate-btn"]').trigger('click')
    await wrapper.setProps({ studentId: 102, studentName: '李实操', learningStage: 2 })
    await nextTick()

    req1.resolve(sampleCard)
    await flushPromises()
    expect(wrapper.vm.card).toBeNull()

    await wrapper.get('[data-testid="prep-card-generate-btn"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="prep-card-content"]').text()).toContain('李实操最新备课卡')

    // Stage change clears outdated card and notifies coach
    await wrapper.setProps({ learningStage: 3 })
    await nextTick()
    expect(wrapper.vm.card).toBeNull()
    expect(wrapper.get('[data-testid="prep-card-stage-notice"]').text()).toContain('学车阶段已变更')
  })

  it('safely copies coach script via navigator.clipboard and degrades gracefully when unavailable', async () => {
    copilotApi.coachStudentPrepCard.mockResolvedValueOnce(sampleCard)
    const writeText = vi.fn().mockResolvedValue(undefined)
    const originalClipboard = navigator.clipboard
    Object.defineProperty(navigator, 'clipboard', {
      configurable: true,
      value: { writeText },
    })

    const wrapper = mount(StudentPrepCardPanel, {
      props: { studentId: 101, studentName: '张理论', learningStage: 2 },
    })
    await wrapper.get('[data-testid="prep-card-generate-btn"]').trigger('click')
    await flushPromises()

    await wrapper.get('[data-testid="prep-card-copy-script"]').trigger('click')
    await flushPromises()
    expect(writeText).toHaveBeenCalledWith(sampleCard.coachScript)
    expect(wrapper.get('[data-testid="prep-card-copy-script"]').text()).toContain('已复制')

    Object.defineProperty(navigator, 'clipboard', {
      configurable: true,
      value: undefined,
    })
    await wrapper.get('[data-testid="prep-card-copy-script"]').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="prep-card-copy-fallback"]').text()).toContain('手动选中')

    Object.defineProperty(navigator, 'clipboard', {
      configurable: true,
      value: originalClipboard,
    })
  })
})

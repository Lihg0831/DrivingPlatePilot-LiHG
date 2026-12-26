import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import QuestionQualityAuditDrawer from './QuestionQualityAuditDrawer.vue'

const bizApi = vi.hoisted(() => ({
  questionUpdate: vi.fn(),
}))
const copilotApi = vi.hoisted(() => ({
  questionAiAudit: vi.fn(),
  questionAiBatchAnalysisDrafts: vi.fn(),
}))
const message = vi.hoisted(() => ({
  success: vi.fn(),
  warning: vi.fn(),
  error: vi.fn(),
}))

vi.mock('@/api/biz', () => bizApi)
vi.mock('@/api/copilot', () => copilotApi)
vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: message,
}))

const sheetStubs = {
  Sheet: {
    props: ['open'],
    emits: ['update:open'],
    template: '<div v-if="open"><slot /></div>',
  },
  SheetContent: { template: '<div data-testid="question-audit-drawer"><slot /></div>' },
  SheetHeader: { template: '<div><slot /></div>' },
  SheetTitle: { template: '<h2><slot /></h2>' },
  SheetDescription: { template: '<p><slot /></p>' },
}

enableAutoUnmount(afterEach)

function makeSnapshot(id, overrides = {}) {
  return {
    id,
    subject: 1,
    qType: 2,
    title: `测试判断题 #${id}`,
    optionA: '正确',
    optionB: '错误',
    optionC: null,
    optionD: null,
    answer: 'A',
    analysis: null,
    chapter: '安全驾驶',
    imageUrl: id === 101 ? 'https://cdn.example.com/q101.png' : null,
    hasFormatAnomaly: false,
    formatAnomalyReason: null,
    ...overrides,
  }
}

describe('QuestionQualityAuditDrawer (#10A)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    copilotApi.questionAiAudit.mockResolvedValue({
      subject: null,
      scannedCount: 50,
      totalCount: 50,
      truncated: false,
      healthScore: 82,
      missingAnalysisCount: 3,
      dirtyChapterCount: 1,
      formatAnomalyCount: 1,
      duplicatePairCount: 1,
      missingAnalysisItems: [
        { snapshot: makeSnapshot(101), currentAnalysisLength: 0 },
        { snapshot: makeSnapshot(102), currentAnalysisLength: 4 },
        {
          snapshot: makeSnapshot(103, {
            answer: 'Z',
            hasFormatAnomaly: true,
            formatAnomalyReason: '判断题答案仅限 A 或 B',
          }),
          currentAnalysisLength: 0,
        },
      ],
      dirtyChapterItems: [
        {
          snapshot: makeSnapshot(201, { chapter: 'ch_dirty_1' }),
          currentChapter: 'ch_dirty_1',
          suggestedChapter: '交通信号',
          reason: '含脏英文编码',
        },
      ],
      formatAnomalyItems: [
        {
          snapshot: makeSnapshot(103, { answer: 'Z', hasFormatAnomaly: true }),
          reason: '判断题答案仅限 A 或 B',
        },
      ],
      duplicatePairs: [
        {
          questionA: makeSnapshot(301, { title: '高速倒车扣几分？' }),
          questionB: makeSnapshot(302, { title: '高速公路倒车扣几分？' }),
          similarity: 0.91,
          matchType: 'BIGRAM',
        },
      ],
      generatedAt: '2026-12-26 15:10:00',
    })
  })

  it('loads audit report on open, switches 4 tabs, and emits edit-question with snapshot', async () => {
    const wrapper = mount(QuestionQualityAuditDrawer, {
      props: { open: false, initialSubject: null },
      global: { stubs: sheetStubs },
    })

    await wrapper.setProps({ open: true })
    await flushPromises()

    expect(copilotApi.questionAiAudit).toHaveBeenCalledWith({}, { silentError: true })
    expect(wrapper.get('[data-testid="audit-health-score"]').text()).toBe('82')

    // Switch to duplicates tab and click edit
    await wrapper.get('[data-testid="audit-tab-duplicates"]').trigger('click')
    expect(wrapper.get('[data-testid="audit-dup-pair-0"]').text()).toContain('91%')
    await wrapper.get('[data-testid="audit-dup-edit-301"]').trigger('click')
    expect(wrapper.emitted('edit-question')?.[0]?.[0]).toEqual(
      expect.objectContaining({ id: 301 }),
    )

    // Switch to dirty chapters tab
    await wrapper.get('[data-testid="audit-tab-dirty"]').trigger('click')
    expect(wrapper.text()).toContain('ch_dirty_1')
    expect(wrapper.text()).toContain('交通信号')

    // Switch to format anomalies tab
    await wrapper.get('[data-testid="audit-tab-format"]').trigger('click')
    expect(wrapper.text()).toContain('判断题答案仅限 A 或 B')
  })

  it('enforces max-10 selection, blocks format-anomaly drafts from batch save, preserves null options/imageUrl on serial PUT, and keeps failed items checked', async () => {
    const twelveMissing = Array.from({ length: 12 }, (_, idx) => ({
      snapshot: makeSnapshot(101 + idx),
      currentAnalysisLength: 0,
    }))
    copilotApi.questionAiAudit.mockResolvedValueOnce({
      subject: null,
      scannedCount: 50,
      totalCount: 50,
      truncated: false,
      healthScore: 76,
      missingAnalysisCount: 12,
      dirtyChapterCount: 0,
      formatAnomalyCount: 1,
      duplicatePairCount: 0,
      missingAnalysisItems: twelveMissing,
      dirtyChapterItems: [],
      formatAnomalyItems: [],
      duplicatePairs: [],
    })

    copilotApi.questionAiBatchAnalysisDrafts.mockResolvedValueOnce([
      {
        questionId: 101,
        snapshot: makeSnapshot(101),
        hasFormatAnomaly: false,
        formatAnomalyReason: null,
        suggestedAnalysis: '根据交规，遇斑马线应减速让行行人。',
        suggestedChapter: '安全文明驾驶',
        source: 'LLM',
      },
      {
        questionId: 102,
        snapshot: makeSnapshot(102),
        hasFormatAnomaly: false,
        formatAnomalyReason: null,
        suggestedAnalysis: '雨雪天气视线不良，应当开启近光灯与雾灯。',
        suggestedChapter: '安全驾驶',
        source: 'RULE',
      },
      {
        questionId: 103,
        snapshot: makeSnapshot(103, { answer: 'Z', hasFormatAnomaly: true }),
        hasFormatAnomaly: true,
        formatAnomalyReason: '判断题答案非法',
        suggestedAnalysis: '不可直接保存',
        suggestedChapter: '安全驾驶',
        source: 'RULE',
      },
    ])

    // 101 succeeds, 102 fails
    bizApi.questionUpdate
      .mockResolvedValueOnce(undefined)
      .mockRejectedValueOnce(new Error('后端校验失败'))

    const wrapper = mount(QuestionQualityAuditDrawer, {
      props: { open: false },
      global: { stubs: sheetStubs },
    })
    await wrapper.setProps({ open: true })
    await flushPromises()

    // Select first 10 -> 11th checkbox must be disabled
    await wrapper.get('[data-testid="audit-select-top10-btn"]').trigger('click')
    expect(wrapper.vm.selectedMissingIds).toHaveLength(10)
    expect(wrapper.get('[data-testid="audit-missing-check-111"]').attributes('disabled')).toBeDefined()

    // Narrow selection to 101, 102, 103 and generate drafts
    wrapper.vm.selectedMissingIds = [101, 102, 103]
    await wrapper.get('[data-testid="audit-batch-generate-btn"]').trigger('click')
    await flushPromises()

    expect(copilotApi.questionAiBatchAnalysisDrafts).toHaveBeenCalledWith(
      { questionIds: [101, 102, 103] },
      { silentError: true },
    )

    // 103 hasFormatAnomaly -> checkbox disabled and anomaly warning displayed
    expect(wrapper.get('[data-testid="audit-draft-check-103"]').attributes('disabled')).toBeDefined()
    expect(wrapper.get('[data-testid="audit-draft-anomaly-103"]').text()).toContain('判断题答案非法')

    // Adopt suggested chapter on 101, then save selected (101 & 102 serially)
    await wrapper.get('[data-testid="audit-draft-adopt-chapter-101"]').setValue(true)
    await wrapper.get('[data-testid="audit-batch-save-btn"]').trigger('click')
    await flushPromises()

    expect(bizApi.questionUpdate).toHaveBeenCalledTimes(2)
    // Verify 101 payload preserves null optionC/optionD and imageUrl verbatim!
    expect(bizApi.questionUpdate).toHaveBeenNthCalledWith(1, 101, {
      id: 101,
      subject: 1,
      qType: 2,
      title: '测试判断题 #101',
      optionA: '正确',
      optionB: '错误',
      optionC: null,
      optionD: null,
      answer: 'A',
      analysis: '根据交规，遇斑马线应减速让行行人。',
      chapter: '安全文明驾驶',
      imageUrl: 'https://cdn.example.com/q101.png',
    })
    expect(bizApi.questionUpdate).toHaveBeenNthCalledWith(2, 102, {
      id: 102,
      subject: 1,
      qType: 2,
      title: '测试判断题 #102',
      optionA: '正确',
      optionB: '错误',
      optionC: null,
      optionD: null,
      answer: 'A',
      analysis: '雨雪天气视线不良，应当开启近光灯与雾灯。',
      chapter: '安全驾驶',
      imageUrl: null,
    })

    // 101 succeeded -> removed; 102 failed -> kept with error; batch-saved emitted once
    expect(wrapper.find('[data-testid="audit-draft-card-101"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="audit-draft-card-102"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="audit-draft-error-102"]').text()).toContain('后端校验失败')
    expect(wrapper.emitted('batch-saved')).toEqual([[{ savedCount: 1, failedCount: 1 }]])
    expect(message.warning).toHaveBeenCalled()
  })

  it('disables edit buttons and blocks accidental close while savingBatch, and aborts remaining serial saves on forced close', async () => {
    copilotApi.questionAiAudit.mockResolvedValueOnce({
      subject: null,
      scannedCount: 2,
      totalCount: 2,
      truncated: false,
      healthScore: 80,
      missingAnalysisCount: 2,
      dirtyChapterCount: 0,
      formatAnomalyCount: 0,
      duplicatePairCount: 0,
      missingAnalysisItems: [
        { snapshot: makeSnapshot(201), currentAnalysisLength: 0 },
        { snapshot: makeSnapshot(202), currentAnalysisLength: 0 },
      ],
      dirtyChapterItems: [],
      formatAnomalyItems: [],
      duplicatePairs: [],
    })
    copilotApi.questionAiBatchAnalysisDrafts.mockResolvedValueOnce([
      {
        questionId: 201,
        snapshot: makeSnapshot(201),
        hasFormatAnomaly: false,
        suggestedAnalysis: '根据交规，变更车道前应提前开启转向灯观察路况。',
        suggestedChapter: '安全驾驶',
        source: 'LLM',
      },
      {
        questionId: 202,
        snapshot: makeSnapshot(202),
        hasFormatAnomaly: false,
        suggestedAnalysis: '雨天路面湿滑制动距离增大，应适当加大跟车距离。',
        suggestedChapter: '安全驾驶',
        source: 'LLM',
      },
    ])

    let resolveFirst
    const firstPut = new Promise((r) => {
      resolveFirst = r
    })
    bizApi.questionUpdate.mockReturnValueOnce(firstPut).mockResolvedValueOnce(undefined)

    const wrapper = mount(QuestionQualityAuditDrawer, {
      props: { open: false },
      global: { stubs: sheetStubs },
    })
    await wrapper.setProps({ open: true })
    await flushPromises()

    wrapper.vm.selectedMissingIds = [201, 202]
    await wrapper.vm.$nextTick()
    await wrapper.get('[data-testid="audit-batch-generate-btn"]').trigger('click')
    await flushPromises()

    const savePromise = wrapper.get('[data-testid="audit-batch-save-btn"]').trigger('click')
    await flushPromises()

    // While first PUT is in flight: edit buttons disabled
    expect(wrapper.get('[data-testid="audit-draft-edit-201"]').attributes('disabled')).toBeDefined()
    expect(wrapper.get('[data-testid="audit-missing-edit-201"]').attributes('disabled')).toBeDefined()

    // Parent forcibly closes drawer (e.g. KeepAlive deactivation) -> second PUT MUST NOT fire
    await wrapper.setProps({ open: false })
    resolveFirst(undefined)
    await savePromise
    await flushPromises()

    expect(bizApi.questionUpdate).toHaveBeenCalledTimes(1)
  })
})

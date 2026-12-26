import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import QuestionEditAiAssist from './QuestionEditAiAssist.vue'

const copilotApi = vi.hoisted(() => ({
  questionAiAssist: vi.fn(),
}))

vi.mock('@/api/copilot', () => copilotApi)

function deferred() {
  let resolve
  const promise = new Promise((res) => { resolve = res })
  return { promise, resolve }
}

enableAutoUnmount(afterEach)

describe('QuestionEditAiAssist (#10A)', () => {
  beforeEach(() => {
    copilotApi.questionAiAssist.mockReset()
  })

  it('never calls /assist automatically on mount/open, validates empty title, and avoids forbidden testids/roles', async () => {
    const wrapper = mount(QuestionEditAiAssist, {
      props: {
        dialogOpen: true,
        resetKey: 1,
        questionForm: { id: null, subject: 1, qType: 1, title: '   ', answer: 'A' },
      },
    })
    await flushPromises()

    expect(copilotApi.questionAiAssist).not.toHaveBeenCalled()
    expect(wrapper.find('[data-testid="question-chapter-input"]').exists()).toBe(false)
    expect(wrapper.find('[role="radiogroup"]').exists()).toBe(false)
    expect(wrapper.find('[data-slot="ws-status-badge"]').exists()).toBe(false)

    await wrapper.get('[data-testid="question-ai-assist-btn"]').trigger('click')
    expect(copilotApi.questionAiAssist).not.toHaveBeenCalled()
    expect(wrapper.get('[data-testid="ai-assist-validation-hint"]').text()).toContain('请先填写题干')
  })

  it('renders warnings, dual-engine duplicates, answer MISMATCH, chapter, analysis, and emits granular apply events without auto-saving', async () => {
    copilotApi.questionAiAssist.mockResolvedValueOnce({
      suggestedAnalysis: '根据道路交通安全法规定，高速公路倒车一次记 12 分。',
      suggestedChapter: '道路交通安全违法行为及处罚',
      answerAudit: {
        status: 'MISMATCH',
        currentAnswer: 'A',
        suggestedAnswer: 'C',
        reason: '选项 C 对应 12 分，原答案 A 为 6 分不准确。',
      },
      formatWarnings: ['选项 D 内容较短，建议核实表述'],
      duplicateCandidates: [
        {
          id: 95,
          subject: 1,
          qType: 1,
          title: '驾驶机动车在高速公路上倒车的，一次记几分？',
          chapter: '违法记分',
          similarity: 0.92,
          matchSource: 'VECTOR',
        },
        {
          id: 108,
          subject: 1,
          qType: 1,
          title: '高速公路倒车扣几分？',
          chapter: '违法记分',
          similarity: 0.81,
          matchSource: 'TEXT',
        },
      ],
      ragEvidence: ['公安部162号令记分规则.md'],
      source: 'LLM',
      generatedAt: '2026-12-26 15:00:00',
    })

    const wrapper = mount(QuestionEditAiAssist, {
      props: {
        dialogOpen: true,
        resetKey: 1,
        questionForm: {
          id: null,
          subject: 1,
          qType: 1,
          title: '机动车在高速公路倒车一次记几分？',
          optionA: '6分',
          optionB: '9分',
          optionC: '12分',
          optionD: '3分',
          answer: 'A',
          chapter: '',
          analysis: '',
        },
      },
    })

    await wrapper.get('[data-testid="question-ai-assist-btn"]').trigger('click')
    await flushPromises()

    expect(copilotApi.questionAiAssist).toHaveBeenCalledWith(
      expect.objectContaining({
        questionId: null,
        subject: 1,
        qType: 1,
        title: '机动车在高速公路倒车一次记几分？',
        answer: 'A',
      }),
      { silentError: true },
    )
    expect(wrapper.get('[data-testid="ai-assist-format-warnings"]').text()).toContain('选项 D 内容较短')
    expect(wrapper.get('[data-testid="ai-assist-dup-95"]').text()).toContain('92%')
    expect(wrapper.get('[data-testid="ai-assist-dup-95"]').text()).toContain('向量语义')
    expect(wrapper.get('[data-testid="ai-assist-dup-108"]').text()).toContain('文本特征')
    expect(wrapper.get('[data-testid="ai-assist-answer-audit"]').text()).toContain('答案反向核验异常')
    expect(wrapper.get('[data-testid="ai-assist-rag"]').text()).toContain('162号令')

    await wrapper.get('[data-testid="ai-assist-apply-answer"]').trigger('click')
    await wrapper.get('[data-testid="ai-assist-apply-chapter"]').trigger('click')
    await wrapper.get('[data-testid="ai-assist-apply-analysis"]').trigger('click')

    expect(wrapper.emitted('apply-answer')?.[0]).toEqual(['C'])
    expect(wrapper.emitted('apply-chapter')?.[0]).toEqual(['道路交通安全违法行为及处罚'])
    expect(wrapper.emitted('apply-analysis')?.[0]).toEqual([
      '根据道路交通安全法规定，高速公路倒车一次记 12 分。',
    ])
  })

  it('clears results and discards in-flight responses when resetKey changes or dialog closes', async () => {
    const pending = deferred()
    copilotApi.questionAiAssist.mockReturnValueOnce(pending.promise)

    const wrapper = mount(QuestionEditAiAssist, {
      props: {
        dialogOpen: true,
        resetKey: 1,
        questionForm: { id: 10, subject: 1, qType: 1, title: '旧题目题干', answer: 'A' },
      },
    })

    await wrapper.get('[data-testid="question-ai-assist-btn"]').trigger('click')
    expect(wrapper.find('[data-testid="ai-assist-loading"]').exists()).toBe(true)

    // Switch question / bump resetKey before response returns
    await wrapper.setProps({ resetKey: 2 })
    pending.resolve({
      suggestedAnalysis: '旧题解析结果',
      suggestedChapter: '旧章节',
      source: 'LLM',
    })
    await flushPromises()

    expect(wrapper.find('[data-testid="ai-assist-analysis"]').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('旧题解析结果')
  })
})

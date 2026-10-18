import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import ExamAnswerSheet from './ExamAnswerSheet.vue'

const questions = [
  { id: 11, title: '第一题' },
  { id: 12, title: '第二题' },
  { id: 13, title: '第三题' },
]

describe('ExamAnswerSheet', () => {
  it('exposes accessible question buttons with state and emits navigation', async () => {
    const wrapper = mount(ExamAnswerSheet, {
      props: {
        questions,
        currentIndex: 1,
        answers: { 11: 'A' },
        confirmed: { 11: true },
        feedbackByQuestion: { 11: { correct: true } },
        markedByQuestion: { 12: true },
      },
    })

    const buttons = wrapper.findAll('[data-question-index]')
    expect(buttons).toHaveLength(3)
    expect(buttons[0].attributes('aria-label')).toContain('第1题')
    expect(buttons[0].attributes('aria-label')).toContain('已作答')
    expect(buttons[0].attributes('aria-label')).toContain('已反馈')
    expect(buttons[1].attributes('aria-label')).toContain('当前')
    expect(buttons[1].attributes('aria-label')).toContain('已标记')

    await buttons[0].trigger('click')
    await wrapper.get('button[aria-label="关闭答题卡"]').trigger('click')
    expect(wrapper.emitted('jump')).toEqual([[0]])
    expect(wrapper.emitted('close')).toHaveLength(1)
  })

  it('renders an empty sheet and labels unanswered questions', () => {
    const emptyWrapper = mount(ExamAnswerSheet)
    expect(emptyWrapper.find('.empty-sheet').text()).toBe('暂无题目')

    const wrapper = mount(ExamAnswerSheet, {
      props: { questions: [{ id: 1 }], currentIndex: 0 },
    })
    expect(wrapper.get('[data-question-index="0"]').attributes('aria-label'))
      .toBe('第1题 当前 未作答')
  })
})

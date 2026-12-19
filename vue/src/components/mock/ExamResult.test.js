import { readFileSync } from 'node:fs'
import { mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { describe, expect, it } from 'vitest'
import ExamResult from './ExamResult.vue'

const result = {
  score: 80,
  passed: false,
  correctCount: 1,
  totalCount: 2,
  durationSec: 125,
  details: [
    { questionId: 1, title: '错题', userAnswer: 'B', correctAnswer: 'A', analysis: '解析一', correct: false },
    { questionId: 2, title: '对题', userAnswer: 'A', correctAnswer: 'A', correct: true },
  ],
}

describe('ExamResult', () => {
  it('filters all, wrong, and marked details without rendering undefined', async () => {
    const wrapper = mount(ExamResult, {
      props: { result, markedIds: [2] },
    })

    expect(wrapper.text()).toContain('80')
    expect(wrapper.text()).toContain('不及格')
    expect(wrapper.text()).toContain('考试完成')
    expect(wrapper.text()).toContain('逐题结果')
    expect(wrapper.text()).toContain('用时')
    expect(wrapper.get('.duration-value').text()).toBe('02:05')
    expect(wrapper.findAll('[data-result-detail]')).toHaveLength(2)
    expect(wrapper.text()).toContain('暂无解析')
    expect(wrapper.text()).not.toContain('undefined')

    await wrapper.get('[data-filter="wrong"]').trigger('click')
    expect(wrapper.findAll('[data-result-detail]')).toHaveLength(1)
    expect(wrapper.text()).toContain('错题')
    expect(wrapper.text()).not.toContain('对题')

    await wrapper.get('[data-filter="marked"]').trigger('click')
    expect(wrapper.findAll('[data-result-detail]')).toHaveLength(1)
    expect(wrapper.text()).toContain('对题')
  })

  it('emits restart and close from the result actions', async () => {
    const wrapper = mount(ExamResult, { props: { result } })
    const buttons = wrapper.findAll('.result-actions button')

    await buttons[0].trigger('click')
    await buttons[1].trigger('click')

    expect(wrapper.emitted('restart')).toHaveLength(1)
    expect(wrapper.emitted('close')).toHaveLength(1)
  })

  it('moves focus to the result heading when the result view mounts', async () => {
    const wrapper = mount(ExamResult, { attachTo: document.body, props: { result } })
    await nextTick()

    const heading = wrapper.get('[data-result-heading]')
    expect(heading.attributes('tabindex')).toBe('-1')
    expect(document.activeElement).toBe(heading.element)
  })

  it('removes the redundant triple heading context line and styles controls with --exam-* tokens', () => {
    const wrapper = mount(ExamResult, { props: { result } })
    expect(wrapper.find('.result-context').exists()).toBe(false)
    expect(wrapper.find('[data-result-heading]').exists()).toBe(true)

    const source = readFileSync('src/components/mock/ExamResult.vue', 'utf8')
    expect(source).toContain('var(--exam-')
  })
})

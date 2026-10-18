import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import ExamFeedback from './ExamFeedback.vue'

describe('ExamFeedback', () => {
  it('renders correct feedback with the correct answer and analysis', () => {
    const wrapper = mount(ExamFeedback, {
      props: {
        userAnswer: 'A',
        feedback: { correct: true, correctAnswer: 'A', analysis: '解析内容' },
      },
    })

    expect(wrapper.text()).toContain('回答正确')
    expect(wrapper.text()).toContain('正确答案：A')
    expect(wrapper.text()).toContain('解析内容')
  })

  it('renders answer feedback and offers an accessible retry action', async () => {
    const wrapper = mount(ExamFeedback, {
      props: {
        question: { answer: 'A', chapter: '交通标志' },
        userAnswer: 'B',
        feedback: { correct: false, correctAnswer: 'A', analysis: '' },
      },
    })

    expect(wrapper.attributes('aria-live')).toBe('polite')
    expect(wrapper.text()).toContain('回答错误')
    expect(wrapper.text()).toContain('用户答案：B')
    expect(wrapper.text()).toContain('正确答案：A')
    expect(wrapper.text()).toContain('暂无解析')
    expect(wrapper.text()).toContain('交通标志')

    await wrapper.get('button').trigger('click')
    expect(wrapper.emitted('retry')).toHaveLength(1)
  })
})

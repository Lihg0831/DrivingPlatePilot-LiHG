import { readFileSync } from 'node:fs'
import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import ExamQuestion from './ExamQuestion.vue'

const question = { id: 1, qType: 1, title: '题目一', optionA: '正确', optionB: '错误' }

const stubs = {
  'el-radio-group': {
    props: ['modelValue', 'disabled'],
    template: '<div data-options :data-disabled="String(disabled)" @click="$emit(\'update:modelValue\', \'B\')"><slot /></div>',
    emits: ['update:modelValue'],
  },
  'el-radio': { template: '<span><slot /></span>' },
  'el-checkbox-group': {
    props: ['modelValue', 'disabled'],
    template: '<div data-options :data-disabled="String(disabled)" @click="$emit(\'update:modelValue\', [\'A\'])"><slot /></div>',
    emits: ['update:modelValue'],
  },
  'el-checkbox': { template: '<span><slot /></span>' },
}

describe('ExamQuestion', () => {
  it('disables options whenever feedback exists even when confirmed is false', () => {
    const wrapper = mount(ExamQuestion, {
      props: { question, answer: 'A', confirmed: false, feedback: { correct: true, correctAnswer: 'A' } },
      global: { stubs },
    })

    expect(wrapper.get('[data-options]').attributes('data-disabled')).toBe('true')
  })

  it('disables options while submission is in progress', () => {
    const single = mount(ExamQuestion, {
      props: { question, answer: 'A', submitting: true },
      global: { stubs },
    })
    const multi = mount(ExamQuestion, {
      props: { question: { ...question, qType: 3 }, answer: 'A', submitting: true },
      global: { stubs },
    })

    expect(single.get('[data-options]').attributes('data-disabled')).toBe('true')
    expect(multi.get('[data-options]').attributes('data-disabled')).toBe('true')
  })

  it('emits an answer update from the option control', async () => {
    const wrapper = mount(ExamQuestion, { props: { question }, global: { stubs } })

    await wrapper.get('[data-options]').trigger('click')

    expect(wrapper.emitted('update-answer')).toEqual([['B']])
  })

  it('renders answer identifiers on single and multiple choice controls', () => {
    const single = mount(ExamQuestion, { props: { question }, global: { stubs } })
    expect(single.findAll('[data-answer]').map((node) => node.attributes('data-answer'))).toEqual(['A', 'B'])
    const multi = mount(ExamQuestion, { props: { question: { ...question, qType: 3 } }, global: { stubs } })
    expect(multi.findAll('[data-answer]').map((node) => node.attributes('data-answer'))).toEqual(['A', 'B'])
  })

  it('uses :value instead of deprecated :label on el-radio and el-checkbox and consumes --exam-* tokens', () => {
    const source = readFileSync('src/components/mock/ExamQuestion.vue', 'utf8')
    expect(source).not.toMatch(/<el-(?:radio|checkbox)\b[^>]*:label=/)
    expect(source).toMatch(/<el-checkbox\b[^>]*:value="option\.value"/)
    expect(source).toMatch(/<el-radio\b[^>]*:value="option\.value"/)
    expect(source).toContain('var(--exam-')
  })

  it('renders drillTag and drillReason badge above the title when present on SMART_DRILL questions', () => {
    const plain = mount(ExamQuestion, { props: { question }, global: { stubs } })
    expect(plain.find('[data-testid="question-drill-badge"]').exists()).toBe(false)

    const drillWrapper = mount(ExamQuestion, {
      props: {
        question: { ...question, drillTag: '相似变体', drillReason: '关联薄弱点举一反三' },
      },
      global: { stubs },
    })
    const badge = drillWrapper.get('[data-testid="question-drill-badge"]')
    expect(badge.text()).toContain('相似变体')
    expect(badge.text()).toContain('关联薄弱点举一反三')
  })
})

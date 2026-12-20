import { readFileSync } from 'node:fs'
import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import MockExamSetup from './MockExamSetup.vue'

const stubs = {
  'el-form': { template: '<form @submit.prevent="$emit(\'submit\')"><slot /></form>', emits: ['submit'] },
  'el-form-item': { template: '<div><slot /></div>' },
  'el-select': { template: '<div><slot /></div>' },
  'el-option': { template: '<option><slot /></option>' },
  'el-radio-group': { template: '<div><slot /></div>' },
  'el-radio-button': { template: '<button type="button"><slot /></button>' },
  'el-input-number': { template: '<input type="number" />' },
  'el-alert': { template: '<div role="alert"><slot /></div>' },
  'el-button': { template: '<button type="submit"><slot /></button>' },
}

describe('MockExamSetup', () => {
  it('emits the selected setup when the form is submitted', async () => {
    const wrapper = mount(MockExamSetup, {
      props: { subject: 4, mode: 'SEQUENTIAL', questionCount: 8, startQuestionNo: 3 },
      global: { stubs },
    })

    await wrapper.get('form').trigger('submit')

    expect(wrapper.emitted('start')).toEqual([[
      { subject: 4, mode: 'SEQUENTIAL', questionCount: 8, startQuestionNo: 3 },
    ]])
  })

  it.each([1, 4])('hides the duplicated subject field when the container locks the subject to %i', async (subject) => {
    const wrapper = mount(MockExamSetup, {
      props: { subject, mode: 'RANDOM', questionCount: 10 },
      global: { stubs },
    })

    expect(wrapper.find('[data-testid="setup-subject-field"]').exists()).toBe(false)

    await wrapper.get('form').trigger('submit')

    expect(wrapper.emitted('start')[0][0].subject).toBe(subject)
  })

  it('keeps a subject field when the container does not lock the subject', () => {
    const wrapper = mount(MockExamSetup, {
      props: { subject: null, mode: 'RANDOM', questionCount: 10 },
      global: { stubs },
    })

    expect(wrapper.find('[data-testid="setup-subject-field"]').exists()).toBe(true)
  })

  it('uses value instead of deprecated label on el-radio-button and consumes --exam-* tokens', () => {
    const source = readFileSync('src/components/mock/MockExamSetup.vue', 'utf8')
    expect(source).not.toMatch(/<el-radio-button\b[^>]*\blabel=/)
    expect(source).toContain('value="RANDOM"')
    expect(source).toContain('value="SEQUENTIAL"')
    expect(source).toContain('value="SIMULATION"')
    expect(source).toContain('var(--exam-')
  })

  it('preserves SIMULATION when wrongBook turns false and mode becomes SIMULATION in the same tick', async () => {
    const wrapper = mount(MockExamSetup, {
      props: { subject: 1, mode: 'RANDOM', wrongBook: true, questionCount: 10 },
      global: { stubs },
    })

    await wrapper.setProps({ wrongBook: false, mode: 'SIMULATION' })
    await wrapper.get('form').trigger('submit')

    expect(wrapper.emitted('start')).toEqual([[
      { subject: 1, mode: 'SIMULATION', questionCount: 100, startQuestionNo: 1 },
    ]])

    await wrapper.setProps({ wrongBook: true, mode: 'SIMULATION' })
    await wrapper.get('form').trigger('submit')

    expect(wrapper.emitted('start')[1]).toEqual([
      { subject: 1, mode: 'RANDOM', questionCount: 10, startQuestionNo: 1, wrongBook: true },
    ])
  })
})

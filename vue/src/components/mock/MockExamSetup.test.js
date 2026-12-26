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
  'el-input-number': {
    props: ['modelValue', 'disabled', 'min', 'max'],
    emits: ['update:modelValue'],
    template: '<input type="number" :value="modelValue" :disabled="disabled" @input="$emit(\'update:modelValue\', Number($event.target.value))" />',
  },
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

  it('AC-UI-02: provides quick question-count presets in compact layout and hides presets in SIMULATION mode', async () => {
    const wrapper = mount(MockExamSetup, {
      props: { subject: 1, mode: 'RANDOM', questionCount: 10 },
      global: { stubs },
    })

    const presets = wrapper.findAll('[data-testid="question-count-preset"]')
    expect(presets.map((btn) => btn.text().trim())).toEqual(['10 题', '20 题', '50 题'])

    await presets[1].trigger('click')
    await wrapper.get('form').trigger('submit')
    expect(wrapper.emitted('start')[0][0]).toMatchObject({ subject: 1, mode: 'RANDOM', questionCount: 20 })

    await wrapper.setProps({ mode: 'SIMULATION' })
    expect(wrapper.findAll('[data-testid="question-count-preset"]')).toHaveLength(0)

    const source = readFileSync('src/components/mock/MockExamSetup.vue', 'utf8')
    expect(source).toMatch(/\.setup-form\s*\{[^}]*grid-template-columns:\s*minmax\(0,\s*1fr\)/)
  })

  it('adapts question-count presets to wrongCount in wrong-book mode and displays fixed count when switching to SIMULATION', async () => {
    const wrongWrapper = mount(MockExamSetup, {
      props: { subject: 1, mode: 'RANDOM', wrongBook: true, wrongCount: 15, questionCount: 15 },
      global: { stubs },
    })

    expect(
      wrongWrapper.findAll('[data-testid="question-count-preset"]').map((btn) => btn.text().trim()),
    ).toEqual(['10 题', '全部 15 题'])

    await wrongWrapper.setProps({ wrongCount: 4, questionCount: 4 })
    expect(
      wrongWrapper.findAll('[data-testid="question-count-preset"]').map((btn) => btn.text().trim()),
    ).toEqual(['全部 4 题'])

    // Switching from RANDOM (20) -> SIMULATION shows fixed 100 in input-number, and switching back restores 20
    const simWrapper = mount(MockExamSetup, {
      props: { subject: 1, mode: 'RANDOM', questionCount: 20 },
      global: { stubs },
    })
    expect(simWrapper.get('input[type="number"]').element.value).toBe('20')

    await simWrapper.setProps({ mode: 'SIMULATION' })
    expect(simWrapper.get('input[type="number"]').element.value).toBe('100')

    await simWrapper.setProps({ mode: 'RANDOM' })
    expect(simWrapper.get('input[type="number"]').element.value).toBe('20')
  })

  it('shows SMART_DRILL only when !guest && !wrongBook, uses 10/15/20/30 presets & chapter select, and omits chapter outside SMART_DRILL', async () => {
    const modeStubs = {
      ...stubs,
      'el-radio-button': {
        props: ['value'],
        template: '<button type="button" :data-mode-btn="value"><slot /></button>',
      },
      'el-select': {
        props: ['modelValue'],
        emits: ['update:modelValue'],
        template: '<select :value="modelValue" @change="$emit(\'update:modelValue\', $event.target.value)"><slot /></select>',
      },
      'el-option': {
        props: ['value', 'label'],
        template: '<option :value="value">{{ label }}</option>',
      },
      'el-input-number': {
        props: ['modelValue', 'disabled', 'min', 'max'],
        emits: ['update:modelValue'],
        template: '<input type="number" :value="modelValue" :disabled="disabled" :min="min" :max="max" @input="$emit(\'update:modelValue\', Number($event.target.value))" />',
      },
    }

    const guestWrapper = mount(MockExamSetup, {
      props: { subject: 1, mode: 'RANDOM', guest: true, chapters: ['交通标志', '灯光使用'] },
      global: { stubs: modeStubs },
    })
    expect(guestWrapper.find('[data-mode-btn="SMART_DRILL"]').exists()).toBe(false)

    const studentWrapper = mount(MockExamSetup, {
      props: {
        subject: 1,
        mode: 'SMART_DRILL',
        questionCount: 15,
        guest: false,
        chapters: ['交通标志', '灯光使用'],
        chapter: '交通标志',
      },
      global: { stubs: modeStubs },
    })
    expect(studentWrapper.find('[data-mode-btn="SMART_DRILL"]').exists()).toBe(true)
    expect(studentWrapper.find('[data-testid="setup-chapter-field"]').exists()).toBe(true)
    expect(
      studentWrapper.findAll('[data-testid="question-count-preset"]').map((btn) => btn.text().trim()),
    ).toEqual(['10 题', '15 题', '20 题', '30 题'])
    expect(studentWrapper.get('input[type="number"]').attributes('max')).toBe('50')

    await studentWrapper.get('form').trigger('submit')
    expect(studentWrapper.emitted('start')[0][0]).toEqual({
      subject: 1,
      mode: 'SMART_DRILL',
      questionCount: 15,
      startQuestionNo: 1,
      chapter: '交通标志',
    })

    // Switching back to RANDOM hides chapter field, restores [10, 20, 50] presets, and does NOT emit chapter
    await studentWrapper.setProps({ mode: 'RANDOM', questionCount: 10 })
    expect(studentWrapper.find('[data-testid="setup-chapter-field"]').exists()).toBe(false)
    expect(
      studentWrapper.findAll('[data-testid="question-count-preset"]').map((btn) => btn.text().trim()),
    ).toEqual(['10 题', '20 题', '50 题'])
    await studentWrapper.get('form').trigger('submit')
    expect(studentWrapper.emitted('start')[1][0]).toEqual({
      subject: 1,
      mode: 'RANDOM',
      questionCount: 10,
      startQuestionNo: 1,
    })
    expect('chapter' in studentWrapper.emitted('start')[1][0]).toBe(false)

    // P0 regression: KeepAlive prop-sync to SMART_DRILL must preserve Agent-supplied questionCount (e.g. 25), not reset to 15
    await studentWrapper.setProps({ mode: 'SMART_DRILL', questionCount: 25, chapter: '灯光使用' })
    expect(studentWrapper.get('input[type="number"]').element.value).toBe('25')
    await studentWrapper.get('form').trigger('submit')
    expect(studentWrapper.emitted('start')[2][0]).toEqual({
      subject: 1,
      mode: 'SMART_DRILL',
      questionCount: 25,
      startQuestionNo: 1,
      chapter: '灯光使用',
    })
  })
})

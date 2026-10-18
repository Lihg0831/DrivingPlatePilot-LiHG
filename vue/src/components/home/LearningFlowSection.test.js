import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import LearningFlowSection from './LearningFlowSection.vue'

const stageNames = ['科目一', '科目二', '科目三', '科目四']

function mountFlow(persona) {
  return mount(LearningFlowSection, { props: { persona } })
}

describe('LearningFlowSection', () => {
  it('renders four stages and highlights the learner current stage', () => {
    const wrapper = mountFlow({ kind: 'STUDENT', learningStage: 2 })
    const steps = wrapper.findAll('.flow-step')

    expect(steps).toHaveLength(4)
    expect(steps.map((step) => step.get('.step-name').text())).toEqual(stageNames)
    expect(wrapper.findAll('.flow-step.active')).toHaveLength(1)
    expect(steps[1].classes()).toContain('active')
    expect(steps[1].get('.stage-badge').text()).toBe('当前阶段')
  })

  it('marks the guest first stage as the place to understand the flow', () => {
    const wrapper = mountFlow({ kind: 'GUEST' })
    const steps = wrapper.findAll('.flow-step')
    const firstButton = steps[0].get('button')
    const secondRegion = wrapper.get('#learning-flow-stage-2-detail')

    expect(steps).toHaveLength(4)
    expect(steps[0].classes()).toContain('active')
    expect(steps[0].get('.stage-badge').text()).toBe('了解流程')
    expect(wrapper.findAll('.stage-badge')).toHaveLength(1)
    expect(firstButton.attributes('aria-expanded')).toBe('true')
    expect(steps[1].get('button').attributes('aria-expanded')).toBe('false')
    expect(secondRegion.attributes()).toMatchObject({
      id: 'learning-flow-stage-2-detail',
      role: 'region',
      'aria-labelledby': 'learning-flow-stage-2-button',
      'aria-hidden': 'true',
    })
    expect(secondRegion.element.style.display).toBe('none')
  })

  it('emits the clicked stage and updates its aria-expanded state', async () => {
    const wrapper = mountFlow({ kind: 'STUDENT', learningStage: 2 })
    const buttons = wrapper.findAll('.flow-step button')

    expect(buttons[0].attributes('aria-expanded')).toBe('false')
    expect(buttons[1].attributes('aria-expanded')).toBe('true')

    await buttons[0].trigger('click')

    expect(wrapper.emitted('toggle-stage')).toEqual([[1]])
    expect(buttons[0].attributes('aria-expanded')).toBe('true')

    await buttons[1].trigger('click')

    expect(wrapper.emitted('toggle-stage')).toEqual([[1], [2]])
    expect(buttons[1].attributes('aria-expanded')).toBe('false')
  })

  it('resets the expanded stage when switching between students at the same stage', async () => {
    const wrapper = mountFlow({ kind: 'STUDENT', identityKey: 'id:student-a', displayName: '同名学员', learningStage: 2 })
    const buttons = wrapper.findAll('.flow-step button')

    await buttons[0].trigger('click')
    await wrapper.setProps({ persona: { kind: 'STUDENT', identityKey: 'id:student-b', displayName: '同名学员', learningStage: 2 } })

    expect(buttons[0].attributes('aria-expanded')).toBe('false')
    expect(buttons[1].attributes('aria-expanded')).toBe('true')
  })

  it('resets the expanded stage when legacy personas switch display names at the same stage', async () => {
    const wrapper = mountFlow({ kind: 'STUDENT', displayName: '学员甲', learningStage: 2 })
    const buttons = wrapper.findAll('.flow-step button')

    await buttons[0].trigger('click')
    await wrapper.setProps({ persona: { kind: 'STUDENT', displayName: '学员乙', learningStage: 2 } })

    expect(buttons[0].attributes('aria-expanded')).toBe('false')
    expect(buttons[1].attributes('aria-expanded')).toBe('true')
  })

  it('expands the new current stage when learningStage changes', async () => {
    const wrapper = mountFlow({ kind: 'STUDENT', learningStage: 1 })
    const buttons = wrapper.findAll('.flow-step button')

    await wrapper.setProps({ persona: { kind: 'STUDENT', learningStage: 3 } })

    expect(buttons[0].attributes('aria-expanded')).toBe('false')
    expect(buttons[2].attributes('aria-expanded')).toBe('true')
  })

  it('resets expansion when a guest becomes a student at the same active stage', async () => {
    const wrapper = mountFlow({ kind: 'GUEST' })
    const buttons = wrapper.findAll('.flow-step button')

    await buttons[1].trigger('click')
    await wrapper.setProps({ persona: { kind: 'STUDENT', learningStage: 1 } })

    expect(buttons[0].attributes('aria-expanded')).toBe('true')
    expect(buttons[1].attributes('aria-expanded')).toBe('false')
  })

  it('keeps every stage region associated while toggling visibility', async () => {
    const wrapper = mountFlow({ kind: 'STUDENT', learningStage: 2 })
    const buttons = wrapper.findAll('.flow-step button')

    for (const button of buttons) {
      const stageId = button.get('.step-number').text().replace(/^0/, '')
      const regionId = `learning-flow-stage-${stageId}-detail`

      expect(button.attributes('id')).toBe(`learning-flow-stage-${stageId}-button`)
      expect(button.attributes('aria-controls')).toBe(regionId)
      const region = wrapper.get(`#${regionId}`)
      expect(region.attributes('role')).toBe('region')
      expect(region.attributes('aria-labelledby')).toBe(button.attributes('id'))
      expect(region.attributes('aria-hidden')).toBe(button.attributes('aria-expanded') === 'true' ? 'false' : 'true')
      expect(region.element.style.display).toBe(button.attributes('aria-expanded') === 'true' ? '' : 'none')
    }

    await buttons[0].trigger('click')
    expect(buttons[0].attributes('aria-expanded')).toBe('true')
    expect(wrapper.get('#learning-flow-stage-1-detail').element.style.display).toBe('')
    expect(wrapper.get('#learning-flow-stage-1-detail').attributes('aria-hidden')).toBe('false')

    await buttons[0].trigger('click')
    expect(buttons[0].attributes('aria-expanded')).toBe('false')
    expect(wrapper.get('#learning-flow-stage-1-detail').element.style.display).toBe('none')
    expect(wrapper.get('#learning-flow-stage-1-detail').attributes('aria-hidden')).toBe('true')
  })
})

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

  it('renders milestone progress summary and completed/active/upcoming states for students and guests', async () => {
    const guestWrapper = mountFlow({ kind: 'GUEST' })
    expect(guestWrapper.get('[data-testid="roadmap-progress-summary"]').text()).toContain('4 科全流程')
    expect(guestWrapper.get('[data-testid="roadmap-progress-summary"]').text()).toContain('45–60 天')

    const studentWrapper = mountFlow({ kind: 'STUDENT', learningStage: 3 })
    const steps = studentWrapper.findAll('.flow-step')
    expect(steps[0].classes()).toContain('is-completed')
    expect(steps[1].classes()).toContain('is-completed')
    expect(steps[2].classes()).toContain('active')
    expect(steps[3].classes()).toContain('is-upcoming')
    expect(studentWrapper.get('[data-testid="roadmap-progress-summary"]').text()).toContain('已完成 2/4 科')

    await studentWrapper.setProps({ persona: { kind: 'STUDENT', learningStage: 5, reviewSubmitted: false } })
    const completedSteps = studentWrapper.findAll('.flow-step')
    expect(completedSteps.every((step) => step.classes().includes('is-completed'))).toBe(true)
    expect(studentWrapper.get('[data-testid="roadmap-progress-summary"]').text()).toContain('4/4')
  })

  it('supports expanding all stages for side-by-side comparison and collapsing back to active stage', async () => {
    const wrapper = mountFlow({ kind: 'STUDENT', learningStage: 2 })
    const toggleAll = wrapper.get('[data-testid="roadmap-toggle-all"]')

    expect(toggleAll.attributes('aria-expanded')).toBe('false')
    await toggleAll.trigger('click')

    expect(toggleAll.attributes('aria-expanded')).toBe('true')
    for (const id of [1, 2, 3, 4]) {
      expect(wrapper.get(`#learning-flow-stage-${id}-detail`).element.style.display).toBe('')
    }

    await toggleAll.trigger('click')
    expect(toggleAll.attributes('aria-expanded')).toBe('false')
    expect(wrapper.get('#learning-flow-stage-2-detail').element.style.display).toBe('')
    expect(wrapper.get('#learning-flow-stage-1-detail').element.style.display).toBe('none')
  })

  it('displays structured exam specs, core items, practical tips, and emits real stage quick actions', async () => {
    const wrapper = mountFlow({ kind: 'GUEST' })
    await wrapper.get('[data-testid="roadmap-toggle-all"]').trigger('click')

    expect(wrapper.get('[data-testid="stage-1-specs"]').text()).toContain('90 分')
    expect(wrapper.get('[data-testid="stage-2-topics"]').text()).toContain('倒车入库')
    expect(wrapper.get('[data-testid="stage-2-topics"]').text()).toContain('侧方停车')
    expect(wrapper.get('[data-testid="stage-3-topics"]').text()).toContain('模拟灯光')
    expect(wrapper.get('[data-testid="stage-4-specs"]').text()).toContain('50 题')
    expect(wrapper.get('[data-testid="stage-1-tips"]').text().length).toBeGreaterThan(10)

    await wrapper.get('[data-testid="stage-1-primary-action"]').trigger('click')
    expect(wrapper.emitted('start-practice')).toEqual([[{ subject: 1 }]])

    await wrapper.get('[data-testid="stage-2-primary-action"]').trigger('click')
    expect(wrapper.emitted('find-school')).toHaveLength(1)

    await wrapper.get('[data-testid="stage-3-primary-action"]').trigger('click')
    expect(wrapper.emitted('open-lighting')).toHaveLength(1)

    await wrapper.get('[data-testid="stage-4-primary-action"]').trigger('click')
    expect(wrapper.emitted('start-practice')).toEqual([[{ subject: 1 }], [{ subject: 4 }]])

    await wrapper.get('[data-testid="stage-2-ai-action"]').trigger('click')
    expect(wrapper.emitted('ask-ai')?.[0]?.[0]).toContain('科目二')
  })
})

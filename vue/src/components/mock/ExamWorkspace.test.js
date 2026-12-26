import { mount } from '@vue/test-utils'
import { KeepAlive, defineComponent, h, nextTick, ref } from 'vue'
import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'
import ExamWorkspace from './ExamWorkspace.vue'

const state = () => ({
  subject: 1,
  startedMode: 'SIMULATION',
  currentIndex: 1,
  questions: [{ id: 1, title: '题目一' }, { id: 2, title: '题目二' }, { id: 3, title: '题目三' }],
  answers: { 2: 'A' },
  confirmed: {},
  feedbackByQuestion: {},
  favoriteByQuestion: {},
  markedByQuestion: {},
  remainingSec: 100,
  checking: false,
  submitting: false,
  error: null,
})

const stubs = {
  'el-button': { props: ['disabled', 'loading'], template: '<button :disabled="disabled"><slot /></button>' },
  'el-progress': { template: '<div />' },
  'el-drawer': {
    inheritAttrs: false,
    props: ['modelValue'],
    template: '<div v-if="modelValue" data-testid="answer-sheet-drawer" v-bind="$attrs"><slot /></div>',
  },
  ExamQuestion: {
    props: ['submitting'],
    template: '<div data-question :data-submitting="String(submitting)" />',
  },
  ExamAnswerSheet: {
    template: '<button data-jump @click="$emit(\'jump\', 2)">跳题</button>',
    emits: ['jump'],
  },
}

describe('ExamWorkspace', () => {
  it('announces only countdown thresholds through a dedicated live region', async () => {
    const wrapper = mount(ExamWorkspace, { props: { state: { ...state(), remainingSec: 300 } }, global: { stubs } })

    expect(wrapper.get('.workspace-meta').attributes('aria-live')).toBeUndefined()
    expect(wrapper.get('[data-countdown-live]').attributes('aria-live')).toBe('assertive')
    expect(wrapper.get('[data-countdown-live]').text()).toContain('还剩5分钟')

    await wrapper.setProps({ state: { ...state(), remainingSec: 299 } })
    expect(wrapper.get('[data-countdown-live]').text()).toBe('')

    await wrapper.setProps({ state: { ...state(), remainingSec: 60 } })
    expect(wrapper.get('[data-countdown-live]').text()).toContain('还剩1分钟')

    await wrapper.setProps({ state: { ...state(), remainingSec: 0 } })
    expect(wrapper.get('[data-countdown-live]').text()).toContain('考试时间已结束')
  })

  it('closes the mobile answer sheet when Escape is pressed', async () => {
    const wrapper = mount(ExamWorkspace, { props: { state: state() }, global: { stubs } })

    await wrapper.get('.mobile-sheet-button').trigger('click')
    expect(wrapper.find('[data-testid="answer-sheet-drawer"]').exists()).toBe(true)

    await wrapper.get('[data-testid="answer-sheet-drawer"]').trigger('keydown', { key: 'Escape' })

    expect(wrapper.find('[data-testid="answer-sheet-drawer"]').exists()).toBe(false)
  })

  it('keeps mobile operation controls sticky, safe-area aware, and motion accessible', () => {
    const source = readFileSync('src/components/mock/ExamWorkspace.vue', 'utf8')

    expect(source).toContain('position: sticky')
    expect(source).toContain('env(safe-area-inset-bottom)')
    expect(source).toContain('padding-bottom: calc(84px + env(safe-area-inset-bottom))')
    expect(source).toContain('@media (prefers-reduced-motion: reduce)')
    expect(source).toContain('animation: none')
  })

  it('emits previous, next, and answer-sheet jump actions', async () => {
    const wrapper = mount(ExamWorkspace, { props: { state: state() }, global: { stubs } })
    const button = (label) => wrapper.findAll('button').find((item) => item.text() === label)

    await button('上一题').trigger('click')
    await button('下一题').trigger('click')
    await wrapper.get('[data-jump]').trigger('click')

    expect(wrapper.emitted('previous')).toHaveLength(1)
    expect(wrapper.emitted('next')).toHaveLength(1)
    expect(wrapper.emitted('jump')).toEqual([[2]])
  })

  it('passes the submitting state to the question options', () => {
    const wrapper = mount(ExamWorkspace, { props: { state: { ...state(), submitting: true } }, global: { stubs } })

    expect(wrapper.get('[data-question]').attributes('data-submitting')).toBe('true')
  })

  it('asks for confirmation before submitting the last simulation question', async () => {
    const wrapper = mount(ExamWorkspace, { props: { state: { ...state(), currentIndex: 2 } }, global: { stubs } })
    const button = (label) => wrapper.findAll('button').find((item) => item.text() === label)

    await button('交卷').trigger('click')
    expect(wrapper.emitted('next')).toBeUndefined()
    expect(wrapper.get('[role="alertdialog"]').text()).toContain('确认交卷')
    expect(wrapper.get('[role="alertdialog"] button[data-submit-confirm]').text()).toContain('确认交卷')
    expect(wrapper.get('[role="alertdialog"]').text()).toContain('继续答题')

    await wrapper.get('[data-submit-confirm]').trigger('click')
    expect(wrapper.emitted('next')).toHaveLength(1)
  })

  it('renders a modal confirmation with focus management and isolates the answer controls', async () => {
    const wrapper = mount(ExamWorkspace, { attachTo: document.body, props: { state: { ...state(), currentIndex: 2, phase: 'ACTIVE' } }, global: { stubs } })
    const button = (label) => wrapper.findAll('button').find((item) => item.text() === label)
    const submit = button('交卷')
    submit.element.focus()

    await submit.trigger('click')
    await nextTick()
    await nextTick()
    const dialog = wrapper.get('[role="alertdialog"]')
    expect(dialog.attributes()).toMatchObject({ 'aria-modal': 'true', tabindex: '-1' })
    expect(dialog.attributes('aria-labelledby')).toBe('submit-confirmation-title')
    expect(dialog.attributes('aria-describedby')).toBe('submit-confirmation-description')
    expect(document.activeElement).toBe(dialog.element)
    expect(wrapper.get('.workspace-body').attributes('inert')).toBeDefined()

    await dialog.trigger('keydown', { key: 'Escape' })
    expect(wrapper.find('[role="alertdialog"]').exists()).toBe(false)
    expect(document.activeElement).toBe(submit.element)
  })

  it('restores focus to the submit trigger when confirmation is accepted', async () => {
    const wrapper = mount(ExamWorkspace, { attachTo: document.body, props: { state: { ...state(), currentIndex: 2, phase: 'ACTIVE' } }, global: { stubs } })
    const button = (label) => wrapper.findAll('button').find((item) => item.text() === label)
    const submit = button('交卷')
    submit.element.focus()

    await submit.trigger('click')
    await nextTick()
    await wrapper.get('[data-submit-confirm]').trigger('click')
    await nextTick()

    expect(document.activeElement).toBe(submit.element)
    expect(document.activeElement?.isConnected).toBe(true)
  })

  it('only prevents Escape inside the submit confirmation', async () => {
    const wrapper = mount(ExamWorkspace, { props: { state: { ...state(), currentIndex: 2, phase: 'ACTIVE' } }, global: { stubs } })
    const button = (label) => wrapper.findAll('button').find((item) => item.text() === label)

    await button('交卷').trigger('click')
    await nextTick()
    const dialog = wrapper.get('[role="alertdialog"]')
    const tabEvent = new KeyboardEvent('keydown', { key: 'Tab', bubbles: true, cancelable: true })
    const escapeEvent = new KeyboardEvent('keydown', { key: 'Escape', bubbles: true, cancelable: true })
    const propagatedKeys = []
    const parent = dialog.element.parentElement
    parent.addEventListener('keydown', (event) => propagatedKeys.push(event.key))

    dialog.element.dispatchEvent(tabEvent)

    expect(tabEvent.defaultPrevented).toBe(false)
    expect(wrapper.find('[role="alertdialog"]').exists()).toBe(true)
    expect(propagatedKeys).toEqual(['Tab'])

    dialog.element.dispatchEvent(escapeEvent)
    await nextTick()

    expect(escapeEvent.defaultPrevented).toBe(true)
    expect(wrapper.find('[role="alertdialog"]').exists()).toBe(false)
  })

  it('traps focus only when Tab would leave the confirmation boundary', async () => {
    const wrapper = mount(ExamWorkspace, { attachTo: document.body, props: { state: { ...state(), currentIndex: 2, phase: 'ACTIVE' } }, global: { stubs } })
    await wrapper.findAll('button').find((item) => item.text() === '交卷').trigger('click')
    await nextTick()
    const dialog = wrapper.get('[role="alertdialog"]')
    const focusables = dialog.element.querySelectorAll('button, [href], input, select, textarea, [tabindex]:not([tabindex="-1"])')
    const first = focusables[0]
    const last = focusables[focusables.length - 1]

    first.focus()
    const ordinaryTab = new KeyboardEvent('keydown', { key: 'Tab', bubbles: true, cancelable: true })
    first.dispatchEvent(ordinaryTab)
    expect(ordinaryTab.defaultPrevented).toBe(false)

    first.focus()
    const backwards = new KeyboardEvent('keydown', { key: 'Tab', shiftKey: true, bubbles: true, cancelable: true })
    first.dispatchEvent(backwards)
    expect(backwards.defaultPrevented).toBe(true)
    expect(document.activeElement).toBe(last)

    last.focus()
    const forwards = new KeyboardEvent('keydown', { key: 'Tab', bubbles: true, cancelable: true })
    last.dispatchEvent(forwards)
    expect(forwards.defaultPrevented).toBe(true)
    expect(document.activeElement).toBe(first)
  })

  it('leaves Tab untouched when the confirmation has no focusable controls', async () => {
    const wrapper = mount(ExamWorkspace, { attachTo: document.body, props: { state: { ...state(), currentIndex: 2, phase: 'ACTIVE' } }, global: { stubs } })
    await wrapper.findAll('button').find((item) => item.text() === '交卷').trigger('click')
    await nextTick()
    const dialog = wrapper.get('[role="alertdialog"]')
    dialog.element.querySelectorAll('button').forEach((element) => element.remove())
    const tab = new KeyboardEvent('keydown', { key: 'Tab', bubbles: true, cancelable: true })
    dialog.element.dispatchEvent(tab)
    expect(tab.defaultPrevented).toBe(false)
    expect(wrapper.find('[role="alertdialog"]').exists()).toBe(true)
  })

  it('ignores disabled, hidden, aria-hidden, aria-disabled, disabled-fieldset, inert, and disconnected controls', async () => {
    const wrapper = mount(ExamWorkspace, { attachTo: document.body, props: { state: { ...state(), currentIndex: 2, phase: 'ACTIVE' } }, global: { stubs } })
    await wrapper.findAll('button').find((item) => item.text() === '交卷').trigger('click')
    await nextTick()
    const dialog = wrapper.get('[role="alertdialog"]').element
    const disabled = document.createElement('button')
    disabled.disabled = true
    const hidden = document.createElement('button')
    hidden.hidden = true
    const ariaHidden = document.createElement('button')
    ariaHidden.setAttribute('aria-hidden', 'true')
    const ariaDisabled = document.createElement('button')
    ariaDisabled.setAttribute('aria-disabled', 'true')
    const fieldset = document.createElement('fieldset')
    fieldset.disabled = true
    fieldset.appendChild(document.createElement('button'))
    const inert = document.createElement('div')
    inert.setAttribute('inert', '')
    inert.appendChild(document.createElement('button'))
    const disconnected = document.createElement('button')
    dialog.append(disabled, hidden, ariaHidden, ariaDisabled, fieldset, inert, disconnected)
    disconnected.remove()

    const validLast = dialog.querySelector('.submit-confirmation-actions button:last-child')
    validLast.focus()
    const tab = new KeyboardEvent('keydown', { key: 'Tab', bubbles: true, cancelable: true })
    validLast.dispatchEvent(tab)

    expect(tab.defaultPrevented).toBe(true)
    expect(document.activeElement).toBe(dialog.querySelector('button:not([disabled])'))
  })

  it('does not submit when the last-question state drifts before confirmation', async () => {
    const currentState = { ...state(), currentIndex: 2, phase: 'ACTIVE' }
    const wrapper = mount(ExamWorkspace, { props: { state: currentState }, global: { stubs } })
    const button = (label) => wrapper.findAll('button').find((item) => item.text() === label)
    await button('交卷').trigger('click')
    await nextTick()
    currentState.currentIndex = 0
    await wrapper.get('[data-submit-confirm]').trigger('click')
    expect(wrapper.emitted('next')).toBeUndefined()
  })

  it('merges mobile-sheet-button inside the single sticky workspace-nav bar and positions submit confirmation as a fixed modal', () => {
    const wrapper = mount(ExamWorkspace, { props: { state: state() }, global: { stubs } })
    const nav = wrapper.get('.workspace-nav')
    expect(nav.find('.mobile-sheet-button').exists()).toBe(true)

    const source = readFileSync('src/components/mock/ExamWorkspace.vue', 'utf8')
    const stickyMatches = source.match(/position:\s*sticky/g) || []
    expect(stickyMatches).toHaveLength(1)
    expect(source).toMatch(/\.submit-confirmation-backdrop\s*\{[^}]*position:\s*fixed/)
    expect(source).toMatch(/\.submit-confirmation\s*\{[^}]*position:\s*fixed/)
    expect(source).toContain(':deep(.el-button + .el-button)')
  })

  it('closes the mobile answer sheet drawer and cancels submit confirmation on KeepAlive deactivation', async () => {
    const activeView = ref('workspace')
    const currentState = { ...state(), currentIndex: 2, phase: 'ACTIVE' }
    const OtherView = defineComponent({ name: 'OtherView', render: () => h('div', 'other') })
    const Host = defineComponent({
      setup() {
        return () =>
          h(KeepAlive, null, {
            default: () =>
              activeView.value === 'workspace'
                ? h(ExamWorkspace, { key: 'workspace', state: currentState })
                : h(OtherView, { key: 'other' }),
          })
      },
    })

    const wrapper = mount(Host, { attachTo: document.body, global: { stubs } })
    await nextTick()

    await wrapper.get('.mobile-sheet-button').trigger('click')
    expect(wrapper.find('[data-testid="answer-sheet-drawer"]').exists()).toBe(true)

    await wrapper.findAll('button').find((item) => item.text() === '交卷').trigger('click')
    await nextTick()
    expect(wrapper.find('[role="alertdialog"]').exists()).toBe(true)

    activeView.value = 'other'
    await nextTick()

    activeView.value = 'workspace'
    await nextTick()
    expect(wrapper.find('[data-testid="answer-sheet-drawer"]').exists()).toBe(false)
    expect(wrapper.find('[role="alertdialog"]').exists()).toBe(false)
  })

  it('displays SMART_DRILL mode label, drillPlan banner, and passes allowTutor=false only in SIMULATION', () => {
    const questionPropStubs = {
      ...stubs,
      ExamQuestion: {
        props: ['submitting', 'allowTutor', 'guest', 'sessionId'],
        template: '<div data-question :data-allow-tutor="String(allowTutor)" :data-guest="String(guest)" :data-session-id="sessionId" />',
      },
    }

    const simWrapper = mount(ExamWorkspace, {
      props: { state: { ...state(), startedMode: 'SIMULATION', sessionId: 'sim-1' }, guest: true },
      global: { stubs: questionPropStubs },
    })
    expect(simWrapper.get('[data-question]').attributes('data-allow-tutor')).toBe('false')
    expect(simWrapper.get('[data-question]').attributes('data-guest')).toBe('true')
    expect(simWrapper.find('[data-testid="workspace-drill-plan"]').exists()).toBe(false)

    const drillWrapper = mount(ExamWorkspace, {
      props: {
        state: {
          ...state(),
          startedMode: 'SMART_DRILL',
          sessionId: 'drill-1',
          drillPlan: { strategyLabel: '高频错题 + 相似变体', focusChapters: ['交通标志'], vectorEngineUsed: true },
        },
        guest: false,
      },
      global: { stubs: questionPropStubs },
    })
    expect(drillWrapper.get('.mode-label').text()).toBe('AI 靶向特训')
    expect(drillWrapper.get('[data-testid="workspace-drill-plan"]').text()).toContain('高频错题 + 相似变体')
    expect(drillWrapper.get('[data-testid="workspace-drill-plan"]').text()).toContain('交通标志')
    expect(drillWrapper.get('[data-question]').attributes('data-allow-tutor')).toBe('true')
    expect(drillWrapper.get('[data-question]').attributes('data-session-id')).toBe('drill-1')
  })
})

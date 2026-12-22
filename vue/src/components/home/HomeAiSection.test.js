import { mount } from '@vue/test-utils'
import { describe, expect, it, vi } from 'vitest'
import HomeAiSection from './HomeAiSection.vue'

function makeAiChatPanelStub(focusSpy = vi.fn()) {
  return {
    name: 'AiChatPanel',
    props: ['roleLabel', 'description', 'prompts', 'showHeader', 'variant'],
    methods: {
      focusInput(options) {
        focusSpy(options)
      },
    },
    template: `
      <div data-testid="ai-chat-panel">
        <button v-for="prompt in prompts" :key="prompt" type="button">{{ prompt }}</button>
      </div>
    `,
  }
}

describe('HomeAiSection', () => {
  it('passes role label, description, prompts, and hero variant to AiChatPanel unchanged', () => {
    const aiChatPanelStub = makeAiChatPanelStub()
    const props = {
      roleLabel: '游客',
      description: '可咨询公开驾考知识，不读取任何个人数据。',
      prompts: ['科目一交通标志怎么记？', '报名驾校需要哪些材料？'],
    }
    const wrapper = mount(HomeAiSection, {
      props,
      global: { stubs: { AiChatPanel: aiChatPanelStub } },
    })

    const panel = wrapper.findComponent(aiChatPanelStub)

    expect(panel.exists()).toBe(true)
    expect(panel.props()).toMatchObject({ ...props, showHeader: false, variant: 'hero' })
    expect(wrapper.get('#ai-title').text()).toBe('AI 学车助手')
    expect(wrapper.get('.role-badge').text()).toBe('游客模式')
    expect(wrapper.get('.ai-description').text()).toBe(props.description)
    expect(panel.findAll('button').map((button) => button.text())).toEqual(props.prompts)
  })

  it('places the flagship AI workbench frame above the three role cards and forwards focusInput()', () => {
    const focusSpy = vi.fn()
    const aiChatPanelStub = makeAiChatPanelStub(focusSpy)
    const wrapper = mount(HomeAiSection, {
      props: { roleLabel: '游客', description: '公开咨询', prompts: [] },
      global: { stubs: { AiChatPanel: aiChatPanelStub } },
    })

    const workbench = wrapper.get('.ai-workbench-frame').element
    const roleGrid = wrapper.get('.ai-role-grid').element
    expect(workbench.compareDocumentPosition(roleGrid) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()

    expect(typeof wrapper.vm.focusInput).toBe('function')
    wrapper.vm.focusInput({ preventScroll: true })
    expect(focusSpy).toHaveBeenCalledWith({ preventScroll: true })
  })

  it('renders three role AI highlight cards and routes conversion actions by auth state', async () => {
    const aiChatPanelStub = makeAiChatPanelStub()
    const guestWrapper = mount(HomeAiSection, {
      props: { roleLabel: '游客', description: '公开咨询', prompts: [], authenticated: false },
      global: { stubs: { AiChatPanel: aiChatPanelStub } },
    })

    await guestWrapper.get('[data-testid="ai-role-student-cta"]').trigger('click')
    await guestWrapper.get('[data-testid="ai-role-coach-cta"]').trigger('click')
    await guestWrapper.get('[data-testid="ai-role-school-cta"]').trigger('click')

    expect(guestWrapper.emitted('register-student')).toHaveLength(1)
    expect(guestWrapper.emitted('register-coach')).toHaveLength(1)
    expect(guestWrapper.emitted('register-school')).toHaveLength(1)

    const authWrapper = mount(HomeAiSection, {
      props: { roleLabel: '教练', description: '教练咨询', prompts: [], authenticated: true },
      global: { stubs: { AiChatPanel: aiChatPanelStub } },
    })

    await authWrapper.get('[data-testid="ai-role-school-cta"]').trigger('click')
    expect(authWrapper.emitted('open-workspace')).toHaveLength(1)
  })
})

import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'
import HomeAiSection from './HomeAiSection.vue'

const aiChatPanelStub = {
  name: 'AiChatPanel',
  props: ['roleLabel', 'description', 'prompts', 'showHeader'],
  template: `
    <div data-testid="ai-chat-panel">
      <button v-for="prompt in prompts" :key="prompt" type="button">{{ prompt }}</button>
    </div>
  `,
}

describe('HomeAiSection', () => {
  it('passes role label, description, and prompts to AiChatPanel unchanged', () => {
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
    expect(panel.props()).toMatchObject(props)
    expect(panel.props('showHeader')).toBe(false)
    expect(wrapper.get('#ai-title').text()).toBe('AI 学车助手')
    expect(wrapper.get('.role-badge').text()).toBe('游客模式')
    expect(wrapper.get('.ai-description').text()).toBe(props.description)
    expect(panel.findAll('button').map((button) => button.text())).toEqual(props.prompts)
  })
})

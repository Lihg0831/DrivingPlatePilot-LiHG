import { readFileSync } from 'node:fs'
import { createPinia, setActivePinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import * as api from '@/api/ai'
import * as guestStorage from '@/features/ai/guestChatStorage'
import { useUserStore } from '@/stores/user'
import AiChatPanel from './AiChatPanel.vue'

vi.mock('@/api/ai', () => ({
  aiChat: vi.fn(),
  aiChatStream: vi.fn(),
  createAiConversation: vi.fn(),
  aiConversations: vi.fn(),
  aiConversationMessages: vi.fn(),
  deleteAiConversation: vi.fn(),
}))

vi.mock('@/features/ai/guestChatStorage', () => ({
  loadGuestChat: vi.fn(),
  saveGuestChat: vi.fn(),
  clearGuestChat: vi.fn(),
}))

const panelStubs = {
  AiConversationList: { template: '<div data-testid="conversation-list" />' },
  ElTag: { template: '<span><slot /></span>' },
  ElAlert: { template: '<div class="el-alert">{{ title }}</div>', props: ['title'] },
  ElEmpty: { template: '<div class="el-empty">{{ description }}</div>', props: ['description'] },
  ElDrawer: { template: '<div><slot /></div>', props: ['modelValue'] },
  ElButton: {
    template: '<button type="button" :disabled="disabled" @click="$emit(\'click\', $event)"><slot /></button>',
    props: ['disabled', 'loading', 'type', 'text', 'icon'],
    emits: ['click'],
  },
  ElInput: {
    template: '<textarea :value="modelValue" @input="$emit(\'update:modelValue\', $event.target.value)" />',
    props: ['modelValue', 'type', 'autosize', 'placeholder'],
    emits: ['update:modelValue', 'keydown'],
  },
}

function mountPanel({ token = '', roleCode = '' } = {}) {
  const pinia = createPinia()
  setActivePinia(pinia)
  const store = useUserStore()
  store.token = token
  store.user = roleCode ? { roleCode } : null

  return mount(AiChatPanel, {
    props: {
      roleLabel: '学员',
      description: '驾考智能问答',
      prompts: ['科目一怎么备考？'],
    },
    global: {
      plugins: [pinia],
      directives: {
        loading: () => {},
      },
      stubs: panelStubs,
    },
  })
}

describe('AiChatPanel', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    guestStorage.loadGuestChat.mockReturnValue([])
    api.aiConversations.mockResolvedValue({ items: [], total: 0 })
    api.aiConversationMessages.mockResolvedValue({ items: [], hasMore: false, nextBeforeId: null })
  })

  it('defaults its header to visible for existing callers', () => {
    expect(AiChatPanel.props).toHaveProperty('showHeader')
    expect(AiChatPanel.props.showHeader.default).toBe(true)
  })

  it('sends homepage messages through the streaming session method', () => {
    const source = readFileSync('src/components/ai/AiChatPanel.vue', 'utf8')

    expect(source).toContain('sendStream,')
    expect(source).toContain('await sendStream(content)')
  })

  it('renders one thinking state inside the streaming assistant row', () => {
    const source = readFileSync('src/components/ai/AiChatPanel.vue', 'utf8')

    expect(source).toContain("message.streamState === 'streaming'")
    expect(source).toContain('正在思考...')
    expect(source).toContain('重试本轮')
    expect(source).not.toContain('<article v-if="sending"')
    expect(source).toContain('retryLast')
  })

  it('uses the shared 45 second Agent timeout constant', () => {
    const source = readFileSync('src/api/ai.js', 'utf8')

    expect(source).toContain('export const DRIVING_AGENT_TIMEOUT_MS = 45_000')
    expect(source).toContain('timeout: DRIVING_AGENT_TIMEOUT_MS')
  })

  it('renders a RAG unavailable notice when assistant capabilities include RAG_UNAVAILABLE', async () => {
    guestStorage.loadGuestChat.mockReturnValue([
      { id: 'u1', role: 'user', content: '科目一怎么复习？' },
      {
        id: 'a1',
        role: 'assistant',
        content: '建议先按章节刷题，再做错题复盘。',
        sources: [],
        capabilities: ['RAG_UNAVAILABLE'],
      },
    ])

    const wrapper = mountPanel()
    await flushPromises()

    const assistantBubble = wrapper.get('article.ai-bubble.assistant')
    expect(assistantBubble.get('.ai-text').text()).toBe('建议先按章节刷题，再做错题复盘。')
    expect(assistantBubble.get('[data-testid="rag-unavailable-notice"]').text()).toBe('本次回答未引用题库证据')
    expect(assistantBubble.find('.ai-sources').exists()).toBe(false)
  })

  it('does not render the RAG unavailable notice when RAG_UNAVAILABLE is absent or sources are present', async () => {
    guestStorage.loadGuestChat.mockReturnValue([
      {
        id: 'a1',
        role: 'assistant',
        content: '按规定变更车道应提前开启转向灯。',
        sources: [{ id: 1, questionId: 101, subject: 1, chapter: '安全行车' }],
        capabilities: ['RAG_ENABLED'],
      },
      {
        id: 'a2',
        role: 'assistant',
        content: '普通回答内容。',
        sources: [],
      },
    ])

    const wrapper = mountPanel()
    await flushPromises()

    expect(wrapper.find('[data-testid="rag-unavailable-notice"]').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('本次回答未引用题库证据')
    expect(wrapper.get('.ai-sources').text()).toContain('题目 101')
  })

  it('preserves RAG_UNAVAILABLE capability from streaming complete payload on rendered assistant message', async () => {
    api.aiChatStream.mockImplementation(async (payload, { onEvent }) => {
      const response = {
        turnId: payload.turnId,
        reply: '倒车入库请控制好离合速度。',
        model: 'deepseek-chat',
        sources: [],
        capabilities: ['RAG_UNAVAILABLE'],
      }
      onEvent({ event: 'delta', data: { content: '倒车入库请控制好离合速度。' } })
      onEvent({ event: 'complete', data: response })
      return response
    })

    const wrapper = mountPanel()
    await flushPromises()

    await wrapper.get('textarea').setValue('倒车入库技巧')
    const sendButton = wrapper.findAll('button').find((button) => button.text().includes('发送'))
    await sendButton.trigger('click')
    await flushPromises()

    const assistantBubble = wrapper.get('article.ai-bubble.assistant')
    expect(assistantBubble.get('.ai-text').text()).toBe('倒车入库请控制好离合速度。')
    expect(assistantBubble.get('[data-testid="rag-unavailable-notice"]').text()).toBe('本次回答未引用题库证据')
    expect(assistantBubble.find('.ai-sources').exists()).toBe(false)
  })

  it('preserves RAG_UNAVAILABLE capability from streaming persisted payload on rendered assistant message', async () => {
    api.aiConversations.mockResolvedValue({ items: [{ id: 7, title: '新对话' }], total: 1 })
    api.aiConversationMessages.mockResolvedValue({ items: [], hasMore: false, nextBeforeId: null })
    api.aiChatStream.mockImplementation(async (payload, { onEvent }) => {
      onEvent({ event: 'start', data: { conversationId: 7 } })
      onEvent({ event: 'delta', data: { content: '保持车距并观察后视镜。' } })
      onEvent({
        event: 'complete',
        data: {
          conversationId: 7,
          turnId: payload.turnId,
          reply: '保持车距并观察后视镜。',
          model: 'deepseek-chat',
          sources: [],
        },
      })
      onEvent({
        event: 'persisted',
        data: {
          conversationId: 7,
          turnId: payload.turnId,
          userMessageId: 21,
          assistantMessageId: 22,
          reply: '保持车距并观察后视镜。',
          model: 'deepseek-chat',
          sources: [],
          capabilities: ['RAG_UNAVAILABLE'],
        },
      })
      return {
        conversationId: 7,
        turnId: payload.turnId,
        userMessageId: 21,
        assistantMessageId: 22,
        reply: '保持车距并观察后视镜。',
        model: 'deepseek-chat',
        sources: [],
        capabilities: ['RAG_UNAVAILABLE'],
      }
    })

    const wrapper = mountPanel({ token: 'jwt-token', roleCode: 'STUDENT' })
    await flushPromises()

    await wrapper.get('textarea').setValue('变道注意事项')
    const sendButton = wrapper.findAll('button').find((button) => button.text().includes('发送'))
    await sendButton.trigger('click')
    await flushPromises()

    const assistantBubble = wrapper.get('article.ai-bubble.assistant')
    expect(assistantBubble.get('.ai-text').text()).toBe('保持车距并观察后视镜。')
    expect(assistantBubble.get('[data-testid="rag-unavailable-notice"]').text()).toBe('本次回答未引用题库证据')
    expect(assistantBubble.find('.ai-sources').exists()).toBe(false)
  })
})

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
  aiInitialSuggestions: vi.fn(),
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
  ElDrawer: {
    template: '<div><slot /></div>',
    props: {
      modelValue: Boolean,
      appendToBody: Boolean,
    },
  },
  ElButton: {
    template: '<button type="button" :disabled="disabled" @click="$emit(\'click\', $event)"><slot /></button>',
    props: ['disabled', 'loading', 'type', 'text', 'icon'],
    emits: ['click'],
  },
  ElInput: {
    template: '<textarea :value="modelValue" @input="$emit(\'update:modelValue\', $event.target.value)" @keydown="$emit(\'keydown\', $event)" />',
    props: ['modelValue', 'type', 'autosize', 'placeholder'],
    emits: ['update:modelValue', 'keydown'],
  },
}

function mountPanel({ token = '', roleCode = '', variant, prompts = ['科目一怎么备考？'], attachTo } = {}) {
  const pinia = createPinia()
  setActivePinia(pinia)
  const store = useUserStore()
  store.token = token
  store.user = roleCode ? { roleCode } : null

  return mount(AiChatPanel, {
    ...(attachTo ? { attachTo } : {}),
    props: {
      roleLabel: '学员',
      description: '驾考智能问答',
      prompts,
      ...(variant !== undefined ? { variant } : {}),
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
    api.aiInitialSuggestions.mockResolvedValue({ roleCode: 'GUEST', suggestions: [] })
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

  it('AC-UI-03: renders assistant Markdown safely without exposing raw markers while keeping user messages plain text', async () => {
    guestStorage.loadGuestChat.mockReturnValue([
      { id: 'u1', role: 'user', content: '**用户原文不解析**' },
      {
        id: 'a1',
        role: 'assistant',
        content: '✅ **考前3天**\n- 全真模拟2-3次\n- 熟记个性化点位\n\n<script>alert(1)</script><img src=x onerror=alert(1)>**安全建议**',
        sources: [],
      },
      {
        id: 'a2',
        role: 'assistant',
        content: '',
        streamState: 'streaming',
        sources: [],
      },
    ])

    const wrapper = mountPanel()
    await flushPromises()

    const userText = wrapper.get('article.ai-bubble.user .ai-text')
    expect(userText.text()).toBe('**用户原文不解析**')
    expect(userText.find('strong').exists()).toBe(false)

    const assistantBubbles = wrapper.findAll('article.ai-bubble.assistant')
    const firstAssistant = assistantBubbles[0].get('.ai-text')
    expect(firstAssistant.classes()).toContain('ai-markdown')
    expect(firstAssistant.findAll('strong').map((el) => el.text())).toEqual(['考前3天', '安全建议'])
    expect(firstAssistant.findAll('ul li').map((el) => el.text())).toEqual(['全真模拟2-3次', '熟记个性化点位'])
    expect(firstAssistant.text()).not.toContain('**')
    expect(firstAssistant.html()).not.toContain('<script')
    expect(firstAssistant.html()).not.toContain('onerror')

    expect(assistantBubbles[1].get('.ai-text').text()).toBe('正在思考...')
  })

  it('AC-UI-03: allows collapsing and expanding the conversation sidebar on desktop to widen the chat area', async () => {
    api.aiConversations.mockResolvedValue({ items: [{ id: 7, title: '科目二练车' }], total: 1 })
    api.aiConversationMessages.mockResolvedValue({ items: [], hasMore: false, nextBeforeId: null })

    const wrapper = mountPanel({ token: 'jwt-token', roleCode: 'STUDENT' })
    await flushPromises()

    const shell = wrapper.get('.ai-shell')
    const toggleBtn = wrapper.get('[data-testid="toggle-conversation-sidebar"]')

    expect(shell.classes()).not.toContain('is-sidebar-collapsed')
    expect(wrapper.find('.ai-conversation-column').exists()).toBe(true)

    await toggleBtn.trigger('click')
    expect(shell.classes()).toContain('is-sidebar-collapsed')
    expect(wrapper.find('.ai-conversation-column').exists()).toBe(false)
    expect(wrapper.find('[data-testid="collapsed-new-conversation"]').exists()).toBe(true)

    await toggleBtn.trigger('click')
    expect(shell.classes()).not.toContain('is-sidebar-collapsed')
    expect(wrapper.find('.ai-conversation-column').exists()).toBe(true)
  })

  it('keeps showing 正在思考... on whitespace-only streaming chunks and constrains Markdown tables with horizontal scroll', async () => {
    guestStorage.loadGuestChat.mockReturnValue([
      {
        id: 'a-ws',
        role: 'assistant',
        content: ' \n  ',
        streamState: 'streaming',
        sources: [],
      },
    ])

    const wrapper = mountPanel()
    await flushPromises()

    expect(wrapper.get('article.ai-bubble.assistant .ai-text').text()).toBe('正在思考...')

    const source = readFileSync('src/components/ai/AiChatPanel.vue', 'utf8')
    expect(source).toMatch(/\.ai-text\s*\{[^}]*min-width:\s*0;[^}]*max-width:\s*100%;/)
    expect(source).toMatch(/\.ai-markdown\s+:deep\(table\)\s*\{[^}]*overflow-x:\s*auto;/)
  })

  it('teleports the mobile conversation history drawer to document body', async () => {
    const wrapper = mountPanel({ token: 'jwt-token', roleCode: 'STUDENT' })
    await flushPromises()

    const drawer = wrapper.findComponent(panelStubs.ElDrawer)
    expect(drawer.exists()).toBe(true)
    expect(drawer.props('appendToBody')).toBe(true)
  })

  it('sends on Enter, preserves newline on Shift+Enter, and ignores IME composing Enter', async () => {
    api.aiChatStream.mockImplementation(async (payload, { onEvent }) => {
      const response = {
        turnId: payload.turnId,
        reply: '已收到问题。',
        model: 'qwen-plus',
        sources: [],
      }
      onEvent({ event: 'complete', data: response })
      return response
    })

    const wrapper = mountPanel()
    await flushPromises()
    const textarea = wrapper.get('textarea')

    await textarea.setValue('第一行')
    const shiftEnter = new KeyboardEvent('keydown', { key: 'Enter', shiftKey: true, cancelable: true })
    textarea.element.dispatchEvent(shiftEnter)
    await flushPromises()
    expect(shiftEnter.defaultPrevented).toBe(false)
    expect(api.aiChatStream).not.toHaveBeenCalled()

    const composingEnter = new KeyboardEvent('keydown', { key: 'Enter', isComposing: true, cancelable: true })
    textarea.element.dispatchEvent(composingEnter)
    await flushPromises()
    expect(composingEnter.defaultPrevented).toBe(false)
    expect(api.aiChatStream).not.toHaveBeenCalled()

    const plainEnter = new KeyboardEvent('keydown', { key: 'Enter', cancelable: true })
    textarea.element.dispatchEvent(plainEnter)
    await flushPromises()
    expect(plainEnter.defaultPrevented).toBe(true)
    expect(api.aiChatStream).toHaveBeenCalledTimes(1)
    expect(api.aiChatStream.mock.calls[0][0].message).toBe('第一行')
  })

  it('sends immediately when clicking a recommended prompt chip for both guest and authenticated users', async () => {
    api.aiChatStream.mockImplementation(async (payload, { onEvent }) => {
      const response = {
        turnId: payload.turnId,
        reply: '科目一建议按章节刷题。',
        model: 'qwen-plus',
        sources: [],
      }
      onEvent({ event: 'complete', data: response })
      return response
    })

    const guestWrapper = mountPanel()
    await flushPromises()
    await guestWrapper.get('.ai-prompt').trigger('click')
    await flushPromises()
    expect(api.aiChatStream).toHaveBeenCalledTimes(1)
    expect(api.aiChatStream.mock.calls[0][0].message).toBe('科目一怎么备考？')
    expect(guestWrapper.get('textarea').element.value).toBe('')

    api.aiChatStream.mockClear()
    const authWrapper = mountPanel({ token: 'jwt-token', roleCode: 'STUDENT' })
    await flushPromises()
    await authWrapper.get('.ai-inline-prompts button').trigger('click')
    await flushPromises()
    expect(api.aiChatStream).toHaveBeenCalledTimes(1)
    expect(api.aiChatStream.mock.calls[0][0].message).toBe('科目一怎么备考？')
    expect(authWrapper.get('textarea').element.value).toBe('')
  })

  it('clears the input immediately once sending starts and restores the draft only if sending fails before any output', async () => {
    let resolveStream
    api.aiChatStream.mockImplementationOnce(() => new Promise((resolve) => {
      resolveStream = resolve
    }))

    const wrapper = mountPanel()
    await flushPromises()
    const textarea = wrapper.get('textarea')

    await textarea.setValue('马上清空测试')
    const enterEvent = new KeyboardEvent('keydown', { key: 'Enter', cancelable: true })
    textarea.element.dispatchEvent(enterEvent)
    await flushPromises()

    expect(api.aiChatStream).toHaveBeenCalledTimes(1)
    expect(textarea.element.value).toBe('')

    resolveStream({ reply: '完成回答', model: 'qwen-plus', sources: [] })
    await flushPromises()
    expect(textarea.element.value).toBe('')

    api.aiChatStream.mockRejectedValueOnce(new Error('网络中断'))
    await textarea.setValue('失败保留草稿')
    const failEnter = new KeyboardEvent('keydown', { key: 'Enter', cancelable: true })
    textarea.element.dispatchEvent(failEnter)
    await flushPromises()

    expect(textarea.element.value).toBe('失败保留草稿')
  })

  it('renders live tool status, Chinese dataSources badge, and dynamic follow-up suggestions that send immediately on click', async () => {
    api.aiInitialSuggestions.mockResolvedValue({
      roleCode: 'GUEST',
      suggestions: ['武汉市哪家驾校评分最高？', 'C1 和 C2 有什么区别？'],
    })

    let resolveFirstStream
    let capturedOnEvent
    api.aiChatStream
      .mockImplementationOnce((payload, { onEvent }) => {
        capturedOnEvent = onEvent
        onEvent({ event: 'status', data: { message: '正在查询公开驾校与评分榜单…' } })
        return new Promise((resolve) => {
          resolveFirstStream = () => {
            onEvent({ event: 'delta', data: { content: '武汉兰剑驾校评分 5.0 分。' } })
            const complete = {
              turnId: payload.turnId,
              reply: '武汉兰剑驾校评分 5.0 分。',
              model: 'qwen-plus',
              sources: [],
              dataSources: ['个人错题本', '模拟考试记录'],
            }
            onEvent({ event: 'complete', data: complete })
            resolve(complete)
          }
        })
      })
      .mockImplementationOnce(async (payload, { onEvent }) => {
        const complete = { turnId: payload.turnId, reply: '第二轮回答。', model: 'qwen-plus', sources: [] }
        onEvent({ event: 'complete', data: complete })
        return complete
      })

    const wrapper = mountPanel()
    await flushPromises()

    // Cold-start dynamic suggestions override static props.prompts
    expect(wrapper.get('[data-testid="ai-prompts-title"]').text()).toBe('常见咨询')
    expect(wrapper.findAll('.ai-prompt').map((b) => b.text())).toEqual([
      '武汉市哪家驾校评分最高？',
      'C1 和 C2 有什么区别？',
    ])

    // Click first dynamic chip -> sends immediately and shows live tool status
    await wrapper.get('.ai-prompt').trigger('click')
    await flushPromises()
    expect(wrapper.get('[data-testid="ai-stream-status"]').text()).toContain('正在查询公开驾校与评分榜单…')

    // Complete stream -> renders Chinese dataSources badge and switches title to 推荐追问
    resolveFirstStream()
    await flushPromises()
    expect(wrapper.find('[data-testid="ai-stream-status"]').exists()).toBe(false)
    expect(wrapper.get('[data-testid="ai-data-sources"]').text()).toContain('数据依据：')
    expect(wrapper.get('[data-testid="ai-data-sources"]').text()).toContain('个人错题本 · 模拟考试记录')
    expect(wrapper.get('[data-testid="ai-prompts-title"]').text()).toBe('推荐追问')

    // Late SSE suggestions refresh prompt chips
    const firstTurnId = api.aiChatStream.mock.calls[0][0].turnId
    capturedOnEvent({
      event: 'suggestions',
      data: { turnId: firstTurnId, suggestions: ['对比 C1 和 C2 费用', '查看教练口碑'] },
    })
    await flushPromises()
    expect(wrapper.findAll('.ai-prompt').map((b) => b.text())).toEqual([
      '对比 C1 和 C2 费用',
      '查看教练口碑',
    ])

    // Clicking refreshed follow-up chip sends immediately
    await wrapper.get('.ai-prompt').trigger('click')
    await flushPromises()
    expect(api.aiChatStream).toHaveBeenCalledTimes(2)
    expect(api.aiChatStream.mock.calls[1][0].message).toBe('对比 C1 和 C2 费用')
  })

  it('safely ignores non-array dataSources on corrupted messages without crashing render', async () => {
    guestStorage.loadGuestChat.mockReturnValue([
      { id: 'a1', role: 'assistant', content: '正常正文', dataSources: 'corrupted-string' },
    ])

    const wrapper = mountPanel()
    await flushPromises()

    expect(wrapper.get('article.ai-bubble.assistant .ai-text').text()).toBe('正常正文')
    expect(wrapper.find('[data-testid="ai-data-sources"]').exists()).toBe(false)
  })

  it('renders full-width guest welcome cards in hero variant without duplicating sidebar prompts and handles empty prompts cleanly', async () => {
    api.aiInitialSuggestions.mockResolvedValue({
      roleCode: 'GUEST',
      suggestions: ['武汉市哪家驾校评分最高？', 'C1 和 C2 有什么区别？', '科目一怎么快速记忆？', '报名需要准备什么材料？', '第五条溢出项'],
    })
    api.aiChatStream.mockImplementation(async (payload, { onEvent }) => {
      const response = { turnId: payload.turnId, reply: '武汉兰剑驾校评分最高。', model: 'qwen-plus', sources: [] }
      onEvent({ event: 'complete', data: response })
      return response
    })

    const wrapper = mountPanel({ variant: 'hero' })
    await flushPromises()

    expect(wrapper.get('.ai-panel').classes()).toContain('ai-panel--hero')
    expect(wrapper.find('.ai-prompt-column').exists()).toBe(false)
    expect(wrapper.find('[data-testid="ai-welcome"]').exists()).toBe(true)
    const cards = wrapper.findAll('.ai-welcome-card')
    expect(cards).toHaveLength(4)
    expect(cards.map((c) => c.text())).toEqual([
      '武汉市哪家驾校评分最高？',
      'C1 和 C2 有什么区别？',
      '科目一怎么快速记忆？',
      '报名需要准备什么材料？',
    ])
    expect(wrapper.findAll('.ai-prompt')).toHaveLength(0)

    await cards[0].trigger('click')
    await flushPromises()
    expect(api.aiChatStream).toHaveBeenCalledTimes(1)
    expect(api.aiChatStream.mock.calls[0][0].message).toBe('武汉市哪家驾校评分最高？')
    expect(wrapper.find('[data-testid="ai-welcome"]').exists()).toBe(false)

    // Empty prompts edge case: welcome block renders without empty starter grid
    api.aiInitialSuggestions.mockResolvedValueOnce({ roleCode: 'GUEST', suggestions: [] })
    const emptyWrapper = mountPanel({ variant: 'hero', prompts: [] })
    await flushPromises()
    expect(emptyWrapper.find('[data-testid="ai-welcome"]').exists()).toBe(true)
    expect(emptyWrapper.find('.ai-welcome-grid').exists()).toBe(false)
    expect(emptyWrapper.find('[data-testid="ai-hero-followups"]').exists()).toBe(false)
  })

  it('shows dynamic follow-up chip bar above composer after guest messages in hero variant and sends on click', async () => {
    api.aiInitialSuggestions.mockResolvedValue({
      roleCode: 'GUEST',
      suggestions: ['初始问题 A'],
    })
    let capturedOnEvent
    api.aiChatStream
      .mockImplementationOnce(async (payload, { onEvent }) => {
        capturedOnEvent = onEvent
        const response = { turnId: payload.turnId, reply: '首轮回复。', model: 'qwen-plus', sources: [] }
        onEvent({ event: 'complete', data: response })
        return response
      })
      .mockImplementationOnce(async (payload, { onEvent }) => {
        const response = { turnId: payload.turnId, reply: '追问回复。', model: 'qwen-plus', sources: [] }
        onEvent({ event: 'complete', data: response })
        return response
      })

    const wrapper = mountPanel({ variant: 'hero' })
    await flushPromises()

    await wrapper.get('.ai-welcome-card').trigger('click')
    await flushPromises()

    const firstTurnId = api.aiChatStream.mock.calls[0][0].turnId
    capturedOnEvent({
      event: 'suggestions',
      data: { turnId: firstTurnId, suggestions: ['追问 1：C1 收费明细', '追问 2：有哪些高分教练'] },
    })
    await flushPromises()

    const followups = wrapper.get('[data-testid="ai-hero-followups"]')
    expect(followups.get('[data-testid="ai-prompts-title"]').text()).toBe('推荐追问')
    const chips = followups.findAll('button')
    expect(chips.map((b) => b.text())).toEqual(['追问 1：C1 收费明细', '追问 2：有哪些高分教练'])

    await chips[0].trigger('click')
    await flushPromises()
    expect(api.aiChatStream).toHaveBeenCalledTimes(2)
    expect(api.aiChatStream.mock.calls[1][0].message).toBe('追问 1：C1 收费明细')
  })

  it('deduplicates prompts for authenticated users in hero empty state and restores inline follow-ups once messages exist', async () => {
    api.aiConversations.mockResolvedValue({ items: [{ id: 9, title: '备考计划' }], total: 1 })
    api.aiConversationMessages.mockResolvedValue({ items: [], hasMore: false, nextBeforeId: null })
    api.aiChatStream.mockImplementation(async (payload, { onEvent }) => {
      const response = { turnId: payload.turnId, reply: '已为你规划复习节奏。', model: 'qwen-plus', sources: [] }
      onEvent({ event: 'complete', data: response })
      return response
    })

    const wrapper = mountPanel({
      token: 'jwt-token',
      roleCode: 'STUDENT',
      variant: 'hero',
      prompts: ['按我的阶段安排复习？', '考前怎么冲刺？'],
    })
    await flushPromises()

    expect(wrapper.find('.ai-conversation-column').exists()).toBe(true)
    expect(wrapper.find('[data-testid="ai-welcome"]').exists()).toBe(true)
    expect(wrapper.find('.ai-inline-prompts').exists()).toBe(false)

    await wrapper.get('.ai-welcome-card').trigger('click')
    await flushPromises()

    expect(wrapper.find('[data-testid="ai-welcome"]').exists()).toBe(false)
    expect(wrapper.find('.ai-inline-prompts').exists()).toBe(true)
  })

  it('handles live GUEST to STUDENT identity switch in hero variant and exposes safe focusInput()', async () => {
    const wrapper = mountPanel({ variant: 'hero', attachTo: document.body })
    await flushPromises()

    expect(typeof wrapper.vm.focusInput).toBe('function')
    const textareaEl = wrapper.get('textarea').element
    const focusSpy = vi.spyOn(textareaEl, 'focus')
    wrapper.vm.focusInput({ preventScroll: true })
    expect(focusSpy).toHaveBeenCalledWith({ preventScroll: true })
    expect(document.activeElement).toBe(textareaEl)

    const store = useUserStore()
    store.token = 'jwt-token'
    store.user = { roleCode: 'STUDENT' }
    await flushPromises()

    expect(wrapper.find('.ai-conversation-column').exists()).toBe(true)
    expect(wrapper.find('[data-testid="ai-hero-followups"]').exists()).toBe(false)
    expect(wrapper.get('.ai-desktop-bar').classes()).toContain('is-mobile-empty')

    wrapper.unmount()
    expect(() => wrapper.vm.focusInput({ preventScroll: true })).not.toThrow()
  })

  it('guards 720p desktop headroom, mobile empty desktop bar hiding, and teleported drawer primary tokens', () => {
    const panelSource = readFileSync('src/components/ai/AiChatPanel.vue', 'utf8')
    const listSource = readFileSync('src/components/ai/AiConversationList.vue', 'utf8')

    expect(panelSource).toMatch(/\.ai-shell\.is-hero\s*\{[^}]*grid-template-rows:\s*minmax\(0,\s*1fr\);/)
    expect(panelSource).toContain('calc(100dvh - 216px)')
    expect(panelSource).toMatch(/\.ai-shell\.is-hero\s+\.ai-conversation-column\s*\{[^}]*min-height:\s*0;/)
    expect(panelSource).toMatch(/\.ai-desktop-bar\.is-mobile-empty\s*\{[^}]*display:\s*none;/)
    expect(listSource).toContain('--el-color-primary: var(--hp-primary, #2563eb);')
  })

  it('renders DOCUMENT knowledge sources cleanly without printing 题目 null', async () => {
    guestStorage.loadGuestChat.mockReturnValue([
      {
        id: 'a-doc',
        role: 'assistant',
        content: '根据驾考新规，饮酒后驾驶记12分。',
        sources: [
          {
            id: 'doc:12:chunk:0',
            questionId: null,
            subject: 1,
            chapter: '第一章 扣分规则',
            score: 0.91,
            sourceType: 'DOCUMENT',
            documentId: 12,
            title: '驾考新规指南',
          },
          {
            id: 'question:42',
            questionId: 42,
            subject: 1,
            chapter: '交通法规',
            score: 0.85,
          },
        ],
      },
    ])

    const wrapper = mountPanel()
    await flushPromises()

    const sources = wrapper.get('.ai-sources')
    expect(sources.text()).toContain('文档 《驾考新规指南》 · 第一章 扣分规则')
    expect(sources.text()).toContain('题目 42 · 交通法规')
    expect(sources.text()).not.toContain('题目 null')
  })

  it('stops forcing scrollTop to bottom when user scrolls up during streaming and provides a scroll-to-bottom button', async () => {
    let emitStreamEvent
    let resolveStream
    api.aiChatStream.mockImplementation((_payload, { onEvent }) => {
      emitStreamEvent = onEvent
      return new Promise((resolve) => {
        resolveStream = resolve
      })
    })

    const wrapper = mountPanel()
    await flushPromises()

    const viewport = wrapper.get('.ai-messages').element
    let simulatedScrollHeight = 600
    Object.defineProperty(viewport, 'clientHeight', { configurable: true, get: () => 300 })
    Object.defineProperty(viewport, 'scrollHeight', { configurable: true, get: () => simulatedScrollHeight })
    viewport.scrollTop = 300

    await wrapper.get('textarea').setValue('详细讲讲倒车入库技巧')
    const sendButton = wrapper.findAll('button').find((button) => button.text().includes('发送'))
    sendButton.trigger('click')
    await flushPromises()

    // First delta arrives while user is anchored at bottom -> follows automatically
    simulatedScrollHeight = 720
    emitStreamEvent({ event: 'delta', data: { content: '第一段：调整座椅与后视镜。\n\n' } })
    await flushPromises()
    expect(viewport.scrollTop).toBe(720)
    expect(wrapper.find('[data-testid="ai-scroll-to-bottom"]').exists()).toBe(false)

    // User scrolls up to read the beginning of the answer
    viewport.scrollTop = 80
    viewport.dispatchEvent(new Event('scroll'))
    await flushPromises()
    expect(wrapper.find('[data-testid="ai-scroll-to-bottom"]').exists()).toBe(true)

    // Next delta arrives -> MUST NOT drag user down from scrollTop=80!
    simulatedScrollHeight = 960
    emitStreamEvent({ event: 'delta', data: { content: '第二段：控制离合器半联动车速。' } })
    await flushPromises()
    expect(viewport.scrollTop).toBe(80)

    // Clicking "回到底部" jumps to latest content and resumes auto-follow
    await wrapper.get('[data-testid="ai-scroll-to-bottom"]').trigger('click')
    await flushPromises()
    expect(viewport.scrollTop).toBe(960)
    expect(wrapper.find('[data-testid="ai-scroll-to-bottom"]').exists()).toBe(false)

    const finalResp = { turnId: 'turn-1', reply: '第一段：调整座椅与后视镜。\n\n第二段：控制离合器半联动车速。', model: 'qwen', sources: [] }
    emitStreamEvent({ event: 'complete', data: finalResp })
    resolveStream(finalResp)
    await flushPromises()
  })

  it('renders inline ReviewTrendChart inside assistant bubble when streaming complete or history includes charts', async () => {
    const trendPayload = {
      type: 'review_trend',
      title: '近 90 天学员评价趋势',
      scopeLabel: '全平台学员评价',
      windowDays: 90,
      totalReviews: 12,
      avgSchoolStars: 4.75,
      avgCoachStars: 4.83,
      positiveRatePct: 91.67,
      lowStarCount: 1,
      starDistribution: [{ stars: 5, count: 9, ratioPct: 75 }],
      points: [
        { label: '11-08', reviewCount: 5, avgSchoolStars: 4.8, avgCoachStars: 4.8, positiveRatePct: 100 },
        { label: '12-08', reviewCount: 7, avgSchoolStars: 4.71, avgCoachStars: 4.86, positiveRatePct: 85.71 },
      ],
    }

    api.aiChatStream.mockImplementationOnce(async (payload, { onEvent }) => {
      const complete = {
        turnId: payload.turnId,
        reply: '为您展示近 90 天全平台评价趋势图与星级分布。',
        model: 'qwen-plus',
        sources: [],
        dataSources: ['平台脱敏运营统计'],
        charts: [trendPayload],
      }
      onEvent({ event: 'delta', data: { content: complete.reply } })
      onEvent({ event: 'complete', data: complete })
      return complete
    })

    const wrapper = mountPanel({ token: 'jwt-token', roleCode: 'ADMIN' })
    await flushPromises()

    await wrapper.get('textarea').setValue('能看看近3个月评价趋势图吗？')
    const sendButton = wrapper.findAll('button').find((button) => button.text().includes('发送'))
    await sendButton.trigger('click')
    await flushPromises()

    const chart = wrapper.get('[data-testid="ai-review-trend-chart"]')
    expect(chart.text()).toContain('近 90 天学员评价趋势')
    expect(chart.text()).toContain('4.75')
    expect(chart.text()).toContain('91.67%')
  })

  it('does not falsely pause auto-scroll when an async scroll event fires after microtasks while streaming grows scrollHeight', async () => {
    let emitStreamEvent
    let resolveStream
    api.aiChatStream.mockImplementation((_payload, { onEvent }) => {
      emitStreamEvent = onEvent
      return new Promise((resolve) => {
        resolveStream = resolve
      })
    })

    const wrapper = mountPanel()
    await flushPromises()

    const viewport = wrapper.get('.ai-messages').element
    let simulatedScrollHeight = 600
    Object.defineProperty(viewport, 'clientHeight', { configurable: true, get: () => 300 })
    Object.defineProperty(viewport, 'scrollHeight', { configurable: true, get: () => simulatedScrollHeight })
    viewport.scrollTop = 300

    await wrapper.get('textarea').setValue('流式滚动竞态测试')
    const sendButton = wrapper.findAll('button').find((button) => button.text().includes('发送'))
    sendButton.trigger('click')
    await flushPromises()

    // First delta scrolls viewport programmatically to 720
    simulatedScrollHeight = 720
    emitStreamEvent({ event: 'delta', data: { content: '第一行流式内容\n\n' } })
    await flushPromises()
    expect(viewport.scrollTop).toBe(720)

    // Real-browser race: before the async macrotask `scroll` fires for scrollTop=720,
    // layout grows scrollHeight to 920 -> remaining = 920 - 720 - 300? Make scrollHeight=1100 so remaining > 48px!
    simulatedScrollHeight = 1100
    viewport.dispatchEvent(new Event('scroll'))
    await flushPromises()

    // MUST stay anchored (no false-positive "回到底部" popup when user did not scroll upward)
    expect(wrapper.find('[data-testid="ai-scroll-to-bottom"]').exists()).toBe(false)

    // Next delta continues following automatically
    emitStreamEvent({ event: 'delta', data: { content: '第二行流式内容' } })
    await flushPromises()
    expect(viewport.scrollTop).toBe(1100)

    const finalResp = { turnId: 'turn-race', reply: '第一行流式内容\n\n第二行流式内容', model: 'qwen', sources: [] }
    emitStreamEvent({ event: 'complete', data: finalResp })
    resolveStream(finalResp)
    await flushPromises()
  })

  it('renders AiActionCardList inside assistant bubbles and re-emits prefill-enroll, inquire-school, and start-smart-drill without requiring Vue Router', async () => {
    guestStorage.loadGuestChat.mockReturnValue([
      {
        id: 'a-cards',
        role: 'assistant',
        content: '为你整理了对比驾校和薄弱专题特训。',
        actionCards: [
          {
            type: 'SCHOOL_COMPARE',
            title: '2 家在营驾校对比',
            schools: [
              { schoolId: 9, name: '光谷星辰驾校', city: '武汉', priceC1: 3280, ratingAvg: 4.85, ratingCount: 12, pros: ['教学耐心'], cons: [] },
            ],
          },
          {
            type: 'SMART_DRILL_LAUNCH',
            title: '交通信号与标志 · AI 靶向特训',
            subject: 1,
            mode: 'SMART_DRILL',
            chapter: '交通信号与标志',
            questionCount: 15,
            routePath: '/app/mock-exam',
            buttonLabel: '去开启 AI 靶向特训',
          },
        ],
      },
    ])

    const wrapper = mountPanel()
    await flushPromises()

    expect(wrapper.findAll('[data-testid="ai-action-card"]')).toHaveLength(2)

    await wrapper.get('[data-testid="action-prefill-enroll-9"]').trigger('click')
    expect(wrapper.emitted('prefill-enroll')).toEqual([[{ schoolId: 9, schoolName: '光谷星辰驾校' }]])

    await wrapper.get('[data-testid="action-inquire-school-9"]').trigger('click')
    expect(wrapper.emitted('inquire-school')).toEqual([[{ schoolId: 9, coachId: null }]])

    await wrapper.get('[data-testid="action-start-smart-drill"]').trigger('click')
    expect(wrapper.emitted('start-smart-drill')).toEqual([[
      {
        subject: 1,
        mode: 'smart-drill',
        chapter: '交通信号与标志',
        questionCount: 15,
        routePath: '/app/mock-exam',
      },
    ]])
  })
})

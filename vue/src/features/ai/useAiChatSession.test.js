import { ref } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'

import * as api from '@/api/ai'
import * as storage from './guestChatStorage'
import { useAiChatSession } from './useAiChatSession'

vi.mock('@/api/ai', () => ({
  aiChat: vi.fn(),
  aiChatStream: vi.fn(),
  aiInitialSuggestions: vi.fn(),
  createAiConversation: vi.fn(),
  aiConversations: vi.fn(),
  aiConversationMessages: vi.fn(),
  deleteAiConversation: vi.fn(),
}))

vi.mock('./guestChatStorage', () => ({
  loadGuestChat: vi.fn(),
  saveGuestChat: vi.fn(),
  clearGuestChat: vi.fn(),
}))

function deferred() {
  let resolve
  let reject
  const promise = new Promise((onResolve, onReject) => {
    resolve = onResolve
    reject = onReject
  })
  return { promise, resolve, reject }
}

function authenticatedSession() {
  const session = useAiChatSession({ token: ref('jwt'), roleCode: ref('STUDENT') })
  session.activeConversationId.value = 9
  session.conversations.value = [{ id: 9, title: '科目一' }]
  return session
}

describe('useAiChatSession', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    storage.loadGuestChat.mockReturnValue([])
    api.aiInitialSuggestions.mockResolvedValue({ roleCode: 'GUEST', suggestions: [] })
    api.aiConversations.mockResolvedValue({ items: [], total: 0 })
    api.aiConversationMessages.mockResolvedValue({ items: [], hasMore: false, nextBeforeId: null })
  })

  it('loads server conversations for an authenticated identity', async () => {
    api.aiConversations.mockResolvedValue({
      items: [{ id: 9, title: '科目一' }],
      total: 1,
    })
    api.aiConversationMessages.mockResolvedValue({
      items: [{ id: 1, role: 'user', content: '问题' }],
      hasMore: false,
      nextBeforeId: null,
    })

    const session = useAiChatSession({ token: ref('jwt'), roleCode: ref('STUDENT') })
    await session.resetForIdentity()

    expect(api.aiConversations).toHaveBeenCalledWith({ page: 1, pageSize: 20 })
    expect(api.aiConversationMessages).toHaveBeenCalledWith(9, { pageSize: 50 })
    expect(session.activeConversationId.value).toBe(9)
    expect(session.messages.value).toEqual([{ id: 1, role: 'user', content: '问题' }])
    expect(storage.loadGuestChat).not.toHaveBeenCalled()
  })

  it('sends no client history for authenticated chat', async () => {
    api.aiChat.mockResolvedValue({
      conversationId: 9,
      userMessageId: 11,
      assistantMessageId: 12,
      conversationTitle: '当前问题',
      reply: '回答',
      model: 'test-model',
      sources: [{ questionId: 8 }],
    })
    api.aiConversations.mockResolvedValue({
      items: [{ id: 9, title: '当前问题', messageCount: 2 }],
      total: 1,
    })
    const session = authenticatedSession()

    await session.send('当前问题')

    expect(api.aiChat).toHaveBeenCalledWith({
      conversationId: 9,
      message: '当前问题',
      turnId: expect.stringMatching(/^turn-/),
    })
    expect(api.aiChat.mock.calls[0][0]).not.toHaveProperty('history')
    expect(session.messages.value).toEqual([
      { id: 11, role: 'user', content: '当前问题' },
      {
        id: 12,
        role: 'assistant',
        content: '回答',
        model: 'test-model',
        sources: [{ questionId: 8 }],
      },
    ])
    expect(storage.saveGuestChat).not.toHaveBeenCalled()
  })

  it('keeps a successful exchange when refreshing the conversation summary fails', async () => {
    api.aiChat.mockResolvedValue({
      conversationId: 9,
      userMessageId: 11,
      assistantMessageId: 12,
      reply: '已保存回答',
      model: 'test-model',
      sources: [],
    })
    api.aiConversations.mockRejectedValue(new Error('列表暂时不可用'))
    const session = authenticatedSession()

    await expect(session.send('已保存问题')).resolves.toMatchObject({ conversationId: 9 })

    expect(session.messages.value.map((message) => message.content)).toEqual(['已保存问题', '已保存回答'])
    expect(session.errorMessage.value).toBe('列表暂时不可用')
  })

  it('uses and persists local history only for guests', async () => {
    const existing = Array.from({ length: 7 }, (_, index) => ({
      id: index + 1,
      role: index % 2 ? 'assistant' : 'user',
      content: `历史${index + 1}`,
    }))
    storage.loadGuestChat.mockReturnValue(existing)
    api.aiChat.mockResolvedValue({ reply: '游客回答', model: 'test-model', sources: [] })
    const session = useAiChatSession({ token: ref(''), roleCode: ref('') })

    await session.resetForIdentity()
    await session.send('游客问题')

    expect(api.aiConversations).not.toHaveBeenCalled()
    expect(api.aiChat).toHaveBeenCalledWith({
      message: '游客问题',
      history: existing.slice(-6).map(({ role, content }) => ({ role, content })),
      turnId: expect.stringMatching(/^turn-/),
    })
    expect(storage.saveGuestChat).toHaveBeenCalledTimes(1)
    expect(storage.saveGuestChat.mock.calls[0][0].slice(-2)).toEqual([
      expect.objectContaining({ role: 'user', content: '游客问题' }),
      expect.objectContaining({ role: 'assistant', content: '游客回答' }),
    ])
  })

  it('keeps a successful guest exchange when browser storage is unavailable', async () => {
    api.aiChat.mockResolvedValue({ reply: '成功回答', model: 'test-model', sources: [] })
    storage.saveGuestChat.mockImplementation(() => {
      throw new Error('浏览器存储不可用')
    })
    const session = useAiChatSession({ token: ref(''), roleCode: ref('') })

    await session.resetForIdentity()
    await expect(session.send('游客问题')).resolves.toMatchObject({ reply: '成功回答' })

    expect(session.messages.value.map((message) => message.content)).toEqual(['游客问题', '成功回答'])
    expect(session.errorMessage.value).toBe('浏览器存储不可用')
  })

  it('renders guest streaming deltas and saves the completed exchange locally', async () => {
    api.aiChatStream.mockImplementation(async (payload, { onEvent }) => {
      expect(payload).toEqual({
        message: '游客流式问题',
        history: [],
        turnId: expect.stringMatching(/^turn-/),
      })
      onEvent({ event: 'delta', data: { content: '第一段' } })
      onEvent({ event: 'delta', data: { content: '第二段' } })
      onEvent({
        event: 'complete',
        data: { reply: '第一段第二段', model: 'stream-model', sources: [{ questionId: 3 }] },
      })
      return { reply: '第一段第二段', model: 'stream-model', sources: [{ questionId: 3 }] }
    })
    const session = useAiChatSession({ token: ref(''), roleCode: ref('') })

    await session.sendStream('游客流式问题')

    expect(session.messages.value).toEqual([
      expect.objectContaining({ role: 'user', content: '游客流式问题' }),
      expect.objectContaining({
        role: 'assistant',
        content: '第一段第二段',
        model: 'stream-model',
        sources: [{ questionId: 3 }],
      }),
    ])
    expect(storage.saveGuestChat).toHaveBeenCalledTimes(1)
    expect(session.sending.value).toBe(false)
  })

  it('streams authenticated chat without client history and refreshes the conversation list', async () => {
    api.aiChatStream.mockImplementation(async (payload, { onEvent }) => {
      expect(payload).toEqual({
        conversationId: 9,
        message: '登录流式问题',
        turnId: expect.stringMatching(/^turn-/),
      })
      onEvent({ event: 'start', data: { conversationId: 9 } })
      onEvent({ event: 'delta', data: { content: '流式回答' } })
      onEvent({
        event: 'complete',
        data: {
          conversationId: 9,
          userMessageId: 31,
          assistantMessageId: 32,
          conversationTitle: '登录流式问题',
          reply: '流式回答',
          model: 'stream-model',
          sources: [],
        },
      })
      return {
        conversationId: 9,
        userMessageId: 31,
        assistantMessageId: 32,
        reply: '流式回答',
        model: 'stream-model',
        sources: [],
      }
    })
    api.aiConversations.mockResolvedValue({
      items: [{ id: 9, title: '登录流式问题', messageCount: 2 }],
      total: 1,
    })
    const session = authenticatedSession()

    await session.sendStream('登录流式问题')

    expect(api.aiChatStream).toHaveBeenCalledTimes(1)
    expect(api.aiChatStream.mock.calls[0][0]).toMatchObject({
      conversationId: 9,
      message: '登录流式问题',
    })
    expect(api.aiChatStream.mock.calls[0][0].turnId).toMatch(/^turn-/)
    expect(api.aiChatStream.mock.calls[0][1].onEvent).toEqual(expect.any(Function))
    expect(session.messages.value).toEqual([
      { id: 31, role: 'user', content: '登录流式问题' },
      expect.objectContaining({
        id: 32,
        role: 'assistant',
        content: '流式回答',
        model: 'stream-model',
        sources: [],
        streamState: 'complete',
        retryable: false,
        turnId: expect.stringMatching(/^turn-/),
      }),
    ])
    expect(api.aiConversations).toHaveBeenCalledWith({ page: 1, pageSize: 20 })
    expect(storage.saveGuestChat).not.toHaveBeenCalled()
  })

  it('keeps one generated turn id stable for the logical request payload', async () => {
    api.aiChat.mockResolvedValue({ reply: '普通回答', model: 'm', sources: [] })
    api.aiChatStream.mockResolvedValue({ reply: '流式回答', model: 'm', sources: [] })
    const session = useAiChatSession({ token: ref(''), roleCode: ref('') })

    await session.send('普通问题')
    await session.sendStream('流式问题')

    const normalTurnId = api.aiChat.mock.calls[0][0].turnId
    const streamTurnId = api.aiChatStream.mock.calls[0][0].turnId
    expect(normalTurnId).toMatch(/^turn-/)
    expect(streamTurnId).toMatch(/^turn-/)
    expect(normalTurnId).not.toBe(streamTurnId)
  })

  it('clears sending before refreshing', async () => {
    const refresh = deferred()
    api.aiChatStream.mockResolvedValue({
      conversationId: 9,
      userMessageId: 31,
      assistantMessageId: 32,
      reply: '完整回答',
      model: 'stream-model',
      sources: [],
    })
    api.aiConversations.mockReturnValue(refresh.promise)
    const session = authenticatedSession()

    const pending = session.sendStream('完成问题')

    try {
      await vi.waitFor(() => {
        expect(api.aiConversations).toHaveBeenCalledWith({ page: 1, pageSize: 20 })
      })
      expect(session.sending.value).toBe(false)
      expect(session.messages.value).toEqual([
        { id: 31, role: 'user', content: '完成问题' },
        expect.objectContaining({
          id: 32,
          role: 'assistant',
          content: '完整回答',
          model: 'stream-model',
          sources: [],
          streamState: 'complete',
          retryable: false,
          turnId: expect.stringMatching(/^turn-/),
        }),
      ])
    } finally {
      refresh.resolve({ items: [], total: 0 })
      await pending
    }

    expect(session.sending.value).toBe(false)
  })

  it('does not let an older request clear a newer sending state', async () => {
    const firstRefresh = deferred()
    const secondStream = deferred()
    const secondRefresh = deferred()
    api.aiChatStream
      .mockResolvedValueOnce({
        conversationId: 9,
        userMessageId: 31,
        assistantMessageId: 32,
        reply: '第一次',
        model: 'm',
        sources: [],
      })
      .mockReturnValueOnce(secondStream.promise)
    api.aiConversations
      .mockReturnValueOnce(firstRefresh.promise)
      .mockReturnValueOnce(secondRefresh.promise)
    const session = authenticatedSession()

    const first = session.sendStream('第一次')
    await vi.waitFor(() => {
      expect(api.aiConversations).toHaveBeenCalledTimes(1)
    })

    const second = session.sendStream('第二次')
    expect(session.sending.value).toBe(true)

    try {
      firstRefresh.resolve({ items: [], total: 0 })
      await first
      expect(session.sending.value).toBe(true)
    } finally {
      secondStream.resolve({
        conversationId: 9,
        userMessageId: 33,
        assistantMessageId: 34,
        reply: '第二次',
        model: 'm',
        sources: [],
      })
      secondRefresh.resolve({ items: [], total: 0 })
      await second
    }

    expect(session.sending.value).toBe(false)
  })

  it('keeps the latest conversation refresh result when responses arrive out of order', async () => {
    const firstRefresh = deferred()
    const secondRefresh = deferred()
    api.aiChatStream
      .mockResolvedValueOnce({
        conversationId: 9,
        userMessageId: 31,
        assistantMessageId: 32,
        reply: '第一次',
        model: 'm',
        sources: [],
      })
      .mockResolvedValueOnce({
        conversationId: 9,
        userMessageId: 33,
        assistantMessageId: 34,
        reply: '第二次',
        model: 'm',
        sources: [],
      })
    api.aiConversations
      .mockReturnValueOnce(firstRefresh.promise)
      .mockReturnValueOnce(secondRefresh.promise)
    const session = authenticatedSession()

    const first = session.sendStream('第一次')
    await vi.waitFor(() => {
      expect(api.aiConversations).toHaveBeenCalledTimes(1)
    })
    const second = session.sendStream('第二次')
    await vi.waitFor(() => {
      expect(api.aiConversations).toHaveBeenCalledTimes(2)
    })

    secondRefresh.resolve({
      items: [{ id: 9, title: '第二次', messageCount: 2 }],
      total: 1,
    })
    await second
    firstRefresh.resolve({
      items: [{ id: 9, title: '第一次', messageCount: 2 }],
      total: 1,
    })
    await first

    expect(session.conversations.value).toEqual([
      { id: 9, title: '第二次', messageCount: 2 },
    ])
  })

  it('does not let a stale conversation refresh failure set the current error', async () => {
    const firstRefresh = deferred()
    const secondRefresh = deferred()
    api.aiChatStream
      .mockResolvedValueOnce({
        conversationId: 9,
        userMessageId: 31,
        assistantMessageId: 32,
        reply: '第一次',
        model: 'm',
        sources: [],
      })
      .mockResolvedValueOnce({
        conversationId: 9,
        userMessageId: 33,
        assistantMessageId: 34,
        reply: '第二次',
        model: 'm',
        sources: [],
      })
    api.aiConversations
      .mockReturnValueOnce(firstRefresh.promise)
      .mockReturnValueOnce(secondRefresh.promise)
    const session = authenticatedSession()

    const first = session.sendStream('第一次')
    await vi.waitFor(() => {
      expect(api.aiConversations).toHaveBeenCalledTimes(1)
    })
    const second = session.sendStream('第二次')
    await vi.waitFor(() => {
      expect(api.aiConversations).toHaveBeenCalledTimes(2)
    })

    secondRefresh.resolve({
      items: [{ id: 9, title: '第二次', messageCount: 2 }],
      total: 1,
    })
    await second
    firstRefresh.reject(new Error('旧刷新失败'))
    await first

    expect(session.conversations.value).toEqual([
      { id: 9, title: '第二次', messageCount: 2 },
    ])
    expect(session.errorMessage.value).toBe('')
  })

  it('keeps a partial assistant reply but does not persist a failed stream', async () => {
    api.aiChatStream.mockImplementation(async (payload, { onEvent }) => {
      onEvent({ event: 'delta', data: { content: '已收到的内容' } })
      throw new Error('流式连接中断')
    })
    const session = useAiChatSession({ token: ref(''), roleCode: ref('') })

    await expect(session.sendStream('中断问题')).rejects.toThrow('流式连接中断')

    expect(session.messages.value.map((message) => message.content)).toEqual([
      '中断问题',
      '已收到的内容',
    ])
    expect(storage.saveGuestChat).not.toHaveBeenCalled()
    expect(session.errorMessage.value).toBe('流式连接中断')
    expect(session.sending.value).toBe(false)
  })

  it('creates the streaming assistant row before the first delta arrives', async () => {
    const pending = deferred()
    api.aiChatStream.mockReturnValue(pending.promise)
    const session = useAiChatSession({ token: ref(''), roleCode: ref('') })

    const request = session.sendStream('等待回答')

    expect(session.messages.value).toHaveLength(2)
    expect(session.messages.value[1]).toEqual(expect.objectContaining({
      role: 'assistant',
      content: '',
      streamState: 'streaming',
      turnId: expect.stringMatching(/^turn-/),
    }))
    expect(session.sending.value).toBe(true)

    pending.resolve({ reply: '回答', model: 'm', sources: [] })
    await request
  })

  it('keeps a partial answer, unlocks the composer, and skips guest persistence', async () => {
    api.aiChatStream.mockImplementation(async (payload, { onEvent }) => {
      onEvent({ event: 'delta', data: { content: '已经输出' } })
      onEvent({
        event: 'partial',
        data: { reply: '已经输出', turnId: payload.turnId, retryable: true },
      })
      return { reply: '已经输出', turnId: payload.turnId, retryable: true }
    })
    const session = useAiChatSession({ token: ref(''), roleCode: ref('') })

    await session.sendStream('继续回答')

    expect(session.sending.value).toBe(false)
    expect(session.messages.value).toEqual([
      expect.objectContaining({ role: 'user', content: '继续回答' }),
      expect.objectContaining({
        role: 'assistant',
        content: '已经输出',
        streamState: 'partial',
        retryable: true,
        turnId: expect.stringMatching(/^turn-/),
      }),
    ])
    expect(storage.saveGuestChat).not.toHaveBeenCalled()
  })

  it('retries a partial turn with the same turn id without adding another user row', async () => {
    api.aiChatStream
      .mockImplementationOnce(async (payload, { onEvent }) => {
        onEvent({ event: 'delta', data: { content: '半截回答' } })
        onEvent({
          event: 'partial',
          data: { reply: '半截回答', turnId: payload.turnId, retryable: true },
        })
        return { reply: '半截回答', turnId: payload.turnId, retryable: true }
      })
      .mockImplementationOnce(async (payload, { onEvent }) => {
        onEvent({ event: 'delta', data: { content: '完整回答' } })
        onEvent({
          event: 'complete',
          data: { reply: '完整回答', turnId: payload.turnId, model: 'm', sources: [] },
        })
        return { reply: '完整回答', turnId: payload.turnId, model: 'm', sources: [] }
      })
    const session = useAiChatSession({ token: ref(''), roleCode: ref('') })

    await session.sendStream('同一问题')
    const firstTurnId = session.messages.value[1].turnId
    await session.retryLast()

    expect(api.aiChatStream).toHaveBeenCalledTimes(2)
    expect(api.aiChatStream.mock.calls[1][0]).toMatchObject({
      message: '同一问题',
      turnId: firstTurnId,
      history: [],
    })
    expect(session.messages.value.filter((message) => message.role === 'user')).toHaveLength(1)
    expect(session.messages.value.filter((message) => message.role === 'assistant')).toEqual([
      expect.objectContaining({ content: '半截回答', streamState: 'partial', turnId: firstTurnId }),
      expect.objectContaining({ content: '完整回答', streamState: 'complete', turnId: firstTurnId }),
    ])
  })

  it('routes late persistence events to the stream attempt that received them when retrying the same turn', async () => {
    const streamCallbacks = []
    api.aiChatStream.mockImplementation(async (payload, { onEvent }) => {
      streamCallbacks.push(onEvent)
      const reply = streamCallbacks.length === 1 ? '第一次未完成' : '第二次未完成'
      onEvent({
        event: 'partial',
        data: { reply, turnId: payload.turnId, retryable: true },
      })
      return { reply, turnId: payload.turnId, retryable: true }
    })
    const session = authenticatedSession()

    await session.sendStream('同一问题')
    const firstAssistant = session.messages.value.find((message) => message.role === 'assistant')
    await session.retryLast()
    const assistants = session.messages.value.filter((message) => message.role === 'assistant')
    const retryAssistant = assistants[1]

    streamCallbacks[0]({
      event: 'persist_error',
      data: { turnId: firstAssistant.turnId, message: '旧流保存失败' },
    })

    expect(firstAssistant).toEqual(expect.objectContaining({
      persistState: 'error',
      persistError: '旧流保存失败',
    }))
    expect(retryAssistant.persistState).toBeUndefined()

    streamCallbacks[0]({
      event: 'persisted',
      data: { turnId: firstAssistant.turnId, userMessageId: 101, assistantMessageId: 102 },
    })
    expect(firstAssistant).toEqual(expect.objectContaining({ persistState: 'persisted', persisted: true }))
    expect(retryAssistant.persistState).toBeUndefined()

    streamCallbacks[1]({
      event: 'persisted',
      data: { turnId: retryAssistant.turnId, userMessageId: 101, assistantMessageId: 103 },
    })
    expect(retryAssistant).toEqual(expect.objectContaining({ persistState: 'persisted', persisted: true }))
    expect(session.messages.value.filter((message) => message.role === 'user')).toHaveLength(1)
  })

  it('surfaces a current transport error without relocking the composer', async () => {
    api.aiChatStream.mockImplementation(async (payload, { onEvent }) => {
      onEvent({ event: 'complete', data: { reply: '第一答', turnId: payload.turnId } })
      onEvent({
        event: 'transport_error',
        data: { turnId: payload.turnId, message: '连接已断开，保存状态未知' },
      })
      return { reply: '第一答', turnId: payload.turnId }
    })
    const session = authenticatedSession()

    await session.sendStream('第一问')

    expect(session.sending.value).toBe(false)
    expect(session.errorMessage.value).toBe('连接已断开，保存状态未知')
  })

  it('ignores a late transport error from an older turn after a newer send starts', async () => {
    let firstOnEvent
    api.aiChatStream
      .mockImplementationOnce(async (payload, options) => {
        firstOnEvent = options.onEvent
        options.onEvent({ event: 'complete', data: { reply: '第一答', turnId: payload.turnId } })
        return { reply: '第一答', turnId: payload.turnId }
      })
      .mockImplementationOnce(async (payload, { onEvent }) => {
        onEvent({ event: 'complete', data: { reply: '第二答', turnId: payload.turnId } })
        return { reply: '第二答', turnId: payload.turnId }
      })
    const session = authenticatedSession()

    await session.sendStream('第一问')
    const firstTurnId = session.messages.value.find((message) => message.role === 'assistant').turnId
    await session.sendStream('第二问')
    firstOnEvent({
      event: 'transport_error',
      data: { turnId: firstTurnId, message: '旧连接已断开' },
    })

    expect(session.errorMessage.value).toBe('')
    expect(session.sending.value).toBe(false)
  })

  it('removes only an empty retry attempt and keeps the original partial answer', async () => {
    api.aiChatStream
      .mockImplementationOnce(async (payload, { onEvent }) => {
        onEvent({ event: 'partial', data: { reply: '原始半截', turnId: payload.turnId, retryable: true } })
        return { reply: '原始半截', turnId: payload.turnId, retryable: true }
      })
      .mockRejectedValueOnce(new Error('重试连接失败'))
    const session = useAiChatSession({ token: ref(''), roleCode: ref('') })

    await session.sendStream('需要重试')
    await expect(session.retryLast()).rejects.toThrow('重试连接失败')

    expect(session.messages.value.filter((message) => message.role === 'user')).toHaveLength(1)
    expect(session.messages.value.filter((message) => message.role === 'assistant')).toEqual([
      expect.objectContaining({
        content: '原始半截',
        streamState: 'partial',
        retryable: true,
      }),
    ])
    expect(session.sending.value).toBe(false)
  })

  it('excludes partial and streaming assistants from later guest history', async () => {
    api.aiChatStream
      .mockImplementationOnce(async (payload, { onEvent }) => {
        onEvent({ event: 'delta', data: { content: '未完成' } })
        onEvent({ event: 'partial', data: { reply: '未完成', turnId: payload.turnId, retryable: true } })
        return { reply: '未完成', turnId: payload.turnId, retryable: true }
      })
      .mockImplementationOnce(async (payload, { onEvent }) => {
        expect(payload.history).toEqual([{ role: 'user', content: '第一问' }])
        onEvent({ event: 'complete', data: { reply: '第二答', turnId: payload.turnId } })
        return { reply: '第二答', turnId: payload.turnId }
      })
    const session = useAiChatSession({ token: ref(''), roleCode: ref('') })

    await session.sendStream('第一问')
    await session.sendStream('第二问')

    expect(api.aiChatStream.mock.calls[1][0].history).toEqual([
      { role: 'user', content: '第一问' },
    ])
  })

  it('routes late persistence status to its turn row after a newer send starts', async () => {
    let firstOnEvent
    api.aiChatStream
      .mockImplementationOnce(async (payload, options) => {
        firstOnEvent = options.onEvent
        options.onEvent({ event: 'complete', data: { reply: '第一答', turnId: payload.turnId } })
        return { reply: '第一答', turnId: payload.turnId }
      })
      .mockImplementationOnce(async (payload, options) => {
        options.onEvent({ event: 'complete', data: { reply: '第二答', turnId: payload.turnId } })
        return { reply: '第二答', turnId: payload.turnId }
      })
    const session = authenticatedSession()

    await session.sendStream('第一问')
    const firstAssistant = session.messages.value.find((message) => message.role === 'assistant')
    const firstTurnId = firstAssistant.turnId
    await session.sendStream('第二问')

    firstOnEvent({ event: 'persist_error', data: { turnId: firstTurnId, message: '保存失败' } })

    expect(session.messages.value.find((message) => message.turnId === firstTurnId)).toEqual(
      expect.objectContaining({
        persistState: 'error',
        persistError: '保存失败',
      }),
    )
  })

  it('discards late responses from the previous identity reset', async () => {
    const first = deferred()
    const token = ref('old-token')
    const roleCode = ref('STUDENT')
    api.aiConversations
      .mockImplementationOnce(() => first.promise)
      .mockResolvedValueOnce({ items: [{ id: 22, title: '新身份' }], total: 1 })
    api.aiConversationMessages.mockResolvedValue({ items: [], hasMore: false, nextBeforeId: null })
    const session = useAiChatSession({ token, roleCode })

    const oldReset = session.resetForIdentity()
    token.value = 'new-token'
    roleCode.value = 'COACH'
    const newReset = session.resetForIdentity()
    await newReset
    first.resolve({ items: [{ id: 11, title: '旧身份' }], total: 1 })
    await oldReset

    expect(session.conversations.value).toEqual([{ id: 22, title: '新身份' }])
    expect(session.activeConversationId.value).toBe(22)
  })

  it('clears pending send state when the identity changes', async () => {
    const pending = deferred()
    const token = ref('jwt')
    const roleCode = ref('STUDENT')
    api.aiChat.mockImplementation(() => pending.promise)
    const session = useAiChatSession({ token, roleCode })
    session.activeConversationId.value = 9

    const oldSend = session.send('旧身份问题')
    expect(session.sending.value).toBe(true)
    token.value = ''
    roleCode.value = ''
    await session.resetForIdentity()

    expect(session.sending.value).toBe(false)
    pending.resolve({ reply: '迟到回答' })
    await oldSend
    expect(session.messages.value).toEqual([])
  })

  it('keeps a late reply in its original conversation after the user switches', async () => {
    const pending = deferred()
    api.aiChat.mockImplementation(() => pending.promise)
    api.aiConversationMessages.mockResolvedValue({
      items: [{ id: 30, role: 'assistant', content: '第二个会话' }],
      hasMore: false,
      nextBeforeId: null,
    })
    api.aiConversations.mockResolvedValue({
      items: [{ id: 10, title: '第二个会话' }, { id: 9, title: '第一个会话' }],
      total: 2,
    })
    const session = authenticatedSession()
    session.conversations.value = [{ id: 9, title: '第一个会话' }, { id: 10, title: '第二个会话' }]

    const oldSend = session.send('第一个会话的问题')
    await session.selectConversation(10)
    pending.resolve({
      conversationId: 9,
      userMessageId: 41,
      assistantMessageId: 42,
      reply: '第一个会话的迟到回答',
      sources: [],
    })
    await oldSend

    expect(session.activeConversationId.value).toBe(10)
    expect(session.messages.value).toEqual([{ id: 30, role: 'assistant', content: '第二个会话' }])
  })

  it('prepends earlier messages using the server cursor', async () => {
    const session = authenticatedSession()
    api.aiConversationMessages
      .mockResolvedValueOnce({
        items: [{ id: 5, role: 'assistant', content: '最近' }],
        hasMore: true,
        nextBeforeId: 5,
      })
      .mockResolvedValueOnce({
        items: [{ id: 2, role: 'user', content: '更早' }],
        hasMore: false,
        nextBeforeId: null,
      })

    await session.selectConversation(9)
    await session.loadEarlierMessages()

    expect(api.aiConversationMessages).toHaveBeenCalledWith(9, { beforeId: 5, pageSize: 50 })
    expect(session.messages.value.map((message) => message.id)).toEqual([2, 5])
    expect(session.hasEarlierMessages.value).toBe(false)
  })

  it('deletes the active conversation and selects the next one', async () => {
    const session = authenticatedSession()
    session.conversations.value = [
      { id: 9, title: '当前' },
      { id: 10, title: '下一条' },
    ]
    api.deleteAiConversation.mockResolvedValue(undefined)
    api.aiConversationMessages.mockResolvedValue({
      items: [{ id: 30, role: 'assistant', content: '下一条消息' }],
      hasMore: false,
      nextBeforeId: null,
    })

    await session.removeConversation(9)

    expect(api.deleteAiConversation).toHaveBeenCalledWith(9)
    expect(session.activeConversationId.value).toBe(10)
    expect(session.messages.value[0].content).toBe('下一条消息')
  })

  it('preserves capabilities on non-streaming assistant messages', async () => {
    api.aiChat.mockResolvedValue({
      conversationId: 9,
      userMessageId: 51,
      assistantMessageId: 52,
      reply: '非流式回答',
      model: 'test-model',
      sources: [],
      capabilities: ['RAG_UNAVAILABLE'],
    })
    const session = authenticatedSession()

    await session.send('非流式问题')

    expect(session.messages.value[1]).toEqual(expect.objectContaining({
      id: 52,
      role: 'assistant',
      content: '非流式回答',
      sources: [],
      capabilities: ['RAG_UNAVAILABLE'],
    }))
  })

  it('preserves capabilities from streaming complete, partial, and persisted events', async () => {
    let persistedHandler
    api.aiChatStream
      .mockImplementationOnce(async (payload, { onEvent }) => {
        onEvent({ event: 'delta', data: { content: '半截' } })
        onEvent({
          event: 'partial',
          data: {
            reply: '半截',
            turnId: payload.turnId,
            retryable: true,
            capabilities: ['RAG_UNAVAILABLE'],
          },
        })
        return {
          reply: '半截',
          turnId: payload.turnId,
          retryable: true,
          capabilities: ['RAG_UNAVAILABLE'],
        }
      })
      .mockImplementationOnce(async (payload, { onEvent }) => {
        persistedHandler = onEvent
        onEvent({ event: 'delta', data: { content: '完整回答' } })
        onEvent({
          event: 'complete',
          data: {
            conversationId: 9,
            reply: '完整回答',
            turnId: payload.turnId,
            model: 'stream-model',
            sources: [],
          },
        })
        return {
          conversationId: 9,
          reply: '完整回答',
          turnId: payload.turnId,
          model: 'stream-model',
          sources: [],
        }
      })
    const session = authenticatedSession()

    await session.sendStream('流式问题一')
    expect(session.messages.value[1]).toEqual(expect.objectContaining({
      streamState: 'partial',
      capabilities: ['RAG_UNAVAILABLE'],
    }))

    await session.sendStream('流式问题二')
    const secondAssistant = session.messages.value[session.messages.value.length - 1]
    persistedHandler({
      event: 'persisted',
      data: {
        conversationId: 9,
        turnId: secondAssistant.turnId,
        userMessageId: 61,
        assistantMessageId: 62,
        capabilities: ['RAG_UNAVAILABLE'],
      },
    })
    expect(secondAssistant).toEqual(expect.objectContaining({
      id: 62,
      persistState: 'persisted',
      capabilities: ['RAG_UNAVAILABLE'],
    }))
  })

  it('loads cold-start suggestions on identity reset and new conversation, falling back silently on failure', async () => {
    api.aiInitialSuggestions
      .mockResolvedValueOnce({ roleCode: 'STUDENT', suggestions: ['分析我的高频错题', '查看模拟考成绩'] })
      .mockResolvedValueOnce({ roleCode: 'STUDENT', suggestions: ['新建对话推荐一', '新建对话推荐二'] })
    api.createAiConversation.mockResolvedValue({ id: 20, title: '新对话' })

    const session = useAiChatSession({ token: ref('jwt'), roleCode: ref('STUDENT') })
    await session.resetForIdentity()

    expect(api.aiInitialSuggestions).toHaveBeenCalledTimes(1)
    expect(session.activeSuggestions.value).toEqual(['分析我的高频错题', '查看模拟考成绩'])

    await session.newConversation()
    expect(api.aiInitialSuggestions).toHaveBeenCalledTimes(2)
    expect(session.activeSuggestions.value).toEqual(['新建对话推荐一', '新建对话推荐二'])

    api.aiInitialSuggestions.mockRejectedValueOnce(new Error('network error'))
    const guestSession = useAiChatSession({ token: ref(''), roleCode: ref('') })
    await guestSession.resetForIdentity()
    expect(guestSession.activeSuggestions.value).toEqual([])
    expect(guestSession.errorMessage.value).toBe('')
  })

  it('handles SSE status, dataSources on complete, and post-complete suggestions while persisting guest suggestions', async () => {
    let streamOnEvent
    api.aiChatStream.mockImplementation(async (payload, { onEvent }) => {
      streamOnEvent = onEvent
      onEvent({ event: 'status', data: { message: '正在查询你的错题本记录…' } })
      expect(session.messages.value[1].statusText).toBe('正在查询你的错题本记录…')
      onEvent({ event: 'delta', data: { content: '你有 3 道错题。' } })
      expect(session.messages.value[1].statusText).toBe('')
      const complete = {
        turnId: payload.turnId,
        reply: '你有 3 道错题。',
        model: 'deepseek-chat',
        sources: [],
        dataSources: ['个人错题本', '模拟考试记录'],
      }
      onEvent({ event: 'complete', data: complete })
      return complete
    })

    const session = useAiChatSession({ token: ref(''), roleCode: ref('') })
    await session.sendStream('看看我的错题')

    expect(session.sending.value).toBe(false)
    expect(session.messages.value[1].dataSources).toEqual(['个人错题本', '模拟考试记录'])

    // Late post-complete SSE suggestions arrive after sending is already unlocked
    const turnId = session.messages.value[1].turnId
    streamOnEvent({
      event: 'suggestions',
      data: { turnId, suggestions: ['逐题解析最常错的 3 题', '制定 3 天错题清零计划'] },
    })

    expect(session.activeSuggestions.value).toEqual(['逐题解析最常错的 3 题', '制定 3 天错题清零计划'])
    expect(session.messages.value[1].suggestions).toEqual(['逐题解析最常错的 3 题', '制定 3 天错题清零计划'])
    expect(storage.saveGuestChat).toHaveBeenCalledTimes(2)
    expect(storage.saveGuestChat.mock.calls[1][0][1]).toEqual(expect.objectContaining({
      dataSources: ['个人错题本', '模拟考试记录'],
      suggestions: ['逐题解析最常错的 3 题', '制定 3 天错题清零计划'],
    }))
  })

  it('drops stale SSE suggestions from a previous conversation after switching or creating a new conversation', async () => {
    let firstOnEvent
    api.aiChatStream.mockImplementation(async (payload, { onEvent }) => {
      firstOnEvent = onEvent
      onEvent({ event: 'start', data: { conversationId: 9 } })
      const complete = {
        conversationId: 9,
        turnId: payload.turnId,
        userMessageId: 101,
        assistantMessageId: 102,
        reply: '旧会话回答',
        model: 'qwen-plus',
        sources: [],
      }
      onEvent({ event: 'complete', data: complete })
      return complete
    })
    api.aiInitialSuggestions.mockResolvedValue({ roleCode: 'STUDENT', suggestions: ['冷启动推荐'] })
    api.aiConversationMessages.mockResolvedValue({
      items: [{ id: 201, role: 'assistant', content: '新会话历史', suggestions: ['新会话历史追问'] }],
      hasMore: false,
      nextBeforeId: null,
    })

    const session = authenticatedSession()
    session.conversations.value = [{ id: 9, title: '会话A' }, { id: 10, title: '会话B' }]

    await session.sendStream('旧会话问题')
    const oldTurnId = session.messages.value[1].turnId

    await session.selectConversation(10)
    expect(session.activeConversationId.value).toBe(10)
    expect(session.activeSuggestions.value).toEqual(['新会话历史追问'])

    // Stale suggestions from conversation 9 arrive late -> must be dropped
    firstOnEvent({
      event: 'suggestions',
      data: { conversationId: 9, turnId: oldTurnId, suggestions: ['污染新会话的旧追问'] },
    })
    expect(session.activeSuggestions.value).toEqual(['新会话历史追问'])
  })

  it('restores latest assistant suggestions on guest reload and falls back to initial suggestions for legacy history', async () => {
    storage.loadGuestChat.mockReturnValue([
      { id: 'u1', role: 'user', content: '问' },
      {
        id: 'a1',
        role: 'assistant',
        content: '答',
        dataSources: ['公开驾校信息'],
        suggestions: ['游客上次追问一', '游客上次追问二'],
      },
    ])
    api.aiInitialSuggestions.mockResolvedValue({ roleCode: 'GUEST', suggestions: ['游客冷启动一'] })

    const guestSession = useAiChatSession({ token: ref(''), roleCode: ref('') })
    await guestSession.resetForIdentity()
    expect(guestSession.activeSuggestions.value).toEqual(['游客上次追问一', '游客上次追问二'])

    // Legacy authenticated conversation with no suggestions falls back to initial suggestions
    api.aiInitialSuggestions.mockResolvedValue({ roleCode: 'STUDENT', suggestions: ['学员冷启动一', '学员冷启动二'] })
    api.aiConversations.mockResolvedValue({ items: [{ id: 9, title: '旧历史' }], total: 1 })
    api.aiConversationMessages.mockResolvedValue({
      items: [{ id: 1, role: 'assistant', content: '早期历史回答', dataSources: [], suggestions: [] }],
      hasMore: false,
      nextBeforeId: null,
    })
    const authSession = useAiChatSession({ token: ref('jwt'), roleCode: ref('STUDENT') })
    await authSession.resetForIdentity()
    expect(authSession.activeSuggestions.value).toEqual(['学员冷启动一', '学员冷启动二'])
  })

  it('suppresses late transport_error once guest turn completes or auth turn is persisted, and guards retryLast same-turn suggestions race', async () => {
    const callbacks = []
    api.aiChatStream.mockImplementation(async (payload, { onEvent }) => {
      callbacks.push(onEvent)
      if (callbacks.length === 1) {
        onEvent({ event: 'status', data: { message: '正在查库…' } })
        onEvent({ event: 'delta', data: { content: '  \n ' } })
        expect(session.messages.value[1].statusText).toBe('正在查库…')
        onEvent({ event: 'partial', data: { reply: '半截回答', turnId: payload.turnId, retryable: true } })
        return { reply: '半截回答', turnId: payload.turnId, retryable: true }
      }
      onEvent({ event: 'delta', data: { content: '完整回答' } })
      onEvent({
        event: 'complete',
        data: { conversationId: 9, reply: '完整回答', turnId: payload.turnId, model: 'qwen-plus', sources: [] },
      })
      onEvent({
        event: 'persisted',
        data: { conversationId: 9, turnId: payload.turnId, userMessageId: 71, assistantMessageId: 72 },
      })
      return { conversationId: 9, reply: '完整回答', turnId: payload.turnId, userMessageId: 71, assistantMessageId: 72 }
    })

    const session = authenticatedSession()
    await session.sendStream('同一问题')
    const sharedTurnId = session.messages.value[1].turnId
    await session.retryLast()

    // Late suggestions from Attempt 1 with the SAME turnId must be dropped
    callbacks[0]({
      event: 'suggestions',
      data: { conversationId: 9, turnId: sharedTurnId, suggestions: ['旧尝试的脏追问'] },
    })
    expect(session.activeSuggestions.value).toEqual([])

    // Late transport_error AFTER persisted must NOT surface a false red error banner
    callbacks[1]({
      event: 'transport_error',
      data: { turnId: sharedTurnId, message: '追问阶段连接断开' },
    })
    expect(session.errorMessage.value).toBe('')
  })

  it('hydrates and persists review_trend charts across guest stream and authenticated history reload', async () => {
    const sampleChart = {
      type: 'review_trend',
      title: '近 90 天学员评价趋势',
      scopeLabel: '全平台公开评价',
      windowDays: 90,
      totalReviews: 8,
      avgSchoolStars: 4.75,
      avgCoachStars: 4.88,
      positiveRatePct: 87.5,
      lowStarCount: 1,
      starDistribution: [{ stars: 5, count: 7, ratioPct: 87.5 }],
      points: [{ label: '12-08', reviewCount: 8, avgSchoolStars: 4.75, avgCoachStars: 4.88, positiveRatePct: 87.5 }],
    }

    api.aiChatStream.mockImplementationOnce(async (_payload, { onEvent }) => {
      onEvent({
        event: 'complete',
        data: { reply: '为您展示评价趋势图。', model: 'qwen-plus', sources: [], charts: [sampleChart] },
      })
      return { reply: '为您展示评价趋势图。', model: 'qwen-plus', sources: [], charts: [sampleChart] }
    })

    const guest = useAiChatSession({ token: ref(''), roleCode: ref('') })
    await guest.sendStream('看看评价趋势图')
    expect(guest.messages.value[1].charts).toEqual([sampleChart])
    expect(storage.saveGuestChat).toHaveBeenCalledWith(expect.arrayContaining([
      expect.objectContaining({ role: 'assistant', charts: [sampleChart] }),
    ]))

    api.aiConversations.mockResolvedValueOnce({ items: [{ id: 15, title: '趋势' }], total: 1 })
    api.aiConversationMessages.mockResolvedValueOnce({
      items: [{ id: 2, role: 'assistant', content: '历史趋势图', charts: [sampleChart] }],
      hasMore: false,
      nextBeforeId: null,
    })
    const auth = useAiChatSession({ token: ref('jwt'), roleCode: ref('ADMIN') })
    await auth.resetForIdentity()
    expect(auth.messages.value[0].charts).toEqual([sampleChart])
  })

  it('hydrates and persists sanitized actionCards across non-stream, stream complete/partial/persisted, and history reload without polluting empty rows', async () => {
    const compareCard = {
      type: 'SCHOOL_COMPARE',
      title: '为你整理了 2 家驾校对比',
      schools: [{ schoolId: 1, name: '光谷星辰驾校', city: '武汉', priceC1: 3280 }],
    }
    const drillCard = {
      type: 'SMART_DRILL_LAUNCH',
      title: '交通信号与标志 · AI 靶向特训',
      subject: 1,
      mode: 'SMART_DRILL',
      chapter: '交通信号与标志',
      questionCount: 15,
      routePath: '/app/mock-exam',
    }
    const apptCard = {
      type: 'APPOINTMENT_PREFILL',
      title: '练车预约确认卡',
      defaultCoachId: 3,
      defaultSubjectType: 'SUBJECT2',
      suggestedTime: '2026-12-27 09:00:00',
    }

    // 1. Non-stream send: keeps max 2 valid cards, drops invalid types
    api.aiChat.mockResolvedValueOnce({
      reply: '为您整理了两家驾校。',
      model: 'qwen-plus',
      sources: [],
      actionCards: [compareCard, { type: 'EVIL' }, drillCard, apptCard],
    })
    const guestSend = useAiChatSession({ token: ref(''), roleCode: ref('') })
    await guestSend.send('推荐武汉驾校')
    expect(guestSend.messages.value[1].actionCards).toEqual([compareCard, drillCard])
    expect(storage.saveGuestChat).toHaveBeenCalledWith(expect.arrayContaining([
      expect.objectContaining({ role: 'assistant', actionCards: [compareCard, drillCard] }),
    ]))

    // Empty actionCards must NOT attach the property on assistant message
    api.aiChat.mockResolvedValueOnce({
      reply: '纯知识回答',
      model: 'qwen-plus',
      sources: [],
      actionCards: [],
    })
    await guestSend.send('科目一考什么')
    expect(Object.prototype.hasOwnProperty.call(guestSend.messages.value[3], 'actionCards')).toBe(false)

    // 2. Streaming complete, partial, and persisted events
    let persistedHandler
    api.aiChatStream
      .mockImplementationOnce(async (payload, { onEvent }) => {
        onEvent({
          event: 'partial',
          data: { reply: '半截回答', turnId: payload.turnId, retryable: true, actionCards: [apptCard] },
        })
        return { reply: '半截回答', turnId: payload.turnId, retryable: true, actionCards: [apptCard] }
      })
      .mockImplementationOnce(async (payload, { onEvent }) => {
        persistedHandler = onEvent
        onEvent({
          event: 'complete',
          data: { conversationId: 9, reply: '完整回答', turnId: payload.turnId, model: 'qwen-plus', sources: [] },
        })
        return { conversationId: 9, reply: '完整回答', turnId: payload.turnId, model: 'qwen-plus', sources: [] }
      })

    const authSession = authenticatedSession()
    await authSession.sendStream('约周六练车')
    expect(authSession.messages.value[1].actionCards).toEqual([apptCard])

    await authSession.sendStream('整理薄弱章节')
    const latestAssistant = authSession.messages.value.at(-1)
    expect(Object.prototype.hasOwnProperty.call(latestAssistant, 'actionCards')).toBe(false)
    persistedHandler({
      event: 'persisted',
      data: {
        conversationId: 9,
        turnId: latestAssistant.turnId,
        userMessageId: 81,
        assistantMessageId: 82,
        actionCards: [drillCard],
      },
    })
    expect(latestAssistant.actionCards).toEqual([drillCard])

    // 3. History reload sanitizes valid actionCards and omits empty arrays
    api.aiConversations.mockResolvedValueOnce({ items: [{ id: 16, title: '卡片历史' }], total: 1 })
    api.aiConversationMessages.mockResolvedValueOnce({
      items: [
        { id: 1, role: 'assistant', content: '历史对比', actionCards: [compareCard, { type: 'BAD' }] },
        { id: 2, role: 'assistant', content: '普通历史', actionCards: [] },
      ],
      hasMore: false,
      nextBeforeId: null,
    })
    const reloadSession = useAiChatSession({ token: ref('jwt'), roleCode: ref('STUDENT') })
    await reloadSession.resetForIdentity()
    expect(reloadSession.messages.value[0].actionCards).toEqual([compareCard])
    expect(Object.prototype.hasOwnProperty.call(reloadSession.messages.value[1], 'actionCards')).toBe(false)
  })
})

import { computed, ref, unref } from 'vue'

import {
  aiChat,
  aiChatStream,
  aiConversationMessages,
  aiConversations,
  createAiConversation,
  deleteAiConversation,
} from '@/api/ai'
import { clearGuestChat, loadGuestChat, saveGuestChat } from './guestChatStorage'

const CONVERSATION_PAGE_SIZE = 20
const MESSAGE_PAGE_SIZE = 50
const GUEST_HISTORY_SIZE = 6

function normalizeMessages(items) {
  return Array.isArray(items) ? items : []
}

function normalizeCapabilities(capabilities) {
  if (!Array.isArray(capabilities)) return null
  return capabilities.filter((item) => typeof item === 'string' && item.trim())
}

function temporaryMessageId() {
  return `temporary-${Date.now()}-${Math.random().toString(36).slice(2)}`
}

function logicalTurnId() {
  const uuid = globalThis.crypto?.randomUUID?.()
  return uuid ? `turn-${uuid}` : `turn-${Date.now()}-${Math.random().toString(36).slice(2)}`
}

function buildGuestHistory(messages, excludedIds = []) {
  const excluded = new Set(excludedIds.filter(Boolean))
  return normalizeMessages(messages)
    .filter((item) => {
      if (excluded.has(item.id)) return false
      if (item.role === 'user') return true
      return item.role === 'assistant'
        && item.streamState !== 'partial'
        && item.streamState !== 'streaming'
    })
    .slice(-GUEST_HISTORY_SIZE)
    .map((item) => ({ role: item.role, content: item.content }))
}

function persistableGuestMessages(messages) {
  return normalizeMessages(messages).filter((item) => item.role === 'user'
    || (item.role === 'assistant'
      && item.streamState !== 'partial'
      && item.streamState !== 'streaming'))
}

export function useAiChatSession({ token, roleCode }) {
  const conversations = ref([])
  const messages = ref([])
  const activeConversationId = ref(null)
  const hasEarlierMessages = ref(false)
  const conversationsLoading = ref(false)
  const messagesLoading = ref(false)
  const sending = ref(false)
  const errorMessage = ref('')

  const authenticated = computed(() => Boolean(unref(token)))
  let nextBeforeId = null
  let resetToken = 0
  let selectionToken = 0
  let sendToken = 0
  let conversationLoadToken = 0
  const retryState = ref(null)
  const turnUserIds = new Map()
  let activeTurnId = null

  function clearMemory() {
    conversations.value = []
    messages.value = []
    activeConversationId.value = null
    hasEarlierMessages.value = false
    nextBeforeId = null
    conversationsLoading.value = false
    messagesLoading.value = false
    sending.value = false
    errorMessage.value = ''
    retryState.value = null
    turnUserIds.clear()
    activeTurnId = null
  }

  async function loadConversationPage(
    generation,
    preferredId = activeConversationId.value,
    selected = selectionToken,
  ) {
    const requestToken = ++conversationLoadToken
    conversationsLoading.value = true
    try {
      const page = await aiConversations({ page: 1, pageSize: CONVERSATION_PAGE_SIZE })
      if (generation !== resetToken || requestToken !== conversationLoadToken) return false
      conversations.value = Array.isArray(page?.items) ? page.items : []
      if (selected === selectionToken
        && preferredId
        && conversations.value.some((item) => item.id === preferredId)) {
        activeConversationId.value = preferredId
      }
      return true
    } catch (error) {
      if (generation === resetToken && requestToken === conversationLoadToken) throw error
      return false
    } finally {
      if (generation === resetToken && requestToken === conversationLoadToken) {
        conversationsLoading.value = false
      }
    }
  }

  async function loadMessages(conversationId, generation, { prepend = false, beforeId } = {}) {
    const selected = ++selectionToken
    messagesLoading.value = true
    try {
      const params = { pageSize: MESSAGE_PAGE_SIZE }
      if (beforeId != null) params.beforeId = beforeId
      const page = await aiConversationMessages(conversationId, params)
      if (generation !== resetToken || selected !== selectionToken) return false
      const rows = normalizeMessages(page?.items)
      messages.value = prepend ? [...rows, ...messages.value] : rows
      nextBeforeId = page?.nextBeforeId ?? null
      hasEarlierMessages.value = Boolean(page?.hasMore)
      return true
    } finally {
      if (generation === resetToken && selected === selectionToken) messagesLoading.value = false
    }
  }

  async function resetForIdentity() {
    const generation = ++resetToken
    selectionToken += 1
    clearMemory()

    if (!authenticated.value) {
      messages.value = [...normalizeMessages(loadGuestChat())]
      return
    }

    try {
      const loaded = await loadConversationPage(generation)
      if (!loaded || generation !== resetToken) return
      const first = conversations.value[0]
      if (!first) return
      activeConversationId.value = first.id
      await loadMessages(first.id, generation)
    } catch (error) {
      if (generation === resetToken) errorMessage.value = error?.message || '会话加载失败'
    }
  }

  async function newConversation() {
    if (!authenticated.value) {
      clearGuest()
      return null
    }

    const generation = resetToken
    errorMessage.value = ''
    try {
      const created = await createAiConversation()
      if (generation !== resetToken) return null
      conversations.value = [created, ...conversations.value.filter((item) => item.id !== created.id)]
      activeConversationId.value = created.id
      messages.value = []
      hasEarlierMessages.value = false
      nextBeforeId = null
      selectionToken += 1
      return created
    } catch (error) {
      if (generation === resetToken) errorMessage.value = error?.message || '新建对话失败'
      throw error
    }
  }

  async function selectConversation(id) {
    if (!authenticated.value || id == null) return
    const generation = resetToken
    activeConversationId.value = id
    messages.value = []
    hasEarlierMessages.value = false
    nextBeforeId = null
    errorMessage.value = ''
    try {
      await loadMessages(id, generation)
    } catch (error) {
      if (generation === resetToken) errorMessage.value = error?.message || '消息加载失败'
    }
  }

  async function loadEarlierMessages() {
    if (!authenticated.value || !activeConversationId.value || !hasEarlierMessages.value || messagesLoading.value) {
      return
    }
    const generation = resetToken
    try {
      await loadMessages(activeConversationId.value, generation, {
        prepend: true,
        beforeId: nextBeforeId,
      })
    } catch (error) {
      if (generation === resetToken) errorMessage.value = error?.message || '更早消息加载失败'
    }
  }

  async function send(content) {
    const message = String(content || '').trim()
    if (!message || sending.value) return null

    const requestToken = ++sendToken
    const generation = resetToken
    const selected = selectionToken
    const conversationId = activeConversationId.value
    const turnId = logicalTurnId()
    const guestHistory = authenticated.value ? null : buildGuestHistory(messages.value)
    const temporaryId = temporaryMessageId()
    messages.value.push({ id: temporaryId, role: 'user', content: message })
    sending.value = true
    errorMessage.value = ''

    try {
      const payload = authenticated.value
        ? { conversationId, message, turnId }
        : { message, history: guestHistory, turnId }
      const response = await aiChat(payload)
      if (generation !== resetToken) return null
      if (authenticated.value && selected !== selectionToken) {
        try {
          await loadConversationPage(generation, null)
        } catch (refreshError) {
          if (generation === resetToken) {
            errorMessage.value = refreshError?.message || '会话列表刷新失败'
          }
        }
        return response
      }

      const userRow = messages.value.find((item) => item.id === temporaryId)
      if (userRow) userRow.id = response?.userMessageId ?? temporaryId
      const capabilities = normalizeCapabilities(response?.capabilities)
      const assistantMessage = {
        id: response?.assistantMessageId ?? temporaryMessageId(),
        role: 'assistant',
        content: response?.reply || '',
        model: response?.model || '',
        sources: Array.isArray(response?.sources) ? response.sources : [],
      }
      if (capabilities) assistantMessage.capabilities = capabilities
      messages.value.push(assistantMessage)

      if (!authenticated.value) {
        try {
          saveGuestChat(messages.value)
        } catch (storageError) {
          errorMessage.value = storageError?.message || '浏览器无法保存对话'
        }
      } else {
        activeConversationId.value = response?.conversationId ?? conversationId
        try {
          await loadConversationPage(generation, activeConversationId.value)
        } catch (refreshError) {
          if (generation === resetToken) {
            errorMessage.value = refreshError?.message || '会话列表刷新失败'
          }
        }
      }
      return response
    } catch (error) {
      if (generation === resetToken && selected === selectionToken) {
        messages.value = messages.value.filter((item) => item.id !== temporaryId)
        errorMessage.value = error?.message || 'AI 服务暂时不可用'
      }
      throw error
    } finally {
      if (generation === resetToken && requestToken === sendToken) sending.value = false
    }
  }

  async function sendStream(content, options = {}) {
    const message = String(content || '').trim()
    if (!message || sending.value) return null

    const requestToken = ++sendToken
    const generation = resetToken
    const selected = selectionToken
    const conversationId = activeConversationId.value
    const retryOf = options.retryOf || null
    const retrying = Boolean(retryOf)
    const turnId = options.turnId || logicalTurnId()
    activeTurnId = turnId
    const previousRetry = retrying ? retryState.value : null
    const previousAssistant = retrying
      ? messages.value.find((item) => item.id === retryOf && item.role === 'assistant')
      : null
    const previousUserId = options.userId || previousRetry?.userId
    const existingUser = retrying
      ? messages.value.find((item) => item.id === previousUserId && item.role === 'user')
      : null
    const temporaryUserId = existingUser?.id || temporaryMessageId()
    const temporaryAssistantId = temporaryMessageId()
    let streamConversationId = conversationId
    let terminalState = null
    let assistantId = temporaryAssistantId
    let assistantAttempt = null

    const historyExcludedIds = retrying
      ? [temporaryUserId, retryOf]
      : []
    const history = authenticated.value ? null : buildGuestHistory(messages.value, historyExcludedIds)

    if (!existingUser) {
      messages.value.push({ id: temporaryUserId, role: 'user', content: message })
    }
    messages.value.push({
      id: temporaryAssistantId,
      role: 'assistant',
      content: '',
      streamState: 'streaming',
      turnId,
    })
    assistantAttempt = messages.value[messages.value.length - 1]
    turnUserIds.set(turnId, temporaryUserId)
    if (previousAssistant) previousAssistant.retryable = false
    sending.value = true
    errorMessage.value = ''

    function activeSelection() {
      return generation === resetToken && selected === selectionToken
    }

    function currentAssistant() {
      return messages.value.includes(assistantAttempt) ? assistantAttempt : null
    }

    function setSendingFalseForCurrentRequest() {
      if (generation === resetToken && requestToken === sendToken) sending.value = false
    }

    function applyResponse(response) {
      const assistant = currentAssistant()
      if (!assistant || !response) return assistant
      if (typeof response.reply === 'string' && response.reply) assistant.content = response.reply
      if (response.model != null) assistant.model = response.model
      if (Array.isArray(response.sources)) assistant.sources = response.sources
      const capabilities = normalizeCapabilities(response.capabilities)
      if (capabilities) assistant.capabilities = capabilities
      if (response.assistantMessageId != null) {
        assistant.id = response.assistantMessageId
        assistantId = response.assistantMessageId
      }
      if (response.turnId) assistant.turnId = response.turnId
      const userId = turnUserIds.get(turnId)
      const user = messages.value.find((item) => item.id === userId && item.role === 'user')
      if (user && response.userMessageId != null) {
        user.id = response.userMessageId
        turnUserIds.set(turnId, response.userMessageId)
      }
      return assistant
    }

    function markComplete(response) {
      const assistant = applyResponse(response)
      if (!assistant) return
      assistant.streamState = 'complete'
      assistant.retryable = false
      if (retryState.value?.turnId === turnId) retryState.value = null
      terminalState = 'complete'
      setSendingFalseForCurrentRequest()
    }

    function markPartial(response) {
      const assistant = applyResponse(response)
      if (!assistant) return
      assistant.streamState = 'partial'
      assistant.retryable = response?.retryable !== false
      retryState.value = {
        message,
        turnId,
        assistantId,
        userId: turnUserIds.get(turnId),
        generation,
        selected,
      }
      terminalState = 'partial'
      setSendingFalseForCurrentRequest()
    }

    function applyPersistenceEvent(event) {
      const data = event?.data
      const eventTurnId = data?.turnId
      if (!eventTurnId || eventTurnId !== turnId || !activeSelection()) return
      const assistant = currentAssistant()
      if (!assistant) return
      if (event.event === 'persisted') {
        assistant.persistState = 'persisted'
        assistant.persisted = true
        assistant.persistError = ''
        const capabilities = normalizeCapabilities(data.capabilities)
        if (capabilities && (capabilities.length > 0 || !Array.isArray(assistant.capabilities))) {
          assistant.capabilities = capabilities
        }
        if (data.assistantMessageId != null && assistant.streamState === 'complete') {
          assistant.id = data.assistantMessageId
        }
        const userId = turnUserIds.get(eventTurnId)
        const user = messages.value.find((item) => item.id === userId && item.role === 'user')
        if (user && data.userMessageId != null) {
          user.id = data.userMessageId
          turnUserIds.set(eventTurnId, data.userMessageId)
        }
      } else if (event.event === 'persist_error') {
        assistant.persistState = 'error'
        assistant.persisted = false
        assistant.persistError = data.message || '回答已生成，但保存失败'
      }
    }

    function applyTransportErrorEvent(event) {
      const data = event?.data || {}
      const eventTurnId = data.turnId
      if (!activeSelection() || activeTurnId !== turnId
        || (eventTurnId && eventTurnId !== turnId)) return
      errorMessage.value = data.message || '流式连接在内容完成后中断'
    }

    try {
      const payload = authenticated.value
        ? { conversationId, message, turnId }
        : { message, history, turnId }
      const response = await aiChatStream(payload, {
        onEvent: (event) => {
          if (!event) return
          if (event.event === 'persisted' || event.event === 'persist_error') {
            applyPersistenceEvent(event)
            return
          }
          if (event.event === 'transport_error') {
            applyTransportErrorEvent(event)
            return
          }
          if (!activeSelection()) return
          if (event.event === 'start' && event.data?.conversationId != null) {
            streamConversationId = event.data.conversationId
            activeConversationId.value = streamConversationId
          } else if (event.event === 'delta') {
            const assistant = currentAssistant()
            const fragment = event.data?.content
            if (assistant && typeof fragment === 'string' && fragment) assistant.content += fragment
          } else if (event.event === 'complete') {
            markComplete(event.data)
          } else if (event.event === 'partial') {
            markPartial(event.data)
          }
        },
      })
      if (generation !== resetToken) return null
      if (terminalState === 'partial' || response?.retryable === true) markPartial(response)
      else if (terminalState !== 'complete') markComplete(response)
      setSendingFalseForCurrentRequest()
      if (authenticated.value && selected !== selectionToken) {
        try {
          await loadConversationPage(generation, null)
        } catch (refreshError) {
          if (generation === resetToken) {
            errorMessage.value = refreshError?.message || '会话列表刷新失败'
          }
        }
        return response
      }

      const assistant = currentAssistant()
      const userRow = messages.value.find((item) => item.id === turnUserIds.get(turnId))
      if (userRow && response?.userMessageId != null) userRow.id = response.userMessageId
      if (assistant && response?.assistantMessageId != null && terminalState !== 'partial') {
        assistant.id = response.assistantMessageId
        assistantId = response.assistantMessageId
      }

      if (!authenticated.value) {
        if (terminalState === 'complete') {
          try {
            saveGuestChat(persistableGuestMessages(messages.value))
          } catch (storageError) {
            errorMessage.value = storageError?.message || '浏览器无法保存对话'
          }
        }
      } else {
        activeConversationId.value = response?.conversationId ?? streamConversationId ?? conversationId
        if (terminalState === 'complete') {
          try {
            await loadConversationPage(generation, activeConversationId.value)
          } catch (refreshError) {
            if (generation === resetToken) {
              errorMessage.value = refreshError?.message || '会话列表刷新失败'
            }
          }
        }
      }
      return response
    } catch (error) {
      if (activeSelection()) {
        const assistant = currentAssistant()
        if (!assistant?.content) {
          messages.value = messages.value.filter((item) => {
            if (item.id === assistantId) return false
            if (!retrying && item.id === temporaryUserId) return false
            return true
          })
          if (retrying) {
            if (previousAssistant) previousAssistant.retryable = true
            retryState.value = previousRetry
          }
        } else if (assistant && terminalState !== 'complete') {
          markPartial({ reply: assistant.content, turnId, retryable: true })
        }
        errorMessage.value = error?.message || 'AI 服务暂时不可用'
      }
      throw error
    } finally {
      setSendingFalseForCurrentRequest()
    }
  }

  async function retryLast() {
    const retry = retryState.value
    if (!retry || sending.value) return null
    const assistant = messages.value.find((item) => item.id === retry.assistantId)
    if (!assistant || assistant.streamState !== 'partial') return null
    return sendStream(retry.message, {
      retryOf: retry.assistantId,
      turnId: retry.turnId,
      userId: retry.userId,
    })
  }

  async function removeConversation(id) {
    if (!authenticated.value || id == null) return
    const generation = resetToken
    errorMessage.value = ''
    try {
      await deleteAiConversation(id)
      if (generation !== resetToken) return
      const removedIndex = conversations.value.findIndex((item) => item.id === id)
      conversations.value = conversations.value.filter((item) => item.id !== id)
      if (activeConversationId.value !== id) return

      const next = conversations.value[Math.max(0, removedIndex)] || conversations.value[0]
      if (next) {
        await selectConversation(next.id)
      } else {
        activeConversationId.value = null
        messages.value = []
        hasEarlierMessages.value = false
        nextBeforeId = null
      }
    } catch (error) {
      if (generation === resetToken) errorMessage.value = error?.message || '删除会话失败'
      throw error
    }
  }

  function clearGuest() {
    if (authenticated.value) return
    clearGuestChat()
    messages.value = []
    errorMessage.value = ''
  }

  return {
    conversations,
    messages,
    activeConversationId,
    hasEarlierMessages,
    conversationsLoading,
    messagesLoading,
    sending,
    errorMessage,
    resetForIdentity,
    newConversation,
    selectConversation,
    loadEarlierMessages,
    send,
    sendStream,
    retryLast,
    removeConversation,
    clearGuest,
  }
}

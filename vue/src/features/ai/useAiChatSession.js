import { computed, ref, unref } from 'vue'

import {
  aiChat,
  aiChatStream,
  aiConversationMessages,
  aiConversations,
  aiInitialSuggestions,
  createAiConversation,
  deleteAiConversation,
} from '@/api/ai'
import { clearGuestChat, loadGuestChat, saveGuestChat } from './guestChatStorage'

const CONVERSATION_PAGE_SIZE = 20
const MESSAGE_PAGE_SIZE = 50
const GUEST_HISTORY_SIZE = 6
const ACTION_CARD_TYPES = new Set(['SCHOOL_COMPARE', 'APPOINTMENT_PREFILL', 'SMART_DRILL_LAUNCH'])

function normalizeMessages(items) {
  return Array.isArray(items) ? items : []
}

function normalizeCapabilities(capabilities) {
  if (!Array.isArray(capabilities)) return null
  return capabilities.filter((item) => typeof item === 'string' && item.trim())
}

function normalizeStringList(items, limit = 8) {
  if (!Array.isArray(items)) return null
  return items
    .filter((item) => typeof item === 'string' && item.trim())
    .map((item) => item.trim())
    .slice(0, limit)
}

function normalizeCharts(items) {
  if (!Array.isArray(items)) return null
  const cleaned = items
    .filter((item) => item && typeof item === 'object' && item.type === 'review_trend')
    .slice(0, 2)
  return cleaned.length ? cleaned : null
}

function normalizeActionCards(items) {
  if (!Array.isArray(items)) return null
  const cleaned = items
    .filter((item) => item && typeof item === 'object' && ACTION_CARD_TYPES.has(item.type))
    .slice(0, 2)
  return cleaned.length ? cleaned : null
}

function sanitizeHistoryRow(row) {
  if (!row || typeof row !== 'object') return row
  if (!Object.prototype.hasOwnProperty.call(row, 'actionCards')) return row
  const actionCards = normalizeActionCards(row.actionCards)
  if (actionCards?.length) return { ...row, actionCards }
  const next = { ...row }
  delete next.actionCards
  return next
}

function extractLatestSuggestions(rows) {
  const list = normalizeMessages(rows)
  for (let index = list.length - 1; index >= 0; index -= 1) {
    const row = list[index]
    if (row?.role === 'assistant') {
      const suggestions = normalizeStringList(row.suggestions, 4)
      if (suggestions?.length) return suggestions
    }
  }
  return null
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
  const activeSuggestions = ref([])
  const suggestionsLoading = ref(false)

  const authenticated = computed(() => Boolean(unref(token)))
  let nextBeforeId = null
  let resetToken = 0
  let selectionToken = 0
  let sendToken = 0
  let conversationLoadToken = 0
  let initialSuggestionsToken = 0
  let initialSuggestionsCache = []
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
    activeSuggestions.value = []
    suggestionsLoading.value = false
    initialSuggestionsCache = []
    retryState.value = null
    turnUserIds.clear()
    activeTurnId = null
  }

  function syncSuggestionsFromMessages(rows) {
    const latest = extractLatestSuggestions(rows)
    if (latest?.length) {
      activeSuggestions.value = latest
    } else {
      activeSuggestions.value = [...initialSuggestionsCache]
    }
  }

  async function loadInitialSuggestions(generation) {
    if (typeof aiInitialSuggestions !== 'function') return
    const reqToken = ++initialSuggestionsToken
    suggestionsLoading.value = true
    try {
      const result = await aiInitialSuggestions()
      if (generation !== resetToken || reqToken !== initialSuggestionsToken) return
      const suggestions = normalizeStringList(result?.suggestions, 4) || []
      initialSuggestionsCache = suggestions
      const latestFromMessages = extractLatestSuggestions(messages.value)
      if (!latestFromMessages?.length && !activeTurnId) {
        activeSuggestions.value = [...suggestions]
      }
    } catch {
      // Silently fall back to static props.prompts when cold-start suggestions fail.
    } finally {
      if (generation === resetToken && reqToken === initialSuggestionsToken) {
        suggestionsLoading.value = false
      }
    }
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
      const rows = normalizeMessages(page?.items).map(sanitizeHistoryRow)
      messages.value = prepend ? [...rows, ...messages.value] : rows
      nextBeforeId = page?.nextBeforeId ?? null
      hasEarlierMessages.value = Boolean(page?.hasMore)
      if (!prepend) syncSuggestionsFromMessages(rows)
      return true
    } finally {
      if (generation === resetToken && selected === selectionToken) messagesLoading.value = false
    }
  }

  async function resetForIdentity() {
    const generation = ++resetToken
    selectionToken += 1
    clearMemory()
    const initialTask = loadInitialSuggestions(generation)

    if (!authenticated.value) {
      const guestRows = [...normalizeMessages(loadGuestChat())]
      messages.value = guestRows
      const restored = extractLatestSuggestions(guestRows)
      if (restored?.length) activeSuggestions.value = restored
      await initialTask
      return
    }

    try {
      const loaded = await loadConversationPage(generation)
      if (!loaded || generation !== resetToken) return
      const first = conversations.value[0]
      if (!first) {
        await initialTask
        return
      }
      activeConversationId.value = first.id
      await loadMessages(first.id, generation)
      await initialTask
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
      activeTurnId = null
      selectionToken += 1
      activeSuggestions.value = [...initialSuggestionsCache]
      await loadInitialSuggestions(generation)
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
    activeTurnId = null
    errorMessage.value = ''
    activeSuggestions.value = [...initialSuggestionsCache]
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
    activeTurnId = turnId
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
      const dataSources = normalizeStringList(response?.dataSources, 12)
      const suggestions = normalizeStringList(response?.suggestions, 4)
      const charts = normalizeCharts(response?.charts)
      const actionCards = normalizeActionCards(response?.actionCards)
      const assistantMessage = {
        id: response?.assistantMessageId ?? temporaryMessageId(),
        role: 'assistant',
        content: response?.reply || '',
        model: response?.model || '',
        sources: Array.isArray(response?.sources) ? response.sources : [],
      }
      if (capabilities) assistantMessage.capabilities = capabilities
      if (dataSources?.length) assistantMessage.dataSources = dataSources
      if (charts?.length) assistantMessage.charts = charts
      if (actionCards?.length) assistantMessage.actionCards = actionCards
      if (suggestions?.length) {
        assistantMessage.suggestions = suggestions
        activeSuggestions.value = suggestions
      }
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
      statusText: '',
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
      assistant.statusText = ''
      if (typeof response.reply === 'string' && response.reply) assistant.content = response.reply
      if (response.model != null) assistant.model = response.model
      if (Array.isArray(response.sources)) assistant.sources = response.sources
      const capabilities = normalizeCapabilities(response.capabilities)
      if (capabilities) assistant.capabilities = capabilities
      const dataSources = normalizeStringList(response.dataSources, 12)
      if (dataSources?.length) assistant.dataSources = dataSources
      const charts = normalizeCharts(response.charts)
      if (charts?.length) assistant.charts = charts
      const actionCards = normalizeActionCards(response.actionCards)
      if (actionCards?.length) assistant.actionCards = actionCards
      const suggestions = normalizeStringList(response.suggestions, 4)
      if (suggestions?.length) {
        assistant.suggestions = suggestions
        if (activeSelection() && activeTurnId === turnId) {
          activeSuggestions.value = suggestions
        }
      }
      if (response.assistantMessageId != null) {
        assistant.id = response.assistantMessageId
        assistantId = response.assistantMessageId
      }
      if (response.conversationId != null && activeSelection()) {
        streamConversationId = response.conversationId
        activeConversationId.value = response.conversationId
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
        const dataSources = normalizeStringList(data.dataSources, 12)
        if (dataSources?.length) {
          assistant.dataSources = dataSources
        }
        const charts = normalizeCharts(data.charts)
        if (charts?.length) {
          assistant.charts = charts
        }
        const actionCards = normalizeActionCards(data.actionCards)
        if (actionCards?.length) {
          assistant.actionCards = actionCards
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
      const assistant = currentAssistant()
      if ((!authenticated.value && terminalState === 'complete')
        || assistant?.persistState === 'persisted') {
        return
      }
      errorMessage.value = data.message || '流式连接在内容完成后中断'
    }

    function applySuggestionsEvent(event) {
      const data = event?.data
      const nextSuggestions = normalizeStringList(data?.suggestions, 4)
      if (!nextSuggestions?.length) return
      if (!activeSelection()) return
      if (requestToken !== sendToken) return
      const eventTurnId = data?.turnId
      if (eventTurnId && eventTurnId !== turnId) return
      if (activeTurnId !== turnId) return
      const eventConversationId = data?.conversationId ?? streamConversationId
      if (authenticated.value && eventConversationId != null
        && activeConversationId.value !== eventConversationId) {
        return
      }
      const assistant = currentAssistant()
      if (assistant && assistant.streamState !== 'complete') return
      if (assistant) {
        assistant.suggestions = nextSuggestions
      }
      activeSuggestions.value = nextSuggestions
      if (!authenticated.value && terminalState === 'complete') {
        try {
          saveGuestChat(persistableGuestMessages(messages.value))
        } catch {
          // Best-effort guest suggestions persistence; never disrupt a completed turn.
        }
      }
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
          if (event.event === 'suggestions') {
            applySuggestionsEvent(event)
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
          } else if (event.event === 'status') {
            const assistant = currentAssistant()
            const statusMessage = event.data?.message
            if (assistant && assistant.streamState === 'streaming'
              && typeof statusMessage === 'string' && statusMessage.trim()) {
              assistant.statusText = statusMessage.trim()
            }
          } else if (event.event === 'delta') {
            const assistant = currentAssistant()
            const fragment = event.data?.content
            if (assistant && typeof fragment === 'string' && fragment) {
              if (fragment.trim()) assistant.statusText = ''
              assistant.content += fragment
            }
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
        activeTurnId = null
        selectionToken += 1
        activeSuggestions.value = [...initialSuggestionsCache]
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
    activeTurnId = null
    selectionToken += 1
    activeSuggestions.value = [...initialSuggestionsCache]
    if (!initialSuggestionsCache.length) {
      loadInitialSuggestions(resetToken)
    }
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
    activeSuggestions,
    suggestionsLoading,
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

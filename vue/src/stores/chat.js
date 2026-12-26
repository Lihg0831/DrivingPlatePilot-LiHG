import { defineStore } from 'pinia'
import { computed, ref } from 'vue'
import {
  chatClaimGuest,
  chatCreateOrRenewGuest,
  chatForwardMessage,
  chatGetSuggestions,
  chatIssueWsTicket,
  chatListContacts,
  chatListConversations,
  chatListEssences,
  chatListMembers,
  chatListMessages,
  chatListMessagesAround,
  chatMarkRead,
  chatOpenDirect,
  chatOpenGuestInquiry,
  chatRecallMessage,
  chatSendMessage,
  chatToggleEssence,
  chatToggleReaction,
  chatUpdateAnnouncement,
  chatUpdateSettings,
} from '@/api/chat'
import { feedbackUnreadCount } from '@/api/feedback'
import {
  clearGuestIdentity,
  loadGuestIdentity,
  saveGuestIdentity,
} from '@/features/chat/guestChatIdentity'
import { createChatSocket } from '@/features/chat/useChatSocket'
import { useUserStore } from '@/stores/user'

function makeClientMsgId() {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID()
  }
  return `msg-${Date.now()}-${Math.random().toString(16).slice(2, 10)}`
}

export const useChatStore = defineStore('chat', () => {
  const wsStatus = ref('disconnected')
  const connectedIdentityKey = ref('')
  const guestIdentity = ref(loadGuestIdentity())

  const conversations = ref([])
  const contacts = ref([])
  const activeConversationId = ref(null)
  const messagesByConv = ref({})
  const essencesByConv = ref({})
  const membersByConv = ref({})
  const typingByConv = ref({})
  const quoteDraftByConv = ref({})
  const suggestionsByConv = ref({})
  const suggestionsLoading = ref(false)
  const feedbackUnreadCountRef = ref(0)
  const latestFeedbackNotify = ref(null)
  const loadingConversations = ref(false)
  const loadingMessages = ref(false)

  let socketClient = null
  let connectingPromise = null
  let claimPromise = null
  const typingTimers = new Map()
  const suggestionSeqByConv = new Map()
  const suggestionInFlightKey = new Map()

  const activeConversation = computed(() =>
    conversations.value.find((c) => c.id === activeConversationId.value) || null,
  )

  const activeMessages = computed(() =>
    activeConversationId.value ? (messagesByConv.value[activeConversationId.value] || []) : [],
  )

  const activeEssences = computed(() =>
    activeConversationId.value ? (essencesByConv.value[activeConversationId.value] || []) : [],
  )

  const activeMembers = computed(() =>
    activeConversationId.value ? (membersByConv.value[activeConversationId.value] || []) : [],
  )

  const activeQuoteDraft = computed(() =>
    activeConversationId.value ? (quoteDraftByConv.value[activeConversationId.value] || null) : null,
  )

  const activeSuggestions = computed(() =>
    activeConversationId.value
      ? (suggestionsByConv.value[activeConversationId.value] || { perspective: 'ASKER', source: 'COLD_START', suggestions: [] })
      : { perspective: 'ASKER', source: 'COLD_START', suggestions: [] },
  )

  const totalChatUnread = computed(() =>
    conversations.value.reduce((sum, c) => sum + (Number(c.unreadCount) || 0), 0),
  )

  const totalMentionUnread = computed(() =>
    conversations.value.reduce((sum, c) => sum + (Number(c.mentionUnreadCount) || 0), 0),
  )

  const feedbackUnreadCountState = computed({
    get: () => feedbackUnreadCountRef.value,
    set: (v) => { feedbackUnreadCountRef.value = Math.max(0, Number(v) || 0) },
  })

  const totalUnreadBadge = computed(() =>
    totalChatUnread.value + feedbackUnreadCountRef.value,
  )

  async function ensureGuestSession() {
    const res = await chatCreateOrRenewGuest()
    if (res?.guestToken) {
      saveGuestIdentity(res)
      guestIdentity.value = res
    }
    return res
  }

  async function claimGuestIfNeeded() {
    const userStore = useUserStore()
    if (!userStore?.token || userStore?.user?.roleCode !== 'STUDENT') return null
    const saved = loadGuestIdentity()
    if (!saved?.guestToken) return null
    if (claimPromise) return claimPromise
    claimPromise = (async () => {
      try {
        const res = await chatClaimGuest(saved.guestToken)
        clearGuestIdentity()
        guestIdentity.value = null
        return res
      } catch {
        return null
      } finally {
        claimPromise = null
      }
    })()
    return claimPromise
  }

  async function connect() {
    if (wsStatus.value === 'connected') {
      return
    }
    if (connectingPromise) {
      return connectingPromise
    }
    connectingPromise = (async () => {
      const userStore = useUserStore()
      if (!userStore?.token && !guestIdentity.value?.guestToken) {
        await ensureGuestSession()
      }
      if (!socketClient) {
        socketClient = createChatSocket({
          fetchTicket: () => chatIssueWsTicket(),
          onFrame: (frame) => handleWsFrame(frame),
          onStatusChange: (status) => { wsStatus.value = status },
          onReconnect: () => {
            void loadConversations()
            if (activeConversationId.value) {
              void catchUpMessages(activeConversationId.value)
            }
          },
        })
      }
      await socketClient.connect()
    })()
    try {
      await connectingPromise
    } finally {
      connectingPromise = null
    }
  }

  function disconnect() {
    connectingPromise = null
    socketClient?.disconnect()
    socketClient = null
    wsStatus.value = 'disconnected'
  }

  function resetAll() {
    disconnect()
    conversations.value = []
    contacts.value = []
    activeConversationId.value = null
    messagesByConv.value = {}
    essencesByConv.value = {}
    membersByConv.value = {}
    typingByConv.value = {}
    quoteDraftByConv.value = {}
    suggestionsByConv.value = {}
    feedbackUnreadCountRef.value = 0
    latestFeedbackNotify.value = null
  }

  async function loadConversations() {
    loadingConversations.value = true
    try {
      const list = await chatListConversations()
      conversations.value = Array.isArray(list) ? list : []
      return conversations.value
    } finally {
      loadingConversations.value = false
    }
  }

  async function loadContacts() {
    const userStore = useUserStore()
    if (!userStore?.token) {
      contacts.value = []
      return []
    }
    const list = await chatListContacts()
    contacts.value = Array.isArray(list) ? list : []
    return contacts.value
  }

  async function refreshFeedbackUnread() {
    const userStore = useUserStore()
    if (!userStore?.token) {
      feedbackUnreadCountRef.value = 0
      return 0
    }
    try {
      const res = await feedbackUnreadCount()
      feedbackUnreadCountRef.value = Number(res?.unreadCount) || 0
    } catch {
      // keep previous value silently
    }
    return feedbackUnreadCountRef.value
  }

  function isConversationWritable(conv) {
    if (!conv) return true
    return conv.status === 'ACTIVE' && (!conv.membershipStatus || conv.membershipStatus === 'ACTIVE')
  }

  async function selectConversation(convId) {
    activeConversationId.value = convId
    if (!convId) return
    loadingMessages.value = true
    try {
      const msgs = await chatListMessages(convId, { limit: 40 })
      messagesByConv.value = { ...messagesByConv.value, [convId]: Array.isArray(msgs) ? msgs : [] }
      const conv = conversations.value.find((c) => c.id === convId)
      const isGroup = conv && (conv.convType === 'SCHOOL_COACH_GROUP' || conv.convType === 'COACH_STUDENT_GROUP')
      if (isGroup) {
        await Promise.all([loadEssences(convId), loadMembers(convId)])
      }
      const lastId = msgs?.length ? msgs[msgs.length - 1].id : conv?.lastMsgId
      if (conv && (conv.unreadCount > 0 || conv.mentionUnreadCount > 0 || lastId)) {
        await markConversationRead(convId, lastId)
      }
      if (conv && !isConversationWritable(conv)) {
        suggestionsByConv.value = {
          ...suggestionsByConv.value,
          [convId]: { perspective: 'ASKER', source: 'READ_ONLY', suggestions: [] },
        }
      } else {
        void loadSuggestions(convId, quoteDraftByConv.value[convId]?.id || null)
      }
    } catch (err) {
      if (activeConversationId.value === convId && (err?.code === 403 || err?.code === 404 || err?.httpStatus === 403 || err?.httpStatus === 404)) {
        activeConversationId.value = null
      }
      throw err
    } finally {
      loadingMessages.value = false
    }
  }

  async function loadOlderMessages(convId) {
    const existing = messagesByConv.value[convId] || []
    if (!existing.length) return []
    const oldestId = existing[0].id
    const older = await chatListMessages(convId, { beforeId: oldestId, limit: 30 })
    if (Array.isArray(older) && older.length) {
      const seen = new Set(existing.map((m) => m.id))
      const merged = [...older.filter((m) => !seen.has(m.id)), ...existing]
      messagesByConv.value = { ...messagesByConv.value, [convId]: merged }
    }
    return older || []
  }

  async function catchUpMessages(convId) {
    const existing = messagesByConv.value[convId] || []
    const afterId = existing.length ? existing[existing.length - 1].id : null
    if (!afterId) return
    const newer = await chatListMessages(convId, { afterId, limit: 50 })
    if (Array.isArray(newer) && newer.length) {
      const seen = new Set(existing.map((m) => m.id))
      const merged = [...existing, ...newer.filter((m) => !seen.has(m.id))]
      messagesByConv.value = { ...messagesByConv.value, [convId]: merged }
    }
  }

  async function jumpToMessageWindow(convId, msgId) {
    const rows = await chatListMessagesAround(convId, msgId, 15)
    if (Array.isArray(rows) && rows.length) {
      messagesByConv.value = { ...messagesByConv.value, [convId]: rows }
    }
    return rows || []
  }

  async function loadEssences(convId) {
    const userStore = useUserStore()
    if (!userStore?.token) return []
    const list = await chatListEssences(convId)
    essencesByConv.value = { ...essencesByConv.value, [convId]: Array.isArray(list) ? list : [] }
    return essencesByConv.value[convId]
  }

  async function loadMembers(convId) {
    const userStore = useUserStore()
    if (!userStore?.token) return []
    const list = await chatListMembers(convId)
    membersByConv.value = { ...membersByConv.value, [convId]: Array.isArray(list) ? list : [] }
    return membersByConv.value[convId]
  }

  async function openDirectConversation(targetUserId) {
    const conv = await chatOpenDirect(targetUserId)
    upsertConversation(conv)
    await selectConversation(conv.id)
    return conv
  }

  async function openGuestInquiryConversation({ schoolId, coachId = null, sendContextCard = true }) {
    const userStore = useUserStore()
    if (!userStore?.token && !guestIdentity.value?.guestToken) {
      await ensureGuestSession()
    }
    const conv = await chatOpenGuestInquiry({ schoolId, coachId, sendContextCard })
    upsertConversation(conv)
    await selectConversation(conv.id)
    if (wsStatus.value !== 'connected') {
      void connect()
    }
    return conv
  }

  async function sendMessage(convId, { msgType = 'TEXT', content = '', payload = null, replyToMsgId = null, mentionUserIds = [], mentionAll = false }) {
    const res = await chatSendMessage(convId, {
      clientMsgId: makeClientMsgId(),
      msgType,
      content,
      payload,
      replyToMsgId,
      mentionUserIds,
      mentionAll,
    })
    appendMessageLocally(convId, res)
    setQuoteDraft(convId, null)
    void loadSuggestions(convId, null)
    return res
  }

  async function recallMessage(msgId) {
    await chatRecallMessage(msgId)
    // Optimistically sync local message & sidebar preview in case WS is delayed/offline
    for (const [cidRaw, list] of Object.entries(messagesByConv.value)) {
      const target = (list || []).find((m) => m.id === msgId)
      if (!target) continue
      const cid = Number(cidRaw)
      const recalledPreview = `${target.senderName || '我'} 撤回了一条消息`
      applyRecalledLocally(cid, msgId, recalledPreview, false)
      break
    }
  }

  async function toggleReaction(msgId, emoji) {
    return chatToggleReaction(msgId, emoji)
  }

  async function toggleEssence(msgId, config) {
    const res = config ? await chatToggleEssence(msgId, config) : await chatToggleEssence(msgId)
    if (res?.conversationId) {
      const list = messagesByConv.value[res.conversationId] || []
      messagesByConv.value = {
        ...messagesByConv.value,
        [res.conversationId]: list.map((m) =>
          m.id === msgId ? { ...m, pinnedEssence: res.pinnedEssence, pinnedEssenceAt: res.pinnedEssenceAt } : m,
        ),
      }
      await loadEssences(res.conversationId)
    }
    return res
  }

  async function updateAnnouncement(convId, announcement) {
    await chatUpdateAnnouncement(convId, announcement)
    conversations.value = conversations.value.map((c) =>
      c.id === convId ? { ...c, announcement: announcement?.trim() || null } : c,
    )
  }

  async function updateSettings(convId, settings) {
    const updated = await chatUpdateSettings(convId, settings)
    upsertConversation(updated)
    return updated
  }

  async function markConversationRead(convId, lastReadMsgId = null) {
    try {
      await chatMarkRead(convId, lastReadMsgId)
      conversations.value = conversations.value.map((c) =>
        c.id === convId
          ? { ...c, unreadCount: 0, mentionUnreadCount: 0, lastReadMsgId: lastReadMsgId || c.lastReadMsgId }
          : c,
      )
    } catch {
      // ignore transient error
    }
  }

  async function forwardMessage(msgId, targetConvIds) {
    return chatForwardMessage(msgId, targetConvIds)
  }

  function setQuoteDraft(convId, msg) {
    if (!convId) return
    quoteDraftByConv.value = { ...quoteDraftByConv.value, [convId]: msg || null }
    if (msg?.id) {
      void loadSuggestions(convId, msg.id)
    }
  }

  async function loadSuggestions(convId, replyToMsgId = null, { force = false } = {}) {
    if (!convId) return
    const conv = conversations.value.find((c) => c.id === convId)
    if (conv && !isConversationWritable(conv)) {
      suggestionsByConv.value = {
        ...suggestionsByConv.value,
        [convId]: { perspective: 'ASKER', source: 'READ_ONLY', suggestions: [] },
      }
      suggestionsLoading.value = false
      return
    }
    const reqKey = `${convId}:${replyToMsgId || ''}`
    if (!force && suggestionInFlightKey.get(convId) === reqKey) {
      return
    }
    const nextSeq = (suggestionSeqByConv.get(convId) || 0) + 1
    suggestionSeqByConv.set(convId, nextSeq)
    suggestionInFlightKey.set(convId, reqKey)
    suggestionsLoading.value = true
    try {
      const res = await chatGetSuggestions(convId, replyToMsgId)
      if (res && suggestionSeqByConv.get(convId) === nextSeq) {
        suggestionsByConv.value = { ...suggestionsByConv.value, [convId]: res }
      }
    } catch {
      // keep existing suggestions silently
    } finally {
      if (suggestionSeqByConv.get(convId) === nextSeq) {
        suggestionInFlightKey.delete(convId)
        suggestionsLoading.value = false
      }
    }
  }

  function sendTyping(convId, active) {
    if (!convId) return
    socketClient?.send({ type: active ? 'TYPING_START' : 'TYPING_STOP', convId })
  }

  function upsertConversation(conv) {
    if (!conv?.id) return
    const idx = conversations.value.findIndex((c) => c.id === conv.id)
    if (idx >= 0) {
      const next = [...conversations.value]
      next[idx] = { ...next[idx], ...conv }
      conversations.value = sortConversations(next)
    } else {
      conversations.value = sortConversations([conv, ...conversations.value])
    }
  }

  function appendMessageLocally(convId, msg) {
    if (!convId || !msg?.id) return
    const list = messagesByConv.value[convId] || []
    if (!list.some((m) => m.id === msg.id)) {
      messagesByConv.value = { ...messagesByConv.value, [convId]: [...list, msg] }
    }
    const idx = conversations.value.findIndex((c) => c.id === convId)
    if (idx >= 0) {
      const next = [...conversations.value]
      next[idx] = {
        ...next[idx],
        lastMsgId: msg.id,
        lastMsgPreview: msg.content || next[idx].lastMsgPreview,
        lastMsgTime: msg.createTime || new Date().toISOString(),
      }
      conversations.value = sortConversations(next)
    }
  }

  function applyRecalledLocally(convId, msgId, recalledPreview, isLastFromServer) {
    const list = messagesByConv.value[convId] || []
    messagesByConv.value = {
      ...messagesByConv.value,
      [convId]: list.map((m) => {
        if (m.id === msgId) {
          return { ...m, recalled: true, content: '', payload: null, pinnedEssence: false, reactions: [] }
        }
        if (m.replyToMsgId === msgId) {
          return { ...m, replyRecalled: true }
        }
        return m
      }),
    }
    const idx = conversations.value.findIndex((c) => c.id === convId)
    if (idx >= 0) {
      const conv = conversations.value[idx]
      const listLastId = list.length ? list[list.length - 1].id : null
      if (isLastFromServer || conv.lastMsgId === msgId || listLastId === msgId) {
        const next = [...conversations.value]
        next[idx] = {
          ...conv,
          lastMsgPreview: recalledPreview,
        }
        conversations.value = next
      }
    }
  }

  function handleWsFrame(frame) {
    if (!frame?.type) return
    const { type, convId, data } = frame

    if (type === 'CONNECTED') {
      connectedIdentityKey.value = data?.identityKey || ''
      return
    }

    if (type === 'MSG_NEW' && convId && data?.message) {
      appendMessageLocally(convId, data.message)
      const isViewing = activeConversationId.value === convId
      const idx = conversations.value.findIndex((c) => c.id === convId)
      if (idx >= 0) {
        const next = [...conversations.value]
        next[idx] = {
          ...next[idx],
          lastMsgId: data.message.id,
          lastMsgPreview: data.lastMsgPreview ?? data.message.content,
          lastMsgTime: data.lastMsgTime ?? data.message.createTime,
          unreadCount: isViewing ? 0 : (data.unreadCount ?? ((next[idx].unreadCount || 0) + (data.message.mine ? 0 : 1))),
          mentionUnreadCount: isViewing ? 0 : (data.mentionUnreadCount ?? next[idx].mentionUnreadCount ?? 0),
        }
        conversations.value = sortConversations(next)
      } else {
        void loadConversations()
      }
      if (isViewing && !data.message.mine) {
        void markConversationRead(convId, data.message.id)
        void loadSuggestions(convId, quoteDraftByConv.value[convId]?.id || null)
      }
      return
    }

    if (type === 'MSG_RECALLED' && convId && data?.msgId) {
      const recalledPreview = data.lastMsgPreview || `${data.recalledByName || '对方'} 撤回了一条消息`
      applyRecalledLocally(convId, data.msgId, recalledPreview, Boolean(data.isLastMsg))
      if (data.wasEssence) {
        void loadEssences(convId)
      }
      return
    }

    if (type === 'MSG_REACTION_UPDATED' && convId && data?.msgId) {
      const list = messagesByConv.value[convId] || []
      messagesByConv.value = {
        ...messagesByConv.value,
        [convId]: list.map((m) => (m.id === data.msgId ? { ...m, reactions: data.reactions || [] } : m)),
      }
      return
    }

    if (type === 'READ_RECEIPT' && convId && data?.lastReadMsgId) {
      const readerKey = data.readerIdentityKey
      if (readerKey && readerKey === connectedIdentityKey.value) {
        conversations.value = conversations.value.map((c) =>
          c.id === convId ? { ...c, unreadCount: 0, mentionUnreadCount: 0, lastReadMsgId: data.lastReadMsgId } : c,
        )
      } else {
        conversations.value = conversations.value.map((c) =>
          c.id === convId ? { ...c, peerLastReadMsgId: Math.max(c.peerLastReadMsgId || 0, data.lastReadMsgId) } : c,
        )
        const list = messagesByConv.value[convId] || []
        const isDirect = data.convType === 'DIRECT' || data.convType === 'GUEST_INQUIRY'
        const lowerBound = Math.max(Number(data.prevLastReadMsgId) || 0, Number(data.joinedAtMsgId) || 0)
        messagesByConv.value = {
          ...messagesByConv.value,
          [convId]: list.map((m) => {
            if (!m.mine || m.id > data.lastReadMsgId) return m
            if (isDirect) {
              return { ...m, readCount: 1 }
            }
            if (m.id <= lowerBound) return m
            const cap = Number(m.totalReaders) > 0 ? Number(m.totalReaders) : Number.MAX_SAFE_INTEGER
            return { ...m, readCount: Math.min(cap, (Number(m.readCount) || 0) + 1) }
          }),
        }
      }
      return
    }

    if (type === 'TYPING' && convId) {
      const active = Boolean(data?.active)
      const prevTimer = typingTimers.get(convId)
      if (prevTimer) globalThis.clearTimeout(prevTimer)
      if (active) {
        typingByConv.value = { ...typingByConv.value, [convId]: data?.senderName || '对方' }
        typingTimers.set(convId, globalThis.setTimeout(() => {
          const copy = { ...typingByConv.value }
          delete copy[convId]
          typingByConv.value = copy
          typingTimers.delete(convId)
        }, 3500))
      } else {
        const copy = { ...typingByConv.value }
        delete copy[convId]
        typingByConv.value = copy
      }
      return
    }

    if (type === 'PRESENCE_CHANGED' && data?.identityKey) {
      const online = Boolean(data.online)
      conversations.value = conversations.value.map((c) =>
        c.peerIdentityKey === data.identityKey ? { ...c, online } : c,
      )
      contacts.value = contacts.value.map((ct) =>
        `USER:${ct.userId}` === data.identityKey ? { ...ct, online } : ct,
      )
      return
    }

    if (type === 'CONV_UPDATED' && convId) {
      void loadConversations()
      if (activeConversationId.value === convId) {
        void loadEssences(convId)
        void loadMembers(convId)
      }
      return
    }

    if (type === 'FEEDBACK_NOTIFY') {
      feedbackUnreadCountRef.value += 1
      latestFeedbackNotify.value = { ...data, receivedAt: Date.now() }
    }
  }

  function sortConversations(list) {
    return [...list].sort((a, b) => {
      if (Boolean(a.pinned) !== Boolean(b.pinned)) return a.pinned ? -1 : 1
      const ta = a.lastMsgTime ? new Date(a.lastMsgTime).getTime() : 0
      const tb = b.lastMsgTime ? new Date(b.lastMsgTime).getTime() : 0
      if (ta !== tb) return tb - ta
      return (b.id || 0) - (a.id || 0)
    })
  }

  return {
    wsStatus,
    connectedIdentityKey,
    guestIdentity,
    conversations,
    contacts,
    activeConversationId,
    activeConversation,
    messagesByConv,
    activeMessages,
    essencesByConv,
    activeEssences,
    membersByConv,
    activeMembers,
    typingByConv,
    quoteDraftByConv,
    activeQuoteDraft,
    suggestionsByConv,
    activeSuggestions,
    suggestionsLoading,
    feedbackUnreadCount: feedbackUnreadCountState,
    latestFeedbackNotify,
    loadingConversations,
    loadingMessages,
    totalChatUnread,
    totalMentionUnread,
    totalUnreadBadge,
    ensureGuestSession,
    claimGuestIfNeeded,
    connect,
    disconnect,
    resetAll,
    loadConversations,
    loadContacts,
    refreshFeedbackUnread,
    selectConversation,
    loadOlderMessages,
    catchUpMessages,
    jumpToMessageWindow,
    loadEssences,
    loadMembers,
    openDirectConversation,
    openGuestInquiryConversation,
    sendMessage,
    recallMessage,
    toggleReaction,
    toggleEssence,
    updateAnnouncement,
    updateSettings,
    markConversationRead,
    forwardMessage,
    setQuoteDraft,
    loadSuggestions,
    sendTyping,
    handleWsFrame,
  }
})

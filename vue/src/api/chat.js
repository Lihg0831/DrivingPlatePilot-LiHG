import request from './request'
import { loadGuestIdentity } from '@/features/chat/guestChatIdentity'
import { useUserStore } from '@/stores/user'

function guestAwareConfig(extra = {}) {
  const userStore = useUserStore()
  if (userStore?.token) {
    return extra
  }
  const guest = loadGuestIdentity()
  const headers = { ...(extra.headers || {}) }
  if (guest?.guestToken) {
    headers['X-Guest-Token'] = guest.guestToken
  }
  return {
    ...extra,
    headers,
    skipUnauthorizedRedirect: true,
  }
}

export const chatCreateOrRenewGuest = () =>
  request.post('/chat/guest/session', {}, guestAwareConfig())

export const chatClaimGuest = (guestToken) =>
  request.post('/chat/guest/claim', { guestToken })

export const chatIssueWsTicket = () =>
  request.post('/chat/ws-ticket', {}, guestAwareConfig())

export const chatListContacts = () =>
  request.get('/chat/contacts')

export const chatListConversations = () =>
  request.get('/chat/conversations', guestAwareConfig())

export const chatOpenDirect = (targetUserId, config) =>
  config
    ? request.post('/chat/conversations/direct', { targetUserId }, config)
    : request.post('/chat/conversations/direct', { targetUserId })

export const chatOpenGuestInquiry = ({ schoolId, coachId = null, sendContextCard = true }) =>
  request.post('/chat/conversations/guest-inquiry', { schoolId, coachId, sendContextCard }, guestAwareConfig())

export const chatUpdateSettings = (convId, payload) =>
  request.patch(`/chat/conversations/${convId}/settings`, payload, guestAwareConfig())

export const chatUpdateAnnouncement = (convId, announcement) =>
  request.put(`/chat/conversations/${convId}/announcement`, { announcement })

export const chatListEssences = (convId) =>
  request.get(`/chat/conversations/${convId}/essences`)

export const chatListMembers = (convId) =>
  request.get(`/chat/conversations/${convId}/members`)

export const chatListMessages = (convId, params = {}) =>
  request.get(`/chat/conversations/${convId}/messages`, guestAwareConfig({ params }))

export const chatListMessagesAround = (convId, msgId, radius = 15) =>
  request.get(`/chat/conversations/${convId}/messages/around/${msgId}`, guestAwareConfig({ params: { radius } }))

export const chatSearchMessages = (convId, params = {}) =>
  request.get(`/chat/conversations/${convId}/messages/search`, guestAwareConfig({ params }))

export const chatSendMessage = (convId, payload, config = {}) =>
  request.post(`/chat/conversations/${convId}/messages`, payload, guestAwareConfig(config))

export const chatRecallMessage = (msgId) =>
  request.post(`/chat/messages/${msgId}/recall`, {}, guestAwareConfig())

export const chatToggleReaction = (msgId, emoji) =>
  request.post(`/chat/messages/${msgId}/reactions/toggle`, { emoji }, guestAwareConfig())

export const chatToggleEssence = (msgId, config = {}) =>
  request.post(`/chat/messages/${msgId}/essence/toggle`, {}, config)

export const chatMarkRead = (convId, lastReadMsgId = null) =>
  request.post(`/chat/conversations/${convId}/read`, lastReadMsgId ? { lastReadMsgId } : {}, guestAwareConfig())

export const chatGroupReadDetails = (msgId) =>
  request.get(`/chat/messages/${msgId}/read-details`)

export const chatForwardMessage = (msgId, targetConversationIds) =>
  request.post(`/chat/messages/${msgId}/forward`, { targetConversationIds })

export const chatGetSuggestions = (convId, replyToMsgId = null) =>
  request.post(`/chat/conversations/${convId}/suggestions`, replyToMsgId ? { replyToMsgId } : {}, guestAwareConfig({ silentError: true }))

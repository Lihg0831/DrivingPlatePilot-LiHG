import { describe, it, expect, beforeEach, vi } from 'vitest'
import { setActivePinia, createPinia } from 'pinia'
import {
  ALL_STICKERS,
  DRIVING_STICKERS,
  DAILY_STICKERS,
  EMOJI_GROUPS,
  REACTION_EMOJIS,
  findSticker,
} from './stickerCatalog'
import {
  loadGuestIdentity,
  saveGuestIdentity,
  clearGuestIdentity,
} from './guestChatIdentity'
import { createChatSocket } from './useChatSocket'
import { useChatStore } from '@/stores/chat'

vi.mock('@/api/chat', () => ({
  chatCreateOrRenewGuest: vi.fn(),
  chatClaimGuest: vi.fn(),
  chatIssueWsTicket: vi.fn(),
  chatListContacts: vi.fn().mockResolvedValue([]),
  chatListConversations: vi.fn().mockResolvedValue([]),
  chatOpenDirect: vi.fn(),
  chatOpenGuestInquiry: vi.fn(),
  chatUpdateSettings: vi.fn(),
  chatUpdateAnnouncement: vi.fn(),
  chatListEssences: vi.fn().mockResolvedValue([]),
  chatListMembers: vi.fn().mockResolvedValue([]),
  chatListMessages: vi.fn().mockResolvedValue([]),
  chatListMessagesAround: vi.fn().mockResolvedValue([]),
  chatSearchMessages: vi.fn().mockResolvedValue([]),
  chatSendMessage: vi.fn(),
  chatRecallMessage: vi.fn(),
  chatToggleReaction: vi.fn(),
  chatToggleEssence: vi.fn(),
  chatMarkRead: vi.fn(),
  chatGroupReadDetails: vi.fn(),
  chatForwardMessage: vi.fn(),
  chatGetSuggestions: vi.fn().mockResolvedValue({ perspective: 'ASKER', source: 'COLD_START', suggestions: [] }),
}))

vi.mock('@/api/feedback', () => ({
  feedbackUnreadCount: vi.fn().mockResolvedValue({ unreadCount: 2 }),
}))

describe('chat frontend core (Task 9)', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    localStorage.clear()
    vi.clearAllMocks()
  })

  it('exposes 24 valid stickers matching backend catalog, 6 reaction emojis, and grouped native emojis', () => {
    expect(DRIVING_STICKERS).toHaveLength(12)
    expect(DAILY_STICKERS).toHaveLength(12)
    expect(ALL_STICKERS).toHaveLength(24)
    expect(REACTION_EMOJIS).toEqual(['👍', '👌', '❤️', '🙏', '🎉', '❓'])
    expect(findSticker('driving_pack', 'pass_first_try')?.label).toBe('一把过')
    expect(findSticker('driving_pack', 'pass_first_try')?.svg).toContain('<svg')
    expect(EMOJI_GROUPS.reduce((sum, g) => sum + g.items.length, 0)).toBeGreaterThanOrEqual(100)
  })

  it('persists and clears guest chat identity cleanly in localStorage', () => {
    expect(loadGuestIdentity()).toBeNull()
    saveGuestIdentity({
      guestToken: 'tok-abc',
      guestSessionId: 12,
      displayName: '访客#1234',
      expireTime: '2026-12-31T00:00:00',
    })
    const loaded = loadGuestIdentity()
    expect(loaded?.guestToken).toBe('tok-abc')
    expect(loaded?.displayName).toBe('访客#1234')
    clearGuestIdentity()
    expect(loadGuestIdentity()).toBeNull()
  })

  it('connects WebSocket using one-time ticket and dispatches frames to store', async () => {
    const sockets = []
    class FakeWebSocket {
      constructor(url) {
        this.url = url
        this.readyState = 1
        this.sent = []
        sockets.push(this)
      }
      send(payload) {
        this.sent.push(payload)
      }
      close() {
        this.readyState = 3
      }
    }

    const received = []
    const client = createChatSocket({
      fetchTicket: async () => ({ ticket: 'one-time-xyz', wsPath: '/api/ws/chat' }),
      onFrame: (frame) => received.push(frame),
      WebSocketImpl: FakeWebSocket,
    })

    await client.connect()
    expect(sockets).toHaveLength(1)
    expect(sockets[0].url).toContain('/api/ws/chat?ticket=one-time-xyz')
    expect(sockets[0].url).not.toContain('Bearer')

    sockets[0].onmessage({ data: JSON.stringify({ type: 'CONNECTED', data: { identityKey: 'USER:10' } }) })
    expect(received).toHaveLength(1)
    expect(received[0].type).toBe('CONNECTED')
    client.disconnect()
  })

  it('updates Pinia store unread, mention, recall, reaction, and feedback counts on WS frames', () => {
    const store = useChatStore()
    store.conversations = [
      {
        id: 100,
        convType: 'COACH_STUDENT_GROUP',
        status: 'ACTIVE',
        title: '张教练 · 练车群',
        unreadCount: 0,
        mentionUnreadCount: 0,
        pinned: false,
        lastMsgId: 1,
        lastMsgPreview: 'old',
      },
    ]
    store.activeConversationId = 200 // not currently viewing conv 100

    store.handleWsFrame({
      type: 'MSG_NEW',
      convId: 100,
      data: {
        message: {
          id: 2,
          conversationId: 100,
          content: '@所有人 明早8点练车',
          mine: false,
          recalled: false,
          reactions: [],
        },
        lastMsgPreview: '@所有人 明早8点练车',
        lastMsgTime: '2026-12-25 22:00:00',
        unreadCount: 1,
        mentionUnreadCount: 1,
      },
    })

    expect(store.conversations[0].unreadCount).toBe(1)
    expect(store.conversations[0].mentionUnreadCount).toBe(1)
    expect(store.totalChatUnread).toBe(1)

    store.handleWsFrame({
      type: 'MSG_RECALLED',
      convId: 100,
      data: { msgId: 2, recalledByName: '张教练' },
    })
    expect(store.messagesByConv[100][0].recalled).toBe(true)

    store.handleWsFrame({
      type: 'FEEDBACK_NOTIFY',
      data: { feedbackId: 9, title: '题库纠错', status: 'REPLIED' },
    })
    expect(store.feedbackUnreadCount).toBe(1)
    expect(store.totalUnreadBadge).toBe(2)
  })
})

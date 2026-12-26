import { createPinia, setActivePinia } from 'pinia'
import { flushPromises, mount } from '@vue/test-utils'
import { nextTick, reactive } from 'vue'
import { beforeEach, describe, expect, it, vi } from 'vitest'
import ChatForwardDialog from './ChatForwardDialog.vue'
import ChatMessageStream from './ChatMessageStream.vue'
import PlatformFeedbackView from './PlatformFeedbackView.vue'
import { useChatStore } from '@/stores/chat'

const { chatApi, feedbackApi, userState } = vi.hoisted(() => ({
  chatApi: {
    chatCreateOrRenewGuest: vi.fn(),
    chatClaimGuest: vi.fn(),
    chatIssueWsTicket: vi.fn(),
    chatListContacts: vi.fn(),
    chatListConversations: vi.fn(),
    chatOpenDirect: vi.fn(),
    chatOpenGuestInquiry: vi.fn(),
    chatListMessages: vi.fn(),
    chatListMessagesAround: vi.fn(),
    chatSendMessage: vi.fn(),
    chatRecallMessage: vi.fn(),
    chatToggleReaction: vi.fn(),
    chatMarkRead: vi.fn(),
    chatGroupReadDetails: vi.fn(),
    chatForwardMessage: vi.fn(),
    chatSearchMessages: vi.fn(),
    chatUpdateSettings: vi.fn(),
    chatUpdateAnnouncement: vi.fn(),
    chatToggleEssence: vi.fn(),
    chatListEssences: vi.fn(),
    chatListMembers: vi.fn(),
    chatGetSuggestions: vi.fn(),
  },
  feedbackApi: {
    feedbackUnreadCount: vi.fn().mockResolvedValue({ unreadCount: 0 }),
    feedbackListMine: vi.fn().mockResolvedValue({
      records: [{ id: 88, title: '移动端查看测试', category: 'EXPERIENCE', categoryLabel: '体验建议', status: 'REPLIED', urgency: 'NORMAL', contentPreview: '详情内容' }],
      total: 1,
    }),
    feedbackAdminInbox: vi.fn().mockResolvedValue({ records: [], total: 0 }),
    feedbackDetail: vi.fn().mockResolvedValue({
      id: 88,
      title: '移动端查看测试',
      categoryLabel: '体验建议',
      status: 'REPLIED',
      content: '完整反馈正文',
      submitterName: '林同学',
      submitterRole: 'STUDENT',
      contextSnapshot: {},
      replies: [],
    }),
    feedbackCreate: vi.fn(),
    feedbackReply: vi.fn(),
    feedbackResolve: vi.fn(),
  },
  userState: {
    token: 'tok-1',
    user: { id: 10, nickname: '林同学', roleCode: 'STUDENT' },
  },
}))

vi.mock('@/api/chat', () => chatApi)
vi.mock('@/api/feedback', () => feedbackApi)
vi.mock('@/stores/user', () => ({ useUserStore: () => reactive(userState) }))

describe('Code Review Regression Fixes (Frontend)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    setActivePinia(createPinia())
  })

  it('C5: ChatForwardDialog hides STUDENT direct chats when forwarding CARD_SCHOOL_INQUIRY', () => {
    const wrapper = mount(ChatForwardDialog, {
      props: {
        open: true,
        message: { id: 1, msgType: 'CARD_SCHOOL_INQUIRY', content: '[招生咨询] 安心驾校' },
        conversations: [
          { id: 10, title: '安心 · 教练协同群', convType: 'SCHOOL_COACH_GROUP', status: 'ACTIVE', membershipStatus: 'ACTIVE' },
          { id: 11, title: '王教练', convType: 'DIRECT', peerRole: 'COACH', status: 'ACTIVE', membershipStatus: 'ACTIVE' },
          { id: 12, title: '在校学员甲', convType: 'DIRECT', peerRole: 'STUDENT', status: 'ACTIVE', membershipStatus: 'ACTIVE' },
        ],
      },
    })

    expect(wrapper.text()).toContain('安心 · 教练协同群')
    expect(wrapper.text()).toContain('王教练')
    expect(wrapper.text()).not.toContain('在校学员甲')
  })

  it('I4: group READ_RECEIPT does not double-increment readCount on duplicate receipts or pre-join messages', () => {
    const store = useChatStore()
    store.connectedIdentityKey = 'USER:20'
    store.conversations = [
      { id: 500, convType: 'COACH_STUDENT_GROUP', status: 'ACTIVE', membershipStatus: 'ACTIVE' },
    ]
    store.messagesByConv = {
      500: [
        { id: 10, mine: true, readCount: 0, totalReaders: 2 },
        { id: 20, mine: true, readCount: 0, totalReaders: 2 },
      ],
    }

    // Late joiner (joinedAtMsgId=15) reads up to 20 -> only msg 20 increments
    store.handleWsFrame({
      type: 'READ_RECEIPT',
      convId: 500,
      data: {
        readerIdentityKey: 'USER:99',
        prevLastReadMsgId: 15,
        lastReadMsgId: 20,
        joinedAtMsgId: 15,
        convType: 'COACH_STUDENT_GROUP',
      },
    })
    expect(store.messagesByConv[500][0].readCount).toBe(0)
    expect(store.messagesByConv[500][1].readCount).toBe(1)

    // Duplicate receipt from same reader (prev=20, last=20) -> zero extra increment!
    store.handleWsFrame({
      type: 'READ_RECEIPT',
      convId: 500,
      data: {
        readerIdentityKey: 'USER:99',
        prevLastReadMsgId: 20,
        lastReadMsgId: 20,
        joinedAtMsgId: 15,
        convType: 'COACH_STUDENT_GROUP',
      },
    })
    expect(store.messagesByConv[500][1].readCount).toBe(1)
  })

  it('I5: ChatMessageStream scrolls & highlights target message after async jump-around loads it', async () => {
    const scrollSpy = vi.fn()
    const origScroll = Element.prototype.scrollIntoView
    Element.prototype.scrollIntoView = scrollSpy
    try {
      const wrapper = mount(ChatMessageStream, {
        attachTo: document.body,
        props: {
          conversation: { id: 1, convType: 'DIRECT', status: 'ACTIVE', membershipStatus: 'ACTIVE' },
          messages: [{ id: 50, msgType: 'TEXT', content: '最新消息', mine: false, senderName: '教练' }],
        },
      })

      // Trigger jump to out-of-window message #5
      await wrapper.vm.jumpToMessage(5)
      expect(wrapper.emitted('jump-around')).toEqual([[5]])
      expect(scrollSpy).not.toHaveBeenCalled()

      // Simulate parent async load completing later
      await wrapper.setProps({
        messages: [
          { id: 5, msgType: 'TEXT', content: '远古被引用消息', mine: false, senderName: '教练' },
          { id: 50, msgType: 'TEXT', content: '最新消息', mine: false, senderName: '教练' },
        ],
      })
      await nextTick()
      await nextTick()

      const el = document.getElementById('chat-msg-5')
      expect(el).not.toBeNull()
      expect(el.className).toContain('ring-2')
      expect(scrollSpy).toHaveBeenCalledTimes(1)
      wrapper.unmount()
    } finally {
      Element.prototype.scrollIntoView = origScroll
    }
  })

  it('I10: useChatStore.connect deduplicates concurrent calls while connecting', async () => {
    let resolveTicket
    chatApi.chatIssueWsTicket.mockImplementation(
      () => new Promise((res) => { resolveTicket = res }),
    )
    const fakeWs = { close: vi.fn(), send: vi.fn(), readyState: 0 }
    const OrigWs = globalThis.WebSocket
    globalThis.WebSocket = vi.fn(() => fakeWs)
    try {
      const store = useChatStore()
      const p1 = store.connect()
      const p2 = store.connect()
      resolveTicket({ ticket: 't-1', wsPath: '/api/ws/chat' })
      await Promise.all([p1, p2])
      expect(chatApi.chatIssueWsTicket).toHaveBeenCalledTimes(1)
    } finally {
      globalThis.WebSocket = OrigWs
    }
  })

  it('UX-1: ChatMessageStream does not double-render @所有人 when content already starts with @所有人', () => {
    const wrapper = mount(ChatMessageStream, {
      props: {
        conversation: { id: 1, convType: 'COACH_STUDENT_GROUP', status: 'ACTIVE', membershipStatus: 'ACTIVE' },
        messages: [
          { id: 11, msgType: 'TEXT', content: '@所有人 明天 8 点练车', mentionAll: true, mine: true, senderName: '王教练' },
        ],
      },
    })
    const matches = wrapper.text().match(/@所有人/g) || []
    expect(matches).toHaveLength(1)
  })

  it('UX-2: PlatformFeedbackView supports mobile detail view toggle with back button', async () => {
    const wrapper = mount(PlatformFeedbackView)
    await flushPromises()

    await wrapper.get('[data-testid="feedback-card-88"]').trigger('click')
    await flushPromises()
    await nextTick()

    const backBtn = wrapper.find('[data-testid="feedback-mobile-back"]')
    expect(backBtn.exists()).toBe(true)
    expect(wrapper.text()).toContain('完整反馈正文')
  })
})

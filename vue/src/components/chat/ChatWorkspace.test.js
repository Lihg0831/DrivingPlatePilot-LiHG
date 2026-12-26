import { describe, it, expect, beforeEach, vi } from 'vitest'
import { mount, flushPromises } from '@vue/test-utils'
import { setActivePinia, createPinia } from 'pinia'
import ChatWorkspace from './ChatWorkspace.vue'
import PlatformFeedbackView from './PlatformFeedbackView.vue'
import { useChatStore } from '@/stores/chat'

const routerPush = vi.fn()
const userMock = {
  token: 'jwt-token',
  user: { id: 30, nickname: '张教练', roleCode: 'COACH', schoolId: 1 },
}

vi.mock('vue-router', () => ({
  useRouter: () => ({ push: routerPush }),
  useRoute: () => ({ query: {} }),
}))

vi.mock('@/stores/user', () => ({
  useUserStore: () => userMock,
}))

vi.mock('@/api/chat', () => ({
  chatCreateOrRenewGuest: vi.fn(),
  chatClaimGuest: vi.fn(),
  chatIssueWsTicket: vi.fn().mockResolvedValue({ ticket: 't1', wsPath: '/api/ws/chat' }),
  chatListContacts: vi.fn().mockResolvedValue([]),
  chatListConversations: vi.fn().mockResolvedValue([]),
  chatOpenDirect: vi.fn(),
  chatOpenGuestInquiry: vi.fn(),
  chatUpdateSettings: vi.fn(),
  chatUpdateAnnouncement: vi.fn().mockResolvedValue(null),
  chatListEssences: vi.fn().mockResolvedValue([]),
  chatListMembers: vi.fn().mockResolvedValue([
    { userId: 30, displayName: '张教练', roleCode: 'COACH', memberRole: 'OWNER', online: true },
    { userId: 10, displayName: '学员甲', roleCode: 'STUDENT', memberRole: 'MEMBER', online: true },
  ]),
  chatListMessages: vi.fn().mockResolvedValue([]),
  chatListMessagesAround: vi.fn().mockResolvedValue([]),
  chatSearchMessages: vi.fn().mockResolvedValue([]),
  chatSendMessage: vi.fn().mockResolvedValue({
    id: 50,
    conversationId: 500,
    senderRole: 'COACH',
    senderName: '张教练',
    mine: true,
    msgType: 'TEXT',
    content: '好的收到',
    reactions: [],
    readCount: 0,
    totalReaders: 1,
    createTime: '2026-12-25 22:00:00',
  }),
  chatRecallMessage: vi.fn().mockResolvedValue(null),
  chatToggleReaction: vi.fn().mockResolvedValue([]),
  chatToggleEssence: vi.fn().mockResolvedValue({
    messageId: 11,
    conversationId: 500,
    pinnedEssence: true,
    totalPinnedCount: 1,
  }),
  chatMarkRead: vi.fn().mockResolvedValue(null),
  chatGroupReadDetails: vi.fn().mockResolvedValue({
    messageId: 11,
    readCount: 1,
    unreadCount: 0,
    readMembers: [{ userId: 10, displayName: '学员甲', roleCode: 'STUDENT' }],
    unreadMembers: [],
  }),
  chatForwardMessage: vi.fn().mockResolvedValue([]),
  chatGetSuggestions: vi.fn().mockResolvedValue({
    perspective: 'RESPONDER',
    source: 'RULE',
    suggestions: ['周六上午还有空档可约', '倒库先看右后视镜点位', '已收到，我帮你核对排班'],
  }),
}))

vi.mock('@/api/feedback', () => ({
  feedbackCategories: vi.fn().mockResolvedValue([
    { code: 'QUESTION_AI', label: '题库/AI答疑纠错' },
    { code: 'PRODUCT_SUGGESTION', label: '体验建议' },
  ]),
  feedbackUnreadCount: vi.fn().mockResolvedValue({ unreadCount: 1 }),
  feedbackSubmit: vi.fn().mockResolvedValue({ id: 700, title: '新反馈', status: 'SUBMITTED' }),
  feedbackListMine: vi.fn().mockResolvedValue({
    records: [
      {
        id: 700,
        title: '科目一解析纠错',
        categoryLabel: '题库/AI答疑纠错',
        urgency: 'NORMAL',
        status: 'REPLIED',
        unread: true,
        contentPreview: '第 88 题解析需更新',
        latestReplyPreview: '已修正该题解析',
        createTime: '2026-12-25 20:00:00',
      },
    ],
    total: 1,
  }),
  feedbackListAdmin: vi.fn().mockResolvedValue({
    records: [
      {
        id: 700,
        submitterName: '学员甲',
        submitterRole: 'STUDENT',
        title: '科目一解析纠错',
        categoryLabel: '题库/AI答疑纠错',
        urgency: 'URGENT',
        status: 'SUBMITTED',
        unread: true,
        contentPreview: '第 88 题解析需更新',
        contextSnapshot: { schoolName: '蓝天驾校', roleLabel: '学员' },
        createTime: '2026-12-25 20:00:00',
      },
    ],
    total: 1,
  }),
  feedbackDetail: vi.fn().mockResolvedValue({
    id: 700,
    submitterName: '学员甲',
    submitterRole: 'STUDENT',
    title: '科目一解析纠错',
    categoryLabel: '题库/AI答疑纠错',
    urgency: 'URGENT',
    status: 'SUBMITTED',
    content: '第 88 题解析需更新',
    contextSnapshot: { schoolName: '蓝天驾校', roleLabel: '学员' },
    replies: [],
    createTime: '2026-12-25 20:00:00',
  }),
  feedbackAddReply: vi.fn().mockResolvedValue({
    id: 700,
    status: 'REPLIED',
    replies: [{ id: 1, senderName: '平台管理员', senderRole: 'ADMIN', content: '已修正' }],
  }),
  feedbackResolve: vi.fn().mockResolvedValue({ id: 700, status: 'RESOLVED', replies: [] }),
}))

describe('ChatWorkspace & PlatformFeedbackView (Task 10)', () => {
  beforeEach(() => {
    setActivePinia(createPinia())
    vi.clearAllMocks()
    userMock.user = { id: 30, nickname: '张教练', roleCode: 'COACH', schoolId: 1 }
  })

  it('renders pinned group essence banner, lets coach toggle own message essence, supports quote preview and suggestion pill fill', async () => {
    const store = useChatStore()
    store.conversations = [
      {
        id: 500,
        convType: 'COACH_STUDENT_GROUP',
        status: 'ACTIVE',
        title: '张教练 · 练车群',
        memberRole: 'OWNER',
        membershipStatus: 'ACTIVE',
        memberCount: 2,
        unreadCount: 0,
        mentionUnreadCount: 0,
        pinned: false,
        announcement: '本周六科二模拟请提前约车',
      },
    ]
    store.activeConversationId = 500
    store.messagesByConv = {
      500: [
        {
          id: 11,
          conversationId: 500,
          senderUserId: 30,
          senderRole: 'COACH',
          senderName: '张教练',
          mine: true,
          msgType: 'TEXT',
          content: '倒车入库右打死点位总结：看左后视镜下沿压线。',
          pinnedEssence: false,
          recalled: false,
          reactions: [{ emoji: '👌', count: 2, reactedByMe: false }],
          readCount: 1,
          totalReaders: 1,
          createTime: '2026-12-25 21:00:00',
        },
      ],
    }
    store.essencesByConv = {
      500: [
        {
          id: 11,
          senderName: '张教练',
          content: '倒车入库右打死点位总结：看左后视镜下沿压线。',
          pinnedEssence: true,
        },
      ],
    }
    store.suggestionsByConv = {
      500: {
        perspective: 'RESPONDER',
        source: 'RULE',
        suggestions: ['周六上午还有空档可约', '倒库先看右后视镜点位'],
      },
    }

    const wrapper = mount(ChatWorkspace, {
      attachTo: document.body,
      props: { mode: 'WORKSPACE', autoBootstrap: false },
    })
    await flushPromises()

    // Pinned announcement & pinned essence bar visible
    expect(wrapper.text()).toContain('本周六科二模拟请提前约车')
    expect(wrapper.find('[data-testid="chat-essence-bar"]').text()).toContain('倒车入库右打死点位总结')

    // Action buttons are hidden by default until right-clicking the message bubble
    expect(document.body.querySelector('[data-testid="msg-quote-11"]')).toBeNull()
    expect(document.body.querySelector('[data-testid="msg-essence-11"]')).toBeNull()

    // Right-click message bubble -> open context menu and click Quote
    await wrapper.get('[data-testid="chat-msg-bubble-11"]').trigger('contextmenu', { clientX: 240, clientY: 180 })
    const quoteItem = document.body.querySelector('[data-testid="msg-quote-11"]')
    expect(quoteItem).not.toBeNull()
    quoteItem.click()
    await flushPromises()
    expect(wrapper.find('[data-testid="composer-quote-bar"]').text()).toContain('张教练')

    // Right-click again -> click toggle essence on own message
    await wrapper.get('[data-testid="chat-msg-bubble-11"]').trigger('contextmenu', { clientX: 240, clientY: 180 })
    const essenceItem = document.body.querySelector('[data-testid="msg-essence-11"]')
    expect(essenceItem).not.toBeNull()
    essenceItem.click()
    await flushPromises()
    const { chatToggleEssence } = await import('@/api/chat')
    expect(chatToggleEssence).toHaveBeenCalledWith(11)

    // Clicking contextual suggestion pill fills textarea
    const pill = wrapper.find('[data-testid="suggestion-pill-0"]')
    await pill.trigger('click')
    expect(wrapper.find('[data-testid="chat-composer-input"]').element.value).toBe('周六上午还有空档可约')
    wrapper.unmount()
  })

  it('renders WeChat-style service notification cards for student and inbox reply flow for admin', async () => {
    // Student mode
    userMock.user = { id: 10, nickname: '学员甲', roleCode: 'STUDENT', schoolId: 1 }
    const stuWrapper = mount(PlatformFeedbackView)
    await flushPromises()
    expect(stuWrapper.text()).toContain('平台服务通知')
    expect(stuWrapper.text()).toContain('科目一解析纠错')
    expect(stuWrapper.text()).toContain('已修正该题解析')

    // Admin inbox mode
    userMock.user = { id: 1, nickname: '平台管理员', roleCode: 'ADMIN', schoolId: null }
    const adminWrapper = mount(PlatformFeedbackView)
    await flushPromises()
    expect(adminWrapper.text()).toContain('平台反馈收件箱')
    expect(adminWrapper.text()).toContain('蓝天驾校')
  })
})

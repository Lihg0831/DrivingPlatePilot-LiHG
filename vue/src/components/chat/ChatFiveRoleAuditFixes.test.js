import { createPinia, setActivePinia } from 'pinia'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { nextTick, reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import ChatComposer from './ChatComposer.vue'
import ChatConversationList from './ChatConversationList.vue'
import ChatMessageStream from './ChatMessageStream.vue'
import ChatRightDrawer from './ChatRightDrawer.vue'
import ChatWorkspace from './ChatWorkspace.vue'
import GuestInquiryWidget from './GuestInquiryWidget.vue'
import AlertCenterDrawer from '@/components/workspace/AlertCenterDrawer.vue'
import { resetAlertCenterState } from '@/features/alerts/useAlertCenter'
import { saveGuestIdentity } from '@/features/chat/guestChatIdentity'
import { useChatStore } from '@/stores/chat'

const { chatApi, alertApi, userState, routerPush } = vi.hoisted(() => ({
  chatApi: {
    chatCreateOrRenewGuest: vi.fn(),
    chatClaimGuest: vi.fn(),
    chatIssueWsTicket: vi.fn().mockRejectedValue(new Error('offline')),
    chatListContacts: vi.fn().mockResolvedValue([]),
    chatListConversations: vi.fn().mockResolvedValue([]),
    chatOpenDirect: vi.fn(),
    chatOpenGuestInquiry: vi.fn(),
    chatListMessages: vi.fn().mockResolvedValue([]),
    chatListMessagesAround: vi.fn().mockResolvedValue([]),
    chatSendMessage: vi.fn(),
    chatRecallMessage: vi.fn().mockResolvedValue(null),
    chatToggleReaction: vi.fn().mockResolvedValue([]),
    chatMarkRead: vi.fn().mockResolvedValue(null),
    chatGroupReadDetails: vi.fn(),
    chatForwardMessage: vi.fn().mockResolvedValue([]),
    chatSearchMessages: vi.fn().mockResolvedValue([]),
    chatUpdateSettings: vi.fn(),
    chatUpdateAnnouncement: vi.fn().mockResolvedValue(null),
    chatToggleEssence: vi.fn(),
    chatListEssences: vi.fn().mockResolvedValue([]),
    chatListMembers: vi.fn().mockResolvedValue([]),
    chatGetSuggestions: vi.fn().mockResolvedValue({
      perspective: 'GROUP',
      source: 'RULE',
      suggestions: ['建议1', '建议2', '建议3'],
    }),
  },
  alertApi: {
    alertsPage: vi.fn(),
    alertsUnreadCount: vi.fn(),
    alertMarkRead: vi.fn(),
    alertMarkAllRead: vi.fn(),
    alertSendRemind: vi.fn(),
    alertGetPreferences: vi.fn(),
    alertUpdatePreferences: vi.fn(),
    streamAlerts: vi.fn(() => new Promise(() => {})),
  },
  userState: {
    token: 'jwt-1',
    user: { id: 30, nickname: '李志强', roleCode: 'COACH', schoolId: 1 },
  },
  routerPush: vi.fn(),
}))

vi.mock('@/api/chat', () => chatApi)
vi.mock('@/api/alerts', () => alertApi)
vi.mock('@/api/feedback', () => ({
  feedbackUnreadCount: vi.fn().mockResolvedValue({ unreadCount: 0 }),
  feedbackListMine: vi.fn().mockResolvedValue({ records: [], total: 0 }),
  feedbackListAdmin: vi.fn().mockResolvedValue({ records: [], total: 0 }),
}))
vi.mock('@/stores/user', () => ({ useUserStore: () => reactive(userState) }))
vi.mock('vue-router', () => ({
  useRouter: () => ({ push: routerPush }),
  useRoute: () => ({ query: {} }),
}))

enableAutoUnmount(afterEach)

describe('Five-Role IM Audit Fixes (P0 / P1 / P2)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    localStorage.clear()
    resetAlertCenterState()
    setActivePinia(createPinia())
    userState.token = 'jwt-1'
    userState.user = { id: 30, nickname: '李志强', roleCode: 'COACH', schoolId: 1 }
  })

  afterEach(() => {
    resetAlertCenterState()
    vi.useRealTimers()
  })

  it('P1-2: MSG_RECALLED frame immediately updates left sidebar conversation preview when latest message is recalled', () => {
    const store = useChatStore()
    store.conversations = [
      { id: 5, title: '南湖驾校 · 教练协同群', lastMsgId: 90, lastMsgPreview: '多标签实时同步测试' },
    ]
    store.messagesByConv = {
      5: [
        { id: 90, conversationId: 5, senderName: '南湖驾校', content: '多标签实时同步测试', recalled: false },
      ],
    }

    store.handleWsFrame({
      type: 'MSG_RECALLED',
      convId: 5,
      data: {
        msgId: 90,
        recalledByName: '南湖驾校',
        isLastMsg: true,
        lastMsgPreview: '南湖驾校 撤回了一条消息',
      },
    })

    expect(store.messagesByConv[5][0].recalled).toBe(true)
    expect(store.conversations[0].lastMsgPreview).toBe('南湖驾校 撤回了一条消息')
  })

  it('P1-4 & P1-6 & P2-16: ChatWorkspace supports mute toggle, deduplicates school subtitle, and handles unauthorized initialConvId gracefully', async () => {
    const store = useChatStore()
    store.conversations = [
      {
        id: 7,
        convType: 'DIRECT',
        status: 'ACTIVE',
        membershipStatus: 'ACTIVE',
        title: '南湖驾校',
        schoolName: '南湖驾校',
        peerRole: 'SCHOOL',
        muted: false,
        pinned: false,
      },
    ]
    store.activeConversationId = 7
    chatApi.chatUpdateSettings.mockResolvedValue({ ...store.conversations[0], muted: true })

    const wrapper = mount(ChatWorkspace, {
      attachTo: document.body,
      props: { mode: 'WORKSPACE', autoBootstrap: false },
    })
    await flushPromises()

    // Subtitle must not duplicate "南湖驾校" under title "南湖驾校"
    const header = wrapper.get('header')
    expect(header.text()).toContain('所属驾校')
    expect((header.text().match(/南湖驾校/g) || []).length).toBe(1)

    // Mute toggle calls updateSettings({ muted: true })
    await wrapper.get('[data-testid="chat-mute-btn"]').trigger('click')
    await flushPromises()
    expect(chatApi.chatUpdateSettings).toHaveBeenCalledWith(7, { muted: true })

    // Open search right drawer, then switch initialConvId to unauthorized convId -> drawer closes and 403 caught cleanly
    const searchBtn = wrapper.findAll('button').find((b) => b.text().includes('搜索'))
    await searchBtn.trigger('click')
    await nextTick()
    expect(wrapper.find('[data-testid="chat-right-drawer"]').exists()).toBe(true)

    const err403 = Object.assign(new Error('您不是该会话的成员'), { code: 403 })
    chatApi.chatListMessages.mockRejectedValueOnce(err403)
    await wrapper.setProps({ initialConvId: 999 })
    await flushPromises()
    expect(wrapper.find('[data-testid="chat-right-drawer"]').exists()).toBe(false)
    expect(store.activeConversationId).toBeNull()
  })

  it('P1-3 & P2-11 & P2-13 & P2-15: ChatComposer excludes self from @mentions, closes popovers on Escape/outside click, and labels coach group suggestions properly', async () => {
    const wrapper = mount(ChatComposer, {
      attachTo: document.body,
      props: {
        isGroup: true,
        isGroupOwner: true,
        currentUserId: 30,
        userRole: 'COACH',
        members: [
          { userId: 30, displayName: '李志强', memberRole: 'OWNER' },
          { userId: 521, displayName: '金萱', memberRole: 'MEMBER' },
        ],
        suggestions: {
          perspective: 'GROUP',
          source: 'RULE',
          suggestions: ['大家本周抓紧预约科二练车', '模拟考稳过92分即可约考'],
        },
      },
    })

    // Coach group owner gets 快捷回复 label & visible refresh button
    expect(wrapper.get('[data-testid="chat-suggestions-bar"]').text()).toContain('✨ 快捷回复：')
    expect(wrapper.get('[data-testid="suggestions-refresh-btn"]').exists()).toBe(true)

    // Open @mention picker -> excludes self (李志强), shows 金萱 and @所有人
    await wrapper.get('[data-testid="composer-mention-btn"]').trigger('click')
    await nextTick()
    const mentionPopover = wrapper.get('[data-testid="composer-mention-popover"]')
    expect(mentionPopover.text()).toContain('@所有人')
    expect(mentionPopover.text()).toContain('@金萱')
    expect(mentionPopover.text()).not.toContain('@李志强')

    // Escape closes popover
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }))
    await nextTick()
    expect(wrapper.find('[data-testid="composer-mention-popover"]').exists()).toBe(false)

    // Open emoji picker (teleported to body so overflow:hidden parents never clip it) -> outside pointerdown closes it
    await wrapper.get('[data-testid="composer-emoji-btn"]').trigger('click')
    await nextTick()
    expect(document.body.querySelector('[role="dialog"]')).not.toBeNull()
    document.body.dispatchEvent(new MouseEvent('pointerdown', { bubbles: true }))
    await nextTick()
    expect(document.body.querySelector('[role="dialog"]')).toBeNull()
  })

  it('P1-9 & P2-10: ChatMessageStream offers hover ⋯ button, accurate Guest tooltip without 置顶, and one-click quote on CARD_WRONG_QUESTION', async () => {
    const wrapper = mount(ChatMessageStream, {
      attachTo: document.body,
      props: {
        conversation: { id: 9, convType: 'DIRECT', status: 'ACTIVE', membershipStatus: 'ACTIVE' },
        userRole: 'GUEST',
        isGuest: true,
        messages: [
          {
            id: 201,
            conversationId: 9,
            senderRole: 'STUDENT',
            senderName: '金萱',
            mine: false,
            msgType: 'CARD_WRONG_QUESTION',
            content: '[错题求助] 记分规则',
            payload: { subjectLabel: '科目一', typeLabel: '单选', chapter: '记分', title: '高速倒车扣几分？' },
            recalled: false,
            reactions: [],
            createTime: '2026-12-26 11:00:00',
          },
        ],
      },
    })

    // Tooltip must NOT mention 置顶 for non-group-owner / guest
    const bubble = wrapper.get('[data-testid="chat-msg-bubble-201"]')
    expect(bubble.attributes('title')).not.toContain('置顶')

    // One-click quote button inside wrong question card emits quote
    await wrapper.get('[data-testid="card-wrong-question-quote-btn"]').trigger('click')
    expect(wrapper.emitted('quote')?.[0]?.[0]?.id).toBe(201)

    // Subtle ⋯ button opens the WeChat context menu on click
    await wrapper.get('[data-testid="chat-msg-more-btn-201"]').trigger('click')
    await nextTick()
    expect(document.body.querySelector('[data-testid="chat-msg-context-menu"]')).not.toBeNull()
  })

  it('P2-16: ChatConversationList filters feedback card by tab, hides tabs in contacts mode, and tags archived/muted chats', async () => {
    const wrapper = mount(ChatConversationList, {
      props: {
        showFeedbackEntry: true,
        feedbackUnreadCount: 0,
        conversations: [
          { id: 1, title: '南湖驾校', convType: 'DIRECT', status: 'ACTIVE', membershipStatus: 'ACTIVE', muted: true },
          { id: 2, title: '南湖驾校', convType: 'GUEST_INQUIRY', status: 'CLOSED', membershipStatus: 'ACTIVE', lastMsgPreview: '归档记录' },
        ],
      },
    })

    expect(wrapper.find('[data-testid="chat-feedback-entry"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="conv-archived-tag"]').text()).toBe('已归档')
    expect(wrapper.text()).toContain('🔕')

    // Clicking "未读" hides 0-unread feedback entry
    const unreadTab = wrapper.findAll('button').find((b) => b.text().trim() === '未读')
    await unreadTab.trigger('click')
    expect(wrapper.find('[data-testid="chat-feedback-entry"]').exists()).toBe(false)

    // Opening contacts hides filter tabs
    await wrapper.get('[data-testid="chat-new-contact-btn"]').trigger('click')
    expect(wrapper.findAll('button').some((b) => b.text().trim() === '业务群')).toBe(false)
  })

  it('P1-5: GuestInquiryWidget silently bootstraps unread badge on mount when a saved guest token exists', async () => {
    userState.token = ''
    userState.user = null
    saveGuestIdentity({ guestSessionId: 12, guestToken: 'saved-guest-tok', displayName: '访客#3D81' })
    chatApi.chatListConversations.mockResolvedValue([
      { id: 3, title: '南湖驾校', unreadCount: 2, status: 'ACTIVE', membershipStatus: 'ACTIVE' },
    ])

    const wrapper = mount(GuestInquiryWidget, {
      global: {
        plugins: [createPinia()],
        stubs: { ChatWorkspace: true },
      },
    })
    await flushPromises()
    await nextTick()

    expect(chatApi.chatListConversations).toHaveBeenCalledTimes(1)
    expect(wrapper.get('[data-testid="guest-inquiry-badge"]').text()).toBe('2')
  })

  it('P1-7: AlertCenterDrawer refreshes unreadCount on open and never shows 未读（0） when UNREAD alerts are loaded', async () => {
    alertApi.alertsUnreadCount.mockResolvedValue({ unreadCount: 3, highUnreadCount: 1 })
    alertApi.alertsPage.mockResolvedValue({
      records: [
        { id: 1, alertType: 'PLATFORM_FEEDBACK', severity: 'HIGH', title: '反馈1', content: '正文1', status: 'UNREAD' },
        { id: 2, alertType: 'PLATFORM_FEEDBACK', severity: 'INFO', title: '反馈2', content: '正文2', status: 'UNREAD' },
      ],
      total: 2,
    })

    const wrapper = mount(AlertCenterDrawer, {
      props: { open: false },
      global: {
        stubs: {
          Sheet: { props: ['open'], template: '<div v-if="open"><slot /></div>' },
          SheetContent: { template: '<div><slot /></div>' },
          SheetHeader: { template: '<div><slot /></div>' },
          SheetTitle: { template: '<h2><slot /></h2>' },
          SheetDescription: { template: '<p><slot /></p>' },
          RemindDialog: true,
          Switch: true,
        },
      },
    })

    await wrapper.setProps({ open: true })
    await flushPromises()
    await nextTick()

    expect(alertApi.alertsUnreadCount).toHaveBeenCalledTimes(1)
    expect(wrapper.get('[data-testid="alerts-filter-unread"]').text()).toContain('未读（3）')
  })

  it('P2-17: ChatRightDrawer debounces auto-search on typing in search tab', async () => {
    vi.useFakeTimers()
    chatApi.chatSearchMessages.mockResolvedValue([
      { id: 55, senderName: '南湖驾校', content: '排班安排已更新', createTime: '2026-12-26 11:00:00' },
    ])

    const wrapper = mount(ChatRightDrawer, {
      props: {
        open: true,
        initialTab: 'search',
        conversation: { id: 5, convType: 'SCHOOL_COACH_GROUP' },
      },
    })

    const input = wrapper.get('input[type="search"]')
    await input.setValue('排班')
    expect(chatApi.chatSearchMessages).not.toHaveBeenCalled()

    await vi.advanceTimersByTimeAsync(320)
    await flushPromises()
    expect(chatApi.chatSearchMessages).toHaveBeenCalledWith(5, {
      keyword: '排班',
      cardsOnly: false,
      limit: 30,
    })
    expect(wrapper.text()).toContain('排班安排已更新')
  })
})

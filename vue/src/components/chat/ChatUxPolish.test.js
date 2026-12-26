import { createPinia, setActivePinia } from 'pinia'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { nextTick, reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import ChatMessageStream from './ChatMessageStream.vue'
import GuestInquiryWidget from './GuestInquiryWidget.vue'
import { useChatStore } from '@/stores/chat'

const { chatApi, userState } = vi.hoisted(() => ({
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
    chatRecallMessage: vi.fn(),
    chatToggleReaction: vi.fn(),
    chatMarkRead: vi.fn().mockResolvedValue(null),
    chatGroupReadDetails: vi.fn(),
    chatForwardMessage: vi.fn(),
    chatSearchMessages: vi.fn(),
    chatUpdateSettings: vi.fn(),
    chatUpdateAnnouncement: vi.fn(),
    chatToggleEssence: vi.fn(),
    chatListEssences: vi.fn().mockResolvedValue([]),
    chatListMembers: vi.fn().mockResolvedValue([]),
    chatGetSuggestions: vi.fn().mockResolvedValue({
      perspective: 'ASKER',
      source: 'RULE',
      suggestions: ['建议1'],
    }),
  },
  userState: {
    token: '',
    user: null,
  },
}))

vi.mock('@/api/chat', () => chatApi)
vi.mock('@/api/feedback', () => ({
  feedbackUnreadCount: vi.fn().mockResolvedValue({ unreadCount: 0 }),
}))
vi.mock('@/stores/user', () => ({ useUserStore: () => reactive(userState) }))

enableAutoUnmount(afterEach)

function makePointerEvent(type, { pointerId = 1, ...init } = {}) {
  const evt = new MouseEvent(type, { bubbles: true, cancelable: true, ...init })
  Object.defineProperty(evt, 'pointerId', { value: pointerId })
  return evt
}

function formatLocalDateTime(date) {
  const pad = (n) => String(n).padStart(2, '0')
  return `${date.getFullYear()}-${pad(date.getMonth() + 1)}-${pad(date.getDate())} ${pad(date.getHours())}:${pad(date.getMinutes())}:${pad(date.getSeconds())}`
}

describe('Chat UX Polish: Context Menu, 10-min Recall, Read-Only Guard, Drag & Resize', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    setActivePinia(createPinia())
    userState.token = ''
    userState.user = null
    chatApi.chatCreateOrRenewGuest.mockResolvedValue({
      guestId: 'g-1',
      guestToken: 'guest-tok-1',
      displayName: '访客#1234',
    })
  })

  it('skips chatGetSuggestions and clears suggestions when selecting a READ_ONLY or LEFT conversation', async () => {
    userState.token = 'jwt-stu'
    userState.user = { id: 10, nickname: '康诺波', roleCode: 'STUDENT' }

    const store = useChatStore()
    store.conversations = [
      {
        id: 502,
        convType: 'GUEST_INQUIRY',
        status: 'READ_ONLY',
        membershipStatus: 'ACTIVE',
        title: '兰剑驾校',
        unreadCount: 0,
      },
      {
        id: 503,
        convType: 'COACH_STUDENT_GROUP',
        status: 'ACTIVE',
        membershipStatus: 'READ_ONLY_LEFT',
        title: '历史练车群',
        unreadCount: 0,
      },
    ]
    store.suggestionsByConv = {
      502: { perspective: 'ASKER', source: 'RULE', suggestions: ['旧建议'] },
    }

    await store.selectConversation(502)
    expect(chatApi.chatGetSuggestions).not.toHaveBeenCalled()
    expect(store.activeSuggestions.suggestions).toEqual([])

    await store.loadSuggestions(503)
    expect(chatApi.chatGetSuggestions).not.toHaveBeenCalled()
  })

  it('hides message actions inline by default, shows WeChat right-click context menu, and enforces 10-min recall window', async () => {
    const eightMinAgo = formatLocalDateTime(new Date(Date.now() - 8 * 60 * 1000))
    const elevenMinAgo = formatLocalDateTime(new Date(Date.now() - 11 * 60 * 1000))

    const wrapper = mount(ChatMessageStream, {
      attachTo: document.body,
      props: {
        conversation: {
          id: 500,
          convType: 'COACH_STUDENT_GROUP',
          status: 'ACTIVE',
          membershipStatus: 'ACTIVE',
          memberRole: 'OWNER',
        },
        userRole: 'COACH',
        isGuest: false,
        messages: [
          {
            id: 101,
            conversationId: 500,
            senderRole: 'COACH',
            senderName: '张教练',
            mine: true,
            msgType: 'TEXT',
            content: '8分钟前发出的练车要点',
            pinnedEssence: false,
            recalled: false,
            reactions: [{ emoji: '👍', count: 1, reactedByMe: true }],
            readCount: 1,
            totalReaders: 2,
            createTime: eightMinAgo,
          },
          {
            id: 102,
            conversationId: 500,
            senderRole: 'COACH',
            senderName: '张教练',
            mine: true,
            msgType: 'TEXT',
            content: '11分钟前发出的旧通知',
            pinnedEssence: false,
            recalled: false,
            reactions: [],
            readCount: 2,
            totalReaders: 2,
            createTime: elevenMinAgo,
          },
        ],
      },
    })
    await nextTick()

    // Inline toolbar must NOT be visible initially (only reaction pills & read receipt stay visible)
    expect(document.body.querySelector('[data-testid="chat-msg-context-menu"]')).toBeNull()
    expect(wrapper.find('[data-testid="msg-quote-101"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="msg-recall-101"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="msg-essence-101"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('1/2人已读')
    expect(wrapper.text()).toContain('👍')

    // Right-click 8-min-old message -> context menu opens with quote, essence, forward, recall (<= 10 min)
    await wrapper.get('[data-testid="chat-msg-bubble-101"]').trigger('contextmenu', { clientX: 200, clientY: 160 })
    await nextTick()
    const menu = document.body.querySelector('[data-testid="chat-msg-context-menu"]')
    expect(menu).not.toBeNull()
    expect(menu.hasAttribute('data-ws-portal')).toBe(true)
    expect(menu.getAttribute('role')).toBe('menu')
    expect(menu.querySelector('[data-testid="msg-quote-101"]')).not.toBeNull()
    expect(menu.querySelector('[data-testid="msg-essence-101"]')).not.toBeNull()
    expect(menu.querySelector('[data-testid="msg-forward-101"]')).not.toBeNull()
    expect(menu.querySelector('[data-testid="msg-recall-101"]')).not.toBeNull()

    // Trigger recall from context menu -> emits recall and closes menu
    menu.querySelector('[data-testid="msg-recall-101"]').click()
    await nextTick()
    expect(wrapper.emitted('recall')).toEqual([[101]])
    expect(document.body.querySelector('[data-testid="chat-msg-context-menu"]')).toBeNull()

    // Right-click 11-min-old message -> recall is NOT available (> 10 min)
    await wrapper.get('[data-testid="chat-msg-bubble-102"]').trigger('contextmenu', { clientX: 220, clientY: 200 })
    await nextTick()
    const menuOld = document.body.querySelector('[data-testid="chat-msg-context-menu"]')
    expect(menuOld).not.toBeNull()
    expect(menuOld.querySelector('[data-testid="msg-quote-102"]')).not.toBeNull()
    expect(menuOld.querySelector('[data-testid="msg-recall-102"]')).toBeNull()

    // Escape closes context menu
    window.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }))
    await nextTick()
    expect(document.body.querySelector('[data-testid="chat-msg-context-menu"]')).toBeNull()
  })

  it('makes GuestInquiryWidget portal-styled, freely draggable (pointer + keyboard), resizable, and maximizable', async () => {
    Object.defineProperty(window, 'innerWidth', { value: 1440, configurable: true })
    Object.defineProperty(window, 'innerHeight', { value: 900, configurable: true })

    const wrapper = mount(GuestInquiryWidget, {
      attachTo: document.body,
      global: {
        plugins: [createPinia()],
        stubs: {
          ChatWorkspace: { template: '<div data-testid="guest-chat-workspace" />' },
        },
      },
    })

    await wrapper.get('[data-testid="guest-inquiry-fab"]').trigger('click')
    await flushPromises()
    await nextTick()

    const drawer = wrapper.get('[data-testid="guest-inquiry-drawer"]')
    expect(drawer.attributes('data-ws-portal')).toBeDefined()

    const initialLeft = parseFloat(drawer.element.style.left)
    const initialTop = parseFloat(drawer.element.style.top)
    const initialWidth = parseFloat(drawer.element.style.width)
    const initialHeight = parseFloat(drawer.element.style.height)
    expect(initialLeft).toBeGreaterThan(0)
    expect(initialWidth).toBeGreaterThanOrEqual(460)

    // Pointer drag via header moves left & top
    const header = wrapper.get('[data-testid="guest-drawer-header"]')
    await header.trigger('pointerdown', { button: 0, pointerId: 1, clientX: initialLeft + 100, clientY: initialTop + 20 })
    window.dispatchEvent(makePointerEvent('pointermove', { pointerId: 1, clientX: initialLeft + 40, clientY: initialTop - 10 }))
    window.dispatchEvent(makePointerEvent('pointerup', { pointerId: 1, clientX: initialLeft + 40, clientY: initialTop - 10 }))
    await nextTick()

    expect(parseFloat(drawer.element.style.left)).toBe(initialLeft - 60)
    expect(parseFloat(drawer.element.style.top)).toBe(initialTop - 30)

    // Keyboard arrow key movement on dedicated drag handle button
    const dragHandle = wrapper.get('[data-testid="guest-drag-handle"]')
    const leftBeforeKey = parseFloat(drawer.element.style.left)
    await dragHandle.trigger('keydown', { key: 'ArrowLeft' })
    await nextTick()
    expect(parseFloat(drawer.element.style.left)).toBe(leftBeforeKey - 15)
    expect(wrapper.get('[data-testid="guest-drag-live"]').text()).toContain('左')

    // Corner SE resize changes width & height cleanly within viewport bounds
    const seHandle = wrapper.get('[data-testid="guest-resize-se"]')
    await seHandle.trigger('pointerdown', { button: 0, pointerId: 2, clientX: 900, clientY: 700 })
    window.dispatchEvent(makePointerEvent('pointermove', { pointerId: 2, clientX: 960, clientY: 750 }))
    window.dispatchEvent(makePointerEvent('pointerup', { pointerId: 2, clientX: 960, clientY: 750 }))
    await nextTick()
    expect(parseFloat(drawer.element.style.width)).toBe(initialWidth + 60)
    expect(parseFloat(drawer.element.style.height)).toBe(initialHeight + 50)

    // Expanding past right viewport edge clamps cleanly inside viewport margin (16px)
    const currentLeft = parseFloat(drawer.element.style.left)
    await seHandle.trigger('pointerdown', { button: 0, pointerId: 4, clientX: 960, clientY: 750 })
    window.dispatchEvent(makePointerEvent('pointermove', { pointerId: 4, clientX: 1600, clientY: 750 }))
    window.dispatchEvent(makePointerEvent('pointerup', { pointerId: 4, clientX: 1600, clientY: 750 }))
    await nextTick()
    expect(parseFloat(drawer.element.style.width)).toBe(1440 - 16 - currentLeft)

    // Shrinking past min bounds clamps to >= 460 x 400
    await seHandle.trigger('pointerdown', { button: 0, pointerId: 3, clientX: 1020, clientY: 780 })
    window.dispatchEvent(makePointerEvent('pointermove', { pointerId: 3, clientX: 100, clientY: 100 }))
    window.dispatchEvent(makePointerEvent('pointerup', { pointerId: 3, clientX: 100, clientY: 100 }))
    await nextTick()
    expect(parseFloat(drawer.element.style.width)).toBe(460)
    expect(parseFloat(drawer.element.style.height)).toBe(400)

    // Maximize & restore button
    const maxBtn = wrapper.get('[data-testid="guest-drawer-maximize"]')
    await maxBtn.trigger('click')
    await nextTick()
    expect(parseFloat(drawer.element.style.width)).toBe(1440 - 32)
    expect(parseFloat(drawer.element.style.height)).toBe(900 - 32)

    await maxBtn.trigger('click')
    await nextTick()
    expect(parseFloat(drawer.element.style.width)).toBe(460)
    expect(parseFloat(drawer.element.style.height)).toBe(400)
  })
})

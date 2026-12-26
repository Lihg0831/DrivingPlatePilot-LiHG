import { createPinia, setActivePinia } from 'pinia'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { nextTick, reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import ChatComposer from './ChatComposer.vue'
import ChatRightDrawer from './ChatRightDrawer.vue'
import ChatWorkspace from './ChatWorkspace.vue'
import { useChatStore } from '@/stores/chat'

const { chatApi, copilotApi, userState, messageMock, routerPush } = vi.hoisted(() => ({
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
    chatGetSuggestions: vi.fn().mockResolvedValue({ perspective: 'RESPONDER', source: 'RULE', suggestions: [] }),
  },
  copilotApi: {
    chatAiReplyDraft: vi.fn(),
    chatAiGroupSummary: vi.fn(),
  },
  userState: {
    token: 'jwt-coach',
    user: { id: 30, nickname: '张教练', roleCode: 'COACH', schoolId: 1 },
  },
  messageMock: { success: vi.fn(), warning: vi.fn(), error: vi.fn() },
  routerPush: vi.fn(),
}))

vi.mock('@/api/chat', () => chatApi)
vi.mock('@/api/copilot', () => copilotApi)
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
vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: messageMock,
}))

enableAutoUnmount(afterEach)

function deferred() {
  let resolve
  const promise = new Promise((res) => { resolve = res })
  return { promise, resolve }
}

describe('IM AI Copilot (#8A Reply Draft & #8B Group Summary to Essence)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    setActivePinia(createPinia())
    userState.token = 'jwt-coach'
    userState.user = { id: 30, nickname: '张教练', roleCode: 'COACH', schoolId: 1 }
  })

  it('#8A: shows AI reply draft button only to active SCHOOL/COACH, renders role="region" preview (never role="dialog"), fills draft without auto-sending, and drops stale response on conversation switch', async () => {
    const studentComposer = mount(ChatComposer, {
      props: { conversationId: 10, isGuest: false, readOnly: false, userRole: 'STUDENT' },
    })
    expect(studentComposer.find('[data-testid="composer-ai-draft-btn"]').exists()).toBe(false)

    const guestComposer = mount(ChatComposer, {
      props: { conversationId: 10, isGuest: true, readOnly: false, userRole: 'SCHOOL' },
    })
    expect(guestComposer.find('[data-testid="composer-ai-draft-btn"]').exists()).toBe(false)

    const firstReq = deferred()
    copilotApi.chatAiReplyDraft
      .mockReturnValueOnce(firstReq.promise)
      .mockResolvedValueOnce({
        conversationId: 20,
        draftText: '您好，本校 C1 班型 3280 元一费到底，周末也可预约练车！',
        tone: 'CONCISE',
        contextMode: 'SCHOOL_EXTERNAL',
        referencedFacts: ['本校公开报价：C1 3280元', '学员夸赞：教学耐心'],
        ragEvidence: ['招生常见问题'],
        source: 'LLM',
      })

    const wrapper = mount(ChatComposer, {
      props: {
        conversationId: 10,
        isGuest: false,
        readOnly: false,
        userRole: 'SCHOOL',
        quoteDraft: { id: 88, senderName: '访客', content: 'C1 多少钱？' },
      },
    })

    // Trigger draft on conv 10, then switch to conv 20 before it resolves -> stale response dropped
    await wrapper.get('[data-testid="composer-ai-draft-btn"]').trigger('click')
    await nextTick()
    expect(wrapper.find('[data-testid="composer-ai-draft-panel"]').attributes('role')).toBe('region')
    expect(wrapper.find('[role="dialog"]').exists()).toBe(false)

    await wrapper.setProps({ conversationId: 20 })
    await nextTick()
    expect(wrapper.find('[data-testid="composer-ai-draft-panel"]').exists()).toBe(false)
    firstReq.resolve({ draftText: '旧会话过期草稿', referencedFacts: [], source: 'LLM' })
    await flushPromises()
    expect(wrapper.find('[data-testid="composer-ai-draft-panel"]').exists()).toBe(false)

    // Trigger on conv 20 and apply draft -> fills textarea ONLY, does NOT emit send-text
    await wrapper.get('[data-testid="composer-ai-draft-btn"]').trigger('click')
    await flushPromises()
    await nextTick()

    expect(wrapper.get('[data-testid="composer-ai-draft-text"]').text()).toContain('3280 元')
    expect(wrapper.get('[data-testid="composer-ai-draft-facts"]').text()).toContain('教学耐心')
    expect(wrapper.find('[role="dialog"]').exists()).toBe(false)

    await wrapper.get('[data-testid="composer-ai-draft-apply"]').trigger('click')
    await nextTick()
    expect(wrapper.get('[data-testid="chat-composer-input"]').element.value).toContain('3280 元')
    expect(wrapper.emitted('send-text')).toBeUndefined()

    // Reopen and switch tone -> re-requests with CONCISE tone
    copilotApi.chatAiReplyDraft.mockResolvedValueOnce({
      conversationId: 20,
      draftText: 'C1 班型 3280 元，随时可预约试学。',
      tone: 'CONCISE',
      contextMode: 'SCHOOL_EXTERNAL',
      referencedFacts: [],
      source: 'LLM',
    })
    await wrapper.get('[data-testid="composer-ai-draft-btn"]').trigger('click')
    await flushPromises()
    copilotApi.chatAiReplyDraft.mockResolvedValueOnce({
      conversationId: 20,
      draftText: '您好别担心，我们一步步帮您安排时间。',
      tone: 'WARM',
      contextMode: 'SCHOOL_EXTERNAL',
      referencedFacts: [],
      source: 'LLM',
    })
    await wrapper.get('[data-testid="composer-ai-tone-WARM"]').trigger('click')
    await flushPromises()
    expect(copilotApi.chatAiReplyDraft).toHaveBeenLastCalledWith(
      20,
      { tone: 'WARM', replyToMsgId: 88 },
      { silentError: true },
    )
    expect(wrapper.get('[data-testid="composer-ai-draft-text"]').text()).toContain('一步步帮您安排时间')
  })

  it('#8B: opens group summary from ChatWorkspace header, enforces live 5-essence cap, hides writes for readOnly, and retries ONLY toggleEssence on Step 2 failure without resending message', async () => {
    const store = useChatStore()
    store.conversations = [
      {
        id: 500,
        convType: 'COACH_STUDENT_GROUP',
        status: 'ACTIVE',
        membershipStatus: 'ACTIVE',
        title: '张教练 · 练车群',
        memberRole: 'OWNER',
        memberCount: 8,
        unreadCount: 0,
        mentionUnreadCount: 0,
      },
    ]
    store.activeConversationId = 500
    store.essencesByConv = { 500: [{ id: 1, content: '精华1' }] }

    copilotApi.chatAiGroupSummary.mockResolvedValue({
      conversationId: 500,
      status: 'READY',
      headline: '本周六上午 8 点统一科二模拟考',
      keyPoints: ['带身份证原件', '提前 15 分钟到场签到'],
      actionItems: ['周四前在群里接龙确认'],
      unresolvedQuestions: ['雨天是否顺延待通知'],
      essenceDraft: '【群总结】本周六 8:00 科二模拟考，请带身份证提前 15 分钟到场。',
      analyzedCount: 36,
      timeRange: '12-25 09:00 ~ 12-26 18:00',
      source: 'LLM',
      canPinEssence: true,
      currentPinnedCount: 1,
      maxPinnedCount: 5,
      cached: false,
      cooldownRemainingSeconds: 0,
    })

    // Step 1 send succeeds (id=999), Step 2 toggleEssence fails first then succeeds on retry!
    chatApi.chatSendMessage.mockResolvedValueOnce({
      id: 999,
      conversationId: 500,
      senderRole: 'COACH',
      senderName: '张教练',
      mine: true,
      msgType: 'TEXT',
      content: '【群总结】本周六 8:00 科二模拟考，请带身份证提前 15 分钟到场。',
      reactions: [],
      createTime: '2026-12-26 20:00:00',
    })
    chatApi.chatToggleEssence
      .mockRejectedValueOnce(new Error('群精华并发已满'))
      .mockResolvedValueOnce({
        messageId: 999,
        conversationId: 500,
        pinnedEssence: true,
        totalPinnedCount: 2,
      })

    const wrapper = mount(ChatWorkspace, {
      attachTo: document.body,
      props: { mode: 'WORKSPACE', autoBootstrap: false },
    })
    await flushPromises()

    // Click header "✨ 群总结" -> opens drawer directly on summary tab & loads summary
    await wrapper.get('[data-testid="chat-group-summary-btn"]').trigger('click')
    await flushPromises()
    await nextTick()

    expect(copilotApi.chatAiGroupSummary).toHaveBeenCalledWith(
      500,
      { limit: 50, forceRefresh: false },
      { silentError: true },
    )
    expect(wrapper.get('[data-testid="group-summary-content"]').text()).toContain('本周六上午 8 点统一科二模拟考')

    // Click "填入输入框" -> bridges to ChatComposer via defineExpose({ setDraft })
    await wrapper.get('[data-testid="group-summary-fill-btn"]').trigger('click')
    await nextTick()
    expect(wrapper.get('[data-testid="chat-composer-input"]').element.value).toContain('【群总结】')

    // Click "发送到群并设为群精华" -> Step 1 succeeds, Step 2 fails -> switches to retry pin button
    await wrapper.get('[data-testid="group-summary-publish-pin-btn"]').trigger('click')
    await flushPromises()
    await nextTick()

    expect(chatApi.chatSendMessage).toHaveBeenCalledTimes(1)
    expect(chatApi.chatToggleEssence).toHaveBeenCalledTimes(1)
    expect(chatApi.chatToggleEssence).toHaveBeenCalledWith(999, { silentError: true })
    expect(wrapper.find('[data-testid="group-summary-retry-pin-btn"]').exists()).toBe(true)

    // Retry pin -> calls ONLY toggleEssence(999), MUST NOT call chatSendMessage a second time!
    await wrapper.get('[data-testid="group-summary-retry-pin-btn"]').trigger('click')
    await flushPromises()
    await nextTick()

    expect(chatApi.chatSendMessage).toHaveBeenCalledTimes(1)
    expect(chatApi.chatToggleEssence).toHaveBeenCalledTimes(2)
    expect(chatApi.chatToggleEssence).toHaveBeenLastCalledWith(999, { silentError: true })
    expect(wrapper.find('[data-testid="group-summary-retry-pin-btn"]').exists()).toBe(false)
    expect(messageMock.success).toHaveBeenCalledWith('已将该群总结设为群精华')

    // Live essence cap: if activeEssences reaches 5 while cached summary had currentPinnedCount=1, shows full warning & hides publish-pin button
    store.essencesByConv = {
      500: [{ id: 1 }, { id: 2 }, { id: 3 }, { id: 4 }, { id: 5 }],
    }
    await nextTick()
    expect(wrapper.find('[data-testid="group-summary-essence-full-tip"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="group-summary-publish-pin-btn"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="group-summary-send-only-btn"]').exists()).toBe(true)
  })

  it('#8B: hides write actions in ChatRightDrawer when readOnly=true and handles INSUFFICIENT_MESSAGES', async () => {
    copilotApi.chatAiGroupSummary
      .mockResolvedValueOnce({
        conversationId: 501,
        status: 'READY',
        headline: '退群前的历史总结',
        keyPoints: ['历史要点'],
        actionItems: [],
        unresolvedQuestions: [],
        essenceDraft: '历史精华草稿',
        analyzedCount: 12,
        timeRange: '12-20 08:00 ~ 12-21 19:00',
        source: 'FALLBACK',
        canPinEssence: false,
        currentPinnedCount: 2,
        maxPinnedCount: 5,
        cached: true,
        cooldownRemainingSeconds: 0,
      })
      .mockResolvedValueOnce({
        conversationId: 502,
        status: 'INSUFFICIENT_MESSAGES',
        analyzedCount: 2,
      })

    const wrapper = mount(ChatRightDrawer, {
      props: {
        open: true,
        initialTab: 'summary',
        isGroup: true,
        isGroupOwner: true,
        readOnly: true,
        pinnedEssenceCount: 2,
        conversation: { id: 501, convType: 'COACH_STUDENT_GROUP' },
      },
    })
    await flushPromises()
    await nextTick()

    expect(wrapper.get('[data-testid="group-summary-content"]').text()).toContain('退群前的历史总结')
    expect(wrapper.find('[data-testid="group-summary-readonly-tip"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="group-summary-write-actions"]').exists()).toBe(false)

    // Switch to conversation with < 3 messages -> shows insufficient messages state
    await wrapper.setProps({ conversation: { id: 502, convType: 'COACH_STUDENT_GROUP' } })
    await flushPromises()
    await nextTick()
    expect(wrapper.find('[data-testid="group-summary-insufficient"]').exists()).toBe(true)

    // Switch scope to 20 messages -> sends limit: 20
    copilotApi.chatAiGroupSummary.mockResolvedValueOnce({
      conversationId: 502,
      status: 'INSUFFICIENT_MESSAGES',
      analyzedCount: 2,
    })
    await wrapper.get('[data-testid="group-summary-limit-20"]').trigger('click')
    await flushPromises()
    expect(copilotApi.chatAiGroupSummary).toHaveBeenLastCalledWith(
      502,
      { limit: 20, forceRefresh: false },
      { silentError: true },
    )

    // Closing drawer and reopening with initialTab='search' resets tab cleanly to search
    await wrapper.setProps({ open: false })
    await nextTick()
    await wrapper.setProps({ open: true, initialTab: 'search' })
    await nextTick()
    expect(wrapper.find('input[type="search"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="group-summary-panel"]').exists()).toBe(false)
  })
})

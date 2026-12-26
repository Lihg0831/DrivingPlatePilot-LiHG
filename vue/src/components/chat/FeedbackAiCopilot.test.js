import { createPinia, setActivePinia } from 'pinia'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { nextTick, reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import PlatformFeedbackView from './PlatformFeedbackView.vue'
import { useChatStore } from '@/stores/chat'

const { feedbackApi, copilotApi, userState } = vi.hoisted(() => ({
  feedbackApi: {
    feedbackCategories: vi.fn(),
    feedbackUnreadCount: vi.fn(),
    feedbackSubmit: vi.fn(),
    feedbackListMine: vi.fn(),
    feedbackListAdmin: vi.fn(),
    feedbackDetail: vi.fn(),
    feedbackAddReply: vi.fn(),
    feedbackResolve: vi.fn(),
  },
  copilotApi: {
    feedbackAiClusters: vi.fn(),
    feedbackAiTriage: vi.fn(),
    feedbackAiReplyDraft: vi.fn(),
  },
  userState: {
    token: 'tok-admin',
    user: { id: 1, nickname: '平台管理员', roleCode: 'ADMIN', schoolId: null },
  },
}))

vi.mock('@/api/feedback', () => feedbackApi)
vi.mock('@/api/copilot', () => copilotApi)
vi.mock('@/stores/user', () => ({ useUserStore: () => reactive(userState) }))
vi.mock('@/api/chat', () => ({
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
}))

function deferred() {
  let resolve
  let reject
  const promise = new Promise((res, rej) => {
    resolve = res
    reject = rej
  })
  return { promise, resolve, reject }
}

enableAutoUnmount(afterEach)

describe('PlatformFeedbackView AI Copilot (#9)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    setActivePinia(createPinia())
    userState.user = { id: 1, nickname: '平台管理员', roleCode: 'ADMIN', schoolId: null }
    feedbackApi.feedbackUnreadCount.mockResolvedValue({ unreadCount: 0 })
    feedbackApi.feedbackCategories.mockResolvedValue([{ code: 'QUESTION_AI', label: '题库/AI答疑纠错' }])
    feedbackApi.feedbackListMine.mockResolvedValue({
      records: [
        {
          id: 700,
          title: '普通反馈',
          categoryLabel: '题库/AI答疑纠错',
          urgency: 'NORMAL',
          status: 'SUBMITTED',
          contentPreview: '解析有错字',
          createTime: '2026-12-26 10:00:00',
        },
      ],
      total: 1,
    })
    feedbackApi.feedbackListAdmin.mockResolvedValue({
      records: [
        {
          id: 700,
          submitterName: '学员甲',
          submitterRole: 'STUDENT',
          title: '约考通道报错',
          categoryLabel: '约车/约考异常',
          urgency: 'NORMAL',
          status: 'SUBMITTED',
          unread: true,
          contentPreview: '连续提交三次约考均报错',
          contextSnapshot: { schoolName: '安心驾校' },
          aiTriage: {
            sentiment: 'FRUSTRATED',
            aiUrgency: 'HIGH',
            urgencyMismatch: true,
            clusterKey: 'EXAM_BOOKING:约考通道异常',
            clusterLabel: '约车/约考异常 · 约考通道异常',
            summary: '约考页面提交多次报错',
            source: 'RULE',
            similarCount: 2,
            similarFeedbacks: [],
          },
          createTime: '2026-12-26 10:00:00',
        },
        {
          id: 701,
          submitterName: '学员乙',
          submitterRole: 'STUDENT',
          title: '科目一题干有错别字',
          categoryLabel: '题库/AI答疑纠错',
          urgency: 'INFO',
          status: 'SUBMITTED',
          unread: false,
          contentPreview: '第 102 题错字',
          contextSnapshot: { schoolName: '蓝天驾校' },
          aiTriage: null,
          createTime: '2026-12-26 09:00:00',
        },
      ],
      total: 2,
    })
    feedbackApi.feedbackDetail.mockImplementation((id) =>
      Promise.resolve({
        id,
        submitterName: id === 700 ? '学员甲' : '学员乙',
        submitterRole: 'STUDENT',
        title: id === 700 ? '约考通道报错' : '科目一题干有错别字',
        categoryLabel: id === 700 ? '约车/约考异常' : '题库/AI答疑纠错',
        urgency: id === 700 ? 'NORMAL' : 'INFO',
        status: 'SUBMITTED',
        content: id === 700 ? '连续提交三次约考均报错，无法完成预约' : '第 102 题题干存在错别字',
        contextSnapshot: { schoolName: id === 700 ? '安心驾校' : '蓝天驾校' },
        replies: [],
        aiTriage:
          id === 700
            ? {
                sentiment: 'FRUSTRATED',
                aiUrgency: 'HIGH',
                urgencyMismatch: true,
                clusterKey: 'EXAM_BOOKING:约考通道异常',
                clusterLabel: '约车/约考异常 · 约考通道异常',
                summary: '约考页面提交多次报错',
                source: 'RULE',
                similarCount: 2,
                similarFeedbacks: [
                  { id: 701, title: '科目一题干有错别字', status: 'SUBMITTED', aiUrgency: 'LOW' },
                ],
                cooldownRemainingSeconds: 0,
              }
            : null,
        createTime: '2026-12-26 10:00:00',
      }),
    )
    copilotApi.feedbackAiClusters.mockResolvedValue([
      {
        clusterKey: 'EXAM_BOOKING:约考通道异常',
        clusterLabel: '约车/约考异常 · 约考通道异常',
        openCount: 3,
        totalCount: 4,
        highUrgencyCount: 2,
        sampleIds: [700],
      },
    ])
    copilotApi.feedbackAiTriage.mockResolvedValue({
      sentiment: 'ANGRY',
      aiUrgency: 'CRITICAL',
      urgencyMismatch: true,
      clusterKey: 'EXAM_BOOKING:约考通道异常',
      clusterLabel: '约车/约考异常 · 约考通道异常',
      summary: 'AI 精炼：学员多次预约考试失败，需紧急排查考场接口。',
      source: 'LLM',
      triagedAt: '2026-12-26 10:05:00',
      similarCount: 2,
      similarFeedbacks: [],
      cooldownRemainingSeconds: 20,
    })
    copilotApi.feedbackAiReplyDraft.mockResolvedValue({
      draftText: '您好，我们已收到您反馈的约考异常问题，技术团队正在优先核查，预计 2 小时内反馈进展。',
      suggestedStatus: 'IN_PROGRESS',
      checkPoints: ['核实对应考场批次是否已满员', '切勿向学员承诺未经核实的加塞名额'],
      ragEvidence: ['约考异常处理指引.md'],
      source: 'LLM',
      generatedAt: '2026-12-26 10:06:00',
    })
  })

  it('strictly hides all AI triage/cluster/reply-draft UI and never calls copilot API for non-admin roles', async () => {
    userState.user = { id: 10, nickname: '学员甲', roleCode: 'STUDENT', schoolId: 1 }
    const wrapper = mount(PlatformFeedbackView)
    await flushPromises()

    expect(wrapper.find('[data-testid="feedback-load-clusters-btn"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="feedback-cluster-bar"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="feedback-ai-triage-panel"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="feedback-ai-reply-btn"]').exists()).toBe(false)
    expect(copilotApi.feedbackAiClusters).not.toHaveBeenCalled()
    expect(copilotApi.feedbackAiTriage).not.toHaveBeenCalled()
    expect(copilotApi.feedbackAiReplyDraft).not.toHaveBeenCalled()
  })

  it('does NOT load clusters on mount when list records contain no aiTriage, but loads on manual button click', async () => {
    feedbackApi.feedbackListAdmin.mockResolvedValueOnce({
      records: [
        {
          id: 701,
          submitterName: '学员乙',
          submitterRole: 'STUDENT',
          title: '旧历史工单',
          categoryLabel: '体验建议',
          urgency: 'INFO',
          status: 'SUBMITTED',
          contentPreview: '无分诊字段',
          createTime: '2026-12-20 09:00:00',
        },
      ],
      total: 1,
    })

    const wrapper = mount(PlatformFeedbackView)
    await flushPromises()

    expect(copilotApi.feedbackAiClusters).not.toHaveBeenCalled()

    await wrapper.get('[data-testid="feedback-load-clusters-btn"]').trigger('click')
    await flushPromises()

    expect(copilotApi.feedbackAiClusters).toHaveBeenCalledWith(
      { days: 30, limit: 6 },
      { silentError: true },
    )
    expect(wrapper.find('[data-testid="feedback-cluster-bar"]').exists()).toBe(true)
  })

  it('loads clusters when aiTriage exists, filters inbox via server clusterKey param, and refreshes on re-triage with cooldown', async () => {
    const wrapper = mount(PlatformFeedbackView)
    await flushPromises()

    expect(copilotApi.feedbackAiClusters).toHaveBeenCalledTimes(1)
    expect(wrapper.get('[data-testid="feedback-card-triage-700"]').text()).toContain('AI:高')
    expect(wrapper.get('[data-testid="feedback-ai-triage-panel"]').text()).toContain('约考页面提交多次报错')

    // Click cluster chip -> passes clusterKey to feedbackListAdmin
    await wrapper.get('[data-testid="feedback-cluster-chip-EXAM_BOOKING:约考通道异常"]').trigger('click')
    await flushPromises()
    expect(feedbackApi.feedbackListAdmin).toHaveBeenLastCalledWith(
      expect.objectContaining({ clusterKey: 'EXAM_BOOKING:约考通道异常' }),
    )

    // Click same cluster chip again -> clears clusterKey
    await wrapper.get('[data-testid="feedback-cluster-chip-EXAM_BOOKING:约考通道异常"]').trigger('click')
    await flushPromises()
    expect(feedbackApi.feedbackListAdmin.mock.calls.at(-1)[0]).not.toHaveProperty('clusterKey')

    // Click re-triage -> updates detail, list card, activates 20s cooldown, refreshes clusters
    await wrapper.get('[data-testid="feedback-ai-retriage-btn"]').trigger('click')
    await flushPromises()

    expect(copilotApi.feedbackAiTriage).toHaveBeenCalledWith(
      700,
      { forceRefresh: true },
      { silentError: true },
    )
    expect(wrapper.get('[data-testid="triage-summary"]').text()).toContain('AI 精炼')
    expect(wrapper.get('[data-testid="feedback-card-triage-700"]').text()).toContain('AI:危急')
    expect(wrapper.get('[data-testid="feedback-ai-retriage-btn"]').attributes('disabled')).toBeDefined()
    expect(copilotApi.feedbackAiClusters).toHaveBeenCalledTimes(2)
  })

  it('generates AI reply draft with tone switch and fills reply box + suggestedStatus without auto-sending', async () => {
    const wrapper = mount(PlatformFeedbackView)
    await flushPromises()

    await wrapper.get('[data-testid="feedback-ai-reply-btn"]').trigger('click')
    await flushPromises()

    expect(copilotApi.feedbackAiReplyDraft).toHaveBeenCalledWith(
      700,
      { tone: 'OFFICIAL' },
      { silentError: true },
    )
    expect(wrapper.get('[data-testid="feedback-ai-reply-text"]').text()).toContain('技术团队正在优先核查')
    expect(wrapper.get('[data-testid="feedback-ai-reply-checkpoints"]').text()).toContain('核实对应考场批次')
    expect(wrapper.get('[data-testid="feedback-ai-reply-rag"]').text()).toContain('约考异常处理指引.md')

    // Switch tone while panel is open -> re-requests with EMPATHETIC
    copilotApi.feedbackAiReplyDraft.mockResolvedValueOnce({
      draftText: '非常理解您多次约考失败的焦急心情，我们已加急为您核查。',
      suggestedStatus: 'REPLIED',
      checkPoints: [],
      ragEvidence: [],
      source: 'LLM',
    })
    await wrapper.get('[data-testid="feedback-ai-tone-EMPATHETIC"]').trigger('click')
    await flushPromises()
    expect(copilotApi.feedbackAiReplyDraft).toHaveBeenLastCalledWith(
      700,
      { tone: 'EMPATHETIC' },
      { silentError: true },
    )

    // Apply draft -> populates textarea and status select ONLY, never sends
    await wrapper.get('[data-testid="feedback-ai-reply-apply"]').trigger('click')
    await nextTick()
    expect(wrapper.get('[data-testid="feedback-reply-input"]').element.value).toContain('非常理解您多次约考失败')
    expect(wrapper.get('[data-testid="feedback-reply-status-select"]').element.value).toBe('REPLIED')
    expect(feedbackApi.feedbackAddReply).not.toHaveBeenCalled()
  })

  it('preserves draft on same-ID notify refresh, clears draft on switching feedback, and drops stale detail/draft responses', async () => {
    const wrapper = mount(PlatformFeedbackView)
    await flushPromises()

    // Admin is typing a reply on #700 and has draft panel open
    await wrapper.get('[data-testid="feedback-reply-input"]').setValue('正在为您核实考场名额')
    await wrapper.get('[data-testid="feedback-ai-reply-btn"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-testid="feedback-ai-reply-panel"]').exists()).toBe(true)

    // Same-ID realtime notification refreshes #700 -> MUST preserve replyContent & open draft
    const chatStore = useChatStore()
    chatStore.latestFeedbackNotify = { feedbackId: 700, ts: Date.now() }
    await flushPromises()
    expect(wrapper.get('[data-testid="feedback-reply-input"]').element.value).toBe('正在为您核实考场名额')
    expect(wrapper.find('[data-testid="feedback-ai-reply-panel"]').exists()).toBe(true)

    // Start an in-flight draft request on #700, then switch to #701 before it resolves
    const staleDraft = deferred()
    copilotApi.feedbackAiReplyDraft.mockReturnValueOnce(staleDraft.promise)
    await wrapper.get('[data-testid="feedback-ai-tone-CONCISE"]').trigger('click')

    const slowDetail701 = deferred()
    feedbackApi.feedbackDetail.mockReturnValueOnce(slowDetail701.promise)
    await wrapper.get('[data-testid="feedback-card-701"]').trigger('click')
    await nextTick()

    // Switching clears replyContent and closes AI draft immediately
    expect(wrapper.get('[data-testid="feedback-reply-input"]').element.value).toBe('')
    expect(wrapper.find('[data-testid="feedback-ai-reply-panel"]').exists()).toBe(false)

    // Stale draft for #700 resolves after switch -> MUST be ignored
    staleDraft.resolve({ draftText: '旧工单700草稿', suggestedStatus: 'RESOLVED' })
    slowDetail701.resolve({
      id: 701,
      submitterName: '学员乙',
      submitterRole: 'STUDENT',
      title: '科目一题干有错别字',
      categoryLabel: '题库/AI答疑纠错',
      status: 'SUBMITTED',
      content: '第 102 题错别字',
      contextSnapshot: {},
      replies: [],
      aiTriage: null,
    })
    await flushPromises()

    expect(wrapper.find('[data-testid="feedback-ai-reply-panel"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('第 102 题错别字')
  })

  it('re-syncs expired triage cooldown on KeepAlive reactivation instead of staying frozen', async () => {
    vi.useFakeTimers()
    try {
      const { KeepAlive, defineComponent, h, ref } = await import('vue')
      const active = ref(true)
      const Other = defineComponent({ name: 'Other', render: () => h('div', 'other') })
      const Host = defineComponent({
        setup() {
          return () =>
            h(KeepAlive, null, {
              default: () =>
                active.value
                  ? h(PlatformFeedbackView, { key: 'fb' })
                  : h(Other, { key: 'other' }),
            })
        },
      })

      const wrapper = mount(Host)
      await flushPromises()

      await wrapper.get('[data-testid="feedback-ai-retriage-btn"]').trigger('click')
      await flushPromises()
      expect(wrapper.get('[data-testid="feedback-ai-retriage-btn"]').attributes('disabled')).toBeDefined()

      // Deactivate during cooldown, advance past 20s, then reactivate -> button MUST unlock
      active.value = false
      await nextTick()
      vi.advanceTimersByTime(25_000)
      active.value = true
      await nextTick()
      await flushPromises()

      expect(wrapper.get('[data-testid="feedback-ai-retriage-btn"]').attributes('disabled')).toBeUndefined()
    } finally {
      vi.useRealTimers()
    }
  })
})

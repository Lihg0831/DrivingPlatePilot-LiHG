<template>
  <div
    class="chat-workspace flex h-full min-h-0 rounded-2xl border border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface,#ffffff)] overflow-hidden shadow-xs"
    :data-mode="mode"
  >
    <!-- Left Sidebar -->
    <ChatConversationList
      :conversations="chatStore.conversations"
      :contacts="chatStore.contacts"
      :active-id="chatStore.activeConversationId"
      :feedback-active="viewMode === 'feedback'"
      :feedback-unread-count="chatStore.feedbackUnreadCount"
      :show-feedback-entry="!isGuestMode"
      :show-contacts-button="!isGuestMode && (!isAdmin || chatStore.contacts.length > 0)"
      :is-admin="isAdmin"
      :compact="isGuestMode"
      :loading="chatStore.loadingConversations"
      @select-conversation="handleSelectConversation"
      @select-feedback="handleSelectFeedback"
      @open-contact="handleOpenContact"
    />

    <!-- Main Area: Platform Feedback View OR Active Chat -->
    <PlatformFeedbackView
      v-if="!isGuestMode && viewMode === 'feedback'"
      :initial-feedback-id="initialFeedbackId"
    />

    <section v-else class="flex-1 min-w-0 flex flex-col h-full min-h-0">
      <!-- Active Chat Header -->
      <header
        v-if="activeConv"
        class="min-h-14 px-4 py-1.5 border-b border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface,#ffffff)] flex flex-wrap items-center justify-between gap-2 sm:gap-3 shrink-0"
      >
        <div class="min-w-0">
          <div class="flex items-center gap-2">
            <h2 class="text-sm font-bold truncate">{{ activeConv.title }}</h2>
            <span
              v-if="isGroup"
              class="rounded-full bg-emerald-50 text-emerald-700 px-2 py-0.5 text-[10.5px] font-semibold shrink-0"
            >{{ activeConv.memberCount }} 人</span>
            <span
              v-else-if="activeConv.online"
              class="inline-flex items-center gap-1 text-[11px] text-emerald-600 font-medium shrink-0"
            >
              <span class="size-2 rounded-full bg-emerald-500" /> 在线
            </span>
            <span v-else class="text-[11px] text-slate-400 shrink-0">离线</span>
          </div>
          <p v-if="typingName" class="text-[11px] text-blue-600 font-medium">
            {{ typingName }} 正在输入...
          </p>
          <p v-else-if="headerSubtitle" class="text-[11px] text-slate-400 truncate">
            {{ headerSubtitle }}
          </p>
        </div>

        <div class="flex flex-wrap items-center gap-1.5 shrink-0">
          <button
            type="button"
            data-testid="chat-pin-btn"
            class="px-2.5 py-1 rounded-lg border border-[var(--ws-border,#e2e8f0)] text-xs hover:bg-slate-50 dark:hover:bg-slate-800 cursor-pointer"
            @click="togglePin"
          >{{ activeConv.pinned ? '取消置顶' : '📌 置顶' }}</button>
          <button
            type="button"
            data-testid="chat-mute-btn"
            class="px-2.5 py-1 rounded-lg border border-[var(--ws-border,#e2e8f0)] text-xs hover:bg-slate-50 dark:hover:bg-slate-800 cursor-pointer"
            :class="activeConv.muted ? 'bg-slate-100 dark:bg-slate-800 text-slate-600 dark:text-slate-300' : ''"
            @click="toggleMute"
          >{{ activeConv.muted ? '🔔 取消免打扰' : '🔕 免打扰' }}</button>
          <button
            type="button"
            class="px-2.5 py-1 rounded-lg border border-[var(--ws-border,#e2e8f0)] text-xs hover:bg-slate-50 dark:hover:bg-slate-800 cursor-pointer"
            @click="openDrawer('search')"
          >🔍 搜索</button>
          <button
            v-if="isGroup"
            type="button"
            data-testid="chat-group-summary-btn"
            class="px-2.5 py-1 rounded-lg border border-blue-200 dark:border-blue-800 bg-blue-50/70 dark:bg-blue-950/40 text-blue-700 dark:text-blue-300 text-xs font-medium hover:bg-blue-100 dark:hover:bg-blue-900/50 cursor-pointer"
            @click="openDrawer('summary')"
          >✨ 群总结</button>
          <button
            v-if="isGroup"
            type="button"
            class="px-2.5 py-1 rounded-lg border border-[var(--ws-border,#e2e8f0)] text-xs hover:bg-slate-50 dark:hover:bg-slate-800 cursor-pointer"
            @click="openDrawer('group')"
          >👥 群信息</button>
        </div>
      </header>

      <div v-if="!activeConv" class="flex-1 grid place-items-center text-center p-6 overflow-y-auto text-slate-400">
        <div class="space-y-3 w-full max-w-md">
          <div class="text-3xl">💬</div>
          <div class="text-sm font-semibold text-slate-700 dark:text-slate-200">
            {{ isGuestMode ? '选择一家驾校，立即开启在线咨询' : '选择一个会话开始实时沟通' }}
          </div>
          <p class="text-xs leading-relaxed">
            {{ isGuestMode ? '支持实时咨询班型费用、约车时间，注册学员后自动保留历史咨询记录。' : '支持 1v1 教学沟通、固定业务群与群精华置顶、引用回复、驾考表情包及向管理员发送平台服务通知。' }}
          </p>
          <div
            v-if="isGuestMode && guestSchools.length"
            data-testid="guest-quick-school-picker"
            class="pt-1 text-left space-y-2"
          >
            <input
              v-model="guestSchoolKeyword"
              type="search"
              placeholder="搜索驾校名称或区域..."
              aria-label="搜索驾校发起咨询"
              class="w-full rounded-lg border border-slate-200 bg-slate-50 px-3 py-1.5 text-xs text-slate-800 outline-none focus:border-blue-500 focus:bg-white"
            />
            <div class="grid grid-cols-1 sm:grid-cols-2 gap-2 max-h-56 overflow-y-auto pr-0.5">
              <button
                v-for="school in filteredGuestSchools"
                :key="school.id"
                type="button"
                :data-testid="`guest-pick-school-${school.id}`"
                class="flex flex-col items-start gap-0.5 rounded-xl border border-slate-200 bg-white px-3 py-2 text-left transition-colors hover:border-blue-400 hover:bg-blue-50/50 cursor-pointer"
                @click="emit('start-guest-inquiry', school.id)"
              >
                <span class="text-xs font-semibold text-slate-800 truncate w-full">{{ school.name }}</span>
                <span class="text-[11px] text-slate-500 truncate w-full">
                  {{ [school.city, school.priceC1 ? `C1 ¥${school.priceC1}` : ''].filter(Boolean).join(' · ') || '点击发起在线咨询' }}
                </span>
              </button>
            </div>
          </div>
        </div>
      </div>

      <template v-else>
        <div class="relative flex-1 min-h-0 flex overflow-hidden">
          <div class="flex-1 min-w-0 flex flex-col min-h-0">
            <ChatMessageStream
              ref="streamRef"
              :conversation="activeConv"
              :messages="chatStore.activeMessages"
              :essences="chatStore.activeEssences"
              :loading="chatStore.loadingMessages"
              :user-role="currentRole"
              :is-guest="isGuestMode"
              @load-older="chatStore.loadOlderMessages(activeConv.id)"
              @jump-around="(msgId) => chatStore.jumpToMessageWindow(activeConv.id, msgId)"
              @quote="(msg) => chatStore.setQuoteDraft(activeConv.id, msg)"
              @recall="handleRecall"
              @toggle-reaction="handleToggleReaction"
              @toggle-essence="handleToggleEssence"
              @forward="openForwardDialog"
              @view-read-details="handleViewReadDetails"
              @edit-announcement="openDrawer('group')"
              @open-appointment="() => router.push('/app/appointments')"
              @accept-enroll-invite="handleAcceptEnrollInvite"
              @report="openMessageReport"
            />

            <ChatComposer
              ref="composerRef"
              :conversation-id="activeConv.id"
              :is-guest="isGuestMode"
              :read-only="isReadOnly"
              :sending="sending"
              :is-group="isGroup"
              :is-group-owner="isGroupOwner"
              :can-send-enroll-invite="canSendEnrollInvite"
              :current-user-id="userStore.user?.id ?? null"
              :user-role="currentRole"
              :members="chatStore.activeMembers"
              :quote-draft="chatStore.activeQuoteDraft"
              :suggestions="chatStore.activeSuggestions"
              :suggestions-loading="chatStore.suggestionsLoading"
              @send-text="handleSendText"
              @send-sticker="handleSendSticker"
              @send-image="handleSendImage"
              @send-audio="handleSendAudio"
              @send-enroll-invite="handleSendEnrollInvite"
              @clear-quote="chatStore.setQuoteDraft(activeConv.id, null)"
              @refresh-suggestions="chatStore.loadSuggestions(activeConv.id, chatStore.activeQuoteDraft?.id || null, { force: true })"
              @typing="(active) => chatStore.sendTyping(activeConv.id, active)"
            />
          </div>

          <div
            v-if="drawerOpen"
            class="2xl:hidden absolute inset-0 z-10 bg-slate-900/20"
            aria-hidden="true"
            @click="drawerOpen = false"
          />

          <ChatRightDrawer
            :open="drawerOpen"
            :initial-tab="drawerTab"
            :conversation="activeConv"
            :members="chatStore.activeMembers"
            :read-detail="readDetail"
            :is-group="isGroup"
            :is-group-owner="isGroupOwner"
            :read-only="isReadOnly"
            :pinned-essence-count="chatStore.activeEssences.length"
            :publishing-summary="publishingSummary"
            :pending-retry-pin-msg-id="lastPublishedConvId === activeConv?.id ? lastPublishedMsgId : null"
            :summary-pin-failed="lastPublishedConvId === activeConv?.id && summaryPinFailed"
            :summary-publish-error="lastPublishedConvId === activeConv?.id ? summaryPublishError : ''"
            @close="drawerOpen = false"
            @locate-message="handleLocateMessage"
            @save-announcement="handleSaveAnnouncement"
            @fill-draft="handleFillSummaryDraft"
            @publish-summary="handlePublishGroupSummary"
            @retry-pin-summary="handleRetryPinGroupSummary"
            @reset-publish-state="resetSummaryPublishState"
          />
        </div>
      </template>
    </section>

    <ChatForwardDialog
      :open="forwardDialogOpen"
      :message="forwardingMsg"
      :conversations="chatStore.conversations"
      :submitting="forwarding"
      @close="forwardDialogOpen = false"
      @confirm="handleConfirmForward"
    />

    <ContentReportDialog
      v-model:open="reportDialogOpen"
      target-type="CHAT_MESSAGE"
      :target-id="reportingMsg?.id || null"
      :preview-text="reportingMsg?.content || ''"
    />
  </div>
</template>

<script setup>
import { computed, onDeactivated, onMounted, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { chatGroupReadDetails } from '@/api/chat'
import { useChatStore } from '@/stores/chat'
import { useUserStore } from '@/stores/user'
import ChatConversationList from './ChatConversationList.vue'
import ChatMessageStream from './ChatMessageStream.vue'
import ChatComposer from './ChatComposer.vue'
import ChatRightDrawer from './ChatRightDrawer.vue'
import ChatForwardDialog from './ChatForwardDialog.vue'
import PlatformFeedbackView from './PlatformFeedbackView.vue'
import ContentReportDialog from '@/components/moderation/ContentReportDialog.vue'

const props = defineProps({
  mode: { type: String, default: 'WORKSPACE' }, // WORKSPACE | GUEST
  initialTab: { type: String, default: 'chat' }, // chat | feedback
  initialConvId: { type: Number, default: null },
  initialFeedbackId: { type: Number, default: null },
  autoBootstrap: { type: Boolean, default: true },
  guestSchools: { type: Array, default: () => [] },
})

const emit = defineEmits(['start-guest-inquiry'])
const guestSchoolKeyword = ref('')
const filteredGuestSchools = computed(() => {
  const list = Array.isArray(props.guestSchools) ? props.guestSchools : []
  const kw = guestSchoolKeyword.value.trim().toLowerCase()
  if (!kw) return list.slice(0, 8)
  return list.filter((s) => {
    const hay = `${s?.name || ''} ${s?.shortName || ''} ${s?.city || ''} ${s?.address || ''}`.toLowerCase()
    return hay.includes(kw)
  }).slice(0, 8)
})

const router = useRouter()
const chatStore = useChatStore()
const userStore = useUserStore()

const isGuestMode = computed(() => props.mode === 'GUEST' || !userStore.token)
const currentRole = computed(() => (isGuestMode.value ? 'GUEST' : String(userStore.user?.roleCode || '').toUpperCase()))
const isAdmin = computed(() => currentRole.value === 'ADMIN')

const viewMode = ref(
  !isGuestMode.value && (props.initialTab === 'feedback' || (isAdmin.value && !props.initialConvId && props.initialTab !== 'chat'))
    ? 'feedback'
    : 'chat',
)
const streamRef = ref(null)
const composerRef = ref(null)
const sending = ref(false)
const drawerOpen = ref(false)
const drawerTab = ref('search')
const readDetail = ref(null)
const forwardDialogOpen = ref(false)
const forwardingMsg = ref(null)
const forwarding = ref(false)
const reportDialogOpen = ref(false)
const reportingMsg = ref(null)
const publishingSummary = ref(false)
const lastPublishedMsgId = ref(null)
const lastPublishedConvId = ref(null)
const summaryPinFailed = ref(false)
const summaryPublishError = ref('')

const activeConv = computed(() => chatStore.activeConversation)
const isGroup = computed(() =>
  activeConv.value?.convType === 'SCHOOL_COACH_GROUP' || activeConv.value?.convType === 'COACH_STUDENT_GROUP',
)
const isGroupOwner = computed(() => isGroup.value && activeConv.value?.memberRole === 'OWNER')
const isReadOnly = computed(() =>
  !activeConv.value || activeConv.value.status !== 'ACTIVE' || activeConv.value.membershipStatus !== 'ACTIVE',
)
const typingName = computed(() =>
  activeConv.value ? (chatStore.typingByConv[activeConv.value.id] || '') : '',
)
const headerSubtitle = computed(() => {
  const conv = activeConv.value
  if (!conv) return ''
  const school = String(conv.schoolName || '').trim()
  const title = String(conv.title || '').trim()
  if (conv.convType === 'GUEST_INQUIRY') {
    if (isGuestMode.value) return '驾校招生在线咨询'
    return conv.status !== 'ACTIVE' ? '游客咨询 · 已归档' : '游客招生咨询'
  }
  if (school && school !== title) return school
  if (conv.convType === 'SCHOOL_COACH_GROUP') return '校内教练协同群'
  if (conv.convType === 'COACH_STUDENT_GROUP') return '教练带教练车群'
  const peerRoleLabels = { SCHOOL: '所属驾校', COACH: '本校教练', STUDENT: '本校学员', GUEST: '访客咨询', ADMIN: '平台管理员' }
  return peerRoleLabels[conv.peerRole] || ''
})
const canSendEnrollInvite = computed(() =>
  currentRole.value === 'SCHOOL'
  && activeConv.value
  && !isGroup.value
  && (activeConv.value.convType === 'GUEST_INQUIRY' || activeConv.value.peerRole === 'STUDENT'),
)

watch(() => props.initialTab, (val) => {
  if (val === 'feedback' && !isGuestMode.value) {
    viewMode.value = 'feedback'
    drawerOpen.value = false
    readDetail.value = null
  }
})

watch(() => props.initialConvId, (id) => {
  if (id) {
    viewMode.value = 'chat'
    drawerOpen.value = false
    readDetail.value = null
    void chatStore.selectConversation(id).catch(() => {})
  }
})

function resetSummaryPublishState() {
  lastPublishedMsgId.value = null
  lastPublishedConvId.value = null
  summaryPinFailed.value = false
  summaryPublishError.value = ''
}

watch(() => activeConv.value?.id, () => {
  resetSummaryPublishState()
})

onDeactivated(() => {
  drawerOpen.value = false
  readDetail.value = null
  resetSummaryPublishState()
})

onMounted(async () => {
  if (!props.autoBootstrap) return
  try {
    if (isGuestMode.value) {
      if (!chatStore.guestIdentity?.guestToken) {
        await chatStore.ensureGuestSession()
      }
      await chatStore.loadConversations()
      void chatStore.connect()
    } else {
      await Promise.all([
        chatStore.loadConversations(),
        chatStore.loadContacts(),
        chatStore.refreshFeedbackUnread(),
      ])
      if (chatStore.wsStatus !== 'connected') {
        void chatStore.connect()
      }
    }
    if (props.initialConvId) {
      viewMode.value = 'chat'
      await chatStore.selectConversation(props.initialConvId).catch(() => {})
    } else if (viewMode.value === 'chat' && !chatStore.activeConversationId && chatStore.conversations.length) {
      await chatStore.selectConversation(chatStore.conversations[0].id).catch(() => {})
    }
  } catch {
    // Error toast already surfaced by request interceptor
  }
})

function handleSelectFeedback() {
  viewMode.value = 'feedback'
  drawerOpen.value = false
  readDetail.value = null
}

async function handleSelectConversation(convId) {
  viewMode.value = 'chat'
  drawerOpen.value = false
  readDetail.value = null
  try {
    await chatStore.selectConversation(convId)
  } catch {
    // Handled by interceptor
  }
}

async function handleOpenContact(contact) {
  viewMode.value = 'chat'
  drawerOpen.value = false
  readDetail.value = null
  try {
    await chatStore.openDirectConversation(contact.userId)
  } catch {
    // Handled by interceptor
  }
}

async function handleSendText({ content, mentionAll, mentionUserIds }) {
  if (!activeConv.value?.id) return
  sending.value = true
  try {
    await chatStore.sendMessage(activeConv.value.id, {
      msgType: 'TEXT',
      content,
      replyToMsgId: chatStore.activeQuoteDraft?.id || null,
      mentionAll,
      mentionUserIds,
    })
  } catch {
    // Handled by interceptor
  } finally {
    sending.value = false
  }
}

async function handleSendSticker(sticker) {
  if (!activeConv.value?.id) return
  sending.value = true
  try {
    await chatStore.sendMessage(activeConv.value.id, {
      msgType: 'STICKER',
      payload: { packCode: sticker.packCode, stickerCode: sticker.stickerCode },
      replyToMsgId: chatStore.activeQuoteDraft?.id || null,
    })
  } catch {
    // Handled by interceptor
  } finally {
    sending.value = false
  }
}

async function handleSendImage(media) {
  if (!activeConv.value?.id || !media?.fileId) return
  sending.value = true
  try {
    await chatStore.sendMessage(activeConv.value.id, {
      msgType: 'IMAGE',
      payload: { fileId: media.fileId },
      replyToMsgId: chatStore.activeQuoteDraft?.id || null,
    })
  } catch {
    // Handled by interceptor
  } finally {
    sending.value = false
  }
}

async function handleSendAudio(media) {
  if (!activeConv.value?.id || !media?.fileId) return
  sending.value = true
  try {
    await chatStore.sendMessage(activeConv.value.id, {
      msgType: 'AUDIO',
      payload: {
        fileId: media.fileId,
        durationSec: media.durationSec,
      },
      replyToMsgId: chatStore.activeQuoteDraft?.id || null,
    })
  } catch {
    // Handled by interceptor
  } finally {
    sending.value = false
  }
}

async function handleSendEnrollInvite() {
  if (!activeConv.value?.id) return
  sending.value = true
  try {
    await chatStore.sendMessage(activeConv.value.id, {
      msgType: 'CARD_ENROLL_INVITE',
      payload: {},
    })
    ElMessage.success('已发送快捷报名邀请卡')
  } catch {
    // Handled by interceptor
  } finally {
    sending.value = false
  }
}

async function handleRecall(msgId) {
  try {
    await chatStore.recallMessage(msgId)
  } catch {
    // Handled by interceptor
  }
}

async function handleToggleReaction({ msgId, emoji }) {
  try {
    await chatStore.toggleReaction(msgId, emoji)
  } catch {
    // Handled by interceptor
  }
}

async function handleToggleEssence(msgId) {
  try {
    const res = await chatStore.toggleEssence(msgId)
    if (res) {
      ElMessage.success(res.pinnedEssence ? '已设为群精华并置顶显示' : '已取消群精华置顶')
    }
  } catch {
    // Handled by interceptor
  }
}

function openForwardDialog(msg) {
  forwardingMsg.value = msg
  forwardDialogOpen.value = true
}

function openMessageReport(msg) {
  if (isGuestMode.value || !msg?.id) return
  reportingMsg.value = msg
  reportDialogOpen.value = true
}

async function handleConfirmForward(targetIds) {
  if (!forwardingMsg.value?.id) return
  forwarding.value = true
  try {
    await chatStore.forwardMessage(forwardingMsg.value.id, targetIds)
    forwardDialogOpen.value = false
    ElMessage.success(`已转发至 ${targetIds.length} 个会话`)
  } catch {
    // Handled by interceptor
  } finally {
    forwarding.value = false
  }
}

async function handleViewReadDetails(msgId) {
  try {
    readDetail.value = await chatGroupReadDetails(msgId)
    openDrawer('read')
  } catch {
    // Handled by interceptor
  }
}

function openDrawer(tab) {
  drawerTab.value = tab
  drawerOpen.value = true
}

async function handleLocateMessage(msgId) {
  await streamRef.value?.jumpToMessage(msgId)
}

async function handleSaveAnnouncement(text) {
  if (!activeConv.value?.id) return
  try {
    await chatStore.updateAnnouncement(activeConv.value.id, text)
    ElMessage.success('群公告已更新并通知全员')
  } catch {
    // Handled by interceptor
  }
}

function handleFillSummaryDraft(text) {
  if (!text) return
  composerRef.value?.setDraft?.(text)
}

async function handlePublishGroupSummary({ content, pinAsEssence = false } = {}) {
  if (publishingSummary.value || isReadOnly.value) return
  const targetConvId = activeConv.value?.id
  const trimmed = String(content || '').trim()
  if (!targetConvId || !trimmed) return

  publishingSummary.value = true
  summaryPinFailed.value = false
  summaryPublishError.value = ''
  try {
    const sent = await chatStore.sendMessage(targetConvId, {
      msgType: 'TEXT',
      content: trimmed,
    })
    if (!pinAsEssence) {
      resetSummaryPublishState()
      ElMessage.success('群总结已发送到群聊')
      return
    }
    const sentMsgId = sent?.id ?? null
    if (!sentMsgId) {
      ElMessage.warning('群总结已发送，但未返回消息编号，请右键手动设为群精华')
      return
    }
    if (activeConv.value?.id === targetConvId) {
      lastPublishedMsgId.value = sentMsgId
      lastPublishedConvId.value = targetConvId
    }
    try {
      await chatStore.toggleEssence(sentMsgId, { silentError: true })
      if (activeConv.value?.id === targetConvId) {
        resetSummaryPublishState()
      }
      ElMessage.success('群总结已发送到群并设为群精华')
    } catch (pinErr) {
      if (activeConv.value?.id === targetConvId) {
        summaryPinFailed.value = true
        summaryPublishError.value = pinErr?.displayMessage || pinErr?.message || '设为群精华失败，请检查群精华上限（5 条）'
      }
      ElMessage.warning('群总结已发送到群聊，但设为群精华失败，可点击「重试设为群精华」')
    }
  } catch {
    // Step 1 send error already surfaced by interceptor
  } finally {
    publishingSummary.value = false
  }
}

async function handleRetryPinGroupSummary() {
  if (publishingSummary.value || isReadOnly.value) return
  const targetMsgId = lastPublishedMsgId.value
  const targetConvId = activeConv.value?.id
  if (!targetMsgId || !targetConvId || lastPublishedConvId.value !== targetConvId) return

  publishingSummary.value = true
  summaryPublishError.value = ''
  try {
    await chatStore.toggleEssence(targetMsgId, { silentError: true })
    if (activeConv.value?.id === targetConvId) {
      resetSummaryPublishState()
    }
    ElMessage.success('已将该群总结设为群精华')
  } catch (pinErr) {
    if (activeConv.value?.id === targetConvId) {
      summaryPinFailed.value = true
      summaryPublishError.value = pinErr?.displayMessage || pinErr?.message || '重试设为群精华失败，请先取消旧精华后再试'
    }
    ElMessage.warning('重试设为群精华失败，请先取消旧精华后再试')
  } finally {
    publishingSummary.value = false
  }
}

async function togglePin() {
  if (!activeConv.value?.id) return
  const nextPinned = !activeConv.value.pinned
  try {
    await chatStore.updateSettings(activeConv.value.id, { pinned: nextPinned })
    ElMessage.success(nextPinned ? '已置顶会话' : '已取消置顶')
  } catch {
    // Handled by interceptor
  }
}

async function toggleMute() {
  if (!activeConv.value?.id) return
  const nextMuted = !activeConv.value.muted
  try {
    await chatStore.updateSettings(activeConv.value.id, { muted: nextMuted })
    ElMessage.success(nextMuted ? '已开启免打扰' : '已关闭免打扰')
  } catch {
    // Handled by interceptor
  }
}

function handleAcceptEnrollInvite(payload) {
  const schoolId = payload?.schoolId
  if (!userStore.token) {
    router.push({ name: 'Register', query: schoolId ? { enrollSchoolId: String(schoolId) } : {} })
  } else {
    router.push({ path: '/', query: schoolId ? { enrollSchoolId: String(schoolId) } : {}, hash: '#enroll' })
  }
}
</script>

<style>
.chat-scroller {
  --scrollbar-thumb: rgba(100, 116, 139, 0.45);
  --scrollbar-track: transparent;
  scrollbar-width: thin;
  scrollbar-color: var(--scrollbar-thumb) var(--scrollbar-track);
}
@supports not (scrollbar-color: auto) {
  .chat-scroller {
    scrollbar-width: auto;
  }
  .chat-scroller::-webkit-scrollbar {
    width: 6px;
    height: 6px;
  }
  .chat-scroller::-webkit-scrollbar-thumb {
    background: var(--scrollbar-thumb);
    border-radius: 9999px;
  }
  .chat-scroller::-webkit-scrollbar-track {
    background: var(--scrollbar-track);
  }
}
</style>

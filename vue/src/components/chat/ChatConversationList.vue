<template>
  <aside
    class="chat-sidebar flex flex-col shrink-0 border-r border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-sidebar,#f8fafc)] h-full min-h-0"
    :class="compact ? 'w-[196px]' : 'w-[220px] xl:w-[236px] 2xl:w-[268px]'"
    aria-label="聊天会话列表"
  >
    <!-- Search & New Chat Header -->
    <div class="p-3 border-b border-[var(--ws-border,#e2e8f0)] space-y-2 shrink-0">
      <div class="flex items-center gap-1.5">
        <input
          v-model="keyword"
          type="search"
          placeholder="搜索会话或联系人..."
          aria-label="搜索会话或联系人"
          class="flex-1 min-w-0 h-8 rounded-lg border border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface,#ffffff)] px-2.5 text-xs outline-none focus-visible:ring-2 focus-visible:ring-blue-500"
        />
        <button
          v-if="showContactsButton"
          type="button"
          class="size-8 shrink-0 rounded-lg border border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface,#ffffff)] hover:bg-blue-50 hover:text-blue-600 grid place-items-center text-sm font-bold cursor-pointer"
          title="发起新会话"
          aria-label="发起新会话"
          data-testid="chat-new-contact-btn"
          @click="showContacts = !showContacts"
        >
          {{ showContacts ? '✕' : '+' }}
        </button>
      </div>

      <div v-if="!compact && !showContacts && (!isAdmin || conversations.length > 0)" class="flex items-center gap-1">
        <button
          v-for="tab in filterTabs"
          :key="tab.code"
          type="button"
          class="flex-1 py-1 rounded-md text-[11px] font-medium transition-colors cursor-pointer"
          :class="filterMode === tab.code
            ? 'bg-blue-600 text-white'
            : 'text-slate-600 dark:text-slate-300 hover:bg-slate-200/60 dark:hover:bg-slate-800'"
          @click="filterMode = tab.code"
        >{{ tab.label }}</button>
      </div>
    </div>

    <!-- Contacts Quick Picker Drawer -->
    <div v-if="showContacts" class="flex-1 min-h-0 overflow-y-auto p-2 space-y-1 chat-scroller">
      <div class="px-2 py-1 text-[11px] font-semibold text-slate-400">可发起对话的联系人</div>
      <button
        v-for="ct in filteredContacts"
        :key="ct.userId"
        type="button"
        class="w-full flex items-center gap-2.5 rounded-xl px-2.5 py-2 text-left hover:bg-[var(--ws-surface,#ffffff)] transition-colors cursor-pointer"
        @click="pickContact(ct)"
      >
        <div class="relative size-8 shrink-0 rounded-full bg-blue-100 text-blue-700 grid place-items-center text-xs font-bold">
          {{ (ct.displayName || '用').slice(0, 1) }}
          <span
            v-if="ct.online"
            class="absolute -bottom-0.5 -right-0.5 size-2.5 rounded-full bg-emerald-500 ring-2 ring-white"
            aria-label="在线"
          />
        </div>
        <div class="min-w-0 flex-1">
          <div class="flex items-center gap-1.5">
            <span class="text-xs font-semibold truncate">{{ ct.displayName }}</span>
            <span class="rounded px-1 py-0.5 text-[10px] bg-slate-100 dark:bg-slate-800 text-slate-500">{{ ct.relationTag }}</span>
          </div>
          <div class="text-[11px] text-slate-400 truncate">{{ ct.schoolName || roleLabel(ct.roleCode) }}</div>
        </div>
      </button>
      <div v-if="!filteredContacts.length" class="py-8 text-center text-xs text-slate-400">
        暂无匹配的可联系对象
      </div>
    </div>

    <!-- Conversation List -->
    <div v-else class="flex-1 min-h-0 overflow-y-auto p-2 space-y-1 chat-scroller">
      <!-- Pinned Platform Service Notification / Admin Feedback Inbox -->
      <button
        v-if="showFeedbackCard"
        type="button"
        data-testid="chat-feedback-entry"
        class="w-full flex items-center gap-2.5 rounded-xl px-2.5 py-2.5 text-left transition-colors cursor-pointer border"
        :class="feedbackActive
          ? 'bg-blue-50 dark:bg-blue-950/40 border-blue-200 dark:border-blue-800'
          : 'bg-[var(--ws-surface,#ffffff)]/80 border-[var(--ws-border,#e2e8f0)]/70 hover:bg-[var(--ws-surface,#ffffff)]'"
        @click="$emit('select-feedback')"
      >
        <div class="size-9 shrink-0 rounded-xl bg-gradient-to-br from-blue-600 to-indigo-600 text-white grid place-items-center text-base">
          🔔
        </div>
        <div class="min-w-0 flex-1">
          <div class="flex items-center justify-between gap-1">
            <span class="text-xs font-bold truncate">{{ isAdmin ? '平台反馈收件箱' : '平台服务通知' }}</span>
            <span
              v-if="feedbackUnreadCount > 0"
              class="min-w-5 h-5 px-1.5 rounded-full bg-rose-500 text-white text-[10px] font-bold grid place-items-center"
            >{{ feedbackUnreadCount > 99 ? '99+' : feedbackUnreadCount }}</span>
          </div>
          <p class="text-[11px] text-slate-500 truncate mt-0.5">
            {{ isAdmin ? '处理学员、教练与驾校反馈通知' : '向平台提交个人化反馈与查收官方回复' }}
          </p>
        </div>
      </button>

      <!-- Chat Conversations -->
      <button
        v-for="conv in filteredConversations"
        :key="conv.id"
        type="button"
        :data-testid="`conv-item-${conv.id}`"
        class="w-full flex items-center gap-2.5 rounded-xl px-2.5 py-2 text-left transition-colors cursor-pointer relative"
        :class="!feedbackActive && activeId === conv.id
          ? 'bg-blue-50/90 dark:bg-blue-950/40 ring-1 ring-blue-200 dark:ring-blue-800'
          : 'hover:bg-[var(--ws-surface,#ffffff)]/90'"
        @click="$emit('select-conversation', conv.id)"
      >
        <div
          class="relative size-9 shrink-0 rounded-xl grid place-items-center text-xs font-bold"
          :class="isArchived(conv)
            ? 'bg-slate-200/80 text-slate-500 dark:bg-slate-800 dark:text-slate-400'
            : isGroup(conv.convType)
              ? 'bg-emerald-100 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300'
              : 'bg-blue-100 text-blue-700 dark:bg-blue-950/60 dark:text-blue-300'"
        >
          {{ isGroup(conv.convType) ? '群' : (conv.title || '聊').slice(0, 1) }}
          <span
            v-if="!isGroup(conv.convType) && !isArchived(conv) && conv.online"
            class="absolute -bottom-0.5 -right-0.5 size-2.5 rounded-full bg-emerald-500 ring-2 ring-white"
            aria-label="在线"
          />
        </div>

        <div class="min-w-0 flex-1">
          <div class="flex items-center justify-between gap-1">
            <div class="flex items-center gap-1 min-w-0">
              <span v-if="conv.pinned" class="text-[10px] shrink-0" title="置顶">📌</span>
              <span class="text-xs font-semibold truncate" :class="isArchived(conv) ? 'text-slate-500 dark:text-slate-400' : ''">{{ conv.title }}</span>
              <span
                v-if="isArchived(conv)"
                data-testid="conv-archived-tag"
                class="shrink-0 rounded bg-slate-200/80 dark:bg-slate-800 px-1 py-0.5 text-[9.5px] font-medium text-slate-500 dark:text-slate-400"
              >已归档</span>
              <span v-if="conv.muted" class="text-[10px] text-slate-400 shrink-0" title="已免打扰" aria-label="已免打扰">🔕</span>
            </div>
            <span class="text-[10px] text-slate-400 shrink-0">{{ formatTime(conv.lastMsgTime) }}</span>
          </div>

          <div class="flex items-center justify-between gap-1 mt-0.5">
            <p class="text-[11px] text-slate-500 truncate flex-1">
              <span
                v-if="conv.mentionUnreadCount > 0"
                class="text-rose-600 font-semibold mr-1"
                data-testid="conv-mention-badge"
              >[有人@我]</span>
              <span v-else-if="isArchived(conv)" class="text-amber-600 mr-1">[只读]</span>
              {{ conv.lastMsgPreview || '点击开始对话' }}
            </p>
            <span
              v-if="conv.unreadCount > 0"
              class="min-w-4 h-4 px-1 rounded-full text-[10px] font-bold grid place-items-center shrink-0"
              :class="conv.muted ? 'bg-slate-300 text-slate-700' : 'bg-rose-500 text-white'"
            >{{ conv.unreadCount > 99 ? '99+' : conv.unreadCount }}</span>
          </div>
        </div>
      </button>

      <div v-if="!filteredConversations.length && !loading" class="py-10 px-3 text-center text-xs text-slate-400 leading-relaxed">
        <template v-if="isAdmin && !showContactsButton">
          管理员主要通过上方「平台反馈收件箱」处理各方通知反馈
        </template>
        <template v-else>
          暂无会话{{ showContactsButton ? '，点右上角 + 发起新对话' : '' }}
        </template>
      </div>
    </div>
  </aside>
</template>

<script setup>
import { computed, ref } from 'vue'

const props = defineProps({
  conversations: { type: Array, default: () => [] },
  contacts: { type: Array, default: () => [] },
  activeId: { type: Number, default: null },
  feedbackActive: { type: Boolean, default: false },
  feedbackUnreadCount: { type: Number, default: 0 },
  showFeedbackEntry: { type: Boolean, default: true },
  showContactsButton: { type: Boolean, default: true },
  isAdmin: { type: Boolean, default: false },
  compact: { type: Boolean, default: false },
  loading: { type: Boolean, default: false },
})

const emit = defineEmits(['select-conversation', 'select-feedback', 'open-contact'])

const keyword = ref('')
const filterMode = ref('ALL')
const showContacts = ref(false)

const filterTabs = [
  { code: 'ALL', label: '全部' },
  { code: 'UNREAD', label: '未读' },
  { code: 'GROUP', label: '业务群' },
]

function isGroup(type) {
  return type === 'SCHOOL_COACH_GROUP' || type === 'COACH_STUDENT_GROUP'
}

function isArchived(conv) {
  if (!conv) return false
  return conv.status !== 'ACTIVE' || conv.membershipStatus === 'READ_ONLY_LEFT'
}

const showFeedbackCard = computed(() => {
  if (!props.showFeedbackEntry) return false
  if (filterMode.value === 'GROUP') return false
  if (filterMode.value === 'UNREAD') return props.feedbackUnreadCount > 0
  return true
})

const filteredConversations = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return props.conversations.filter((c) => {
    if (filterMode.value === 'UNREAD' && !(c.unreadCount > 0)) return false
    if (filterMode.value === 'GROUP' && !isGroup(c.convType)) return false
    if (kw) {
      const hay = `${c.title || ''} ${c.lastMsgPreview || ''} ${c.schoolName || ''}`.toLowerCase()
      return hay.includes(kw)
    }
    return true
  })
})

const filteredContacts = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  return props.contacts.filter((ct) => {
    if (!kw) return true
    return `${ct.displayName || ''} ${ct.schoolName || ''} ${ct.relationTag || ''}`.toLowerCase().includes(kw)
  })
})

function pickContact(ct) {
  showContacts.value = false
  emit('open-contact', ct)
}

function roleLabel(role) {
  return { ADMIN: '管理员', SCHOOL: '驾校', COACH: '教练', STUDENT: '学员', GUEST: '访客' }[role] || role || ''
}

function formatTime(raw) {
  if (!raw) return ''
  const str = String(raw).replace('T', ' ')
  return str.length >= 16 ? str.slice(11, 16) : str
}
</script>

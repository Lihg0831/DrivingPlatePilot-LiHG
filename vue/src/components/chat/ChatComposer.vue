<template>
  <div class="border-t border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface,#ffffff)] shrink-0 relative">
    <!-- Read-only Banner -->
    <div
      v-if="readOnly"
      class="px-4 py-3 text-center text-xs text-amber-700 dark:text-amber-300 bg-amber-50/70 dark:bg-amber-950/30"
    >
      该会话已转为只读归档，可随时翻看历史记录，暂不可发送新消息。
    </div>

    <template v-else>
      <!-- Active Quote Preview Strip -->
      <div
        v-if="quoteDraft"
        data-testid="composer-quote-bar"
        class="px-3.5 py-2 bg-blue-50/80 dark:bg-blue-950/35 border-b border-blue-100 dark:border-blue-900/50 flex items-center justify-between gap-2 text-xs"
      >
        <div class="min-w-0 flex-1 truncate text-slate-700 dark:text-slate-200">
          <span class="font-semibold text-blue-700 dark:text-blue-300">↩ 正在引用 {{ quoteDraft.senderName }}：</span>
          <span>{{ quoteDraft.content || `[${quoteDraft.msgType}]` }}</span>
        </div>
        <button
          type="button"
          class="shrink-0 text-slate-400 hover:text-slate-700 cursor-pointer px-1"
          aria-label="取消引用"
          @click="$emit('clear-quote')"
        >✕</button>
      </div>

      <!-- Dual-Perspective Context Suggestions Strip -->
      <div
        v-if="suggestions?.suggestions?.length && !aiDraftOpen"
        data-testid="chat-suggestions-bar"
        class="px-3 py-1.5 border-b border-[var(--ws-border,#e2e8f0)]/60 flex items-center justify-between gap-2"
      >
        <div class="flex flex-nowrap items-center gap-1.5 min-w-0 flex-1 overflow-x-auto chat-scroller pb-0.5">
          <span class="shrink-0 text-[11px] font-semibold text-blue-600 dark:text-blue-400">
            {{ suggestionPrefix }}
          </span>
          <button
            v-for="(text, idx) in suggestions.suggestions"
            :key="`sug-${idx}`"
            type="button"
            :data-testid="`suggestion-pill-${idx}`"
            class="shrink-0 max-w-[260px] truncate text-left rounded-full border border-blue-200 dark:border-blue-800 bg-blue-50/60 dark:bg-blue-950/40 hover:bg-blue-100 dark:hover:bg-blue-900/50 px-2.5 py-0.5 text-[11.5px] leading-snug text-blue-800 dark:text-blue-200 transition-colors cursor-pointer"
            :title="text"
            @click="applySuggestion(text)"
          >
            {{ text }}
          </button>
        </div>
        <button
          type="button"
          data-testid="suggestions-refresh-btn"
          class="shrink-0 text-[11px] text-slate-400 hover:text-blue-600 px-1.5 py-0.5 rounded-md hover:bg-slate-100 dark:hover:bg-slate-800 cursor-pointer"
          :disabled="suggestionsLoading"
          title="换一批建议"
          aria-label="换一批建议"
          @click="$emit('refresh-suggestions')"
        >↻</button>
      </div>

      <!-- Popover: Emoji & Stickers (Teleported to escape overflow:hidden drawers) -->
      <Teleport v-if="showEmojiPicker && canTeleport" to="body">
        <div
          ref="emojiPopoverRef"
          data-ws-portal=""
          class="fixed z-[2600]"
          :style="emojiPopoverStyle"
        >
          <ChatEmojiStickerPopover
            @select-emoji="insertEmoji"
            @select-sticker="sendSticker"
          />
        </div>
      </Teleport>
      <div v-else-if="showEmojiPicker" ref="emojiPopoverRef" class="absolute bottom-full left-3 mb-2 z-30">
        <ChatEmojiStickerPopover
          @select-emoji="insertEmoji"
          @select-sticker="sendSticker"
        />
      </div>

      <!-- Popover: @Mention Picker (Group Only) -->
      <div
        v-if="showMentionPicker && isGroup"
        ref="mentionPopoverRef"
        data-testid="composer-mention-popover"
        class="absolute bottom-full left-12 mb-2 z-30 w-56 max-h-52 overflow-y-auto rounded-xl border border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface,#ffffff)] shadow-xl p-1.5 space-y-0.5 chat-scroller"
      >
        <button
          v-if="isGroupOwner"
          type="button"
          class="w-full text-left px-2.5 py-1.5 rounded-lg hover:bg-blue-50 dark:hover:bg-slate-800 text-xs font-semibold text-rose-600 cursor-pointer"
          @click="selectMentionAll"
        >@所有人（全体活跃成员）</button>
        <button
          v-for="m in mentionableMembers"
          :key="m.userId"
          type="button"
          class="w-full flex items-center justify-between px-2.5 py-1.5 rounded-lg hover:bg-blue-50 dark:hover:bg-slate-800 text-xs cursor-pointer"
          @click="selectMentionMember(m)"
        >
          <span class="truncate">@{{ m.displayName }}</span>
          <span class="text-[10px] text-slate-400">{{ m.memberRole === 'OWNER' ? '群主' : '成员' }}</span>
        </button>
        <div v-if="!isGroupOwner && !mentionableMembers.length" class="px-2.5 py-2 text-center text-[11px] text-slate-400">
          暂无可 @ 的其他成员
        </div>
      </div>

      <!-- AI Reply Draft Preview Strip (#8A, strictly role="region", never role="dialog") -->
      <div
        v-if="aiDraftOpen"
        role="region"
        aria-label="AI 拟答复草稿"
        data-testid="composer-ai-draft-panel"
        class="px-3.5 py-2.5 bg-indigo-50/75 dark:bg-indigo-950/35 border-b border-indigo-200/80 dark:border-indigo-900/60 space-y-2 text-xs max-h-[175px] overflow-y-auto chat-scroller"
      >
        <div class="flex flex-wrap items-center justify-between gap-2">
          <div class="flex flex-wrap items-center gap-1.5">
            <span class="font-semibold text-indigo-700 dark:text-indigo-300">✨ AI 专业答复草稿</span>
            <span
              v-if="aiDraftResult?.contextMode"
              class="rounded-full bg-white/80 dark:bg-slate-900/70 border border-indigo-200 dark:border-indigo-800 px-2 py-0.5 text-[10.5px] text-indigo-700 dark:text-indigo-300"
            >
              {{ aiContextModeLabel(aiDraftResult.contextMode) }}
            </span>
            <span
              v-if="aiDraftResult?.source"
              class="text-[10.5px] text-slate-500 dark:text-slate-400"
            >
              {{ aiDraftResult.source === 'LLM' ? 'AI 生成' : '标准话术' }}
            </span>
          </div>

          <div class="flex items-center gap-1">
            <button
              v-for="t in AI_DRAFT_TONES"
              :key="t.value"
              type="button"
              :data-testid="`composer-ai-tone-${t.value}`"
              :disabled="aiDraftLoading"
              class="rounded-md border px-2 py-0.5 text-[11px] font-medium transition-colors cursor-pointer disabled:opacity-50"
              :class="aiDraftTone === t.value
                ? 'border-indigo-600 bg-indigo-600 text-white'
                : 'border-indigo-200 dark:border-indigo-800 bg-white/80 dark:bg-slate-900 text-slate-600 dark:text-slate-300 hover:border-indigo-400'"
              @click="selectAiDraftTone(t.value)"
            >
              {{ t.label }}
            </button>
            <button
              type="button"
              data-testid="composer-ai-draft-close"
              aria-label="关闭 AI 拟答复草稿"
              class="ml-1 px-1 text-slate-400 hover:text-slate-700 dark:hover:text-slate-200 cursor-pointer"
              @click="closeAiDraft"
            >✕</button>
          </div>
        </div>

        <div v-if="aiDraftLoading" data-testid="composer-ai-draft-loading" class="text-slate-500 dark:text-slate-400 py-1">
          正在结合上下文与合规信息拟定专业答复…
        </div>

        <div v-else-if="aiDraftError" data-testid="composer-ai-draft-error" class="flex items-center justify-between gap-2 text-rose-600 dark:text-rose-400">
          <span>{{ aiDraftError }}</span>
          <button
            type="button"
            data-testid="composer-ai-draft-retry"
            class="shrink-0 rounded-md border border-rose-300 dark:border-rose-800 px-2 py-0.5 text-[11px] hover:bg-rose-50 dark:hover:bg-rose-950/40 cursor-pointer"
            @click="fetchAiDraft"
          >重试</button>
        </div>

        <template v-else-if="aiDraftResult">
          <p
            data-testid="composer-ai-draft-text"
            class="rounded-lg border border-indigo-200/70 dark:border-indigo-800/60 bg-white dark:bg-slate-900/80 p-2.5 text-[12.5px] leading-relaxed text-slate-800 dark:text-slate-100 whitespace-pre-wrap"
          >
            {{ aiDraftResult.draftText }}
          </p>

          <div
            v-if="(aiDraftResult.referencedFacts || []).length || (aiDraftResult.ragEvidence || []).length"
            data-testid="composer-ai-draft-facts"
            class="flex flex-wrap items-center gap-1.5 text-[10.5px]"
          >
            <span class="text-slate-500 dark:text-slate-400">参考依据：</span>
            <span
              v-for="(fact, idx) in aiDraftResult.referencedFacts || []"
              :key="`f-${idx}`"
              class="rounded-full bg-white dark:bg-slate-900 border border-indigo-200/80 dark:border-indigo-800 px-2 py-0.5 text-slate-600 dark:text-slate-300"
            >{{ fact }}</span>
            <span
              v-for="(doc, idx) in aiDraftResult.ragEvidence || []"
              :key="`r-${idx}`"
              class="rounded-full bg-blue-50 dark:bg-blue-950/50 border border-blue-200 dark:border-blue-800 px-2 py-0.5 text-blue-700 dark:text-blue-300"
            >📚 {{ doc }}</span>
          </div>

          <div class="flex items-center justify-end gap-2">
            <button
              type="button"
              data-testid="composer-ai-draft-regenerate"
              class="rounded-lg border border-indigo-200 dark:border-indigo-800 bg-white dark:bg-slate-900 px-2.5 py-1 text-[11.5px] font-medium text-indigo-700 dark:text-indigo-300 hover:bg-indigo-50 dark:hover:bg-indigo-950/40 cursor-pointer"
              @click="fetchAiDraft"
            >换一版</button>
            <button
              type="button"
              data-testid="composer-ai-draft-apply"
              class="rounded-lg bg-indigo-600 hover:bg-indigo-700 px-3 py-1 text-[11.5px] font-semibold text-white cursor-pointer"
              @click="applyAiDraft"
            >填入输入框</button>
          </div>
        </template>
      </div>

      <!-- Toolbar -->
      <div ref="toolbarRef" class="px-3 pt-2 flex items-center justify-between gap-2">
        <div class="flex flex-wrap items-center gap-1">
          <button
            ref="emojiBtnRef"
            type="button"
            data-testid="composer-emoji-btn"
            class="min-w-7 min-h-7 px-2 rounded-lg hover:bg-slate-100 dark:hover:bg-slate-800 text-xs flex items-center gap-1 cursor-pointer"
            :aria-expanded="showEmojiPicker"
            @click="toggleEmojiPicker"
          >
            <span>😊</span>
            <span class="hidden sm:inline text-slate-600 dark:text-slate-300">表情/驾考包</span>
          </button>

          <button
            v-if="isGroup"
            type="button"
            data-testid="composer-mention-btn"
            class="min-w-7 min-h-7 px-2 rounded-lg hover:bg-slate-100 dark:hover:bg-slate-800 text-xs text-slate-600 dark:text-slate-300 cursor-pointer"
            @click="showMentionPicker = !showMentionPicker; showEmojiPicker = false"
          >@提及</button>

          <button
            v-if="canUseAiReplyDraft"
            type="button"
            data-testid="composer-ai-draft-btn"
            class="min-w-7 min-h-7 px-2 rounded-lg bg-blue-50 hover:bg-blue-100 text-blue-700 dark:bg-blue-950/50 dark:hover:bg-blue-900/60 dark:text-blue-300 text-xs font-medium cursor-pointer"
            :aria-expanded="aiDraftOpen"
            @click="openAndFetchAiDraft"
          >✨ AI 拟答复</button>

          <button
            v-if="canSendEnrollInvite"
            type="button"
            data-testid="composer-enroll-invite-btn"
            class="min-w-7 min-h-7 px-2 rounded-lg bg-indigo-50 hover:bg-indigo-100 text-indigo-700 dark:bg-indigo-950/50 dark:text-indigo-300 text-xs font-medium cursor-pointer"
            @click="$emit('send-enroll-invite')"
          >✨ 发报名邀请卡</button>
        </div>

        <div v-if="mentionAll || selectedMentionIds.length" class="flex items-center gap-1 text-[11px] text-blue-600">
          <span v-if="mentionAll">@所有人</span>
          <span v-else>已 @ {{ selectedMentionIds.length }} 人</span>
          <button type="button" class="text-slate-400 hover:text-slate-700 cursor-pointer" @click="clearMentions">清除</button>
        </div>
      </div>

      <!-- Textarea + Send Button -->
      <div class="p-3 pt-1.5 flex items-end gap-2">
        <textarea
          ref="textareaRef"
          v-model="draft"
          data-testid="chat-composer-input"
          rows="2"
          placeholder="输入消息... Enter 发送，Shift + Enter 换行"
          aria-label="输入消息"
          class="flex-1 resize-none rounded-xl border border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface-muted,#f8fafc)] px-3 py-2 text-[13.5px] leading-relaxed outline-none focus-visible:ring-2 focus-visible:ring-blue-500"
          @input="handleInput"
          @keydown="handleKeydown"
        />
        <button
          type="button"
          data-testid="chat-send-btn"
          class="h-10 px-4 rounded-xl bg-blue-600 hover:bg-blue-700 text-white text-xs font-semibold disabled:opacity-50 transition-colors cursor-pointer shrink-0"
          :disabled="!draft.trim() || sending"
          @click="submitText"
        >
          {{ sending ? '发送中' : '发送' }}
        </button>
      </div>
    </template>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import ChatEmojiStickerPopover from './ChatEmojiStickerPopover.vue'

const props = defineProps({
  conversationId: { type: [Number, String], default: null },
  isGuest: { type: Boolean, default: false },
  readOnly: { type: Boolean, default: false },
  sending: { type: Boolean, default: false },
  isGroup: { type: Boolean, default: false },
  isGroupOwner: { type: Boolean, default: false },
  canSendEnrollInvite: { type: Boolean, default: false },
  currentUserId: { type: [Number, String], default: null },
  userRole: { type: String, default: 'GUEST' },
  members: { type: Array, default: () => [] },
  quoteDraft: { type: Object, default: null },
  suggestions: { type: Object, default: () => ({ perspective: 'ASKER', suggestions: [] }) },
  suggestionsLoading: { type: Boolean, default: false },
})

const AI_DRAFT_TONES = Object.freeze([
  { value: 'PROFESSIONAL', label: '专业热情' },
  { value: 'CONCISE', label: '简洁高效' },
  { value: 'WARM', label: '温和安抚' },
])

const emit = defineEmits([
  'send-text',
  'send-sticker',
  'send-enroll-invite',
  'clear-quote',
  'refresh-suggestions',
  'typing',
])

const draft = ref('')
const textareaRef = ref(null)
const emojiBtnRef = ref(null)
const emojiPopoverRef = ref(null)
const mentionPopoverRef = ref(null)
const toolbarRef = ref(null)
const showEmojiPicker = ref(false)
const showMentionPicker = ref(false)
const emojiPopoverStyle = ref({})
const canTeleport = typeof document !== 'undefined' && !!document.body

function updateEmojiPopoverPosition() {
  if (typeof window === 'undefined' || !emojiBtnRef.value) return
  const rect = emojiBtnRef.value.getBoundingClientRect()
  const popoverW = 336
  const popoverH = 300
  const margin = 12
  const vw = window.innerWidth || 1280
  const vh = window.innerHeight || 800
  const left = Math.max(margin, Math.min(rect.left, vw - popoverW - margin))
  const spaceAbove = rect.top - margin
  if (spaceAbove >= popoverH || spaceAbove >= vh - rect.bottom) {
    const bottom = Math.max(margin, vh - rect.top + 8)
    emojiPopoverStyle.value = { left: `${Math.round(left)}px`, bottom: `${Math.round(bottom)}px` }
  } else {
    const top = Math.min(vh - popoverH - margin, rect.bottom + 8)
    emojiPopoverStyle.value = { left: `${Math.round(left)}px`, top: `${Math.round(Math.max(margin, top))}px` }
  }
}

function toggleEmojiPicker() {
  showMentionPicker.value = false
  showEmojiPicker.value = !showEmojiPicker.value
  if (showEmojiPicker.value) {
    updateEmojiPopoverPosition()
  }
}
const mentionAll = ref(false)
const selectedMentionIds = ref([])
const aiDraftOpen = ref(false)
const aiDraftTone = ref('PROFESSIONAL')
const aiDraftLoading = ref(false)
const aiDraftError = ref('')
const aiDraftResult = ref(null)
let aiDraftSeq = 0
let disposed = false
let lastTypingSentAt = 0

const canUseAiReplyDraft = computed(() =>
  !props.readOnly
  && !props.isGuest
  && (props.userRole === 'SCHOOL' || props.userRole === 'COACH'),
)

function aiContextModeLabel(mode) {
  return {
    INTERNAL_COLLAB: '校内协同',
    SCHOOL_EXTERNAL: '对外招生咨询',
    COACH_STUDENT: '带教沟通',
  }[mode] || ''
}

function closeAiDraft() {
  aiDraftSeq += 1
  aiDraftOpen.value = false
  aiDraftLoading.value = false
  aiDraftError.value = ''
  aiDraftResult.value = null
}

async function fetchAiDraft() {
  if (!canUseAiReplyDraft.value || props.conversationId == null) return
  const convId = props.conversationId
  const seq = ++aiDraftSeq
  aiDraftOpen.value = true
  aiDraftLoading.value = true
  aiDraftError.value = ''

  try {
    // Dynamic import avoids pulling request.js -> vue-router during top-level test module load
    const { chatAiReplyDraft } = await import('@/api/copilot')
    const payload = { tone: aiDraftTone.value }
    if (props.quoteDraft?.id) {
      payload.replyToMsgId = props.quoteDraft.id
    }
    const res = await chatAiReplyDraft(convId, payload, { silentError: true })
    if (disposed || seq !== aiDraftSeq || props.conversationId !== convId || props.readOnly) return
    aiDraftResult.value = res && typeof res === 'object' ? res : null
  } catch (err) {
    if (disposed || seq !== aiDraftSeq || props.conversationId !== convId || props.readOnly) return
    aiDraftError.value = err?.displayMessage || err?.message || 'AI 拟答复暂不可用，请稍后重试'
  } finally {
    if (!disposed && seq === aiDraftSeq) {
      aiDraftLoading.value = false
    }
  }
}

function openAndFetchAiDraft() {
  closePopovers()
  void fetchAiDraft()
}

function selectAiDraftTone(nextTone) {
  if (aiDraftTone.value === nextTone && aiDraftResult.value) return
  aiDraftTone.value = nextTone
  void fetchAiDraft()
}

function setDraft(text) {
  draft.value = String(text ?? '')
  textareaRef.value?.focus?.()
}

function applyAiDraft() {
  if (!aiDraftResult.value?.draftText) return
  setDraft(aiDraftResult.value.draftText)
  closeAiDraft()
}

const mentionableMembers = computed(() => {
  if (props.currentUserId == null || props.currentUserId === '') return props.members
  const selfId = String(props.currentUserId)
  return props.members.filter((m) => String(m?.userId ?? '') !== selfId)
})

const suggestionPrefix = computed(() => {
  const p = props.suggestions?.perspective
  if (p === 'RESPONDER') return '✨ 快捷回复：'
  if (props.isGroup) {
    if (props.isGroupOwner || props.userRole === 'SCHOOL' || props.userRole === 'COACH') {
      return '✨ 快捷回复：'
    }
    return '✨ 群聊建议：'
  }
  return '✨ 建议问：'
})

function closePopovers() {
  showEmojiPicker.value = false
  showMentionPicker.value = false
}

function handleGlobalPointerDown(event) {
  if (!showEmojiPicker.value && !showMentionPicker.value) return
  const target = event.target
  if (emojiPopoverRef.value?.contains?.(target)) return
  if (mentionPopoverRef.value?.contains?.(target)) return
  if (toolbarRef.value?.contains?.(target)) return
  closePopovers()
}

function handleGlobalKeydown(event) {
  if (!showEmojiPicker.value && !showMentionPicker.value) return
  if (event.key === 'Escape') {
    event.preventDefault()
    closePopovers()
  }
}

function attachPopoverListeners() {
  if (typeof window === 'undefined') return
  window.addEventListener('pointerdown', handleGlobalPointerDown, true)
  window.addEventListener('keydown', handleGlobalKeydown)
}

function detachPopoverListeners() {
  if (typeof window === 'undefined') return
  window.removeEventListener('pointerdown', handleGlobalPointerDown, true)
  window.removeEventListener('keydown', handleGlobalKeydown)
}

watch(
  () => showEmojiPicker.value || showMentionPicker.value,
  (anyOpen) => {
    if (anyOpen) attachPopoverListeners()
    else detachPopoverListeners()
  },
)

watch(
  [() => props.conversationId, () => props.readOnly],
  () => {
    closeAiDraft()
  },
)

onBeforeUnmount(() => {
  disposed = true
  aiDraftSeq += 1
  detachPopoverListeners()
})

function handleInput() {
  const now = Date.now()
  if (now - lastTypingSentAt >= 2000) {
    lastTypingSentAt = now
    emit('typing', true)
  }
  if (props.isGroup && draft.value.endsWith('@')) {
    showMentionPicker.value = true
  }
}

function handleKeydown(evt) {
  if (evt.key === 'Enter' && !evt.shiftKey && !evt.isComposing) {
    evt.preventDefault()
    submitText()
  }
}

function applySuggestion(text) {
  draft.value = text
  textareaRef.value?.focus()
}

function insertEmoji(emoji) {
  const el = textareaRef.value
  if (el && typeof el.selectionStart === 'number') {
    const start = el.selectionStart
    const end = el.selectionEnd
    draft.value = draft.value.slice(0, start) + emoji + draft.value.slice(end)
  } else {
    draft.value += emoji
  }
  showEmojiPicker.value = false
  el?.focus()
}

function sendSticker(sticker) {
  showEmojiPicker.value = false
  emit('send-sticker', sticker)
}

function selectMentionAll() {
  mentionAll.value = true
  if (!draft.value.includes('@所有人')) {
    draft.value = `${draft.value.replace(/@$/, '')}@所有人 `
  }
  showMentionPicker.value = false
  textareaRef.value?.focus()
}

function selectMentionMember(member) {
  if (!selectedMentionIds.value.includes(member.userId)) {
    selectedMentionIds.value = [...selectedMentionIds.value, member.userId]
  }
  draft.value = `${draft.value.replace(/@$/, '')}@${member.displayName} `
  showMentionPicker.value = false
  textareaRef.value?.focus()
}

function clearMentions() {
  mentionAll.value = false
  selectedMentionIds.value = []
}

function submitText() {
  const content = draft.value.trim()
  if (!content || props.sending) return
  emit('send-text', {
    content,
    mentionAll: mentionAll.value,
    mentionUserIds: [...selectedMentionIds.value],
  })
  draft.value = ''
  clearMentions()
  showEmojiPicker.value = false
  showMentionPicker.value = false
  emit('typing', false)
}

defineExpose({ setDraft })
</script>

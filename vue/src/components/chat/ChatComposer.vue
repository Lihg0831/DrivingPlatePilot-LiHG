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
        v-if="suggestions?.suggestions?.length"
        data-testid="chat-suggestions-bar"
        class="px-3 py-1.5 border-b border-[var(--ws-border,#e2e8f0)]/60 flex items-center gap-1.5 overflow-x-auto chat-scroller"
      >
        <span class="shrink-0 text-[11px] font-semibold text-blue-600 dark:text-blue-400">
          {{ suggestions.perspective === 'RESPONDER' ? '✨ 快捷回复：' : '✨ 建议问：' }}
        </span>
        <button
          v-for="(text, idx) in suggestions.suggestions"
          :key="`sug-${idx}`"
          type="button"
          :data-testid="`suggestion-pill-${idx}`"
          class="shrink-0 rounded-full border border-blue-200 dark:border-blue-800 bg-blue-50/60 dark:bg-blue-950/40 hover:bg-blue-100 dark:hover:bg-blue-900/50 px-2.5 py-1 text-[11.5px] text-blue-800 dark:text-blue-200 transition-colors cursor-pointer"
          @click="applySuggestion(text)"
        >
          {{ text }}
        </button>
        <button
          type="button"
          class="shrink-0 text-[11px] text-slate-400 hover:text-blue-600 px-1.5 cursor-pointer"
          :disabled="suggestionsLoading"
          title="换一批建议"
          @click="$emit('refresh-suggestions')"
        >↻</button>
      </div>

      <!-- Popover: Emoji & Stickers -->
      <div v-if="showEmojiPicker" class="absolute bottom-full left-3 mb-2 z-30">
        <ChatEmojiStickerPopover
          @select-emoji="insertEmoji"
          @select-sticker="sendSticker"
        />
      </div>

      <!-- Popover: @Mention Picker (Group Only) -->
      <div
        v-if="showMentionPicker && isGroup"
        class="absolute bottom-full left-12 mb-2 z-30 w-56 max-h-52 overflow-y-auto rounded-xl border border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface,#ffffff)] shadow-xl p-1.5 space-y-0.5 chat-scroller"
      >
        <button
          v-if="isGroupOwner"
          type="button"
          class="w-full text-left px-2.5 py-1.5 rounded-lg hover:bg-blue-50 dark:hover:bg-slate-800 text-xs font-semibold text-rose-600 cursor-pointer"
          @click="selectMentionAll"
        >@所有人（全体活跃成员）</button>
        <button
          v-for="m in members"
          :key="m.userId"
          type="button"
          class="w-full flex items-center justify-between px-2.5 py-1.5 rounded-lg hover:bg-blue-50 dark:hover:bg-slate-800 text-xs cursor-pointer"
          @click="selectMentionMember(m)"
        >
          <span class="truncate">@{{ m.displayName }}</span>
          <span class="text-[10px] text-slate-400">{{ m.memberRole === 'OWNER' ? '群主' : '成员' }}</span>
        </button>
      </div>

      <!-- Toolbar -->
      <div class="px-3 pt-2 flex items-center justify-between gap-2">
        <div class="flex items-center gap-1">
          <button
            type="button"
            data-testid="composer-emoji-btn"
            class="min-w-7 min-h-7 px-2 rounded-lg hover:bg-slate-100 dark:hover:bg-slate-800 text-xs flex items-center gap-1 cursor-pointer"
            :aria-expanded="showEmojiPicker"
            @click="showEmojiPicker = !showEmojiPicker; showMentionPicker = false"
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
import { ref } from 'vue'
import ChatEmojiStickerPopover from './ChatEmojiStickerPopover.vue'

const props = defineProps({
  readOnly: { type: Boolean, default: false },
  sending: { type: Boolean, default: false },
  isGroup: { type: Boolean, default: false },
  isGroupOwner: { type: Boolean, default: false },
  canSendEnrollInvite: { type: Boolean, default: false },
  members: { type: Array, default: () => [] },
  quoteDraft: { type: Object, default: null },
  suggestions: { type: Object, default: () => ({ perspective: 'ASKER', suggestions: [] }) },
  suggestionsLoading: { type: Boolean, default: false },
})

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
const showEmojiPicker = ref(false)
const showMentionPicker = ref(false)
const mentionAll = ref(false)
const selectedMentionIds = ref([])
let lastTypingSentAt = 0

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
</script>

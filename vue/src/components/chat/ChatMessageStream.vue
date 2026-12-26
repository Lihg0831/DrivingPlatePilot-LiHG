<template>
  <div class="flex-1 min-h-0 flex flex-col bg-[var(--ws-canvas,#f1f5f9)]/55">
    <!-- Top Pinned Group Announcement Banner -->
    <div
      v-if="isGroup && conversation?.announcement"
      data-testid="chat-announcement-bar"
      class="px-4 py-2 bg-blue-50/90 dark:bg-blue-950/40 border-b border-blue-100 dark:border-blue-900/50 flex items-center justify-between gap-2 text-xs shrink-0"
    >
      <div class="flex items-center gap-2 min-w-0">
        <span class="shrink-0 font-semibold text-blue-700 dark:text-blue-300">📢 群公告</span>
        <span class="truncate text-slate-700 dark:text-slate-200">{{ conversation.announcement }}</span>
      </div>
      <button
        v-if="isGroupOwner"
        type="button"
        class="shrink-0 text-[11px] text-blue-600 hover:underline cursor-pointer"
        @click="$emit('edit-announcement')"
      >编辑</button>
    </div>

    <!-- Top Pinned Group Essence Bar (visible to all active members incl. late joiners) -->
    <div
      v-if="isGroup && essences.length"
      data-testid="chat-essence-bar"
      class="px-4 py-2 bg-amber-50/95 dark:bg-amber-950/35 border-b border-amber-200/80 dark:border-amber-900/50 shrink-0"
    >
      <div class="flex items-center justify-between gap-2 text-xs">
        <div class="flex items-center gap-2 min-w-0">
          <span class="shrink-0 inline-flex items-center gap-1 rounded bg-amber-500/15 px-1.5 py-0.5 text-[11px] font-bold text-amber-800 dark:text-amber-300">
            ⭐ 群精华置顶 ({{ essences.length }})
          </span>
          <span class="truncate text-slate-700 dark:text-slate-200">
            {{ essences[0].senderName }}：{{ essences[0].content }}
          </span>
        </div>
        <div class="flex items-center gap-2 shrink-0">
          <button
            type="button"
            class="text-[11px] font-medium text-amber-800 dark:text-amber-300 hover:underline cursor-pointer"
            @click="$emit('quote', essences[0])"
          >引用提问</button>
          <button
            type="button"
            class="text-[11px] font-medium text-blue-600 dark:text-blue-400 hover:underline cursor-pointer"
            @click="essenceExpanded = !essenceExpanded"
          >{{ essenceExpanded ? '收起' : '全部精华' }}</button>
        </div>
      </div>

      <div v-if="essenceExpanded" class="mt-2 pt-2 border-t border-amber-200/70 space-y-1.5 max-h-40 overflow-y-auto chat-scroller">
        <div
          v-for="item in essences"
          :key="`ess-${item.id}`"
          class="flex items-start justify-between gap-2 rounded-lg bg-white/80 dark:bg-slate-900/60 px-2.5 py-1.5 text-xs"
        >
          <div class="min-w-0 flex-1">
            <span class="font-semibold text-amber-800 dark:text-amber-300 mr-1">{{ item.senderName }}：</span>
            <span class="text-slate-700 dark:text-slate-200 break-words">{{ item.content }}</span>
          </div>
          <div class="flex items-center gap-2 shrink-0 text-[11px]">
            <button type="button" class="text-blue-600 hover:underline cursor-pointer" @click="$emit('quote', item)">引用</button>
            <button type="button" class="text-slate-500 hover:underline cursor-pointer" @click="jumpToMessage(item.id)">定位</button>
            <button
              v-if="isGroupOwner && item.mine"
              type="button"
              class="text-rose-500 hover:underline cursor-pointer"
              @click="$emit('toggle-essence', item.id)"
            >取消置顶</button>
          </div>
        </div>
      </div>
    </div>

    <!-- Scrollable Message Log -->
    <div
      ref="scrollerRef"
      role="log"
      aria-live="polite"
      aria-label="消息记录"
      class="flex-1 min-h-0 overflow-y-auto px-4 py-4 space-y-4 chat-scroller"
    >
      <div v-if="messages.length >= 30" class="text-center">
        <button
          type="button"
          class="text-xs text-blue-600 hover:underline cursor-pointer"
          @click="$emit('load-older')"
        >加载更早的历史消息</button>
      </div>

      <div v-if="loading && !messages.length" class="py-12 text-center text-xs text-slate-400">
        正在加载消息...
      </div>

      <div v-else-if="!messages.length" class="py-12 text-center text-xs text-slate-400">
        暂无消息，点击下方推荐语句或输入内容开始交流
      </div>

      <div
        v-for="msg in messages"
        :key="msg.id"
        :id="`chat-msg-${msg.id}`"
        :data-testid="`chat-msg-${msg.id}`"
        class="group transition-colors rounded-xl px-1 py-0.5"
        :class="highlightedMsgId === msg.id ? 'bg-amber-200/60 dark:bg-amber-900/40 ring-2 ring-amber-400' : ''"
      >
        <!-- System Tip or Recalled Placeholder -->
        <div
          v-if="msg.msgType === 'SYSTEM_TIP' || msg.recalled"
          class="text-center text-[11px] text-slate-400 py-1"
        >
          <span class="inline-block rounded-full bg-slate-200/70 dark:bg-slate-800 px-3 py-0.5">
            {{ msg.recalled ? `${msg.senderName || '对方'} 撤回了一条消息` : msg.content }}
          </span>
        </div>

        <!-- Normal Bubble Row -->
        <div v-else class="flex items-start gap-2.5" :class="msg.mine ? 'flex-row-reverse' : ''">
          <div
            class="size-8 shrink-0 rounded-xl grid place-items-center text-xs font-bold"
            :class="msg.mine ? 'bg-blue-600 text-white' : 'bg-slate-200 dark:bg-slate-700 text-slate-700 dark:text-slate-100'"
          >
            {{ (msg.senderName || '用').slice(0, 1) }}
          </div>

          <div class="max-w-[76%] flex flex-col gap-1" :class="msg.mine ? 'items-end' : 'items-start'">
            <!-- Sender Name + Role + Essence Tag -->
            <div class="flex items-center gap-1.5 text-[11px] text-slate-500">
              <span class="font-medium">{{ msg.senderName }}</span>
              <span class="rounded bg-slate-100 dark:bg-slate-800 px-1 py-0.2 text-[10px]">{{ roleLabel(msg.senderRole) }}</span>
              <span v-if="msg.pinnedEssence" class="rounded bg-amber-100 text-amber-800 px-1 text-[10px] font-semibold">⭐ 精华</span>
              <span class="text-[10px] text-slate-400">{{ formatTime(msg.createTime) }}</span>
            </div>

            <!-- Bubble Container -->
            <div class="relative">
              <!-- Sticker Message -->
              <div v-if="msg.msgType === 'STICKER'" class="p-1">
                <img
                  v-if="stickerSvgUri(msg.payload)"
                  :src="stickerSvgUri(msg.payload)"
                  :alt="msg.payload?.label || '表情包'"
                  class="size-24 rounded-2xl shadow-xs select-none"
                />
                <span v-else class="text-xs px-3 py-2 rounded-xl bg-white border">{{ msg.content }}</span>
              </div>

              <!-- Business Card Message -->
              <ChatBusinessCard
                v-else-if="isBusinessCard(msg.msgType)"
                :msg-type="msg.msgType"
                :payload="msg.payload || {}"
                @open-appointment="$emit('open-appointment', $event)"
                @accept-enroll-invite="$emit('accept-enroll-invite', $event)"
              />

              <!-- Text Bubble (with optional Quote Snapshot) -->
              <div
                v-else
                class="rounded-2xl px-3.5 py-2 text-[13.5px] leading-relaxed shadow-xs whitespace-pre-wrap break-words"
                :class="msg.mine
                  ? 'bg-blue-600 text-white rounded-tr-sm'
                  : 'bg-[var(--ws-surface,#ffffff)] text-[var(--ws-ink,#0f172a)] border border-[var(--ws-border,#e2e8f0)] rounded-tl-sm'"
              >
                <!-- Quoted Reply Block -->
                <button
                  v-if="msg.replyToMsgId"
                  type="button"
                  :data-testid="`msg-quote-jump-${msg.id}`"
                  class="w-full text-left mb-2 pl-2.5 py-1 pr-2 rounded-md border-l-2 text-[11.5px] transition-opacity hover:opacity-90 cursor-pointer block"
                  :class="msg.mine
                    ? 'bg-blue-700/60 border-blue-200 text-blue-50'
                    : 'bg-slate-100 dark:bg-slate-800 border-blue-500 text-slate-600 dark:text-slate-300'"
                  @click="jumpToMessage(msg.replyToMsgId)"
                >
                  <template v-if="msg.replyRecalled">
                    <span class="italic opacity-80">原消息已撤回</span>
                  </template>
                  <template v-else>
                    <span class="font-semibold">{{ msg.replySnapshot?.senderName }}：</span>
                    <span>{{ msg.replySnapshot?.summary }}</span>
                  </template>
                </button>

                <span v-if="msg.mentionAll && !String(msg.content || '').trim().startsWith('@所有人')" class="font-bold underline mr-1">@所有人</span>
                <span>{{ msg.content }}</span>
              </div>
            </div>

            <!-- Hover / Focus Action Toolbar -->
            <div class="flex flex-wrap items-center gap-1 opacity-85 group-hover:opacity-100 transition-opacity text-[11px]">
              <button
                v-if="canInteract"
                type="button"
                :data-testid="`msg-quote-${msg.id}`"
                class="px-1.5 py-0.5 rounded hover:bg-slate-200/80 dark:hover:bg-slate-800 text-slate-500 cursor-pointer"
                @click="$emit('quote', msg)"
              >引用</button>

              <span v-if="canInteract" class="inline-flex items-center gap-0.5">
                <button
                  v-for="emoji in quickReactions"
                  :key="`${msg.id}-${emoji}`"
                  type="button"
                  class="px-1 py-0.5 rounded hover:bg-slate-200/80 dark:hover:bg-slate-800 cursor-pointer"
                  :aria-label="`用 ${emoji} 表态`"
                  @click="$emit('toggle-reaction', { msgId: msg.id, emoji })"
                >{{ emoji }}</button>
              </span>

              <button
                v-if="isGroupOwner && msg.mine && canInteract"
                type="button"
                :data-testid="`msg-essence-${msg.id}`"
                class="px-1.5 py-0.5 rounded hover:bg-amber-100 text-amber-700 dark:text-amber-300 cursor-pointer"
                @click="$emit('toggle-essence', msg.id)"
              >{{ msg.pinnedEssence ? '取消精华' : '设为精华' }}</button>

              <button
                v-if="canForwardMsg(msg)"
                type="button"
                :data-testid="`msg-forward-${msg.id}`"
                class="px-1.5 py-0.5 rounded hover:bg-slate-200/80 dark:hover:bg-slate-800 text-slate-500 cursor-pointer"
                @click="$emit('forward', msg)"
              >转发</button>

              <button
                v-if="msg.mine && canRecall(msg)"
                type="button"
                :data-testid="`msg-recall-${msg.id}`"
                class="px-1.5 py-0.5 rounded hover:bg-rose-100 text-rose-600 cursor-pointer"
                @click="$emit('recall', msg.id)"
              >撤回</button>

              <!-- Read Receipt Indicator -->
              <template v-if="msg.mine && msg.totalReaders > 0">
                <button
                  v-if="isGroup"
                  type="button"
                  class="px-1.5 py-0.5 rounded text-blue-600 dark:text-blue-400 hover:underline cursor-pointer"
                  @click="$emit('view-read-details', msg.id)"
                >{{ msg.readCount }}/{{ msg.totalReaders }}人已读</button>
                <span v-else class="text-[10.5px] text-slate-400 px-1">
                  {{ msg.readCount > 0 ? '已读' : '未读' }}
                </span>
              </template>
            </div>

            <!-- Reactions Pill Bar -->
            <div v-if="msg.reactions?.length" class="flex flex-wrap gap-1 mt-0.5">
              <button
                v-for="r in msg.reactions"
                :key="`${msg.id}-r-${r.emoji}`"
                type="button"
                class="inline-flex items-center gap-1 rounded-full px-2 py-0.5 text-[11px] border transition-colors cursor-pointer"
                :class="r.reactedByMe
                  ? 'bg-blue-50 border-blue-300 text-blue-700 dark:bg-blue-950/60 dark:border-blue-700 dark:text-blue-200'
                  : 'bg-white dark:bg-slate-800 border-slate-200 dark:border-slate-700 text-slate-600 dark:text-slate-300'"
                :title="(r.sampleNames || []).join('、')"
                @click="canInteract && $emit('toggle-reaction', { msgId: msg.id, emoji: r.emoji })"
              >
                <span>{{ r.emoji }}</span>
                <span class="font-semibold">{{ r.count }}</span>
              </button>
            </div>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, ref, watch } from 'vue'
import ChatBusinessCard from './ChatBusinessCard.vue'
import { findSticker, REACTION_EMOJIS } from '@/features/chat/stickerCatalog'

const props = defineProps({
  conversation: { type: Object, default: null },
  messages: { type: Array, default: () => [] },
  essences: { type: Array, default: () => [] },
  loading: { type: Boolean, default: false },
  userRole: { type: String, default: 'GUEST' },
  isGuest: { type: Boolean, default: false },
})

const emit = defineEmits([
  'load-older',
  'jump-around',
  'quote',
  'recall',
  'toggle-reaction',
  'toggle-essence',
  'forward',
  'view-read-details',
  'edit-announcement',
  'open-appointment',
  'accept-enroll-invite',
])

const scrollerRef = ref(null)
const highlightedMsgId = ref(null)
const pendingHighlightMsgId = ref(null)
const essenceExpanded = ref(false)
const quickReactions = REACTION_EMOJIS.slice(0, 4)

const isGroup = computed(() =>
  props.conversation?.convType === 'SCHOOL_COACH_GROUP' || props.conversation?.convType === 'COACH_STUDENT_GROUP',
)
const isGroupOwner = computed(() => isGroup.value && props.conversation?.memberRole === 'OWNER')
const canInteract = computed(() =>
  props.conversation?.status === 'ACTIVE' && props.conversation?.membershipStatus === 'ACTIVE',
)

function applyScrollHighlight(targetMsgId) {
  const el = typeof document !== 'undefined' ? document.getElementById(`chat-msg-${targetMsgId}`) : null
  if (el && typeof el.scrollIntoView === 'function') {
    el.scrollIntoView({ behavior: 'smooth', block: 'center' })
  }
  highlightedMsgId.value = targetMsgId
  globalThis.setTimeout(() => {
    if (highlightedMsgId.value === targetMsgId) highlightedMsgId.value = null
  }, 1800)
}

watch(
  () => props.messages,
  async (nextMessages) => {
    await nextTick()
    if (pendingHighlightMsgId.value) {
      const targetId = pendingHighlightMsgId.value
      if (nextMessages.some((m) => m.id === targetId)) {
        pendingHighlightMsgId.value = null
        applyScrollHighlight(targetId)
        return
      }
    }
    if (scrollerRef.value) {
      scrollerRef.value.scrollTop = scrollerRef.value.scrollHeight
    }
  },
)

function isBusinessCard(type) {
  return typeof type === 'string' && type.startsWith('CARD_')
}

function stickerSvgUri(payload) {
  const def = findSticker(payload?.packCode, payload?.stickerCode)
  if (!def?.svg) return ''
  return `data:image/svg+xml;charset=utf-8,${encodeURIComponent(def.svg)}`
}

function canRecall(msg) {
  if (!msg?.createTime) return true
  const created = new Date(String(msg.createTime).replace(' ', 'T')).getTime()
  if (Number.isNaN(created)) return true
  return Date.now() - created <= 120_000
}

function canForwardMsg(msg) {
  if (props.isGuest || !msg || msg.recalled) return false
  if (msg.msgType === 'TEXT' || msg.msgType === 'STICKER' || msg.msgType === 'CARD_WRONG_QUESTION') return true
  if (msg.msgType === 'CARD_SCHOOL_INQUIRY' && props.userRole === 'SCHOOL') return true
  return false
}

async function jumpToMessage(targetMsgId) {
  if (!targetMsgId) return
  const existsInDom = props.messages.some((m) => m.id === targetMsgId)
  if (!existsInDom) {
    pendingHighlightMsgId.value = targetMsgId
    emit('jump-around', targetMsgId)
    return
  }
  pendingHighlightMsgId.value = null
  await nextTick()
  applyScrollHighlight(targetMsgId)
}

function roleLabel(role) {
  return { ADMIN: '管理员', SCHOOL: '驾校', COACH: '教练', STUDENT: '学员', GUEST: '访客' }[role] || role || ''
}

function formatTime(raw) {
  if (!raw) return ''
  const str = String(raw).replace('T', ' ')
  return str.length >= 16 ? str.slice(5, 16) : str
}

defineExpose({ jumpToMessage })
</script>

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
      class="flex-1 min-h-0 overflow-y-auto px-4 pt-4 pb-6 space-y-4 chat-scroller"
      @scroll="closeContextMenu"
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

            <!-- Bubble Row with Hover/Focus More Trigger + Right-Click Context Menu -->
            <div class="flex items-center gap-1.5 max-w-full" :class="msg.mine ? 'flex-row-reverse' : ''">
              <div
                :data-testid="`chat-msg-bubble-${msg.id}`"
                class="relative outline-none focus-visible:ring-2 focus-visible:ring-blue-400 rounded-2xl min-w-0"
                :title="bubbleTooltip(msg)"
                @contextmenu.prevent="openContextMenu($event, msg)"
                @keydown="handleBubbleKeydown($event, msg)"
              >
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
                  :can-quote="canInteract"
                  @open-appointment="$emit('open-appointment', $event)"
                  @accept-enroll-invite="$emit('accept-enroll-invite', $event)"
                  @quote-card="$emit('quote', msg)"
                />

                <!-- Image Message -->
                <div
                  v-else-if="msg.msgType === 'IMAGE'"
                  class="rounded-2xl p-1.5 shadow-xs"
                  :class="msg.mine
                    ? 'bg-blue-600/10 border border-blue-200 dark:border-blue-800/70'
                    : 'bg-[var(--ws-surface,#ffffff)] border border-[var(--ws-border,#e2e8f0)]'"
                >
                  <button
                    v-if="msg.replyToMsgId"
                    type="button"
                    :data-testid="`msg-quote-jump-${msg.id}`"
                    class="w-full text-left mb-1.5 pl-2.5 py-1 pr-2 rounded-md border-l-2 border-blue-500 bg-slate-100 dark:bg-slate-800 text-slate-600 dark:text-slate-300 text-[11.5px] cursor-pointer block"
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
                  <button
                    v-if="msg.payload?.url"
                    type="button"
                    :data-testid="`msg-image-trigger-${msg.id}`"
                    class="block overflow-hidden rounded-xl cursor-zoom-in focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-blue-500"
                    aria-label="点击查看大图"
                    @click="openImageLightbox(msg)"
                  >
                    <img
                      :src="msg.payload.url"
                      :alt="msg.content || '聊天图片'"
                      loading="lazy"
                      class="max-w-[240px] max-h-[240px] rounded-xl object-cover block"
                    />
                  </button>
                  <div v-else class="px-3 py-2 text-xs text-slate-400">
                    [图片暂不可用]
                  </div>
                </div>

                <!-- Audio Message -->
                <div
                  v-else-if="msg.msgType === 'AUDIO'"
                  class="rounded-2xl px-3.5 py-2.5 shadow-xs space-y-1.5 min-w-[220px]"
                  :class="msg.mine
                    ? 'bg-blue-600 text-white rounded-tr-sm'
                    : 'bg-[var(--ws-surface,#ffffff)] text-[var(--ws-ink,#0f172a)] border border-[var(--ws-border,#e2e8f0)] rounded-tl-sm'"
                >
                  <button
                    v-if="msg.replyToMsgId"
                    type="button"
                    :data-testid="`msg-quote-jump-${msg.id}`"
                    class="w-full text-left mb-1 pl-2.5 py-1 pr-2 rounded-md border-l-2 text-[11.5px] cursor-pointer block"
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
                  <div class="flex items-center justify-between gap-2 text-xs font-medium">
                    <span :data-testid="`msg-audio-duration-${msg.id}`">
                      🎙️ 语音 {{ msg.payload?.durationSec ?? '?' }}"
                    </span>
                  </div>
                  <audio
                    v-if="msg.payload?.url"
                    controls
                    preload="none"
                    :src="msg.payload.url"
                    :data-testid="`msg-audio-player-${msg.id}`"
                    class="h-8 w-full max-w-[240px]"
                  />
                  <div v-else class="text-[11px] opacity-80">语音资源已失效</div>
                </div>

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

              <!-- Subtle hover/focus trigger for discoverability without cluttering inline actions -->
              <button
                v-if="hasContextActions(msg)"
                type="button"
                :data-testid="`chat-msg-more-btn-${msg.id}`"
                aria-label="更多消息操作"
                title="更多操作（表态、引用等）"
                class="size-6 shrink-0 rounded-lg grid place-items-center text-slate-400 hover:text-slate-700 dark:hover:text-slate-200 hover:bg-slate-200/70 dark:hover:bg-slate-800 opacity-0 group-hover:opacity-100 focus-visible:opacity-100 transition-opacity cursor-pointer"
                @click="openContextMenuFromButton($event, msg)"
              >
                <span aria-hidden="true" class="text-sm leading-none font-bold">⋯</span>
              </button>
            </div>

            <!-- Compact Status Row (Read Receipt Only; Actions Live in Right-Click Menu) -->
            <div v-if="msg.mine && msg.totalReaders > 0" class="flex items-center gap-1 text-[10.5px]">
              <button
                v-if="isGroup"
                type="button"
                class="px-1 py-0.5 rounded text-blue-600 dark:text-blue-400 hover:underline cursor-pointer"
                @click="$emit('view-read-details', msg.id)"
              >{{ msg.readCount }}/{{ msg.totalReaders }}人已读</button>
              <span v-else class="text-slate-400 px-1">
                {{ msg.readCount > 0 ? '已读' : '未读' }}
              </span>
            </div>

            <!-- Applied Reactions Pill Bar -->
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

    <!-- WeChat-Style Floating Right-Click Context Menu -->
    <Teleport to="body">
      <div
        v-if="contextMenu.open && contextMenu.msg"
        ref="contextMenuRef"
        data-ws-portal
        data-testid="chat-msg-context-menu"
        role="menu"
        aria-label="消息操作菜单"
        class="fixed z-[1200] min-w-[192px] rounded-xl border border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface,#ffffff)] text-[var(--ws-ink,#0f172a)] shadow-xl py-1.5 select-none"
        :style="{ left: `${contextMenu.x}px`, top: `${contextMenu.y}px` }"
        @contextmenu.prevent
        @keydown="handleMenuKeydown"
      >
        <!-- Quick Reactions Strip -->
        <div
          v-if="canInteract"
          class="flex items-center justify-between gap-0.5 px-2 pb-1.5 mb-1 border-b border-[var(--ws-border,#e2e8f0)]"
          role="group"
          aria-label="快捷表态"
        >
          <button
            v-for="emoji in quickReactions"
            :key="`ctx-${contextMenu.msg.id}-${emoji}`"
            type="button"
            role="menuitem"
            class="size-7 rounded-lg grid place-items-center text-sm hover:bg-slate-100 dark:hover:bg-slate-800 transition-transform hover:scale-110 cursor-pointer"
            :aria-label="`用 ${emoji} 表态`"
            @click="triggerReaction(emoji)"
          >{{ emoji }}</button>
        </div>

        <button
          v-if="canInteract"
          type="button"
          role="menuitem"
          :data-testid="`msg-quote-${contextMenu.msg.id}`"
          class="w-full px-3 py-1.5 text-left text-xs font-medium flex items-center gap-2 hover:bg-slate-100 dark:hover:bg-slate-800 cursor-pointer"
          @click="triggerQuote"
        >
          <span aria-hidden="true">↩️</span>
          <span>引用</span>
        </button>

        <button
          v-if="contextMenu.msg.msgType === 'TEXT' && contextMenu.msg.content"
          type="button"
          role="menuitem"
          :data-testid="`msg-copy-${contextMenu.msg.id}`"
          class="w-full px-3 py-1.5 text-left text-xs font-medium flex items-center gap-2 hover:bg-slate-100 dark:hover:bg-slate-800 cursor-pointer"
          @click="triggerCopy"
        >
          <span aria-hidden="true">📋</span>
          <span>复制</span>
        </button>

        <button
          v-if="isGroupOwner && contextMenu.msg.mine && canInteract"
          type="button"
          role="menuitem"
          :data-testid="`msg-essence-${contextMenu.msg.id}`"
          class="w-full px-3 py-1.5 text-left text-xs font-medium text-amber-700 dark:text-amber-300 flex items-center gap-2 hover:bg-amber-50 dark:hover:bg-amber-950/40 cursor-pointer"
          @click="triggerEssence"
        >
          <span aria-hidden="true">⭐</span>
          <span>{{ contextMenu.msg.pinnedEssence ? '取消置顶（群精华）' : '置顶为群精华' }}</span>
        </button>

        <button
          v-if="canForwardMsg(contextMenu.msg)"
          type="button"
          role="menuitem"
          :data-testid="`msg-forward-${contextMenu.msg.id}`"
          class="w-full px-3 py-1.5 text-left text-xs font-medium flex items-center gap-2 hover:bg-slate-100 dark:hover:bg-slate-800 cursor-pointer"
          @click="triggerForward"
        >
          <span aria-hidden="true">↗️</span>
          <span>转发</span>
        </button>

        <button
          v-else-if="!isGuest && contextMenu.msg.msgType === 'AUDIO' && !contextMenu.msg.recalled"
          type="button"
          role="menuitem"
          data-testid="msg-forward-disabled-audio"
          class="w-full px-3 py-1.5 text-left text-xs text-slate-400 flex items-center gap-2 hover:bg-slate-50 dark:hover:bg-slate-800/60 cursor-not-allowed"
          @click="notifyAudioForwardDisabled"
        >
          <span aria-hidden="true">🚫</span>
          <span>语音消息暂不支持转发</span>
        </button>

        <button
          v-if="contextMenu.msg.mine && canInteract && canRecall(contextMenu.msg, contextMenu.openedAt)"
          type="button"
          role="menuitem"
          :data-testid="`msg-recall-${contextMenu.msg.id}`"
          class="w-full px-3 py-1.5 text-left text-xs font-medium text-rose-600 dark:text-rose-400 flex items-center gap-2 hover:bg-rose-50 dark:hover:bg-rose-950/40 cursor-pointer"
          @click="triggerRecall"
        >
          <span aria-hidden="true">🗑️</span>
          <span>撤回（10分钟内）</span>
        </button>

        <button
          v-if="!isGuest && !contextMenu.msg.mine && !contextMenu.msg.recalled && contextMenu.msg.msgType !== 'SYSTEM_TIP'"
          type="button"
          role="menuitem"
          :data-testid="`msg-report-${contextMenu.msg.id}`"
          class="w-full px-3 py-1.5 text-left text-xs font-medium text-amber-700 dark:text-amber-300 flex items-center gap-2 hover:bg-amber-50 dark:hover:bg-amber-950/40 cursor-pointer"
          @click="triggerReport"
        >
          <span aria-hidden="true">🚩</span>
          <span>举报消息</span>
        </button>
      </div>
    </Teleport>

    <!-- Fullscreen Native Image Lightbox -->
    <Teleport v-if="lightbox.open && canTeleport" to="body">
      <div
        data-ws-portal
        data-testid="chat-image-lightbox"
        role="dialog"
        aria-modal="true"
        aria-label="图片预览"
        class="fixed inset-0 z-[2700] flex items-center justify-center bg-slate-950/85 p-4"
        @click.self="closeImageLightbox"
      >
        <div class="relative max-w-[92vw] max-h-[88vh]">
          <img
            :src="lightbox.url"
            :alt="lightbox.alt || '聊天图片大图'"
            class="max-w-[90vw] max-h-[84vh] rounded-xl object-contain shadow-2xl bg-slate-900"
          />
          <button
            type="button"
            data-testid="chat-image-lightbox-close"
            aria-label="关闭图片预览"
            class="absolute -top-3 -right-3 size-8 rounded-full bg-slate-900/90 text-white text-sm font-bold shadow-lg hover:bg-slate-800 cursor-pointer"
            @click="closeImageLightbox"
          >
            ✕
          </button>
        </div>
      </div>
    </Teleport>
  </div>
</template>

<script setup>
import { computed, nextTick, onBeforeUnmount, reactive, ref, watch } from 'vue'
import { ElMessage } from 'element-plus'
import ChatBusinessCard from './ChatBusinessCard.vue'
import { findSticker, REACTION_EMOJIS } from '@/features/chat/stickerCatalog'

const RECALL_WINDOW_MS = 10 * 60 * 1000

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
  'report',
])

const scrollerRef = ref(null)
const contextMenuRef = ref(null)
const highlightedMsgId = ref(null)
const pendingHighlightMsgId = ref(null)
const essenceExpanded = ref(false)
const quickReactions = REACTION_EMOJIS

const contextMenu = reactive({
  open: false,
  x: 0,
  y: 0,
  msg: null,
  openedAt: 0,
})

const canTeleport = typeof document !== 'undefined' && !!document.body
const lightbox = reactive({
  open: false,
  url: '',
  alt: '',
})

function handleLightboxKeydown(event) {
  if (lightbox.open && event.key === 'Escape') {
    event.preventDefault()
    closeImageLightbox()
  }
}

function openImageLightbox(msg) {
  const url = msg?.payload?.url
  if (!url) return
  lightbox.url = url
  lightbox.alt = msg?.content || '聊天图片'
  lightbox.open = true
  if (typeof window !== 'undefined') {
    window.addEventListener('keydown', handleLightboxKeydown)
  }
}

function closeImageLightbox() {
  lightbox.open = false
  lightbox.url = ''
  lightbox.alt = ''
  if (typeof window !== 'undefined') {
    window.removeEventListener('keydown', handleLightboxKeydown)
  }
}

function notifyAudioForwardDisabled() {
  closeContextMenu()
  ElMessage.info('语音消息暂不支持转发')
}

const isGroup = computed(() =>
  props.conversation?.convType === 'SCHOOL_COACH_GROUP' || props.conversation?.convType === 'COACH_STUDENT_GROUP',
)
const isGroupOwner = computed(() => isGroup.value && props.conversation?.memberRole === 'OWNER')
const canInteract = computed(() =>
  props.conversation?.status === 'ACTIVE' && props.conversation?.membershipStatus === 'ACTIVE',
)

function hasContextActions(msg) {
  if (!msg || msg.recalled || msg.msgType === 'SYSTEM_TIP') return false
  if (canInteract.value) return true
  if (msg.msgType === 'TEXT' && msg.content) return true
  if (canForwardMsg(msg)) return true
  if (!props.isGuest && !msg.mine) return true
  return false
}

function bubbleTooltip(msg) {
  if (!hasContextActions(msg)) return undefined
  const actions = []
  if (canInteract.value) actions.push('引用', '表态')
  if (msg.msgType === 'TEXT' && msg.content) actions.push('复制')
  if (isGroupOwner.value && msg.mine && canInteract.value) actions.push('设为群精华')
  if (canForwardMsg(msg)) actions.push('转发')
  if (msg.mine && canInteract.value && canRecall(msg)) actions.push('撤回')
  return actions.length ? `右键或点击 ⋯ 可${actions.join('、')}` : undefined
}

function openContextMenuFromButton(event, msg) {
  const rect = event.currentTarget?.getBoundingClientRect()
  const x = rect ? rect.left : event.clientX
  const y = rect ? rect.bottom + 4 : event.clientY
  void openContextMenuAt(x, y, msg)
}

function attachGlobalMenuListeners() {
  if (typeof window === 'undefined') return
  window.addEventListener('pointerdown', handleGlobalPointerDown, true)
  window.addEventListener('keydown', handleGlobalKeydown)
  window.addEventListener('resize', closeContextMenu)
  window.addEventListener('blur', closeContextMenu)
}

function detachGlobalMenuListeners() {
  if (typeof window === 'undefined') return
  window.removeEventListener('pointerdown', handleGlobalPointerDown, true)
  window.removeEventListener('keydown', handleGlobalKeydown)
  window.removeEventListener('resize', closeContextMenu)
  window.removeEventListener('blur', closeContextMenu)
}

function handleGlobalPointerDown(event) {
  if (!contextMenu.open) return
  if (contextMenuRef.value && contextMenuRef.value.contains(event.target)) return
  closeContextMenu()
}

function handleGlobalKeydown(event) {
  if (!contextMenu.open) return
  if (event.key === 'Escape') {
    event.preventDefault()
    closeContextMenu()
  }
}

function closeContextMenu() {
  if (!contextMenu.open) return
  contextMenu.open = false
  contextMenu.msg = null
  detachGlobalMenuListeners()
}

async function openContextMenuAt(clientX, clientY, msg) {
  if (!hasContextActions(msg)) return
  contextMenu.msg = msg
  contextMenu.openedAt = Date.now()
  contextMenu.x = clientX
  contextMenu.y = clientY
  contextMenu.open = true
  attachGlobalMenuListeners()

  await nextTick()
  const vw = typeof window !== 'undefined' ? window.innerWidth : 1280
  const vh = typeof window !== 'undefined' ? window.innerHeight : 720
  const rect = contextMenuRef.value?.getBoundingClientRect()
  const menuW = rect && rect.width > 0 ? rect.width : 204
  const menuH = rect && rect.height > 0 ? rect.height : 220
  const pad = 8
  contextMenu.x = Math.max(pad, Math.min(clientX, vw - menuW - pad))
  contextMenu.y = Math.max(pad, Math.min(clientY, vh - menuH - pad))

  const firstItem = contextMenuRef.value?.querySelector('[role="menuitem"]')
  if (firstItem && typeof firstItem.focus === 'function') {
    firstItem.focus({ preventScroll: true })
  }
}

function openContextMenu(event, msg) {
  void openContextMenuAt(event.clientX, event.clientY, msg)
}

function handleBubbleKeydown(event, msg) {
  if ((event.shiftKey && event.key === 'F10') || event.key === 'ContextMenu') {
    event.preventDefault()
    const rect = event.currentTarget?.getBoundingClientRect()
    const x = rect ? rect.left + rect.width / 2 : 160
    const y = rect ? rect.bottom : 160
    void openContextMenuAt(x, y, msg)
  }
}

function handleMenuKeydown(event) {
  if (!contextMenuRef.value) return
  if (event.key !== 'ArrowDown' && event.key !== 'ArrowUp') return
  const items = Array.from(contextMenuRef.value.querySelectorAll('[role="menuitem"]'))
  if (!items.length) return
  event.preventDefault()
  const idx = items.indexOf(document.activeElement)
  const nextIdx = event.key === 'ArrowDown'
    ? (idx + 1) % items.length
    : (idx <= 0 ? items.length - 1 : idx - 1)
  items[nextIdx]?.focus()
}

function triggerReaction(emoji) {
  const msg = contextMenu.msg
  closeContextMenu()
  if (msg) emit('toggle-reaction', { msgId: msg.id, emoji })
}

function triggerQuote() {
  const msg = contextMenu.msg
  closeContextMenu()
  if (msg) emit('quote', msg)
}

async function triggerCopy() {
  const text = contextMenu.msg?.content || ''
  closeContextMenu()
  if (!text) return
  try {
    if (typeof navigator !== 'undefined' && navigator.clipboard?.writeText) {
      await navigator.clipboard.writeText(text)
    }
    ElMessage.success('已复制消息内容')
  } catch {
    ElMessage.warning('复制失败，请手动选中复制')
  }
}

function triggerEssence() {
  const msg = contextMenu.msg
  closeContextMenu()
  if (msg) emit('toggle-essence', msg.id)
}

function triggerForward() {
  const msg = contextMenu.msg
  closeContextMenu()
  if (msg) emit('forward', msg)
}

function triggerRecall() {
  const msg = contextMenu.msg
  closeContextMenu()
  if (msg) emit('recall', msg.id)
}

function triggerReport() {
  const msg = contextMenu.msg
  closeContextMenu()
  if (msg) emit('report', msg)
}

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
  () => props.conversation?.id,
  () => {
    closeContextMenu()
    closeImageLightbox()
  },
)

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

let scrollerResizeObserver = null
let wasNearBottom = true

function syncNearBottomState() {
  const el = scrollerRef.value
  if (!el) return
  wasNearBottom = el.scrollHeight - el.scrollTop - el.clientHeight < 96
}

watch(
  scrollerRef,
  (el, prevEl) => {
    prevEl?.removeEventListener?.('scroll', syncNearBottomState)
    scrollerResizeObserver?.disconnect?.()
    scrollerResizeObserver = null
    if (!el) return
    el.addEventListener('scroll', syncNearBottomState, { passive: true })
    if (typeof ResizeObserver === 'function') {
      scrollerResizeObserver = new ResizeObserver(() => {
        if (wasNearBottom && !pendingHighlightMsgId.value && scrollerRef.value) {
          scrollerRef.value.scrollTop = scrollerRef.value.scrollHeight
        }
      })
      scrollerResizeObserver.observe(el)
    }
  },
  { flush: 'post' },
)

onBeforeUnmount(() => {
  scrollerRef.value?.removeEventListener?.('scroll', syncNearBottomState)
  scrollerResizeObserver?.disconnect?.()
  scrollerResizeObserver = null
  detachGlobalMenuListeners()
  closeImageLightbox()
})

function isBusinessCard(type) {
  return typeof type === 'string' && type.startsWith('CARD_')
}

function stickerSvgUri(payload) {
  const def = findSticker(payload?.packCode, payload?.stickerCode)
  if (!def?.svg) return ''
  return `data:image/svg+xml;charset=utf-8,${encodeURIComponent(def.svg)}`
}

function canRecall(msg, nowMs = Date.now()) {
  if (!msg?.createTime) return true
  const created = new Date(String(msg.createTime).replace(' ', 'T')).getTime()
  if (Number.isNaN(created)) return true
  return nowMs - created <= RECALL_WINDOW_MS
}

function canForwardMsg(msg) {
  if (props.isGuest || !msg || msg.recalled) return false
  if (msg.msgType === 'AUDIO') return false
  if (
    msg.msgType === 'TEXT'
    || msg.msgType === 'STICKER'
    || msg.msgType === 'IMAGE'
    || msg.msgType === 'CARD_WRONG_QUESTION'
  ) return true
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

defineExpose({ jumpToMessage, closeContextMenu })
</script>

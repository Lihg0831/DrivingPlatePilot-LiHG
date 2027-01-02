<template>
  <aside
    v-if="open"
    data-testid="chat-right-drawer"
    class="absolute inset-y-0 right-0 z-20 w-[290px] max-w-[86vw] shadow-xl 2xl:static 2xl:z-auto 2xl:w-[300px] 2xl:shadow-none shrink-0 border-l border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface,#ffffff)] text-[var(--ws-ink,#0f172a)] flex flex-col h-full min-h-0"
    aria-label="会话搜索与群信息"
  >
    <div class="px-3 py-2.5 border-b border-[var(--ws-border,#e2e8f0)] flex items-center justify-between gap-1.5 shrink-0">
      <div class="flex flex-wrap items-center gap-1 min-w-0">
        <button
          type="button"
          data-testid="drawer-tab-search"
          class="px-2 py-1 rounded-md text-xs font-semibold cursor-pointer transition-colors"
          :class="tab === 'search'
            ? 'bg-blue-50 text-blue-600 dark:bg-blue-950/50 dark:text-blue-300'
            : 'text-slate-500 hover:text-slate-800 dark:text-slate-400 dark:hover:text-slate-100'"
          @click="tab = 'search'"
        >🔍 查记录</button>
        <button
          v-if="isGroup"
          type="button"
          data-testid="drawer-tab-group"
          class="px-2 py-1 rounded-md text-xs font-semibold cursor-pointer transition-colors"
          :class="tab === 'group'
            ? 'bg-blue-50 text-blue-600 dark:bg-blue-950/50 dark:text-blue-300'
            : 'text-slate-500 hover:text-slate-800 dark:text-slate-400 dark:hover:text-slate-100'"
          @click="tab = 'group'"
        >👥 群信息</button>
        <button
          v-if="isGroup"
          type="button"
          data-testid="drawer-tab-summary"
          class="px-2 py-1 rounded-md text-xs font-semibold cursor-pointer transition-colors"
          :class="tab === 'summary'
            ? 'bg-blue-50 text-blue-600 dark:bg-blue-950/50 dark:text-blue-300'
            : 'text-slate-500 hover:text-slate-800 dark:text-slate-400 dark:hover:text-slate-100'"
          @click="tab = 'summary'"
        >✨ AI 总结</button>
        <button
          v-if="readDetail"
          type="button"
          data-testid="drawer-tab-read"
          class="px-2 py-1 rounded-md text-xs font-semibold cursor-pointer transition-colors"
          :class="tab === 'read'
            ? 'bg-blue-50 text-blue-600 dark:bg-blue-950/50 dark:text-blue-300'
            : 'text-slate-500 hover:text-slate-800 dark:text-slate-400 dark:hover:text-slate-100'"
          @click="tab = 'read'"
        >已读名单</button>
      </div>
      <button type="button" class="text-slate-400 hover:text-slate-700 dark:hover:text-slate-200 cursor-pointer px-1 shrink-0" aria-label="关闭抽屉" @click="$emit('close')">✕</button>
    </div>

    <!-- Tab 1: Search in conversation -->
    <div v-if="tab === 'search'" class="flex-1 min-h-0 flex flex-col p-3 gap-2.5">
      <div class="flex items-center gap-1.5">
        <input
          v-model="keyword"
          type="search"
          placeholder="搜索本会话历史..."
          class="flex-1 min-w-0 h-8 rounded-lg border border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface-muted,#f8fafc)] dark:bg-slate-900 dark:text-slate-100 px-2.5 text-xs outline-none focus-visible:ring-2 focus-visible:ring-blue-500"
          @keydown.enter="runSearch"
        />
        <button
          type="button"
          class="h-8 px-2.5 rounded-lg bg-blue-600 text-white text-xs font-medium cursor-pointer"
          @click="runSearch"
        >搜</button>
      </div>
      <label class="flex items-center gap-1.5 text-xs text-slate-600 dark:text-slate-300 cursor-pointer">
        <input v-model="cardsOnly" type="checkbox" class="accent-blue-600" @change="runSearch" />
        <span>仅看驾考业务卡片</span>
      </label>

      <div class="flex-1 min-h-0 overflow-y-auto space-y-1.5 chat-scroller">
        <div v-if="searching" class="py-6 text-center text-xs text-slate-400">搜索中...</div>
        <button
          v-for="item in searchResults"
          :key="item.id"
          type="button"
          class="w-full text-left p-2 rounded-lg border border-[var(--ws-border,#e2e8f0)]/80 hover:bg-blue-50/60 dark:hover:bg-slate-800 text-xs space-y-1 cursor-pointer"
          @click="$emit('locate-message', item.id)"
        >
          <div class="flex items-center justify-between text-[10.5px] text-slate-400">
            <span class="font-semibold text-slate-600 dark:text-slate-300">{{ item.senderName }}</span>
            <span>{{ String(item.createTime || '').slice(5, 16) }}</span>
          </div>
          <p class="text-slate-700 dark:text-slate-200 line-clamp-2">{{ item.content }}</p>
        </button>
        <div v-if="!searching && hasSearched && !searchResults.length" class="py-8 text-center text-xs text-slate-400">
          未找到匹配消息
        </div>
      </div>
    </div>

    <!-- Tab 2: Group info & Announcement -->
    <div v-else-if="tab === 'group'" class="flex-1 min-h-0 overflow-y-auto p-3 space-y-4 chat-scroller">
      <div class="space-y-1.5">
        <div class="flex items-center justify-between text-xs font-semibold">
          <span>📢 群公告</span>
        </div>
        <template v-if="isGroupOwner">
          <textarea
            v-model="announcementDraft"
            rows="3"
            placeholder="发布置顶群公告（例如约考或模拟安排）..."
            class="w-full rounded-lg border border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface-muted,#f8fafc)] dark:bg-slate-900 dark:text-slate-100 p-2 text-xs outline-none focus-visible:ring-2 focus-visible:ring-blue-500"
          />
          <button
            type="button"
            class="w-full py-1.5 rounded-lg bg-blue-600 hover:bg-blue-700 text-white text-xs font-semibold cursor-pointer"
            @click="$emit('save-announcement', announcementDraft)"
          >保存并通知群成员</button>
        </template>
        <p v-else class="text-xs text-slate-600 dark:text-slate-300 bg-slate-50 dark:bg-slate-900 rounded-lg p-2.5">
          {{ conversation?.announcement || '暂无群公告' }}
        </p>
      </div>

      <div class="space-y-2">
        <div class="text-xs font-semibold">群成员（{{ members.length }}）</div>
        <div
          v-for="m in members"
          :key="m.userId"
          class="flex items-center justify-between gap-2 px-2 py-1.5 rounded-lg bg-slate-50/80 dark:bg-slate-900/50 text-xs"
        >
          <div class="flex items-center gap-2 min-w-0">
            <span class="size-2 rounded-full shrink-0" :class="m.online ? 'bg-emerald-500' : 'bg-slate-300'" />
            <span class="truncate font-medium">{{ m.displayName }}</span>
          </div>
          <span
            class="text-[10px] px-1.5 py-0.5 rounded shrink-0"
            :class="m.memberRole === 'OWNER'
              ? 'bg-amber-100 text-amber-800 dark:bg-amber-950/60 dark:text-amber-300 font-semibold'
              : 'bg-slate-200/70 text-slate-600 dark:bg-slate-800 dark:text-slate-300'"
          >{{ m.memberRole === 'OWNER' ? '群主' : roleLabel(m.roleCode) }}</span>
        </div>
      </div>
    </div>

    <!-- Tab 3: Group AI Summary (#8B) -->
    <div v-else-if="tab === 'summary' && isGroup" data-testid="group-summary-panel" class="flex-1 min-h-0 flex flex-col text-xs">
      <div class="flex-1 min-h-0 overflow-y-auto p-3 space-y-3 chat-scroller">
      <!-- Scope & Action Header -->
      <div class="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-[var(--ws-border,#e2e8f0)] bg-slate-50/80 dark:bg-slate-900/60 p-2">
        <div class="flex items-center gap-1" role="group" aria-label="群总结消息范围">
          <button
            v-for="opt in [20, 50]"
            :key="opt"
            type="button"
            :data-testid="`group-summary-limit-${opt}`"
            :disabled="summaryLoading"
            class="rounded-md border px-2 py-0.5 text-[11px] font-medium transition-colors cursor-pointer disabled:opacity-50"
            :class="summaryLimit === opt
              ? 'border-blue-600 bg-blue-600 text-white'
              : 'border-[var(--ws-border,#e2e8f0)] bg-white dark:bg-slate-900 text-slate-600 dark:text-slate-300 hover:border-blue-400'"
            @click="selectSummaryLimit(opt)"
          >
            近 {{ opt }} 条
          </button>
        </div>

        <button
          type="button"
          data-testid="group-summary-generate-btn"
          class="rounded-md bg-blue-600 hover:bg-blue-700 disabled:opacity-50 px-2.5 py-1 text-[11px] font-semibold text-white cursor-pointer"
          :disabled="summaryLoading || summaryCooldown > 0"
          @click="loadGroupSummary({ forceRefresh: Boolean(summaryData) })"
        >
          <template v-if="summaryLoading">提炼中...</template>
          <template v-else-if="summaryCooldown > 0">冷却中 ({{ summaryCooldown }}s)</template>
          <template v-else>{{ summaryData ? '重新提炼' : '提炼群重点' }}</template>
        </button>
      </div>

      <!-- Loading -->
      <div v-if="summaryLoading && !summaryData" data-testid="group-summary-loading" class="rounded-lg border border-[var(--ws-border,#e2e8f0)] p-4 text-center text-slate-500 dark:text-slate-400 space-y-1.5">
        <div class="font-medium text-slate-700 dark:text-slate-200">正在提炼近 {{ summaryLimit }} 条群消息重点…</div>
        <div class="text-[11px]">仅分析您可见水位线内的有效群消息</div>
      </div>

      <!-- Error -->
      <div v-else-if="summaryError && !summaryData" data-testid="group-summary-error" class="rounded-lg border border-rose-200 dark:border-rose-900 bg-rose-50/70 dark:bg-rose-950/30 p-3 space-y-2 text-rose-700 dark:text-rose-300">
        <p>{{ summaryError }}</p>
        <button
          type="button"
          data-testid="group-summary-retry-btn"
          class="rounded-md border border-rose-300 dark:border-rose-800 px-2.5 py-1 text-[11px] font-medium cursor-pointer"
          @click="loadGroupSummary({ forceRefresh: false })"
        >重试</button>
      </div>

      <!-- Insufficient Messages -->
      <div
        v-else-if="summaryData && summaryData.status === 'INSUFFICIENT_MESSAGES'"
        data-testid="group-summary-insufficient"
        class="rounded-lg border border-dashed border-[var(--ws-border,#e2e8f0)] bg-slate-50/60 dark:bg-slate-900/40 p-4 text-center text-slate-500 dark:text-slate-400 space-y-1"
      >
        <div class="font-semibold text-slate-700 dark:text-slate-200">有效消息不足 3 条</div>
        <p class="text-[11px]">当前可见水位线内仅 {{ summaryData.analyzedCount ?? 0 }} 条有效群消息，聊得更充分后再提炼群重点吧。</p>
      </div>

      <!-- Ready Summary Content -->
      <div v-else-if="summaryData && summaryData.status === 'READY'" data-testid="group-summary-content" class="space-y-3">
        <div v-if="summaryError" class="rounded-lg border border-amber-200 dark:border-amber-900 bg-amber-50/70 dark:bg-amber-950/30 p-2 text-[11px] text-amber-800 dark:text-amber-300">
          刷新失败（已保留上次总结）：{{ summaryError }}
        </div>

        <div class="rounded-lg border border-blue-200/80 dark:border-blue-900/60 bg-blue-50/50 dark:bg-blue-950/25 p-2.5 space-y-1">
          <div class="flex flex-wrap items-center justify-between gap-1 text-[10.5px] text-slate-500 dark:text-slate-400">
            <span class="tabular-nums">已分析 {{ summaryData.analyzedCount ?? 0 }} 条<template v-if="summaryData.timeRange"> · {{ summaryData.timeRange }}</template></span>
            <span>
              {{ summaryData.source === 'LLM' ? 'AI 总结' : '规则提炼' }}
              <template v-if="summaryData.cached"> · 缓存</template>
            </span>
          </div>
          <p class="text-[12.5px] font-semibold leading-snug text-slate-800 dark:text-slate-100">
            {{ summaryData.headline }}
          </p>
        </div>

        <div v-if="(summaryData.keyPoints || []).length" class="space-y-1">
          <div class="font-semibold text-slate-700 dark:text-slate-200">📌 核心要点</div>
          <ul class="space-y-1 rounded-lg border border-[var(--ws-border,#e2e8f0)] bg-slate-50/60 dark:bg-slate-900/40 p-2.5 text-slate-700 dark:text-slate-200">
            <li v-for="(item, idx) in summaryData.keyPoints" :key="`kp-${idx}`" class="leading-relaxed">
              {{ idx + 1 }}. {{ item }}
            </li>
          </ul>
        </div>

        <div v-if="(summaryData.actionItems || []).length" class="space-y-1">
          <div class="font-semibold text-emerald-700 dark:text-emerald-400">✅ 待办安排</div>
          <ul class="space-y-1 rounded-lg border border-emerald-200/70 dark:border-emerald-900/50 bg-emerald-50/40 dark:bg-emerald-950/20 p-2.5 text-slate-700 dark:text-slate-200">
            <li v-for="(item, idx) in summaryData.actionItems" :key="`act-${idx}`" class="leading-relaxed">
              • {{ item }}
            </li>
          </ul>
        </div>

        <div v-if="(summaryData.unresolvedQuestions || []).length" class="space-y-1">
          <div class="font-semibold text-amber-700 dark:text-amber-400">❓ 待确认问题</div>
          <ul class="space-y-1 rounded-lg border border-amber-200/70 dark:border-amber-900/50 bg-amber-50/40 dark:bg-amber-950/20 p-2.5 text-slate-700 dark:text-slate-200">
            <li v-for="(item, idx) in summaryData.unresolvedQuestions" :key="`uq-${idx}`" class="leading-relaxed">
              • {{ item }}
            </li>
          </ul>
        </div>

        <div v-if="summaryData.essenceDraft" class="space-y-1">
          <div class="font-semibold text-slate-700 dark:text-slate-200">📝 可发布群精华草稿</div>
          <p
            data-testid="group-summary-essence-draft"
            class="rounded-lg border border-[var(--ws-border,#e2e8f0)] bg-slate-50/70 dark:bg-slate-900/60 p-2.5 text-[11.5px] leading-relaxed text-slate-700 dark:text-slate-200 whitespace-pre-wrap"
          >{{ summaryData.essenceDraft }}</p>
        </div>

        <!-- Read-only notice -->
        <div
          v-if="readOnly"
          data-testid="group-summary-readonly-tip"
          class="rounded-lg border border-amber-200/80 dark:border-amber-900/60 bg-amber-50/60 dark:bg-amber-950/25 p-2 text-[11px] text-amber-800 dark:text-amber-300"
        >
          您当前处于只读历史视角，仅可查阅退群前水位线内的群总结，不可发送或设为精华。
        </div>
      </div>

      <!-- Idle prompt if somehow not auto-triggered -->
      <div v-else class="rounded-lg border border-dashed border-[var(--ws-border,#e2e8f0)] p-4 text-center text-slate-500 dark:text-slate-400">
        点击上方「提炼群重点」，快速汇总近 {{ summaryLimit }} 条群聊结论与待办。
      </div>
      </div>

      <!-- Sticky bottom write actions (always visible without scrolling) -->
      <div
        v-if="!readOnly && summaryData && summaryData.status === 'READY' && summaryData.essenceDraft"
        data-testid="group-summary-write-actions"
        class="shrink-0 space-y-2 p-3 border-t border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface,#ffffff)]"
      >
        <!-- Step 2 partial-failure retry mode: NEVER resend group message -->
        <div
          v-if="summaryPinFailed && pendingRetryPinMsgId"
          data-testid="group-summary-retry-pin-box"
          class="rounded-lg border border-amber-300 dark:border-amber-800 bg-amber-50/80 dark:bg-amber-950/35 p-2.5 space-y-2"
        >
          <p class="text-[11px] text-amber-900 dark:text-amber-200 leading-relaxed">
            群总结已发送到群聊，但设为群精华未成功：{{ summaryPublishError || '可能已达 5 条群精华上限' }}。点击下方按钮仅重试设为群精华，不会重复发消息。
          </p>
          <button
            type="button"
            data-testid="group-summary-retry-pin-btn"
            :disabled="publishingSummary"
            class="w-full py-1.5 rounded-lg bg-amber-600 hover:bg-amber-700 disabled:opacity-50 text-white text-xs font-semibold cursor-pointer"
            @click="$emit('retry-pin-summary')"
          >
            {{ publishingSummary ? '正在重试设为精华...' : '重试设为群精华' }}
          </button>
        </div>

        <template v-else>
          <!-- Real-time 5-essence cap reminder using live pinnedEssenceCount -->
          <div
            v-if="canPinSummaryAsEssence && isEssenceFull"
            data-testid="group-summary-essence-full-tip"
            class="rounded-lg border border-amber-200 dark:border-amber-900 bg-amber-50/70 dark:bg-amber-950/30 p-2 text-[11px] text-amber-800 dark:text-amber-300"
          >
            当前群精华已满 {{ pinnedEssenceCount }}/{{ effectiveMaxPinned }} 条，请先取消 1 条旧精华再置顶，或先「仅发送到群」。
          </div>

          <button
            v-if="canPinSummaryAsEssence && !isEssenceFull"
            type="button"
            data-testid="group-summary-publish-pin-btn"
            :disabled="publishingSummary"
            class="w-full py-1.5 rounded-lg bg-blue-600 hover:bg-blue-700 disabled:opacity-50 text-white text-xs font-semibold cursor-pointer"
            @click="$emit('publish-summary', { content: summaryData.essenceDraft, pinAsEssence: true })"
          >
            {{ publishingSummary ? '发布中...' : '✨ 发送到群并设为群精华' }}
          </button>

          <div class="grid grid-cols-2 gap-1.5">
            <button
              type="button"
              data-testid="group-summary-fill-btn"
              :disabled="publishingSummary"
              class="py-1.5 rounded-lg border border-[var(--ws-border,#e2e8f0)] hover:bg-slate-50 dark:hover:bg-slate-800 text-xs font-medium cursor-pointer disabled:opacity-50"
              @click="$emit('fill-draft', summaryData.essenceDraft)"
            >填入输入框</button>

            <button
              v-if="canPinSummaryAsEssence"
              type="button"
              data-testid="group-summary-send-only-btn"
              :disabled="publishingSummary"
              class="py-1.5 rounded-lg border border-blue-200 dark:border-blue-800 bg-blue-50/60 dark:bg-blue-950/40 text-blue-700 dark:text-blue-300 hover:bg-blue-100 dark:hover:bg-blue-900/50 text-xs font-medium cursor-pointer disabled:opacity-50"
              @click="$emit('publish-summary', { content: summaryData.essenceDraft, pinAsEssence: false })"
            >仅发送到群</button>
          </div>
        </template>
      </div>
    </div>

    <!-- Tab 4: Group Read Details -->
    <div v-else-if="tab === 'read' && readDetail" class="flex-1 min-h-0 overflow-y-auto p-3 space-y-4 chat-scroller text-xs">
      <div>
        <div class="font-semibold text-emerald-700 dark:text-emerald-400 mb-1.5">
          已读成员（{{ readDetail.readCount }}）
        </div>
        <div class="flex flex-wrap gap-1.5">
          <span
            v-for="m in readDetail.readMembers"
            :key="`r-${m.userId}`"
            class="rounded-full bg-emerald-50 dark:bg-emerald-950/40 text-emerald-700 dark:text-emerald-300 px-2.5 py-0.5"
          >{{ m.displayName }}</span>
          <span v-if="!readDetail.readMembers?.length" class="text-slate-400">暂无</span>
        </div>
      </div>
      <div>
        <div class="font-semibold text-slate-600 dark:text-slate-300 mb-1.5">
          未读成员（{{ readDetail.unreadCount }}）
        </div>
        <div class="flex flex-wrap gap-1.5">
          <span
            v-for="m in readDetail.unreadMembers"
            :key="`u-${m.userId}`"
            class="rounded-full bg-slate-100 dark:bg-slate-800 text-slate-600 dark:text-slate-300 px-2.5 py-0.5"
          >{{ m.displayName }}</span>
          <span v-if="!readDetail.unreadMembers?.length" class="text-slate-400">全部已读</span>
        </div>
      </div>
    </div>
  </aside>
</template>

<script setup>
import { computed, onBeforeUnmount, ref, watch } from 'vue'
import { chatSearchMessages } from '@/api/chat'

const props = defineProps({
  open: { type: Boolean, default: false },
  initialTab: { type: String, default: 'search' },
  conversation: { type: Object, default: null },
  members: { type: Array, default: () => [] },
  readDetail: { type: Object, default: null },
  isGroup: { type: Boolean, default: false },
  isGroupOwner: { type: Boolean, default: false },
  readOnly: { type: Boolean, default: false },
  pinnedEssenceCount: { type: Number, default: 0 },
  publishingSummary: { type: Boolean, default: false },
  pendingRetryPinMsgId: { type: [Number, String], default: null },
  summaryPinFailed: { type: Boolean, default: false },
  summaryPublishError: { type: String, default: '' },
})

const emit = defineEmits([
  'close',
  'locate-message',
  'save-announcement',
  'fill-draft',
  'publish-summary',
  'retry-pin-summary',
  'reset-publish-state',
])

const tab = ref(props.initialTab)
const keyword = ref('')
const cardsOnly = ref(false)
const searching = ref(false)
const hasSearched = ref(false)
const searchResults = ref([])
const announcementDraft = ref('')
const summaryLimit = ref(50)
const summaryLoading = ref(false)
const summaryError = ref('')
const summaryData = ref(null)
const summaryCooldown = ref(0)

const summaryCooldownByConv = new Map()
let searchDebounceTimer = null
let summaryCooldownTimer = null
let summarySeq = 0
let disposed = false

const effectiveMaxPinned = computed(() => Number(summaryData.value?.maxPinnedCount) || 5)
const canPinSummaryAsEssence = computed(() =>
  props.isGroup
  && props.isGroupOwner
  && !props.readOnly
  && summaryData.value?.canPinEssence !== false,
)
const isEssenceFull = computed(() => props.pinnedEssenceCount >= effectiveMaxPinned.value)

function clearSearchTimer() {
  if (searchDebounceTimer !== null) {
    globalThis.clearTimeout(searchDebounceTimer)
    searchDebounceTimer = null
  }
}

function stopSummaryCooldownTimer() {
  if (summaryCooldownTimer !== null) {
    globalThis.clearInterval(summaryCooldownTimer)
    summaryCooldownTimer = null
  }
}

function syncSummaryCooldown(convId) {
  stopSummaryCooldownTimer()
  const key = String(convId ?? '')
  if (!key) {
    summaryCooldown.value = 0
    return
  }
  const deadline = summaryCooldownByConv.get(key) || 0
  const tick = () => {
    const left = Math.max(0, Math.ceil((deadline - Date.now()) / 1000))
    summaryCooldown.value = left
    if (left <= 0) {
      summaryCooldownByConv.delete(key)
      stopSummaryCooldownTimer()
    }
  }
  tick()
  if (summaryCooldown.value > 0) {
    summaryCooldownTimer = globalThis.setInterval(tick, 1000)
  }
}

function recordSummaryCooldown(convId, seconds) {
  const sec = Math.max(0, Math.ceil(Number(seconds) || 0))
  const key = String(convId ?? '')
  if (!key || sec <= 0) return
  summaryCooldownByConv.set(key, Date.now() + sec * 1000)
  syncSummaryCooldown(convId)
}

async function loadGroupSummary({ forceRefresh = false } = {}) {
  const convId = props.conversation?.id
  if (!convId || !props.isGroup) return
  const seq = ++summarySeq
  summaryLoading.value = true
  summaryError.value = ''
  if (forceRefresh) {
    emit('reset-publish-state')
  }

  try {
    // Dynamic import avoids pulling request.js -> vue-router during top-level test module load
    const { chatAiGroupSummary } = await import('@/api/copilot')
    const res = await chatAiGroupSummary(
      convId,
      { limit: summaryLimit.value, forceRefresh },
      { silentError: true },
    )
    if (disposed || seq !== summarySeq || props.conversation?.id !== convId) return
    summaryData.value = res && typeof res === 'object' ? res : null
    if (Number(res?.cooldownRemainingSeconds) > 0) {
      recordSummaryCooldown(convId, res.cooldownRemainingSeconds)
    }
  } catch (err) {
    if (disposed || seq !== summarySeq || props.conversation?.id !== convId) return
    summaryError.value = err?.displayMessage || err?.message || '群聊总结生成失败，请稍后重试'
  } finally {
    if (!disposed && seq === summarySeq) {
      summaryLoading.value = false
    }
  }
}

function selectSummaryLimit(nextLimit) {
  if (summaryLimit.value === nextLimit) return
  summaryLimit.value = nextLimit
  emit('reset-publish-state')
  void loadGroupSummary({ forceRefresh: false })
}

watch(() => props.conversation?.announcement, (val) => {
  announcementDraft.value = val || ''
}, { immediate: true })

watch(() => props.conversation?.id, (nextId) => {
  clearSearchTimer()
  searchResults.value = []
  hasSearched.value = false
  keyword.value = ''
  summarySeq += 1
  summaryLoading.value = false
  summaryError.value = ''
  summaryData.value = null
  syncSummaryCooldown(nextId)
})

watch(() => props.isGroup, (group) => {
  if (!group && (tab.value === 'group' || tab.value === 'summary')) {
    tab.value = 'search'
  }
})

watch(
  [() => props.open, () => props.initialTab],
  ([isOpen, nextTab]) => {
    if (isOpen && nextTab) {
      tab.value = nextTab
    }
  },
)

watch(
  [() => props.open, tab, () => props.conversation?.id],
  ([isOpen, activeTab, convId]) => {
    if (!isOpen || activeTab !== 'summary' || !props.isGroup || !convId) return
    syncSummaryCooldown(convId)
    const alreadyForConv = summaryData.value && Number(summaryData.value.conversationId) === Number(convId)
    if (!alreadyForConv && !summaryLoading.value) {
      void loadGroupSummary({ forceRefresh: false })
    }
  },
  { immediate: true },
)

watch(keyword, (val) => {
  if (!props.open || tab.value !== 'search') return
  clearSearchTimer()
  const trimmed = String(val || '').trim()
  if (!trimmed && !cardsOnly.value) {
    searchResults.value = []
    hasSearched.value = false
    return
  }
  searchDebounceTimer = globalThis.setTimeout(() => {
    searchDebounceTimer = null
    void runSearch()
  }, 300)
})

onBeforeUnmount(() => {
  disposed = true
  summarySeq += 1
  clearSearchTimer()
  stopSummaryCooldownTimer()
})

async function runSearch() {
  clearSearchTimer()
  if (!props.conversation?.id) return
  searching.value = true
  hasSearched.value = true
  try {
    const res = await chatSearchMessages(props.conversation.id, {
      keyword: keyword.value.trim() || undefined,
      cardsOnly: cardsOnly.value,
      limit: 30,
    })
    searchResults.value = Array.isArray(res) ? res : []
  } catch {
    searchResults.value = []
  } finally {
    searching.value = false
  }
}

function roleLabel(role) {
  return { ADMIN: '管理员', SCHOOL: '驾校', COACH: '教练', STUDENT: '学员' }[role] || role || ''
}
</script>

<template>
  <aside
    v-if="open"
    data-testid="chat-right-drawer"
    class="absolute inset-y-0 right-0 z-20 w-[280px] max-w-[85vw] shadow-xl xl:static xl:z-auto xl:w-[270px] xl:shadow-none shrink-0 border-l border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface,#ffffff)] flex flex-col h-full min-h-0"
    aria-label="会话搜索与群信息"
  >
    <div class="px-3 py-2.5 border-b border-[var(--ws-border,#e2e8f0)] flex items-center justify-between gap-2 shrink-0">
      <div class="flex items-center gap-1">
        <button
          type="button"
          class="px-2 py-1 rounded-md text-xs font-semibold cursor-pointer"
          :class="tab === 'search' ? 'bg-blue-50 text-blue-600' : 'text-slate-500 hover:text-slate-800'"
          @click="tab = 'search'"
        >🔍 查记录</button>
        <button
          v-if="isGroup"
          type="button"
          class="px-2 py-1 rounded-md text-xs font-semibold cursor-pointer"
          :class="tab === 'group' ? 'bg-blue-50 text-blue-600' : 'text-slate-500 hover:text-slate-800'"
          @click="tab = 'group'"
        >👥 群信息</button>
        <button
          v-if="readDetail"
          type="button"
          class="px-2 py-1 rounded-md text-xs font-semibold cursor-pointer"
          :class="tab === 'read' ? 'bg-blue-50 text-blue-600' : 'text-slate-500 hover:text-slate-800'"
          @click="tab = 'read'"
        >已读名单</button>
      </div>
      <button type="button" class="text-slate-400 hover:text-slate-700 cursor-pointer px-1" aria-label="关闭抽屉" @click="$emit('close')">✕</button>
    </div>

    <!-- Tab 1: Search in conversation -->
    <div v-if="tab === 'search'" class="flex-1 min-h-0 flex flex-col p-3 gap-2.5">
      <div class="flex items-center gap-1.5">
        <input
          v-model="keyword"
          type="search"
          placeholder="搜索本会话历史..."
          class="flex-1 min-w-0 h-8 rounded-lg border border-[var(--ws-border,#e2e8f0)] px-2.5 text-xs outline-none focus-visible:ring-2 focus-visible:ring-blue-500"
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
            class="w-full rounded-lg border border-[var(--ws-border,#e2e8f0)] p-2 text-xs outline-none focus-visible:ring-2 focus-visible:ring-blue-500"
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
            :class="m.memberRole === 'OWNER' ? 'bg-amber-100 text-amber-800 font-semibold' : 'bg-slate-200/70 text-slate-600'"
          >{{ m.memberRole === 'OWNER' ? '群主' : roleLabel(m.roleCode) }}</span>
        </div>
      </div>
    </div>

    <!-- Tab 3: Group Read Details -->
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
import { onBeforeUnmount, ref, watch } from 'vue'
import { chatSearchMessages } from '@/api/chat'

const props = defineProps({
  open: { type: Boolean, default: false },
  initialTab: { type: String, default: 'search' },
  conversation: { type: Object, default: null },
  members: { type: Array, default: () => [] },
  readDetail: { type: Object, default: null },
  isGroup: { type: Boolean, default: false },
  isGroupOwner: { type: Boolean, default: false },
})

defineEmits(['close', 'locate-message', 'save-announcement'])

const tab = ref(props.initialTab)
const keyword = ref('')
const cardsOnly = ref(false)
const searching = ref(false)
const hasSearched = ref(false)
const searchResults = ref([])
const announcementDraft = ref('')
let searchDebounceTimer = null

function clearSearchTimer() {
  if (searchDebounceTimer !== null) {
    globalThis.clearTimeout(searchDebounceTimer)
    searchDebounceTimer = null
  }
}

watch(() => props.initialTab, (val) => {
  if (val) tab.value = val
})

watch(() => props.conversation?.announcement, (val) => {
  announcementDraft.value = val || ''
}, { immediate: true })

watch(() => props.conversation?.id, () => {
  clearSearchTimer()
  searchResults.value = []
  hasSearched.value = false
  keyword.value = ''
})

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
  clearSearchTimer()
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

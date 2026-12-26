<template>
  <div
    class="w-[330px] max-w-[90vw] rounded-xl border border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface,#ffffff)] shadow-xl overflow-hidden text-[var(--ws-ink,#0f172a)]"
    role="dialog"
    aria-label="选择表情或表情包"
  >
    <div class="flex items-center border-b border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface-muted,#f8fafc)] px-2 pt-2 gap-1">
      <button
        type="button"
        class="px-3 py-1.5 text-xs font-semibold rounded-t-lg transition-colors cursor-pointer"
        :class="activeTab === 'emoji' ? 'bg-[var(--ws-surface,#fff)] text-blue-600 border border-b-0 border-[var(--ws-border,#e2e8f0)]' : 'text-slate-500 hover:text-slate-800'"
        @click="activeTab = 'emoji'"
      >
        😊 常用 Emoji
      </button>
      <button
        v-for="pack in STICKER_PACKS"
        :key="pack.code"
        type="button"
        class="px-3 py-1.5 text-xs font-semibold rounded-t-lg transition-colors cursor-pointer"
        :class="activeTab === pack.code ? 'bg-[var(--ws-surface,#fff)] text-blue-600 border border-b-0 border-[var(--ws-border,#e2e8f0)]' : 'text-slate-500 hover:text-slate-800'"
        @click="activeTab = pack.code"
      >
        {{ pack.code === 'driving_pack' ? '🚗 ' : '✨ ' }}{{ pack.label }}
      </button>
    </div>

    <!-- Native Emoji Tab -->
    <div v-if="activeTab === 'emoji'" class="h-[240px] overflow-y-auto p-2.5 space-y-3 chat-scroller">
      <div v-if="recentEmojis.length">
        <div class="text-[11px] font-semibold text-slate-400 mb-1.5">最近使用</div>
        <div class="grid grid-cols-8 gap-1">
          <button
            v-for="e in recentEmojis"
            :key="`r-${e}`"
            type="button"
            class="min-w-8 min-h-8 grid place-items-center text-lg rounded-md hover:bg-blue-50 dark:hover:bg-slate-800 transition-colors cursor-pointer"
            @click="pickEmoji(e)"
          >{{ e }}</button>
        </div>
      </div>

      <div v-for="group in EMOJI_GROUPS" :key="group.code">
        <div class="text-[11px] font-semibold text-slate-400 mb-1.5">{{ group.label }}</div>
        <div class="grid grid-cols-8 gap-1">
          <button
            v-for="e in group.items"
            :key="`${group.code}-${e}`"
            type="button"
            class="min-w-8 min-h-8 grid place-items-center text-lg rounded-md hover:bg-blue-50 dark:hover:bg-slate-800 transition-colors cursor-pointer"
            @click="pickEmoji(e)"
          >{{ e }}</button>
        </div>
      </div>
    </div>

    <!-- Sticker Packs -->
    <div v-else class="h-[240px] overflow-y-auto p-2.5 chat-scroller">
      <div class="grid grid-cols-4 gap-2">
        <button
          v-for="sticker in currentPackItems"
          :key="`${sticker.packCode}:${sticker.stickerCode}`"
          type="button"
          class="flex flex-col items-center gap-1 p-1.5 rounded-lg hover:bg-blue-50/80 dark:hover:bg-slate-800 transition-transform active:scale-95 cursor-pointer"
          :data-testid="`sticker-${sticker.stickerCode}`"
          @click="$emit('select-sticker', sticker)"
        >
          <img
            :src="toSvgDataUri(sticker.svg)"
            :alt="sticker.label"
            class="size-14 rounded-lg select-none"
          />
          <span class="text-[11px] text-slate-600 dark:text-slate-300 truncate max-w-full">{{ sticker.label }}</span>
        </button>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, ref } from 'vue'
import { EMOJI_GROUPS, STICKER_PACKS } from '@/features/chat/stickerCatalog'

const RECENT_KEY = 'ydt.chat.recent_emojis.v1'

const emit = defineEmits(['select-emoji', 'select-sticker'])

const activeTab = ref('emoji')
const recentEmojis = ref(loadRecent())

const currentPackItems = computed(() => {
  const found = STICKER_PACKS.find((p) => p.code === activeTab.value)
  return found ? found.items : []
})

function loadRecent() {
  try {
    const arr = JSON.parse(localStorage.getItem(RECENT_KEY) || '[]')
    return Array.isArray(arr) ? arr.slice(0, 16) : []
  } catch {
    return []
  }
}

function pickEmoji(emoji) {
  const next = [emoji, ...recentEmojis.value.filter((x) => x !== emoji)].slice(0, 16)
  recentEmojis.value = next
  try {
    localStorage.setItem(RECENT_KEY, JSON.stringify(next))
  } catch {
    // ignore
  }
  emit('select-emoji', emoji)
}

function toSvgDataUri(svg) {
  return `data:image/svg+xml;charset=utf-8,${encodeURIComponent(svg)}`
}
</script>

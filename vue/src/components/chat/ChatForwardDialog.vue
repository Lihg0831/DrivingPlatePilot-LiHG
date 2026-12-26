<template>
  <div
    v-if="open"
    class="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/45 p-4"
    role="dialog"
    aria-modal="true"
    aria-label="转发消息"
    @click.self="$emit('close')"
  >
    <div class="w-full max-w-md rounded-2xl border border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface,#ffffff)] shadow-2xl overflow-hidden">
      <div class="px-4 py-3 border-b border-[var(--ws-border,#e2e8f0)] flex items-center justify-between">
        <h3 class="text-sm font-semibold">转发消息（最多选择 5 个活跃会话）</h3>
        <button type="button" class="text-slate-400 hover:text-slate-700 cursor-pointer px-1" aria-label="关闭" @click="$emit('close')">✕</button>
      </div>

      <div class="p-3 border-b border-[var(--ws-border,#e2e8f0)] bg-[var(--ws-surface-muted,#f8fafc)] text-xs text-slate-600 dark:text-slate-300 truncate">
        内容预览：{{ previewText }}
      </div>

      <div class="max-h-64 overflow-y-auto p-2 space-y-1 chat-scroller">
        <label
          v-for="conv in eligibleConversations"
          :key="conv.id"
          class="flex items-center gap-2.5 px-3 py-2 rounded-lg hover:bg-[var(--ws-surface-muted,#f1f5f9)] cursor-pointer text-xs"
        >
          <input
            type="checkbox"
            :value="conv.id"
            v-model="selectedIds"
            :disabled="!selectedIds.includes(conv.id) && selectedIds.length >= 5"
            class="size-4 accent-blue-600"
          />
          <span class="font-medium truncate flex-1">{{ conv.title }}</span>
          <span class="text-[11px] text-slate-400">{{ convTypeLabel(conv.convType) }}</span>
        </label>
        <div v-if="!eligibleConversations.length" class="py-8 text-center text-xs text-slate-400">
          暂无可转发的活跃会话
        </div>
      </div>

      <div class="px-4 py-3 border-t border-[var(--ws-border,#e2e8f0)] flex items-center justify-end gap-2">
        <button
          type="button"
          class="px-3 py-1.5 rounded-lg border border-[var(--ws-border,#e2e8f0)] text-xs font-medium hover:bg-[var(--ws-surface-muted,#f8fafc)] cursor-pointer"
          @click="$emit('close')"
        >取消</button>
        <button
          type="button"
          class="px-3.5 py-1.5 rounded-lg bg-blue-600 hover:bg-blue-700 text-white text-xs font-semibold disabled:opacity-50 cursor-pointer"
          :disabled="!selectedIds.length || submitting"
          @click="confirmForward"
        >{{ submitting ? '转发中...' : `确认转发 (${selectedIds.length})` }}</button>
      </div>
    </div>
  </div>
</template>

<script setup>
import { computed, ref, watch } from 'vue'

const props = defineProps({
  open: { type: Boolean, default: false },
  message: { type: Object, default: null },
  conversations: { type: Array, default: () => [] },
  submitting: { type: Boolean, default: false },
})

const emit = defineEmits(['close', 'confirm'])

const selectedIds = ref([])

watch(() => props.open, (v) => {
  if (v) selectedIds.value = []
})

const eligibleConversations = computed(() =>
  props.conversations.filter((c) => {
    if (c.status !== 'ACTIVE' || c.membershipStatus !== 'ACTIVE') return false
    if (props.message?.msgType === 'CARD_SCHOOL_INQUIRY') {
      return c.convType === 'SCHOOL_COACH_GROUP' || (c.convType === 'DIRECT' && c.peerRole === 'COACH')
    }
    return true
  }),
)

const previewText = computed(() => props.message?.content || '[消息]')

function convTypeLabel(type) {
  if (type === 'SCHOOL_COACH_GROUP') return '教练协同群'
  if (type === 'COACH_STUDENT_GROUP') return '练车群'
  if (type === 'GUEST_INQUIRY') return '招生咨询'
  return '单聊'
}

function confirmForward() {
  if (!selectedIds.value.length) return
  emit('confirm', [...selectedIds.value])
}
</script>

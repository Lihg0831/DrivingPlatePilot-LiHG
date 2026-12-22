<template>
  <div class="conversation-list" :aria-busy="loading">
    <div class="conversation-toolbar">
      <span class="conversation-heading">对话记录</span>
      <el-button type="primary" size="small" :icon="Plus" @click="$emit('create')">
        新建对话
      </el-button>
    </div>

    <div v-loading="loading" class="conversation-items">
      <el-empty v-if="!loading && !conversations.length" description="暂无对话" :image-size="56" />
      <div
        v-for="conversation in conversations"
        v-else
        :key="conversation.id"
        :class="['conversation-item', { active: conversation.id === activeId }]"
        :data-conversation-id="conversation.id"
      >
        <button class="conversation-select" type="button" @click="$emit('select', conversation.id)">
          <span class="conversation-copy">
            <span class="conversation-title">{{ conversation.title || '新对话' }}</span>
            <span class="conversation-time">{{ formatTime(conversation.updateTime || conversation.lastMessageAt) }}</span>
          </span>
        </button>
        <el-tooltip content="删除对话" placement="top">
          <el-button
            class="conversation-delete"
            text
            :icon="Delete"
            aria-label="删除对话"
            @click="$emit('delete', conversation.id)"
          />
        </el-tooltip>
      </div>
    </div>
  </div>
</template>

<script setup>
import { Delete, Plus } from '@element-plus/icons-vue'

defineProps({
  conversations: { type: Array, default: () => [] },
  activeId: { type: [Number, String], default: null },
  loading: { type: Boolean, default: false },
})

defineEmits(['create', 'select', 'delete'])

function formatTime(value) {
  if (!value) return '尚未发送消息'
  const date = new Date(value)
  if (Number.isNaN(date.getTime())) return ''
  return new Intl.DateTimeFormat('zh-CN', {
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  }).format(date)
}
</script>

<style scoped>
.conversation-list {
  --el-color-primary: var(--hp-primary, #2563eb);
  --el-color-primary-light-3: #60a5fa;
  --el-color-primary-light-5: #93c5fd;
  --el-color-primary-light-7: #bfdbfe;
  --el-color-primary-light-8: #dbeafe;
  --el-color-primary-light-9: #eff6ff;
  --el-color-primary-dark-2: var(--hp-primary-hover, #1d4ed8);
  display: grid;
  grid-template-rows: auto minmax(0, 1fr);
  gap: 12px;
  min-width: 0;
  height: 100%;
}

.conversation-toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.conversation-heading {
  color: var(--hp-ink, #0f172a);
  font-size: 13.5px;
  font-weight: 700;
}

.conversation-items {
  display: grid;
  align-content: start;
  gap: 6px;
  min-height: 180px;
  overflow-y: auto;
  overscroll-behavior: contain;
  scrollbar-gutter: stable;
}

.conversation-item {
  position: relative;
  display: grid;
  grid-template-columns: minmax(0, 1fr) 30px;
  align-items: center;
  width: 100%;
  min-height: 54px;
  padding: 4px 4px 4px 0;
  border: 1px solid transparent;
  border-radius: 10px;
  background: var(--hp-surface, #ffffff);
  transition: border-color 160ms ease, background-color 160ms ease;
}

.conversation-item:hover {
  border-color: var(--hp-border, #e5e7eb);
  background: #f1f5f9;
}

.conversation-item.active {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: var(--hp-primary-tint, #eff6ff);
}

.conversation-item.active::before {
  content: "";
  position: absolute;
  inset-inline-start: 0;
  inset-block: 10px;
  width: 3px;
  border-radius: 0 3px 3px 0;
  background: var(--hp-primary, #2563eb);
}

.conversation-select {
  display: block;
  min-width: 0;
  height: 100%;
  padding: 4px 8px 4px 12px;
  border: 0;
  background: transparent;
  color: inherit;
  cursor: pointer;
  text-align: left;
}

.conversation-select:focus-visible {
  outline: 2px solid var(--hp-primary, #2563eb);
  outline-offset: -2px;
  border-radius: 8px;
}

.conversation-copy {
  display: grid;
  gap: 3px;
  min-width: 0;
}

.conversation-title {
  overflow: hidden;
  color: var(--hp-ink, #0f172a);
  font-size: 13px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.conversation-item.active .conversation-title {
  color: var(--hp-primary-hover, #1d4ed8);
}

.conversation-time {
  color: var(--hp-ink-muted, #64748b);
  font-size: 11px;
}

.conversation-delete {
  width: 30px;
  height: 30px;
  padding: 0;
  color: var(--hp-ink-muted, #64748b);
}

.conversation-delete:hover,
.conversation-delete:focus-visible {
  background: var(--hp-danger-tint, #fef2f2);
  color: var(--hp-danger, #dc2626);
  outline: none;
}
</style>

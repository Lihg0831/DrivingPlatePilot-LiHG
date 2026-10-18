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
  display: grid;
  grid-template-rows: auto minmax(0, 1fr);
  gap: 10px;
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
  color: #1f2937;
  font-size: 14px;
  font-weight: 700;
}

.conversation-items {
  display: grid;
  align-content: start;
  gap: 6px;
  min-height: 180px;
  overflow-y: auto;
}

.conversation-item {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 30px;
  align-items: center;
  width: 100%;
  min-height: 58px;
  padding: 4px 4px 4px 0;
  border: 1px solid #e5e7eb;
  border-radius: 6px;
  background: #fff;
}

.conversation-item:hover {
  border-color: #a7b8cc;
  background: #f8fafc;
}

.conversation-item.active {
  border-color: #2563eb;
  background: #eff6ff;
}

.conversation-select {
  display: block;
  min-width: 0;
  height: 100%;
  padding: 4px 8px 4px 10px;
  border: 0;
  background: transparent;
  color: inherit;
  cursor: pointer;
  text-align: left;
}

.conversation-copy {
  display: grid;
  gap: 4px;
  min-width: 0;
}

.conversation-title {
  overflow: hidden;
  color: #111827;
  font-size: 13px;
  font-weight: 600;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.conversation-time {
  color: #6b7280;
  font-size: 11px;
}

.conversation-delete {
  width: 30px;
  height: 30px;
  padding: 0;
  color: #6b7280;
}

.conversation-delete:hover,
.conversation-delete:focus-visible {
  background: #fee2e2;
  color: #dc2626;
  outline: none;
}
</style>

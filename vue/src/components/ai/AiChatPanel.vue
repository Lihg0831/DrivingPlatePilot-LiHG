<template>
  <div class="ai-panel">
    <header v-if="showHeader" class="ai-header">
      <div class="ai-heading-copy">
        <h2 class="section-title">AI 智能顾问</h2>
        <p class="ai-description">{{ description }}</p>
      </div>
      <el-tag type="success" effect="light" class="ai-badge">{{ roleLabel }}模式</el-tag>
    </header>

    <div :class="['ai-shell', { authenticated, 'is-sidebar-collapsed': authenticated && sidebarCollapsed }]">
      <aside v-if="authenticated && !sidebarCollapsed" class="ai-conversation-column">
        <AiConversationList
          :conversations="conversations"
          :active-id="activeConversationId"
          :loading="conversationsLoading"
          @create="handleCreate"
          @select="handleSelect"
          @delete="handleDelete"
        />
      </aside>

      <aside v-else-if="!authenticated" class="ai-prompt-column">
        <div class="ai-side-title" data-testid="ai-prompts-title">{{ promptSectionTitle }}</div>
        <div class="ai-prompts">
          <button
            v-for="prompt in displayPrompts"
            :key="prompt"
            class="ai-prompt"
            type="button"
            :disabled="sending"
            @click="handlePromptClick(prompt)"
          >
            {{ prompt }}
          </button>
        </div>
        <p class="ai-note">AI 建议仅供参考，具体安排以驾校通知为准。</p>
      </aside>

      <main class="ai-main">
        <div v-if="authenticated" class="ai-mobile-toolbar">
          <el-button :icon="Menu" @click="drawerVisible = true">对话记录</el-button>
          <el-button type="primary" :icon="Plus" @click="handleCreate">新建对话</el-button>
        </div>

        <div v-if="authenticated" class="ai-desktop-bar">
          <div class="ai-sidebar-controls">
            <button
              type="button"
              class="ai-sidebar-toggle"
              data-testid="toggle-conversation-sidebar"
              :aria-expanded="!sidebarCollapsed"
              :title="sidebarCollapsed ? '展开对话记录' : '收起对话记录，扩宽对话区'"
              @click="sidebarCollapsed = !sidebarCollapsed"
            >
              <PanelLeftOpen v-if="sidebarCollapsed" class="ai-toggle-icon" aria-hidden="true" />
              <PanelLeftClose v-else class="ai-toggle-icon" aria-hidden="true" />
              <span>{{ sidebarCollapsed ? '展开记录' : '收起记录' }}</span>
            </button>
            <button
              v-if="sidebarCollapsed"
              type="button"
              class="ai-collapsed-new-btn"
              data-testid="collapsed-new-conversation"
              @click="handleCreate"
            >
              + 新建对话
            </button>
          </div>
          <div class="ai-inline-prompts">
            <span
              v-if="displayPrompts.length"
              class="ai-inline-label"
              data-testid="ai-prompts-title"
            >{{ hasConversationMessages ? '推荐追问' : '推荐提问' }}</span>
            <button
              v-for="prompt in displayPrompts"
              :key="prompt"
              type="button"
              :title="prompt"
              :disabled="sending"
              @click="handlePromptClick(prompt)"
            >
              {{ prompt }}
            </button>
          </div>
        </div>

        <el-alert v-if="errorMessage" :title="errorMessage" type="error" show-icon :closable="false" />

        <div ref="messageViewport" v-loading="messagesLoading" class="ai-messages" aria-live="polite">
          <div v-if="hasEarlierMessages" class="ai-earlier">
            <el-button text :icon="Clock" :loading="messagesLoading" @click="loadEarlierMessages">
              加载更早消息
            </el-button>
          </div>
          <el-empty v-if="!messagesLoading && !messages.length" description="暂无消息" :image-size="72" />
          <article
            v-for="(message, index) in messages"
            :key="message.id || index"
            :class="['ai-bubble', message.role]"
          >
            <span class="ai-role">{{ message.role === 'user' ? '我' : 'AI' }}</span>
            <div
              v-if="message.role === 'assistant' && message.content?.trim()"
              class="ai-text ai-markdown"
              v-html="renderAssistantMarkdown(message.content)"
            />
            <div
              v-else-if="message.role === 'assistant' && message.streamState === 'streaming' && message.statusText"
              class="ai-stream-status"
              data-testid="ai-stream-status"
            >
              <span class="ai-status-dot" aria-hidden="true" />
              <span>{{ message.statusText }}</span>
            </div>
            <div v-else class="ai-text">
              {{ message.role === 'assistant' ? (message.streamState === 'streaming' ? '正在思考...' : '') : message.content }}
            </div>
            <el-button
              v-if="message.role === 'assistant' && message.streamState === 'partial' && message.retryable"
              text
              type="primary"
              :loading="sending"
              class="ai-retry"
              @click="retryLast"
            >
              重试本轮
            </el-button>
            <div v-if="message.role === 'assistant' && message.persistState === 'error'" class="ai-persist-error">
              {{ message.persistError || '回答已生成，但保存失败' }}
            </div>
            <div
              v-if="hasRagUnavailableNotice(message)"
              class="ai-capability-note"
              data-testid="rag-unavailable-notice"
            >
              本次回答未引用题库证据
            </div>
            <div
              v-if="message.role === 'assistant' && Array.isArray(message.dataSources) && message.dataSources.length"
              class="ai-data-sources"
              data-testid="ai-data-sources"
            >
              <span class="ai-data-sources-label">数据依据：</span>
              <span class="ai-data-sources-list">{{ message.dataSources.join(' · ') }}</span>
            </div>
            <div v-if="message.role === 'assistant' && message.sources?.length" class="ai-sources">
              <span class="ai-sources-title">题库依据</span>
              <ul>
                <li v-for="source in message.sources" :key="source.id || `${source.subject}-${source.questionId}`">
                  题目 {{ source.questionId }} · {{ source.chapter || `科目${source.subject}` }}
                </li>
              </ul>
            </div>
          </article>
        </div>

        <div class="ai-input-area">
          <el-input
            v-model="input"
            type="textarea"
            :autosize="{ minRows: 2, maxRows: 4 }"
            placeholder="例如：科目二练车如何安排更高效？（Enter 发送，Shift+Enter 换行）"
            @keydown="handleKeydown"
          />
          <div class="ai-actions">
            <el-button v-if="!authenticated && messages.length" text :icon="Delete" @click="clearGuest">
              清空
            </el-button>
            <el-button type="primary" :icon="Promotion" :loading="sending" :disabled="sending || !input.trim()" @click="handleSend">
              发送
            </el-button>
          </div>
        </div>
      </main>
    </div>

    <el-drawer
      v-model="drawerVisible"
      title="对话记录"
      size="min(86vw, 340px)"
      class="ai-history-drawer"
      append-to-body
    >
      <AiConversationList
        :conversations="conversations"
        :active-id="activeConversationId"
        :loading="conversationsLoading"
        @create="handleCreate"
        @select="handleSelect"
        @delete="handleDelete"
      />
    </el-drawer>
  </div>
</template>

<script setup>
import { computed, nextTick, ref, watch } from 'vue'
import { Clock, Delete, Menu, Plus, Promotion } from '@element-plus/icons-vue'
import { ElMessageBox } from 'element-plus'
import { PanelLeftClose, PanelLeftOpen } from 'lucide-vue-next'

import AiConversationList from './AiConversationList.vue'
import { renderSafeMarkdown } from '@/features/agent/safeMarkdown'
import { useAiChatSession } from '@/features/ai/useAiChatSession'
import { useUserStore } from '@/stores/user'

const props = defineProps({
  roleLabel: { type: String, required: true },
  description: { type: String, required: true },
  prompts: { type: Array, default: () => [] },
  showHeader: { type: Boolean, default: true },
})

const store = useUserStore()
const input = ref('')
const drawerVisible = ref(false)
const sidebarCollapsed = ref(false)
const messageViewport = ref(null)
const authenticated = computed(() => Boolean(store.token))

const {
  conversations,
  messages,
  activeConversationId,
  hasEarlierMessages,
  conversationsLoading,
  messagesLoading,
  sending,
  errorMessage,
  activeSuggestions,
  resetForIdentity,
  newConversation,
  selectConversation,
  loadEarlierMessages,
  sendStream,
  retryLast,
  removeConversation,
  clearGuest,
} = useAiChatSession({ token: computed(() => store.token), roleCode: computed(() => store.user?.roleCode || '') })

const displayPrompts = computed(() => (
  activeSuggestions.value.length ? activeSuggestions.value : props.prompts
))
const hasConversationMessages = computed(() => messages.value.length > 0)
const promptSectionTitle = computed(() => (hasConversationMessages.value ? '推荐追问' : '常见咨询'))

watch(
  () => `${store.token || 'guest'}:${store.user?.roleCode || 'GUEST'}`,
  () => {
    input.value = ''
    drawerVisible.value = false
    resetForIdentity()
  },
  { immediate: true },
)

watch(
  messages,
  async () => {
    await nextTick()
    const viewport = messageViewport.value
    if (viewport) viewport.scrollTop = viewport.scrollHeight
  },
  { deep: true },
)

async function handleCreate() {
  try {
    await newConversation()
    drawerVisible.value = false
  } catch {
    // The composable exposes the request error in the panel.
  }
}

async function handleSelect(id) {
  await selectConversation(id)
  drawerVisible.value = false
}

async function handleDelete(id) {
  try {
    await ElMessageBox.confirm('删除后无法恢复该对话。', '删除对话', {
      confirmButtonText: '删除',
      cancelButtonText: '取消',
      type: 'warning',
    })
    await removeConversation(id)
  } catch (error) {
    if (error !== 'cancel' && error !== 'close') {
      // Request errors are rendered through errorMessage.
    }
  }
}

async function handleSend() {
  const content = input.value.trim()
  if (!content || sending.value) return
  const beforeCount = messages.value.length
  const startedConversationId = activeConversationId.value
  const startedIdentity = `${store.token || 'guest'}:${store.user?.roleCode || 'GUEST'}`
  input.value = ''
  try {
    await sendStream(content)
  } catch {
    const sameIdentity = `${store.token || 'guest'}:${store.user?.roleCode || 'GUEST'}` === startedIdentity
    const sameConversation = startedConversationId == null || activeConversationId.value === startedConversationId
    if (sameIdentity && sameConversation && !input.value && messages.value.length <= beforeCount) {
      input.value = content
    }
  }
}

async function handlePromptClick(prompt) {
  const content = String(prompt || '').trim()
  if (!content || sending.value) return
  input.value = content
  await handleSend()
}

function renderAssistantMarkdown(content) {
  return renderSafeMarkdown(content)
}

function hasRagUnavailableNotice(message) {
  return message?.role === 'assistant'
    && Array.isArray(message.capabilities)
    && message.capabilities.includes('RAG_UNAVAILABLE')
}

function handleKeydown(event) {
  if (event.isComposing || event.keyCode === 229) return
  if (event.key === 'Enter' && !event.shiftKey && !event.altKey) {
    event.preventDefault()
    handleSend()
  }
}
</script>

<style scoped>
.ai-panel {
  min-width: 0;
}

.ai-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
}

.ai-heading-copy {
  min-width: 0;
}

.ai-description {
  margin: 4px 0 0;
  color: #64748b;
  line-height: 1.6;
}

.ai-badge {
  flex: none;
  font-weight: 600;
}

.ai-shell {
  display: grid;
  grid-template-columns: 220px minmax(0, 1fr);
  gap: 14px;
}

.ai-shell.is-sidebar-collapsed {
  grid-template-columns: minmax(0, 1fr);
}

.ai-conversation-column,
.ai-prompt-column {
  min-width: 0;
  height: 632px;
  padding: 12px;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  background: #f8fafc;
}

.ai-prompt-column {
  display: grid;
  grid-template-rows: auto auto 1fr;
  align-content: start;
  gap: 10px;
}

.ai-side-title {
  color: #1f2937;
  font-size: 13px;
  font-weight: 700;
}

.ai-prompts {
  display: grid;
  gap: 7px;
}

.ai-prompt,
.ai-inline-prompts button {
  min-width: 0;
  padding: 8px 10px;
  border: 1px solid #dbe3ec;
  border-radius: 6px;
  background: #fff;
  color: #334155;
  cursor: pointer;
  font-size: 12px;
  line-height: 1.45;
  text-align: left;
}

.ai-prompt:hover,
.ai-inline-prompts button:hover {
  border-color: #60a5fa;
  color: #1d4ed8;
}

.ai-prompt:disabled,
.ai-inline-prompts button:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.ai-note {
  align-self: end;
  margin: 0;
  color: #64748b;
  font-size: 12px;
  line-height: 1.6;
}

.ai-main {
  display: grid;
  gap: 10px;
  min-width: 0;
}

.ai-mobile-toolbar {
  display: none;
  justify-content: space-between;
  gap: 8px;
}

.ai-desktop-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.ai-sidebar-controls {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  flex: none;
}

.ai-sidebar-toggle,
.ai-collapsed-new-btn {
  display: inline-flex;
  align-items: center;
  gap: 5px;
  min-height: 32px;
  padding: 0 10px;
  border: 1px solid #dbe3ec;
  border-radius: 8px;
  background: #fff;
  color: #334155;
  cursor: pointer;
  font: inherit;
  font-size: 12px;
  font-weight: 600;
  white-space: nowrap;
  transition: border-color 160ms ease, background-color 160ms ease, color 160ms ease;
}

.ai-sidebar-toggle:hover {
  border-color: #60a5fa;
  color: #1d4ed8;
}

.ai-collapsed-new-btn {
  border-color: #2563eb;
  background: #2563eb;
  color: #fff;
}

.ai-collapsed-new-btn:hover {
  border-color: #1d4ed8;
  background: #1d4ed8;
}

.ai-toggle-icon {
  width: 14px;
  height: 14px;
  flex: none;
}

.ai-inline-prompts {
  display: flex;
  align-items: center;
  flex: 1;
  min-width: 0;
  gap: 6px;
  overflow-x: auto;
  padding-bottom: 2px;
}

.ai-inline-label {
  flex: 0 0 auto;
  color: #0e6b4b;
  font-size: 12px;
  font-weight: 600;
  white-space: nowrap;
}

.ai-inline-prompts button {
  flex: 0 0 auto;
  max-width: 240px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ai-messages {
  display: flex;
  flex-direction: column;
  height: 520px;
  padding: 16px;
  border: 1px solid #dbe3ec;
  border-radius: 8px;
  background: #f8fafc;
  overflow-y: auto;
  overscroll-behavior: contain;
  scrollbar-gutter: stable;
}

.authenticated .ai-messages {
  height: 500px;
}

.ai-earlier {
  display: flex;
  justify-content: center;
  margin-bottom: 6px;
}

.ai-bubble {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  width: min(94%, 920px);
  margin-bottom: 12px;
  padding: 12px 16px;
  border: 1px solid #e2e8f0;
  border-radius: 10px;
  background: #fff;
}

.ai-bubble.user {
  align-self: flex-end;
  width: fit-content;
  max-width: min(82%, 680px);
  min-width: 96px;
  border-color: #bfdbfe;
  background: #eff6ff;
}

.ai-role {
  color: #64748b;
  font-size: 12px;
  font-weight: 600;
}

.ai-text {
  min-width: 0;
  max-width: 100%;
  color: #111827;
  font-size: 14px;
  line-height: 1.68;
  overflow-wrap: anywhere;
  white-space: pre-wrap;
}

.ai-text.ai-markdown {
  white-space: normal;
}

.ai-markdown :deep(p) {
  margin: 0 0 8px;
}

.ai-markdown :deep(p:last-child),
.ai-markdown :deep(ul:last-child),
.ai-markdown :deep(ol:last-child),
.ai-markdown :deep(blockquote:last-child),
.ai-markdown :deep(pre:last-child),
.ai-markdown :deep(table:last-child) {
  margin-bottom: 0;
}

.ai-markdown :deep(h1),
.ai-markdown :deep(h2),
.ai-markdown :deep(h3),
.ai-markdown :deep(h4),
.ai-markdown :deep(h5),
.ai-markdown :deep(h6) {
  margin: 12px 0 6px;
  color: #0f172a;
  font-weight: 700;
  line-height: 1.4;
}

.ai-markdown :deep(h1) { font-size: 16px; }
.ai-markdown :deep(h2) { font-size: 15px; }
.ai-markdown :deep(h3),
.ai-markdown :deep(h4),
.ai-markdown :deep(h5),
.ai-markdown :deep(h6) { font-size: 14px; }

.ai-markdown :deep(strong) {
  color: #0f172a;
  font-weight: 700;
}

.ai-markdown :deep(ul),
.ai-markdown :deep(ol) {
  margin: 0 0 8px;
  padding-left: 20px;
}

.ai-markdown :deep(li) {
  margin: 3px 0;
  line-height: 1.65;
}

.ai-markdown :deep(blockquote) {
  margin: 6px 0 8px;
  padding: 6px 12px;
  border-left: 3px solid #94a3b8;
  border-radius: 0 6px 6px 0;
  background: #f8fafc;
  color: #475569;
}

.ai-markdown :deep(code) {
  padding: 1px 5px;
  border-radius: 4px;
  background: #f1f5f9;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12.5px;
}

.ai-markdown :deep(pre) {
  margin: 6px 0 8px;
  padding: 10px 12px;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  background: #f8fafc;
  overflow-x: auto;
}

.ai-markdown :deep(pre code) {
  padding: 0;
  background: transparent;
}

.ai-markdown :deep(table) {
  display: block;
  max-width: 100%;
  overflow-x: auto;
  margin: 6px 0 8px;
  border-collapse: collapse;
  font-size: 13px;
}

.ai-markdown :deep(th),
.ai-markdown :deep(td) {
  padding: 6px 8px;
  border: 1px solid #e2e8f0;
  text-align: left;
}

.ai-markdown :deep(th) {
  background: #f8fafc;
  font-weight: 600;
}

.ai-markdown :deep(a) {
  color: #0e6b4b;
  text-decoration: underline;
}

.ai-retry {
  align-self: flex-start;
  padding: 0;
}

.ai-persist-error {
  color: #b45309;
  font-size: 12px;
  line-height: 1.5;
}

.ai-capability-note {
  padding-top: 6px;
  border-top: 1px dashed #e2e8f0;
  color: #64748b;
  font-size: 12px;
  line-height: 1.5;
}

.ai-stream-status {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  color: #0e6b4b;
  font-size: 13px;
  font-weight: 500;
  line-height: 1.5;
}

.ai-status-dot {
  width: 8px;
  height: 8px;
  border-radius: 999px;
  background: #0e6b4b;
  flex: none;
  animation: ai-status-pulse 1.2s ease-in-out infinite;
}

@keyframes ai-status-pulse {
  0%, 100% {
    opacity: 1;
    transform: scale(1);
  }
  50% {
    opacity: 0.35;
    transform: scale(0.8);
  }
}

.ai-data-sources {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
  padding: 6px 10px;
  border: 1px solid #d1fae5;
  border-radius: 6px;
  background: #ecfdf5;
  color: #065f46;
  font-size: 12px;
  line-height: 1.5;
}

.ai-data-sources-label {
  font-weight: 600;
}

.ai-data-sources-list {
  color: #047857;
}

@media (prefers-reduced-motion: reduce) {
  .ai-status-dot {
    animation: none;
  }
}

.ai-sources {
  padding-top: 8px;
  border-top: 1px solid #e2e8f0;
  color: #475569;
  font-size: 12px;
}

.ai-sources-title {
  color: #1e3a5f;
  font-weight: 600;
}

.ai-sources ul {
  display: grid;
  gap: 3px;
  margin: 5px 0 0;
  padding-left: 18px;
}

.ai-input-area {
  display: grid;
  gap: 8px;
}

.ai-actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 8px;
}

@media (max-width: 900px) {
  .ai-shell,
  .ai-shell.authenticated {
    grid-template-columns: minmax(0, 1fr);
  }

  .ai-conversation-column {
    display: none;
  }

  .ai-prompt-column {
    height: auto;
  }

  .ai-mobile-toolbar {
    display: flex;
  }

  .ai-sidebar-controls {
    display: none;
  }

  .ai-messages,
  .authenticated .ai-messages {
    height: 400px;
  }
}

@media (max-width: 520px) {
  .ai-header {
    align-items: flex-start;
  }

  .ai-mobile-toolbar :deep(.el-button) {
    min-width: 0;
  }

  .ai-inline-prompts {
    max-width: 100%;
  }
}
</style>

<template>
  <div class="ai-panel">
    <header v-if="showHeader" class="ai-header">
      <div class="ai-heading-copy">
        <h2 class="section-title">AI 智能顾问</h2>
        <p class="ai-description">{{ description }}</p>
      </div>
      <el-tag type="success" effect="light" class="ai-badge">{{ roleLabel }}模式</el-tag>
    </header>

    <div :class="['ai-shell', { authenticated }]">
      <aside v-if="authenticated" class="ai-conversation-column">
        <AiConversationList
          :conversations="conversations"
          :active-id="activeConversationId"
          :loading="conversationsLoading"
          @create="handleCreate"
          @select="handleSelect"
          @delete="handleDelete"
        />
      </aside>

      <aside v-else class="ai-prompt-column">
        <div class="ai-side-title">常见咨询</div>
        <div class="ai-prompts">
          <button v-for="prompt in prompts" :key="prompt" class="ai-prompt" type="button" @click="input = prompt">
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

        <div v-if="authenticated" class="ai-inline-prompts">
          <button v-for="prompt in prompts" :key="prompt" type="button" @click="input = prompt">
            {{ prompt }}
          </button>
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
            <div class="ai-text">
              {{ message.content || (message.streamState === 'streaming' ? '正在思考...' : '') }}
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
            placeholder="例如：科目二练车如何安排更高效？"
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

    <el-drawer v-model="drawerVisible" title="对话记录" size="min(86vw, 340px)" class="ai-history-drawer">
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

import AiConversationList from './AiConversationList.vue'
import { useAiChatSession } from '@/features/ai/useAiChatSession'
import { useUserStore } from '@/stores/user'

defineProps({
  roleLabel: { type: String, required: true },
  description: { type: String, required: true },
  prompts: { type: Array, default: () => [] },
  showHeader: { type: Boolean, default: true },
})

const store = useUserStore()
const input = ref('')
const drawerVisible = ref(false)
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
  resetForIdentity,
  newConversation,
  selectConversation,
  loadEarlierMessages,
  sendStream,
  retryLast,
  removeConversation,
  clearGuest,
} = useAiChatSession({ token: computed(() => store.token), roleCode: computed(() => store.user?.roleCode || '') })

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
  try {
    await sendStream(content)
    input.value = ''
  } catch {
    // Keep the input available for retry.
  }
}

function hasRagUnavailableNotice(message) {
  return message?.role === 'assistant'
    && Array.isArray(message.capabilities)
    && message.capabilities.includes('RAG_UNAVAILABLE')
}

function handleKeydown(event) {
  if (event.key === 'Enter' && (event.ctrlKey || event.metaKey)) {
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
  grid-template-columns: minmax(220px, 280px) minmax(0, 1fr);
  gap: 16px;
}

.ai-conversation-column,
.ai-prompt-column {
  min-width: 0;
  height: 460px;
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

.ai-inline-prompts {
  display: flex;
  gap: 6px;
  overflow-x: auto;
  padding-bottom: 2px;
}

.ai-inline-prompts button {
  flex: 0 0 auto;
  max-width: 230px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ai-messages {
  display: flex;
  flex-direction: column;
  height: 460px;
  padding: 14px;
  border: 1px solid #dbe3ec;
  border-radius: 8px;
  background: #f8fafc;
  overflow-y: auto;
  overscroll-behavior: contain;
  scrollbar-gutter: stable;
}

.authenticated .ai-messages {
  height: 406px;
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
  width: min(90%, 760px);
  margin-bottom: 10px;
  padding: 10px 12px;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  background: #fff;
}

.ai-bubble.user {
  align-self: flex-end;
  border-color: #bfdbfe;
  background: #eff6ff;
}

.ai-role {
  color: #64748b;
  font-size: 12px;
}

.ai-text {
  color: #111827;
  font-size: 14px;
  line-height: 1.6;
  overflow-wrap: anywhere;
  white-space: pre-wrap;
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

  .ai-messages,
  .authenticated .ai-messages {
    height: 360px;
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
    display: none;
  }
}
</style>

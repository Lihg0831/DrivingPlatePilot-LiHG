<template>
  <div ref="panelRootRef" :class="['ai-panel', { 'ai-panel--hero': isHero }]">
    <header v-if="showHeader" class="ai-header">
      <div class="ai-heading-copy">
        <h2 class="section-title">AI 智能顾问</h2>
        <p class="ai-description">{{ description }}</p>
      </div>
      <el-tag type="primary" effect="light" class="ai-badge">{{ roleLabel }}模式</el-tag>
    </header>

    <div
      :class="[
        'ai-shell',
        {
          authenticated,
          'is-hero': isHero,
          'is-sidebar-collapsed': authenticated && sidebarCollapsed,
          'is-single-column': !authenticated && isHero,
        },
      ]"
    >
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

      <aside v-else-if="!authenticated && !isHero" class="ai-prompt-column">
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

        <div
          v-if="authenticated"
          :class="['ai-desktop-bar', { 'is-mobile-empty': !showInlinePrompts || !displayPrompts.length }]"
        >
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
          <div v-if="showInlinePrompts" class="ai-inline-prompts">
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

        <div v-if="errorMessage" class="ai-alert-wrap">
          <el-alert :title="errorMessage" type="error" show-icon :closable="false" />
        </div>

        <div
          ref="messageViewport"
          v-loading="messagesLoading"
          class="ai-messages"
          tabindex="-1"
          aria-live="polite"
          @scroll.passive="handleViewportScroll"
        >
          <div class="ai-messages-inner">
            <div v-if="hasEarlierMessages" class="ai-earlier">
              <el-button text :icon="Clock" :loading="messagesLoading" @click="loadEarlierMessages">
                加载更早消息
              </el-button>
            </div>

            <div v-if="!messagesLoading && !messages.length && isHero" class="ai-welcome" data-testid="ai-welcome">
              <div class="ai-welcome-badge" aria-hidden="true">
                <MessageSquareText class="ai-welcome-icon" />
              </div>
              <h3 class="ai-welcome-title">有什么驾考或选校问题，直接问我</h3>
              <p class="ai-welcome-sub">支持实时查询公开驾校评分与收费、科一/科四交规解析及备考规划</p>
              <div v-if="welcomePrompts.length" class="ai-welcome-grid">
                <button
                  v-for="prompt in welcomePrompts"
                  :key="prompt"
                  type="button"
                  class="ai-welcome-card"
                  :disabled="sending"
                  @click="handlePromptClick(prompt)"
                >
                  <span class="ai-welcome-card-text">{{ prompt }}</span>
                  <ArrowUpRight class="ai-welcome-card-arrow" aria-hidden="true" />
                </button>
              </div>
            </div>

            <el-empty v-else-if="!messagesLoading && !messages.length" description="暂无消息" :image-size="72" />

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
              <div
                v-if="message.role === 'assistant' && Array.isArray(message.charts) && message.charts.length"
                class="ai-inline-charts"
              >
                <ReviewTrendChart
                  v-for="(chart, chartIndex) in message.charts"
                  :key="`${chart.type || 'chart'}-${chart.scopeLabel || ''}-${chart.windowDays || ''}-${chartIndex}`"
                  :chart="chart"
                />
              </div>
              <AiActionCardList
                v-if="message.role === 'assistant' && Array.isArray(message.actionCards) && message.actionCards.length"
                :cards="message.actionCards"
                :message-id="message.id ?? index"
                :user-id="store.user?.id ?? null"
                @prefill-enroll="emit('prefill-enroll', $event)"
                @inquire-school="emit('inquire-school', $event)"
                @start-smart-drill="emit('start-smart-drill', $event)"
              />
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
                <span class="ai-sources-title">{{ sourcesHeading(message.sources) }}</span>
                <ul>
                  <li
                    v-for="source in message.sources"
                    :key="source.id || `${source.sourceType || 'Q'}-${source.documentId ?? source.questionId ?? source.subject}`"
                  >
                    {{ formatSourceLabel(source) }}
                  </li>
                </ul>
              </div>
            </article>

            <div v-if="showScrollToBottom" class="ai-scroll-bottom-anchor">
              <button
                ref="scrollToBottomBtnRef"
                type="button"
                class="ai-scroll-bottom-btn"
                data-testid="ai-scroll-to-bottom"
                aria-label="回到底部查看最新回复"
                @click="jumpToBottom"
              >
                <ArrowDown class="ai-scroll-bottom-icon" aria-hidden="true" />
                <span>回到底部</span>
              </button>
            </div>
          </div>
        </div>

        <div class="ai-composer-dock">
          <div
            v-if="showGuestHeroFollowups"
            class="ai-hero-followups"
            data-testid="ai-hero-followups"
          >
            <span class="ai-inline-label" data-testid="ai-prompts-title">推荐追问</span>
            <div class="ai-hero-followup-list">
              <button
                v-for="prompt in displayPrompts"
                :key="prompt"
                type="button"
                class="ai-followup-chip"
                :title="prompt"
                :disabled="sending"
                @click="handlePromptClick(prompt)"
              >
                {{ prompt }}
              </button>
            </div>
          </div>

          <div class="ai-input-area">
            <div class="ai-composer-shell">
              <el-input
                ref="inputRef"
                v-model="input"
                type="textarea"
                :autosize="{ minRows: 2, maxRows: isHero ? 5 : 4 }"
                placeholder="输入驾考或选校问题，例如：武汉哪家驾校评分最高、C1怎么收费？（Enter 发送，Shift+Enter 换行）"
                @keydown="handleKeydown"
              />
              <div class="ai-composer-footer">
                <span class="ai-composer-hint">
                  <template v-if="isHero && !authenticated">Enter 发送 · Shift+Enter 换行 · AI 建议仅供参考</template>
                  <template v-else>Enter 发送 · Shift+Enter 换行</template>
                </span>
                <div class="ai-actions">
                  <el-button v-if="!authenticated && messages.length" text :icon="Delete" @click="clearGuest">
                    清空
                  </el-button>
                  <el-button type="primary" :icon="Promotion" :loading="sending" :disabled="sending || !input.trim()" @click="handleSend">
                    发送
                  </el-button>
                </div>
              </div>
            </div>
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
import { computed, nextTick, onBeforeUnmount, ref, watch } from 'vue'
import { Clock, Delete, Menu, Plus, Promotion } from '@element-plus/icons-vue'
import { ElMessageBox } from 'element-plus'
import { ArrowDown, ArrowUpRight, MessageSquareText, PanelLeftClose, PanelLeftOpen } from 'lucide-vue-next'

import AiActionCardList from './AiActionCardList.vue'
import AiConversationList from './AiConversationList.vue'
import ReviewTrendChart from './ReviewTrendChart.vue'
import { renderSafeMarkdown } from '@/features/agent/safeMarkdown'
import { useAiChatSession } from '@/features/ai/useAiChatSession'
import { useUserStore } from '@/stores/user'

const props = defineProps({
  roleLabel: { type: String, required: true },
  description: { type: String, required: true },
  prompts: { type: Array, default: () => [] },
  showHeader: { type: Boolean, default: true },
  variant: {
    type: String,
    default: 'default',
    validator: (value) => value === 'default' || value === 'hero',
  },
})

const emit = defineEmits(['prefill-enroll', 'inquire-school', 'start-smart-drill'])

const store = useUserStore()
const panelRootRef = ref(null)
const inputRef = ref(null)
const input = ref('')
const drawerVisible = ref(false)
const sidebarCollapsed = ref(false)
const messageViewport = ref(null)
const scrollToBottomBtnRef = ref(null)
const shouldAutoScroll = ref(true)
const showScrollToBottom = ref(false)
const AUTO_SCROLL_THRESHOLD_PX = 48
let programmaticScrolling = false
let programmaticScrollFrame = null
let lastScrollTop = 0
const authenticated = computed(() => Boolean(store.token))
const isHero = computed(() => props.variant === 'hero')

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
const welcomePrompts = computed(() => displayPrompts.value.slice(0, 4))
const hasConversationMessages = computed(() => messages.value.length > 0)
const promptSectionTitle = computed(() => (hasConversationMessages.value ? '推荐追问' : '常见咨询'))
const showInlinePrompts = computed(() => !isHero.value || hasConversationMessages.value)
const showGuestHeroFollowups = computed(() => (
  isHero.value && !authenticated.value && hasConversationMessages.value && displayPrompts.value.length > 0
))

function isNearViewportBottom(viewport) {
  if (!viewport) return true
  const remaining = viewport.scrollHeight - viewport.scrollTop - viewport.clientHeight
  return remaining <= AUTO_SCROLL_THRESHOLD_PX
}

function cancelProgrammaticLock() {
  if (programmaticScrollFrame !== null) {
    if (typeof cancelAnimationFrame === 'function') {
      cancelAnimationFrame(programmaticScrollFrame)
    } else {
      clearTimeout(programmaticScrollFrame)
    }
    programmaticScrollFrame = null
  }
  programmaticScrolling = false
}

function scrollViewportToBottom() {
  const viewport = messageViewport.value
  if (!viewport) return
  cancelProgrammaticLock()
  programmaticScrolling = true
  viewport.scrollTop = viewport.scrollHeight
  lastScrollTop = viewport.scrollTop
  showScrollToBottom.value = false
  if (typeof requestAnimationFrame === 'function') {
    programmaticScrollFrame = requestAnimationFrame(() => {
      programmaticScrollFrame = null
      programmaticScrolling = false
    })
  } else {
    programmaticScrollFrame = setTimeout(() => {
      programmaticScrollFrame = null
      programmaticScrolling = false
    }, 0)
  }
}

function handleViewportScroll() {
  const viewport = messageViewport.value
  if (!viewport) return
  const currentTop = viewport.scrollTop
  const scrolledUp = currentTop < lastScrollTop
  if (programmaticScrolling) {
    if (!scrolledUp) {
      lastScrollTop = currentTop
      return
    }
    cancelProgrammaticLock()
  }
  // Ignore delayed layout-growth scroll events during streaming when the user has not scrolled upward
  if (shouldAutoScroll.value && sending.value && !scrolledUp) {
    lastScrollTop = currentTop
    return
  }
  lastScrollTop = currentTop
  const nearBottom = isNearViewportBottom(viewport)
  shouldAutoScroll.value = nearBottom
  if (nearBottom && showScrollToBottom.value) {
    const hadFocus = typeof document !== 'undefined' && document.activeElement === scrollToBottomBtnRef.value
    showScrollToBottom.value = false
    if (hadFocus) viewport.focus?.({ preventScroll: true })
  } else if (!nearBottom && messages.value.length > 0) {
    showScrollToBottom.value = true
  }
}

onBeforeUnmount(() => {
  cancelProgrammaticLock()
})

async function jumpToBottom() {
  const hadFocus = typeof document !== 'undefined' && document.activeElement === scrollToBottomBtnRef.value
  shouldAutoScroll.value = true
  await nextTick()
  scrollViewportToBottom()
  if (hadFocus) messageViewport.value?.focus?.({ preventScroll: true })
}

watch(
  () => `${store.token || 'guest'}:${store.user?.roleCode || 'GUEST'}`,
  () => {
    input.value = ''
    drawerVisible.value = false
    shouldAutoScroll.value = true
    showScrollToBottom.value = false
    resetForIdentity()
  },
  { immediate: true },
)

watch(
  messages,
  async () => {
    await nextTick()
    const viewport = messageViewport.value
    if (!viewport) return
    if (!messages.value.length) {
      shouldAutoScroll.value = true
      showScrollToBottom.value = false
      return
    }
    if (shouldAutoScroll.value) {
      scrollViewportToBottom()
    } else if (!isNearViewportBottom(viewport)) {
      showScrollToBottom.value = true
    }
  },
  { deep: true },
)

function focusInput(options) {
  const textarea = inputRef.value?.textarea || panelRootRef.value?.querySelector?.('textarea')
  if (typeof textarea?.focus === 'function') {
    if (options && typeof options === 'object') textarea.focus(options)
    else textarea.focus()
    return
  }
  inputRef.value?.focus?.()
}

defineExpose({ focusInput })

async function handleCreate() {
  try {
    shouldAutoScroll.value = true
    showScrollToBottom.value = false
    await newConversation()
    drawerVisible.value = false
  } catch {
    // The composable exposes the request error in the panel.
  }
}

async function handleSelect(id) {
  shouldAutoScroll.value = true
  showScrollToBottom.value = false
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
  shouldAutoScroll.value = true
  showScrollToBottom.value = false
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

function isDocumentSource(source) {
  return source?.sourceType === 'DOCUMENT'
    || (source?.documentId != null && source?.questionId == null)
}

function sourcesHeading(sources) {
  return Array.isArray(sources) && sources.some(isDocumentSource) ? '知识依据' : '题库依据'
}

function formatSourceLabel(source) {
  if (isDocumentSource(source)) {
    const title = source?.title || '未命名文档'
    const section = source?.chapter || '知识片段'
    return `文档 《${title}》 · ${section}`
  }
  const qid = source?.questionId ?? '—'
  const chapter = source?.chapter || (source?.subject ? `科目${source.subject}` : '题库')
  return `题目 ${qid} · ${chapter}`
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
  --el-color-primary: var(--hp-primary, #2563eb);
  --el-color-primary-light-3: #60a5fa;
  --el-color-primary-light-5: #93c5fd;
  --el-color-primary-light-7: #bfdbfe;
  --el-color-primary-light-8: #dbeafe;
  --el-color-primary-light-9: #eff6ff;
  --el-color-primary-dark-2: var(--hp-primary-hover, #1d4ed8);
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
  color: var(--hp-ink-muted, #64748b);
  line-height: 1.6;
}

.ai-badge {
  flex: none;
  font-weight: 600;
}

.ai-shell {
  display: grid;
  grid-template-columns: 240px minmax(0, 1fr);
  gap: 14px;
}

.ai-shell.is-sidebar-collapsed,
.ai-shell.is-single-column {
  grid-template-columns: minmax(0, 1fr);
}

.ai-shell.is-hero {
  grid-template-columns: 276px minmax(0, 1fr);
  grid-template-rows: minmax(0, 1fr);
  gap: 0;
  block-size: clamp(440px, calc(100dvh - 216px), 780px);
}

.ai-shell.is-hero.is-sidebar-collapsed,
.ai-shell.is-hero.is-single-column {
  grid-template-columns: minmax(0, 1fr);
}

.ai-conversation-column,
.ai-prompt-column {
  min-width: 0;
  height: 632px;
  padding: 14px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 12px;
  background: var(--hp-surface-soft, #f8fafc);
}

.ai-shell.is-hero .ai-conversation-column {
  height: 100%;
  min-height: 0;
  border: 0;
  border-inline-end: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 0;
  background: #f8fafc;
}

.ai-prompt-column {
  display: grid;
  grid-template-rows: auto auto 1fr;
  align-content: start;
  gap: 10px;
}

.ai-side-title {
  color: var(--hp-ink, #0f172a);
  font-size: 13px;
  font-weight: 700;
}

.ai-prompts {
  display: grid;
  gap: 8px;
}

.ai-prompt,
.ai-inline-prompts button,
.ai-followup-chip {
  min-width: 0;
  padding: 8px 11px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 8px;
  background: var(--hp-surface, #ffffff);
  color: var(--hp-ink-secondary, #334155);
  cursor: pointer;
  font: inherit;
  font-size: 12.5px;
  line-height: 1.45;
  text-align: left;
  transition: border-color 160ms ease, background-color 160ms ease, color 160ms ease;
}

.ai-prompt:hover:not(:disabled),
.ai-inline-prompts button:hover:not(:disabled),
.ai-followup-chip:hover:not(:disabled) {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
}

.ai-prompt:disabled,
.ai-inline-prompts button:disabled,
.ai-followup-chip:disabled,
.ai-welcome-card:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.ai-note {
  align-self: end;
  margin: 0;
  color: var(--hp-ink-muted, #64748b);
  font-size: 12px;
  line-height: 1.6;
}

.ai-main {
  display: flex;
  flex-direction: column;
  gap: 10px;
  min-width: 0;
  min-height: 0;
}

.ai-shell.is-hero .ai-main {
  gap: 0;
  height: 100%;
  background: var(--hp-surface, #ffffff);
}

.ai-mobile-toolbar {
  display: none;
  justify-content: space-between;
  gap: 8px;
}

.ai-shell.is-hero .ai-mobile-toolbar {
  padding: 10px 14px;
  border-bottom: 1px solid var(--hp-border, #e5e7eb);
  background: #f8fafc;
}

.ai-desktop-bar {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.ai-shell.is-hero .ai-desktop-bar {
  flex: none;
  padding: 10px 20px;
  border-bottom: 1px solid #f1f5f9;
  background: var(--hp-surface, #ffffff);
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
  padding: 0 11px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 8px;
  background: var(--hp-surface, #ffffff);
  color: var(--hp-ink-secondary, #334155);
  cursor: pointer;
  font: inherit;
  font-size: 12px;
  font-weight: 600;
  white-space: nowrap;
  transition: border-color 160ms ease, background-color 160ms ease, color 160ms ease;
}

.ai-sidebar-toggle:hover {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
}

.ai-collapsed-new-btn {
  border-color: var(--hp-primary, #2563eb);
  background: var(--hp-primary, #2563eb);
  color: #ffffff;
}

.ai-collapsed-new-btn:hover {
  border-color: var(--hp-primary-hover, #1d4ed8);
  background: var(--hp-primary-hover, #1d4ed8);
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
  scrollbar-width: none;
  padding-bottom: 2px;
}

.ai-inline-prompts::-webkit-scrollbar {
  display: none;
}

.ai-inline-label {
  flex: 0 0 auto;
  color: var(--hp-primary, #2563eb);
  font-size: 12px;
  font-weight: 700;
  white-space: nowrap;
}

.ai-inline-prompts button {
  flex: 0 0 auto;
  max-width: 240px;
  padding: 5px 10px;
  border-radius: 999px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ai-alert-wrap {
  flex: none;
}

.ai-shell.is-hero .ai-alert-wrap {
  width: min(100%, 880px);
  margin: 12px auto 0;
  padding-inline: 20px;
}

.ai-messages {
  display: flex;
  flex-direction: column;
  height: 520px;
  padding: 16px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 12px;
  background: var(--hp-surface-soft, #f8fafc);
  overflow-y: auto;
  overscroll-behavior: contain;
  scrollbar-gutter: stable;
}

.authenticated .ai-messages {
  height: 500px;
}

.ai-shell.is-hero .ai-messages,
.ai-shell.is-hero.authenticated .ai-messages {
  flex: 1 1 auto;
  height: auto;
  min-height: 0;
  padding: 24px 28px 16px;
  border: 0;
  border-radius: 0;
  background: var(--hp-surface, #ffffff);
}

.ai-messages-inner {
  display: flex;
  flex-direction: column;
  width: 100%;
  min-width: 0;
}

.ai-shell.is-hero .ai-messages-inner {
  width: min(100%, 880px);
  min-height: 100%;
  margin-inline: auto;
}

.ai-welcome {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  text-align: center;
  margin: auto 0;
  padding: 20px 8px 28px;
}

.ai-welcome-badge {
  display: inline-grid;
  place-items: center;
  width: 48px;
  height: 48px;
  margin-bottom: 16px;
  border: 1px solid var(--hp-primary-line, #bfdbfe);
  border-radius: 14px;
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
}

.ai-welcome-icon {
  width: 24px;
  height: 24px;
}

.ai-welcome-title {
  margin: 0;
  color: var(--hp-ink, #0f172a);
  font-size: clamp(20px, 2vw, 26px);
  font-weight: 800;
  letter-spacing: -0.02em;
  line-height: 1.3;
  text-wrap: balance;
}

.ai-welcome-sub {
  max-width: 560px;
  margin: 8px 0 0;
  color: var(--hp-ink-muted, #64748b);
  font-size: 14px;
  line-height: 1.65;
}

.ai-welcome-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 12px;
  width: min(100%, 760px);
  margin-top: 26px;
}

.ai-welcome-card {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  min-width: 0;
  padding: 15px 18px;
  border: 1px solid var(--hp-border, #e5e7eb);
  border-radius: 14px;
  background: var(--hp-surface, #ffffff);
  color: var(--hp-ink, #0f172a);
  cursor: pointer;
  font: inherit;
  font-size: 14px;
  font-weight: 500;
  line-height: 1.5;
  text-align: left;
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.03);
  transition: border-color 180ms ease, background-color 180ms ease, transform 180ms ease, box-shadow 180ms ease;
}

.ai-welcome-card:hover:not(:disabled) {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: #f8fbff;
  box-shadow: 0 6px 18px rgba(37, 99, 235, 0.08);
  transform: translateY(-1px);
}

.ai-welcome-card:focus-visible,
.ai-prompt:focus-visible,
.ai-inline-prompts button:focus-visible,
.ai-followup-chip:focus-visible,
.ai-sidebar-toggle:focus-visible,
.ai-collapsed-new-btn:focus-visible {
  outline: 2px solid var(--hp-primary, #2563eb);
  outline-offset: 2px;
}

.ai-welcome-card-text {
  min-width: 0;
  overflow-wrap: anywhere;
}

.ai-welcome-card-arrow {
  width: 16px;
  height: 16px;
  flex: none;
  color: #94a3b8;
  transition: color 180ms ease, transform 180ms ease;
}

.ai-welcome-card:hover:not(:disabled) .ai-welcome-card-arrow {
  color: var(--hp-primary, #2563eb);
  transform: translate(1px, -1px);
}

.ai-earlier {
  display: flex;
  justify-content: center;
  margin-bottom: 10px;
}

.ai-bubble {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  width: 100%;
  margin-bottom: 14px;
  padding: 14px 18px;
  border: 1px solid #eef2f6;
  border-radius: 16px 16px 16px 4px;
  background: #f8fafc;
}

.ai-shell.is-hero .ai-bubble.assistant {
  padding: 16px 20px;
}

.ai-bubble.user {
  align-self: flex-end;
  width: fit-content;
  max-width: min(82%, 680px);
  min-width: 88px;
  border-color: var(--hp-primary-line, #bfdbfe);
  border-radius: 16px 16px 4px 16px;
  background: var(--hp-primary-tint, #eff6ff);
}

.ai-role {
  color: var(--hp-ink-muted, #64748b);
  font-size: 12px;
  font-weight: 700;
}

.ai-bubble.user .ai-role {
  color: var(--hp-primary, #2563eb);
}

.ai-bubble.assistant .ai-role {
  display: inline-flex;
  align-items: center;
  width: fit-content;
  padding: 1px 8px;
  border-radius: 6px;
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
  font-size: 11px;
  letter-spacing: 0.02em;
}

.ai-text {
  min-width: 0;
  max-width: 100%;
  color: var(--hp-ink, #0f172a);
  font-size: 14.5px;
  line-height: 1.72;
  overflow-wrap: anywhere;
  white-space: pre-wrap;
}

.ai-shell.is-hero .ai-text {
  font-size: 15px;
  line-height: 1.74;
}

.ai-text.ai-markdown {
  white-space: normal;
}

.ai-inline-charts {
  display: grid;
  gap: 10px;
  margin-top: 10px;
  min-width: 0;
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
  line-height: 1.68;
}

.ai-markdown :deep(blockquote) {
  margin: 6px 0 8px;
  padding: 6px 12px;
  border-left: 3px solid var(--hp-primary, #2563eb);
  border-radius: 0 6px 6px 0;
  background: #ffffff;
  color: #475569;
}

.ai-markdown :deep(code) {
  padding: 1px 5px;
  border-radius: 4px;
  background: #eef2f7;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12.5px;
}

.ai-markdown :deep(pre) {
  margin: 6px 0 8px;
  padding: 10px 12px;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  background: #ffffff;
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
  padding: 6px 10px;
  border: 1px solid #e2e8f0;
  text-align: left;
}

.ai-markdown :deep(th) {
  background: #ffffff;
  font-weight: 600;
}

.ai-markdown :deep(a) {
  color: var(--hp-primary, #2563eb);
  text-decoration: underline;
}

.ai-markdown :deep(hr) {
  margin: 12px 0;
  border: 0;
  border-top: 1px solid var(--hp-border, #e2e8f0);
}

.ai-scroll-bottom-anchor {
  position: sticky;
  bottom: 4px;
  z-index: 4;
  display: flex;
  justify-content: center;
  margin-top: 8px;
  pointer-events: none;
}

.ai-scroll-bottom-btn {
  pointer-events: auto;
  display: inline-flex;
  align-items: center;
  gap: 5px;
  padding: 6px 13px;
  border: 1px solid var(--hp-primary-line, #bfdbfe);
  border-radius: 999px;
  background: rgba(255, 255, 255, 0.96);
  color: var(--hp-primary, #2563eb);
  font: inherit;
  font-size: 12.5px;
  font-weight: 600;
  cursor: pointer;
  box-shadow: 0 4px 14px rgba(15, 23, 42, 0.1);
  transition: transform 160ms ease, background-color 160ms ease, box-shadow 160ms ease;
}

.ai-scroll-bottom-btn:hover {
  background: var(--hp-primary-tint, #eff6ff);
  transform: translateY(-1px);
  box-shadow: 0 6px 16px rgba(37, 99, 235, 0.16);
}

.ai-scroll-bottom-btn:focus-visible {
  outline: 2px solid var(--hp-primary, #2563eb);
  outline-offset: 2px;
}

.ai-scroll-bottom-icon {
  width: 14px;
  height: 14px;
  flex: none;
}

.ai-retry {
  align-self: flex-start;
  padding: 0;
}

.ai-persist-error {
  color: var(--hp-warning, #b45309);
  font-size: 12px;
  line-height: 1.5;
}

.ai-capability-note {
  padding-top: 6px;
  border-top: 1px dashed #e2e8f0;
  color: var(--hp-ink-muted, #64748b);
  font-size: 12px;
  line-height: 1.5;
}

.ai-stream-status {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  color: var(--hp-primary, #2563eb);
  font-size: 13px;
  font-weight: 500;
  line-height: 1.5;
}

.ai-status-dot {
  width: 8px;
  height: 8px;
  border-radius: 999px;
  background: var(--hp-primary, #2563eb);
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
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
  width: fit-content;
  max-width: 100%;
  padding: 5px 10px;
  border: 1px solid var(--hp-success-line, #a7f3d0);
  border-radius: 8px;
  background: var(--hp-success-tint, #ecfdf5);
  color: var(--hp-success, #047857);
  font-size: 12px;
  line-height: 1.5;
}

.ai-data-sources-label {
  font-weight: 600;
}

.ai-data-sources-list {
  color: #065f46;
}

.ai-sources {
  padding-top: 8px;
  border-top: 1px solid #e2e8f0;
  color: #475569;
  font-size: 12px;
}

.ai-sources-title {
  color: var(--hp-ink, #0f172a);
  font-weight: 600;
}

.ai-sources ul {
  display: grid;
  gap: 3px;
  margin: 5px 0 0;
  padding-left: 18px;
}

.ai-composer-dock {
  flex: none;
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.ai-shell.is-hero .ai-composer-dock {
  padding: 8px 28px 18px;
  background: var(--hp-surface, #ffffff);
}

.ai-hero-followups {
  display: flex;
  align-items: center;
  gap: 8px;
  width: min(100%, 880px);
  margin-inline: auto;
  min-width: 0;
}

.ai-hero-followup-list {
  display: flex;
  align-items: center;
  gap: 6px;
  flex: 1;
  min-width: 0;
  overflow-x: auto;
  scrollbar-width: none;
  padding-bottom: 2px;
}

.ai-hero-followup-list::-webkit-scrollbar {
  display: none;
}

.ai-followup-chip {
  flex: 0 0 auto;
  max-width: 280px;
  padding: 5px 12px;
  border-radius: 999px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.ai-input-area {
  width: 100%;
}

.ai-shell.is-hero .ai-input-area {
  width: min(100%, 880px);
  margin-inline: auto;
}

.ai-composer-shell {
  display: grid;
  gap: 4px;
  padding: 6px 8px 8px;
  border: 1.5px solid var(--hp-border-strong, #cbd5e1);
  border-radius: 16px;
  background: var(--hp-surface, #ffffff);
  box-shadow: 0 2px 10px rgba(15, 23, 42, 0.04);
  transition: border-color 180ms ease, box-shadow 180ms ease;
}

.ai-composer-shell:hover {
  border-color: var(--hp-border-control, #94a3b8);
}

.ai-composer-shell:focus-within {
  border-color: var(--hp-primary, #2563eb);
  box-shadow: 0 0 0 3px rgba(37, 99, 235, 0.12);
}

.ai-composer-shell :deep(.el-textarea__inner) {
  padding: 8px 10px 4px;
  border: 0;
  border-radius: 10px;
  background: transparent;
  box-shadow: none;
  color: var(--hp-ink, #0f172a);
  font-size: 14.5px;
  line-height: 1.6;
  resize: none;
}

.ai-composer-shell :deep(.el-textarea__inner:focus),
.ai-composer-shell :deep(.el-textarea__inner:hover) {
  box-shadow: none;
}

.ai-composer-footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 2px 6px 0 10px;
}

.ai-composer-hint {
  color: var(--hp-ink-muted, #64748b);
  font-size: 12px;
  line-height: 1.4;
}

.ai-actions {
  display: flex;
  align-items: center;
  justify-content: flex-end;
  gap: 6px;
  flex: none;
}

.ai-actions :deep(.el-button--primary) {
  border-radius: 10px;
  font-weight: 600;
}

@media (max-width: 1120px) and (min-width: 901px), (max-height: 760px) and (min-width: 901px) {
  .ai-shell.is-hero {
    block-size: clamp(410px, calc(100dvh - 244px), 680px);
  }
}

@media (max-width: 900px) {
  .ai-shell,
  .ai-shell.authenticated,
  .ai-shell.is-hero {
    grid-template-columns: minmax(0, 1fr);
  }

  .ai-shell.is-hero {
    block-size: auto;
    min-block-size: min(72dvh, 560px);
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

  .ai-shell.is-hero .ai-desktop-bar {
    padding: 8px 14px;
  }

  .ai-desktop-bar.is-mobile-empty {
    display: none;
  }

  .ai-messages,
  .authenticated .ai-messages {
    height: 400px;
  }

  .ai-shell.is-hero .ai-messages,
  .ai-shell.is-hero.authenticated .ai-messages {
    height: auto;
    min-block-size: 280px;
    max-block-size: 52dvh;
    padding: 16px 14px 20px;
  }

  .ai-welcome-grid {
    grid-template-columns: 1fr;
    margin-top: 18px;
  }

  .ai-shell.is-hero .ai-composer-dock {
    padding: 8px 14px 14px;
  }

  .ai-composer-hint {
    display: none;
  }

  .ai-composer-footer {
    justify-content: flex-end;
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

@media (prefers-reduced-motion: reduce) {
  .ai-status-dot {
    animation: none;
  }

  .ai-welcome-card,
  .ai-welcome-card-arrow,
  .ai-composer-shell,
  .ai-prompt,
  .ai-followup-chip,
  .ai-sidebar-toggle {
    transition: none;
  }

  .ai-welcome-card:hover:not(:disabled) {
    transform: none;
  }
}
</style>

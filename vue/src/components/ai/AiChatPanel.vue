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

      <div class="ai-main">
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

            <AiChatWelcomePrompts
              v-if="!messagesLoading && !messages.length && isHero"
              :prompts="welcomePrompts"
              :sending="sending"
              @select="handlePromptClick"
            />

            <el-empty v-else-if="!messagesLoading && !messages.length" description="暂无消息" :image-size="72" />

            <AiChatMessageBubble
              v-for="(message, index) in messages"
              :key="message.id || index"
              :message="message"
              :index="index"
              :user-id="store.user?.id ?? null"
              :sending="sending"
              :is-streaming="message.streamState === 'streaming'"
              thinking-label="正在思考..."
              retry-label="重试本轮"
              @retry="retryLast"
              @prefill-enroll="emit('prefill-enroll', $event)"
              @inquire-school="emit('inquire-school', $event)"
              @start-smart-drill="emit('start-smart-drill', $event)"
            />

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

        <AiChatInputBar
          ref="inputBarRef"
          v-model="input"
          :is-hero="isHero"
          :authenticated="authenticated"
          :has-messages="hasConversationMessages"
          :sending="sending"
          :show-guest-hero-followups="showGuestHeroFollowups"
          :display-prompts="displayPrompts"
          @send="handleSend"
          @clear-guest="clearGuest"
          @prompt-click="handlePromptClick"
        />
      </div>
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
import { computed, ref, watch } from 'vue'
import { Clock, Menu, Plus } from '@element-plus/icons-vue'
import { ElMessageBox } from 'element-plus'
import { ArrowDown, PanelLeftClose, PanelLeftOpen } from 'lucide-vue-next'

import AiChatInputBar from './AiChatInputBar.vue'
import AiChatMessageBubble from './AiChatMessageBubble.vue'
import AiChatWelcomePrompts from './AiChatWelcomePrompts.vue'
import AiConversationList from './AiConversationList.vue'
import { useAiChatScroll } from '@/features/ai/useAiChatScroll'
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
const inputBarRef = ref(null)
const input = ref('')
const drawerVisible = ref(false)
const sidebarCollapsed = ref(false)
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

const {
  messageViewport,
  scrollToBottomBtnRef,
  showScrollToBottom,
  handleViewportScroll,
  jumpToBottom,
  resetScrollState,
} = useAiChatScroll({ messages, sending })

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

watch(
  () => `${store.token || 'guest'}:${store.user?.roleCode || 'GUEST'}`,
  () => {
    input.value = ''
    drawerVisible.value = false
    resetScrollState()
    resetForIdentity()
  },
  { immediate: true },
)

function focusInput(options) {
  if (inputBarRef.value?.focusInput) {
    inputBarRef.value.focusInput(options)
    return
  }
  const textarea = panelRootRef.value?.querySelector?.('textarea')
  if (typeof textarea?.focus === 'function') {
    if (options && typeof options === 'object') textarea.focus(options)
    else textarea.focus()
  }
}

function prefillPrompt(text, options = { preventScroll: true }) {
  const next = String(text || '').trim()
  if (next) {
    input.value = next
  }
  focusInput(options)
}

defineExpose({ focusInput, prefillPrompt })

async function handleCreate() {
  try {
    resetScrollState()
    await newConversation()
    drawerVisible.value = false
  } catch {
    // The composable exposes the request error in the panel.
  }
}

async function handleSelect(id) {
  resetScrollState()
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
  resetScrollState()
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

.ai-heading-copy { min-width: 0; }
.ai-description { margin: 4px 0 0; color: var(--hp-ink-muted, #64748b); line-height: 1.6; }
.ai-badge { flex: none; font-weight: 600; }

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

.ai-side-title { color: var(--hp-ink, #0f172a); font-size: 13px; font-weight: 700; }
.ai-prompts { display: grid; gap: 8px; }

.ai-prompt,
.ai-inline-prompts button {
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
.ai-inline-prompts button:hover:not(:disabled) {
  border-color: var(--hp-primary-line, #bfdbfe);
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
}

.ai-prompt:disabled,
.ai-inline-prompts button:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.ai-note { align-self: end; margin: 0; color: var(--hp-ink-muted, #64748b); font-size: 12px; line-height: 1.6; }

.ai-main { display: flex; flex-direction: column; gap: 10px; min-width: 0; min-height: 0; }
.ai-shell.is-hero .ai-main { gap: 0; height: 100%; background: var(--hp-surface, #ffffff); }

.ai-mobile-toolbar { display: none; justify-content: space-between; gap: 8px; }
.ai-shell.is-hero .ai-mobile-toolbar { padding: 10px 14px; border-bottom: 1px solid var(--hp-border, #e5e7eb); background: #f8fafc; }

.ai-desktop-bar { display: flex; align-items: center; gap: 10px; min-width: 0; }
.ai-shell.is-hero .ai-desktop-bar { flex: none; padding: 10px 20px; border-bottom: 1px solid #f1f5f9; background: var(--hp-surface, #ffffff); }

.ai-sidebar-controls { display: inline-flex; align-items: center; gap: 6px; flex: none; }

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

.ai-sidebar-toggle:hover { border-color: var(--hp-primary-line, #bfdbfe); background: var(--hp-primary-tint, #eff6ff); color: var(--hp-primary, #2563eb); }
.ai-collapsed-new-btn { border-color: var(--hp-primary, #2563eb); background: var(--hp-primary, #2563eb); color: #ffffff; }
.ai-collapsed-new-btn:hover { border-color: var(--hp-primary-hover, #1d4ed8); background: var(--hp-primary-hover, #1d4ed8); }
.ai-toggle-icon { width: 14px; height: 14px; flex: none; }

.ai-inline-prompts { display: flex; flex-wrap: wrap; align-items: center; flex: 1; min-width: 0; gap: 6px; }
.ai-inline-label { flex: 0 0 auto; color: var(--hp-primary, #2563eb); font-size: 12px; font-weight: 700; white-space: nowrap; }
.ai-inline-prompts button { flex: 0 1 auto; max-width: 100%; padding: 5px 10px; border-radius: 999px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
.ai-prompt:focus-visible,
.ai-inline-prompts button:focus-visible,
.ai-sidebar-toggle:focus-visible,
.ai-collapsed-new-btn:focus-visible { outline: 2px solid var(--hp-primary, #2563eb); outline-offset: 2px; }

.ai-alert-wrap { flex: none; }
.ai-shell.is-hero .ai-alert-wrap { width: min(100%, 880px); margin: 12px auto 0; padding-inline: 20px; }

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

.authenticated .ai-messages { height: 500px; }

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

.ai-messages-inner { display: flex; flex-direction: column; width: 100%; min-width: 0; }
.ai-shell.is-hero .ai-messages-inner { width: min(100%, 880px); min-height: 100%; margin-inline: auto; }
.ai-earlier { display: flex; justify-content: center; margin-bottom: 10px; }

/* Preserved bubble/markdown/hero layout contracts */
.ai-shell.is-hero :deep(.ai-bubble.assistant) { padding: 16px 20px; }
.ai-text { min-width: 0; max-width: 100%; color: var(--hp-ink, #0f172a); font-size: 14.5px; line-height: 1.72; overflow-wrap: anywhere; white-space: pre-wrap; }
.ai-shell.is-hero :deep(.ai-text) { font-size: 15px; line-height: 1.74; }
.ai-markdown :deep(table) { display: block; max-width: 100%; overflow-x: auto; margin: 6px 0 8px; border-collapse: collapse; font-size: 13px; }
.ai-shell.is-hero :deep(.ai-composer-dock) { padding: 8px 28px 18px; background: var(--hp-surface, #ffffff); }
.ai-shell.is-hero :deep(.ai-input-area) { width: min(100%, 880px); margin-inline: auto; }

.ai-scroll-bottom-anchor { position: sticky; bottom: 4px; z-index: 4; display: flex; justify-content: center; margin-top: 8px; pointer-events: none; }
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
.ai-scroll-bottom-btn:hover { background: var(--hp-primary-tint, #eff6ff); transform: translateY(-1px); box-shadow: 0 6px 16px rgba(37, 99, 235, 0.16); }
.ai-scroll-bottom-btn:focus-visible { outline: 2px solid var(--hp-primary, #2563eb); outline-offset: 2px; }
.ai-scroll-bottom-icon { width: 14px; height: 14px; flex: none; }

@media (max-width: 1120px) and (min-width: 901px), (max-height: 760px) and (min-width: 901px) {
  .ai-shell.is-hero {
    block-size: clamp(410px, calc(100dvh - 244px), 680px);
  }
}

@media (max-width: 900px) {
  .ai-shell,
  .ai-shell.authenticated,
  .ai-shell.is-hero { grid-template-columns: minmax(0, 1fr); }
  .ai-shell.is-hero { block-size: auto; min-block-size: min(72dvh, 560px); }
  .ai-conversation-column { display: none; }
  .ai-prompt-column { height: auto; }
  .ai-mobile-toolbar { display: flex; }
  .ai-sidebar-controls { display: none; }
  .ai-shell.is-hero .ai-desktop-bar { padding: 8px 14px; }
  .ai-desktop-bar.is-mobile-empty { display: none; }
  .ai-messages,
  .authenticated .ai-messages { height: 400px; }
  .ai-shell.is-hero .ai-messages,
  .ai-shell.is-hero.authenticated .ai-messages { height: auto; min-block-size: 280px; max-block-size: 52dvh; padding: 16px 14px 20px; }
  .ai-shell.is-hero :deep(.ai-composer-dock) { padding: 8px 14px 14px; }
}

@media (max-width: 520px) {
  .ai-header { align-items: flex-start; }
  .ai-mobile-toolbar :deep(.el-button) { min-width: 0; }
  .ai-inline-prompts { max-width: 100%; }
}

@media (prefers-reduced-motion: reduce) {
  .ai-prompt,
  .ai-sidebar-toggle { transition: none; }
}
</style>

<template>
  <div v-if="!userStore.token" class="guest-inquiry-widget">
    <button
      type="button"
      data-testid="guest-inquiry-fab"
      class="guest-fab"
      :aria-expanded="open"
      aria-label="在线咨询驾校"
      @click="toggleOpen"
    >
      <span class="guest-fab-icon" aria-hidden="true">💬</span>
      <span class="guest-fab-label">{{ open ? '收起咨询' : '在线咨询驾校' }}</span>
      <span v-if="unreadCount > 0" data-testid="guest-inquiry-badge" class="guest-fab-badge">
        {{ unreadCount > 99 ? '99+' : unreadCount }}
      </span>
    </button>

    <div data-testid="guest-drag-live" class="guest-sr-only" aria-live="polite">
      {{ liveAnnouncement }}
    </div>

    <section
      v-if="open"
      data-ws-portal
      data-testid="guest-inquiry-drawer"
      role="dialog"
      aria-label="游客在线咨询驾校"
      class="guest-drawer"
      :class="{ 'is-dragging': isDragging, 'is-resizing': isResizing, 'is-maximized': maximized }"
      :style="drawerStyle"
    >
      <header
        data-testid="guest-drawer-header"
        class="guest-drawer-header"
        :class="{ 'is-dragging': isDragging }"
        @pointerdown="startDrag"
        @dblclick="handleHeaderDblClick"
      >
        <div class="guest-header-main">
          <button
            type="button"
            data-testid="guest-drag-handle"
            class="guest-drag-handle"
            aria-label="拖拽移动咨询窗口，聚焦后可使用方向键调整位置"
            title="按住拖动窗口，聚焦后可使用方向键微调位置"
            @keydown="handleDragKeydown"
          >
            <span aria-hidden="true">⋮⋮</span>
          </button>
          <div class="guest-header-title">
            <h3>驾校在线咨询</h3>
            <p>无需登录即可咨询班型与费用；注册学员后自动保留历史咨询记录（可拖拽标题栏或边角缩放）</p>
          </div>
        </div>
        <div class="guest-header-actions">
          <button
            type="button"
            data-testid="guest-drawer-maximize"
            class="guest-header-btn"
            :aria-label="maximized ? '还原窗口大小' : '最大化咨询窗口'"
            :title="maximized ? '还原窗口大小' : '最大化'"
            @click="toggleMaximize"
          >
            <Minimize2 v-if="maximized" class="guest-header-icon" aria-hidden="true" />
            <Maximize2 v-else class="guest-header-icon" aria-hidden="true" />
          </button>
          <button
            type="button"
            data-testid="guest-inquiry-close"
            class="guest-header-btn"
            aria-label="关闭咨询窗口"
            title="关闭"
            @click="open = false"
          >
            ✕
          </button>
        </div>
      </header>

      <div class="guest-drawer-body">
        <ChatWorkspace
          mode="GUEST"
          :auto-bootstrap="false"
          :guest-schools="resolvedSchools"
          @start-guest-inquiry="handleStartGuestInquiry"
        />
      </div>

      <!-- 8-Direction Resize Handles -->
      <template v-if="!maximized">
        <div data-testid="guest-resize-n" class="guest-resize-handle guest-resize-n" @pointerdown="startResize('n', $event)" />
        <div data-testid="guest-resize-s" class="guest-resize-handle guest-resize-s" @pointerdown="startResize('s', $event)" />
        <div data-testid="guest-resize-e" class="guest-resize-handle guest-resize-e" @pointerdown="startResize('e', $event)" />
        <div data-testid="guest-resize-w" class="guest-resize-handle guest-resize-w" @pointerdown="startResize('w', $event)" />
        <div data-testid="guest-resize-ne" class="guest-resize-handle guest-resize-ne" @pointerdown="startResize('ne', $event)" />
        <div data-testid="guest-resize-nw" class="guest-resize-handle guest-resize-nw" @pointerdown="startResize('nw', $event)" />
        <div data-testid="guest-resize-sw" class="guest-resize-handle guest-resize-sw" @pointerdown="startResize('sw', $event)" />
        <div
          data-testid="guest-resize-se"
          class="guest-resize-handle guest-resize-se"
          title="拖动缩放窗口大小"
          @pointerdown="startResize('se', $event)"
        >
          <span class="guest-resize-grip" aria-hidden="true" />
        </div>
      </template>
    </section>
  </div>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { getActivePinia } from 'pinia'
import { ElMessage } from 'element-plus'
import { Maximize2, Minimize2 } from 'lucide-vue-next'
import ChatWorkspace from '@/components/chat/ChatWorkspace.vue'
import { loadGuestIdentity } from '@/features/chat/guestChatIdentity'
import { useChatStore } from '@/stores/chat'
import { useUserStore } from '@/stores/user'

const props = defineProps({
  schools: { type: Array, default: () => [] },
})

const MIN_WIDTH = 460
const MIN_HEIGHT = 400
const VIEWPORT_MARGIN = 16
const KEYBOARD_STEP = 15
const KEYBOARD_FAST_STEP = 40

const userStore = useUserStore()
const activePinia = getActivePinia()
const chatStore = activePinia ? useChatStore(activePinia) : null

const open = ref(false)
const bootstrapped = ref(false)
const initializedRect = ref(false)
const maximized = ref(false)
const isDragging = ref(false)
const isResizing = ref(false)
const liveAnnouncement = ref('')
const fetchedSchools = ref([])
let schoolsLoaded = false

const resolvedSchools = computed(() => (props.schools?.length ? props.schools : fetchedSchools.value))

async function ensureGuestSchoolsLoaded() {
  if (props.schools?.length || schoolsLoaded) return
  schoolsLoaded = true
  try {
    const { schoolsPublic } = await import('@/api/biz')
    const list = await schoolsPublic()
    if (Array.isArray(list)) fetchedSchools.value = list
  } catch {
    schoolsLoaded = false
  }
}

async function handleStartGuestInquiry(schoolId) {
  if (!schoolId) return
  await openSchoolInquiry({ schoolId })
}

const rect = reactive({
  left: 16,
  top: 16,
  width: 780,
  height: 620,
})
let restoreRect = null
let activeInteraction = null
let announcementTimer = null

const unreadCount = computed(() => Number(chatStore?.totalChatUnread || 0))

const drawerStyle = computed(() => ({
  left: `${rect.left}px`,
  top: `${rect.top}px`,
  width: `${rect.width}px`,
  height: `${rect.height}px`,
}))

function viewportSize() {
  return {
    vw: typeof window !== 'undefined' ? window.innerWidth : 1280,
    vh: typeof window !== 'undefined' ? window.innerHeight : 760,
  }
}

function clampRect(next) {
  const { vw, vh } = viewportSize()
  const margin = vw <= 768 ? 8 : VIEWPORT_MARGIN
  const minW = Math.min(MIN_WIDTH, Math.max(280, vw - margin * 2))
  const minH = Math.min(MIN_HEIGHT, Math.max(300, vh - margin * 2 - (vw <= 768 ? 72 : 0)))
  const maxWidth = Math.max(minW, vw - margin * 2)
  const maxHeight = Math.max(minH, vh - margin * 2 - (vw <= 768 ? 72 : 0))
  const width = Math.round(Math.max(minW, Math.min(next.width, maxWidth)))
  const height = Math.round(Math.max(minH, Math.min(next.height, maxHeight)))
  const maxLeft = Math.max(margin, vw - width - margin)
  const maxTop = Math.max(margin, vh - height - (vw <= 768 ? 76 : margin))
  const left = Math.round(Math.max(margin, Math.min(next.left, maxLeft)))
  const top = Math.round(Math.max(margin, Math.min(next.top, maxTop)))
  rect.left = left
  rect.top = top
  rect.width = width
  rect.height = height
}

function initGeometryIfNeeded() {
  const { vw, vh } = viewportSize()
  if (vw <= 768) {
    const margin = 8
    const defaultWidth = Math.max(280, vw - margin * 2)
    const defaultHeight = Math.min(540, Math.max(320, vh - 120))
    clampRect({
      width: defaultWidth,
      height: defaultHeight,
      left: margin,
      top: Math.max(margin, vh - defaultHeight - 80),
    })
    initializedRect.value = true
    return
  }
  if (!initializedRect.value) {
    const defaultWidth = Math.min(780, Math.max(MIN_WIDTH, vw - 32))
    const defaultHeight = Math.min(620, Math.max(MIN_HEIGHT, vh - 110))
    clampRect({
      width: defaultWidth,
      height: defaultHeight,
      left: vw - defaultWidth - 20,
      top: vh - defaultHeight - 76,
    })
    initializedRect.value = true
  } else if (maximized.value) {
    rect.left = VIEWPORT_MARGIN
    rect.top = VIEWPORT_MARGIN
    rect.width = Math.max(MIN_WIDTH, vw - VIEWPORT_MARGIN * 2)
    rect.height = Math.max(MIN_HEIGHT, vh - VIEWPORT_MARGIN * 2)
  } else {
    clampRect(rect)
  }
}

function announce(text) {
  liveAnnouncement.value = text
  if (announcementTimer) globalThis.clearTimeout(announcementTimer)
  announcementTimer = globalThis.setTimeout(() => {
    liveAnnouncement.value = ''
  }, 1200)
}

function toggleMaximize() {
  const { vw, vh } = viewportSize()
  if (!maximized.value) {
    restoreRect = { left: rect.left, top: rect.top, width: rect.width, height: rect.height }
    maximized.value = true
    rect.left = VIEWPORT_MARGIN
    rect.top = VIEWPORT_MARGIN
    rect.width = Math.max(MIN_WIDTH, vw - VIEWPORT_MARGIN * 2)
    rect.height = Math.max(MIN_HEIGHT, vh - VIEWPORT_MARGIN * 2)
    announce('咨询窗口已最大化')
  } else {
    maximized.value = false
    if (restoreRect) {
      clampRect(restoreRect)
    } else {
      clampRect(rect)
    }
    announce('咨询窗口已还原大小')
  }
}

function handleHeaderDblClick(event) {
  if (event.target?.closest?.('button, input, select, textarea, a')) return
  toggleMaximize()
}

function startDrag(event) {
  if (event.button !== 0 || maximized.value) return
  const control = event.target?.closest?.('button, input, select, textarea, a')
  const isGripHandle = control?.getAttribute?.('data-testid') === 'guest-drag-handle'
  if (control && !isGripHandle) return

  event.preventDefault()
  isDragging.value = true
  activeInteraction = {
    type: 'drag',
    pointerId: event.pointerId,
    startX: event.clientX,
    startY: event.clientY,
    originLeft: rect.left,
    originTop: rect.top,
  }
  attachPointerListeners()
}

function startResize(direction, event) {
  if (event.button !== 0 || maximized.value) return
  event.preventDefault()
  event.stopPropagation()
  isResizing.value = true
  activeInteraction = {
    type: 'resize',
    direction,
    pointerId: event.pointerId,
    startX: event.clientX,
    startY: event.clientY,
    originLeft: rect.left,
    originTop: rect.top,
    originWidth: rect.width,
    originHeight: rect.height,
    originRight: rect.left + rect.width,
    originBottom: rect.top + rect.height,
  }
  attachPointerListeners()
}

function handlePointerMove(event) {
  if (!activeInteraction) return
  if (activeInteraction.pointerId != null && event.pointerId != null && event.pointerId !== activeInteraction.pointerId) {
    return
  }
  const dx = event.clientX - activeInteraction.startX
  const dy = event.clientY - activeInteraction.startY

  if (activeInteraction.type === 'drag') {
    clampRect({
      left: activeInteraction.originLeft + dx,
      top: activeInteraction.originTop + dy,
      width: rect.width,
      height: rect.height,
    })
    return
  }

  if (activeInteraction.type === 'resize') {
    const { vw, vh } = viewportSize()
    const dir = activeInteraction.direction
    let nextLeft = activeInteraction.originLeft
    let nextTop = activeInteraction.originTop
    let nextWidth = activeInteraction.originWidth
    let nextHeight = activeInteraction.originHeight

    if (dir.includes('e')) {
      const maxW = Math.max(MIN_WIDTH, vw - VIEWPORT_MARGIN - activeInteraction.originLeft)
      nextWidth = Math.max(MIN_WIDTH, Math.min(activeInteraction.originWidth + dx, maxW))
    } else if (dir.includes('w')) {
      const maxW = Math.max(MIN_WIDTH, activeInteraction.originRight - VIEWPORT_MARGIN)
      nextWidth = Math.max(MIN_WIDTH, Math.min(activeInteraction.originWidth - dx, maxW))
      nextLeft = activeInteraction.originRight - nextWidth
    }

    if (dir.includes('s')) {
      const maxH = Math.max(MIN_HEIGHT, vh - VIEWPORT_MARGIN - activeInteraction.originTop)
      nextHeight = Math.max(MIN_HEIGHT, Math.min(activeInteraction.originHeight + dy, maxH))
    } else if (dir.includes('n')) {
      const maxH = Math.max(MIN_HEIGHT, activeInteraction.originBottom - VIEWPORT_MARGIN)
      nextHeight = Math.max(MIN_HEIGHT, Math.min(activeInteraction.originHeight - dy, maxH))
      nextTop = activeInteraction.originBottom - nextHeight
    }

    rect.left = Math.round(nextLeft)
    rect.top = Math.round(nextTop)
    rect.width = Math.round(nextWidth)
    rect.height = Math.round(nextHeight)
  }
}

function stopPointerInteraction() {
  activeInteraction = null
  isDragging.value = false
  isResizing.value = false
  detachPointerListeners()
}

function attachPointerListeners() {
  if (typeof window === 'undefined') return
  window.addEventListener('pointermove', handlePointerMove)
  window.addEventListener('pointerup', stopPointerInteraction)
  window.addEventListener('pointercancel', stopPointerInteraction)
}

function detachPointerListeners() {
  if (typeof window === 'undefined') return
  window.removeEventListener('pointermove', handlePointerMove)
  window.removeEventListener('pointerup', stopPointerInteraction)
  window.removeEventListener('pointercancel', stopPointerInteraction)
}

function handleDragKeydown(event) {
  const step = event.shiftKey ? KEYBOARD_FAST_STEP : KEYBOARD_STEP
  let dx = 0
  let dy = 0
  let dirLabel = ''
  if (event.key === 'ArrowLeft') {
    dx = -step
    dirLabel = '左'
  } else if (event.key === 'ArrowRight') {
    dx = step
    dirLabel = '右'
  } else if (event.key === 'ArrowUp') {
    dy = -step
    dirLabel = '上'
  } else if (event.key === 'ArrowDown') {
    dy = step
    dirLabel = '下'
  } else {
    return
  }

  event.preventDefault()
  if (maximized.value) {
    toggleMaximize()
  }
  clampRect({
    left: rect.left + dx,
    top: rect.top + dy,
    width: rect.width,
    height: rect.height,
  })
  announce(`咨询窗口已向${dirLabel}移动`)
}

function handleWindowResize() {
  if (!open.value) return
  initGeometryIfNeeded()
}

watch(open, (val) => {
  if (val) {
    initGeometryIfNeeded()
  } else {
    stopPointerInteraction()
  }
})

onMounted(() => {
  if (typeof window !== 'undefined') {
    window.addEventListener('resize', handleWindowResize)
  }
  // Returning guest with an existing consultation session: silently sync unread badge & WS while minimized
  if (!userStore.token && chatStore) {
    const saved = loadGuestIdentity()
    if (saved?.guestToken) {
      if (!chatStore.guestIdentity?.guestToken) {
        chatStore.guestIdentity = saved
      }
      void ensureBootstrapped()
    }
  }
})

onBeforeUnmount(() => {
  stopPointerInteraction()
  if (announcementTimer) globalThis.clearTimeout(announcementTimer)
  if (typeof window !== 'undefined') {
    window.removeEventListener('resize', handleWindowResize)
  }
})

async function ensureBootstrapped() {
  if (!chatStore || bootstrapped.value) return
  bootstrapped.value = true
  try {
    if (!chatStore.guestIdentity?.guestToken) {
      await chatStore.ensureGuestSession()
    }
    await chatStore.loadConversations()
    void chatStore.connect().catch(() => {})
  } catch {
    bootstrapped.value = false
  }
}

async function toggleOpen() {
  open.value = !open.value
  if (open.value) {
    await ensureBootstrapped()
    void ensureGuestSchoolsLoaded()
  }
}

async function openSchoolInquiry({ schoolId = null, coachId = null } = {}) {
  open.value = true
  if (!chatStore) return null
  try {
    if (!chatStore.guestIdentity?.guestToken) {
      await chatStore.ensureGuestSession()
    }
    bootstrapped.value = true
    const conv = await chatStore.openGuestInquiryConversation({
      schoolId,
      coachId,
      sendContextCard: true,
    })
    return conv
  } catch (err) {
    ElMessage.error(err?.message || '发起在线咨询失败，请稍后重试')
    return null
  }
}

defineExpose({
  open,
  openSchoolInquiry,
  toggleOpen,
})
</script>

<style scoped>
.guest-inquiry-widget {
  position: fixed;
  right: 20px;
  bottom: 16px;
  z-index: 60;
}

.guest-sr-only {
  position: absolute;
  width: 1px;
  height: 1px;
  padding: 0;
  margin: -1px;
  overflow: hidden;
  clip: rect(0, 0, 0, 0);
  white-space: nowrap;
  border: 0;
}

.guest-fab {
  position: relative;
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 9px 16px;
  border: 1px solid #1d4ed8;
  border-radius: 999px;
  background: linear-gradient(135deg, #2563eb 0%, #1d4ed8 100%);
  color: #ffffff;
  font-size: 13.5px;
  font-weight: 700;
  cursor: pointer;
  box-shadow: 0 10px 26px rgba(37, 99, 235, 0.34);
  transition: transform 160ms ease, box-shadow 160ms ease;
}

.guest-fab:hover {
  transform: translateY(-1px);
  box-shadow: 0 14px 30px rgba(37, 99, 235, 0.4);
}

.guest-fab-badge {
  min-width: 18px;
  height: 18px;
  padding: 0 5px;
  border-radius: 999px;
  background: #ef4444;
  color: #ffffff;
  font-size: 11px;
  font-weight: 700;
  line-height: 18px;
  text-align: center;
}

.guest-drawer {
  position: fixed;
  margin: 0;
  display: flex;
  flex-direction: column;
  border-radius: 18px;
  border: 1px solid #cbd5e1;
  background: #ffffff;
  box-shadow: 0 24px 56px rgba(15, 23, 42, 0.22);
  overflow: hidden;
  z-index: 65;
}

.guest-drawer.is-dragging,
.guest-drawer.is-resizing {
  -webkit-user-select: none;
  user-select: none;
  box-shadow: 0 28px 64px rgba(15, 23, 42, 0.28);
}

.guest-drawer-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 14px;
  border-bottom: 1px solid #e2e8f0;
  background: #f8fafc;
  cursor: grab;
  touch-action: none;
  -webkit-user-select: none;
  user-select: none;
  flex-shrink: 0;
}

.guest-drawer.is-maximized .guest-drawer-header {
  cursor: default;
}

.guest-drawer-header.is-dragging {
  cursor: grabbing;
}

.guest-header-main {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.guest-drag-handle {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 24px;
  height: 28px;
  border-radius: 6px;
  color: #94a3b8;
  font-size: 13px;
  line-height: 1;
  cursor: grab;
  flex-shrink: 0;
  touch-action: none;
}

.guest-drag-handle:hover,
.guest-drag-handle:focus-visible {
  background: #e2e8f0;
  color: #334155;
  outline: 2px solid #2563eb;
  outline-offset: 1px;
}

.guest-header-title {
  min-width: 0;
}

.guest-header-icon {
  width: 14px;
  height: 14px;
}

.guest-drawer-header h3 {
  margin: 0;
  font-size: 14.5px;
  font-weight: 700;
  color: #0f172a;
}

.guest-drawer-header p {
  margin: 2px 0 0;
  font-size: 11.5px;
  color: #64748b;
  white-space: nowrap;
  overflow: hidden;
  text-overflow: ellipsis;
}

.guest-header-actions {
  display: flex;
  align-items: center;
  gap: 4px;
  flex-shrink: 0;
}

.guest-header-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 30px;
  height: 30px;
  border: 0;
  background: transparent;
  color: #64748b;
  font-size: 14px;
  cursor: pointer;
  border-radius: 8px;
  transition: background-color 140ms ease, color 140ms ease;
}

.guest-header-btn:hover {
  background: #e2e8f0;
  color: #0f172a;
}

.guest-drawer-body {
  flex: 1;
  min-height: 0;
  padding: 8px;
  background: #f8fafc;
}

/* 8-direction resize handles */
.guest-resize-handle {
  position: absolute;
  z-index: 10;
  touch-action: none;
}

.guest-resize-n {
  top: 0;
  left: 12px;
  right: 12px;
  height: 6px;
  cursor: ns-resize;
}

.guest-resize-s {
  bottom: 0;
  left: 12px;
  right: 12px;
  height: 6px;
  cursor: ns-resize;
}

.guest-resize-e {
  top: 12px;
  bottom: 12px;
  right: 0;
  width: 6px;
  cursor: ew-resize;
}

.guest-resize-w {
  top: 12px;
  bottom: 12px;
  left: 0;
  width: 6px;
  cursor: ew-resize;
}

.guest-resize-nw {
  top: 0;
  left: 0;
  width: 14px;
  height: 14px;
  cursor: nwse-resize;
}

.guest-resize-ne {
  top: 0;
  right: 0;
  width: 14px;
  height: 14px;
  cursor: nesw-resize;
}

.guest-resize-sw {
  bottom: 0;
  left: 0;
  width: 14px;
  height: 14px;
  cursor: nesw-resize;
}

.guest-resize-se {
  bottom: 0;
  right: 0;
  width: 16px;
  height: 16px;
  cursor: nwse-resize;
  display: flex;
  align-items: flex-end;
  justify-content: flex-end;
  padding: 3px;
}

.guest-resize-grip {
  width: 9px;
  height: 9px;
  border-right: 2px solid #94a3b8;
  border-bottom: 2px solid #94a3b8;
  border-bottom-right-radius: 2px;
  opacity: 0.75;
  pointer-events: none;
}

.guest-resize-se:hover .guest-resize-grip {
  border-color: #2563eb;
  opacity: 1;
}

@media (max-width: 768px) {
  .guest-inquiry-widget {
    right: 12px;
    bottom: calc(76px + env(safe-area-inset-bottom));
  }

  .guest-fab {
    padding: 8px 13px;
    font-size: 12.5px;
  }

  .guest-drawer {
    max-width: calc(100vw - 16px);
    max-height: calc(100dvh - 88px - env(safe-area-inset-bottom));
    border-radius: 14px;
  }

  .guest-drawer-header p {
    display: none;
  }
}
</style>

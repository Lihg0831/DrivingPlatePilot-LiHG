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

    <section
      v-if="open"
      data-testid="guest-inquiry-drawer"
      role="dialog"
      aria-label="游客在线咨询驾校"
      class="guest-drawer"
    >
      <header class="guest-drawer-header">
        <div>
          <h3>驾校在线咨询</h3>
          <p>无需登录即可咨询班型与费用；注册学员后自动保留历史咨询记录</p>
        </div>
        <button
          type="button"
          data-testid="guest-inquiry-close"
          class="guest-drawer-close"
          aria-label="关闭咨询窗口"
          @click="open = false"
        >
          ✕
        </button>
      </header>
      <div class="guest-drawer-body">
        <ChatWorkspace
          mode="GUEST"
          :auto-bootstrap="false"
        />
      </div>
    </section>
  </div>
</template>

<script setup>
import { computed, ref } from 'vue'
import { getActivePinia } from 'pinia'
import { ElMessage } from 'element-plus'
import ChatWorkspace from '@/components/chat/ChatWorkspace.vue'
import { useChatStore } from '@/stores/chat'
import { useUserStore } from '@/stores/user'

const userStore = useUserStore()
const activePinia = getActivePinia()
const chatStore = activePinia ? useChatStore(activePinia) : null

const open = ref(false)
const bootstrapped = ref(false)

const unreadCount = computed(() => Number(chatStore?.totalChatUnread || 0))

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
  bottom: 20px;
  z-index: 60;
}

.guest-fab {
  position: relative;
  display: inline-flex;
  align-items: center;
  gap: 8px;
  padding: 11px 18px;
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
  right: 20px;
  bottom: 74px;
  width: min(760px, calc(100vw - 32px));
  height: min(620px, calc(100dvh - 110px));
  display: flex;
  flex-direction: column;
  border-radius: 18px;
  border: 1px solid #cbd5e1;
  background: #ffffff;
  box-shadow: 0 24px 56px rgba(15, 23, 42, 0.22);
  overflow: hidden;
}

.guest-drawer-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 16px;
  border-bottom: 1px solid #e2e8f0;
  background: #f8fafc;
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
}

.guest-drawer-close {
  border: 0;
  background: transparent;
  color: #64748b;
  font-size: 16px;
  cursor: pointer;
  padding: 4px 8px;
  border-radius: 8px;
}

.guest-drawer-close:hover {
  background: #e2e8f0;
  color: #0f172a;
}

.guest-drawer-body {
  flex: 1;
  min-height: 0;
  padding: 8px;
  background: #f8fafc;
}
</style>

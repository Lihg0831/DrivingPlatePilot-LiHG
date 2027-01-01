<template>
  <div class="mobile-tabbar-host">
    <nav
      data-testid="mobile-bottom-tabbar"
      aria-label="移动端底部主导航"
      class="mobile-bottom-tabbar"
    >
      <button
        v-for="tab in tabs"
        :key="tab.key"
        type="button"
        :data-testid="`mobile-tab-${tab.key}`"
        :aria-current="isTabActive(tab) ? 'page' : undefined"
        class="mobile-tab-btn"
        :class="{ 'is-active': isTabActive(tab) }"
        @click="handleTabClick(tab)"
      >
        <span class="mobile-tab-icon-wrap">
          <component :is="tab.icon" class="mobile-tab-icon" aria-hidden="true" />
          <span
            v-if="tab.key === 'messages' && unreadCount > 0"
            data-testid="mobile-tab-messages-badge"
            class="mobile-tab-badge"
          >
            {{ unreadCount > 99 ? '99+' : unreadCount }}
          </span>
        </span>
        <span class="mobile-tab-label">{{ tab.label }}</span>
      </button>
    </nav>

    <Teleport v-if="drawerOpen && canTeleport" to="body">
      <div
        data-testid="mobile-mine-backdrop"
        class="mobile-mine-backdrop"
        aria-hidden="true"
        @click="drawerOpen = false"
      />
      <section
        data-ws-portal
        data-testid="mobile-mine-drawer"
        role="dialog"
        aria-modal="true"
        aria-label="我的快捷菜单"
        class="mobile-mine-drawer"
      >
        <header class="mobile-mine-header">
          <div class="mobile-mine-user">
            <span class="mobile-mine-avatar" aria-hidden="true">{{ userInitial }}</span>
            <div class="mobile-mine-meta">
              <strong class="mobile-mine-name">{{ displayName }}</strong>
              <span class="mobile-mine-role">{{ roleText }}</span>
            </div>
          </div>
          <button
            type="button"
            data-testid="mobile-mine-close"
            class="mobile-mine-close"
            aria-label="关闭快捷菜单"
            @click="drawerOpen = false"
          >
            <X class="size-4" aria-hidden="true" />
          </button>
        </header>

        <div class="mobile-mine-links">
          <template v-if="isAuthenticated">
            <button
              type="button"
              data-testid="mobile-drawer-link-home"
              class="mobile-mine-link"
              @click="go(roleHomePath)"
            >
              <CarFront class="size-4 text-[var(--ws-primary,#2563eb)]" aria-hidden="true" />
              <span>{{ roleHomeTitle }}</span>
            </button>

            <button
              v-if="canAccessBilling"
              type="button"
              data-testid="mobile-drawer-link-billing"
              class="mobile-mine-link"
              @click="go('/app/billing')"
            >
              <Receipt class="size-4 text-[var(--ws-primary,#2563eb)]" aria-hidden="true" />
              <span>班型与学费</span>
            </button>

            <button
              type="button"
              data-testid="mobile-drawer-link-exam-reg"
              class="mobile-mine-link"
              @click="go('/app/exam-reg')"
            >
              <FileCheck2 class="size-4 text-[var(--ws-primary,#2563eb)]" aria-hidden="true" />
              <span>考场报考</span>
            </button>

            <button
              type="button"
              data-testid="mobile-drawer-link-subject2"
              class="mobile-mine-link"
              @click="go('/app/subject2-sim')"
            >
              <Compass class="size-4 text-[var(--ws-primary,#2563eb)]" aria-hidden="true" />
              <span>科二点位模拟</span>
            </button>

            <button
              type="button"
              data-testid="mobile-drawer-link-profile"
              class="mobile-mine-link"
              @click="handleProfileClick"
            >
              <UserCircle2 class="size-4 text-[var(--ws-primary,#2563eb)]" aria-hidden="true" />
              <span>个人资料</span>
            </button>

            <button
              type="button"
              data-testid="mobile-drawer-link-all-menu"
              class="mobile-mine-link"
              @click="handleAllMenusClick"
            >
              <LayoutGrid class="size-4 text-[var(--ws-primary,#2563eb)]" aria-hidden="true" />
              <span>全部工作台菜单</span>
            </button>

            <button
              type="button"
              data-testid="mobile-drawer-link-logout"
              class="mobile-mine-link mobile-mine-link--danger"
              @click="handleLogoutClick"
            >
              <LogOut class="size-4" aria-hidden="true" />
              <span>退出登录</span>
            </button>
          </template>

          <template v-else>
            <button
              type="button"
              data-testid="mobile-drawer-link-subject2"
              class="mobile-mine-link"
              @click="go('/subject2-sim')"
            >
              <Compass class="size-4 text-[var(--ws-primary,#2563eb)]" aria-hidden="true" />
              <span>科二点位模拟</span>
            </button>
            <button
              type="button"
              data-testid="mobile-drawer-link-login"
              class="mobile-mine-link"
              @click="go('/login')"
            >
              <LogIn class="size-4 text-[var(--ws-primary,#2563eb)]" aria-hidden="true" />
              <span>登录账号</span>
            </button>
            <button
              type="button"
              data-testid="mobile-drawer-link-register"
              class="mobile-mine-link"
              @click="go('/register')"
            >
              <UserPlus class="size-4 text-[var(--ws-primary,#2563eb)]" aria-hidden="true" />
              <span>学员注册</span>
            </button>
          </template>
        </div>
      </section>
    </Teleport>
  </div>
</template>

<script setup>
import { computed, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { getActivePinia } from 'pinia'
import {
  CalendarClock,
  CarFront,
  Compass,
  FileCheck2,
  GraduationCap,
  Home,
  LayoutGrid,
  LogIn,
  LogOut,
  MessageSquare,
  Receipt,
  User,
  UserCircle2,
  UserPlus,
  X,
} from 'lucide-vue-next'
import { useChatStore } from '@/stores/chat'
import { useUserStore } from '@/stores/user'
import { formatRole } from '@/utils/labelMaps'

const props = defineProps({
  inWorkspace: { type: Boolean, default: false },
})

const emit = defineEmits(['open-profile', 'open-workspace-menu', 'logout'])

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()
const activePinia = getActivePinia()
const chatStore = activePinia ? useChatStore(activePinia) : null

const drawerOpen = ref(false)
const canTeleport = typeof document !== 'undefined' && Boolean(document.body)

const isAuthenticated = computed(() => Boolean(userStore?.token && userStore?.user))
const roleCode = computed(() => String(userStore?.user?.roleCode || '').toUpperCase())
const isStudent = computed(() => roleCode.value === 'STUDENT')
const canAccessBilling = computed(() => ['STUDENT', 'SCHOOL', 'ADMIN'].includes(roleCode.value))

const unreadCount = computed(() => Number(chatStore?.totalUnreadBadge || chatStore?.totalChatUnread || 0))

const displayName = computed(() => {
  if (!isAuthenticated.value) return '游客体验'
  return userStore.user?.nickname || userStore.user?.username || '工作台成员'
})

const userInitial = computed(() => displayName.value.trim().slice(0, 1) || '用')

const roleText = computed(() => {
  if (!isAuthenticated.value) return '未登录 · 免费试刷与选校'
  return formatRole(roleCode.value)
})

const roleHomePath = computed(() => {
  if (roleCode.value === 'ADMIN' || roleCode.value === 'SCHOOL') return '/app/dashboard'
  if (roleCode.value === 'COACH') return '/app/my-students'
  return '/app/my-driving'
})

const roleHomeTitle = computed(() => {
  if (roleCode.value === 'ADMIN' || roleCode.value === 'SCHOOL') return '数据看板'
  if (roleCode.value === 'COACH') return '我的学员'
  return '我的学车'
})

const tabs = computed(() => [
  {
    key: 'home',
    label: '首页',
    icon: Home,
    path: '/',
    matchPaths: ['/'],
  },
  {
    key: 'practice',
    label: '刷题模拟',
    icon: GraduationCap,
    path: isAuthenticated.value
      ? (isStudent.value ? '/app/mock-exam' : '/app/subject2-sim')
      : '/subject2-sim',
    matchPaths: ['/app/mock-exam', '/app/subject2-sim', '/subject2-sim', '/app/wrong-book', '/app/mock-records'],
  },
  {
    key: 'appointments',
    label: '约车报考',
    icon: CalendarClock,
    path: isAuthenticated.value ? '/app/appointments' : '/login?redirect=%2Fapp%2Fappointments',
    matchPaths: ['/app/appointments', '/app/exam-reg'],
  },
  {
    key: 'messages',
    label: '消息',
    icon: MessageSquare,
    path: isAuthenticated.value ? '/app/messages' : '/login?redirect=%2Fapp%2Fmessages',
    matchPaths: ['/app/messages'],
  },
  {
    key: 'mine',
    label: '我的',
    icon: User,
    action: 'drawer',
    matchPaths: ['/app/my-driving', '/app/my-students', '/app/dashboard', '/app/billing'],
  },
])

function isTabActive(tab) {
  if (tab.action === 'drawer' && drawerOpen.value) return true
  const currentPath = String(route?.path || '/')
  return Array.isArray(tab.matchPaths) && tab.matchPaths.includes(currentPath)
}

function handleTabClick(tab) {
  if (tab.action === 'drawer') {
    drawerOpen.value = !drawerOpen.value
    return
  }
  drawerOpen.value = false
  if (tab.path) {
    router?.push?.(tab.path)
  }
}

function go(targetPath) {
  drawerOpen.value = false
  if (targetPath) {
    router?.push?.(targetPath)
  }
}

function handleProfileClick() {
  drawerOpen.value = false
  if (props.inWorkspace) {
    emit('open-profile')
  } else {
    router?.push?.(roleHomePath.value)
  }
}

function handleAllMenusClick() {
  drawerOpen.value = false
  if (props.inWorkspace) {
    emit('open-workspace-menu')
  } else {
    router?.push?.(roleHomePath.value)
  }
}

async function handleLogoutClick() {
  drawerOpen.value = false
  if (props.inWorkspace) {
    emit('logout')
    return
  }
  if (typeof userStore.logout === 'function') {
    await userStore.logout()
  } else {
    userStore.clearAuth?.()
  }
  router?.push?.('/')
}

watch(() => route?.fullPath, () => {
  drawerOpen.value = false
})

defineExpose({
  drawerOpen,
  tabs,
})
</script>

<style scoped>
.mobile-tabbar-host {
  display: none;
}

@media (max-width: 768px) {
  .mobile-tabbar-host {
    display: block;
  }
}

.mobile-bottom-tabbar {
  position: fixed;
  inset-inline: 0;
  inset-block-end: 0;
  z-index: 55;
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  align-items: center;
  min-block-size: calc(58px + env(safe-area-inset-bottom));
  padding-block: 4px calc(4px + env(safe-area-inset-bottom));
  padding-inline: 4px;
  border-top: 1px solid var(--ws-border, #e5e7eb);
  background: color-mix(in srgb, var(--ws-surface, #ffffff) 96%, transparent);
  backdrop-filter: blur(12px);
  box-shadow: 0 -4px 18px rgba(15, 23, 42, 0.06);
}

.mobile-tab-btn {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 2px;
  min-block-size: 46px;
  padding: 2px 4px;
  border: 0;
  border-radius: 10px;
  background: transparent;
  color: var(--ws-ink-muted, #64748b);
  font: inherit;
  font-size: 11px;
  font-weight: 500;
  cursor: pointer;
  transition: color 140ms ease, background-color 140ms ease;
}

.mobile-tab-btn.is-active {
  color: var(--ws-primary, #2563eb);
  font-weight: 700;
}

.mobile-tab-icon-wrap {
  position: relative;
  display: inline-flex;
  align-items: center;
  justify-content: center;
}

.mobile-tab-icon {
  inline-size: 20px;
  block-size: 20px;
}

.mobile-tab-badge {
  position: absolute;
  inset-block-start: -4px;
  inset-inline-end: -9px;
  min-inline-size: 16px;
  block-size: 16px;
  padding: 0 4px;
  border-radius: 999px;
  background: #dc2626;
  color: #ffffff;
  font-size: 10px;
  font-weight: 700;
  line-height: 16px;
  text-align: center;
}

.mobile-tab-label {
  max-inline-size: 100%;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.mobile-mine-backdrop {
  position: fixed;
  inset: 0;
  z-index: 1040;
  background: rgba(15, 23, 42, 0.45);
  backdrop-filter: blur(2px);
}

.mobile-mine-drawer {
  position: fixed;
  inset-inline: 0;
  inset-block-end: 0;
  z-index: 1050;
  border-top-left-radius: 20px;
  border-top-right-radius: 20px;
  border-top: 1px solid var(--ws-border, #e4e4e7);
  background: var(--ws-surface, #ffffff);
  color: var(--ws-ink, #09090b);
  padding: 16px 16px calc(20px + env(safe-area-inset-bottom));
  box-shadow: 0 -16px 40px rgba(15, 23, 42, 0.18);
}

.mobile-mine-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding-bottom: 12px;
  border-bottom: 1px solid var(--ws-border, #e4e4e7);
}

.mobile-mine-user {
  display: flex;
  align-items: center;
  gap: 10px;
  min-width: 0;
}

.mobile-mine-avatar {
  display: grid;
  place-items: center;
  inline-size: 38px;
  block-size: 38px;
  border-radius: 999px;
  background: var(--ws-primary-soft, #eff6ff);
  color: var(--ws-primary, #2563eb);
  font-size: 14px;
  font-weight: 700;
  flex-shrink: 0;
}

.mobile-mine-meta {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.mobile-mine-name {
  font-size: 14px;
  font-weight: 700;
  color: var(--ws-ink, #09090b);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.mobile-mine-role {
  font-size: 11.5px;
  color: var(--ws-ink-muted, #64748b);
}

.mobile-mine-close {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  inline-size: 34px;
  block-size: 34px;
  border: 1px solid var(--ws-border, #e4e4e7);
  border-radius: 10px;
  background: var(--ws-surface-muted, #f4f4f5);
  color: var(--ws-ink-secondary, #52525b);
  cursor: pointer;
}

.mobile-mine-links {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 8px;
  margin-top: 14px;
}

.mobile-mine-link {
  display: flex;
  align-items: center;
  gap: 8px;
  min-block-size: 44px;
  padding: 0 12px;
  border: 1px solid var(--ws-border, #e4e4e7);
  border-radius: 12px;
  background: var(--ws-surface-muted, #f8fafc);
  color: var(--ws-ink, #09090b);
  font: inherit;
  font-size: 13px;
  font-weight: 600;
  text-align: left;
  cursor: pointer;
}

.mobile-mine-link--danger {
  grid-column: 1 / -1;
  justify-content: center;
  border-color: #fecaca;
  background: #fef2f2;
  color: #dc2626;
}
</style>

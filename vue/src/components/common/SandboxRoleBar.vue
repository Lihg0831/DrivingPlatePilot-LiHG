<template>
  <aside
    v-if="sandboxEnabled"
    data-testid="sandbox-role-bar"
    aria-label="开发演示沙箱工具条"
    class="fixed bottom-3 left-1/2 z-[1150] -translate-x-1/2 max-w-[96vw]"
  >
    <div
      v-if="collapsed"
      class="flex items-center gap-2 rounded-full border border-amber-300/80 bg-white/95 px-3 py-1.5 text-xs shadow-lg backdrop-blur-md dark:border-amber-700/70 dark:bg-zinc-900/95"
    >
      <span class="inline-flex items-center gap-1.5 font-semibold text-amber-700 dark:text-amber-300">
        <span class="size-2 rounded-full bg-amber-500" aria-hidden="true" />
        <span>沙箱 · {{ currentRoleLabel }}</span>
      </span>
      <button
        type="button"
        data-testid="sandbox-expand-btn"
        class="rounded-full border border-zinc-200 px-2 py-0.5 text-[11px] font-medium text-zinc-700 hover:bg-zinc-100 dark:border-zinc-700 dark:text-zinc-200 dark:hover:bg-zinc-800 cursor-pointer"
        @click="collapsed = false"
      >
        展开快切
      </button>
    </div>

    <div
      v-else
      class="flex flex-wrap items-center gap-1.5 rounded-2xl border border-amber-300/85 bg-white/95 px-3 py-2 text-xs shadow-xl backdrop-blur-md dark:border-amber-700/70 dark:bg-zinc-900/95"
    >
      <span class="inline-flex items-center gap-1.5 pr-1 font-semibold text-amber-700 dark:text-amber-300">
        <span class="size-2 rounded-full bg-amber-500" aria-hidden="true" />
        <span>DEV/DEMO 沙箱</span>
      </span>

      <div role="group" aria-label="五角色快速切换" class="flex flex-wrap items-center gap-1">
        <button
          v-for="role in ROLE_ITEMS"
          :key="role.code"
          type="button"
          :data-testid="`sandbox-role-${role.code}`"
          :disabled="busy"
          class="rounded-lg px-2.5 py-1 text-xs font-medium transition-colors cursor-pointer disabled:opacity-50"
          :class="currentRole === role.code
            ? 'bg-blue-600 text-white shadow-xs'
            : 'border border-zinc-200 bg-zinc-50 text-zinc-700 hover:bg-zinc-100 dark:border-zinc-700 dark:bg-zinc-800 dark:text-zinc-200 dark:hover:bg-zinc-700'"
          @click="handleSwitchRole(role.code)"
        >
          {{ role.label }}
        </button>
      </div>

      <span class="mx-0.5 h-4 w-px bg-zinc-200 dark:bg-zinc-700" aria-hidden="true" />

      <template v-if="!confirmingReset">
        <button
          type="button"
          data-testid="sandbox-reset-btn"
          :disabled="busy"
          class="rounded-lg border border-rose-200 bg-rose-50 px-2.5 py-1 text-xs font-medium text-rose-700 hover:bg-rose-100 dark:border-rose-800/70 dark:bg-rose-950/60 dark:text-rose-200 cursor-pointer disabled:opacity-50"
          @click="confirmingReset = true"
        >
          {{ resetting ? '重置中...' : '重置演示数据' }}
        </button>
      </template>
      <template v-else>
        <div class="inline-flex items-center gap-1" data-testid="sandbox-reset-confirm-group">
          <button
            type="button"
            data-testid="sandbox-reset-confirm-btn"
            :disabled="busy"
            class="rounded-lg bg-rose-600 px-2.5 py-1 text-xs font-medium text-white hover:bg-rose-700 cursor-pointer disabled:opacity-50"
            @click="handleResetSandbox"
          >
            确认重置
          </button>
          <button
            type="button"
            data-testid="sandbox-reset-cancel-btn"
            :disabled="busy"
            class="rounded-lg border border-zinc-200 px-2 py-1 text-xs text-zinc-600 hover:bg-zinc-100 dark:border-zinc-700 dark:text-zinc-300 cursor-pointer"
            @click="confirmingReset = false"
          >
            取消
          </button>
        </div>
      </template>

      <button
        type="button"
        data-testid="sandbox-collapse-btn"
        aria-label="收起沙箱工具条"
        class="ml-0.5 rounded-lg px-1.5 py-1 text-[11px] text-zinc-500 hover:bg-zinc-100 hover:text-zinc-800 dark:text-zinc-400 dark:hover:bg-zinc-800 cursor-pointer"
        @click="collapsed = true"
      >
        收起
      </button>
    </div>
  </aside>
</template>

<script setup>
import { computed, onMounted, ref } from 'vue'
import { useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { getActivePinia } from 'pinia'
import { resetSandboxData, switchSandboxRole } from '@/api/sandbox'
import { resetGlobalAgentRunTracker } from '@/features/agent/useGlobalAgentRunTracker'
import { resetAlertCenterState } from '@/features/alerts/useAlertCenter'
import { useChatStore } from '@/stores/chat'
import { useUserStore } from '@/stores/user'

const ROLE_ITEMS = [
  { code: 'GUEST', label: '游客' },
  { code: 'STUDENT', label: '学员' },
  { code: 'COACH', label: '教练' },
  { code: 'SCHOOL', label: '驾校' },
  { code: 'ADMIN', label: '管理员' },
]

const ROLE_HOME_PATHS = {
  GUEST: '/',
  STUDENT: '/app/my-driving',
  COACH: '/app/my-students',
  SCHOOL: '/app/dashboard',
  ADMIN: '/app/dashboard',
}

const router = useRouter()
const userStore = useUserStore()
const activePinia = getActivePinia()
const chatStore = activePinia ? useChatStore(activePinia) : null

const sandboxEnabled = ref(false)
const collapsed = ref(false)
const switching = ref(false)
const resetting = ref(false)
const confirmingReset = ref(false)

const busy = computed(() => switching.value || resetting.value)
const currentRole = computed(() => {
  if (!userStore?.token || !userStore?.user?.roleCode) {
    return 'GUEST'
  }
  return String(userStore.user.roleCode).toUpperCase()
})
const currentRoleLabel = computed(
  () => ROLE_ITEMS.find((item) => item.code === currentRole.value)?.label || '游客',
)

function shouldProbeActuatorInfo() {
  return Boolean(import.meta.env.DEV || import.meta.env.VITE_SANDBOX_ENABLED === 'true')
}

async function probeSandboxAvailability() {
  if (!shouldProbeActuatorInfo() || typeof fetch !== 'function') {
    return false
  }
  try {
    const resp = await fetch('/api/actuator/info', {
      method: 'GET',
      headers: { Accept: 'application/json' },
    })
    if (!resp || !resp.ok) {
      return false
    }
    const info = await resp.json()
    const enabled = info?.sandbox?.enabled === true
    sandboxEnabled.value = enabled
    return enabled
  } catch {
    sandboxEnabled.value = false
    return false
  }
}

function cleanupSessionStateBeforeSwitch() {
  if (typeof chatStore?.resetAll === 'function') {
    chatStore.resetAll()
  } else {
    chatStore?.disconnect?.()
  }
  userStore?.clearAuth?.()
  resetGlobalAgentRunTracker()
  resetAlertCenterState()
}

async function handleSwitchRole(roleCode) {
  if (busy.value) return
  switching.value = true
  confirmingReset.value = false
  try {
    cleanupSessionStateBeforeSwitch()
    const res = await switchSandboxRole(roleCode)
    if (!res || res.guest || res.roleCode === 'GUEST') {
      ElMessage.success('已切换至游客体验视角')
      await router.push('/')
      return
    }
    userStore.setAuth(res.token, res.user, res.refreshToken)
    const targetPath = res.defaultRoute || ROLE_HOME_PATHS[res.roleCode] || '/app/dashboard'
    ElMessage.success(`已切换至${ROLE_ITEMS.find((r) => r.code === res.roleCode)?.label || res.roleCode}演示账号`)
    await router.push(targetPath)
  } catch (err) {
    ElMessage.error(err?.message || '沙箱角色切换失败')
  } finally {
    switching.value = false
  }
}

async function handleResetSandbox() {
  if (busy.value) return
  resetting.value = true
  try {
    const res = await resetSandboxData()
    confirmingReset.value = false
    cleanupSessionStateBeforeSwitch()
    ElMessage.success(res?.message || '沙箱演示数据已重置')
    await router.push('/')
  } catch (err) {
    ElMessage.error(err?.message || '沙箱重置失败')
  } finally {
    resetting.value = false
  }
}

onMounted(() => {
  if (!shouldProbeActuatorInfo()) return
  void probeSandboxAvailability()
})

defineExpose({
  sandboxEnabled,
  probeSandboxAvailability,
  handleSwitchRole,
  handleResetSandbox,
})
</script>

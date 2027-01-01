<template>
  <Sheet :open="open" @update:open="handleOpenChange">
    <SheetContent
      side="right"
      data-testid="alert-center-drawer"
      class="w-full sm:max-w-[440px] flex flex-col bg-[var(--ws-surface)] text-[var(--ws-ink)] border-l border-[var(--ws-border)] p-0 overflow-x-hidden"
    >
      <SheetHeader class="px-5 pt-5 pb-3 border-b border-[var(--ws-border)] shrink-0">
        <div class="flex items-center justify-between gap-2 pr-6">
          <SheetTitle class="text-[16px] font-semibold text-[var(--ws-ink)]">
            实时预警与提醒中心
          </SheetTitle>
          <Button
            v-if="unreadCount > 0"
            type="button"
            variant="ghost"
            size="sm"
            data-testid="alerts-mark-all-read"
            class="h-7 px-2 text-[12px] text-[var(--ws-primary)]"
            @click="handleMarkAllRead"
          >
            全部已读
          </Button>
        </div>
        <SheetDescription class="text-[12.5px] text-[var(--ws-ink-secondary)]">
          {{ headerSubtitle }}
        </SheetDescription>
      </SheetHeader>

      <!-- Top drawer view switcher -->
      <div class="px-5 py-2 border-b border-[var(--ws-border)] bg-[var(--ws-surface-muted)]/35 flex items-center gap-1.5 shrink-0">
        <button
          type="button"
          data-testid="alert-drawer-tab-inbox"
          class="rounded-lg px-3 py-1 text-xs font-semibold transition-colors cursor-pointer"
          :class="drawerTab === 'inbox'
            ? 'bg-[var(--ws-primary)] text-white'
            : 'text-[var(--ws-ink-secondary)] hover:bg-[var(--ws-surface-muted)]'"
          @click="drawerTab = 'inbox'"
        >
          站内预警与提醒
        </button>
        <button
          type="button"
          data-testid="alert-drawer-tab-external"
          class="rounded-lg px-3 py-1 text-xs font-semibold transition-colors cursor-pointer"
          :class="drawerTab === 'external'
            ? 'bg-[var(--ws-primary)] text-white'
            : 'text-[var(--ws-ink-secondary)] hover:bg-[var(--ws-surface-muted)]'"
          @click="drawerTab = 'external'"
        >
          站外邮件 / Webhook
        </button>
      </div>

      <!-- External Reminder Settings Panel -->
      <div v-if="drawerTab === 'external'" class="flex-1 min-h-0 overflow-y-auto px-4 py-4">
        <ExternalReminderCard />
      </div>

      <template v-else>
      <!-- Scheme A preference bar for SCHOOL / COACH -->
      <div
        v-if="canConfigurePreferences"
        data-testid="alert-preference-panel"
        class="px-5 py-3 border-b border-[var(--ws-border)] bg-[var(--ws-surface-muted)]/60 shrink-0 space-y-2"
      >
        <div class="flex items-center justify-between gap-3">
          <div class="min-w-0">
            <p class="text-[13px] font-medium text-[var(--ws-ink)]">高危预警自动直发提醒</p>
            <p class="text-[11.5px] text-[var(--ws-ink-muted)]">
              开启后，命中高危规则时除通知您外，同步向对应对象推送站内提醒
            </p>
          </div>
          <Switch
            data-testid="alert-auto-forward-switch"
            :model-value="preferences.autoForwardEnabled === 1"
            :disabled="prefsSaving"
            aria-label="高危预警自动直发提醒"
            @update:model-value="toggleAutoForward"
          />
        </div>
        <div class="flex items-center justify-between gap-2 text-[12px]">
          <span class="text-[var(--ws-ink-secondary)]">同规则冷却防刷屏窗口</span>
          <select
            data-testid="alert-cooldown-select"
            :value="preferences.cooldownHours"
            :disabled="prefsSaving"
            class="rounded-md border border-[var(--ws-border)] bg-[var(--ws-surface)] px-2 py-1 text-[12px] text-[var(--ws-ink)]"
            @change="changeCooldown($event.target.value)"
          >
            <option :value="12">12 小时</option>
            <option :value="24">24 小时（推荐）</option>
            <option :value="48">48 小时</option>
            <option :value="72">72 小时</option>
          </select>
        </div>
      </div>

      <!-- Filters -->
      <div class="px-5 py-2.5 border-b border-[var(--ws-border)] flex flex-wrap items-center justify-between gap-2 shrink-0">
        <div class="inline-flex rounded-lg bg-[var(--ws-surface-muted)] p-0.5 text-[12px]">
          <button
            type="button"
            data-testid="alerts-filter-all"
            class="rounded-md px-2.5 py-1 font-medium transition-colors cursor-pointer"
            :class="statusFilter === 'ALL' ? 'bg-[var(--ws-surface)] text-[var(--ws-ink)] shadow-xs' : 'text-[var(--ws-ink-secondary)]'"
            @click="switchStatusFilter('ALL')"
          >
            全部
          </button>
          <button
            type="button"
            data-testid="alerts-filter-unread"
            class="rounded-md px-2.5 py-1 font-medium transition-colors cursor-pointer"
            :class="statusFilter === 'UNREAD' ? 'bg-[var(--ws-surface)] text-[var(--ws-ink)] shadow-xs' : 'text-[var(--ws-ink-secondary)]'"
            @click="switchStatusFilter('UNREAD')"
          >
            未读（{{ unreadCount }}）
          </button>
        </div>

        <div class="inline-flex gap-1 text-[12px]">
          <button
            v-for="opt in TYPE_FILTERS"
            :key="opt.value"
            type="button"
            class="rounded-md px-2 py-1 border transition-colors cursor-pointer"
            :class="typeFilter === opt.value
              ? 'border-[var(--ws-primary)] bg-[var(--ws-primary-soft)] text-[var(--ws-primary)] font-medium'
              : 'border-[var(--ws-border)] text-[var(--ws-ink-secondary)] hover:bg-[var(--ws-surface-muted)]'"
            @click="switchTypeFilter(opt.value)"
          >
            {{ opt.label }}
          </button>
        </div>
      </div>

      <!-- Notification list -->
      <div class="flex-1 min-h-0 overflow-y-auto px-5 py-3 space-y-2.5">
        <div v-if="loading && !items.length" class="py-10 text-center text-[13px] text-[var(--ws-ink-muted)]">
          正在加载预警与提醒…
        </div>
        <div
          v-else-if="!items.length"
          data-testid="alerts-empty-state"
          class="py-12 text-center text-[13px] text-[var(--ws-ink-muted)]"
        >
          {{ isStudentRole ? '当前暂无新提醒，教练通知与平台回复会第一时间送达这里' : '当前暂无符合条件的预警或提醒' }}
        </div>

        <article
          v-for="item in items"
          :key="item.id"
          data-testid="alert-item"
          class="rounded-xl border p-3.5 transition-colors space-y-2"
          :class="item.status === 'UNREAD'
            ? 'border-[var(--ws-primary)]/40 bg-[var(--ws-primary-soft)]/35'
            : 'border-[var(--ws-border)] bg-[var(--ws-surface)]'"
        >
          <div class="flex items-start justify-between gap-2">
            <div class="flex items-center gap-1.5 min-w-0">
              <span
                v-if="item.status === 'UNREAD'"
                class="size-2 shrink-0 rounded-full bg-[var(--ws-primary)]"
                aria-label="未读"
              />
              <span
                class="shrink-0 rounded-full px-2 py-0.5 text-[11px] font-semibold"
                :class="severityClass(item.severity)"
              >
                {{ severityLabel(item.severity) }}
              </span>
              <span class="truncate text-[13.5px] font-semibold text-[var(--ws-ink)]">
                {{ item.title }}
              </span>
            </div>
            <span class="shrink-0 text-[11px] text-[var(--ws-ink-muted)]">
              {{ formatShortTime(item.createTime) }}
            </span>
          </div>

          <p class="text-[12.5px] leading-relaxed text-[var(--ws-ink-secondary)]">
            {{ item.content }}
          </p>

          <div class="flex flex-wrap items-center justify-between gap-2 pt-1">
            <span class="text-[11px] text-[var(--ws-ink-muted)]">
              {{ item.status === 'HANDLED' ? '已发提醒处理' : formatAlertType(item.alertType) }}
            </span>
            <div class="flex flex-wrap items-center gap-1.5">
              <button
                v-if="item.status === 'UNREAD'"
                type="button"
                data-testid="alert-item-mark-read"
                class="rounded-md border border-[var(--ws-border)] bg-[var(--ws-surface)] px-2 py-1 text-[11.5px] text-[var(--ws-ink-secondary)] hover:bg-[var(--ws-surface-muted)] cursor-pointer"
                @click="markRead(item.id)"
              >
                已读
              </button>
              <button
                v-if="item.actionPath"
                type="button"
                data-testid="alert-item-goto"
                class="rounded-md border border-[var(--ws-border)] bg-[var(--ws-surface)] px-2 py-1 text-[11.5px] text-[var(--ws-primary)] hover:bg-[var(--ws-primary-soft)] cursor-pointer"
                @click="goToItem(item)"
              >
                前往查看
              </button>
              <button
                v-if="canSendReminderFor(item)"
                type="button"
                data-testid="alert-item-remind-btn"
                class="rounded-md bg-[var(--ws-primary)] px-2.5 py-1 text-[11.5px] font-medium text-white hover:opacity-90 cursor-pointer"
                @click="openRemindForAlert(item)"
              >
                {{ item.targetType === 'COACH' ? '提醒教练整改' : '一键提醒学员' }}
              </button>
            </div>
          </div>
        </article>
      </div>
      </template>
    </SheetContent>
  </Sheet>

  <RemindDialog
    v-model:open="remindOpen"
    :target="activeRemindTarget"
    :source-alert-id="activeSourceAlertId"
    @sent="handleReminderSent"
  />
</template>

<script setup>
import { computed, defineAsyncComponent, ref, watch } from 'vue'
import { useRouter } from 'vue-router'
import { Button } from '@/components/ui/button'
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetHeader,
  SheetTitle,
} from '@/components/ui/sheet'
import { Switch } from '@/components/ui/switch'
import RemindDialog from '@/components/workspace/RemindDialog.vue'
import { useAlertCenter } from '@/features/alerts/useAlertCenter'
import { useUserStore } from '@/stores/user'
import { formatAlertType } from '@/utils/labelMaps'

const ExternalReminderCard = defineAsyncComponent(() => import('@/components/exam/ExternalReminderCard.vue'))

const TYPE_FILTERS = [
  { value: 'ALL', label: '全部类型' },
  { value: 'MONITOR_ALERT', label: '系统预警' },
  { value: 'ACTION_REMINDER', label: '督促提醒' },
  { value: 'PLATFORM_FEEDBACK', label: '平台反馈' },
]

const props = defineProps({
  open: { type: Boolean, default: false },
})

const emit = defineEmits(['update:open'])
const router = useRouter()
const userStore = useUserStore()
const isStudentRole = computed(() => String(userStore.user?.roleCode || '').toUpperCase() === 'STUDENT')

const {
  unreadCount,
  items,
  loading,
  connected,
  statusFilter,
  typeFilter,
  preferences,
  prefsSaving,
  canConfigurePreferences,
  loadAlerts,
  loadPreferences,
  savePreferences,
  markRead,
  markAllRead,
  refreshUnread,
} = useAlertCenter()

const remindOpen = ref(false)
const drawerTab = ref('inbox')
const activeRemindTarget = ref(null)
const activeSourceAlertId = ref(null)

const headerSubtitle = computed(() => {
  if (isStudentRole.value) {
    return connected.value
      ? '实时推送已连接，教练提醒与平台官方回复将第一时间送达'
      : '已开启自动定时刷新，随时掌握最新练车与平台通知'
  }
  return connected.value
    ? '实时推送已连接，高危学情与督促提醒将第一时间送达'
    : '已开启自动定时刷新，随时掌握最新学情预警与提醒'
})

watch(
  () => props.open,
  (isOpen) => {
    if (isOpen) {
      void refreshUnread()
      void loadAlerts(1, 20)
      void loadPreferences()
    }
  },
)

function handleOpenChange(nextOpen) {
  emit('update:open', Boolean(nextOpen))
}

function switchStatusFilter(val) {
  statusFilter.value = val
  void loadAlerts(1, 20)
}

function switchTypeFilter(val) {
  typeFilter.value = val
  void loadAlerts(1, 20)
}

async function handleMarkAllRead() {
  try {
    await markAllRead()
  } catch {
    // Ignore transient failure
  }
}

async function toggleAutoForward(checked) {
  try {
    await savePreferences({
      autoForwardEnabled: Boolean(checked),
      cooldownHours: preferences.value.cooldownHours,
    })
  } catch {
    // Ignore transient failure
  }
}

async function changeCooldown(val) {
  const hours = Number(val)
  if (!Number.isFinite(hours)) return
  try {
    await savePreferences({
      autoForwardEnabled: preferences.value.autoForwardEnabled === 1,
      cooldownHours: hours,
    })
  } catch {
    // Ignore transient failure
  }
}

function canSendReminderFor(item) {
  if (!canConfigurePreferences.value) return false
  if (item?.alertType !== 'MONITOR_ALERT') return false
  if (item?.status === 'HANDLED') return false
  return (item?.targetType === 'STUDENT' || item?.targetType === 'COACH') && Number(item?.targetId) > 0
}

function openRemindForAlert(item) {
  activeSourceAlertId.value = item.id
  activeRemindTarget.value = {
    targetType: item.targetType,
    targetId: item.targetId,
    targetName: item.targetName || (item.targetType === 'COACH' ? '教练' : '学员'),
    ruleCode: item.ruleCode || 'MANUAL_REMINDER',
    defaultTitle: item.title || '学习进度提醒',
    defaultContent: item.content || '',
  }
  remindOpen.value = true
}

function handleReminderSent() {
  void loadAlerts(1, 20)
  void refreshUnread()
}

async function goToItem(item) {
  if (item.status === 'UNREAD') {
    void markRead(item.id)
  }
  handleOpenChange(false)
  if (item.actionPath && router?.push) {
    const targetPath = item.actionPath === '/app/role-agent'
      ? '/app/intelligent-assistant'
      : item.actionPath
    await router.push(targetPath)
  }
}

function severityLabel(sev) {
  if (sev === 'HIGH') return '高危'
  if (sev === 'MEDIUM') return '需留意'
  return '提醒'
}

function severityClass(sev) {
  if (sev === 'HIGH') return 'bg-red-100 text-red-700'
  if (sev === 'MEDIUM') return 'bg-amber-100 text-amber-800'
  return 'bg-blue-100 text-blue-700'
}

function formatShortTime(raw) {
  if (!raw) return ''
  return String(raw).replace('T', ' ').slice(5, 16)
}
</script>

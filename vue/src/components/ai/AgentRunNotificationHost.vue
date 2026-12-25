<template>
  <span class="agent-run-notify-host" aria-hidden="true" />
</template>

<script setup>
import { computed, h, onBeforeUnmount, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElNotification } from 'element-plus'

import {
  resetGlobalAgentRunTracker,
  useGlobalAgentRunTracker,
} from '@/features/agent/useGlobalAgentRunTracker'
import { useUserStore } from '@/stores/user'

const route = useRoute()
const router = useRouter()
const store = useUserStore()
const tracker = useGlobalAgentRunTracker()

const activeHandles = new Set()
let lastRecoveredIdentity = ''

const roleCode = computed(() => String(store.user?.roleCode || '').trim().toUpperCase())
const identityKey = computed(() => {
  if (!store.token || !store.user) return ''
  const user = store.user || {}
  const identity = user.id ?? user.userId ?? user.username ?? user.loginName ?? 'anonymous'
  return `${store.token}:${identity}:${roleCode.value || 'anonymous'}`
})

function normalizePath(path) {
  const raw = String(path || '').split(/[?#]/)[0].trim()
  if (!raw || raw === '/') return '/'
  return raw.replace(/\/+$/, '')
}

function closeAllNotifications() {
  for (const handle of activeHandles) {
    try {
      handle?.close?.()
    } catch {
      // ignore close errors
    }
  }
  activeHandles.clear()
}

function sanitizeSummary(rawSummary, isAdmin) {
  const text = typeof rawSummary === 'string' ? rawSummary.trim() : ''
  if (!text) return ''
  if (isAdmin) return text
  return text.replace(/^\[降级\]\s*/g, '').replace(/已降级|降级/g, '').trim()
}

function openTargetReport(note, handleRef) {
  tracker.requestOpenRun(note.runId, note.detail, note.agentType, note.identityKey)
  if (handleRef.current) {
    try {
      handleRef.current.close()
    } catch {
      // ignore
    }
    activeHandles.delete(handleRef.current)
  }
  router?.push?.({
    path: note.originPath || '/app/intelligent-assistant',
    query: { runId: String(note.runId) },
  })
}

watch(
  identityKey,
  (nextKey, prevKey) => {
    if (prevKey !== undefined && prevKey !== nextKey) {
      closeAllNotifications()
      if (!nextKey) {
        resetGlobalAgentRunTracker()
        lastRecoveredIdentity = ''
        return
      }
    }
    if (nextKey && roleCode.value && nextKey !== lastRecoveredIdentity) {
      lastRecoveredIdentity = nextKey
      void tracker.recoverActiveRun(nextKey, roleCode.value)
    }
  },
  { immediate: true },
)

watch(
  () => tracker.latestNotification.value,
  (note) => {
    if (!note || !note.runId) return
    if (!identityKey.value) {
      tracker.acknowledgeNotification(note.runId)
      return
    }
    if (note.identityKey && note.identityKey !== identityKey.value) {
      return
    }
    if (normalizePath(route?.path) === normalizePath(note.originPath)) {
      tracker.acknowledgeNotification(note.runId)
      return
    }

    const isAdmin = String(note.roleCode || roleCode.value).toUpperCase() === 'ADMIN'
    const isFailed = note.status === 'FAILED'
    const isDegraded = note.status === 'DEGRADED'

    const type = isFailed
      ? 'error'
      : (isAdmin && isDegraded ? 'warning' : 'success')

    const baseTitle = note.title || (note.agentType === 'STUDENT_DRIVING' ? '驾考练习建议' : '智能助手分析')
    const title = isFailed
      ? `${baseTitle}未能完成`
      : (isAdmin && isDegraded ? `${baseTitle}已完成（已降级）` : `${baseTitle}已完成`)

    const summaryText = isFailed
      ? (note.error || '本次任务未能完成，点击前往查看详情或重新发起。')
      : (sanitizeSummary(note.summary, isAdmin) || '报告已生成完毕，点击即可直达查看完整内容。')

    const ctaLabel = isFailed ? '前往查看' : '立即查看'
    const handleRef = { current: null }

    const messageNode = h('div', { class: 'agent-run-notify-content' }, [
      h(
        'p',
        {
          style: {
            margin: '0 0 10px',
            fontSize: '13px',
            lineHeight: '1.5',
            color: '#475569',
            wordBreak: 'break-word',
          },
        },
        summaryText,
      ),
      h(
        'button',
        {
          type: 'button',
          'data-testid': 'agent-notify-open-btn',
          style: {
            display: 'inline-flex',
            alignItems: 'center',
            gap: '4px',
            padding: '5px 12px',
            borderRadius: '6px',
            border: 'none',
            background: '#2563eb',
            color: '#ffffff',
            fontSize: '12.5px',
            fontWeight: '600',
            cursor: 'pointer',
          },
          onClick: () => openTargetReport(note, handleRef),
        },
        ctaLabel,
      ),
    ])

    const handle = ElNotification({
      title,
      type,
      duration: 8000,
      position: 'top-right',
      message: messageNode,
      onClose: () => {
        if (handleRef.current) {
          activeHandles.delete(handleRef.current)
        }
      },
    })
    if (handle) {
      handleRef.current = handle
      activeHandles.add(handle)
    }
    tracker.acknowledgeNotification(note.runId)
  },
  { immediate: true },
)

onBeforeUnmount(() => {
  closeAllNotifications()
})
</script>

<style scoped>
.agent-run-notify-host {
  display: none;
}
</style>

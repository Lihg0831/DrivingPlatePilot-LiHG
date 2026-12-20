<template>
  <section data-testid="dashboard-highlight-actions" class="highlight-action-section">
    <div v-if="normalizedHighlights.length" class="dashboard-block">
      <h3 class="block-title">{{ highlightsTitle }}</h3>
      <div class="highlights-grid">
        <article
          v-for="item in visibleHighlights"
          :key="item.key"
          data-testid="dashboard-highlight-card"
          class="highlight-card"
          :class="`highlight-card--${item.tone}`"
          :data-level="item.level"
        >
          <div class="highlight-head">
            <strong class="highlight-title">{{ item.title }}</strong>
            <span
              data-testid="highlight-level-badge"
              class="level-badge"
              :class="`level-badge--${item.tone}`"
            >
              {{ item.levelLabel }}
            </span>
          </div>
          <p v-if="item.reason" class="highlight-reason">{{ item.reason }}</p>
          <p v-if="item.action" class="highlight-action">
            <span class="action-prefix">建议：</span>{{ item.action }}
          </p>
          <div v-if="item.actionRoute || item.remindTarget" class="highlight-card-footer">
            <button
              v-if="item.remindTarget"
              type="button"
              data-testid="highlight-remind-btn"
              class="highlight-remind-btn"
              @click="handleRemind(item.remindTarget)"
            >
              {{ item.remindTarget.targetType === 'COACH' ? '提醒教练整改' : '发送提醒' }}
            </button>
            <button
              v-if="item.actionRoute"
              type="button"
              data-testid="highlight-action-route"
              class="highlight-route-btn"
              @click="handleActionRoute(item.actionRoute)"
            >
              {{ item.actionRoute.label || '去练习' }}
            </button>
          </div>
        </article>
      </div>

      <button
        v-if="hasOverflow"
        type="button"
        data-testid="highlights-toggle-more"
        class="toggle-more-btn"
        :aria-expanded="String(expanded)"
        @click="expanded = !expanded"
      >
        {{ expanded ? '收起其余关注项' : `展开其余 ${remainingCount} 项` }}
      </button>
    </div>

    <div v-if="visibleActions.length" data-testid="dashboard-plain-actions" class="dashboard-block">
      <h3 class="block-title">{{ actionsTitle }}</h3>
      <ol class="plain-action-list">
        <li
          v-for="(text, index) in visibleActions"
          :key="`plain-action-${index}`"
          class="plain-action-item"
        >
          <span class="action-index" aria-hidden="true">{{ index + 1 }}</span>
          <span class="action-text">{{ text }}</span>
        </li>
      </ol>
    </div>

    <details
      v-if="hasDelivery"
      data-testid="dashboard-full-report"
      class="full-report-details"
      :open="defaultDeliveryOpen || undefined"
    >
      <summary class="full-report-summary">{{ deliveryTitle }}</summary>
      <div class="full-report-body">
        <AgentDelivery :delivery="trimmedDelivery" :title="deliveryTitle" :hide-title="true" />
      </div>
    </details>
  </section>
</template>

<script setup>
import { computed, ref } from 'vue'

import AgentDelivery from '../AgentDelivery.vue'
import { normalizeActionRoute, normalizeRemindTarget } from './dashboardFallback'

const LEVEL_MAP = {
  HIGH: { label: '重点关注', tone: 'danger' },
  MEDIUM: { label: '建议关注', tone: 'warning' },
  LOW: { label: '常规跟进', tone: 'good' },
}

const props = defineProps({
  highlights: {
    type: Array,
    default: () => [],
  },
  highlightsTitle: {
    type: String,
    default: '重点关注',
  },
  initialVisibleCount: {
    type: Number,
    default: 4,
  },
  plainActions: {
    type: Array,
    default: () => [],
  },
  actionsTitle: {
    type: String,
    default: '接下来建议先做',
  },
  delivery: {
    type: String,
    default: '',
  },
  deliveryTitle: {
    type: String,
    default: '查看完整分析说明',
  },
  defaultDeliveryOpen: {
    type: Boolean,
    default: false,
  },
})

const emit = defineEmits(['navigate', 'remind'])

const expanded = ref(false)

const safeInitialCount = computed(() => {
  const num = Number(props.initialVisibleCount)
  return Number.isFinite(num) && num >= 1 ? Math.floor(num) : 4
})

const normalizedHighlights = computed(() => {
  if (!Array.isArray(props.highlights)) return []
  return props.highlights
    .filter((item) => item && typeof item === 'object' && !Array.isArray(item))
    .map((item, index) => {
      const title = typeof item.title === 'string' ? item.title.trim() : ''
      if (!title) return null
      const rawLevel = String(item.level || 'MEDIUM').trim().toUpperCase()
      const level = Object.prototype.hasOwnProperty.call(LEVEL_MAP, rawLevel) ? rawLevel : 'MEDIUM'
      const customLabel = typeof item.levelLabel === 'string' ? item.levelLabel.trim() : ''
      const reason = typeof item.reason === 'string' ? item.reason.trim() : ''
      const action = typeof item.action === 'string' ? item.action.trim() : ''
      const actionRoute = normalizeActionRoute(item.actionRoute)
      const remindTarget = normalizeRemindTarget(item.remindTarget)
      return {
        key: `${title}-${index}`,
        title,
        level,
        levelLabel: customLabel || LEVEL_MAP[level].label,
        tone: LEVEL_MAP[level].tone,
        reason,
        action,
        actionRoute,
        remindTarget,
      }
    })
    .filter(Boolean)
})

const hasOverflow = computed(() => normalizedHighlights.value.length > safeInitialCount.value)
const remainingCount = computed(() => Math.max(0, normalizedHighlights.value.length - safeInitialCount.value))
const visibleHighlights = computed(() => (
  expanded.value
    ? normalizedHighlights.value
    : normalizedHighlights.value.slice(0, safeInitialCount.value)
))

const visibleActions = computed(() => {
  if (!Array.isArray(props.plainActions)) return []
  const seen = new Set()
  const list = []
  for (const entry of props.plainActions) {
    const text = typeof entry === 'string' ? entry.trim() : ''
    if (!text || seen.has(text)) continue
    seen.add(text)
    list.push(text)
    if (list.length >= 3) break
  }
  return list
})

const trimmedDelivery = computed(() => (typeof props.delivery === 'string' ? props.delivery.trim() : ''))
const hasDelivery = computed(() => trimmedDelivery.value.length > 0)

function handleActionRoute(route) {
  const safe = normalizeActionRoute(route)
  if (!safe) return
  emit('navigate', safe)
}

function handleRemind(target) {
  const safe = normalizeRemindTarget(target)
  if (!safe) return
  emit('remind', safe)
}
</script>

<style scoped>
.highlight-action-section {
  display: grid;
  gap: 14px;
}

.dashboard-block {
  padding: 14px 16px;
  border: 1px solid var(--ws-border, #e4e4e7);
  border-radius: 12px;
  background: var(--ws-surface, #ffffff);
  box-shadow: 0 1px 2px rgba(9, 9, 11, 0.04);
}

.block-title {
  margin: 0 0 12px;
  color: var(--ws-ink, #09090b);
  font-size: 14px;
  font-weight: 600;
}

.highlights-grid {
  display: grid;
  grid-template-columns: repeat(2, minmax(0, 1fr));
  gap: 10px;
}

.highlight-card {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  padding: 12px 14px;
  border: 1px solid var(--ws-border, #e4e4e7);
  border-left-width: 3px;
  border-radius: 8px;
  background: var(--ws-surface-muted, #f4f4f5);
}

.highlight-card--danger {
  border-left-color: #dc2626;
}

.highlight-card--warning {
  border-left-color: #d97706;
}

.highlight-card--good {
  border-left-color: #059669;
}

.highlight-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.highlight-title {
  color: var(--ws-ink, #09090b);
  font-size: 14px;
  font-weight: 600;
  overflow-wrap: anywhere;
}

.level-badge {
  flex-shrink: 0;
  padding: 1px 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  line-height: 1.5;
}

.level-badge--danger {
  background: var(--ws-danger-bg, #fef2f2);
  color: var(--ws-danger-ink, #991b1b);
}

.level-badge--warning {
  background: var(--ws-warning-bg, #fffbeb);
  color: var(--ws-warning-ink, #92400e);
}

.level-badge--good {
  background: var(--ws-good-bg, #ecfdf5);
  color: var(--ws-good-ink, #065f46);
}

.highlight-reason {
  margin: 0;
  color: var(--ws-ink-secondary, #52525b);
  font-size: 13px;
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.highlight-action {
  margin: 0;
  color: var(--ws-ink, #09090b);
  font-size: 12px;
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.action-prefix {
  color: var(--ws-primary, #2563eb);
  font-weight: 600;
}

.highlight-card-footer {
  display: flex;
  flex-wrap: wrap;
  justify-content: flex-end;
  gap: 8px;
  margin-top: auto;
  padding-top: 4px;
}

.highlight-remind-btn {
  padding: 4px 10px;
  border: 1px solid var(--ws-primary, #2563eb);
  border-radius: 7px;
  background: var(--ws-primary, #2563eb);
  color: #ffffff;
  cursor: pointer;
  font: inherit;
  font-size: 12px;
  font-weight: 600;
  line-height: 1.4;
  transition: opacity 0.15s ease;
}

.highlight-remind-btn:hover {
  opacity: 0.9;
}

.highlight-remind-btn:focus-visible {
  outline: 2px solid var(--ws-primary, #2563eb);
  outline-offset: 2px;
}

.highlight-route-btn {
  padding: 4px 10px;
  border: 1px solid var(--ws-border, #e4e4e7);
  border-radius: 7px;
  background: var(--ws-surface, #ffffff);
  color: var(--ws-primary, #2563eb);
  cursor: pointer;
  font: inherit;
  font-size: 12px;
  font-weight: 600;
  line-height: 1.4;
  transition: border-color 0.15s ease, background-color 0.15s ease;
}

.highlight-route-btn:hover {
  border-color: var(--ws-primary, #2563eb);
  background: var(--ws-primary-soft, #eff6ff);
}

.highlight-route-btn:focus-visible {
  outline: 2px solid var(--ws-primary, #2563eb);
  outline-offset: 2px;
}

.toggle-more-btn {
  margin-top: 10px;
  padding: 6px 12px;
  border: 1px solid var(--ws-border, #e4e4e7);
  border-radius: 8px;
  background: var(--ws-surface, #ffffff);
  color: var(--ws-primary, #2563eb);
  cursor: pointer;
  font: inherit;
  font-size: 12px;
  font-weight: 500;
  transition: border-color 0.15s ease, background-color 0.15s ease;
}

.toggle-more-btn:hover {
  border-color: var(--ws-primary, #2563eb);
  background: var(--ws-primary-soft, #eff6ff);
}

.toggle-more-btn:focus-visible {
  outline: 2px solid var(--ws-primary, #2563eb);
  outline-offset: 2px;
}

.plain-action-list {
  display: grid;
  gap: 8px;
  margin: 0;
  padding: 0;
  list-style: none;
}

.plain-action-item {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  padding: 9px 12px;
  border: 1px solid var(--ws-border, #e4e4e7);
  border-radius: 8px;
  background: var(--ws-surface-muted, #f4f4f5);
}

.action-index {
  flex-shrink: 0;
  width: 22px;
  height: 22px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  background: var(--ws-primary, #2563eb);
  color: #ffffff;
  font-size: 12px;
  font-weight: 600;
}

.action-text {
  color: var(--ws-ink, #09090b);
  font-size: 13px;
  line-height: 1.6;
  overflow-wrap: anywhere;
}

.full-report-details {
  border: 1px solid var(--ws-border, #e4e4e7);
  border-radius: 12px;
  background: var(--ws-surface, #ffffff);
  box-shadow: 0 1px 2px rgba(9, 9, 11, 0.04);
}

.full-report-summary {
  padding: 12px 16px;
  color: var(--ws-primary, #2563eb);
  cursor: pointer;
  font-size: 13px;
  font-weight: 600;
  list-style-position: inside;
}

.full-report-summary:focus-visible {
  outline: 2px solid var(--ws-primary, #2563eb);
  outline-offset: -2px;
  border-radius: 12px;
}

.full-report-body {
  padding: 14px 16px 16px;
  border-top: 1px solid var(--ws-border, #e4e4e7);
}

@media (max-width: 768px) {
  .dashboard-block {
    padding: 12px 14px;
  }

  .highlights-grid {
    grid-template-columns: minmax(0, 1fr);
  }

  .full-report-summary {
    padding: 10px 14px;
  }

  .full-report-body {
    padding: 12px 14px 14px;
  }
}
</style>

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
      return {
        key: `${title}-${index}`,
        title,
        level,
        levelLabel: customLabel || LEVEL_MAP[level].label,
        tone: LEVEL_MAP[level].tone,
        reason,
        action,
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
</script>

<style scoped>
.highlight-action-section {
  display: grid;
  gap: 14px;
}

.dashboard-block {
  padding: 14px 16px;
  border: 1px solid var(--el-border-color, #dcdfe6);
  border-radius: 10px;
  background: var(--el-bg-color, #ffffff);
}

.block-title {
  margin: 0 0 12px;
  color: var(--el-text-color-primary, #172033);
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
  border: 1px solid var(--el-border-color-lighter, #e5e7eb);
  border-left-width: 3px;
  border-radius: 8px;
  background: var(--el-fill-color-blank, #fafcff);
}

.highlight-card--danger {
  border-left-color: var(--el-color-danger, #dc2626);
}

.highlight-card--warning {
  border-left-color: var(--el-color-warning, #d97706);
}

.highlight-card--good {
  border-left-color: var(--el-color-success, #16a34a);
}

.highlight-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.highlight-title {
  color: var(--el-text-color-primary, #172033);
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
  background: #fee2e2;
  color: #991b1b;
}

.level-badge--warning {
  background: #fef3c7;
  color: #92400e;
}

.level-badge--good {
  background: #dcfce7;
  color: #166534;
}

.highlight-reason {
  margin: 0;
  color: var(--el-text-color-regular, #475569);
  font-size: 13px;
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.highlight-action {
  margin: 0;
  color: var(--el-text-color-primary, #1e293b);
  font-size: 12px;
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.action-prefix {
  color: var(--el-color-primary, #2563eb);
  font-weight: 600;
}

.toggle-more-btn {
  margin-top: 10px;
  padding: 6px 12px;
  border: 1px solid var(--el-border-color, #dcdfe6);
  border-radius: 6px;
  background: var(--el-bg-color, #ffffff);
  color: var(--el-color-primary, #2563eb);
  cursor: pointer;
  font: inherit;
  font-size: 12px;
  font-weight: 500;
}

.toggle-more-btn:hover {
  border-color: var(--el-color-primary, #2563eb);
  background: rgba(37, 99, 235, 0.04);
}

.toggle-more-btn:focus-visible {
  outline: 2px solid var(--el-color-primary, #2563eb);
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
  padding: 8px 10px;
  border-radius: 8px;
  background: var(--el-fill-color-light, #f8fafc);
}

.action-index {
  flex-shrink: 0;
  width: 22px;
  height: 22px;
  display: grid;
  place-items: center;
  border-radius: 50%;
  background: var(--el-color-primary, #2563eb);
  color: #ffffff;
  font-size: 12px;
  font-weight: 600;
}

.action-text {
  color: var(--el-text-color-primary, #172033);
  font-size: 13px;
  line-height: 1.6;
  overflow-wrap: anywhere;
}

.full-report-details {
  border: 1px solid var(--el-border-color, #dcdfe6);
  border-radius: 10px;
  background: var(--el-bg-color, #ffffff);
}

.full-report-summary {
  padding: 12px 16px;
  color: var(--el-color-primary, #2563eb);
  cursor: pointer;
  font-size: 13px;
  font-weight: 600;
  list-style-position: inside;
}

.full-report-summary:focus-visible {
  outline: 2px solid var(--el-color-primary, #2563eb);
  outline-offset: -2px;
  border-radius: 10px;
}

.full-report-body {
  padding: 14px 16px 16px;
  border-top: 1px solid var(--el-border-color-lighter, #eef2f6);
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

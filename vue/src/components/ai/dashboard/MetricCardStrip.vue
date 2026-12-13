<template>
  <section
    v-if="normalizedCards.length"
    data-testid="dashboard-metric-strip"
    class="metric-strip"
    :style="{ '--metric-cols': desktopColumns }"
    aria-label="核心业务指标"
  >
    <article
      v-for="card in normalizedCards"
      :key="card.key"
      data-testid="dashboard-metric-card"
      class="metric-card"
      :class="`metric-card--${card.tone}`"
      :data-tone="card.tone"
    >
      <div class="metric-card-head">
        <span class="metric-label">{{ card.label }}</span>
        <span
          v-if="card.toneLabel"
          data-testid="metric-card-tone-label"
          class="metric-tone-pill"
          :class="`metric-tone-pill--${card.tone}`"
        >
          {{ card.toneLabel }}
        </span>
      </div>

      <div class="metric-value-row">
        <strong data-testid="metric-card-value" class="metric-value">{{ card.displayValue }}</strong>
        <span v-if="card.unit" class="metric-unit">{{ card.unit }}</span>
      </div>

      <p v-if="card.hint" data-testid="metric-card-hint" class="metric-hint">
        {{ card.hint }}
      </p>
    </article>
  </section>
</template>

<script setup>
import { computed } from 'vue'

const VALID_TONES = new Set(['good', 'info', 'warning', 'danger', 'neutral'])

const TONE_STATUS_LABELS = {
  good: '良好',
  warning: '需关注',
  danger: '需尽快处理',
  info: '',
  neutral: '',
}

const props = defineProps({
  cards: {
    type: Array,
    default: () => [],
  },
})

const normalizedCards = computed(() => {
  if (!Array.isArray(props.cards)) return []
  return props.cards
    .filter((item) => item && typeof item === 'object' && !Array.isArray(item))
    .map((item, index) => {
      const label = typeof item.label === 'string' ? item.label.trim() : ''
      if (!label) return null
      const rawTone = String(item.tone || 'neutral').trim().toLowerCase()
      const tone = VALID_TONES.has(rawTone) ? rawTone : 'neutral'
      const rawValue = item.value
      const displayValue = rawValue === null || rawValue === undefined || String(rawValue).trim() === ''
        ? '—'
        : String(rawValue).trim()
      const unit = typeof item.unit === 'string' ? item.unit.trim() : ''
      const hint = typeof item.hint === 'string' ? item.hint.trim() : ''
      return {
        key: item.key ? String(item.key) : `metric-${index}`,
        label,
        displayValue,
        unit,
        tone,
        toneLabel: TONE_STATUS_LABELS[tone],
        hint,
      }
    })
    .filter(Boolean)
})

const desktopColumns = computed(() => {
  const count = normalizedCards.value.length
  if (count <= 2) return 2
  if (count === 3) return 3
  return 4
})
</script>

<style scoped>
.metric-strip {
  display: grid;
  grid-template-columns: repeat(var(--metric-cols, 4), minmax(0, 1fr));
  gap: 12px;
}

.metric-card {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  padding: 14px 16px;
  border: 1px solid var(--el-border-color, #dcdfe6);
  border-top-width: 3px;
  border-radius: 10px;
  background: var(--el-bg-color, #ffffff);
}

.metric-card--good {
  border-top-color: var(--el-color-success, #16a34a);
}

.metric-card--info {
  border-top-color: var(--el-color-primary, #2563eb);
}

.metric-card--warning {
  border-top-color: var(--el-color-warning, #d97706);
}

.metric-card--danger {
  border-top-color: var(--el-color-danger, #dc2626);
}

.metric-card--neutral {
  border-top-color: var(--el-color-info, #94a3b8);
}

.metric-card-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.metric-label {
  color: var(--el-text-color-regular, #475569);
  font-size: 13px;
  font-weight: 500;
}

.metric-tone-pill {
  flex-shrink: 0;
  padding: 1px 7px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  line-height: 1.5;
}

.metric-tone-pill--good {
  background: #dcfce7;
  color: #166534;
}

.metric-tone-pill--warning {
  background: #fef3c7;
  color: #92400e;
}

.metric-tone-pill--danger {
  background: #fee2e2;
  color: #991b1b;
}

.metric-value-row {
  display: flex;
  align-items: baseline;
  gap: 4px;
}

.metric-value {
  color: var(--el-text-color-primary, #172033);
  font-size: 24px;
  font-weight: 700;
  line-height: 1.2;
}

.metric-unit {
  color: var(--el-text-color-secondary, #64748b);
  font-size: 13px;
  font-weight: 500;
}

.metric-hint {
  margin: 0;
  color: var(--el-text-color-secondary, #64748b);
  font-size: 12px;
  line-height: 1.45;
  overflow-wrap: anywhere;
}

@media (max-width: 768px) {
  .metric-strip {
    grid-template-columns: repeat(2, minmax(0, 1fr));
    gap: 10px;
  }

  .metric-card {
    padding: 12px;
  }

  .metric-value {
    font-size: 20px;
  }
}

@media (max-width: 460px) {
  .metric-strip {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>

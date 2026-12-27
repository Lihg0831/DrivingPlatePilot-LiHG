<template>
  <section
    v-if="normalizedCards.length"
    data-testid="dashboard-metric-strip"
    class="metric-strip"
    :class="{ 'metric-strip--five': normalizedCards.length === 5 }"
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
  if (count === 5) return 5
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
  border: 1px solid var(--ws-border, #e4e4e7);
  border-top-width: 3px;
  border-radius: 12px;
  background: var(--ws-surface, #ffffff);
  box-shadow: 0 1px 2px rgba(9, 9, 11, 0.04);
}

.metric-card--good {
  border-top-color: #059669;
}

.metric-card--info {
  border-top-color: var(--ws-primary, #2563eb);
}

.metric-card--warning {
  border-top-color: #d97706;
}

.metric-card--danger {
  border-top-color: #dc2626;
}

.metric-card--neutral {
  border-top-color: var(--ws-ink-muted, #71717a);
}

.metric-card-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 4px 8px;
}

.metric-label {
  color: var(--ws-ink-secondary, #52525b);
  font-size: 12.5px;
  font-weight: 500;
  line-height: 1.35;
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
  background: var(--ws-good-bg, #ecfdf5);
  color: var(--ws-good-ink, #065f46);
}

.metric-tone-pill--warning {
  background: var(--ws-warning-bg, #fffbeb);
  color: var(--ws-warning-ink, #92400e);
}

.metric-tone-pill--danger {
  background: var(--ws-danger-bg, #fef2f2);
  color: var(--ws-danger-ink, #991b1b);
}

.metric-value-row {
  display: flex;
  align-items: baseline;
  gap: 4px;
}

.metric-value {
  color: var(--ws-ink, #09090b);
  font-size: 24px;
  font-weight: 700;
  line-height: 1.2;
  font-variant-numeric: tabular-nums;
}

.metric-unit {
  color: var(--ws-ink-secondary, #52525b);
  font-size: 13px;
  font-weight: 500;
}

.metric-hint {
  margin: 0;
  color: var(--ws-ink-muted, #71717a);
  font-size: 12px;
  line-height: 1.45;
  overflow-wrap: anywhere;
}

@media (max-width: 1480px) {
  .metric-strip--five {
    grid-template-columns: repeat(3, minmax(0, 1fr));
  }
}

@media (max-width: 768px) {
  .metric-strip,
  .metric-strip--five {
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
  .metric-strip,
  .metric-strip--five {
    grid-template-columns: minmax(0, 1fr);
  }
}
</style>

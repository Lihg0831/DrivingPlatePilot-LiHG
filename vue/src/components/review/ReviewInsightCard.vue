<template>
  <section
    :class="['ric-card', `ric-card--${mode}`, { 'is-embedded': embedded }]"
    data-testid="review-insight-card"
  >
    <!-- COMPACT MODE: pure span badges, zero buttons -->
    <template v-if="mode === 'compact'">
      <div v-if="compactTags.length" class="ric-compact-row">
        <span
          v-for="tag in compactTags"
          :key="tag.label"
          data-testid="review-insight-compact-tag"
          class="ric-tag ric-tag--pro ric-tag--compact"
        >{{ tag.label }}</span>
      </div>
    </template>

    <!-- FULL MODE -->
    <template v-else>
      <header class="ric-header">
        <div class="ric-title-group">
          <h4 class="ric-title">{{ title }}</h4>
          <span v-if="isReady" class="ric-source-pill">
            {{ insight.aiGenerated ? 'AI 语义提炼' : '词典统计汇总' }}
          </span>
          <span v-if="isReady" class="ric-meta-pill">
            {{ insight.reviewCount }} 条评价 · 均分 {{ formatDecimal(insight.avgStars) }}★
          </span>
        </div>

        <button
          v-if="refreshable"
          type="button"
          data-testid="review-insight-refresh-btn"
          class="ric-refresh-btn"
          :disabled="refreshing || cooldownSeconds > 0"
          @click="emit('refresh')"
        >
          {{ refreshButtonText }}
        </button>
      </header>

      <div v-if="loading" data-testid="review-insight-loading" class="ric-skeleton" aria-busy="true">
        <div class="ric-sk-line ric-sk-line--lg" />
        <div class="ric-sk-line ric-sk-line--md" />
        <div class="ric-sk-line ric-sk-line--sm" />
      </div>

      <div v-else-if="error" data-testid="review-insight-error" class="ric-error" role="alert">
        {{ error }}
      </div>

      <div v-else-if="!isReady" data-testid="review-insight-empty" class="ric-empty">
        暂无足够学员评价，待积累更多真实反馈后自动生成 AI 口碑洞察
      </div>

      <div v-else class="ric-body">
        <p v-if="insight.summaryText" data-testid="review-insight-summary" class="ric-summary">
          {{ insight.summaryText }}
        </p>

        <div data-testid="review-insight-dimensions" class="ric-dimensions">
          <div
            v-for="dim in normalizedDimensions"
            :key="dim.key"
            :data-testid="`review-insight-dim-${dim.key}`"
            class="ric-dim-row"
          >
            <span class="ric-dim-label">{{ dim.label }}</span>
            <svg
              class="ric-bar-svg"
              viewBox="0 0 160 10"
              preserveAspectRatio="none"
              aria-hidden="true"
            >
              <rect x="0" y="1" width="160" height="8" rx="4" class="ric-bar-track" />
              <rect
                v-if="dim.hasScore"
                x="0"
                y="1"
                :width="dim.barWidth"
                height="8"
                rx="4"
                :class="['ric-bar-fill', dim.toneClass]"
              />
            </svg>
            <span class="ric-dim-value">
              <template v-if="dim.hasScore">
                <strong>{{ dim.scoreText }}</strong>
                <small v-if="dim.mentionCount > 0">({{ dim.mentionCount }})</small>
              </template>
              <span v-else class="ric-unmentioned">暂无提及</span>
            </span>
          </div>
        </div>

        <div v-if="prosTags.length || consTags.length" class="ric-tags-grid">
          <div v-if="prosTags.length" data-testid="review-insight-pros" class="ric-tag-group">
            <span class="ric-tag-heading">高频夸赞</span>
            <div class="ric-tag-list">
              <span
                v-for="tag in prosTags"
                :key="`pro-${tag.label}`"
                class="ric-tag ric-tag--pro"
              >
                {{ tag.label }}<template v-if="tag.count !== null"> · {{ tag.count }}</template>
              </span>
            </div>
          </div>

          <div v-if="consTags.length" data-testid="review-insight-cons" class="ric-tag-group">
            <span class="ric-tag-heading">待改善槽点</span>
            <div class="ric-tag-list">
              <span
                v-for="tag in consTags"
                :key="`con-${tag.label}`"
                class="ric-tag ric-tag--con"
              >
                {{ tag.label }}<template v-if="tag.count !== null"> · {{ tag.count }}</template>
              </span>
            </div>
          </div>
        </div>

        <footer v-if="insight.generatedAt" class="ric-footer">
          最近提炼时间：{{ insight.generatedAt }}
        </footer>
      </div>
    </template>
  </section>
</template>

<script setup>
import { computed } from 'vue'

const DEFAULT_DIMENSIONS = [
  { key: 'PATIENCE', label: '教学耐心' },
  { key: 'BOOKING', label: '约车响应' },
  { key: 'FACILITY', label: '场地车况' },
  { key: 'PRICING', label: '收费透明' },
  { key: 'EFFICIENCY', label: '拿证效率' },
]

const props = defineProps({
  insight: {
    type: Object,
    default: null,
  },
  loading: {
    type: Boolean,
    default: false,
  },
  error: {
    type: String,
    default: '',
  },
  mode: {
    type: String,
    default: 'full',
    validator: (value) => value === 'full' || value === 'compact',
  },
  title: {
    type: String,
    default: 'AI 口碑多维洞察',
  },
  refreshable: {
    type: Boolean,
    default: false,
  },
  refreshing: {
    type: Boolean,
    default: false,
  },
  cooldownSeconds: {
    type: Number,
    default: 0,
  },
  embedded: {
    type: Boolean,
    default: false,
  },
})

const emit = defineEmits(['refresh'])

const isReady = computed(() => (
  Boolean(props.insight)
  && props.insight.status === 'READY'
  && Number(props.insight.reviewCount || 0) > 0
))

const refreshButtonText = computed(() => {
  if (props.refreshing) return '提炼中...'
  if (props.cooldownSeconds > 0) return `冷却中 (${Math.ceil(props.cooldownSeconds)}s)`
  return '重新提炼口碑'
})

function formatDecimal(val) {
  const num = Number(val)
  if (!Number.isFinite(num) || num <= 0) return '0.00'
  return num.toFixed(2)
}

function normalizeTagList(list, limit = 6) {
  if (!Array.isArray(list)) return []
  return list
    .map((item) => {
      if (typeof item === 'string' && item.trim()) {
        return { label: item.trim(), count: null }
      }
      if (item && typeof item === 'object' && typeof item.label === 'string' && item.label.trim()) {
        const rawCount = item.count
        const count = rawCount !== null && rawCount !== undefined && Number.isFinite(Number(rawCount))
          ? Math.max(0, Math.trunc(Number(rawCount)))
          : null
        return { label: item.label.trim(), count }
      }
      return null
    })
    .filter(Boolean)
    .slice(0, limit)
}

const prosTags = computed(() => normalizeTagList(props.insight?.pros, 6))
const consTags = computed(() => normalizeTagList(props.insight?.cons, 6))
const compactTags = computed(() => (isReady.value ? prosTags.value.slice(0, 2) : []))

const normalizedDimensions = computed(() => {
  const incoming = Array.isArray(props.insight?.dimensions) ? props.insight.dimensions : []
  const byKey = new Map()
  incoming.forEach((item) => {
    if (item && typeof item === 'object' && item.key) {
      byKey.set(String(item.key), item)
    }
  })

  return DEFAULT_DIMENSIONS.map((def) => {
    const raw = byKey.get(def.key)
    const rawScore = raw?.score
    const numScore = rawScore !== null && rawScore !== undefined ? Number(rawScore) : NaN
    const hasScore = Number.isFinite(numScore) && numScore > 0
    const clamped = hasScore ? Math.max(0, Math.min(5, numScore)) : 0
    const barWidth = hasScore ? Math.max(8, Math.round((clamped / 5) * 160)) : 0
    const mentionCount = Math.max(0, Math.trunc(Number(raw?.mentionCount || 0)))
    let toneClass = 'ric-bar-fill--good'
    if (clamped < 3.5) toneClass = 'ric-bar-fill--warn'
    else if (clamped < 4.3) toneClass = 'ric-bar-fill--mid'
    return {
      key: def.key,
      label: raw?.label || def.label,
      hasScore,
      scoreText: hasScore ? `${clamped.toFixed(1)} 分` : '',
      barWidth,
      mentionCount,
      toneClass,
    }
  })
})
</script>

<style scoped>
.ric-card {
  --ric-source-text: var(--hp-primary, #2563eb);
  --ric-pro-text: #047857;
  --ric-con-text: #b45309;
  display: grid;
  gap: 12px;
  padding: 14px 16px;
  border: 1px solid var(--border, var(--hp-border, #e2e8f0));
  border-radius: 12px;
  background: var(--card, var(--hp-surface, #ffffff));
  color: var(--foreground, var(--hp-ink, #0f172a));
}

.ric-card.is-embedded {
  padding: 0;
  border: 0;
  border-radius: 0;
  background: transparent;
}

.ric-card--compact {
  padding: 0;
  border: 0;
  border-radius: 0;
  background: transparent;
}

.ric-compact-row {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}

.ric-header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px 12px;
}

.ric-title-group {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  min-width: 0;
}

.ric-title {
  margin: 0;
  font-size: 14px;
  font-weight: 700;
  color: var(--foreground, var(--hp-ink, #0f172a));
}

.ric-source-pill,
.ric-meta-pill {
  padding: 2px 8px;
  border-radius: 999px;
  font-size: 11px;
  font-weight: 600;
  font-variant-numeric: tabular-nums;
}

.ric-source-pill {
  border: 1px solid color-mix(in srgb, var(--hp-primary, #2563eb) 28%, transparent);
  background: color-mix(in srgb, var(--hp-primary, #2563eb) 10%, transparent);
  color: var(--ric-source-text);
}

.ric-meta-pill {
  border: 1px solid var(--border, var(--hp-border, #e2e8f0));
  background: var(--muted, var(--hp-surface-soft, #f8fafc));
  color: var(--muted-foreground, var(--hp-ink-muted, #64748b));
}

.ric-refresh-btn {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-height: 30px;
  padding: 0 11px;
  border: 1px solid var(--border, var(--hp-border-strong, #cbd5e1));
  border-radius: 8px;
  background: var(--card, var(--hp-surface, #ffffff));
  color: var(--foreground, var(--hp-ink-secondary, #334155));
  cursor: pointer;
  font: inherit;
  font-size: 12px;
  font-weight: 600;
  transition: border-color 150ms ease, background-color 150ms ease, color 150ms ease;
}

.ric-refresh-btn:hover:not(:disabled) {
  border-color: var(--hp-primary, #2563eb);
  color: var(--hp-primary, #2563eb);
}

.ric-refresh-btn:disabled {
  opacity: 0.6;
  cursor: not-allowed;
}

.ric-skeleton {
  display: grid;
  gap: 8px;
}

.ric-sk-line {
  height: 12px;
  border-radius: 6px;
  background: var(--muted, #e2e8f0);
}

.ric-sk-line--lg { width: 92%; }
.ric-sk-line--md { width: 76%; }
.ric-sk-line--sm { width: 54%; }

.ric-error {
  padding: 10px 12px;
  border-radius: 8px;
  background: color-mix(in srgb, #dc2626 8%, transparent);
  color: #dc2626;
  font-size: 12.5px;
}

.ric-empty {
  padding: 14px 12px;
  border: 1px dashed var(--border, var(--hp-border, #cbd5e1));
  border-radius: 10px;
  text-align: center;
  color: var(--muted-foreground, var(--hp-ink-muted, #64748b));
  font-size: 12.5px;
}

.ric-body {
  display: grid;
  gap: 12px;
}

.ric-summary {
  margin: 0;
  padding: 10px 12px;
  border-radius: 8px;
  background: var(--muted, var(--hp-surface-soft, #f8fafc));
  color: var(--foreground, var(--hp-ink-secondary, #334155));
  font-size: 13px;
  line-height: 1.6;
}

.ric-dimensions {
  display: grid;
  gap: 8px;
}

.ric-dim-row {
  display: grid;
  grid-template-columns: 68px minmax(0, 1fr) 86px;
  align-items: center;
  gap: 10px;
}

.ric-dim-label {
  font-size: 12px;
  font-weight: 600;
  color: var(--foreground, var(--hp-ink-secondary, #334155));
}

.ric-bar-svg {
  display: block;
  width: 100%;
  height: 10px;
}

.ric-bar-track {
  fill: var(--muted, #e2e8f0);
}

.ric-bar-fill--good {
  fill: #10b981;
}

.ric-bar-fill--mid {
  fill: #2563eb;
}

.ric-bar-fill--warn {
  fill: #f59e0b;
}

.ric-dim-value {
  text-align: right;
  font-size: 12px;
  font-variant-numeric: tabular-nums;
  color: var(--foreground, var(--hp-ink, #0f172a));
}

.ric-dim-value small {
  margin-left: 3px;
  color: var(--muted-foreground, var(--hp-ink-muted, #64748b));
  font-size: 11px;
}

.ric-unmentioned {
  color: var(--muted-foreground, var(--hp-ink-muted, #94a3b8));
  font-size: 11.5px;
}

.ric-tags-grid {
  display: grid;
  gap: 8px;
}

.ric-tag-group {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.ric-tag-heading {
  font-size: 11.5px;
  font-weight: 600;
  color: var(--muted-foreground, var(--hp-ink-muted, #64748b));
}

.ric-tag-list {
  display: flex;
  flex-wrap: wrap;
  gap: 5px;
}

.ric-tag {
  display: inline-flex;
  align-items: center;
  padding: 2px 9px;
  border-radius: 999px;
  font-size: 11.5px;
  font-weight: 600;
}

.ric-tag--compact {
  padding: 1px 7px;
  font-size: 11px;
}

.ric-tag--pro {
  border: 1px solid color-mix(in srgb, #10b981 32%, transparent);
  background: color-mix(in srgb, #10b981 12%, transparent);
  color: var(--ric-pro-text);
}

.ric-tag--con {
  border: 1px solid color-mix(in srgb, #f59e0b 38%, transparent);
  background: color-mix(in srgb, #f59e0b 14%, transparent);
  color: var(--ric-con-text);
}

.ric-footer {
  font-size: 11px;
  color: var(--muted-foreground, var(--hp-ink-muted, #94a3b8));
}
</style>

<style>
.dark .ric-card {
  --ric-source-text: #93c5fd;
  --ric-pro-text: #6ee7b7;
  --ric-con-text: #fcd34d;
}
</style>

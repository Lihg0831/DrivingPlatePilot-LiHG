<template>
  <section
    data-testid="dashboard-status-banner"
    class="status-banner"
    :class="`status-banner--${levelModifier}`"
    :data-level="normalizedLevel"
    :aria-label="bannerAriaLabel"
  >
    <div class="status-banner-main">
      <div class="status-banner-indicator" aria-hidden="true">
        <svg v-if="normalizedLevel === 'GOOD'" viewBox="0 0 24 24" class="status-icon">
          <circle cx="12" cy="12" r="10" class="icon-ring" />
          <path d="M8 12.5l2.6 2.6L16.5 9" class="icon-stroke" />
        </svg>
        <svg v-else-if="normalizedLevel === 'WARNING'" viewBox="0 0 24 24" class="status-icon">
          <path d="M12 3.5L21 19.5H3L12 3.5z" class="icon-ring" />
          <path d="M12 9.5v4.5M12 16.8h.01" class="icon-stroke" />
        </svg>
        <svg v-else-if="normalizedLevel === 'ATTENTION'" viewBox="0 0 24 24" class="status-icon">
          <circle cx="12" cy="12" r="10" class="icon-ring" />
          <path d="M12 7.5v5l3 2" class="icon-stroke" />
        </svg>
        <svg v-else viewBox="0 0 24 24" class="status-icon">
          <circle cx="12" cy="12" r="10" class="icon-ring" />
          <path d="M8.5 12h7" class="icon-stroke" />
        </svg>
      </div>

      <div class="status-banner-content">
        <div class="status-banner-top">
          <span
            data-testid="status-banner-label"
            class="status-badge-pill"
            :class="`status-badge-pill--${levelModifier}`"
          >
            {{ statusLabel }}
          </span>
          <p v-if="subtitleText" data-testid="status-banner-subtitle" class="status-banner-subtitle">
            {{ subtitleText }}
          </p>
        </div>
        <h3 data-testid="status-banner-headline" class="status-banner-headline">
          {{ headlineText }}
        </h3>
      </div>
    </div>

    <p
      v-if="degraded"
      data-testid="status-banner-degraded"
      class="status-banner-degraded"
      role="status"
    >
      智能解读暂忙，当前为您展示基于实时业务数据整理的基础概览与参考建议
    </p>
  </section>
</template>

<script setup>
import { computed } from 'vue'

const LEVEL_FALLBACK_LABELS = {
  GOOD: '良好',
  ATTENTION: '需关注',
  WARNING: '需尽快处理',
  NO_DATA: '暂无数据',
}

const props = defineProps({
  badge: {
    type: Object,
    default: () => ({}),
  },
  subtitle: {
    type: String,
    default: '',
  },
  degraded: {
    type: Boolean,
    default: false,
  },
})

const safeBadge = computed(() => (
  props.badge && typeof props.badge === 'object' && !Array.isArray(props.badge) ? props.badge : {}
))

const normalizedLevel = computed(() => {
  const raw = String(safeBadge.value.level || '').trim().toUpperCase()
  return Object.prototype.hasOwnProperty.call(LEVEL_FALLBACK_LABELS, raw) ? raw : 'NO_DATA'
})

const levelModifier = computed(() => normalizedLevel.value.toLowerCase().replace('_', '-'))

const statusLabel = computed(() => {
  const custom = typeof safeBadge.value.label === 'string' ? safeBadge.value.label.trim() : ''
  return custom || LEVEL_FALLBACK_LABELS[normalizedLevel.value]
})

const headlineText = computed(() => {
  const headline = typeof safeBadge.value.headline === 'string' ? safeBadge.value.headline.trim() : ''
  return headline || '暂无核心结论，建议完成近期记录后再查看'
})

const subtitleText = computed(() => (typeof props.subtitle === 'string' ? props.subtitle.trim() : ''))

const bannerAriaLabel = computed(() => (
  `当前状态：${statusLabel.value}。${headlineText.value}`
))
</script>

<style scoped>
.status-banner {
  padding: 16px 18px;
  border: 1px solid var(--el-border-color, #dcdfe6);
  border-left-width: 4px;
  border-radius: 10px;
  background: var(--el-bg-color, #ffffff);
}

.status-banner--good {
  border-left-color: var(--el-color-success, #16a34a);
  background: linear-gradient(90deg, rgba(22, 163, 74, 0.06) 0%, var(--el-bg-color, #ffffff) 48%);
}

.status-banner--attention {
  border-left-color: var(--el-color-warning, #d97706);
  background: linear-gradient(90deg, rgba(217, 119, 6, 0.07) 0%, var(--el-bg-color, #ffffff) 48%);
}

.status-banner--warning {
  border-left-color: var(--el-color-danger, #dc2626);
  background: linear-gradient(90deg, rgba(220, 38, 38, 0.06) 0%, var(--el-bg-color, #ffffff) 48%);
}

.status-banner--no-data {
  border-left-color: var(--el-color-info, #64748b);
  background: var(--el-fill-color-light, #f8fafc);
}

.status-banner-main {
  display: flex;
  align-items: flex-start;
  gap: 14px;
}

.status-banner-indicator {
  flex-shrink: 0;
  width: 36px;
  height: 36px;
  display: grid;
  place-items: center;
  border-radius: 50%;
}

.status-banner--good .status-banner-indicator {
  background: rgba(22, 163, 74, 0.12);
  color: var(--el-color-success, #15803d);
}

.status-banner--attention .status-banner-indicator {
  background: rgba(217, 119, 6, 0.14);
  color: var(--el-color-warning, #b45309);
}

.status-banner--warning .status-banner-indicator {
  background: rgba(220, 38, 38, 0.12);
  color: var(--el-color-danger, #b91c1c);
}

.status-banner--no-data .status-banner-indicator {
  background: rgba(100, 116, 139, 0.12);
  color: var(--el-color-info, #475569);
}

.status-icon {
  width: 22px;
  height: 22px;
  fill: none;
  stroke: currentColor;
  stroke-width: 1.9;
  stroke-linecap: round;
  stroke-linejoin: round;
}

.status-banner-content {
  min-width: 0;
  flex: 1;
}

.status-banner-top {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px 12px;
  margin-bottom: 6px;
}

.status-badge-pill {
  display: inline-flex;
  align-items: center;
  padding: 2px 10px;
  border-radius: 999px;
  font-size: 12px;
  font-weight: 600;
  line-height: 1.5;
}

.status-badge-pill--good {
  background: #dcfce7;
  color: #166534;
}

.status-badge-pill--attention {
  background: #fef3c7;
  color: #92400e;
}

.status-badge-pill--warning {
  background: #fee2e2;
  color: #991b1b;
}

.status-badge-pill--no-data {
  background: #e2e8f0;
  color: #334155;
}

.status-banner-subtitle {
  margin: 0;
  color: var(--el-text-color-secondary, #64748b);
  font-size: 12px;
}

.status-banner-headline {
  margin: 0;
  color: var(--el-text-color-primary, #172033);
  font-size: 16px;
  font-weight: 600;
  line-height: 1.5;
  overflow-wrap: anywhere;
}

.status-banner-degraded {
  margin: 12px 0 0;
  padding: 8px 12px;
  border-radius: 6px;
  background: rgba(217, 119, 6, 0.1);
  color: #92400e;
  font-size: 12px;
  line-height: 1.5;
}

@media (max-width: 768px) {
  .status-banner {
    padding: 14px;
  }

  .status-banner-main {
    gap: 10px;
  }

  .status-banner-indicator {
    width: 30px;
    height: 30px;
  }

  .status-banner-headline {
    font-size: 15px;
  }
}
</style>

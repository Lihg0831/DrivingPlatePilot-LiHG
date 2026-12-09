<template>
  <section data-testid="token-breakdown-bar" class="diag-card token-card" aria-label="Token 与调用构成">
    <header class="diag-card-head">
      <div>
        <h4>Token 与调用构成</h4>
        <p>输入 / 输出 / 缓存命中分布及账本来源口径</p>
      </div>
      <el-tag data-testid="token-usage-source" size="small" effect="plain" :type="usageTagType">
        {{ usageSourceLabel }}
      </el-tag>
    </header>

    <div class="token-bar-wrap" aria-hidden="true">
      <svg class="token-bar-svg" viewBox="0 0 1000 18" preserveAspectRatio="none">
        <rect x="0" y="0" width="1000" height="18" rx="9" class="token-track-empty" />
        <template v-if="hasPositiveSum">
          <rect v-if="segments.inputWidth > 0" :x="0" y="0" :width="segments.inputWidth" height="18" class="seg-input" />
          <rect v-if="segments.outputWidth > 0" :x="segments.inputWidth" y="0" :width="segments.outputWidth" height="18" class="seg-output" />
          <rect v-if="segments.cachedWidth > 0" :x="segments.inputWidth + segments.outputWidth" y="0" :width="segments.cachedWidth" height="18" class="seg-cached" />
        </template>
      </svg>
    </div>

    <dl class="token-metrics-grid">
      <div class="token-metric-item">
        <dt><span class="swatch swatch--input" />输入 Token</dt>
        <dd data-testid="token-input-value">{{ formatCount(inputTokens) }}</dd>
      </div>
      <div class="token-metric-item">
        <dt><span class="swatch swatch--output" />输出 Token</dt>
        <dd data-testid="token-output-value">{{ formatCount(outputTokens) }}</dd>
      </div>
      <div class="token-metric-item">
        <dt><span class="swatch swatch--cached" />缓存命中 Token</dt>
        <dd data-testid="token-cached-value">{{ formatCount(cachedTokens) }}</dd>
      </div>
      <div class="token-metric-item">
        <dt>模型调用次数</dt>
        <dd data-testid="token-llm-calls">{{ formatCount(llmCalls) }}</dd>
      </div>
      <div class="token-metric-item">
        <dt>工具调用次数</dt>
        <dd data-testid="token-tool-calls">{{ formatCount(toolCalls) }}</dd>
      </div>
    </dl>
  </section>
</template>

<script setup>
import { computed } from 'vue'

import { formatUsageSource } from '@/utils/labelMaps'
import { finiteNumberOrNull } from './diagnosticsUtils'

const props = defineProps({
  inputTokens: { type: [Number, String], default: null },
  outputTokens: { type: [Number, String], default: null },
  cachedTokens: { type: [Number, String], default: null },
  usageSource: { type: String, default: null },
  llmCalls: { type: [Number, String], default: null },
  toolCalls: { type: [Number, String], default: null },
})

function formatCount(value) {
  const num = finiteNumberOrNull(value)
  return num === null ? '未知' : String(num)
}

const usageSourceLabel = computed(() => formatUsageSource(props.usageSource, '未知'))
const usageTagType = computed(() => {
  const src = String(props.usageSource || '').trim().toUpperCase()
  if (src === 'PROVIDER') return 'success'
  if (src === 'MIXED' || src === 'ESTIMATE') return 'warning'
  return 'info'
})

const inNum = computed(() => Math.max(0, finiteNumberOrNull(props.inputTokens) ?? 0))
const outNum = computed(() => Math.max(0, finiteNumberOrNull(props.outputTokens) ?? 0))
const cachedNum = computed(() => Math.max(0, finiteNumberOrNull(props.cachedTokens) ?? 0))
const totalNum = computed(() => inNum.value + outNum.value + cachedNum.value)
const hasPositiveSum = computed(() => totalNum.value > 0)

const segments = computed(() => {
  const total = totalNum.value
  if (total <= 0) return { inputWidth: 0, outputWidth: 0, cachedWidth: 0 }
  const inputWidth = Math.round((inNum.value / total) * 1000)
  const outputWidth = Math.round((outNum.value / total) * 1000)
  const cachedWidth = cachedNum.value > 0 ? Math.max(0, 1000 - inputWidth - outputWidth) : 0
  return { inputWidth, outputWidth, cachedWidth }
})
</script>

<style scoped>
.diag-card {
  padding: 14px 16px;
  border: 1px solid var(--ydt-border, #e5e7eb);
  border-radius: 8px;
  background: #fff;
}

.diag-card-head {
  display: flex;
  align-items: flex-start;
  justify-content: space-between;
  gap: 12px;
  margin-bottom: 12px;
}

.diag-card-head h4 {
  margin: 0;
  color: var(--ydt-text, #172033);
  font-size: 14px;
}

.diag-card-head p {
  margin: 3px 0 0;
  color: var(--ydt-text-muted, #7a8796);
  font-size: 12px;
}

.token-bar-wrap {
  overflow: hidden;
  border-radius: 9px;
}

.token-bar-svg {
  display: block;
  width: 100%;
  height: 18px;
}

.token-track-empty { fill: #e5e7eb; }
.seg-input { fill: #2563eb; }
.seg-output { fill: #22a06b; }
.seg-cached { fill: #e8a33d; }

.token-metrics-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(120px, 1fr));
  gap: 8px;
  margin: 12px 0 0;
}

.token-metric-item {
  padding: 8px 10px;
  border: 1px solid var(--ydt-border, #e5e7eb);
  border-radius: 6px;
  background: #f8fafc;
}

.token-metric-item dt {
  display: flex;
  align-items: center;
  gap: 6px;
  color: var(--ydt-text-muted, #7a8796);
  font-size: 12px;
}

.token-metric-item dd {
  margin: 4px 0 0;
  color: var(--ydt-text, #172033);
  font-size: 14px;
  font-weight: 600;
}

.swatch {
  display: inline-block;
  width: 8px;
  height: 8px;
  border-radius: 2px;
}

.swatch--input { background: #2563eb; }
.swatch--output { background: #22a06b; }
.swatch--cached { background: #e8a33d; }
</style>

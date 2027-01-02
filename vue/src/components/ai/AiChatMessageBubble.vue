<template>
  <article :class="['ai-bubble', message.role]">
    <span class="ai-role">{{ message.role === 'user' ? '我' : 'AI' }}</span>
    <div
      v-if="message.role === 'assistant' && message.content?.trim()"
      class="ai-text ai-markdown"
      v-html="renderSafeMarkdown(message.content)"
    />
    <div
      v-else-if="message.role === 'assistant' && isStreaming && message.statusText"
      class="ai-stream-status"
      data-testid="ai-stream-status"
    >
      <span class="ai-status-dot" aria-hidden="true" />
      <span>{{ message.statusText }}</span>
    </div>
    <div v-else class="ai-text">
      {{ message.role === 'assistant' ? (isStreaming ? thinkingLabel : '') : message.content }}
    </div>
    <div
      v-if="message.role === 'assistant' && Array.isArray(message.charts) && message.charts.length"
      class="ai-inline-charts"
    >
      <ReviewTrendChart
        v-for="(chart, chartIndex) in message.charts"
        :key="`${chart.type || 'chart'}-${chart.scopeLabel || ''}-${chart.windowDays || ''}-${chartIndex}`"
        :chart="chart"
      />
    </div>
    <AiActionCardList
      v-if="message.role === 'assistant' && Array.isArray(message.actionCards) && message.actionCards.length"
      :cards="message.actionCards"
      :message-id="message.id ?? index"
      :user-id="userId"
      @prefill-enroll="emit('prefill-enroll', $event)"
      @inquire-school="emit('inquire-school', $event)"
      @start-smart-drill="emit('start-smart-drill', $event)"
    />
    <el-button
      v-if="message.role === 'assistant' && message.streamState === 'partial' && message.retryable"
      text
      type="primary"
      :loading="sending"
      class="ai-retry"
      @click="emit('retry')"
    >
      {{ retryLabel }}
    </el-button>
    <div v-if="message.role === 'assistant' && message.persistState === 'error'" class="ai-persist-error">
      {{ message.persistError || '回答已生成，但保存失败' }}
    </div>
    <div
      v-if="hasRagUnavailableNotice(message)"
      class="ai-capability-note"
      data-testid="rag-unavailable-notice"
    >
      本次回答未引用题库证据
    </div>
    <div
      v-if="message.role === 'assistant' && Array.isArray(message.dataSources) && message.dataSources.length"
      class="ai-data-sources"
      data-testid="ai-data-sources"
    >
      <span class="ai-data-sources-label">数据依据：</span>
      <span class="ai-data-sources-list">{{ message.dataSources.join(' · ') }}</span>
    </div>
    <div v-if="message.role === 'assistant' && message.sources?.length" class="ai-sources">
      <span class="ai-sources-title">{{ sourcesHeading(message.sources) }}</span>
      <ul>
        <li
          v-for="source in message.sources"
          :key="source.id || `${source.sourceType || 'Q'}-${source.documentId ?? source.questionId ?? source.subject}`"
        >
          {{ formatSourceLabel(source) }}
        </li>
      </ul>
    </div>
  </article>
</template>

<script setup>
import AiActionCardList from './AiActionCardList.vue'
import ReviewTrendChart from './ReviewTrendChart.vue'
import { renderSafeMarkdown } from '@/features/agent/safeMarkdown'

defineProps({
  message: { type: Object, required: true },
  index: { type: Number, required: true },
  userId: { type: [Number, String, null], default: null },
  sending: Boolean,
  isStreaming: Boolean,
  thinkingLabel: { type: String, default: '正在思考...' },
  retryLabel: { type: String, default: '重试本轮' },
})

const emit = defineEmits(['retry', 'prefill-enroll', 'inquire-school', 'start-smart-drill'])

function hasRagUnavailableNotice(message) {
  return message?.role === 'assistant'
    && Array.isArray(message.capabilities)
    && message.capabilities.includes('RAG_UNAVAILABLE')
}

function isDocumentSource(source) {
  return source?.sourceType === 'DOCUMENT'
    || (source?.documentId != null && source?.questionId == null)
}

function sourcesHeading(sources) {
  return Array.isArray(sources) && sources.some(isDocumentSource) ? '知识依据' : '题库依据'
}

function formatSourceLabel(source) {
  if (isDocumentSource(source)) {
    const title = source?.title || '未命名文档'
    const section = source?.chapter || '知识片段'
    return `文档 《${title}》 · ${section}`
  }
  const qid = source?.questionId ?? '—'
  const chapter = source?.chapter || (source?.subject ? `科目${source.subject}` : '题库')
  return `题目 ${qid} · ${chapter}`
}
</script>

<style scoped>
.ai-bubble {
  display: flex;
  flex-direction: column;
  gap: 6px;
  min-width: 0;
  width: 100%;
  margin-bottom: 14px;
  padding: 14px 18px;
  border: 1px solid #eef2f6;
  border-radius: 16px 16px 16px 4px;
  background: #f8fafc;
}

.ai-bubble.user {
  align-self: flex-end;
  width: fit-content;
  max-width: min(82%, 680px);
  min-width: 88px;
  border-color: var(--hp-primary-line, #bfdbfe);
  border-radius: 16px 16px 4px 16px;
  background: var(--hp-primary-tint, #eff6ff);
}

.ai-role {
  color: var(--hp-ink-muted, #64748b);
  font-size: 12px;
  font-weight: 700;
}

.ai-bubble.user .ai-role {
  color: var(--hp-primary, #2563eb);
}

.ai-bubble.assistant .ai-role {
  display: inline-flex;
  align-items: center;
  width: fit-content;
  padding: 1px 8px;
  border-radius: 6px;
  background: var(--hp-primary-tint, #eff6ff);
  color: var(--hp-primary, #2563eb);
  font-size: 11px;
  letter-spacing: 0.02em;
}

.ai-text {
  min-width: 0;
  max-width: 100%;
  color: var(--hp-ink, #0f172a);
  font-size: 14.5px;
  line-height: 1.72;
  overflow-wrap: anywhere;
  white-space: pre-wrap;
}

.ai-text.ai-markdown {
  white-space: normal;
}

.ai-inline-charts {
  display: grid;
  gap: 10px;
  margin-top: 10px;
  min-width: 0;
}

.ai-markdown :deep(p) { margin: 0 0 8px; }
.ai-markdown :deep(p:last-child),
.ai-markdown :deep(ul:last-child),
.ai-markdown :deep(ol:last-child),
.ai-markdown :deep(blockquote:last-child),
.ai-markdown :deep(pre:last-child),
.ai-markdown :deep(table:last-child) { margin-bottom: 0; }

.ai-markdown :deep(h1),
.ai-markdown :deep(h2),
.ai-markdown :deep(h3),
.ai-markdown :deep(h4),
.ai-markdown :deep(h5),
.ai-markdown :deep(h6) {
  margin: 12px 0 6px;
  color: #0f172a;
  font-weight: 700;
  line-height: 1.4;
}

.ai-markdown :deep(h1) { font-size: 16px; }
.ai-markdown :deep(h2) { font-size: 15px; }
.ai-markdown :deep(h3),
.ai-markdown :deep(h4),
.ai-markdown :deep(h5),
.ai-markdown :deep(h6) { font-size: 14px; }
.ai-markdown :deep(strong) { color: #0f172a; font-weight: 700; }
.ai-markdown :deep(ul),
.ai-markdown :deep(ol) { margin: 0 0 8px; padding-left: 20px; }
.ai-markdown :deep(li) { margin: 3px 0; line-height: 1.68; }
.ai-markdown :deep(blockquote) {
  margin: 6px 0 8px;
  padding: 6px 12px;
  border-left: 3px solid var(--hp-primary, #2563eb);
  border-radius: 0 6px 6px 0;
  background: #ffffff;
  color: #475569;
}
.ai-markdown :deep(code) {
  padding: 1px 5px;
  border-radius: 4px;
  background: #eef2f7;
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 12.5px;
}
.ai-markdown :deep(pre) {
  margin: 6px 0 8px;
  padding: 10px 12px;
  border: 1px solid #e2e8f0;
  border-radius: 8px;
  background: #ffffff;
  overflow-x: auto;
}
.ai-markdown :deep(pre code) { padding: 0; background: transparent; }
.ai-markdown :deep(table) {
  display: block;
  max-width: 100%;
  overflow-x: auto;
  margin: 6px 0 8px;
  border-collapse: collapse;
  font-size: 13px;
}
.ai-markdown :deep(th),
.ai-markdown :deep(td) { padding: 6px 10px; border: 1px solid #e2e8f0; text-align: left; }
.ai-markdown :deep(th) { background: #ffffff; font-weight: 600; }
.ai-markdown :deep(a) { color: var(--hp-primary, #2563eb); text-decoration: underline; }
.ai-markdown :deep(hr) { margin: 12px 0; border: 0; border-top: 1px solid var(--hp-border, #e2e8f0); }

.ai-retry { align-self: flex-start; padding: 0; }
.ai-persist-error { color: var(--hp-warning, #b45309); font-size: 12px; line-height: 1.5; }
.ai-capability-note {
  padding-top: 6px;
  border-top: 1px dashed #e2e8f0;
  color: var(--hp-ink-muted, #64748b);
  font-size: 12px;
  line-height: 1.5;
}
.ai-stream-status {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  color: var(--hp-primary, #2563eb);
  font-size: 13px;
  font-weight: 500;
  line-height: 1.5;
}
.ai-status-dot {
  width: 8px;
  height: 8px;
  border-radius: 999px;
  background: var(--hp-primary, #2563eb);
  flex: none;
  animation: ai-status-pulse 1.2s ease-in-out infinite;
}
@keyframes ai-status-pulse {
  0%, 100% { opacity: 1; transform: scale(1); }
  50% { opacity: 0.35; transform: scale(0.8); }
}
.ai-data-sources {
  display: inline-flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px;
  width: fit-content;
  max-width: 100%;
  padding: 5px 10px;
  border: 1px solid var(--hp-success-line, #a7f3d0);
  border-radius: 8px;
  background: var(--hp-success-tint, #ecfdf5);
  color: var(--hp-success, #047857);
  font-size: 12px;
  line-height: 1.5;
}
.ai-data-sources-label { font-weight: 600; }
.ai-data-sources-list { color: #065f46; }
.ai-sources {
  padding-top: 8px;
  border-top: 1px solid #e2e8f0;
  color: #475569;
  font-size: 12px;
}
.ai-sources-title { color: var(--hp-ink, #0f172a); font-weight: 600; }
.ai-sources ul { display: grid; gap: 3px; margin: 5px 0 0; padding-left: 18px; }

@media (prefers-reduced-motion: reduce) {
  .ai-status-dot { animation: none; }
}
</style>

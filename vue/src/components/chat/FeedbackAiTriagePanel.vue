<template>
  <section
    data-testid="feedback-ai-triage-panel"
    aria-label="AI 智能分诊"
    class="rounded-2xl border border-indigo-200/80 dark:border-indigo-900/60 bg-indigo-50/45 dark:bg-indigo-950/20 p-3.5 space-y-2.5 text-xs"
  >
    <div class="flex flex-wrap items-center justify-between gap-2">
      <div class="flex flex-wrap items-center gap-1.5">
        <span class="font-bold text-indigo-700 dark:text-indigo-300">✨ AI 智能分诊</span>
        <span
          v-if="triage?.source"
          data-testid="triage-source-badge"
          class="rounded-md border border-indigo-200 dark:border-indigo-800 bg-white/80 dark:bg-slate-900/70 px-1.5 py-0.5 text-[10.5px] font-medium text-indigo-700 dark:text-indigo-300"
        >
          {{ sourceLabel(triage.source) }}
        </span>
        <span v-if="triage?.triagedAt" class="text-[10.5px] text-slate-400 tabular-nums">
          {{ String(triage.triagedAt).slice(0, 16) }}
        </span>
      </div>

      <button
        type="button"
        data-testid="feedback-ai-retriage-btn"
        class="px-2.5 py-1 rounded-lg border border-indigo-200 dark:border-indigo-800 bg-white dark:bg-slate-900 text-indigo-700 dark:text-indigo-300 hover:bg-indigo-50 dark:hover:bg-indigo-950/60 text-[11px] font-semibold disabled:opacity-50 cursor-pointer transition-colors"
        :disabled="loading || !feedbackId || cooldownRemaining > 0"
        @click="$emit('retriage')"
      >
        {{
          loading
            ? '分诊中...'
            : cooldownRemaining > 0
              ? `冷却中 (${cooldownRemaining}s)`
              : triage
                ? '重新分诊'
                : '立即分诊'
        }}
      </button>
    </div>

    <div
      v-if="cooldownRemaining > 0"
      data-testid="triage-cooldown-hint"
      class="rounded-lg bg-amber-50/80 dark:bg-amber-950/35 border border-amber-200/80 dark:border-amber-800/60 px-2.5 py-1.5 text-[11px] text-amber-800 dark:text-amber-200"
    >
      该工单刚刚完成分诊，请 {{ cooldownRemaining }} 秒后再手动重新分诊。
    </div>

    <div
      v-if="error"
      data-testid="feedback-ai-triage-error"
      class="rounded-lg bg-rose-50 dark:bg-rose-950/35 border border-rose-200 dark:border-rose-800/60 px-2.5 py-1.5 text-[11px] text-rose-700 dark:text-rose-300"
    >
      {{ error }}
    </div>

    <div v-if="loading && !triage" class="py-2 text-[11.5px] text-slate-500">
      正在分析情绪倾向、真实紧急度与相似工单...
    </div>

    <div v-else-if="!triage" class="text-[11.5px] text-slate-500 dark:text-slate-400">
      该历史工单暂未生成 AI 分诊记录，点击右上角「立即分诊」即可分析核心诉求、情绪与同簇相似工单。
    </div>

    <template v-else>
      <div class="flex flex-wrap items-center gap-1.5">
        <span
          data-testid="triage-sentiment-badge"
          class="rounded-full px-2 py-0.5 text-[11px] font-semibold"
          :class="sentimentClass(triage.sentiment)"
        >
          情绪：{{ sentimentLabel(triage.sentiment) }}
        </span>
        <span
          data-testid="triage-urgency-badge"
          class="rounded-full px-2 py-0.5 text-[11px] font-semibold"
          :class="aiUrgencyClass(triage.aiUrgency)"
        >
          AI 紧急度：{{ aiUrgencyLabel(triage.aiUrgency) }}
        </span>
        <span
          v-if="triage.urgencyMismatch"
          data-testid="triage-urgency-mismatch"
          class="rounded-full px-2 py-0.5 text-[11px] font-semibold bg-rose-100 text-rose-700 dark:bg-rose-950/70 dark:text-rose-300 border border-rose-200 dark:border-rose-800"
        >
          ⚠ 与提交人自选紧急度偏离
        </span>
        <button
          v-if="triage.clusterKey"
          type="button"
          data-testid="triage-cluster-pill"
          class="rounded-full px-2 py-0.5 text-[11px] font-medium bg-white dark:bg-slate-900 border border-indigo-200 dark:border-indigo-800 text-indigo-700 dark:text-indigo-300 hover:bg-indigo-100/70 dark:hover:bg-indigo-900/50 cursor-pointer"
          title="点击按此共性主题筛选列表"
          @click="$emit('filter-cluster', triage.clusterKey)"
        >
          归类：{{ triage.clusterLabel || triage.clusterKey }}
        </button>
      </div>

      <p
        data-testid="triage-summary"
        class="text-[12.5px] leading-relaxed text-[var(--ws-ink,#0f172a)] bg-white/75 dark:bg-slate-900/60 rounded-xl px-3 py-2 border border-indigo-100 dark:border-indigo-900/50"
      >
        <span class="font-semibold text-indigo-700 dark:text-indigo-300">核心诉求摘要：</span>
        {{ triage.summary || '暂无摘要' }}
      </p>

      <div v-if="similarFeedbacks.length" data-testid="triage-similar-list" class="space-y-1.5">
        <div class="text-[11px] font-semibold text-slate-600 dark:text-slate-300">
          同主题相似工单（近 30 天同簇 {{ triage.similarCount ?? similarFeedbacks.length }} 条）
        </div>
        <div class="space-y-1">
          <button
            v-for="sim in similarFeedbacks"
            :key="sim.id"
            type="button"
            :data-testid="`triage-similar-item-${sim.id}`"
            class="w-full text-left flex items-center justify-between gap-2 rounded-lg border border-slate-200/80 dark:border-slate-800 bg-white/85 dark:bg-slate-900/70 hover:border-indigo-300 dark:hover:border-indigo-700 px-2.5 py-1.5 cursor-pointer transition-colors"
            @click="$emit('select-feedback', sim.id)"
          >
            <span class="truncate text-[11.5px] font-medium text-[var(--ws-ink,#0f172a)]">
              #{{ sim.id }} {{ sim.title }}
            </span>
            <span class="shrink-0 flex items-center gap-1.5 text-[10.5px] text-slate-500">
              <span
                v-if="sim.aiUrgency"
                class="rounded px-1 py-0.5 text-[10px] font-semibold"
                :class="aiUrgencyClass(sim.aiUrgency)"
              >
                {{ aiUrgencyLabel(sim.aiUrgency) }}
              </span>
              <span>{{ statusLabel(sim.status) }}</span>
            </span>
          </button>
        </div>
      </div>
    </template>
  </section>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  triage: { type: Object, default: null },
  feedbackId: { type: Number, default: null },
  loading: { type: Boolean, default: false },
  error: { type: String, default: '' },
  cooldownRemaining: { type: Number, default: 0 },
})

defineEmits(['retriage', 'select-feedback', 'filter-cluster'])

const similarFeedbacks = computed(() =>
  Array.isArray(props.triage?.similarFeedbacks) ? props.triage.similarFeedbacks : [],
)

function sourceLabel(source) {
  if (source === 'LLM') return 'AI 深度分诊'
  return '规则引擎分诊'
}

function sentimentLabel(sentiment) {
  return (
    {
      POSITIVE: '正向满意',
      NEUTRAL: '客观中性',
      FRUSTRATED: '困扰不满',
      ANGRY: '强烈不满',
    }[sentiment] ||
    sentiment ||
    '未知'
  )
}

function sentimentClass(sentiment) {
  if (sentiment === 'ANGRY') return 'bg-rose-100 text-rose-700 dark:bg-rose-950/60 dark:text-rose-300'
  if (sentiment === 'FRUSTRATED') return 'bg-amber-100 text-amber-800 dark:bg-amber-950/60 dark:text-amber-300'
  if (sentiment === 'POSITIVE') return 'bg-emerald-100 text-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-300'
  return 'bg-slate-100 text-slate-700 dark:bg-slate-800 dark:text-slate-300'
}

function aiUrgencyLabel(urgency) {
  return (
    {
      LOW: '低',
      MEDIUM: '中',
      HIGH: '高',
      CRITICAL: '危急',
    }[urgency] ||
    urgency ||
    '未知'
  )
}

function aiUrgencyClass(urgency) {
  if (urgency === 'CRITICAL') return 'bg-rose-600 text-white'
  if (urgency === 'HIGH') return 'bg-amber-100 text-amber-800 dark:bg-amber-950/60 dark:text-amber-300'
  if (urgency === 'MEDIUM') return 'bg-blue-100 text-blue-700 dark:bg-blue-950/60 dark:text-blue-300'
  return 'bg-slate-100 text-slate-600 dark:bg-slate-800 dark:text-slate-300'
}

function statusLabel(status) {
  return { SUBMITTED: '待查看', IN_PROGRESS: '处理中', REPLIED: '已回复', RESOLVED: '已解决' }[status] || status || ''
}
</script>

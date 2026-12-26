<template>
  <section
    data-testid="question-edit-ai-assist"
    aria-label="AI 编题质检助手"
    class="rounded-xl border border-indigo-200/80 bg-indigo-50/40 p-3.5 space-y-3 text-xs dark:border-indigo-900/60 dark:bg-indigo-950/20"
  >
    <div class="flex flex-wrap items-center justify-between gap-2">
      <div class="flex flex-wrap items-center gap-1.5">
        <Sparkles class="size-3.5 text-indigo-600 dark:text-indigo-400" aria-hidden="true" />
        <span class="font-semibold text-foreground">AI 编题质检与解析助手</span>
        <span
          v-if="result?.source"
          data-testid="ai-assist-source"
          class="rounded-md border border-indigo-200 bg-background px-1.5 py-0.5 text-[10.5px] font-medium text-indigo-700 dark:border-indigo-800 dark:text-indigo-300"
        >
          {{ result.source === 'LLM' ? 'AI 深度质检' : '规则底座' }}
        </span>
      </div>

      <Button
        type="button"
        variant="outline"
        size="sm"
        class="h-7 px-2.5 text-xs border-indigo-200 text-indigo-700 hover:bg-indigo-50 dark:border-indigo-800 dark:text-indigo-300 dark:hover:bg-indigo-950/50"
        data-testid="question-ai-assist-btn"
        :disabled="loading"
        @click="runAssist"
      >
        <Loader2 v-if="loading" class="size-3 animate-spin" aria-hidden="true" />
        <Sparkles v-else class="size-3" aria-hidden="true" />
        <span>{{ loading ? 'AI 质检中...' : 'AI 质检与生成解析' }}</span>
      </Button>
    </div>

    <p v-if="validationHint" data-testid="ai-assist-validation-hint" class="text-amber-700 dark:text-amber-300">
      {{ validationHint }}
    </p>

    <div
      v-if="error"
      data-testid="ai-assist-error"
      class="rounded-lg border border-rose-200 bg-rose-50/80 px-2.5 py-2 text-rose-700 dark:border-rose-800/70 dark:bg-rose-950/35 dark:text-rose-300"
    >
      {{ error }}
    </div>

    <p v-if="!result && !loading && !error && !validationHint" class="text-muted-foreground">
      填写题干与选项后，手动点击右上角按钮即可进行双引擎查重、答案反向核验、标准章节推荐与解析起草（采用后仅回填表单，不自动保存）。
    </p>

    <div v-if="loading && !result" data-testid="ai-assist-loading" class="space-y-2 py-1">
      <div class="h-3 w-3/4 animate-pulse rounded bg-muted" />
      <div class="h-12 w-full animate-pulse rounded-lg bg-muted/70" />
    </div>

    <div v-if="result" class="space-y-3">
      <!-- Format warnings -->
      <div
        v-if="result.formatWarnings?.length"
        data-testid="ai-assist-format-warnings"
        class="rounded-lg border border-amber-200 bg-amber-50/80 p-2.5 space-y-1 text-amber-900 dark:border-amber-800/60 dark:bg-amber-950/30 dark:text-amber-200"
      >
        <div class="flex items-center gap-1.5 font-semibold">
          <AlertTriangle class="size-3.5 shrink-0 text-amber-600 dark:text-amber-400" aria-hidden="true" />
          <span>格式与规范提醒</span>
        </div>
        <ul class="space-y-0.5 pl-4 list-disc">
          <li v-for="(warn, idx) in result.formatWarnings" :key="idx">{{ warn }}</li>
        </ul>
      </div>

      <!-- Dual-engine duplicate candidates -->
      <div
        v-if="result.duplicateCandidates?.length"
        data-testid="ai-assist-duplicates"
        class="rounded-lg border border-rose-200/90 bg-rose-50/60 p-2.5 space-y-1.5 dark:border-rose-900/60 dark:bg-rose-950/25"
      >
        <div class="font-semibold text-rose-700 dark:text-rose-300">
          疑似重复题目警示（发现 {{ result.duplicateCandidates.length }} 道高相似题）
        </div>
        <div
          v-for="cand in result.duplicateCandidates"
          :key="cand.id"
          :data-testid="`ai-assist-dup-${cand.id}`"
          class="rounded-md border border-rose-200/70 bg-background/90 px-2.5 py-1.5 space-y-0.5 dark:border-rose-900/50"
        >
          <div class="flex flex-wrap items-center justify-between gap-1.5">
            <span class="font-medium text-foreground">
              #{{ cand.id }} · {{ cand.chapter || '未分章' }}
            </span>
            <div class="flex items-center gap-1.5">
              <span class="rounded bg-rose-100 px-1.5 py-0.5 text-[10.5px] font-semibold text-rose-700 tabular-nums dark:bg-rose-950/70 dark:text-rose-300">
                相似度 {{ formatSimilarity(cand.similarity) }}
              </span>
              <span class="rounded border border-border bg-muted px-1.5 py-0.5 text-[10px] text-muted-foreground">
                {{ cand.matchSource === 'VECTOR' ? '向量语义' : '文本特征' }}
              </span>
            </div>
          </div>
          <p class="text-muted-foreground line-clamp-2">{{ cand.title }}</p>
        </div>
      </div>

      <!-- Answer reverse audit -->
      <div
        v-if="result.answerAudit"
        data-testid="ai-assist-answer-audit"
        class="rounded-lg border p-2.5 space-y-1.5"
        :class="answerAuditBoxClass(result.answerAudit.status)"
      >
        <div class="flex flex-wrap items-center justify-between gap-2">
          <div class="flex flex-wrap items-center gap-1.5">
            <span class="font-semibold" :class="answerAuditTitleClass(result.answerAudit.status)">
              {{ answerAuditTitle(result.answerAudit.status) }}
            </span>
            <span v-if="result.answerAudit.currentAnswer" class="font-mono text-[11px]">
              当前：{{ result.answerAudit.currentAnswer }}
            </span>
            <span
              v-if="result.answerAudit.suggestedAnswer"
              class="font-mono text-[11px] font-semibold"
            >
              建议：{{ result.answerAudit.suggestedAnswer }}
            </span>
          </div>

          <Button
            v-if="canAdoptSuggestedAnswer"
            type="button"
            size="sm"
            variant="outline"
            class="h-6 px-2 text-[11px]"
            data-testid="ai-assist-apply-answer"
            @click="$emit('apply-answer', result.answerAudit.suggestedAnswer)"
          >
            采用推荐答案
          </Button>
        </div>
        <p v-if="result.answerAudit.reason" class="leading-relaxed text-foreground/90">
          {{ result.answerAudit.reason }}
        </p>
      </div>

      <!-- Suggested chapter -->
      <div
        v-if="result.suggestedChapter"
        data-testid="ai-assist-chapter"
        class="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-border bg-background/90 px-3 py-2"
      >
        <div class="min-w-0">
          <span class="text-muted-foreground">推荐标准章节：</span>
          <span class="font-semibold text-foreground">{{ result.suggestedChapter }}</span>
        </div>
        <Button
          type="button"
          size="sm"
          variant="outline"
          class="h-6 px-2 text-[11px] shrink-0"
          data-testid="ai-assist-apply-chapter"
          @click="$emit('apply-chapter', result.suggestedChapter)"
        >
          采用章节
        </Button>
      </div>

      <!-- Suggested analysis -->
      <div
        v-if="result.suggestedAnalysis"
        data-testid="ai-assist-analysis"
        class="rounded-lg border border-border bg-background/90 p-3 space-y-2"
      >
        <div class="flex items-center justify-between gap-2">
          <span class="font-semibold text-foreground">规范解析草稿</span>
          <Button
            type="button"
            size="sm"
            variant="outline"
            class="h-6 px-2 text-[11px]"
            data-testid="ai-assist-apply-analysis"
            @click="$emit('apply-analysis', result.suggestedAnalysis)"
          >
            采用解析
          </Button>
        </div>
        <p class="leading-relaxed whitespace-pre-wrap text-foreground/90">
          {{ result.suggestedAnalysis }}
        </p>
      </div>

      <!-- RAG evidence -->
      <div
        v-if="result.ragEvidence?.length"
        data-testid="ai-assist-rag"
        class="flex flex-wrap items-center gap-1.5"
      >
        <span class="text-[11px] text-muted-foreground">法规参考依据：</span>
        <span
          v-for="(doc, idx) in result.ragEvidence"
          :key="idx"
          class="rounded-full border border-blue-200 bg-blue-50 px-2 py-0.5 text-[10.5px] font-medium text-blue-700 dark:border-blue-800/60 dark:bg-blue-950/40 dark:text-blue-300"
        >
          {{ doc }}
        </span>
      </div>
    </div>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onDeactivated, ref, watch } from 'vue'
import { AlertTriangle, Loader2, Sparkles } from 'lucide-vue-next'
import { questionAiAssist } from '@/api/copilot'
import { Button } from '@/components/ui/button'

const props = defineProps({
  questionForm: { type: Object, required: true },
  dialogOpen: { type: Boolean, default: false },
  resetKey: { type: [Number, String], default: 0 },
})

defineEmits(['apply-chapter', 'apply-analysis', 'apply-answer'])

const loading = ref(false)
const error = ref('')
const validationHint = ref('')
const result = ref(null)

let assistSeq = 0
let disposed = false

const canAdoptSuggestedAnswer = computed(() => {
  const audit = result.value?.answerAudit
  if (!audit?.suggestedAnswer) return false
  return audit.status === 'MISMATCH' || audit.status === 'NEED_REVIEW'
})

function resetState() {
  assistSeq += 1
  loading.value = false
  error.value = ''
  validationHint.value = ''
  result.value = null
}

async function runAssist() {
  const form = props.questionForm || {}
  const title = String(form.title || '').trim()
  if (!title) {
    validationHint.value = '请先填写题干后再触发 AI 质检与解析生成'
    return
  }

  const seq = ++assistSeq
  loading.value = true
  error.value = ''
  validationHint.value = ''

  const payload = {
    questionId: form.id ?? null,
    subject: Number(form.subject || 1),
    qType: Number(form.qType || 1),
    title,
    optionA: form.optionA ? String(form.optionA) : null,
    optionB: form.optionB ? String(form.optionB) : null,
    optionC: form.optionC ? String(form.optionC) : null,
    optionD: form.optionD ? String(form.optionD) : null,
    answer: String(form.answer || '').trim() || null,
    chapter: String(form.chapter || '').trim() || null,
    analysis: String(form.analysis || '').trim() || null,
  }

  try {
    const res = await questionAiAssist(payload, { silentError: true })
    if (disposed || seq !== assistSeq || !props.dialogOpen) return
    result.value = res && typeof res === 'object' ? res : null
  } catch (err) {
    if (disposed || seq !== assistSeq || !props.dialogOpen) return
    error.value = err?.displayMessage || err?.message || 'AI 编题质检失败，请稍后重试'
  } finally {
    if (!disposed && seq === assistSeq) {
      loading.value = false
    }
  }
}

function formatSimilarity(val) {
  const num = Number(val)
  if (!Number.isFinite(num)) return '—'
  return `${Math.round(num * 100)}%`
}

function answerAuditTitle(status) {
  if (status === 'MISMATCH') return '⚠ 答案反向核验异常（疑似冲突）'
  if (status === 'MATCH') return '✓ 答案核验一致'
  return '建议人工复核答案'
}

function answerAuditBoxClass(status) {
  if (status === 'MISMATCH') {
    return 'border-rose-300 bg-rose-50/85 dark:border-rose-800 dark:bg-rose-950/35'
  }
  if (status === 'MATCH') {
    return 'border-emerald-200 bg-emerald-50/75 dark:border-emerald-800/60 dark:bg-emerald-950/30'
  }
  return 'border-amber-200 bg-amber-50/75 dark:border-amber-800/60 dark:bg-amber-950/30'
}

function answerAuditTitleClass(status) {
  if (status === 'MISMATCH') return 'text-rose-700 dark:text-rose-300'
  if (status === 'MATCH') return 'text-emerald-700 dark:text-emerald-300'
  return 'text-amber-800 dark:text-amber-300'
}

watch(
  [() => props.dialogOpen, () => props.resetKey, () => props.questionForm?.id],
  ([isOpen]) => {
    if (!isOpen) {
      resetState()
      return
    }
    resetState()
  },
)

onDeactivated(() => {
  resetState()
})

onBeforeUnmount(() => {
  disposed = true
  assistSeq += 1
})

defineExpose({ runAssist, result, loading, error })
</script>

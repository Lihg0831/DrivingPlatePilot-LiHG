<template>
  <div class="space-y-4">
    <div
      v-if="!ragEnabled || !milvusConnected"
      data-testid="kb-search-offline-banner"
      class="flex items-start gap-2.5 rounded-xl border border-amber-200 bg-amber-50/90 px-4 py-3 text-xs text-amber-900 dark:border-amber-800/80 dark:bg-amber-950/50 dark:text-amber-200"
    >
      <AlertTriangle class="mt-0.5 size-4 shrink-0" aria-hidden="true" />
      <span>
        {{ !ragEnabled ? 'RAG 检索未启用（AI_RAG_ENABLED=false）' : 'Milvus 向量库当前未连接' }}，在线召回可能返回空结果或超时提示。
      </span>
    </div>

    <section
      aria-label="在线召回检索表单"
      class="rounded-xl border border-[var(--ws-border)] bg-[var(--ws-surface)] p-4 shadow-xs space-y-3"
    >
      <form class="space-y-3" @submit.prevent="runSearch">
        <div class="flex flex-col gap-2 sm:flex-row">
          <div class="relative flex-1">
            <Search
              class="pointer-events-none absolute top-1/2 left-3 size-4 -translate-y-1/2 text-muted-foreground"
              aria-hidden="true"
            />
            <Input
              v-model="queryText"
              data-testid="kb-search-query-input"
              aria-label="检索问题或关键词"
              placeholder="输入测试问题，例如：饮酒后驾驶机动车一次记几分？或高速能见度低于100米车速要求"
              class="pl-9"
              @keydown.enter.prevent="runSearch"
            />
          </div>
          <Button
            type="button"
            :disabled="searching || !queryText.trim()"
            data-testid="kb-search-submit-btn"
            @click="runSearch"
          >
            <Loader2 v-if="searching" class="size-4 animate-spin" aria-hidden="true" />
            <Search v-else class="size-4" aria-hidden="true" />
            <span>{{ searching ? '检索中...' : '执行召回测试' }}</span>
          </Button>
        </div>

        <div class="flex flex-wrap items-center gap-4 text-xs">
          <div class="flex flex-wrap items-center gap-1.5">
            <span class="font-medium text-[var(--ws-ink-secondary)]">来源范围</span>
            <div role="group" aria-label="来源范围" class="inline-flex items-center gap-1">
              <Button
                v-for="opt in SCOPE_OPTIONS"
                :key="opt.value"
                type="button"
                size="sm"
                class="h-7 px-2.5 text-xs"
                :variant="sourceScope === opt.value ? 'default' : 'outline'"
                :aria-pressed="sourceScope === opt.value"
                :data-testid="`kb-search-scope-${opt.value}`"
                @click="sourceScope = opt.value"
              >
                {{ opt.label }}
              </Button>
            </div>
          </div>

          <div class="flex flex-wrap items-center gap-1.5">
            <span class="font-medium text-[var(--ws-ink-secondary)]">科目</span>
            <div role="group" aria-label="检索科目" class="inline-flex items-center gap-1">
              <Button
                v-for="opt in SUBJECT_OPTIONS"
                :key="opt.key"
                type="button"
                size="sm"
                class="h-7 px-2.5 text-xs"
                :variant="subject === opt.value ? 'default' : 'outline'"
                :aria-pressed="subject === opt.value"
                :data-testid="`kb-search-subject-${opt.key}`"
                @click="subject = opt.value"
              >
                {{ opt.label }}
              </Button>
            </div>
          </div>

          <div v-if="sourceScope !== 'QUESTION'" class="flex items-center gap-1.5">
            <label for="kb-search-category" class="font-medium text-[var(--ws-ink-secondary)]">文档分类</label>
            <select
              id="kb-search-category"
              v-model="category"
              data-testid="kb-search-category-select"
              class="h-7 rounded-md border border-input bg-background px-2 text-xs text-foreground"
            >
              <option value="">全部分类</option>
              <option value="REGULATION">法规条例</option>
              <option value="EXAM_GUIDE">考规指南</option>
              <option value="POLICY">平台政策</option>
              <option value="FAQ">常见问题</option>
              <option value="GENERAL">通用资料</option>
            </select>
          </div>

          <div class="flex items-center gap-1.5">
            <label for="kb-search-topk" class="font-medium text-[var(--ws-ink-secondary)]">TopK</label>
            <select
              id="kb-search-topk"
              v-model.number="topK"
              data-testid="kb-search-topk-select"
              class="h-7 rounded-md border border-input bg-background px-2 text-xs text-foreground"
            >
              <option :value="3">3</option>
              <option :value="5">5</option>
              <option :value="8">8</option>
              <option :value="10">10</option>
            </select>
          </div>
        </div>
      </form>
    </section>

    <WsErrorBanner
      v-if="searchError"
      :message="searchError"
      :loading="searching"
      test-id="kb-search-error"
      @retry="runSearch"
    />

    <section v-if="hasSearched" data-testid="kb-search-results" class="space-y-3">
      <div class="flex items-center justify-between text-xs text-[var(--ws-ink-secondary)]">
        <span>共命中 <strong class="text-[var(--ws-ink)] tabular-nums">{{ items.length }}</strong> 条证据片段</span>
        <span class="tabular-nums">检索耗时 {{ elapsedMs }} ms</span>
      </div>

      <div
        v-if="!searching && items.length === 0"
        class="rounded-xl border border-dashed border-[var(--ws-border)] bg-[var(--ws-surface)] p-8 text-center text-xs text-[var(--ws-ink-muted)]"
      >
        未命中达到相似度阈值的知识片段，请尝试调整关键词、放宽来源范围或检查是否已完成向量索引。
      </div>

      <article
        v-for="item in items"
        :key="item.id"
        data-testid="kb-search-item"
        class="rounded-xl border border-[var(--ws-border)] bg-[var(--ws-surface)] p-4 shadow-xs space-y-2.5"
      >
        <div class="flex flex-wrap items-center justify-between gap-2">
          <div class="flex flex-wrap items-center gap-2 min-w-0">
            <Badge
              :variant="item.sourceType === 'DOCUMENT' ? 'default' : 'secondary'"
              class="text-[11px]"
            >
              {{ item.sourceType === 'DOCUMENT' ? '文档' : '题库' }}
            </Badge>
            <span class="text-sm font-semibold text-[var(--ws-ink)] truncate">
              <template v-if="item.sourceType === 'DOCUMENT'">
                {{ item.title || '未命名文档' }}
              </template>
              <template v-else>
                题目 #{{ item.questionId ?? '—' }}
              </template>
            </span>
            <Badge v-if="item.chapter" variant="outline" class="font-normal text-[11px]">
              {{ item.chapter }}
            </Badge>
            <Badge v-if="item.subject" variant="outline" class="font-normal text-[11px]">
              科目{{ item.subject === 4 ? '四' : '一' }}
            </Badge>
            <span
              v-if="item.sourceType === 'DOCUMENT' && item.chunkIndex != null"
              class="text-[11px] text-[var(--ws-ink-muted)] tabular-nums"
            >
              分片 #{{ item.chunkIndex + 1 }}
            </span>
          </div>

          <div class="flex items-center gap-2 shrink-0">
            <div class="h-1.5 w-20 overflow-hidden rounded-full bg-[var(--ws-surface-muted)]">
              <div
                class="h-full rounded-full bg-emerald-500 transition-all"
                :style="{ width: `${scorePercent(item.score)}%` }"
              />
            </div>
            <span class="font-mono text-xs font-semibold text-[var(--ws-ink)] tabular-nums">
              {{ scorePercent(item.score).toFixed(1) }}%
            </span>
          </div>
        </div>

        <p class="whitespace-pre-wrap text-xs leading-relaxed text-[var(--ws-ink-secondary)] break-words">
          {{ item.content }}
        </p>
      </article>
    </section>
  </div>
</template>

<script setup>
import { ref } from 'vue'
import { ElMessage } from 'element-plus'
import { AlertTriangle, Loader2, Search } from 'lucide-vue-next'
import { ragSearch } from '@/api/ai'
import { isHandledApiError } from '@/api/request'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import { WsErrorBanner } from '@/components/workspace'

defineProps({
  ragEnabled: { type: Boolean, default: false },
  milvusConnected: { type: Boolean, default: false },
})

const SCOPE_OPTIONS = [
  { value: 'ALL', label: '全部来源' },
  { value: 'QUESTION', label: '仅题库' },
  { value: 'DOCUMENT', label: '仅文档' },
]

const SUBJECT_OPTIONS = [
  { key: 'ALL', value: null, label: '全部科目' },
  { key: '1', value: 1, label: '科目一' },
  { key: '4', value: 4, label: '科目四' },
]

const queryText = ref('')
const sourceScope = ref('ALL')
const subject = ref(null)
const category = ref('')
const topK = ref(5)

const searching = ref(false)
const hasSearched = ref(false)
const searchError = ref('')
const items = ref([])
const elapsedMs = ref(0)

function scorePercent(score) {
  const numeric = Number(score || 0)
  return Math.max(0, Math.min(100, numeric * 100))
}

async function runSearch() {
  const trimmed = queryText.value.trim()
  if (!trimmed || searching.value) return
  searching.value = true
  searchError.value = ''
  const startedAt = Date.now()
  try {
    const res = await ragSearch({
      query: trimmed,
      subject: subject.value,
      topK: topK.value,
      sourceScope: sourceScope.value,
      category: sourceScope.value === 'QUESTION' ? null : (category.value || null),
    })
    items.value = Array.isArray(res?.items) ? res.items : []
    elapsedMs.value = Math.max(0, Date.now() - startedAt)
    hasSearched.value = true
  } catch (err) {
    const msg = err?.message || '在线召回测试失败'
    searchError.value = msg
    if (!isHandledApiError(err)) {
      ElMessage.error(msg)
    }
  } finally {
    searching.value = false
  }
}
</script>

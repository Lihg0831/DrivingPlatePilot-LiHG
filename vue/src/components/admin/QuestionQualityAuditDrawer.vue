<template>
  <Sheet :open="open" @update:open="handleOpenChange">
    <SheetContent
      side="right"
      class="w-full overflow-y-auto px-6 py-6 sm:max-w-3xl"
      data-testid="question-audit-drawer"
    >
      <SheetHeader class="px-0 pt-0">
        <SheetTitle class="flex items-center gap-2 pr-6">
          <Sparkles class="size-4 text-primary" aria-hidden="true" />
          <span>AI 题库质量一键体检</span>
        </SheetTitle>
        <SheetDescription>
          离线快速扫描缺失解析、疑似重复、脏章节与格式异常，支持勾选最多 10 题生成解析待审草稿并逐条核验落库。
        </SheetDescription>
      </SheetHeader>

      <div class="space-y-4 pt-3 text-xs">
        <!-- Scope & Run Toolbar -->
        <div class="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-border bg-muted/35 p-3">
          <div class="flex flex-wrap items-center gap-1.5" role="group" aria-label="体检科目范围">
            <Button
              v-for="item in SUBJECT_OPTIONS"
              :key="item.key"
              type="button"
              size="sm"
              class="h-7 px-2.5 text-xs"
              :variant="selectedSubject === item.value ? 'default' : 'outline'"
              :data-testid="`audit-subject-${item.key}`"
              :disabled="loading || generatingDrafts || savingBatch"
              @click="selectSubject(item.value)"
            >
              {{ item.label }}
            </Button>
          </div>

          <Button
            type="button"
            size="sm"
            variant="outline"
            class="h-7 px-2.5 text-xs"
            data-testid="audit-run-btn"
            :disabled="loading || generatingDrafts || savingBatch"
            @click="runAudit"
          >
            <Loader2 v-if="loading" class="size-3.5 animate-spin" aria-hidden="true" />
            <RefreshCw v-else class="size-3.5" aria-hidden="true" />
            <span>{{ loading ? '体检扫描中...' : '重新体检' }}</span>
          </Button>
        </div>

        <!-- Error State -->
        <div
          v-if="error"
          data-testid="audit-error"
          class="rounded-xl border border-destructive/30 bg-destructive/5 p-3.5 text-destructive space-y-2"
        >
          <div class="font-semibold">题库体检加载失败</div>
          <p class="text-xs text-muted-foreground">{{ error }}</p>
          <Button type="button" size="sm" variant="outline" @click="runAudit">重试</Button>
        </div>

        <!-- Loading Skeleton -->
        <div v-if="loading && !audit" data-testid="audit-loading" class="space-y-3 rounded-xl border border-border p-4">
          <div class="flex items-center gap-2 text-sm font-medium">
            <Loader2 class="size-4 animate-spin text-primary" aria-hidden="true" />
            <span>正在扫描题库质量与倒排索引查重...</span>
          </div>
          <div class="grid grid-cols-2 gap-2 sm:grid-cols-4">
            <div v-for="n in 4" :key="n" class="h-14 animate-pulse rounded-lg bg-muted" />
          </div>
        </div>

        <template v-if="audit">
          <!-- Health Summary Card -->
          <section
            data-testid="audit-summary"
            class="rounded-xl border border-border bg-card p-4 space-y-3"
          >
            <div class="flex flex-wrap items-center justify-between gap-3">
              <div class="flex items-baseline gap-2.5">
                <span class="text-muted-foreground">题库健康分</span>
                <span
                  data-testid="audit-health-score"
                  class="text-2xl font-bold tabular-nums"
                  :class="healthScoreClass(audit.healthScore)"
                >
                  {{ audit.healthScore ?? 0 }}
                </span>
                <span class="text-muted-foreground">/ 100</span>
              </div>
              <div class="text-right text-muted-foreground tabular-nums">
                <div>已扫描 {{ audit.scannedCount ?? 0 }} / 总计 {{ audit.totalCount ?? 0 }} 题</div>
                <div v-if="audit.truncated" class="text-amber-700 dark:text-amber-300">
                  已按上限截断扫描，建议按科目分批体检
                </div>
              </div>
            </div>

            <div class="grid grid-cols-2 gap-2 sm:grid-cols-4">
              <div class="rounded-lg border border-border bg-muted/35 px-3 py-2">
                <div class="text-muted-foreground">缺失解析</div>
                <div class="mt-0.5 text-base font-bold tabular-nums text-foreground">
                  {{ audit.missingAnalysisCount ?? 0 }}
                </div>
              </div>
              <div class="rounded-lg border border-border bg-muted/35 px-3 py-2">
                <div class="text-muted-foreground">疑似重复对</div>
                <div class="mt-0.5 text-base font-bold tabular-nums text-foreground">
                  {{ audit.duplicatePairCount ?? 0 }}
                </div>
              </div>
              <div class="rounded-lg border border-border bg-muted/35 px-3 py-2">
                <div class="text-muted-foreground">脏章节</div>
                <div class="mt-0.5 text-base font-bold tabular-nums text-foreground">
                  {{ audit.dirtyChapterCount ?? 0 }}
                </div>
              </div>
              <div class="rounded-lg border border-border bg-muted/35 px-3 py-2">
                <div class="text-muted-foreground">格式异常</div>
                <div class="mt-0.5 text-base font-bold tabular-nums text-rose-600 dark:text-rose-400">
                  {{ audit.formatAnomalyCount ?? 0 }}
                </div>
              </div>
            </div>
          </section>

          <!-- 4 Dimension Tabs -->
          <div class="flex flex-wrap gap-1.5 border-b border-border pb-2" role="tablist" aria-label="题库体检维度">
            <button
              v-for="tab in AUDIT_TABS"
              :key="tab.key"
              type="button"
              role="tab"
              :aria-selected="activeTab === tab.key"
              :data-testid="`audit-tab-${tab.key}`"
              class="rounded-lg px-3 py-1.5 text-xs font-medium cursor-pointer transition-colors"
              :class="activeTab === tab.key
                ? 'bg-primary text-primary-foreground'
                : 'bg-muted/60 text-muted-foreground hover:text-foreground'"
              @click="activeTab = tab.key"
            >
              {{ tab.label }} ({{ tabCount(tab.key) }})
            </button>
          </div>

          <!-- TAB 1: Missing Analysis + Batch Drafts -->
          <div v-if="activeTab === 'missing'" data-testid="audit-panel-missing" class="space-y-3">
            <!-- Batch Draft Review Panel -->
            <section
              v-if="batchDrafts.length"
              data-testid="audit-batch-drafts-panel"
              class="rounded-xl border border-indigo-200 bg-indigo-50/40 p-3.5 space-y-3 dark:border-indigo-900/60 dark:bg-indigo-950/20"
            >
              <div class="flex flex-wrap items-center justify-between gap-2">
                <div>
                  <h4 class="text-sm font-semibold text-foreground">
                    待审解析草稿（共 {{ batchDrafts.length }} 题）
                  </h4>
                  <p class="text-[11px] text-muted-foreground">
                    已携带完整题面权威快照，仅更新解析与勾选章节，绝不清空原有选项与图片。
                  </p>
                </div>
                <div class="flex items-center gap-2">
                  <Button
                    type="button"
                    size="sm"
                    variant="ghost"
                    class="h-7 px-2 text-xs"
                    :disabled="savingBatch"
                    @click="clearBatchDrafts"
                  >
                    收起草稿
                  </Button>
                  <Button
                    type="button"
                    size="sm"
                    class="h-7 px-3 text-xs"
                    data-testid="audit-batch-save-btn"
                    :disabled="savingBatch || checkedSaveableDrafts.length === 0"
                    @click="saveSelectedDrafts"
                  >
                    <Loader2 v-if="savingBatch" class="size-3.5 animate-spin" aria-hidden="true" />
                    <span>
                      {{ savingBatch ? `保存中 (${saveProgress}/${checkedSaveableDrafts.length})...` : `确认保存选中解析 (${checkedSaveableDrafts.length})` }}
                    </span>
                  </Button>
                </div>
              </div>

              <div class="space-y-2.5">
                <article
                  v-for="draft in batchDrafts"
                  :key="draft.questionId"
                  :data-testid="`audit-draft-card-${draft.questionId}`"
                  class="rounded-lg border border-border bg-background p-3 space-y-2"
                >
                  <div class="flex items-start justify-between gap-2">
                    <label class="flex items-start gap-2 cursor-pointer min-w-0">
                      <input
                        type="checkbox"
                        class="mt-0.5"
                        :data-testid="`audit-draft-check-${draft.questionId}`"
                        :checked="selectedDraftIds.includes(draft.questionId)"
                        :disabled="draft.hasFormatAnomaly || savingBatch"
                        @change="toggleDraftSelection(draft.questionId)"
                      />
                      <div class="min-w-0">
                        <div class="flex flex-wrap items-center gap-1.5">
                          <span class="font-mono font-semibold text-foreground">#{{ draft.questionId }}</span>
                          <span class="rounded bg-muted px-1.5 py-0.5 text-[10.5px]">
                            {{ subjectLabel(draft.snapshot?.subject) }} · {{ qTypeLabel(draft.snapshot?.qType) }}
                          </span>
                          <span class="font-mono text-[11px] font-semibold text-primary">
                            答案：{{ draft.snapshot?.answer || '—' }}
                          </span>
                          <span class="rounded border border-indigo-200 px-1.5 py-0.5 text-[10px] text-indigo-700 dark:border-indigo-800 dark:text-indigo-300">
                            {{ draft.source === 'LLM' ? 'AI 起草' : '规则起草' }}
                          </span>
                        </div>
                        <p class="mt-1 text-foreground line-clamp-2">{{ draft.snapshot?.title || '—' }}</p>
                      </div>
                    </label>

                    <Button
                      type="button"
                      size="sm"
                      variant="ghost"
                      class="h-7 px-2 text-xs shrink-0"
                      :data-testid="`audit-draft-edit-${draft.questionId}`"
                      :disabled="savingBatch"
                      @click="emitEdit(draft.questionId, draft.snapshot)"
                    >
                      编辑
                    </Button>
                  </div>

                  <div
                    v-if="draft.hasFormatAnomaly"
                    :data-testid="`audit-draft-anomaly-${draft.questionId}`"
                    class="rounded-md border border-rose-200 bg-rose-50 px-2.5 py-1.5 text-[11px] text-rose-700 dark:border-rose-800/70 dark:bg-rose-950/40 dark:text-rose-300"
                  >
                    ⚠ 该题存在格式异常（{{ draft.formatAnomalyReason || '题型与答案/选项不匹配' }}），不可直接批量保存，请先点击「编辑」修复后再保存。
                  </div>

                  <div v-else class="space-y-1.5">
                    <Textarea
                      v-model="draft.editedAnalysis"
                      rows="2"
                      :data-testid="`audit-draft-analysis-${draft.questionId}`"
                      :disabled="savingBatch"
                      placeholder="审校或微调解析草稿..."
                    />
                    <label
                      v-if="draft.suggestedChapter && draft.suggestedChapter !== draft.snapshot?.chapter"
                      class="inline-flex items-center gap-1.5 text-[11px] text-muted-foreground cursor-pointer"
                    >
                      <input
                        v-model="draft.adoptChapter"
                        type="checkbox"
                        :data-testid="`audit-draft-adopt-chapter-${draft.questionId}`"
                        :disabled="savingBatch"
                      />
                      <span>同步更新章节为「{{ draft.suggestedChapter }}」（原：{{ draft.snapshot?.chapter || '未分章' }}）</span>
                    </label>
                  </div>

                  <div
                    v-if="draft.saveError"
                    :data-testid="`audit-draft-error-${draft.questionId}`"
                    class="rounded-md border border-rose-200 bg-rose-50/90 px-2.5 py-1.5 text-[11px] text-rose-700 dark:border-rose-900 dark:bg-rose-950/40 dark:text-rose-300"
                  >
                    保存失败：{{ draft.saveError }}
                  </div>
                </article>
              </div>
            </section>

            <!-- Missing Analysis Toolbar -->
            <div class="flex flex-wrap items-center justify-between gap-2">
              <div class="flex items-center gap-2 text-muted-foreground">
                <span>已勾选 <strong class="text-foreground tabular-nums">{{ selectedMissingIds.length }}</strong> / {{ MAX_BATCH_SIZE }} 题</span>
                <Button
                  v-if="missingItems.length"
                  type="button"
                  size="sm"
                  variant="ghost"
                  class="h-6 px-2 text-[11px]"
                  data-testid="audit-select-top10-btn"
                  :disabled="generatingDrafts || savingBatch"
                  @click="selectFirstTenMissing"
                >
                  选中前 10 题
                </Button>
                <Button
                  v-if="selectedMissingIds.length"
                  type="button"
                  size="sm"
                  variant="ghost"
                  class="h-6 px-2 text-[11px]"
                  :disabled="generatingDrafts || savingBatch"
                  @click="selectedMissingIds = []"
                >
                  清空
                </Button>
              </div>

              <Button
                type="button"
                size="sm"
                data-testid="audit-batch-generate-btn"
                :disabled="selectedMissingIds.length === 0 || generatingDrafts || savingBatch"
                @click="generateBatchDrafts"
              >
                <Loader2 v-if="generatingDrafts" class="size-3.5 animate-spin" aria-hidden="true" />
                <Sparkles v-else class="size-3.5" aria-hidden="true" />
                <span>{{ generatingDrafts ? '正在生成草稿...' : `生成待审解析草稿 (${selectedMissingIds.length})` }}</span>
              </Button>
            </div>

            <div
              v-if="batchError"
              data-testid="audit-batch-error"
              class="rounded-lg border border-rose-200 bg-rose-50/80 px-3 py-2 text-rose-700 dark:border-rose-900 dark:bg-rose-950/35 dark:text-rose-300"
            >
              {{ batchError }}
            </div>

            <div v-if="!missingItems.length" class="py-10 text-center text-muted-foreground">
              当前扫描范围内无缺失解析题目
            </div>

            <div v-else class="space-y-2">
              <div
                v-for="item in missingItems"
                :key="item.snapshot.id"
                class="flex items-start justify-between gap-2 rounded-xl border border-border bg-card p-3"
              >
                <label class="flex items-start gap-2.5 min-w-0 cursor-pointer">
                  <input
                    type="checkbox"
                    class="mt-0.5"
                    :data-testid="`audit-missing-check-${item.snapshot.id}`"
                    :checked="selectedMissingIds.includes(item.snapshot.id)"
                    :disabled="isMissingCheckboxDisabled(item.snapshot.id)"
                    @change="toggleMissingSelection(item.snapshot.id)"
                  />
                  <div class="min-w-0 space-y-1">
                    <div class="flex flex-wrap items-center gap-1.5">
                      <span class="font-mono font-semibold text-foreground">#{{ item.snapshot.id }}</span>
                      <span class="rounded bg-muted px-1.5 py-0.5 text-[10.5px]">
                        {{ subjectLabel(item.snapshot.subject) }} · {{ qTypeLabel(item.snapshot.qType) }}
                      </span>
                      <span class="rounded border border-border px-1.5 py-0.5 text-[10.5px] text-muted-foreground">
                        {{ item.snapshot.chapter || '未分章' }}
                      </span>
                      <span class="text-[10.5px] text-amber-700 dark:text-amber-300 tabular-nums">
                        当前解析 {{ item.currentAnalysisLength ?? 0 }} 字
                      </span>
                      <span
                        v-if="item.snapshot.hasFormatAnomaly"
                        class="rounded bg-rose-100 px-1.5 py-0.5 text-[10px] font-semibold text-rose-700 dark:bg-rose-950/60 dark:text-rose-300"
                      >
                        含格式异常
                      </span>
                    </div>
                    <p class="text-foreground line-clamp-2">{{ item.snapshot.title }}</p>
                  </div>
                </label>

                <Button
                  type="button"
                  size="sm"
                  variant="outline"
                  class="h-7 px-2 text-xs shrink-0"
                  :data-testid="`audit-missing-edit-${item.snapshot.id}`"
                  :disabled="savingBatch"
                  @click="emitEdit(item.snapshot.id, item.snapshot)"
                >
                  编辑
                </Button>
              </div>
            </div>
          </div>

          <!-- TAB 2: Duplicate Pairs -->
          <div v-else-if="activeTab === 'duplicates'" data-testid="audit-panel-duplicates" class="space-y-2.5">
            <div v-if="!duplicatePairs.length" class="py-10 text-center text-muted-foreground">
              未发现高相似度重复题目
            </div>

            <article
              v-for="(pair, idx) in duplicatePairs"
              :key="`${pair.questionA?.id}-${pair.questionB?.id}-${idx}`"
              :data-testid="`audit-dup-pair-${idx}`"
              class="rounded-xl border border-border bg-card p-3 space-y-2"
            >
              <div class="flex items-center justify-between gap-2">
                <div class="flex items-center gap-1.5">
                  <span class="rounded-full bg-rose-100 px-2 py-0.5 text-[11px] font-semibold text-rose-700 tabular-nums dark:bg-rose-950/60 dark:text-rose-300">
                    相似度 {{ formatSimilarity(pair.similarity) }}
                  </span>
                  <span class="rounded border border-border bg-muted px-1.5 py-0.5 text-[10.5px] text-muted-foreground">
                    {{ pair.matchType === 'EXACT' ? '完全同题' : '高相似文本' }}
                  </span>
                </div>
              </div>

              <div class="grid grid-cols-1 gap-2 sm:grid-cols-2">
                <div
                  v-for="q in [pair.questionA, pair.questionB].filter(Boolean)"
                  :key="q.id"
                  class="rounded-lg border border-border bg-muted/30 p-2.5 flex flex-col justify-between gap-2"
                >
                  <div class="space-y-1">
                    <div class="flex items-center justify-between gap-1 text-[11px]">
                      <span class="font-mono font-semibold text-foreground">#{{ q.id }}</span>
                      <span class="text-muted-foreground">{{ q.chapter || '未分章' }} · 答案 {{ q.answer || '—' }}</span>
                    </div>
                    <p class="text-foreground line-clamp-3">{{ q.title }}</p>
                  </div>
                  <div class="flex justify-end">
                    <Button
                      type="button"
                      size="sm"
                      variant="outline"
                      class="h-6 px-2 text-[11px]"
                      :data-testid="`audit-dup-edit-${q.id}`"
                      :disabled="savingBatch"
                      @click="emitEdit(q.id, q)"
                    >
                      编辑此题
                    </Button>
                  </div>
                </div>
              </div>
            </article>
          </div>

          <!-- TAB 3: Dirty Chapters -->
          <div v-else-if="activeTab === 'dirty'" data-testid="audit-panel-dirty" class="space-y-2">
            <div v-if="!dirtyItems.length" class="py-10 text-center text-muted-foreground">
              所有扫描题目章节命名规范
            </div>

            <div
              v-for="item in dirtyItems"
              :key="item.snapshot.id"
              class="flex items-start justify-between gap-2 rounded-xl border border-border bg-card p-3"
            >
              <div class="min-w-0 space-y-1">
                <div class="flex flex-wrap items-center gap-1.5">
                  <span class="font-mono font-semibold text-foreground">#{{ item.snapshot.id }}</span>
                  <span class="rounded bg-amber-100 px-1.5 py-0.5 text-[10.5px] text-amber-800 dark:bg-amber-950/60 dark:text-amber-300">
                    原章节：{{ item.currentChapter || '空' }}
                  </span>
                  <span class="text-muted-foreground">→</span>
                  <span class="rounded bg-emerald-100 px-1.5 py-0.5 text-[10.5px] font-medium text-emerald-800 dark:bg-emerald-950/60 dark:text-emerald-300">
                    建议：{{ item.suggestedChapter || '待归类' }}
                  </span>
                </div>
                <p class="text-foreground line-clamp-2">{{ item.snapshot.title }}</p>
                <p v-if="item.reason" class="text-[11px] text-muted-foreground">{{ item.reason }}</p>
              </div>
              <Button
                type="button"
                size="sm"
                variant="outline"
                class="h-7 px-2 text-xs shrink-0"
                :data-testid="`audit-dirty-edit-${item.snapshot.id}`"
                :disabled="savingBatch"
                @click="emitEdit(item.snapshot.id, item.snapshot)"
              >
                编辑
              </Button>
            </div>
          </div>

          <!-- TAB 4: Format Anomalies -->
          <div v-else-if="activeTab === 'format'" data-testid="audit-panel-format" class="space-y-2">
            <div v-if="!formatItems.length" class="py-10 text-center text-muted-foreground">
              未发现选项或答案格式异常题目
            </div>

            <div
              v-for="item in formatItems"
              :key="item.snapshot.id"
              class="flex items-start justify-between gap-2 rounded-xl border border-rose-200/80 bg-rose-50/30 p-3 dark:border-rose-900/60 dark:bg-rose-950/15"
            >
              <div class="min-w-0 space-y-1">
                <div class="flex flex-wrap items-center gap-1.5">
                  <span class="font-mono font-semibold text-foreground">#{{ item.snapshot.id }}</span>
                  <span class="rounded bg-muted px-1.5 py-0.5 text-[10.5px]">
                    {{ subjectLabel(item.snapshot.subject) }} · {{ qTypeLabel(item.snapshot.qType) }}
                  </span>
                  <span class="font-mono text-[11px] text-rose-700 dark:text-rose-300">
                    答案：{{ item.snapshot.answer || '空' }}
                  </span>
                </div>
                <p class="text-foreground line-clamp-2">{{ item.snapshot.title }}</p>
                <p class="text-[11px] font-medium text-rose-700 dark:text-rose-300">
                  异常原因：{{ item.reason || item.snapshot.formatAnomalyReason || '格式不合规' }}
                </p>
              </div>
              <Button
                type="button"
                size="sm"
                variant="outline"
                class="h-7 px-2 text-xs shrink-0"
                :data-testid="`audit-format-edit-${item.snapshot.id}`"
                :disabled="savingBatch"
                @click="emitEdit(item.snapshot.id, item.snapshot)"
              >
                去修复
              </Button>
            </div>
          </div>
        </template>
      </div>
    </SheetContent>
  </Sheet>
</template>

<script setup>
import { computed, onBeforeUnmount, onDeactivated, ref, watch } from 'vue'
import { Loader2, RefreshCw, Sparkles } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import { questionUpdate } from '@/api/biz'
import { questionAiAudit, questionAiBatchAnalysisDrafts } from '@/api/copilot'
import { Button } from '@/components/ui/button'
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetHeader,
  SheetTitle,
} from '@/components/ui/sheet'
import { Textarea } from '@/components/ui/textarea'

const MAX_BATCH_SIZE = 10

const SUBJECT_OPTIONS = [
  { key: 'ALL', value: null, label: '全部科目' },
  { key: '1', value: 1, label: '科目一' },
  { key: '4', value: 4, label: '科目四' },
]

const AUDIT_TABS = [
  { key: 'missing', label: '缺失解析' },
  { key: 'duplicates', label: '疑似重复' },
  { key: 'dirty', label: '脏章节' },
  { key: 'format', label: '格式异常' },
]

const props = defineProps({
  open: { type: Boolean, default: false },
  initialSubject: { type: Number, default: null },
})

const emit = defineEmits(['update:open', 'edit-question', 'batch-saved'])

const selectedSubject = ref(null)
const activeTab = ref('missing')
const loading = ref(false)
const error = ref('')
const audit = ref(null)

const selectedMissingIds = ref([])
const generatingDrafts = ref(false)
const batchError = ref('')
const batchDrafts = ref([])
const selectedDraftIds = ref([])
const savingBatch = ref(false)
const saveProgress = ref(0)

let auditSeq = 0
let batchSeq = 0
let saveSeq = 0
let disposed = false

const missingItems = computed(() =>
  Array.isArray(audit.value?.missingAnalysisItems) ? audit.value.missingAnalysisItems : [],
)
const duplicatePairs = computed(() =>
  Array.isArray(audit.value?.duplicatePairs) ? audit.value.duplicatePairs : [],
)
const dirtyItems = computed(() =>
  Array.isArray(audit.value?.dirtyChapterItems) ? audit.value.dirtyChapterItems : [],
)
const formatItems = computed(() =>
  Array.isArray(audit.value?.formatAnomalyItems) ? audit.value.formatAnomalyItems : [],
)

const checkedSaveableDrafts = computed(() =>
  batchDrafts.value.filter(
    (d) => !d.hasFormatAnomaly && selectedDraftIds.value.includes(d.questionId),
  ),
)

function tabCount(key) {
  if (!audit.value) return 0
  if (key === 'missing') return audit.value.missingAnalysisCount ?? missingItems.value.length
  if (key === 'duplicates') return audit.value.duplicatePairCount ?? duplicatePairs.value.length
  if (key === 'dirty') return audit.value.dirtyChapterCount ?? dirtyItems.value.length
  if (key === 'format') return audit.value.formatAnomalyCount ?? formatItems.value.length
  return 0
}

function subjectLabel(subject) {
  if (Number(subject) === 1) return '科目一'
  if (Number(subject) === 4) return '科目四'
  return '理论'
}

function qTypeLabel(qType) {
  return { 1: '单选', 2: '判断', 3: '多选' }[Number(qType)] || '未知'
}

function formatSimilarity(val) {
  const num = Number(val)
  if (!Number.isFinite(num)) return '—'
  return `${Math.round(num * 100)}%`
}

function healthScoreClass(score) {
  const n = Number(score || 0)
  if (n >= 85) return 'text-emerald-600 dark:text-emerald-400'
  if (n >= 60) return 'text-amber-600 dark:text-amber-400'
  return 'text-rose-600 dark:text-rose-400'
}

function isMissingCheckboxDisabled(id) {
  if (generatingDrafts.value || savingBatch.value) return true
  if (selectedMissingIds.value.includes(id)) return false
  return selectedMissingIds.value.length >= MAX_BATCH_SIZE
}

function toggleMissingSelection(id) {
  if (selectedMissingIds.value.includes(id)) {
    selectedMissingIds.value = selectedMissingIds.value.filter((x) => x !== id)
    return
  }
  if (selectedMissingIds.value.length >= MAX_BATCH_SIZE) return
  selectedMissingIds.value = [...selectedMissingIds.value, id]
}

function selectFirstTenMissing() {
  selectedMissingIds.value = missingItems.value
    .slice(0, MAX_BATCH_SIZE)
    .map((item) => item.snapshot?.id)
    .filter((id) => id != null)
}

function toggleDraftSelection(questionId) {
  if (selectedDraftIds.value.includes(questionId)) {
    selectedDraftIds.value = selectedDraftIds.value.filter((x) => x !== questionId)
  } else {
    selectedDraftIds.value = [...selectedDraftIds.value, questionId]
  }
}

function clearBatchDrafts() {
  batchSeq += 1
  batchDrafts.value = []
  selectedDraftIds.value = []
  batchError.value = ''
}

function selectSubject(subject) {
  selectedSubject.value = subject
  void runAudit()
}

async function runAudit() {
  const seq = ++auditSeq
  loading.value = true
  error.value = ''
  batchError.value = ''
  selectedMissingIds.value = []
  clearBatchDrafts()

  try {
    const payload = selectedSubject.value == null ? {} : { subject: selectedSubject.value }
    const res = await questionAiAudit(payload, { silentError: true })
    if (disposed || seq !== auditSeq || !props.open) return
    audit.value = res && typeof res === 'object' ? res : null
  } catch (err) {
    if (disposed || seq !== auditSeq || !props.open) return
    error.value = err?.displayMessage || err?.message || '题库体检请求失败，请稍后重试'
  } finally {
    if (!disposed && seq === auditSeq) {
      loading.value = false
    }
  }
}

async function generateBatchDrafts() {
  const ids = selectedMissingIds.value.slice(0, MAX_BATCH_SIZE)
  if (!ids.length || generatingDrafts.value || savingBatch.value) return
  const seq = ++batchSeq
  generatingDrafts.value = true
  batchError.value = ''

  try {
    const list = await questionAiBatchAnalysisDrafts({ questionIds: ids }, { silentError: true })
    if (disposed || seq !== batchSeq || !props.open) return
    const normalized = (Array.isArray(list) ? list : []).map((item) => ({
      ...item,
      hasFormatAnomaly: Boolean(item.hasFormatAnomaly || item.snapshot?.hasFormatAnomaly),
      formatAnomalyReason: item.formatAnomalyReason || item.snapshot?.formatAnomalyReason || '',
      editedAnalysis: item.suggestedAnalysis || '',
      adoptChapter: false,
      saveError: '',
    }))
    batchDrafts.value = normalized
    selectedDraftIds.value = normalized
      .filter((d) => !d.hasFormatAnomaly)
      .map((d) => d.questionId)
  } catch (err) {
    if (disposed || seq !== batchSeq || !props.open) return
    batchError.value = err?.displayMessage || err?.message || '批量生成解析草稿失败，请稍后重试'
  } finally {
    if (!disposed && seq === batchSeq) {
      generatingDrafts.value = false
    }
  }
}

function buildUpdatePayload(draft) {
  const snap = draft.snapshot || {}
  const targetChapter =
    draft.adoptChapter && draft.suggestedChapter
      ? String(draft.suggestedChapter).slice(0, 64)
      : snap.chapter ?? null

  return {
    id: snap.id ?? draft.questionId,
    subject: snap.subject,
    qType: snap.qType ?? snap.qtype,
    title: snap.title,
    optionA: snap.optionA ?? null,
    optionB: snap.optionB ?? null,
    optionC: snap.optionC ?? null,
    optionD: snap.optionD ?? null,
    answer: snap.answer,
    analysis: String(draft.editedAnalysis || '').trim(),
    chapter: targetChapter,
    imageUrl: snap.imageUrl ?? null,
  }
}

async function saveSelectedDrafts() {
  const targets = [...checkedSaveableDrafts.value]
  if (!targets.length || savingBatch.value) return

  const mySaveSeq = ++saveSeq
  savingBatch.value = true
  saveProgress.value = 0
  const succeededIds = new Set()
  const resolvedMissingIds = new Set()
  let failedCount = 0

  for (const draft of targets) {
    if (disposed || mySaveSeq !== saveSeq) break
    const payload = buildUpdatePayload(draft)
    if (!payload.analysis) {
      draft.saveError = '解析内容不能为空'
      failedCount += 1
      saveProgress.value += 1
      continue
    }
    draft.saveError = ''
    try {
      await questionUpdate(payload.id, payload)
      succeededIds.add(draft.questionId)
      if (payload.analysis.length >= 10) {
        resolvedMissingIds.add(draft.questionId)
      }
    } catch (err) {
      draft.saveError = err?.displayMessage || err?.message || '保存失败，请检查题目内容后重试'
      failedCount += 1
    } finally {
      if (!disposed && mySaveSeq === saveSeq) {
        saveProgress.value += 1
      }
    }
  }

  if (disposed || mySaveSeq !== saveSeq) {
    if (!disposed && succeededIds.size > 0) {
      emit('batch-saved', { savedCount: succeededIds.size, failedCount })
    }
    return
  }

  if (succeededIds.size > 0) {
    batchDrafts.value = batchDrafts.value.filter((d) => !succeededIds.has(d.questionId))
    selectedDraftIds.value = selectedDraftIds.value.filter((id) => !succeededIds.has(id))
    selectedMissingIds.value = selectedMissingIds.value.filter((id) => !succeededIds.has(id))
    if (resolvedMissingIds.size > 0 && audit.value && Array.isArray(audit.value.missingAnalysisItems)) {
      audit.value.missingAnalysisItems = audit.value.missingAnalysisItems.filter(
        (item) => !resolvedMissingIds.has(item.snapshot?.id),
      )
      audit.value.missingAnalysisCount = Math.max(
        0,
        Number(audit.value.missingAnalysisCount || 0) - resolvedMissingIds.size,
      )
    }
    emit('batch-saved', { savedCount: succeededIds.size, failedCount })
  }

  savingBatch.value = false

  if (succeededIds.size > 0 && failedCount === 0) {
    ElMessage.success?.(`已成功保存 ${succeededIds.size} 道题目的解析`)
  } else if (succeededIds.size > 0 && failedCount > 0) {
    ElMessage.warning?.(`成功保存 ${succeededIds.size} 题，${failedCount} 题保存失败（已保留勾选与原因）`)
  } else if (failedCount > 0) {
    ElMessage.error?.(`${failedCount} 题保存失败，请查看单题错误原因`)
  }
}

function emitEdit(id, snapshot) {
  if (id == null || savingBatch.value) return
  emit('edit-question', { id, snapshot: snapshot || null })
}

function handleOpenChange(nextOpen) {
  if (!nextOpen && savingBatch.value) {
    ElMessage.warning?.('正在保存解析草稿，请等待当前保存完成')
    return
  }
  emit('update:open', Boolean(nextOpen))
}

watch(
  () => props.open,
  (isOpen) => {
    if (!isOpen) {
      auditSeq += 1
      batchSeq += 1
      saveSeq += 1
      loading.value = false
      generatingDrafts.value = false
      savingBatch.value = false
      return
    }
    selectedSubject.value =
      props.initialSubject === 1 || props.initialSubject === 4 ? props.initialSubject : null
    activeTab.value = 'missing'
    void runAudit()
  },
)

onDeactivated(() => {
  auditSeq += 1
  batchSeq += 1
  saveSeq += 1
  loading.value = false
  generatingDrafts.value = false
  savingBatch.value = false
})

onBeforeUnmount(() => {
  disposed = true
  auditSeq += 1
  batchSeq += 1
  saveSeq += 1
})

defineExpose({ runAudit, audit, selectedMissingIds, batchDrafts, saveSelectedDrafts })
</script>

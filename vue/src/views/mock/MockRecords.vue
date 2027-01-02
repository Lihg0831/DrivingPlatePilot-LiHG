<template>
  <div class="space-y-6">
    <WsPageHeader
      title="模拟考试记录"
      :description="pageDescription"
      :badge="store.isCoach ? '带教记录' : '个人记录'"
    >
      <template #actions>
        <Button
          v-if="!store.isCoach"
          type="button"
          size="sm"
          data-testid="mock-records-go-exam"
          @click="router.push('/app/mock-exam')"
        >
          <GraduationCap class="size-3.5" aria-hidden="true" />
          <span>去模拟考试</span>
        </Button>
      </template>
    </WsPageHeader>

    <section aria-label="本页模考统计概览" class="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
      <WsStatCard
        label="本页考试次数"
        :value="pageCount"
        :hint="`全部共 ${table.total} 条记录`"
        tone="primary"
        :loading="loading && table.records.length === 0"
      >
        <template #icon>
          <ClipboardCheck class="size-4" aria-hidden="true" />
        </template>
      </WsStatCard>

      <WsStatCard
        label="及格率"
        :value="passRateText"
        :hint="`本页及格 ${passedCount} 次（≥90分）`"
        tone="success"
        :loading="loading && table.records.length === 0"
      >
        <template #icon>
          <CheckCircle2 class="size-4" aria-hidden="true" />
        </template>
      </WsStatCard>

      <WsStatCard
        label="最高分"
        :value="maxScoreText"
        hint="本页最好成绩"
        tone="warning"
        :loading="loading && table.records.length === 0"
      >
        <template #icon>
          <Trophy class="size-4" aria-hidden="true" />
        </template>
      </WsStatCard>

      <WsStatCard
        label="平均分"
        :value="avgScoreText"
        hint="本页平均成绩"
        tone="default"
        :loading="loading && table.records.length === 0"
      >
        <template #icon>
          <BarChart3 class="size-4" aria-hidden="true" />
        </template>
      </WsStatCard>
    </section>

    <WsFilterBar>
      <div class="flex flex-wrap items-center gap-2">
        <span class="text-xs font-medium text-muted-foreground">按科目筛选</span>
        <div role="group" aria-label="按考试科目筛选" class="flex flex-wrap items-center gap-1.5">
          <Button
            v-for="item in SUBJECT_FILTERS"
            :key="item.testId"
            type="button"
            size="sm"
            :variant="query.subject === item.value ? 'default' : 'outline'"
            :aria-pressed="query.subject === item.value"
            :data-testid="item.testId"
            :disabled="loading"
            @click="selectSubject(item.value)"
          >
            {{ item.label }}
          </Button>
        </div>
      </div>

      <template #actions>
        <Button
          type="button"
          variant="outline"
          size="sm"
          :disabled="loading || refreshing"
          @click="load()"
        >
          <RefreshCw class="size-3.5" :class="{ 'animate-spin': loading || refreshing }" aria-hidden="true" />
          <span>刷新</span>
        </Button>
      </template>
    </WsFilterBar>

    <WsErrorBanner
      v-if="error"
      :message="error"
      :loading="loading"
      test-id="mock-records-error"
      retry-test-id="mock-records-retry"
      @retry="load()"
    />

    <WsDataTable
      data-testid="mock-records-table"
      aria-label="模拟考试记录表"
      min-width="680px"
      :loading="loading && table.records.length === 0"
      :empty="!loading && !error && table.records.length === 0"
      empty-title="暂无模拟考试记录"
      :empty-description="store.isCoach ? '名下学员完成理论模拟考试后将自动展示成绩明细。' : '完成一次科目一或科目四模拟考试后，成绩与用时将自动归档在此。'"
    >
      <template #empty>
        <WsEmptyState
          title="暂无模拟考试记录"
          :description="store.isCoach ? '名下学员完成理论模拟考试后将自动展示成绩明细。' : '完成一次科目一或科目四模拟考试后，成绩与用时将自动归档在此。'"
        >
          <template v-if="!store.isCoach" #action>
            <Button
              type="button"
              size="sm"
              data-testid="mock-records-empty-go-exam"
              @click="router.push('/app/mock-exam')"
            >
              去模拟考试
            </Button>
          </template>
        </WsEmptyState>
      </template>

      <template #header>
        <TableRow>
          <TableHead class="w-14">#</TableHead>
          <TableHead v-if="store.isCoach" class="min-w-28">学员</TableHead>
          <TableHead class="w-24">科目</TableHead>
          <TableHead class="w-24">得分</TableHead>
          <TableHead class="w-24">结果</TableHead>
          <TableHead class="w-24">正确数</TableHead>
          <TableHead class="w-24">总题数</TableHead>
          <TableHead class="w-28">用时</TableHead>
          <TableHead class="w-40">考试时间</TableHead>
          <TableHead class="w-24 text-right ws-sticky-action">复盘</TableHead>
        </TableRow>
      </template>

      <TableRow v-for="(row, index) in table.records" :key="row.id ?? index">
        <TableCell class="font-mono text-xs text-muted-foreground tabular-nums whitespace-nowrap">
          {{ (query.current - 1) * query.size + index + 1 }}
        </TableCell>
        <TableCell v-if="store.isCoach" class="font-medium text-foreground whitespace-nowrap">
          {{ row.studentNickname || '—' }}
        </TableCell>
        <TableCell class="whitespace-nowrap">
          <WsStatusBadge :value="row.subject" kind="subject" />
        </TableCell>
        <TableCell class="font-semibold text-foreground tabular-nums whitespace-nowrap">
          {{ row.score ?? '—' }}
        </TableCell>
        <TableCell class="whitespace-nowrap">
          <WsStatusBadge :value="isRecordPassed(row)" kind="pass" />
        </TableCell>
        <TableCell class="text-muted-foreground tabular-nums whitespace-nowrap">
          {{ row.correctCount ?? '—' }}
        </TableCell>
        <TableCell class="text-muted-foreground tabular-nums whitespace-nowrap">
          {{ row.totalCount ?? '—' }}
        </TableCell>
        <TableCell class="text-muted-foreground tabular-nums whitespace-nowrap">
          {{ formatDuration(row.durationSec) }}
        </TableCell>
        <TableCell class="text-xs text-muted-foreground tabular-nums whitespace-nowrap">
          {{ row.createTime || '—' }}
        </TableCell>
        <TableCell class="text-right ws-sticky-action whitespace-nowrap">
          <Button
            type="button"
            variant="ghost"
            size="sm"
            class="h-7 px-2 text-xs text-primary hover:bg-primary/10 hover:text-primary"
            :data-testid="`mock-record-review-${row.id ?? index}`"
            @click="openReviewDialog(row)"
          >
            查看复盘
          </Button>
        </TableCell>
      </TableRow>

      <template #footer>
        <WsPagination
          v-model:current="query.current"
          :size="query.size"
          :total="table.total"
          :disabled="loading"
          @change="load()"
        />
      </template>
    </WsDataTable>

    <Dialog :open="Boolean(reviewRow)" @update:open="(val) => { if (!val) reviewRow = null }">
      <DialogContent class="max-w-[92vw] sm:max-w-2xl max-h-[85vh] flex flex-col overflow-hidden p-0 gap-0" data-testid="mock-record-review-dialog">
        <DialogHeader class="shrink-0 px-6 pt-5 pb-3 border-b border-border">
          <DialogTitle>模拟考试复盘详情</DialogTitle>
          <DialogDescription>
            {{ reviewRow ? `${Number(reviewRow.subject) === 4 ? '科目四' : '科目一'} · 得分 ${reviewRow.score ?? 0} 分 · ${reviewRow.correctCount ?? 0}/${reviewRow.totalCount ?? 0} 题 · 用时 ${formatDuration(reviewRow.durationSec)}` : '' }}
          </DialogDescription>
        </DialogHeader>
        <div v-if="reviewRow" class="flex-1 min-h-0 overflow-y-auto px-6 py-4 space-y-3">
          <div class="flex flex-wrap items-center justify-between gap-2 text-xs">
            <div class="flex items-center gap-1.5">
              <Button
                type="button"
                size="sm"
                :variant="reviewOnlyWrong ? 'outline' : 'default'"
                @click="reviewOnlyWrong = false"
              >
                全部（{{ parsedReviewDetails.length }}）
              </Button>
              <Button
                type="button"
                size="sm"
                :variant="reviewOnlyWrong ? 'default' : 'outline'"
                @click="reviewOnlyWrong = true"
              >
                仅看错题（{{ wrongReviewDetails.length }}）
              </Button>
            </div>
            <div v-if="!store.isCoach" class="flex items-center gap-1.5">
              <Button
                type="button"
                size="sm"
                variant="outline"
                @click="goWrongBookForReview"
              >
                前往错题本
              </Button>
              <Button
                type="button"
                size="sm"
                @click="goSmartDrillForReview"
              >
                AI 靶向巩固
              </Button>
            </div>
          </div>

          <div v-if="!displayedReviewDetails.length" class="rounded-lg border border-dashed border-border p-6 text-center text-xs text-muted-foreground">
            {{ parsedReviewDetails.length ? '太棒了，本场考试没有错题！' : '该历史记录未包含逐题明细快照。' }}
          </div>

          <article
            v-for="(item, idx) in displayedReviewDetails"
            :key="item.questionId ?? idx"
            class="rounded-xl border p-3.5 text-xs space-y-1.5"
            :class="item.correct === false
              ? 'border-rose-200 bg-rose-50/40 dark:border-rose-900/60 dark:bg-rose-950/20'
              : 'border-emerald-200 bg-emerald-50/35 dark:border-emerald-900/60 dark:bg-emerald-950/20'"
          >
            <div class="flex items-start justify-between gap-2">
              <p class="font-semibold text-sm text-foreground leading-snug">
                {{ idx + 1 }}. {{ item.title || `题目 #${item.questionId || idx + 1}` }}
              </p>
              <span
                class="shrink-0 rounded-full px-2 py-0.5 text-[11px] font-semibold"
                :class="item.correct === false ? 'bg-rose-100 text-rose-700' : 'bg-emerald-100 text-emerald-700'"
              >
                {{ item.correct === false ? '答错' : '答对' }}
              </span>
            </div>
            <div class="flex flex-wrap gap-3 text-muted-foreground">
              <span>作答：<strong class="text-foreground">{{ item.userAnswer || '未作答' }}</strong></span>
              <span>正确答案：<strong class="text-emerald-700 dark:text-emerald-300">{{ item.correctAnswer || '—' }}</strong></span>
              <span v-if="item.chapter">章节：{{ item.chapter }}</span>
            </div>
            <p v-if="item.analysis" class="text-muted-foreground leading-relaxed">
              解析：{{ item.analysis }}
            </p>
          </article>
        </div>
        <DialogFooter class="shrink-0 border-t border-border px-6 py-3">
          <Button type="button" variant="outline" @click="reviewRow = null">关闭</Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  </div>
</template>

<script setup>
import { computed, onActivated, onMounted, onUnmounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { BarChart3, CheckCircle2, ClipboardCheck, GraduationCap, RefreshCw, Trophy } from 'lucide-vue-next'
import { mockRecords } from '@/api/biz'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { TableCell, TableHead, TableRow } from '@/components/ui/table'
import {
  WsDataTable,
  WsEmptyState,
  WsErrorBanner,
  WsFilterBar,
  WsPageHeader,
  WsPagination,
  WsStatCard,
  WsStatusBadge,
} from '@/components/workspace'
import { useUserStore } from '@/stores/user'

defineOptions({ name: 'WsMockRecords' })

const SUBJECT_FILTERS = [
  { value: undefined, label: '全部', testId: 'mock-records-subject-all' },
  { value: 1, label: '科目一', testId: 'mock-records-subject-1' },
  { value: 4, label: '科目四', testId: 'mock-records-subject-4' },
]

const store = useUserStore()
const router = useRouter()

const loading = ref(false)
const refreshing = ref(false)
const error = ref('')
const query = reactive({ current: 1, size: 10, subject: undefined })
const table = reactive({ records: [], total: 0 })
const reviewRow = ref(null)
const reviewOnlyWrong = ref(false)

const parsedReviewDetails = computed(() => {
  const raw = reviewRow.value?.detailJson
  if (!raw) return []
  let arr = []
  if (Array.isArray(raw)) {
    arr = raw
  } else {
    try {
      const parsed = JSON.parse(String(raw))
      arr = Array.isArray(parsed) ? parsed : []
    } catch {
      arr = []
    }
  }
  return arr.map((item) => {
    if (!item || typeof item !== 'object') return item
    const correctVal = typeof item.correct === 'boolean'
      ? item.correct
      : (typeof item.right === 'boolean' ? item.right : (typeof item.isCorrect === 'boolean' ? item.isCorrect : null))
    return {
      ...item,
      questionId: item.questionId ?? item.question_id ?? item.qid ?? null,
      userAnswer: item.userAnswer ?? item.user_answer ?? item.answer ?? '',
      correctAnswer: item.correctAnswer ?? item.correct_answer ?? '',
      correct: correctVal,
    }
  })
})
const wrongReviewDetails = computed(() => parsedReviewDetails.value.filter((item) => item?.correct === false))
const displayedReviewDetails = computed(() => (reviewOnlyWrong.value ? wrongReviewDetails.value : parsedReviewDetails.value))

function openReviewDialog(row) {
  reviewRow.value = row
  reviewOnlyWrong.value = wrongReviewDetails.value.length > 0
}

function goWrongBookForReview() {
  const subject = Number(reviewRow.value?.subject) === 4 ? 4 : 1
  reviewRow.value = null
  router.push({ path: '/app/wrong-book', query: { subject: String(subject) } })
}

function goSmartDrillForReview() {
  const subject = Number(reviewRow.value?.subject) === 4 ? 4 : 1
  reviewRow.value = null
  router.push({ path: '/app/mock-exam', query: { mode: 'smart-drill', subject: String(subject), count: '15' } })
}

let latestLoadId = 0
let hasLoadedOnce = false
let disposed = false

const pageDescription = computed(() =>
  store.isCoach
    ? '查看名下学员的理论模拟考试成绩、及格分布与答题耗时。'
    : '追踪个人科目一与科目四历次模拟考试成绩、及格率与答题节奏。',
)

const pageCount = computed(() => table.records.length)

function isRecordPassed(row) {
  if (typeof row?.passed === 'boolean') return row.passed
  return Number(row?.score) >= 90
}

const passedCount = computed(() => table.records.filter(isRecordPassed).length)

const passRateText = computed(() => {
  if (!table.records.length) return '—'
  return `${Math.round((passedCount.value / table.records.length) * 100)}%`
})

const validScores = computed(() =>
  table.records
    .filter((item) => item?.score !== null && item?.score !== undefined && item?.score !== '')
    .map((item) => Number(item.score))
    .filter((score) => Number.isFinite(score)),
)

const maxScoreText = computed(() => {
  if (!validScores.value.length) return '—'
  return `${Math.max(...validScores.value)} 分`
})

const avgScoreText = computed(() => {
  if (!validScores.value.length) return '—'
  const total = validScores.value.reduce((acc, score) => acc + score, 0)
  const avg = Number((total / validScores.value.length).toFixed(2))
  return `${avg} 分`
})

function formatDuration(durationSec) {
  if (durationSec === null || durationSec === undefined || durationSec === '') return '—'
  const totalSec = Math.max(0, Math.floor(Number(durationSec)))
  if (!Number.isFinite(totalSec)) return '—'
  if (totalSec < 60) return `${totalSec}秒`
  const mins = Math.floor(totalSec / 60)
  const secs = totalSec % 60
  return `${mins}分${String(secs).padStart(2, '0')}秒`
}

function selectSubject(subject) {
  if (query.subject === subject) return
  query.subject = subject
  query.current = 1
  load()
}

async function load({ background = false } = {}) {
  if (disposed) return
  const loadId = ++latestLoadId
  if (background) {
    refreshing.value = true
  } else {
    loading.value = true
    error.value = ''
  }
  try {
    const res = await mockRecords({ ...query })
    if (!disposed && loadId === latestLoadId) {
      table.records = Array.isArray(res?.records) ? res.records : []
      table.total = Number(res?.total || 0)
      hasLoadedOnce = true
      error.value = ''
    }
  } catch (e) {
    if (!disposed && loadId === latestLoadId && !background) {
      error.value = e?.message || '模拟考试记录加载失败，请重试'
    }
  } finally {
    if (!disposed && loadId === latestLoadId) {
      loading.value = false
      refreshing.value = false
    }
  }
}

onMounted(() => {
  load()
})

onActivated(() => {
  if (!disposed && hasLoadedOnce && !error.value) {
    void load({ background: true })
  }
})

onUnmounted(() => {
  disposed = true
})
</script>

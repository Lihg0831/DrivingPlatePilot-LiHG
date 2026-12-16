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
      min-width="760px"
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
          <TableHead v-if="store.isCoach" class="min-w-28">学员</TableHead>
          <TableHead class="w-14">#</TableHead>
          <TableHead class="w-24">科目</TableHead>
          <TableHead class="w-24">得分</TableHead>
          <TableHead class="w-24">结果</TableHead>
          <TableHead class="w-24">正确数</TableHead>
          <TableHead class="w-24">总题数</TableHead>
          <TableHead class="w-28">用时</TableHead>
          <TableHead class="w-44">考试时间</TableHead>
        </TableRow>
      </template>

      <TableRow v-for="(row, index) in table.records" :key="row.id ?? index">
        <TableCell v-if="store.isCoach" class="font-medium text-foreground">
          {{ row.studentNickname || '—' }}
        </TableCell>
        <TableCell class="font-mono text-xs text-muted-foreground tabular-nums">
          {{ (query.current - 1) * query.size + index + 1 }}
        </TableCell>
        <TableCell>
          <WsStatusBadge :value="row.subject" kind="subject" />
        </TableCell>
        <TableCell class="font-semibold text-foreground tabular-nums">
          {{ row.score ?? '—' }}
        </TableCell>
        <TableCell>
          <WsStatusBadge :value="isRecordPassed(row)" kind="pass" />
        </TableCell>
        <TableCell class="text-muted-foreground tabular-nums">
          {{ row.correctCount ?? '—' }}
        </TableCell>
        <TableCell class="text-muted-foreground tabular-nums">
          {{ row.totalCount ?? '—' }}
        </TableCell>
        <TableCell class="text-muted-foreground tabular-nums">
          {{ formatDuration(row.durationSec) }}
        </TableCell>
        <TableCell class="text-xs text-muted-foreground tabular-nums">
          {{ row.createTime || '—' }}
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
  </div>
</template>

<script setup>
import { computed, onActivated, onMounted, onUnmounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { BarChart3, CheckCircle2, ClipboardCheck, GraduationCap, RefreshCw, Trophy } from 'lucide-vue-next'
import { mockRecords } from '@/api/biz'
import { Button } from '@/components/ui/button'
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
  const avg = Number((total / validScores.value.length).toFixed(1))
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

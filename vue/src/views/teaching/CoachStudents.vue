<template>
  <div class="space-y-6">
    <WsPageHeader
      title="我的学员"
      description="查看名下绑定学员的学车阶段、近期练车预约与培训学时进展。"
      badge="教练带教"
    >
      <template #actions>
        <RoleAgentShortcut
          v-if="store.isCoach"
          :suggestion="{ analysisType: 'STUDENT_RISK_REVIEW', periodDays: 365, label: '智能分析' }"
        />

        <Button
          type="button"
          variant="outline"
          size="sm"
          data-testid="coach-students-refresh"
          :data-loading="String(loading)"
          @click="load()"
        >
          <RefreshCw
            class="size-3.5"
            :class="{ 'animate-spin': loading || refreshing }"
            aria-hidden="true"
          />
          <span>刷新</span>
        </Button>
      </template>
    </WsPageHeader>

    <section
      aria-label="名下学员分布概览"
      class="grid grid-cols-1 gap-4 sm:grid-cols-3"
    >
      <WsStatCard
        label="名下学员总数"
        :value="list.length"
        :hint="hasActiveFilter ? `当前筛选命中 ${filteredList.length} 人` : '名下在册绑定学员'"
        tone="primary"
        :loading="loading && list.length === 0"
      >
        <template #icon>
          <Users class="size-4" aria-hidden="true" />
        </template>
      </WsStatCard>

      <WsStatCard
        label="科一·科四理论备考"
        :value="theoryStageCount"
        hint="处于科目一或科目四阶段"
        tone="warning"
        :loading="loading && list.length === 0"
      >
        <template #icon>
          <BookOpenCheck class="size-4" aria-hidden="true" />
        </template>
      </WsStatCard>

      <WsStatCard
        label="科二·科三实操训练"
        :value="practiceStageCount"
        :hint="`已结业 ${graduatedStageCount} 人`"
        tone="success"
        :loading="loading && list.length === 0"
      >
        <template #icon>
          <CarFront class="size-4" aria-hidden="true" />
        </template>
      </WsStatCard>
    </section>

    <section
      data-testid="coach-review-insight-panel"
      aria-label="我的教学口碑 AI 洞察"
      class="rounded-xl border border-border bg-card p-4 shadow-xs"
    >
      <div class="flex flex-wrap items-center justify-between gap-3">
        <div class="flex min-w-0 flex-wrap items-center gap-2">
          <span class="flex size-7 shrink-0 items-center justify-center rounded-md bg-blue-50 text-blue-700 dark:bg-blue-950/70 dark:text-blue-300">
            <Sparkles class="size-4" aria-hidden="true" />
          </span>
          <h2 class="text-sm font-semibold text-foreground">我的教学口碑 AI 洞察</h2>
          <span
            v-if="coachPrimaryInsight?.status === 'READY' && coachPrimaryInsight.reviewCount > 0"
            class="text-xs text-muted-foreground tabular-nums"
          >
            {{ coachPrimaryInsight.reviewCount }} 条评价 · 均分 {{ formatCoachInsightStars(coachPrimaryInsight.avgStars) }}★
          </span>
          <span
            v-else-if="!insightLoading"
            class="text-xs text-muted-foreground"
          >
            暂无足够学员评价
          </span>
          <div v-if="coachCompactPros.length" class="flex flex-wrap items-center gap-1">
            <span
              v-for="tag in coachCompactPros"
              :key="tag"
              class="rounded-full border border-emerald-200 bg-emerald-50 px-2 py-0.5 text-[11px] font-medium text-emerald-700 dark:border-emerald-800 dark:bg-emerald-950/50 dark:text-emerald-300"
            >{{ tag }}</span>
          </div>
        </div>

        <button
          type="button"
          data-testid="coach-insight-toggle"
          class="inline-flex h-7 items-center gap-1 rounded-md border border-border bg-background px-2.5 text-xs font-medium text-foreground transition-colors hover:bg-accent"
          :aria-expanded="String(insightExpanded)"
          @click="insightExpanded = !insightExpanded"
        >
          <span>{{ insightExpanded ? '收起详情' : '展开 5 维详情' }}</span>
          <ChevronDown
            class="size-3.5 transition-transform"
            :class="{ 'rotate-180': insightExpanded }"
            aria-hidden="true"
          />
        </button>
      </div>

      <div v-if="insightExpanded" class="mt-4 border-t border-border/70 pt-4">
        <ReviewInsightCard
          :insight="coachPrimaryInsight"
          :loading="insightLoading"
          :error="insightError"
          mode="full"
          title="本人带教 5 维口碑"
          :refreshable="true"
          :refreshing="insightRefreshing"
          :cooldown-seconds="insightCooldown"
          embedded
          @refresh="handleRefreshInsight"
        />
      </div>
    </section>

    <WsFilterBar>
      <div role="group" aria-label="按学车阶段筛选" class="flex flex-wrap items-center gap-1.5">
        <Button
          v-for="item in STAGE_FILTERS"
          :key="item.testId"
          type="button"
          size="sm"
          :variant="selectedStage === item.value ? 'default' : 'outline'"
          :aria-pressed="selectedStage === item.value"
          :data-testid="item.testId"
          @click="selectStage(item.value)"
        >
          {{ item.label }}
        </Button>
      </div>

      <template #actions>
        <div class="flex flex-wrap items-center gap-2">
          <div class="relative">
            <Search
              class="pointer-events-none absolute top-1/2 left-2.5 size-3.5 -translate-y-1/2 text-muted-foreground"
              aria-hidden="true"
            />
            <Input
              v-model="keyword"
              data-testid="coach-students-search"
              aria-label="按姓名、账号或手机搜索"
              placeholder="搜索姓名 / 账号 / 手机..."
              class="h-8 w-44 pl-8 sm:w-56"
            />
          </div>
          <Button
            v-if="hasActiveFilter"
            type="button"
            variant="ghost"
            size="sm"
            data-testid="coach-students-reset"
            @click="resetFilters"
          >
            重置
          </Button>
        </div>
      </template>
    </WsFilterBar>

    <WsErrorBanner
      v-if="error"
      :message="error"
      :loading="loading"
      test-id="coach-students-error"
      retry-test-id="coach-students-retry"
      @retry="load()"
    />

    <WsDataTable
      data-testid="coach-students-table"
      aria-label="我的学员列表"
      min-width="720px"
      :loading="loading"
      :empty="!loading && filteredList.length === 0"
      :empty-title="hasActiveFilter && list.length > 0 ? '暂无匹配学员' : '暂无绑定学员'"
      :empty-description="hasActiveFilter && list.length > 0 ? '可清空搜索关键字或切换学车阶段筛选条件。' : '当前名下暂无绑定学员，请联系驾校分配后再刷新查看。'"
    >
      <template #header>
        <TableRow>
          <TableHead class="w-10">#</TableHead>
          <TableHead class="min-w-28">学员姓名</TableHead>
          <TableHead class="min-w-36">联系方式</TableHead>
          <TableHead class="w-24">学车阶段</TableHead>
          <TableHead class="min-w-44">预约与培训次数</TableHead>
          <TableHead class="w-20 text-right ws-sticky-action">操作</TableHead>
        </TableRow>
      </template>

      <TableRow v-for="(row, index) in filteredList" :key="row.studentId ?? row.nickname ?? index">
        <TableCell class="font-mono text-xs text-muted-foreground tabular-nums">
          {{ index + 1 }}
        </TableCell>
        <TableCell>
          <div class="flex flex-col">
            <span class="font-medium text-foreground">{{ row.nickname || '—' }}</span>
            <span v-if="row.username && row.username !== row.nickname" class="font-mono text-xs text-muted-foreground">
              {{ row.username }}
            </span>
          </div>
        </TableCell>
        <TableCell>
          <div class="flex flex-col text-xs leading-5">
            <span class="text-foreground tabular-nums">{{ row.phone || '—' }}</span>
            <span v-if="row.email" class="max-w-48 truncate text-muted-foreground" :title="row.email">
              {{ row.email }}
            </span>
          </div>
        </TableCell>
        <TableCell>
          <WsStatusBadge :value="row.learningStage || 1" kind="stage" />
        </TableCell>
        <TableCell>
          <div class="flex flex-wrap items-center gap-1.5 tabular-nums">
            <Badge variant="outline" class="text-xs font-normal">
              待练 {{ row.appointmentBooked ?? 0 }}
            </Badge>
            <Badge variant="outline" class="text-xs font-normal">
              签到 {{ row.appointmentCheckedIn ?? 0 }}
            </Badge>
            <Badge variant="outline" class="text-xs font-normal">
              完成 {{ row.appointmentCompleted ?? 0 }}
            </Badge>
            <Badge variant="secondary" class="text-xs font-medium">
              培训 {{ row.trainingCount ?? 0 }} 次
            </Badge>
          </div>
        </TableCell>
        <TableCell class="text-right ws-sticky-action">
          <Button
            type="button"
            variant="ghost"
            size="sm"
            class="h-7 px-2 text-xs text-primary hover:bg-primary/10 hover:text-primary"
            :data-testid="`student-detail-${row.studentId ?? index}`"
            @click="openDetail(row)"
          >
            详情
          </Button>
        </TableCell>
      </TableRow>
    </WsDataTable>

    <Sheet v-model:open="detailDlg">
      <SheetContent side="right" class="w-full overflow-y-auto px-6 py-6 sm:max-w-xl">
        <SheetHeader class="px-0 pt-0">
          <div class="flex flex-wrap items-center gap-2 pr-6">
            <SheetTitle>{{ detailTitle }}</SheetTitle>
            <WsStatusBadge v-if="current" :value="current.learningStage || 1" kind="stage" />
          </div>
          <SheetDescription>
            学员基础资料、练车预约状态及近期培训签到详情。
          </SheetDescription>
        </SheetHeader>

        <div v-if="current" class="space-y-5 pt-2">
          <section class="grid grid-cols-1 gap-3 rounded-lg border border-border bg-muted/30 p-4 sm:grid-cols-2">
            <div class="space-y-0.5">
              <p class="text-xs text-muted-foreground">手机号</p>
              <p class="text-sm font-medium text-foreground tabular-nums">{{ current.phone || '—' }}</p>
            </div>
            <div class="space-y-0.5">
              <p class="text-xs text-muted-foreground">邮箱</p>
              <p class="text-sm font-medium text-foreground break-all">{{ current.email || '—' }}</p>
            </div>
          </section>

          <section
            v-if="current.studentId != null"
            class="space-y-2.5 rounded-lg border border-border bg-card p-4"
            aria-label="调整学车阶段"
          >
            <div class="flex flex-wrap items-center justify-between gap-2">
              <h3 class="text-sm font-semibold text-foreground">学车阶段调整</h3>
              <Button
                type="button"
                size="sm"
                class="h-7 px-3 text-xs"
                data-testid="coach-stage-save-btn"
                :disabled="stageSaving || editingStage === Number(current.learningStage || 1)"
                @click="saveStage"
              >
                <Loader2 v-if="stageSaving" class="size-3.5 animate-spin" aria-hidden="true" />
                <span>{{ stageSaving ? '保存中...' : '保存阶段' }}</span>
              </Button>
            </div>
            <div role="group" aria-label="选择学车阶段" class="flex flex-wrap items-center gap-1.5">
              <Button
                v-for="item in EDITABLE_STAGES"
                :key="item.value"
                type="button"
                size="sm"
                :variant="editingStage === item.value ? 'default' : 'outline'"
                :aria-pressed="editingStage === item.value"
                :data-testid="`coach-stage-option-${item.value}`"
                :disabled="stageSaving"
                @click="editingStage = item.value"
              >
                {{ item.label }}
              </Button>
            </div>
          </section>

          <section class="grid grid-cols-2 gap-2.5 sm:grid-cols-4">
            <div class="rounded-lg border border-border bg-card px-3 py-2.5 text-center">
              <p class="text-xs text-muted-foreground">待练预约</p>
              <p class="mt-0.5 text-lg font-semibold text-foreground tabular-nums">{{ current.appointmentBooked ?? 0 }}</p>
            </div>
            <div class="rounded-lg border border-border bg-card px-3 py-2.5 text-center">
              <p class="text-xs text-muted-foreground">已签到</p>
              <p class="mt-0.5 text-lg font-semibold text-foreground tabular-nums">{{ current.appointmentCheckedIn ?? 0 }}</p>
            </div>
            <div class="rounded-lg border border-border bg-card px-3 py-2.5 text-center">
              <p class="text-xs text-muted-foreground">已完成</p>
              <p class="mt-0.5 text-lg font-semibold text-foreground tabular-nums">{{ current.appointmentCompleted ?? 0 }}</p>
            </div>
            <div class="rounded-lg border border-border bg-card px-3 py-2.5 text-center">
              <p class="text-xs text-muted-foreground">累计培训</p>
              <p class="mt-0.5 text-lg font-semibold text-foreground tabular-nums">{{ current.trainingCount ?? 0 }}</p>
            </div>
          </section>

          <StudentPrepCardPanel
            v-if="current.studentId != null"
            :student-id="current.studentId"
            :student-name="current.nickname || ''"
            :learning-stage="current.learningStage"
          />

          <section class="space-y-2.5">
            <h3 class="text-sm font-semibold text-foreground">近期预约</h3>
            <div v-if="(current.recentAppointments || []).length === 0" class="rounded-lg border border-dashed border-border px-4 py-6 text-center text-xs text-muted-foreground">
              暂无预约
            </div>
            <div v-else class="overflow-hidden rounded-lg border border-border">
              <Table>
                <TableHeader class="bg-muted/60">
                  <TableRow>
                    <TableHead class="w-24">科目</TableHead>
                    <TableHead>时间</TableHead>
                    <TableHead class="w-24">状态</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  <TableRow v-for="(appt, idx) in current.recentAppointments" :key="appt.id ?? idx">
                    <TableCell>
                      <WsStatusBadge :value="appt.subjectType" kind="subject" />
                    </TableCell>
                    <TableCell class="text-xs text-muted-foreground tabular-nums">
                      {{ appt.appointmentTime || '—' }}
                    </TableCell>
                    <TableCell>
                      <WsStatusBadge :value="appt.status" kind="status" />
                    </TableCell>
                  </TableRow>
                </TableBody>
              </Table>
            </div>
          </section>

          <section class="space-y-2.5">
            <h3 class="text-sm font-semibold text-foreground">近期培训</h3>
            <div v-if="(current.recentTrainings || []).length === 0" class="rounded-lg border border-dashed border-border px-4 py-6 text-center text-xs text-muted-foreground">
              暂无培训
            </div>
            <div v-else class="overflow-hidden rounded-lg border border-border">
              <Table>
                <TableHeader class="bg-muted/60">
                  <TableRow>
                    <TableHead class="w-24">科目</TableHead>
                    <TableHead>日期</TableHead>
                    <TableHead class="w-24">学时</TableHead>
                    <TableHead class="w-20 text-right">评分</TableHead>
                  </TableRow>
                </TableHeader>
                <TableBody>
                  <TableRow v-for="(train, idx) in current.recentTrainings" :key="train.id ?? idx">
                    <TableCell>
                      <WsStatusBadge :value="train.subjectType" kind="subject" />
                    </TableCell>
                    <TableCell class="text-xs text-muted-foreground tabular-nums">
                      {{ train.trainingDate || '—' }}
                    </TableCell>
                    <TableCell class="text-xs tabular-nums">
                      {{ train.durationHours != null ? `${train.durationHours} 学时` : '—' }}
                    </TableCell>
                    <TableCell class="text-right text-xs font-medium tabular-nums">
                      {{ train.score ?? '—' }}
                    </TableCell>
                  </TableRow>
                </TableBody>
              </Table>
            </div>
          </section>
        </div>
      </SheetContent>
    </Sheet>
  </div>
</template>

<script setup>
import { computed, onActivated, onBeforeUnmount, onDeactivated, onMounted, ref } from 'vue'
import { BookOpenCheck, CarFront, ChevronDown, Loader2, RefreshCw, Search, Sparkles, Users } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import {
  coachMyStudents,
  refreshWorkspaceReviewInsight,
  rosterLearningStage,
  workspaceReviewInsight,
} from '@/api/biz'
import { isHandledApiError } from '@/api/request'
import RoleAgentShortcut from '@/components/ai/RoleAgentShortcut.vue'
import ReviewInsightCard from '@/components/review/ReviewInsightCard.vue'
import StudentPrepCardPanel from '@/components/teaching/StudentPrepCardPanel.vue'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Input } from '@/components/ui/input'
import {
  Sheet,
  SheetContent,
  SheetDescription,
  SheetHeader,
  SheetTitle,
} from '@/components/ui/sheet'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@/components/ui/table'
import {
  WsDataTable,
  WsErrorBanner,
  WsFilterBar,
  WsPageHeader,
  WsStatCard,
  WsStatusBadge,
} from '@/components/workspace'
import { useUserStore } from '@/stores/user'

defineOptions({ name: 'WsCoachStudents' })

const STAGE_FILTERS = [
  { value: null, label: '全部', testId: 'stage-filter-ALL' },
  { value: 1, label: '科目一', testId: 'stage-filter-1' },
  { value: 2, label: '科目二', testId: 'stage-filter-2' },
  { value: 3, label: '科目三', testId: 'stage-filter-3' },
  { value: 4, label: '科目四', testId: 'stage-filter-4' },
  { value: 5, label: '已结业', testId: 'stage-filter-5' },
]

const EDITABLE_STAGES = STAGE_FILTERS.filter((item) => item.value !== null)

const store = useUserStore()
const loading = ref(false)
const refreshing = ref(false)
const error = ref('')
const list = ref([])
const keyword = ref('')
const selectedStage = ref(null)
const detailDlg = ref(false)
const current = ref(null)
const editingStage = ref(1)
const stageSaving = ref(false)
const coachInsight = ref(null)
const insightLoading = ref(false)
const insightRefreshing = ref(false)
const insightError = ref('')
const insightCooldown = ref(0)
const insightExpanded = ref(false)

let latestLoadId = 0
let latestInsightLoadId = 0
let insightCooldownTimer = null
let hasLoadedOnce = false
let disposed = false

const coachPrimaryInsight = computed(() => coachInsight.value?.primary || null)
const coachCompactPros = computed(() => {
  const insight = coachPrimaryInsight.value
  if (!insight || insight.status !== 'READY' || !Array.isArray(insight.pros)) return []
  return insight.pros
    .map((item) => (typeof item === 'string' ? item.trim() : (typeof item?.label === 'string' ? item.label.trim() : '')))
    .filter(Boolean)
    .slice(0, 2)
})

function formatCoachInsightStars(val) {
  const num = Number(val)
  return Number.isFinite(num) ? num.toFixed(2) : '0.00'
}

function stopInsightCooldownTimer() {
  if (insightCooldownTimer !== null) {
    clearInterval(insightCooldownTimer)
    insightCooldownTimer = null
  }
}

function startInsightCooldown(seconds) {
  stopInsightCooldownTimer()
  const next = Math.max(0, Math.ceil(Number(seconds) || 0))
  insightCooldown.value = next
  if (next <= 0) return
  insightCooldownTimer = setInterval(() => {
    if (insightCooldown.value <= 1) {
      insightCooldown.value = 0
      stopInsightCooldownTimer()
    } else {
      insightCooldown.value -= 1
    }
  }, 1000)
}

async function loadCoachInsight({ background = false } = {}) {
  if (typeof workspaceReviewInsight !== 'function') return
  const loadId = ++latestInsightLoadId
  if (!background) {
    insightLoading.value = true
    insightError.value = ''
  }
  try {
    const res = await workspaceReviewInsight({ silentError: true })
    if (!disposed && loadId === latestInsightLoadId) {
      coachInsight.value = res && typeof res === 'object' ? res : null
      insightError.value = ''
      if (Number(res?.cooldownRemainingSeconds) > 0) {
        startInsightCooldown(res.cooldownRemainingSeconds)
      }
    }
  } catch (e) {
    if (!disposed && loadId === latestInsightLoadId && !background) {
      insightError.value = e?.message || '教学口碑洞察加载失败'
    }
  } finally {
    if (!disposed && loadId === latestInsightLoadId) {
      insightLoading.value = false
    }
  }
}

async function handleRefreshInsight() {
  if (typeof refreshWorkspaceReviewInsight !== 'function' || insightRefreshing.value || insightCooldown.value > 0) return
  const loadId = ++latestInsightLoadId
  insightLoading.value = false
  insightRefreshing.value = true
  insightError.value = ''
  try {
    const res = await refreshWorkspaceReviewInsight()
    if (disposed || loadId !== latestInsightLoadId) return
    if (res && typeof res === 'object') {
      coachInsight.value = res
    }
    const cd = Number(res?.cooldownRemainingSeconds || 0)
    if (cd > 0) {
      startInsightCooldown(cd)
      ElMessage.info?.(`冷却中，请在 ${Math.ceil(cd)} 秒后再试`)
    } else {
      ElMessage.success('教学口碑洞察已更新')
    }
  } catch (e) {
    if (disposed || loadId !== latestInsightLoadId) return
    insightError.value = e?.displayMessage || e?.message || '重新提炼口碑失败'
    if (!isHandledApiError(e)) {
      ElMessage.error(insightError.value)
    }
  } finally {
    if (!disposed && loadId === latestInsightLoadId) {
      insightRefreshing.value = false
    }
  }
}

const detailTitle = computed(() =>
  current.value?.nickname ? `${current.value.nickname} · 学车详情` : '学员详情',
)

const hasActiveFilter = computed(() => Boolean(keyword.value.trim() || selectedStage.value !== null))

const theoryStageCount = computed(() =>
  list.value.filter((s) => {
    const stage = Number(s?.learningStage || 1)
    return stage === 1 || stage === 4
  }).length,
)

const practiceStageCount = computed(() =>
  list.value.filter((s) => {
    const stage = Number(s?.learningStage || 1)
    return stage === 2 || stage === 3
  }).length,
)

const graduatedStageCount = computed(() =>
  list.value.filter((s) => Number(s?.learningStage) === 5).length,
)

const filteredList = computed(() => {
  const kw = keyword.value.trim().toLowerCase()
  const stageFilter = selectedStage.value
  return list.value.filter((row) => {
    if (stageFilter !== null && Number(row?.learningStage || 1) !== stageFilter) {
      return false
    }
    if (!kw) return true
    return [row?.nickname, row?.username, row?.phone, row?.email].some((field) =>
      String(field || '').toLowerCase().includes(kw),
    )
  })
})

async function load({ background = false } = {}) {
  const loadId = ++latestLoadId
  if (background) {
    refreshing.value = true
  } else {
    loading.value = true
    error.value = ''
  }

  try {
    const nextList = await coachMyStudents()
    if (!disposed && loadId === latestLoadId) {
      list.value = Array.isArray(nextList) ? nextList : []
      hasLoadedOnce = true
      error.value = ''
    }
  } catch (e) {
    if (!disposed && loadId === latestLoadId && !background) {
      error.value = e?.message || '学员数据加载失败'
    }
  } finally {
    if (!disposed && loadId === latestLoadId) {
      loading.value = false
      refreshing.value = false
    }
  }
}

function selectStage(stage) {
  selectedStage.value = stage
}

function resetFilters() {
  keyword.value = ''
  selectedStage.value = null
}

function openDetail(row) {
  current.value = row
  editingStage.value = Number(row?.learningStage || 1)
  detailDlg.value = true
}

async function saveStage() {
  if (stageSaving.value || !current.value || current.value.studentId == null) return
  const nextStage = Number(editingStage.value)
  stageSaving.value = true
  try {
    await rosterLearningStage(current.value.studentId, nextStage)
    if (disposed) return
    current.value.learningStage = nextStage
    const target = list.value.find((item) => item?.studentId === current.value?.studentId)
    if (target) {
      target.learningStage = nextStage
    }
    ElMessage.success('学车阶段已更新')
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '学车阶段更新失败')
    }
  } finally {
    stageSaving.value = false
  }
}

onMounted(() => {
  disposed = false
  void load()
  void loadCoachInsight()
})

onActivated(() => {
  if (!disposed && hasLoadedOnce && !error.value) {
    void load({ background: true })
    void loadCoachInsight({ background: true })
  }
})

onDeactivated(() => {
  detailDlg.value = false
})

onBeforeUnmount(() => {
  disposed = true
  latestLoadId += 1
  latestInsightLoadId += 1
  stopInsightCooldownTimer()
})

defineExpose({
  list,
  filteredList,
  loading,
  refreshing,
  error,
  keyword,
  selectedStage,
  detailDlg,
  current,
  load,
  openDetail,
  selectStage,
  resetFilters,
})
</script>

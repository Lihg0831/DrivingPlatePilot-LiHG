<template>
  <div class="space-y-6">
    <WsPageHeader
      title="错题本"
      description="集中复盘模拟考试中的错题，展开核对选项、正确答案与详细解析，熟练掌握后可移出错题本。"
      badge="个人错题"
    >
      <template #actions>
        <Button
          type="button"
          size="sm"
          data-testid="wrong-book-start-practice"
          :disabled="table.total === 0 && !query.subject"
          @click="startWrongBookPractice"
        >
          <BookOpen class="size-3.5" aria-hidden="true" />
          <span>开始错题巩固</span>
        </Button>
        <Button
          type="button"
          variant="outline"
          size="sm"
          data-testid="wrong-book-go-exam"
          @click="router.push('/app/mock-exam')"
        >
          <GraduationCap class="size-3.5" aria-hidden="true" />
          <span>去模拟考试巩固</span>
        </Button>
      </template>
    </WsPageHeader>

    <section aria-label="错题统计概览" class="grid grid-cols-1 gap-4 sm:grid-cols-3">
      <WsStatCard
        label="错题总数"
        :value="table.total"
        hint="待巩固复习题目"
        tone="danger"
        :loading="loading && table.records.length === 0"
      >
        <template #icon>
          <BookX class="size-4" aria-hidden="true" />
        </template>
      </WsStatCard>

      <WsStatCard
        label="本页错题"
        :value="table.records.length"
        hint="点击行可展开选项与解析"
        tone="primary"
        :loading="loading && table.records.length === 0"
      >
        <template #icon>
          <BookOpen class="size-4" aria-hidden="true" />
        </template>
      </WsStatCard>

      <WsStatCard
        label="高频错题"
        :value="frequentWrongCount"
        hint="本页错误 2 次及以上"
        tone="warning"
        :loading="loading && table.records.length === 0"
      >
        <template #icon>
          <AlertTriangle class="size-4" aria-hidden="true" />
        </template>
      </WsStatCard>
    </section>

    <WsFilterBar>
      <div role="group" aria-label="按科目筛选错题" class="flex flex-wrap items-center gap-1.5">
        <Button
          v-for="item in SUBJECT_FILTERS"
          :key="item.testId"
          type="button"
          size="sm"
          :variant="query.subject === item.value ? 'default' : 'outline'"
          :aria-pressed="query.subject === item.value"
          :data-testid="item.testId"
          @click="selectSubject(item.value)"
        >
          {{ item.label }}
        </Button>
      </div>

      <div
        v-if="query.chapter"
        data-testid="wrong-book-chapter-chip"
        class="inline-flex items-center gap-1.5 rounded-full border border-primary/25 bg-primary/10 px-2.5 py-1 text-xs font-medium text-primary"
      >
        <span>章节筛选：{{ query.chapter }}</span>
        <button
          type="button"
          data-testid="wrong-book-clear-chapter"
          class="inline-flex size-4 items-center justify-center rounded-full hover:bg-primary/20 focus-visible:outline-2 focus-visible:outline-primary"
          aria-label="清除章节筛选"
          @click="clearChapterFilter"
        >
          <X class="size-3" aria-hidden="true" />
        </button>
      </div>

      <template #actions>
        <span class="text-xs text-muted-foreground tabular-nums">
          共 {{ table.total }} 道错题
        </span>
      </template>
    </WsFilterBar>

    <WsErrorBanner
      v-if="error"
      :message="error"
      :loading="loading"
      test-id="wrong-book-error"
      retry-test-id="wrong-book-retry"
      @retry="load()"
    />

    <WsDataTable
      data-testid="wrong-book-table"
      aria-label="个人错题本列表"
      min-width="660px"
      :loading="loading && table.records.length === 0"
      :empty="!loading && !error && table.records.length === 0"
      empty-title="错题本为空"
      empty-description="太棒了！当前暂无待巩固错题，可以前往模拟考试检验理论掌握情况。"
    >
      <template #empty>
        <WsEmptyState
          title="错题本为空"
          description="太棒了！当前暂无待巩固错题，可以前往模拟考试检验理论掌握情况。"
        >
          <template #action>
            <Button
              type="button"
              size="sm"
              @click="router.push('/app/mock-exam')"
            >
              去模拟考试巩固
            </Button>
          </template>
        </WsEmptyState>
      </template>

      <template #header>
        <TableRow>
          <TableHead class="w-10" aria-label="展开状态" />
          <TableHead class="w-16">科目</TableHead>
          <TableHead class="min-w-44">题干与章节</TableHead>
          <TableHead class="w-18">错次</TableHead>
          <TableHead class="w-28">最近错误</TableHead>
          <TableHead class="w-48 text-right ws-sticky-action">操作</TableHead>
        </TableRow>
      </template>

      <template v-for="(row, index) in table.records" :key="row.wrong?.id ?? index">
        <TableRow
          :data-testid="`wrong-book-row-${row.wrong?.id}`"
          class="transition-colors"
        >
          <TableCell class="pr-0">
            <Button
              type="button"
              variant="ghost"
              size="icon-sm"
              :data-testid="`wrong-book-chevron-${row.wrong?.id}`"
              :aria-expanded="isExpanded(row.wrong?.id)"
              :aria-controls="`wrong-book-detail-${row.wrong?.id}`"
              :aria-label="isExpanded(row.wrong?.id) ? '收起错题解析' : '展开错题解析'"
              @click="toggleExpand(row.wrong?.id)"
            >
              <ChevronDown
                v-if="isExpanded(row.wrong?.id)"
                class="size-4 text-muted-foreground"
                aria-hidden="true"
              />
              <ChevronRight
                v-else
                class="size-4 text-muted-foreground"
                aria-hidden="true"
              />
            </Button>
          </TableCell>
          <TableCell>
            <WsStatusBadge :value="row.question?.subject" kind="subject" />
          </TableCell>
          <TableCell class="max-w-xs">
            <div class="space-y-1">
              <div class="flex flex-wrap items-center gap-1.5">
                <span
                  v-if="needsMissingImageNotice(row.question)"
                  class="inline-flex shrink-0 items-center rounded border border-amber-300/80 bg-amber-50 px-1.5 py-0.5 text-[10.5px] font-medium text-amber-800 dark:border-amber-800/70 dark:bg-amber-950/50 dark:text-amber-200"
                  data-testid="wrong-book-list-missing-image"
                >配图暂缺</span>
                <p class="font-medium text-foreground leading-snug line-clamp-2 break-words">
                  {{ row.question?.title || '题目信息缺失' }}
                </p>
              </div>
              <div class="flex flex-wrap items-center gap-2 text-xs text-muted-foreground">
                <span v-if="row.question?.chapter" class="rounded bg-muted px-1.5 py-0.5">
                  {{ row.question.chapter }}
                </span>
                <span v-if="row.wrong?.questionId" class="font-mono tabular-nums">
                  #{{ row.wrong.questionId }}
                </span>
              </div>
            </div>
          </TableCell>
          <TableCell>
            <WsStatusBadge
              kind="custom"
              :tone="Number(row.wrong?.wrongTimes) >= 3 ? 'danger' : 'warning'"
              :label="`错 ${row.wrong?.wrongTimes ?? 1} 次`"
            />
          </TableCell>
          <TableCell class="text-xs text-muted-foreground tabular-nums">
            {{ row.wrong?.lastWrongAt || '—' }}
          </TableCell>
          <TableCell class="text-right ws-sticky-action">
            <div class="flex flex-wrap items-center justify-end gap-1">
              <Button
                type="button"
                variant="ghost"
                size="sm"
                class="h-7 px-2 text-xs text-primary hover:bg-primary/10 hover:text-primary shrink-0"
                :data-testid="`wrong-book-ask-coach-${row.wrong?.id}`"
                :disabled="askingIds.has(row.wrong?.id)"
                @click="askCoach(row)"
              >
                <MessageCircle class="size-3.5" aria-hidden="true" />
                <span>问问教练</span>
              </Button>
              <Button
                type="button"
                variant="ghost"
                size="sm"
                class="h-7 px-2 text-xs shrink-0"
                :data-testid="`wrong-book-toggle-${row.wrong?.id}`"
                :aria-expanded="isExpanded(row.wrong?.id)"
                :aria-controls="`wrong-book-detail-${row.wrong?.id}`"
                @click="toggleExpand(row.wrong?.id)"
              >
                {{ isExpanded(row.wrong?.id) ? '收起解析' : '查看解析' }}
              </Button>
              <Button
                type="button"
                variant="ghost"
                size="sm"
                class="h-7 px-2 text-xs text-destructive hover:bg-destructive/10 hover:text-destructive shrink-0"
                :data-testid="`wrong-book-delete-btn-${row.wrong?.id}`"
                :disabled="removingIds.has(row.wrong?.id)"
                @click="requestRemove(row)"
              >
                <Trash2 class="size-3.5" aria-hidden="true" />
                <span>移出错题本</span>
              </Button>
            </div>
          </TableCell>
        </TableRow>

        <TableRow
          v-if="isExpanded(row.wrong?.id)"
          :id="`wrong-book-detail-${row.wrong?.id}`"
          :data-testid="`wrong-book-detail-${row.wrong?.id}`"
          class="bg-muted/25 hover:bg-muted/25"
        >
          <TableCell colspan="6" class="px-6 py-4">
            <div class="space-y-4">
              <div v-if="row.question?.imageUrl" class="flex justify-start">
                <img
                  :src="row.question.imageUrl"
                  :alt="`${row.question?.title || '题目'}配图`"
                  class="max-h-44 rounded-lg border border-border bg-card object-contain p-1"
                />
              </div>
              <div
                v-else-if="needsMissingImageNotice(row.question)"
                data-testid="wrong-book-image-missing-notice"
                class="flex flex-wrap items-center gap-2 rounded-lg border border-amber-200 bg-amber-50/90 px-3 py-2 text-xs text-amber-900 dark:border-amber-800/70 dark:bg-amber-950/40 dark:text-amber-200"
                role="note"
              >
                <span class="rounded bg-amber-200/80 px-1.5 py-0.5 text-[11px] font-semibold text-amber-950 dark:bg-amber-900/80 dark:text-amber-100">配图暂缺</span>
                <span>本题原题配图暂未录入，请结合题干关键词与下方官方解析复习考点。</span>
              </div>

              <div v-if="questionOptions(row.question).length" class="grid grid-cols-1 gap-2 sm:grid-cols-2">
                <div
                  v-for="opt in questionOptions(row.question)"
                  :key="opt.key"
                  :data-option-key="opt.key"
                  :data-correct-option="String(opt.isCorrect)"
                  class="flex items-start justify-between gap-2 rounded-lg border px-3.5 py-2.5 text-sm leading-relaxed"
                  :class="opt.isCorrect
                    ? 'border-emerald-300 bg-emerald-50/90 text-emerald-900 dark:border-emerald-700 dark:bg-emerald-950/60 dark:text-emerald-100'
                    : 'border-border bg-card text-foreground'"
                >
                  <div class="min-w-0">
                    <span class="mr-1.5 font-semibold">{{ opt.key }}.</span>
                    <span>{{ opt.text }}</span>
                  </div>
                  <span
                    v-if="opt.isCorrect"
                    class="inline-flex shrink-0 items-center gap-1 rounded-full bg-emerald-600/15 px-2 py-0.5 text-[11px] font-semibold text-emerald-700 dark:text-emerald-300"
                  >
                    <Check class="size-3" aria-hidden="true" />
                    <span>正确答案</span>
                  </span>
                </div>
              </div>

              <div class="rounded-lg border border-border bg-card p-3.5 space-y-1.5 text-sm">
                <div class="flex flex-wrap items-center gap-2">
                  <span class="text-xs font-medium text-muted-foreground">正确答案</span>
                  <span class="inline-flex items-center rounded-md border border-emerald-200 bg-emerald-50 px-2 py-0.5 text-xs font-semibold text-emerald-800 dark:border-emerald-800 dark:bg-emerald-950/70 dark:text-emerald-200">
                    {{ row.question?.answer || '—' }}
                  </span>
                </div>
                <p class="text-xs leading-relaxed text-muted-foreground whitespace-pre-wrap">
                  <span class="font-medium text-foreground">解析：</span>{{ row.question?.analysis || '暂无解析' }}
                </p>
                <div class="flex flex-wrap items-center gap-2 pt-2 border-t border-border/60">
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    class="h-7 px-2.5 text-xs text-primary border-primary/30 hover:bg-primary/10 hover:text-primary"
                    :data-testid="`wrong-book-ai-tutor-${row.wrong?.id}`"
                    :aria-expanded="isAiTutorOpen(row.wrong?.id)"
                    @click="toggleAiTutor(row)"
                  >
                    {{ isAiTutorOpen(row.wrong?.id) ? '收起 AI 解析' : '✨ AI 秒懂解析' }}
                  </Button>
                  <Button
                    type="button"
                    variant="outline"
                    size="sm"
                    class="h-7 px-2.5 text-xs"
                    :data-testid="`wrong-book-practice-similar-${row.wrong?.id}`"
                    @click="practiceSimilarFromWrong(row)"
                  >
                    🎯 举一反三练 10 题
                  </Button>
                </div>
                <QuestionAiTutorDrawer
                  v-if="isAiTutorOpen(row.wrong?.id)"
                  :open="true"
                  :question="tutorQuestionFor(row)"
                  user-answer=""
                  source-context="WRONG_BOOK"
                  :guest="false"
                  :identity-key="tutorIdentityKey"
                  @update:open="(next) => { if (!next) closeAiTutor(row.wrong?.id) }"
                  @practice-similar="handlePracticeSimilar"
                />
              </div>
            </div>
          </TableCell>
        </TableRow>
      </template>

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

    <WsConfirmDialog
      :open="confirmOpen"
      title="移出错题本"
      :description="confirmDescription"
      confirm-text="确认移出"
      cancel-text="取消"
      variant="destructive"
      :loading="isConfirmDeleting"
      @update:open="handleConfirmOpenChange"
      @confirm="confirmRemove"
    />
  </div>
</template>

<script setup>
import { getActivePinia } from 'pinia'
import { computed, onActivated, onDeactivated, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import {
  AlertTriangle,
  BookOpen,
  BookX,
  Check,
  ChevronDown,
  ChevronRight,
  GraduationCap,
  MessageCircle,
  Trash2,
  X,
} from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import { wrongBookDelete, wrongBookPage } from '@/api/biz'
import { chatListContacts, chatOpenDirect, chatSendMessage } from '@/api/chat'
import { isHandledApiError } from '@/api/request'
import QuestionAiTutorDrawer from '@/components/mock/QuestionAiTutorDrawer.vue'
import { Button } from '@/components/ui/button'
import { TableCell, TableHead, TableRow } from '@/components/ui/table'
import {
  WsConfirmDialog,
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

defineOptions({ name: 'WsWrongBook' })

const SUBJECT_FILTERS = [
  { value: null, label: '全部', testId: 'wrong-book-subject-ALL' },
  { value: 1, label: '科目一', testId: 'wrong-book-subject-1' },
  { value: 4, label: '科目四', testId: 'wrong-book-subject-4' },
]

const IMAGE_DEPENDENT_STEM_RE = /如图|图中|下图|上图|图中所示|图示|这种(?:情况|情形|路段|路口|现象|标志|标线|山区)|遇到这样|这条|这辆|这个(?:标志|标线|仪表|指示灯|图标|手势)|(?:上方|下方|前方|右侧|左侧|路侧|路边|路口|隧道|地面|路面)的?(?:标志|标线|标记)|哪种(?:标志|标线|灯光|手势)|交警(?:手势|发出)|交通警察.*发出|仪表板.*(?:亮|指示灯)|指示灯(?:亮|表示)/

function needsMissingImageNotice(question) {
  if (!question || question.imageUrl) return false
  return IMAGE_DEPENDENT_STEM_RE.test(String(question.title || ''))
}

const route = useRoute()
const router = useRouter()

function parseQuerySubject(raw) {
  const num = Number(raw)
  return num === 1 || num === 4 ? num : null
}

function parseQueryChapter(raw) {
  if (Array.isArray(raw)) return typeof raw[0] === 'string' ? raw[0].trim() : ''
  return typeof raw === 'string' ? raw.trim() : ''
}

function isCurrentWrongBookRoute() {
  const path = typeof route?.path === 'string' ? route.path.trim() : ''
  return !path || path === '/app/wrong-book'
}

const loading = ref(false)
const refreshing = ref(false)
const error = ref('')
const removingIds = reactive(new Set())
const askingIds = reactive(new Set())
const expandedIds = reactive(new Set())
const aiTutorOpenIds = reactive(new Set())
const tutorIdentityKey = ref('STUDENT')
const query = reactive({
  current: 1,
  size: 10,
  subject: parseQuerySubject(route?.query?.subject),
  chapter: parseQueryChapter(route?.query?.chapter),
})
const table = reactive({ records: [], total: 0 })

const confirmOpen = ref(false)
const pendingDeleteRow = ref(null)

let latestLoadId = 0
let hasLoadedOnce = false
let active = true
let disposed = false

function syncFiltersFromRoute() {
  const parsedSubject = parseQuerySubject(route?.query?.subject)
  const parsedChapter = parseQueryChapter(route?.query?.chapter)
  if (parsedSubject === query.subject && parsedChapter === query.chapter) {
    return false
  }
  query.subject = parsedSubject
  query.chapter = parsedChapter
  query.current = 1
  return true
}

function syncRouteQuery() {
  if (!router || typeof router.replace !== 'function' || !isCurrentWrongBookRoute()) return
  const currentQuery = route?.query && typeof route.query === 'object' ? route.query : {}
  const nextQuery = { ...currentQuery }
  if (query.subject == null) {
    delete nextQuery.subject
  } else {
    nextQuery.subject = String(query.subject)
  }
  if (query.chapter) {
    nextQuery.chapter = query.chapter
  } else {
    delete nextQuery.chapter
  }
  const currentKeys = Object.keys(currentQuery)
  const nextKeys = Object.keys(nextQuery)
  const unchanged = currentKeys.length === nextKeys.length
    && nextKeys.every((key) => String(currentQuery[key] ?? '') === String(nextQuery[key] ?? ''))
  if (!unchanged) {
    void router.replace({ query: nextQuery })
  }
}

watch(
  () => [route?.path, route?.query?.subject, route?.query?.chapter],
  () => {
    if (!active || disposed || !isCurrentWrongBookRoute()) return
    if (syncFiltersFromRoute()) {
      void load()
    }
  },
)

const frequentWrongCount = computed(
  () => table.records.filter((row) => Number(row?.wrong?.wrongTimes) >= 2).length,
)

const pendingDeleteId = computed(() => pendingDeleteRow.value?.wrong?.id ?? null)

const isConfirmDeleting = computed(
  () => pendingDeleteId.value != null && removingIds.has(pendingDeleteId.value),
)

const confirmDescription = computed(() => {
  const title = pendingDeleteRow.value?.question?.title || '该道错题'
  const snippet = title.length > 32 ? `${title.slice(0, 32)}…` : title
  return `确定将「${snippet}」移出错题本吗？移出后若在模拟考试中再次答错仍会自动收录。`
})

function isExpanded(id) {
  return expandedIds.has(id)
}

function toggleExpand(id) {
  if (expandedIds.has(id)) {
    expandedIds.delete(id)
    aiTutorOpenIds.delete(id)
  } else {
    expandedIds.add(id)
  }
}

function resolveTutorIdentityKey() {
  try {
    if (!getActivePinia()) return 'STUDENT'
    const store = useUserStore()
    const user = store.user || {}
    return [
      store.token || '',
      user.id ?? user.userId ?? user.username ?? user.nickname ?? '',
      user.roleCode || '',
    ].join('::') || 'STUDENT'
  } catch {
    return 'STUDENT'
  }
}

function isAiTutorOpen(id) {
  return id != null && aiTutorOpenIds.has(id)
}

function toggleAiTutor(row) {
  const id = row?.wrong?.id
  if (id == null) return
  if (aiTutorOpenIds.has(id)) {
    aiTutorOpenIds.delete(id)
  } else {
    tutorIdentityKey.value = resolveTutorIdentityKey()
    aiTutorOpenIds.add(id)
  }
}

function closeAiTutor(id) {
  if (id != null) aiTutorOpenIds.delete(id)
}

function tutorQuestionFor(row) {
  const q = row?.question || {}
  return {
    ...q,
    id: row?.wrong?.questionId || q.id,
    subject: q.subject || query.subject || 1,
  }
}

function handlePracticeSimilar(payload = {}) {
  const seedIds = Array.isArray(payload.seedQuestionIds)
    ? payload.seedQuestionIds.filter((id) => Number.isFinite(Number(id)) && Number(id) > 0)
    : []
  if (!seedIds.length) return
  router.push({
    path: '/app/mock-exam',
    query: {
      subject: String(payload.subject || query.subject || 1),
      mode: 'smart-drill',
      seedIds: seedIds.join(','),
      count: String(payload.questionCount || 10),
      autoStart: '1',
    },
  })
}

function practiceSimilarFromWrong(row) {
  const questionId = row?.wrong?.questionId || row?.question?.id
  if (!questionId) return
  handlePracticeSimilar({
    subject: row?.question?.subject || query.subject || 1,
    seedQuestionIds: [questionId],
    questionCount: 10,
  })
}

function parseAnswerSet(answer) {
  return new Set(
    String(answer || '')
      .toUpperCase()
      .replace(/[^A-D]/g, '')
      .split('')
      .filter(Boolean),
  )
}

function questionOptions(question) {
  if (!question) return []
  const answerSet = parseAnswerSet(question.answer)
  const items = ['A', 'B', 'C', 'D']
    .map((key) => ({ key, text: question[`option${key}`] }))
    .filter((item) => item.text != null && String(item.text).trim() !== '')

  if (items.length === 0 && Number(question.qType) === 2) {
    return [
      { key: 'A', text: '正确', isCorrect: answerSet.has('A') },
      { key: 'B', text: '错误', isCorrect: answerSet.has('B') },
    ]
  }
  return items.map((item) => ({
    ...item,
    isCorrect: answerSet.has(item.key),
  }))
}

function handleConfirmOpenChange(nextOpen) {
  confirmOpen.value = Boolean(nextOpen)
  if (!nextOpen) {
    pendingDeleteRow.value = null
  }
}

function requestRemove(row) {
  if (!row?.wrong?.id || removingIds.has(row.wrong.id)) return
  pendingDeleteRow.value = row
  confirmOpen.value = true
}

async function confirmRemove() {
  const id = pendingDeleteId.value
  if (id == null) return
  const ok = await executeRemove(id)
  if (!disposed && ok) {
    handleConfirmOpenChange(false)
  }
}

function selectSubject(subject) {
  query.subject = subject
  query.current = 1
  syncRouteQuery()
  void load()
}

function clearChapterFilter() {
  if (!query.chapter) return
  query.chapter = ''
  query.current = 1
  syncRouteQuery()
  void load()
}

function startWrongBookPractice() {
  router.push({
    path: '/app/mock-exam',
    query: {
      mode: 'wrong-book',
      subject: String(query.subject || 1),
    },
  })
}

async function askCoach(row) {
  const wrongId = row?.wrong?.id
  const questionId = row?.wrong?.questionId || row?.question?.id
  if (!questionId || (wrongId && askingIds.has(wrongId))) return
  if (wrongId) askingIds.add(wrongId)
  try {
    const contacts = await chatListContacts()
    const list = Array.isArray(contacts) ? contacts : []
    const coach = list.find((c) => c.roleCode === 'COACH' && c.relationTag === '绑定教练')
      || list.find((c) => c.roleCode === 'COACH')
    if (!coach?.userId) {
      ElMessage.warning('您暂未绑定教练，请先完成驾校报名并绑定教练后再向教练提问')
      return
    }
    const conv = await chatOpenDirect(coach.userId)
    if (!conv?.id) return
    await chatSendMessage(conv.id, {
      clientMsgId: `wq-${questionId}-${Date.now()}`,
      msgType: 'CARD_WRONG_QUESTION',
      payload: { questionId },
    })
    await router.push({ path: '/app/messages', query: { convId: String(conv.id) } })
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '发送错题卡片失败，请稍后重试')
    }
  } finally {
    if (wrongId) askingIds.delete(wrongId)
  }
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
    const params = { current: query.current, size: query.size }
    if (query.subject != null) params.subject = query.subject
    if (query.chapter) params.chapter = query.chapter
    const res = await wrongBookPage(params)
    if (!disposed && loadId === latestLoadId) {
      table.records = Array.isArray(res?.records) ? res.records : []
      table.total = Number(res?.total || 0)
      hasLoadedOnce = true
      error.value = ''
    }
  } catch (e) {
    if (!disposed && loadId === latestLoadId && !background) {
      error.value = e?.message || '错题本加载失败，请重试'
    }
  } finally {
    if (!disposed && loadId === latestLoadId) {
      loading.value = false
      refreshing.value = false
    }
  }
}

async function executeRemove(id) {
  if (disposed || removingIds.has(id)) return false
  removingIds.add(id)
  try {
    await wrongBookDelete(id)
    if (disposed) return false
    ElMessage.success('已移除')
    expandedIds.delete(id)
    aiTutorOpenIds.delete(id)
    const remainingOnPage = table.records.filter((row) => row?.wrong?.id !== id).length
    if (remainingOnPage === 0 && query.current > 1) {
      query.current -= 1
    }
    await load()
    return true
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '移除失败，请重试')
    }
    return false
  } finally {
    if (!disposed) {
      removingIds.delete(id)
    }
  }
}

async function remove(id) {
  await executeRemove(id)
}

onMounted(() => {
  load()
})

onActivated(() => {
  active = true
  if (disposed) return
  if (isCurrentWrongBookRoute() && syncFiltersFromRoute()) {
    void load()
    return
  }
  if (hasLoadedOnce && !error.value) {
    void load({ background: true })
  }
})

onDeactivated(() => {
  active = false
  aiTutorOpenIds.clear()
  handleConfirmOpenChange(false)
})

onUnmounted(() => {
  disposed = true
})
</script>

<template>
  <div class="space-y-6">
    <WsPageHeader
      title="模拟考试"
      description="支持科目一与科目四随机练习、顺序刷题及 45 分钟全真实战模拟，自动同步成绩与错题本。"
      badge="理论考场"
    >
      <template #actions>
        <Button
          type="button"
          variant="outline"
          size="sm"
          data-testid="mock-exam-go-records"
          @click="router.push('/app/mock-records')"
        >
          <History class="size-3.5" aria-hidden="true" />
          <span>考试记录</span>
        </Button>
        <Button
          type="button"
          variant="outline"
          size="sm"
          data-testid="mock-exam-go-wrong-book"
          @click="router.push('/app/wrong-book')"
        >
          <BookX class="size-3.5" aria-hidden="true" />
          <span>错题本</span>
        </Button>
      </template>
    </WsPageHeader>

    <div class="exam-shell mx-auto w-full">
      <Tabs :model-value="activeSubject" class="gap-4" @update:model-value="selectSubject">
        <div class="flex flex-wrap items-center justify-between gap-3">
          <TabsList aria-label="选择理论考试科目">
            <TabsTrigger
              v-for="tab in SUBJECT_TABS"
              :key="tab.value"
              :value="tab.value"
              :data-testid="`mock-exam-tab-${tab.value}`"
              @click="selectSubject(tab.value)"
            >
              {{ tab.label }}
            </TabsTrigger>
          </TabsList>
          <p class="text-xs text-muted-foreground">
            {{ activeSubjectMeta.hint }}
          </p>
        </div>

        <Card class="exam-card gap-0 py-0 overflow-x-clip shadow-xs">
          <CardContent class="p-5 sm:p-6">
            <template v-for="tab in SUBJECT_TABS" :key="tab.value">
              <TabsContent
                v-if="visitedSubjects.has(tab.value)"
                v-show="activeSubject === tab.value"
                :value="tab.value"
                :force-mount="true"
                :data-active="activeSubject === tab.value ? 'true' : undefined"
                :data-testid="`mock-exam-pane-${tab.value}`"
                class="mt-0"
              >
                <MockExamPanel
                  :ref="(el) => setPanelRef(tab.subject, el)"
                  :guest="false"
                  :identity-key="identityKey"
                  :subject="tab.subject"
                  :chapters="chaptersBySubject[tab.subject] || []"
                  :start-config="tab.value === activeSubject ? initialStartConfig : null"
                />
              </TabsContent>
            </template>
          </CardContent>
        </Card>
      </Tabs>
    </div>
  </div>
</template>

<script setup>
import { computed, nextTick, onActivated, onDeactivated, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { BookX, History } from 'lucide-vue-next'
import { mockExamChapters } from '@/api/biz'
import MockExamPanel from '@/components/MockExamPanel.vue'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import { WsPageHeader } from '@/components/workspace'
import { useUserStore } from '@/stores/user'

defineOptions({ name: 'WsMockExam' })

const SUBJECT_TABS = [
  { value: '1', subject: 1, label: '科目一', hint: '道路交通安全法律、法规与相关知识 · 实战 100 题 / 45 分钟' },
  { value: '4', subject: 4, label: '科目四', hint: '安全文明驾驶常识与应急处置 · 实战 50 题 / 45 分钟' },
]

const route = useRoute()
const router = useRouter()
const store = useUserStore()

const panelRefs = {}
const chaptersBySubject = reactive({ 1: [], 4: [] })
const chaptersLoaded = new Set()
let isActive = true
let disposed = false
let lastProcessedSignature = ''
let intentSequence = 0

function setPanelRef(subject, el) {
  if (el) panelRefs[subject] = el
  else delete panelRefs[subject]
}

function firstQueryString(raw) {
  if (Array.isArray(raw)) return typeof raw[0] === 'string' ? raw[0].trim() : ''
  return typeof raw === 'string' ? raw.trim() : (raw != null ? String(raw).trim() : '')
}

function resolveQuerySubject(raw) {
  const text = firstQueryString(raw)
  return SUBJECT_TABS.some((item) => item.value === text) ? text : '1'
}

function parseDrillCount(raw) {
  const text = firstQueryString(raw)
  if (!text) return null
  const num = Number(text)
  if (!Number.isFinite(num) || num <= 0) return null
  return Math.min(50, Math.max(5, Math.floor(num)))
}

function parseSeedIds(raw) {
  const text = firstQueryString(raw)
  if (!text) return []
  const seen = new Set()
  const ids = []
  for (const part of text.split(',')) {
    const id = Number(part.trim())
    if (Number.isFinite(id) && id > 0 && !seen.has(id)) {
      seen.add(id)
      ids.push(Math.floor(id))
      if (ids.length >= 20) break
    }
  }
  return ids
}

function isCurrentMockExamRoute() {
  const path = route?.path
  return !path || path === '/app/mock-exam'
}

function parseRouteIntent(query = {}) {
  const subjectVal = query?.subject !== undefined ? resolveQuerySubject(query.subject) : activeSubject.value
  const subjectNum = Number(subjectVal) || 1
  const modeParam = firstQueryString(query?.mode).toLowerCase()
  const chapter = firstQueryString(query?.chapter)
  const count = parseDrillCount(query?.count)
  const seedIds = parseSeedIds(query?.seedIds)
  const autoStartRaw = firstQueryString(query?.autoStart).toLowerCase()
  const autoStart = autoStartRaw === '1' || autoStartRaw === 'true'
  const signature = JSON.stringify({
    subject: query?.subject !== undefined ? subjectVal : '',
    modeParam,
    chapter,
    count,
    seedIds,
    autoStart,
  })
  return { subjectVal, subjectNum, modeParam, chapter, count, seedIds, autoStart, signature }
}

const activeSubject = ref(resolveQuerySubject(isCurrentMockExamRoute() ? route?.query?.subject : undefined))
const visitedSubjects = reactive(new Set([activeSubject.value]))

const initialStartConfig = computed(() => {
  if (!isCurrentMockExamRoute()) return null
  const { modeParam, chapter, count } = parseRouteIntent(route?.query)
  const subjectNum = Number(activeSubject.value) || 1
  if (modeParam === 'wrong-book' || modeParam === 'wrong_book') {
    return {
      subject: subjectNum,
      mode: 'RANDOM',
      wrongBook: true,
      boundaryMode: 'WRONG_BOOK',
    }
  }
  if (modeParam === 'simulation') {
    return {
      subject: subjectNum,
      mode: 'SIMULATION',
      wrongBook: false,
      boundaryMode: null,
    }
  }
  if (modeParam === 'smart-drill' || modeParam === 'smart_drill') {
    return {
      subject: subjectNum,
      mode: 'SMART_DRILL',
      wrongBook: false,
      boundaryMode: null,
      ...(count !== null ? { questionCount: count } : {}),
      ...(chapter ? { chapter } : {}),
    }
  }
  return null
})

async function ensureChaptersLoaded(subject) {
  const num = Number(subject)
  if ((num !== 1 && num !== 4) || chaptersLoaded.has(num) || disposed) return
  if (typeof mockExamChapters !== 'function') return
  chaptersLoaded.add(num)
  try {
    const res = await mockExamChapters(num, { silentError: true, skipUnauthorizedRedirect: true })
    if (!disposed && Array.isArray(res)) {
      chaptersBySubject[num] = res.filter((item) => typeof item === 'string' && item.trim())
    }
  } catch {
    chaptersLoaded.delete(num)
  }
}

function stripOneShotQueryParams() {
  if (!router || typeof router.replace !== 'function' || !isCurrentMockExamRoute()) return
  const currentQuery = route?.query && typeof route.query === 'object' ? route.query : {}
  if (currentQuery.seedIds === undefined && currentQuery.autoStart === undefined) return
  const nextQuery = { ...currentQuery }
  delete nextQuery.seedIds
  delete nextQuery.autoStart
  lastProcessedSignature = parseRouteIntent(nextQuery).signature
  void router.replace({ path: '/app/mock-exam', query: nextQuery })
}

async function applyRouteIntent() {
  if (!isActive || disposed || !isCurrentMockExamRoute()) return
  const intent = parseRouteIntent(route?.query)
  if (intent.signature === lastProcessedSignature) return
  lastProcessedSignature = intent.signature

  const seq = ++intentSequence
  if (route?.query?.subject !== undefined) {
    selectSubject(intent.subjectVal)
  }

  const hasExplicitAction = Boolean(intent.modeParam || intent.seedIds.length > 0)
  if (!hasExplicitAction) return

  await nextTick()
  if (disposed || !isActive || seq !== intentSequence) return

  const targetSubject = Number(activeSubject.value) || 1
  const panel = panelRefs[targetSubject]
  if (panel) {
    const phase = panel.getPhase?.()
    if (phase === 'RESULT') {
      panel.abandon?.()
    } else if (phase === 'ACTIVE') {
      const ok = await panel.requestAbandon?.()
      if (disposed || !isActive || seq !== intentSequence) return
      if (!ok) {
        if (intent.seedIds.length > 0 && intent.autoStart) {
          stripOneShotQueryParams()
        }
        return
      }
    }
  }

  if (intent.seedIds.length > 0 && intent.autoStart) {
    stripOneShotQueryParams()
    await panel?.startTargetedDrill?.({
      subject: targetSubject,
      mode: 'SMART_DRILL',
      seedQuestionIds: intent.seedIds,
      questionCount: intent.count ?? 10,
      ...(intent.chapter ? { chapter: intent.chapter } : {}),
    })
  }
}

watch(
  () => [
    route?.path,
    route?.query?.subject,
    route?.query?.mode,
    route?.query?.chapter,
    route?.query?.count,
    route?.query?.seedIds,
    route?.query?.autoStart,
  ],
  () => {
    if (!isActive || disposed || !isCurrentMockExamRoute()) return
    void applyRouteIntent()
  },
)

const activeSubjectMeta = computed(
  () => SUBJECT_TABS.find((item) => item.value === activeSubject.value) || SUBJECT_TABS[0],
)

const identityKey = computed(() => {
  const user = store.user || {}
  return [
    store.token || '',
    user.id ?? user.userId ?? user.username ?? user.nickname ?? '',
    user.roleCode || '',
  ].join('::')
})

function selectSubject(value) {
  const next = String(value || '1')
  if (!SUBJECT_TABS.some((item) => item.value === next)) return
  visitedSubjects.add(next)
  activeSubject.value = next
  void ensureChaptersLoaded(Number(next))
}

onMounted(() => {
  void ensureChaptersLoaded(Number(activeSubject.value) || 1)
  void applyRouteIntent()
})

onActivated(() => {
  isActive = true
  if (disposed) return
  void ensureChaptersLoaded(Number(activeSubject.value) || 1)
  void applyRouteIntent()
})

onDeactivated(() => {
  isActive = false
  lastProcessedSignature = ''
})

onUnmounted(() => {
  disposed = true
})
</script>

<style scoped>
.exam-shell {
  max-width: 1080px;
}

.exam-shell:has([data-active="true"] .phase-SETUP) {
  max-width: 880px;
}
</style>

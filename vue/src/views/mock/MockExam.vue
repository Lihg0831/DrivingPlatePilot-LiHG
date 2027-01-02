<template>
  <div class="space-y-5">
    <WsPageHeader
      title="模拟考试"
      description="支持科目一/科目四多车型与地区题库、顺序断点续刷、背题口诀、通勤听题、打卡热力图及离线刷题。"
      badge="理论考场"
    >
      <template #actions>
        <Button
          type="button"
          variant="outline"
          size="sm"
          data-testid="mock-exam-go-subject2"
          @click="router.push('/app/subject2-sim')"
        >
          <Compass class="size-3.5" aria-hidden="true" />
          <span>科二点位模拟</span>
        </Button>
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

    <!-- StudyPlus 4-Mode Navigation Bar -->
    <div
      data-testid="study-plus-mode-bar"
      role="tablist"
      aria-label="刷题学习形态切换"
      class="flex flex-wrap items-center gap-2 rounded-xl border border-border bg-card p-1.5 shadow-2xs"
    >
      <button
        v-for="modeItem in STUDY_MODE_TABS"
        :key="modeItem.key"
        type="button"
        role="tab"
        :aria-selected="studyMode === modeItem.key"
        :data-testid="`study-mode-tab-${modeItem.key}`"
        class="inline-flex min-h-[38px] items-center gap-1.5 rounded-lg px-3 py-1.5 text-xs sm:text-sm font-semibold transition-colors cursor-pointer"
        :class="studyMode === modeItem.key
          ? 'bg-primary text-primary-foreground shadow-2xs'
          : 'text-muted-foreground hover:bg-muted hover:text-foreground'"
        @click="switchStudyMode(modeItem.key)"
      >
        <component :is="modeItem.icon" class="size-4 shrink-0" aria-hidden="true" />
        <span>{{ modeItem.label }}</span>
      </button>
    </div>

    <!-- Mode 1: Standard Exam / Practice Workspace (Preserved 100%) -->
    <div v-show="studyMode === 'exam'" class="exam-shell mx-auto w-full">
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
          <CardContent class="p-4 sm:p-6">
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

    <!-- Shared StudyPlus Filter Bar for Recite / Audio / Offline modes -->
    <div
      v-if="studyMode !== 'exam'"
      data-testid="study-plus-filter-bar"
      class="rounded-2xl border border-border bg-card p-3.5 sm:p-4 shadow-2xs space-y-3"
    >
      <div class="grid grid-cols-1 gap-2.5 sm:grid-cols-2 lg:grid-cols-4">
        <label class="space-y-1 text-xs">
          <span class="font-medium text-muted-foreground">科目</span>
          <select
            v-model="studyFilter.subject"
            data-testid="study-filter-subject"
            aria-label="筛选科目"
            class="h-9 w-full rounded-lg border border-input bg-background px-2.5 text-xs text-foreground"
            @change="reloadCurrentStudyMode"
          >
            <option :value="1">科目一（法规基础）</option>
            <option :value="4">科目四（安全文明）</option>
          </select>
        </label>

        <label class="space-y-1 text-xs">
          <span class="font-medium text-muted-foreground">准驾车型</span>
          <select
            v-model="studyFilter.licenseType"
            data-testid="study-filter-license"
            aria-label="筛选准驾车型"
            class="h-9 w-full rounded-lg border border-input bg-background px-2.5 text-xs text-foreground"
            @change="reloadCurrentStudyMode"
          >
            <option v-for="opt in LICENSE_TYPE_OPTIONS" :key="opt.code" :value="opt.code">
              {{ opt.label }}
            </option>
          </select>
        </label>

        <label class="space-y-1 text-xs">
          <span class="font-medium text-muted-foreground">地区题库</span>
          <select
            v-model="studyFilter.regionCode"
            data-testid="study-filter-region"
            aria-label="筛选地区题库"
            class="h-9 w-full rounded-lg border border-input bg-background px-2.5 text-xs text-foreground"
            @change="reloadCurrentStudyMode"
          >
            <option v-for="opt in REGION_OPTIONS" :key="opt.code" :value="opt.code">
              {{ opt.label }}
            </option>
          </select>
        </label>

        <label class="space-y-1 text-xs">
          <span class="font-medium text-muted-foreground">专项分类</span>
          <select
            v-model="studyFilter.specialTopic"
            data-testid="study-filter-topic"
            aria-label="筛选专项分类"
            class="h-9 w-full rounded-lg border border-input bg-background px-2.5 text-xs text-foreground"
            @change="reloadCurrentStudyMode"
          >
            <option v-for="opt in SPECIAL_TOPIC_OPTIONS" :key="opt.code" :value="opt.code">
              {{ opt.label }}
            </option>
          </select>
        </label>
      </div>
    </div>

    <!-- Mode 2: Sequential Resume & Recite Mode -->
    <section
      v-if="studyMode === 'recite'"
      data-testid="study-recite-workspace"
      aria-label="顺序断点续刷与背题模式"
      class="mx-auto max-w-4xl space-y-4"
    >
      <Card class="gap-0 py-0 overflow-x-clip shadow-xs">
        <CardContent class="p-4 sm:p-6 space-y-4">
          <div class="flex flex-wrap items-center justify-between gap-2 border-b border-border pb-3">
            <div class="flex flex-wrap items-center gap-2">
              <button
                type="button"
                data-testid="recite-mode-toggle-recite"
                class="min-h-[36px] rounded-lg border px-3 text-xs font-semibold cursor-pointer"
                :class="reciteRevealAnswer
                  ? 'border-primary bg-primary/10 text-primary'
                  : 'border-border bg-background text-foreground'"
                @click="reciteRevealAnswer = true; saveStudyCursorSafely()"
              >
                背题模式（直出答案 + 口诀）
              </button>
              <button
                type="button"
                data-testid="recite-mode-toggle-sequential"
                class="min-h-[36px] rounded-lg border px-3 text-xs font-semibold cursor-pointer"
                :class="!reciteRevealAnswer
                  ? 'border-primary bg-primary/10 text-primary'
                  : 'border-border bg-background text-foreground'"
                @click="reciteRevealAnswer = false; saveStudyCursorSafely()"
              >
                顺序断点自测
              </button>
            </div>

            <div class="text-xs text-muted-foreground tabular-nums">
              <span v-if="studyState.items.length">第 {{ studyState.index + 1 }} / {{ studyState.total }} 题</span>
              <span v-else>{{ studyState.loading ? '正在加载题目…' : '暂无匹配题目' }}</span>
              <span v-if="studyState.cursorSaved && studyState.items.length" class="ml-1.5 text-emerald-600 dark:text-emerald-400">· 已自动保存断点</span>
            </div>
          </div>

          <div v-if="studyState.loading" class="py-10 text-center text-xs text-muted-foreground">
            正在加载题库与断点进度…
          </div>

          <div v-else-if="studyState.error" class="rounded-xl border border-rose-200 bg-rose-50/75 p-4 text-xs text-rose-800">
            {{ studyState.error }}
          </div>

          <div v-else-if="!currentStudyQuestion" class="py-10 text-center text-xs text-muted-foreground">
            当前筛选条件下暂无题目，请尝试切换车型或专项。
          </div>

          <div v-else class="space-y-4">
            <div class="flex flex-wrap items-center gap-1.5 text-[11px]">
              <span v-if="currentStudyQuestion.chapter" class="rounded-full bg-muted px-2.5 py-0.5 font-medium text-foreground">
                {{ currentStudyQuestion.chapter }}
              </span>
              <span v-if="currentStudyQuestion.licenseTypes" class="rounded-full bg-primary/10 px-2.5 py-0.5 font-medium text-primary">
                车型：{{ currentStudyQuestion.licenseTypes }}
              </span>
              <span v-if="currentStudyQuestion.regionCode" class="rounded-full bg-amber-50 px-2.5 py-0.5 font-medium text-amber-800 dark:bg-amber-950/40 dark:text-amber-300">
                地区：{{ currentStudyQuestion.regionCode }}
              </span>
            </div>

            <h2 class="text-base sm:text-lg font-bold leading-relaxed text-foreground">
              {{ currentStudyQuestion.title }}
            </h2>

            <div v-if="currentStudyQuestion.imageUrl" class="flex justify-center">
              <TrafficSignVisual
                :image-url="currentStudyQuestion.imageUrl"
                :show-meta="showReciteDetails"
                :show-name="showReciteDetails"
                :show-tip="showReciteDetails"
              />
            </div>

            <div class="grid grid-cols-1 gap-2">
              <button
                v-for="opt in currentStudyOptions"
                :key="opt.key"
                type="button"
                :data-testid="`recite-option-${opt.key}`"
                class="flex min-h-[44px] items-center justify-between gap-3 rounded-xl border px-3.5 py-2.5 text-left text-xs sm:text-sm transition-colors cursor-pointer"
                :class="studyOptionClass(opt.key)"
                @click="selectStudyOption(opt.key)"
              >
                <span><strong class="mr-1.5">{{ opt.key }}.</strong>{{ opt.text }}</span>
                <span v-if="showReciteDetails && isAnswerKey(opt.key)" class="text-xs font-bold text-emerald-600 shrink-0">
                  正确答案
                </span>
              </button>
            </div>

            <div
              v-if="showReciteDetails"
              data-testid="recite-answer-panel"
              class="rounded-xl border border-emerald-200 bg-emerald-50/60 p-4 text-xs space-y-2 dark:border-emerald-800/60 dark:bg-emerald-950/30"
            >
              <div class="flex flex-wrap items-center justify-between gap-2">
                <span class="font-bold text-emerald-700 dark:text-emerald-300">
                  标准答案：{{ currentStudyQuestion.answer || '略' }}
                </span>
                <button
                  type="button"
                  data-testid="recite-fetch-mnemonic-btn"
                  :disabled="mnemonicLoading"
                  class="inline-flex min-h-[32px] items-center gap-1 rounded-lg border border-primary/35 bg-background px-2.5 text-xs font-semibold text-primary hover:bg-primary/10 cursor-pointer"
                  @click="loadQuestionMnemonic(currentStudyQuestion)"
                >
                  <Sparkles class="size-3.5" aria-hidden="true" />
                  <span>{{ mnemonicLoading ? '生成口诀中…' : 'AI 速记口诀' }}</span>
                </button>
              </div>
              <p v-if="currentStudyQuestion.analysis" class="leading-relaxed text-foreground">
                <strong>官方解析：</strong>{{ currentStudyQuestion.analysis }}
              </p>
              <p
                v-if="resolvedStudyMnemonic"
                data-testid="recite-mnemonic-text"
                class="rounded-lg border border-primary/25 bg-primary/5 px-3 py-2 leading-relaxed text-foreground"
              >
                <strong class="text-primary">速记口诀：</strong>{{ resolvedStudyMnemonic }}
              </p>
            </div>

            <div class="flex flex-wrap items-center justify-between gap-2 pt-2 border-t border-border">
              <Button
                type="button"
                variant="outline"
                size="sm"
                data-testid="recite-prev-btn"
                :disabled="studyState.index <= 0"
                @click="stepStudyQuestion(-1)"
              >
                上一题
              </Button>
              <Button
                type="button"
                size="sm"
                data-testid="recite-next-btn"
                :disabled="studyState.index >= studyState.items.length - 1"
                @click="stepStudyQuestion(1)"
              >
                下一题（保存断点）
              </Button>
            </div>
          </div>
        </CardContent>
      </Card>
    </section>

    <!-- Mode 3: Commuter Audio Player -->
    <section
      v-if="studyMode === 'audio'"
      data-testid="study-audio-workspace"
      aria-label="通勤语音听题"
      class="mx-auto max-w-4xl space-y-4"
    >
      <div v-if="studyState.loading" class="rounded-2xl border border-border bg-card p-8 text-center text-xs text-muted-foreground">
        正在加载听题题库…
      </div>
      <CommuterAudioPlayer
        v-else
        :questions="studyState.items"
        v-model:current-index="studyState.index"
        @spoken-item="handleAudioSpokenItem"
      />
    </section>

    <!-- Mode 4: Study Heatmap & PWA Offline Packs -->
    <section
      v-if="studyMode === 'offline'"
      data-testid="study-offline-workspace"
      aria-label="打卡热力图与离线刷题包"
      class="mx-auto max-w-5xl space-y-5"
    >
      <StudyHeatmapCard
        :heatmap="heatmapData"
        :checkin-busy="checkinBusy"
        @checkin="handleManualCheckin"
      />

      <OfflinePackPanel
        ref="offlinePanelRef"
        :subject="studyFilter.subject"
        :license-type="studyFilter.licenseType"
        :region-code="studyFilter.regionCode"
        :identity-key="offlineIdentityKey"
        :can-sync-to-server="Boolean(store.token)"
        @practice-pack="startOfflinePackPractice"
        @synced="loadHeatmapSafely"
      />

      <!-- Interactive Offline Pack Practice Runner -->
      <Card
        v-if="offlineRunner.active"
        data-testid="offline-practice-runner"
        class="gap-0 py-0 overflow-x-clip border-primary/40 shadow-xs"
      >
        <CardContent class="p-4 sm:p-6 space-y-4">
          <div class="flex flex-wrap items-center justify-between gap-2 border-b border-border pb-3">
            <div class="space-y-0.5">
              <h3 class="text-sm sm:text-base font-bold text-foreground">
                离线刷题模式 · 科目{{ offlineRunner.pack?.subject }}（{{ offlineRunner.pack?.licenseType }}）
              </h3>
              <p class="text-xs text-muted-foreground tabular-nums">
                第 {{ offlineRunner.index + 1 }} / {{ offlineRunner.questions.length }} 题 · 错题自动暂存本地 IndexedDB
              </p>
            </div>
            <Button
              type="button"
              variant="outline"
              size="sm"
              data-testid="offline-runner-close"
              @click="offlineRunner.active = false"
            >
              收起离线刷题
            </Button>
          </div>

          <div v-if="currentOfflineQuestion" class="space-y-3">
            <h4 class="text-sm sm:text-base font-semibold leading-relaxed text-foreground">
              {{ currentOfflineQuestion.title }}
            </h4>
            <div v-if="currentOfflineQuestion.imageUrl" class="flex justify-center">
              <TrafficSignVisual :image-url="currentOfflineQuestion.imageUrl" compact />
            </div>
            <div class="grid grid-cols-1 gap-2">
              <button
                v-for="opt in currentOfflineOptions"
                :key="opt.key"
                type="button"
                :data-testid="`offline-option-${opt.key}`"
                class="flex min-h-[44px] items-center justify-between gap-2 rounded-xl border px-3.5 py-2 text-left text-xs sm:text-sm cursor-pointer"
                :class="offlineOptionClass(opt.key)"
                @click="answerOfflineQuestion(opt.key)"
              >
                <span><strong class="mr-1.5">{{ opt.key }}.</strong>{{ opt.text }}</span>
              </button>
            </div>
            <div
              v-if="offlineRunner.selected"
              data-testid="offline-runner-feedback"
              class="rounded-xl border border-border bg-muted/40 p-3 text-xs space-y-1"
            >
              <div class="font-bold" :class="offlineRunner.selected === currentOfflineQuestion.answer ? 'text-emerald-600' : 'text-rose-600'">
                {{ offlineRunner.selected === currentOfflineQuestion.answer ? '回答正确' : `回答错误，正确答案：${currentOfflineQuestion.answer}（已加入待同步错题）` }}
              </div>
              <p v-if="currentOfflineQuestion.analysis" class="text-muted-foreground leading-relaxed">
                {{ currentOfflineQuestion.analysis }}
              </p>
            </div>
            <div class="flex items-center justify-between pt-2">
              <Button
                type="button"
                variant="outline"
                size="sm"
                :disabled="offlineRunner.index <= 0"
                @click="stepOfflineQuestion(-1)"
              >
                上一题
              </Button>
              <Button
                type="button"
                size="sm"
                :disabled="offlineRunner.index >= offlineRunner.questions.length - 1"
                @click="stepOfflineQuestion(1)"
              >
                下一题
              </Button>
            </div>
          </div>
        </CardContent>
      </Card>
    </section>
  </div>
</template>

<script setup>
import { computed, nextTick, onActivated, onDeactivated, onMounted, onUnmounted, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { BookOpen, BookX, Compass, Flame, GraduationCap, Headphones, History, Sparkles } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import { mockExamChapters } from '@/api/biz'
import {
  fetchPracticeProgress,
  fetchQuestionMnemonic,
  fetchStudyHeatmap,
  fetchStudyQuestions,
  savePracticeProgress,
  submitStudyCheckin,
} from '@/api/studyPlus'
import MockExamPanel from '@/components/MockExamPanel.vue'
import CommuterAudioPlayer from '@/components/exam/CommuterAudioPlayer.vue'
import OfflinePackPanel from '@/components/exam/OfflinePackPanel.vue'
import StudyHeatmapCard from '@/components/exam/StudyHeatmapCard.vue'
import TrafficSignVisual from '@/components/exam/TrafficSignVisual.vue'
import { Button } from '@/components/ui/button'
import { Card, CardContent } from '@/components/ui/card'
import { Tabs, TabsContent, TabsList, TabsTrigger } from '@/components/ui/tabs'
import { WsPageHeader } from '@/components/workspace'
import {
  LICENSE_TYPE_OPTIONS,
  REGION_OPTIONS,
  SPECIAL_TOPIC_OPTIONS,
} from '@/features/exam/signAndGestureCatalog'
import { useUserStore } from '@/stores/user'
import { enqueueWrongItem, resolveOfflineIdentityKey } from '@/utils/offlineDb'

defineOptions({ name: 'WsMockExam' })

const SUBJECT_TABS = [
  { value: '1', subject: 1, label: '科目一', hint: '道路交通安全法律、法规与相关知识 · 实战 100 题 / 45 分钟' },
  { value: '4', subject: 4, label: '科目四', hint: '安全文明驾驶常识与应急处置 · 实战 50 题 / 45 分钟' },
]

const STUDY_MODE_TABS = [
  { key: 'exam', label: '模拟 / 随机练题', icon: GraduationCap },
  { key: 'recite', label: '顺序断点 / 背题', icon: BookOpen },
  { key: 'audio', label: '通勤语音听题', icon: Headphones },
  { key: 'offline', label: '打卡热力图 & 离线包', icon: Flame },
]

const route = useRoute()
const router = useRouter()
const store = useUserStore()

const panelRefs = {}
const offlinePanelRef = ref(null)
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

function resolveQueryStudyTab(raw) {
  const val = firstQueryString(raw).toLowerCase()
  return ['exam', 'recite', 'audio', 'offline'].includes(val) ? val : 'exam'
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
  const tab = query?.tab !== undefined ? resolveQueryStudyTab(query.tab) : ''
  const signature = JSON.stringify({
    subject: query?.subject !== undefined ? subjectVal : '',
    modeParam,
    chapter,
    count,
    seedIds,
    autoStart,
    tab,
  })
  return { subjectVal, subjectNum, modeParam, chapter, count, seedIds, autoStart, tab, signature }
}

const studyMode = ref(resolveQueryStudyTab(isCurrentMockExamRoute() ? route?.query?.tab : undefined))
const activeSubject = ref(resolveQuerySubject(isCurrentMockExamRoute() ? route?.query?.subject : undefined))
const visitedSubjects = reactive(new Set([activeSubject.value]))

const initialStartConfig = computed(() => {
  if (!isCurrentMockExamRoute()) return null
  const { modeParam, chapter, count } = parseRouteIntent(route?.query)
  const subjectNum = Number(activeSubject.value) || 1
  const licenseType = firstQueryString(route?.query?.licenseType)
  const regionCode = firstQueryString(route?.query?.regionCode)
  const specialTopic = firstQueryString(route?.query?.specialTopic)
  const extraFilters = {
    ...(licenseType ? { licenseType } : {}),
    ...(regionCode ? { regionCode } : {}),
    ...(specialTopic ? { specialTopic } : {}),
  }
  if (modeParam === 'wrong-book' || modeParam === 'wrong_book') {
    return {
      subject: subjectNum,
      mode: 'RANDOM',
      wrongBook: true,
      boundaryMode: 'WRONG_BOOK',
      ...extraFilters,
    }
  }
  if (modeParam === 'simulation') {
    return {
      subject: subjectNum,
      mode: 'SIMULATION',
      wrongBook: false,
      boundaryMode: null,
      ...extraFilters,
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
      ...extraFilters,
    }
  }
  return Object.keys(extraFilters).length ? { subject: subjectNum, mode: 'RANDOM', ...extraFilters } : null
})

// StudyPlus Recite / Audio / Offline state
const studyFilter = reactive({
  subject: Number(activeSubject.value) || 1,
  licenseType: 'C1',
  regionCode: 'ALL',
  specialTopic: 'ALL',
})
const reciteRevealAnswer = ref(true)
const studyState = reactive({
  loading: false,
  error: '',
  items: [],
  total: 0,
  index: 0,
  selectedOption: '',
  cursorSaved: false,
})
const mnemonicsByQuestionId = reactive({})
const mnemonicLoading = ref(false)
const heatmapData = ref(null)
const checkinBusy = ref(false)

const offlineRunner = reactive({
  active: false,
  pack: null,
  questions: [],
  index: 0,
  selected: '',
})

const offlineIdentityKey = computed(() => resolveOfflineIdentityKey(store.user))
const currentStudyQuestion = computed(() => studyState.items[studyState.index] || null)
const currentStudyOptions = computed(() => {
  const q = currentStudyQuestion.value
  if (!q) return []
  if (Number(q.qType ?? q.qtype) === 2) {
    return [
      { key: 'A', text: '正确' },
      { key: 'B', text: '错误' },
    ]
  }
  return ['A', 'B', 'C', 'D']
    .map((key) => ({ key, text: q[`option${key}`] }))
    .filter((item) => Boolean(item.text))
})
const showReciteDetails = computed(() => reciteRevealAnswer.value || Boolean(studyState.selectedOption))
const resolvedStudyMnemonic = computed(() => {
  const q = currentStudyQuestion.value
  if (!q) return ''
  return mnemonicsByQuestionId[q.id] || q.mnemonic || q.mnemonicHint || ''
})

const currentOfflineQuestion = computed(() => offlineRunner.questions[offlineRunner.index] || null)
const currentOfflineOptions = computed(() => {
  const q = currentOfflineQuestion.value
  if (!q) return []
  if (Number(q.qType ?? q.qtype) === 2) {
    return [
      { key: 'A', text: '正确' },
      { key: 'B', text: '错误' },
    ]
  }
  return ['A', 'B', 'C', 'D']
    .map((key) => ({ key, text: q[`option${key}`] }))
    .filter((item) => Boolean(item.text))
})

function isAnswerKey(key) {
  return String(currentStudyQuestion.value?.answer || '').toUpperCase().includes(key)
}

function studyOptionClass(key) {
  if (!showReciteDetails.value) {
    return 'border-border bg-background hover:border-primary/60'
  }
  if (isAnswerKey(key)) {
    return 'border-emerald-400 bg-emerald-50/75 text-emerald-900 dark:bg-emerald-950/35 dark:text-emerald-200'
  }
  if (studyState.selectedOption === key) {
    return 'border-rose-400 bg-rose-50/75 text-rose-900 dark:bg-rose-950/35 dark:text-rose-200'
  }
  return 'border-border bg-background text-muted-foreground'
}

function selectStudyOption(key) {
  studyState.selectedOption = key
  if (typeof submitStudyCheckin === 'function' && currentStudyQuestion.value) {
    const correct = isAnswerKey(key) ? 1 : 0
    void submitStudyCheckin({ questionsCount: 1, correctCount: correct, studyMinutes: 1 }).catch(() => {})
  }
}

async function loadStudyQuestionsAndCursor() {
  if (typeof fetchStudyQuestions !== 'function') return
  studyState.loading = true
  studyState.error = ''
  studyState.selectedOption = ''
  studyState.cursorSaved = false
  try {
    let savedIndex = 0
    if (studyMode.value === 'recite' && typeof fetchPracticeProgress === 'function' && store.token) {
      try {
        const prog = await fetchPracticeProgress({
          subject: studyFilter.subject,
          licenseType: studyFilter.licenseType,
          regionCode: studyFilter.regionCode,
          specialTopic: studyFilter.specialTopic,
          practiceMode: reciteRevealAnswer.value ? 'RECITE' : 'SEQUENTIAL',
        })
        if (prog && Number.isFinite(Number(prog.lastIndex))) {
          savedIndex = Math.max(0, Number(prog.lastIndex))
        }
      } catch {
        // Non-blocking progress lookup fallback
      }
    }
    const res = await fetchStudyQuestions({
      subject: studyFilter.subject,
      licenseType: studyFilter.licenseType,
      regionCode: studyFilter.regionCode,
      specialTopic: studyFilter.specialTopic,
      mode: studyMode.value === 'audio' ? 'AUDIO' : (reciteRevealAnswer.value ? 'RECITE' : 'SEQUENTIAL'),
      offset: 0,
      limit: 50,
    })
    if (disposed) return
    studyState.items = Array.isArray(res?.items) ? res.items : []
    studyState.total = Number(res?.total ?? studyState.items.length)
    studyState.index = studyState.items.length ? Math.min(savedIndex, studyState.items.length - 1) : 0
  } catch (err) {
    if (!disposed) {
      studyState.error = err?.message || '题库加载失败，请稍后重试'
    }
  } finally {
    if (!disposed) studyState.loading = false
  }
}

async function saveStudyCursorSafely() {
  if (typeof savePracticeProgress !== 'function' || !store.token || !currentStudyQuestion.value) return
  try {
    await savePracticeProgress({
      subject: studyFilter.subject,
      licenseType: studyFilter.licenseType,
      regionCode: studyFilter.regionCode,
      specialTopic: studyFilter.specialTopic,
      practiceMode: reciteRevealAnswer.value ? 'RECITE' : 'SEQUENTIAL',
      lastQuestionId: currentStudyQuestion.value.id,
      lastIndex: studyState.index,
      totalCount: studyState.total,
      answeredCount: studyState.index + 1,
      correctCount: studyState.index + 1,
    })
    studyState.cursorSaved = true
  } catch {
    // Non-blocking cursor persistence
  }
}

function stepStudyQuestion(delta) {
  const next = studyState.index + delta
  if (next < 0 || next >= studyState.items.length) return
  studyState.index = next
  studyState.selectedOption = ''
  void saveStudyCursorSafely()
}

async function loadQuestionMnemonic(question) {
  if (!question?.id || mnemonicLoading.value || typeof fetchQuestionMnemonic !== 'function') return
  mnemonicLoading.value = true
  try {
    const res = await fetchQuestionMnemonic({ questionId: question.id })
    if (!disposed && res?.mnemonic) {
      mnemonicsByQuestionId[question.id] = res.mnemonic
    }
  } catch (err) {
    if (!disposed) ElMessage.warning?.(err?.message || '获取口诀失败')
  } finally {
    if (!disposed) mnemonicLoading.value = false
  }
}

function handleAudioSpokenItem() {
  if (typeof submitStudyCheckin === 'function' && store.token) {
    void submitStudyCheckin({ questionsCount: 1, audioMinutes: 1, studyMinutes: 1 }).catch(() => {})
  }
}

async function loadHeatmapSafely() {
  if (typeof fetchStudyHeatmap !== 'function' || !store.token) return
  try {
    const res = await fetchStudyHeatmap({ days: 180 })
    if (!disposed && res) {
      heatmapData.value = res
    }
  } catch {
    // Graceful fallback when heatmap unavailable
  }
}

async function handleManualCheckin() {
  if (checkinBusy.value || typeof submitStudyCheckin !== 'function') return
  checkinBusy.value = true
  try {
    const res = await submitStudyCheckin({ questionsCount: 1, studyMinutes: 5 })
    if (!disposed && res) {
      heatmapData.value = res
      ElMessage.success?.('今日学习打卡成功')
    }
  } catch (err) {
    if (!disposed) ElMessage.error?.(err?.message || '打卡失败')
  } finally {
    if (!disposed) checkinBusy.value = false
  }
}

function startOfflinePackPractice(pack) {
  const questions = Array.isArray(pack?.questions) ? pack.questions : []
  if (!questions.length) {
    ElMessage.warning?.('该离线刷题包暂无题目')
    return
  }
  offlineRunner.pack = pack
  offlineRunner.questions = questions
  offlineRunner.index = 0
  offlineRunner.selected = ''
  offlineRunner.active = true
}

function offlineOptionClass(key) {
  if (!offlineRunner.selected) {
    return 'border-border bg-background hover:border-primary/60'
  }
  const q = currentOfflineQuestion.value
  if (String(q?.answer || '').toUpperCase().includes(key)) {
    return 'border-emerald-400 bg-emerald-50/75 text-emerald-900'
  }
  if (offlineRunner.selected === key) {
    return 'border-rose-400 bg-rose-50/75 text-rose-900'
  }
  return 'border-border bg-background text-muted-foreground'
}

async function answerOfflineQuestion(key) {
  const q = currentOfflineQuestion.value
  if (!q || offlineRunner.selected) return
  offlineRunner.selected = key
  if (String(q.answer || '').toUpperCase() !== key) {
    try {
      await enqueueWrongItem(offlineIdentityKey.value, {
        questionId: q.id,
        userAnswer: key,
        subject: offlineRunner.pack?.subject || q.subject,
        title: q.title,
      })
      await offlinePanelRef.value?.refreshLocalState?.()
    } catch {
      // Ignore storage error
    }
  }
}

function stepOfflineQuestion(delta) {
  const next = offlineRunner.index + delta
  if (next < 0 || next >= offlineRunner.questions.length) return
  offlineRunner.index = next
  offlineRunner.selected = ''
}

function reloadCurrentStudyMode() {
  if (studyMode.value === 'recite' || studyMode.value === 'audio') {
    void loadStudyQuestionsAndCursor()
  }
}

function switchStudyMode(modeKey) {
  studyMode.value = modeKey
  if (modeKey === 'recite' || modeKey === 'audio') {
    void loadStudyQuestionsAndCursor()
  } else if (modeKey === 'offline') {
    void loadHeatmapSafely()
  }
}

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
  if (route?.query?.tab !== undefined && intent.tab !== studyMode.value) {
    switchStudyMode(intent.tab)
  }
  if (route?.query?.subject !== undefined) {
    selectSubject(intent.subjectVal)
    studyFilter.subject = Number(intent.subjectVal) || 1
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
    route?.query?.tab,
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
  studyFilter.subject = Number(next) || 1
  void ensureChaptersLoaded(Number(next))
}

onMounted(() => {
  void ensureChaptersLoaded(Number(activeSubject.value) || 1)
  void applyRouteIntent()
  if (studyMode.value === 'recite' || studyMode.value === 'audio') {
    void loadStudyQuestionsAndCursor()
  } else if (studyMode.value === 'offline') {
    void loadHeatmapSafely()
  }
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

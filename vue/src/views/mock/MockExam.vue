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
                  :guest="false"
                  :identity-key="identityKey"
                  :subject="tab.subject"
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
import { computed, reactive, ref, watch } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { BookX, History } from 'lucide-vue-next'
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

function resolveQuerySubject(raw) {
  const text = String(raw || '')
  return SUBJECT_TABS.some((item) => item.value === text) ? text : '1'
}

function isCurrentMockExamRoute() {
  const path = route?.path
  return !path || path === '/app/mock-exam'
}

const activeSubject = ref(resolveQuerySubject(isCurrentMockExamRoute() ? route?.query?.subject : undefined))
const visitedSubjects = reactive(new Set([activeSubject.value]))
const initialStartConfig = computed(() => {
  if (!isCurrentMockExamRoute()) return null
  const modeParam = String(route?.query?.mode || '').toLowerCase()
  if (modeParam === 'wrong-book' || modeParam === 'wrong_book') {
    return {
      subject: Number(activeSubject.value) || 1,
      mode: 'RANDOM',
      wrongBook: true,
      boundaryMode: 'WRONG_BOOK',
    }
  }
  if (modeParam === 'simulation') {
    return {
      subject: Number(activeSubject.value) || 1,
      mode: 'SIMULATION',
      wrongBook: false,
      boundaryMode: null,
    }
  }
  return null
})

watch(
  [() => route?.path, () => route?.query?.subject],
  ([, nextSubject]) => {
    if (!isCurrentMockExamRoute()) return
    if (nextSubject !== undefined) {
      selectSubject(nextSubject)
    }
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
}
</script>

<style scoped>
.exam-shell {
  max-width: 1080px;
}

.exam-shell:has([data-active="true"] .phase-SETUP) {
  max-width: 880px;
}
</style>

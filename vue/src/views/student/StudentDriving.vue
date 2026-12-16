<template>
  <div class="space-y-6">
    <WsPageHeader
      title="我的学车"
      description="查看当前学车进度、驾校与教练绑定信息，并结合个性化练习建议高效备考。"
      :badge="stageLabel(currentStage)"
    />

    <Card class="gap-0 py-0 overflow-hidden shadow-xs">
      <CardHeader class="border-b border-border px-5 py-4 sm:px-6">
        <div class="flex flex-col gap-3 sm:flex-row sm:items-center sm:justify-between">
          <div class="min-w-0 space-y-1">
            <CardTitle class="text-base font-semibold text-foreground">
              我的学车进度
            </CardTitle>
            <CardDescription class="text-xs text-muted-foreground">
              当前阶段：{{ stageLabel(currentStage) }}
            </CardDescription>
          </div>

          <div
            v-if="!loading && !loadError && info?.enrolled"
            class="flex flex-wrap items-center gap-2 shrink-0"
          >
            <Button
              type="button"
              variant="outline"
              size="sm"
              data-testid="student-go-appointments"
              @click="router.push('/app/appointments')"
            >
              <CalendarClock class="size-3.5" aria-hidden="true" />
              <span>预约练车</span>
            </Button>
            <Button
              type="button"
              size="sm"
              data-testid="student-go-mock-exam"
              @click="router.push('/app/mock-exam')"
            >
              <GraduationCap class="size-3.5" aria-hidden="true" />
              <span>去模拟考试</span>
            </Button>
          </div>
        </div>
      </CardHeader>

      <CardContent class="p-5 sm:p-6">
        <div v-if="loading" class="space-y-4" aria-busy="true">
          <div class="grid grid-cols-5 gap-3">
            <Skeleton v-for="idx in 5" :key="idx" class="h-12 w-full rounded-lg" />
          </div>
          <div class="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <Skeleton v-for="idx in 4" :key="idx" class="h-14 w-full rounded-lg" />
          </div>
        </div>

        <WsErrorBanner
          v-else-if="loadError"
          :message="loadError"
          :loading="loading"
          test-id="student-driving-error"
          retry-test-id="student-driving-retry"
          @retry="loadData"
        />

        <div v-else-if="info?.enrolled" class="space-y-6">
          <!-- 5-step horizontal learning-stage stepper -->
          <div class="rounded-xl border border-border bg-muted/35 p-4">
            <ol
              data-testid="learning-stage-stepper"
              aria-label="学车阶段进度"
              class="grid grid-cols-5 gap-0"
            >
              <li
                v-for="(step, idx) in LEARNING_STAGES"
                :key="step.stage"
                :data-testid="`learning-stage-step-${step.stage}`"
                :data-step-state="stepState(step.stage)"
                :aria-current="stepState(step.stage) === 'active' ? 'step' : undefined"
                class="relative flex flex-col items-center gap-2 px-1 text-center"
              >
                <span
                  v-if="idx < LEARNING_STAGES.length - 1"
                  aria-hidden="true"
                  class="pointer-events-none absolute top-3.5 left-[calc(50%+18px)] right-[calc(-50%+18px)] h-0.5 rounded-full"
                  :class="step.stage < currentStage ? 'bg-emerald-500' : 'bg-border'"
                />
                <span
                  class="relative z-10 flex size-7 items-center justify-center rounded-full border text-xs font-semibold tabular-nums transition-colors"
                  :class="stepBadgeClass(step.stage)"
                >
                  <Check v-if="step.stage < currentStage" class="size-3.5" aria-hidden="true" />
                  <span v-else>{{ step.stage }}</span>
                </span>
                <span
                  class="text-xs leading-tight"
                  :class="stepLabelClass(step.stage)"
                >
                  {{ step.label }}
                </span>
              </li>
            </ol>
          </div>

          <!-- Compact 2-col enrollment info grid -->
          <dl class="grid grid-cols-1 gap-3 sm:grid-cols-2">
            <div class="rounded-lg border border-border bg-muted/25 px-4 py-3">
              <dt class="text-xs font-medium text-muted-foreground">驾校</dt>
              <dd class="mt-1 text-sm font-medium text-foreground">{{ info.schoolName || '—' }}</dd>
            </div>
            <div class="rounded-lg border border-border bg-muted/25 px-4 py-3">
              <dt class="text-xs font-medium text-muted-foreground">教练</dt>
              <dd class="mt-1 text-sm font-medium text-foreground">{{ info.coachName || '—' }}</dd>
            </div>
            <div class="rounded-lg border border-border bg-muted/25 px-4 py-3">
              <dt class="text-xs font-medium text-muted-foreground">报名时间</dt>
              <dd class="mt-1 text-sm font-medium text-foreground tabular-nums">{{ info.enrollDate || '—' }}</dd>
            </div>
            <div class="rounded-lg border border-border bg-muted/25 px-4 py-3">
              <dt class="text-xs font-medium text-muted-foreground">手机</dt>
              <dd class="mt-1 text-sm font-medium text-foreground tabular-nums">{{ info.phone || '—' }}</dd>
            </div>
            <div class="rounded-lg border border-border bg-muted/25 px-4 py-3 sm:col-span-2">
              <dt class="text-xs font-medium text-muted-foreground">邮箱</dt>
              <dd class="mt-1 text-sm font-medium text-foreground">{{ info.email || '—' }}</dd>
            </div>
          </dl>

          <!-- Inline review box -->
          <div
            v-if="info.reviewSubmitted"
            class="flex items-center gap-2.5 rounded-lg border border-emerald-200 bg-emerald-50/80 px-4 py-3 text-sm font-medium text-emerald-800 dark:border-emerald-800/80 dark:bg-emerald-950/50 dark:text-emerald-200"
          >
            <CheckCircle2 class="size-4 shrink-0" aria-hidden="true" />
            <span>您已评价过驾校与教练</span>
          </div>

          <section
            v-else-if="info.canSubmitReview || store.user?.canSubmitReview"
            aria-labelledby="student-review-title"
            class="rounded-xl border border-border bg-muted/25 p-4 sm:p-5 space-y-4"
          >
            <div class="space-y-1">
              <h3 id="student-review-title" class="text-sm font-semibold text-foreground">
                评价驾校与教练
              </h3>
              <p class="text-xs text-muted-foreground">
                每人仅可评价一次，提交后口碑榜单实时更新。
              </p>
            </div>

            <div class="grid max-w-xl grid-cols-1 gap-4 sm:grid-cols-2">
              <div class="space-y-1.5">
                <Label class="text-xs text-muted-foreground">驾校评分</Label>
                <el-rate v-model="review.schoolStars" />
              </div>
              <div class="space-y-1.5">
                <Label class="text-xs text-muted-foreground">教练评分</Label>
                <el-rate v-model="review.coachStars" />
              </div>
            </div>

            <div class="max-w-xl space-y-1.5">
              <div class="flex items-center justify-between gap-2">
                <Label for="student-review-content" class="text-xs text-muted-foreground">文字评价</Label>
                <span class="text-xs text-muted-foreground tabular-nums">{{ review.content.length }} / 500</span>
              </div>
              <Textarea
                id="student-review-content"
                v-model="review.content"
                rows="3"
                maxlength="500"
                placeholder="请输入对驾校和教练的评价（可选）"
              />
            </div>

            <div>
              <Button
                type="button"
                size="sm"
                data-testid="student-review-submit"
                :data-loading="String(reviewLoading)"
                :disabled="reviewLoading"
                @click="submitReview"
              >
                <Loader2 v-if="reviewLoading" class="size-3.5 animate-spin" aria-hidden="true" />
                <span>提交评价</span>
              </Button>
            </div>
          </section>
        </div>

        <WsEmptyState
          v-else
          title="尚未报名驾校"
          description="前往门户首页查看口碑驾校与教练榜单，完成在线报名后即可追踪学车阶段。"
        >
          <template #action>
            <Button
              type="button"
              size="sm"
              @click="router.push({ path: '/', query: { scroll: 'enroll' } })"
            >
              去首页报名
            </Button>
          </template>
        </WsEmptyState>
      </CardContent>
    </Card>

    <!--
      学生 Agent 面板：始终独立挂载在报名加载门控之外，与学车资料并行恢复运行态，
      彻底消除「loadProfile → studentEnrollment → DrivingAgentPanel」三级瀑布。
    -->
    <DrivingAgentPanel />
  </div>
</template>

<script setup>
import { computed, onActivated, onMounted, onUnmounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { CalendarClock, Check, CheckCircle2, GraduationCap, Loader2 } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import { studentEnrollment, studentReview } from '@/api/biz'
import { isHandledApiError } from '@/api/request'
import DrivingAgentPanel from '@/components/DrivingAgentPanel.vue'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { Label } from '@/components/ui/label'
import { Skeleton } from '@/components/ui/skeleton'
import { Textarea } from '@/components/ui/textarea'
import { WsEmptyState, WsErrorBanner, WsPageHeader } from '@/components/workspace'
import { useUserStore } from '@/stores/user'

defineOptions({ name: 'WsStudentDriving' })

const LEARNING_STAGES = [
  { stage: 1, label: '科目一' },
  { stage: 2, label: '科目二' },
  { stage: 3, label: '科目三' },
  { stage: 4, label: '科目四' },
  { stage: 5, label: '已结业' },
]

const store = useUserStore()
const route = useRoute()
const router = useRouter()

const loading = ref(true)
const refreshing = ref(false)
const reviewLoading = ref(false)
const info = ref(null)
const loadError = ref('')
const review = reactive({ schoolStars: 5, coachStars: 5, content: '' })

let latestLoadId = 0
let hasLoadedOnce = false
let disposed = false

const currentStage = computed(() => {
  const num = Number(store.user?.learningStage)
  if (!Number.isInteger(num) || num < 1) return 1
  return Math.min(5, num)
})

function stageLabel(stage) {
  const match = LEARNING_STAGES.find((item) => item.stage === Number(stage))
  return match ? match.label : '科目一'
}

function stepState(stage) {
  if (stage < currentStage.value) return 'completed'
  if (stage === currentStage.value) return 'active'
  return 'upcoming'
}

function stepBadgeClass(stage) {
  const state = stepState(stage)
  if (state === 'completed') {
    return 'border-emerald-500 bg-emerald-500 text-white'
  }
  if (state === 'active') {
    return 'border-primary bg-primary text-primary-foreground ring-4 ring-primary/15'
  }
  return 'border-border bg-card text-muted-foreground'
}

function stepLabelClass(stage) {
  const state = stepState(stage)
  if (state === 'active') return 'font-semibold text-primary'
  if (state === 'completed') return 'font-medium text-foreground'
  return 'text-muted-foreground'
}

async function submitReview() {
  if (reviewLoading.value) return
  if (!review.schoolStars || !review.coachStars) {
    ElMessage.warning('请完成打分')
    return
  }
  reviewLoading.value = true
  try {
    await studentReview({
      schoolStars: review.schoolStars,
      coachStars: review.coachStars,
      content: review.content,
    })
    if (disposed) return
    ElMessage.success('感谢您的评价')
    await store.loadProfile()
    const refreshed = await studentEnrollment()
    if (!disposed) {
      info.value = refreshed
    }
  } catch (error) {
    if (!disposed && !isHandledApiError(error)) {
      ElMessage.error(error?.message || '评价提交失败')
    }
  } finally {
    if (!disposed) {
      reviewLoading.value = false
    }
  }
}

async function loadData({ background = false } = {}) {
  if (disposed) return
  const loadId = ++latestLoadId
  if (background) {
    refreshing.value = true
  } else {
    loading.value = true
    loadError.value = ''
  }
  try {
    if (!store.user) {
      await store.loadProfile()
    }
    const enrollmentData = await studentEnrollment()
    if (!disposed && loadId === latestLoadId) {
      info.value = enrollmentData
      hasLoadedOnce = true
      loadError.value = ''
      if (route.query?.scroll === 'enroll') {
        /* no-op */
      }
    }
  } catch (error) {
    if (!disposed && loadId === latestLoadId && !background) {
      info.value = null
      loadError.value = error?.message || '我的学车资料加载失败，请重试'
    }
  } finally {
    if (!disposed && loadId === latestLoadId) {
      loading.value = false
      refreshing.value = false
    }
  }
}

onMounted(() => {
  loadData()
})

onActivated(() => {
  if (!disposed && hasLoadedOnce && !loadError.value) {
    void loadData({ background: true })
  }
})

onUnmounted(() => {
  disposed = true
})
</script>

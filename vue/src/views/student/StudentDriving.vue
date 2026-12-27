<template>
  <div class="space-y-4">
    <WsPageHeader
      title="我的学车"
      description="查看当前学车阶段进度，重点结合驾考练习建议智能体制定专属备考方案。"
      :badge="stageLabel(currentStage)"
    />

    <Card class="gap-0 py-0 overflow-hidden shadow-xs">
      <CardHeader class="border-b border-border px-4 py-3 sm:px-5">
        <div class="flex flex-col gap-2.5 sm:flex-row sm:items-center sm:justify-between">
          <div class="min-w-0 flex flex-wrap items-baseline gap-x-2.5 gap-y-1">
            <CardTitle class="text-sm sm:text-base font-semibold text-foreground">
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
            <span
              v-if="info.reviewSubmitted"
              data-testid="student-review-done-badge"
              class="inline-flex items-center gap-1 rounded-md border border-emerald-200 bg-emerald-50/80 px-2.5 py-1 text-xs font-medium text-emerald-700 dark:border-emerald-800/80 dark:bg-emerald-950/50 dark:text-emerald-300"
            >
              <CheckCircle2 class="size-3.5 shrink-0" aria-hidden="true" />
              <span>已评价</span>
            </span>
            <Button
              v-else-if="info.canSubmitReview || store.user?.canSubmitReview"
              type="button"
              :variant="currentStage === 5 ? 'default' : 'ghost'"
              size="sm"
              data-testid="student-toggle-review"
              :aria-expanded="String(reviewOpen)"
              @click="reviewOpen = !reviewOpen"
            >
              <Star class="size-3.5" aria-hidden="true" />
              <span>{{ reviewOpen ? '收起评价' : (currentStage === 5 ? '立即评价驾校与教练' : '评价驾校/教练') }}</span>
            </Button>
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
              :variant="currentStage === 5 && !info.reviewSubmitted && (info.canSubmitReview || store.user?.canSubmitReview) ? 'outline' : 'default'"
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

      <CardContent class="px-4 py-3.5 sm:px-5">
        <div v-if="loading" class="grid grid-cols-5 gap-3" aria-busy="true">
          <Skeleton v-for="idx in 5" :key="idx" class="h-11 w-full rounded-lg" />
        </div>

        <WsErrorBanner
          v-else-if="loadError"
          :message="loadError"
          :loading="loading"
          test-id="student-driving-error"
          retry-test-id="student-driving-retry"
          @retry="loadData"
        />

        <div v-else-if="info?.enrolled" class="space-y-3.5">
          <!-- 5-step horizontal learning-stage stepper -->
          <div class="rounded-xl border border-border bg-muted/30 px-3 py-3 sm:px-4">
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
                class="relative flex flex-col items-center gap-1.5 px-1 text-center"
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
                  <Check v-if="step.stage < currentStage || (currentStage === 5 && step.stage === 5)" class="size-3.5" aria-hidden="true" />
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

          <!-- Stage 5 graduation ceremony banner -->
          <section
            v-if="currentStage === 5"
            data-testid="student-graduation-banner"
            class="flex flex-col gap-3 rounded-xl border border-emerald-200/90 bg-gradient-to-r from-emerald-50/90 via-teal-50/70 to-sky-50/70 px-4 py-3.5 sm:flex-row sm:items-center sm:justify-between dark:border-emerald-900/70 dark:from-emerald-950/35 dark:via-teal-950/25 dark:to-sky-950/25"
          >
            <div class="flex items-start gap-3 min-w-0">
              <span class="mt-0.5 inline-flex size-9 shrink-0 items-center justify-center rounded-full bg-emerald-600 text-white shadow-xs">
                <Award class="size-4.5" aria-hidden="true" />
              </span>
              <div class="space-y-0.5 min-w-0">
                <h3 class="text-sm font-semibold text-emerald-900 dark:text-emerald-200">
                  {{ info.reviewSubmitted ? '恭喜顺利结业拿证！感谢您的真实口碑评价' : '恭喜您顺利完成全部驾考科目，正式结业！' }}
                </h3>
                <p class="text-xs leading-relaxed text-emerald-800/90 dark:text-emerald-300/90">
                  {{ info.reviewSubmitted ? '祝您一路顺风、安全驾驶；如对平台服务有任何建议，欢迎随时反馈。' : '分享您对驾校与教练的真实学习体验，帮助更多学员透明选校选教练。' }}
                </p>
              </div>
            </div>
            <div class="flex flex-wrap items-center gap-2 shrink-0">
              <Button
                v-if="!info.reviewSubmitted && (info.canSubmitReview || store.user?.canSubmitReview)"
                type="button"
                size="sm"
                data-testid="student-graduation-review-cta"
                @click="reviewOpen = true"
              >
                <Star class="size-3.5" aria-hidden="true" />
                <span>立即评价驾校与教练</span>
              </Button>
              <Button
                type="button"
                size="sm"
                variant="outline"
                data-testid="student-go-feedback"
                @click="router.push({ path: '/app/messages', query: { tab: 'feedback' } })"
              >
                <span>意见反馈</span>
              </Button>
            </div>
          </section>

          <!-- Optional collapsible review box (collapsed by default so Agent gets primary viewport) -->
          <section
            v-if="reviewOpen && !info.reviewSubmitted && (info.canSubmitReview || store.user?.canSubmitReview)"
            aria-labelledby="student-review-title"
            class="rounded-xl border border-border bg-muted/25 p-4 space-y-3.5"
          >
            <div class="space-y-0.5">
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
      学生 Agent 主展示区：始终独立挂载在报名加载门控之外，占据页面核心视区。
    -->
    <div data-testid="driving-agent-primary-showcase" class="pt-1">
      <DrivingAgentPanel />
    </div>
  </div>
</template>

<script setup>
import { computed, onActivated, onMounted, onUnmounted, reactive, ref } from 'vue'
import { useRouter } from 'vue-router'
import { Award, CalendarClock, Check, CheckCircle2, GraduationCap, Loader2, Star } from 'lucide-vue-next'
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
const router = useRouter()

const loading = ref(true)
const refreshing = ref(false)
const reviewLoading = ref(false)
const reviewOpen = ref(false)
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
  if (currentStage.value === 5 && stage === 5) {
    return 'border-emerald-500 bg-emerald-500 text-white ring-4 ring-emerald-500/15'
  }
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
    reviewOpen.value = false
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

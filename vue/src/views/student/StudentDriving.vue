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
              data-testid="student-open-stage-review"
              :aria-expanded="String(stageReviewOpen)"
              @click="toggleStageReviewPanel"
            >
              <MessageSquarePlus class="size-3.5" aria-hidden="true" />
              <span>{{ stageReviewOpen ? '收起阶段评价' : '阶段评价' }}</span>
            </Button>
            <Button
              type="button"
              variant="outline"
              size="sm"
              data-testid="student-open-transfer"
              :aria-expanded="String(transferOpen)"
              @click="toggleTransferPanel"
            >
              <ArrowLeftRight class="size-3.5" aria-hidden="true" />
              <span>{{ transferOpen ? '收起异动申请' : '换教练 / 退学' }}</span>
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
              variant="outline"
              size="sm"
              data-testid="student-go-billing"
              @click="router.push('/app/billing')"
            >
              <Receipt class="size-3.5" aria-hidden="true" />
              <span>班型与学费</span>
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

          <!-- Collapsible stage review panel (lazy-loaded on demand) -->
          <section
            v-if="stageReviewOpen"
            data-testid="student-stage-review-panel"
            aria-labelledby="student-stage-review-title"
            class="rounded-xl border border-border bg-muted/25 p-4 space-y-4"
          >
            <div class="flex flex-wrap items-center justify-between gap-2">
              <div class="space-y-0.5">
                <h3 id="student-stage-review-title" class="text-sm font-semibold text-foreground">
                  分阶段教练与驾校评价
                </h3>
                <p class="text-xs text-muted-foreground">
                  达到对应学车阶段即可记录真实体验，每人每阶段限评一次。
                </p>
              </div>
              <Button type="button" variant="ghost" size="sm" :disabled="stageLoading" @click="loadStageReviews">
                刷新
              </Button>
            </div>

            <div v-if="stageLoading" class="text-xs text-muted-foreground">
              正在加载阶段评价记录...
            </div>
            <template v-else>
              <div class="grid grid-cols-1 gap-2.5 sm:grid-cols-3">
                <button
                  v-for="item in stageOptions"
                  :key="item.stageCode"
                  type="button"
                  :data-testid="`stage-option-${item.stageCode}`"
                  :disabled="!item.eligible || item.submitted"
                  class="rounded-lg border px-3 py-2.5 text-left transition-colors"
                  :class="stageForm.stageCode === item.stageCode && item.eligible && !item.submitted
                    ? 'border-primary bg-primary/5 text-foreground'
                    : 'border-border bg-card text-muted-foreground disabled:opacity-65'"
                  @click="stageForm.stageCode = item.stageCode"
                >
                  <div class="flex items-center justify-between gap-2">
                    <span class="text-xs font-semibold text-foreground">{{ item.label }}</span>
                    <span class="text-[11px] font-medium" :class="item.submitted ? 'text-emerald-600' : (item.eligible ? 'text-primary' : 'text-muted-foreground')">
                      {{ item.submitted ? '已评价' : (item.eligible ? '可评价' : '待解锁') }}
                    </span>
                  </div>
                  <p v-if="item.review?.content" class="mt-1 line-clamp-2 text-[11px] text-muted-foreground">
                    {{ item.review.content }}
                  </p>
                  <p v-if="item.review?.schoolReply" class="mt-1 text-[11px] text-primary">
                    驾校回复：{{ item.review.schoolReply }}
                  </p>
                </button>
              </div>

              <div v-if="hasEligibleStageToSubmit" class="space-y-3 border-t border-border/70 pt-3">
                <div class="grid max-w-xl grid-cols-1 gap-4 sm:grid-cols-2">
                  <div class="space-y-1.5">
                    <Label class="text-xs text-muted-foreground">驾校评分</Label>
                    <el-rate v-model="stageForm.schoolStars" />
                  </div>
                  <div class="space-y-1.5">
                    <Label class="text-xs text-muted-foreground">教练评分</Label>
                    <el-rate v-model="stageForm.coachStars" />
                  </div>
                </div>
                <div class="max-w-xl space-y-1.5">
                  <div class="flex items-center justify-between gap-2">
                    <Label for="stage-review-content" class="text-xs text-muted-foreground">本阶段学习感受</Label>
                    <span class="text-xs text-muted-foreground tabular-nums">{{ stageForm.content.length }} / 500</span>
                  </div>
                  <Textarea
                    id="stage-review-content"
                    v-model="stageForm.content"
                    data-testid="stage-review-content-input"
                    rows="3"
                    maxlength="500"
                    placeholder="请分享本阶段教学耐心度、练车安排等真实感受（请勿填写手机号或微信号）"
                  />
                </div>
                <div>
                  <Button
                    type="button"
                    size="sm"
                    data-testid="stage-review-submit-btn"
                    :disabled="stageSubmitting || !canSubmitSelectedStage"
                    @click="handleSubmitStageReview"
                  >
                    <Loader2 v-if="stageSubmitting" class="size-3.5 animate-spin" aria-hidden="true" />
                    <span>提交阶段评价</span>
                  </Button>
                </div>
              </div>
              <p v-else class="text-xs text-muted-foreground">
                当前可评阶段均已提交或尚未进入科目二，完成对应科目学习后可继续评价。
              </p>
            </template>
          </section>

          <!-- Collapsible student transfer / withdraw panel (lazy-loaded on demand) -->
          <section
            v-if="transferOpen"
            data-testid="student-transfer-panel"
            aria-labelledby="student-transfer-title"
            class="rounded-xl border border-border bg-muted/25 p-4 space-y-4"
          >
            <div class="flex flex-wrap items-center justify-between gap-2">
              <div class="space-y-0.5">
                <h3 id="student-transfer-title" class="text-sm font-semibold text-foreground">
                  学籍异动（换教练 / 退学申请）
                </h3>
                <p class="text-xs text-muted-foreground">
                  提交后由所属驾校审核办理；审批通过后将自动同步练车群与沟通会话。
                </p>
              </div>
              <Button type="button" variant="ghost" size="sm" :disabled="transferLoading" @click="loadTransferPanel">
                刷新
              </Button>
            </div>

            <div class="flex flex-wrap items-center gap-2">
              <Button
                type="button"
                size="sm"
                :variant="transferForm.requestType === 'CHANGE_COACH' ? 'default' : 'outline'"
                data-testid="transfer-type-CHANGE_COACH"
                :disabled="currentStage >= 5"
                @click="transferForm.requestType = 'CHANGE_COACH'"
              >
                更换带教教练
              </Button>
              <Button
                type="button"
                size="sm"
                :variant="transferForm.requestType === 'WITHDRAW' ? 'destructive' : 'outline'"
                data-testid="transfer-type-WITHDRAW"
                :disabled="currentStage >= 5"
                @click="transferForm.requestType = 'WITHDRAW'"
              >
                申请退学
              </Button>
            </div>

            <div v-if="currentStage >= 5" class="text-xs text-muted-foreground">
              您已顺利结业，无需办理换教练或退学申请。
            </div>
            <div v-else class="max-w-xl space-y-3">
              <div v-if="transferForm.requestType === 'CHANGE_COACH'" class="space-y-1.5">
                <Label for="transfer-coach-select" class="text-xs text-muted-foreground">选择本校目标教练</Label>
                <select
                  id="transfer-coach-select"
                  v-model="transferForm.toCoachId"
                  data-testid="transfer-coach-select"
                  class="flex h-9 w-full rounded-md border border-input bg-background px-3 py-1 text-xs shadow-xs focus-visible:outline-none focus-visible:ring-1 focus-visible:ring-ring"
                >
                  <option value="">请选择目标教练</option>
                  <option
                    v-for="coach in availableTargetCoaches"
                    :key="coach.coachId"
                    :value="String(coach.coachId)"
                  >
                    {{ coach.nickname || coach.username || `教练 #${coach.coachId}` }}{{ coach.specialty ? `（${coach.specialty}）` : '' }}
                  </option>
                </select>
              </div>

              <p
                v-else
                class="rounded-lg border border-amber-200 bg-amber-50/70 px-3 py-2 text-xs text-amber-800 dark:border-amber-900/70 dark:bg-amber-950/30 dark:text-amber-200"
              >
                退学申请经驾校批准后，将自动取消未开始的练车预约、关闭待审核报考，并退出原练车群；后续如需重新学车可再次报名。
              </p>

              <div class="space-y-1.5">
                <div class="flex items-center justify-between gap-2">
                  <Label for="transfer-reason-input" class="text-xs text-muted-foreground">申请原因</Label>
                  <span class="text-xs text-muted-foreground tabular-nums">{{ transferForm.reason.length }} / 512</span>
                </div>
                <Textarea
                  id="transfer-reason-input"
                  v-model="transferForm.reason"
                  data-testid="transfer-reason-input"
                  rows="2"
                  maxlength="512"
                  placeholder="请简要说明更换教练或退学原因（至少 2 字）"
                />
              </div>

              <div>
                <Button
                  type="button"
                  size="sm"
                  data-testid="student-transfer-submit-btn"
                  :disabled="transferSubmitting"
                  @click="handleSubmitTransfer"
                >
                  <Loader2 v-if="transferSubmitting" class="size-3.5 animate-spin" aria-hidden="true" />
                  <span>{{ transferForm.requestType === 'CHANGE_COACH' ? '提交换教练申请' : '提交退学申请' }}</span>
                </Button>
              </div>
            </div>

            <div class="space-y-2 border-t border-border/70 pt-3">
              <h4 class="text-xs font-semibold text-foreground">我的申请记录</h4>
              <div v-if="transferLoading" class="text-xs text-muted-foreground">加载中...</div>
              <p v-else-if="transferRecords.length === 0" class="text-xs text-muted-foreground">暂无学籍异动申请记录。</p>
              <ul v-else class="space-y-2">
                <li
                  v-for="row in transferRecords"
                  :key="row.id"
                  class="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-border bg-card px-3 py-2 text-xs"
                >
                  <div class="space-y-0.5 min-w-0">
                    <div class="flex flex-wrap items-center gap-2">
                      <span class="font-semibold text-foreground">
                        {{ row.requestType === 'CHANGE_COACH' ? '更换教练' : '申请退学' }}
                      </span>
                      <span v-if="row.requestType === 'CHANGE_COACH'" class="text-muted-foreground">
                        {{ row.fromCoachName || '原教练' }} → {{ row.toCoachName || `教练 #${row.toCoachId}` }}
                      </span>
                      <span class="rounded border border-border bg-muted px-1.5 py-0.5 text-[11px]">
                        {{ transferStatusLabel(row.status) }}
                      </span>
                    </div>
                    <p class="text-muted-foreground break-words">原因：{{ row.reason }}</p>
                    <p v-if="row.handleRemark" class="text-muted-foreground break-words">审批说明：{{ row.handleRemark }}</p>
                  </div>
                  <Button
                    v-if="row.status === 'PENDING'"
                    type="button"
                    variant="ghost"
                    size="sm"
                    class="h-7 px-2 text-xs text-destructive"
                    :data-testid="`student-transfer-cancel-${row.id}`"
                    @click="handleCancelTransfer(row.id)"
                  >
                    撤销申请
                  </Button>
                </li>
              </ul>
            </div>
          </section>
        </div>

        <WsEmptyState
          v-else
          title="尚未报名驾校"
          description="前往门户首页查看口碑驾校与教练榜单，完成在线报名后即可追踪学车阶段。"
        >
          <template #action>
            <div class="flex flex-wrap items-center justify-center gap-2">
              <Button
                type="button"
                size="sm"
                @click="router.push({ path: '/', query: { scroll: 'enroll' } })"
              >
                去首页报名
              </Button>
              <Button
                type="button"
                variant="outline"
                size="sm"
                data-testid="student-empty-go-billing"
                @click="router.push('/app/billing')"
              >
                <Receipt class="size-3.5" aria-hidden="true" />
                <span>班型与学费</span>
              </Button>
            </div>
          </template>
        </WsEmptyState>
      </CardContent>
    </Card>

    <PassRateGaugeCard
      v-if="!loading && !loadError && info?.enrolled"
      :subject="defaultPredictionSubject"
      data-testid="student-driving-pass-rate"
    />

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
import { ArrowLeftRight, Award, CalendarClock, Check, CheckCircle2, GraduationCap, Loader2, MessageSquarePlus, Receipt, Star } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import { studentEnrollment, studentReview } from '@/api/biz'
import {
  cancelStudentTransfer,
  createStudentTransfer,
  fetchMyStageReviews,
  fetchSameSchoolCoaches,
  fetchStudentTransfers,
  submitStageReview,
} from '@/api/reviewOps'
import { isHandledApiError } from '@/api/request'
import DrivingAgentPanel from '@/components/DrivingAgentPanel.vue'
import PassRateGaugeCard from '@/components/exam/PassRateGaugeCard.vue'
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

const stageReviewOpen = ref(false)
const stageLoading = ref(false)
const stageSubmitting = ref(false)
const stageOptions = ref([])
const stageForm = reactive({ stageCode: 'SUBJECT2', schoolStars: 5, coachStars: 5, content: '' })

const transferOpen = ref(false)
const transferLoading = ref(false)
const transferSubmitting = ref(false)
const transferRecords = ref([])
const schoolCoaches = ref([])
const transferForm = reactive({ requestType: 'CHANGE_COACH', toCoachId: '', reason: '' })

let latestLoadId = 0
let hasLoadedOnce = false
let disposed = false

const currentStage = computed(() => {
  const num = Number(store.user?.learningStage)
  if (!Number.isInteger(num) || num < 1) return 1
  return Math.min(5, num)
})

const defaultPredictionSubject = computed(() => {
  const stage = currentStage.value
  if (stage === 1) return 'SUBJECT1'
  if (stage === 2) return 'SUBJECT2'
  if (stage === 3) return 'SUBJECT3'
  return 'SUBJECT4'
})

const hasEligibleStageToSubmit = computed(() =>
  stageOptions.value.some((item) => item.eligible && !item.submitted),
)

const canSubmitSelectedStage = computed(() =>
  stageOptions.value.some((item) => item.stageCode === stageForm.stageCode && item.eligible && !item.submitted),
)

const availableTargetCoaches = computed(() => {
  const currentCoachId = info.value?.coachId
  return schoolCoaches.value.filter((c) => c && c.coachId != null && c.coachId !== currentCoachId)
})

function transferStatusLabel(status) {
  if (status === 'PENDING') return '待驾校审批'
  if (status === 'APPROVED') return '已通过'
  if (status === 'REJECTED') return '已驳回'
  if (status === 'CANCELLED') return '已撤销'
  return status || '—'
}

async function loadStageReviews() {
  if (stageLoading.value || disposed) return
  stageLoading.value = true
  try {
    const res = await fetchMyStageReviews()
    if (disposed) return
    const list = Array.isArray(res?.stages) ? res.stages : []
    stageOptions.value = list
    const firstEligible = list.find((item) => item.eligible && !item.submitted)
    if (firstEligible) {
      stageForm.stageCode = firstEligible.stageCode
    }
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '加载阶段评价失败')
    }
  } finally {
    if (!disposed) stageLoading.value = false
  }
}

function toggleStageReviewPanel() {
  stageReviewOpen.value = !stageReviewOpen.value
  if (stageReviewOpen.value) {
    transferOpen.value = false
    void loadStageReviews()
  }
}

async function handleSubmitStageReview() {
  if (stageSubmitting.value || !canSubmitSelectedStage.value) return
  stageSubmitting.value = true
  try {
    await submitStageReview({
      stageCode: stageForm.stageCode,
      schoolStars: stageForm.schoolStars,
      coachStars: stageForm.coachStars,
      content: stageForm.content.trim(),
    })
    if (disposed) return
    ElMessage.success('阶段评价提交成功')
    stageForm.content = ''
    await loadStageReviews()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '阶段评价提交失败')
    }
  } finally {
    if (!disposed) stageSubmitting.value = false
  }
}

async function loadTransferPanel() {
  if (transferLoading.value || disposed) return
  transferLoading.value = true
  try {
    const [transfersRes, coachesRes] = await Promise.all([
      fetchStudentTransfers({ current: 1, size: 10 }),
      fetchSameSchoolCoaches(),
    ])
    if (disposed) return
    transferRecords.value = Array.isArray(transfersRes?.records) ? transfersRes.records : []
    schoolCoaches.value = Array.isArray(coachesRes) ? coachesRes : []
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '加载学籍异动数据失败')
    }
  } finally {
    if (!disposed) transferLoading.value = false
  }
}

function toggleTransferPanel() {
  transferOpen.value = !transferOpen.value
  if (transferOpen.value) {
    stageReviewOpen.value = false
    void loadTransferPanel()
  }
}

async function handleSubmitTransfer() {
  if (transferSubmitting.value) return
  const reason = transferForm.reason.trim()
  if (reason.length < 2) {
    ElMessage.warning('请填写至少 2 字的申请原因')
    return
  }
  const isChangeCoach = transferForm.requestType === 'CHANGE_COACH'
  const toCoachId = isChangeCoach && transferForm.toCoachId ? Number(transferForm.toCoachId) : null
  if (isChangeCoach && !toCoachId) {
    ElMessage.warning('请选择目标教练')
    return
  }
  transferSubmitting.value = true
  try {
    await createStudentTransfer({
      requestType: transferForm.requestType,
      toCoachId: isChangeCoach ? toCoachId : null,
      reason,
    })
    if (disposed) return
    ElMessage.success('申请已提交，请等待驾校审核')
    transferForm.reason = ''
    transferForm.toCoachId = ''
    await loadTransferPanel()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '提交申请失败')
    }
  } finally {
    if (!disposed) transferSubmitting.value = false
  }
}

async function handleCancelTransfer(id) {
  try {
    await cancelStudentTransfer(id)
    if (disposed) return
    ElMessage.success('已撤销申请')
    await loadTransferPanel()
  } catch (e) {
    if (!disposed && !isHandledApiError(e)) {
      ElMessage.error(e?.message || '撤销申请失败')
    }
  }
}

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

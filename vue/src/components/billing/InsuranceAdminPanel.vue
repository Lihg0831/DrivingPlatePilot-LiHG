<template>
  <div data-testid="insurance-admin-panel" class="space-y-5">
    <!-- Top: Pass Rate Calibration & Brier Score -->
    <section class="rounded-xl border border-border bg-card p-4 sm:p-5 shadow-xs space-y-4">
      <div class="flex flex-wrap items-center justify-between gap-2">
        <div class="flex items-center gap-2 min-w-0">
          <span class="flex size-7 shrink-0 items-center justify-center rounded-lg bg-blue-50 text-blue-600 dark:bg-blue-950/60 dark:text-blue-400">
            <Activity class="size-4" aria-hidden="true" />
          </span>
          <div class="min-w-0">
            <h3 class="text-sm font-semibold text-foreground">通过率预测校准偏差面板</h3>
            <p class="text-[11px] text-muted-foreground">
              仅统计已回写实际考试结果的非冷启动样本，衡量预测概率与真实通过率校准度
            </p>
          </div>
        </div>
        <Button type="button" variant="outline" size="sm" :disabled="loadingCalibration" data-testid="calibration-refresh-btn" @click="loadCalibration">
          <RefreshCw class="size-3.5" :class="{ 'animate-spin': loadingCalibration }" aria-hidden="true" />
          <span>刷新校准</span>
        </Button>
      </div>

      <WsErrorBanner v-if="calibrationError" :message="calibrationError" :loading="loadingCalibration" test-id="calibration-error" @retry="loadCalibration" />

      <div v-else-if="loadingCalibration && !calibration" class="grid grid-cols-2 sm:grid-cols-4 gap-3" aria-busy="true">
        <Skeleton v-for="i in 4" :key="i" class="h-16 w-full rounded-lg" />
      </div>

      <template v-else-if="calibration">
        <div class="grid grid-cols-2 gap-3 lg:grid-cols-4" data-testid="calibration-summary-cards">
          <div class="rounded-lg border border-border bg-muted/25 px-3 py-2.5">
            <div class="text-[11px] text-muted-foreground">已评估样本数</div>
            <div class="mt-0.5 text-lg font-bold tabular-nums text-foreground" data-testid="calibration-total-samples">
              {{ calibration.totalEvaluatedSamples ?? 0 }}
            </div>
          </div>
          <div class="rounded-lg border border-border bg-muted/25 px-3 py-2.5">
            <div class="text-[11px] text-muted-foreground">Brier Score（越低越好）</div>
            <div class="mt-0.5 text-lg font-bold tabular-nums text-blue-600 dark:text-blue-400" data-testid="calibration-brier-score">
              {{ formatBrier(calibration.overallBrierScore) }}
            </div>
          </div>
          <div class="rounded-lg border border-border bg-muted/25 px-3 py-2.5">
            <div class="text-[11px] text-muted-foreground">置信区间命中率</div>
            <div class="mt-0.5 text-lg font-bold tabular-nums text-emerald-700 dark:text-emerald-400" data-testid="calibration-hit-rate">
              {{ formatPct(calibration.overallIntervalHitRate) }}
            </div>
          </div>
          <div class="rounded-lg border border-border bg-muted/25 px-3 py-2.5">
            <div class="text-[11px] text-muted-foreground">总体校准偏差（预测 - 实际）</div>
            <div class="mt-0.5 text-lg font-bold tabular-nums" :class="biasToneClass(calibration.overallCalibrationBias)" data-testid="calibration-overall-bias">
              {{ formatSignedPct(calibration.overallCalibrationBias) }}
            </div>
          </div>
        </div>

        <!-- Pure SVG/CSS Comparison Chart: Predicted vs Actual Pass Rate per Subject -->
        <div v-if="(calibration.subjects || []).length" class="rounded-xl border border-border/80 bg-muted/15 p-3.5 space-y-3">
          <div class="flex flex-wrap items-center justify-between gap-2 text-xs">
            <span class="font-semibold text-foreground">分科目预测均值 vs 实际通过率对比</span>
            <div class="flex items-center gap-3 text-[11px] text-muted-foreground">
              <span class="inline-flex items-center gap-1"><span class="size-2.5 rounded-xs bg-blue-500" />预测均值</span>
              <span class="inline-flex items-center gap-1"><span class="size-2.5 rounded-xs bg-emerald-500" />实际通过率</span>
            </div>
          </div>

          <svg
            :viewBox="`0 0 560 ${svgChartHeight}`"
            class="w-full overflow-visible"
            role="img"
            aria-label="分科目预测均值与实际通过率对比图"
            data-testid="calibration-svg-chart"
          >
            <line x1="110" y1="6" x2="110" :y2="svgChartHeight - 18" stroke="currentColor" class="text-border" stroke-width="1" />
            <g v-for="(item, idx) in calibration.subjects" :key="item.subject" :transform="`translate(0, ${10 + idx * 46})`">
              <text x="0" y="15" class="fill-foreground text-[12px] font-medium" style="font-size: 12px;">
                {{ item.subjectLabel || item.subject }}
              </text>
              <text x="0" y="30" class="fill-muted-foreground text-[10px]" style="font-size: 10px;">
                n={{ item.sampleCount }} · Brier {{ formatBrier(item.brierScore) }}
              </text>
              <rect x="110" y="4" width="330" height="10" rx="5" fill="currentColor" class="text-muted/50" />
              <rect x="110" y="4" :width="barWidth(item.avgPredictedRate)" height="10" rx="5" fill="#3b82f6" />
              <text :x="116 + barWidth(item.avgPredictedRate)" y="13" class="fill-foreground tabular-nums" style="font-size: 10.5px;">
                {{ formatPct(item.avgPredictedRate) }}
              </text>
              <rect x="110" y="19" width="330" height="10" rx="5" fill="currentColor" class="text-muted/50" />
              <rect x="110" y="19" :width="barWidth(item.actualPassRate)" height="10" rx="5" fill="#10b981" />
              <text :x="116 + barWidth(item.actualPassRate)" y="28" class="fill-foreground tabular-nums" style="font-size: 10.5px;">
                {{ formatPct(item.actualPassRate) }}（偏差 {{ formatSignedPct(item.calibrationBias) }}）
              </text>
            </g>
          </svg>
        </div>

        <WsEmptyState v-else title="暂无已回写对比样本" description="当学员在考场登记真实考试结果（PASSED / FAILED）后，将自动沉淀校准偏差对比。" />
      </template>
    </section>

    <!-- Bottom: Exam Insurance Claims Audit Table -->
    <section class="rounded-xl border border-border bg-card p-4 sm:p-5 shadow-xs space-y-4">
      <div class="flex flex-wrap items-center justify-between gap-2">
        <div class="flex items-center gap-2 min-w-0">
          <span class="flex size-7 shrink-0 items-center justify-center rounded-lg bg-emerald-50 text-emerald-600 dark:bg-emerald-950/60 dark:text-emerald-400">
            <ShieldCheck class="size-4" aria-hidden="true" />
          </span>
          <div>
            <h3 class="text-sm font-semibold text-foreground">考试险理赔审核队列</h3>
            <p class="text-[11px] text-muted-foreground">审核学员提交的挂科凭证与理赔申请，支持批准、标记赔付及驳回补传</p>
          </div>
        </div>
        <div class="flex flex-wrap items-center gap-1.5">
          <Button
            v-for="item in CLAIM_STATUS_FILTERS"
            :key="item.value || 'ALL'"
            type="button"
            size="sm"
            class="h-7 px-2.5 text-xs"
            :variant="claimStatusFilter === item.value ? 'default' : 'outline'"
            :data-testid="`claim-filter-${item.value || 'ALL'}`"
            @click="claimStatusFilter = item.value; loadClaims()"
          >
            {{ item.label }}
          </Button>
        </div>
      </div>

      <WsErrorBanner v-if="claimsError" :message="claimsError" :loading="loadingClaims" test-id="claims-error" @retry="loadClaims" />

      <div v-else-if="loadingClaims && claims.length === 0" class="space-y-2.5" aria-busy="true">
        <Skeleton v-for="i in 3" :key="i" class="h-16 w-full rounded-lg" />
      </div>

      <WsEmptyState v-else-if="claims.length === 0" title="暂无理赔申请" description="当前筛选条件下没有需要处理的考试险理赔记录。" />

      <div v-else class="divide-y divide-border rounded-xl border border-border" data-testid="admin-claims-list">
        <div v-for="claim in claims" :key="claim.id" :data-testid="`admin-claim-row-${claim.id}`" class="flex flex-wrap items-center justify-between gap-3 px-4 py-3 text-xs">
          <div class="space-y-1 min-w-0">
            <div class="flex flex-wrap items-center gap-2">
              <span class="font-mono font-semibold text-foreground">{{ claim.claimNo }}</span>
              <Badge variant="outline" class="text-[10.5px]" :class="claimBadgeClass(claim.status)">
                {{ claimStatusLabel(claim.status) }}
              </Badge>
              <span class="text-muted-foreground">保单 {{ claim.policyNo || `#${claim.policyId}` }}</span>
              <span class="font-medium text-foreground">{{ claim.studentName || `学员 #${claim.studentId}` }}</span>
            </div>
            <div class="flex flex-wrap items-center gap-2 text-muted-foreground">
              <span>{{ claim.examSubjectLabel || claim.examSubject || '科目未知' }}</span>
              <span v-if="claim.examDate" class="tabular-nums">考试日 {{ claim.examDate }}</span>
              <span>理赔金额 <strong class="text-foreground tabular-nums">¥{{ formatMoney(claim.claimYuan) }}</strong></span>
              <span v-if="claim.reviewerNote">备注：{{ claim.reviewerNote }}</span>
            </div>
          </div>

          <div class="flex flex-wrap items-center gap-2 shrink-0">
            <Button
              v-if="claim.evidenceUrl"
              type="button"
              variant="outline"
              size="sm"
              class="h-7 px-2 text-xs"
              :data-testid="`claim-evidence-btn-${claim.id}`"
              @click="evidencePreviewUrl = claim.evidenceUrl; evidenceDlgOpen = true"
            >
              <ImageIcon class="size-3.5" aria-hidden="true" />
              <span>查看凭证</span>
            </Button>

            <template v-if="claim.status === 'SUBMITTED'">
              <Button type="button" size="sm" class="h-7 px-2.5 text-xs" :data-testid="`claim-approve-btn-${claim.id}`" @click="openReviewDlg(claim, 'APPROVED')">
                同意理赔
              </Button>
              <Button type="button" variant="outline" size="sm" class="h-7 px-2.5 text-xs text-emerald-700 border-emerald-300" :data-testid="`claim-pay-btn-${claim.id}`" @click="openReviewDlg(claim, 'PAID')">
                同意并打款
              </Button>
              <Button type="button" variant="ghost" size="sm" class="h-7 px-2 text-xs text-destructive" :data-testid="`claim-reject-btn-${claim.id}`" @click="openReviewDlg(claim, 'REJECTED')">
                驳回
              </Button>
            </template>

            <Button
              v-else-if="claim.status === 'APPROVED'"
              type="button"
              size="sm"
              class="h-7 px-2.5 text-xs"
              :data-testid="`claim-mark-paid-btn-${claim.id}`"
              @click="openReviewDlg(claim, 'PAID')"
            >
              确认已赔付
            </Button>
          </div>
        </div>
      </div>
    </section>

    <!-- Evidence Image Preview Dialog -->
    <Dialog v-model:open="evidenceDlgOpen">
      <DialogContent class="max-w-[92vw] sm:max-w-lg">
        <DialogHeader>
          <DialogTitle>理赔凭证图片预览</DialogTitle>
          <DialogDescription class="text-xs">核验学员上传的官方成绩截图或补考缴费单据。</DialogDescription>
        </DialogHeader>
        <div class="flex items-center justify-center rounded-lg border border-border bg-muted/20 p-2">
          <img v-if="evidencePreviewUrl" :src="evidencePreviewUrl" alt="理赔凭证" class="max-h-[60vh] w-auto rounded object-contain" />
        </div>
      </DialogContent>
    </Dialog>

    <!-- Claim Review Dialog -->
    <Dialog v-model:open="reviewDlgOpen">
      <DialogContent class="max-w-[92vw] sm:max-w-md">
        <DialogHeader>
          <DialogTitle>审核考试险理赔</DialogTitle>
          <DialogDescription class="text-xs">
            理赔单 {{ reviewTarget?.claimNo }} · 结论：{{ claimDecisionLabel(reviewForm.decision) }}
          </DialogDescription>
        </DialogHeader>
        <div class="space-y-3 text-xs">
          <div class="space-y-1">
            <Label>审核备注（选填）</Label>
            <Textarea v-model="reviewForm.reviewerNote" rows="3" maxlength="255" placeholder="填写核验说明或驳回原因" data-testid="claim-review-note-input" />
          </div>
        </div>
        <DialogFooter>
          <Button type="button" variant="outline" size="sm" @click="reviewDlgOpen = false">取消</Button>
          <Button type="button" size="sm" :disabled="reviewing" data-testid="claim-review-submit-btn" @click="submitReview">
            <Loader2 v-if="reviewing" class="size-3.5 animate-spin" aria-hidden="true" />
            <span>{{ reviewing ? '提交中...' : '确认提交' }}</span>
          </Button>
        </DialogFooter>
      </DialogContent>
    </Dialog>
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { Activity, Image as ImageIcon, Loader2, RefreshCw, ShieldCheck } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import { fetchCalibrationStats, listInsuranceClaims, reviewInsuranceClaim } from '@/api/insurance'
import { isHandledApiError } from '@/api/request'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Dialog, DialogContent, DialogDescription, DialogFooter, DialogHeader, DialogTitle } from '@/components/ui/dialog'
import { Label } from '@/components/ui/label'
import { Skeleton } from '@/components/ui/skeleton'
import { Textarea } from '@/components/ui/textarea'
import { WsEmptyState, WsErrorBanner } from '@/components/workspace'

const CLAIM_STATUS_FILTERS = [
  { value: '', label: '全部' },
  { value: 'SUBMITTED', label: '待审核' },
  { value: 'TODO', label: '待提交凭证' },
  { value: 'APPROVED', label: '已通过' },
  { value: 'PAID', label: '已赔付' },
  { value: 'REJECTED', label: '已驳回' },
]

const loadingCalibration = ref(false)
const calibrationError = ref('')
const calibration = ref(null)

const loadingClaims = ref(false)
const claimsError = ref('')
const claimStatusFilter = ref('')
const claims = ref([])

const evidenceDlgOpen = ref(false)
const evidencePreviewUrl = ref('')

const reviewDlgOpen = ref(false)
const reviewTarget = ref(null)
const reviewing = ref(false)
const reviewForm = reactive({ decision: 'APPROVED', reviewerNote: '' })

const svgChartHeight = computed(() => {
  const count = Array.isArray(calibration.value?.subjects) ? calibration.value.subjects.length : 0
  return Math.max(80, count * 46 + 24)
})

function barWidth(pct) {
  const num = Number(pct ?? 0)
  if (!Number.isFinite(num) || num <= 0) return 0
  return Math.min(330, Math.round((num / 100) * 330))
}

function formatBrier(val) {
  const num = Number(val ?? 0)
  return Number.isFinite(num) ? num.toFixed(4) : '0.0000'
}

function formatPct(val) {
  const num = Number(val ?? 0)
  return Number.isFinite(num) ? `${num.toFixed(1)}%` : '0.0%'
}

function formatSignedPct(val) {
  const num = Number(val ?? 0)
  if (!Number.isFinite(num)) return '0.0%'
  return `${num > 0 ? '+' : ''}${num.toFixed(1)}%`
}

function formatMoney(val) {
  const num = Number(val ?? 0)
  return Number.isFinite(num) ? num.toFixed(2) : '0.00'
}

function biasToneClass(val) {
  const abs = Math.abs(Number(val ?? 0))
  if (abs <= 5) return 'text-emerald-700 dark:text-emerald-400'
  if (abs <= 12) return 'text-amber-700 dark:text-amber-400'
  return 'text-rose-600 dark:text-rose-400'
}

function claimStatusLabel(status) {
  return ({
    TODO: '待提交凭证',
    SUBMITTED: '待管理员审核',
    APPROVED: '已通过待打款',
    PAID: '已赔付',
    REJECTED: '已驳回',
  })[status] || status || '—'
}

function claimBadgeClass(status) {
  if (status === 'PAID' || status === 'APPROVED') return 'border-emerald-200 bg-emerald-50 text-emerald-700'
  if (status === 'SUBMITTED') return 'border-blue-200 bg-blue-50 text-blue-700'
  if (status === 'TODO') return 'border-amber-200 bg-amber-50 text-amber-800'
  return 'border-rose-200 bg-rose-50 text-rose-700'
}

function claimDecisionLabel(decision) {
  return ({ APPROVED: '同意理赔', PAID: '同意并标记已赔付', REJECTED: '驳回（允许补传）' })[decision] || decision
}

async function loadCalibration() {
  loadingCalibration.value = true
  calibrationError.value = ''
  try {
    calibration.value = await fetchCalibrationStats({ silentError: true })
  } catch (err) {
    calibrationError.value = err?.displayMessage || err?.message || '校准统计加载失败'
  } finally {
    loadingCalibration.value = false
  }
}

async function loadClaims() {
  loadingClaims.value = true
  claimsError.value = ''
  try {
    const params = claimStatusFilter.value ? { status: claimStatusFilter.value } : {}
    const res = await listInsuranceClaims(params, { silentError: true })
    claims.value = Array.isArray(res) ? res : []
  } catch (err) {
    claimsError.value = err?.displayMessage || err?.message || '理赔列表加载失败'
  } finally {
    loadingClaims.value = false
  }
}

async function loadAll() {
  await Promise.all([loadCalibration(), loadClaims()])
}

function openReviewDlg(claim, decision) {
  reviewTarget.value = claim
  reviewForm.decision = decision
  reviewForm.reviewerNote = ''
  reviewDlgOpen.value = true
}

async function submitReview() {
  if (!reviewTarget.value || reviewing.value) return
  reviewing.value = true
  try {
    await reviewInsuranceClaim(reviewTarget.value.id, {
      decision: reviewForm.decision,
      reviewerNote: reviewForm.reviewerNote.trim() || undefined,
    })
    ElMessage.success('理赔审核状态已更新')
    reviewDlgOpen.value = false
    await loadClaims()
  } catch (err) {
    if (!isHandledApiError(err)) {
      ElMessage.error(err?.message || '理赔审核提交失败')
    }
  } finally {
    reviewing.value = false
  }
}

onMounted(() => {
  void loadAll()
})

defineExpose({
  loadAll,
  loadCalibration,
  loadClaims,
  calibration,
  claims,
})
</script>

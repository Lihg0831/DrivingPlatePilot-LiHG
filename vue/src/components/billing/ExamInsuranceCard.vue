<template>
  <section
    data-testid="exam-insurance-card"
    aria-label="不过包赔考试险保障"
    class="rounded-xl border border-border bg-card p-4 sm:p-5 shadow-xs space-y-4"
  >
    <div class="flex flex-wrap items-center justify-between gap-2">
      <div class="flex items-center gap-2 min-w-0">
        <span class="flex size-7 shrink-0 items-center justify-center rounded-lg bg-emerald-50 text-emerald-600 dark:bg-emerald-950/60 dark:text-emerald-400">
          <ShieldCheck class="size-4" aria-hidden="true" />
        </span>
        <div class="min-w-0">
          <h3 class="text-sm font-semibold text-foreground">「不过包赔」考试险与理赔中心</h3>
          <p class="text-[11px] text-muted-foreground">
            自愿加购保障，未通过考试自动生成理赔待办，上传补考费凭证即可申请赔付
          </p>
        </div>
      </div>

      <span
        v-if="showLowPassRateHint"
        data-testid="insurance-low-rate-advisory"
        class="rounded-full border border-amber-300 bg-amber-50 px-2.5 py-0.5 text-[11px] font-medium text-amber-800 dark:border-amber-800 dark:bg-amber-950/50 dark:text-amber-300"
      >
        当前预测通过率低于 80%，可按需加购考试保障
      </span>
    </div>

    <!-- Optional Standalone Insurance Offer (NEVER pre-checked) -->
    <div
      v-if="showOffer && quote"
      data-testid="insurance-offer-box"
      class="rounded-xl border border-border/80 bg-muted/25 p-3.5 space-y-3 text-xs"
    >
      <div class="flex flex-wrap items-start justify-between gap-2">
        <div class="space-y-1">
          <div class="font-semibold text-foreground">
            {{ quote.subjectLabel || subjectText }} · 考试不过包赔保障（{{ quote.validDays }} 天有效）
          </div>
          <p class="leading-relaxed text-muted-foreground">{{ quote.termsSummary }}</p>
        </div>
        <div class="text-right shrink-0">
          <div class="text-base font-bold tabular-nums text-blue-600 dark:text-blue-400">
            ¥{{ formatMoney(quote.premiumYuan) }}
          </div>
          <div class="text-[11px] text-muted-foreground tabular-nums">
            最高赔付 ¥{{ formatMoney(quote.coverageYuan) }}
          </div>
        </div>
      </div>

      <label class="flex items-start gap-2 rounded-lg border border-border bg-background px-3 py-2 cursor-pointer">
        <input
          v-model="agreedToTerms"
          type="checkbox"
          data-testid="insurance-agree-checkbox"
          class="mt-0.5 size-4 accent-blue-600"
        />
        <span class="leading-relaxed text-foreground">
          我已知晓并自愿购买本「不过包赔」考试险（系统绝不默认勾选），确认保障条款与等待期（{{ quote.waitingDays }} 天）后发起投保。
        </span>
      </label>

      <div class="flex flex-wrap items-center justify-between gap-2">
        <span class="text-[11px] text-muted-foreground">{{ quote.disclaimer }}</span>
        <button
          type="button"
          data-testid="insurance-purchase-btn"
          :disabled="!agreedToTerms || purchasing"
          class="inline-flex items-center gap-1.5 rounded-md bg-primary px-3 py-1.5 text-xs font-medium text-primary-foreground hover:bg-primary/90 cursor-pointer disabled:opacity-50"
          @click="handlePurchasePolicy"
        >
          <Loader2 v-if="purchasing" class="size-3.5 animate-spin" aria-hidden="true" />
          <span>{{ purchasing ? '投保确认中...' : `自愿投保 ¥${formatMoney(quote.premiumYuan)}` }}</span>
        </button>
      </div>
    </div>

    <!-- Active / Historical Policies -->
    <div v-if="policies.length" class="space-y-2" data-testid="insurance-policy-list">
      <div class="text-xs font-semibold text-foreground">我的考试险保单</div>
      <div class="grid grid-cols-1 gap-2.5 sm:grid-cols-2">
        <div
          v-for="pol in policies"
          :key="pol.id"
          :data-testid="`insurance-policy-${pol.id}`"
          class="rounded-lg border border-border bg-background px-3 py-2.5 text-xs space-y-1"
        >
          <div class="flex items-center justify-between gap-2">
            <span class="font-mono font-semibold text-foreground">{{ pol.policyNo }}</span>
            <span
              class="rounded-full border px-2 py-0.5 text-[10.5px] font-medium"
              :class="policyStatusClass(pol.status)"
            >
              {{ policyStatusLabel(pol.status) }}
            </span>
          </div>
          <div class="text-muted-foreground">
            保障范围：{{ pol.subjectLabel || pol.subject }} · 保额 ¥{{ formatMoney(pol.coverageYuan) }}
          </div>
          <div class="text-[11px] text-muted-foreground tabular-nums">
            有效期至 {{ pol.expiresAt || '—' }}
          </div>
        </div>
      </div>
    </div>

    <!-- Claims List & Evidence Upload -->
    <div v-if="claims.length" class="space-y-2" data-testid="insurance-claim-list">
      <div class="text-xs font-semibold text-foreground">理赔待办与进度</div>
      <div class="space-y-2.5">
        <div
          v-for="clm in claims"
          :key="clm.id"
          :data-testid="`insurance-claim-${clm.id}`"
          class="rounded-lg border border-border bg-background px-3 py-3 text-xs space-y-2"
        >
          <div class="flex flex-wrap items-center justify-between gap-2">
            <div class="flex flex-wrap items-center gap-2">
              <span class="font-mono font-semibold text-foreground">{{ clm.claimNo }}</span>
              <span
                class="rounded-full border px-2 py-0.5 text-[10.5px] font-medium"
                :class="claimStatusClass(clm.status)"
              >
                {{ claimStatusLabel(clm.status) }}
              </span>
              <span class="text-muted-foreground">
                {{ clm.examSubjectLabel || clm.examSubject || '考试未通过' }}
                <template v-if="clm.examDate">（{{ clm.examDate }}）</template>
              </span>
            </div>
            <span class="font-semibold tabular-nums text-foreground">
              可赔付 ¥{{ formatMoney(clm.claimYuan) }}
            </span>
          </div>

          <p v-if="clm.reviewerNote" class="text-[11px] text-muted-foreground">
            备注说明：{{ clm.reviewerNote }}
          </p>

          <div
            v-if="clm.status === 'TODO' || clm.status === 'REJECTED'"
            class="flex flex-wrap items-center gap-2 border-t border-border/70 pt-2"
          >
            <label class="inline-flex items-center gap-1.5 rounded-md border border-border bg-muted/30 px-2.5 py-1 text-[11px] font-medium text-foreground cursor-pointer hover:bg-muted">
              <Upload class="size-3.5" aria-hidden="true" />
              <span>{{ uploadingClaimId === clm.id ? '上传中...' : (claimEvidenceMap[clm.id] ? '已上传凭证（可重传）' : '上传补考/成绩凭证') }}</span>
              <input
                type="file"
                accept="image/jpeg,image/png,image/webp"
                class="sr-only"
                :data-testid="`insurance-claim-file-${clm.id}`"
                @change="handleEvidenceFileChange(clm.id, $event)"
              />
            </label>

            <input
              v-model="claimNotes[clm.id]"
              type="text"
              maxlength="200"
              placeholder="补充理赔说明（选填）"
              class="h-7 min-w-44 flex-1 rounded-md border border-input bg-background px-2 text-[11px]"
            />

            <button
              type="button"
              :data-testid="`insurance-claim-submit-${clm.id}`"
              :disabled="!claimEvidenceMap[clm.id] || submittingClaimId === clm.id"
              class="inline-flex items-center gap-1 rounded-md bg-primary px-2.5 py-1 text-[11px] font-medium text-primary-foreground hover:bg-primary/90 cursor-pointer disabled:opacity-50"
              @click="handleSubmitClaim(clm)"
            >
              <Loader2 v-if="submittingClaimId === clm.id" class="size-3 animate-spin" aria-hidden="true" />
              <span>提交理赔申请</span>
            </button>
          </div>
        </div>
      </div>
    </div>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue'
import { Loader2, ShieldCheck, Upload } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import {
  fetchInsuranceQuote,
  fetchMyInsurancePolicies,
  purchaseInsurancePolicy,
  submitInsuranceClaim,
} from '@/api/insurance'
import { isHandledApiError } from '@/api/request'
import { uploadMediaFile } from '@/api/storage'

const props = defineProps({
  subject: { type: String, default: 'SUBJECT2' },
  examRegId: { type: [Number, String], default: null },
  predictedPassRate: { type: [Number, String], default: null },
  showOffer: { type: Boolean, default: true },
  autoLoad: { type: Boolean, default: true },
})

const emit = defineEmits(['policy-issued', 'claim-submitted'])

const quote = ref(null)
const policies = ref([])
const claims = ref([])
const agreedToTerms = ref(false)
const purchasing = ref(false)
const uploadingClaimId = ref(null)
const submittingClaimId = ref(null)
const claimEvidenceMap = reactive({})
const claimNotes = reactive({})

let disposed = false

const subjectText = computed(() => ({
  ALL: '全科目',
  SUBJECT1: '科目一',
  SUBJECT2: '科目二',
  SUBJECT3: '科目三',
  SUBJECT4: '科目四',
})[String(props.subject || '').toUpperCase()] || '科目二')

const showLowPassRateHint = computed(() => {
  if (!props.showOffer || props.predictedPassRate == null || props.predictedPassRate === '') return false
  const num = Number(props.predictedPassRate)
  return Number.isFinite(num) && num < 80
})

function formatMoney(val) {
  const num = Number(val ?? 0)
  return Number.isFinite(num) ? num.toFixed(2) : '0.00'
}

function policyStatusLabel(status) {
  return ({
    ACTIVE: '保障生效中',
    CLAIMED: '已获理赔',
    EXPIRED: '已到期',
    CANCELLED: '已退保/作废',
  })[status] || status || '—'
}

function policyStatusClass(status) {
  if (status === 'ACTIVE') return 'border-emerald-200 bg-emerald-50 text-emerald-700'
  if (status === 'CLAIMED') return 'border-blue-200 bg-blue-50 text-blue-700'
  return 'border-border bg-muted text-muted-foreground'
}

function claimStatusLabel(status) {
  return ({
    TODO: '待提交凭证',
    SUBMITTED: '平台审核中',
    APPROVED: '已审核通过',
    PAID: '已赔付',
    REJECTED: '已驳回（可补传）',
  })[status] || status || '—'
}

function claimStatusClass(status) {
  if (status === 'PAID' || status === 'APPROVED') return 'border-emerald-200 bg-emerald-50 text-emerald-700'
  if (status === 'TODO') return 'border-amber-200 bg-amber-50 text-amber-800'
  if (status === 'REJECTED') return 'border-rose-200 bg-rose-50 text-rose-700'
  return 'border-blue-200 bg-blue-50 text-blue-700'
}

async function loadOverview() {
  if (disposed) return
  try {
    const tasks = [fetchMyInsurancePolicies({ silentError: true })]
    if (props.showOffer) {
      tasks.push(fetchInsuranceQuote({ subject: props.subject }, { silentError: true }))
    }
    const [overviewRes, quoteRes] = await Promise.all(tasks)
    if (disposed) return
    policies.value = Array.isArray(overviewRes?.policies) ? overviewRes.policies : []
    claims.value = Array.isArray(overviewRes?.claims) ? overviewRes.claims : []
    if (props.showOffer && quoteRes) {
      quote.value = quoteRes
    }
  } catch {
    // Graceful silent load so host pages remain resilient
  }
}

async function handlePurchasePolicy() {
  if (!agreedToTerms.value || purchasing.value) return
  purchasing.value = true
  try {
    const key = `EXM_${props.examRegId || 'GEN'}_${props.subject || 'SUBJECT2'}_${Date.now()}`
    const policy = await purchaseInsurancePolicy({
      subject: props.subject || 'SUBJECT2',
      examRegId: props.examRegId ? Number(props.examRegId) : null,
      idempotencyKey: key,
      agreedToTerms: true,
      paymentConfirmed: true,
    })
    if (disposed) return
    agreedToTerms.value = false
    ElMessage.success(`投保成功，保单号 ${policy?.policyNo || ''}`)
    emit('policy-issued', policy)
    await loadOverview()
  } catch (err) {
    if (!disposed && !isHandledApiError(err)) {
      ElMessage.error(err?.message || '投保失败，请稍后重试')
    }
  } finally {
    if (!disposed) purchasing.value = false
  }
}

async function handleEvidenceFileChange(claimId, event) {
  const file = event?.target?.files?.[0]
  if (!file) return
  uploadingClaimId.value = claimId
  try {
    const uploaded = await uploadMediaFile(file, 'CHAT_MEDIA')
    if (disposed) return
    if (uploaded?.fileId) {
      claimEvidenceMap[claimId] = uploaded.fileId
      ElMessage.success('凭证图片已上传，请点击提交理赔申请')
    }
  } catch (err) {
    if (!disposed && !isHandledApiError(err)) {
      ElMessage.error(err?.message || '上传凭证失败')
    }
  } finally {
    if (!disposed) uploadingClaimId.value = null
  }
}

async function handleSubmitClaim(claim) {
  const mediaId = claimEvidenceMap[claim.id]
  if (!mediaId || submittingClaimId.value) return
  submittingClaimId.value = claim.id
  try {
    const res = await submitInsuranceClaim(claim.id, {
      evidenceMediaId: mediaId,
      note: (claimNotes[claim.id] || '').trim() || undefined,
    })
    if (disposed) return
    ElMessage.success('理赔凭证已提交，请等待平台审核')
    emit('claim-submitted', res)
    await loadOverview()
  } catch (err) {
    if (!disposed && !isHandledApiError(err)) {
      ElMessage.error(err?.message || '提交理赔失败')
    }
  } finally {
    if (!disposed) submittingClaimId.value = null
  }
}

watch(
  () => props.subject,
  () => {
    agreedToTerms.value = false
    if (props.autoLoad && props.showOffer) {
      void loadOverview()
    }
  },
)

onMounted(() => {
  if (props.autoLoad) {
    void loadOverview()
  }
})

onBeforeUnmount(() => {
  disposed = true
})

defineExpose({
  loadOverview,
  policies,
  claims,
  quote,
  agreedToTerms,
})
</script>

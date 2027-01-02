<template>
  <section
    data-testid="pass-rate-gauge-card"
    aria-label="科目通过率预测"
    class="rounded-xl border border-border bg-card shadow-xs"
    :class="compact ? 'p-3.5 space-y-3' : 'p-4 sm:p-5 space-y-4'"
  >
    <div class="flex flex-wrap items-center justify-between gap-2">
      <div class="flex items-center gap-2 min-w-0">
        <span class="flex size-7 shrink-0 items-center justify-center rounded-lg bg-blue-50 text-blue-600 dark:bg-blue-950/60 dark:text-blue-400">
          <TrendingUp class="size-4" aria-hidden="true" />
        </span>
        <div class="min-w-0">
          <h3 class="text-sm font-semibold text-foreground">科目通过率趋势测算</h3>
          <p class="text-[11px] text-muted-foreground">
            基于模考成绩、错题清理与练车学时进行可解释测算
          </p>
        </div>
      </div>

      <div class="flex flex-wrap items-center gap-1.5">
        <div v-if="allowSubjectSwitch" role="group" aria-label="切换预测科目" class="flex items-center gap-1">
          <button
            v-for="item in SUBJECT_ITEMS"
            :key="item.value"
            type="button"
            :data-testid="`pass-rate-subject-${item.value}`"
            class="rounded-md px-2 py-1 text-[11px] font-medium transition-colors cursor-pointer"
            :class="selectedSubject === item.value
              ? 'bg-primary text-primary-foreground'
              : 'border border-border bg-background text-muted-foreground hover:text-foreground'"
            @click="selectSubject(item.value)"
          >
            {{ item.label }}
          </button>
        </div>

        <button
          type="button"
          data-testid="pass-rate-evaluate-btn"
          :disabled="loading"
          class="inline-flex items-center gap-1 rounded-md border border-border bg-background px-2.5 py-1 text-[11px] font-medium text-foreground hover:bg-muted cursor-pointer disabled:opacity-50"
          @click="loadPrediction()"
        >
          <Loader2 v-if="loading" class="size-3 animate-spin" aria-hidden="true" />
          <RotateCw v-else class="size-3" aria-hidden="true" />
          <span>{{ prediction ? '重新测算' : '测算通过率' }}</span>
        </button>
      </div>
    </div>

    <div
      v-if="loading && !prediction"
      data-testid="pass-rate-loading"
      class="flex items-center gap-2 rounded-lg border border-border bg-muted/30 px-3 py-4 text-xs text-muted-foreground"
    >
      <Loader2 class="size-4 animate-spin text-primary" aria-hidden="true" />
      <span>正在统计历史学情数据并测算通过率...</span>
    </div>

    <div
      v-else-if="errorMessage"
      data-testid="pass-rate-error"
      class="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-destructive/30 bg-destructive/5 px-3 py-2.5 text-xs text-destructive"
    >
      <span>{{ errorMessage }}</span>
      <button
        type="button"
        data-testid="pass-rate-retry-btn"
        class="rounded border border-destructive/30 bg-background px-2 py-0.5 text-[11px] font-medium text-destructive cursor-pointer"
        @click="loadPrediction()"
      >
        重试
      </button>
    </div>

    <div
      v-else-if="!prediction"
      data-testid="pass-rate-idle"
      class="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-dashed border-border bg-muted/20 px-3 py-3 text-xs text-muted-foreground"
    >
      <span>点击右上角「测算通过率」，即可查看该科目可解释通过率区间与提分建议。</span>
    </div>

    <div v-else class="space-y-3.5">
      <!-- Cold start banner -->
      <div
        v-if="prediction.coldStart"
        data-testid="pass-rate-cold-start"
        class="rounded-xl border border-amber-200 bg-amber-50/75 px-3.5 py-3 text-xs text-amber-900 dark:border-amber-800/70 dark:bg-amber-950/35 dark:text-amber-200 space-y-1.5"
      >
        <div class="flex flex-wrap items-center justify-between gap-2">
          <span class="font-semibold">{{ prediction.notice || '数据积累中，完成 3 次模拟考试后解锁预测' }}</span>
          <span class="rounded-full border border-amber-300 bg-white/80 px-2 py-0.5 text-[11px] font-medium tabular-nums dark:bg-amber-900/40">
            已积累 {{ prediction.sampleCount ?? 0 }} / {{ prediction.requiredSampleCount ?? 3 }} 次
          </span>
        </div>
        <p class="text-[11px] opacity-90">
          样本量不足时系统不生成误导性百分比，请继续刷题或实车练习以积累有效样本。
        </p>
      </div>

      <!-- Gauge + Metrics Grid -->
      <div class="grid grid-cols-1 gap-4 md:grid-cols-12 md:items-center">
        <!-- Pure SVG Semicircle Gauge -->
        <div class="md:col-span-5 flex flex-col items-center justify-center rounded-xl border border-border/80 bg-muted/20 px-3 py-3">
          <svg
            viewBox="0 0 220 132"
            class="w-48 max-w-full overflow-visible"
            role="img"
            :aria-label="gaugeAriaLabel"
            data-testid="pass-rate-svg-gauge"
          >
            <!-- Background track arc -->
            <path
              :d="ARC_PATH"
              fill="none"
              stroke="currentColor"
              class="text-muted/60"
              stroke-width="16"
              stroke-linecap="round"
            />
            <!-- Active score arc -->
            <path
              v-if="!prediction.coldStart && numericRate != null"
              :d="ARC_PATH"
              fill="none"
              :stroke="gaugeStrokeColor"
              stroke-width="16"
              stroke-linecap="round"
              :stroke-dasharray="ARC_LENGTH"
              :stroke-dashoffset="arcDashOffset"
            />
            <text
              x="110"
              y="92"
              text-anchor="middle"
              class="fill-foreground text-[28px] font-bold tabular-nums"
              style="font-size: 28px; font-weight: 700;"
            >
              {{ prediction.coldStart || numericRate == null ? '待解锁' : `${numericRate.toFixed(1)}%` }}
            </text>
            <text
              x="110"
              y="114"
              text-anchor="middle"
              class="fill-muted-foreground"
              style="font-size: 11px;"
            >
              {{ prediction.subjectLabel || subjectText }} · {{ confidenceLabel(prediction.confidenceLevel) }}
            </text>
          </svg>

          <div class="mt-1 flex flex-wrap items-center justify-center gap-1.5 text-[11px]">
            <span
              data-testid="pass-rate-risk-badge"
              class="rounded-full border px-2 py-0.5 font-medium"
              :class="riskBadgeClass(prediction.riskLevel)"
            >
              {{ riskLabel(prediction.riskLevel) }}
            </span>
            <span
              v-if="!prediction.coldStart && prediction.ciLow != null && prediction.ciHigh != null"
              data-testid="pass-rate-ci-range"
              class="rounded-full border border-border bg-background px-2 py-0.5 text-muted-foreground tabular-nums"
            >
              置信区间 {{ Number(prediction.ciLow).toFixed(1) }}% ~ {{ Number(prediction.ciHigh).toFixed(1) }}%
            </span>
          </div>
        </div>

        <!-- Factor contribution bars (Pure CSS/SVG) -->
        <div class="md:col-span-7 space-y-2" data-testid="pass-rate-factors">
          <div class="flex items-center justify-between text-xs">
            <span class="font-semibold text-foreground">影响因子与贡献度</span>
            <span class="text-[11px] text-muted-foreground tabular-nums">
              数据完整度 {{ Number(prediction.dataCompleteness ?? 0).toFixed(0) }}%
            </span>
          </div>

          <div
            v-for="factor in prediction.factors || []"
            :key="factor.code"
            class="space-y-1 rounded-lg border border-border/70 bg-background px-2.5 py-2 text-xs"
          >
            <div class="flex items-center justify-between gap-2">
              <span class="font-medium text-foreground">{{ factor.label }}</span>
              <span class="tabular-nums text-[11px]" :class="factorTextClass(factor)">
                {{ factor.scoreText }}
                <template v-if="!prediction.coldStart && Number(factor.contribution) !== 0">
                  （{{ Number(factor.contribution) > 0 ? `+${Number(factor.contribution).toFixed(1)}` : Number(factor.contribution).toFixed(1) }}）
                </template>
              </span>
            </div>
            <div class="h-1.5 w-full overflow-hidden rounded-full bg-muted">
              <div
                class="h-full rounded-full transition-all"
                :class="factorBarClass(factor)"
                :style="{ width: `${factorBarWidth(factor)}%` }"
              />
            </div>
          </div>
        </div>
      </div>

      <!-- Top 3 actionable leverage items -->
      <div
        v-if="(prediction.tips || []).length"
        data-testid="pass-rate-tips"
        class="rounded-xl border border-border/80 bg-muted/25 p-3 space-y-1.5 text-xs"
      >
        <div class="font-semibold text-foreground">Top 3 提分建议</div>
        <ol class="space-y-1 text-muted-foreground">
          <li v-for="(tip, idx) in prediction.tips.slice(0, 3)" :key="idx" class="flex items-start gap-2">
            <span class="mt-0.5 flex size-4 shrink-0 items-center justify-center rounded-full bg-primary/10 text-[10px] font-bold text-primary tabular-nums">
              {{ idx + 1 }}
            </span>
            <span class="leading-relaxed">{{ tip }}</span>
          </li>
        </ol>
      </div>

      <!-- Explicit non-promise disclaimer -->
      <p
        data-testid="pass-rate-disclaimer"
        class="flex items-center gap-1.5 text-[11px] text-muted-foreground"
      >
        <Info class="size-3.5 shrink-0" aria-hidden="true" />
        <span>{{ prediction.disclaimer || DEFAULT_DISCLAIMER }}</span>
      </p>
    </div>
  </section>
</template>

<script setup>
import { computed, onBeforeUnmount, onMounted, ref, watch } from 'vue'
import { Info, Loader2, RotateCw, TrendingUp } from 'lucide-vue-next'
import { fetchMyPrediction, fetchStudentPrediction } from '@/api/insurance'

const SUBJECT_ITEMS = [
  { value: 'SUBJECT1', label: '科目一' },
  { value: 'SUBJECT2', label: '科目二' },
  { value: 'SUBJECT3', label: '科目三' },
  { value: 'SUBJECT4', label: '科目四' },
]

const DEFAULT_DISCLAIMER = '预测结果基于历史学情数据计算，仅供参考，不构成官方考试通过承诺'
// Semicircle center (110, 108), radius 82 -> arc length = pi * 82 ≈ 257.61
const ARC_PATH = 'M 28 108 A 82 82 0 0 1 192 108'
const ARC_LENGTH = Math.PI * 82

const props = defineProps({
  studentId: { type: [Number, String], default: null },
  subject: { type: String, default: 'SUBJECT1' },
  allowSubjectSwitch: { type: Boolean, default: true },
  autoLoad: { type: Boolean, default: true },
  compact: { type: Boolean, default: false },
})

const emit = defineEmits(['loaded'])

const selectedSubject = ref(normalizeSubject(props.subject))
const loading = ref(false)
const errorMessage = ref('')
const prediction = ref(null)

let requestSeq = 0
let disposed = false

function normalizeSubject(raw) {
  const val = String(raw || '').trim().toUpperCase()
  return ['SUBJECT1', 'SUBJECT2', 'SUBJECT3', 'SUBJECT4'].includes(val) ? val : 'SUBJECT1'
}

const subjectText = computed(() => {
  return SUBJECT_ITEMS.find((i) => i.value === selectedSubject.value)?.label || '科目一'
})

const numericRate = computed(() => {
  if (prediction.value?.coldStart || prediction.value?.predictedPassRate == null) {
    return null
  }
  const num = Number(prediction.value.predictedPassRate)
  return Number.isFinite(num) ? Math.max(0, Math.min(100, num)) : null
})

const arcDashOffset = computed(() => {
  const pct = numericRate.value == null ? 0 : numericRate.value / 100
  return ARC_LENGTH * (1 - pct)
})

const gaugeStrokeColor = computed(() => {
  const rate = numericRate.value
  if (rate == null) return '#94a3b8'
  if (rate >= 85) return '#10b981'
  if (rate >= 70) return '#f59e0b'
  return '#ef4444'
})

const gaugeAriaLabel = computed(() => {
  if (prediction.value?.coldStart || numericRate.value == null) {
    return `${subjectText.value}通过率预测待解锁`
  }
  return `${subjectText.value}预测通过率 ${numericRate.value.toFixed(1)}%`
})

function confidenceLabel(level) {
  return ({
    HIGH: '高置信度',
    MEDIUM: '中等置信度',
    LOW: '低置信度',
    INSUFFICIENT_DATA: '样本积累中',
  })[level] || '待评估'
}

function riskLabel(risk) {
  return ({
    LOW: '低风险 · 状态较稳',
    MEDIUM: '中风险 · 建议巩固',
    HIGH: '高风险 · 暂缓约考',
    UNKNOWN: '数据积累中',
  })[risk] || '待评估'
}

function riskBadgeClass(risk) {
  if (risk === 'LOW') return 'border-emerald-200 bg-emerald-50 text-emerald-700 dark:border-emerald-800 dark:bg-emerald-950/50 dark:text-emerald-300'
  if (risk === 'MEDIUM') return 'border-amber-200 bg-amber-50 text-amber-800 dark:border-amber-800 dark:bg-amber-950/50 dark:text-amber-300'
  if (risk === 'HIGH') return 'border-rose-200 bg-rose-50 text-rose-700 dark:border-rose-800 dark:bg-rose-950/50 dark:text-rose-300'
  return 'border-border bg-muted text-muted-foreground'
}

function factorTextClass(factor) {
  if (factor?.impact === 'POSITIVE') return 'text-emerald-700 dark:text-emerald-400'
  if (factor?.impact === 'NEGATIVE') return 'text-rose-600 dark:text-rose-400'
  return 'text-muted-foreground'
}

function factorBarClass(factor) {
  if (factor?.impact === 'POSITIVE') return 'bg-emerald-500'
  if (factor?.impact === 'NEGATIVE') return 'bg-rose-500'
  return 'bg-slate-400'
}

function factorBarWidth(factor) {
  const contrib = Math.abs(Number(factor?.contribution ?? 0))
  if (contrib <= 0) return 35
  return Math.max(18, Math.min(100, Math.round(35 + contrib * 3.2)))
}

async function loadPrediction(targetSubject = selectedSubject.value) {
  if (disposed) return
  const subj = normalizeSubject(targetSubject)
  selectedSubject.value = subj
  const seq = ++requestSeq
  loading.value = true
  errorMessage.value = ''

  try {
    const res = props.studentId != null && props.studentId !== ''
      ? await fetchStudentPrediction(props.studentId, { subject: subj }, { silentError: true })
      : await fetchMyPrediction({ subject: subj }, { silentError: true })
    if (disposed || seq !== requestSeq) return
    prediction.value = res || null
    emit('loaded', prediction.value)
  } catch (err) {
    if (disposed || seq !== requestSeq) return
    errorMessage.value = err?.displayMessage || err?.message || '通过率预测加载失败，请稍后重试'
  } finally {
    if (!disposed && seq === requestSeq) {
      loading.value = false
    }
  }
}

function selectSubject(subj) {
  const next = normalizeSubject(subj)
  if (next === selectedSubject.value && prediction.value) return
  void loadPrediction(next)
}

watch(
  () => props.subject,
  (next) => {
    const normalized = normalizeSubject(next)
    if (normalized !== selectedSubject.value) {
      selectedSubject.value = normalized
      if (props.autoLoad || prediction.value) {
        void loadPrediction(normalized)
      }
    }
  },
)

watch(
  () => props.studentId,
  () => {
    prediction.value = null
    errorMessage.value = ''
    if (props.autoLoad) {
      void loadPrediction(selectedSubject.value)
    }
  },
)

onMounted(() => {
  if (props.autoLoad) {
    void loadPrediction(selectedSubject.value)
  }
})

onBeforeUnmount(() => {
  disposed = true
  requestSeq += 1
})

defineExpose({
  loadPrediction,
  prediction,
  selectedSubject,
})
</script>

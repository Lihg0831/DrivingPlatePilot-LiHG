<template>
  <section
    data-testid="exam-collaboration-workbench"
    aria-label="交管 12123 站内约考协同工作台"
    class="rounded-xl border border-border bg-card p-4 sm:p-5 shadow-xs space-y-4"
  >
    <div class="flex flex-wrap items-start justify-between gap-3">
      <div class="space-y-1">
        <div class="inline-flex items-center gap-1.5 text-xs font-semibold text-primary">
          <ShieldCheck class="size-3.5" aria-hidden="true" />
          <span>12123 站内约考协同工作台</span>
        </div>
        <h2 class="text-base font-semibold tracking-tight text-foreground">
          资格自检 · 校内过审 · 12123 实名约考 · 回执追踪
        </h2>
        <p class="text-xs leading-5 text-muted-foreground">
          预约前准备与进度追踪全部在站内完成；实名考试预约按公安部规定须由本人通过官方「交管 12123」提交。
        </p>
      </div>
    </div>

    <ol
      aria-label="约考四步流程"
      class="grid grid-cols-2 gap-2 lg:grid-cols-4"
    >
      <li
        v-for="step in workflowSteps"
        :key="step.key"
        data-testid="workbench-step"
        :class="[
          'flex items-center gap-2.5 rounded-lg border px-3 py-2 text-xs transition-colors',
          step.state === 'done'
            ? 'border-emerald-200 bg-emerald-50/70 text-emerald-900 dark:border-emerald-800/70 dark:bg-emerald-950/30 dark:text-emerald-200'
            : step.state === 'active'
              ? 'border-primary/40 bg-primary/5 text-foreground'
              : 'border-border bg-muted/35 text-muted-foreground',
        ]"
      >
        <span
          :class="[
            'flex size-5 shrink-0 items-center justify-center rounded-full text-[11px] font-bold',
            step.state === 'done'
              ? 'bg-emerald-600 text-white'
              : step.state === 'active'
                ? 'bg-primary text-primary-foreground'
                : 'bg-muted text-muted-foreground',
          ]"
        >
          <Check v-if="step.state === 'done'" class="size-3" aria-hidden="true" />
          <span v-else>{{ step.index }}</span>
        </span>
        <div class="min-w-0">
          <div class="truncate font-semibold">{{ step.title }}</div>
          <div class="truncate text-[11px] opacity-80">{{ step.caption }}</div>
        </div>
      </li>
    </ol>

    <div class="grid grid-cols-1 gap-4 lg:grid-cols-12">
      <!-- Left: Pre-exam Eligibility Self-Check -->
      <div class="rounded-xl border border-border/80 bg-muted/25 p-4 space-y-3 lg:col-span-7">
        <div class="flex flex-wrap items-center justify-between gap-2">
          <div class="text-sm font-semibold text-foreground">考前资格与备考自检</div>
          <div role="group" aria-label="选择自检科目" class="flex flex-wrap items-center gap-1">
            <Button
              v-for="item in SUBJECT_OPTIONS"
              :key="item.value"
              type="button"
              size="sm"
              class="h-7 px-2.5 text-xs"
              :variant="selectedSubject === item.value ? 'default' : 'outline'"
              :aria-pressed="selectedSubject === item.value"
              :data-testid="`workbench-subject-${item.value}`"
              @click="emit('select-subject', item.value)"
            >
              {{ item.label }}
            </Button>
          </div>
        </div>

        <div
          v-if="readinessLoading"
          class="flex items-center gap-2 rounded-lg border border-border bg-card px-3 py-4 text-xs text-muted-foreground"
        >
          <Loader2 class="size-4 animate-spin text-primary" aria-hidden="true" />
          <span>正在核验驾校建档、挂科 10 日冷却期与备考数据...</span>
        </div>

        <div
          v-else-if="readinessError"
          class="flex flex-wrap items-center justify-between gap-2 rounded-lg border border-destructive/30 bg-destructive/5 px-3 py-2.5 text-xs text-destructive"
        >
          <span>{{ readinessError }}</span>
          <Button type="button" size="sm" variant="outline" class="h-7 px-2.5 text-xs" @click="emit('retry-readiness')">
            重试自检
          </Button>
        </div>

        <template v-else-if="readiness">
          <div
            :class="[
              'rounded-lg border px-3 py-2.5 text-xs leading-5',
              readiness.overallLevel === 'READY'
                ? 'border-emerald-200 bg-emerald-50/75 text-emerald-900 dark:border-emerald-800/70 dark:bg-emerald-950/35 dark:text-emerald-200'
                : readiness.overallLevel === 'ADVISORY'
                  ? 'border-amber-200 bg-amber-50/75 text-amber-900 dark:border-amber-800/70 dark:bg-amber-950/35 dark:text-amber-200'
                  : 'border-red-200 bg-red-50/75 text-red-900 dark:border-red-800/70 dark:bg-red-950/35 dark:text-red-200',
            ]"
          >
            <div class="flex flex-wrap items-center justify-between gap-2 font-semibold">
              <span>{{ readiness.summary }}</span>
              <span v-if="readiness.earliestRecommendedDate" class="shrink-0 tabular-nums opacity-90">
                最早建议考试日：{{ readiness.earliestRecommendedDate }}
              </span>
            </div>
          </div>

          <div
            v-if="hasDecree162Metrics"
            data-testid="decree162-metrics-bar"
            class="grid grid-cols-1 gap-2 sm:grid-cols-3"
          >
            <div
              data-testid="decree162-permit-card"
              class="rounded-lg border border-border/80 bg-card px-3 py-2 text-xs"
            >
              <div class="text-[11px] text-muted-foreground">学习驾驶证明（3 年有效期）</div>
              <div
                class="mt-0.5 font-semibold tabular-nums"
                :class="permitToneClass"
              >
                {{ permitHeadline }}
              </div>
              <div v-if="readiness.learningPermitExpireDate" class="text-[11px] text-muted-foreground tabular-nums">
                到期日：{{ readiness.learningPermitExpireDate }}
              </div>
            </div>

            <div
              v-if="readiness.subjectAttemptsLimit != null"
              data-testid="decree162-attempts-card"
              class="rounded-lg border border-border/80 bg-card px-3 py-2 text-xs"
            >
              <div class="text-[11px] text-muted-foreground">162 号令 5 次约考上限</div>
              <div
                class="mt-0.5 font-semibold tabular-nums"
                :class="attemptsToneClass"
              >
                剩余 {{ attemptsRemaining }} / {{ readiness.subjectAttemptsLimit }} 次
              </div>
              <div class="text-[11px] text-muted-foreground tabular-nums">
                已未通过 {{ readiness.subjectAttemptsUsed ?? 0 }} 次
              </div>
            </div>

            <div
              v-if="readiness.requiredHours != null"
              data-testid="decree162-hours-card"
              class="rounded-lg border border-border/80 bg-card px-3 py-2 text-xs"
            >
              <div class="flex items-center justify-between gap-1 text-[11px] text-muted-foreground">
                <span>实操学时门槛</span>
                <span
                  class="rounded px-1 py-0.5 text-[10px] font-medium"
                  :class="readiness.strictHoursEnforced
                    ? 'bg-red-50 text-red-700 dark:bg-red-950/40 dark:text-red-300'
                    : 'bg-muted text-muted-foreground'"
                >
                  {{ readiness.strictHoursEnforced ? '严格拦截' : '建议参考' }}
                </span>
              </div>
              <div class="mt-0.5 font-semibold tabular-nums text-foreground">
                {{ readiness.completedHours ?? 0 }} / {{ readiness.requiredHours }} 学时
              </div>
            </div>
          </div>

          <ul class="grid grid-cols-1 gap-2 sm:grid-cols-2">
            <li
              v-for="item in readiness.checks || []"
              :key="item.key"
              class="flex items-start gap-2 rounded-lg border border-border/80 bg-card px-3 py-2 text-xs"
            >
              <CheckCircle2
                v-if="item.status === 'PASS'"
                class="mt-0.5 size-4 shrink-0 text-emerald-600 dark:text-emerald-400"
                aria-hidden="true"
              />
              <AlertTriangle
                v-else-if="item.status === 'WARN'"
                class="mt-0.5 size-4 shrink-0 text-amber-600 dark:text-amber-400"
                aria-hidden="true"
              />
              <XCircle
                v-else
                class="mt-0.5 size-4 shrink-0 text-red-600 dark:text-red-400"
                aria-hidden="true"
              />
              <div class="min-w-0 space-y-0.5">
                <div class="font-medium text-foreground">{{ item.title }}</div>
                <p class="leading-relaxed text-muted-foreground">{{ item.detail }}</p>
              </div>
            </li>
          </ul>

          <div class="flex flex-wrap items-center justify-between gap-2 pt-1">
            <div class="flex flex-wrap items-center gap-2">
              <Button
                type="button"
                size="sm"
                data-testid="workbench-start-submit"
                :disabled="!readiness.readyToSubmit"
                @click="emit('start-submit', { examSubject: selectedSubject, suggestedDate: readiness.earliestRecommendedDate || '' })"
              >
                <FilePlus2 class="size-3.5" aria-hidden="true" />
                <span>按自检结果提交校内报考</span>
              </Button>

              <Button
                v-if="isTheorySubject"
                type="button"
                size="sm"
                variant="outline"
                data-testid="workbench-go-mock"
                @click="emit('go-mock-exam', selectedSubject === 'SUBJECT4' ? 4 : 1)"
              >
                <BookOpenCheck class="size-3.5" aria-hidden="true" />
                <span>去全真模拟刷题</span>
              </Button>
            </div>

            <button
              type="button"
              class="text-xs font-medium text-primary hover:underline cursor-pointer"
              @click="showChecklist = !showChecklist"
            >
              {{ showChecklist ? '收起考前材料清单' : '查看考前随身材料清单' }}
            </button>
          </div>

          <ul
            v-if="showChecklist && readiness.preparationChecklist?.length"
            class="space-y-1 rounded-lg border border-border/70 bg-card px-3 py-2 text-xs text-muted-foreground"
          >
            <li v-for="(tip, idx) in readiness.preparationChecklist" :key="idx" class="flex items-start gap-1.5">
              <span class="font-semibold text-primary">{{ idx + 1 }}.</span>
              <span>{{ tip }}</span>
            </li>
          </ul>
        </template>
      </div>

      <!-- Right: 12123 Official Booking Cheat-Sheet & Receipt Tracker -->
      <div class="rounded-xl border border-primary/25 bg-primary/[0.03] p-4 flex flex-col justify-between gap-3 lg:col-span-5">
        <template v-if="activeApprovedRecord">
          <div class="space-y-3">
            <div class="flex flex-wrap items-center justify-between gap-2">
              <span class="inline-flex items-center gap-1.5 text-sm font-semibold text-foreground">
                <ClipboardCheck class="size-4 text-primary" aria-hidden="true" />
                <span>12123 约考指引卡</span>
              </span>
              <span
                data-testid="workbench-official-badge"
                :class="officialStatusBadgeClass(activeApprovedRecord.officialBookingStatus)"
              >
                {{ formatOfficialStatus(activeApprovedRecord.officialBookingStatus) }}
              </span>
            </div>

            <dl class="grid grid-cols-2 gap-2 rounded-lg border border-border/80 bg-card p-3 text-xs">
              <div>
                <dt class="text-muted-foreground">报考科目</dt>
                <dd class="mt-0.5 font-semibold text-foreground">{{ formatSubject(activeApprovedRecord.examSubject) }}</dd>
              </div>
              <div>
                <dt class="text-muted-foreground">意向考试日</dt>
                <dd class="mt-0.5 font-semibold text-foreground tabular-nums">{{ activeApprovedRecord.examDate || '待自选场次' }}</dd>
              </div>
              <div class="col-span-2">
                <dt class="text-muted-foreground">目标考场（在 12123 搜索此名称）</dt>
                <dd class="mt-0.5 font-semibold text-foreground">{{ activeApprovedRecord.venueName || '—' }}</dd>
              </div>
              <div v-if="activeApprovedRecord.officialReceiptNo" class="col-span-2">
                <dt class="text-muted-foreground">12123 受理编号</dt>
                <dd class="mt-0.5 font-mono font-semibold text-primary break-all">{{ activeApprovedRecord.officialReceiptNo }}</dd>
              </div>
            </dl>

            <p class="text-xs leading-5 text-muted-foreground">
              校内已审核通过！可一键复制考场与日期备忘，前往官方「交管 12123」完成实名约考后回填受理编号。
            </p>
          </div>

          <div class="space-y-2">
            <div class="flex flex-wrap items-center gap-2">
              <Button
                type="button"
                size="sm"
                data-testid="workbench-open-sync"
                @click="emit('open-official-sync', activeApprovedRecord)"
              >
                <FileCheck2 class="size-3.5" aria-hidden="true" />
                <span>{{ activeApprovedRecord.officialReceiptNo || activeApprovedRecord.officialBookingStatus === 'CONFIRMED' ? '更新 12123 回执' : '12123 指引与回执登记' }}</span>
              </Button>

              <Button
                type="button"
                size="sm"
                variant="outline"
                data-testid="workbench-copy-summary"
                @click="copySummary(activeApprovedRecord)"
              >
                <Check v-if="copyState === 'copied'" class="size-3.5 text-emerald-600" aria-hidden="true" />
                <Copy v-else class="size-3.5" aria-hidden="true" />
                <span>{{ copyState === 'copied' ? '已复制备忘' : '一键复制约考信息' }}</span>
              </Button>

              <Button
                v-if="officialUrl"
                type="button"
                size="sm"
                variant="ghost"
                data-testid="workbench-open-official"
                @click="emit('open-official-portal')"
              >
                <ExternalLink class="size-3.5" aria-hidden="true" />
                <span>122 官网</span>
              </Button>
            </div>

            <span
              data-testid="copy-feedback-status"
              role="status"
              aria-live="polite"
              class="block min-h-[16px] text-[11px] font-medium"
              :class="copyState === 'failed' ? 'text-destructive' : 'text-emerald-700 dark:text-emerald-300'"
            >
              {{ copyMessage }}
            </span>
          </div>
        </template>

        <template v-else>
          <div class="space-y-2.5">
            <div class="flex items-center gap-1.5 text-sm font-semibold text-foreground">
              <ClipboardCheck class="size-4 text-primary" aria-hidden="true" />
              <span>12123 协同约考说明</span>
            </div>
            <p class="text-xs leading-5 text-muted-foreground">
              {{ hasSubmittedRecord
                ? '你的校内报考申请正在审核中。驾校审核通过后，此处将自动生成专属「12123 约考备忘卡」与受理编号登记入口。'
                : '先在左侧完成资格自检并提交校内报考；驾校审核通过后，此处会自动生成专属 12123 约考清单并支持一键复制与回执追踪。' }}
            </p>
            <ol class="space-y-1.5 rounded-lg border border-border/70 bg-card p-3 text-xs text-muted-foreground">
              <li><strong class="text-foreground">1. 站内自检申报：</strong>核对冷却期与模考/学时，提交目标考场。</li>
              <li><strong class="text-foreground">2. 驾校审核放行：</strong>确认建档与培训状态无误后放行约考。</li>
              <li><strong class="text-foreground">3. 官方 12123 约考：</strong>本人通过交管 12123 App 实名选场次提交。</li>
              <li><strong class="text-foreground">4. 回填受理凭证：</strong>登记预约状态与受理号，教练与驾校同步可见。</li>
            </ol>
          </div>
          <div v-if="officialUrl" class="flex items-center justify-between gap-2 pt-1">
            <span class="text-[11px] text-muted-foreground">
              {{ remoteReachable === true ? '湖北交管 122 官网可访问' : '支持直达交管 122 官方考试能力页' }}
            </span>
            <Button type="button" size="sm" variant="outline" class="h-7 px-2.5 text-xs" @click="emit('open-official-portal')">
              <ExternalLink class="size-3" aria-hidden="true" />
              <span>查看官方考试能力</span>
            </Button>
          </div>
        </template>
      </div>
    </div>

    <div class="border-t border-border/70 pt-3 space-y-3">
      <div class="flex flex-wrap items-center justify-between gap-2">
        <div class="text-xs text-muted-foreground">
          支持开启考前 24 小时与约车前 2 小时站外邮件 / Webhook 自动提醒
        </div>
        <Button
          type="button"
          size="sm"
          variant="outline"
          data-testid="workbench-ext-reminder-toggle"
          :aria-expanded="String(showExternalReminder)"
          @click="showExternalReminder = !showExternalReminder"
        >
          <BellRing class="size-3.5" aria-hidden="true" />
          <span>{{ showExternalReminder ? '收起站外提醒设置' : '站外邮件/Webhook提醒' }}</span>
        </Button>
      </div>
      <ExternalReminderCard v-if="showExternalReminder" />
    </div>
  </section>
</template>

<script setup>
import { computed, defineAsyncComponent, onBeforeUnmount, ref } from 'vue'
import {
  AlertTriangle,
  BellRing,
  BookOpenCheck,
  Check,
  CheckCircle2,
  ClipboardCheck,
  Copy,
  ExternalLink,
  FileCheck2,
  FilePlus2,
  Loader2,
  ShieldCheck,
  XCircle,
} from 'lucide-vue-next'
import { Button } from '@/components/ui/button'
import { formatSubject } from '@/utils/labelMaps'

const ExternalReminderCard = defineAsyncComponent(() => import('@/components/exam/ExternalReminderCard.vue'))

const SUBJECT_OPTIONS = [
  { value: 'SUBJECT1', label: '科目一' },
  { value: 'SUBJECT2', label: '科目二' },
  { value: 'SUBJECT3', label: '科目三' },
  { value: 'SUBJECT4', label: '科目四' },
]

const OFFICIAL_STATUS_LABELS = {
  NOT_BOOKED: '待去 12123 预约',
  BOOKED: '12123 已提交预约',
  CONFIRMED: '12123 已受理待赴考',
  CANCELLED: '12123 已取消',
}

const props = defineProps({
  selectedSubject: { type: String, default: 'SUBJECT1' },
  readiness: { type: Object, default: null },
  readinessLoading: { type: Boolean, default: false },
  readinessError: { type: String, default: '' },
  records: { type: Array, default: () => [] },
  officialUrl: { type: String, default: '' },
  remoteReachable: { type: Boolean, default: null },
})

const emit = defineEmits([
  'select-subject',
  'retry-readiness',
  'start-submit',
  'go-mock-exam',
  'open-official-sync',
  'open-official-portal',
])

const showChecklist = ref(false)
const showExternalReminder = ref(false)
const copyState = ref('idle')
const copyMessage = ref('')
let copyTimer = null
let lastAnnouncement = ''

const isTheorySubject = computed(() => props.selectedSubject === 'SUBJECT1' || props.selectedSubject === 'SUBJECT4')

const hasDecree162Metrics = computed(() => {
  const r = props.readiness
  if (!r) return false
  return Boolean(
    r.learningPermitExpireDate
    || r.permitDaysRemaining != null
    || r.subjectAttemptsLimit != null
    || r.requiredHours != null,
  )
})

const permitHeadline = computed(() => {
  const r = props.readiness
  if (!r || (!r.learningPermitExpireDate && r.permitDaysRemaining == null)) {
    return '暂未录入（以 12123 为准）'
  }
  const days = Number(r.permitDaysRemaining ?? 0)
  if (days < 0) return `已过期 ${Math.abs(days)} 天`
  if (days === 0) return '今日到期'
  return `剩余 ${days} 天`
})

const permitToneClass = computed(() => {
  const days = props.readiness?.permitDaysRemaining
  if (days == null) return 'text-foreground'
  if (days < 0 || days <= 30) return 'text-red-600 dark:text-red-400'
  if (days <= 90) return 'text-amber-600 dark:text-amber-400'
  return 'text-emerald-700 dark:text-emerald-300'
})

const attemptsRemaining = computed(() => {
  const r = props.readiness
  if (!r || r.subjectAttemptsLimit == null) return 0
  if (r.subjectAttemptsRemaining != null) return r.subjectAttemptsRemaining
  return Math.max(0, Number(r.subjectAttemptsLimit) - Number(r.subjectAttemptsUsed || 0))
})

const attemptsToneClass = computed(() => {
  const rem = attemptsRemaining.value
  if (rem <= 0) return 'text-red-600 dark:text-red-400'
  if (rem === 1) return 'text-amber-600 dark:text-amber-400'
  return 'text-emerald-700 dark:text-emerald-300'
})

const activeApprovedRecord = computed(() => {
  const list = Array.isArray(props.records) ? props.records : []
  const bySubject = list.find(
    (r) => String(r?.status || '').toUpperCase() === 'APPROVED' && r?.examSubject === props.selectedSubject,
  )
  return bySubject || list.find((r) => String(r?.status || '').toUpperCase() === 'APPROVED') || null
})

const hasSubmittedRecord = computed(() => {
  const list = Array.isArray(props.records) ? props.records : []
  return list.some((r) => String(r?.status || '').toUpperCase() === 'SUBMITTED')
})

const workflowSteps = computed(() => {
  const approved = activeApprovedRecord.value
  const officialStatus = String(approved?.officialBookingStatus || 'NOT_BOOKED').toUpperCase()
  const officialDone = Boolean(approved) && (officialStatus === 'BOOKED' || officialStatus === 'CONFIRMED')
  const confirmedDone = Boolean(approved) && officialStatus === 'CONFIRMED'

  const step1Done = Boolean(approved) || hasSubmittedRecord.value || Boolean(props.readiness?.readyToSubmit)
  const step2State = approved ? 'done' : hasSubmittedRecord.value ? 'active' : 'pending'
  const step3State = officialDone ? 'done' : approved ? 'active' : 'pending'
  const step4State = confirmedDone ? 'done' : officialDone ? 'active' : 'pending'

  return [
    {
      key: 'check',
      index: 1,
      title: '站内资格自检',
      caption: step1Done ? '已完成核验' : '核对冷却与学时',
      state: step1Done ? 'done' : 'active',
    },
    {
      key: 'audit',
      index: 2,
      title: '校内报考审核',
      caption: approved ? '驾校已放行' : hasSubmittedRecord.value ? '等待驾校审核' : '待提交报考',
      state: step2State,
    },
    {
      key: 'official',
      index: 3,
      title: '12123 实名约考',
      caption: officialDone ? '已提交官方预约' : approved ? '请前往 12123 预约' : '过审后解锁指引',
      state: step3State,
    },
    {
      key: 'receipt',
      index: 4,
      title: '回执确认赴考',
      caption: confirmedDone ? '已受理待赴考' : officialDone ? '等待受理短信' : '登记受理编号',
      state: step4State,
    },
  ]
})

function formatOfficialStatus(status) {
  const key = String(status || 'NOT_BOOKED').toUpperCase()
  return OFFICIAL_STATUS_LABELS[key] || OFFICIAL_STATUS_LABELS.NOT_BOOKED
}

function officialStatusBadgeClass(status) {
  const key = String(status || 'NOT_BOOKED').toUpperCase()
  const base = 'inline-flex items-center rounded-full px-2.5 py-0.5 text-[11px] font-semibold border'
  if (key === 'CONFIRMED') {
    return `${base} border-emerald-200 bg-emerald-50 text-emerald-800 dark:border-emerald-800 dark:bg-emerald-950/40 dark:text-emerald-200`
  }
  if (key === 'BOOKED') {
    return `${base} border-blue-200 bg-blue-50 text-blue-800 dark:border-blue-800 dark:bg-blue-950/40 dark:text-blue-200`
  }
  if (key === 'CANCELLED') {
    return `${base} border-zinc-200 bg-zinc-100 text-zinc-700 dark:border-zinc-700 dark:bg-zinc-900 dark:text-zinc-300`
  }
  return `${base} border-amber-200 bg-amber-50 text-amber-800 dark:border-amber-800 dark:bg-amber-950/40 dark:text-amber-200`
}

function buildCopyText(record) {
  const parts = [
    `【12123 约考备忘】`,
    `科目：${formatSubject(record?.examSubject)}`,
    `目标考场：${record?.venueName || '待确认'}`,
    `意向日期：${record?.examDate || '按官方放号自选'}`,
  ]
  if (record?.officialReceiptNo) {
    parts.push(`已登记受理号：${record.officialReceiptNo}`)
  }
  parts.push('操作路径：打开官方「交管 12123」App → 业务中心 → 考试预约')
  return parts.join(' | ')
}

function legacyCopy(text) {
  if (typeof document === 'undefined') return false
  const prev = document.activeElement
  const area = Object.assign(document.createElement('textarea'), { value: text })
  area.setAttribute('readonly', '')
  area.style.cssText = 'position:fixed;inset-block-start:0;opacity:0'
  document.body.append(area)
  area.select()
  try {
    return document.execCommand('copy')
  } catch {
    return false
  } finally {
    area.remove()
    prev?.focus?.({ preventScroll: true })
  }
}

function announceCopy(ok) {
  if (copyTimer) clearTimeout(copyTimer)
  copyState.value = ok ? 'copied' : 'failed'
  let msg = ok ? '已复制 12123 约考备忘信息，可直接切到交管 12123 对照填报' : '复制失败，请手动选中考场名称复制'
  if (msg === lastAnnouncement) msg += '\u00A0'
  lastAnnouncement = msg
  copyMessage.value = msg
  copyTimer = setTimeout(() => {
    copyState.value = 'idle'
    copyMessage.value = ''
  }, 2400)
}

async function copySummary(record) {
  const text = buildCopyText(record)
  try {
    if (navigator?.clipboard?.writeText) {
      await navigator.clipboard.writeText(text)
      announceCopy(true)
      return
    }
    announceCopy(legacyCopy(text))
  } catch {
    announceCopy(legacyCopy(text))
  }
}

onBeforeUnmount(() => {
  if (copyTimer) clearTimeout(copyTimer)
})
</script>

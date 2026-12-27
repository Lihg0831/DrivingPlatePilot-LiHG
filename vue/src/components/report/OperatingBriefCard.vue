<template>
  <Card
    data-testid="operating-brief-card"
    class="gap-0 border-indigo-200/70 bg-card py-5 dark:border-indigo-900/50"
  >
    <CardHeader class="px-5 pb-4">
      <div class="flex flex-col gap-3 sm:flex-row sm:items-start sm:justify-between">
        <div class="min-w-0 space-y-1.5">
          <div class="flex flex-wrap items-center gap-2">
            <span class="inline-flex size-8 shrink-0 items-center justify-center rounded-lg bg-indigo-50 text-indigo-700 dark:bg-indigo-950/70 dark:text-indigo-300">
              <Sparkles class="size-4" aria-hidden="true" />
            </span>
            <CardTitle class="text-base leading-tight">
              {{ isAdmin ? 'AI 平台治理经营简报' : 'AI 本校经营简报' }}
            </CardTitle>
            <Badge variant="secondary" class="px-2 py-0 text-[11px]">
              实时数据核验
            </Badge>
            <Badge variant="outline" class="px-2 py-0 text-[11px] font-normal text-muted-foreground">
              {{ scopeLabel }}
            </Badge>
          </div>
          <CardDescription class="leading-relaxed">
            {{
              isAdmin
                ? '基于全平台报名、练车、培训、考场、模考、口碑、活跃账号、反馈与题库 9 维自然日环比数据，按需一键生成经营简报并导出 Markdown / 打印 PDF。'
                : '基于本校招生、练车、培训、考场、模考与学员口碑 6 维自然日环比数据，按需一键生成经营简报并导出 Markdown / 打印 PDF。'
            }}
          </CardDescription>
        </div>
      </div>
    </CardHeader>

    <CardContent class="space-y-4 px-5 pt-0">
      <!-- Controls Bar -->
      <div class="flex flex-col gap-2.5 rounded-xl border border-border bg-muted/35 p-3 xl:flex-row xl:items-center xl:justify-between">
        <div class="flex flex-col gap-2 sm:flex-row sm:flex-wrap sm:items-center flex-1 min-w-0">
          <div role="group" aria-label="简报统计周期" class="inline-flex items-center gap-1.5 shrink-0">
            <Button
              v-for="opt in PERIOD_OPTIONS"
              :key="opt.value"
              type="button"
              size="sm"
              class="h-8 px-3 text-xs"
              :variant="periodType === opt.value ? 'default' : 'outline'"
              :aria-pressed="periodType === opt.value"
              :data-testid="`brief-period-${opt.value}`"
              @click="selectPeriod(opt.value)"
            >
              {{ opt.label }}
            </Button>
          </div>

          <Input
            v-model="focus"
            data-testid="brief-focus-input"
            aria-label="简报重点关注方向"
            maxlength="120"
            class="h-8 flex-1 min-w-[200px] text-xs"
            placeholder="可选关注点（如：通过率变化、低星评价）"
            :disabled="loading"
            @keyup.enter="generate({ forceRefresh: false })"
          />
        </div>

        <div class="flex flex-wrap items-center gap-2 shrink-0">
          <Button
            type="button"
            size="sm"
            class="h-8 px-3.5 text-xs"
            data-testid="brief-generate-btn"
            :disabled="loading"
            @click="generate({ forceRefresh: false })"
          >
            <Loader2 v-if="loading" class="size-3.5 animate-spin" aria-hidden="true" />
            <Sparkles v-else class="size-3.5" aria-hidden="true" />
            <span>{{ loading ? '正在生成简报...' : brief ? '按当前条件生成' : '生成经营简报' }}</span>
          </Button>

          <Button
            v-if="brief && brief.periodType === periodType"
            type="button"
            size="sm"
            variant="outline"
            class="h-8 px-3 text-xs"
            data-testid="brief-refresh-btn"
            :disabled="loading || cooldownRemaining > 0"
            @click="generate({ forceRefresh: true })"
          >
            <RefreshCw class="size-3.5" aria-hidden="true" />
            <span>{{ cooldownRemaining > 0 ? `冷却中 (${cooldownRemaining}s)` : '强制重算' }}</span>
          </Button>
        </div>
      </div>

      <!-- Error Banner -->
      <div
        v-if="error"
        data-testid="brief-error"
        class="rounded-xl border border-destructive/30 bg-destructive/5 px-3.5 py-2.5 text-xs text-destructive"
      >
        {{ error }}
      </div>

      <!-- Loading State -->
      <div
        v-if="loading && !brief"
        data-testid="brief-loading"
        class="space-y-3 rounded-xl border border-border bg-muted/20 p-4 text-xs"
      >
        <div class="flex items-center gap-2 font-medium text-foreground">
          <Loader2 class="size-4 animate-spin text-primary" aria-hidden="true" />
          <span>正在汇总两周期环比数据并核验核心经营指标...</span>
        </div>
        <div class="grid grid-cols-2 gap-2.5 sm:grid-cols-3">
          <div v-for="n in 6" :key="n" class="h-16 animate-pulse rounded-lg bg-muted" />
        </div>
      </div>

      <!-- Generated Brief Content -->
      <div v-if="brief" data-testid="brief-content" class="space-y-4">
        <!-- Meta & Output Actions -->
        <div class="flex flex-col gap-2.5 border-b border-border pb-3 sm:flex-row sm:items-center sm:justify-between">
          <div class="flex flex-wrap items-center gap-1.5 text-xs text-muted-foreground">
            <span class="font-semibold text-foreground">{{ brief.scopeName || scopeLabel }}</span>
            <span>·</span>
            <span>{{ brief.periodLabel || (brief.periodType === 'MONTHLY' ? '近 30 天月报' : '近 7 天周报') }}</span>
            <span v-if="brief.startDate && brief.endDate" class="tabular-nums">
              ({{ brief.startDate }} ~ {{ brief.endDate }})
            </span>
            <Badge variant="outline" class="text-[10.5px] font-normal" data-testid="brief-source-badge">
              {{ brief.source === 'LLM' ? 'AI 洞察增强' : '实时汇总简报' }}
            </Badge>
            <Badge
              v-if="brief.cached"
              variant="secondary"
              class="text-[10.5px] font-normal text-emerald-700 dark:text-emerald-300"
              data-testid="brief-cached-badge"
            >
              缓存命中
            </Badge>
            <span v-if="brief.generatedAt" class="text-[11px] tabular-nums">
              {{ brief.generatedAt }}
            </span>
          </div>

          <div class="flex flex-wrap items-center gap-1.5">
            <Button
              type="button"
              size="sm"
              variant="outline"
              class="h-7 px-2.5 text-xs"
              data-testid="brief-copy-md-btn"
              :disabled="!brief.markdownReport"
              @click="copyMarkdown"
            >
              <Check v-if="copied" class="size-3.5 text-emerald-600" aria-hidden="true" />
              <Copy v-else class="size-3.5" aria-hidden="true" />
              <span>{{ copied ? '已复制' : '复制 Markdown' }}</span>
            </Button>

            <Button
              type="button"
              size="sm"
              variant="outline"
              class="h-7 px-2.5 text-xs"
              data-testid="brief-download-md-btn"
              :disabled="!brief.markdownReport"
              @click="downloadMarkdown"
            >
              <Download class="size-3.5" aria-hidden="true" />
              <span>下载 .md</span>
            </Button>

            <Button
              type="button"
              size="sm"
              variant="outline"
              class="h-7 px-2.5 text-xs"
              data-testid="brief-print-btn"
              @click="printBrief"
            >
              <Printer class="size-3.5" aria-hidden="true" />
              <span>打印 / 导出 PDF</span>
            </Button>
          </div>
        </div>

        <div
          v-if="copyFallbackHint"
          data-testid="brief-copy-fallback-hint"
          class="rounded-lg border border-amber-200 bg-amber-50/80 px-3 py-2 text-xs text-amber-900 dark:border-amber-800/60 dark:bg-amber-950/35 dark:text-amber-200"
        >
          {{ copyFallbackHint }}
        </div>

        <!-- Executive Headline -->
        <div
          v-if="brief.headline"
          data-testid="brief-headline"
          class="rounded-xl border border-indigo-200/70 bg-indigo-50/45 px-4 py-3 text-sm font-medium leading-relaxed text-foreground dark:border-indigo-900/60 dark:bg-indigo-950/25"
        >
          {{ brief.headline }}
        </div>

        <!-- KPI Facts Grid -->
        <section
          v-if="factsList.length"
          aria-label="核心经营指标环比"
          data-testid="brief-facts-grid"
          class="grid grid-cols-1 gap-2.5 sm:grid-cols-2 lg:grid-cols-3"
        >
          <article
            v-for="fact in factsList"
            :key="fact.factId"
            :data-testid="`brief-fact-${fact.factId}`"
            class="rounded-xl border border-border bg-muted/25 p-3 space-y-1.5"
          >
            <div class="flex items-center justify-between gap-1.5">
              <span class="text-xs font-medium text-muted-foreground truncate">{{ fact.label }}</span>
            </div>
            <div class="text-lg font-bold tracking-tight text-foreground tabular-nums">
              {{ fact.currentValue ?? '—' }}
            </div>
            <div class="flex flex-wrap items-center gap-1.5 text-[11px] tabular-nums">
              <span
                class="rounded-full px-1.5 py-0.5 font-semibold"
                :class="trendPillClass(fact.trend, fact.factId)"
              >
                {{ fact.deltaText || '—' }}
              </span>
              <span v-if="fact.previousValue" class="text-muted-foreground">
                上期 {{ fact.previousValue }}
              </span>
            </div>
            <p v-if="fact.detail" class="text-[11px] leading-snug text-muted-foreground">
              {{ fact.detail }}
            </p>
          </article>
        </section>

        <!-- Review Tags -->
        <section
          v-if="brief.reviewTags"
          data-testid="brief-review-tags"
          class="rounded-xl border border-border bg-muted/20 p-3 text-xs space-y-2"
        >
          <div class="flex flex-wrap items-center justify-between gap-2">
            <span class="font-semibold text-foreground">学员口碑焦点</span>
            <span class="text-muted-foreground tabular-nums">
              综合 {{ brief.reviewTags.avgStars != null ? Number(brief.reviewTags.avgStars).toFixed(2) : '—' }} 星 ·
              共 {{ brief.reviewTags.reviewCount ?? 0 }} 条评价
            </span>
          </div>
          <p v-if="brief.reviewTags.summaryText" class="text-muted-foreground leading-relaxed">
            {{ brief.reviewTags.summaryText }}
          </p>
          <div class="flex flex-wrap gap-1.5">
            <span
              v-for="(tag, idx) in brief.reviewTags.pros || []"
              :key="`pro-${idx}`"
              class="rounded-full bg-emerald-50 px-2.5 py-0.5 text-[11px] font-medium text-emerald-700 dark:bg-emerald-950/50 dark:text-emerald-300"
            >
              👍 {{ tag }}
            </span>
            <span
              v-for="(tag, idx) in brief.reviewTags.cons || []"
              :key="`con-${idx}`"
              class="rounded-full bg-amber-50 px-2.5 py-0.5 text-[11px] font-medium text-amber-800 dark:bg-amber-950/50 dark:text-amber-300"
            >
              ⚠ {{ tag }}
            </span>
          </div>
        </section>

        <!-- Highlights, Risks, Actions -->
        <div class="grid grid-cols-1 gap-3 lg:grid-cols-3 text-xs">
          <!-- Highlights -->
          <section
            data-testid="brief-highlights"
            class="rounded-xl border border-emerald-200/80 bg-emerald-50/35 p-3.5 space-y-2.5 dark:border-emerald-900/50 dark:bg-emerald-950/15"
          >
            <h4 class="font-semibold text-emerald-800 dark:text-emerald-300">核心亮点</h4>
            <div v-if="!highlightsList.length" class="text-muted-foreground">本期暂无突出亮点</div>
            <ul v-else class="space-y-2">
              <li v-for="(item, idx) in highlightsList" :key="idx" class="space-y-1">
                <div class="flex flex-wrap items-center gap-1.5">
                  <span class="font-semibold text-foreground">{{ item.title }}</span>
                  <span
                    v-for="fid in item.factIds || []"
                    :key="fid"
                    class="rounded bg-emerald-100 px-1.5 py-0.2 text-[10px] font-semibold text-emerald-800 dark:bg-emerald-950/70 dark:text-emerald-300"
                  >
                    {{ factLabelOf(fid) }}
                  </span>
                </div>
                <p v-if="item.detail" class="leading-relaxed text-muted-foreground">{{ item.detail }}</p>
              </li>
            </ul>
          </section>

          <!-- Risks -->
          <section
            data-testid="brief-risks"
            class="rounded-xl border border-amber-200/80 bg-amber-50/35 p-3.5 space-y-2.5 dark:border-amber-900/50 dark:bg-amber-950/15"
          >
            <h4 class="font-semibold text-amber-800 dark:text-amber-300">风险预警</h4>
            <div v-if="!risksList.length" class="text-muted-foreground">本期未发现明显经营风险</div>
            <ul v-else class="space-y-2">
              <li v-for="(item, idx) in risksList" :key="idx" class="space-y-1">
                <div class="flex flex-wrap items-center gap-1.5">
                  <span class="font-semibold text-foreground">{{ item.title }}</span>
                  <span
                    v-for="fid in item.factIds || []"
                    :key="fid"
                    class="rounded bg-amber-100 px-1.5 py-0.2 text-[10px] font-semibold text-amber-800 dark:bg-amber-950/70 dark:text-amber-300"
                  >
                    {{ factLabelOf(fid) }}
                  </span>
                </div>
                <p v-if="item.detail" class="leading-relaxed text-muted-foreground">{{ item.detail }}</p>
              </li>
            </ul>
          </section>

          <!-- Actions -->
          <section
            data-testid="brief-actions"
            class="rounded-xl border border-blue-200/80 bg-blue-50/35 p-3.5 space-y-2.5 dark:border-blue-900/50 dark:bg-blue-950/15"
          >
            <h4 class="font-semibold text-blue-800 dark:text-blue-300">下期优先行动</h4>
            <div v-if="!actionsList.length" class="text-muted-foreground">暂无待执行专项行动</div>
            <ul v-else class="space-y-2">
              <li v-for="(item, idx) in actionsList" :key="idx" class="space-y-1">
                <div class="flex flex-wrap items-center gap-1.5">
                  <span
                    class="rounded px-1.5 py-0.5 font-mono text-[10px] font-bold"
                    :class="priorityClass(item.priority)"
                  >
                    {{ item.priority || 'P1' }}
                  </span>
                  <span v-if="item.ownerHint" class="text-[11px] font-medium text-muted-foreground">
                    {{ item.ownerHint }}
                  </span>
                  <span
                    v-for="fid in item.factIds || []"
                    :key="fid"
                    class="rounded bg-blue-100 px-1.5 py-0.2 text-[10px] font-semibold text-blue-800 dark:bg-blue-950/70 dark:text-blue-300"
                  >
                    {{ factLabelOf(fid) }}
                  </span>
                </div>
                <p class="leading-relaxed text-foreground">{{ item.action }}</p>
              </li>
            </ul>
          </section>
        </div>

        <!-- Collapsible Raw Markdown -->
        <div v-if="brief.markdownReport" class="rounded-xl border border-border bg-muted/20">
          <button
            type="button"
            data-testid="brief-markdown-toggle"
            class="flex w-full items-center justify-between px-3.5 py-2 text-xs font-medium text-muted-foreground hover:text-foreground cursor-pointer"
            @click="rawMarkdownOpen = !rawMarkdownOpen"
          >
            <span>查看完整 Markdown 原文</span>
            <ChevronDown
              class="size-4 transition-transform"
              :class="rawMarkdownOpen ? 'rotate-180' : ''"
              aria-hidden="true"
            />
          </button>
          <div v-if="rawMarkdownOpen" class="border-t border-border p-3.5">
            <pre
              data-testid="brief-markdown-raw"
              class="max-h-72 overflow-auto whitespace-pre-wrap break-words rounded-lg bg-background p-3 font-mono text-[11.5px] leading-relaxed text-foreground"
            >{{ brief.markdownReport }}</pre>
          </div>
        </div>
      </div>
    </CardContent>
  </Card>

  <!-- Dedicated Print Sheet (hidden on screen via tailwind.css; printed clean white-bg when body.ydt-printing-ops-brief is active) -->
  <Teleport to="body">
    <div v-if="brief" class="ops-brief-print-sheet" data-testid="ops-brief-print-sheet">
      <div class="ops-brief-print-section" style="border-bottom: 2px solid #09090b; padding-bottom: 10px; margin-bottom: 14px;">
        <h1 style="font-size: 20px; font-weight: 700; margin: 0 0 4px;">
          {{ brief.scopeName || scopeLabel }} · {{ brief.periodLabel || '经营简报' }}
        </h1>
        <div style="font-size: 12px; color: #52525b;">
          统计区间：{{ brief.startDate || '—' }} 至 {{ brief.endDate || '—' }} ｜ 生成时间：{{ brief.generatedAt || '—' }} ｜ 来源：{{ brief.source === 'LLM' ? 'AI 洞察增强' : '实时汇总简报' }}
        </div>
        <p v-if="brief.headline" style="margin: 8px 0 0; font-size: 14px; font-weight: 600;">
          {{ brief.headline }}
        </p>
      </div>

      <div v-if="factsList.length" class="ops-brief-print-section" style="margin-bottom: 16px;">
        <h2 style="font-size: 14px; font-weight: 700; margin: 0 0 8px;">核心指标自然日环比一览</h2>
        <table style="width: 100%; border-collapse: collapse; font-size: 12px;">
          <thead>
            <tr style="border-bottom: 1px solid #d4d4d8; text-align: left;">
              <th style="padding: 6px;">指标</th>
              <th style="padding: 6px;">本周期</th>
              <th style="padding: 6px;">上周期</th>
              <th style="padding: 6px;">环比</th>
              <th style="padding: 6px;">补充说明</th>
            </tr>
          </thead>
          <tbody>
            <tr v-for="fact in factsList" :key="fact.factId" style="border-bottom: 1px solid #e4e4e7;">
              <td style="padding: 6px;">{{ fact.label }}</td>
              <td style="padding: 6px; font-weight: 600;">{{ fact.currentValue }}</td>
              <td style="padding: 6px;">{{ fact.previousValue }}</td>
              <td style="padding: 6px;">{{ fact.deltaText }}</td>
              <td style="padding: 6px;">{{ fact.detail || '—' }}</td>
            </tr>
          </tbody>
        </table>
      </div>

      <div v-if="highlightsList.length" class="ops-brief-print-section" style="margin-bottom: 14px;">
        <h2 style="font-size: 14px; font-weight: 700; margin: 0 0 6px;">核心亮点</h2>
        <ul style="margin: 0; padding-left: 18px; font-size: 12px;">
          <li v-for="(item, idx) in highlightsList" :key="idx" style="margin-bottom: 4px;">
            <strong>{{ item.title }}</strong>（{{ formatFactLabels(item.factIds) }}）：{{ item.detail }}
          </li>
        </ul>
      </div>

      <div v-if="risksList.length" class="ops-brief-print-section" style="margin-bottom: 14px;">
        <h2 style="font-size: 14px; font-weight: 700; margin: 0 0 6px;">风险预警</h2>
        <ul style="margin: 0; padding-left: 18px; font-size: 12px;">
          <li v-for="(item, idx) in risksList" :key="idx" style="margin-bottom: 4px;">
            <strong>{{ item.title }}</strong>（{{ formatFactLabels(item.factIds) }}）：{{ item.detail }}
          </li>
        </ul>
      </div>

      <div v-if="actionsList.length" class="ops-brief-print-section" style="margin-bottom: 14px;">
        <h2 style="font-size: 14px; font-weight: 700; margin: 0 0 6px;">下期优先行动</h2>
        <ul style="margin: 0; padding-left: 18px; font-size: 12px;">
          <li v-for="(item, idx) in actionsList" :key="idx" style="margin-bottom: 4px;">
            <strong>[{{ item.priority || 'P1' }}]</strong> {{ item.action }}（负责建议：{{ item.ownerHint || '运营团队' }}，关联指标：{{ formatFactLabels(item.factIds) }}）
          </li>
        </ul>
      </div>

      <div v-if="brief.reviewTags" class="ops-brief-print-section" style="margin-bottom: 14px;">
        <h2 style="font-size: 14px; font-weight: 700; margin: 0 0 6px;">口碑标签快照</h2>
        <div style="font-size: 12px; color: #27272a;">
          累计有效评价：{{ brief.reviewTags.reviewCount ?? 0 }} 条，综合均星：{{ brief.reviewTags.avgStars ?? 0 }} 星
          <span v-if="brief.reviewTags.pros?.length"> ｜ 正向高频：{{ brief.reviewTags.pros.join('、') }}</span>
          <span v-if="brief.reviewTags.cons?.length"> ｜ 待改善：{{ brief.reviewTags.cons.join('、') }}</span>
        </div>
        <p v-if="brief.reviewTags.summaryText" style="margin: 4px 0 0; font-size: 12px; color: #52525b;">
          {{ brief.reviewTags.summaryText }}
        </p>
      </div>
    </div>
  </Teleport>
</template>

<script setup>
import { computed, onActivated, onBeforeUnmount, onDeactivated, ref } from 'vue'
import { Check, ChevronDown, Copy, Download, Loader2, Printer, RefreshCw, Sparkles } from 'lucide-vue-next'
import { ElMessage } from 'element-plus'
import { opsBriefGenerate } from '@/api/copilot'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
import { downloadBlob } from '@/utils/download'

const PRINT_BODY_CLASS = 'ydt-printing-ops-brief'

const PERIOD_OPTIONS = [
  { value: 'WEEKLY', label: '周报 · 近 7 天' },
  { value: 'MONTHLY', label: '月报 · 近 30 天' },
]

const props = defineProps({
  isAdmin: { type: Boolean, default: false },
  isSchool: { type: Boolean, default: false },
})

const periodType = ref('WEEKLY')
const focus = ref('')
const loading = ref(false)
const error = ref('')
const brief = ref(null)
const rawMarkdownOpen = ref(false)
const copied = ref(false)
const copyFallbackHint = ref('')
const cooldownRemaining = ref(0)

const cooldownDeadlineByPeriod = new Map()
let requestSeq = 0
let cooldownTimer = null
let copyResetTimer = null
let printFallbackTimer = null
let activeAfterPrintHandler = null
let disposed = false

const scopeLabel = computed(() => (props.isAdmin ? '全平台范围' : props.isSchool ? '本校范围' : '经营范围'))
const factsList = computed(() => (Array.isArray(brief.value?.facts) ? brief.value.facts : []))
const factLabelMap = computed(() => {
  const map = new Map()
  for (const item of factsList.value) {
    if (item?.factId && item?.label) {
      map.set(item.factId, item.label)
    }
  }
  return map
})

function factLabelOf(fid) {
  return factLabelMap.value.get(fid) || fid
}

function formatFactLabels(factIds) {
  return (Array.isArray(factIds) ? factIds : []).map((fid) => factLabelOf(fid)).join('、') || '综合指标'
}
const highlightsList = computed(() => (Array.isArray(brief.value?.highlights) ? brief.value.highlights : []))
const risksList = computed(() => (Array.isArray(brief.value?.risks) ? brief.value.risks : []))
const actionsList = computed(() => (Array.isArray(brief.value?.actions) ? brief.value.actions : []))

function stopCooldownTimer() {
  if (cooldownTimer !== null) {
    globalThis.clearInterval(cooldownTimer)
    cooldownTimer = null
  }
}

function syncCooldownForPeriod(period) {
  stopCooldownTimer()
  const deadline = cooldownDeadlineByPeriod.get(period) || 0
  const tick = () => {
    const left = Math.max(0, Math.ceil((deadline - Date.now()) / 1000))
    cooldownRemaining.value = left
    if (left <= 0) {
      cooldownDeadlineByPeriod.delete(period)
      stopCooldownTimer()
    }
  }
  tick()
  if (cooldownRemaining.value > 0) {
    cooldownTimer = globalThis.setInterval(tick, 1000)
  }
}

function recordCooldown(period, seconds) {
  const sec = Math.max(0, Math.ceil(Number(seconds) || 0))
  if (!period || sec <= 0) return
  cooldownDeadlineByPeriod.set(period, Date.now() + sec * 1000)
  if (periodType.value === period) {
    syncCooldownForPeriod(period)
  }
}

function selectPeriod(nextPeriod) {
  if (periodType.value === nextPeriod) return
  requestSeq += 1
  loading.value = false
  periodType.value = nextPeriod
  error.value = ''
  copyFallbackHint.value = ''
  syncCooldownForPeriod(nextPeriod)
}

async function generate({ forceRefresh = false } = {}) {
  if (loading.value) return
  const targetPeriod = periodType.value
  const seq = ++requestSeq
  loading.value = true
  error.value = ''
  copyFallbackHint.value = ''

  try {
    const trimmedFocus = String(focus.value || '').trim().slice(0, 120)
    const payload = {
      periodType: targetPeriod,
      forceRefresh: Boolean(forceRefresh),
    }
    if (trimmedFocus) {
      payload.focus = trimmedFocus
    }
    const res = await opsBriefGenerate(payload, { silentError: true })
    if (disposed || seq !== requestSeq || periodType.value !== targetPeriod) return
    brief.value = res && typeof res === 'object' ? res : null
    if (Number(res?.cooldownRemainingSeconds) > 0) {
      const waitSec = Math.ceil(Number(res.cooldownRemainingSeconds))
      recordCooldown(targetPeriod, waitSec)
      ElMessage.warning?.(`强制重算冷却中，请 ${waitSec} 秒后再试`)
    }
  } catch (err) {
    if (disposed || seq !== requestSeq || periodType.value !== targetPeriod) return
    error.value = err?.displayMessage || err?.message || '经营简报生成失败，请稍后重试'
  } finally {
    if (!disposed && seq === requestSeq) {
      loading.value = false
    }
  }
}

function fallbackExecCommandCopy(text) {
  if (typeof document === 'undefined' || typeof document.execCommand !== 'function') {
    return false
  }
  const ta = document.createElement('textarea')
  ta.value = text
  ta.setAttribute('readonly', '')
  ta.style.position = 'fixed'
  ta.style.top = '-9999px'
  ta.style.left = '-9999px'
  document.body.appendChild(ta)
  ta.select()
  let ok = false
  try {
    ok = Boolean(document.execCommand('copy'))
  } catch {
    ok = false
  } finally {
    ta.remove()
  }
  return ok
}

function markCopiedSuccess() {
  copied.value = true
  if (copyResetTimer !== null) {
    globalThis.clearTimeout(copyResetTimer)
  }
  copyResetTimer = globalThis.setTimeout(() => {
    copied.value = false
    copyResetTimer = null
  }, 2000)
  ElMessage.success?.('简报 Markdown 已复制到剪贴板')
}

async function copyMarkdown() {
  const md = String(brief.value?.markdownReport || '')
  if (!md) return
  copyFallbackHint.value = ''

  if (typeof navigator !== 'undefined' && typeof navigator.clipboard?.writeText === 'function') {
    try {
      await navigator.clipboard.writeText(md)
      if (disposed) return
      markCopiedSuccess()
      return
    } catch {
      if (disposed) return
      // fall through to execCommand fallback
    }
  }

  if (fallbackExecCommandCopy(md)) {
    markCopiedSuccess()
    return
  }

  rawMarkdownOpen.value = true
  copyFallbackHint.value = '当前环境不支持自动写入剪贴板，已为您展开完整 Markdown 原文，请手动全选复制。'
  ElMessage.warning?.('自动复制受限，已展开原文供手动复制')
}

function sanitizeFilenameSegment(raw) {
  return (
    String(raw || '')
      .replace(/[\\/:*?"<>|\r\n\t]+/g, '_')
      .replace(/\s+/g, '_')
      .replace(/^_+|_+$/g, '')
      .slice(0, 40) || (props.isAdmin ? '全平台' : '本校')
  )
}

function downloadMarkdown() {
  const md = String(brief.value?.markdownReport || '')
  if (!md) {
    ElMessage.warning?.('当前暂无可下载的简报内容')
    return
  }
  const safeScope = sanitizeFilenameSegment(brief.value?.scopeName || scopeLabel.value)
  const periodTag = brief.value?.periodType === 'MONTHLY' ? '月报' : '周报'
  const dateTag = String(brief.value?.endDate || '').replace(/[^0-9-]/g, '') || 'latest'
  const filename = `${safeScope}_经营${periodTag}_${dateTag}.md`
  downloadBlob(new Blob([md], { type: 'text/markdown;charset=utf-8' }), filename)
  ElMessage.success?.('经营简报已开始下载')
}

function cleanupPrintMode() {
  if (printFallbackTimer !== null) {
    globalThis.clearTimeout(printFallbackTimer)
    printFallbackTimer = null
  }
  if (activeAfterPrintHandler && typeof window !== 'undefined') {
    window.removeEventListener('afterprint', activeAfterPrintHandler)
    activeAfterPrintHandler = null
  }
  if (typeof document !== 'undefined') {
    document.body.classList.remove(PRINT_BODY_CLASS)
  }
}

function printBrief() {
  if (!brief.value || typeof document === 'undefined') return
  cleanupPrintMode()
  document.body.classList.add(PRINT_BODY_CLASS)

  activeAfterPrintHandler = () => {
    cleanupPrintMode()
  }
  if (typeof window !== 'undefined') {
    window.addEventListener('afterprint', activeAfterPrintHandler, { once: true })
  }
  printFallbackTimer = globalThis.setTimeout(() => {
    cleanupPrintMode()
  }, 60_000)

  if (typeof window !== 'undefined' && typeof window.print === 'function') {
    try {
      window.print()
    } catch {
      cleanupPrintMode()
      ElMessage.error?.('浏览器打印调用失败，请使用「下载 .md」保存')
    }
  } else {
    cleanupPrintMode()
    ElMessage.warning?.('当前环境不支持浏览器打印，请使用「下载 .md」保存')
  }
}

function trendPillClass(trend, factId = '') {
  const inverseSemantics = factId === 'F8'
  if (trend === 'UP') {
    return inverseSemantics
      ? 'bg-amber-50 text-amber-700 dark:bg-amber-950/50 dark:text-amber-300'
      : 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/50 dark:text-emerald-300'
  }
  if (trend === 'DOWN') {
    return inverseSemantics
      ? 'bg-emerald-50 text-emerald-700 dark:bg-emerald-950/50 dark:text-emerald-300'
      : 'bg-rose-50 text-rose-700 dark:bg-rose-950/50 dark:text-rose-300'
  }
  return 'bg-muted text-muted-foreground'
}

function priorityClass(priority) {
  if (priority === 'P0') return 'bg-rose-600 text-white'
  if (priority === 'P1') return 'bg-amber-100 text-amber-800 dark:bg-amber-950/70 dark:text-amber-300'
  return 'bg-blue-100 text-blue-700 dark:bg-blue-950/70 dark:text-blue-300'
}

onActivated(() => {
  syncCooldownForPeriod(periodType.value)
})

onDeactivated(() => {
  requestSeq += 1
  loading.value = false
  stopCooldownTimer()
  cleanupPrintMode()
})

onBeforeUnmount(() => {
  disposed = true
  requestSeq += 1
  stopCooldownTimer()
  if (copyResetTimer !== null) {
    globalThis.clearTimeout(copyResetTimer)
    copyResetTimer = null
  }
  cleanupPrintMode()
})

defineExpose({ generate, brief, periodType, cooldownRemaining, cleanupPrintMode })
</script>

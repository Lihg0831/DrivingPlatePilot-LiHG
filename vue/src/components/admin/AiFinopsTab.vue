<template>
  <div class="space-y-5" data-testid="ai-finops-tab">
    <WsFilterBar>
      <div class="flex flex-wrap items-center gap-2">
        <span class="text-xs font-medium text-muted-foreground">统计周期：</span>
        <div class="inline-flex rounded-lg border border-border bg-muted/40 p-0.5">
          <button
            v-for="opt in DAY_OPTIONS"
            :key="opt"
            type="button"
            :data-testid="`finops-days-${opt}`"
            class="rounded-md px-2.5 py-1 text-xs font-medium transition-colors"
            :class="days === opt
              ? 'bg-background text-foreground shadow-xs'
              : 'text-muted-foreground hover:text-foreground'"
            @click="changeDays(opt)"
          >
            近 {{ opt }} 天
          </button>
        </div>

        <WsStatusBadge
          :value="overview?.budgetStatus || 'NORMAL'"
          :label="budgetStatusLabel(overview?.budgetStatus)"
          :tone="budgetStatusTone(overview?.budgetStatus)"
          data-testid="finops-budget-status-badge"
        />
      </div>

      <template #actions>
        <Button
          type="button"
          variant="outline"
          size="sm"
          :disabled="loading"
          data-testid="finops-refresh-btn"
          @click="loadOverview"
        >
          <RefreshCw class="size-3.5" :class="{ 'animate-spin': loading }" aria-hidden="true" />
          <span>刷新看板</span>
        </Button>
      </template>
    </WsFilterBar>

    <WsErrorBanner
      v-if="loadError"
      :message="loadError"
      :loading="loading"
      test-id="finops-error-banner"
      retry-test-id="finops-retry-btn"
      @retry="loadOverview"
    />

    <!-- KPI Cards -->
    <div class="grid grid-cols-1 gap-3 sm:grid-cols-2 xl:grid-cols-4">
      <WsStatCard
        label="今日已消耗 / 日预算"
        :value="`¥${formatMoney(overview?.dailySpentYuan)}`"
        :hint="`上限 ¥${formatMoney(configForm.dailyBudgetYuan)}（软预警 ${Math.round((configForm.softWarnRatio || 0.8) * 100)}%）`"
        data-testid="finops-kpi-daily"
      />
      <WsStatCard
        label="本月已消耗 / 月预算"
        :value="`¥${formatMoney(overview?.monthlySpentYuan)}`"
        :hint="`上限 ¥${formatMoney(configForm.monthlyBudgetYuan)}`"
        data-testid="finops-kpi-monthly"
      />
      <WsStatCard
        label="周期 Token 与费用"
        :value="formatCompactTokens((overview?.totalInputTokens || 0) + (overview?.totalOutputTokens || 0))"
        :hint="`估算费用 ¥${formatMoney(overview?.totalCostYuan)} · 精确计费占比 ${Number(overview?.providerRatio || 0).toFixed(1)}%`"
        data-testid="finops-kpi-tokens"
      />
      <WsStatCard
        label="调用 / 路由 / 熔断"
        :value="`${overview?.allowedCalls ?? 0} 次`"
        :hint="`分级路由 ${overview?.routedCalls ?? 0} 次 · 预算熔断 ${overview?.blockedCalls ?? 0} 次`"
        data-testid="finops-kpi-calls"
      />
    </div>

    <!-- Pure SVG Daily Cost & Token Trend Chart + Budget Progress -->
    <div class="grid grid-cols-1 gap-4 lg:grid-cols-3">
      <section class="lg:col-span-2 rounded-xl border border-[var(--ws-border)] bg-[var(--ws-surface)] p-4 space-y-3">
        <div class="flex flex-wrap items-center justify-between gap-2">
          <div>
            <h3 class="text-sm font-semibold text-foreground">每日 AI 估算费用与 Token 趋势</h3>
            <p class="text-xs text-muted-foreground">按北京时间自然日统计（不含预算熔断拦截空转）</p>
          </div>
          <div class="flex items-center gap-3 text-[11px] text-muted-foreground">
            <span class="inline-flex items-center gap-1">
              <span class="inline-block size-2.5 rounded-xs bg-blue-600" /> 费用（元）
            </span>
            <span class="inline-flex items-center gap-1">
              <span class="inline-block size-2.5 rounded-full bg-emerald-500" /> Token 规模
            </span>
          </div>
        </div>

        <div v-if="dailyChartBars.length === 0" class="py-10 text-center text-xs text-muted-foreground">
          暂无周期调用记录
        </div>
        <div v-else class="w-full overflow-x-auto">
          <svg
            viewBox="0 0 640 200"
            class="w-full min-w-[480px] h-48 select-none"
            role="img"
            aria-label="每日 AI 费用与 Token 趋势图"
            data-testid="finops-daily-svg"
          >
            <line x1="36" y1="20" x2="624" y2="20" stroke="currentColor" stroke-opacity="0.08" stroke-dasharray="3 3" />
            <line x1="36" y1="90" x2="624" y2="90" stroke="currentColor" stroke-opacity="0.08" stroke-dasharray="3 3" />
            <line x1="36" y1="160" x2="624" y2="160" stroke="currentColor" stroke-opacity="0.16" />

            <text x="4" y="24" font-size="10" fill="currentColor" fill-opacity="0.55">
              ¥{{ maxDailyCost.toFixed(2) }}
            </text>
            <text x="4" y="162" font-size="10" fill="currentColor" fill-opacity="0.55">¥0</text>

            <rect
              v-for="bar in dailyChartBars"
              :key="`bar-${bar.date}`"
              :x="bar.x"
              :y="bar.y"
              :width="bar.w"
              :height="bar.h"
              rx="3"
              fill="#2563eb"
              fill-opacity="0.82"
            >
              <title>{{ bar.date }}：¥{{ Number(bar.costYuan).toFixed(4) }}（{{ bar.totalTokens }} tokens / {{ bar.calls }} 次）</title>
            </rect>

            <polyline
              v-if="tokenLinePoints"
              fill="none"
              stroke="#10b981"
              stroke-width="2"
              stroke-linejoin="round"
              stroke-linecap="round"
              :points="tokenLinePoints"
            />
            <circle
              v-for="pt in dailyChartBars"
              :key="`pt-${pt.date}`"
              :cx="pt.cx"
              :cy="pt.tokenY"
              r="2.6"
              fill="#10b981"
            />

            <text
              v-for="lbl in axisDateLabels"
              :key="`lbl-${lbl.date}`"
              :x="lbl.cx"
              y="182"
              text-anchor="middle"
              font-size="10"
              fill="currentColor"
              fill-opacity="0.6"
            >
              {{ lbl.shortDate }}
            </text>
          </svg>
        </div>
      </section>

      <!-- Global Budget & Tiering Strategy Form -->
      <section class="rounded-xl border border-[var(--ws-border)] bg-[var(--ws-surface)] p-4 space-y-3">
        <div class="flex items-center justify-between gap-2">
          <div>
            <h3 class="text-sm font-semibold text-foreground">智能分级路由与预算策略</h3>
            <p class="text-xs text-muted-foreground">支持按同厂商模型族自动分级降本，支持一键回退</p>
          </div>
        </div>

        <form class="space-y-3" @submit.prevent="saveConfig">
          <div class="flex items-center justify-between rounded-lg border border-border bg-muted/30 px-3 py-2">
            <div>
              <div class="text-xs font-medium text-foreground">自动分级模型路由</div>
              <div class="text-[11px] text-muted-foreground">关闭即一键回退至锁定原模型</div>
            </div>
            <button
              type="button"
              role="switch"
              :aria-checked="configForm.tieringEnabled"
              data-testid="finops-tiering-switch"
              class="inline-flex h-5 w-9 shrink-0 items-center rounded-full border transition-colors"
              :class="configForm.tieringEnabled ? 'border-blue-600 bg-blue-600' : 'border-input bg-muted'"
              @click="configForm.tieringEnabled = !configForm.tieringEnabled"
            >
              <span
                class="pointer-events-none block size-3.5 rounded-full bg-white shadow-xs transition-transform"
                :class="configForm.tieringEnabled ? 'translate-x-4' : 'translate-x-0.5'"
              />
            </button>
          </div>

          <div class="flex items-center justify-between rounded-lg border border-border bg-muted/30 px-3 py-2">
            <div>
              <div class="text-xs font-medium text-foreground">同厂商模型族守卫</div>
              <div class="text-[11px] text-muted-foreground">三档模型须同族，拒绝跨厂商误切模型</div>
            </div>
            <button
              type="button"
              role="switch"
              :aria-checked="configForm.geminiOnlyGuard"
              data-testid="finops-gemini-guard-switch"
              class="inline-flex h-5 w-9 shrink-0 items-center rounded-full border transition-colors"
              :class="configForm.geminiOnlyGuard ? 'border-emerald-600 bg-emerald-600' : 'border-input bg-muted'"
              @click="configForm.geminiOnlyGuard = !configForm.geminiOnlyGuard"
            >
              <span
                class="pointer-events-none block size-3.5 rounded-full bg-white shadow-xs transition-transform"
                :class="configForm.geminiOnlyGuard ? 'translate-x-4' : 'translate-x-0.5'"
              />
            </button>
          </div>

          <div class="grid grid-cols-1 gap-2">
            <label class="space-y-1 text-xs">
              <span class="text-muted-foreground">LIGHT 轻量模型</span>
              <Input v-model="configForm.lightModelName" data-testid="finops-light-model-input" class="h-8 text-xs font-mono" />
            </label>
            <label class="space-y-1 text-xs">
              <span class="text-muted-foreground">STANDARD 标准模型</span>
              <Input v-model="configForm.standardModelName" data-testid="finops-standard-model-input" class="h-8 text-xs font-mono" />
            </label>
            <label class="space-y-1 text-xs">
              <span class="text-muted-foreground">FLAGSHIP 旗舰模型</span>
              <Input v-model="configForm.flagshipModelName" data-testid="finops-flagship-model-input" class="h-8 text-xs font-mono" />
            </label>
          </div>

          <div class="grid grid-cols-1 gap-2 sm:grid-cols-2">
            <label class="space-y-1 text-xs min-w-0">
              <span class="text-muted-foreground">日预算(元)</span>
              <Input
                v-model.number="configForm.dailyBudgetYuan"
                type="number"
                step="0.5"
                min="0"
                data-testid="finops-daily-budget-input"
                class="h-8 w-full min-w-0 text-xs tabular-nums"
              />
            </label>
            <label class="space-y-1 text-xs min-w-0">
              <span class="text-muted-foreground">月预算(元)</span>
              <Input
                v-model.number="configForm.monthlyBudgetYuan"
                type="number"
                step="10"
                min="0"
                data-testid="finops-monthly-budget-input"
                class="h-8 w-full min-w-0 text-xs tabular-nums"
              />
            </label>
            <label class="space-y-1 text-xs min-w-0 sm:col-span-2">
              <span class="text-muted-foreground">软预警比例</span>
              <Input
                v-model.number="configForm.softWarnRatio"
                type="number"
                step="0.05"
                min="0.1"
                max="0.99"
                data-testid="finops-warn-ratio-input"
                class="h-8 w-full min-w-0 text-xs tabular-nums"
              />
            </label>
          </div>

          <label class="flex items-center gap-2 text-xs text-foreground cursor-pointer">
            <input
              v-model="configForm.hardCircuitEnabled"
              type="checkbox"
              data-testid="finops-hard-circuit-checkbox"
              class="size-3.5 rounded border-input"
            />
            <span>达硬阈值触发降级熔断（返回确定性中文结果）</span>
          </label>

          <Button
            type="submit"
            size="sm"
            class="w-full"
            :disabled="savingConfig"
            data-testid="finops-save-config-btn"
          >
            <Loader2 v-if="savingConfig" class="size-3.5 animate-spin" aria-hidden="true" />
            <span>{{ savingConfig ? '保存中...' : '保存策略配置' }}</span>
          </Button>
        </form>
      </section>
    </div>

    <!-- Role & Feature Dimension Breakdowns -->
    <div class="grid grid-cols-1 gap-4 lg:grid-cols-2">
      <section class="rounded-xl border border-[var(--ws-border)] bg-[var(--ws-surface)] p-4 space-y-3">
        <h3 class="text-sm font-semibold text-foreground">按角色消费分布</h3>
        <div v-if="roleBreakdown.length === 0" class="py-6 text-center text-xs text-muted-foreground">
          暂无分角色调用记录
        </div>
        <div v-else class="space-y-2.5" data-testid="finops-role-breakdown">
          <div v-for="item in roleBreakdown" :key="item.code" class="space-y-1">
            <div class="flex items-center justify-between text-xs">
              <span class="font-medium text-foreground">{{ item.label }} ({{ item.code }})</span>
              <span class="tabular-nums text-muted-foreground">
                ¥{{ formatMoney(item.costYuan) }} · {{ formatCompactTokens(item.totalTokens) }} · {{ item.calls }} 次
              </span>
            </div>
            <div class="h-2 w-full overflow-hidden rounded-full bg-muted">
              <div
                class="h-full rounded-full bg-blue-600 transition-all"
                :style="{ width: barWidth(item.costYuan, maxRoleCost) }"
              />
            </div>
          </div>
        </div>
      </section>

      <section class="rounded-xl border border-[var(--ws-border)] bg-[var(--ws-surface)] p-4 space-y-3">
        <h3 class="text-sm font-semibold text-foreground">按功能模块消费排行</h3>
        <div v-if="featureBreakdown.length === 0" class="py-6 text-center text-xs text-muted-foreground">
          暂无分模块调用记录
        </div>
        <div v-else class="space-y-2.5" data-testid="finops-feature-breakdown">
          <div v-for="item in featureBreakdown.slice(0, 8)" :key="item.code" class="space-y-1">
            <div class="flex items-center justify-between text-xs">
              <span class="font-medium text-foreground">{{ item.label }}</span>
              <span class="tabular-nums text-muted-foreground">
                ¥{{ formatMoney(item.costYuan) }} · {{ formatCompactTokens(item.totalTokens) }} · {{ item.calls }} 次
              </span>
            </div>
            <div class="h-2 w-full overflow-hidden rounded-full bg-muted">
              <div
                class="h-full rounded-full bg-indigo-500 transition-all"
                :style="{ width: barWidth(item.costYuan, maxFeatureCost) }"
              />
            </div>
          </div>
        </div>
      </section>
    </div>

    <!-- Configurable Model Pricing Table -->
    <section class="rounded-xl border border-[var(--ws-border)] bg-[var(--ws-surface)] p-4 space-y-3">
      <div class="flex flex-wrap items-center justify-between gap-2">
        <div>
          <h3 class="text-sm font-semibold text-foreground">可配置模型 Token 单价表（元 / 百万 Token）</h3>
          <p class="text-xs text-muted-foreground">优先匹配自定义单价（精确 > 最长前缀），未命中回退内置只读默认单价</p>
        </div>
        <Button type="button" size="sm" variant="outline" data-testid="finops-add-pricing-btn" @click="openPricingModal()">
          <Plus class="size-3.5" aria-hidden="true" />
          <span>新增 / 覆盖单价</span>
        </Button>
      </div>

      <WsDataTable
        data-testid="finops-pricing-table"
        aria-label="模型单价表"
        min-width="760px"
        :loading="loading"
        :empty="pricingList.length === 0"
        empty-title="暂无单价条目"
      >
        <template #header>
          <TableRow>
            <TableHead>模型匹配模式</TableHead>
            <TableHead>展示名称</TableHead>
            <TableHead>分级</TableHead>
            <TableHead class="text-right">输入/1M</TableHead>
            <TableHead class="text-right">输出/1M</TableHead>
            <TableHead class="text-right">缓存输入/1M</TableHead>
            <TableHead>来源</TableHead>
            <TableHead class="text-right">操作</TableHead>
          </TableRow>
        </template>

        <TableRow v-for="p in pricingList" :key="`${p.id || 'builtin'}-${p.modelPattern}`">
          <TableCell class="font-mono text-xs font-medium">{{ p.modelPattern }}</TableCell>
          <TableCell class="text-xs">{{ p.displayName }}</TableCell>
          <TableCell>
            <Badge variant="outline" class="font-mono text-[10.5px]">{{ p.tierLevel }}</Badge>
          </TableCell>
          <TableCell class="text-right tabular-nums text-xs">¥{{ Number(p.inputPricePer1m || 0).toFixed(4) }}</TableCell>
          <TableCell class="text-right tabular-nums text-xs">¥{{ Number(p.outputPricePer1m || 0).toFixed(4) }}</TableCell>
          <TableCell class="text-right tabular-nums text-xs">¥{{ Number(p.cachedInputPricePer1m || 0).toFixed(4) }}</TableCell>
          <TableCell>
            <WsStatusBadge
              :value="p.builtinDefault ? 'BUILTIN' : (p.enabled ? 'CUSTOM' : 'DISABLED')"
              :label="p.builtinDefault ? '内置默认' : (p.enabled ? '已启用' : '已停用')"
              :tone="p.builtinDefault ? 'neutral' : (p.enabled ? 'success' : 'warning')"
            />
          </TableCell>
          <TableCell class="text-right">
            <div class="inline-flex items-center gap-1">
              <Button
                type="button"
                variant="ghost"
                size="sm"
                class="h-7 px-2 text-xs"
                :data-testid="`finops-edit-pricing-${p.modelPattern}`"
                @click="openPricingModal(p)"
              >
                {{ p.builtinDefault ? '自定义覆盖' : '编辑' }}
              </Button>
              <Button
                v-if="!p.builtinDefault && p.id"
                type="button"
                variant="ghost"
                size="sm"
                class="h-7 px-2 text-xs text-destructive hover:bg-destructive/10 hover:text-destructive"
                :data-testid="`finops-delete-pricing-${p.id}`"
                @click="promptDeletePricing(p)"
              >
                删除
              </Button>
            </div>
          </TableCell>
        </TableRow>
      </WsDataTable>
    </section>

    <!-- Upsert Pricing Dialog -->
    <Dialog v-model:open="pricingDialogOpen">
      <DialogContent data-testid="finops-pricing-dialog" class="max-w-[92vw] sm:max-w-md">
        <DialogHeader>
          <DialogTitle>{{ pricingForm.id ? '编辑模型单价' : '新增 / 覆盖模型单价' }}</DialogTitle>
          <DialogDescription>单价单位为人民币元 / 百万 Token，配置保存后即时生效。</DialogDescription>
        </DialogHeader>

        <form class="space-y-3" @submit.prevent="submitPricing">
          <label class="block space-y-1 text-xs">
            <span class="font-medium">模型匹配模式 <span class="text-destructive">*</span></span>
            <Input
              v-model="pricingForm.modelPattern"
              placeholder="如 qwen-plus / gemini-2.5-flash 或 default"
              data-testid="finops-pricing-pattern-input"
            />
          </label>
          <div class="grid grid-cols-2 gap-3">
            <label class="block space-y-1 text-xs">
              <span class="font-medium">展示名称</span>
              <Input v-model="pricingForm.displayName" data-testid="finops-pricing-name-input" />
            </label>
            <label class="block space-y-1 text-xs">
              <span class="font-medium">所属分级</span>
              <select
                v-model="pricingForm.tierLevel"
                data-testid="finops-pricing-tier-select"
                class="h-9 w-full rounded-md border border-input bg-background px-2.5 text-xs"
              >
                <option value="LIGHT">LIGHT</option>
                <option value="STANDARD">STANDARD</option>
                <option value="FLAGSHIP">FLAGSHIP</option>
                <option value="EMBEDDING">EMBEDDING</option>
                <option value="CUSTOM">CUSTOM</option>
              </select>
            </label>
          </div>
          <div class="grid grid-cols-3 gap-2">
            <label class="block space-y-1 text-xs">
              <span class="font-medium">输入单价</span>
              <Input v-model.number="pricingForm.inputPricePer1m" type="number" step="0.0001" min="0" data-testid="finops-pricing-input-price" />
            </label>
            <label class="block space-y-1 text-xs">
              <span class="font-medium">输出单价</span>
              <Input v-model.number="pricingForm.outputPricePer1m" type="number" step="0.0001" min="0" data-testid="finops-pricing-output-price" />
            </label>
            <label class="block space-y-1 text-xs">
              <span class="font-medium">缓存输入</span>
              <Input v-model.number="pricingForm.cachedInputPricePer1m" type="number" step="0.0001" min="0" data-testid="finops-pricing-cached-price" />
            </label>
          </div>
          <label class="flex items-center gap-2 text-xs cursor-pointer">
            <input v-model="pricingForm.enabled" type="checkbox" class="size-3.5 rounded border-input" />
            <span>启用此单价规则</span>
          </label>
          <DialogFooter>
            <Button type="button" variant="outline" @click="pricingDialogOpen = false">取消</Button>
            <Button type="submit" :disabled="savingPricing" data-testid="finops-pricing-submit-btn">
              {{ savingPricing ? '保存中...' : '保存单价' }}
            </Button>
          </DialogFooter>
        </form>
      </DialogContent>
    </Dialog>

    <WsConfirmDialog
      :open="deleteDialogOpen"
      title="确认删除自定义单价"
      :description="`删除后模型「${pendingDeletePricing?.modelPattern || ''}」将回退至前缀或内置默认单价，是否继续？`"
      confirm-text="确认删除"
      cancel-text="取消"
      variant="destructive"
      :loading="deletingPricing"
      @update:open="(v) => { if (!deletingPricing) deleteDialogOpen = v }"
      @confirm="confirmDeletePricing"
    />
  </div>
</template>

<script setup>
import { computed, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { Loader2, Plus, RefreshCw } from 'lucide-vue-next'
import {
  deleteModelPricing,
  getFinopsOverview,
  updateFinopsConfig,
  upsertModelPricing,
} from '@/api/finops'
import { isHandledApiError } from '@/api/request'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from '@/components/ui/dialog'
import { Input } from '@/components/ui/input'
import { TableCell, TableHead, TableRow } from '@/components/ui/table'
import {
  WsConfirmDialog,
  WsDataTable,
  WsErrorBanner,
  WsFilterBar,
  WsStatCard,
  WsStatusBadge,
} from '@/components/workspace'

const DAY_OPTIONS = [7, 30, 90]

const days = ref(30)
const loading = ref(false)
const loadError = ref('')
const overview = ref(null)

const savingConfig = ref(false)
const configForm = reactive({
  tieringEnabled: true,
  geminiOnlyGuard: true,
  lightModelName: 'qwen-turbo',
  standardModelName: 'qwen-plus',
  flagshipModelName: 'qwen-max',
  dailyBudgetYuan: 50,
  monthlyBudgetYuan: 1000,
  softWarnRatio: 0.8,
  hardCircuitEnabled: true,
})

const pricingDialogOpen = ref(false)
const savingPricing = ref(false)
const pricingForm = reactive({
  id: null,
  modelPattern: '',
  displayName: '',
  tierLevel: 'STANDARD',
  inputPricePer1m: 0,
  outputPricePer1m: 0,
  cachedInputPricePer1m: 0,
  enabled: true,
  remark: '',
})

const deleteDialogOpen = ref(false)
const deletingPricing = ref(false)
const pendingDeletePricing = ref(null)

const roleBreakdown = computed(() => overview.value?.roleBreakdown || [])
const featureBreakdown = computed(() => overview.value?.featureBreakdown || [])
const pricingList = computed(() => overview.value?.pricingList || [])
const dailySeries = computed(() => overview.value?.dailySeries || [])

const maxRoleCost = computed(() => Math.max(0.0001, ...roleBreakdown.value.map((i) => Number(i.costYuan || 0))))
const maxFeatureCost = computed(() => Math.max(0.0001, ...featureBreakdown.value.map((i) => Number(i.costYuan || 0))))

const maxDailyCost = computed(() => Math.max(0.01, ...dailySeries.value.map((d) => Number(d.costYuan || 0))))
const maxDailyTokens = computed(() => Math.max(1, ...dailySeries.value.map((d) => Number(d.totalTokens || 0))))

const dailyChartBars = computed(() => {
  const list = dailySeries.value
  if (!list.length) return []
  const plotLeft = 40
  const plotWidth = 580
  const plotBottom = 160
  const plotHeight = 135
  const step = plotWidth / list.length
  const w = Math.max(4, Math.min(24, step * 0.65))
  return list.map((item, idx) => {
    const cost = Number(item.costYuan || 0)
    const tokens = Number(item.totalTokens || 0)
    const h = cost > 0 ? Math.max(3, (cost / maxDailyCost.value) * plotHeight) : 0
    const cx = plotLeft + idx * step + step / 2
    const x = cx - w / 2
    const y = plotBottom - h
    const tokenY = plotBottom - (tokens / maxDailyTokens.value) * plotHeight
    return {
      ...item,
      x,
      y,
      w,
      h,
      cx,
      tokenY,
      shortDate: String(item.date || '').slice(5),
    }
  })
})

const tokenLinePoints = computed(() =>
  dailyChartBars.value.map((pt) => `${pt.cx.toFixed(1)},${pt.tokenY.toFixed(1)}`).join(' '),
)

const axisDateLabels = computed(() => {
  const bars = dailyChartBars.value
  if (!bars.length) return []
  if (bars.length <= 7) return bars
  const stride = Math.ceil(bars.length / 6)
  return bars.filter((_, idx) => idx % stride === 0 || idx === bars.length - 1)
})

function syncConfigForm(cfg) {
  if (!cfg) return
  configForm.tieringEnabled = Boolean(cfg.tieringEnabled)
  configForm.geminiOnlyGuard = Boolean(cfg.geminiOnlyGuard)
  configForm.lightModelName = cfg.lightModelName || 'qwen-turbo'
  configForm.standardModelName = cfg.standardModelName || 'qwen-plus'
  configForm.flagshipModelName = cfg.flagshipModelName || 'qwen-max'
  configForm.dailyBudgetYuan = Number(cfg.dailyBudgetYuan ?? 50)
  configForm.monthlyBudgetYuan = Number(cfg.monthlyBudgetYuan ?? 1000)
  configForm.softWarnRatio = Number(cfg.softWarnRatio ?? 0.8)
  configForm.hardCircuitEnabled = Boolean(cfg.hardCircuitEnabled)
}

async function loadOverview() {
  loading.value = true
  loadError.value = ''
  try {
    const data = await getFinopsOverview(days.value)
    overview.value = data
    syncConfigForm(data?.config)
  } catch (err) {
    loadError.value = err?.message || '加载 FinOps 成本看板失败'
  } finally {
    loading.value = false
  }
}

function changeDays(nextDays) {
  if (days.value === nextDays) return
  days.value = nextDays
  void loadOverview()
}

async function saveConfig() {
  if (savingConfig.value) return
  savingConfig.value = true
  try {
    await updateFinopsConfig({
      tieringEnabled: configForm.tieringEnabled,
      geminiOnlyGuard: configForm.geminiOnlyGuard,
      lightModelName: configForm.lightModelName,
      standardModelName: configForm.standardModelName,
      flagshipModelName: configForm.flagshipModelName,
      dailyBudgetYuan: configForm.dailyBudgetYuan,
      monthlyBudgetYuan: configForm.monthlyBudgetYuan,
      softWarnRatio: configForm.softWarnRatio,
      hardCircuitEnabled: configForm.hardCircuitEnabled,
    })
    ElMessage.success('FinOps 路由与预算策略已保存')
    await loadOverview()
  } catch (err) {
    if (!isHandledApiError(err)) {
      ElMessage.error(err?.message || '保存 FinOps 策略失败')
    }
  } finally {
    savingConfig.value = false
  }
}

function openPricingModal(item = null) {
  if (item) {
    pricingForm.id = item.builtinDefault ? null : item.id
    pricingForm.modelPattern = item.modelPattern || ''
    pricingForm.displayName = item.displayName || ''
    pricingForm.tierLevel = item.tierLevel || 'STANDARD'
    pricingForm.inputPricePer1m = Number(item.inputPricePer1m || 0)
    pricingForm.outputPricePer1m = Number(item.outputPricePer1m || 0)
    pricingForm.cachedInputPricePer1m = Number(item.cachedInputPricePer1m || 0)
    pricingForm.enabled = item.enabled !== false
    pricingForm.remark = item.remark || ''
  } else {
    pricingForm.id = null
    pricingForm.modelPattern = ''
    pricingForm.displayName = ''
    pricingForm.tierLevel = 'STANDARD'
    pricingForm.inputPricePer1m = 0
    pricingForm.outputPricePer1m = 0
    pricingForm.cachedInputPricePer1m = 0
    pricingForm.enabled = true
    pricingForm.remark = ''
  }
  pricingDialogOpen.value = true
}

async function submitPricing() {
  if (!pricingForm.modelPattern.trim() || savingPricing.value) return
  savingPricing.value = true
  try {
    await upsertModelPricing({
      id: pricingForm.id,
      modelPattern: pricingForm.modelPattern.trim(),
      displayName: pricingForm.displayName.trim() || pricingForm.modelPattern.trim(),
      tierLevel: pricingForm.tierLevel,
      inputPricePer1m: pricingForm.inputPricePer1m,
      outputPricePer1m: pricingForm.outputPricePer1m,
      cachedInputPricePer1m: pricingForm.cachedInputPricePer1m,
      enabled: pricingForm.enabled,
      remark: pricingForm.remark,
    })
    ElMessage.success('模型单价已保存')
    pricingDialogOpen.value = false
    await loadOverview()
  } catch (err) {
    if (!isHandledApiError(err)) {
      ElMessage.error(err?.message || '保存模型单价失败')
    }
  } finally {
    savingPricing.value = false
  }
}

function promptDeletePricing(item) {
  pendingDeletePricing.value = item
  deleteDialogOpen.value = true
}

async function confirmDeletePricing() {
  const row = pendingDeletePricing.value
  if (!row?.id || deletingPricing.value) return
  deletingPricing.value = true
  try {
    await deleteModelPricing(row.id)
    ElMessage.success('自定义单价已删除')
    deleteDialogOpen.value = false
    pendingDeletePricing.value = null
    await loadOverview()
  } catch (err) {
    if (!isHandledApiError(err)) {
      ElMessage.error(err?.message || '删除模型单价失败')
    }
  } finally {
    deletingPricing.value = false
  }
}

function formatMoney(v) {
  const num = Number(v || 0)
  return num >= 10 ? num.toFixed(2) : num.toFixed(4)
}

function formatCompactTokens(tokens) {
  const n = Number(tokens || 0)
  if (n >= 1_000_000) return `${(n / 1_000_000).toFixed(2)}M`
  if (n >= 1_000) return `${(n / 1_000).toFixed(1)}K`
  return `${n}`
}

function barWidth(value, max) {
  const pct = Math.min(100, Math.max(4, (Number(value || 0) / max) * 100))
  return `${pct.toFixed(1)}%`
}

function budgetStatusLabel(status) {
  return {
    NORMAL: '预算健康',
    SOFT_WARN: '接近软预警线',
    HARD_BLOCKED: '已触发预算熔断',
  }[status] || '预算健康'
}

function budgetStatusTone(status) {
  return {
    NORMAL: 'success',
    SOFT_WARN: 'warning',
    HARD_BLOCKED: 'danger',
  }[status] || 'success'
}

onMounted(() => {
  void loadOverview()
})

defineExpose({ loadOverview })
</script>

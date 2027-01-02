<script setup>
import { computed, onBeforeUnmount, onMounted, reactive, ref } from 'vue'
import { ElMessage } from 'element-plus'
import { FlaskConical, Loader2, Play, RefreshCw, ShieldCheck, Sparkles } from 'lucide-vue-next'
import {
  fetchEvalArenaMeta,
  fetchEvalArenaRunCases,
  fetchEvalArenaRunDetail,
  fetchEvalArenaRuns,
  startEvalArenaRun,
} from '@/api/evalArena'
import { seedDemoPackages } from '@/api/sandbox'
import { Badge } from '@/components/ui/badge'
import { Button } from '@/components/ui/button'
import { Card, CardContent, CardDescription, CardHeader, CardTitle } from '@/components/ui/card'
import { Input } from '@/components/ui/input'
import WsEmptyState from '@/components/workspace/WsEmptyState.vue'
import WsErrorBanner from '@/components/workspace/WsErrorBanner.vue'
import WsPagination from '@/components/workspace/WsPagination.vue'
import EvalArenaQuadrantChart from './EvalArenaQuadrantChart.vue'

const ROLE_OPTIONS = [
  { value: 'ALL', label: '全量四角色' },
  { value: 'STUDENT', label: '学员 (STUDENT)' },
  { value: 'COACH', label: '教练 (COACH)' },
  { value: 'SCHOOL', label: '驾校 (SCHOOL)' },
  { value: 'ADMIN', label: '管理员 (ADMIN)' },
]

const MODEL_OPTIONS = [
  { value: 'gemini-2.5-flash-lite', label: 'gemini-2.5-flash-lite (轻量)' },
  { value: 'gemini-2.5-flash', label: 'gemini-2.5-flash (标准均衡)' },
  { value: 'gemini-2.5-pro', label: 'gemini-2.5-pro (旗舰深度)' },
]

const loadingMeta = ref(false)
const metaError = ref('')
const meta = ref(null)

const submitting = ref(false)
const seedingDemo = ref(false)
const loadingRuns = ref(false)
const runsPage = ref(1)
const runsSize = 6
const runsTotal = ref(0)
const runHistory = ref([])

const activeRun = ref(null)
const loadingCases = ref(false)
const caseArmFilter = ref('ALL')
const caseOnlyFailed = ref(true)
const casesPage = ref(1)
const casesSize = 10
const casesTotal = ref(0)
const caseRows = ref([])

const enableCandidate = ref(true)
const form = reactive({
  title: '',
  datasetVersion: 'v1',
  filterRole: 'ALL',
  sampleSize: 104,
  executionMode: 'DETERMINISTIC_SIM',
  baseline: {
    label: 'L2 极速基准',
    orchestration: 'l2',
    modelName: 'gemini-2.5-flash',
    tieringEnabled: true,
  },
  candidate: {
    label: 'Supervisor 对比',
    orchestration: 'supervisor',
    modelName: 'gemini-2.5-flash',
    tieringEnabled: false,
  },
})

let pollTimer = null

const maxSampleForRole = computed(() => {
  if (!meta.value) return 104
  if (form.filterRole === 'ALL') {
    return Number(meta.value.totalCases) || 104
  }
  const roleCount = meta.value.roleCounts?.[form.filterRole]
  return Number(roleCount) > 0 ? Number(roleCount) : 26
})

const isActiveRunning = computed(() => {
  const st = String(activeRun.value?.status || '').toUpperCase()
  return st === 'PENDING' || st === 'RUNNING'
})

const summaryArms = computed(() => {
  const list = []
  if (activeRun.value?.baselineSummary) {
    list.push({ code: 'BASELINE', title: '基准组', data: activeRun.value.baselineSummary })
  }
  if (activeRun.value?.candidateSummary) {
    list.push({ code: 'CANDIDATE', title: '对比组', data: activeRun.value.candidateSummary })
  }
  return list
})

async function loadInitial() {
  loadingMeta.value = true
  metaError.value = ''
  try {
    const [metaRes, runsRes] = await Promise.all([
      fetchEvalArenaMeta({ silentError: true }),
      fetchEvalArenaRuns({ page: 1, size: runsSize }, { silentError: true }),
    ])
    meta.value = metaRes || null
    if (meta.value?.presets?.length) {
      applyPreset(meta.value.presets[0], false)
    }
    applyRunsPage(runsRes)
    if (runHistory.value.length > 0 && !activeRun.value) {
      await selectRun(runHistory.value[0].id)
    }
  } catch (err) {
    metaError.value = err?.displayMessage || err?.message || '黄金评测竞技场初始化失败'
  } finally {
    loadingMeta.value = false
  }
}

async function refreshRuns(targetPage = runsPage.value) {
  loadingRuns.value = true
  try {
    const res = await fetchEvalArenaRuns({ page: targetPage, size: runsSize })
    runsPage.value = targetPage
    applyRunsPage(res)
  } finally {
    loadingRuns.value = false
  }
}

function applyRunsPage(res) {
  runHistory.value = Array.isArray(res?.records) ? res.records : []
  runsTotal.value = Number(res?.total || 0)
}

function selectRoleFilter(role) {
  form.filterRole = role
  const maxAllowed = role === 'ALL'
    ? (Number(meta.value?.totalCases) || 104)
    : (Number(meta.value?.roleCounts?.[role]) || 26)
  if (form.sampleSize > maxAllowed || form.sampleSize === 104 || form.sampleSize === 26) {
    form.sampleSize = maxAllowed
  }
}

function setSamplePreset(val) {
  if (val === 'FULL') {
    form.sampleSize = maxSampleForRole.value
  } else {
    form.sampleSize = Math.min(maxSampleForRole.value, Number(val))
  }
}

function applyPreset(preset, notify = true) {
  if (!preset) return
  if (preset.baseline) {
    form.baseline = { ...preset.baseline }
  }
  if (preset.candidate) {
    enableCandidate.value = true
    form.candidate = { ...preset.candidate }
  }
  if (preset.recommendedMode === 'LIVE_GEMINI' && meta.value?.liveGeminiAvailable) {
    form.executionMode = 'LIVE_GEMINI'
  } else if (preset.recommendedMode === 'DETERMINISTIC_SIM') {
    form.executionMode = 'DETERMINISTIC_SIM'
  }
  if (notify) {
    ElMessage.success(`已应用预设方案：${preset.name}`)
  }
}

async function handleStartRun() {
  if (form.executionMode === 'LIVE_GEMINI' && !meta.value?.liveGeminiAvailable) {
    ElMessage.warning(meta.value?.liveGeminiUnavailableReason || '未检测到可用的 Gemini 凭据，请使用确定性模拟模式')
    return
  }
  const safeSample = Math.max(1, Math.min(maxSampleForRole.value, Number(form.sampleSize) || maxSampleForRole.value))
  form.sampleSize = safeSample

  submitting.value = true
  try {
    const payload = {
      title: form.title.trim() || undefined,
      datasetVersion: 'v1',
      filterRole: form.filterRole,
      sampleSize: safeSample,
      executionMode: form.executionMode,
      baseline: { ...form.baseline },
      candidate: enableCandidate.value ? { ...form.candidate } : null,
    }
    const created = await startEvalArenaRun(payload)
    activeRun.value = created
    ElMessage.success('已启动黄金评测任务')
    await refreshRuns(1)
    if (created?.status === 'PENDING' || created?.status === 'RUNNING') {
      startPolling(created.id)
    } else if (created?.id) {
      await loadCases(created.id, 1)
    }
  } finally {
    submitting.value = false
  }
}

async function selectRun(runId) {
  if (!runId) return
  stopPolling()
  const detail = await fetchEvalArenaRunDetail(runId)
  activeRun.value = detail
  if (detail?.status === 'PENDING' || detail?.status === 'RUNNING') {
    startPolling(detail.id)
  } else if (detail?.id) {
    await loadCases(detail.id, 1)
  }
}

function startPolling(runId) {
  stopPolling()
  pollTimer = setInterval(async () => {
    try {
      const detail = await fetchEvalArenaRunDetail(runId, { silentError: true })
      activeRun.value = detail
      if (detail?.status !== 'PENDING' && detail?.status !== 'RUNNING') {
        stopPolling()
        await Promise.all([refreshRuns(runsPage.value), loadCases(runId, 1)])
      }
    } catch {
      stopPolling()
    }
  }, 1000)
}

function stopPolling() {
  if (pollTimer) {
    clearInterval(pollTimer)
    pollTimer = null
  }
}

async function loadCases(runId = activeRun.value?.id, page = 1) {
  if (!runId) return
  loadingCases.value = true
  try {
    const params = { page, size: casesSize }
    if (caseArmFilter.value !== 'ALL') {
      params.arm = caseArmFilter.value
    }
    if (caseOnlyFailed.value) {
      params.passed = false
    }
    const res = await fetchEvalArenaRunCases(runId, params)
    casesPage.value = page
    caseRows.value = Array.isArray(res?.records) ? res.records : []
    casesTotal.value = Number(res?.total || 0)
  } finally {
    loadingCases.value = false
  }
}

function toggleCaseOnlyFailed(val) {
  caseOnlyFailed.value = val
  void loadCases(activeRun.value?.id, 1)
}

function selectCaseArmFilter(arm) {
  caseArmFilter.value = arm
  void loadCases(activeRun.value?.id, 1)
}

function statusLabel(status) {
  switch (String(status || '').toUpperCase()) {
    case 'PENDING': return '排队中'
    case 'RUNNING': return '评测执行中'
    case 'SUCCEEDED': return '已完成'
    case 'FAILED': return '已失败'
    default: return status || '未知'
  }
}

function statusBadgeClass(status) {
  switch (String(status || '').toUpperCase()) {
    case 'SUCCEEDED': return 'border-emerald-200 bg-emerald-50 text-emerald-700 dark:border-emerald-800 dark:bg-emerald-950/40 dark:text-emerald-300'
    case 'FAILED': return 'border-rose-200 bg-rose-50 text-rose-700 dark:border-rose-800 dark:bg-rose-950/40 dark:text-rose-300'
    case 'RUNNING':
    case 'PENDING': return 'border-blue-200 bg-blue-50 text-blue-700 dark:border-blue-800 dark:bg-blue-950/40 dark:text-blue-300'
    default: return ''
  }
}

function formatPct(val) {
  const num = Number(val)
  if (!Number.isFinite(num)) return '—'
  return `${(num * 100).toFixed(1)}%`
}

function formatMs(val) {
  if (val === null || val === undefined || val === '') return '—'
  const num = Number(val)
  return Number.isFinite(num) ? `${Math.round(num)} ms` : '—'
}

function formatYuan(val) {
  if (val === null || val === undefined || val === '') return '—'
  const num = Number(val)
  return Number.isFinite(num) ? `¥${num.toFixed(6)}` : '—'
}

async function handleSeedDemoPackages() {
  seedingDemo.value = true
  try {
    const res = await seedDemoPackages(true, { silentError: true })
    ElMessage.success(res?.message || '已完成演示套餐与评测基线初始化')
    await refreshRuns(1)
    if (runHistory.value.length > 0 && !activeRun.value) {
      await selectRun(runHistory.value[0].id)
    }
  } catch (err) {
    ElMessage.warning(err?.displayMessage || err?.message || '仅 dev/demo 沙箱且开启演示模式时可执行初始化')
  } finally {
    seedingDemo.value = false
  }
}

onMounted(() => {
  void loadInitial()
})

onBeforeUnmount(() => {
  stopPolling()
})
</script>

<template>
  <div data-testid="eval-arena-tab" class="space-y-5">
    <WsErrorBanner
      v-if="metaError"
      test-id="eval-arena-error"
      :message="metaError"
      :loading="loadingMeta"
      @retry="loadInitial"
    />

    <!-- Meta Strip -->
    <Card>
      <CardHeader class="pb-3">
        <div class="flex flex-wrap items-start justify-between gap-3">
          <div>
            <CardTitle class="flex items-center gap-2 text-base">
              <FlaskConical class="size-4 text-primary" aria-hidden="true" />
              <span>管理员黄金评测竞技场（v1 · 104 条纯合成数据只读回放）</span>
            </CardTitle>
            <CardDescription class="mt-1">
              对比不同图编排模式（L2 vs Supervisor）、分级路由开关与 Gemini 模型族在事实一致率、零降级率、经验 P95 延迟与单次成本上的四象限表现。
            </CardDescription>
          </div>
          <div class="flex flex-wrap items-center gap-2">
            <Button
              type="button"
              size="sm"
              variant="outline"
              class="h-7 text-xs"
              data-testid="admin-seed-demo-packages-btn"
              :disabled="seedingDemo"
              @click="handleSeedDemoPackages"
            >
              <Loader2 v-if="seedingDemo" class="mr-1 size-3.5 animate-spin" aria-hidden="true" />
              <Sparkles v-else class="mr-1 size-3.5 text-primary" aria-hidden="true" />
              <span>{{ seedingDemo ? '初始化中...' : '一键初始化演示套餐' }}</span>
            </Button>
            <Badge
              data-testid="gemini-availability-badge"
              variant="outline"
              :class="meta?.liveGeminiAvailable
                ? 'border-emerald-200 bg-emerald-50 text-emerald-700 dark:border-emerald-800 dark:bg-emerald-950/40 dark:text-emerald-300'
                : 'border-amber-200 bg-amber-50 text-amber-800 dark:border-amber-800 dark:bg-amber-950/40 dark:text-amber-300'"
            >
              <ShieldCheck class="mr-1 size-3.5" aria-hidden="true" />
              <span v-if="meta?.liveGeminiAvailable">
                真实 Gemini 可用（{{ meta.activeGeminiModel }}）
              </span>
              <span v-else>
                未配置外部 Gemini Key · 内置确定性模拟可跑通
              </span>
            </Badge>
          </div>
        </div>
      </CardHeader>

      <CardContent class="space-y-4">
        <!-- Role Distribution Chips -->
        <div v-if="meta?.roleCounts" class="flex flex-wrap items-center gap-2 text-xs">
          <span class="text-muted-foreground">黄金集分布：</span>
          <Badge variant="secondary" data-testid="meta-total-cases">
            总计 {{ meta.totalCases }} 条
          </Badge>
          <Badge
            v-for="(count, role) in meta.roleCounts"
            :key="role"
            variant="outline"
            class="tabular-nums"
          >
            {{ role }}: {{ count }}
          </Badge>
        </div>

        <!-- Presets -->
        <div v-if="meta?.presets?.length" class="space-y-1.5">
          <div class="text-xs font-medium text-muted-foreground">快捷对比方案：</div>
          <div class="flex flex-wrap gap-2">
            <Button
              v-for="preset in meta.presets"
              :key="preset.key"
              type="button"
              size="sm"
              variant="outline"
              class="h-8 text-xs"
              :data-testid="`eval-preset-${preset.key}`"
              @click="applyPreset(preset)"
            >
              {{ preset.name }}
            </Button>
          </div>
        </div>

        <!-- Scope & Execution Mode Form -->
        <div class="grid grid-cols-1 gap-4 rounded-xl border border-border bg-muted/25 p-4 lg:grid-cols-12">
          <div class="lg:col-span-4 space-y-1.5">
            <label for="eval-title-input" class="text-xs font-medium text-foreground">评测任务标题（可选）</label>
            <Input
              id="eval-title-input"
              v-model="form.title"
              data-testid="eval-title-input"
              placeholder="留空则自动生成对比摘要标题"
              class="h-8 text-xs"
            />
          </div>

          <div class="lg:col-span-4 space-y-1.5">
            <span class="text-xs font-medium text-foreground block">筛选角色范围</span>
            <div class="flex flex-wrap gap-1.5">
              <Button
                v-for="item in ROLE_OPTIONS"
                :key="item.value"
                type="button"
                size="sm"
                class="h-7 px-2.5 text-xs"
                :variant="form.filterRole === item.value ? 'default' : 'outline'"
                :data-testid="`eval-role-${item.value}`"
                @click="selectRoleFilter(item.value)"
              >
                {{ item.value === 'ALL' ? '全量' : item.value }}
              </Button>
            </div>
          </div>

          <div class="lg:col-span-4 space-y-1.5">
            <label for="eval-sample-input" class="text-xs font-medium text-foreground block">
              抽样条数（上限 {{ maxSampleForRole }} 条）
            </label>
            <div class="flex flex-wrap items-center gap-1.5">
              <Button
                v-for="chip in ['FULL', 20, 10, 4]"
                :key="String(chip)"
                type="button"
                size="sm"
                variant="outline"
                class="h-7 px-2 text-xs tabular-nums"
                :data-testid="`eval-sample-chip-${chip}`"
                @click="setSamplePreset(chip)"
              >
                {{ chip === 'FULL' ? `全量(${maxSampleForRole})` : `${chip}条` }}
              </Button>
              <Input
                id="eval-sample-input"
                v-model.number="form.sampleSize"
                data-testid="eval-sample-input"
                type="number"
                :min="1"
                :max="maxSampleForRole"
                class="h-7 w-20 text-xs tabular-nums"
              />
            </div>
          </div>

          <!-- Execution Mode -->
          <div class="lg:col-span-12 flex flex-wrap items-center justify-between gap-3 border-t border-border/70 pt-3">
            <div class="flex flex-wrap items-center gap-2 text-xs">
              <span class="font-medium text-foreground">执行引擎：</span>
              <Button
                type="button"
                size="sm"
                class="h-7 px-3 text-xs"
                :variant="form.executionMode === 'DETERMINISTIC_SIM' ? 'default' : 'outline'"
                data-testid="eval-mode-sim"
                @click="form.executionMode = 'DETERMINISTIC_SIM'"
              >
                内置确定性模拟（零 Key 可跑）
              </Button>
              <Button
                type="button"
                size="sm"
                class="h-7 px-3 text-xs"
                :variant="form.executionMode === 'LIVE_GEMINI' ? 'default' : 'outline'"
                :disabled="!meta?.liveGeminiAvailable"
                data-testid="eval-mode-live"
                @click="form.executionMode = 'LIVE_GEMINI'"
              >
                真实 Gemini 模型对比
              </Button>
              <span v-if="!meta?.liveGeminiAvailable" class="text-[11px] text-muted-foreground">
                {{ meta?.liveGeminiUnavailableReason || '配置 GEMINI_API_KEY 或后台 Gemini 模型后可开启真实模型对比' }}
              </span>
            </div>

            <label class="flex items-center gap-2 text-xs font-medium cursor-pointer">
              <input
                v-model="enableCandidate"
                type="checkbox"
                data-testid="eval-enable-candidate"
              />
              <span>开启双组对比（A/B 对比组）</span>
            </label>
          </div>
        </div>

        <!-- Arms Config Grid -->
        <div class="grid grid-cols-1 gap-4 md:grid-cols-2">
          <!-- Baseline Arm -->
          <div class="rounded-xl border border-blue-200/80 bg-blue-50/20 p-3.5 space-y-3 dark:border-blue-900/50 dark:bg-blue-950/10">
            <div class="flex items-center justify-between">
              <span class="text-xs font-semibold text-blue-700 dark:text-blue-300">基准组（Baseline）</span>
              <Badge variant="outline" class="text-[10.5px]">ARM A</Badge>
            </div>
            <div class="grid grid-cols-1 gap-2.5 sm:grid-cols-2 text-xs">
              <div class="space-y-1">
                <label class="text-muted-foreground">组别名称</label>
                <Input v-model="form.baseline.label" data-testid="baseline-label-input" class="h-8 text-xs" />
              </div>
              <div class="space-y-1">
                <label class="text-muted-foreground">图编排模式</label>
                <select
                  v-model="form.baseline.orchestration"
                  data-testid="baseline-orch-select"
                  class="h-8 w-full rounded-md border border-input bg-background px-2 text-xs"
                >
                  <option value="l2">L2 确定性极速编排</option>
                  <option value="supervisor">Supervisor 多智能体</option>
                </select>
              </div>
              <div class="space-y-1">
                <label class="text-muted-foreground">目标模型</label>
                <select
                  v-model="form.baseline.modelName"
                  data-testid="baseline-model-select"
                  class="h-8 w-full rounded-md border border-input bg-background px-2 text-xs"
                >
                  <option v-for="m in MODEL_OPTIONS" :key="m.value" :value="m.value">{{ m.label }}</option>
                </select>
              </div>
              <div class="flex items-end pb-1">
                <label class="flex items-center gap-2 cursor-pointer">
                  <input v-model="form.baseline.tieringEnabled" type="checkbox" data-testid="baseline-tiering-check" />
                  <span>开启智能分级路由</span>
                </label>
              </div>
            </div>
          </div>

          <!-- Candidate Arm -->
          <div
            v-if="enableCandidate"
            class="rounded-xl border border-emerald-200/80 bg-emerald-50/20 p-3.5 space-y-3 dark:border-emerald-900/50 dark:bg-emerald-950/10"
          >
            <div class="flex items-center justify-between">
              <span class="text-xs font-semibold text-emerald-700 dark:text-emerald-300">对比组（Candidate）</span>
              <Badge variant="outline" class="text-[10.5px]">ARM B</Badge>
            </div>
            <div class="grid grid-cols-1 gap-2.5 sm:grid-cols-2 text-xs">
              <div class="space-y-1">
                <label class="text-muted-foreground">组别名称</label>
                <Input v-model="form.candidate.label" data-testid="candidate-label-input" class="h-8 text-xs" />
              </div>
              <div class="space-y-1">
                <label class="text-muted-foreground">图编排模式</label>
                <select
                  v-model="form.candidate.orchestration"
                  data-testid="candidate-orch-select"
                  class="h-8 w-full rounded-md border border-input bg-background px-2 text-xs"
                >
                  <option value="l2">L2 确定性极速编排</option>
                  <option value="supervisor">Supervisor 多智能体</option>
                </select>
              </div>
              <div class="space-y-1">
                <label class="text-muted-foreground">目标模型</label>
                <select
                  v-model="form.candidate.modelName"
                  data-testid="candidate-model-select"
                  class="h-8 w-full rounded-md border border-input bg-background px-2 text-xs"
                >
                  <option v-for="m in MODEL_OPTIONS" :key="m.value" :value="m.value">{{ m.label }}</option>
                </select>
              </div>
              <div class="flex items-end pb-1">
                <label class="flex items-center gap-2 cursor-pointer">
                  <input v-model="form.candidate.tieringEnabled" type="checkbox" data-testid="candidate-tiering-check" />
                  <span>开启智能分级路由</span>
                </label>
              </div>
            </div>
          </div>
        </div>

        <!-- Trigger Row -->
        <div class="flex flex-wrap items-center justify-between gap-3">
          <div class="text-xs text-muted-foreground tabular-nums">
            本次待评测总条数：
            <strong class="text-foreground">{{ form.sampleSize * (enableCandidate ? 2 : 1) }}</strong> 条
            （{{ form.filterRole }} · {{ form.sampleSize }} 条/组）
          </div>
          <Button
            type="button"
            data-testid="eval-arena-start-btn"
            :disabled="submitting || loadingMeta"
            @click="handleStartRun"
          >
            <Loader2 v-if="submitting" class="size-4 animate-spin" aria-hidden="true" />
            <Play v-else class="size-4" aria-hidden="true" />
            <span>{{ submitting ? '提交中...' : '一键触发评测回放' }}</span>
          </Button>
        </div>
      </CardContent>
    </Card>

    <!-- Active Run Progress & Results -->
    <template v-if="activeRun">
      <Card data-testid="active-eval-run-card">
        <CardHeader class="pb-3">
          <div class="flex flex-wrap items-center justify-between gap-2">
            <div>
              <CardTitle class="text-base">{{ activeRun.title }}</CardTitle>
              <CardDescription class="mt-0.5 text-xs tabular-nums">
                运行 #{{ activeRun.id }} · 角色 {{ activeRun.filterRole }} · 每组 {{ activeRun.sampleSize }} 条 ·
                耗时 {{ formatMs(activeRun.durationMs) }}
              </CardDescription>
            </div>
            <div class="flex items-center gap-2">
              <Badge variant="outline" data-testid="active-run-status" :class="statusBadgeClass(activeRun.status)">
                {{ statusLabel(activeRun.status) }}
              </Badge>
              <Button
                type="button"
                size="sm"
                variant="outline"
                class="h-7 px-2.5 text-xs"
                @click="selectRun(activeRun.id)"
              >
                <RefreshCw class="size-3.5" :class="{ 'animate-spin': isActiveRunning }" aria-hidden="true" />
                <span>刷新进度</span>
              </Button>
            </div>
          </div>
        </CardHeader>

        <CardContent class="space-y-4">
          <!-- Progress Bar -->
          <div v-if="isActiveRunning || activeRun.totalCases > 0" class="space-y-1.5" data-testid="eval-progress-block">
            <div class="flex items-center justify-between text-xs text-muted-foreground tabular-nums">
              <span>回放进度：{{ activeRun.completedCases ?? 0 }} / {{ activeRun.totalCases ?? 0 }}</span>
              <span class="font-semibold text-foreground">{{ activeRun.progressPercent ?? 0 }}%</span>
            </div>
            <div class="h-2 w-full overflow-hidden rounded-full bg-muted">
              <div
                class="h-full rounded-full bg-primary transition-all duration-300"
                :style="{ width: `${activeRun.progressPercent ?? 0}%` }"
              />
            </div>
          </div>

          <div
            v-if="activeRun.status === 'FAILED' && activeRun.errorMessage"
            data-testid="active-run-error"
            class="rounded-lg border border-rose-200 bg-rose-50 px-3 py-2 text-xs text-rose-700 dark:border-rose-800 dark:bg-rose-950/30 dark:text-rose-300"
          >
            任务失败原因：{{ activeRun.errorMessage }}
          </div>

          <!-- 4-Quadrant Pure SVG/CSS Visualization -->
          <EvalArenaQuadrantChart
            v-if="activeRun.baselineSummary"
            :baseline="activeRun.baselineSummary"
            :candidate="activeRun.candidateSummary"
            :execution-mode="activeRun.executionMode"
          />

          <!-- Detailed Arm Summary Cards -->
          <div v-if="summaryArms.length" class="grid grid-cols-1 gap-4 md:grid-cols-2">
            <div
              v-for="arm in summaryArms"
              :key="arm.code"
              :data-testid="`arm-summary-${arm.code.toLowerCase()}`"
              class="rounded-xl border border-border bg-muted/20 p-3.5 space-y-2.5 text-xs"
            >
              <div class="flex flex-wrap items-center justify-between gap-2">
                <span class="font-semibold text-foreground">{{ arm.title }}：{{ arm.data.label }}</span>
                <div class="flex items-center gap-1.5">
                  <Badge variant="outline">{{ arm.data.usageSource }}</Badge>
                  <Badge v-if="arm.data.p95SmallSample" variant="outline" class="text-amber-700 dark:text-amber-300">
                    小样本参考(&lt;20)
                  </Badge>
                </div>
              </div>

              <div class="grid grid-cols-2 gap-2 sm:grid-cols-4">
                <div>
                  <span class="text-muted-foreground block">通过数</span>
                  <strong class="tabular-nums">{{ arm.data.passedCases }} / {{ arm.data.totalCases }}</strong>
                </div>
                <div>
                  <span class="text-muted-foreground block">事实一致率</span>
                  <strong class="tabular-nums">{{ formatPct(arm.data.factConsistencyRate) }}</strong>
                </div>
                <div>
                  <span class="text-muted-foreground block">零降级率</span>
                  <strong class="tabular-nums">{{ formatPct(arm.data.zeroDegradationRate) }}</strong>
                </div>
                <div>
                  <span class="text-muted-foreground block">越权通过数</span>
                  <strong class="tabular-nums">{{ arm.data.unauthorizedPassCount }}</strong>
                </div>
                <div>
                  <span class="text-muted-foreground block">P50 / P95</span>
                  <strong class="tabular-nums">{{ formatMs(arm.data.p50Ms) }} / {{ formatMs(arm.data.p95Ms) }}</strong>
                </div>
                <div>
                  <span class="text-muted-foreground block">均次 Token</span>
                  <strong class="tabular-nums">{{ Math.round(arm.data.avgTotalTokens || 0) }}</strong>
                </div>
                <div>
                  <span class="text-muted-foreground block">单次估算成本</span>
                  <strong class="tabular-nums">{{ formatYuan(arm.data.avgCostPerCaseYuan) }}</strong>
                </div>
                <div>
                  <span class="text-muted-foreground block">组总成本</span>
                  <strong class="tabular-nums">{{ formatYuan(arm.data.totalCostYuan) }}</strong>
                </div>
              </div>
              <p class="text-[11px] text-muted-foreground">
                真实模型执行状态：{{ arm.data.realModelStatus }}
              </p>
            </div>
          </div>

          <!-- Case-Level Failure Drilldown -->
          <div v-if="activeRun.status === 'SUCCEEDED'" class="space-y-3 border-t border-border pt-4">
            <div class="flex flex-wrap items-center justify-between gap-2">
              <h4 class="text-sm font-semibold text-foreground">用例明细与失败下钻</h4>
              <div class="flex flex-wrap items-center gap-2 text-xs">
                <Button
                  v-for="arm in ['ALL', 'BASELINE', ...(activeRun.candidate ? ['CANDIDATE'] : [])]"
                  :key="arm"
                  type="button"
                  size="sm"
                  class="h-7 px-2.5 text-xs"
                  :variant="caseArmFilter === arm ? 'default' : 'outline'"
                  :data-testid="`case-arm-filter-${arm}`"
                  @click="selectCaseArmFilter(arm)"
                >
                  {{ arm === 'ALL' ? '全部组' : arm }}
                </Button>
                <Button
                  type="button"
                  size="sm"
                  class="h-7 px-2.5 text-xs"
                  :variant="caseOnlyFailed ? 'default' : 'outline'"
                  data-testid="case-failed-toggle"
                  @click="toggleCaseOnlyFailed(!caseOnlyFailed)"
                >
                  {{ caseOnlyFailed ? '仅看失败用例' : '查看全部用例' }}
                </Button>
              </div>
            </div>

            <div v-if="loadingCases" class="py-6 text-center text-xs text-muted-foreground">
              正在加载用例明细...
            </div>
            <WsEmptyState
              v-else-if="caseRows.length === 0"
              :title="caseOnlyFailed ? '无失败用例' : '暂无用例明细'"
              :description="caseOnlyFailed ? '当前筛选条件下所有用例均已通过全部事实、章节与安全门禁。' : '尚未记录单条用例评测明细。'"
            />
            <div v-else class="overflow-x-auto rounded-lg border border-border">
              <table class="w-full text-left text-xs" data-testid="eval-case-table">
                <thead class="bg-muted/50 text-muted-foreground">
                  <tr>
                    <th class="px-3 py-2 font-medium">用例 ID</th>
                    <th class="px-3 py-2 font-medium">组别</th>
                    <th class="px-3 py-2 font-medium">角色 / 类别</th>
                    <th class="px-3 py-2 font-medium">状态</th>
                    <th class="px-3 py-2 font-medium">耗时</th>
                    <th class="px-3 py-2 font-medium">Token (入/出)</th>
                    <th class="px-3 py-2 font-medium">失败/异常原因</th>
                  </tr>
                </thead>
                <tbody class="divide-y divide-border">
                  <tr v-for="item in caseRows" :key="`${item.armCode}-${item.caseId}-${item.id}`">
                    <td class="px-3 py-2 font-mono text-[11px] font-medium">{{ item.caseId }}</td>
                    <td class="px-3 py-2">{{ item.armCode }}</td>
                    <td class="px-3 py-2">{{ item.roleCode }} · {{ item.category }}</td>
                    <td class="px-3 py-2">
                      <Badge
                        variant="outline"
                        :class="item.passed ? 'text-emerald-700 dark:text-emerald-300' : 'text-rose-700 dark:text-rose-300'"
                      >
                        {{ item.passed ? '通过' : '未通过' }} ({{ item.status }})
                      </Badge>
                    </td>
                    <td class="px-3 py-2 tabular-nums">{{ formatMs(item.durationMs) }}</td>
                    <td class="px-3 py-2 tabular-nums">{{ item.inputTokens }} / {{ item.outputTokens }}</td>
                    <td class="px-3 py-2 text-rose-600 dark:text-rose-400">
                      {{ item.failureReasons?.length ? item.failureReasons.join('；') : '—' }}
                    </td>
                  </tr>
                </tbody>
              </table>
            </div>

            <WsPagination
              v-if="casesTotal > casesSize"
              :current="casesPage"
              :size="casesSize"
              :total="casesTotal"
              @change="(p) => loadCases(activeRun.id, p)"
            />
          </div>
        </CardContent>
      </Card>
    </template>

    <!-- Persisted History Table -->
    <Card>
      <CardHeader class="pb-3">
        <div class="flex items-center justify-between gap-2">
          <div>
            <CardTitle class="text-base">历史评测运行记录</CardTitle>
            <CardDescription class="text-xs">持久化留痕记录，点击任意历史任务可切换查看四象限图表与用例明细。</CardDescription>
          </div>
          <Button type="button" size="sm" variant="outline" :disabled="loadingRuns" @click="refreshRuns(runsPage)">
            <RefreshCw class="size-3.5" :class="{ 'animate-spin': loadingRuns }" aria-hidden="true" />
            <span>刷新记录</span>
          </Button>
        </div>
      </CardHeader>
      <CardContent class="space-y-3">
        <WsEmptyState
          v-if="!loadingRuns && runHistory.length === 0"
          title="暂无历史评测记录"
          description="点击上方「一键触发评测回放」即可创建并持久化首条黄金集评测记录。"
        />
        <div v-else class="overflow-x-auto rounded-lg border border-border">
          <table class="w-full text-left text-xs" data-testid="eval-history-table">
            <thead class="bg-muted/50 text-muted-foreground">
              <tr>
                <th class="px-3 py-2 font-medium">ID</th>
                <th class="px-3 py-2 font-medium">任务标题</th>
                <th class="px-3 py-2 font-medium">模式 / 范围</th>
                <th class="px-3 py-2 font-medium">进度</th>
                <th class="px-3 py-2 font-medium">状态</th>
                <th class="px-3 py-2 font-medium">操作</th>
              </tr>
            </thead>
            <tbody class="divide-y divide-border">
              <tr
                v-for="row in runHistory"
                :key="row.id"
                :class="activeRun?.id === row.id ? 'bg-primary/5' : ''"
              >
                <td class="px-3 py-2 font-mono tabular-nums">#{{ row.id }}</td>
                <td class="px-3 py-2 font-medium">{{ row.title }}</td>
                <td class="px-3 py-2">{{ row.executionMode }} · {{ row.filterRole }} ({{ row.sampleSize }})</td>
                <td class="px-3 py-2 tabular-nums">{{ row.completedCases }} / {{ row.totalCases }} ({{ row.progressPercent }}%)</td>
                <td class="px-3 py-2">
                  <Badge variant="outline" :class="statusBadgeClass(row.status)">{{ statusLabel(row.status) }}</Badge>
                </td>
                <td class="px-3 py-2">
                  <Button
                    type="button"
                    size="sm"
                    variant="ghost"
                    class="h-7 px-2 text-xs"
                    :data-testid="`eval-history-view-${row.id}`"
                    @click="selectRun(row.id)"
                  >
                    查看详情
                  </Button>
                </td>
              </tr>
            </tbody>
          </table>
        </div>

        <WsPagination
          v-if="runsTotal > runsSize"
          :current="runsPage"
          :size="runsSize"
          :total="runsTotal"
          @change="(p) => refreshRuns(p)"
        />
      </CardContent>
    </Card>
  </div>
</template>

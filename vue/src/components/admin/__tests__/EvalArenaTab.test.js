import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import EvalArenaTab from '../EvalArenaTab.vue'

const evalArenaApi = vi.hoisted(() => ({
  fetchEvalArenaMeta: vi.fn(),
  startEvalArenaRun: vi.fn(),
  fetchEvalArenaRuns: vi.fn(),
  fetchEvalArenaRunDetail: vi.fn(),
  fetchEvalArenaRunCases: vi.fn(),
}))

const sandboxApi = vi.hoisted(() => ({
  seedDemoPackages: vi.fn(),
}))

const message = vi.hoisted(() => ({
  success: vi.fn(),
  warning: vi.fn(),
  error: vi.fn(),
}))

vi.mock('@/api/evalArena', () => evalArenaApi)
vi.mock('@/api/sandbox', () => sandboxApi)
vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: message,
}))

enableAutoUnmount(afterEach)

function makeMeta(liveGeminiAvailable = false) {
  return {
    datasetVersion: 'v1',
    totalCases: 104,
    roleCounts: { STUDENT: 26, COACH: 26, SCHOOL: 26, ADMIN: 26 },
    categoryCounts: { normal: 32, empty: 12, boundary: 20, alert: 12, degraded: 12, unauthorized: 16 },
    liveGeminiAvailable,
    activeGeminiModel: liveGeminiAvailable ? 'gemini-2.5-flash' : null,
    liveGeminiUnavailableReason: liveGeminiAvailable ? null : '未检测到可用的 Gemini 模型配置或 GEMINI_API_KEY',
    presets: [
      {
        key: 'l2_vs_supervisor',
        name: 'L2 极速编排 vs Supervisor 多智能体',
        description: '对比 L2 与 Supervisor',
        baseline: { label: 'L2 极速基准', orchestration: 'l2', modelName: 'gemini-2.5-flash', tieringEnabled: true },
        candidate: { label: 'Supervisor 对比', orchestration: 'supervisor', modelName: 'gemini-2.5-flash', tieringEnabled: false },
        recommendedMode: 'DETERMINISTIC_SIM',
      },
      {
        key: 'tiering_vs_fixed_pro',
        name: '智能分级路由 vs 全链路旗舰固定',
        description: '对比分级路由收益',
        baseline: { label: '分级路由策略', orchestration: 'l2', modelName: 'gemini-2.5-flash', tieringEnabled: true },
        candidate: { label: '固定旗舰模型', orchestration: 'l2', modelName: 'gemini-2.5-pro', tieringEnabled: false },
        recommendedMode: 'DETERMINISTIC_SIM',
      },
    ],
  }
}

function makeCompletedRun(overrides = {}) {
  return {
    id: 201,
    title: '[确定性模拟] L2 极速基准 vs Supervisor 对比 (ALL 104条)',
    datasetVersion: 'v1',
    filterRole: 'ALL',
    sampleSize: 104,
    executionMode: 'DETERMINISTIC_SIM',
    baseline: { label: 'L2 极速基准', orchestration: 'l2', modelName: 'gemini-2.5-flash', tieringEnabled: true },
    candidate: { label: 'Supervisor 对比', orchestration: 'supervisor', modelName: 'gemini-2.5-flash', tieringEnabled: false },
    status: 'SUCCEEDED',
    totalCases: 208,
    completedCases: 208,
    progressPercent: 100,
    durationMs: 420,
    baselineSummary: {
      armCode: 'BASELINE',
      label: 'L2 极速基准',
      orchestration: 'l2',
      modelName: 'gemini-2.5-flash',
      tieringEnabled: true,
      totalCases: 104,
      evaluatedCases: 84,
      passedCases: 104,
      failedCases: 0,
      passRate: 1.0,
      factConsistencyRate: 1.0,
      zeroDegradationRate: 0.9286,
      degradationRate: 0.0714,
      sectionCompletenessRate: 1.0,
      emptyStateAccuracy: 1.0,
      unauthorizedPassCount: 0,
      p50Ms: 450,
      p95Ms: 820,
      p95SmallSample: false,
      avgDurationMs: 480.0,
      avgTotalTokens: 1120.0,
      avgCostPerCaseYuan: 0.00245,
      totalCostYuan: 0.2548,
      usageSource: 'ESTIMATE',
      realModelStatus: '未执行（内置确定性模拟模式）',
    },
    candidateSummary: {
      armCode: 'CANDIDATE',
      label: 'Supervisor 对比',
      orchestration: 'supervisor',
      modelName: 'gemini-2.5-flash',
      tieringEnabled: false,
      totalCases: 104,
      evaluatedCases: 84,
      passedCases: 104,
      failedCases: 0,
      passRate: 1.0,
      factConsistencyRate: 1.0,
      zeroDegradationRate: 0.8571,
      degradationRate: 0.1429,
      sectionCompletenessRate: 1.0,
      emptyStateAccuracy: 1.0,
      unauthorizedPassCount: 0,
      p50Ms: 1120,
      p95Ms: 1480,
      p95SmallSample: false,
      avgDurationMs: 1140.0,
      avgTotalTokens: 2450.0,
      avgCostPerCaseYuan: 0.00592,
      totalCostYuan: 0.61568,
      usageSource: 'ESTIMATE',
      realModelStatus: '未执行（内置确定性模拟模式）',
    },
    ...overrides,
  }
}

describe('EvalArenaTab (R2 Admin Eval Arena)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    vi.useFakeTimers()
    evalArenaApi.fetchEvalArenaMeta.mockResolvedValue(makeMeta(false))
    evalArenaApi.fetchEvalArenaRuns.mockResolvedValue({ records: [], total: 0 })
    evalArenaApi.fetchEvalArenaRunCases.mockResolvedValue({ records: [], total: 0 })
  })

  afterEach(() => {
    vi.useRealTimers()
  })

  it('loads 104-case meta on mount, disables LIVE_GEMINI when unavailable, and triggers simulated run with polling & quadrant SVG', async () => {
    const pendingRun = {
      id: 301,
      title: '测试全量回放',
      datasetVersion: 'v1',
      filterRole: 'ALL',
      sampleSize: 104,
      executionMode: 'DETERMINISTIC_SIM',
      status: 'RUNNING',
      totalCases: 208,
      completedCases: 40,
      progressPercent: 19,
      baseline: { label: 'L2 极速基准', orchestration: 'l2', modelName: 'gemini-2.5-flash', tieringEnabled: true },
      candidate: { label: 'Supervisor 对比', orchestration: 'supervisor', modelName: 'gemini-2.5-flash', tieringEnabled: false },
    }
    const completedRun = makeCompletedRun({ id: 301, title: '测试全量回放' })

    evalArenaApi.startEvalArenaRun.mockResolvedValue(pendingRun)
    evalArenaApi.fetchEvalArenaRunDetail.mockResolvedValue(completedRun)
    evalArenaApi.fetchEvalArenaRuns
      .mockResolvedValueOnce({ records: [], total: 0 })
      .mockResolvedValue({ records: [completedRun], total: 1 })

    const wrapper = mount(EvalArenaTab)
    await flushPromises()

    expect(wrapper.get('[data-testid="meta-total-cases"]').text()).toContain('104')
    expect(wrapper.get('[data-testid="gemini-availability-badge"]').text()).toContain('内置确定性模拟可跑通')
    expect(wrapper.get('[data-testid="eval-mode-live"]').attributes('disabled')).toBeDefined()

    await wrapper.get('[data-testid="eval-arena-start-btn"]').trigger('click')
    await flushPromises()

    expect(evalArenaApi.startEvalArenaRun).toHaveBeenCalledWith(expect.objectContaining({
      datasetVersion: 'v1',
      filterRole: 'ALL',
      sampleSize: 104,
      executionMode: 'DETERMINISTIC_SIM',
    }))
    expect(wrapper.get('[data-testid="active-run-status"]').text()).toContain('评测执行中')

    // Advance polling timer -> transitions to SUCCEEDED and renders 4-quadrant SVG
    await vi.advanceTimersByTimeAsync(1100)
    await flushPromises()

    expect(evalArenaApi.fetchEvalArenaRunDetail).toHaveBeenCalledWith(301, { silentError: true })
    expect(wrapper.get('[data-testid="active-run-status"]').text()).toContain('已完成')
    expect(wrapper.find('[data-testid="eval-arena-quadrant-chart"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="quadrant-svg"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="quadrant-point-baseline"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="quadrant-point-candidate"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="p95-small-sample-badge"]').exists()).toBe(false)
  })

  it('caps sample size by selected role, displays small-sample P95 badge, and drills down failed cases', async () => {
    const smallRun = makeCompletedRun({
      id: 405,
      filterRole: 'STUDENT',
      sampleSize: 10,
      totalCases: 20,
      completedCases: 20,
      baselineSummary: {
        ...makeCompletedRun().baselineSummary,
        totalCases: 10,
        passedCases: 9,
        failedCases: 1,
        p50Ms: 420,
        p95Ms: null,
        p95SmallSample: true,
      },
      candidateSummary: null,
      candidate: null,
    })

    evalArenaApi.fetchEvalArenaRuns.mockResolvedValue({ records: [smallRun], total: 1 })
    evalArenaApi.fetchEvalArenaRunDetail.mockResolvedValue(smallRun)
    evalArenaApi.fetchEvalArenaRunCases.mockResolvedValue({
      records: [
        {
          id: 901,
          evalRunId: 405,
          armCode: 'BASELINE',
          caseId: 'student-normal-003',
          roleCode: 'STUDENT',
          category: 'normal',
          status: 'SUCCEEDED',
          passed: false,
          degraded: false,
          durationMs: 410,
          inputTokens: 800,
          outputTokens: 320,
          failureReasons: ['缺少必需章节: ## 下一步行动'],
        },
      ],
      total: 1,
    })

    const wrapper = mount(EvalArenaTab)
    await flushPromises()

    // Select STUDENT role -> caps sampleSize at 26
    await wrapper.get('[data-testid="eval-role-STUDENT"]').trigger('click')
    expect(wrapper.get('[data-testid="eval-sample-input"]').element.value).toBe('26')

    // Small sample P95 badge and null-safe display
    expect(wrapper.find('[data-testid="p95-small-sample-badge"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="arm-summary-baseline"]').text()).toContain('420 ms / —')
    // Null p95Ms falls back to horizontal midpoint (58 + 550 * 0.5 = 333) rather than x=58 (0 ms)
    const cx = Number(wrapper.get('[data-testid="quadrant-point-baseline"]').attributes('cx'))
    expect(cx).toBeGreaterThan(200)
    expect(wrapper.get('[data-testid="eval-case-table"]').text()).toContain('student-normal-003')
    expect(wrapper.get('[data-testid="eval-case-table"]').text()).toContain('缺少必需章节: ## 下一步行动')

    // Toggle to view all cases
    await wrapper.get('[data-testid="case-failed-toggle"]').trigger('click')
    await flushPromises()
    expect(evalArenaApi.fetchEvalArenaRunCases).toHaveBeenLastCalledWith(405, { page: 1, size: 10 })
  })

  it('cleans up active polling interval on unmount', async () => {
    const clearSpy = vi.spyOn(globalThis, 'clearInterval')
    evalArenaApi.fetchEvalArenaRuns.mockResolvedValue({
      records: [{ id: 501, title: '运行中', status: 'RUNNING', totalCases: 10, completedCases: 2, progressPercent: 20 }],
      total: 1,
    })
    evalArenaApi.fetchEvalArenaRunDetail.mockResolvedValue({
      id: 501, title: '运行中', status: 'RUNNING', totalCases: 10, completedCases: 3, progressPercent: 30,
    })

    const wrapper = mount(EvalArenaTab)
    await flushPromises()

    wrapper.unmount()
    expect(clearSpy).toHaveBeenCalled()
    clearSpy.mockRestore()
  })

  it('triggers controlled sandbox demo seed only on click and refreshes run history', async () => {
    sandboxApi.seedDemoPackages.mockResolvedValue({
      schoolsScanned: 8,
      schoolsSeeded: 6,
      packagesCreated: 12,
      message: '已初始化 6 所驾校演示套餐',
    })

    const wrapper = mount(EvalArenaTab)
    await flushPromises()
    expect(sandboxApi.seedDemoPackages).not.toHaveBeenCalled()

    await wrapper.get('[data-testid="admin-seed-demo-packages-btn"]').trigger('click')
    await flushPromises()

    expect(sandboxApi.seedDemoPackages).toHaveBeenCalledWith(true, { silentError: true })
    expect(message.success).toHaveBeenCalledWith('已初始化 6 所驾校演示套餐')
  })
})

import { createPinia, setActivePinia } from 'pinia'
import { DOMWrapper, enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import EvalArenaQuadrantChart from '@/components/admin/EvalArenaQuadrantChart.vue'
import AiFinopsTab from '@/components/admin/AiFinopsTab.vue'
import SandboxRoleBar from '@/components/common/SandboxRoleBar.vue'

const mocks = vi.hoisted(() => ({
  router: { push: vi.fn().mockResolvedValue(undefined) },
  finopsApi: {
    getFinopsOverview: vi.fn(),
    updateFinopsConfig: vi.fn(),
    upsertModelPricing: vi.fn(),
    deleteModelPricing: vi.fn(),
  },
  sandboxApi: {
    switchSandboxRole: vi.fn(),
    resetSandboxData: vi.fn(),
  },
  userStore: null,
  chatStore: {
    resetAll: vi.fn(),
    disconnect: vi.fn(),
  },
  resetGlobalAgentRunTracker: vi.fn(),
  resetAlertCenterState: vi.fn(),
  message: {
    success: vi.fn(),
    error: vi.fn(),
    warning: vi.fn(),
    info: vi.fn(),
  },
}))

vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal()),
  useRouter: () => mocks.router,
}))

vi.mock('@/api/finops', () => mocks.finopsApi)
vi.mock('@/api/sandbox', () => mocks.sandboxApi)

vi.mock('@/stores/user', () => ({
  useUserStore: () => mocks.userStore,
}))

vi.mock('@/stores/chat', () => ({
  useChatStore: () => mocks.chatStore,
}))

vi.mock('@/features/agent/useGlobalAgentRunTracker', () => ({
  resetGlobalAgentRunTracker: mocks.resetGlobalAgentRunTracker,
}))

vi.mock('@/features/alerts/useAlertCenter', () => ({
  resetAlertCenterState: mocks.resetAlertCenterState,
}))

vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: mocks.message,
}))

enableAutoUnmount(afterEach)

describe('Pkg 5 Frontend Challenger Probes', () => {
  let pinia

  beforeEach(() => {
    vi.clearAllMocks()
    vi.unstubAllEnvs()
    vi.unstubAllGlobals()
    document.body.innerHTML = ''
    pinia = createPinia()
    setActivePinia(pinia)
    mocks.userStore = reactive({
      token: 'stale-jwt',
      refreshToken: 'stale-rt',
      user: { id: 1, roleCode: 'STUDENT', nickname: '旧学员' },
      setAuth: vi.fn((t, u, rt) => {
        mocks.userStore.token = t
        mocks.userStore.user = u
        mocks.userStore.refreshToken = rt
      }),
      clearAuth: vi.fn(() => {
        mocks.userStore.token = ''
        mocks.userStore.user = null
        mocks.userStore.refreshToken = ''
      }),
    })
  })

  afterEach(() => {
    vi.unstubAllEnvs()
    vi.unstubAllGlobals()
  })

  describe('EvalArenaQuadrantChart.vue edge & null/zero/identical-arm probes', () => {
    it('renders safe placeholder when baseline is null', () => {
      const wrapper = mount(EvalArenaQuadrantChart, {
        props: { baseline: null, candidate: null },
      })
      expect(wrapper.find('[data-testid="quadrant-svg"]').exists()).toBe(false)
      expect(wrapper.text()).toContain('暂无可视化评测数据')
    })

    it('handles zero and null arm fields without NaN SVG coordinates or Infinity deltas', () => {
      const wrapper = mount(EvalArenaQuadrantChart, {
        props: {
          baseline: {
            label: '零值基准',
            orchestration: 'l2',
            modelName: 'gemini-2.5-flash',
            factConsistencyRate: 0,
            zeroDegradationRate: 0,
            p95Ms: 0,
            avgCostPerCaseYuan: 0,
            p95SmallSample: true,
          },
          candidate: {
            label: '空值对比',
            orchestration: 'supervisor',
            modelName: 'gemini-2.5-pro',
            factConsistencyRate: null,
            zeroDegradationRate: null,
            p95Ms: null,
            avgCostPerCaseYuan: null,
            p95SmallSample: false,
          },
        },
      })

      expect(wrapper.find('[data-testid="p95-small-sample-badge"]').exists()).toBe(true)
      const basePt = wrapper.get('[data-testid="quadrant-point-baseline"]')
      const candPt = wrapper.get('[data-testid="quadrant-point-candidate"]')
      for (const pt of [basePt, candPt]) {
        expect(Number.isFinite(Number(pt.attributes('cx')))).toBe(true)
        expect(Number.isFinite(Number(pt.attributes('cy')))).toBe(true)
        expect(Number.isFinite(Number(pt.attributes('r')))).toBe(true)
      }
      expect(wrapper.html()).not.toContain('NaN')
      expect(wrapper.html()).not.toContain('Infinity')
      expect(wrapper.get('[data-testid="quadrant-metric-p95Ms"]').text()).toContain('—')
    })

    it('handles identical baseline and candidate arms with 持平 delta and non-overlapping label y offsets', () => {
      const arm = {
        label: '相同配置',
        orchestration: 'l2',
        modelName: 'gemini-2.5-flash',
        factConsistencyRate: 0.95,
        zeroDegradationRate: 0.9,
        p95Ms: 500,
        avgCostPerCaseYuan: 0.002,
        p95SmallSample: false,
      }
      const wrapper = mount(EvalArenaQuadrantChart, {
        props: { baseline: { ...arm, label: '臂 A' }, candidate: { ...arm, label: '臂 B' } },
      })

      expect(wrapper.get('[data-testid="quadrant-metric-factConsistencyRate"]').text()).toContain('持平')
      expect(wrapper.get('[data-testid="quadrant-metric-p95Ms"]').text()).toContain('持平')
      const texts = wrapper.get('[data-testid="quadrant-svg"]').findAll('text')
      const armLabels = texts.filter((t) => t.text().includes('臂 A') || t.text().includes('臂 B'))
      expect(armLabels).toHaveLength(2)
      expect(Number(armLabels[0].attributes('y'))).toBeLessThan(Number(armLabels[1].attributes('y')))
    })
  })

  describe('AiFinopsTab.vue zero-cost, hard-blocked warning, pricing edit & error probes', () => {
    it('renders zero-cost empty state, HARD_BLOCKED badge, and custom vs builtin pricing modal behavior', async () => {
      mocks.finopsApi.getFinopsOverview.mockResolvedValue({
        days: 30,
        config: {
          enabled: true,
          tieringEnabled: true,
          geminiOnlyGuard: true,
          lightModelName: 'gemini-2.5-flash-lite',
          standardModelName: 'gemini-2.5-flash',
          flagshipModelName: 'gemini-2.5-pro',
          dailyBudgetYuan: 10,
          monthlyBudgetYuan: 100,
          softWarnRatio: 0.8,
          hardCircuitEnabled: true,
        },
        budgetStatus: 'HARD_BLOCKED',
        dailySpentYuan: 10.5,
        monthlySpentYuan: 10.5,
        totalCalls: 5,
        allowedCalls: 2,
        blockedCalls: 3,
        routedCalls: 2,
        providerCalls: 0,
        providerRatio: 0,
        totalInputTokens: 0,
        totalOutputTokens: 0,
        totalCostYuan: 0,
        dailySeries: [],
        roleBreakdown: [],
        featureBreakdown: [],
        pricingList: [
          {
            id: 7,
            modelPattern: 'gemini-2.5-flash',
            displayName: 'Gemini 2.5 Flash',
            tierLevel: 'STANDARD',
            inputPricePer1m: 2.1,
            outputPricePer1m: 17.5,
            cachedInputPricePer1m: 0.525,
            enabled: true,
            builtinDefault: false,
          },
          {
            id: null,
            modelPattern: 'gemini-2.5-pro',
            displayName: 'Gemini 2.5 Pro',
            tierLevel: 'FLAGSHIP',
            inputPricePer1m: 8.75,
            outputPricePer1m: 70.0,
            cachedInputPricePer1m: 2.1875,
            enabled: true,
            builtinDefault: true,
          },
        ],
      })
      mocks.finopsApi.upsertModelPricing.mockResolvedValue({})

      const wrapper = mount(AiFinopsTab, { attachTo: document.body })
      await flushPromises()

      expect(wrapper.get('[data-testid="finops-budget-status-badge"]').text()).toContain('已触发预算熔断')
      expect(wrapper.get('[data-testid="finops-kpi-calls"]').text()).toContain('预算熔断 3 次')
      expect(wrapper.find('[data-testid="finops-daily-svg"]').exists()).toBe(false)
      expect(wrapper.text()).toContain('暂无周期调用记录')

      // Editing custom row preserves id=7
      await wrapper.get('[data-testid="finops-edit-pricing-gemini-2.5-flash"]').trigger('click')
      await flushPromises()
      const dialog = new DOMWrapper(document.body).get('[data-testid="finops-pricing-dialog"]')
      await dialog.get('[data-testid="finops-pricing-input-price"]').setValue(1.9)
      await dialog.get('[data-testid="finops-pricing-submit-btn"]').trigger('click')
      await flushPromises()
      expect(mocks.finopsApi.upsertModelPricing).toHaveBeenLastCalledWith(expect.objectContaining({
        id: 7,
        modelPattern: 'gemini-2.5-flash',
        inputPricePer1m: 1.9,
      }))

      // Overriding builtin row sends id=null
      await wrapper.get('[data-testid="finops-edit-pricing-gemini-2.5-pro"]').trigger('click')
      await flushPromises()
      const dialog2 = new DOMWrapper(document.body).get('[data-testid="finops-pricing-dialog"]')
      await dialog2.get('[data-testid="finops-pricing-submit-btn"]').trigger('click')
      await flushPromises()
      expect(mocks.finopsApi.upsertModelPricing).toHaveBeenLastCalledWith(expect.objectContaining({
        id: null,
        modelPattern: 'gemini-2.5-pro',
      }))
    })

    it('shows error banner when overview fetch fails and recovers on retry', async () => {
      mocks.finopsApi.getFinopsOverview
        .mockRejectedValueOnce(new Error('FinOps 看板接口超时'))
        .mockResolvedValueOnce({
          days: 30,
          config: {},
          budgetStatus: 'NORMAL',
          dailySeries: [],
          roleBreakdown: [],
          featureBreakdown: [],
          pricingList: [],
        })

      const wrapper = mount(AiFinopsTab, { attachTo: document.body })
      await flushPromises()

      expect(wrapper.get('[data-testid="finops-error-banner"]').text()).toContain('FinOps 看板接口超时')
      await wrapper.get('[data-testid="finops-retry-btn"]').trigger('click')
      await flushPromises()

      expect(wrapper.find('[data-testid="finops-error-banner"]').exists()).toBe(false)
    })
  })

  describe('SandboxRoleBar.vue production isolation, failure recovery & confirmation cancel probes', () => {
    it('emits zero DOM and zero fetch calls when DEV=false and VITE_SANDBOX_ENABLED is unset', async () => {
      vi.stubEnv('DEV', false)
      vi.stubEnv('VITE_SANDBOX_ENABLED', '')
      const fetchMock = vi.fn()
      vi.stubGlobal('fetch', fetchMock)

      const wrapper = mount(SandboxRoleBar, { global: { plugins: [pinia] } })
      await flushPromises()

      expect(fetchMock).not.toHaveBeenCalled()
      expect(wrapper.find('[data-testid="sandbox-role-bar"]').exists()).toBe(false)
      expect(wrapper.html()).toBe('<!--v-if-->')
    })

    it('handles role switch failure without leaving buttons permanently disabled and cancels reset cleanly', async () => {
      vi.stubGlobal('fetch', vi.fn().mockResolvedValue({
        ok: true,
        json: async () => ({ sandbox: { enabled: true } }),
      }))
      mocks.sandboxApi.switchSandboxRole.mockRejectedValueOnce(new Error('沙箱账号切换失败'))

      const wrapper = mount(SandboxRoleBar, { global: { plugins: [pinia] } })
      await flushPromises()

      await wrapper.get('[data-testid="sandbox-role-ADMIN"]').trigger('click')
      await flushPromises()

      expect(mocks.userStore.clearAuth).toHaveBeenCalled()
      expect(mocks.message.error).toHaveBeenCalledWith('沙箱账号切换失败')
      // Button must be re-enabled after failure
      expect(wrapper.get('[data-testid="sandbox-role-ADMIN"]').attributes('disabled')).toBeUndefined()

      // Confirmation toggle -> cancel must NOT invoke resetSandboxData
      await wrapper.get('[data-testid="sandbox-reset-btn"]').trigger('click')
      expect(wrapper.find('[data-testid="sandbox-reset-confirm-group"]').exists()).toBe(true)
      await wrapper.get('[data-testid="sandbox-reset-cancel-btn"]').trigger('click')
      expect(wrapper.find('[data-testid="sandbox-reset-confirm-group"]').exists()).toBe(false)
      expect(mocks.sandboxApi.resetSandboxData).not.toHaveBeenCalled()
    })
  })
})

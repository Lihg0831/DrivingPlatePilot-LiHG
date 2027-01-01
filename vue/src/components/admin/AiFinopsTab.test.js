import { DOMWrapper, enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import AiFinopsTab from './AiFinopsTab.vue'

const api = vi.hoisted(() => ({
  getFinopsOverview: vi.fn(),
  updateFinopsConfig: vi.fn(),
  upsertModelPricing: vi.fn(),
  deleteModelPricing: vi.fn(),
}))

const message = vi.hoisted(() => ({
  success: vi.fn(),
  error: vi.fn(),
  warning: vi.fn(),
  info: vi.fn(),
}))

vi.mock('@/api/finops', () => api)
vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: message,
}))

afterEach(() => {
  document.body.innerHTML = ''
})

enableAutoUnmount(afterEach)

function makeOverview(overrides = {}) {
  return {
    days: 30,
    config: {
      enabled: true,
      tieringEnabled: true,
      geminiOnlyGuard: true,
      lightModelName: 'gemini-2.5-flash-lite',
      standardModelName: 'gemini-2.5-flash',
      flagshipModelName: 'gemini-2.5-pro',
      dailyBudgetYuan: 50,
      monthlyBudgetYuan: 1000,
      softWarnRatio: 0.8,
      hardCircuitEnabled: true,
    },
    budgetStatus: 'NORMAL',
    dailySpentYuan: 4.5,
    monthlySpentYuan: 32.15,
    totalCalls: 42,
    allowedCalls: 40,
    blockedCalls: 2,
    routedCalls: 28,
    providerCalls: 36,
    providerRatio: 90.0,
    totalInputTokens: 120000,
    totalOutputTokens: 35000,
    totalCachedTokens: 10000,
    totalCostYuan: 32.15,
    dailySeries: [
      { date: '2027-01-01', calls: 15, blockedCalls: 0, inputTokens: 40000, outputTokens: 12000, totalTokens: 52000, costYuan: 4.5 },
      { date: '2027-01-02', calls: 25, blockedCalls: 2, inputTokens: 80000, outputTokens: 23000, totalTokens: 103000, costYuan: 7.8 },
    ],
    roleBreakdown: [
      { code: 'STUDENT', label: '学员', calls: 25, blockedCalls: 1, inputTokens: 70000, outputTokens: 20000, totalTokens: 90000, costYuan: 18.2 },
      { code: 'ADMIN', label: '管理员', calls: 15, blockedCalls: 1, inputTokens: 50000, outputTokens: 15000, totalTokens: 65000, costYuan: 13.95 },
    ],
    featureBreakdown: [
      { code: 'HOME_CHAT', label: '首页智能对话', calls: 20, blockedCalls: 0, inputTokens: 60000, outputTokens: 18000, totalTokens: 78000, costYuan: 12.1 },
    ],
    modelBreakdown: [],
    pricingList: [
      {
        id: 1,
        modelPattern: 'gemini-2.5-flash',
        displayName: 'Gemini 2.5 Flash',
        tierLevel: 'STANDARD',
        inputPricePer1m: 2.1,
        outputPricePer1m: 17.5,
        cachedInputPricePer1m: 0.525,
        currency: 'CNY',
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
        currency: 'CNY',
        enabled: true,
        builtinDefault: true,
      },
    ],
    recentRecords: [],
    ...overrides,
  }
}

function mountTab() {
  return mount(AiFinopsTab, { attachTo: document.body })
}

function bodyWrapper() {
  return new DOMWrapper(document.body)
}

describe('AiFinopsTab.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    api.getFinopsOverview.mockResolvedValue(makeOverview())
    api.updateFinopsConfig.mockResolvedValue(makeOverview().config)
    api.upsertModelPricing.mockResolvedValue(makeOverview().pricingList[0])
    api.deleteModelPricing.mockResolvedValue(null)
  })

  it('renders KPI cards, pure SVG chart, role/feature breakdowns, and pricing rows', async () => {
    const wrapper = mountTab()
    await flushPromises()

    expect(api.getFinopsOverview).toHaveBeenCalledWith(30)
    expect(wrapper.get('[data-testid="finops-kpi-daily"]').text()).toContain('¥4.5000')
    expect(wrapper.get('[data-testid="finops-daily-svg"]').findAll('rect').length).toBe(2)
    expect(wrapper.get('[data-testid="finops-role-breakdown"]').text()).toContain('学员 (STUDENT)')
    expect(wrapper.get('[data-testid="finops-feature-breakdown"]').text()).toContain('首页智能对话')
    expect(wrapper.get('[data-testid="finops-pricing-table"]').text()).toContain('gemini-2.5-flash')
  })

  it('supports toggling tiering rollback and saving budget strategy config', async () => {
    const wrapper = mountTab()
    await flushPromises()

    await wrapper.get('[data-testid="finops-tiering-switch"]').trigger('click')
    await wrapper.get('[data-testid="finops-daily-budget-input"]').setValue(120)
    await wrapper.get('[data-testid="finops-save-config-btn"]').trigger('click')
    await flushPromises()

    expect(api.updateFinopsConfig).toHaveBeenCalledWith(expect.objectContaining({
      tieringEnabled: false,
      geminiOnlyGuard: true,
      dailyBudgetYuan: 120,
    }))
    expect(message.success).toHaveBeenCalled()
  })

  it('supports upserting and deleting model pricing rows', async () => {
    const wrapper = mountTab()
    await flushPromises()

    await wrapper.get('[data-testid="finops-add-pricing-btn"]').trigger('click')
    await flushPromises()

    const dialog = bodyWrapper().get('[data-testid="finops-pricing-dialog"]')
    await dialog.get('[data-testid="finops-pricing-pattern-input"]').setValue('gemini-2.5-flash-lite')
    await dialog.get('[data-testid="finops-pricing-input-price"]').setValue(0.75)
    await dialog.get('[data-testid="finops-pricing-output-price"]').setValue(3.0)
    await dialog.get('[data-testid="finops-pricing-submit-btn"]').trigger('click')
    await flushPromises()

    expect(api.upsertModelPricing).toHaveBeenCalledWith(expect.objectContaining({
      modelPattern: 'gemini-2.5-flash-lite',
      inputPricePer1m: 0.75,
      outputPricePer1m: 3,
    }))

    await wrapper.get('[data-testid="finops-delete-pricing-1"]').trigger('click')
    await flushPromises()
    await bodyWrapper().get('[data-testid="ws-confirm-submit"]').trigger('click')
    await flushPromises()
    expect(api.deleteModelPricing).toHaveBeenCalledWith(1)
  })
})

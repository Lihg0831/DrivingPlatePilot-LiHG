import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import MockCashier from './MockCashier.vue'

const billingApi = vi.hoisted(() => ({
  fetchMockCashierInfo: vi.fn(),
  confirmMockCashier: vi.fn(),
}))

const authSessionApi = vi.hoisted(() => ({
  ensureFreshAccessToken: vi.fn(),
}))

const routerMock = vi.hoisted(() => ({
  push: vi.fn(),
}))

const routeMock = reactive({
  query: {
    outTradeNo: 'PAY20261230001',
    amount: '3680.00',
    channel: 'PC_PAGE',
    exp: '1999999999',
    sig: 'valid-hmac-sig',
  },
})

const userStore = reactive({
  token: 'old-jwt-without-schoolId',
  user: { id: 11, roleCode: 'STUDENT', schoolId: null },
  loadProfile: vi.fn(),
})

const messageMock = vi.hoisted(() => ({
  success: vi.fn(),
  error: vi.fn(),
  warning: vi.fn(),
  info: vi.fn(),
}))

vi.mock('@/api/billing', () => billingApi)
vi.mock('@/api/authSession', () => authSessionApi)
vi.mock('@/stores/user', () => ({ useUserStore: () => userStore }))
vi.mock('vue-router', async (importOriginal) => ({
  ...(await importOriginal()),
  useRoute: () => routeMock,
  useRouter: () => routerMock,
}))
vi.mock('element-plus', async (importOriginal) => ({
  ...(await importOriginal()),
  ElMessage: messageMock,
}))

enableAutoUnmount(afterEach)

describe('MockCashier.vue', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    routeMock.query = {
      outTradeNo: 'PAY20261230001',
      amount: '3680.00',
      channel: 'PC_PAGE',
      exp: '1999999999',
      sig: 'valid-hmac-sig',
    }
    userStore.token = 'old-jwt-without-schoolId'
    userStore.user = { id: 11, roleCode: 'STUDENT', schoolId: null }
    userStore.loadProfile.mockResolvedValue({ id: 11, roleCode: 'STUDENT', schoolId: 5 })
    authSessionApi.ensureFreshAccessToken.mockResolvedValue('fresh-jwt-with-schoolId')

    billingApi.fetchMockCashierInfo.mockResolvedValue({
      outTradeNo: 'PAY20261230001',
      orderNo: 'ORD20261230001',
      billNo: 'BIL20261230001',
      packageName: 'C1 尊享 VIP 班',
      schoolName: '星辰驾校',
      phaseNo: 1,
      phaseTitle: '全款学费',
      amount: 3680,
      channel: 'PC_PAGE',
      txStatus: 'WAIT_BUYER_PAY',
      returnUrl: 'http://127.0.0.1:5173/app/billing',
    })
    billingApi.confirmMockCashier.mockResolvedValue({
      outTradeNo: 'PAY20261230001',
      txStatus: 'SUCCESS',
      autoEnrolled: 1,
      returnUrl: 'http://127.0.0.1:5173/app/billing',
    })
  })

  it('loads signed cashier info, confirms SUCCESS, force-refreshes JWT & profile BEFORE navigating to /app/billing', async () => {
    const callOrder = []
    authSessionApi.ensureFreshAccessToken.mockImplementation(async (opts) => {
      callOrder.push(['refresh', opts])
      return 'fresh-jwt'
    })
    userStore.loadProfile.mockImplementation(async () => {
      callOrder.push(['loadProfile'])
      userStore.user = { id: 11, roleCode: 'STUDENT', schoolId: 5 }
    })
    routerMock.push.mockImplementation(async (to) => {
      callOrder.push(['push', to])
    })

    const wrapper = mount(MockCashier)
    await flushPromises()

    expect(billingApi.fetchMockCashierInfo).toHaveBeenCalledWith({
      outTradeNo: 'PAY20261230001',
      amount: '3680.00',
      channel: 'PC_PAGE',
      exp: 1999999999,
      sig: 'valid-hmac-sig',
    })
    expect(wrapper.get('[data-testid="mock-cashier-amount"]').text()).toContain('3680.00')
    expect(wrapper.text()).toContain('C1 尊享 VIP 班')

    await wrapper.get('[data-testid="mock-pay-success-btn"]').trigger('click')
    await flushPromises()

    expect(billingApi.confirmMockCashier).toHaveBeenCalledWith({
      outTradeNo: 'PAY20261230001',
      amount: 3680,
      channel: 'PC_PAGE',
      exp: 1999999999,
      sig: 'valid-hmac-sig',
      result: 'SUCCESS',
    })
    expect(authSessionApi.ensureFreshAccessToken).toHaveBeenCalledWith({ forceRefresh: true })
    expect(userStore.loadProfile).toHaveBeenCalledTimes(1)
    expect(routerMock.push).toHaveBeenCalledWith('/app/billing')
    expect(callOrder).toEqual([
      ['refresh', { forceRefresh: true }],
      ['loadProfile'],
      ['push', '/app/billing'],
    ])
  })

  it('skips JWT refresh when userStore.token is absent and handles PENDING/FAILED', async () => {
    userStore.token = ''
    const wrapper = mount(MockCashier)
    await flushPromises()

    await wrapper.get('[data-testid="mock-pay-pending-btn"]').trigger('click')
    await flushPromises()
    expect(billingApi.confirmMockCashier).toHaveBeenCalledWith(expect.objectContaining({ result: 'PENDING' }))
    expect(wrapper.find('[data-testid="mock-cashier-result-notice"]').exists()).toBe(true)
    expect(authSessionApi.ensureFreshAccessToken).not.toHaveBeenCalled()

    await wrapper.get('[data-testid="mock-pay-failed-btn"]').trigger('click')
    await flushPromises()
    expect(billingApi.confirmMockCashier).toHaveBeenCalledWith(expect.objectContaining({ result: 'FAILED' }))
    expect(routerMock.push).toHaveBeenCalledWith('/app/billing')
  })

  it('shows an error banner when query signature parameters are missing', async () => {
    routeMock.query = { outTradeNo: 'PAY1' }
    const wrapper = mount(MockCashier)
    await flushPromises()

    expect(billingApi.fetchMockCashierInfo).not.toHaveBeenCalled()
    expect(wrapper.get('[data-testid="mock-cashier-error"]').text()).toContain('签名参数缺失')
  })
})

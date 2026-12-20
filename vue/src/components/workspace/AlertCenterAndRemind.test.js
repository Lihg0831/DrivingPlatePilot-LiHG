import { flushPromises, mount } from '@vue/test-utils'
import { nextTick, reactive } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import AlertCenterDrawer from './AlertCenterDrawer.vue'
import RemindDialog from './RemindDialog.vue'
import { resetAlertCenterState } from '@/features/alerts/useAlertCenter'

const api = vi.hoisted(() => ({
  alertsPage: vi.fn(),
  alertsUnreadCount: vi.fn(),
  alertMarkRead: vi.fn(),
  alertMarkAllRead: vi.fn(),
  alertSendRemind: vi.fn(),
  alertGetPreferences: vi.fn(),
  alertUpdatePreferences: vi.fn(),
  streamAlerts: vi.fn(() => new Promise(() => {})),
}))

const router = vi.hoisted(() => ({ push: vi.fn() }))
const store = reactive({
  token: 'test-token',
  user: { id: 20, nickname: '张教练', roleCode: 'COACH' },
})

vi.mock('@/api/alerts', () => api)
vi.mock('@/stores/user', () => ({ useUserStore: () => store }))
vi.mock('vue-router', () => ({ useRouter: () => router }))

const stubs = {
  Sheet: {
    props: ['open'],
    emits: ['update:open'],
    template: '<div v-if="open" data-stub-sheet><slot /></div>',
  },
  SheetContent: { template: '<div data-testid="alert-center-drawer"><slot /></div>' },
  SheetHeader: { template: '<div><slot /></div>' },
  SheetTitle: { template: '<h2><slot /></h2>' },
  SheetDescription: { template: '<p><slot /></p>' },
  Dialog: {
    props: ['open'],
    emits: ['update:open'],
    template: '<div v-if="open" data-stub-dialog><slot /></div>',
  },
  DialogContent: { template: '<div data-testid="remind-dialog"><slot /></div>' },
  DialogHeader: { template: '<div><slot /></div>' },
  DialogTitle: { template: '<h2><slot /></h2>' },
  DialogDescription: { template: '<p><slot /></p>' },
  DialogFooter: { template: '<div><slot /></div>' },
  Switch: {
    props: ['modelValue', 'disabled'],
    emits: ['update:modelValue'],
    template: '<button type="button" role="switch" :aria-checked="String(Boolean(modelValue))" @click="$emit(\'update:modelValue\', !modelValue)" />',
  },
}

afterEach(() => {
  resetAlertCenterState()
})

describe('AlertCenterDrawer & RemindDialog (Scheme A)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    resetAlertCenterState()
    store.token = 'test-token'
    store.user = { id: 20, nickname: '张教练', roleCode: 'COACH' }
    api.alertsUnreadCount.mockResolvedValue({ unreadCount: 1, highUnreadCount: 1 })
    api.alertsPage.mockResolvedValue({
      records: [
        {
          id: 501,
          alertType: 'MONITOR_ALERT',
          ruleCode: 'STUDENT_EXAM_REPEAT_FAIL',
          severity: 'HIGH',
          targetType: 'STUDENT',
          targetId: 101,
          targetName: '林明',
          title: '林明 · 科目二复考提醒',
          content: '科目二累计参考 3 次且未通过 2 次',
          actionPath: '/app/my-students',
          status: 'UNREAD',
          createTime: '2026-12-20 10:00:00',
        },
      ],
      total: 1,
    })
    api.alertGetPreferences.mockResolvedValue({ autoForwardEnabled: 0, cooldownHours: 24 })
    api.alertUpdatePreferences.mockResolvedValue({ autoForwardEnabled: 1, cooldownHours: 24 })
    api.alertMarkAllRead.mockResolvedValue(null)
    api.alertSendRemind.mockResolvedValue({ id: 502 })
  })

  it('loads alerts & Scheme A preferences for COACH and allows toggling auto-forward and opening remind dialog', async () => {
    const wrapper = mount(AlertCenterDrawer, {
      props: { open: false },
      global: { stubs },
    })

    await wrapper.setProps({ open: true })
    await flushPromises()
    await nextTick()

    expect(api.alertsPage).toHaveBeenCalledTimes(1)
    expect(api.alertGetPreferences).toHaveBeenCalledTimes(1)
    expect(wrapper.get('[data-testid="alert-preference-panel"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="alert-item"]').text()).toContain('林明 · 科目二复考提醒')

    await wrapper.get('[data-testid="alert-auto-forward-switch"]').trigger('click')
    await flushPromises()
    expect(api.alertUpdatePreferences).toHaveBeenCalledWith({
      autoForwardEnabled: true,
      cooldownHours: 24,
    })

    await wrapper.get('[data-testid="alert-item-remind-btn"]').trigger('click')
    await nextTick()
    expect(wrapper.get('[data-testid="remind-dialog"]').exists()).toBe(true)
    expect(wrapper.get('[data-testid="remind-input-title"]').element.value).toBe('林明 · 科目二复考提醒')
    wrapper.unmount()
  })

  it('submits manual reminder and surfaces 429 throttle error clearly', async () => {
    api.alertSendRemind.mockRejectedValueOnce(new Error('10 分钟内已向该对象发送过提醒，请稍后再试'))

    const wrapper = mount(RemindDialog, {
      props: {
        open: true,
        sourceAlertId: 501,
        target: {
          targetType: 'STUDENT',
          targetId: 101,
          targetName: '林明',
          ruleCode: 'STUDENT_MOCK_LOW',
          defaultTitle: '科目一模考提醒',
          defaultContent: '请尽快清理错题本再模拟',
        },
      },
      global: { stubs },
    })
    await nextTick()

    await wrapper.get('form').trigger('submit')
    await flushPromises()
    await nextTick()

    expect(api.alertSendRemind).toHaveBeenCalledWith({
      targetType: 'STUDENT',
      targetId: 101,
      ruleCode: 'STUDENT_MOCK_LOW',
      title: '科目一模考提醒',
      content: '请尽快清理错题本再模拟',
      sourceAlertId: 501,
    })
    expect(wrapper.get('[data-testid="remind-error"]').text()).toContain('10 分钟内已向该对象发送过提醒')
    wrapper.unmount()
  })
})

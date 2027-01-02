import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import ExternalReminderCard from './ExternalReminderCard.vue'

const externalNotifyMock = vi.hoisted(() => ({
  fetchExternalReminderPrefs: vi.fn(),
  updateExternalReminderPrefs: vi.fn(),
  fetchExternalReminderLogs: vi.fn(),
  sendTestExternalReminder: vi.fn(),
}))

vi.mock('@/api/externalNotify', () => externalNotifyMock)

enableAutoUnmount(afterEach)

describe('ExternalReminderCard', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    externalNotifyMock.fetchExternalReminderPrefs.mockResolvedValue({
      emailEnabled: true,
      emailAddress: 'student@example.com',
      smsEnabled: false,
      webhookEnabled: true,
      webhookUrl: 'https://hooks.example.com/ydt',
      hasWebhookSecret: true,
      remindExam24h: true,
      remindAppt2h: true,
    })
    externalNotifyMock.fetchExternalReminderLogs.mockResolvedValue({
      records: [
        {
          id: 1,
          channelType: 'DEV_LOG',
          reminderType: 'TEST',
          targetMasked: 's***t@example.com',
          status: 'DEGRADED_DEV_LOG',
          sentAt: '2027-01-01T09:30:00',
        },
        {
          id: 2,
          channelType: 'SMS',
          reminderType: 'ENROLLMENT_SUCCESS',
          targetMasked: '138****5678',
          status: 'DEGRADED_DEV_LOG',
          sentAt: '2027-01-01T09:31:00',
        },
      ],
    })
  })

  it('loads preferences without echoing webhook secret, saves updates, and renders degraded test feedback', async () => {
    externalNotifyMock.updateExternalReminderPrefs.mockResolvedValue({
      emailEnabled: true,
      emailAddress: 'student@example.com',
      webhookEnabled: true,
      webhookUrl: 'https://hooks.example.com/ydt',
      hasWebhookSecret: true,
      remindExam24h: true,
      remindAppt2h: false,
    })
    externalNotifyMock.sendTestExternalReminder.mockResolvedValue({
      message: '外部通道未配置，已安全降级为开发日志记录',
      results: [{ channelType: 'DEV_LOG', status: 'DEGRADED_DEV_LOG' }],
    })

    const wrapper = mount(ExternalReminderCard)
    await flushPromises()

    expect(wrapper.find('[data-testid="ext-webhook-secret-badge"]').exists()).toBe(true)
    expect(wrapper.find('[data-testid="ext-webhook-secret-input"]').element.value).toBe('')
    expect(wrapper.find('[data-testid="ext-reminder-logs-list"]').text()).toContain('开发降级记录')
    expect(wrapper.find('[data-testid="ext-reminder-logs-list"]').text()).toContain('短信')
    expect(wrapper.find('[data-testid="ext-reminder-logs-list"]').text()).toContain('报名成功')

    // Enable SMS & save without typing secret -> should include smsEnabled and omit webhookSecret from payload
    await wrapper.find('[data-testid="ext-sms-enabled"]').setValue(true)
    await wrapper.find('[data-testid="ext-remind-appt-2h"]').setValue(false)
    await wrapper.find('[data-testid="ext-reminder-save-btn"]').trigger('click')
    await flushPromises()

    const savePayload = externalNotifyMock.updateExternalReminderPrefs.mock.calls[0][0]
    expect(savePayload.smsEnabled).toBe(true)
    expect(savePayload.remindAppt2h).toBe(false)
    expect('webhookSecret' in savePayload).toBe(false)

    // Trigger test send
    await wrapper.find('[data-testid="ext-reminder-test-btn"]').trigger('click')
    await flushPromises()
    expect(wrapper.find('[data-testid="ext-reminder-feedback"]').text()).toContain('安全降级')
  })
})

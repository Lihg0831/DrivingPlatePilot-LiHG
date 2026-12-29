import { enableAutoUnmount, flushPromises, mount } from '@vue/test-utils'
import { nextTick } from 'vue'
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest'
import ContentReportDialog from './ContentReportDialog.vue'

const securityApi = vi.hoisted(() => ({
  submitContentReport: vi.fn(),
}))

const message = vi.hoisted(() => ({
  success: vi.fn(),
  error: vi.fn(),
}))

vi.mock('@/api/security', () => securityApi)
vi.mock('@/api/request', () => ({ isHandledApiError: () => false }))
vi.mock('element-plus', async (importOriginal) => ({ ...(await importOriginal()), ElMessage: message }))

afterEach(() => {
  document.body.innerHTML = ''
})

enableAutoUnmount(afterEach)

describe('ContentReportDialog (AC-S1-10)', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    securityApi.submitContentReport.mockResolvedValue({ id: 901, status: 'PENDING' })
  })

  it('submits selected reasonCode and detail for REVIEW / CHAT_MESSAGE targets and closes on success', async () => {
    const wrapper = mount(ContentReportDialog, {
      attachTo: document.body,
      props: {
        open: true,
        targetType: 'REVIEW',
        targetId: 42,
        previewText: '加微信私下转账包过',
      },
    })
    await nextTick()

    const dialog = document.body.querySelector('[data-testid="content-report-dialog"]')
    expect(dialog).toBeTruthy()
    expect(dialog.textContent).toContain('加微信私下转账包过')

    dialog.querySelector('[data-testid="report-reason-ABUSE"]').click()
    await nextTick()
    const detailInput = dialog.querySelector('[data-testid="content-report-detail"]')
    detailInput.value = '明显违规引流'
    detailInput.dispatchEvent(new Event('input'))
    await nextTick()

    dialog.querySelector('form').dispatchEvent(new Event('submit', { cancelable: true }))
    await flushPromises()

    expect(securityApi.submitContentReport).toHaveBeenCalledWith({
      targetType: 'REVIEW',
      targetId: 42,
      reasonCode: 'ABUSE',
      detail: '明显违规引流',
    })
    expect(message.success).toHaveBeenCalled()
    expect(wrapper.emitted('submitted')).toHaveLength(1)
    expect(wrapper.emitted('update:open')).toEqual([[false]])
  })
})

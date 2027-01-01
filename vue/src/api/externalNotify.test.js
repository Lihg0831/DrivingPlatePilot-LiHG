import { describe, expect, it, vi, beforeEach } from 'vitest'

const requestMock = vi.hoisted(() => ({
  get: vi.fn(),
  post: vi.fn(),
  put: vi.fn(),
}))

vi.mock('./request', () => ({
  default: requestMock,
  envelopeError: (code, message, httpStatus) => {
    const e = new Error(message)
    e.code = code
    e.httpStatus = httpStatus
    return e
  },
}))

import {
  downloadAppointmentIcs,
  downloadExamRegistrationIcs,
  fetchExternalReminderLogs,
  fetchExternalReminderPrefs,
  sendTestExternalReminder,
  triggerExternalReminderScan,
  updateExternalReminderPrefs,
} from './externalNotify'

describe('externalNotify API module', () => {
  beforeEach(() => {
    vi.clearAllMocks()
  })

  it('returns valid .ics blob directly on calendar downloads', async () => {
    const icsBlob = new Blob(['BEGIN:VCALENDAR\r\nEND:VCALENDAR'], { type: 'text/calendar' })
    requestMock.get.mockResolvedValueOnce(icsBlob)

    const res = await downloadAppointmentIcs(12)
    expect(requestMock.get).toHaveBeenCalledWith('/appointments/12/ics', { responseType: 'blob' })
    expect(res).toBe(icsBlob)

    requestMock.get.mockResolvedValueOnce(icsBlob)
    const examRes = await downloadExamRegistrationIcs(88)
    expect(requestMock.get).toHaveBeenCalledWith('/exam-registrations/88/ics', { responseType: 'blob' })
    expect(examRes).toBe(icsBlob)
  })

  it('unwraps application/json R.fail error payload inside blob downloads', async () => {
    const errorJsonBlob = new Blob(
      [JSON.stringify({ code: 400, message: '仅已通过校内审核且有考试日期的记录可导出日程' })],
      { type: 'application/json;charset=utf-8' },
    )
    requestMock.get.mockResolvedValueOnce(errorJsonBlob)

    await expect(downloadExamRegistrationIcs(99)).rejects.toMatchObject({
      code: 400,
      message: '仅已通过校内审核且有考试日期的记录可导出日程',
    })
  })

  it('calls external reminder preferences, logs, test, and scan endpoints', async () => {
    requestMock.get.mockResolvedValueOnce({ emailEnabled: true })
    await fetchExternalReminderPrefs()
    expect(requestMock.get).toHaveBeenCalledWith('/external-reminders/preferences')

    requestMock.put.mockResolvedValueOnce({ emailEnabled: false })
    await updateExternalReminderPrefs({ emailEnabled: false })
    expect(requestMock.put).toHaveBeenCalledWith('/external-reminders/preferences', { emailEnabled: false })

    requestMock.get.mockResolvedValueOnce({ records: [] })
    await fetchExternalReminderLogs({ page: 1, size: 10 })
    expect(requestMock.get).toHaveBeenCalledWith('/external-reminders/logs', {
      params: { page: 1, size: 10 },
    })

    requestMock.post.mockResolvedValueOnce({ results: [] })
    await sendTestExternalReminder()
    expect(requestMock.post).toHaveBeenCalledWith('/external-reminders/test', {})

    requestMock.post.mockResolvedValueOnce({ triggered: 1 })
    await triggerExternalReminderScan()
    expect(requestMock.post).toHaveBeenCalledWith('/external-reminders/scan-now', {})
  })
})

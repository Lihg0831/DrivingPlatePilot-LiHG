import request, { envelopeError } from './request'

function getWithOptionalConfig(url, params, config) {
  const opts = config ? { ...config } : {}
  if (params != null) {
    opts.params = { ...(opts.params || {}), ...params }
  }
  return Object.keys(opts).length > 0 ? request.get(url, opts) : request.get(url)
}

function postWithOptionalConfig(url, payload, config) {
  const body = payload ?? {}
  return config ? request.post(url, body, config) : request.post(url, body)
}

function putWithOptionalConfig(url, payload, config) {
  const body = payload ?? {}
  return config ? request.put(url, body, config) : request.put(url, body)
}

async function readBlobText(blob) {
  if (typeof blob?.text === 'function') {
    return blob.text()
  }
  if (typeof FileReader !== 'undefined') {
    return new Promise((resolve, reject) => {
      const reader = new FileReader()
      reader.onload = () => resolve(String(reader.result || ''))
      reader.onerror = () => reject(reader.error || new Error('读取响应内容失败'))
      reader.readAsText(blob)
    })
  }
  return ''
}

export async function unwrapIcsBlob(blob) {
  if (!blob) {
    throw new Error('导出日历文件失败，服务端未返回内容')
  }
  if (blob?.type?.toLowerCase().includes('application/json')) {
    let parsed = null
    try {
      const rawText = await readBlobText(blob)
      parsed = rawText ? JSON.parse(rawText) : null
    } catch {
      parsed = null
    }
    const message = parsed?.message || '导出日历文件失败'
    if (parsed && typeof parsed.code === 'number') {
      throw envelopeError(parsed.code, message, 200)
    }
    throw new Error(message)
  }
  return blob
}

export async function downloadAppointmentIcs(appointmentId, config) {
  const blob = await request.get(`/appointments/${appointmentId}/ics`, {
    ...(config || {}),
    responseType: 'blob',
  })
  return unwrapIcsBlob(blob)
}

export async function downloadExamRegistrationIcs(registrationId, config) {
  const blob = await request.get(`/exam-registrations/${registrationId}/ics`, {
    ...(config || {}),
    responseType: 'blob',
  })
  return unwrapIcsBlob(blob)
}

export const fetchExternalReminderPrefs = (config) =>
  getWithOptionalConfig('/external-reminders/preferences', null, config)

export const updateExternalReminderPrefs = (payload = {}, config) =>
  putWithOptionalConfig('/external-reminders/preferences', payload, config)

export const fetchExternalReminderLogs = (params = {}, config) =>
  getWithOptionalConfig('/external-reminders/logs', params, config)

export const sendTestExternalReminder = (payload = {}, config) =>
  postWithOptionalConfig('/external-reminders/test', payload, config)

export const triggerExternalReminderScan = (config) =>
  postWithOptionalConfig('/external-reminders/scan-now', null, config)

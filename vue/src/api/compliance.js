import request from './request'

export const getCurrentLegalDocuments = (docType) =>
  request.get('/compliance/documents/current', {
    params: docType ? { docType } : undefined,
    skipAuth: true,
  })

export const getSiteInfo = () =>
  request.get('/compliance/site-info', {
    skipAuth: true,
    silentError: true,
  })

export const getConsentStatus = () =>
  request.get('/compliance/consent/status', { silentError: true })

export const getConsentLogs = () =>
  request.get('/compliance/consent/logs')

export const submitConsent = (items) =>
  request.post('/compliance/consent', { items })

export const createDataExport = () =>
  request.post('/compliance/export')

export const getLatestDataExport = () =>
  request.get('/compliance/export/latest')

export const sendDeletionCode = (channel) =>
  request.post('/compliance/deletion/send-code', { channel })

export const requestAccountDeletion = (data) =>
  request.post('/compliance/deletion/request', data)

export const cancelAccountDeletion = () =>
  request.post('/compliance/deletion/cancel')

export const getDeletionStatus = () =>
  request.get('/compliance/deletion/status', { silentError: true })

export const listAdminLegalDocuments = () =>
  request.get('/compliance/admin/documents')

export const publishLegalDocument = (data) =>
  request.post('/compliance/admin/documents', data)

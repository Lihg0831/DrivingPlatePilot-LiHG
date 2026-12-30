import request from './request'
import { loadGuestIdentity } from '@/features/chat/guestChatIdentity'
import { useUserStore } from '@/stores/user'

function guestAwareUploadConfig(extra = {}) {
  const userStore = useUserStore()
  if (userStore?.token) {
    return extra
  }
  const guest = loadGuestIdentity()
  const headers = { ...(extra.headers || {}) }
  if (guest?.guestToken) {
    headers['X-Guest-Token'] = guest.guestToken
  }
  return {
    ...extra,
    headers,
    skipUnauthorizedRedirect: true,
  }
}

export function uploadMediaFile(file, scope, extra = {}) {
  const fd = new FormData()
  fd.append('file', file)
  fd.append('scope', scope)
  if (extra && extra.durationSec != null) {
    fd.append('durationSec', String(extra.durationSec))
  }
  const { durationSec: _ignored, ...axiosConfig } = extra || {}
  return request.post('/files/upload', fd, guestAwareUploadConfig(axiosConfig))
}

export function uploadOnboardingFile(file, config = {}) {
  const fd = new FormData()
  fd.append('file', file)
  return request.post('/files/upload/onboarding', fd, {
    ...config,
    skipAuth: true,
    skipUnauthorizedRedirect: true,
  })
}

export function getSignedFileUrl(fileId, config = {}) {
  return request.get(`/files/${fileId}/signed-url`, config)
}

export function deleteMediaFile(fileId, config = {}) {
  return request.delete(`/files/${fileId}`, config)
}

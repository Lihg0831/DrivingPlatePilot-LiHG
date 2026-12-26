const GUEST_STORAGE_KEY = 'ydt.chat.guest.v1'

export function loadGuestIdentity() {
  try {
    const raw = localStorage.getItem(GUEST_STORAGE_KEY)
    if (!raw) return null
    const parsed = JSON.parse(raw)
    if (!parsed || typeof parsed.guestToken !== 'string' || !parsed.guestToken.trim()) {
      return null
    }
    return {
      guestToken: parsed.guestToken.trim(),
      guestSessionId: parsed.guestSessionId ?? null,
      displayName: parsed.displayName || '访客',
      expireTime: parsed.expireTime || null,
    }
  } catch {
    return null
  }
}

export function saveGuestIdentity(identity) {
  if (!identity || !identity.guestToken) return
  try {
    localStorage.setItem(GUEST_STORAGE_KEY, JSON.stringify({
      guestToken: identity.guestToken,
      guestSessionId: identity.guestSessionId ?? null,
      displayName: identity.displayName || '访客',
      expireTime: identity.expireTime || null,
    }))
  } catch {
    // ignore storage quota error
  }
}

export function clearGuestIdentity() {
  try {
    localStorage.removeItem(GUEST_STORAGE_KEY)
  } catch {
    // ignore
  }
}

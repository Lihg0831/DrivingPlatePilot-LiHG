let cachedOfficialInfo = null

export function getOfficialInfoCache() {
  return cachedOfficialInfo
}

export function setOfficialInfoCache(value) {
  cachedOfficialInfo = value ? { ...value } : null
}

export function resetOfficialInfoCache() {
  cachedOfficialInfo = null
}

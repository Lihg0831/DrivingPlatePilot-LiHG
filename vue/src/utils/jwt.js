function decodeBase64Url(segment) {
  if (typeof segment !== 'string' || !segment) return null
  const normalized = segment.replace(/-/g, '+').replace(/_/g, '/')
  const padding = normalized.length % 4 === 0 ? '' : '='.repeat(4 - (normalized.length % 4))
  const base64 = normalized + padding
  try {
    if (typeof atob === 'function') {
      const binary = atob(base64)
      const bytes = Uint8Array.from(binary, (char) => char.charCodeAt(0))
      return new TextDecoder('utf-8').decode(bytes)
    }
    if (typeof Buffer !== 'undefined') {
      return Buffer.from(base64, 'base64').toString('utf8')
    }
  } catch {
    return null
  }
  return null
}

/**
 * 仅用于客户端提前识别已过期 JWT，不替代服务端验签。
 * 非标准 3 段 JWT 或缺少数值型 exp 声明的令牌一律返回 false，交由服务端权威校验。
 */
export function isJwtExpired(token, { nowMs = Date.now(), skewSeconds = 0 } = {}) {
  if (typeof token !== 'string') return false
  const parts = token.trim().split('.')
  if (parts.length !== 3) return false
  const json = decodeBase64Url(parts[1])
  if (!json) return false
  try {
    const payload = JSON.parse(json)
    if (!payload || typeof payload !== 'object' || typeof payload.exp !== 'number' || !Number.isFinite(payload.exp)) {
      return false
    }
    return nowMs >= (payload.exp - skewSeconds) * 1000
  } catch {
    return false
  }
}

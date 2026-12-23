import { describe, expect, it } from 'vitest'
import { isJwtExpired } from './jwt'

function makeJwt(payload) {
  const encode = (obj) => Buffer.from(JSON.stringify(obj), 'utf8')
    .toString('base64')
    .replace(/\+/g, '-')
    .replace(/\//g, '_')
    .replace(/=+$/g, '')
  return `${encode({ alg: 'HS256', typ: 'JWT' })}.${encode(payload)}.sig`
}

describe('utils/jwt isJwtExpired', () => {
  it('returns true when exp is in the past', () => {
    const nowSec = Math.floor(Date.now() / 1000)
    const token = makeJwt({ sub: '1', exp: nowSec - 60 })
    expect(isJwtExpired(token)).toBe(true)
  })

  it('returns false when exp is in the future', () => {
    const nowSec = Math.floor(Date.now() / 1000)
    const token = makeJwt({ sub: '1', exp: nowSec + 3600 })
    expect(isJwtExpired(token)).toBe(false)
  })

  it('handles base64url payloads containing - and _ without padding', () => {
    const token = makeJwt({ sub: '1', note: '???>>>中文>>>???', exp: 1 })
    expect(token.split('.')[1]).not.toContain('=')
    expect(isJwtExpired(token)).toBe(true)
  })

  it('treats opaque or malformed non-JWT strings as non-expired so server decides', () => {
    expect(isJwtExpired('')).toBe(false)
    expect(isJwtExpired(null)).toBe(false)
    expect(isJwtExpired('test-token')).toBe(false)
    expect(isJwtExpired('a.not-valid-base64!!!.c')).toBe(false)
    expect(isJwtExpired(makeJwt({ sub: '1' }))).toBe(false)
  })
})

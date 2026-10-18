import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'

describe('vite test configuration', () => {
  it('excludes Playwright e2e tests while retaining the API proxy configuration', () => {
    const source = readFileSync('vite.config.js', 'utf8')

    expect(source).toContain("exclude: ['e2e/**', '**/node_modules/**', '**/dist/**']")
    expect(source).toContain('loadEnv(mode, process.cwd(), \'\')')
    expect(source).toContain("env.VITE_API_TARGET || 'http://127.0.0.1:8080'")
  })
})

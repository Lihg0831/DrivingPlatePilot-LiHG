import { describe, expect, it } from 'vitest'
import { readFileSync } from 'node:fs'

describe('vite test configuration', () => {
  it('excludes Playwright e2e tests while retaining the API proxy configuration', () => {
    const source = readFileSync('vite.config.js', 'utf8')

    expect(source).toContain("exclude: ['e2e/**', '**/node_modules/**', '**/dist/**']")
    expect(source).toContain('loadEnv(mode, process.cwd(), \'\')')
    expect(source).toContain("env.VITE_API_TARGET || 'http://127.0.0.1:8080'")
  })

  it('configures Tailwind CSS v4, modern Sass compiler, pre-bundled deps, and manualChunks without ElementPlus auto-plugins', () => {
    const source = readFileSync('vite.config.js', 'utf8')

    expect(source).toContain("from '@tailwindcss/vite'")
    expect(source).toContain("api: 'modern-compiler'")
    expect(source).toContain('optimizeDeps')
    expect(source).toContain("'element-plus'")
    expect(source).toContain("'reka-ui'")
    expect(source).toContain("'lucide-vue-next'")
    expect(source).toContain("'echarts/core'")
    expect(source).toContain("'echarts/charts'")
    expect(source).toContain("'echarts/components'")
    expect(source).toContain("'echarts/renderers'")
    expect(source).not.toContain("'echarts'")
    expect(source).toContain('manualChunks')
    expect(source).not.toContain('ElementPlusResolver')
    expect(source).not.toContain('unplugin-element-plus')
  })
})

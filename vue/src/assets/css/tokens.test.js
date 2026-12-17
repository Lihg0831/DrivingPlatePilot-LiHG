import { readdirSync, readFileSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'

const cssDir = dirname(fileURLToPath(import.meta.url))
const srcDir = resolve(cssDir, '..', '..')
const globalCss = readFileSync(resolve(cssDir, 'global.css'), 'utf8')

function collectVueFiles(dir) {
  const files = []
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const fullPath = join(dir, entry.name)
    if (entry.isDirectory()) {
      files.push(...collectVueFiles(fullPath))
    } else if (entry.name.endsWith('.vue')) {
      files.push(fullPath)
    }
  }
  return files
}

describe('homepage visual tokens', () => {
  it('contains the approved driving-service palette', () => {
    const tokens = {
      ink: '#152b42',
      navy: '#0b2034',
      'navy-soft': '#12344e',
      blue: '#4f7cf2',
      mint: '#45c9a7',
      orange: '#f2ad61',
      danger: '#d96c6c',
      page: '#f4f7fa',
      surface: '#ffffff',
      border: '#dbe5ed',
      muted: '#7890a4',
    }

    for (const [name, value] of Object.entries(tokens)) {
      expect(globalCss).toMatch(new RegExp(`--ydt-${name}:\\s*${value}\\s*;`))
    }
  })

  it('never uses :global(...) with trailing descendant selectors inside Vue SFC scoped styles', () => {
    const offenders = []
    for (const filePath of collectVueFiles(srcDir)) {
      const content = readFileSync(filePath, 'utf8')
      const scopedMatch = content.match(/<style[^>]*\bscoped\b[^>]*>([\s\S]*?)<\/style>/gi)
      if (!scopedMatch) continue
      for (const block of scopedMatch) {
        if (/:global\([^)]+\)\s+[^\s{,]/m.test(block)) {
          offenders.push(filePath)
          break
        }
      }
    }
    expect(offenders).toEqual([])
  })
})

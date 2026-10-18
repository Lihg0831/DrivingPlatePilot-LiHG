import { readFileSync } from 'node:fs'
import { dirname, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'
import { describe, expect, it } from 'vitest'

const globalCss = readFileSync(resolve(dirname(fileURLToPath(import.meta.url)), 'global.css'), 'utf8')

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
})

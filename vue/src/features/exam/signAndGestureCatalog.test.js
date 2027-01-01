import { describe, expect, it } from 'vitest'
import fs from 'node:fs'
import path from 'node:path'
import {
  ALL_VISUAL_ITEMS,
  LICENSE_TYPE_OPTIONS,
  POLICE_GESTURES,
  REGION_OPTIONS,
  SPECIAL_TOPIC_OPTIONS,
  TRAFFIC_SIGNS,
  findSignOrGestureByCode,
  findSignOrGestureByImageUrl,
  normalizeLicenseTypeLabel,
  normalizeRegionLabel,
  normalizeSpecialTopicLabel,
} from './signAndGestureCatalog'

describe('signAndGestureCatalog', () => {
  it('provides full license types, regions, topics, 12 traffic signs, and 8 police gestures', () => {
    expect(LICENSE_TYPE_OPTIONS.map((i) => i.code)).toEqual(['C1', 'C2', 'A', 'B', 'D', 'E', 'F'])
    expect(REGION_OPTIONS.map((i) => i.code)).toContain('HB')
    expect(SPECIAL_TOPIC_OPTIONS.map((i) => i.code)).toEqual(['ALL', 'TRAFFIC_SIGN', 'POLICE_GESTURE'])
    expect(TRAFFIC_SIGNS.length).toBeGreaterThanOrEqual(12)
    expect(POLICE_GESTURES).toHaveLength(8)
  })

  it('references existing SVG files in vue/public/signs/ for every catalog item', () => {
    const publicDir = path.resolve(process.cwd(), 'public')
    for (const item of ALL_VISUAL_ITEMS) {
      const rel = item.imageUrl.replace(/^\//, '')
      const fullPath = path.join(publicDir, rel)
      expect(fs.existsSync(fullPath), `Missing SVG file: ${fullPath}`).toBe(true)
      const svg = fs.readFileSync(fullPath, 'utf8')
      expect(svg).toContain('<svg')
    }
  })

  it('looks up signs/gestures and normalizes labels cleanly', () => {
    expect(findSignOrGestureByImageUrl('/signs/stop-yield.svg')?.name).toBe('停车让行')
    expect(findSignOrGestureByCode('GESTURE_STOP')?.name).toBe('停止信号')
    expect(normalizeLicenseTypeLabel('D')).toContain('D')
    expect(normalizeRegionLabel('HB')).toContain('湖北')
    expect(normalizeSpecialTopicLabel('POLICE_GESTURE')).toContain('交警手势')
  })
})

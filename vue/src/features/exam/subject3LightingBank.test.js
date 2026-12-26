import { describe, expect, it } from 'vitest'
import {
  CLOSING_COMMAND,
  LIGHTING_ACTIONS,
  LIGHTING_BANK,
  OPENING_COMMAND,
  buildLightingSession,
  computeSpeechFallbackMs,
  evaluateLightingAnswer,
  getLightingActionLabel,
} from './subject3LightingBank'

describe('subject3LightingBank (162 号令科三灯光盲测题库)', () => {
  it('defines all 5 standard lighting operations and a complete 162-decree bank', () => {
    expect(LIGHTING_ACTIONS.map((a) => a.code)).toEqual([
      'LOW_BEAM',
      'HIGH_BEAM',
      'FLASH_BEAM',
      'PARKING_HAZARD',
      'OFF_ALL',
    ])
    expect(LIGHTING_BANK.length).toBeGreaterThanOrEqual(14)
    expect(getLightingActionLabel('PARKING_HAZARD')).toBe('示廓灯 + 危险报警闪光灯')
  })

  it('builds EXAM_5 with fixed opening, 4 balanced random scenarios covering all 4 lamp actions, and closing turn-off', () => {
    const seq = buildLightingSession('EXAM_5', () => 0.35)
    expect(seq).toHaveLength(6)
    expect(seq[0].id).toBe(OPENING_COMMAND.id)
    expect(seq[0].prompt).toContain('请开启前照灯')
    expect(seq[seq.length - 1].id).toBe(CLOSING_COMMAND.id)
    expect(seq[seq.length - 1].answer).toBe('OFF_ALL')

    const middle = seq.slice(1, -1)
    expect(middle).toHaveLength(4)
    const middleAnswers = new Set(middle.map((q) => q.answer))
    expect(middleAnswers).toEqual(new Set(['LOW_BEAM', 'HIGH_BEAM', 'FLASH_BEAM', 'PARKING_HAZARD']))
    expect(new Set(seq.map((q) => q.id)).size).toBe(6)
  })

  it('builds DRILL_12 with 12 distinct commands covering all 5 lighting actions', () => {
    const seq = buildLightingSession('DRILL_12', () => 0.5)
    expect(seq).toHaveLength(12)
    expect(seq[0].id).toBe(OPENING_COMMAND.id)
    expect(seq[11].id).toBe(CLOSING_COMMAND.id)
    expect(new Set(seq.map((q) => q.id)).size).toBe(12)
    expect(new Set(seq.map((q) => q.answer))).toEqual(
      new Set(['LOW_BEAM', 'HIGH_BEAM', 'FLASH_BEAM', 'PARKING_HAZARD', 'OFF_ALL']),
    )
  })

  it('clamps speech fallback timeout cleanly within [1800, 4500] ms', () => {
    expect(computeSpeechFallbackMs('开灯')).toBe(1800)
    expect(computeSpeechFallbackMs('夜间通过急弯、坡路、拱桥')).toBe(12 * 220)
    expect(computeSpeechFallbackMs('非常长的一段模拟考官播报指令文字内容超过二十五个汉字的情况')).toBe(4500)
  })

  it('evaluates right, wrong, and timed-out answers accurately', () => {
    const q = {
      id: 'night-overtake',
      prompt: '夜间超越前方车辆',
      answer: 'FLASH_BEAM',
      deductionRule: '超车未交替闪灯扣 100 分',
      tip: '交替闪两下',
    }
    expect(evaluateLightingAnswer(q, 'FLASH_BEAM')).toMatchObject({
      correct: true,
      timedOut: false,
      expectedLabel: '远近光灯交替',
      selectedLabel: '远近光灯交替',
    })
    expect(evaluateLightingAnswer(q, 'HIGH_BEAM')).toMatchObject({
      correct: false,
      timedOut: false,
      selectedLabel: '远光灯',
    })
    expect(evaluateLightingAnswer(q, 'FLASH_BEAM', { timedOut: true })).toMatchObject({
      correct: false,
      timedOut: true,
      selectedAction: null,
      selectedLabel: '超时未操作',
    })
  })
})

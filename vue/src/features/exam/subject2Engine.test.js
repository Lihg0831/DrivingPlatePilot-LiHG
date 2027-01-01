import { describe, expect, it } from 'vitest'
import {
  SUBJECT2_ITEMS,
  applyGuidedStep,
  createScenarioState,
  evaluateBoundary,
  getCarCorners,
  getScenarioDef,
  setGear,
  setSteer,
  stepVehicle,
} from './subject2Engine'

describe('subject2Engine', () => {
  it.each(SUBJECT2_ITEMS.map((item) => item.key))(
    'completes guided steps cleanly and passes %s without crossing lines',
    (itemKey) => {
      const def = getScenarioDef(itemKey)
      let state = createScenarioState(itemKey)
      expect(state.status).toBe('READY')
      expect(state.path).toHaveLength(1)

      for (let i = 0; i < def.guidedSteps.length; i += 1) {
        state = applyGuidedStep(state)
        expect(state.status).not.toBe('LINE_CROSSED')
      }

      expect(state.status).toBe('PASSED')
      expect(state.violatingCorners).toEqual([])
      expect(state.path.length).toBeGreaterThan(1)
    },
  )

  it('detects line crossing when reversing straight out of lane in REVERSE_PARKING', () => {
    let state = createScenarioState('REVERSE_PARKING')
    state = setGear(state, 'R')
    state = setSteer(state, 0)
    // Reverse way beyond left cap (x=60)
    for (let i = 0; i < 40; i += 1) {
      state = stepVehicle(state, 15)
      if (state.status === 'LINE_CROSSED') break
    }
    expect(state.status).toBe('LINE_CROSSED')
    expect(state.violatingCorners.length).toBeGreaterThan(0)
    expect(state.violationReason).toContain('压线')
  })

  it('does not move when gear is N and clamps steering angle to [-540, 540]', () => {
    let state = createScenarioState('RIGHT_ANGLE_TURN')
    state = setSteer(state, 999)
    expect(state.steerDeg).toBe(540)
    state = setSteer(state, -999)
    expect(state.steerDeg).toBe(-540)

    const before = { x: state.x, y: state.y, headingDeg: state.headingDeg }
    state = setGear(state, 'N')
    state = stepVehicle(state, 50)
    expect(state.x).toBe(before.x)
    expect(state.y).toBe(before.y)
    expect(state.headingDeg).toBe(before.headingDeg)
  })

  it('computes 4 oriented car corners and detects immediate boundary crossing', () => {
    const state = createScenarioState('PARALLEL_PARKING')
    const corners = getCarCorners(state)
    expect(corners).toHaveLength(4)
    expect(evaluateBoundary(state).crossed).toBe(false)

    // Move car directly onto top solid wall y=62
    const colliding = { ...state, y: 62 }
    const evalRes = evaluateBoundary(colliding)
    expect(evalRes.crossed).toBe(true)
    expect(evalRes.status).toBe('LINE_CROSSED')
  })
})

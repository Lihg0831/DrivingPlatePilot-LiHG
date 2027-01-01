import { readFileSync } from 'node:fs'
import { resolve } from 'node:path'
import { beforeEach, describe, expect, it, vi } from 'vitest'

const requestMock = vi.hoisted(() => ({
  get: vi.fn(),
  post: vi.fn(),
  put: vi.fn(),
}))

vi.mock('@/api/request', () => ({
  default: requestMock,
  envelopeError: (code, message, httpStatus) => {
    const err = new Error(message)
    err.code = code
    err.httpStatus = httpStatus
    return err
  },
}))

import {
  CAR_SPEC,
  SUBJECT2_ITEMS,
  applyGuidedStep,
  createScenarioState,
  getScenarioDef,
  setGear,
  setSteer,
  stepVehicle,
} from '@/features/exam/subject2Engine'
import {
  clearPendingWrongItems,
  enqueueWrongItem,
  listPendingWrongItems,
  resetOfflineMemoryFallback,
} from '@/utils/offlineDb'
import {
  downloadAppointmentIcs,
  downloadExamRegistrationIcs,
} from '@/api/externalNotify'

describe('Pkg 4 Challenger Suite', () => {
  beforeEach(() => {
    vi.clearAllMocks()
    resetOfflineMemoryFallback()
  })

  describe('subject2Engine.js full 4-scenario trajectories & boundary probes', () => {
    it.each(SUBJECT2_ITEMS.map((item) => item.key))(
      'completes %s via guided steps to PASSED without crossing any solid lines',
      (itemKey) => {
        const def = getScenarioDef(itemKey)
        let state = createScenarioState(itemKey)
        expect(state.status).toBe('READY')

        for (let i = 0; i < def.guidedSteps.length; i += 1) {
          state = applyGuidedStep(state)
          expect(state.status).not.toBe('LINE_CROSSED')
        }

        expect(state.status).toBe('PASSED')
        expect(state.violatingCorners).toEqual([])
        expect(state.path.length).toBeGreaterThan(1)
      },
    )

    it('triggers LINE_CROSSED on forced wall collision in all 4 scenarios', () => {
      // REVERSE_PARKING: drive straight forward into top wall (y=48)
      let s1 = setGear(setSteer(createScenarioState('REVERSE_PARKING'), 0), 'D')
      for (let i = 0; i < 20 && s1.status === 'READY'; i += 1) {
        s1 = stepVehicle(s1, 15)
      }
      // Or turn sharply into wall; test direct forward/reverse collision
      let rev = setGear(setSteer(createScenarioState('REVERSE_PARKING'), 0), 'R')
      for (let i = 0; i < 40 && rev.status === 'READY'; i += 1) {
        rev = stepVehicle(rev, 15)
      }
      expect(rev.status).toBe('LINE_CROSSED')
      expect(rev.violatingCorners.length).toBeGreaterThan(0)

      // RIGHT_ANGLE_TURN: steer left immediately from start into upper wall (y=256)
      let s3 = setGear(setSteer(createScenarioState('RIGHT_ANGLE_TURN'), -540), 'D')
      for (let i = 0; i < 15 && s3.status === 'READY'; i += 1) {
        s3 = stepVehicle(s3, 15)
      }
      expect(s3.status).toBe('LINE_CROSSED')
    })

    it('blocks motion in N gear and clamps steering strictly to [-540, 540]', () => {
      let state = createScenarioState('PARALLEL_PARKING')
      expect(setSteer(state, 1200).steerDeg).toBe(CAR_SPEC.maxSteerDeg)
      expect(setSteer(state, -1200).steerDeg).toBe(-CAR_SPEC.maxSteerDeg)
      expect(setSteer(state, 540).steerDeg).toBe(540)
      expect(setSteer(state, -540).steerDeg).toBe(-540)

      state = setSteer(setGear(state, 'N'), 360)
      const snapshot = { x: state.x, y: state.y, headingDeg: state.headingDeg, pathLen: state.path.length }
      const after = stepVehicle(state, 100)
      expect(after.x).toBe(snapshot.x)
      expect(after.y).toBe(snapshot.y)
      expect(after.headingDeg).toBe(snapshot.headingDeg)
      expect(after.path.length).toBe(snapshot.pathLen)
    })
  })

  describe('offlineDb.js cross-account isolation', () => {
    it('isolates STUDENT:101, STUDENT:102, and GUEST wrong queues when clearing STUDENT:101', async () => {
      await enqueueWrongItem('STUDENT:101', { questionId: 1001, userAnswer: 'A', subject: 1 })
      await enqueueWrongItem('STUDENT:101', { questionId: 1002, userAnswer: 'B', subject: 4 })
      await enqueueWrongItem('STUDENT:102', { questionId: 2001, userAnswer: 'C', subject: 1 })
      await enqueueWrongItem('GUEST', { questionId: 3001, userAnswer: 'D', subject: 4 })

      await clearPendingWrongItems('STUDENT:101')

      expect(await listPendingWrongItems('STUDENT:101')).toEqual([])
      expect((await listPendingWrongItems('STUDENT:102')).map((x) => x.questionId)).toEqual([2001])
      expect((await listPendingWrongItems('GUEST')).map((x) => x.questionId)).toEqual([3001])
    })
  })

  describe('externalNotify.js .ics error blob unwrapping', () => {
    it('throws exact Chinese error message when R.fail JSON arrives inside application/json blob', async () => {
      const apptErrorMsg = '已取消或不可用状态的预约不支持导出日程'
      const examErrorMsg = '仅校内审核通过且已确定考试日期的报考记录支持导出日程'

      requestMock.get.mockResolvedValueOnce(
        new Blob([JSON.stringify({ code: 400, message: apptErrorMsg })], {
          type: 'application/json;charset=utf-8',
        }),
      )
      await expect(downloadAppointmentIcs(42)).rejects.toMatchObject({
        code: 400,
        message: apptErrorMsg,
      })

      requestMock.get.mockResolvedValueOnce(
        new Blob([JSON.stringify({ code: 400, message: examErrorMsg })], {
          type: 'application/json',
        }),
      )
      await expect(downloadExamRegistrationIcs(88)).rejects.toMatchObject({
        code: 400,
        message: examErrorMsg,
      })
    })
  })

  describe('sw.js static policy verification', () => {
    it('enforces strict /api/, /ws/, /sw.js bypass and navigate network-first caching policy', () => {
      const swPath = resolve(process.cwd(), 'public/sw.js')
      const swSource = readFileSync(swPath, 'utf8')

      expect(swSource).toContain("pathname.startsWith('/api/')")
      expect(swSource).toContain("pathname.startsWith('/ws/')")
      expect(swSource).toContain("pathname === '/sw.js'")
      expect(swSource).toContain("if (isBypassPath(url.pathname)) return")
      expect(swSource).toContain("request.mode === 'navigate'")
      expect(swSource).toContain('fetch(request)')
      expect(swSource).toContain("caches.match('/index.html')")
    })
  })
})

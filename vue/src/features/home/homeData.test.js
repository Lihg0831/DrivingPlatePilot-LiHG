import { describe, expect, it } from 'vitest'
import {
  buildHomePersona,
  buildPublicStats,
  normalizeRankings,
} from './homeData'

describe('home data adapters', () => {
  it('builds a guest persona without private learning claims', () => {
    expect(buildHomePersona({
      token: '',
      user: null,
      enrollment: null,
      wrongBook: null,
      latestExam: null,
    })).toMatchObject({
      kind: 'GUEST',
      displayName: '游客',
      wrongCount: null,
      latestScore: null,
    })
  })

  it('accepts empty adapter inputs without throwing', () => {
    expect(buildHomePersona(null)).toMatchObject({
      kind: 'GUEST',
      displayName: '游客',
      wrongCount: null,
      latestScore: null,
    })
    expect(buildPublicStats(null)).toEqual({ schools: 0, coaches: 0, reviews: 0 })
    expect(normalizeRankings(null)).toEqual({ items: [], loading: false, error: null })
  })

  it('builds a student persona from profile, enrollment, wrong book and latest record', () => {
    expect(buildHomePersona({
      token: 'token',
      user: { nickname: '小林', roleCode: 'STUDENT', learningStage: 2 },
      enrollment: { enrolled: true, schoolName: '安心驾校', coachName: '李教练' },
      wrongBook: { total: 7 },
      latestExam: { score: 92, subject: 1, createTime: '2026-09-01T10:00:00' },
    })).toMatchObject({
      kind: 'STUDENT',
      displayName: '小林',
      learningStage: 2,
      wrongCount: 7,
      latestScore: 92,
      latestExamSubject: 1,
      enrollmentLabel: '安心驾校 · 李教练',
      enrolled: true,
    })
  })

  it('uses stable student identity without deriving it from the display name', () => {
    const studentA = buildHomePersona({
      token: 'token-a',
      user: { id: 101, username: 'same-name', nickname: '同名学员', roleCode: 'STUDENT', learningStage: 2 },
    })
    const studentB = buildHomePersona({
      token: 'token-b',
      user: { id: 202, username: 'same-name', nickname: '同名学员', roleCode: 'STUDENT', learningStage: 2 },
    })

    expect(studentA.identityKey).not.toBe(studentB.identityKey)
    expect(studentA.identityKey).toBe('id:101')
    expect(studentB.identityKey).toBe('id:202')
  })

  it('falls back to the stable username when a student has no id', () => {
    expect(buildHomePersona({
      token: 'token',
      user: { username: 'student-fallback', nickname: '同名学员', roleCode: 'STUDENT' },
    }).identityKey).toBe('username:student-fallback')
  })

  it('does not assign a student identity key to a guest', () => {
    expect(buildHomePersona({ token: '', user: null }).identityKey).toBeNull()
  })

  it('does not treat malformed learning values as valid numbers', () => {
    const malformedValues = [
      ' ',
      true,
      ['7'],
      { valueOf: () => 7 },
      'not-a-number',
      Number.NaN,
      Number.POSITIVE_INFINITY,
    ]

    for (const value of malformedValues) {
      expect(buildHomePersona({
        token: 'token',
        user: { roleCode: 'STUDENT', learningStage: value },
        wrongBook: { total: value },
        latestExam: { score: value },
      })).toMatchObject({
        learningStage: 1,
        wrongCount: 0,
        latestScore: null,
      })
    }
  })

  it('normalizes subject numbers and ignores missing or blank subjects', () => {
    const base = {
      token: 'token',
      user: { roleCode: 'STUDENT' },
    }

    expect(buildHomePersona({ ...base, latestExam: {} }).latestExamSubject).toBeNull()
    expect(buildHomePersona({ ...base, latestExam: { subject: '' } }).latestExamSubject).toBeNull()
    expect(buildHomePersona({ ...base, latestExam: { subject: '  ' } }).latestExamSubject).toBeNull()
    expect(buildHomePersona({ ...base, latestExam: { subject: ' 4 ' } }).latestExamSubject).toBe(4)
  })

  it('keeps non-student authenticated users out of the student persona', () => {
    expect(buildHomePersona({
      token: 'token',
      user: { username: 'coach01', roleCode: 'COACH' },
      enrollment: { enrolled: true, schoolName: '安心驾校' },
      wrongBook: { total: 7 },
      latestExam: { score: 92, subject: 1 },
    })).toMatchObject({
      kind: 'OTHER',
      displayName: 'coach01',
      learningStage: null,
      wrongCount: null,
      latestScore: null,
      latestExamSubject: null,
      enrollmentLabel: null,
      enrolled: null,
    })
  })

  it('uses only public list lengths for homepage statistics', () => {
    expect(buildPublicStats({
      schools: [{ id: 1 }, { id: 2 }],
      schoolRank: [{ id: 1 }],
      coachRank: [{ id: 3 }, { id: 4 }, { id: 5 }],
      reviews: [{ id: 9 }],
    })).toEqual({ schools: 2, coaches: 3, reviews: 1 })
  })

  it('normalizes a failed ranking response to an isolated retryable state', () => {
    expect(normalizeRankings({ value: null, error: new Error('offline') }))
      .toEqual({ items: [], loading: false, error: 'offline' })
  })
})

import { afterEach, beforeEach, describe, expect, it } from 'vitest'

import {
  COUNTDOWN_PRESETS,
  DAILY_MINUTES_OPTIONS,
  DEFAULT_STUDENT_PREFERENCES,
  FOCUS_AREA_OPTIONS,
  REPORT_STYLE_OPTIONS,
  STUDY_PACE_OPTIONS,
  buildPreferencesPayload,
  computePresetExamDate,
  formatStudentPreferencesSubtitle,
  loadStudentPreferences,
  resetStudentPreferences,
  sanitizeStudentPreferences,
  saveStudentPreferences,
  storageKeyForUser,
} from './studentPreferences'

const TODAY = '2026-12-20'

describe('studentPreferences helper', () => {
  beforeEach(() => {
    localStorage.clear()
  })

  afterEach(() => {
    localStorage.clear()
  })

  it('exports exact option constants and defaults', () => {
    expect(DAILY_MINUTES_OPTIONS).toEqual([15, 30, 60, 90])
    expect(STUDY_PACE_OPTIONS.map((o) => o.value)).toEqual(['RELAXED', 'BALANCED', 'SPRINT'])
    expect(FOCUS_AREA_OPTIONS.map((o) => o.value)).toEqual([
      'WRONG_BOOK',
      'MOCK_SCORE',
      'TRICKY_RULES',
      'SPEED_ACCURACY',
    ])
    expect(REPORT_STYLE_OPTIONS.map((o) => o.value)).toEqual(['CONCISE', 'DETAILED', 'ENCOURAGING'])
    expect(COUNTDOWN_PRESETS.map((o) => o.days)).toEqual([7, 15, 30])
    expect(DEFAULT_STUDENT_PREFERENCES).toEqual({
      targetExamDate: '',
      dailyMinutes: 30,
      studyPace: '',
      focusAreas: [],
      reportStyle: 'CONCISE',
    })
  })

  it('computes storage key per user with anonymous fallback', () => {
    expect(storageKeyForUser(101)).toBe('ydt:student-agent-prefs:101')
    expect(storageKeyForUser('stu_alpha')).toBe('ydt:student-agent-prefs:stu_alpha')
    expect(storageKeyForUser('')).toBe('ydt:student-agent-prefs:anonymous')
    expect(storageKeyForUser(null)).toBe('ydt:student-agent-prefs:anonymous')
    expect(storageKeyForUser(undefined)).toBe('ydt:student-agent-prefs:anonymous')
  })

  it('computes local YYYY-MM-DD preset dates across year boundaries', () => {
    expect(computePresetExamDate(7, TODAY)).toBe('2026-12-27')
    expect(computePresetExamDate(15, TODAY)).toBe('2027-01-04')
    expect(computePresetExamDate(30, new Date(2026, 11, 20))).toBe('2027-01-19')
  })

  it('sanitizes past/far-future dates, out-of-range dailyMinutes, and unknown/duplicate enums', () => {
    const cleaned = sanitizeStudentPreferences(
      {
        targetExamDate: '2026-12-19', // past -> dropped
        dailyMinutes: 500, // > 180 -> fallback 30
        studyPace: 'turbo', // unknown -> ''
        focusAreas: ['wrong_book', 'WRONG_BOOK', 'INVALID', 'tricky_rules'],
        reportStyle: 'unknown_style', // fallback CONCISE
      },
      TODAY,
    )
    expect(cleaned).toEqual({
      targetExamDate: '',
      dailyMinutes: 30,
      studyPace: '',
      focusAreas: ['WRONG_BOOK', 'TRICKY_RULES'],
      reportStyle: 'CONCISE',
    })

    const tooFar = sanitizeStudentPreferences({ targetExamDate: '2027-12-21' }, TODAY)
    expect(tooFar.targetExamDate).toBe('')

    const invalidCalendar = sanitizeStudentPreferences({ targetExamDate: '2027-02-30' }, TODAY)
    expect(invalidCalendar.targetExamDate).toBe('')

    const boundaryValid = sanitizeStudentPreferences(
      {
        targetExamDate: '2027-12-20', // exact +365d
        dailyMinutes: 90,
        studyPace: 'sprint',
        focusAreas: ['mock_score', 'speed_accuracy'],
        reportStyle: 'detailed',
      },
      TODAY,
    )
    expect(boundaryValid).toEqual({
      targetExamDate: '2027-12-20',
      dailyMinutes: 90,
      studyPace: 'SPRINT',
      focusAreas: ['MOCK_SCORE', 'SPEED_ACCURACY'],
      reportStyle: 'DETAILED',
    })
  })

  it('isolates localStorage per user, handles corrupted JSON, drops expired dates on load, and resets cleanly', () => {
    saveStudentPreferences(
      'user-1',
      {
        targetExamDate: '2026-12-27',
        dailyMinutes: 60,
        studyPace: 'SPRINT',
        focusAreas: ['WRONG_BOOK'],
        reportStyle: 'DETAILED',
      },
      TODAY,
    )
    saveStudentPreferences(
      'user-2',
      {
        targetExamDate: '',
        dailyMinutes: 15,
        studyPace: 'RELAXED',
        focusAreas: [],
        reportStyle: 'ENCOURAGING',
      },
      TODAY,
    )

    expect(loadStudentPreferences('user-1', TODAY)).toEqual({
      targetExamDate: '2026-12-27',
      dailyMinutes: 60,
      studyPace: 'SPRINT',
      focusAreas: ['WRONG_BOOK'],
      reportStyle: 'DETAILED',
    })
    expect(loadStudentPreferences('user-2', TODAY).dailyMinutes).toBe(15)
    expect(loadStudentPreferences('user-2', TODAY).reportStyle).toBe('ENCOURAGING')

    // Expired stored date is dropped automatically when loaded on a later day
    expect(loadStudentPreferences('user-1', '2026-12-28').targetExamDate).toBe('')

    // Corrupt JSON resilience
    localStorage.setItem(storageKeyForUser('user-corrupt'), '{not-valid-json')
    expect(loadStudentPreferences('user-corrupt', TODAY)).toEqual(DEFAULT_STUDENT_PREFERENCES)

    // Reset removes stored entry and returns defaults
    const reset = resetStudentPreferences('user-1')
    expect(reset).toEqual(DEFAULT_STUDENT_PREFERENCES)
    expect(localStorage.getItem(storageKeyForUser('user-1'))).toBeNull()
  })

  it('omits payload when untouched defaults, and emits clean backend payload when customized', () => {
    expect(buildPreferencesPayload(DEFAULT_STUDENT_PREFERENCES, TODAY)).toBeUndefined()
    expect(buildPreferencesPayload(null, TODAY)).toBeUndefined()
    expect(
      buildPreferencesPayload({ targetExamDate: '2026-01-01', dailyMinutes: 30, reportStyle: 'CONCISE' }, TODAY),
    ).toBeUndefined()

    expect(
      buildPreferencesPayload(
        {
          targetExamDate: '',
          dailyMinutes: 60,
          studyPace: '',
          focusAreas: [],
          reportStyle: 'CONCISE',
        },
        TODAY,
      ),
    ).toEqual({
      dailyMinutes: 60,
      reportStyle: 'CONCISE',
    })

    expect(
      buildPreferencesPayload(
        {
          targetExamDate: '2026-12-27',
          dailyMinutes: 30,
          studyPace: 'SPRINT',
          focusAreas: ['WRONG_BOOK', 'TRICKY_RULES'],
          reportStyle: 'DETAILED',
        },
        TODAY,
      ),
    ).toEqual({
      targetExamDate: '2026-12-27',
      dailyMinutes: 30,
      studyPace: 'SPRINT',
      focusAreas: ['WRONG_BOOK', 'TRICKY_RULES'],
      reportStyle: 'DETAILED',
    })
  })

  it('formats compact Chinese preference subtitle', () => {
    expect(formatStudentPreferencesSubtitle(DEFAULT_STUDENT_PREFERENCES, TODAY)).toBe('每日 30 分钟 · 精简清单')
    expect(
      formatStudentPreferencesSubtitle(
        { dailyMinutes: 30, studyPace: 'SPRINT', reportStyle: 'CONCISE' },
        TODAY,
      ),
    ).toBe('每日 30 分钟 · 冲刺')
    expect(
      formatStudentPreferencesSubtitle(
        { targetExamDate: '2026-12-27', dailyMinutes: 60, studyPace: 'SPRINT', reportStyle: 'DETAILED' },
        TODAY,
      ),
    ).toBe('每日 60 分钟 · 冲刺 · 距考 7 天 · 详细拆解')
  })
})

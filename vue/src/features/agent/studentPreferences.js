export const DAILY_MINUTES_OPTIONS = [15, 30, 60, 90]

export const STUDY_PACE_OPTIONS = [
  { value: 'RELAXED', label: '轻松' },
  { value: 'BALANCED', label: '常规' },
  { value: 'SPRINT', label: '冲刺' },
]

export const FOCUS_AREA_OPTIONS = [
  { value: 'WRONG_BOOK', label: '清错题' },
  { value: 'MOCK_SCORE', label: '提模拟分' },
  { value: 'TRICKY_RULES', label: '易混口诀' },
  { value: 'SPEED_ACCURACY', label: '提速防粗心' },
]

export const REPORT_STYLE_OPTIONS = [
  { value: 'CONCISE', label: '精简清单' },
  { value: 'DETAILED', label: '详细拆解' },
  { value: 'ENCOURAGING', label: '鼓励陪伴' },
]

export const COUNTDOWN_PRESETS = [
  { days: 7, label: '7天冲刺' },
  { days: 15, label: '15天备考' },
  { days: 30, label: '30天稳步' },
]

export const DEFAULT_STUDENT_PREFERENCES = Object.freeze({
  targetExamDate: '',
  dailyMinutes: 30,
  studyPace: '',
  focusAreas: Object.freeze([]),
  reportStyle: 'CONCISE',
})

const STORAGE_KEY_PREFIX = 'ydt:student-agent-prefs:'
const MIN_DAILY_MINUTES = 10
const MAX_DAILY_MINUTES = 180
const MAX_EXAM_DAYS_AHEAD = 365
const MAX_FOCUS_AREAS = 4
const ISO_DATE_RE = /^(\d{4})-(\d{2})-(\d{2})$/

const ALLOWED_STUDY_PACES = new Set(STUDY_PACE_OPTIONS.map((item) => item.value))
const ALLOWED_FOCUS_AREAS = new Set(FOCUS_AREA_OPTIONS.map((item) => item.value))
const ALLOWED_REPORT_STYLES = new Set(REPORT_STYLE_OPTIONS.map((item) => item.value))

const STUDY_PACE_LABELS = Object.fromEntries(STUDY_PACE_OPTIONS.map((item) => [item.value, item.label]))
const REPORT_STYLE_LABELS = Object.fromEntries(REPORT_STYLE_OPTIONS.map((item) => [item.value, item.label]))

function cloneDefaults() {
  return {
    targetExamDate: DEFAULT_STUDENT_PREFERENCES.targetExamDate,
    dailyMinutes: DEFAULT_STUDENT_PREFERENCES.dailyMinutes,
    studyPace: DEFAULT_STUDENT_PREFERENCES.studyPace,
    focusAreas: [],
    reportStyle: DEFAULT_STUDENT_PREFERENCES.reportStyle,
  }
}

export function formatLocalDate(date = new Date()) {
  const target = date instanceof Date && !Number.isNaN(date.getTime()) ? date : new Date()
  const year = String(target.getFullYear()).padStart(4, '0')
  const month = String(target.getMonth() + 1).padStart(2, '0')
  const day = String(target.getDate()).padStart(2, '0')
  return `${year}-${month}-${day}`
}

function parseLocalDate(raw) {
  if (typeof raw !== 'string') return null
  const match = ISO_DATE_RE.exec(raw.trim())
  if (!match) return null
  const year = Number(match[1])
  const month = Number(match[2])
  const day = Number(match[3])
  const parsed = new Date(year, month - 1, day)
  if (
    parsed.getFullYear() !== year
    || parsed.getMonth() !== month - 1
    || parsed.getDate() !== day
  ) {
    return null
  }
  return parsed
}

function resolveBaseDate(baseDate) {
  if (baseDate instanceof Date && !Number.isNaN(baseDate.getTime())) {
    return new Date(baseDate.getFullYear(), baseDate.getMonth(), baseDate.getDate())
  }
  if (typeof baseDate === 'string') {
    const parsed = parseLocalDate(baseDate)
    if (parsed) return parsed
  }
  const now = new Date()
  return new Date(now.getFullYear(), now.getMonth(), now.getDate())
}

function resolveTodayString(todayStr) {
  return formatLocalDate(resolveBaseDate(todayStr))
}

function diffCalendarDays(fromStr, toStr) {
  const from = parseLocalDate(fromStr)
  const to = parseLocalDate(toStr)
  if (!from || !to) return null
  const utcFrom = Date.UTC(from.getFullYear(), from.getMonth(), from.getDate())
  const utcTo = Date.UTC(to.getFullYear(), to.getMonth(), to.getDate())
  return Math.round((utcTo - utcFrom) / 86400000)
}

export function computePresetExamDate(days, baseDate = new Date()) {
  const start = resolveBaseDate(baseDate)
  const offset = Number.isFinite(Number(days)) ? Math.trunc(Number(days)) : 0
  const next = new Date(start.getFullYear(), start.getMonth(), start.getDate() + offset)
  return formatLocalDate(next)
}

export function computeMaxExamDate(baseDate = new Date()) {
  return computePresetExamDate(MAX_EXAM_DAYS_AHEAD, baseDate)
}

export function storageKeyForUser(userKey) {
  const safeKey = userKey === null || userKey === undefined ? '' : String(userKey).trim()
  return `${STORAGE_KEY_PREFIX}${safeKey || 'anonymous'}`
}

export function sanitizeStudentPreferences(raw, todayStr) {
  if (!raw || typeof raw !== 'object' || Array.isArray(raw)) {
    return cloneDefaults()
  }

  const today = resolveTodayString(todayStr)
  const maxDate = computeMaxExamDate(today)

  let targetExamDate = ''
  if (typeof raw.targetExamDate === 'string') {
    const trimmed = raw.targetExamDate.trim()
    if (parseLocalDate(trimmed) && trimmed >= today && trimmed <= maxDate) {
      targetExamDate = trimmed
    }
  }

  let dailyMinutes = DEFAULT_STUDENT_PREFERENCES.dailyMinutes
  if (raw.dailyMinutes !== null && raw.dailyMinutes !== undefined && raw.dailyMinutes !== '') {
    const parsedMinutes = Number(raw.dailyMinutes)
    if (Number.isInteger(parsedMinutes) && parsedMinutes >= MIN_DAILY_MINUTES && parsedMinutes <= MAX_DAILY_MINUTES) {
      dailyMinutes = parsedMinutes
    }
  }

  let studyPace = ''
  if (typeof raw.studyPace === 'string') {
    const upperPace = raw.studyPace.trim().toUpperCase()
    if (ALLOWED_STUDY_PACES.has(upperPace)) {
      studyPace = upperPace
    }
  }

  const focusAreas = []
  if (Array.isArray(raw.focusAreas)) {
    const seen = new Set()
    for (const entry of raw.focusAreas) {
      if (typeof entry !== 'string') continue
      const upperArea = entry.trim().toUpperCase()
      if (!ALLOWED_FOCUS_AREAS.has(upperArea) || seen.has(upperArea)) continue
      seen.add(upperArea)
      focusAreas.push(upperArea)
      if (focusAreas.length >= MAX_FOCUS_AREAS) break
    }
  }

  let reportStyle = DEFAULT_STUDENT_PREFERENCES.reportStyle
  if (typeof raw.reportStyle === 'string') {
    const upperStyle = raw.reportStyle.trim().toUpperCase()
    if (ALLOWED_REPORT_STYLES.has(upperStyle)) {
      reportStyle = upperStyle
    }
  }

  return {
    targetExamDate,
    dailyMinutes,
    studyPace,
    focusAreas,
    reportStyle,
  }
}

export function isDefaultStudentPreferences(prefs, todayStr) {
  const clean = sanitizeStudentPreferences(prefs, todayStr)
  return (
    !clean.targetExamDate
    && clean.dailyMinutes === DEFAULT_STUDENT_PREFERENCES.dailyMinutes
    && !clean.studyPace
    && clean.focusAreas.length === 0
    && clean.reportStyle === DEFAULT_STUDENT_PREFERENCES.reportStyle
  )
}

export function loadStudentPreferences(userKey, todayStr) {
  try {
    const raw = globalThis.localStorage?.getItem(storageKeyForUser(userKey))
    if (!raw) return cloneDefaults()
    const parsed = JSON.parse(raw)
    return sanitizeStudentPreferences(parsed, todayStr)
  } catch {
    return cloneDefaults()
  }
}

export function saveStudentPreferences(userKey, prefs, todayStr) {
  const sanitized = sanitizeStudentPreferences(prefs, todayStr)
  try {
    globalThis.localStorage?.setItem(storageKeyForUser(userKey), JSON.stringify(sanitized))
  } catch {
    // Ignore storage quota or privacy-mode errors safely.
  }
  return sanitized
}

export function resetStudentPreferences(userKey) {
  try {
    globalThis.localStorage?.removeItem(storageKeyForUser(userKey))
  } catch {
    // Ignore storage errors safely.
  }
  return cloneDefaults()
}

export function buildPreferencesPayload(prefs, todayStr) {
  const clean = sanitizeStudentPreferences(prefs, todayStr)
  if (isDefaultStudentPreferences(clean, todayStr)) {
    return undefined
  }
  const payload = {}
  if (clean.targetExamDate) payload.targetExamDate = clean.targetExamDate
  if (clean.dailyMinutes) payload.dailyMinutes = clean.dailyMinutes
  if (clean.studyPace) payload.studyPace = clean.studyPace
  if (clean.focusAreas.length > 0) payload.focusAreas = [...clean.focusAreas]
  if (clean.reportStyle) payload.reportStyle = clean.reportStyle
  return Object.keys(payload).length > 0 ? payload : undefined
}

export function formatStudentPreferencesSubtitle(prefs, todayStr) {
  const clean = sanitizeStudentPreferences(prefs, todayStr)
  const parts = [`每日 ${clean.dailyMinutes} 分钟`]
  if (clean.studyPace && STUDY_PACE_LABELS[clean.studyPace]) {
    parts.push(STUDY_PACE_LABELS[clean.studyPace])
  }
  if (clean.targetExamDate) {
    const days = diffCalendarDays(resolveTodayString(todayStr), clean.targetExamDate)
    if (days !== null && days >= 0) {
      parts.push(days === 0 ? '今日考试' : `距考 ${days} 天`)
    }
  }
  const styleLabel = REPORT_STYLE_LABELS[clean.reportStyle]
  if (
    styleLabel
    && (clean.reportStyle !== DEFAULT_STUDENT_PREFERENCES.reportStyle || (!clean.studyPace && !clean.targetExamDate))
  ) {
    parts.push(styleLabel)
  }
  return parts.join(' · ')
}

export function formatPlanBudgetSubtitle(planBudget) {
  if (!planBudget || typeof planBudget !== 'object' || Array.isArray(planBudget)) {
    return ''
  }
  const parts = []
  const dailyMinutes = Number(planBudget.dailyMinutes)
  if (Number.isFinite(dailyMinutes) && dailyMinutes > 0) {
    parts.push(`每日 ${Math.round(dailyMinutes)} 分钟`)
  }
  const paceKey = typeof planBudget.effectivePace === 'string' ? planBudget.effectivePace.trim().toUpperCase() : ''
  if (paceKey && STUDY_PACE_LABELS[paceKey]) {
    parts.push(STUDY_PACE_LABELS[paceKey])
  }
  if (planBudget.daysToExam !== null && planBudget.daysToExam !== undefined && planBudget.daysToExam !== '') {
    const days = Number(planBudget.daysToExam)
    if (Number.isFinite(days) && days >= 0) {
      parts.push(days === 0 ? '今日考试' : `距考 ${Math.round(days)} 天`)
    }
  }
  return parts.join(' · ')
}

function firstText(...values) {
  const value = values.find((item) => typeof item === 'string' && item.trim())
  return value ? value.trim() : ''
}

function toNumberOrNull(value) {
  if (typeof value === 'number') {
    return Number.isFinite(value) ? value : null
  }
  if (typeof value !== 'string') return null
  const normalized = value.trim()
  if (!normalized) return null
  const number = Number(normalized)
  return Number.isFinite(number) ? number : null
}

function listLength(value) {
  return Array.isArray(value) ? value.length : 0
}

function identityValue(value) {
  if (typeof value === 'number' && Number.isFinite(value)) return String(value)
  if (typeof value === 'string' && value.trim()) return value.trim()
  return ''
}

function buildStudentIdentityKey(user) {
  const stableId = identityValue(user?.id) || identityValue(user?.userId)
  if (stableId) return `id:${stableId}`

  const username = firstText(user?.username)
  return username ? `username:${username}` : null
}

export function buildHomePersona(input = {}) {
  const { token, user, enrollment, wrongBook, latestExam } = input || {}
  const hasToken = Boolean(token)
  const isStudent = hasToken && user?.roleCode === 'STUDENT'
  const enrolled = isStudent ? Boolean(enrollment?.enrolled) : null
  const enrollmentNames = [enrollment?.schoolName, enrollment?.coachName]
    .filter((value) => typeof value === 'string' && value.trim())
    .map((value) => value.trim())

  return {
    kind: isStudent ? 'STUDENT' : hasToken ? 'OTHER' : 'GUEST',
    identityKey: isStudent ? buildStudentIdentityKey(user) : null,
    displayName: isStudent
      ? firstText(user?.nickname, user?.username) || '学员'
      : hasToken
        ? firstText(user?.nickname, user?.username) || '用户'
        : '游客',
    learningStage: isStudent ? toNumberOrNull(user?.learningStage) || 1 : null,
    wrongCount: isStudent ? toNumberOrNull(wrongBook?.total) ?? 0 : null,
    latestScore: isStudent ? toNumberOrNull(latestExam?.score) : null,
    latestExamSubject: isStudent ? toNumberOrNull(latestExam?.subject) : null,
    enrollmentLabel: isStudent
      ? enrolled
        ? enrollmentNames.join(' · ') || '已报名驾校'
        : '尚未报名驾校'
      : null,
    enrolled,
    reviewSubmitted: isStudent
      ? Boolean(enrollment?.reviewSubmitted || enrollment?.reviewed || user?.reviewSubmitted)
      : false,
  }
}

export function buildPublicStats(input = {}) {
  const { schools = [], coachRank = [], reviews = [] } = input || {}
  return {
    schools: listLength(schools),
    coaches: listLength(coachRank),
    reviews: listLength(reviews),
  }
}

export function normalizeRankings(input = {}) {
  const { value, error } = input || {}
  return {
    items: Array.isArray(value) ? value : [],
    loading: false,
    error: error?.message || null,
  }
}

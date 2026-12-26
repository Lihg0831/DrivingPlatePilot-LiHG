import { formatAggregateCategory, formatAggregateValue } from '@/utils/labelMaps'

const VALID_LEVELS = new Set(['GOOD', 'ATTENTION', 'WARNING', 'NO_DATA'])
const MAX_PLAIN_ACTIONS = 3
const MAX_QUICK_ACTIONS = 3
export const ALLOWED_ACTION_PATHS = new Set([
  '/app/wrong-book',
  '/app/mock-exam',
  '/app/mock-records',
  '/app/exam-reg',
  '/app/appointments',
  '/app/my-students',
  '/app/trainings',
  '/app/users',
  '/app/enrollments',
  '/app/dashboard',
])
export const ALLOWED_ACTION_QUERY_KEYS = new Set(['subject', 'chapter', 'mode', 'status', 'keyword', 'count'])
const VALID_REMIND_TARGET_TYPES = new Set(['STUDENT', 'COACH'])
const AGENT_TYPE_TO_ROLE = {
  STUDENT_DRIVING: 'STUDENT',
  COACH_TEACHING: 'COACH',
  SCHOOL_OPERATION: 'SCHOOL',
  ADMIN_GOVERNANCE: 'ADMIN',
}
const GRAPH_ID_TO_ROLE = {
  student_driving_graph: 'STUDENT',
  coach_teaching_graph: 'COACH',
  school_operation_graph: 'SCHOOL',
  admin_governance_graph: 'ADMIN',
}

function asObject(value) {
  return value && typeof value === 'object' && !Array.isArray(value) ? value : null
}

function finiteNumberOrNull(value) {
  if (typeof value === 'number' && Number.isFinite(value)) return value
  if (typeof value === 'string' && value.trim() !== '') {
    const parsed = Number(value)
    return Number.isFinite(parsed) ? parsed : null
  }
  return null
}

function formatBoundedDecimal(num) {
  if (num === null || !Number.isFinite(num)) return '—'
  if (Number.isInteger(num)) return String(num)
  return String(Number(num.toFixed(2)))
}

function rawNumberString(value) {
  return formatBoundedDecimal(finiteNumberOrNull(value))
}

function normalizeMetricCardValue(value) {
  if (value === null || value === undefined) return '—'
  if (typeof value === 'number') return formatBoundedDecimal(value)
  const text = String(value).trim()
  if (!text) return '—'
  const longDecimalMatch = /^([+-]?\d+\.\d{3,})(%?)$/.exec(text)
  if (longDecimalMatch) {
    const parsed = Number(longDecimalMatch[1])
    if (Number.isFinite(parsed)) return `${formatBoundedDecimal(parsed)}${longDecimalMatch[2]}`
  }
  return text
}

function cleanString(value) {
  return typeof value === 'string' ? value.trim() : ''
}

export function normalizeActionRoute(raw) {
  const obj = asObject(raw)
  if (!obj) return null
  const path = cleanString(obj.path)
  if (!ALLOWED_ACTION_PATHS.has(path)) return null

  const rawQuery = asObject(obj.query) || {}
  const query = {}
  for (const key of Object.keys(rawQuery).sort()) {
    const cleanKey = cleanString(key)
    if (!ALLOWED_ACTION_QUERY_KEYS.has(cleanKey)) continue
    const val = rawQuery[key]
    if (typeof val !== 'string' && typeof val !== 'number') continue
    if (typeof val === 'number' && !Number.isFinite(val)) continue
    const cleanVal = String(val).trim()
    if (!cleanVal) continue
    query[cleanKey] = cleanVal
  }

  return {
    path,
    query,
    label: cleanString(obj.label),
  }
}

export function normalizeRemindTarget(raw) {
  const obj = asObject(raw)
  if (!obj) return null
  const targetType = cleanString(obj.targetType).toUpperCase()
  const targetId = finiteNumberOrNull(obj.targetId)
  if (!VALID_REMIND_TARGET_TYPES.has(targetType) || targetId === null || targetId <= 0) return null
  return {
    targetType,
    targetId: Math.floor(targetId),
    targetName: cleanString(obj.targetName),
    ruleCode: cleanString(obj.ruleCode),
    defaultTitle: cleanString(obj.defaultTitle),
    defaultContent: cleanString(obj.defaultContent),
  }
}

function uniqueStrings(list, limit = MAX_PLAIN_ACTIONS) {
  if (!Array.isArray(list)) return []
  const seen = new Set()
  const out = []
  for (const item of list) {
    const text = typeof item === 'string'
      ? item.trim()
      : (item && typeof item === 'object' ? cleanString(item.text || item.recommendation) : '')
    if (!text || seen.has(text)) continue
    seen.add(text)
    out.push(text)
    if (out.length >= limit) break
  }
  return out
}

function hasValidDashboard(raw) {
  const obj = asObject(raw)
  if (!obj) return false
  const hasBadge = Boolean(asObject(obj.statusBadge))
  const hasCards = Array.isArray(obj.metricCards) && obj.metricCards.length > 0
  return hasBadge || hasCards
}

function normalizeBackendDashboard(raw) {
  const badgeObj = asObject(raw.statusBadge) || {}
  const rawLevel = cleanString(badgeObj.level).toUpperCase()
  const level = VALID_LEVELS.has(rawLevel) ? rawLevel : 'ATTENTION'

  const statusBadge = {
    level,
    label: cleanString(badgeObj.label),
    headline: cleanString(badgeObj.headline),
  }

  const metricCards = Array.isArray(raw.metricCards)
    ? raw.metricCards
      .filter((item) => Boolean(asObject(item)))
      .map((item, idx) => ({
        key: item.key ? String(item.key) : `card-${idx}`,
        label: cleanString(item.label),
        value: normalizeMetricCardValue(item.value),
        unit: cleanString(item.unit),
        tone: cleanString(item.tone) || 'neutral',
        hint: cleanString(item.hint),
      }))
      .filter((item) => item.label)
    : []

  const chartSeries = Array.isArray(raw.chartSeries)
    ? raw.chartSeries
      .filter((series) => Boolean(asObject(series)))
      .map((series) => {
        const refVal = finiteNumberOrNull(series.referenceValue)
        const refLabel = cleanString(series.referenceLabel)
        return {
          type: cleanString(series.type) || 'horizontal-bar',
          title: cleanString(series.title),
          items: Array.isArray(series.items)
            ? series.items
              .filter((entry) => Boolean(asObject(entry)))
              .map((entry) => ({
                label: cleanString(entry.label),
                value: entry.value,
                unit: cleanString(entry.unit),
                ...(entry.ratio !== undefined ? { ratio: entry.ratio } : {}),
                tone: cleanString(entry.tone) || 'info',
              }))
              .filter((entry) => entry.label)
            : [],
          ...(refVal !== null ? { referenceValue: refVal } : {}),
          ...(refLabel ? { referenceLabel: refLabel } : {}),
        }
      })
    : []

  const highlights = Array.isArray(raw.highlights)
    ? raw.highlights
      .filter((item) => Boolean(asObject(item)))
      .map((item) => {
        const actionRoute = normalizeActionRoute(item.actionRoute)
        const remindTarget = normalizeRemindTarget(item.remindTarget)
        return {
          title: cleanString(item.title),
          level: cleanString(item.level).toUpperCase() || 'MEDIUM',
          levelLabel: cleanString(item.levelLabel),
          reason: cleanString(item.reason),
          action: cleanString(item.action),
          ...(actionRoute ? { actionRoute } : {}),
          ...(remindTarget ? { remindTarget } : {}),
        }
      })
      .filter((item) => item.title)
    : []

  const plainActions = uniqueStrings(raw.plainActions, MAX_PLAIN_ACTIONS)

  const quickActions = []
  if (Array.isArray(raw.quickActions)) {
    const seenRoutes = new Set()
    for (const entry of raw.quickActions) {
      const safe = normalizeActionRoute(entry)
      if (!safe) continue
      const dedupKey = `${safe.path}?${JSON.stringify(safe.query)}`
      if (seenRoutes.has(dedupKey)) continue
      seenRoutes.add(dedupKey)
      quickActions.push(safe)
      if (quickActions.length >= MAX_QUICK_ACTIONS) break
    }
  }

  return {
    statusBadge,
    metricCards,
    chartSeries,
    highlights,
    plainActions,
    quickActions,
  }
}

function studentScoreTone(avg) {
  if (avg === null) return 'neutral'
  if (avg >= 90) return 'good'
  if (avg >= 75) return 'warning'
  return 'danger'
}

function studentPassTone(rate) {
  if (rate === null) return 'neutral'
  if (rate >= 80) return 'good'
  if (rate >= 60) return 'warning'
  return 'danger'
}

function studentWrongTone(count) {
  if (count === null) return 'neutral'
  if (count === 0) return 'good'
  if (count <= 15) return 'warning'
  return 'danger'
}

function buildFailedDashboard(source) {
  return {
    statusBadge: {
      level: 'WARNING',
      label: '分析未完成',
      headline: cleanString(source?.errorMessage) || cleanString(source?.summary) || '本次分析未能完成',
    },
    metricCards: [],
    chartSeries: [],
    highlights: [],
    plainActions: ['请稍后重试或调整统计范围后重新分析'],
    quickActions: [],
  }
}

export function hasAgentReportPayload(payload, { ignoreSummary = false } = {}) {
  const obj = asObject(payload)
  if (!obj) return false
  if (hasValidDashboard(obj.dashboard)) return true
  if (cleanString(obj.delivery)) return true
  if (cleanString(obj.advice)) return true
  if (!ignoreSummary && cleanString(obj.summary)) return true

  const resultState = cleanString(obj.resultState).toUpperCase()
  if (['ANALYZED', 'NO_DATA', 'PARTIAL', 'OK'].includes(resultState)) return true

  const situation = asObject(obj.situation)
  if (situation && Object.keys(situation).length > 0) return true
  if (Array.isArray(obj.priorities) && obj.priorities.length > 0) return true

  const facts = asObject(obj.facts)
  if (facts && Object.values(facts).some((v) => (Array.isArray(v) ? v.length > 0 : Boolean(v)))) {
    return true
  }
  if (Array.isArray(obj.actions) && obj.actions.length > 0) return true
  if (Array.isArray(obj.recommendations) && obj.recommendations.length > 0) return true

  const hasStudentMetrics = finiteNumberOrNull(obj.examCount) !== null
    || finiteNumberOrNull(obj.averageScore) !== null
    || finiteNumberOrNull(obj.latestScore) !== null
    || finiteNumberOrNull(obj.passRate) !== null
    || finiteNumberOrNull(obj.wrongQuestionCount) !== null
    || (Array.isArray(obj.weakChapters) && obj.weakChapters.length > 0)
    || Boolean(cleanString(obj.trend))
  return hasStudentMetrics
}

function buildStudentDashboard(safeResult) {
  if (hasValidDashboard(safeResult.dashboard)) {
    return normalizeBackendDashboard(safeResult.dashboard)
  }

  const runStatus = cleanString(safeResult.status).toUpperCase()
  const resultState = cleanString(safeResult.resultState).toUpperCase()
  if ((runStatus === 'FAILED' || resultState === 'FAILED') && !hasAgentReportPayload(safeResult, { ignoreSummary: true })) {
    return buildFailedDashboard(safeResult)
  }

  const subjectLabel = Number(safeResult.subject) === 4 ? '科目四' : '科目一'
  const examCount = finiteNumberOrNull(safeResult.examCount)
  const averageScore = finiteNumberOrNull(safeResult.averageScore)
  const latestScore = finiteNumberOrNull(safeResult.latestScore)
  const passRate = finiteNumberOrNull(safeResult.passRate)
  const wrongQuestionCount = finiteNumberOrNull(safeResult.wrongQuestionCount)
  const trend = cleanString(safeResult.trend)
  const rawWeakChapters = Array.isArray(safeResult.weakChapters) ? safeResult.weakChapters : []
  const weakChapterNames = rawWeakChapters
    .map((entry) => (typeof entry === 'string' ? entry.trim() : cleanString(entry?.chapter || entry?.label || entry?.name)))
    .filter(Boolean)

  const hasRecords = (examCount !== null && examCount > 0)
    || (wrongQuestionCount !== null && wrongQuestionCount > 0)
    || weakChapterNames.length > 0

  if (!hasRecords) {
    return {
      statusBadge: {
        level: 'NO_DATA',
        label: '暂无练习记录',
        headline: cleanString(safeResult.summary) || `${subjectLabel}暂无足够模拟与错题记录，建议先完成 1 次全真模拟`,
      },
      metricCards: [
        { key: 'exam_count', label: '模拟次数', value: rawNumberString(examCount ?? 0), unit: '次', tone: 'neutral', hint: '完成模拟后即可生成成绩趋势' },
        { key: 'avg_score', label: '平均分', value: '—', unit: '', tone: 'neutral', hint: '暂无成绩记录' },
        { key: 'pass_rate', label: '通过率', value: '—', unit: '', tone: 'neutral', hint: '暂无通过率统计' },
        { key: 'wrong_count', label: '错题数', value: rawNumberString(wrongQuestionCount ?? 0), unit: '道', tone: 'neutral', hint: '刷题后自动汇总薄弱点' },
      ],
      chartSeries: [],
      highlights: [],
      plainActions: [
        `先完成 1 套${subjectLabel}全真模拟，建立当前水平基准`,
        '模拟结束后及时回看错题解析，标记易混淆知识点',
      ],
      quickActions: [],
    }
  }

  let level = 'ATTENTION'
  let label = '需针对性巩固'
  if (averageScore !== null && averageScore >= 90 && (passRate === null || passRate >= 80)) {
    level = 'GOOD'
    label = '备考状态良好'
  } else if (averageScore !== null && averageScore < 75) {
    level = 'WARNING'
    label = '需尽快补强基础'
  }

  const headlineParts = []
  if (averageScore !== null) {
    headlineParts.push(`${subjectLabel}平均分 ${averageScore} 分`)
  } else {
    headlineParts.push(`${subjectLabel}已完成 ${examCount ?? 0} 次模拟`)
  }
  if (weakChapterNames.length > 0) {
    headlineParts.push(`优先巩固${weakChapterNames.slice(0, 2).join('、')}`)
  } else if (wrongQuestionCount !== null && wrongQuestionCount > 0) {
    headlineParts.push(`累计错题 ${wrongQuestionCount} 道`)
  }

  const metricCards = [
    {
      key: 'exam_count',
      label: '模拟次数',
      value: rawNumberString(examCount),
      unit: examCount !== null ? '次' : '',
      tone: 'info',
      hint: trend ? `走势：${trend}` : '',
    },
    {
      key: 'avg_score',
      label: '平均分',
      value: rawNumberString(averageScore),
      unit: averageScore !== null ? '分' : '',
      tone: studentScoreTone(averageScore),
      hint: latestScore !== null ? `最近一次 ${latestScore} 分` : '',
    },
    {
      key: 'pass_rate',
      label: '通过率',
      value: rawNumberString(passRate),
      unit: passRate !== null ? '%' : '',
      tone: studentPassTone(passRate),
      hint: '',
    },
    {
      key: 'wrong_count',
      label: '错题数',
      value: rawNumberString(wrongQuestionCount),
      unit: wrongQuestionCount !== null ? '道' : '',
      tone: studentWrongTone(wrongQuestionCount),
      hint: weakChapterNames.length ? `涉及 ${weakChapterNames.length} 个薄弱章节` : '',
    },
  ]

  // Only render numeric bar chart if legacy weakChapters carry genuine counts; never fabricate counts
  const countedChapters = rawWeakChapters
    .filter((entry) => asObject(entry) && finiteNumberOrNull(entry.wrongCount ?? entry.count ?? entry.value) !== null)
    .map((entry) => ({
      label: cleanString(entry.chapter || entry.label || entry.name),
      value: finiteNumberOrNull(entry.wrongCount ?? entry.count ?? entry.value),
      unit: '题',
      tone: 'warning',
    }))
    .filter((item) => item.label)

  const chartSeries = countedChapters.length > 0
    ? [{ type: 'horizontal-bar', title: '错题集中章节', items: countedChapters.slice(0, 6) }]
    : []

  const highlights = weakChapterNames.map((chapter, index) => ({
    title: chapter,
    level: index === 0 ? 'HIGH' : 'MEDIUM',
    levelLabel: index === 0 ? '优先巩固' : '薄弱章节',
    reason: '近期练习中错题较为集中',
    action: `先专项刷完「${chapter}」相关错题`,
  }))

  const fallbackActions = []
  if (weakChapterNames.length > 0) {
    fallbackActions.push(`优先重做「${weakChapterNames.slice(0, 2).join('、')}」薄弱章节错题`)
  }
  if (wrongQuestionCount !== null && wrongQuestionCount > 0) {
    fallbackActions.push(`集中清理当前 ${wrongQuestionCount} 道错题并复盘易错原因`)
  }
  fallbackActions.push(`完成后再做 1 套${subjectLabel}全真模拟检验提升效果`)

  const plainActions = uniqueStrings(
    Array.isArray(safeResult.actions) && safeResult.actions.length ? safeResult.actions : fallbackActions,
    MAX_PLAIN_ACTIONS,
  )

  return {
    statusBadge: {
      level,
      label,
      headline: headlineParts.join('，'),
    },
    metricCards,
    chartSeries,
    highlights,
    plainActions,
    quickActions: [],
  }
}

function mapSituationStatus(status, priorities) {
  const upper = cleanString(status).toUpperCase()
  if (upper === 'HEALTHY') return { level: 'GOOD', label: '状态良好' }
  if (upper === 'ATTENTION') return { level: 'ATTENTION', label: '需关注' }
  if (upper === 'RISK') return { level: 'WARNING', label: '需尽快处理' }
  if (upper === 'NO_DATA') return { level: 'NO_DATA', label: '暂无数据' }

  const hasHigh = priorities.some((item) => cleanString(item.priority).toUpperCase() === 'HIGH')
  if (hasHigh) return { level: 'WARNING', label: '需尽快处理' }
  if (priorities.length > 0) return { level: 'ATTENTION', label: '需关注' }
  return { level: 'GOOD', label: '状态良好' }
}

function mapPriorityToHighlight(item, index) {
  const title = cleanString(item.displayName || item.name) || `关注事项 ${index + 1}`
  const rawPriority = cleanString(item.priority).toUpperCase()
  const level = ['HIGH', 'MEDIUM', 'LOW'].includes(rawPriority) ? rawPriority : 'MEDIUM'
  const levelLabelMap = { HIGH: '重点关注', MEDIUM: '建议关注', LOW: '常规跟进' }
  const firstEvidence = Array.isArray(item.evidence)
    ? cleanString(item.evidence.find((e) => typeof e === 'string' && e.trim()))
    : ''
  const reason = firstEvidence || cleanString(item.basis || item.evidence)
  const action = cleanString(item.recommendation || item.suggestion)
  return {
    title,
    level,
    levelLabel: levelLabelMap[level],
    reason,
    action,
  }
}

function buildRoleDashboard(safeResult, roleCode = '') {
  if (hasValidDashboard(safeResult.dashboard)) {
    return normalizeBackendDashboard(safeResult.dashboard)
  }

  const normalizedRole = cleanString(roleCode).toUpperCase()
  const runStatus = cleanString(safeResult.status).toUpperCase()
  const resultState = cleanString(safeResult.resultState).toUpperCase()
  const situation = asObject(safeResult.situation)
  const facts = asObject(safeResult.facts) || {}
  const priorities = Array.isArray(safeResult.priorities)
    ? safeResult.priorities.filter((item) => Boolean(asObject(item)))
    : []

  const isNoData = resultState === 'NO_DATA'
    || runStatus === 'NO_DATA'
    || cleanString(situation?.status).toUpperCase() === 'NO_DATA'

  if (isNoData) {
    const headline = cleanString(situation?.headline) || cleanString(safeResult.summary) || '当前范围暂无可分析记录'
    const noDataActions = uniqueStrings(
      situation?.nextActions?.length ? situation.nextActions : safeResult.actions,
      MAX_PLAIN_ACTIONS,
    )
    return {
      statusBadge: {
        level: 'NO_DATA',
        label: '暂无数据',
        headline,
      },
      metricCards: [],
      chartSeries: [],
      highlights: [],
      plainActions: noDataActions.length ? noDataActions : ['补充近期业务记录或调整统计周期后重新查看'],
      quickActions: [],
    }
  }

  if ((runStatus === 'FAILED' || resultState === 'FAILED') && !hasAgentReportPayload(safeResult, { ignoreSummary: true })) {
    return buildFailedDashboard(safeResult)
  }

  const badgeBase = mapSituationStatus(situation?.status, priorities)
  const defaultHeadlines = {
    COACH: '已整理近期带教学员状态与重点跟进名单',
    SCHOOL: '已整理近期驾校经营与教练带教情况',
    ADMIN: '已整理近期平台经营与数据运行概览',
  }
  const headline = cleanString(situation?.headline)
    || cleanString(safeResult.summary)
    || defaultHeadlines[normalizedRole]
    || '已整理当前范围的重点业务概览'

  const studentRisks = Array.isArray(facts.studentRisks) ? facts.studentRisks : []
  const coachLoads = Array.isArray(facts.coachLoads) ? facts.coachLoads : []
  const coachReviews = Array.isArray(facts.coachReviews) ? facts.coachReviews : []
  const theoryPractice = Array.isArray(facts.theoryPractice) ? facts.theoryPractice : []
  const aggregates = Array.isArray(facts.aggregates) ? facts.aggregates : []

  const highCount = priorities.filter((p) => cleanString(p.priority).toUpperCase() === 'HIGH').length
  const mediumCount = priorities.filter((p) => cleanString(p.priority).toUpperCase() === 'MEDIUM').length
  const lowCount = priorities.filter((p) => cleanString(p.priority).toUpperCase() === 'LOW').length

  const metricCards = []
  const chartSeries = []

  if (normalizedRole === 'COACH') {
    if (studentRisks.length > 0) {
      metricCards.push({
        key: 'student_risks',
        label: '名下跟进学员',
        value: String(studentRisks.length),
        unit: '人',
        tone: 'info',
        hint: '当前统计周期记录',
      })
    }
    metricCards.push({
      key: 'high_priority',
      label: '重点关注学员',
      value: String(highCount),
      unit: '人',
      tone: highCount > 0 ? 'danger' : 'good',
      hint: highCount > 0 ? '建议优先联系安排补训' : '暂无高风险学员',
    })
    if (theoryPractice.length > 0) {
      metricCards.push({
        key: 'theory_practice',
        label: '理论练习记录',
        value: String(theoryPractice.length),
        unit: '条',
        tone: 'info',
        hint: '',
      })
    }
    if (highCount + mediumCount + lowCount > 0) {
      chartSeries.push({
        type: 'risk-segment',
        title: '学员风险分布',
        items: [
          { label: '高风险', value: highCount, unit: '人', tone: 'danger' },
          { label: '需关注', value: mediumCount, unit: '人', tone: 'warning' },
          { label: '常规跟进', value: lowCount, unit: '人', tone: 'good' },
        ],
      })
    }
  } else if (normalizedRole === 'SCHOOL') {
    if (coachLoads.length > 0) {
      metricCards.push({
        key: 'coach_count',
        label: '在岗教练',
        value: String(coachLoads.length),
        unit: '位',
        tone: 'info',
        hint: '',
      })
    }
    if (studentRisks.length > 0) {
      metricCards.push({
        key: 'risk_students',
        label: '进度关注学员',
        value: String(studentRisks.length),
        unit: '人',
        tone: 'warning',
        hint: '',
      })
    }
    if (coachReviews.length > 0) {
      metricCards.push({
        key: 'coach_reviews',
        label: '教练评价记录',
        value: String(coachReviews.length),
        unit: '条',
        tone: 'info',
        hint: '',
      })
    }
    metricCards.push({
      key: 'pending_priorities',
      label: '待跟进事项',
      value: String(priorities.length),
      unit: '项',
      tone: highCount > 0 ? 'danger' : (priorities.length > 0 ? 'warning' : 'good'),
      hint: highCount > 0 ? `其中重点关注 ${highCount} 项` : '',
    })

    const loadBars = coachLoads
      .map((row) => ({
        label: cleanString(row?.displayName),
        value: finiteNumberOrNull(row?.studentCount),
        unit: '人',
        tone: 'info',
      }))
      .filter((item) => item.label && item.value !== null)
      .slice(0, 6)
    if (loadBars.length > 0) {
      chartSeries.push({
        type: 'horizontal-bar',
        title: '教练带教学员分布',
        items: loadBars,
      })
    }
  } else {
    if (aggregates.length > 0) {
      metricCards.push({
        key: 'aggregate_items',
        label: '统计指标项',
        value: String(aggregates.length),
        unit: '项',
        tone: 'info',
        hint: '',
      })
    }
    metricCards.push({
      key: 'priority_items',
      label: '待处理事项',
      value: String(priorities.length),
      unit: '项',
      tone: highCount > 0 ? 'danger' : (priorities.length > 0 ? 'warning' : 'good'),
      hint: highCount > 0 ? `重点事项 ${highCount} 项` : '',
    })

    const aggBars = aggregates
      .map((row) => {
        const categoryLabel = formatAggregateCategory(row?.category)
        if (!categoryLabel) return null
        const valueNum = finiteNumberOrNull(row?.count)
        if (valueNum === null) return null
        const valText = formatAggregateValue(row?.category, row?.value)
        return {
          label: valText ? `${categoryLabel}·${valText}` : categoryLabel,
          value: valueNum,
          unit: '条',
          tone: 'info',
        }
      })
      .filter(Boolean)
      .slice(0, 6)
    if (aggBars.length > 0) {
      chartSeries.push({
        type: 'horizontal-bar',
        title: '重点业务分布',
        items: aggBars,
      })
    }
  }

  const highlights = priorities.map(mapPriorityToHighlight)

  const topLevelActions = uniqueStrings(safeResult.actions, MAX_PLAIN_ACTIONS)
  const situationActions = uniqueStrings(situation?.nextActions, MAX_PLAIN_ACTIONS)
  const legacyRecs = uniqueStrings(safeResult.recommendations, MAX_PLAIN_ACTIONS)
  const plainActions = topLevelActions.length
    ? topLevelActions
    : (situationActions.length ? situationActions : legacyRecs)

  return {
    statusBadge: {
      level: badgeBase.level,
      label: badgeBase.label,
      headline,
    },
    metricCards,
    chartSeries,
    highlights,
    plainActions,
    quickActions: [],
  }
}

function unwrapRunDetail(raw) {
  const obj = asObject(raw)
  if (!obj) return { payload: {}, envelope: null }
  const isEnvelope = Object.prototype.hasOwnProperty.call(obj, 'result')
    && (Boolean(cleanString(obj.agentType)) || Boolean(cleanString(obj.status)) || obj.id !== undefined)
  if (!isEnvelope) {
    return { payload: obj, envelope: null }
  }
  const inner = asObject(obj.result)
  if (!inner || Object.keys(inner).length === 0) {
    return { payload: null, envelope: obj }
  }
  const merged = { ...inner }
  const copyKeys = ['dashboard', 'delivery', 'graphId', 'summary', 'errorMessage', 'status', 'agentType', 'scopeLabel', 'dataAsOf', 'generatedAt', 'subject', 'windowDays']
  for (const key of copyKeys) {
    if (merged[key] === undefined && obj[key] !== undefined && obj[key] !== null) {
      merged[key] = obj[key]
    }
  }
  if (obj.degraded === true && merged.degraded === undefined) {
    merged.degraded = true
  }
  return { payload: merged, envelope: obj }
}

function inferRoleCode(payload, envelope, explicitRole) {
  const normalizedExplicit = cleanString(explicitRole).toUpperCase()
  if (normalizedExplicit) return normalizedExplicit

  const agentType = cleanString(envelope?.agentType || payload?.agentType).toUpperCase()
  if (AGENT_TYPE_TO_ROLE[agentType]) return AGENT_TYPE_TO_ROLE[agentType]

  const graphId = cleanString(envelope?.graphId || payload?.graphId)
  if (GRAPH_ID_TO_ROLE[graphId]) return GRAPH_ID_TO_ROLE[graphId]

  if (payload && (
    payload.subject !== undefined
    || payload.examCount !== undefined
    || payload.wrongQuestionCount !== undefined
    || Array.isArray(payload.weakChapters)
  )) {
    return 'STUDENT'
  }
  return ''
}

function buildEmptyEnvelopeDashboard(envelope, resolvedRole) {
  const status = cleanString(envelope?.status).toUpperCase()
  if (status === 'FAILED') {
    return buildFailedDashboard(envelope)
  }
  if (status === 'NO_DATA') {
    return {
      statusBadge: {
        level: 'NO_DATA',
        label: '暂无数据',
        headline: cleanString(envelope.summary) || '当前范围暂无可分析记录',
      },
      metricCards: [],
      chartSeries: [],
      highlights: [],
      plainActions: ['补充近期业务记录或调整统计周期后重新查看'],
      quickActions: [],
    }
  }
  const isDegraded = Boolean(envelope?.degraded) || status === 'DEGRADED'
  const defaultHeadline = resolvedRole === 'STUDENT' ? '已加载历史练习建议' : '已加载历史分析记录'
  return {
    statusBadge: {
      level: isDegraded ? 'ATTENTION' : 'GOOD',
      label: isDegraded ? '部分数据完成' : '历史概览',
      headline: cleanString(envelope?.summary) || defaultHeadline,
    },
    metricCards: [],
    chartSeries: [],
    highlights: [],
    plainActions: [],
    quickActions: [],
  }
}

/**
 * Unified BusinessDashboardView normalizer across all 4 roles (T6-7):
 * - Stage 4+ payloads carrying `dashboard`
 * - Legacy DrivingAgentResponse (STUDENT)
 * - Legacy RoleAgentAnalysisResponse (COACH / SCHOOL / ADMIN)
 * - AiAgentRunDetail history rows
 */
export function toAgentDashboardView(result, roleCode = '') {
  const { payload, envelope } = unwrapRunDetail(result)
  const resolvedRole = inferRoleCode(payload, envelope, roleCode)

  if (payload === null) {
    return buildEmptyEnvelopeDashboard(envelope, resolvedRole)
  }
  if (hasValidDashboard(payload.dashboard)) {
    return normalizeBackendDashboard(payload.dashboard)
  }
  if (resolvedRole === 'STUDENT') {
    return buildStudentDashboard(payload)
  }
  return buildRoleDashboard(payload, resolvedRole)
}

export function resolveStudentDashboard(result) {
  return toAgentDashboardView(result, 'STUDENT')
}

export function resolveRoleDashboard(result, roleCode = '') {
  return toAgentDashboardView(result, roleCode)
}

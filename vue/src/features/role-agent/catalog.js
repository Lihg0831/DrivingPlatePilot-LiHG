export const ALLOWED_PERIOD_DAYS = Object.freeze([7, 14, 30, 90, 365])

export const CAPABILITIES = deepFreeze({
  STUDENT: {
    hasAnalysisCatalog: false,
    hasSharedDashboard: true,
    hasAdminDiagnostics: false,
  },
  COACH: {
    hasAnalysisCatalog: true,
    hasSharedDashboard: true,
    hasAdminDiagnostics: false,
  },
  SCHOOL: {
    hasAnalysisCatalog: true,
    hasSharedDashboard: true,
    hasAdminDiagnostics: false,
  },
  ADMIN: {
    hasAnalysisCatalog: true,
    hasSharedDashboard: true,
    hasAdminDiagnostics: true,
  },
})

/**
 * 四个角色分析的缺省周期（2026-09-18：全部改为 <strong>365 天</strong>）。
 *
 * 业务原因：演示库的数据长期不更新，最近的记录常落在三个月之前，30 天窗口会把它们全部滤掉，
 * Agent 因此只能输出"当前范围暂无可分析数据"。取满上限（365 = 全部历史）后，
 * 学员/教练/驾校/管理员的 Agent 都能读到真实数据并产出完整报告。
 */
const DEFAULT_PERIOD_DAYS = 365

export const ANALYSES = deepFreeze({
  STUDENT_RISK_REVIEW: { title: '学员风险盘点', defaultPeriodDays: DEFAULT_PERIOD_DAYS },
  TEACHING_PLAN: { title: '近期教学计划', defaultPeriodDays: DEFAULT_PERIOD_DAYS },
  EXAM_READINESS: { title: '考试准备度', defaultPeriodDays: DEFAULT_PERIOD_DAYS },
  OPERATIONS_PULSE: { title: '运营健康盘点', defaultPeriodDays: DEFAULT_PERIOD_DAYS },
  COACH_LOAD_REVIEW: { title: '教练负载分析', defaultPeriodDays: DEFAULT_PERIOD_DAYS },
  STUDENT_PROGRESS_RISK: { title: '学员进度风险', defaultPeriodDays: DEFAULT_PERIOD_DAYS },
  PLATFORM_PULSE: { title: '平台运营总览', defaultPeriodDays: DEFAULT_PERIOD_DAYS },
  DATA_QUALITY_REVIEW: { title: '数据质量检查', defaultPeriodDays: DEFAULT_PERIOD_DAYS },
  AI_GOVERNANCE_REVIEW: { title: 'AI治理检查', defaultPeriodDays: DEFAULT_PERIOD_DAYS },
})

export const WORKSPACES = deepFreeze({
  COACH: {
    agentType: 'COACH_TEACHING',
    defaultAnalysisType: 'STUDENT_RISK_REVIEW',
    scopeLabel: '本人名下且同校的报名学员',
    analyses: ['STUDENT_RISK_REVIEW', 'TEACHING_PLAN', 'EXAM_READINESS'],
  },
  SCHOOL: {
    agentType: 'SCHOOL_OPERATION',
    defaultAnalysisType: 'OPERATIONS_PULSE',
    scopeLabel: '本驾校教练与报名学员',
    analyses: ['OPERATIONS_PULSE', 'COACH_LOAD_REVIEW', 'STUDENT_PROGRESS_RISK'],
  },
  ADMIN: {
    agentType: 'ADMIN_GOVERNANCE',
    defaultAnalysisType: 'PLATFORM_PULSE',
    scopeLabel: '平台聚合数据（不含个人明细）',
    analyses: ['PLATFORM_PULSE', 'DATA_QUALITY_REVIEW', 'AI_GOVERNANCE_REVIEW'],
  },
})

export const ROLE_WORKSPACES = WORKSPACES
export const PERIOD_OPTIONS = ALLOWED_PERIOD_DAYS
export const ANALYSIS_CATALOG = ANALYSES

export function resolveCapabilities(role) {
  return Object.prototype.hasOwnProperty.call(CAPABILITIES, role) ? CAPABILITIES[role] : null
}

export function resolveWorkspace(role) {
  const capabilities = resolveCapabilities(role)
  if (!capabilities?.hasAnalysisCatalog) return null
  return Object.prototype.hasOwnProperty.call(WORKSPACES, role) ? WORKSPACES[role] : null
}

export function parseWorkspaceQuery(role, queryLike) {
  const workspace = resolveWorkspace(role)
  if (!workspace) return null

  const query = toQueryObject(queryLike)
  const requestedAnalysis = primitiveString(readOwnValue(query, 'analysisType'))
  const analysisType = workspace.analyses.includes(requestedAnalysis)
    ? requestedAnalysis
    : workspace.defaultAnalysisType
  const analysis = ANALYSES[analysisType]
  const periodDays = parseAllowedPeriod(readOwnValue(query, 'periodDays')) || analysis.defaultPeriodDays
  const focus = boundFocus(readOwnValue(query, 'focus'))
  const result = { analysisType, periodDays }
  if (focus) result.focus = focus
  return result
}

export const sanitizeWorkspaceQuery = parseWorkspaceQuery
export const parseRoleAgentQuery = parseWorkspaceQuery

export function boundFocus(value) {
  if (typeof value !== 'string') return ''
  const trimmed = value.trim()
  if (!trimmed) return ''
  return Array.from(trimmed).slice(0, 200).join('')
}

function toQueryObject(queryLike) {
  if (!queryLike || typeof queryLike !== 'object' || Array.isArray(queryLike)) return {}
  if (typeof queryLike.entries === 'function') {
    const result = {}
    for (const [key, value] of queryLike.entries()) {
      if (Object.hasOwn(result, key)) {
        result[key] = Array.isArray(result[key]) ? [...result[key], value] : [result[key], value]
      } else {
        result[key] = value
      }
    }
    return result
  }
  return queryLike
}

function primitiveString(value) {
  return typeof value === 'string' ? value : ''
}

function readOwnValue(source, key) {
  return Object.prototype.hasOwnProperty.call(source, key) ? source[key] : undefined
}

function parseAllowedPeriod(value) {
  if (Array.isArray(value) || (value !== null && typeof value === 'object')) return null
  if ((typeof value !== 'string' && typeof value !== 'number') || value === '') return null
  const text = String(value)
  if (!/^(7|14|30|90|365)$/.test(text)) return null
  return Number(text)
}

function deepFreeze(value) {
  if (!value || typeof value !== 'object' || Object.isFrozen(value)) return value
  for (const child of Object.values(value)) deepFreeze(child)
  return Object.freeze(value)
}

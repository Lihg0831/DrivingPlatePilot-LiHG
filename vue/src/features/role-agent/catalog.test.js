import { describe, expect, it, vi } from 'vitest'

const requestPost = vi.hoisted(() => vi.fn())

vi.mock('@/api/request', () => ({
  default: { post: requestPost },
}))

import * as aiApi from '@/api/ai'
import {
  ANALYSES,
  ALLOWED_PERIOD_DAYS,
  CAPABILITIES,
  WORKSPACES,
  parseWorkspaceQuery,
  resolveCapabilities,
  resolveWorkspace,
} from './catalog'
import catalogSource from './catalog.js?raw'

const expectedWorkspaces = {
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
}

describe('role-agent catalog', () => {
  it('defines exactly three immutable, role-owned analyses with fixed history types and defaults', () => {
    expect(ALLOWED_PERIOD_DAYS).toEqual([7, 14, 30, 90, 365])
    expect(Object.keys(WORKSPACES)).toEqual(['COACH', 'SCHOOL', 'ADMIN'])
    expect(Object.isFrozen(WORKSPACES)).toBe(true)

    for (const [role, expected] of Object.entries(expectedWorkspaces)) {
      const workspace = resolveWorkspace(role)
      expect(workspace).toMatchObject({
        agentType: expected.agentType,
        defaultAnalysisType: expected.defaultAnalysisType,
        scopeLabel: expected.scopeLabel,
      })
      expect(workspace.analyses).toEqual(expected.analyses)
      expect(workspace.analyses).toHaveLength(3)
      expect(workspace.analyses.every((analysisType) => ALLOWED_PERIOD_DAYS.includes(ANALYSES[analysisType].defaultPeriodDays))).toBe(true)
      expect(Object.isFrozen(workspace)).toBe(true)
      expect(Object.isFrozen(workspace.analyses)).toBe(true)
      expect(workspace.defaultAnalysisType).toBe(workspace.analyses[0])
    }
  })

  it('uses explicit CAPABILITIES metadata instead of hardcoded ROLE_KEYS exclusion', () => {
    expect(catalogSource).not.toContain('ROLE_KEYS')
    expect(Object.isFrozen(CAPABILITIES)).toBe(true)

    expect(resolveCapabilities('STUDENT')).toEqual({
      hasAnalysisCatalog: false,
      hasSharedDashboard: true,
      hasAdminDiagnostics: false,
    })
    expect(resolveCapabilities('COACH')).toEqual({
      hasAnalysisCatalog: true,
      hasSharedDashboard: true,
      hasAdminDiagnostics: false,
    })
    expect(resolveCapabilities('SCHOOL')).toEqual({
      hasAnalysisCatalog: true,
      hasSharedDashboard: true,
      hasAdminDiagnostics: false,
    })
    expect(resolveCapabilities('ADMIN')).toEqual({
      hasAnalysisCatalog: true,
      hasSharedDashboard: true,
      hasAdminDiagnostics: true,
    })
    expect(resolveCapabilities('UNKNOWN')).toBeNull()
    expect(resolveCapabilities('toString')).toBeNull()
  })

  it('returns no workspace for students and unknown roles', () => {
    expect(resolveWorkspace('STUDENT')).toBeNull()
    expect(resolveWorkspace('UNKNOWN')).toBeNull()
    expect(resolveWorkspace()).toBeNull()
  })

  it('parses only role-owned analysis, allowed period, and a capped primitive focus string', () => {
    const result = parseWorkspaceQuery('COACH', {
      analysisType: 'TEACHING_PLAN',
      periodDays: '14',
      focus: `  优先安排${'学'.repeat(220)}  `,
      userId: '9',
      studentId: '10',
      coachId: '11',
      schoolId: '12',
      agentType: 'ADMIN_GOVERNANCE',
      role: 'ADMIN',
      tools: ['write'],
      extra: 'discard',
    })

    expect(result.analysisType).toBe('TEACHING_PLAN')
    expect(result.periodDays).toBe(14)
    expect(Array.from(result.focus)).toHaveLength(200)
    expect(Object.keys(result)).toEqual(['analysisType', 'periodDays', 'focus'])
  })

  it('falls back safely and discards scalar spoofing, arrays, and objects', () => {
    const result = parseWorkspaceQuery('SCHOOL', {
      analysisType: ['COACH_LOAD_REVIEW'],
      periodDays: { value: 90 },
      focus: { value: '泄露范围' },
      schoolId: '99',
      agentType: 'COACH_TEACHING',
    })

    expect(result).toEqual({
      analysisType: 'OPERATIONS_PULSE',
      periodDays: 365,
    })
    expect(parseWorkspaceQuery('STUDENT', { analysisType: 'PLATFORM_PULSE', periodDays: 30 })).toBeNull()
    expect(parseWorkspaceQuery('ADMIN', { periodDays: 7n })).toMatchObject({ periodDays: 365 })
  })

  it('treats repeated query values as array spoofing instead of choosing one', () => {
    const result = parseWorkspaceQuery('ADMIN', new URLSearchParams([
      ['analysisType', 'PLATFORM_PULSE'],
      ['analysisType', 'AI_GOVERNANCE_REVIEW'],
      ['periodDays', '30'],
      ['periodDays', '90'],
      ['focus', '治理'],
      ['focus', '越权'],
    ]))

    expect(result).toEqual({
      analysisType: 'PLATFORM_PULSE',
      periodDays: 365,
    })
  })

  it('does not accept inherited query values', () => {
    const inheritedQuery = Object.create({
      analysisType: 'TEACHING_PLAN',
      periodDays: '7',
      focus: '伪造关注点',
    })

    expect(parseWorkspaceQuery('COACH', inheritedQuery)).toEqual({
      analysisType: 'STUDENT_RISK_REVIEW',
      periodDays: 365,
    })
  })
})

describe('roleAgentAnalysisAsync', () => {
  it('retires deprecated sync runRoleAgentAnalysis and sends bounded role-agent request body to the async endpoint', async () => {
    expect(aiApi.runRoleAgentAnalysis).toBeUndefined()
    requestPost.mockResolvedValue({ runId: 42, status: 'RUNNING' })

    await aiApi.roleAgentAnalysisAsync({
      analysisType: 'STUDENT_RISK_REVIEW',
      periodDays: 30,
      focus: `  跟进${'学'.repeat(210)}  `,
      agentType: 'ADMIN_GOVERNANCE',
      studentId: 3,
      tools: ['write'],
    })

    expect(requestPost).toHaveBeenCalledWith(
      '/ai/role-agent/analyses/async',
      {
        analysisType: 'STUDENT_RISK_REVIEW',
        periodDays: 30,
        focus: expect.any(String),
      },
    )
    const [, payload] = requestPost.mock.calls[0]
    expect(Object.keys(payload)).toEqual(['analysisType', 'periodDays', 'focus'])
    expect(Array.from(payload.focus)).toHaveLength(200)
  })

  it('does not serialize optional focus unless it is a non-empty primitive string', async () => {
    await aiApi.roleAgentAnalysisAsync({
      analysisType: 'OPERATIONS_PULSE',
      periodDays: 90,
      focus: ['spoofed'],
      schoolId: 2,
    })

    expect(requestPost).toHaveBeenLastCalledWith(
      '/ai/role-agent/analyses/async',
      { analysisType: 'OPERATIONS_PULSE', periodDays: 90 },
    )
  })
})

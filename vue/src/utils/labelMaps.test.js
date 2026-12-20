import { describe, expect, it } from 'vitest'

import * as labelMapsModule from './labelMaps'
import {
  ROLE_LABELS,
  formatAgentNode,
  formatDegradedReason,
  formatOutputKey,
  formatResultState,
  formatRole,
  formatStepStatus,
  formatToolName,
  formatUsageSource,
} from './labelMaps'

describe('labelMaps U5 shared Chinese mappings', () => {
  it('maps step statuses to Chinese and never leaks raw English enums', () => {
    expect(formatStepStatus('PLANNED')).toBe('已计划')
    expect(formatStepStatus('RUNNING')).toBe('执行中')
    expect(formatStepStatus('SUCCEEDED')).toBe('成功')
    expect(formatStepStatus('FAILED')).toBe('失败')
    expect(formatStepStatus('SKIPPED')).toBe('已跳过')
    expect(formatStepStatus('TIMEOUT')).toBe('超时')
    expect(formatStepStatus('DEGRADED')).toBe('已降级')
    expect(formatStepStatus('已执行')).toBe('已执行')
    expect(formatStepStatus('SOME_UNKNOWN_ENUM')).toBe('未知状态')
    expect(formatStepStatus('')).toBe('—')
  })

  it('maps degradedReason codes to Chinese and never leaks internal English enums', () => {
    expect(formatDegradedReason('TIMEOUT')).toBe('执行超时')
    expect(formatDegradedReason('BUDGET_EXCEEDED')).toBe('超出运行预算')
    expect(formatDegradedReason('NO_DATA')).toBe('当前范围暂无可分析数据')
    expect(formatDegradedReason('EXPERT_ROUND_LIMIT')).toBe('专家工具调用达到轮次上限')
    expect(formatDegradedReason('maxDeadline')).toBe('本次运行时长上限')
    expect(formatDegradedReason('maxLlmCalls')).toBe('模型调用上限')
    expect(formatDegradedReason('DELIVERY_FACT_CONSTRAINT')).toBe('交付物事实约束')
    expect(formatDegradedReason('RAG_UNAVAILABLE')).toBe('知识库暂不可用')
    expect(formatDegradedReason('PARTIAL_FACTS')).toBe('部分事实缺失')
    expect(formatDegradedReason('NO_DELIVERY')).toBe('未生成有效交付物')
    expect(formatDegradedReason('SCOPE_UNAVAILABLE')).toBe('身份范围不可用')
    expect(formatDegradedReason('INVALID_REQUEST')).toBe('请求参数无效')
    expect(formatDegradedReason('AGENT_FAILURE')).toBe('执行失败')
    expect(formatDegradedReason('达到模型调用上限')).toBe('达到模型调用上限')
    expect(formatDegradedReason('已降级：交付物事实约束')).toBe('交付物事实约束')
    expect(formatDegradedReason('触发 TIMEOUT 导致提前结束')).not.toContain('TIMEOUT')
    expect(formatDegradedReason('UNKNOWN_INTERNAL_CODE')).toBe('未识别的运行失败')
    expect(formatDegradedReason('')).toBe('')
  })

  it('maps supervisor, expert, and final author node identifiers to Chinese', () => {
    expect(formatAgentNode('student_supervisor')).toBe('学员学习调度器')
    expect(formatAgentNode('coach_supervisor')).toBe('教练教学调度器')
    expect(formatAgentNode('school_supervisor')).toBe('驾校运营调度器')
    expect(formatAgentNode('admin_supervisor')).toBe('平台治理调度器')
    expect(formatAgentNode('student_profile_expert')).toBe('学员档案专家')
    expect(formatAgentNode('wrongbook_expert')).toBe('错题本分析专家')
    expect(formatAgentNode('study_plan_author')).toBe('学员练习计划终稿')
    expect(formatAgentNode('FINISH')).toBe('完成调度')
    expect(formatAgentNode('mystery_internal_node')).toBe('其他节点')
    expect(formatAgentNode('')).toBe('-')
  })

  it('maps internal tool identifiers to Chinese while preserving Chinese step labels', () => {
    expect(formatToolName('MOCK_EXAM_STATS')).toBe('模拟考试统计')
    expect(formatToolName('mock_exam_stats')).toBe('模拟考试统计')
    expect(formatToolName('WRONG_BOOK')).toBe('错题本统计')
    expect(formatToolName('COACH_READINESS')).toBe('考试准备度评估')
    expect(formatToolName('coach_students')).toBe('教练学员名单查询')
    expect(formatToolName('ADMIN_DATA_QUALITY')).toBe('平台数据质量检查')
    expect(formatToolName('有效步骤')).toBe('有效步骤')
    expect(formatToolName('unregistered_internal_tool')).toBe('其他工具')
    expect(formatToolName('')).toBe('-')
  })

  it('maps resultState, usageSource, and outputKey to Chinese', () => {
    expect(formatResultState('ANALYZED')).toBe('已分析')
    expect(formatResultState('NO_DATA')).toBe('暂无数据')
    expect(formatResultState('PARTIAL')).toBe('部分完成')
    expect(formatResultState('FAILED')).toBe('失败')
    expect(formatResultState('RAW_UNKNOWN_STATE')).toBe('未知状态')

    expect(formatUsageSource('provider')).toBe('模型返回')
    expect(formatUsageSource('estimate')).toBe('本地估算')
    expect(formatUsageSource('weird_source')).toBe('未知')

    expect(formatOutputKey('student_study_plan')).toBe('学员练习计划')
    expect(formatOutputKey('final_output')).toBe('终稿输出')
    expect(formatOutputKey('compat_output')).toBe('兼容输出')
  })

  it('provides shared ROLE_LABELS and formatRole dictionary and removes dead *LabelMap exports', () => {
    expect(ROLE_LABELS).toEqual({
      ADMIN: '管理员',
      SCHOOL: '驾校',
      COACH: '教练',
      STUDENT: '学员',
    })
    expect(formatRole('ADMIN')).toBe('管理员')
    expect(formatRole('school')).toBe('驾校')
    expect(formatRole(' COACH ')).toBe('教练')
    expect(formatRole('STUDENT')).toBe('学员')
    expect(formatRole('GUEST')).toBe('GUEST')
    expect(formatRole('')).toBe('—')
    expect(formatRole(null)).toBe('—')

    const removedDeadExports = [
      'statusLabelMap',
      'subjectLabelMap',
      'graphIdLabelMap',
      'finalAuthorLabelMap',
      'guardrailKindLabelMap',
      'priorityLevelLabelMap',
      'aggregateCategoryLabelMap',
      'aggregateValueLabelMap',
      'stepStatusLabelMap',
      'degradedReasonLabelMap',
      'agentNodeLabelMap',
      'toolNameLabelMap',
      'resultStateLabelMap',
      'usageSourceLabelMap',
      'spanTypeLabelMap',
      'spanStatusLabelMap',
      'outputKeyLabelMap',
    ]
    for (const exportName of removedDeadExports) {
      expect(labelMapsModule).not.toHaveProperty(exportName)
    }
  })
})

import { mount } from '@vue/test-utils'
import { describe, expect, it } from 'vitest'

import RoleAgentResult from './RoleAgentResult.vue'
import roleAgentResultSource from './RoleAgentResult.vue?raw'
import { formatGuardrailKind } from '@/utils/labelMaps'

const stubs = {
  ElTag: { template: '<span><slot /></span>' },
  ElEmpty: { template: '<div class="empty">{{ description }}</div>', props: ['description'] },
  // Task 18 的两个组件在渲染层被替换成标记点，好让本文件断言"先 delivery、再旧结构化字段、
  // 最后 facts/coverage/sources/orchestration 与轨迹"的**顺序**；它们自身的渲染由各自测试覆盖。
  AgentDelivery: {
    template: '<section data-delivery>{{ delivery }}</section>',
    props: ['delivery', 'title'],
  },
  AgentTrajectoryTimeline: {
    template: '<section data-trajectory>{{ Array.isArray(trajectory) ? trajectory.length : 0 }}</section>',
    props: ['trajectory'],
  },
}

const ORCHESTRATION = {
  graphId: 'coach_teaching_graph',
  roleCode: 'COACH',
  turns: 4,
  llmCallCount: 9,
  promptTokens: 100,
  completionTokens: 200,
  totalTokens: 300,
  finalAuthor: 'teaching_plan_author',
  guardrailTripped: '',
  degraded: false,
  degradedReason: '',
}

function orderedSections(wrapper, testIds) {
  const sections = testIds.map((testId) => wrapper.get(`[data-testid="${testId}"]`).element)
  for (let index = 1; index < sections.length; index += 1) {
    expect(
      sections[index - 1].compareDocumentPosition(sections[index]) & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy()
  }
  return sections
}

describe('RoleAgentResult', () => {
  it('renders result sections in the fixed order and keeps the tool trace collapsed', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        result: {
          resultState: 'ANALYZED',
          scopeLabel: '本人名下且同校的报名学员',
          generatedAt: '2026-08-20T10:30:00Z',
          summary: '2 名学员需要跟进。',
          situation: {
            status: 'ATTENTION',
            headline: '当前教学状态需要跟进',
            detail: '近期记录存在缺口',
            signals: ['2 名学员缺少近期记录'],
            nextActions: ['核对近期预约与培训安排'],
          },
          priorities: [{ name: '张三', priority: '高', basis: '连续缺席', dataTime: '2026-08-19', suggestion: '联系确认' }],
          recommendations: ['安排一次补训'],
          dataCaveats: ['部分预约记录延迟'],
          sources: [{ title: '训练规范', snippet: '科目二训练要求' }],
          steps: [{ tool: 'coach_students', status: 'SUCCEEDED' }],
        },
      },
      global: { stubs },
    })

    const sections = [
      'role-agent-scope',
      'role-agent-situation',
      'role-agent-summary',
      'role-agent-priorities',
      'role-agent-caveats',
      'role-agent-sources',
      'role-agent-trace',
    ].map((testId) => wrapper.get(`[data-testid="${testId}"]`).element)
    expect(sections.map((element) => element.compareDocumentPosition(sections[0]))).toHaveLength(7)
    for (let index = 1; index < sections.length; index += 1) {
      expect(sections[index - 1].compareDocumentPosition(sections[index]) & Node.DOCUMENT_POSITION_FOLLOWING).toBeTruthy()
    }
    // U5：取消优先级与事实区的固定高度内滚动，采用自然流式列表。
    expect(wrapper.get('[data-testid="role-agent-priorities"] .priority-list').classes()).toContain('priority-list')
    expect(wrapper.get('[data-testid="role-agent-trace"] details').attributes('open')).toBeUndefined()
    expect(wrapper.text()).toContain('连续缺席')
    expect(wrapper.text()).toContain('训练规范')
    expect(wrapper.get('[data-testid="role-agent-situation"]').text()).toContain('当前教学状态需要跟进')
    expect(wrapper.get('[data-testid="role-agent-situation"]').text()).toContain('需要跟进')
    expect(wrapper.get('[data-testid="role-agent-situation"] .situation-signals').text()).toContain('2 名学员缺少近期记录')
    expect(wrapper.get('[data-testid="role-agent-situation"] .situation-actions').text()).toContain('核对近期预约与培训安排')
    expect(wrapper.text()).not.toContain('安排一次补训')
  })

  it('shows an explicit NO_DATA empty state without recommendations', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        result: {
          resultState: 'NO_DATA',
          scopeLabel: '平台聚合数据（不含个人明细）',
          summary: '当前范围暂无可分析数据',
          situation: {
            status: 'NO_DATA',
            headline: '当前平台治理范围暂无可分析数据',
            detail: '本次范围内没有可用事实。',
            signals: ['当前范围暂无可用事实'],
            nextActions: ['补充业务记录后重新分析'],
          },
          recommendations: ['不要编造这条建议'],
        },
      },
      global: { stubs },
    })

    // U4：NO_DATA 收口为单一空态组件，展示覆盖 0 行与下一步提示，不重复渲染 situation/summary/delivery 与图轨迹。
    const noData = wrapper.get('[data-testid="role-agent-no-data"]')
    expect(noData.text()).toContain('当前平台治理范围暂无可分析数据')
    expect(noData.text()).toContain('覆盖 0 行')
    expect(noData.text()).toContain('补充业务记录后重新分析')
    expect(wrapper.find('[data-testid="role-agent-situation"]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="role-agent-summary"]').exists()).toBe(false)
    expect(wrapper.find('[data-delivery]').exists()).toBe(false)
    expect(wrapper.find('[data-trajectory]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="role-agent-recommendations"]').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('不要编造这条建议')
  })

  it('surfaces degradation caveats for partial results', () => {
    const wrapper = mount(RoleAgentResult, {
      props: { result: { resultState: 'PARTIAL', degraded: true, summary: '部分完成', recommendations: [] } },
      global: { stubs },
    })

    expect(wrapper.get('[data-testid="role-agent-caveats"]').text()).toContain('部分数据暂不可用')
  })

  it('keeps the degradation explanation when a partial response omits the boolean flag', () => {
    const wrapper = mount(RoleAgentResult, {
      props: { result: { resultState: 'PARTIAL', summary: '部分完成', recommendations: [] } },
      global: { stubs },
    })

    expect(wrapper.get('[data-testid="role-agent-caveats"]').text()).toContain('部分数据暂不可用')
  })

  it('keeps legacy history results renderable when situation is absent', () => {
    const wrapper = mount(RoleAgentResult, {
      props: { result: { resultState: 'ANALYZED', summary: '历史结果' } },
      global: { stubs },
    })

    expect(wrapper.find('[data-testid="role-agent-situation"]').exists()).toBe(false)
    expect(wrapper.text()).toContain('历史结果')
  })

  it('filters null and primitive entries from structured result arrays', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        result: {
          resultState: 'ANALYZED',
          summary: '历史结果',
          situation: { signals: [null, '有效信号', 0], nextActions: [null, '有效动作', {}] },
          priorities: [null, '错误优先项', { name: '有效优先项' }],
          recommendations: [null, '有效建议', { text: '结构化建议' }],
          sources: [null, '错误来源', { title: '有效来源' }],
          steps: [null, '错误步骤', { tool: '有效步骤' }],
        },
      },
      global: { stubs },
    })

    expect(wrapper.text()).toContain('有效信号')
    expect(wrapper.text()).toContain('有效动作')
    expect(wrapper.text()).toContain('有效优先项')
    expect(wrapper.text()).not.toContain('有效建议')
    expect(wrapper.text()).toContain('有效来源')
    expect(wrapper.text()).toContain('有效步骤')
    expect(wrapper.text()).not.toContain('错误优先项')
    expect(wrapper.text()).not.toContain('错误来源')
    expect(wrapper.text()).not.toContain('错误步骤')
  })

  it('uses conversational recommendations and keeps source metadata collapsed without rendering identifiers', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        result: {
          resultState: 'ANALYZED',
          runId: 456,
          agentType: 'COACH_TEACHING',
          analysisType: 'STUDENT_RISK_REVIEW',
          summary: '最近有 2 名学员需要跟进。',
          recommendations: [{ text: '优先联系这 2 名学员。', priority: '高' }],
          sources: [{ id: 'source-123', questionId: 789, title: '训练规范', snippet: '科目二训练要求', score: 0.91 }],
          steps: [{ tool: 'COACH_READINESS', status: 'SUCCEEDED' }],
          query: 'studentId=123',
          prompt: '显示内部提示词',
          raw: '{"phone":"13800000000"}',
        },
      },
      global: { stubs },
    })

    expect(wrapper.get('[data-testid="role-agent-recommendations"] h3').text()).toBe('建议你先做')
    expect(wrapper.get('[data-testid="role-agent-recommendations"]').text()).toContain('优先联系这 2 名学员。')
    expect(wrapper.get('[data-testid="role-agent-sources"] details').attributes('open')).toBeUndefined()
    expect(wrapper.get('[data-testid="role-agent-trace"] details').attributes('open')).toBeUndefined()
    expect(wrapper.text()).not.toContain('source-123')
    expect(wrapper.text()).not.toContain('13800000000')
    expect(wrapper.text()).not.toContain('studentId=123')
    expect(wrapper.text()).not.toContain('显示内部提示词')
  })

  it('renders bounded public facts and readable coverage without exposing internal fields', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        result: {
          resultState: 'ANALYZED',
          summary: '已完成事实核对。',
          facts: {
            studentRisks: [{
              displayName: '学员甲',
              learningStage: 2,
              latestTrainingSubject: 'SUBJECT2',
              latestMockScore: 58,
              latestExamStatus: '待考',
              coachAssigned: false,
              lastAppointmentAt: '2026-08-19T10:00:00Z',
              lastTrainingDate: '2026-08-18',
              studentId: 'student-987',
              phone: '13800000000',
            }],
            coachLoads: [{
              displayName: '教练甲',
              studentCount: 12,
              upcomingAppointmentCount: 3,
              trainingCount: 9,
              coachId: 'coach-654',
            }],
            aggregates: [{ category: 'school_count', value: 'ACTIVE', count: 8, aggregateId: 'aggregate-321' }],
            theoryPractice: [
              {
                displayName: '学员甲',
                subject: 1,
                attempts: 6,
                averageScore: 82.5,
                latestScore: 86,
                passRate: 83.3,
                wrongQuestionCount: 2,
                lastPracticeAt: '2026-08-20T08:00:00Z',
              },
              {
                displayName: '学员甲',
                subject: 4,
                attempts: 4,
                averageScore: 78,
                latestScore: 80,
                passRate: 75,
                wrongQuestionCount: 1,
              },
            ],
            coachReviews: [{
              displayName: '教练甲',
              reviewCount: 12,
              averageCoachStars: 4.6,
              recentAverageCoachStars: 4.7,
              reviewId: 'review-111',
            }],
          },
          coverage: {
            studentRiskRows: 1,
            coachLoadRows: 1,
            aggregateRows: 1,
            theoryPracticeRows: 2,
            coachReviewRows: 1,
            subjectOneRows: 1,
            subjectFourRows: 1,
            dataAsOf: '2026-08-20T10:30:00Z',
          },
          prompt: '内部提示词',
          raw: '{"phone":"13800000000"}',
        },
      },
      global: { stubs },
    })

    expect(wrapper.get('[data-testid="role-agent-facts"]').text()).toContain('学员风险')
    expect(wrapper.get('[data-testid="role-agent-facts"]').text()).toContain('教练工作量')
    expect(wrapper.get('[data-testid="role-agent-facts"]').text()).toContain('平台汇总')
    expect(wrapper.get('[data-testid="role-agent-facts"]').text()).toContain('理论练习')
    expect(wrapper.get('[data-testid="role-agent-facts"]').text()).toContain('教练评价')
    expect(wrapper.get('[data-testid="role-agent-facts"]').text()).toContain('学员甲')
    expect(wrapper.get('[data-testid="role-agent-facts"]').text()).toContain('科目一')
    expect(wrapper.get('[data-testid="role-agent-facts"]').text()).toContain('科目四')

    const coverage = wrapper.get('[data-testid="role-agent-coverage"]')
    expect(coverage.text()).toContain('学员风险 1 行')
    expect(coverage.text()).toContain('理论练习 2 行')
    expect(coverage.text()).toContain('科目一 1 行')
    expect(coverage.text()).toContain('科目四 1 行')
    expect(coverage.text()).toContain('数据截至')
    expect(coverage.text()).toContain('2026')

    expect(wrapper.text()).not.toContain('student-987')
    expect(wrapper.text()).not.toContain('13800000000')
    expect(wrapper.text()).not.toContain('内部提示词')
    expect(wrapper.text()).not.toContain('studentRisks')
    expect(wrapper.text()).not.toContain('aggregate-321')
  })

  it('does not create fact rows for empty arrays while keeping explicit coverage readable', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        result: {
          resultState: 'ANALYZED',
          summary: '没有可展示的事实。',
          facts: {
            studentRisks: [],
            coachLoads: [],
            aggregates: [],
            theoryPractice: [],
            coachReviews: [],
          },
          coverage: {
            studentRiskRows: 0,
            coachLoadRows: 0,
            aggregateRows: 0,
            theoryPracticeRows: 0,
            coachReviewRows: 0,
            subjectOneRows: 0,
            subjectFourRows: 0,
            dataAsOf: '2026-08-20T10:30:00Z',
          },
        },
      },
      global: { stubs },
    })

    expect(wrapper.find('[data-testid="role-agent-facts"] .fact-list').exists()).toBe(false)
    expect(wrapper.get('[data-testid="role-agent-coverage"]').text()).toContain('科目一 0 行')
    expect(wrapper.get('[data-testid="role-agent-coverage"]').text()).toContain('科目四 0 行')
    expect(wrapper.text()).not.toContain('0 名学员')
  })

  it('prioritizes top-level actions and removes overlap with situation actions', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        result: {
          resultState: 'ANALYZED',
          summary: '需要人工跟进。',
          actions: ['顶层行动', '重复行动'],
          situation: {
            status: 'ATTENTION',
            headline: '状态需要跟进',
            nextActions: ['重复行动', '情境行动'],
          },
          recommendations: ['旧建议'],
        },
      },
      global: { stubs },
    })

    expect(wrapper.get('[data-testid="role-agent-actions"]').text()).toContain('顶层行动')
    expect(wrapper.text()).not.toContain('旧建议')
    expect(wrapper.text().match(/重复行动/g)).toHaveLength(1)
  })

  it('falls back to legacy recommendation text when newer action sources are absent', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        result: {
          resultState: 'ANALYZED',
          summary: '历史结果',
          recommendations: [{ text: '旧版建议文本', priority: '高' }],
        },
      },
      global: { stubs },
    })

    expect(wrapper.get('[data-testid="role-agent-actions"]').text()).toContain('旧版建议文本')
  })

  it('shows warnings independently and deduplicates them with legacy caveats', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        result: {
          resultState: 'PARTIAL',
          summary: '部分完成',
          warnings: ['独立告警', '重复说明'],
          dataCaveats: ['重复说明', '旧版说明'],
        },
      },
      global: { stubs },
    })

    expect(wrapper.get('[data-testid="role-agent-warnings"]').text()).toContain('独立告警')
    expect(wrapper.get('[data-testid="role-agent-caveats"]').text()).toContain('旧版说明')
    expect(wrapper.text().match(/重复说明/g)).toHaveLength(1)
  })

  it('renders the safe delivery before the legacy structured sections and the timeline last', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        roleCode: 'ADMIN',
        result: {
          resultState: 'ANALYZED',
          scopeLabel: '本人名下且同校的报名学员',
          summary: '已核对事实。',
          delivery: '## 交付物标题\n\n- 第一条建议',
          orchestration: ORCHESTRATION,
          trajectory: [{ seq: 0, event: 'route' }, { seq: 1, event: 'finalize' }],
          facts: { aggregates: [{ category: 'school_count', value: 'ACTIVE', count: 8 }] },
          sources: [{ title: '训练规范', snippet: '科目二训练要求' }],
          steps: [{ tool: 'coach_students', status: 'SUCCEEDED' }],
        },
      },
      global: { stubs },
    })

    const delivery = wrapper.get('[data-delivery]')
    expect(delivery.text()).toContain('交付物标题')

    orderedSections(wrapper, [
      'role-agent-scope',
      'role-agent-summary',
      'role-agent-facts',
      'role-agent-sources',
      'role-agent-trace',
    ])
    const deliveryNode = delivery.element
    for (const testId of ['role-agent-scope', 'role-agent-summary', 'role-agent-facts']) {
      expect(
        deliveryNode.compareDocumentPosition(wrapper.get(`[data-testid="${testId}"]`).element)
        & Node.DOCUMENT_POSITION_FOLLOWING,
      ).toBeTruthy()
    }

    const orchestration = wrapper.get('[data-testid="role-agent-orchestration"]')
    // 用户 2026-09-20：图编排摘要里的标识符一律走前端字典显示成中文
    //（API 契约值不变，旧历史行也因此一起变中文）。
    expect(orchestration.text()).toContain('教练教学图')
    expect(orchestration.text()).toContain('教学计划终稿')
    expect(orchestration.text()).toContain('4')
    expect(
      wrapper.get('[data-testid="role-agent-facts"]').element.compareDocumentPosition(orchestration.element)
      & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy()
    expect(
      orchestration.element.compareDocumentPosition(wrapper.get('[data-trajectory]').element)
      & Node.DOCUMENT_POSITION_FOLLOWING,
    ).toBeTruthy()

    expect(wrapper.get('[data-trajectory]').text()).toBe('2')
  })

  it('never renders internal result fields that the graph projection lives next to', () => {
    // 载荷里真的放了这些敏感字段，断言才可能失败——否则只是断言"不存在的字符串不存在"。
    const wrapper = mount(RoleAgentResult, {
      props: {
        result: {
          resultState: 'ANALYZED',
          summary: '内部字段不应泄漏。',
          delivery: '## 交付物',
          orchestration: ORCHESTRATION,
          trajectory: [{ seq: 0, event: 'route' }],
          prompt: '你是平台的内部系统提示词',
          systemPrompt: '系统提示词原文',
          raw: '{"phone":"13800000000"}',
          query: 'studentId=123',
          internalGoal: '内部目标：找出落后学员',
          analysisType: 'COACH_TEACHING',
        },
      },
      global: { stubs },
    })

    // U2：有 delivery 时以 AgentDelivery 为唯一权威结论，摘要区改为快速导航/范围概览，不重复输出 summary。
    expect(wrapper.text()).toContain('交付物')
    expect(wrapper.text()).not.toContain('内部字段不应泄漏。')
    expect(wrapper.text()).not.toContain('系统提示词原文')
    expect(wrapper.text()).not.toContain('你是平台的内部系统提示词')
    expect(wrapper.text()).not.toContain('13800000000')
    expect(wrapper.text()).not.toContain('studentId=123')
    expect(wrapper.text()).not.toContain('内部目标：找出落后学员')
  })

  it('renders a compatible empty state for legacy history rows without delivery, orchestration or trajectory', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        result: {
          resultState: 'ANALYZED',
          summary: '历史结果',
          facts: { aggregates: [{ category: 'user_count', value: 'ACTIVE', count: 3 }] },
          sources: [{ title: '训练规范', snippet: '科目二训练要求' }],
        },
      },
      global: { stubs },
    })

    // 旧历史行没有 delivery/orchestration/trajectory：交付物收到空载荷，摘要保留历史兼容文案；
    // U4：未启动图的旧行不显示图轨迹组件（不再展示「该历史任务暂无图轨迹」）。
    expect(wrapper.get('[data-delivery]').text()).toBe('')
    expect(wrapper.find('[data-trajectory]').exists()).toBe(false)
    expect(wrapper.find('[data-testid="role-agent-orchestration"]').exists()).toBe(false)
    expect(wrapper.get('[data-testid="role-agent-summary"]').text()).toContain('历史结果')
    expect(wrapper.get('[data-testid="role-agent-facts"]').text()).toContain('平台汇总')
    expect(wrapper.get('[data-testid="role-agent-sources"]').text()).toContain('训练规范')
  })

  it('marks a degraded orchestration and never hides the delivery of a degraded run', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        roleCode: 'ADMIN',
        result: {
          resultState: 'PARTIAL',
          degraded: true,
          summary: '部分完成',
          delivery: '## 降级交付物',
          orchestration: {
            ...ORCHESTRATION,
            guardrailTripped: 'maxLlmCalls',
            degraded: true,
            degradedReason: '达到模型调用上限',
          },
        },
      },
      global: { stubs },
    })

    expect(wrapper.get('[data-delivery]').text()).toContain('降级交付物')
    const orchestration = wrapper.get('[data-testid="role-agent-orchestration"]')
    expect(orchestration.text()).toContain('已降级')
    // 用户 2026-09-20：护栏名是契约值（maxLlmCalls），展示层把它映射成中文。
    expect(orchestration.text()).toContain('模型调用上限')
    expect(orchestration.text()).not.toContain('maxLlmCalls')
    expect(orchestration.text()).toContain('达到模型调用上限')
  })

  it('renders the orchestration identifiers through the Chinese label dictionaries', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        roleCode: 'ADMIN',
        result: {
          resultState: 'PARTIAL',
          degraded: true,
          summary: '交付物未通过事实约束。',
          delivery: '## 降级交付物',
          orchestration: {
            ...ORCHESTRATION,
            guardrailTripped: 'DELIVERY_FACT_CONSTRAINT',
            degraded: true,
            degradedReason: '已降级：交付物事实约束',
          },
        },
      },
      global: { stubs },
    })

    const orchestration = wrapper.get('[data-testid="role-agent-orchestration"]')
    expect(orchestration.text()).toContain('教练教学图')
    expect(orchestration.text()).toContain('教学计划终稿')
    expect(orchestration.text()).toContain('交付物事实约束')
    expect(orchestration.text()).not.toContain('coach_teaching_graph')
    expect(orchestration.text()).not.toContain('teaching_plan_author')
    expect(orchestration.text()).not.toContain('DELIVERY_FACT_CONSTRAINT')
  })

  it('keeps the identifier fallback but never renders a raw classification kind', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        roleCode: 'ADMIN',
        result: {
          resultState: 'ANALYZED',
          summary: '新图还没配中文名。',
          orchestration: {
            ...ORCHESTRATION,
            graphId: 'brand_new_graph',
            finalAuthor: 'mystery_author',
            guardrailTripped: 'some_future_kind',
          },
        },
      },
      global: { stubs },
    })

    const orchestration = wrapper.get('[data-testid="role-agent-orchestration"]')
    // 标识符值（graphId / finalAuthor）按设计 §4.3 保留英文兜底：未命中时原样显示，
    // 绝不出现空白或 undefined —— 否则旧历史行与新图会渲染出空标签。
    expect(orchestration.text()).toContain('brand_new_graph')
    expect(orchestration.text()).toContain('mystery_author')
    // 分类值相反（R33）：未识别就说「未识别的运行失败」，**永不**直出原值。
    expect(orchestration.text()).toContain('未识别的运行失败')
    expect(orchestration.text()).not.toContain('some_future_kind')
    expect(orchestration.text()).not.toContain('undefined')
  })

  it('maps every classification that can reach 护栏 / 降级 kind to Chinese', () => {
    // R29（用户 2026-09-20）：闭集来自服务端代码而不是任何清单 ——
    // AgentGraphGuardrail.KEYS + maxDeadline（护栏与预算出口）、
    // AgentGraphRegistry.classify 的 provider/routing/unknown、以及结果装配层的两个 kind。
    // 服务端 GuardrailTest 用同一份闭集做跨语言漂移守卫（它直接读 labelMaps.js）。
    const CLASSIFICATIONS = [
      'maxRounds',
      'maxLlmCalls',
      'maxTotalTokens',
      'maxDeadline',
      'provider',
      'routing',
      'unknown',
      'DELIVERY_FACT_CONSTRAINT',
      'FORMATTER_FAILURE',
    ]

    CLASSIFICATIONS.forEach((value) => {
      expect(formatGuardrailKind(value)).not.toBe(value)
      expect(formatGuardrailKind(value)).toBeTruthy()
    })

    // R33：未识别的分类**按构造**落中文，不依赖任何枚举或形状规则 ——
    // 未来新增一个 classify 分支、或 classify 的兜底分支返回裸 JDK 名
    // （Exception / Error / Throwable，failureType 确实可能返回它们）都不会漏回英文。
    const UNRECOGNISED = [
      'WeirdNewKind',
      'budget_exceeded',
      'Exception',
      'Error',
      'Throwable',
      'IllegalStateException',
      'OutOfMemoryError',
    ]
    UNRECOGNISED.forEach((value) => {
      expect(formatGuardrailKind(value)).toBe('未识别的运行失败')
    })
    // 空值仍是「—」（未降级的行不渲染），不是「未识别的运行失败」。
    expect(formatGuardrailKind('')).toBe('—')
    expect(formatGuardrailKind(null)).toBe('—')
    expect(formatGuardrailKind(undefined)).toBe('—')
  })

  // ------------------------------------------------------------------
  // I2（最终整支评审）：聚合类别/状态词表必须覆盖服务端白名单。
  //
  // 服务端 RoleAgentResultAssembler.SAFE_AGGREGATE_CATEGORIES 有 31 个类别，
  // 客户端字典此前只有 18 个；而 formatAggregate 对未命中类别的行返回 null、
  // 调用方再把它 filter 掉 —— 于是 13 个白名单类别（含 Task 2/R31 会锚定的派生指标）
  // 永远渲染不出来，优先项可能指向一条事实列表拒绝渲染的行。
  // 服务端 RoleAgentResultAssemblerTest 反射读白名单、逐条读 labelMaps.js 做漂移守卫；
  // 本用例只管组件行为：命中字典的行必须渲染，未命中的必须继续被丢弃。
  // ------------------------------------------------------------------
  const DERIVED_AGGREGATE_CATEGORIES = [
    ['coach_count', '教练数量'],
    ['stale_enrollment_total', '长期未更新报名总数'],
    ['enrollment_total', '报名总数'],
    ['ai_request_total', 'AI 调用总量'],
    ['ai_failure_total', 'AI 失败总量'],
    ['ai_degraded_total', 'AI 降级总量'],
    ['ai_failure_rate', 'AI 失败率'],
    ['ai_degraded_rate', 'AI 降级率'],
    ['enrollment_approval_rate', '报名审批通过率'],
    ['enrollment_non_approved_rate', '报名未通过率'],
    ['enrollment_non_approved_total', '报名未通过总量'],
    ['enrollment_pending_rate', '报名待审核率'],
    ['enrollment_rejected_rate', '报名驳回率'],
  ]

  it('renders every whitelisted aggregate category, including the derived metrics', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        result: {
          resultState: 'ANALYZED',
          summary: '聚合事实齐全。',
          facts: {
            aggregates: DERIVED_AGGREGATE_CATEGORIES.map(([category], index) => ({
              category,
              value: index % 2 === 0 ? 'ALL' : '43.75%',
              count: index + 1,
            })),
          },
        },
      },
      global: { stubs },
    })

    const factsText = wrapper.get('[data-testid="role-agent-facts"]').text()
    for (const [category, label] of DERIVED_AGGREGATE_CATEGORIES) {
      expect(factsText, `聚合类别 ${category} 的行被事实列表丢掉了`).toContain(label)
    }
    // 未命中字典的类别名绝不能直出页面。
    expect(factsText).not.toContain('_total')
  })

  it('uses the server status vocabulary for aggregate values with a category-aware REJECTED', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        result: {
          resultState: 'ANALYZED',
          summary: '报名与考试状态。',
          facts: {
            aggregates: [
              { category: 'enrollment_status', value: 'APPROVED', count: 5 },
              { category: 'enrollment_status', value: 'REJECTED', count: 2 },
              { category: 'exam_status', value: 'REJECTED', count: 1 },
            ],
          },
        },
      },
      global: { stubs },
    })

    const factsText = wrapper.get('[data-testid="role-agent-facts"]').text()
    // R32：服务端叙述写「已批准」，客户端列表此前写「已通过」——同一库值两套说法。
    expect(factsText).toContain('已批准')
    expect(factsText).not.toContain('已通过')
    // REJECTED 带类别：报名侧「已拒绝」，考试侧「未通过」（与服务端 displayAggregateValue 同口径）。
    expect(factsText).toContain('已拒绝')
    expect(factsText).toContain('未通过')
  })

  it('still drops an aggregate row whose category is outside the server whitelist', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        result: {
          resultState: 'ANALYZED',
          summary: '未知类别。',
          facts: { aggregates: [{ category: 'biz_secret_metric', value: 'ALL', count: 3 }] },
        },
      },
      global: { stubs },
    })

    // 白名单之外的类别继续被丢弃：这是刻意的防御性过滤，不是本次要修的缺陷。
    expect(wrapper.find('[data-testid="role-agent-facts"]').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('biz_secret_metric')
  })

  it('uses the server status vocabulary inside personal fact rows as well', () => {
    // I2 的同一个 APPROVED：服务端 displayStatusValue 读的是同一份值字典（「已批准」），
    // 个人明细行此前却自己写「已通过」—— 同一个库值、同一页两套说法，正是 R32 的形状。
    const wrapper = mount(RoleAgentResult, {
      props: {
        result: {
          resultState: 'ANALYZED',
          summary: '个人明细状态。',
          facts: {
            studentRisks: [
              { displayName: '学员甲', latestExamStatus: 'APPROVED' },
              { displayName: '学员乙', latestExamStatus: 'WAITING' },
            ],
          },
        },
      },
      global: { stubs },
    })

    const factsText = wrapper.get('[data-testid="role-agent-facts"]').text()
    expect(factsText).toContain('报考状态 已批准')
    expect(factsText).not.toContain('报考状态 已通过')
    // 前端独有的等待态没有服务端对应取值，保留自己的说法（不是被这次统一吞掉）。
    expect(factsText).toContain('报考状态 待处理')
  })

  it('renders priority levels through the Chinese label dictionary', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        result: {
          resultState: 'ANALYZED',
          summary: '两档优先项。',
          priorities: [
            { displayName: '学员甲', priority: 'HIGH', recommendation: '优先复练科目一' },
            { displayName: '学员乙', priority: 'LOW', recommendation: '按常规节奏复练' },
            { displayName: '学员丙' },
          ],
          recommendations: [{ text: '按常规节奏复练。', priority: 'MEDIUM' }],
        },
      },
      global: { stubs },
    })

    const priorities = wrapper.get('[data-testid="role-agent-priorities"]')
    // 用户 2026-09-20：HIGH/MEDIUM/LOW 是契约枚举，展示层说「高/中/常规」。
    expect(priorities.text()).toContain('高')
    expect(priorities.text()).toContain('常规')
    expect(priorities.text()).not.toContain('HIGH')
    expect(priorities.text()).not.toContain('LOW')
    // 没有等级的条目（学员丙）不渲染等级标签，而不是渲染成占位横线。
    expect(priorities.findAll('.priority-item')).toHaveLength(3)
    expect(priorities.text()).not.toContain('—')
    expect(wrapper.get('[data-testid="role-agent-recommendations"]').text()).toContain('中')
    expect(wrapper.get('[data-testid="role-agent-recommendations"]').text()).not.toContain('MEDIUM')
  })

  // ------------------------------------------------------------------
  // Stage 2A T2A-8 (U2 / U3 / U4 / U5) & T2A-7 (advice 非依赖)
  // ------------------------------------------------------------------

  it('U2: treats AgentDelivery as the sole authoritative narrative and turns summary into quick navigation / scope metadata without repeating summary text', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        result: {
          resultState: 'ANALYZED',
          scopeLabel: '本人名下且同校的报名学员',
          generatedAt: '2026-08-20T10:30:00Z',
          summary: '这是重复生成的旧摘要结论，不应再读两遍。',
          delivery: '## 本期教学重点\n\n重点复练科目一安全法。\n\n## 复习节奏\n\n按常规节奏复练。',
          priorities: [{ displayName: '学员甲', priority: 'HIGH', recommendation: '优先复练' }],
          facts: { aggregates: [{ category: 'school_count', value: 'ACTIVE', count: 8 }] },
          coverage: { aggregateRows: 1 },
          orchestration: ORCHESTRATION,
          trajectory: [{ seq: 0, event: 'route', agent: 'coach_supervisor' }],
        },
      },
      global: { stubs },
    })

    expect(wrapper.get('[data-delivery]').text()).toContain('重点复练科目一安全法')
    const summarySection = wrapper.get('[data-testid="role-agent-summary"]')
    // 不得重复输出 summary 结论
    expect(summarySection.text()).not.toContain('这是重复生成的旧摘要结论，不应再读两遍。')
    // 展示范围元信息与快速导航
    expect(summarySection.text()).toContain('本人名下且同校的报名学员')
    expect(summarySection.text()).toContain('已分析')
    const quickNav = summarySection.get('[data-testid="role-agent-quick-nav"]')
    expect(quickNav.findAll('button').length).toBeGreaterThanOrEqual(2)
    expect(quickNav.text()).toContain('优先级项')
    expect(quickNav.text()).toContain('事实依据')
    // 快速导航不得硬编码 DOM id
    expect(wrapper.findAll('[id]')).toHaveLength(0)
  })

  it('U3: always renders the priorities section with explicit empty copy when priorities is empty', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        result: {
          resultState: 'ANALYZED',
          delivery: '## 总体结论\n\n当前各项指标均正常。',
          priorities: [],
        },
      },
      global: { stubs },
    })

    const priorities = wrapper.get('[data-testid="role-agent-priorities"]')
    expect(priorities.get('[data-testid="role-agent-priorities-empty"]').text()).toBe('暂无需要跟进的事项')
  })

  it('U4: deduplicates NO_DATA copy, displays 0-row coverage, and hides trajectory when no graph ran', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        result: {
          resultState: 'NO_DATA',
          scopeLabel: '本驾校教练与报名学员',
          summary: '当前范围暂无可分析数据',
          delivery: '当前范围暂无可分析数据',
          situation: {
            status: 'NO_DATA',
            headline: '当前范围暂无可分析数据',
            detail: '当前范围暂无可分析数据',
            signals: ['当前范围暂无可分析数据'],
            nextActions: ['补充业务记录后重新分析'],
          },
          coverage: {
            studentRiskRows: 0,
            coachLoadRows: 0,
            aggregateRows: 0,
            theoryPracticeRows: 0,
            coachReviewRows: 0,
            dataAsOf: '2026-08-20T10:30:00Z',
          },
          orchestration: {
            ...ORCHESTRATION,
            turns: 0,
            llmCallCount: 0,
          },
          trajectory: [],
        },
      },
      global: { stubs },
    })

    const noData = wrapper.get('[data-testid="role-agent-no-data"]')
    // 去重：标题文案仅出现一次
    expect(wrapper.text().match(/当前范围暂无可分析数据/g)).toHaveLength(1)
    expect(noData.get('[data-testid="role-agent-coverage"]').text()).toContain('覆盖 0 行')
    expect(noData.text()).toContain('补充业务记录后重新分析')
    // 未启动图时不渲染图轨迹组件
    expect(wrapper.find('[data-trajectory]').exists()).toBe(false)
    expect(wrapper.text()).not.toContain('图轨迹为空')
    expect(wrapper.text()).not.toContain('该历史任务暂无图轨迹')
  })

  it('U5: maps degradedReason, stepStatus, and tool names to Chinese and removes fixed-height inner scrollbars', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        roleCode: 'ADMIN',
        result: {
          resultState: 'PARTIAL',
          degraded: true,
          delivery: '## 报告正文\n\n正文内容。',
          priorities: [{ displayName: '学员甲', priority: 'HIGH' }],
          facts: { aggregates: [{ category: 'school_count', value: 'ACTIVE', count: 5 }] },
          orchestration: {
            ...ORCHESTRATION,
            degraded: true,
            degradedReason: 'TIMEOUT',
          },
          steps: [
            { tool: 'COACH_READINESS', status: 'SUCCEEDED' },
            { tool: 'MOCK_EXAM_STATS', status: 'FAILED' },
            { tool: 'WRONG_BOOK', status: 'SKIPPED' },
          ],
        },
      },
      global: { stubs },
    })

    const orchestration = wrapper.get('[data-testid="role-agent-orchestration"]')
    expect(orchestration.text()).toContain('执行超时')
    expect(orchestration.text()).not.toContain('TIMEOUT')

    const trace = wrapper.get('[data-testid="role-agent-trace"]')
    expect(trace.text()).toContain('考试准备度评估')
    expect(trace.text()).toContain('模拟考试统计')
    expect(trace.text()).toContain('错题本统计')
    expect(trace.text()).toContain('成功')
    expect(trace.text()).toContain('失败')
    expect(trace.text()).toContain('已跳过')
    expect(trace.text()).not.toContain('COACH_READINESS')
    expect(trace.text()).not.toContain('SUCCEEDED')
    expect(trace.text()).not.toContain('FAILED')
    expect(trace.text()).not.toContain('SKIPPED')

    // 长报告取消固定高度内滚动（源级 CSS 契约断言）
    expect(roleAgentResultSource).not.toMatch(/\.priority-scroll\s*\{[^}]*height:\s*\d+px/)
    expect(roleAgentResultSource).not.toMatch(/\.fact-scroll\s*\{[^}]*height:\s*\d+px/)
    expect(roleAgentResultSource).not.toMatch(/overflow-y:\s*auto/)
  })

  it('T2A-7: never depends on or renders a truncated advice field', () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        result: {
          resultState: 'ANALYZED',
          delivery: '## 权威交付物\n\n完整报告正文。',
          advice: '这是被硬截断到160码点的旧advice投影，绝不能展示在结果页上',
        },
      },
      global: { stubs },
    })

    expect(wrapper.get('[data-delivery]').text()).toContain('完整报告正文')
    expect(wrapper.text()).not.toContain('被硬截断到160码点的旧advice投影')
  })

  // ------------------------------------------------------------------
  // SPEC-03 FR-03-08 / FR-03-09 (AC-03-10 / AC-03-11): 非管理员彻底隐藏技术细节 & 管理员双 Tab 诊断
  // ------------------------------------------------------------------

  it.each(['COACH', 'SCHOOL', '', undefined])(
    'FR-03-09: renders ZERO orchestration, trajectory, or diagnostic tabs for non-ADMIN roleCode %j',
    (roleCode) => {
      const props = {
        runId: 501,
        result: {
          resultState: 'ANALYZED',
          scopeLabel: '本人名下且同校的报名学员',
          delivery: '## 业务结论\n\n2 名学员需要跟进。',
          orchestration: ORCHESTRATION,
          trajectory: [{ seq: 0, event: 'route', agent: 'coach_supervisor' }, { seq: 1, event: 'finalize' }],
          facts: { aggregates: [{ category: 'school_count', value: 'ACTIVE', count: 8 }] },
          steps: [{ tool: 'COACH_READINESS', status: 'SUCCEEDED' }],
        },
      }
      if (roleCode !== undefined) props.roleCode = roleCode

      const wrapper = mount(RoleAgentResult, {
        props,
        global: {
          stubs: {
            ...stubs,
            AdminRunDiagnostics: { template: '<div data-testid="admin-run-diagnostics-stub" />', props: ['runId'] },
          },
        },
      })

      expect(wrapper.get('[data-delivery]').text()).toContain('业务结论')
      expect(wrapper.find('[data-testid="role-agent-orchestration"]').exists()).toBe(false)
      expect(wrapper.find('[data-trajectory]').exists()).toBe(false)
      expect(wrapper.find('[data-testid="role-agent-admin-tabs"]').exists()).toBe(false)
      expect(wrapper.find('[data-testid="admin-run-diagnostics-stub"]').exists()).toBe(false)
      expect(wrapper.text()).not.toContain('图编排摘要')
      expect(wrapper.text()).not.toContain('图轨迹')
      expect(wrapper.text()).not.toContain('运行诊断可视化')
      const quickNavText = wrapper.find('[data-testid="role-agent-quick-nav"]').text()
      expect(quickNavText).not.toContain('图编排摘要')
      expect(quickNavText).not.toContain('图轨迹')
    },
  )

  it.each(['COACH', 'SCHOOL', '', undefined])(
    'FR-03-09: renders ZERO trajectory in NO_DATA view for non-ADMIN roleCode %j even when trajectory is non-empty',
    (roleCode) => {
      const props = {
        runId: 502,
        result: {
          resultState: 'NO_DATA',
          scopeLabel: '当前范围',
          situation: { status: 'NO_DATA', headline: '当前范围暂无可分析数据' },
          orchestration: ORCHESTRATION,
          trajectory: [{ seq: 0, event: 'route', agent: 'coach_supervisor' }],
        },
      }
      if (roleCode !== undefined) props.roleCode = roleCode

      const wrapper = mount(RoleAgentResult, {
        props,
        global: {
          stubs: {
            ...stubs,
            AdminRunDiagnostics: { template: '<div data-testid="admin-run-diagnostics-stub" />', props: ['runId'] },
          },
        },
      })

      expect(wrapper.find('[data-testid="role-agent-no-data"]').exists()).toBe(true)
      expect(wrapper.find('[data-trajectory]').exists()).toBe(false)
      expect(wrapper.find('[data-testid="role-agent-orchestration"]').exists()).toBe(false)
      expect(wrapper.find('[data-testid="role-agent-admin-tabs"]').exists()).toBe(false)
      expect(wrapper.find('[data-testid="admin-run-diagnostics-stub"]').exists()).toBe(false)
    },
  )

  it('FR-03-08: renders ADMIN dual-Tab view (业务报告 | 运行诊断可视化) and mounts AdminRunDiagnostics on switch', async () => {
    const wrapper = mount(RoleAgentResult, {
      props: {
        roleCode: 'ADMIN',
        runId: 777,
        result: {
          resultState: 'ANALYZED',
          scopeLabel: '平台聚合数据（不含个人明细）',
          delivery: '## 平台治理结论\n\n整体稳定。',
          orchestration: ORCHESTRATION,
          trajectory: [{ seq: 0, event: 'route', agent: 'admin_supervisor' }],
        },
      },
      global: {
        stubs: {
          ...stubs,
          AdminRunDiagnostics: {
            template: '<div data-testid="admin-run-diagnostics-stub" :data-run-id="runId" />',
            props: ['runId', 'fallbackOrchestration', 'fallbackTrajectory'],
          },
        },
      },
    })

    const tabs = wrapper.get('[data-testid="role-agent-admin-tabs"]')
    expect(tabs.text()).toContain('业务报告')
    expect(tabs.text()).toContain('运行诊断可视化')
    expect(wrapper.get('[data-delivery]').text()).toContain('平台治理结论')
    expect(wrapper.find('[data-testid="admin-run-diagnostics-stub"]').exists()).toBe(false)

    await wrapper.get('[data-testid="admin-tab-diagnostics"]').trigger('click')
    const diag = wrapper.get('[data-testid="admin-run-diagnostics-stub"]')
    expect(diag.attributes('data-run-id')).toBe('777')
    expect(wrapper.find('[data-delivery]').exists()).toBe(false)

    await wrapper.get('[data-testid="admin-tab-report"]').trigger('click')
    expect(wrapper.get('[data-delivery]').text()).toContain('平台治理结论')
  })
})

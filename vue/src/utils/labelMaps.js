const ROLE_LABELS = {
  ADMIN: '管理员',
  SCHOOL: '驾校',
  COACH: '教练',
  STUDENT: '学员',
}

export { ROLE_LABELS }

const STATUS_LABELS = {
  PENDING: '待审核',
  SUBMITTED: '已提交',
  APPROVED: '已通过',
  REJECTED: '已拒绝',
  PASSED: '考试通过',
  FAILED: '考试未通过',
  BOOKED: '已预约',
  CHECKED_IN: '已签到',
  COMPLETED: '已完成',
  CANCELLED: '已取消',
}

const SUBJECT_LABELS = {
  SUBJECT1: '科目一',
  SUBJECT2: '科目二',
  SUBJECT3: '科目三',
  SUBJECT4: '科目四',
}

// 图编排摘要的四个标识符字典（用户 2026-09-20：图和节点的英文标识符不得直出页面）。
//
// 这些值是**稳定的 API 契约**（注册表、测试与已落库的历史行都依赖它们，见设计 §4.3），
// 因此只在这一层映射成中文：改值会破坏契约，而展示层映射连旧的历史行也一起覆盖。
const GRAPH_ID_LABELS = {
  student_driving_graph: '学员理论学习图',
  coach_teaching_graph: '教练教学图',
  school_operation_graph: '驾校运营图',
  admin_governance_graph: '平台治理图',
}

const FINAL_AUTHOR_LABELS = {
  study_plan_author: '学员练习计划终稿',
  teaching_plan_author: '教学计划终稿',
  operations_author: '运营报告终稿',
  governance_author: '治理报告终稿',
}

// 护栏名 / 降级分类同样是契约值（AgentGraphGuardrail.KEYS / 结果里的 guardrailTripped / 降级 kind）。
//
// 闭集来自服务端**代码**（不是任何清单）：三条 YAML 护栏 + maxDeadline（预算出口）、
// AgentGraphRegistry.classify 的 provider / routing / unknown 三个出口，
// 以及结果装配层的 DELIVERY_FACT_CONSTRAINT / FORMATTER_FAILURE。
// 服务端 GuardrailTest 逐字读本文件，断言这份字典覆盖同一个闭集（跨语言漂移守卫）。
//
// 与 graphId / finalAuthor 不同，**分类值不做英文兜底**：见 formatGuardrailKind。
const GUARDRAIL_LABELS = {
  maxRounds: '轮次上限',
  maxLlmCalls: '模型调用上限',
  maxTotalTokens: 'Token 上限',
  maxDeadline: '本次运行时长上限',
  provider: '模型服务异常',
  routing: '调度未收敛',
  unknown: '未识别的运行失败',
  DELIVERY_FACT_CONSTRAINT: '交付物事实约束',
  FORMATTER_FAILURE: '兼容格式化失败',
}

const UNKNOWN_FAILURE_LABEL = '未识别的运行失败'

// 聚合事实（`facts.aggregates`）的**类别**字典。
//
// 闭集来自服务端**代码**：`RoleAgentResultAssembler.SAFE_AGGREGATE_CATEGORIES`（31 个类别）。
// 服务端 `RoleAgentResultAssemblerTest`
// （`everyWhitelistedAggregateCategoryKeepsTheSameChineseLabelInTheFrontend`）
// 反射读那份白名单与服务端的 `AGGREGATE_CATEGORY_LABELS`，逐条读本文件断言"类别有标签、标签逐字相同"
// —— 与护栏字典同一条跨语言漂移守卫的写法。**新增一个白名单类别而不在这里补标签，那条用例就会变红。**
//
// 为什么必须覆盖：`formatAggregate` 对未命中类别的行返回 `null`，调用方再把它 `filter` 掉，
// 于是那条事实在页面上根本不存在；而 Task 2/R31 的常规跟进项会锚定**计数最大**的聚合行
// （刻意包含派生指标），因此缺标签 = 优先项指向一条事实列表拒绝渲染的行。13 个派生类别
// （`coach_count` / `*_total` / `*_rate`）此前就是这样丢掉的。
//
// 措辞跟服务端**逐字一致**（服务端那套是照着事实门禁核验的中文状态词选的）。
// 这里刻意不复用 `statusLabelMap()`：那份字典服务的是报名/预约/考试等**业务列表列**
// （含 `BOOKED` / `CHECKED_IN` 这类不在这份事实闭集里的枚举），两者不是同一套闭集。
const AGGREGATE_CATEGORY_LABELS = {
  school_onboarding: '驾校入驻',
  coach_onboarding: '教练入驻',
  student_onboarding: '学员入驻',
  student_enrollment: '学员报名',
  school_count: '驾校数量',
  coach_count: '教练数量',
  coach_with_students: '已带教教练',
  coach_without_students: '待分配学员教练',
  user_count: '用户数量',
  enrollment_status: '报名状态',
  appointment_status: '预约状态',
  exam_status: '考试状态',
  training_subject: '培训科目',
  question_count: '题目数量',
  student_without_school: '未绑定驾校学员',
  student_without_coach: '未绑定教练学员',
  stale_enrollment: '长期未更新报名',
  stale_enrollment_total: '长期未更新报名总数',
  stale_threshold_days: '滞留判定阈值天数',
  rag_index_status: '知识库索引状态',
  ai_degraded: 'AI 降级',
  ai_request_status: 'AI 请求状态',
  enrollment_total: '报名总数',
  ai_request_total: 'AI 调用总量',
  ai_failure_total: 'AI 失败总量',
  ai_degraded_total: 'AI 降级总量',
  ai_failure_rate: 'AI 失败率',
  ai_degraded_rate: 'AI 降级率',
  enrollment_approval_rate: '报名审批通过率',
  enrollment_non_approved_rate: '报名未通过率',
  enrollment_non_approved_total: '报名未通过总量',
  enrollment_pending_rate: '报名待审核率',
  enrollment_rejected_rate: '报名驳回率',
  // 数据库里本来就有中文类别值，服务端把它当作白名单成员原样透出。
  报名状态: '报名状态',
}

// 聚合**值**字典（服务端 `AGGREGATE_VALUE_LABELS` 逐条对应）。
//
// `REJECTED` 刻意不在这张表里：它**带类别**（考试侧「未通过」、其余「已拒绝」），
// 由 `formatAggregateValue` 按服务端 `displayAggregateValue` 的同一口径处理。
// 比率字面量（`43.75%`）同样不进这张表 —— 它是数字事实本身，换成中文会让最终作者再也引不得。
const AGGREGATE_VALUE_LABELS = {
  ACTIVE: '正常',
  NORMAL: '正常',
  INACTIVE: '停用',
  DISABLED: '已停用',
  CLOSED: '关闭',
  OPEN: '开放',
  ENABLED: '已启用',
  PENDING: '待处理',
  RUNNING: '运行中',
  SUBMITTED: '已提交',
  APPROVED: '已批准',
  BOOKED: '已预约',
  CHECKED_IN: '已签到',
  ASSIGNED: '已分配',
  UNASSIGNED: '未分配',
  CANCELLED: '已取消',
  COMPLETED: '已完成',
  SUCCESS: '成功',
  SUCCEEDED: '成功',
  PASSED: '已通过',
  FAILED: '未通过',
  ERROR: '异常',
  TIMEOUT: '超时',
  DEGRADED: '已降级',
  MISSING: '缺失',
  PARTIAL: '部分完成',
  READY: '就绪',
  INDEXED: '已建立索引',
  ALL: '全部',
  STUDENT: '学员',
  COACH: '教练',
  SCHOOL: '驾校',
  ADMIN: '管理员',
  SUBJECT1: '科目一',
  SUBJECT2: '科目二',
  SUBJECT3: '科目三',
  SUBJECT4: '科目四',
  1: '已启用',
  0: '已停用',
  // 值本身就是中文（服务端刻意保留的失败桶标签）。
  失败: '失败',
}

/** 考试类状态的类别键（服务端 `EXAM_STATUS_CATEGORY_KEYS`）：只有这两类的 `REJECTED` 是「未通过」。 */
const EXAM_STATUS_AGGREGATE_CATEGORIES = ['exam_status', 'latestexamstatus']

const PRIORITY_LEVEL_LABELS = {
  HIGH: '高',
  MEDIUM: '中',
  LOW: '常规',
}

// 执行步骤状态字典（U5：学员页与角色页共用同一份中文映射，不直出内部英文状态）。
const STEP_STATUS_LABELS = {
  PLANNED: '已计划',
  RUNNING: '执行中',
  SUCCEEDED: '成功',
  SUCCESS: '成功',
  COMPLETED: '已完成',
  DEGRADED: '已降级',
  FAILED: '失败',
  ERROR: '异常',
  TIMEOUT: '超时',
  SKIPPED: '已跳过',
  CANCELLED: '已取消',
}

// 降级原因字典（U5：覆盖护栏键、预算/超时/无数据/轮次上限等内部英文原因码，绝不直出英文）。
const DEGRADED_REASON_LABELS = {
  ...GUARDRAIL_LABELS,
  TIMEOUT: '执行超时',
  BUDGET_EXCEEDED: '超出运行预算',
  NO_DATA: '当前范围暂无可分析数据',
  EXPERT_ROUND_LIMIT: '专家工具调用达到轮次上限',
  FACT_GATE_REJECTED: '事实一致性门禁未通过',
  FACT_CHECK_FAILED: '事实核验未通过',
  PROVIDER_ERROR: '模型服务异常',
  PROVIDER_UNAVAILABLE: '模型服务暂不可用',
  MODEL_ERROR: '模型响应异常',
  RATE_LIMITED: '模型请求频率受限',
  CIRCUIT_OPEN: '模型服务熔断保护',
  ROUTING_ERROR: '调度路由异常',
  EMPTY_DELIVERY: '未生成有效交付物',
  PARSE_ERROR: '模型输出解析失败',
  TOOL_ERROR: '数据查询工具异常',
  PARTIAL: '部分数据暂不可用',
  RAG_UNAVAILABLE: '知识库暂不可用',
  PARTIAL_FACTS: '部分事实缺失',
  NO_DELIVERY: '未生成有效交付物',
  SCOPE_UNAVAILABLE: '身份范围不可用',
  INVALID_REQUEST: '请求参数无效',
  AGENT_FAILURE: '执行失败',
}

// 图节点 / 角色卡标识符字典（U5：覆盖 agent-graphs.yml 全部 4 个调度器、15 个专家与 4 个终稿节点）。
const AGENT_NODE_LABELS = {
  ...FINAL_AUTHOR_LABELS,
  student_supervisor: '学员学习调度器',
  coach_supervisor: '教练教学调度器',
  school_supervisor: '驾校运营调度器',
  admin_supervisor: '平台治理调度器',
  supervisor: '主调度器',
  student_profile_expert: '学员档案专家',
  wrongbook_expert: '错题本分析专家',
  exam_stats_expert: '模拟考试统计专家',
  knowledge_expert: '题库知识检索专家',
  coach_roster_expert: '学员名册专家',
  theory_weakness_expert: '理论薄弱点专家',
  readiness_expert: '考试准备度专家',
  coach_knowledge_expert: '驾考知识检索专家',
  school_load_expert: '教练负载分析专家',
  school_review_expert: '教练评价分析专家',
  school_progress_expert: '学员进度风险专家',
  school_funnel_expert: '招生漏斗分析专家',
  platform_pulse_expert: '平台运营总览专家',
  data_quality_expert: '数据质量检查专家',
  ai_governance_expert: 'AI 治理检查专家',
  fact_expert: '事实核查专家',
  final_author: '终稿生成节点',
  tool_node: '工具执行节点',
  compat_formatter: '兼容格式化节点',
  guardrail: '安全护栏',
  async_queue: '异步排队',
  run_store: '结果持久化',
  FINISH: '完成调度',
}

// 内部工具标识符字典（U5：大小写无关查找，覆盖四角色全部只读事实与检索工具）。
const TOOL_NAME_LABELS = {
  STUDENT_PROFILE: '学员学习档案查询',
  WRONG_BOOK: '错题本统计',
  MOCK_EXAM_STATS: '模拟考试统计',
  KNOWLEDGE_SEARCH: '题库知识检索',
  COACH_FACTS: '教练学员事实查询',
  COACH_STUDENTS: '教练学员名单查询',
  COACH_THEORY_STATS: '学员理论练习统计',
  COACH_THEORY_WEAKNESS: '学员理论薄弱项分析',
  COACH_READINESS: '考试准备度评估',
  SCHOOL_FACTS: '驾校基础事实查询',
  SCHOOL_COACH_LOAD: '驾校教练负载查询',
  SCHOOL_COACH_REVIEWS: '驾校教练评价查询',
  SCHOOL_STUDENT_THEORY: '驾校学员理论进度查询',
  SCHOOL_ENROLLMENT_FUNNEL: '驾校报名漏斗分析',
  ADMIN_FACTS: '平台聚合事实查询',
  ADMIN_ONBOARDING: '平台入驻统计查询',
  ADMIN_ENROLLMENT: '平台报名统计查询',
  ADMIN_DATA_QUALITY: '平台数据质量检查',
  ADMIN_AI_GOVERNANCE: 'AI 治理指标检查',
  STUDENT_PROGRESS: '学员进度查询',
}

const RESULT_STATE_LABELS = {
  ANALYZED: '已分析',
  NO_DATA: '暂无数据',
  PARTIAL: '部分完成',
  FAILED: '失败',
  DEGRADED: '已降级',
  SUCCEEDED: '已完成',
  RUNNING: '执行中',
}

const USAGE_SOURCE_LABELS = {
  provider: '模型返回',
  PROVIDER: '模型返回',
  estimate: '本地估算',
  ESTIMATE: '本地估算',
  mixed: '混合口径',
  MIXED: '混合口径',
  none: '无',
  unknown: '未知',
}

const SPAN_TYPE_LABELS = {
  QUEUE: '异步排队',
  ROUTE: '调度路由',
  EXPERT: '专家分析',
  TOOL: '工具调用',
  FINAL_AUTHOR: '终稿撰写',
  FORMAT: '兼容格式化',
  VERIFY: '事实核验',
  PERSIST: '结果落库',
}

const SPAN_STATUS_LABELS = {
  STARTED: '已开始',
  SUCCEEDED: '成功',
  FAILED: '失败',
  SKIPPED: '已跳过',
}

const OUTPUT_KEY_LABELS = {
  student_profile_digest: '学员档案摘要',
  wrongbook_digest: '错题本摘要',
  exam_stats_digest: '模拟考试统计摘要',
  knowledge_evidence: '题库检索证据',
  student_study_plan: '学员练习计划',
  coach_roster_digest: '学员名册摘要',
  coach_theory_digest: '学员理论薄弱点摘要',
  coach_readiness_digest: '考试准备度摘要',
  coach_knowledge_evidence: '教学知识检索证据',
  coach_teaching_report: '教练教学计划',
  school_load_digest: '教练负载摘要',
  school_review_digest: '教练评价摘要',
  school_progress_digest: '学员进度风险摘要',
  school_funnel_digest: '招生漏斗摘要',
  school_operation_report: '驾校运营报告',
  admin_pulse_digest: '平台运营总览摘要',
  admin_data_quality_digest: '数据质量检查摘要',
  admin_ai_governance_digest: 'AI 治理检查摘要',
  admin_governance_report: '平台治理报告',
  final_output: '终稿输出',
  compat_output: '兼容输出',
}

const HAS_CJK_RE = /[\u4e00-\u9fff]/

function lookupCaseInsensitive(dict, raw) {
  if (Object.prototype.hasOwnProperty.call(dict, raw)) return dict[raw]
  const upper = raw.toUpperCase()
  if (Object.prototype.hasOwnProperty.call(dict, upper)) return dict[upper]
  const lower = raw.toLowerCase()
  if (Object.prototype.hasOwnProperty.call(dict, lower)) return dict[lower]
  return ''
}

export function formatRole(roleCode) {
  if (roleCode === null || roleCode === undefined) return '—'
  const text = String(roleCode).trim()
  if (!text) return '—'
  return ROLE_LABELS[text] || ROLE_LABELS[text.toUpperCase()] || text
}

export function formatStatus(status) {
  return STATUS_LABELS[status] || status || '—'
}

export function formatSubject(subject) {
  return SUBJECT_LABELS[subject] || subject || '—'
}

export function formatGraphId(graphId) {
  return GRAPH_ID_LABELS[graphId] || graphId || '—'
}

export function formatFinalAuthor(finalAuthor) {
  return FINAL_AUTHOR_LABELS[finalAuthor] || AGENT_NODE_LABELS[finalAuthor] || finalAuthor || '—'
}

export function formatGuardrailKind(guardrailKind) {
  const text = guardrailKind === null || guardrailKind === undefined ? '' : String(guardrailKind)
  if (!text) return '—'
  // 字典命中的用具名说法；其余一律落到通用中文说法 —— **永不直出原值**。
  // 分类值不是 graphId / finalAuthor 那类"标识符值"（那两个按 §4.3 保留英文兜底）：
  // 它是内部实现细节，直出就等于把英文漏回页面，而枚举永远追不上未来新增的分类。
  return GUARDRAIL_LABELS[guardrailKind] || UNKNOWN_FAILURE_LABEL
}

export function formatPriorityLevel(level) {
  return PRIORITY_LEVEL_LABELS[level] || level || '—'
}

export function formatStepStatus(status) {
  if (status === null || status === undefined) return '—'
  const text = String(status).trim()
  if (!text) return '—'
  const mapped = lookupCaseInsensitive(STEP_STATUS_LABELS, text)
  if (mapped) return mapped
  return HAS_CJK_RE.test(text) ? text : '未知状态'
}

export function formatDegradedReason(reason) {
  if (reason === null || reason === undefined) return ''
  const raw = String(reason).trim()
  if (!raw) return ''
  const cleaned = raw.replace(/^已降级[：:]\s*/, '').trim()
  if (!cleaned) return ''
  const direct = lookupCaseInsensitive(DEGRADED_REASON_LABELS, cleaned)
  if (direct) return direct
  if (HAS_CJK_RE.test(cleaned)) {
    let normalized = cleaned
    for (const [key, label] of Object.entries(DEGRADED_REASON_LABELS)) {
      if (!/^[A-Za-z0-9_]+$/.test(key) || key.length < 4) continue
      const pattern = new RegExp(`\\b${key}\\b`, 'g')
      normalized = normalized.replace(pattern, label)
    }
    return normalized
  }
  return UNKNOWN_FAILURE_LABEL
}

export function formatAgentNode(node, emptyMarker = '-') {
  if (node === null || node === undefined) return emptyMarker
  const text = String(node).trim()
  if (!text) return emptyMarker
  const mapped = lookupCaseInsensitive(AGENT_NODE_LABELS, text)
  if (mapped) return mapped
  return HAS_CJK_RE.test(text) ? text : '其他节点'
}

export function formatToolName(tool, emptyMarker = '-') {
  if (tool === null || tool === undefined) return emptyMarker
  const text = String(tool).trim()
  if (!text) return emptyMarker
  const mapped = lookupCaseInsensitive(TOOL_NAME_LABELS, text)
    || lookupCaseInsensitive(AGENT_NODE_LABELS, text)
  if (mapped) return mapped
  return HAS_CJK_RE.test(text) ? text : '其他工具'
}

export function formatResultState(state) {
  if (state === null || state === undefined) return ''
  const text = String(state).trim()
  if (!text) return ''
  const mapped = lookupCaseInsensitive(RESULT_STATE_LABELS, text)
  if (mapped) return mapped
  return HAS_CJK_RE.test(text) ? text : '未知状态'
}

export function formatUsageSource(source, emptyMarker = '-') {
  if (source === null || source === undefined) return emptyMarker
  const text = String(source).trim()
  if (!text) return emptyMarker
  const mapped = lookupCaseInsensitive(USAGE_SOURCE_LABELS, text)
  if (mapped) return mapped
  return HAS_CJK_RE.test(text) ? text : '未知'
}

export function formatSpanType(spanType, emptyMarker = '未知') {
  if (spanType === null || spanType === undefined) return emptyMarker
  const text = String(spanType).trim()
  if (!text) return emptyMarker
  const mapped = lookupCaseInsensitive(SPAN_TYPE_LABELS, text)
  if (mapped) return mapped
  return HAS_CJK_RE.test(text) ? text : '未知阶段'
}

export function formatSpanStatus(status, emptyMarker = '未知') {
  if (status === null || status === undefined) return emptyMarker
  const text = String(status).trim()
  if (!text) return emptyMarker
  const mapped = lookupCaseInsensitive(SPAN_STATUS_LABELS, text)
  if (mapped) return mapped
  return HAS_CJK_RE.test(text) ? text : '未知状态'
}

export function formatOutputKey(key, emptyMarker = '-') {
  if (key === null || key === undefined) return emptyMarker
  const text = String(key).trim()
  if (!text) return emptyMarker
  const mapped = lookupCaseInsensitive(OUTPUT_KEY_LABELS, text)
  if (mapped) return mapped
  return HAS_CJK_RE.test(text) ? text : '输出项'
}

/**
 * 聚合类别 → 中文类别名。**未命中返回空串**（调用方据此丢弃该行：白名单之外的类别不渲染）。
 *
 * 这与 `formatGuardrailKind` 的"永不直出原值"是同一条纪律，只是返回空串而不是通用兜底说法 ——
 * 事实列表宁可少一行，也不把内部类别键印给用户。
 */
export function formatAggregateCategory(category) {
  if (category === null || category === undefined) return ''
  return AGGREGATE_CATEGORY_LABELS[String(category).trim()] || ''
}

/**
 * 聚合值 → 中文说法。**未命中返回空串**（比率字面量与未识别取值不印「状态」那一行）。
 *
 * `REJECTED` 带类别：考试侧「未通过」、其余「已拒绝」——与服务端 `displayAggregateValue` 逐字同口径，
 * 也与事实门禁授权的状态词一致。
 */
const ALERT_TYPE_LABELS = {
  MONITOR_ALERT: '系统实时监测',
  ACTION_REMINDER: '督促提醒',
  PLATFORM_FEEDBACK: '平台反馈通知',
}

const FEEDBACK_STATUS_LABELS = {
  SUBMITTED: '待受理',
  IN_PROGRESS: '处理中',
  REPLIED: '已回复',
  RESOLVED: '已解决',
}

const FEEDBACK_URGENCY_LABELS = {
  NORMAL: '普通',
  URGENT: '紧急',
}

export { ALERT_TYPE_LABELS, FEEDBACK_STATUS_LABELS, FEEDBACK_URGENCY_LABELS }

export function formatAlertType(type) {
  if (!type) return '系统提醒'
  return ALERT_TYPE_LABELS[String(type).trim().toUpperCase()] || '系统提醒'
}

export function formatFeedbackStatus(status) {
  if (!status) return '—'
  return FEEDBACK_STATUS_LABELS[String(status).trim().toUpperCase()] || status
}

export function formatFeedbackUrgency(urgency) {
  if (!urgency) return '普通'
  return FEEDBACK_URGENCY_LABELS[String(urgency).trim().toUpperCase()] || urgency
}

export function formatAggregateValue(category, value) {
  if (value === null || value === undefined) return ''
  const text = String(value).trim()
  if (!text) return ''
  if (text.toUpperCase() === 'REJECTED') {
    const key = category === null || category === undefined ? '' : String(category).trim().toLowerCase()
    return EXAM_STATUS_AGGREGATE_CATEGORIES.includes(key) ? '未通过' : '已拒绝'
  }
  return AGGREGATE_VALUE_LABELS[text.toUpperCase()] || ''
}

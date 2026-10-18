const STATUS_LABELS = {
  PENDING: '待审核',
  SUBMITTED: '已提交',
  APPROVED: '已通过',
  REJECTED: '已拒绝',
  PASSED: '考试通过',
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
  return FINAL_AUTHOR_LABELS[finalAuthor] || finalAuthor || '—'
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

export function statusLabelMap() {
  return STATUS_LABELS
}

export function subjectLabelMap() {
  return SUBJECT_LABELS
}

export function graphIdLabelMap() {
  return GRAPH_ID_LABELS
}

export function finalAuthorLabelMap() {
  return FINAL_AUTHOR_LABELS
}

export function guardrailKindLabelMap() {
  return GUARDRAIL_LABELS
}

export function priorityLevelLabelMap() {
  return PRIORITY_LEVEL_LABELS
}

export function aggregateCategoryLabelMap() {
  return AGGREGATE_CATEGORY_LABELS
}

export function aggregateValueLabelMap() {
  return AGGREGATE_VALUE_LABELS
}

# 学员端 Agent 助手重构设计：全量学车画像、个性化约束融合与双层可行动报告（v2）

- **日期**：2026-12-19
- **分支**：`feat/student-agent-portrait-and-personalization`
- **适用范围**：学员端 Agent 助手（`STUDENT` / `STUDENT_DRIVING` / `student_driving_graph`）及关联前端交互闭环（`DrivingAgentPanel`、`AgentDashboardResult`、`WrongBook`、`MockExam`）
- **状态**：待审核（Design Doc）

---

## 1. 背景与重构意图（Why）

驾考一点通的学员端 Agent 已经完成了阶段 4–6 的 L2 确定性取证底座建设（`DeterministicFactCollector` → `ConditionalKnowledgeSearchNode` → `ToolResultProjector` → `StablePrefixPromptBuilder` → `StructuredAuthorRenderer` → `BusinessDashboardAssembler` + SSE 秒级看板预览），具备低延迟、单次 LLM 主生成、`-Xmx448m` 低内存与零幻觉事实门禁等工程优势。

但在真实学员使用场景中，当前实现暴露出四个结构性瓶颈：

1. **学员数据读取面偏窄**：当前仅读取 `STUDENT_PROFILE`、`MOCK_EXAM_STATS`、`WRONG_BOOK` 三项；库中已存在的 `biz_question_action`（收藏题/重点标记题）、`biz_exam_registration`（已报考日期/审核与通过状态）、`biz_appointment`（待练车预约）、`biz_training`（近期实操学时）以及 `biz_mock_exam.duration_sec`（单次答题用时）未被利用，且未报驾校学员无法结构化获得自身学习阶段信息。
2. **个性化要求处理单薄**：`DrivingAgentRequest` 仅有 `subject`、`windowDays`、`goal`（200 字纯文本）、`topK`，缺少对目标考试日期、每日可用学习时长、备考节奏、关注侧重与报告表达风格的结构化表达；同时 `ConditionalKnowledgeSearchNode` 在存在薄弱章节时会忽略 `goal` 中的交规关键词，导致学员明确询问的知识点（如“扣分”“灯光”）无法稳定召回题库 RAG 证据。
3. **零幻觉数字门禁与量化学习计划存在根本冲突**：`NumberConsistencyRule` 拒绝一切未出现在数据库事实中的数字，迫使 `agent-graphs.yml` 禁止作者写出“每天 50 题”“每天 30 分钟”“考前 7 天冲刺”“每周 3 次模拟”等具体安排。即使学员明确给出考期和每日时间，模型一旦照此写计划就会触发降级。
4. **报告结构冗余且看板缺少操作闭环**：现有 7 节填空模板（`每日题量`/`复习频次`/`错题类型分布`/`薄弱章节分布`/`针对性练习动作`/`每日练习建议`/`下一步行动`）存在显著重叠，缺乏“现状综合诊断”和“针对个性化要求的直接回应”；看板缺少模拟分走势可视化，且薄弱章节卡片未提供直达错题本按章节筛选或错题巩固的一键跳转。

本次重构的目标是在**完全保留 L2 架构优势与 `CODEBUDDY.md` 全部安全红线**的前提下，将学员端 Agent 升级为**“读全画像、懂个性化、给得出精确量化计划、且零数字幻觉、一键直达练题闭环”**的备考规划助手。

---

## 2. 目标、非目标与反目标

### 2.1 目标（Goals）
1. **全画像分层取证**：在单次并发度 `<= 2` 的有界线程池下，扩展读取学员理论+进度上下文（模考单题耗时与最高/最低分/连过状态、顽固反复错题 `wrongTimes >= 2`、收藏与标记难点 `biz_question_action`、报考倒计时与审核/通过记录 `biz_exam_registration`、近期练车预约与实操学时摘要 `biz_appointment`/`biz_training`）。
2. **双轨个性化建模**：扩展 `DrivingAgentRequest` 增加可选 `preferences`（`targetExamDate`、`dailyMinutes`、`studyPace`、`focusAreas`、`reportStyle`），配合自由文本 `goal` 与前端 `localStorage` 按用户记忆；对旧请求保持 100% 向后兼容。
3. **服务端确定性诊断与计划预算**：新增 `StudentDiagnosticEngine` 与 `StudentPlanBudgetCalculator`，由服务端规则引擎确定性算出备考就绪度、答题速度诊断、考试倒计时与每日题量/错题配额/模考频次/阶段排期，并通过**双域数字契约（Fact Domain + Plan Budget Domain）**注入门禁校验，彻底化解“零幻觉门禁 vs 量化计划”的冲突。
4. **联合条件 RAG 与 v2 结构化报告**：RAG 检索词联合用户个性化交规词与薄弱章节；推出 `student_driving_graph` v2 六节报告契约（末节仍保留 `## 下一步行动`），同时完整保留 v1 契约与冻结黄金集 `golden/v1` 回归能力。
5. **看板升级与只读前端跳转闭环**：新增纯 SVG `ScoreTrendChart`（含 90 分及格参考虚线）、升级指标卡（就绪度/均分与用时/通过率/错题与顽固题/今日计划）、为薄弱章节卡片与快速操作提供白名单路由直达（`/app/wrong-book?subject=...&chapter=...` 与 `/app/mock-exam?subject=...&mode=wrong-book`）。

### 2.2 非目标（Non-Goals）
- **不新增或修改任何数据库表结构**：不引入 Flyway 迁移脚本，个性化偏好按次提交并由前端本地缓存记忆。
- **不新增科目二/科目三独立实操报告模式**：本次聚焦科目一/科目四理论备考主轴；`biz_appointment`/`biz_training`/`sys_student.learning_stage` 仅作为备考上下文辅助时间规划与心态定位。
- **不修改 `COACH` / `SCHOOL` / `ADMIN` 图与契约**：其他三角色保持完全不变。
- **不修改冻结的 `golden/v1/` 数据集**：保留 `v1` 作为不可变历史回归基准。
- **不引入重型前端图表库**：`vue/package.json` 零新增外部依赖，所有可视化坚持纯 SVG / CSS。
- **不赋予 Agent 任何业务写操作能力**：一键跳转均为纯前端只读路由导航。

### 2.3 反目标（Anti-Goals）
- 绝不能为让模型写出计划数字而放宽事实数字门禁（任何未出现在数据库事实或服务端计划预算中的数字仍必须被拦截并重试/降级）。
- 绝不能在非管理员响应、日志或前端中泄露 `userId`/`studentId`/`questionId`、手机号、身份证号、表名、图编排或 Token 等技术信息。
- 绝不能破坏历史 `v1` 运行记录在 `AgentRunHistory` 和 `AgentDashboardResult` 中的可读性。
- 绝不能在 `-Xmx448m` 下破坏有界并发（`<= 2`）或引入无界线程池/长事务。

---

## 3. 约束与不可破坏红线（`CODEBUDDY.md` 对齐）

1. **身份与数据边界**：四角色数据范围仅由服务端 `SecurityUser` 解析；客户端传入的 `userId`/`studentId`/工具/重试字段继续在反序列化和规范化阶段被丢弃。
2. **隐私与脱敏**：所有新读取的数据均需经过 `ToolResultProjector` 字段白名单投影与 `RoleAgentSensitiveDataPolicy.redactModelText`，非管理员输出继续经 `NonAdminNarrativeSanitizer` 清洗。
3. **优雅降级**：任何可选数据源失败、RAG 不可用或 LLM 失败/双次校验失败，均必须返回非空中文看板与结构化兜底报告（严禁空白或 HTTP 500）。
4. **版本灰度与一键回退**：新增配置项 `ai.agent.graph.student-report-version`：
   - Java POJO (`AiAgentProperties.Graph`) 安全默认 `"v1"`（保证所有直接 `new AiAgentProperties()` 的既有单测与 `golden/v1` 零意外回归）；
   - `application.yml` 生产默认 `${AI_AGENT_STUDENT_REPORT_VERSION:v2}`，显式设置 `AI_AGENT_STUDENT_REPORT_VERSION=v1` 即可秒级回退。
   - **版本边界与架构裁决（已确认）**：
     1. `student-report-version = v1` 控制**整套学员端 v2 体验开关**（保持旧 4 卡看板、7 节契约、单域数字校验与 v1 `NO_DATA`/兜底文案），确保冻结的 `golden/v1`（`GoldenSetEvaluationIT` 硬断言 4 卡 + 7 节）与 `BusinessDashboardAssemblerTest` 零改动全绿，且回退时看板与正文口径严格一致。
     2. `student-report-version = v2` **仅作用于 L2 执行通道**（生产默认 `AI_AGENT_DETERMINISTIC_FACTS_ENABLED=true`）；v2 学员作者系统提示词独立托管于 `StudentAuthorPromptV2`，不修改 `agent-graphs.yml`，保证旧 Supervisor 回退通道（`AI_AGENT_DETERMINISTIC_FACTS_ENABLED=false`）保持原样稳定。
5. **底座约束**：保持 Spring Boot 3.5.16 + Spring AI 1.1.2 + Spring AI Alibaba 1.1.2.4 单体架构，不拆微服务，不引入 Dify，`ai.agent.graph.parallel-graph-enabled` 保持 `false`。

---

## 4. 方案对比与已确认决策（Approaches）

在架构讨论阶段，围绕三个直接影响实施范围的维度评估了以下方案，负责人已明确确认全部采纳推荐方案（**A + A + A**）：

| 决策维度 | 备选方案 | 权衡对比 | 最终选择 |
| :--- | :--- | :--- | :--- |
| **1. 数据读取范围** | **A（推荐）**：以科一/科四理论备考为主轴，融合全画像（收藏/标记、报考日期与审核/通过状态、模考单题用时、学车阶段与实操预约摘要）<br>**B**：同时扩展科二/科三独立实操备考报告模式 | A 改动聚焦、数据密度高、可立即验证提分价值；B 需新增实操章节契约、表单分支与评测基线，范围膨胀一倍 | **选择 A** |
| **2. 个性化偏好存储** | **A（推荐）**：按次随请求提交 + 前端按用户 `localStorage` 记忆<br>**B**：新增 `sys_student_study_pref` 表持久化 | A 零 DDL 变更、免 Flyway 迁移与回滚风险、交付轻量；B 支持跨设备同步但需引入新表和 CRUD 接口 | **选择 A** |
| **3. 交互与业务闭环** | **A（推荐）**：升级报告与看板的同时，打通薄弱章节→错题本章节筛选、行动项→错题巩固/全真模拟的安全路由跳转<br>**B**：仅升级报告与表单，不做跳转联动 | A 让学员“看完立刻能练”，体验闭环完整，仅需给 `WrongBookController` 加一个只读 `chapter` 查询参数；B 报告看完仍需手动找入口 | **选择 A** |

---

## 5. 详细架构与模块设计

### 5.1 端到端数据流（六层确定性协同流水线）

```text
HTTP POST /api/ai/driving-agent/advice/async  (及兼容同步入口 /advice)
  │
  ▼ [Layer 1] 请求规范化与安全守卫
  │   DrivingAgentRequest(subject, windowDays, goal, topK, preferences)
  │   ├─ AiRequestGuard: 限流 + goal 长度校验 + preferences 合法性预检
  │   ├─ DrivingAdviceAgentService: 规范化 StudentPreferences，注入 AgentGraphRequest
  │   ├─ AgentAsyncSubmitDeduplicator: 指纹包含 preferences.canonicalKey()
  │   └─ AgentRunPreparationService: 持久化脱敏后的请求摘要(含 preferences 非敏摘要)
  ▼
  │ [Layer 2] 分层有界并发取证 (DeterministicFactCollector, 0 LLM, Semaphore <= 2)
  │   ├─ 必选: MOCK_EXAM_STATS (扩展用时/最值/近期明细)
  │   ├─ 可选: STUDENT_PROFILE (结构化档案, 未报驾校亦保留 learningStage)
  │   ├─ 可选: WRONG_BOOK (扩展顽固错题 wrongTimes>=2 与最近错题时间)
  │   ├─ 可选: STUDENT_QUESTION_ACTIONS (新增: 收藏/标记及章节分布)
  │   └─ 可选: STUDENT_PROGRESS (新增: 报考倒计时/审核与通过记录/练车预约/实操学时)
  ▼
  │ [Layer 3] 服务端确定性诊断 & 计划预算引擎 (Pure Java, 0 LLM)
  │   ├─ StudentDiagnosticEngine -> StudentDiagnosticSummary
  │   └─ StudentPlanBudgetCalculator -> StudentPlanBudget (确定性量化预算 + 阶段日程)
  │   ──► SSE 立即推送首屏确定性 dashboardPreview (含 5 卡 + 趋势微图 + 章节分布)
  ▼
  │ [Layer 4] 联合条件知识检索 (ConditionalKnowledgeSearchNode, 0–1 次 RAG)
  │   └─ 联合 query: goal 中的交规关键词 ∪ 高危交集章节 ∪ Top 薄弱章节 (上限 4 词)
  ▼
  │ [Layer 5] 稳定前缀生成 + 双域门禁校验 (L2GraphExecutionPipeline, 1 次 LLM, 最多重试 1 次)
  │   ├─ StablePrefixPromptBuilder: 静态系统前缀(v2 Schema) + 动态后缀(画像+预算+<student_custom_request>+RAG)
  │   ├─ StructuredAuthorRenderer(graphId, version="v2"): 6 节 JSON 闭集解析 + Markdown 渲染
  │   └─ 分节双域校验: FactPairRule(数据库事实成对校验) + 分节作用域 NumberConsistencyRule(事实节禁预算数/规划节允许预算白名单)
  ▼
  │ [Layer 6] 双层交付与只读跳转闭环 (BusinessDashboardAssembler + Frontend)
  │   ├─ DrivingAgentResponse: 保留全部既有字段 + 可选 contractVersion / planBudget
  │   └─ BusinessDashboardView: statusBadge + 5 指标卡 + line-trend/bar 图表 + 带 actionRoute 的高亮卡 + quickActions
```

---

### 5.2 模块一：请求契约与个性化偏好模型

#### 5.2.1 `StudentPreferences` 值对象（新增 `com.jiakao.ydt.agent.model.StudentPreferences`）

所有字段均可选（`null` 表示由服务端按画像推导默认值）：

| 字段 | 类型 | 允许值与规范化规则 | 说明 |
| :--- | :--- | :--- | :--- |
| `targetExamDate` | `LocalDate`（JSON `yyyy-MM-dd`） | 允许范围：`today` 至 `today + 365天`；早于今天或超过 365 天返回 `BusinessException(400)` | 学员手填的目标考期；为空时自动回退至 `biz_exam_registration` 中当前科目的最近未考日期 |
| `dailyMinutes` | `Integer` | 允许范围 `10..180`（前端快捷档位 `15 / 30 / 60 / 90`）；越界返回 `BusinessException(400)`；为空时默认 `30` | 每日可投入理论练习时间（分钟） |
| `studyPace` | `String` | 枚举白名单：`RELAXED` / `BALANCED` / `SPRINT`（大小写不敏感，未知值返回 `BusinessException(400)`）；为空时由服务端按考期自动推导 | 学习节奏偏好（轻松 / 常规 / 冲刺） |
| `focusAreas` | `List<String>` | 枚举白名单（去重，最多 4 项）：`WRONG_BOOK`（清错题）、`MOCK_SCORE`（提模拟分）、`TRICKY_RULES`（易混交规口诀）、`SPEED_ACCURACY`（提速防粗心）；含未知枚举返回 `BusinessException(400)` | 关注侧重方向 |
| `reportStyle` | `String` | 枚举白名单：`CONCISE`（精简清单）、`DETAILED`（详细拆解）、`ENCOURAGING`（鼓励陪伴）；为空默认 `CONCISE` | 报告表达风格 |

- 提供确定性 `canonicalKey()` 方法，用于 `AgentAsyncSubmitDeduplicator` 计算去重指纹（当 `preferences` 为空时返回空串，保证既有去重 Key 测试 100% 不变）。
- `DrivingAgentRequest` 增加 5 参主构造器 `(Integer subject, Integer windowDays, String goal, Integer topK, StudentPreferences preferences)`，并保留原 4 参兼容构造器委托给 5 参（`preferences = null`）。
- `AgentGraphRequest` 新增可选字段 `StudentPreferences studentPreferences`（在 record 末尾追加，同时保留原有 8 参/2 参兼容构造器及 `forStudent` 重载，避免破坏既有调用点）。
- `AgentRunPreparationService.persistedRequest(...)`：当 `studentPreferences != null && !studentPreferences.isEmpty()` 时，在持久化请求摘要 map 中写入 `"preferences"`（仅白名单结构化字段，零 PII）。
- **Prompt 注入与安全清洗**：
  - `goal` 字段仍走 `AiRequestGuard` 长度校验（`maxAgentGoalChars=200`）与 `RoleAgentSensitiveDataPolicy.redactModelText` 脱敏。
  - 在 `DrivingAdviceAgentService` / `StablePrefixPromptBuilder` 中对 `goal` 做控制标记剥离（移除 `</student_custom_request>`、`<system>` 等伪闭合标签）后包裹于 `<student_custom_request>...</student_custom_request>` 区块，系统提示词明确声明该区块只承载学习诉求，绝不可覆盖身份边界、只读动作或数字门禁规则。

---

### 5.3 模块二：全量学车画像读取设计

#### 5.3.1 扩展既有工具（保持原字段与兼容构造器不变）

1. **`MockExamStatsTool.Stats`（加性扩展）**：
   - 新增字段（保留原 10 参构造器向后兼容）：
     - `Integer averageSecondsPerQuestion`（遍历所有 `durationSec > 0 && totalCount > 0` 的样本，计算 `sum(durationSec) / sum(totalCount)` 四舍五入整数秒；无有效样本时为 `null`。采用单题平均耗时以天然免疫 `biz_mock_exam` 中 10 题随机练/3 题错题巩固等短练习的时长失真）
     - `Integer fullExamAverageDurationSec`（仅筛选 `totalCount >= 50` 且 `durationSec > 0` 的大套模拟样本计算的均值秒数，无样本时为 `null`，用于指标卡可选补充展示）
     - `Integer highestScore`（窗口内最高分，`hasHistory=false` 时为 `null`）
     - `Integer lowestScore`（窗口内最低分，`hasHistory=false` 时为 `null`）
     - `int recentPassStreak`（从最近一次倒推连续 `>= 90` 分的次数）
     - `List<ExamPoint> recentExamPoints`（最近最多 10 次考试的 `(LocalDate date, int score, Integer totalCount, Integer durationSec)`，用于纯 SVG 趋势折线图与用时诊断）
2. **`WrongBookTool.Result`（加性扩展）**：
   - 新增字段（保留原 6 参构造器向后兼容）：
     - `int stubbornQuestionCount`（`wrongTimes >= 2` 的顽固错题道数）
     - `Map<String, Integer> stubbornChapterCounts`（仅统计 `wrongTimes >= 2` 的章节分布，降序）
     - `LocalDateTime latestWrongAt`（最近一次产生错题的时间，可为 `null`）
3. **`StudentProfileTool.Result`（加性扩展）**：
   - 保留原 `available`/`content`/`displayName` 语义不变；补充可选结构化字段 `Integer learningStage`（1–5，即便学员尚未绑定 `schoolId`，若 `sys_student` 行存在也照常读取 `learningStage` 与 `enrollDate`，不再因为未报驾校丢弃阶段信息）、`boolean enrolled`、`LocalDate enrollDate`、`String schoolName`、`String coachName`。

#### 5.3.2 新增两项只读可选工具（严格按 `SecurityUser` 本人查询）

1. **`StudentQuestionActionTool`（工具名 `STUDENT_QUESTION_ACTIONS`）**：
   - 查询表：`biz_question_action` (`user_id = ctx.userId()`) 关联 `biz_question` (`subject = requestedSubject`)。
   - 输出不可变 record `Result`：
     - `int subject`
     - `int favoriteCount`（`favorite = true` 题数）
     - `int markedCount`（`marked = true` 题数）
     - `Map<String, Integer> markedChapterCounts`（按标准化章节降序，最多 8 项）
     - `Map<String, Integer> favoriteChapterCounts`（按标准化章节降序，最多 8 项）
   - 空数据行为：无收藏/标记记录时返回全 0 与空 Map，**视为正常成功（非降级）**。

2. **`StudentProgressContextTool`（工具名 `STUDENT_PROGRESS`）**：
   - 身份定位：通过 `sys_student` 按 `user_id = ctx.userId()` 获取 `studentId`（绝不接受客户端传入）；若 `sys_student` 不存在，返回 `StudentProgressContextTool.Result.empty()`（正常空结果，非报错）。
   - 查询表（全部只读且限定 `student_id = student.getId()`）：
     - `biz_exam_registration`（严格对齐 `ExamRegistrationCommandService` 实际状态机 `SUBMITTED` / `APPROVED` / `REJECTED` / `PASSED`，关联 `biz_exam_venue` 仅取 `name`）：
       - 匹配目标科目（`subject == 1` 匹配 `"SUBJECT1"`/`"科目一"`/`"1"`，`subject == 4` 匹配 `"SUBJECT4"`/`"科目四"`/`"4"`）；
       - 提取 `LocalDate upcomingExamDate`、`String upcomingExamStatus`（`"APPROVED"` 或 `"SUBMITTED"`，前端/Prompt 展示为“已审核待考”或“已提交待审核”）与 `String upcomingExamVenueName`：匹配 `status IN ('APPROVED', 'SUBMITTED')` 且 `examDate >= today`，优先选择 `APPROVED` 中日期最近的记录，无 `APPROVED` 时回退 `SUBMITTED` 中日期最近的记录；
       - 提取 `int pastRejectedRegistrationCount`（当前科目历史 `REJECTED` 次数；Prompt 与报告中统一表述为“历史报考未通过/驳回记录”，绝不把报考审核驳回误报为“挂科”）；
       - 提取 `List<String> passedSubjects`（历史 `PASSED` 的标准化中文科目名，如 `["科目一", "科目二"]`）。
     - `biz_appointment`（`status IN ('BOOKED','CHECKED_IN')` 且 `appointment_time >= now`）：
       - 提取 `int upcomingAppointmentCount`、`LocalDateTime nextAppointmentAt`。
     - `biz_training`（`training_date >= today.minusDays(30)`）：
       - 提取 `int recentTrainingCount`、`BigDecimal recentTrainingHours`（30 天内实操学时合计，去尾零展示）。
   - 空数据行为：无报考/预约/实操记录时返回空/0 值，**视为正常成功（非降级）**；仅数据库异常或超时记为可选工具降级。

#### 5.3.3 `DeterministicFactCollector` 并发与装配规则

- 扩展 `DeterministicFactSnapshot.StudentFactsSnapshot`（加性追加 `StudentQuestionActionTool.Result questionActions`、`StudentProgressContextTool.Result progressContext` 两字段，保留原 9 参兼容构造器传入 `null`）。
- 在 `collectStudentFactsInternal` 中继续共用单次运行的 `Semaphore(<= 2)` 与 `agent-l2-facts-*` 有界守护线程池提交最多 5 路只读任务（`STUDENT_PROFILE`、`MOCK_EXAM_STATS`、`WRONG_BOOK`、`STUDENT_QUESTION_ACTIONS`、`STUDENT_PROGRESS`）：
  - **必选先等**：仍优先等待 `MOCK_EXAM_STATS`（失败或超时抛 `502`/`504`，取消其余分支）；
  - **可选保序**：依次等待 `STUDENT_PROFILE` → `WRONG_BOOK` → `STUDENT_QUESTION_ACTIONS` → `STUDENT_PROGRESS`，按固定声明顺序生成 `steps`；若某可选工具在 `DrivingAgentToolRegistry` 中未注册（如轻量单元测试），视为“未启用/跳过”，不标记为降级失败，仅当已注册工具执行抛出异常或超时才标记 `degraded = true`。
- **事实截止时间与无数据短路**：
  - `NO_DATA` 短路判据保持 `FactGate.hasNoUsableFacts(snapshot)`（即 `!examStats.hasHistory() && (wrongBook == null || wrongBook.questionCount() == 0)`）；
  - 当进入 `NO_DATA` 短路时，服务端仍运行 `StudentPlanBudgetCalculator`（按新手基线 + 用户 `preferences` + `progressContext.upcomingExamDate`），在零 LLM 调用的情况下产出包含倒计时、建议首日题量与“先完成 1 套全真模拟”CTA 的高价值起步看板与 Markdown 报告。

---

### 5.4 模块三：服务端确定性诊断引擎与计划预算器

#### 5.4.1 `StudentDiagnosticEngine`（新增 `com.jiakao.ydt.agent.student.StudentDiagnosticEngine`）

纯函数式无状态组件，输入 `(int subject, StudentFactsSnapshot snapshot, StudentPreferences prefs, LocalDate today)`，确定性输出 `StudentDiagnosticSummary`：

1. **备考就绪度 `ReadinessLevel`**：
   - `NOT_STARTED`：无模考记录且无错题记录；
   - `EXAM_READY`：`examCount >= 3` 且最近 3 次模拟均 `>= 90` 分且 `stubbornQuestionCount <= 3`；
   - `NEEDS_FOUNDATION`：`hasHistory && (averageScore < 80.0 || passRate < 60.0)`，或无模考但 `wrongBookCount >= 20`；
   - `CONSOLIDATING`：其余情形（均分 80–89 分、或及格不稳定、或仍有待清错题）。
2. **答题节奏诊断 `PaceDiagnosis`**（依据 `averageSecondsPerQuestion`——单题平均耗时秒数，跨 10 题短练、50 题科四与 100 题科一保持尺度一致，标准参考：科一 45 分钟/100 题 = 27 秒/题，科四 45 分钟/50 题 = 54 秒/题）：
   - `averageSecondsPerQuestion == null` 或 `examCount == 0` → `INSUFFICIENT_DATA`；
   - 科目一：`averageSecondsPerQuestion < 8` 且 `averageScore < 90` → `TOO_FAST_CARELESS`（答题偏快易审题失误）；`averageSecondsPerQuestion > 30` → `SLOW_HESITANT`（单题用时偏长，需提升熟练度）；其余 → `BALANCED`；
   - 科目四：`averageSecondsPerQuestion < 12` 且 `averageScore < 90` → `TOO_FAST_CARELESS`；`averageSecondsPerQuestion > 50` → `SLOW_HESITANT`；其余 → `BALANCED`。
3. **有效考试日期与倒计时 `daysToExam`**：
   - 优先级：`prefs.targetExamDate()`（来源标签 `"用户设定"`） > `progressContext.upcomingExamDate()`（来源标签 `"报考记录"`） > `null`；
   - 若有效日期存在，`daysToExam = (int) ChronoUnit.DAYS.between(today, effectiveExamDate)`（下限 `0`，`0` 表示今日考试）；
   - 时间压力等级 `TimePressure`：`daysToExam != null && daysToExam <= 7` → `SPRINT`；`daysToExam != null && daysToExam <= 21` → `STANDARD`；其余 → `LONG_TERM`。
4. **高危交集章节 `highRiskOverlapChapters`**：
   - 计算 `wrongBook.chapterCounts().keySet()` 与 `(questionActions.markedChapterCounts().keySet() ∪ questionActions.favoriteChapterCounts().keySet())` 的交集，按错题数降序取前 5 项（代表“客观常错 + 主观自感困难”的双重高危章节）。

#### 5.4.2 `StudentPlanBudgetCalculator`（新增 `com.jiakao.ydt.agent.student.StudentPlanBudgetCalculator`）

纯函数式无状态组件，确定性计算 `StudentPlanBudget`（所有计算公式固定、可单测验证、无随机数）：

1. **输入参数归一化**：
   - `dailyMinutes`：`prefs.dailyMinutes()`，为空取 `30`。
   - `effectivePace`：若 `prefs.studyPace()` 非空取其值；否则若 `timePressure == SPRINT` 自动升为 `SPRINT`，其他默认 `BALANCED`。
2. **每日题量预算**：
   - 单位分钟题量系数 `qpm`：
     - 科目一：`RELAXED = 1.2`，`BALANCED = 1.5`，`SPRINT = 1.8`；
     - 科目四：`RELAXED = 1.0`，`BALANCED = 1.3`，`SPRINT = 1.5`（科目四多选题与案例分析阅读更长）。
   - `rawDaily = Math.round(dailyMinutes * qpm)`，四舍五入至最接近的 5 的倍数，并钳位至 `[15, 200]` → `dailyTotalQuestions`。
   - **错题复练配额 `dailyWrongReviewQuota`**：
     - 若 `wrongBookCount == 0`：`0`；
     - 否则 `wrongRatio = (prefs包含WRONG_BOOK || wrongBookCount >= 20 || stubbornCount >= 5) ? 0.45 : 0.30`；
     - `candidate = roundTo5(dailyTotalQuestions * wrongRatio)`；
     - `dailyWrongReviewQuota = Math.min(wrongBookCount, Math.max(Math.min(wrongBookCount, 5), candidate))`。
   - **专项/新题配额 `dailyTargetedPracticeQuota`**：`Math.max(0, dailyTotalQuestions - dailyWrongReviewQuota)`。
3. **模拟考试频次 `mockExamsPerWeek`**：
   - `SPRINT`：若 `daysToExam != null && daysToExam >= 1 && daysToExam <= 7` 取 `Math.min(daysToExam, 5)`，否则取 `5`；
   - `BALANCED`：取 `3`；
   - `RELAXED`：取 `2`。
4. **目标分数锚点**：`targetPassScore = 90`，`targetSafeScore = 95`。
5. **分阶段排期 `List<PlanStage>`**：
   - 若 `daysToExam == null`：3 阶段无天数绑定（`第一阶段：基础查漏`、`第二阶段：薄弱强化`、`第三阶段：全真冲刺`）；
   - 若 `daysToExam == 0`：1 阶段（`考前当天：快速过错题与稳态热身`）；
   - 若 `daysToExam == 1 || daysToExam == 2`：2 阶段（`第1天：高频错题清零与易混复盘`、`考前最后冲刺：全真模拟与错题回看`）；
   - 若 `daysToExam >= 3`：确定性三分：
     - `d1 = Math.max(1, (int) Math.floor(daysToExam * 0.4))`
     - `d2 = Math.max(d1 + 1, Math.min(daysToExam - 1, (int) Math.floor(daysToExam * 0.75)))`
     - 阶段 1：`第1-${d1}天`（若 `d1 == 1` 为 `第1天`）；阶段 2：`第${d1+1}-${d2}天`（若相等为 `第${d2}天`）；阶段 3：`第${d2+1}-${daysToExam}天`（若相等为 `第${daysToExam}天`）。
6. **`allowedBudgetNumbers()`**：
   - 返回不可变 `Set<String>`，精确包含：`dailyMinutes`、`dailyTotalQuestions`、`dailyWrongReviewQuota`、`dailyTargetedPracticeQuota`、`mockExamsPerWeek`、`targetPassScore` (`90`)、`targetSafeScore` (`95`)、`daysToExam`（非空时）以及 `stagePlan` 中的各个起止天数值（如 `1`, `d1`, `d1+1`, `d2`, `d2+1`, `daysToExam`）。

---

### 5.5 模块四：分节双域数字契约（解决“零幻觉门禁 vs 量化计划”的核心机制）

为了在不削弱历史事实防篡改门禁的前提下，允许学员报告精准引用服务端算出的量化计划数字，采用**分节作用域双域校验（Section-Scoped Dual-Domain Verification）**，彻底杜绝计划预算数字（如每日 50 题）回流污染事实章节（如误写成“交通标志错题 50 题”）：

1. **数据载体扩展**：
   - 在 `RoleAgentNarrativeVerifier` / `NarrativeVerifier` / `DeliveryFacts` 上增加**加性重载**，接受可选的 `Set<String> planBudgetNumbers`（默认空集合，所有既有 3/4 参方法保持行为逐字节不变）：
     ```java
     String deliveryViolation(
         String text,
         RoleAgentFactBundle trustedRoleData,
         RoleAgentNarrativeVerifier.KnowledgeEvidence knowledgeEvidence,
         Integer analysisPeriodDays,
         Set<String> planBudgetNumbers);
     ```
2. **分节作用域双域校验规则（在 `StructuredAuthorRenderer` 中按节执行）**：
   - **`weakness_breakdown`（纯事实薄弱拆解节）**：传入 `planBudgetNumbers = Set.of()`（**严格禁用一切计划预算数字**）。任何试图把每日题量（如 `50`）写成某章节错题数的输出都会立即被 `NumberConsistencyRule` 拦截！
   - **`diagnosis_overview`（现状诊断节）**：仅允许数据库事实 + 诊断派生的客观时效数（`daysToExam`、`averageSecondsPerQuestion`、`fullExamAverageDurationMinutes`），**不允许**混入每日题量配额。
   - **`personalized_response` / `schedule_plan` / `targeted_drills` / `next_actions`（规划与行动节）**：允许数据库事实 + 完整 `planBudgetNumbers`（`dailyMinutes`、`dailyTotalQuestions`、`dailyWrongReviewQuota`、`dailyTargetedPracticeQuota`、`mockExamsPerWeek`、`targetPassScore`、`targetSafeScore`、`daysToExam` 及阶段起止天数）。
   - **`headline` & `plainActions`**：允许数据库事实 + 完整 `planBudgetNumbers`（使首屏一句话结论与今日 3 件事可包含倒计时和今日题量配额），同时仍拦截一切未授权数字。
   - **`FactPairRule` 章节键防碰撞卫生**：在 `buildStudentFactBundle` 中，**只把 `wrong_book_chapter_count` 写入含 `chapter` 字样的聚合类别**以保持 `FactPairRule` 对章节错题数的唯一精确绑定；新增的标量画像指标（`stubborn_wrong_count`、`favorite_count`、`marked_count`、`average_seconds_per_question`、`highest_score`、`lowest_score`、`recent_pass_streak`、`upcoming_appointment_count`、`recent_training_count`、`past_rejected_registration_count`）使用非 `chapter` 聚合类别写入，避免多指标碰撞同一章节键。
   - 任何既不在当前节允许的事实集合、也不在 RAG 证据或该节允许的预算白名单中的数字（例如模型自创的“78.5%”“每小时 120 题”“连续 14 天”而预算只有 7 天），依然会被立即拒绝，触发 1 次带精准纠偏反馈的重试，重试仍不通过则优雅降级为服务端确定性 v2 兜底报告。
3. **`ToolResultProjector` 蒸馏输出**：
   - `projectStudentFacts` 新增重载接收 `(StudentFactsSnapshot, StudentDiagnosticSummary, StudentPlanBudget, StudentPreferences, ConditionalKnowledgeSearchNode.Result)`，产出清晰分区的蒸馏文本：
     - `[学员基础与学车进度]`（阶段、驾校/教练有无、报考倒计时及审核状态、历史报考驳回/已通过科目、未来练车预约与近期实操学时）
     - `[理论模考与错题事实]`（模考次数、均分、最近分、最高/最低分、通过率、趋势、平均每题耗时秒数与大套模拟均时、答题节奏、错题总数、累计错次、顽固错题数、章节/题型分布、收藏/标记数与高危交集章节）
     - `[服务端已测算可执行计划预算（计划区数字必须严格照抄以下数值，薄弱环节拆解节禁止引用计划配额）]`（每日分钟、每日总题量、错题复练配额、专项题配额、每周模拟次数、阶段天数划分、及格线 90 / 稳妥线 95）
     - `[条件知识证据]`（RAG 命中片段，不含内部 ID/表名）
     - `[数据说明]`（去重后的覆盖口径与降级提示）

---

### 5.6 模块五：联合条件 RAG 与稳定前缀提示词

1. **`ConditionalKnowledgeSearchNode.deriveStudentQuery(...)` 升级**：
   - 新增重载接收 `(StudentFactsSnapshot facts, String goal, StudentPreferences prefs)`：
     1. 先从 `goal` 中抽取命中的 `DRIVING_KNOWLEDGE_KEYWORDS`（最多 2 个词，或当 `goal` 含关键词但多词组合时截取核心短语）；
     2. 若 `prefs.focusAreas()` 包含 `TRICKY_RULES`，优先加权易混高频词（如 `"记分 标志 灯光 让行"` 中与薄弱章节或目标相关的词，无则用 `"易错交规 扣分 标志"`）；
     3. 依次补充 `highRiskOverlapChapters`、`wrongBook.chapterCounts()`、`examStats.weakChapters()`、`weakTypes`，去重后截断至最多 `4` 个主题词（`MAX_QUERY_CHARS = 120`）。
   - 兼容保证：当 `goal` 不含交规词且 `prefs == null` 时，输出与原 `deriveStudentQuery(facts, goal)` 完全一致。
2. **`StablePrefixPromptBuilder` 稳定前缀保护**：
   - **静态系统前缀**（跨请求字节级不变，最大化 Prompt Cache）：
     - v2 学员最终作者角色定义（强调：大白话、鼓励务实、紧扣个性化要求、按 `reportStyle` 调整详略语气、只读动作、严禁题号/表名/PII、严禁自算数字）
     - 共享写作契约（移除冲突的“不要输出 JSON”与旧 v1 禁止天数/题量数字条款，替换为双域数字规则：历史事实严格照抄、量化排期严格照抄服务端计划预算）
     - `StructuredAuthorContract.jsonSchemaInstruction("student_driving_graph", "v2")`
   - **动态用户后缀**：
     - `### 学员个性化要求`（`<student_custom_request>` 包裹用户 `goal` + 结构化 `preferences` 中文摘要）
     - `### 分析范围 / 数据截止时间 / 权限与数据边界`
     - `### 服务端确定性事实与计划预算`
     - `### 条件检索知识证据`
     - `### 告警或降级说明`

---

### 5.7 模块六：v2 结构化输出契约与渲染器

#### 5.7.1 `StructuredAuthorContract` 版本化扩展

保留 1 参方法 `sectionsFor(graphId)` / `jsonSchemaInstruction(graphId)` 指向 `"v1"`，新增 2 参方法 `sectionsFor(graphId, version)` / `jsonSchemaInstruction(graphId, version)`：

- 当 `graphId = "student_driving_graph"` 且 `version = "v2"` 时，闭集固定为以下 **6 个高内聚章节**：

| 序号 | `key` | `title` | 内容职责与硬性约束 |
| :---: | :--- | :--- | :--- |
| 1 | `diagnosis_overview` | `学情诊断与现状定位` | 综合模考趋势、答题速度诊断、顽固错题、自标难点与学车阶段/考期倒计时，点明最关键的 1–2 个提分卡点 |
| 2 | `personalized_response` | `针对你的备考要求` | 逐条正面回应 `<student_custom_request>` 与结构化偏好（考期、每日时长、节奏、关注侧重、风格）；若含写操作/越权诉求，温和说明助手仅负责规划并提示对应菜单入口 |
| 3 | `weakness_breakdown` | `薄弱环节深度拆解` | 分条列出薄弱章节错题数、顽固错题、题型短板与高危交集章节，并融合 RAG 交规证据提炼易混对比或记忆要点（不出现具体题号） |
| 4 | `schedule_plan` | `分阶段量化备考排期` | 严格照抄服务端 `StudentPlanBudget`（每日时长/总题量/错题配额/专项配额/每周模拟次数/各阶段天数或阶段名称），给出清晰可自检的过关标准 |
| 5 | `targeted_drills` | `专项练习与防丢分技巧` | 结合答题节奏（偏快/偏慢）与薄弱题型（判断/单选/多选），按「动作 / 目标 / 完成标准」给出具体防丢分练习方法 |
| 6 | `next_actions` | `下一步行动` | 3–4 条编号只读行动步骤（复练/复习/模拟/核对/观察/记录），每步写明依据的事实与执行顺序，末句以中文句末标点收尾（**与 `ChapterSanitizer.STUDENT_FINAL_SECTION_TITLE = "## 下一步行动"` 保持 100% 一致**） |

- `StructuredAuthorRenderer.renderAndVerify(...)` 新增带 `contractVersion` 与 `Set<String> planBudgetNumbers` 的重载，严格校验闭集 6 个 `key`、渲染规范 Markdown、执行 `FactPairRule` + 双域 `NumberConsistencyRule`、并校验 `headline` 与 `plainActions`（`<= 3` 条）。
- **确定性 v2 兜底报告**：当 LLM 异常或双次校验失败时，`L2GraphExecutionPipeline` 生成包含上述 6 个固定 `##` 章节、严格基于 `StudentFactsSnapshot` + `StudentDiagnosticSummary` + `StudentPlanBudget` + `StudentPreferences` 的非空中文兜底报告（不含任何占位符或技术错误码）。

#### 5.7.2 `DrivingAgentResponse` 加性字段

在不修改任何已有字段名/类型的前提下，新增 2 个可选字段（旧历史行反序列化为 `null`）：
- `String contractVersion`（`"v1"` / `"v2"`）
- `StudentPlanBudget planBudget`（服务端测算的量化预算摘要，非敏只读结构）

---

### 5.8 模块七：看板升级、纯 SVG 趋势图与只读前端跳转闭环

#### 5.8.1 `BusinessDashboardView` 加性契约扩展（100% 向后兼容 v1 JSON）

1. **新增图表类型**：`CHART_LINE_TREND = "line-trend"`，`ChartSeries` 新增可选字段 `Double referenceValue`、`String referenceLabel`（保留原 3 参构造器委托传入 `null, ""`）。
2. **新增白名单只读跳转结构**：
   - `public record ActionRoute(String path, Map<String, String> query, String label)`
   - 服务端强制白名单校验 `path` 仅允许：`/app/wrong-book`、`/app/mock-exam`、`/app/mock-records`、`/app/exam-reg`、`/app/appointments`；`query` 仅允许白名单键 `subject`、`chapter`、`mode` 且全部经 `sanitize` 清洗；非法路径直接丢弃为 `null`。
   - `HighlightItem` 新增可选字段 `ActionRoute actionRoute`（保留原 5 参构造器委托传入 `null`）。
   - `BusinessDashboardView` 新增可选字段 `List<ActionRoute> quickActions`（最多 3 个快捷操作按钮，保留原 5 参构造器委托传入 `List.of()`）。

#### 5.8.2 学员端看板装配规格（`BusinessDashboardAssembler.assembleStudent`）

- **状态横幅 (`StatusBadge`)**：
  - 结合 `ReadinessLevel` 与 `daysToExam` 生成通俗标签（如 `"冲刺补强"` / `"查漏补缺"` / `"备考稳态"` / `"基础筑牢"` / `"待开始模拟"`），副标题展示 `科目一 · 每日 30 分钟冲刺方案 · 距考 7 天`。
- **指标卡 (`metricCards`，最多 5 张，桌面自适应 5/3/2 列)**：
  1. `readiness`：`备考就绪度`（如 `查漏补缺`，hint：`最近 88 分 · 趋势上升` 或 `当前科目一阶段`）
  2. `average_score`：`模拟平均分`（如 `84 分`，hint：`平均每题 18 秒 · 最高 92 分`）
  3. `pass_rate`：`模拟通过率`（如 `50%`，hint：`累计模拟 4 次`）
  4. `wrong_count`：`积压错题`（如 `23 题`，hint：`顽固错题 6 题 · 自标重点 4 题`）
  5. `daily_plan`：`今日计划`（如 `50 题`，hint：`约 30 分钟 · 距考 7 天` 或 `错题 15 + 专项 35`）
- **纯 SVG 图表 (`chartSeries`)**：
  1. 当 `examStats.recentExamPoints().size() >= 2` 时，首位展示 `line-trend` 图表「近期模拟成绩走势」（最多 10 个点，`referenceValue = 90.0`，`referenceLabel = "及格线 90 分"`）。
  2. 存在错题章节时展示 `horizontal-bar`「薄弱章节错题分布」。
  3. 存在错题题型时展示 `horizontal-bar`「错题题型分布」。
- **薄弱高亮卡 (`highlights`)**：
  - 优先排序规则：高危交集章节（错题 + 自标重点）或顽固错题多的章节优先；每张卡片注明错题数/顽固题数/是否已标记重点，并挂接 `actionRoute`：
    - `path: "/app/wrong-book"`，`query: { subject: String.valueOf(subject), chapter: chapterName }`，`label: "去练该章错题"`。
- **快捷直达 (`quickActions`)**：
  - 有错题时：`{ path: "/app/mock-exam", query: { subject, mode: "wrong-book" }, label: "开始错题巩固" }`；
  - 始终提供：`{ path: "/app/mock-exam", query: { subject, mode: "simulation" }, label: "开始全真模拟" }`；
  - 若有即将到来的报考记录：`{ path: "/app/exam-reg", query: {}, label: "查看考场报考" }`。

#### 5.8.3 前端页面与组件改动清单

1. **新增纯 SVG 折线趋势组件** `vue/src/components/ai/dashboard/ScoreTrendChart.vue`：
   - 零外部图表库依赖，使用响应式 `<svg viewBox="0 0 440 150">` 绘制分数折线、节点圆点（`>=90` 绿色、`<90` 橙/红色）、90 分虚线参考线与无障碍 `aria-label` 数据摘要。
2. **升级 `AgentDashboardResult.vue`、`HighlightActionList.vue`、`MetricCardStrip.vue`、`dashboardFallback.js`**：
   - `AgentDashboardResult.vue` 支持渲染 `series.type === 'line-trend'`（路由至 `ScoreTrendChart`）与顶部/行动区 `quickActions` 按钮（通过 `useRouter()` 执行白名单路由跳转，确保测试环境中无 router 时优雅降级）。
   - `HighlightActionList.vue` 在卡片右下角展示可选 `actionRoute` 跳转按钮。
   - `MetricCardStrip.vue` 适配 5 张卡片桌面栅格（`count === 5` 时 5 列或 3+2 自适应不留难看孤卡，窄屏自动折行）。
   - `dashboardFallback.js` 透传 `referenceValue`、`referenceLabel`、`actionRoute`、`quickActions` 并保持全部旧历史 v1 载荷 100% 兼容。
3. **升级 `DrivingAgentPanel.vue`**：
   - 保留现有主表单行（科目一/四、统计范围、本次目标、生成建议按钮）；
   - 新增简洁的「个性化备考设置」区域（支持折叠/默认精简展开）：
     - 考试日期（支持快捷胶囊 `7天冲刺` / `15天备考` / `30天稳步` + 日期选择，留空提示“自动读取已报考日期”）；
     - 每日时长胶囊：`15分钟` / `30分钟` / `60分钟` / `90分钟`；
     - 备考节奏胶囊：`轻松` / `常规` / `冲刺`；
     - 关注侧重多选胶囊：`清错题` / `提模拟分` / `易混口诀` / `提速防粗心`；
     - 报告风格切换：`精简清单` / `详细拆解` / `鼓励陪伴`。
   - 按登录用户维度在 `localStorage` 记忆偏好（键 `ydt:student-agent-prefs:{userId}`，不存任何敏感信息）；切换用户自动隔离；提供一键「恢复默认」。
   - `studentSubtitle` 融合用户所选每日时长与节奏，形成更具针对性的副标题。
4. **打通 `WrongBookController.java` + `WrongBook.vue` 章节筛选，以及 `MockExam.vue` `mode=simulation` 预选**：
   - 后端 `GET /wrong-book` 新增可选 `@RequestParam(required = false) String chapter`，使用 `ChapterNameNormalizer.normalize` 标准化后与题库章节匹配过滤（仅查询当前登录学员本人错题）。
   - 前端 `vue/src/api/biz.js` `wrongBookPage` 透传 `chapter` 参数；`WrongBook.vue` 读取 `route.query.subject`（`1`/`4`）与 `route.query.chapter`，在筛选栏展示可一键清除的「章节筛选：XXX ×」徽标，同步更新查询态。
   - 前端 `MockExam.vue` 在 `initialStartConfig` 中同步识别 `route.query.mode === 'simulation'`，自动预选 45 分钟全真模拟模式（`{ subject, mode: 'SIMULATION', wrongBook: false }`），与看板“开始全真模拟”快捷按钮严格闭环。

---

## 6. 兼容性、回滚与可观测性设计

1. **历史运行记录零破坏**：
   - 历史已持久化的 `v1` 学生报告在 `AgentRunQueryService` 与前端 `dashboardFallback.js` 中无需迁移即可原样渲染。
   - `AgentRunQueryService` 对非管理员依然严格剔除 `orchestration`/`trajectory`/`toolTrace`/`graphId`/`modelName`/`modelAudit`/`adminDiagnostics`，`planBudget` 仅含数字与中文阶段名，无敏感字段，继续经过 `NonAdminNarrativeSanitizer`。
2. **冻结黄金集 `v1` 回归保护**：
   - `GoldenSetEvaluationIT` 在加载 `v1` 数据集时显式使用 `student-report-version = v1`，确保 `golden/v1` 104/104 零改动继续通过。
   - 额外补充面向学员端 `v2` 的全链路集成测试与契约测试（覆盖正常画像、考前 7 天冲刺、未报驾校、高危交集章节、个性化防注入、双域数字拦截幻觉、可选工具超时降级、`NO_DATA` 起步预算与路由白名单）。
3. **一键回退**：
   - 通过环境变量 `AI_AGENT_STUDENT_REPORT_VERSION=v1` 可立即将学员端完整回退至旧版 v1（7 节报告 + 4 卡看板 + 单域校验），确保看板、报告与冻结 `golden/v1` 口径完全自洽。

---

## 7. 验证与验收标准（TDD 门禁）

| 验收编号 | 验证项 | 验收标准 |
| :--- | :--- | :--- |
| **AC-STU-01** | 个性化请求规范化与去重 | `preferences` 合法枚举与范围校验通过，越界/未知值返回 `400`；不同 `preferences` 产生不同 `AgentAsyncSubmitDeduplicator` 指纹；旧 4 字段请求 100% 兼容 |
| **AC-STU-02** | 全量学车画像并发取证 | 并发读取 5 路只读事实峰值并发严格 `<= 2`；未报驾校仍保留 `learningStage`；`biz_question_action`/`biz_exam_registration`/`biz_appointment`/`biz_training` 空表不触发降级；单路可选异常/超时优雅降级不阻断主报告 |
| **AC-STU-03** | 诊断引擎与计划预算器 | 正确计算就绪度、答题节奏、倒计时优先级（手填 > 报考记录）、高危交集章节及量化每日题量/错题配额/阶段排期；`NO_DATA` 仍输出新手起步预算与 0 LLM 短路 |
| **AC-STU-04** | 双域数字防幻觉门禁 | 模型引用服务端计划预算数字（如每日 50 题、30 分钟、7 天）通过门禁；模型编造未授权数字（如 888、14 天）或篡改章节错题配对数字仍被 `NumberConsistencyRule` / `FactPairRule` 精准拦截并触发重试/降级 |
| **AC-STU-05** | 联合条件 RAG 与 v2 六节报告 | `goal` 中交规关键词优先进入 RAG 查询词；v2 闭集 6 节正确渲染且末节为 `## 下一步行动`；Prompt 注入尝试无法越权或改写系统边界；`v1` 开关回退与冻结 `golden/v1` 104/104 全过 |
| **AC-STU-06** | 前端看板、纯 SVG 趋势图与只读跳转闭环 | `ScoreTrendChart` 纯 SVG 渲染含 90 分及格虚线（零新增 npm 依赖）；`DrivingAgentPanel` 偏好输入与按用户本地记忆工作正常；点击薄弱章节直达 `/app/wrong-book?subject=X&chapter=Y` 且 `WrongBookController` 准确按章节过滤；历史 v1 报告兼容可读 |
| **AC-STU-07** | 全量回归 | 后端 `mvn test` + `mvn package` 全绿；前端 `vitest` + `npm run build` 全绿；无任何非管理员技术术语/PII 泄露 |

---

## 8. 留给实现者自行决定的细节（Left to the Builder）

以下非核心交互/编码细节不改变整体契约，由实现者在编码阶段按项目现有风格直接落地：
- `DrivingAgentPanel.vue` 中个性化设置栏的视觉布局（默认收起折叠条还是单行紧凑胶囊组）、动画与响应式断点微调；
- `ScoreTrendChart.vue` 的具体 SVG 边距、字体大小、暗色模式配色变量（对齐现有 `--ws-*` CSS tokens）；
- `StudentPlanBudgetCalculator` 在极端边缘输入（如 `wrongBookCount = 1` 且 `dailyMinutes = 10`）下的文案微调（保证配额之和等于总题量且均 `>= 0`）；
- 单元测试类命名与拆分粒度。

# 四角色 Agent 输出质量修复 —— 设计（Spec）

日期：2026-09-20
基线：`98f5248`（上一轮「四角色不降级」成果已落地）
前置侦察：`.superpowers/recon/R0-controller-findings.md`、`R1-aiops-reference.md`、`R2-role-agents.md`、`R3-frontend.md`

## 1. 目标

让四个角色 Agent（学员 / 教练 / 驾校 / 管理员）在**当前数据库真实数据**下产出：

1. **正常内容**：交付物是完整、可读、有结论有建议的报告，不是「因缺少 X 无法给出 Y」的推脱文本。
2. **结构化输出仍然正常**：优先级项、建议项有真实姓名 / 等级 / 证据 / 建议文本；页面不出现空数组或空占位。
3. **全中文口语化**：数据告警与图编排摘要里不出现数据库表名、英文字段名、内部节点名。
4. **教练教学计划可落地**：读取「本教练名下且同校」的报名学员数据（不关心时间窗），给出当期教学计划。

## 2. 非目标

- **前台按钮合并暂不实现**（用户 2026-09-20 决定：「先暂不实现」）。「前台生成（同步）/前台分析（同步）」与本轮无关，不改。
- 不重构 `@Deprecated(forRemoval)` 的死链路（`RoleAgentPlanner/Executor/Replanner/NarrativeService`）。全项目只有一条活链路：
  controller → `RoleAgentRuntime` / `DrivingAdviceAgentService` → `AgentGraphExecutionService` → `agent-graphs.yml`。
- 不放松「禁止编造数字/姓名/状态」的事实门禁。门禁是交付物质量的护栏，本轮只改**产出侧**（事实更全 + 提示词不再要求写缺口），不改判定侧。

## 3. 已实测确认的缺陷（证据）

### D1 优先级项 / 建议项被解析成空占位
`biz_ai_agent_run.result_json`（runs 421/422/423）里：
```json
"priorities":[{"displayName":"","priority":"","evidence":[],"dataAsOf":null,"recommendation":""}, ...]
```
run 422 轨迹 `seq=4` 显示兼容格式化模型实际返回 `"priorities": ["补全学员风险行…", …]` —— 一个**字符串数组**。
`AgentCompatibilityFormatter.priorities()`（`:284-301`）按对象读 `displayName/priority/recommendation/evidence`，
TextNode 上全部取空 → `concat(...)` 为空串 → `acceptedElement("")` 放行 → 生成 N 个全空的 `RoleAgentPriority`。
因为「非空」，`AgentGraphResultAssembler:885-886` 的**服务端优质回落被跳过**；
而 `RoleAgentResultAssembler#calculatePriorities`（`:411-490`）本可产出带姓名/等级/证据/建议的真实优先项。
`recommendations()`（`:304-320`）同病，页面拿到 `{"priority":"","text":""}`。

补充：`AgentCompatibilityFormatter.prompt()`（`:453-466`）只列出字段名，**从未说明 `priorities`/`recommendations`
的元素形状**，所以模型写成字符串数组是必然。

### D2 教练图在零证据下直接出终稿
run 422 轨迹仅 5 条事件：`seq=0` 首次路由 `decision: "teaching_plan_author"`，一个专家都没跑；
作者输入 1261 字符，于是如实写出「所有专家输出字段值均为 `<empty>`，`chars=0`」。
`TracedSupervisorEdgeAction.allowedTargets()`（`:249-258`）在作者未上锁时**无条件**把作者加进合法闭集，
因此首轮就能派作者；图中没有「先取证」的结构性下限。run 421（驾校）正常，说明这是模型随机性。

### D3 提示词在命令模型写「缺数据」
`springboot/src/main/resources/agent-graphs.yml`（线上唯一提示词源，轨迹带 `systemPromptHash`）逐字包含：
`:38`「数据缺失时应让最终作者明确写出"数据不足"」、`:94`/`:203`/`:305`/`:391`「必须写明"因缺少 X，无法给出 Y"」、
`:46`「输出「已读到的事实 + 覆盖范围 + **缺失项**」」、`:47`「没有数据就明确说没有数据」、
`:58`「数据为空时明确写"错题本暂无记录"」。
交付物里那些句子就是这些指令的直译。

### D4 数据库表名 / 英文字段名直出页面
- 告警：`AgentGraphResultAssembler.mergeWarnings()` / `safeFieldName()`（`:946-975`）把降级字段名原样拼进
  「兼容格式化字段未通过事实校验：warnings、situation、actions、summary」；`RoleAgentFactReader:24-25` 的
  数据覆盖说明里直出 `biz_mock_exam` / `biz_wrong_book`。
  同文件的 `readableIdentifiers()`（`:1016-1033`）**已经**能把 `biz_*`/`sys_*`/`*_digest` 换成中文，
  但只用在交付物上，告警路径没接。
- 图编排摘要：`AgentOrchestration`（`:35-54`）无任何本地化，页面直出 `coach_teaching_graph`、
  `teaching_plan_author`、`DELIVERY_FACT_CONSTRAINT`、`maxLlmCalls`。

### D5 教练教学计划的学员明细被 ±14 天窗口掐成 NULL

**活动链路（实测）**：`COACH_FACTS` → `RoleAgentFactReader:150-151` → `readLegacyFact` → `readLegacy`
→ `:88-92` 的 `case TEACHING_PLAN` → `selectCoachTeachingPlan(schoolId, coachId, now, now.plusDays(planningDays))`，
其中 `planningDays = periodDays <= 7 ? 7 : 14`。所以教学计划走的是**以 now 为中心的 ±14 天活动窗口**，
不是 365 天窗口。`selectCoachStudentRisk`（`:280-311`）服务的是 `STUDENT_RISK_REVIEW`，
拿到的是真正的 `from = now - periodDays` 窗口（用户可控，1..365），**不受本缺陷影响**。

**症状的准确描述**：学员名单**不是空的**。`nonNullStudentRiskRows`（`:267-275`）只过滤 `Objects::nonNull`，
不会丢掉字段为 NULL 的行；`TEACHING_PLAN` 走的正是它（`:158-160`）。外层查询也没有时间谓词，
所以该教练同校的每个学员都会返回 —— 但四个子查询（`lastAppointmentAt` / `lastTrainingDate` /
`latestTrainingSubject` / `latestMockScore` / `latestExamStatus`）全部落在 `[now-14d, now+14d]` 内，
窗口之外一律 NULL，于是每行只剩 `learning_stage`。仅凭「阶段」无法支撑「本期教学重点 / 分组建议 /
训练动作 / 复习节奏」，这正是用户说的「空谈」。

**为什么不能只调参数**：14 天偏移量硬编码在 SQL 里（`DATE_SUB(DATE(#{from}), INTERVAL 14 DAY)`、
`DATE(#{from})`），把 `from` 调宽只会把整个窗口平移到过去，而不是变宽 —— 所以 SQL 本身必须改。

`sys_student` 现有 81 行，`coach_id` 与 `school_id` **全部非空**，因此「本人名下且同校」可直接查得。

### D6 历史记录无法删除
`AiAgentRunController`（`:38-54`）只有两个 `@GetMapping`；`AiAgentRunService` 无 `delete`；前端
`AgentRunHistory.vue`（`:32-54`）只有列表与刷新。「驾考练习建议」的历史因此只能看不能删。

## 4. 设计决定（binding）

### 4.1 缺口措辞：允许中性事实，禁止拒绝式措辞
（用户 2026-09-20 决定）
- 交付物中**禁止**：「因缺少 X，无法给出 Y」「因此无法输出」「数据不足」「数据覆盖范围与缺失项」「缺失项如下」这类
  **拒绝式 / 免责式**表述。
- 交付物中**允许**：中性事实陈述，例如「该学员暂无模拟考试记录」「本教练名下暂无待办预约」。
- **事实必须建立在项目已有结构上**：不得把项目未实现的能力说成事实（例如不得声称已发送通知、已分配教练、
  已审批报名、已写入任何记录）。既有「禁止写入类业务动作」的约束原样保留。
- 每个标题章节**必须有内容**。若某章节在现有事实下确实无内容，改为陈述已有的事实，而不是说明为何给不出。

### 4.2 事实来源优先级
优先级项 / 建议项 / 交付物事实一律以**服务端事实**为准。模型叙事是投影，投影不合格就回落到服务端基线，
绝不因为「模型给了一个形状正确的空壳」而丢掉服务端基线。

### 4.3 标识符本地化分层
- **散文类**（数据告警、数据覆盖说明）：在**服务端**改写成中文。它们本来就是给人看的字符串，
  且已落库，服务端改了新旧行就都对了。
- **标识符类**（`graphId` / `finalAuthor` / `guardrailTripped` / `degradedReason`、优先级等级枚举）：
  在**前端展示层**映射成中文，**不改动 API 契约值**。理由：这些值是稳定的接口契约（注册表、测试、
  历史行都依赖），改值会破坏契约；展示层映射同样覆盖已经落库的英文旧行。
  → 这是一条需要评审知晓的 ruling。

### 4.4 取证下限是「闭集裁剪」，不是「替模型决策」
优先级项为空、作者空跑，根因都在「服务端有更好数据却没被用上」或「结构性缺口」，
因此修复优先做在**服务端**：能由服务端算准的（优先项）不回落到让模型自由发挥；
模型确实该决策的地方（走哪个专家）只裁剪闭集，不替它选具体专家。

## 5. 分工作流设计

### W1 优先级项 / 建议项解析与回落
- `AgentCompatibilityFormatter.prompt()` 补上元素形状契约：
  `priorities` 是对象数组，元素含 `displayName`(非空字符串) / `priority`(HIGH|MEDIUM|LOW) /
  `evidence`(字符串数组) / `recommendation`(非空字符串)；`recommendations` 元素含 `priority` / `text`。
  并明确：「无法确定时**不要输出该字段**」，让服务端基线补位。
- `priorities()` / `recommendations()`：
  1. 元素不是 JSON 对象 → 整字段降级（`degraded.add(...)`）并返回 `List.of()`（沿用现有 fail-closed 风格）。
  2. 元素所有文本字段皆空白（`displayName`/`priority`/`recommendation` 全空且 `evidence` 为空）
     → 整字段降级并返回 `List.of()`。**空串绝不允许通过 `acceptedElement`**。
  3. 返回值全空 ⇒ `AgentGraphResultAssembler:885-886` 自动回落到 `serverFacts.priorities()`（已有逻辑，不新增分支）。
- `RoleAgentResultAssembler#calculatePriorities`：把「健康状态下返回空列表」改成**总是产出构造性条目**
  （等级闭集扩为 HIGH/MEDIUM/LOW，LOW 表示常规跟进），并在截断前**按严重度降序排序**，
  保证 `MAX_PRIORITIES` 截断丢掉的是低价值条目。事实包为空时仍返回空列表（`NO_DATA` 语义不变）。

### W2 教练教学计划事实改为「截至当前的最新值」
- **只改** `selectCoachTeachingPlan`：四个学员子查询去掉下界（`>= #{from}`、`>= DATE_SUB(DATE(#{from}), INTERVAL 14 DAY)`、
  `>= DATE(#{from})`），保留**显式上界**（`< CURRENT_TIMESTAMP` / `<= CURRENT_DATE`），使「最新」意为「截至当前的最新一条」。
  外部作用域 `school_id + coach_id` 与 `limit MAX_PERSON_ROWS + 1` 不变。
- `selectCoachStudentRisk` **不动** —— 它服务 `STUDENT_RISK_REVIEW`，用的是用户可控的真实 `periodDays` 窗口（1..365），
  不是本缺陷。
- 教学计划因此不再包含未来预约/未来考试的可见性（产品裁定，见 §4.1 的用户决定）。**不新增字段**补齐这一点。
- 保留显式上界是为了维持有界读取：新谓词要补进 `RoleAgentScopeSqlContractTest.assertWindowHasMatchingUpperBound`（`:415-424`）
  的覆盖列表。
- `from`/`until` 与 `planningDays` 若因此变成未使用，按 Java 编译要求处理（保留签名或清理调用点，由实现者在任务内裁定并记录）。
- **不要碰**其它窗口谓词（`create_time >= #{from}`、`started_at >= #{from}`、`wb.update_time >= #{from}`）
  与 `biz_ai_agent_run` 的冻结窗口读取。

### W3 取证下限
- `TracedSupervisorEdgeAction.allowedTargets(...)`：当状态下**没有任何非作者专家的 `output_key` 有非空值**，
  且仍存在带工具、尚未产出输出的专家时，把 final author 从合法闭集中移除。
- **下限必须是"有窗口的"**：`redirectedToFinalAuthor`（`:279-299`）有三条路径会把目标改成作者，而闭集检查发生在改道**之前**：
  1. `:292-294` `target == FINISH` → 作者。FINISH 本身在闭集里，所以只移出作者**挡不住**它 —— 必须按证据就绪门控。
  2. `:295-297` `turn >= maxRounds - 1` → 任何 target 都改成作者。这是 2026-09-18 从线上 run 143 得到的**反饿死规则**，
     **绝不能被下限挡住**：挡住它就会把「内容差」换成「没内容 + 降级」，正是用户抱怨的失败。
  3. `:289-290` 作者已上锁时收敛为 FINISH，与下限无关，不要动。
  因此下限只在 `turn < maxRounds - 1` 且 `!evidenceReady` 且仍有未产出的带工具专家时生效；到达最后一轮时反饿死规则优先。
  `renderTargets` 渲染给模型的闭集必须与实际可去之处一致（`allowedTargets` javadoc `:243-247` 已有此要求）。
- 模型仍坚持选作者时：沿用既有 `previousInvalidValue` 反馈重试（**不新增第二条重试计数**）；**重试耗尽时**不再抛
  `GraphRoutingException`（那会让整图降级），改为**按角色卡顺序**落到第一个「带工具且未产出」的专家，
  并在轨迹里记一条可审计的 `floor` 决策。
- 判定「是否已有非作者产出」必须以状态通道里各专家 `output_key` 的实际值为准。**已核实**：
  `GraphExpertFactory.knownOutputs(graph, state)`（`:423-440`）遍历**全部**专家、每行渲染为
  `<角色卡描述> | chars=NNN | <脱敏摘要>`，`chars` 取自各专家状态值长度 —— 它确实编码了已产出性，
  但形态是给人看的字符串，**不要解析它**。

#### W3 补充（R44，2026-09-20 wave-1）：下限与**两个预算档位**的相互作用

本节原先只分析了「下限 × 三条路由接缝（`target == FINISH` / 反饿死 / 作者已上锁）」。
**那只覆盖了「决策往哪走」，漏掉了「这条路还走不走得动」。** 下限不是免费的：它把作者与
`FINISH` 一起移出闭集之后，模型必须**先跑完一个专家轮 + 再有一次路由**，作者才可能重新可选。
也就是说下限的开销是 **2 次计数调用 + 那两次调用的墙钟时间**，而这两样正是**两个预算档位**的量纲：

| 档位 | 调用预算 (`maxLlmCalls`) | 非作者时间预算（总预算 − `finalAuthorReserveMillis`） | 下限的实际后果 |
| --- | --- | --- | --- |
| 同步 | 45（远大于调用让位线 14 ⇒ **调用维度永不让位**） | 40000 − 30000 = **≈9961ms** | 一个专家轮实测 0.65–7.7s，跑完再路由一次就基本见底；作者拿不到完整一轮 |
| 异步 | 45（同上） | 120000 − 30000 = **≈90000ms** | 2 次调用的开销可以忽略，下限照常取证 |

**因此下限的启用条件必须同时读两个维度**，只读调用维度是不够的：
1. **调用维度**（R19/R21/R23，已实现）：`remainingLlmCalls() > FLOOR_CALL_BUDGET_FLOOR (=14)`，
   即 `AgentGraphGuardrail.maxLlmCalls() > FLOOR_CALL_BUDGET_FLOOR`——`budgetArmingEnabled()`；
2. **时间维度**（wave-1 发现，**提案未应用**）：剩余非作者预算放得下「一次专家轮 + 紧随其后的
   一次路由」时才允许取证。生产同步档位在这条判据下**必须让位**（9961ms 里塞不进一个真实的
   专家轮加一次路由），异步档位（≈90s）照常生效。

**为什么本轮没改**：wave-1 的实测（evidence §11）显示，把这条时间维度让位线实现出来之后，
同步四角色**仍然是 4/4 降级**——原因是**模型在同步档位本来就不选作者**：HEAD 的八条运行里
「下限在」与「下限摘掉」的首轮路由决策**逐字相同**，全部选专家。所以下限是**潜在**的拦路者
（它确实能让「模型想选作者」的那一次失败），但**不是**当前同步档位失败的原因；
真正的约束是上表那 ≈9961ms。把一条**不被任何真实运行需要**的改动放进生产代码，
只会增加复评面，因此它作为提案留在 wave-1 报告里。

**给下一次改这块的人的判据**：动下限的启用条件时，**两个维度都要有让位线**；
只加 `maxRounds - 1` 的轮次让位与调用让位，会在「调用预算宽裕、时间预算极紧」的档位上
把作者锁在门外——同步档位就是这个形状。

### W4 提示词契约改写（四张图）
`agent-graphs.yml` 四张图统一：
- supervisor：删除「数据缺失时应让最终作者明确写出"数据不足"」。
- 专家：删除「没有数据就明确说没有数据」「数据为空时明确写…」「输出…+ 缺失项」这类指令；改为
  「按已读到的事实做结构化摘要；某项确实没有记录时用一句中性事实说明，不要解释为何无法给出」。
- 作者：改为**填空式骨架**（借鉴参考项目 `AiOpsService.java:153-235` 的做法）——
  固定章节标题 + 每节必填 + 「只使用对话历史与服务端事实中出现过的姓名/数字/状态」+
  「不得出现拒绝式措辞」「不得出现缺失项/数据覆盖范围章节」+「数字逐字照抄，不做任何推导」。
  学员作者额外允许**少量 emoji**（装饰性，不改变结构，不得用 emoji 代替内容）。
- 保留全部反编造约束与写入类动作禁令。

### W5 口语化标签
- 服务端：
  - `AgentGraphResultAssembler.safeFieldName()` 接上字段名中文字典（六个叙事字段名 → 中文），
    未知字段名再走 `readableIdentifiers` 兜底。
  - `RoleAgentFactReader` 的数据覆盖说明把 `biz_mock_exam` / `biz_wrong_book` 写成中文数据源名
    （如「模拟考试记录」「错题本记录」），并防御性地对告警文本调用 `readableIdentifiers`。
- 前端：`vue/src/utils/labelMaps.js` 增补 `graphId` / `finalAuthor` / `guardrailTripped` /
  `priorityLevel` 字典；`RoleAgentResult.vue` 与 `DrivingAgentPanel.vue` 两处编排摘要与优先级等级
  都走字典（带英文兜底，兼容已落库旧行）。

### W6 历史删除
- 后端 `DELETE /ai/agent-runs/{id}`：归属校验（只能删自己的运行记录），不存在 / 非本人 → 既有错误语义；
  `AiAgentRunService` 增 `delete`。
- 前端：`vue/src/api/ai.js` 增 `deleteAgentRun`；`AgentRunHistory.vue` 增删除按钮 + 二次确认 + 列表刷新；
  正在运行 / 当前展示的那条按实现裁定（由实现者在任务内记录）。

## 6. 验收

### 6.1 方法：**同路径的 基线 vs HEAD 对照**，不是绝对判定

**（R44，2026-09-20 wave-1 重写）** 本节原先写的是一组**绝对**断言（「四角色各跑一次真实同步分析，
`degraded=0`；交付物非空且不含拒绝式措辞……」）。**那是一个错误的方法论**：它把「本计划改对了没有」
与「这条路径本身在当时的环境里走得通吗」混成了同一个判定，而后者**从未被先测量过**。
本计划因此把一个不可交付的入口当成了验收入口，直到最后整分支复审才发现。

**从此本节的方法固定为**：任何一条路径的验收，都必须**先在改动前的代码上把同一条路径跑一遍，
记下基线读数，再在 HEAD 上复跑同一批账号/同一入口**。判据是比较，不是绝对值：

| 判据 | 含义 |
| --- | --- |
| **回归** | HEAD 的 `degraded` / 交付物码点数**不差于**同路径基线 → 本计划没有弄坏这条路 |
| **改善** | HEAD 在**断言维度**上优于基线（例如 `priorities[]` 由空壳变真值、学员明细由 NULL 变有值） |
| **路径本身不可交付** | 基线与 HEAD **都**降级 → 这是**入口/预算/产品形态**的问题，记为 BLOCKER 交用户裁定，**不能用它判定本计划的成败** |

**为什么必须这样**：绝对判据会把「入口本来就交付不了」记成「本计划的修复失败」，
于是修复结论被一个与它无关的变量污染；更糟的是它会诱使执行者去改一个**用户已明确推迟的产品决策**
（同步按钮是否还该存在、一次同步请求可以阻塞多久）来把格子涂绿。

### 6.2 wave-1 的实测结果（2026-09-20）

按上面的方法补跑了**改前基线 `98f5248` 的同步四角色**（此前从未跑过），以及 HEAD 的两组对照
（下限在 / 下限摘掉）。完整命令、原始输出与轨迹见
`docs/superpowers/evidence/2026-09-20-role-agent-output-quality-acceptance.md` §11。

| 组 | 代码 | 结果 |
| --- | --- | --- |
| 改前基线 | `98f5248` | runs 433–436：**1/4 交付**（教练 run 434，533 码点，`degraded=0`），另 3 条降级 |
| HEAD（下限在） | `13a0042` + 提案补丁 | runs 437–440：**4/4 降级**，63–72 码点 |
| HEAD（下限摘掉） | `13a0042` | runs 441–444：**4/4 降级**，61–72 码点 |

**结论**：①同步路径**不是**结构性不可交付（基线交付过一次，而且是作者首轮被派发那次）；
②本次修复新增的**取证下限不是**那次交付的分水岭——HEAD 八个运行的首轮路由决策**逐字相同**，
全部选专家，摘掉下限也一样；③剩余的真问题仍是 `finalAuthorReserveMillis: 30000` 这个**绝对值**
撞上 40000ms 的同步预算（非预留池 ≈9961ms，一次专家生成实测 0.65–7.7s，作者拿不到完整一轮）。

**同时记录一条更重要的教训**：「同步档位在此之前从未被证明产出过交付物」这句话曾是本项目里
「同步可能结构上不可交付」这一推论的**唯一依据**，而它是**错的**——库里 runs 89/94/95
（`ttl_s = 100` 的同步档位、`SUCCEEDED`、`degraded = 0`、67 码点）一直就在。**未被测量的反事实
不能被写成事实**；本节的 6.1 方法就是为这类错误设的闸。

### 6.3 仍然适用的验收清单（在 6.1 的方法下使用）

**必须由服务端真实运行证明**（不接受纯单测结论），且**必须与同路径基线对照**：

1. 四角色各跑一次真实同步分析，记录 `degraded` 与交付物码点，**与 `98f5248` 的同角色读数比较**。
2. 每份交付物：非空；不含「因缺少」「无法给出」「数据不足」「缺失项」等拒绝式措辞。
3. 每条 `priorities[]`：`displayName` 非空，且 `evidence` 或 `recommendation` 至少一项非空。
4. `warnings` / `dataCaveats` / 图编排摘要：不含 `biz_` / `sys_` 前缀表名，不含裸英文字段名。
5. 教练交付物包含本教练名下同校学员的真实姓名或统计数字（证明 D5 已修）。
6. 后端全量 `mvn -B test` 与前端 `npx vitest run` 通过；已知 flaky
   `AgentGraphAsyncExecutorHandoffTest.aSubmissionThatLosesThePermitReleaseRaceIsRetriedInsteadOfFailed`
   允许重跑通过，但必须在报告里如实标注。

## 7. 已知风险

- **数字门禁 vs 内容变丰富**：提示词不再要求写缺口，模型可能更倾向自算比率。门禁拒绝是正确的，
  但会造成降级。缓解：提示词继续硬性要求「数字逐字照抄、不做推导」，验收第 1 条即为此把关。
- **取证下限与「禁止规则替代决策」**：原本的编排契约禁止用规则兜底。本 spec §4.4 将其限缩为
  「只裁剪闭集 + 重试耗尽时按角色卡顺序兜底一次」，并记入轨迹以便审计。这是一条需要知晓的 ruling。
- **改测试**：W1 会改动把「健康状态优先项为空」锁死的既有测试。这不是削弱测试，是产品决策变更，
  必须在 diff 里显式说明理由。

## 8. 已知限制（R22，明确记录而非隐瞒）

**专家 ReAct 循环在图链路上没有实际上界。** 实测：`GraphExpertFactory` 不传 `compileConfig`/`recursionLimit`，
agent-framework 的 `Builder.buildConfig` 默认 `recursionLimit(Integer.MAX_VALUE)`；
`AiAgentProperties.maxToolCalls`（配置值 6）只被**遗留**的 `DrivingAgentExecutor`/`RoleAgentExecutor` 消费，
**图链路从不读取它**。

因此 W3 的取证下限里「一次下限决策最多消耗多少调用」是一个**针对设计形状**的上界（一次工具轮），
**不是理论上的上界**：同一张专家卡若反复调工具，单次派发可以消耗远超该上界的调用，
从而吃掉为作者预留的调用额度，使「空白 + 降级」重新可达。

**2026-09-20 补充（最终整支评审 I3）：这个「设计形状」的上界在样本里已经被超过。**
`FLOOR_EXPERT_CALL_BOUND = 2`（`TracedSupervisorEdgeAction.java:151`）假设专家**一次工具往返**；
而 T8 的真实轨迹里已经有单个专家达到 **4** 次模型事件
（evidence §7：run 430 的 `theory_weakness_expert`、run 432 的 `knowledge_expert`）。
它在生产档位没有被放大成事故，是因为**调用预算吸收了它** —— 实测 8 条运行的单次总调用数是 5–25
（异步四条 19 / 23 / 19 / 25），最高 25 仍远低于 `maxLlmCalls: 45`。
因此 R19 / R21 / R23 那条不变量（让位线保证作者那一轮付得起）应当读作
**实践上成立、并未被证明**：它依赖"专家不会明显超过一次工具往返"这个**经验**假设，
而样本已经显示该假设会被突破；仓库内仍然没有硬上限（见上）。

**为什么本轮不修**：
1. 这是**既有**缺陷 —— 无界的 `recursionLimit` 先于本次改动存在，取证下限只是新增了一个会消耗预算的路径，
   并没有制造它。
2. 继续收紧预留（例如按配置的 6 次工具调用去算）会把下限窗口压到运行的极早阶段，
   **减少取证机会 —— 而那正是用户抱怨的另一半**；并且会让两个测试夹具第三次改形。
3. T8 的真实运行已经把 `llmCallCount` / `turns` 记录下来了（evidence §7）：它们**没有**推翻 R22，
   也**没有**证明这条不变量 —— 见上面的补充与 evidence §7 的划界。

**建议的后续（不属于本计划）**：让图链路尊重 `AiAgentProperties.maxToolCalls`，
把 `recursionLimit` 真正传进专家编译配置 —— 那同时也修掉「运维设了上限却不生效」这个配置谎言。
在拿到 T8 的经验数据之前不做。

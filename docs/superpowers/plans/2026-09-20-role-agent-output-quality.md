# 实施计划：四角色 Agent 输出质量修复

Spec（binding authority）：`docs/superpowers/specs/2026-09-20-role-agent-output-quality-design.md`
基线提交：`98f5248`
侦察证据：`.superpowers/recon/R0-controller-findings.md`、`R2-role-agents.md`、`R3-frontend.md`、`R1-aiops-reference.md`

## Global Constraints

适用于**每一个**任务，缺一不可：

1. **禁止拒绝式措辞**。交付物、告警、任何用户可见文本中不得出现「因缺少 X 无法给出 Y」「因此无法输出」
   「数据不足」「数据覆盖范围与缺失项」「缺失项如下」这类推脱表述。中性事实陈述（「该学员暂无模拟考试记录」）允许。
2. **禁止虚构**。不得新增服务端事实中没有的姓名、数字、状态、章节名；不得对服务端给出的数字做任何推导
   （不相加、不相除、不换算）。不得把项目未实现的能力说成事实。
3. **保留既有安全不变量**：敏感数据脱敏、写入类业务动作禁令、事实门禁（`RoleAgentNarrativeVerifier` /
   `FinalAuthorTrustedDataVerifier`）的**判定强度不得放松**。本轮只改产出侧。
4. **只有一条活链路**：`agent-graphs.yml` 是线上唯一提示词源；`RoleAgentPlanner/Executor/Replanner/
   NarrativeService` 是 `@Deprecated(forRemoval)` 死代码，**不要改**。
5. **测试命令**（Windows）：
   - 后端聚焦：在 `springboot/` 下 `mvn -B test "-Dtest=<SimpleName1>,<SimpleName2>"`
   - 后端全量：在 `springboot/` 下 `mvn -B test`
   - 前端：在 `vue/` 下 `cmd /c "npx vitest run"`（PowerShell 会拦 `npm.ps1`，必须走 `cmd /c`）
6. **已知 flaky**：`AgentGraphAsyncExecutorHandoffTest.aSubmissionThatLosesThePermitReleaseRaceIsRetriedInsteadOfFailed`
   在并发下偶发失败（单跑通过）。如果它红了，单跑确认后在报告里如实标注，**不要改它**。
7. **提交**：每个任务自己提交，提交信息用 Conventional Commits，正文里写清「为什么」。
8. **不新增依赖**。

---

## Task 1: 兼容格式化器不再产出空壳优先级项与建议项

**为什么**：Spec §3-D1。当前模型返回字符串数组时，解析器生成 N 个全空 `RoleAgentPriority`，
并因为「非空」而屏蔽掉服务端的真实优先项。

**改哪里**
- `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentCompatibilityFormatter.java`

**要求**

1. `prompt(FormatterInput)`：在现有字段清单之后补上**元素形状契约**（逐字使用下列措辞）：
   ```
   priorities 是对象数组，元素形状：{"displayName":"优先项名称","priority":"HIGH|MEDIUM|LOW",
   "evidence":["证据字符串"],"recommendation":"建议字符串"}；displayName 与 recommendation 不得为空。
   recommendations 是对象数组，元素形状：{"priority":"HIGH|MEDIUM|LOW","text":"建议文本"}；text 不得为空。
   无法确定具体优先项时**不要输出 priorities 字段**（服务端会用自有事实补位），不要输出空对象或空数组元素。
   ```
2. `priorities(...)`（现 `:284-302`）：
   - 元素不是 JSON 对象 → `degraded.add(PRIORITIES)` 并 `return List.of()`。
   - 元素是对象，但 `displayName`、`priority`、`recommendation` 全为空白**且** `evidence` 为空 →
     `degraded.add(PRIORITIES)` 并 `return List.of()`。
   - 只有通过了上面两条检查的元素才 `parsed.add(...)`。
   - **硬性不变量**：拼接后的文本为空白时，`acceptedElement(...)` 不得被当作通过。
     若 `concat(...)` 在证据为空时返回空串，就在调用前加显式 `isBlank()` 短路，不要依赖 `concat` 的行为。
3. `recommendations(...)`（现 `:304-320`）：同构处理 —— 非对象元素、或 `priority` 与 `text` 全空白的元素
   → `degraded.add(RECOMMENDATIONS)` 并 `return List.of()`。
4. **不要**在 `AgentGraphResultAssembler:885-886` 加新分支。返回空列表 + 已有回落逻辑即可。

**测试**
- 扩展 `springboot/src/test/java/com/jiakao/ydt/agent/graph/NarrativeFormatterFieldVerificationTest.java`，
  至少新增：
  - `prioritiesAsStringArrayYieldsNoNarrativePriorities` —— 模型回 `"priorities":["a","b"]` ⇒
    `Narrative.priorities()` 为空，且 `degradedFields` 含 `priorities`。
  - `allBlankPriorityObjectYieldsNoNarrativePriorities` —— 回 `[{"displayName":"","priority":"",
    "evidence":[],"recommendation":""}]` ⇒ 空列表 + 降级标记。
  - `wellFormedPrioritiesSurvive` —— 合法对象数组原样通过（回归保护，防止改过头）。
  - `recommendationsAsBlankObjectsYieldNothing` —— 同上，针对 `recommendations`。
  - `stringArrayPrioritiesFallBackToServerFacts` —— 端到端断言回落拿到的 `priorities` 与服务端基线一致。
    **放在 `NarrativeFormatterFieldVerificationTest` 里**：该测试类已经有现成的装配器夹具
    （`new AgentGraphResultAssembler(verifier, formatterReturning(json))` + `assemble(...)` +
    `attachDelivery(serverBase, assembly)`，见 `:171-177`、`:549-557`）。
    项目里**不存在** `AgentGraphResultAssemblerTest`，不要新建一个专门放这一条断言的类。

**验收**
- 上述测试 RED → GREEN。
- `mvn -B test "-Dtest=NarrativeFormatterFieldVerificationTest"` 通过。
- `mvn -B test` 全量通过（已知 flaky 例外按 Global Constraint 6 处理）。

**报告必须包含**：改动的行号、新增测试名、RED 证据、GREEN 证据、全量测试计数。

---

## Task 2: 服务端优先项在健康状态下也产出构造性条目

**为什么**：Spec §3-D1 后半 + §5-W1。即使没有高风险，用户也要看到「建议优先项」而不是空数组或只有高风险项。

**改哪里**
- `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentResultAssembler.java`（`calculatePriorities` 及其级别判定，现 `:411-582`）
- `springboot/src/test/java/com/jiakao/ydt/agent/role/service/RoleAgentResultAssemblerTest.java`

**要求**

1. 级别判定闭集扩为 `HIGH` / `MEDIUM` / `LOW`，**不再返回 `null`**：
   - `studentPriority(...)`：`!coachAssigned` 或 `latestMockScore < 60` → HIGH；`latestMockScore < 80`、
     或缺少预约/培训记录 → MEDIUM；**其余 → LOW**。
   - `loadPriority(...)` / `theoryPriority(...)` / 汇总项：保持现有 HIGH/MEDIUM 判据，各自补一个 LOW 兜底。
2. 汇总（aggregate）分支：目前 `!isAggregateIssue(row, type)` 直接跳过。改为——当该角色的事实包非空时，
   至少要有一条 LOW 级构造性条目；具体做法由实现者在「每个 aggregate 给 LOW」与「事实包非空但零条目时补一条
   通用 LOW」之间择一，并在报告里说明选择与理由。
3. **截断前按严重度降序排序**（HIGH → MEDIUM → LOW），再 `limit(MAX_PRIORITIES)`。
   排序必须稳定：同级保持原有顺序（用稳定排序或显式序号，不要依赖 `List.sort` 的不稳定实现）。
4. 事实包为空时**仍然返回空列表**（`NO_DATA` 语义不得改变）。
5. **测试改动必须显式说明**：`RoleAgentResultAssemblerTest` 里把「健康状态优先项为空」锁死的断言
   （约 `:117-119`、`:287-289`、`:308-310`）要改成新契约。这是**产品决策变更**，不是削弱测试：
   在 diff 的注释里写明「用户 2026-09-20 决定：优先项在健康状态下也必须给出常规跟进项」。

**测试（新增，至少）**
- `healthyStudentStillYieldsALowPriority`
- `prioritiesAreOrderedBySeverityBeforeTruncation` —— 构造超过 `MAX_PRIORITIES` 的混合等级事实，
  断言结果里不存在被截断掉的 HIGH。
- `emptyFactBundleStillYieldsNoPriorities`

**验收**
- `mvn -B test "-Dtest=RoleAgentResultAssemblerTest,RoleAgentSituationAssemblerTest"` 通过
  （`RoleAgentSituationAssembler` 消费 `priorities`，等级变化可能影响情境判定——必须一起跑）。
- `mvn -B test` 全量通过。

---

## Task 3: 教练教学计划事实改为「截至当前的最新值」（去掉 ±14 天窗口）

**为什么**：Spec §3-D5 + 用户要求「不用关心时间，只根据在当下这份数据的情况下给出教学计划报告」。

**活动链路的实测事实（先读这三条再动手，它们收窄了本任务）**

1. 只有**一个**查询需要改：`COACH_FACTS` → `RoleAgentFactReader:150-151` → `readLegacyFact` → `readLegacy`
   → `:88-92` 的 `case TEACHING_PLAN` → `selectCoachTeachingPlan(schoolId, coachId, now, now.plusDays(planningDays))`，
   其中 `planningDays = periodDays <= 7 ? 7 : 14`。所以教学计划走的是**以 now 为中心的 ±14 天活动窗口**，不是 365 天。
   `selectCoachStudentRisk` 服务的是 `STUDENT_RISK_REVIEW`，拿到的是真正的 `from = now - periodDays` 窗口
   （用户可控，1..365）—— **它不是问题，本任务不要动它**。
2. **学员名单不是空的，空的是明细列**。`nonNullStudentRiskRows`（`:267-275`）只过滤 `Objects::nonNull`，
   不会丢掉字段为 NULL 的行；`TEACHING_PLAN` 走的正是它（`:158-160`），而不是 `excludeFutureStudentRiskRows`。
   外层查询没有时间谓词，所以该教练同校的每个学员都会返回 —— 但四个子查询全部落在 `[now-14d, now+14d]` 内，
   窗口之外一律 NULL，于是每行只剩 `learning_stage`。**报告里必须如实描述这个症状，不要写成「名单为空」。**
3. **只改调用参数解决不了问题**：14 天的偏移量硬编码在 SQL 里（`DATE_SUB(DATE(#{from}), INTERVAL 14 DAY)`、
   `DATE(#{from})`），把 `from` 调宽只会把整个窗口平移到过去，而不是变宽。**SQL 本身必须改。**

**改哪里**
- `springboot/src/main/java/com/jiakao/ydt/mapper/RoleAgentFactMapper.java`（只改 `selectCoachTeachingPlan`）
- `springboot/src/main/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactReader.java`（`:89` 的 `planningDays`）
- 测试：`.../agent/role/facts/RoleAgentScopeSqlContractTest.java`、`RoleAgentFactReaderTest.java`、
  `RoleAgentFactMapperMySqlIntegrationTest.java`

**要求**

1. **只改 `selectCoachTeachingPlan`**（现 `:313-353`）。`selectCoachStudentRisk`（`:280-311`）一行都不要动。
2. **作用域不变**：仍是 `s.school_id = #{schoolId} AND s.coach_id = #{coachId}`，且保留
   `limit MAX_PERSON_ROWS + 1`。禁止扩大或缩小可读学员集合。
3. 把四个学员子查询改为「**截至当前的最新一条**」：去掉下界，保留**显式上界**。
   - `lastAppointmentAt`：去掉 `a.appointment_time >= #{from}` 与 `< #{until}`，上界用 `< CURRENT_TIMESTAMP`。
   - `lastTrainingDate` / `latestTrainingSubject`：去掉 `t.training_date >= DATE(#{from})` 与
     `>= DATE_SUB(DATE(#{from}), INTERVAL 14 DAY)`，上界用 `<= CURRENT_DATE`。
     保留 `t.subject_type IN ('SUBJECT2','SUBJECT3')` 与子查询里的 `t.coach_id = #{coachId}`
     （它们决定「取哪条训练记录」，属于既有语义）。
   - `latestMockScore`：去掉 `>= #{from}` / `>= DATE_SUB(#{from}, INTERVAL 14 DAY)`，上界用 `< CURRENT_TIMESTAMP`。
   - `latestExamStatus`：去掉 `er.exam_date >= DATE(#{from})` 与 `< DATE(#{until})`，上界用 `<= CURRENT_DATE`。
   - 排序与并列判定（`order by ... desc, id desc limit 1`）保持不变。
4. **产品裁定（须在报告里复述）**：教学计划因此**不再包含未来预约/未来考试**的可见性。用户要的是
   「当下这份数据」，而这些字段的名字都是 `last*`/`latest*`，语义就是「最近已知」。**不要新增字段**
   （例如 `upcomingAppointmentAt`）——那是新增范围。
5. 保留显式上界是有意的：`RoleAgentScopeSqlContractTest` 的 `assertWindowHasMatchingUpperBound`（`:415-424`）
   保证每次读取都有上界。新谓词必须补进那个不变量的覆盖列表，让「有界读取」这条安全属性仍有测试。
6. `RoleAgentFactReader:89` 的 `planningDays` 会变成无用值：保留方法签名或清理调用点，二选一，
   并在报告里说明选择。`selectCoachTeachingPlan` 的 `#{from}` / `#{until}` 参数同理，保留签名并补 javadoc。
7. **不要碰**其它窗口谓词（`create_time >= #{from}`、`started_at >= #{from}`、`wb.update_time >= #{from}` 等）
   与 `biz_ai_agent_run` 的冻结窗口读取 —— 那是别的功能，有自己的契约。

**测试（必须改既有断言，这是本任务的主要工作量）**

`RoleAgentScopeSqlContractTest` 里有三处**主动锁定**旧窗口的断言，会被本任务改红。逐处改，并在每处加注释
写明产品决策变更「用户 2026-09-20：不用关心时间，只根据当下这份数据」：
- `:45-53` `planningAndLatestFieldsUseBoundedWindowAndChronologicalTieBreaks`：断言存在
  `a.appointment_time >= #{from}` 与 `a.appointment_time < #{until}`。
- `:55-68` `teachingPlanProjectsTheScopedChronologicalLatestTrainingSubject`：断言存在
  `t.training_date <= date(#{from})`。
- `:515-522` `teachingPlanKeepsItsExplicitHalfOpenUntilWindowForFuturePlanning`：断言半开窗口
  `#{from}..#{until}`，并且**显式禁止** `t.training_date < current_timestamp` —— 也就是禁止本任务必须引入的写法。
  这个测试的前提（面向未来的计划窗口）正是产品决策改变的东西，必要时连同测试名一起改。
- `:415-424` `assertWindowHasMatchingUpperBound`：把新的上界谓词补进覆盖。

再新增：
- 断言四个子查询**不再含下界**（`>= #{from}` / `DATE_SUB(DATE(#{from})` / `DATE(#{from})`）。
- 断言 `s.school_id = #{schoolid}` / `s.coach_id = #{coachid}` / `limit MAX_PERSON_ROWS+1` **仍然存在**（越权与容量回归保护）。
- `RoleAgentFactMapperMySqlIntegrationTest`（本机 MySQL 可用）：构造一个「预约/培训/模拟考/考试全部落在旧窗口之外」的学员，
  断言改后 `lastAppointmentAt` / `lastTrainingDate` / `latestMockScore` / `latestExamStatus` **不再是 NULL**；
  再断言**另一个驾校**的学员不会被查出（越权回归）。

**验收**
- `mvn -B test "-Dtest=RoleAgentScopeSqlContractTest,RoleAgentFactReaderTest,RoleAgentFactMapperMySqlIntegrationTest"`
  通过。
- `mvn -B test` 全量通过。
- 接受用 H2 派生的等价集成测试替代 MySQL 集成测试，但必须在报告里说明替代关系与理由。

---

## Task 4: 图中加「取证下限」，作者不得在零证据时被派发

**为什么**：Spec §3-D2。run 422 的首次路由就派了作者，一个专家都没跑。

**改哪里**
- `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/TracedSupervisorEdgeAction.java`
  （`allowedTargets` 现 `:249-258`、`apply` 的路由解析与重试 现 `:153-206`）
- 测试：`.../agent/graph/SupervisorRoutingContractTest.java`、`.../agent/graph/AgentGraphExecutionServiceTest.java`

**要求**

1. **证据就绪判据**：遍历整张图的专家，若存在至少一个**非 final author** 专家的 `output_key`
   在状态通道里有非空值，则 `evidenceReady = true`。
   **已由控制方验证（不要再自己绕一圈）**：`GraphExpertFactory.knownOutputs(graph, state)`（`:423-440`）
   遍历**全部**专家，每行渲染成 `<角色卡描述> | chars=NNN | <脱敏摘要>`，`chars` 取自
   `text(state.value(expert.outputKey(), "")).length()`。也就是说它确实编码了「是否已产出」（`chars=0` 即未产出），
   但形态是**给人看的字符串**。因此**不要解析 `known_outputs` 字符串**，直接读各非作者专家的
   `output_key` 状态值判非空。实现者仍需读一眼这两个方法确认上述结论，并在报告里写明。

2. `allowedTargets(...)`（`:249-258`）：当 `!evidenceReady` **且**仍存在「带工具（`tools` 非空）且该专家
   `output_key` 尚为空」的专家时，把 final author 从合法闭集中移除。

3. **三条强行派发作者的路径，必须逐条处理（这是本任务最容易做错的地方）。**
   `TracedSupervisorEdgeAction.redirectedToFinalAuthor(...)`（`:279-299`）有三条路径会强制把目标改成作者，
   而闭集检查（`:180` 的 `allowedNow.contains(target)`）发生在改道**之前**：
   - **`:292-294`** `target == FINISH` → 返回 `finalAuthorName`。**FINISH 本身就在闭集里**，所以只把作者移出闭集
     **挡不住**它：模型说一句 FINISH 就被改道到作者，下限形同虚设（run 422 的失败形状）。这条必须按证据就绪门控。
   - **`:295-297`** `guardrail.turn() >= guardrail.maxRounds() - 1` → **任何** target 都改成作者。
     这是 2026-09-18 从线上 run 143 学到的**反饿死规则**：给作者留一轮完整生成机会，否则轮次被专家烧光、
     作者一次都没跑、交付物只剩兜底文案。**这条绝对不能被下限挡住。** 挡住它的后果是把「内容差」换成
     「没内容 + 降级」—— 正是用户抱怨的那个失败。
   - **`:289-290`** 作者已上锁时任何 target 收敛为 FINISH，与下限无关，不要动。

   → **正确形状是有窗口的下限**：只在 `turn < maxRounds - 1` **且** `!evidenceReady` **且**仍有未产出的带工具专家时，
   才移除作者**并且**不让 FINISH 被改道到作者（改走反馈重试）；到达 `turn >= maxRounds - 1` 时反饿死规则优先，
   作者照常派发。`renderTargets(allowedNow)` 渲染给模型的闭集必须与实际可去之处一致
   （`allowedTargets` 的 javadoc `:243-247` 已明确要求这一点）。

4. 模型仍然选了作者时：先走既有 `previousInvalidValue` 反馈重试（**不要**新增第二条重试计数）。
   重试耗尽时**不再抛 `GraphRoutingException`**（那会让整图降级），改为按角色卡 `experts` 顺序落到第一个
   「带工具且未产出」的专家；把这次决定以可审计的方式记进轨迹
   （沿用 `recorder.relabelLastWithDecision(...)`，决策文本里体现这是一次 floor 兜底）。

5. 闭集已经没有任何专家可派时，作者必须重新可选（否则图会空转）。

6. **不要**修改 `AgentGraphConfigurationValidator` 对 `allowed_targets` 的校验规则，
   也不要改 `agent-graphs.yml` 的 `allowed_targets`（本任务只裁剪运行时闭集）。

**测试（新增，至少）**
- `supervisorChoosingTheFinalAuthorWithNoExpertEvidenceIsReroutedToAnExpert`
- `finishAtAnEarlyTurnWithNoExpertEvidenceIsNotRedirectedToTheAuthor`（第 3 条的第一条路径）
- `atTheLastRoundTheAuthorIsDispatchedEvenWithNoExpertEvidence`（第 3 条的第二条路径 —— 保证仍有交付物）
- `finalAuthorBecomesSelectableOnceAnyExpertHasProducedOutput`
- `exhaustedRetriesFallBackToTheFirstToolBearingExpertInsteadOfFailing`
- `whenNoExpertRemainsTheFinalAuthorIsSelectableAgain`
- `AgentGraphExecutionServiceTest`：教练图在零证据起步时，交付物非空且包含至少一个专家节点的输出。

**验收**
- `mvn -B test "-Dtest=SupervisorRoutingContractTest,AgentGraphExecutionServiceTest,GuardrailTest"`
  通过（护栏测试必须一起跑：路由收场路径与护栏共用 finalize）。
- `mvn -B test` 全量通过。

---

## Task 5: 四张图的提示词契约改写

**为什么**：Spec §3-D3 + §4.1。交付物里那些「因缺少…无法…」是提示词的直译。
参考项目 `AiOpsService.java:153-235` 的做法（填空式骨架 + 每节必填）是本任务的模板。

**改哪里**
- `springboot/src/main/resources/agent-graphs.yml`（唯一的线上提示词源）
- 测试：`.../agent/graph/RoleCardConfigTest.java`、`.../agent/graph/ExpertInstructionInjectionTest.java`
- 可选（保持文档一致）：`docs/agent-supervisor-graph-prompt.md` 第 0.5.1 节同步更新，
  并在该处注明「2026-09-20 用户要求：不再写数据缺口」。

**要求**

1. **删除**四张图里所有要求模型写缺口的指令，逐条对应：
   - `:38` supervisor「数据缺失时应让最终作者明确写出"数据不足"」→ 删除。
   - `:94` / `:203` / `:305` / `:391` 作者「必须写明"因缺少 X，无法给出 Y"」→ 删除。
   - `:46` 专家「输出「已读到的事实 + 覆盖范围 + **缺失项**」」→ 改为「已读到的事实 + 覆盖范围」。
   - `:47`「没有数据就明确说没有数据」→ 改为「按已读到的事实做结构化摘要；某项确实没有记录时，
     用一句中性事实说明，不要解释为何无法给出」。
   - `:58`「数据为空时明确写"错题本暂无记录"」→ 保留其**中性事实**语义，但去掉「为空」这种缺口框架。
   - `:180` / `:285` 专家输出清单里的「缺失数据」→ 改为中性事实项。
2. **作者提示词改为填空式骨架**。每张图的作者都写成固定章节标题 + 每节必填，并附下列统一约束（逐字）：
   ```
   只使用对话历史与服务端事实中出现过的姓名、数字、状态、章节名；
   数字逐字照抄单项数值，不做任何相加、相除或换算；
   每个章节都必须有内容，用已有事实正面作答；
   某节缺少对应事实时，写现有事实中最相关的内容（例如拿不到专家摘要时，按名册里已有的字段逐人陈述），不要写缺口叙述，也不要编造数字；
   严禁出现「因缺少 X 无法给出 Y」「数据不足」「缺失项」「数据覆盖范围与缺失项」这类表述；
   可以陈述中性事实（例如「该学员暂无模拟考试记录」），但不得解释为何无法给出某内容；
   不得提出任何写入类业务动作（提交、审批、预约、分配、通知、发送等）。
   不要输出 JSON，直接用 Markdown 输出。
   ```
3. **章节骨架**（在现有章节基础上收敛，不要新增章节）：
   - 学员作者：每日题量 / 复习频次 / 错题类型分布 / 薄弱章节分布 / 针对性练习动作 / 下一步行动。
     **移出**「数据覆盖范围与缺失项」章节。
   - 教练作者：本期教学重点 / 按优先级排序的学员分组建议 / 每个重点对应的训练动作 / 复习节奏。
     **移出**「数据覆盖范围与缺失项」章节。
   - 驾校作者：运营结论 / 优先级问题清单（每项含证据来源与建议动作）/ 数据覆盖范围。**去掉**「缺失项」小节。
   - 管理员作者：治理结论 / 风险分级 / 每项证据来源 / 建议处置 / 数据覆盖范围。
     **去掉**「缺失项」小节；保留「AI 治理检查中与本次编排自身相关的观察」（它是用户明确要的内容）。
4. **学员作者允许少量 emoji**：在学员作者提示词里加一句「可以在章节标题或要点前使用少量 emoji
   作为装饰（总计不超过 6 个），不得用 emoji 代替内容，不得使用表情替代数字或结论」。
   其它三个角色的作者**不加** emoji 授权。

   **必须同时证明 emoji 不会把运行打成降级（控制方已预先核实的风险评估）。**
   交付物要过事实门禁，门禁拒了就会降级 —— 也就是说 emoji 有可能**不是让输出更丰富，而是让学员运行变差**。
   控制方读 `RoleAgentNarrativeVerifier` 的结论是「看着安全」，但**「看着安全」不是证据**：
   - 词元抽取正则（`:32`）是 `[\p{IsHan}]+|[A-Za-z][A-Za-z0-9_-]*|\d{1,3}(?:,\d{3})+(?:\.\d+)?%?|[+-]?\d+(?:\.\d+)?%?`，
     emoji **不会被抽成词元**，对词表校验与数字校验不可见；
   - 长度限制按 code point 计（`:2151`），emoji 占 1–2 个，不会触限；
   - `isAscii`（`:1036-1038`）只服务写动词扫描；emoji 让子句变成非 ASCII，走的是与中文散文相同的路径，
     而「裸命令」判据（`:901`）只作用于短 ASCII 命令 —— 即 emoji 只会让这条判据**更宽松**，不会更严。
   → 因此**必须加一条测试**：一份含少量装饰性 emoji（例如章节标题带 emoji）的学员风格交付物
   **仍然通过交付物事实门禁且不被降级**。如果这条测试失败，就**砍掉或收窄 emoji 授权**，
   **绝不允许为了让 emoji 通过而放松门禁**。

5. **不要把交付物压到「非交付物」门槛以下。** `AgentGraphResultAssembler.NON_DELIVERY_REPLY_MAX_CODE_POINTS = 200`（`:643`）：
   交付物 ≤200 码点会被判成「作者没产出」并走重试/降级。基线实测四份交付物为
   SCHOOL 1447 / COACH 533 / ADMIN 1851 / STUDENT 943，**教练那份最短，而它 533 个字符里有很大一块正是
   本任务要删掉的缺口叙述**。因此每张作者的骨架都要**要求每节都有实质内容**（教练那份 4 节尤其要写清
   「用每位学员的可用事实填满每一节」），保证删掉缺口章节不会把交付物推向 200 码点门槛。
   （另一条结构判据 `NOT_A_REPORT_REASON` 只由 `isFencedBareList`（围栏代码块包裸清单）触发，
   删 Markdown 章节碰不到它 —— 已核实，无需额外处理。）

6. **不得动**：`allowed_targets`、`output_key`、`is_final_author`、`tools`、`guardrails` 的任何值。
   这些是契约，`AgentGraphConfigurationValidator` 会校验。
7. 保留全部反编造约束（「不得新增姓名、数字、状态」「不得提出写入类业务动作」）。

**测试（新增/修改，至少）**
- `RoleCardConfigTest`：
  - **必须先改掉既有断言**：`:121-124` 现在断言「final author 卡 %s 必须保留缺失项要求」并要求提示词
    `contains("缺失项")` 与 `contains("因缺少 X")`。这与本任务直接冲突，**必须反转**为
    「final author 卡不得出现缺口叙述」：`doesNotContain("缺失项")`、`doesNotContain("因缺少")`、
    `doesNotContain("无法给出")`、`doesNotContain("数据不足")`。在断言旁写明理由：
    「用户 2026-09-20 决定：交付物改为只用已有事实正面作答，不再写数据缺口」。
    这是**产品决策变更**，不是削弱测试。
  - 新增断言：四张图**生产配置**（不是测试夹具）的 supervisor 与全部专家/作者提示词里
    不出现 `因缺少`、`无法给出`、`数据不足`、`缺失项`。
    注意 `:73`/`:80`/`:566`/`:569` 是配置校验器的**夹具文本**，与生产 yml 无关，**不要改**。
  - 新增断言：只有学员作者的提示词含 emoji 授权。
- `ExpertInstructionInjectionTest`：确认提示词变更没有破坏注入模板（`{input}` / `{turn}` /
  `{known_outputs}` / `{previous_feedback}`）与 200 字符摘要注入。
- **emoji 门禁安全测试（必需，见要求 4）**：在交付物事实门禁的测试面上新增一条
  `aStudentDeliveryWithDecorationEmojiStillPassesTheFactGate`（放在 `NarrativeFormatterFieldVerificationTest`
  或 `FinalAuthorTrustedDataVerifierTest` 中与该门禁现有夹具同一处）—— 一份含少量装饰性 emoji 的学员风格
  交付物必须**通过校验且不产生降级标记**。这条测试若失败，就砍掉 emoji 授权，**不得放松门禁**。

**明确不要动（否则会误伤门禁覆盖）**
- `RoleAgentNarrativeVerifierTest`：里面大量 `因缺少…无法给出…` 是**事实门禁的输入夹具**，
  用来验证门禁对这类文本的接受/拒绝行为。用户的要求是「模型不再产出这种文本」，
  不是「门禁不再容忍这种文本」。这些夹具**原样保留**。
- `NarrativeFormatterFieldVerificationTest:482-483`、`AgentGraphExecutionServiceTest:996`、
  `LlmParticipationTest:260,513` 里的 `数据不足` / `因缺少 X 无法判断 Y` 同样是交付物夹具，**原样保留**。

**验收**
- `mvn -B test "-Dtest=RoleCardConfigTest,ExpertInstructionInjectionTest,SupervisorRoutingContractTest"`
  通过。
- `mvn -B test` 全量通过。
- 报告里逐条贴出「删掉了哪一行、换成了什么」。

---

## Task 6: 数据告警与图编排摘要口语化

**为什么**：Spec §3-D4 + §4.3。

**改哪里（服务端）**
- `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentGraphResultAssembler.java`
  （`mergeWarnings` / `safeFieldName` 现 `:946-975`；`readableIdentifiers` 现 `:1016-1033`）
- `springboot/src/main/java/com/jiakao/ydt/agent/role/facts/RoleAgentFactReader.java`（数据覆盖说明，`:24-25`）
- 测试：`NarrativeFormatterFieldVerificationTest`、`.../agent/role/facts/RoleAgentFactReaderTest.java`

**改哪里（前端）**
- `vue/src/utils/labelMaps.js`（新增字典）
- `vue/src/components/ai/RoleAgentResult.vue`（优先级等级 `:61`、编排摘要 `:145-177`）
- `vue/src/components/DrivingAgentPanel.vue`（编排摘要副本 `:153-185`）
- 测试：`vue/src/components/ai/RoleAgentResult.test.js`

**要求**

1. 服务端 `safeFieldName(...)`：先查「叙事字段名 → 中文」字典：
   `summary`→「结论摘要」、`priorities`→「优先事项」、`recommendations`→「建议」、
   `actions`→「下一步行动」、`situation`→「当前状态」、`warnings`→「提示」。
   字典未命中时，再对结果调用 `readableIdentifiers(...)`（复用既有实现，不要复制一份）。
2. 服务端 `RoleAgentFactReader` 的数据覆盖说明把真实表名换成中文数据源名：
   `biz_mock_exam` → 「模拟考试记录」、`biz_wrong_book` → 「错题本记录」。
   同时把「没有独立的细粒度刷题日志」改写成中性事实陈述（例如「练习数据来自模拟考试记录与错题本记录」），
   去掉缺口框架（配合 Global Constraint 1）。
   对该文案防御性地套一层 `readableIdentifiers` 等价清理，防止后续再漏。
3. 前端 `vue/src/utils/labelMaps.js` 新增（形状照抄该文件已有的 `STATUS_LABELS` / `SUBJECT_LABELS`）：
   - `GRAPH_ID_LABELS`：`student_driving_graph`→「学员理论学习图」、
     `coach_teaching_graph`→「教练教学图」、`school_operation_graph`→「驾校运营图」、
     `admin_governance_graph`→「平台治理图」。
   - `FINAL_AUTHOR_LABELS`：`study_plan_author`→「学员练习计划终稿」、
     `teaching_plan_author`→「教学计划终稿」、`operations_author`→「运营报告终稿」、
     `governance_author`→「治理报告终稿」。
   - `GUARDRAIL_LABELS`：`maxRounds`→「轮次上限」、`maxLlmCalls`→「模型调用上限」、
     `maxTotalTokens`→「Token 上限」、`maxDeadline`→「本次运行时长上限」、
     `DELIVERY_FACT_CONSTRAINT`→「交付物事实约束」。
   - `PRIORITY_LEVEL_LABELS`：`HIGH`→「高」、`MEDIUM`→「中」、`LOW`→「常规」。
   全部映射**必须带英文兜底**：未命中时原样显示，不得显示空白或 `undefined`。
4. 前端两处编排摘要与优先级等级标签都改为经字典输出。
   `RoleAgentResult.vue:61` 的 `item.priority` 目前直出枚举，改为字典值（空值不渲染标签）。
5. **不要**改 API 契约值（`AgentOrchestration` 的 record 字段、`graphId` 的实际值）。
   理由见 Spec §4.3 —— 这是有意的分层决定。
6. **R7（控制方裁定，binding）：那条告警要保留，只是换掉里面的字段名。**
   `mergeWarnings`（`:946-968`）产出的「兼容格式化字段未通过事实校验：priorities、recommendations」是**既有的可观测性契约**
   —— 在 Task 1 之前，run 421 就已经在产出同形状的告警（当时是 `warnings、situation、actions、summary`）。
   任务 1 让 `priorities`/`recommendations` 也走回落，因此这条告警**触发得更频繁了**，这正是本任务必须汉化它的原因。
   **不要**为「回落成功」开特例去屏蔽这条告警 —— 那会连带掩盖格式化器真的坏掉的情况。
7. **前端字典形状（binding）**：`vue/src/utils/labelMaps.js` 现有形状是三段式 ——
   `const X_LABELS = {...}` + `export function formatX(v) { return X_LABELS[v] || v || '—' }` +
   `export function xLabelMap() { return X_LABELS }`（见 `STATUS_LABELS` / `formatStatus` / `statusLabelMap`）。
   新字典**照这个形状写**，让「英文兜底」成为**结构保证**（`|| v ||`），而不是每个调用点各自记得处理。
   `RoleAgentResult.vue:145-177` 与 `DrivingAgentPanel.vue:153-185` 是**真重复**的两份编排摘要，两处都要改；
   **不要**在本任务抽公共组件（那是本任务未授权的重构），只让两处都走同一批字典。
8. **顺带检查任务 1–3 新增的中文文案是否够口语**（这些是本任务之外新增的，brief 原本不知道）：
   - `RoleAgentResultAssembler` 的摘要「N项常规跟进事项，未发现达到阈值的优先事项」；
   - 聚合锚定的建议「关注{类别}，按常规节奏跟进周期复核」；
   - R15 引入的中性事实前缀（如「学习阶段未标注」「练习次数 N」）。
   `RoleAgentSituationAssembler:66` 的「低优先级事项 N 项」信号已由控制方确认保留（R16），
   只需确认措辞口语化（不要出现裸枚举/技术词）。以上若发现技术词残留，只改措辞，不改判定逻辑。
9. **控制方核实的关键补充：光靠前端字典不够，护栏的「原因/通知」模板里也内嵌了英文配置键。**
   用户的要求是「图编排摘要中的所有数据库字段和英文字段全部转换为口语化内容」，而 `maxLlmCalls` 这类标识符
   **同时出现在自由文本里**，字典映射改不到它。实测证据（`AgentGraphGuardrail`）：
   - `:353`「已用满 N 轮（轮次上限 **maxRounds**=N）」—— 顺带说，这句把同一件事说了两遍；
   - `:387`「模型调用已达上限（**maxLlmCalls**=N）」；
   - `:414` / `:456`「token 总量已达上限（**maxTotalTokens**=N…）」；
   - `:475`「运行预算不足，无法再发起一次模型调用（剩余 Nms）」。
   这些进入 `AgentOrchestration.degradedReason`，被 `RoleAgentResult.vue:172-175`（「已降级：{{ degradedReason }}」）
   与 `DrivingAgentPanel.vue` 的副本**原样渲染**。
   **更严重的是同一批标识符会进入交付物本身**：`AgentGraphRegistry.explicitDegradeDelivery`（`:625-631`）
   把降级通知前缀拼到交付文本上。Task 4 自己的 RED 输出就是直接证据：
   「[降级]本次运行提前结束（maxLlmCalls）：模型调用已达上限（maxLlmCalls=14）；以下为降级输出。」——
   交付物是全页最显眼的文本，却带着内部配置键。
   **做法：在源头改模板**（服务端消息），**不要**用前端正则去改写自由文本。原因/通知文案必须**纯中文且不出现内部配置键**，
   例如「模型调用已达上限（上限 45 次）」而不是「（maxLlmCalls=45）」。**两半都要做**：
   `guardrailTripped` 的**名字**用前端字典（展示层），原因/通知**文本**改服务端模板。
   `GuardrailTest` 等断言旧字符串的测试会变红 —— 这是预期，每处改动都要带产品决策注释。
   **不要**改护栏**名字本身**（`maxRounds`/`maxLlmCalls`/`maxTotalTokens`/`maxDeadline` 是状态与契约值）。

**测试（新增，至少）**
- 后端：`safeFieldName` 把六个字段名换成中文；未知字段名走 `readableIdentifiers` 兜底；
  `RoleAgentFactReader` 产出的告警文案不含 `biz_` / `sys_`。
- 后端（要求 9）：**护栏原因与降级通知文案不含 `maxRounds` / `maxLlmCalls` / `maxTotalTokens` / `maxDeadline`
  这四个内部配置键**。断言要覆盖两条路径：`AgentGraphGuardrail` 的 trip 原因（进入 `degradedReason`）
  与 `AgentGraphRegistry.explicitDegradeDelivery` 的交付物前缀。这是对用户「英文字段全部口语化」要求的直接回归保护。
- 前端 `RoleAgentResult.test.js`：
  - 编排摘要把 `coach_teaching_graph` / `teaching_plan_author` / `DELIVERY_FACT_CONSTRAINT` 渲染成中文；
  - 未命中的英文值原样显示（兜底不回归）；
  - `priority: 'HIGH'` 渲染成「高」。

**验收**
- `mvn -B test "-Dtest=NarrativeFormatterFieldVerificationTest,RoleAgentFactReaderTest"` 通过。
- `cd vue; cmd /c "npx vitest run"` 全量通过。
- `mvn -B test` 全量通过。

---

## Task 7: 驾考练习建议历史支持删除

**为什么**：Spec §3-D6。用户明确要求历史可删。

**改哪里（后端）**
- `springboot/src/main/java/com/jiakao/ydt/controller/AiAgentRunController.java`（现 `:38-54`）
- `springboot/src/main/java/com/jiakao/ydt/ai/history/AiAgentRunService.java`
- 测试：`.../ai/history/AiAgentRunControllerTest.java`、`.../ai/history/AiAgentRunServiceTest.java`

**改哪里（前端）**
- `vue/src/api/ai.js`（现 `:87-93`）
- `vue/src/components/ai/AgentRunHistory.vue`（现 `:8-16`、`:32-54`、`:95-124`）
- 测试：`vue/src/components/ai/AgentRunHistory.test.js`

**要求**

**先读这条：既有契约（控制方已在派发前核实，不要重新设计）**
- 读接口只传 `SecurityUtils.requireUser()`，控制器**没有** ownerId/userId 入参（`AiAgentRunController` 类 javadoc `:14-21` 说明了这是有意的）。DELETE 必须同形状：`service.delete(SecurityUtils.requireUser(), id)`，**绝不**接受客户端传来的归属。
- 「不存在 / 非本人」由 `throw new BusinessException("Agent 运行不存在或无权访问")`（`AiAgentRunService:447`）表达，经 `R` 返回。**沿用这个异常类型与原样的消息**。
- `public boolean isRunning(SecurityUser user, long runId)` 已存在（`:248`）。
- 每次读取之前都会先调 `recoverStale(owner)`（`:402`、`:444`），把过期的 `RUNNING` 收敛成 `FAILED`。

1. 后端新增 `DELETE /ai/agent-runs/{id}`：
   - **必须先用 `recoverStale(owner)`，再判 `isRunning`。** 否则一个进程崩掉后残留的 `RUNNING` 行会**永远删不掉** —— 这是真 bug，不是边角情况。
   - 只有**真实的**活动运行才拒绝删除，并且要有**自己的**消息（例如「本次分析仍在进行中，无法删除」）。
     **不要**和「不存在或无权访问」混用 —— 那等于对用户撒谎。
   - `AiAgentRunService` 新增 `delete(...)`；删除语句必须是**带归属条件的一条 SQL**
     （`DELETE ... WHERE id = ? AND user_id = ?` 之类），不要「先查后删」两段式。
2. 前端 `vue/src/api/ai.js` 新增 `deleteAgentRun(id)`，HTTP 方法为 `delete`。
3. `AgentRunHistory.vue`：
   - 每条记录加删除按钮（`el-button` + `data-testid="agent-run-delete"`）。
   - 删除前二次确认（项目里已有确认弹窗的用法，照抄既有组件的写法，不要引新依赖）。
   - 删除成功后刷新列表；如果删掉的正是当前展示的那条，按实现者的判断处理（清空结果或忽略），
     在报告里说明。
   - 删除失败要显示错误，不能静默。
4. **不要**改列表与详情接口的既有响应形状。

**测试（新增，至少）**
- 后端：删除本人记录成功；删除他人记录被拒**且数据仍在**；删除不存在的 id 被拒；
  删除运行中的记录被拒；**以及一条：一个进程已死、行仍停在 `RUNNING` 的过期记录，经 `recoverStale` 之后是可删的**
  （这条覆盖上面那个「永远删不掉」的坑）。
- 前端 `AgentRunHistory.test.js`：点击删除 → 确认 → 调用 `deleteAgentRun` 且刷新；
  取消确认 → 不调用。注意该测试文件已 `vi.mock('@/api/ai')`，需要把 `deleteAgentRun` 补进 mock。

**验收**
- `mvn -B test "-Dtest=AiAgentRunControllerTest,AiAgentRunServiceTest"` 通过。
- `cd vue; cmd /c "npx vitest run"` 全量通过。
- `mvn -B test` 全量通过。

---

## Task 8: 端到端验收（真实四角色运行）

**为什么**：Spec §6 要求由服务端真实运行证明，不接受纯单测结论。

**改哪里**：只新增证据文件，不改生产代码。
- 新建 `docs/superpowers/evidence/2026-09-20-role-agent-output-quality-acceptance.md`

**要求**

1. 起一个**临时**后端实例（**不要**占用用户正在运行的 8080；用 8081 或其它空闲端口），
   连接本机 MySQL `jiakao_yidiantong`。用完关掉，不留残进程（任务结束时确认端口空闲）。
2. 用真实**同步**接口为四个角色各发起一次分析，拿到 runId：
   - 教练 / 驾校 / 管理员：`POST /api/ai/role-agent/analyses`
   - 学员：`POST /api/ai/driving-agent/advice`
   **控制方已核实可用的账号**（密码 `123456`，context path 是 `/api`，登录 `POST /api/auth/login`，
   token 在 `$.data.token`）：

   | 角色 | 账号 | 同步请求体 |
   | --- | --- | --- |
   | 驾校 | `school_001` | `{"analysisType":"OPERATIONS_PULSE","focus":""}` |
   | 教练 | `coach_107` | `{"analysisType":"TEACHING_PLAN","focus":""}` |
   | 管理员 | `admin` | `{"analysisType":"PLATFORM_PULSE","focus":""}` |
   | 学员 | `student_501` | `{"subject":1,"goal":"提升理论考试通过率","topK":3}` |

   **刻意不传 `periodDays` / `windowDays`**（沿用服务端缺省），与既有验收脚本一致。
   可复用 `C:\Users\ASUS\AppData\Local\Temp\verify_r21.ps1` 的登录与回读形状，但**要用同步接口**，
   不要照抄它的 `/async` 路径。若某个角色账号不可得，**如实报告缺哪个角色**，不要伪造。
3. 从 `biz_ai_agent_run` 读回 `result_json`，逐条核对 Spec §6 的五条断言：
   1. 四份交付物非空，且 `degraded = 0`；
   2. 交付物不含「因缺少」「无法给出」「数据不足」「缺失项」；
   3. 每条 `priorities[]` 的 `displayName` 非空，且 `evidence` 或 `recommendation` 至少一项非空；
   4. `warnings` / `dataCaveats` / 编排摘要不含 `biz_` / `sys_` 前缀与裸英文字段名；
   5. 教练交付物含本教练名下同校学员的真实姓名或统计数字。
   另外：**教练交付物必须体现出学员明细列已有真值**（Task 3 的端到端行为证据）——
   任务 3 的行为测试是**可选执行**的（需要 `ROLE_AGENT_IT_*` 环境变量，默认套件里被跳过，
   skipped 计数 9→11 就是那一对），所以**本任务的真实运行是那条修复唯一的端到端行为证据**，
   必须在证据文件里明确写清这一点。
4. 记录每一份交付物的**开头片段**（便于人工复核）与**字符数**，并断言每份都**远高于 200 码点**
   （`AgentGraphResultAssembler.NON_DELIVERY_REPLY_MAX_CODE_POINTS = 200`：≤200 会被判成「作者没产出」
   并走重试/降级）。**教练那份是重点盯防对象** —— 基线只有 533 字符，而其中很大一块是 Task 5 删掉的缺口叙述。
5. 记录任何降级运行的**具体门禁拒绝理由**；如果降级，判断它是「陈旧口径假阳性」还是「模型真的编造」，
   分别记录。不要为了让数字好看而重跑掩盖。
6. 跑后端全量 `mvn -B test` 与前端全量 `cd vue; cmd /c "npx vitest run"`，把计数写进证据文件。
7. 证据文件里的每个数字都必须能在命令输出里找到出处（贴命令与关键输出）。

**验收**
- 五条断言全部有证据；任何一条不满足都必须写明原因、影响面与建议，**不得含糊带过**。
- 临时实例已关闭，8080 未被触碰。

---

## 审查要点（给每个任务的 reviewer）

除通用质量要求外，逐任务加看：
- T1：空串**绝不**能通过 `acceptedElement`；回落路径未被绕过；合法输入仍能通过（没改过头）。
- T2：按严重度排序后再截断；`NO_DATA` 语义未变；改测试的注释说明了产品决策变更。
- T3：作用域谓词 `school_id` + `coach_id` 仍在（越权回归）；只改了「最新值」子查询的时间下界。
- T4：没有新增第二条重试计数；重试耗尽不抛异常；护栏路径行为未变。
- T5：只改了提示词文本；`allowed_targets`/`output_key`/`is_final_author`/`tools`/`guardrails` 一字未动。
- T6：API 契约值未改；字典未命中时原样兜底；只做展示层映射。
- T7：删除 SQL 带归属条件；运行中记录被拒；错误不静默。
- T8：每个数字可溯源；临时实例已清理；8080 未被触碰。

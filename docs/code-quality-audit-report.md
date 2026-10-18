# 驾考一点通（DrivingTest）代码质量专项审计报告

| 项目 | 内容 |
|---|---|
| 审计对象 | `C:\Users\ASUS\IdeaProjects\DrivingTest-main` |
| 审计类型 | 设计冗余 + 无用代码（死代码）专项 |
| 审计模式 | **全程纯只读** |
| 审计基线 | HEAD `5f2b863`（2026-09-21），git worktree |
| 问题总数 | **85 项**（高 13 / 中 32 / 低 40） |
| 设计冗余 | 37 项（高 5 / 中 17 / 低 15） |
| 无用代码 | 48 项（高 8 / 中 15 / 低 25） |

---

## 〇、只读声明与审计方法

### 只读性保证

全程仅执行读取类操作：`read`、`grep`/`ripgrep`、`glob`、`Get-ChildItem`/`Get-Content`/`Select-String`/`Get-FileHash`/`Measure-Object`、`git ls-files`/`check-ignore`/`log`/`show`/`diff --no-index`/`cat-file`/`rev-parse`、`[System.IO.File]::ReadAllBytes`。

**未修改、新增、删除任何文件；未执行 maven / npm / docker 或任何构建、格式化、写入操作。**

### 四路并行审计与复核

| 路线 | 范围 | 执行者 | 复核 |
|---|---|---|---|
| A | `agent/**`、`ai/**`、`rag/**`、`agent-graphs.yml` | 子审计员（字节码 + 源码双证） + Lead 亲查 | ✅ |
| B | `controller/service/dto/entity/mapper/common/security/util/config` + `application.yml` | 子审计员 | ✅ Lead 逐项复核全部高影响项 |
| C | `vue/src/**` + 前端配置 | 子审计员 | ✅ Lead 逐项复核 |
| D | pom / `.gitignore` / `deploy` / `database` / `.idea` / `.tools` / `docs` | 子审计员 | ✅ Lead 逐项复核 |

### 覆盖范围

| 范围 | 规模 |
|---|---|
| 后端主代码 | 289 文件 / **38,189 行**（注释占 19.8%） |
| 后端测试 | 128 文件 |
| 前端源码 | 131 文件 / 26,022 行（49 `.vue` + 76 `.js`） |
| 数据库 | 主脚本 ×2 + 迁移 17 个 + 题库 xlsx 1 个 |
| REST 端点 | **88 个（全量核查）** |
| 配置与部署 | `application.yml`、`agent-graphs.yml`、`pom.xml`、`.env.*`、`docker-compose.yml`、nginx ×2 |
| 过程产物 | `docs/` 12.9 MB、`.tools/` 43.8 MB、`.superpowers/` 3.2 MB |

### 证据标准

每条结论均须满足：**可复现**（文件路径 + 精确行号）、**可证伪**（附 grep 引用计数，区分 main / test / vue）、**边界明确**（附"可能误报"说明）。

本报告同时记录审计过程中的 **3 处自我勘误**（见 §五），以及各审计员提交的 **87 条"已排除候选"**（反向核查，用于防止误报）。

---

## 一、审计总览

### 1.1 总体结论

本代码库**工程卫生度很高**，问题**不呈"散落脏代码"形态**，而高度集中于三类结构性缺陷：

1. **一套被取代的旧编排架构整层未清理** —— 1,692 行生产零调用代码 + 2 个无用线程池 + 3 条并行工具调用路径 + 2 条并行装配流水线；
2. **多份真相源** —— 同一语义存在 2~9 份独立实现，且部分已发生语义漂移；
3. **构建产物与一次性过程产物入库** —— **95.5% 的已跟踪文件本应被 `.gitignore` 忽略**。

**唯一需要"修复"而非"清理"的功能性缺陷为 H1**（`ReviewController` 的缓存自废）；其余 84 项均可通过删除、统一默认值或抽取公共基元解决，**无需重构，未发现任何"脏到需要重写"的代码**。

### 1.2 问题统计

| 类别 | 高 | 中 | 低 | 合计 |
|---|---|---|---|---|
| 设计冗余 | 5 | 17 | 15 | **37** |
| 无用代码 | 8 | 15 | 25 | **48** |
| **总计** | **13** | **32** | **40** | **85** |

> **计数口径说明**：`D-21`（环境变量四层冲突）归入"高影响"统计，其详表置于 §2.2 之后以保持同类对照的完整性。`U-11`（旧注册链路）与 `U-43`/`U-44` 亦为跨节引用，**不重复计入**。

### 1.3 代码卫生度（阴性结论，同样构成审计结论）

| 检查维度 | 结果 |
|---|---|
| 未使用 import（后端 main） | **9 处**（38,189 行中） |
| 未使用 import（前端） | **1 处**（且位于死文件内） |
| 未使用 npm 依赖 | **0 个**（`package.json` 17 项逐一验证） |
| `TODO` / `FIXME` / `HACK` | **0 处** |
| 被注释掉的业务代码块 | **0 处** |
| 前端死组件 | **0 个**（经别名导入校正后） |
| 空目录 | **0 个** |
| 空文件（自研源码） | **1 个**（U-4） |
| 重复 REST 端点 | **0 个**（88 端点按 `verb+path` 分组核实） |
| pom 未引用属性 | **0 个**（10/10 均有消费者） |
| pom 重复插件声明 | **0 处** |
| `@TableName` 无对应 Mapper | **0 个**（20/20 均有且被使用） |
| 非 BaseMapper 注解查询无调用者 | **0 个**（全量逐一核查） |
| 不可达路由 | **0 条**（18 条全指向存在组件） |
| 恒假条件分支（`if(true/false)`） | **0 处** |

---

## 二、设计冗余问题清单（37 项）

> 按影响程度从高到低排序。

### 2.1 高影响（5 项）

> 其中 `D-21`（环境变量四层冲突）的详表置于 §2.2 结尾，以保持同组配置问题的对照完整；本节仅列标题索引。

#### D-1 前后端"同一份词汇表"双份实现，跨语言靠测试读写文件维漂移
- **位置**：`springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeVerifier.java:29-70`（2,156 行，`STATUS_WORDS`/`ACTION_WORDS`/`SAFE_WORDS`/`RISK_WORDS` 等闭集）↔ `vue/src/utils/labelMaps.js:163-248`（16 个字典导出）
- **冗余类型**：重复建设（跨层同一语义两份权威源）
- **问题描述**：后端用 2,156 行校验交付物中的状态词/动作词/风险词闭集；前端另有一份 225 行中英标签字典。两边取值集合必须逐值对齐，**却没有单一数据源**，只能靠测试反向读取对方文件来断言。耦合点已定位：后端 `GuardrailTest.java:247-250` 与 `RoleAgentResultAssemblerTest.java:1424-1427` 用 `Path.of("vue","src","utils","labelMaps.js")` **直接读取该 JS 文件文本**做跨语言断言；前端 `RoleAgentResult.test.js:589`、`RoleAgentResult.vue:498` 的注释亦自述此约束。
- **影响等级**：**高** —— 任一侧改一个词必须同步另一侧，漏改只能靠测试兜住；词汇表持续膨胀（已是全文最大文件）。
- **可能误报**：无。耦合由测试代码硬编码，属确定性事实。

#### D-2 14 个角色工具类是完全同形的转发壳
- **位置**：`springboot/src/main/java/com/jiakao/ydt/agent/role/tool/` 下
  - **11 个文件方法体字节级相同**：`AdminAiGovernanceTool.java:31-34`、`AdminDataQualityTool.java:31-34`、`AdminEnrollmentTool.java:31-34`、`AdminOnboardingTool.java:31-34`、`CoachReadinessTool.java:31-34`、`CoachTheoryStatsTool.java:31-34`、`CoachTheoryWeaknessTool.java:31-34`、`SchoolCoachLoadTool.java:31-34`、`SchoolCoachReviewsTool.java:31-34`、`SchoolEnrollmentFunnelTool.java:31-34`、`SchoolStudentTheoryTool.java:31-34`
  - **3 个仅 `NAME` 字面量不同**：`AdminRoleAgentTool.java:29-32`、`CoachRoleAgentTool.java:29-32`、`SchoolRoleAgentTool.java:29-32`
- **冗余类型**：抽象封装冗余 + 重复代码
- **问题描述**：全部 14 个类结构为 `@Component` + 一个 `static final String NAME` + 一个 4 行 `execute()` 转发至 `reader.read(NAME, scope, analysisType, periodDays, retry, cutoff)`。**差异仅是字符串常量。** 而 `RoleAgentToolRegistry.java:20-25` 已持有全部 14 个名称白名单、`:57-63` 已做归属校验 → 完全可由"名称→工具"数据表驱动，无需 14 个 Spring Bean。已量化：全项目共 **16 组方法体字节级重复**，本项为最大一组。
- **影响等级**：**高** —— 14 个文件（约 370 行）承载的信息量等于一张 14 行 `Map`。
- **可能误报**：**⚠️ 不可按死代码删除**——15 个 `RoleAgent*Tool` 的 main 文本引用为 0，但 Spring 按 `List<RoleAgentTool>` 注入（`RoleAgentToolRegistry.java:50`）并按工具名字符串查找，工具名在 `RoleAgentAnalysisType.java:7-28` 与 `agent-graphs.yml` 的 `tools:` 中被引用，**生产可达**。合并需同时改造注入方式，须先确认无测试断言 Bean 数量。

#### D-3 结果装配双份实现（1,224 行 vs 1,789 行）+ 第二条模型通道
- **位置**：`agent/role/service/RoleAgentResultAssembler.java`（1,224 行，旧架构侧）↔ `agent/graph/runtime/AgentGraphResultAssembler.java`（1,789 行，图链路侧）；辅以 `agent/graph/runtime/AgentCompatibilityFormatter.java`（635 行）
- **冗余类型**：重复建设 + 无效设计
- **问题描述**：两个 Assembler 承担同一职责（事实包 → 公开响应 + 优先项 + 覆盖度 + 空数据出口），且交叉引用对方常量与校验器。`RoleAgentResultAssembler` 呈"半死"状态：`merge()`（`:235`）仍被 `RoleAgentFactCollector.java:117` 调用，`assemble()`（`:327`）被图链路调用，而 `withNarrative()`（`:362`/`:370`）**仅测试引用**。两个"空事实"出口并存（`RoleAgentResultAssembler.java:342` 与 `AgentGraphExecutionService.java:581`），且 `AgentGraphExecutionService.java:628-629` 的注释**自认**这是"必须同时演进的重复判据"。
  另存两条并行"装配 + 叙事"流水线：legacy = `RoleAgentNarrativeService` + `RoleAgentResultAssembler` + `RoleAgentSituationAssembler`；graph = `AgentCompatibilityFormatter` + `AgentGraphResultAssembler`。`RoleAgentNarrativeService.java:25-30` 的 javadoc 明说叙事字段"现在由 `AgentCompatibilityFormatter` 在唯一图入口之后产出"。两者共享同一 `RoleAgentNarrativeVerifier`，**证明能力确实重复**。
- **影响等级**：**高** —— 近 3,000 行装配逻辑分属两代架构，改动需同时评估两条路径。
- **可能误报**：**⚠️ 不能删 `RoleAgentNarrativeTemplates`** —— 其 `deliveryFactConstraintFallback`（`:60`）仍被活路径 `AgentGraphResultAssembler.java:1653` 使用。只能删服务类。

#### D-4 配置键冲突：同一物理量四套键 / 两处默认值
- **位置**：`springboot/src/main/resources/application.yml:54`（`spring.ai.dashscope.chat.options.model`）、`:130`（`ai.model.chat-model`）、`:139`（`dashscope.chat.chat-model`）、`:160`（`rag.model`）—— 四者全部绑定 `${AI_CHAT_MODEL:qwen-plus}`
- **冗余类型**：配置冗余
- **问题描述**：同一聊天模型被 4 个配置键重复声明，均指向同一环境变量但由不同配置类/自动配置消费。
- **影响等级**：**高** —— 配置漂移直接表现为"改了配置但运行时行为不变"。
- **可能误报**：四者服务不同客户端组件，各自读取有其必要；问题在于缺少单一属性源。

> **注**：`D-21`（环境变量默认值四层冲突）亦为高影响，因编号顺序置于 2.2 节，见下。

### 2.2 中影响（17 项）

| ID | 位置 | 类型 | 问题描述 | 证据要点 |
|---|---|---|---|---|
| **D-5** | `DrivingAgentPlanner.java:32-34`、`DrivingAgentExecutor.java:55-57`、`RoleAgentPlanner.java:30-32`、`RoleAgentExecutor.java:28-30`、`RoleAgentNarrativeService.java:32-34`、`RoleAgentExecutionBoundary.java:32-34` | 无效设计 | 6 个类注释逐字声明"生产链路上没有任何调用者……只供测试夹具使用"，却仍带 `@Component`/`@Service`。**"已退役"只写在注释里，装配层面从未退役**。`RoleAgentExecutionBoundary` 更创建 `ThreadPoolExecutor`（4 线程 + 8 队列）与静态 `FALLBACK` 实例（`:46-47`），属**真实资源开销**。 | 6 个 `@Deprecated(forRemoval=true)` 与 `@Component` 同行存在 |
| **D-6** | `AppointmentController.java:207-211` = `TrainingController.java:186-190` = `QuestionController.java:256-260` | 重复校验 | `validatePage` 三处方法体**逐字相同**。且**规则已漂移**：同为分页接口的 `SchoolController.page`、`EnrollmentController.page` 根本没校验。 | main grep `validatePage` = 3 处定义 + 3 处调用 |
| **D-7** | `AppointmentController.java:213-218`、`EnrollmentController.java:99-104`、`ExamRegistrationController.java:144-149` | 重复归一化 | `normalizeStatus` 三处**逐字相同**。另查到第 4 份 `AiAgentRunService.java:785`（返回 `null`）与 `RoleAgentSituation.java:35`（返回 `NO_DATA`）→ **同一方法名 5 份实现、3 种返回语义**。 | 无边界 grep 逐条落盘 |
| **D-8** | `UserDisplayService.java:150-165`、`ReviewQueryService.java:83-95`、`CoachStudentService.java:71-79`、`StudentController.java:95-113` | 同一能力 4 份实现 | "昵称优先、回退用户名"4 份独立实现；**回退目标已不一致**（有的 `""`、有的 `"学员"`）。`UserDisplayService.java:28-30` 的 javadoc 自称就是该公共服务，其余三处均未复用。 | `Map<Long,String> loadNick` = 2 份独立私有实现 + 2 份内联 |
| **D-9** | `CoachController.java:60-70` vs `:97-107`（前置 `userMapper.selectList` 亦在 `:57-59` vs `:94-96` 重复） | 同文件重复 | 11 行 `CoachOptionVO` 构造块**逐行相同**，唯一差异是 `:52` 与 `:78-88` 的过滤条件。 | 读源确证 |
| **D-10** | `MockExamController.java:38-56`（4 个公开端点）↔ `:58-87`（4 个认证端点） | 重复建设 | `publicStart` 调 `start(null, req)` 与 `start` 调 `start(userId, req)` **是同一 service 方法**；`publicProgress`/`progress` 同样共用 `progress(userId, req)`。8 个端点中 4 个差异**仅为是否传 `null`**。 | 读源确证 |
| **D-11** | `AgentCompatibilityFormatter.java:520`；另 `AgentGraphResultAssembler.java:352`、`:381-382`、`:1619`；`GraphToolCallbackFactory.java:89-90`、`:638`、`:665` | 配置冗余（提示词源分散） | `README.md:285` 与 `agent-graphs.yml` 均声明该 YAML 是**唯一提示词源**，但 Java 内另有多处独立提示词/指令字符串。逐字短语交叉命中："严禁用示例/占位数据充数" → yml ×4 且 `AgentGraphResultAssembler.java:336`(+javadoc `:311`)；"严禁写成写操作祈使句" → yml ×1 且 Java `:334`；"不得相加/相除/换算" → yml ×4 且 Java `:382`。 | 逐字短语比对 |
| **D-12** | `AgentGraphExecutionService.java:631-638` = `RoleAgentResultAssembler.java:523-527` = `RoleAgentSituationAssembler.java:274-278` | 重复代码片段 | `hasNoUsableFacts` 三行判据（管理员看 `aggregates()`，其余看 `isEmpty()`）复制 3 份。`AgentGraphExecutionService.java:625-629` 注释**显式承认**"复制这份两行判据而不是抽公共工具"。 | 方法体字节级比对（已量化） |
| **D-13** | `RoleAgentController.java:45-77`（4 个）、`AiChatController.java`（6 个）、`OpenAiChatService.java`（6 个）、`DrivingAgentExecutor.java`（5 个）、`RoleAgentAnalysisResponse.java`（5 个）、`RoleAgentNarrativeService.java`（6 个）、`AgentGraphRegistry.java`（6 个） | 抽象封装冗余 | 为兼容测试与旧装配点保留多套构造器。`RoleAgentController.java:52-54` 自述"Task 16 之前的二参形状……保留给尚未接线异步入口的旧装配点"；`:98-99` 又说明旧构造器导致 `501` 失败关闭——即**为测试专用装配保留了一条生产不可达的错误分支**。 | `new XxxController(` → main=0, test=16/9/10 |
| **D-14** | `Dto/` 38 个文件：`CoachInSchoolVO`、`CoachOptionVO`、`CoachRankCardVO`、`CoachStudentVO`、`SchoolPublicCardVO`、`SchoolPublicDetailVO`、`UserListVO`、`UserProfileVO` | 模块与组件冗余 | 8 个 VO 全部围绕 `SysCoach`/`SysSchool`/`SysUser` 三种实体派生，字段高度交叉。属边界内冗余（每页专属投影有其合理性），但数量偏多。 | 逐文件字段比对 |
| **D-15** | `MockSubmitRequest.java:23-29` vs `MockProgressRequest.java:22-28` | 同 payload 两 DTO | 内部类字段与注解**逐字相同**（`@NotNull Long questionId; @NotNull String userAnswer;`）；而 `MockExamService.validateAnswerItems(..., Function<T,Long>, ...)`:530-554 本就能同时吃两者。 | 读源确证 |
| **D-16** | `GlobalExceptionHandler.java:32-48` | 已证明可合并的重复分支 | `:36-39` 与 `:40-43` 逐字相同。子审计员以 `javap` 实测 `MethodArgumentNotValidException extends BindException` → 单个 `instanceof BindException` 即覆盖两个注册类型。 | `javap` 实测继承链 |
| **D-17** | `AuthService.java:134-154`/`:116-132` vs `UserController.java:67-94`/`:96-132` | 同能力平行实现 | 均为「insert SysUser(roleCode,status=1,BCrypt) → insert SysCoach/SysStudent」。用户名唯一性校验**三份**：`AuthService.assertUsernameAvailable:186-192`、`UserController.checkUsername:147-152`（两者逐字相同），`SchoolController.create:78-81` 是第三份且改成英文 `"Username already exists"`。 | grep `用户名已存在` = 3 个文件 |
| **D-18** | `AuthService.java:211-224` vs `StudentPortalService.java:77-113`；DTO `UserProfileVO.java:18-20`、`StudentEnrollmentVO.java:9-18` | 同语义两 DTO + 两套计算 | 都独立计算 `enrolled`/`learningStage`/`reviewSubmitted`/`canSubmitReview`。前端做「或」合并：`StudentDriving.vue:23` `info.canSubmitReview \|\| store.user?.canSubmitReview` → 任一处漏改即出现"报名页可评价、首页不可评价"的分叉。 | vue 中 `reviewSubmitted\|canSubmitReview` = 148 处命中 |
| **D-19** | `ReportController.java:111-301` | 零共享抽象的复制粘贴 | **6 个导出方法（约 190 行）共享完全相同骨架**（`scopedSchoolId` → wrapper → `LIMIT MAX+1` → `assertExportSize` → StringBuilder → 同一 `ResponseEntity` 头/类型），每列手写 `sb.append(...)`（`:250-262` 达 13 个 append），缺统一 `writeCsv(rows, headers, mapper)`。 | 逐方法骨架比对 |
| **D-20** | `StudentAgentScopeResolver.java:23` vs `AgentScopeResolver.java:16-68` | 双类型表示的转换成本（**已修正定性**） | 原判为"模块冗余"经复核**下调**：两者是角色互补（学生本人 vs 教练/驾校/管理员），**不是重复实现**。真正的重复是 `GraphToolCallbackFactory.java:516-520`、`:901-906` 的双向 `SecurityUser` 拼接转换。 | 交叉印证后修正 |
| **D-21** | `.env.example:23-24,28-31` ↔ `deploy/.env.deploy.example:15-16` ↔ `deploy/docker-compose.yml:83-84` ↔ `application.yml:89,94-97,122` ↔ `AiRagProperties.java:17`、`AiAgentProperties.java:18,29-32` | 配置冗余（**高影响**） | 见 §2.3 详表 | 四层逐项读原文件 |
| **D-22** | `deploy/.env.deploy.example:2`（`TZ`）、`:15`、`:16` | 死配置声明 | 抽取 `docker-compose.yml` 全部 `${VAR}` 占位符 → **仅 12 个**，上述 3 个不在其中，因 compose 硬编码为字面量：`:13`/`:68` = `TZ: Asia/Shanghai`、`:83` = `AI_AGENT_ENABLED: "true"`、`:84` = `AI_RAG_ENABLED: "false"`。文件首行注释 `:1` 却承诺"copy … and fill values"→ **改这 3 个值毫无效果**。 | 占位符集合差集 |

#### D-21 详表：环境变量默认值四层冲突

| 变量 | `.env.example` | `deploy/.env.deploy.example` | `docker-compose.yml` | `application.yml` 占位符默认 | Java 字段默认 |
|---|---|---|---|---|---|
| `AI_RAG_ENABLED` | `:23` **true** | `:16` **false** | `:84` 字面量 `"false"` | `:122` **true** | `AiRagProperties:17` **false** |
| `AI_AGENT_ENABLED` | `:24` true | `:15` true | `:83` 字面量 `"true"` | `:89` true | `AiAgentProperties:18` **false** |
| `AI_ROLE_AGENTS_ENABLED` | `:28` **false** | 未声明 | 未声明 | `:94` **true** | `:29` **false** |
| `AI_ROLE_AGENT_COACH_ENABLED` | `:29` **false** | 未声明 | 未声明 | `:95` **true** | `:30` **false** |
| `AI_ROLE_AGENT_SCHOOL_ENABLED` | `:30` **false** | 未声明 | 未声明 | `:96` **true** | `:31` **false** |
| `AI_ROLE_AGENT_ADMIN_ENABLED` | `:31` **false** | 未声明 | 未声明 | `:97` **true** | `:32` **false** |
| `DASHSCOPE_CHAT_BASE_URL` | `:8` `dashscope.**cn-beijing**.aliyuncs.com` | `:12` `dashscope.aliyuncs.com` | 占位符 | `:138` 同 deploy | `OpenAiProperties:12` |

**分析**：`application.yml` 的 `:default` 优先于 Java 字段默认值，环境变量又优先于两者。故"类默认 false"在正常运行中**不生效**，但它与 `.env.example` 的 false 语义一致，反衬出 yml 的 `true` 是**刻意的本地开发取向**。真正风险是：**照 `.env.example` 部署会关掉角色 Agent，照 yml 默认又会打开；`docker-compose.yml` 又用字面量把 RAG 写死，使 `deploy/.env.deploy.example:16` 完全失效**。`DASHSCOPE_CHAT_BASE_URL` 的 `.env.example` 值带 `cn-beijing` 区域段，是四方唯一异类。

**等级**：**高**（开关直接决定 AI 功能可访问性；`vue/src/views/admin/KnowledgeBase.vue:60` 的界面文案还硬编码了 `AI_RAG_ENABLED=true` 这一期望）

### 2.3 低影响（15 项）

| ID | 位置 | 类型 | 说明 |
|---|---|---|---|
| **D-23** | `AgentGraphHttpClientConfiguration.java:1-64` | 零测试锚点 | main=**0**、test=**0**、vue=**0** —— agent 包中唯一三个计数全为 0 的类型。**设计上非死代码**（`@Configuration` + `@Bean @Primary RestClient.Builder`，经 `ObjectProvider` 被 DashScope 自动配置取用），但承载"修过线上 30 秒静默超时"的关键修复却**无任何测试锚点，误删不会有测试失败**。 |
| **D-24** | `TrajectoryBatchRunner.java:1-317` | profile 门控的大类 | `@Component` + `@Profile("trajectory-batch")`（`:69-71`），main=0/test=19。**非死代码**，但 317 行常年不进默认构建路径。 |
| **D-25** | `AgentModelInvoker.java:1-173` vs `TracedChatModel.java:1-515` | 并行模型调用缝 | `AgentModelInvoker` 在生产中唯一注入点是 `TracedChatModel.java:65,77,83,90,97,101`，即"一个缝套在另一个缝外"。**承载 provider 超时可注入性，是测试接缝，不应删。** |
| **D-26** | `AgentGraphRunContext.java:1-333` / `AgentGraphGuardrail.java:1-644` / `TracedChatModel.java:1-515` | 预算核算三份口径 | 时间预算/预留/deadline vs `maxLlmCalls`/`maxTotalTokens` 计数 vs 真实消耗。三者语义确有分工（时间/次数/实测），`TracedChatModel.java:188-206` 注释解释"实测优先"，**属有意分层，不应盲目合并**；但 `AgentGraphRunContext` 5 个访问器已无生产读者，印证其中一份正在萎缩。 |
| **D-27** | `AgentGraphExecutionService.java:1449`、`AgentGraphResultAssembler.java:1199`、`AgentCompatibilityFormatter.java:629`、`RoleAgentNarrativeService.java:470`、`RoleAgentNarrativeTemplates.java:269`、`RoleAgentResultAssembler.java:1179`、`RoleAgentSituation.java:52`、`RoleAgentPublicFacts.java:106`、`RoleAgentRuntime.java:99` | 9 处同形 helper | "脱敏 + code-point 截断"9 份拷贝，9 个 `MAX_*` 常量分散 9 个类。底层已收敛到 `RoleAgentSensitiveDataPolicy.redactModelText`（**做得好的部分**）。边界：`AgentGraphResultAssembler.java:812` 是"短回复判定"非截断，不能机械合并。 |
| **D-28** | `RoleAgentSituationAssembler.java:1-355` vs `AgentCompatibilityFormatter.java:1-635` | 同语义两条生成路径 | 二者都从 `RoleAgentFactBundle` + `List<RoleAgentPriority>` 计算 headline/signals/detail，最终落到同一 `RoleAgentSituation` 类型。前者是服务端确定性基线（活），后者是模型叙事增强 → **属刻意降级设计**，合并需先确认降级出口。 |
| **D-29** | `RoleAgentNarrativeTemplates.java:33` | 三方职责边界靠注释维持 | 同包内 `summary(...)` 也履行"确定性摘要"职责，与 D-28 的两者构成三方重叠，边界无代码约束。 |
| **D-30** | `AmapGeocodeService.java:30` | 单次使用常量 | `CACHE_UNLESS_EXPRESSION` 仅在 `:34` 用一次；同类 `AmapDirectionService.java:40` 的 unless 表达式则内联 → 风格已分叉。 |
| **D-31** | `AppointmentController.java:163`、`ReportController.java:275,278,281,285` | 冗余全限定名 | 同文件已有 import（`:3` 的 `LambdaQueryWrapper`、`:6` 的 `entity.*`）却仍写 FQN。已排除确有必要者（`AppointmentController:46,175`、`ExamRegistrationController:41`、`TrainingController:164`、`QuestionController:143`）。 |
| **D-32** | `vue/src/utils/labelMaps.js:163-248` | 抽象封装冗余 | 8 个 `formatXxx` + 8 个 `xxxLabelMap` 成对导出，16 个导出实为 1 个泛化函数 + 8 张表。 |
| **D-33** | `vue/src/router/index.js:35-51` ↔ `vue/src/layout/MainLayout.vue:105-123` | 权限真相表双份（**高影响见 §2.4**） | — |
| **D-34** | `vue/src/components/home/EnrollmentSection.vue:89-93` ↔ `SchoolDiscoverySection.vue:132-136` | 重复代码片段 | `paginationPages()` 4 行函数体**逐字相同**，两文件同属 `components/home/`。 |
| **D-35** | `MainLayout.vue:175`、`HomePage.vue:183`、`labelMaps.js:142-145` | 角色中文名映射 3 处内联 | 三份形状与取值集合**已漂移**：`MainLayout.vue` 无 `GUEST`、`HomePage.vue` 含 `GUEST` 且写法不同、`labelMaps.js` 无 `GUEST`。 |
| **D-36** | `AgentRunHistory.vue:348`、`AiConversationList.vue:54`、`RoleAgentResult.vue:559` | `Intl.DateTimeFormat` 3 处独立构造 | 同一格式化能力三份实例。 |
| **D-37** | `vue/src/views/ai/RoleAgentWorkspacePage.vue:1-6` | 过度抽象（疑似） | 6 行薄包装，实际内容在 `components/ai/RoleAgentWorkspace.vue`（378 行）。**是否有团队约定要求 views 与 components 分层无法从代码判定**，故列为低影响。 |

### 2.4 D-33 补充：前端角色权限真相表双份实现（**高影响**，因分布在低影响编号段落，此处单列）

- **位置**：`vue/src/router/index.js:35-51`（路由表，17 条 `meta.roles`）↔ `vue/src/layout/MainLayout.vue:105-123`（菜单表，17 条内联 `{path,title,roles}`）
- **冗余类型**：重复建设
- **证据（Lead 脚本化逐条 diff）**：提取两侧 `path`/`roles` 比对 → `router entries = 17`，`layout menu entries = 17`，**role-table mismatches = 0**。且 `MainLayout.vue:126` 的 `visible()` 独立实现一次 `item.roles.includes(store.user?.roleCode)`，与 `router/index.js:85-88` 的 `beforeEach` 判定重复。`title` 亦重复一遍（`MainLayout.vue:130` 取 `route.meta.title`，说明 title 本可从路由表推导）。
- **必须澄清**：**这不是一个当前正在发错的 bug**——两侧 path 与 roles **零差异**。风险在于**结构性**：17 条三元组在两处独立维护，新增/改权限时漏改任一侧即产生"能进页面但菜单不显示"或反向权限泄漏。
- **影响等级**：**高**（结构重复 + 安全语义敏感；当前无一不一致）

---

## 三、无用代码问题清单（48 项）

### 3.1 高影响（8 项）

#### U-1 六个 `@Deprecated(forRemoval=true)` 编排类，生产零调用（986 行）
- **位置与提交行数**：

| 文件 | 提交行数 | main 引用 | test 引用 | 备注 |
|---|---|---|---|---|
| `agent/executor/DrivingAgentExecutor.java:1-577` | **577** | 5（**全部为 javadoc 提及**） | 33 | README 报 525 |
| `agent/role/executor/RoleAgentExecutor.java:1-136` | **136** | 1（来自同样死的 `RoleAgentReplanner`） | 67 | README 报 118 |
| `agent/planner/DrivingAgentPlanner.java:1-66` | **66** | 1（javadoc `{@code}`） | 4 | README 报 59 |
| `agent/role/planner/RoleAgentPlanner.java:1-69` | **69** | **0** | 5 | README 报 60 |
| `agent/replanner/DrivingAgentReplanner.java:1-69` | **69** | 1（javadoc） | 4 | README 报 62 |
| `agent/role/replanner/RoleAgentReplanner.java:1-69` | **69** | **0** | 4 | README 报 61 |
| **合计** | **986 行** | | | README 全部偏低 |

- **代码类型**：废弃遗留代码
- **证据**：生产命中的具体行逐条落盘，**全部为注释**：`DrivingAdviceAgentService.java:30`（javadoc `{@code}`）、`TracedSupervisorEdgeAction.java:147`、`TrajectoryStructuredLogger.java:28`、`AgentGraphRegistry.java:792`、`GraphToolCallbackFactory.java:71`、`RoleAgentFactCollector.java:24`、`RoleAgentToolRegistry.java:127`、`AgentGraphExecutionService.java:191`。实际调用只来自 `src/test`（`DrivingAgentWorkflowTest`、`RoleAgentPlannerTest`、`RoleAgentExecutorTest`、`RoleAgentReplannerTest`、`RoleAgentTestFixtures`、`NoLegacyOrchestrationOnDegradeTest:55-60`）。测试文件本身甚至**硬编码这 6 个类名**充当"退役证据"。
- **影响等级**：**高** —— 986 行死代码 + 6 个被 Spring 无条件实例化却永不参与请求的 `@Component`。
- **可能误报**：`DrivingAgentExecutor` 表面有 5 次 main 命中，粗看像"有生产调用者"；逐条落盘后证明全是注释。若将来有人把注释改成代码即失效，但**当前形态确定是死的**。

#### U-2 `RoleAgentNarrativeService`（487 行）+ `RoleAgentExecutionBoundary`（219 行）
- **位置**：`agent/role/service/RoleAgentNarrativeService.java:1-487`、`agent/role/service/RoleAgentExecutionBoundary.java:1-219`
- **代码类型**：废弃遗留代码
- **证据**：两者均 `@Deprecated(forRemoval=true)` 且注释声明"**没有任何生产调用者**"。`RoleAgentNarrativeService`：main=**0**、test=5，`new RoleAgentNarrativeService(` **仅出现在 `RoleAgentNarrativeServiceTest:47,303`**；其公开入口 `enrich(...)`（`:116`/`:127`）在字节码中**无任何 invoke 指令**。`RoleAgentExecutionBoundary`：main=8，但**8 次全部落在上面的死类内**（构造点 `:82/:89/:99/:113`、字段 `:47`）。
- **连带**：`RoleAgentExecutionBoundary` 自带**同名不同族**的嵌套异常 `RoleAgentExecutionBoundary.DeadlineExceededException`（`:217`），与 `graph/runtime/DeadlineExceededException` 构成两套并行超时语义——只有这条死链路使用嵌套版本（`RoleAgentNarrativeService.java:427`）。
- **资源开销**：`RoleAgentExecutionBoundary` 创建 `ThreadPoolExecutor` + `nestedExecutor` + 静态 `FALLBACK` 实例。
- **影响等级**：**高** —— 706 行 + 生产环境两个无用线程池 + 一套重复的 deadline 语义。
- **可能误报**：`RoleAgentNarrativeService` 依赖的 `OpenAiChatService` 与 `RagContextAssembler` **本身是活的**（`OpenAiChatService` 经 `AiChatController` 与 `AiConversationChatService` 使用），故**不能连带删除这两个依赖**。

#### U-3 `DrivingAgentResponse` 三个永不被消费的字段及其装配链
- **位置**：`agent/model/DrivingAgentResponse.java:21`（`advice`）、`:38`（`totalWrongTimes`）、`:43`（`replanningRounds`）、`:44`（`knowledgeStatus`）；`AgentGraphExecutionService.java:200`（`MAX_ADVICE_PROJECTION_CODE_POINTS`）、`:1442`（`bound(value, …)`）、`:1310`（注释承认 `replanningRounds` 被复用承载 Supervisor 轮次）
- **代码类型**：未引用代码实体 + 废弃遗留
- **证据**：全库 grep `replanningRounds|knowledgeStatus` —— **生产 Java 与全部前端代码零命中**，仅存在于 `docs/` 与 `springboot/src/test`。`advice`：前端 **0 处渲染**；`DrivingAgentPanel.vue:131-142` 注释明确写"这里**刻意不再**渲染 `result.advice`……DTO 字段为兼容保留，不在此渲染"，`StudentDriving.test.js:440-464` 有专门用例断言 `.advice-text` **不存在**。
- **问题描述**：后端**仍在为这些死字段做计算**——`AgentGraphExecutionService.java:1442` 会把 `advice` 截断到 160 码点（配套专用常量 `:200`），并将结果序列化进每一次响应的 JSON（含落库的 `result_json`）。
- **影响等级**：**高** —— 活代码持续计算并传输无人消费的字段。
- **可能误报**：仓库外客户端可能消费 `knowledgeStatus`；`advice` 有明确测试断言其不被渲染，属确定死字段。

#### U-4 零字节文件 `vue/src/views/coach/MyStudents.vue`
- **位置**：`vue/src/views/coach/MyStudents.vue:1`（文件长度 **0 字节**）
- **代码类型**：冗余资源 / 空文件
- **证据**：`Get-Item .Length -eq 0` 确认；全库 grep 该文件名**零引用**。路由 `/app/my-students`（`router/index.js:43`）指向的是 `@/views/teaching/CoachStudents.vue`。`views/coach/` 目录内**仅此一个文件**，删除后目录为空。全仓 92 个 0 字节文件中，**91 个在 `node_modules`（第三方包固有）**，仅此 1 个属自研源码。
- **影响等级**：**高** —— 与 README 的"我的学员"模块同名，**极易被误认为有效实现并整页重写**。
- **可能误报**：可能是刻意的占位文件；但无任何引用且目录将变空，无保留价值。

#### U-5 未引用静态资源 `bg.png`（1.86 MB）+ 断链的 favicon
- **位置**：`vue/src/assets/imgs/bg.png`（**1,908,354 字节**）、`vue/src/assets/imgs/logo.png`（24,793 字节）、`vue/index.html:5`、`vue/src/assets/imgs/home-hero-source.txt:1`
- **代码类型**：冗余资源
- **证据**：
  - `bg.png`：`vue/src/**` 内 grep **0 命中**；`home-hero-source.txt:1` 写明"Source: local asset bg.png in this directory, reused as home-hero.jpg"→ **已被 `home-hero.jpg` 取代**，两者并存冗余约 **2.1 MB**。
  - **favicon 断链（较我早期报告更严重）**：`index.html:5` 声明 `<link rel="icon" href="/logo.png">`，但 `vue/public/` 下**只有 `favicon.ico`（6,386 B），无 `logo.png`**；`vue/dist/` 亦只有 `favicon.ico`。唯一 `logo.png` 位于 `vue/src/assets/imgs/`，**不在 `public/` 内，无法经 `/logo.png` 访问** → **一次真实的 404 请求**。
- **影响等级**：**高**（仓库内最大无用二进制 + 一个用户可见的 404）
- **可能误报**：无。

#### U-6 构建产物与依赖树入库
- **位置**：`vue/node_modules/**`（**14,147 个已跟踪文件**，工作区 206.4 MB）、`vue/dist/**`（**24 个已跟踪文件**）、`.tools/**`（43.84 MB，未跟踪但未被忽略）
- **代码类型**：冗余资源
- **证据**：
  - `git ls-tree -r --name-only HEAD -- vue/node_modules` = **14,147**；`git ls-files` 仓库总计 **14,858** → **node_modules 占已跟踪文件的 95.2%**。
  - `git ls-files -i -c --exclude-standard` = **14,184 / 14,858 = 95.5%**（另一独立方法，两者一致）。
  - `git log --diff-filter=A -- vue/node_modules` 显示它被 **≥3 次**删除后重新提交（`bc886f3 Initial commit`、`86fbb89`、`abcf327`），每次重装产生近乎全量 diff。
  - **`.gitignore:2` 确有 `node_modules/`，`.gitignore:3` 确有 `dist/`，但规则对已跟踪文件无效。** 反例证明规则书写正确：`springboot/target` tracked = **0**（`.gitignore:5:target/` 生效）。
  - `vue/dist` 正在持续制造工作区 ` M`/` D` 噪音。
  - `.tools/`：`git ls-files` = 0、`git status --porcelain` = `?? .tools/`（**未被忽略**），仅 `*.log` 被 `.gitignore:10` 命中；裸露内容包含 `report-review.univer`（11.7 MB）、`2026-09-15-biz_question-capacity-test.sql`（10.96 MB）、`admin-token.txt` → **一次 `git add -A` 即把 43.84 MB 与凭据文件带入历史**。
- **影响等级**：**高** —— 仓库体积失控、`git status`/`diff` 失去可用性、clone 成本极高、存在误提交凭据风险。

#### U-7 根目录 `jiakao_yidiantong.sql` 是过期副本，且全库 schema 分散无迁移工具
- **位置**：`jiakao_yidiantong.sql`（2,959,193 B）↔ `database/jiakao_yidiantong.sql`（2,961,340 B）
- **代码类型**：废弃遗留代码（数据层）
- **证据**：
  - Hash 不同（`3796C067…` vs `1D4766C6…`）；`CREATE TABLE` 计数 root=**14** / database=**16**，差值恰为 `biz_mock_exam_session`、`biz_question_action`。
  - 结构性证据：root 版 `:2513` 仍是 `INDEX idx_user_question`（非唯一），database 版 `:2534,2552` 已是 `UNIQUE INDEX uk_user_question` —— **root 版正是 `V20260728__p0` 要替换掉的旧索引**。
  - 文件头 Navicat 导出行时间不同（root `15/06/2026`，database `20/05/2026`），属不同时点分叉导出而非简单子集。
  - **合并全部迁移后仍缺 4 张表**：`biz_ai_agent_run`、`biz_ai_conversation`、`biz_ai_message`、`sys_ai_rag_index_state` —— 它们**只存在于 `database/migrations/`**，两份 dump 均未包含。
  - **全项目无 Flyway/Liquibase**：`pom.xml` 无相关依赖；`application.yml` 无任何 `flyway`/`schema.sql`/`data.sql` 配置 → **17 个迁移全靠人工执行**。
- **影响等级**：**高** —— 按 README 主脚本初始化的数据库缺少 AI 与模拟考试表；无迁移框架使 schema 漂移不可机械发现。
- **可能误报**：README:58-59 已声明 root 版为"历史文件"，误用风险有限；但"缺 4 张表 + 无迁移工具"是客观缺口。

#### U-8 损坏的 Maven 发行包入库（1.5 MB，截断）
- **位置**：`apache-maven-3.9.6-bin.zip`（1,567,888 B）
- **代码类型**：冗余资源（截断的二进制构建产物）
- **证据（Lead 全文件字节扫描）**：

| 检查 | 结果 |
|---|---|
| 文件头 | `50 4B 03 04` — **合法 ZIP local file header** |
| 全文件 `PK\x03\x04`（local header） | **65 次** |
| 全文件 `PK\x05\x06`（EOCD 中央目录） | **0 次** |
| 首条目 | `apache-maven-3.9.6/`，method=0（store），compressed=uncompressed=0 → 目录项 |
| 体积 | 官方 `apache-maven-3.9.6-bin.zip` 约 9.1 MB → 本文件仅 **16.4%** |
| git | `git ls-files` = 1；`git log` = `bc886f3 Initial commit`（2026-05-05 提交，1 次） |
| 引用 | **全仓 0 引用**（`.md/.yml/.xml/.js/.java/.ps1/.sh/.cmd` 全类型扫描） |

- **影响等级**：**高** —— 结构为"有 local headers、无中央目录索引"，1.5 MB 无效二进制永久占用 git 历史，且无法用于任何离线构建。
- **可能误报（保守说明）**：`local header` + 无 EOCD 也可能出现在流式/分段归档中，若每条目带 data descriptor 则仍可能被部分工具顺序读取。**我未验证中央目录可用性**（沙箱内 `System.IO.Compression.ZipFile` 类型不可用），故"无法解压"标为**高度可能但非 100% 证实**；"规模异常（16.4%）、零引用、已入历史"三点**已确定**。

### 3.2 中影响（15 项）

| ID | 位置 | 类型 | 证据要点 |
|---|---|---|---|
| **U-9** | `common/ResultCode.java:15`（`CONFLICT`） | 无用常量 | `ResultCode.CONFLICT` → main=0, test=0, vue=0；业务侧宁可用魔法数字 —— 6 处全为测试里手写 `new BusinessException(409, "EXAM_..._CONFLICT: ...")`（`MockExamSessionTest:683,690,1076,1082,1092,1098`）。**语义重复：错误码 409 有两套表达。** |
| **U-10** | `config/SecurityConfig.java:41-44` | 死 Bean | `AuthenticationManager` 全项目仅 3 行命中且**全在本文件**（`:8` import、`:42` Bean 方法、`:43` getter），test=0；无任何字段/参数注入，也无 `formLogin`/`authenticationProvider` 隐式消费。留给读者"存在自定义认证流程"的错觉。 |
| **U-11** | `controller/AuthController.java:33-37`、`service/AuthService.java:84-114`、`dto/RegisterRequest.java:1-18`、`vue/src/api/auth.js:7-9`、`config/SecurityConfig.java:53` | 废弃遗留（**高影响见 §3.3**） | — |
| **U-12** | `controller/AiChatController.java:75-130`（6 个构造器）、`:255-258`（私有 `streamAsync` 三参重载） | 死代码 + 反射专用脚手架 | `new AiChatController(` → **main=0, test=16**；生产仅走 `@Autowired` 四参。`:256` 的私有三参重载在 main 中除声明外**零调用**（`:242` 调的是四参版），测试经 `AiChatController.class.getDeclaredMethod("streamAsync", SecurityUser.class, AiChatRequest.class, SseEmitter.class)`（`AiChatControllerStreamingTest:808-809`）**反射调用** → 生产路径不可达。 |
| **U-13** | `controller/OpenAiChatService.java:57-111`（6 个构造器） | 死代码 / 过度重载 | `new OpenAiChatService(` → **main=0, test=33, docs=1**；生产仅 `@Autowired` 的 `:65`。 |
| **U-14** | `service/MockExamService.java:100-106`（7 参构造器） | 死代码 | **全仓库零调用（main=0, test=0）** —— 另两个测试夹具（`MockExamSessionTest:63`、`MockExamActionTest:40`）都传 **8 参**，走 `:109-121`。**连测试都没用。** |
| **U-15** | `agent/role/tool/RoleAgentToolRegistry.java:93-108`、`:110-113` | 未引用方法 | `execute(String, RoleAgentToolContext)` ×2 重载 → main 外部调用者 **0**（活路径走 `require()` + 工具自身 `execute`：`RoleAgentFactCollector:88-94`、`GraphToolCallbackFactory:438`）。**⚠️ 只能删这两个方法，不能删类**——`require`/`names` 在活路径仍被使用（`AgentGraphExecutionService:1249`、`AgentGraphRegistry:102`）。 |
| **U-16** | `agent/tool/DrivingAgentToolRegistry.java:56-65` | 未引用方法 | `execute(DrivingAgentStep, DrivingAgentToolContext)` → main 唯一调用者 `DrivingAgentExecutor.java:157`（U-1 死类）。同理只能删方法。 |
| **U-17** | `agent/graph/runtime/GuardrailTripException.java:60-67` | 未引用方法 | `budgetExhausted(DeadlineExceededException)` → 全仓**调用点 0（连测试都没有）**，而类 javadoc 声称存在这条 deadline→guardrail 转换。 |
| **U-18** | `agent/graph/model/AgentGraphRunContext.java:102`、`:170`、`:190`、`:195`、`:302` | 未引用方法 | `sync()`、`totalBudget()`、`reserved()`、`callsGranted()`、`maxWaitWindow()` → main 内零外部调用，仅 `SyncLatencyBudgetTest`/`AgentGraphRunContextTest`/`TrajectoryRecorderTest` 使用。删除需同步改测试。 |
| **U-19** | `agent/graph/runtime/DeadlineExceededException.java` | 未引用方法 | `granted()`/`minimumViableTimeout()`/`timedOut()` → 生产只做 `instanceof` 归类（`AgentGraphRegistry:587`、`GraphExpertFactory:306`），三个访问器仅测试断言使用。 |
| **U-20** | `agent/graph/trajectory/TrajectoryReplayService.java:48-50` | 未引用方法 | `render(List)` 与 `replay(List)` → 生产只会调用 `renderLines(List)`（唯一生产调用点 `TrajectoryTurnLogWriter.java:70`）。 |
| **U-21** | `agent/role/model/RoleAgentAnalysisType.java:78-80` | 连带死亡 | `usesKnowledge()` → 全仓唯一调用点是 `RoleAgentNarrativeService.java:181`（U-2 死类）。且它与 yml 的 `tools` 声明已不一致（yml 从未提到"知识"开关）。 |
| **U-22** | `agent/role/tool/RoleAgentToolContext.java:67-69` | 生产死 | `forRetry(boolean)` → main 唯一调用者 `RoleAgentExecutor.java:69`（U-1 死类）。 |
| **U-23** | `agent/role/profile/RoleAgentProfileRegistry.java:66-75` | 未引用方法 | `allowedTools(RoleAgentProfile)` → main 外部调用者 0，仅 `RoleAgentPlannerTest:66,332,335,339,347,359`。 |
| **U-24** | `vue/src/utils/labelMaps.js:220-248` | 未引用代码实体 | 8 个 `*LabelMap()` 导出访问器（`statusLabelMap`、`subjectLabelMap`、`graphIdLabelMap`、`finalAuthorLabelMap`、`guardrailKindLabelMap`、`priorityLevelLabelMap`、`aggregateCategoryLabelMap`、`aggregateValueLabelMap`）→ **每个均为 0 调用点**。**⚠️ 关键约束：同文件 `:24-155` 的常量字典与中文字面量必须逐字保留**——后端 `GuardrailTest.java:247-250`、`RoleAgentResultAssemblerTest.java:1424-1427` 直接读取该文件文本做断言。即"可删访问器、不可动字典"。 |
| **U-25** | `vue/src/features/role-agent/catalog.js:47,48,49,72,73` | 未引用代码实体 | 5 个零引用同义别名：`ROLE_WORKSPACES`、`PERIOD_OPTIONS`、`ANALYSIS_CATALOG`、`sanitizeWorkspaceQuery`、`parseRoleAgentQuery`，总命中各 **=1**（仅定义行）；真名 `parseWorkspaceQuery` = **13**。`:72-73` 尤为典型——同一函数对象的第 3、4 个别名。 |

### 3.3 U-11 补充：旧版注册链路整体为死代码（**高影响**，因编号分布在 3.2 节，此处单列）

- **位置**：`controller/AuthController.java:33-37`、`service/AuthService.java:84-114`、`dto/RegisterRequest.java:1-18`、`vue/src/api/auth.js:7-9`、`config/SecurityConfig.java:53`
- **代码类型**：废弃遗留代码（三层完整链路 + 前端导出）
- **证据（Lead 全路径 grep 命中清单）**：

| 符号 | 全部命中 | 结论 |
|---|---|---|
| `RegisterRequest` | **仅 5 处，全在 main**：`AuthController.java:7,34`、`RegisterRequest.java:8`、`AuthService.java:10,88` | **test=0, vue=0** → 仅服务旧链路自身 |
| `auth/register`（精确路径） | `SecurityConfig.java:53`（permitAll 白名单）、`vue/src/api/auth.js:8`（函数定义） | 无第三处 |
| 前端 `import ... from '@/api/auth'` | 5 处：`stores/user.js:3`(fetchMe)、`Login.vue:34`(login)、`Register.vue:27`(registerStudent)、`RegisterCoach.vue:32`(registerCoach)、`RegisterSchool.vue:35`(registerSchool) | **无人导入 `register`** |

- **问题描述**：`vue/src/api/auth.js:7-9` 导出的 `register()` 函数**没有调用方**（三个注册页各自用 `registerStudent`/`registerCoach`/`registerSchool`）。后端 `/auth/register` 端点、`AuthService.register()`、`RegisterRequest` DTO 构成**完整无生产消费者的三层链路**，且该路径仍挂在 `SecurityConfig.java:53` 的 `permitAll()` 白名单上 → **一个无人使用的公开未认证端点仍在对外暴露**。
- **影响等级**：**高**（维护面 + 攻击面；`AuthService.java:84-86` 的 javadoc 自称"兼容旧版"，即刻意的历史包袱）
- **可能误报**：仓库外客户端可能仍在调用——但子审计员已核查 `docs/报告/...postman_collection.json` **未含该路径**，仅 `docs/rest-api-endpoint-inventory.md:51` 有文档记录。

### 3.4 低影响（25 项）

| ID | 位置 | 类型 | 说明 |
|---|---|---|---|
| **U-26** | `vue/src/views/ai/RoleAgentWorkspacePage.vue:1-6` | 过度包装（疑似） | 6 行薄包装；是否有 views/components 分层约定无法判定。 |
| **U-27** | `vue/src/features/home/homeData.js:74-81` | 仅测试存活 | `normalizeRankings` → 总命中 4 处 = 定义 1 + 测试 3（`homeData.test.js:5,32,146`），**非测试引用 = 0**。 |
| **U-28** | `vue/src/views/HomePage.vue:363-365` | 同形函数增殖 | `openPractice`/`startExam`/`openSimulation` **三行函数体逐字相同**；`:48` 四类事件（`@open-practice`/`@start-practice`/`@open-simulation`/`@start-simulation`）只做一件事，`startExam` 被复用两次。**非死代码，但 3 个名字 1 个行为。** |
| **U-29** | `vue/.env.development:1`、`vue/.env.production:1` | 死配置项 | `VITE_BASE_URL` 在 `vue/src` 内**总命中 1**，即唯一读取点 `vue/src/utils/request.js:6`（**死文件内**）；活客户端 `vue/src/api/request.js:7` **硬编码 `/api`**。 |
| **U-30** | 9 处未使用 import（后端 main） | 未引用代码实体 | `GraphToolCallbackFactory.java:12`(RoleAgentType)、`RoleAgentResultAssembler.java:20`(LocalDate)、`AiRequestGuard.java:18`(Map)、`DrivingAgentController.java:7`(AgentGraphExecutionService)、`ExamRegistrationController.java:20`(NotNull)、`MockExamController.java:15`(QuestionExamVO)、`MockExamController.java:25`(List)、`AiChatResponse.java:3`(AllArgsConstructor)、`CoachStudentService.java:22`(HashMap) |
| **U-31** | 7 个从未被消费的 DTO/实体字段 | 死字段 | `GeoPointDto.java:16 rawLocation`（只写不读）、`OfficialExamScheduleInfoDto.java:19 probeBaseUrl`+`:22 lastCheckedAt`（前端只用 `officialPageUrl`/`remoteReachable`）、`CoachRankCardVO.java:12 schoolShortName`（前端读 `coach.schoolName`）、`UserListVO.java:19 avatar` + `SysUser.java:22 avatar`（`setAvatar` 零调用 → **恒 null**）、`MockProgressVO.java:8 maxWrong`（vue=0，序列化给前端但无人读） |
| **U-32** | `vue/src/components/home/ExamHub.vue:110` | 调试残留 | 生产保留的 `console.error('考试入口操作失败', error)` |
| **U-33** | `vue/src/utils/request.js:35` | 调试残留 | `console.log('err' + error)`（同文件已整体死代码） |
| **U-34** | `springboot/target/{budget.log, config-broader.log, config-broader2.log, cp.txt, rolecard-green.log}` | 废弃脚本产物 | 合计 35,126 B，修改时间均 2026/9/20 21:19–21:33；`target/` 已正确忽略，`mvn clean` 即清除（**未入库**） |
| **U-35** | `.tools/{backend-run,frontend-run,mvn-test,vitest}.log`（819 KB） | 废弃脚本产物 | 工作区日志，仅 `*.log` 被忽略 |
| **U-36** | `.superpowers/sdd/.../task-3-{full-suite,fix-round-1-suite,fix-round-1b-suite,fix-round-2-suite,fix-round-3-suite}.log` | 冗余资源 | 各约 426,500 B / 1,857–1,858 行，相邻两两仅 **341–342 行不同（约 81% 重合）**，合计约 2.13 MB |
| **U-37** | `docs/superpowers/evidence/task-10-{full,fix1-full,fix2-full}-suite.txt` | 冗余资源 | 各约 346,740 B，**均 1,614 行**，相邻两两仅 **225–228 行不同（约 86% 重合）**，合计 1.04 MB。**注意：`docs/test-inventory.md:499-509,644-661` 明确引用它们作为"三次递增收敛证据"，故属刻意留痕，非无引用垃圾。** |
| **U-38** | `docs/报告/_preview.univer`(2.67 MB)、`.tools/report-review.univer`(11.72 MB)、`.tools/preview-v2.univer`(2.52 MB) | 冗余资源 | 三份同源报告预览，合计 **16.14 MB**，均未跟踪且未被忽略 |
| **U-39** | `.tools/{2026-09-15-biz_mock_exam_session,2026-09-15-biz_question}-capacity-test.sql` | 冗余资源 | 5.95 MB + 10.96 MB 一次性容量测试数据 |
| **U-40** | `.tools/*-{1366x768,1920x1080}-home.png` × 6 | 冗余资源 | 三种浏览器 × 两种分辨率的同一首页截图 |
| **U-41** | `apache-maven-3.9.6-bin.zip` 相关 | （见 U-8） | 归档损坏 |
| **U-42** | `database/migrations/V20260915__review_content.sql`（150 B） | 约定破例 | **V/R 配对唯一断点**：`database/migrations/` 共 17 个已跟踪文件 = **9 个 `V*` + 8 个 `R*`**。逐对读取确认 **8 对 V/R 全部为真实配对**（V = 前滚、R = 回滚），**不存在字节重复或命名语义碰撞**（`R20260728__p0:1-3`、`R20260916:3-5` 均明写刻意保留项）。V/R 成对是仓库**明文要求**（4 份 plans 均成对 Create），但**无任何文档说明此例外**。 |
| **U-43** | `agent/graph/trajectory/TrajectoryReplayService.java`（225 行） | 部分死 | 见 U-20 |
| **U-44** | `vue/src/views/ai/RoleAgentWorkspacePage.vue` | 见 U-26 | — |
| **U-45** | `docs/agent-supervisor-graph-design-review-{round2,round3,round4}.md`、`-review.md` | 疑似废弃（见 §四 S-1） | 4 篇 mtime 同为 2026-09-20，**零交叉引用**；但 round4 自述"前三轮 33 条已落实"，且其快照数字已过期（记 15 个迁移，实测 17）。**作决策留痕可能需保留，故列疑点。** |
| **U-46** | `.idea/` 10 个已跟踪文件 | 与自身 `.gitignore` 矛盾（见 §四 S-2） | — |
| **U-47** | `docs/superpowers/reports/` 中 3/5 份验收报告零入站引用 | 冗余资源 | `2026-07-29-driving-ai-acceptance`、`2026-08-21-role-agent-situation-acceptance`、`2026-09-05-homepage-exam-acceptance` 各 0 引用；另两份各 1。**但验收报告本身是交付物，不应以"被引用"为唯一价值标准。** |
| **U-48** | `docs/superpowers/plans/2026-08-17-role-agents.md` vs `2026-08-20-role-agents-rebaseline.md` | 过程产物多轮并存 | `:32,54,250` 引用前者建立的 migrations 与 facts → **取代关系而非并列**；但被当前 specs 反向引用，不能判为无引用。 |
| **U-49** | `agent/graph/trajectory/TrajectoryBatchRunner.java`（317 行） | profile 门控 | main=0/test=19，`@Profile("trajectory-batch")`。**非死代码**（见 D-24）。 |

---

## 四、疑似问题说明（无法 100% 确认）

| ID | 内容 | 无法判定的原因 |
|---|---|---|
| **S-1** | `docs/` 内 4 篇设计评审文档（`agent-supervisor-graph-design-review.md` 22,821 B、`-round2.md` 20,733 B、`-round3.md` 13,175 B、`-round4.md` 36,675 B） | **零交叉引用**（grep 文件名 → refs=0），且 mtime 同为 2026-09-20。但存在明确取代链（round2 "16/16 已落实"、round3 "28/28"、round4 "33 条已落实"），新一轮可能仍是有效结论。**需作者确认哪一轮是当前有效结论**；且评审链本身是"决策留痕"，可能被答辩/审计要求保留。 |
| **S-2** | `.idea/` 10 个已跟踪文件与 `.gitignore:27:.idea/` **直接矛盾**（已解决凭据部分） | `git ls-files -- .idea` = **10**；`.idea/.gitignore` 只排除 `/shelf/`、`/workspace.xml`、`/httpRequests/`、`/mavenHomeManager.xml`、`/dataSources/`、`/dataSources.local.xml`。**含凭据的 `dataSources.local.xml` 正确地未入库**（`git status --porcelain --ignored` 显示为 `!!`）→ **无凭据泄露**。但具体问题存在：`.idea/jarRepositories.xml:5,10,15` **三个远程仓库 `id` 全部是 `central`**（其一为明文 HTTP `maven.aliyun.com`）；`misc.xml:11` 写入本机 SDK 名 `project-jdk-name="17"`；`MarsCodeWorkspaceAppSettings.xml:4` 固化第三方插件会话 ID；`compiler.xml:11-19` 声明 `jiakao-ydt-server` 而 `modules.xml:5-6` 只注册 `DrivingTest.iml`/`vue.iml` → **模块名不一致**。陈旧度：`git log -1 -- .idea/compiler.xml` = 2026-05-07，早于 HEAD（2026-09-21）**4.5 个月**。**二者只应保留其一**（删 `.gitignore:27` 或改白名单），但"是否有意共享 IDE 设置"需人工判断。 |
| **S-3** | 根 SQL 与 migrations 的"权威源"归属 | 已确证 root 脚本缺 2 表、主库脚本缺 4 表（U-7），但"全新部署应执行哪些脚本、以哪个为准"**没有机器可读的权威定义**（无 Flyway/Liquibase，`README.md:59` 只说"一般优先使用"）。属流程问题而非代码问题，需项目负责人裁定单一事实源。 |
| **S-4** | `application.yml` 中的明文凭据 | `:34` `password: Lhg2****（本仓库已脱敏）`（MySQL root 明文口令）；`:51`、`:135`、`:137` 三处为**同一** DashScope key 字面量。另 `git grep '1b3230****（本仓库已脱敏）'` → `vue/.env.development:2` 与 `vue/.env.production:2`（高德 Key **与安全密钥** `VITE_AMAP_SECURITY_JS_CODE=c27c9a…`，两份文件同值）。**这两份 `.env` 同时被 `.gitignore:13:.env.*` 覆盖却仍被跟踪**（加入规则前已跟踪）。`SPRING_DATASOURCE_*` 占位符在 yml 中 **0 次**出现 → 环境变量被硬编码值遮蔽。**无法确认这些是真实生产密钥还是已失效的测试密钥**，按只读约束仅作发现记录；高德 securityJsCode 属服务端签名用途、不应下发前端明文，且已永久进入 git 历史。 |
| **S-5** | 14 个角色工具类的合并可行性（D-2） | 已证明 11 个方法体字节级相同、3 个仅常量不同，但**未确认** `RoleAgentToolRegistry` 的 `List<RoleAgentTool>` 注入方式是否被测试夹具或启动期校验依赖到"14 个独立 Bean"这一形状（例如可能断言 Bean 数量）。**是否可安全改为数据驱动需读测试断言确认** —— 未逐条核查，故 D-2 的"可合并"结论保留疑点。 |
| **S-6** | `StudentAgentScopeResolver.resolve(SecurityUser)` 单参重载（F-9） | 是否为死代码取决于 `AgentGraphRegistry.java:779` 的 `requireIdentity` 调的是单参还是双参版本。**未读该行确认**，子审计员亦自标此反例。不列为结论。 |
| **S-7** | `AgentGraphHttpClientConfiguration` 的运行期生效性（D-23） | 已确认零文本引用，但**未验证** `ObjectProvider<RestClient.Builder>` 在运行期确实取到该 `@Primary` Bean（需启动容器，受只读约束）。标为"设计上非死、但零测试锚点"。 |
| **S-8** | Element Plus 全局安装 + 按需自动导入并存 | `vue/src/main.js:5,13`（全局 `app.use(ElementPlus)`）↔ `vite.config.js:25,26,27`（`AutoImport`/`Components` + `unplugin-element-plus`）。两套机制并存会使摇树优化失效，**但可能是有意为之**（保 `ElMessage`/`ElMessageBox` 样式）。**未验证打包产物体积**（不执行 build），故无法判定是冗余还是刻意。若确为刻意，应加注释说明，否则后继者会当冗余删掉。 |
| **S-9** | `docs/agent-supervisor-graph-prompt.md`（96,354 B） | 入站引用 9 处，但**全部是过程性文档与其自身产物**（5 个 design-review 文件、`.superpowers/recon/R0,R2`、`evidence/…task3-prompt-verbatim.txt`、2 份 specs/plans、`agent-graphs.yml`）；无任何运行时代码或用户文档引用。作为"实现契约原始需求"有归档价值，**删除会丢失需求可追溯性**，故列疑点。 |
| **S-10** | `vue/src/views/ai/RoleAgentWorkspacePage.vue` 6 行包装（D-37/U-26） | 是否有团队约定要求 views 与 components 分层，**无法从代码判定**。 |
| **S-11** | `docs/superpowers/plans/` 同功能多轮重定基文档 | 22 文件 / 712,866 B，其中 2026-09 一月内 12 份。rebaseline 通常因上游依赖变化，两轮都具决策价值；但按旧计划施工有风险。**属正常交付流程留痕。** |

---

## 五、审计过程中的自我勘误（3 处）

本报告的价值部分来自**主动纠错**，故单列。

### 勘误 1：`application.yml` graph 预算键 —— 5 死 → **4 死 2 活**

我曾在中间报告中依子审计员说法，把 `max-rounds`/`max-llm-calls`/`max-total-tokens`/**`max-prompt-tokens`**/**`message-window`** 五项一律视为死配置。**这是错的。**

**发现过程**：我第一次用 `Select-String -Pattern "\bgetMessageWindow\(\)"` → 命中 **0**，与我早前报告自述"`AgentGraphRegistry` 只读 `getMessageWindow()`(:210)"**自相矛盾**。去掉 `\b` 重测 → 各命中 **2 处**。

| getter | main 命中 | 位置 |
|---|---|---|
| `getMessageWindow` | **2** | `AgentGraphBuilder.java:73`、`AgentGraphRegistry.java:210` |
| `getMaxPromptTokens` | **2** | `AgentGraphBuilder.java:74`、`AgentGraphRegistry.java:217` |
| `getMaxRounds` | **0** | — |
| `getMaxLlmCalls` | **0** | — |
| `getMaxTotalTokens` | **0** | — |
| `getMaxReplans` | **0** | — |

**并已确证这两个键被真实消费**（不只被 bound）：`AgentGraphRegistry.java:209-211` 的 `messageWindow()` 与 `:216-218` 的 `maxPromptTokens()` 在 **`:445` 被传入 `.withContextBudget(messageWindow(), maxPromptTokens())`**；测试亦锚定（`ContextWindowBudgetTest.java:210,211,216-219`）。

**修正后结论**：真正无生产读取者的是 **4 个键** —— `ai.agent.graph.max-rounds:24`、`max-llm-calls:40`、`max-total-tokens:60000`、`ai.agent.max-replans:1`。**`max-prompt-tokens` 与 `message-window` 是活的。**

**方法论教训（已固化）**：`\b` 在"点号 + 标识符 + `()`"这类模式上**不可靠、会漏报**；对 Java getter 调用计数**不得**使用词边界。

### 勘误 2：代码行数口径 —— 我此前**系统性偏低**

我全程使用 `Get-Content | Measure-Object -Line`，它**只统计非空行**；已提交物理行数须用 `ReadAllLines`。

| 文件 | 我此前报（非空行） | 真实提交行数 |
|---|---|---|
| `DrivingAgentExecutor.java` | 525 | **577** |
| `DrivingAgentPlanner.java` | 59 | **66** |
| `RoleAgentNarrativeService.java` | 451 | **487** |
| `RoleAgentExecutionBoundary.java` | 200 | **219** |
| `RoleAgentNarrativeVerifier.java` | 2016 | **2156** |
| `RoleAgentResultAssembler.java` | 1141 | **1224** |

**修正后权威数据**：6 个 `@Deprecated` 编排类 = **986 行**（非我此前报的 885）；`RoleAgentNarrativeService`+`RoleAgentExecutionBoundary` = **706 行**；**生产零调用代码总计 1,692 行**（非 1,536）。

**附带发现**：`README.md:348` 声明的这 6 个类行数**全部偏低**（报 59/525/62/60/118/61，实际 66/577/69/69/136/69）→ **README 亦用非空行口径，同一份文档的行数不可作为核查基准**。

### 勘误 3：两个 scope resolver 的定性 —— "模块冗余"下调为"双类型表示的转换成本"

我曾在 D-13 中把 `StudentAgentScopeResolver` 与 `AgentScopeResolver` 列为"产出同源范围 → 冗余"。子审计员独立判定为**角色互补（学生本人 vs 教练/驾校/管理员）**，并列入"已排除候选"。

**我的原依据**是 `GraphToolCallbackFactory:516-520`、`:901-906` 的双向 `SecurityUser` 拼接转换。**采纳修正**：D-20 定性下调为"**双类型表示的转换成本**（低）"。**真正值得关注的是那两处转换，而非两个 resolver 本身。**

---

## 六、交叉印证的收敛结果

| 结论 | Lead 路径 | 子审计员路径 | 一致性 |
|---|---|---|---|
| 6 个 `@Deprecated` 类生产死 | grep 全库，生产命中仅注释/测试 | 类级计数 + 既有 `target/classes` 字节码 `javap` invoke 分析 | **一致** |
| `RoleAgentNarrativeService` 死 | 引用仅测试 | main=0, test=5，`new` 仅测试 | **一致** |
| `RoleAgentExecutionBoundary` 死 | 生产仅自身 | main=8 全来自死类 | **一致** |
| `RoleAgentNarrativeVerifier` 2,156 行**非死代码** | 未列为死代码（仅列为超大单类） | 明确"生产核心，绝不可删" | **一致** |
| 15 个 `RoleAgent*Tool` main=0 | 列为 **D-2 同形转发壳**（设计冗余，非死代码） | Spring 按 `List` 注入 + 工具名查找 → 生产可达 | **表面分歧，已解决**：同形冗余（可维护性）与不可达死代码（可达性）是不同维度。**两者都对：可合并，但不可按死代码删除。** |
| `application.yml` graph 预算键 | 我误报 5 个全死 | 报 5 个全死 | **双方都错**，实为 **4 死 2 活**（勘误 1） |
| 未使用 import = 9 处（main） | 脚本剥离 import 行后全文正则 | 逐文件剥离注释后比对 | **一致**（其 scope 内 6 处 + agent 包 3 处） |
| 无重复 REST 端点 | 枚举 24 controller 映射 | 脚本解析 21 controller / **88 端点**按 `verb+path` 分组 | **一致**（零重复） |
| `poi-ooxml` 非死依赖 | grep 得 0 命中后**未列为问题** | 反查 `hutool-all-5.8.26.jar` 内 `org/apache/poi/*` = 0、其 POM 无 `<dependencies>` → 必须显式声明 | **一致，且其证据链更完整** |
| `node_modules` 入库规模 | `git ls-files <path>` 逐路径 = 14,147 + 24 + 10 + 1 | `git ls-files -i -c --exclude-standard` = 14,184 | **一致**（2 文件差异来自 `vue/.env.*`） |

### 高价值"已排除候选"（各审计员合计 87 条，择要）

1. **`RoleAgentFactReader.readLegacy`/`readLegacyFact` 不是死代码** —— `read(String toolName, …)` 的 `case "COACH_FACTS","SCHOOL_FACTS","ADMIN_FACTS"` 分支（`:162-163`）在生产**会被走到**（这三个名字正是各角色 `RoleAgentAnalysisType.factToolName()`）。**这直接纠正了我主报告中对 `RoleAgentFactCollector.java:24` 注释的解读** —— 我曾引用该注释支持"旧链路已退役"，但 `readLegacy` 本身是活的。
2. **纯字节码判定的三个陷阱** —— `javap` 折行、同类内调用省略 owner、常量池 `Methodref` ≠ 被调用。子审计员据此把 `RoleAgentResultAssembler` 的 `publicFacts`/`calculatePriorities` 从"死"**撤回**为"活"（源码证明 `:544` 被 `:349` 调用）。**这是本项目中质量最高的自我纠错。**
3. **`IntegrationProperties.autoCreateTrainingOnAppointmentComplete` 非死字段** —— 被 `AppointmentController.java:162` 以 `is...()` 读取。**Lombok 为 boolean 生成 `is` 前缀 getter，用 `get` 前缀 grep 会漏报** → 方法论陷阱。
4. **`HomeStateBlock.vue` 不是死组件** —— 被 `SchoolDiscoverySection.vue:72` 以**别名 `StateBlock`** 导入并在 `:5/:6/:10` 使用。**仅按文件名 grep 会误判。** `AiConversationList.vue` 同理（`AiChatPanel.vue:125`）。
5. **`ApiRateLimitProperties`/`AiRagProperties`/`MilvusProperties`/`OpenAiProperties`/`RagProperties` 全部字段 getter 调用 > 0** → 无未读配置（除已列出的 `chunk`/`model`）。
6. **`RedisCacheConfig` 的 12 个 cache 常量**全部被 `withCacheConfiguration` + 至少一处 `@Cacheable`/`@CacheEvict` 引用 → 无死常量。`REVIEWS_PUBLIC_RECENT` 的问题是 **H1 的运行时失效**，不是常量未被引用。
7. **`MockExamService.GuestSessionStore` 与 DB 会话表并行实现**是有意的"游客不落库"设计（`:184-198`），非重复实现。
8. **所有 Mapper 非 BaseMapper 注解查询均有生产调用者**（逐一核查 19 个 `RoleAgentFactMapper` 方法 + 全部业务 Mapper）。
9. **`RagController` 的 `/ai/rag/search` 前端无调用但非死代码** —— `README.md:371` 与 `docs/rest-api-endpoint-inventory.md:308` 定义为运维验证接口，且 `RagSearchService` 被 `DrivingKnowledgeTool:51`、`RagContextAssembler:50` 生产调用。
10. **`BizExamVenue.region/latitude/longitude`、`BizExamRoute.routeName/mapImageUrl/routeDesc` 无 Java getter 调用但非死字段** —— 实体直接作 `@RequestBody`/JSON 响应体（`ExamVenueController:85,93,102,111`），经 Jackson + MyBatis-Plus 反射映射，前端表单实际使用（`VenueList.vue:45,46,49,132-144,232-235`）。
11. **`RoleAgentSensitiveDataPolicy` 的 30+ 调用点复用**是**成功的收敛**（`readableCaveat` 曾有两份正则，已收敛到 `readableTableNames`）→ 应作为正面范例。
12. **`docs/agent-supervisor-graph-{readme,design}.md` 不是过时文档** —— 被**运行时代码/测试**引用：`PlaceholderGraphAcceptanceTest.java:100`（`README = "docs/agent-supervisor-graph-readme.md"`）、`RealDashScopeGraphAcceptanceTest.java:82`、`agent-graphs.yml`。
13. **`GlobalExceptionHandler` 两分支均可达** —— `MethodArgumentNotValidException extends BindException`（`javap` 实测），问题是**重复**（D-16）而非不可达。
14. **`docs/报告/` 5 文件 9.49 MB 是报告交付物而非冗余** —— `.tools/docx/build.js:13-14` 的 `OUTDIR` 正是 `docs/报告`。
15. **`database/驾驶证考试…xlsx` 非死资源** —— 无 Java/JS 读取，但 `POST /questions/import` 端点存在（`QuestionController.java:116-137`），该 xlsx 显然是数据来源。

---

## 七、最终处置优先级

| 序 | 问题 | 理由 | 修复形态 |
|---|---|---|---|
| **1** | **H1** `ReviewController.java:29-32` 缓存自废 | **85 项中唯一的功能性缺陷**：缓存 100% 不可能命中，连带作废 TTL 与 `@CacheEvict`，每请求多一次无效 Redis `DEL` + 4 次 DB 查询 | 删除 `clear()` 3 行 **或** 删除 `@Cacheable` 与 TTL —— 二者不可并存 |
| **2** | **U-11** 旧注册链路死代码 + `permitAll` 白名单 | 唯一**仍在对外暴露的无人使用未认证端点** | 三层 + 前端导出 + 白名单项一并清理 |
| **3** | **D-21 / D-22** 配置开关四层冲突 + deploy 3 个死变量 | 唯一**直接导致生产与本地行为不一致**的问题 | 统一默认值；删 3 个死变量或改为占位符 |
| **4** | **U-6 / U-32** 14,147 个 `node_modules` + 24 个 `dist` 入库（占已跟踪文件 95.5%） | **投入产出比最高**：一条命令解决仓库体积与 diff 可用性 | `git rm -r --cached vue/node_modules vue/dist .idea`；补 `.tools/` 忽略规则 |
| **5** | **U-1 / U-2** 生产零调用死代码 **1,692 行** + 2 个无用线程池 | 作者已自行标注 `@Deprecated(forRemoval=true)` | **⚠️ 注意边界**：`RoleAgentNarrativeTemplates.deliveryFactConstraintFallback:60` 与 `RoleAgentToolRegistry` 的字段黑名单校验仍被活路径复用 → **只能删服务类/方法，不能删整个类** |
| **6** | **D-33** 前端角色权限表双实现 | 安全语义敏感；当前零差异但结构性风险持续 | 菜单由路由表派生（`MainLayout.vue:130` 已在取 `route.meta.title`，证明可推导） |
| **7** | **U-7 / U-42** 根 SQL 缺 4 表 + 无迁移框架 + V/R 9:8 断点 | 唯一影响"能否正确初始化"的一类问题 | 引入迁移工具或补齐主脚本；补 `R20260915` |
| **8** | **死配置 4 键**（`max-rounds`/`max-llm-calls`/`max-total-tokens`/`max-replans`）+ `RAG_CHUNK_*` + `rag.model` + `ai.model.*` | `agent-graphs.yml:11-14` 已自认"曾因此把死配置当调参点" | 删除或接线；至少加显式注释 |
| **9** | **U-3 / U-31** `advice`/`avatar`/`maxWrong` 等死字段 | 活代码持续为死字段付费（`AgentGraphExecutionService.java:1442` 仍在做 160 码点截断） | 移除字段与配套计算 |
| **10** | 各"多份真相源"（D-6~D-9、D-12、D-15~D-19、D-27、D-34~D-36） | 抽取公共基元即可，单项收益小但合计面广 | 下沉到 `util`/共享 service |

---

## 八、审计结论

四路并行审计（1 路由 Lead 亲自执行、3 路委派后逐项复核）共覆盖全栈 **289 个后端主文件（38,189 行）+ 128 个测试文件 + 131 个前端文件 + 17 个迁移脚本 + 88 个 REST 端点 + 全量配置与部署文件**，发现 **85 项问题（高 13 / 中 32 / 低 40）**。

**这个代码库的工程卫生度很高**：main 源码仅 **9 处**未使用 import、前端仅 **1 处**、**0 个未用 npm 依赖、0 处 TODO/FIXME、0 处被注释的业务代码、0 个死组件、0 个空目录、88 个端点零重复、10/10 pom 属性均有消费者、20 个 `@TableName` 全部有对应 Mapper 且被使用、所有非 BaseMapper 注解查询均有生产调用者、0 条不可达路由、0 处恒假条件分支**。

**问题不呈"散落脏代码"形态，而高度集中于三类结构性缺陷：**

1. **一套被取代的旧编排架构整层未清理** —— **1,692 行**生产零调用代码、2 个无用线程池、6 个被 Spring 无条件实例化的 `@Component`、3 条并行工具调用路径、2 条并行装配流水线、4 个测试专用构造器、1 个只能靠反射触达的私有重载、多套并行 deadline 语义；
2. **多份真相源（同一语义 2~9 份独立实现，且部分已漂移）** —— 跨语言词汇表（后端测试读前端 JS 文件断言）、角色权限表（router vs MainLayout）、两份 axios 客户端、两份结果装配器、4 份昵称解析、3 份分页校验、**5 份同名 `normalizeStatus` 3 种语义**、3 份用户名唯一性校验、3 份预算口径、9 处截断 helper、同一列在 migrations + 两份 dump 三处维护、提示词在 YAML 与 Java 各一份；
3. **构建产物与一次性过程产物入库** —— **95.5% 的已跟踪文件本应被忽略**，外加 1 个截断的 Maven 归档（16.4% 体积、零引用、无 EOCD）与 43.84 MB 未被忽略的 `.tools/`（含 `admin-token.txt`）。

**唯一需要"修复"而非"清理"的是 H1**（`ReviewController` 的 `clear()` 使 `@Cacheable` 永远失效）；**其余 84 项均可通过删除、统一默认值或抽取公共基元解决，无需重构，未发现任何"脏到需要重写"的代码。**

**证据强度**：所有 13 项高影响结论均经 Lead 亲自 `read` 源码或独立 `grep` 复核；各审计员提交的 **87 条"已排除候选"**（反向核查）已全部采信并用于防止误报；本报告记录并修正了审计过程中的 **3 处自我勘误**（§五）与汇总计数口径（§一），以及 **11 项遗留疑点**（§四，明确标注不确定性，不作确定结论）。

---

*本报告为只读审计产物。生成过程未修改、新增、删除任何项目文件，未执行任何构建、格式化或写入操作。所有结论均基于源码文本 + 全仓引用计数（部分辅以既有构建产物的字节码分析）双重证据，凡证据冲突处一律降级为"疑似"或"未上报"。*

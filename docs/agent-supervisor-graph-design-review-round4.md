# 设计补充清单（第四轮）：测试基座、模型装配与工具授权三处硬阻塞

**日期：** 2026-09-16
**评审对象：**
1. `docs/superpowers/specs/2026-09-16-agent-supervisor-graph-design.md`（1021 行，前三轮共 33 条已合并）
2. `docs/superpowers/plans/2026-09-16-agent-supervisor-graph.md`（1467 行，20 个任务）

**对照基准：** `docs/agent-supervisor-graph-prompt.md`、前三轮补充清单
**本文性质：** 给实施者的**第四轮补充清单**。请按【目标】列分别改设计文档或实施计划，**不动任何代码**。
**结论摘要：** 前三轮 33 条已落实，本轮复核未发现文档层面的新缺口，但发现 **3 处"验收门槛实际测不到 / 与现有代码硬冲突"的问题**（G1~G4），以及 6 处会让实施者当场卡住的实现级不一致（G5~G10）。前三轮反复强调的框架 API 行号，本轮已**逐条实证复核，全部正确**。前 16/12/5 条结论继续有效，不要重写。

## 编号约定与应用顺序

| 前缀 | 含义 |
| --- | --- |
| **G** | 第四轮补充项（本轮新增） |

应用顺序：**G1 → G2 → G3 → G4**（四条决定 M1 能不能"真的验收"，建议一次性改完设计 §16.1/§16.3 与计划 Task 2/3/6/11），再 **G5 → G6 → G7**（会让命令直接失败的项），最后 **G8~G10**（口径与归属整理）。

## 优先级速览

| 编号 | 严重度 | 一句话 | 目标 | 落点 |
| --- | --- | --- | --- | --- |
| G1 | 高 | 全仓库无 `@SpringBootTest`/`@TestConfiguration`，"启动测试"无处运行 | 计划 | Task 2/3/4、新增测试基座任务 |
| G2 | 高 | 唯一 `ChatModel` 断言过严，与 DashScope 自动配置直接冲突 | 计划 | Task 2 Step 1；设计 §7.1/§16.1 |
| G3 | 高 | 工具授权还有第二道更窄的门（绑定 analysisType），四张图的专家会被 403 | 设计 + 计划 | §4.1/§6.4/§8.2；Task 6 Step 3 |
| G4 | 高 | 运行记录没有 `analysisType`，"STUDY_PLAN 落到 run"无法成立 | 计划 | Task 11 Step 1 |
| G5 | 中 | `AgentGraphDefinition` 的 YAML 键名与提示词实际键名不一致 | 设计 + 计划 | §5.1/§5.3；Task 3 Step 1/4 |
| G6 | 中 | `springboot/target` 当前存在，M1 前置条件是 False | 计划 | Task 1 Step 1 |
| G7 | 中 | `AiAgentRunDetail` 现有 14 个组件，计划示例写 7 个参数 | 计划 | Task 12 Step 1 |
| G8 | 低 | `TransparentNode` 是 `NodeAction`，须用 `node_async(...)` 包装 | 计划 | Task 4 Step 5；设计 §6.1 |
| G9 | 低 | `starter-dashscope` 本地无 sources jar，与"全部 API 从 sources 核对"冲突 | 设计 + 计划 | §16.3、§3 |
| G10 | 低 | 阶段归属漂移：Task 8 与 M1 骨架交叉引用 | 计划 | Task 4 Step 1、Task 8 |

---

## 零、本轮已核验通过的事实（**先看这节，避免重复劳动**）

以下全部由本轮实证复核，实施者可直接引用，不必重查。

### 0.1 框架 RC2 API 与行号（逐条核对 sources jar，全部正确）

| Sources 文件 | 实际签名 / 位置 | 行号 | 计划引用 |
| --- | --- | --- | --- |
| `graph-core/StateGraph.java` | `StateGraph(String, KeyStrategyFactory)` | 162 | ✅ 一致 |
| | `addNode(String, AsyncNodeAction)` | 243 | ✅ |
| | `addNode(String, StateGraph)` | 334 | ✅ |
| | `addEdge(String, String)` | 359 | ✅ |
| | `addConditionalEdges(String, AsyncEdgeAction, Map)` | 418 | ✅ |
| | `compile()` | 461 | ✅ |
| | `START` / `END` 常量 | 61 / 66 | ✅ |
| `graph-core/KeyStrategyFactoryBuilder.java` | `addStrategy(String, KeyStrategy)` / `build()` | 48 / 198 | ✅ 一致 |
| `graph-core/KeyStrategy.java` | `REPLACE = new ReplaceStrategy()` / `APPEND = new AppendStrategy()` | 常量 | ✅ |
| `agent-framework/Builder.java` | `name` 116、`model` 127、`tools` 137/144、`instruction` 212、`systemPrompt` 217、`outputKey` 222、`includeContents` 252、`returnReasoningContents` 257 | 见左 | ✅ 全部存在 |
| `agent-framework/node/AgentLlmNode.java` | `renderTemplatedUserMessage(...)`：**跳过 `"messages"` 键（L390–393）、跳过所有 `List` 值（L395–398）** | 382–417 | ✅ 设计 §6.2 的警告为真 |
| | 模型输出同时写 `messages`（L268）与 `outputKey`（L269–270） | 268–270 | ✅ 与 I3 一致 |
| `agent-framework/flow/node/TransparentNode.java` | `implements NodeAction`，`apply()` 返回 `Map.of()` | — | ⚠️ 见 G8 |
| `graph-core/AsyncNodeAction.java` | `static AsyncNodeAction node_async(NodeAction)` | 45 | ✅ 包装方式可行 |
| `agent-framework/ReactAgent.java` | `outputKey` 缺省策略为 `ReplaceStrategy`（L684）；`includeContents` 缺省 true（L852 注释） | — | ✅ |

> **唯一例外**：`spring-ai-alibaba-starter-dashscope:1.1.0.0-RC2` 本地只有 jar + pom，**没有 sources jar**（只有 `-sources.jar.lastUpdated` 标记）。见 G9。

### 0.2 现有代码资产（结论：不需要新建，只需接线）

- **工具名全部存在且归属正确**：学生 4（`STUDENT_PROFILE`/`WRONG_BOOK`/`MOCK_EXAM_STATS`/`KNOWLEDGE_SEARCH`）；角色 14（`RoleAgentToolRegistry` 行 20–25，`owner()` 与 `RoleAgentAnalysisType` 一致）。
- **19 张卡与提示词原文一致**（学员 5 / 教练 5 / 驾校 5 / 管理员 4）；`STUDY_PLAN` 确实不在公开目录。
- **前端目标路径全部有效**：`DrivingAgentPanel.vue`(components)、`RoleAgentWorkspace.vue`/`RoleAgentResult.vue`/`AgentRunHistory.vue`(components/ai)、`StudentDriving.vue`(views/student)、`api/ai.js`、`features/` 已存在。
- **计划引用的 16 个既有测试文件全部存在**（含 `DrivingAgentWorkflowTest`、`AiHistorySchemaContractTest`、`RoleAgentEndpointSecurityTest` 等）。
- **快照数字属实**：`springboot/src` 327、`vue/src` 119、`vue/e2e` 2、`database/migrations` 15、`deploy` 4；前端 49 个测试文件；分支 `codex/agent-supervisor-graph`。
- 既有能力可直接复用：`DEGRADED` 状态、`expiresAt`、`recoverStale`、`RoleAgentSensitiveDataPolicy.redactModelText`、`RoleAgentNarrativeVerifier.isSafe`/`verifiedOrFallback`/`STATUS_WORDS`/`ACTION_WORDS`/180 码点截断。
- **构造器兼容要求成立**：`RoleAgentAnalysisResponse` 4 个构造器、`DrivingAgentResponse` 3 个构造器。
- `starter-dashscope` 的 POM（`spring-boot-starter` + `spring-ai-alibaba-autoconfigure-dashscope` + `configuration-processor`）**不传递 MCP**，离线可解；`spring-ai-alibaba-agent-framework` / `graph-core` 的 RC2 sources jar 均在本机 `.m2`。

---

## 一、必须补（验收门槛实际测不到 / 与现有代码硬冲突）

### G1｜"启动测试"在当前测试基座下无处运行

**严重度：** 高　**位置：** 计划 **Task 2 Step 1/5**、**Task 3 Step 5**、**Task 4 Step 7**；设计 §16.1（`ChatModelAvailabilityTest`、`RoleCardConfigTest` 两条）、§16.3 M1 行

**问题（实测事实）：**

| 事实 | 证据 |
| --- | --- |
| 测试源码共 **86 个 Java 文件**，`@SpringBootTest` 命中 **0**，`@TestConfiguration` 命中 **0**，`@ExtendWith` 仅 2 个文件 | `Get-ChildItem springboot/src/test -Recurse -Filter *.java` + 全量 `Select-String` |
| 唯一会启动 Spring 上下文的写法是 `@SpringJUnitConfig` + 内联 `TestConfig` + `@ContextConfiguration(classes=...)`，**只装载显式声明的 bean，不跑自动配置** | `springboot/src/test/java/com/jiakao/ydt/config/SecurityConfigAiStreamTest.java` 行 39–42 |
| 因此计划里的 `context.getBeansOfType(ChatModel.class)`、`RoleCardConfigTest` 的"证明每类非法配置使 context 启动失败"、`AgentGraphTopologyTest` 的"生产/测试 registry 隔离"**都没有可运行的载体** | 上述三处测试代码 |

**要求的改动：**

1. 计划里**新增一个显式的测试基座任务**（建议插在 Task 1 与 Task 2 之间，或作为 Task 2 Step 0），产出：
   - `springboot/src/test/java/com/jiakao/ydt/agent/graph/GraphTestContext.java`：以 `ApplicationContextRunner`（Spring Boot 提供、无需 `@SpringBootTest`）或 `@SpringJUnitConfig` + `@Import` 承载图链路装配；
   - 明确"离线 stub `ChatModel` 通过 `@TestConfiguration` 注入"，与 §16.1"默认离线 stub"对应；
   - 说明为何**不引入 `@SpringBootTest`**（避免拉起 MySQL/Milvus/Redis 相关自动配置）——若确实需要，必须写清 profile 与排除项。
2. 设计 §16.1 的两条"启动测试"措辞**补一句基座要求**，否则验证者无法判断门槛是否真的被执行。

**建议措辞（设计 §16.1 开头追加）：**

> 本节的"启动测试"统一指**图链路最小上下文测试**：使用 `ApplicationContextRunner`（或带显式 `@Import` 的 `@SpringJUnitConfig`）装配 `AgentGraphModelConfiguration`、图注册表与 stub 模型，**不启动完整 Spring Boot 应用**（现有测试基座无 `@SpringBootTest`，避免引入数据库/向量库依赖）。任何"容器内 bean 唯一性""非法配置导致启动失败"的断言都必须在此基座上执行，并在测试类名与报告中体现。

**验收：** `mvn -q -Dtest=ChatModelAvailabilityTest,RoleCardConfigTest test` 能真实运行并复现"红→绿"两态；基座类本身有一次启动成功日志。

---

### G2｜唯一 `ChatModel` 的断言口径过严，与 DashScope 自动配置冲突

**严重度：** 高　**位置：** 计划 **Task 2 Step 1**（断言）+ Step 4（装配说明）；设计 §7.1（末尾一句）、§16.1 `ChatModelAvailabilityTest`

**问题（实测事实）：**

1. 现有生产代码**完全没有** Spring AI 的 `ChatModel`/`ChatClient` bean：`OpenAiChatService` 是对 DashScope OpenAI 兼容端点的**原生 HTTP 调用**（`body.put("model", ...)`，行 157/311）。
2. 新增 starter 后会带来自动配置：`spring-ai-alibaba-autoconfigure-dashscope` 的 `AutoConfiguration.imports` 注册了 **8 个**自动配置，第一个就是 `DashScopeChatAutoConfiguration` → 容器里会出现 `DashScopeChatModel` bean。
3. 计划 Task 2 Step 1 断言 `context.getBeansOfType(ChatModel.class)).containsOnlyKeys("agentGraphChatModel")` → **必挂**；而设计 §16.3 M1 只要求"不产生 chat/embedding/tool bean **歧义**"，两者不是同一口径。
4. 第二轮 F1 已明确"优先用 `@ConditionalOnMissingBean` 或显式 `@Primary` 收敛，**不得**通过关闭自动配置来规避"——但实施计划里**没有落任何一条**。

**要求的改动：**

1. 计划 Task 2 Step 1 断言改为**图链路候选唯一**（与设计口径一致），例如断言"注入图运行时的 `ChatModel` 解析到 `agentGraphChatModel`，且该 bean 被 `TracedChatModel` 包装"，而不是断言容器里只能有一个 `ChatModel` 类型的 bean。
2. 计划 Task 2 Step 4 **补一条显式收敛手段**：`@Primary` 或 `@ConditionalOnMissingBean`（照 F1 的结论），并写清 `agentGraphModelName=qwen-plus` 的来源。
3. 设计 §7.1 末句"原始 DashScope 模型不能作为第二个可被图链路自动选择的 `ChatModel` 候选暴露"**建议加脚注**：说明自动配置仍会注册 `DashScopeChatModel`，收敛点在哪、如何验证。否则实施者会照字面去"消灭"那个 bean，从而违反 F1。

**建议措辞（设计 §7.1 追加）：**

> 收敛口径说明：新增 starter 后自动配置会注册原生 `DashScopeChatModel`，本设计**不要求、也不允许**通过关闭自动配置来消除它。要求是：图链路的模型装配点（`AgentGraphModelConfiguration` → `TracedChatModel`）解析唯一，且该解析结果是 `@Primary` 或 `@ConditionalOnMissingBean` 收敛后的记账模型。`ChatModelAvailabilityTest` 断言的是**图链路解析唯一**，不是容器内 `ChatModel` bean 总数唯一。

**验收：** M1 门槛同时满足：① `ChatModelAvailabilityTest` 绿；② `RagFeatureConfigurationTest`、`OpenAiChatServiceSpringConstructionTest`、`RagExternalClientLazyTest` 绿；③ 启动日志中无歧义报错。

---

### G3｜工具授权还有第二道更窄的门（绑定 `analysisType`），四张图的专家会被 403

**严重度：** 高　**位置：** 设计 §4.1（`AgentGraphRegistry`/工具适配职责）、§6.4（专家 ReAct 的工具执行校验）、§8.2（`analysisType` 语义）；计划 **Task 6 Step 1/3/5**

**问题（实测事实）：**

`springboot/src/main/java/com/jiakao/ydt/agent/role/tool/RoleAgentToolRegistry.java` 行 72–77 有三重条件：

```java
if (tool.owner() != context.scope().agentType()
        || context.analysisType().roleAgentType() != context.scope().agentType()
        || (!context.analysisType().factToolName().equals(toolName)
        && !context.analysisType().fixedToolNames().contains(toolName))) {
    throw new BusinessException(403, "当前角色不允许该 Tool");
}
```

即**工具权限的第二道门绑定在 `RoleAgentAnalysisType` 上**。对照设计 §6.3/§8.2"`analysisType` 只是用户目标与上下文，不限制 Supervisor 的专家集合"：

| 图 / 专家 | 角色卡声明的工具（设计 §5.3） | 该 analysisType 的 `fixedToolNames` | 结果 |
| --- | --- | --- | --- |
| 管理员 `data_quality_expert`（如 `PLATFORM_PULSE` 上下文） | `ADMIN_DATA_QUALITY` | `ADMIN_ONBOARDING`, `ADMIN_ENROLLMENT` | **403** |
| 管理员 `ai_governance_expert`（同上） | `ADMIN_AI_GOVERNANCE` | 同上 | **403** |
| 驾校 `school_progress_expert`（`COACH_LOAD_REVIEW` 上下文） | `SCHOOL_STUDENT_THEORY` | `SCHOOL_COACH_REVIEWS`, `SCHOOL_COACH_LOAD` | **403** |
| 教练/驾校 `*_knowledge_expert` | `KNOWLEDGE_SEARCH` | **不在任何 `RoleAgentAnalysisType` 中** | 无法构造 `RoleAgentToolContext`（其构造要求 `RoleAgentAnalysisType`），**结构性 403** |

补充事实：`RoleAgentAnalysisType`（9 个枚举）的 `toolName()` 与 `fixedToolNames()` 是所有工具归属的唯一来源（`ownerOf()` 依赖它）；`RoleAgentToolContext` 是 `record(RoleAgentAnalysisType, AgentScope, ...)`。

**要求的改动（二选一，必须显式写死，不能留给实施者猜）：**

**方案 A（推荐，符合 I2 与"只改 YAML"）：** 把图链路的工具授权完全移到角色卡白名单 + 图归属 + Scope 三道上，`RoleAgentToolRegistry` 增加一个**面向图专家的受控执行入口**（例如 `executeForGraph(toolName, scope, cardWhitelist, inputNames)`），**不再经过 `analysisType.fixedToolNames` 判定**；`analysisType` 仅用于旧链路与目录展示。

**方案 B：** 保留现有门，但设计层面**明确承认** `analysisType` 会收窄可用工具集合，并在 §5.3 每张卡的 `tools` 上标注"仅在 X/Y 分析类型下可用"。**注意：此方案与 §6.3/§8.2 的现有措辞直接冲突，且会让"新增专家只改 YAML"（I2）失效**，因此不建议。

**建议措辞（设计 §6.4 追加）：**

> **工具授权的唯一判定链（图链路）**
>
> 图专家的每一次工具调用只经过四道服务端校验，顺序固定：
> 1. 角色卡 `tools` 白名单（YAML）；
> 2. 该工具归属当前图（`owner()` 与图 `agentType` 一致）；
> 3. 当前身份 Scope（学生=本人；教练=本人名下同校学员；驾校=本校；管理员=平台聚合）；
> 4. 输入 schema 与客户端可控字段拒绝。
>
> **`analysisType` 不参与图链路的工具授权判定**（它只描述用户目标与上下文，见 §6.3）。旧 `RoleAgentExecutor` 链路继续沿用既有 `analysisType → fixedToolNames` 门控，两套入口不得互相放宽。
> `KNOWLEDGE_SEARCH` 属于公开题库知识证据，不参与业务事实工具归属表，但同样必须经过上述 1~4 道校验。

**验收：** 计划 Task 6 **新增失败测试**（当前缺失）：
- 管理员图在 `PLATFORM_PULSE` 上下文下调用 `ADMIN_DATA_QUALITY` / `ADMIN_AI_GOVERNANCE` **成功**；
- 教练图在 `TEACHING_PLAN` 上下文下调用 `KNOWLEDGE_SEARCH` **成功**；
- 学生图调用 `ADMIN_FACTS` **仍抛 `SecurityException`/403**，且原工具调用次数为 0；
- 反例：`analysisType` 换成同角色另一个枚举，结果不变（证明 `analysisType` 确实不参与图链路授权）。

---

### G4｜运行记录里没有 `analysisType`，"`STUDY_PLAN` 落到运行记录"无法成立

**严重度：** 高　**位置：** 计划 **Task 11 Step 1**（`oldStudentEndpointUsesStudentDrivingGraphAndInternalStudyPlan`）

**问题（实测事实）：**

| 事实 | 证据 |
| --- | --- |
| `AiAgentRunDetail` 是 **14 组件** record：`id, agentType, title, status, degraded, request, result, toolTrace, summary, errorType, errorMessage, startedAt, completedAt, durationMs` | `dto/aihistory/AiAgentRunDetail.java` |
| **没有 `analysisType` 字段**，也没有 `graphId`（新增项在计划 Task 10/12/16 才补） | 同上 |
| 数据库表 `biz_ai_agent_run` **没有 `analysis_type` 列**（只有 `agent_type`、`tool_trace_json`、`status`、`expires_at`） | `database/migrations/V20260729__ai_history_persistence.sql` |
| `AiAgentRunService.start(user, agentType, title, request, maxExecutionMillis)` 只写 `agentType`；`allowedAgentType` 白名单为 `STUDENT/STUDENT_DRIVING/COACH/COACH_TEACHING/SCHOOL/SCHOOL_OPERATION/ADMIN/ADMIN_GOVERNANCE` | `AiAgentRunService.java` 行 33–36、47–56 |
| 现有学生链路把 `STUDY_PLAN` 放进**请求 JSON**（`title/agentType=STUDENT_DRIVING`），而不是运行记录列 | `agent/service/DrivingAdviceAgentService.java` 行 132 |

因此计划里的 `assertThat(lastRun.analysisType()).isEqualTo("STUDY_PLAN")` **无法编译**（record 无该访问器）。

**要求的改动（三选一，建议 A）：**

- **A（推荐，零 schema 变更）：** 断言改为"学生同步调用产生的运行记录 `agentType == "STUDENT_DRIVING"` 且 `graphId == "student_driving_graph"`，请求 JSON 中 `analysisType/goal == "STUDY_PLAN"`，且 `STUDY_PLAN` 不在公开目录"。
- **B：** 若确实要把内部目标落到运行列，必须在设计 §8.4 与计划 Task 12 里显式新增 `analysis_type` 列与实体字段（属于 schema 变更，需同步 `R*` 回滚脚本）。
- **C：** 删除该断言，只在 `AgentGraphExecutionServiceTest` 里断言内部 `AgentGraphRequest.analysisType == STUDY_PLAN`。

**验收：** 该测试类编译通过且断言与运行记录实际字段一致；`AiAgentRunServiceTest`、`AiAgentRunControllerTest` 原地通过。

---

## 二、会让命令/代码直接失败的实现级不一致

### G5｜`AgentGraphDefinition` 的 YAML 键名与提示词实际键名不一致

**严重度：** 中　**位置：** 设计 **§5.1 示例**、**§5.3**；计划 **Task 3 Step 1（record 定义）/ Step 4（写 YAML）**

**问题：** 提示词第 0.5.1 节的 19 张卡使用 **snake_case** 键名，且设计 §5.3 要求"逐字承载原文"：

```yaml
  - name: student_profile_expert
    description: ...
    system_prompt: |          # ← snake_case
    output_key: student_profile_digest
    tools: [STUDENT_PROFILE]
    is_final_author: false
```

而设计 §5.1 示例与计划 Task 3 Step 1 的 record 用 **camelCase**：

```java
public record Expert(String name, String description, String systemPrompt,
                     String outputKey, List<String> tools, boolean finalAuthor) {}
```

两者直接绑定会失败或静默丢字段（`outputKey`/`finalAuthor` 为 null/false → §5.2 的"0 个 final author 就 fail-fast"会被触发，且错误信息会指向 YAML 而不是绑定问题）。

**要求的改动：**

1. 设计 §5.1 示例与 §5.3 的表头**统一**为提示词实际键名（`system_prompt`/`output_key`/`is_final_author`），或在 §5.1 明确"YAML 使用 snake_case，Java record 使用 camelCase，绑定层显式声明映射"。
2. 计划 Task 3 Step 1 的 record **补显式映射**（`@JsonProperty("system_prompt")` 等，或 loader 内统一 `PropertyNamingStrategies.SNAKE_CASE`），并在 Step 5 加一条绑定断言：解析后 `outputKey`/`finalAuthor`/`systemPrompt` 非空且与 YAML 一致。

**验收：** 新增断言"`agent-graphs.yml` 解析后 19 张卡的 `outputKey` 全部非空、`finalAuthor` 恰为 4 个 true"；反向用例：故意写 `isFinalAuthor:`（camelCase）时**必须报错**而不是静默为 false。

---

### G6｜`springboot/target` 当前存在，M1 前置不满足

**严重度：** 中　**位置：** 计划 **Task 1 Step 1**；设计 §17.1（第三轮 N2 已修好措辞）

**问题：** 本轮实测 `Test-Path springboot/target` → **True**（含 `classes`、`test-classes`、`surefire-reports`、旧 jar）。设计 §17.1 要求进入 M1 前记录该值为 `False`。

**要求的改动：** 计划 Task 1 Step 1 明确写出**删除动作本身**（不只是"复跑基线"）：

```powershell
Remove-Item -Recurse -Force springboot\target
Test-Path springboot\target          # 必须输出 False，并记录到实施记录
```

**验收：** 实施记录中含 `False` 的真实输出；首次基线构建从 `mvn clean` 开始。

---

### G7｜`AiAgentRunDetail` 现有 14 个组件，计划示例写 7 个参数

**严重度：** 中　**位置：** 计划 **Task 12 Step 1**（`detailKeepsOldConstructorAndExposesNewGraphFields`）

**问题：** 计划示例为：

```java
AiAgentRunDetail old = new AiAgentRunDetail(1L, "STUDENT_DRIVING", "SUCCEEDED", null, null, null, null);
```

但当前 record 有 **14 个组件**（`id, agentType, title, status, degraded, request, result, toolTrace, summary, errorType, errorMessage, startedAt, completedAt, durationMs`）。该"旧构造器"示例**不存在**，红阶段就不成立。

**要求的改动：** 把示例改为**按当前真实签名**构造（或直接引用 `AiAgentRunServiceTest` 中既有的构造点），再断言新增字段 `graphId()/delivery()/orchestration()/trajectory()` 为 null 空态。同时明确"委托构造器"要覆盖的是**当前 14 参签名**，而不是示例里的 7 参。

**验收：** 该测试在改动前能编译并失败在"访问器不存在"，改动后通过；`AiAgentRunServiceTest` 原地通过。

---

### G8｜`TransparentNode` 是 `NodeAction`，必须用 `node_async(...)` 包装

**严重度：** 低　**位置：** 计划 **Task 4 Step 5**；设计 **§6.1 拓扑图**、**§4.1 组件职责**

**问题：** `com.alibaba.cloud.ai.graph.agent.flow.node.TransparentNode implements NodeAction`（返回 `Map.of()`），不是 `AsyncNodeAction`。计划代码 `graph.addNode("transparent", node_async(new TransparentNode()))` 是**正确**的（`AsyncNodeAction.node_async(NodeAction)` 行 45），但设计文档只写"TransparentNode 节点"，容易被实施者写成直接 `addNode(id, node)` 而编译失败（`addNode(String, Node)` 也不匹配）。

**要求的改动：** 设计 §6.1/§4.1 补一句"`TransparentNode` 为框架 `NodeAction`，须经 `AsyncNodeAction.node_async(...)` 包装后注册"；计划 Task 4 Step 5 保留现写法并加注释。

**验收：** `placeholder_graph.compile()` 成功；`AgentGraphTopologyTest` 断言透明节点不产生模型调用。

---

### G9｜`starter-dashscope` 本地无 sources jar，与"全部 API 从 sources 核对"冲突

**严重度：** 低　**位置：** 设计 **§16.3 末句**；计划 **§3 框架 API 证据清单**

**问题：** 实测 `.m2` 中：
- `spring-ai-alibaba-graph-core` / `spring-ai-alibaba-agent-framework`：**RC2 sources jar 齐备**（本轮已逐条核对，见 §0.1）；
- `spring-ai-alibaba-starter-dashscope`：只有 `-1.1.0.0-RC2.jar` + `.pom` + **`-sources.jar.lastUpdated`**（下载未完成标记）→ 无 sources；
- `spring-ai-alibaba-autoconfigure-dashscope`：**有** sources jar（`AutoConfiguration.imports` 即从此读出）。

设计 §16.3 要求"所有 `com.alibaba.cloud.ai.*` 调用在实施前必须从本地 sources jar 核对类、方法、参数和返回值"。对 `DashScopeChatModel` 的用法（`DashScopeChatOptions` 构造、模型名设置、usage 读取）这条**当前无法执行**。

**要求的改动：** 计划 §3 补一行例外与替代手段：

> `spring-ai-alibaba-starter-dashscope` 本地无 sources jar（仅 `.lastUpdated` 标记）。该模块的 API 核对改用以下手段之一并在实施记录中留证：① `javap -p -classpath <jar>` 输出类与方法签名；② 以最小 compilation test 验证 `DashScopeChatOptions`/`DashScopeChatModel` 的调用点；③ 从 `spring-ai-alibaba-autoconfigure-dashscope` 的 sources 读取装配条件（`DashScopeChatProperties` 前缀与条件）。**禁止靠猜测调用未核对的签名。**

**验收：** 实施记录含 `javap` 输出或最小 compilation test 的真实结果。

---

### G10｜阶段归属漂移：Task 8 与 M1 骨架交叉引用

**严重度：** 低　**位置：** 计划 **Task 4 Step 1**（"实施前从本地 sources jar 复核并记录"→ 指向 Task 8 的产物）、**Task 8**（在 M3 标题下但内容属 M1 记账骨架）；设计 §16.3 M1 行

**问题：** M1 行要求"唯一模型入口 + 轨迹骨架"，但计划把 `TracedChatModel` 的完整 usage/deadline 记账放在 M3 的 Task 8，Task 4 Step 5 又写"Task 8 再补齐"；同时 Task 4 Step 1 要求"实施前核签"的签名清单里混入了 Task 8 才用到的 API。执行者在 M1 会反复跨任务读文档。

**要求的改动：** 把 Task 8 拆为两半，并在标题中标注阶段：
- **M1 部分**：`TracedChatModel` 唯一入口 + `seq/graphId/agent/model/hash/字符数/耗时/脱敏摘要` 骨架 + `AgentTrajectoryEvent` 基础字段；
- **M3 部分**：provider usage、`usageSource`、deadline 收缩、token 预算。

并把 Task 4 Step 1 的核签清单范围收窄为"M1 实际用到的签名"。

**验收：** M1 门槛执行时不需要引用 M2/M3 任务；Task 8 的 `git add` 文件列表与所属阶段一致。

---

## 三、豁免项（本轮明确记录，避免下一轮重复提出）

| 项 | 原建议 | 用户裁定 | 结论 |
| --- | --- | --- | --- |
| `application.yml` 内联真实 DashScope key（行 30/92/94） | 占位化默认值 + key 轮换 + 提交前密钥扫描 | **豁免**：本项目只在本地运行，不涉及对外发布/托管 | 不修。计划 Task 20 Step 6 的 `rg 'sk-[A-Za-z0-9]'` / `rg 'DASHSCOPE_API_KEY=.+'` 两项**保留为"仅报告不阻塞"**，命中真实 key 不作为失败条件；`.env.example` 仍按原计划保留占位值 |

> 补充说明（不作为要求）：`application.yml` 已在 Git 索引中且含真实 key，若将来该仓库推送到任何远程，需要重新评估此项。当前按"仅本地运行"处理。

---

## 四、补充项 → 验收映射

| 编号 | 证明它被落实的证据 |
| --- | --- |
| G1 | 新增测试基座类真实启动一次；`ChatModelAvailabilityTest`、`RoleCardConfigTest` 可复现红→绿两态 |
| G2 | 图链路解析唯一断言绿；`RagFeatureConfigurationTest`、`OpenAiChatServiceSpringConstructionTest`、`RagExternalClientLazyTest` 绿；启动日志无歧义 |
| G3 | 新增 4 条工具授权断言（管理员同角色跨 analysisType 成功、教练 KNOWLEDGE_SEARCH 成功、跨图拒绝且调用次数 0、换 analysisType 结果不变） |
| G4 | `AgentGraphExecutionServiceTest` 编译通过并与运行记录真实字段一致；`AiAgentRunServiceTest`、`AiAgentRunControllerTest` 原地通过 |
| G5 | 19 张卡解析后 `outputKey` 全非空、`finalAuthor=true` 恰 4 个；camelCase 反例必须报错 |
| G6 | 实施记录含 `Test-Path springboot/target` → `False` 的真实输出 |
| G7 | Task 12 红阶段能编译并失败在新增访问器；`AiAgentRunServiceTest` 原地通过 |
| G8 | `placeholder_graph.compile()` 成功；透明节点零模型调用断言 |
| G9 | 实施记录含 `javap` 输出或最小 compilation test 结果 |
| G10 | M1 门槛执行不引用 M2/M3 任务；Task 8 文件列表与阶段一致 |

---

## 五、仍然正确的部分（**保留原样，不要重写**）

本轮复核确认无误，实施时请勿改动：

- **§0.1 全部框架 API 行号与签名**：`StateGraph` 162/243/334/359/418/461、`KeyStrategyFactoryBuilder` 48/198、`Builder` 116~257、`TransparentNode`、`node_async`、`KeyStrategy.APPEND/REPLACE`；
- **§6.2 的 `known_outputs` 必须为 String**：已由 `AgentLlmNode.renderTemplatedUserMessage()`（sources 行 382–417，跳过 `messages` 与所有 `List`）实证；
- **§10.1.1~10.1.6 verifier 规格**（第二轮 V1~V6）与 `RoleAgentNarrativeVerifier` 现有实现一致（`isSafe` 第三参数为 `deterministicSummary`，180 码点截断在 `bound(...)` 行 475–481）；
- **§13.1 降级权限约束**、**§12.2 降级合同**、前三轮 N1 的 8 处措辞统一；
- **§5.3 的 19 张卡 + 工具名映射**：与提示词原文与 `RoleAgentToolRegistry` 行 20–25 完全一致；
- **§8.3 的构造器兼容机制**：现有构造器数量（4/3）与设计描述一致；
- **§17.1 的基线思路**（第三轮 N2 结论）；**§16.3 的 M4/M5 依赖关系**；**§16.4 subagent 规则**；**§18 文档交付五节**；
- **前端目标路径与既有测试文件名**：全部有效（见 §0.2）。

---

## 六、落地顺序与提交

**顺序**

1. **G1 → G2**（决定 M1 能否真验收；两处都要改计划 Task 2，建议连续处理）；
2. **G3 → G4**（工具授权与运行记录口径；G3 需同时改设计与计划）；
3. **G5 → G6 → G7**（会让命令直接失败的三项）；
4. **G8 ~ G10**（口径与归属整理）；
5. 更新设计文档"状态"行与计划 §1 File Map（新增测试基座类）。

**建议提交信息**

```
docs(design): add round-4 supplement for test harness, model assembly and tool authorization

- G1 明确"启动测试"基座（ApplicationContextRunner/@SpringJUnitConfig），禁用 @SpringBootTest
- G2 唯一 ChatModel 口径改为"图链路解析唯一"，按 F1 用 @Primary/@ConditionalOnMissingBean 收敛
- G3 钉死图链路工具授权四道校验，analysisType 不参与；补 KNOWLEDGE_SEARCH 与管理员跨分析类型用例
- G4 修正 STUDY_PLAN 断言口径（运行记录无 analysisType 列）
- G5~G7 对齐 YAML 键名、清理 springboot/target、修正 AiAgentRunDetail 构造示例
- G8~G10 标注 TransparentNode 包装、sources jar 例外与 Task 8 阶段拆分
- 豁免：application.yml 本地 key 不占位化（仅本地运行）
```

**说明**：本文只提出补充，未修改 `2026-09-16-agent-supervisor-graph-design.md` 与 `2026-09-16-agent-supervisor-graph.md`，也未改动任何代码。与前三轮一致，可直接按【落点】列逐条并入。

---

## 七、落实记录（2026-09-16 复核）

G1~G10 已全部并入设计文档与实施计划；并入后复核发现 6 处新问题（R1~R6），其中 R1~R4 已随后修正。

### 7.1 G 项落实位置

| 编号 | 设计文档 | 实施计划 |
| --- | --- | --- |
| G1 测试基座 | §16.1 行 900–902（"启动测试"定义 + 禁 `@SpringBootTest`）；§16.3 M1 行 950 | Task 2 Step 0 行 208–210；`GraphTestContext` File Map 行 55、提交清单行 281 |
| G2 唯一模型口径 | §7.1 行 387「收敛口径」；§16.1 行 907；§16.2 行 935 | Task 2 行 231–238（`graphRuntimeResolvesExactlyOneGraphModelCandidate`） |
| G3 工具授权 | §4.1 行 129；**§6.4 行 348**；§8.2 行 470 | Task 6 行 582–583、603–612、637、655 |
| G4 `analysisType` | §8.4 行 546 | Task 11 行 926；Task 16 行 1221 |
| G5 YAML 键名 | 行 154；§5.1 示例；§5.2 行 216 | Task 3 行 291–295、302–304、330 |
| G6 `target` | §17.1 行 981 | Task 1 Step 1 行 111–120 |
| G7 14 参构造 | §8.3 行 522 | Task 12 行 967–970、993 |
| G8 `TransparentNode` | §6.1 行 303 | Task 4 行 394、467 |
| G9 sources 例外 | §16.3 行 956 | §3 行 1523；Task 4 Step 1 行 419–429 |
| G10 阶段拆分 | §16.3 M1 行 950 | Task 4 Step 1 行 405；Task 8 行 742、783 |
| 豁免（本地 key） | — | Task 20 Step 6 行 1482（仅报告，不阻塞） |

### 7.2 R 项修正

| 编号 | 问题 | 修正 |
| --- | --- | --- |
| **R1** | `docs/superpowers/evidence/` 不存在，`Tee-Object` 不建父目录 → M1 API 核签命令首跑失败 | 计划 Task 4 Step 1 行 421–429 加 `New-Item -ItemType Directory -Force docs/superpowers/evidence`、`Test-Path` 前置检查与 `javap` 可用性说明；设计 §16.3 行 956 补"核签输出统一落 `docs/superpowers/evidence/`（需先创建）" |
| **R2** | 设计 §5.1 示例 `study_plan_author` 的 `system_prompt`/`output_key` 缩进错误，是无效 YAML | 修正为与同级键对齐（设计行 184–190），示例可直接解析 |
| **R3** | `GraphTestContext` 切片排除自动配置，§16.1/§16.3 的"无 bean 歧义"门槛实际无人执行 | 设计 §16.1 行 902 明确该局限；§16.3 M1 行 950 改为指向一次性全上下文核验；计划 Task 1 **新增 Step 6**（行 173–188）：临时 `@SpringBootTest` + `@EnabledIfSystemProperty`，断言上下文可启动、`ChatModel` 不歧义、原生与图链路 bean 并存、图链路解析为 `TracedChatModel`，留证后删除该测试类 |
| **R4** | `executeForGraph(..., String analysisType)` 与 `RoleAgentToolContext` 只接受 `RoleAgentAnalysisType` 冲突，且 `STUDY_PLAN` 不在该枚举中 | 计划 Task 6 行 603–612 改为 `executeForGraph(String, AgentScope, Set<String>)`（不含 `analysisType`），并补 R4 说明：图链路上下文由 `scope + cardWhitelist` 构造，`analysisType` 只留给旧 `RoleAgentExecutor` 链路；行 655 同步调整覆盖说明 |
| **R5** | `@Qualifier` 用在 `@Bean` 方法上是 no-op；测试片段残留裸 `context` | Task 2 Step 4 行 267 去掉 `@Qualifier`；Step 1 行 230–238 断言改为 `graphTestContext.run(ctx -> ...)`；Step 0 行 208–210 固定基座对外 API 为 `run`/`runWithYaml`/`graphModelForGraphRuntime`/`graphModelBeanName` |
| **R6** | 设计 §16.1 两条同名 `RoleCardConfigTest`；计划 File Map 未列 `GraphToolAuthorizationTest` | 未修（不阻塞，留给下一轮或实施时顺手处理） |

### 7.3 第二轮复核：R7~R10

R1~R4 落地后复核，又发现 4 项（R7~R9 已修，R10 仅记录风险）。

| 编号 | 问题 | 修正 |
| --- | --- | --- |
| **R7** | 三条"回归测试"（`RagFeatureConfigurationTest`、`RagExternalClientLazyTest` 为纯单元测试；`OpenAiChatServiceSpringConstructionTest` 用裸 `AnnotationConfigApplicationContext` 手工注册 bean）**都不加载自动配置**，却被列为"验证 starter 不产生 bean 歧义"的证据 → 该门槛实际只有一条腿 | 设计 §16.3 M1 行改为"三者只证明既有链路未被破坏，唯一证据是 Task 1 Step 6"；计划 Task 1 Step 5 Expected 补三者真实定位说明 |
| **R8** | Step 6 的 `@SpringBootTest` 缺父上下文、缺外部客户端替换手段 → 命令大概率跑不起来 | 计划 Task 1 Step 6 补：父上下文 `@SpringBootTest(classes = com.jiakao.ydt.YdtApplication.class)`（说明其带 `@MapperScan`/`@EnableCaching`）、用 `@MockBean` 替换 `DataSource`/`MilvusServiceClient`/Redis 客户端、`spring.autoconfigure.exclude` 兜底、允许的最小替代组合，以及**结构化降级出口**（须写明未自动验证的具体原因与风险） |
| **R9** | `max-prompt-tokens` 与 `message-window` 在 §7.2 与 Task 2 Step 3 声明，但**全文无实现落点、无测试**，属死配置 | 设计 §6.2 新增「上下文预算的实现落点」段（谁裁剪、谁拼接、丢最旧不丢 output key）；§16.1 新增 `ContextWindowBudgetTest`；计划 Task 7 新增 **Step 3b** 与测试、更新 Step 5/Step 6 命令与 git add、验收矩阵 I3 行补该测试 |
| **R10** | `vue/node_modules` 是**已追踪文件**（14147 个，`.gitignore` 无效），工作区有约 1.1 万项差异，会淹没 diff | 计划 Task 20 Step 6 审计命令加 `git diff --cached --name-only \| Select-String 'node_modules'`（期望无输出），并把 `git diff --stat` 改为限定路径 `-- docs springboot database` |

### 7.4 结论

设计文档与实施计划在 R1~R9 修正后**可以进入 M1**。R10 是执行纪律问题（已写成审计步骤）。

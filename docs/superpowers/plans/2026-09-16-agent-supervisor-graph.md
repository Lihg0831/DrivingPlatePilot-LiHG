# Supervisor + N 专家图编排实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在保持学生与角色 Agent 现有同步接口和响应字段兼容的前提下，用 Spring AI Alibaba Graph 的统一运行时承载四张 YAML 配置图，并交付可降级、可追踪、可异步恢复且安全渲染的完整链路。

**Architecture:** `AgentGraphRegistry` 在启动期读取并校验 `agent-graphs.yml`，用同一套 `StateGraph` 构建器生成学生、教练、驾校和管理员图；所有路由、专家 ReAct、final author 与兼容格式化调用统一经过唯一的 `TracedChatModel(qwen-plus)`。同步与异步入口共用 `AgentGraphExecutionService`，服务端掌握身份 Scope、工具白名单、事实字段、护栏、结果投影与轨迹持久化，旧 Planner/Executor/Replanner 不再进入生产或降级编排路径。

**Tech Stack:** Java 17、Spring Boot 3.2.5、Spring AI 1.1.0、Spring AI Alibaba Graph/Agent Framework/DashScope 1.1.0.0-RC2、MyBatis-Plus、MySQL、JUnit 5/Mockito、Vue 3、Vite 5、Vitest、Element Plus。

---

## 0. 执行约束与基线

- 只在隔离工作树 `C:\Users\ASUS\.config\superpowers\worktrees\DrivingTest\agent-supervisor-graph`、分支 `codex/agent-supervisor-graph` 实施；不得重置、清理或写入原工作区 `C:\Users\ASUS\IdeaProjects\DrivingTest`。
- 当前 `vue/node_modules/**` 有大量工作树差异，它们不是源代码，不得暂存。每次提交只 `git add` 任务明确列出的文件，禁止 `git add -A`。
- 每个任务遵循红—绿—重构：先添加失败测试并记录目标失败，再写最小实现，再跑定向测试与阶段回归。
- M1 开始前删除的仅是隔离工作树内 `springboot/target` 构建产物；原工作区和任何源码不得删除。M4 全部通过后才能进入 M5。
- 默认测试必须使用 stub `ChatModel`，不能访问 DashScope。真实模型只由最后的显式验收命令启用。
- 每个阶段结束时保存三类证据：真实命令输出、脱敏轨迹片段、`git diff --stat`；实施者的成功声明必须由不同上下文的验证者复核，主上下文仍需复跑命令。

### 基线命令

```powershell
Set-Location C:\Users\ASUS\.config\superpowers\worktrees\DrivingTest\agent-supervisor-graph
Test-Path springboot/target
Set-Location springboot
mvn clean
mvn -DskipTests compile
mvn -DskipTests package
mvn -o dependency:tree "-Dincludes=io.modelcontextprotocol.sdk:*"
mvn test
Set-Location ..\vue
npm run test
```

预期：删除动作后的 `Test-Path springboot/target` 为 `False`；`mvn clean` 后 compile/package 成功；离线依赖树不包含 `io.modelcontextprotocol.sdk:mcp`、`mcp-json`、`mcp-json-jackson2`；后端基线为 631 通过、0 失败、2 个外部集成测试跳过；前端基线为 49 个文件、500 个测试通过。任何找不到符号或依赖缺失必须先修复完整快照/依赖闭包，不能用空类、测试 stub 或禁用自动配置掩盖。

## 1. File Map

### 配置、模型与图构建

- Modify: `springboot/pom.xml` — 增加 DashScope starter，保持 MCP 排除与 BOM 管理。
- Modify: `springboot/src/main/java/com/jiakao/ydt/config/AiAgentProperties.java` — 增加 `graph`、trajectory、executor 与 deadline 配置，保持旧开关默认值。
- Modify: `springboot/src/main/resources/application.yml` — 图运行默认值；普通聊天配置保持不变。
- Create: `springboot/src/main/resources/agent-graphs.yml` — 四张生产图、19 张角色卡、拓扑目标与逐图护栏。
- Create: `springboot/src/test/resources/agent-graphs-test.yml` — 仅测试 profile 注册 `placeholder_graph`。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/config/AgentGraphDefinition.java` — YAML 强类型合同。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/config/AgentGraphConfigurationLoader.java` — classpath YAML 加载。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/config/AgentGraphConfigurationValidator.java` — 启动期 fail-fast 校验。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/config/AgentGraphModelConfiguration.java` — 唯一图链路 `ChatModel` 装配。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/state/AgentGraphStateKeys.java` — 状态键常量。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/state/AgentGraphStateFactory.java` — Append/Replace 策略和初始状态。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentGraphRegistry.java` — 四图注册、查询和生产图集合。
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/graph/GraphTestContext.java` — ApplicationContextRunner 或显式 SpringJUnitConfig 的图链路最小离线测试基座。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentGraphBuilder.java` — `StateGraph` 动态拓扑。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/GraphExpertFactory.java` — 从角色卡构建 `ReactAgent` 子图。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/TracedSupervisorEdgeAction.java` — LLM 路由、闭集校验与两次重试。

### 统一执行、治理与兼容

- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/model/AgentGraphRequest.java` — 服务端规范化请求，不接受客户端身份/工具。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/model/AgentGraphResult.java` — delivery、事实、兼容投影、状态与轨迹。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/model/AgentOrchestration.java` — 图 ID、轮次、调用/token、final author 与护栏摘要。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/model/AgentGraphRunContext.java` — runId、Scope、deadline、预算计数器。
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/graph/model/AgentTrajectoryEvent.java` — 在 M1 骨架上补齐 route/model/tool/guardrail/finalize 完整事件合同。
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/TracedChatModel.java` — 在 M1 唯一入口上补齐 usage、deadline、脱敏与预算。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentGraphGuardrail.java` — 三条预算护栏与明确降级。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentGraphExecutionService.java` — 同步/异步共用执行、finalize 和运行历史协调。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentCompatibilityFormatter.java` — 一次 qwen-plus 叙事字段格式化。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentGraphResultAssembler.java` — 事实字段、delivery 清洗、旧 DTO 投影。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/tool/GraphToolCallbackFactory.java` — 现有工具到框架 `ToolCallback` 的白名单适配。
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/scope/StudentAgentScopeResolver.java` — 将 M1 当前学生本人 Scope 接入工具上下文。
- Modify: `DrivingAgentToolRegistry.java`, `RoleAgentToolRegistry.java`, `AgentScopeResolver.java` — 暴露受控查询/描述接口，不放宽范围。
- Modify: `RoleAgentNarrativeVerifier.java` — 完整 delivery 的抽取式布尔门禁。
- Modify: `RoleAgentNarrativeService.java`, `RoleAgentNarrativeTemplates.java`, `RoleAgentResultAssembler.java` — 兼容格式化与明确降级出口。
- Modify: `RoleAgentRuntime.java`, `DrivingAdviceAgentService.java` — 旧入口改接统一图执行服务。
- Modify: 六个旧 Planner/Executor/Replanner 类 — `@Deprecated(forRemoval = true)` 和非编排用途说明。

### 历史、轨迹、异步和 API

- Create: `database/migrations/V20260916__agent_graph_trajectory.sql` 与 `R20260916__agent_graph_trajectory.sql` — `trajectory_json`、`graph_id` 索引/回滚。
- Modify: `BizAiAgentRun.java`, `AiAgentRunDetail.java`, `AiAgentRunService.java`, `AiHistoryJsonCodec.java` — 新字段、旧构造兼容、详情和恢复。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/trajectory/TrajectoryRecorder.java` — recorder 接口。
- Create: `DatabaseTrajectoryRecorder.java`, `JsonlTrajectoryWriter.java`, `TrajectoryReplayService.java`, `TrajectoryBatchExportService.java`, `TrajectoryBatchRunner.java` — DB/文件、人读日志、独立 `trajectory-batch` profile 和批量数据导出。
- Create: `TrajectoryStructuredLogger.java` — 每轮模型/工具的结构化日志边界。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/async/AgentGraphAsyncExecutor.java` — 4+8 准入与提交。
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/model/AgentAsyncSubmission.java` — `runId + status + graphId`。
- Modify: `DrivingAgentController.java`, `RoleAgentController.java`, `AiAgentRunController.java` — 两个异步入口和扩展详情。

### 前端与文档

- Modify: `vue/src/api/ai.js` — 同步/异步提交、详情与最近运行 API。
- Create: `vue/src/features/agent/useAgentRunSession.js` — 页面单活动任务、1 秒轮询和恢复。
- Create: `vue/src/features/agent/safeMarkdown.js` — 严格 Markdown 子集解析与 URL 协议过滤。
- Create: `vue/src/components/ai/AgentDelivery.vue` — 安全 delivery 展示。
- Create: `vue/src/components/ai/AgentTrajectoryTimeline.vue` — 默认折叠轨迹。
- Modify: `DrivingAgentPanel.vue`, `RoleAgentWorkspace.vue`, `RoleAgentResult.vue`, `AgentRunHistory.vue` — 异步入口、恢复、结果和时间线。
- Create: `docs/agent-supervisor-graph-readme.md` — 设计要求的五节运维/扩展说明。

每个新增生产类对应同包测试；下列任务列出精确测试文件和断言。

## M1：依赖、唯一模型、配置模型与占位图

### Task 1: 固化干净基线和依赖闭包

**Files:**
- Modify: `springboot/pom.xml`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/graph/GraphDependencyContractTest.java`

- [ ] **Step 1: 清除隔离工作树构建产物并复跑基线**

运行：

```powershell
Remove-Item -Recurse -Force springboot\target
Test-Path springboot\target
```

必须输出 `False` 并保存到实施记录；随后运行“0. 执行约束与基线”其余命令。首次基线构建必须从 `mvn clean` 开始，不修改测试来迁就失败。

- [ ] **Step 2: 写依赖合同失败测试**

```java
@Test
void pomUsesDashScopeStarterAndKeepsForbiddenMcpArtifactsExcluded() throws Exception {
    String pom = Files.readString(Path.of("pom.xml"));
    assertThat(pom).contains("spring-ai-alibaba-starter-dashscope");
    assertThat(pom).contains("<artifactId>mcp</artifactId>");
    assertThat(pom).contains("<artifactId>mcp-json</artifactId>");
    assertThat(pom).contains("<artifactId>mcp-json-jackson2</artifactId>");
}
```

- [ ] **Step 3: 证明测试因 starter 尚未声明而失败**

Run: `mvn -q -Dtest=GraphDependencyContractTest test`

Expected: FAIL，断言缺少 `spring-ai-alibaba-starter-dashscope`。

- [ ] **Step 4: 用 BOM 管理版本并保留排除项**

在 `springboot/pom.xml` 增加：

```xml
<dependency>
    <groupId>com.alibaba.cloud.ai</groupId>
    <artifactId>spring-ai-alibaba-starter-dashscope</artifactId>
    <exclusions>
        <exclusion><groupId>io.modelcontextprotocol.sdk</groupId><artifactId>mcp</artifactId></exclusion>
        <exclusion><groupId>io.modelcontextprotocol.sdk</groupId><artifactId>mcp-json</artifactId></exclusion>
        <exclusion><groupId>io.modelcontextprotocol.sdk</groupId><artifactId>mcp-json-jackson2</artifactId></exclusion>
    </exclusions>
</dependency>
```

不写显式版本；由现有 `spring-ai-alibaba-bom` 管理 RC2。

同时检查当前 `spring-ai-alibaba-dashscope` 直依赖的离线树：若 starter 已传递同一 runtime，则删除直依赖，保留 `spring-ai-alibaba-agent-framework` 和现有 exclusions；最终只能有一个 DashScope 自动配置链路，不能因为新增 starter 产生多个可注入 `ChatModel`。

- [ ] **Step 5: 离线验证依赖与现有自动配置**

Run:

```powershell
mvn -o -q -DskipTests compile
mvn -o dependency:tree "-Dincludes=io.modelcontextprotocol.sdk:*"
mvn -q "-Dtest=GraphDependencyContractTest,RagFeatureConfigurationTest,OpenAiChatServiceSpringConstructionTest,RagExternalClientLazyTest" test
```

Expected: compile 和四组测试 PASS；依赖树不出现三个被禁 MCP artifact。

注意这三个既有测试的**真实定位**（已核实）：`RagFeatureConfigurationTest` 与 `RagExternalClientLazyTest` 是纯单元测试（`new AiRagProperties()` / `new DashScopeEmbeddingClient(...)`），`OpenAiChatServiceSpringConstructionTest` 用裸 `AnnotationConfigApplicationContext` + `registerBean` 手工注册 4 个 bean。**三者都不加载 Spring Boot 自动配置**，因此它们只能证明"既有链路未被新增 starter 破坏"，**不能**证明容器内无 bean 歧义——后者只能由 Step 6 证明。

- [ ] **Step 6: 一次性全上下文核验自动配置无 bean 歧义**

Task 2 建立的 `GraphTestContext` 切片**有意排除 starter 自动配置**，因此它证明不了“新增 starter 后应用上下文仍能起来、`ChatModel` 解析不歧义”。既有三个测试同样证明不了（见 Step 5 说明）。这一步是该项的**唯一证据**：

1. 临时新增 `springboot/src/test/java/com/jiakao/ydt/agent/graph/FullContextWiringCheck.java`：
   - **父上下文必须写全**：`@SpringBootTest(classes = com.jiakao.ydt.YdtApplication.class)`。注意 `YdtApplication` 带 `@MapperScan("com.jiakao.ydt.mapper")`、`@EnableCaching`、`@EnableMethodSecurity`，上下文较真；
   - **外部依赖用 `@MockBean` 替换，不要只靠 exclude**：`@MockBean` 覆盖 `DataSource`（或 MyBatis 相关依赖）、`MilvusServiceClient`、Redis 相关客户端；同时显式排除 `DataSourceAutoConfiguration`、MyBatis-Plus/`MybatisPlusAutoConfiguration`、Redis 自动配置、Milvus 相关配置。本仓库无 `@SpringBootTest` 先例，若 `@MapperScan` 导致启动失败，允许改用 `@MockBean` + 测试内联 `@SpringBootConfiguration`/`@EnableAutoConfiguration` 的最小组合，但必须在实施记录中写明采用了哪一种；
   - 兜底属性：`spring.datasource.url=jdbc:h2:mem:graphcheck`（或直接给 `spring.autoconfigure.exclude` 全量清单）、`milvus.host=`、`spring.data.redis.host=` 等，避免占位符解析失败；
   - 条件开关用 `@EnabledIfSystemProperty(named = "dsh.fullcontext.check", matches = "true")`，默认不随 `mvn test` 运行；
2. 断言：① 上下文启动成功；② `context.getBean(ChatModel.class)` 不抛 `NoUniqueBeanDefinitionException`；③ `getBeansOfType(ChatModel.class)` 中同时存在自动配置的原生 `DashScopeChatModel` 与图链路 `agentGraphChatModel`；④ 图链路解析结果 `isInstanceOf(TracedChatModel.class)`；⑤ 未出现 chat/embedding/tool 相关的 `NoUniqueBeanDefinitionException` 或 `NoSuchBeanDefinitionException`；
3. 真跑一次并保存输出，然后**删除该临时测试类**（不进入后续提交）：

```powershell
mvn -q "-Dtest=FullContextWiringCheck" "-Ddsh.fullcontext.check=true" test | Tee-Object docs/superpowers/evidence/2026-09-16-agent-supervisor-graph-fullcontext.txt
Test-Path docs/superpowers/evidence/2026-09-16-agent-supervisor-graph-fullcontext.txt
Remove-Item springboot/src/test/java/com/jiakao/ydt/agent/graph/FullContextWiringCheck.java
mvn -q test
```

Expected: ①~⑤ 全部成立并留证；删除后全量测试仍 PASS。若在此处发现歧义，按第二轮 F1 的结论用 `@Primary` 或 `@ConditionalOnMissingBean` 收敛，**不得通过关闭自动配置规避**。

**降级出口（仅在外部依赖确实无法启动上下文时使用）**：允许把本步降级为人工核验，但必须在实施记录中写明"未自动验证"、**具体原因**（哪个依赖/哪条自动配置导致启动失败）、已尝试的替代手段，以及**该风险未验证**的结论。**不得记为通过**，也不得用"测试全绿"掩盖。

- [ ] **Step 7: 提交依赖地基**

```powershell
git add springboot/pom.xml springboot/src/test/java/com/jiakao/ydt/agent/graph/GraphDependencyContractTest.java
git diff --cached --check
git commit -m "build(agent): add graph dashscope runtime dependency"
```

### Task 2: 建立图配置与唯一 qwen-plus 模型入口

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/config/AiAgentProperties.java`
- Modify: `springboot/src/main/resources/application.yml`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/config/AgentGraphModelConfiguration.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/graph/ChatModelAvailabilityTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/config/AiAgentPropertiesTest.java`

- [ ] **Step 0: 建立离线图测试基座**

创建 `GraphTestContext`，只装配 `AgentGraphModelConfiguration`、图配置 loader/registry、validator 和测试 profile 的 stub `ChatModel`；使用 `ApplicationContextRunner` 或显式 `@SpringJUnitConfig` + `@Import`，不使用 `@SpringBootTest`，避免拉起 MySQL、Redis、Milvus 自动配置。基座对外 API 固定为 `run(Consumer<ApplicationContext>)`、`runWithYaml(Resource, Consumer<ApplicationContext>)`、`graphModelForGraphRuntime(ApplicationContext)` 和 `graphModelBeanName(ApplicationContext)`，并在一次成功启动时记录 `graph-test-context started`。

注意：该切片排除自动配置，**不覆盖**"新增 starter 后容器无 chat/embedding/tool bean 歧义"，后者由 Task 1 Step 6 的一次性全上下文核验负责。

- [ ] **Step 1: 写默认值和唯一候选失败测试**

```java
@Test
void graphDefaultsMatchTheApprovedBudgets() {
    AiAgentProperties.Graph graph = new AiAgentProperties().getGraph();
    assertThat(graph.getSyncMaxExecutionMillis()).isEqualTo(40_000L);
    assertThat(graph.getAsyncMaxExecutionMillis()).isEqualTo(120_000L);
    assertThat(graph.getMaxRounds()).isEqualTo(10);
    assertThat(graph.getMaxLlmCalls()).isEqualTo(24);
    assertThat(graph.getMaxTotalTokens()).isEqualTo(60_000L);
    assertThat(graph.getExecutor().getWorkers()).isEqualTo(4);
    assertThat(graph.getExecutor().getQueueCapacity()).isEqualTo(8);
    assertThat(graph.getTrajectory().isDatabaseEnabled()).isTrue();
    assertThat(graph.getTrajectory().isJsonlEnabled()).isFalse();
}

@Test
void graphRuntimeResolvesExactlyOneGraphModelCandidate() {
    graphTestContext.run(ctx -> {
        ChatModel resolved = graphTestContext.graphModelForGraphRuntime(ctx);
        assertThat(resolved).isInstanceOf(TracedChatModel.class);
        assertThat(graphTestContext.graphModelBeanName(ctx)).isEqualTo("agentGraphChatModel");
        assertThat(ctx.getBean("agentGraphModelName", String.class)).isEqualTo("qwen-plus");
    });
}
```

- [ ] **Step 2: 运行测试确认缺少图配置**

Run: `mvn -q "-Dtest=AiAgentPropertiesTest,ChatModelAvailabilityTest" test`

Expected: FAIL，`GraphTestContext`、`getGraph()` 或图链路模型解析点不存在。

- [ ] **Step 3: 增加精确属性结构和默认值**

在 `AiAgentProperties` 增加 `Graph graph = new Graph()`，其中嵌套对象字段固定为：

```java
private long syncMaxExecutionMillis = 40_000L;
private long asyncMaxExecutionMillis = 120_000L;
private int maxRounds = 10;
private int maxLlmCalls = 24;
private long maxTotalTokens = 60_000L;
private int maxPromptTokens = 8_000;
private int messageWindow = 8;
private Trajectory trajectory = new Trajectory(true, false, "logs/agent-trajectory.jsonl");
private Executor executor = new Executor(4, 8);
```

保留 `enabled=false`、`roleAgents` 四个现有开关及其默认值；不要把学生窗口默认值从现有 90 天改成 30 天。

- [ ] **Step 4: 装配带限定符的唯一图模型**

`AgentGraphModelConfiguration` 暴露 `@Bean("agentGraphChatModel") @Primary ChatModel`（`@Qualifier` 用在 `@Bean` 方法上不参与 bean name 定义，不要写），以自动配置的 `DashScopeChatModel` 为 delegate、模型选项固定 `qwen-plus`，并包装为图链路唯一解析结果的 `TracedChatModel`。自动配置产生的原生模型保留，不通过关闭自动配置规避；测试只断言图链路注入点解析到包装模型。普通 `OpenAiChatService` 仍注入自己的客户端，不改 `/api/ai/chat`。

测试 profile 使用 `@TestConfiguration` 提供同名 stub，从而默认测试完全离线；生产缺少 DashScope API key 时按现有模型配置策略 fail-fast，不添加第二候选。

- [ ] **Step 5: 验证默认属性、bean 唯一性和普通聊天回归**

Run:

```powershell
mvn -q "-Dtest=AiAgentPropertiesTest,ChatModelAvailabilityTest,OpenAiChatServiceSpringConstructionTest" test
```

Expected: PASS；测试日志不出现 DashScope HTTP 请求。

- [ ] **Step 6: 提交模型配置**

```powershell
git add springboot/src/main/java/com/jiakao/ydt/config/AiAgentProperties.java springboot/src/main/java/com/jiakao/ydt/agent/graph/config/AgentGraphModelConfiguration.java springboot/src/main/resources/application.yml springboot/src/test/java/com/jiakao/ydt/agent/graph/GraphTestContext.java springboot/src/test/java/com/jiakao/ydt/agent/graph/ChatModelAvailabilityTest.java springboot/src/test/java/com/jiakao/ydt/config/AiAgentPropertiesTest.java
git diff --cached --check
git commit -m "feat(agent): configure the single graph chat model"
```

### Task 3: 加载并 fail-fast 校验 YAML 图注册表

**Files:**
- Create: `springboot/src/main/resources/agent-graphs.yml`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/config/AgentGraphDefinition.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/config/AgentGraphConfigurationLoader.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/config/AgentGraphConfigurationValidator.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/graph/RoleCardConfigTest.java`

- [ ] **Step 1: 写强类型合同和非法配置参数化测试**

`AgentGraphDefinition` 的公开合同固定为：

```java
public record AgentGraphDefinition(
        String graphId,
        String roleCode,
        String agentType,
        Supervisor supervisor,
        List<Expert> experts,
        Guardrails guardrails) {
    public record Supervisor(String name, String systemPrompt, String instruction,
                             List<String> allowedTargets) {}
    public record Expert(String name, String description,
                         @JsonProperty("system_prompt") String systemPrompt,
                         @JsonProperty("output_key") String outputKey,
                         List<String> tools,
                         @JsonProperty("is_final_author") boolean finalAuthor) {}
    public record Guardrails(int maxRounds, int maxLlmCalls, long maxTotalTokens) {}
}
```

参数化测试逐个构造并拒绝：graph/role/agentType 不匹配、无 `FINISH`、未知目标、未知工具、0/2 个 final author、重复 output key、prompt 含 `{placeholder}`、Supervisor 声明输出/工具、工具归属冲突、开关映射缺失。

record 字段使用 camelCase，但必须通过显式 `@JsonProperty("system_prompt")`、`@JsonProperty("output_key")`、`@JsonProperty("is_final_author")` 或 loader 的 `PropertyNamingStrategies.SNAKE_CASE` 绑定；解析后 19 张卡的 outputKey 全非空且 finalAuthor 恰好 4 个。反向 YAML 使用 `isFinalAuthor` 时必须报错，不能静默绑定为 false。

`Supervisor` 的 YAML 键也必须显式映射为 `name`、`system_prompt`、`instruction`、`allowed_targets`；Java record 可以继续使用 `systemPrompt`/`allowedTargets`，但不得依赖默认 camelCase 绑定。

- [ ] **Step 2: 运行测试确认 loader/validator 尚不存在**

Run: `mvn -q -Dtest=RoleCardConfigTest test`

Expected: FAIL，缺少 `AgentGraphConfigurationLoader` / `AgentGraphConfigurationValidator`。

- [ ] **Step 3: 实现一次性 YAML 加载和启动校验**

loader 只读取 `classpath:agent-graphs.yml`，绑定根对象 `graphs`，返回不可变 `List<AgentGraphDefinition>`；validator 接收 `DrivingAgentToolRegistry.names()`、`RoleAgentToolRegistry.names()` 和开关映射，对每个错误抛出含 `graphId + 字段路径` 的 `IllegalStateException`。不得运行时跳过坏图。

核心校验顺序：

```java
validateIdentity(definition);
validateClosedTargets(definition);
validateFinalAuthor(definition);
validateOutputKeys(definition);
validatePrompts(definition);
validateTools(definition, registeredTools);
validateFeatureFlagMapping(definition);
```

- [ ] **Step 4: 写入四张图和全部 19 张角色卡原文**

`agent-graphs.yml` 必须包含精确 ID 与 final output key，并逐字使用提示词的 `snake_case` 键名：`system_prompt`、`output_key`、`is_final_author`。绑定层必须显式 `@JsonProperty` 或 `PropertyNamingStrategies.SNAKE_CASE`；测试用 camelCase 反例确认不会静默变成 null/false。

```yaml
graphs:
  - graphId: student_driving_graph
    roleCode: STUDENT
    agentType: STUDENT_DRIVING
    # student_profile_expert, wrongbook_expert, exam_stats_expert,
    # knowledge_expert, study_plan_author
  - graphId: coach_teaching_graph
    roleCode: COACH
    agentType: COACH_TEACHING
  - graphId: school_operation_graph
    roleCode: SCHOOL
    agentType: SCHOOL_OPERATION
  - graphId: admin_governance_graph
    roleCode: ADMIN
    agentType: ADMIN_GOVERNANCE
```

实际 YAML 不保留上面注释式缩写：逐字复制设计文档 §5.3 对应的 19 张角色卡完整 `systemPrompt`。每张非 final author 卡必须包含共享历史读取语义；每张 final author 卡必须包含覆盖范围、缺失项和“因缺少 X 无法给出 Y”。`STUDY_PLAN` 仅是学生图内部目标，不能加入 `RoleAgentAnalysisType` 或公开 catalog。

- [ ] **Step 5: 验证绑定语义、拓扑元数据和 fail-fast**

Run: `mvn -q "-Dtest=RoleCardConfigTest,AgentGraphTopologyTest" test`

Expected: PASS；测试断言恰好 4 张生产图、19 张卡、4 个 final author，19 个 outputKey 全非空；camelCase YAML 反例和每类非法配置在 `GraphTestContext` 中真实启动失败。

- [ ] **Step 6: 提交 YAML 合同**

```powershell
git add springboot/src/main/resources/agent-graphs.yml springboot/src/main/java/com/jiakao/ydt/agent/graph/config springboot/src/test/java/com/jiakao/ydt/agent/graph/RoleCardConfigTest.java
git diff --cached --check
git commit -m "feat(agent): register and validate graph role cards"
```

### Task 4: 建立状态合并、学生 Scope 和可运行的测试 placeholder 图

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/state/AgentGraphStateKeys.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/state/AgentGraphStateFactory.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentGraphBuilder.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentGraphRegistry.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/GraphExpertFactory.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/TracedChatModel.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/model/AgentTrajectoryEvent.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/scope/StudentAgentScopeResolver.java`
- Create: `springboot/src/test/resources/agent-graphs-test.yml`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/graph/AgentGraphTopologyTest.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/graph/StateMergeContractTest.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/graph/StudentScopeTest.java`

- [ ] **Step 1: 在计划执行记录中核签 RC2 API**

M1 只核签 placeholder 实际使用的最小 API，并记录：

```text
graph-core/StateGraph.java:162  StateGraph(String, KeyStrategyFactory)
graph-core/StateGraph.java:243  addNode(String, AsyncNodeAction)
graph-core/StateGraph.java:334  addNode(String, StateGraph)
graph-core/StateGraph.java:359  addEdge(String, String)
graph-core/StateGraph.java:418  addConditionalEdges(String, AsyncEdgeAction, Map)
graph-core/StateGraph.java:461  compile()
graph-core/KeyStrategyFactoryBuilder.java:48,198  addStrategy(...), build()
agent-framework/TransparentNode.java:26  new TransparentNode()
graph-core/AsyncNodeAction.java:45  node_async(NodeAction)
```

`starter-dashscope` 没有 sources jar 时，使用 `javap -p -classpath <jar>` 或最小 compilation test，并保存真实输出到 `docs/superpowers/evidence/2026-09-16-agent-supervisor-graph-m1-api.txt`；如本地签名不同，先更新本计划对应代码片段并单独审阅，不能靠猜测继续实现。

示例记录命令（以本机 Maven 缓存的实际 jar 路径为准；`evidence` 目录当前不存在，`Tee-Object` 不会自动创建父目录，必须先建）：

```powershell
New-Item -ItemType Directory -Force docs/superpowers/evidence | Out-Null
$dashscopeJar = Get-ChildItem "$env:USERPROFILE\.m2\repository" -Recurse -Filter 'spring-ai-alibaba-starter-dashscope-1.1.0.0-RC2.jar' | Select-Object -First 1 -ExpandProperty FullName
javap -p -classpath $dashscopeJar com.alibaba.cloud.ai.dashscope.chat.DashScopeChatModel | Tee-Object docs/superpowers/evidence/2026-09-16-agent-supervisor-graph-m1-api.txt
```

前置检查：`Test-Path docs/superpowers/evidence` 为 `True`、`javap` 可用（本机为 `C:\Program Files\Zulu\zulu-17\bin\javap.exe`）。证据文件只含类/方法签名，不含凭据。

- [ ] **Step 2: 写状态与拓扑失败测试**

```java
@Test
void messagesDecisionsAndTrajectoryAppendWhileOutputsReplace() {
    KeyStrategyFactory factory = AgentGraphStateFactory.keyStrategies(
        List.of("first_output", "final_output"));
    Map<String, KeyStrategy> keys = factory.apply();
    assertThat(keys.get("messages")).isEqualTo(KeyStrategy.APPEND);
    assertThat(keys.get("decisions")).isEqualTo(KeyStrategy.APPEND);
    assertThat(keys.get("trajectory_events")).isEqualTo(KeyStrategy.APPEND);
    assertThat(keys.get("first_output")).isEqualTo(KeyStrategy.REPLACE);
    assertThat(keys.get("final_output")).isEqualTo(KeyStrategy.REPLACE);
}

@Test
void placeholderExistsOnlyInTestRegistryAndProductionContainsFourGraphs() {
    assertThat(testRegistry.ids()).contains("placeholder_graph");
    assertThat(productionRegistry.ids()).containsExactlyInAnyOrder(
        "student_driving_graph", "coach_teaching_graph",
        "school_operation_graph", "admin_governance_graph");
    assertThat(productionRegistry.ids()).doesNotContain("placeholder_graph");
}

@Test
void placeholderRunsTwoExpertsAndEmitsTheM1TrajectorySkeleton() {
    AgentGraphResult result = testRegistry.run("placeholder_graph", studentUser(42L), "verify graph");
    assertThat(result.trajectory()).extracting(AgentTrajectoryEvent::event)
        .contains("route", "model", "finalize");
    assertThat(result.orchestration().finalAuthor()).isEqualTo("placeholder_author");
}
```

- [ ] **Step 3: 运行测试确认状态工厂和注册表缺失**

Run: `mvn -q "-Dtest=StateMergeContractTest,AgentGraphTopologyTest,StudentScopeTest" test`

Expected: FAIL，缺少状态键、registry、学生 Scope 或可运行 placeholder。

- [ ] **Step 4: 实现固定状态键与策略**

`AgentGraphStateFactory.keyStrategies(outputKeys)` 必须用 `KeyStrategyFactoryBuilder` 设置：

```java
builder.defaultStrategy(KeyStrategy.REPLACE)
    .addStrategy("messages", KeyStrategy.APPEND)
    .addStrategy("decisions", KeyStrategy.APPEND)
    .addStrategy("trajectory_events", KeyStrategy.APPEND);
outputKeys.forEach(key -> builder.addStrategy(key, KeyStrategy.REPLACE));
return builder.build();
```

初始状态包含 `input`、`turn=0`、`known_outputs=""`、`final_author_locked=false`、`final_author_key`、三项预算计数和空 append 集合。`known_outputs` 类型必须为 String。

- [ ] **Step 5: 构建透明入口和测试占位拓扑**

`placeholder_graph` 只放在测试资源，含 `placeholder_fact_expert` 和无工具的 `placeholder_author`，两张卡明确写“这是占位角色，仅用于验证编排，不产出业务结论”。M1 用 `GraphExpertFactory` 的最小 RC2 `ReactAgent` 构造让两节点真实调用离线 stub ChatModel；`TracedChatModel` 在本阶段只记录 route/model/finalize 的 seq、graphId、agent、model、hash、字符数、耗时和脱敏摘要。后续治理阶段再补 provider usage、deadline 和 token 预算字段。拓扑固定：

```java
StateGraph graph = new StateGraph(definition.graphId(), keyStrategies);
graph.addNode("transparent", node_async(new TransparentNode())); // TransparentNode 是 NodeAction，必须包装为 AsyncNodeAction
graph.addNode("supervisor", supervisorNode);
graph.addNode("finalize", finalizeNode);
graph.addEdge(StateGraph.START, "transparent");
graph.addEdge("transparent", "supervisor");
graph.addConditionalEdges("supervisor", routeAction, targetMapping);
experts.forEach(expert -> graph.addEdge(expert.name(), "supervisor"));
graph.addEdge("finalize", StateGraph.END);
```

`FINISH` 映射到 `finalize`；不得用 Java 固定专家顺序驱动执行。

- [ ] **Step 6: 实现并验证学生本人 Scope**

`StudentAgentScopeResolver` 只接受 `roleCode=STUDENT` 且有 id 的 `SecurityUser`，只返回该 id 对应的本人 Scope；任何客户端字段都不能覆盖它。M1 先验证 resolver 合同，Task 6 再把它接到四类工具适配器。

- [ ] **Step 7: 验证占位图可运行、轨迹可读和生产隔离**

Run: `mvn -q "-Dtest=StateMergeContractTest,AgentGraphTopologyTest,StudentScopeTest" test`

Expected: PASS；`placeholder_graph.compile()` 成功且离线运行，轨迹至少包含 route/model/finalize，生产 registry 恰好四图，学生 Scope 只能为本人。

- [ ] **Step 8: 提交 M1 图骨架**

```powershell
git add springboot/src/main/java/com/jiakao/ydt/agent/graph/state springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentGraphBuilder.java springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentGraphRegistry.java springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/GraphExpertFactory.java springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/TracedChatModel.java springboot/src/main/java/com/jiakao/ydt/agent/graph/model/AgentTrajectoryEvent.java springboot/src/main/java/com/jiakao/ydt/agent/scope/StudentAgentScopeResolver.java springboot/src/test/resources/agent-graphs-test.yml springboot/src/test/java/com/jiakao/ydt/agent/graph/AgentGraphTopologyTest.java springboot/src/test/java/com/jiakao/ydt/agent/graph/StateMergeContractTest.java springboot/src/test/java/com/jiakao/ydt/agent/graph/StudentScopeTest.java
git diff --cached --check
git commit -m "feat(agent): build graph state and placeholder topology"
```

- [ ] **Step 9: 执行 M1 门槛**

Run:

```powershell
mvn -o -q -DskipTests compile
mvn -o dependency:tree "-Dincludes=io.modelcontextprotocol.sdk:*"
mvn test
```

Expected: 全量离线测试 PASS；无 DashScope 网络调用；三个禁止 MCP artifact 不在树中。

## M2：Supervisor、专家 ReAct、工具适配与四张生产图

### Task 5: 实现 LLM Supervisor 闭集路由

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/TracedSupervisorEdgeAction.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/graph/SupervisorRoutingContractTest.java`

- [ ] **Step 1: 写合法路由、非法重试和锁定测试**

```java
@Test
void retriesTwoTimesThenFailsInsteadOfChoosingAFixedExpert() {
    StubChatModel model = replies("bad", "{\"agent\":\"unknown\"}", "still-bad");
    TracedSupervisorEdgeAction action = action(model, Set.of("expert_a", "author", "FINISH"));
    assertThatThrownBy(() -> action.apply(state(false)))
        .isInstanceOf(GraphRoutingException.class);
    assertThat(model.calls()).isEqualTo(3);
}

@Test
void lockedFinalAuthorIsRemovedFromAllowedTargets() {
    TracedSupervisorEdgeAction action = action(replies("{\"agent\":\"author\"}"),
        Set.of("expert_a", "author", "FINISH"));
    assertThatThrownBy(() -> action.apply(state(true)))
        .hasMessageContaining("final author is locked");
}
```

- [ ] **Step 2: 运行测试确认路由动作缺失**

Run: `mvn -q -Dtest=SupervisorRoutingContractTest test`

Expected: FAIL，`TracedSupervisorEdgeAction` 不存在。

- [ ] **Step 3: 实现三次 LLM 尝试与闭集校验**

每次调用的 system message 由 YAML supervisor prompt 加 `Allowed targets: [...]` 组成；要求 JSON `{"agent":"<target>"}`。第一次非法后，把 `previousInvalidValue` 与合法集合注入下一次用户消息；最多额外两次。合法结果追加 `decisions` 和 route 轨迹。`analysisType` 只写入用户上下文，不参与 allowedTargets 过滤。

路由伪码必须保持无规则兜底：

```java
for (int attempt = 0; attempt < 3; attempt++) {
    String target = parseAgent(callModel(messagesFor(attempt)));
    if (allowedNow.contains(target)) return target;
}
throw new GraphRoutingException("Supervisor returned no legal target after 3 calls");
```

这里的 `for` 只控制非法模型输出重试，不驱动专家执行顺序，因此不违反 I2。

- [ ] **Step 4: 验证路由合同和模型调用计数**

Run: `mvn -q -Dtest=SupervisorRoutingContractTest test`

Expected: PASS；合法值 1 次调用，第三次非法抛错，绝不选择默认专家。

- [ ] **Step 5: 提交 Supervisor**

```powershell
git add springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/TracedSupervisorEdgeAction.java springboot/src/test/java/com/jiakao/ydt/agent/graph/SupervisorRoutingContractTest.java
git diff --cached --check
git commit -m "feat(agent): add closed-set llm supervisor routing"
```

### Task 6: 适配现有工具与学生本人 Scope

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/tool/GraphToolCallbackFactory.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/scope/StudentAgentScopeResolver.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/tool/DrivingAgentToolRegistry.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/tool/RoleAgentToolRegistry.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/scope/AgentScopeResolver.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/graph/GraphToolCallbackFactoryTest.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/graph/GraphToolAuthorizationTest.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/graph/StudentScopeTest.java`

- [ ] **Step 1: 写客户端不可越权和双白名单失败测试**

```java
@Test
void studentScopeAlwaysUsesAuthenticatedStudent() {
    AgentScope scope = resolver.resolve(studentUser(42L));
    assertThat(scope.userId()).isEqualTo(42L);
    assertThat(scope.roleCode()).isEqualTo("STUDENT");
    assertThatThrownBy(() -> resolver.resolve(coachUser(42L)))
        .isInstanceOf(BusinessException.class);
}

@Test
void rejectsToolNotOwnedByTheCurrentGraphEvenIfGloballyRegistered() {
    assertThatThrownBy(() -> factory.callbacks(studentContext(), List.of("ADMIN_FACTS")))
        .isInstanceOf(SecurityException.class);
}

@Test
void graphAuthorizationIgnoresAnalysisTypeButStillRejectsCrossGraphTools() {
    assertThat(factory.executeForGraph("ADMIN_DATA_QUALITY", adminScope(), Set.of("ADMIN_DATA_QUALITY"))).isNotNull();
    assertThat(factory.executeForGraph("KNOWLEDGE_SEARCH", coachScope(), Set.of("KNOWLEDGE_SEARCH"))).isNotNull();
    assertThatThrownBy(() -> factory.executeForGraph("ADMIN_FACTS", studentScope(), Set.of("ADMIN_FACTS")))
        .isInstanceOf(SecurityException.class);
}
```

`executeForGraph(String toolName, AgentScope scope, Set<String> cardWhitelist)` **不接收 `analysisType`**：图链路本来就不按它授权（见 G3/R4）。原因是 `RoleAgentToolContext` 是 `record(RoleAgentAnalysisType, AgentScope, ...)`，只接受枚举，而学生内部目标 `STUDY_PLAN` 在 `RoleAgentAnalysisType` 中并不存在；若把 `analysisType` 作为参数传进来，实施者会被迫把它塞回授权判定，等于撤销 G3 的修正。图链路的工具上下文必须由 `scope + cardWhitelist` 构造（在 `GraphToolCallbackFactory` 内提供不依赖 `RoleAgentAnalysisType` 的构造方式），`analysisType` 只留给旧 `RoleAgentExecutor` 链路和提示词/兼容字段。

"替换同角色另一个 `analysisType` 结果不变"这一条，在旧入口路径上断言：`RoleAgentExecutor` 仍按 `analysisType.fixedToolNames` 门控，而 `executeForGraph` 对同一 `scope + cardWhitelist` 的返回与任何 `analysisType` 无关（因为它没有该入参）。

- [ ] **Step 2: 运行测试确认适配器与学生 Scope 缺失**

Run: `mvn -q "-Dtest=GraphToolCallbackFactoryTest,GraphToolAuthorizationTest,StudentScopeTest" test`

Expected: FAIL，缺少 resolver/factory。

- [ ] **Step 3: 暴露只读名称与描述，不改变工具实现**

两个 registry 增加不可变 `names()` 与 `require(name)`。`GraphToolCallbackFactory` 的执行顺序固定为：角色卡声明白名单 → 当前图工具归属 → 当前身份 Scope → 参数 schema → 原工具调用 → 脱敏结果 → tool 轨迹。图链路入口 `executeForGraph(...)` 不读取 `analysisType.fixedToolNames`；旧 `RoleAgentExecutor` 入口继续保留原门控。任何一步失败都不调用下游工具。

学生工具固定映射：`STUDENT_PROFILE`、`WRONG_BOOK`、`MOCK_EXAM_STATS`、`KNOWLEDGE_SEARCH`。角色工具沿用现有注册名；不增加通知、审批、发送、分配、创建、删除等写工具。

- [ ] **Step 4: 实现服务端学生 Scope 和 windowDays 映射**

`StudentAgentScopeResolver` 只读取 `SecurityUser.id/roleCode`。学生请求 `windowDays` 规范化为图 `periodDays`；缺省后端值维持 90，客户端传入的 `studentId/userId/tool/retries` 即使出现在扩展 JSON 中也不得进入 `AgentGraphRequest`。图工具授权测试必须覆盖：管理员调用 `ADMIN_DATA_QUALITY` / `ADMIN_AI_GOVERNANCE` 成功（不因 `analysisType` 被拒）；教练调用 `KNOWLEDGE_SEARCH` 成功；学生调用 `ADMIN_FACTS` 拒绝且原工具调用次数为 0。`executeForGraph` 不含 `analysisType` 入参，因此"换 analysisType 结果不变"由签名本身保证。

- [ ] **Step 5: 验证所有现有工具和 Scope 回归**

Run:

```powershell
mvn -q "-Dtest=GraphToolCallbackFactoryTest,GraphToolAuthorizationTest,StudentScopeTest,DrivingAgentToolRegistryTest,RoleAgentToolRegistryTest,AgentScopeResolverTest,RoleAgentSecurityAcceptanceTest" test
```

Expected: PASS；越权测试证明原工具调用次数为 0。

- [ ] **Step 6: 提交工具边界**

```powershell
git add springboot/src/main/java/com/jiakao/ydt/agent/graph/tool springboot/src/main/java/com/jiakao/ydt/agent/scope springboot/src/main/java/com/jiakao/ydt/agent/tool/DrivingAgentToolRegistry.java springboot/src/main/java/com/jiakao/ydt/agent/role/tool/RoleAgentToolRegistry.java springboot/src/main/java/com/jiakao/ydt/agent/role/scope/AgentScopeResolver.java springboot/src/test/java/com/jiakao/ydt/agent/graph/GraphToolCallbackFactoryTest.java springboot/src/test/java/com/jiakao/ydt/agent/graph/GraphToolAuthorizationTest.java springboot/src/test/java/com/jiakao/ydt/agent/graph/StudentScopeTest.java
git diff --cached --check
git commit -m "feat(agent): adapt scoped tools for graph experts"
```

### Task 7: 构建专家 ReAct 子图和四张生产图

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/GraphExpertFactory.java`, `AgentGraphBuilder.java`, `AgentGraphRegistry.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/graph/ExpertInstructionInjectionTest.java`, `LlmParticipationTest.java`, `ContextWindowBudgetTest.java`

- [ ] **Step 1: 写专家调用序列和 known_outputs 注入失败测试**

```java
@Test
void instructionRendersEveryExpertOutputKeyAsAString() {
    OverAllState state = stateWith("known_outputs",
        "student_profile_digest | chars=40 | ...\nwrongbook_digest | chars=24 | ...");
    List<Message> messages = expertNode("instruction={known_outputs}").rendered(state);
    assertThat(messages.get(messages.size() - 1).getText()).contains("student_profile_digest", "wrongbook_digest");
}

@Test
void normalPlaceholderRunCallsRouteExpertToolExpertRouteAuthorAndFormatter() {
    runPlaceholder();
    assertThat(stubModel.callKinds()).containsExactly(
        "route", "expert", "tool", "expert", "route", "author", "formatter");
}
```

- [ ] **Step 2: 运行测试确认专家工厂缺失**

Run: `mvn -q "-Dtest=ExpertInstructionInjectionTest,ContextWindowBudgetTest,LlmParticipationTest" test`

Expected: FAIL，专家节点没有创建或 known_outputs 为空。

- [ ] **Step 3: 用 RC2 Builder API 构建 ReactAgent**

从 sources jar 已核对 `ReactAgent.Builder` 方法：`.name(...)`、`.model(ChatModel)`、`.tools(...)`、`.instruction(...)`、`.systemPrompt(...)`、`.outputKey(...)`、`.includeContents(true)`、`.returnReasoningContents(false)`、`.build()`。每个专家使用 `AgentLlmNode` + `AgentToolNode`，有工具的专家允许模型在工具节点和模型节点间循环；final author 工具列表为空。

专家 instruction 只渲染 `input`、`turn`、`known_outputs`、上一轮反馈；system prompt 不使用占位符。父级 messages 通过 `includeContents=true` 透传；子图回父级时仅保留最后必要消息，内部思考不回灌。

- [ ] **Step 3b: 实现上下文窗口与 prompt 预算（不得只声明配置）**

`ai.agent.graph.message-window`（默认 8）与 `ai.agent.graph.max-prompt-tokens`（默认 8000）在本步必须有真实读取点，否则 §7.2 的两个键就是死配置：

1. 专家节点构造用户消息前，按 `messageWindow` 截取最近 N 条 `messages`；
2. 把全部专家 output key 拼成一个 String（`key | chars=NNN | 首 200 字脱敏摘要`）作为 `known_outputs`，**不得为 List**；
3. 以 `maxPromptTokens` 估算拼接结果，超预算时**从最旧的 messages 开始丢弃**，**任何情况下都不丢弃专家 output key**；
4. `ContextWindowBudgetTest` 断言：窗口保留最近 N 条；超预算时被丢的是最旧 messages；全部专家 output key 在所有情况下保留。

- [ ] **Step 4: 让四张图完全由 YAML 生成**

`AgentGraphRegistry` 按 definition 构建：学生图最终 key `student_study_plan`，教练 `coach_teaching_report`，驾校 `school_operation_report`，管理员 `admin_governance_report`。新增/删除已有工具的专家只改 YAML，Java builder 不出现 graphId/专家名的硬编码；只有图开关映射与工具 Scope 注册在 Java。

- [ ] **Step 5: 验证正常路径无固定顺序和无第二模型**

Run:

```powershell
mvn -q "-Dtest=ExpertInstructionInjectionTest,ContextWindowBudgetTest,LlmParticipationTest,AgentGraphTopologyTest,ChatModelAvailabilityTest" test
```

Expected: PASS；每个决策/专家动作/final author 都产生模型事件；stub provider 异常不会调用旧 Planner/Executor/Replanner。

- [ ] **Step 6: 提交 M2 图运行时**

```powershell
git add springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime springboot/src/test/java/com/jiakao/ydt/agent/graph/ExpertInstructionInjectionTest.java springboot/src/test/java/com/jiakao/ydt/agent/graph/ContextWindowBudgetTest.java springboot/src/test/java/com/jiakao/ydt/agent/graph/LlmParticipationTest.java
git diff --cached --check
git commit -m "feat(agent): assemble yaml-driven expert react graphs"
```

- [ ] **Step 7: 执行 M2 门槛**

Run: `mvn -q test`

Expected: YAML 增删专家合同、非法路由重试、四图拓扑和既有安全/角色/工具测试全部 PASS。

## M3：统一执行、事实交付、护栏、兼容格式化与退役旧编排

### Task 8: M3 补齐 TracedChatModel usage、轨迹事件和 deadline 预算

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/TracedChatModel.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/model/AgentGraphRunContext.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/graph/model/AgentTrajectoryEvent.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/graph/TrajectoryRecorderTest.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/graph/SyncLatencyBudgetTest.java`

- [ ] **Step 1: 写完整事件字段和剩余 deadline 失败测试**

```java
@Test
void modelEventContainsHashesUsageAndCallIndex() {
    AgentTrajectoryEvent event = recorder.last("model");
    assertThat(event.turn()).isEqualTo(2);
    assertThat(event.llmCallIndex()).isEqualTo(7);
    assertThat(event.model()).isEqualTo("qwen-plus");
    assertThat(event.systemPromptHash()).hasSize(64);
    assertThat(event.inputHash()).hasSize(64);
    assertThat(event.outputHash()).hasSize(64);
    assertThat(event.usageSource()).isEqualTo("provider");
    assertThat(event.toolCalls()).isNotNull();
}

@Test
void eachCallUsesRemainingBudgetAndNeverConsumesWholeSyncDeadline() {
    clock.advance(Duration.ofSeconds(39));
    assertThatThrownBy(() -> tracedModel.call(request)).isInstanceOf(DeadlineExceededException.class);
    assertThat(provider.timeoutSeen()).isLessThan(Duration.ofSeconds(1));
}
```

- [ ] **Step 2: 运行测试确认追踪模型缺失**

Run: `mvn -q "-Dtest=TrajectoryRecorderTest,SyncLatencyBudgetTest" test`

Expected: FAIL，M1 的追踪骨架尚无完整 usage/deadline 字段或不会按剩余预算收缩。

- [ ] **Step 3: 实现唯一模型包装和脱敏哈希**

M1 已提供 `TracedChatModel` 的唯一入口和基础事件骨架；本任务只补齐 usage、deadline 与预算：delegate 只接收唯一 qwen-plus，调用前用 `RoleAgentSensitiveDataPolicy.redactModelText` 清洗输入；每次模型 timeout 精确为 `min(25s, remainingDeadline * 0.6)`，并为 final author 保留至少一次完整生成预算；调用后读取 prompt/completion/total usage，若 provider usage 缺失由框架 `TokenCounter` 估算并记录 `usageSource=estimate`。轨迹只保存 hash、字符数、token、耗时、最多 200 字脱敏摘要，绝不保存 JWT、SQL、手机号、密码或完整 prompt。

- [ ] **Step 4: 验证普通聊天隔离和模型唯一性**

Run: `mvn -q "-Dtest=TrajectoryRecorderTest,SyncLatencyBudgetTest,ChatModelAvailabilityTest,OpenAiChatServiceSpringConstructionTest" test`

Expected: PASS；图调用全经包装模型，`OpenAiChatService` 的 `/api/ai/chat` 构造与测试不变。

- [ ] **Step 5: 提交追踪模型**

```powershell
git add springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/TracedChatModel.java springboot/src/main/java/com/jiakao/ydt/agent/graph/model springboot/src/test/java/com/jiakao/ydt/agent/graph/TrajectoryRecorderTest.java springboot/src/test/java/com/jiakao/ydt/agent/graph/SyncLatencyBudgetTest.java
git diff --cached --check
git commit -m "feat(agent): trace graph model calls within deadlines"
```

### Task 9: 实现三护栏、final author 锁和非旧链路降级

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentGraphGuardrail.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentGraphBuilder.java`, `TracedSupervisorEdgeAction.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeTemplates.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/graph/GuardrailTest.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/graph/FinalAuthorLockoutTest.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/graph/NoLegacyOrchestrationOnDegradeTest.java`

- [ ] **Step 1: 写三护栏、锁定和旧类零调用失败测试**

```java
@ParameterizedTest
@MethodSource("guardrailCases")
void everyGuardrailReturnsNonEmptyDegraded(String key, Object value) {
    AgentGraphResult result = runWith(key, value);
    assertThat(result.status()).isEqualTo("DEGRADED");
    assertThat(result.delivery()).isNotBlank();
    assertThat(result.orchestration().guardrailTripped()).isEqualTo(key);
}

@Test
void finalOutputCannotBeReplacedAfterAuthorLock() {
    AgentGraphState state = authorOutput("original");
    assertThat(routeAgainToAuthor(state)).isRejected();
    assertThat(state.output("student_study_plan")).isEqualTo("original");
}

@Test
void allDegradeExitsAvoidLegacyPlannerExecutorAndReplanner() {
    throwingChatModel().runAllDegradeCases();
    verifyNoInteractions(drivingPlanner, drivingExecutor, drivingReplanner,
        rolePlanner, roleExecutor, roleReplanner);
}
```

- [ ] **Step 2: 运行测试确认护栏未实现**

Run: `mvn -q "-Dtest=GuardrailTest,FinalAuthorLockoutTest,NoLegacyOrchestrationOnDegradeTest" test`

Expected: FAIL，当前旧服务仍可能进入规则编排或没有非空 delivery。

- [ ] **Step 3: 实现轮次、调用和 token 护栏**

每次 route/模型/tool 前先检查 `turn >= maxRounds`、`llmCallCount >= maxLlmCalls`、`totalTokens >= maxTotalTokens`。触发时追加 `guardrail` 事件，停止图并进入 finalize，返回 `degraded=true/status=DEGRADED` 和带原因的最小非空文本；不抛给客户端，也不调用旧类。同步 budget 为 40 秒，异步为 120 秒。

- [ ] **Step 4: 实现 final author 锁**

final author 输出写入唯一 output key 后原子设置 `final_author_locked=true` 与 `final_author_key`；Supervisor 合法集合移除该 author；finalize 只读取 `final_author_key`，绝不从 messages 猜最后一条。

- [ ] **Step 5: 验证故障、超时和锁定路径**

Run: `mvn -q "-Dtest=GuardrailTest,FinalAuthorLockoutTest,NoLegacyOrchestrationOnDegradeTest" test`

Expected: PASS；每条降级都有原因、非空 delivery、finalize 轨迹，旧六类编排类调用次数均为 0。

- [ ] **Step 6: 提交护栏**

```powershell
git add springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeTemplates.java springboot/src/test/java/com/jiakao/ydt/agent/graph/GuardrailTest.java springboot/src/test/java/com/jiakao/ydt/agent/graph/FinalAuthorLockoutTest.java springboot/src/test/java/com/jiakao/ydt/agent/graph/NoLegacyOrchestrationOnDegradeTest.java
git diff --cached --check
git commit -m "feat(agent): enforce graph guardrails and degraded delivery"
```

### Task 10: 实现事实校验、兼容格式化和结果组装

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentCompatibilityFormatter.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentGraphResultAssembler.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeVerifier.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/model/DrivingAgentResponse.java`, `springboot/src/main/java/com/jiakao/ydt/agent/role/model/RoleAgentAnalysisResponse.java`, `springboot/src/main/java/com/jiakao/ydt/dto/aihistory/AiAgentRunDetail.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/graph/FinalAuthorTrustedDataVerifierTest.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/graph/NarrativeFormatterFieldVerificationTest.java`

- [ ] **Step 1: 写完整 delivery 与逐字段格式化失败测试**

覆盖设计文档 §16.1 的十个断言：超过 180 字且换行的合法 delivery 不截断；事实外数字/人名拒绝；跨章节重复主体、表格多数字、只读“待办预约数”、题库引用通过；表格跨行错配和写操作动词拒绝；delivery 失败只重试 final author 一次，随后 `DEGRADED/DELIVERY_FACT_CONSTRAINT`；兼容 JSON 只逐字段校验 `summary`、`priorities[]`、`recommendations[]`、`actions[]`、`situation`、`warnings[]`，单字段失败不污染其他字段。

- [ ] **Step 2: 运行测试确认旧 verifier 行为不满足新合同**

Run: `mvn -q "-Dtest=FinalAuthorTrustedDataVerifierTest,NarrativeFormatterFieldVerificationTest" test`

Expected: FAIL，旧 `verifiedOrFallback` 会截断完整 delivery 或把 JSON envelope 整体校验。

- [ ] **Step 3: 为 delivery 增加布尔门禁抽取器**

`RoleAgentNarrativeVerifier.isSafeDelivery(text, trustedRoleData, knowledgeEvidence)` 先脱敏，再按换行和 `|` 分隔抽取数字 token、displayName、状态词和写操作动词。数字必须命中对应服务端事实；同一主体可跨章节重复，但同句只能绑定一组事实；“安排/预约”作为只读词不单独拒绝，写操作宾语组合才拒绝；题库证据不进入业务事实词表。delivery 路径严禁 `verifiedOrFallback` 和 `deterministicSummary`，不得截断。

- [ ] **Step 4: 实现 final author 一次反馈重试和兼容格式化**

delivery 失败时将具体事实约束反馈给 final author，最多再调用一次并计入预算；再次失败则用已生成部分 + 标记降级原因的最小模板。成功 delivery 后只调用一次 formatter，输入仅为清洗后的 delivery、服务端 facts/coverage/sources、轨迹摘要、角色和分析类型。formatter 只能生成叙事兼容字段，facts/coverage/sources/steps/学生统计由服务端填充；formatter 失败保留 delivery 和事实并标记 `DEGRADED`。

- [ ] **Step 5: 组装兼容 DTO 并保持旧构造器**

`DrivingAgentResponse`、`RoleAgentAnalysisResponse` 和 `AiAgentRunDetail` 新增字段时保留每个现有构造器，旧签名委托到新全参构造器；`delivery` 是唯一权威来源，学生 `advice` 使用 formatter 的短摘要，旧结构化字段均为投影。

- [ ] **Step 6: 验证事实职责和安全 delivery**

Run: `mvn -q "-Dtest=FinalAuthorTrustedDataVerifierTest,NarrativeFormatterFieldVerificationTest,RoleAgentContractTest,DrivingAgentWorkflowTest" test`

Expected: PASS；旧构造器、事实字段不可被模型覆盖、delivery 完整保留且 formatter 单次调用。

- [ ] **Step 7: 提交结果治理**

```powershell
git add springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentCompatibilityFormatter.java springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentGraphResultAssembler.java springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeVerifier.java springboot/src/main/java/com/jiakao/ydt/agent/model/DrivingAgentResponse.java springboot/src/main/java/com/jiakao/ydt/agent/role/model/RoleAgentAnalysisResponse.java springboot/src/test/java/com/jiakao/ydt/agent/graph/FinalAuthorTrustedDataVerifierTest.java springboot/src/test/java/com/jiakao/ydt/agent/graph/NarrativeFormatterFieldVerificationTest.java
git diff --cached --check
git commit -m "feat(agent): assemble trusted delivery and compatibility fields"
```

### Task 11: 统一同步执行入口并退役旧编排驱动

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/model/AgentGraphRequest.java`, `AgentGraphResult.java`, `AgentOrchestration.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentGraphExecutionService.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentRuntime.java`, `springboot/src/main/java/com/jiakao/ydt/agent/service/DrivingAdviceAgentService.java`
- Modify: `DrivingAgentPlanner.java`, `DrivingAgentExecutor.java`, `DrivingAgentReplanner.java`, `RoleAgentPlanner.java`, `RoleAgentExecutor.java`, `RoleAgentReplanner.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/graph/AgentGraphExecutionServiceTest.java`, `NoLegacyOrchestrationOnDegradeTest.java`

- [ ] **Step 1: 写旧入口转图和开关映射失败测试**

```java
@Test
void oldStudentEndpointUsesStudentDrivingGraphAndInternalStudyPlan() {
    service.advise(student, request);
    assertThat(lastRun.graphId()).isEqualTo("student_driving_graph");
    assertThat(lastRun.request()).contains("STUDY_PLAN");
    assertThat(lastRun.graphId()).isEqualTo("student_driving_graph");
    verifyNoInteractions(legacyPlanner, legacyExecutor, legacyReplanner);
}

@Test
void roleAnalysisTypeOnlyDescribesGoalAndDoesNotRestrictSupervisorTargets() {
    service.analyze(coach, new RoleAgentAnalysisRequest("TEACHING_PLAN", 30, "risk"));
    assertThat(routeTargetsSeen()).contains("coach_knowledge_expert", "readiness_expert");
}
```

- [ ] **Step 2: 运行测试确认旧服务仍直接驱动 Planner**

Run: `mvn -q -Dtest=AgentGraphExecutionServiceTest test`

Expected: FAIL，旧服务调用 legacy planner 或无图 ID。

- [ ] **Step 3: 实现统一执行请求与 Scope/窗口规范化**

`AgentGraphExecutionService.executeSync(SecurityUser, AgentGraphRequest)` 负责：开关校验、当前身份 Scope、graphId、内部目标、`periodDays`/`windowDays` 默认 90、deadline 40 秒、初始状态、图运行、护栏、finalize、formatter、结果组装和 run 更新。学生公开接口只构造 `STUDY_PLAN`，角色接口沿用 enum/catalog；客户端不能覆盖 userId/studentId/工具/重试。

- [ ] **Step 4: 标记旧编排为退役兼容组件**

六个旧类添加 `@Deprecated(forRemoval = true)`、类级 JavaDoc 和测试夹具专用说明；生产入口不再注入或调用它们。`RoleAgentNarrativeTemplates` 只用于明确降级文本，不承担正常路径结论。

- [ ] **Step 5: 验证同步成功、降级和普通聊天回归**

Run:

```powershell
mvn -q "-Dtest=AgentGraphExecutionServiceTest,NoLegacyOrchestrationOnDegradeTest,DrivingAgentControllerTest,RoleAgentControllerTest,AiAgentRunControllerTest,RoleAgentContractTest,AiAgentRunServiceTest,AiControllerGuardTest" test
```

Expected: PASS；成功和降级均由图执行服务产生，返回 HTTP 层由后续 controller 任务接入，普通聊天不改。

- [ ] **Step 6: 提交 M3 同步核心**

```powershell
git add springboot/src/main/java/com/jiakao/ydt/agent/graph/model springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/AgentGraphExecutionService.java springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentRuntime.java springboot/src/main/java/com/jiakao/ydt/agent/service/DrivingAdviceAgentService.java springboot/src/main/java/com/jiakao/ydt/agent/planner springboot/src/main/java/com/jiakao/ydt/agent/executor springboot/src/main/java/com/jiakao/ydt/agent/replanner springboot/src/main/java/com/jiakao/ydt/agent/role/planner springboot/src/main/java/com/jiakao/ydt/agent/role/executor springboot/src/main/java/com/jiakao/ydt/agent/role/replanner springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeTemplates.java springboot/src/test/java/com/jiakao/ydt/agent/graph/AgentGraphExecutionServiceTest.java
git diff --cached --check
git commit -m "feat(agent): route legacy entrances through graph execution"
```

- [ ] **Step 7: 执行 M3 门槛**

Run: `mvn -q test`

Expected: 三护栏、LLM 参与、delivery 唯一来源、旧编排零降级调用、所有现有后端测试通过。

## M4：历史数据库、轨迹、人类可读日志、导出与文档

### Task 12: 扩展运行记录并默认保存脱敏数据库轨迹

**Files:**
- Create: `database/migrations/V20260916__agent_graph_trajectory.sql`
- Create: `database/migrations/R20260916__agent_graph_trajectory.sql`
- Modify: `springboot/src/main/java/com/jiakao/ydt/entity/BizAiAgentRun.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/dto/aihistory/AiAgentRunDetail.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/ai/history/AiAgentRunService.java`, `AiHistoryJsonCodec.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/ai/history/AiAgentRunServiceTest.java`, `AiAgentRunControllerTest.java`

- [ ] **Step 1: 写迁移和旧构造器兼容失败测试**

```java
@Test
void detailKeepsOldConstructorAndExposesNewGraphFields() {
    AiAgentRunDetail old = new AiAgentRunDetail(1L, "STUDENT_DRIVING", "title", "SUCCEEDED", false,
        objectMapper.readTree("{}"), null, List.of(), "summary", null, null, null, null, 0L);
    assertThat(old.id()).isEqualTo(1L);
    assertThat(old.graphId()).isNull();
}

@Test
void schemaAddsTrajectoryWithoutRemovingToolTrace() {
    String migration = Files.readString(Path.of("../../database/migrations/V20260916__agent_graph_trajectory.sql"));
    assertThat(migration).contains("trajectory_json", "graph_id");
    assertThat(migration).doesNotContain("DROP COLUMN tool_trace_json");
}
```

- [ ] **Step 2: 运行测试确认字段缺失**

Run: `mvn -q "-Dtest=AiAgentRunServiceTest,AiAgentRunControllerTest" test`

Expected: FAIL，实体/record 无 `graphId`、`delivery`、`orchestration`、`trajectory`。

- [ ] **Step 3: 增加非破坏迁移与实体字段**

迁移只 `ADD COLUMN graph_id`、`trajectory_json`（JSON/TEXT 按现有数据库方言），保留 `tool_trace_json`；新增索引以 `owner + status + expires_at` 支持恢复。R 迁移只移除新列/索引，不删除旧列。实体、Mapper 选择列和 codec 同步字段。

- [ ] **Step 4: 保留旧构造器并扩展详情合同**

`AiAgentRunDetail` 当前真实旧签名有 14 个组件；新增字段时必须保留该 14 参委托构造器，再委托到包含新字段的 canonical constructor。`AiAgentRunService.detail()` 按当前用户和角色过滤，旧历史新字段为空时返回兼容空态；`recoverStale` 将过期 RUNNING 标为 FAILED。

- [ ] **Step 5: 验证数据库/历史合同**

Run:

```powershell
mvn -q "-Dtest=AiAgentRunServiceTest,AiAgentRunControllerTest,AiHistorySchemaContractTest" test
```

Expected: PASS；旧 `tool_trace_json` 可读，新轨迹字段可空，越权详情不可读。

- [ ] **Step 6: 提交历史迁移**

```powershell
git add database/migrations/V20260916__agent_graph_trajectory.sql database/migrations/R20260916__agent_graph_trajectory.sql springboot/src/main/java/com/jiakao/ydt/entity/BizAiAgentRun.java springboot/src/main/java/com/jiakao/ydt/dto/aihistory/AiAgentRunDetail.java springboot/src/main/java/com/jiakao/ydt/ai/history/AiAgentRunService.java springboot/src/main/java/com/jiakao/ydt/ai/history/AiHistoryJsonCodec.java springboot/src/test/java/com/jiakao/ydt/ai/history/AiAgentRunServiceTest.java springboot/src/test/java/com/jiakao/ydt/ai/history/AiAgentRunControllerTest.java
git diff --cached --check
git commit -m "feat(agent): persist graph metadata and trajectories"
```

### Task 13: 实现数据库/JSONL recorder、人读回放与批量导出

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/trajectory/TrajectoryRecorder.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/trajectory/DatabaseTrajectoryRecorder.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/trajectory/JsonlTrajectoryWriter.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/trajectory/TrajectoryReplayService.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/trajectory/TrajectoryBatchExportService.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/trajectory/TrajectoryBatchRunner.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/graph/TrajectoryReplayTest.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/graph/TrajectoryBatchExportTest.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/graph/TrajectoryStructuredLoggerTest.java`
- Extend: `springboot/src/test/java/com/jiakao/ydt/agent/graph/TrajectoryRecorderTest.java`

- [ ] **Step 1: 写默认开关、回放顺序与导出失败测试**

```java
@Test
void defaultsWriteDatabaseButNotJsonl() {
    recorder.record(events());
    verify(database).save(anyLong(), anyString());
    verifyNoInteractions(jsonlWriter);
}

@Test
void readableLogRestoresAgentCallOrderAndFinish() {
    assertThat(replay.render(events())).containsSubsequence(
        "#1 route -> fact_expert", "#2 model fact_expert",
        "#3 tool STUDENT_PROFILE", "#4 model fact_expert",
        "#5 route -> FINISH", "#6 finalize");
}

@Test
void exportsAtLeastThreeIndependentScenariosEndingInFinish() {
    List<String> lines = exporter.export(List.of(run1, run2, run3));
    assertThat(lines).hasSize(3);
    assertThat(lines).allSatisfy(line -> assertThat(line).contains("\"decisions\"", "FINISH"));
}
```

- [ ] **Step 2: 运行测试确认 recorder 能力缺失**

Run: `mvn -q "-Dtest=TrajectoryRecorderTest,TrajectoryReplayTest,TrajectoryBatchExportTest,TrajectoryStructuredLoggerTest" test`

Expected: FAIL，缺少数据库策略、回放或批量 JSONL。

- [ ] **Step 3: 实现追加事件、终态一次落库和可选 JSONL**

运行时 recorder 按 `seq` 追加内存事件；终态把脱敏数组一次写入 `trajectory_json`。JSONL 仅在 `ai.agent.graph.trajectory.jsonl-enabled=true` 时追加到配置路径；写入失败记录结构化告警，但不得泄露原文或改变已经产生的业务结果。相同 prompt 配置的 `systemPromptHash` 必须稳定。

- [ ] **Step 4: 实现独立批量 runner 与回放格式**

`TrajectoryBatchRunner` 置于 `@Profile("trajectory-batch")`，从配置的输入 JSONL 逐行读取场景请求，调用与生产相同的 `AgentGraphExecutionService`，向输出 JSONL 写一行 `scenario/messages/outputs/decisions/final_output/orchestration`；默认 profile 不创建该 runner。人读日志每行包含 `seq/turn/llmCallIndex/event/agent/decision/outputKey/tool/duration/tokens/degraded`；批量导出每个运行一行 JSON，包含 graphId、角色、服务端请求摘要、decisions、事件、终态、deliveryHash，至少支持一次导出 3 个独立场景。不得包含完整 prompt、JWT、手机号、SQL、密码或真实 API key。

`TrajectoryStructuredLogger` 输出 `ai_agent_llm requestId=... runId=... graphId=... agent=... model=... llmCallIndex=... inTokens=... outTokens=... durationMs=...`，工具继续沿用 `ai_agent_tool` 前缀；日志字段只来自 recorder 的脱敏元数据。

- [ ] **Step 5: 验证轨迹完整性和脱敏**

Run: `mvn -q "-Dtest=TrajectoryRecorderTest,TrajectoryReplayTest,TrajectoryBatchExportTest" test`

Expected: PASS；route/model/tool/guardrail/finalize 字段齐全，正常 decisions 以 FINISH 结尾，JSONL 默认无文件副作用，结构化日志不含 prompt 或工具参数原文。

- [ ] **Step 6: 提交轨迹设施**

```powershell
git add springboot/src/main/java/com/jiakao/ydt/agent/graph/trajectory springboot/src/test/java/com/jiakao/ydt/agent/graph/TrajectoryRecorderTest.java springboot/src/test/java/com/jiakao/ydt/agent/graph/TrajectoryReplayTest.java springboot/src/test/java/com/jiakao/ydt/agent/graph/TrajectoryBatchExportTest.java springboot/src/test/java/com/jiakao/ydt/agent/graph/TrajectoryStructuredLoggerTest.java
git diff --cached --check
git commit -m "feat(agent): record replay and export graph trajectories"
```

### Task 14: 完成 M4 README、占位图验收和后端回归

**Files:**
- Create: `docs/agent-supervisor-graph-readme.md`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/graph/PlaceholderGraphAcceptanceTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/graph/AgentGraphTopologyTest.java`

- [ ] **Step 1: 写 README 五节和占位全轨迹失败测试**

测试读取 README 并断言标题恰好覆盖：`如何新增一个角色/专家`、`如何开关轨迹落盘`、`三条护栏在哪配`、`placeholder 与其他栈实现对应关系表`、`上下文策略说明`。占位图测试断言真实 stub 序列覆盖 `route -> model -> tool -> model -> route -> model(author) -> FINISH -> finalize -> formatter`，生产 registry 不含 placeholder。

- [ ] **Step 2: 运行测试确认文档/验收缺失**

Run: `mvn -q "-Dtest=PlaceholderGraphAcceptanceTest,AgentGraphTopologyTest" test`

Expected: FAIL，README 或完整轨迹证据不存在。

- [ ] **Step 3: 编写五节可操作 README**

第一节用一个已有工具的新专家演示只改 `agent-graphs.yml`，附命令 `git diff --stat -- springboot/src/main/resources/agent-graphs.yml` 及真实输出；第二节说明 DB 默认开、JSONL 默认关、路径和脱敏；第三节说明 10/24/60000 与 40s/120s；第四节用表格逐行映射本框架、自研最小运行时、LangGraph 的 State、合并、节点、条件路由、透明入口、ReAct、路由 LLM、交付物读取；第五节解释最近 8 条 messages + output key 常驻摘要以及被丢弃内容。

- [ ] **Step 4: 运行占位轨迹、全后端与依赖门槛**

Run:

```powershell
mvn -q "-Dtest=PlaceholderGraphAcceptanceTest,TrajectoryReplayTest,TrajectoryBatchExportTest,NoLegacyOrchestrationOnDegradeTest" test
mvn -o dependency:tree "-Dincludes=io.modelcontextprotocol.sdk:*"
mvn test
```

Expected: M4 定向测试与全量后端测试 PASS；离线依赖树无禁止 MCP artifact；保存占位图脱敏轨迹片段和 `git diff --stat`。

- [ ] **Step 5: 提交 M4 文档和验收**

```powershell
git add docs/agent-supervisor-graph-readme.md springboot/src/test/java/com/jiakao/ydt/agent/graph/PlaceholderGraphAcceptanceTest.java springboot/src/test/java/com/jiakao/ydt/agent/graph/AgentGraphTopologyTest.java
git diff --cached --check
git commit -m "docs(agent): document and accept graph orchestration"
```

## M5：异步 API、有界执行器、恢复与前端交互

### Task 15: 实现 4+8 快速拒绝的异步执行器

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/async/AgentGraphAsyncExecutor.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/graph/model/AgentAsyncSubmission.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/graph/AsyncExecutorCapacityTest.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/graph/AsyncRunRecoveryTest.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/ai/history/AiAgentRunService.java`

- [ ] **Step 1: 写 4 工作 + 8 排队、拒绝无孤儿记录失败测试**

```java
@Test
void admitsFourRunningAndEightQueuedThenRejectsImmediately() {
    List<AgentAsyncSubmission> accepted = submitBlocked(12);
    assertThat(accepted).hasSize(12);
    assertThatThrownBy(this::submitOneMore).isInstanceOf(AgentQueueFullException.class);
    assertThat(runRepository.countByStatus("RUNNING")).isEqualTo(12);
}

@Test
void failedHandoffAfterRunCreationMarksTheRunFailed() {
    executor.failNextExecute();
    assertThatThrownBy(this::submitOne).isInstanceOf(AgentSubmissionException.class);
    assertThat(runRepository.findLast().getStatus()).isEqualTo("FAILED");
}
```

- [ ] **Step 2: 运行测试确认容量准入缺失**

Run: `mvn -q "-Dtest=AsyncExecutorCapacityTest,AsyncRunRecoveryTest" test`

Expected: FAIL，当前无独立异步执行器或队列满产生孤儿 RUNNING。

- [ ] **Step 3: 实现容量令牌、运行记录和提交次序**

使用固定 `ThreadPoolExecutor(4,4,0,SECONDS,new ArrayBlockingQueue<>(8),AbortPolicy)`。以 semaphore/原子准入先占 12 个总容量之一，再创建独立 RUNNING 记录，再 execute；execute 意外失败立即将该记录标 FAILED 并释放容量。队列满在创建记录前快速拒绝。任务 finally 释放容量；每次提交都创建新 run，不合并相同请求。

- [ ] **Step 4: 复用统一服务并使用 120 秒预算**

worker 只调用 `AgentGraphExecutionService.execute(..., ASYNC)`，图/工具/formatter/轨迹逻辑不复制；deadline 为 120000 ms。应用关闭时拒绝新任务，已创建但未执行的任务标 FAILED；详情/list 调用 `recoverStale` 清理超过 expiresAt 的 RUNNING。

- [ ] **Step 5: 验证并发容量、失败恢复和独立记录**

Run: `mvn -q "-Dtest=AsyncExecutorCapacityTest,AsyncRunRecoveryTest,AiAgentRunServiceTest" test`

Expected: PASS；第 13 个立即拒绝且总 RUNNING 仍为 12；重复请求得到不同 runId。

- [ ] **Step 6: 提交异步核心**

```powershell
git add springboot/src/main/java/com/jiakao/ydt/agent/graph/async springboot/src/main/java/com/jiakao/ydt/agent/graph/model/AgentAsyncSubmission.java springboot/src/main/java/com/jiakao/ydt/ai/history/AiAgentRunService.java springboot/src/test/java/com/jiakao/ydt/agent/graph/AsyncExecutorCapacityTest.java springboot/src/test/java/com/jiakao/ydt/agent/graph/AsyncRunRecoveryTest.java
git diff --cached --check
git commit -m "feat(agent): execute async graph runs with bounded capacity"
```

### Task 16: 接入同步兼容响应、两个异步入口与运行详情

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/controller/DrivingAgentController.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/controller/RoleAgentController.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/controller/AiAgentRunController.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/model/DrivingAgentResponse.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/role/model/RoleAgentAnalysisResponse.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/dto/aihistory/AiAgentRunDetail.java`
- Test: `DrivingAgentControllerTest.java`, `RoleAgentControllerTest.java`, `AiAgentRunControllerTest.java`, `RoleAgentContractTest.java`

- [ ] **Step 1: 写四入口和 HTTP 合同失败测试**

断言：旧学生/角色同步 URI 不变；新增 `/api/ai/driving-agent/advice/async` 和 `/api/ai/role-agent/analyses/async`；异步返回 `{runId,status:"RUNNING",graphId}`；同步降级为 HTTP 200 + `R.ok(degradedResult)`；参数、权限、限流和队列满继续是边界错误；详情按 owner/role 过滤并返回 graphId/delivery/orchestration/trajectory。学生运行记录断言 `agentType=STUDENT_DRIVING`、`graphId=student_driving_graph`，并从脱敏 request JSON 读取内部目标 `STUDY_PLAN`；不访问不存在的 `lastRun.analysisType()`。

- [ ] **Step 2: 运行 controller 测试确认 URI/字段缺失**

Run: `mvn -q "-Dtest=DrivingAgentControllerTest,RoleAgentControllerTest,AiAgentRunControllerTest,RoleAgentContractTest" test`

Expected: FAIL，异步 URI 为 404 或字段不存在。

- [ ] **Step 3: 接入 controller 且不破坏旧请求/响应**

同步方法调用 `executeSync`，成功/降级均 `R.ok`；异步方法只规范化请求、做身份/开关/边界校验并调用 `AgentGraphAsyncExecutor.submit`。学生固定图和内部 STUDY_PLAN，角色映射现有三类图。新增字段全部可选，旧构造器委托保留。

- [ ] **Step 4: 扩展最近 RUNNING 查询用于页面恢复**

在现有列表接口支持 `agentType + status=RUNNING + pageSize=1`（或增加等价只读接口），严格使用当前身份 owner/role；不得接受客户端 ownerId。详情过期时先 recoverStale 再返回 FAILED。

- [ ] **Step 5: 验证 API 安全和合同回归**

Run:

```powershell
mvn -q "-Dtest=DrivingAgentControllerTest,RoleAgentControllerTest,AiAgentRunControllerTest,RoleAgentContractTest,RoleAgentEndpointSecurityTest,AiControllerGuardTest" test
```

Expected: PASS；学生只有旧主入口及其 async 入口，`STUDY_PLAN` 不出现在公开角色目录。

- [ ] **Step 6: 提交 API**

```powershell
git add springboot/src/main/java/com/jiakao/ydt/controller/DrivingAgentController.java springboot/src/main/java/com/jiakao/ydt/controller/RoleAgentController.java springboot/src/main/java/com/jiakao/ydt/controller/AiAgentRunController.java springboot/src/main/java/com/jiakao/ydt/agent/model/DrivingAgentResponse.java springboot/src/main/java/com/jiakao/ydt/agent/role/model/RoleAgentAnalysisResponse.java springboot/src/main/java/com/jiakao/ydt/dto/aihistory/AiAgentRunDetail.java springboot/src/test/java/com/jiakao/ydt/agent/DrivingAgentControllerTest.java springboot/src/test/java/com/jiakao/ydt/controller/RoleAgentControllerTest.java springboot/src/test/java/com/jiakao/ydt/ai/history/AiAgentRunControllerTest.java springboot/src/test/java/com/jiakao/ydt/agent/role/RoleAgentContractTest.java
git diff --cached --check
git commit -m "feat(agent): expose graph sync async and run detail APIs"
```

### Task 17: 建立前端单活动任务、轮询与恢复 composable

**Files:**
- Modify: `vue/src/api/ai.js`
- Create: `vue/src/features/agent/useAgentRunSession.js`
- Create: `vue/src/features/agent/useAgentRunSession.test.js`

- [ ] **Step 1: 写同步/异步互斥、轮询和刷新恢复失败测试**

```javascript
it('locks sync and async while one page run is active', async () => {
  const session = useAgentRunSession({ agentType: 'COACH_TEACHING', pollMs: 1000 })
  await session.submitAsync(payload)
  expect(session.isActive.value).toBe(true)
  await expect(session.submitSync(payload)).rejects.toThrow('已有任务执行中')
})

it('restores latest RUNNING and polls to DEGRADED without resubmitting', async () => {
  api.listRuns.mockResolvedValue({ items: [{ id: 9, status: 'RUNNING' }] })
  api.runDetail.mockResolvedValueOnce({ id: 9, status: 'RUNNING' })
    .mockResolvedValueOnce({ id: 9, status: 'DEGRADED', result })
  await session.restore()
  await vi.advanceTimersByTimeAsync(1000)
  expect(api.submitAsync).not.toHaveBeenCalled()
  expect(session.result.value).toEqual(result)
})
```

- [ ] **Step 2: 运行测试确认 composable 缺失**

Run: `npm run test -- useAgentRunSession.test.js`

Expected: FAIL，模块或 API 方法不存在。

- [ ] **Step 3: 增加 API 方法与单页状态机**

`ai.js` 增加 `drivingAgentAdviceAsync`、`roleAgentAnalysisAsync`、复用 `aiAgentRun`、按 `agentType/status/pageSize` 查询最近任务。composable 状态固定为 `activeRunId/mode/status/pollingTimer/result/error`；同步和异步共享 `isActive`；终态仅 `SUCCEEDED/DEGRADED/FAILED`。

- [ ] **Step 4: 实现 1 秒轮询和恢复规则**

异步提交成功立即轮询；网络瞬时错误保留活动状态并安排下一次轮询，不重复 submit；终态停止定时器、展示结果并触发历史刷新；组件卸载只清理 timer，不取消后端。进入页面按 pageKey+agentType 恢复最近 RUNNING。手动重试调用新 submit 并得到新 runId。

- [ ] **Step 5: 验证前端状态机**

Run: `npm run test -- useAgentRunSession.test.js`

Expected: PASS；fake timers 证明间隔 1000ms、终态解锁、瞬时错误不重复提交。

- [ ] **Step 6: 提交状态机**

```powershell
git add vue/src/api/ai.js vue/src/features/agent/useAgentRunSession.js vue/src/features/agent/useAgentRunSession.test.js
git diff --cached --check
git commit -m "feat(web): manage active graph runs and polling"
```

### Task 18: 实现严格安全 Markdown 与轨迹时间线

**Files:**
- Create: `vue/src/features/agent/safeMarkdown.js`
- Create: `vue/src/features/agent/safeMarkdown.test.js`
- Create: `vue/src/components/ai/AgentDelivery.vue`
- Create: `vue/src/components/ai/AgentDelivery.test.js`
- Create: `vue/src/components/ai/AgentTrajectoryTimeline.vue`
- Create: `vue/src/components/ai/AgentTrajectoryTimeline.test.js`

- [ ] **Step 1: 写恶意 Markdown 和折叠时间线失败测试**

```javascript
it.each([
  '<script>alert(1)</script>', '<img src=x onerror=alert(1)>',
  '[x](javascript:alert(1))', '![x](https://evil.example/a.png)',
  '<iframe src="https://evil.example"></iframe>', '[x](http://plain.example)'
])('removes unsafe markdown %s', (source) => {
  expect(renderSafeMarkdown(source)).not.toMatch(/script|onerror|javascript:|<img|iframe|http:\/\//i)
})
```

时间线测试断言默认收起、只展示 route/model/tool/guardrail/finalize 的脱敏元数据、点击后展开、旧结果无 trajectory 显示兼容空态。

- [ ] **Step 2: 运行测试确认渲染器/组件缺失**

Run: `npm run test -- safeMarkdown.test.js AgentDelivery.test.js AgentTrajectoryTimeline.test.js`

Expected: FAIL，模块不存在。

- [ ] **Step 3: 实现无原始 HTML的严格子集 parser**

支持标题、段落、粗体、列表、引用、表格、代码文本和 HTTPS 链接；先 escape 所有 HTML，再对受控 token 生成标签；链接只允许 `https:` 且加 `rel="noopener noreferrer nofollow"`；禁止图片、原始 HTML、事件属性、iframe、外部嵌入和非 HTTPS 链接。组件可使用清洗后的 `v-html`，不得对模型原文直接 `v-html`。

- [ ] **Step 4: 实现可折叠轨迹**

按 seq 排序，事件展示 `turn/agent/decision/tool/outputKey/duration/tokens/degraded`；摘要和 hash 作为 code/text，不能作为 HTML。默认 `<details>` 关闭，空数组显示“该历史任务暂无图轨迹”。

- [ ] **Step 5: 验证安全子集和可访问性**

Run: `npm run test -- safeMarkdown.test.js AgentDelivery.test.js AgentTrajectoryTimeline.test.js`

Expected: PASS；恶意 payload 不出现在 DOM，安全标题/表格/列表/HTTPS 链接正常渲染。

- [ ] **Step 6: 提交安全展示组件**

```powershell
git add vue/src/features/agent/safeMarkdown.js vue/src/features/agent/safeMarkdown.test.js vue/src/components/ai/AgentDelivery.vue vue/src/components/ai/AgentDelivery.test.js vue/src/components/ai/AgentTrajectoryTimeline.vue vue/src/components/ai/AgentTrajectoryTimeline.test.js
git diff --cached --check
git commit -m "feat(web): render safe delivery and graph timeline"
```

### Task 19: 接入学生页和角色 Agent 页

**Files:**
- Modify: `vue/src/components/DrivingAgentPanel.vue`
- Modify: `vue/src/components/ai/RoleAgentWorkspace.vue`
- Modify: `vue/src/components/ai/RoleAgentResult.vue`
- Modify: `vue/src/components/ai/AgentRunHistory.vue`
- Modify/Test: `vue/src/views/student/StudentDriving.vue`, `vue/src/views/student/StudentDriving.test.js`, `vue/src/components/ai/RoleAgentWorkspace.test.js`, `vue/src/components/ai/RoleAgentResult.test.js`, `vue/src/components/ai/AgentRunHistory.test.js`

- [ ] **Step 1: 写页面行为失败测试**

学生和角色页面分别断言：默认主按钮走同步；额外异步按钮走 async；任一活动任务同时禁用两个入口；页面加载恢复最近 RUNNING；终态展示 delivery、旧字段、facts/coverage/sources/orchestration 和折叠轨迹；终态刷新历史；FAILED 不自动重提，手动重试才新建运行；学生表单默认 30 天但后端缺省仍为 90。

- [ ] **Step 2: 运行四个组件测试确认功能缺失**

Run:

```powershell
npm run test -- StudentDriving.test.js RoleAgentWorkspace.test.js RoleAgentResult.test.js AgentRunHistory.test.js
```

Expected: FAIL，找不到 async 按钮、恢复调用、delivery 或 timeline。

- [ ] **Step 3: 接入学生页**

保留科目/窗口/目标表单和同步“生成建议”；新增明确标注的异步入口。两按钮共用 session loading/active；结果同时显示服务端学生统计、短摘要 advice、完整安全 delivery、orchestration 和轨迹；进入时恢复 `STUDENT_DRIVING` 最近 RUNNING。

- [ ] **Step 4: 接入角色页与历史**

保留 catalog、periodDays/focus；默认同步、额外异步；`RoleAgentResult` 先 delivery 再旧结构化字段，随后 facts/coverage/sources/orchestration/timeline；按当前 role + agentType 恢复；历史旧记录缺新字段显示空态。不同页面互不锁定。

- [ ] **Step 5: 验证定向组件和全部 49+ 前端测试文件**

Run:

```powershell
npm run test -- StudentDriving.test.js RoleAgentWorkspace.test.js RoleAgentResult.test.js AgentRunHistory.test.js
npm run test
npm run build
```

Expected: 定向测试 PASS；全量测试至少包含基线 49 个文件/500 个测试且新增测试全部通过；Vite build 成功。

- [ ] **Step 6: 提交页面集成**

```powershell
git add vue/src/components/DrivingAgentPanel.vue vue/src/views/student/StudentDriving.vue vue/src/views/student/StudentDriving.test.js vue/src/components/ai/RoleAgentWorkspace.vue vue/src/components/ai/RoleAgentWorkspace.test.js vue/src/components/ai/RoleAgentResult.vue vue/src/components/ai/RoleAgentResult.test.js vue/src/components/ai/AgentRunHistory.vue vue/src/components/ai/AgentRunHistory.test.js
git diff --cached --check
git commit -m "feat(web): add async graph flows and recoverable results"
```

### Task 20: 全链路离线验收与真实 DashScope 冒烟

**Files:**
- Create: `springboot/src/test/java/com/jiakao/ydt/agent/graph/RealDashScopeGraphAcceptanceTest.java`
- Modify: `.env.example`
- Modify: `docs/agent-supervisor-graph-readme.md`

- [ ] **Step 1: 创建环境变量保护的真实验收测试**

测试使用 `@EnabledIfEnvironmentVariable(named="RUN_REAL_DASHSCOPE_TESTS", matches="true")`，并要求 `DASHSCOPE_API_KEY`。测试断言 Spring 中图链路 ChatModel 唯一、模型名 qwen-plus、provider usage 三类 token 可读、placeholder 完整轨迹、四个角色各一次真实 Scope 冒烟、delivery 安全且事实字段由服务端提供。未设置开关时明确 SKIP，不能偷偷调用外网。

- [ ] **Step 2: 运行默认测试确认真实测试被跳过**

Run: `mvn -q -Dtest=RealDashScopeGraphAcceptanceTest test`

Expected: BUILD SUCCESS，测试 SKIPPED；无网络调用。

- [ ] **Step 3: 文档化真实命令和非敏感配置**

`.env.example` 只保留 `DASHSCOPE_API_KEY=your_dashscope_api_key` 等占位值。README 写入：

```powershell
$env:RUN_REAL_DASHSCOPE_TESTS='true'
$env:DASHSCOPE_API_KEY='<temporary-key>'
mvn -Dtest=RealDashScopeGraphAcceptanceTest test
Remove-Item Env:RUN_REAL_DASHSCOPE_TESTS
Remove-Item Env:DASHSCOPE_API_KEY
```

不得把真实 key、响应全文或敏感事实写入 Git/轨迹。

- [ ] **Step 4: 执行最终离线验收**

Run:

```powershell
Set-Location springboot
mvn clean
mvn -DskipTests compile
mvn -DskipTests package
mvn -o dependency:tree "-Dincludes=io.modelcontextprotocol.sdk:*"
mvn test
Set-Location ..\vue
npm run test
npm run build
npm run test:e2e
```

Expected: 后端 compile/package/test PASS，禁止 MCP artifact 不出现；前端全部测试/build PASS；E2E 记录真实结果，若环境服务未启动只能标为“环境阻塞”，不能伪报通过。默认测试日志无 DashScope 调用。

- [ ] **Step 5: 在凭据可用时单独运行真实验收**

Run: 使用 Step 3 命令。

Expected: 真实测试 PASS，并输出脱敏的模型名、usage 数值、四图终态和事件类型；若用户未提供凭据，保持 SKIPPED 并在交付说明中明确列为人工验收项，不能阻塞离线实现完成。

- [ ] **Step 6: 密钥、占位符、文档和工作树审计**

Run:

```powershell
rg -n -e 'TODO|TBD|implement later|fill in details' springboot/src vue/src docs/agent-supervisor-graph-readme.md
rg -n -e 'sk-[A-Za-z0-9]' -e 'DASHSCOPE_API_KEY=.+' .env.example deploy docs springboot/src vue/src
git diff --check
git diff --cached --name-only | Select-String 'node_modules'   # 期望无输出；node_modules 已被 Git 追踪，不能用 .gitignore 兜底
git status --short
git diff --stat -- docs springboot database
```

Expected: 无实现占位符；密钥扫描结果仅作报告：允许报告现有 `application.yml` 本地真实 key、`sk-...` 或已注入的 `DASHSCOPE_API_KEY`，但不得将其写入新文件或提交；`.env.example` 和新增示例仍必须是占位值。diff check 无错误；`vue/node_modules/**` 不在暂存区。注意 `vue/node_modules` 是**已追踪文件**（`git ls-files` 约 14147 个），`.gitignore` 对它无效，因此审计与阶段证据一律使用限定路径的 `git diff --stat -- docs springboot database`，不要跑全仓 `git diff --stat`。

- [ ] **Step 7: 提交验收资产**

```powershell
git add springboot/src/test/java/com/jiakao/ydt/agent/graph/RealDashScopeGraphAcceptanceTest.java .env.example docs/agent-supervisor-graph-readme.md
git diff --cached --check
git commit -m "test(agent): add offline and real graph acceptance gates"
```

## 2. 验收矩阵：设计不变量到任务

| 不变量/需求 | 实施任务 | 必须通过的证据 |
| --- | --- | --- |
| I0 正常路径每个决策由唯一 qwen-plus 参与 | 2, 5, 7, 8, 10, 20 | `ChatModelAvailabilityTest`, `LlmParticipationTest`, 真实 usage 验收 |
| I1 Supervisor 只路由，不持有工具/输出 | 3, 5, 7 | `RoleCardConfigTest`, `SupervisorRoutingContractTest` |
| I2 循环来自图边，已有工具的新专家只改 YAML | 3, 4, 7, 14 | `AgentGraphTopologyTest` + README 的 YAML-only diff |
| I3 messages Append、output Replace、子图只回最后消息 | 4, 7 | `StateMergeContractTest`, `ExpertInstructionInjectionTest`, `ContextWindowBudgetTest` |
| I4 delivery 只来自 final author，锁定且护栏明确降级 | 9, 10, 11 | `FinalAuthorLockoutTest`, `GuardrailTest`, verifier 测试 |
| I5 Scope/白名单/脱敏轨迹/客户端不可控 | 6, 8, 12, 13, 16, 18 | Scope、tool、trajectory、controller、Markdown 测试 |
| 同步兼容 + 两个异步入口 | 11, 15, 16 | 四类 controller 合同测试 |
| 4 工作 + 8 排队 + 快速拒绝 | 15 | `AsyncExecutorCapacityTest`，第 13 个无孤儿 RUNNING |
| DB 默认轨迹、JSONL 默认关闭 | 2, 12, 13 | properties 与 recorder 测试 |
| 页面默认同步、异步入口、单活动任务、恢复 | 17, 19 | composable 和四组件测试 |
| 安全 Markdown 与折叠时间线 | 18, 19 | 恶意 payload 与组件测试 |
| M4 原始验收不被 M5 替代 | 13, 14 完成后才执行 15–20 | M4 独立全量 Maven 门槛与提交 |

## 3. 框架 API 证据清单

实施者必须在 M1/M2 记录本地 RC2 sources 的实际行号；当前已核对的签名如下，版本变化时以本地 sources 为准并更新实现记录：

| Sources 文件 | 已核对 API |
| --- | --- |
| `graph-core/StateGraph.java` | 构造器、`addNode`、`addEdge`、`addConditionalEdges`、`compile` |
| `graph-core/KeyStrategyFactoryBuilder.java` | `addStrategy`、`defaultStrategy`、`build` |
| `agent-framework/Builder.java` | `name`、`model`、`tools`、`instruction`、`systemPrompt`、`outputKey`、`includeContents`、`returnReasoningContents`、`build` |
| `agent-framework/ReactAgent.java` | 子图构建、父子 messages 传递和末消息过滤 |
| `agent-framework/AgentLlmNode.java` | instruction 渲染跳过 `messages`/List、outputKey 同时写 messages |
| `agent-framework/TransparentNode.java` | 无模型调用的透明节点 |
| `dashscope/DashScopeChatModel.java` | qwen-plus delegate 与 usage 返回 |

例外：`spring-ai-alibaba-starter-dashscope:1.1.0.0-RC2` 本地只有 jar、pom 和 `-sources.jar.lastUpdated`，没有 sources jar。对 starter 暴露的调用点必须用 `javap -p -classpath <jar>`、最小 compilation test，或从 `spring-ai-alibaba-autoconfigure-dashscope` sources 读取自动配置条件（不得猜测签名），并把真实输出保存到 M1 实施记录。

不得在计划执行中使用未从这些 sources 或编译器验证的方法名；发现签名偏差时，先添加一个最小 compilation test，再调整调用。

## 4. 最终交付检查

- 四张生产图和测试专用 placeholder 均有可复现拓扑证据。
- 旧学生同步接口、角色同步接口、两个异步接口、统一详情接口全部有 MockMvc 合同。
- 成功和 `DEGRADED` 同步结果为 HTTP 200；边界错误仍按现有错误合同返回。
- 六个旧编排类在正常路径和所有降级路径调用数为 0，且有退役标记。
- 完整 delivery 不截断，事实字段由服务端填充，formatter 只写叙事字段且只调用一次。
- DB 轨迹默认开启、JSONL 默认关闭，历史兼容读取 `tool_trace_json`。
- 前端默认同步、异步轮询 1 秒、页面单活动任务、刷新恢复、严格安全 Markdown 和折叠时间线全部覆盖。
- 全量后端、前端、构建、依赖树、密钥扫描和 diff check 有真实输出；真实 DashScope 测试单独执行或明确记录为凭据受限的人工验收项。

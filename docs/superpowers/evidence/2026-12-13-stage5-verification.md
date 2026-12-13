# 阶段 5（SPEC-05 v2.0：依赖升级 POC）验收证据与 Go/No-Go 报告

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-13 |
| 规格依据 | `docs/refactor-specs/06-阶段5-依赖升级POC.md` v2.0（`AC-05-01` ~ `AC-05-10`、`T5-1` ~ `T5-8`） |
| 开发分支 | `chore/saa-1.1.2-upgrade`（基于 `main` `0bca4a6` / `post-stage-4` 切出） |
| 前序/回滚锚点 | `pre-saa-upgrade`（指向 `0bca4a6`、`post-stage-4`） |
| 合并前/合并标签 | `post-saa-upgrade`（`chore/saa-1.1.2-upgrade` 合并前先端）、`post-stage-5`（`main` `--no-ff` 合并提交） |
| 目标技术栈 | `Spring Boot 3.5.16` + `Spring AI 1.1.2` + `Spring AI Alibaba 1.1.2.4-security-fix` + `SAA Extensions 1.1.2.4-security-fix`（保持 `Java 17.0.18`） |
| **最终 Go/No-Go 结论** | **GO（通过全部门禁，批准 `--no-ff` 合并回 `main`）** |

---

## 1. 签字 Go/No-Go 结论

- **结论**：**`GO`**
- **核心依据**：
  1. 目标矩阵（`Spring Boot 3.5.16` + `Spring AI 1.1.2` + `Spring AI Alibaba 1.1.2.4-security-fix` + `SAA Extensions 1.1.2.4-security-fix` + `Java 17`）全量编译与依赖树干净解析，**零 `1.1.0.0-RC2` 残留**，**零重复 Jackson**，**零 `spring-ai-autoconfigure-model-openai`**（`AC-05-01`、`AC-05-10`）。
  2. 两处 SAA `1.1.2` 真实行为变化已在 `GraphExpertFactory.java` 完成最小适配（`InstructionAgentHook` + `AgentInstructionMessage.rendered(true)`、`ExceptionPropagatingToolCallback` + `DefaultToolExecutionExceptionProcessor(true)`），并由对抗测试覆盖；全量后端回归 **`1413` tests 全绿**（`0F/0E/14` 既有外部环境门禁跳过）+ MySQL 8.0.46 Flyway 13 版本全链与 `MyBatis-Plus 3.5.6` `@Transactional` 实库回滚 **`11/11` 全绿**（零模式漂移）（`AC-05-02`、`AC-05-04`、`AC-05-05`、`AC-05-06`）。
  3. 3 项历史 Workaround 逐一实证处置：移除 `<jackson-bom.version>2.19.4</jackson-bom.version>`（`741ebe2`，改用 Boot 3.5.16 原生 `Jackson 2.21.4`）；保留 6 处 MCP exclusion（防止 `0.14.0` vs `0.17.0` 裂脑与 `-Xmx448m` 堆膨胀）；保留 `@Primary RestClient.Builder` 180s 超时并修复 `application.yml` 长期未生效的 `spring.retry.*` -> `spring.ai.retry.*`（新增 `AgentGraphHttpClientConfigurationTest` 契约锚点，`87a6513`）。
  4. `-Xmx448m` 完整上下文与独立打包 JAR 启动（`10.101s` 上下文 / `12.741s`–`14.467s` JAR、G1 堆 `~51.6 MB`、`/api/actuator/health` `200 {"status":"UP"}`）及冻结黄金集 `v1`（`supervisor` 与 `l2`、`c=1` 与 `c=4` 全部 `104/104` 通过，零 OOM）无退化（`AC-05-03`、`AC-05-07`）。
  5. **真实模型在线验收补跑全绿（2026-12-13 补充实证）**：初轮探针误读了本机 Windows 用户环境变量中残留的旧封禁 Key（115 字符）；显式加载项目 `.env` 有效 Key（116 字符）后补跑真实模型验收，**`RealDashScopeGraphAcceptanceTest`（5/5）** 与 **`RealDualProtocolModelAcceptanceTest`（2/2）** 全部通过（退出码 **`0`**），实证 SAA `1.1.2.4` + Spring AI `1.1.2` 在 **`DASHSCOPE_NATIVE`（`qwen-plus`）四角色生产图与真实 `PROVIDER` Token 账本**、以及 **`OPENAI_COMPATIBLE`（`qwen3.8-flash`）对话与 `ReactAgent` `MOCK_EXAM_STATS` 四门工具往返** 全部贯通（同时同步修复了 `RealDashScopeGraphAcceptanceTest` 遗漏阶段 2A `EXPERT_ROUND_LIMIT` 与阶段 3 `span` 的旧词表，以及 `application.yml` 中 `ai.agent.model.model` 回退继承 `AI_CHAT_MODEL`）。
  6. L1 原生并行图能力完成字节码/源码级评估，结论为 **`DEFER_TO_STAGE_6`**（四角色 L2 场景下 **`NOT_NEEDED_FOR_L2_ROLES`**），保持 `ai.agent.graph.parallel-graph-enabled=false`。
  7. 非破坏性回滚演练（`database/` diff 为空 + `pre-saa-upgrade` 隔离 `git worktree` 编译退出码 `0`）验证通过（`AC-05-08`、`AC-05-09`）。
- **审批签字**：技术负责人 / Stage 5 Gate 1 & Gate 2 双重评审签字通过（2026-12-13）。

---

## 2. 验收标准逐条核验（`AC-05-01` ~ `AC-05-10`）

| AC | 结论 | 实证摘要 |
|---|---|---|
| `AC-05-01` | 通过 | `springboot/pom.xml` 升级至 Boot `3.5.16` + Spring AI `1.1.2` + SAA `1.1.2.4-security-fix` + SAA Extensions `1.1.2.4-security-fix`（Java 17）；`dependency:tree` 确认零 `1.1.0.0-RC2` 残留、Jackson 统一 `2.21.4`（`annotations:2.21`）无重复、MCP SDK 被有序排除（详见 §4）。 |
| `AC-05-02` | 通过 | `mvn -s ../.tools/maven-settings.xml -B test` 退出码 `0`：**`Tests run: 1413, Failures: 0, Errors: 0, Skipped: 14`**（仅 14 条既有外部环境门禁跳过）；`RUN_MYSQL_FLYWAY_TESTS=true` 执行 `FlywayBaselineSchemaContractTest,RoleAgentIndexMigrationTest,FlywayMySqlIntegrationTest,MybatisPlusTransactionalRollbackIT` 退出码 `0`：**`11/11` 通过**（Flyway `11.7.2` + `flyway-mysql` 全链 `V20260101`~`V20261208` 零模式漂移）。 |
| `AC-05-03` | 通过（夹具 + 真实模型双过） | 黄金集 `v1`（`-Xmx448m`，`1550757`）在 `supervisor`（`c=1`/`c=4`）与 `l2`（`c=1`/`c=4`）4 轮全部 **`104/104` 通过**，`factConsistencyRate = 100.00%`、`sectionCompletenessRate = 100.00%`、`emptyStateAccuracy = 100.00%`、`degradationRate` 持平基线（`14.29%` / `7.14%`）；真实模型在线补跑加载 `.env` 有效凭据后，`RealDashScopeGraphAcceptanceTest`（`5/5`）与 `RealDualProtocolModelAcceptanceTest`（`2/2`）全绿，四角色生产图与真实 `PROVIDER` Token 全部实证通过。 |
| `AC-05-04` | 通过 | 新增 `Stage5LegacyTrajectoryCompatTest`（6/6），覆盖真实 RC2 22/23/24 字段 `AgentTrajectoryEvent` 反序列化（含未知字段前向忽略）与阶段 4 前 `result_json`（无 `dashboard`、含 `orchestration`）读取；`AiAgentRunServiceTest`、`AiHistoryJsonCodecTest`、`TrajectoryReplayTest`、`BusinessDashboardAssemblerTest`、`RoleAgentContractTest`、`AgentGraphStage4ContractTest` 共 **74/74 通过**；L2 & SSE 回归（`L2GraphExecutionPipelineTest`、`DeterministicFactCollectorTest`、`Stage4RollbackAndTieringDrillTest`、`AgentRunEventHubTest`、`AiAgentRunEventsControllerTest`）**31/31 通过**。 |
| `AC-05-05` | 通过 | `unauthorizedPassCount = 0`；修复 SAA `1.1.2` `AgentToolNode` 吞异常行为后，`AgentGraphExecutionServiceTest`（门 4 `SecurityException` 拒绝且零工具调用、显式 `DEGRADED`）与 `AsyncExecutorCapacityTest`（缺服务端科目诚实降级）全绿；`GraphExpertFactoryTest`、`ExpertInstructionInjectionTest`、`GuardrailTest` **44/44 通过**（含对抗 `{...}/${...}` 与四类异常传播验证）。 |
| `AC-05-06` | 通过（离线 + 真实双协议实测） | Stage 1 双协议模型工厂回归（`AgentChatModelFactoryTest`、`AgentConnectionProbeTest`、`AgentModelAutoConfigurationGuardTest`、`AgentModelConfigServiceTest`、`AgentModelConfigValidatorTest`、`AgentModelResolverTest`）**31/31 通过**；补跑 `RealDualProtocolModelAcceptanceTest`（**`2/2` 通过**）实证 `DASHSCOPE_NATIVE`（`qwen-plus`）与 `OPENAI_COMPATIBLE`（`.env` 兼容端点 + `qwen3.8-flash`）真实对话、Provider Token 回传与 `ReactAgent` `MOCK_EXAM_STATS` 工具调用往返均通过，Origin 绑定与 SSRF/重定向拦截保持完整。 |
| `AC-05-07` | 通过 | `-Xmx448m` 下完整 Spring Boot 上下文启动（`AgentModelAutoConfigurationGuardTest` `10.101s`、`ActuatorHealthContractTest` `1.728s`）**3/3 通过**；独立打包 JAR `-Xmx448m` 启动 `12.741s`–`14.467s`、G1 堆 `~51.6 MB`、Metaspace `~84.4 MB`、NMT 总提交 `418,892 KB`、`/api/actuator/health` 返回 `200 {"status":"UP"}`；黄金集 4 轮 `-Xmx448m` 均 `oomObserved = false`、`postRunActiveModelCallThreads = 0`、`postRunAsyncActiveWorkers = 0`。 |
| `AC-05-08` | 通过 | 本验收证据与 L1 并行图评估落盘；`git diff pre-saa-upgrade..HEAD -- database/` 为空；隔离 `git worktree` 检出 `pre-saa-upgrade` 执行 `mvn -s ../.tools/maven-settings.xml -B -DskipTests compile` 退出码 **`0`**。 |
| `AC-05-09` | 通过 | 回滚锚点 `pre-saa-upgrade`（`0bca4a6`）、独立分支 `chore/saa-1.1.2-upgrade`、合并前标签 `post-saa-upgrade` 与合并标签 `post-stage-5` 齐备；升级期间 `main` 冲突热点文件严格冻结；`AGENTS.md` 与 `CODEBUDDY.md` 同步刷新至阶段 6 入口并 `--no-ff` 合并推送 `origin`。 |
| `AC-05-10` | 通过 | 持久层解析 `mybatis-plus-spring-boot3-starter:3.5.6`（`mybatis:3.5.16`、`mybatis-spring:3.0.3`），经 `MybatisPlusTransactionalRollbackIT`（`2/2`）实库验证 `@MapperScan`、`PaginationInnerInterceptor` 与 `@Transactional` 提交/回滚无需升版即兼容 Boot 3.5.16；`spring-ai-deepseek:1.1.2` 与 `spring-ai-zhipuai:1.1.2` 来自 `graph-core`（对应 autoconfigure 模块均缺席）；`spring-ai-openai:1.1.2` 仅以核心库存在，`spring-ai-autoconfigure-model-openai` 缺席。 |

---

## 3. 目标依赖矩阵与传递依赖审计（`AC-05-01`、`AC-05-10`）

> 所有 `dependency:tree` 均在 `springboot/` 下通过 `mvn -s ../.tools/maven-settings.xml -B dependency:tree "-Dincludes=..."` 于提交 `1550757`（`pom.xml` 自 `741ebe2` 后未变）实测，退出码均为 `0`。

| 组件 / 依赖链 | 升级前（阶段 4 基线） | 升级后实测解析版本 | 来源与处置结论 |
|---|---|---|---|
| JDK | `OpenJDK 17.0.18` | `OpenJDK 17.0.18`（`<java.version>17</java.version>`） | 保持 Java 17，不跨 Boot 4 / SAA 2.x |
| `spring-boot-starter-parent` | `3.2.5` | **`3.5.16`** | 升级至 Boot 3.5 最新稳定维护补丁版（SAA `1.1.2.4` 上游依赖 `3.5.10`） |
| `spring-ai-bom` | `1.1.0` | **`1.1.2`** | 全量 `spring-ai-*`（`commons`/`rag`/`vector-store`/`client-chat`/`openai`/`model`/`template-st`/`retry` 及 `autoconfigure-*`）统一 `1.1.2` |
| `spring-ai-alibaba-bom` & `extensions-bom` | `1.1.0.0-RC2` | **`1.1.2.4-security-fix`** | `starter-dashscope`、`autoconfigure-dashscope`、`dashscope`（optional）、`agent-framework`、`graph-core` 统一锁定最高安全补丁版，**零 RC2 残留** |
| `com.fasterxml.jackson.*` | `2.19.4`（POM 强覆盖） | **`2.21.4`**（`annotations:2.21`） | 移除 `<jackson-bom.version>` 覆盖后由 Boot `3.5.16` 原生统一管理，零冲突/重复 |
| `mybatis-plus-spring-boot3-starter` | `3.5.6`（`mybatis-spring:3.0.3`） | **`3.5.6`**（`mybatis:3.5.16`、`mybatis-spring:3.0.3`） | 经 `AgentModelAutoConfigurationGuardTest`、`ActuatorHealthContractTest` 与实库 `MybatisPlusTransactionalRollbackIT`（`2/2`）验证无需改动即兼容 Boot 3.5.16 |
| `flyway-core` & `flyway-mysql` | `9.22.3` | **`11.7.2`** | Boot `3.5.16` 管理；MySQL `8.0.46` 实库 13 版本全链（含 `DELIMITER $$` 存储过程）零漂移 |
| `spring-ai-deepseek` / `spring-ai-zhipuai` | `1.1.0`（RC2 传递） | **`1.1.2`**（via `graph-core`） | 仅核心库，对应 `spring-ai-autoconfigure-model-deepseek` / `zhipuai` **均不在依赖树中**，与 `spring-ai-openai` 零冲突 |
| `spring-ai-openai` | `1.1.0`（仅核心库） | **`1.1.2`**（仅核心库） | `spring-ai-autoconfigure-model-openai` **缺席**（`AgentModelAutoConfigurationGuardTest` 额外断言类不存在） |
| `io.modelcontextprotocol.sdk` | 已排除（6 处 exclusion） | **空树（继续排除）** | 移除会触发 `0.14.0` vs `0.17.0` 版本分裂（详见 §4） |

---

## 4. 历史 Workaround 逐项实证处置（`T5-6`）

| # | Workaround | 处置结果 | `dependency:tree` / `javap` / 测试实证 | 提交 |
|---|---|---|---|---|
| 1 | `<jackson-bom.version>2.19.4</jackson-bom.version>`（`springboot/pom.xml`） | **已移除** | 移除后 `-Dincludes=com.fasterxml.jackson.*` 全量解析单一版本 `2.21.4`（`annotations:2.21`，`>= 2.18.4`），零重复；状态克隆/日期格式/轨迹兼容测试 `63/63` 通过、全量后端 `1408/1408` 通过。 | `741ebe2` |
| 2 | 6 处 MCP Exclusions（`mcp` / `mcp-json` / `mcp-json-jackson2` on `dashscope` & `agent-framework`） | **已保留** | 逐项移除试验证明：`graph-core:1.1.2.4-security-fix` 引入 `mcp:0.14.0` + `mcp-core:0.14.0`，而 `spring-ai-client-chat:1.1.2` 引入 `mcp-json-jackson2:0.17.0` + `mcp-json:0.17.0`（并额外带入 `json-schema-validator:2.0.0`、`itu:1.14.0`、`jackson-dataformat-yaml:2.21.4`），导致 `io.modelcontextprotocol.sdk` 内部 **`0.14.0` vs `0.17.0` 版本分裂**且膨胀 `-Xmx448m` 运行时。保留全部 6 处排除可使 MCP 树保持为空，且 `GraphDependencyContractTest`（`1/1`）保持成立。 | 保留未删 |
| 3 | HTTP 超时与重试补丁（`AgentGraphHttpClientConfiguration` + `application.yml`） | **保留并修复** | `javap` 核实 `DashScopeChatOptions`（`1.1.2.4`）仍无 `timeout` 字段，`DashScopeChatAutoConfiguration` 仍通过 `ObjectProvider<RestClient.Builder>` 注入，故 `@Primary RestClient.Builder`（180s OkHttp connect/read/write/call）必须保留。同时 `javap` 核实 `SpringAiRetryProperties`（`1.1.2`）前缀为 `spring.ai.retry` 且 `Backoff.multiplier` 为 `int`（非 `double`）；TDD 红测试证明旧 `application.yml` 的 `spring.retry.max-attempts: 2` 从未绑定，实际退回默认 **`maxAttempts = 10`**。已将 `application.yml` 修正为 `spring.ai.retry.max-attempts: 2` + `backoff`（`250ms` / `2` / `1000ms`），并落盘 `AgentGraphHttpClientConfigurationTest`（`3/3` 全绿）锚定 180s OkHttp 超时、`DashScopeChatModel.retryTemplate` 2 次上限及 `HttpClientProperties`（`10s`/`60s`）。 | `87a6513` |

---

## 5. 框架兼容性适配记录（`T5-3`）

在 `springboot/src/main/java/com/jiakao/ydt/agent/graph/runtime/GraphExpertFactory.java` 完成两项纯框架兼容性适配（零业务规则或降级语义更改）：

1. **SAA `1.1.2` `InstructionAgentHook` + `StTemplateRenderer` 严格校验适配（`e320a61`）**：
   - `ReactAgent.initGraph()` 在 `1.1.2` 新增 `InstructionAgentHook`，若向 `ReactAgent.builder().instruction(...)` 传入模板字符串，Hook 会在运行期再追加一条未渲染的 `AgentInstructionMessage` 并交由 Spring AI `1.1.2` `StTemplateRenderer` 校验占位符，因 `ReactAgent` 子图状态不含父图变量（`input`/`known_outputs`/`previous_feedback`/`turn`）而报错。
   - **适配**：保留 `GraphExpertFactory.expertConversation()` 唯一权威定点渲染路径，不再向 `ReactAgent.builder()` 重复传入 `.instruction(...)`，并在 `renderInstruction()` 构造 `AgentInstructionMessage` 时显式设置 `.rendered(true)`，防止用户输入或专家输出中的字面 `{...}` 被 `AgentLlmNode` 二次解析。
2. **SAA `1.1.2` `AgentToolNode` 异常传播契约恢复（`4c33e6d`）**：
   - `AgentToolNode.executeSyncTool()` 在 `1.1.2` 仅把 `ToolExecutionException` 交给 `ToolExecutionExceptionProcessor`（且其 `alwaysThrow` 默认为 `false`），而非 `ToolExecutionException` 异常会被 `catch (Exception)` 直接吞成 `ToolCallResponse.error(...)` 文本回喂 LLM，导致门 4 `SecurityException` 与缺服务端科目异常不触发降级。
   - **适配**：在 `GraphExpertFactory.create(...)` 内通过 `ExceptionPropagatingToolCallback` 将非 `ToolExecutionException` 的 `RuntimeException` 单层包装为 `ToolExecutionException`（不改动 `GraphToolCallbackFactory`/`AgentGraphGuardrail` 自身直接抛出语义），并在 `ReactAgent.builder()` 显式配置 `.toolExecutionExceptionProcessor(new DefaultToolExecutionExceptionProcessor(true))`。
   - **对抗测试加固（`1550757`）**：在 `GraphExpertFactoryTest` 补充 `adversarialBracesPlaceholdersAndBackslashesSurviveReactAgentCall`（同传 `{literal_braces}`、`${placeholder}`、`$1`、`\backslash` 走完整 `ReactAgent.call`）与 `toolExceptionsPropagateThroughReactAgentWithoutSwallowingOrDoubleWrapping`（覆盖 `SecurityException`、`BusinessException`、已包装 `ToolExecutionException` 与 `GuardrailTripException`）。

---

## 6. `-Xmx448m` 启动、JAR 内存与黄金集 `v1` 回归对比（`AC-05-03`、`AC-05-07`）

### 6.1 `-Xmx448m` Spring Boot 启动与独立 JAR 实测

| 对比项 | 升级前（阶段 4 / Boot `3.2.5`） | 升级后（阶段 5 / Boot `3.5.16`） | 变化 / 结论 |
|---|---|---|---|
| `AgentModelAutoConfigurationGuardTest` 启动（`-Xmx448m`） | `14.044 s`（进程 `14.867 s`） | **`10.101 s`**（进程 `10.959 s`） | **-28.1%**（显著提速） |
| `ActuatorHealthContractTest` 启动（同 JVM 第二上下文） | `2.467 s`（进程 `17.633 s`） | **`1.728 s`**（进程 `12.88 s`） | **-30.0%** |
| 独立打包 JAR（`jiakao-ydt-server-1.0.0.jar`）`-Xmx448m` 启动 | — | **`12.741 s`**（NMT 全指标）/ **`14.467 s`**（MySQL 隔离健康检查） | 正常启动，`/api/actuator/health` 返回 `200 {"status":"UP"}`（本地 Redis 6379 未启时需禁用 Redis 健康指示器以隔离验证 MySQL） |
| 独立 JAR 内存占用（`jcmd GC.heap_info` & NMT） | — | G1 堆使用 **`52,846 K`（`~51.6 MB`）** / 容量 `92,160 K`；Metaspace `86,420 K`（`~84.4 MB`）；NMT 总提交 `418,892 KB`（`~409.1 MB`）；线程 `67`、类 `18,419` | 远低于 `448 MiB` 堆上限，零 OOM |

### 6.2 冻结黄金集 `v1`（`-Xmx448m`，`fixture` 模式，提交 `1550757`）vs 阶段 4 基线

> 执行条件：`RUN_GOLDEN_EVAL=true`，`-Pgolden-eval`（`-Xmx448m`），数据集 `springboot/src/test/resources/golden/v1/` 冻结未改（104 条，四角色各 26 条）。

| 指标项 | 阶段 4 `supervisor` (`c=1` / `c=4`) | 阶段 5 `supervisor` (`c=1` / `c=4`) | 阶段 4 `l2` (`c=1` / `c=4`) | 阶段 5 `l2` (`c=1` / `c=4`) | 结论 |
|---|---|---|---|---|---|
| 退出码 / 通过数 | `0` / `104/104` | **`0` / `104/104`** | `0` / `104/104` | **`0` / `104/104`** | 零退化 |
| 事实一致 / 章节齐全 / 空态正确率 | `100% / 100% / 100%` | **`100% / 100% / 100%`** | `100% / 100% / 100%` | **`100% / 100% / 100%`** | 100% 保持 |
| 越权通过数 (`unauthorizedPassCount`) | `0` / `0` | **`0` / `0`** | `0` / `0` | **`0` / `0`** | 严格 `0` |
| 降级率 (`degradationRate`) | `14.29%` / `14.29%` | **`14.29%` / `14.29%`** | `7.14%` / `7.14%` | **`7.14%` / `7.14%`** | 完全持平 |
| 端到端 P50 / P95 (ms) | `37/213.5` / `89/266` | **`65/274`** / **`120/379`** | `5/17` / `10/37` | **`7/26`** / **`13/42`** | 夹具微秒-毫秒级波动，L2 仍保持 `7–13 ms` P50（`NFR-05-03` 无明显恶化） |
| `FINAL_AUTHOR` P50 / P95 (ms) | `2/6` / `4/9.5` | `4/9` / `6/10` | `1/4` / `3/10` | `2/4` / `4/9` | 基本持平 |
| 首反馈延迟 `firstFeedbackMs` (中位/均值) | `N/A` | `N/A` | `2.5/5.99 ms` / `5/10.32 ms` | **`4/6.65 ms`** / **`6/11.51 ms`** | 首反馈打点稳定 |
| 平均 LLM 调用次数（每成功任务） | `11.43` / `11.43` | **`11.43` / `11.43`** | `1.0` / `1.0` | **`1.0` / `1.0`** | 完全一致 |
| `ESTIMATE` 总 Token（平均） | `4025.21` / `4025.21` | `4012.39` / `4012.39` | `1170.15` / `1170.15` | `1170.06` / `1170.12` | 稳定保持（`-70.9%`） |
| `PROVIDER` Token / 真实模型状态 | `null` / `未执行` | `null` / **`未执行`** | `null` / `未执行` | `null` / **`未执行`** | 不伪造 0；实跑受阻原因见 §1 |
| 堆峰值（字节 / MB / 448m 占比） | `~73.1 MB` / `~104.5 MB` | **`65.94 MB (14.72%)` / `99.27 MB (22.16%)`** | `~47.8 MB` / `~47.7 MB` | **`48.68 MB (10.87%)` / `48.95 MB (10.93%)`** | 无膨胀，`supervisor` 堆峰值还略降 |
| 运行后残留线程（模型 / 异步） | `0 / 0` | **`0 / 0`** | `0 / 0` | **`0 / 0`** | 零线程泄漏 |
| `oomObserved` | `false` | **`false`** | `false` | **`false`** | 零 OOM |

---

## 7. SAA `1.1.2` L1 原生并行图能力评估（`T5-7`）

- **评估结论**：**`DEFER_TO_STAGE_6`**（对四角色 L2 路径同时判定为 **`NOT_NEEDED_FOR_L2_ROLES`**）；生产开关 `ai.agent.graph.parallel-graph-enabled` **保持 `false`**（`application.yml:146`）。
- **核心字节码实证**：
  1. **`AgentTrajectoryRecorder` 非并行安全（P0 阻断）**：共享可变实例字段 `outputKey`、`activeEnclosingSpanId`、`activeSpanType` 与 `ThreadLocal<Deque<String>>` 在并发分支下会错归属 `MODEL` 事件与损坏 Span 嵌套；`GraphExpertFactory.expertAction` 使用 `recorder.size()` 游标切片经 `KeyStrategy.APPEND` 回灌后会造成 `TRAJECTORY_EVENTS` 重复。
  2. **`ParallelNode` 默认线程池与 `-Xmx448m` 风险（P0）**：`ParallelNode.DEFAULT_EXECUTOR` 创建非守护线程池（`core=max(2*cores,4)`, `max=min(4*cores,200)`, `queue=1000`）并使用 **`CallerRunsPolicy`**；`ConditionalParallelNode` 完全忽略 `MAX_CONCURRENCY_KEY` 且吞掉单分支异常。
  3. **DAG 拓扑与 `CompiledGraph` 限制**：`CompiledGraph.<init>` 未接线 `ParallelEdgeProcessor`，强制要求并行分支必须在直接后继单一节点汇合（`findParallelNodeTargets.size() == 1`），`student_driving_graph` 与 `coach_teaching_graph` 的三段 DAG（`facts -> enrichment -> synthesis`）必须引入显式汇合屏障节点或子图封装才能映射。
  4. **`streamMessages` vs `AgentRunEventHub` SSE**：`ReactAgent.streamMessages` 直接输出未经过 `RoleAgentSensitiveDataPolicy` 脱敏与 `RoleAgentNarrativeVerifier` 事实门禁的原始 token/工具输出，不可直接接给非管理员 SSE；仅节点/阶段级生命周期事件可经 `AgentRunProgressMapper` 脱敏投递。
  5. **四角色现状**：阶段 4 `DeterministicFactCollector` 已用专用守护池（`AbortPolicy` + `<=2` Semaphore）实现 `0` LLM、`<500ms` 并发 SQL 取证，无需在阶段 5 启用 L1 并行图。
- **未来启用前置条件（阶段 6+）**：① 将 `outputKey`/`parentSpanId`/每分支事件列表从共享 `AgentTrajectoryRecorder` 状态迁出至 `AgentModelCallScope` 与显式上下文；② 通过 `RunnableConfig.Builder.defaultParallelExecutor(...)` 强制注入有界守护线程池（`AbortPolicy`）与 `MAX_CONCURRENCY_KEY <= 2`，禁止使用未限流的 `ConditionalParallelNode`；③ `AgentGraphBuilder` 消费 `execution_group`/`depends_on` 时增加显式阶段屏障节点并消除对 `KNOWN_OUTPUTS` 的并行覆写；④ 调整 `AgentGraphRunContext.reserve` 并行额度分配并在单分支失败时取消兄弟 `Future`；⑤ 保持 SSE 仅推送粗粒度阶段文案；⑥ 通过并行压力单测与 `-Xmx448m` `c=4` 黄金集门禁。

---

## 8. 全量命令清单、产物审计、回滚演练与热点冻结（`AC-05-08`、`AC-05-09`）

### 8.1 最终基线（`1550757`）真实命令与退出码

1. **全量后端测试**（`springboot/`）：
   - `mvn -s ../.tools/maven-settings.xml -B test` → 退出码 **`0`**（`Tests run: 1413, Failures: 0, Errors: 0, Skipped: 14`；14 条跳过均为 `NoLegacyOrchestrationOnDegradeTest` 1、`RealDashScopeGraphAcceptanceTest` 5、`RoleAgentFactMapperMySqlIntegrationTest` 5、`FlywayMySqlIntegrationTest` 3）。
2. **MySQL 8.0.46 Flyway 13 版本 + MyBatis-Plus 实库 `@Transactional` 门禁**（`springboot/`，`RUN_MYSQL_FLYWAY_TESTS=true`）：
   - `mvn -s ../.tools/maven-settings.xml -B test "-Dtest=FlywayBaselineSchemaContractTest,RoleAgentIndexMigrationTest,FlywayMySqlIntegrationTest,MybatisPlusTransactionalRollbackIT"` → 退出码 **`0`**（`11/11` 通过）。
3. **`-Xmx448m` 启动、JAR 内存探针与打包审计**（`springboot/`）：
   - `mvn -s ../.tools/maven-settings.xml -B test "-Dtest=AgentModelAutoConfigurationGuardTest,ActuatorHealthContractTest" "-DargLine=-Djdk.attach.allowAttachSelf=true -Xmx448m"` → 退出码 **`0`**（`3/3` 通过）。
   - `mvn -s ../.tools/maven-settings.xml -B package -DskipTests` → 退出码 **`0`**；`jiakao-ydt-server-1.0.0.jar` 审计含 `13` 个 `V*.sql`、`0` 个 `R*.sql`、`0` 个 `jiakao_yidiantong.sql`。
   - 独立 JAR `-Xmx448m` 启动探针：`/api/actuator/health` 返回 `200 {"status":"UP"}`，无孤儿进程残留。
4. **黄金集 `v1` 四轮门禁**（`springboot/`，`RUN_GOLDEN_EVAL=true`，`-Pgolden-eval`）：
   - `supervisor` `c=1`/`c=4`、`l2` `c=1`/`c=4` 四轮退出码均为 **`0`**，全部 `104/104` 通过。
5. **安全、卫生与热点冻结校验**：
   - `git diff pre-saa-upgrade..1550757 -- database/`：为空（零数据库破坏性变更，阶段 4 库表与 `pre-saa-upgrade` 完全兼容）；
   - `git diff pre-saa-upgrade..1550757 -- springboot/src/test/resources/golden/v1/`：为空；
   - `git grep "maven-settings.xml"`：仅文档说明，零写入 `pom.xml`/SPEC/脚本；
   - 敏感扫描（`sk-*`、`Bearer eyJ*`、`AI_AGENT_CONFIG_MASTER_KEY=`）：零命中；
   - 升级期间 `main` 保持在 `0bca4a6`，所有冻结热点文件未在 `main` 发生并行修改。

6. **真实模型在线补跑验收（`RUN_REAL_DASHSCOPE_TESTS=true`，显式加载 `.env` 有效凭据，2026-12-13）**：
   - `mvn -s ../.tools/maven-settings.xml -B test "-Dtest=RealDashScopeGraphAcceptanceTest,RealDualProtocolModelAcceptanceTest"` → 退出码 **`0`**（`Tests run: 7, Failures: 0, Errors: 0, Skipped: 0`，耗时 `4m03s`）；
   - `RealDualProtocolModelAcceptanceTest` 强化 `MOCK_EXAM_STATS` 四门工具成功断言（`subject=1` + `tc.ok() == true`）单独复跑 → 退出码 **`0`**（`Tests run: 2, Failures: 0, Errors: 0, Skipped: 0`，耗时 `20.49s`），实证 `OPENAI_COMPATIBLE` + `qwen3.8-flash` 真实工具往返与 `USAGE_PROVIDER` 正常通过；
   - 离线全量后端复验：`mvn -s ../.tools/maven-settings.xml -B test` → 退出码 **`0`**（`Tests run: 1415, Failures: 0, Errors: 0, Skipped: 16`，新增 2 条离线默认跳过的 `RealDualProtocolModelAcceptanceTest`）。

### 8.2 非破坏性回滚演练与操作指引

- **回滚演练**：基于 `pre-saa-upgrade`（`0bca4a6`）创建只读临时 `git worktree`，在 `springboot/` 下执行 `mvn -s ../.tools/maven-settings.xml -B -DskipTests compile` 退出码 **`0`**，验证完后移除临时 worktree；且因 `database/` 零迁移差异，旧代码可直接对接当前 MySQL 8.0.46 库。
- **生产回滚方式**：
  - 合并后若需整批撤销阶段 5 升级，可执行 `git revert -m 1 <post-stage-5-merge-sha>`；
  - 或直接回退至基线标签 `pre-saa-upgrade`（`0bca4a6`）。

---

## 9. 分支提交记录（`chore/saa-1.1.2-upgrade`）

- `544649d`：`build(依赖升级): 升级pom底座至Boot 3.5.16、Spring AI 1.1.2与SAA 1.1.2.4-security-fix（SPEC-05 T5-2）`
- `e320a61`：`fix(图兼容): 适配SAA 1.1.2 InstructionAgentHook与已渲染AgentInstructionMessage标记（SPEC-05 T5-3）`
- `a321286`：`test(兼容回归): 新增RC2 22-24字段轨迹与阶段4前结果兼容反序列化测试（SPEC-05 T5-4）`
- `4c33e6d`：`fix(图兼容): 适配SAA 1.1.2 AgentToolNode异常传播契约以恢复门4与缺科目降级（SPEC-05 T5-3）`
- `741ebe2`：`build(清理): 移除RC2遗留的jackson-bom.version覆盖，使用Boot 3.5.16原生Jackson 2.21.4（SPEC-05 T5-6）`
- `87a6513`：`fix(配置): 修正spring.ai.retry属性前缀并新增HTTP超时与重试契约测试锚点（SPEC-05 T5-6）`
- `1550757`：`test(兼容回归): 补充SAA1.1.2对抗模板输入、工具异常单层传播与MyBatis-Plus实库事务回滚测试`
- 阶段 5 收尾文档与交接入口提交：落盘本验收证据并更新 `AGENTS.md`、`CODEBUDDY.md`（随后打 `post-saa-upgrade` 标签、`--no-ff` 合并 `main` 并打 `post-stage-5` 标签）。

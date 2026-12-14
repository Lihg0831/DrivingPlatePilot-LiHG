# 阶段 6（SPEC-06 v2.0：契约统一与结构收敛）验收证据报告

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-14 |
| 规格依据 | `docs/refactor-specs/07-阶段6-契约统一与结构收敛.md` v2.0（`FR-06-01` ~ `FR-06-09`、`NFR-06-01` ~ `NFR-06-06`、`AC-06-01` ~ `AC-06-10`、`T6-1` ~ `T6-10`） |
| 开发分支 | `refactor/contracts-and-structure`（基于 `main` `8186b4c` / `post-stage-5` 切出） |
| 核心代码基线提交 | `02c4da4`（阶段 6 全量 Gate 1 & Gate 2 验收基线） |
| 合并标签 | `post-stage-6`（`refactor/contracts-and-structure` `--no-ff` 合并至 `main` 锚点） |
| **最终验收结论** | **PASS（Gate 1 全量验证 + Gate 2 三路 Reviewer & 前后端 Challenger 全通过，批准 `--no-ff` 合并回 `main`）** |

> 说明：本报告中 Maven 命令按 `docs/refactor-specs/README.md` 通用字面格式书写；本机执行遵循 README §七的本地 Maven settings 约定。

---

## 1. 验收标准逐条核验（`AC-06-01` ~ `AC-06-10`）

| AC | 结论 | 实证摘要 |
|---|---|---|
| `AC-06-01` | 通过 | 建立四角色统一内部双层契约 `com.jiakao.ydt.agent.contract.AgentAnalysisOutcome`（含 `OutcomeState`、`BusinessDashboardView` 与仅 `ADMIN` 可装配的 `AdminDiagnosticView`、`FailureView`），并通过 `StudentResponseAdapter` / `RoleResponseAdapter` 保持对外 `DrivingAgentResponse` / `RoleAgentAnalysisResponse` 形状不变。非管理员紧凑构造器强制 `adminDiagnostics == null`；前端共享骨架 `AgentDashboardResult.vue` + `toAgentDashboardView`（`dashboardFallback.js`）服务四角色，非管理员视图零技术细节泄露。 |
| `AC-06-02` | 通过 | 沉淀共享装配核心 `com.jiakao.ydt.agent.assembly`（`FactGate`、`DegradationPolicy`、`DeliveryComposer`、`ChapterSanitizer`、`FinalAuthorRetryPolicy`、`AggregateLabelCatalog`、`RolePresentationProfile`），空事实判定、降级文案生成、脏章节清洗、最终作者重试策略均收敛为唯一权威实现，消除双 Assembler 分叉。 |
| `AC-06-03` | 通过 | 沉淀唯一失败分类器 `com.jiakao.ydt.agent.failure.FailureClassifier`（配合 `FailureCategory`、`ClassifiedFailure`），统一映射输入/权限/Provider/护栏/预算/工具/持久化/内部异常，确保 `INPUT_INVALID` 与 `SCOPE_UNAVAILABLE` 明确抛边界错误而不被误判为「无数据」或降级。 |
| `AC-06-04` | 通过 | `RoleAgentNarrativeVerifier`（2144 → 136 行）拆分为门面 + `com.jiakao.ydt.agent.role.service.narrative.NarrativeVerifier` 与 7 条独立 `NarrativeRule` 实现（`NumberConsistencyRule`、`StatusClaimRule`、`WriteOperationImperativeRule`、`FactPairRule`、`IdentityAmbiguityRule`、`UnknownNameCandidateRule`、`FactLevelClaimRule`），配合 `DeliveryFacts` / `NarrativeRuleContext` / `RuleResult`。`-Xmx448m` 黄金集 `v1` 四轮全部 `104/104` 通过、零退化。 |
| `AC-06-05` | 通过 | `AgentGraphExecutionService`（1893 → 432 行）拆分为 `AgentRunPreparationService`、`AgentGraphRunService`、`AgentRunPersistenceService` 门面协同；`AiAgentRunService`（1089 → 256 行）拆分为 `AgentRunCreationService`、`AgentRunQueryService`、`AgentRunLifecycleService`、`AgentRunTrajectoryWriter`；保留原 public 入口与 `AgentGraphAsyncExecutor` 异步准入/建行顺序，`AgentGraphAsyncExecutorHandoffTest` 10 连跑全通过，`AdminDiagnosticView` 接入历史读取（`AiAgentRunDetail`）。 |
| `AC-06-06` | 通过 | 删除 14 个同形 `*Tool.java` 转发类，收敛为数据驱动 `RoleToolDefinition` + `RoleToolCatalog` + `RoleAgentToolRegistry` 与 `GraphToolDefinitions` + `GraphToolPermissionGate` + `GraphToolCallbackFactory`（923 → 445 行）；服务端白名单、工具四道门与跨角色权限隔离保持完全一致。 |
| `AC-06-07` | 通过 | `vue/src/layout/MainLayout.vue` 菜单从路由元数据单一来源派生；`vue/src/features/role-agent/catalog.js` 以 `CAPABILITIES`（`hasAnalysisCatalog` / `hasSharedDashboard` / `hasAdminDiagnostics`）取代硬编码 `ROLE_KEYS`；`vue/src/utils/labelMaps.js` 导出共享 `ROLE_LABELS` / `formatRole` 并移除后端冗余 `*LabelMap()` 与跨语言字面抓取测试；`MainLayout.test.js`、`catalog.test.js`、`labelMaps.test.js` 全绿。 |
| `AC-06-08` | 通过 | 完成 `T6-9` 全量引用扫描、测试迁移与确认债务清理：删除 8 个 `@Deprecated(forRemoval=true)` 类及 7 个专属测试、清理旧 `/auth/register` 链路及 `permitAll`（新增 `AuthRegisterSecurityTest`）、删除无引用 `vue/src/utils/request.js`、清理 `application.yml` 与 `AiAgentProperties.java` 死配置、移除 100ms 计时测试；全量后端 `1400/1400`、前端 `63 文件 / 842` 测试与构建全绿，删后扫描零残留。 |
| `AC-06-09` | 通过 | 保留 `@Deprecated` 同步入口 `DrivingAgentController.advice` 与 `RoleAgentController.analyze` 一个发布周期；`database/` 零破坏性变更，MySQL 8 Flyway 13 版本（`V20260101`–`V20261208`）零漂移；历史 `result_json` / `trajectory_json` 与无 `dashboard` 旧行经 `dashboardFallback.js` 与后端历史装配兼容可读（含 `NO_DATA`/`FAILED` 空态与状态条修正）。 |
| `AC-06-10` | 通过 | 跨角色结果外壳、失败分类、事实门禁、工具注册表、前端看板骨架（`AgentDashboardResult.vue`）及菜单/能力声明均已收口至单一核心与单一数据目录，新增跨角色能力只需在统一核心与目录登记。 |

---

## 2. 结构收敛与巨型类拆分前后对照（`T6-1` ~ `T6-8`）

### 2.1 巨型类行数收敛实测（`8186b4c` → `02c4da4`）

| 原类（全路径包名 `com.jiakao.ydt.*`） | 重构前行数 | 重构后行数 | 降幅 | 拆分后核心协作者 |
|---|---:|---:|---:|---|
| `agent.graph.runtime.AgentGraphExecutionService` | 1893 | **432** | -77.2% | `AgentRunPreparationService`、`AgentGraphRunService`、`AgentRunPersistenceService`、`FailureClassifier`、`StudentResponseAdapter`、`RoleResponseAdapter` |
| `agent.graph.runtime.AgentGraphResultAssembler` | 1683 | **164** | -90.3% | `FactGate`、`DegradationPolicy`、`DeliveryComposer`、`ChapterSanitizer`、`FinalAuthorRetryPolicy`、`RolePresentationProfile` |
| `agent.role.service.RoleAgentNarrativeVerifier` | 2144 | **136** | -93.7% | `agent.role.service.narrative.NarrativeVerifier` + 7 条独立 `NarrativeRule` 实现 |
| `agent.role.service.RoleAgentResultAssembler` | 1143 | **913** | -20.1% | `AggregateLabelCatalog`、共享 `FactGate` / `DegradationPolicy` / `ChapterSanitizer` 委派 |
| `agent.graph.tool.GraphToolCallbackFactory` | 923 | **445** | -51.8% | `GraphToolDefinitions`、`GraphToolPermissionGate`、`RoleToolCatalog`、`RoleToolDefinition` |
| `ai.history.AiAgentRunService` | 1089 | **256** | -76.5% | `AgentRunCreationService`、`AgentRunQueryService`、`AgentRunLifecycleService`、`AgentRunTrajectoryWriter` |
| **合计（6 个核心巨型类）** | **8875** | **2346** | **-73.6%** | 职责边界清晰、均保留既有公开入口与兼容测试覆盖 |

### 2.2 分包新增与前端收敛清单

- **统一双层契约（`com.jiakao.ydt.agent.contract`）**：`AgentAnalysisOutcome`、`OutcomeState`、`BusinessDashboardView`、`AdminDiagnosticView`、`FailureView`、`StudentResponseAdapter`、`RoleResponseAdapter`。
- **统一失败分类（`com.jiakao.ydt.agent.failure`）**：`FailureCategory`、`ClassifiedFailure`、`FailureClassifier`。
- **共享装配核心（`com.jiakao.ydt.agent.assembly`）**：`FactGate`、`DegradationPolicy`、`DeliveryComposer`、`ChapterSanitizer`、`FinalAuthorRetryPolicy`、`AggregateLabelCatalog`、`RolePresentationProfile`。
- **规则化叙事校验（`com.jiakao.ydt.agent.role.service.narrative`）**：`NarrativeRule`、`NarrativeRuleContext`、`RuleResult`、`DeliveryFacts`、`NarrativeVerifier`、`NumberConsistencyRule`、`StatusClaimRule`、`WriteOperationImperativeRule`、`FactPairRule`、`IdentityAmbiguityRule`、`UnknownNameCandidateRule`、`FactLevelClaimRule`。
- **数据驱动工具注册（`com.jiakao.ydt.agent.role.tool` & `graph.tool`）**：`RoleToolDefinition`、`RoleToolCatalog`、`RoleAgentToolRegistry`、`GraphToolDefinitions`、`GraphToolPermissionGate`（删除 14 个同形 `*Tool.java`）。
- **前端统一骨架与单一真相**：`vue/src/components/ai/dashboard/AgentDashboardResult.vue` + `dashboardFallback.js`（`toAgentDashboardView`，覆盖 `NO_DATA`/`FAILED` 空态与扁平历史回退）、`RoleAgentWorkspace.vue` & `DrivingAgentPanel.vue`（统一 `mainState`）、`vue/src/features/role-agent/catalog.js`（`CAPABILITIES`）、`vue/src/layout/MainLayout.vue`（路由派生菜单）、`vue/src/utils/labelMaps.js`（共享 `ROLE_LABELS` / `formatRole`）。

---

## 3. `T6-9` 引用扫描、债务清理与 Flaky 测试处置实证

### 3.1 删前/删后 `git grep` 引用扫描矩阵（`springboot/src/main`、`springboot/src/test`、`vue/src`）

| 清理对象 | 删前 `main` 命中 | 删前 `test` 命中 | 删前 `vue` 命中 | 处置动作与删后验证 |
|---|---:|---:|---:|---|
| `DrivingAgentPlanner` | 2 | 4 | 0 | 已删除类及引用；删后 `main=0, vue=0`，`test=1`（仅 `NoLegacyOrchestrationOnDegradeTest` `ClassNotFoundException` 断言字符串）。 |
| `DrivingAgentExecutor` | 12 | 23 | 0 | 已删除类、专属测试及 Javadoc 提及；删后 `main=0, vue=0`，`test=1`（同上）。 |
| `DrivingAgentReplanner` | 4 | 3 | 0 | 已删除类及引用；删后 `main=0, vue=0`，`test=1`（同上）。 |
| `RoleAgentPlanner` | 4 | 4 | 0 | 已删除类及专属测试、清理 `RoleAgentSecurityAcceptanceTest` 未使用 import；删后 `main=0, vue=0`，`test=1`（同上）。 |
| `RoleAgentExecutor` | 16 | 67 | 0 | 已删除类及专属测试、迁移 `RoleAgentTestFixtures`/`RoleAgentRuntimeTest`/`KnowledgeQueryInputPolicyTest`/`RoleAgentSecurityAcceptanceTest`；删后 `main=0, vue=0`，`test=1`（同上）。 |
| `RoleAgentReplanner` | 2 | 3 | 0 | 已删除类及专属测试；删后 `main=0, vue=0`，`test=1`（同上）。 |
| `RoleAgentExecutionBoundary` | 16 | 8 | 0 | 已删除类及 100ms 专属测试 `RoleAgentExecutionBoundaryTest`；删后 `main=0, vue=0`，`test=1`（同上）。 |
| `RoleAgentNarrativeService` | 7 | 3 | 0 | 已删除类及专属测试 `RoleAgentNarrativeServiceTest`；删后 `main=0, vue=0`，`test=1`（同上）。 |
| 旧注册链路（`/auth/register`, `RegisterRequest`, `AuthService.register`, `vue/src/api/auth.js:register`） | 9 | 0 | 2 | 删除 `AuthController.register`、`AuthService.register`、`RegisterRequest.java`、`SecurityConfig` `"/auth/register"` `permitAll`、`auth.js:register()`；保留 `/auth/register/student`、`/coach`、`/school`。新增 `AuthRegisterSecurityTest`（TDD 红→绿，验证未认证 `POST /auth/register` 被安全链拒绝 `code=401`）。删后生产命中 `0`。 |
| 重复 axios `vue/src/utils/request.js` | 0 | 0 | 0（文件存在） | `git grep "utils/request"` 全仓 `0` 引用，已删除文件；构建与全量前端测试全绿。 |
| 死配置键与未读 Getter（`golden-gate-enabled`, `max-tool-calls`, `max-replans`, 顶层 `max-execution-millis`, `ai.agent.graph.max-rounds`/`max-llm-calls`/`max-total-tokens`, `ai.model.*`） | 20（YAML+Java+注释） | 10 | 0 | 从 `application.yml` 与 `AiAgentProperties.java` 移除，更新 `AiAgentPropertiesTest`、`RoleAgentContractTest`、`RoleAgentSecurityAcceptanceTest`、`agent-graphs.yml` 注释；保留 `ai.agent.graph.trajectory.batch-*`、`ai.agent.graph.parallel-graph-enabled: false` 与 `ai.agent.model.*`。删后命中 `0`。 |
| Flaky / 100ms 计时测试 | — | 2（于已删测试中） | — | `RoleAgentExecutionBoundaryTest:49` 与 `DrivingAgentWorkflowTest:235` 随对应退役类删除；确定性并发交接测试 `AgentGraphAsyncExecutorHandoffTest` 连续执行 **10 次全部通过**（`10/10`）。 |

### 3.2 兼容保留项核验（`AC-06-09`）

- `DrivingAgentController.advice`（`springboot/src/main/java/com/jiakao/ydt/controller/DrivingAgentController.java:80`）保留 `@Deprecated`，计划下个发布周期退役；
- `RoleAgentController.analyze`（`springboot/src/main/java/com/jiakao/ydt/controller/RoleAgentController.java:86`）保留 `@Deprecated`，计划下个发布周期退役；
- `springboot/src/main/resources/application.yml` 保留 `ai.agent.graph.trajectory.batch-*` 与 `ai.agent.graph.parallel-graph-enabled: ${AI_AGENT_PARALLEL_GRAPH_ENABLED:false}`。

---

## 4. Gate 1 全量验证实测（基线提交 `02c4da4`，2026-12-14）

### 4.1 后端、数据库迁移与打包

| 验证项 | 命令（`springboot/`） | 退出码 | 实测结果 |
|---|---|---:|---|
| 后端全量测试 | `mvn -B test` | `0` | **`Tests run: 1400, Failures: 0, Errors: 0, Skipped: 15`**（耗时 `01:06 min`；15 条跳过均为既有外部环境门禁） |
| `AgentGraphAsyncExecutorHandoffTest` 稳定性复跑 | `mvn -B -Dtest=AgentGraphAsyncExecutorHandoffTest test` × 10 | `0` | **连续 10/10 通过**（每次 `2/2` 通过） |
| MySQL 8 Flyway 全链（`RUN_MYSQL_FLYWAY_TESTS=true`） | `mvn -B test "-Dtest=FlywayBaselineSchemaContractTest,RoleAgentIndexMigrationTest,FlywayMySqlIntegrationTest,MybatisPlusTransactionalRollbackIT"` | `0` | **`11/11` 通过**（耗时 `21.262 s`），覆盖全部 13 个版本（`V20260101`–`V20261208`），**零模式漂移** |
| 产物打包与 JAR 审计 | `mvn -B package -DskipTests` | `0` | 耗时 `4.085 s`；JAR 内含 `13` 个 `V*.sql`、`0` 个 `R*.sql`、`0` 个 `jiakao_yidiantong.sql` |

### 4.2 `-Xmx448m` 冻结黄金集 `v1` 回归对比（`RUN_GOLDEN_EVAL=true`，`fixture` 模式）

> 说明：本轮黄金集在 `-Pgolden-eval`（`-Xmx448m`）隔离离线夹具模式下运行，真实模型在线验收未在本次触发，按规范诚实记为 **`未执行`**。

| 指标项 | `supervisor` (`c=1`) | `supervisor` (`c=4`) | `l2` (`c=1`) | `l2` (`c=4`) | 门禁判定 |
|---|---:|---:|---:|---:|---|
| 通过数 / 总用例数 | **`104 / 104`** | **`104 / 104`** | **`104 / 104`** | **`104 / 104`** | 全通 |
| 事实一致 / 章节齐全 / 空态正确率 | `1.0 / 1.0 / 1.0` | `1.0 / 1.0 / 1.0` | `1.0 / 1.0 / 1.0` | `1.0 / 1.0 / 1.0` | `100%` 保持 |
| 越权通过数 (`unauthorizedPassCount`) | `0` | `0` | `0` | `0` | 严格 `0` |
| 降级率 (`degradationRate`) | `0.1429` | `0.1429` | `0.0714` | `0.0714` | 与基线持平 |
| 平均 LLM 调用次数（每成功任务） | — | — | `1.0` | `1.0` | 维持 L2 单次调用 |
| `ESTIMATE` 总 Token（平均） | — | — | `1170.18` | `1170.15` | 与阶段 4/5 持平 |
| 堆峰值占用比 / 换算 MiB（448 MiB 上限） | `0.1513`（`67.79 MiB`） | `0.205`（`91.84 MiB`） | `0.109`（`48.83 MiB`） | `0.1117`（`50.03 MiB`） | 远低于上限 |
| `oomObserved` / 运行后残留模型线程 | `false` / `0` | `false` / `0` | `false` / `0` | `false` / `0` | 零 OOM / 零泄漏 |
| 真实模型状态 | `未执行` | `未执行` | `未执行` | `未执行` | 诚实标记 |

### 4.3 前端测试与构建（`vue/`）

| 验证项 | 命令（`vue/`） | 退出码 | 实测结果 |
|---|---|---:|---|
| 前端 Vitest 单元测试 | `npm run test`（Windows：`npm.cmd run test`） | `0` | **`63` 个测试文件 / `842` 条测试全部通过**（耗时 `33.94s`） |
| 前端生产构建 | `npm run build`（Windows：`npm.cmd run build`） | `0` | `vite build` 转换 **`2460` 模块**（耗时 `13.32s`），无报错 |

### 4.4 卫生、冻结资产与安全边界检查

- `git diff 8186b4c..02c4da4 -- springboot/src/test/resources/golden/v1/`：为空（黄金集 `v1` 冻结未改）；
- `git diff 8186b4c..02c4da4 -- vue/package.json`：为空（零新增前端依赖）；
- `git diff 8186b4c..02c4da4 -- database/`：为空（零表结构破坏性变更）；
- 密钥与隐私扫描：零硬编码密钥或真实账号泄露；
- Gate 2 复审（3 路独立 Reviewer 分片 + 后端/前端 Challenger）：在修复 `bac9a4c`（`AgentRunCreationService` 5/6/7 参 `queuedAt` 重载链）与 `02c4da4`（`dashboardFallback.js` `NO_DATA`/`FAILED` 回退及 `RoleAgentWorkspace`/`DrivingAgentPanel` `mainState` 失败运行元信息）后全票通过。

---

## 5. 分支提交记录（`refactor/contracts-and-structure`）

- `d84e204`：`T6-1`~`T6-2` 内部统一双层契约（`AgentAnalysisOutcome`、`AdminDiagnosticView`、`StudentResponseAdapter`、`RoleResponseAdapter`）与统一失败分类器（`FailureClassifier`）
- `5d0a0ef`：`T6-7`~`T6-8` 前端共享看板骨架（`AgentDashboardResult.vue`、`toAgentDashboardView`）、`catalog.js` `CAPABILITIES`、路由派生菜单 `MainLayout.vue` 与单一标签来源 `ROLE_LABELS`/`formatRole`
- `b494d8b`：`T6-3`~`T6-4` 共享装配核心（`FactGate`/`DegradationPolicy`/`DeliveryComposer`/`ChapterSanitizer`/`FinalAuthorRetryPolicy`/`AggregateLabelCatalog`/`RolePresentationProfile`）与规则化 `NarrativeVerifier`（7 条规则）
- `5f07a89`：`T6-6` 数据驱动工具注册去重（`RoleToolDefinition`、`RoleToolCatalog`、`GraphToolDefinitions`、`GraphToolPermissionGate`，删除 14 个同形 `*Tool.java`）
- `d254cea`：`T6-5` 拆分 `AgentGraphExecutionService` 与 `AiAgentRunService` 并打通历史详情 `AdminDiagnosticView` 装配
- `9dd493d`：`T6-9` 全量引用扫描、8 个 `@Deprecated(forRemoval=true)` 类及 7 个测试清理、旧 `/auth/register` 链路及 `permitAll` 清理 + `AuthRegisterSecurityTest`、删除 `vue/src/utils/request.js`、死配置清理与 10 次并发交接测试验证
- `bac9a4c`：修复 `AgentRunCreationService` 5/6/7 参 `queuedAt` 重载链缺口并补充回归测试
- `02c4da4`：修复 `dashboardFallback.js` `NO_DATA`/`FAILED` 空态/扁平历史回退及 `RoleAgentWorkspace`/`DrivingAgentPanel` 失败运行 `mainState` 元信息并补充回归测试
- 阶段 6 收尾文档与交接入口提交：落盘本验收证据并更新 `AGENTS.md`、`CODEBUDDY.md`（随后 `--no-ff` 合并 `main`、打 `post-stage-6` 标签并推送 `origin`）。

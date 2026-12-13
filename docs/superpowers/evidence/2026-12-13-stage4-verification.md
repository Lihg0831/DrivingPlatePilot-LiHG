# 阶段 4（SPEC-04 v2.0：Agent 极速编排与角色通俗化视图）验收证据

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-13 |
| 规格依据 | `docs/refactor-specs/05-阶段4-Agent极速编排与角色通俗化视图.md` v2.0（`AC-04-01` ~ `AC-04-14`） |
| 开发分支 | `refactor/agent-l2-and-ux`（基于 `main` `8ed8db9` / `post-stage-3` 切出） |
| A/B 对比报告 | `docs/superpowers/evidence/2026-12-13-stage4-ab-report.md` |
| 前序回滚锚点 | `post-stage-3`（阶段 3 合并锚点 `8ed8db9`） |

---

## 1. 验收标准逐条核验（`AC-04-01` ~ `AC-04-14`）

| AC | 结论 | 实证摘要 |
|---|---|---|
| AC-04-01 | 通过 | 新增 `DeterministicFactCollector`（四角色纯只读 SQL 并发取证，有界并发 `<= 2`，0 次 LLM）、`ConditionalKnowledgeSearchNode`（0–1 次条件 RAG）、`StructuredAuthorContract` / `StructuredAuthorRenderer` 与 `L2GraphExecutionPipeline`；接入 `AgentGraphExecutionService` 受 `AI_AGENT_DETERMINISTIC_FACTS_ENABLED` 与 `AI_AGENT_DETERMINISTIC_FACTS_ROLES` 管控。黄金集 `v1` A/B 实测（`c=1` 与 `c=4` 各 2 轮）四角色全通过，每成功任务平均 LLM 调用由 `11.43` 降至 **`1.0`**（单用例硬断言 `<= 3`）；`DeterministicFactCollectorTest`、`L2GraphExecutionPipelineTest`、`GoldenSetEvaluationIT` 全绿。 |
| AC-04-02 | 通过 | `StructuredAuthorRenderer` 渲染权威 Markdown 后完整执行 `RoleAgentNarrativeVerifier`（含 `deliveryViolation`、`FactPair` 键值成对断言与学生完整章节检查）；`ToolResultProjector` 不对数字做四舍五入或换算；黄金集 `v1` L2 `c=1`/`c=4` 两轮 `factConsistencyRate = 100.00%`（不低于阶段 3 基线）、`emptyStateAccuracy = 100.00%`；`StructuredAuthorRendererTest`、`ToolResultProjectorTest`、`FactPairGroundingPilotTest` 全绿。 |
| AC-04-03 | 通过 | `StructuredAuthorContract` 锁定四图必填章节键与顺序，拒绝模型自创/缺失章节；黄金集 `v1` L2 `c=1`/`c=4` 两轮 `sectionCompletenessRate = 100.00%`、`unauthorizedPassCount = 0`（16 条越权 100% 拒绝）；`DeterministicFactCollector` 强校验 `StudentScope`/`AgentScope` 身份边界。 |
| AC-04-04 | 通过（夹具口径；实跑未执行） | 黄金集 `v1` 同口径 A/B（`docs/superpowers/evidence/2026-12-13-stage4-ab-report.md`）：`c=1` P50 `37->5 ms`（**-86.5%**）、P95 `213.5->17 ms`（**-92.0%**）；`c=4` P50 `89->10 ms`（**-88.8%**）、P95 `266->37 ms`（**-86.1%**）；`ESTIMATE` 总 Token `4025.21->1170.15`（**-70.93%**），降级率 `14.29%->7.14%`（**-50.0%**）。因未配置隔离评测库与实跑预算，真实模型 `PROVIDER` 口径与真实 8–25s 端到端实跑诚实标注 **`未执行`**。 |
| AC-04-05 | 通过（夹具/SSE 实测；实跑未执行） | `AgentGraphAsyncExecutor` 提交即刻发布 `run.accepted` SSE 事件，`L2GraphExecutionPipeline` 在作者产出首个响应时调用 `recorder.markFirstFeedbackIfUnset()`；黄金集 `v1` L2 采集 `firstFeedbackMs` 中位数 `2–3 ms`（`c=1`）与 `5 ms`（`c=4`），`L2GraphExecutionPipelineTest`、`AgentRunEventHubTest` 与 `useAgentRunEvents.test.js` 验证首事件及时到达与分阶段进度更新。 |
| AC-04-06 | 通过 | `DeterministicFactCollectorTest` 证明多角色/多用户并发取证隔离各自 `Scope` 零串扰；`L2GraphExecutionPipeline` 复用 `AgentGraphExecutionService` 锁定的单次运行 `ResolvedAgentModelConfig` 快照（同一配置修订贯穿全程）；`ExpertInputProjector` 与 `StablePrefixPromptBuilder` 实现上下文隔离与静态稳定前缀（`ExpertInputAndPrefixCacheTest` 全绿）。 |
| AC-04-07 | 通过 | 新增 `Stage4RollbackAndTieringDrillTest`（7/7 通过）逐项验证 `SPEC-04 §16.2` 全部独立开关：`deterministicFactsEnabled=false` 严格回退原 Supervisor；`deterministicFactsRoles=[COACH]` 仅对教练启用 L2 其余走 Supervisor；`structuredAuthorEnabled=false` 回退 Markdown 直出；`toolDistillationEnabled=false` 旁路蒸馏但保持敏感脱敏；`streamProgressEnabled=false` SSE 返回 503 提示且轮询正常完成；`modelTiering.enabled=false` 恢复统一模型；保留原 `TracedSupervisorEdgeAction` 未删除。 |
| AC-04-08 | 通过 | L2 结构化输出失败/缺章节/事实违例最多重试 1 次，二次失败后显式降级为非空中文报告（不返回空白或 HTTP 500）；前端 `DrivingAgentPanel.vue` 与 `RoleAgentWorkspace.vue` 保留显式失败说明卡片与一键重试按钮；`L2GraphExecutionPipelineTest`、`StudentDriving.test.js`、`RoleAgentWorkspace.test.js` 全绿。 |
| AC-04-09 | 通过 | 后端新增 `GET /ai/agent-runs/{runId}/events`（`AiAgentRunController` + `AgentRunEventHub` + `AgentRunProgressMapper`），严格校验登录归属，有界连接上限（全局 `128` / 单用户 `4`）、120s 超时、单守护线程 15s 心跳、终态即刻关闭；非管理员（`STUDENT`/`COACH`/`SCHOOL`）彻底剥离英文内部节点名与 `graphId`，仅推送中文大白话阶段文案。前端新增 `streamAgentRunEvents`、`useAgentRunEvents.js` 并集成进 `useAgentRunSession.js`，断线/失败静默切换 1 秒轮询兜底，切换页面/卸载自动 `AbortController` 取消连接。`AgentRunEventHubTest`（7/7）、`AiAgentRunEventsControllerTest`（4/4）、`useAgentRunEvents.test.js`（6/6）、`useAgentRunSession.test.js`（43/43）全绿。 |
| AC-04-10 | 通过 | 新增 `AgentModelTieringPolicy`（按角色配置 `ai.agent.graph.model-tiering.router-models.{ROLE}`，默认关闭），经 `AgentModelCallScope.modelNameOverride` 接入 `TracedChatModel` 与 `TracedSupervisorEdgeAction`：`ROUTER` 节点使用分层轻模型，`EXPERT`/`AUTHOR` 保持质量模型，且供应商失败绝不自动切换供应商（`allowProviderSwitchOnFailure() == false`）；新增 `BatchSupervisorRouting` 校验闭集允许列表并回退确定性全量专家。`ModelTieringAndBatchRoutingTest`（4/4）与 `Stage4RollbackAndTieringDrillTest`（7/7）全绿。 |
| AC-04-11 | 通过 | `AiAgentProperties.Graph` 新增 `deterministicFactsConcurrency` 与 `parallelMaxConcurrency` 配置并硬性钳制于 `[1, 2]`（默认 `2`）；`DeterministicFactCollector` 使用有界守护池（`AbortPolicy` 零 `CallerRunsPolicy`）与每运行 `Semaphore(<=2)`；`AgentGraphAsyncExecutor` 保持 `4` worker + `8` queue 不上调；`-Xmx448m` 下 `c=1` 堆峰值 `10.67%`（`~50.1 MB`）、`c=4` 堆峰值 `10.64%`（`~50.0 MB`，较基线下降 `56.6%`），`postRunActiveModelCallThreads = 0`、`postRunAsyncActiveWorkers = 0`、`oomObserved = false`。 |
| AC-04-12 | 通过 | 新增 `BusinessDashboardView` 与 `BusinessDashboardAssembler`，作为可选加性字段 `dashboard` 挂载至 `DrivingAgentResponse` 与 `RoleAgentAnalysisResponse`（在 L2 与原 Supervisor 路径均由服务端确定性事实直接装配，指标卡与图表数字 100% 来自事实、零模型心算）；旧历史运行 JSON 无 `dashboard` 字段反序列化为 `null` 不报错，前端 `dashboardFallback.js` 自动优雅回落渲染，绝不空白；`BusinessDashboardAssemblerTest`（7/7）、`RoleAgentContractTest`、`DashboardComponents.test.js`（18/18）全绿。 |
| AC-04-13 | 通过 | 新增零外部依赖纯 SVG/CSS 看板组件库 `vue/src/components/ai/dashboard/`（`StatusBannerCard`、`MetricCardStrip`、`SimpleBarChart`、`RiskSegmentBar`、`HighlightActionList`、`dashboardFallback.js`），支持桌面与移动端自适应、`role="img"` + `aria-label` 与颜色+文字双信号；完成 `DrivingAgentPanel.vue`（学员）、`RoleAgentResult.vue`（教练/驾校）与 `RoleAgentWorkspace.vue`「3 秒看懂」重构（完整报告默认折叠于「查看完整分析说明/练习计划/运营报告」），彻底消除「交付物」「只读分析」「只读业务事实」「覆盖事实」「图编排」「终稿节点」「轮次」「Token」「护栏」「图轨迹」「工具执行轨迹」等工程词汇与技术块；`git diff main -- vue/package.json` 为空（零新增第三方图表库）。`StudentDriving.test.js`（22/22）、`RoleAgentResult.test.js`（11/11）、`RoleAgentWorkspace.test.js`（23/23）全绿。 |
| AC-04-14 | 通过 | `RoleAgentResult.vue` 在 `ADMIN` 角色下呈现双 Tab（Tab 1 `平台经营概览` 复用通俗业务看板组件，Tab 2 `运行诊断可视化` 挂载阶段 3 `AdminRunDiagnostics.vue`），失败态仍保留管理员诊断入口，所有异常与诊断文案经 `RoleAgentSensitiveDataPolicy` / `redactDiagnosticText` 脱敏，零敏感信息泄露；`RoleAgentResult.test.js` 与 `AdminRunDiagnostics.test.js` 全绿。 |

---

## 2. 真实测试、演练与构建命令及退出码

> 宿主与工具链：`Windows 11 (amd64)`、`i7-13700H (14C/20T)`、`15.63 GB RAM`、`OpenJDK 17.0.18`（Azul Zulu）、`Apache Maven 3.9.15`、`Node.js v24.15.0`、`MySQL 8.0.46`。

1. **前端全量单元测试与生产构建（工作目录 `vue/`）**：
   - `npm.cmd run test`（`vitest run`）：退出码 `0` → **`Test Files 62 passed (62), Tests 822 passed (822)`**（含 `DashboardComponents.test.js` 18、`useAgentRunEvents.test.js` 6、`useAgentRunSession.test.js` 43、`StudentDriving.test.js` 22、`RoleAgentResult.test.js` 11、`RoleAgentWorkspace.test.js` 23）。
   - `npm.cmd run build`（`vite build`）：退出码 `0` → `✓ built in 13.96s`。
   - **图表零新增依赖审计**：`git diff main -- vue/package.json` 为空；`DashboardComponents.test.js` 通过 `?raw` 源码断言零 `echarts`/`chart.js`/`d3` 导入。

2. **后端全量回归测试、回退演练与打包产物审计（工作目录 `springboot/`）**：
   - 独立开关回退与模型分层演练：`mvn -s ../.tools/maven-settings.xml -B test "-Dtest=Stage4RollbackAndTieringDrillTest"` → 退出码 `0`（**`Tests run: 7, Failures: 0, Errors: 0, Skipped: 0`**）。
   - 全量后端回归：`mvn -s ../.tools/maven-settings.xml -B test` → 退出码 `0`（**`Tests run: 1402, Failures: 0, Errors: 0, Skipped: 14`**，耗时 `01:01 min`；14 条跳过均为既有外部环境门禁测试，其中 MySQL Flyway 已在第 3 项显式实跑全过）。
   - 打包与产物审计：`mvn -s ../.tools/maven-settings.xml -B package -DskipTests` → 退出码 `0`（`BUILD SUCCESS`，`5.352 s`）；审计 `springboot/target/jiakao-ydt-server-1.0.0.jar` 包含 **`13`** 个 `BOOT-INF/classes/db/migration/V*.sql`（`V20260101`~`V20261208`）、`0` 个 `R*.sql`、`0` 个 `jiakao_yidiantong.sql`（阶段 4 无数据库表结构破坏性或新增迁移变更，`BusinessDashboardView` 随 `result_json` 加性序列化）。

3. **MySQL 8.0.46 实库 Flyway 13 版本零漂移校验（工作目录 `springboot/`）**：
   - `RUN_MYSQL_FLYWAY_TESTS=true` + `mvn -s ../.tools/maven-settings.xml -B test "-Dtest=FlywayBaselineSchemaContractTest,RoleAgentIndexMigrationTest,FlywayMySqlIntegrationTest"` → 退出码 `0`（**`Tests run: 9, Failures: 0, Errors: 0, Skipped: 0`**，`8.918 s`；空库全链迁移 `V20260101`~`V20261208` 与本地开发库 `jiakao_yidiantong` 零模式漂移）。

4. **黄金集 `v1` A/B 与 448m 资源门禁（工作目录 `springboot/`，`RUN_GOLDEN_EVAL=true`，`fixture` 模式）**：
   - `supervisor` `c=1`（2 轮）、`supervisor` `c=4`（2 轮）、`l2` `c=1`（2 轮）、`l2` `c=4`（2 轮）全部 **8/8 轮退出码 `0`**、**`104/104` 通过**（详细双轮数值见 `docs/superpowers/evidence/2026-12-13-stage4-ab-report.md`）。

5. **安全与卫生审计**：
   - `git diff main -- springboot/src/test/resources/golden/v1`：为空（冻结数据集零改动）；
   - `git grep "maven-settings.xml" -- springboot/ vue/ docs/refactor-specs/`：仅 `docs/refactor-specs/README.md` §七说明，代码/脚本/SPEC 命令零写入；
   - `git diff main -- springboot/src/main vue/src` 敏感正则扫描（`sk-*`、`Bearer eyJ*`、`AI_AGENT_CONFIG_MASTER_KEY=`）：零命中。

---

## 3. 提交记录摘要（分支 `refactor/agent-l2-and-ux`）

- `3e81e4d`：`feat(前端看板): 落地SSE进度订阅、纯SVG/CSS看板组件库与四角色通俗化视图重构（SPEC-04 T4-7~T4-9）`
- `682b30a`：`feat(L2基础): 落地阶段4开关、共享写作契约、DAG校验、确定性并发取证与工具蒸馏（SPEC-04 T4-1~T4-3）`
- `75f5273`：`feat(L2与SSE): 落地结构化作者、确定性业务看板装配、模型分层接入与后端SSE实时进度流（SPEC-04 T4-4~T4-6）`
- `ecd85bd`：`test(黄金集AB与回退演练): 补齐独立开关回退与模型分层演练测试并扩展GoldenSetEvaluationIT支持L2与Supervisor双模AB对比（SPEC-04 T4-10~T4-11）`

---

## 4. 开关配置、运维与回滚说明

- **默认安全策略**：`AI_AGENT_DETERMINISTIC_FACTS_ENABLED` 默认 `false`（关闭即走原 Supervisor 路径），`AI_AGENT_PARALLEL_GRAPH_ENABLED` 默认 `false`（L1 扩展点，待阶段 5 升级 SAA 1.1.2 后按需评估），`AI_AGENT_MODEL_TIERING_ENABLED` 默认 `false`；`AI_AGENT_STREAM_PROGRESS_ENABLED` 默认 `true`（关闭即 SSE 返回 503，前端静默回退 1 秒轮询）。
- **细粒度灰度与回退**：
  - 按角色灰度 L2：`AI_AGENT_DETERMINISTIC_FACTS_ENABLED=true` + `AI_AGENT_DETERMINISTIC_FACTS_ROLES=STUDENT,COACH`（支持任意角色组合回退）；
  - 单项回退：`AI_AGENT_STRUCTURED_AUTHOR_ENABLED=false`（回退 Markdown 直出）、`AI_AGENT_TOOL_DISTILLATION_ENABLED=false`（旁路工具蒸馏）、`AI_AGENT_STREAM_PROGRESS_ENABLED=false`（回退 1 秒轮询）、`AI_AGENT_MODEL_TIERING_ENABLED=false`（恢复统一模型）；
  - 数据库兼容：阶段 4 零表结构变更，`dashboard` 仅作为 `result_json` 可选字段存在，支持无缝代码回滚至 `post-stage-3`。
- **真实模型实跑待办**：生产/预发具备独立 `jiakao_golden_eval` 库与实跑预算时，可按 `docs/superpowers/evidence/2026-12-13-stage4-ab-report.md` §4 补采真实模型 `PROVIDER` 口径对比后开启灰度。

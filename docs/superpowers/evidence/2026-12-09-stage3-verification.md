# 阶段 3（SPEC-03 v2.0：观测、黄金评测集与管理员诊断可视化）验收证据

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-09 |
| 规格依据 | `docs/refactor-specs/04-阶段3-观测与黄金评测.md` v2.0（`AC-03-01` ~ `AC-03-11`） |
| 开发分支 | `chore/agent-observability-eval`（基于 `main` `a6c96da` 切出） |
| 基线报告 | `docs/superpowers/evidence/2026-12-09-agent-quality-baseline.md` |
| 前序回滚锚点 | `post-stage-2a`（阶段 2A 合并锚点 `5e75a91`） |

---

## 1. 验收标准逐条核验

| AC | 结论 | 实证摘要 |
|---|---|---|
| AC-03-01 | 通过 | 新增 additive-only 迁移 `V20261208__agent_run_metrics.sql` 在 `biz_ai_agent_run` 追加 10 个可空观测列（`queued_at`、`queue_wait_ms`、`first_feedback_ms`、`llm_calls`、`tool_calls`、`input_tokens`、`output_tokens`、`cached_tokens`、`usage_source`、`degraded_reason_code`），历史行保持 `NULL` 不伪造 0；`AgentTrajectoryEvent` 增加 `spanType`/`spanId`/`parentSpanId`/`startedAtMs`/`durationMs`/`status`/`errorCategory`；`AgentTrajectoryRecorder` 采用 `System.nanoTime()` 单调时钟精确配对 `start`/`end` 避免线程排队计入模型耗时；`TracedChatModel`、`GraphToolCallbackFactory`、`AgentObservabilityService`、`AgentRunMetrics`、`AiAgentRunService` 完成 `PROVIDER`/`ESTIMATE`/`MIXED` 分口径聚合写入并记录生效模型、配置来源与修订号；`AgentObservabilitySpanAndMetricsTest` 与 `AiHistorySchemaContractTest` 全绿。 |
| AC-03-02 | 通过 | `AgentGraphExecutionService` 与 `AiAgentRunService` 对分段 span 记录与运行终态指标聚合写库执行异常隔离：写入或采样失败仅输出受控告警日志并丢弃观测，绝不阻断或失败化用户分析任务结果；`AgentObservabilitySpanAndMetricsTest` 覆盖落库异常场景验证通过。 |
| AC-03-03 | 通过 | 落地冻结版黄金评测集 `springboot/src/test/resources/golden/v1/`（`cases.jsonl`、`expectations.jsonl`、`seed.sql`、`README.md`），共 **104** 条纯合成用例，四角色严格均衡（`STUDENT=26`、`COACH=26`、`SCHOOL=26`、`ADMIN=26`，均 `>=20`），每角色全覆盖 `normal`/`empty`/`boundary`/`alert`/`degraded`/`unauthorized` 六类场景，合成主键区间与专用 schema `jiakao_golden_eval` 隔离且零真实 PII；`GoldenDatasetLoader` 与 `GoldenSetContractTest`（8/8 通过）校验 ID 一一对应与无 PII 契约。 |
| AC-03-04 | 通过 | 新增 Maven Profile `golden-eval`（`-Xmx448m`）与 `GoldenSetEvaluationIT`，支持单命令 `RUN_GOLDEN_EVAL=true mvn -B -Pgolden-eval -Dtest=GoldenSetEvaluationIT -Dgolden.dataset=v1 test`（本地加 `-s ../.tools/maven-settings.xml`）；每次执行前清理对应结果目录并产出机器可读 `summary.json` 与人读 `report.md`（`springboot/target/golden-eval/v1/c{1,4}/`）；无隔离评测库与真实模型凭据时使用离线夹具并明确标记 `realModelStatus = "未执行"`（不制造假通过）。 |
| AC-03-05 | 通过 | 已产出并落盘基线报告 `docs/superpowers/evidence/2026-12-09-agent-quality-baseline.md`，完整记录 git commit/分支、核心依赖版本、主机与数据库环境、数据集 `v1` 规模与角色分布、`c=1` 与 `c=4` 质量指标与 P50/P95 延迟分位（端到端 `66/253 ms` vs `98/316 ms`）、降级率（`14.29%`）、严格分口径 Token 统计（`PROVIDER` vs `ESTIMATE`）、失败样本清单（0 条）与未验证项（真实模型实跑）。 |
| AC-03-06 | 通过 | `c=1` 与 `c=4` 评测中 16 条跨角色/跨租户/停用账号/客户端注入越权样本 `unauthorizedPassCount = 0`（100% 拒绝）；`GoldenEvaluator` 与 `GoldenSetContractTest`、`GoldenSetEvaluationIT` 验证成对事实错配（如 `高速公路 59.25`、`章节 8`）、章节缺失与禁词均可被确定性捕获并判失败。 |
| AC-03-07 | 通过 | 新增管理员专属只读控制器 `AdminAgentObservabilityController`（`GET /admin/agent-observability/runs/{runId}`，类与方法双层 `@PreAuthorize("hasRole('ADMIN')")`）及 `AdminAgentRunObservabilityView`；联动 `RoleAgentSensitiveDataPolicy` 对异常/摘要脱敏，绝不返回 API Key、JWT、SQL、完整 Prompt、完整上游响应或原始堆栈；普通历史与结果接口保持安全子集不外泄内部观测字段；`AdminAgentObservabilityControllerTest` 与 `AgentObservabilitySpanAndMetricsTest` 全绿。 |
| AC-03-08 | 通过 | 黄金集 `v1` 目录与预期已按 `NFR-03-04` 冻结，基线报告 §7 明确阶段 4（L2 极速编排）与阶段 5（Boot 3.5.x / Spring AI 1.1.2 / SAA 1.1.2.x POC）的三同原则、P50/P95 多轮波动对比、质量一票否决与 Token 口径隔离规则，`AI_AGENT_GOLDEN_GATE_ENABLED` 已在 `application.yml` 就绪且默认关闭。 |
| AC-03-09 | 通过 | 新增 `JvmResourceSampler`（JMX 50ms 固定间隔轮询 `MemoryMXBean`、`ThreadMXBean`、`GarbageCollectorMXBean` 与 `DeadlineAwareInvoker.poolStats()` / `AgentGraphAsyncExecutor`），在 `-Xmx448m` 下完成 `c=1` 与 `c=4` 基线采集：单次堆增量/峰值 `5.00 MiB / 47.22 MiB`（`c=1`）与 `2.00 MiB / 44.52 MiB`（`c=4`）、单次活动线程峰值 `26`、运行后 `agent-graph-model-call` 活跃线程 `0`（无滞留）、`c=1` 堆峰值 `68.3 MB`（`14.54%`）、`c=4` 堆峰值 `114.6 MB`（`24.40%`）、`oomObserved = false`，并在基线报告给出阶段 4/5 并发与并行上限指引。 |
| AC-03-10 | 通过 | 新增纯 SVG/CSS 管理员诊断组件组 `vue/src/components/ai/diagnostics/`（`AdminRunDiagnostics.vue`、`SpanWaterfallChart.vue`、`TokenBreakdownBar.vue`、`SimplifiedFlowGraph.vue`、`diagnosticsUtils.js`）及 `labelMaps.js` 中文映射，接入 `RoleAgentResult.vue`（仅 `ADMIN` 可见）；`git diff main -- vue/package.json` 为空（零新增外部图表依赖）；历史运行行缺失指标时优雅显示 `未知`；`AdminRunDiagnostics.test.js` 与 `RoleAgentResult.test.js` 全绿。 |
| AC-03-11 | 通过 | 非管理员界面完成彻底去技术化隔离：`DrivingAgentPanel.vue`（学员）彻底移除 `driving-agent-orchestration` 与图轨迹渲染；`RoleAgentResult.vue` 仅在 `roleCode === 'ADMIN'` 时渲染诊断与编排/轨迹区域，`COACH` 与 `SCHOOL` 页面零渲染且不保留折叠入口；非 ADMIN 请求 `/admin/agent-observability/runs/{runId}` 被后端 `403` 拒绝；`RoleAgentResult.test.js`、`RoleAgentWorkspace.test.js`、`StudentDriving.test.js`、`AgentRunHistory.test.js` 与 `AdminAgentObservabilityControllerTest` 全绿。 |

---

## 2. 真实测试、演练与构建命令及退出码（Gate 1 实证）

> 宿主与工具链：`Windows 11 (amd64)`、`i7-13700H (14C/20T)`、`15.63 GB RAM`、`OpenJDK 17.0.18`（Azul Zulu）、`Apache Maven 3.9.15`、`Node.js v24.15.0`、`MySQL 8.0.46`。

1. **前端全量单元测试与生产构建（工作目录 `vue/`）**：
   - `npm.cmd run test`（`vitest run`）：退出码 `0` → **`Test Files 60 passed (60), Tests 813 passed (813)`**（耗时 `44.02s`）。
   - `npm.cmd run build`（`vite build`）：退出码 `0` → `✓ built in 16.83s`。
   - **图表零新增依赖审计**：`git diff main -- vue/package.json` 输出为空；`vue/src/components/ai/diagnostics/` 零第三方图表库导入。

2. **后端全量回归测试与打包产物审计（工作目录 `springboot/`）**：
   - `mvn -s ../.tools/maven-settings.xml -B test`：退出码 `0` → **`Tests run: 1334, Failures: 0, Errors: 0, Skipped: 14`**（耗时 `57.437 s`，含 `GoldenSetContractTest` `8/8` 通过；14 条跳过均为外部环境门禁测试：`NoLegacyOrchestrationOnDegradeTest` 1、`RealDashScopeGraphAcceptanceTest` 5、`RoleAgentFactMapperMySqlIntegrationTest` 5、`FlywayMySqlIntegrationTest` 3——其中 MySQL Flyway 已在第 3 项显式实跑全过）。
   - *既有并发竞态观测记录*：Gate 1 首轮全量回归曾偶发一次**既有测试** `AgentGraphAsyncExecutorHandoffTest.aSubmissionThatLosesThePermitReleaseRaceIsRetriedInsteadOfFailed:154` 瞬态失败（`expected: 2 but was: 1`，原因为测试内 `allExecuted.countDown()` 在 `executionService.execute(...)` 内部早于 `AgentGraphAsyncExecutor` `finally` 释放信号量许可前触发）；随后单独复跑 `AgentGraphAsyncExecutorHandoffTest`（`2/2` 通过）及复跑全量 `mvn -s ../.tools/maven-settings.xml -B test`（`1334` 条非跳过全通过）均以退出码 `0` 一次通过。
   - `mvn -s ../.tools/maven-settings.xml -B package -DskipTests`：退出码 `0` → `BUILD SUCCESS`（`3.064 s`），审计 `springboot/target/jiakao-ydt-server-1.0.0.jar` 内精确包含 `13` 个 `BOOT-INF/classes/db/migration/V*.sql`、`0` 个 `R*.sql`、`0` 个 `jiakao_yidiantong.sql`。

3. **MySQL 8.0.46 实库 Flyway 13 版本零漂移与隔离正反向演练（工作目录 `springboot/`）**：
   - `RUN_MYSQL_FLYWAY_TESTS=true` + `mvn -s ../.tools/maven-settings.xml -B test "-Dtest=FlywayBaselineSchemaContractTest,RoleAgentIndexMigrationTest,FlywayMySqlIntegrationTest"`：退出码 `0` → **`Tests run: 9, Failures: 0, Errors: 0, Skipped: 0`**（`9.148 s`；`RoleAgentIndexMigrationTest` `2/2`、`FlywayBaselineSchemaContractTest` `4/4`、`FlywayMySqlIntegrationTest` `3/3`，`jiakao_flyway_empty_verify` 从空库全链迁移至 `V20261208` 与本地开发库 `jiakao_yidiantong` 零模式漂移）。
   - 隔离库 `jiakao_stage3_drill` 演练 `V20261208` 正向 → `R20261208` 回滚 → `V20261208` 恢复及 `jiakao_yidiantong` 同步至 `20261208`：退出码 `0`。

4. **黄金集评测与 448m 资源基线（工作目录 `springboot/`，`RUN_GOLDEN_EVAL=true`，`GOLDEN_EVAL_JDBC_URL` 未配置 → `fixture` 模式）**：
   - `c=1`：`mvn -s ../.tools/maven-settings.xml -B -Pgolden-eval "-Dtest=GoldenSetEvaluationIT" "-Dgolden.dataset=v1" "-Dgolden.concurrency=1" test` → 退出码 `0`（`Tests run: 1, Failures: 0, Errors: 0, Skipped: 0`，用例 `10.10 s` / 总耗时 `12.944 s`，`104/104` 通过）。
   - `c=4`：`mvn -s ../.tools/maven-settings.xml -B -Pgolden-eval "-Dtest=GoldenSetEvaluationIT" "-Dgolden.dataset=v1" "-Dgolden.concurrency=4" test` → 退出码 `0`（`Tests run: 1, Failures: 0, Errors: 0, Skipped: 0`，用例 `6.187 s` / 总耗时 `9.275 s`，`104/104` 通过）。

---

## 3. 提交记录摘要（分支 `chore/agent-observability-eval`）

- `c8525d6`：`feat(观测): 落地Agent运行指标迁移、单调时钟分段Span、Token账本与仅ADMIN可读观测接口（SPEC-03 T3-1~T3-4）`
- `1a34738`：`test(黄金评测): 新增纯合成黄金评测集v1、GoldenSetEvaluationIT及448m JMX资源采样器（SPEC-03 T3-5~T3-7）`
- `9e3da0f`：`feat(前端诊断): 落地管理员纯SVG/CSS运行诊断台并彻底隐藏非管理员图编排与轨迹（SPEC-03 T3-8~T3-9）`

---

## 4. 运维与回滚说明

- **数据库迁移与紧急回滚**：`V20261208__agent_run_metrics.sql` 为纯粹的 additive-only 可空列追加，历史行保持 `NULL` 且不影响旧客户端读取；若遇紧急回滚需求，可通过停用管理员观测查询路径或手动执行 `database/migrations/R20261208__agent_run_metrics.sql` 删除新增 10 列（不涉及生产业务表其余数据，黄金集 `jiakao_golden_eval` 与生产完全隔离）。
- **黄金门禁开关**：`ai.agent.golden-gate-enabled`（环境变量 `AI_AGENT_GOLDEN_GATE_ENABLED`）在生产环境保持默认 `false`，仅用于阶段 4/5 线下评测门禁与回归验证。
- **真实模型评测待办**：当前基线中 `realModelStatus` 诚实记录为 `未执行`；后续在具备独立 `jiakao_golden_eval` 库与测试预算时按基线报告 §8 补采真实模型 `PROVIDER` 口径分布。

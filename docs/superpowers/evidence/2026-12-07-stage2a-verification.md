# 阶段 2A（SPEC-02A：Agent 正确性、结果页与安全加固）验收证据

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-07 |
| 规格依据 | `docs/refactor-specs/02-阶段2A-Agent正确性与安全.md` v1.1 |
| 开发分支 | `fix/agent-correctness-and-security` |
| 回滚锚点 | `post-stage-2b`（阶段 2B 合并锚点 `e12625c`） |

## 1. 验收标准逐条核验

| AC | 结论 | 实证摘要 |
|---|---|---|
| AC-2A-01 | 通过 | 新增 `AgentWindowResolver` 作为统计窗口唯一解析源，穿透 `AgentGraphRegistry.runTraced` → `StudentAgentScopeResolver.requireIdentity(..., windowDays)` → `GraphToolContext.resolvedPeriodDays`，保证 7/14/30/90/365 及缺省周期下预读事实与工具调用窗口一致；`AgentWindowUnificationTest` 8/8 通过。 |
| AC-2A-02 | 通过 | 新增 `RoleAgentAggregateNormalizer` 在 50 行上限前按 `category\0normalizedValue` 去重，超限时按 `ADMIN_DATA_QUALITY` 最高优先级整类截断并输出确定性中文说明（列出被截断类别与数量）；`RoleAgentFactMapper` 所有 `UNION ALL ... LIMIT` 均补充显式 `ORDER BY category, value`；同步更新 `RoleAgentResultAssembler.safeAdminCaveat` 与 `RoleAgentAnalysisResponse.normalizeAlert`；`RoleAgentAggregateDedupeAndTruncationTest` 3/3 通过。 |
| AC-2A-03 | 通过 | 新增 `ChapterNameNormalizer` 清洗英文列名/空白/纯数字/别名并接入 `WrongBookTool` 与 `MockExamStatsTool`；`ChapterNameNormalizerTest` 2/2 通过。 |
| AC-2A-04 | 通过 | 新增配置 `ai.agent.role-agents.data-quality.stale-enrollment-days: ${AI_ROLE_AGENT_STALE_ENROLLMENT_DAYS:90}`（校验 `1..3650`），`RoleAgentFactReader` 的 `ADMIN_DATA_QUALITY` 与 `DATA_QUALITY_REVIEW` 使用固定滞留阈值与 `periodDays` 解耦，在存在数据质量行时输出 `stale_threshold_days` 且不抢占常规跟进锚点；前后端中文标签同步更新；`StaleEnrollmentFixedThresholdTest` 2/2 与 `RoleAgentSecurityAcceptanceTest` 全绿。 |
| AC-2A-05 | 通过 | `AgentGraphDefinition.Guardrails` 与 4 张图 `agent-graphs.yml` 切换为比例预留（`finalAuthorReserveRatio=0.30`、`min=5000ms`、`max=30000ms`），40s 同步下作者预留 12s（专家预算 ~28s），120s 异步下预留 30s；保留旧 `finalAuthorReserveMillis` 兼容计算 `min(old, budget/2)` 与启动期 `WARN` 日志；`DrivingAgentController.advice` 与 `RoleAgentController.analyze` 标记 `@Deprecated` 并记录调用/降级日志；`FinalAuthorReserveRatioAndSyncDeprecationTest`、`SyncLatencyBudgetTest`、`RoleCardConfigTest` 全绿。 |
| AC-2A-06 | 通过 | 新增 `maxExpertToolRounds`（默认 5），在 `AgentGraphGuardrail` 增加 `ExpertRoundLimitException`，在 `AgentTrajectoryRecorder` 增加 `EXPERT_ROUND_LIMIT` 事件，`GraphExpertFactory` 超过轮次上限时优雅收敛该专家且不中断整图 finalize；`ExpertReactRoundLimitTest` 覆盖单专家 6 次调用场景通过。 |
| AC-2A-07 | 通过 | 在 `RoleAgentNarrativeVerifier` 新增 `FactPair`（`CHAPTER` / `SUBJECT` / `STATUS`）及 `extractFactPairs`、`factPairViolation`，接入 `DeliveryFacts` 与 `cellViolation`；`FactPairGroundingPilotTest` 覆盖“高速公路 59.25”与“章节 8”错配拒绝及正确配对放行，`FinalAuthorTrustedDataVerifierTest` 零误杀通过。 |
| AC-2A-08 | 通过 | 完成结果页 U1–U5 改造（`RoleAgentResult.vue`、`RoleAgentWorkspace.vue`、`AgentRunHistory.vue`、`AgentTrajectoryTimeline.vue`、`DrivingAgentPanel.vue`、`labelMaps.js`）：U1 失败态分枝含原因/建议操作/就近重试；U2 交付物为唯一结论源，摘要卡改为导航与范围；U3 优先事项始终渲染含空态文案；U4 单一 NO_DATA 空态与无图运行隐藏轨迹；U5 全量中文标签映射与长报告取消固定高度；前端 `59` 文件 / `794` 用例与 `npm run build` 全绿。 |
| AC-2A-09 | 通过 | 新增 `AgentAsyncSubmitDeduplicator`（`SET NX EX 60`，fingerprint 仅含 `userId:roleCode:agentType:sha256(analysisType|periodDays|focus)` 不含明文敏感词），`AgentAsyncSubmission` 增加 `deduplicated` 标志，重复提交返回同一 `RUNNING` `runId`，终态清理旧键并新建，Redis 异常受控告警并放行；`AgentAsyncSubmitDeduplicatorTest` 全绿。 |
| AC-2A-10 | 通过 | 删除 `JwtUtils.padSecret`，`JWT_SECRET` 为空或 `<32` 字节时启动立即 fail-fast 且报错不回显密钥；默认 `jwt.expire-minutes` 收紧至 `120`；新增 `V20261207__agent_security_hardening.sql` / `R20261207__agent_security_hardening.sql` 添加 `sys_user.token_version`（NOT NULL DEFAULT 0），JWT 写入 `tv` 声明，`JwtAuthFilter` 校验 `tv == user.tokenVersion`（历史无 `tv` 视作 0），`UserCommandService.updateStatus` 递增 `token_version`；`JwtSecurityHardeningTest`、`JwtAuthFilterTest`、`UserCommandServiceTest` 全绿，MySQL 8.0.46 隔离演练正向→回滚→重跑全部通过。 |
| AC-2A-11 | 通过 | 后端全量测试 **1310** 条（0 失败 / 0 错误 / 14 外部环境跳过）+ MySQL 8.0.46 实库 Flyway 12 版本全链 **9/9** 通过（零模式漂移）+ 前端 **59 文件 / 794 用例**全过 + 打包构建全绿；四角色权限与数据范围边界回归全绿。 |
| AC-2A-12 | 通过 | `DrivingAgentResponse` 增加 `adviceTruncated = false`，`AgentGraphExecutionService.studentResponse` 停止写入 160 码点有损截断摘要，保留完整交付文本并兼容历史运行行；`DrivingAgentAdviceNonLossyProjectionTest` 全绿。 |
| AC-2A-13 | 通过 | `SecurityConfig` CORS 改为白名单 `app.cors.allowed-origins`（空值拒绝跨域、禁用 `*`、`allowCredentials=false`）；`RoleAgentSensitiveDataPolicy` 扩展覆盖 YAML/JSON `password`/`api_key`、PEM 私钥、`secret=`/`token=`（含无值后缀）、`mongodb://`、`redis://`；`CorsWhitelistSecurityTest`、`SensitiveDataRedactionHardeningTest`、`RoleAgentRequestParserTest` 全绿；`git diff` 敏感信息扫描无泄露。 |

## 2. 真实测试与构建命令及退出码

1. MySQL 8.0.46 独立演练（`V20261207` 正向 → `R20261207` 回滚 → 重跑 `V20261207`）及本地开发库幂等同步：
   - 结果：退出码 `0`（`jiakao_yidiantong.sys_user` 133 条存量记录均初始化 `token_version = 0`）
2. MySQL 8.0.46 实库 Flyway 12 版本全链（`V20260101` → `V20261207`）与零漂移核对：
   - 命令：`RUN_MYSQL_FLYWAY_TESTS=true mvn -s ../.tools/maven-settings.xml -B test -Dtest=FlywayBaselineSchemaContractTest,RoleAgentIndexMigrationTest,FlywayMySqlIntegrationTest`
   - 退出码：`0`（`Tests run: 9, Failures: 0, Errors: 0, Skipped: 0`，与本地 `jiakao_yidiantong` 0 差异）
3. 后端全量回归测试：
   - 命令（`springboot/`）：`mvn -s ../.tools/maven-settings.xml -B test`
   - 退出码：`0`（`Tests run: 1310, Failures: 0, Errors: 0, Skipped: 14`，含 11 条外部 DashScope/RAG 基线跳过与 3 条已在第 2 项实跑全过的 MySQL 集成测试）
4. 后端打包与迁移产物审计：
   - 命令（`springboot/`）：`mvn -s ../.tools/maven-settings.xml -B package -DskipTests`
   - 退出码：`0`（`springboot/target/jiakao-ydt-server-1.0.0.jar` 内含精确 12 个 `BOOT-INF/classes/db/migration/V*.sql`，不含 `R*.sql` 与主脚本）
5. 前端全量测试与生产构建：
   - 命令（`vue/`）：`npm run test` → 退出码 `0`（`Test Files 59 passed (59), Tests 794 passed (794)`）
   - 命令（`vue/`）：`npm run build` → 退出码 `0`（`✓ built in 16.23s`）

## 3. 提交记录摘要（分支 `fix/agent-correctness-and-security`）

- `523ac15`：窗口统一（T2A-1）、聚合去重/排序/截断（T2A-2）、脏章节清洗与 90 天固定滞留阈值（T2A-3）
- `f526457`：结果页 U1–U5 改造与全量中文标签映射（T2A-8）
- `744150b`：final author 比例预留、同步端点弃用、专家 ReAct 轮次上限、成对事实门禁与 `advice` 去截断（T2A-4~T2A-7）
- `2c8dc26`：异步短窗去重、JWT fail-fast 与 `token_version` 吊销、CORS 白名单、脱敏正则扩展、配置目录更新及全量回归修复（T2A-9~T2A-11）

## 4. 运维上线提醒

- 上线包含 `V20261207__agent_security_hardening.sql`（additive-only）与 `JWT_SECRET` 强校验（≥32 字节）：部署前请务必通过 `scripts/check-env.sh` 校验 `JWT_SECRET` 与 `APP_CORS_ALLOWED_ORIGINS`（同源 Nginx 代理保持为空即可，跨域分离部署显式填白名单）。
- 若需使历史上未含 `tv` 声明的旧 JWT 立即失效，请在维护窗口轮换 `JWT_SECRET` 或统一递增 `sys_user.token_version`。

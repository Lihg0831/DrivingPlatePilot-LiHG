# 商用 SaaS 演进 · 包 6（结构收敛、全链路可观测性与多实例水平扩展就绪）验收证据

| 项目 | 记录 |
|---|---|
| 验收日期 | 2027-01-02（5 里程碑分轨交付、Gate 1 全 7 步实跑门禁、Gate 2 四路独立审校 `0 P0 / 0 P1 / 0 P2` 与两路 Challenger 边缘对抗测试、真实 Microsoft Edge `1280×800` 打包 JAR + Vite 端到端实测收官） |
| 总路线图 | `docs/superpowers/specs/2026-12-28-saas-commercial-evolution-roadmap.md`（§3、§4 包 6 规划） |
| 工程规格 | `SPEC-S6`（包 6 规格说明书，涵盖 `AC-S6-01`–`AC-S6-12` 与 M1–M6 文件所有权边界） |
| 开发分支 | `feat/pkg6-refactor-observability-and-scaling`（基于 `main` `post-saas-pkg5`，包 6 终审 `--no-ff` 合入 `main` 后打锚点标签 `post-saas-pkg6`） |
| 数据库迁移 | **1 份最小严格加性迁移**：`database/migrations/V20261235__saas_pkg6_scaling_lease_and_lifecycle.sql` 与配对回滚 `R20261235__saas_pkg6_scaling_lease_and_lifecycle.sql`（新建 `biz_ai_agent_run_archive`、`biz_chat_message_archive` 2 张 `utf8mb4_unicode_ci` 无外键冷归档表，在 `biz_ai_agent_run` 追加 3 个可空 `lease_*` 列（`@TableField(select = false)` 兼容 schema-lag）及 2 索引，在 `biz_alert_notification`/`biz_chat_message`/`sys_refresh_token` 分别追加 1 索引；严格零 `INSERT INTO`、零外键、零触碰 `biz_review.uk_student_user`；Flyway 链扩展至 **26 份 `V*.sql`**，本地 `jiakao_yidiantong` 已同步至 `v20261235` (`installed_rank=15, success=1`)） |
| 依赖变更 | `springboot/pom.xml`：移除 `cn.hutool:hutool-all`（6 处引用替换为 JDK 17 标准库与既有 `poi-ooxml`），新增 `io.micrometer:micrometer-registry-prometheus` 与 `org.springdoc:springdoc-openapi-starter-webmvc-ui:2.8.15`；`vue/package.json` & `vue/package-lock.json`：彻底卸载 `echarts` 与传递 `zrender`（同步清理 `vue/vite.config.js` 的 `optimizeDeps` / `vendor-charts` 分片） |
| **最终验收结论** | **PASS（`AC-S6-01`–`AC-S6-12` 全 12 项验收通过；冻结资产 0 diff；后端全量 `2,116` tests 0F/0E/26 外部环境门禁跳过 + `-Xmx448m` 黄金集 `v1` `l2` 104/104 & `supervisor` 104/104 零 OOM + MySQL 8.0.46 Flyway 26 版本全链与 `V20261235`/`R20261235` 正反向零漂移 `19/19` + 打包 JAR 精确含 `26 V*.sql` / `0 R*.sql` / `4 golden/v1/` 文件；前端 `153` 文件 / `1,485` tests + Vite `4,398` 模块构建全绿；Gate 2 四路独立审校 `0 P0 / 0 P1 / 0 P2`（Shard 2 2 P1 + 3 P2 已全数闭环）与 Challenger `Pkg6EdgeCaseChallengerTest` `11/11` + `pkg6Challenger.test.js` `10/10` 全绿；真实 Microsoft Edge `1280×800` 打包 JAR + Vite 端到端实测 `0` 控制台报错 / `0` 未捕获异常 / `0` HTTP 4xx/5xx 且捕获 `46` 个 `X-Trace-Id` 响应头）** |

---

## 1. 验收标准逐项核对（`AC-S6-01`–`AC-S6-12`）

| AC 编号 | 交付内容与核验要点 | 关键文件与测试 | 结论 |
|---|---|---|---|
| **AC-S6-01** | 本机无 Redis / 无 Prometheus 抓取器 / 无外部大模型 Key 环境下，后端与前端一键启动并通过全部自动化单测及生产构建。 | 全量后端 Maven（`2,116` tests）、前端 Vitest（`153` 文件 / `1,485` tests）、Vite 生产构建（`4,398` 模块） | **PASS** |
| **AC-S6-02** | 按角色策略模式拆分超千行核心聚合类：`L2GraphExecutionPipeline` 拆分至 `com.jiakao.ydt.agent.graph.l2.strategy.*`（`RoleL2ExecutionStrategy`、`Student/Coach/School/AdminL2PipelineStrategy`、`L2AuthorInvocationSupport`、`L2FallbackTextCatalog`）；`BusinessDashboardAssembler` 拆分至 `com.jiakao.ydt.agent.dashboard.strategy.*`（`Student/Coach/School/AdminDashboardBuilder`、`DashboardAssemblerSupport`）；`ToolResultProjector` 拆分至 `com.jiakao.ydt.agent.graph.l2.projection.*`（`StudentFactsProjector`、`RoleFactsProjector`、`CoachSchoolV2FactsProjector`、`ProjectionSanitizer`）。保留 100% 公开签名与构造器兼容，`golden/v1/` `l2` 与 `supervisor` 零回归。 | `L2GraphExecutionPipeline.java`、`BusinessDashboardAssembler.java`、`ToolResultProjector.java`、3 个 `strategy`/`projection` 子包、黄金集 `-Xmx448m` 双模式 `104/104` | **PASS** |
| **AC-S6-03** | 拆分前端 4 个超长核心 SFC：`SchoolDiscoverySection.vue`（拆出 `SchoolRankPanel`/`CoachRankPanel`/`ReviewCarouselPanel`/`SchoolDetailDialog` + `useReviewMarquee.js`，严守零 `@/api/` 导入与 CSS 契约）；`VenueList.vue`（拆出 `VenueFormDialog`/`RouteFormDialog`/`RouteMapDialog`/`VenueMapPreviewDialog` + `useVenueManagement.js`）；`AiChatPanel.vue`（拆出 `AiChatMessageBubble`/`AiChatWelcomePrompts`/`AiChatInputBar` + `useAiChatScroll.js`）；`ExamRegistration.vue`（拆出 `ExamReadinessCard`/`ExamCreateDialog`/`ExamOfficialInfoCard` + `useExamRegistrations.js`，保留具名导出 `resetOfficialInfoCache`）。全部既有源码选择器与 `wrapper.vm.*` 契约单测全绿。 | 4 个主 SFC + 14 个子组件 + 4 个 Composable、`SchoolDiscoverySection.test.js`、`AiChatPanel.test.js`、`VenueList.test.js`、`ExamRegistration.test.js`、`P2AuditFixesFrontend.test.js` | **PASS** |
| **AC-S6-04** | 新增零依赖纯 SVG 交互柱状图组件 `DashboardStatusBarChart.vue` 替换 `Dashboard.vue` 全站最后一处 ECharts（支持 `isDark` 深浅色 `#2563eb`/`#3b82f6` 配色切换与鼠标悬停/键盘聚焦 Tooltip）；彻底卸载 `vue/package.json` & `package-lock.json` 中 `echarts`/`zrender` 并清理 `vite.config.js` 的 `optimizeDeps` 与 `vendor-charts` 分片。 | `DashboardStatusBarChart.vue`、`DashboardStatusBarChart.test.js`（5/5）、`Dashboard.vue`、`Dashboard.test.js`、`ReviewAppealGovernance.test.js`、`vite.config.js`、`vite.config.test.js` | **PASS** |
| **AC-S6-05** | 从 `springboot/pom.xml` 移除 `cn.hutool:hutool-all`，将全部 6 处使用（`AmapSigUtil`、`AmapDirectionService`、`AmapGeocodeService`、`OfficialExamScheduleService`、`MockExamStatsTool`、`QuestionController`）替换为 JDK 17 标准库（`HttpClient`/`MessageDigest`/`HexFormat`/Jackson `ObjectMapper`）与既有 `poi-ooxml`；全仓 `cn.hutool` 出现次数为 `0`。 | `springboot/pom.xml`、6 个业务类、`AmapDirectionServiceP1Test`、`AmapGeocodeServiceP1Test`、`QuestionControllerExcelImportTest` | **PASS** |
| **AC-S6-06** | 安全退役阶段 6 保留满周期的 `@Deprecated` 同步 Agent HTTP 入口：`DrivingAgentController#advice`（`POST /ai/driving-agent/advice`）与 `RoleAgentController#analyze`（`POST /ai/role-agent/analyses`），同步移除前端 `vue/src/api/ai.js` 死包装（`drivingAgentAdvice`、`runRoleAgentAnalysis`）与 `useAgentRunSession.js` 同步调用路径；保留内部服务方法供 `GoldenSetEvaluationIT` 使用，同步更新前后端单测。 | `DrivingAgentController.java`、`RoleAgentController.java`、`vue/src/api/ai.js`、`useAgentRunSession.js`、`DrivingAgentControllerTest`、`RoleAgentControllerTest`、`RoleAgentEndpointSecurityTest`、`AiControllerGuardTest`、`FinalAuthorReserveRatioAndSyncDeprecationTest` | **PASS** |
| **AC-S6-07** | 接入 `micrometer-registry-prometheus`，暴露 `/api/actuator/prometheus`（默认需 `ADMIN`，受 `APP_OBSERVABILITY_PROMETHEUS_PUBLIC` 控制；Nginx 网关层进一步限制仅回环与内网段可访问）；通过 `ApiEnvelopeResponseAdvice` + `ApiEnvelopeMetricsFilter` + `AiObservabilityMetrics` 输出按 `R.code` 统计的 `ydt.api.responses` / `ydt.api.latency` 及 `ydt.llm.ttft`、`ydt.agent.run.duration`、`ydt.llm.tokens`、`ydt.agent.runs`、`ydt.agent.degraded.ratio`。 | `ObservabilityProperties.java`、`ApiEnvelopeMetricsFilter.java`、`ApiEnvelopeResponseAdvice.java`、`AiObservabilityMetrics.java`、`SecurityConfig.java`、`Pkg6EndToEndAcceptanceTest`（12/12） | **PASS** |
| **AC-S6-08** | 升级 `logback-spring.xml`（严格保留 `base.xml`、`CONSOLE` 阈值过滤器、`FILE` appender 与 `SensitiveDataLogbackFilter`），新增 `StructuredJsonEncoder` / `StructuredJsonLoggingCustomizer`（受 `LOG_JSON_ENABLED` 控制输出带脱敏的单行 JSON）与 `logging.pattern.level: "%5p [%X{traceId:-}]"`；`TraceContextFilter` + `TraceMdcSupport` + `AsyncConfig` 实现 `traceId` 透传至 HTTP、`X-Trace-Id` 响应头、`@Async`/自定义线程池、SSE（`AiChatController`/`QuestionTutorService`/`AgentGraphAsyncExecutor`）及 WebSocket（`ChatWsHandshakeInterceptor`/`ChatWebSocketHandler`）。 | `logback-spring.xml`、`TraceContextFilter.java`、`TraceMdcSupport.java`、`AsyncConfig.java`、`StructuredJsonEncoder.java`、`StructuredJsonLoggingCustomizer.java`、`BootLoggingDefaultsPreservedTest`、`ProductionLoggingConfigurationTest` | **PASS** |
| **AC-S6-09** | 接入 `springdoc-openapi-starter-webmvc-ui:2.8.15`（兼容 Boot 3.5.16），通过 `OpenApiConfig` 暴露 `01-public-auth`、`02-ai-copilot`、`03-teaching-exam-im`、`04-billing-payments`、`05-admin-governance` 5 组 REST API 文档；受 `APP_OPENAPI_ENABLED`（本地 `true`、生产 Compose 默认 `false`）与 `SecurityConfig` `APP_OPENAPI_PUBLIC`（默认 `false` 需 `ADMIN`）双开关控制。 | `OpenApiConfig.java`、`SecurityConfig.java`、`SecurityConfigObservabilityTest`、`Pkg6EndToEndAcceptanceTest` | **PASS** |
| **AC-S6-10** | 刷新 `docs/adr/0001-single-instance-and-scaling-prerequisites.md` 全站进程内状态清单与多实例边界；落地 4 项 SPI + Redis 7 协同实现（`APP_SCALING_REDIS_ENABLED=false` 时零报错优雅降级本地）：① `RealtimeFanout`（`InProcessRealtimeFanout` / `RedisPubSubRealtimeFanout` 覆盖 IM 帧广播、跨节点踢线与预警 SSE）；② `RedisLuaRateLimitCounterStore`（`@Primary` Lua `INCR`+`PEXPIRE`，统一接入 `PublicRateLimitGuard` 与 `AiRequestGuard`）；③ `AgentAsyncQueueCoordinator`（`Local` / `RedisAgentAsyncQueueCoordinator` ZSet+Lua 全局并发槽位 + `biz_ai_agent_run.lease_*` 10s 守护续约 + `AgentLeaseRecoveryScheduler` 30s 孤儿回收，保留 `AgentGraphAsyncExecutorHandoffTest`）；④ `AgentModelCacheInvalidator`（Redis Pub/Sub 跨节点模型缓存驱逐）。 | `com.jiakao.ydt.realtime.*`、`RedisLuaRateLimitCounterStore.java`、`AiRequestGuard.java`、`AgentAsyncQueueCoordinator.java`、`AgentLeaseRecoveryScheduler.java`、`AgentModelCacheInvalidator.java`、`docs/adr/0001-single-instance-and-scaling-prerequisites.md`、`AgentAsyncQueueCoordinatorTest`、`RedisLuaRateLimitCounterStoreTest`、`AgentModelCacheInvalidatorTest` | **PASS** |
| **AC-S6-11** | 交付可配置、可开关、分批限速（防锁表）与 Redis `SET NX EX 600` 分布式防重入的高频表周期归档清理任务 `TableLifecycleArchiverService` + `TableLifecycleScheduler` + `LifecycleAdminController`（`POST /api/admin/lifecycle/run`），覆盖 `biz_ai_agent_run`（归档+清理）、`biz_mock_exam_session`、`biz_alert_notification`、`sys_refresh_token`（拆双索引防 `OR` 扫表）与 `biz_chat_message`（归档+清理并保留群精华 `is_pinned_essence=0`）；打通 `@AuditLog(module="LIFECYCLE", action="TABLE_LIFECYCLE_RUN")` 及 `AuditAndModeration.vue` 中文映射。 | `com.jiakao.ydt.lifecycle.*`、`AuditAndModeration.vue`、`AuditAndModeration.test.js`、`TableLifecycleArchiverServiceTest`、`Pkg6EndToEndAcceptanceTest` | **PASS** |
| **AC-S6-12** | 交付 `V20261235` + `R20261235` 在真实 MySQL 8.0.46 隔离库通过 26 版本全链正向及回滚重放零漂移验证（19/19 PASS）且本地 `jiakao_yidiantong` 同步至 `v20261235`；同步更新 `.env.example`、`deploy/.env.deploy.example`、`deploy/docker-compose.yml`、`deploy/nginx.conf`、`deploy/host-nginx.conf`、`docs/adr/0001-*`、`docs/adr/0003-*`、`AGENTS.md`、`CODEBUDDY.md`；打包 JAR + Vite + Edge `1280×800` E2E 全绿；`--no-ff` 合并 `main` 并打附注标签 `post-saas-pkg6` 推送 `origin`。 | `V20261235` / `R20261235`、`FlywayMySqlIntegrationTest`、`Pkg6MigrationContractTest`、`NginxGatewayConfigContractTest`、本验收证据及交接文档 | **PASS** |

---

## 2. Gate 1 真实命令与浏览器验证记录（`GATE_RESULT.md`）

| 步骤 | 验证项 | 命令与范围 | 退出码 | 实测结果 |
|---:|---|---|---:|---|
| 1 | 冻结资产与依赖扫描 | `git diff --stat main -- ...`（`golden/v1/`、`agent-graphs.yml`、`HomeChatToolCatalog.java`、`BizAiMessage.java`）+ `Select-String` 检查 `cn.hutool`、`echarts`/`zrender`、`ALTER TABLE` | `0` | **PASS**：所有冻结路径 **0 diff**；`pom.xml` 与 `src/main/java/**` 含 **0** 处 `cn.hutool`；`vue/package.json`、`package-lock.json`、`vite.config.js` 含 **0** 处 `echarts`/`zrender`；`src/main/java/**` 含 **0** 处 `ALTER TABLE` |
| 2 | 后端全量 Maven 单测 | `springboot/`：`mvn -s ../.tools/maven-settings.xml test` | `0` | **PASS**：**Tests run: `2,116`, Failures: `0`, Errors: `0`, Skipped: `26`**（26 跳过项为受控环境门禁 IT，已于步骤 3/4 显式实跑；含 `Pkg6EndToEndAcceptanceTest` `12/12`、`Pkg6EdgeCaseChallengerTest` `11/11`、`AgentGraphAsyncExecutorHandoffTest` `2/2`） |
| 3A | `-Xmx448m` 黄金集回归（`l2`） | `springboot/`：`$env:RUN_GOLDEN_EVAL="true"; mvn -s ../.tools/maven-settings.xml test -Pgolden-eval "-Dgolden.orchestration=l2" "-Dgolden.mode=auto"` | `0` | **PASS**：**`104/104` passed (`0` failed)**；`factConsistencyRate=1.0`、`sectionCompletenessRate=1.0`、`emptyStateAccuracy=1.0`、`unauthorizedPassCount=0`、`oomObserved=false`（`heapRatioTo448m=0.1346`，堆峰值 `63,245,856` bytes） |
| 3B | `-Xmx448m` 黄金集回归（`supervisor`） | `springboot/`：`$env:RUN_GOLDEN_EVAL="true"; mvn -s ../.tools/maven-settings.xml test -Pgolden-eval "-Dgolden.orchestration=supervisor" "-Dgolden.mode=auto"` | `0` | **PASS**：**`104/104` passed (`0` failed)**；`factConsistencyRate=1.0`、`sectionCompletenessRate=1.0`、`emptyStateAccuracy=1.0`、`unauthorizedPassCount=0`、`oomObserved=false`（`heapRatioTo448m=0.1521`，堆峰值 `71,447,240` bytes） |
| 4 | MySQL 8.0.46 Flyway 26 版本全链与隔离演练 | 同步本地 `jiakao_yidiantong` 至 `v20261235` + `$env:RUN_MYSQL_FLYWAY_TESTS="true"; mvn -s ../.tools/maven-settings.xml test "-Dtest=FlywayBaselineSchemaContractTest,FlywayMySqlIntegrationTest,Pkg6MigrationContractTest"` | `0` | **PASS**：本地 `jiakao_yidiantong` 同步至 `v20261235`（`installed_rank=15, success=1`）；**`19/19` tests passed**（`FlywayBaselineSchemaContractTest` `4/4`、`FlywayMySqlIntegrationTest` `13/13` 零模式漂移与 `V20261235`/`R20261235` 正向/回滚/重放演练、`Pkg6MigrationContractTest` `2/2`） |
| 5 | 打包 JAR 归档审计 | `springboot/`：`mvn -s ../.tools/maven-settings.xml package -DskipTests` + `jar tf springboot/target/jiakao-ydt-server-1.0.0.jar` | `0` | **PASS**：`BUILD SUCCESS`；JAR 内精确包含 **`26` `V*.sql`**（`V20260101`..`V20261235`）、**`0` `R*.sql`**、**`4` `golden/v1/` 文件**（`5` 条目含目录） |
| 6 | 前端 Vitest 与 Vite 生产构建 | `vue/`：`npx.cmd vitest run` & `npm.cmd run build` | `0` | **PASS**：**`153` test files passed (`153`) \| `1,485` tests passed (`1,485`)**（含 `DashboardStatusBarChart.test.js` `5/5` 与 `pkg6Challenger.test.js` `10/10`）；Vite 生产构建 **`4,398` 模块**（`18.79s`），零 `echarts`/`vendor-charts` 分片 |
| 7 | 真实 Microsoft Edge `1280×800` E2E（打包 JAR + Vite） | 打包 JAR（`--spring.profiles.active=dev`，隔离临时库 `jiakao_pkg6_e2e_verify`，结束清理）+ Vite（`127.0.0.1:15173`）+ Playwright Microsoft Edge（`1280×800`） | `0` | **PASS**：首页 `/`（`SchoolDiscoverySection`/`ReviewCarouselPanel`/`AiChatPanel`）、`/app/dashboard`（`0` canvas、纯 SVG 渲染、悬停 Tooltip `"已通过 招生 1 预约 0 报考 0"`、切暗色 `#2563eb`→`#3b82f6`）、`/app/venues`、`/app/exam-reg`、`/app/audit-logs`（`数据生命周期` / `执行高频表归档清理` 来自真实 `POST /api/admin/lifecycle/run`）；匿名 `/api/actuator/prometheus` & `/api/v3/api-docs` 返回 HTTP 200 `{code: 401}`，ADMIN 返回 Prometheus 文本（含 `ydt_api_responses_total`）与 OpenAPI `3.1.0` JSON；全链路捕获 **`46` 个 `X-Trace-Id` 响应头**；**`0` 控制台报错 / `0` 未捕获异常 / `0` HTTP 4xx/5xx** |

---

## 3. Gate 2 独立审校与 Challenger 边缘加固闭环摘要

1. **四路独立代码审校最终结论（`0 P0 / 0 P1 / 0 P2`）**：
   - Reviewer 1（M1 后端结构收敛 + Hutool 瘦身 + 同步退役）：**`0 P0 / 0 P1 / 0 P2`**，确认全部角色策略类保持公开签名兼容、无 `cn.hutool` 残留且同步 HTTP 入口已彻底下线。
   - Reviewer 2（M2 可观测性 + OpenAPI + 日志脱敏）：初审发现 2 个 P1（`TraceContextFilter` / `AsyncConfig` 边缘链路传播与安全细节）与 3 个 P2（含冗余 `app.observability.openapi-enabled` 键清理），经 M2 与 M5 返工修复并通过复审后收口为 **`0 P0 / 0 P1 / 0 P2`**。
   - Reviewer 3（M3 数据库 + 多实例 SPI + 生命周期归档）：**`0 P0 / 0 P1 / 0 P2`**，确认 `V20261235` 严格加性、`@TableField(select = false)` 兼容 schema-lag、Redis 熔断 30s 冷却降级安全与归档不破坏群精华。
   - Reviewer 4（M4 前端大 SFC 拆分 + 纯 SVG + ECharts 移除）：**`0 P0 / 0 P1 / 0 P2`**，确认源码选择器/零 API 导入/`wrapper.vm.*`/`resetOfficialInfoCache` 契约全数保留且 `echarts` 彻底卸载。
2. **两路 Challenger 边缘对抗测试**：
   - **后端 Challenger**：`Pkg6EdgeCaseChallengerTest` **`11/11` PASS**（及全量观测/周期回归共 **`81/81` PASS**），实证对抗 `X-Trace-Id` 非法超长头注入防穿透、JSON 日志单行转义与敏感字段脱敏、`RateLimitCounterStore` Redis 故障熔断无缝回退、`AgentAsyncQueueCoordinator` 满槽与过期续约恢复、`TableLifecycleArchiverService` 群精华保留与分批停顿限速、`SandboxResetService` 包含归档表清理等边缘路径。
   - **前端 Challenger**：`pkg6Challenger.test.js` **`10/10` PASS**（全量前端 **`153` 文件 / `1,485` tests PASS**），实证对抗 `DashboardStatusBarChart.vue` 空数组/单类别/超大差值/`isDark` 切换/键盘导航与防 NaN 坐标、拆分后 `SchoolDiscoverySection`/`VenueList`/`AiChatPanel`/`ExamRegistration` 极限空态与错误恢复、以及 `AuditAndModeration.vue` 生命周期模块中文渲染。

---

## 4. 运维开关与多实例部署指引

1. **全链路可观测性与 JSON 日志**：
   - `MANAGEMENT_ENDPOINTS_INCLUDE=health,info,prometheus`（默认暴露 `/api/actuator/health`、`/api/actuator/info`、`/api/actuator/prometheus`）；
   - `APP_OBSERVABILITY_PROMETHEUS_PUBLIC=false`（生产默认需 `ADMIN` 角色；Nginx 网关对 `/api/actuator/prometheus` 进一步限制仅回环与私有内网段）；
   - `LOG_JSON_ENABLED=false`（本地默认人眼可读 + `[traceId]`；生产集中式日志开启 `LOG_JSON_ENABLED=true` 输出经 `SensitiveDataLogbackFilter` 与 `StructuredJsonEncoder` 双重脱敏的单行 JSON）。
   - *运维备注*：当类路径含 `spring-boot-starter-data-redis` 而本地未起 Redis 时，若仅做本地无 Redis 启动测试且需 `/api/actuator/health` 返回 `UP`，可配置 `MANAGEMENT_HEALTH_REDIS_ENABLED=false`（不影响业务层 30s 熔断优雅降级）。
2. **SpringDoc OpenAPI 文档**：
   - 本地开发默认 `APP_OPENAPI_ENABLED=true`、`APP_OPENAPI_PUBLIC=false`（需 `ADMIN` 访问 `/api/v3/api-docs/**` 与 `/api/swagger-ui/**`）；
   - 生产 Compose（`deploy/docker-compose.yml` / `deploy/.env.deploy.example`）默认双关闭：`APP_OPENAPI_ENABLED=false`、`APP_OPENAPI_PUBLIC=false`。
3. **多实例 Redis 协同与表生命周期归档**：
   - 本地默认 `APP_SCALING_REDIS_ENABLED=false`（与 `SPRING_CACHE_TYPE=simple` 对齐）；生产 Compose 默认 `APP_SCALING_REDIS_ENABLED=true`（复用已有 Redis 7 服务，不引入额外付费中间件）；
   - 全局 Agent 并发可通过 `APP_SCALING_AGENT_GLOBAL_MAX_CONCURRENCY` 限制（`<=0` 默认取 `workers + queueCapacity` 即 `12`），租约 TTL `45s` / 续约心跳 `10s`；
   - 高频表冷热归档默认每日 `03:30`（`APP_LIFECYCLE_CRON=0 30 3 * * ?`）按 `500` 条/批限速执行（`APP_LIFECYCLE_ENABLED`、`APP_LIFECYCLE_ARCHIVE_ENABLED` 及各表保留天数均可配）。
   - 完整多实例部署剩余外部边界（会话粘性/优雅下线、共享 S3/MinIO 与 Qdrant、`FLYWAY_ENABLED=false` 预发布迁移）详见 [ADR-0001](../../adr/0001-single-instance-and-scaling-prerequisites.md) 与 [ADR-0003](../../adr/0003-configuration-catalog.md)。

---

## 5. 商用 SaaS 演进总路线图（包 1–6）全部收官总览

至此，总路线图 [2026-12-28-saas-commercial-evolution-roadmap.md](../specs/2026-12-28-saas-commercial-evolution-roadmap.md) 规划的全部 6 个商用演进包均已完成开发、门禁验收并合入 `main`：

| 演进包 | 核心交付能力 | 迁移版本 | 合并锚点 | 验收证据 |
|---|---|---|---|---|
| **包 1** | 安全准入（驾校/教练审核与邀请码）、Refresh 令牌轮换、SVG 验证码与防爆破、QQ 邮箱找回密码、统一限流、身份证 AES-GCM+盲索引、编程式 `@AuditLog`、内容风控与 CI 三段门禁 | `V20261230` | `post-saas-pkg1` | [包 1 验收证据](2026-12-28-pkg1-security-governance-gateway-ci-verification.md) |
| **包 2** | 统一 `ObjectStorageService` SPI（本地磁盘 + JDK 17 SigV4 S3/MinIO）、Magic Byte 与短时签名 URL、IM 富媒体/语音、公安部 162 号令执法校验、排班请假与车辆台账、换教练/退学流转与分阶段评价申诉 | `V20261231` | `post-saas-pkg2` | [包 2 验收证据](2026-12-29-pkg2-storage-media-im-and-teaching-ops-verification.md) |
| **包 3** | 班型套餐、全款/分期精准拆单、支付自动建档与电子协议归档、`PaymentGateway` SPI（支付宝 PC/WAP/RSA2 回调/对账/退款 + 沙箱降级）、退学自动退款钩子与平台虚拟分账台账 | `V20261232` | `post-saas-pkg3` | [包 3 验收证据](2026-12-30-pkg3-packages-billing-and-alipay-verification.md) |
| **包 4** | 多车型与地区/标志手势题库、断点续刷与 26 周热力图、原生语音听题、纯 SVG 科二点位模拟、`375×812` 深度移动 H5+PWA 离线同步、`.ics` 日程导出与邮件/SSRF 防护 Webhook 站外提醒 | `V20261233` | `post-saas-pkg4` | [包 4 验收证据](2026-12-31-pkg4-multi-license-sim-mobile-pwa-verification.md) |
| **包 5** | AI FinOps 成本计量与日/月预算软硬熔断、Gemini 同族智能分级路由、管理员 104 条黄金评测竞技场与四象限图、纯 JDK 17 Qdrant 双集合适配器、`dev/demo` 沙箱一键重置与五角色快切 | `V20261234` | `post-saas-pkg5` | [包 5 验收证据](2027-01-01-pkg5-ai-finops-eval-arena-and-qdrant-verification.md) |
| **包 6** | 后端/前端超千行核心组件拆分收敛、全站卸载 ECharts 换纯 SVG、移除 `hutool-all` 与退役 `@Deprecated` 同步入口、Micrometer/Prometheus + JSON 日志 `traceId` + SpringDoc OpenAPI、Redis 7 多实例协同 SPI 与高频表冷热归档 | `V20261235` | `post-saas-pkg6` | 本文档 |

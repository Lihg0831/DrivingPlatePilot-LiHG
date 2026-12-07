# 阶段 2B（SPEC-02B：应用架构与运维清债）验收证据

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-07 |
| 规格依据 | `docs/refactor-specs/03-阶段2B-应用架构与运维.md` v1.2 |
| 开发分支 | `chore/app-architecture-and-ops` |
| 回滚锚点 | `post-agent-model-config`（阶段 1 合并锚点） |

## 1. 验收标准逐条核验

| AC | 结论 | 实证摘要 |
|---|---|---|
| AC-2B-01 | 通过 | Flyway 9.22.3（`flyway-core` + `flyway-mysql`）在真实 MySQL 8.0.46 空库执行全链 11 个迁移（`V20260101` → `V20261124`，含 `DELIMITER $$` 存储过程）成功，耗时 1.63s，`FlywayMySqlIntegrationTest` 3/3 通过；打包 JAR 仅含 `BOOT-INF/classes/db/migration/V*.sql`（11 个）且不含 `R*.sql` 与主脚本 `jiakao_yidiantong.sql`。 |
| AC-2B-10 | 通过 | `database/tools/extract_baseline_schema.py` 从 `database/jiakao_yidiantong.sql` 机械提取 16 个 `CREATE TABLE` 生成 `database/migrations/V20260101__baseline_schema.sql`，无 `INSERT`/`DROP`/`SET`/`ALTER`/Navicat 注释；`FlywayBaselineSchemaContractTest` 4/4 通过；空库全链结构与本地存量库 `jiakao_yidiantong`（21 张表）列、类型、可空性、默认值、索引 diff 为 **0 差异**。 |
| AC-2B-02 | 通过 | 已删除 `ExamRouteSchemaInitializer.java`，`FlywayBaselineSchemaContractTest.noProductionJavaCodeExecutesStartupAlterTableDdl` 扫描全部生产 Java 源码确认 0 处 `ALTER TABLE`。 |
| AC-2B-03 | 通过 | 5 个写路径 Controller（`AppointmentController`、`TrainingController`、`ExamRegistrationController`、`SchoolController`、`UserController`）已将业务逻辑、归属校验、状态机、锁与 `@Transactional` 下沉至对应 `*CommandService`，HTTP 路由/DTO/`@PreAuthorize` 保持兼容；新增 5 组 CommandService 单测 + 原 Controller 与缓存测试全部通过。 |
| AC-2B-04 | 通过 | 新增 `docs/adr/0003-configuration-catalog.md`（明确 5 层优先级、同键多消费者及 `ai.model.*`/`rag.model` 无消费者标注）；消除 `deploy/docker-compose.yml` 硬编码开关字面量；对齐 `.env.example` 与 `deploy/.env.deploy.example`；新增 `scripts/check-env.sh` 校验必填变量且不打印值。 |
| AC-2B-05 | 通过 | 引入 `spring-boot-starter-actuator`，仅暴露 `health,info`，`show-details=never`，放行 `GET /actuator/health` 与 `/actuator/info`；`ActuatorHealthContractTest` 验证匿名访问健康端点不泄露敏感信息，`/actuator/env`、`/actuator/beans`、`/actuator/configprops` 不可获取运行细节；`deploy/docker-compose.yml` 已补 backend healthcheck 与 frontend `condition: service_healthy`。 |
| AC-2B-06 | 通过 | `RagContextAssembler` 与 `OpenAiChatService` 在 `AI_RAG_ENABLED=false` 或向量检索异常时于同步和流式响应 `capabilities` 输出 `RAG_UNAVAILABLE`，RAG 正常返回 `sources` 时不输出；前端 `useAiChatSession.js` + `AiChatPanel.vue` 仅在命中 `RAG_UNAVAILABLE` 时展示“本次回答未引用题库证据”；前后端单测全绿。 |
| AC-2B-07 | 通过 | `application.yml` 修正 `spring.jackson.date-format: yyyy-MM-dd HH:mm:ss`（`Asia/Shanghai`），新增 `JacksonDateTimeConfig` 统一 `LocalDateTime` 序列化并兼容空格与 ISO-8601 反序列化；`JacksonDateFormatContractTest` 验证 `Date` 与 `LocalDateTime` 均满足契约。 |
| AC-2B-08 | 通过 | 新增 `scripts/build-backend.sh`、`scripts/build-frontend.sh`、`scripts/build-all.sh`（fail-fast，产物固定输出 `artifacts/backend.jar` 与 `artifacts/frontend-dist/`，不含本机 settings 路径，不打印环境变量），全部通过 `bash -n` 语法校验。 |
| AC-2B-09 | 通过 | 已落盘 `docs/adr/0001-single-instance-and-scaling-prerequisites.md`、`docs/adr/0002-http-200-unified-envelope.md`、`docs/adr/0003-configuration-catalog.md`，并在 `README.md` 引用。 |

## 2. 真实测试与构建命令及退出码

1. 真实 MySQL 8.0.46 Flyway 空库全链 + 漂移核对 + 存量库 baseline + 失败路径验证：
   - 命令：`RUN_MYSQL_FLYWAY_TESTS=true mvn -s ../.tools/maven-settings.xml -B test -Dtest=FlywayBaselineSchemaContractTest,RoleAgentIndexMigrationTest,FlywayMySqlIntegrationTest`
   - 退出码：`0`（`Tests run: 8, Failures: 0, Errors: 0, Skipped: 0`）
2. 后端全量回归测试：
   - 命令（`springboot/`）：`mvn -s ../.tools/maven-settings.xml -B test`
   - 退出码：`0`（`Tests run: 1280, Failures: 0, Errors: 0, Skipped: 14`，其中 11 条为既有基线外部环境跳过、3 条为需显式开关 `RUN_MYSQL_FLYWAY_TESTS=true` 的真实 MySQL 集成测试，已在第 1 项实跑全过）
3. 后端打包：
   - 命令（`springboot/`）：`mvn -s ../.tools/maven-settings.xml -B package -DskipTests`
   - 退出码：`0`（产出 `springboot/target/jiakao-ydt-server-1.0.0.jar`）
4. 前端全量测试与生产构建：
   - 命令（`vue/`）：`npm run test` → 退出码 `0`（`58 passed / 58 files, 776 passed / 776 tests`）
   - 命令（`vue/`）：`npm run build` → 退出码 `0`（`✓ built in 15.79s`）
5. Shell 脚本语法检查：
   - 命令：`bash -n scripts/*.sh` → 退出码 `0`

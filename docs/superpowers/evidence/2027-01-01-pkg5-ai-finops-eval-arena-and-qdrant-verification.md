# 商用 SaaS 演进 · 包 5（AI FinOps 成本治理与分级路由、管理员黄金评测竞技场、Qdrant 向量库与 `dev/demo` 沙箱）验收证据

| 项目 | 记录 |
|---|---|
| 验收日期 | 2027-01-01（详细设计、5 里程碑分轨交付、Gate 1 全量门禁、Gate 2 独立审校与 Challenger 边缘对抗测试、真实 Microsoft Edge `1280×800` 双 Profile E2E 收官） |
| 总路线图 | `docs/superpowers/specs/2026-12-28-saas-commercial-evolution-roadmap.md` |
| 工程规格 | `C:\Users\ASUS\.gemini\antigravity\brain\1b54b42d-bfe4-4351-96a9-15029c98f220\scratch\.agents\teamwork\orchestrator\SPEC.md`（v1.1） |
| 开发分支 | `feat/pkg5-ai-finops-eval-arena-and-qdrant`（基于 `main` `post-saas-pkg4`，包 5 终审 `--no-ff` 合入 `main` 后打锚点标签 `post-saas-pkg5`） |
| 数据库迁移 | **1 份加性迁移**：`database/migrations/V20261234__saas_pkg5_finops_eval_and_rag.sql` 与配对回滚 `R20261234__saas_pkg5_finops_eval_and_rag.sql`（Strictly Additive-Only 新建 `sys_ai_finops_config`、`sys_ai_model_pricing`、`biz_ai_usage_ledger`、`biz_ai_eval_run`、`biz_ai_eval_case_result` 共 **5 张 `utf8mb4_unicode_ci` 无外键表**，零 `INSERT INTO`、零 `ALTER TABLE`、零触碰 `biz_review.uk_student_user`；Flyway 链扩展至 **25 份 `V*.sql`**，本地 `jiakao_yidiantong` 已同步至 `v20261234`） |
| 依赖变更 | `springboot/pom.xml`：**0 新增 Java 依赖**（仅 `<build><resources>` 新增 `src/test/resources/golden` 只读资源映射以供 JAR 读取 `golden/v1/`）；`vue/package.json` 与 `vue/package-lock.json`：**0 新增前端依赖**（0 diff） |
| **最终验收结论** | **PASS（`AC-S5-01`–`AC-S5-12` 全 12 项验收通过；MySQL 8.0.46 隔离库 25 版本全链、本地零漂移与 `V20261234`/`R20261234` 正反向重放 19/19 PASS；后端全量 2052 tests 0F/0E/25 外部跳过 + 打包 JAR 精确含 25 `V*.sql` / 0 `R*.sql` / 5 `golden/v1/` 资产；前端全量 151 文件 / 1471 tests + Vite 4924 模块构建全绿；Gate 2 后端/前端独立审校 0 P0 / 0 P1 且 Challenger `Pkg5EdgeCaseChallengerTest` 7/7 + `pkg5Challenger.test.js` 7/7 全绿；真实 Microsoft Edge `1280×800` 默认与 `dev` 沙箱双 Profile E2E 0 控制台报错 / 0 未捕获异常 / 0 HTTP 4xx/5xx 全绿）** |

---

## 1. 验收标准逐项核对（`AC-S5-01`–`AC-S5-12`）

| AC 编号 | 交付内容与核验要点 | 关键文件与测试 | 结论 |
|---|---|---|---|
| **AC-S5-01** | `V20261234` 与 `R20261234` 在真实 MySQL 8.0.46 隔离库完成 25 版本全链正向迁移、5 张新表 `utf8mb4_unicode_ci` 零外键零 `INSERT` 核验（`biz_review.uk_student_user` 完好）、`R20261234` 回滚零漂移及重放零漂移演练（19/19 PASS）；本地 `jiakao_yidiantong` 已同步至 `v20261234`（`installed_rank=14, success=1`）且与全新空库零模式漂移。 | `V20261234__saas_pkg5_finops_eval_and_rag.sql`、`R20261234__saas_pkg5_finops_eval_and_rag.sql`、`YdtApplication.java`、`FlywayBaselineSchemaContractTest`（4/4）、`FlywayMySqlIntegrationTest`（12/12）、`Pkg5MigrationContractTest`（3/3） | **PASS** |
| **AC-S5-02** | `FinopsUsageService` 与 `AdminFinopsController`（`/admin/ai-finops`）按角色/功能模块统计每日 Token 与人民币估算费用；Supervisor 多智能体运行结束读取 `ROUTE`/`MODEL` 事件按 `(model, usageSource)` 分组计费零重复，严格区分 `PROVIDER`/`ESTIMATE`/`MIXED`；支持可配置单价表（精确 > 最长前缀 > `default` > 内置只读兜底）新增/覆盖与删除。 | `FinopsUsageService.java`、`AdminFinopsController.java`、`AgentRunPersistenceService.java`、`AiFinopsTab.vue`、`vue/src/api/finops.js`、`FinopsUsageServiceTest`、`AdminFinopsControllerTest`、`AiFinopsTab.test.js` | **PASS** |
| **AC-S5-03** | `FinopsBudgetGuard` 在全站 LLM 调用前汇总北京时间自然日/自然月已消费金额：达软预警比例（默认 80%）触发 `SOFT_WARN` 并按自然日+周期去重向管理员推送站内预警；达硬阈值熔断时记录 `budget_blocked=1` 并全站（含 `HomeChatAgentService`/`OpenAiChatService`/`QuestionTutorService` SSE 推送 `delta`+`done` 与 `DegradedReasonCodeMapper` `FINOPS_BUDGET_EXCEEDED`）优雅返回非空中文确定性降级响应（HTTP 200，无 500/空白）；`EMBEDDING` 仅计量不熔断。 | `FinopsBudgetGuard.java`、`DegradedReasonCodeMapper.java`、`HomeChatAgentService.java`、`OpenAiChatService.java`、`QuestionTutorService.java`、`FinopsBudgetGuardTest`、`Pkg5EdgeCaseChallengerTest` | **PASS** |
| **AC-S5-04** | 自动分级模型路由在 `application.yml` 默认开启（`AI_AGENT_MODEL_TIERING_ENABLED=true`、`AI_FINOPS_TIERING_ENABLED=true`），同时保持 Java POJO 安全默认与 `/app/agent-model-settings` 6 作用域（`GLOBAL`/`STUDENT`/`COACH`/`SCHOOL`/`ADMIN`/`HOME_CHAT`/`RAG_EMBEDDING`）+ `AgentModelRunPin` 契约零破坏；`FinopsModelTierRouter` 实施 Gemini 同族路由（`gemini-2.5-flash-lite`/`flash`/`pro`）与 `geminiOnlyGuard` 防跨供应商切换，保护非 Gemini 兼容网关并支持配置开关/控制台一键回退。 | `FinopsModelTierRouter.java`、`AgentModelTieringPolicy.java`、`AgentGraphBuilder.java`、`AgentGraphRunService.java`、`L2GraphExecutionPipeline.java`、`AiAgentPropertiesTest`、`FinopsModelTierRouterTest`、`ModelTieringAndBatchRoutingTest`、`Stage4RollbackAndTieringDrillTest` | **PASS** |
| **AC-S5-05** | 将 `GoldenCase` 等 6 个只读 POJO/加载器/评估器提升至 `src/main/java/com/jiakao/ydt/agent/golden/` 并通过 `pom.xml` 资源映射向 JAR 只读提供 `golden/v1/`（104 条夹具 0 diff）；`EvalArenaService`/`EvalArenaController` 支持全量 104 条与按角色/抽样筛选子集回放、`totalCases` 封顶进度查询、重启残留 `PENDING`/`RUNNING` 任务启动自检恢复为 `FAILED` 以及运行/用例明细落库留痕。 | `EvalArenaService.java`、`EvalArenaController.java`、`BizAiEvalRun.java`、`BizAiEvalCaseResult.java`、`GoldenSetContractTest`、`EvalArenaServiceTest`、`EvalArenaControllerTest` | **PASS** |
| **AC-S5-06** | `EvalArenaQuadrantChart.vue` 与 `EvalArenaTab.vue` 零新增图表库以纯 SVG/CSS 展示事实一致率、零降级率、经验 P95 延迟（`sampleSize < 20` 显式「小样本参考(<20)」角标及 `null`/零值安全兜底）与单次 Token 成本四象限对比；无外部 Key 时 `DeterministicSimEvalProvider` 完整跑通，有可用 Gemini 凭据时 `LiveGeminiEvalProvider` 严格执行 SSRF/URL 与 `geminiOnlyGuard` 支持真实模型对比。 | `EvalArenaQuadrantChart.vue`、`EvalArenaTab.vue`、`vue/src/api/evalArena.js`、`DeterministicSimEvalProvider.java`、`LiveGeminiEvalProvider.java`、`EvalArenaTab.test.js`、`EvalArenaLiveModeTest`、`pkg5Challenger.test.js` | **PASS** |
| **AC-S5-07** | 纯 JDK 17 `HttpClient` 实现 `QdrantHttpSupport`、`QdrantRagVectorStore` 与 `QdrantDocumentVectorStore`（构造器零网络 IO，UUID v3 点 ID 映射，Payload 索引自动初始化，支持双集合 upsert、单/原生 `searchBatch` 检索、包 4 对齐 `license_types`（历史空写 `["C1","C2"]`，通用文档写 `["ALL"]`）与 `region_code` 过滤、按 ID/metadata 删除及 `<=200` 分批）；`rag.vector-store.provider` 默认 `qdrant` 可切换 `milvus`；未启动向量库优雅降级并在 `KnowledgeBase.vue` 显式展示当前引擎与健康态。 | `QdrantHttpSupport.java`、`QdrantRagVectorStore.java`、`QdrantDocumentVectorStore.java`、`QdrantProperties.java`、`RagVectorStoreProperties.java`、`RagVectorStore.java`、`DocumentVectorStore.java`、`QuestionKnowledgeDocumentBuilder.java`、`RagSearchService.java`、`KnowledgeBase.vue`、`QdrantRagVectorStoreTest`、`QdrantDocumentVectorStoreTest`、`VectorStoreProviderSwitchTest`、`KnowledgeBase.test.js` | **PASS** |
| **AC-S5-08** | `deploy/docker-compose.yml` 新增轻量 `qdrant` 服务（`qdrant/qdrant:v1.13.2`、`profiles: ["rag"]`、`qdrant-data:/qdrant/storage`、`mem_limit: 256m`、`healthcheck`）与 `backend` 环境变量 `RAG_VECTOR_STORE_PROVIDER`/`QDRANT_HOST`/`QDRANT_PORT`；`application.yml` 与 `.env.example` 完整配置参数默认值为 `qdrant`。 | `deploy/docker-compose.yml`、`springboot/src/main/resources/application.yml`、`.env.example`、`NginxGatewayConfigContractTest`（7/7） | **PASS** |
| **AC-S5-09** | `com.jiakao.ydt.sandbox/**` 全部 Bean 强制同时标注 `@Profile({"dev", "demo"})` 与 `@ConditionalOnProperty(prefix = "app.sandbox", name = "enabled", havingValue = "true", matchIfMissing = false)`；`SecurityConfig` 仅在激活 `dev`/`demo` 且 `app.sandbox.enabled=true` 时才放行 `/sandbox/**`；`SandboxRoleBar.vue` 仅在 `DEV || VITE_SANDBOX_ENABLED === 'true'` 时探活 `/api/actuator/info`，生产/默认 Profile 下后端不加载、`/api/sandbox/**` 返回 `401`、前端零 DOM 且零网络请求。 | `SecurityConfig.java`、`application-dev.yml`、`application-demo.yml`、`SandboxInfoContributor.java`、`SandboxRoleBar.vue`、`SandboxProfileIsolationTest`（3/3）、`SandboxRoleBar.test.js`（4/4）、`pkg5Challenger.test.js` | **PASS** |
| **AC-S5-10** | `dev`/`demo` 下 `POST /api/sandbox/switch-role` 支持五角色（`GUEST`/`STUDENT`/`COACH`/`SCHOOL`/`ADMIN`）真令牌快切（前端切换前清理 `chatStore`、`userStore`、`useGlobalAgentRunTracker`、`useAlertCenter` 并跳转对应角色首页）；`POST /api/sandbox/reset` 含单飞互斥锁（并发返回 409 中文提示）、有序 `DELETE FROM` 清理业务/身份表并重建 10 演示用户/2 驾校/3 教练/4 学员/套餐订单/约车/考试/错题/评价/IM 群/反馈、重置 `sys_ai_rag_index_state` 为 `IDLE`、清空缓存与驱逐 WS 会话，且严格保留 `flyway_schema_history`、`sys_agent_model_config`、`sys_ai_finops_config`、`sys_ai_model_pricing` 与 `biz_question`。 | `SandboxController.java`、`SandboxResetService.java`、`SandboxRoleService.java`、`SandboxRoleBar.vue`、`vue/src/api/sandbox.js`、`SandboxControllerAndResetTest`（5/5）、`SandboxRoleBar.test.js`、Edge `dev` 沙箱 E2E | **PASS** |
| **AC-S5-11** | `golden/v1/**`、`agent-graphs.yml`、`HomeChatToolCatalog.java`、`BizAiMessage.java`、`vue/package.json`、`vue/package-lock.json` **0 diff**；`/app/ai-finops`（`AI 成本与评测`）挂入 `平台与治理` 保持侧栏 4 组连续菜单顺序（`MainLayout.test.js` 35/35、`routes.test.js` 9/9）；`@AuditLog` 覆盖 FinOps 与 Eval Arena 写操作并在 `AuditAndModeration.vue` 补齐 `AI_FINOPS`/`EVAL_ARENA` 6 项中文映射标签；生产 Java 代码零 `ALTER TABLE`（`FlywayBaselineSchemaContractTest` 4/4）。 | `AiFinopsAndEvalPage.vue`、`routes.js`、`MainLayout.vue`、`AuditAndModeration.vue`、`MainLayout.test.js`、`routes.test.js`、`AiFinopsAndEvalPage.test.js`、`AuditAndModeration.test.js`、`FlywayBaselineSchemaContractTest` | **PASS** |
| **AC-S5-12** | 后端全量 **2052 tests**（0F/0E/25 外部环境门禁跳过）、打包 JAR（25 `V*.sql` / 0 `R*.sql` / 5 `golden/v1/`）、MySQL 8.0.46 25 版本全链与正反向零漂移（19/19）、前端 **151 文件 / 1471 tests**、Vite **4924 模块**生产构建，以及真实 Microsoft Edge `1280×800` 双 Profile（默认与 `dev` 沙箱）全链路 E2E 实测（0 控制台报错 / 0 未捕获异常 / 0 HTTP 4xx/5xx）全绿。 | 全量后端 Maven、MySQL 8 Flyway、Vitest、Vite build 与 Edge E2E 实测 | **PASS** |

---

## 2. Gate 1 真实命令与浏览器验证记录

| 验证项 | 命令与范围 | 退出码 | 实测结果 |
|---|---|---:|---|
| 1. 冻结资产、依赖与零 DDL 检查 | `git diff --stat main -- springboot/src/test/resources/golden/v1/ springboot/src/main/resources/agent-graphs.yml springboot/src/main/java/com/jiakao/ydt/ai/chatagent/HomeChatToolCatalog.java springboot/src/main/java/com/jiakao/ydt/entity/BizAiMessage.java vue/package.json vue/package-lock.json` + `git ls-files --others --exclude-standard -- springboot/src/test/resources/golden/` + `git diff main -- springboot/pom.xml` + `Select-String` 检查 `springboot/src/main/java/**/*.java` 中的 `ALTER TABLE` | `0` | **PASS**：所有冻结路径 **0 diff** 且 **0 未跟踪文件**；`springboot/pom.xml` 仅增 `golden` 只读资源映射（**0 新增 Java 依赖**）；`springboot/src/main/java/**` 含 **0** 处 `ALTER TABLE` |
| 2. MySQL 8.0.46 Flyway 25 版本全链与本地零漂移 | 本地 `jiakao_yidiantong` 核实 `installed_rank=14, version=20261234, description="saas pkg5 finops eval and rag", success=1`；`$env:RUN_MYSQL_FLYWAY_TESTS="true"` 下执行 `springboot/`：`mvn -s ../.tools/maven-settings.xml test "-Dtest=FlywayBaselineSchemaContractTest,FlywayMySqlIntegrationTest,Pkg5MigrationContractTest"` | `0` | **PASS**：**Tests run: 19, Failures: 0, Errors: 0, Skipped: 0**（`01:27 min`；`FlywayBaselineSchemaContractTest` 4/4、`FlywayMySqlIntegrationTest` 12/12、`Pkg5MigrationContractTest` 3/3），25 版本全新迁移、本地库零漂移及 `V20261234`/`R20261234` 正向→回滚→重放零漂移全绿 |
| 3a. 后端全量单测 | `springboot/`：`mvn -s ../.tools/maven-settings.xml test` | `0` | **PASS**：**Tests run: 2052, Failures: 0, Errors: 0, Skipped: 25**（`02:08 min`，`BUILD SUCCESS`；含 `Pkg5EdgeCaseChallengerTest` 7/7；25 跳过项均为受控外部环境 IT 门禁） |
| 3b. 后端 JAR 打包与归档审计 | `springboot/`：`mvn -s ../.tools/maven-settings.xml package -DskipTests` + `jar tf springboot/target/jiakao-ydt-server-1.0.0.jar` | `0` | **PASS**：`BUILD SUCCESS`（`13.358 s`）；JAR 内精确包含 **25 `V*.sql`**（`V20260101`..`V20261234`）、**0 `R*.sql`** 及 **5 `golden/v1/`** 条目 |
| 4a. 前端全量 Vitest | `vue/`：`npx.cmd vitest run` | `0` | **PASS**：**Test Files 151 passed (151) \| Tests 1471 passed (1471)**（`98.12 s`，含 `pkg5Challenger.test.js` 7/7，0 失败 / 0 跳过） |
| 4b. 前端 Vite 生产构建 | `vue/`：`npm.cmd run build` | `0` | **PASS**：`✓ 4924 modules transformed, built in 24.53s`（0 错误） |
| 5a. 真实 Edge `1280×800` E2E（`dev` 沙箱 Profile） | 打包 JAR（`--spring.profiles.active=dev`，端口 `18081`，隔离库 `jiakao_e2e_pkg5`）+ Vite（`15173`）+ Microsoft Edge `1280×800` | `0` | **PASS**（~42s）：`GET /api/sandbox/status` 返回 HTTP 200 `enabled=true`；`/` 展示 `SandboxRoleBar`；依次完成五角色切换（`STUDENT`→`/app/my-driving`、`COACH`→`/app/my-students`、`SCHOOL`→`/app/dashboard`、`ADMIN`→`/app/dashboard`、`GUEST`→`/`）；UI 触发 `POST /api/sandbox/reset` 后校验库内完整保留 `flyway_schema_history`（25 行 `20261234`）与预置自定义 `sys_agent_model_config`（`STUDENT`/`gemini-2.5-flash`）并重建 10 个脱敏演示用户；**0 控制台报错 / 0 未捕获异常 / 0 HTTP 4xx/5xx** |
| 5b. 真实 Edge `1280×800` E2E（默认 / 生产安全 Profile） | 打包 JAR（默认 Profile，端口 `18081`，隔离库 `jiakao_e2e_pkg5`）+ Vite（`15173`）+ Microsoft Edge `1280×800` | `0` | **PASS**（~43s）：直接请求 `GET /api/sandbox/status` 返回 ADR-0002 HTTP 200 `code=401`、`GET /api/actuator/info` 返回 `{}`、`SandboxRoleBar` DOM 数量 `0`；登录 `demo_admin` 后访问 `/app/ai-finops` 完成路由开关切换/日预算调整与单价新增/删除验证；切至「黄金评测竞技场」Tab 验证 `总计 104 条` 并跑通 104 条 `DETERMINISTIC_SIM` 回放（`104/104`、事实一致率 `100.0%`、零降级率 `92.9%`、P50/P95 `790 ms / 848 ms`、均次 `479 tokens`、`¥0.0086`）渲染 `eval-arena-quadrant-chart` 与 `quadrant-svg`；`/app/knowledge-base` 正常展示 `向量引擎：Qdrant` 与未启动优雅降级提示；`/app/audit-logs` 正常展示包 5 中文审计模块与动作标签；收尾清理临时库 `jiakao_e2e_pkg5`；**0 控制台报错 / 0 未捕获异常 / 0 HTTP 4xx/5xx / 0 API 业务报错** |

---

## 3. Gate 2 独立审查与 Challenger 边缘加固闭环摘要

Gate 2 后端与前端独立代码审校均达成 **0 P0 / 0 P1**，配合 Gate 1 自检修复与实证 Challenger（`Pkg5EdgeCaseChallengerTest` 7/7 + `pkg5Challenger.test.js` 7/7，**0 P0 / 0 P1 / 0 P2**）完成如下关键闭环：

1. **DDL 与 MyBatis-Plus 实体列映射实证对齐**：`Pkg5EdgeCaseChallengerTest` 通过 `TableInfoHelper` 实证校验 `SysAiFinopsConfig`、`SysAiModelPricing`、`BizAiUsageLedger`、`BizAiEvalRun`、`BizAiEvalCaseResult` 全部字段与 `V20261234` DDL 100% 精确一致，并核验 `SandboxResetService.TABLES_TO_CLEAR` 覆盖全部 25 个迁移中的全部非保留业务/身份表且零 `ALTER TABLE`。
2. **FinOps 并发记账、边界值与路由防线验证**：验证 `FinopsBudgetGuard` 高并发下软预警按自然日+周期原子去重、无限预算（`<=0`）/硬熔断关闭（`hardCircuitEnabled=false`）放行语义；验证单价精确匹配 > 最长前缀匹配 > `default` 优先级与负数/超额缓存 Token 钳位；验证 `FinopsModelTierRouter` 严格保护非 Gemini 兼容网关且在 `geminiOnlyGuard=true` 时拒绝一切非 Gemini 模型名。
3. **Eval Arena 小样本与安全门禁验证**：验证 `EvalArenaService` 对 `<20` 样本量准确标记 `p95SmallSample=true`、经验最近秩 P50/P95 数值稳定、非法参数与未配置密钥/非 Gemini/SSRF 网关请求在触发前同步拦截。
4. **Qdrant SPI 边缘路径验证**：使用真实本地 `HttpServer` 桩验证 `QdrantRagVectorStore` 与 `QdrantDocumentVectorStore` 在特殊字符、空集合、超过 200 条分批删除、HTTP 错码、请求超时下的优雅降级行为，以及 `QuestionKnowledgeDocumentBuilder` 缺省写入 `["C1","C2"]` 的包 4 车型过滤对齐。
5. **前端 Challenger 边缘探针**：`pkg5Challenger.test.js` 实证校验 `EvalArenaQuadrantChart.vue` 在 `null`/全零/双臂完全持平场景下不产生 `NaN` SVG 坐标或 `Infinity` 差值且防标签重叠；验证 `AiFinopsTab.vue` 在 `HARD_BLOCKED` 与请求失败重连下的状态恢复；验证 `SandboxRoleBar.vue` 在 `DEV=false` 零 DOM/零请求、角色切换异常不锁死按钮及取消重置流程。

---

## 4. 运维、开关回退与环境激活指引

1. **AI FinOps 分级路由与一键回退（R1）**：
   - 默认在 `application.yml` 启用 `AI_FINOPS_ENABLED=true`、`AI_FINOPS_TIERING_ENABLED=true`、`AI_AGENT_MODEL_TIERING_ENABLED=true` 与 `AI_FINOPS_GEMINI_ONLY_GUARD=true`。
   - **一键回退**：在 `/app/ai-finops` 控制台关闭「自动分级模型路由」开关，或注入环境变量 `AI_FINOPS_TIERING_ENABLED=false` / `AI_AGENT_MODEL_TIERING_ENABLED=false`，即可原子回退至 `/app/agent-model-settings` 锁定的原模型。
2. **管理员黄金评测竞技场真实 Gemini 模型对比（R2）**：
   - 未配置外部 Key 时默认使用「内置确定性模拟（`DETERMINISTIC_SIM`）」完整跑通 104 条回放与四象限对比。
   - 如需开启 `LIVE_GEMINI` 真实模型对比，可在 `/app/agent-model-settings` 配置合法 Gemini 兼容网关与密钥，或在运行时环境变量注入 `GEMINI_API_KEY`（受 SSRF 与 `geminiOnlyGuard` 校验保护）。
3. **Qdrant 生产常驻向量库与 Compose `rag` 编排（R3）**：
   - 默认 `RAG_VECTOR_STORE_PROVIDER=qdrant`（`QDRANT_HOST=localhost`、`QDRANT_PORT=6333`）；如需切回 Milvus，仅需设置 `RAG_VECTOR_STORE_PROVIDER=milvus`。
   - 通过 Compose 启动生产常驻 Qdrant：`docker compose -f deploy/docker-compose.yml --profile rag up -d`（向量库未启动时业务链路自动优雅降级，不报错）。
4. **`dev/demo` 沙箱一键重置与五角色快切浮条（R4）**：
   - 仅在显式使用 `--spring.profiles.active=dev` 或 `--spring.profiles.active=demo`（加载 `application-dev.yml` / `application-demo.yml` 使 `app.sandbox.enabled=true`）时激活后端 `/api/sandbox/**`、`/api/actuator/info` `sandbox.enabled=true` 与前端 `SandboxRoleBar`（前端生产构建需额外满足 `DEV || VITE_SANDBOX_ENABLED === 'true'`）。
   - 生产环境（默认 Profile 或 `prod`）下沙箱 Bean 零加载、接口拒绝放行、前端浮条零渲染且零探测请求。

---

## 5. 下一阶段衔接指向

商用 SaaS 演进包 5 终审合并至 `main` 并打锚点 `post-saas-pkg5` 后，下一阶段按总路线图 [2026-12-28-saas-commercial-evolution-roadmap.md](../specs/2026-12-28-saas-commercial-evolution-roadmap.md) 启动收官包 **包 6｜结构收敛、全链路可观测性与多实例水平扩展**（规划分支 `feat/pkg6-refactor-observability-and-scaling`、锚点 `post-saas-pkg6`、规划迁移按需 `V20261235`/`R20261235`）：拆分 `L2GraphExecutionPipeline`/`BusinessDashboardAssembler` 等超千行类与前端大 SFC、替换 `Dashboard.vue` ECharts 为纯 SVG 并卸载、瘦身 `hutool-all` 与退役旧 `@Deprecated` 同步入口、接入 Micrometer/Prometheus + JSON 日志 `traceId` + SpringDoc OpenAPI，以及基于 Redis 7 完成 WS Pub/Sub、Lua 限流与分布式任务队列的多实例水平扩展就绪。

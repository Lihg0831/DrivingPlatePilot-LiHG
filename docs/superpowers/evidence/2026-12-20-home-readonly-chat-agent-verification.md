# 首页只读数据库智能体、管理员独立模型配置与动态推荐提示词验收证据报告

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-22（规格起草 2026-12-20，全量收官验收 2026-12-22） |
| 对应设计规格 | `docs/superpowers/specs/2026-12-20-home-readonly-chat-agent-design.md`（合并提交 `15c135a`） |
| 对应实施计划 | 包 1：`docs/superpowers/plans/2026-12-20-home-chat-package1-independent-model-config.md`<br>包 2：`docs/superpowers/plans/2026-12-20-home-chat-package2-readonly-db-agent.md`<br>包 3：`docs/superpowers/plans/2026-12-20-home-chat-package3-dynamic-suggestions.md` |
| 独立分支与合并提交链 | 前置首页交互修复：`fix/home-school-detail-and-chat-ux` → `2cbb3bd`（`a7cf0c1`/`ed8112b`）<br>设计文档与三包计划：`docs/home-readonly-chat-agent-design` → `15c135a`（`2b4884a`/`d306984`）<br>包 1：`feat/home-chat-independent-model-config` → `6346e79`（`74a352c`/`5da6edb`/`94f9be8`/`976a6e2`）<br>包 2：`feat/home-readonly-chat-agent` → `51bd8da`（`ebc1f5c`/`657b731`/`d67b3ed`/`e8d9b6b`）<br>包 3：`feat/home-chat-dynamic-suggestions`（`8602906`/`ba440a8`/`00838ca`/`b602f62`，终验后 `--no-ff` 并入 `main`） |
| 累计代码变更规模 | 基于 `2cbb3bd`（前置首页交互修复）至包 3 终验提交 `b602f62`：共 **66 个文件变更，+8871 / -96 行** |
| 数据库迁移 | 新增 1 份加性迁移 `database/migrations/V20261221__home_chat_agent_metadata.sql` 与配对回滚脚本 `R20261221__home_chat_agent_metadata.sql`（为 `biz_ai_message` 新增可空 `data_sources_json`/`suggestions_json` 两列；全量 Flyway 迁移链由 14 份扩展至 **15 份**，MySQL 8.0.46 隔离库正反向演练与零漂移校验全过） |
| 灰度/回退开关与锚点 | `AI_CHAT_AGENT_ENABLED=false`（Java POJO 安全默认 `false`，生产配置默认 `true`；一键纯净回退未改动的 `OpenAiChatService` 链路）；`AI_CHAT_SUGGESTIONS_ENABLED=false`（关闭追问模型微调用并切至 0-LLM 规则追问）；Git 回滚锚点标签 `post-home-chat-agent-v1` |
| **最终验收结论** | **PASS（`AC-HC-01`–`AC-HC-07` 全 7 项验收通过；后端 1548 tests 全绿；前端 82 文件 / 1106 tests + Vite 生产构建全绿；`-Xmx448m` 冻结黄金集 `v1` 双编排 104/104 全绿且零 OOM；MySQL 8.0.46 隔离库正反向演练 + Flyway 15 版本全链 11/11 零漂移；JAR 打包通过；`OpenAiChatService.java`、`vue/package.json`、`agent-graphs.yml` 与 `golden/v1` 零改动）** |

> 说明：本报告中 Maven 命令按 `docs/refactor-specs/README.md` 通用字面格式书写；本机执行严格遵循 README §七的本地 Maven settings 约定，未将该本地配置写入任何源码、脚本或 CI 文件。

---

## 1. 验收标准矩阵（`AC-HC-01` – `AC-HC-07`）

| 验收编号 | 所属包 | 验收目标与交付摘要 | 核心实现与测试证据 | 结论 |
|---|---|---|---|---|
| `AC-HC-01` | 包 1 | 管理员在 `/app/agent-model-settings` 可独立查看、保存、测试并回滚 `HOME_CHAT` 作用域模型配置（支持 `DASHSCOPE_NATIVE` 与 `OPENAI_COMPATIBLE`）；未配置或留空字段严格按 `HOME_CHAT > GLOBAL > dashscope.chat.*` 字段级继承回退；非 `ADMIN` 访问 `/admin/ai-agent-models/HOME_CHAT*` 一律被拒（403）。 | `AgentModelScope.java`、`AgentModelConfigSource.java`、`HomeChatModelResolver.java`、`AgentModelConfigService.java`、`AgentModelOverviewResponse.java`、`AgentModelSettings.vue`、`agentModelForm.js`、`HomeChatModelResolverTest.java`、`AgentModelConfigServiceTest.java`、`AgentModelConfigControllerTest.java`、`AgentModelSettings.spec.js` | **PASS** |
| `AC-HC-02` | 包 1 | `HOME_CHAT` 完整执行 AES-256-GCM + AAD 加密、API Key 永不回显、Origin 绑定（换地址必须重录 Key）、SSRF/内网拦截与对话 + `ping_probe` 工具双步连通性预检；修改 `HOME_CHAT` 不影响四角色工作台 Agent 与 RAG/Embedding。 | `HomeChatModelResolver.java`、`AgentModelConfigService.java`、`AgentModelConfigValidator.java`、`AgentConnectionProbe.java`、`HomeChatModelResolverTest.java`、`AgentModelKeyRotationTest.java`、`AgentModelShowcaseIntegrationTest.java` | **PASS** |
| `AC-HC-03` | 包 2 | 五类身份（`GUEST`/`STUDENT`/`COACH`/`SCHOOL`/`ADMIN`）13 个受控只读工具零 Text-to-SQL、全 `additionalProperties: false` 且无任何身份入参；服务端由 `SecurityUser` 强约束数据边界，禁用账号或未授权角色在调模型前即被拦截；响应/流式增量/日志严禁泄露手机号、身份证、API Key、JWT、SQL、表名或内部英文工具名。 | `HomeChatToolCatalog.java`、`HomeChatToolDefinition.java`、`HomeChatReadRepository.java`、`HomeChatToolExecutor.java`、`HomeChatAgentService.java`、`HomeChatToolCatalogAndRepoTest.java`、`HomeChatToolExecutorTest.java` | **PASS** |
| `AC-HC-04` | 包 2 | Streaming-First 按需查库：纯常识/寒暄首轮直接流式输出 `delta`（0 工具调用、不盲查 Milvus、不误弹 `RAG_UNAVAILABLE`）；数据类问题按需 1–2 轮工具调用，期间推送中文大白话 SSE `status`，终答返回中文 `dataSources` 标签与完整流式正文（默认 `maxTokens=1500`）；`RagContextAssembler.assembleForTool` 绕过旧 21 字启发式直查题库；单工具异常/超时或空数据时诚实降级继续作答。 | `HomeChatAgentService.java`、`StreamToolCallAccumulator.java`、`HomeChatToolExecutor.java`、`RagContextAssembler.java`、`AiChatController.java`、`HomeChatAgentServiceTest.java`、`StreamToolCallAccumulatorTest.java`、`AiChatControllerStreamingTest.java` | **PASS** |
| `AC-HC-05` | 包 2 | 有界资源与一键回退：单轮硬约束 `maxToolRounds <= 2`、`maxTotalToolCalls <= 4`、`Semaphore(2)`、非叠加单工具 `3000ms` 超时与 `1500/2000/6000` 字符预算；`AI_CHAT_AGENT_ENABLED=false` 时无损纯净回退未改动的 `OpenAiChatService` 链路，不推送 `status`/`suggestions`、不切 `HOME_CHAT` DB 模型。 | `HomeChatAgentProperties.java`、`HomeChatToolExecutor.java`、`AiConversationChatService.java`、`AiChatController.java`、`application.yml`、`.env.example`、`HomeChatToolExecutorTest.java`、`AiChatControllerStreamingTest.java`、`OpenAiChatServiceStreamingTest.java`、`AgentModelShowcaseIntegrationTest.java` | **PASS** |
| `AC-HC-06` | 包 3 | 冷启动画像推荐：`GET /api/ai/chat/suggestions/initial` 经 `SecurityConfig` 匿名放行并受 `AiRequestGuard.checkSuggestions` 限流，0 LLM 毫秒级结合公开城市与学员报名/错题/模考/非取消预约与报考状态返回 3–4 条角色权限内短问；前端身份切换与新建对话自动刷新，异常时静默回退静态 `prompts`。 | `AiSuggestionsResponse.java`、`HomeChatSuggestionService.java`、`AiRequestGuard.java`、`AiRateLimitProperties.java`、`SecurityConfig.java`、`AiChatController.java`、`vue/src/api/ai.js`、`useAiChatSession.js`、`AiChatPanel.vue`、`HomeChatSuggestionServiceTest.java`、`SecurityConfigAiStreamTest.java`、`AiRequestGuardTest.java`、`useAiChatSession.test.js`、`AiChatPanel.test.js` | **PASS** |
| `AC-HC-07` | 包 3 | 对话中动态演进与元数据持久化：仅在 `agent-enabled=true` 且主答 `complete`/`persisted` 后推送 SSE `event: suggestions`（不阻塞正文与输入解锁，后置 `transport_error` 不误报红条）；`Future.cancel(true)` `3000ms` 硬超时、`maxTokens=180`、0 重试、多段平衡括号 JSON 提取、自然措辞跨角色/敏感词正则清洗与基于 `HomeChatToolCatalog.LABEL_*` 单一真相的规则追问兜底；`V20261221`/`R20261221` 实库正反向零漂移；幂等恢复与历史/游客刷新完整保留 `dataSources` 与 `suggestions`，旧 `NULL` 行与损坏本地存储安全兼容；前端严防跨会话/同轮次重试竞态并支持点击追问芯片直发即刻清空输入框。 | `V20261221__home_chat_agent_metadata.sql`、`R20261221__home_chat_agent_metadata.sql`、`BizAiMessage.java`、`AiMessageView.java`、`AiHistoryJsonCodec.java`、`AiConversationStore.java`、`AiConversationService.java`、`AiConversationChatService.java`、`HomeChatSuggestionService.java`、`AiChatController.java`、`guestChatStorage.js`、`useAiChatSession.js`、`AiChatPanel.vue`、`HomeChatMetadataMigrationContractTest.java`、`AiHistorySchemaContractTest.java`、`AiConversationStoreTest.java`、`AiConversationServiceTest.java`、`FlywayMySqlIntegrationTest.java`、`guestChatStorage.test.js`、`useAiChatSession.test.js`、`AiChatPanel.test.js` | **PASS** |

---

## 2. 最终全量验证实测（包 3 终验提交 `b602f62`，2026-12-22）

### 2.1 冻结资产与回退底座红线核验

| 验证项 | 字面命令 | 退出码 | 实测结果 |
|---|---|---:|---|
| 冻结文件与旧链路零改动核验 | `git diff 2cbb3bd..HEAD -- vue/package.json springboot/src/main/resources/agent-graphs.yml springboot/src/test/resources/golden/v1 springboot/src/main/java/com/jiakao/ydt/service/OpenAiChatService.java` | `0` | **空输出（0 行改动）**，确认 `vue/package.json` 零新增依赖、`agent-graphs.yml` 与 `golden/v1` 完整冻结、`OpenAiChatService.java` 零触碰 |

### 2.2 后端与前端构建及测试门禁

| 验证项 | 工作目录与字面命令 | 退出码 | 实测结果 |
|---|---|---:|---|
| 后端全量单测 | `springboot/`：`mvn -B test` | `0` | **Tests run: 1548, Failures: 0, Errors: 0, Skipped: 15**（`01:13 min`；15 项跳过均为需外部 MySQL/真实模型 Key 的受控环境门禁测试） |
| 后端生产打包与 JAR 核验 | `springboot/`：`mvn -B package -DskipTests` + `jar tf target/jiakao-ydt-server-1.0.0.jar \| grep db/migration` | `0` | **BUILD SUCCESS**（`8.126 s`）；JAR 内包含精确 **15 份 `V*.sql`**（`V20260101` 至 `V20261221`）与 **0 份 `R*.sql`** |
| 前端全量单测 | `vue/`：`npx vitest run` | `0` | **Test Files 82 passed (82) \| Tests 1106 passed (1106)**（`70.01 s`，0 失败 / 0 跳过） |
| 前端生产构建 | `vue/`：`npx vite build` | `0` | **✓ 4831 modules transformed, built in 18.48s**（零错误） |

### 2.3 `-Xmx448m` 冻结黄金评测集 `v1` 回归实测（`RUN_GOLDEN_EVAL=true`）

以下两轮均在 `springboot/` 下使用 `mvn -B -Pgolden-eval test -Dtest=GoldenSetEvaluationIT -Dgolden.dataset=v1 -Dgolden.mode=fixture` 实跑完成（因未配置独立真实模型评测库与在线预算，`realModelStatus = "未执行"`，诚实标注为离线确定性夹具模式）：

| 编排模式 | 并发度 | 退出码 | 通过率（四角色各 26） | 事实一致 / 章节齐全 / 空态正确 | 越权通过 | 降级率 | 均值 LLM 调用 | 堆峰值（占比 / 448 MiB） | `oomObserved` |
|---|---:|---:|---|---|---:|---:|---:|---|---|
| `l2` | `c=4` | `0` | **104 / 104**（`0` 失败） | `100.00%` / `100.00%` / `100.00%` | `0` | `7.14%` | `1.0` | `51,613,576 B`（`49.22 MiB` / `10.99%`） | `false` |
| `supervisor` | `c=1` | `0` | **104 / 104**（`0` 失败） | `100.00%` / `100.00%` / `100.00%` | `0` | `14.29%` | `11.43` | `71,750,080 B`（`68.43 MiB` / `15.27%`） | `false` |

### 2.4 真实 MySQL 8.0.46 数据库迁移与正反向回滚演练

| 验证项 | 执行内容 / 字面命令 | 退出码 | 实测结果 |
|---|---|---:|---|
| 隔离临时库正反向演练（包 3） | 在临时库 `jiakao_pkg3_home_chat_drill` 克隆 `biz_ai_message` 并插入旧历史行 → 执行 `R20261221__home_chat_agent_metadata.sql` 回滚 → 重跑 `V20261221__home_chat_agent_metadata.sql` 正向 → 校验旧行与新列，随后清理临时库 | `0` | 回滚后 `data_sources_json`/`suggestions_json` 均彻底移除（`remaining_cols=0`）且旧历史行完整保留；重跑后两列恢复为 `text NULL`，旧历史行读取为 `NULL/NULL` 零数据损耗 |
| 本地开发库状态确认 | 检查本地 `jiakao_yidiantong` `flyway_schema_history` 与 `biz_ai_message` 表结构 | `0` | 本地库已处于 `v20261221`（`success=1`），`data_sources_json` 与 `suggestions_json` 列结构与迁移脚本完全一致 |
| MySQL 8 Flyway 15 版本全链集成校验 | `RUN_MYSQL_FLYWAY_TESTS=true` 下执行 `springboot/`：`mvn -B test -Dtest=FlywayBaselineSchemaContractTest,RoleAgentIndexMigrationTest,HomeChatMetadataMigrationContractTest,FlywayMySqlIntegrationTest` | `0` | **Tests run: 11, Failures: 0, Errors: 0, Skipped: 0**（`12.867 s`；`jiakao_flyway_empty_verify` 与 `jiakao_flyway_existing_verify` 完整应用 **15 份迁移** 至 `v20261221` 并通过模拟 `V20261222` 增量与 `jiakao_yidiantong` 零模式漂移比对） |

---

## 3. 回退开关与运维交接说明

1. **首页只读对话智能体总开关**：
   - `AI_CHAT_AGENT_ENABLED=false`（`ai.chat.agent-enabled`）：一键纯净回退未改动的 `OpenAiChatService` 链路，不再触发工具调用、`HOME_CHAT` 数据库模型解析或 SSE `status`/`suggestions` 帧。
   - `AI_CHAT_SUGGESTIONS_ENABLED=false`（`ai.chat.suggestions-enabled`）：在保留首页只读查库主链路的同时，关闭动态追问 LLM 微调用，改为 0-LLM 确定性规则追问。
   - `AI_SUGGESTIONS_REQUESTS_PER_WINDOW`（默认 `60`）：冷启动推荐接口 `GET /api/ai/chat/suggestions/initial` 每窗口限流额度。
2. **管理员独立模型配置回退**：
   - 在 `/app/agent-model-settings` 的「首页智能体（`HOME_CHAT`）」卡片可直接保存、测试、停用覆盖或回滚任意历史修订；停用覆盖后自动回退 `GLOBAL > dashscope.chat.*`。
3. **数据库与代码回滚**：
   - 数据库配对回滚脚本：`database/migrations/R20261221__home_chat_agent_metadata.sql`（仅删除 `biz_ai_message.suggestions_json` 与 `data_sources_json` 两列，已在 MySQL 8.0.46 实测验证无损旧行）。
   - Git 里程碑锚点：升级前为 `post-role-agents-alerts-v2`，本次首页只读数据库智能体全 3 包交付收官锚点为 `post-home-chat-agent-v1`。

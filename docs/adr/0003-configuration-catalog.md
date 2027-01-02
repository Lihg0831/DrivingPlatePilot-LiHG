# ADR-0003：配置分层优先级与权威变量清单（Configuration Catalog）

- **状态**：已采纳（Accepted，2027-01-01 补充商用 SaaS 包 6 变量）
- **原定日期**：2026-12-07
- **最近刷新**：2027-01-01
- **关联规格**：`SPEC-02B`（FR-2B-03 / §7 / AC-2B-04 / AC-2B-09）、`SPEC-S6`（§5 / AC-S6-07~12）

## 背景

在早期迭代中，系统同时存在 `.env.example`、`deploy/.env.deploy.example`、`deploy/docker-compose.yml`、`springboot/src/main/resources/application.yml` 以及 Java `@ConfigurationProperties` / `@Value` 字段默认值五层配置来源，曾出现三类典型问题：

1. `deploy/docker-compose.yml` 使用字面量（如 `AI_AGENT_ENABLED: "true"`、`AI_RAG_ENABLED: "false"`）覆盖 `.env.deploy`，导致修改部署环境变量不生效；
2. `application.yml` 占位符默认值与 Java 字段默认值不一致（例如 `AiRagProperties.enabled` Java 默认 `false`，但 `application.yml` 写成 `${AI_RAG_ENABLED:true}`）；
3. 同一环境变量映射到多处 YAML 键，其中部分键已无 Java 消费者（如 `ai.model.*`、`rag.model`），且 `RagProperties`（`rag.*`）与 `AiRagProperties`（`ai.rag.*`）容易混淆。

本 ADR 固化配置优先级模型、全量变量与实际消费者映射、以及同键多消费者审计结论。

## 1. 五层配置优先级模型

遵循 Spring Boot 属性解析规则，优先级从高到低依次为：

```text
1. 命令行参数（--spring.xxx=... / --ai.xxx=...）
   > 2. 进程环境变量（含 Docker Compose environment 与 --env-file 注入）
     > 3. application-{profile}.yml（若启用特定 profile）
       > 4. springboot/src/main/resources/application.yml（含 ${ENV:default} 占位符默认值）
         > 5. Java 字段默认值（@ConfigurationProperties 字段初始值或 @Value 默认值）
```

> **重要提醒**：当环境变量未设置时，`application.yml` 中的 `${VAR:default}` 会**覆盖** Java 类中的字段默认值。例如 `AiAgentProperties.enabled`、`AiAgentProperties.RoleAgents.*` 与 `AiRagProperties.enabled` 的 Java 字段默认值均为 `false`，但 `application.yml` 中均声明了 `:true`，因此本地未设置环境变量直接启动时上述开关均为开启状态。进程内最终生效的 RAG 开关值以管理员接口 `GET /api/ai/rag/status` 返回为准。

## 2. 权威变量清单（按功能域）

> **安全红线**：标记“不写值”的敏感变量在 `.env.example`、`deploy/.env.deploy.example` 中必须保持为空，真实凭据只能通过受保护的运行环境（如服务器 `deploy/.env.deploy` 或 CI/CD Secret）注入，严禁提交到 Git，严禁在日志或启动脚本中打印其值。

### 2.1 数据库与 Flyway 迁移

| 环境变量 | `application.yml` / Compose 键 | 实际消费者 | Java 默认值 | 本地默认（`application.yml`） | Compose / 生产默认 | 示例文件 |
| --- | --- | --- | --- | --- | --- | --- |
| `SPRING_DATASOURCE_URL` | `spring.datasource.url` | Spring Boot `DataSourceProperties` | 无 | `jdbc:mysql://localhost:3306/jiakao_yidiantong?...` | Compose 由 `MYSQL_DATABASE` 拼装指向 `mysql:3306` | `.env.example` |
| `SPRING_DATASOURCE_USERNAME` | `spring.datasource.username` | Spring Boot `DataSourceProperties` | 无 | `root` | Compose 映射 `${MYSQL_APP_USER}` | `.env.example` |
| `SPRING_DATASOURCE_PASSWORD` | `spring.datasource.password` | Spring Boot `DataSourceProperties` | 无 | 空 | Compose 映射 `${MYSQL_APP_PASSWORD}` | `.env.example`（不写值） |
| `MYSQL_DATABASE` | Compose `mysql` / `backend` | MySQL 容器 & Compose JDBC URL 拼装 | — | — | `jiakao_yidiantong` | `deploy/.env.deploy.example` |
| `MYSQL_APP_USER` | Compose `mysql` / `backend` | MySQL 容器 & `SPRING_DATASOURCE_USERNAME` | — | — | `jiakao_app` | `deploy/.env.deploy.example` |
| `MYSQL_ROOT_PASSWORD` | Compose `mysql` | MySQL 容器 root 口令与健康检查 | — | — | 秘密注入 | `deploy/.env.deploy.example`（不写值） |
| `MYSQL_APP_PASSWORD` | Compose `mysql` / `backend` | MySQL 容器应用口令 & `SPRING_DATASOURCE_PASSWORD` | — | — | 秘密注入 | `deploy/.env.deploy.example`（不写值） |
| `FLYWAY_ENABLED` | `spring.flyway.enabled` | Spring Boot `FlywayProperties` | `true` | `true` | `${FLYWAY_ENABLED:-true}` | 全部 |

### 2.2 Redis 与缓存

| 环境变量 | `application.yml` 键 | 实际消费者 | Java 默认值 | 本地默认（`application.yml`） | Compose / 生产默认 | 示例文件 |
| --- | --- | --- | --- | --- | --- | --- |
| `REDIS_HOST` | `spring.data.redis.host` | Spring Boot `DataRedisProperties` | `localhost` | `localhost` | `redis`（Compose 服务名） | `.env.example` |
| `REDIS_PORT` | `spring.data.redis.port` | Spring Boot `DataRedisProperties` | `6379` | `6379` | `6379` | `.env.example` |
| `REDIS_DATABASE` | `spring.data.redis.database` | Spring Boot `DataRedisProperties` | `0` | `0` | `0` | `.env.example` |
| `REDIS_PASSWORD` | `spring.data.redis.password` | Spring Boot `DataRedisProperties` / Redis 容器 | 空 | 空 | 秘密注入 | 全部（不写值） |
| `REDIS_STATE_HOST` | `spring.data.redis.state.host` | `RedisDualProperties` / `DualRedisConfiguration`（状态层独立 `noeviction` Redis，留空回落主实例） | 空 | 空 | `redis-state`（`docker-compose.prod.yml`） | `deploy/.env.deploy.example` |
| `REDIS_STATE_PORT` | `spring.data.redis.state.port` | `RedisDualProperties` / `DualRedisConfiguration` | `6379` | `6379` | `6379` | `deploy/.env.deploy.example` |
| `REDIS_STATE_DATABASE` | `spring.data.redis.state.database` | `RedisDualProperties` / `DualRedisConfiguration` | `0` | `0` | `0` | `deploy/.env.deploy.example` |
| `REDIS_STATE_PASSWORD` | `spring.data.redis.state.password` | `RedisDualProperties` / `DualRedisConfiguration` | 空 | 回落 `REDIS_PASSWORD` | `${REDIS_PASSWORD}` | `deploy/.env.deploy.example`（不写值） |
| `SPRING_CACHE_TYPE` | `spring.cache.type` | Spring Boot `CacheProperties` / `RedisCacheConfig` | 自动检测 | `simple`（本地不强依赖 Redis） | `${SPRING_CACHE_TYPE:-redis}` | `.env.example` |

### 2.3 安全与日志

| 环境变量 | `application.yml` 键 | 实际消费者 | Java 默认值 | 本地默认（`application.yml`） | Compose / 生产默认 | 示例文件 |
| --- | --- | --- | --- | --- | --- | --- |
| `JWT_SECRET` | `jwt.secret` | `com.jiakao.ydt.security.JwtUtils`（`@Value("${jwt.secret}")`，强制 ≥32 字节 fail-fast） | 无（必填） | 空（缺省或 <32 字节启动即拒绝） | 强随机密钥注入 | 全部（不写值） |
| `JWT_EXPIRE_MINUTES` | `jwt.expire-minutes` | `com.jiakao.ydt.security.JwtUtils` | `120` | `120` | `${JWT_EXPIRE_MINUTES:-120}` | 全部 |
| `APP_CORS_ALLOWED_ORIGINS` | `app.cors.allowed-origins` | `com.jiakao.ydt.config.SecurityConfig`（逗号分隔源白名单，空值拒绝跨域，禁用 `*`） | 空 | 空（`.env.example` 示例为本地 5173） | `${APP_CORS_ALLOWED_ORIGINS:-}` | 全部 |
| `OBJECT_STORAGE_PROVIDER` / `APP_STORAGE_PROVIDER` | `app.storage.provider` | `StorageProperties` / `ObjectStorageConfiguration`（`OBJECT_STORAGE_PROVIDER` 优先，空白回落 `local`） | `local` | `local` | `s3`（`docker-compose.prod.yml`） | `deploy/.env.deploy.example` |
| `APP_SECURITY_PII_REQUIRE_MASTER_KEY` | `app.security.pii-require-master-key` | `PiiCryptoProperties` / 启动防呆校验 | `false` | `false` | `true`（`docker-compose.prod.yml`） | `deploy/.env.deploy.example` |
| `APP_LOG_LEVEL` | `logging.level.com.jiakao.ydt` | Spring Boot Logging | `INFO` | `info` | `${APP_LOG_LEVEL:-info}` | `.env.example` |
| `MYBATIS_LOG_IMPL` | `mybatis-plus.configuration.log-impl` | MyBatis-Plus | — | `org.apache.ibatis.logging.nologging.NoLoggingImpl` | `${MYBATIS_LOG_IMPL:-org.apache.ibatis.logging.nologging.NoLoggingImpl}` | `.env.example` |

### 2.4 DashScope、首页问答与 Embedding

| 环境变量 | `application.yml` 键 | 实际消费者 | Java 默认值 | 本地默认（`application.yml`） | Compose / 生产默认 | 示例文件 |
| --- | --- | --- | --- | --- | --- | --- |
| `DASHSCOPE_API_KEY` | `spring.ai.dashscope.api-key`、`dashscope.api.key`、`dashscope.chat.api-key`、`ai.agent.model.api-key`（回退） | Spring AI DashScope、首页问答 `OpenAiProperties`、`DashScopeEmbeddingClient`、四角色模型环境回退 `AgentModelConfigProperties` | 空 | 空 | 秘密注入 | 全部（不写值） |
| `DASHSCOPE_CHAT_BASE_URL` | `dashscope.chat.base-url` | `com.jiakao.ydt.config.OpenAiProperties` | `https://dashscope.aliyuncs.com/compatible-mode/v1` | `https://dashscope.aliyuncs.com/compatible-mode/v1` | `${DASHSCOPE_CHAT_BASE_URL:-https://dashscope.aliyuncs.com/compatible-mode/v1}` | 全部 |
| `AI_CHAT_MODEL` | 见 §3（4 处映射，仅 2 处有消费者） | Spring AI `DashScopeChatAutoConfiguration` + `OpenAiProperties` | `qwen-plus` | `qwen-plus` | `${AI_CHAT_MODEL:-qwen-plus}` | 全部 |
| `AI_EMBEDDING_MODEL` | `dashscope.embedding.model`（另 `ai.model.embedding-model` 无消费者） | `com.jiakao.ydt.rag.service.DashScopeEmbeddingClient` | `text-embedding-v4` | `text-embedding-v4` | `${AI_EMBEDDING_MODEL:-text-embedding-v4}` | 全部 |
| `DASHSCOPE_CHAT_TIMEOUT_SECONDS` | `dashscope.chat.timeout-seconds` | `OpenAiProperties` | `25` | `25` | `25` | 可选覆盖 |
| `DASHSCOPE_CHAT_MAX_RETRIES` | `dashscope.chat.max-retries` | `OpenAiProperties` | `2` | `2` | `2` | `.env.example` |
| `DASHSCOPE_CHAT_RETRY_BACKOFF_MILLIS` | `dashscope.chat.retry-backoff-millis` | `OpenAiProperties` | `200` | `200` | `200` | `.env.example` |
| `DASHSCOPE_CHAT_MAX_PROMPT_CHARS` | `dashscope.chat.max-prompt-chars` | `OpenAiProperties` | `12000` | `12000` | `12000` | `.env.example` |
| `DASHSCOPE_CHAT_TEMPERATURE` | `dashscope.chat.temperature` | `OpenAiProperties` | `0.4` | `0.4` | `0.4` | 可选覆盖 |

### 2.5 学生 Agent 与角色 Agent 开关

| 环境变量 | `application.yml` 键 | 实际消费者 | Java 默认值 | 本地默认（`application.yml`） | Compose / 生产默认 | 示例文件 |
| --- | --- | --- | --- | --- | --- | --- |
| `AI_AGENT_ENABLED` | `ai.agent.enabled` | `com.jiakao.ydt.config.AiAgentProperties`（仅控制学生入口 `/api/ai/driving-agent/*`） | `false` | `true` | `${AI_AGENT_ENABLED:-true}` | 全部 |
| `AI_ROLE_AGENTS_ENABLED` | `ai.agent.role-agents.enabled` | `AiAgentProperties.RoleAgents`（角色总开关） | `false` | `true` | `${AI_ROLE_AGENTS_ENABLED:-true}` | 全部 |
| `AI_ROLE_AGENT_COACH_ENABLED` | `ai.agent.role-agents.coach-enabled` | `AiAgentProperties.RoleAgents` | `false` | `true` | `${AI_ROLE_AGENT_COACH_ENABLED:-true}` | 全部 |
| `AI_ROLE_AGENT_SCHOOL_ENABLED` | `ai.agent.role-agents.school-enabled` | `AiAgentProperties.RoleAgents` | `false` | `true` | `${AI_ROLE_AGENT_SCHOOL_ENABLED:-true}` | 全部 |
| `AI_ROLE_AGENT_ADMIN_ENABLED` | `ai.agent.role-agents.admin-enabled` | `AiAgentProperties.RoleAgents` | `false` | `true` | `${AI_ROLE_AGENT_ADMIN_ENABLED:-true}` | 全部 |
| `AI_ROLE_AGENT_STALE_ENROLLMENT_DAYS` | `ai.agent.role-agents.data-quality.stale-enrollment-days` | `AiAgentProperties.RoleAgents.DataQuality` / `RoleAgentFactReader`（1..3650，与 `periodDays` 解耦） | `90` | `90` | `${AI_ROLE_AGENT_STALE_ENROLLMENT_DAYS:-90}` | 全部 |
| `AI_AGENT_DETERMINISTIC_FACTS_ENABLED` | `ai.agent.graph.deterministic-facts-enabled` | `AiAgentProperties.Graph`（L2 确定性取证与结构化流式合成总开关） | `false` | `true` | `${AI_AGENT_DETERMINISTIC_FACTS_ENABLED:-true}` | 全部 |
| `AI_AGENT_MAX_TOOL_CALLS` | `ai.agent.max-tool-calls` | `AiAgentProperties`（仅服务已退役旧执行器，**不作用于图编排**） | `6` | `6` | `6` | `.env.example` |
| `AI_AGENT_MAX_REPLANS` | `ai.agent.max-replans` | `AiAgentProperties`（仅服务已退役旧执行器，**不作用于图编排**） | `1` | `1` | `1` | `.env.example` |
| `AI_AGENT_MAX_EXECUTION_MILLIS` | `ai.agent.max-execution-millis` | `AiAgentProperties`（仅服务已退役旧执行器，**不作用于图编排**） | `15000` | `15000` | `15000` | `.env.example` |

> 图编排护栏参数（`ai.agent.graph.sync-max-execution-millis`、`async-max-execution-millis`、`max-rounds`、`max-llm-calls`、`max-total-tokens`、`max-prompt-tokens`、`message-window`、`executor.*`、`trajectory.*`）当前在 `application.yml` 中直接声明，无独立环境变量占位符，需要覆盖时可使用 Spring Boot 宽松绑定环境变量（如 `AI_AGENT_GRAPH_MAX_ROUNDS`）。

### 2.6 四角色动态模型管理与环境回退（SPEC-01）

均绑定至 `com.jiakao.ydt.agent.modelconfig.AgentModelConfigProperties`（前缀 `ai.agent.model`），密钥轮换细节见 [agent-model-key-rotation-runbook.md](../ops/agent-model-key-rotation-runbook.md)。

| 环境变量 | `application.yml` 键 | 实际消费者 | Java 默认值 | 本地默认（`application.yml`） | Compose / 生产默认 | 示例文件 |
| --- | --- | --- | --- | --- | --- | --- |
| `AI_AGENT_MODEL_CONFIG_ENABLED` | `ai.agent.model.config-enabled` | `AgentModelConfigProperties`（数据库动态配置总开关） | `false` | `true` | `${AI_AGENT_MODEL_CONFIG_ENABLED:-true}` | 全部 |
| `AI_AGENT_CONFIG_MASTER_KEY` | `ai.agent.model.master-key` | `AgentModelConfigProperties` / `AgentModelConfigCrypto`（32 字节 Base64 AES-256 主密钥） | 空 | 空 | `${AI_AGENT_CONFIG_MASTER_KEY:-}` | 全部（不写值） |
| `AI_AGENT_CONFIG_KEY_VERSION` | `ai.agent.model.key-version` | `AgentModelConfigProperties` / `AgentModelConfigCrypto` | `1` | `1` | `${AI_AGENT_CONFIG_KEY_VERSION:-1}` | 全部 |
| `AI_AGENT_CONFIG_LEGACY_MASTER_KEYS`（或 `AI_AGENT_MODEL_LEGACY_MASTER_KEYS_<ver>`） | `ai.agent.model.legacy-master-keys` | `AgentModelConfigProperties` / `AgentModelConfigCrypto`（轮换过渡期按旧版本号索引的 `Map<Integer, String>`） | 空 Map | 空 | `${AI_AGENT_CONFIG_LEGACY_MASTER_KEYS:-}` | 全部（不写值） |
| `AI_AGENT_MODEL_ALLOWED_HOSTS` | `ai.agent.model.allowed-hosts` | `AgentModelConfigProperties` / `AgentModelUrlValidator`（逗号分隔域名白名单） | 空列表 | 空 | `${AI_AGENT_MODEL_ALLOWED_HOSTS:-}` | 全部 |
| `AI_AGENT_MODEL_PROVIDER` | `ai.agent.model.provider` | `AgentModelConfigProperties`（环境回退协议） | `DASHSCOPE_NATIVE` | `DASHSCOPE_NATIVE` | `DASHSCOPE_NATIVE` | `.env.example` |
| `AI_AGENT_MODEL_BASE_URL` | `ai.agent.model.base-url` | `AgentModelConfigProperties`（环境回退地址） | `https://dashscope.aliyuncs.com` | `https://dashscope.aliyuncs.com` | `https://dashscope.aliyuncs.com` | `.env.example` |
| `AI_AGENT_MODEL_API_KEY` | `ai.agent.model.api-key` | `AgentModelConfigProperties`（环境回退密钥，缺省回退 `${DASHSCOPE_API_KEY:}`） | 空 | `${DASHSCOPE_API_KEY:}` | 回退 `DASHSCOPE_API_KEY` | `.env.example`（不写值） |
| `AI_AGENT_MODEL_NAME` | `ai.agent.model.model` | `AgentModelConfigProperties`（环境回退模型名） | `qwen-plus` | `qwen-plus` | `qwen-plus` | `.env.example` |

### 2.7 题库 RAG 与 Milvus

> **注意区分两个不同前缀的配置类**：
> - `AiRagProperties`（前缀 `ai.rag`）：控制 RAG 特性运行开关与运行时配额（维度、批大小、查询/上下文长度上限）。
> - `RagProperties`（前缀 `rag`）：控制向量集合存储与检索参数（集合名、TopK、最低相似度、单条最大长度、IVF `nlist`）。

| 环境变量 | `application.yml` 键 | 实际消费者 | Java 默认值 | 本地默认（`application.yml`） | Compose / 生产默认 | 示例文件 |
| --- | --- | --- | --- | --- | --- | --- |
| `AI_RAG_ENABLED` | `ai.rag.enabled` | `com.jiakao.ydt.config.AiRagProperties` | `false` | `true` | `${AI_RAG_ENABLED:-false}`（ECS 轻量部署关闭 Milvus） | 全部 |
| `AI_RAG_VECTOR_DIMENSION` | `ai.rag.vector-dimension` | `AiRagProperties` | `1024` | `1024` | `1024` | `.env.example` |
| `AI_RAG_EMBEDDING_BATCH_SIZE` | `ai.rag.embedding-batch-size` | `AiRagProperties` | `10` | `10` | `10` | `.env.example` |
| `AI_RAG_MAX_TOP_K` | `ai.rag.max-top-k` | `AiRagProperties` | `20` | `20` | `20` | `.env.example` |
| `AI_RAG_MAX_QUERY_CHARS` | `ai.rag.max-query-chars` | `AiRagProperties` | `2000` | `2000` | `2000` | `.env.example` |
| `AI_RAG_MAX_CONTEXT_CHARS` | `ai.rag.max-context-chars` | `AiRagProperties` | `12000` | `12000` | `12000` | `.env.example` |
| `RAG_COLLECTION` | `rag.collection` | `com.jiakao.ydt.config.RagProperties` | `ydt_driving_knowledge` | `ydt_driving_knowledge` | `ydt_driving_knowledge` | `.env.example` |
| `RAG_TOP_K` | `rag.top-k` | `RagProperties` | `5` | `5` | `5` | `.env.example` |
| `RAG_MIN_SCORE` | `rag.min-score` | `RagProperties` | `0.25` | `0.25` | `0.25` | `.env.example` |
| `RAG_CONTENT_MAX_LENGTH` | `rag.content-max-length` | `RagProperties` | `8192` | `8192` | `8192` | `.env.example` |
| `RAG_INDEX_NLIST` | `rag.index.nlist` | `RagProperties.Index` | `128` | `128` | `128` | `.env.example` |
| `MILVUS_HOST` | `milvus.host` | `com.jiakao.ydt.config.MilvusProperties` | `localhost` | `localhost` | `${MILVUS_HOST:-disabled}` | `.env.example` |
| `MILVUS_PORT` | `milvus.port` | `MilvusProperties` | `19530` | `19530` | `${MILVUS_PORT:-19530}` | `.env.example` |
| `MILVUS_USERNAME` | `milvus.username` | `MilvusProperties` | 空 | 空 | 空 | `.env.example` |
| `MILVUS_PASSWORD` | `milvus.password` | `MilvusProperties` | 空 | 空 | 空 | `.env.example`（不写值） |
| `MILVUS_DATABASE` | `milvus.database` | `MilvusProperties` | `default` | `default` | `default` | `.env.example` |
| `MILVUS_TIMEOUT_MS` | `milvus.timeout` | `MilvusProperties` | `10000` | `10000` | `10000` | `.env.example` |

### 2.8 AI 限流与请求护栏

均绑定至 `com.jiakao.ydt.config.AiRateLimitProperties`（前缀 `ai.rate-limit`）：

| 环境变量 | `application.yml` 键 | Java 默认值 | 本地默认 | Compose / 生产默认 | 示例文件 |
| --- | --- | --- | --- | --- | --- |
| `AI_RATE_LIMIT_ENABLED` | `ai.rate-limit.enabled` | `true` | `true` | `${AI_RATE_LIMIT_ENABLED:-true}` | 全部 |
| `AI_RATE_LIMIT_WINDOW_SECONDS` | `ai.rate-limit.window-seconds` | `60` | `60` | `60` | `.env.example` |
| `AI_CHAT_REQUESTS_PER_WINDOW` | `ai.rate-limit.chat-requests-per-window` | `30` | `30` | `30` | `.env.example` |
| `AI_AGENT_REQUESTS_PER_WINDOW` | `ai.rate-limit.agent-requests-per-window` | `10` | `10` | `10` | `.env.example` |
| `AI_ROLE_AGENT_REQUESTS_PER_WINDOW` | `ai.rate-limit.role-agent-requests-per-window` | `10` | `10` | `10` | `.env.example` |
| `AI_ADMIN_MODEL_TEST_REQUESTS_PER_WINDOW` | `ai.rate-limit.admin-model-test-requests-per-window` | `10` | `10` | `${AI_ADMIN_MODEL_TEST_REQUESTS_PER_WINDOW:-10}` | 全部 |
| `AI_MAX_MESSAGE_CHARS` | `ai.rate-limit.max-message-chars` | `4000` | `4000` | `4000` | `.env.example` |
| `AI_MAX_HISTORY_MESSAGES` | `ai.rate-limit.max-history-messages` | `12` | `12` | `12` | `.env.example` |
| `AI_MAX_HISTORY_ITEM_CHARS` | `ai.rate-limit.max-history-item-chars` | `2000` | `2000` | `2000` | `.env.example` |
| `AI_MAX_AGENT_GOAL_CHARS` | `ai.rate-limit.max-agent-goal-chars` | `200` | `200` | `200` | `.env.example` |
| `AI_MAX_ROLE_AGENT_FOCUS_CHARS` | `ai.rate-limit.max-role-agent-focus-chars` | `200` | `200` | `200` | `.env.example` |

> `ai.rate-limit.admin-model-test-requests-per-window`（默认 `10`）现已绑定环境变量 `AI_ADMIN_MODEL_TEST_REQUESTS_PER_WINDOW` 并接入 `AgentModelConfigService.testConnection` 限流。

### 2.9 第三方集成与容器运行时

| 环境变量 | `application.yml` / Compose 键 | 实际消费者 | Java 默认值 | 本地默认 | Compose / 生产默认 | 示例文件 |
| --- | --- | --- | --- | --- | --- | --- |
| `YDT_INTEGRATION_AMAP_KEY` | `ydt.integration.amap-key` | `com.jiakao.ydt.config.IntegrationProperties` | 空 | 空 | `${YDT_INTEGRATION_AMAP_KEY:-}` | 全部（不写值） |
| `YDT_INTEGRATION_AMAP_SECRET` | `ydt.integration.amap-secret` | `IntegrationProperties` | 空 | 空 | `${YDT_INTEGRATION_AMAP_SECRET:-}` | 全部（不写值） |
| `TZ` | Compose `mysql` / `backend` 硬编码 `Asia/Shanghai` | 容器操作系统时区 | — | 宿主机时区（JVM Jackson / JDBC 已固定 `Asia/Shanghai`） | 固定 `Asia/Shanghai`（已从 `deploy/.env.deploy.example` 移除，避免无效配置） | 不在 env 示例暴露 |

### 2.10 全链路可观测性、OpenAPI、多实例协同与表生命周期（商用 SaaS 包 6，2027-01-01 新增）

均绑定至 `ObservabilityProperties`（`app.observability`）、`ScalingProperties`（`app.scaling`）、`TableLifecycleProperties`（`app.lifecycle`）以及 Spring Boot Actuator / SpringDoc 标准属性：

| 环境变量 | `application.yml` / Compose 键 | 实际消费者 | Java 默认值 | 本地默认（`application.yml`） | Compose / 生产默认 | 示例文件 |
| --- | --- | --- | --- | --- | --- | --- |
| `MANAGEMENT_ENDPOINTS_INCLUDE` | `management.endpoints.web.exposure.include` | Spring Boot Actuator | `health` | `health,info,prometheus` | `${MANAGEMENT_ENDPOINTS_INCLUDE:-health,info,prometheus}` | 全部 |
| `APP_OBSERVABILITY_PROMETHEUS_PUBLIC` | `app.observability.prometheus-public` | `ObservabilityProperties` / `SecurityConfig`（`false` 时需 `ADMIN` 角色） | `false` | `false` | `${APP_OBSERVABILITY_PROMETHEUS_PUBLIC:-false}` | 全部 |
| `LOG_JSON_ENABLED` | `app.observability.json-logging-enabled` | `ObservabilityProperties` / `StructuredJsonLoggingCustomizer` | `false` | `false` | `${LOG_JSON_ENABLED:-false}` | 全部 |
| `APP_OPENAPI_ENABLED` | `springdoc.api-docs.enabled`、`springdoc.swagger-ui.enabled` | SpringDoc OpenAPI / `OpenApiConfig` | `true` | `true` | `${APP_OPENAPI_ENABLED:-false}`（生产默认关闭） | 全部 |
| `APP_OPENAPI_PUBLIC` | `app.observability.openapi-public` | `ObservabilityProperties` / `SecurityConfig`（`false` 时需 `ADMIN` 角色） | `false` | `false` | `${APP_OPENAPI_PUBLIC:-false}` | 全部 |
| `APP_SCALING_REDIS_ENABLED` | `app.scaling.redis-enabled` | `ScalingProperties`（控制 `RedisPubSubRealtimeFanout`、`RedisLuaRateLimitCounterStore`、`RedisAgentAsyncQueueCoordinator`、`AgentModelCacheInvalidator` 与归档分布式锁） | `false` | `false`（匹配 `SPRING_CACHE_TYPE=simple`） | `${APP_SCALING_REDIS_ENABLED:-true}` | 全部 |
| `APP_SCALING_AGENT_GLOBAL_MAX_CONCURRENCY` | `app.scaling.agent-global-max-concurrency` | `ScalingProperties` / `RedisAgentAsyncQueueCoordinator`（`<=0` 时默认取 `workers + queueCapacity` 即 `12`） | `0` | `0` | `${APP_SCALING_AGENT_GLOBAL_MAX_CONCURRENCY:-0}` | 全部 |
| `APP_SCALING_LEASE_TTL_SECONDS` | `app.scaling.lease-ttl-seconds` | `ScalingProperties` / `AgentGraphAsyncExecutor` / `AgentLeaseRecoveryScheduler` | `45` | `45` | `${APP_SCALING_LEASE_TTL_SECONDS:-45}` | 全部 |
| `APP_SCALING_HEARTBEAT_INTERVAL_SECONDS` | `app.scaling.heartbeat-interval-seconds` | `ScalingProperties` / `AgentGraphAsyncExecutor` 守护续约线程 | `10` | `10` | `${APP_SCALING_HEARTBEAT_INTERVAL_SECONDS:-10}` | 全部 |
| `APP_LIFECYCLE_ENABLED` | `app.lifecycle.enabled` | `TableLifecycleProperties` / `TableLifecycleScheduler` | `true` | `true` | `${APP_LIFECYCLE_ENABLED:-true}` | 全部 |
| `APP_LIFECYCLE_ARCHIVE_ENABLED` | `app.lifecycle.archive-enabled` | `TableLifecycleProperties` / `TableLifecycleArchiverService`（归档至 `*_archive` 后再删除原表） | `true` | `true` | `${APP_LIFECYCLE_ARCHIVE_ENABLED:-true}` | 全部 |
| `APP_LIFECYCLE_CRON` | `app.lifecycle.cron` | `TableLifecycleProperties` / `TableLifecycleScheduler`（`Asia/Shanghai`） | `0 30 3 * * ?` | `0 30 3 * * ?` | `${APP_LIFECYCLE_CRON:-0 30 3 * * ?}` | 全部 |
| `APP_LIFECYCLE_BATCH_SIZE` | `app.lifecycle.batch-size` | `TableLifecycleProperties` / `TableLifecycleArchiverService`（单批上限，防锁表） | `500` | `500` | `${APP_LIFECYCLE_BATCH_SIZE:-500}` | 全部 |
| `APP_LIFECYCLE_MAX_BATCHES_PER_TABLE` | `app.lifecycle.max-batches-per-table` | `TableLifecycleProperties` / `TableLifecycleArchiverService`（每表每轮最多批数） | `20` | `20` | `20`（可用环境变量覆盖） | `application.yml` |
| `APP_LIFECYCLE_BATCH_PAUSE_MILLIS` | `app.lifecycle.batch-pause-millis` | `TableLifecycleProperties` / `TableLifecycleArchiverService`（批间休眠毫秒） | `50` | `50` | `50`（可用环境变量覆盖） | `application.yml` |
| `APP_LIFECYCLE_AGENT_RUN_DAYS` | `app.lifecycle.agent-run-retention-days` | `TableLifecycleProperties` / `TableLifecycleArchiverService`（`biz_ai_agent_run` 终态保留天数） | `90` | `90` | `${APP_LIFECYCLE_AGENT_RUN_DAYS:-90}` | 全部 |
| `APP_LIFECYCLE_MOCK_EXAM_SESSION_DAYS` | `app.lifecycle.mock-exam-session-retention-days` | `TableLifecycleProperties` / `TableLifecycleArchiverService`（`biz_mock_exam_session` 过期会话保留天数） | `7` | `7` | `7`（可用环境变量覆盖） | `application.yml` |
| `APP_LIFECYCLE_ALERT_READ_DAYS` | `app.lifecycle.alert-read-retention-days` | `TableLifecycleProperties` / `TableLifecycleArchiverService`（`biz_alert_notification` 已读/已处理保留天数） | `30` | `30` | `30`（可用环境变量覆盖） | `application.yml` |
| `APP_LIFECYCLE_REFRESH_TOKEN_DAYS` | `app.lifecycle.refresh-token-retention-days` | `TableLifecycleProperties` / `TableLifecycleArchiverService`（`sys_refresh_token` 已吊销/过期保留天数） | `7` | `7` | `7`（可用环境变量覆盖） | `application.yml` |
| `APP_LIFECYCLE_CHAT_MSG_DAYS` | `app.lifecycle.chat-message-retention-days` | `TableLifecycleProperties` / `TableLifecycleArchiverService`（`biz_chat_message` 冷数据归档阈值天数，保留群精华） | `180` | `180` | `${APP_LIFECYCLE_CHAT_MSG_DAYS:-180}` | 全部 |

> **可观测性硬编码/自动装配项**：`application.yml` 同时声明 `logging.pattern.level: "%5p [%X{traceId:-}]"`、`management.metrics.distribution.percentiles-histogram.ydt.llm.ttft: true`、`management.metrics.distribution.percentiles-histogram.ydt.agent.run.duration: true` 与 `management.metrics.tags.application: ${spring.application.name}`，以确保全链路 `traceId` 与 Prometheus 延迟直方图桶开箱可用。

## 3. 同名多消费者与无消费者键审计

代码核对发现以下历史残留或一对多映射，配置排障时必须以“实际 Java 消费者”为准：

1. **`AI_CHAT_MODEL` 的 4 处 YAML 映射**：
   - `spring.ai.dashscope.chat.options.model`：**有消费者**（Spring AI Alibaba `DashScopeChatAutoConfiguration`，提供默认 `DashScopeChatModel` Bean）；
   - `dashscope.chat.chat-model`：**有消费者**（`com.jiakao.ydt.config.OpenAiProperties`，供首页 AI 问答与流式对话使用）；
   - `ai.model.chat-model`：**无任何 Java 消费者**（历史占位配置，修改不会影响运行时）；
   - `rag.model`：**无任何 Java 消费者**（`RagProperties` 不存在 `model` 字段）。
2. **`ai.model.*` 整段无消费者**：
   - `ai.model.provider`（`${AI_MODEL_PROVIDER:dashscope}`）、`ai.model.chat-model`、`ai.model.embedding-model` 当前均无任何 Java `@ConfigurationProperties` 或 `@Value` 读取者；Embedding 模型实际由 `DashScopeEmbeddingClient` 读取 `dashscope.embedding.model`（同样引用 `${AI_EMBEDDING_MODEL:text-embedding-v4}`）。
3. **`rag.document.chunk.*` 无消费者**：
   - `rag.document.chunk.max-size`（`RAG_CHUNK_MAX_SIZE`）与 `rag.document.chunk.overlap`（`RAG_CHUNK_OVERLAP`）在 `RagProperties` 中无对应字段，当前未参与题库文档构建。
4. **`RagProperties` 与 `AiRagProperties` 禁止混写**：
   - `RagProperties` 绑定 `rag.*`（存储/检索参数），`AiRagProperties` 绑定 `ai.rag.*`（运行时总开关与配额）；两者分属不同配置类，不可将 `rag.enabled` 误当成开关或将 `ai.rag.top-k` 误当成检索条数。

## 4. 启动前校验与运维约定

- 部署或启动前执行 `scripts/check-env.sh` 校验必需环境变量是否已配置（支持 `--mode deploy` 与 `--mode local`，支持 `--env-file <path>`）；
- 缺失必需变量时脚本立即以非零状态码退出，仅输出缺失的变量名，**绝不打印任何变量值**；
- `deploy/docker-compose.yml` 中的业务特性开关全部使用 `${VAR:-default}` 形式，不再用字面量硬编码覆盖 `.env.deploy`。

## 参考

- `springboot/src/main/resources/application.yml`
- `deploy/docker-compose.yml`
- `.env.example`、`deploy/.env.deploy.example`
- `scripts/check-env.sh`
- `docs/ops/agent-model-key-rotation-runbook.md`
- `docs/refactor-specs/03-阶段2B-应用架构与运维.md`（FR-2B-03 / §7）

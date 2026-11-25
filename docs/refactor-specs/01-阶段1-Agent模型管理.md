# 阶段 1：四角色 Agent 模型管理——需求与详细设计书

| 项 | 内容 |
|---|---|
| 文档 ID | SPEC-01 |
| 版本 | v1.2（2026-11-25 可行性复审修订；v1.1 为 2026-11-24 文档审阅） |
| 状态 | 已审阅，待阶段 0 验收后开工 |
| 前置依赖 | SPEC-00 阶段 0 验收通过 |
| 下游依赖 | 阶段 2A/2B/3 都依赖本阶段合并 |
| 分支 | `feat/agent-model-config` |
| 总开关 | `AI_AGENT_MODEL_CONFIG_ENABLED`，默认 `false` |
| 数据迁移 | `V20261124__agent_model_config.sql` / `R20261124__agent_model_config.sql` |

---

## 第一部分：需求文档

### 1. 背景

当前四张角色图共用一个 `@Primary agentGraphChatModel`，模型名固定为 `qwen-plus`，底层是自动配置的 DashScope 模型。管理员无法在页面上切换模型、网关地址或 Key；任何切换都依赖环境变量和重启。

本阶段在系统重构前完成“模型接入配置化”，目标是让管理员安全地管理四个角色 Agent 的模型，同时保证：

- 不影响首页普通问答、RAG、Embedding；
- 一次运行只使用一个模型配置；
- 保存新配置不改变正在运行或排队中的任务；
- API Key 不泄露、配置可审计、可回滚。

### 2. 用户角色

| 角色 | 权限 |
|---|---|
| ADMIN | 查看/新增模型配置修订、测试连接、查看历史、启用或回退 |
| COACH / SCHOOL / STUDENT | 无管理权限；只使用管理员配置的模型 |
| 运维 | 注入主密钥、回退环境配置、查看脱敏运行记录 |

管理员可以配置 ADMIN Agent 本身的模型，但该能力不改变平台管理权限。

### 3. 用户故事

- 作为管理员，我可以在一个页面看到全局默认与四个角色的当前配置及来源。
- 作为管理员，我可以只修改教练角色的模型，而不影响学员、驾校、管理员。
- 作为管理员，我可以自定义 `baseUrl`、`apiKey`、`modelName`，避免改环境变量和重启。
- 作为管理员，我在保存前可以测试普通对话和工具调用，避免“能聊天但 Agent 无法工作”。
- 作为管理员，我修改配置后可以确认新任务才生效，历史任务仍能解释使用了哪个版本。
- 作为安全负责人，我可以确认页面、日志、轨迹都不会回显 Key。

### 4. 功能需求

#### FR-01-01 全局配置

系统必须支持一份 `GLOBAL` 配置，包含：

- `providerType`：`OPENAI_COMPATIBLE` 或 `DASHSCOPE_NATIVE`；
- `baseUrl`；
- `modelName`；
- `apiKey`；
- `useConfig`：是否启用数据库配置；关闭时回退环境变量。

#### FR-01-02 角色覆盖

系统必须支持 `STUDENT`、`COACH`、`SCHOOL`、`ADMIN` 四个作用域的独立修订。

- 某字段为空时继承全局同名字段；
- 角色可只覆盖模型名、只覆盖 Key，或同时覆盖 URL/Key/模型；
- `useConfig=false` 时该角色整体回退全局/环境；
- 不允许因字段继承把旧 Key 发送到新 URL。

#### FR-01-03 端点与凭据绑定

每条 API Key 必须绑定保存时的规范化 Origin：

- Origin = `scheme://host:port`，默认端口规范化；
- 角色修改了 URL 的 Origin 且没有重新输入 Key 时，保存失败；
- 全局修改 URL 后，旧 Key 不得发往新 Origin；
- 环境变量 Key 只能配合环境变量 Base URL 使用；
- 运行、连接测试、缓存都必须复核绑定。

#### FR-01-04 不可变修订

- 每次保存新增一条修订，不更新旧行；
- 同作用域修订号单调递增；
- 更新时客户端必须提交 `expectedRevision`；
- 冲突返回信封 code `409`（HTTP 200，见 §16），不得覆盖他人修改；
- 回滚通过复制旧值生成新修订完成；
- 被运行记录引用的修订不可物理删除。

#### FR-01-05 运行固定

- 任务提交时解析一次配置；
- 同步和异步都记录使用的全局/角色修订；
- 异步 `Prepared` 携带不可变配置快照；
- 正在运行和排队任务不读取后续最新配置；
- 单次运行中所有专家、最终作者、格式化、重试使用同一配置。

#### FR-01-06 连接测试

保存前必须可以测试：

1. 普通对话请求成功；
2. 工具调用往返成功（强制或明确观察到一次工具调用）；
3. 返回结构符合协议；
4. 超时、鉴权失败、限流、工具不支持可区分。

连接测试不得发送真实业务数据。

#### FR-01-07 管理页面

页面必须提供：

- 全局配置卡 + 四个角色卡；
- 生效来源（ENV / GLOBAL / ROLE）、修订号、配置状态；
- Key“已配置/未配置”，不显示 Key 内容、末四位或指纹；
- 表单校验、测试连接、保存、查看历史、回滚；
- 保存成功后清空组件内 Key 明文；
- 仅 ADMIN 可见/可操作。

#### FR-01-08 审计与排障

- 修订记录包含操作者、时间、变更说明、修订号；
- 运行记录可追溯模型名、Base URL、配置来源、全局/角色修订；
- 普通用户历史接口不返回内部 Base URL 和修订细节；
- 不记录完整 prompt、上游响应体或 Key。

#### FR-01-09 回退兼容

- 总开关关闭时，四角色行为与改造前一致；
- 历史运行行没有新字段时可正常读取；
- 首页问答、RAG、Embedding 行为保持不变；
- 失败时任务仍按既有降级合同返回中文非空结果。

#### FR-01-10 供应商协议适配

- `OPENAI_COMPATIBLE`：`/chat/completions` 兼容接口，必须支持工具调用；
- `DASHSCOPE_NATIVE`：现有 DashScope 原生接口；
- 工厂层隔离协议，图编排不直接依赖具体厂商；
- 协议适配失败时不得伪装成功，必须有明确可操作错误。

### 5. 非功能需求

| ID | 要求 |
|---|---|
| NFR-01-01 | Key 使用 AES-256-GCM 加密，AAD 绑定作用域/修订/keyVersion |
| NFR-01-02 | Key 指纹使用 HMAC-SHA256，不返回前端 |
| NFR-01-03 | URL 默认 HTTPS；禁止 file/jar/ftp/jdbc；默认拒绝私网/metadata 地址 |
| NFR-01-04 | 连接测试、管理接口和模型调用都有超时；测试接口有管理员级限流 |
| NFR-01-05 | 管理接口 P95 < 2s（不含上游连接测试）；测试接口受上游超时约束 |
| NFR-01-06 | 配置读取不引入跨请求可变单例；并发运行不串模型 |
| NFR-01-07 | 数据库迁移 additive-only，旧版本代码可忽略新列/新表 |
| NFR-01-08 | 所有错误信息中文、可操作，不回显上游响应体或密钥 |

### 6. 不做项

- 不做每张专家卡独立模型（本阶段是每角色一套模型）。
- 不做普通问答/RAG 的模型配置。
- 不做管理员自定义提示词。
- 不引入 Nacos。
- 不做自动跨供应商故障转移。
- 不做主密钥一键轮换页面。

---

## 第二部分：详细设计书

### 7. 现状与改造点

| 现状 | 改造 |
|---|---|
| `AgentGraphModelConfiguration` 创建单例 `agentGraphChatModel`，固定 `qwen-plus` | 保留为环境回退/测试 Bean；生产运行改为每任务从工厂取模型 |
| `AgentGraphRegistry` 构造期持有 `TracedChatModel`，建图时直接使用 | `runTraced` 显式接收 `TracedChatModel`；注册表不再决定模型；`run/runAsync` 只保留给测试/诊断并固定走环境回退 |
| `AgentGraphExecutionService` 持有单例 `tracedChatModel` | 去掉运行期单例依赖；提交时解析配置，执行时创建 Traced 包装 |
| 异步队列交接 `Prepared` | `Prepared` 增加不可变模型快照；不改为交接裸 runId |
| `AiAgentRunService.start` 只写图/请求 | 增加模型修订与显示字段的写入重载 |
| 普通问答 `OpenAiChatService` 独立客户端 | 不改 |

### 8. 总体结构

```text
Admin UI
  └─ AgentModelSettings.vue
       └─ /api/admin/ai-agent-models
            └─ AgentModelConfigController
                 └─ AgentModelConfigService
                      ├─ AgentModelConfigCrypto
                      ├─ AgentModelConfigValidator
                      ├─ AgentModelConfigRepository
                      └─ AgentConnectionProbe

Task submit
  └─ AgentGraphExecutionService.prepare(...)
       ├─ AgentModelResolver.resolve(roleCode)
       ├─ runService.start(..., modelPin)
       └─ Prepared(user, request, ..., modelSnapshot)

Task execute
  └─ AgentGraphExecutionService.execute(Prepared)
       ├─ AgentChatModelFactory.raw(snapshot)
       ├─ new TracedChatModel(raw, snapshot.modelName, logger)
       └─ registry.runTraced(..., tracedModel)
```

### 9. 数据模型

#### 9.1 配置表 DDL

```sql
CREATE TABLE IF NOT EXISTS `sys_agent_model_config` (
  `id` bigint UNSIGNED NOT NULL AUTO_INCREMENT,
  `scope_code` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
  `revision` int UNSIGNED NOT NULL,
  `provider_type` varchar(32) CHARACTER SET ascii COLLATE ascii_bin NULL,
  `base_url` varchar(512) NULL,
  `model_name` varchar(128) NULL,
  `api_key_ciphertext` text NULL,
  `api_key_nonce` varchar(32) CHARACTER SET ascii COLLATE ascii_bin NULL,
  `api_key_fingerprint` char(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
  `api_key_bound_origin` varchar(255) CHARACTER SET ascii COLLATE ascii_bin NULL,
  `key_version` smallint UNSIGNED NOT NULL DEFAULT 1,
  `use_config` tinyint(1) NOT NULL DEFAULT 1,
  `change_note` varchar(255) NULL,
  `created_by` bigint UNSIGNED NOT NULL,
  `create_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (`id`),
  UNIQUE KEY `uk_agent_model_scope_revision` (`scope_code`, `revision`),
  KEY `idx_agent_model_scope_latest` (`scope_code`, `revision` DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci
  COMMENT='四角色 Agent 模型配置不可变修订';
```

字段语义：

- `scope_code`: `GLOBAL/STUDENT/COACH/SCHOOL/ADMIN`。
- 空 `base_url` / `model_name` / Key 表示继承，不是空字符串。
- `use_config=0`：该修订不启用，回退父级/环境。
- `provider_type`：`GLOBAL` 必填；角色为 NULL 时继承全局，避免只覆盖模型名时被迫复制协议。
- `api_key_bound_origin`：Key 允许发送的规范化 Origin。
- 仅 `GLOBAL` 必须能够形成完整配置；角色可以只保存覆盖字段。

#### 9.2 运行固定字段

```sql
ALTER TABLE `biz_ai_agent_run`
  ADD COLUMN `model_scope_code` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NULL
    COMMENT '本次运行的角色模型作用域' AFTER `graph_id`,
  ADD COLUMN `model_global_revision` int UNSIGNED NULL
    COMMENT '全局配置修订，环境回退时为空' AFTER `model_scope_code`,
  ADD COLUMN `model_role_revision` int UNSIGNED NULL
    COMMENT '角色覆盖修订，无覆盖时为空' AFTER `model_global_revision`,
  ADD COLUMN `model_name` varchar(128) NULL
    COMMENT '本次运行模型名' AFTER `model_role_revision`,
  ADD COLUMN `model_base_url` varchar(512) NULL
    COMMENT '本次运行模型地址，仅审计展示' AFTER `model_name`,
  ADD COLUMN `model_config_source` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NULL
    COMMENT 'ENV/GLOBAL/ROLE' AFTER `model_base_url`;
```

不得新增 Key 列。`request_json/result_json/trajectory_json` 也不得写 Key。

#### 9.3 回滚脚本

`R20261124__agent_model_config.sql`：

```sql
ALTER TABLE `biz_ai_agent_run`
  DROP COLUMN `model_config_source`,
  DROP COLUMN `model_base_url`,
  DROP COLUMN `model_name`,
  DROP COLUMN `model_role_revision`,
  DROP COLUMN `model_global_revision`,
  DROP COLUMN `model_scope_code`;

DROP TABLE IF EXISTS `sys_agent_model_config`;
```

回滚只在未产生运行依赖时执行；生产优先使用功能开关。

与 GLOBAL-05“迁移 additive-only”的关系：正向迁移是 additive；这里的 `DROP` 是**应急回滚脚本**，只有当配置表还没有被运行记录引用、且负责人书面批准时才执行。一旦有历史运行引用了修订号，就只能前向修复或关闭开关，不能删表删列。

### 10. 配置解析设计

#### 10.1 优先级

```text
角色字段（非 null）
  > 全局字段（非 null）
  > ai.agent.model.* 环境回退
  > 无配置错误
```

凭据是例外：Key 必须与最终 `baseUrl` 的 Origin 匹配。

`roleCode` 只来自服务端登录身份（`SecurityUser` 的角色码），与 `RoleAgentType` 同名（`STUDENT/COACH/SCHOOL/ADMIN`）；空值或未知角色必须拒绝并给出中文错误，**不得默认落到 `GLOBAL` 或 `ADMIN`**。客户端不能通过请求参数指定角色或作用域。

#### 10.2 生效判定

```text
if roleRevision.exists && role.useConfig:
    source = ROLE
else if globalRevision.exists && global.useConfig:
    source = GLOBAL
else:
    source = ENV
```

对每个字段：

- 角色值非空取角色；
- 否则全局值非空取全局；
- 否则环境值；
- Key 继承前校验最终 Origin 与 Key 绑定 Origin 相同；
- `providerType` 与 `baseUrl` 必须成对自洽：角色覆盖 `baseUrl` 时，若继承来的 `providerType` 与新地址协议不匹配，保存必须拒绝（要求同时覆盖 `providerType`），不能先存下再在运行期失败。

#### 10.3 环境回退

```yaml
ai:
  agent:
    model:
      provider: ${AI_AGENT_MODEL_PROVIDER:DASHSCOPE_NATIVE}
      base-url: ${AI_AGENT_MODEL_BASE_URL:https://dashscope.aliyuncs.com}
      api-key: ${AI_AGENT_MODEL_API_KEY:${DASHSCOPE_API_KEY:}}
      model: ${AI_AGENT_MODEL_NAME:qwen-plus}
```

普通问答/RAG 的配置键不迁移、不改语义。

### 11. 领域模型与类设计

```java
enum AgentModelScope { GLOBAL, STUDENT, COACH, SCHOOL, ADMIN }
enum AgentModelProvider { OPENAI_COMPATIBLE, DASHSCOPE_NATIVE }
enum AgentModelConfigSource { ENV, GLOBAL, ROLE }

final class ResolvedAgentModelConfig {
    AgentModelScope scope;
    AgentModelProvider provider;
    String baseUrl;
    String modelName;
    String apiKey;              // 内存中必要；toString/日志/序列化必须掩码
    String apiKeyFingerprint;
    String apiKeyBoundOrigin;
    Integer globalRevision;
    Integer roleRevision;
    AgentModelConfigSource source;
}

interface AgentModelResolver {
    ResolvedAgentModelConfig resolve(String roleCode);
    ResolvedAgentModelConfig resolvePinned(int globalRevision, int roleRevision, String roleCode);
}

interface AgentRawChatModelFactory {
    ChatModel create(ResolvedAgentModelConfig config, Duration timeout);
}
```

设计要求：

- `ResolvedAgentModelConfig.toString()` 不输出 Key，只输出 `apiKey=[REDACTED]`。
- 不把该对象放进可序列化的 API DTO。
- `AgentModelClientCache` 缓存 `ChatModel`，键至少包含 `provider + origin + model + fingerprint + timeout`，容量有上限。
- `TracedChatModel` 每任务独立创建，不复用轨迹/护栏状态。

### 12. 模型工厂设计

#### 12.1 DashScope 原生

- 使用 `DashScopeApi.builder().baseUrl(...).apiKey(...)` 与 `DashScopeChatModel`。
- 保留现有 tool-calling 参数与超时策略。
- 不改变 `DashScopeChatOptions` 的既有语义。

#### 12.2 OpenAI-Compatible

**依赖引入方式（2026-11-25 核实）**

| 项 | 结论 |
|---|---|
| 引入哪个构件 | 只引核心库 `org.springframework.ai:spring-ai-openai`，版本由现有 `spring-ai-bom` 管理，不手写版本号 |
| 禁止引入 | `spring-ai-starter-model-openai` 与 `spring-ai-autoconfigure-model-openai` |
| 为什么 | 自动配置类 `OpenAiChatAutoConfiguration` 位于独立的 autoconfigure 模块，核心库不含（已核对 1.1.0 jar 条目：0 个自动配置类）。该自动配置的激活条件是 `spring.ai.model.chat`（`matchIfMissing=true`），并对空 Key 做 `Assert.hasText`——引入 starter 会让应用在“缺省配置 + 无 OpenAI Key”下启动失败 |
| 可获取性 | 当前实际使用的本地仓库 `D:/maven/mavenrepos` 没有该构件，需联网从 Maven Central 拉取（已探测可达）。CI/离线环境需预先确认 |
| 字节码 | 核心库 class 主版本号 61（Java 17），与项目一致 |
| 不复用 DeepSeek | classpath 上已有 `spring-ai-alibaba-graph-core` 传递带入的 `spring-ai-deepseek` 1.0.0；它是另一个厂商的专用客户端，不是通用 OpenAI 适配器，不得拿来充当本阶段实现 |

**实现**

- 使用官方 `OpenAiApi` / `OpenAiChatModel` 手工构建，不自行实现 `/chat/completions` 协议；
- 必须验证工具调用消息往返、并行工具调用（若供应商支持）、错误映射。

**已核实、可收窄 POC 的结论**

- RC2 的 `AgentLlmNode` 字段与 `buildChatOptions` 使用通用 `ToolCallingChatOptions`，没有 DashScope 硬编码；厂商耦合只存在于项目自己的 `TracedChatModel.pinOptions`（见 §12.3）；
- `AgentModelInvoker` 只依赖 `ChatModel`，`ProviderFailureInterceptor` 靠 `"Exception: "` 哨兵判定，都不绑定厂商；
- 所以 POC 的范围是“`OpenAiChatModel` 在 RC2 图运行时能否完成一次真实工具调用往返”，不必再验证框架层的类型兼容性。

**仍未验证**：`spring-ai-openai 1.1.0` 与 RC2 图运行时的真实工具调用往返，必须由 T1-5 实跑得出结论。若不兼容，暂停阶段 1 发布，不降级为只支持单一协议。

#### 12.3 选项固定

`TracedChatModel` 当前使用 DashScope 专用 options 固定模型。改造为：

- 将调用方 options 拷贝为目标协议 options；
- 设置本次 `modelName`；
- 保留 tool definitions/tool choice 等工具字段；
- 不修改 delegate 或调用方原对象。

### 13. 运行固定设计

#### 13.1 Prepared 变化

```text
Prepared(
  user,
  request,
  roleAgentType,
  runId,
  requestId,
  deadlineNanos,
  factCutoffAt,
  modelSnapshot,   // 新增，不可变
  issuance
)
```

`modelSnapshot` 默认 `toString` 必须脱敏；`Prepared` 不允许序列化到磁盘。

当前异步队列是进程内有界线程池（`AgentGraphAsyncExecutor`），`Prepared` 只在内存中交接。若未来改成持久化队列，必须先把快照换成“不含明文 Key 的修订引用 + 运行时再解密”，不能直接序列化 `Prepared`，否则 Key 会落盘。

#### 13.2 提交流程

```text
1. 解析角色配置（可能失败）
2. 规范化请求
3. prepareAsync 在准入租约内：
   a. 计算预算/截止点/请求 ID
   b. runService.start(..., graphId, modelPin)
   c. 返回 Prepared(含快照)
4. 建行失败：不交接，容量归还
5. 交接失败：既有 abandon 逻辑收 FAILED
```

配置解析失败必须发生在 `start` 前，不能留下孤儿 RUNNING。

#### 13.3 执行流程

```text
execute(prepared)
  → rawModel = cache.get(prepared.modelSnapshot)
  → traced = new TracedChatModel(rawModel, modelName, structuredLogger)
  → registry.runTraced(..., traced)
  → formatter/finalAuthorRetry 使用同一个 traced
```

### 14. 管理接口设计

统一前缀：`/admin/ai-agent-models`，全部 `@PreAuthorize("hasRole('ADMIN')")`。经 `server.servlet.context-path=/api` 后实际路径为 `/api/admin/ai-agent-models`，前端 `request.js` 的 `baseURL=/api` 无需额外改动。

> 这是新增的管理员路由分区：现有 Controller 没有 `/admin` 前缀（见 `springboot/src/main/java/com/jiakao/ydt/controller/`），管理员权限通过方法级 `@PreAuthorize` 控制。**本版默认按 `/admin` 实施**，只需在 T1-7 开工前确认，不阻塞阶段 0。若评审决定沿用扁平风格，必须把 SPEC-01、SPEC-03 与前端路径一次性改成同一前缀，不允许混用。
>
> 安全配置现状：`config/SecurityConfig.java` 以 `anyRequest().authenticated()` 收口，只有注册、公开查询和 `/ai/chat` 等在 `permitAll` 白名单里；`/admin/**` **不得**加入该白名单，也不需要新增。T1-7 必须补未登录 401、非 ADMIN 403 两条测试，防止“方法注解加了但过滤器层放行”。

#### 14.1 查询

`GET /admin/ai-agent-models`

```json
{
  "code": 0,
  "message": "成功",
  "data": {
    "enabled": false,
    "masterKeyConfigured": true,
    "environmentFallback": {
      "configured": true,
      "provider": "DASHSCOPE_NATIVE",
      "baseUrl": "https://dashscope.aliyuncs.com",
      "modelName": "qwen-plus",
      "apiKeyConfigured": true
    },
    "global": {
      "revision": 3,
      "providerType": "OPENAI_COMPATIBLE",
      "baseUrl": "https://gateway.example.com/v1",
      "modelName": "qwen-plus",
      "apiKeyConfigured": true,
      "useConfig": true,
      "updatedBy": "admin",
      "updatedAt": "2026-11-24T21:00:00+08:00"
    },
    "roles": {
      "STUDENT": { "source": "GLOBAL", "revision": 3, "overrides": [] },
      "COACH": { "source": "ROLE", "revision": 5, "overrides": ["modelName", "apiKey"] },
      "SCHOOL": { "source": "GLOBAL", "revision": 3, "overrides": [] },
      "ADMIN": { "source": "GLOBAL", "revision": 3, "overrides": [] }
    }
  }
}
```

不得返回 `apiKey`、密文、nonce、指纹、完整 Origin 绑定明细。`updatedBy` 由 `created_by` 关联 `sys_user` 取显示名，取不到时回退为用户 ID；不要为了展示名在配置表里再存一份可变的用户名快照。

#### 14.2 保存修订

`PUT /admin/ai-agent-models/{scope}`

```json
{
  "expectedRevision": 3,
  "providerType": "OPENAI_COMPATIBLE",
  "baseUrl": "https://gateway.example.com/v1",
  "modelName": "qwen-plus",
  "apiKeyAction": "KEEP",
  "apiKey": null,
  "useConfig": true,
  "changeNote": "切换教练备用网关"
}
```

规则：

- `scope` 必须是五个枚举之一；
- `providerType` 对 `GLOBAL` 必填，对角色可传 null 表示继承；
- 角色覆盖 `baseUrl` 时，最终 `providerType` 必须与地址协议自洽，否则返回信封 code `400`；不能把 `DASHSCOPE_NATIVE` 的 Key 发到 OpenAI 兼容端点上；
- `expectedRevision` 必填；无当前行时传 `0`，第一条成功修订固定为 `revision=1`，之后单调递增；
- `KEEP` 时服务端解密旧 Key，并按**新修订**的 AAD 重新加密后再插入；没有旧 Key 时 `KEEP` 非法；
- 修改 Origin 时 `KEEP` 非法，必须 `REPLACE`；
- `REPLACE` 时 Key 非空；
- `CLEAR` 且保留自定义 URL：非法；
- 自定义 URL + 无匹配 Key：非法；
- 事务内计算新 revision，唯一键冲突转为信封 code `409`。

成功响应返回新修订摘要，不含 Key。

#### 14.3 测试连接

`POST /admin/ai-agent-models/{scope}/test`

```json
{
  "providerType": "OPENAI_COMPATIBLE",
  "baseUrl": "https://gateway.example.com/v1",
  "modelName": "qwen-plus",
  "apiKeyAction": "KEEP",
  "apiKey": null
}
```

响应：

```json
{
  "code": 0,
  "message": "成功",
  "data": {
    "chat": "OK",
    "toolCall": "OK",
    "latencyMs": 842,
    "model": "qwen-plus",
    "message": "连接可用，工具调用已通过"
  }
}
```

失败返回可判定类别：`INVALID_URL`、`AUTH_FAILED`、`TIMEOUT`、`RATE_LIMITED`、`TOOL_UNSUPPORTED`、`INVALID_RESPONSE`。不得返回上游完整响应体。

#### 14.4 修订历史

`GET /admin/ai-agent-models/{scope}/revisions?page=1&pageSize=20`

返回修订号、变更字段列表、变更说明、操作者、时间、Key 是否配置。分页使用稳定排序 `revision DESC`。

### 15. 前端设计

文件：

- `vue/src/views/admin/AgentModelSettings.vue`
- `vue/src/features/agent-model/agentModelForm.js`
- `vue/src/api/agentModel.js`
- `vue/src/components/admin/AgentModelScopeCard.vue`
- `vue/src/components/admin/AgentModelTestDialog.vue`
- 测试：`AgentModelSettings.spec.js`、`agentModelForm.spec.js`

路由：

```js
{
  path: 'agent-model-settings',
  name: 'AgentModelSettings',
  component: () => import('@/views/admin/AgentModelSettings.vue'),
  meta: { title: 'Agent 模型配置', roles: ['ADMIN'] }
}
```

菜单：

- 本阶段新增项可以从路由表派生，至少不能出现一份独立的权限数组；
- 现有 17 条菜单的全量派生留到阶段 6，避免功能 PR 同时大改导航；
- 加测试：路由/菜单对本页面 path 与 roles 一致。

页面状态：

1. 加载中：骨架/禁用保存。
2. 主密钥缺失：顶部红色状态条；可查看非敏感字段（模型名、Base URL、生效来源、修订号），Key 状态显示“不可用”；保存/测试禁用。密文字段不能“解密后展示”，缺失主密钥时一律按不可用处理。
3. 数据库配置关闭：顶部说明“当前使用环境变量”；允许查看与**保存修订**（落库），但保存响应必须提示“已保存，总开关开启后对新任务生效”。不要因为开关关闭就拒绝保存，否则无法先配置、再灰度。
4. 正常：全局卡 + 四角色卡。
5. 测试中：按钮 loading，禁止重复提交。
6. 保存冲突：提示刷新后重试，不覆盖。
7. 测试成功/失败：区分对话与工具调用结果。
8. 历史抽屉：显示修订，回滚需二次确认。
9. 保存成功：清空 Key 输入组件内存，提示新任务生效。

路径约定：前端 `vue/src/api/request.js` 的 `baseURL` 是 `/api`（`vue/vite.config.js` 已把 `/api` 代理到 `VITE_API_TARGET`，默认 `http://127.0.0.1:8080`），后端 `server.servlet.context-path` 也是 `/api`。因此页面里请求路径写 `/admin/ai-agent-models`，**不要**再带 `/api`，否则会变成 `/api/api/admin/...`。

### 16. 错误语义

现有契约是 `GlobalExceptionHandler` 统一返回 **HTTP 200 + `R` 信封**，业务码在 `ResultCode` 中（已含 400/401/403/404/409/500）。新接口必须沿用，不得改成靠 HTTP 状态码区分成功失败；否则前端 `request.js` 的拦截器与现有页面会分叉。

| 场景 | HTTP | 信封 `code` | 文案要求 |
|---|---|---|---|
| 非 ADMIN | 200 | `403`（`FORBIDDEN`） | “无权限访问”（沿用现有 `GlobalExceptionHandler` 文案，不要另造一套） |
| scope 非法 | 200 | `400`（`BAD_REQUEST`） | 配置作用域无效 |
| 修订冲突 | 200 | `409`（`CONFLICT`） | 配置已被其他管理员修改，请刷新。Service 抛 `BusinessException(409, 自定义文案)`，不能直接依赖 `ResultCode.CONFLICT` 的默认“数据冲突” |
| 主密钥缺失（保存/测试/解密路径） | 200 | `500`（`SERVER_ERROR`）或专用业务码 | 主密钥未配置，无法读取或保存密钥 |
| URL 非法/私网 | 200 | `400` | 模型地址不合法或不允许访问 |
| 改 URL 未换 Key | 200 | `400` | 地址已更换，请重新输入该地址的 API Key |
| 工具调用不支持 | 200 | `400` | 该模型不支持 Agent 所需的工具调用 |
| 上游超时 | 200 | `400` + 可判定类别 | 模型服务连接超时，请检查网关 |
| 无可用配置 | 200 | `400` | 未配置可用的 Agent 模型 |

未认证请求仍由 Spring Security 过滤器在进入 Controller 前处理，保持既有行为，不在本表范围内。

主密钥缺失时，`GET /admin/ai-agent-models` **仍返回 200**，但 `masterKeyConfigured=false`、`keyConfigured=false`，只返回非敏感字段（模型名、URL、来源、修订号）；只有保存、测试连接和任何需要解密 Key 的路径返回上表的错误。这样管理员至少能看到“哪里坏了”，而不是整页 500。

### 17. 安全设计

#### 17.1 加密

```text
key = Base64Decode(AI_AGENT_CONFIG_MASTER_KEY)  // 32 bytes
iv = SecureRandom(12)
aad = UTF8(scope + "|" + revision + "|" + keyVersion)
ciphertext = AES-256-GCM(key, iv, aad, plaintextKey)
```

- 任何解密失败都视为配置不可用，不尝试其他 AAD。
- `key_version` 预留给轮换；首版只写 1。
- 轮换 runbook 放运维文档，不在页面执行。
- 轮换期间必须保留旧 `key_version` 的主密钥，直到所有当前修订都用新密钥重加密完成；否则 `KEEP` 无法解密旧修订，只能强制管理员重录。
- 指纹是用主密钥做的 HMAC，轮换后指纹全变；`AgentModelClientCache` 必须按 `key_version` 整体失效，不能靠旧指纹继续命中客户端。
- 已固定快照的运行任务持有的是内存中的 Key，不受后续轮换影响；但若任务需要重新解密（不应发生），按配置不可用降级，不得改用新密钥猜测。

#### 17.2 日志脱敏

禁止出现在日志：

- `apiKey` 明文；
- `Authorization`；
- 密文 + nonce 的组合（也不应记录密文）；
- 上游完整请求/响应体；
- 连接测试的请求头。

允许记录：scope、revision、provider、normalized host（不含 query/userinfo）、错误类别、耗时。

#### 17.3 SSRF 防护

- 只允许 `http/https`，默认必须 HTTPS；
- 禁止 userinfo、fragment、异常端口；
- 解析 DNS 后拒绝 loopback/link-local/multicast/metadata；
- 生产建议配置 `AI_AGENT_MODEL_ALLOWED_HOSTS`；
- 不跟随重定向，或每次跳转重新校验；
- 连接测试使用独立短超时客户端，**不得注入** `AgentGraphHttpClientConfiguration` 提供的 `@Primary RestClient.Builder`：该构建器的连接/读/写超时均为 180 秒，且会被所有 `RestClient.Builder` 注入点取到，用它做连接测试会让“测试连接”挂到近 3 分钟。

### 18. 测试计划

测试装配需要一份 `src/test/resources/application-test.yml`，提供固定的**非生产测试主密钥**和测试供应商配置。注意：当前 `springboot/src/test/resources/` 下只有 `agent-graphs-test.yml`，**该文件尚不存在**，由 T1-2 新增；测试代码不得复用开发/生产密钥，也不得把测试密钥写入生产配置。

#### 18.1 后端测试

| 测试类 | 覆盖 |
|---|---|
| `AgentModelConfigCryptoTest` | 加解密、AAD 错误、篡改、Key 不出现在 toString |
| `AgentModelConfigValidatorTest` | URL/Origin/协议/Key 规则、私网拒绝 |
| `AgentModelConfigServiceTest` | 继承、回退、修订并发、KEEP/REPLACE/CLEAR |
| `AgentModelConfigControllerTest` | ADMIN 权限、响应无 Key、错误语义 |
| `AgentModelResolverTest` | 全局/角色/环境优先级、跨 Origin 拒绝 |
| `AgentChatModelFactoryTest` | 两种协议、工具参数保留、超时 |
| `AgentConnectionProbeTest` | 成功/鉴权失败/超时/工具不支持 |
| `AgentGraphExecutionServiceModelPinningTest` | 提交时快照、同 run 不混模型 |
| `AgentGraphAsyncExecutorModelPinningTest` | 排队中改配置不影响已提交任务 |
| `AgentRunHistoryModelFieldsTest` | 历史字段、普通用户不暴露 URL |
| `AgentModelAutoConfigurationGuardTest` | 引入核心库后上下文可启动；上下文中不存在自动配置出的 `OpenAiChatModel` Bean；`dashScopeChatModel` Bean 名不变 |

**T1-5 的第一个测试必须是启动期守卫**：在缺省配置、无 OpenAI Key 的条件下加载应用上下文并断言可启动。阶段 0 的测试基线没有覆盖运行期冒烟，现有上下文测试是否加载了完整自动配置尚未核实，所以这条不能用“已有测试是绿的”代替。

#### 18.2 前端测试

- 表单继承/覆盖显示正确；
- Key 输入只写不读；
- 改 URL 后 KEEP 被禁用并要求输入 Key；
- 409 冲突提示且不覆盖；
- ADMIN 页面路由权限；
- 保存后 Key 从组件状态清空；
- 测试连接区分聊天失败和工具不支持。

#### 18.3 集成/端到端

- 用 JDK 内置 HTTP server 模拟 OpenAI-Compatible：
  - 正常 chat；
  - 强制 tool call；
  - 401/429/超时；
  - 返回非 JSON。
- 真实 DashScope 在环境允许时跑一次；不允许时记录未执行。
- 四角色异步冒烟，确认使用指定模型。
- 普通聊天、RAG、Embedding 冒烟。

### 19. 发布与回滚

发布顺序（开关关闭时数据库配置不生效；管理页允许提前保存修订但不会生效，正式发布仍按“先开开关做零配置等价验证，再保存全局”的顺序）：

1. 迁移表/列；
2. 后端代码 + 管理页 + 菜单，总开关保持 `false`，此时四角色仍走环境回退；
3. 打开总开关但不保存任何数据库修订：预期行为与改造前一致，先验证“零配置等价”；
4. 管理员保存全局修订并测试连接，确认来源为 `GLOBAL`；
5. 单角色灰度：只给该角色保存覆盖修订，其余角色继续 `GLOBAL`；
6. 四角色全部验证后，观察一个发布周期；
7. 观察期结束再评估是否移除环境回退（本阶段不删）。

回滚：

| 场景 | 动作 |
|---|---|
| 配置错误 | 新增修订回滚到上一版本 |
| 供应商不可用 | 新增修订改回旧 URL/Key 或关闭角色覆盖 |
| 整体故障 | `AI_AGENT_MODEL_CONFIG_ENABLED=false`（按启动配置读取，需重启；未实现热刷新前不要承诺秒级生效） |
| 数据迁移异常 | 回滚脚本；仅限未产生依赖数据 |
| 主密钥问题 | 修复注入；不得临时改用空密钥 |

### 20. 验收标准

| AC | 标准 |
|---|---|
| AC-01-01 | 非 ADMIN 无法访问查看/保存/测试/历史接口 |
| AC-01-02 | 全局 + 四角色配置都能生效，字段级继承正确 |
| AC-01-03 | 角色改 URL 不重录 Key 被拒绝；全局换 URL 不会把旧 Key 发新地址 |
| AC-01-04 | Key 以密文存储；页面、日志、轨迹、错误响应均无明文 |
| AC-01-05 | 保存后新任务用新配置；排队/运行中任务保持旧修订 |
| AC-01-06 | 同一 run 的专家、作者、格式化、重试使用同一模型 |
| AC-01-07 | 两种协议至少各有一次真实/模拟工具调用成功证据 |
| AC-01-08 | 普通问答、RAG、Embedding 行为不变 |
| AC-01-09 | 修订冲突返回信封 code 409（HTTP 200），不覆盖他人修改 |
| AC-01-10 | 总开关关闭后四角色回退行为与改造前一致 |
| AC-01-11 | 迁移和回滚在 MySQL 8 成功；历史行可读 |
| AC-01-12 | 主密钥轮换 dry-run 成功 |

### 21. 开发任务顺序

| 任务 | 内容 | 前置 |
|---|---|---|
| T1-1 | 迁移、实体、Mapper、回滚脚本 | SPEC-00 |
| T1-2 | Crypto + Validator + 单元测试 | T1-1 |
| T1-3 | Repository + Resolver + 环境回退 | T1-2 |
| T1-4 | 运行固定字段 + `AiAgentRunService` 重载 | T1-1 |
| T1-5 | 模型工厂 POC（两种协议；首测为启动期守卫） | T1-2 |
| T1-6 | Registry/ExecutionService/Prepared 改造 | T1-3/T1-4/T1-5 |
| T1-7 | 管理 Service/Controller/ConnectionProbe | T1-3/T1-5 |
| T1-8 | 管理页面、API、菜单、前端测试 | T1-7 |
| T1-9 | 四角色/普通问答/RAG 回归 | T1-6/T1-8 |
| T1-10 | 文档、开关灰度、轮换演练 | T1-9 |

---

## 需求追踪矩阵

| 需求 | 详细设计 | 测试 | 验收 |
|---|---|---|---|
| FR-01-01 | §9/§10/§14.1/§15 | Service/Resolver/Controller | AC-01-02 |
| FR-01-02 | §10/§14.2/§15 | 继承/回退/并发 | AC-01-02 |
| FR-01-03 | §10.2/§14.2/§17.3 | 跨 Origin 拒绝、改 URL 重录 | AC-01-03 |
| FR-01-04 | §9/§14.2/§17 | 修订/乐观锁/回滚 | AC-01-09 |
| FR-01-05 | §13 | 同步/异步固定、同 run 不混模型 | AC-01-05/06 |
| FR-01-06 | §12/§14.3 | Mock 供应商、工具调用 | AC-01-07 |
| FR-01-07 | §15 | 前端表单/权限/空态 | AC-01-01/04 |
| FR-01-08 | §9.2/§14.4/§16 | 历史字段、普通用户不暴露 | AC-01-05/11 |
| FR-01-09 | §7/§10.3/§19 | 开关关闭回归 | AC-01-08/10 |
| FR-01-10 | §12 | 两协议 POC、依赖树 | AC-01-07 |

## 第三部分：风险与待确认

### 22. 风险

| 风险 | 应对 |
|---|---|
| 误引 `spring-ai-starter-model-openai` 导致启动失败 | 只引核心库；启动期守卫测试阻断；代码评审检查依赖坐标 |
| `spring-ai-openai` 与 Boot 3.2.5/Spring AI 1.1.0 不兼容 | 先 POC；不兼容则暂停发布，不带病上线 |
| 本地仓库无 `spring-ai-openai`，离线环境拉不到 | 开工前确认联网或预置构件；不通过手拷 jar 绕过依赖管理 |
| 连接测试复用 180 秒的 `@Primary RestClient.Builder` | 连接测试自建短超时客户端；超时测试断言短于 10 秒 |
| 动态模型被误做成单例 | 代码评审阻断；`Prepared` 显式持有快照 |
| Key 通过 record `toString` 泄露 | `ResolvedAgentModelConfig` 自定义 `toString`；日志测试 |
| 管理员把 Key 发到恶意 URL | Origin 绑定、私网拒绝、改 URL 必须重录 Key |
| 历史行新字段为空导致页面异常 | 全部可空；详情兼容缺少字段 |
| 连接测试偶发超时被当成配置永久失败 | 区分瞬时失败与配置错误；不自动改写已保存修订 |

### 23. 待确认

- 生产允许的模型网关域名白名单。
- 主密钥托管位置与轮换窗口。
- OpenAI-Compatible 供应商是否都支持强制工具调用；不支持者是否允许保存但禁用。
- 连接测试是否允许访问内网地址；若允许，白名单由谁维护。

未确认前按以下**保守默认**实现，并在管理页和文档中标注“默认值，待负责人确认”：

| 项 | 未确认时的默认 |
|---|---|
| 自定义域名白名单 | 为空，只允许环境回退；保存自定义 URL 时提示需要管理员配置白名单 |
| 内网/loopback/metadata 地址 | 一律拒绝；放行必须显式配置 `AI_AGENT_MODEL_ALLOWED_HOSTS` |
| 主密钥轮换窗口 | 不自动轮换；runbook 建议 90 天，执行前必须演练 |
| 不支持工具调用的供应商 | 保存被拒绝启用（`useConfig` 不得为 true），不用“先保存后降级”兜底 |

### 24. 阶段出口

- 表结构与代码合并；
- 开关默认关闭时全量回归通过；
- 至少一个真实供应商和四角色完整跑通；
- 管理员页面通过权限、安全、回滚验收；
- 生成运行证据、配置截图/接口记录和回滚演练记录。

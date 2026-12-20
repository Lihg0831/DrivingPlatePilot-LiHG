# Package 1: 首页对话智能体（`HOME_CHAT`）管理员独立模型配置 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在现有管理员模型配置中心（`/app/agent-model-settings` 与 `sys_agent_model_config`）中扩展独立的 `HOME_CHAT` 作用域，支持管理员对首页对话智能体独立配置协议、Base URL、模型名与 AES-256-GCM 加密 API Key，并支持连通性 + `ping_probe` 工具双预检与历史回滚，零 DDL 变更且零破坏工作台四角色 Agent 与 RAG/Embedding。

**Architecture:** 扩展 `AgentModelScope` 与 `AgentModelConfigSource` 新增 `HOME_CHAT`（沿用现有 `sys_agent_model_config.scope_code varchar(16)`）；新增 `HomeChatAgentProperties`（Java 安全默认 `agentEnabled=false`）与 `HomeChatModelResolver`（解析优先级 `HOME_CHAT > GLOBAL > dashscope.chat.*`，统一过 `AgentModelConfigValidator`）；`AgentModelOverviewResponse` 保留既有 4 角色 `roles` Map 不变，加性新增 `homeChat`、`homeChatEnvironmentFallback`、`homeChatAgentEnabled`；前端 `AgentModelSettings.vue` 复用 `<AgentModelScopeCard>` 展示独立的首页对话智能体配置卡片。

**Tech Stack:** Java 17, Spring Boot 3.5.16, Spring AI 1.1.2, Spring AI Alibaba 1.1.2.4-security-fix, MyBatis-Plus 3.5.6, JUnit 5 + Mockito + MockMvc, Vue 3.5, Element Plus 2.7, Vitest 2.1, Vite 5.4.

**Spec:** [2026-12-20-home-readonly-chat-agent-design.md](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/docs/superpowers/specs/2026-12-20-home-readonly-chat-agent-design.md) (§5.1, §6, FR-HC-01/02, AC-HC-01/02)

## Global Constraints
- 零数据库 DDL 变更（`sys_agent_model_config.scope_code` 已为 `varchar(16) ascii_bin`）。
- 四角色工作台作用域集合（`STUDENT`/`COACH`/`SCHOOL`/`ADMIN`）及既有 `AgentModelOverviewResponse.roles()` 4 键契约不可破坏。
- `HOME_CHAT` 与 `GLOBAL` / 四角色工作台 Agent 及 RAG/Embedding 严格隔离；API Key 永不回显，AES-256-GCM + AAD 绑定 `(scope, revision, keyVersion)`，URL 切换 Origin 必须重录 Key，统一走 `AgentModelConfigValidator` 防 SSRF。
- `HomeChatAgentProperties.agentEnabled` 的 Java POJO 默认值为 `false`（包 1 阶段 `application.yml` 也保持 `false` 直至包 2 开启），不改动 `OpenAiChatService.java`。
- 分支隔离：从最新 `main` 切出 `feat/home-chat-independent-model-config`，全量回归通过后 `--no-ff` 合并进 `main` 并推送 `origin`；中文提交信息。
- 本机 Maven 命令在 `springboot/` 下需附加 `-s ../.tools/maven-settings.xml`。

## Review Focus
1. **工作台角色解析器防误传 `HOME_CHAT`**：向 `DefaultAgentModelResolver.resolve("HOME_CHAT")` 或 `AgentModelScope.parseWorkspaceRoleStrict("HOME_CHAT")` 传入 `HOME_CHAT` 必须拒绝，防止首页作用域混入工作台报告图运行。
2. **跨源 Origin 绑定（`HOME_CHAT` 留空地址继承 `dashscope.chat.base-url` vs `GLOBAL`）**：当 `GLOBAL` 使用 `https://api.deepseek.com/v1` 而 `HOME_CHAT` 仅覆盖 `modelName`（未覆盖 `baseUrl`）时，API Key 必须继承 `GLOBAL` 密钥；当 `GLOBAL` 未启用且 `HOME_CHAT` 仅覆盖 `modelName` 时，必须继承 `dashscope.chat.api-key` 且校验其 Origin 与 `dashscope.chat.base-url` 一致；当 `HOME_CHAT` 填写自定义 `baseUrl`（不同 Origin）并尝试 `KEEP` 或 `CLEAR` 时必须返回 400。
3. **`AI_AGENT_MODEL_ALLOWED_HOSTS` 统一拦截**：即使 `AI_AGENT_MODEL_CONFIG_ENABLED=false` 或回退 `dashscope.chat.base-url`，若 `AI_AGENT_MODEL_ALLOWED_HOSTS` 未包含该主机名，`HomeChatModelResolver` 与 `testConnection("HOME_CHAT", ...)` 必须一致抛出 `400 模型地址不合法或不允许访问`。
4. **旧测试夹具兼容**：前端 `AgentModelSettings.spec.js` 中未提供 `homeChat`/`homeChatEnvironmentFallback`/`homeChatAgentEnabled` 字段的旧 `makeOverview()` 夹具必须仍能无报错渲染与通过测试。
5. **非管理员访问拦截**：`STUDENT`/`COACH`/`SCHOOL` 与匿名用户调用 `PUT/POST/GET /admin/ai-agent-models/HOME_CHAT*` 均被拦截（403/401）。

---

### Task 1: 作用域枚举、`HomeChatAgentProperties` 与 `HomeChatModelResolver`

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/modelconfig/AgentModelScope.java:1-35`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/modelconfig/AgentModelConfigSource.java:1-10`
- Create: `springboot/src/main/java/com/jiakao/ydt/ai/chatagent/HomeChatAgentProperties.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/ai/chatagent/HomeChatModelResolver.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/modelconfig/DefaultAgentModelResolver.java:220-235`
- Test: `springboot/src/test/java/com/jiakao/ydt/ai/chatagent/HomeChatModelResolverTest.java`

**Interfaces:**
- Consumes: `AgentModelConfigProperties`, `AgentModelConfigRepository`, `AgentModelConfigCrypto`, `AgentModelConfigValidator`, `AgentModelClientCache`, `OpenAiProperties`.
- Produces:
  - `AgentModelScope.HOME_CHAT`, `AgentModelScope.isWorkspaceRoleScope()`, `AgentModelScope.isOverrideScope()`, `AgentModelScope.parseWorkspaceRoleStrict(String)`
  - `AgentModelConfigSource.HOME_CHAT`
  - `HomeChatAgentProperties` (`@ConfigurationProperties(prefix = "ai.chat")`, fields: `agentEnabled=false`, `suggestionsEnabled=true`, `maxToolRounds=2`, `maxTotalToolCalls=4`, `toolConcurrency=2`, `toolTimeoutMillis=3000`, `maxTokens=1500`, `requestTimeoutSeconds=60`, `suggestionTimeoutMillis=3000`, `suggestionMaxTokens=180`, `temperature=0.4`)
  - `HomeChatModelResolver.resolve() -> ResolvedAgentModelConfig`
  - `HomeChatModelResolver.resolveChatModel(Duration timeout) -> ResolvedHomeChatClient(ResolvedAgentModelConfig config, ChatModel chatModel)`

- [ ] **Step 1: 编写失败单测 `HomeChatModelResolverTest.java`**
  覆盖：
  1. `HOME_CHAT` 启用独立配置（含自定义 `OPENAI_COMPATIBLE` 地址、模型、加密密钥）优先于 `GLOBAL` 与 `dashscope.chat.*`，返回 `source == AgentModelConfigSource.HOME_CHAT`。
  2. `HOME_CHAT` 仅覆盖 `modelName` 时字段级继承 `GLOBAL` 的 `provider`/`baseUrl`/解密密钥。
  3. `HOME_CHAT` 与 `GLOBAL` 均未启用，或 `AI_AGENT_MODEL_CONFIG_ENABLED=false` 时，回退 `OpenAiProperties`（`dashscope.chat.*`），协议固定为 `OPENAI_COMPATIBLE`，`source == AgentModelConfigSource.ENV`。
  4. `AI_AGENT_MODEL_ALLOWED_HOSTS` 不包含 `dashscope.chat.base-url` 域名时，ENV 回退也统一抛出 `400 模型地址不合法或不允许访问`（Review Focus #3）。
  5. `HOME_CHAT` 换了自定义地址 Origin 但尝试继承不同 Origin 的密钥时抛出 `400 地址已更换，请重新输入该地址的 API Key`（Review Focus #2）。
  6. `DefaultAgentModelResolver.resolve("HOME_CHAT")` 抛出 `BusinessException(400)`（Review Focus #1）。

- [ ] **Step 2: 运行测试确认 RED**
  Run: `mvn -s ../.tools/maven-settings.xml test -Dtest=HomeChatModelResolverTest`
  Expected: FAIL（`HOME_CHAT` 与 `HomeChatModelResolver` 尚未定义）

- [ ] **Step 3: 实现 `AgentModelScope`、`AgentModelConfigSource`、`DefaultAgentModelResolver` 守卫、`HomeChatAgentProperties` 与 `HomeChatModelResolver`**
  - 在 `AgentModelScope` 新增 `HOME_CHAT`；`isOverrideScope()` 返回 `this != GLOBAL`；`isWorkspaceRoleScope()` 返回 `this != GLOBAL && this != HOME_CHAT`；保留 `isRoleScope()` 供内部兼容或让 `DefaultAgentModelResolver` 调用 `parseWorkspaceRoleStrict(...)` 严格拒收 `HOME_CHAT`。
  - 在 `HomeChatModelResolver` 中实现 `HOME_CHAT > activeGlobal > OpenAiProperties` 字段级合并与严格 Origin 绑定解密，统一调用 `validator.validateAndNormalizeBaseUrl(...)` 与 `validator.validateProviderAndUrlConsistency(...)`。

- [ ] **Step 4: 运行测试确认 GREEN**
  Run: `mvn -s ../.tools/maven-settings.xml test -Dtest=HomeChatModelResolverTest,AgentModelResolverTest`
  Expected: PASS（全部通过）

- [ ] **Step 5: 提交**
  `git commit -m "feat(首页AI配置): 新增HOME_CHAT模型作用域、属性定义与生效解析器"`

---

### Task 2: 扩展 `AgentModelConfigService`、`AgentModelOverviewResponse` 与管理端 API

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/modelconfig/dto/AgentModelOverviewResponse.java:1-17`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/modelconfig/AgentModelConfigService.java:40-490`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/modelconfig/AgentModelConfigServiceTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/controller/AgentModelConfigControllerTest.java`

**Interfaces:**
- Consumes: `AgentModelScope.HOME_CHAT`, `AgentModelConfigSource.HOME_CHAT`, `OpenAiProperties`, `HomeChatAgentProperties`.
- Produces:
  - `AgentModelOverviewResponse(boolean enabled, boolean masterKeyConfigured, boolean allowedHostsConfigured, List<String> allowedHosts, EnvironmentFallbackView environmentFallback, ScopeConfigView global, Map<String, RoleConfigView> roles, RoleConfigView homeChat, EnvironmentFallbackView homeChatEnvironmentFallback, boolean homeChatAgentEnabled)` + 7 参兼容构造器
  - `PUT /admin/ai-agent-models/HOME_CHAT`, `POST /admin/ai-agent-models/HOME_CHAT/test`, `GET /admin/ai-agent-models/HOME_CHAT/revisions`

- [ ] **Step 1: 在 `AgentModelConfigServiceTest` 与 `AgentModelConfigControllerTest` 追加失败测试**
  覆盖：
  1. `overview()` 仍保持 `roles` 仅包含 `STUDENT`/`COACH`/`SCHOOL`/`ADMIN` 4 键，同时返回 `homeChat`、`homeChatEnvironmentFallback`（来自 `OpenAiProperties`，协议 `OPENAI_COMPATIBLE`）与 `homeChatAgentEnabled`。
  2. `saveRevision("HOME_CHAT", ...)` 支持独立保存、字段级继承 `GLOBAL` / `dashscope.chat.*`、乐观锁冲突 409、换 Origin 禁止 `KEEP`/`CLEAR`（Review Focus #2）及保存后缓存失效策略。
  3. `testConnection("HOME_CHAT", ...)` 复用 `AgentConnectionProbe`（对话 + `ping_probe` 工具双预检）并在回退 `dashscope.chat.*` 时使用 `OpenAiProperties` 的 URL/Model/Key 且统一过 `AgentModelConfigValidator`（Review Focus #3）。
  4. `revisions("HOME_CHAT", 1, 20)` 返回分页历史；非 `ADMIN` 角色调用 `/admin/ai-agent-models/HOME_CHAT*` 返回 `403`（Review Focus #5）。

- [ ] **Step 2: 运行测试确认 RED**
  Run: `mvn -s ../.tools/maven-settings.xml test -Dtest=AgentModelConfigServiceTest,AgentModelConfigControllerTest`
  Expected: FAIL

- [ ] **Step 3: 实现 `AgentModelOverviewResponse` 与 `AgentModelConfigService`**
  - 构造器通过 `ObjectProvider<OpenAiProperties>` 与 `ObjectProvider<HomeChatAgentProperties>` 注入，保留既有 8 参构造器给旧单测无损兼容；
  - `saveRevision`、`testConnection`、`overview` 中凡涉及 `scope == AgentModelScope.HOME_CHAT` 时，环境回退源取 `OpenAiProperties`（协议固定 `OPENAI_COMPATIBLE`），而四角色继续取 `AgentModelConfigProperties`；
  - `HOME_CHAT` 启用并生效时 `RoleConfigView.source` 为 `HOME_CHAT`；继承全局时为 `GLOBAL`；回退首页环境变量时为 `ENV`；
  - 保存任何修订时对 `clientCache` 调用 `evictAll()`（或保持原有密钥轮换清理并补充地址/模型更新刷新）以确保新对话立即感知配置变更。

- [ ] **Step 4: 运行测试确认 GREEN**
  Run: `mvn -s ../.tools/maven-settings.xml test -Dtest=AgentModelConfigServiceTest,AgentModelConfigControllerTest,AgentModelShowcaseIntegrationTest`
  Expected: PASS

- [ ] **Step 5: 提交**
  `git commit -m "feat(首页AI配置): 扩展模型总览、HOME_CHAT保存修订与双步连通性预检接口"`

---

### Task 3: 管理端前端 `/app/agent-model-settings` 接入「首页对话智能体（`HOME_CHAT`）」独立配置区

**Files:**
- Modify: `vue/src/features/agent-model/agentModelForm.js:1-160`
- Modify: `vue/src/components/admin/AgentModelScopeCard.vue:215-260`
- Modify: `vue/src/views/admin/AgentModelSettings.vue:1-560`
- Test: `vue/src/features/agent-model/agentModelForm.spec.js`
- Test: `vue/src/views/admin/AgentModelSettings.spec.js`

**Interfaces:**
- Consumes: `GET /admin/ai-agent-models` (`homeChat`, `homeChatEnvironmentFallback`, `homeChatAgentEnabled`), `PUT /admin/ai-agent-models/HOME_CHAT`, `POST /admin/ai-agent-models/HOME_CHAT/test`, `GET /admin/ai-agent-models/HOME_CHAT/revisions`.
- Produces: `HOME_CHAT_SCOPE = 'HOME_CHAT'` 与 `SCOPE_META.HOME_CHAT` in `agentModelForm.js`; `[data-testid="scope-card-HOME_CHAT"]` 与 `[data-testid="home-chat-switch-disabled-banner"]` in `AgentModelSettings.vue`.

- [ ] **Step 1: 在 `agentModelForm.spec.js` 与 `AgentModelSettings.spec.js` 追加失败测试**
  覆盖：
  1. `createScopeFormState('HOME_CHAT', overview)` 读取 `overview.homeChat`（缺省时不报错，Review Focus #4）。
  2. `AgentModelSettings.vue` 渲染独立的 `[data-testid="scope-card-HOME_CHAT"]` 卡片；当 `homeChatAgentEnabled=false` 时显示提示横幅 `[data-testid="home-chat-switch-disabled-banner"]`，但仍允许保存、测试连接与查看修订历史。
  3. 点击 `HOME_CHAT` 的「保存」「测试连接」「变更历史」分别以 `'HOME_CHAT'` 调用对应 API。
  4. 既有 4 角色卡片及全部已有 13 个用例保持通过（Review Focus #4）。

- [ ] **Step 2: 运行前端单测确认 RED**
  Run: `npx.cmd vitest run src/features/agent-model/agentModelForm.spec.js src/views/admin/AgentModelSettings.spec.js`
  Expected: FAIL

- [ ] **Step 3: 实现 `agentModelForm.js`、`AgentModelScopeCard.vue` 与 `AgentModelSettings.vue`**
  - `agentModelForm.js`：导出 `HOME_CHAT_SCOPE = 'HOME_CHAT'`，在 `SCOPE_META` 增加 `HOME_CHAT`，`createScopeFormState` 支持从 `overview?.homeChat` 初始化。
  - `AgentModelScopeCard.vue`：`sourceTagType` 对 `HOME_CHAT` 返回 `'primary'`；`HOME_CHAT` 的 `useConfig` 提示文案显示「关闭后回退全局或首页环境变量」。
  - `AgentModelSettings.vue`：更新页面标题与说明文案；新增 `homeChatInheritedView`（`GLOBAL` 优先，其次 `overview.homeChatEnvironmentFallback || overview.environmentFallback`）；在 `GLOBAL` 与 4 角色网格之间渲染独立「首页对话智能体」区块与 `homeChatAgentEnabled` 状态提示；`forms`/`scopeErrors`/`ALL_SCOPES`/`getBaselineContext`/`handleSave`/`handleTest` 全部纳入 `HOME_CHAT`。

- [ ] **Step 4: 运行前端单测确认 GREEN**
  Run: `npx.cmd vitest run src/features/agent-model/agentModelForm.spec.js src/views/admin/AgentModelSettings.spec.js`
  Expected: PASS

- [ ] **Step 5: 提交**
  `git commit -m "feat(首页AI配置): 管理端模型设置页新增首页对话智能体独立配置卡片"`

---

### Task 4: 包 1 全量回归验证与 `--no-ff` 合并交付

- [ ] **Step 1: 跑全量后端单测与打包**
  Run: `mvn -s ../.tools/maven-settings.xml test` 及 `mvn -s ../.tools/maven-settings.xml package -DskipTests`
  Expected: 全部绿灯，退出码 `0`
- [ ] **Step 2: 跑全量前端单测与生产构建**
  Run: `npx.cmd vitest run` 及 `npx.cmd vite build`
  Expected: 全部绿灯，退出码 `0`
- [ ] **Step 3: 合并 `feat/home-chat-independent-model-config` 至 `main`（`--no-ff`）并推送 `origin`**
  Expected: `main` 更新并推送成功，为包 2 提供干净基线。

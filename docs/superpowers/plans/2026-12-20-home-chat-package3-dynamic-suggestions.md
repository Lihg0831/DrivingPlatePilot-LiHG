# Package 3: 冷启动画像推荐、对话动态推荐提示词与元数据持久化 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 完成首页 AI 对话的「冷启动画像推荐（0 LLM）+ 对话中异步动态推荐提示词（SSE `suggestions` + 规则兜底）+ `biz_ai_message` 加性元数据落库（`V20261221` / `R20261221`）+ 前端实时查库状态、中文数据依据徽章与动态追问芯片直发」完整闭环。

**Architecture:** 数据库通过 additive-only 迁移 `V20261221`（配对回滚 `R20261221`）在 `biz_ai_message` 新增 `data_sources_json` 与 `suggestions_json` 可空列；后端新增 `HomeChatSuggestionService`（提供 0-LLM 画像冷启动 `initialSuggestions(SecurityUser)` 与主答后 3s 超时轻量动态追问 `generateFollowUps(...)` + 角色安全清洗 + 规则兜底），在 `AiChatController` 暴露 `GET /ai/chat/suggestions/initial`（`SecurityConfig` 放行并受 `AiRequestGuard` 限流），并在 `agent-enabled=true` 的 SSE 流 `complete`/`persisted` 后追加 `event: suggestions` 且 best-effort 回写 `suggestions_json`；前端升级 `useAiChatSession.js`、`AiChatPanel.vue` 与 `HomePage.vue` 消费 `status`、`dataSources` 与 `suggestions`。

**Tech Stack:** Java 17, Spring Boot 3.5.16, Flyway 11.7.2, MySQL 8, MyBatis-Plus 3.5.6, JUnit 5 + MockMvc, Vue 3.5, Element Plus 2.7, Vitest 2.1, Vite 5.4.

**Spec:** [2026-12-20-home-readonly-chat-agent-design.md](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/docs/superpowers/specs/2026-12-20-home-readonly-chat-agent-design.md) (§5.3, §6, FR-HC-06/07, AC-HC-06/07)

## Global Constraints
- 数据库迁移严格 additive-only，必须同时提供 `database/migrations/V20261221__home_chat_agent_metadata.sql` 与 `R20261221__home_chat_agent_metadata.sql`，并在真实 MySQL 8 隔离临时库演练正反向零漂移；历史 `NULL` 行保持 100% 可读。
- `ai.chat.agent-enabled=false` 时 `/api/ai/chat/stream` 不发送后置 `event: suggestions`、不回写 `suggestions_json`（保持一键纯净回退与既有 `AiChatControllerStreamingTest` 全绿）；`GET /api/ai/chat/suggestions/initial` 为 0-LLM 规则接口不受开关影响。
- 动态追问异步调用硬超时 `3000ms`、`max_tokens <= 180`、`0` 重试，绝不阻塞主回答吐字、消息落库或前端输入解锁；超时/异常/格式非法/含越权词时在 1ms 内降级确定性规则追问，稳定输出 3–4 条权限内短追问。
- 前端零新增第三方依赖（`vue/package.json` 不变）；点击动态推荐提示词直接发送并立即清空输入框。
- 分支隔离：从合并完包 2 的最新 `main` 切出 `feat/home-chat-dynamic-suggestions`；全量验收完成后落盘验收证据文档并刷新 `AGENTS.md` 与 `CODEBUDDY.md`。

## Review Focus
1. **旧历史行空值兼容**：`biz_ai_message` 中 `data_sources_json IS NULL`、`suggestions_json IS NULL` 的既有历史消息，经 `AiConversationService.messages(...)` 读取必须返回空列表 `[]` 而非抛 NPE 或 JSON 解析异常。
2. **越权与敏感追问过滤**：当模型在 `suggestions` 中混入「查看其他学员成绩」（对 `STUDENT`）、「查看我的错题」（对 `GUEST`）或包含 `SQL`/`API Key`/`密码`/`Token` 时，`HomeChatSuggestionService` 清洗器必须剔除并用规则追问补足至 3 条。
3. **跨会话竞态隔离（前端）**：用户在主回答 `complete` 后立刻切换至另一会话或点击「新建对话」，旧会话延迟到达的 `event: suggestions` 必须按 `turnId` + `activeConversationId` 校验丢弃，绝不污染新会话的推荐提示词。
4. **游客刷新持久化**：游客在多轮对话收到动态 `suggestions` 后刷新首页，`guestChatStorage` 恢复最后一条助手消息及其 `dataSources` 与 `suggestions`，推荐区立即展示最新追问。
5. **Flyway 迁移同步与测试覆盖**：`RoleAgentMigrationContractTest` / `MySqlFlywayMigrationIT` 全链包含第 15 个版本 `V20261221` 并通过正反向实库验证。

---

### Task 1: 加性迁移 `V20261221` / `R20261221` 与 `biz_ai_message` 元数据持久化

**Files:**
- Create: `database/migrations/V20261221__home_chat_agent_metadata.sql`
- Create: `database/migrations/R20261221__home_chat_agent_metadata.sql`
- Modify: `springboot/src/main/java/com/jiakao/ydt/entity/BizAiMessage.java:1-26`
- Modify: `springboot/src/main/java/com/jiakao/ydt/dto/aihistory/AiMessageView.java:1-14`
- Modify: `springboot/src/main/java/com/jiakao/ydt/ai/history/AiHistoryJsonCodec.java:1-137`
- Modify: `springboot/src/main/java/com/jiakao/ydt/ai/history/AiConversationStore.java:60-140`
- Modify: `springboot/src/main/java/com/jiakao/ydt/ai/history/AiConversationService.java:120-194`
- Test: `springboot/src/test/java/com/jiakao/ydt/ai/history/AiConversationStoreTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/ai/history/AiConversationServiceTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/ai/chatagent/HomeChatMetadataMigrationContractTest.java`

**Interfaces:**
- Consumes: `BizAiMessageMapper`, `AiHistoryJsonCodec`, `AiChatResponse.dataSources`, `AiChatResponse.suggestions`.
- Produces:
  - `V20261221` / `R20261221` SQL 迁移脚本
  - `AiMessageView(Long id, String role, String content, String model, JsonNode sources, LocalDateTime createTime, List<String> dataSources, List<String> suggestions)` + 6 参兼容构造器
  - `AiConversationStore.updateAssistantSuggestions(SecurityUser user, Long conversationId, Long assistantMessageId, List<String> suggestions)`（所有权校验 + best-effort 更新）

- [ ] **Step 1: 编写失败测试 `HomeChatMetadataMigrationContractTest` 并补充 `AiConversationStoreTest` / `AiConversationServiceTest`**
  覆盖：
  1. 正向脚本仅含 `ALTER TABLE biz_ai_message ADD COLUMN data_sources_json / suggestions_json`（无 `DROP`），回滚脚本仅删除这两列。
  2. `appendExchange` 持久化 `dataSourcesJson`（和可选 `suggestionsJson`）；`updateAssistantSuggestions` 严格按 `(id, conversation_id, user_id, role_code, message_role='ASSISTANT')` 更新。
  3. 历史 `NULL` 行经 `AiConversationService.messages(...)` 映射为 `dataSources=[]`、`suggestions=[]`（Review Focus #1）。

- [ ] **Step 2: 运行测试确认 RED**
  Run: `mvn -s ../.tools/maven-settings.xml test -Dtest=HomeChatMetadataMigrationContractTest,AiConversationStoreTest,AiConversationServiceTest`
  Expected: FAIL

- [ ] **Step 3: 编写迁移脚本与实体/Store/Service 持久化逻辑**
  - 在 `AiHistoryJsonCodec` 新增 `writeStringList(List<String>, int maxChars, String label)` 与 `readStringList(String json)`（损坏或空值安全返回 `List.of()`）。

- [ ] **Step 4: 运行测试确认 GREEN**
  Run: `mvn -s ../.tools/maven-settings.xml test -Dtest=HomeChatMetadataMigrationContractTest,AiConversationStoreTest,AiConversationServiceTest`
  Expected: PASS

- [ ] **Step 5: 提交**
  `git commit -m "feat(首页智能体): 新增biz_ai_message数据依据与推荐追问加性迁移及持久化"`

---

### Task 2: `HomeChatSuggestionService`（冷启动 + 异步动态追问）与 Controller/Security 集成

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/dto/AiSuggestionsResponse.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/ai/chatagent/HomeChatSuggestionService.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/ai/AiRequestGuard.java:45-180`
- Modify: `springboot/src/main/java/com/jiakao/ydt/config/SecurityConfig.java:69-81`
- Modify: `springboot/src/main/java/com/jiakao/ydt/controller/AiChatController.java:165-320`
- Test: `springboot/src/test/java/com/jiakao/ydt/ai/chatagent/HomeChatSuggestionServiceTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/controller/AiChatControllerStreamingTest.java`

**Interfaces:**
- Consumes: `HomeChatModelResolver`, `HomeChatAgentProperties`, `AiConversationStore`, `SysStudentMapper`, `BizWrongBookMapper`, `BizMockExamMapper`, `BizExamRegistrationMapper`, `BizAppointmentMapper`, `SchoolQueryService`, `AiRequestGuard`.
- Produces:
  - `GET /api/ai/chat/suggestions/initial` (`permitAll`, returns `R<AiSuggestionsResponse(String roleCode, List<String> suggestions)>`)
  - `HomeChatSuggestionService.initialSuggestions(SecurityUser user) -> AiSuggestionsResponse`
  - `HomeChatSuggestionService.generateFollowUps(SecurityUser user, String userQuestion, String assistantReply, List<String> dataSources) -> List<String>`
  - SSE `event: suggestions` (`{"turnId":..., "conversationId":..., "assistantMessageId":..., "suggestions":[...]}`) 仅在 `agent-enabled=true` 且主答 `complete`（及登录态 `persisted`）后发送。

- [ ] **Step 1: 编写失败测试 `HomeChatSuggestionServiceTest` 并扩展 `AiChatControllerStreamingTest`**
  覆盖：
  1. 冷启动画像推荐：`GUEST` 动态结合公开城市；`STUDENT` 未报名推荐对比驾校、有错题推荐分析高频错题、有模考/预约推荐针对性问题；`COACH`/`SCHOOL`/`ADMIN` 返回各自权限内 3–4 条短问；数据库异常时仍安全降级返回静态兜底 3–4 条。
  2. 对话中动态追问：平衡括号提取 JSON 数组；长度 `4..28` 裁剪；越权/敏感词（`SQL`、`API Key`、学员出现「其他学员」、游客出现「我的错题」）被剔除并补齐（Review Focus #2）；LLM 超时（>3s）或异常或 `suggestions-enabled=false` 时 1ms 内降级规则追问。
  3. SSE 顺序验证：`agent-enabled=true` 时推送 `[start -> status? -> delta* -> complete -> persisted -> suggestions]`，并触发 `updateAssistantSuggestions`（回写失败不破坏本轮）；`agent-enabled=false` 时严格保持旧 `[complete]` / `[complete, persisted]` 序列。
  4. `GET /api/ai/chat/suggestions/initial` 匿名与登录均可访问且受 `AiRequestGuard.checkSuggestions(...)` 限流。

- [ ] **Step 2: 运行测试确认 RED**
  Run: `mvn -s ../.tools/maven-settings.xml test -Dtest=HomeChatSuggestionServiceTest,AiChatControllerStreamingTest`
  Expected: FAIL

- [ ] **Step 3: 实现 `HomeChatSuggestionService`、`AiRequestGuard.checkSuggestions`、`SecurityConfig` 放行与 `AiChatController` 接入**
  - 动态追问使用独立的 3s 超时 `ChatModel` 调用（通过 `HomeChatModelResolver.resolveChatModel(Duration.ofMillis(properties.getSuggestionTimeoutMillis()))`），单次无重试、`maxTokens = properties.getSuggestionMaxTokens()`（180），在独立 `CompletableFuture.orTimeout(...)` 内防止上游慢响应卡住 SSE 释放。

- [ ] **Step 4: 运行测试确认 GREEN**
  Run: `mvn -s ../.tools/maven-settings.xml test -Dtest=HomeChatSuggestionServiceTest,AiChatControllerStreamingTest,SecurityConfigTest`
  Expected: PASS

- [ ] **Step 5: 提交**
  `git commit -m "feat(首页智能体): 实现冷启动画像推荐与SSE后置动态推荐提示词闭环"`

---

### Task 3: 前端消费实时 `status`、中文 `dataSources` 与动态推荐提示词

**Files:**
- Modify: `vue/src/api/ai.js:1-60`
- Modify: `vue/src/features/ai/guestChatStorage.js`
- Modify: `vue/src/features/ai/useAiChatSession.js:1-594`
- Modify: `vue/src/components/ai/AiChatPanel.vue:1-500`
- Test: `vue/src/features/ai/useAiChatSession.test.js`
- Test: `vue/src/components/ai/AiChatPanel.test.js`

**Interfaces:**
- Consumes: `GET /api/ai/chat/suggestions/initial`, SSE events `status`, `delta`, `complete` (`dataSources`), `persisted`, `suggestions` (`suggestions`), `GET /api/ai/conversations/{id}/messages` (`dataSources`, `suggestions`).
- Produces:
  - `aiInitialSuggestions()` in `vue/src/api/ai.js`
  - `activeSuggestions`, `suggestionsLoading` exported from `useAiChatSession`
  - `AiChatPanel.vue` 展示实时查库状态（`data-testid="ai-stream-status"`）、中文数据依据标签（`data-testid="ai-data-sources"`）与动态刷新推荐芯片（`displayPrompts`，点击直发）。

- [ ] **Step 1: 在 `useAiChatSession.test.js` 与 `AiChatPanel.test.js` 编写失败单测**
  覆盖：
  1. 身份初始化与新建对话调用 `aiInitialSuggestions()` 更新 `activeSuggestions`；接口失败时静默回退 `props.prompts`。
  2. SSE `status` 更新当前流式气泡 `statusText`，首个 `delta` 到来后渲染正文；`complete` 写入 `dataSources` 并在 `AiChatPanel` 展示「数据依据：个人错题本 · 模拟考试记录」。
  3. SSE `suggestions` 在 `complete` 后到达（此时 `sending` 已为 `false`）并实时更新 `activeSuggestions` 与推荐芯片；若用户已切换会话或新建对话，延迟到达的旧 `turnId` `suggestions` 被丢弃（Review Focus #3）。
  4. 切换历史会话时恢复最后一条助手消息的 `suggestions`（旧历史无 `suggestions` 时回退冷启动推荐）；游客模式经 `guestChatStorage` 保留并恢复 `dataSources` 与 `suggestions`（Review Focus #4）。

- [ ] **Step 2: 运行前端单测确认 RED**
  Run: `npx.cmd vitest run src/features/ai/useAiChatSession.test.js src/components/ai/AiChatPanel.test.js`
  Expected: FAIL

- [ ] **Step 3: 实现 `ai.js`、`guestChatStorage.js`、`useAiChatSession.js` 与 `AiChatPanel.vue`**
  - `AiChatPanel.vue` 保持原有首页深绿/暖米视觉协调；流式占位状态脉冲动画遵守 `@media (prefers-reduced-motion: reduce)`；推荐区在多轮对话后自动切换标题为「推荐追问」。

- [ ] **Step 4: 运行前端单测确认 GREEN**
  Run: `npx.cmd vitest run src/features/ai/useAiChatSession.test.js src/components/ai/AiChatPanel.test.js src/views/HomePage.test.js`
  Expected: PASS

- [ ] **Step 5: 提交**
  `git commit -m "feat(首页AI前端): 展示查库实时进度、中文数据依据并接入动态推荐提示词"`

---

### Task 4: 全量门禁验收、MySQL 8 Flyway 正反向实库演练、合并与交接文档收官

- [ ] **Step 1: 真实 MySQL 8 Flyway 15 版本全链与 `V20261221` / `R20261221` 隔离临时库正反向演练**
  Run: 隔离临时库正反向 `MySqlFlywayMigrationIT`（或实库演练）+ 本地开发库同步 `V20261221`
  Expected: 零模式漂移，历史行可读
- [ ] **Step 2: 跑全量后端单测、`mvn package` 与 `-Xmx448m` 冻结黄金集 `v1` 回归确认**
  Run: `mvn -s ../.tools/maven-settings.xml test` + `mvn -s ../.tools/maven-settings.xml package -DskipTests`
  Expected: 全绿，退出码 `0`
- [ ] **Step 3: 跑全量前端单测与生产构建**
  Run: `npx.cmd vitest run` + `npx.cmd vite build`
  Expected: 全绿，`vue/package.json` 零新增依赖
- [ ] **Step 4: 合并 `feat/home-chat-dynamic-suggestions` 至 `main`（`--no-ff`），落盘验收证据文档 `docs/superpowers/evidence/2026-12-20-home-readonly-chat-agent-verification.md` 并刷新 `AGENTS.md` / `CODEBUDDY.md`，打锚点标签 `post-home-chat-agent-v1` 并推送 `origin`**

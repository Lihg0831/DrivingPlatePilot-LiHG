# Package 2: 首页 Streaming-First 受控只读数据库智能体 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 将首页 AI 对话（`/api/ai/chat` 与 `/api/ai/chat/stream`）升级为 Streaming-First 受控只读数据库智能体：为游客与四类登录角色提供 13 个服务端强身份隔离的只读领域工具，纯常识首轮直接流式输出，查库时推送中文大白话进度并回传中文数据来源标签，且 `AI_CHAT_AGENT_ENABLED=false` 时可一键纯净回退旧 `OpenAiChatService`。

**Architecture:** 在 `com.jiakao.ydt.ai.chatagent` 包内构建 `HomeChatToolCatalog`（13 个零身份入参只读工具）、`HomeChatReadRepository`（轻量化补充只读查询）、`HomeChatToolExecutor`（角色白名单强校验 + 独立有界池 `home-chat-tools-*` + `Semaphore(2)` + 3s 单工具超时 + 字符裁剪与脱敏）、`StreamToolCallAccumulator`（兼容 `DASHSCOPE_NATIVE` 与 `OPENAI_COMPATIBLE` 流式 `tool_calls` 分片聚合）与 `HomeChatAgentService`（最多 2 轮工具 / 4 次调用，终轮强制流式作答）。`AiChatController` 与 `AiConversationChatService` 按 `HomeChatAgentProperties.isAgentEnabled()` 路由，同时保持 `OpenAiChatService` 完整不动。

**Tech Stack:** Java 17, Spring Boot 3.5.16, Spring AI 1.1.2, Spring AI Alibaba 1.1.2.4-security-fix, MyBatis-Plus 3.5.6, Reactor `Flux`, JUnit 5 + Mockito + MockMvc.

**Spec:** [2026-12-20-home-readonly-chat-agent-design.md](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/docs/superpowers/specs/2026-12-20-home-readonly-chat-agent-design.md) (§5.2, §6, FR-HC-03..05, AC-HC-03..05)

## Global Constraints
- 绝不允许 Text-to-SQL，绝不提供任何写库工具；全部 13 个工具 JSON Schema 设 `additionalProperties: false` 且严禁声明 `userId`/`studentId`/`coachId`/`schoolId`/`roleCode`。
- 工具并发执行必须使用独立有界守护线程池（核心 2 / 最大 6 / 队列 32 / `AbortPolicy`，绝不使用 `ForkJoinPool.commonPool()`），单轮并发 `Semaphore(2)`，单工具超时 `3000ms`，单工具输出裁剪 `<= 1500` 字、总事实裁剪 `<= 6000` 字。
- 所有工具返回文本经 `RoleAgentSensitiveDataPolicy.redactModelText` 脱敏，绝不泄露手机号、身份证号、密码、Token、API Key、SQL 或表名；向前端推送的 `status` 与 `dataSources` 严禁含英文内部工具名。
- 保持 `OpenAiChatService.java` 原样不动；当 `ai.chat.agent-enabled=false` 时完整回退 `OpenAiChatService`，既有 `AiChatControllerStreamingTest` 与 `OpenAiChatService*Test` 零回归。
- 仅在调用了 `search_driving_knowledge` 且 RAG 离线时才附带 `CAPABILITY_RAG_UNAVAILABLE`；纯常识/纯业务问题不盲查 Milvus、不误标 `RAG_UNAVAILABLE`。
- 分支隔离：从合并完包 1 的最新 `main` 切出 `feat/home-readonly-chat-agent`。

## Review Focus
1. **Prompt Injection 越权工具调用**：游客请求中模型尝试调用 `get_my_wrong_book`，或 `STUDENT` 尝试调用 `get_coach_teaching_overview` / `get_admin_platform_metrics`，`HomeChatToolExecutor` 必须硬拒绝（不查库、不抛 500，返回受控拒绝结果给模型并记录告警）。
2. **多轮流式 `tool_calls` 分片与重复调用去重**：OpenAI 兼容接口流式分片推送 `tool_calls`（首片含 `id/name`，后续片仅含 `arguments` 片段），`StreamToolCallAccumulator` 必须准确拼出完整 JSON；同一轮内模型重复发起完全相同的 `(toolName, arguments)` 调用时去重，避免浪费 4 次总调用配额。
3. **单工具超时/异常隔离**：某一只读工具抛出异常或超过 `3000ms` 超时时，同轮其他并行工具的成功结果必须保留并交由模型作答，失败工具返回结构化「暂不可查」说明，不触发 500。
4. **客户端中途断连取消**：用户在工具查询或流式输出中途断开 SSE，沿用 `AiChatController.StreamLifecycle` 立即中断执行线程并释放 `Semaphore(16)`，无线程泄漏。
5. **非管理员响应严禁暴露技术名与敏感信息**：`status` 文案、`dataSources` 与最终 `reply` 中不出现 `get_my_wrong_book`/`biz_wrong_book`/手机号/身份证号。

---

### Task 1: 只读工具目录（`HomeChatToolCatalog`）与补充只读查询仓储（`HomeChatReadRepository`）

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/ai/chatagent/HomeChatToolDefinition.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/ai/chatagent/HomeChatToolCatalog.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/ai/chatagent/HomeChatReadRepository.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/ai/chatagent/HomeChatToolCatalogAndRepoTest.java`

**Interfaces:**
- Consumes: `SchoolQueryService`, `SysCoachMapper`, `ReviewQueryService`, `AiRoleContextService`, `WrongBookTool`, `MockExamStatsTool`, `StudentProgressContextTool`, `StudentQuestionActionTool`, `QuestionQueryService`, `BizAppointmentMapper`, `BizTrainingMapper`, `BizExamRegistrationMapper`, `BizExamVenueMapper`, `SysStudentMapper`, `CoachStudentDetailCollector`, `CoachStudentMonitorEngine`, `SchoolCoachQualityCollector`, `SchoolCoachMonitorEngine`, `AgentScopeResolver`, `RoleAgentToolRegistry`, `RagContextAssembler`, `RoleAgentSensitiveDataPolicy`.
- Produces:
  - `HomeChatToolDefinition(String name, Set<String> allowedRoles, String dataSourceLabel, String statusLabel, String description, String inputSchema)`
  - `HomeChatToolCatalog.allowedFor(SecurityUser user) -> List<HomeChatToolDefinition>`
  - `HomeChatToolCatalog.find(String name) -> Optional<HomeChatToolDefinition>`
  - `HomeChatReadRepository` 各领域只读查询方法（均接受服务端 `SecurityUser` + 已校验参数 `JsonNode`，返回结构化脱敏 JSON 字符串与可选 `List<AiSource>`）

- [ ] **Step 1: 编写失败单测 `HomeChatToolCatalogAndRepoTest.java`**
  覆盖：
  1. 目录精确声明全部 13 个只读工具，每个工具 `inputSchema` 均含 `"additionalProperties":false` 且不含 `userId`/`studentId`/`coachId`/`schoolId`/`roleCode`。
  2. `allowedFor(null)`（游客）精确返回 3 个公开工具（`search_driving_knowledge`、`query_public_schools`、`query_public_coaches_and_reviews`）；`STUDENT` 返回 3+5=8 个；`COACH` 返回 3+2=5 个；`SCHOOL` 返回 3+2=5 个；`ADMIN` 返回 3+1=4 个；`UNKNOWN` 返回空列表。
  3. `HomeChatReadRepository` 单元测试：验证公开驾校按城市/价格筛选仅返回 `status=1`；学员错题查询强绑定 `user.getId()` 并返回脱敏题干与解析；教练预约/学员查询强绑定 `coachId & schoolId` 且脱敏手机号/身份证；管理员指标不含 PII。

- [ ] **Step 2: 运行测试确认 RED**
  Run: `mvn -s ../.tools/maven-settings.xml test -Dtest=HomeChatToolCatalogAndRepoTest`
  Expected: FAIL

- [ ] **Step 3: 实现 `HomeChatToolDefinition`、`HomeChatToolCatalog` 与 `HomeChatReadRepository`**
  - 复用既有 `SchoolQueryService`、`ReviewQueryService`、`WrongBookTool`、`MockExamStatsTool`、`StudentProgressContextTool`、`StudentQuestionActionTool`、`CoachStudentDetailCollector`、`CoachStudentMonitorEngine`、`SchoolCoachQualityCollector`、`SchoolCoachMonitorEngine`、`RoleAgentToolRegistry`、`RagContextAssembler`，仅补齐对话细粒度明细只读查询（全部带硬 `LIMIT` 上限）。
  - 所有返回字符串统一经 `RoleAgentSensitiveDataPolicy.redactModelText(...)` 脱敏并限长 `<= 1500` 字符。

- [ ] **Step 4: 运行测试确认 GREEN**
  Run: `mvn -s ../.tools/maven-settings.xml test -Dtest=HomeChatToolCatalogAndRepoTest`
  Expected: PASS

- [ ] **Step 5: 提交**
  `git commit -m "feat(首页智能体): 新增五类身份13个受控只读工具目录与安全查询仓储"`

---

### Task 2: 有界并发工具执行器（`HomeChatToolExecutor`）与流式工具帧聚合器（`StreamToolCallAccumulator`）

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/ai/chatagent/HomeChatToolContext.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/ai/chatagent/HomeChatToolExecutor.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/ai/chatagent/StreamToolCallAccumulator.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/ai/chatagent/HomeChatToolExecutorTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/ai/chatagent/StreamToolCallAccumulatorTest.java`

**Interfaces:**
- Consumes: `HomeChatToolCatalog`, `HomeChatReadRepository`, `HomeChatAgentProperties`.
- Produces:
  - `HomeChatToolContext`（保存 `SecurityUser`, `roleCode`, `LocalDateTime now`, `Integer subjectHint`, 收集的 `List<AiSource> ragSources`, `Set<String> dataSourceLabels`, `AtomicBoolean ragUnavailable`, `AtomicInteger remainingFactChars`）
  - `HomeChatToolExecutor.executeBatch(HomeChatToolContext ctx, List<AssistantMessage.ToolCall> calls, int maxAllowedCalls) -> ToolBatchResult(List<ToolResponseMessage.ToolResponse> responses, String statusSummary, int executedCount)`（含 `@PreDestroy` 关闭有界线程池）
  - `StreamToolCallAccumulator.accept(ChatResponse chunk, Consumer<String> onTextDelta)` 与 `finish() -> AccumulatedTurn(String text, List<AssistantMessage.ToolCall> toolCalls, boolean complete)`

- [ ] **Step 1: 编写失败单测 `HomeChatToolExecutorTest` 与 `StreamToolCallAccumulatorTest`**
  覆盖：
  1. 越权工具调用（游客调 `get_my_wrong_book`、学员调 `get_coach_teaching_overview`）直接返回受控拒绝响应且不调用 `HomeChatReadRepository`（Review Focus #1）。
  2. 并发上限验证：同时下发 4 个工具调用时，实际并发执行数峰值 `<= 2`（`Semaphore(2)`），且单工具超时 `3000ms`（单测用 100ms 配置）不拖垮同轮其他工具（Review Focus #3）。
  3. 单轮重复 `(name, normalizedArgs)` 自动去重，单工具 `<= 1500` 字、总事实 `<= 6000` 字裁剪生效，合并出的 `statusSummary` 仅含中文大白话、绝不含英文工具名（Review Focus #2 & #5）。
  4. `StreamToolCallAccumulator` 正确处理纯文本流式透传（即时调用 `onTextDelta`）、完整 `tool_calls` 帧以及分片增量 `tool_calls` 参数拼接（Review Focus #2）。

- [ ] **Step 2: 运行测试确认 RED**
  Run: `mvn -s ../.tools/maven-settings.xml test -Dtest=HomeChatToolExecutorTest,StreamToolCallAccumulatorTest`
  Expected: FAIL

- [ ] **Step 3: 实现 `HomeChatToolContext`、`HomeChatToolExecutor` 与 `StreamToolCallAccumulator`**
  - 独立 `ThreadPoolExecutor(2, 6, 30s, LinkedBlockingQueue(32), daemon "home-chat-tools-*", AbortPolicy)`，单批内加 `Semaphore(properties.getToolConcurrency())`；
  - `StreamToolCallAccumulator` 检测到任意 `toolCalls` 立即进入工具收集态并抑制后续前导碎语透传，未见 `toolCalls` 时所有非空文本片实时透传 `onTextDelta`。

- [ ] **Step 4: 运行测试确认 GREEN**
  Run: `mvn -s ../.tools/maven-settings.xml test -Dtest=HomeChatToolExecutorTest,StreamToolCallAccumulatorTest`
  Expected: PASS

- [ ] **Step 5: 提交**
  `git commit -m "feat(首页智能体): 实现有界并发只读工具执行器与双协议流式工具聚合器"`

---

### Task 3: `HomeChatAgentService` 编排器与 `AiChatController` / `AiConversationChatService` 路由接入

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/dto/AiChatResponse.java:1-45`
- Create: `springboot/src/main/java/com/jiakao/ydt/ai/chatagent/HomeChatAgentService.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/ai/history/AiConversationChatService.java:1-390`
- Modify: `springboot/src/main/java/com/jiakao/ydt/controller/AiChatController.java:1-360`
- Modify: `springboot/src/main/resources/application.yml:89-185`
- Modify: `.env.example`
- Test: `springboot/src/test/java/com/jiakao/ydt/ai/chatagent/HomeChatAgentServiceTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/controller/AiChatControllerStreamingTest.java`

**Interfaces:**
- Consumes: `HomeChatModelResolver`, `HomeChatToolCatalog`, `HomeChatToolExecutor`, `HomeChatAgentProperties`, `AiRolePolicy`, `OpenAiChatService`.
- Produces:
  - `AiChatResponse.dataSources` (`List<String>`) 与 `AiChatResponse.suggestions` (`List<String>`)（加性字段，默认空列表）
  - `HomeChatAgentService.chat(SecurityUser user, AiChatRequest req) -> AiChatResponse`
  - `HomeChatAgentService.streamResult(SecurityUser user, AiChatRequest req, Consumer<String> onStatus, Consumer<String> onDelta) -> AiChatStreamResult`
  - SSE 新增 `event: status` (`{"message":"正在查询你的个人错题本…"}`)

- [ ] **Step 1: 编写失败单测 `HomeChatAgentServiceTest` 并在 `AiChatControllerStreamingTest` 增加新场景测试**
  覆盖：
  1. 纯常识问题（0 工具调用）：首轮直接流式输出 `delta`，不触发 `onStatus`，不调用 RAG，`capabilities` 不含 `RAG_UNAVAILABLE`。
  2. 查库问题（1–2 轮工具调用）：先触发 `onStatus("正在查询你的个人错题本…")`，执行只读工具并回填 `ToolResponseMessage`，再流式输出终答，响应带 `dataSources = ["个人错题本"]` 且 `maxTokens = 1500`。
  3. 达到 `maxToolRounds = 2` 上限时，终轮移除 `toolCallbacks` 强制输出终答，不死循环。
  4. 调用 `search_driving_knowledge` 命中题库时响应同时填充 `sources` 与 `dataSources`；当且仅当调用该工具且 RAG 离线时附加 `RAG_UNAVAILABLE`。
  5. `ai.chat.agent-enabled=false` 时 `AiChatController` 纯净回退 `OpenAiChatService`，既有全部流式单测原样通过；`ai.chat.agent-enabled=true` 时推送 `status` + `delta` + `complete`（含 `dataSources`）+ `persisted`。

- [ ] **Step 2: 运行测试确认 RED**
  Run: `mvn -s ../.tools/maven-settings.xml test -Dtest=HomeChatAgentServiceTest,AiChatControllerStreamingTest`
  Expected: FAIL

- [ ] **Step 3: 实现 `HomeChatAgentService`、路由接入与配置项**
  - `AiChatController` 与 `AiConversationChatService` 均保留既有构造器重载兼容旧单测；通过可选构造注入 `HomeChatAgentService` 与 `HomeChatAgentProperties`，仅当 `homeChatAgentProperties.isAgentEnabled()` 为 `true` 时路由至 `HomeChatAgentService`。
  - 在 `application.yml` 添加 `ai.chat.*` 完整配置段（`agent-enabled: ${AI_CHAT_AGENT_ENABLED:true}` 等），并在 `.env.example` 补充对应变量说明与 `AI_AGENT_MODEL_ALLOWED_HOSTS` 需覆盖首页域名的运维注释。

- [ ] **Step 4: 运行测试确认 GREEN**
  Run: `mvn -s ../.tools/maven-settings.xml test -Dtest=HomeChatAgentServiceTest,AiChatControllerStreamingTest,AiConversationChatServiceTest,OpenAiChatServiceStreamingTest,OpenAiChatServiceRagTest`
  Expected: PASS

- [ ] **Step 5: 提交**
  `git commit -m "feat(首页智能体): 接入Streaming-First受控只读Tool Calling编排与SSE进度推送"`

---

### Task 4: 包 2 全量回归验证与 `--no-ff` 合并交付

- [ ] **Step 1: 跑全量后端单测与打包**
  Run: `mvn -s ../.tools/maven-settings.xml test` 及 `mvn -s ../.tools/maven-settings.xml package -DskipTests`
  Expected: 全部绿灯，退出码 `0`
- [ ] **Step 2: 跑全量前端单测与生产构建（确保后端加性字段无破坏）**
  Run: `npx.cmd vitest run` 及 `npx.cmd vite build`
  Expected: 全部绿灯，退出码 `0`
- [ ] **Step 3: 合并 `feat/home-readonly-chat-agent` 至 `main`（`--no-ff`）并推送 `origin`**
  Expected: `main` 更新并推送成功，为包 3 提供干净基线。

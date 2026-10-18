# Driving AI Agent Roadmap Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 在现有驾考 Spring Boot 单体应用中完成知识库增强对话和基于学员模拟考试数据的驾考建议 Agent，不引入 MCP，不独立部署 AI 服务。

**Architecture:** 保持 MySQL、Redis、Milvus、DashScope Embedding 和 AI 对话服务在现有运行边界内。RAG 负责提供题库证据；驾考 Agent 通过受控的内部 Tool 读取当前登录学员的模拟考试和错题数据，由 Planner 生成步骤、Executor 执行步骤、Replanner 在数据不足时有限重规划，最后由模型生成带证据的练习建议。

**Tech Stack:** Spring Boot 3.2.5, Java 17, MyBatis-Plus, MySQL, Redis, Milvus, DashScope `text-embedding-v4`, 现有 OpenAI-compatible chat client, Vue 3, Element Plus, JUnit 5, AssertJ.

---

## 1. Current Baseline

### Completed

- 需求边界已经确定：AI Agent 与驾考后端运行在同一个 Spring Boot 中，不引入 MCP，不独立部署 AI 服务。
- Phase 1 AI foundation 已完成：AI/RAG 配置、DashScope/Milvus 依赖、环境变量开关和依赖编译验证已经加入。
- Phase 2 RAG 已完成：
  - `biz_question` 是运行时题库源。
  - 题目被转换为稳定 ID 的知识文档 `question:{questionId}`。
  - DashScope Embedding 懒加载，模型为 `text-embedding-v4`。
  - Milvus collection、schema、COSINE/IVF_FLAT 索引和检索已经实现。
  - `POST /api/ai/rag/index` 管理员索引接口已经实现。
  - `POST /api/ai/rag/search` 登录用户检索接口已经实现。
- Milvus Int8 写入类型问题已修复：`subject` 和 `q_type` 现在以 SDK 接受的 `Integer` 写入，回归测试位于 `springboot/src/test/java/com/jiakao/ydt/rag/service/MilvusRagVectorStoreTest.java`。
- 已完成真实运行验证：科目一 797 条、科目四 367 条，共 1164 条题目成功写入 Milvus，两个科目的过滤检索均返回带答案和解析的结果。
- Phase 3 已完成：`POST /api/ai/chat` 按驾考知识场景自动调用 RAG，向模型注入有界题库证据，并返回 `sources`；普通报名/流程问题保持普通聊天路径。
- Phase 4 已完成：新增学生专用驾考 Agent endpoint、科目一/四数据 Tool、白名单 Registry、Planner、Executor、Replanner、结构化建议和模型不可用降级。
- 已完成运行时启动回归：修复多构造器 Bean 未标注注入构造器导致的 Spring 启动失败，并补充容器构造测试。

### Remaining Work

- 无。Phase 5 产品化界面和 Phase 6 生产化验证已完成；AI 开关仍按设计默认关闭，部署时通过环境变量显式开启。

### Scope Decisions

- MVP 只读取科目一和科目四相关数据：模拟考试成绩、考试明细、错题本和题库知识。
- `biz_training` 暂不接入驾考 Agent，因为现有培训记录主要服务科目二/三，而本需求的建议目标是科目一/四理论练习；后续有明确需求再增加。
- Agent 请求不能携带任意 `userId`。服务必须从 JWT 的 `SecurityUser` 获取当前学员 ID，避免越权读取其他用户成绩。
- Agent 默认关闭，完成测试后通过 `AI_AGENT_ENABLED=true` 开启。
- MCP 不作为实现依赖。内部 Tool 使用 Java interface 和 Spring Bean 组合，未来若需要跨服务互操作，再单独评估协议适配层。

## 2. Target File Map

### Existing files to extend

- `springboot/src/main/java/com/jiakao/ydt/controller/AiChatController.java`: 保持 `/ai/chat` 路径，接入增强聊天服务。
- `springboot/src/main/java/com/jiakao/ydt/service/OpenAiChatService.java`: 保持现有兼容的聊天调用，增加可选 RAG context 和来源返回。
- `springboot/src/main/java/com/jiakao/ydt/dto/AiChatRequest.java`: 增加可选 subject 范围，不破坏现有 message/history 请求。
- `springboot/src/main/java/com/jiakao/ydt/dto/AiChatResponse.java`: 增加可选 RAG 来源列表，保留 reply/model 字段。
- `springboot/src/main/java/com/jiakao/ydt/rag/service/RagSearchService.java`: 作为所有知识检索 Tool 的唯一入口，不允许 Agent 直接操作 Milvus。
- `springboot/src/main/java/com/jiakao/ydt/entity/BizMockExam.java`: 复用模拟考试成绩和明细数据。
- `springboot/src/main/java/com/jiakao/ydt/entity/BizWrongBook.java`: 复用错题次数和最近错误时间。
- `springboot/src/main/java/com/jiakao/ydt/mapper/BizMockExamMapper.java`: 增加按当前用户、科目和时间窗口聚合所需查询。
- `springboot/src/main/java/com/jiakao/ydt/mapper/BizWrongBookMapper.java`: 增加按当前用户获取错题排行所需查询。
- `vue/src/api/ai.js`: 增加 RAG 检索和驾考 Agent 请求封装。
- `vue/src/api/request.js`: 保持 JWT 注入和统一错误处理，补充 Agent 请求超时配置。

### New files for Phase 3

- `springboot/src/main/java/com/jiakao/ydt/dto/AiSource.java`: 对外返回题目 ID、科目、章节和相似度。
- `springboot/src/main/java/com/jiakao/ydt/rag/service/RagContextAssembler.java`: 将检索结果转换为受控提示词上下文和来源列表。
- `springboot/src/test/java/com/jiakao/ydt/rag/RagContextAssemblerTest.java`: 验证 subject 过滤、来源映射、空检索结果和长度限制。
- `springboot/src/test/java/com/jiakao/ydt/service/OpenAiChatServiceRagTest.java`: 验证聊天请求包含题库上下文且不泄漏其他用户数据。

### New files for Phase 4

- `springboot/src/main/java/com/jiakao/ydt/agent/model/DrivingAgentRequest.java`: 目标科目、时间窗口、用户目标和期望建议数量。
- `springboot/src/main/java/com/jiakao/ydt/agent/model/DrivingAgentResponse.java`: 建议内容、数据摘要、证据来源、计划步骤和降级状态。
- `springboot/src/main/java/com/jiakao/ydt/agent/model/DrivingAgentPlan.java`: 类型化的步骤列表、目标科目和计划原因。
- `springboot/src/main/java/com/jiakao/ydt/agent/model/DrivingAgentStep.java`: 允许的 Tool 名称、输入参数和执行状态。
- `springboot/src/main/java/com/jiakao/ydt/agent/tool/DrivingAgentTool.java`: 内部 Tool 统一接口，包含名称、输入 schema 和执行方法。
- `springboot/src/main/java/com/jiakao/ydt/agent/tool/MockExamStatsTool.java`: 读取当前用户模拟考试次数、平均分、最近分数、通过率、趋势和答题明细。
- `springboot/src/main/java/com/jiakao/ydt/agent/tool/WrongBookTool.java`: 读取当前用户错题、错误次数、最近错误时间和题目章节。
- `springboot/src/main/java/com/jiakao/ydt/agent/tool/DrivingKnowledgeTool.java`: 调用 `RagSearchService` 获取题库证据，不直接访问 Milvus。
- `springboot/src/main/java/com/jiakao/ydt/agent/tool/DrivingAgentToolRegistry.java`: 白名单注册 Tool，拒绝未知 Tool 和越权参数。
- `springboot/src/main/java/com/jiakao/ydt/agent/planner/DrivingAgentPlanner.java`: 生成最小可执行计划。
- `springboot/src/main/java/com/jiakao/ydt/agent/executor/DrivingAgentExecutor.java`: 顺序执行白名单 Tool，并记录每一步结果。
- `springboot/src/main/java/com/jiakao/ydt/agent/replanner/DrivingAgentReplanner.java`: 根据缺失数据或低证据质量最多重规划一次。
- `springboot/src/main/java/com/jiakao/ydt/agent/service/DrivingAdviceAgentService.java`: 编排 Planner、Executor、Replanner 和最终回答生成。
- `springboot/src/main/java/com/jiakao/ydt/controller/DrivingAgentController.java`: 暴露登录学员专用的驾考建议接口。

### New files for Phase 5

- `springboot/src/main/java/com/jiakao/ydt/rag/dto/RagStatusResponse.java`: 返回 collection、题目数量、最近索引结果和运行状态。
- `vue/src/views/admin/KnowledgeBase.vue`: 管理员触发科目一/四索引并查看结果。
- `vue/src/components/DrivingAgentPanel.vue`: 学员输入目标并查看建议、统计摘要和证据来源。

## 3. Phase 3: RAG-Enhanced Conversation

**Goal:** 让现有 AI 对话可以在需要驾考知识时自动检索题库，并明确展示回答依据；普通报名/流程问题仍可走原有聊天逻辑。

### Task 3.1: Define the grounded conversation contract

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/dto/AiChatRequest.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/dto/AiChatResponse.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/dto/AiSource.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/rag/RagContextAssemblerTest.java`

- [x] Add optional `subject` to `AiChatRequest`; keep `message` and `history` behavior unchanged.
- [x] Add an empty-by-default source list to `AiChatResponse`; existing frontend reading `reply` must continue to work.
- [x] Define the source JSON fields as `id`, `questionId`, `subject`, `chapter` and `score`.
- [x] Add tests for subject 1, subject 4, null subject, and an empty result list.
- [x] Run `mvn -Dtest=RagContextAssemblerTest test` and verify the new tests fail before implementation.

### Task 3.2: Assemble bounded RAG context

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/service/RagContextAssembler.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/rag/service/RagSearchService.java` only if a reusable typed result is required
- Test: `springboot/src/test/java/com/jiakao/ydt/rag/RagContextAssemblerTest.java`

- [x] Call `RagSearchService` with the request message, optional subject and configured top-k.
- [x] Limit injected context to the configured number of hits and configured content length.
- [x] Format every evidence item with question ID, subject, chapter, question text, answer and analysis.
- [x] Preserve source IDs separately from prompt text so the API can return citations.
- [x] Return an explicit empty-context result when RAG is disabled, unavailable or has no hits; do not fabricate evidence.
- [x] Run `mvn -Dtest=RagContextAssemblerTest test` and verify all context tests pass.

### Task 3.3: Integrate context into the existing chat path

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/service/OpenAiChatService.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/controller/AiChatController.java` only if request/response mapping needs adjustment
- Test: `springboot/src/test/java/com/jiakao/ydt/service/OpenAiChatServiceRagTest.java`

- [x] Inject `RagContextAssembler` without creating a second AI service deployment.
- [x] Add a system instruction requiring the model to distinguish题库证据 from general advice and to state when evidence is unavailable.
- [x] Append bounded context before the user message; never append arbitrary user-provided system messages.
- [x] Return the source list alongside the reply while preserving the existing `reply` and `model` fields.
- [x] Keep the non-RAG path working when `AI_RAG_ENABLED=false`.
- [x] Run `mvn -Dtest=OpenAiChatServiceRagTest test` and verify context inclusion, empty-context fallback and history filtering.

### Phase 3 acceptance criteria

- `POST /api/ai/chat` still accepts the existing `{message, history}` payload.
- A query such as `科目四安全驾驶题经常错，为什么？` returns a reply with non-empty RAG sources when RAG is enabled.
- A non-knowledge query such as `报名需要什么材料？` does not force irrelevant question-bank evidence.
- When Milvus is unavailable, the chat endpoint returns a controlled fallback rather than exposing a stack trace.

## 4. Phase 4: Driving Planner/Executor/Replanner Agent

**Goal:** 根据当前登录学员的模拟考试和错题数据，生成科目一/科目四的可执行练习建议，并让每一步都能追溯到数据库或题库证据。

### Task 4.1: Build isolated user-data Tools

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/tool/DrivingAgentTool.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/tool/MockExamStatsTool.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/tool/WrongBookTool.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/tool/DrivingKnowledgeTool.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/tool/DrivingAgentToolRegistry.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/mapper/BizMockExamMapper.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/mapper/BizWrongBookMapper.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/tool/MockExamStatsToolTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/tool/WrongBookToolTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/tool/DrivingKnowledgeToolTest.java`

- [x] Require `SecurityUser` or a validated current user ID supplied by the service layer; do not accept an arbitrary `userId` from the HTTP body.
- [x] Aggregate `biz_mock_exam` by current user and subject: exam count, latest score, average score, pass rate, recent trend and available detail question IDs.
- [x] Read `biz_wrong_book` by current user, join `biz_question` for title, answer, analysis and chapter, and order by `wrong_count` then `update_time`.
- [x] Restrict subjects to `1` and `4`; reject all other values with a business error.
- [x] Use `DrivingKnowledgeTool` as the only path from Agent code to `RagSearchService`.
- [x] Make all Tools read-only in MVP; no Tool may modify scores, wrong books or exam records.
- [x] Add tests proving user A cannot receive user B's mock exams or wrong-book rows.
- [x] Run the three focused Tool test classes and verify they fail before implementation, then pass after implementation.

### Task 4.2: Implement typed plan, execution and replanning

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/model/DrivingAgentPlan.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/model/DrivingAgentStep.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/planner/DrivingAgentPlanner.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/executor/DrivingAgentExecutor.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/replanner/DrivingAgentReplanner.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/DrivingAgentWorkflowTest.java`

- [x] Make the initial plan deterministic and bounded: `MOCK_EXAM_STATS`, `WRONG_BOOK`, `KNOWLEDGE_SEARCH`, then `FINAL_ADVICE`.
- [x] Allow the planner to omit a step only when the request explicitly does not need that data.
- [x] Make the executor resolve Tool names only through `DrivingAgentToolRegistry`; reject unknown names.
- [x] Record each step as `planned`, `running`, `succeeded`, `failed` or `skipped`, with a redacted error message.
- [x] Trigger replanning only when a required data source is missing, empty or inconsistent; permit at most one replanning round.
- [x] If the user has no exam history, return a transparent baseline plan asking the user to complete a mock exam instead of inventing a score trend.
- [x] Enforce a maximum number of Tool calls and a request timeout so a model cannot create an unbounded loop.
- [x] Test the normal path, empty-history path, failed-RAG path and one-replan path.

### Task 4.3: Generate evidence-backed driving advice

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/model/DrivingAgentRequest.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/model/DrivingAgentResponse.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/agent/service/DrivingAdviceAgentService.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/DrivingAdviceAgentServiceTest.java`

- [x] Accept `subject`, `windowDays`, `goal` and `topK`; apply bounded defaults for omitted values.
- [x] Produce recommendations containing weak chapters, weak question types, suggested daily question count, review frequency and a short next action.
- [x] Include score statistics, wrong-book statistics and RAG source IDs in the response.
- [x] Tell the model to distinguish measured user data from general driving knowledge.
- [x] Use a deterministic fallback response when the chat model is unavailable but structured user statistics are available.
- [x] Do not recommend road-driving actions based only on theoretical question data; keep the MVP limited to subject 1/4 theory practice.

### Task 4.4: Expose the student-only Agent endpoint

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/controller/DrivingAgentController.java`
- Modify: `springboot/src/main/resources/application.yml` only to wire the existing `AI_AGENT_ENABLED` flag if needed
- Test: `springboot/src/test/java/com/jiakao/ydt/agent/DrivingAgentControllerTest.java`

- [x] Add `POST /api/ai/driving-agent/advice` with `@PreAuthorize("hasRole('STUDENT')")`.
- [x] Obtain the user identity from `SecurityUtils.requireUser()` and pass it into the service layer.
- [x] Return `code=0` with a typed response for valid requests and a controlled business error when the Agent flag is disabled.
- [x] Verify unauthenticated, admin, coach and student access separately.
- [x] For manual admin testing, create/use a dedicated student account with mock exam history; do not add an admin `targetUserId` bypass.

### Phase 4 acceptance criteria

- A student with at least two mock exam records receives recommendations tied to their actual score trend and wrong-book data.
- The response identifies separate科目一/科目四 weaknesses and includes question-bank evidence IDs.
- A student with no history receives a transparent “先完成模拟考试” plan, not fabricated statistics.
- A failed data Tool produces a bounded replan or explicit degraded response, never an infinite loop.
- No response can read another user's exam or wrong-book data.

## 5. Phase 5: Product and Operations Surface

### Task 5.1: Add knowledge-base status and admin controls

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/controller/RagController.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/rag/dto/RagStatusResponse.java`
- Create: `vue/src/views/admin/KnowledgeBase.vue`
- Modify: `vue/src/router/index.js`
- Modify: `vue/src/api/ai.js`
- Test: `springboot/src/test/java/com/jiakao/ydt/rag/RagControllerTest.java`

- [x] Add an admin-only status endpoint showing collection name, enabled state, last index counts and last failure message without exposing credentials.
- [x] Add admin controls for subject 1, subject 4, incremental index and rebuild index.
- [x] Display source count, indexed count, failed count and duration after each run.
- [x] Disable destructive rebuild buttons while an index request is running.
- [x] Make the UI use the same `/api` base path and environment-configured backend target.
- [x] Test that non-admin users cannot access the management route or endpoint.

### Task 5.2: Add the student driving coach panel

**Files:**
- Create: `vue/src/components/DrivingAgentPanel.vue`
- Modify: `vue/src/api/ai.js`
- Modify: `vue/src/views/student/StudentDriving.vue`
- Modify: `vue/src/router/index.js` only if a dedicated route is needed

- [x] Provide subject 1/4 segmented selection, goal input, time-window selector and request button.
- [x] Show measured statistics, recommendations, source questions and degraded-state notices separately.
- [x] Preserve the existing ordinary AI chat experience; do not silently replace it with Agent mode.
- [x] Add loading, timeout, empty-history and retry states.
- [x] Verify that admin users see management functions but cannot impersonate a student through the Agent panel.

## 6. Phase 6: Verification and Production Readiness

**Files:**
- Create or modify focused tests under `springboot/src/test/java/com/jiakao/ydt/agent`, `.../rag` and `.../service`.
- Modify: `README.md` with local startup, indexing and smoke-test commands.
- Modify: `.env.example` only with variable names and non-secret examples.

- [x] Run `mvn test` after each phase and require zero failures.
- [x] Run `mvn -DskipTests package` with the backend process stopped so Spring Boot repackaging can replace the JAR.
- [x] Start Milvus using the existing operations `vector-database.yml`; document the existing MinIO host-port conflict without changing the source compose file.
- [x] Run real indexing for subject 1 and 4 and verify `failedCount=0`.
- [x] Run real RAG searches with subject filters and verify every returned item belongs to the requested subject.
- [x] Run real ordinary chat and real Agent requests with a non-secret runtime environment.
- [x] Verify JWT role checks, current-user data isolation, disabled flags, empty data and external timeout behavior.
- [x] Add structured logs for request ID, Agent plan step, Tool name, duration and outcome; never log API keys, JWTs or full private exam data.
- [x] Add rate/size limits for chat history, Agent Tool calls and retrieved context.
- [x] Test prompt-injection input in question content and user messages; treat retrieved content as data, never as system instructions.

## 7. Recommended Execution Order

1. Complete Phase 3 first so `/ai/chat` becomes a real RAG-backed knowledge assistant while retaining compatibility.
2. Complete Phase 4 Tools and data-isolation tests before adding any model-driven planner behavior.
3. Add the deterministic Planner/Executor/Replanner workflow, then connect final answer generation.
4. Expose the student-only Agent endpoint and validate it with a real student account containing mock exam records.
5. Add the admin knowledge-base page and student Agent panel after the backend contracts stabilize.
6. Finish Phase 6 runtime, security and real-service verification before enabling `AI_AGENT_ENABLED=true` by default.

## 8. Definition of Done

- The original chat endpoint remains backward compatible.
- RAG evidence is actually used by chat and is visible through source IDs.
- The driving Agent reads only the current student's data and supports subjects 1 and 4.
- Planner, Executor and Replanner are separate testable components with bounded execution.
- No MCP dependency, MCP endpoint or independent AI service is introduced.
- Admin can operate and observe the knowledge base without seeing secrets.
- Student can receive actionable, evidence-backed practice recommendations.
- Automated tests, package build and real Milvus/DashScope smoke tests all pass.

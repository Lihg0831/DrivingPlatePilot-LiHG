# Driving AI Foundation Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Execute this plan task-by-task with verification checkpoints.

**Goal:** Prepare the existing DrivingTest Spring Boot application for in-process RAG and Agent implementation without introducing MCP or changing user-facing AI behavior yet.

**Architecture:** Keep the current application as the single runtime. Add only the model/vector dependency and configuration foundation, preserve the existing OpenAI-compatible chat path until the Agent layer is introduced, and make the existing wrong-book entity explicitly match the current SQL column names. No Milvus client bean or Agent execution path is activated in this phase.

**Tech Stack:** Spring Boot 3.2.5, Java 17, Maven, MyBatis-Plus, Spring AI Alibaba candidate dependencies, DashScope, Milvus, JUnit 5, AssertJ.

---

### Task 1: Lock the existing database contract with a regression test

**Files:**
- Create: `springboot/src/test/java/com/jiakao/ydt/BizWrongBookMappingTest.java`
- Reference: `springboot/src/main/java/com/jiakao/ydt/entity/BizWrongBook.java`

- [x] **Step 1: Write the failing test**

  Assert that the `wrongTimes` property maps to `wrong_count` and `lastWrongAt` maps to `update_time`, because the checked SQL script uses those names rather than the implicit `wrong_times` and `last_wrong_at` names.

- [x] **Step 2: Run the focused test and verify it fails for the expected reason**

  Run from `springboot`:

  ```text
  mvn -Dtest=BizWrongBookMappingTest test
  ```

  Expected result: failure because the current entity has no explicit mappings for the two properties.

- [x] **Step 3: Implement the minimal mapping fix**

  Add explicit MyBatis-Plus `@TableField` mappings for `wrongTimes` and `lastWrongAt`; keep the Java property names unchanged so the current service and Vue code remain compatible.

- [x] **Step 4: Run the focused test and verify it passes**

  ```text
  mvn -Dtest=BizWrongBookMappingTest test
  ```

- [x] **Step 5: Review the mapping change and its test without staging user files**

  Do not stage the user's existing files.

### Task 2: Add the in-process AI dependency foundation without MCP

**Files:**
- Modify: `springboot/pom.xml`
- Modify: `springboot/src/main/resources/application.yml`
- Modify: `.env.example`

- [x] **Step 1: Add only the dependencies required by the planned local Agent/RAG layer**

  Align the Spring AI Alibaba and Milvus versions with the SuperBizAgent candidate versions while retaining the DrivingTest Spring Boot parent. Use the direct DashScope model library rather than the auto-configuring starter. Do not add `spring-ai-starter-mcp-client-webflux`; exclude the Agent Framework's full `io.modelcontextprotocol.sdk:mcp` runtime dependency. Spring AI may still resolve its low-level `mcp-json` schema dependency transitively for tool definitions, but no MCP client or server is configured or used.

- [x] **Step 2: Add disabled-by-default configuration namespaces**

  Add `ai.agent.enabled`, `ai.rag.enabled`, `ai.model.provider`, `ai.model.chat-model`, `ai.model.embedding-model`, `milvus.*`, `dashscope.api.key`, `dashscope.embedding.model`, and `rag.*` using environment-variable overrides. Keep RAG and Agent disabled until their beans are implemented in later phases.

- [x] **Step 3: Add non-secret environment variable examples**

  Add `DASHSCOPE_API_KEY`, `AI_MODEL_PROVIDER`, `AI_CHAT_MODEL`, `AI_EMBEDDING_MODEL`, `AI_RAG_ENABLED`, `AI_AGENT_ENABLED`, `MILVUS_HOST`, and `MILVUS_PORT` to `.env.example` without real credentials.

- [x] **Step 4: Resolve dependencies and compile without activating new runtime beans**

  ```text
  mvn -DskipTests compile
  ```

  Expected result: exit code 0. If the candidate Spring AI versions are incompatible with Spring Boot 3.2.5, stop at the dependency task and report the exact Maven conflict rather than changing the Boot version silently.

### Task 3: Verify the complete existing backend test/build surface

**Files:**
- No additional production files.

- [x] **Step 1: Run all backend tests**

  ```text
  mvn test
  ```

- [x] **Step 2: Run the final compile/package verification**

  ```text
  mvn -DskipTests package
  ```

- [x] **Step 3: Inspect the final diff and status**

  Confirm that only the planned files are staged or committed and that the existing user modifications in controllers, services, `.env.example`, and `springboot/src/test/RedisCacheBehaviorTest.java` were not reverted or overwritten.

---

## Phase-1 acceptance criteria

- The current wrong-book service continues to use `wrongTimes` and `lastWrongAt`, while MyBatis writes/reads `wrong_count` and `update_time`.
- The Maven project resolves the selected local Agent/RAG dependency set on Java 17 and Spring Boot 3.2.5, or the exact incompatibility is documented before implementation proceeds.
- No MCP client/server dependency, MCP client bean, MCP endpoint, or external service is added; the full MCP runtime is explicitly excluded.
- RAG and Agent features are disabled by configuration until later phases add their actual beans.
- No existing user changes are reverted.
- Existing backend tests and the package build are freshly verified before reporting the phase complete.

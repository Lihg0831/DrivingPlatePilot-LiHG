# AI History Persistence Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Persist authenticated users' multi-conversation AI chat history and structured Agent runs in MySQL while keeping guest chat browser-local and identity-isolated.

**Architecture:** Add separate conversation/message and Agent-run persistence domains. Authenticated chat history is loaded server-side and successful exchanges are written in a short transaction after the model call; Agent runs use `RUNNING -> SUCCEEDED|DEGRADED|FAILED` records around the existing workflow. Vue extracts the homepage chat into an identity-aware component, stores one bounded guest conversation locally, and adds reusable Agent history UI.

**Tech Stack:** Java 17, Spring Boot 3.2.5, MyBatis-Plus 3.5.6, MySQL 8, Jackson, JUnit 5, Mockito, Vue 3.4, Pinia, Element Plus, Vitest, Vue Test Utils, Playwright.

---

## Scope And File Map

This plan implements only `docs/superpowers/specs/2026-07-29-ai-history-persistence-design.md`. Do not add the coach, school, or administrator Agent workflows and do not perform the final Element Plus/ECharts bundle split in this plan.

### Database

- Create `database/migrations/V20260729__ai_history_persistence.sql`: forward migration for three tables and indexes.
- Create `database/migrations/R20260729__ai_history_persistence.sql`: rollback for only these tables.

### Backend persistence domain

- Create `springboot/src/main/java/com/jiakao/ydt/entity/BizAiConversation.java`: conversation row mapping.
- Create `springboot/src/main/java/com/jiakao/ydt/entity/BizAiMessage.java`: message row mapping.
- Create `springboot/src/main/java/com/jiakao/ydt/entity/BizAiAgentRun.java`: Agent run row mapping.
- Create `springboot/src/main/java/com/jiakao/ydt/mapper/BizAiConversationMapper.java`.
- Create `springboot/src/main/java/com/jiakao/ydt/mapper/BizAiMessageMapper.java`.
- Create `springboot/src/main/java/com/jiakao/ydt/mapper/BizAiAgentRunMapper.java`.
- Create `springboot/src/main/java/com/jiakao/ydt/ai/history/AiHistoryJsonCodec.java`: bounded Jackson serialization.
- Create `springboot/src/main/java/com/jiakao/ydt/ai/history/AiConversationStore.java`: short transactional writes and owner-scoped deletes.
- Create `springboot/src/main/java/com/jiakao/ydt/ai/history/AiConversationService.java`: owner-scoped list/message queries.
- Create `springboot/src/main/java/com/jiakao/ydt/ai/history/AiConversationChatService.java`: authenticated chat orchestration.
- Create `springboot/src/main/java/com/jiakao/ydt/ai/history/AiAgentRunService.java`: run lifecycle and history.
- Create `springboot/src/main/java/com/jiakao/ydt/controller/AiConversationController.java`.
- Create `springboot/src/main/java/com/jiakao/ydt/controller/AiAgentRunController.java`.
- Create DTO records under `springboot/src/main/java/com/jiakao/ydt/dto/aihistory/`.

### Existing backend files

- Modify `springboot/src/main/java/com/jiakao/ydt/dto/AiChatRequest.java`: optional `conversationId`.
- Modify `springboot/src/main/java/com/jiakao/ydt/dto/AiChatResponse.java`: persistence identifiers and title.
- Modify `springboot/src/main/java/com/jiakao/ydt/controller/AiChatController.java`: route authenticated calls through persistence orchestration and guests directly through existing chat.
- Modify `springboot/src/main/java/com/jiakao/ydt/agent/model/DrivingAgentResponse.java`: add `runId`.
- Modify `springboot/src/main/java/com/jiakao/ydt/agent/service/DrivingAdviceAgentService.java`: record existing student workflow lifecycle.

### Frontend

- Modify `vue/package.json` and `vue/package-lock.json`: Vitest test runtime.
- Modify `vue/vite.config.js`: jsdom test configuration only; bundle work remains in the later performance plan.
- Modify `vue/src/api/ai.js`: conversation and Agent-run APIs.
- Create `vue/src/features/ai/guestChatStorage.js`: bounded versioned guest persistence.
- Create `vue/src/features/ai/useAiChatSession.js`: identity-aware conversation state.
- Create `vue/src/components/ai/AiConversationList.vue`.
- Create `vue/src/components/ai/AiChatPanel.vue`.
- Create `vue/src/components/ai/AgentRunHistory.vue`.
- Modify `vue/src/views/HomePage.vue`: replace inline chat implementation with `AiChatPanel`.
- Modify `vue/src/components/DrivingAgentPanel.vue`: load and restore `STUDENT_DRIVING` runs.

---

### Task 1: Add The MySQL Schema And MyBatis Mappings

**Files:**
- Create: `database/migrations/V20260729__ai_history_persistence.sql`
- Create: `database/migrations/R20260729__ai_history_persistence.sql`
- Create: `springboot/src/main/java/com/jiakao/ydt/entity/BizAiConversation.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/entity/BizAiMessage.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/entity/BizAiAgentRun.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/mapper/BizAiConversationMapper.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/mapper/BizAiMessageMapper.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/mapper/BizAiAgentRunMapper.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/ai/history/AiHistorySchemaContractTest.java`

- [ ] **Step 1: Write the failing schema contract test**

```java
package com.jiakao.ydt.ai.history;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.jiakao.ydt.entity.BizAiAgentRun;
import com.jiakao.ydt.entity.BizAiConversation;
import com.jiakao.ydt.entity.BizAiMessage;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.assertj.core.api.Assertions.assertThat;

class AiHistorySchemaContractTest {
    @Test
    void migrationAndEntitiesUseTheApprovedTablesAndIndexes() throws Exception {
        String sql = Files.readString(Path.of("..", "database", "migrations",
                "V20260729__ai_history_persistence.sql"));
        assertThat(sql).contains(
                "CREATE TABLE IF NOT EXISTS `biz_ai_conversation`",
                "CREATE TABLE IF NOT EXISTS `biz_ai_message`",
                "CREATE TABLE IF NOT EXISTS `biz_ai_agent_run`",
                "idx_ai_conversation_owner_recent",
                "idx_ai_message_owner_page",
                "idx_ai_agent_run_owner_recent",
                "idx_ai_agent_run_stale");
        assertTable(BizAiConversation.class, "biz_ai_conversation");
        assertTable(BizAiMessage.class, "biz_ai_message");
        assertTable(BizAiAgentRun.class, "biz_ai_agent_run");
    }

    private void assertTable(Class<?> type, String expected) {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        assertThat(TableInfoHelper.initTableInfo(assistant, type).getTableName()).isEqualTo(expected);
    }
}
```

- [ ] **Step 2: Run the test and verify it fails before schema creation**

Run from `springboot`: `mvn.cmd -Dtest=AiHistorySchemaContractTest test`

Expected: FAIL because the migration and entity classes do not exist.

- [ ] **Step 3: Create the forward and rollback migrations**

Use this table contract in the forward migration:

```sql
CREATE TABLE IF NOT EXISTS `biz_ai_conversation` (
    `id` bigint NOT NULL AUTO_INCREMENT,
    `user_id` bigint NOT NULL,
    `role_code` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `title` varchar(128) NOT NULL DEFAULT '新对话',
    `message_count` int NOT NULL DEFAULT 0,
    `last_message_at` datetime(3) NULL,
    `create_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `update_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    KEY `idx_ai_conversation_owner_recent` (`user_id`, `role_code`, `update_time`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='登录用户 AI 会话';

CREATE TABLE IF NOT EXISTS `biz_ai_message` (
    `id` bigint NOT NULL AUTO_INCREMENT,
    `conversation_id` bigint NOT NULL,
    `user_id` bigint NOT NULL,
    `role_code` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `message_role` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `content` mediumtext NOT NULL,
    `model` varchar(128) NULL,
    `sources_json` mediumtext NULL,
    `request_id` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    `status` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL DEFAULT 'COMPLETED',
    `create_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    KEY `idx_ai_message_owner_page` (`conversation_id`, `user_id`, `role_code`, `id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='登录用户 AI 消息';

CREATE TABLE IF NOT EXISTS `biz_ai_agent_run` (
    `id` bigint NOT NULL AUTO_INCREMENT,
    `user_id` bigint NOT NULL,
    `role_code` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `agent_type` varchar(32) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `title` varchar(128) NOT NULL,
    `request_json` mediumtext NOT NULL,
    `result_json` longtext NULL,
    `tool_trace_json` mediumtext NULL,
    `status` varchar(16) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    `degraded` tinyint(1) NOT NULL DEFAULT 0,
    `summary` varchar(512) NULL,
    `error_type` varchar(64) CHARACTER SET ascii COLLATE ascii_bin NULL,
    `error_message` varchar(512) NULL,
    `started_at` datetime(3) NOT NULL,
    `expires_at` datetime(3) NOT NULL,
    `completed_at` datetime(3) NULL,
    `duration_ms` bigint NOT NULL DEFAULT 0,
    `create_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
    `update_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    KEY `idx_ai_agent_run_owner_recent` (`user_id`, `role_code`, `agent_type`, `create_time`, `id`),
    KEY `idx_ai_agent_run_stale` (`status`, `expires_at`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='结构化 Agent 运行记录';

SHOW INDEX FROM `biz_ai_conversation` WHERE Key_name = 'idx_ai_conversation_owner_recent';
SHOW INDEX FROM `biz_ai_message` WHERE Key_name = 'idx_ai_message_owner_page';
SHOW INDEX FROM `biz_ai_agent_run` WHERE Key_name IN ('idx_ai_agent_run_owner_recent', 'idx_ai_agent_run_stale');
```

Rollback file:

```sql
DROP TABLE IF EXISTS `biz_ai_message`;
DROP TABLE IF EXISTS `biz_ai_conversation`;
DROP TABLE IF EXISTS `biz_ai_agent_run`;
```

- [ ] **Step 4: Add the three entities and mapper interfaces**

Each entity must use `@TableName`, `@TableId(type = IdType.AUTO)`, camel-case Java fields matching the schema, and `LocalDateTime` for MySQL timestamps. Use this exact mapper pattern for all three:

```java
package com.jiakao.ydt.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.jiakao.ydt.entity.BizAiConversation;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface BizAiConversationMapper extends BaseMapper<BizAiConversation> {
}
```

`BizAiConversation` fields are `id`, `userId`, `roleCode`, `title`, `messageCount`, `lastMessageAt`, `createTime`, `updateTime`. `BizAiMessage` fields mirror all message columns. `BizAiAgentRun` fields mirror all run columns; JSON columns remain `String` at the persistence boundary.

- [ ] **Step 5: Run the focused test and full compile**

Run from `springboot`: `mvn.cmd -Dtest=AiHistorySchemaContractTest test`

Expected: PASS.

Run from `springboot`: `mvn.cmd -DskipTests compile`

Expected: BUILD SUCCESS.

- [ ] **Step 6: Commit the schema slice**

```powershell
git add database/migrations/V20260729__ai_history_persistence.sql database/migrations/R20260729__ai_history_persistence.sql springboot/src/main/java/com/jiakao/ydt/entity/BizAiConversation.java springboot/src/main/java/com/jiakao/ydt/entity/BizAiMessage.java springboot/src/main/java/com/jiakao/ydt/entity/BizAiAgentRun.java springboot/src/main/java/com/jiakao/ydt/mapper/BizAiConversationMapper.java springboot/src/main/java/com/jiakao/ydt/mapper/BizAiMessageMapper.java springboot/src/main/java/com/jiakao/ydt/mapper/BizAiAgentRunMapper.java springboot/src/test/java/com/jiakao/ydt/ai/history/AiHistorySchemaContractTest.java
git commit -m "feat: add ai history persistence schema"
```

### Task 2: Implement Owner-Scoped Conversation Storage And Queries

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/ai/history/AiHistoryJsonCodec.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/ai/history/AiConversationStore.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/ai/history/AiConversationService.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/dto/aihistory/AiConversationSummary.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/dto/aihistory/AiConversationListResponse.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/dto/aihistory/AiMessageView.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/dto/aihistory/AiMessagePage.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/ai/history/AiConversationServiceTest.java`

- [ ] **Step 1: Write failing owner-scope, pagination, and delete tests**

Create mocked-mapper tests with these assertions:

```java
@Test
void listAlwaysScopesByCurrentUserAndRole() {
    when(conversationMapper.selectPage(any(), any())).thenReturn(new Page<>());
    service.list(user(7L, "STUDENT"), 1, 20);
    ArgumentCaptor<Wrapper<BizAiConversation>> query = ArgumentCaptor.forClass(Wrapper.class);
    verify(conversationMapper).selectPage(any(), query.capture());
    assertThat(query.getValue().getSqlSegment()).contains("user_id", "role_code", "update_time");
}

@Test
void messagePageUsesOwnerAndBeforeId() {
    when(conversationMapper.selectCount(any())).thenReturn(1L);
    when(messageMapper.selectList(any())).thenReturn(List.of());
    service.messages(user(7L, "STUDENT"), 31L, 99L, 50);
    ArgumentCaptor<Wrapper<BizAiMessage>> query = ArgumentCaptor.forClass(Wrapper.class);
    verify(messageMapper).selectList(query.capture());
    assertThat(query.getValue().getSqlSegment())
            .contains("conversation_id", "user_id", "role_code", "id");
}

@Test
void deleteDoesNotRevealOrDeleteAnotherOwnersConversation() {
    when(conversationMapper.selectCount(any())).thenReturn(0L);
    assertThatThrownBy(() -> service.delete(user(8L, "STUDENT"), 31L))
            .isInstanceOf(BusinessException.class)
            .hasMessage("会话不存在或无权操作");
    verify(store, never()).delete(any(), any());
}
```

- [ ] **Step 2: Run the tests and verify they fail**

Run from `springboot`: `mvn.cmd -Dtest=AiConversationServiceTest test`

Expected: FAIL because conversation services and DTOs are absent.

- [ ] **Step 3: Add bounded JSON encoding**

`AiHistoryJsonCodec` exposes these exact methods and limits:

```java
public String writeSources(Object value) { return write(value, 131_072, "AI 来源"); }
public String writeAgentRequest(Object value) { return write(value, 32_768, "Agent 请求"); }
public String writeAgentResult(Object value) { return write(value, 1_048_576, "Agent 结果"); }
public String writeToolTrace(Object value) { return write(value, 131_072, "Tool 轨迹"); }
public JsonNode readTree(String value, String label) {
    try {
        return value == null || value.isBlank() ? NullNode.getInstance() : objectMapper.readTree(value);
    } catch (JsonProcessingException error) {
        throw new BusinessException(label + "无法解析");
    }
}
private String write(Object value, int maxChars, String label) {
    try {
        String json = objectMapper.writeValueAsString(value);
        if (json.length() > maxChars) throw new BusinessException(label + "超过存储上限");
        return json;
    } catch (JsonProcessingException error) {
        throw new BusinessException(label + "序列化失败");
    }
}
```

- [ ] **Step 4: Implement DTOs and owner-scoped query methods**

Use immutable records:

```java
public record AiConversationSummary(
        Long id, String title, int messageCount,
        LocalDateTime lastMessageAt, LocalDateTime createTime, LocalDateTime updateTime) {}

public record AiConversationListResponse(
        List<AiConversationSummary> items, long total, int page, int pageSize) {}

public record AiMessageView(
        Long id, String role, String content, String model,
        JsonNode sources, LocalDateTime createTime) {}

public record AiMessagePage(
        List<AiMessageView> items, Long nextBeforeId, boolean hasMore) {}
```

`AiConversationService` must normalize role codes to uppercase, clamp list page size to `1..50`, clamp message page size to `1..100`, query `pageSize + 1` messages ordered by descending ID, reverse the returned page for display, and never query by conversation ID alone.

Map stored `USER`/`ASSISTANT` roles to lowercase `user`/`assistant` in `AiMessageView`. Map a null `sources_json` to an empty Jackson array so the frontend always receives `sources: []`.

- [ ] **Step 5: Implement short transactional writes and delete**

`AiConversationStore` owns the write methods:

```java
@Transactional
public BizAiConversation create(SecurityUser user) {
    BizAiConversation row = new BizAiConversation();
    row.setUserId(requireId(user));
    row.setRoleCode(requireRole(user));
    row.setTitle("新对话");
    row.setMessageCount(0);
    row.setCreateTime(LocalDateTime.now());
    row.setUpdateTime(row.getCreateTime());
    conversationMapper.insert(row);
    return row;
}

@Transactional
public void delete(SecurityUser user, Long conversationId) {
    LambdaQueryWrapper<BizAiConversation> owner = ownerConversation(user, conversationId);
    if (conversationMapper.selectCount(owner) != 1L) {
        throw new BusinessException("会话不存在或无权操作");
    }
    messageMapper.delete(new LambdaQueryWrapper<BizAiMessage>()
            .eq(BizAiMessage::getConversationId, conversationId)
            .eq(BizAiMessage::getUserId, user.getId())
            .eq(BizAiMessage::getRoleCode, normalizedRole(user)));
    conversationMapper.delete(ownerConversation(user, conversationId));
}
```

Keep `appendExchange(...)` package-visible for Task 3. It inserts USER then ASSISTANT, serializes sources through `AiHistoryJsonCodec`, and updates count/title/timestamps only after both inserts succeed.

Add this atomic metadata update to `BizAiConversationMapper` so concurrent tabs cannot lose `message_count` increments:

```java
@Update("""
        UPDATE biz_ai_conversation
        SET title = CASE WHEN message_count = 0 THEN #{title} ELSE title END,
            message_count = message_count + 2,
            last_message_at = #{completedAt},
            update_time = #{completedAt}
        WHERE id = #{id} AND user_id = #{userId} AND role_code = #{roleCode}
        """)
int appendCompletedExchange(
        @Param("id") Long id,
        @Param("userId") Long userId,
        @Param("roleCode") String roleCode,
        @Param("title") String title,
        @Param("completedAt") LocalDateTime completedAt);
```

Generate the first title by code point rather than UTF-16 index:

```java
private String titleFrom(String message) {
    String value = message == null ? "新对话" : message.replaceAll("[\\r\\n\\t]+", " ").trim();
    if (value.isEmpty()) return "新对话";
    int points = Math.min(40, value.codePointCount(0, value.length()));
    return value.substring(0, value.offsetByCodePoints(0, points));
}
```

- [ ] **Step 6: Run focused tests**

Run from `springboot`: `mvn.cmd -Dtest=AiConversationServiceTest test`

Expected: PASS, including owner predicates and transactional delete behavior.

- [ ] **Step 7: Commit the conversation storage slice**

```powershell
git add springboot/src/main/java/com/jiakao/ydt/ai/history springboot/src/main/java/com/jiakao/ydt/dto/aihistory springboot/src/test/java/com/jiakao/ydt/ai/history/AiConversationServiceTest.java
git commit -m "feat: add scoped ai conversation storage"
```

### Task 3: Route Authenticated Chat Through Server-Owned History

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/dto/AiChatRequest.java:9-14`
- Modify: `springboot/src/main/java/com/jiakao/ydt/dto/AiChatResponse.java:8-35`
- Create: `springboot/src/main/java/com/jiakao/ydt/ai/history/AiConversationChatService.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/controller/AiChatController.java:18-49`
- Test: `springboot/src/test/java/com/jiakao/ydt/ai/history/AiConversationChatServiceTest.java`
- Modify test: `springboot/src/test/java/com/jiakao/ydt/ai/AiControllerGuardTest.java`

- [ ] **Step 1: Write failing tests for trusted history, successful persistence, and provider failure**

```java
@Test
void authenticatedChatReplacesClientHistoryWithDatabaseHistory() {
    AiChatRequest request = request("当前问题", List.of(message("user", "伪造历史")));
    when(conversationService.historyForPrompt(user, 9L))
            .thenReturn(List.of(message("assistant", "数据库历史")));
    when(chatService.chat(same(user), any())).thenReturn(new AiChatResponse("回答", "model"));

    service.chat(user, request);

    ArgumentCaptor<AiChatRequest> trusted = ArgumentCaptor.forClass(AiChatRequest.class);
    verify(chatService).chat(same(user), trusted.capture());
    assertThat(trusted.getValue().getHistory()).extracting(AiMessage::getContent)
            .containsExactly("数据库历史");
}

@Test
void successfulReplyPersistsOneExchangeAndReturnsIds() {
    when(chatService.chat(any(), any())).thenReturn(new AiChatResponse("回答", "model"));
    when(store.appendExchange(any(), eq(9L), eq("问题"), any()))
            .thenReturn(new AiConversationStore.PersistedExchange(101L, 102L, "问题"));
    AiChatResponse response = service.chat(user, request("问题", List.of()));
    assertThat(response.getConversationId()).isEqualTo(9L);
    assertThat(response.getUserMessageId()).isEqualTo(101L);
    assertThat(response.getAssistantMessageId()).isEqualTo(102L);
}

@Test
void providerFailureDoesNotPersistAnExchange() {
    when(chatService.chat(any(), any())).thenThrow(new BusinessException("AI 暂不可用"));
    assertThatThrownBy(() -> service.chat(user, request("问题", List.of())))
            .hasMessage("AI 暂不可用");
    verify(store, never()).appendExchange(any(), any(), any(), any());
}
```

- [ ] **Step 2: Run the focused test and verify failure**

Run from `springboot`: `mvn.cmd -Dtest=AiConversationChatServiceTest,AiControllerGuardTest test`

Expected: FAIL because persistence fields and orchestration do not exist.

- [ ] **Step 3: Extend request and response without breaking old constructors**

Add `private Long conversationId;` to `AiChatRequest`.

Add these fields to `AiChatResponse`; Lombok `@Data` supplies accessors:

```java
private Long conversationId;
private Long userMessageId;
private Long assistantMessageId;
private String conversationTitle;
```

Do not remove or reorder existing constructors. Persistence orchestration sets the new fields after `OpenAiChatService` returns.

- [ ] **Step 4: Implement authenticated orchestration**

`AiConversationChatService.chat` must use this sequence:

```java
public AiChatResponse chat(SecurityUser user, AiChatRequest incoming) {
    Long conversationId = incoming.getConversationId();
    if (conversationId == null) conversationId = store.create(user).getId();
    AiChatRequest trusted = new AiChatRequest();
    trusted.setConversationId(conversationId);
    trusted.setMessage(incoming.getMessage());
    trusted.setSubject(incoming.getSubject());
    trusted.setHistory(conversationService.historyForPrompt(user, conversationId));
    AiChatResponse response = chatService.chat(user, trusted);
    var saved = store.appendExchange(user, conversationId, incoming.getMessage(), response);
    response.setConversationId(conversationId);
    response.setUserMessageId(saved.userMessageId());
    response.setAssistantMessageId(saved.assistantMessageId());
    response.setConversationTitle(saved.title());
    return response;
}
```

`historyForPrompt` returns only completed USER/ASSISTANT rows from the current owner and role, ordered oldest-to-newest, with a maximum of 50 rows. Existing `OpenAiChatService` still applies the final six-message and character budget.

- [ ] **Step 5: Update the controller while preserving guest behavior and test constructors**

Production constructor injects `OpenAiChatService`, `AiConversationChatService`, and `AiRequestGuard`. In `chat(...)`, run the guard first, then:

```java
AiChatResponse response = user == null
        ? openAiChatService.chat(null, req)
        : conversationChatService.chat(user, req);
return R.ok(response);
```

Keep both existing direct-test signatures: `AiChatController(OpenAiChatService)` and `AiChatController(OpenAiChatService, AiRequestGuard)`. They set `conversationChatService` to `null`, while the single `@Autowired` three-argument constructor always receives persistence orchestration in production. The controller fallback to `OpenAiChatService` is allowed only when that field is null in a direct unit test.

- [ ] **Step 6: Run focused and existing chat tests**

Run from `springboot`: `mvn.cmd -Dtest=AiConversationChatServiceTest,AiControllerGuardTest,OpenAiChatServiceRagTest,OpenAiChatServiceSpringConstructionTest test`

Expected: PASS. Existing RAG, role context, retry, interruption, and prompt-budget tests remain green.

- [ ] **Step 7: Commit authenticated chat persistence**

```powershell
git add springboot/src/main/java/com/jiakao/ydt/dto/AiChatRequest.java springboot/src/main/java/com/jiakao/ydt/dto/AiChatResponse.java springboot/src/main/java/com/jiakao/ydt/ai/history/AiConversationChatService.java springboot/src/main/java/com/jiakao/ydt/controller/AiChatController.java springboot/src/test/java/com/jiakao/ydt/ai/history/AiConversationChatServiceTest.java springboot/src/test/java/com/jiakao/ydt/ai/AiControllerGuardTest.java
git commit -m "feat: persist authenticated ai conversations"
```

### Task 4: Expose Conversation History APIs

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/controller/AiConversationController.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/ai/history/AiConversationControllerTest.java`

- [ ] **Step 1: Write failing controller tests**

Test that all methods obtain `SecurityUtils.requireUser()`, delegate the exact user, and never accept `userId` or `roleCode` parameters:

```java
@Test
void listsOnlyTheAuthenticatedUsersConversations() {
    SecurityUser user = authenticate(7L, "STUDENT");
    when(service.list(user, 1, 20)).thenReturn(new AiConversationListResponse(List.of(), 0, 1, 20));
    R<AiConversationListResponse> result = controller.list(1, 20);
    assertThat(result.getCode()).isZero();
    verify(service).list(user, 1, 20);
}

@Test
void deleteDelegatesTheAuthenticatedOwner() {
    SecurityUser user = authenticate(7L, "STUDENT");
    controller.delete(33L);
    verify(service).delete(user, 33L);
}
```

- [ ] **Step 2: Run and verify failure**

Run from `springboot`: `mvn.cmd -Dtest=AiConversationControllerTest test`

Expected: FAIL because the controller is absent.

- [ ] **Step 3: Implement the authenticated endpoints**

```java
@RestController
@RequestMapping("/ai/conversations")
public class AiConversationController {
    private final AiConversationService service;

    public AiConversationController(AiConversationService service) { this.service = service; }

    @PostMapping
    public R<AiConversationSummary> create() {
        return R.ok(service.create(SecurityUtils.requireUser()));
    }

    @GetMapping
    public R<AiConversationListResponse> list(
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int pageSize) {
        return R.ok(service.list(SecurityUtils.requireUser(), page, pageSize));
    }

    @GetMapping("/{id}/messages")
    public R<AiMessagePage> messages(
            @PathVariable Long id,
            @RequestParam(required = false) Long beforeId,
            @RequestParam(defaultValue = "50") int pageSize) {
        return R.ok(service.messages(SecurityUtils.requireUser(), id, beforeId, pageSize));
    }

    @DeleteMapping("/{id}")
    public R<Void> delete(@PathVariable Long id) {
        service.delete(SecurityUtils.requireUser(), id);
        return R.ok();
    }
}
```

No SecurityConfig permit rule is added; all four routes remain authenticated by `.anyRequest().authenticated()`.

- [ ] **Step 4: Run tests and commit**

Run from `springboot`: `mvn.cmd -Dtest=AiConversationControllerTest,AiControllerGuardTest test`

Expected: PASS.

```powershell
git add springboot/src/main/java/com/jiakao/ydt/controller/AiConversationController.java springboot/src/test/java/com/jiakao/ydt/ai/history/AiConversationControllerTest.java
git commit -m "feat: expose ai conversation history api"
```

### Task 5: Implement The Agent Run Lifecycle And History APIs

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/ai/history/AiAgentRunService.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/controller/AiAgentRunController.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/dto/aihistory/AiAgentRunSummary.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/dto/aihistory/AiAgentRunListResponse.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/dto/aihistory/AiAgentRunDetail.java`
- Create: `springboot/src/main/java/com/jiakao/ydt/dto/aihistory/AiAgentToolTrace.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/ai/history/AiAgentRunServiceTest.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/ai/history/AiAgentRunControllerTest.java`

- [ ] **Step 1: Write failing lifecycle and role-isolation tests**

```java
@Test
void studentCanOnlyStartAndReadStudentDrivingRuns() {
    SecurityUser student = user(7L, "STUDENT");
    assertThat(service.start(student, "STUDENT_DRIVING", "科目一练习", Map.of("subject", 1), 15_000L))
            .isPositive();
    assertThatThrownBy(() -> service.list(student, "ADMIN_GOVERNANCE", 1, 20))
            .isInstanceOf(BusinessException.class)
            .hasMessage("当前角色无权访问该 Agent 类型");
}

@Test
void staleRunningRowsBecomeFailedInterruptedRuns() {
    when(mapper.update(any(), any())).thenReturn(1);
    service.list(user(7L, "STUDENT"), "STUDENT_DRIVING", 1, 20);
    ArgumentCaptor<Wrapper<BizAiAgentRun>> update = ArgumentCaptor.forClass(Wrapper.class);
    verify(mapper).update(any(), update.capture());
    assertThat(update.getValue().getSqlSegment()).contains("status", "expires_at", "user_id", "role_code");
}

@Test
void damagedResultJsonReturnsAControlledBusinessError() {
    BizAiAgentRun row = completedRun("{not-json");
    when(mapper.selectOne(any())).thenReturn(row);
    assertThatThrownBy(() -> service.detail(user(7L, "STUDENT"), row.getId()))
            .isInstanceOf(BusinessException.class)
            .hasMessage("Agent 历史记录无法解析");
}
```

- [ ] **Step 2: Run and verify failure**

Run from `springboot`: `mvn.cmd -Dtest=AiAgentRunServiceTest,AiAgentRunControllerTest test`

Expected: FAIL because Agent run services and DTOs are absent.

- [ ] **Step 3: Add immutable public DTOs**

```java
public record AiAgentRunSummary(
        Long id, String agentType, String title, String status, boolean degraded,
        String summary, LocalDateTime startedAt, LocalDateTime completedAt, long durationMs) {}

public record AiAgentRunListResponse(
        List<AiAgentRunSummary> items, long total, int page, int pageSize) {}

public record AiAgentToolTrace(String tool, String status, String error) {}

public record AiAgentRunDetail(
        Long id, String agentType, String title, String status, boolean degraded,
        JsonNode request, JsonNode result, List<AiAgentToolTrace> toolTrace,
        String summary, String errorType, String errorMessage,
        LocalDateTime startedAt, LocalDateTime completedAt, long durationMs) {}
```

- [ ] **Step 4: Implement lifecycle methods with conditional completion**

The service API is:

```java
long start(SecurityUser user, String agentType, String title, Object request, long maxExecutionMillis);
void complete(SecurityUser user, long runId, Object result, List<AiAgentToolTrace> trace,
              boolean degraded, String summary);
void fail(SecurityUser user, long runId, RuntimeException error, List<AiAgentToolTrace> trace);
AiAgentRunListResponse list(SecurityUser user, String agentType, int page, int pageSize);
AiAgentRunDetail detail(SecurityUser user, Long runId);
```

At start, set `expiresAt = now + max(maxExecutionMillis, 1) + 60_000ms`. Completion updates only a row matching `id + user_id + role_code + status=RUNNING`. `complete` chooses `DEGRADED` when the flag is true, otherwise `SUCCEEDED`. `fail` stores only the exception simple class name and a whitespace-normalized message truncated to 512 characters.

Allowed Agent types are exact:

```java
private static final Map<String, String> ROLE_AGENT = Map.of(
        "STUDENT", "STUDENT_DRIVING",
        "COACH", "COACH_TEACHING",
        "SCHOOL", "SCHOOL_OPERATION",
        "ADMIN", "ADMIN_GOVERNANCE");
```

This plan exposes only `STUDENT_DRIVING`; the other constants reserve the shared persistence contract for the next subproject.

- [ ] **Step 5: Implement authenticated history endpoints**

`GET /api/ai/agent-runs?agentType=STUDENT_DRIVING&page=1&pageSize=20` delegates to `list`. `GET /api/ai/agent-runs/{id}` delegates to `detail`. Neither endpoint accepts identity fields. They remain protected by the default authenticated SecurityConfig rule.

- [ ] **Step 6: Run tests and commit**

Run from `springboot`: `mvn.cmd -Dtest=AiAgentRunServiceTest,AiAgentRunControllerTest test`

Expected: PASS.

```powershell
git add springboot/src/main/java/com/jiakao/ydt/ai/history/AiAgentRunService.java springboot/src/main/java/com/jiakao/ydt/controller/AiAgentRunController.java springboot/src/main/java/com/jiakao/ydt/dto/aihistory springboot/src/test/java/com/jiakao/ydt/ai/history/AiAgentRunServiceTest.java springboot/src/test/java/com/jiakao/ydt/ai/history/AiAgentRunControllerTest.java
git commit -m "feat: add scoped agent run history"
```

### Task 6: Record The Existing Student Driving Agent

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/model/DrivingAgentResponse.java:16-87`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/service/DrivingAdviceAgentService.java:45-135`
- Modify test: `springboot/src/test/java/com/jiakao/ydt/agent/service/DrivingAdviceAgentServiceTest.java`
- Modify test: `springboot/src/test/java/com/jiakao/ydt/agent/DrivingAgentControllerTest.java`

- [ ] **Step 1: Add failing success, degraded, and failure recording tests**

```java
@Test
void successfulAdviceReturnsAndCompletesItsRunId() {
    when(runService.start(any(), eq("STUDENT_DRIVING"), any(), any(), anyLong())).thenReturn(91L);
    DrivingAgentResponse response = service.advise(student(501L), request());
    assertThat(response.getRunId()).isEqualTo(91L);
    verify(runService).complete(any(), eq(91L), same(response), any(), eq(response.isDegraded()), any());
}

@Test
void unhandledWorkflowFailureMarksTheRunFailedAndRethrows() {
    when(runService.start(any(), any(), any(), any(), anyLong())).thenReturn(92L);
    when(planner.plan(any())).thenThrow(new BusinessException("计划失败"));
    assertThatThrownBy(() -> service.advise(student(501L), request())).hasMessage("计划失败");
    verify(runService).fail(any(), eq(92L), any(BusinessException.class), any());
}
```

- [ ] **Step 2: Run and verify failure**

Run from `springboot`: `mvn.cmd -Dtest=DrivingAdviceAgentServiceTest,DrivingAgentControllerTest test`

Expected: FAIL because `runId` and run lifecycle integration are absent.

- [ ] **Step 3: Add `runId` without changing existing response construction**

Add `private Long runId;` and this method to `DrivingAgentResponse`:

```java
public DrivingAgentResponse attachRunId(Long runId) {
    this.runId = runId;
    return this;
}
```

- [ ] **Step 4: Wrap the normalized workflow in the run lifecycle**

After validation and `normalize(request)`, start the run with title `科目一练习建议` or `科目四练习建议`. Move the current lines 79-134 into `executeAdvice(user, normalized)`. The public method becomes:

```java
DrivingAgentRequest normalized = normalize(request);
long runId = runService.start(user, "STUDENT_DRIVING", subjectLabel(normalized.subject()) + "练习建议",
        normalized, properties.getMaxExecutionMillis());
try {
    DrivingAgentResponse response = executeAdvice(user, normalized).attachRunId(runId);
    List<AiAgentToolTrace> trace = response.getSteps().stream()
            .map(step -> new AiAgentToolTrace(step.getTool(), step.getStatus().name(), step.getError()))
            .toList();
    runService.complete(user, runId, response, trace, response.isDegraded(),
            subjectLabel(normalized.subject()) + "：" + summarize(response.getAdvice()));
    return response;
} catch (RuntimeException error) {
    runService.fail(user, runId, error, List.of());
    throw error;
}
```

The extracted method retains the existing bounded Planner/Executor/Replanner behavior exactly:

```java
private DrivingAgentResponse executeAdvice(SecurityUser user, DrivingAgentRequest normalized) {
    DrivingAgentPlan plan = planner.plan(normalized);
    DrivingAgentToolContext context = new DrivingAgentToolContext(user, normalized, Map.of());
    DrivingAgentExecutor.ExecutionResult execution = executor.execute(plan, context);
    List<DrivingAgentStep> allSteps = new ArrayList<>(execution.steps());
    Map<String, Object> outputs = new LinkedHashMap<>(execution.outputs());
    int replanningRounds = 0;
    int maxReplans = Math.max(0, properties.getMaxReplans());
    while (replanningRounds < maxReplans) {
        Optional<DrivingAgentPlan> nextPlan = replanner.replan(plan, execution);
        if (nextPlan.isEmpty()) break;
        replanningRounds++;
        plan = nextPlan.get();
        execution = executor.execute(plan, context);
        allSteps.addAll(execution.steps());
        outputs.putAll(execution.outputs());
    }

    MockExamStatsTool.Stats stats = as(outputs.get(MockExamStatsTool.NAME), MockExamStatsTool.Stats.class);
    WrongBookTool.Result wrongBook = as(outputs.get(WrongBookTool.NAME), WrongBookTool.Result.class);
    DrivingKnowledgeTool.Result knowledge = as(outputs.get(DrivingKnowledgeTool.NAME), DrivingKnowledgeTool.Result.class);
    StudentProfileTool.Result profile = as(outputs.get(StudentProfileTool.NAME), StudentProfileTool.Result.class);
    RagContextAssembler.RagContext ragContext = knowledge == null
            ? RagContextAssembler.RagContext.empty(normalized.subject())
            : ragContextAssembler.assembleFromItems(normalized.subject(), knowledge.items());
    List<AiSource> sources = ragContext.sources();
    String advice = fallbackAdvice(normalized.subject(), stats, wrongBook);
    boolean noExamHistory = stats == null || !stats.hasHistory();
    boolean modelDegraded = noExamHistory;
    if (!noExamHistory) {
        try {
            AiChatResponse modelResponse = chatService.chatWithRagContext(user,
                    chatRequest(normalized, stats, wrongBook, knowledge, profile), ragContext);
            if (modelResponse != null && modelResponse.getReply() != null
                    && !modelResponse.getReply().isBlank()) {
                advice = modelResponse.getReply().trim();
            } else {
                modelDegraded = true;
            }
        } catch (RuntimeException error) {
            log.warn("driving_agent model_advice outcome=degraded errorType={}",
                    error.getClass().getSimpleName());
            modelDegraded = true;
        }
    }
    boolean dataDegraded = execution.failedTools() != null && !execution.failedTools().isEmpty();
    String knowledgeStatus = knowledge == null ? "NOT_EXECUTED" : knowledge.status();
    boolean knowledgeDegraded = knowledge != null && !knowledge.available();
    return new DrivingAgentResponse(normalized.subject(), advice,
            modelDegraded || dataDegraded || knowledgeDegraded,
            stats == null || !stats.hasHistory(), stats, wrongBook, sources, allSteps,
            replanningRounds, knowledgeStatus);
}
```

Add `AiAgentRunService` as the seventh argument of the single `@Autowired` constructor. Update `DrivingAdviceAgentServiceTest.setUp()` to create `runService = mock(AiAgentRunService.class)`, pass it as the seventh argument, and default `when(runService.start(any(), any(), any(), any(), anyLong())).thenReturn(90L)`. Add this exact helper to the service:

```java
private String summarize(String advice) {
    String value = advice == null ? "无可用建议" : advice.replaceAll("[\\r\\n\\t]+", " ").trim();
    return value.length() <= 160 ? value : value.substring(0, 160);
}
```

- [ ] **Step 5: Run existing workflow tests and commit**

Run from `springboot`: `mvn.cmd -Dtest=DrivingAdviceAgentServiceTest,DrivingAgentControllerTest,DrivingAgentWorkflowTest test`

Expected: PASS, including existing evidence/source consistency and degraded-baseline behavior.

```powershell
git add springboot/src/main/java/com/jiakao/ydt/agent/model/DrivingAgentResponse.java springboot/src/main/java/com/jiakao/ydt/agent/service/DrivingAdviceAgentService.java springboot/src/test/java/com/jiakao/ydt/agent/service/DrivingAdviceAgentServiceTest.java springboot/src/test/java/com/jiakao/ydt/agent/DrivingAgentControllerTest.java
git commit -m "feat: record student driving agent runs"
```

### Task 7: Add Frontend Tests And Bounded Guest Storage

**Files:**
- Modify: `vue/package.json`
- Modify: `vue/package-lock.json`
- Modify: `vue/vite.config.js`
- Create: `vue/src/features/ai/guestChatStorage.js`
- Test: `vue/src/features/ai/guestChatStorage.test.js`

- [ ] **Step 1: Install the test runtime and add the test script**

Run from `vue`: `npm.cmd install --save-dev vitest@2.1.9 @vue/test-utils@2.4.6 jsdom@25.0.1`

Add script: `"test": "vitest run"`.

Add this top-level Vite config field without changing build chunk configuration:

```js
test: {
  environment: 'jsdom',
  globals: true,
  clearMocks: true,
},
```

- [ ] **Step 2: Write failing guest storage tests**

```js
import { clearGuestChat, loadGuestChat, saveGuestChat } from './guestChatStorage'

describe('guestChatStorage', () => {
  beforeEach(() => localStorage.clear())

  it('restores a valid versioned conversation', () => {
    saveGuestChat([{ id: 1, role: 'user', content: '科目一怎么复习？' }])
    expect(loadGuestChat()).toHaveLength(1)
  })

  it('keeps only the newest 50 messages and 64000 characters', () => {
    const rows = Array.from({ length: 60 }, (_, id) => ({ id, role: 'user', content: '题'.repeat(2000) }))
    saveGuestChat(rows)
    const restored = loadGuestChat()
    expect(restored.length).toBeLessThanOrEqual(50)
    expect(restored.reduce((sum, row) => sum + row.content.length, 0)).toBeLessThanOrEqual(64000)
    expect(restored.at(-1).id).toBe(59)
  })

  it('removes damaged or unknown-version data', () => {
    localStorage.setItem('ydt.ai.guest.v1', '{bad')
    expect(loadGuestChat()).toEqual([])
    expect(localStorage.getItem('ydt.ai.guest.v1')).toBeNull()
  })

  it('clears the guest key', () => {
    saveGuestChat([{ id: 1, role: 'user', content: '问题' }])
    clearGuestChat()
    expect(loadGuestChat()).toEqual([])
  })
})
```

- [ ] **Step 3: Run and verify failure**

Run from `vue`: `npm.cmd test -- guestChatStorage.test.js`

Expected: FAIL because the storage module is absent.

- [ ] **Step 4: Implement the versioned bounded storage module**

```js
const KEY = 'ydt.ai.guest.v1'
const VERSION = 1
const MAX_MESSAGES = 50
const MAX_CHARS = 64000

function valid(row) {
  return row && ['user', 'assistant'].includes(row.role) && typeof row.content === 'string'
}

function bounded(messages) {
  const rows = messages.filter(valid).slice(-MAX_MESSAGES)
  let used = 0
  const kept = []
  for (let index = rows.length - 1; index >= 0; index -= 1) {
    const row = rows[index]
    if (used + row.content.length > MAX_CHARS) continue
    kept.unshift(row)
    used += row.content.length
  }
  return kept
}

export function loadGuestChat() {
  try {
    const parsed = JSON.parse(localStorage.getItem(KEY) || 'null')
    if (!parsed || parsed.version !== VERSION || !Array.isArray(parsed.messages)) throw new Error('invalid')
    return bounded(parsed.messages)
  } catch {
    localStorage.removeItem(KEY)
    return []
  }
}

export function saveGuestChat(messages) {
  localStorage.setItem(KEY, JSON.stringify({ version: VERSION, messages: bounded(messages), updatedAt: new Date().toISOString() }))
}

export function clearGuestChat() {
  localStorage.removeItem(KEY)
}
```

- [ ] **Step 5: Run tests and commit**

Run from `vue`: `npm.cmd test -- guestChatStorage.test.js`

Expected: PASS.

```powershell
git add vue/package.json vue/package-lock.json vue/vite.config.js vue/src/features/ai/guestChatStorage.js vue/src/features/ai/guestChatStorage.test.js
git commit -m "test: add bounded guest ai history"
```

### Task 8: Build The Multi-Conversation Chat UI And Extract It From HomePage

**Files:**
- Modify: `vue/src/api/ai.js`
- Create: `vue/src/features/ai/useAiChatSession.js`
- Test: `vue/src/features/ai/useAiChatSession.test.js`
- Create: `vue/src/components/ai/AiConversationList.vue`
- Create: `vue/src/components/ai/AiChatPanel.vue`
- Modify: `vue/src/views/HomePage.vue:121-179,367-415,446-449,486-490,598-603,699-743`

- [ ] **Step 1: Add the API functions**

```js
export function createAiConversation() { return request.post('/ai/conversations') }
export function aiConversations(params = {}) { return request.get('/ai/conversations', { params }) }
export function aiConversationMessages(id, params = {}) {
  return request.get(`/ai/conversations/${id}/messages`, { params })
}
export function deleteAiConversation(id) { return request.delete(`/ai/conversations/${id}`) }
```

- [ ] **Step 2: Write failing identity and server-history session tests**

Mock `@/api/ai` and the guest storage module. Assert these behaviors:

```js
it('loads server conversations for an authenticated identity', async () => {
  api.aiConversations.mockResolvedValue({ items: [{ id: 9, title: '科目一' }], total: 1 })
  api.aiConversationMessages.mockResolvedValue({ items: [{ id: 1, role: 'user', content: '问题' }] })
  const session = useAiChatSession({ token: ref('jwt'), roleCode: ref('STUDENT') })
  await session.resetForIdentity()
  expect(api.aiConversations).toHaveBeenCalled()
  expect(session.activeConversationId.value).toBe(9)
})

it('sends no client history for authenticated chat', async () => {
  const session = authenticatedSession()
  await session.send('当前问题')
  expect(api.aiChat).toHaveBeenCalledWith({ conversationId: 9, message: '当前问题' })
})

it('uses and persists local history only for guests', async () => {
  const session = useAiChatSession({ token: ref(''), roleCode: ref('') })
  await session.resetForIdentity()
  await session.send('游客问题')
  expect(api.aiChat.mock.calls[0][0].history).toBeDefined()
  expect(storage.saveGuestChat).toHaveBeenCalled()
})
```

- [ ] **Step 3: Run and verify failure**

Run from `vue`: `npm.cmd test -- useAiChatSession.test.js`

Expected: FAIL because the session module is absent.

- [ ] **Step 4: Implement identity-aware state**

`useAiChatSession` owns independent refs for `conversationsLoading`, `messagesLoading`, `sending`, and `errorMessage`. Its public API is:

```js
return {
  conversations, messages, activeConversationId, hasEarlierMessages,
  conversationsLoading, messagesLoading, sending, errorMessage,
  resetForIdentity, newConversation, selectConversation,
  loadEarlierMessages, send, removeConversation, clearGuest,
}
```

For authenticated sends, optimistically append the current user message, call `aiChat({ conversationId, message })`, replace the temporary ID with `userMessageId`, append the assistant response, and refresh the conversation summary. Do not send `history`. For guests, send the latest six USER/ASSISTANT messages captured before appending the current question, then save both new messages through `saveGuestChat`.

`resetForIdentity` first empties all refs. Authenticated identities load the latest server conversation; guests call only `loadGuestChat`. A monotonically increasing reset token discards late responses from the previous identity.

- [ ] **Step 5: Create the conversation list and chat panel**

`AiConversationList` emits `create`, `select`, and `delete`; it renders titles, timestamps, an icon-only delete button with tooltip, and a load/empty state. `AiChatPanel` receives `roleLabel`, `description`, and `prompts`, calls the session composable, and watches this exact identity key:

```js
watch(
  () => `${store.token || 'guest'}:${store.user?.roleCode || 'GUEST'}`,
  () => session.resetForIdentity(),
  { immediate: true },
)
```

Desktop layout uses `minmax(220px, 280px) minmax(0, 1fr)` for authenticated users. Under 900px the conversation list opens in an Element Plus drawer. Guest mode keeps the existing prompt list and clear button but shows no server conversation controls. Keep the message viewport at 460px desktop and 360px mobile.

- [ ] **Step 6: Replace the inline HomePage chat**

Replace lines 121-179 with:

```vue
<section id="ai" class="section reveal">
  <AiChatPanel
    :role-label="aiRoleLabel"
    :description="aiDescription"
    :prompts="aiPrompts"
  />
</section>
```

Import `AiChatPanel`, then remove `aiMessages`, `aiInput`, `aiLoading`, `aiScrollRef`, `sendAi`, `clearAi`, `onAiKeydown`, logout chat clearing, and the direct `aiChat` import. Move only the `.ai-*` styles needed by the new component into its scoped style block; HomePage retains section/reveal styling.

- [ ] **Step 7: Run frontend tests and build**

Run from `vue`: `npm.cmd test -- guestChatStorage.test.js useAiChatSession.test.js`

Expected: PASS.

Run from `vue`: `npm.cmd run build`

Expected: build succeeds. The existing >500 KiB warnings may remain until the separate bundle plan; do not raise `chunkSizeWarningLimit`.

- [ ] **Step 8: Commit the chat UI slice**

```powershell
git add vue/src/api/ai.js vue/src/features/ai/useAiChatSession.js vue/src/features/ai/useAiChatSession.test.js vue/src/components/ai/AiConversationList.vue vue/src/components/ai/AiChatPanel.vue vue/src/views/HomePage.vue
git commit -m "feat: restore multi-conversation ai chat"
```

### Task 9: Add Student Agent History To The Existing Panel

**Files:**
- Modify: `vue/src/api/ai.js`
- Create: `vue/src/components/ai/AgentRunHistory.vue`
- Test: `vue/src/components/ai/AgentRunHistory.test.js`
- Modify: `vue/src/components/DrivingAgentPanel.vue:1-219`

- [ ] **Step 1: Add Agent history API functions**

```js
export function aiAgentRuns(params) { return request.get('/ai/agent-runs', { params }) }
export function aiAgentRun(id) { return request.get(`/ai/agent-runs/${id}`) }
```

- [ ] **Step 2: Write the failing history component test**

```js
it('loads student runs and emits the selected structured result', async () => {
  api.aiAgentRuns.mockResolvedValue({ items: [{ id: 91, title: '科目一练习建议', status: 'SUCCEEDED' }] })
  api.aiAgentRun.mockResolvedValue({ id: 91, result: { subject: 1, advice: '每天练习 30 题' } })
  const wrapper = mount(AgentRunHistory, { props: { agentType: 'STUDENT_DRIVING' } })
  await flushPromises()
  await wrapper.get('[data-run-id="91"]').trigger('click')
  await flushPromises()
  expect(wrapper.emitted('select')[0][0].advice).toContain('30 题')
})
```

- [ ] **Step 3: Run and verify failure**

Run from `vue`: `npm.cmd test -- AgentRunHistory.test.js`

Expected: FAIL because the component is absent.

- [ ] **Step 4: Implement reusable history UI**

`AgentRunHistory` accepts `agentType` and `refreshKey`. It loads page 1 with size 20, displays title/status/summary/time, emits `select` with `detail.result`, and provides load, empty, failure retry, and pagination states. Status labels are exact: `SUCCEEDED=已完成`, `DEGRADED=已降级`, `FAILED=失败`, `RUNNING=执行中`.

- [ ] **Step 5: Wire the student panel**

Add `const historyRefreshKey = ref(0)`. After successful `drivingAgentAdvice`, increment it. Place the history component above the form:

```vue
<AgentRunHistory
  agent-type="STUDENT_DRIVING"
  :refresh-key="historyRefreshKey"
  @select="result = $event"
/>
```

When a failed record is selected, retain the form and show its error status without fabricating a result. Clicking retry runs the current form and creates a new run.

- [ ] **Step 6: Run tests, build, and commit**

Run from `vue`: `npm.cmd test`

Expected: all frontend unit tests PASS.

Run from `vue`: `npm.cmd run build`

Expected: build succeeds.

```powershell
git add vue/src/api/ai.js vue/src/components/ai/AgentRunHistory.vue vue/src/components/ai/AgentRunHistory.test.js vue/src/components/DrivingAgentPanel.vue
git commit -m "feat: restore student agent history"
```

### Task 10: Run Full Verification And Real Persistence Acceptance

**Files:**
- Create: `docs/superpowers/reports/2026-07-29-ai-history-persistence-acceptance.md`

- [ ] **Step 1: Run all backend tests and package**

Run from `springboot`: `mvn.cmd test`

Expected: BUILD SUCCESS and all existing plus new tests pass.

Run from `springboot`: `mvn.cmd -DskipTests package`

Expected: BUILD SUCCESS and `target/jiakao-ydt-server-1.0.0.jar` exists.

- [ ] **Step 2: Run all frontend tests and build**

Run from `vue`: `npm.cmd test`

Expected: all Vitest suites pass.

Run from `vue`: `npm.cmd run build`

Expected: build succeeds. Record current chunk sizes, but leave the approved 350/500 KiB performance target to the third subproject.

- [ ] **Step 3: Apply and verify the real MySQL migration**

Apply `database/migrations/V20260729__ai_history_persistence.sql` using the same MySQL connection configured for the running Spring Boot instance. Execute these verification queries and record their output:

```sql
SHOW INDEX FROM biz_ai_conversation WHERE Key_name = 'idx_ai_conversation_owner_recent';
SHOW INDEX FROM biz_ai_message WHERE Key_name = 'idx_ai_message_owner_page';
SHOW INDEX FROM biz_ai_agent_run WHERE Key_name IN ('idx_ai_agent_run_owner_recent', 'idx_ai_agent_run_stale');
SELECT COUNT(*) FROM biz_ai_conversation;
SELECT COUNT(*) FROM biz_ai_message;
SELECT COUNT(*) FROM biz_ai_agent_run;
```

Expected: one conversation index, one message index, two Agent indexes, and numeric row counts.

- [ ] **Step 4: Run browser acceptance at desktop and mobile sizes**

Using the project Playwright CLI workflow, verify at `1440x900` and `390x844`:

1. Guest sends two messages, reloads, sees both, clears, reloads, sees none.
2. Student logs in, creates two conversations, switches between them, reloads, and sees the last conversation.
3. Student deletes one conversation and cannot recover it by direct API call.
4. Student generates a driving suggestion, reloads `/app/my-driving`, selects history, and sees advice, sources, and Tool trace.
5. Logout shows only the pre-existing guest key, never the student's messages.
6. Browser console contains zero errors.

- [ ] **Step 5: Verify restart and cross-identity isolation**

Restart Spring Boot without changing MySQL. Re-run conversation and Agent detail queries with the original student token; both records must remain. Use a second authenticated user token to request the first user's IDs; responses must be the uniform not-found/unauthorized business result and reveal no title, message, summary, or JSON.

- [ ] **Step 6: Check diffs and write the acceptance report**

Run: `git diff --check`

Expected: no output.

The report must record exact test counts, build result, migration index output, restart evidence, cross-user result, desktop/mobile browser checks, console result, and remaining >500 KiB chunks assigned to the later bundle plan. Do not claim the coach/school/admin Agent workflows or final bundle target complete.

- [ ] **Step 7: Commit verification evidence**

```powershell
git add docs/superpowers/reports/2026-07-29-ai-history-persistence-acceptance.md
git commit -m "docs: verify ai history persistence"
```

---

## Plan Completion Checklist

- Authenticated chat history comes only from owner-scoped MySQL rows.
- Guest history never reaches the persistence mappers.
- Role changes hide prior-role records.
- Successful chat writes exactly USER and ASSISTANT messages after model success.
- Student Agent writes recoverable success, degraded, and failure runs.
- Conversation and Agent list endpoints are bounded and paginated.
- HomePage no longer owns chat message state.
- Frontend unit, backend full, build, real MySQL restart, cross-user, desktop, and mobile checks are all recorded.

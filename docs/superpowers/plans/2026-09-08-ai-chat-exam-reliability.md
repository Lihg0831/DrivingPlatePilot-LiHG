# AI 对话与学员考试可靠性 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 修复游客/登录用户普通 AI 流式对话的完成、断流、重试和持久化状态，并确保学员科目一、科目四答题和学员 Agent 超时降级可用。

**Architecture:** 后端使用 `AiChatStreamResult` 区分模型内容是否完整，每个逻辑用户轮次携带一个客户端生成的 `turnId`；`complete` 先于登录消息保存发送，不完整内容以 `partial` 事件返回，前端保留文本并允许复用同一 `turnId` 重试。浏览器在收到内容终止事件后立即解除发送锁，同时继续接收迟到的持久化状态。学生考试继续走专用接口，统一科目校验和业务错误；学员 Agent 的所有 Tool 和模型调用共享一个服务端 deadline，模型超时使用确定性建议。

**Tech Stack:** Spring Boot 3.2 MVC, Java 17 `HttpClient`, `SseEmitter`, MyBatis-Plus, Vue 3, browser `ReadableStream`, Vitest, JUnit 5/Mockito.

---

## Scope and Working-Tree Rules

本计划只覆盖普通 AI 对话、学员模拟考试和学员 Agent。教练/驾校/管理员角色 Agent 由 `2026-09-08-role-agent-business-analysis.md` 覆盖，首页评价轮播由 `2026-09-08-home-review-carousel.md` 覆盖。

工作区已有大量用户和前序生成的未提交改动。执行时只编辑本计划 File Map 中的文件，不使用 `git reset`、`git checkout` 或递归删除，不清理 `vue/dist`、`node_modules`、测试产物或其他无关文件。每次提交只使用明确的目标路径。

Maven 没有 wrapper，后端命令统一使用 `C:\apache-maven-3.9.15\bin\mvn.cmd`；前端命令从 `vue` 目录运行。

## File Map

- Create: `springboot/src/main/java/com/jiakao/ydt/dto/AiChatStreamResult.java` - 表示回答内容和完成信号。
- Modify: `springboot/src/main/java/com/jiakao/ydt/dto/AiChatRequest.java` - 增加必填的逻辑轮次 `turnId`。
- Modify: `springboot/src/main/java/com/jiakao/ydt/dto/AiChatResponse.java` - 返回 `turnId` 和 `retryable` 状态。
- Modify: `springboot/src/main/java/com/jiakao/ydt/service/OpenAiChatService.java` - 支持 `finish_reason`、`[DONE]`、部分断流和受 deadline 限制的可信事实模型调用。
- Modify: `springboot/src/main/java/com/jiakao/ydt/ai/history/AiConversationChatService.java` - 登录流在内容完成回调后再保存，并保留未完成不保存语义。
- Modify: `springboot/src/main/java/com/jiakao/ydt/controller/AiChatController.java` - 发送 `complete`、`partial`、`persisted`、`persist_error`，并区分客户端断开和保存失败。
- Modify: `springboot/src/main/java/com/jiakao/ydt/ai/history/AiConversationStore.java` - 使用请求携带的逻辑 `turnId` 作为本轮关联标识，避免同一请求重试重复写入。
- Modify: `springboot/src/main/java/com/jiakao/ydt/mapper/BizAiConversationMapper.java` - 在保存交换前提供带所有者条件的行锁查询，避免并发重试产生两组消息。
- Create: `database/migrations/V20260908__ai_message_turn_idempotency.sql` - 为逻辑轮次和消息角色增加唯一约束。
- Create: `database/migrations/R20260908__ai_message_turn_idempotency.sql` - 回滚逻辑轮次唯一约束。
- Modify: `springboot/src/test/java/com/jiakao/ydt/service/OpenAiChatServiceStreamingTest.java` - 覆盖完整信号、无 `[DONE]` 的完成和部分断流。
- Modify: `springboot/src/test/java/com/jiakao/ydt/ai/history/AiConversationChatServiceTest.java` - 覆盖完成回调先于保存、部分内容不保存和保存失败分支。
- Modify: `springboot/src/test/java/com/jiakao/ydt/controller/AiChatControllerStreamingTest.java` - 覆盖 SSE 终止事件和保存状态。
- Modify: `springboot/src/test/java/com/jiakao/ydt/ai/history/AiConversationStoreTest.java` - 覆盖两种消息写入同一 `turnId`、重复调用返回同一消息和所有者隔离。
- Modify: `springboot/src/test/java/com/jiakao/ydt/ai/history/AiHistorySchemaContractTest.java` - 校验新增迁移和唯一索引契约。
- Modify: `vue/src/features/ai/sseClient.js` - 将 `partial` 视为可结束状态，仍拒绝无终止事件的连接。
- Modify: `vue/src/features/ai/useAiChatSession.js` - 拆分回答状态与会话刷新，保留部分回答并实现最后一轮重试。
- Modify: `vue/src/api/ai.js` - 保持流式请求的 `turnId` 原样发送，并区分内容终止与持久化事件；同时保持学员 Agent 的客户端超时上限。
- Modify: `vue/src/components/ai/AiChatPanel.vue` - 消除重复“正在思考”气泡，展示部分回答和重试按钮。
- Modify: `vue/src/features/ai/sseClient.test.js` - 增加 partial/未知终止事件测试。
- Modify: `vue/src/features/ai/useAiChatSession.test.js` - 增加部分回答、重试和慢速会话刷新测试。
- Modify: `vue/src/components/ai/AiChatPanel.test.js` - 验证终止状态和按钮显示。
- Modify: `springboot/src/main/java/com/jiakao/ydt/service/MockExamService.java` - 统一科目、题库容量、考试会话和业务错误。
- Modify: `springboot/src/main/java/com/jiakao/ydt/controller/MockExamController.java` - 保持学生专用接口和校验合同。
- Modify: `springboot/src/test/java/com/jiakao/ydt/service/MockExamSessionTest.java` - 增加科目一/科目四和题库边界测试。
- Modify: `springboot/src/test/java/com/jiakao/ydt/controller/MockExamControllerContractTest.java` - 增加 start/progress/submit 的学生权限合同。
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/service/DrivingAdviceAgentService.java` - 共享绝对 deadline，模型摘要超时走 fallback。
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/executor/DrivingAgentExecutor.java` - 使用父级剩余时间，不重新创建独立总预算。
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/service/DrivingAdviceAgentServiceTest.java` - 覆盖模型超时和事实 fallback。
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/DrivingAgentWorkflowTest.java` - 覆盖 executor 不超过父级预算。

## Task 1: Establish the Streaming Result Contract

**Files:**
- Create: `springboot/src/main/java/com/jiakao/ydt/dto/AiChatStreamResult.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/dto/AiChatRequest.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/dto/AiChatResponse.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/service/OpenAiChatServiceStreamingTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/ai/history/AiConversationChatServiceTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/controller/AiChatControllerStreamingTest.java`

- [x] **Step 1: Add the failing provider tests**

Add tests for a provider stream that ends after a `finish_reason` without `[DONE]`, and a stream that closes after emitting text without either completion signal:

```java
@Test
void finishReasonCompletesTheReplyEvenWhenDoneFrameIsMissing() {
    when(response.statusCode()).thenReturn(200);
    when(response.body()).thenReturn(input(
            "data: {\"choices\":[{\"delta\":{\"content\":\"已完成\"}}]}\n\n"
                    + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\n"));

    AiChatStreamResult result = service.streamResult(null, request(), chunks::add);

    assertThat(result.complete()).isTrue();
    assertThat(result.response().getReply()).isEqualTo("已完成");
}

@Test
void providerCloseAfterTextReturnsAPartialResultWithoutInventingCompletion() {
    when(response.statusCode()).thenReturn(200);
    when(response.body()).thenReturn(input(
            "data: {\"choices\":[{\"delta\":{\"content\":\"未完成\"}}]}\n\n"));

    AiChatStreamResult result = service.streamResult(null, request(), chunks::add);

    assertThat(result.complete()).isFalse();
    assertThat(result.response().getReply()).isEqualTo("未完成");
    assertThat(chunks).containsExactly("未完成");
}
```

Add a DTO contract test that creates a request with `turnId = "turn-20260908-1"`, streams it through the service, and asserts both complete and partial responses keep that exact value. Assert a blank or over-64-character `turnId` is rejected at the HTTP validation boundary. The `turnId` identifies one logical user turn: a transport retry of that turn reuses it, while a new user message gets a new value.

The streaming test helpers must define the request used above instead of relying on an implicit fixture:

```java
private AiChatRequest request() {
    AiChatRequest request = new AiChatRequest();
    request.setMessage("科目一怎么复习？");
    request.setTurnId("turn-20260908-1");
    return request;
}
```

- [x] **Step 2: Run the RED test**

Run from `springboot`:

```powershell
& 'C:\apache-maven-3.9.15\bin\mvn.cmd' '-Dtest=OpenAiChatServiceStreamingTest' test
```

Expected: compilation fails because `AiChatStreamResult` and `streamResult` do not exist.

- [x] **Step 3: Implement the immutable result and streaming method**

Create the result contract and keep the existing `stream` method as a compatibility wrapper for callers that require a complete response:

```java
package com.jiakao.ydt.dto;

import java.util.Objects;

public record AiChatStreamResult(AiChatResponse response, boolean complete) {
    public AiChatStreamResult {
        response = Objects.requireNonNull(response, "response");
    }
}
```

Add `turnId` to `AiChatRequest` as a nonblank string with a maximum of 64 characters. Add `turnId` and `retryable` to `AiChatResponse`; every response constructor used by the service must copy the request `turnId`. The normal completed response has `retryable=false`, and a partial response has `retryable=true`. The service may accept only a canonical UUID generated by the browser, or a bounded server-generated value for direct legacy callers, but it must never use the MDC transport request id as the persistence key.

Add `streamResult(SecurityUser, AiChatRequest, Consumer<String>)` to `OpenAiChatService`. Build the same trusted role/RAG context as the current `stream` method, construct `AiChatResponse` from the accumulated text, copy `req.getTurnId()`, and return `complete=false` with `retryable=true` when the upstream closes without a completion signal. Keep `stream` as:

```java
public AiChatResponse stream(SecurityUser user, AiChatRequest req, Consumer<String> onDelta) {
    AiChatStreamResult result = streamResult(user, req, onDelta);
    if (!result.complete()) {
        throw new BusinessException("AI 流式响应未完成");
    }
    return result.response();
}
```

Change the internal parser to track three states: `CONTINUE`, `COMPLETE`, and `PARTIAL`. A nonblank `choices[0].finish_reason` and `[DONE]` both produce `COMPLETE`; EOF after text produces `PARTIAL`; EOF without text raises the existing empty-response error. An IOException after text also returns `PARTIAL`, while an IOException before any text remains a provider-read error. Never emit a JSON object or provider envelope as the first delta: parse each `data:` line and forward only `choices[0].delta.content`.

- [x] **Step 4: Run the provider tests**

Run:

```powershell
& 'C:\apache-maven-3.9.15\bin\mvn.cmd' '-Dtest=OpenAiChatServiceStreamingTest' test
```

Expected: PASS for delta concatenation, `finish_reason` without `[DONE]`, partial text, and provider HTTP failure.

## Task 2: Separate Authenticated Persistence from Content Completion

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/ai/history/AiConversationChatService.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/controller/AiChatController.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/ai/history/AiConversationStore.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/mapper/BizAiConversationMapper.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/ai/history/AiConversationChatServiceTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/controller/AiChatControllerStreamingTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/ai/history/AiConversationStoreTest.java`

- [x] **Step 1: Add the failing ordering test**

Extend `AiConversationChatServiceTest` with a callback-backed ordering assertion. The completion callback must run before `store.appendExchange`, and a partial provider result must not invoke either callback or store:

```java
@Test
void authenticatedStreamSignalsContentBeforeSlowPersistence() {
    when(conversationService.historyForPrompt(user, 9L)).thenReturn(List.of());
    when(chatService.streamResult(same(user), any(), any()))
            .thenReturn(new AiChatStreamResult(response("turn-1", "完整回答"), true));
    when(store.appendExchange(any(), eq(9L), eq("turn-1"), eq("问题"), any()))
            .thenReturn(new AiConversationStore.PersistedExchange(101L, 102L, "问题"));
    List<String> order = new ArrayList<>();
    AtomicReference<String> completedTurnId = new AtomicReference<>();
    Consumer<AiChatResponse> onContentComplete = response -> {
        order.add("complete");
        completedTurnId.set(response.getTurnId());
    };
    doAnswer(invocation -> { order.add("persist"); return persistedExchange(); })
            .when(store).appendExchange(any(), eq(9L), eq("turn-1"), eq("问题"), any());

    service.streamResult(user, request("问题", 9L, List.of()), ignored -> { },
            ignored -> { }, onContentComplete);

    assertThat(order).containsExactly("complete", "persist");
    assertThat(completedTurnId).hasValue("turn-1");
}

@Test
void partialStreamKeepsTheAnswerButDoesNotPersist() {
    when(chatService.streamResult(same(user), any(), any()))
            .thenReturn(new AiChatStreamResult(response("turn-1", "未完成"), false));
    AtomicBoolean completed = new AtomicBoolean();

    AiChatStreamResult result = service.streamResult(user, request("问题", 9L, List.of()),
            ignored -> { }, ignored -> { }, ignored -> completed.set(true));

    assertThat(result.complete()).isFalse();
    assertThat(completed).isFalse();
    verifyNoInteractions(store);
}

private AiChatRequest request(String message, Long conversationId, List<AiMessage> history) {
    AiChatRequest request = new AiChatRequest();
    request.setMessage(message);
    request.setConversationId(conversationId);
    request.setHistory(history);
    request.setTurnId("turn-1");
    return request;
}

private AiChatResponse response(String turnId, String reply) {
    AiChatResponse response = new AiChatResponse(reply, "model");
    response.setTurnId(turnId);
    response.setRetryable(false);
    return response;
}

private AiConversationStore.PersistedExchange persistedExchange() {
    return new AiConversationStore.PersistedExchange(101L, 102L, "问题");
}
```

Use the actual callback type introduced in Step 2; the test must fail to compile until the service exposes the new stream result path. The request helper must set `turnId`, and the assertion must verify the response passed to the callback carries the same `turnId`.
The test imports `AiMessage`, `AtomicBoolean`, `AtomicReference` and Mockito's `verifyNoInteractions`; no transport request id is used as the turn id.

- [x] **Step 2: Add the authenticated stream result path**

Keep the existing `stream` method for complete-only callers, and add a callback-based method with this contract:

```java
public AiChatStreamResult streamResult(
        SecurityUser user,
        AiChatRequest incoming,
        Consumer<Long> onConversationId,
        Consumer<String> onDelta,
        Consumer<AiChatResponse> onContentComplete) {
        // create/verify conversation and build trusted history exactly as stream()
        trusted.setTurnId(incoming.getTurnId());
        AiChatStreamResult result = chatService.streamResult(user, trusted, onDelta);
    if (!result.complete()) {
        return result;
    }
    if (onContentComplete != null) {
        onContentComplete.accept(result.response());
    }
    AiConversationStore.PersistedExchange saved = store.appendExchange(
            user, conversationId, incoming.getTurnId(), incoming.getMessage(), result.response());
    result.response().setConversationId(conversationId);
    result.response().setUserMessageId(saved.userMessageId());
    result.response().setAssistantMessageId(saved.assistantMessageId());
    result.response().setConversationTitle(saved.title());
    return result;
}
```

The old `stream` method delegates to this path with no callback and throws `BusinessException("AI 流式响应未完成")` for a partial result. A partial result never calls `appendExchange`. The non-stream `chat` path must also copy `incoming.getTurnId()` into the trusted request and pass it to `appendExchange`, so synchronous and streaming saves share the same idempotency contract.

- [x] **Step 3: Add terminal-event handling to the controller**

Use an `AtomicBoolean contentTerminalSent`, an `AtomicBoolean contentCompleteSent` and an `AtomicReference<AiChatResponse> partialResponse` in `streamAsync`. Authenticated execution passes a callback that sends `complete` before the store call; guest execution sends `complete` after `OpenAiChatService.streamResult` returns. Set the terminal flag immediately after sending `complete` or `partial`. Then send `persisted` only after the authenticated method returns successfully:

```java
AtomicBoolean contentCompleteSent = new AtomicBoolean(false);
AtomicReference<AiChatResponse> partialResponse = new AtomicReference<>();
AiChatStreamResult result;
if (user == null || conversationChatService == null) {
    result = openAiChatService.streamResult(user, req,
            delta -> sendEvent(emitter, "delta", Map.of("content", delta)));
} else {
    result = conversationChatService.streamResult(user, req,
            conversationId -> sendEvent(emitter, "start", Map.of("conversationId", conversationId)),
            delta -> sendEvent(emitter, "delta", Map.of("content", delta)),
            response -> {
                sendEvent(emitter, "complete", response);
                contentCompleteSent.set(true);
                contentTerminalSent.set(true);
            });
}
if (!result.complete()) {
    partialResponse.set(result.response());
    sendEvent(emitter, "partial", result.response());
    contentTerminalSent.set(true);
} else if (user == null || conversationChatService == null) {
    sendEvent(emitter, "complete", result.response());
    contentCompleteSent.set(true);
    contentTerminalSent.set(true);
} else {
    sendEvent(emitter, "persisted", result.response());
}
emitter.complete();
```

The authenticated callback must set `contentCompleteSent` immediately after the `complete` send, before `appendExchange` starts. If persistence then fails, send one `persist_error` containing the same `turnId` and keep the already-sent content; do not send a second `error` or `complete`. If a partial response exists and no terminal event was sent, send one `partial`; if no content exists, send the existing sanitized `error`. `ClientDisconnectedException` remains silent. `persisted` and `persist_error` are status events, not new content-terminal events.

- [x] **Step 4: Make persistence idempotent with the logical turn id**

Change `appendExchange` to accept `turnId` explicitly: `appendExchange(SecurityUser user, Long conversationId, String turnId, String question, AiChatResponse response)`. Validate the bounded `turnId`; never read the MDC transport request id for deduplication. Lock the owned conversation row with `SELECT ... FOR UPDATE`, then query both USER and ASSISTANT rows matching `(conversation_id, user_id, role_code, request_id = turnId, message_role)`. If a completed pair exists, return its two IDs and current title without inserting. Otherwise assign the same `turnId` to both rows, insert both rows, and update the conversation metadata in the existing transaction. The unique index `(conversation_id, user_id, role_code, request_id, message_role)` is the database backstop; add a concurrent-call test proving the same logical turn cannot increment `message_count` twice.

Create the migrations with the repository's existing naming convention:

```sql
-- database/migrations/V20260908__ai_message_turn_idempotency.sql
ALTER TABLE `biz_ai_message`
    ADD UNIQUE KEY `uq_ai_message_turn_role`
        (`conversation_id`, `user_id`, `role_code`, `request_id`, `message_role`);
```

```sql
-- database/migrations/R20260908__ai_message_turn_idempotency.sql
ALTER TABLE `biz_ai_message`
    DROP INDEX `uq_ai_message_turn_role`;
```

The forward migration must be applied only after checking for duplicate non-null `(conversation_id, user_id, role_code, request_id, message_role)` rows; the store test fixture must include a legacy row with a null request id, because MySQL permits multiple nulls under this index.

- [x] **Step 5: Run focused backend tests**

Run:

```powershell
& 'C:\apache-maven-3.9.15\bin\mvn.cmd' '-Dtest=AiConversationChatServiceTest,AiChatControllerStreamingTest,AiConversationStoreTest' test
```

Expected: PASS for guest/authenticated service selection, callback-before-persistence ordering, partial non-persistence, heartbeat cleanup, and idempotent exchange storage.

## Task 3: Teach the Browser about Partial Completion and Retry

**Files:**
- Modify: `vue/src/features/ai/sseClient.js`
- Modify: `vue/src/features/ai/useAiChatSession.js`
- Modify: `vue/src/api/ai.js`
- Modify: `vue/src/components/ai/AiChatPanel.vue`
- Modify: `vue/src/features/ai/sseClient.test.js`
- Modify: `vue/src/features/ai/useAiChatSession.test.js`
- Modify: `vue/src/components/ai/AiChatPanel.test.js`

- [x] **Step 1: Add parser RED tests**

Add a test proving `partial` is a terminal event and a connection without either `complete` or `partial` still rejects:

```js
it('returns partial data so callers can keep already received text', async () => {
  const events = []
  const result = await consumeSse(responseFrom([
    'event: delta\ndata: {"content":"已输出"}\n\n',
    'event: partial\ndata: {"reply":"已输出"}\n\n',
  ]), (event) => events.push(event))

  expect(events.at(-1)).toEqual({ event: 'partial', data: { reply: '已输出' } })
  expect(result).toEqual({ reply: '已输出' })
})
```

- [x] **Step 2: Implement immediate content completion and background draining**

In `consumeSse`, replace `completeSeen` with a terminal promise. Resolve it from `processFrame` as soon as `complete` or `partial` is parsed; do not wait for `reader.read()` to return `done`. Keep the same reader alive in a background drain so late `persisted` or `persist_error` events still reach `onEvent`:

```js
let terminalEvent = null
let resolveTerminal
let rejectTerminal
let terminalSettled = false
const terminal = new Promise((resolve, reject) => {
  resolveTerminal = resolve
  rejectTerminal = reject
})

function notifyTerminal(parsed) {
  if (terminalSettled) return
  terminalEvent = parsed
  terminalSettled = true
  resolveTerminal(parsed.data)
}

function processFrame(frame) {
  const parsed = parseEventFrame(frame)
  if (!parsed) return
  if (parsed.event === 'error') {
    throw new Error(parsed.data?.message || 'AI 服务暂时不可用，请稍后重试')
  }
  onEvent(parsed)
  if (parsed.event === 'complete' || parsed.event === 'partial') notifyTerminal(parsed)
}

void (async () => {
  try {
    while (true) {
      const { done, value } = await reader.read()
      if (done) break
      buffer += decoder.decode(value, { stream: true })
      buffer = buffer.replace(/\r\n/g, '\n').replace(/\r/g, '\n')
      processBuffer()
    }
    buffer += decoder.decode()
    buffer = buffer.replace(/\r\n/g, '\n').replace(/\r/g, '\n')
    processBuffer(true)
    if (!terminalEvent && !terminalSettled) rejectTerminal(new Error('流式响应未完成'))
  } catch (error) {
    if (!terminalSettled) rejectTerminal(error)
    else onEvent({ event: 'transport_error', data: { message: '流式连接在内容完成后中断' } })
  }
})()

return terminal
```

Keep comments, empty frames and `[DONE]` ignored. Unknown nonterminal events must be delivered to `onEvent` but must not finish the stream. `persisted` and `persist_error` are deliberately nonterminal. The implementation must not start a second reader, must not reject the already-resolved terminal promise because a later persistence event fails, and must not leave a rejected background promise unhandled.

- [x] **Step 3: Add session RED tests for partial state and retry**

Add tests that mock `aiChatStream` with `delta` followed by `partial`, assert the assistant message remains, `sending` becomes false, and `saveGuestChat` is not called. Add an authenticated test where `complete` is delivered, the `persisted` callback is held for 100 ms, and the send button becomes usable before that callback. Then expose `retryLast` and test that it resends the last user content without adding a second user row:

```js
it('keeps a partial answer and unlocks the composer', async () => {
  api.aiChatStream.mockImplementation(async (_payload, { onEvent }) => {
    onEvent({ event: 'delta', data: { content: '已经输出' } })
    onEvent({ event: 'partial', data: { reply: '已经输出' } })
    return { reply: '已经输出' }
  })
  const session = useAiChatSession({ token: ref(''), roleCode: ref('') })

  await session.sendStream('继续回答')

  expect(session.sending.value).toBe(false)
  expect(session.messages.value).toEqual([
    expect.objectContaining({ role: 'user', content: '继续回答' }),
    expect.objectContaining({ role: 'assistant', content: '已经输出', streamState: 'partial' }),
  ])
  expect(storage.saveGuestChat).not.toHaveBeenCalled()
})
```

Add a client contract assertion that `aiChatStream({ message, turnId })` serializes the same `turnId` in the POST body and passes late `persisted` and `persist_error` frames to `onEvent` after the returned promise has already resolved.

- [x] **Step 4: Implement the session state machine**

Create the assistant row at send start with `streamState: 'streaming'` and the logical `turnId`, append deltas into it, set `streamState: 'complete'` on `complete`, and set `streamState: 'partial'` with `retryable: true` on `partial`. Set `sending=false` immediately after `aiChatStream` returns a content terminal event and before `loadConversationPage`; a delayed conversation refresh or `persisted` event must never re-lock the composer.

Return `retryLast` and keep a private retry descriptor:

```js
const retryState = ref(null)

async function retryLast() {
  if (!retryState.value || sending.value) return null
  const { message } = retryState.value
  return sendStream(message, {
    retryOf: retryState.value.assistantId,
    turnId: retryState.value.turnId,
  })
}
```

`sendStream(content, options = {})` creates `turnId = options.turnId || newTurnId()` and sends it in the request body. A partial retry reuses the original logical `turnId`, skips adding a second user row, and creates a new assistant attempt marked with the same `turnId`; the server's unique index makes a duplicate completed save harmless. Guest history excludes assistant rows with `streamState === 'partial'` or `streamState === 'streaming'`; authenticated requests continue to send no client history. Route `persisted` and `persist_error` by `turnId`, not by the mutable `sendToken`, so an older persistence event can update its row after a new message starts. A no-content error removes only the new attempt; the original partial row remains.

- [x] **Step 5: Replace the duplicate thinking bubble in the panel**

Render “正在思考...” inside the active empty assistant row, not as a second `v-if="sending"` article. Add one retry control to a partial assistant row:

```vue
<div class="ai-text">
  {{ message.content || (message.streamState === 'streaming' ? '正在思考...' : '') }}
</div>
<el-button
  v-if="message.streamState === 'partial' && message.retryable"
  text
  type="primary"
  :loading="sending"
  @click="retryLast"
>
  重试本轮
</el-button>
```

Destructure `retryLast` from the composable and keep the send button disabled only while `sending` is true. Do not show a second thinking article when the assistant row already exists.

- [x] **Step 6: Run frontend tests**

Run from `vue`:

```powershell
npm test -- --run src/features/ai/sseClient.test.js src/features/ai/useAiChatSession.test.js src/components/ai/AiChatPanel.test.js
```

Expected: PASS for complete streaming, partial streaming, retry, guest persistence boundaries, authenticated refresh pending, and no duplicate thinking bubble.

## Task 4: Normalize Student Exam Errors and Subject One/Four Flows

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/service/MockExamService.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/controller/MockExamController.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/service/MockExamSessionTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/controller/MockExamControllerContractTest.java`

- [x] **Step 1: Add the failing subject and empty-pool tests**

Add service tests for both subjects with the same question-query mock, and an empty pool that asserts a stable code/message instead of an unhandled exception:

```java
@Test
void startsSubjectFourFromTheSubjectFourQuestionPool() {
    MockStartRequest request = startRequest(4, "RANDOM", 2);
    when(questionQueryService.listBySubject(4)).thenReturn(List.of(question(41L, 4), question(42L, 4)));

    MockStartResponse response = service.start(501L, request);

    assertThat(response.getSubject()).isEqualTo(4);
    assertThat(response.getQuestions()).extracting("subject").containsOnly(4);
}

@Test
void emptySubjectOnePoolUsesAStableBusinessError() {
    when(questionQueryService.listBySubject(1)).thenReturn(List.of());

    assertThatThrownBy(() -> service.start(501L, startRequest(1, "RANDOM", 10)))
            .isInstanceOf(BusinessException.class)
            .satisfies(error -> assertThat(((BusinessException) error).getCode()).isEqualTo(400))
            .hasMessage("EXAM_QUESTION_POOL_EMPTY: 科目一题库暂无可用题目");
}
```

- [x] **Step 2: Run the RED test**

Run:

```powershell
& 'C:\apache-maven-3.9.15\bin\mvn.cmd' '-Dtest=MockExamSessionTest,MockExamControllerContractTest' test
```

Expected: the subject-four or empty-pool assertion fails against the current generic error/serialization behavior.

- [x] **Step 3: Implement one subject normalizer and domain error mapping**

In `MockExamService`, route `start`, `check`, `progress`, `submit` and `updateAction` through one method before any mapper call:

```java
private int requireMockSubject(Integer subject) {
    if (!Integer.valueOf(1).equals(subject) && !Integer.valueOf(4).equals(subject)) {
        throw new BusinessException(400, "EXAM_SUBJECT_INVALID: 只支持科目一和科目四");
    }
    return subject;
}
```

Before sampling or creating `BizMockExamSession`, verify the returned question list is nonempty. For `SIMULATION`, require the exact configured subject capacity (100 for subject one and 50 for subject four); for `RANDOM` and `SEQUENTIAL`, allow the existing bounded `min(requestedCount, availableCount)` behavior. Return stable 400 messages with a machine-readable prefix, for example `EXAM_QUESTION_POOL_EMPTY: 科目一题库暂无可用题目`, `EXAM_WRONG_BOOK_EMPTY: 当前科目暂无可用错题` and `EXAM_QUESTION_COUNT_INVALID: 题库题目数量不足，无法开始模拟考试`, while preserving the project `R` response shape. Validate the request subject again when loading a session and compare it with the immutable session subject before grading or progress calculation. Keep `@PreAuthorize("hasRole('STUDENT')")` on all student actions, including `/actions`, and keep the public check endpoint separate.

- [x] **Step 4: Add controller permission contracts**

Reflect over `start`, `check`, `progress`, `submit`, and `updateAction` and assert each has `@Valid @RequestBody` and `@PreAuthorize("hasRole('STUDENT')")`. Add service tests for a subject-four session owned by user 501 and denial for user 502; add a controller contract test that the public endpoints remain callable without an authenticated role but never persist an exam. Do not weaken existing session snapshot and replay protections.

- [x] **Step 5: Run focused exam tests**

Run:

```powershell
& 'C:\apache-maven-3.9.15\bin\mvn.cmd' '-Dtest=MockExamSessionTest,MockExamControllerContractTest' test
```

Expected: PASS for subjects 1 and 4, empty pool, invalid subject, wrong owner, wrong session subject, expired session, and duplicate submit.

## Task 5: Share the Student Agent Deadline and Preserve Fallback Advice

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/service/DrivingAdviceAgentService.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/agent/executor/DrivingAgentExecutor.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/service/OpenAiChatService.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/service/DrivingAdviceAgentServiceTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/agent/DrivingAgentWorkflowTest.java`
- Modify: `vue/src/api/ai.js`

- [x] **Step 1: Add the failing timeout fallback test**

Add a test where Tool facts contain exam history and `chatService.chatWithRagContext` throws a timeout. The result must be successful, degraded, and contain the deterministic advice:

```java
@Test
void modelTimeoutReturnsFactBasedFallbackBeforeTheOverallDeadline() {
    when(properties.isEnabled()).thenReturn(true);
    when(properties.getMaxExecutionMillis()).thenReturn(800L);
    DrivingAgentPlan plan = new DrivingAgentPlan(1, "timeout fallback", List.of());
    MockExamStatsTool.Stats stats = new MockExamStatsTool.Stats(
            1, 2, 86.0, 88, 0.0, List.of(84, 88), "上升",
            List.of(11L), List.of("交通标志"), List.of("判断题"));
    WrongBookTool.Result wrongBook = new WrongBookTool.Result(
            1, 1, 3, List.of(), Map.of("交通标志", 1), Map.of("判断题", 1));
    DrivingKnowledgeTool.Result knowledge = new DrivingKnowledgeTool.Result(List.of());
    when(executor.execute(any(), any(), anyLong())).thenReturn(result(plan, stats, wrongBook, knowledge));
    when(chatService.chatWithRagContext(any(), any(), any(), any(Duration.class)))
            .thenThrow(new BusinessException(504, "TIMEOUT: 角色 Agent 执行超时"));

    DrivingAgentResponse response = service.advise(
            student(501L), new DrivingAgentRequest(1, 30, "复习", 3));

    assertThat(response.isDegraded()).isTrue();
    assertThat(response.getAdvice()).contains("建议每天练习");
}
```

- [x] **Step 2: Run the RED test**

Run:

```powershell
& 'C:\apache-maven-3.9.15\bin\mvn.cmd' '-Dtest=DrivingAdviceAgentServiceTest,DrivingAgentWorkflowTest' test
```

Expected: the current model exception path either propagates or consumes the full configured budget instead of returning the fallback result.

- [x] **Step 3: Introduce one absolute deadline**

At the beginning of `advise`, calculate one absolute `deadlineNanos` from `properties.getMaxExecutionMillis()` and pass it unchanged through planning, each executor pass, RAG assembly and model enrichment. Change the executor contract to `execute(DrivingAgentPlan plan, DrivingAgentToolContext context, long deadlineNanos)`; keep the old two-argument method only as a test/source-compatibility wrapper that delegates with an explicit deadline, and never call that wrapper from the service. Before every plan, Tool, RAG and model call, reject expired work with the existing internal timeout exception. Do not let `DrivingAgentExecutor` create a fresh full `maxExecutionMillis` budget for a replanned pass; use the same absolute deadline:

```java
long remainingMillis(long deadlineNanos) {
    long remaining = deadlineNanos - System.nanoTime();
    return Math.max(0L, TimeUnit.NANOSECONDS.toMillis(remaining));
}
```

Add the overload `chatWithRagContext(SecurityUser, AiChatRequest, RagContextAssembler.RagContext, Duration remainingBudget)` and pass `Duration.ofMillis(remainingMillis(deadlineNanos))` to it. The overload must feed that duration into the existing `HttpRequest.timeout` and disable provider retries when bounded. Skip the optional model call when the remaining duration is below the configured provider minimum. Keep `fallbackAdvice` as the response source when no model result is accepted.

- [x] **Step 4: Make timeout a degraded result, not a 45-second API failure**

Catch provider timeout, `BusinessException` code 504, and execution-boundary timeout only around the optional model enrichment. Set `modelDegraded=true`, keep the fallback advice, and complete the Agent run with `degraded=true`; the model timeout must not enter the outer `runService.fail` path. Tool failures still follow the existing bounded Replanner behavior. A missing required fact remains a fast business failure. Add an assertion that the fallback is returned before 800 ms with a fake provider that ignores interruption, proving the boundary cancels the call and the HTTP request cannot consume the browser's 45-second timeout.

- [x] **Step 5: Align the browser timeout configuration**

Keep `drivingAgentAdvice` at 45 seconds, but make the value a named constant in `vue/src/api/ai.js` and document that the backend `ai.agent.max-execution-millis` must be lower:

```js
const DRIVING_AGENT_TIMEOUT_MS = 45_000

export function drivingAgentAdvice(payload) {
  return request.post('/ai/driving-agent/advice', payload, { timeout: DRIVING_AGENT_TIMEOUT_MS })
}
```

- [x] **Step 6: Run Agent tests**

Run:

```powershell
& 'C:\apache-maven-3.9.15\bin\mvn.cmd' '-Dtest=DrivingAdviceAgentServiceTest,DrivingAgentWorkflowTest' test
```

Expected: PASS for normal model advice, no-history fallback, RAG/tool degradation, one replanning round, and model timeout fallback without a 45-second failure.

## Task 6: Run Cross-Layer Verification

- [x] **Step 1: Run all focused backend tests**

```powershell
& 'C:\apache-maven-3.9.15\bin\mvn.cmd' '-Dtest=OpenAiChatServiceStreamingTest,AiConversationChatServiceTest,AiChatControllerStreamingTest,AiConversationStoreTest,MockExamSessionTest,MockExamControllerContractTest,DrivingAdviceAgentServiceTest,DrivingAgentWorkflowTest' test
```

Expected: BUILD SUCCESS and all selected tests pass.

- [x] **Step 2: Run all focused frontend tests**

```powershell
Set-Location 'C:\Users\ASUS\IdeaProjects\DrivingTest\vue'
npm test -- --run src/features/ai/sseClient.test.js src/features/ai/useAiChatSession.test.js src/components/ai/AiChatPanel.test.js
```

Expected: all selected test files pass.

- [x] **Step 3: Build the frontend**

```powershell
npm run build
```

Expected: production build succeeds. Do not stage generated `vue/dist` changes unless the implementation explicitly requires a tracked build artifact.

- [ ] **Step 4: Perform HTTP/browser acceptance**

With the application and MySQL data available, verify guest stream, authenticated stream followed immediately by a second message, forced partial retry, student subject 1/4 start and submit, and Agent model timeout fallback. Record terminal event, visible UI state, response code, and whether persistence completed.

- [x] **Step 5: Review the targeted diff**

```powershell
Set-Location 'C:\Users\ASUS\IdeaProjects\DrivingTest'
git diff -- springboot/src/main/java/com/jiakao/ydt/dto/AiChatStreamResult.java springboot/src/main/java/com/jiakao/ydt/dto/AiChatRequest.java springboot/src/main/java/com/jiakao/ydt/dto/AiChatResponse.java springboot/src/main/java/com/jiakao/ydt/service/OpenAiChatService.java springboot/src/main/java/com/jiakao/ydt/ai/history/AiConversationChatService.java springboot/src/main/java/com/jiakao/ydt/controller/AiChatController.java springboot/src/main/java/com/jiakao/ydt/ai/history/AiConversationStore.java springboot/src/main/java/com/jiakao/ydt/mapper/BizAiConversationMapper.java database/migrations/V20260908__ai_message_turn_idempotency.sql database/migrations/R20260908__ai_message_turn_idempotency.sql springboot/src/test/java/com/jiakao/ydt/service/OpenAiChatServiceStreamingTest.java springboot/src/test/java/com/jiakao/ydt/ai/history/AiConversationChatServiceTest.java springboot/src/test/java/com/jiakao/ydt/controller/AiChatControllerStreamingTest.java springboot/src/test/java/com/jiakao/ydt/ai/history/AiConversationStoreTest.java springboot/src/test/java/com/jiakao/ydt/ai/history/AiHistorySchemaContractTest.java springboot/src/main/java/com/jiakao/ydt/service/MockExamService.java springboot/src/main/java/com/jiakao/ydt/controller/MockExamController.java springboot/src/main/java/com/jiakao/ydt/agent/service/DrivingAdviceAgentService.java springboot/src/main/java/com/jiakao/ydt/agent/executor/DrivingAgentExecutor.java springboot/src/test/java/com/jiakao/ydt/service/MockExamSessionTest.java springboot/src/test/java/com/jiakao/ydt/controller/MockExamControllerContractTest.java springboot/src/test/java/com/jiakao/ydt/agent/service/DrivingAdviceAgentServiceTest.java springboot/src/test/java/com/jiakao/ydt/agent/DrivingAgentWorkflowTest.java vue/src/features/ai/sseClient.js vue/src/features/ai/useAiChatSession.js vue/src/components/ai/AiChatPanel.vue vue/src/api/ai.js vue/src/features/ai/sseClient.test.js vue/src/features/ai/useAiChatSession.test.js vue/src/components/ai/AiChatPanel.test.js
git status --short
```

Expected: only intended files are modified by this plan; unrelated existing changes remain untouched.

- [ ] **Step 6: Commit only this plan's files**

> Verification note: focused/unit tests, the full Maven suite, frontend tests/build, and the mocked home-exam browser flow pass. Real authenticated HTTP acceptance remains pending because this environment has no configured role-agent MySQL integration credentials, reverse proxy, or real role accounts; no commit was created.

Use explicit paths after the review; never use `git add .`:

```powershell
git add springboot/src/main/java/com/jiakao/ydt/dto/AiChatStreamResult.java springboot/src/main/java/com/jiakao/ydt/dto/AiChatRequest.java springboot/src/main/java/com/jiakao/ydt/dto/AiChatResponse.java springboot/src/main/java/com/jiakao/ydt/service/OpenAiChatService.java springboot/src/main/java/com/jiakao/ydt/ai/history/AiConversationChatService.java springboot/src/main/java/com/jiakao/ydt/controller/AiChatController.java springboot/src/main/java/com/jiakao/ydt/ai/history/AiConversationStore.java springboot/src/main/java/com/jiakao/ydt/mapper/BizAiConversationMapper.java database/migrations/V20260908__ai_message_turn_idempotency.sql database/migrations/R20260908__ai_message_turn_idempotency.sql springboot/src/main/java/com/jiakao/ydt/service/MockExamService.java springboot/src/main/java/com/jiakao/ydt/controller/MockExamController.java springboot/src/main/java/com/jiakao/ydt/agent/service/DrivingAdviceAgentService.java springboot/src/main/java/com/jiakao/ydt/agent/executor/DrivingAgentExecutor.java vue/src/features/ai/sseClient.js vue/src/features/ai/useAiChatSession.js vue/src/components/ai/AiChatPanel.vue vue/src/api/ai.js
git add springboot/src/test/java/com/jiakao/ydt/service/OpenAiChatServiceStreamingTest.java springboot/src/test/java/com/jiakao/ydt/ai/history/AiConversationChatServiceTest.java springboot/src/test/java/com/jiakao/ydt/controller/AiChatControllerStreamingTest.java springboot/src/test/java/com/jiakao/ydt/ai/history/AiConversationStoreTest.java springboot/src/test/java/com/jiakao/ydt/ai/history/AiHistorySchemaContractTest.java springboot/src/test/java/com/jiakao/ydt/service/MockExamSessionTest.java springboot/src/test/java/com/jiakao/ydt/controller/MockExamControllerContractTest.java springboot/src/test/java/com/jiakao/ydt/agent/service/DrivingAdviceAgentServiceTest.java springboot/src/test/java/com/jiakao/ydt/agent/DrivingAgentWorkflowTest.java vue/src/features/ai/sseClient.test.js vue/src/features/ai/useAiChatSession.test.js vue/src/components/ai/AiChatPanel.test.js
git commit -m "fix: stabilize ai chat and student exam flows"
```

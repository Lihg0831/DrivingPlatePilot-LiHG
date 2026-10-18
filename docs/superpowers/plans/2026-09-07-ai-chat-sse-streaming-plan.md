# 首页 AI 对话 SSE 流式输出 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 为首页普通 AI 对话增加游客和登录用户都可用的 SSE 流式输出，同时保留现有 JSON 聊天接口。

**Architecture:** 后端新增 `POST /api/ai/chat/stream`，通过 Spring MVC `SseEmitter` 把 DashScope OpenAI 兼容接口的 `delta.content` 转发为 `start`、`delta`、`complete`、`error` 事件。登录会话在服务端读取可信历史，并仅在上游完整结束后持久化；游客继续使用客户端历史。前端增加可测试的 SSE 读取器，`useAiChatSession` 增加 `sendStream`，首页面板改用它，现有 `POST /api/ai/chat` 和 `send` 保持不变。

**Tech Stack:** Spring Boot 3.2 MVC, Java 17 `HttpClient`, `SseEmitter`, DashScope compatible Chat Completions, Vue 3, browser `fetch`/`ReadableStream`, Vitest, JUnit 5/Mockito.

---

## File Map

- Modify `springboot/src/main/java/com/jiakao/ydt/service/OpenAiChatService.java`: 复用普通聊天提示构造，新增 DashScope 上游 SSE 请求、分帧解析和增量回调。
- Modify `springboot/src/main/java/com/jiakao/ydt/ai/history/AiConversationChatService.java`: 为登录用户增加流式编排、可信历史读取和完成后落库。
- Modify `springboot/src/main/java/com/jiakao/ydt/controller/AiChatController.java`: 增加 `text/event-stream` 端点、事件包装、异步执行和脱敏错误事件。
- Create `springboot/src/test/java/com/jiakao/ydt/service/OpenAiChatServiceStreamingTest.java`: 验证上游流解析和请求体。
- Modify `springboot/src/test/java/com/jiakao/ydt/ai/history/AiConversationChatServiceTest.java`: 验证登录流式历史、完成后保存和失败不保存。
- Create `springboot/src/test/java/com/jiakao/ydt/controller/AiChatControllerStreamingTest.java`: 验证流端点映射、鉴权守卫和异步服务选择。
- Create `vue/src/features/ai/sseClient.js`: 实现浏览器 SSE 帧解析和完成事件返回。
- Create `vue/src/features/ai/sseClient.test.js`: 验证分帧、跨 chunk JSON、完成和错误事件。
- Modify `vue/src/api/ai.js`: 增加带当前登录 Token 的 `aiChatStream` API，保留 `aiChat`。
- Modify `vue/src/features/ai/useAiChatSession.js`: 增加 `sendStream`，处理增量消息、身份切换、游客存储和登录会话刷新。
- Modify `vue/src/features/ai/useAiChatSession.test.js`: 增加游客和登录流式发送回归测试，并保留现有 JSON 发送测试。
- Modify `vue/src/components/ai/AiChatPanel.vue`: 首页发送改用 `sendStream`，在流式内容变化时保持自动滚动。
- Modify `vue/src/components/ai/AiChatPanel.test.js`: 验证面板使用流式发送入口。

### Task 1: Write the failing DashScope stream tests

**Files:**
- Create: `springboot/src/test/java/com/jiakao/ydt/service/OpenAiChatServiceStreamingTest.java`

- [ ] **Step 1: Add a provider-stream test with split SSE frames**

Use the package-private `OpenAiChatService` constructor with a mocked `HttpClient`. Return an `HttpResponse<InputStream>` whose body contains two `data:` JSON frames, a finish frame, and `data: [DONE]`, with blank lines between frames. Assert that the callback receives exactly the two content fragments, the returned reply is their concatenation, and the captured request JSON contains `"stream":true`.

```java
@Test
void streamsDeltaContentAndReturnsTheCompleteReply() throws Exception {
    HttpClient client = mock(HttpClient.class);
    HttpResponse<InputStream> response = mock(HttpResponse.class);
    when(response.statusCode()).thenReturn(200);
    when(response.body()).thenReturn(new ByteArrayInputStream((
            "data: {\"choices\":[{\"delta\":{\"content\":\"第一段\"}}]}\\n\\n"
                    + "data: {\"choices\":[{\"delta\":{\"content\":\"第二段\"}}]}\\n\\n"
                    + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\\n\\n"
                    + "data: [DONE]\\n\\n").getBytes(StandardCharsets.UTF_8)));
    doReturn(response).when(client).send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class));

    OpenAiProperties properties = new OpenAiProperties();
    properties.setApiKey("test-key");
    properties.setRetryBackoffMillis(0);
    OpenAiChatService service = new OpenAiChatService(
            properties, new ObjectMapper(), mock(RagContextAssembler.class), client);
    AiChatRequest request = new AiChatRequest();
    request.setMessage("科目一怎么复习？");
    List<String> chunks = new ArrayList<>();

    AiChatResponse result = service.stream(null, request, chunks::add);

    assertThat(chunks).containsExactly("第一段", "第二段");
    assertThat(result.getReply()).isEqualTo("第一段第二段");
}
```

The production test should also capture the body bytes and assert the JSON field `stream` is `true`, and should assert that an HTTP 503 is mapped to the existing provider error message. Keep the test focused on observable behavior; do not assert private parser methods.

- [ ] **Step 2: Run the focused test and verify the expected RED failure**

Run from `springboot`:

```powershell
mvn -Dtest=OpenAiChatServiceStreamingTest test
```

Expected: compilation/test failure because `OpenAiChatService.stream(...)` does not exist yet. Fix only test compilation mistakes if needed; do not add production code before this failure is observed.

### Task 2: Implement the provider streaming client

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/service/OpenAiChatService.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/service/OpenAiChatServiceStreamingTest.java`

- [ ] **Step 1: Extract shared request preparation without changing JSON chat behavior**

Factor validation, API-key checking, RAG assembly, role profile resolution, message construction, and common request body fields into a private preparation value. Keep `chat(...)` using `BodyHandlers.ofString()` and the existing `choices[0].message.content` parsing. The existing non-stream tests must continue to exercise the same role context, RAG sources, retry count, timeout, and logging behavior.

- [ ] **Step 2: Add the minimal streaming API**

Add a method with this contract:

```java
public AiChatResponse stream(
        SecurityUser user,
        AiChatRequest req,
        Consumer<String> onDelta)
```

Build the same `/chat/completions` URI with `stream: true`, `Authorization`, `Content-Type`, and `Accept: text/event-stream`. Use `HttpResponse.BodyHandlers.ofInputStream()` and the existing retry policy for connection/status failures before the body is read.

- [ ] **Step 3: Parse provider SSE frames incrementally**

Read the response with UTF-8 `BufferedReader`. Accumulate `data:` lines until a blank line, ignore comments and non-data fields, stop on `[DONE]`, parse each JSON frame, append only `choices[0].delta.content`, and invoke `onDelta` for each nonblank content fragment. Reject malformed JSON, missing completion marker, empty final content, non-2xx status, and missing API key using the existing `BusinessException`/provider messages. Never log prompt text, API keys, or provider data.

- [ ] **Step 4: Run the focused test and the existing model-service tests**

```powershell
mvn -Dtest=OpenAiChatServiceStreamingTest,OpenAiChatServiceRagTest,OpenAiChatServiceRoleAgentTest test
```

Expected: all focused tests pass with zero failures.

### Task 3: Add authenticated streaming orchestration and the SSE controller endpoint

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/ai/history/AiConversationChatService.java`
- Modify: `springboot/src/main/java/com/jiakao/ydt/controller/AiChatController.java`
- Create: `springboot/src/test/java/com/jiakao/ydt/controller/AiChatControllerStreamingTest.java`
- Modify: `springboot/src/test/java/com/jiakao/ydt/ai/history/AiConversationChatServiceTest.java`

- [ ] **Step 1: Add failing login orchestration tests**

Extend `AiConversationChatServiceTest` with a test that stubs `chatService.stream(...)` to invoke the supplied callback with two fragments and return an `AiChatResponse`. Assert that the service supplies database history instead of request history, invokes the fragment callback, appends exactly one exchange after successful completion, and attaches conversation/message IDs. Add a second test where `chatService.stream(...)` throws and assert `store.appendExchange(...)` is never called.

Run:

```powershell
mvn -Dtest=AiConversationChatServiceTest test
```

Expected: RED because the streaming orchestration method is absent.

- [ ] **Step 2: Implement authenticated stream orchestration**

Add a method accepting `Consumer<Long> onConversationId` and `Consumer<String> onDelta`. Reuse the current conversation creation and `historyForPrompt` path. Notify the conversation ID after creation/validation, call `chatService.stream(...)`, then call `appendExchange(...)` only after it returns normally. Set the same response metadata as the JSON `chat(...)` method.

- [ ] **Step 3: Add the controller endpoint**

Add:

```java
@PostMapping(value = "/chat/stream", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
public SseEmitter stream(
        @Valid @RequestBody AiChatRequest req,
        HttpServletRequest servletRequest)
```

Run the existing `AiRequestGuard` before returning the emitter. Capture the current `SecurityUser`, then execute the service on an asynchronous task. Emit JSON-safe events using `SseEmitter.event()`:

- `start`: `{ "conversationId": <id> }` for authenticated sessions;
- `delta`: `{ "content": "..." }` for each provider fragment;
- `complete`: the final `AiChatResponse` object;
- `error`: `{ "message": "..." }` with the existing business message and no stack trace/provider payload.

Complete the emitter in both normal and error paths. Treat an `IOException`/closed emitter as client disconnect and do not attempt to write a second error event. Keep `/chat` unchanged.

- [ ] **Step 4: Add controller contract tests and run them**

Verify by reflection that `/chat/stream` produces `text/event-stream`, and with the mocked guard/services verify authenticated requests choose the conversation stream service while guests choose `OpenAiChatService.stream`. Keep security context cleanup in `@AfterEach) as in the existing controller tests.

```powershell
mvn -Dtest=AiConversationChatServiceTest,AiChatControllerStreamingTest,AiChatControllerPersistenceTest test
```

Expected: all selected tests pass.

### Task 4: Write the failing browser-side SSE parser/API tests

**Files:**
- Create: `vue/src/features/ai/sseClient.test.js`
- Create: `vue/src/features/ai/sseClient.js`
- Modify: `vue/src/api/ai.js`

- [ ] **Step 1: Add parser tests before implementation**

Test a fake `ReadableStream` whose chunks split an SSE event between the JSON content and its closing blank line. Assert that `consumeSse` emits ordered `{ event, data }` values, parses JSON data, returns the `complete` payload, and raises the server message for an `error` event or for a stream that ends without `complete`.

Run:

```powershell
cd vue
npm test -- src/features/ai/sseClient.test.js
```

Expected: RED because the parser module does not exist.

- [ ] **Step 2: Implement the parser and fetch API**

Implement `consumeSse(response, onEvent)` with `TextDecoder`, a persistent buffer, CRLF/LF normalization, blank-frame parsing, JSON data parsing, and a final incomplete-frame flush. Implement `aiChatStream(payload, { onEvent, signal } = {})` with `fetch('/api/ai/chat/stream')`, `Content-Type: application/json`, `Accept: text/event-stream`, and the current Pinia token as `Authorization`. For non-2xx responses, parse the existing `{ code, message }` envelope when possible and throw its message. Keep `aiChat` unchanged.

- [ ] **Step 3: Run parser tests to GREEN**

```powershell
npm test -- src/features/ai/sseClient.test.js
```

Expected: all parser tests pass.

### Task 5: Stream the home chat session and update the panel

**Files:**
- Modify: `vue/src/features/ai/useAiChatSession.js`
- Modify: `vue/src/features/ai/useAiChatSession.test.js`
- Modify: `vue/src/components/ai/AiChatPanel.vue`
- Modify: `vue/src/components/ai/AiChatPanel.test.js`

- [ ] **Step 1: Add failing session tests**

Mock `aiChatStream` and add these cases to `useAiChatSession.test.js`:

1. Guest stream sends `{ message, history }`, appends the user immediately, appends/updates one assistant message from two `delta` events, saves the completed exchange locally, and returns `complete` metadata.
2. Authenticated stream sends `{ conversationId, message }` without client history, updates text incrementally, keeps server IDs/sources, and refreshes conversations after completion.
3. A server `error` or rejected stream preserves received partial text, sets `errorMessage`, clears `sending`, and does not save a guest exchange or refresh the authenticated list.

Run:

```powershell
npm test -- src/features/ai/useAiChatSession.test.js
```

Expected: RED because `aiChatStream` and `sendStream` are absent.

- [ ] **Step 2: Implement `sendStream` with the existing identity guards**

Add `sendStream` beside the existing JSON `send`. Reuse the same generation/selection checks and guest-history construction. Insert the user message immediately; create the assistant row on the first `delta` so the existing thinking indicator disappears once text arrives. On `complete`, replace the content with the canonical full reply, attach sources/model/IDs, then save guest history or refresh the authenticated conversation list. If the stream fails, keep a nonempty partial assistant row, remove only empty temporary rows, set the existing error message, and always clear `sending` for the current identity.

- [ ] **Step 3: Switch the home panel to the stream method**

Destructure `sendStream` in `AiChatPanel.vue` and call it from `handleSend`. Keep the input and retry behavior unchanged. Change the message viewport watcher from length-only to a deep/content-aware watcher so it scrolls as delta text grows. Add a focused assertion in `AiChatPanel.test.js` that the panel source uses `sendStream` while the component still exposes the existing header behavior.

- [ ] **Step 4: Run session and component tests to GREEN**

```powershell
npm test -- src/features/ai/useAiChatSession.test.js src/components/ai/AiChatPanel.test.js
```

Expected: all selected tests pass.

### Task 6: Full verification and browser regression

**Files:**
- No additional production files; inspect the complete diff and test output.

- [ ] **Step 1: Run the complete frontend unit suite and production build**

```powershell
cd vue
npm test
npm run build
```

Expected: all Vitest tests pass and Vite exits with code 0.

- [ ] **Step 2: Run the complete backend test suite**

```powershell
cd springboot
mvn test
```

Expected: Maven exits with code 0 and no newly introduced failures.

- [ ] **Step 3: Run the homepage Playwright regression**

```powershell
cd vue
npm run test:e2e -- e2e/home-exam.spec.js
```

Verify that the homepage still renders for guest and role-based users, the send button enters the streaming state, partial assistant text appears before the final response, and the existing JSON endpoint remains usable by any non-home callers.

- [ ] **Step 4: Inspect the final diff and report residual risk**

Run:

```powershell
git diff --check
git status --short
```

Confirm only the intended SSE implementation/test files are changed in addition to the pre-existing worktree modifications. Report any backend environment limitation, such as unavailable DashScope credentials, separately from automated test results.

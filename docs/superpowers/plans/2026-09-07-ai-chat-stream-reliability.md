# 首页 AI 流式问答可靠性修复 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 让首页游客 SSE 在代理空闲等待期间保持连接，并让登录用户在完整回答到达后立即隐藏“正在思考...”状态。

**Architecture:** 在 `AiChatController` 创建 SSE emitter 后用单线程守护调度器每 15 秒发送注释心跳，业务发送与心跳共享 emitter 写入锁，并在 emitter 生命周期结束时取消任务。两个 Nginx 配置为精确流式路径关闭缓冲、关闭缓存并使用 180 秒读写空闲窗口；前端 `sendStream` 在收到完整响应后先结束 `sending`，再刷新登录会话列表。

**Tech Stack:** Spring Boot 3.2 MVC `SseEmitter`, Java 17 `ScheduledExecutorService`, Nginx 1.27, Vue 3, Vitest, JUnit 5/Mockito.

---

## File Map

- Modify: `vue/src/features/ai/useAiChatSession.test.js` — 增加登录流完成后、会话列表刷新 pending 时的失败回归测试。
- Modify: `vue/src/features/ai/useAiChatSession.js` — 在流式响应完整返回后立即置 `sending=false`。
- Modify: `springboot/src/test/java/com/jiakao/ydt/controller/AiChatControllerStreamingTest.java` — 用可注入调度器验证流开始时安排心跳、流结束时取消心跳。
- Modify: `springboot/src/main/java/com/jiakao/ydt/controller/AiChatController.java` — 增加 15 秒 SSE 注释心跳、emitter 生命周期清理和并发写锁。
- Modify: `deploy/nginx.conf` — 为容器部署的精确流式路径关闭缓冲/缓存并使用 180 秒代理窗口。
- Modify: `deploy/host-nginx.conf` — 为宿主机部署的精确流式路径应用相同策略。
- Verify: `vue/src/features/ai/sseClient.js` — 保持现有注释帧忽略逻辑；不增加不必要的解析改动。
- Verify: `docs/superpowers/specs/2026-09-07-ai-chat-stream-reliability-design.md` — 已批准的设计约束，不再扩展范围。

工作区已有大量与本问题无关的未提交改动；执行时只编辑上述文件，不重置、清理或覆盖其他改动。由于这些目标文件本身也包含已有用户改动，代码实现阶段不创建混合提交，最后通过定向 diff 和测试交付工作区结果。

### Task 1: Add the frontend regression test

**Files:**
- Modify: `vue/src/features/ai/useAiChatSession.test.js`

- [ ] **Step 1: Add a test that holds conversation refresh open**

Use the existing `deferred()` helper and append this test after the existing authenticated streaming test:

```js
  it('clears sending before refreshing the authenticated conversation list', async () => {
    const refresh = deferred()
    api.aiChatStream.mockResolvedValue({
      conversationId: 9,
      userMessageId: 31,
      assistantMessageId: 32,
      reply: '完整回答',
      model: 'stream-model',
      sources: [],
    })
    api.aiConversations.mockReturnValue(refresh.promise)
    const session = authenticatedSession()

    const pending = session.sendStream('完成问题')
    await Promise.resolve()
    await Promise.resolve()

    expect(api.aiConversations).toHaveBeenCalledWith({ page: 1, pageSize: 20 })
    expect(session.sending.value).toBe(false)
    expect(session.messages.value).toEqual([
      { id: 31, role: 'user', content: '完成问题' },
      {
        id: 32,
        role: 'assistant',
        content: '完整回答',
        model: 'stream-model',
        sources: [],
      },
    ])

    refresh.resolve({
      items: [{ id: 9, title: '完成问题', messageCount: 2 }],
      total: 1,
    })
    await pending
    expect(session.sending.value).toBe(false)
  })
```

- [ ] **Step 2: Run the focused test and verify the expected RED failure**

Run from `vue`:

```powershell
npm test -- --run src/features/ai/useAiChatSession.test.js -t "clears sending before refreshing"
```

Expected failure: `expected true to be false` at `expect(session.sending.value).toBe(false)`. The failure must be caused by `sendStream` keeping `sending` true while `loadConversationPage` awaits `refresh.promise`.

### Task 2: Fix the frontend terminal state

**Files:**
- Modify: `vue/src/features/ai/useAiChatSession.js:288-329`
- Test: `vue/src/features/ai/useAiChatSession.test.js`

- [ ] **Step 1: Move the terminal state transition before post-completion refresh**

Immediately after the generation guard and before the authenticated selection branch, set `sending` to `false`:

```js
      if (generation !== resetToken) return null
      sending.value = false
      if (authenticated.value && selected !== selectionToken) {
```

Keep the existing `finally` block unchanged so identity reset and thrown stream errors still clear the state. Do not move the state transition before `aiChatStream` returns; a missing `complete` must continue to leave the request in the error path.

- [ ] **Step 2: Run the focused frontend tests**

Run:

```powershell
npm test -- --run src/features/ai/useAiChatSession.test.js src/features/ai/sseClient.test.js src/components/ai/AiChatPanel.test.js
```

Expected: all selected test files pass, including the new pending-refresh regression. The existing partial-stream failure test must still leave the partial assistant message visible, avoid persistence, and reset `sending` through `finally`.

### Task 3: Add a backend heartbeat lifecycle regression test

**Files:**
- Modify: `springboot/src/test/java/com/jiakao/ydt/controller/AiChatControllerStreamingTest.java`

- [ ] **Step 1: Add scheduler and future imports**

Add these imports to the existing controller test:

```java
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.timeout;
```

- [ ] **Step 2: Add the failing lifecycle test**

Add this test after the existing authenticated selection test. It uses a constructor that will be added in the implementation step, so this test must fail to compile before production code is changed:

```java
    @Test
    void schedulesAndCancelsHeartbeatAroundGuestStream() throws Exception {
        OpenAiChatService openAi = mock(OpenAiChatService.class);
        AiConversationChatService conversation = mock(AiConversationChatService.class);
        AiRequestGuard guard = mock(AiRequestGuard.class);
        ScheduledExecutorService heartbeatExecutor = mock(ScheduledExecutorService.class);
        ScheduledFuture<?> heartbeat = mock(ScheduledFuture.class);
        when(heartbeatExecutor.scheduleAtFixedRate(
                any(Runnable.class), eq(15L), eq(15L), eq(TimeUnit.SECONDS)))
                .thenReturn(heartbeat);
        AiChatController controller = new AiChatController(
                openAi, conversation, guard, heartbeatExecutor);
        AiChatRequest request = request();
        CountDownLatch invoked = new CountDownLatch(1);
        doAnswer(invocation -> {
            invoked.countDown();
            return new AiChatResponse("回答", "model");
        }).when(openAi).stream(isNull(), same(request), any());

        controller.stream(request, null);

        assertThat(invoked.await(2, TimeUnit.SECONDS)).isTrue();
        verify(heartbeatExecutor).scheduleAtFixedRate(
                any(Runnable.class), eq(15L), eq(15L), eq(TimeUnit.SECONDS));
        verify(heartbeat, timeout(2_000)).cancel(false);
    }
```

- [ ] **Step 3: Run the focused backend test and verify the expected RED failure**

Run from `springboot`:

```powershell
mvn '-Dtest=AiChatControllerStreamingTest' test
```

Expected failure: test compilation reports that no `AiChatController(OpenAiChatService, AiConversationChatService, AiRequestGuard, ScheduledExecutorService)` constructor exists. Do not change the test to avoid that failure.

### Task 4: Implement heartbeat scheduling and safe emitter writes

**Files:**
- Modify: `springboot/src/main/java/com/jiakao/ydt/controller/AiChatController.java`
- Test: `springboot/src/test/java/com/jiakao/ydt/controller/AiChatControllerStreamingTest.java`

- [ ] **Step 1: Add the daemon scheduler and injectable constructor**

Add the scheduler imports and fields:

```java
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
```

Use a daemon thread so the scheduler does not keep tests or a shutdown JVM alive:

```java
private static final long STREAM_HEARTBEAT_INTERVAL_SECONDS = 15L;
private static final ScheduledExecutorService DEFAULT_HEARTBEAT_EXECUTOR =
        Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "ai-sse-heartbeat");
            thread.setDaemon(true);
            return thread;
        });

private final ScheduledExecutorService heartbeatExecutor;
```

Make the existing three-argument constructor delegate to a package-private four-argument constructor, and make the two compatibility constructors delegate through the same path:

```java
@Autowired
public AiChatController(
        OpenAiChatService openAiChatService,
        AiConversationChatService conversationChatService,
        AiRequestGuard requestGuard) {
    this(openAiChatService, conversationChatService, requestGuard, DEFAULT_HEARTBEAT_EXECUTOR);
}

AiChatController(
        OpenAiChatService openAiChatService,
        AiConversationChatService conversationChatService,
        AiRequestGuard requestGuard,
        ScheduledExecutorService heartbeatExecutor) {
    this.openAiChatService = openAiChatService;
    this.conversationChatService = conversationChatService;
    this.requestGuard = requestGuard;
    this.heartbeatExecutor = heartbeatExecutor;
}

public AiChatController(OpenAiChatService openAiChatService, AiRequestGuard requestGuard) {
    this(openAiChatService, null, requestGuard, DEFAULT_HEARTBEAT_EXECUTOR);
}

public AiChatController(OpenAiChatService openAiChatService) {
    this(openAiChatService, new AiRequestGuard(new AiRateLimitProperties()));
}
```

- [ ] **Step 2: Schedule and cancel one heartbeat per emitter**

In `stream`, schedule the heartbeat before starting the asynchronous provider task. Register emitter callbacks and cancel again in the async `finally` so every termination path is idempotent:

```java
        SseEmitter emitter = new SseEmitter(STREAM_TIMEOUT_MILLIS);
        ScheduledFuture<?> heartbeat = heartbeatExecutor.scheduleAtFixedRate(
                () -> sendHeartbeat(emitter),
                STREAM_HEARTBEAT_INTERVAL_SECONDS,
                STREAM_HEARTBEAT_INTERVAL_SECONDS,
                TimeUnit.SECONDS);
        emitter.onCompletion(() -> heartbeat.cancel(false));
        emitter.onTimeout(() -> heartbeat.cancel(false));
        emitter.onError(error -> heartbeat.cancel(false));
        Map<String, String> requestContext = MDC.getCopyOfContextMap();
        CompletableFuture.runAsync(() -> {
            if (requestContext == null || requestContext.isEmpty()) {
                MDC.clear();
            } else {
                MDC.setContextMap(requestContext);
            }
            try {
                streamAsync(user, req, emitter);
            } finally {
                heartbeat.cancel(false);
                MDC.clear();
            }
        });
        return emitter;
```

- [ ] **Step 3: Add the comment-frame sender and serialize emitter writes**

Add a heartbeat sender that treats an already-closed emitter as a terminal condition, and use the same monitor in business event writes:

```java
    private void sendHeartbeat(SseEmitter emitter) {
        try {
            synchronized (emitter) {
                emitter.send(SseEmitter.event().comment("keep-alive"));
            }
        } catch (IOException | IllegalStateException ignored) {
            emitter.complete();
        }
    }

    private void sendEvent(SseEmitter emitter, String name, Object data) {
        try {
            synchronized (emitter) {
                emitter.send(SseEmitter.event().name(name).data(data));
            }
        } catch (IOException e) {
            throw new ClientDisconnectedException(e);
        }
    }
```

Do not change the existing event names, provider selection, error messages, or persistence calls. The browser parser already ignores lines beginning with `:`, so no `sseClient.js` production change is needed.

- [ ] **Step 4: Run the focused backend tests and verify GREEN**

Run:

```powershell
mvn '-Dtest=AiChatControllerStreamingTest,AiConversationChatServiceTest,OpenAiChatServiceStreamingTest' test
```

Expected: all 11 focused backend tests pass. In particular, guest and authenticated streams still select their existing service, provider chunks still concatenate, and the heartbeat future is cancelled after the stream task completes.

### Task 5: Configure the streaming proxy path

**Files:**
- Modify: `deploy/nginx.conf`
- Modify: `deploy/host-nginx.conf`

- [ ] **Step 1: Add the exact streaming location to the container config**

Insert this location before the existing generic `/api/` location in `deploy/nginx.conf`, preserving the existing backend headers and using the container upstream:

```nginx
    location = /api/ai/chat/stream {
        proxy_pass http://backend:8080;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_buffering off;
        proxy_cache off;
        proxy_read_timeout 180s;
        proxy_send_timeout 180s;
    }
```

- [ ] **Step 2: Add the exact streaming location to the host config**

Insert the same location in `deploy/host-nginx.conf`, using the host upstream:

```nginx
    location = /api/ai/chat/stream {
        proxy_pass http://127.0.0.1:8080;
        proxy_http_version 1.1;
        proxy_set_header Host $host;
        proxy_set_header X-Real-IP $remote_addr;
        proxy_set_header X-Forwarded-For $proxy_add_x_forwarded_for;
        proxy_set_header X-Forwarded-Proto $scheme;
        proxy_buffering off;
        proxy_cache off;
        proxy_read_timeout 180s;
        proxy_send_timeout 180s;
    }
```

Do not change the existing generic `/api/` or frontend `/` locations; the exact match takes precedence only for the SSE endpoint.

- [ ] **Step 3: Validate both Nginx configurations**

Prefer the same Nginx image used by deployment:

```powershell
$containerConfig = (Resolve-Path 'deploy/nginx.conf').Path
$hostConfig = (Resolve-Path 'deploy/host-nginx.conf').Path
docker run --rm --mount "type=bind,source=$containerConfig,target=/etc/nginx/conf.d/default.conf,readonly" nginx:1.27-alpine nginx -t
docker run --rm --mount "type=bind,source=$hostConfig,target=/etc/nginx/conf.d/default.conf,readonly" nginx:1.27-alpine nginx -t
```

Expected: both commands report `syntax is ok` and `test is successful`. If Docker is unavailable, run these deterministic text assertions instead and record the limitation:

```powershell
foreach ($path in @('deploy/nginx.conf', 'deploy/host-nginx.conf')) {
    $content = Get-Content -Raw -LiteralPath $path
    foreach ($directive in @(
        'location = /api/ai/chat/stream',
        'proxy_buffering off;',
        'proxy_cache off;',
        'proxy_read_timeout 180s;',
        'proxy_send_timeout 180s;'
    )) {
        if ($content.IndexOf($directive, [System.StringComparison]::Ordinal) -lt 0) {
            throw "$path is missing $directive"
        }
    }
}
```

### Task 6: Verify the existing SSE parser contract

**Files:**
- Verify: `vue/src/features/ai/sseClient.js`
- Verify: `vue/src/features/ai/sseClient.test.js`

- [ ] **Step 1: Confirm comment frames remain invisible to callers**

The parser already skips lines beginning with `:` in `parseEventFrame`, which is the required behavior for the backend heartbeat. Run the existing parser tests after the backend change; no parser production edit is expected:

```powershell
npm test -- --run src/features/ai/sseClient.test.js
```

Expected: the three existing tests pass, including the normal `complete` event and the missing-`complete` failure. If a new regression test is needed during execution, add this contract case before changing parser code and verify that it passes without modifying the parser:

```js
  it('ignores SSE keep-alive comments before the complete event', async () => {
    const events = []
    const result = await consumeSse(responseFrom([
      ': keep-alive\n\n',
      'event: complete\ndata: {"reply":"完成","sources":[]}\n\n',
    ]), (event) => events.push(event))

    expect(events).toEqual([
      { event: 'complete', data: { reply: '完成', sources: [] } },
    ])
    expect(result).toEqual({ reply: '完成', sources: [] })
  })
```

This is a characterization test for already-correct parser behavior; the production RED/GREEN cycle applies to the frontend state and backend heartbeat changes above.

### Task 7: Run the complete verification set

**Files:**
- Verify all modified files listed in the File Map.

- [ ] **Step 1: Run focused frontend tests and production build**

From `vue`:

```powershell
npm test -- --run src/features/ai/sseClient.test.js src/features/ai/useAiChatSession.test.js src/components/ai/AiChatPanel.test.js
npm run build
```

Expected: all selected tests pass and Vite reports a successful production build. The build may print existing Sass deprecation notices; it must not report a compilation error.

- [ ] **Step 2: Run focused and full backend tests**

From `springboot`:

```powershell
mvn '-Dtest=AiChatControllerStreamingTest,AiConversationChatServiceTest,OpenAiChatServiceStreamingTest' test
mvn test
```

Expected: both commands finish with `BUILD SUCCESS` and no test failures.

- [ ] **Step 3: Inspect only the task diff and verify no unrelated files changed**

From the repository root:

```powershell
git diff --check -- springboot/src/main/java/com/jiakao/ydt/controller/AiChatController.java springboot/src/test/java/com/jiakao/ydt/controller/AiChatControllerStreamingTest.java vue/src/features/ai/useAiChatSession.js vue/src/features/ai/useAiChatSession.test.js deploy/nginx.conf deploy/host-nginx.conf
git status --short -- springboot/src/main/java/com/jiakao/ydt/controller/AiChatController.java springboot/src/test/java/com/jiakao/ydt/controller/AiChatControllerStreamingTest.java vue/src/features/ai/useAiChatSession.js vue/src/features/ai/useAiChatSession.test.js deploy/nginx.conf deploy/host-nginx.conf
```

Expected: no whitespace errors; only the six implementation/test/config paths appear from this task. Do not stage or revert unrelated pre-existing changes.

## Execution Notes

- The design document was reviewed and committed separately as `d5cc662`; do not amend or rewrite that commit.
- Do not add a client fallback that persists partial content when `complete` is absent.
- Do not change `OpenAiChatService` provider parsing, `AiConversationChatService` persistence, rate limits, or the old JSON endpoint.
- Because relevant files already contain user changes, leave the implementation changes in the existing worktree after verification instead of creating a commit that would bundle unrelated edits.

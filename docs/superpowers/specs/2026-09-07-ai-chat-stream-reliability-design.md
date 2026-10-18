# 首页 AI 流式问答可靠性修复设计

## 背景与问题

首页普通 AI 问答已经使用 `POST /api/ai/chat/stream`。当前有两个可观察问题：

1. 游客请求偶发收到 `流式响应未完成`。
2. 登录用户的模型回复已经显示完成后，界面仍短暂显示一条空的 `正在思考...`。

根因调查确认：

- 部署 Nginx 的 `/api/` 代理读超时是 60 秒，而后端 SSE emitter 的总超时是 120 秒。RAG 或模型首段输出等待超过代理连续无数据空闲窗口时，浏览器收到一个没有 `complete` 事件的结束流，前端按协议正确报告 `流式响应未完成`。
- 前端 `useAiChatSession.sendStream` 在 `aiChatStream` 收到 `complete` 后，还会等待登录会话列表刷新；`sending` 直到整个方法的 `finally` 才置为 `false`，所以刷新期间仍渲染“正在思考...”占位。

## 目标与非目标

### 目标

- 在代理存在空闲读超时的情况下，让首页 SSE 在等待模型首段输出期间保持连接可用。
- 确保心跳不会改变现有 `start`、`delta`、`complete`、`error` 业务事件协议。
- 登录用户在收到完整回复后立即结束回答中状态，不受会话列表刷新耗时影响。
- 保留“没有 `complete` 就不保存”的完整性约束。

### 非目标

- 不改变旧的 `POST /api/ai/chat` JSON 接口。
- 不把缺失 `complete` 的半截回答当作成功结果。
- 不改变 RAG、角色权限、会话归属或消息持久化规则。
- 不把独立的驾考建议 Agent 接口改造成 SSE。

## 方案与取舍

已比较三种方案：

1. 只提高 Nginx 超时并关闭缓冲。改动最少，但无法覆盖其他部署网关或客户端链路上的更短空闲超时。
2. 后端发送 SSE 心跳，同时为流接口配置专用代理参数，并在前端拆分“回答完成”和“会话列表刷新”状态。该方案覆盖当前根因和常见代理链路差异，且不接受不完整回答，作为本次方案。
3. 前端缺少 `complete` 时保存已收到的增量文本。虽然能避免错误提示，但会掩盖断流并污染游客本地历史或登录会话，因此拒绝。

## 设计

### 后端 SSE 保活

在 `AiChatController` 的流接口创建 emitter 后启动固定间隔的保活任务，间隔为 15 秒。保活帧使用 SSE 注释帧，例如 `: keep-alive`，不携带业务数据；现有前端解析器会忽略注释帧。

业务流和保活流共享 emitter 写入锁，避免两个线程同时写响应。emitter 完成、报错或超时时取消保活任务；保活写入失败时结束 emitter，让正常的客户端断开处理收敛到现有流程。现有异步 provider 调用、业务事件发送和错误脱敏保持不变。

### 代理配置

在 `deploy/nginx.conf` 与 `deploy/host-nginx.conf` 为精确路径 `/api/ai/chat/stream` 增加流式代理配置：

- `proxy_buffering off`，使增量和心跳及时透传。
- `proxy_cache off`，避免流响应被缓存。
- `proxy_read_timeout 180s` 与 `proxy_send_timeout 180s`，使代理连续无数据空闲窗口大于后端当前 120 秒 emitter 窗口。
- 复用现有 Host、真实 IP 和转发协议请求头。

普通 `/api/` 请求继续使用现有代理规则。

### 前端回答状态

在 `useAiChatSession.sendStream` 中，`aiChatStream` 正常返回 `complete` 响应后立即将 `sending` 置为 `false`，再执行登录会话列表刷新。`finally` 仍保留作为异常和身份切换兜底。

这样回答占位只表示模型流尚未完成；列表刷新继续使用既有 `conversationsLoading`，不会再复用回答中状态。游客本地保存仍在完整流结束后执行。

## 数据流

```text
浏览器 fetch
    |
    v
Nginx /api/ai/chat/stream
    | 关闭代理缓冲，转发业务帧和每 15 秒心跳
    v
AiChatController
    | 异步 provider 调用 + emitter 写锁
    v
DashScope SSE

业务结束: complete -> 浏览器结束 sending -> 登录用户刷新会话列表
异常/断流: error 或无 complete -> 不持久化半截回复
```

## 错误处理与生命周期

- provider 正常返回并产生 `complete`：发送完整业务结果，完成 emitter，取消心跳。
- provider 返回业务异常：发送现有脱敏 `error` 事件，完成 emitter，取消心跳。
- 浏览器或代理断开：写入失败按客户端断开处理，取消心跳，不保存未完成回复。
- emitter 超时：取消心跳并关闭连接；客户端因没有 `complete` 保持失败语义。
- Nginx 只为流式精确路径关闭缓冲和调整超时，不影响其他接口响应。

## 测试与验证

### 前端

- 保留现有 SSE 分帧、业务事件和缺失 `complete` 测试。
- 增加登录流测试：让会话列表刷新保持 pending，断言 `aiChatStream` 完成后 `sending` 已为 `false`，刷新完成后仍保留完整消息。
- 增加心跳注释帧测试，确认不会触发错误或改变完成事件结果。

### 后端

- 增加 controller 流生命周期测试，确认流任务开始后启动保活、正常完成后取消保活，并保持 guest/authenticated 服务选择不变。
- 保留 provider SSE、登录持久化和失败不保存测试。

### 构建与部署配置

- 运行相关 Vitest 测试。
- 运行相关 Maven 测试。
- 运行前端生产构建。
- 对两个 Nginx 配置执行文本/语法检查，确认只为流式路径启用关闭缓冲和 180 秒超时。

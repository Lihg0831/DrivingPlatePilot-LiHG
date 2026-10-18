# 首页 AI 对话 SSE 流式输出设计

## 目标

在不破坏现有 `POST /api/ai/chat` JSON 接口的前提下，为首页普通 AI 对话增加游客和登录用户都可用的 SSE 流式输出。用户发送消息后，前端应在模型生成过程中逐步显示回复，完成后继续使用现有游客本地历史或登录用户会话持久化。

## 范围

- 新增 `POST /api/ai/chat/stream` 流式接口。
- 游客请求继续携带 `message`、`subject` 和最近的 `history`。
- 登录用户请求继续携带 `conversationId`、`message` 和 `subject`；服务端从数据库读取可信历史。
- 保留现有 `POST /api/ai/chat` 及其 JSON 行为，不要求已有非流式调用迁移。
- 只改首页普通聊天；学员驾考建议 Agent 的独立接口不纳入本次流式化。

## 方案

后端使用 Spring MVC `SseEmitter` 暴露流接口。聊天服务构建与普通请求相同的系统提示、角色上下文和 RAG 证据，然后向 DashScope OpenAI 兼容接口发送 `stream: true` 的请求。上游 SSE 的 `choices[0].delta.content` 被转换为本项目自己的事件。

事件协议如下：

```text
event: start
data: {"conversationId":123}

event: delta
data: {"content":"部分文本"}

event: complete
data: {"reply":"完整文本","model":"qwen-plus","sources":[],"conversationId":123,...}

event: error
data: {"message":"可展示的错误信息"}
```

`start` 仅在登录用户会话已创建或确认后发送；游客可收到空会话元数据。`complete` 发送现有 `AiChatResponse` 的流式结果及登录会话持久化后的消息 ID。`error` 只发送脱敏后的业务错误。

登录用户的整轮消息只在上游正常完成且本地收到完整回复后保存；游客只在 `complete` 后写入浏览器本地历史。发生中断时前端保留已显示的部分文本并展示错误，但服务端不保存半截 AI 回复。

## 前端行为

`useAiChatSession` 增加流式发送方法，使用带 Authorization 的 `fetch`，读取 `ReadableStream` 并按空行拆分 SSE 帧。发送时立即插入用户消息和空的 assistant 消息，`delta` 到达时就地更新 assistant 内容；`complete` 时补齐来源、模型、会话及消息 ID，并执行现有会话列表刷新或游客历史保存。

旧的 `send` 方法和 Axios JSON API 保留，流式方法只由首页聊天面板使用。流请求期间复用现有 `sending` 状态，按钮保持禁用；网络断开、非 2xx 响应、服务端 `error` 事件和无 `complete` 事件都进入现有错误展示路径。

## 安全与兼容性

- DashScope API Key 只保留在后端，浏览器不得直连 DashScope。
- 登录流接口复用现有 `AiRequestGuard`、角色上下文和会话归属校验。
- 流接口使用 `text/event-stream`，关闭时清理 emitter；客户端取消或断开不影响旧 JSON 接口。
- 上游流解析只接受受支持的 `delta.content` 和 `[DONE]`，忽略无文本控制帧。

## 验证

- 后端测试上游 SSE 多帧、分片 JSON、`[DONE]`、错误状态及完整回复回调。
- 后端测试游客流请求和登录用户流请求的历史/会话持久化边界。
- 前端测试增量文本拼接、完成元数据、游客本地保存、登录会话刷新和错误状态。
- 运行前端单元测试、后端测试以及生产构建；必要时补充首页浏览器回归。

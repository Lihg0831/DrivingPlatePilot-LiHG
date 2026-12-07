# ADR-0002：HTTP 200 统一业务信封响应契约

- **状态**：已采纳（Accepted）
- **日期**：2026-12-07
- **关联规格**：`SPEC-02B`（FR-2B-05 / AC-2B-09）

## 背景

驾考一点通所有常规业务 JSON API 在设计初期即采用“HTTP 状态码固定为 `200 OK` + 响应体统一信封 `R<T>` 承载业务状态码”的风格。认证失败（`401`）、权限不足（`403`）、参数校验失败（`400`）、资源不存在（`404`）、数据冲突（`409`）及未捕获服务端异常（`500`）均以 HTTP `200` 返回，并在 JSON 体内的 `code` 字段表达具体状态。

在重构与安全加固过程中，常会讨论是否应将 `401`/`403` 等错误改为标准非 200 HTTP 状态码。由于前端 Axios 拦截器、Agent 异步会话轮询逻辑以及全量前后端自动化测试已深度绑定该契约，未经协调地修改 HTTP 状态码会破坏现有客户端的错误分类与重试行为。

## 决策

1. **保留 HTTP `200` + `R<T>` 统一信封作为业务 REST 接口（`/api/**`）的既有稳定契约**。在本阶段及后续同大版本迭代中，不将 `401`/`403`/`400`/`404`/`409`/`500` 等业务或鉴权错误随意改为非 200 HTTP 状态码。
2. 后端与前端必须共同遵守以下信封结构与错误区分规则。

## 契约规范（代码实证）

### 1. 统一信封与状态码枚举

定义于 `com.jiakao.ydt.common.R` 与 `com.jiakao.ydt.common.ResultCode`：

```json
{
  "code": 0,
  "message": "成功",
  "data": {}
}
```

标准 `ResultCode` 码值：

| `code` | 枚举常量 | 语义 |
| --- | --- | --- |
| `0` | `SUCCESS` | 请求成功，`data` 承载业务载荷 |
| `400` | `BAD_REQUEST` | 请求参数校验失败或非法输入 |
| `401` | `UNAUTHORIZED` | 未登录、令牌无效或用户名密码错误 |
| `403` | `FORBIDDEN` | 已登录但无权访问目标资源或角色不匹配 |
| `404` | `NOT_FOUND` | 目标资源不存在 |
| `409` | `CONFLICT` | 数据冲突（如并发预约冲突、唯一键冲突） |
| `500` | `SERVER_ERROR` | 服务器内部未预期异常 |

### 2. 后端统一出口

- `com.jiakao.ydt.common.exception.GlobalExceptionHandler`：对 `BusinessException`、`MethodArgumentNotValidException`、`BindException`、`BadCredentialsException`、`AccessDeniedException` 与兜底 `Exception` 均声明 `@ResponseStatus(HttpStatus.OK)` 并返回 `R.fail(...)`。
- `com.jiakao.ydt.config.SecurityConfig`：Spring Security 的 `authenticationEntryPoint` 与 `accessDeniedHandler` 均显式设置 `res.setStatus(200)`，并以 `application/json;charset=UTF-8` 输出 `R.fail(ResultCode.UNAUTHORIZED)` / `R.fail(ResultCode.FORBIDDEN)`。

### 3. 前端消费契约

`vue/src/api/request.js` 的响应拦截器依赖本契约完成两项关键判定：

1. **鉴权失效处理**：当 `body.code === 401` 时清空登录态并跳转登录页。
2. **确定性边界错误 vs. 可重试传输错误**：
   - 收到 HTTP 200 且 `body.code !== 0` 时，拦截器构造带**数字类型 `error.code`** 的 `envelopeError(body.code, body.message, res.status)` 并 reject；调用方（如 `useAgentRunSession.js`）据此判定为服务端确定性拒绝，立即收敛为终态失败，不再重试。
   - 仅当传输层失败（断网、超时、网关 502/504 等，无数字信封 `code`，axios `err.code` 为字符串如 `'ERR_NETWORK'`）时，才视为瞬时错误并按策略处理。

## 明确例外（不走 `R<T>` 信封的端点）

以下端点因协议或基础设施约定，明确遵循标准 HTTP/流式语义，不套用 `R<T>` 信封：

1. **健康检查与信息端点**（`/api/actuator/health`、`/api/actuator/info`）：遵循 Spring Boot Actuator 标准（健康返回 HTTP `200` + `{"status":"UP"}`，不健康返回 HTTP `503`），供 Docker Compose healthcheck 与负载均衡探针直接消费。
2. **流式问答接口**（`POST /api/ai/chat/stream`）：`Content-Type: text/event-stream`（SSE），通过具名事件（`meta`/`delta`/`complete`/`error`）与流终止信号传达结果。
3. **二进制文件下载接口**（如报表 Excel 导出，`responseType: 'blob'`）：直接返回二进制字节流与文件头。

## 影响与约束

- **正面**：避免大面积破坏现有 Vue 页面、Axios 拦截器与端到端测试；前后端对“业务拒绝”与“网络/网关故障”的区分边界清晰。
- **负面**：仅依赖 HTTP 状态码的通用反向代理日志或 APM 仪表盘无法直接从 `200` 中区分业务错误率，需结合后端应用日志、结构化审计字段或按 `code` 统计指标进行观测。
- **新增接口规范**：所有新增业务 JSON 接口必须返回 `R<T>`，错误通过抛出 `BusinessException(code, message)` 或 Spring Security 注解交由统一出口封装；不得在个别 Controller 中混用 `ResponseEntity.status(401/403)`。
- **未来演进路径**：若未来确需切换为标准 RESTful HTTP 状态码，必须以新版本路由前缀（如 `/api/v2/**`）或经前后端与监控同步评审的大版本变更完成，不得在现有 `/api/**` 上局部偷换。

## 参考

- `springboot/src/main/java/com/jiakao/ydt/common/R.java`
- `springboot/src/main/java/com/jiakao/ydt/common/ResultCode.java`
- `springboot/src/main/java/com/jiakao/ydt/common/exception/GlobalExceptionHandler.java`
- `springboot/src/main/java/com/jiakao/ydt/config/SecurityConfig.java`
- `vue/src/api/request.js`
- `docs/refactor-specs/03-阶段2B-应用架构与运维.md`（FR-2B-05）

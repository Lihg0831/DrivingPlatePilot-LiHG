# ADR-0001：单实例架构边界与水平扩展前置条件

- **状态**：已采纳（Accepted）
- **日期**：2026-12-07
- **关联规格**：`SPEC-02B`（FR-2B-05 / AC-2B-09）

## 背景

驾考一点通后端（`jiakao-ydt-server`）是一个运行在单一 Spring Boot 进程内的单体应用，在当前生产部署编排（`deploy/docker-compose.yml`）中以单实例容器运行（`mem_limit: 448m`），同时承载业务 CRUD、首页 RAG 流式问答（SSE）以及四角色 Supervisor + 专家图 Agent 编排。

为了控制运维复杂度与轻量 ECS 资源开销，系统在多个关键子模块中采用了**进程内状态（in-process state）**。如果在不满足前置条件的情况下直接将后端扩展为多实例（`replicas > 1`），会引发限流失效、异步并发失控、配置缓存不一致与流式连接中断等隐蔽故障。

## 决策

1. **当前部署架构明确限定为单实例后端**。在完成下述全部水平扩展前置条件前，禁止在生产环境中以多实例（`replicas > 1`）方式运行 `backend` 服务。
2. 所有新增功能在设计阶段默认遵循单实例假设；若引入新的进程内有状态组件，必须在本文档补充登记并列出对应的多实例改造要求。

## 当前进程内状态清单

以下组件依赖单进程内存状态（均经代码核对确认）：

| 组件 | 代码位置 | 当前进程内状态 | 多实例下直接扩容的失效模式 |
| --- | --- | --- | --- |
| 异步 Agent 准入与执行池 | `com.jiakao.ydt.agent.graph.async.AgentGraphAsyncExecutor` | 进程内 `Semaphore`（容量 `workers + queueCapacity`，默认 `4 + 8 = 12`）、有界 `ThreadPoolExecutor`（`ArrayBlockingQueue` + `AbortPolicy`）与 `inFlight` `ConcurrentHashMap.newKeySet()` | 总并发与排队上限放大 $N$ 倍，容易击穿上游模型限额与数据库；滚动重启或单节点退出时的在途任务收口互不可见 |
| 图模型调用并发池 | `com.jiakao.ydt.agent.graph.runtime.AgentModelInvoker` | 静态有界 `ThreadPoolExecutor`（`CallerRunsPolicy`） | 上游 LLM 并发按实例数倍增，缺乏全局并发封顶 |
| AI 请求限流器 | `com.jiakao.ydt.ai.AiRequestGuard` | 进程内 `ConcurrentHashMap<BucketKey, WindowCounter>` 固定窗口计数器 | 同一用户/游客请求分散到 $N$ 个实例后，实际允许频次放大至 $N$ 倍 |
| 业务读缓存 | `com.jiakao.ydt.config.RedisCacheConfig` | 本地默认 `SPRING_CACHE_TYPE=simple`（JVM 内存）；生产 Compose 显式启用 `SPRING_CACHE_TYPE=redis` | 若误用 `simple`，各实例缓存与驱逐互不同步，产生脏读 |
| 动态模型客户端缓存 | `com.jiakao.ydt.agent.modelconfig.AgentModelClientCache` | 进程内有界 LRU `LinkedHashMap<CacheKey, ChatModel>`，由 `AgentModelConfigService` 在本地更新/轮换后调用 `invalidateKeyVersion` 清理 | 实例 A 修改模型配置或轮换主密钥后，实例 B 的内存缓存不会收到驱逐事件，可能继续复用旧客户端或旧凭证 |
| 首页 AI 问答 SSE 流 | `com.jiakao.ydt.controller.AiChatController` | 长连接 `SseEmitter` + 本地 `ThreadPoolExecutor`（`/api/ai/chat/stream`） | 无粘性路由或无状态断线重连协议时，上游负载均衡切换节点会中断长连接；单节点摘流需等待 `stop_grace_period` |
| 启动期数据库迁移 | `spring.flyway` | 启动时自动执行 `classpath:db/migration` | 多实例并发启动依赖 MySQL 表锁串行化，容易出现锁等待超时或部分实例旧代码先起 |

## 水平扩展前置条件（扩容门禁）

在将 `backend` 扩展至多实例前，必须逐项完成以下改造并通过多实例集成验证：

1. **异步 Agent 调度外置化**：
   - 将 `AgentGraphAsyncExecutor` 的进程内 `Semaphore` + `ArrayBlockingQueue` 替换为分布式任务队列（如 Redis Stream / 消息队列，或基于数据库的租约 + 心跳抢占队列），并实现全局并发配额与跨节点过期任务恢复。
2. **分布式限流**：
   - 将 `AiRequestGuard` 的内存窗口计数迁移至 Redis 原子计数（Lua 脚本 `INCR` + `EXPIRE` 或令牌桶），确保用户级与游客级配额在多实例间共享。
3. **强制共享缓存与跨节点缓存失效**：
   - 生产环境强制 `SPRING_CACHE_TYPE=redis` 并通过启动检查禁止回退为 `simple`；
   - 为 `AgentModelClientCache` 引入基于数据库修订号/密钥版本的缓存键校对或 Redis Pub/Sub 广播失效机制，确保任意节点保存模型配置后全集群即时收敛。
4. **SSE 与网关层适配**：
   - Nginx/LB 层明确流式接口超时与优雅下线策略，确保滚动发布期间在途 SSE 连接可平滑结束或由前端重连。
5. **迁移与发布解耦**：
   - 将 Flyway 迁移前移为独立的预发布任务（Init Container 或 CI/CD 迁移步骤），应用实例启动时不再并发竞争 schema 迁移锁。

## 影响

- **正面**：在当前单机 ECS 资源约束下保持架构简单、可观测且无额外中间件负担；团队对扩容红线有清晰共识，避免盲目加副本引入难以复现的并发问题。
- **负面**：单实例存在发布短窗（重启期间服务不可用），且吞吐上限受限于单机 CPU/内存与 `AgentGraphAsyncExecutor` 池容量。

## 参考

- `deploy/docker-compose.yml`
- `docs/refactor-specs/03-阶段2B-应用架构与运维.md`（FR-2B-05）
- `docs/ops/agent-model-key-rotation-runbook.md`

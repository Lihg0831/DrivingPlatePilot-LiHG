# ADR-0001：单实例架构边界与水平扩展前置条件

- **状态**：已采纳并演进至多实例协同就绪（包 6 SPI + Redis 闭环，2027-01-01 刷新）
- **原定日期**：2026-12-07
- **最近刷新**：2027-01-01（商用 SaaS 演进 · 包 6）
- **关联规格**：`SPEC-02B`（FR-2B-05 / AC-2B-09）、`SPEC-S6`（AC-S6-10 / AC-S6-11 / AC-S6-12）

## 背景

驾考一点通后端（`jiakao-ydt-server`）是一个运行在单一 Spring Boot 进程内的模块化单体应用，在当前默认 Docker Compose 编排（`deploy/docker-compose.yml`）中以单实例容器运行（`mem_limit: 448m`），同时承载业务 CRUD、首页 RAG 流式问答（SSE）、四角色 Supervisor + 专家图 Agent 编排、实时双向 IM（WebSocket）、站内预警提醒中心（SSE）、全站微观 AI 副驾驶以及教务计费/支付流水线。

为了兼顾轻量单机零外部中间件一键开发测试与真实生产多副本横向扩展，系统自 2026-12-07 起逐步沉淀了一批进程内状态组件，并在**商用 SaaS 演进 · 包 6（2027-01-01）**中通过商用 SPI 抽象 + 可选 Redis 7 分布式实现（`APP_SCALING_REDIS_ENABLED=true`，无 Redis 时自动零报错降级进程内行为）关闭了核心跨节点阻塞项。

## 决策

1. **双模式运行契约（单机零依赖开发 vs. 多实例 Redis 协同生产）**：
   - 本地开发 / CI 测试默认 `APP_SCALING_REDIS_ENABLED=false`、`SPRING_CACHE_TYPE=simple`，不依赖实时 Redis 服务即可启动并全量回归；
   - 多实例生产部署（`replicas > 1`）**必须**启用 `APP_SCALING_REDIS_ENABLED=true` 与 `SPRING_CACHE_TYPE=redis` 并接入共享 Redis 7、共享 S3/MinIO 对象存储与共享 Qdrant 向量库，同时满足文末"剩余多实例外部部署边界"要求。
2. **新增有状态组件登记红线**：所有后续新增功能若引入进程内状态（连接注册表、限流计数器、本地缓存、异步执行队列或锁），必须在本 ADR 补充登记，并优先复用 `RealtimeFanout`、`RateLimitCounterStore`、`AgentAsyncQueueCoordinator` 或 `StringRedisTemplate`（带 30s 熔断冷却）设计。

## 全站进程内状态清单与包 6 闭环状态（2027-01-01 核验）

### 一、已通过包 6 SPI / Redis 实现多实例闭环的状态组件

| 组件 | 代码位置 | 原进程内状态 | 多实例直接扩容失效模式 | 包 6 闭环状态与实现机制 |
| --- | --- | --- | --- | --- |
| 异步 Agent 准入、执行池与租约恢复 | `com.jiakao.ydt.agent.graph.async.AgentGraphAsyncExecutor`、`AgentLeaseRecoveryScheduler` | 进程内 `Semaphore`（默认 `4 + 8 = 12`）、`ArrayBlockingQueue(8)` 与 `inFlight` | 全局并发按 $N$ 倍放大；单节点宕机后 `RUNNING` 任务永久滞留 | **已闭环**：新增 `AgentAsyncQueueCoordinator` SPI 与 `RedisAgentAsyncQueueCoordinator`（Redis ZSet + Lua 原子抢占全局槽位）；`V20261235` 新增 `biz_ai_agent_run.lease_owner`/`lease_heartbeat_at`/`lease_expires_at`（`@TableField(select = false)`）+ 10s 守护续约心跳（覆盖排队与 120s 异步运行预算）+ 30s 过期孤儿任务自动回收 |
| AI 请求限流器 | `com.jiakao.ydt.ai.AiRequestGuard` | 进程内 `ConcurrentHashMap<BucketKey, WindowCounter>` 固定窗口计数 | 用户/游客请求落到 $N$ 个实例后实际频次放大 $N$ 倍 | **已闭环**：统一接入 `RateLimitCounterStore`（与非 AI 限流共享 `RedisLuaRateLimitCounterStore`），保留现有构造器兼容并在无 Redis 时回落 `InMemoryRateLimitCounterStore` |
| 非 AI 公共与高频写限流 | `com.jiakao.ydt.security.ratelimit.PublicRateLimitGuard`、`InMemoryRateLimitCounterStore` | `InMemoryRateLimitCounterStore` 本地滑动/固定窗口计数 | 多实例下登录、注册、验证码、支付发起、订单创建等限流配额分散失效 | **已闭环**：新增 `@Primary` `RedisLuaRateLimitCounterStore`（`APP_SCALING_REDIS_ENABLED=true` 时启用，Lua 脚本单次 RTT 原子执行 `INCR` + `PEXPIRE`，故障 30s 冷却回退本地计数） |
| 实时聊天 WebSocket 会话与踢线广播 | `com.jiakao.ydt.chat.ws.ChatWsSessionRegistry`、`ChatRealtimeBroadcaster` | 进程内 `sessionsByIdentity`、`onlineIdentities` 与 `pendingOfflineTasks`（10s 防闪断宽限） | 消息仅推送到当前节点连接的标签页；停用/改密踢线无法触达其他节点连接 | **已闭环**：抽象 `com.jiakao.ydt.realtime.RealtimeFanout` SPI，`RedisPubSubRealtimeFanout` 通过 Redis Pub/Sub（`ydt:rt:chat:frame` / `ydt:rt:chat:evict`）跨节点广播消息帧与踢线事件；注：单用户 10s 离线宽限定时器仍驻留断线当节点 |
| 站内预警与提醒中心 SSE | `com.jiakao.ydt.alert.sse.AlertSseHub`、`AlertNotificationService` | 进程内有界 `SseEmitter` 订阅表（全局 128 / 单用户 2） | 业务线程在实例 A 生成提醒，订阅在实例 B 的用户无法实时收到 `alert.new` / `alert.unread` | **已闭环**：接入 `RealtimeFanout`（`ydt:rt:alert:new` / `ydt:rt:alert:unread`），任意节点产生提醒或未读变更均扇出至全集群对应用户在线 SSE 连接 |
| 动态模型客户端缓存 | `com.jiakao.ydt.agent.modelconfig.AgentModelClientCache`、`AgentModelConfigService` | 进程内有界 LRU `LinkedHashMap<CacheKey, ChatModel>`（容量 64） | 实例 A 修改模型配置或轮换主密钥后，实例 B 内存仍可能短暂驻留旧客户端连接池 | **已闭环**：新增 `AgentModelCacheInvalidator`，保存配置或密钥轮换后经 Redis Pub/Sub（`ydt:agent:model-cache:evict`）全节点广播驱逐，结合 `CacheKey` 修订号与 `keyVersion` 双重校对 |
| 业务读缓存 | `com.jiakao.ydt.config.RedisCacheConfig` | 本地默认 `SPRING_CACHE_TYPE=simple`（JVM 内存） | 误用 `simple` 导致多实例缓存与驱逐互不同步 | **已闭环**：生产 Compose 默认 `SPRING_CACHE_TYPE=redis` 共享缓存；多实例发布须保持 `redis` |
| 聊天与安全瞬态状态存储 | `com.jiakao.ydt.chat.service.ChatStateStore`、`com.jiakao.ydt.security.state.SecurityStateStore` | WS 一次性 Ticket、游客频控、图形验证码、防爆破锁定、邮箱重置码 | 若不共享 Redis，验证码/WS Ticket 在跨节点校验时失败 | **已闭环（既有 Redis 优先）**：`StringRedisTemplate` 可用时统一写 Redis TTL/原子计数，不可用时 30s 冷却回退本地 `ConcurrentHashMap` |
| 高频表生命周期归档锁 | `com.jiakao.ydt.lifecycle.TableLifecycleArchiverService`、`TableLifecycleScheduler` | 本地 `AtomicBoolean` 单机防重入 | 多实例凌晨 03:30 同时触发 `biz_ai_agent_run` / `biz_chat_message` 等 5 表分批归档清理 | **已闭环**：启用 Redis 时使用 `SET key val NX EX 600` 分布式抢占执行权，确保同周期全集群仅单一节点执行 |

### 二、仍保持有界进程内状态或短期最终一致的局部组件（已评估多实例影响）

| 组件 | 代码位置 | 当前进程内状态 / 存储方式 | 多实例影响与设计取舍 |
| --- | --- | --- | --- |
| Agent 运行进度 SSE 中心 | `com.jiakao.ydt.agent.sse.AgentRunEventHub` | 进程内 `activeSubscribers`（128）与 `runStates` 事件缓冲（256） | 异步运行若在实例 A 执行而 SSE 订阅落到实例 B，SSE 收不到本地推送；需网关粘性或依赖前端 `useAgentRunSession` 已内置的 3s 轮询 `GET /api/ai/agent-runs/{id}` 自动兜底 |
| 首页 AI 流式问答 | `com.jiakao.ydt.controller.AiChatController` | 单请求长连接 `SseEmitter` + 本地有界 `streamExecutor` | 单次请求级流式响应无需跨节点广播；仅需滚动发布预留 `stop_grace_period`（30s）与网关禁缓冲 |
| 图模型调用执行池 | `com.jiakao.ydt.agent.graph.runtime.AgentModelInvoker` | 静态有界 `ThreadPoolExecutor` 执行外层 wall-clock 封顶 | 单节点内并发受外层 `AgentAsyncQueueCoordinator` 全局槽位约束，可控 |
| AI 口碑洞察与问题分诊单飞锁 | `ReviewInsightService`、`FeedbackAiTriageService` | `inFlightTargets` 本地单飞集合 + 20s/30s 冷却 Map；结果原子落库 | 结果持久化于 MySQL（`ON DUPLICATE KEY UPDATE` / 乐观条件写库），最坏仅跨节点同时触发一次冗余异步精炼，不影响数据正确性 |
| 热点 AI 副驾驶缓存（#1 / #6A） | `QuestionTutorCache`、`VenueRouteTipsCache` | **Redis 优先**（`tutor:v1:q:{id}`、`ydt:ai:venue-tips:v1:{routeId}`）+ 本地 LRU 兜底 | 已共享于 Redis；单键失效可直接跨节点生效 |
| 轻量 AI 副驾驶局部缓存（#7B / #8B / #10B） | `StudentPrepCardService`、`ChatAiCopilotService`、`OpsBriefService` | 进程内有界 LRU（TTL 60s–300s，附带数据指纹校验）+ 20s–30s 冷却 Map | 通过数据/消息指纹校验防旧脏读，最坏仅多实例各自冷启动命中一次 LLM，成本受 `FinopsBudgetGuard` 日/月预算守卫约束 |
| FinOps 全局配置缓存 | `com.jiakao.ydt.finops.service.FinopsUsageService` | 10 秒短期 `volatile` 缓存（配置、单价、当月花费） | 多实例下管理员修改预算或单价后存在最多 10 秒最终一致窗口，可接受 |
| 管理员黄金评测竞技场 | `com.jiakao.ydt.evalarena.service.EvalArenaService` | `activeRuns` 异步 `CompletableFuture` 映射 + 单机 `ExecutorService` | 结果与进度均实时落库 `biz_ai_eval_run` / `biz_ai_eval_case_result`，服务重启后 `@PostConstruct` 自动收敛残留 `RUNNING` 任务 |

## 剩余多实例部署外部边界（Operations Prerequisites）

在正式以多实例（`replicas > 1`）方式运行 `backend` 时，除开启 `APP_SCALING_REDIS_ENABLED=true` 外，运维侧仍需满足以下外部边界：

1. **网关会话粘性 / 优雅下线**：
   - 上游负载均衡或 Nginx 对 `/api/ws/chat` 与 SSE 流式路由建议配置 `ip_hash` 或会话粘性以降低连接迁移开销，并保留 `stop_grace_period: 30s` 以便滚动发布期间在途流式响应平稳收尾。
2. **共享外部中间件强一致**：
   - Redis 7：强制开启 `APP_SCALING_REDIS_ENABLED=true` 与 `SPRING_CACHE_TYPE=redis`；
   - 对象存储：多实例必须切换至共享 S3/MinIO（`APP_STORAGE_PROVIDER=s3`），禁止继续使用各容器私有 `local` 磁盘目录；
   - 向量检索：必须使用共享 Qdrant 服务（`RAG_VECTOR_STORE_PROVIDER=qdrant`）。
3. **数据库迁移与发布解耦**：
   - 多实例并发启动时建议将应用容器环境变量设为 `FLYWAY_ENABLED=false`，由独立预发布任务（Init Container 或 CI/CD 迁移步）先行完成 `V*.sql` 迁移后再滚动拉起多副本，避免并发争抢 Flyway schema 表锁。
4. **统一观测采集**：
   - 使用 Prometheus 抓取各实例 `/api/actuator/prometheus`（默认仅对内网开放且受 `ADMIN` 保护），并配置 `LOG_JSON_ENABLED=true` 与网关透传 `X-Trace-Id` 将全链路日志汇聚至集中式日志系统。

## 影响

- **正面**：单机默认保持零 Redis / 零额外中间件一键运行，同时通过可插拔 SPI + Redis 7 完整打通限流、实时广播/踢线、分布式 Agent 准入与模型缓存跨节点失效，并具备高频冷热表归档防锁表机制，平滑支撑商用试点向多副本高可用演进。
- **负面**：引入了 `APP_SCALING_REDIS_ENABLED` 等协同配置开关与 `lease_*` / `*_archive` 表结构演进（`V20261235`），开启多实例部署时运维需按清单确保共享 Redis、S3/MinIO 与预迁移步骤就位。

## 参考

- `deploy/docker-compose.yml`、`deploy/nginx.conf`、`deploy/host-nginx.conf`
- `docs/adr/0003-configuration-catalog.md`
- `docs/refactor-specs/03-阶段2B-应用架构与运维.md`（FR-2B-05）
- `docs/ops/agent-model-key-rotation-runbook.md`
- `database/migrations/V20261235__saas_pkg6_scaling_lease_and_lifecycle.sql`

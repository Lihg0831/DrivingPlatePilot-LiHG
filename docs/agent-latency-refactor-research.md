# 角色 Agent 加载耗时（100–150s）重构调研报告

> 调研性质：只读调研，未修改任何业务代码。
> 调研日期：2026-11-24
> 范围：项目结构与业务审阅 + Agent 链路耗时诊断 + 开源架构对比 + 重构路线建议。

---

## 一、项目现状审阅

### 1.1 技术栈与业务

- 后端：Spring Boot 3.2.5 / Spring Security + JWT / MyBatis-Plus / MySQL 8 / Redis，共 289 个 Java 文件、约 34,700 行。
- 前端：Vue 3 + Vite + Element Plus + Pinia，共 125 个源文件。
- AI 三层能力：首页题库 RAG 问答（单轮）、学生驾考建议 Agent、教练/驾校/管理员角色 Agent；后两者共用同一套 Supervisor + 专家图编排。
- AI 编排底座：**Spring AI 1.1.0 + Spring AI Alibaba `1.1.0.0-RC2`**（`com.alibaba.cloud.ai.graph.StateGraph / CompiledGraph`，LangGraph4j 血统的图引擎）。

### 1.2 Agent 编排链路（代码事实）

```
START -> transparent -> supervisor --(条件边,每轮只选一个目标)--> {专家A... 专家N, FINISH->finalize}
专家内部: AgentLlmNode <-> AgentToolNode (ReAct 循环) --> 强制回边到 supervisor
finalize -> END
```

- 图定义：`agent-graphs.yml`（4 张图、19 张角色卡，`guardrails.maxLlmCalls=45`）。
- 每次运行重建并编译一次图（`AgentGraphBuilder`，因轨迹收集器是 per-run 对象）。
- LLM 调用：`ChatModel.call(prompt)` **同步阻塞**（`AgentModelInvoker.DEADLINE_AWARE`，阻塞调用被丢进 32 线程池只为加墙钟超时，非并发执行）。
- 模型：DashScope `qwen-plus`，图链路**未使用流式**（`stream()` 只用于首页 `/api/ai/chat/stream`）。
- 前端角色 Agent：`useAgentRunSession.js` **1 秒轮询** run 终态，无 SSE 进度流。
- 后处理：`RoleAgentNarrativeVerifier`（2016 行验证器）+ 轨迹落库（`trajectory.database-enabled=true`）。

---

## 二、100–150 秒的根因诊断

### 2.1 耗时构成（依据 `agent-graphs.yml` 注释中的实测轨迹数据）

一次完整角色 Agent 运行（以 coach/school 图为例，D = Supervisor 派发轮次 ≈ 5–10）：

| 环节 | LLM 调用次数 | 单次耗时 | 说明 |
| --- | --- | --- | --- |
| Supervisor 路由 | D 次（5–10） | ~1s | 纯路由分类，却用 qwen-plus 全量历史 |
| 专家 ReAct 循环 | 每专家 3–6 次，共 ~15–24 次 | 1–3s | 工具调用往返 |
| Supervisor 复核 | D 次 | ~1s | 每个专家完成后回边再决策 |
| 最终作者 | 1 次 | 5–20s | 数千 token 长文本生成 |
| 轨迹落库 + 验证器 | 0 | 1–3s | DB 读写 + 2016 行规则校验 |
| **合计** | **约 25–45 次（上限 45）** | | **≈ 40–150s，串行累加** |

> 复查补注（2026-11-24，代码核实）：「路由 D 次」与「复核 D 次」是**同一个 supervisor 条件边动作**（`TracedSupervisorEdgeAction`，每轮返回单个 `Command`）在专家回边后的连续调用，两类合计约 2D 次，不要理解为两套独立系统开销；且路由失败时有 `MAX_ATTEMPTS` 重试与 FLOOR 下限裁剪/反饿死兜底（`TracedSupervisorEdgeAction.java:270-321`），极端场景调用次数还会更高。另外异步执行器默认 **4 worker / 队列 8**（`AiAgentProperties.Graph.Executor`），多用户并发提交时排队会进一步放大等待时间。

### 2.2 六个根因（按影响排序）

1. **纯串行拓扑**：Supervisor 条件边每轮只派一个专家。四个专家本互不依赖（各自只调自己的工具），却排队执行——耗时是 Σ 而不是 Max。
2. **LLM 调用次数过多**：路由 D 次 + 复核 D 次 + ReAct 循环，maxLlmCalls=45 的预算就是为这条串行长链设的。
3. **同步阻塞 + 无流式**：图链路全部 `call()` 阻塞等待；用户在轮询界面上白等 100+ 秒，无任何中间反馈。
4. **超长 prompt 重复 prefill，未利用缓存**：final author 的 system prompt 上百行（含大量禁令），每次调用全量重算；DashScope qwen-plus 支持 Context Cache（隐式缓存自动开启，命中部分按 20% 计费），但当前 prompt 组织方式未保证"稳定前缀在最前"。
5. **Supervisor 用大模型做小分类**：路由是 5–7 个标签的分类任务，却带着 8 条消息窗口全量上下文调用 qwen-plus。
6. **感知层缺位**：异步轮询模式下，实际完成时间 100–150s 全部转化为用户等待；SSE 进度流/最终作者打字机输出能把"感知首字时间"降到几秒。

业界生产系统的共识（LangGraph 官方文档、Anthropic "Building Effective Agents"、多篇生产复盘）也印证：**多 Agent 延迟的主因是"往返次数太多 + 上下文重复计算"，而不是单次推理慢**；优先减往返、再并行、最后才是感知层的流式。

---

## 三、开源架构调研结论

### 3.1 候选架构对比

| 架构 | 语言/生态 | 与本项目关系 | 关键能力 | 结论 |
| --- | --- | --- | --- | --- |
| **Spring AI Alibaba**（在用，1.1.0.0-RC2） | Java/Spring | **项目当前底座** | 见 3.2，1.1.2.0 新增并行条件边/AllOf/AnyOf 聚合/异步工具/streamMessages | **首选：升级版本即可获得本项目最缺的能力，无需换框架** |
| LangGraph | Python | 模式参考 | Send API fan-out、super-step 并行、checkpointer、stream_mode=messages | 模式与术语的权威参考，不适合直接引入 Java 项目 |
| LangGraph4j | Java | Spring AI Alibaba Graph 的上游血统 | StateGraph、并行分支、MysqlSaver checkpoint | 不必引入——SAA Graph 已是其超集 |
| Spring AI 1.1（原生） | Java | 在用 | ChatClient 内置工具循环、call()/stream()、Advisor | 继续作为模型访问层 |
| Dify/Coze 等平台 | 低代码 | 无关 | 平台化编排 | 与 Java 自研进程内架构不匹配，排除 |

### 3.2 Spring AI Alibaba 1.1.2.0 —— 最直接的受益点

当前项目锁在 `1.1.0.0-RC2`（RC 版，非 GA）。1.1.2.0（已 GA，2026 年发布）恰好补齐本项目最缺的能力：

- **并行条件边 + 并行分支聚合策略（AllOf / AnyOf）**：Supervisor 可一轮 fan-out 多个专家，AllOf 聚合后回边——直接消灭根因 1。
- **多智能体并行执行**（Agent 层 Supervisor/并行子智能体模式内置）。
- **异步工具执行 + AgentToolNode 增强**：专家 ReAct 循环内的工具调用可异步。
- **streamMessages API + 流式节点完整输出**：图执行过程中的消息可流式拿到——为 SSE 进度流和最终作者打字机输出提供框架级支持。
- **Agent Skills 渐进式披露**：长角色卡可拆成技能按需加载，直接缓解 prompt 过长问题。

### 3.3 DashScope 模型侧能力（qwen-plus / qwen4-max）

- **Context Cache 隐式缓存**：qwen-plus 自动开启、无法关闭；命中部分按输入单价 20% 计费。要求**稳定内容放前缀、变化内容放末尾**——当前"每专家全量历史拼 prompt"的组织方式恰好不利于命中。
- **显式 Prompt Cache**：TTL 5 分钟/1 小时，创建 125% 单价、命中 10%；适合角色卡这种固定不变的长前缀。
- 命中缓存的收益是双重的：**成本降 50–90%，且 prefill 时间显著下降（TTFT 提前）**。

### 3.4 生产级 Supervisor 模式的通用优化共识

- 无依赖 worker 并行（Σ→Max，2 专家并行实测降 40–60% wall-clock，代价 ~2x token）。
- 结果流式：慢专家还在跑时，supervisor/前端已开始消费已完成专家的输出。
- 缓存与预计算：高频请求类型的结果可预生成。
- 分层委派（tiered delegation）：简单请求直达单专家，不走完整 Supervisor 分解。
- 反模式警告："God Supervisor"（巨型 system prompt + 工具过载）与"过度沟通"（每次传全量历史给每个 worker）——当前项目两者都命中。

---

## 四、重构建议路线（分阶段，先测量后动刀）

### 阶段 0：建立分段耗时观测（1 天，先做）

在图执行各环节（路由/专家/复核/作者/落库/验证）打点计时入轨迹表，先拿真实分布再优化。`trajectory_json` 已有基础，补耗时字段即可。**禁止在无数据的情况下盲改。**

### 阶段 1：快赢组合（不动业务语义，预期总耗时降 50–70%）

1. **升级 spring-ai-alibaba 1.1.0.0-RC2 → 1.1.2.0（GA）**：获得并行条件边、AllOf 聚合、异步工具、streamMessages。注意 RC2→GA 的兼容性回归（Admin 包更名、序列化/MergeStrategy 修复即是行为变更点）。
2. **Supervisor 批量路由**：把"每轮单选一个专家"改为一次结构化输出返回本轮需派发的专家集合（JSON schema 约束），路由次数从 D 降为 1–2；路由模型可换 `qwen-turbo`/`qwen-flash` 级别（分类任务无需 qwen-plus）。
3. **无依赖专家并行**：coach 图中 roster/theory/readiness/knowledge 四专家互不依赖，一轮 fan-out + AllOf 聚合回 supervisor；耗时从 Σ(4 专家×3–6 次) 降为 Max(单专家)。
4. **复核轮次削减**：专家回边后由 supervisor 再决策一次的模式可改为"AllOf 聚合完成一次性复核"，砍掉 D 次复核调用。
5. **Prompt 稳定前缀化 + 显式缓存**：角色卡 system prompt（不变部分）严格前置，对话历史/工具结果（变化部分）后置；对 4 张图的角色卡建显式缓存（TTL 1h）。

### 阶段 2：感知层与交互（用户等待体验质变）

6. **图执行流式化 + SSE 进度事件**：用 1.1.2.0 的 streamMessages 把"已完成专家/当前执行专家"作为进度事件推给前端，替代 1 秒轮询；最终作者输出改流式打字机直推（前端 `RoleAgentResult.vue` 已有 markdown 渲染基础）。
7. **最终作者长输出拆段流式**：报告按章节流式产出，用户 ~5 秒看到第一节。
8. 首字感知目标：**用户点击后 <5s 出现第一个可见反馈**（进度事件），<30s 出现报告首章。

### 阶段 3：代码结构梳理（随重构顺带完成）

**后端大文件拆分清单（Top 候选，按职责单一化）：**

| 文件 | 行数 | 拆分方向 |
| --- | --- | --- |
| `agent/role/service/RoleAgentNarrativeVerifier.java` | 2016 | 按校验域拆：数字禁令/章节骨架/敏感词/写操作检测，各成独立规则类 + 调度器 |
| `agent/graph/runtime/AgentGraphResultAssembler.java` | 1682 | 按图（student/coach/school/admin）拆四个装配器 + 公共投影基类 |
| `agent/graph/runtime/AgentGraphExecutionService.java` | 1347 | 入口/参数解析/同步异步分发/降级出口分离；学生与角色入口已混杂 |
| `agent/role/service/RoleAgentResultAssembler.java` | 1141 | 同上，按角色拆 |
| `service/MockExamService.java` | 883 | 交卷判分/统计/错题联动分离 |
| `ai/history/AiAgentRunService.java` | 863 | 查询/状态机/轨迹读写分离 |
| `agent/graph/tool/GraphToolCallbackFactory.java` | 863 | 按 tool 家族拆工厂 |

**其他结构建议：**
- 删除已退役的 `DrivingAgentPlanner/Executor/Replanner` 及角色侧三件套（`@Deprecated(forRemoval=true)`、生产无调用者，只剩测试夹具引用）——连同其测试一起清理。
- `application.yml` 中 `ai.agent.graph.max-rounds/max-llm-calls/max-total-tokens` 是**死配置**（`agent-graphs.yml` 注释已自证：无运行时代码读取），重构时收敛到唯一权威处。
- 前端最大文件 `RoleAgentResult.vue`（810 行）在阶段 2 SSE 改造时顺势拆为进度面板/报告渲染/历史记录三个子组件。

### 验证路径（每阶段必做）

- 回归基线：`mvn test` 全量 + 四角色 Agent 冒烟（`/api/ai/role-agent/analyses/async` + 学生 `/advice/async`）。
- 降级契约不变：`degraded=true` 的降级出口、数据边界（教练只看本驾校同校学员等）必须逐条验证——并行化不得扩大专家可见数据范围。
- 性能验收口径：P50/P95 端到端耗时（分段计时数据），首反馈时间 <5s，报告首章 <30s。

---

## 五、风险与限制

1. **单独并行化会让 token 上升 ~2x**（业界实测），换来 wall-clock 降 40–60%；但与第三份报告（`agent-config-mapping-and-token-optimization.md` §3.2）的「砍空转调用 + 前缀缓存 + 模型分层」**组合实施时，净 token 预计 −40~60%**——两处数字语境不同（单独 vs 组合），以组合方案口径为准。
2. **RC2 → GA 升级有行为变更点**（序列化、MergeStrategy 修复、Admin 包更名），需全量测试回归，无法零风险平移。
3. 专家并行后**共享历史的写入顺序**变化：各专家"读前序专家输出"的提示语义在并行轮次内不再成立，需把该提示改为"仅引用 AllOf 聚合后的已完成摘要"，并在验证器中保持口径一致。
4. 本报告为只读调研：耗时构成为基于代码结构与 `agent-graphs.yml` 实测注释的推导，精确分布需阶段 0 打点数据佐证。

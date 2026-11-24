# 1.1.2.0 升级兼容性 + 成熟架构复用调研报告

> 性质：只读调研，未修改任何业务代码。
> 日期：2026-11-24
> 三个问题：① 1.1.2.0 能否支持「给 URL + Key 就输出」的自定义 Agent；② RC2 → 1.1.2.0 兼容性影响面；③ 有没有可直接复用、在其上做二次开发的成熟开源架构。

---

## 零、先给结论

1. **「URL + Key」这件事要拆成三层看**：模型接入层（当前 RC2 就支持，项目已在用）、Agent 定义层（1.1.2.0 是代码级框架，官方「Agent Config」配置化仍在开发中）、应用发布层（SAA 需自己写 Controller，Dify 才是填完即出 API 的平台）。1.1.2.0 **不会**把项目变成 Dify 那样的低代码平台。
2. **升级不是改一个版本号**：官方兼容表要求 1.1.2.0 配 **Spring Boot 3.5.x**，而项目是 **3.2.5**（RC2 官方对应 3.4.x，项目本来就不在支持矩阵内，靠三个 workaround 撑着）。因此升级必须连带 Boot 3.2.5 → 3.5.x，是一次跨栈升级。
3. **不换底座**。真正「避免造轮子」的做法是：升级到 SAA 1.1.2.x，用官方原语逐步替换项目自研的图构建、配置注册、轨迹记录、验证器；业务资产（4 图 19 卡、数据边界、降级契约）全部保留。Dify 平台级方案虽最成熟，但与本项目「进程内身份边界 + 轻量部署」的架构冲突，改造量大一个数量级。

---

## 一、问题①：1.1.2.0 的 Agent 自定义能力

### 1.1 三层能力对照

| 层次 | 用户期望 | 当前 RC2 | 1.1.2.0 | 成熟平台（Dify） |
| --- | --- | --- | --- | --- |
| 模型接入：填 URL + Key 换模型 | 支持 | ✅ 已支持 | ✅ 支持，且更稳 | ✅ 界面配置 |
| Agent 定义：不写 Java 代码配出 Agent | 部分 | ❌ 自研 YAML 注册 | ⚠️ 官方 Agent Config（**仍在开发中**） | ✅ 可视化编排 |
| 应用发布：配完立刻有可调用 API | 部分 | ❌ 自己写 Controller | ⚠️ Admin/Studio 可调试，发布仍需自己写 | ✅ 发布即 REST API |

**证据（项目实码）：**
- `application.yml:50-53` 已有 `spring.ai.dashscope.api-key: ${DASHSCOPE_API_KEY:}`；`application.yml:137-138` 已有 `api-key` + `base-url: ${DASHSCOPE_CHAT_BASE_URL:...}`；`config/OpenAiProperties.java` 是自研的 OpenAI 兼容配置。
- Spring AI 的 OpenAI 兼容 starter（`spring-ai-starter-model-openai`）支持任意厂商：`base-url` + `api-key` + `model` 三行配置即可切换通义/DeepSeek/智谱/Kimi/本地 vLLM，**代码零改动**。项目已经走在这条路上。
- 1.1.2.0 的改进是稳定性：Release Notes #3942 修复 `DashScopeApi` 默认 HTTP client 导致的 Connection Reset。

### 1.2 1.1.2.0 官方提供的「配置化」组件

| 组件 | 能力 | 成熟度判断 |
| --- | --- | --- |
| **ReactAgent / FlowAgent** | Java builder 定义 Agent（`.name().model().tools().systemPrompt()`），内置 Supervisor / LlmRouting / Handoffs / Parallel / Sequential / Loop | 代码级框架，GA 可用；**不是**低代码 |
| **Agent Config + `spring-ai-alibaba-starter-config-nacos`** | YAML/JSON 文本定义 Agent 的 prompt、模型、工具、MCP；Nacos 动态监听热更新，无需重启；`NacosReactAgentBuilder` / `NacosModelInjector` / `ChatOptionsProxy` | 官方明确标注「**Agent Config 功能仍在开发中**」；1.1.2.0 修了 `NacosReactAgentBuilder` 本地工具合并 bug（#4093），说明可用但在打磨 |
| **SAA Admin**（独立开源平台） | Prompt 模板管理 + 版本控制/回滚 + 在线流式调试 + 评估数据集 + 评估器 + OpenTelemetry 全链路观测；模型在 `model-config.yaml` 按 DashScope/DeepSeek/OpenAI 模板配 API Key | 独立部署的 Java 平台，最接近「Agent 平台」；需额外引入 Nacos 等组件 |
| **Studio** | 嵌入式可视化调试 UI，看推理链路/工具参数/消息历史 | 调试工具，非配置平台 |
| **Agent Skills** | SKILL.md 渐进式披露，技能目录按需加载 | 1.1.2.0 新增，适合把长角色卡拆成技能 |

**判断**：如果「给 URL+Key 就输出」指的是**换模型供应商**——现在就能做到，升级后更稳；如果指的是**像 Dify 一样在界面上配出一个新 Agent 并立刻有 API**——1.1.2.0 单独做不到，需要叠加 Admin + Agent Config（开发中）或引入 Dify。

---

## 二、问题②：RC2 → 1.1.2.0 兼容性影响面

### 2.1 版本矩阵（官方 `java2ai.com/docs/versions` 原文）

| SAA 版本 | Spring AI | Extensions | Spring Boot | 说明 |
| --- | --- | --- | --- | --- |
| **1.1.0.0-RC2（项目当前）** | 1.1.0-RC2 | 1.1.0.0-RC2 | **3.4.x** | 候选版，官方建议改用 1.1.0.0 或 1.1.2.0 |
| **1.1.2.0** | 1.1.2 | 1.1.2.1 | **3.5.x** | 当前推荐生产使用 |
| **项目实际** | 1.1.0 | 1.1.0.0-RC2 | **3.2.5** | **不在官方支持矩阵内** |

> 复查补注（2026-11-24）：项目还存在**版本混搭**——SAA 用 RC2（官方对应 Spring AI `1.1.0-RC2`），而 `pom.xml:26` 的 Spring AI 是 `1.1.0` 正式版；即 Boot / Spring AI / SAA 三者的两两组合都不在官方配对关系里，当前可用性本身就依赖运气与 workaround。
>
> 这是本次评估最重要的发现：项目 `pom.xml:10` 是 Boot 3.2.5，比 RC2 官方要求的 3.4.x 还低一个小版本。当前能跑是靠三处 workaround（`pom.xml:31-39` 的 Jackson 2.19.4 覆盖、`application.yml` 的 retry/read-timeout 补丁、pom 中 MCP SDK 的 6 处 exclusion，涉及 3 个 artifactId）。**升级 1.1.2.0 必须与 Boot 3.2.5 → 3.5.x 一起做**，否则仍是非支持组合。

### 2.2 受影响代码面（实码盘点）

使用 SAA / Spring AI API 的文件，复查修正后的精确计数为 **15 个主代码 + 28 个测试**（主代码：8 个 import `com.alibaba.cloud.ai`、13 个 import `org.springframework.ai`，两类有交集；测试两类合计 28 个）：

- 主代码：`AgentGraphBuilder` / `AgentGraphRegistry` / `GraphExpertFactory` / `ProviderFailureInterceptor` / `TracedChatModel` / `TracedSupervisorEdgeAction` / `AgentGraphStateFactory` / `AgentGraphModelConfiguration` / `SensitiveDataLogbackFilter` 等。
- 关键 API：`StateGraph`、`CompiledGraph`、`OverAllState`、`KeyStrategyFactory/KeyStrategy`、`RunnableConfig`、`AsyncNodeAction/AsyncCommandAction/Command`、`ReactAgent`、`AgentLlmNode`、`ModelInterceptor/ModelRequest/ModelResponse`、`AgentInstructionMessage`、`DashScopeChatModel/DashScopeChatOptions`。
- 测试：`StateMergeContractTest`、`AgentGraphTopologyTest`、`SupervisorRoutingContractTest`、`GuardrailTest`、`TracedChatModelTest`、`RealDashScopeGraphAcceptanceTest` 等 28 个。

### 2.3 影响面清单（按风险排序）

| # | 变更点（Release Notes） | 项目触碰点 | 风险 | 说明 |
| --- | --- | --- | --- | --- |
| 1 | **Boot 3.2.5 → 3.5.x** | 全项目（Security / Redis / MyBatis-Plus 3.5.6 / Jackson / Validation） | **高** | 跨 3 个小版本，需全量回归；`SecurityConfig`、`RedisCacheConfig`、JJWT 0.12.5 逐一验证 |
| 2 | **MergeStrategy 修复**（#4129，Optional 严格类型检查）+ **序列化修复**（#3969，class bug） | `AgentGraphStateFactory`、`AgentGraphBuilder`、`StateMergeContractTest` | **高** | 项目自研状态合并语义可能被收紧；历史轨迹 JSON 反序列化可能不兼容；这是最可能让现有测试失败的点 |
| 3 | **AgentLlmNode 不再覆盖默认 model options**（#3986）、**ModelRequest 不再丢 systemMessage**（#4138）、**工具回调过滤修正**（#4112）、**systemPrompt 修复**（#4067） | `GraphExpertFactory`、`TracedChatModel`、`ProviderFailureInterceptor`（用了 ModelInterceptor/ModelRequest） | **高** | 角色卡指令注入、护栏、provider 失败拦截的行为都会变；需用 `ExpertInstructionInjectionTest` / `LlmParticipationTest` 验证 |
| 4 | **DashScope 默认 HTTP client**（#3942） | `application.yml:21-27` 的 `spring.http.client.read-timeout=60s` seam 补丁 | 中 | 补丁所依赖的自动配置 seam 可能变化；超时/重试预算语义要重新实测 |
| 5 | **Spring AI 1.1.0 → 1.1.2 重试自动配置** | `application.yml:9-17` 的 `spring.retry.max-attempts=2` | 中 | 重试次数与 `AgentGraphRunContext` 预算扣减强耦合，行为变化会直接影响超时降级 |
| 6 | **MCP SDK 0.14.0 引入** | `pom.xml:72-103` 两个依赖共 6 处 `io.modelcontextprotocol.sdk` exclusion | 中高 | 排除项可能在 GA 版失效或引发 `NoClassDefFoundError`，需重新核对依赖树 |
| 7 | **Jackson 2.19.4 覆盖** | `pom.xml:31-39` | 中 | 该覆盖专为 RC2 序列化 bug；Boot 3.5 自带 Jackson 2.19+，升级后大概率可移除，但需验证后再删 |
| 8 | **并行条件边 / AllOf-AnyOf / streamMessages / 异步工具 / Skills** | 新能力，additive | 低 | 无破坏，是收益来源 |
| 9 | Admin 包更名 `@agentscope-ai/flow` → `@spark-ai/flow` | 项目未使用 Admin UI | 无 | 仅当后续引入 Admin 时相关 |

### 2.4 升级验证路径（建议顺序）

1. **先做依赖升级 POC（独立分支）**：Boot 3.5.x + Spring AI 1.1.2 + SAA 1.1.2.0 + Extensions 1.1.2.1，只跑 `mvn test` 与启动冒烟，不动业务代码。
2. 优先验证 14 个 SAA 相关测试，尤其 `StateMergeContractTest` / `AgentGraphTopologyTest` / `ExpertInstructionInjectionTest`。
3. 用真实 DashScope 跑四图验收（`RealDashScopeGraphAcceptanceTest`），核对轨迹 JSON 与历史数据兼容。
4. 再逐步启用并行/流式/Skills（见上一份报告的阶段 1）。
5. 全量回归后，才考虑移除 Jackson 覆盖与超时补丁。

> 备选低风险路线：先升到 **SAA 1.1.0.0（GA，仍对应 Boot 3.4.x）**，把 RC2 → GA 的坑先趟平，再评估 3.5.x 升级。官方对 RC2 的明确建议就是「请使用 1.1.0.0 或 1.1.2.0」。

---

## 三、问题③：可直接复用的成熟开源架构

### 3.1 候选对比

| 架构 | 类型 | 成熟度 | 与本项目适配 | 结论 |
| --- | --- | --- | --- | --- |
| **Spring AI Alibaba 1.1.2.x** | Java 同栈框架（项目已用其 Graph） | 官方推荐生产使用，1.0 GA 后持续迭代，10k+ stars | **完全同栈**：Spring Boot、Java 17、DashScope、已有 4 图 19 卡可直接映射 | ✅ **首选** |
| SAA Admin / Studio / Agent Config（Nacos） | 官方配套平台与配置中心 | Admin 已开源可用；Agent Config 仍在开发 | 同栈可渐进引入 | ✅ 作为「复用轮子」的组件 |
| **Dify** | Python 独立 LLMOps 平台 | Apache 2.0，100K+ stars，最成熟 | 见 3.3，架构冲突明显 | ⚠️ 仅在「非技术人员配 Agent」成硬需求时才考虑 |
| LangGraph4j | Java 状态图框架 | 1.7.x/1.8-beta，仍在成熟中 | SAA Graph 本就是其血统超集 | ❌ 无必要 |
| AgentScope-Java / Lynxe / FastGPT / RAGFlow / n8n | 平台或框架 | 各有专长 | 与「Java 单体 + 进程内数据边界」不匹配 | ❌ 排除 |

### 3.2 推荐路线 A：同栈升级 + 用官方原语替换自研轮子（真正「避免造轮子」）

先区分「业务资产」与「重复造的轮子」：

- **业务资产（必须保留）**：`agent-graphs.yml` 里的 4 张图 / 19 张角色卡 / 提示词合同、`AgentScopeResolver` 按登录身份限定的数据边界、工具白名单、降级契约、轨迹表结构、前端角色工作台。
- **重复造的轮子（应替换为官方实现）**：

| 自研模块 | 规模 | 可复用的官方能力 |
| --- | --- | --- |
| `AgentGraphBuilder` + 条件边 + 强制回边拓扑 | 333 行 + 775 行边动作 | 官方 **Supervisor / LlmRouting**（内置并行子智能体）+ Graph 并行条件边 / AllOf 聚合 |
| `AgentGraphRegistry` + Loader + Validator（自研 YAML 注册/校验/每次运行重编译） | 774 行 + 配置类 | 官方 **Agent Config（YAML/JSON 声明式）+ Nacos 热更新**；图可预编译复用 |
| `TracedChatModel` / `AgentTrajectoryRecorder` / 轨迹落库 | 471 + 454 行 | 官方 **starter-graph-observation**（Micrometer / OpenTelemetry）+ Admin 链路追踪 |
| `RoleAgentNarrativeVerifier`（2016 行规则校验） | 2016 行 | 官方 **Admin 评估器 + 数据集**（规则配置化、版本化、可回归） |
| `AgentGraphResultAssembler` / `RoleAgentResultAssembler`（按角色硬编码装配） | 1682 + 1141 行 | 结构化输出（`outputType`）+ 按图/角色拆小装配器 |

收益：一次性拿到并行、流式、Skills、checkpoint、可观测、评估体系，同时删掉数千行自研基础设施代码；**业务身份边界仍在 Spring 进程内**，不发生跨服务越权风险。

### 3.3 路线 B：Dify 平台化（何时才值得）

- **能直接满足诉求**：模型供应商界面填 `OpenAI-API-compatible` 的 Base URL + API Key → 应用发布即 REST API → Java 端通过 API 调用；工作流并行/流式/监控/RAG 开箱即用。
- **对本项目的硬性代价**：
  1. 19 个工具要改造成 HTTP API / MCP Server 暴露给 Dify；当前工具在进程内直接读 `SecurityUser` 限定数据范围，跨服务后**必须自建身份透传 + 签名校验**，否则教练/驾校/学员的数据边界会被打破（这是安全红线，不是工作量问题）。
  2. 轨迹落库、AI 治理、降级契约、限流、请求 ID 链路全部要重做或对接 Dify 日志。
  3. 引入 Python API/Worker + PostgreSQL/Redis/向量库 + 容器编排，与当前 `deploy/docker-compose.yml` 的轻量 ECS 部署（甚至关闭 Milvus 省内存）直接冲突。
  4. 前端 `RoleAgentWorkspace.vue` / `useAgentRunSession.js` 的轮询与结果渲染接口全变。
  5. 团队要同时维护 Java 与 Python 两套栈。
- **判定**：只有当「让不懂 Java 的人在界面上自助新增/修改 Agent」成为核心需求时，这些代价才划算。当前项目是固定四角色、强数据边界、强审计的业务系统，**不划算**。

### 3.4 最终建议

1. **底座不换**：继续用 Spring AI Alibaba，升级到 1.1.2.x（或先 1.1.0.0 GA 过渡）。
2. **「URL + Key」补齐方式**：模型层沿用 Spring AI 配置（若要运行时动态注册，做一个轻量的模型注册服务，几十行代码即可，无需引平台）；Agent 定义层评估官方 Agent Config 的成熟度后再决定迁移；可视化调试可直接上 Studio。
3. **复用优先于自研**：按 3.2 的表格，一个模块一个模块地用官方原语替换，每替换一个跑一次四角色回归。
4. **升级与性能优化合并做**：Boot 3.5.x 升级的回归成本很高，建议与上一份报告的「并行专家 + 流式」重构放在同一个技术迭代里，只付一次回归成本。

---

## 四、风险与未验证项

- 本报告为只读调研：兼容性判断基于官方 Release Notes / 版本兼容表 + 项目实码 API 清单对照，**未实际执行依赖升级与编译**；真实冲突需在 POC 分支验证。
- 「Agent Config 仍在开发中」为官方当前说明，其成熟度与本项目 19 张角色卡的映射可行性需实测（尤其是数据边界与工具白名单能否表达）。
- SAA Admin 的模型配置能力基于官方公众号/文档描述，未验证其是否支持「运行时界面动态新增 URL+Key」而不仅是 YAML 模板。
- 1.1.2.2 为社区资料中提到的更新版本；本次评估以官方版本页标注「当前推荐」的 1.1.2.0 为准，实际选型时可再核对最新版。

---

## 附：主要信息来源

- 官方 Release Notes：<https://github.com/alibaba/spring-ai-alibaba/releases/tag/v1.1.2.0>
- 官方版本兼容表：<https://java2ai.com/docs/versions>
- 官方 1.1.2.0 发布说明：<https://java2ai.com/blog/saa-1120-release>
- 官方 Agent 教程（ReactAgent / 模型 / 工具 / 拦截器）：<https://java2ai.com/docs/frameworks/agent-framework/tutorials/agents>
- Dify 模型供应商文档：<https://docs.dify.ai/en/cloud/use-dify/workspace/model-providers>
- 项目实码：`springboot/pom.xml`、`application.yml`、`agent/graph/**`、`agent/role/**`、`agent-graphs.yml`

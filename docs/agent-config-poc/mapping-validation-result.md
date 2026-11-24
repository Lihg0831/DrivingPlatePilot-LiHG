# Agent Config 映射可行性验证结果（脚本自动生成）

- 数据来源：`springboot\src\main\resources\agent-graphs.yml`（脚本只读）
- 图数量：**4**；专家卡：**19**；supervisor 卡：**4**；提示词块合计：**23**
- 最终作者卡：**4**（每图 1 张）
- 全部 system_prompt 字符数：**9,353**；含「严禁/编造」类重复禁令的卡：**7** 张
- 字段完整性问题：**0** 处

## 逐字段映射判定

| 项目字段 | 判定 | 官方落点 | 说明 |
| --- | --- | --- | --- |
| `graphId` | ❌ 不可映射 | - | 业务路由元数据；官方是单 agentName，无多图注册概念 |
| `roleCode` | ❌ 不可映射 | - | 角色权限元数据，需 Java 侧按登录身份路由到图 |
| `agentType` | ❌ 不可映射 | - | 运行记录类型，需 Java 侧轨迹服务 |
| `supervisor.name` | ⚠️ 需适配 | agent-base.json / name | 可作为 agentName，但 supervisor 还需路由输出契约 |
| `supervisor.system_prompt` | ✅ 可直接映射 | prompt-{key}.json / template | 文本可直接搬，支持版本与热更新 |
| `supervisor.instruction` | ⚠️ 需适配 | prompt-{key}.json / template | 需与 system_prompt 合并为单模板 |
| `supervisor.allowed_targets` | ❌ 不可映射 | - | 图条件边白名单，配置层无对应（属拓扑） |
| `expert.name` | ✅ 可直接映射 | agent-base.json / name | 每个专家一个 agentName |
| `expert.description` | ✅ 可直接映射 | agent-base.json / description | 直接对应 |
| `expert.system_prompt` | ✅ 可直接映射 | prompt-{key}.json / template | 直接对应，最大收益项 |
| `expert.output_key` | ⚠️ 需适配 | ReactAgent.outputKey | builder 有该能力，但 AgentVO 未暴露，需 Java 侧补齐 |
| `expert.tools` | ⚠️ 需适配 | mcp-servers.json / 工具白名单 + localTools | 可用白名单；但本地 Java 工具内部读 SecurityUser，MCP 化会破坏数据边界，建议保留 localTools |
| `expert.is_final_author` | ❌ 不可映射 | - | 图终局标记，属拓扑/装配，配置层无对应 |
| `guardrails.maxRounds` | ⚠️ 需适配 | agent-base.json / maxIterations | 单 agent 迭代上限，可近似，语义不等价 |
| `guardrails.maxLlmCalls` | ❌ 不可映射 | - | 整图 LLM 调用预算，官方无对应 |
| `guardrails.maxTotalTokens` | ⚠️ 需适配 | model.json / maxTokens | 单次输出上限 ≠ 整图 token 预算 |
| `guardrails.finalAuthorReserveMillis` | ❌ 不可映射 | - | 项目自研 deadline 预算，官方无对应 |
| `graph topology` | ❌ 不可映射 | - | START→supervisor→条件边→专家→回边→FINISH→finalize 需 StateGraph 表达 |
| `data scope (SecurityUser)` | ❌ 不可映射 | - | 按登录身份限定工具数据范围，必须 Java 侧注入 RunnableConfig/metadata |
| `trajectory / degraded` | ❌ 不可映射 | - | 轨迹落库与降级出口，项目自研，官方仅 Observation 部分覆盖 |
| `narrative verifier` | ❌ 不可映射 | - | 2016 行事实核验规则，官方 Admin 评估器可部分替代但需重写规则 |

**统计**：可直接映射 4 项 / 需适配 6 项 / 不可映射 11 项（共 21 项）。

## 每图专家卡清单

- `student_driving_graph`（STUDENT）：5 张专家卡 + 1 张 supervisor；护栏 {'maxRounds': 16, 'maxLlmCalls': 45, 'maxTotalTokens': 60000, 'finalAuthorReserveMillis': 30000}
- `coach_teaching_graph`（COACH）：5 张专家卡 + 1 张 supervisor；护栏 {'maxRounds': 16, 'maxLlmCalls': 45, 'maxTotalTokens': 60000, 'finalAuthorReserveMillis': 30000}
- `school_operation_graph`（SCHOOL）：5 张专家卡 + 1 张 supervisor；护栏 {'maxRounds': 16, 'maxLlmCalls': 45, 'maxTotalTokens': 60000, 'finalAuthorReserveMillis': 30000}
- `admin_governance_graph`（ADMIN）：4 张专家卡 + 1 张 supervisor；护栏 {'maxRounds': 24, 'maxLlmCalls': 45, 'maxTotalTokens': 60000, 'finalAuthorReserveMillis': 30000}

## 生成的 POC 样例

`nacos-example/` 以 `coach_roster_expert` 为例生成 5 个文件：4 个 Nacos 配置 + 1 个 topology-skeleton.yml（Java 侧必须保留的部分）。

## 结论

**部分可行，不能整体替换**：文本性内容（name/description/system_prompt/模型参数/工具白名单）可映射到官方 Agent Config，
但图拓扑、按登录身份的数据边界、整图护栏预算、轨迹/降级/事实验证器均无法表达，必须保留 Java 侧。
建议采用「瘦骨架 + Nacos Prompt」混合方案，先用单专家卡跑 POC（详见主报告）。

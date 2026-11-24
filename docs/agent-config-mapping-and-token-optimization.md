# Agent Config 映射验证 + 分支策略 + Token/速度优化（三合一报告）

> 日期：2026-11-24
> 本轮动作：**执行了可运行的映射验证脚本**，产出 POC 样例配置；生产代码零改动。
> 用户已确认：开发阶段选择**路线 A（同栈升级 + 用官方原语替换自研轮子）**。

---

## 一、Agent Config 映射 19 张角色卡的可行性验证（本轮主任务）

### 1.1 验证方法与产物

写了独立校验脚本 `docs/agent-config-poc/validate_mapping.py`（纯标准库、只读项目 YAML），把官方 `spring-ai-alibaba-starter-config-nacos` 的配置矩阵与项目 `AgentGraphDefinition` 强类型合同逐字段对照，并生成一张专家卡的 Nacos POC 配置组。

```bash
python docs/agent-config-poc/validate_mapping.py
```

产物：
- `docs/agent-config-poc/mapping-validation-result.md` — 逐字段判定表 + 每图清单
- `docs/agent-config-poc/nacos-example/` — `agent-base.json`、`prompt-coach-roster-expert-v1.json`、`model.json`、`mcp-servers.json`、`topology-skeleton.yml`

### 1.2 实测数据（脚本输出）

| 指标 | 实测 |
| --- | --- |
| 图 / 专家卡 / supervisor 卡 / 提示词块 | **4 / 19 / 4 / 23** |
| 最终作者卡 | 4（每图 1 张） |
| 全部 system_prompt 字符数 | **9,353** |
| 含「严禁/编造」类重复禁令的卡 | 7 张（公共前缀抽取空间） |
| 字段完整性问题 | **0**（19 张卡 name/description/system_prompt/output_key 齐全，4 张 supervisor 的 allowed_targets 齐全） |

> 澄清：项目注释说的「19 张角色卡」= 19 张**专家卡**；另有 4 张 supervisor 卡，共 23 个提示词块。迁移时要按 23 组 Prompt 计算工作量。

### 1.3 官方配置矩阵（本次核实到的准确字段）

| 配置文件 / VO | 可定义字段 |
| --- | --- |
| `agent-base.json` / AgentVO | name、description、**promptKey**、maxIterations |
| `prompt-{key}.json` / PromptVO | **template**、variables、version |
| `model.json` / ModelVO | model、**apiKey**、**baseUrl**、temperature、maxTokens |
| `mcp-servers.json` / McpServersVO | MCP 服务器 + **工具白名单** |
| `partner-agents.json` / PartnerAgentsVO | A2A 合作 Agent |
| MemoryVO | saver 配置 |

`NacosReactAgentBuilder.build()` 流程：加载 4 类 VO → 建 ChatModel/ChatClient → 合并 `localTools + mcpTools` → 建 `AgentLlmNode`/`AgentToolNode` → 注册监听器（AgentBase / Prompt / Model / McpServer）实现热更新，最后创建**一个 ReactAgent**。

> **补上一轮报告的空白**：`ModelVO` 明确含 `baseUrl` + `apiKey`，所以官方 Agent Config **确实支持「给 URL+Key」配置模型且可热更新**——但这是「模型层」，不等于「配出一个完整 Agent 应用」。

### 1.4 逐字段判定（21 项）

| 判定 | 数量 | 字段 |
| --- | --- | --- |
| ✅ 可直接映射 | 4 | `expert.name`、`expert.description`、`expert.system_prompt`、`supervisor.system_prompt` |
| ⚠️ 需适配 | 6 | `supervisor.name`、`instruction`、`output_key`、`tools`、`maxRounds`、`maxTotalTokens` |
| ❌ 不可映射 | 11 | `graphId/roleCode/agentType`、`allowed_targets`、`is_final_author`、`maxLlmCalls`、`finalAuthorReserveMillis`、图拓扑、数据边界、轨迹/降级、验证器 |

完整判定表见 `mapping-validation-result.md`。

### 1.5 三个硬阻塞点（决定「不能整体替换」）

1. **数据边界（安全红线）**：项目 19 个工具在**进程内**读 `SecurityUser` 限定范围（教练只看本驾校同校学员等）。官方配置层的工具走 `mcp-servers.json`，一旦 MCP 化就要把身份跨服务传递并自建签名校验，否则越权。**建议保留 `localTools` 合并路径**（1.1.2.0 已修 #4093 本地工具合并 bug），白名单只做启动期校验。
2. **图拓扑**：官方 Agent Config 构建的是「一个 ReactAgent」。项目的 `START → supervisor → 条件边单选专家 → 强制回边 → FINISH → finalize`、`allowed_targets`、`is_final_author`、AllOf 聚合，都只能用 `StateGraph` / Java 表达。
3. **护栏与治理**：`maxLlmCalls=45`、`finalAuthorReserveMillis=30000` 是整图墙钟预算，`maxIterations`（单 agent 迭代上限）语义不等价；轨迹落库、降级出口、2016 行事实验证器在配置层没有对应物。

### 1.6 结论：**部分可行（约 4 类文本字段），推荐「瘦骨架 + Nacos Prompt」混合方案**

```
agent-graphs.yml（瘦身后，留在 Java）        Nacos（官方 Agent Config）
─────────────────────────────────          ────────────────────────────────
graphId / roleCode / agentType              23 组 prompt-{key}.json（原文逐字）
supervisor.allowed_targets                  + variables / version
experts[].name / output_key / tools 白名单   19 组 agent-base.json
is_final_author / guardrails                model.json（URL+Key，按节点分层）
dataScope / trajectory / verifier 类名        mcp-servers.json（仅白名单，不 MCP 化）
```

收益：Prompt 版本化 + 热更新（改提示词不再重启/重编译）、模型参数配置化、19 张卡文本资产完整保留；`AgentGraphRegistry`（774 行）不再每次运行重编译图，改为按 prompt 版本失效缓存。
**自研的 Loader/Validator 可以退休**，但 `AgentGraphBuilder` 的拓扑部分必须保留。

### 1.7 POC 执行步骤与验收口径（下一步真动手时照此跑）

1. 在升级分支引入 `spring-ai-alibaba-starter-config-nacos` + 本地 Nacos（或 Nacos Docker），**先只迁 1 张卡**：`coach_roster_expert`（本轮已生成 4 个配置文件）。
2. 用 `NacosReactAgentBuilder` 构建该专家，工具走 `localTools` 注入 `RoleAgentToolRegistry`，**保留 `AgentScopeResolver` 身份注入**。
3. 验收口径（逐条）：
   - Prompt 热更新：改 Nacos 模板后不重启即生效，且 `version` 可追踪；
   - 模型热切换：改 `model.json` 的 `baseUrl/apiKey/model` 后下一轮调用生效；
   - **越权回归**：教练 A 的 token 跑不出驾校 B 的任何一行数据（数据边界零让步）；
   - 输出与旧链路逐字比对（同一份事实输入，`coach_roster_digest` 一致）；
   - 轨迹表字段、降级出口不受影响。
4. 单卡通过后，再批量迁 22 组 Prompt；拓扑与护栏任何时候都不迁。

### 1.8 风险披露

- 官方明示 **「Agent Config 功能仍在开发中」**；热更新实现里 `NacosModelInjector` 用**反射替换 final 字段**，长跑稳定性需实测。
- 引入 Nacos 增加运维组件，与当前 `deploy/docker-compose.yml` 轻量部署取向冲突；若不想引入，可只用 `PromptVO` 的配置化思路自研一层轻量热更新（这就又是造轮子，不推荐）。
- 23 组配置的版本治理需要约定（建议按 `graphId/card` 命名 + Git 备份 Nacos 配置）。

---

## 二、独立分支升级后能合并回主分支吗？

**能，这正是标准做法**，前提是全量回归通过。当前仓库实况：`main` 分支，工作区有 6 个未跟踪项（本轮及上轮新增的调研报告、`docs/agent-config-poc/`、`docs/报告/` 下若干既有文档、`.workbuddy/`）。

推荐流程（命令供参考，**不代执行**）：

```bash
# 0) 先把调研产物落库，打回滚点
git add docs/agent-*.md docs/agent-config-poc/
git commit -m "docs: agent 重构调研与 Agent Config 映射验证"
git tag pre-saa-upgrade            # 回滚锚点

# 1) 开短期升级分支
git switch -c chore/saa-1.1.2-upgrade

# 2) 分支内：Boot 3.5.x + Spring AI 1.1.2 + SAA 1.1.2.0 + Extensions 1.1.2.1
#    mvn test 全量 + 四角色 Agent 冒烟 + 轨迹 JSON 兼容验证

# 3) 回归通过再合并
git switch main
git merge --no-ff chore/saa-1.1.2-upgrade
```

**四条纪律**：
1. **分支只做升级**，不在上面顺手写业务功能；否则合并时冲突面失控。
2. **冻结冲突热点文件**：`pom.xml`、`application.yml`、15 个 SAA/Spring AI 主代码文件、28 个相关测试——升级期间主分支别改这些。
3. **频繁同步**：分支存活超过几天就 `git merge main` 一次，别攒大冲突。未跟踪文件不随分支切换消失，但同名文件会在合并时冲突，所以第 0 步先提交。
4. **一次回归成本**：Boot 3.5 升级的回归很贵，建议与「并行专家 + 流式 + token 优化」放同一迭代，只付一次全量测试成本。

**回滚**：`git revert -m 1 <merge-commit>` 或 `git reset --hard pre-saa-upgrade`（后者仅限尚未推送时）；升级前保留 `application.yml`/`pom.xml` 的 `.bak` 以便对比三处 workaround。

> 提醒：`.workbuddy/` 是项目数据目录（非临时缓存），提交前建议加进 `.gitignore` 或单独说明，别误删。

---

## 三、降 Token 不降质量 + 提升响应速度（调研结论）

### 3.1 前提：先度量，再优化

在轨迹表补 `input_tokens / output_tokens / cached_tokens / model / 阶段耗时`，按「**每个成功任务的成本**」而非「每次调用成本」看。业界共识：不度量就压缩，最容易把「事实」压掉导致重试，反而更贵更慢。
同时建**黄金评测集**（100–300 条四角色真实请求 + 期望事实），每项优化前后跑 A/B：**事实一致率、章节齐全率、降级率、越权检查、P50/P95 耗时、单次 token**。现有 2016 行 `RoleAgentNarrativeVerifier` 正好能当自动裁判。

### 3.2 项目特定的 9 个方案（按「质量无损程度」排序）

| # | 方案 | 为什么对本项目的质量无损 | 预期 |
| --- | --- | --- | --- |
| 1 | **砍掉不产生信息的 LLM 调用**：四张图的专家集合固定、互不依赖、实际每轮都跑全；Supervisor 的 D 次路由 + D 次复核是纯分类/确认，用**确定性 DAG（fan-out 全专家 → AllOf 聚合 → 一次作者）**替代。复查补注（代码核实）：`TracedSupervisorEdgeAction`（775 行）里为防「路由跑偏」自研的 `MAX_ATTEMPTS` 重试、FLOOR 下限裁剪、反饿死强制派作者等兜底机制，在确定性 DAG 下**整块失去存在必要**，可一并删除 | 事实来源一个不少，反而消除「路由幻觉派错专家/预算耗尽停在半路」→ 质量**上升**；775 行路由复杂度归零 | 调用 25–45 次 → 6–10 次；token −50~70%，耗时 −50~70% |
| 2 | **并行专家 + 上下文隔离** | 每个子 Agent 拿本任务小上下文，不再重复携带全量历史；事实不丢 | 耗时 Σ→Max；输入 token 随上下文隔离下降 |
| 3 | **静态前缀缓存**：9,353 字符提示词里 7 张卡含重复禁令；抽公共条款成共享前缀、稳定内容放最前、变化内容放末尾 | 只重组不删字 | DashScope qwen-plus 隐式缓存命中部分按 20% 计费；显式缓存 10% + TTL 5min/1h；prefill/TTFT 同步下降 |
| 4 | **模型分层路由** | Supervisor/格式校验是标签分类，换 `qwen-turbo`（输入 ¥0.8/M vs qwen-plus ¥4/M，输出 ¥2/M vs ¥8/M）；专家摘要与最终作者仍用 qwen-plus。复查补注：切换前需在黄金集上验证**路由命中率与非法目标重试率不回退**（工程上已有 `MAX_ATTEMPTS`+FLOOR 兜底，风险可控但需数据背书） | 路由更便宜更快；关键生成质量不变。现状所有节点共用单一 `@Primary ChatModel`，需按节点注入 |
| 5 | **工具返回值蒸馏** | 只回 schema 相关字段、去 null/HTML/元数据；`RoleAgentFactMapper`(763 行) 等工具需审一遍 | 输入 token −25~50%，且减少「模型看花眼」 |
| 6 | **上下文窗口瘦身**：`message-window=8` 传全量历史 → 只传各专家结构化 digest（`output_key` 值）+ 最近 1–2 条；已消费的原始工具结果用短占位替换 | 事实以 digest 形式保留（项目 prompt 本就要求「不得改写前序专家事实」） | 长链路输入 token −30~60% |
| 7 | **结构化输出 + 服务端模板渲染**：四张 final author 都是固定章节骨架（7/4/3/6 节）且被 verifier 逐行校验 → 让模型输出 JSON 字段，服务端渲染 Markdown | 章节 100% 齐全、标题格式零违规，**消除格式降级与重试**（重试当前很贵）；数字仍逐字照抄 | 输出 token 下降 + 降级率下降，质量更稳 |
| 8 | **结果/语义缓存**（按 user+role+数据版本做 key） | 只缓存同一身份、同一数据快照的分析；TTL 与业务时效绑定 | 高频重复请求零调用；**必须做身份隔离**，否则越权 |
| 9 | **流式输出（感知提速）** | 不改内容 | 首字 <5s；不减少总耗时但解决 100–150s 白屏；配合 `streamMessages` |

**关键判断**：当前架构里大部分 token 花在「重复传送同一批指令 + 路由/复核/格式重试」上，**这些调用不产生任何新事实**——砍掉它们是纯收益，不存在「降质量换速度」的权衡。真正需要小心的是「压缩事实」，所以方案 5/6 必须保留结构化 digest 与逐字事实，并用黄金集把关。

### 3.3 质量护栏（写进验收口径）

- 事实一致率 100%（数字/姓名/状态逐字比对，由 verifier + 黄金集双重判定）；
- 章节齐全率 100%、越权用例 0 通过、降级率不高于基线；
- 每上一个方案跑一次 A/B，任一指标回退即回滚该方案；
- 「不降质量」的底线：**不删事实、不换事实来源、不做有损摘要**；只重组指令模板、只砍空转调用。

### 3.4 量化预期（保守区间）

| 指标 | 现状 | 方案 1–7 全落地 |
| --- | --- | --- |
| LLM 调用/次 | 25–45 | 6–10 |
| 输入 token/次 | 基线 | −40~60% |
| 输出 token/次 | 基线 | −10~25%（结构化输出） |
| 端到端 P50 | 100–150s | 30–50s |
| 首反馈时间 | ~100s（白屏轮询） | <5s（SSE 进度/流式） |
| 事实一致率 | 基线 | 不降（验收口径锁定） |

> 业界参照：模型级联 40–70%、上下文压缩 30–60%、缓存 20–50%、工具输出蒸馏 25–50%；成熟项目组合优化可达 60–75% 总成本下降且任务完成率提升（多家 2026 年生产复盘）。

---

## 四、决策记录：路线 A（用户已确认）

**选择**：同栈升级 Spring AI Alibaba 1.1.2.x + 用官方原语替换自研轮子；不引入 Dify 等异构平台。

**建议落地顺序**（每步都有验收，避免大爆炸重构）：

| 阶段 | 动作 | 验收 |
| --- | --- | --- |
| 0 | 分段耗时/token 打点 + 黄金评测集 | 有真实 P50/P95 与基线指标 |
| 1 | 独立分支做 Boot 3.5.x + SAA 1.1.2.0 升级 POC | `mvn test` 全绿、14 个 SAA 测试通过、四角色冒烟 |
| 2 | 单卡 Agent Config POC（本轮样例） | 5 条验收口径全过，尤其越权回归 |
| 3 | 用官方 Supervisor/并行条件边/AllOf 替换自研串行拓扑 | 调用次数下降、黄金集质量不回退 |
| 4 | 迁移 23 组 Prompt 到 Nacos + 图预编译缓存 | 热更新生效、重启次数为 0 |
| 5 | 模型分层 + 缓存 + 结构化输出 + 流式 | token/耗时达标、A/B 无回退 |
| 6 | 全量回归 → `merge --no-ff` 回 main | 回归报告 + 回滚点保留 |

**保留清单（业务资产，不动）**：4 图 19 卡文本、`AgentScopeResolver` 身份边界、工具白名单、降级契约、轨迹表结构、前端角色工作台。
**替换清单（轮子）**：自研 YAML Loader/Validator、`AgentGraphRegistry` 每次重编译、串行条件边、`TracedChatModel` 轨迹记录（→ Observation starter）、2016 行验证器（→ Admin 评估器 + 保留事实门禁）。

---

## 附：本轮新增文件

| 文件 | 说明 |
| --- | --- |
| `docs/agent-config-poc/validate_mapping.py` | 映射验证脚本（只读 YAML，可重复运行） |
| `docs/agent-config-poc/mapping-validation-result.md` | 自动生成：21 项字段判定 + 每图清单 |
| `docs/agent-config-poc/nacos-example/*.json` | 4 个 Nacos POC 配置（含 URL+Key 的 model.json） |
| `docs/agent-config-poc/nacos-example/topology-skeleton.yml` | 必须留在 Java 侧的骨架示例 |
| `docs/agent-config-mapping-and-token-optimization.md` | 本报告 |

**未验证项**：未启动 Nacos、未引入 starter 依赖、未执行编译或运行时 POC；映射结论为静态字段对照 + 官方 VO 源码结构推导，需按 1.7 的 POC 步骤实测确认（尤其反射热更新与 localTools 合并行为）。

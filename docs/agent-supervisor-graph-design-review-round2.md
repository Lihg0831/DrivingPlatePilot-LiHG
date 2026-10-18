# 设计补充清单（第二轮）：§10.1 verifier 规格补丁 + 遗留项

**日期：** 2026-09-16
**评审对象：** `docs/superpowers/specs/2026-09-16-agent-supervisor-graph-design.md`（904 行，16 条补充项已合并）
**对照基准：** `docs/agent-supervisor-graph-prompt.md`、`docs/agent-supervisor-graph-design-review.md`
**本文性质：** 给实施者的**第二轮补充清单**。只改设计文档，不动任何代码。
**结论摘要：** 第一轮 16 条（S1~S16）已 16/16 落实。本轮只有一处高优先级问题：§10.1 的 `RoleAgentNarrativeVerifier` 约束缺少规格，按现有实现会产生 4 类误杀。下面 V1~V6 是规格补丁，R1~R4 是遗留小不一致，F1~F2 是 M1 的实施验证项。

## 编号约定

| 前缀 | 含义 |
| --- | --- |
| **V** | verifier 规格补丁（高优先级，必须先补） |
| **R** | 遗留不一致修订（文档层面小改动） |
| **F** | M1 File Map 追加的验证项 |

应用顺序：**V1 → V2 → V3 → V4 → V5 → V6**（这六条互相依赖，建议一次性写完），再 R1~R4，最后把 F1~F2 加进 M1 的 File Map。

---

## 零、为什么必须补：现有 verifier 的 6 个实现事实

以下全部来自 `springboot/src/main/java/com/jiakao/ydt/agent/role/service/RoleAgentNarrativeVerifier.java`（482 行）的实际读取，实施者可自行复核行号。

| # | 事实 | 行号 | 对 delivery 的后果 |
| --- | --- | --- | --- |
| 1 | `verifiedOrFallback(...)` 返回值经过 `bound(...)`：压平所有空白并**截断到 180 码点** | 48–58、475–481 | 若对 delivery 调用它，完整 Markdown 会被截成 180 字单行，交付物报废 |
| 2 | `isSafe(candidate, allowed, deterministicSummary)` 在 `deterministicSummary != null` 时要求**候选的数字集合与该摘要的数字集合完全相等** | 97–100 | 完整报告必然含摘要之外的数字 → 必拒 |
| 3 | `ACTION_WORDS` 含 **"安排"、"预约"、"通知"**，且是**无条件拒绝**（`contains` 即拒，不查 allowed） | 29–32、102–106 | 驾校图的 `SCHOOL_COACH_LOAD` 事实含"待办预约数"，交付物几乎必然出现"预约" → 必拒。注：`SAFE_WORDS` 自己也收了"安排""预约"（40–41 行），说明本意是安全词，两者冲突 |
| 4 | `STATUS_WORDS` 含"正常/异常/失败/未通过/停滞"等，需 `allowed` 恰好包含才放行 | 33–36、107–111 | `allowed` 由服务端文本 tokenize 得到，不保证包含这些词 → 可能误拒 |
| 5 | 中文串必须能被 `SAFE_WORDS ∪ allowed` **逐字贪心拼完**，拼不上即拒 | 437–456 | 自由撰写的 Markdown（标题、连接词、建议用语）几乎必然出现词表外词汇 → 大面积拒 |
| 6 | `isFactLevelSafe` 按 `[，。；、,;:：!?！？\n\r]` 分句；`\|` **不是分隔符**；任一句子**数字超过 1 个即拒**；**同一个人名全篇只能出现一次** | 156–202（191–193、187–189）、311 | Markdown 表格行（如 `\| 张三 \| 45分 \| 8次 \|`）会被视作单一句、含 2 个以上数字 → 必拒；长报告里同一学员被多次提及 → 必拒 |

**另外**：`isSafe` 在候选文本"脱敏后会发生变化"时直接判不安全（93 行、70 行）。所以对 delivery 必须先明确"先脱敏再校验"还是"出现敏感词即判不合格"，两者行为不同。

---

## 一、V：§10.1 verifier 规格补丁（高优先级）

**插入位置：** §10.1 末尾（建议作为 §10.1 的子节），或紧邻 §10.2 之前。

### V1｜适用方法与调用约束

**建议措辞：**

> #### 10.1.1 事实约束的适用方法与调用约束
>
> 事实约束对 `delivery` 只允许使用**布尔门禁**语义，调用约束如下：
>
> 1. 只使用 `isSafe(...)` 的布尔返回，**禁止**对 `delivery` 调用 `verifiedOrFallback(...)`——后者的返回值经过 `bound(...)`，会把交付物压缩为单行并**截断到 180 码点**，交付物将被破坏；
> 2. 校验时**不得传入 `deterministicSummary`**（`isSafe` 的三参重载）：该参数要求候选文本的数字集合与确定性摘要**完全相等**，对完整报告必然失败。需要数字约束时按 V2 的抽取式断言实现；
> 3. 校验前必须完成脱敏：`delivery` 必须先经 `RoleAgentSensitiveDataPolicy.redactModelText(...)`，并对**脱敏后的文本**做校验（`isSafe` 在"脱敏会改变文本"时直接判不安全）；
> 4. 必须明确失败语义（见 V6），不得让"校验失败"静默变成"用模板顶替交付物"。
>
> `RoleAgentNarrativeVerifier` 现有的 `verifiedOrFallback(...)` 保留给 ≤180 字的叙事摘要与兼容格式化字段，**不用于 `delivery`**。

**验收：** `FinalAuthorTrustedDataVerifierTest` 增加断言：对一份 >180 字、含换行的合法 `delivery` 调用门禁后，文本**长度与换行结构不变**（证明未走 `bound`）；对同一文本传入 `deterministicSummary` 时按 V2 的规则处理而非整体拒绝。

---

### V2｜校验对象分层：抽取式断言取代整篇词表消费

**建议措辞：**

> #### 10.1.2 校验对象分层
>
> `delivery` 的事实约束**不是**"把整篇文本喂进词表消费"，而是**分层抽取式断言**。按下列四类分别校验：
>
> | 类别 | 抽取方式 | 通过条件 |
> | --- | --- | --- |
> | 数字（含量、分、率、次数、天数） | 抽取全部数字 token | 每个数字都能在 `trusted_role_data` 对应的服务端事实中找到同值项 |
> | 专有名词（学员/教练/驾校显示名） | 与事实行的 `displayName` 做匹配 | 只能命中事实行中已存在的名字；同名多行且无法区分时判不合格 |
> | 状态词 | 匹配既有 `STATUS_WORDS` 词表 | 该状态必须由对应事实行支持 |
> | 动作词 | 匹配写操作动词表 | 命中即不合格（写操作禁止） |
>
> 除上述四类外，**其余自然语言文本不做词表约束**（标题、连接词、建议用语、解释性说明均放行）。
> 该分层取代"整篇 token 必须能被词表拼完"的做法，理由：完整 Markdown 报告的词汇量远大于服务端事实词表，逐字消费必然失败，会让每一次运行都进入降级。
>
> 以下三条来自现有 `isFactLevelSafe` 的规则**不适用于 `delivery`**，需在实现中显式关闭或调整：
> - "单个句子内数字超过 1 个即不合格"——Markdown 表格行会因此必然失败（`|` 不是现有分句分隔符）；
> - "同一个人名全篇只能出现一次"——长报告会在不同章节重复提及同一学员；
> - 既有 `ACTION_WORDS` 中含"安排""预约"，与 `SAFE_WORDS` 中的同名词冲突，且驾校业务的"待办预约数"是正常事实词，需要按 V3 收窄。

**验收：** `FinalAuthorTrustedDataVerifierTest` 断言：
① 一份含 2 行以上 Markdown 表格、每行 3 个数字的 `delivery`（数字全部来自事实）**通过**；
② 同一份文本把其中一个数字改成事实中不存在的值时**被拒**；
③ 同一份文本把某个学员名改成事实中不存在的名字时**被拒**；
④ 同一份文本在两个章节重复提及同一学员时**通过**；
⑤ 文本中出现"提交/审批/分配/通知/发送"任一动词时**被拒**。

---

### V3｜词表边界修正（写操作动词表收窄 + 状态词按图注入）

**建议措辞：**

> #### 10.1.3 词表边界
>
> 1. **写操作动词表收窄**：对 `delivery` 只拦截真正的写操作语义——`提交`、`审批`、`批准`、`分配`、`通知`、`发送`、`删除`、`创建`、`修改状态`、`变更状态`，以及对应英文词。
>    **"安排"与"预约"是只读业务词**（驾校/教练事实里存在"待办预约数"、"预约记录"），不得作为 delivery 的拒绝条件；仅在同时出现写操作宾语（如"发出通知"、"执行分配"）时才判不合格。
> 2. **状态词按图注入**：每张图的 `allowedTokens` 必须由该图的事实集预置状态词（例如"正常/异常/未通过/停滞/已完成"由对应事实行的状态字段派生），不得依赖对服务端文本 `tokenize` 的偶然命中。
> 3. **知识类内容不受事实词约束**：`knowledge_expert` 的题库证据属于公开知识，不是业务事实；交付物引用题库知识时只做 Markdown 安全子集与敏感数据约束，不做事实 token 约束。

**验收：** `FinalAuthorTrustedDataVerifierTest` 断言：含"待办预约数 12 条"的驾校交付物**通过**；含"向学员发送通知"的同一交付物**被拒**；含"题库证据显示该章节易错"的学员交付物**通过**。

---

### V4｜分句与结构约束（表格、长文档）

**建议措辞：**

> #### 10.1.4 结构约束
>
> 由于 `delivery` 允许 Markdown 表格（§10.2），分句规则必须把 **`|` 与行边界一并作为分句分隔符**，保证每个表格单元格的数值各自成句；
> 同时取消"同一人名全篇仅一次"的限制，改为"**同一句内同一人名只能绑定一组事实**"。
> 上述调整只作用于 `delivery` 路径；≤180 字叙事摘要与兼容格式化字段继续沿用现有 `isSafe` 全部规则，不放宽。

**验收：** `FinalAuthorTrustedDataVerifierTest` 断言：`| 张三 | 45 | 8 |` 形式的三列表格（张三、45 分、8 次均来自同一事实行）**通过**；把"45"与"8"错配到另一个学员的行时**被拒**。

---

### V5｜兼容格式化：逐字段校验，不得校验 JSON 信封

**建议措辞：**

> #### 10.1.5 兼容格式化的校验方式
>
> 兼容格式化返回的是结构化 JSON。事实约束必须**逐字段作用于叙事字段的值**（`summary`、`priorities[]`、`recommendations[]`、`actions[]`、`situation`、`warnings[]`），
> **不得**把序列化后的 JSON 整体送去校验——JSON 的字段名（如 `summary`、`priorities`）属 ASCII，既不在事实词表也不在安全词表，会导致整体拒绝。
>
> 服务端事实字段（`facts`、`coverage`、`sources`、`steps`、学生统计字段）不参与模型输出校验，由服务端直接填充。

**验收：** 新增 `NarrativeFormatterFieldVerificationTest`：断言合法格式化 JSON **通过**（证明未对信封校验）；把某个 `priorities[].evidence` 的数值改成事实外数值时**被拒**且该字段整体降级，而其余字段与 `delivery` 不受影响。

---

### V6｜失败后的行为必须定义

**建议措辞：**

> #### 10.1.6 事实约束失败后的行为
>
> `delivery` 未通过事实约束时，按下列顺序处理，不得静默用模板顶替：
>
> 1. **重试一次** final author 生成（把失败原因作为反馈注入该轮用户消息），该次调用计入 `maxLlmCalls` 与 `maxTotalTokens`；
> 2. 重试仍失败时，进入 §12.2 的明确降级出口：`degraded=true`、`status=DEGRADED`、`delivery` 非空且写明"交付物未通过事实约束，以下为降级输出"，正文由已生成的部分内容与 `RoleAgentNarrativeTemplates` 的最小兜底文本构成；
> 3. 轨迹写 `finalize` 事件并带 `degraded=true` 与 `guardrailTripped`（取值如 `DELIVERY_FACT_CONSTRAINT`）；
> 4. **禁止**在校验失败时改用未标注的确定性模板伪装成功——这会同时违反 I0 与 §12.2。
>
> 失败重试属于模型决策之外的**服务端校验反馈**，不改变 I0 的判定：正常路径的交付物仍必须由模型产出。

**验收：** `FinalAuthorTrustedDataVerifierTest` 断言：注入一次必然失败的事实（例如模型输出固定含事实外数字）时，final author 被调用**两次**，随后返回 `DEGRADED` 且 `delivery` 非空并包含降级原因；`orchestration.guardrailTripped == "DELIVERY_FACT_CONSTRAINT"`。

---

## 二、R：遗留不一致修订

### R1｜§3 决策表行 85 与 §13.1 对齐

**位置：** §3 表格"旧代码"行（当前行 85）

**建议措辞：**

> | 旧代码 | 旧编排类保留为**兼容调用与历史读取组件**；**不得在护栏、provider 故障、超时、final author 失败等任何降级路径上执行**（见 §13.1），不驱动正常生产路径 |

**理由：** 现表格写的是"保留为兼容/降级组件"，与 §13.1"任何降级路径上都不得执行"直接冲突。这类残留矛盾在实施时最容易被选择性执行。

---

### R2｜明确 M1 的最小图就是 `placeholder_graph`

**位置：** §16.3 M1 行（当前行 865）

**建议措辞：**

> M1 的"两专家最小图"**即 `placeholder_graph`**（先实现两个专家的最小形态），M2 再把它扩展到与生产图同构；不再单独引入第二张测试图。

**理由：** 否则实施阶段会出现"最小图"和"占位图"两张测试图，且 §16.2 的"占位图完整轨迹"与 M1 的验收对象不一致。

---

### R3｜§12.1 核算口径修正

**位置：** §12.1（当前行 716）

**建议措辞：**

> 正常路径模型调用数的口径。**每次派发（无论是派给专家还是派给 final author）都要一次路由调用**，因此路由次数 = 被派发节点数。
>
> 以 5 张卡的学生/教练/驾校图（4 名专家 + 1 名 final author）为例：
>
> | 口径 | 计算 | 合计 |
> | --- | --- | --- |
> | 退化下限（只派发 1 名专家后直接交付） | 1 专家 + 2 路由 + 1 交付物 + 1 格式化 | **5 次** |
> | 全量扇出（4 名专家各派发一次） | 4 专家 + 5 路由 + 1 交付物 + 1 格式化 | **11 次** |
>
> 管理员图为 4 张卡（3 名专家 + 1 名 final author）：
>
> | 口径 | 计算 | 合计 |
> | --- | --- | --- |
> | 退化下限 | 1 + 2 + 1 + 1 | **5 次** |
> | 全量扇出 | 3 专家 + 4 路由 + 1 交付物 + 1 格式化 | **9 次** |
>
> 上述均**未计入**专家 ReAct 多轮、非法路由重试与 §10.1.6 的交付物重试。
> 同步 40 秒预算应按**全量扇出**核算：5 卡图 11 次调用时单次平均可用时间约 **3.6 秒**（不是按 9 次算出的 4.4 秒）；管理员图 9 次调用时约 **4.4 秒**。
> 同步入口定位为短路径且允许降级，异步入口是长链路的主要推荐路径。`maxLlmCalls=24` 对 5 卡图全量扇出（11 次）保留约 2 倍余量，可用于 ReAct 多轮与重试。

**理由：** 原文写作"5 次专家模型 + 至少 2 次 Supervisor 路由 + 1 次 final author + 1 次兼容格式化 = 至少 9 次"，存在两处问题：① 5 张卡里含 1 张 final author，与后面的"+1 次 final author"重复计数；② 取"至少 2 次路由"相当于只派发 1 名专家，那条路径产不出完整报告，不是可用下限。按全量扇出核算应为 11 次（管理员图 9 次），否则实施者会按偏乐观的预算设计。

---

### R4｜§11.3 摘要措辞与 §11.2 对齐

**位置：** §11.3（当前行 675）

**建议措辞：**

> 日志不能包含 prompt、工具参数或模型输出原文；但必须包含每次 LLM 调用的输入与输出摘要——**摘要指经 `RoleAgentSensitiveDataPolicy` 脱敏后截断至最多 200 字符的片段**，与 §11.2 事件合同的 `summary` 字段口径一致。

---

## 三、F：M1 File Map 追加的验证项

### F1｜新增 starter 的自动配置影响验证

**位置：** §16.3 M1 行的"必须通过"列，或实施计划的 M1 File Map

**建议措辞：**

> M1 必须验证新增 `spring-ai-alibaba-starter-dashscope` 的自动配置影响：
> 1. 启动测试确认容器内不存在因新自动配置产生的 bean 歧义（特别是 chat、embedding、tool 相关）；
> 2. 现有 `RagFeatureConfigurationTest`、`OpenAiChatServiceSpringConstructionTest`、`RagExternalClientLazyTest` 继续通过；
> 3. 若出现歧义，优先用 `@ConditionalOnMissingBean` 或显式 `@Primary` 收敛，**不得**通过关闭自动配置来规避（那会同时失去 `ChatModel`）。

**理由：** 该 starter 的 autoconfigure 依赖包含 `spring-ai-autoconfigure-model-chat-client`、`spring-ai-autoconfigure-model-tool`、`spring-ai-autoconfigure-model-embedding-observation`。项目另有一套自研的 RAG 嵌入通道（`rag/service/DashScopeEmbeddingClient` + 自研 `EmbeddingClient` 接口），需要确认不会相互干扰。

---

### F2｜确认 mcp 依赖排除仍然生效

**位置：** 同上

**建议措辞：**

> 现有 `springboot/pom.xml` 对 `io.modelcontextprotocol.sdk:*`（`mcp`、`mcp-json`、`mcp-json-jackson2`）在 dashscope 与 agent-framework 上有显式排除。
> 新增 starter 后必须验证这些排除**依然生效**（`mvn -o dependency:tree` 中不出现被排除的 artifact），避免引入新的传递依赖与版本冲突。

---

## 四、补充项 → 验收映射

| 编号 | 证明它被落实的测试 / 证据 |
| --- | --- |
| V1 | `FinalAuthorTrustedDataVerifierTest`：长文本与换行结构不被改变 |
| V2 | `FinalAuthorTrustedDataVerifierTest`：表格含多数字通过、事实外数字/人名被拒、同名多次通过、写操作动词被拒 |
| V3 | `FinalAuthorTrustedDataVerifierTest`："待办预约数"通过、"发送通知"被拒、知识引用通过 |
| V4 | `FinalAuthorTrustedDataVerifierTest`：表格三列（同事实行）通过、跨行错配被拒 |
| V5 | `NarrativeFormatterFieldVerificationTest`：JSON 信封不被整体校验；单字段降级不影响 delivery |
| V6 | `FinalAuthorTrustedDataVerifierTest`：失败重试恰为 2 次调用 → `DEGRADED` 且 `guardrailTripped="DELIVERY_FACT_CONSTRAINT"` |
| R1 | 文档自查：§3 表格与 §13.1 措辞一致 |
| R2 | 文档自查：§16.3 M1 与 §16.2 指向同一张 `placeholder_graph` |
| R3 | 文档自查：§12.1 给出退化下限/全量扇出两个口径（5 卡图 11 次、管理员图 9 次），且 3.6 秒假设正确 |
| R4 | 文档自查：§11.3 与 §11.2 的摘要口径一致 |
| F1 | M1 启动测试输出 + 三个现有测试通过 |
| F2 | `mvn -o dependency:tree` 输出中无被排除的 mcp artifact |

> 注：§16.1 已经列入 `FinalAuthorTrustedDataVerifierTest`（当前行 833），上述 V1~V4、V6 的断言**并入该测试**即可，不必新增测试类；仅 V5 需要新增 `NarrativeFormatterFieldVerificationTest`。

---

## 五、仍然正确的部分（**保留原样，不要重写**）

第一轮已落实、本轮复核无问题的部分，实施时请勿改动：

- §5.2 的启动期 fail-fast 校验 11 条（机械式检查放启动期，语义检查放测试——这个分工是对的）；
- §5.3 末关于 19 张卡 `systemPrompt` 逐字承载与"缺语义只在末尾追加"的规则；
- §6.2 的 `known_outputs` 强制 String + `includeContents=true` + 负向断言；
- §6.3 路由语义（1 次调用 + 闭集 + 反馈上次非法值重试 2 次 + 第三次抛出）；
- §6.4 final author 锁；
- §7.1 模型候选唯一性 + 离线构建声明；
- §11.2 事件合同全部字段，特别是"hash 必须基于脱敏后文本计算，不得先 hash 原始文本"；
- §11.3/§11.4 人可读日志与批量导出；
- §13.1 降级权限约束；
- §16.3 的 M1~M5 划分与"M4 未通过前不进入 M5"；
- §16.4 subagent 执行规则；
- §18 文档交付五节。

---

## 六、落地顺序与提交

**顺序**

1. 先写 **V1~V6**（这六条是一组，必须一次写完，否则规格自相矛盾）；
2. 再改 **R1~R4** 四处措辞；
3. 最后把 **F1~F2** 加进 M1 的 File Map；
4. 更新设计文档"状态"行。

**建议提交信息**

```
docs(design): 补充交付物事实约束的规格与第一轮遗留修订

- 明确事实约束对 delivery 只做布尔门禁，禁止 verifiedOrFallback 的 180 字截断
- 事实约束改为分层抽取式断言（数字/专名/状态/动作），不再整篇词表消费
- 收窄写操作动词表，"安排/预约"恢复为只读业务词；状态词按图注入
- 分句规则纳入表格分隔符，取消"同一人名全篇仅一次"限制
- 兼容格式化改为逐字段校验，不对 JSON 信封校验
- 定义事实约束失败后的重试与 DEGRADED 出口
- 修订 §3 表格与 §13.1 的冲突、M1 与占位图的关系、§12.1 调用数核算口径
- M1 File Map 追加 starter 自动配置与 mcp 排除的验证项
```

**说明**：本文只提出对设计文档的补充，未修改 `2026-09-16-agent-supervisor-graph-design.md`（位于 superpowers worktree），也未改动任何代码。

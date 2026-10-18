# 四角色 Agent 功能评审报告

**评审视角**：使用者（四个角色真实用起来怎么样） + 高级软件工程架构师（结构、边界、可维护性、演进风险）
**评审基线**：`main` @ `5f2b863`（2026-09-21），`springboot/` 工作区干净（0 改动）
**实测证据**（本轮亲自跑，非引用文档）：

```
mvn -B test   →   Tests run: 1188, Failures: 0, Errors: 0, Skipped: 11
                  BUILD SUCCESS   Total time: 31.869 s
```

11 个 skipped 全部是环境门控（DashScope 凭据 5 + 真 MySQL 集成 5 + JVM `--add-opens` 1），不是失败。

---

## 一、结论速览

| 维度 | 评级 | 一句话结论 |
|---|---|---|
| 功能覆盖 | ★★★★☆ | 四角色 9 类分析 + 19 张专家卡，业务闭环完整、有真实产出 |
| 分层架构 | ★★★★☆ | 入口 / 编排 / 事实 / 输出 四层清晰，扩展点收敛到一份 YAML |
| 数据边界与安全 | ★★★★☆ | 授权极干净（客户端无法扩权）+ 工具四道门；但**仓库提交了明文凭据**，扣一星 |
| 输出准确性 | ★★★☆☆ | 反编造极强，但机制是"提示词 + 词表门禁"，属打地鼠式脆弱 |
| 运行稳定性 | ★★★☆☆ | 异步道（120s）稳定；同步道（40s）被预算饿死，靠隐藏入口规避 |
| 可维护性 | ★★☆☆☆ | 巨型类 + 提示词/判据大量复制 + 死配置死代码 |
| 工程纪律 | ★★★★★ | 规格/计划/证据/验收文档完备且诚实，含公开自我更正 |

**总体判断**：这不是一个"还没做完"的 agent 功能，而是一个**已经交付、并且被真实运行反复打磨过的生产系统**。它的短板不在功能缺项，而在**实现机制的健康度**：把大量正确性责任压在一次性的提示词条款与一个 2100 行的词表校验器上。

---

## 二、四角色功能矩阵（做了什么）

| | 学员 STUDENT | 教练 COACH | 驾校 SCHOOL | 管理员 ADMIN |
|---|---|---|---|---|
| 图 | `student_driving_graph` | `coach_teaching_graph` | `school_operation_graph` | `admin_governance_graph` |
| 入口 | `POST /ai/driving-agent/advice` | `POST /ai/role-agent/analyses` | 同左 | 同左 |
| 授权 | `hasRole('STUDENT')` | `hasAnyRole('COACH','SCHOOL','ADMIN')` | 同左 | 同左 |
| 分析类型 | **无枚举**（subject/goal/topK/windowDays） | 学员风险盘点 / 近期教学计划 / 考试准备度 | 运营健康盘点 / 教练负载分析 / 学员进度风险 | 平台运营总览 / 数据质量检查 / AI治理检查 |
| 专家卡 | 4（档案/错题本/模考/题库）+ 作者 | 4（名册/理论薄弱/准备度/知识）+ 作者 | 4（负载/评价/进度/漏斗）+ 作者 | 3（总览/数据质量/AI治理）+ 作者 |
| 事实工具 | `STUDENT_PROFILE`、`MOCK_EXAM_STATS`、`WRONG_BOOK`、`KNOWLEDGE_SEARCH` | `COACH_FACTS`、`COACH_THEORY_STATS`、`COACH_THEORY_WEAKNESS`、`COACH_READINESS`、`KNOWLEDGE_SEARCH` | `SCHOOL_FACTS`、`SCHOOL_COACH_LOAD`、`SCHOOL_COACH_REVIEWS`、`SCHOOL_STUDENT_THEORY`、`SCHOOL_ENROLLMENT_FUNNEL` | `ADMIN_FACTS`、`ADMIN_ONBOARDING`、`ADMIN_ENROLLMENT`、`ADMIN_DATA_QUALITY`、`ADMIN_AI_GOVERNANCE` |
| 数据范围 | 仅本人 | 本人名下**且同校**的学员 | 本驾校 | 平台聚合（不含个人明细） |
| 输出 DTO | `DrivingAgentResponse`（**另一套**） | `RoleAgentAnalysisResponse` | 同左 | 同左 |
| 共享豁免 | `KNOWLEDGE_SEARCH`（公开题库证据，四图都可声明） | | | |

**功能完成度**：四角色全部具备"服务端取证 → 多专家分析 → 终稿作者成文 → 结构化字段 + Markdown 报告 → 落库/历史/下载"的完整链路，并且有真实运行证据（见该仓库 `docs/superpowers/evidence/` 下多轮端到端验收）。

**一处不对称（值得收敛）**：学员侧是**独立的一套契约**——没有 `analysisType` 目录、没有 `priorities` / `recommendations` 字段、走另一个 DTO 与另一个前端面板（`vue/src/features/role-agent/catalog.js:1` 的 `ROLE_KEYS = ['COACH','SCHOOL','ADMIN']` 明确把学员排除在目录之外）。这使"四个角色"在代码层面实际是"1 + 3"两种形态，任何跨角色能力（历史、导出、审计、前端复用）都要做两份。

---

## 三、整体架构格式

### 3.1 分层

```
① 入口层   RoleAgentController / DrivingAgentController
           └ 字段闭集解析(RoleAgentRequestParser) → 限流/长度(AiRequestGuard) → 角色目录校验(RoleAgentRuntime)
              → 同步 executeSync(40s) 或 异步 AgentGraphAsyncExecutor(120s)
② 编排层   AgentGraphRegistry → AgentGraphBuilder → StateGraph
           └ 拓扑固定：START → transparent → supervisor → (条件边){专家…, FINISH} → finalize → END
             每个专家强制回边到 supervisor；唯一收口 finalize 固化交付物
           └ 19 张角色卡 + 4 个 supervisor 全部来自 agent-graphs.yml（唯一提示词源）
           └ AgentGraphGuardrail 单实例：maxRounds / maxLlmCalls / maxTotalTokens / maxDeadline
③ 事实层   AgentScopeResolver（身份→范围，不可被客户端覆盖）
           → RoleAgentFactReader / RoleAgentFactMapper（SQL 全部带 scope 谓词 + 时间上界）
           → RoleAgentFactBundle（人员 100 行 / 聚合 50 行上限，超限截断 + caveat）
④ 输出层   双轨：
           结构化字段 ← RoleAgentResultAssembler（服务端确定性基线）
           叙事/正文  ← AgentCompatibilityFormatter（模型，逐字段过事实门禁，失败即整字段回落）
           交付物     ← AgentGraphResultAssembler（事实门禁 + 一次重试 + 降级标注 + 交付物清洗）
```

### 3.2 关键设计特征

- **扩展格式收敛**：新增一个专家只需改 `agent-graphs.yml`（加卡 + 加进 `allowed_targets`），编排 Java 零改动；`AgentGraphConfigurationValidator` 在**启动期** fail-fast（图 ID 重复、`output_key` 冲突、工具归属错配、非唯一 final author、闭集漏项）。
- **只读铁律**：图链路只暴露只读事实工具，写操作没有入口；交付物禁止写操作祈使句。
- **配置权威单点**：护栏预算只在 `agent-graphs.yml` 生效。
- **降级不空白**：任何失败最终都变成"`[降级]` 标注 + 保留作者已产出原文"的非空交付物，且**始终 HTTP 200 + `R.ok`**；用户看不到空白页或 500。
- **可观测**：每次运行落 `biz_ai_agent_run`（含 `trajectory_json` 全事件、token、turns、llmCallCount、护栏名、终稿节点）；可选 JSONL 镜像与人读轮次日志。

### 3.3 输出格式（用户实际看到什么）

后端统一 DTO 20 个字段（`RoleAgentAnalysisResponse`）。前端 `RoleAgentResult.vue` 按固定顺序渲染，**交付物正文在最上方**：

```
① 交付物正文(AgentDelivery，唯一 Markdown) → ② 分析范围/数据时间 → ③ 当前状态(situation)
→ ④ 结论摘要 → ⑤ 优先级项 → ⑥ 事实依据 + 覆盖范围 → ⑦ 下一步行动/建议
→ ⑧ 数据告警 → ⑨ 数据不足/降级说明 → ⑩ RAG 证据 → ⑪ 图编排摘要
→ ⑫ 图执行轨迹 → ⑬ Tool 轨迹 → ⑭ NO_DATA 空态
```

**交付物正文**是本轮重点改造的阅读路径：`AgentDelivery.vue` 把 Markdown 按 `##` 切成**章节卡片**，顶部给 1–N 的**章节导航**，并保证交付物区域内零 `id`（避免锚点污染全局 DOM）。无交付物时显示"本次运行暂无交付物"。

**结构性冗余（要正视）**：交付物的固定章节（教练"本期教学重点 / 分组建议 / 训练动作 / 复习节奏"、驾校"运营结论 / 优先级问题清单 / 数据覆盖范围"）与页面 ④⑤⑥ 三块**一一对应**；而 ④⑤ 又是模型"拿交付物再摘要"的产物（`AgentCompatibilityFormatter.java:527-528`）。结果是**同一个结论用户要读两遍**，且两处措辞可能不一致。

空态与降级态：`NO_DATA` 时页面近空白且自相矛盾——顶部"本次运行暂无交付物" + 摘要"当前范围暂无可分析数据" + 底部重复同一句话的空态，并且**永远渲染**"该历史任务暂无图轨迹"；`facts/coverage` 被抑制，用户看不到"覆盖 0 行"。降级时 `resultState → PARTIAL`，显示"部分完成" + 兜底一句"部分数据暂不可用"，交付物前加 `[降级]` 通知。整体失败且无 payload 时 `result = null`，主列 `v-if="result"` 导致**页面只剩一条告警**，而重试按钮只在侧栏历史里。

---

## 四、需要完善的功能

### 🔴 立即处理（本轮评审发现，优先级高于下面的 P0）

**A. 仓库里提交了明文生产凭据**

`springboot/src/main/resources/application.yml` **被 git 跟踪**（`.gitignore` 只忽略 `.env*`，不覆盖它），而该文件内含：

- 数据库 root 明文口令（`:34`，形如 `password: Lhg…`）；
- **同一把 DashScope API Key 硬编码三处**（`:51`、`:135`、`:137`，形如 `${DASHSCOPE_API_KEY:sk-ws-…}`）——注意这是"内联缺省值"，即**没有环境变量时就会用这把真实的 Key**。

这是仓库级凭据泄露，且 `RoleAgentSensitiveDataPolicy` 的脱敏正则只认 `password=` 而**不认 YAML 的 `password:` 形式**（`RoleAgentSensitiveDataPolicy.java:16`），所以它不会在任何输出里被自动遮蔽。

建议（按顺序）：**先轮换凭据**（数据库口令 + DashScope Key），再把 `application.yml` 改成只保留占位符（`${DASHSCOPE_API_KEY}` 无缺省、DB 口令走环境变量），并考虑清理 git 历史。注意：**仅删文件不轮换等于没修**。

**B. 学员图的"统计范围"选择器会导致必然降级（用户可触达）**

学员页面提供"统计范围"下拉，可选 **近 7 / 30 / 90 / 180 天 / 近 1 年**（`DrivingAgentPanel.vue:23-29`，默认 365）。但图内两条取数路径的窗口口径**不一致**：

| 路径 | 窗口来源 | 实际值 |
|---|---|---|
| 预读事实（用于构建事实集，即**门禁的对照基准**） | 客户端 `request.periodDays()`（`AgentGraphExecutionService.java:1046`） | 用户在页面上选的（如 30 天） |
| 模型中途调用的学员工具（`MOCK_EXAM_STATS` / `WRONG_BOOK`） | `studentScope.periodDays()`，而该 Scope 由 `AgentGraphRegistry.requireIdentity` 以**单参**解析（`AgentGraphRegistry.java:779`）→ 固定缺省 | **恒定 365 天**（`GraphToolCallbackFactory.java:895-896`、`:549-551`） |

后果：一旦用户选 30 天，工具返回的是 365 天的数字，而事实集只有 30 天 ⇒ 模型引用的数字"不在服务端事实中" ⇒ **门禁必然拒绝、运行降级**。选任何非 365 的值都会触发；只有默认的 365 恰好一致，所以这个 bug 一直被默认值掩盖着。

建议：把 `requireIdentity` 改为传客户端窗口（两参 `resolve(user, windowDays)`），或让"统计范围"选择器与工具窗口共用同一个服务端解析结果——**关键是让两条路径只有一个窗口来源**。

### P0 — 真实影响用户，且当前只是被"绕过"而不是被修

**1. 同步入口被作者预留饿死（预算配置自相矛盾）**

- 同步预算 `sync-max-execution-millis = 40000`（`application.yml:99`），而**四张图都配了** `finalAuthorReserveMillis: 30000`（`agent-graphs.yml:171/279/390/491`）。
- `AgentGraphRunContext` 构造时 `deadline = budget - reserve`，非作者节点只能用剩下的 **≈10 秒**（`:96`、`:233`）。
- 真实后果（仓库自己的验收记录）：同步四角色 runs 425–428 **全部 DEGRADED**，交付物只有 61–72 码点；日志显示 `remaining=945ms / 1247ms`，专家在授出的 1.5–1.9 秒窗口里必然超时。
- **当前处置是"删掉 UI 按钮"**（`1b660e4`，计划 `2026-09-20-async-only-button.md`）：同步能力、两个同步端点、`submitSync` 全部保留，只是前端不再调用。于是这个 bug 仍然在线上，只是没有入口。
- 建议：把预留从**绝对值**改为**按预算比例**（如 `min(30s, budget × 25%)`），或同步档位单独下调预留；同时决定同步端点是否直接退役（避免"能调但必降级"的接口长期存在）。

**2. 聚合事实 50 行上限 + 合并后截断 = 静默丢结论**

- `MAX_AGGREGATE_ROWS = 50`，截断发生在**合并之后**，超限丢的是排最后的 `ADMIN_DATA_QUALITY` 行——**数据质量结论直接消失**，用户只看到一条 caveat。
- 代码自己承认实测 PLATFORM_PULSE 已到 **48/50**（`RoleAgentFactMapper.java:236-242`），并用"只挂在一处、不两处都挂"的方式绕开。
- **聚合行完全不去重**：人员行按 id 去重（`RoleAgentResultAssembler.java:241-305`），聚合行只做 append（`:271`、`:1041-1055`），而 `ADMIN_FACTS` 与 `ADMIN_ENROLLMENT` **都**产出 `enrollment_total` 与同一对派生比率（`RoleAgentFactMapper.java:563-564,753`）——容量被重复行白吃掉。验收文档里"实现聚合行去重"被列为建议下一步，**尚未实现**。
- **人员行的 100 行额度是共享且顺序固定的**（`studentRisks → coachLoads → theory → reviews`，`RoleAgentFactBundle.java:44-53`）：驾校/教练学员数 ≥100 时，**理论行与教练评价行被整体清空**，而 caveat 不区分类别，用户不知道丢了哪一块。
- **`UNION` 末尾的 `LIMIT` 没有 `ORDER BY`**（`:480`、`:567`、`:609`）：多取 1 行的余量**不保证**派生行存活，保留哪几行由引擎决定——同一份数据两次运行可能给出不同结论。
- 建议：合并后按 `(category, value)` 去重 + 提高上限或分页；截断**按重要性**而非"排在最后"来丢弃；给 `UNION` 补确定性 `ORDER BY`；并让 caveat 说明丢的是哪一类。

**2b. "长期未更新"的判定阈值被客户端参数操纵**

`stale_enrollment` 用 `create_time < #{from}` 定义"长期未更新"，而 `from = now - periodDays`、`periodDays` 由客户端传（`RoleAgentFactMapper.java:277,581,767`）。`periodDays=7` 时，"8 天前"就算滞留。也就是说**管理员页面的"数据质量"结论会随客户端选的周期整体移动**，同一份数据库可以得出"大量滞留"或"无滞留"两种结论。建议："长期未更新"用服务端固定阈值（如 90 天），与展示窗口解耦。

### P1 — 机制性缺陷，会持续产生难查的质量问题

**3. 事实门禁是"词表白名单"，不做语义绑定**

`RoleAgentNarrativeVerifier` 的自我描述就是：*"only when every claim token is already present in the deterministic result vocabulary"*（`:22-26`）。它校验的是**每个词元是否在事实集中出现过**，不校验"这个数字属于这个字段"。

- 已被仓库自己的证据证实：run 454 正文出现"**高速公路 59.25**"——`高速公路` 是合法章节名、`59.25` 是合法分数（平均分），两个词元都在事实里，**门禁无法拒绝**这个错误配对。
- 同理"薄弱章节分布"里混进了 `subject 8`（英文字段名当章节值）。
- 结论：门禁能挡住**编造**，挡不住**错配**。要提升准确性，需要把聚合事实从"值集合"升级为**带 (键, 值) 绑定的断言检查**（至少对"章节名 + 数字"这类成对结构做配对校验）。

**4. 服务端事实层存在脏数据未清洗（根因在 SQL / 聚合）**

`WrongBookTool` 的 `chapterCounts` 直接取 `biz_question.chapter` 原值分组（`WrongBookTool.java:71-79`、`:98`），没有做归一化或白名单：
- 出现英文字段名 `subject` 作为章节值；
- 出现 `高速` 与 `高速公路` 同一实体两个键；
- 与分数值混排后让模型误配对。

提示词只能"逐字引用服务端给出的章节名"，所以**这里不修，正文里就一定会继续出现**。建议在事实层做章节名归一（trim / 去后缀 / 别名表 / 非中文章节丢弃）。

**5. `advice` 有损投影仍留在 DTO 与落库行里**

`AgentGraphExecutionService.summarize()` 把交付物 `replaceAll("[\\r\\n\\t]+", " ")` 压平并**硬截 160 码点**（`:200`、`:1440-1442`）。本轮只是"不再渲染它"（`DrivingAgentPanel.vue` 移除），字段本身、落库值、历史接口都还是截断版。
- 风险：任何新消费方（导出、通知、移动端、第三方 API）读 `advice` 都会拿到**被截在一半章节标题上**的文本。仓库自己的证据里就有 `…ect 8 高速 19 ## 针对性练习` 这种截断。
- 建议：要么删掉这个投影字段，要么改为"完整文本 + 明确标注 `truncated: true`"，不要让有损投影冒充摘要。

### P1 — 结果页用户体验缺陷（编号 U1–U5，与上面 3/4/5 同属 P1）

**U1. 整体失败后主列全空，只剩一句告警。** 交付流程失败且没有 payload 时 `result = null`，主列被 `v-if="result"` 整块隐藏（`RoleAgentWorkspace.vue:73`），页面只剩一条 `el-alert`（`:58-65`）；而"重试"按钮只在侧栏历史里（`AgentRunHistory.vue:114-120`）。用户看到的是"空页面 + 一句错误"，不知道下一步该做什么。

**U2. 同一结论读两遍。** 交付物在最上方，其固定章节与下方"结论摘要 / 优先级项 / 数据覆盖范围"一一对应；而 ④⑤ 又是模型对交付物再摘要的产物（`AgentCompatibilityFormatter.java:527-528`）。两处可能措辞不一致，用户无法判断哪个是权威。

**U3. 优先级项为空时区块静默消失。** `RoleAgentResult.vue:55` 用 `v-if="priorities.length"`，非对象元素还会被丢弃（`:232`），且**没有任何空态文案**。现在唯一的空来源是 NO_DATA，所以影响面小；但用户无从区分"没有优先事项"与"这块没渲染"。

**U4. NO_DATA 空态冗余且自相矛盾。** 同一句"暂无可分析数据"出现三次（交付物空态 `AgentDelivery.vue:43`、摘要 `:51`、底部 `el-empty` `:201-203`），并且**无条件**渲染"该历史任务暂无图轨迹"（`:185-187`、`AgentTrajectoryTimeline.vue:51-53`）——一个从未启动图的运行却报告"轨迹为空"。同时 `facts/coverage` 被抑制，用户看不到"覆盖 0 行"这个真正有用的信息。

**U5. 仍有英文内部标识残留（汉化只做了一半）。**
- `degradedReason` 原文直出（`RoleAgentResult.vue:180`），而后端往里拼**内部节点名**（`AgentGraphRegistry.java:535-538,549`）；
- Tool 轨迹直出英文工具名与 `SUCCEEDED`（`RoleAgentResult.vue:193-195`，来源 `AgentGraphExecutionService.java:1342-1352`，例如 `COACH_FACTS`）——注意**学员页有 `stepStatus` 映射而角色页没有**（`DrivingAgentPanel.vue:374-382`），这是同一功能两套实现导致的漏改；
- 未登记的 `graphId` / `finalAuthor` 保留英文兜底（`labelMaps.js:171-177`，已由测试锁定）。

顺带：优先级区 280px、事实区 320px **固定高度内滚动**（`RoleAgentResult.vue:814-817`、`:672-677`），长报告阅读受限。

### P2 — 工程质量与长期可维护性

**6. 提示词与判据的"打地鼠"结构（最有长期风险的一项）**

- `agent-graphs.yml` 491 行里，同一批约束被**复制 4–5 份**：`严禁**自己算**任何数字` ×4、`严禁自己描述**统计窗口长度**` ×5（学员作者卡内部就重复了两次）、`严禁用示例/占位数据充数` ×4、`final author 的专属预留` 注释 ×4。没有 YAML 锚点/片段机制。
- 后果在证据文档里写得很直白：写动词判据"每 4 次运行约新增 1–2 个新复合词"（`审批量`/`审批驳回理由`/`提交时段`/`审批人`…），已明确结论为"**收益递减的打地鼠式修补**"。
- 建议：把共享约束抽成 YAML 锚点或服务端统一注入的"写作契约"（代码里已存在 `{input}/{turn}/{known_outputs}/{previous_feedback}` 注入机制，可以扩展），让规则只有一份。

**7. 死配置 / 死代码仍在仓库里**

- **死配置**：`application.yml:101-103` 的 `max-rounds: 24 / max-llm-calls: 40 / max-total-tokens: 60000` 在 main 代码**零读取者**（唯一引用是断言默认值的测试），真正生效的是 `agent-graphs.yml` 的 `16/45/60000`。YAML 顶部注释自己承认"曾因此把死配置当成调参点"。**24 vs 16 的值还是不一致的**，极易再次误导。
- **死代码**：`RoleAgentPlanner` / `RoleAgentExecutor` / `RoleAgentReplanner` / `RoleAgentNarrativeService` / `RoleAgentExecutionBoundary` 全部 `@Deprecated(forRemoval = true)` 且无生产调用者，但仍在维护测试。
- 建议：删除死配置（或让 `AiAgentProperties` 直接委托 YAML），删掉退役类与其测试。

**8. 版本闸门依赖 flaky 的计时测试**

本机 `.tools/mvn-test.log`（较早一次全量）显示 **1188 tests / 1 failure**：
`RoleAgentExecutionBoundaryTest.nestedDeadlineUsesASeparateMdcAwareWorkerAndReleasesCapacity:66`。该方法用 **100ms deadline** + 1s 等待断言线程池嵌套调度（`RoleAgentExecutionBoundaryTest.java:49-66`），高负载下必然偶发失败；我本轮复跑为 1188/0/0 全绿，后续 surefire 报告也是 3/3 通过——**确认是 flaky 而非真失败**。
问题在于：它守的是一个**已退役（`forRemoval`）**的类，却能让整条构建变红。建议随该类的删除一起移除，或给足超时余量。

**9. 专家 ReAct 循环没有仓库内硬上限**

`TracedSupervisorEdgeAction` 自述这是已知残留：专家子图的 `ReactAgent` 没有 `recursionLimit`，`AiAgentProperties.maxToolCalls`（6）**不被图链路消费**。真实轨迹里已出现"单专家 6 次模型调用"（`school_review_expert`），而"一次工具往返"的设计上界**已被样本超过**。`maxLlmCalls=45` 是唯一的兜底，一旦撞上就是整图降级。建议给专家 ReAct 加显式轮次上限。

**10. 优先项语义已经被"确定性兜底"改写**

为了消除空 `[]`，服务端现在保证**健康状态也产出恰好一条 LOW 级常规项**（`RoleAgentResultAssembler.java:852/907`，测试 `healthyStudentStillYieldsALowPriority`、`allZeroAggregateCountsStillYieldExactlyOneRoutinePriority`）。这是合理的产品决策，但要意识到：**"优先级项"这个区块现在不再是"有问题的项"，而恒非空**。若用户据此判断"有优先事项要处理"，会产生新的误读。建议改名（如"跟进事项"）或对 LOW 加视觉区分。

**11. 单体过重 + 双套失败分类器**

`AgentGraphExecutionService` 1463 行（开关/身份/事实/执行/装配/投影）、`AgentGraphResultAssembler` 1789 行、`RoleAgentNarrativeVerifier` 2156 行。失败分类在 `AgentGraphExecutionService.classifyFailure` 与 `AgentGraphRegistry.classify` **各有一套**，语义不同、靠注释同步。建议按"失败分类"与"结果装配"两条线拆分。

**12. 异步提交没有内容幂等**

同一用户重复提交相同 payload 会真实跑两次（仅队列满才拒），只消耗额度不产生错误。建议按 `(userId, roleCode, analysisType, periodDays, focus)` 做短窗去重或合并。

**13. 敏感数据正则的覆盖面可以再补**

现有 `SENSITIVE_PATTERN`（`RoleAgentSensitiveDataPolicy.java:10-21`）覆盖手机号、18 位身份证、邮箱、JWT（`eyJ…`）、`password=`、`apiKey=`、`sk-`、`jdbc:`、`Authorization: Bearer`——已经相当实用，并且**"真实表名怎么读"只有一份实现**（`:49-51`，两个调用点共用，避免文案漂移）。未覆盖的常见形状还有：PEM 私钥块（`-----BEGIN`）、`secret=` / `token=` 键值、银行卡号、`mongodb://` 等非 jdbc 连接串，以及 **YAML 风格的 `password:` 冒号形式**（这与前面 A 的明文口令直接相关）。属**加固项而非漏洞**——agent 事实工具本身不 select 联系方式字段，且脱敏既在请求边界（`rejectFocus`）又在输出侧（`redactModelText`）各做一次。

另有一处**潜在回归**：学员链路的 caveat 仍写真实表名（`AgentGraphExecutionService.java:1075`，形如"…仅覆盖 `biz_…` 和 `biz_…`"）。当前**不可达前端**（`DrivingAgentResponse` 没有 caveat 字段），所以不构成现网泄漏；但一旦这个字段被接进响应或历史页，表名就会直出——建议顺手换成 `RoleAgentSensitiveDataPolicy.readableTableNames(...)`。

---

## 五、值得肯定的地方（不是客套，是罕见的工程资产）

1. **数据边界做得非常干净（授权层面）**：入参是显式**闭集** `{analysisType, periodDays, focus}`，`userId/studentId/coachId/schoolId` 及其复数、下划线、连字符变体一律拒绝并报"不允许指定人员或组织范围"（`RoleAgentRequestParser.java:17-43`）；`graphId` 不在白名单内；范围解析完全由服务端身份决定，且带**交叉校验**——教练要求 `coach.schoolId == user.schoolId == school.id` 且驾校启用，驾校额外要求 `school.userId == user.id`（归属），管理员只能拿平台聚合（`AgentScopeResolver.java:42-69`）；JWT 每请求回库复核角色与驾校（`JwtAuthFilter.java:86-97`）。**独立审查未找到任何可利用的越权入口**——这是"一票否决项"，做对了。（注：这是**授权**层面的结论；**取数语义**层面另有两处缺陷，见前面 A/B 与「2b」。）
2. **工具四道门**：角色卡声明 → 工具归属与图身份一致 → 当前身份范围允许 → 入参合法；任一不过抛 `SecurityException` 并记 `ai_agent_tool_rejected`（`GraphToolCallbackFactory.java:385/397/408/423`）。幻觉工具名会被拒。
3. **失败永不空白**：所有异常路径都有中文降级文案 + 保留原文，永远 HTTP 200，且**不回显异常原文**（只留异常类名 + 固定文案），避免把 prompt/SQL/凭据泄进用户可见字段。
4. **脱敏顺序被写死**："先脱敏、后算 hash 与字符数"；轨迹里没有完整 prompt、完整模型输出、JWT、SQL、手机号（`docs/agent-supervisor-graph-readme.md` §脱敏策略）。
5. **文档纪律是这个项目最强的资产**：规格 → 计划 → 证据 → 验收四件套齐全，**并且敢公开自我更正**（例如 `2026-09-20-student-plan-depth-acceptance.md` §8 明确写"初稿把根因判错了，真实根因是 `advice` 投影"，并逐条列出错在哪、为什么没被发现）。这种"不粉饰 + 可复核每一个数字"的做法，比代码本身更值钱。

---

## 六、建议路线（按投入产出排序）

| 优先级 | 动作 | 预期收益 | 成本 |
|---|---|---|---|
| 1 | **轮换凭据**，并把 `application.yml` 的明文口令/Key 改为纯占位符 | 止住仓库级凭据泄露 | 小 |
| 2 | 学员图统一窗口来源（预读事实与工具共用同一 Scope） | 修复"选非 365 天必降级" | 小 |
| 3 | 预留改比例制；决定同步端点去留 | 消除"必降级"接口，恢复同步道可用性 | 小 |
| 4 | 聚合行去重 + 按重要性截断 + `UNION` 补 `ORDER BY` | 管理员/驾校不再静默丢结论、不再随运行变化 | 小 |
| 5 | 章节名归一 + 非中文章节丢弃；"长期未更新"改固定阈值 | 消除用户可见脏值与可被参数操纵的结论 | 小 |
| 6 | 门禁对"键值成对"结构做绑定校验 | 从"只挡编造"升级到"也挡错配" | 中 |
| 7 | 提示词抽共享锚点/统一注入 | 止住 4–5 份复制与判据打地鼠 | 中 |
| 8 | 删死配置、删退役类与其测试 | 消除最大的一处误导源与 flaky 闸门 | 小 |
| 9 | 给专家 ReAct 加轮次上限 | 消除"专家吃穿预算"的整图降级风险 | 小 |
| 10 | 结果页去重：交付物与摘要区块二选一或明确主从 | 消除"同一结论读两遍" | 中 |
| 11 | 失败态补主列说明 + 就近重试按钮；NO_DATA 去重并显示覆盖 0 行 | 失败不再是"空页面" | 小 |
| 12 | 补齐 Tool 轨迹与 `degradedReason` 的汉化（复用学员页已有映射） | 消除最后一处英文残留 | 小 |
| 13 | 统一学员与其他三角色的契约 | 跨角色能力只写一份 | 大 |
| 14 | 拆分三个千行类 | 可测性与新人上手成本 | 大 |

---

*本报告所有代码结论均带 `文件:行号`，可在当前 `main` @ `5f2b863` 上逐条复核；测试数字为本轮实测 `mvn -B test` 输出。*

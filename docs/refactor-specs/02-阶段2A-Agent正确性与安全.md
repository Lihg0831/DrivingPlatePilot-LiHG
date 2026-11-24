# 阶段 2A：Agent 正确性与安全清债——需求与详细设计书

| 项 | 内容 |
|---|---|
| 文档 ID | SPEC-02A |
| 版本 | v1.1（2026-11-24 文档审阅修订） |
| 状态 | 已审阅，待阶段 1 合并后开工 |
| 前置依赖 | SPEC-01 合并且模型配置可回退 |
| 下游阶段 | 阶段 3 的基线必须在 2A 修复后采集 |
| 分支 | `fix/agent-correctness-and-security` |
| 发布方式 | 按需求分组小批次发布，不做一个大 PR 全量上线 |

---

## 第一部分：需求文档

### 1. 背景

阶段 1 解决了模型配置来源问题，但四角色报告中的正确性与用户体验缺陷仍在。如果不先清理，阶段 3 采集到的性能/质量基线会包含已知错误，阶段 5 的 A/B 也失去可信度。

本阶段处理三类问题：

1. 取数与事实层的确定性错误；
2. 预算、门禁和输出投影造成的错误降级/错误结论；
3. 用户可见的失败态、空态、重复信息和权限安全加固。

### 2. 范围

**包含**

- 学员统计窗口统一；
- 聚合行去重/排序/截断；
- 章节名归一和固定滞留阈值；
- final author 预留改为比例制；
- 专家 ReAct 轮次上限；
- 事实门禁键值成对校验试点；
- `advice` 有损投影处置；
- 结果页 U1–U5；
- 异步提交短窗去重；
- JWT、CORS 和敏感数据正则加固。

**不包含**

- 巨型类整体拆分（阶段 6）；
- 提示词大规模重构（阶段 5）；
- 并行 DAG/流式（阶段 5）；
- Flyway 和 Controller 下沉（2B）；
- 数据库结构大改（除 JWT/Dedup 所需 additive 列）。

### 3. 功能需求

#### FR-2A-01 学员统计窗口唯一来源

- 学员请求的 `periodDays` 必须只解析一次；
- 预读事实集与模型运行中调用的 `MOCK_EXAM_STATS`/`WRONG_BOOK` 必须使用同一窗口；
- 任何非默认窗口（7/30/90/180/365）都不得因窗口不一致导致必然降级；
- 客户端仍不能指定用户 ID/学员 ID。

#### FR-2A-02 聚合事实去重与确定性截断

- 聚合行合并后按稳定键去重；
- 同类重复计数不得白吃行容量；
- 超限截断按重要性，而不是“最后 append 的整类消失”；
- `UNION ... LIMIT` 必须有确定性 `ORDER BY`；
- caveat 必须说明被截断/省略的类别；
- 同一数据库、同一参数多次运行的结果顺序稳定。

#### FR-2A-03 章节名归一

- 去掉首尾空格和不可见字符；
- 合并已知别名，例如“高速”与“高速公路”；
- 丢弃英文内部字段名（如 `subject`）和非中文章节值；
- 事实层出口归一，不能只在提示词里要求模型“照抄干净值”。

#### FR-2A-04 固定滞留阈值

- “长期未更新”使用服务端固定阈值，不随客户端 `periodDays` 变化；
- 阈值配置项唯一，有默认值与合法范围；
- 管理员数据质量结论在同一数据快照下稳定。

#### FR-2A-05 final author 预留比例制

- 预留额度由运行预算计算，不再固定 30 秒；
- 预留在专家与作者之间保持可解释；
- 同步档位不得出现“专家只有约 10 秒”的结构性饥饿；
- 单次运行仍只有一个作者有权动用预留；
- 旧配置可迁移，不出现静默使用旧绝对值。

#### FR-2A-06 专家 ReAct 轮次上限

- 每个专家有显式最大工具往返/模型调用轮次；
- 超过上限必须终止该专家并产生可解释的降级，而不是吃穿整图预算；
- 上限可配置且有安全默认值；
- 记录触发次数到轨迹。

#### FR-2A-07 事实门禁成对校验（试点）

至少对以下结构做键值绑定：

- 章节名 + 统计数字；
- 科目/题型 + 数量；
- 状态词 + 实体/范围。

规则：

- 词元都出现在事实集，但配对不存在 → 拒绝；
- 不接受“任意合法章节 + 任意合法数字”；
- 先覆盖错配高发场景，不做全自然语言语义解析。

#### FR-2A-08 `advice` 投影

- 删除有损 `advice` 字段，或保留完整文本并显式标注 `truncated`；
- 不得让任何消费方把硬截 160 码点的文本当摘要；
- 历史数据保持可读，前端不再依赖有损字段。

#### FR-2A-09 结果页 U1–U5

- 失败且无 payload：主列必须显示失败说明、下一步和重试入口；
- 交付物与摘要区明确主从，消除同一结论读两遍；
- 优先级为空有明确空态，不静默消失；
- NO_DATA 文案去重，显示覆盖 0 行；未启动图时不得展示“图轨迹为空”；
- `degradedReason` 与工具状态复用中文映射，不显示内部英文标识；
- 长报告取消固定高度内滚动。

#### FR-2A-10 异步提交短窗去重

- 同用户、同角色、同 agentType、同分析类型、同周期、同关注点，在短窗口内重复提交只产生一次运行；
- 返回已有 runId（若仍 RUNNING）或明确提示；
- 不同用户/不同角色绝不互相去重；
- Redis 不可用时可降级为“不去重”，不能阻断主流程。

#### FR-2A-11 安全加固

- `JWT_SECRET` 缺失或强度不足时启动失败；
- 移除空串补零逻辑；
- Access Token 有效期缩短，并支持用户级吊销；
- 生产 CORS 收敛为白名单；
- 敏感数据正则补齐 YAML `password:`、PEM、`secret=`、`token=` 等形式；
- 管理测试接口有管理员级限流。

### 4. 非功能需求

| ID | 要求 |
|---|---|
| NFR-2A-01 | 修复不扩大数据权限，越权测试全部保持拒绝 |
| NFR-2A-02 | 关键结论在同数据/同参数下可重复 |
| NFR-2A-03 | 新增错误路径不得回显异常原文、SQL、凭据 |
| NFR-2A-04 | 迁移 additive-only；旧版本可继续读旧列 |
| NFR-2A-05 | 每个修复有回归测试；不能只靠人工点页面 |
| NFR-2A-06 | 修改前后 token/耗时不得明显恶化；留到阶段 3 精确度量 |

---

## 第二部分：详细设计书

### 5. 学员统计窗口统一

#### 5.1 现状

2026-11-24 按当前代码复核，状态 `confirmed`（行号为审阅时位置，施工前需重新定位）：

- `AgentGraphExecutionService.resolvePeriodDays(...)` 在提交线程解析一次窗口（约 `:471`），预读事实使用 `studentScopeResolver.resolve(user, request.periodDays())`（约 `:565`）；
- 随后 `registry.runTraced(...)`（约 `:585`）的签名不携带窗口，`AgentGraphRegistry.requireIdentity(definition, user)`（约 `:776`）重新解析 `StudentScope`，只能落到默认窗口；
- 因此“预读事实”和“模型中途工具”可能拿到不同窗口，导致事实集与工具输出不一致。

注意：这条结论原本来自四角色报告；本 SPEC 要求施工前用当前代码重新确认，不得直接沿用旧报告行号。

#### 5.2 设计

新增唯一窗口解析入口：

```text
windowDays = AgentWindowResolver.resolve(request.periodDays(), limits)
```

传递链：

```text
AgentGraphExecutionService
  → registry.runTraced(..., windowDays)
      → requireIdentity(definition, user, windowDays)
          → StudentScope(windowDays)
              → GraphToolCallbackFactory
```

要求：

- `periodDays` 只从规范化请求读取一次；
- Registry 不再调用无窗口的 `resolve(user)` 生产路径；
- 测试/嵌入式保留默认重载，但必须标注只用于旧调用；
- `StudentScope` 的窗口不可由模型参数覆盖；
- 事实工具和接口证据使用同一个 scope 实例。

#### 5.3 验收

- 7/30/90/180/365 天各跑一次；
- 事实数字与工具数字一致；
- 不出现“事实窗口 30 天、工具 365 天”的降级；
- 学员只能拿到本人数据。

### 6. 聚合事实去重与截断

#### 6.1 去重键

```text
dedupeKey = category + "\u0000" + normalizedValue
```

- 若同一 category 下存在多个不同指标，键中必须包含指标名，不能只靠 value；
- 去重发生在合并之后、容量判断之前；
- 保留首次出现或按明确优先级保留，不能依赖 SQL 返回顺序。

#### 6.2 排序

所有参与截断的查询必须有稳定排序：

```text
ORDER BY priority_rank, category, metric, value, id
```

没有 `id` 的聚合行使用确定性的业务键补齐。

#### 6.3 截断策略

优先级建议：

1. 数据质量/安全/权限告警；
2. 关键结论指标；
3. 风险/异常明细；
4. 普通统计分布；
5. 扩展描述字段。

超限时：

- 同一类别整块保留或整块省略，不切半；
- caveat 写明 `omittedCategories` 与 `omittedCount`；
- 不得静默丢弃 `ADMIN_DATA_QUALITY`。

#### 6.4 容量

先做去重和排序，不直接提高上限。若真实数据仍逼近 50 行，阶段 3 用统计决定是否调高到 80/100；提高上限必须同时评估 prompt token。

### 7. 章节归一与固定阈值

#### 7.1 归一组件

新增 `ChapterNameNormalizer`（事实层包内）：

- `trim`、全角空格处理；
- 删除不可见字符；
- 别名表：
  - `高速` → `高速公路`
  - 其他别名由数据调查补充；
- 英文或纯数字内部字段名丢弃；
- 无法识别时返回 `null`，不把脏值传进事实集。

调用点：

- `WrongBookTool` 的 `chapterCounts`；
- 角色事实 mapper 的章节分布；
- 任何从 `biz_question.chapter` 原值分组的查询出口。

#### 7.2 固定滞留阈值

配置：

```yaml
ai:
  agent:
    role-agents:
      data-quality:
        stale-enrollment-days: ${AI_ROLE_AGENT_STALE_ENROLLMENT_DAYS:90}
```

规则：

- 只允许 1..3650；
- 与 `periodDays` 完全解耦；
- 事实输出附带 `staleThresholdDays`，便于解释。

配置前缀说明：`ai.agent` 是现有 `AiAgentProperties` 的前缀（`role-agents` 已在其中），不要另起 `ai.role-agent` 前缀，否则又多一层配置源。

### 8. final author 预留

#### 8.1 配置模型

预留阈值不是全局键：它写在 `springboot/src/main/resources/agent-graphs.yml` 的每张图 `guardrails` 下（当前 4 处 `finalAuthorReserveMillis: 30000`，分别在约 `:171/:279/:390/:491`）。新增字段必须保持这个位置与 camelCase 风格：

```yaml
# agent-graphs.yml，每张图的 guardrails 下
guardrails:
  finalAuthorReserveRatio: 0.30
  finalAuthorReserveMinMillis: 5000
  finalAuthorReserveMaxMillis: 30000
```

不要把它写到 `application.yml` 的顶层 `guardrails`，也不要另建 `ai.agent.graph.guardrails` 前缀——该文件的注释已明确“guardrails.* 只在这里生效”。

并为旧 `finalAuthorReserveMillis` 提供迁移（按图读取，逐图兼容）：

- 新配置存在时，旧值忽略；
- 只有旧值时，有效预留 = `min(旧值, budget × 50%)`，避免继续饿死专家；
- 校验：有效预留 > 0 且 < budget；
- 在启动期输出“使用了兼容旧值”的告警，不输出敏感信息。

#### 8.2 计算

```text
raw = budget × ratio
effective = clamp(raw, min, max)
if effective >= budget: effective = max(1s, budget / 4)
```

所有四个图使用同一算法，但可配置不同 ratio。

#### 8.3 同步端点

- 标记同步入口 `@Deprecated`；
- 前端不再调用；
- 记录同步入口调用量与降级率；
- 一个发布周期后若无合法调用，移除 Controller 方法和客户端 `submitSync`；
- 移除前必须保留历史任务读取兼容。

### 9. 专家 ReAct 上限

- 在专家卡或全局 guardrail 增加 `maxExpertToolRounds`；
- 默认值按真实现有轨迹设定（不能拍脑袋低于观测上界）；
- 每次工具往返后检查；
- 超限产生 `EXPERT_ROUND_LIMIT` 事件并结束该专家；
- 整图仍可继续其他专家或进入 finalize；
- 测试必须覆盖“单专家 6 次调用”的场景。

### 10. 事实门禁成对校验

#### 10.1 数据结构

```java
record FactPair(String keyType, String key, String metric, String value) {}
```

事实层除了值集合，还输出 `List<FactPair>`：

- `keyType=CHAPTER`：章节名 + 章节统计；
- `keyType=SUBJECT`：科目 + 数量；
- `keyType=STATUS`：状态 + 范围/实体。

#### 10.2 校验流程

1. 从候选正文提取“键 + 值”对；
2. 若无法可靠提取，沿用旧校验，不新增误杀；
3. 能提取时，必须在 `FactPair` 中存在完全匹配；
4. 不匹配 → 该字段/章节整块回落或运行降级；
5. 轨迹记录失败键值对，不记录完整正文。

#### 10.3 回归样例

- “高速公路 59.25”不得通过；
- “章节 8”不得通过；
- 正确配对必须通过；
- 正常四角色报告不得因新增规则大量降级；
- 规则覆盖率用真实样本统计，不在本阶段承诺 100% 语义校验。

### 11. `advice` 处置

推荐方案：**删除 DTO 字段与落库投影**。若仍有外部消费方：

- 保留完整文本；
- 增加 `adviceTruncated=false`；
- 任何截断版不得命名为 `advice`；
- 历史行按旧字段读取，新写入不再生成截断值。

迁移顺序：

1. 新增/确认消费方扫描；
2. 前端停止读取；
3. API 保留一个版本；
4. 删除字段与测试；
5. 历史行不重写。

### 12. 结果页设计

| 编号 | 页面问题 | 设计 |
|---|---|---|
| U1 | 失败主列空白 | `v-if` 改为状态分支：loading / result / failed；失败态展示原因、操作、重试 |
| U2 | 结论读两遍 | 交付物为唯一权威；摘要区改为“快速导航/范围”，不重复生成结论 |
| U3 | 优先级空态消失 | 始终渲染区块，空时“暂无需要跟进的事项” |
| U4 | NO_DATA 重复/轨迹谎报 | 单一空态组件；覆盖 0 行可见；无图运行不显示轨迹组件 |
| U5 | 英文标识 | 复用学员页 `stepStatus` 映射；节点名映射；长报告取消固定高度 |

前端文件：

- `vue/src/components/ai/RoleAgentResult.vue`
- `vue/src/components/ai/RoleAgentWorkspace.vue`
- `vue/src/components/ai/AgentDelivery.vue`
- `vue/src/components/ai/AgentRunHistory.vue`
- `vue/src/components/ai/AgentTrajectoryTimeline.vue`

要求：

- 不改后端降级合同；
- 失败态不能只有一条 alert；
- 重试按钮就近可见；
- 保留历史任务的状态兼容。

### 13. 异步提交短窗去重

使用 Redis：

```text
key = agent:submit:{userId}:{roleCode}:{agentType}:{sha256(analysisType|periodDays|focus)}
SET key runId NX EX 60
```

流程：

1. 先尝试 `SET NX EX`；
2. 成功：正常建行，写入 runId；
3. 失败：读取已有 runId，查询运行状态；
4. 仍 `RUNNING`：返回该 runId，并标记 `deduplicated=true`；
5. 已终态：删除旧 key，重新提交；
6. Redis 异常：记录一次受控告警，跳过去重，不阻断。

安全：

- fingerprint 不含手机号/姓名/聚焦原文；
- 只允许同用户同角色命中；
- 去重键 TTL 短，不能当永久幂等。

### 14. 安全加固

#### 14.1 JWT

启动期：

- `JWT_SECRET` 为空或长度小于 32 字节（当前实现按字符串长度判断，不做 Base64 解码）→ 应用拒绝启动；
- 删除 `JwtUtils.padSecret`（当前实现把空串补成 32 个 `"0"`，`security/JwtUtils.java:29-35`）；
- 配置错误信息不输出密钥内容。

用户级吊销：

```sql
ALTER TABLE sys_user ADD COLUMN token_version int NOT NULL DEFAULT 0;
```

- JWT 加 `tv` 声明；
- `JwtAuthFilter` 每请求校验 `tv == user.tokenVersion`；
- 改角色、禁用、重置密码时 `token_version + 1`；
- Access Token 有效期建议 120 分钟（当前 `jwt.expire-minutes: 10080`，即 7 天）；
- 现有 token 无 `tv` 时按 0 处理；上线时轮换 JWT secret 使旧 token 失效，或统一提升 token_version。
- 测试环境必须显式提供长度合规的测试密钥，不能为了测试恢复空密钥默认值。
- 迁移文件建议：`V20261125__agent_security_hardening.sql` / `R20261125__agent_security_hardening.sql`（若实施日期变化，统一改名，不复用版本号）。

#### 14.2 CORS

- 生产使用明确域名列表，建议配置 `APP_CORS_ALLOWED_ORIGINS`（逗号分隔）；
- 不启用 credentials；
- 开发环境才允许本地 origin；
- 配置为空时拒绝跨域，而不是 `*`。

#### 14.3 敏感正则

补充：

- YAML/JSON `"password": "..."`、`"api_key": "..."`；
- PEM `-----BEGIN ... PRIVATE KEY-----`；
- `secret=`、`token=`；
- `mongodb://user:pass@`、`redis://user:pass@`；
- 保留现有 JWT、手机号、身份证、邮箱、`sk-` 规则。

### 15. 测试计划

| 类别 | 测试 |
|---|---|
| 窗口 | 5 个周期参数；事实与工具输出一致；跨用户拒绝 |
| 聚合 | 重复行、50 行边界、无 ORDER BY 场景、caveat |
| 章节 | 别名、空格、`subject`、纯数字、空值 |
| 阈值 | periodDays 改变不改滞留结论 |
| 预算 | 40s/120s 不同 ratio；旧绝对值迁移；作者仍可生成 |
| ReAct | 超过轮次终止；整图不崩 |
| 门禁 | 错误配对拒绝、正确配对通过、正常报告无批量误杀 |
| advice | 消费方扫描、历史兼容、前端不依赖 |
| UX | 失败/空/降级/长报告/无轨迹五种状态 |
| 去重 | 并发重复、不同用户、Redis 故障 |
| 安全 | JWT 空密钥、篡改 tv、CORS、正则反例 |

### 16. 发布与回滚

- 按组发布：取数正确性 → 预算/门禁 → 结果页 → 安全。
- 每组装配独立开关或可回滚提交，不做单次全量。
- 数据库 additive；JWT 改动需维护窗口，需通知用户重新登录。
- 回滚优先代码回滚；`token_version` 列可保留，不影响旧版本。

### 17. 验收标准

| AC | 标准 |
|---|---|
| AC-2A-01 | 所有周期下学员不出现窗口不一致降级 |
| AC-2A-02 | 重复聚合行不占容量，截断类别可见，结果稳定 |
| AC-2A-03 | 脏章节不再进入用户可见报告 |
| AC-2A-04 | 滞留结论不随 periodDays 变化 |
| AC-2A-05 | 同步 40s 下专家不再只有约 10s |
| AC-2A-06 | 专家超轮次有界终止，整图仍可降级 |
| AC-2A-07 | 错误键值配对被拒绝，正确配对无误杀 |
| AC-2A-08 | 失败页有解释和重试；NO_DATA 不再重复/矛盾 |
| AC-2A-09 | 重复提交返回同一 RUNNING runId |
| AC-2A-10 | JWT 空密钥不能启动，旧 token 可控失效 |
| AC-2A-11 | 全量测试通过，无新增越权 |
| AC-2A-12 | `advice` 不再输出有损截断摘要，历史兼容 |
| AC-2A-13 | 生产 CORS 收紧，敏感正则覆盖新增形状 |

### 18. 开发任务

| 任务 | 内容 | 依赖 |
|---|---|---|
| T2A-1 | 窗口解析统一 + 回归测试 | 阶段 1 |
| T2A-2 | 聚合去重/排序/截断 | 无 |
| T2A-3 | 章节归一 + 固定阈值 | T2A-2 |
| T2A-4 | 预留比例制 + 同步入口弃用 | 无 |
| T2A-5 | ReAct 轮次上限 | 无 |
| T2A-6 | 事实成对校验试点 | T2A-3 |
| T2A-7 | advice 消费方清理 | 无 |
| T2A-8 | 结果页 U1–U5 | 无 |
| T2A-9 | 异步短窗去重 | 阶段 1 |
| T2A-10 | JWT/CORS/脱敏加固 | 阶段 0 |
| T2A-11 | 回归、证据、发布 | 全部 |

---

## 需求追踪矩阵

| 需求 | 详细设计 | 测试 | 验收 |
|---|---|---|---|
| FR-2A-01 | §5 | 五周期窗口/工具一致性 | AC-2A-01 |
| FR-2A-02 | §6 | 去重/边界/排序/caveat | AC-2A-02 |
| FR-2A-03 | §7.1 | 脏章节/别名/英文值 | AC-2A-03 |
| FR-2A-04 | §7.2 | periodDays 变化对比 | AC-2A-04 |
| FR-2A-05 | §8 | 40s/120s 预算/旧值迁移 | AC-2A-05 |
| FR-2A-06 | §9 | 超轮次终止 | AC-2A-06 |
| FR-2A-07 | §10 | 错配拒绝/正确通过 | AC-2A-07 |
| FR-2A-08 | §11 | 消费方扫描/历史兼容 | AC-2A-12 |
| FR-2A-09 | §12 | 失败/空/降级/长报告 | AC-2A-08 |
| FR-2A-10 | §13 | 并发重复/Redis 故障 | AC-2A-09 |
| FR-2A-11 | §14 | JWT/CORS/脱敏 | AC-2A-10/13 |

## 第三部分：风险与待确认

### 19. 风险

| 风险 | 应对 |
|---|---|
| 成对校验误杀正常报告 | 先灰度、统计误杀率、旧校验兜底 |
| 去重误合并不同分析 | fingerprint 只含规范化请求字段，TTL 短 |
| JWT 改动导致全员掉线 | 维护窗口 + 明确通知 + 回滚预案 |
| 旧 absoluteReserve 配置未迁移 | 启动告警 + 兼容计算 |
| 章节别名不全 | 用真实脏值样本迭代，不据单一样本硬编码 |

### 20. 待确认

- `finalAuthorReserveRatio` 默认值是否 30%。
- 同步端点计划何时彻底移除。
- 管理员数据质量固定阈值是否 90 天。
- 事实门禁试点先覆盖哪些图/章节。
- 令牌有效期 120 分钟是否满足业务使用习惯。

### 21. 阶段出口

- 所有 AC 通过；
- 阶段 3 的基线在修复后采集；
- 结果页有失败/空/降级三类截图或组件证据；
- JWT 变更完成维护窗口演练；
- 无新增 P0/P1 级回归。

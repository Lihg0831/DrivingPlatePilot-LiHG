# 全四角色 Fact-ID 锚定轻量写作架构升级与后台无中断通知设计方案

- **日期**：2026-12-25
- **状态**：待评审（Draft — 待用户确认后进入实施计划）
- **关联目标**：彻底摆脱四角色工作台 Agent（`STUDENT` / `COACH` / `SCHOOL` / `ADMIN`）在真实大模型下频繁降级与高延迟问题，并补齐“切页不中断 + 完成后弹窗直达”的后台生成体验。
- **数据库迁移**：**零变更**（无需新增或修改任何表结构与 Flyway 脚本；当前版本维持 `V20261223`）
- **冻结资产承诺**：`vue/package.json`、`springboot/src/main/resources/agent-graphs.yml`、`springboot/src/test/resources/golden/v1`、`springboot/src/main/java/com/jiakao/ydt/service/OpenAiChatService.java` **全部 0 diff**。

---

## 一、背景与根因实证（Why Now）

2026-12-25 19:43 管理员端一次真实运行的「运行诊断可视化」实测数据完整暴露了旧架构的根本症结：

- **4 个只读 SQL 取证总耗时仅 `22 ms`**（`13 + 6 + 2 + 1 ms`），核心业务事实 100% 准确；
- **大模型首次生成 6 节长篇 JSON 报告耗时 `30,237 ms`**，因 `DELIVERY_FACT_CONSTRAINT`（交付物事实约束未通过）被整篇否决；
- **局部/整篇重试再次耗时 `29,292 ms`**，再次被字符级正则否决；
- **最终结果**：白白消耗 **`59.6 秒` 与 `10,405 Token`（输入 7,744 / 输出 2,661）**，模型产出被全部丢弃，退回确定性兜底并打上 `已降级`。

结构性根因归结为四点：

1. **职责错位**：主视口 90% 的 KPI 卡、图表、预警高亮和提醒/练习按钮已经由 `BusinessDashboardAssembler` 在服务端 100% 确定性渲染，但后端仍要求 LLM 手抄全部数字拼出 1,300+ Token 的多节 JSON 长文，并用 6 条字符级正则（零容差数字匹配、跨类别易碰撞的 `FactPairRule`、零值/语境敏感的 `StatusClaimRule`）一票否决整次运行。
2. **管理员端仍停留在 v1 遗留体系**：`STUDENT`/`COACH`/`SCHOOL` 均已具备独立 v2 监测引擎与提示词，唯独 `ADMIN` 仍沿用冻结 `agent-graphs.yml` 里的 Supervisor 时代旧提示词（`${contract:writing}` 被加载器和 `StablePrefixPromptBuilder` 重复注入两遍；`retryFailedSectionsOnce` 还把学员 v2 章节名串台发给管理员；`ToolResultProjector` 将 30~50 条聚合事实单行 `Map.toString()` 倾倒给模型）。
3. **模型调用未做结构化输出加固且缺乏真实模型回归门禁**：未启用原生 JSON Mode（`response_format: json_object`）、低温参数与思考模型 `<think>` 处理；1597 单测与 104/104 黄金集均为手写 Mock 响应，长期掩盖真实模型降级率。
4. **前端切页通知断层**：虽然异步任务本身在后端 `AgentGraphAsyncExecutor` 中不会因前端切页而取消，但前端 `useAgentRunSession` 绑定在页面组件作用域内，用户切换到门户首页 `/` 或离开被 `KeepAlive(:max=8)` 淘汰后即调用 `stop()` 断开监听，且停留在其他工作台页面时没有任何“报告已生成”的弹窗提示与一键跳转闭环。

---

## 二、目标、非目标与反目标

### 2.1 目标（Goals）
1. **真实降级率趋近 0%**：全四角色（`ADMIN` / `STUDENT` / `COACH` / `SCHOOL`）在真实大模型调用下不再因自然语言求和、常见周期、常规状态词、跨表状态名碰撞或冗余长文截断而触发 `DELIVERY_FACT_CONSTRAINT` 降级。
2. **响应速度与成本显著优化**：将 LLM 单次输出从 ~1,300 Token 压降至 **200~450 Token**，端到端耗时从 30~60s 压降至 **3~8s**，同时显著降低输入/输出 Token 消耗。
3. **不放松真正的防幻觉与安全红线**：精确数字 100% 由服务端确定性骨架与 `Fact-ID` 锚点回填（从源头上阻断数字编造），同时严格保留 PII/密钥脱敏、表名/SQL 过滤、跨租户隔离、防虚构人名与防 AI 声称自动写库。
4. **管理员端补齐 v2 能力**：补齐 `AdminGovernanceMonitorEngine` + `AdminAuthorPromptV2` + 结构化中文事实目录，彻底脱离冻结 `agent-graphs.yml` v1 脏提示词与 `Map.toString()` 倾倒。
5. **后台无中断生成 + 切页弹窗直达**：用户发起报告生成后切换到工作台任意其他页面或门户首页 `/`，任务持续在后台运行且前端保持全局监听；任务结束（成功或失败）时若用户不在原报告页，立即弹出非阻塞通知弹窗，点击「立即查看」直达并展示该次报告。
6. **全量兼容与一键回退**：零数据库迁移、零冻结资产改动、历史记录与既有契约 100% 可读，并通过独立配置开关支持一键回退至旧版逻辑。

### 2.2 非目标（Non-Goals）
- **不改变现有四角色工作台主页面版式与交互入口**（路线二“取消生成按钮、改为首屏秒开看板 + 多轮 Copilot 追问”留作后续独立演进阶段）。
- **不更换 Spring AI Alibaba 底座，不拆分微服务，不新增重型前端依赖**（`vue/package.json` 0 diff）。
- **不修改 `agent-graphs.yml`、`golden/v1`、首页对话 `OpenAiChatService` / `HomeChatAgentService` 既有契约**。
- **不支持跨浏览器刷新后的离线浏览器桌面推送（Web Push）**；本次范围限定在同一浏览器标签页内的单页路由切换与刷新重连恢复。

### 2.3 反目标（Anti-Goals）
- **绝不靠“前端把管理员的 `DEGRADED` 也隐藏成 `已完成`”来假装零降级**——管理员端必须诚实反映真实运行状态与诊断 Span。
- **绝不继续往 `DeliveryFacts`/`StatusClaimRule` 里堆砌第 10 轮脆弱正则豁免词表**。
- **绝不放松数据权限边界或允许跨账号弹窗泄露**——退出登录或切换账号后，旧用户的后台任务弹窗绝不能出现在新用户页面上。

---

## 三、架构约束（不可破坏）

1. **身份与范围服务端推导**：四角色所有 SQL 查询、SSE 订阅、历史读取与后台状态查询严格由服务端 `SecurityUser` 推导，客户端不得传递人员/组织范围。
2. **敏感信息红线**：API Key、JWT、SQL、真实表名（`biz_*`/`sys_*`）、完整 Prompt 与完整上游响应严禁进入用户响应、日志、轨迹与弹窗文案。
3. **降级兜底非空中文**：任何真故障导致的降级都必须返回可读、完整、非空的中文看板与结构化兜底报告，不得返回空白或 500。
4. **冻结资产与黄金集 `v1` 护航**：
   - Java POJO 中新开关安全默认为 `false`/`v1`，确保 `-Xmx448m` 冻结黄金集 `v1`（`l2` & `supervisor`，`c=1` & `c=4`）104/104 与既有单测全部保持原样通过；
   - `application.yml` 生产默认开启新开关（`true`/`v2`），并暴露对应环境变量供一键回退。
5. **分支与工作区隔离**：当前仓库本地分支 `feat/home-reviews-smooth-marquee` 存在与本任务无关的未提交修改（4 个首页发现组件文件），本任务实施时必须从干净的 `main`（`4aa8382`）新建独立分支/worktree 开发，严禁混入或覆盖该未提交改动。

---

## 四、备选方案对比与选型结论

### 4.1 Agent 写作与校验架构选型

| 方案 | 核心机制 | 权衡与结论 |
|---|---|---|
| **方案 1（已选定）：全四角色「确定性骨架 + `Fact-ID` 锚定轻量洞察」** | 服务端确定性构建 `FactCatalog`（带 `F1..Fn` 编号）与全部数据章节骨架；LLM 仅以原生 JSON Mode + 低温输出 200~450 Token 的轻量定性洞察与 `factIds` 引用；服务端按 `factIds` 回填权威数值并执行硬安全门禁；`DEGRADED` 仅归因于真故障。 | **推荐并选定**。同时根治四角色降级、慢响应与高 Token 成本，数学级阻断数字幻觉，兼容现有异步契约与看板 UI，支持一键开关回退。 |
| 方案 2（暂缓作为下阶段）：秒开实时看板 + 流式 Copilot 追问 | 取消批处理分析按钮，改为页面加载即展示实时看板 + 侧栏/底部流式多轮追问。 | 产品体验最佳但需重构工作台交互与历史任务范式，改动面大；留待路线一稳定后演进。 |
| 方案 3（已否决）：仅补齐 Admin v2 + 继续微调正则规则 | 给 Admin 补 v2 Prompt 并修掉 `FactPairRule`/`StatusClaimRule` 几处已知误杀。 | 治标不治本，换模型或换关注点仍会复发新误杀，且单次生成仍需 20~30s。 |

### 4.2 后台切页无中断与弹窗通知架构选型

| 方案 | 核心机制 | 权衡与结论 |
|---|---|---|
| **方案 A（已选定）：App 级全局单活 Tracker（`App.vue` 托管）+ 复用现有 SSE/轮询 + `ElNotification` 弹窗** | 新增 `useGlobalAgentRunTracker` 单例与 `<AgentRunNotificationHost />` 挂在 `App.vue`（`RouterView` 之外）；提交任务时将跟踪权托管给全局层，切到工作台任意子页或门户首页 `/` 均不中断 SSE/轮询；终态且不在原页面时弹出带「立即查看」按钮的 `ElNotification`，点击跳转并自动展开该 `runId` 报告。 | **推荐并选定**。零新增后端接口、零新增依赖、覆盖 `/app/*` 与 `/` 全站路由、天然支持多角色身份切换隔离与防重弹窗。 |
| 方案 B（已否决）：仅在 `MainLayout.vue` 内维护监听 | 切到工作台子页有效，但用户点击顶部「门户首页」跳到 `/` 时 `MainLayout` 卸载即断链。 | 无法满足“切换到其他画面不中断”的完整场景（用户常在工作台与门户首页间跳转）。 |
| 方案 C（已否决）：将任务完成事件写入 `biz_alert_notification` 复用站内预警铃铛 | 需改写提醒中心数据语义与数据库写入，把一次性交互报告混入业务预警抽屉。 | 语义污染且无法在用户切到门户首页 `/` 时直接触发非阻塞弹窗。 |

---

## 五、详细设计

### 第一部分：全四角色「确定性骨架 + `Fact-ID` 锚定轻量洞察」后端架构

#### 5.1 配置开关与回退策略
在 `AiAgentProperties.Graph` 中新增两项配置（均支持环境变量覆盖）：

| 配置键（`application.yml`） | 环境变量 | Java POJO 默认 | `application.yml` 默认 | 作用 |
|---|---|---|---|---|
| `ai.agent.graph.admin-report-version` | `AI_AGENT_ADMIN_REPORT_VERSION` | `v1` | `v2` | 控制管理员端是否启用 `AdminGovernanceMonitorEngine` + v2 事实收集与看板增强（需 `fact-grounded-insights-enabled=true` 时生效） |
| `ai.agent.graph.fact-grounded-insights-enabled` | `AI_AGENT_FACT_GROUNDED_INSIGHTS_ENABLED` | `false` | `true` | 四角色新架构总开关：控制四角色 v2 管线是否切换至「确定性骨架 + `Fact-ID` 锚定轻量洞察」作者引擎 |

- **单开关原子回退约定（设计裁定）**：
  - 将 `AI_AGENT_FACT_GROUNDED_INSIGHTS_ENABLED=false` 作为**全四角色统一的一键原子回退开关**：关闭后，`STUDENT`/`COACH`/`SCHOOL` 无缝回退到各自既有的 v2 `StructuredAuthorRenderer` 管线，`ADMIN` 则**整体回退到既有 Admin v1 管线**（`AdminAuthorPromptV2` 专用于 Fact-Grounded 模式，不额外维护一套仅用于回退态的旧版 6 节正则校验 Admin v2 提示词，也不占用 `RoleAgentFactBundle` 48/50 的聚合行预算）。
  - 所有冻结 `golden/v1` 用例在 POJO 默认值（`false` / `v1`）下保持 100% 原始行为。

#### 5.2 统一事实目录：`FactCatalog`（`com.jiakao.ydt.agent.graph.l2.grounded`）
为全四角色建立统一的只读事实索引模型，作为 Prompt 输入与服务端回填的唯一权威源：

```java
public record FactEntry(
        String factId,       // 稳定短编号：F1, F2, ..., Fn（上限 24 条，按严重度/重要性确定性排序）
        String domain,       // 业务域：如 "平台规模" / "报名流转" / "数据质量" / "AI治理" / "模考成绩" / "薄弱章节" / "学员预警" / "教练质量"
        String subjectName,  // 关联实体名（可空）：如 "学员林明" / "教练王强" / "高速公路" / null（平台聚合）
        String label,        // 简洁中文标签：如 "报名待处理" / "长期未更新报名（已批准）" / "预约已完成"
        String metricText,   // 服务端精确数值表达：如 "21 条（占 26.25%）" / "平均分 84 分，通过率 40%"
        String severity,     // HIGH / MEDIUM / NORMAL / INFO
        String hint          // 可选简短规则命中说明（如 "近 14 天未参训" / "滞留超 90 天"）
) {}

public record FactCatalog(
        String roleCode,
        String analysisLabel,
        int periodDays,
        LocalDateTime dataAsOf,
        List<FactEntry> entries,
        Map<String, FactEntry> byId,
        Set<String> knownEntityNames, // 合法学员/教练/章节名，用于安全门禁校验
        String promptBlock            // 紧凑中文清单文本（逐行 `- [F1] ...`，无英文枚举、无单行 Map.toString）
) {}
```

**四角色目录构建与管理员 v2 补齐**：
1. **`ADMIN`（新增 `AdminGovernanceMonitorEngine` + `AdminFactCatalogBuilder`）**：
   - **严格保持按 `analysisType` 分域取证（设计裁定）**：继续通过 `DeterministicFactCollector.collectRoleFacts` 复用既有 3 套只读 SQL 边界（`PLATFORM_PULSE` 全平台、`DATA_QUALITY_REVIEW` 数据质量专项、`AI_GOVERNANCE_REVIEW` AI 治理专项），不改动 `toolTrace`/`coverage`/`facts` 既有契约，也不在专项检查中混入无关业务域。
   - **按存在分桶动态派生指标**：`AdminGovernanceMonitorEngine` 仅在对应分桶存在于当前 `RoleAgentFactBundle` 时，在 Java 层确定性派生合计项与比率（例如存在 `appointment_status` 才派生 `appointment_total` 与取消率；存在 `exam_status` / `user_count` / `training_subject` 时才派生对应总数；统一 `BigDecimal HALF_UP` 至多两位小数），且**仅写入 `AdminGovernanceReport` / `FactCatalog`，不回灌 `RoleAgentFactBundle`**（避免突破 50 行截断上限或污染 `AggregateLabelCatalog`）；
   - 显式区分 `enrollment_status`（近期窗口报名）与 `stale_enrollment`（超阈值滞留报名）的中文展示标签，彻底消除同类状态名歧义；
   - `BusinessDashboardAssembler.assembleAdminV2` 与 `FactGroundedReportComposer` 按 `analysisType` 自适应渲染（`PLATFORM_PULSE` 展示全平台概览、`DATA_QUALITY_REVIEW` 聚焦孤儿数据与长期滞留、`AI_GOVERNANCE_REVIEW` 聚焦 AI 调用/失败/降级与知识库索引），避免专项场景出现空指标卡或空节；
   - 按 `HIGH -> MEDIUM -> INFO -> NORMAL` 排序输出至多 20 条清晰中文 `FactEntry`，并在 `promptBlock` 中仅提供中文标签与精确值，**彻底移除原始英文 `category`/`value` 倾倒**。
2. **`STUDENT`（`StudentFactCatalogBuilder`）**：
   - 直接从 `StudentFactsSnapshot` + `StudentDiagnosticSummary` + `StudentPlanBudget` + `StudentPreferences` 装配 `F1..Fn`（含就绪度/模考表现、答题节奏、顽固错题与高频薄弱章节、高危交集章节、实操/报考进度、以及每日时长/题量/每周模考预算）。
3. **`COACH`（`CoachFactCatalogBuilder`）**：
   - 直接从 `CoachStudentDetailFacts.Snapshot` + `CoachStudentMonitorEngine.MonitorReport` 装配 `F1..Fn`（整体在册与预警分布 + Top 高/中风险学员逐人事实条目）。
4. **`SCHOOL`（`SchoolFactCatalogBuilder`）**：
   - 直接从 `SchoolCoachQualityFacts.Snapshot` + `SchoolCoachMonitorEngine.MonitorReport` 装配 `F1..Fn`（全校师资/在训/均星/复考概览 + Top 预警教练逐人多维事实条目，低星评语经脱敏截断附于 `hint`）。

#### 5.3 精简结构化洞察契约：`FactGroundedInsightPayload`
彻底废除让 LLM 一次输出 4~7 节、1,300+ Token 完整 Markdown 长文的做法。四角色统一使用同一套紧凑 JSON Schema（预计仅输出 **200~450 Token**）：

```json
{
  "headline": "不超过36字的一句话核心定性结论（不堆砌数字）",
  "focusAnswer": "针对用户本次填写的关注点/备考要求的直接回应（未填关注点可留空或简述当前最核心抓手）",
  "insights": [
    {
      "factIds": ["F2", "F5"],
      "title": "不超过18字的问题或抓手标题",
      "analysis": "2~3句自然中文归因与风险/学情解读，说明为什么重要及背后可能原因",
      "action": "1~2句具体可落地的只读/教学/督导建议（严禁声称系统已自动执行写操作）"
    }
  ],
  "plainActions": [
    "不超过3条大白话近期优先行动建议（每条不超过45字）"
  ]
}
```

- **核心约束**：
  - `insights` 条数建议 **2~4 条**（与角色场景对齐：学员覆盖薄弱归因/备考策略/防丢分技巧；教练覆盖高危学员归因/理论实操带教重点；驾校覆盖预警教练归因/复考与排班督导重点；管理员覆盖核心风险归因/数据质量治理/AI 运维建议）；
  - 提示词明确告知模型：**精确数值将由系统依据你标注的 `factIds` 自动附在报告中，你只需专注“业务解读、原因判断与可执行建议”，无需抄写大量数字，严禁自行编造新的人名、数字或承诺系统自动改数据**；
  - 静态 System Prompt 与动态 User Suffix 继续沿用 `StablePrefixPromptBuilder` 以最大化 Prompt Cache 命中，且**不再注入 `agent-graphs.yml` 中重复的 `shared_contracts.writing` 与旧 Supervisor 话术**。

#### 5.4 确定性骨架 + `Fact-ID` 回填渲染器：`FactGroundedReportComposer`
由服务端按各角色**既有权威章节标题**（与 `StructuredAuthorContract` 保持 100% 一致，前端 `AgentDelivery` 与既有契约零破坏）确定性拼装最终 Markdown 报告：

| 角色 | 最终报告章节结构 | 服务端确定性骨架部分（100% 权威数值） | LLM 轻量洞察融合部分（经 `factIds` 回填数值） |
|---|---|---|---|
| **ADMIN**（6 节） | `## 治理结论`、`## 风险分级`、`## 证据来源`、`## 建议处置`、`## 数据覆盖范围`、`## AI 治理检查中与本次编排自身相关的观察` | 平台规模/流转/质量/AI 核心数据清单、高/中/低风险分层表、证据来源清单、数据覆盖范围、AI 编排观测说明 | `治理结论` 开头嵌入 `headline` + `focusAnswer`；`风险分级` 补充对应 `insights.analysis`（附 `[依据：标签 精确值]`）；`建议处置` 渲染 `insights.action` + `plainActions` |
| **STUDENT**（v2 6 节） | `## 学情诊断与现状定位`、`## 针对你的备考要求`、`## 薄弱环节深度拆解`、`## 分阶段量化备考排期`、`## 专项练习与防丢分技巧`、`## 下一步行动` | 模拟成绩/节奏/考期定位、薄弱章节与顽固错题精确分布、每日题量/时长/分阶段量化排期表（100% 源自 `StudentPlanBudget`） | `针对你的备考要求` 融入 `focusAnswer`（按用户选择的精简/详细/鼓励风格）；`薄弱环节深度拆解` 与 `专项练习与防丢分技巧` 融入锚定章节/题型的 `insights`（含条件 RAG 交规要点）；`下一步行动` 融合 `plainActions` |
| **COACH**（v2 4 节） | `## 名下学员整体画像`、`## 不合格与高风险学员诊断`、`## 理论与实操分类带教方案`、`## 下一步跟进与提醒计划` | 名下学员规模/阶段分布、高危与不合格学员精确指标列表 | `名下学员整体画像` 融入 `headline`/`focusAnswer`；`不合格与高风险学员诊断` 与 `理论与实操分类带教方案` 融入锚定具体学员 `factIds` 的 `insights`；`下一步跟进与提醒计划` 融合 `plainActions` |
| **SCHOOL**（v2 4 节） | `## 本校运营与教学总览`、`## 预警教练多维诊断`、`## 学员进度与同科复考分析`、`## 近期督导与整改行动` | 全校师资/在训/均星/复考精确统计、预警教练多维指标列表 | 融入锚定具体教练 `factIds` 的归因解读、差评/复考共性短板分析与督导建议、`focusAnswer` 与 `plainActions` |

- **回填方式示例**（管理员端片段）：
  > - **报名审批积压与历史滞留并存**（依据：报名待处理 21 条；长期未更新报名·已批准 9 条；长期未更新报名·待处理 2 条）：当前待审核报名占比较高，且部分历史记录超过 90 天未推进，说明个别驾校存在审批响应延迟或流程闭环缺失。
  >   - **建议处置**：优先按驾校维度复核积压与滞留名单，明确待处理审批的时效 SLA 并定期回访核对。

这样一来，**报告里每一个权威数字都来自 Java 回填**，既像真实人类顾问一样通顺深刻，又绝不会因为模型把 `6 + 40 + 152` 心算成 `198` 或写了一句“建议 48 小时内复核”而惨遭降级。

#### 5.5 分层安全门禁（`InsightSafetyGate`）与重新定义 `DEGRADED` 状态机

1. **剥离思考标签 + 宽容解析**：
   - 解析前统一剥离 `<think>...</think>`（兼容 `qwen3`、`deepseek-r1` 等推理模型）；
   - 先走严格 JSON 解析，失败时走现有 `LENIENT_JSON_MAPPER` + 外层平衡花括号抽取。
2. **单条级硬安全过滤 + 看板短文案轻守卫（不再整篇一票否决，设计裁定）**：
   - 对 `headline`、`focusAnswer`、`plainActions` 和每条 `insight` 分别执行 **4 条真安全红线**：
     1. 脱敏与防泄露：`RoleAgentSensitiveDataPolicy.redactModelText` + `readableTableNames`（拦截手机号/身份证/密钥/SQL/表名，若存在未脱敏凭据或 SQL 直接剔除该条）；
     2. 防写操作自执行声明：复用 `WriteOperationImperativeRule`（拦截“我已为您删除/系统已自动审批”及破坏性祈使句）；
     3. 防虚构人名/实体：复用 `UnknownNameCandidateRule`（基于 `FactCatalog.knownEntityNames` 拦截凭空编造的“学员王五/教练李四”，同时兼容合法业务复合词）；
     4. `factIds` 闭集清洗：剔除不在 `FactCatalog.byId` 中的无效 `factId`，保留有效引用（某条 `insight` 若所有 `factIds` 均无效，仍可作为通用洞察保留，除非命中上述 1~3 安全红线）。
   - **学员端题号禁令保留**：对 `STUDENT` 角色的全部输出字段保持禁止具体题号（`题N` / `第N题` / `题目N` / `题号N`）校验，命中时仅剔除该条或静默回退该槽位。
   - **未回填看板槽位（`headline` / `plainActions`）的零降级数值轻守卫**：因 `headline`（顶栏横幅）与 `plainActions`（行动列表）直接呈现在主看板且不附带 `Fact-ID` 回填徽章，对这两项保留轻量级数字集合核验（比对 `FactCatalog` 全部已知数值 + 角色安全常量 + 用户关注点数字）；一旦单条 `headline` 或 `plainAction` 出现未授权数字，**仅静默丢弃该槽位并由 `BusinessDashboardAssembler` 的确定性文案无感接管，绝不触发重试，也绝不标记 `DEGRADED`**（0% 降级风险 + 100% 保护顶栏不被编造数字污染）。
   - **`insights` 与 `focusAnswer` 彻底解放**：因每条 `insight` 均旁挂服务端按 `factIds` 确定性回填的权威数值依据，对 `insights[].analysis`/`insights[].action` 与 `focusAnswer` **不再运行 `NumberConsistencyRule` / `FactPairRule` / `StatusClaimRule` 字符级拒杀**（这三条规则在 v1 旧路径及 `golden/v1` 中保持原样，不删除、不破坏既有测试）。
3. **仅 1 次有界重试 + 明确的 `DEGRADED` 状态判据**：
   - **何时触发 1 次重试**：仅当首轮调用遭遇瞬时网络/上游异常（`PROVIDER_TIMEOUT`/`PROVIDER_RATE_LIMIT`/`INTERNAL`）、返回空内容、无法解析出有效 JSON、或全部 `insights` 均被硬安全红线清空（即 `0` 条可用洞察）且剩余预算 `>= 5s` 时，执行最多 1 次精简重试。
   - **何时记为 `SUCCEEDED`**：核心 SQL 事实完整、确定性看板完整、且至少产出 `>= 1` 条通过安全红线的有效 AI 洞察（或 `headline`/`focusAnswer` 有效）。若期间剔除过个别无效 `factId` 或个别违规条目，状态仍为 **`SUCCEEDED`**，同时在 `verify` Span 的 `summary` 中留痕 `repaired_items=<n>` / `dropped_fact_ids=<n>` 供管理员诊断查看。
   - **何时记为 `DEGRADED`（仅真故障）**：
     - 上游模型不可用/超时/限流/鉴权失败（`PROVIDER_ERROR` / `MAX_DEADLINE`）；
     - SQL 确定性取证部分失败（`PARTIAL_FACTS`）；
     - 重试后仍无法解析有效 JSON 或 0 条有效洞察通过硬安全红线（`NO_DELIVERY` / `DELIVERY_FACT_CONSTRAINT`），此时由确定性骨架 + 兜底建议完整输出非空中文报告。

#### 5.6 模型调用参数加固（JSON Mode + 低温 + 推理模型适配 + 全参数 400 兼容，设计裁定）
在 `TracedChatModel` 与 `L2GraphExecutionPipeline` 增加轻量 `AuthorCallOptions`（不破坏原有无 options 的 `call` 签名），并同步补齐 `TracedChatModel.pinDashScopeOptions` / `pinOpenAiOptions` 对 `responseFormat`、`enableThinking` 与 `extraBody` 的拷贝透传：

- **通用对话模型（如 `qwen-plus`、`deepseek-chat`、`gpt-4o-mini` 等）**：
  - `DASHSCOPE_NATIVE`：设置 `DashScopeResponseFormat.Type.JSON_OBJECT`、`enableThinking = false`、`temperature = 0.2`、`maxTokens = 1400`；
  - `OPENAI_COMPATIBLE`：设置 `ResponseFormat.Type.JSON_OBJECT`、`temperature = 0.2`、`maxTokens = 1400`；当配置地址为 DashScope 兼容端点（`dashscope.aliyuncs.com`）时额外注入 `extraBody: {"enable_thinking": false}`，避免 `qwen3` 家族在兼容模式下默认开启思考或与 `json_object` 冲突。
- **推理/思考模型适配（如模型名包含 `reasoner`、`r1`、`qwq`、`o1`、`o3`）**：
  - 不设置过紧的 `maxTokens = 1400`（放宽至 `4096` 或不设紧上限，防止隐藏思考 Token 耗尽预算导致无 JSON 输出）；不强传 `temperature`；输出经统一 `<think>...</think>` 剥离后进入 JSON 解析。
- **双协议宽容 HTTP 400 自动降级重试**：
  - 无论 `DASHSCOPE_NATIVE` 还是 `OPENAI_COMPATIBLE`，若首次调用因网关/模型不支持可选参数而返回 HTTP 400（`NonTransientAiException` / `HttpClientErrorException.BadRequest` / `RestClientResponseException` 400），自动剥离全部可选约束参数（`responseFormat`、`enableThinking`、`extraBody`、`temperature`，仅保留固定 `modelName`），立刻重试 1 次并走 `<think>` 剥离 + 宽容 JSON 解析，确保管理员在 `/app/agent-model-settings` 配置任意兼容模型均稳定可用。

#### 5.7 真实模型在线冒烟验收门禁
新增受控集成测试 `RealModelFactGroundedAcceptanceTest`（以 `@EnabledIfEnvironmentVariable(named = "RUN_REAL_MODEL_TESTS", matches = "true")` 门控，默认离线 `mvn test` 跳过）：
- 使用真实 DashScope / 配置模型跑通 **4 角色 × 核心分析场景**（`ADMIN PLATFORM_PULSE`、`STUDENT v2`、`COACH v2`、`SCHOOL v2`），使用贴近生产库的真实数据形状（含你截图中的 `appointment_status`/`stale_enrollment`/`ai_failure_total=0` 等典型场景）；
- 断言：4/4 全部 `SUCCEEDED`（`degraded == false`）、0 次 `DELIVERY_FACT_CONSTRAINT`、单次耗时可控、输出包含全部权威章节且含服务端精确数值。

---

### 第二部分：切页不中断 + 后台完成弹窗直达（前端架构）

#### 5.8 核心交互流程

```text
[用户在智能助手/我的学车页点击「开始分析 / 生成建议」]
        │
        ▼
POST 异步提交获取 runId ──► 注册到 App 级全局单活 Tracker（useGlobalAgentRunTracker）
        │                                     │
        │                                     ├─ 持续维持 SSE + 1s 轮询兜底（与页面组件解耦）
        │                                     └─ 实时同步 progress / dashboardPreview / result
        ▼
[用户切去 /app/schools、/app/appointments 或门户首页 /]
        │
        ├─ 原页面卸载/停用：仅解绑视图订阅，**绝不中止后端任务，也绝不断开全局 Tracker**
        │
        ├─ 若切回原报告页时任务仍在运行：立即无缝接管当前进度与预览看板（零闪烁、不重复提交）
        │
        ▼
[后端任务完成（SUCCEEDED / DEGRADED / FAILED）]
        │
        ├─ 情况 1：用户正停留在原报告页 ──► 页面直接渲染报告（不弹多余弹窗）
        │
        └─ 情况 2：用户停留在任意其他页面 ──► <AgentRunNotificationHost /> 弹出右上角非阻塞通知弹窗
                                                  │
                                                  ├─ 展示任务名称 + 简明结论/状态（非管理员隐藏降级词）
                                                  └─ 点击「立即查看」──► 跳转目标页并自动打开该 runId 报告
```

#### 5.9 关键模块设计（零新依赖，复用 Element Plus `ElNotification`）

1. **`vue/src/features/agent/useGlobalAgentRunTracker.js`（全局单例状态机）**：
   - **状态维度**：按当前登录身份 `identityKey`（`${tokenTail}:${userId}:${roleCode}`）隔离维护单活动任务状态：
     - `activeRun`：`{ runId, agentType, roleCode, title, originPath, status, progressLabel, progressEvents, dashboardPreview, result, error, completedDetail }`；
     - `pendingViewRunId`：点击弹窗「立即查看」后暂存的待展示 `runId` 与完整 `detail` 载荷，供目标页面即时消费；
     - `notifiedRunIds`：有界 `Set`（上限 50），确保同一个 `runId` 绝不重复弹窗。
   - **生命周期与刷新恢复**：
     - `App.vue` 挂载 `<AgentRunNotificationHost />` 后，在用户已登录（`store.token && store.user`）时自动调用一次 `recoverActiveRun()`（按当前角色对应的唯一 `agentType` 查 `aiRecentAgentRun({ agentType, status: 'RUNNING', pageSize: 1 })`），这样即使刷新浏览器或直接落到 `/app/dashboard`，也能接管正在跑的后台报告并在完成后弹窗。
     - 当 `identityKey` 变化（退出登录或切换账号）时，立刻中止全局 SSE、清理轮询定时器、关闭全部未关闭的通知弹窗、清空内存缓存与 `notifiedRunIds`，严防跨用户泄露。
   - **与 `useAgentRunSession.js` 的无缝协同**：
     - 保留 `useAgentRunSession` 对外完整返回契约（确保全部既有前端单测不破）；
     - 页面提交异步任务拿到 `runId` 后，自动向 `globalTracker.trackRun(...)` 移交后台持续跟踪权；
     - 页面卸载（`onScopeDispose`）时仅清理组件本地定时器/视图监听，**不停止**全局 Tracker 中正在运行的 `runId`；
     - 页面重新挂载或 `KeepAlive` 重新激活（`onActivated`）时，优先从全局 Tracker 同步同一 `agentType` 的在途进度或刚完成的终态结果（若后台已完成且尚未展示，直接呈现最新报告并触发历史列表刷新）。

2. **`vue/src/components/ai/AgentRunNotificationHost.vue`（挂在 `App.vue`）**：
   - 无视觉占位（renderless / 空节点），挂载于 `App.vue` 与 `<WorkspacePortalOverlay />` 同级，确保无论用户在 `/app/*` 任意工作台页面还是门户首页 `/`，都能收到弹窗提示。
   - 监听全局 Tracker 的终态到达事件：
     - 判断“用户不在原报告页”：`normalizePath(route.path) !== normalizePath(run.originPath)`；
     - 调用 Element Plus `ElNotification`（右上角、`duration: 8000`、`showClose: true`）：
       - **成功态**（含非管理员视角的 `DEGRADED`）：`type: 'success'`，标题如 `「平台运营总览」报告已生成` / `「驾考练习建议」报告已生成`，正文显示精简摘要 + 可点击按钮 **「立即查看」**；
       - **管理员真降级态**（`ADMIN` 且 `DEGRADED`）：`type: 'warning'`，标题 `「平台运营总览」报告已生成（已降级）`，正文提示可点击查看概览与运行诊断 + **「立即查看」**；
       - **失败态**（`FAILED`）：`type: 'error'`，标题 `「...」分析未能完成`，正文显示脱敏后的简短失败原因 + **「前往查看」**。
     - 点击「立即查看」后：关闭该通知、`globalTracker.requestOpenRun(run.runId, run.completedDetail)`、`router.push({ path: run.originPath, query: { runId: String(run.runId) } })`。

3. **目标页面直达消费（`RoleAgentWorkspace.vue` & `DrivingAgentPanel.vue`）**：
   - 在 `onMounted` / `onActivated` 以及 `route.query.runId` 变化时，检查全局 Tracker 缓存或按 `aiAgentRun(runId)` 拉取该次运行详情，直接选中并渲染该报告（同时刷新右侧历史列表高亮该行）；
   - 消费完后通过 `router.replace` 清除 URL 上一次性的 `runId` 参数，避免后续手动刷新或切换任务类型时被旧参数锁死。
   - 同步为 `MainLayout.vue` 顶栏/侧边栏菜单中对应「智能助手」或「我的学车」项增加一个极轻量的「后台生成中」脉冲小圆点提示（可选增强，不新增菜单项、不破坏 `MainLayout.test.js` 的 4 组菜单契约）。

---

## 六、验收标准（Acceptance Criteria）

### 后端 Fact-ID 锚定轻量写作（`AC-FG-*`）
- **`AC-FG-01`（全四角色 FactCatalog 与 Admin v2）**：`ADMIN` 具备独立 `AdminGovernanceMonitorEngine` + `AdminFactCatalogBuilder` + `AdminAuthorPromptV2`，补齐 `appointment_total`/`exam_total`/`user_total`/`training_total` 等派生指标且无英文枚举倾倒；四角色均具备确定性 `FactCatalog` 与 `FactGroundedReportComposer`。
- **`AC-FG-02`（精简洞察输出与权威数值回填）**：启用 `fact-grounded-insights-enabled=true` 后，四角色 LLM 仅输出紧凑洞察 JSON，最终报告完整保留既有规范 `##` 章节标题，且全部权威数值由服务端按 `factIds` 确定性回填；单次正常路径仅需 1 次 LLM 调用。
- **`AC-FG-03`（零误杀 + 强安全红线）**：模型在 `insights`/`focusAnswer` 中写出自然加总、约数、常见周期（如“48 小时内”“3 类问题”）或零值状态描述时 **0 误杀**；`headline`/`plainActions` 命中未授权数字时静默回退确定性看板文案且 **0 降级**；学员端具体题号（`第N题`/`题号N`）被拦截；PII/密钥、SQL/表名、AI 声称自动写库、虚构人名 100% 被 `InsightSafetyGate` 拦截或剔除。
- **`AC-FG-04`（正确 `DEGRADED` 状态机）**：单条洞察或无效 `factId` 局部清洗后仍有可用洞察时记为 `SUCCEEDED` 并在诊断 Span 留痕 `repaired`；仅上游异常、SQL 部分失败、空/损坏 JSON（重试后仍无效）或 0 条有效洞察通过安全门禁时记为 `DEGRADED` 且输出非空中文报告。
- **`AC-FG-05`（JSON Mode、推理模型与 400 自动兼容）**：DashScope 与 OpenAI-Compatible 正确透传 JSON Mode、`temperature`、`maxTokens`、`enableThinking`/`extraBody`，推理模型（如 `deepseek-reasoner`/`qwen3`）不被 `1400` token 截断且正确剥离 `<think>` 块，遇到不支持可选参数的 HTTP 400 时双协议均自动剥离可选参数重发 1 次成功。
- **`AC-FG-06`（真实模型在线冒烟门禁）**：新增 `RealModelFactGroundedAcceptanceTest`（默认跳过，`RUN_REAL_MODEL_TESTS=true` 触发），覆盖四角色真实数据形态；实跑有凭据时记录真实耗时与 0 `DELIVERY_FACT_CONSTRAINT` 降级证据。
- **`AC-FG-07`（冻结资产、开关回退与黄金集 `v1` 回归）**：冻结文件 0 diff、零数据库迁移、`AI_AGENT_FACT_GROUNDED_INSIGHTS_ENABLED=false` 一键回退、`mvn test` 全绿、`-Xmx448m` 冻结黄金集 `v1`（`l2`/`supervisor`，`c=1`/`c=4`）104/104 全绿且零 OOM。

### 前端后台无中断与弹窗直达（`AC-BG-*`）
- **`AC-BG-01`（切页不中断）**：四角色任一页面发起异步报告后，切换到工作台其他路由或门户首页 `/`，全局 Tracker 持续跟进 SSE/轮询，不中断后端运行、不重置任务状态；切回原页时若仍在运行，无缝展示当前进度与预览看板。
- **`AC-BG-02`（后台完成弹窗直达）**：用户不在原报告页时任务到达终态，立即弹出非阻塞 `ElNotification`（成功/管理员降级/失败分态、非管理员零技术词与零降级词）；点击「立即查看」跳转至原报告页并自动展示该 `runId` 报告，同 `runId` 不重复弹窗。
- **`AC-BG-03`（原页静默直出）**：用户停留在原报告页时任务完成，直接渲染报告且不弹出多余通知。
- **`AC-BG-04`（身份切换严格隔离）**：退出登录或切换账号后，立即断开旧用户后台监听、清理缓存与活动弹窗，绝不向新用户弹出旧用户的完成通知。

---

## 七、留给实施者的边界（Left to the Builder）

以下实现细节无需再次打扰需求方，由实施阶段按项目既有风格自主落定：
- `com.jiakao.ydt.agent.graph.l2.grounded` 内部类拆分粒度与辅助方法命名；
- `FactCatalog` 各类事实条目在超过上限（24 条）时的细粒度截断排序细节（须保证 `HIGH` 预警永不被截断）；
- `ElNotification` 弹窗中「立即查看」按钮的 VNode 样式与暗色模式配色（沿用 `--ws-primary` 等现有语义变量）；
- `MainLayout.vue` 侧边栏「后台生成中」小圆点指示器的样式细节（须保证不破坏 `MainLayout.test.js` 既有断言）。

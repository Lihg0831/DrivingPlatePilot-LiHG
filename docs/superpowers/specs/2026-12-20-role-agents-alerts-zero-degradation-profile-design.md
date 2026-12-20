# 驾校端/教练端 Agent v2、站内实时提醒中心、全角色零降级体验治理与个人资料编辑设计（v1.0）

- **日期**：2026-12-20
- **设计分支**：`docs/role-agents-alerts-zero-degradation-profile-design`
- **适用范围**：
  - 包 1：全角色 Agent 零降级体验治理（`STUDENT` / `COACH` / `SCHOOL` / `ADMIN` 共享 L2 校验与渲染底座）
  - 包 2：工作台左下角个人卡片查看/编辑资料与修改密码（四角色通用）
  - 包 3：真实考试结果扩展 + 站内实时提醒中心基础设施 + 教练端 Agent v2（实时监测 + 混合双轨提醒学员）
  - 包 4：驾校端 Agent v2（教练评价/学员量/进度/学员同科复考监测 + 混合双轨提醒教练）
- **状态**：待负责人审核（Design Doc）

---

## 1. 背景与重构意图（Why）

驾考一点通已完成 v2.0 阶段 0–6 重构与学员端 Agent v2 升级，具备低延迟 L2 确定性取证、纯 SVG/CSS 可视化看板、SSE 实时进度流与 `-Xmx448m` 低内存基线。但在真实多角色使用场景下，仍存在四类核心体验与业务闭环短板：

1. **学员端（及全角色）仍高频触发“降级输出”，用户体验极差**：代码根因排查确认 9 类误杀与传导机制（Milvus/RAG 不可用被直接并入学员全局 `degraded`、`StatusClaimRule` 误杀“正常/失败/已完成/未通过”等日常汉语词、`NumberConsistencyRule` 误杀 `90` 分及格线/顽固阈值 `2`/序数词/RAG 同段数字/`profile.content()` 门牌营业时间与用户自填 `goal` 数字、`UnknownNameCandidateRule` 误杀“学员备考/学员提分”、`FactPairRule` 误杀“薄弱章节共 3 个”、单句违规即整篇丢弃回退死板模板、前端直接展示“智能解读暂忙”黄色横幅与“基础报告”标签）。
2. **工作台左下角个人卡片不可交互，用户无法自助维护资料或改密**：[MainLayout.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/layout/MainLayout.vue#L118-L146) 的 `.ws-user-card` 为纯展示 `<div>`，后端仅有只读 `GET /api/auth/me`，缺少个人资料更新与修改密码能力。
3. **教练端 Agent 数据维度不完整且缺少实时监测与提醒闭环**：`biz_exam_registration` 仅有 `SUBMITTED/APPROVED/REJECTED/PASSED`，缺少真实考试未通过（`FAILED`）状态与实考分数，教练无法按科目统计名下学员的真实考试次数与挂科次数；且库中尚无站内通知/提醒机制，教练无法实时收到不合格学员预警并一键提醒学员。
4. **驾校端 Agent 未闭环监测教练质量与学员同科复考异常**：`OPERATIONS_PULSE` 漏采 `SCHOOL_COACH_LOAD`，`SCHOOL_COACH_REVIEWS` 未读取 `biz_review.content` 差评正文与低星评价数，未聚合每位教练旗下学员的同科多次考试/挂科情况与学员数量不足/过载情况，也无法对不合格教练进行实时预警与一键督促提醒。

本次设计的总目标是：**彻底根治假降级与恐慌式降级展示，补齐四角色自助个人资料与改密能力，并基于“确定性规则引擎实时监测（0 LLM）+ L2 单次结构化深度解读 + 混合双轨站内实时提醒中心”的统一架构，将教练端与驾校端升级为真正可监测、可定位、可触达的实时教学与运营助手。**

---

## 2. 目标、非目标与反目标

### 2.1 目标（Goals）
1. **全角色零假降级与无感高质量兜底（包 1）**：根治 8 类规则/JSON/RAG 误杀；引入章节级定点修复（1 节踩线仅修 1 节，不整篇作废）；彻底消除面向非管理员的 `[降级]` 前缀、“智能解读暂忙”横幅与“基础报告”标签，同时完整保留 `biz_ai_agent_run` 底层真实观测账本与管理员诊断台排障视图。
2. **工作台左下角个人资料与改密闭环（包 2）**：点击左下角个人卡片弹出「个人资料与账号设置」弹窗（不新增侧边栏路由，保护既有 4 组菜单契约）；四角色各自可编辑白名单资料并即时刷新 Pinia 状态；支持校验旧密码后修改新密码，递增 `token_version` 吊销其他设备并无感刷新当前会话 Token。
3. **真实考试结果记录与站内实时提醒中心（包 3 底座）**：加性迁移 `V20261220`（配对回滚 `R20261220`），为 `biz_exam_registration` 增加 `exam_score` 与 `FAILED` 状态流转；新建 `biz_alert_notification` 与 `sys_alert_preference` 表；建设有界 SSE 实时推送中心（`AlertSseHub`）与顶栏通知铃铛抽屉，实现**方案 A（混合双轨：业务事件实时推预警给驾校/教练 + 看板/预警列表一键发送提醒给教练/学员 + 可选自动直发开关）**。
4. **教练端 Agent v2（包 3）**：全量实时读取名下学员的模拟考成绩、错题积压、真实考试记录与同科次数/挂科数、当前训练阶段与实操学时；通过 `CoachStudentMonitorEngine` 确定性判定不合格学员；升级 v2 双层输出（5 卡 + 风险条 + 阶段/薄弱图 + 带「发送提醒」按钮的高亮卡 + 4 节报告）。
5. **驾校端 Agent v2（包 4）**：全量实时读取本校教练的学员评价反馈（星级 + 差评数 + 脱敏低星评语摘要）、在训/结业学员数量、名下学员训练进度与同科多次复考/挂科人数、近 14 天带教活跃度；通过 `SchoolCoachMonitorEngine` 确定性判定不合格教练；升级 v2 双层输出（5 卡 + 达标分布/负载/星级 3 图 + 带「提醒教练整改」按钮的高亮卡 + 4 节报告）。

### 2.2 非目标（Non-Goals）
- **不接入短信、微信、邮件等外部消息通道**：实时提醒聚焦站内实时推送（SSE + 静默轮询兜底 + 顶栏未读铃铛抽屉）。
- **不赋予 LLM 自主写库或自动发消息权限**：所有实时预警与自动直发均由确定性 Java 规则引擎驱动（0 LLM）；人工一键提醒经明确点击并由服务端鉴权校验归属后落库。
- **不改动冻结的 `golden/v1/` 评测资产与旧 `v1` 历史运行记录**：继续通过 `student/coach/school-report-version` 开关（Java 默认 `v1`，生产默认 `v2`）保障 `golden/v1` 104/104 零改动全绿与一键回退。
- **不引入外部重型前端图表库或消息中间件**：`vue/package.json` 零新增重型依赖，全部图表延续纯 SVG/CSS，推送延续进程内有界 SSE（适配 `-Xmx448m`）。
- **不改动 `ADMIN` 平台治理图（`admin_governance_graph`）的业务契约与零 PII 边界**。

### 2.3 反目标（Anti-Goals）
- 绝不能为消除降级而放弃真实数值与防编造护栏（任何编造分数/人数/星级/挂科次数的幻觉仍必须被拦截或定点修复）。
- 绝不能允许跨驾校、跨教练越权查询或越权发送提醒（`SCHOOL` 只能提醒本校 `COACH`，`COACH` 只能提醒本人名下同校 `STUDENT`）。
- 绝不能在个人资料更新接口允许用户自改 `roleCode`、`schoolId`、`status`、`tokenVersion` 或用户名；绝不能在 `GET /api/auth/me` 返回完整明文身份证号或密码哈希。
- 绝不能让实时预警事件监听阻塞或回滚主业务事务（模考交卷、考场录入、学员评价必须与预警异步解耦）。

---

## 3. 约束与不可破坏红线（`CODEBUDDY.md` 对齐）

1. **身份与范围隔离**：所有 Agent 查询、实时监测、提醒发送、个人资料编辑均仅由服务端 `SecurityUser` 解析范围，客户端禁止传入跨账号/跨组织范围字段。
2. **隐私脱敏**：评价摘要、提醒正文、Agent 正文均经过 `RoleAgentSensitiveDataPolicy.redactModelText` 脱敏，严禁泄露手机号、身份证号、API Key、JWT、SQL、表名或内部节点名。
3. **非空中文底线**：保留底层优雅兜底机制，任何极端外部故障（模型商 5xx/超时/Key 失效）均返回高质量非空中文看板与报告，严禁空白或 HTTP 500；真实 `degraded` 状态与 `degraded_reason_code` 照常持久化至 `biz_ai_agent_run` 供管理员诊断台排查。
4. **数据库加性迁移与双脚本演练**：`V20261220__exam_result_and_alert_notifications.sql` 仅使用 additive-only DDL，配套回滚脚本 `R20261220__exam_result_and_alert_notifications.sql`，并在真实 MySQL 8 隔离临时库演练正反向迁移零漂移。
5. **跨语言字典同步守卫**：新增聚合类别必须同步更新 `AggregateLabelCatalog.java` 与 `vue/src/utils/labelMaps.js`；新增路由白名单必须同步更新 `BusinessDashboardView.java` 与 `vue/src/components/ai/dashboard/dashboardFallback.js`；新增降级原因码必须同步更新 `DegradedReasonCodeMapper.java` 与 `labelMaps.js`。
6. **资源与并发红线**：`-Xmx448m` 下所有 L2 并发取证维持 `Semaphore(<= 2)`，`AlertSseHub` 全局连接 `<= 128`、单用户 `<= 2`、单守护心跳线程；保持 `ai.agent.graph.parallel-graph-enabled=false`。
7. **独立分支交付与交接纪律**：4 个包按顺序分别从最新 `main` 切出独立分支开发、全量 TDD 验收并 `--no-ff` 合并回 `main`、落盘验收证据并更新 `AGENTS.md` / `CODEBUDDY.md`。

---

## 4. 方案对比与已确认决策（Approaches）

| 决策维度 | 备选方案 | 权衡对比 | 最终选择 |
| :--- | :--- | :--- | :--- |
| **1. 驾校/教练实时提醒机制** | **方案 A（推荐：混合双轨）**：业务事件实时自动推预警至驾校/教练顶栏铃铛；看板/预警卡支持「一键发送提醒」给教练/学员，并支持开启「高危自动直发」偏好开关<br>**方案 B**：全自动不经确认直接群发提醒给教练/学员<br>**方案 C**：不做后台事件监测，仅运行 Agent 时手动发提醒 | A 兼顾实时发现与管理可控性（避免误录数据直接骚扰教练/学员），且满足想全自动的管理者；B 误报容错低；C 缺乏实时主动发现能力 | **负责人已确认：选择方案 A** |
| **2. 个人资料编辑与改密交互** | **方案 A（推荐）**：左下角个人卡片点击弹出抽屉/弹窗（Tab1 基本资料 + Tab2 修改密码），改密后递增 `token_version` 并无感签发新 JWT<br>**方案 B**：新增独立 `/app/profile` 路由页面，改密后强制踢回登录页 | A 不打断当前工作台 `<KeepAlive>` 状态、不破坏 `MainLayout.test.js` 严格 4 组菜单契约、本机体验无缝且旧设备立即失效；B 会打断业务操作且需改菜单契约 | **采用方案 A（负责人已确认需支持修改密码）** |
| **3. 学员端（及全角色）消除降级输出** | **方案 A（推荐）**：4 层根治（修复 8 类误杀规则 + 章节级定点修复 + 可选 RAG 解耦 + 非管理员无感高质量确定性合成器兜底，管理员保留底层遥测）<br>**方案 B**：彻底关闭所有数字/事实校验规则 | A 既把真实模型一次通过率拉升至接近 100%、又保住零数字幻觉红线，且极端宕机也不弹恐慌黄条；B 会放任大模型编造假分数假数据 | **采用方案 A** |
| **4. 真实考试次数与未通过数据来源** | **方案 A（推荐）**：在既有 `biz_exam_registration` 上加性扩展 `exam_score` 列与 `FAILED` 状态流转（`APPROVED -> PASSED | FAILED`）<br>**方案 B**：新建独立的 `biz_real_exam_record` 表与全套录入页面 | A 与现有 `/app/exam-reg` 考场报考闭环无缝衔接，单表即能按 `(student_id, exam_subject)` 精准统计报考/实考次数、挂科次数与分数；B 造成报考与实考双表割裂、重复录入 | **采用方案 A** |

---

## 5. 详细架构与分包设计

### 5.0 端到端系统拓扑

```text
[业务写路径事件源]
  MockExamService.submit (模考交卷)
  ExamRegistrationCommandService.updateStatus (实考 PASSED / FAILED)
  StudentPortalService.submitReview (学员评价教练)
  StudentPortalService.enroll / UserCommandService.createStudent (学员绑定)
        │  (@TransactionalEventListener AFTER_COMMIT, 有界异步线程)
        ▼
┌─────────────────────────────────────────────────────────────────────────┐
│ 确定性实时监测引擎 (Pure Java, 0 LLM, 与 Agent v2 共享 100% 同一套规则)   │
│  ├─ CoachStudentMonitorEngine  -> 判定不合格学员 + 生成大白话提醒草稿     │
│  └─ SchoolCoachMonitorEngine   -> 判定不合格教练 + 生成大白话提醒草稿     │
└──────────────┬─────────────────────────────────────────┬────────────────┘
               │ 1. 实时预警 + 可选自动直发 (方案 A)        │ 2. L2 极速取证与看板
               ▼                                         ▼
┌────────────────────────────────────┐   ┌────────────────────────────────┐
│ 站内实时提醒中心                     │   │ 零假降级 L2 编排与渲染流水线    │
│  - biz_alert_notification          │   │  - 修正 8 类误杀规则           │
│  - sys_alert_preference            │   │  - 章节级定点校验与单节修复    │
│  - AlertSseHub (<=128 conn, SSE)   │   │  - RAG 不可用不污染全局降级    │
│  - 顶栏铃铛角标 + AlertCenterDrawer │   │  - 看板高亮卡挂接 remindTarget  │
│  - POST /api/alerts/remind 一键触达 │   │  - 非管理员彻底隐藏降级恐慌UI  │
└────────────────────────────────────┘   └────────────────────────────────┘
```

---

### 5.1 包 1：全角色 Agent 零降级体验治理

**分支规划**：`fix/agent-zero-degradation-experience`

#### 5.1.1 根因逐项修复清单（后端）

| 编号 | 根因位置 | 精准修复方案 |
| :---: | :--- | :--- |
| **ZD-01** | [L2GraphExecutionPipeline.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/L2GraphExecutionPipeline.java#L373) & `#L515` | **可选 RAG 解耦**：学员端 v1/v2 的 `anyDegraded` 去掉 `ragResult.degraded()`（与教练/驾校端 `executeRole:626` 对齐）。RAG 不可用仅记录于 `knowledgeStatus`、trajectory span 与内部观测，不再把完整成功的 AI 报告标为降级。同步在 [DegradedReasonCodeMapper.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/agent/observability/DegradedReasonCodeMapper.java#L41-L57) 与 [labelMaps.js](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/utils/labelMaps.js#L197-L215) 补全 `RAG_UNAVAILABLE`、`PARTIAL_FACTS`、`NO_DELIVERY`、`SCOPE_UNAVAILABLE`、`INVALID_REQUEST`、`AGENT_FAILURE` 中文标签。 |
| **ZD-02** | [StatusClaimRule.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/agent/role/service/narrative/StatusClaimRule.java#L28-L45) & [DeliveryFacts.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/agent/role/service/narrative/DeliveryFacts.java#L31-L34) | **消除日常汉语状态词误杀**：ASCII 状态枚举（`PENDING`/`APPROVED`/`REJECTED`/`FAILED`/`SUBMITTED`/`COMPLETED`/`DEGRADED` 等）仍严格校验；中文状态词拆分为两类——`待处理`/`已提交`/`已批准` 维持严格校验，而日常高频词 `正常`/`异常`/`失败`/`已完成`/`未通过` **仅在显式业务状态断言语境下校验**（正则 `(?:报考\|报名\|审核\|预约\|考试\|索引\|记录)状态[为是：:\s]{0,3}(正常\|异常\|失败\|已完成\|未通过)`），放行“保持正常复习节奏”“已完成 5 次模拟”“避免考试失败”“模拟未通过”等自然表述。 |
| **ZD-03** | [DeliveryFacts.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/agent/role/service/narrative/DeliveryFacts.java#L67-L80) & `#L147-L151` & [NumberConsistencyRule.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/agent/role/service/narrative/NumberConsistencyRule.java#L21-L33) | **修正 5 类数字门禁误杀**：<br>1. **RAG 数字同段可用**：`knowledgeEvidence` 抽取的数字同时加入 `knowledgeNumbers` 集合，在 `NumberConsistencyRule` 中与 `boundNumbers` 并集放行，不再因同段出现“本人”或姓名而被拒；<br>2. **常识结构与短日期掩码**：`DeliveryFacts.numbersIn` 新增掩码：`第\s*\d+\s*[阶段步天次轮遍套组]`、`连续\s*[1-5]\s*[次天遍]`、`错\s*2\s*次(?:及以上)?`、短月日 `(?<!\d)\d{1,2}\s*月\s*\d{1,2}\s*日` 与 `(?<!\d)(?:0?[1-9]\|1[0-2])-(?:0?[1-9]\|[12]\d\|3[01])(?!\d)`、以及 `"近30天"`（当实操/评价使用 30 天窗口时）；<br>3. **领域常识常量白名单**：在学员 v2 `diagnosticTimingNumbers()` 中纳入考纲常识数 `90`（及格线）、`95`（稳妥线）、`100`（科一满分/题数）、`50`（科四题数）、`45`（考试分钟数）、`2`（顽固阈值）；<br>4. **用户请求数字白名单**：从脱敏后的 `<student_custom_request>`（`goal` + `preferences`）抽取的数字并入规划/回应节的 `planBudgetNumbers`（`weakness_breakdown` 仍严禁引用）；<br>5. **消除档案噪音数字**：[ToolResultProjector.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/ToolResultProjector.java#L322-L329) 在学员 v2 蒸馏中不再拼接未入库的原始 `profile.content()`（避免驾校地址门牌号、营业时间、`C1/C2` 污染 Prompt），改用已结构化的 `learningStage`/`enrollmentStatus`/`schoolName`/`coachName`。 |
| **ZD-04** | [DeliveryFacts.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/agent/role/service/narrative/DeliveryFacts.java#L36-L54) & `#L202-L230` | **修复 `UnknownNameCandidateRule` 误杀**：扩充 `NAME_COMPOUND_WORDS` 覆盖全部驾考业务词（`备考/基础/目标/目前/提分/冲刺/复习/巩固/刷题/模拟/要求/进度/习惯/错题/成绩/考期/节奏/训练/实操/理论/阶段/档案/本人/自身/日常/整体/重点/薄弱/名下/在训/结业/复考/挂科/评价/反馈/带教/排期/表现/水平/数量/人数/比例/名单/群体/能力/心态/时间/计划/方案/练习/学习/通过/未过/达标/停滞/预警/提醒`）；同时在单人角色（`student_driving_graph`）下禁止从学员 1–2 字昵称反向生成贪婪的 `学员[\p{IsHan}]{1,2}` 正则，仅拦截明确占位虚构名（`张三/李四/王五/赵六/某学员`）。 |
| **ZD-05** | [FactPairRule.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/agent/role/service/narrative/FactPairRule.java#L28) & `#L75-L101` | **修复 `FactPairRule` 误杀**：`GENERIC_CHAPTER_NUMBER` 仅匹配明确计量错题数的表达 `章节[\s:：为共]{0,3}(\d+(?:\.\d+)?)\s*(?:道\|题\|次)`，不再把“薄弱章节共 3 个”判为错题数；`pairPattern` 忽略中间含“顽固/每日/计划/目标/复练”的匹配。 |
| **ZD-06** | [StructuredAuthorRenderer.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/StructuredAuthorRenderer.java#L113-L165) & `#L340-L354` & [ChapterSanitizer.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/agent/assembly/ChapterSanitizer.java#L145-L176) | **弹性 JSON 提取与标点自动补齐**：<br>1. `unwrapJsonEnvelope` 升级为平衡花括号提取器，即使模型在 JSON 前后输出了寒暄语（如“好的，以下是报告：”）也能精准提取最外层 `{...}`；<br>2. 若末节（如 `next_actions`）正文完整但仅缺少中文句末标点，自动补齐 `。` 而非直接判违规；<br>3. 结构化闭集全章节非空时，精简风格（`CONCISE`）完整度字数门槛下调至 `120` 码点。 |
| **ZD-07** | [StructuredAuthorRenderer.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/StructuredAuthorRenderer.java) & [L2GraphExecutionPipeline.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/L2GraphExecutionPipeline.java#L761-L862) | **章节级定点修复与三档终态判据（架构师裁决，核心稳定性升级）**：<br>1. 新增 `StructuredAuthorRenderer.renderAndVerifyPerSection(...)`，返回 `PerSectionRenderResult(boolean allValid, Map<String, String> validBodies, Map<String, String> failedViolations, String headline, List<String> plainActions, String structuralError)`；<br>2. 首次生成若有部分章节踩线（例如 6 节中仅 1 节踩线），仅将**失败章节的 key、违规原因与允许数字清单**发给模型做 1 次精准重写（不截断 JSON，不让模型重写已经通过的章节），合并重试结果；<br>3. 重试合并后的**三档落库判据**：<br>&nbsp;&nbsp;- **全通过（0 节补丁）**：`status=SUCCEEDED, degraded=false`；<br>&nbsp;&nbsp;- **少数节定点修补（仅适用于非管理员角色 `STUDENT`/`COACH`/`SCHOOL`，且 `1 <= patchedCount <= floor(totalSections / 2)`）**：仅将失败单节替换为服务端确定性高质量段落、保留其余过检 LLM 章节；记 `status=SUCCEEDED, degraded=false`，并在内部 trajectory span 记录 `section_patched=<keys>` 供管理员审计；<br>&nbsp;&nbsp;- **整篇兜底（`0` 节过检或 `patchedCount > floor(totalSections / 2)`，包含 HTTP-200 连续 JSON/事实全败或外部模型商宕机超时）**：如实持久化 `status=DEGRADED, degraded=true`，原因码准确记为 `DELIVERY_FACT_CONSTRAINT`（校验/解析失败）或 `PROVIDER_ERROR`/`TIMEOUT`（上游故障）；<br>&nbsp;&nbsp;- **`ADMIN` 角色严格口径**：`ADMIN` 受益于 `ZD-02`–`ZD-06` 消除误杀，但只要有任何 1 节触发确定性兜底替换，一律如实标记 `degraded=true`（`DELIVERY_FACT_CONSTRAINT`），绝不对平台管理员隐藏兜底行为。 |
| **ZD-08** | [L2GraphExecutionPipeline.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/L2GraphExecutionPipeline.java#L816-L830)、[NonAdminNarrativeSanitizer.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/ai/history/NonAdminNarrativeSanitizer.java#L24-L48)、[AgentDashboardResult.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/components/ai/dashboard/AgentDashboardResult.vue#L278-L282)、[AgentRunHistory.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/components/ai/AgentRunHistory.vue#L340-L356) | **极端兜底无缝呈现与非管理员去降级 UI**：<br>1. 当落入「整篇兜底」（模型商宕机/超时/欠费或 0 节过检）时，升级后的确定性自然语言合成器基于真实数据与预算输出自然流畅的完整中文报告；`biz_ai_agent_run` 照常如实落库 `status=DEGRADED`、`degraded=true` 与准确 `degraded_reason_code`，管理员诊断台原样可见；<br>2. `NonAdminNarrativeSanitizer` 彻底剥离所有 `[降级]...` / `模型服务调用失败，已切换降级汇总输出` 前缀行（不保留尴尬的 `"提示：..."` 首行）；<br>3. 前端 `AgentDashboardResult.vue`：仅当 `normalizedRole === 'ADMIN'` 时把 `isDegraded` 传给 `StatusBannerCard` 显示黄色降级提示条；非管理员角色（`STUDENT`/`COACH`/`SCHOOL`）始终获得干净无恐慌的完整看板与报告（`StatusBannerCard.vue` 自身保留 `:degraded` prop 供管理员与组件级测试使用）；<br>4. 前端 `AgentRunHistory.vue`：非管理员历史列表中 `DEGRADED` 统一展示为 `已完成`（`success` 样式），不再显示刺眼的 `"基础报告"` 标签；管理员列表保持 `已降级`（`warning` 样式）。 |

---

### 5.2 包 2：工作台左下角个人卡片查看/编辑资料与修改密码

**分支规划**：`feat/workspace-user-profile-and-password`

#### 5.2.1 界面交互草图（不改动侧边栏菜单与路由结构）

```text
侧边栏左下角 (.ws-aside-foot):
┌──────────────────────────────────────┐
│ [张] 张教练               [编辑图标] │  <- 可点击 button (折叠态仅头像可点击+Tooltip)
│      [教练]                          │
└──────────────────────────────────────┘
                 │ 点击打开 <UserProfileDialog> (shadcn-vue Dialog + Tabs)
                 ▼
┌──────────────────────────────────────────────────────────┐
│  个人资料与账号设置                                  [×] │
│  [ 基本资料 ]   [ 修改密码 ]                              │
├──────────────────────────────────────────────────────────┤
│  (头像) 张教练  [教练]   账号: coach01 · 注册于 2026-08   │
│                                                          │
│  ┌─ 基本信息 ─────────────────────────────────────────┐  │
│  │ 昵称 / 姓名 *  [ 张教练                          ] │  │
│  │ 手机号         [ 13800138000                     ] │  │
│  │ 邮箱           [ coach01@example.com             ] │  │
│  │ 头像地址       [ https://... (可选)              ] │  │
│  └────────────────────────────────────────────────────┘  │
│  ┌─ 教练专属信息 (按角色动态展示) ────────────────────┐  │
│  │ 所属驾校 (只读)  星辰驾校                           │  │
│  │ 教练证号        [ JZ-2026-0018                   ] │  │
│  │ 擅长科目/车型   [ C1 科目二/科目三               ] │  │
│  │ 个人带教简介    [ 8年教龄，耐心细致...            ] │  │
│  └────────────────────────────────────────────────────┘  │
│                                       [ 取消 ] [ 保存 ]  │
└──────────────────────────────────────────────────────────┘
```

#### 5.2.2 后端接口契约（`AuthController` + `AuthService` + `UserProfileCommandService`）

1. **`GET /api/auth/me`（加性扩展 `UserProfileVO`）**：
   - 保留既有全部 14 个字段不变；
   - 新增可选字段：`avatar`、`createTime`、`schoolName`、`coachName`、`enrollDate`、`idCardMasked`（如 `4201**********1234`，绝不返回完整身份证号）、`coachLicenseNo`、`coachSpecialty`、`coachIntro`、`schoolProfile`（仅 `SCHOOL` 角色非空：`{ name, shortName, city, licenseNo, address, contactName, contactPhone, contactEmail, workHours, priceC1, priceC2 }`）。
2. **`PUT /api/auth/me`（`@PreAuthorize("isAuthenticated()")`）**：
   - 采用严格 `JsonNode` 白名单校验（架构师裁决，沿用项目 `RoleAgentRequestParser` 防批量赋值安全标准）：
     - 若请求体包含系统保护字段（`id`/`username`/`roleCode`/`schoolId`/`status`/`tokenVersion`/`password`/`coachId`/`studentId`）或**非当前角色可写字段**（例如 `STUDENT` 传入 `priceC1` 或 `licenseNo`），一律显式拒绝并返回 **`400 Bad Request`**（提示 `"不允许修改系统字段或非当前角色字段: <field>"`），绝不静默放行；
     - 允许的白名单字段（均经长度与格式校验）：
     - 通用：`nickname`（必填，1–32 字）、`phone`（可选，允许空串清空；非空需匹配 `^1[3-9]\d{9}$`）、`email`（可选，标准邮箱格式，<=64 字）、`avatar`（可选，仅允许空串或 `http://` / `https://` / `/` 开头，<=255 字，防 `javascript:` XSS）。
     - `STUDENT` 专属：`idCardNo`（可选，传空/未传则保持原值；非空需匹配 18 位身份证正则 `^\d{17}[\dXx]$`）。
     - `COACH` 专属：`licenseNo`（<=64）、`specialty`（<=64）、`intro`（<=512）。
     - `SCHOOL` 专属：`shortName`（1–64）、`city`（<=64）、`address`（<=255）、`contactName`（<=64）、`contactPhone`（<=32）、`contactEmail`（<=128）、`workHours`（<=255）、`priceC1`（>=0，<=999999）、`priceC2`（>=0，<=999999）。
   - 缓存一致性：`COACH` 或 `SCHOOL` 修改档案时，同步驱逐 `SCHOOLS_PUBLIC_LIST`、`SCHOOLS_PUBLIC_RANKINGS`、`SCHOOLS_PUBLIC_DETAIL` 缓存。
   - 返回：`R<UserProfileVO>`（最新完整资料）。
3. **`PUT /api/auth/password`（`@PreAuthorize("isAuthenticated()")`）**：
   - 请求体 `ChangePasswordRequest`：`currentPassword`（必填）、`newPassword`（必填，6–64 位，不得与当前密码一致）。
   - 服务端逻辑（`@Transactional`）：
     1. 按 `SecurityUtils.requireUser().getId()` 加载 `SysUser`；
     2. 校验 `passwordEncoder.matches(req.currentPassword, user.getPassword())`，不通过抛 `BusinessException(400, "当前密码不正确")`；
     3. 校验 `!passwordEncoder.matches(req.newPassword, user.getPassword())`，相同抛 `BusinessException(400, "新密码不能与当前密码相同")`；
     4. 写入 `passwordEncoder.encode(req.newPassword)`，并将 `token_version = (user.getTokenVersion() == null ? 0 : user.getTokenVersion()) + 1`；
     5. 调用 `authService.refreshLogin(user.getId())` 签发携带新 `tv` 的 `LoginResponse(token, user)` 返回前端。
   - 前端收到后执行 `store.setAuth(resp.token, resp.user)`，当前设备无缝保持登录，其他旧设备 Token 在下次请求立即被 `JwtAuthFilter` 拦截失效。

#### 5.2.3 前端改动清单
- `vue/src/api/auth.js`：新增 `updateMyProfile(data)`（`PUT /auth/me`）与 `changeMyPassword(data)`（`PUT /auth/password`）。
- `vue/src/stores/user.js`：新增 `setUser(profile)` 便于更新资料后原地同步，无需重拉 Token。
- `vue/src/components/workspace/UserProfileDialog.vue`：新建双 Tab 弹窗组件（完整表单校验、角色分区、身份证脱敏展示+按需重填、改密可见性切换与提交态锁）。
- `vue/src/layout/MainLayout.vue`：将左下角 `.ws-user-card` 升级为可点击按钮（支持 `<AvatarImage>` 头像展示 + `<AvatarFallback>` 兜底），挂载 `<UserProfileDialog>`；保留 `.nick` 顶栏文案与 `appChildRoutes` 4 组菜单零改动。

---

### 5.3 包 3：真实考试扩展 + 站内实时提醒中心 + 教练端 Agent v2

**分支规划**：`feat/alerts-and-coach-agent-v2`

#### 5.3.1 加性数据库迁移（`V20261220` + `R20261220`）

文件：`database/migrations/V20261220__exam_result_and_alert_notifications.sql`（以及 `R20261220__exam_result_and_alert_notifications.sql`）：

1. **扩展 `biz_exam_registration`**（仅加性列与索引）：
   ```sql
   ALTER TABLE `biz_exam_registration`
     ADD COLUMN `exam_score` INT NULL COMMENT '真实考试成绩(0-100)' AFTER `status`,
     ADD INDEX `idx_exam_reg_school_student_subj` (`school_id`, `student_id`, `exam_subject`, `status`);
   ```
   - `ExamRegistrationCommandService` 状态机与分科成绩校验（架构师裁决，严格对齐国内驾考 162 号令及格线）：
     - `EXAM_STATUS_SET = Set.of("SUBMITTED", "APPROVED", "REJECTED", "PASSED", "FAILED")`，允许 `APPROVED -> PASSED | FAILED`；
     - 接口 `PUT /api/exam-registrations/{id}/status?status=...&examScore=...`（`examScore` 可选，向后兼容不传分数）；
     - 若传入 `examScore`，服务端强校验 `0..100` 且按科目校验及格线（**科目二 `SUBJECT2` 及格线 `80` 分**，**科目一/三/四及格线 `90` 分**）：标记 `PASSED` 时分数低于及格线返回 `400`，标记 `FAILED` 时分数高于等于及格线返回 `400`。
   - `ExamRegistration.vue` 在 `APPROVED` 行操作区新增「**考试未通过**」按钮（并支持点击「考试通过 / 未通过」时轻量输入可选成绩），`labelMaps.js` 的 `STATUS_LABELS` 保持 `REJECTED: '已拒绝'` 并新增 `FAILED: '考试未通过'`。
   - **`REJECTED` 与 `FAILED` 兼容边界（架构师裁决，零破坏冻结 `golden/v1`）**：
     - 保留 `AggregateLabelCatalog` 与 `labelMaps.js` 中 v1/管理员旧聚合通道对 `exam_status=REJECTED` 的既有标签映射不变（保护冻结 `golden/v1/seed.sql` 与 `RoleAgentResultAssemblerTest` 零改动全绿）；
     - 业务列表（`ExamRegistration.vue`）、教练/驾校实时监测引擎、`StudentProgressContextTool` 以及教练/驾校 Agent v2 看板与事实层严格区分 `REJECTED`（报考审核驳回，绝不计入实考次数或挂科次数）与 `FAILED`（真实考试未通过/挂科），v2 看板直接展示独立指标名「实考未通过」，不复用旧 `exam_status` 聚合桶。
   - **同科真实考试次数口径（唯一权威定义）**：针对单个 `(student_id, exam_subject)`，统计 `biz_exam_registration` 中 `status IN ('APPROVED', 'PASSED', 'FAILED')` 的记录总条数作为 `realExamAttempts`，其中 `status = 'FAILED'` 的条数作为 `realExamFailCount`，`status = 'PASSED'` 的条数作为 `realExamPassCount`。

2. **新建 `biz_alert_notification`（站内实时预警与提醒表）**：
   ```sql
   CREATE TABLE IF NOT EXISTS `biz_alert_notification` (
     `id` BIGINT NOT NULL AUTO_INCREMENT,
     `school_id` BIGINT NULL COMMENT '所属驾校ID',
     `recipient_user_id` BIGINT NOT NULL COMMENT '接收人sys_user.id',
     `recipient_role` VARCHAR(32) NOT NULL COMMENT 'SCHOOL/COACH/STUDENT',
     `sender_user_id` BIGINT NULL COMMENT '发送人sys_user.id(NULL表示系统预警)',
     `sender_role` VARCHAR(32) NOT NULL COMMENT 'SYSTEM/SCHOOL/COACH',
     `alert_type` VARCHAR(32) NOT NULL COMMENT 'MONITOR_ALERT/ACTION_REMINDER',
     `rule_code` VARCHAR(64) NOT NULL COMMENT '规则编码或MANUAL_REMINDER',
     `severity` VARCHAR(16) NOT NULL COMMENT 'HIGH/MEDIUM/INFO',
     `target_type` VARCHAR(16) NULL COMMENT 'COACH/STUDENT',
     `target_id` BIGINT NULL COMMENT 'sys_coach.id或sys_student.id',
     `target_name` VARCHAR(64) NULL COMMENT '对象脱敏显示名',
     `title` VARCHAR(128) NOT NULL,
     `content` VARCHAR(512) NOT NULL,
     `action_path` VARCHAR(128) NULL COMMENT '白名单前端跳转路径',
     `dedup_key` VARCHAR(128) NULL COMMENT '冷却去重键',
     `status` VARCHAR(16) NOT NULL DEFAULT 'UNREAD' COMMENT 'UNREAD/READ/HANDLED',
     `create_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
     `read_time` DATETIME NULL DEFAULT NULL,
     PRIMARY KEY (`id`),
     INDEX `idx_alert_recipient_status_time` (`recipient_user_id`, `status`, `create_time` DESC),
     INDEX `idx_alert_dedup_time` (`dedup_key`, `create_time` DESC),
     INDEX `idx_alert_school_time` (`school_id`, `create_time` DESC)
   ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='站内实时预警与督促提醒';
   ```

3. **新建 `sys_alert_preference`（方案 A 自动直发与冷却偏好表）**：
   ```sql
   CREATE TABLE IF NOT EXISTS `sys_alert_preference` (
     `user_id` BIGINT NOT NULL COMMENT '驾校或教练的sys_user.id',
     `role_code` VARCHAR(32) NOT NULL COMMENT 'SCHOOL/COACH',
     `auto_forward_enabled` TINYINT NOT NULL DEFAULT 0 COMMENT '高危预警是否同步自动直发提醒给对方(0否 1是)',
     `cooldown_hours` INT NOT NULL DEFAULT 24 COMMENT '同规则同对象冷却小时数(1-168)',
     `update_time` DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
     PRIMARY KEY (`user_id`)
   ) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='实时提醒偏好设置';
   ```

#### 5.3.2 站内实时提醒中心架构（方案 A 混合双轨）

1. **实时触发链路（0 LLM，事务提交后异步执行）**：
   - 新增领域事件：`MockExamSubmittedEvent`、`ExamResultRecordedEvent`、`CoachReviewSubmittedEvent`、`StudentCoachAssignedEvent`。
   - 监听器使用独立有界单/双线程执行器 `alert-monitor-*`（`core=1, max=2, queue=128, DiscardOldestPolicy`），异常全捕获记日志，绝不影响主业务。
   - 定时巡检 `AlertScheduledMonitor`：默认每 6 小时扫描时间流逝类异常（停滞学员、生源不足教练、长期无签到教练），由配置 `app.alerts.scheduled-scan-enabled` 控制（生产默认 `true`，测试默认 `false`）。
   - **去重冷却**：查询 `dedup_key`（如 `STUDENT_MOCK_LOW:student=12`）在 `now - cooldown_hours` 内是否存在记录；已存在则跳过。
   - **双轨触达**：
     - 轨道 1（默认始终执行）：写入 `alert_type = MONITOR_ALERT` 给对应教练/驾校账号，并通过 `AlertSseHub` 实时推送 `alert.new` 到其工作台顶栏铃铛；
     - 轨道 2（人工一键或偏好开启）：
       - 人工：驾校/教练在预警抽屉或 Agent 看板高亮卡点击「一键发送提醒」，调用 `POST /api/alerts/remind`，服务端校验权限与组织/师徒归属后，写入 `alert_type = ACTION_REMINDER` 给目标教练/学员，并经 `AlertSseHub` 实时送达对方顶栏铃铛，同时把来源预警标记为 `HANDLED`；
       - 自动直发：若该驾校/教练在 `sys_alert_preference` 开启了 `auto_forward_enabled = 1` 且本次预警为 `severity = HIGH`，系统同步按独立 `dedup_key` 自动发一条大白话 `ACTION_REMINDER` 给目标对象。
2. **`AlertSseHub`（低内存有界 SSE 中心）**：
   - 全局连接 `<= 128`，单用户 `<= 2`，单条守护心跳线程每 25s 发送心跳，超时 `300_000ms`；
   - 前端 `useAlertCenter.js` 组合式函数：登录后建立 `GET /api/alerts/stream` SSE 订阅，收到 `alert.new` 即时更新未读角标并弹出轻量 Toast 提示；断线后指数退避重连，失败时优雅降级为 30 秒轮询 `GET /api/alerts/unread-count`。
3. **提醒中心 API（`AlertNotificationController`）**：
   - `GET /api/alerts?status=UNREAD|ALL&alertType=&current=1&size=20`（仅本人）
   - `GET /api/alerts/unread-count`（返回 `{ unreadCount, highUnreadCount }`）
   - `GET /api/alerts/stream`（`text/event-stream`，仅本人）
   - `PUT /api/alerts/{id}/read` & `PUT /api/alerts/read-all`（仅本人）
   - `POST /api/alerts/remind`（仅 `SCHOOL`/`COACH`）：请求体 `{ targetType, targetId, ruleCode, title, content, sourceAlertId? }`；严格校验归属（`SCHOOL` → 目标 `sys_coach.school_id == su.schoolId`；`COACH` → 目标 `sys_student.coach_id == myCoach.id && sys_student.school_id == myCoach.schoolId`）；同一发送者对同一对象 10 分钟内最多手动发送 1 条同类提醒防刷屏；正文经 `RoleAgentSensitiveDataPolicy.redactModelText` 脱敏。
   - `GET /api/alerts/preferences` & `PUT /api/alerts/preferences`（仅 `SCHOOL`/`COACH`）。

#### 5.3.3 教练端 Agent v2（`COACH_TEACHING`）

1. **版本开关、3 种 `analysisType` 路由与时间窗口口径（架构师裁决）**：
   - `AiAgentProperties.Graph` 新增 `coachReportVersion`（Java POJO 默认 `"v1"`，确保 `golden/v1` 零改动；`application.yml` 默认 `${AI_AGENT_COACH_REPORT_VERSION:v2}`）。
   - **全量路由统一**：开启 `v2` 时，教练端全部 3 个任务类型（`STUDENT_RISK_REVIEW`、`TEACHING_PLAN`、`EXAM_READINESS`，含各页面 `<RoleAgentShortcut>` 快捷入口）**均路由至 v2 全量取证 + v2 看板（含 `remindTarget` 提醒按钮）+ v2 四节报告**；`analysisType` 仅作为分析侧重与排序权重（`EXAM_READINESS` 置顶临考/复考风险并保持条件 RAG 开启；`TEACHING_PLAN` 侧重实操排课与停滞学员恢复），不再让快捷入口退回旧 v1 页面。
   - **双层时间口径（与实时预警中心 100% 一致）**：
     - **固有/全周期事实（不受 `periodDays` 截断）**：`learningStage`、按科目累计 `realExamAttempts`/`realExamFailCount`（直至该科 `PASSED`）、距最近活动天数 `daysSinceLastActivity`（固定对照 14 天/30 天阈值）、7 天内待考记录与未来预约数——保证 Agent 看板与顶栏实时预警铃铛的“实考复考 / 临考高危 / 进度停滞”名单严格一致；
     - **窗口绩效事实（受 `periodDays` 控制）**：模拟考试统计与错题统计按用户所选 `periodDays`（UI 默认 `365` 天，保留现有周期选择器）查询，实时事件监测引擎默认采用 `90` 天近期窗口判定模考未达标。
2. **全量实时学员取证（`COACH_STUDENT_DETAIL_FACTS`）**：
   - 严格按服务端 `AgentScope(schoolId, coachId)` 查询本人名下全部在册学员（上限 100 人，零客户端参数）：
     - 基础与阶段：`learningStage`（1–5）、`enrollDate`；
     - **分科目模拟考统计（架构师裁决：按 `subject=1` 与 `subject=4` 分开聚合，绝不混池）**：分别记录科目一与科目四的 `attempts`、`averageScore`、`latestScore`、`passRate`、`wrongQuestionCount`、`stubbornWrongCount`、`lastMockAt`——防止历史科目一高分掩盖科目四不及格！
     - **真实考试记录（按科目明细 + 汇总）**：各科 `realExamAttempts`（非 `REJECTED`）、`realExamFailCount`、`realExamPassCount`、当前最高复考科目及次数、最近一次真实考试科目/状态/日期/分数、即将到来的待考日期（`APPROVED`/`SUBMITTED` 且 `exam_date >= today`）；
     - 实操训练：按科目（`SUBJECT2`/`SUBJECT3`）及合计统计近 14 天/窗口内 `trainingCount`、`trainingHours`、`averageTrainingScore`、`lastTrainingDate`、`upcomingAppointmentCount`、`daysSinceLastActivity`。
3. **确定性监测引擎（`CoachStudentMonitorEngine` — 复用在实时事件预警与 Agent v2 看板两处，按阶段/报考科目精准匹配）**：

   | 规则编码 | 严重级别 | 默认判定条件（100% 确定性） | 自动生成的提醒草稿要点 |
   | :--- | :---: | :--- | :--- |
   | `STUDENT_EXAM_REPEAT_FAIL` | `HIGH` | 同一科目真实考试次数 `>= 3` 次或实考 `FAILED >= 2` 次（且该科尚未 `PASSED`） | 指出科目与复考次数，建议暂停盲考、回炉专项复练并与教练一对一复盘 |
   | `STUDENT_PRE_EXAM_RISK` | `HIGH` | 有 7 天内已审核/已提交待考记录：若待考 `SUBJECT1`/`SUBJECT4` 则校验**对应科目**模考均分 `< 85` 或最近分 `< 90`；若待考 `SUBJECT2`/`SUBJECT3` 则校验**对应科目**近 14 天培训次数为 `0` | 提示临近考期与对应科目具体短板，建议立即强化模拟或预约实操加固 |
   | `STUDENT_MOCK_LOW` | `HIGH` / `MEDIUM` | 仅对当前阶段对应理论科目评估（`learningStage=1` 仅查**科目一**，`learningStage=4` 仅查**科目四**；阶段 2/3/5 不触发）：对应科目模考均分 `< 70` 或最近分 `< 60`（`HIGH`）；或均分 `< 85` / 最近分 `< 90`（`MEDIUM`） | 标明具体科目与近期模拟均分/最近分、错题数，建议先清错题再模拟 |
   | `STUDENT_REAL_EXAM_FAIL_ONCE` | `MEDIUM` | 近期存在 1 次 `FAILED` 真实考试且该科尚未补考通过 | 鼓励心态并指出失利科目，建议复盘薄弱点后再约考 |
   | `STUDENT_STAGE_STALLED` | `HIGH` / `MEDIUM` | 处于阶段 1–4，超过 30 天（`HIGH`）或 14 天（`MEDIUM`）无任何模考/预约/培训记录 | 提醒长时间未练车/刷题，建议尽快预约恢复进度 |

4. **教练端 v2 双层输出契约**：
   - **首屏看板（`BusinessDashboardAssembler.assembleCoachV2`）**：
     - `StatusBadge`：通俗状态标签（如 `3 名学员需尽快提醒` / `部分学员需加强跟进` / `带教整体达标`）+ 大白话总结。
     - `RiskSegmentBar`（首位）：`名下学员达标分布`（高危待提醒 / 需留意 / 进展良好）。
     - `MetricCardStrip`（5 张）：`名下学员` / `待提醒学员` / `模考未达标` / `实考复考受阻` / `长期停滞`。
     - `SimpleBarChart`（2 图）：`学员当前训练阶段分布`（科一~结业） + `高频错题与复考重点学员`。
     - `HighlightItem`（最多 8 张，按 `HIGH -> MEDIUM -> LOW` 排）：每张卡片清晰展示学员名、阶段、模考分、真实考试次数/结果、命中的预警原因，并挂接：
       - `remindTarget`（`targetType="STUDENT"`, `targetId`, `targetName`, `ruleCode`, `defaultTitle`, `defaultContent`）→ 前端渲染「**发送提醒**」按钮；
       - `actionRoute`（白名单只读跳转，如 `/app/exam-reg?keyword=...` 或 `/app/my-students`）。
     - `quickActions`：`我的学员`（`/app/my-students`）、`考场报考`（`/app/exam-reg`）、`考试记录`（`/app/mock-records`）。
   - **折叠完整报告（`coach_teaching_graph` v2 闭集 4 节，由 `CoachAuthorPromptV2` 托管，不改冻结的 `agent-graphs.yml`）**：
     1. `roster_overview` → `## 名下学员整体画像`
     2. `unqualified_students` → `## 不合格与高风险学员诊断`
     3. `targeted_guidance` → `## 理论与实操分类带教方案`
     4. `next_actions` → `## 下一步跟进与提醒计划`

---

### 5.4 包 4：驾校端 Agent v2（教练多维监测与实时督促）

**分支规划**：`feat/school-agent-v2-coach-monitoring`

#### 5.4.1 全量实时教练与学员取证（`SCHOOL_COACH_QUALITY_FACTS`）
- **版本开关、3 种 `analysisType` 路由与时间窗口口径（架构师裁决）**：
  - `AiAgentProperties.Graph` 新增 `schoolReportVersion`（Java POJO 默认 `"v1"` 保护 `golden/v1`；`application.yml` 默认 `${AI_AGENT_SCHOOL_REPORT_VERSION:v2}`）。
  - 开启 `v2` 时，驾校端全部 3 个任务类型（`OPERATIONS_PULSE`、`COACH_LOAD_REVIEW`、`STUDENT_PROGRESS_RISK`）均路由至统一的 v2 全量监测采集 + v2 看板（含 `remindTarget` 提醒教练按钮）+ v2 四节报告；`analysisType` 仅决定看板高亮排序与提示词分析侧重（`COACH_LOAD_REVIEW` 优先置顶生源不足/过载教练；`STUDENT_PROGRESS_RISK` 优先置顶旗下学员复考/停滞教练）。
  - **双层时间口径**：教练在训学员数、停滞学员数（固定 14 天）、近 14 天带教活跃度与学员按科目累计复考/挂科人数为固有/固定口径（与顶栏实时预警 100% 一致）；评价历史与理论模拟考绩效按用户所选 `periodDays`（UI 默认 `365` 天，实时监测默认 `365` 天且重点关注近 `30`/`90` 天星级）聚合。
- 修复 `OPERATIONS_PULSE` 补全 `SCHOOL_COACH_LOAD` 采集；在 v2 通道下并发（`<= 2`）读取本校全部教练与学员多维事实（严格绑定 `SecurityUser.schoolId`）：
  1. **学员评价反馈**：每位教练的 `reviewCount`、`averageCoachStars`、`recentAverageCoachStars`、`lowStarReviewCount`（`coach_stars <= 3`）、`recentLowStarSnippets`（最多 3 条近期低星文字评价，经脱敏且截断 <=60 字、不含学员个人信息）；
  2. **学员数量与进度**：每位教练的 `totalStudentCount`、`activeStudentCount`（阶段 1–4）、`graduatedStudentCount`（阶段 5）、`stalledStudentCount`（阶段 1–4 且 >14 天无活动）、近 14 天 `recentTrainingCount` 与 `recentTrainingHours`、`upcomingAppointmentCount`；
  3. **名下学员真实考试与理论通过情况**：每位教练旗下「同一科目真实考试次数 `>= 3` 次或挂科 `>= 2` 次」的学员人数 `repeatExamStudentCount` 及涉及科目摘要（如 `科目二 2 人、科目一 1 人`）、名下学员实考总通过率 `realExamPassRate`、理论模考均分 `theoryAverageScore` 与通过率 `theoryPassRate`。

#### 5.4.2 确定性教练监测引擎（`SchoolCoachMonitorEngine` — 实时预警 + Agent v2 共用）

| 规则编码 | 严重级别 | 默认判定条件（100% 确定性） | 自动生成的提醒草稿要点 |
| :--- | :---: | :--- | :--- |
| `COACH_LOW_RATING` | `HIGH` / `MEDIUM` | 教练均星 `< 3.5` 或低星差评（`<=3` 星）`>= 2` 条（`HIGH`）；或均星 `< 4.0` 或低星差评 `== 1` 条（`MEDIUM`） | 客观列出近期星级与差评反馈方向，提醒改进教学沟通与服务质量 |
| `COACH_STUDENT_REPEAT_EXAM` | `HIGH` / `MEDIUM` | 名下有 `>= 2` 名学员同一科目实考 `>= 3` 次或挂科 `>= 2` 次（`HIGH`）；有 `1` 名此类学员（`MEDIUM`） | 指出多名学员集中复考的科目，提醒优化该科目教学方法并重点辅导复考学员 |
| `COACH_LOW_STUDENTS` | `HIGH` / `MEDIUM` | 在训学员数 `== 0`（`HIGH` 闲置）；或在训学员数 `1..2` 人（`MEDIUM` 生源不足） | 提醒当前在训学员偏少，建议配合招生跟进并保持积极接训状态 |
| `COACH_OVERLOAD` | `HIGH` / `MEDIUM` | 在训学员数 `>= 18` 人（`HIGH`）或 `>= 12` 人（`MEDIUM`） | 提醒带教负荷偏高，注意保证每位学员训练频次与教学质量 |
| `COACH_INACTIVE_TRAINING` | `MEDIUM` | 在训学员数 `> 0` 且近 14 天培训签到记录为 `0` | 提醒近期无实操培训签到记录，请及时排课并做好签到登记 |
| `COACH_STALLED_STUDENTS` | `MEDIUM` | 名下停滞学员（>14 天无活动）`>= 3` 人且占在训人数 `>= 40%` | 提醒名下多名学员学车进度停滞，建议逐一联系恢复训练 |

#### 5.4.3 驾校端 v2 双层输出契约

- **首屏看板（`BusinessDashboardAssembler.assembleSchoolV2`）**：
  - `StatusBadge`：如 `2 名教练触发教学预警` / `部分教练指标待关注` / `全校带教与运营平稳`。
  - `MetricCardStrip`（5 张）：`在职教练` / `异常预警教练` / `全校教练均星` / `同科复考学员` / `在训学员总数`。
  - `ChartSeries`（3 张纯 SVG 图表）：
    1. `risk-segment`：`教练综合达标分布`（不合格预警 / 需留意 / 达标良好）
    2. `horizontal-bar`：`教练在训学员数量分布`（不足标橙、过载标红、适中标蓝）
    3. `horizontal-bar`：`教练学员评价星级排行`（1–5 星）
  - `HighlightItem`（不合格/预警教练卡片，最多 8 张）：展示教练姓名、异常标签、核心指标（均星/差评摘要/在训人数/同科复考人数），并挂接：
    - `remindTarget`（`targetType="COACH"`, `targetId`, `targetName`, `ruleCode`, `defaultTitle`, `defaultContent`）→ 前端渲染「**提醒教练整改**」按钮；
    - `actionRoute`（白名单只读跳转 `/app/exam-reg` / `/app/trainings` / `/app/users`）。
  - `quickActions`：`考场报考`（`/app/exam-reg`）、`培训签到`（`/app/trainings`）、`账号与教练管理`（`/app/users`）。
- **折叠完整报告（`school_operation_graph` v2 闭集 4 节，由 `SchoolAuthorPromptV2` 托管）**：
  1. `school_overview` → `## 本校运营与教学总览`
  2. `unqualified_coaches` → `## 预警教练多维诊断`
  3. `student_progress_and_exams` → `## 学员进度与同科复考分析`
  4. `governance_actions` → `## 近期督导与整改行动`

#### 5.4.4 看板高亮卡与顶栏提醒草图

```text
工作台顶栏右侧:
[🔔 3] [🌙] [门户首页] | 张校长（驾校） | [退出]
  └─ 点击打开右侧 <AlertCenterDrawer>：未读预警 / 收到提醒 / [开关] 高危自动直发

驾校端 / 教练端 Agent 看板高亮卡 (<HighlightActionList>):
┌──────────────────────────────────────────────────────────┐
│ 王教练                                    [重点预警]     │
│ 评价 3.2★（2条差评）· 在训 2 人 · 2 名学员科二考试 ≥3 次 │
│ 建议：建议针对科目二复考问题与学员沟通方式开展定向督导   │
│                                [前往报考] [提醒教练整改] │
└──────────────────────────────────────────────────────────┘
  └─ 点击 [提醒教练整改] -> 弹出轻量确认框(可微调300字内大白话文案) -> POST /api/alerts/remind -> 对方顶栏🔔实时收到！
```

---

## 6. 兼容性、回滚与可观测性设计

1. **版本灰度与一键回退**：
   - `AI_AGENT_STUDENT_REPORT_VERSION=v1`、`AI_AGENT_COACH_REPORT_VERSION=v1`、`AI_AGENT_SCHOOL_REPORT_VERSION=v1` 均可秒级独立回退至 v1 契约，且 Java POJO 安全默认均为 `"v1"`，保证冻结 `golden/v1`（104/104）与所有既有单测零回归。
2. **历史数据兼容**：
   - 既有历史运行记录在 `AgentRunHistory`、`AgentRunQueryService`、`dashboardFallback.js` 中 100% 兼容可读；`remindTarget` 为加性可选字段（旧历史行为 `null` 时自动隐藏提醒按钮）。
3. **数据库双脚本演练**：
   - `V20261220` 与 `R20261220` 在真实 MySQL 8 隔离临时库验证 `migrate -> validate -> rollback -> re-migrate` 全链零漂移。
4. **安全与白名单同步**：
   - `BusinessDashboardView.ALLOWED_ACTION_PATHS` 与 `dashboardFallback.js` 同步扩展为 10 条只读路径（新增 `/app/my-students`、`/app/trainings`、`/app/users`、`/app/enrollments`、`/app/dashboard`）及 5 个查询参数（`subject`、`chapter`、`mode`、`status`、`keyword`）。
   - `BusinessDashboardView.RemindTarget` 仅在 `COACH` / `SCHOOL` 看板生成，`targetType` 严格限定 `STUDENT` / `COACH`，且发送接口服务端强制二次鉴权校验归属关系。

---

## 7. 验证与验收标准（TDD 门禁）

| 验收编号 | 所属包 | 验证项 | 验收标准 |
| :--- | :---: | :--- | :--- |
| **AC-ZD-01** | 包 1 | 误杀规则修复与防幻觉保持 | 含“正常复习节奏”“已完成5次模拟”“距90分及格线”“薄弱章节共3个”“适合学员备考”“扣6分（RAG）”与用户自填 `goal` 数字的报告 100% 通过校验；伪造分数/错题数/配对篡改仍被严格拦截 |
| **AC-ZD-02** | 包 1 | 章节级定点修复与 RAG 解耦 | 单节违规时仅修/补该单节，保留其余 LLM 章节且 `degraded=false`；Milvus 不可用时不触发学生端全局降级；`RAG_UNAVAILABLE` 在前后端均有中文标签 |
| **AC-ZD-03** | 包 1 | 非管理员零降级恐慌 UI + 管理员遥测保留 | 外部模型真宕机时，非管理员页面获得自然完整中文报告且无 `[降级]`/黄色警告条/`基础报告`标签；`biz_ai_agent_run` 与管理员诊断台仍准确记录 `DEGRADED` 与原因码；`-Xmx448m` `golden/v1` 104/104 全绿 |
| **AC-PF-01** | 包 2 | 四角色个人资料查看与编辑 | `GET /api/auth/me` 返回脱敏身份证与各角色档案；`PUT /api/auth/me` 按角色白名单更新并拒绝越权字段；缓存驱逐正常；左下角卡片点击打开弹窗并实时刷新侧边栏与顶栏展示；`MainLayout.test.js` 全绿 |
| **AC-PF-02** | 包 2 | 修改密码与旧 Token 吊销 | 错误旧密码返回 `400`；新旧密码相同返回 `400`；修改成功后 `sys_user.token_version` 递增、旧 JWT 立即 401 失效、当前端拿到新 Token 无缝在线 |
| **AC-AL-01** | 包 3 | 数据库迁移与实考 `FAILED` 闭环 | MySQL 8 临时库验证 `V20261220` + `R20261220` 正反向零漂移；`/app/exam-reg` 支持标记 `PASSED`/`FAILED` 及可选分数（科目二及格线 `80` 分、科一/三/四 `90` 分，矛盾分数返回 `400`）；`FAILED` 不推进 `learning_stage` 且触发实时事件；冻结 `golden/v1` 零改动 |
| **AC-AL-02** | 包 3 | 方案 A 实时预警与一键提醒闭环 | 模考低分/实考失败/低星评价提交后，异步生成带冷却去重的 `MONITOR_ALERT` 并经 `AlertSseHub` 推至顶栏铃铛；`POST /api/alerts/remind` 严防跨校/跨教练越权，成功发送 `ACTION_REMINDER` 给对方并标来源为 `HANDLED`；开启 `auto_forward_enabled` 后高危规则自动直发 |
| **AC-CO-01** | 包 3 | 教练端 Agent v2 全景取证与输出 | 并发取证 `<= 2`，准确读取模考成绩、实考记录与同科次数、当前阶段与实操学时；`CoachStudentMonitorEngine` 精准命中 5 类规则；看板 5 卡 + 风险条 + 2 图 + 带「发送提醒」高亮卡 + 4 节报告完整落地；`v1` 开关回退正常 |
| **AC-SC-01** | 包 4 | 驾校端 Agent v2 教练监测与输出 | 并发取证 `<= 2`，修复 `OPERATIONS_PULSE` 负载采集，准确读取教练评价星级/差评摘要、在训学员数、学员进度与名下多名学员同科复考统计；`SchoolCoachMonitorEngine` 精准命中 6 类规则；看板 5 卡 + 3 图 + 带「提醒教练整改」高亮卡 + 4 节报告完整落地；`v1` 开关回退正常 |
| **AC-REG-01** | 全部 | 全量回归门禁 | 每个包合并前后端 `mvn test` + `mvn package`、前端 `vitest` + `npm run build`、MySQL 8 Flyway 全链校验全绿，无新增重型 npm 依赖 |

---

## 8. 留给实现者自行决定的细节（Left to the Builder）

以下实现细节不影响核心契约与安全边界，由实现者在编码阶段按项目现有规范直接落地：
- 监测规则默认阈值（如 `lowStudentThreshold=3`、`overloadThreshold=12/18`、`repeatExamThreshold=3`、`stalledDays=14/30`）抽离至 `@ConfigurationProperties(prefix = "app.alerts.thresholds")` 以便测试与后续调优；
- `UserProfileDialog.vue` 与 `AlertCenterDrawer.vue` 的具体响应式断点、表单网格间距与暗色模式 `--ws-*` 配色细节；
- `CoachStudentMonitorEngine` / `SchoolCoachMonitorEngine` 的子模块包路径（建议 `com.jiakao.ydt.agent.coach`、`com.jiakao.ydt.agent.school`、`com.jiakao.ydt.alert`）；
- `RemindDialog`（点击高亮卡「发送提醒」弹出的微调确认弹窗）复用 `Dialog` 组件的文案排版与 10 分钟防抖提示交互；
- 单元测试与集成测试类的拆分命名粒度。

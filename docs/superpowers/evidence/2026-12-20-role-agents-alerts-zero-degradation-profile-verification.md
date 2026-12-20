# 驾校端/教练端 Agent v2、站内实时提醒中心、全角色零降级体验治理与个人资料编辑验收证据报告

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-20 |
| 对应设计规格 | `docs/superpowers/specs/2026-12-20-role-agents-alerts-zero-degradation-profile-design.md`（合并提交 `21ac06d`） |
| 对应实施计划 | 包 1：`docs/superpowers/plans/2026-12-20-package1-zero-degradation.md`<br>包 2：`docs/superpowers/plans/2026-12-20-package2-user-profile-password.md`<br>包 3：`docs/superpowers/plans/2026-12-20-package3-alerts-and-coach-v2.md`<br>包 4：`docs/superpowers/plans/2026-12-20-package4-school-agent-v2.md` |
| 独立分支与合并提交链 | 设计文档：`docs/role-agents-alerts-zero-degradation-profile-design` → `21ac06d`<br>包 1：`fix/agent-zero-degradation-experience` → `f24245a`（`fc188c2`/`88d427b`/`3775f51`/`3d5ae9b`）<br>包 2：`feat/workspace-user-profile-and-password` → `2de4b26`（`284faa4`）<br>包 3：`feat/alerts-and-coach-agent-v2` → `bd06490`（`cd72f68`）<br>包 4：`feat/school-agent-v2-coach-monitoring` → `ed5ddbb`（`d9f355b`） |
| 累计代码变更规模 | 基于 `4ebce3e`（`post-student-agent-v2` 后置修复）至 `ed5ddbb`：共 **103 个文件变更，+11826 / -138 行** |
| 数据库迁移 | 新增 1 份加性迁移 `database/migrations/V20261220__exam_result_and_alert_notifications.sql` 与配对回滚脚本 `R20261220__exam_result_and_alert_notifications.sql`（全量 Flyway 迁移链由 13 份扩展至 **14 份**，MySQL 8 隔离库正反向演练零漂移） |
| 灰度/回退开关与锚点 | `AI_AGENT_STUDENT_REPORT_VERSION=v1`、`AI_AGENT_COACH_REPORT_VERSION=v1`、`AI_AGENT_SCHOOL_REPORT_VERSION=v1`（Java POJO 均安全默认 `v1`，生产配置默认 `v2`）；`APP_ALERTS_ENABLED=false`、`APP_ALERTS_SCHEDULED_SCAN_ENABLED=false`；Git 回滚锚点标签 `post-role-agents-alerts-v2` |
| **最终验收结论** | **PASS（`AC-ZD-01`–`AC-ZD-03`、`AC-PF-01`–`AC-PF-02`、`AC-AL-01`–`AC-AL-02`、`AC-CO-01`、`AC-SC-01`、`AC-REG-01` 全 10 项验收通过；后端 1485 tests 全绿；前端 80 文件 / 1065 tests + Vite 生产构建全绿；`-Xmx448m` 冻结黄金集 `v1` 双编排 104/104 全绿且零 OOM；MySQL 8.0.46 Flyway 14 版本全链 9/9 零漂移；JAR 打包通过；冻结资产零改动、零新增重型前端依赖）** |

> 说明：本报告中 Maven 命令按 `docs/refactor-specs/README.md` 通用字面格式书写；本机执行严格遵循 README §七的本地 Maven settings 约定，未将该本地配置写入任何源码、脚本或 CI 文件。

---

## 1. 验收标准矩阵（`AC-ZD-01` – `AC-REG-01`）

| 验收编号 | 所属包 | 验收目标与交付摘要 | 核心实现与测试证据 | 结论 |
|---|---|---|---|---|
| `AC-ZD-01` | 包 1 | 根治 8 类叙事与数字门禁误杀（日常汉语状态词、RAG 同段数字、常识结构与短日期、考纲常识数 `90/95/100/50/45/2`、用户自填 `goal` 数字、档案门牌噪音、业务词组误判未知人名、`FactPairRule` 泛型章节计数与计划干扰词），同时保持伪造分数/错题数/键值错配严格拦截。 | `StatusClaimRule.java`、`DeliveryFacts.java`、`NumberConsistencyRule.java`、`FactPairRule.java`、`ToolResultProjector.java`、`ZeroDegradationRulesTest.java`、`RoleAgentNarrativeVerifierTest.java` | **PASS** |
| `AC-ZD-02` | 包 1 | 升级平衡花括号 JSON 提取与末节中文句末标点自动补齐；落地 `StructuredAuthorRenderer.renderAndVerifyPerSection` 章节级定点修复与非管理员少数节确定性补丁三档判据（`ADMIN` 严格不隐藏）；学员端可选 RAG 不可用彻底与全局 `degraded` 解耦；前后端补齐全部降级原因码中文标签。 | `StructuredAuthorRenderer.java`、`ChapterSanitizer.java`、`L2GraphExecutionPipeline.java`、`DegradedReasonCodeMapper.java`、`labelMaps.js`、`ZeroDegradationPipelineTest.java`、`L2GraphExecutionPipelineTest.java` | **PASS** |
| `AC-ZD-03` | 包 1 | 外部模型真故障触发整篇兜底时，非管理员角色获得无 `[降级]` 前缀、无黄色恐慌条、历史列表无「基础报告」标签的高质量确定性中文看板与报告；`biz_ai_agent_run` 与管理员诊断台原样保留真实 `DEGRADED` 状态与原因码；`-Xmx448m` 冻结黄金集 `v1` 104/104 全绿。 | `NonAdminNarrativeSanitizer.java`、`AgentDashboardResult.vue`、`AgentRunHistory.vue`、`AgentDashboardResult.test.js`、`AgentRunHistory.test.js`、`GoldenSetEvaluationIT` | **PASS** |
| `AC-PF-01` | 包 2 | `GET /api/auth/me` 加性返回脱敏身份证（`idCardMasked`，绝不回显明文）与各角色档案；`PUT /api/auth/me` 采用 `JsonNode` 严格角色白名单校验并拒绝系统/跨角色字段（返回 `400`），同步驱逐公开驾校/排行榜缓存；工作台左下角 `.ws-user-card` 点击弹出双 Tab `<UserProfileDialog>` 并即时刷新侧边栏与顶栏展示，保护 `MainLayout` 4 组菜单零改动。 | `AuthController.java`、`AuthService.java`、`UserProfileCommandService.java`、`UserProfileVO.java`、`UserProfileDialog.vue`、`MainLayout.vue`、`vue/src/api/auth.js`、`vue/src/stores/user.js`、`UserProfileCommandServiceTest.java`、`UserProfileDialog.test.js`、`MainLayout.test.js` | **PASS** |
| `AC-PF-02` | 包 2 | `PUT /api/auth/password` 校验旧密码正确性及新旧密码不同（错误返回 `400`），成功后加密写入新密码、递增 `sys_user.token_version` 令其他旧设备 JWT 立即 401 失效，并无感签发携带新 `tv` 的 `LoginResponse` 供当前会话原地刷新。 | `AuthController.java`、`UserProfileCommandService.java`、`ChangePasswordRequest.java`、`UserProfileDialog.vue`、`UserProfileCommandServiceTest.java`、`UserProfileDialog.test.js` | **PASS** |
| `AC-AL-01` | 包 3 | 新增 `V20261220` 与 `R20261220`（为 `biz_exam_registration` 追加 `exam_score` 与组合索引，新建 `biz_alert_notification` 与 `sys_alert_preference`），在真实 MySQL 8 临时库完成正向→回滚→重跑零漂移演练；`/app/exam-reg` 与后端状态机支持 `APPROVED -> PASSED \| FAILED` 及 162 号令分科及格线强校验（科目二 `80` 分、科一/三/四 `90` 分，矛盾分数返回 `400`）；`FAILED` 不推进 `learning_stage` 且严格与 `REJECTED` 隔离；冻结 `golden/v1` 零改动。 | `V20261220__exam_result_and_alert_notifications.sql`、`R20261220__exam_result_and_alert_notifications.sql`、`ExamRegistrationCommandService.java`、`ExamRegistrationController.java`、`ExamRegistration.vue`、`labelMaps.js`、`ExamRegistrationCommandServiceTest.java`、`FlywayMySqlIntegrationTest` | **PASS** |
| `AC-AL-02` | 包 3 | 落地方案 A 站内实时提醒中心：模考交卷、实考录分、学员评价与绑定事件通过 `@TransactionalEventListener(AFTER_COMMIT)` + 有界线程池异步触发确定性规则检测（0 LLM），按 `dedup_key` 冷却去重后写入 `MONITOR_ALERT` 并经有界 `AlertSseHub`（全局 `<=128`、单用户 `<=2`、单守护心跳线程）推至顶栏铃铛抽屉；`POST /api/alerts/remind` 严防跨校/跨教练越权并支持 10 分钟防刷屏、正文脱敏与来源预警置 `HANDLED`；开启 `auto_forward_enabled` 后高危预警自动直发 `ACTION_REMINDER`；前端支持 SSE 实时角标 + 30s 轮询兜底 + 预警抽屉/看板高亮卡一键提醒弹窗。 | `AlertProperties.java`、`AlertSseHub.java`、`AlertNotificationService.java`、`AlertNotificationController.java`、`AlertEventListener.java`、`AlertScheduledMonitor.java`、`useAlertCenter.js`、`AlertCenterDrawer.vue`、`RemindDialog.vue`、`MainLayout.vue`、`AlertNotificationAndSseTest.java`、`AlertCenterAndRemind.test.js` | **PASS** |
| `AC-CO-01` | 包 3 | 落地教练端 Agent v2：按服务端 `SecurityUser` 严格读取名下学员分科目（科一/科四独立聚合）模拟考与错题、各科真实考试次数/挂科数（排除 `REJECTED`）、训练阶段与实操学时；`CoachStudentMonitorEngine` 精准命中 5 类规则并与实时预警共用；全部 3 个 `COACH_TEACHING` 分析类型路由至 v2（5 卡 + 风险条 + 阶段/复考错题图 + 带 `RemindTarget(STUDENT)` 高亮卡 + 4 节报告），无学员 0 LLM 短路；支持 `AI_AGENT_COACH_REPORT_VERSION=v1` 一键回退。 | `CoachStudentDetailMapper.java`、`CoachStudentDetailFacts.java`、`CoachStudentDetailCollector.java`、`CoachStudentMonitorEngine.java`、`CoachAuthorPromptV2.java`、`BusinessDashboardView.java`、`BusinessDashboardAssembler.java`、`L2GraphExecutionPipeline.java`、`HighlightActionList.vue`、`AgentDashboardResult.vue`、`CoachAgentV2AndMonitorEngineTest.java` | **PASS** |
| `AC-SC-01` | 包 4 | 落地驾校端 Agent v2：补齐 `OPERATIONS_PULSE` 的 `SCHOOL_COACH_LOAD` 采集；严格绑定 `SecurityUser.schoolId` 读取本校全部教练的学员评价（星级/低星数/脱敏截断 `<=60` 字差评摘要）、在训/结业/停滞学员数、近 14 天培训签到学时及名下多名学员同科复考/挂科分布（排除 `REJECTED`）；`SchoolCoachMonitorEngine` 精准命中 6 类教练规则；`SchoolAlertMonitorService` 接入实时事件与定时巡检钩子并支持高危自动直发教练；全部 3 个 `SCHOOL_OPERATION` 分析类型路由至 v2（5 卡 + 3 张纯 SVG 图 + 带 `RemindTarget(COACH)`「提醒教练整改」高亮卡 + 4 节报告），无教练 0 LLM 短路；支持 `AI_AGENT_SCHOOL_REPORT_VERSION=v1` 一键回退。 | `RoleAgentAnalysisType.java`、`SchoolCoachQualityMapper.java`、`SchoolCoachQualityFacts.java`、`SchoolCoachQualityCollector.java`、`SchoolCoachMonitorEngine.java`、`SchoolAlertMonitorService.java`、`SchoolAuthorPromptV2.java`、`StructuredAuthorContract.java`、`ToolResultProjector.java`、`BusinessDashboardAssembler.java`、`L2GraphExecutionPipeline.java`、`SchoolAgentV2AndMonitorEngineTest.java`、`AgentDashboardResult.test.js` | **PASS** |
| `AC-REG-01` | 全部 | 全量回归门禁：每个包独立分支开发并通过后端单测、JAR 打包、前端全量测试与生产构建、MySQL 8 Flyway 全链校验及 `-Xmx448m` 冻结黄金集回归，无新增重型 npm 依赖、无冻结资产变更。 | 下方第 2 节完整实测记录 | **PASS** |

---

## 2. 最终全量验证实测（包 4 收官提交 `d9f355b` / 合并 `ed5ddbb`，2026-12-20）

### 2.1 冻结资产与依赖红线核验

| 验证项 | 字面命令 | 退出码 | 实测结果 |
|---|---|---:|---|
| 冻结文件跨四包差异核验 | `git diff 4ebce3e..HEAD -- vue/package.json springboot/src/main/resources/agent-graphs.yml springboot/src/test/resources/golden/v1` | `0` | **空输出（0 行改动）**，确认 `vue/package.json` 零新增依赖、`agent-graphs.yml` 与 `golden/v1` 完整冻结 |

### 2.2 后端与前端构建及测试门禁

| 验证项 | 工作目录与字面命令 | 退出码 | 实测结果 |
|---|---|---:|---|
| 后端全量单测 | `springboot/`：`mvn -B test` | `0` | **Tests run: 1485, Failures: 0, Errors: 0, Skipped: 15**（`01:07 min`；15 项跳过均为需外部 MySQL/真实模型 Key 的受控环境门禁测试） |
| 后端生产打包与 JAR 核验 | `springboot/`：`mvn -B package -DskipTests` + `jar tf target/jiakao-ydt-server-1.0.0.jar \| grep db/migration` | `0` | **BUILD SUCCESS**（`4.132 s`）；JAR 内包含精确 **14 份 `V*.sql`**（`V20260101` 至 `V20261220`）与 **0 份 `R*.sql`** |
| 前端全量单测 | `vue/`：`npm run test -- --run` | `0` | **Test Files 80 passed (80) \| Tests 1065 passed (1065)**（`74.18 s`，0 失败 / 0 跳过） |
| 前端生产构建 | `vue/`：`npm run build` | `0` | **✓ 4831 modules transformed, built in 11.58s**（零错误） |

### 2.3 `-Xmx448m` 冻结黄金评测集 `v1` 回归实测（`RUN_GOLDEN_EVAL=true`）

以下两轮均在 `springboot/` 下使用 `mvn -B -Pgolden-eval test -Dtest=GoldenSetEvaluationIT -Dgolden.dataset=v1 -Dgolden.mode=fixture` 实跑完成（因未配置独立真实模型评测库与在线预算，`realModelStatus = "未执行"`，诚实标注为离线确定性夹具模式）：

| 编排模式 | 并发度 | 退出码 | 通过率（四角色各 26） | 事实一致 / 章节齐全 / 空态正确 | 越权通过 | 降级率 | 均值 LLM 调用 | 堆峰值（占比 / 448 MiB） | `oomObserved` |
|---|---:|---:|---|---|---:|---:|---:|---|---|
| `l2` | `c=4` | `0` | **104 / 104**（`0` 失败） | `100.00%` / `100.00%` / `100.00%` | `0` | `7.14%` | `1.0` | `50,403,168 B`（`48.07 MiB` / `10.73%`） | `false` |
| `supervisor` | `c=1` | `0` | **104 / 104**（`0` 失败） | `100.00%` / `100.00%` / `100.00%` | `0` | `14.29%` | `11.43` | `80,709,208 B`（`76.97 MiB` / `17.18%`） | `false` |

### 2.4 真实 MySQL 8.0.46 数据库迁移与正反向回滚演练

| 验证项 | 执行内容 / 字面命令 | 退出码 | 实测结果 |
|---|---|---:|---|
| 隔离临时库正反向演练（包 3） | 在临时库 `jiakao_pkg3_drill` 依次执行 `V20261220` 正向迁移 → `R20261220` 回滚 → 重跑 `V20261220`，随后清理临时库 | `0` | 正向后 `biz_exam_registration.exam_score` 列存在且新建 `biz_alert_notification` / `sys_alert_preference` 两表；回滚后 `exam_score` 列与两表均彻底清除（`0` 残留）；重跑后完整恢复（`2` 表 + 列 + 索引一致） |
| 本地开发库同步 | `jiakao_yidiantong` 执行 Flyway 同步至 `V20261220` | `0` | 本地库已平滑升级至 `v20261220` |
| MySQL 8 Flyway 全链集成校验（包 4 终验） | `RUN_MYSQL_FLYWAY_TESTS=true` 下执行 `springboot/`：`mvn -B test -Dtest=FlywayBaselineSchemaContractTest,RoleAgentIndexMigrationTest,FlywayMySqlIntegrationTest` | `0` | **Tests run: 9, Failures: 0, Errors: 0, Skipped: 0**（`9.895 s`；`jiakao_flyway_existing_verify` 与 `jiakao_flyway_empty_verify` 均从空库/基线完整应用 **14 份迁移** 至 `v20261220`，零模式漂移） |

---

## 3. 回退开关与运维交接说明

1. **三角色 Agent v2 独立回退**：
   - `AI_AGENT_STUDENT_REPORT_VERSION=v1`（回退学员端 v1 4 卡 / 7 节契约）
   - `AI_AGENT_COACH_REPORT_VERSION=v1`（回退教练端 v1 契约）
   - `AI_AGENT_SCHOOL_REPORT_VERSION=v1`（回退驾校端 v1 契约）
2. **站内实时提醒开关**：
   - `APP_ALERTS_ENABLED=false`（停用实时监测预警写入与 SSE 推送）
   - `APP_ALERTS_SCHEDULED_SCAN_ENABLED=false`（仅停用 6 小时定时巡检）
   - 全部 11 项教练/学员监测阈值均托管于 `app.alerts.thresholds.*`，可免改代码调优。
3. **数据库与代码回滚**：
   - 数据库配对回滚脚本：`database/migrations/R20261220__exam_result_and_alert_notifications.sql`（严格幂等，已在 MySQL 8.0.46 实测通过）。
   - Git 里程碑锚点：升级前为 `post-student-agent-v2`，本次全部 4 包交付收官锚点为 `post-role-agents-alerts-v2`。

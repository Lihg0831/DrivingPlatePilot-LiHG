# 包 4：平台反馈智能分诊、题库 AI 编题质检与 Fact-ID 经营简报验收证据报告

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-26 |
| 对应设计规格 | 总路线图 `docs/superpowers/specs/2026-12-26-ai-ux-empowerment-roadmap.md`（v1.1，全 4 包收官）；包 4 详细设计 `docs/superpowers/specs/2026-12-26-pkg4-ai-admin-governance-ops-copilot-design.md`（v1.1，覆盖 `AC-P4-01`–`AC-P4-08`） |
| 对应实施计划 | `docs/superpowers/plans/2026-12-26-pkg4-ai-admin-governance-ops-copilot.md`（Tasks 1–9） |
| 开发分支 | `feat/ai-admin-governance-ops-copilot`（基于 `main @ cd2c11f` 切出，`--no-ff` 合并回 `main` 并打锚点标签 `post-pkg4-ai-admin-governance-ops-copilot`） |
| 数据库迁移 | **1 份加性迁移**：新增 `database/migrations/V20261228__feedback_ai_triage_metadata.sql`（`biz_platform_feedback` 追加 6 个可空 `ai_*` 列 + 索引 `idx_fb_ai_cluster`）与回滚脚本 `R20261228__feedback_ai_triage_metadata.sql`；Flyway 迁移链扩展至 **19 份 `V*.sql`**（本地 `jiakao_yidiantong` 已同步至 `v20261228`） |
| 依赖变更 | 后端 `springboot/pom.xml` **零新增依赖**；前端 `vue/package.json` **零新增依赖** |
| **最终验收结论** | **PASS（`AC-P4-01`–`AC-P4-08` 全 8 项验收通过，经独立只读审查 `pkg4-qa-reviewer` 协同子审查员捕获并闭环修复 6 项 P0 与 10 项 P1 问题并补充回归单测；后端全量单测 1794 tests 0F/0E/19 外部环境跳过；MySQL 8.0 隔离库 19 版本全链 + `v20261228`/`R20261228` 正反向重放 13/13 零漂移；JAR 打包含精确 19 `V*.sql` / 0 `R*.sql`；前端全量 112 文件 / 1307 tests + Vite 4879 模块生产构建全绿；全部 14 项锁定资产 0 diff；总路线图包 1–4 全部收官）** |

> 说明：本报告中 Maven 命令按 `docs/refactor-specs/README.md` 通用字面格式书写；本机执行遵循 README §七的本地 Maven settings 约定，未将该本地配置写入任何源码、脚本或 CI 文件。

---

## 1. AC-P4-01 ~ AC-P4-08 逐条验收核对

| AC 编号 | 验收目标与交付摘要 | 核心实现与测试证据 | 结论 |
|---|---|---|---|
| **AC-P4-01** | **加性迁移 `V20261228` / `R20261228` 与零双向覆写**：`biz_platform_feedback` 追加 6 个可空 `ai_*` 列与 `idx_fb_ai_cluster`；实体 6 字段全标 `@TableField(updateStrategy = FieldStrategy.NEVER)`，AI 写库严格使用 `LambdaUpdateWrapper` 仅写 `ai_*` 列；历史行兼容可读；MySQL 8.0 19 版本全链与正反向回滚演练零漂移。 | `V20261228__feedback_ai_triage_metadata.sql`、`R20261228__feedback_ai_triage_metadata.sql`、`BizPlatformFeedback.java`、`FlywayMySqlIntegrationTest.java`、`FeedbackAiMigrationContractTest.java` | **PASS** |
| **AC-P4-02** | **平台反馈自动分诊、闭集聚类与服务端筛选（`#9`）**：提交事务 `AFTER_COMMIT` 先同步 0ms 规则分诊并秒级截断时间戳，再单飞异步 LLM 乐观条件精炼；`GET /api/ai/feedback/clusters` 支持懒补算历史未分诊单；`GET /api/feedback/admin?clusterKey=...` 服务端直筛；普通提交者任意路径下 `aiTriage` 恒为 `null`；全部 `/api/ai/feedback/**` 强限 `ADMIN`。 | `FeedbackAiTriageService`、`FeedbackClusterCatalog`、`FeedbackTriageEventListener`、`FeedbackAiController`、`PlatformFeedbackController`、`PlatformFeedbackService`、`FeedbackAiTriagePanel.vue`、`PlatformFeedbackView.vue`、`FeedbackAiTriageServiceTest`、`FeedbackAiControllerTest`、`PlatformFeedbackServiceTest`、`FeedbackAiCopilot.test.js`、`FeedbackAiTriagePanel.test.js` | **PASS** |
| **AC-P4-03** | **脱敏官方回复草稿与 20s 原子冷却（`#9`）**：`POST /api/ai/feedback/{id}/reply-draft` 支持 `OFFICIAL|EMPATHETIC|CONCISE` 语气、结合近 4 条回复与 `DocumentRagSnippetLookup` 文档依据输出草稿、建议流转状态与核查要点（仅预填不自动发）；白名单脱敏上下文彻底剥离 `displayName`/`schoolId`/`userId`/`phone`/`idCard`/`email` 并翻译为中文键；`POST /api/ai/feedback/{id}/triage` 强制 20s 原子冷却（含非强制 `RULE` 重试）且 KeepAlive 切回自动同步解冻。 | `FeedbackAiTriageService`、`FeedbackAiController`、`PlatformFeedbackView.vue`、`FeedbackAiTriageServiceTest`、`FeedbackAiCopilot.test.js` | **PASS** |
| **AC-P4-04** | **单题 AI 编题质检助手（`#10A`）**：`POST /api/ai/questions/assist` 仅管理员手动触发（绝不自动调用），合并哨兵 `-1L` 向量检索与纯文本 CJK/数字 Bigram 查重（不混入同章词项噪声），结合 `ChapterNameNormalizer` 推荐规范章节并执行答案反向核验（`MATCH|MISMATCH|NEED_REVIEW`，非法题型答案强制保 `MISMATCH`、矛盾 `MATCH` 降为 `NEED_REVIEW`、空 JSON 回落 `RULE`）；前端一键采纳章节/解析/答案不自动写库。 | `QuestionAiService`、`QuestionTextDuplicateScorer`、`QuestionAiController`、`QuestionEditAiAssist.vue`、`QuestionList.vue`、`QuestionAiServiceTest`、`QuestionTextDuplicateScorerTest`、`QuestionAiControllerTest`、`QuestionEditAiAssist.test.js`、`QuestionList.test.js` | **PASS** |
| **AC-P4-05** | **题库四维一键体检与零损批量解析草稿（`#10A`）**：`POST /api/ai/questions/audit` SQL 分页硬限 2000 题、0 网络 I/O，输出健康分与 4 Tab（缺失解析、无碰撞 `PairKey` 倒排查重、脏章节、格式异常）；`POST /api/ai/questions/batch-analysis-drafts` 限 1..10 题、固定 6000ms 超时不污染缓存、纯读不写库；`GET /api/ai/questions/{id}` 缺失 404 且完整保留可空字段（`null` 不转 `""`、`@JsonProperty("qType")`）；前端串行 `questionUpdate` 零损保留 `optionA..D` 与 `imageUrl`、格式异常禁止直存、保存中锁定编辑与关窗并在失活时中止未发请求。 | `QuestionAiService`、`QuestionTextDuplicateScorer`、`QuestionSnapshotVO`、`QuestionQualityAuditDrawer.vue`、`QuestionList.vue`、`QuestionAiServiceTest`、`QuestionTextDuplicateScorerTest`、`QuestionQualityAuditDrawer.test.js`、`QuestionList.test.js` | **PASS** |
| **AC-P4-06** | **Fact-ID 锚定周/月经营简报与租户隔离（`#10B`）**：`POST /api/ai/reports/brief` 强限 `ADMIN`/`SCHOOL`，服务端定范围（`SCHOOL` 仅 `F1`–`F6` 本校指标，绝不暴露 `F7`–`F9` 平台指标；`ADMIN` 覆盖 `F1`–`F9` 含反馈与题库治理并复用纯只读 `ReviewInsightService.getPlatformInsightReadOnly()` 0 写库 0 LLM）；自然日左闭右开两周期环比、`BizMockExam` 跳过 `detail_json` 并按 500 批 `IN`；`focus <= 120` 码点先脱敏再哈希；5 分钟指纹 LRU + 30s 原子冷却。 | `OpsBriefFactCollector`、`OpsBriefService`、`OpsBriefController`、`ReviewInsightService`、`OpsBriefFactCollectorTest`、`OpsBriefServiceTest`、`OpsBriefControllerTest`、`ReviewInsightServiceTest` | **PASS** |
| **AC-P4-07** | **数字级硬门禁、全拒收真实回落 `RULE` 与三端一致导出（`#10B`）**：`OpsBriefService` 从权威账本与口碑提取归一化 `allowedNumbers`，联动 `NarrativeVerifier.factGroundedSafetyViolation`、隐私泄露检测与裸表名拦截对每槽位硬校验（拒收伪造数字/PII/裸表名而非静默脱敏），全洞察拒收时返回 `source="RULE"` 不缓存假 `LLM`；`ReportExport.vue` 纯 props 鉴权零读 `store.user`，`OperatingBriefCard.vue` 支持 Markdown 复制（含剪贴板降级）、净化文件名 `.md` 下载与 `<Teleport to="body">` 纯净白底打印 PDF（`body.ydt-printing-ops-brief > :not(.ops-brief-print-sheet)` 零改 `MainLayout.vue`、兼容 `tokens.test.js`、KeepAlive 失活/重激活全生命周期清理）。 | `OpsBriefService`、`OperatingBriefCard.vue`、`ReportExport.vue`、`vue/src/assets/css/tailwind.css`、`OpsBriefServiceTest`、`OperatingBriefCard.test.js`、`ReportExport.test.js`、`tokens.test.js` | **PASS** |
| **AC-P4-08** | **零新增依赖、14 项锁定资产 0 diff 与全量门禁全绿**：后端 `pom.xml` 与前端 `package.json` 零改动，14 项核心锁定文件 0 diff；后端全量单测 + 打包 + MySQL 8 19 版本 Flyway 实库演练与前端全量单测 + Vite 生产构建全部通过。 | 见 §2 实测记录 | **PASS** |

---

## 2. 最终全量验证实测（2026-12-26）

### 2.1 锁定资产零改动核验

| 验证项 | 字面命令 | 退出码 | 实测结果 |
|---|---|---:|---|
| 14 项锁定资产 0 diff 核验 | `git diff main --stat -- vue/package.json springboot/pom.xml springboot/src/main/resources/agent-graphs.yml springboot/src/main/java/com/jiakao/ydt/ai/entity/BizAiMessage.java springboot/src/main/java/com/jiakao/ydt/ai/home/HomeChatToolCatalog.java springboot/src/main/java/com/jiakao/ydt/ai/OpenAiChatService.java springboot/src/main/java/com/jiakao/ydt/config/SecurityConfig.java database/jiakao_yidiantong.sql vue/src/layout/MainLayout.vue springboot/src/main/java/com/jiakao/ydt/controller/QuestionController.java springboot/src/main/java/com/jiakao/ydt/service/QuestionQueryService.java springboot/src/main/java/com/jiakao/ydt/examai/service/QuestionSimilarityService.java springboot/src/main/java/com/jiakao/ydt/controller/ReportController.java springboot/src/main/java/com/jiakao/ydt/YdtApplication.java` | `0` | **空输出（0 行改动）**，确认零新增依赖、核心控制器/服务/安全配置/13 工具/`MainLayout.vue` 与基线 SQL 全部未动 |

### 2.2 实库 MySQL 8.0 迁移同步与 19 版本 Flyway 隔离演练

| 验证项 | 执行方式与范围 | 退出码 | 实测结果 |
|---|---|---:|---|
| 本地开发库同步至 `v20261228` | 基于打包后仅含 19 份 `V*.sql`（0 份 `R*.sql`）的 `springboot/target/classes/db/migration` 执行 Flyway 增量迁移至 `jiakao_yidiantong` | `0` | **`FLYWAY_LOCAL_SUCCESS=true EXECUTED=1 TARGET=20261228`**（耗时 `185ms`，校验 20 条历史/迁移记录成功） |
| MySQL 8.0 隔离库 19 版本全链与 `V20261228`/`R20261228` 正反向重放 | `RUN_MYSQL_FLYWAY_TESTS=true` 下执行 `springboot/`：`mvn test -Dtest=FlywayBaselineSchemaContractTest,FeedbackAiMigrationContractTest,FlywayMySqlIntegrationTest` | `0` | **Tests run: 13, Failures: 0, Errors: 0, Skipped: 0**（`24.323 s`；`FlywayBaselineSchemaContractTest` 4/4 + `FlywayMySqlIntegrationTest` 6/6 + `FeedbackAiMigrationContractTest` 3/3，确认空库 19 版本全链与本地库零漂移、`20261228` 基线 + 模拟 `V20261229` 增量、以及 `V20261228` 正向 → `R20261228` 回滚与 `20261227` 零漂移 → 重放全通过） |

### 2.3 后端与前端全量回归及生产构建门禁

| 验证项 | 工作目录与字面命令 | 退出码 | 实测结果 |
|---|---|---:|---|
| 后端全量单测 | `springboot/`：`mvn test` | `0` | **Tests run: 1794, Failures: 0, Errors: 0, Skipped: 19**（`02:09 min`；较包 3 新增 30 项包 4 与 QA 回归用例全部通过，19 项跳过为既有受控 MySQL / 真实模型 Key 外部环境门禁） |
| 后端生产打包与 JAR 核验 | `springboot/`：`mvn package -DskipTests` + `jar tf target/jiakao-ydt-server-1.0.0.jar \| Select-String db/migration/` | `0` | **BUILD SUCCESS**（`7.905 s`）；JAR 内精确打包 **19 份 `V*.sql`**（`V20260101` 至 `V20261228`）与 **0 份 `R*.sql`** |
| 前端全量单测 | `vue/`：`npm run test`（`vitest run`） | `0` | **Test Files 112 passed (112) \| Tests 1307 passed (1307)**（`61.77 s`，0 失败 / 0 跳过；较包 3 新增 5 套单测文件与 32 项用例，含 `tokens.test.js`/`ChatWorkspace.test.js`/`QuestionList.test.js`/`ReportExport.test.js`/`MainLayout.test.js` 全绿） |
| 前端生产构建 | `vue/`：`npm run build`（`vite build`） | `0` | **✓ 4879 modules transformed, built in 11.27s**（零错误） |

---

## 3. 独立整分支 QA 审查（`pkg4-qa-reviewer`）与收口修复记录

在最终全量回归前，由独立只读审查者 `pkg4-qa-reviewer`（协同 `#10A`、`#10B` 子审查员）完成全量 `git diff main` 与新文件审校，共捕获 **6 项 P0** 与 **10 项 P1** 问题，已全部闭环修复并补充对应前后端回归单测：

### P0 闭环修复（6 项）
1. **`#9` MySQL 8 `DATETIME` 秒级四舍五入致异步 LLM 回写丢失**：`FeedbackAiTriageService.nowLocal()` 改为 `.truncatedTo(ChronoUnit.SECONDS)`，防止 `.500s+` 进位 `+1s` 使乐观条件 `ai_triaged_at <= ruleTs` 恒假；已补 `.850s` 时钟回归单测。
2. **`#9` `contextSnapshotJson` 中 `displayName` 真实姓名直传 LLM**：`FeedbackAiTriageService.sanitizeContextSnapshot` 改为显式非 PII 白名单并映射为中文键名，彻底剔除 `displayName`/`schoolId`/`userId`/`phone`/`idCard`/`email`；已补单测断言真实全名与英文内部键不进入 `Prompt`。
3. **`#10A` 倒排查重 `pairKey` 异或抵消大面积碰撞**：移除 `QuestionTextDuplicateScorer.pairKey(long, long)`，替换为无碰撞 `record PairKey(long minId, long maxId)`；已补 `(1,3)/(1,5)/(1,7)` 同源多重复对回归单测。
4. **`#10A` 首桶仅 1 题误用 `break` 中断后续科目查重**：将 `bucket.size() < 2` 拆分为 `continue`（仅超时/超预算 `break`）；已补首桶单题 + 次桶重复对回归单测。
5. **`#10B` 经营简报缺少数字级硬门禁**：`OpsBriefService` 从权威 `ledger.facts()` 与 `reviewTags` 构建归一化 `allowedNumbers`（含绝对值形态与安全常量 `0`/`100`/`periodDays`，行动项放行 `24`/`48`/`72` 时效数），对 `headline`/`highlights`/`risks`/`actions` 逐项校验拦截伪造业务数字；已补回归单测。
6. **`#10B` 全部 LLM 洞察被拒收仍误报 `source="LLM"`**：`parseSafePoints`/`parseSafeActions` 改为返回已通过校验子集，若三组洞察均为空则 `parseAndVerifyLlmBrief` 返回 `Optional.empty()` 真实回退 `deterministic`（`source="RULE"`）且不缓存假 `LLM`；已补回归单测。

### P1 闭环修复（10 项）
1. **`#9` `PlatformFeedbackView.vue` KeepAlive 冷却解冻**：补充 `onActivated(() => { if (isAdmin.value) syncTriageCooldown(selectedId.value) })` 并补假时钟回归单测。
2. **`#9` `FeedbackAiTriageService.triageFeedback` 冷却覆盖与并发防覆写**：`forceRefresh=false` 在 `RULE`/未分诊态同样受 20s 原子冷却保护，未分诊命中冷却改用 `persistInitialRuleIfUntriaged` 防覆写并发刚落库的 `LLM` 分诊。
3. **`#10A` `QuestionAiService.parseAssistOutput` 边界对齐**：非法当前答案强制保 `MISMATCH`、矛盾 `MATCH + suggestedAnswer != currentAnswer` 降级 `NEED_REVIEW`、空 JSON `{}` 回落 `SOURCE_RULE`；同步清理非 `A-D` 字符重复告警及 RAG 空值兜底。
4. **`#10A` `QuestionList.vue` `editFromAuditDrawer` 竞态与 404**：`openAdd`/`edit`/`onDeactivated` 均递增 `editFromAuditSeq` 防晚到响应覆写表单；`questionAiDetail` 返回 404 时提示题目已删除并中止，不打开失效快照窗。
5. **`#10A` `QuestionQualityAuditDrawer.vue` 批量保存互斥与中止**：引入 `saveSeq` 在关窗/`onDeactivated`/`onBeforeUnmount` 中止后续串行 `PUT` 且不误改新体检计数；保存中禁用 5 处「编辑」按钮并拦截误关抽屉；仅解析 `>= 10` 字乐观移出缺失列表。
6. **`#10B` `OperatingBriefCard.vue` KeepAlive 冷却解冻**：补充 `onActivated(() => syncCooldownForPeriod(periodType.value))` 并补假时钟回归单测。
7. **`#10B` 打印预览兜底时长与全浮层隐藏**：`printFallbackTimer` 放宽至 `60_000ms`；`tailwind.css` `@media print` 改为 `body.ydt-printing-ops-brief > :not(.ops-brief-print-sheet) { display: none !important; }` 彻底屏蔽 `.el-notification`/`.el-overlay`/`.el-popper`（非 scoped，零影响 `tokens.test.js`）。
8. **`#10B` `OpsBriefService` 敏感信息/裸表名直接拒收**：LLM 输出命中脱敏变更或 `(?:biz|sys)_[a-z0-9_]+` 直接拒收该槽位回退确定性文案，避免输出 `[已隐藏]`/`系统数据表`（用户输入 `focus` 仍做脱敏替换）。
9. **`#10B` `OpsBriefFactCollector` 管理员口碑模块关闭回落**：`getPlatformInsightReadOnly()` 返回 `STATUS_EMPTY` 且 `curTrend.totalReviews() > 0` 时与 `SCHOOL` 一致回落 `curTrend` 统计。
10. **`#10B` `OperatingBriefCard.vue` 跨周期按钮显隐、冷却提示与三端一致**：仅 `brief.periodType === periodType` 时显示「强制重算」，命中冷却弹 `ElMessage.warning?.(...)` 提示；补齐 `<Teleport>` 打印模板 `reviewTags` 区块、`F8` 反向语义色及剪贴板异步后 `disposed` 守卫。

# 2026-12-25 全登录角色零降级架构升级与自检修复验收证据

- **日期**：2026-12-25
- **开发分支**：`fix/all-role-zero-degradation-and-audit-fixes`（从 `main` @ `dd9237d` 切出，`--no-ff` 合并回 `main`）
- **回滚锚点标签**：`post-all-role-zero-degradation-fixes`（基线：`post-six-ux-and-agent-fixes`）
- **数据库迁移**：零表结构与迁移脚本变更（当前 Flyway 仍为 16 版本 `V20261223`）
- **冻结资产校验**：`vue/package.json`、`springboot/src/main/resources/agent-graphs.yml`、`springboot/src/test/resources/golden/v1`、`springboot/src/main/java/com/jiakao/ydt/service/OpenAiChatService.java` 全部 **0 diff**

---

## 一、架构根因治理与自检缺陷闭环清单

### 1. 全登录角色（学员 / 教练 / 驾校 / 管理员）零降级产品架构升级
- **根因诊断**：此前 L2 管线将“大模型自由叙事”与“事后正则全报告否决”强耦合——单次上游瞬时超时无重试、JSON 尾逗号或直出 Markdown 触发整篇结构失败、管理员被排除在单节确定性修补（Tier-2）之外，且 `NarrativeVerifier` 存在多处提示词与规则自相矛盾（如 Coach v2 契约标题 `## 不合格与高风险学员诊断` 尾部 `学员诊断` 被 `UnknownNameCandidateRule` 误杀、`StatusClaimRule` 拒绝带空格的 `已完成 5 次培训`、Coach/School v2 伪 `exam_status` 计数行污染 `FactPairRule`、`DeliveryFacts.numbersIn` 未剥离 `科目1-4` 与无歧义结构短语），同时此前放宽的 `ADMIN_DOMAIN_CONSTANTS` 与 `FactLevelClaimRule` 无条件 `1/0` 映射带来了事实门禁过宽隐患。
- **架构落地**：
  1. **事实门禁收紧 + 分节作用域校验（不降级也不放松防幻觉）**：
     - [FactLevelClaimRule.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/role/service/narrative/FactLevelClaimRule.java)：将 `"1"`/`"0"` 的 `正常/已启用/未启用/已停用` 映射严格限定在 `school_onboarding`/`coach_onboarding`/`student_onboarding`/`user_status`/`account_status` 类别内，不再由普通整数字段触发；类别级 `异常` 仅在非零计数/非零比率时授权；支持 `coach_exam_status_present`/`school_exam_status_present` 状态词授权。
     - [StructuredAuthorRenderer.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/StructuredAuthorRenderer.java) & [L2GraphExecutionPipeline.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/L2GraphExecutionPipeline.java)：彻底移除 `ADMIN_DOMAIN_CONSTANTS`（`1..10`），对管理员图实施与学员 v2 一致的分节作用域校验——数据章节（`governance_conclusion`/`risk_levels`/`evidence_sources`）严格仅允许数据库事实与用户关注点数字，拦截编造小整数；处置/元数据章节允许安全周期常量；同时收紧 `COACH_V2_DOMAIN_CONSTANTS` 与 `SCHOOL_V2_DOMAIN_CONSTANTS` 至监测引擎真实规则阈值。
  2. **消除全角色提示词-校验器自相矛盾**：
     - [DeliveryFacts.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/role/service/narrative/DeliveryFacts.java)：在 `numbersIn` 掩蔽 `科目[1-4]`、非排名结构序数、无歧义结构短语（`1 轮结构化…`、`6 个治理章节`、`3 类风险分层`、`Top N`），同时保留对 `第9名`/`第9位` 等排名断言的严格拦截；补全 `EXTRA_BUSINESS_COMPOUNDS`（含 `诊断`/`多维`/`团队`/`评分`/`负荷`/`督导`/`整改`/`出勤`/`管理` 等业务复合词），彻底消除契约标题 `学员诊断` 与常见业务词的误杀，同时保持对 `学员王五`/`教练王五` 等虚构人名的拦截。
     - [StatusClaimRule.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/role/service/narrative/StatusClaimRule.java)：允许 `已完成 6 次实操培训` 中的空格与实操/治理词汇，扩展 `正常` 与 `排查/复盘/防范` 等安全建议语境。
     - [L2GraphExecutionPipeline.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/L2GraphExecutionPipeline.java)：将 Coach v2 / School v2 的状态存在标记改为 `coach_exam_status_present` / `school_exam_status_present` 避免 `FactPairRule` 计数碰撞；将 School v2 已脱敏低星评语摘要作为 `KnowledgeEvidence` 传入，避免引用真实评语数字被误杀；[CoachStudentMonitorEngine.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/coach/CoachStudentMonitorEngine.java) 与 [SchoolCoachMonitorEngine.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/school/SchoolCoachMonitorEngine.java) 统一使用 `BigDecimal HALF_UP` 两位小数。
  3. **统一四角色事实优先混合写作（弹性解析 + 瞬时重试 + 全角色单节修补）**：
     - [StructuredAuthorRenderer.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/StructuredAuthorRenderer.java)：在逐节校验与局部重试路径启用宽容 JSON 解析（兼容尾逗号、单引号、注释与未转义控制符）、按规范 `title` 回退匹配及直出规范 `## 标题` Markdown 章节回收（所有回收章节均经同等严格事实门禁校验）。
     - [L2GraphExecutionPipeline.java](../../../springboot/src/main/java/com/jiakao/ydt/agent/graph/l2/L2GraphExecutionPipeline.java)：对首轮瞬时上游异常（`PROVIDER_TIMEOUT`/`PROVIDER_RATE_LIMIT`/`INTERNAL`）或空响应在剩余预算充足（`>= 5s`）时自动执行最多 1 次有界重试；放开管理员加入统一 Tier-2 少数节确定性修补（`section_patched=<keys>` 留痕于诊断 Span，无幻觉且零用户态降级，多数节失败或持续不可用仍触发 Tier-3 降级）；升级 Coach v1 / School v1 兜底报告，去除通用样板句。

### 2. 自检缺陷（A1 / A3 / A4 / A5 / A6）全量修复
- **A1 评价趋势截断、`starDistribution` 与 `includeTrend: false`**：[HomeChatReadRepository.java](../../../springboot/src/main/java/com/jiakao/ydt/ai/chatagent/HomeChatReadRepository.java) 将 `reviewTrend` 置顶于输出并引入 `TREND_MAX_TOOL_CHARS = 2400` 与按需明细收敛，确保 15 名教练或 8 条长评价场景下 `reviewTrend` 零截断；`summarizeReviewTrend` 补充 `starDistribution`；显式 `includeTrend: false` 不再被 `days` 覆盖；模拟考试均分/通过率改为 `BigDecimal HALF_UP` 舍入。
- **A3 首页流式滚动竞态、图表 Key 与游客存储预算**：[AiChatPanel.vue](../../../springboot/src/components/ai/AiChatPanel.vue) 以 `requestAnimationFrame` + 向上滚动意图（`lastScrollTop`）替代 `queueMicrotask` 锁并完善卸载清理，杜绝流式高度增长时异步 `scroll` 误弹「回到底部」；图表 `:key` 纳入 `windowDays` 与 `chartIndex`；[guestChatStorage.js](../../../vue/src/features/ai/guestChatStorage.js) 将 `charts`/`dataSources`/`suggestions` 序列化字节计入 `MAX_CHARS = 64000` 预算。
- **A4 365 天 13 月趋势图防重叠与暗色适配**：[ReviewTrendChart.vue](../../../vue/src/components/ai/ReviewTrendChart.vue) 在桶数 `> 8` 时按 `46px/桶` 动态拓宽 `viewBox` 并采用 `yy/MM` 紧凑标签（原 `yyyy-MM` 挂入 `<g><title>`）；`.rt-dot` 与 `.rt-scope-pill` 全面切换至 CSS 语义变量兼容暗色模式。
- **A5 管理员条形图中文标签防截断**：[SimpleBarChart.vue](../../../vue/src/components/ai/dashboard/SimpleBarChart.vue) 将标签列宽扩至 `minmax(120px, 210px)` 并补充 `:title="row.label"` 完整悬浮提示，确保 `报名状态：待处理` + `需关注` 完整展示。
- **A6 两位小数统一与 Markdown 扩展列表符号**：[Dashboard.vue](../../../vue/src/views/Dashboard.vue) 与 [MockRecords.vue](../../../vue/src/views/mock/MockRecords.vue) 均分统一为最多两位小数去尾零；[dashboardFallback.js](../../../vue/src/components/ai/dashboard/dashboardFallback.js) 扩展归一化正则覆盖带 `%` 结尾的超长小数；[safeMarkdown.js](../../../vue/src/features/agent/safeMarkdown.js) 新增 `●○■□➤` 列表符与无变体选择符 `⚠` 换行识别。

---

## 二、真实全量门禁验证证据

| 门禁项 | 真实执行命令 | 退出码 | 核心结论 |
| --- | --- | :---: | --- |
| 冻结资产零改动检查 | `git diff main -- vue/package.json springboot/src/main/resources/agent-graphs.yml springboot/src/test/resources/golden/v1 springboot/src/main/java/com/jiakao/ydt/service/OpenAiChatService.java` | `0` | 无任何输出（0 diff） |
| 后端全量测试 | `mvn -s ../.tools/maven-settings.xml -B test`（`springboot/`） | `0` | **1597 tests**（0 Failures / 0 Errors / 15 外部环境跳过），含新增 `AllRoleZeroDegradationArchitectureTest`（8/8）与 `ReviewTrendAndHomeChatChartTest`（7/7） |
| 黄金集 `v1`（`-Xmx448m`, `l2`, `c=4`） | `RUN_GOLDEN_EVAL=true mvn -s ../.tools/maven-settings.xml -B "-Dtest=GoldenSetEvaluationIT" "-DargLine=-Xmx448m" "-Dgolden.dataset=v1" "-Dgolden.orchestration=l2" "-Dgolden.concurrency=4" test` | `0` | **104/104** 通过（`failedCases=0`、`unauthorizedPassCount=0`、事实一致/章节齐全/空态均 `100%`、平均 LLM 调用 `1.0`、堆峰值 `57.13 MB / 12.75%`、`oomObserved=false`、`realModelStatus="未执行"`） |
| 黄金集 `v1`（`-Xmx448m`, `supervisor`, `c=1`） | `RUN_GOLDEN_EVAL=true mvn -s ../.tools/maven-settings.xml -B "-Dtest=GoldenSetEvaluationIT" "-DargLine=-Xmx448m" "-Dgolden.dataset=v1" "-Dgolden.orchestration=supervisor" "-Dgolden.concurrency=1" test` | `0` | **104/104** 通过（`failedCases=0`、`unauthorizedPassCount=0`、堆峰值 `121.11 MB / 27.03%`、`oomObserved=false`、`realModelStatus="未执行"`） |
| 后端 JAR 生产打包 | `mvn -s ../.tools/maven-settings.xml -B -DskipTests package`（`springboot/`） | `0` | `target/jiakao-ydt-server-1.0.0.jar` 构建成功（含 16 个 `V*.sql`） |
| 前端全量 Vitest | `npx.cmd vitest run`（`vue/`） | `0` | **88 files / 1158 tests** 全绿（0 Failures） |
| 前端 Vite 生产构建 | `npx.cmd vite build`（`vue/`） | `0` | `4837 modules transformed`，`built in 14.51s` |

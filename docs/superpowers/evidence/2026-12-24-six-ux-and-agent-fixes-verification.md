# 六项体验与 Agent 质量修复验收证据（2026-12-24）

| 项 | 内容 |
|---|---|
| 分支 | `feat/six-ux-and-agent-fixes`（自 `main`/`post-knowledge-base-p0-p1` 切出，`--no-ff` 合并，锚点 `post-six-ux-and-agent-fixes`） |
| 数据库迁移 | 无（评价趋势图表数据持久化复用 `biz_ai_message.data_sources_json`：无图表时仍为扁平数组，有图表时为 `{"labels":[...],"charts":[...]}`，读取向后兼容） |
| 冻结资产 | `vue/package.json`、`agent-graphs.yml`、`golden/v1`、`OpenAiChatService.java` 对 `main` 的 `git diff` 为空 |

## 1. 六项修复与结论

| # | 问题（用户截图） | 根因 / 修复 | 结论 |
|---|---|---|---|
| 1 | 图一：AI 称无「评价趋势图」，并把报名审核状态误当评价 | 新增 `ReviewTrendService` + `AiReviewTrendVO`（基于 `biz_review` 的时间桶、双均分、双优好评率、低星数、星级分布；SCHOOL 严格本校隔离；90 天无数据时工作台自动放宽到 365 天）。**不新增第 14 个工具**，扩展既有工具：`query_public_coaches_and_reviews`（`includeTrend`/`days`）、`get_school_coach_quality`（`includeTrend`）、`get_admin_platform_metrics`（`focus=reviews`）；`charts` 随 `AiChatResponse`/SSE/历史/访客存储透传；系统提示词规则 10。前端零依赖纯 SVG `ReviewTrendChart.vue` 内嵌气泡，并在 `Dashboard.vue` 新增「学员评价趋势」卡片（不新增 ECharts 实例）。`/reports/dashboard` 加性返回 `reviewTrend`。 | PASS |
| 2 | 图二：🔹 列表/`---` 粘连、科二实操幻觉 | `safeMarkdown.js` 支持符号列表、分隔线、硬换行；系统提示词规则 8/9 与 `get_my_wrong_book` 仅限科一/科四理论；`get_my_learning_progress` 暴露脱敏培训内容 | PASS |
| 3 | 流式输出强制拖拽滚动 | `AiChatPanel.vue` 仅在底部 48px 内自动跟随，上滑暂停并显示「回到底部」 | PASS |
| 4 | 图三：均值/通过率小数过长 | 后端 `HALF_UP` 保留至多两位（`MockExamStatsTool`、`BusinessDashboardAssembler`、`HomeChatReadRepository`、`ReportController`）；前端历史行回退同样收敛 | PASS |
| 5 | 图四：我的学车页冗余信息 | 移除个人资料网格，评价入口收拢为头部按钮/徽章，主视口突出 `DrivingAgentPanel` | PASS |
| 6 | 图五：管理员 Agent 降级（run #499，`数字 38 不在服务端事实中`） | `FactLevelClaimRule` 纳入聚合行数/类别数、状态词映射；`FactPairRule` 补配对；`AggregateLabelCatalog` 放行 1–4 位数字；`ToolResultProjector` 注入中文标签；`StructuredAuthorRenderer` 传入管理员安全数字；管理员兜底改为 6 节中文治理摘要；KPI 去重「失败」后缀；业务 Tab 不再展示 `[降级]`/黄条（遥测保留在「运行诊断可视化」Tab） | PASS |

## 2. 全量门禁实测

| 验证项 | 命令 | 结果 |
|---|---|---|
| 后端全量单测 | `springboot/`：`mvn -B test` | **Tests run: 1587, Failures: 0, Errors: 0, Skipped: 15**，BUILD SUCCESS |
| 前端全量单测 | `vue/`：`npx vitest run` | **88 文件 / 1151 tests** 全绿 |
| 前端构建 | `npx vite build` | 4837 modules，成功 |
| JAR 打包 | `mvn -B -DskipTests package` | BUILD SUCCESS |
| 黄金集 `v1`（fixture，`-Xmx448m`，`RUN_GOLDEN_EVAL=true`） | `mvn -B -Pgolden-eval test -Dtest=GoldenSetEvaluationIT -Dgolden.dataset=v1 -Dgolden.mode=fixture`，`l2 c=4` 与 `supervisor c=1` 各一轮 | 两轮均 BUILD SUCCESS；`l2 c=4`：104/104，事实一致/章节齐全/空态正确 100%，越权 0，降级率 7.14%，堆峰值 50.6 MB（10.78%），`oomObserved=false`；真实模型状态诚实记为「未执行」 |

## 3. 门禁中修复的既有测试

- `RoleAgentResultAssemblerTest#rateLiteralRows…`：原先逐字钉住的「`ai_failure_rate` 等类别名含状态词被误拒」属于本次要消除的误杀，已更新为通过，同时断言无关伪造状态词仍被拦截。
- `RoleAgentResult.test.js`：管理员业务 Tab 不再展示降级黄条，断言同步更新。

## 4. 回滚

`git revert` 合并提交或回退到标签 `post-knowledge-base-p0-p1`；无数据库变更。

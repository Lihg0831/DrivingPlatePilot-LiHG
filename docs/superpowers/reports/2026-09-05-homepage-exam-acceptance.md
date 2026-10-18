# 首页与科目一/科目四重构验收记录

> 状态：最终验收完成，已提交
> 更新时间：2026-09-05
> 分支：`codex/driving-rag-phase2`

## 可视化 Todo

```mermaid
flowchart LR
  A[主体功能\n已完成] --> B[全量验证\n已完成]
  B --> C[三视口验收\n已完成]
  C --> D[规格复审\n已通过]
  D --> E[质量门与差异审计\n已完成]
  E --> F[计划与报告\n已完成]
  F --> G[任务范围提交\n已完成]
```

| 状态 | 工作项 | 证据/产物 |
|---|---|---|
| [x] | 首页身份化重构与公共/学员模块 | `HomeHero`、`LearningFlowSection`、`ExamHub`、`HomeAiSection`、`SchoolDiscoverySection`、`EnrollmentSection` |
| [x] | 科目一/科目四练习、实战模拟、即时反馈、结果筛选 | `useMockExamSession`、`ExamWorkspace`、`ExamAnswerSheet`、`ExamFeedback`、`ExamResult` |
| [x] | P0/P1/P2 配置与交互缺口 | 既有实现提交与定向回归测试 |
| [x] | Chromium 与 Playwright 配置 | `vue/playwright.config.js`、`vue/e2e/home-exam.spec.js` |
| [x] | 前序规格复审与已知质量问题修复 | 对应硬化提交已落入当前分支 |
| [x] | 最终前端全量测试与构建 | 2026-09-05 fresh: Vitest 33 文件 / 312 测试；Vite build 退出码 0 |
| [x] | 最终两条 Playwright E2E | 2026-09-05 fresh: Chromium；2 / 2 通过 |
| [x] | 后端全量测试与静态检查 | 2026-09-05 fresh: Maven 341 tests / 0 failures；源码、占位符、命名与 JS syntax 检查通过 |
| [x] | 1440x900 / 900x900 / 390x844 首页与考试工作区验收 | 六张截图位于 `vue/test-results/home-exam/`；首页与考试 `scrollWidth <= innerWidth` |
| [x] | fresh 规格复审的移动端 Escape 缺口 | 修复后复审通过；组件回归 32 / 32，390px Chromium 焦点与 Escape 回归通过 |
| [x] | 最终质量门与差异审计 | 规格复审通过；Escape 修复经组件回归与 Chromium 键盘流程验证；定向质量代理回传超时，已停止并以本地差异审计补足 |
| [x] | 更新实施计划勾选状态 | 64 / 64 步骤已回填完成 |
| [x] | 任务范围提交并记录 SHA | 功能收尾提交：`93793b6 fix: harden homepage exam delivery`；本验收记录将单独提交 |

## 阶段记录

- 已完成主体实现、交互安全硬化、前端测试、构建、两条 E2E、后端测试、静态检查及三尺寸的首页/考试工作区视觉验收。
- fresh 规格复审确认：抽屉的 Tab 焦点隔离正常；移动端 Escape 被外层专注考试对话框截获的问题已通过抽屉局部事件处理修复并复审通过。
- 修复后组件回归为 32 / 32；390px Chromium 验证焦点不离开抽屉、Escape 关闭后焦点回到触发按钮。
- 2026-09-05 最终验证：Vitest 33 个文件 / 312 个测试通过；Vite 生产构建通过；Chromium E2E 2 / 2 通过；Maven 341 个测试、0 失败；计划占位符、JS 语法、可访问性与动作存储标记扫描通过。
- 最终质量门：已完成规格复审、移动端 Escape 组件回归和 Chromium 焦点流程复验。本次定向质量审查代理在限定范围内未返回结果，已停止；人工差异审计未发现 Critical 或 Important 问题。
- 功能收尾已提交：`93793b6 fix: harden homepage exam delivery`。本验收记录作为独立文档提交，保留工作区其他用户改动不变。

## 后续待完善清单

以下项目不影响当前主流程，留作后续迭代：

- 真实后端数据环境下的学校/教练榜单视觉回归样本扩充。
- 移动端更多低端设备和系统安全区组合的截图覆盖。
- 将验收截图接入 CI 的长期视觉回归基线。
- 生产构建的超大共享 chunk 可在后续通过路由/供应商分包优化；不影响当前首页和考试流程。
- 移动端答题卡抽屉可合并内外两层标题和关闭按钮，属于视觉精简，不影响键盘或答题功能。

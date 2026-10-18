# 实施计划：角色/学员页只保留异步生成入口

Spec（binding）：`docs/superpowers/specs/2026-09-20-role-agent-output-quality-design.md`（§4.3、§6 仍然适用）
前置计划（已完成，勿重开）：`docs/superpowers/plans/2026-09-20-role-agent-output-quality.md`
基线：`abf755d`
用户决定（2026-09-20）：「让按钮直接走异步」。此前按钮合并被搁置（该计划的 R6），现给出语义。
范围决定（2026-09-20）：**只删界面入口，保留同步能力** —— `submitSync`、`entrancesFor`、`RUN_MODE` 与后端两个同步端点全部保留。

## 背景（实测，不要再自己调研）

两个页面各有**两个**生成入口，共用 `isActive` / `entrancesLocked` 同一把锁：

| 页面 | 异步按钮（**保留**） | 同步按钮（**本次删除**） |
| --- | --- | --- |
| 学员 `DrivingAgentPanel.vue` | 「生成建议」，`@click="generateAsync"`（`:60`），testid `driving-agent-async`；键盘 `@keyup.enter="generateAsync"`（`:47`） | 「前台生成（同步）」（`:65-76`），testid `driving-agent-sync`，处理函数 `generate()`（`:333-342`） |
| 教练/驾校/管理员 `RoleAgentWorkspace.vue` | 「开始分析」，`@click="submitAsync"`（`:46-54`），testid `run-role-analysis-async` | 「前台分析（同步）」（`:55-62`），testid `run-role-analysis`，处理函数 `submit()`（`:278-288`） |

`DrivingAgentPanel.vue:246` 的 `Promotion` 图标**只**服务于同步按钮。

## Global Constraints

1. **不要改提交逻辑。**「生成建议」/「开始分析」本来就调 `submitAsync` / `generateAsync`，所以「合并」在行为上等于**删掉同步入口**。两个按钮的标签、testid、`isActive`/`entrancesLocked` 绑定一律不变。
2. **不要动这些**（范围决定）：`vue/src/features/agent/useAgentRunSession.js`（含 `submitSync`、`entrancesFor`、`RUN_MODE`、`:421` 的 `entrance === RUN_MODE.SYNC` 分派）、`useAgentRunSession.test.js`、后端 `POST /ai/role-agent/analyses` 与 `POST /ai/driving-agent/advice`、`vue/src/api/ai.js`。
3. **`data-testid` 的替换是本任务最大的陷阱**：`run-role-analysis` 是 `run-role-analysis-async` 的**前缀**。朴素的字符串替换会产出 `run-role-analysis-async-async`。必须逐处精确替换（先处理异步引用、或按完整属性串替换），并在报告里给出替换前后的计数。
4. **每条测试要保留它验证的性质，而不是只换选择器。**
   - 多数测试（加载态、锁定态、错误展示、历史恢复、身份切换）只是**拿同步按钮当触发器** → 改指向异步按钮，断言不变。
   - 断言「两个按钮都禁用」的 → 改成单按钮断言（另一个已不存在）。
   - **若某条测试的唯一目的就是证明同步入口被接线**，它的性质随入口一起消失 → **删除该条**，并在报告里逐条列出删了哪条、为什么，不要静默改写成别的东西。
5. 前端全量 `cmd /c "npx vitest run"` 必须绿（`npm` 在 PowerShell 下被 ExecutionPolicy 拦，必须走 `cmd /c`）。后端不改代码，但提交前跑一次全量 `mvn -B test` 确认没被牵连。
6. 不要新增依赖；不要改任何用户可见文案；不要碰 `vue/node_modules`、`vue/dist`。
7. 已知 flake：`AgentGraphAsyncExecutorHandoffTest.aSubmissionThatLosesThePermitReleaseRaceIsRetriedInsteadOfFailed`（单跑通过）。红了就单跑确认并在报告里标注，**不要修改它**。
8. 提交信息用 Conventional Commits，正文写清「为什么」。不要提交 `vue/node_modules`、`vue/dist`。

---

## Task 1: 删掉两个页面的同步生成入口，并把测试重定向到异步按钮

**为什么**：用户要求「让按钮直接走异步」。同步档位在真实环境里无法交付（四个角色全部降级），而异步档位四个角色全部成功；保留一个点了会拿到降级文案的按钮，只会误导用户。

**改哪里**
- `vue/src/components/ai/RoleAgentWorkspace.vue`（删 `:55-62` 的按钮与 `:278-288` 的 `submit()`）
- `vue/src/components/DrivingAgentPanel.vue`（删 `:65-76` 的按钮、`:333-342` 的 `generate()`、`:246` 的 `Promotion` 导入）
- `vue/src/components/ai/RoleAgentWorkspace.test.js`
- `vue/src/views/ai/RoleAgentWorkspacePage.test.js`
- `vue/src/views/student/StudentDriving.test.js`

**要求**

1. 两个组件里：删除同步按钮、删除其处理函数、删除随之无用的图标导入（**先确认 `Promotion` 没有别的用处**）。保留按钮的 `class` / `type` / `icon` / `:loading` / `:disabled` / `@click` / 文案 / testid 全部不变。
2. 删除后确认组件内**不再有任何** `submitSync` 调用，也不再有 `data-testid="run-role-analysis"` 或 `data-testid="driving-agent-sync"`。给出 grep 证据。
3. 测试重定向按 Global Constraint 3 与 4 执行：精确替换、保留性质、需要删的测试逐条说明理由。
4. 在报告里列出**改动统计**：删了几行组件代码、重定向了几处测试引用、删了几条测试、每条删除的原因。
5. 检查是否有**非测试**代码引用了被删的 testid 或 `generate()`/`submit()`（例如 e2e、路由或页面级组件）——有则一并处理并在报告里说明。

**测试**
- `cd vue; cmd /c "npx vitest run"` 全量绿。
- `cd springboot; mvn -B test` 全量绿（确认后端未被牵连）。

**验收**
- 前端全量 54 个文件通过（数量可因删测试而略减，必须在报告里说明增减）。
- 两个页面各只有一个生成按钮，且它走异步。
- `useAgentRunSession.js`、`useAgentRunSession.test.js`、`vue/src/api/ai.js`、后端**零改动**（给出 `git diff --stat` 证据）。

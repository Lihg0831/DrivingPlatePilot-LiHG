# AI 历史持久化验收报告

**日期：** 2026-07-29

**分支：** `codex/driving-rag-phase2`

**计划：** `docs/superpowers/plans/2026-07-29-ai-history-persistence.md`

## 1. 验收结论

本子项目通过验收：登录用户的普通 AI 对话与 Agent 任务结果已持久化到 MySQL，并按用户与角色隔离；游客对话仅保存在当前浏览器 `localStorage`，可跨刷新恢复和清空，不进入 MySQL，也不跨设备同步。

本结论只覆盖 AI 历史持久化子项目。教练、驾校、管理员专属 Agent 工作流，以及 Dashboard/主入口拆包和既定性能目标仍未完成，本报告不声明这些后续子项目已完成。

## 2. 已通过范围

| 范围 | 验收结果 |
| --- | --- |
| 登录用户普通对话 | MySQL 多会话；保存标题和消息；恢复最近会话；支持新建与删除本人会话 |
| 身份隔离 | 会话和 Agent 记录同时按 `user_id` 与 `role_code` 隔离 |
| 学员 Agent | `STUDENT_DRIVING` 每次执行形成独立记录，可恢复结构化结果、来源与 Tool trace |
| 游客对话 | 单个、有界、版本化的 `ydt.ai.guest.v1` 本地会话；刷新恢复；支持清空 |
| 写操作边界 | Agent 仅提供只读分析和结构化建议，不自动审批、排课、改状态或删除业务数据 |

## 3. 自动化验证

| 工程 | 命令 | 结果 |
| --- | --- | --- |
| 后端测试 | `cd springboot; mvn.cmd test` | `189` tests，`0` failures，`0` errors，`0` skipped，`BUILD SUCCESS` |
| 后端打包 | `cd springboot; mvn.cmd -DskipTests package` | `BUILD SUCCESS` |
| 前端测试 | `cd vue; npm.cmd test` | `4` 个测试文件，`25/25` tests passed |
| 前端构建 | `cd vue; npm.cmd run build` | `2385` modules transformed，构建成功 |

提交前门禁已执行：`git diff --cached --check` 对本报告暂存差异无输出。完整脏工作树的 `git diff --check` 仅报告任务开始前已存在、未暂存且不属于本子项目的 `vue/src/api/ai.js:42: new blank line at EOF`；为保留用户现有 RAG API 改动，本子项目未修改或暂存该文件。

打包产物 `springboot/target/jiakao-ydt-server-1.0.0.jar` 大小为 `115,289,084` bytes。构建仍报告 Vite CJS API、Sass legacy JS API 和 chunk 超过 `500 kB` 的警告；没有通过提高 `chunkSizeWarningLimit` 隐藏问题。

验收构建中的超大 chunk：

| 文件 | 原始大小 | gzip |
| --- | ---: | ---: |
| `Dashboard-CmUiDHwm.js` | `1,038.16 kB` | `344.78 kB` |
| `index-DhAB6ByI.js` | `1,220.00 kB` | `395.65 kB` |

最终交叉审计额外覆盖了发送期间切换会话的竞态：回归测试先稳定复现迟到回复把活动会话从 `10` 抢回 `9`（修复前聚焦结果 `9/10`），加入选择代次守卫后聚焦结果为 `10/10`，完整前端结果为 `25/25`。迟到回复仍保存在其原会话，但不会污染或抢回用户当前查看的会话。

## 4. MySQL 迁移与索引

迁移 `database/migrations/V20260729__ai_history_persistence.sql` 已应用到运行中 Spring Boot 使用的 MySQL 8 实例（端口 `3306`）。`SHOW INDEX` 确认以下索引均为可见 BTREE，列顺序如下：

| 索引 | 有序列 |
| --- | --- |
| `idx_ai_conversation_owner_recent` | `user_id, role_code, update_time, id` |
| `idx_ai_message_owner_page` | `conversation_id, user_id, role_code, id` |
| `idx_ai_agent_run_owner_recent` | `user_id, role_code, agent_type, create_time, id` |
| `idx_ai_agent_run_stale` | `status, expires_at` |

迁移后初始计数为会话/消息/Agent 记录 `0 / 0 / 0`。完成真实流程验收后的最终计数为 `1 / 2 / 1`。

## 5. 持久化、删除与身份隔离

使用登录学员 `student_501` 完成以下验收：

- 会话 `2` 保存两条消息，角色分别为 `USER` 和 `ASSISTANT`；刷新后消息和来源均可恢复。
- 同一轮验收先创建会话 `1` 用于删除流程；删除后使用原 ID 直接获取返回受控业务码 `400`、`data=null`，已删除内容不可恢复。
- Agent 记录 `1` 状态为 `SUCCEEDED`；刷新后结构化结果、来源和 Tool trace 均可恢复。

后端先从 PID `12828` 重启到 `43936`，最终打包后又重启为 PID `13192`。两次重启后，会话 `2` 和 Agent 记录 `1` 均仍可访问。最终运行日志：

- `output/ai-history-backend-final.out.log`
- `output/ai-history-backend-final.err.log`

跨身份验证使用 `student_502` 和 `coach_101` 分别请求 `student_501` 的会话 `2` 与 Agent 记录 `1`。会话详情和 Agent 详情均返回端点对应的受控“不存在或无权限”结果：业务码 `400`、`data=null`，未泄露标题、提示词、回答、来源、结构化结果或 Tool trace。这同时覆盖跨用户和跨角色隔离。

## 6. 游客与登录态隔离

游客浏览器流程通过：

1. 连续发送两个问题，刷新后两轮问答均恢复。
2. 点击清空并刷新，界面显示“暂无消息”。
3. 整个游客流程后数据库计数保持 `1 / 2 / 1`，游客消息未进入持久化 Mapper。

登录/退出切换也通过：登录时游客标记被隐藏，只显示学员的 MySQL 会话；此时 `localStorage` 中可同时存在 `ydt.ai.guest.v1` 与 `ydt_token`，但两套数据不会混用。退出后原游客标记恢复。最终清空并刷新后 `localStorage` 为空。

## 7. 桌面与移动端浏览器验收

| 场景 | 视口 | 结果 |
| --- | --- | --- |
| 登录会话桌面 | `1440x900` | `scrollWidth=1440`，无横向溢出；会话列表、当前消息和操作可见 |
| 登录会话移动端 | `390x844` | `scrollWidth=390`；已恢复消息与会话控制可见 |
| 学员 Agent 移动端 | `390x844` | `scrollWidth=390`；历史、建议、统计、来源和执行轨迹可见 |
| 游客会话 | 桌面与刷新流程 | 本地恢复和清空通过，控制台错误 `0` |
| 登录会话与 Agent | 桌面/移动端 | 控制台错误 `0` |

同分支还包含一项与本子项目无关的移动工作台导航修复，此处仅记录、不重复纳入持久化验收：`cd vue; npm.cmd test -- MainLayout.test.js` 为 `7/7` 通过，并已通过规格和代码质量审查；关闭状态不会吞掉页面内其他组件的 Escape 事件。

验收截图：

- `output/playwright/task10-auth-conversations-desktop.png`
- `output/playwright/task10-auth-conversation-desktop.png`
- `output/playwright/task10-auth-conversation-mobile.png`
- `output/playwright/task10-student-agent-generated.png`
- `output/playwright/task10-student-agent-restored.png`
- `output/playwright/task10-mobile-agent-restored.png`

## 8. 未完成工作与业务影响

以下内容属于已批准的后续子项目，当前仍未完成：

1. **教练、驾校、管理员专属 Agent 工作流。** 尚未建立各角色独立的后端 endpoint、工具白名单、结果 DTO、权限校验，以及工作台侧栏统一“智能助手”入口。教练训练缺口/预约/教学优先级、驾校招生漏斗/容量/负载/执行、管理员平台规模/异常/题库与 RAG 治理等结构化工作流不能在本报告中视为已交付。
2. **Dashboard 与主入口拆包。** 既定 chunk 性能目标仍未达到。当前两个入口相关产物均超过 `500 kB`，会增加首屏下载、JavaScript 解析与执行成本；预计会在低端设备、移动网络和弱 CPU 环境下放大首次进入工作台的等待时间。本轮只记录构建体积，未进行低端真机加载耗时测量。

后续拆包必须降低真实首屏业务依赖，而不是仅修改警告阈值。完成这两个子项目后应分别执行新的角色权限/工具边界验收和构建产物/首屏加载验收。

## 9. 残余风险

- 本次持久化验收只覆盖已实现的学员 Agent，不能外推到尚未实现的教练、驾校和管理员 Agent。
- 当前超大 chunk 是已知性能风险；功能可用不等于既定性能指标达标。
- MySQL 隔离验证覆盖了代表性的跨用户、跨角色读取；后续新增角色 Agent endpoint 时必须重复同等级别的越权验证。

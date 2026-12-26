# 多角色实时双向通信（类微信 IM）与平台个人化通知反馈验收证据报告

| 项 | 内容 |
|---|---|
| 日期 | 2026-12-26 |
| 对应设计规格 | `docs/superpowers/specs/2026-12-25-multi-role-im-and-feedback-design.md`（`AC-IM-01`–`AC-IM-08`） |
| 对应实施计划 | `docs/superpowers/plans/2026-12-25-multi-role-im-and-feedback.md`（Tasks 1–12） |
| 开发分支 | `feat/multi-role-im-and-feedback`（基于 `main @ e3a73b5` 切出，验收合并后计划打标签 `post-multi-role-im-and-feedback`） |
| 数据库迁移 | 新增 1 份加性迁移 `database/migrations/V20261225__multi_role_im_and_feedback.sql` 与配对回滚脚本 `R20261225__multi_role_im_and_feedback.sql`（新建 `biz_chat_guest_session`、`biz_chat_conversation`、`biz_chat_participant`、`biz_chat_message`、`biz_chat_message_reaction`、`biz_platform_feedback`、`biz_platform_feedback_reply` 共 7 张 `utf8mb4_unicode_ci` 表；零修改既有表结构；全量 Flyway 迁移链由 16 份扩展至 **17 份**） |
| 依赖变更 | 后端 `springboot/pom.xml` 仅新增 `org.springframework.boot:spring-boot-starter-websocket`（沿用 Boot 3.5.16 BOM）；前端 `vue/package.json` **零新增依赖** |
| 历史约束更新 | 用户明确废除本地开发阶段 448MB 容器内存硬约束；仍维持无重型第三方前端依赖与零侵入加性演进纪律 |
| **最终验收结论** | **PASS（`AC-IM-01`–`AC-IM-08` 全 8 项验收通过，并已完成独立只读整分支代码审查与全量 Critical/Important 缺陷修复；后端全量单测 1664 tests 0F/0E/17 外部环境跳过；MySQL 8.0 隔离库 `V20261225`/`R20261225` 正反向演练与 17 版本全链 11/11 零漂移，本地 `jiakao_yidiantong` 已同步至 `v20261225`；JAR 打包含 17 `V*.sql` / 0 `R*.sql`；前端全量 94 文件 / 1177 tests + Vite 4859 模块生产构建全绿；冻结资产 `vue/package.json`、`agent-graphs.yml`、`golden/v1` 0 diff）** |

> 说明：本报告中 Maven 命令按 `docs/refactor-specs/README.md` 通用字面格式书写；本机执行遵循 README §七的本地 Maven settings 约定，未将该本地配置写入任何源码、脚本或 CI 文件。

---

## 1. 验收标准矩阵（`AC-IM-01` – `AC-IM-08`）

| 验收编号 | 验收目标与交付摘要 | 核心实现与测试证据 | 结论 |
|---|---|---|---|
| `AC-IM-01` | **零越权隔离**：游客互聊、跨校教练私聊、无绑定且无进行中约车的非绑定学员/教练、驾校互聊、跨会话引用、越权/禁转卡片转发、只读归档会话发消息、晚入群查看入群前普通消息、退群后越过 `left_at_msg_id` 拉取新消息均被服务端拦截并返回 `403`。 | `ChatPermissionService`、`ChatForwardPolicy`、`ChatMessageService`、`ChatPermissionAndGuestClaimTest`（5/5）、`ChatMessageRichFeaturesTest`（8/8） | **PASS** |
| `AC-IM-02` | **游客路由与认领**：游客点击教练咨询自动路由至该教练所属驾校窗口并附带教练归属名片卡（`CARD_SCHOOL_INQUIRY`，防绕过驾校）；游客令牌采用 SHA-256 哈希落库，学员登录后自动认领游客会话（若学员已报名他校，他校旧咨询自动转为 `READ_ONLY`）。 | `ChatGuestSessionService`、`ChatConversationService`、`ChatGuestController`、`GuestInquiryWidget.vue`、`SchoolDiscoverySection.vue`、`Login.vue`、`ChatPermissionAndGuestClaimTest`、`ChatSiteIntegration.test.js` | **PASS** |
| `AC-IM-03` | **WS 一次性 Ticket 安全**：`POST /api/chat/ws-ticket` 签发 30 秒一次性 Ticket（Redis + 本地内存兜底），`ChatWsHandshakeInterceptor` 原子消费校验（二次复用、超时、伪造均拒绝握手），URL 全程零 JWT 暴露。 | `ChatWsTicketService`、`ChatWsHandshakeInterceptor`、`ChatWsConfig`、`SecurityConfig`、`vue/vite.config.js`、`deploy/nginx.conf`、`ChatWebSocketTicketAndRegistryTest`（4/4）、`AuthRegisterSecurityTest`（3/3） | **PASS** |
| `AC-IM-04` | **微信级实时交互**：支持文本、~150 原生 Emoji、24 枚内置驾考/日常原创 SVG 表情包（服务端白名单校验）、多标签页会话注册与 10s 离线宽限、在线绿点、输入中提示、2 分钟撤回及引用联动「原消息已撤回」、6 枚气泡表态、单聊已读与群聊已读人数/详情（排除晚入群者）、消息定位跳转与聊天记录检索。 | `ChatStickerCatalog`、`ChatWsSessionRegistry`、`ChatRealtimeBroadcaster`、`ChatWebSocketHandler`、`ChatMessageService`、`useChatSocket.js`、`stores/chat.js`、`ChatWorkspace.vue` 等 10 个组件、`ChatMessageRichFeaturesTest`（8/8）、`chatCore.test.js`（4/4）、`ChatWorkspace.test.js`（2/2） | **PASS** |
| `AC-IM-05` | **固定业务群自动同步与群精华置顶**：驾校入驻、教练入职、学员绑定/换教练/结业与阶段回调、约车启停、账号/驾校停用（停用驾校仅冻结驾校会话/游客咨询/教练群，保留教练↔学员教学通信）均自动同步成员活跃/只读水位与 WS 实时驱逐；支持 `@提及`（`[有人@我]`）、仅群主 `@所有人`、群公告，以及**群主将本人消息设为群精华并置顶显示（上限 5 条、晚入群可见可引用、撤回联动取消）**。 | `ChatGroupSyncService`、`ChatRelationshipEventListener`、`ChatGroupGovernanceService`、6 处低耦合 `ApplicationEventPublisher` 领域钩子、`ChatGroupSyncAndLifecycleTest`（5/5）、`ChatGroupEssenceAndAnnouncementTest`（4/4） | **PASS** |
| `AC-IM-06` | **业务卡片与双视角引用感知推荐**：服务端校验防伪造签发 4 类驾考卡片（`CARD_SCHOOL_INQUIRY`、`CARD_WRONG_QUESTION`、`CARD_APPOINTMENT`、`CARD_ENROLL_INVITE`）；打开会话 0-LLM 冷启动即出建议，对话与点击引用刷新双视角（`ASKER`/`RESPONDER`/`GROUP`）建议，通过 `HomeChatModelResolver` 3s 硬超时异步调用且入参严格脱敏，失败静默降级至规则建议。 | `ChatBusinessCardService`、`ChatContextSuggestionService`、`ChatBusinessCard.vue`、`WrongBook.vue`（问问教练）、`AppointmentList.vue`（联系教练/学员）、`ChatBusinessCardAndSuggestionTest`（4/4）、`ChatSiteIntegration.test.js`（5/5） | **PASS** |
| `AC-IM-07` | **平台个人化反馈闭环**：学员/教练/驾校按角色专属分类提交个人化反馈（保留正文原貌，系统快照严格脱敏无手机/身份证），形成类似微信「服务通知」卡片流；与 `AlertNotificationService`（`PLATFORM_FEEDBACK`）及 WS `FEEDBACK_NOTIFY` 双向联动，管理员顶栏铃铛抽屉与反馈收件箱实时提醒并支持状态流转/回复/办结与提交人反向通知。 | `FeedbackCategoryCatalog`、`PlatformFeedbackService`、`PlatformFeedbackController`、`AlertNotificationService`、`PlatformFeedbackView.vue`、`AlertCenterDrawer.vue`、`PlatformFeedbackServiceTest`（3/3）、`AlertNotificationAndSseTest`（6/6）、`ChatSiteIntegration.test.js` | **PASS** |
| `AC-IM-08` | **回归与迁移零漂移**：MySQL 8.0 隔离库完整演练 `V20261225` 正向 → `R20261225` 回滚（与 `v20261223` 零漂移）→ 重放成功；17 版本空库迁移与本地 `jiakao_yidiantong` 表/列/索引零漂移；后端全量单测、打包与前端全量 Vitest / Vite 生产构建全绿，既有 4 组菜单契约、提醒中心与 AI 功能零退化。 | `ChatAndFeedbackMigrationContractTest`（3/3）、`FlywayBaselineSchemaContractTest`（4/4）、`FlywayMySqlIntegrationTest`（4/4）、§2 全量回归实测记录 | **PASS** |

---

## 2. 最终全量验证实测（2026-12-26）

### 2.1 冻结资产零改动核验

| 验证项 | 字面命令 | 退出码 | 实测结果 |
|---|---|---:|---|
| 冻结文件零改动核验 | `git diff main..HEAD -- vue/package.json springboot/src/main/resources/agent-graphs.yml springboot/src/test/resources/golden/v1` | `0` | **空输出（0 行改动）**，确认前端零新增依赖、`agent-graphs.yml` 与 `golden/v1` 完整未动 |

### 2.2 后端与前端构建及全量回归门禁

| 验证项 | 工作目录与字面命令 | 退出码 | 实测结果 |
|---|---|---:|---|
| 后端全量单测 | `springboot/`：`mvn test` | `0` | **Tests run: 1664, Failures: 0, Errors: 0, Skipped: 17**（`01:40 min`；含整分支审查新增 11 项回归单测，全部 44 项 IM/反馈单测全绿，17 项跳过为受控外部 MySQL/真实模型 Key 门禁） |
| 后端生产打包与 JAR 核验 | `springboot/`：`mvn package -DskipTests` + `jar tf target/jiakao-ydt-server-1.0.0.jar \| Select-String db/migration` | `0` | **BUILD SUCCESS**；JAR 内精确包含 **17 份 `V*.sql`**（`V20260101` 至 `V20261225`）与 **0 份 `R*.sql`** |
| 前端全量单测 | `vue/`：`npm run test` | `0` | **Test Files 94 passed (94) \| Tests 1177 passed (1177)**（`89.18 s`，0 失败 / 0 跳过；含新增 `chatCore.test.js`、`ChatWorkspace.test.js`、`ChatSiteIntegration.test.js`、`ChatCodeReviewRegression.test.js` 及 `MainLayout.test.js` 34/34 4 组菜单契约全绿） |
| 前端生产构建 | `vue/`：`npm run build` | `0` | **✓ 4859 modules transformed, built in 33.90s**（零错误） |

### 2.3 真实 MySQL 8.0 迁移演练与零漂移校验

| 验证项 | 执行内容 / 字面命令 | 退出码 | 实测结果 |
|---|---|---:|---|
| 本地开发库 Flyway 迁移 | 使用 Flyway 11.7.2 将本地 `jiakao_yidiantong` 从 `v20261223` 增量迁移至 `v20261225` | `0` | `FLYWAY_LOCAL_SUCCESS=true EXECUTED=1 TARGET=20261225`（`00:00.475s`） |
| MySQL 8.0 隔离库正反向演练 + 17 版本全链零漂移校验 | `RUN_MYSQL_FLYWAY_TESTS=true` 下执行 `springboot/`：`mvn test -Dtest=FlywayBaselineSchemaContractTest,ChatAndFeedbackMigrationContractTest,FlywayMySqlIntegrationTest` | `0` | **Tests run: 11, Failures: 0, Errors: 0, Skipped: 0**（`19.825 s`；覆盖：① 隔离库 `v20261223` → `V20261225`（7 表均为 `utf8mb4_unicode_ci`）→ `R20261225` 回滚零漂移 → 重放 `V20261225`；② 空库 17 版本全链迁移至 `v20261225` 与本地 `jiakao_yidiantong` 表/列/索引零漂移；③ 存量库基线 `20261225` 增量升级模拟 `V20261226`；④ 校验和篡改与损坏 SQL fail-fast） |

---

## 3. 回滚与运维说明

1. **数据库回滚**：配对脚本 `database/migrations/R20261225__multi_role_im_and_feedback.sql` 仅按外键逆序删除本次新增的 7 张聊天与反馈表，对既有业务表零修改，已在 MySQL 8.0 隔离库实测无损回滚与幂等重放。
2. **本地部署代理**：开发态 `vue/vite.config.js` 已配置 `/api/ws`（`ws: true`）反向代理，生产态 `deploy/nginx.conf` 已增加 `/api/ws/` WebSocket Upgrade 及 `proxy_read_timeout 3600s` 路由。
3. **无 Redis 兼容**：`ChatStateStore` 在本地未启用 Redis 时自动回退为进程内并发存储，支持一次性 Ticket、限流与在线态管理。

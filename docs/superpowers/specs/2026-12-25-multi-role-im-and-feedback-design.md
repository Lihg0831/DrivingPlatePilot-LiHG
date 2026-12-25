# 多角色类微信双向通信、固定业务群与平台个人化反馈设计（v1.0）

- **日期**：2026-12-25
- **适用范围**：游客（`GUEST`）、学员（`STUDENT`）、教练（`COACH`）、驾校（`SCHOOL`）、管理员（`ADMIN`）全角色实时通信与平台反馈闭环
- **状态**：待最终审批（Design Doc v1.1，已完成独立架构评审复核）
- **规划数据库迁移**：`V20261225__multi_role_im_and_feedback.sql`（配套回滚 `R20261225__multi_role_im_and_feedback.sql`）

---

## 1. 背景与设计意图（Why）

驾考一点通已完成 v2.0 阶段 0–6 重构、四角色 Agent v2、站内实时预警中心（`biz_alert_notification` + `AlertSseHub`）以及首页只读数据库 AI 问答与动态推荐提示词。但在真实学车与驾校运营闭环中，**人与人之间仍存在通信壁垒**：

1. **招生转化断层**：游客在首页浏览驾校榜单与教练口碑后，只能盲填报名表或问 AI，无法直接向心仪驾校发起实时咨询；咨询完注册成学员后，咨询上下文也无法衔接。
2. **教学与校内协同割裂**：学员遇到高频错题或练车改期，无法在系统内直接与绑定教练沟通；教练无法在固定练车群里 `@所有人` 发约考安排并查看已读情况；同校教练与驾校管理员之间缺少即时协调渠道。
3. **平台意见反馈缺闭环**：学员、教练、驾校遇到驾校/教练服务问题、题库纠错、排班或资质申诉时，缺少面向平台管理员的个人化结构化通知反馈通道，管理员也缺少统一收件箱与实时提醒回执。

本次设计的总目标是：**在现有 Spring Boot 3.5.16 + Vue 3.5 单体架构内，基于 Spring 原生 WebSocket（一次性 Ticket 鉴权）构建一套严守五角色业务权限边界、具备微信级实时交互体验的双向沟通与固定业务群体系，同时打通驾考业务卡片直通、双视角上下文推荐提问以及面向管理员的通知式个人化反馈闭环。**

---

## 2. 目标、非目标与反目标

### 2.1 目标（Goals）
1. **五角色严密权限通信体系**：
   - 游客 ↔ 驾校实时招生咨询（含匿名 `guest_token` 鉴权、防刷限流、登录后一键认领转正）；游客在教练主页点咨询统一路由至该教练所属驾校招生窗口并附带「来自某教练主页」来源卡片；
   - 1v1 双向对话：已报名学员 ↔ 所属驾校、已绑定学员 ↔ 绑定教练、未报名学员 ↔ 公开驾校、教练 ↔ 所属驾校、同校教练 ↔ 同校教练；
   - 两类固定业务群：`SCHOOL_COACH_GROUP`（驾校-教练协同群）与 `COACH_STUDENT_GROUP`（教练-学员练车群），成员随业务关系自动入群与只读退群。
2. **Spring 原生 WebSocket 微信级实时体验**：
   - 一次性 30 秒 Ticket 握手鉴权（同时兼容登录用户与游客，JWT 永不出现在 URL）；
   - 实时收发消息、在线状态绿点（10 秒防闪断宽限）、对方正在输入中（`typing`）、单聊已读回执与群聊已读人数/未读名单、多标签页实时同步、断线重连增量补拉。
3. **类微信富交互能力**：
   - 消息引用回复（带防回表快照、点击引用跳转并高亮定位原消息、原消息撤回联动显示「原消息已撤回」）；
   - 原生 Unicode Emoji 选择器 + 2 套内置精选/驾考主题静态表情包；
   - 2 分钟内消息撤回、气泡快捷 Emoji 表态（👍/👌/❤️/🙏 等）、群内 `@提及`（会话列表 `[有人@我]` 标红）与群主 `@所有人`、群公告置顶横幅、**群精华消息置顶**（教练/驾校群主可将自己的关键消息设为群精华并置顶，新入群成员亦可直览精华要点）、会话内关键词/发送人/卡片检索、严格白名单校验内的消息转发。
4. **驾考业务卡片直通**：
   - 来源名片卡（驾校/教练主页发起咨询自动附带）、错题求助卡（从 `WrongBook.vue` 一键发给教练）、约车求助卡（从 `AppointmentList.vue` 一键发给教练/学员）、快捷报名邀请卡（驾校发给游客/未报名学员一键跳转预填报名）。
5. **双视角 + 引用感知的上下文智能推荐**：
   - 复用 `HomeChatSuggestionService` 的成熟治理范式：冷启动 0 LLM 开场白 + 对话后「规则优先 + 异步轻量 LLM（3 秒硬超时、0 重试、静默降级）」动态推荐；
   - 提问方（游客/学员）获得追问建议，接待方（驾校/教练）获得结合公开信息的快捷回复草稿；点击引用某条消息时动态切换为针对该句的定向建议。
6. **通知式个人化平台反馈闭环**：
   - 学员、教练、驾校向管理员发送类似「微信服务通知」的结构化个人化反馈单（按角色定制分类、紧急度、服务端自动附带脱敏身份画像）；
   - 管理员在工作台「平台反馈收件箱」查看、流转状态并发送官方回复通知；与现有站内提醒中心（`biz_alert_notification` + `AlertSseHub`）及聊天 WebSocket 双向联动实时弹窗与未读角标。

### 2.2 非目标（Non-Goals）
- 不接入外部短信、微信服务号、邮件推送或音视频通话（WebRTC）。
- 不支持用户自由建群、拉陌生人进群或游客间互聊、学员间 1v1 陌生私聊。
- 本期不支持用户自行上传本地 GIF/图片表情包或任意文件（避免本地无对象存储下的磁盘/审核负担，保留 `msg_type` 扩展位供二期接入）。
- 不拆微服务、不引入独立 Netty 网关、RocketMQ、OpenIM / WuKongIM 或黑盒第三方聊天 UI 框架。
- 不改动已冻结的 `golden/v1/` 评测资产、旧 Agent 运行历史契约及已有 `BizAiMessage` 锁定字段集。

### 2.3 反目标（Anti-Goals）
- **零越权通信**：绝不能仅凭前端传入的 `targetUserId`、`conversationId` 或 `replyToMsgId` 放行读写，所有会话创建、拉取、发消息、引用、转发、搜索、群公告操作均由服务端身份与关系表强制鉴权。
- **退群零偷看**：成员退群（如学员换教练/结业、教练停用）转只读后，绝不能拉取或收到退群时间点（`left_at_msg_id`）之后的新群消息。
- **零敏感泄露**：JWT、API Key、数据库存储的真实手机号、身份证号、SQL、完整 Prompt 严禁出现在 WebSocket URL、系统自动拼装的消息载荷/卡片/聊天头部、服务端日志或传给推荐模型的上下文中（**人类手工键入的聊天正文与平台反馈正文原样送达，不强行打码，仅在进入 AI 推荐模型与日志前脱敏**）。
- **零主流程阻塞**：WebSocket 广播、固定群事件同步、AI 上下文推荐失败或超时绝不得导致核心教学/报名/发消息事务回滚或返回 HTTP 500。

---

## 3. 运行约束与兼容声明

1. **本地开发资源策略**：本项目当前处于本地开发阶段，**取消原生产容器 `448m` 内存硬约束**（不强行限制线程池/WebSocket 会话数到极限低值），但仍须遵循良好工程纪律（有界线程池、连接超时清理、心跳保活、无内存泄漏）。既有 `CODEBUDDY.md` 其余安全、隐私、加性迁移、TDD 与分支协作红线全部继续遵守。
2. **Redis 可选优雅降级**：本地开发可能未启动 Redis（`application.yml` 默认 `spring.cache.type=simple`）。一次性 WS Ticket、在线状态表、游客频控均须抽象存储接口：**Redis 可用时优先走 Redis，不可用或未开启时自动回落进程内线程安全实现**，保证零配置即可本地跑通。
3. **MySQL 8 `utf8mb4` 兼容**：所有新表统一使用 `utf8mb4` + `utf8mb4_unicode_ci` 原生存储 4 字节 Emoji；后端所有摘要截断（会话最后消息预览、引用快照摘要）必须按 **Unicode 码点（`codePoints`）** 截断，严禁按 UTF-16 `char` 下标截断产生乱码。
4. **菜单分组契约保护**：[MainLayout.test.js](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/layout/MainLayout.test.js) 校验 4 个侧栏分组（`概览与智能` / `教学与招生` / `考试与题库` / `平台与治理`）。新增 `/app/messages` 路由归入现有 `概览与智能` 组，管理员反馈处理视图作为消息中心内建专属面板（或在同页切换），不破坏既有 4 组菜单契约。

---

## 4. 技术方案对比与已确认决策（Approaches）

| 决策维度 | 备选方案对比 | 最终决策 |
| :--- | :--- | :--- |
| **1. 实时通信协议与架构** | **方案 1（Spring 原生 `TextWebSocketHandler` + 一次性 Ticket + 轻量 JSON 帧 + REST 落库）**：服务端全掌控路由防越权，天然统一登录用户与匿名游客身份，零前端第三方协议库，浏览器 DevTools 排障直观。<br>**方案 2（Spring WebSocket + STOMP + `@stomp/stompjs`）**：需额外写 `ChannelInterceptor` 防客户端越权订阅 `/topic/*`，游客无 Spring `Principal` 适配繁琐，多引入前端协议依赖。<br>**方案 3（REST + 扩展现有 SSE）**：适合 448MB 极限内存，但缺失真全双工轻帧（输入中/高频已读）。<br>**方案 4（独立 Netty / Go IM 引擎）**：跨服务鉴权割裂，过度设计。 | **已确认采用方案 1**：Spring 原生 WebSocket + 一次性 Ticket + REST 事务落库 + WS 实时广播 |
| **2. 游客咨询教练规则** | **A（统一路由驾校附教练卡片）**：游客在教练页点咨询进入其所属驾校窗口并附来源教练名片，防止私下飞单且保障驾校统一响应。<br>**B（游客直聊教练）**：易产生飞单且教练教学期间难以及时响应匿名线索。 | **已确认采用 A** |
| **3. 表情包策略** | **A（原生 Emoji + 内置精选/驾考主题静态表情包）**：零对象存储依赖、零审核风险、秒级加载。<br>**B（用户自定义上传 GIF/图片）**：需持久化存储卷/OSS 与图片安全审核。 | **已确认采用 A**（数据模型保留扩展位） |
| **4. 沟通覆盖与群聊** | **A（全覆盖）**：1v1 双向对话 + 游客招生咨询 + 同校教练互聊 + 固定业务群（驾校-教练群、教练-学员群）+ 平台个人化反馈通知。<br>**B（仅 1v1）**：缺群通知与团队协同体验。 | **已确认采用 A**（全部 5 项松绑增强能力 + 群精华消息置顶纳入本次设计） |
| **5. 学员↔同校非绑定教练约车沟通** | **A（进行中预约临时通行）**：平时 1v1 仅限绑定教练；若存在 `BOOKED`/`CHECKED_IN` 状态预约，临时允许 1v1 沟通并发送 `CARD_APPOINTMENT`，全部预约完结/取消后自动转只读。<br>**B（仅绑定教练）**：约车列表中非绑定教练完全不可联系。 | **已确认采用 A**（兼容现有 `AppointmentCommandService` 同校约车机制且防挖角） |
| **6. 固定群历史可见与精华置顶** | **A（纯微信入群水位 + 群精华置顶）**：新成员仅见入群后消息且不计入旧消息已读分母；群主（教练/驾校）可将自己发出的消息设为「群精华」置顶，所有活跃群成员含新入群者均可直览精华。<br>**B（全量历史可见）**：新成员能看到全部旧闲聊。 | **已确认采用 A** |
| **7. 人类手打正文的联系方式脱敏** | **A（系统字段/日志/AI 上下文 100% 脱敏，人类手打正文原样送达）**：满足约上车点留电话与反馈账号问题的真实需求。<br>**B（写库强制打码）**：连手打电话也替换为 `[已隐藏]`。 | **已确认采用 A** |
| **8. 前端聊天工作台实现** | **A（基于现有 Tailwind v4 + Element Plus / Reka UI 自研轻量三栏组件，参考 MallChatWeb / HuLa 交互）**：与现有工作台浅色/暗色主题无缝融合，可自由定制业务卡片、引用跳转、上下文推荐条与服务通知流。<br>**B（引入 `vue-advanced-chat` 等黑盒组件）**：定制角色徽章、卡片与平台反馈通知成本高于自研。 | **采用 A**（自研轻量组件，零重型黑盒依赖） |

---

## 5. 五角色通信权限矩阵、身份抽象与群同步机制

### 5.1 统一参与者身份抽象（`ChatIdentity`）
服务端为登录用户与匿名游客提供统一身份值对象，杜绝两套平行逻辑：
```text
ChatIdentity {
  ParticipantType type;    // USER | GUEST
  Long userId;             // type=USER 时非空 (sys_user.id)
  Long guestSessionId;     // type=GUEST 时非空 (biz_chat_guest_session.id)
  String roleCode;         // GUEST | STUDENT | COACH | SCHOOL | ADMIN
  Long schoolId;           // 所属驾校ID（游客、未报名学员、管理员为 null）
  String displayName;      // 脱敏昵称（游客为 "访客#XXXX"）
}
// 唯一路由键：USER:{userId} 或 GUEST:{guestSessionId}
```

### 5.2 五角色 5×5 双向通信矩阵（服务端强鉴权真相表）

| 发起方 \ 目标方 | 游客 (`GUEST`) | 学员 (`STUDENT`) | 教练 (`COACH`) | 驾校 (`SCHOOL`) | 管理员 (`ADMIN`) |
| :--- | :--- | :--- | :--- | :--- | :--- |
| **游客** | ❌ 禁止 | ❌ 禁止 | 🔀 **路由至所属驾校**：传 `coachId` 时服务端校验教练启用且所属驾校 `status=1`，打开/复用与该驾校的 `GUEST_INQUIRY` 会话并附发 `CARD_SCHOOL_INQUIRY(coachId)` | ✅ **允许**：向任意 `sys_school.status=1` 的驾校发起 `GUEST_INQUIRY` 会话 | ❌ 禁止（引导使用首页 AI 问答） |
| **学员** | ❌ 禁止 | ❌ 禁止 1v1 私聊（仅在所属**教练-学员练车群**内共同交流） | ✅ **分两类**：<br>1. **已绑定教练**（`sys_student.coach_id` 且账号启用）：随时 1v1 `DIRECT` + 自动加入「该教练练车群」；<br>2. **同校非绑定约车教练**：双方存在进行中预约（`biz_appointment.status IN ('BOOKED','CHECKED_IN')`）期间允许临时 1v1 `DIRECT` 沟通与发 `CARD_APPOINTMENT`；全部预约变为 `COMPLETED`/`CANCELLED` 后自动转 `READ_ONLY`（再次预约自动恢复 `ACTIVE`） | ✅ **分两类**：<br>1. 已报名学员：仅限**所属驾校**（`sys_student.school_id`）；<br>2. 未报名学员（`school_id IS NULL`）：可向任意 `status=1` 公开驾校发起 `DIRECT` 招生咨询 | 📨 仅走**平台个人化反馈通知**（不建普通私聊） |
| **教练** | ❌ 禁止主动发起 | ✅ **本人名下学员**（`sys_student.coach_id = 本教练id`）随时 1v1 + 「本人练车群」；以及**存在进行中预约（`BOOKED`/`CHECKED_IN`）的同校学员**临时 1v1（预约完结/取消后自动转只读），严禁私聊无绑定且无有效预约的他组学员 | ✅ 仅限**同校其他启用教练**（`sys_coach.school_id` 相同）1v1 `DIRECT` + 「本校教练协同群」 | ✅ 仅限**所属驾校**（`sys_coach.school_id`）1v1 `DIRECT` + 「本校教练协同群」 | 📨 仅走**平台个人化反馈通知** |
| **驾校** | ✅ 仅可**被动回复**已向本校发起咨询的游客会话（支持发「快捷报名邀请卡」） | ✅ 仅限**本校学员**（`sys_student.school_id = 本校id`）及**主动咨询过本校的未报名学员** | ✅ 仅限**本校教练**（`sys_coach.school_id = 本校id`）1v1 `DIRECT` + 「本校教练协同群」 | ❌ 禁止（同行驾校隔离） | 📨 仅走**平台个人化反馈通知** |
| **管理员** | ❌ 无需直接沟通 | ✅ 回复其平台反馈通知（状态流转 + 官方通知卡片） | ✅ 回复其平台反馈通知 | ✅ 回复其平台反馈通知 | ✅ 可选：多管理员账号间 1v1 `DIRECT` 协同 |

### 5.3 会话唯一键（`relation_key`）规范（防并发重复建会话）
- 1v1 登录双方：`DIRECT:U{minUserId}:U{maxUserId}`（确保 A 找 B 与 B 找 A 命中同一条唯一记录）
- 游客咨询驾校：`GUEST_INQ:G{guestSessionId}:S{schoolId}`
- 驾校-教练固定群：`GROUP_SC:S{schoolId}`（群主 `OWNER` 为驾校账号 `sys_school.user_id`，成员为本校全部启用教练）
- 教练-学员固定群：`GROUP_CS:C{coachId}`（群主 `OWNER` 为教练账号 `sys_coach.user_id`，成员为该教练名下所有在学 `learning_stage < 5` 且启用的学员）

### 5.4 游客匿名会话、频控与登录后无缝认领
1. **签发与存储**：游客首次在首页点「在线咨询」，前端调 `POST /api/chat/guest/session` 获取明文 `guestToken`（32 字节安全随机 Base64URL）与脱敏昵称 `访客#XXXX`；数据库仅存 `SHA-256(guestToken)`（与 `biz_mock_exam_session` 同规范），前端存 `localStorage`（键 `ydt.chat.guest.v1`），后续 REST 请求放自定义头 `X-Guest-Token`。
2. **防滥用频控**：按 `IP` + `guestSessionId` 双维度限流（每分钟 ≤ 10 条消息、单个游客最多同时开启 5 家驾校咨询、单条消息 ≤ 500 字）；7 天无新消息的游客会话后台定时/访问时标记 `CLOSED`（仍可只读查看）。
3. **注册/登录无缝认领（Claim）**：
   - 登录页 [Login.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/views/Login.vue) 或学员注册登录成功后，若浏览器存在 `ydt.chat.guest.v1`，前端静默调用 `POST /api/chat/guest/claim`（携带 JWT + `guestToken`）；
   - **仅 `STUDENT` 角色可执行认领**（避免教练/驾校/管理员测试登录误领游客记录）；
   - 认领事务处理（含跨校咨询隔离裁决）：
     - 将 `biz_chat_guest_session.claimed_user_id = currentUserId`、`claimed_at = NOW()`；
     - 遍历该游客的所有 `GUEST_INQUIRY` 会话：
       - 若学员**未报名**（`sys_student.school_id IS NULL`）或该会话目标驾校等于学员已报名驾校（`conv.school_id == student.school_id`）：若学员尚未与该驾校建立 `DIRECT` 会话，原地升级会话 `conv_type = DIRECT`、`relation_key = DIRECT:U{min}:U{max}` 并把 `GUEST` 参与人过户为 `USER` 参与人，插入系统提示「游客咨询已关联至当前学员账号」；若已存在 `DIRECT` 会话，将旧游客会话置 `CLOSED` 只读保留；
       - 若学员**已报名其他驾校**（`student.school_id != NULL && conv.school_id != student.school_id`）：将游客参与人过户为 `USER` 且直接把该会话置为 `READ_ONLY`（仅保留历史咨询记录供翻看，严禁跨校继续发送新消息），插入系统提示「您已报名其他驾校，当前咨询会话已转为只读归档」。

### 5.5 固定业务群自动同步与关系变更只读机制
采用**“领域事件实时同步 + 会话列表打开时幂等自检校准”双保险策略**，确保哪怕是存量老数据或直接改库也能自动补建并保持成员一致：

| 业务写路径 / 领域事件 | 同步动作 |
| :--- | :--- |
| **驾校入驻**（`SchoolCommandService.create` / `AuthService.registerSchool`） | 幂等创建 `GROUP_SC:S{schoolId}`，驾校账号设为 `OWNER` |
| **教练入职**（`UserCommandService.createCoach` / `AuthService.registerCoach`） | 加入 `GROUP_SC:S{schoolId}`；幂等创建 `GROUP_CS:C{coachId}` 并设教练为 `OWNER` |
| **学员报名/分配教练**（`StudentPortalService.enroll` / `UserCommandService.createStudent` — 复用现有 `StudentCoachAssignedEvent`） | 将学员加入 `GROUP_CS:C{coachId}`（记录当前群最新消息 ID 为 `joined_at_msg_id`）；若此前在旧教练群中，旧群成员置 `READ_ONLY_LEFT` + 记录 `left_at_msg_id`；**将其此前与非本校其他驾校建立的 `DIRECT` 招生咨询会话全部切为 `READ_ONLY`**（留档禁发），与旧教练 1v1 若无进行中预约切为 `READ_ONLY` |
| **约车状态变更**（`AppointmentCommandService.create` / `updateStatus`） | 学员预约同校非绑定教练（`BOOKED`）时，若双方存在旧 `READ_ONLY` 1v1 会话则自动恢复为 `ACTIVE`；当预约变为 `COMPLETED`/`CANCELLED` 且双方不再存在任何 `BOOKED`/`CHECKED_IN` 预约且非绑定师徒关系时，将双方 1v1 会话自动切为 `READ_ONLY` 并插入系统提示「本次约车已完成，如需继续沟通可重新预约或联系绑定教练」 |
| **学员结业 / 阶段回调**（`StudentRosterController.updateLearningStage` / `ExamRegistrationCommandService.updateStatus` 科四通过） | 推进至 `stage = 5` 时：将学员在 `GROUP_CS:C{coachId}` 标记为 `READ_ONLY_LEFT`（记录 `left_at_msg_id`），群内发系统提示「学员 XXX 已顺利结业」，1v1 保持可读/可致谢；若管理员/驾校将阶段从 `5` 调回 `1–4`：自检校准恢复其为群 `ACTIVE` 成员，**同时将 `joined_at_msg_id` 更新为重入群时的最新消息 ID、清空 `left_at_msg_id`**（遵循纯微信原则，不暴露离群空窗期消息） |
| **用户账号停用/重启用**（`UserCommandService.updateStatus`） | 停用（`status = 0`）：立即断开该用户全部 WebSocket 连接；其关联 1v1 切为 `READ_ONLY`，所属群成员置 `READ_ONLY_LEFT`（记录 `left_at_msg_id`）；重启用（`status = 1`）：按当前真实关系自检恢复 1v1 与群 `ACTIVE` 成员资格（重入群刷新 `joined_at_msg_id` 为当前最新消息 ID） |
| **驾校停用/重启用**（`SchoolCommandService.update` — 工程裁决） | 停用（`sys_school.status = 0`）：**仅冻结驾校账号本人范围**——断开 `sys_school.user_id` 全部 WebSocket，将本校所有 `GUEST_INQUIRY`、含驾校账号的 1v1 与 `SCHOOL_COACH_GROUP` 切为 `READ_ONLY`；**不冻结本校启用教练与在训学员的 1v1 及 `COACH_STUDENT_GROUP`**（与现有代码保持一致，保障在训学员完成既有预约与教学）。重新启用（`status = 1`）后自检恢复 |

> **纯微信群水位隔离 + 群精华置顶例外铁律**：
> 1. **新成员入群隔离（`joined_at_msg_id`）**：活跃成员查询普通群消息或检索群历史时，SQL 强制附加条件 `AND id > participant.joined_at_msg_id`（首次建群创建初始成员时 `joined_at_msg_id = 0`）；群聊消息已读人数分母（`totalMembers`）与未读名单统计**仅包含 `joined_at_msg_id < msg.id` 且当时在群的成员**，新入群者不背负历史旧消息的未读债；
> 2. **退群只读隔离（`left_at_msg_id`）**：当 `membership_status = 'READ_ONLY_LEFT'` 时，广播新消息跳过此人；查询与检索 SQL 强制附加 `AND id > participant.joined_at_msg_id AND id <= participant.left_at_msg_id`；发消息/表态/发公告/设精华一律返回 `403`；
> 3. **群精华置顶特权**：群主（教练/驾校）将自己发出的未撤回消息设为「群精华并置顶」（单群最多置顶 5 条）后，通过专属查询 `GET /api/chat/conversations/{id}/essences` 返回给该群全部 **`ACTIVE` 成员（含晚入群的新学员/新教练）** 展示在群聊顶部精华栏，完美兼顾“不看历史闲聊”与“不错过教练干货要点”。退群成员（`READ_ONLY_LEFT`）仅能看到 `id <= left_at_msg_id` 的精华消息。

---

## 6. Spring 原生 WebSocket 与一次性 Ticket 协议设计

### 6.1 依赖与端点配置
- 后端 `springboot/pom.xml` 新增：`org.springframework.boot:spring-boot-starter-websocket`（版本由 `spring-boot-starter-parent:3.5.16` 托管）。
- 端点路径：`/ws/chat`（受 `server.servlet.context-path=/api` 影响，实际路径为 `/api/ws/chat`）。
- Nginx（[nginx.conf](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/deploy/nginx.conf) 与 `vite.config.js` 开发代理）：同步开启 `/api/ws/` 的 `ws: true`（Vite）与 `Upgrade / Connection` 转发头（Nginx），确保本地 `npm run dev` 与打包预览全通。

### 6.2 一次性 Ticket 鉴权流程（安全无 JWT 泄露）
```text
客户端 (登录JWT 或 X-Guest-Token)
  │ 1. POST /api/chat/ws-ticket
  ▼
ChatWsTicketService
  │ 校验身份有效(JWT未吊销/账号启用 或 guestToken有效未过期)
  │ 生成 32 字节随机 ticket，存入 Redis(TTL=30s) 或本地 ConcurrentHashMap(TTL=30s)
  │ 返回 { ticket, expiresInSec: 30, wsPath: "/api/ws/chat" }
  ▼
客户端
  │ 2. new WebSocket("ws://host/api/ws/chat?ticket=" + ticket)
  ▼
ChatWsHandshakeInterceptor (beforeHandshake)
  │ 原子消费 ticket (GETDEL / map.remove + 校验过期)，单次有效立即失效！
  │ 将 ChatIdentity 写入 WebSocketSession.attributes
  │ 若 ticket 无效/已消费/已过期 -> 直接拒绝握手 (401)
  ▼
ChatWebSocketHandler (afterConnectionEstablished)
  │ 注册会话到 ChatWsSessionRegistry (支持同用户多标签页)
  │ 更新在线态并通知活跃联系人 PRESENCE_CHANGED(online=true)
  │ 推送 CONNECTED 帧（含服务器时间戳与当前总未读数）
```

### 6.3 上下行 JSON 协议帧规范
统一报文壳：`{ "type": "EVENT_TYPE", "reqId": "可选UUID", "convId": 123, "ts": 1766666400000, "data": { ... } }`

| 方向 | `type` | 用途与 `data` 核心字段 |
| :--- | :--- | :--- |
| **C → S** | `PING` | 心跳保活（每 25 秒一次） |
| **C → S** | `TYPING_START` / `TYPING_STOP` | 正在输入状态（`convId`）；服务端校验为该会话活跃成员后，3 秒限频转发给其他在线成员（群聊超过 20 人时可静默忽略防广播风暴） |
| **C → S** | `MARK_READ` | 快速标记已读（`convId`, `lastReadMsgId`），等价于调用已读 REST 接口并触发已读回执推送 |
| **S → C** | `CONNECTED` / `PONG` | 建连确认与心跳响应 |
| **S → C** | `MSG_NEW` | 新消息广播（完整 `ChatMessageVO` + 最新 `conversation` 摘要 + `unreadCount` + `mentionUnreadCount`），同时回推给发送者其他已打开标签页 |
| **S → C** | `MSG_RECALLED` | 消息撤回同步（`convId`, `msgId`, `recalledByName`, `recalledAt`） |
| **S → C** | `MSG_REACTION_UPDATED` | 气泡表态变化（`convId`, `msgId`, `reactions: [{emoji, count, reactedByMe, sampleNames}]`） |
| **S → C** | `READ_RECEIPT` | 已读同步：单聊带 `peerLastReadMsgId`；群聊带 `msgReadCounts: [{msgId, readCount, totalMembers}]`；同时多端同步发送者自身未读清零 |
| **S → C** | `TYPING` | 对方正在输入（`convId`, `senderName`, `active: true/false`） |
| **S → C** | `PRESENCE_CHANGED` | 联系人上下线（`identityKey`, `online: true/false`, `lastSeenAt`）；下线设 10 秒延迟宽限，页面刷新不抖动 |
| **S → C** | `CONV_UPDATED` | 会话变更通知（新群建立、群公告更新、成员入群/退群、会话切只读） |
| **S → C** | `FEEDBACK_NOTIFY` | 平台个人化反馈有新提交/管理员新回复/状态变更（`feedbackId`, `title`, `status`, `preview`, `unreadFeedbackCount`） |

> **关键一致性设计**：发消息、撤回、表态、发群公告、转发均走 **HTTP REST 接口执行事务落库**，事务提交成功后（`@TransactionalEventListener` 或事务外立即触发）调用 `ChatRealtimeBroadcaster` 经由 WebSocket 推送给所有在线参与人（包含发送者的其他标签页）。断线重连后前端自动调 `GET /api/chat/conversations/{id}/messages?afterId=...` 补拉离线期间遗漏的消息，确保 **0 丢消息、0 重复消息**。

---

## 7. 数据库加性迁移设计（`V20261225` & `R20261225`）

全部新表采用 `ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci`，严格 additive-only，不修改已有表字段。

### 7.1 `biz_chat_guest_session`（游客匿名会话表）
| 列名 | 类型 | 说明 |
| :--- | :--- | :--- |
| `id` | `bigint PK AUTO_INCREMENT` | 游客会话主键 |
| `token_hash` | `char(64) NOT NULL UNIQUE` | `SHA-256(guestToken)` 十六进制 |
| `display_name` | `varchar(32) NOT NULL` | 脱敏展示名（如 `访客#8A2F`） |
| `client_ip_hash` | `char(64) NULL` | 脱敏 IP 哈希（仅用于频控审计） |
| `claimed_user_id` | `bigint NULL` | 注册登录后认领归属的 `sys_user.id` |
| `claimed_at` | `datetime NULL` | 认领时间 |
| `last_active_time` | `datetime NOT NULL` | 最近活跃时间 |
| `expire_time` | `datetime NOT NULL` | 过期时间（默认最后活跃 + 7 天） |
| `create_time` | `datetime NOT NULL DEFAULT CURRENT_TIMESTAMP` | 创建时间 |
- 索引：`uk_guest_token_hash(token_hash)`、`idx_guest_claimed_user(claimed_user_id)`、`idx_guest_expire(expire_time)`。

### 7.2 `biz_chat_conversation`（聊天会话主表）
| 列名 | 类型 | 说明 |
| :--- | :--- | :--- |
| `id` | `bigint PK AUTO_INCREMENT` | 会话主键 |
| `conv_type` | `varchar(32) NOT NULL` | `DIRECT` / `GUEST_INQUIRY` / `SCHOOL_COACH_GROUP` / `COACH_STUDENT_GROUP` |
| `relation_key` | `varchar(96) NOT NULL UNIQUE` | 唯一关系键（防重复建会话） |
| `title` | `varchar(128) NULL` | 群聊名称（1v1 动态按对方展示，可空） |
| `school_id` | `bigint NULL` | 所属驾校 ID（便于范围审计与查询） |
| `coach_id` | `bigint NULL` | 教练群对应 `sys_coach.id` |
| `status` | `varchar(16) NOT NULL DEFAULT 'ACTIVE'` | `ACTIVE` / `READ_ONLY` / `CLOSED` |
| `announcement` | `varchar(512) NULL` | 群置顶公告正文（仅群聊） |
| `announcement_updated_by` | `bigint NULL` | 公告更新人 `sys_user.id` |
| `announcement_updated_at` | `datetime NULL` | 公告更新时间 |
| `last_msg_id` | `bigint NULL` | 最新一条消息 ID |
| `last_msg_preview` | `varchar(160) NULL` | 最新消息脱敏预览（按码点截断） |
| `last_msg_time` | `datetime NULL` | 最新消息时间（会话列表主排序键） |
| `create_time` / `update_time` | `datetime NOT NULL` | 创建与更新时间 |
- 索引：`uk_chat_conv_relation(relation_key)`、`idx_chat_conv_school(school_id, conv_type)`、`idx_chat_conv_last_time(last_msg_time)`。

### 7.3 `biz_chat_participant`（会话参与人表）
| 列名 | 类型 | 说明 |
| :--- | :--- | :--- |
| `id` | `bigint PK AUTO_INCREMENT` | 主键 |
| `conversation_id` | `bigint NOT NULL` | 会话 ID |
| `identity_type` | `varchar(16) NOT NULL` | `USER` / `GUEST` |
| `user_id` | `bigint NOT NULL DEFAULT 0` | `USER` 时为 `sys_user.id`，`GUEST` 时为 `0`（避免 MySQL 唯一索引 NULL 失效！） |
| `guest_session_id` | `bigint NOT NULL DEFAULT 0` | `GUEST` 时为 `biz_chat_guest_session.id`，`USER` 时为 `0` |
| `role_code` | `varchar(32) NOT NULL` | `GUEST` / `STUDENT` / `COACH` / `SCHOOL` / `ADMIN` |
| `member_role` | `varchar(16) NOT NULL DEFAULT 'MEMBER'` | `OWNER`（群主）/ `MEMBER` |
| `membership_status` | `varchar(24) NOT NULL DEFAULT 'ACTIVE'` | `ACTIVE` / `READ_ONLY_LEFT` |
| `joined_at_msg_id` | `bigint NOT NULL DEFAULT 0` | 纯微信入群可见起始水位（仅可看 `id > joined_at_msg_id` 的普通群消息；1v1 与群主初始建群为 `0`） |
| `left_at_msg_id` | `bigint NULL` | 退群/只读隔离上限水位（仅可看 `<=` 此 ID 的消息；恢复活跃时清空） |
| `unread_count` | `int NOT NULL DEFAULT 0` | 未读消息数 |
| `mention_unread_count` | `int NOT NULL DEFAULT 0` | 未读 `@我` / `@所有人` 计数 |
| `last_read_msg_id` | `bigint NOT NULL DEFAULT 0` | 本人已读最大消息 ID（单聊/群聊已读统计依据） |
| `pinned` | `tinyint NOT NULL DEFAULT 0` | 是否置顶 |
| `muted` | `tinyint NOT NULL DEFAULT 0` | 是否免打扰 |
| `joined_at` / `update_time` | `datetime NOT NULL` | 加入与更新时间 |
- 索引：`uk_chat_part_conv_identity(conversation_id, identity_type, user_id, guest_session_id)`、`idx_chat_part_user(identity_type, user_id, membership_status)`、`idx_chat_part_guest(identity_type, guest_session_id)`。

### 7.4 `biz_chat_message`（聊天消息表）
| 列名 | 类型 | 说明 |
| :--- | :--- | :--- |
| `id` | `bigint PK AUTO_INCREMENT` | 消息自增主键（天然作会话内有序序号） |
| `conversation_id` | `bigint NOT NULL` | 所属会话 ID |
| `client_msg_id` | `varchar(64) NOT NULL` | 客户端幂等 UUID |
| `sender_identity_type` | `varchar(16) NOT NULL` | `USER` / `GUEST` / `SYSTEM` |
| `sender_user_id` | `bigint NULL` | 发送人 `sys_user.id` |
| `sender_guest_session_id` | `bigint NULL` | 发送人游客会话 ID |
| `sender_role` | `varchar(32) NOT NULL` | 发送时角色快照 |
| `sender_name_snapshot` | `varchar(64) NOT NULL` | 发送时脱敏显示名快照 |
| `msg_type` | `varchar(32) NOT NULL` | `TEXT` / `STICKER` / `CARD_SCHOOL_INQUIRY` / `CARD_WRONG_QUESTION` / `CARD_APPOINTMENT` / `CARD_ENROLL_INVITE` / `SYSTEM_TIP` |
| `content` | `text NULL` | 文本内容（`utf8mb4` 原生支持 Emoji，≤ 1000 码点） |
| `payload_json` | `json NULL` | 表情包或业务卡片结构化载荷 |
| `reply_to_msg_id` | `bigint NULL` | 被引用的同会话消息 ID |
| `reply_snapshot_json` | `json NULL` | 引用快照 `{msgId, senderName, msgType, summary}` |
| `mention_user_ids_json` | `json NULL` | 群聊 `@` 的 `userId` 数组（`[12, 18]`） |
| `mention_all` | `tinyint NOT NULL DEFAULT 0` | 是否 `@所有人`（仅群主 `OWNER` 可设为 1） |
| `is_pinned_essence` | `tinyint NOT NULL DEFAULT 0` | 是否为群精华置顶消息（0/1，仅群主可将自己发出的未撤回非系统消息设为精华，单群上限 5 条） |
| `pinned_essence_by` | `bigint NULL` | 设精华操作人 `sys_user.id` |
| `pinned_essence_at` | `datetime NULL` | 设精华时间（精华栏按此倒序置顶） |
| `recalled` | `tinyint NOT NULL DEFAULT 0` | 是否已撤回（0/1；撤回时自动清零 `is_pinned_essence`） |
| `recalled_at` | `datetime NULL` | 撤回时间 |
| `create_time` | `datetime NOT NULL DEFAULT CURRENT_TIMESTAMP` | 发送时间 |
- 索引：`uk_chat_msg_client_id(conversation_id, client_msg_id)`、`idx_chat_msg_conv_id(conversation_id, id)`、`idx_chat_msg_reply(reply_to_msg_id)`、`idx_chat_msg_conv_essence(conversation_id, is_pinned_essence, pinned_essence_at)`。

### 7.5 `biz_chat_message_reaction`（气泡快捷 Emoji 表态表）
| 列名 | 类型 | 说明 |
| :--- | :--- | :--- |
| `id` | `bigint PK AUTO_INCREMENT` | 主键 |
| `conversation_id` | `bigint NOT NULL` | 会话 ID |
| `message_id` | `bigint NOT NULL` | 消息 ID |
| `identity_type` | `varchar(16) NOT NULL` | `USER` / `GUEST` |
| `user_id` | `bigint NOT NULL DEFAULT 0` | 登录用户 ID |
| `guest_session_id` | `bigint NOT NULL DEFAULT 0` | 游客会话 ID |
| `emoji_code` | `varchar(16) NOT NULL` | 白名单表态 Emoji（`👍`/`👌`/`❤️`/`🙏`/`🎉`/`❓`） |
| `create_time` | `datetime NOT NULL DEFAULT CURRENT_TIMESTAMP` | 表态时间 |
- 索引：`uk_chat_reaction_unique(message_id, identity_type, user_id, guest_session_id, emoji_code)`、`idx_chat_reaction_conv_msg(conversation_id, message_id)`。

### 7.6 `biz_platform_feedback` 与 `biz_platform_feedback_reply`（平台个人化反馈通知表）
- `biz_platform_feedback`：
  - `id`、`submitter_user_id`、`submitter_role`（`STUDENT`/`COACH`/`SCHOOL`）、`school_id`（可空）、`category`（角色定制分类码）、`urgency`（`INFO`/`NORMAL`/`URGENT`）、`title`（≤ 100 字）、`content`（≤ 1000 字）、`context_snapshot_json`（服务端自动附带的脱敏画像快照：学校名/学习阶段/擅长科目或关联业务卡片）、`status`（`SUBMITTED`/`IN_PROGRESS`/`REPLIED`/`RESOLVED`）、`unread_by_admin`（`tinyint`）、`unread_by_submitter`（`tinyint`）、`latest_reply_preview`、`latest_reply_at`、`resolved_at`、`create_time`、`update_time`。
  - 索引：`idx_fb_submitter_time(submitter_user_id, update_time)`、`idx_fb_admin_status_urgency(status, urgency, update_time)`。
- `biz_platform_feedback_reply`：
  - `id`、`feedback_id`、`sender_user_id`、`sender_role`（`ADMIN` 或发起人原角色）、`sender_name_snapshot`、`content`（≤ 1000 字）、`status_after`（本次操作流转后的状态）、`create_time`。
  - 索引：`idx_fb_reply_feedback(feedback_id, id)`。

> **既有提醒中心复用**：`biz_alert_notification` 无需修改表结构，仅在应用层扩展 `alert_type = 'PLATFORM_FEEDBACK'` 与 `ADMIN` 角色可查询自身收到的反馈提醒，保持 100% 兼容。

---

## 8. 富交互、表情包与业务卡片规范

### 8.1 消息引用与定位
1. **写路径防越权**：发送携带 `replyToMsgId` 的消息时，服务端必须校验被引用消息存在、属于同一 `conversationId`、对当前发送者可见（`id > joined_at_msg_id` 或为当前活跃群的置顶精华 `is_pinned_essence = 1`）、未超过退群只读水位、且未撤回；然后由服务端生成 `reply_snapshot_json`（禁止直接信任前端传入的引用文案，防伪造他人发言！）。
2. **撤回联动**：原消息在 2 分钟内被发送人撤回后，消息列表接口及 WS 推送对该 `replyToMsgId` 关联展示自动返回 `replyRecalled: true`，前端渲染为灰色斜体「原消息已撤回」。
3. **点击跳转**：点击气泡内引用条时，若目标 `msgId` 已在当前 DOM 列表中，平滑滚动居中并触发 1.5s 高亮脉冲动画；若不在当前屏内，调用 `GET /api/chat/conversations/{id}/messages/around/{msgId}` 拉取目标消息前后各 15 条上下文并定位高亮。

### 8.2 原生 Emoji 与内置精选/驾考主题表情包
- **原生 Emoji**：前端内置零重型依赖的轻量分组选择器（最近使用 + 表情笑脸 + 手势互动 + 驾考与交通常用符号，共 ~150 枚），支持点击在光标位置插入。
- **内置精选表情包**：前后端共享静态白名单目录（`ChatStickerCatalog.java` + `stickerCatalog.js`），消息体 `payload_json = {"packCode":"driving_pack","stickerCode":"pass_first_try","label":"一把过"}`：
  - `driving_pack`（驾考专属 12 枚，原创轻量矢量 SVG/WebP）：`一把过`、`科二稳了`、`倒库不压线`、`教练求带`、`预约练车`、`刷题冲刺`、`考前拜拜`、`顺利拿证`、`心态稳住`、`已阅收到`、`辛苦教练`、`满分通过`；
  - `daily_pack`（日常高频 12 枚）：`收到点赞`、`加油冲鸭`、`谢谢啦`、`比心`、`在路上`、`没问题`、`稍等一下`、`疑惑问号`、`开心撒花`、`握手合作`、`抱拳致谢`、`晚安好梦`。
- 服务端严格校验 `packCode + stickerCode` 必须在白名单内，禁止任意外链 URL 注入。

### 8.3 驾考业务卡片（服务端查库签发，防伪造）
| `msg_type` | 允许发送者 | 客户端传参 | 服务端组装的 `payload_json`（脱敏） | 点击卡片动作 |
| :--- | :--- | :--- | :--- | :--- |
| `CARD_SCHOOL_INQUIRY` | `GUEST` / 未报名 `STUDENT` | `{schoolId, coachId?}` | 驾校简称、城市、C1/C2 价格、营业时间；若从教练页发起，附加教练昵称与擅长科目（「来自张教练主页咨询」） | 展开驾校/教练概要 |
| `CARD_WRONG_QUESTION` | `STUDENT`（仅在与教练/驾校/练车群会话中） | `{questionId}` | 科目、题型、章节、题干前 80 码点、选项与标准答案标记（不暴露他人数据） | 弹窗展开完整题干与解析，教练可一键「引用该题回复」 |
| `CARD_APPOINTMENT` | `STUDENT` / `COACH` | `{appointmentId}`（须归属本人） | 预约科目（科二/科三）、预约时间、当前状态中文、双方昵称 | 跳转 `/app/appointments` 并定位 |
| `CARD_ENROLL_INVITE` | `SCHOOL`（仅在游客或未报名学员会话中） | `{remark?}`（学校 ID 强制取自当前驾校账号） | 驾校名、C1/C2 价格、邀请语、目标驾校 ID | 游客点击跳 `/register?enrollSchoolId=X`（注册后直达预填报名）；未报名学员点击跳首页报名区并自动选中该驾校 |

### 8.4 群精华置顶与业务卡片转发策略（工程裁决）
1. **群精华置顶规则**：
   - 仅限固定业务群的群主（`COACH_STUDENT_GROUP` 的教练、`SCHOOL_COACH_GROUP` 的驾校）且仅可针对**自己发出的**、未撤回的、非 `SYSTEM_TIP` 消息调用 `POST /api/chat/messages/{msgId}/essence/toggle`；
   - 单群同时置顶精华上限 **5 条**（超出时返回明确中文提示请先取消一条旧精华）；若原消息在 2 分钟内被撤回，服务端自动将其 `is_pinned_essence` 置为 `0` 并同步广播 `CONV_UPDATED`；
   - 新入群的 `ACTIVE` 成员打开群聊即在顶部置顶区看到全部群精华（点击可展开完整正文或查看错题卡片），既保持纯微信“不翻旧闲聊”，又确保教练的核心带教要点人人必达。
2. **消息转发白名单（`ChatForwardPolicy`）**：
   - **允许转发**：`TEXT`、`STICKER`、`CARD_WRONG_QUESTION`（教学共享，如教练把学员问的典型错题转发至本人练车群或同校教练）、`CARD_SCHOOL_INQUIRY`（仅 `SCHOOL` 账号可将其转发给本校教练或 `SCHOOL_COACH_GROUP` 协同跟进招生）；
   - **禁止转发（服务端返回 `403`，前端隐藏转发按钮）**：`CARD_APPOINTMENT`（含个人预约排班隐私）、`CARD_ENROLL_INVITE`、`SYSTEM_TIP` 以及任何已撤回消息；
   - 转发时服务端同步校验：源消息对当前用户可见 + 目标会话（1–5 个）当前用户均为 `ACTIVE` 成员且符合 5×5 权限矩阵。

---

## 9. 双视角 + 引用感知上下文推荐引擎（`ChatContextSuggestionService`）

沿用 [HomeChatSuggestionService.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/ai/chatagent/HomeChatSuggestionService.java) 经过验证的「0 LLM 冷启动 + 规则优先 + 异步轻量 LLM（3 秒硬超时、0 重试、确定性兜底）+ 敏感词过滤」架构：

1. **触发时机**：
   - 打开会话但尚无消息（冷启动）：直接返回按 `(myRole, peerRole/convType)` 匹配的 3–4 条零延迟开场白；
   - 会话产生新消息、或用户点击「引用」某条消息时：前端防抖（300ms）异步请求 `POST /api/chat/conversations/{id}/suggestions`（可选携带 `replyToMsgId`）。
2. **双视角与引用感知逻辑**：
   - **提问视角**（`GUEST` 问驾校、`STUDENT` 问教练/驾校）：基于最近 6 条去敏消息（若指定 `replyToMsgId` 则重点锚定该条消息正文/业务卡片内容），生成 3 条 6–28 字自然追问或回应句；
   - **接待视角**（`SCHOOL` 回游客/学员、`COACH` 回学员）：结合本驾校只读公开信息（C1/C2 价格、地址、工作时间）或教练擅长科目，草拟 3 条可直接微调发出的专业回复建议（严禁编造未入库承诺或优惠）；
   - **群聊视角**：当有人 `@我` 或出现新提问时，推荐 3 条简短回应（如「收到，我周六上午可以约」/「好的教练，我先复习这几个错题」）。
3. **模型与容错**：
   - 复用管理员在 `/app/agent-model-settings` 配置的 `HOME_CHAT` 模型解析链（`HomeChatModelResolver`），无需增加新模型配置项；
   - 独立有界线程池（核心 4 / 最大 8 / 队列 64），**3 秒硬超时、0 重试**；若模型未配置、超时或输出含违禁/敏感词，静默回落到基于关键词意图的确定性规则推荐，**永远返回 3 条可用中文建议，绝不报错打断聊天**。
4. **前端体验**：输入框上方展示轻巧的可折叠建议胶囊条；默认**点击填入输入框**（支持用户再改两字发送），右侧提供一键发送快捷小图标。

---

## 10. 平台个人化反馈通知闭环

### 10.1 角色定制反馈模板
| 发起角色 | 可选反馈分类（`category`） | 自动附加的个人化上下文快照（脱敏） |
| :--- | :--- | :--- |
| **学员 (`STUDENT`)** | `TEACHING_SERVICE`（驾校/教练服务反馈）、`EXAM_BOOKING`（约车/约考异常）、`QUESTION_AI`（题库/AI答疑纠错）、`PRODUCT_SUGGESTION`（体验建议） | 当前学习阶段、所属驾校简称（如有）、是否已绑教练 |
| **教练 (`COACH`)** | `SCHEDULE_TRAINING`（排班/签到问题）、`STUDENT_APPEAL`（学员异常报备）、`ACCOUNT_DATA`（账号/数据异常）、`PRODUCT_SUGGESTION`（功能建议） | 所属驾校简称、擅长科目、当前在训学员数 |
| **驾校 (`SCHOOL`)** | `QUALIFICATION_INFO`（入驻资料/资质变更）、`DATA_APPEAL`（统计/评价申诉）、`COOPERATION`（运营合作诉求）、`PRODUCT_SUGGESTION`（平台建议） | 驾校简称、所在城市、入驻状态 |

### 10.2 状态机与双端通知联动
- **状态流转**：`SUBMITTED（已提交）` → `IN_PROGRESS（处理中）` → `REPLIED（已回复）` → `RESOLVED（已解决）`；发起人在 `REPLIED` 状态下可继续**补充说明**（状态回到 `IN_PROGRESS` 并再次提醒管理员）或点**「确认已解决」**。
- **提醒中心打通**：
  1. 扩展 [AlertNotificationService.java](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/springboot/src/main/java/com/jiakao/ydt/alert/service/AlertNotificationService.java) 与 [AlertCenterDrawer.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/components/workspace/AlertCenterDrawer.vue)：新增 `TYPE_PLATFORM_FEEDBACK = "PLATFORM_FEEDBACK"`，放开 `ADMIN` 接收通知权限；
  2. 学员/教练/驾校提交或追评反馈 → 落库后事务外异步向所有启用 `ADMIN` 账号写 `biz_alert_notification`（`actionPath = "/app/messages?tab=feedback&feedbackId=..."`），同步推 `AlertSseHub`（顶栏铃铛红点+弹窗）与聊天 WS `FEEDBACK_NOTIFY`；
  3. 管理员更新状态或回复反馈 → 反向向提交人写一条官方通知并推 `AlertSseHub` + 聊天 WS `FEEDBACK_NOTIFY`，提交人在聊天侧栏置顶的**「平台服务通知」**里收到类微信服务通知卡片（含状态徽章、处理时间、管理员回复正文与快捷操作按钮）。

---

## 11. REST API 契约总览

| 分组 | 方法与路径 | 允许角色 | 核心说明 |
| :--- | :--- | :--- | :--- |
| **游客会话** | `POST /api/chat/guest/session` | `permitAll` | 创建或续期游客匿名会话，签发 `guestToken` 与 `displayName` |
| | `POST /api/chat/guest/claim` | `STUDENT` | 登录/注册后携带 `guestToken` 一键认领历史咨询会话 |
| **WS Ticket** | `POST /api/chat/ws-ticket` | 登录用户 或 有效 `X-Guest-Token` | 颁发 30 秒一次性 WebSocket 握手 Ticket |
| **联系人与会话** | `GET /api/chat/contacts` | 四登录角色 | 服务端按权限矩阵返回可发起对话的联系人与可直达固定群列表（含在线态） |
| | `GET /api/chat/conversations` | 四登录角色 或 游客 | 返回我的会话列表（含置顶、未读数、`[有人@我]` 计数、在线态、最新消息预览）；自动自检同步固定群 |
| | `POST /api/chat/conversations/direct` | 四登录角色 | 按 `targetUserId` 校验权限后打开或复用 1v1 会话 |
| | `POST /api/chat/conversations/guest-inquiry` | `GUEST` 或 未报名 `STUDENT` | 按 `{schoolId, coachId?}` 打开或复用驾校招生咨询会话（可选自动附发来源名片卡） |
| | `PATCH /api/chat/conversations/{id}/settings` | 活跃成员 | 置顶/取消置顶、免打扰开关 |
| | `PUT /api/chat/conversations/{id}/announcement` | 群主 `OWNER` | 更新群置顶公告（同步推 `CONV_UPDATED` 与系统提示） |
| | `GET /api/chat/conversations/{id}/essences` | 会话成员（只读受退群水位限制） | 获取当前群全部置顶精华消息（活跃新成员不受入群水位限制，直览全部精华） |
| | `GET /api/chat/conversations/{id}/members` | 会话成员 | 获取群成员列表（用于 `@提及` 候选与群信息抽屉，含在线态） |
| **消息与互动** | `GET /api/chat/conversations/{id}/messages` | 会话成员（受入群/退群水位限制） | 支持 `beforeId` 向上翻页、`afterId` 断线补拉 |
| | `GET /api/chat/conversations/{id}/messages/around/{msgId}` | 会话成员 | 点击历史引用或搜索结果时拉取目标消息前后上下文窗口 |
| | `GET /api/chat/conversations/{id}/messages/search` | 会话成员 | 按 `keyword` / `senderUserId` / `cardsOnly` 检索会话内历史记录 |
| | `POST /api/chat/conversations/{id}/messages` | 活跃成员 | 发送文本/表情包/业务卡片（携带 `clientMsgId`、`replyToMsgId?`、`mentionUserIds?`、`mentionAll?`） |
| | `POST /api/chat/messages/{msgId}/recall` | 发送本人（2 分钟内） | 撤回消息并广播 `MSG_RECALLED`（若为精华同步取消置顶） |
| | `POST /api/chat/messages/{msgId}/essence/toggle` | 群主 `OWNER`（仅限本人消息） | 设置或取消群精华并置顶显示（单群上限 5 条，广播 `CONV_UPDATED`） |
| | `POST /api/chat/messages/{msgId}/reactions/toggle` | 活跃成员 | 添加或取消白名单气泡 Emoji 表态并广播 `MSG_REACTION_UPDATED` |
| | `POST /api/chat/messages/{msgId}/forward` | 四登录角色 | 按 `ChatForwardPolicy` 白名单与权限校验后转发至 1–5 个目标会话 |
| | `POST /api/chat/conversations/{id}/read` | 会话成员 | 更新 `lastReadMsgId` 清零未读与 `@` 计数，广播 `READ_RECEIPT` |
| | `GET /api/chat/messages/{msgId}/read-details` | 群聊活跃成员 | 查看该条群消息的已读/未读成员名单（脱敏昵称） |
| **上下文推荐** | `POST /api/chat/conversations/{id}/suggestions` | 活跃成员 | 获取冷启动或对话后双视角推荐语句（可选 `replyToMsgId` 触发引用定向推荐） |
| **平台反馈** | `POST /api/feedback` | `STUDENT` / `COACH` / `SCHOOL` | 提交平台个人化反馈通知单并联动提醒管理员 |
| | `GET /api/feedback/my` | `STUDENT` / `COACH` / `SCHOOL` | 查看本人提交的反馈通知卡片流（含官方回复与状态） |
| | `GET /api/feedback/admin` | `ADMIN` | 管理员平台反馈收件箱（支持按角色/分类/紧急度/状态筛选与分页） |
| | `GET /api/feedback/{id}` | 提交人本人 或 `ADMIN` | 查看反馈详情与完整回复流（打开自动清零对应方未读） |
| | `POST /api/feedback/{id}/replies` | 提交人本人 或 `ADMIN` | 管理员官方回复/改状态，或提交人补充说明 |
| | `PATCH /api/feedback/{id}/resolve` | 提交人本人 或 `ADMIN` | 标记反馈为已解决 |

---

## 12. 前端类微信工作台与全站入口设计

### 12.1 微信三栏布局结构（`/app/messages`）
```text
┌───────────────────┬───────────────────────────────────────┬────────────────────┐
│  [搜索会话/联系人]  │ 驾校/教练/群名  ●在线 / 对方正在输入...  │  [会话搜索/群信息]  │
│  [全部][未读][群聊] │ 📢 群公告：本周六科二模拟请提前约车...   │  🔍 关键词 / 仅卡片 │
│                     │ ⭐ 置顶精华(2)：倒库右打死点位总结 [展开]│  ────────────────  │
├───────────────────┤───────────────────────────────────────┤  ────────────────  │
│ 🔔 平台服务通知 (2) │          —— 昨天 14:20 ——             │  群成员 (12人)      │
│ ───────────────── │  [头像] 张教练  [教练]                 │  ● 张教练 [群主]    │
│ 🟢 张教练练车群 (3) │  ┌──────────────────────────────┐     │  ● 小明 [学员]      │
│   [有人@我] 明早8点 │  │ 科二倒车入库右打死时机要注意... │     │  ○ 小红 [学员]      │
│ 🟢 蓝天驾校         │  └──────────────────────────────┘     │                    │
│   [快捷报名邀请卡]  │   [👍 2] [👌 5]   [悬停: 引用|表态|转发]│  ── 或 ──          │
│ ● 张教练           │               ┌────────────────────┐  │  已读详情 (8/12)   │
│   好的收到 [已读]   │               │ ▎引用 张教练：倒库...│  │  已读: 小明, 小李...│
│                   │               │ 明白，我明早8点到！ │  │  未读: 小红, 小王...│
│                   │               └────────────────────┘  │                    │
│                   ├───────────────────────────────────────┤                    │
│                   │ ↩ 正在引用 张教练：科二倒车入库...  [×] │                    │
│                   │ ✨ 建议问: [能约明早9点吗?] [考前怎么练?]│                    │
│                   │ [😊] [🎭驾考表情] [📋发卡片] [@]        │                    │
│                   │ 输入消息... Enter发送 / Shift+Enter换行 │                    │
│                   │                              [ 发送 ] │                    │
└───────────────────┴───────────────────────────────────────┴────────────────────┘
```

### 12.2 游客端与既有页面集成点
1. **工作台侧栏与顶栏**（[routes.js](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/router/routes.js)、[MainLayout.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/layout/MainLayout.vue)）：
   - `概览与智能` 分组新增 `/app/messages`（「消息中心」，`roles: ['ADMIN','SCHOOL','COACH','STUDENT']`，图标 `MessageSquare`）；
   - 顶栏通知铃铛旁增加实时消息快捷入口（显示聊天未读 + 平台反馈未读红点，全局挂载 `useChatStore` 保持登录态单 WebSocket 连接）。
2. **首页游客咨询浮窗**（[HomePage.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/views/HomePage.vue) 与驾校/教练展示组件）：
   - 右下角挂载可收起「在线咨询」浮动按钮（带未读红点）；
   - 驾校详情弹窗新增「咨询驾校」按钮；教练口碑卡片新增「咨询报班/找TA学车」按钮（点击按规则 A 路由至对应驾校窗口并附带该教练来源卡片）；
   - 复用同一套核心聊天窗口子组件（游客模式精简左侧仅显示自己发起的驾校咨询列表，隐藏群聊与平台反馈入口）。
3. **业务卡片一键发起入口**：
   - [WrongBook.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/views/mock/WrongBook.vue)：每道错题操作区新增「问问教练」（已绑定教练时直达教练会话发送 `CARD_WRONG_QUESTION`，未绑定教练时友好提示先报名绑定）；
   - [AppointmentList.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/views/teaching/AppointmentList.vue)：对绑定教练/学员及处于 `BOOKED`/`CHECKED_IN` 进行中的同校预约行显示「联系教练 / 联系学员」（发送 `CARD_APPOINTMENT` 并跳转聊天；已完结/已取消的非绑定约车记录若曾沟通过可点「查看历史沟通」进入只读会话）；
   - [Login.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/views/Login.vue) / [Register.vue](file:///d:/Projects/IdeaProjects/DrivingTest-snapshot/vue/src/views/Register.vue)：学员登录/注册完成后静默触发游客咨询会话认领。
4. **平台服务通知视图**：
   - 学员/教练/驾校点击消息中心左侧置顶的「平台服务通知」，主区切换为**类微信服务通知卡片流**（展示历史每条反馈单的状态、提交时间、管理员最新回复卡片，底部有醒目「发起平台反馈」按钮弹出角色定制表单）；
   - 管理员点击「平台反馈收件箱」进入分栏处理台（左侧按角色/紧急度/状态筛选列表，右侧展示提交人自动附带的脱敏画像、反馈正文、流式处理记录与「标记处理中 / 回复并通知 / 标记已解决」操作栏）。

---

## 13. 分包交付路线与验收门禁

为控制复杂度并保持每个里程碑均可独立跑全量测试，建议拆为 5 个递增交付包：

1. **包 1（数据底座 + 权限矩阵 + 固定群同步 + 游客会话）**：`V20261225` / `R20261225` 实库零漂移演练、5×5 权限策略服务、游客匿名会话与认领服务、两类固定群事件监听器与自检校准。
2. **包 2（Spring 原生 WebSocket + 核心消息与群聊富交互）**：`spring-boot-starter-websocket` 接入、一次性 Ticket 鉴权、JSON 帧协议、多标签页/在线态/输入中/已读人数/撤回/引用定位/Emoji 表态/`@提及`、群公告与群精华置顶/搜索与白名单权限转发。
3. **包 3（驾考业务卡片 + 双视角上下文推荐）**：4 类防伪造业务卡片签发 + `ChatContextSuggestionService`（冷启动 + 规则 + 异步轻量 LLM + 引用定向建议）。
4. **包 4（平台个人化反馈通知 + 提醒中心联动）**：`biz_platform_feedback` 全套接口、角色定制分类与画像快照、管理员收件箱以及 `AlertNotificationService` 双向推送联动。
5. **包 5（前端微信风工作台 + 首页游客咨询 + 业务页直通 + 全量回归）**：`useChatSocket` / `useChatStore`、三栏消息中心、原生 Emoji & 2 套内置驾考表情包、首页浮窗与错题/预约卡片集成、全量单测与构建验收。

### 核心验收标准（AC）
- `AC-IM-01`：**零越权隔离**：覆盖全部禁止矩阵组合（游客互聊、跨校教练私聊、教练私聊无绑定且无进行中预约的他组学员、驾校互聊、跨会话引用、越权/禁转卡片转发、非本校旧咨询冻结后发消息、新成员拉取入群前普通消息、退群后拉取新消息）均被服务端拒绝并返回 `403`。
- `AC-IM-02`：**游客路由与认领**：游客点教练咨询准确路由至所属驾校窗口并附带教练名片卡；注册学员登录后原游客咨询完整过户且不断线（若学员已报名他校，他校旧咨询自动只读归档）。
- `AC-IM-03`：**WS 一次性 Ticket 安全**：Ticket 消费一次即失效、超 30 秒失效、伪造 Ticket 握手被拒；全程无 JWT 暴露在 URL。
- `AC-IM-04`：**微信级实时交互**：双客户端实测文本/Emoji/内置表情包收发、多标签页同步、在线绿点、输入中、2 分钟撤回及引用联动「原消息已撤回」、气泡表态统计、单聊已读与群聊已读人数/名单（排除晚入群者）准确无误。
- `AC-IM-05`：**固定业务群自动同步与群精华置顶**：驾校入驻/教练入职/学员绑定/约车启停/学员结业及阶段回调/账号或驾校停用后，对应业务群与 1v1 准确同步活跃/只读水位（`joined_at_msg_id` / `left_at_msg_id`）；`@提及` `[有人@我]`、`@所有人`（仅群主）、群公告及**群主设置/取消个人消息为群精华并置顶（新成员可见、上限 5 条、撤回联动取消）**生效。
- `AC-IM-06`：**业务卡片与上下文推荐**：4 类卡片经服务端校验签发并可点击跳转/展开；打开会话冷启动 0ms 出建议，对话及引用触发双视角建议，模型不可用/超时自动静默降级至规则建议且不泄露敏感词。
- `AC-IM-07`：**平台个人化反馈闭环**：三类非管理员角色按专属分类提交反馈，管理员铃铛与反馈收件箱实时收到提醒，回复与办结反向通知提交人形成服务通知卡片流。
- `AC-IM-08`：**回归与迁移零漂移**：MySQL 8 临时库 `V20261225` + `R20261225` 正反向演练零漂移；后端全量单测与前端 Vitest / `npm run build` 全绿；既有四角色菜单测试、提醒中心与 AI 功能零退化。

---

## 14. 留给实施者的自主裁决空间（What's Left to the Builder）

以下实现细节无需再次请示，由实施计划与编码阶段按最佳实践决定：
- Java 内部包结构拆分（建议置于 `com.jiakao.ydt.chat.*` 与 `com.jiakao.ydt.feedback.*`）及 DTO/VO 具体类名；
- 2 套内置表情包（`driving_pack` / `daily_pack`）的具体 SVG 矢量插画视觉样式与色彩微调；
- 会话列表分页条数（默认每页 30 条）、消息历史每页条数（默认 30 条）与前端虚拟滚动/自动滚底阈值；
- 本地无 Redis 时的内存 Ticket/频控/在线态清理调度周期（如 60 秒扫描过期键）；
- 确定性规则推荐词库的具体话术润色（保证中文自然、无技术术语、符合驾考场景）。

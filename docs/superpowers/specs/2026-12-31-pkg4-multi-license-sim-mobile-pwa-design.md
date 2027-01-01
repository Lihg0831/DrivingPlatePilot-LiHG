# 商用 SaaS 演进 · 包 4 详细设计：多车型题库、语音听题、纯 SVG 科二模拟、深度移动 H5+PWA、日程导出与站外提醒

- **日期**：2026-12-31
- **所属总路线图**：[2026-12-28-saas-commercial-evolution-roadmap.md](2026-12-28-saas-commercial-evolution-roadmap.md)
- **前置基准**：`main`（`post-saas-pkg3`，Flyway 23 版本 `V20261232`，后端 1,946 tests / JAR 23 `V*.sql`；前端 129 文件 1,395 tests / Vite 4,900 模块）
- **实现分支**：`feat/pkg4-multi-license-sim-mobile-pwa`（包 4 验收通过后 `--no-ff` 合并 `main` 并打锚点标签 `post-saas-pkg4`）
- **数据库迁移**：`V20261233__saas_pkg4_multi_license_sim_mobile_pwa.sql` + `R20261233__saas_pkg4_multi_license_sim_mobile_pwa.sql`（扩展 `biz_question` 3 个可空列与 2 个索引；新建 4 张 `utf8mb4_unicode_ci` 表，零外键约束）
- **新增依赖**：
  - 后端 `springboot/pom.xml`：**0 新增依赖**（复用 Spring Boot SMTP 邮件通道、Java 标准 `HttpClient` 与包 1 `PiiCryptoService` AES-256-GCM 体系）。
  - 前端 `vue/package.json` / `vue/package-lock.json`：**0 新增依赖**（纯 SVG 交通标志与交警手势图库、纯 JS 二维阿克曼运动学科二引擎、原生 `window.speechSynthesis`、原生 `manifest.webmanifest` + `sw.js` + IndexedDB）。
- **状态**：已实施待收官验收（Milestone 1–5 已交付，进入 Milestone 6 最终门禁与归档）

---

## 1. 目标、非目标与不可破坏红线

### 1.1 核心目标（R1–R5）
1. **R1（多车型与地区题库及完整刷题形态）**：
   - 在 `biz_question` 加性追加可空字段 `license_types`、`region_code`、`special_topic`，历史 `NULL` 语义向后兼容通用 `C1,C2` / 全国通用，零影响 `golden/v1/`；
   - 提供幂等精选种子题服务 `MultiLicenseQuestionSeedService`（覆盖 `C1`/`C2`/`A`/`B`/`D`/`E`/`F`、交通标志、交警手势与地方规则题）以及管理员 JSON/CSV 批量导入（`POST /api/questions/batch-import`）与一键初始化（`POST /api/questions/seed-builtin`）；
   - 补齐顺序断点续刷（`GET/PUT /api/study-plus/progress`）、背题模式（直出答案 + 解析 + 速记口诀）、交通标志/交警手势专项训练（20 枚内置纯矢量 SVG 图示）、每日打卡与 26 周纯 SVG 学习热力图（`POST /api/study-plus/checkin`、`GET /api/study-plus/heatmap`）。
2. **R2（通勤语音听题与 AI 速记口诀播报）**：
   - 零外部依赖复用浏览器原生 `window.speechSynthesis`（与包 3 AI 赋能 `Subject3LightingSimulatorDialog.vue` 同源：`lang='zh-CN'` + 动态 `onend` 兜底计时器防死锁），支持「全题+口诀」与「仅口诀速听」连续播报、`0.9x/1.0x/1.25x` 语速调节及不支持/静音时的「文字随行滚动+节奏自动推进」降级模式；
   - 后端 `POST /api/study-plus/mnemonic` 提供 `HOME_CHAT` 轻模型生成（2.5s 超时 + Redis/本地 LRU 缓存，题库改删联动清理）与确定性中文口诀零报错兜底，严格受实战模拟防作弊保护。
3. **R3（纯 SVG 交互式科二点位模拟器）**：
   - 零重型 3D 库，在前端实现纯 SVG 2D 俯视分步引导式科二点位模拟器（`subject2Engine.js` + `Subject2Simulator.vue` + `Subject2SimulatorPage.vue`），覆盖 **倒车入库**、**侧方停车**、**直角转弯**、**曲线行驶** 4 大科目二经典项目；
   - 提供精确运动学状态机（`D/R/N` 挡位、`-540° ~ +540°` 方向盘转角与 5 档快捷转向、步进移动、引导点位演示、后视镜视角提示卡、历史轨迹虚线及车身四角越线碰撞判定）。
4. **R4（现有 Vue 3 工程内深度移动 H5 响应式 + PWA 离线应用）**：
   - 在现有 `vue/` 单仓内交付 `375px–430px` 手机竖屏深适配、底部固定 `MobileBottomTabBar`（`首页`、`刷题模拟`、`约车报考`、`消息`、`我的` 快捷抽屉）及 `GuestInquiryWidget` 悬浮避让，保证高频页面零横向溢出，其余管理后台页在移动端基本可用；
   - `BillingCenter.vue` 在移动端视口（`<= 768px`）初始化默认选用 `WAP_H5`，直连包 3 手机网站支付 / `/mock-cashier?channel=WAP_H5` 闭环；
   - 交付原生 `vue/public/manifest.webmanifest`、`vue/public/sw.js`（`navigate` 走 network-first 防旧壳引用失效哈希资产，`/api/*` 与 `/ws/*` 严格绕过）与 `vue/src/utils/offlineDb.js`（按 `identityKey` 分区隔离缓存离线刷题包与待同步错题，恢复联网后增量同步 `POST /api/study-plus/offline-sync`）。
5. **R5（零成本站外日程联动与提醒）**：
   - 已确认/待练预约（`GET /api/appointments/{id}/ics`）与校内过审报考（`GET /api/exam-registrations/{id}/ics`）支持一键导出标准 RFC 5545 `.ics` 日历文件（含 `TZID=Asia/Shanghai` 与 `-PT2H` / `-PT24H` `VALARM`）；
   - 实现 `ExternalNotifyChannel` SPI：`EmailExternalNotifyChannel`（复用包 1 SMTP 通道）、`WebhookExternalNotifyChannel`（保存与投递双阶段 SSRF 校验 + 可选 HMAC-SHA256 签名 + URL 脱敏）及 `DevLogExternalNotifyChannel`（无凭据测试降级零报错）；
   - 交付用户站外提醒偏好管理（`GET/PUT /api/external-reminders/preferences`）、测试提醒（`POST /api/external-reminders/test`）、投递日志查询（`GET /api/external-reminders/logs`）及考前 24h / 约前 2h 定时幂等扫描器 `ExternalReminderScheduler`。

### 1.2 非目标与反目标（Non-Goals）
- 不另建微信小程序独立仓库、不拆分微服务、不更换 Spring AI Alibaba 底座、不引入 Dify。
- 不引入重型 3D 库（`three`/`babylonjs`）、重型 PWA 构建插件（`vite-plugin-pwa`/`workbox`）或重型三方图库/日历库。
- 严禁真实 SMTP 授权码、Webhook 签名明文密钥、网关完整带参 URL 或身份证明文进入日志、数据库明文列、接口响应或 Git。

### 1.3 不可破坏红线（100% 保留锁定契约）
1. **数据库与 Flyway 契约**：
   - `V20261233` 严格 Additive-Only，4 张新表统一 `ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci` 且 **无外键约束**；
   - 严禁修改历史 `V20260101`–`V20261232` 与 `biz_review.uk_student_user`，生产 `springboot/src/main/java` 严禁出现 `"ALTER TABLE"` 字面量；
   - **`V20261233` 严禁向 `biz_question` 执行任何 SQL `INSERT`**（确保 `FlywayMySqlIntegrationTest.emptyDatabaseMigratesCleanlyAndMatchesExistingSchemaWithZeroDrift()` 断言纯空库迁移后 `SELECT COUNT(*) FROM biz_question == 0` 成立，并隔离保护 `golden/v1` 合成题库）。
2. **侧边栏 4 组连续菜单顺序（`MainLayout.test.js` & `routes.test.js`）**：
   - `appChildRoutes` 严格保持 `['概览与智能', '教学与招生', '考试与题库', '平台与治理']` 四组连续顺序不打断；
   - 工作台路由 `subject2-sim`（`name: 'Subject2Sim'`, `title: '科二点位模拟'`, `roles: ['STUDENT', 'COACH', 'SCHOOL', 'ADMIN']`, `group: '考试与题库'`, `icon: 'Compass'`）挂在 `'考试与题库'` 组内（`mock-exam` 之后）；`MainLayout.vue` 在 `ICON_COMPONENTS` 注册 `Compass`、在 `KEEP_ALIVE_VIEWS` 注册 `'WsSubject2Simulator'`；
   - 公开兜底入口 `/subject2-sim`（`name: 'PublicSubject2Sim'`, `meta: { public: true }`）置于顶层 `routes` 的 `/:pathMatch(.*)*` (`NotFound`) **之前**。
3. **AI 与核心数据契约 0 diff**：
   - `HomeChatToolCatalog` 固定 13 工具、`BizAiMessage` 锁定字段集、`golden/v1/`（`cases.jsonl`/`expectations.jsonl`/`seed.sql`）、`agent-graphs.yml` 及 `ai.agent.graph.parallel-graph-enabled=false` 保持零变更。
4. **ADR-0002 信封与下载例外**：
   - 除 `GET /api/appointments/{id}/ics` 与 `GET /api/exam-registrations/{id}/ics` 返回 `200 OK` + `Content-Type: text/calendar; charset=utf-8` + `Content-Disposition: attachment` + `X-Content-Type-Options: nosniff` 外，全部业务 JSON 接口统一返回 HTTP 200 + `R<T>`（`.ics` 异常时亦走 `GlobalExceptionHandler` 返回 HTTP 200 + `R.fail(...)`）。
5. **既有构造器与静态 `vi.mock` 隔离**：
   - `QuestionController`、`QuestionQueryService`、`MockExamService`、`AppointmentController`、`ExamRegistrationController`、`PiiCryptoService`、`SecurityConfig`、`PublicRateLimitGuard`、`YdtApplication` 等现有类全部保留原有构造器重载；
   - 包 4 全部前端新接口独立放置在 **`vue/src/api/studyPlus.js`** 与 **`vue/src/api/externalNotify.js`**，严禁向 `@/api/biz`、`@/api/ai`、`@/api/alerts`、`@/api/auth`、`@/api/billing`、`@/api/chat`、`@/api/copilot` 追加导出。

---

## 2. 数据库加性迁移设计（`V20261233` / `R20261233`）

### 2.1 既有表加性扩展（`biz_question`）
```sql
ALTER TABLE `biz_question`
  ADD COLUMN `license_types` varchar(64) NULL DEFAULT NULL COMMENT '适用准驾车型逗号分隔(C1,C2,A,B,D,E,F)；NULL视为通用C1,C2' AFTER `chapter`,
  ADD COLUMN `region_code` varchar(32) NULL DEFAULT NULL COMMENT '适用地区编码(如HB/BJ/SH/GD)；NULL表示全国通用' AFTER `license_types`,
  ADD COLUMN `special_topic` varchar(32) NULL DEFAULT NULL COMMENT '专项标识：TRAFFIC_SIGN交通标志/POLICE_GESTURE交警手势' AFTER `region_code`,
  ADD KEY `idx_question_subject_topic` (`subject`, `special_topic`),
  ADD KEY `idx_question_region` (`region_code`);
```
- `BizQuestion` 实体与 `QuestionExamVO` 同步新增可空字段 `licenseTypes`、`regionCode`、`specialTopic`；历史 `license_types = NULL` 默认视为 `C1,C2` 通用题，`region_code = NULL` 视为全国通用题。

### 2.2 新建 4 张业务表（`utf8mb4_unicode_ci`、无外键）

| 表名 | 用途 | 核心字段与索引 |
| --- | --- | --- |
| `biz_practice_progress` | 顺序断点续刷 / 背题 / 听题进度 | `id`, `user_id`, `subject(tinyint)`, `license_type(varchar 16 default 'C1')`, `region_code(varchar 32 default 'ALL')`, `special_topic(varchar 32 default 'ALL')`, `practice_mode(varchar 24 default 'SEQUENTIAL')`, `last_question_id(bigint NULL)`, `last_index(int default 0)`, `total_count(int default 0)`, `answered_count(int default 0)`, `correct_count(int default 0)`, `create_time`, `update_time`；索引 `uk_progress_user_scope(user_id, subject, license_type, region_code, special_topic, practice_mode)`, `idx_progress_user_updated(user_id, update_time DESC)` |
| `biz_study_checkin` | 每日学习打卡与热力图统计 | `id`, `user_id`, `checkin_date(date)`, `questions_count(int default 0)`, `correct_count(int default 0)`, `study_minutes(int default 0)`, `audio_minutes(int default 0)`, `sim_count(int default 0)`, `create_time`, `update_time`；索引 `uk_checkin_user_date(user_id, checkin_date)`, `idx_checkin_date(checkin_date)` |
| `biz_external_reminder_pref` | 用户站外邮件/Webhook 提醒配置 | `id`, `user_id`, `email_enabled(tinyint default 1)`, `email_address(varchar 128 NULL)`, `webhook_enabled(tinyint default 0)`, `webhook_url(varchar 512 NULL)`, `webhook_secret_cipher(varchar 512 NULL)`, `remind_exam_24h(tinyint default 1)`, `remind_appt_2h(tinyint default 1)`, `create_time`, `update_time`；索引 `uk_ext_pref_user(user_id)` |
| `biz_external_reminder_log` | 站外提醒幂等防重与投递日志 | `id`, `user_id`, `reminder_type(varchar 32)`, `target_id(bigint)`, `channel_type(varchar 32)`, `target_masked(varchar 255 NULL)`, `dedup_key(varchar 128)`, `status(varchar 24)`, `error_message(varchar 255 NULL)`, `sent_at(datetime)`；索引 `uk_ext_reminder_dedup(dedup_key)`, `idx_ext_log_user_time(user_id, sent_at DESC)` |

### 2.3 回滚脚本 `R20261233` 与映射扫描
- `R20261233` 先执行 `DROP INDEX`（`idx_question_region`, `idx_question_subject_topic`）再执行 `DROP COLUMN`（`special_topic`, `region_code`, `license_types`），最后按逆序 `DROP TABLE IF EXISTS` 全部 4 张新表；
- `YdtApplication` `@MapperScan` 增补 `"com.jiakao.ydt.studyplus.mapper"` 与 `"com.jiakao.ydt.extnotify.mapper"`。

### 2.4 幂等内置种子与离线测试隔离护栏（`MultiLicenseQuestionSeedService`）
- `MultiLicenseQuestionSeedService` 实现 `ApplicationListener<ApplicationReadyEvent>`，内置 ≥28 道精选示例题（覆盖 `C1/C2`、`A/B` 客货车、`D/E/F` 摩托车、交通标志配 `/signs/*.svg`、交警手势配 `/signs/*.svg` 及 `HB`/`BJ`/`GD`/`SH` 地方规则题），按 `(subject, title)` 幂等去重插入并清理题库缓存；
- **启动隔离守卫**：仅当 `app.questions.builtin-seed-enabled=true` **且** `spring.flyway.enabled=true` 时才自动触发播种，并对 `DataAccessException` / `NullPointerException` 做非致命捕获，防止离线 `@SpringBootTest(classes = YdtApplication.class)`（如 `spring.flyway.enabled=false` + mock `DataSource`）启动失败；
- Java POJO/默认代码缺省关闭（`false`），`application.yml` 默认 `${APP_QUESTIONS_BUILTIN_SEED_ENABLED:true}`；`application-test.yml`、`GoldenSetEvaluationIT.buildLiveRuntime` 与 `MybatisPlusTransactionalRollbackIT` 显式关闭 `app.questions.builtin-seed-enabled=false` 与 `app.external-reminder.enabled=false`。

---

## 3. 后端域设计：多车型题库、StudyPlus 与防作弊

### 3.1 多车型/地区/专项过滤与缓存安全（`QuestionQueryService` / `QuestionController` / `MockExamService`）
1. **归一化与精确 Token 匹配**：
   - `licenseType` 支持 `C1`/`C2`/`A`/`B`/`D`/`E`/`F`/`ALL`（含 `A1/A2/A3 -> A`、`B1/B2 -> B` 自动归并，非法值抛 400）；`C1`/`C2` 匹配 `NULL`/空或分词集合含目标车型，`A`/`B`/`D`/`E`/`F` 严格要求逗号分词集合精确命中（禁止子串误匹配）；
   - `regionCode` 为 `NULL`/`""`/`ALL` 视为全国通用，指定地区码（如 `HB`）时匹配全国通用题或精确等于该地区码的题目；
   - `specialTopic` 支持 `ALL`、`TRAFFIC_SIGN`（`specialTopic == 'TRAFFIC_SIGN'` 或章节/题干含「标志/标线」）、`POLICE_GESTURE`（`specialTopic == 'POLICE_GESTURE'` 或章节/题干含「手势」）。
2. **`MockExamService.start` 缓存安全与模式交互**：
   - `MockStartRequest` 新增可选字段 `licenseType`、`regionCode`、`specialTopic`；
   - `MockExamService` 通过既有 `QuestionQueryService.listBySubject(subject)` 获取科目缓存全集（绝不改动已有 `@Cacheable` 缓存键），在内存中应用车型/地区/专项筛选，再执行 `wrongBook=true` / `SMART_DRILL` / `RANDOM` / `SEQUENTIAL` / `SIMULATION` 组卷：
     * `wrongBook=true` 叠加筛选为空时返回 `EXAM_WRONG_BOOK_EMPTY`（400）；
     * `SMART_DRILL` 严守过滤后候选池边界；
     * 仅在 `SIMULATION` 模式下若 `A/B/D/E/F` 专有题不足 100/50 题，允许用通用 `C1,C2` 基础题补足规定题量。
3. **写路径校验、批量导入与缓存联动（`QuestionController`）**：
   - `create`、`update`、`importExcel` 与 `batchImport` 统一校验并归一化 `licenseTypes`（`<= 64` 字符，合法 token）、`regionCode`（`<= 32` 字符，trim 大写）与 `specialTopic`（`<= 32` 字符，`TRAFFIC_SIGN` / `POLICE_GESTURE`）；
   - `GET /api/questions` 保留旧重载并支持 `licenseType`、`regionCode`、`specialTopic` 过滤；
   - `POST /api/questions/batch-import`（`@PreAuthorize("hasRole('ADMIN')")`、`@AuditLog(module="QUESTION", action="QUESTION_BATCH_IMPORT")`、`@Transactional`、`@Caching(evict=...)`）支持 `JSON`（`items` 上限 500 题）与 `CSV`（`csvContent` 文本，含 BOM 剥离与标准头）整批事务导入，按 `(subject, title)` 去重返回 `{ importedCount, skippedCount }`；
   - `POST /api/questions/seed-builtin`（`@PreAuthorize("hasRole('ADMIN')")`、`@AuditLog(module="QUESTION", action="QUESTION_SEED_BUILTIN")`）触发幂等种子写入并返回 `{ insertedCount, skippedCount, totalSeeds }`；
   - `update` 与 `delete` 同步调用 `studyPlusService.evictMnemonicCache(id)`，清理 Redis + 本地口诀缓存。

### 3.2 `StudyPlusController` & `StudyPlusService`（`/api/study-plus`）

| 接口 | 权限 / 限流 | 核心契约与防作弊边界 |
| --- | --- | --- |
| `GET /api/study-plus/catalog` | `permitAll` / `checkStudyPlusPublic` | 返回车型目录（7 类）、地区目录（8 项）、专项目录及科目一/四可用题量统计 |
| `GET /api/study-plus/questions` | `permitAll` / `checkStudyPlusPublic` | 参数 `subject`、`licenseType`、`regionCode`、`specialTopic`、`mode(SEQUENTIAL\|RECITE\|AUDIO)`、`offset(>=0)`、`limit(1..100)`；若登录用户有活跃未到期 `SIMULATION` 会话包含该题，剥离 `answer`/`analysis`/`mnemonicHint` 并标记 `redactedBySimulation=true` |
| `POST /api/study-plus/mnemonic` | `permitAll` / `checkStudyPlusMnemonic` | 返回 <=36 字速记口诀（`source: CACHE\|LLM\|RULE`）；Redis (`studyplus:mnemonic:v1:{id}`, TTL 7d) + 本地 LRU (1000) 双层缓存；`HOME_CHAT` 轻模型 2.5s 硬超时并剥离 `<think>`，失败零报错回落确定性口诀；活跃 `SIMULATION` 题目返回 400 `EXAM_TUTOR_FORBIDDEN_DURING_SIMULATION` |
| `GET/PUT /api/study-plus/progress` | `isAuthenticated()` | 按 `(userId, subject, licenseType, regionCode, specialTopic, practiceMode)` 查询与 `upsertProgress` 原子保存断点游标 |
| `POST /api/study-plus/checkin` | `isAuthenticated()` | `Asia/Shanghai` 自然日维度原子累加刷题数、答对数、学习时长、听题时长、科二模拟次数并返回最新热力图 |
| `GET /api/study-plus/heatmap` | `isAuthenticated()` | 参数 `days(1..365, 默认180)`，返回连续打卡天数 `currentStreak`、最长连卡 `longestStreak`、总刷题数、总时长、活跃天数、`todayCheckedIn` 与逐日 `level(0..4)` 格子列表 |
| `GET /api/study-plus/offline-pack` | `permitAll` / `checkStudyPlusPublic` | 打包上限 500 题自包含 JSON（`packKey = S{subject}:{licenseType}:{regionCode}`）；活跃 `SIMULATION` 用户 400 拦截 |
| `POST /api/study-plus/offline-sync` | `hasRole('STUDENT')` | 最多接收 200 条离线错题，逐题验证存在 `biz_question` 后调用 `BizWrongBookMapper.upsertWrongBook` 幂等入错题本并同步打卡指标（忽略非法/不存在题号并返回 `syncedWrongCount`/`ignoredCount`/`totalStreak`） |

### 3.3 安全放行与限流扩展（`SecurityConfig` & `PublicRateLimitGuard`）
- `SecurityConfig` 显式 `permitAll()` 新增：`GET /study-plus/catalog`、`GET /study-plus/questions`、`GET /study-plus/offline-pack`、`POST /study-plus/mnemonic`；其余 `/study-plus/**`、`/appointments/*/ics`、`/exam-registrations/*/ics`、`/external-reminders/**` 一律要求认证与细粒度校验；
- `PublicRateLimitProperties` 新增 `studyPlusPublicPerMinute = 60`、`studyPlusMnemonicPerMinute = 30`、`externalReminderTestPerTenMinutes = 10`；`PublicRateLimitGuard` 新增对应限流入口。

---

## 4. 后端域设计：`.ics` 日程导出与站外邮件/Webhook SPI

### 4.1 RFC 5545 `.ics` 日程导出（`IcsCalendarBuilder`）
- **`GET /api/appointments/{id}/ics`（`AppointmentController`）**：
  - 归属校验：仅预约学员本人、带教教练、所属驾校或 `ADMIN` 允许导出，其余返回 403；
  - 状态校验：仅 `BOOKED`、`CHECKED_IN`、`COMPLETED` 且 `appointmentTime != null` 允许导出（`CANCELLED` 等返回 400）；
  - 输出：文件名固定 `appointment-{id}.ics`，时区 `TZID=Asia/Shanghai`，`DTEND` 默认按 `durationMinutes`（缺省 120 分钟），附带 `VALARM` `-PT2H`。
- **`GET /api/exam-registrations/{id}/ics`（`ExamRegistrationController`）**：
  - 归属校验：仅报考学员本人、绑定带教教练（**严格双重校验 `student.getCoachId().equals(coach.getId()) && student.getSchoolId().equals(coach.getSchoolId())`**，与 `ExamRegistrationController.page` 一致，防止同校教练 IDOR）、同校驾校或 `ADMIN` 允许导出，其余返回 403；
  - 状态校验：必须为 `APPROVED` 且 `examDate != null`（其余 400）；
  - 输出：文件名固定 `exam-{id}.ics`，默认考试时段 `09:00–10:30`（`Asia/Shanghai`），附带 `VALARM` `-PT24H`。
- **RFC 5545 防注入与折叠规范**：
  - `IcsCalendarBuilder.escapeText` 在做 `\` / `;` / `,` / `\n` 转义之前，先剥离 `\r\n`、孤立 `\r` 与控制字符，彻底阻断用户备注/昵称造成的 CRLF 头部/属性注入；
  - 所有内容行按 UTF-8 **75 字节（octet）** 安全折行（使用 `\r\n ` 续行），绝不截断多字节中文字符。

### 4.2 站外提醒 SPI、`PiiCryptoService` 密钥扩展与双阶段 SSRF 护栏（`com.jiakao.ydt.extnotify`）
1. **`PiiCryptoService` 大小写敏感密钥加密**：
   - 新增常量 `AAD_EXTERNAL_WEBHOOK_SECRET = "external_webhook_secret"` 及方法 `encryptSecret(String raw, String aad)` / `decryptSecret(String cipher, String aad)` 与 `isMasterKeyConfigured()`（保持既有 `protectIdCard` 大写逻辑不变且绝不复用于密钥）；
   - 当用户传入非空 `webhookSecret` 而 `!piiCryptoService.isMasterKeyConfigured()` 时，抛出 HTTP 400 `BusinessException` 拒绝保存，防止密钥静默丢失；未传 `webhookSecret` 时允许本地开发保存普通邮箱/开关配置。
2. **`ExternalNotifyChannel` SPI 与三实现**：
   - `EmailExternalNotifyChannel`：复用包 1 `SmtpEmailVerificationChannel` 发送 UTF-8 HTML 通知邮件；
   - `WebhookExternalNotifyChannel`：
     * **双阶段 SSRF 校验（`WebhookUrlValidator`）**：保存偏好时与每次投递前均执行校验——强制 `https://`（仅非生产测试配置 `allowHttpWebhook=true` 时允许 `http`），禁 userinfo 与 `#fragment`，拦截 `localhost`/`.localhost`/`.local`/`.internal`/`metadata.google.internal`，经可注入 `DnsResolver` 解析全量 IP 后拦截 `0.0.0.0/8`、多播、回环、私网（`10.x`/`172.16-31.x`/`192.168.x`）、链路本地（`169.254.x`）、CGNAT（`100.64-127.x`）及 IPv6 ULA/Site-Local/NAT64/6to4/Teredo/IPv4-mapped IPv6；
     * 使用 `HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)` + 5s 超时投递 JSON；若配置了密钥，附带请求头 `X-YDT-Signature`（`HMAC-SHA256` hex）；
     * **URL 脱敏（`WebhookUrlValidator.maskUrl`）**：落库 `target_masked`、日志及偏好响应 `webhookUrl` 一律剥离 `?query`（如 `?access_token=...`）与 `#fragment`，仅保留 `scheme://host[:port]/path`。
   - `DevLogExternalNotifyChannel`：当 `allowDevFallback=true` 且显式测试提醒无可用真实通道时，输出脱敏日志并返回 `DEGRADED_DEV_LOG` 零报错结果。
3. **偏好接口与定时扫描器（`ExternalReminderController` / `ExternalReminderService` / `ExternalReminderScheduler`）**：
   - `GET/PUT /api/external-reminders/preferences`（写操作标 `@AuditLog(module="NOTIFICATION", action="EXTERNAL_REMINDER_PREF_UPDATE")`）：绝不回显 `webhookSecret` 明文或密文，仅返回 `hasWebhookSecret`、`hasWebhookUrl` 与脱敏 `webhookUrl`；
   - `GET /api/external-reminders/logs`：普通用户查本人投递记录，`ADMIN` 可查全平台脱敏日志；
   - `POST /api/external-reminders/test`（`PublicRateLimitGuard.checkExternalReminderTest` 限流）：立即测试当前用户配置，无真实凭据时安全降级 `DEGRADED_DEV_LOG` 并返回中文提示；
   - `POST /api/external-reminders/scan-now`（`hasRole('ADMIN')`、`@AuditLog(module="NOTIFICATION", action="EXTERNAL_REMINDER_SCAN")`）：手动触发 24h 考前 + 2h 约前扫描；
   - `ExternalReminderProperties` Java POJO 默认 `enabled = false`、`scanIntervalMs = 300_000`、`scanInitialDelayMs = 60_000`、`allowDevFallback = true`；`application.yml` 默认 `${APP_EXTERNAL_REMINDER_ENABLED:true}`；
   - `ExternalReminderScheduler` 在 `@Scheduled` 上同时设置 `fixedDelayString` 与 `initialDelayString`；扫描时跳过已禁用用户、已退学学员以及无有效邮箱且未启 Webhook 的用户（不制造定时 `DEGRADED_DEV_LOG` 垃圾记录）；幂等键 `EXAM_24H:{regId}:{examDate}:{channel}` 与 `APPT_2H:{apptId}:{yyyyMMddHHmm}:{channel}`（严格取自 `appointment.getAppointmentTime()` 按 `Asia/Shanghai` 格式化），命中 `uk_ext_reminder_dedup` 自动跳过，单条异常隔离不阻塞同批其余用户。

---

## 5. 前端架构与 UX 契约（`vue/`）

### 5.1 独立 API 模块与 `.ics` Blob 错误解包
- **`vue/src/api/studyPlus.js`**：`fetchStudyCatalog`、`fetchStudyQuestions`、`fetchQuestionMnemonic`、`fetchPracticeProgress`、`savePracticeProgress`、`submitStudyCheckin`、`fetchStudyHeatmap`、`downloadOfflinePack`、`syncOfflineProgress`、`batchImportQuestions`、`seedBuiltinQuestions`。
- **`vue/src/api/externalNotify.js`**：`downloadAppointmentIcs`、`downloadExamRegistrationIcs`、`fetchExternalReminderPrefs`、`updateExternalReminderPrefs`、`fetchExternalReminderLogs`、`sendTestExternalReminder`、`triggerExternalReminderScan`。其中 `unwrapIcsBlob(blob)` 在 `responseType: 'blob'` 返回 `application/json` 时读取文本并抛出 `envelopeError(parsed.code, message, 200)`，防止服务端异常响应被误保存为 `.ics` 文件。

### 5.2 R1 + R2 前端能力组件
- **纯 SVG 标志与交警手势图库**：`vue/public/signs/*.svg` 共 20 枚内置矢量图（12 交通标志 + 8 交警手势）+ `vue/src/features/exam/signAndGestureCatalog.js` + `vue/src/components/exam/TrafficSignVisual.vue`，无缝嵌入 `ExamQuestion.vue`、专项练题与题库管理。
- **通勤语音听题（`vue/src/components/exam/CommuterAudioPlayer.vue`）**：基于 `window.speechSynthesis`（`zh-CN`）+ 动态兜底超时计时器防止语音引擎挂死；支持 `全题+口诀` / `仅口诀速听`、`0.9x/1.0x/1.25x`、静音文字随行滚动模式与自动连播开关。
- **学习热力图（`vue/src/components/exam/StudyHeatmapCard.vue`）**：纯 SVG 26 周（182 天）5 档热力网格，自适应浅/深工作台主题，展示连续打卡天数、累计刷题数与一键打卡按钮。
- **业务页联动**：
  - `MockExam.vue` / `MockExamSetup.vue` / `MockExamPanel.vue` / `ExamHub.vue` 支持车型（`C1/C2/A/B/D/E/F`）、地区（全国/省市）、专项（交通标志/交警手势）、顺序断点续刷、背题模式（答案+口诀）、通勤语音听题与 `OfflinePackPanel.vue` 离线刷题包下载/离线练题/联网增量同步，同时 100% 兼容 `MockExam.test.js`、`MockExamPanel.test.js`、`ExamHub.test.js`、`HomePage.test.js` 既有断言；
  - `QuestionList.vue` 支持多车型/地区/专项筛选与录入、JSON/CSV 批量导入弹窗与内置种子初始化按钮；
  - `AuditAndModeration.vue` 补全 `NOTIFICATION`（「站外提醒」）模块及 `QUESTION_BATCH_IMPORT` / `QUESTION_SEED_BUILTIN` / `EXTERNAL_REMINDER_PREF_UPDATE` / `EXTERNAL_REMINDER_SCAN` 动作标签。

### 5.3 R3 纯 SVG 科二点位模拟器
- **纯 JS 运动学引擎（`vue/src/features/exam/subject2Engine.js`）**：实现 `REVERSE_PARKING`、`PARALLEL_PARKING`、`RIGHT_ANGLE_TURN`、`S_CURVE` 4 项场地几何、`createScenarioState`、`setGear`、`setSteer`、`stepVehicle`、`applyGuidedStep`、`evaluateBoundary` 与车身四角对线段精确碰撞判定（压线置 `LINE_CROSSED`，完成全部点位置 `PASSED`）。
- **UI 组件（`Subject2Simulator.vue` & `Subject2SimulatorPage.vue`）**：
  - 俯视 2D 纯 SVG 场地标线、实时车身+前轮偏转角+后视镜+轨迹折线+当前目标点位呼吸圈；
  - 左右后视镜提示卡、`-540° ~ +540°` 方向盘转角可视化、5 档快捷转向键（`>= 44px` 拇指热区）、`D`/`R` 挡位切换、`步进移动`、`点位指引演示`、`重置`；
  - **独立路由 / PWA standalone 导航条**：当经由公开路由 `/subject2-sim` 或 PWA `standalone` 模式打开时，顶部渲染独立导航栏（`返回首页` / `进入刷题工作台`）并自带完整 CSS 变量兜底。

### 5.4 R4 深度移动 H5 + 底部 TabBar + PWA + IndexedDB
- **PWA 基础件**：
  - `vue/public/manifest.webmanifest`（`display: "standalone"`, `start_url: "/"`, `theme_color: "#2563eb"`, `icons` 引用 `/icons/app-icon.svg` 与 `/icons/app-icon-maskable.svg`）；
  - `vue/index.html` 配置 `manifest`、`apple-mobile-web-app-capable` 与 `viewport-fit=cover`；
  - `vue/public/sw.js`：**严格放行 `/api/`、`/ws/`、`/sw.js` 与非 GET 请求**；`request.mode === 'navigate'` 与 `/index.html` 采用 **network-first**（防旧 HTML 引用失效哈希脚本），`/assets/*`、`/signs/*`、`/icons/*` 采用 **cache-first**；`vue/src/main.js` 使用 `register('/sw.js', { updateViaCache: 'none' })`；
  - `vue/src/utils/offlineDb.js`：IndexedDB（无 `indexedDB` 时自动降级内存 Map）管理离线包与待同步错题队列，**严格按 `identityKey`（`resolveOfflineIdentityKey` 生成 `STUDENT:{id}` 或 `GUEST`）分区读写与清理**，防止同浏览器切换账号后跨账号误同步错题。
- **移动端底部 TabBar 与页面零溢出**：
  - `MobileBottomTabBar.vue` 在 `MainLayout.vue` 与 `HomePage.vue` `<= 768px` 视口下固定展示（`首页`、`刷题模拟`、`约车报考`、`消息`+未读红点、`我的` 快捷抽屉直达全功能入口）；
  - 移动端容器底部预留 `padding-bottom: calc(68px + env(safe-area-inset-bottom))`，`GuestInquiryWidget.vue` 悬浮触发器在 `<= 768px` 下抬升至 `bottom: calc(76px + env(safe-area-inset-bottom))` 避免遮挡；
  - `BillingCenter.vue` 在 `<= 768px` 初始化默认 `payChannel = 'WAP_H5'`，确保手机端下单直走支付宝 `WAP_H5` / `/mock-cashier?channel=WAP_H5`；
  - 首页与工作台高频页（`HomePage`、刷题、科二模拟、约车、报考、班型订单、IM、学车档案）确保 `375×812` 竖屏 `scrollWidth <= innerWidth`。

### 5.5 R5 前端集成
- `AppointmentList.vue`（`BOOKED`/`CHECKED_IN`/`COMPLETED` 行）与 `ExamRegistration.vue` / `ExamCollaborationWorkbench.vue`（`APPROVED` 且有 `examDate`）接入一键 `.ics` 日历导出按钮；
- `AlertCenterDrawer.vue` 与 `ExamCollaborationWorkbench.vue` 接入 `ExternalReminderCard.vue`（配置邮件开关、接收邮箱、考前 24h/约前 2h 开关、Webhook 开关、HTTPS Webhook URL、更新/清空密钥、发送测试提醒与最近脱敏投递记录展示）。

---

## 6. 分里程碑实现架构（Milestone 1–6）

- **M1（串行底座）**：`V20261233`/`R20261233`、`YdtApplication`、`BizQuestion`/`QuestionExamVO`/`MockStartRequest`、`PiiCryptoService.encryptSecret`/`decryptSecret`、`SecurityConfig`、`PublicRateLimitProperties`/`Guard`、`application.yml`/`application-test.yml`、`Pkg4MigrationContractTest`、`FlywayMySqlIntegrationTest`（`20261233` 基线、`migrationsExecuted >= 24`、`V20261234` 模拟升级与 `v20261233ForwardRollbackAndReapplyDrillOnIsolatedDatabase`）、`GoldenSetEvaluationIT` & `MybatisPlusTransactionalRollbackIT`（隔离种子与定时任务）。
- **M2（后端轨 A，Wave 1 并行）**：`QuestionQueryService`、`QuestionController`（写路径校验 + `batch-import` + `seed-builtin` + 口诀缓存联动失效）、`MockExamService`（缓存安全内存筛选）、`com.jiakao.ydt.studyplus.*`（`MultiLicenseQuestionSeedService`、`StudyPlusService`/`Controller`、断点/打卡热力图/口诀/离线包/离线错题同步）。
- **M3（后端轨 B，Wave 1 并行）**：`AppointmentController` & `ExamRegistrationController`（`.ics` 严格权限与防 CRLF 注入）、`com.jiakao.ydt.extnotify.*`（`IcsCalendarBuilder`、`ExternalNotifyChannel` 三实现、`WebhookUrlValidator` 双阶段 SSRF 校验与脱敏、`ExternalReminderService`/`Controller`/`Scheduler`）。
- **M4（前端轨 A，Wave 2 并行）**：`vue/public/**`（`manifest.webmanifest`、`sw.js`、`icons/*.svg`、20 张 `signs/*.svg`）、`index.html`、`main.js`、`api/studyPlus.js`、`api/externalNotify.js`（含 `unwrapIcsBlob`）、`utils/offlineDb.js`、`features/pwa/usePwaOffline.js`、`features/exam/subject2Engine.js`、`signAndGestureCatalog.js`、`TrafficSignVisual.vue`、`CommuterAudioPlayer.vue`、`StudyHeatmapCard.vue`、`Subject2Simulator.vue`、`OfflinePackPanel.vue`、`ExternalReminderCard.vue`、`Subject2SimulatorPage.vue`。
- **M5（前端轨 B，Wave 3 串行）**：`routes.js`、`MainLayout.vue`、`MobileBottomTabBar.vue`、`GuestInquiryWidget.vue`、`MockExam*`/`ExamQuestion`/`ExamHub`/`HomePage`、`QuestionList`/`AuditAndModeration`、`AppointmentList`/`ExamRegistration`/`ExamCollaborationWorkbench`/`AlertCenterDrawer`、`BillingCenter`（`WAP_H5` 移动端默认）与 `375px` 全局自适应集成。
- **M6（串行收官验收）**：MySQL 8.0.46 24 版本全链及本地 `jiakao_yidiantong` 同步、全量 Maven/Vitest/Vite 回归、`375×812` & `1280×800` 无头浏览器端到端验证、本设计文档与验收证据归档、`--no-ff` 合入 `main`、打标 `post-saas-pkg4` 并推送 `origin`。

---

## 7. 包 4 验收标准（`AC-S4-01`–`AC-S4-12`）

| 编号 | 验收维度 | 通过条件 |
| --- | --- | --- |
| `AC-S4-01` | 数据库迁移与纯结构基线 | `V20261233`/`R20261233` 在 MySQL 8.0.46 隔离库完成 24 版本全链与正反向零漂移（`biz_question` 空库零新增行、4 新表 `utf8mb4_unicode_ci` 无外键），打包 JAR 精确含 24 `V*.sql` / 0 `R*.sql` |
| `AC-S4-02` | 多车型/地区/专项筛选与导入 | `C1/C2/A/B/D/E/F` 精确 token 筛选、`regionCode`、交通标志/交警手势（20 枚内置 SVG）正常；管理员 JSON/CSV `batch-import` 与 `seed-builtin` 幂等可用并实时失效题库缓存 |
| `AC-S4-03` | 断点续刷、背题与学习热力图 | 登录用户支持顺序断点读取/自动持久化、背题模式（答案+解析+口诀）及每日打卡与 26 周纯 SVG 连续打卡热力图 |
| `AC-S4-04` | 语音听题与防作弊零降级 | 基于原生 `window.speechSynthesis` 实现通勤听题与口诀速听（不支持/静音自动降级文字滚动）；活跃 `SIMULATION` 会话严禁获取口诀、离线包及被透传答案 |
| `AC-S4-05` | 纯 SVG 科二点位模拟器 | 零 3D 依赖实现倒车入库/侧方停车/直角转弯/曲线行驶 2D 俯视交互模拟、运动学转向/挡位/后视镜点位提示与四角越线碰撞判定；独立 `/subject2-sim` 自带顶栏导航 |
| `AC-S4-06` | PWA、Service Worker 与离线同步 | `manifest.webmanifest`、`sw.js`（`navigate` network-first，严禁缓存 `/api/*`）与按 `identityKey` 分区隔离的 IndexedDB 离线刷题包下载及联网增量同步错题本全通 |
| `AC-S4-07` | 深度移动 H5 与 `WAP_H5` 衔接 | `375×812` 手机竖屏下高频页面零横向溢出，展示底部 `MobileBottomTabBar` 与避让悬浮气泡；`BillingCenter` 移动端默认 `WAP_H5` 支付通道 |
| `AC-S4-08` | `.ics` 日程导出与安全边界 | 已确认预约（`-PT2H`）与已过审报考（`-PT24H`）导出标准 RFC 5545 `.ics`（防 CRLF 注入、UTF-8 75 octet 折行、同校教练 IDOR 隔离及前端 JSON Blob 错误识别） |
| `AC-S4-09` | 站外邮件/Webhook SPI 与 SSRF 防护 | 支持订阅配置、AES-256-GCM 大小写敏感密钥加密（无主密钥写密钥报 400）、双阶段全网段 SSRF 拦截、URL query 脱敏、HMAC 签名与无真实凭据安全 `DEGRADED_DEV_LOG` 降级 |
| `AC-S4-10` | 24h/2h 定时扫描与防重日志 | `ExternalReminderScheduler` 默认受 `app.external-reminder.enabled` 与 `initialDelayString` 保护；按 `EXAM_24H`/`APPT_2H` 业务时间键幂等去重且单条失败不阻塞同批 |
| `AC-S4-11` | 既有锁定契约 100% 保护 | 0 新增前后端依赖；4 组侧边栏菜单顺序、既有单测、`HomeChatToolCatalog`、`BizAiMessage`、`golden/v1`、`agent-graphs.yml` 全数零回归 |
| `AC-S4-12` | 全量回归、E2E 实测与归档 | 后端 Maven、前端 Vitest 与 Vite 生产构建全绿（高于 `1,946 / 1,395` 基线）；`375×812` 与 `1280×800` 无头浏览器 E2E 零报错/零溢出现实通过并完成 `post-saas-pkg4` 合入推送 |

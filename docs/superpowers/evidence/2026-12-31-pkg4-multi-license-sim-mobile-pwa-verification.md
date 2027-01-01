# 商用 SaaS 演进 · 包 4（多车型题库、语音听题、纯 SVG 科二模拟、深度移动 H5+PWA、日程导出与站外提醒）验收证据

| 项目 | 记录 |
|---|---|
| 验收日期 | 2026-12-31（详细设计、分轨并行交付、Gate 1 门禁、Gate 2 后端/前端独立审校与 Challenger 边缘对抗加固、真实 Edge `375×812` & `1280×800` E2E 收官） |
| 总路线图 | `docs/superpowers/specs/2026-12-28-saas-commercial-evolution-roadmap.md` |
| 设计规格 | `docs/superpowers/specs/2026-12-31-pkg4-multi-license-sim-mobile-pwa-design.md` |
| 开发分支 | `feat/pkg4-multi-license-sim-mobile-pwa`（基于 `main` `post-saas-pkg3`，包 4 终审 `--no-ff` 合入 `main` 后打锚点标签 `post-saas-pkg4`） |
| 数据库迁移 | **1 份加性迁移**：`database/migrations/V20261233__saas_pkg4_multi_license_sim_mobile_pwa.sql` 与配对回滚 `R20261233__saas_pkg4_multi_license_sim_mobile_pwa.sql`（为 `biz_question` 加性追加可空列 `license_types`、`region_code`、`special_topic` 与索引 `idx_question_subject_topic`、`idx_question_region`，历史 `NULL` 视为 `C1,C2` / 全国通用且零影响 `golden/v1`；新建 `biz_practice_progress`、`biz_study_checkin`、`biz_external_reminder_pref`、`biz_external_reminder_log` 共 **4 张 `utf8mb4_unicode_ci` 无外键表**；严格零触碰 `biz_review.uk_student_user` 与 `biz_question` 迁移 SQL `INSERT`；Flyway 链扩展至 **24 份 `V*.sql`**，本地 `jiakao_yidiantong` 已同步至 `v20261233`） |
| 依赖变更 | `springboot/pom.xml`：**0 新增依赖**（0 diff）；`vue/package.json` 与 `vue/package-lock.json`：**0 新增依赖**（0 diff） |
| **最终验收结论** | **PASS（`AC-S4-01`–`AC-S4-12` 全 12 项验收通过；MySQL 8.0.46 隔离库 24 版本全链、本地零漂移与 `V20261233`/`R20261233` 正反向重放 21/21 PASS；后端全量 1993 tests 0F/0E/24 外部跳过 + 打包 JAR 精确含 24 `V*.sql` / 0 `R*.sql`；前端全量 146 文件 / 1450 tests + Vite 4916 模块构建全绿；Gate 2 后端/前端审校 0 P0 / 0 P1 且 Challenger 后端 `Pkg4EdgeCaseChallengerTest` 9/9 + 前端 `pkg4Challenger.test.js` 9/9 全绿；真实 Microsoft Edge `375×812` & `1280×800` E2E 0 控制台报错 / 0 未捕获异常 / 0 HTTP 4xx/5xx / 0 横向溢出全绿）** |

---

## 1. 验收标准逐项核对（`AC-S4-01`–`AC-S4-12`）

| AC 编号 | 交付内容与核验要点 | 关键文件与测试 | 结论 |
|---|---|---|---|
| **AC-S4-01** | `V20261233` 与 `R20261233` 在真实 MySQL 8.0.46 隔离库完成 24 版本全链正向迁移、`biz_question` 3 列 + 2 索引与 4 新表 `utf8mb4_unicode_ci` 零外键核验（空库 `SELECT COUNT(*) FROM biz_question == 0` 且 `biz_review.uk_student_user` 完好）、`R20261233` 回滚零漂移及重放零漂移演练（21/21 PASS）；本地 `jiakao_yidiantong` 已同步至 `v20261233` 且与全新空库零模式漂移；打包 JAR 精确含 24 `V*.sql` / 0 `R*.sql`；`app.questions.builtin-seed-enabled=false` 与 `app.external-reminder.enabled=false` 隔离测试/黄金集环境。 | `V20261233__saas_pkg4_multi_license_sim_mobile_pwa.sql`、`R20261233__saas_pkg4_multi_license_sim_mobile_pwa.sql`、`YdtApplication.java`、`FlywayBaselineSchemaContractTest`（4/4）、`FlywayMySqlIntegrationTest`（11/11）、`Pkg4MigrationContractTest`（6/6） | **PASS** |
| **AC-S4-02** | `QuestionQueryService`、`MockExamService` 与 `QuestionController` 支持 `C1/C2/A/B/D/E/F` 精确 token 筛选（含 `A1/A2/A3->A`、`B1/B2->B` 归并，保护既有 `@Cacheable` 缓存键，仅 `SIMULATION` 允许 `C1,C2` 补齐）、`regionCode` 与 `specialTopic`（`TRAFFIC_SIGN` / `POLICE_GESTURE` + 20 枚内置纯 SVG `/signs/*.svg`）；写路径统一校验归一化并在改删时清理口诀缓存；`MultiLicenseQuestionSeedService` 提供 ≥28 题幂等精选种子，管理员支持 JSON/CSV `POST /api/questions/batch-import`（上限 500 题）与 `POST /api/questions/seed-builtin`（`@AuditLog(QUESTION)`）。 | `BizQuestion.java`、`QuestionExamVO.java`、`MockStartRequest.java`、`QuestionQueryService.java`、`QuestionController.java`、`MockExamService.java`、`MultiLicenseQuestionSeedService.java`、`QuestionList.vue`、`TrafficSignVisual.vue`、`MultiLicenseFilteringAndMockExamTest`、`MultiLicenseQuestionSeedServiceTest` | **PASS** |
| **AC-S4-03** | `StudyPlusController`/`StudyPlusService` 交付 `GET /api/study-plus/catalog`、`GET /api/study-plus/questions`、顺序断点续刷（`GET/PUT /api/study-plus/progress` 原子 `upsertProgress`）、背题模式（直出答案 + 解析 + 速记口诀）、每日打卡（`POST /api/study-plus/checkin` 按 `Asia/Shanghai` 自然日原子累计）与 26 周（182 天）纯 SVG 5 档自适应热力图（`GET /api/study-plus/heatmap` + `StudyHeatmapCard.vue`）。 | `StudyPlusController.java`、`StudyPlusService.java`、`BizPracticeProgress.java`、`BizStudyCheckin.java`、`StudyHeatmapCard.vue`、`MockExam.vue`、`StudyPlusServiceTest`、`StudyHeatmapCard.test.js`、`MockExamStudyPlus.test.js` | **PASS** |
| **AC-S4-04** | `CommuterAudioPlayer.vue` 零外部依赖复用浏览器原生 `window.speechSynthesis`（`lang='zh-CN'` + 动态 `onend` 兜底计时器防挂死），支持「全题+口诀」/「仅口诀速听」/`0.9x/1.0x/1.25x` 语速及不支持/静音时「文字随行滚动 + 节奏推进」降级；`POST /api/study-plus/mnemonic` 优先 `HOME_CHAT` 轻模型（2.5s 超时 + `<think>` 剥离 + Redis/本地 LRU 缓存）并零报错回落确定性口诀；活跃 `SIMULATION` 会话严禁获取口诀、离线包及被透传答案（`redactedBySimulation=true` 或 400 `EXAM_TUTOR_FORBIDDEN_DURING_SIMULATION`）。 | `CommuterAudioPlayer.vue`、`StudyPlusController.java`、`StudyPlusService.java`、`SecurityConfig.java`、`PublicRateLimitGuard.java`、`CommuterAudioPlayer.test.js`、`StudyPlusControllerTest`、`Pkg4EdgeCaseChallengerTest` | **PASS** |
| **AC-S4-05** | 零重型 3D 依赖交付纯 JS 2D 阿克曼/自行车运动学引擎 `subject2Engine.js` 与纯 SVG 俯视交互组件 `Subject2Simulator.vue` / `Subject2SimulatorPage.vue`：完整覆盖 `REVERSE_PARKING`（倒车入库）、`PARALLEL_PARKING`（侧方停车）、`RIGHT_ANGLE_TURN`（直角转弯）、`S_CURVE`（曲线行驶）4 大科目二项目，支持 `D/R/N` 挡位、`-540°~+540°` 转向与 5 档快捷按键、步进/指引演示、轨迹折线、后视镜点位弹窗提示及车身四角越线碰撞判定（`LINE_CROSSED` / `PASSED`）；公开路由 `/subject2-sim` 自带顶栏导航与 CSS 变量兜底。 | `subject2Engine.js`、`Subject2Simulator.vue`、`Subject2SimulatorPage.vue`、`subject2Engine.test.js`、`Subject2Simulator.test.js`、`Subject2SimulatorPage.test.js`、`pkg4Challenger.test.js` | **PASS** |
| **AC-S4-06** | 交付原生 `vue/public/manifest.webmanifest`（`display: "standalone"` + `/icons/app-icon*.svg`）、`vue/public/sw.js`（严格放行 `/api/`、`/ws/`、`/sw.js` 与非 GET 请求；`navigate` 与 `/index.html` 走 network-first 防旧壳引用失效哈希资产；静态 `/assets/*`、`/signs/*`、`/icons/*` 走 cache-first）、`vue/src/main.js` 安全注册与 `vue/src/utils/offlineDb.js`（按 `identityKey` 分区隔离存储离线刷题包与待同步错题队列，支持无 `indexedDB` 内存降级）；`GET /api/study-plus/offline-pack` + `POST /api/study-plus/offline-sync`（`STUDENT` 最多 200 条逐题验真并调用 `BizWrongBookMapper.upsertWrongBook` 同步错题本）。 | `manifest.webmanifest`、`sw.js`、`index.html`、`main.js`、`offlineDb.js`、`usePwaOffline.js`、`OfflinePackPanel.vue`、`offlineDb.test.js`、`usePwaOffline.test.js`、`OfflinePackPanel.test.js`、`pkg4Challenger.test.js` | **PASS** |
| **AC-S4-07** | `375×812` 手机竖屏下首页与工作台高频页面（`HomePage`、`/login`、`/subject2-sim`、`/app/mock-exam`、`/app/billing`、`/app/appointments`、`/app/exam-reg`、`/app/messages`、`/app/subject2-sim`）全部 `scrollWidth <= innerWidth` 零横向溢出；`MobileBottomTabBar.vue` 在 `<= 768px` 固定展示（含「我的」快捷抽屉），`GuestInquiryWidget.vue` 在移动端抬升避让；`BillingCenter.vue` 在 `<= 768px` 初始化默认 `payChannel = 'WAP_H5'` 衔接包 3 手机网站支付 / `/mock-cashier?channel=WAP_H5`。 | `MobileBottomTabBar.vue`、`MainLayout.vue`、`HomePage.vue`、`GuestInquiryWidget.vue`、`BillingCenter.vue`、`tailwind.css`、`pkg4M5Integration.test.js`、Edge `375×812` E2E | **PASS** |
| **AC-S4-08** | `GET /api/appointments/{id}/ics`（`-PT2H` `VALARM`）与 `GET /api/exam-registrations/{id}/ics`（`-PT24H` `VALARM`）交付标准 RFC 5545 `.ics` 导出（`TZID=Asia/Shanghai`、`Content-Type: text/calendar; charset=utf-8`、`nosniff`）；`IcsCalendarBuilder` 剥离 `\r\n`/孤立 `\r`/控制字符防 CRLF 注入并按 UTF-8 75 octet 安全折行；严守报考同校绑定教练 IDOR 校验与 `CANCELLED`/未过审拦截；前端 `externalNotify.js` `unwrapIcsBlob` 正确解包 JSON 错误 Blob。 | `IcsCalendarBuilder.java`、`AppointmentController.java`、`ExamRegistrationController.java`、`AppointmentList.vue`、`ExamRegistration.vue`、`ExamCollaborationWorkbench.vue`、`externalNotify.js`、`IcsCalendarBuilderAndControllerTest`、`externalNotify.test.js`、`Pkg4EdgeCaseChallengerTest`、`pkg4Challenger.test.js` | **PASS** |
| **AC-S4-09** | 交付 `ExternalNotifyChannel` SPI（`EmailExternalNotifyChannel` 复用包 1 SMTP、`WebhookExternalNotifyChannel` + `DevLogExternalNotifyChannel`）；`PiiCryptoService` 新增大小写敏感 `encryptSecret`/`decryptSecret`（`AAD_EXTERNAL_WEBHOOK_SECRET`），未配置主密钥保存 `webhookSecret` 返回 400；`WebhookUrlValidator` 在保存与投递双阶段校验 `https://`、禁 userinfo/fragment、剥离末尾 `.` 防 `localhost.` 等保留域名绕过、解析全量 IP 拦截私网/回环/链路本地/CGNAT/IPv6 特殊网段并剥离 `?query` 脱敏；未配置真实凭据测试提醒返回零报错 `DEGRADED_DEV_LOG`。 | `PiiCryptoService.java`、`ExternalNotifyChannel.java`、`EmailExternalNotifyChannel.java`、`WebhookExternalNotifyChannel.java`、`DevLogExternalNotifyChannel.java`、`WebhookUrlValidator.java`、`ExternalReminderController.java`、`ExternalReminderService.java`、`ExternalReminderCard.vue`、`WebhookUrlValidatorTest`、`ExternalNotifyChannelsTest`、`Pkg4EdgeCaseChallengerTest` | **PASS** |
| **AC-S4-10** | `ExternalReminderScheduler` 受 `app.external-reminder.enabled` 与 `initialDelayString` 保护；扫描跳过禁用/退学用户及未配置任何有效目标的用户（定时不产生无效 `DEGRADED_DEV_LOG` 流水）；按 `EXAM_24H:{regId}:{examDate}:{channel}` 与 `APPT_2H:{apptId}:{yyyyMMddHHmm}:{channel}`（严格取自 `appointmentTime`）命中 `uk_ext_reminder_dedup` 幂等去重，单条异常隔离不阻塞同批后续用户；管理员支持 `POST /api/external-reminders/scan-now`。 | `ExternalReminderProperties.java`、`ExternalReminderScheduler.java`、`ExternalReminderService.java`、`BizExternalReminderPref.java`、`BizExternalReminderLog.java`、`ExternalReminderServiceAndSchedulerTest`、`Pkg4EdgeCaseChallengerTest` | **PASS** |
| **AC-S4-11** | `pom.xml`、`vue/package.json`、`vue/package-lock.json`、`golden/`、`agent-graphs.yml`、`HomeChatToolCatalog.java`、`BizAiMessage.java` **0 diff**；侧边栏严格维持 4 组连续菜单顺序（`Subject2Sim` 挂入 `考试与题库`，`/subject2-sim` 置于 `NotFound` 前）；包 4 前端新接口全数置于独立 `vue/src/api/studyPlus.js` 与 `vue/src/api/externalNotify.js`，零触碰既有 `vi.mock` 模块；`AuditAndModeration.vue` 补齐 `NOTIFICATION` 及 4 项动作中文审计标签。 | `routes.js`、`MainLayout.vue`、`AuditAndModeration.vue`、`vue/src/api/studyPlus.js`、`vue/src/api/externalNotify.js`、`routes.test.js`、`MainLayout.test.js`、`studyPlus.test.js`、`externalNotify.test.js` | **PASS** |
| **AC-S4-12** | 后端全量 **1993 tests**（0F/0E/24 外部跳过，+47 over 1946）、JAR 打包（24 `V*.sql` / 0 `R*.sql`）、MySQL 8.0.46 24 版本全链与正反向零漂移（21/21）、前端 **146 文件 / 1450 tests**（+17 文件 / +55 tests over 129/1395）、Vite **4916 模块**生产构建，以及真实 Microsoft Edge `375×812` & `1280×800` 端到端链路实测（0 控制台报错 / 0 未捕获异常 / 0 HTTP 4xx/5xx / 0 横向溢出）全绿。 | 全量后端 Maven、MySQL 8 Flyway、Vitest、Vite build 与 Edge E2E 实测 | **PASS** |

---

## 2. 真实命令与浏览器验证记录

| 验证项 | 命令与范围 | 退出码 | 实测结果 |
|---|---|---:|---|
| 依赖与锁定契约检查 | `git diff --stat main -- springboot/pom.xml vue/package.json vue/package-lock.json springboot/src/test/resources/golden/ springboot/src/main/resources/agent-graphs.yml springboot/src/main/java/com/jiakao/ydt/agent/home/HomeChatToolCatalog.java springboot/src/main/java/com/jiakao/ydt/entity/BizAiMessage.java` | `0` | 输出为空（**0 diff**，全部依赖清单与锁定契约资产零变更） |
| 本地 MySQL 8.0.46 迁移与 24 版本隔离库正反向演练 | 本地 `jiakao_yidiantong` 同步至 `v20261233`；`RUN_MYSQL_FLYWAY_TESTS=true` 下执行 `springboot/`：`mvn -s ../.tools/maven-settings.xml test "-Dtest=FlywayBaselineSchemaContractTest,FlywayMySqlIntegrationTest,Pkg4MigrationContractTest"` | `0` | **Tests run: 21, Failures: 0, Errors: 0, Skipped: 0**（`01:11 min`；`FlywayBaselineSchemaContractTest` 4/4 + `FlywayMySqlIntegrationTest` 11/11 + `Pkg4MigrationContractTest` 6/6：空库 24 版本全链与 `jiakao_yidiantong` 零漂移、`20261233` 基线+模拟 `V20261234`、`V20261233`/`R20261233` 正向→回滚→重放零漂移、`biz_question` 空库 0 行与 `biz_review.uk_student_user` 完好全绿） |
| 后端全量单测 | `springboot/`：`mvn -s ../.tools/maven-settings.xml test` | `0` | **Tests run: 1993, Failures: 0, Errors: 0, Skipped: 24**（`01:26 min`；高于 1,946 基线，含 `Pkg4EdgeCaseChallengerTest` 9/9；24 项跳过均为受控 MySQL / 真实模型 Key / MyBatis IT 环境门禁） |
| 后端 JAR 打包与迁移包核验 | `springboot/`：`mvn -s ../.tools/maven-settings.xml package -DskipTests` + `jar tf target/jiakao-ydt-server-1.0.0.jar` | `0` | **BUILD SUCCESS（`7.871 s`）**；JAR 内精确包含 **24 份 `V*.sql`**（`V20260101` 至 `V20261233`）与 **0 份 `R*.sql`** |
| 前端全量单测 | `vue/`：`npx.cmd vitest run` | `0` | **Test Files 146 passed (146) \| Tests 1450 passed (1450)**（`92.17 s`，高于 129 文件 / 1,395 基线，含 `pkg4Challenger.test.js` 9/9，0 失败 / 0 跳过） |
| 前端生产构建与 PWA 产物核验 | `vue/`：`npm.cmd run build`（`vite build`） | `0` | **✓ 4916 modules transformed, built in 13.70s**（0 错误）；`dist/manifest.webmanifest`、`dist/sw.js`、`dist/signs/*.svg`（20 枚）与 `dist/icons/*.svg`（2 枚）齐备 |
| 真实浏览器 `375×812` & `1280×800` E2E 回归 | 启动打包 JAR（`18080`，`APP_PAYMENT_PROVIDER=mock`、`SPRING_CACHE_TYPE=simple`）+ Vite 代理（`15173`），无头 Microsoft Edge 实测全链路并清理临时测试数据 | `0` | **0 Console Errors / 0 Uncaught Page Errors / 0 HTTP 4xx/5xx / 0 横向溢出（`29 s`）**：验证 `/manifest.webmanifest`（HTTP 200 `standalone`）与 `navigator.serviceWorker.ready`（`/sw.js`）；`375×812` 全部 9 条高频页面 `scrollWidth <= 375`、`MobileBottomTabBar` 与「我的」抽屉正常；`/subject2-sim` 4 大科二项目切换、转向/步进/点位引导及压线 `LINE_CROSSED` 判定；`/app/mock-exam` 多车型（`A`/`D`/`HB`）+ 背题/口诀 + 语音听题 + 热力图打卡；离线刷题包下载→`setOffline(true)` 答错计入 IndexedDB→恢复联网同步 `POST /api/study-plus/offline-sync` 归零；`/app/billing` 默认 `WAP_H5` 下单跳转 `/mock-cashier?channel=WAP_H5` 支付建档；约车（`-PT2H`）与报考（`-PT24H`）`.ics` 导出；`/app/exam-reg` `ExternalReminderCard` 保存真实 MySQL 偏好、发送测试触发 `DEGRADED_DEV_LOG` 中文回执及拦截 `http://127.0.0.1/hook` 与 `https://localhost./hook` SSRF；`1280×800` 桌面 5 页面零溢出；收尾清库 `left_users=0, left_pkgs=0, left_tpls=0, left_appts=0, left_exams=0` |

---

## 3. Gate 2 独立审查与 Challenger 对抗加固闭环摘要

全包经历「M1 安全与迁移底座 → M2/M3/M4 并行分轨交付 → M5 移动端全量集成 → Gate 1 与 Gate 2 独立后端/前端代码审校 + Challenger 边缘渗透测试 → 修复后全量门禁复跑」闭环（Gate 2 后端/前端终审均 **0 P0 / 0 P1**）：

1. **`BizExternalReminderPref` MyBatis-Plus 列名显式映射修正**：Challenger 实测 `TableInfoHelper` 发现 MyBatis-Plus 默认下划线转换会把 `remindExam24h` / `remindAppt2h` 映射为 `remind_exam24h` / `remind_appt2h`，与 `V20261233` DDL 列名 `remind_exam_24h` / `remind_appt_2h` 不匹配。已为 `BizExternalReminderPref.java` 补齐 `@TableField("remind_exam_24h")` 与 `@TableField("remind_appt_2h")`，并通过真实 MySQL 8 `PUT`/`GET /api/external-reminders/preferences` 读写端到端验证。
2. **`WebhookUrlValidator` 末尾点域名（Trailing-Dot）SSRF 绕过封堵**：Challenger 发现输入 `https://localhost./hook`、`https://metadata.google.internal./` 或 `https://foo.local./` 时，未剥离末尾点 `.` 会绕过域名黑名单并进入 DNS 查询。已在 `WebhookUrlValidator.validateAndNormalize` 域名归一化阶段循环剥离末尾 `.`，并在单测与真实 Edge E2E 中验证拦截 `https://localhost./hook`（返回 `Webhook 地址不允许指向本地或内网保留域名`）。
3. **Gate 2 & Challenger 其它 P2 健壮性与边缘加固**：
   - `IcsCalendarBuilder` CRLF/控制字符清洗与 UTF-8 按 75 octet 安全折叠（覆盖 3 字节中文字符边界不乱码）、同校未绑定教练 `.ics` IDOR 隔离及已取消预约 400 拦截；
   - `WebhookUrlValidator.maskUrl` 剥离 `?query` 令牌（如 `?access_token=...`）后落库与回显、`PiiCryptoService.encryptSecret` 大小写敏感与无主密钥 fail-closed（400）；
   - `QuestionQueryService`/`MockExamService` 精确车型 token 匹配（`A1->A` 绝不误命中 `C1`）、活跃 `SIMULATION` 题目剥离答案/拦截口诀、离线同步上限/存在性校验及 `ExternalReminderScheduler` 单条失败隔离；
   - `subject2Engine.js` 四大科二项目完整引导通关与强制撞线判定、`N` 挡禁行与 `[-540°, +540°]` 方向盘限幅；`offlineDb.js` 按 `identityKey`（`STUDENT:{id}` / `GUEST`）分区防跨账号串同步；`externalNotify.js` `.ics` JSON Blob 错误解包与 `sw.js` 严格绕过 `/api/`、`/ws/`、`/sw.js` 且 `navigate` 走 network-first。

---

## 4. 站外 SMTP 邮件 / HTTPS Webhook 启用与零配置开发降级运维指引（`AC-S4-09` / `AC-S4-10`）

系统基于 `ExternalNotifyChannel` SPI 提供「零付费零配置可跑默认兜底 + 环境变量即插即用真实投递」能力：

### 4.1 零配置本地开发与单测兜底（默认开箱即用）
- 当未配置 `MAIL_USERNAME` / `MAIL_PASSWORD` 且用户未启用真实可用 HTTPS Webhook 时，默认 `APP_MAIL_ALLOW_DEV_FALLBACK=true` 与 `APP_EXTERNAL_REMINDER_ALLOW_DEV_FALLBACK=true` 生效：
  - 手动触发 `POST /api/external-reminders/test` 自动走 `DevLogExternalNotifyChannel`，输出脱敏日志并返回 `DEGRADED_DEV_LOG` 中文状态提示，**零报错、不依赖外网邮箱账号**；
  - `ExternalReminderScheduler` 后台定时巡检自动跳过既无有效邮箱目标又未启用有效 Webhook 的用户，避免在日志表产生无效定时降级流水；
  - 单元测试上下文（`application-test.yml`、`GoldenSetEvaluationIT`、`MybatisPlusTransactionalRollbackIT`）默认关闭 `app.questions.builtin-seed-enabled=false` 与 `app.external-reminder.enabled=false`。

### 4.2 启用真实 SMTP 邮件与加密 HTTPS Webhook 提醒（`.env.local.ps1` 或环境变量）
1. 在本地 `.env.local.ps1` 或生产环境变量注入以下配置（**严禁将真实授权码或主密钥提交至 Git 或写入日志**）：
   ```powershell
   # 1. 复用包 1 SMTP 邮件通道（如 QQ 邮箱 SSL 465）
   $env:MAIL_HOST = "smtp.qq.com"
   $env:MAIL_PORT = "465"
   $env:MAIL_USERNAME = "<你的发信邮箱>"
   $env:MAIL_PASSWORD = "<16位 SMTP 授权码>"
   $env:MAIL_FROM = $env:MAIL_USERNAME

   # 2. 保存用户 Webhook 签名密钥所需的 32 字节 Base64 AES-256 主密钥（未配置时保存 webhookSecret 会返回 400）
   $env:APP_PII_MASTER_KEY = "<Base64编码的32字节AES-256主密钥>"

   # 3. 生产环境建议关闭开发日志降级并按需调整扫描周期（默认每 5 分钟扫描，启动延迟 60 秒）
   $env:APP_EXTERNAL_REMINDER_ENABLED = "true"
   $env:APP_EXTERNAL_REMINDER_SCAN_INTERVAL_MS = "300000"
   $env:APP_EXTERNAL_REMINDER_SCAN_INITIAL_DELAY_MS = "60000"
   $env:APP_EXTERNAL_REMINDER_ALLOW_DEV_FALLBACK = "false"
   $env:APP_MAIL_ALLOW_DEV_FALLBACK = "false"
   ```
2. 用户在 `/app/exam-reg`（或顶栏通知抽屉）的「站外日程与提醒订阅」卡片中启用邮件提醒或填入公网 `https://` Webhook 地址与可选签名密钥后，投递请求将附带 `X-YDT-Signature`（`HMAC-SHA256` hex），URL `?query` 参数在落库与列表回显中一律自动脱敏。

---

## 5. 下一阶段衔接指向

商用 SaaS 演进包 4 终审合并至 `main` 并打锚点 `post-saas-pkg4` 后，下一阶段按总路线图 [2026-12-28-saas-commercial-evolution-roadmap.md](../specs/2026-12-28-saas-commercial-evolution-roadmap.md) 启动 **包 5｜AI FinOps 成本路由、模型竞技场与生产常驻 RAG**（规划分支 `feat/pkg5-ai-finops-eval-arena-and-qdrant`、锚点 `post-saas-pkg5`、规划迁移 `V20261234`/`R20261234`）：交付 AI Token 成本核算看板、日/月预算软硬熔断与自动分级路由（`model-tiering`）、管理员黄金评测竞技场（Web 回放与多模型四象限对比）、轻量 Qdrant `RagVectorStore` 适配与 Compose `rag` Profile，以及 `dev/demo` 沙箱一键重置与五角色快切条。

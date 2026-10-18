# Spring Boot REST API 接口清单（全量）

- 项目根：`C:\Users\ASUS\IdeaProjects\DrivingTest-main\springboot`
- 扫描目录：`springboot\src\main\java\com\jiakao\ydt\controller\`
- 控制器总数：**24 个 `@RestController`**
- 接口总数：**88 个 handler 方法**（已用 `@(Get|Post|Put|Delete|Patch)Mapping` 机械计数交叉验证 = 88）
- 鉴权基础：`@EnableMethodSecurity`（`YdtApplication.java:14`）→ 方法级 `@PreAuthorize` 生效；`SecurityConfig` 采用 `anyRequest().authenticated()`，因此**未列入 permitAll 清单的一切接口都需要有效 JWT**。
- 注意：未认证/越权的响应是 **HTTP 200 + `R.fail(401/403)` JSON 体**（`authenticationEntryPoint` / `accessDeniedHandler` 显式 `res.setStatus(200)`），不是 HTTP 401/403。

---

## 0. 控制器与基础路径总览

| # | 控制器类 | 类级基础路径 | 文件路径 | 接口数 |
|---|---|---|---|---|
| 1 | AuthController | `/auth` | `springboot\src\main\java\com\jiakao\ydt\controller\AuthController.java` | 6 |
| 2 | UserController | `/users` | `springboot\src\main\java\com\jiakao\ydt\controller\UserController.java` | 4 |
| 3 | StudentController | `/students` | `springboot\src\main\java\com\jiakao\ydt\controller\StudentController.java` | 1 |
| 4 | StudentRosterController | `/roster` | `springboot\src\main\java\com\jiakao\ydt\controller\StudentRosterController.java` | 1 |
| 5 | StudentPortalController | `/student` | `springboot\src\main\java\com\jiakao\ydt\controller\StudentPortalController.java` | 3 |
| 6 | CoachController | `/coaches` | `springboot\src\main\java\com\jiakao\ydt\controller\CoachController.java` | 4 |
| 7 | SchoolController | `/schools` | `springboot\src\main\java\com\jiakao\ydt\controller\SchoolController.java` | 6 |
| 8 | EnrollmentController | `/enrollments` | `springboot\src\main\java\com\jiakao\ydt\controller\EnrollmentController.java` | 3 |
| 9 | AppointmentController | `/appointments` | `springboot\src\main\java\com\jiakao\ydt\controller\AppointmentController.java` | 3 |
| 10 | TrainingController | `/trainings` | `springboot\src\main\java\com\jiakao\ydt\controller\TrainingController.java` | 2 |
| 11 | ExamVenueController | `/exam-venues` | `springboot\src\main\java\com\jiakao\ydt\controller\ExamVenueController.java` | 9 |
| 12 | ExamRegistrationController | `/exam-registrations` | `springboot\src\main\java\com\jiakao\ydt\controller\ExamRegistrationController.java` | 3 |
| 13 | ExamScheduleController | `/exam-schedule` | `springboot\src\main\java\com\jiakao\ydt\controller\ExamScheduleController.java` | 1 |
| 14 | QuestionController | `/questions` | `springboot\src\main\java\com\jiakao\ydt\controller\QuestionController.java` | 6 |
| 15 | MockExamController | `/mock-exams` | `springboot\src\main\java\com\jiakao\ydt\controller\MockExamController.java` | 10 |
| 16 | WrongBookController | `/wrong-book` | `springboot\src\main\java\com\jiakao\ydt\controller\WrongBookController.java` | 2 |
| 17 | ReportController | `/reports` | `springboot\src\main\java\com\jiakao\ydt\controller\ReportController.java` | 7 |
| 18 | ReviewController | `/reviews` | `springboot\src\main\java\com\jiakao\ydt\controller\ReviewController.java` | 1 |
| 19 | AiChatController | `/ai` | `springboot\src\main\java\com\jiakao\ydt\controller\AiChatController.java` | 2 |
| 20 | AiConversationController | `/ai/conversations` | `springboot\src\main\java\com\jiakao\ydt\controller\AiConversationController.java` | 4 |
| 21 | AiAgentRunController | `/ai/agent-runs` | `springboot\src\main\java\com\jiakao\ydt\controller\AiAgentRunController.java` | 3 |
| 22 | DrivingAgentController | `/ai/driving-agent` | `springboot\src\main\java\com\jiakao\ydt\controller\DrivingAgentController.java` | 2 |
| 23 | RoleAgentController | `/ai/role-agent` | `springboot\src\main\java\com\jiakao\ydt\controller\RoleAgentController.java` | 2 |
| 24 | RagController | `/ai/rag` | `springboot\src\main\java\com\jiakao\ydt\controller\RagController.java` | 3 |
| | | | **合计** | **88** |

---

## 1. 认证（登录 / 注册 / 当前用户）

控制器：`AuthController` — `springboot\src\main\java\com\jiakao\ydt\controller\AuthController.java`（`@RequestMapping("/auth")`）

| 序号 | 模块 | HTTP方法 | 接口路径 | 方法名 | 权限/角色 |
|---|---|---|---|---|---|
| 1 | 认证 | POST | `/auth/login` | `login` | 公开（`permitAll`，SecurityConfig L53） |
| 2 | 认证 | POST | `/auth/register` | `register` | 公开（`permitAll`，L53） |
| 3 | 认证 | POST | `/auth/register/student` | `registerStudent` | 公开（`permitAll`，L54） |
| 4 | 认证 | POST | `/auth/register/coach` | `registerCoach` | 公开（`permitAll`，L54） |
| 5 | 认证 | POST | `/auth/register/school` | `registerSchool` | 公开（`permitAll`，L54） |
| 6 | 认证 | GET | `/auth/me` | `me` | 仅需登录（无 `@PreAuthorize`；方法内 `SecurityUtils.requireUser()`） |

---

## 2. 用户与账号管理（管理员创建教练/学员账号）

控制器：`UserController` — `springboot\src\main\java\com\jiakao\ydt\controller\UserController.java`（`@RequestMapping("/users")`）

| 序号 | 模块 | HTTP方法 | 接口路径 | 方法名 | 权限/角色 |
|---|---|---|---|---|---|
| 1 | 用户与账号管理 | GET | `/users` | `page` | `@PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")` + 手工数据范围：SCHOOL 强制 `schoolId` 过滤 |
| 2 | 用户与账号管理 | POST | `/users/coach` | `createCoach` | `@PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")` + `resolveSchoolId()`/`assertSchoolScope()`（SCHOOL 只能建本驾校） |
| 3 | 用户与账号管理 | POST | `/users/student` | `createStudent` | `@PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")` + 同上；额外校验 `coachId` 存在且同校 |
| 4 | 用户与账号管理 | PUT | `/users/{id}/status` | `status` | `@PreAuthorize("hasRole('ADMIN')")` |

---

## 3. 学员管理（学员查询 / 学车阶段）

控制器：
- `StudentController` — `springboot\src\main\java\com\jiakao\ydt\controller\StudentController.java`（`@RequestMapping("/students")`）
- `StudentRosterController` — `springboot\src\main\java\com\jiakao\ydt\controller\StudentRosterController.java`（`@RequestMapping("/roster")`）
- `StudentPortalController`（在籍信息部分）— `springboot\src\main\java\com\jiakao\ydt\controller\StudentPortalController.java`

| 序号 | 模块 | HTTP方法 | 接口路径 | 方法名 | 权限/角色 |
|---|---|---|---|---|---|
| 1 | 学员管理 | GET | `/students/options` | `options` | 仅需登录（无 `@PreAuthorize`）；方法内手工角色分支：COACH→本人学员、SCHOOL→本校、STUDENT→本人、ADMIN→全部，其他角色抛 `无权限查询学员选项` |
| 2 | 学员管理 | PATCH | `/roster/students/{studentRowId}/learning-stage` | `updateLearningStage` | `@PreAuthorize("hasAnyRole('ADMIN','SCHOOL','COACH')")` + 手工：SCHOOL 限本校、COACH 限本人名下学员 |
| 3 | 学员管理 | GET | `/student/enrollment` | `enrollment` | `@PreAuthorize("hasRole('STUDENT')")` |

---

## 4. 教练管理（教练下拉 / 教练排行榜 / 我的学员）

控制器：`CoachController` — `springboot\src\main\java\com\jiakao\ydt\controller\CoachController.java`（`@RequestMapping("/coaches")`）

| 序号 | 模块 | HTTP方法 | 接口路径 | 方法名 | 权限/角色 |
|---|---|---|---|---|---|
| 1 | 教练管理 | GET | `/coaches/my-students` | `myStudents` | `@PreAuthorize("hasRole('COACH')")` |
| 2 | 教练管理 | GET | `/coaches/public/rankings` | `publicRankings` | 公开（`permitAll`，GET `/coaches/public/**`，L56） |
| 3 | 教练管理 | GET | `/coaches/public/by-school` | `publicBySchool` | 公开（同上；入参 `schoolId` 必填） |
| 4 | 教练管理 | GET | `/coaches/options` | `options` | `@PreAuthorize("isAuthenticated()")` + 手工角色范围：SCHOOL/STUDENT 限本校、COACH 限本人、ADMIN 全部 |

---

## 5. 驾校管理

控制器：`SchoolController` — `springboot\src\main\java\com\jiakao\ydt\controller\SchoolController.java`（`@RequestMapping("/schools")`）

| 序号 | 模块 | HTTP方法 | 接口路径 | 方法名 | 权限/角色 |
|---|---|---|---|---|---|
| 1 | 驾校管理 | GET | `/schools/public/list` | `publicList` | 公开（`permitAll`，GET `/schools/public/**`，L55） |
| 2 | 驾校管理 | GET | `/schools/public/rankings` | `publicRankings` | 公开（同上） |
| 3 | 驾校管理 | GET | `/schools/public/{id}/detail` | `publicDetail` | 公开（同上） |
| 4 | 驾校管理 | GET | `/schools` | `page` | `@PreAuthorize("hasRole('ADMIN')")` |
| 5 | 驾校管理 | POST | `/schools` | `create` | `@PreAuthorize("hasRole('ADMIN')")`（同时创建 SCHOOL 角色账号） |
| 6 | 驾校管理 | PUT | `/schools/{id}` | `update` | `@PreAuthorize("hasRole('ADMIN')")` |

---

## 6. 招生报名

控制器：
- `EnrollmentController` — `springboot\src\main\java\com\jiakao\ydt\controller\EnrollmentController.java`（`@RequestMapping("/enrollments")`）
- `StudentPortalController`（报名部分）— `springboot\src\main\java\com\jiakao\ydt\controller\StudentPortalController.java`

| 序号 | 模块 | HTTP方法 | 接口路径 | 方法名 | 权限/角色 |
|---|---|---|---|---|---|
| 1 | 招生报名 | GET | `/enrollments` | `page` | `@PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")` + 手工：SCHOOL 限本校 |
| 2 | 招生报名 | POST | `/enrollments` | `create` | `@PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")` + 手工：ADMIN 需指定 `schoolId`，SCHOOL 强制本校 |
| 3 | 招生报名 | PUT | `/enrollments/{id}/status` | `updateStatus` | `@PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")` + `assertSchoolRow()`；仅允许 `PENDING→APPROVED/REJECTED` |
| 4 | 招生报名 | POST | `/student/enroll` | `enroll` | `@PreAuthorize("hasRole('STUDENT')")`（学员自助报名驾校，返回 `LoginResponse`） |

---

## 7. 练车预约

控制器：`AppointmentController` — `springboot\src\main\java\com\jiakao\ydt\controller\AppointmentController.java`（`@RequestMapping("/appointments")`）

| 序号 | 模块 | HTTP方法 | 接口路径 | 方法名 | 权限/角色 |
|---|---|---|---|---|---|
| 1 | 练车预约 | GET | `/appointments` | `page` | `@PreAuthorize("isAuthenticated()")` + 手工角色范围：STUDENT 本人、COACH 本人、SCHOOL 本校、ADMIN 全部 |
| 2 | 练车预约 | POST | `/appointments` | `create` | `@PreAuthorize("hasRole('STUDENT')")` + 手工：需已报名驾校、教练须同校、时间冲突检查（`FOR UPDATE`） |
| 3 | 练车预约 | PUT | `/appointments/{id}/status` | `status` | `@PreAuthorize("hasAnyRole('ADMIN','SCHOOL','COACH')")` + 手工：SCHOOL 限本校、COACH 限本人预约；`COMPLETED` 时自动补登培训记录 |

---

## 8. 培训 / 签到

控制器：`TrainingController` — `springboot\src\main\java\com\jiakao\ydt\controller\TrainingController.java`（`@RequestMapping("/trainings")`）

| 序号 | 模块 | HTTP方法 | 接口路径 | 方法名 | 权限/角色 |
|---|---|---|---|---|---|
| 1 | 培训签到 | GET | `/trainings` | `page` | `@PreAuthorize("isAuthenticated()")` + 手工角色范围：STUDENT 本人、COACH 本人、SCHOOL 本校（未绑定 `schoolId` 抛错）、ADMIN 全部 |
| 2 | 培训签到 | POST | `/trainings` | `create` | `@PreAuthorize("hasAnyRole('ADMIN','SCHOOL','COACH')")` + `assertSchool()`；COACH 只能为本人名下学员登记；关联预约须为 `COMPLETED` 且未重复登记 |

---

## 9. 考场与线路（考场 / 线路图 / 高德路径规划）

控制器：`ExamVenueController` — `springboot\src\main\java\com\jiakao\ydt\controller\ExamVenueController.java`（`@RequestMapping("/exam-venues")`）

| 序号 | 模块 | HTTP方法 | 接口路径 | 方法名 | 权限/角色 |
|---|---|---|---|---|---|
| 1 | 考场线路 | GET | `/exam-venues` | `page` | `@PreAuthorize("isAuthenticated()")` |
| 2 | 考场线路 | GET | `/exam-venues/address-geocode` | `geocode` | `@PreAuthorize("isAuthenticated()")` |
| 3 | 考场线路 | GET | `/exam-venues/{venueId}/routes` | `routes` | `@PreAuthorize("isAuthenticated()")` |
| 4 | 考场线路 | GET | `/exam-venues/routes/{routeId}/planned-path` | `plannedPath` | `@PreAuthorize("isAuthenticated()")` |
| 5 | 考场线路 | POST | `/exam-venues` | `createVenue` | `@PreAuthorize("hasRole('ADMIN')")` |
| 6 | 考场线路 | PUT | `/exam-venues/{id}` | `updateVenue` | `@PreAuthorize("hasRole('ADMIN')")` |
| 7 | 考场线路 | POST | `/exam-venues/{venueId}/routes` | `createRoute` | `@PreAuthorize("hasRole('ADMIN')")` |
| 8 | 考场线路 | PUT | `/exam-venues/routes/{routeId}` | `updateRoute` | `@PreAuthorize("hasRole('ADMIN')")` |
| 9 | 考场线路 | DELETE | `/exam-venues/routes/{routeId}` | `deleteRoute` | `@PreAuthorize("hasRole('ADMIN')")` |

---

## 10. 考场报考与考试日程

控制器：
- `ExamRegistrationController` — `springboot\src\main\java\com\jiakao\ydt\controller\ExamRegistrationController.java`（`@RequestMapping("/exam-registrations")`）
- `ExamScheduleController` — `springboot\src\main\java\com\jiakao\ydt\controller\ExamScheduleController.java`（`@RequestMapping("/exam-schedule")`）

| 序号 | 模块 | HTTP方法 | 接口路径 | 方法名 | 权限/角色 |
|---|---|---|---|---|---|
| 1 | 考场报考 | GET | `/exam-registrations` | `page` | `@PreAuthorize("isAuthenticated()")` + 手工角色范围：STUDENT 本人、COACH 名下学员、SCHOOL 本校、ADMIN 全部 |
| 2 | 考场报考 | POST | `/exam-registrations` | `create` | `@PreAuthorize("hasRole('STUDENT')")` + 手工：需已报名驾校；`venueId` 或 `venueName` 二选一 |
| 3 | 考场报考 | PUT | `/exam-registrations/{id}/status` | `status` | `@PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")` + 手工：SCHOOL 限本校；`SUBMITTED→APPROVED/REJECTED`、`APPROVED→PASSED` |
| 4 | 考试日程 | GET | `/exam-schedule/official-info` | `officialInfo` | `@PreAuthorize("isAuthenticated()")` |

---

## 11. 题库（维护与导入，管理员）

控制器：`QuestionController` — `springboot\src\main\java\com\jiakao\ydt\controller\QuestionController.java`（`@RequestMapping("/questions")`）

| 序号 | 模块 | HTTP方法 | 接口路径 | 方法名 | 权限/角色 |
|---|---|---|---|---|---|
| 1 | 题库练习 | GET | `/questions` | `page` | `@PreAuthorize("hasRole('ADMIN')")` |
| 2 | 题库练习 | GET | `/questions/chapters` | `chapters` | `@PreAuthorize("hasRole('ADMIN')")` |
| 3 | 题库练习 | POST | `/questions` | `create` | `@PreAuthorize("hasRole('ADMIN')")` |
| 4 | 题库练习 | PUT | `/questions/{id}` | `update` | `@PreAuthorize("hasRole('ADMIN')")` |
| 5 | 题库练习 | DELETE | `/questions/{id}` | `delete` | `@PreAuthorize("hasRole('ADMIN')")` |
| 6 | 题库练习 | POST | `/questions/import` | `importExcel` | `@PreAuthorize("hasRole('ADMIN')")`（`multipart/form-data`，字段名 `file`，仅 .xls/.xlsx，≤10MB） |

> 说明：面向学员的题目获取（练习/组卷取题）不在本控制器暴露；`QuestionQueryService` 由模拟考试与 RAG 侧调用。

---

## 12. 模拟考试

控制器：`MockExamController` — `springboot\src\main\java\com\jiakao\ydt\controller\MockExamController.java`（`@RequestMapping("/mock-exams")`）

| 序号 | 模块 | HTTP方法 | 接口路径 | 方法名 | 权限/角色 |
|---|---|---|---|---|---|
| 1 | 模拟考试 | POST | `/mock-exams/public/start` | `publicStart` | 公开（`permitAll`，L58）游客试做不落库 |
| 2 | 模拟考试 | POST | `/mock-exams/public/submit` | `publicSubmit` | 公开（`permitAll`，L58） |
| 3 | 模拟考试 | POST | `/mock-exams/public/progress` | `publicProgress` | 公开（`permitAll`，L58） |
| 4 | 模拟考试 | POST | `/mock-exams/public/check` | `publicCheck` | 公开（`permitAll`，L58） |
| 5 | 模拟考试 | POST | `/mock-exams/start` | `start` | `@PreAuthorize("hasRole('STUDENT')")` |
| 6 | 模拟考试 | POST | `/mock-exams/submit` | `submit` | `@PreAuthorize("hasRole('STUDENT')")` |
| 7 | 模拟考试 | POST | `/mock-exams/progress` | `progress` | `@PreAuthorize("hasRole('STUDENT')")` |
| 8 | 模拟考试 | PUT | `/mock-exams/actions` | `updateAction` | `@PreAuthorize("hasRole('STUDENT')")` |
| 9 | 模拟考试 | POST | `/mock-exams/check` | `check` | `@PreAuthorize("hasRole('STUDENT')")` |
| 10 | 模拟考试 | GET | `/mock-exams/records` | `records` | `@PreAuthorize("hasAnyRole('STUDENT','COACH')")` + 服务层按身份过滤（`pageRecords`） |

---

## 13. 错题本

控制器：`WrongBookController` — `springboot\src\main\java\com\jiakao\ydt\controller\WrongBookController.java`（`@RequestMapping("/wrong-book")`）

| 序号 | 模块 | HTTP方法 | 接口路径 | 方法名 | 权限/角色 |
|---|---|---|---|---|---|
| 1 | 错题本 | GET | `/wrong-book` | `page` | `@PreAuthorize("hasRole('STUDENT')")`（强约束 `userId` = 当前用户） |
| 2 | 错题本 | DELETE | `/wrong-book/{id}` | `delete` | `@PreAuthorize("hasRole('STUDENT')")` + 手工归属校验（非本人记录抛 `记录不存在`） |

---

## 14. 报表与导出

控制器：`ReportController` — `springboot\src\main\java\com\jiakao\ydt\controller\ReportController.java`（`@RequestMapping("/reports")`）

| 序号 | 模块 | HTTP方法 | 接口路径 | 方法名 | 权限/角色 |
|---|---|---|---|---|---|
| 1 | 报表导出 | GET | `/reports/dashboard` | `dashboard` | `@PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")` + `scopedSchoolId()`（SCHOOL 限本校） |
| 2 | 报表导出 | GET | `/reports/export/enrollments` | `exportEnrollments` | `@PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")` + 同上；CSV，手机号脱敏 |
| 3 | 报表导出 | GET | `/reports/export/appointments` | `exportAppointments` | `@PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")` + 同上 |
| 4 | 报表导出 | GET | `/reports/export/trainings` | `exportTrainings` | `@PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")` + 同上 |
| 5 | 报表导出 | GET | `/reports/export/exam-registrations` | `exportExamRegistrations` | `@PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")` + 同上 |
| 6 | 报表导出 | GET | `/reports/export/questions` | `exportQuestions` | `@PreAuthorize("hasAnyRole('ADMIN')")`（仅全局 ADMIN，无驾校范围过滤） |
| 7 | 报表导出 | GET | `/reports/export/users` | `exportUsers` | `@PreAuthorize("hasAnyRole('ADMIN','SCHOOL')")` + `scopedSchoolId()`；手机号/邮箱脱敏 |

> 导出统一限制 `MAX_EXPORT_ROWS = 100000` 行，超限抛业务异常；CSV 单元格做了公式注入前缀转义。

---

## 15. 评价

控制器：
- `ReviewController` — `springboot\src\main\java\com\jiakao\ydt\controller\ReviewController.java`（`@RequestMapping("/reviews")`）
- `StudentPortalController`（评价部分）— `springboot\src\main\java\com\jiakao\ydt\controller\StudentPortalController.java`

| 序号 | 模块 | HTTP方法 | 接口路径 | 方法名 | 权限/角色 |
|---|---|---|---|---|---|
| 1 | 评价 | GET | `/reviews/public/recent` | `recent` | 公开（`permitAll`，GET `/reviews/public/**`，L57） |
| 2 | 评价 | POST | `/student/review` | `review` | `@PreAuthorize("hasRole('STUDENT')")`（学车阶段 5 结业后可评价，服务层校验） |

---

## 16. AI 对话（含会话历史）

控制器：
- `AiChatController` — `springboot\src\main\java\com\jiakao\ydt\controller\AiChatController.java`（`@RequestMapping("/ai")`）
- `AiConversationController` — `springboot\src\main\java\com\jiakao\ydt\controller\AiConversationController.java`（`@RequestMapping("/ai/conversations")`）

| 序号 | 模块 | HTTP方法 | 接口路径 | 方法名 | 权限/角色 |
|---|---|---|---|---|---|
| 1 | AI 对话 | POST | `/ai/chat` | `chat` | 公开（`permitAll`，L59）；游客可用公开知识；`SecurityUtils.currentUser()` 允许为 null，限流走 `AiRequestGuard.checkChat(...)` |
| 2 | AI 对话 | POST | `/ai/chat/stream` | `stream` | 公开（`permitAll`，L59）；SSE（`text/event-stream`），120s 超时、15s 心跳、准入信号量 16、线程池 16+队列 32 |
| 3 | AI 对话 | POST | `/ai/conversations` | `create` | 仅需登录（无 `@PreAuthorize`；`SecurityUtils.requireUser()`） |
| 4 | AI 对话 | GET | `/ai/conversations` | `list` | 仅需登录（同上，按当前身份隔离） |
| 5 | AI 对话 | GET | `/ai/conversations/{id}/messages` | `messages` | 仅需登录（同上；`beforeId` 游标分页） |
| 6 | AI 对话 | DELETE | `/ai/conversations/{id}` | `delete` | 仅需登录（同上；服务层校验归属） |

---

## 17. AI Agent（学员学习建议 / 角色分析 / 运行历史）

控制器：
- `DrivingAgentController` — `springboot\src\main\java\com\jiakao\ydt\controller\DrivingAgentController.java`（`@RequestMapping("/ai/driving-agent")`）
- `RoleAgentController` — `springboot\src\main\java\com\jiakao\ydt\controller\RoleAgentController.java`（`@RequestMapping("/ai/role-agent")`）
- `AiAgentRunController` — `springboot\src\main\java\com\jiakao\ydt\controller\AiAgentRunController.java`（`@RequestMapping("/ai/agent-runs")`）

| 序号 | 模块 | HTTP方法 | 接口路径 | 方法名 | 权限/角色 |
|---|---|---|---|---|---|
| 1 | AI Agent | POST | `/ai/driving-agent/advice` | `advice` | `@PreAuthorize("hasRole('STUDENT')")` + `AiRequestGuard.checkAgent()` |
| 2 | AI Agent | POST | `/ai/driving-agent/advice/async` | `adviceAsync` | `@PreAuthorize("hasRole('STUDENT')")` + `checkAgent()`；未装配执行器时抛 501 |
| 3 | AI Agent | POST | `/ai/role-agent/analyses` | `analyze` | `@PreAuthorize("hasAnyRole('COACH','SCHOOL','ADMIN')")` + `RoleAgentRequestParser.parse()`（字段闭集）+ `checkRoleAgent()` |
| 4 | AI Agent | POST | `/ai/role-agent/analyses/async` | `analyzeAsync` | `@PreAuthorize("hasAnyRole('COACH','SCHOOL','ADMIN')")` + 同上；未装配执行器时抛 501 |
| 5 | AI Agent | GET | `/ai/agent-runs` | `list` | 仅需登录（无 `@PreAuthorize`；服务层按 `user_id`+`role_code` 隔离，必填 `agentType`） |
| 6 | AI Agent | GET | `/ai/agent-runs/{id}` | `detail` | 仅需登录（同上；含 graphId/delivery/orchestration/trajectory） |
| 7 | AI Agent | DELETE | `/ai/agent-runs/{id}` | `delete` | 仅需登录（同上；运行中拒绝删除） |

---

## 18. RAG 知识库

控制器：`RagController` — `springboot\src\main\java\com\jiakao\ydt\controller\RagController.java`（`@RequestMapping("/ai/rag")`）

| 序号 | 模块 | HTTP方法 | 接口路径 | 方法名 | 权限/角色 |
|---|---|---|---|---|---|
| 1 | RAG | GET | `/ai/rag/status` | `status` | `@PreAuthorize("hasRole('ADMIN')")` |
| 2 | RAG | POST | `/ai/rag/index` | `index` | `@PreAuthorize("hasRole('ADMIN')")` |
| 3 | RAG | POST | `/ai/rag/search` | `search` | **仅需登录**（无 `@PreAuthorize`，`hasRole` 未加）——任何已登录角色均可检索，`@Valid` 校验请求体 |

---

## 汇总统计

### 按控制器

| 控制器 | 接口数 |
|---|---|
| AuthController | 6 |
| UserController | 4 |
| StudentController | 1 |
| StudentRosterController | 1 |
| StudentPortalController | 3 |
| CoachController | 4 |
| SchoolController | 6 |
| EnrollmentController | 3 |
| AppointmentController | 3 |
| TrainingController | 2 |
| ExamVenueController | 9 |
| ExamRegistrationController | 3 |
| ExamScheduleController | 1 |
| QuestionController | 6 |
| MockExamController | 10 |
| WrongBookController | 2 |
| ReportController | 7 |
| ReviewController | 1 |
| AiChatController | 2 |
| AiConversationController | 4 |
| AiAgentRunController | 3 |
| DrivingAgentController | 2 |
| RoleAgentController | 2 |
| RagController | 3 |
| **合计（24 个控制器）** | **88** |

### 按业务模块

| 模块 | 接口数 | 公开接口数 |
|---|---|---|
| 认证 | 6 | 5 |
| 用户与账号管理 | 4 | 0 |
| 学员管理 | 3 | 0 |
| 教练管理 | 4 | 2 |
| 驾校管理 | 6 | 3 |
| 招生报名 | 4 | 0 |
| 练车预约 | 3 | 0 |
| 培训签到 | 2 | 0 |
| 考场线路 | 9 | 0 |
| 考场报考与考试日程 | 4 | 0 |
| 题库练习 | 6 | 0 |
| 模拟考试 | 10 | 4 |
| 错题本 | 2 | 0 |
| 报表导出 | 7 | 0 |
| 评价 | 2 | 1 |
| AI 对话 | 6 | 2 |
| AI Agent | 7 | 0 |
| RAG | 3 | 0 |
| **合计** | **88** | **17** |

### 按 HTTP 方法

| 方法 | 数量 |
|---|---|
| GET | 38 |
| POST | 35 |
| PUT | 9 |
| DELETE | 5 |
| PATCH | 1 |
| **合计** | **88** |

（已用脚本对 `@(Get|Post|Put|Delete|Patch)Mapping` 逐文件计数交叉验证：Delete=5、Get=38、Patch=1、Post=35、Put=9，合计 88。）

### 按权限口径

| 权限口径 | 数量 | 说明 |
|---|---|---|
| 公开（`permitAll`，SecurityConfig 白名单） | 17 | 无需 JWT |
| `@PreAuthorize` 角色限定（`hasRole`/`hasAnyRole`） | 52 | 需 JWT + 角色匹配，部分再叠加方法内数据范围校验 |
| `@PreAuthorize("isAuthenticated()")` | 9 | 仅需有效 JWT，无角色限制 |
| **无任何方法级注解**（仅靠 `anyRequest().authenticated()`） | 10 | 需有效 JWT；权限判定完全在方法体/服务层 |
| **合计** | **88** | |

**9 个 `@PreAuthorize("isAuthenticated()")` 接口**：
`GET /coaches/options`、`GET /appointments`、`GET /trainings`、`GET /exam-venues`、`GET /exam-venues/address-geocode`、`GET /exam-venues/{venueId}/routes`、`GET /exam-venues/routes/{routeId}/planned-path`、`GET /exam-registrations`、`GET /exam-schedule/official-info`。

**10 个无方法级注解的接口**（安全边界全靠方法体 `SecurityUtils.requireUser()` + 服务层过滤）：
`GET /auth/me`、`GET /students/options`、`POST /ai/conversations`、`GET /ai/conversations`、`GET /ai/conversations/{id}/messages`、`DELETE /ai/conversations/{id}`、`GET /ai/agent-runs`、`GET /ai/agent-runs/{id}`、`DELETE /ai/agent-runs/{id}`、`POST /ai/rag/search`。

---

## 公开（`permitAll`）接口清单

来源：`springboot\src\main\java\com\jiakao\ydt\config\SecurityConfig.java` L52–L61

| # | HTTP方法 | 路径 | 匹配规则 | 控制器/方法 |
|---|---|---|---|---|
| 1 | POST | `/auth/login` | 精确 | AuthController.login |
| 2 | POST | `/auth/register` | 精确 | AuthController.register |
| 3 | POST | `/auth/register/student` | 精确 | AuthController.registerStudent |
| 4 | POST | `/auth/register/coach` | 精确 | AuthController.registerCoach |
| 5 | POST | `/auth/register/school` | 精确 | AuthController.registerSchool |
| 6 | GET | `/schools/public/list` | `GET /schools/public/**` | SchoolController.publicList |
| 7 | GET | `/schools/public/rankings` | `GET /schools/public/**` | SchoolController.publicRankings |
| 8 | GET | `/schools/public/{id}/detail` | `GET /schools/public/**` | SchoolController.publicDetail |
| 9 | GET | `/coaches/public/rankings` | `GET /coaches/public/**` | CoachController.publicRankings |
| 10 | GET | `/coaches/public/by-school` | `GET /coaches/public/**` | CoachController.publicBySchool |
| 11 | GET | `/reviews/public/recent` | `GET /reviews/public/**` | ReviewController.recent |
| 12 | POST | `/mock-exams/public/start` | 精确 | MockExamController.publicStart |
| 13 | POST | `/mock-exams/public/submit` | 精确 | MockExamController.publicSubmit |
| 14 | POST | `/mock-exams/public/progress` | 精确 | MockExamController.publicProgress |
| 15 | POST | `/mock-exams/public/check` | 精确 | MockExamController.publicCheck |
| 16 | POST | `/ai/chat` | 精确 | AiChatController.chat（游客可调用） |
| 17 | POST | `/ai/chat/stream` | 精确 | AiChatController.stream（游客可调用，SSE） |

**共 17 个公开接口。**

> 通配规则只对指定 HTTP 方法生效：`GET /schools/public/**`、`GET /coaches/public/**`、`GET /reviews/public/**` 是 GET-only；`/mock-exams/public/*` 是 POST-only。因此对这些前缀使用其它方法（例如 `POST /schools/public/list`）不会被放行，会落到 `anyRequest().authenticated()`。
> 其余 71 个接口全部命中 `anyRequest().authenticated()`，必须携带有效 JWT。

---

## 观察与风险提示（不改代码，仅记录）

1. **未认证响应是 HTTP 200**：`SecurityConfig` 的 `authenticationEntryPoint`/`accessDeniedHandler` 强制 `setStatus(200)`，客户端只能靠响应体 `code`（401/403）判别，HTTP 状态码不可作为鉴权信号。
2. **`POST /ai/rag/search` 缺少 `@PreAuthorize`**：与同控制器的 `/status`、`/index` 的 `hasRole('ADMIN')` 不一致，任何已登录角色（含 STUDENT）均可检索知识库。
3. **`GET /students/options` 无方法级注解**：角色白名单靠方法体内 `if/else` 手工维护，新增角色码会静默落入 `无权限查询学员选项` 分支。
4. **公开接口的缓存"自失效"**：`GET /reviews/public/recent` 是 `permitAll`，但方法体每次调用都 `cache.clear()`（`ReviewController` L29–L32），实际等于绕过了该缓存。
5. **`/ai/chat` 与 `/ai/chat/stream` 允许匿名**：控制器用 `SecurityUtils.currentUser()` 的可空返回值区分游客与登录用户，游客分支由 `AiRequestGuard.checkChat(null, req, remoteAddr)` 兜底限流；若限流键依赖 IP，需注意其绕过成本。
6. **`RoleAgentController` 使用 `/ai/role-agent` 前缀而非 `/ai/role-agents`**，且子路径为 `/analyses`、`/analyses/async`；`DrivingAgentController` 为 `/advice`、`/advice/async`；两者异步入口在旧装配（无 `AgentGraphAsyncExecutor`）下抛 501。
7. **`AiConversationController` 无任何类/方法级注解**，但未列入 permitAll，仍受 `anyRequest().authenticated()` 保护；归属隔离完全依赖服务层 `user_id` 条件。
8. 重复语义接口：`POST /mock-exams/public/check` 与 `POST /mock-exams/check`、`POST /mock-exams/public/progress` 与 `POST /mock-exams/progress` 等，仅"是否落库/是否绑定用户"不同。
9. `StudentPortalController` 一个控制器横跨三个模块（在籍信息 / 招生报名 / 评价），按业务分组时被拆到 §3、§6、§15。

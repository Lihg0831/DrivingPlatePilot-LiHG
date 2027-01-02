# ADR-0004：领域包演进指南（Domain Package Evolution Guide）

- **状态**：已采纳（Accepted）
- **日期**：2027-01-02
- **关联规格**：`OPT-02`（`FR-OPT02-01` ~ `FR-OPT02-02`、`AC-OPT02-01` ~ `AC-OPT02-02`）

## 背景

驾考直通车（`com.jiakao.ydt`）早期采用传统水平分层分包（`controller/`、`service/`、`mapper/`、`entity/`、`dto/`）。随着商用 SaaS 模块（`billing/`、`chat/`、`examai/`、`finops/`、`evalarena/`、`studyplus/`、`extnotify/` 等）快速扩展，新功能已自然收敛为垂直领域包，但仍存在两类历史结构债务：

1. 水平遗留目录 `com.jiakao.ydt.controller` 中有 15 个历史控制器直接注入 `*Mapper`；
2. `com.jiakao.ydt.service` 中有 5 个历史 `*CommandService` 直接引用了对应 Controller 内部静态请求体类；
3. 部分早期功能包（如 `chat` 与 `storage`）存在历史双向引用。

若一次性大规模搬迁全部旧类，会带来极高的回归风险与合并冲突。本 ADR 确立「**新包严格垂直自治、旧代码渐进演进、ArchUnit 边界防退化**」的演进规则。

## 决策

### 1. 新增业务域必须采用垂直领域分包

所有新增高价值商用功能（`sms`、`ocr`、`insurance`、`compliance` 及后续新领域）一律按业务域在 `com.jiakao.ydt.<domain>` 下垂直分包，标准子包约定如下（按需创建，不强制空包）：

```text
com.jiakao.ydt.<domain>
├── config/      # @ConfigurationProperties 与 Spring 配置装配
├── controller/  # REST 控制器（@RestController，仅依赖本域 service 与 Guard/Security）
├── dto/         # Request / VO / Record 契约对象（严禁复用 Controller 内部类）
├── entity/      # 数据库实体（与 Flyway 表一一对应）
├── mapper/      # MyBatis-Plus Mapper 接口（严禁被任何 Controller 直接注入）
├── service/     # 领域编排、事务边界、门面与协作者
└── spi/         # 外部通道抽象 SPI 及多实现适配器（如短信/OCR/保险网关）
```

### 2. 三条强制架构边界（由 `ArchitectureBoundaryTest` 在 `mvn test` 自动守护）

1. **禁止 Controller 直接注入 Mapper**：
   - 所有标注 `@RestController` / `@Controller` 的类以及任何新控制器，**严禁直接依赖 `..mapper..`**；数据访问与事务边界一律下沉至 `service` 层。
   - 水平遗留包 `com.jiakao.ydt.controller` 中的 15 个既有控制器（`AppointmentController`、`AuditLogController`、`CoachController`、`EnrollmentController`、`ExamRegistrationController`、`ExamVenueController`、`QuestionController`、`ReportController`、`SchoolController`、`SchoolExamPolicyController`、`StudentController`、`StudentRosterController`、`TrainingController`、`UserController`、`WrongBookController`）作为冻结白名单登记，**只允许减少、不允许新增**。
2. **禁止 Domain / Service 逆向依赖 Controller**：
   - 非 Controller 类（特别是所有领域包 `service`/`spi`/`dto`/`entity`/`mapper`）**严禁依赖 `..controller..`**。
   - 请求/响应 DTO 必须独立置于 `dto/` 包中，不得定义在 Controller 内部供 Service 引用。既有的 5 个遗留 `*CommandService`（`AppointmentCommandService`、`ExamRegistrationCommandService`、`SchoolCommandService`、`TrainingCommandService`、`UserCommandService`）作为冻结白名单登记，触及重构时再逐一迁移至独立 DTO。
3. **禁止新领域包及无环域之间产生循环依赖**：
   - `sms`、`ocr`、`insurance`、`compliance`、`evalarena`、`finops`、`studyplus`、`extnotify`（以及后续新增领域包）之间**必须保持无环依赖（DAG）**。
   - 跨领域联动优先采用 **Spring 领域事件**（如 `TuitionOrderPaidEvent`、`TuitionOrderRefundedEvent`、`MockExamSubmittedEvent`、`EnrollmentApprovedEvent`）或单向只读门面/SPI 接口解耦，严禁双向互相注入（例如严禁 `billing` 反向依赖 `insurance`）。

### 3. 旧代码渐进迁移策略（Boy Scout Rule）

- **不为了“整齐”而单独大搬迁稳定旧代码**，避免无谓的 Merge 冲突与契约破坏。
- **仅在触及重构或功能重构时渐进收敛**：
  - 拆分超千行核心类（如 `OPT-01` 中的 `ChatAiCopilotService`、`MockExamService`）时，保持原门面类对外包路径与构造器兼容，内部拆分为职责单一的协作者；
  - 修改上述 15 个遗留 Controller 或 5 个 `*CommandService` 时，顺带将 Mapper 查询下沉至 Service 或将内部 DTO 抽离到 `dto/` 包，并同步缩减 `ArchitectureBoundaryTest` 白名单。

## 验证与执行

- `springboot/src/test/java/com/jiakao/ydt/ArchitectureBoundaryTest.java` 在每次执行 `mvn test` 时自动运行。
- 仅引入 `test` scope 依赖 `com.tngtech.archunit:archunit-junit5:1.3.0`，不增加生产 JAR 体积。

## 参考

- `springboot/src/test/java/com/jiakao/ydt/ArchitectureBoundaryTest.java`
- `springboot/pom.xml`
- `docs/refactor-specs/03-阶段2B-应用架构与运维.md`

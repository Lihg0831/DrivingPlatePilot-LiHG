# 驾考 AI 未完成需求收口实施计划

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 收口五类 AI 角色上下文、RAG 状态持久化、DashScope 有界重试和聊天上下文预算，保持现有 P0/P1 行为兼容。

**Architecture:** 继续使用现有 Spring Boot 单体、MyBatis-Plus、MySQL、Milvus 和 DashScope OpenAI 兼容接口。角色摘要通过服务端当前身份查询后注入既有 `trusted_role_data`；RAG 状态通过单行 MySQL 快照表持久化；AI 调用在现有 `OpenAiChatService` 内进行有限重试和消息预算截断，不新增外部服务。

**Tech Stack:** Java 17, Spring Boot 3.2.5, MyBatis-Plus, MySQL/InnoDB, JUnit 5, Mockito, Vue 3, Vite.

---

## 1. 文件边界

- 修改 `springboot/src/main/java/com/jiakao/ydt/ai/AiRoleContextService.java`：仅负责根据已验证身份读取有限角色摘要。
- 修改 `springboot/src/main/java/com/jiakao/ydt/config/OpenAiProperties.java` 和 `springboot/src/main/resources/application.yml`：增加重试、退避和 Prompt 字符预算配置。
- 修改 `springboot/src/main/java/com/jiakao/ydt/service/OpenAiChatService.java`：实现响应分类、有限重试和历史消息预算。
- 修改 `springboot/src/main/java/com/jiakao/ydt/rag/service/RagIndexService.java`：从快照恢复并在索引生命周期更新状态。
- 创建 `springboot/src/main/java/com/jiakao/ydt/entity/SysAiRagIndexState.java`、`springboot/src/main/java/com/jiakao/ydt/mapper/SysAiRagIndexStateMapper.java`、`springboot/src/main/java/com/jiakao/ydt/rag/service/RagIndexStateStore.java` 和 `springboot/src/main/java/com/jiakao/ydt/rag/service/MybatisRagIndexStateStore.java`：持久化 RAG 最新状态。
- 创建 `database/migrations/V20260729__ai_rag_index_state.sql` 和 `database/migrations/R20260729__ai_rag_index_state.sql`：提供正向 DDL 和回滚 DDL。
- 修改或创建 `springboot/src/test/java/com/jiakao/ydt/ai/AiRoleContextServiceTest.java`、`springboot/src/test/java/com/jiakao/ydt/service/OpenAiChatServiceRagTest.java`、`springboot/src/test/java/com/jiakao/ydt/rag/RagIndexServiceTest.java` 和 `springboot/src/test/java/com/jiakao/ydt/rag/RagIndexStateStoreTest.java`：覆盖正常、边界和失败场景。

## 2. Task 1: 扩展五类角色的受控业务上下文

**依赖：** 无。所有查询必须从 `SecurityUser` 取得 `userId/schoolId`，不得从请求体或模型参数取得目标 ID。

- [x] **Step 1: 增加失败测试**

在 `AiRoleContextServiceTest` 增加以下测试数据和断言：

```java
@Test
void coachReceivesOnlyCurrentSchoolAggregates() {
    when(schoolMapper.selectById(10L)).thenReturn(activeSchool(10L));
    when(coachMapper.selectOne(any())).thenReturn(coach(20L, 701L, 10L, "科目二"));
    when(studentMapper.selectCount(any())).thenReturn(3L);
    when(appointmentMapper.selectCount(any())).thenReturn(2L);
    when(trainingMapper.selectCount(any())).thenReturn(8L);

    var context = service.resolve(
            new SecurityUser(701L, "coach", "", "COACH", 10L, true),
            "我的教学数据怎么样？");

    assertThat(context.content())
            .contains("负责学员数：3", "未来预约数：2", "历史培训次数：8")
            .doesNotContain("手机号", "身份证");
    verify(studentMapper).selectCount(any());
}

@Test
void adminReceivesCountsButNoPersonalRows() {
    when(userMapper.selectCount(any())).thenReturn(100L);
    when(schoolMapper.selectCount(any())).thenReturn(5L);
    when(coachMapper.selectCount(any())).thenReturn(20L);
    when(studentMapper.selectCount(any())).thenReturn(80L);
    when(questionMapper.selectCount(any())).thenReturn(1200L);
    when(appointmentMapper.selectCount(any())).thenReturn(300L);
    when(trainingMapper.selectCount(any())).thenReturn(500L);

    var context = service.resolve(
            new SecurityUser(1L, "admin", "", "ADMIN", null, true),
            "平台运营数据怎么样？");

    assertThat(context.content()).contains("平台用户数：100", "题库题目数：1200")
            .doesNotContain("密码", "Token", "手机号");
}
```

Run:

```text
mvn -Dtest=AiRoleContextServiceTest test
```

Expected before implementation: compile failure because aggregate mappers and context fields do not exist.

- [x] **Step 2: 保持四参数构造兼容并注入聚合 Mapper**

给 `AiRoleContextService` 增加 `BizAppointmentMapper`、`BizTrainingMapper`、`BizQuestionMapper` 字段；保留原四参数构造供已有单测使用，并用 `@Autowired` 标注完整构造：

```java
@Autowired
public AiRoleContextService(
        SysStudentMapper studentMapper,
        SysSchoolMapper schoolMapper,
        SysCoachMapper coachMapper,
        SysUserMapper userMapper,
        BizAppointmentMapper appointmentMapper,
        BizTrainingMapper trainingMapper,
        BizQuestionMapper questionMapper) {
    this.studentMapper = Objects.requireNonNull(studentMapper, "studentMapper");
    this.schoolMapper = Objects.requireNonNull(schoolMapper, "schoolMapper");
    this.coachMapper = Objects.requireNonNull(coachMapper, "coachMapper");
    this.userMapper = Objects.requireNonNull(userMapper, "userMapper");
    this.appointmentMapper = appointmentMapper;
    this.trainingMapper = trainingMapper;
    this.questionMapper = questionMapper;
}

AiRoleContextService(
        SysStudentMapper studentMapper,
        SysSchoolMapper schoolMapper,
        SysCoachMapper coachMapper,
        SysUserMapper userMapper) {
    this(studentMapper, schoolMapper, coachMapper, userMapper, null, null, null);
}
```

聚合查询只能使用 Lambda 条件并限定当前组织：教练按 `coachId/schoolId`，驾校按 `schoolId`，管理员只执行 `selectCount`。Mapper 缺失时返回“统计数据暂不可用”，不抛出空指针，也不拼接个人信息。

- [x] **Step 3: 增加管理员查询关键词和角色摘要**

将 `needsPrivateContext` 增加 `平台数据`、`运营数据`、`系统统计`、`题库数量`、`驾校数量`；教练摘要追加负责学员、未来预约和历史培训数量，驾校摘要追加在册学员、教练、未来预约和培训数量，管理员摘要追加平台各类总数。

- [x] **Step 4: 运行角色测试并检查越权边界**

```text
mvn -Dtest=AiRoleContextServiceTest,AiRolePolicyTest test
```

预期：所有角色测试通过；任何上下文不包含用户密码、Token、身份证、手机号或跨驾校记录。

## 3. Task 2: 持久化 RAG 索引状态

**依赖：** 先执行 DDL，再编译实体/Mapper，最后接入 `RagIndexService`。

- [x] **Step 1: 新增数据库表并执行结构校验**

创建 `database/migrations/V20260729__ai_rag_index_state.sql`：

```sql
CREATE TABLE IF NOT EXISTS `sys_ai_rag_index_state` (
    `id` tinyint unsigned NOT NULL,
    `collection_name` varchar(128) NOT NULL,
    `status` varchar(16) NOT NULL,
    `running` tinyint(1) NOT NULL DEFAULT 0,
    `last_subject` tinyint NULL,
    `last_rebuild` tinyint(1) NOT NULL DEFAULT 0,
    `source_count` int NOT NULL DEFAULT 0,
    `indexed_count` int NOT NULL DEFAULT 0,
    `failed_count` int NOT NULL DEFAULT 0,
    `duration_ms` bigint NOT NULL DEFAULT 0,
    `first_failure` varchar(512) NULL,
    `last_started_at` datetime(3) NULL,
    `last_completed_at` datetime(3) NULL,
    `update_time` datetime(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
    PRIMARY KEY (`id`),
    CONSTRAINT `ck_ai_rag_index_state_singleton` CHECK (`id` = 1),
    KEY `idx_ai_rag_state_collection` (`collection_name`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci COMMENT='RAG 索引最新状态';

INSERT INTO `sys_ai_rag_index_state` (`id`, `collection_name`, `status`)
VALUES (1, 'ydt_driving_knowledge', 'IDLE')
ON DUPLICATE KEY UPDATE `collection_name` = VALUES(`collection_name`);
```

创建 `database/migrations/R20260729__ai_rag_index_state.sql`：

```sql
DROP TABLE IF EXISTS `sys_ai_rag_index_state`;
```

执行：

```text
mysql -uroot -p jiakao_yidiantong < database/migrations/V20260729__ai_rag_index_state.sql
mysql -uroot -p jiakao_yidiantong -e "SHOW CREATE TABLE sys_ai_rag_index_state"
```

预期：表存在、固定主键为 `1`、索引存在。回滚只删除新增状态表，不删除 Milvus 向量、题库或业务数据。

- [x] **Step 2: 创建状态实体、Mapper 和存储边界**

`SysAiRagIndexState` 使用 `@TableName("sys_ai_rag_index_state")`，Java 字段与表字段一一对应；`SysAiRagIndexStateMapper` 继承 `BaseMapper<SysAiRagIndexState>`。`RagIndexStateStore` 只暴露 `load()` 和 `save(RagIndexStateSnapshot)`，禁止业务层直接依赖 MyBatis Mapper。

存储实现使用固定 ID `1L` 的 `selectById` 与 `insertOrUpdate`，保存失败抛出包含迁移提示的 `BusinessException("RAG 状态表不可用，请先执行数据库迁移")`，不得吞掉异常。

- [x] **Step 3: 将快照接入索引生命周期**

保留 `AtomicBoolean running` 作为进程内互斥；在构造后恢复持久化快照，若数据库表缺失则保留 `IDLE` 并记录明确警告，索引请求首次需要持久化时返回迁移错误。索引开始、成功、部分成功和失败时分别保存快照；重建仅在 `failedCount == 0` 时清理旧向量。

保留七参数 `RagIndexService` 构造供已有单测使用，增加带 `RagIndexStateStore` 的 Spring 构造。测试使用内存 Fake Store，不连接 MySQL。

- [x] **Step 4: 验证恢复和失败不清理旧向量**

```text
mvn -Dtest=RagIndexServiceTest,RagIndexStateStoreTest test
```

至少验证：已有 `SUCCEEDED` 快照重建后仍可从 `status()` 读取；Embedding 批次失败时状态为 `PARTIAL` 且 `deleteBySubjectExcept` 未被调用；状态存储异常返回迁移提示。

## 4. Task 3: DashScope 有界重试和上下文预算

- [x] **Step 1: 增加配置字段和默认值**

在 `OpenAiProperties` 增加：

```java
private int maxRetries = 2;
private long retryBackoffMillis = 200L;
private int maxPromptChars = 12000;
```

在 `application.yml` 增加：

```yaml
dashscope:
  chat:
    max-retries: ${DASHSCOPE_CHAT_MAX_RETRIES:2}
    retry-backoff-millis: ${DASHSCOPE_CHAT_RETRY_BACKOFF_MILLIS:200}
    max-prompt-chars: ${DASHSCOPE_CHAT_MAX_PROMPT_CHARS:12000}
```

校验负值时使用 `Math.max(0, value)`；实际最大尝试次数固定不超过 `1 + Math.min(maxRetries, 2)`。

- [x] **Step 2: 增加重试失败测试**

在 `OpenAiChatServiceRagTest` 使用 Mock `HttpClient`：第一次返回 503 第二次返回 200，断言调用两次并返回答案；连续 503 断言最多三次；返回 401 断言只调用一次；抛出 `IOException` 后恢复成功断言重试；抛出 `InterruptedException` 断言线程中断标记恢复并返回业务错误。

- [x] **Step 3: 实现 HTTP 分类和指数退避**

抽取 `sendWithRetry(HttpRequest)`：仅对 `IOException`、429、500-599 重试；每次等待 `retryBackoffMillis * 2^retryIndex`，等待被中断时恢复中断标记并抛出 `BusinessException("AI 服务调用被中断，请稍后重试")`。4xx 直接返回给现有响应分类逻辑，不输出响应正文。

- [x] **Step 4: 实现消息总预算保护**

在 `buildMessages` 中先生成系统角色、可信角色数据和 RAG 证据消息，再从历史尾部向前加入合法的 user/assistant 消息；每条消息至少保留当前问题，预算不足时历史全部丢弃。预算按字符串长度计算，始终不截断当前问题、系统边界或受信任证据。

测试断言超长历史被截断、当前问题最后一条仍存在，且 `trusted_role_data` 和 `knowledge_evidence` 不被丢弃。

- [x] **Step 5: 运行 AI 回归测试**

```text
mvn -Dtest=OpenAiChatServiceRagTest,AiRequestGuardTest test
```

预期：重试次数有上限、4xx 不重试、敏感信息不进入日志，游客和学员角色行为保持兼容。

## 5. Task 4: 本轮验收与未完成项登记

- [x] **Step 1: 运行后端全量测试和打包**

```text
mvn test
mvn -DskipTests package
```

预期：零测试失败、打包成功。

- [x] **Step 2: 运行前端构建**

```text
npm.cmd run build
```

预期：Vite 构建成功；首页 AI 区域桌面 `460px`、移动 `360px`，无横向溢出。

- [x] **Step 3: 执行可用的手工验收**

验证游客、学员、教练、驾校、管理员五种角色的 AI 入口和边界；使用真实学员验证 RAG 返回来源和 Agent 数据隔离。未启动 MySQL/Milvus/高德真实依赖时，将并发和第三方回归明确记为“未验收”，不标记完成。

## 6. 明确延后任务

以下任务已在设计文档中规划，但不在本轮代码收口范围内：Redis 跨实例限流、熔断恢复探测、异步 RAG 任务、RAG/Agent 评测集、Micrometer 指标告警、Token 级摘要与长期记忆、大数据导出流式化、前端路由拆包，以及科目二/三驾培 Agent。完成这些任务时必须分别增加集成测试和运行环境验收，不得以本计划的单元测试结果代替。

package com.jiakao.ydt.ai.history;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.AbstractWrapper;
import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.graph.model.AgentOrchestration;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryEvent;
import com.jiakao.ydt.agent.graph.model.AgentTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.trajectory.DatabaseTrajectoryRecorder;
import com.jiakao.ydt.agent.graph.trajectory.JsonlTrajectoryWriter;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryRecorder;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryReplayService;
import com.jiakao.ydt.agent.graph.trajectory.TrajectoryTurnLogWriter;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.dto.aihistory.AiAgentRunDetail;
import com.jiakao.ydt.dto.aihistory.AiAgentRunListResponse;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;
import com.jiakao.ydt.entity.BizAiAgentRun;
import com.jiakao.ydt.mapper.BizAiAgentRunMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;
import org.springframework.jdbc.BadSqlGrammarException;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLSyntaxErrorException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class AiAgentRunServiceTest {

    private BizAiAgentRunMapper mapper;
    private AiAgentRunService service;

    @BeforeAll
    static void initializeMapping() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "ai-agent-run-test");
        assistant.setCurrentNamespace(AiAgentRunServiceTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, BizAiAgentRun.class);
    }

    @BeforeEach
    void setUp() {
        mapper = mock(BizAiAgentRunMapper.class);
        service = new AiAgentRunService(mapper, new AiHistoryJsonCodec(new ObjectMapper()));
    }

    @Test
    void studentCanOnlyStartAndReadStudentDrivingRuns() {
        when(mapper.insert(any())).thenAnswer(invocation -> {
            BizAiAgentRun row = invocation.getArgument(0);
            row.setId(91L);
            return 1;
        });
        SecurityUser student = user(7L, "student");

        long id = service.start(
                student, "student_driving", "科目一练习", Map.of("subject", 1), 15_000L);

        assertThat(id).isEqualTo(91L);
        ArgumentCaptor<BizAiAgentRun> inserted = ArgumentCaptor.forClass(BizAiAgentRun.class);
        verify(mapper).insert(inserted.capture());
        assertThat(inserted.getValue().getRoleCode()).isEqualTo("STUDENT");
        assertThat(inserted.getValue().getAgentType()).isEqualTo("STUDENT_DRIVING");
        assertThat(inserted.getValue().getStatus()).isEqualTo("RUNNING");
        assertThat(Duration.between(
                inserted.getValue().getStartedAt(), inserted.getValue().getExpiresAt()).toMillis())
                .isEqualTo(75_000L);

        assertThatThrownBy(() -> service.list(student, "ADMIN_GOVERNANCE", 1, 20))
                .isInstanceOf(BusinessException.class)
                .hasMessage("当前角色无权访问该 Agent 类型");
    }

    @Test
    void staleRunningRowsBecomeFailedInterruptedRunsWithinOwnerScope() {
        when(mapper.update(any(), any())).thenReturn(1);
        when(mapper.selectList(any())).thenReturn(List.of());
        Page<BizAiAgentRun> page = new Page<>(1, 20);
        page.setRecords(List.of());
        when(mapper.selectPage(any(), any())).thenReturn(page);

        service.list(user(7L, "STUDENT"), "STUDENT_DRIVING", 1, 20);

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<BizAiAgentRun>> update =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(mapper).update(any(), update.capture());
        assertThat(update.getValue().getSqlSegment())
                .contains("status", "expires_at", "user_id", "role_code");
        assertThat(update.getValue().getParamNameValuePairs().values())
                .contains(7L, "STUDENT", "RUNNING");

        @SuppressWarnings("rawtypes")
        ArgumentCaptor<Wrapper> query = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectPage(any(), query.capture());
        assertThat(query.getValue().getSqlSegment())
                .contains("user_id", "role_code", "agent_type", "create_time");
    }

    // ------------------------------------------------------------------
    // Task 16 carry-overs 5/6: the page query stops fetching trajectories, the
    // status filter is owner-scoped, and stale recovery backfills graph_id.
    // ------------------------------------------------------------------

    @Test
    void pageQueryProjectsTheSummaryColumnsAndNeverFetchesTheTrajectoryPayload() {
        when(mapper.update(any(), any())).thenReturn(1);
        when(mapper.selectList(any())).thenReturn(List.of());
        Page<BizAiAgentRun> page = new Page<>(1, 1);
        page.setRecords(List.of());
        when(mapper.selectPage(any(), any())).thenReturn(page);

        service.list(user(7L, "STUDENT"), "STUDENT_DRIVING", 1, 1, "RUNNING");

        @SuppressWarnings("rawtypes")
        ArgumentCaptor<Wrapper> query = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectPage(any(), query.capture());
        // 投影列在 SELECT 子句里（Wrapper.getSqlSegment() 只给 WHERE/ORDER BY），因此读
        // MyBatis-Plus 自己生成的列清单。摘要列都在，20 KB/行的轨迹列不在。
        String projection = sqlSelectOf(query.getValue());
        assertThat(projection).contains("id", "agent_type", "title", "status", "degraded",
                "summary", "started_at", "completed_at", "duration_ms");
        assertThat(projection).doesNotContain("trajectory_json", "result_json",
                "tool_trace_json", "request_json");
        // 状态过滤与身份过滤在同一个 WHERE 上。
        String where = query.getValue().getSqlSegment();
        assertThat(where).contains("user_id", "role_code", "agent_type", "status");
        assertThat(params(query.getValue()).values())
                .contains(7L, "STUDENT", "STUDENT_DRIVING", "RUNNING");
    }

    /** MyBatis-Plus 的 SELECT 列清单（包装器的 {@code sqlSelect} 字段）。 */
    private static String sqlSelectOf(Wrapper<?> wrapper) {
        try {
            Class<?> type = wrapper.getClass();
            java.lang.reflect.Field field = null;
            while (type != null && field == null) {
                try {
                    field = type.getDeclaredField("sqlSelect");
                } catch (NoSuchFieldException missing) {
                    type = type.getSuperclass();
                }
            }
            if (field == null) {
                throw new AssertionError("找不到 sqlSelect 字段: " + wrapper.getClass());
            }
            field.setAccessible(true);
            Object value = field.get(wrapper);
            // SharedString 的 getStringValue() 就是拼好的列清单。
            java.lang.reflect.Method getter = value.getClass().getMethod("getStringValue");
            return String.valueOf(getter.invoke(value));
        } catch (ReflectiveOperationException missing) {
            throw new AssertionError("无法读取列表查询的投影列", missing);
        }
    }

    @Test
    void staleRecoveryBackfillsTheGraphIdFromThePersistedRequestSummary() {
        BizAiAgentRun stale = new BizAiAgentRun();
        stale.setId(41L);
        stale.setRequestJson("{\"graphId\":\"student_driving_graph\",\"agentType\":\"STUDENT_DRIVING\"}");
        when(mapper.selectList(any())).thenReturn(List.of(stale));
        when(mapper.selectOne(any())).thenReturn(null);
        when(mapper.update(any(), any())).thenReturn(1);

        assertThatThrownBy(() -> service.detail(user(7L, "STUDENT"), 41L))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Agent 运行不存在或无权访问");

        // 第一次 update 是补写：patch 只带 graph_id，条件认"当前身份 + 仍是 RUNNING + graph_id
        // 还是 NULL"（"已经过期"由前面的 selectList 判定，补写必须发生在 FAILED 收敛之前，
        // 否则行已经不是 RUNNING 了）。
        @SuppressWarnings("unchecked")
        ArgumentCaptor<BizAiAgentRun> patches = ArgumentCaptor.forClass(BizAiAgentRun.class);
        @SuppressWarnings("rawtypes")
        ArgumentCaptor<Wrapper> updates = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper, org.mockito.Mockito.times(2)).update(patches.capture(), updates.capture());

        BizAiAgentRun backfill = patches.getAllValues().get(0);
        assertThat(backfill.getGraphId()).isEqualTo("student_driving_graph");
        assertThat(backfill.getStatus()).isNull();
        String backfillSql = updates.getAllValues().get(0).getSqlSegment();
        assertThat(backfillSql).contains("id", "user_id", "role_code", "status", "graph_id");
        assertThat(params(updates.getAllValues().get(0)).values())
                .contains(41L, 7L, "STUDENT", "RUNNING");

        // 候选行的读取条件才是"当前身份 + RUNNING + 已过期 + graph_id IS NULL"。
        @SuppressWarnings("rawtypes")
        ArgumentCaptor<Wrapper> candidates = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectList(candidates.capture());
        assertThat(candidates.getValue().getSqlSegment())
                .contains("user_id", "role_code", "status", "expires_at", "graph_id");
        assertThat(params(candidates.getValue()).values()).contains(7L, "STUDENT", "RUNNING");

        // 第二次 update 才是 FAILED 收敛。
        assertThat(patches.getAllValues().get(1).getStatus()).isEqualTo("FAILED");
        assertThat(patches.getAllValues().get(1).getErrorType())
                .isEqualTo(AiAgentRunService.FAILURE_INTERRUPTED);
    }

    /**
     * 只读历史页<strong>绝不</strong>因为库比代码旧而变成 500。
     *
     * <p>线上真实形状：库里的 {@code biz_ai_agent_run} 还没有 {@code graph_id} 列（迁移
     * {@code V20260916__agent_graph_trajectory.sql} 没跑），而代码把 {@code graphId} 当普通字段，
     * 于是 {@link AiAgentRunService#list} 里的补写 SELECT 抛
     * {@code BadSqlGrammarException: Unknown column 'graph_id' in 'where clause'}，
     * {@code GlobalExceptionHandler} 把它转成 {@code R.fail(500, "服务器内部错误")}，
     * 学员/教练/驾校/管理员四个角色的页面挂载即失败。</p>
     *
     * <p>补写是"尽力而为的增强"，缺列只该让它自己失效，不该让列表与详情失败。熔断按
     * <strong>永久</strong>语义缓存：schema 落后是部署事实而不是瞬时抖动，绝不重复探。</p>
     */
    @Test
    void aDatabaseWithoutTheGraphIdColumnDoesNotBreakTheHistoryPage() {
        when(mapper.selectList(any())).thenThrow(graphColumnMissing());
        when(mapper.update(any(), any())).thenReturn(1);
        Page<BizAiAgentRun> page = new Page<>(1, 20);
        page.setRecords(List.of());
        when(mapper.selectPage(any(), any())).thenReturn(page);

        AiAgentRunListResponse listed = service.list(user(7L, "STUDENT"), "STUDENT_DRIVING", 1, 20);

        assertThat(listed.items()).isEmpty();
        // 熔断只吞掉"缺列"这一条补写路径：stale 的 RUNNING → FAILED 收敛照旧执行。
        @SuppressWarnings("unchecked")
        ArgumentCaptor<BizAiAgentRun> patches = ArgumentCaptor.forClass(BizAiAgentRun.class);
        verify(mapper, org.mockito.Mockito.times(1)).update(patches.capture(), any());
        assertThat(patches.getValue().getStatus()).isEqualTo("FAILED");
        assertThat(patches.getValue().getErrorType())
                .isEqualTo(AiAgentRunService.FAILURE_INTERRUPTED);
    }

    /** 熔断是缓存的：第二条列表/详情读取不再发那条注定失败的补写 SELECT。 */
    @Test
    void theMissingColumnCircuitBreakerIsCachedInsteadOfReprobed() {
        when(mapper.selectList(any())).thenThrow(graphColumnMissing());
        when(mapper.update(any(), any())).thenReturn(1);
        Page<BizAiAgentRun> page = new Page<>(1, 20);
        page.setRecords(List.of());
        when(mapper.selectPage(any(), any())).thenReturn(page);

        service.list(user(7L, "STUDENT"), "STUDENT_DRIVING", 1, 20);
        service.list(user(7L, "STUDENT"), "STUDENT_DRIVING", 1, 20);

        verify(mapper).selectList(any());
    }

    /**
     * 反向边界：熔断只认"缺列"这一个签名，而且<strong>不缓存</strong>别的 SQL 语法故障。
     *
     * <p>非 schema 故障（触发器/外键/约束名冲突这类真问题）必须照旧抛出去并照旧每次尝试：
     * 否则一次数据库抖动或一条真的写错的 SQL 会被静默成"功能不存在"，问题再也不会被人发现。</p>
     */
    @Test
    void aNonSchemaGrammarFailureIsRethrownAndNeverCached() {
        SQLSyntaxErrorException foreignKey = new SQLSyntaxErrorException(
                "Cannot add or update a child row: a foreign key constraint fails");
        when(mapper.selectList(any())).thenThrow(new BadSqlGrammarException(
                "### Error querying database.", "INSERT INTO biz_ai_agent_run ...", foreignKey));

        assertThatThrownBy(() -> service.list(user(7L, "STUDENT"), "STUDENT_DRIVING", 1, 20))
                .isInstanceOf(BadSqlGrammarException.class)
                .hasMessageContaining("bad SQL grammar");
        assertThatThrownBy(() -> service.list(user(7L, "STUDENT"), "STUDENT_DRIVING", 1, 20))
                .isInstanceOf(BadSqlGrammarException.class);

        // 两次都真的探了：非"缺列"故障绝不进入永久熔断。
        verify(mapper, org.mockito.Mockito.times(2)).selectList(any());
    }

    /** MyBatis-Spring 在"列不存在"时抛出的真实形状（message 含 cause 的 message）。 */
    private static BadSqlGrammarException graphColumnMissing() {
        return new BadSqlGrammarException(
                "### Error querying database.",
                "SELECT id, request_json FROM biz_ai_agent_run WHERE (graph_id IS NULL)",
                new SQLSyntaxErrorException("Unknown column 'graph_id' in 'where clause'"));
    }

    @Test
    void graphIdIsWrittenAtRowCreationAndAtTheTerminalWrite() {
        when(mapper.insert(any())).thenAnswer(invocation -> {
            BizAiAgentRun row = invocation.getArgument(0);
            row.setId(92L);
            return 1;
        });

        service.start(user(7L, "STUDENT"), "STUDENT_DRIVING", "科目一练习",
                Map.of("graphId", "student_driving_graph"), 120_000L, 300_000L,
                "student_driving_graph");

        ArgumentCaptor<BizAiAgentRun> inserted = ArgumentCaptor.forClass(BizAiAgentRun.class);
        verify(mapper).insert(inserted.capture());
        assertThat(inserted.getValue().getGraphId()).isEqualTo("student_driving_graph");
        assertThat(inserted.getValue().getStatus()).isEqualTo("RUNNING");
    }

    /**
     * Fix round 1（Important 2）：一条陈旧且 {@code request_json} 损坏的行<strong>不能</strong>把整页
     * 历史变成 400。补写是尽力而为的增强，它只跳过这一行，列表照常返回。
     */
    @Test
    void aStaleRowWithCorruptRequestJsonDoesNotBreakTheHistoryPage() {
        BizAiAgentRun corrupt = new BizAiAgentRun();
        corrupt.setId(43L);
        corrupt.setRequestJson("{ this is not json");
        when(mapper.selectList(any())).thenReturn(List.of(corrupt));
        when(mapper.update(any(), any())).thenReturn(1);
        Page<BizAiAgentRun> page = new Page<>(1, 20);
        page.setRecords(List.of());
        when(mapper.selectPage(any(), any())).thenReturn(page);

        AiAgentRunListResponse listed = service.list(user(7L, "STUDENT"), "STUDENT_DRIVING", 1, 20);

        assertThat(listed.items()).isEmpty();
        // 读不了的行被跳过：唯一一次 update 是 recoverStale 的 FAILED 收敛，
        // 没有任何补写（补写 patch 会带 graph_id）。
        @SuppressWarnings("unchecked")
        ArgumentCaptor<BizAiAgentRun> patches = ArgumentCaptor.forClass(BizAiAgentRun.class);
        verify(mapper, org.mockito.Mockito.times(1)).update(patches.capture(), any());
        assertThat(patches.getValue().getGraphId()).isNull();
        assertThat(patches.getValue().getStatus()).isEqualTo("FAILED");
    }

    /**
     * Fix round 1（Important 3 + Major 5）：详情对一条"过期 RUNNING"行返回的 {@code FAILED} 是
     * <strong>真实服务</strong>（含 {@code recoverStale}）产生的，而不是 mock 的返回值；同时断言学生
     * 运行记录的身份与内部目标就是任务要求的持久化形状：
     * {@code agentType=STUDENT_DRIVING}、{@code graphId=student_driving_graph}，内部目标
     * {@code STUDY_PLAN} 从<strong>脱敏后的 request JSON</strong> 的 {@code internalGoal} 键读回。
     */
    @Test
    void expiredRunningRowReadsBackAsFailedWithThePersistedGraphAndInternalGoal() {
        BizAiAgentRun expired = new BizAiAgentRun();
        expired.setId(44L);
        expired.setUserId(7L);
        expired.setRoleCode("STUDENT");
        expired.setAgentType("STUDENT_DRIVING");
        expired.setTitle("科目一练习建议");
        expired.setStatus("RUNNING");
        // 建行时写入的图身份（Task 16 carry-over 5 的异步档位就是这条路径）。
        expired.setGraphId("student_driving_graph");
        expired.setStartedAt(LocalDateTime.now().minusMinutes(5));
        expired.setExpiresAt(LocalDateTime.now().minusMinutes(1));
        expired.setDurationMs(0L);
        // persistedRequest(...) 的稳定摘要形状（已脱敏）。
        expired.setRequestJson("{\"graphId\":\"student_driving_graph\",\"agentType\":\"STUDENT_DRIVING\","
                + "\"subject\":1,\"windowDays\":30,\"goal\":\"复习交通标志\","
                + "\"internalGoal\":\"STUDY_PLAN\",\"topK\":3}");
        when(mapper.selectList(any())).thenReturn(List.of());
        when(mapper.update(any(), any())).thenAnswer(invocation -> {
            // 真实的 recoverStale 是条件 UPDATE：这里让内存行真的被收成 FAILED，因此下面的
            // status() 断言来自收敛后的读取，而不是 mock 事先给定的返回值。
            BizAiAgentRun patch = invocation.getArgument(0);
            if ("FAILED".equals(patch.getStatus())) {
                expired.setStatus("FAILED");
                expired.setErrorType(patch.getErrorType());
                expired.setErrorMessage(patch.getErrorMessage());
                expired.setCompletedAt(patch.getCompletedAt());
            }
            return 1;
        });
        when(mapper.selectOne(any())).thenAnswer(invocation -> expired);

        AiAgentRunDetail detail = service.detail(user(7L, "STUDENT"), 44L);

        assertThat(detail.status()).isEqualTo("FAILED");
        assertThat(detail.errorType()).isEqualTo(AiAgentRunService.FAILURE_INTERRUPTED);
        assertThat(detail.errorMessage()).isEqualTo(AiAgentRunService.MESSAGE_INTERRUPTED);
        assertThat(detail.agentType()).isEqualTo("STUDENT_DRIVING");
        assertThat(detail.graphId())
                .as("非管理员运行详情不暴露内部 graphId（DEF-02）")
                .isNull();
        assertThat(expired.getGraphId()).isEqualTo("student_driving_graph");
        assertThat(detail.request().path("internalGoal").asText())
                .as("内部目标从脱敏后的 request JSON 读回")
                .isEqualTo(com.jiakao.ydt.agent.graph.runtime.AgentGraphExecutionService.STUDENT_GOAL);
        assertThat(detail.request().path("goal").asText())
                .as("用户目标与会话内目标必须仍然是两个键")
                .isEqualTo("复习交通标志");

        // 收敛是真实的 owner 作用域 UPDATE，不是 mock 的返回。
        @SuppressWarnings("rawtypes")
        ArgumentCaptor<Wrapper> recovery = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).update(any(), recovery.capture());
        assertThat(recovery.getValue().getSqlSegment())
                .contains("user_id", "role_code", "status", "expires_at");
        assertThat(params(recovery.getValue()).values()).contains(7L, "STUDENT", "RUNNING");
    }

    @Test
    void detailStaysScopedToTheCurrentOwnerAndRole() {
        when(mapper.selectList(any())).thenReturn(List.of());
        when(mapper.selectOne(any())).thenReturn(null);

        assertThatThrownBy(() -> service.detail(user(7L, "STUDENT"), 41L))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Agent 运行不存在或无权访问");

        @SuppressWarnings("rawtypes")
        ArgumentCaptor<Wrapper> query = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).selectOne(query.capture());
        assertThat(query.getValue().getSqlSegment()).contains("id", "user_id", "role_code");
        assertThat(params(query.getValue()).values()).contains(41L, 7L, "STUDENT");
    }

    @Test
    void aRunningRowOwnedByAnotherIdentityIsNotVisible() {
        // 身份过滤发生在读取条件里，而不是读完再判断：同一行只对自己的 owner+role 可见。
        BizAiAgentRun ownedBy7 = new BizAiAgentRun();
        ownedBy7.setId(41L);
        ownedBy7.setUserId(7L);
        ownedBy7.setRoleCode("STUDENT");
        ownedBy7.setAgentType("STUDENT_DRIVING");
        ownedBy7.setStatus("RUNNING");
        when(mapper.selectList(any())).thenReturn(List.of());
        when(mapper.selectOne(any())).thenAnswer(invocation -> {
            Wrapper<BizAiAgentRun> wrapper = invocation.getArgument(0);
            return isOwner(wrapper, "user_id", 7L) && isOwner(wrapper, "role_code", "STUDENT")
                    ? ownedBy7 : null;
        });

        assertThat(service.detail(user(7L, "STUDENT"), 41L).id()).isEqualTo(41L);

        assertThatThrownBy(() -> service.detail(user(8L, "STUDENT"), 41L))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Agent 运行不存在或无权访问");
        assertThatThrownBy(() -> service.detail(user(7L, "COACH"), 41L))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Agent 运行不存在或无权访问");
    }

    /** 读取条件里某一列绑定的值是否等于给定值（身份过滤就在这个条件上）。 */
    private static boolean isOwner(Wrapper<BizAiAgentRun> wrapper, String column, Object value) {
        return value.equals(params(wrapper).get(boundParameterKey(wrapper, column)));
    }

    /** 等值条件 {@code column = #{...}} 里那个具名参数的键。 */
    private static String boundParameterKey(Wrapper<BizAiAgentRun> wrapper, String column) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
                        "(?:^|[\\s(])" + column + "\\s*=\\s*#\\{([^}]+)}")
                .matcher(wrapper.getSqlSegment());
        if (!matcher.find()) {
            return "";
        }
        String placeholder = matcher.group(1);
        int separator = placeholder.lastIndexOf('.');
        return separator < 0 ? placeholder : placeholder.substring(separator + 1);
    }

    /**
     * 条件里的具名参数（{@code Wrapper} 是抽象基类，参数表在 {@link AbstractWrapper} 上；
     * 必须先取一次 {@code getSqlSegment()} 才会被填进去）。
     */
    private static Map<String, Object> params(Wrapper<BizAiAgentRun> wrapper) {
        if (!(wrapper instanceof AbstractWrapper<?, ?, ?> conditional)) {
            return Map.of();
        }
        conditional.getSqlSegment();
        return conditional.getParamNameValuePairs();
    }

    /**
     * 用行集合模拟库的 WHERE 语义：wrapper 上<strong>出现过</strong>的等值条件必须全部命中，
     * 没出现的条件不参与判断。因此"删除条件里少一列归属"会让本该成功的删除匹配 0 行，而
     * "根本没带归属过滤"会让别人的行被删掉——两种错误都会让下面的用例红。
     */
    private static boolean matches(Wrapper<BizAiAgentRun> wrapper, BizAiAgentRun row) {
        return conditionHolds(wrapper, "id", row.getId())
                && conditionHolds(wrapper, "user_id", row.getUserId())
                && conditionHolds(wrapper, "role_code", row.getRoleCode())
                && conditionHolds(wrapper, "status", row.getStatus());
    }

    /** 条件缺失时不参与匹配；存在时必须命中。 */
    private static boolean conditionHolds(Wrapper<BizAiAgentRun> wrapper, String column, Object value) {
        String key = boundParameterKey(wrapper, column);
        return key.isEmpty() || (value != null && value.equals(params(wrapper).get(key)));
    }

    /** 条件命中的行数就是 {@code DELETE} 的影响行数（真删，不是"先查后删"）。 */
    private static int deleteMatching(Wrapper<BizAiAgentRun> wrapper, List<BizAiAgentRun> rows) {
        int before = rows.size();
        rows.removeIf(row -> matches(wrapper, row));
        return before - rows.size();
    }

    // ------------------------------------------------------------------
    // Task 7（设计 §3-D6 / §5-W6）：历史删除。归属条件与读取逐字相同，而且
    // recoverStale 必须跑在 RUNNING 闸门之前——否则进程崩掉后残留的 RUNNING 行
    // 永远过不了闸门，也就永远删不掉。
    // ------------------------------------------------------------------

    @Test
    void deleteIssuesOneOwnerScopedStatementAndNeverAClientChosenOwner() {
        when(mapper.selectList(any())).thenReturn(List.of());
        when(mapper.selectOne(any())).thenReturn(null);
        when(mapper.delete(any())).thenReturn(1);

        service.delete(user(7L, "STUDENT"), 91L);

        @SuppressWarnings("rawtypes")
        ArgumentCaptor<Wrapper> statement = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).delete(statement.capture());
        // 删除语句自带归属条件：id + user_id + role_code 同处一条 DELETE，没有"先查后删"的窗口。
        assertThat(statement.getValue().getSqlSegment()).contains("id", "user_id", "role_code");
        assertThat(params(statement.getValue()).values()).contains(91L, 7L, "STUDENT");
        // 身份只来自登录主体：同一个请求换一个身份就不该命中这行。
        assertThat(params(statement.getValue()).values()).doesNotContain(8L);
        // 判定之前先收敛过期 RUNNING（顺序由下面的过期行用例证明）。
        verify(mapper).update(any(), any());
    }

    @Test
    void deleteRefusesARowOwnedByAnotherIdentityAndLeavesItInPlace() {
        BizAiAgentRun ownedBySeven = completedRun("{}");
        List<BizAiAgentRun> rows = new ArrayList<>(List.of(ownedBySeven));
        when(mapper.selectList(any())).thenReturn(List.of());
        when(mapper.selectOne(any())).thenReturn(null);
        when(mapper.delete(any())).thenAnswer(
                invocation -> deleteMatching(invocation.getArgument(0), rows));

        assertThatThrownBy(() -> service.delete(user(8L, "STUDENT"), 91L))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Agent 运行不存在或无权访问");

        assertThat(rows).as("删别人的记录必须一行都不动").containsExactly(ownedBySeven);
    }

    @Test
    void deleteRefusesARoleThatCannotSeeTheSameRow() {
        // 读取条件里的 role_code 在删除条件里同样参与：换了角色连这行都读不到，就更不该能删。
        BizAiAgentRun ownedByStudent = completedRun("{}");
        List<BizAiAgentRun> rows = new ArrayList<>(List.of(ownedByStudent));
        when(mapper.selectList(any())).thenReturn(List.of());
        when(mapper.selectOne(any())).thenReturn(null);
        when(mapper.delete(any())).thenAnswer(
                invocation -> deleteMatching(invocation.getArgument(0), rows));

        assertThatThrownBy(() -> service.delete(user(7L, "COACH"), 91L))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Agent 运行不存在或无权访问");

        assertThat(rows).containsExactly(ownedByStudent);
    }

    @Test
    void deleteRejectsAnUnknownRunId() {
        List<BizAiAgentRun> rows = new ArrayList<>();
        when(mapper.selectList(any())).thenReturn(List.of());
        when(mapper.selectOne(any())).thenReturn(null);
        when(mapper.delete(any())).thenAnswer(
                invocation -> deleteMatching(invocation.getArgument(0), rows));

        assertThatThrownBy(() -> service.delete(user(7L, "STUDENT"), 404L))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Agent 运行不存在或无权访问");
    }

    @Test
    void deleteRefusesAGenuinelyRunningRowWithItsOwnMessage() {
        when(mapper.selectList(any())).thenReturn(List.of());
        when(mapper.selectOne(any())).thenReturn(runningRun());

        assertThatThrownBy(() -> service.delete(user(7L, "STUDENT"), 91L))
                .isInstanceOf(BusinessException.class)
                // 拒的是"还在跑"，不是"不存在"——混用等于对用户撒谎。
                .hasMessage("本次分析仍在进行中，无法删除");

        verify(mapper, never()).delete(any());
    }

    @Test
    void anExpiredRunningRowIsDeletableBecauseStaleRecoveryRunsBeforeTheRunningGuard() {
        BizAiAgentRun orphanedRunning = runningRun();
        orphanedRunning.setExpiresAt(LocalDateTime.now().minusMinutes(5));
        List<BizAiAgentRun> rows = new ArrayList<>(List.of(orphanedRunning));
        when(mapper.selectList(any())).thenReturn(List.of());
        // 收敛真的改库里的行（不是让 mock 假装）：进程崩掉后残留的 RUNNING 行在这里变成 FAILED。
        when(mapper.update(any(), any())).thenAnswer(invocation -> {
            @SuppressWarnings("unchecked")
            Wrapper<BizAiAgentRun> condition = invocation.getArgument(1);
            int recovered = 0;
            for (BizAiAgentRun row : rows) {
                if (matches(condition, row)) {
                    row.setStatus("FAILED");
                    recovered++;
                }
            }
            return recovered;
        });
        // isRunning 用**当时**的行状态回答：只要实现把闸门放在收敛之前，这里就会说"还在跑"。
        when(mapper.selectOne(any())).thenAnswer(invocation -> rows.stream()
                .filter(row -> matches(invocation.getArgument(0), row))
                .findFirst()
                .orElse(null));
        when(mapper.delete(any())).thenAnswer(
                invocation -> deleteMatching(invocation.getArgument(0), rows));

        service.delete(user(7L, "STUDENT"), 91L);

        assertThat(orphanedRunning.getStatus())
                .as("先收敛再判活动，过期 RUNNING 才可能被删掉")
                .isEqualTo("FAILED");
        assertThat(rows).as("收敛之后这条历史应当真的被删掉，而不是永远删不掉").isEmpty();
    }

    @Test
    void completeUsesAConditionalOwnerScopedRunningUpdate() {
        when(mapper.selectOne(any())).thenReturn(runningRun());
        when(mapper.update(any(), any())).thenReturn(1);

        service.complete(
                user(7L, "STUDENT"), 91L, Map.of("priority", "HIGH"),
                List.of(new AiAgentToolTrace("progress", "SUCCEEDED", null)),
                true, "需要优先训练");

        ArgumentCaptor<BizAiAgentRun> patch = ArgumentCaptor.forClass(BizAiAgentRun.class);
        @SuppressWarnings("rawtypes")
        ArgumentCaptor<Wrapper> condition = ArgumentCaptor.forClass(Wrapper.class);
        verify(mapper).update(patch.capture(), condition.capture());
        assertThat(patch.getValue().getStatus()).isEqualTo("DEGRADED");
        assertThat(patch.getValue().getResultJson()).contains("HIGH");
        assertThat(patch.getValue().getToolTraceJson()).contains("progress");
        assertThat(condition.getValue().getSqlSegment())
                .contains("id", "user_id", "role_code", "status");
    }

    @Test
    void failStoresOnlyNormalizedBoundedErrorMetadata() {
        when(mapper.selectOne(any())).thenReturn(runningRun());
        when(mapper.update(any(), any())).thenReturn(1);
        String message = "  provider\r\n" + "x".repeat(600);

        service.fail(
                user(7L, "STUDENT"), 91L, new IllegalStateException(message), List.of());

        ArgumentCaptor<BizAiAgentRun> patch = ArgumentCaptor.forClass(BizAiAgentRun.class);
        verify(mapper).update(patch.capture(), any());
        assertThat(patch.getValue().getStatus()).isEqualTo("FAILED");
        assertThat(patch.getValue().getErrorType()).isEqualTo("IllegalStateException");
        assertThat(patch.getValue().getErrorMessage()).hasSize(512).doesNotContain("\r", "\n");
    }

    @Test
    void damagedResultJsonReturnsAControlledBusinessError() {
        BizAiAgentRun row = completedRun("{not-json");
        when(mapper.selectOne(any())).thenReturn(row);

        assertThatThrownBy(() -> service.detail(user(7L, "STUDENT"), row.getId()))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Agent 历史记录无法解析");
    }

    // ------------------------------------------------------------------
    // Task 12: graph metadata, redacted trajectories and the detail contract
    // ------------------------------------------------------------------

    @Test
    void detailKeepsTheOldConstructorsAndExposesTheNewGraphFields() throws Exception {
        ObjectMapper json = new ObjectMapper();
        AiAgentRunDetail fourteenComponents = new AiAgentRunDetail(1L, "STUDENT_DRIVING", "title", "SUCCEEDED",
                false, json.readTree("{}"), null, List.of(), "summary", null, null, null, null, 0L);
        AiAgentRunDetail fifteenComponents = new AiAgentRunDetail(2L, "STUDENT_DRIVING", "title", "SUCCEEDED",
                false, json.readTree("{}"), null, List.of(), "summary", null, null, null, null, 0L, "交付物");

        assertThat(fourteenComponents.id()).isEqualTo(1L);
        assertThat(fourteenComponents.graphId()).isNull();
        assertThat(fourteenComponents.delivery()).isEmpty();
        assertThat(fourteenComponents.orchestration()).isNull();
        assertThat(fourteenComponents.trajectory()).isEmpty();

        assertThat(fifteenComponents.delivery()).isEqualTo("交付物");
        assertThat(fifteenComponents.graphId()).isNull();
        assertThat(fifteenComponents.trajectory()).isEmpty();
    }

    @Test
    void completePersistsGraphIdentityOrchestrationAndTheRedactedRecorderTrajectory() {
        when(mapper.selectOne(any())).thenReturn(runningRun());
        when(mapper.update(any(), any())).thenReturn(1);
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("student_driving_graph", "STUDENT");
        recorder.recordModel(AgentTrajectoryEvent.ROUTE, "supervisor", "qwen-plus",
                "system", "联系 13800138000", "route to study_plan_author",
                AgentTrajectoryRecorder.UsageReport.provider(11, 7), 12L, "派发 study_plan_author", "");
        AgentOrchestration orchestration = new AgentOrchestration(
                "student_driving_graph", "STUDENT", 1, 1, 11, 7, 18,
                "study_plan_author", "", false, "");

        service.complete(user(7L, "STUDENT"), 91L, Map.of("advice", "x"), List.of(), false, "摘要",
                "student_driving_graph", orchestration, recorder.events());

        ArgumentCaptor<BizAiAgentRun> patch = ArgumentCaptor.forClass(BizAiAgentRun.class);
        verify(mapper).update(patch.capture(), any());
        assertThat(patch.getValue().getGraphId()).isEqualTo("student_driving_graph");
        assertThat(patch.getValue().getTrajectoryJson())
                .contains("\"event\":\"route\"", "\"llmCallIndex\":0", "\"usageSource\":\"provider\"")
                .as("轨迹只保存脱敏后的文本：hash 是对脱敏文本算的，原文手机号与它的 hash 都不落库")
                .contains("\"inputHash\":\"" + AgentTrajectoryRecorder.hashOf("联系 [已隐藏]") + "\"")
                .doesNotContain("13800138000", AgentTrajectoryRecorder.hashOf("联系 13800138000"));
        assertThat(patch.getValue().getResultJson())
                .contains("\"orchestration\"", "\"finalAuthor\":\"study_plan_author\"");
    }

    @Test
    void failKeepsTheGraphIdentityAndTheRecorderTrajectoryAtTheTerminalState() {
        when(mapper.selectOne(any())).thenReturn(runningRun());
        when(mapper.update(any(), any())).thenReturn(1);
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("student_driving_graph", "STUDENT");
        recorder.recordTool("MOCK_EXAM_STATS", "{\"subject\":1}", true, "ok");

        service.fail(user(7L, "STUDENT"), 91L, "TOOL_FAILURE", "Agent 数据读取失败", List.of(),
                "student_driving_graph", recorder.events());

        ArgumentCaptor<BizAiAgentRun> patch = ArgumentCaptor.forClass(BizAiAgentRun.class);
        verify(mapper).update(patch.capture(), any());
        assertThat(patch.getValue().getStatus()).isEqualTo("FAILED");
        assertThat(patch.getValue().getGraphId()).isEqualTo("student_driving_graph");
        assertThat(patch.getValue().getTrajectoryJson())
                .contains("\"event\":\"tool\"", "MOCK_EXAM_STATS");
    }

    @Test
    void legacyCompletionLeavesTheNewColumnsUntouched() {
        when(mapper.selectOne(any())).thenReturn(runningRun());
        when(mapper.update(any(), any())).thenReturn(1);

        service.complete(user(7L, "STUDENT"), 91L, Map.of("advice", "x"), List.of(), false, "摘要");

        ArgumentCaptor<BizAiAgentRun> patch = ArgumentCaptor.forClass(BizAiAgentRun.class);
        verify(mapper).update(patch.capture(), any());
        assertThat(patch.getValue().getGraphId()).isNull();
        assertThat(patch.getValue().getTrajectoryJson()).isNull();
    }

    @Test
    void detailReadsGraphFieldsAndDegradesOldRowsToACompatibleEmptyState() throws Exception {
        BizAiAgentRun modern = completedRun("{"
                + "\"delivery\":\"# 交付物\","
                + "\"orchestration\":{\"graphId\":\"admin_governance_graph\",\"roleCode\":\"ADMIN\","
                + "\"turns\":2,\"llmCallCount\":3,\"promptTokens\":10,\"completionTokens\":4,"
                + "\"totalTokens\":14,\"finalAuthor\":\"governance_author\",\"guardrailTripped\":\"\","
                + "\"degraded\":false,\"degradedReason\":\"\"}}");
        modern.setRoleCode("ADMIN");
        modern.setAgentType("ADMIN_GOVERNANCE");
        modern.setGraphId("admin_governance_graph");
        modern.setTrajectoryJson(recorderTrajectoryJson());
        when(mapper.selectOne(any())).thenReturn(modern);

        AiAgentRunDetail detail = service.detail(user(7L, "ADMIN"), 91L);

        assertThat(detail.graphId()).isEqualTo("admin_governance_graph");
        assertThat(detail.delivery()).isEqualTo("# 交付物");
        assertThat(detail.orchestration()).isNotNull();
        assertThat(detail.orchestration().finalAuthor()).isEqualTo("governance_author");
        assertThat(detail.trajectory()).extracting(AgentTrajectoryEvent::event)
                .containsExactly("route", "finalize");

        BizAiAgentRun studentModern = completedRun("{"
                + "\"delivery\":\"# 学员交付物\","
                + "\"orchestration\":{\"graphId\":\"student_driving_graph\",\"roleCode\":\"STUDENT\","
                + "\"turns\":2,\"llmCallCount\":3,\"promptTokens\":10,\"completionTokens\":4,"
                + "\"totalTokens\":14,\"finalAuthor\":\"study_plan_author\",\"guardrailTripped\":\"\","
                + "\"degraded\":false,\"degradedReason\":\"\"}}");
        studentModern.setGraphId("student_driving_graph");
        studentModern.setTrajectoryJson(recorderTrajectoryJson());
        when(mapper.selectOne(any())).thenReturn(studentModern);

        AiAgentRunDetail studentDetail = service.detail(user(7L, "STUDENT"), 91L);
        assertThat(studentDetail.delivery()).isEqualTo("# 学员交付物");
        assertThat(studentDetail.graphId()).isNull();
        assertThat(studentDetail.orchestration()).isNull();
        assertThat(studentDetail.trajectory()).isEmpty();
        assertThat(studentDetail.toolTrace()).isEmpty();
        assertThat(studentDetail.result().has("orchestration")).isFalse();

        BizAiAgentRun legacy = completedRun("{\"advice\":\"旧记录\"}");
        legacy.setRoleCode("ADMIN");
        legacy.setAgentType("ADMIN_GOVERNANCE");
        when(mapper.selectOne(any())).thenReturn(legacy);

        AiAgentRunDetail old = service.detail(user(7L, "ADMIN"), 91L);

        assertThat(old.graphId()).isNull();
        assertThat(old.orchestration()).isNull();
        assertThat(old.trajectory()).isEmpty();
        assertThat(old.delivery()).isEmpty();
    }

    @Test
    void detailOnlyReadsTheCurrentOwnersRoleScopedRow() {
        when(mapper.selectOne(any())).thenReturn(null);

        assertThatThrownBy(() -> service.detail(user(7L, "STUDENT"), 91L))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Agent 运行不存在或无权访问");

        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaQueryWrapper<BizAiAgentRun>> query =
                ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(mapper).selectOne(query.capture());
        assertThat(query.getValue().getSqlSegment()).contains("id", "user_id", "role_code");
        assertThat(query.getValue().getParamNameValuePairs().values()).contains(91L, 7L, "STUDENT");
    }

    @Test
    void detailRecoversExpiredRunningRowsBeforeReadingThem() {
        when(mapper.selectOne(any())).thenReturn(null);

        assertThatThrownBy(() -> service.detail(user(7L, "STUDENT"), 91L))
                .isInstanceOf(BusinessException.class);

        ArgumentCaptor<BizAiAgentRun> patch = ArgumentCaptor.forClass(BizAiAgentRun.class);
        @SuppressWarnings("unchecked")
        ArgumentCaptor<LambdaUpdateWrapper<BizAiAgentRun>> update =
                ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(mapper).update(patch.capture(), update.capture());
        assertThat(patch.getValue().getStatus())
                .as("过期 RUNNING 必须变成 FAILED，否则页面会永远轮询")
                .isEqualTo("FAILED");
        assertThat(patch.getValue().getErrorType()).isEqualTo("Interrupted");
        assertThat(patch.getValue().getCompletedAt()).isNotNull();
        assertThat(update.getValue().getSqlSegment())
                .contains("user_id", "role_code", "status", "expires_at");
        assertThat(update.getValue().getParamNameValuePairs().values())
                .contains(7L, "STUDENT", "RUNNING");
    }

    /**
     * Task 13 carry-over：终态写入把轨迹交给持久化缝（{@code TrajectoryRecorder}），
     * 落进 {@code trajectory_json} 的仍然是<strong>裸脱敏数组</strong>——Task 16 的读者按数组解析，
     * 一次终态 {@code UPDATE} 仍然同时带上图身份、编排与轨迹。
     */
    @Test
    void terminalWriteStoresTheTrajectoryAsABareJsonArray() throws Exception {
        when(mapper.selectOne(any())).thenReturn(runningRun());
        when(mapper.update(any(), any())).thenReturn(1);
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("student_driving_graph", "STUDENT");
        recorder.useRunId(91L);
        recorder.recordModel(AgentTrajectoryEvent.ROUTE, "supervisor", "qwen-plus", "system",
                "联系 13800138000", "route to study_plan_author",
                AgentTrajectoryRecorder.UsageReport.provider(3, 2), 5L, "派发 study_plan_author", "");

        service.complete(user(7L, "STUDENT"), 91L, Map.of("advice", "x"), List.of(), false, "摘要",
                "student_driving_graph", null, recorder.events());

        ArgumentCaptor<BizAiAgentRun> patch = ArgumentCaptor.forClass(BizAiAgentRun.class);
        verify(mapper).update(patch.capture(), any());
        JsonNode trajectory = new ObjectMapper().readTree(patch.getValue().getTrajectoryJson());
        assertThat(trajectory.isArray())
                .as("trajectory_json 必须是裸数组；包成对象会让 Task 16 的详情读路径整条 500")
                .isTrue();
        assertThat(trajectory).hasSize(1);
        assertThat(trajectory.get(0).get("runId").asLong()).isEqualTo(91L);
        assertThat(patch.getValue().getTrajectoryJson())
                .doesNotContain("13800138000");
        assertThat(patch.getValue().getGraphId()).isEqualTo("student_driving_graph");
    }

    /**
     * Task 13 carry-over：{@code trajectory_json} 存在但不是数组时<strong>降级成空轨迹</strong>，
     * 绝不把整条详情读路径打成 500（旧行/损坏行的兼容边界）。
     */
    @Test
    void aPresentButNonArrayTrajectoryDegradesToAnEmptyTrajectory() {
        BizAiAgentRun row = completedRun("{\"delivery\":\"# 交付物\"}");
        row.setRoleCode("ADMIN");
        row.setAgentType("ADMIN_GOVERNANCE");
        row.setTrajectoryJson("{\"events\":[]}");
        when(mapper.selectOne(any())).thenReturn(row);

        AiAgentRunDetail detail = service.detail(user(7L, "ADMIN"), 91L);

        assertThat(detail.trajectory())
                .as("非数组轨迹按空态处理，而不是让详情读路径失败")
                .isEmpty();
        assertThat(detail.delivery()).isEqualTo("# 交付物");
    }

    /**
     * Task 13 的 {@code runId} 兼容性：Task 12 写下的轨迹里没有 {@code runId} 字段，
     * 旧行必须照常读出来，并且缺省成"未知运行"的 {@code 0}。
     */
    @Test
    void aTask12EraTrajectoryWithoutRunIdStillReadsWithZero() {
        BizAiAgentRun row = completedRun("{\"delivery\":\"# 交付物\"}");
        row.setRoleCode("ADMIN");
        row.setAgentType("ADMIN_GOVERNANCE");
        // Task 12 的形状：没有 runId 字段的事件对象数组。
        row.setTrajectoryJson("[{\"seq\":0,\"event\":\"route\",\"graphId\":\"admin_governance_graph\","
                + "\"role\":\"ADMIN\",\"agent\":\"supervisor\",\"model\":\"qwen-plus\",\"turn\":1,"
                + "\"llmCallIndex\":0,\"systemPromptHash\":\"\",\"decision\":\"FINISH\","
                + "\"inputChars\":0,\"inputHash\":\"\",\"outputChars\":0,\"outputHash\":\"\","
                + "\"promptTokens\":0,\"completionTokens\":0,\"totalTokens\":0,\"usageSource\":\"\","
                + "\"outputKey\":\"\",\"durationMs\":0,\"summary\":\"\",\"toolCalls\":[],"
                + "\"degraded\":false}]");
        when(mapper.selectOne(any())).thenReturn(row);

        AiAgentRunDetail detail = service.detail(user(7L, "ADMIN"), 91L);

        assertThat(detail.trajectory()).hasSize(1);
        assertThat(detail.trajectory().get(0).runId())
                .as("缺省的 runId 是 0（未知运行），绝不是任意一个真实运行 ID")
                .isZero();
        assertThat(detail.trajectory().get(0).event()).isEqualTo("route");
    }

    /**
     * Task 13（Minor 5）：非事务性 sink（JSONL 镜像）只在终态 {@code UPDATE} 成功之后才写。
     * 一次匹配 0 行的终态写入必须<strong>既不编码也不镜像</strong>——否则会留下一行
     * "这次运行存在"的导出证据，而数据库里根本没有它。
     */
    @Test
    void aTerminalUpdateThatMatchesNoRowNeverMirrorsTheJsonlSink() {
        TrajectoryRecorder recorder = mock(TrajectoryRecorder.class);
        AiAgentRunService withSeam = new AiAgentRunService(
                mapper, new AiHistoryJsonCodec(new ObjectMapper()), recorder);
        when(mapper.selectOne(any())).thenReturn(runningRun());
        when(mapper.update(any(), any())).thenReturn(0);
        AgentTrajectoryRecorder trajectory = new AgentTrajectoryRecorder(
                "student_driving_graph", "STUDENT");

        assertThatThrownBy(() -> withSeam.complete(user(7L, "STUDENT"), 91L, Map.of("advice", "x"),
                List.of(), false, "摘要", "student_driving_graph", null, trajectory.events()))
                .isInstanceOf(BusinessException.class)
                .hasMessage("Agent 运行不存在或已结束");

        verify(recorder, never()).mirror(any());
    }

    /**
     * Task 13（fix round 2，重要项）：<strong>生产路径</strong>的 §11.3 人读轮次日志必须是
     * 整条运行——包含终态 {@code finalize}（以及 {@code guardrail}），并与
     * {@code renderLines(events)} 逐行相同。
     *
     * <p>这里走的是真实终态写入：{@code AiAgentRunService.complete} → 持久化缝的
     * {@code mirror}（无事务时立即执行）→ 两个文件 sink。逐事件发射只覆盖 route/model/tool，
     * 会让这份文件成为渲染器的严格子集；本测试就是那个缺陷的回归防线。</p>
     */
    @Test
    void theTerminalWriteProducesATurnLogIdenticalToTheRenderedTrajectory(@TempDir Path temp)
            throws Exception {
        Path jsonlPath = temp.resolve("agent-trajectory.jsonl");
        Path turnLogPath = TrajectoryTurnLogWriter.pathFor(jsonlPath);
        TrajectoryReplayService replay = new TrajectoryReplayService();
        ObjectMapper json = new ObjectMapper();
        TrajectoryRecorder seam = new DatabaseTrajectoryRecorder(
                new AiAgentProperties.Graph.Trajectory(true, true, jsonlPath.toString()),
                new AiHistoryJsonCodec(json), new JsonlTrajectoryWriter(jsonlPath, json),
                new TrajectoryTurnLogWriter(turnLogPath, replay));
        AiAgentRunService serviceWithSinks =
                new AiAgentRunService(mapper, new AiHistoryJsonCodec(json), seam);
        when(mapper.selectOne(any())).thenReturn(runningRun());
        when(mapper.update(any(), any())).thenReturn(1);
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder(
                "student_driving_graph", "STUDENT");
        recorder.useRunId(91L);
        recorder.beginTurn(1);
        recorder.recordModel(AgentTrajectoryEvent.ROUTE, "supervisor", "qwen-plus", "system",
                "in", "route to study_plan_author",
                AgentTrajectoryRecorder.UsageReport.provider(3, 2), 5L, "派发 study_plan_author", "");
        recorder.recordTool("STUDENT_PROFILE", "{}", true, "档案");
        recorder.recordWithUsage(AgentTrajectoryEvent.GUARDRAIL, "supervisor", "qwen-plus", "",
                "", null, 0L, "maxLlmCalls");
        recorder.recordWithUsage(AgentTrajectoryEvent.FINALIZE, "study_plan_author", "qwen-plus",
                "", "# 交付物", null, 0L, "");

        serviceWithSinks.complete(user(7L, "STUDENT"), 91L, Map.of("advice", "x"), List.of(), true,
                "摘要", "student_driving_graph", null, recorder.events());

        List<String> expected = replay.renderLines(recorder.events());
        assertThat(expected)
                .as("fixture 必须含 guardrail 与 finalize，否则这条证明没有意义")
                .anySatisfy(line -> assertThat(line).contains("guardrail"))
                .anySatisfy(line -> assertThat(line).contains("finalize"));
        assertThat(Files.readAllLines(turnLogPath, StandardCharsets.UTF_8))
                .as("生产路径写出的人读轮次日志必须与 renderLines(events) 逐行相同")
                .isEqualTo(expected);
        assertThat(Files.readAllLines(jsonlPath, StandardCharsets.UTF_8))
                .as("轨迹 JSONL 一行一个运行")
                .hasSize(1);

        ArgumentCaptor<BizAiAgentRun> patch = ArgumentCaptor.forClass(BizAiAgentRun.class);
        verify(mapper).update(patch.capture(), any());
        assertThat(new ObjectMapper().readTree(patch.getValue().getTrajectoryJson()).isArray())
                .as("数据库载荷仍然只有这一个写入者，且仍是裸数组")
                .isTrue();
    }

    /** 轨迹 JSON 由真实的 recorder 事件产生，而不是测试里手写的形状。 */
    private String recorderTrajectoryJson() throws Exception {
        AgentTrajectoryRecorder recorder = new AgentTrajectoryRecorder("student_driving_graph", "STUDENT");
        recorder.recordModel(AgentTrajectoryEvent.ROUTE, "supervisor", "qwen-plus", "system",
                "in", "route to study_plan_author", AgentTrajectoryRecorder.UsageReport.provider(3, 2),
                5L, "派发 study_plan_author", "");
        recorder.recordWithUsage(AgentTrajectoryEvent.FINALIZE, "study_plan_author", "qwen-plus",
                "", "# 交付物", AgentTrajectoryRecorder.UsageReport.estimate(4, 6), 7L, "");
        return new ObjectMapper().writeValueAsString(recorder.events());
    }

    private BizAiAgentRun runningRun() {
        BizAiAgentRun row = completedRun(null);
        row.setStatus("RUNNING");
        row.setCompletedAt(null);
        row.setStartedAt(LocalDateTime.now().minusSeconds(1));
        return row;
    }

    private BizAiAgentRun completedRun(String resultJson) {
        BizAiAgentRun row = new BizAiAgentRun();
        row.setId(91L);
        row.setUserId(7L);
        row.setRoleCode("STUDENT");
        row.setAgentType("STUDENT_DRIVING");
        row.setTitle("科目一练习");
        row.setRequestJson("{\"subject\":1}");
        row.setResultJson(resultJson);
        row.setToolTraceJson("[]");
        row.setStatus("SUCCEEDED");
        row.setDegraded(false);
        row.setStartedAt(LocalDateTime.now().minusSeconds(1));
        row.setCompletedAt(LocalDateTime.now());
        row.setDurationMs(1_000L);
        return row;
    }

    private SecurityUser user(Long id, String role) {
        return new SecurityUser(id, "user", "", role, null, true);
    }
}

package com.jiakao.ydt.agent.role;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactCollector;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactReader;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.executor.RoleAgentExecutor;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisRequest;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisResponse;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentPriority;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.planner.RoleAgentPlanner;
import com.jiakao.ydt.agent.role.profile.RoleAgentProfileRegistry;
import com.jiakao.ydt.agent.role.replanner.RoleAgentReplanner;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.scope.AgentScopeResolver;
import com.jiakao.ydt.agent.role.security.RoleAgentRequestParser;
import com.jiakao.ydt.agent.role.service.RoleAgentNarrativeService;
import com.jiakao.ydt.agent.role.service.RoleAgentExecutionBoundary;
import com.jiakao.ydt.agent.role.service.RoleAgentResultAssembler;
import com.jiakao.ydt.agent.role.service.RoleAgentRuntime;
import com.jiakao.ydt.agent.role.tool.AdminAiGovernanceTool;
import com.jiakao.ydt.agent.role.tool.AdminDataQualityTool;
import com.jiakao.ydt.agent.role.tool.AdminEnrollmentTool;
import com.jiakao.ydt.agent.role.tool.AdminOnboardingTool;
import com.jiakao.ydt.agent.role.tool.AdminRoleAgentTool;
import com.jiakao.ydt.agent.role.tool.CoachReadinessTool;
import com.jiakao.ydt.agent.role.tool.CoachRoleAgentTool;
import com.jiakao.ydt.agent.role.tool.CoachTheoryStatsTool;
import com.jiakao.ydt.agent.role.tool.CoachTheoryWeaknessTool;
import com.jiakao.ydt.agent.role.tool.RoleAgentTool;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolContext;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.role.tool.SchoolCoachLoadTool;
import com.jiakao.ydt.agent.role.tool.SchoolCoachReviewsTool;
import com.jiakao.ydt.agent.role.tool.SchoolEnrollmentFunnelTool;
import com.jiakao.ydt.agent.role.tool.SchoolRoleAgentTool;
import com.jiakao.ydt.agent.role.tool.SchoolStudentTheoryTool;
import com.jiakao.ydt.ai.history.AiAgentRunService;
import com.jiakao.ydt.ai.history.AiHistoryJsonCodec;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.config.AiAgentProperties;
import com.jiakao.ydt.dto.AiSource;
import com.jiakao.ydt.dto.aihistory.AiAgentToolTrace;
import com.jiakao.ydt.entity.BizAiAgentRun;
import com.jiakao.ydt.mapper.BizAiAgentRunMapper;
import com.jiakao.ydt.mapper.RoleAgentFactMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Cross-role acceptance checks kept separate from the narrower unit contracts.
 * The fixture is deliberately synthetic and contains no real account data.
 */
class RoleAgentSecurityAcceptanceTest {

    private static final ObjectMapper JSON = new ObjectMapper().findAndRegisterModules();
    private static final LocalDateTime FIXTURE_AS_OF = LocalDateTime.of(2026, 8, 20, 8, 0);
    private static final Set<String> FORBIDDEN_FIELDS = Set.of(
            "userid", "studentid", "coachid", "schoolid", "idcard");
    private static final List<String> FORBIDDEN_VALUES = List.of(
            "13800138000", "11010519491231002X", "password=secret",
            "eyJhbGciOiJIUzI1NiJ9", "apiKey=secret", "jdbc:mysql://");

    @BeforeAll
    static void initializeMybatisMetadata() {
        var assistant = new MapperBuilderAssistant(
                new MybatisConfiguration(), RoleAgentSecurityAcceptanceTest.class.getName());
        assistant.setCurrentNamespace(RoleAgentSecurityAcceptanceTest.class.getName());
        TableInfoHelper.initTableInfo(assistant, BizAiAgentRun.class);
    }

    @Test
    void crossRoleFixturesStayInsideCoachSchoolAndAdminBoundaries() {
        RoleAgentFactMapper mapper = mock(RoleAgentFactMapper.class);
        RoleAgentFactRows.CoachStudentRiskRow aCoachStudent = student("A-学员-教练A");
        RoleAgentFactRows.CoachStudentRiskRow aOtherCoachStudent = student("A-学员-教练B");
        RoleAgentFactRows.CoachStudentRiskRow bCoachStudent = student("B-学员-教练B");

        Map<String, List<RoleAgentFactRows.CoachStudentRiskRow>> coachFixture = Map.of(
                "11/301", List.of(aCoachStudent),
                "11/302", List.of(aOtherCoachStudent),
                "22/401", List.of(bCoachStudent));
        when(mapper.selectCoachExamReadiness(any(Long.class), any(Long.class), any(LocalDateTime.class)))
                .thenAnswer(invocation -> coachFixture.getOrDefault(
                        invocation.getArgument(0) + "/" + invocation.getArgument(1), List.of()));
        when(mapper.selectCoachTheoryPractice(any(Long.class), any(Long.class), any(LocalDateTime.class)))
                .thenReturn(List.of());
        when(mapper.selectCoachTheoryWeakness(any(Long.class), any(Long.class), any(LocalDateTime.class)))
                .thenReturn(List.of());
        when(mapper.selectSchoolTheoryPractice(any(Long.class), any(LocalDateTime.class)))
                .thenAnswer(invocation -> Objects.equals(invocation.getArgument(0), 11L)
                        ? List.of(theory("A-学员-教练A"), theory("A-学员-教练B"))
                        : List.of(theory("B-学员-教练B")));
        when(mapper.selectSchoolEnrollmentStatus(any(Long.class), any(LocalDateTime.class))).thenReturn(List.of(
                new RoleAgentFactRows.AggregateRow(
                        "enrollment_status", "PENDING", 7, FIXTURE_AS_OF)));
        when(mapper.selectAdminOnboarding(any(LocalDateTime.class))).thenReturn(List.of(
                new RoleAgentFactRows.AggregateRow("school_onboarding", "PENDING", 2, FIXTURE_AS_OF),
                new RoleAgentFactRows.AggregateRow("coach_onboarding", "PENDING", 3, FIXTURE_AS_OF)));
        when(mapper.selectAdminEnrollment(any(LocalDateTime.class))).thenReturn(List.of(
                new RoleAgentFactRows.AggregateRow("student_enrollment", "ACTIVE", 12, FIXTURE_AS_OF)));

        RoleAgentFactReader reader = new RoleAgentFactReader(mapper);
        RoleAgentToolRegistry tools = new RoleAgentToolRegistry(List.of(
                new CoachTheoryStatsTool(reader),
                new CoachTheoryWeaknessTool(reader),
                new CoachReadinessTool(reader),
                new SchoolCoachReviewsTool(reader),
                new SchoolStudentTheoryTool(reader),
                new SchoolEnrollmentFunnelTool(reader),
                new SchoolCoachLoadTool(reader),
                new AdminOnboardingTool(reader),
                new AdminEnrollmentTool(reader),
                new AdminDataQualityTool(reader),
                new AdminAiGovernanceTool(reader)));
        AiAgentProperties properties = enabledRoleAgents();
        AgentScopeResolver scopes = mock(AgentScopeResolver.class);
        SecurityUser coachA = user(101L, "COACH", 11L);
        SecurityUser coachA2 = user(102L, "COACH", 11L);
        SecurityUser coachB = user(201L, "COACH", 22L);
        SecurityUser schoolA = user(301L, "SCHOOL", 11L);
        SecurityUser schoolB = user(302L, "SCHOOL", 22L);
        SecurityUser admin = user(401L, "ADMIN", null);
        Map<Long, AgentScope> scopesByUser = new HashMap<>();
        scopesByUser.put(coachA.getId(), new AgentScope(
                RoleAgentType.COACH_TEACHING, 11L, 301L, "本人名下且同校的报名学员"));
        scopesByUser.put(coachA2.getId(), new AgentScope(
                RoleAgentType.COACH_TEACHING, 11L, 302L, "本人名下且同校的报名学员"));
        scopesByUser.put(coachB.getId(), new AgentScope(
                RoleAgentType.COACH_TEACHING, 22L, 401L, "本人名下且同校的报名学员"));
        scopesByUser.put(schoolA.getId(), new AgentScope(
                RoleAgentType.SCHOOL_OPERATION, 11L, null, "本驾校教练与报名学员"));
        scopesByUser.put(schoolB.getId(), new AgentScope(
                RoleAgentType.SCHOOL_OPERATION, 22L, null, "本驾校教练与报名学员"));
        scopesByUser.put(admin.getId(), new AgentScope(
                RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据（不含个人明细）"));
        when(scopes.resolve(any(SecurityUser.class))).thenAnswer(invocation ->
                scopesByUser.get(((SecurityUser) invocation.getArgument(0)).getId()));

        // Task 11：入口不再经过已退役的 Planner/Executor/Replanner，但事实读取仍然是
        // “该分析类型的固定工具集 + 服务端解析出的 Scope”。下面按执行服务完全相同的顺序
        // 逐工具读取并 merge，因此这条跨角色边界的证明依然针对生产路径。
        RoleAgentAnalysisResponse coachAResult = readFacts(tools, scopes.resolve(coachA),
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, 9001L);
        RoleAgentAnalysisResponse coachA2Result = readFacts(tools, scopes.resolve(coachA2),
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, 9002L);
        RoleAgentAnalysisResponse coachBResult = readFacts(tools, scopes.resolve(coachB),
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW, 9003L);
        RoleAgentAnalysisResponse schoolAResult = readFacts(tools, scopes.resolve(schoolA),
                RoleAgentAnalysisType.STUDENT_PROGRESS_RISK, 9004L);
        RoleAgentAnalysisResponse schoolBResult = readFacts(tools, scopes.resolve(schoolB),
                RoleAgentAnalysisType.STUDENT_PROGRESS_RISK, 9005L);
        RoleAgentAnalysisResponse adminResult = readFacts(tools, scopes.resolve(admin),
                RoleAgentAnalysisType.PLATFORM_PULSE, 9006L);

        assertThat(priorityNames(coachAResult)).containsExactly("A-学员-教练A")
                .doesNotContain("A-学员-教练B", "B-学员-教练B");
        assertThat(priorityNames(coachA2Result)).containsExactly("A-学员-教练B")
                .doesNotContain("A-学员-教练A", "B-学员-教练B");
        assertThat(priorityNames(coachBResult)).containsExactly("B-学员-教练B")
                .doesNotContain("A-学员-教练A", "A-学员-教练B");
        assertThat(priorityNames(schoolAResult)).containsExactlyInAnyOrder(
                "A-学员-教练A / 科目1", "A-学员-教练B / 科目1", "报名状态：待处理")
                .doesNotContain("B-学员-教练B");
        assertThat(priorityNames(schoolBResult)).containsExactlyInAnyOrder(
                "B-学员-教练B / 科目1", "报名状态：待处理")
                .doesNotContain("A-学员-教练A", "A-学员-教练B");
        // 用户 2026-09-20 决定：优先项在健康状态下也必须给出常规跟进项，管理员同样适用（评审 R11）。
        // 跨角色边界的**实质**判据没有放松：管理员优先项只能锚定平台聚合事实本身
        // （这里的对象是数量最大的 学员报名：正常），教练/驾校作用域的个人姓名
        // 一律不得出现；它也不是「达到阈值的异常」（情境仍是 HEALTHY）。
        // 用户 2026-09-20（R31）：聚合对象名走服务端中文展示映射，白名单判定未动
        //（facts 里的原始键名见下面 aggregates 的断言）。
        assertThat(priorityNames(adminResult))
                .containsExactly("学员报名：正常")
                .doesNotContain("A-学员-教练A", "A-学员-教练B", "B-学员-教练B");
        // 原来的 isEmpty() 是有信息量的断言的替代品：动作从优先项/建议派生，
        // 现在断言它**恰好**是那条锚定聚合事实的常规跟进建议（不是泛化的「复核异常」，
        // 也不会冒出「补充记录」这类没有事实依据的动作）。
        assertThat(adminResult.actions())
                .containsExactly("关注学员报名：正常，按常规节奏跟进周期复核");
        assertThat(adminResult.situation().status()).isEqualTo("HEALTHY");
        assertThat(adminResult.facts().aggregates()).extracting(
                aggregate -> aggregate.category() + "：" + aggregate.value())
                .containsExactlyInAnyOrder(
                        "school_onboarding：PENDING", "coach_onboarding：PENDING", "student_enrollment：ACTIVE")
                .doesNotContain("A-学员-教练A", "A-学员-教练B", "B-学员-教练B");

        ArgumentCaptor<Long> coachSchool = ArgumentCaptor.forClass(Long.class);
        ArgumentCaptor<Long> coachId = ArgumentCaptor.forClass(Long.class);
        verify(mapper, times(3)).selectCoachExamReadiness(
                coachSchool.capture(), coachId.capture(), any(LocalDateTime.class));
        assertThat(coachSchool.getAllValues()).containsExactlyInAnyOrder(11L, 11L, 22L);
        assertThat(coachId.getAllValues()).containsExactlyInAnyOrder(301L, 302L, 401L);

        ArgumentCaptor<Long> schoolId = ArgumentCaptor.forClass(Long.class);
        verify(mapper, times(2)).selectSchoolTheoryPractice(
                schoolId.capture(), any(LocalDateTime.class));
        assertThat(schoolId.getAllValues()).containsExactlyInAnyOrder(11L, 22L);
        verify(mapper, times(2)).selectSchoolEnrollmentStatus(
                schoolId.capture(), any(LocalDateTime.class));
        verify(mapper).selectAdminOnboarding(any(LocalDateTime.class));
        verify(mapper).selectAdminEnrollment(any(LocalDateTime.class));
    }

    /**
     * 走<strong>生产协作者</strong> {@link RoleAgentFactCollector} 读取事实（Task 11 fix round 1，
     * finding 8）：跨角色隔离的证明因此打在真实的生产循环上，而不是测试自己重写的一份副本上
     * （生产回归时副本测试照样是绿的）。
     */
    private RoleAgentAnalysisResponse readFacts(RoleAgentToolRegistry tools, AgentScope scope,
                                                RoleAgentAnalysisType analysis, long runId) {
        RoleAgentResultAssembler assembler = new RoleAgentResultAssembler();
        RoleAgentFactCollector.RoleFacts facts =
                new RoleAgentFactCollector(tools, assembler).collect(scope, analysis, 30);
        return assembler.assemble(runId, scope, analysis, facts.bundle(), List.of());
    }

    @Test
    void historyCannotCrossUserRoleOrAgentTypeBoundaries() {
        BizAiAgentRunMapper mapper = mock(BizAiAgentRunMapper.class);
        AiAgentRunService service = new AiAgentRunService(mapper, new AiHistoryJsonCodec(JSON));
        SecurityUser coachA = user(101L, "COACH", 11L);
        List<SecurityUser> identities = List.of(
                coachA,
                user(202L, "COACH", 11L),
                user(301L, "SCHOOL", 11L),
                user(101L, "SCHOOL", 11L));
        BizAiAgentRun mismatchedAgentType = runningRun(101L, "COACH", "SCHOOL_OPERATION");
        AtomicInteger detailCalls = new AtomicInteger();
        when(mapper.selectOne(any())).thenAnswer(invocation ->
                detailCalls.getAndIncrement() < identities.size() ? null : mismatchedAgentType);
        when(mapper.update(any(), any())).thenReturn(0);

        assertThatThrownBy(() -> service.list(coachA, "SCHOOL_OPERATION", 1, 20))
                .isInstanceOf(BusinessException.class)
                .hasMessage("当前角色无权访问该 Agent 类型");
        verify(mapper, never()).selectPage(any(Page.class), any());

        for (SecurityUser identity : identities) {
            assertThatThrownBy(() -> service.detail(identity, 9001L))
                    .isInstanceOf(BusinessException.class)
                    .hasMessage("Agent 运行不存在或无权访问");
        }
        assertThatThrownBy(() -> service.detail(coachA, 9001L))
                .isInstanceOf(BusinessException.class)
                .hasMessage("当前角色无权访问该 Agent 类型");

        ArgumentCaptor<LambdaQueryWrapper<BizAiAgentRun>> queries =
                ArgumentCaptor.forClass(LambdaQueryWrapper.class);
        verify(mapper, times(identities.size() + 1)).selectOne(queries.capture());
        for (LambdaQueryWrapper<BizAiAgentRun> query : queries.getAllValues()) {
            String normalizedSql = query.getSqlSegment()
                    .toLowerCase(Locale.ROOT)
                    .replace("_", "");
            assertThat(normalizedSql)
                    .as("history query must bind both user and role ownership")
                    .contains("userid", "rolecode");
        }
        for (int i = 0; i < identities.size(); i++) {
            SecurityUser identity = identities.get(i);
            LambdaQueryWrapper<BizAiAgentRun> query = queries.getAllValues().get(i);
            assertThat(query.getParamNameValuePairs().values())
                    .contains(identity.getId(), identity.getRoleCode());
        }
    }

    @Test
    void roleToolsDependOnlyOnTheReadOnlyFactReader() {
        for (Class<? extends RoleAgentTool> toolType : List.of(
                CoachRoleAgentTool.class, SchoolRoleAgentTool.class, AdminRoleAgentTool.class)) {
            List<Field> dependencies = Arrays.stream(toolType.getDeclaredFields())
                    .filter(field -> !field.isSynthetic())
                    .toList();
            assertThat(dependencies).as(toolType.getSimpleName()).hasSize(1);
            assertThat(dependencies.get(0).getType())
                    .as(toolType.getSimpleName())
                    .isEqualTo(RoleAgentFactReader.class);
        }
    }

    @Test
    void parserRejectsWriteLikeFieldsBeforeRuntime() throws Exception {
        RoleAgentRequestParser parser = new RoleAgentRequestParser();
        for (String writeField : List.of("approve", "schedule", "notify", "assign", "changeStatus")) {
            ObjectNode payload = JSON.createObjectNode()
                    .put("analysisType", "STUDENT_RISK_REVIEW")
                    .put("periodDays", 30)
                    .put(writeField, true);

            assertThatThrownBy(() -> parser.parse(payload))
                    .as("field %s", writeField)
                    .isInstanceOf(BusinessException.class)
                    .hasMessageContaining("字段");
        }
    }

    @Test
    void serializedSnapshotsContainOnlyPublicFactsControlledFailureAndApprovedCitationIds() throws Exception {
        RoleAgentFactRows.CoachStudentRiskRow row = student("A-学员-教练A");
        RoleAgentFactBundle facts = new RoleAgentFactBundle(
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                List.of(row), List.of(), List.of(), List.of("数据截至测试时点"), row.dataAsOf());
        RoleAgentAnalysisRequest request = new RoleAgentAnalysisRequest(
                "STUDENT_RISK_REVIEW", 30, "近期风险");
        AiAgentToolTrace trace = new AiAgentToolTrace("COACH_FACTS", "SUCCEEDED", null);
        RoleAgentAnalysisResponse base = new RoleAgentResultAssembler().assemble(
                9001L,
                new AgentScope(RoleAgentType.COACH_TEACHING, 11L, 301L,
                        "本人名下且同校的报名学员"),
                RoleAgentAnalysisType.STUDENT_RISK_REVIEW,
                facts,
                List.of(trace));
        RoleAgentAnalysisResponse response = new RoleAgentResultAssembler().withNarrative(
                base, base.summary(), false, null,
                List.of(new AiSource("question:42", 42L, 1, "交通标志", 0.91f)));
        response = new RoleAgentAnalysisResponse(
                response.runId(), response.agentType(), response.analysisType(), response.resultState(),
                response.degraded(), response.scopeLabel(), FIXTURE_AS_OF, response.summary(),
                response.priorities(), response.recommendations(), response.dataCaveats(),
                response.sources(), response.steps(), response.situation(), response.facts(),
                response.coverage(), response.warnings());

        String requestJson = JSON.writeValueAsString(request);
        String factsJson = JSON.writeValueAsString(facts);
        String responseJson = JSON.writeValueAsString(response);
        String traceJson = JSON.writeValueAsString(List.of(trace));
        List<String> persistedSnapshots = persistedRunSnapshots(request, response);
        String failureJson = persistedSnapshots.get(0);
        String completeJson = persistedSnapshots.get(1);

        assertThat(requestJson).contains("analysisType", "periodDays", "focus");
        assertThat(responseJson).contains("runId", "questionId", "9001", "42", "situation", "RISK");
        assertThat(traceJson).contains("COACH_FACTS", "SUCCEEDED");
        assertThat(failureJson).contains(
                "requestJson", "resultJson", "toolTraceJson", "errorType", "errorMessage",
                "TIMEOUT", "角色 Agent 执行超时");
        assertThat(completeJson).contains(
                "requestJson", "resultJson", "toolTraceJson", "SUCCEEDED");
        JsonNode failureTree = JSON.readTree(failureJson);
        JsonNode completeTree = JSON.readTree(completeJson);
        assertThat(failureTree.path("requestJson").path("analysisType").asText())
                .isEqualTo("STUDENT_RISK_REVIEW");
        assertThat(failureTree.path("resultJson").isNull()).isTrue();
        assertThat(failureTree.path("toolTraceJson").isArray()).isTrue();
        assertThat(completeTree.path("requestJson").path("periodDays").asInt())
                .isEqualTo(30);
        assertThat(completeTree.path("resultJson").path("analysisType").asText())
                .isEqualTo("STUDENT_RISK_REVIEW");
        assertThat(completeTree.path("toolTraceJson").isArray()).isTrue();
        for (String snapshot : List.of(
                requestJson, factsJson, responseJson, traceJson, failureJson, completeJson)) {
            assertThat(normalizedFieldNames(JSON.readTree(snapshot)))
                    .doesNotContainAnyElementsOf(FORBIDDEN_FIELDS);
            for (String forbiddenValue : FORBIDDEN_VALUES) {
                assertThat(snapshot).doesNotContain(forbiddenValue);
            }
        }
        assertThat(normalizedFieldNames(JSON.readTree(responseJson)))
                .contains("runid", "questionid")
                .doesNotContain("action", "command", "approve", "schedule", "notify", "assign");
        assertThat(normalizedFieldNames(JSON.readTree(failureJson)))
                .contains("status", "errortype", "errormessage", "requestjson", "resultjson", "tooltracejson");
        assertThat(normalizedFieldNames(JSON.readTree(completeJson)))
                .contains("status", "requestjson", "resultjson", "tooltracejson");
    }

    private List<String> persistedRunSnapshots(
            RoleAgentAnalysisRequest request,
            RoleAgentAnalysisResponse response) throws Exception {
        BizAiAgentRunMapper mapper = mock(BizAiAgentRunMapper.class);
        AiAgentRunService service = new AiAgentRunService(mapper, new AiHistoryJsonCodec(JSON));
        Map<Long, BizAiAgentRun> persistedRows = new HashMap<>();
        AtomicInteger nextId = new AtomicInteger(0);
        AtomicReference<BizAiAgentRun> currentRow = new AtomicReference<>();
        when(mapper.insert(any())).thenAnswer(invocation -> {
            BizAiAgentRun row = invocation.getArgument(0);
            long id = 9100L + nextId.incrementAndGet();
            row.setId(id);
            persistedRows.put(id, row);
            return 1;
        });
        when(mapper.selectOne(any())).thenAnswer(invocation -> currentRow.get());
        when(mapper.update(any(), any(LambdaUpdateWrapper.class))).thenAnswer(invocation -> {
            BizAiAgentRun patch = invocation.getArgument(0);
            BizAiAgentRun row = currentRow.get();
            if (row == null) {
                return 0;
            }
            mergePersistedPatch(row, patch);
            return 1;
        });

        SecurityUser fixtureUser = user(101L, "COACH", 11L);
        Map<String, Object> requestPayload = Map.of(
                "analysisType", request.analysisType(),
                "periodDays", request.periodDays(),
                "focus", request.focus());
        long failedRunId = service.start(
                fixtureUser, "COACH_TEACHING", "学员风险分析", requestPayload, 15_000L);
        currentRow.set(persistedRows.get(failedRunId));
        service.fail(
                fixtureUser,
                failedRunId,
                "TIMEOUT",
                "角色 Agent 执行超时",
                List.of(new AiAgentToolTrace("COACH_FACTS", "FAILED", "事实读取失败")));
        String failureJson = serializedPersistedRun(persistedRows.get(failedRunId));

        long completeRunId = service.start(
                fixtureUser, "COACH_TEACHING", "学员风险分析", requestPayload, 15_000L);
        currentRow.set(persistedRows.get(completeRunId));
        service.complete(
                fixtureUser,
                completeRunId,
                response,
                List.of(new AiAgentToolTrace("COACH_FACTS", "SUCCEEDED", null)),
                false,
                response.summary());
        String completeJson = serializedPersistedRun(persistedRows.get(completeRunId));
        return List.of(failureJson, completeJson);
    }

    private void mergePersistedPatch(BizAiAgentRun target, BizAiAgentRun patch) {
        if (patch.getResultJson() != null) {
            target.setResultJson(patch.getResultJson());
        }
        if (patch.getToolTraceJson() != null) {
            target.setToolTraceJson(patch.getToolTraceJson());
        }
        if (patch.getStatus() != null) {
            target.setStatus(patch.getStatus());
        }
        if (patch.getDegraded() != null) {
            target.setDegraded(patch.getDegraded());
        }
        if (patch.getSummary() != null) {
            target.setSummary(patch.getSummary());
        }
        if (patch.getErrorType() != null) {
            target.setErrorType(patch.getErrorType());
        }
        if (patch.getErrorMessage() != null) {
            target.setErrorMessage(patch.getErrorMessage());
        }
        if (patch.getCompletedAt() != null) {
            target.setCompletedAt(patch.getCompletedAt());
        }
        if (patch.getDurationMs() != null) {
            target.setDurationMs(patch.getDurationMs());
        }
        if (patch.getUpdateTime() != null) {
            target.setUpdateTime(patch.getUpdateTime());
        }
    }

    private String serializedPersistedRun(BizAiAgentRun persisted) throws Exception {
        ObjectNode snapshot = JSON.createObjectNode();
        snapshot.put("status", persisted.getStatus());
        snapshot.put("errorType", persisted.getErrorType());
        snapshot.put("errorMessage", persisted.getErrorMessage());
        snapshot.put("summary", persisted.getSummary());
        snapshot.set("requestJson", nullableTree(persisted.getRequestJson()));
        snapshot.set("resultJson", nullableTree(persisted.getResultJson()));
        snapshot.set("toolTraceJson", nullableTree(persisted.getToolTraceJson()));
        return JSON.writeValueAsString(snapshot);
    }

    private JsonNode nullableTree(String value) throws Exception {
        return value == null ? JSON.getNodeFactory().nullNode() : JSON.readTree(value);
    }

    private Set<String> normalizedFieldNames(JsonNode node) {
        Set<String> names = new java.util.LinkedHashSet<>();
        collectFieldNames(node, names);
        return names;
    }

    private void collectFieldNames(JsonNode node, Set<String> names) {
        if (node == null) {
            return;
        }
        if (node.isObject()) {
            node.fields().forEachRemaining(field -> {
                names.add(field.getKey().replaceAll("[^A-Za-z0-9]", "").toLowerCase(Locale.ROOT));
                collectFieldNames(field.getValue(), names);
            });
        } else if (node.isArray()) {
            node.elements().forEachRemaining(element -> collectFieldNames(element, names));
        }
    }

    private List<String> priorityNames(RoleAgentAnalysisResponse response) {
        return response.priorities().stream().map(RoleAgentPriority::displayName).toList();
    }

    private AiAgentProperties enabledRoleAgents() {
        AiAgentProperties properties = new AiAgentProperties();
        properties.setMaxExecutionMillis(15_000L);
        properties.setMaxToolCalls(6);
        properties.getRoleAgents().setEnabled(true);
        properties.getRoleAgents().setCoachEnabled(true);
        properties.getRoleAgents().setSchoolEnabled(true);
        properties.getRoleAgents().setAdminEnabled(true);
        return properties;
    }

    private RoleAgentFactRows.CoachStudentRiskRow student(String name) {
        return new RoleAgentFactRows.CoachStudentRiskRow(
                name, 2, null, LocalDate.of(2026, 8, 19),
                "SUBJECT2", 55, "PENDING", true, FIXTURE_AS_OF);
    }

    private RoleAgentFactRows.TheoryPracticeRow theory(String name) {
        return new RoleAgentFactRows.TheoryPracticeRow(
                name, 1, 2, new BigDecimal("55.0"), 55,
                new BigDecimal("50.0"), 2, FIXTURE_AS_OF, FIXTURE_AS_OF);
    }

    private SecurityUser user(Long id, String role, Long schoolId) {
        return new SecurityUser(id, "fixture-" + id, "", role, schoolId, true);
    }

    private BizAiAgentRun runningRun(Long userId, String roleCode, String agentType) {
        BizAiAgentRun row = new BizAiAgentRun();
        row.setId(9001L);
        row.setUserId(userId);
        row.setRoleCode(roleCode);
        row.setAgentType(agentType);
        row.setTitle("fixture");
        row.setStatus("RUNNING");
        row.setDegraded(false);
        row.setStartedAt(FIXTURE_AS_OF);
        row.setExpiresAt(FIXTURE_AS_OF.plusHours(1));
        row.setRequestJson("{\"analysisType\":\"STUDENT_RISK_REVIEW\",\"periodDays\":30}");
        row.setToolTraceJson("[]");
        return row;
    }
}

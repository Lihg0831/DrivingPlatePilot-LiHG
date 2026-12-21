package com.jiakao.ydt.ai.chatagent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.coach.CoachStudentDetailCollector;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactBundle;
import com.jiakao.ydt.agent.role.facts.RoleAgentFactRows;
import com.jiakao.ydt.agent.role.model.RoleAgentAnalysisType;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.scope.AgentScopeResolver;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolContext;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.school.SchoolCoachMonitorEngine;
import com.jiakao.ydt.agent.school.SchoolCoachQualityCollector;
import com.jiakao.ydt.agent.tool.DrivingAgentToolContext;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProgressContextTool;
import com.jiakao.ydt.agent.tool.StudentQuestionActionTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.ai.AiRoleContextService;
import com.jiakao.ydt.config.AiRagProperties;
import com.jiakao.ydt.config.RagProperties;
import com.jiakao.ydt.dto.AiSource;
import com.jiakao.ydt.dto.CoachRankCardVO;
import com.jiakao.ydt.dto.ReviewPublicVO;
import com.jiakao.ydt.dto.SchoolPublicCardVO;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.BizQuestionAction;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizExamVenueMapper;
import com.jiakao.ydt.mapper.BizQuestionActionMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.rag.dto.RagSearchItem;
import com.jiakao.ydt.rag.dto.RagSearchRequest;
import com.jiakao.ydt.rag.dto.RagSearchResponse;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.rag.service.RagSearchService;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.QuestionQueryService;
import com.jiakao.ydt.service.ReviewQueryService;
import com.jiakao.ydt.service.SchoolQueryService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HomeChatToolCatalogAndRepoTest {

    private static final Set<String> FORBIDDEN_SCHEMA_FIELDS = Set.of(
            "userid", "studentid", "coachid", "schoolid", "rolecode", "id", "sql");

    private final ObjectMapper objectMapper = new ObjectMapper();

    private HomeChatToolCatalog catalog;
    private SchoolQueryService schoolQueryService;
    private SysCoachMapper coachMapper;
    private ReviewQueryService reviewQueryService;
    private AiRoleContextService roleContextService;
    private WrongBookTool wrongBookTool;
    private MockExamStatsTool mockExamStatsTool;
    private StudentProgressContextTool studentProgressContextTool;
    private StudentQuestionActionTool studentQuestionActionTool;
    private QuestionQueryService questionQueryService;
    private BizQuestionActionMapper questionActionMapper;
    private BizAppointmentMapper appointmentMapper;
    private BizTrainingMapper trainingMapper;
    private BizExamRegistrationMapper examRegistrationMapper;
    private BizExamVenueMapper examVenueMapper;
    private SysStudentMapper studentMapper;
    private CoachStudentDetailCollector coachStudentDetailCollector;
    private CoachStudentMonitorEngine coachStudentMonitorEngine;
    private SchoolCoachQualityCollector schoolCoachQualityCollector;
    private SchoolCoachMonitorEngine schoolCoachMonitorEngine;
    private AgentScopeResolver agentScopeResolver;
    private RoleAgentToolRegistry roleAgentToolRegistry;
    private RagContextAssembler ragContextAssembler;
    private HomeChatReadRepository repository;

    @BeforeEach
    void setUp() {
        catalog = new HomeChatToolCatalog();
        schoolQueryService = mock(SchoolQueryService.class);
        coachMapper = mock(SysCoachMapper.class);
        reviewQueryService = mock(ReviewQueryService.class);
        roleContextService = mock(AiRoleContextService.class);
        wrongBookTool = mock(WrongBookTool.class);
        mockExamStatsTool = mock(MockExamStatsTool.class);
        studentProgressContextTool = mock(StudentProgressContextTool.class);
        studentQuestionActionTool = mock(StudentQuestionActionTool.class);
        questionQueryService = mock(QuestionQueryService.class);
        questionActionMapper = mock(BizQuestionActionMapper.class);
        appointmentMapper = mock(BizAppointmentMapper.class);
        trainingMapper = mock(BizTrainingMapper.class);
        examRegistrationMapper = mock(BizExamRegistrationMapper.class);
        examVenueMapper = mock(BizExamVenueMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        coachStudentDetailCollector = mock(CoachStudentDetailCollector.class);
        coachStudentMonitorEngine = new CoachStudentMonitorEngine();
        schoolCoachQualityCollector = mock(SchoolCoachQualityCollector.class);
        schoolCoachMonitorEngine = new SchoolCoachMonitorEngine();
        agentScopeResolver = mock(AgentScopeResolver.class);
        roleAgentToolRegistry = mock(RoleAgentToolRegistry.class);
        ragContextAssembler = mock(RagContextAssembler.class);

        repository = new HomeChatReadRepository(
                objectMapper,
                schoolQueryService,
                coachMapper,
                reviewQueryService,
                roleContextService,
                wrongBookTool,
                mockExamStatsTool,
                studentProgressContextTool,
                studentQuestionActionTool,
                questionQueryService,
                questionActionMapper,
                appointmentMapper,
                trainingMapper,
                examRegistrationMapper,
                examVenueMapper,
                studentMapper,
                coachStudentDetailCollector,
                coachStudentMonitorEngine,
                schoolCoachQualityCollector,
                schoolCoachMonitorEngine,
                agentScopeResolver,
                roleAgentToolRegistry,
                ragContextAssembler);
    }

    @Test
    void catalogDeclaresExactlyThirteenReadOnlyToolsWithStrictSchemasAndZeroIdentityFields() throws Exception {
        List<HomeChatToolDefinition> all = catalog.all();
        assertThat(all).hasSize(13);
        assertThat(all).extracting(HomeChatToolDefinition::name).containsExactlyInAnyOrder(
                HomeChatToolCatalog.SEARCH_DRIVING_KNOWLEDGE,
                HomeChatToolCatalog.QUERY_PUBLIC_SCHOOLS,
                HomeChatToolCatalog.QUERY_PUBLIC_COACHES_AND_REVIEWS,
                HomeChatToolCatalog.GET_MY_STUDENT_PROFILE,
                HomeChatToolCatalog.GET_MY_WRONG_BOOK,
                HomeChatToolCatalog.GET_MY_MOCK_EXAM_STATS,
                HomeChatToolCatalog.GET_MY_LEARNING_PROGRESS,
                HomeChatToolCatalog.GET_MY_QUESTION_ACTIONS,
                HomeChatToolCatalog.GET_COACH_TEACHING_OVERVIEW,
                HomeChatToolCatalog.GET_COACH_SCHEDULE_AND_STUDENTS,
                HomeChatToolCatalog.GET_SCHOOL_OPERATIONS_OVERVIEW,
                HomeChatToolCatalog.GET_SCHOOL_COACH_QUALITY,
                HomeChatToolCatalog.GET_ADMIN_PLATFORM_METRICS);

        for (HomeChatToolDefinition def : all) {
            JsonNode schema = objectMapper.readTree(def.inputSchema());
            assertThat(schema.path("type").asText()).isEqualTo("object");
            assertThat(schema.path("additionalProperties").asBoolean(true)).isFalse();
            JsonNode props = schema.path("properties");
            props.fieldNames().forEachRemaining(field -> {
                String norm = field.toLowerCase().replaceAll("[^a-z0-9]", "");
                assertThat(FORBIDDEN_SCHEMA_FIELDS)
                        .as("Tool %s must not expose identity/SQL parameter %s", def.name(), field)
                        .doesNotContain(norm);
            });
            assertThat(def.dataSourceLabel()).isNotBlank().doesNotContain(def.name()).doesNotContain("biz_").doesNotContain("sys_");
            assertThat(def.statusLabel()).isNotBlank().doesNotContain(def.name()).doesNotContain("biz_").doesNotContain("sys_");
        }
    }

    @Test
    void allowedForStrictlyEnforcesFiveRoleMatrixAndRejectsUnknownOrDisabled() {
        assertThat(catalog.allowedFor(null)).extracting(HomeChatToolDefinition::name).containsExactlyInAnyOrder(
                HomeChatToolCatalog.SEARCH_DRIVING_KNOWLEDGE,
                HomeChatToolCatalog.QUERY_PUBLIC_SCHOOLS,
                HomeChatToolCatalog.QUERY_PUBLIC_COACHES_AND_REVIEWS);

        SecurityUser student = new SecurityUser(11L, "stu", "", "STUDENT", 1L, true);
        assertThat(catalog.allowedFor(student)).hasSize(8)
                .extracting(HomeChatToolDefinition::name)
                .contains(
                        HomeChatToolCatalog.SEARCH_DRIVING_KNOWLEDGE,
                        HomeChatToolCatalog.GET_MY_STUDENT_PROFILE,
                        HomeChatToolCatalog.GET_MY_WRONG_BOOK,
                        HomeChatToolCatalog.GET_MY_MOCK_EXAM_STATS,
                        HomeChatToolCatalog.GET_MY_LEARNING_PROGRESS,
                        HomeChatToolCatalog.GET_MY_QUESTION_ACTIONS)
                .doesNotContain(
                        HomeChatToolCatalog.GET_COACH_TEACHING_OVERVIEW,
                        HomeChatToolCatalog.GET_SCHOOL_OPERATIONS_OVERVIEW,
                        HomeChatToolCatalog.GET_ADMIN_PLATFORM_METRICS);

        SecurityUser coach = new SecurityUser(21L, "coach", "", "COACH", 1L, true);
        assertThat(catalog.allowedFor(coach)).hasSize(5)
                .extracting(HomeChatToolDefinition::name)
                .contains(HomeChatToolCatalog.GET_COACH_TEACHING_OVERVIEW, HomeChatToolCatalog.GET_COACH_SCHEDULE_AND_STUDENTS)
                .doesNotContain(HomeChatToolCatalog.GET_MY_WRONG_BOOK, HomeChatToolCatalog.GET_SCHOOL_COACH_QUALITY);

        SecurityUser school = new SecurityUser(31L, "school", "", "SCHOOL", 1L, true);
        assertThat(catalog.allowedFor(school)).hasSize(5)
                .extracting(HomeChatToolDefinition::name)
                .contains(HomeChatToolCatalog.GET_SCHOOL_OPERATIONS_OVERVIEW, HomeChatToolCatalog.GET_SCHOOL_COACH_QUALITY)
                .doesNotContain(HomeChatToolCatalog.GET_ADMIN_PLATFORM_METRICS);

        SecurityUser admin = new SecurityUser(41L, "admin", "", "ADMIN", null, true);
        assertThat(catalog.allowedFor(admin)).hasSize(4)
                .extracting(HomeChatToolDefinition::name)
                .contains(HomeChatToolCatalog.GET_ADMIN_PLATFORM_METRICS)
                .doesNotContain(HomeChatToolCatalog.GET_MY_WRONG_BOOK, HomeChatToolCatalog.GET_COACH_TEACHING_OVERVIEW);

        assertThat(catalog.allowedFor(new SecurityUser(99L, "x", "", "HACKER", null, true))).isEmpty();
        assertThat(catalog.allowedFor(new SecurityUser(12L, "disabled", "", "STUDENT", 1L, false))).isEmpty();
    }

    @Test
    void readRepositoryFiltersPublicSchoolsAndCoachesReviewsWithRedaction() throws Exception {
        SchoolPublicCardVO wuhanCheap = new SchoolPublicCardVO();
        wuhanCheap.setId(1L);
        wuhanCheap.setName("武汉兰剑驾校");
        wuhanCheap.setCity("武汉市");
        wuhanCheap.setAddress("江夏区藏龙岛");
        wuhanCheap.setPriceC1(new BigDecimal("2980"));
        wuhanCheap.setPriceC2(new BigDecimal("3380"));
        wuhanCheap.setRatingAvg(new BigDecimal("4.9"));
        wuhanCheap.setRatingCount(28L);

        SchoolPublicCardVO beijingSchool = new SchoolPublicCardVO();
        beijingSchool.setId(2L);
        beijingSchool.setName("北京畅通驾校");
        beijingSchool.setCity("北京市");
        beijingSchool.setPriceC1(new BigDecimal("4500"));
        beijingSchool.setRatingAvg(new BigDecimal("4.7"));
        beijingSchool.setRatingCount(12L);

        when(schoolQueryService.publicRankings()).thenReturn(List.of(beijingSchool, wuhanCheap));

        HomeChatReadRepository.ReadResult schoolResult = repository.execute(
                HomeChatToolCatalog.QUERY_PUBLIC_SCHOOLS,
                null,
                objectMapper.readTree("{\"city\":\"武汉\",\"sortBy\":\"price_c1\",\"limit\":5}"),
                LocalDateTime.of(2026, 12, 20, 12, 0),
                null);

        assertThat(schoolResult.payload()).contains("武汉兰剑驾校").contains("2980").doesNotContain("北京畅通驾校");

        CoachRankCardVO coachCard = new CoachRankCardVO();
        coachCard.setCoachId(10L);
        coachCard.setCoachName("杨帆");
        coachCard.setSchoolName("武汉兰剑驾校");
        coachCard.setRatingAvg(new BigDecimal("5.0"));
        coachCard.setRatingCount(12L);
        when(coachMapper.selectCoachPublicRankings()).thenReturn(List.of(coachCard));

        ReviewPublicVO review = new ReviewPublicVO();
        review.setSchoolName("武汉兰剑驾校");
        review.setCoachName("杨帆");
        review.setCoachStars(5);
        review.setSchoolStars(5);
        review.setReviewerLabel("张**");
        review.setContent("杨教练很耐心，联系我13812345678");
        when(reviewQueryService.recentPublic(anyInt())).thenReturn(List.of(review));

        HomeChatReadRepository.ReadResult reviewResult = repository.execute(
                HomeChatToolCatalog.QUERY_PUBLIC_COACHES_AND_REVIEWS,
                null,
                objectMapper.readTree("{\"schoolName\":\"兰剑\",\"limit\":5}"),
                LocalDateTime.of(2026, 12, 20, 12, 0),
                null);

        assertThat(reviewResult.payload()).contains("杨帆").contains("张**").doesNotContain("13812345678");
    }

    @Test
    void readRepositoryStudentWrongBookBindsServerUserIdAndReturnsBoundedSummary() throws Exception {
        SecurityUser student = new SecurityUser(77L, "stu77", "", "STUDENT", 1L, true);
        WrongBookTool.Item item = new WrongBookTool.Item(
                1001L, "驾驶机动车在高速公路遇到能见度低于50米时最高车速不得超过多少？", "高速公路安全驾驶", 1, 3,
                LocalDateTime.of(2026, 12, 19, 10, 0));
        WrongBookTool.Result wrongResult = new WrongBookTool.Result(
                1, 5, 11, List.of(item),
                Map.of("高速公路安全驾驶", 3, "交通标志", 2),
                Map.of("单选题", 5),
                2, Map.of("高速公路安全驾驶", 2), LocalDateTime.of(2026, 12, 19, 10, 0));
        when(wrongBookTool.execute(any(DrivingAgentToolContext.class))).thenReturn(wrongResult);

        BizQuestion q = new BizQuestion();
        q.setId(1001L);
        q.setSubject(1);
        q.setTitle(item.title());
        q.setAnswer("A");
        q.setAnalysis("能见度小于50米时，车速不得超过每小时20公里，并从最近出口尽快驶离高速公路。");
        q.setChapter("高速公路安全驾驶");
        when(questionQueryService.mapByIds(List.of(1001L))).thenReturn(Map.of(1001L, q));

        HomeChatReadRepository.ReadResult result = repository.execute(
                HomeChatToolCatalog.GET_MY_WRONG_BOOK,
                student,
                objectMapper.readTree("{\"subject\":1,\"onlyStubborn\":true,\"limit\":5}"),
                LocalDateTime.of(2026, 12, 20, 12, 0),
                1);

        ArgumentCaptor<DrivingAgentToolContext> ctxCaptor = ArgumentCaptor.forClass(DrivingAgentToolContext.class);
        verify(wrongBookTool).execute(ctxCaptor.capture());
        assertThat(ctxCaptor.getValue().userId()).isEqualTo(77L);
        assertThat(result.payload()).contains("高速公路安全驾驶").contains("每小时20公里");
        assertThat(result.payload().length()).isLessThanOrEqualTo(1500);
    }

    @Test
    void readRepositoryCoachAndAdminEnforceServerScopeAndRedactSensitiveData() throws Exception {
        SecurityUser coachUser = new SecurityUser(21L, "coach21", "", "COACH", 5L, true);
        AgentScope coachScope = new AgentScope(RoleAgentType.COACH_TEACHING, 5L, 88L, "本人名下且同校的报名学员");
        when(agentScopeResolver.resolve(coachUser)).thenReturn(coachScope);

        CoachStudentDetailFacts.StudentPortrait portrait = new CoachStudentDetailFacts.StudentPortrait(
                301L, 401L, "李明13900001111", 2, LocalDate.of(2026, 10, 1),
                new CoachStudentDetailFacts.SubjectMockStats(1, 3, 82.0, 80, 33.3, 12, 4, LocalDateTime.of(2026, 12, 18, 9, 0)),
                CoachStudentDetailFacts.SubjectMockStats.empty(4),
                List.of(), "", 0, 0, "", "", null, null, "SUBJECT2", LocalDate.of(2026, 12, 25),
                2, 3.0, 2, 0, 4, 6.0, 85.0, LocalDate.of(2026, 12, 18), 1,
                LocalDateTime.of(2026, 12, 22, 10, 0), 2);
        CoachStudentDetailFacts.Snapshot snapshot = new CoachStudentDetailFacts.Snapshot(
                5L, 88L, 21L, 14, LocalDateTime.of(2026, 12, 20, 12, 0), List.of(portrait));
        when(coachStudentDetailCollector.collectForCoach(eq(5L), eq(88L), eq(21L), eq(14), any()))
                .thenReturn(snapshot);

        BizAppointment appt = new BizAppointment();
        appt.setId(901L);
        appt.setSchoolId(5L);
        appt.setCoachId(88L);
        appt.setStudentId(301L);
        appt.setSubjectType("SUBJECT2");
        appt.setAppointmentTime(LocalDateTime.of(2026, 12, 22, 10, 0));
        appt.setStatus("BOOKED");
        appt.setRemark("身份证420106199901011234请带好");
        when(appointmentMapper.selectList(any())).thenReturn(List.of(appt));

        HomeChatReadRepository.ReadResult coachRes = repository.execute(
                HomeChatToolCatalog.GET_COACH_SCHEDULE_AND_STUDENTS,
                coachUser,
                objectMapper.readTree("{\"days\":14}"),
                LocalDateTime.of(2026, 12, 20, 12, 0),
                null);

        assertThat(coachRes.payload()).contains("李明").doesNotContain("13900001111").doesNotContain("420106199901011234");

        // Admin metrics
        SecurityUser adminUser = new SecurityUser(1L, "admin", "", "ADMIN", null, true);
        AgentScope adminScope = new AgentScope(RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据");
        when(agentScopeResolver.resolve(adminUser)).thenReturn(adminScope);
        RoleAgentFactBundle adminBundle = new RoleAgentFactBundle(
                RoleAgentAnalysisType.PLATFORM_PULSE,
                List.of(),
                List.of(),
                List.of(new RoleAgentFactRows.AggregateRow("school_total", "驾校总数", 12L, LocalDateTime.of(2026, 12, 20, 12, 0))),
                List.of(),
                List.of(),
                List.of("biz_enrollment 无异常"),
                LocalDateTime.of(2026, 12, 20, 12, 0));
        when(roleAgentToolRegistry.execute(eq("ADMIN_FACTS"), any(RoleAgentToolContext.class))).thenReturn(adminBundle);

        HomeChatReadRepository.ReadResult adminRes = repository.execute(
                HomeChatToolCatalog.GET_ADMIN_PLATFORM_METRICS,
                adminUser,
                objectMapper.readTree("{\"focus\":\"overview\",\"days\":30}"),
                LocalDateTime.of(2026, 12, 20, 12, 0),
                null);

        assertThat(adminRes.payload()).contains("驾校总数").contains("12").doesNotContain("biz_enrollment");

        // RAG tool propagates AiSource and ragUnavailable cleanly
        AiSource source = new AiSource("q-1", 101L, 1, "交通标志", 0.92f);
        when(ragContextAssembler.assembleForTool("高速能见度50米", 1))
                .thenReturn(new RagContextAssembler.RagContext("[题库证据 1] 最高20km/h", 1, List.of(source), false));
        HomeChatReadRepository.ReadResult ragRes = repository.execute(
                HomeChatToolCatalog.SEARCH_DRIVING_KNOWLEDGE,
                null,
                objectMapper.readTree("{\"query\":\"高速能见度50米\",\"subject\":1}"),
                LocalDateTime.of(2026, 12, 20, 12, 0),
                1);
        assertThat(ragRes.ragSources()).containsExactly(source);
        assertThat(ragRes.ragUnavailable()).isFalse();
        assertThat(ragRes.payload()).contains("最高20km/h");
    }

    @Test
    void searchDrivingKnowledgeBypassesLegacyKeywordGateWhenSubjectOmitted() throws Exception {
        AiRagProperties aiRagProps = new AiRagProperties();
        aiRagProps.setEnabled(true);
        RagProperties ragProps = new RagProperties();
        RagSearchService searchService = mock(RagSearchService.class);
        when(searchService.search(any(RagSearchRequest.class)))
                .thenReturn(new RagSearchResponse("闯红灯扣几分", null, 5, List.of(
                        new RagSearchItem("doc-red", 501L, 1, 1, "交通违法", "闯红灯一次记6分，罚款200元。", Map.of(), 0.95f))));
        RagContextAssembler realAssembler = new RagContextAssembler(aiRagProps, ragProps, searchService);
        HomeChatReadRepository repoWithRealRag = new HomeChatReadRepository(
                objectMapper, schoolQueryService, coachMapper, reviewQueryService, roleContextService,
                wrongBookTool, mockExamStatsTool, studentProgressContextTool, studentQuestionActionTool,
                questionQueryService, questionActionMapper, appointmentMapper, trainingMapper,
                examRegistrationMapper, examVenueMapper, studentMapper, coachStudentDetailCollector,
                coachStudentMonitorEngine, schoolCoachQualityCollector, schoolCoachMonitorEngine,
                agentScopeResolver, roleAgentToolRegistry, realAssembler);

        HomeChatReadRepository.ReadResult res = repoWithRealRag.execute(
                HomeChatToolCatalog.SEARCH_DRIVING_KNOWLEDGE,
                null,
                objectMapper.readTree("{\"query\":\"闯红灯扣几分\"}"),
                LocalDateTime.of(2026, 12, 20, 12, 0),
                null);

        assertThat(res.ragSources()).hasSize(1);
        assertThat(res.payload()).contains("一次记6分");
    }

    @Test
    void coachOverviewProjectsTheoryPracticeSchoolHandlesNullCoachNameAndQuestionActionsSupportsSubject4() throws Exception {
        // Coach focus=theory projects bundle.theoryPractice() instead of always-empty aggregates
        SecurityUser coachUser = new SecurityUser(21L, "coach21", "", "COACH", 5L, true);
        AgentScope coachScope = new AgentScope(RoleAgentType.COACH_TEACHING, 5L, 88L, "本人名下");
        when(agentScopeResolver.resolve(coachUser)).thenReturn(coachScope);
        RoleAgentFactRows.TheoryPracticeRow theoryRow = new RoleAgentFactRows.TheoryPracticeRow(
                301L, "张学员", 1, 4L, new BigDecimal("82.5"), 78, new BigDecimal("25.0"),
                15L, 8L, List.of(5, 3), LocalDateTime.of(2026, 12, 19, 10, 0), LocalDateTime.of(2026, 12, 20, 12, 0));
        when(roleAgentToolRegistry.execute(eq("COACH_THEORY_WEAKNESS"), any(RoleAgentToolContext.class)))
                .thenReturn(new RoleAgentFactBundle(
                        RoleAgentAnalysisType.TEACHING_PLAN, List.of(), List.of(), List.of(),
                        List.of(theoryRow), List.of(), List.of(), LocalDateTime.of(2026, 12, 20, 12, 0)));
        when(coachStudentDetailCollector.collectForCoach(eq(5L), eq(88L), eq(21L), eq(30), any()))
                .thenReturn(new CoachStudentDetailFacts.Snapshot(5L, 88L, 21L, 30, LocalDateTime.of(2026, 12, 20, 12, 0), List.of()));

        HomeChatReadRepository.ReadResult coachTheory = repository.execute(
                HomeChatToolCatalog.GET_COACH_TEACHING_OVERVIEW,
                coachUser,
                objectMapper.readTree("{\"focus\":\"theory\",\"days\":30}"),
                LocalDateTime.of(2026, 12, 20, 12, 0),
                null);
        assertThat(coachTheory.payload()).contains("张学员").contains("82.5");

        // School focus=load handles null coach displayName without NPE
        SecurityUser schoolUser = new SecurityUser(31L, "school31", "", "SCHOOL", 5L, true);
        AgentScope schoolScope = new AgentScope(RoleAgentType.SCHOOL_OPERATION, 5L, null, "本校");
        when(agentScopeResolver.resolve(schoolUser)).thenReturn(schoolScope);
        when(roleAgentToolRegistry.execute(eq("SCHOOL_COACH_LOAD"), any(RoleAgentToolContext.class)))
                .thenReturn(new RoleAgentFactBundle(
                        RoleAgentAnalysisType.COACH_LOAD_REVIEW, List.of(),
                        List.of(new RoleAgentFactRows.CoachLoadRow(10L, null, 8L, 2L, 5L, LocalDateTime.of(2026, 12, 20, 12, 0))),
                        List.of(), List.of(), List.of(), List.of(), LocalDateTime.of(2026, 12, 20, 12, 0)));
        HomeChatReadRepository.ReadResult schoolLoad = repository.execute(
                HomeChatToolCatalog.GET_SCHOOL_OPERATIONS_OVERVIEW,
                schoolUser,
                objectMapper.readTree("{\"focus\":\"load\",\"days\":30}"),
                LocalDateTime.of(2026, 12, 20, 12, 0),
                null);
        assertThat(schoolLoad.payload()).contains("coachLoads").contains("students");

        // Student question actions without subject auto-detects Subject 4 favorites
        SecurityUser student = new SecurityUser(77L, "stu77", "", "STUDENT", 1L, true);
        when(studentQuestionActionTool.execute(any(DrivingAgentToolContext.class))).thenAnswer(inv -> {
            DrivingAgentToolContext ctx = inv.getArgument(0);
            if (Integer.valueOf(4).equals(ctx.request().subject())) {
                return new StudentQuestionActionTool.Result(4, 3, 1, Map.of("文明驾驶", 1), Map.of("安全行车", 3));
            }
            return new StudentQuestionActionTool.Result(1, 0, 0, Map.of(), Map.of());
        });
        BizQuestionAction action = new BizQuestionAction();
        action.setUserId(77L);
        action.setQuestionId(4001L);
        action.setFavorite(true);
        action.setMarked(false);
        when(questionActionMapper.selectList(any())).thenReturn(List.of(action));
        BizQuestion q4 = new BizQuestion();
        q4.setId(4001L);
        q4.setSubject(4);
        q4.setChapter("安全行车");
        q4.setTitle("雨天泥泞道路如何安全会车？");
        when(questionQueryService.mapByIds(List.of(4001L))).thenReturn(Map.of(4001L, q4));

        HomeChatReadRepository.ReadResult actionsRes = repository.execute(
                HomeChatToolCatalog.GET_MY_QUESTION_ACTIONS,
                student,
                objectMapper.readTree("{}"),
                LocalDateTime.of(2026, 12, 20, 12, 0),
                null);
        assertThat(actionsRes.payload()).contains("科目四").contains("雨天泥泞道路");
    }
}

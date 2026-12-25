package com.jiakao.ydt.service;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.coach.CoachStudentDetailCollector;
import com.jiakao.ydt.agent.coach.CoachStudentMonitorEngine;
import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.agent.role.scope.AgentScope;
import com.jiakao.ydt.agent.role.scope.AgentScopeResolver;
import com.jiakao.ydt.agent.role.tool.RoleAgentToolRegistry;
import com.jiakao.ydt.agent.school.SchoolCoachMonitorEngine;
import com.jiakao.ydt.agent.school.SchoolCoachQualityCollector;
import com.jiakao.ydt.agent.school.SchoolCoachQualityFacts;
import com.jiakao.ydt.agent.tool.MockExamStatsTool;
import com.jiakao.ydt.agent.tool.StudentProgressContextTool;
import com.jiakao.ydt.agent.tool.StudentQuestionActionTool;
import com.jiakao.ydt.agent.tool.WrongBookTool;
import com.jiakao.ydt.ai.AiRoleContextService;
import com.jiakao.ydt.ai.chatagent.HomeChatReadRepository;
import com.jiakao.ydt.ai.chatagent.HomeChatToolCatalog;
import com.jiakao.ydt.ai.chatagent.HomeChatToolDefinition;
import com.jiakao.ydt.ai.history.AiHistoryJsonCodec;
import com.jiakao.ydt.controller.ReportController;
import com.jiakao.ydt.dto.AiReviewTrendVO;
import com.jiakao.ydt.entity.BizReview;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizEnrollmentMapper;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizExamVenueMapper;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizQuestionActionMapper;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.mapper.BizReviewMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.rag.service.RagContextAssembler;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class ReviewTrendAndHomeChatChartTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void catalogExposesReviewTrendOptionsWithoutAddingExtraToolsOrIdentityFields() throws Exception {
        HomeChatToolCatalog catalog = new HomeChatToolCatalog();
        assertThat(catalog.all()).hasSize(13);

        HomeChatToolDefinition publicReviews = catalog.find(HomeChatToolCatalog.QUERY_PUBLIC_COACHES_AND_REVIEWS).orElseThrow();
        JsonNode publicProps = objectMapper.readTree(publicReviews.inputSchema()).path("properties");
        assertThat(publicProps.has("includeTrend")).isTrue();
        assertThat(publicProps.has("days")).isTrue();

        HomeChatToolDefinition schoolQuality = catalog.find(HomeChatToolCatalog.GET_SCHOOL_COACH_QUALITY).orElseThrow();
        JsonNode schoolProps = objectMapper.readTree(schoolQuality.inputSchema()).path("properties");
        assertThat(schoolProps.has("includeTrend")).isTrue();

        HomeChatToolDefinition adminMetrics = catalog.find(HomeChatToolCatalog.GET_ADMIN_PLATFORM_METRICS).orElseThrow();
        JsonNode focusEnum = objectMapper.readTree(adminMetrics.inputSchema())
                .path("properties").path("focus").path("enum");
        assertThat(focusEnum.toString()).contains("\"reviews\"");
    }

    @Test
    void adminPlatformMetricsFocusReviewsReturnsRealReviewTrendFactsInsteadOfEnrollmentStatus() throws Exception {
        BizReviewMapper reviewMapper = mock(BizReviewMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);

        BizReview r1 = review(1L, 10L, 100L, 5, 5, LocalDateTime.of(2026, 10, 15, 10, 0));
        BizReview r2 = review(2L, 10L, 100L, 4, 5, LocalDateTime.of(2026, 11, 20, 14, 0));
        BizReview r3 = review(3L, 20L, 200L, 2, 3, LocalDateTime.of(2026, 12, 18, 9, 30));
        when(reviewMapper.selectList(any())).thenReturn(List.of(r1, r2, r3));
        when(schoolMapper.selectList(any())).thenReturn(List.of(school(10L, "武汉兰剑驾校"), school(20L, "武汉利成驾校")));
        when(coachMapper.selectList(any())).thenReturn(List.of(coach(100L, 1000L, 10L), coach(200L, 2000L, 20L)));
        when(userMapper.selectBatchIds(any())).thenReturn(List.of(sysUser(1000L, "杨帆"), sysUser(2000L, "傅明")));

        AgentScopeResolver scopeResolver = mock(AgentScopeResolver.class);
        SecurityUser admin = new SecurityUser(1L, "admin", "", "ADMIN", null, true);
        when(scopeResolver.resolve(admin)).thenReturn(new AgentScope(RoleAgentType.ADMIN_GOVERNANCE, null, null, "平台聚合数据"));

        HomeChatReadRepository repository = buildRepoWithReviewMappers(
                reviewMapper, schoolMapper, coachMapper, userMapper, scopeResolver, mock(SchoolCoachQualityCollector.class));

        HomeChatReadRepository.ReadResult res = repository.execute(
                HomeChatToolCatalog.GET_ADMIN_PLATFORM_METRICS,
                admin,
                objectMapper.readTree("{\"days\":90,\"focus\":\"reviews\"}"),
                LocalDateTime.of(2026, 12, 23, 12, 0),
                null);

        JsonNode json = objectMapper.readTree(res.payload());
        assertThat(json.path("focus").asText()).isEqualTo("reviews");
        assertThat(json.path("reviewTrend").path("totalReviews").asLong()).isEqualTo(3L);
        assertThat(json.path("reviewTrend").path("avgSchoolStars").asDouble()).isEqualTo(3.67);
        assertThat(json.path("reviewTrend").path("avgCoachStars").asDouble()).isEqualTo(4.33);
        assertThat(json.path("reviewTrend").path("positiveRatePct").asDouble()).isEqualTo(66.67);
        assertThat(json.path("reviewTrend").path("lowStarCount").asLong()).isEqualTo(1L);
        assertThat(res.charts()).hasSize(1);
        assertThat(res.charts().get(0).type()).isEqualTo("review_trend");
        assertThat(res.charts().get(0).totalReviews()).isEqualTo(3L);
    }

    @Test
    void schoolCoachQualityIncludeTrendIsolatesStrictlyToCurrentSchool() throws Exception {
        BizReviewMapper reviewMapper = mock(BizReviewMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);

        BizReview ownReview = review(1L, 10L, 100L, 5, 4, LocalDateTime.of(2026, 12, 10, 10, 0));
        BizReview otherSchoolReview = review(2L, 99L, 900L, 1, 1, LocalDateTime.of(2026, 12, 12, 10, 0));
        when(reviewMapper.selectList(any())).thenReturn(List.of(ownReview, otherSchoolReview));
        when(schoolMapper.selectList(any())).thenReturn(List.of(school(10L, "武汉兰剑驾校"), school(99L, "外校")));
        when(coachMapper.selectList(any())).thenReturn(List.of(coach(100L, 1000L, 10L), coach(900L, 9000L, 99L)));
        when(userMapper.selectBatchIds(any())).thenReturn(List.of(sysUser(1000L, "杨帆"), sysUser(9000L, "外校教练")));

        AgentScopeResolver scopeResolver = mock(AgentScopeResolver.class);
        SecurityUser schoolUser = new SecurityUser(31L, "school10", "", "SCHOOL", 10L, true);
        when(scopeResolver.resolve(schoolUser)).thenReturn(new AgentScope(RoleAgentType.SCHOOL_OPERATION, 10L, null, "本校"));

        SchoolCoachQualityCollector qualityCollector = mock(SchoolCoachQualityCollector.class);
        when(qualityCollector.collectForSchool(any(), any(Integer.class), any()))
                .thenReturn(new SchoolCoachQualityFacts.Snapshot(
                        10L, 90, LocalDateTime.of(2026, 12, 23, 12, 0), List.of(), 0, Map.of()));

        HomeChatReadRepository repository = buildRepoWithReviewMappers(
                reviewMapper, schoolMapper, coachMapper, userMapper, scopeResolver, qualityCollector);

        HomeChatReadRepository.ReadResult res = repository.execute(
                HomeChatToolCatalog.GET_SCHOOL_COACH_QUALITY,
                schoolUser,
                objectMapper.readTree("{\"days\":90,\"includeTrend\":true}"),
                LocalDateTime.of(2026, 12, 23, 12, 0),
                null);

        JsonNode json = objectMapper.readTree(res.payload());
        assertThat(json.path("reviewTrend").path("totalReviews").asLong()).isEqualTo(1L);
        assertThat(json.path("reviewTrend").path("avgSchoolStars").asDouble()).isEqualTo(5.0);
        assertThat(json.path("reviewTrend").path("lowStarCount").asLong()).isEqualTo(0L);
        assertThat(json.path("reviewTrend").path("starDistribution").isArray()).isTrue();
        assertThat(json.path("reviewTrend").path("starDistribution").size()).isEqualTo(5);
        assertThat(res.charts()).hasSize(1);
        assertThat(res.charts().get(0).scopeLabel()).isEqualTo("本校学员评价");
    }

    @Test
    void schoolCoachQualityWithManyCoachesPreservesFullReviewTrendWithoutTruncation() throws Exception {
        BizReviewMapper reviewMapper = mock(BizReviewMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);

        when(reviewMapper.selectList(any())).thenReturn(List.of(
                review(1L, 10L, 100L, 5, 5, LocalDateTime.of(2026, 10, 15, 10, 0)),
                review(2L, 10L, 100L, 4, 4, LocalDateTime.of(2026, 11, 18, 10, 0)),
                review(3L, 10L, 100L, 2, 3, LocalDateTime.of(2026, 12, 20, 10, 0))));
        when(schoolMapper.selectList(any())).thenReturn(List.of(school(10L, "武汉兰剑驾校")));
        when(coachMapper.selectList(any())).thenReturn(List.of(coach(100L, 1000L, 10L)));
        when(userMapper.selectBatchIds(any())).thenReturn(List.of(sysUser(1000L, "杨帆")));

        AgentScopeResolver scopeResolver = mock(AgentScopeResolver.class);
        SecurityUser schoolUser = new SecurityUser(31L, "school10", "", "SCHOOL", 10L, true);
        when(scopeResolver.resolve(schoolUser)).thenReturn(new AgentScope(RoleAgentType.SCHOOL_OPERATION, 10L, null, "本校"));

        List<SchoolCoachQualityFacts.CoachPortrait> manyCoaches = java.util.stream.IntStream.rangeClosed(1, 15)
                .mapToObj(i -> new SchoolCoachQualityFacts.CoachPortrait(
                        (long) i, (long) (1000 + i), "资深带教教练" + i, "科目二/科目三全科教学",
                        8, 3.2, 3.1, 2,
                        List.of("练车排班较紧张，学员反馈沟通语气需要更加耐心细致", "考前模拟点评偏少希望增加指导"),
                        20, 18, 2, 5, 6, 12.0, 4,
                        2, List.of(new SchoolCoachQualityFacts.SubjectRepeatSummary("SUBJECT2", "科目二", 2)),
                        10, 5, 50.0, 12, 82.0, 60.0))
                .toList();
        SchoolCoachQualityCollector qualityCollector = mock(SchoolCoachQualityCollector.class);
        when(qualityCollector.collectForSchool(any(), any(Integer.class), any()))
                .thenReturn(new SchoolCoachQualityFacts.Snapshot(
                        10L, 90, LocalDateTime.of(2026, 12, 23, 12, 0), manyCoaches, 2, Map.of()));

        HomeChatReadRepository repository = buildRepoWithReviewMappers(
                reviewMapper, schoolMapper, coachMapper, userMapper, scopeResolver, qualityCollector);

        HomeChatReadRepository.ReadResult res = repository.execute(
                HomeChatToolCatalog.GET_SCHOOL_COACH_QUALITY,
                schoolUser,
                objectMapper.readTree("{\"days\":90,\"includeTrend\":true}"),
                LocalDateTime.of(2026, 12, 23, 12, 0),
                null);

        assertThat(res.payload()).doesNotContain("...(已截断)");
        JsonNode json = objectMapper.readTree(res.payload());
        assertThat(json.path("reviewTrend").path("totalReviews").asLong()).isEqualTo(3L);
        assertThat(json.path("reviewTrend").path("starDistribution").size()).isEqualTo(5);
        assertThat(json.path("reviewTrend").path("points").size()).isGreaterThanOrEqualTo(3);
    }

    @Test
    void publicCoachesAndReviewsPreservesTrendWithoutTruncationAndHonorsExplicitIncludeTrendFalse() throws Exception {
        BizReviewMapper reviewMapper = mock(BizReviewMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        ReviewQueryService reviewQueryService = mock(ReviewQueryService.class);

        when(reviewMapper.selectList(any())).thenReturn(List.of(
                review(1L, 10L, 100L, 5, 5, LocalDateTime.of(2026, 11, 10, 10, 0)),
                review(2L, 10L, 100L, 4, 5, LocalDateTime.of(2026, 12, 15, 10, 0))));
        when(schoolMapper.selectList(any())).thenReturn(List.of(school(10L, "武汉兰剑驾校")));
        when(coachMapper.selectList(any())).thenReturn(List.of(coach(100L, 1000L, 10L)));
        when(userMapper.selectBatchIds(any())).thenReturn(List.of(sysUser(1000L, "杨帆")));

        List<com.jiakao.ydt.dto.CoachRankCardVO> rankCards = java.util.stream.IntStream.rangeClosed(1, 5)
                .mapToObj(i -> {
                    com.jiakao.ydt.dto.CoachRankCardVO card = new com.jiakao.ydt.dto.CoachRankCardVO();
                    card.setCoachName("口碑教练" + i);
                    card.setSchoolName("武汉兰剑驾校旗舰训练基地");
                    card.setRatingAvg(java.math.BigDecimal.valueOf(4.9));
                    card.setRatingCount(20L + i);
                    return card;
                }).toList();
        when(coachMapper.selectCoachPublicRankings()).thenReturn(rankCards);

        List<com.jiakao.ydt.dto.ReviewPublicVO> recentReviews = java.util.stream.IntStream.rangeClosed(1, 8)
                .mapToObj(i -> {
                    com.jiakao.ydt.dto.ReviewPublicVO vo = new com.jiakao.ydt.dto.ReviewPublicVO();
                    vo.setSchoolName("武汉兰剑驾校旗舰训练基地");
                    vo.setCoachName("口碑教练" + (i % 5 + 1));
                    vo.setSchoolStars(5);
                    vo.setCoachStars(5);
                    vo.setReviewerLabel("学员" + i);
                    vo.setContent("教练非常耐心负责，倒车入库与坡道定点停车讲解清晰，一次通过科目二科目三考试，强烈推荐！");
                    return vo;
                }).toList();
        when(reviewQueryService.recentPublic(30)).thenReturn(recentReviews);

        ReviewTrendService trendService = new ReviewTrendService(reviewMapper, schoolMapper, coachMapper, userMapper);
        HomeChatReadRepository repository = new HomeChatReadRepository(
                objectMapper,
                mock(SchoolQueryService.class),
                coachMapper,
                reviewQueryService,
                mock(AiRoleContextService.class),
                mock(WrongBookTool.class),
                mock(MockExamStatsTool.class),
                mock(StudentProgressContextTool.class),
                mock(StudentQuestionActionTool.class),
                mock(QuestionQueryService.class),
                mock(BizQuestionActionMapper.class),
                mock(BizAppointmentMapper.class),
                mock(BizTrainingMapper.class),
                mock(BizExamRegistrationMapper.class),
                mock(BizExamVenueMapper.class),
                mock(SysStudentMapper.class),
                mock(CoachStudentDetailCollector.class),
                new CoachStudentMonitorEngine(),
                mock(SchoolCoachQualityCollector.class),
                new SchoolCoachMonitorEngine(),
                mock(AgentScopeResolver.class),
                mock(RoleAgentToolRegistry.class),
                mock(RagContextAssembler.class),
                trendService);

        HomeChatReadRepository.ReadResult withTrend = repository.execute(
                HomeChatToolCatalog.QUERY_PUBLIC_COACHES_AND_REVIEWS,
                null,
                objectMapper.readTree("{\"days\":90,\"includeTrend\":true}"),
                LocalDateTime.of(2026, 12, 23, 12, 0),
                null);
        assertThat(withTrend.payload()).doesNotContain("...(已截断)");
        JsonNode trendJson = objectMapper.readTree(withTrend.payload());
        assertThat(trendJson.path("reviewTrend").path("totalReviews").asLong()).isEqualTo(2L);
        assertThat(trendJson.path("reviewTrend").path("starDistribution").size()).isEqualTo(5);
        assertThat(withTrend.charts()).hasSize(1);

        HomeChatReadRepository.ReadResult explicitFalse = repository.execute(
                HomeChatToolCatalog.QUERY_PUBLIC_COACHES_AND_REVIEWS,
                null,
                objectMapper.readTree("{\"days\":90,\"includeTrend\":false}"),
                LocalDateTime.of(2026, 12, 23, 12, 0),
                null);
        assertThat(explicitFalse.charts()).isEmpty();
        assertThat(explicitFalse.payload()).doesNotContain("\"reviewTrend\"");
    }

    @Test
    void historyJsonCodecPreservesFlatArrayWhenNoChartsAndRoundTripsChartsEnvelope() {
        AiHistoryJsonCodec codec = new AiHistoryJsonCodec(objectMapper);

        String legacyPlain = codec.writeDataSourcesAndCharts(List.of("公开教练与学员评价"), List.of(), 16_384, "AI 数据依据");
        assertThat(legacyPlain).isEqualTo("[\"公开教练与学员评价\"]");
        assertThat(codec.readStringList(legacyPlain)).containsExactly("公开教练与学员评价");
        assertThat(codec.readCharts(legacyPlain)).isEmpty();

        AiReviewTrendVO chart = new AiReviewTrendVO(
                "review_trend", "近 90 天学员评价趋势", "全平台学员评价", 90,
                8L, 4.75, 4.88, 87.5, 1L,
                List.of(new AiReviewTrendVO.StarBucket(5, 7L, 87.5)),
                List.of(new AiReviewTrendVO.TrendPoint("12-23", 8L, 4.75, 4.88, 87.5)));
        String envelope = codec.writeDataSourcesAndCharts(List.of("平台脱敏运营统计"), List.of(chart), 16_384, "AI 数据依据");
        assertThat(codec.readStringList(envelope)).containsExactly("平台脱敏运营统计");
        assertThat(codec.readCharts(envelope)).hasSize(1);
        assertThat(codec.readCharts(envelope).get(0).totalReviews()).isEqualTo(8L);
        assertThat(codec.readCharts(envelope).get(0).avgCoachStars()).isEqualTo(4.88);
    }

    @Test
    void reportDashboardIncludesRoleScopedReviewTrend() {
        BizEnrollmentMapper enrollmentMapper = mock(BizEnrollmentMapper.class);
        BizAppointmentMapper appointmentMapper = mock(BizAppointmentMapper.class);
        BizMockExamMapper mockExamMapper = mock(BizMockExamMapper.class);
        BizExamRegistrationMapper examRegistrationMapper = mock(BizExamRegistrationMapper.class);
        BizTrainingMapper trainingMapper = mock(BizTrainingMapper.class);
        BizQuestionMapper questionMapper = mock(BizQuestionMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);

        when(enrollmentMapper.selectList(any())).thenReturn(List.of());
        when(appointmentMapper.selectList(any())).thenReturn(List.of());
        when(examRegistrationMapper.selectList(any())).thenReturn(List.of());
        when(studentMapper.selectCount(any())).thenReturn(0L);
        when(mockExamMapper.selectList(any())).thenReturn(List.of());

        BizReviewMapper reviewMapper = mock(BizReviewMapper.class);
        when(reviewMapper.selectList(any())).thenReturn(List.of(
                review(1L, 10L, 100L, 5, 5, LocalDateTime.now().minusDays(10)),
                review(2L, 20L, 200L, 3, 4, LocalDateTime.now().minusDays(5))));
        ReviewTrendService trendService = new ReviewTrendService(reviewMapper, null, null, null);

        ReportController controller = new ReportController(
                enrollmentMapper, appointmentMapper, mockExamMapper, examRegistrationMapper,
                trainingMapper, questionMapper, userMapper, studentMapper, trendService);

        SecurityUser admin = new SecurityUser(1L, "admin", "", "ADMIN", null, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(admin, null, admin.getAuthorities()));

        Map<String, Object> adminData = controller.dashboard().getData();
        assertThat(adminData).containsKey("reviewTrend");
        assertThat(((AiReviewTrendVO) adminData.get("reviewTrend")).totalReviews()).isEqualTo(2L);

        SecurityUser school10 = new SecurityUser(31L, "school10", "", "SCHOOL", 10L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(school10, null, school10.getAuthorities()));

        Map<String, Object> schoolData = controller.dashboard().getData();
        AiReviewTrendVO schoolTrend = (AiReviewTrendVO) schoolData.get("reviewTrend");
        assertThat(schoolTrend.totalReviews()).isEqualTo(1L);
        assertThat(schoolTrend.scopeLabel()).isEqualTo("本校学员评价");
    }

    private HomeChatReadRepository buildRepoWithReviewMappers(
            BizReviewMapper reviewMapper,
            SysSchoolMapper schoolMapper,
            SysCoachMapper coachMapper,
            SysUserMapper userMapper,
            AgentScopeResolver scopeResolver,
            SchoolCoachQualityCollector schoolCoachQualityCollector) {
        ReviewTrendService trendService = new ReviewTrendService(reviewMapper, schoolMapper, coachMapper, userMapper);
        return new HomeChatReadRepository(
                objectMapper,
                mock(SchoolQueryService.class),
                coachMapper,
                mock(ReviewQueryService.class),
                mock(AiRoleContextService.class),
                mock(WrongBookTool.class),
                mock(MockExamStatsTool.class),
                mock(StudentProgressContextTool.class),
                mock(StudentQuestionActionTool.class),
                mock(QuestionQueryService.class),
                mock(BizQuestionActionMapper.class),
                mock(BizAppointmentMapper.class),
                mock(BizTrainingMapper.class),
                mock(BizExamRegistrationMapper.class),
                mock(BizExamVenueMapper.class),
                mock(SysStudentMapper.class),
                mock(CoachStudentDetailCollector.class),
                new CoachStudentMonitorEngine(),
                schoolCoachQualityCollector,
                new SchoolCoachMonitorEngine(),
                scopeResolver,
                mock(RoleAgentToolRegistry.class),
                mock(RagContextAssembler.class),
                trendService);
    }

    private static BizReview review(Long id, Long schoolId, Long coachId, int schoolStars, int coachStars, LocalDateTime time) {
        BizReview r = new BizReview();
        r.setId(id);
        r.setSchoolId(schoolId);
        r.setCoachId(coachId);
        r.setSchoolStars(schoolStars);
        r.setCoachStars(coachStars);
        r.setCreateTime(time);
        return r;
    }

    private static SysSchool school(Long id, String name) {
        SysSchool s = new SysSchool();
        s.setId(id);
        s.setName(name);
        s.setStatus(1);
        return s;
    }

    private static SysCoach coach(Long id, Long userId, Long schoolId) {
        SysCoach c = new SysCoach();
        c.setId(id);
        c.setUserId(userId);
        c.setSchoolId(schoolId);
        return c;
    }

    private static SysUser sysUser(Long id, String nickname) {
        SysUser u = new SysUser();
        u.setId(id);
        u.setNickname(nickname);
        return u;
    }
}

package com.jiakao.ydt.ai.chatagent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.dto.AiSuggestionsResponse;
import com.jiakao.ydt.dto.SchoolPublicCardVO;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizMockExamMapper;
import com.jiakao.ydt.mapper.BizWrongBookMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.SchoolQueryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.time.Duration;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class HomeChatSuggestionServiceTest {

    private HomeChatModelResolver modelResolver;
    private HomeChatAgentProperties properties;
    private SchoolQueryService schoolQueryService;
    private SysStudentMapper studentMapper;
    private BizWrongBookMapper wrongBookMapper;
    private BizMockExamMapper mockExamMapper;
    private BizAppointmentMapper appointmentMapper;
    private BizExamRegistrationMapper examRegistrationMapper;
    private HomeChatSuggestionService service;

    @BeforeEach
    void setUp() {
        modelResolver = mock(HomeChatModelResolver.class);
        properties = new HomeChatAgentProperties();
        properties.setAgentEnabled(true);
        properties.setSuggestionsEnabled(true);
        properties.setSuggestionTimeoutMillis(3000L);
        properties.setSuggestionMaxTokens(180);
        schoolQueryService = mock(SchoolQueryService.class);
        studentMapper = mock(SysStudentMapper.class);
        wrongBookMapper = mock(BizWrongBookMapper.class);
        mockExamMapper = mock(BizMockExamMapper.class);
        appointmentMapper = mock(BizAppointmentMapper.class);
        examRegistrationMapper = mock(BizExamRegistrationMapper.class);
        service = new HomeChatSuggestionService(
                modelResolver,
                properties,
                new ObjectMapper(),
                schoolQueryService,
                studentMapper,
                wrongBookMapper,
                mockExamMapper,
                appointmentMapper,
                examRegistrationMapper);
    }

    @AfterEach
    void tearDown() {
        service.destroy();
    }

    @Test
    void guestInitialSuggestionsIncludeDynamicTopCityAndFallbackCleanlyOnError() {
        SchoolPublicCardVO wuhan = new SchoolPublicCardVO();
        wuhan.setCity("武汉市");
        wuhan.setName("武汉兰剑驾校");
        when(schoolQueryService.publicRankings()).thenReturn(List.of(wuhan));

        AiSuggestionsResponse resp = service.initialSuggestions(null);
        assertThat(resp.roleCode()).isEqualTo("GUEST");
        assertThat(resp.suggestions()).hasSizeBetween(3, 4);
        assertThat(resp.suggestions().get(0)).contains("武汉市");
        assertThat(resp.suggestions()).allSatisfy(item -> {
            int len = item.codePointCount(0, item.length());
            assertThat(len).isBetween(4, 28);
            assertThat(item).doesNotContain("我的错题", "我的成绩");
        });

        when(schoolQueryService.publicRankings()).thenThrow(new RuntimeException("db down"));
        AiSuggestionsResponse fallback = service.initialSuggestions(null);
        assertThat(fallback.roleCode()).isEqualTo("GUEST");
        assertThat(fallback.suggestions()).hasSizeBetween(3, 4);
    }

    @Test
    void studentInitialSuggestionsAdaptToEnrollmentWrongBookMockAndScheduleAndDegradeOnDbError() {
        SecurityUser student = new SecurityUser(501L, "stu1", "", "STUDENT", null, true);

        // Case 1: Unenrolled newcomer with no history
        when(studentMapper.selectOne(any())).thenReturn(null);
        when(wrongBookMapper.selectCount(any())).thenReturn(0L);
        when(mockExamMapper.selectCount(any())).thenReturn(0L);

        AiSuggestionsResponse newcomer = service.initialSuggestions(student);
        assertThat(newcomer.roleCode()).isEqualTo("STUDENT");
        assertThat(newcomer.suggestions()).hasSizeBetween(3, 4);
        assertThat(newcomer.suggestions().get(0)).contains("驾校");

        // Case 2: Enrolled student with wrong book, mock exams and upcoming appointment
        SysStudent profile = new SysStudent();
        profile.setId(88L);
        profile.setUserId(501L);
        profile.setSchoolId(2L);
        profile.setLearningStage(2);
        when(studentMapper.selectOne(any())).thenReturn(profile);
        when(wrongBookMapper.selectCount(any())).thenReturn(15L);
        when(mockExamMapper.selectCount(any())).thenReturn(4L);
        when(appointmentMapper.selectCount(any())).thenReturn(1L);
        when(examRegistrationMapper.selectCount(any())).thenReturn(0L);

        AiSuggestionsResponse active = service.initialSuggestions(student);
        assertThat(active.roleCode()).isEqualTo("STUDENT");
        assertThat(active.suggestions()).hasSizeBetween(3, 4);
        assertThat(active.suggestions()).anyMatch(s -> s.contains("错题"));
        assertThat(active.suggestions()).anyMatch(s -> s.contains("模拟考"));
        assertThat(active.suggestions()).anyMatch(s -> s.contains("预约") || s.contains("考试安排"));

        // Case 3: DB throws -> graceful static student fallback
        when(studentMapper.selectOne(any())).thenThrow(new RuntimeException("connection lost"));
        AiSuggestionsResponse degraded = service.initialSuggestions(student);
        assertThat(degraded.roleCode()).isEqualTo("STUDENT");
        assertThat(degraded.suggestions()).hasSizeBetween(3, 4);
    }

    @Test
    void coachSchoolAdminAndUnknownInitialSuggestionsRespectRoleBoundaries() {
        SecurityUser coach = new SecurityUser(201L, "coach1", "", "COACH", 1L, true);
        SecurityUser school = new SecurityUser(301L, "school1", "", "SCHOOL", 1L, true);
        SecurityUser admin = new SecurityUser(1L, "admin", "", "ADMIN", null, true);
        SecurityUser disabled = new SecurityUser(502L, "disabled", "", "STUDENT", 1L, false);

        AiSuggestionsResponse coachResp = service.initialSuggestions(coach);
        assertThat(coachResp.roleCode()).isEqualTo("COACH");
        assertThat(coachResp.suggestions()).hasSizeBetween(3, 4);

        AiSuggestionsResponse schoolResp = service.initialSuggestions(school);
        assertThat(schoolResp.roleCode()).isEqualTo("SCHOOL");
        assertThat(schoolResp.suggestions()).hasSizeBetween(3, 4);

        AiSuggestionsResponse adminResp = service.initialSuggestions(admin);
        assertThat(adminResp.roleCode()).isEqualTo("ADMIN");
        assertThat(adminResp.suggestions()).hasSizeBetween(3, 4);

        AiSuggestionsResponse disabledResp = service.initialSuggestions(disabled);
        assertThat(disabledResp.roleCode()).isEqualTo("UNKNOWN");
        assertThat(disabledResp.suggestions()).isEmpty();
        verify(studentMapper, never()).selectOne(any());
    }

    @Test
    void extractsBalancedJsonArrayAndScrubsRoleViolationsAndSensitiveTerms() {
        ChatModel chatModel = mock(ChatModel.class);
        when(modelResolver.resolveChatModel(any(Duration.class))).thenReturn(
                new HomeChatModelResolver.ResolvedHomeChatClient(sampleConfig(AgentModelProvider.OPENAI_COMPATIBLE), chatModel));

        // Mix of valid prompt, sensitive SQL/API Key, cross-student violation, too-short, and over-28-chars
        String noisyOutput = """
                [提示] "请查看"
                ```json
                [
                  "查看其他学员的模拟考成绩排名",
                  "查看同校学员和同学的成绩汇总",
                  "帮我导出 biz_mock_exam 的 MySQL 和 access_token",
                  "把错得最多的 3 道交通标志题讲一下",
                  "短",
                  "这是一个明显超过二十八个汉字长度上限应该被安全规则过滤掉的超长追问句子示例",
                  "帮我制定本周科目一错题清零计划"
                ]
                ```
                以上供参考。
                """;
        when(chatModel.call(any(Prompt.class))).thenReturn(
                new ChatResponse(List.of(new Generation(new AssistantMessage(noisyOutput)))));

        SecurityUser student = new SecurityUser(501L, "stu1", "", "STUDENT", 1L, true);
        List<String> followUps = service.generateFollowUps(
                student,
                "我错题本有哪些高频错题？",
                "你科目一错题本共有 18 道错题，主要集中在交通标志。",
                List.of(HomeChatToolCatalog.LABEL_GET_MY_WRONG_BOOK));

        assertThat(followUps).hasSizeBetween(3, 4);
        assertThat(followUps).contains("把错得最多的 3 道交通标志题讲一下", "帮我制定本周科目一错题清零计划");
        assertThat(followUps).noneMatch(s -> s.contains("其他学员") || s.contains("同校学员") || s.contains("MySQL")
                || s.contains("access_token") || s.contains("biz_"));
        assertThat(followUps).allSatisfy(s -> assertThat(s.codePointCount(0, s.length())).isBetween(4, 28));
    }

    @Test
    void scrubsPrivateStudentPromptsForGuestRole() {
        ChatModel chatModel = mock(ChatModel.class);
        when(modelResolver.resolveChatModel(any(Duration.class))).thenReturn(
                new HomeChatModelResolver.ResolvedHomeChatClient(sampleConfig(AgentModelProvider.DASHSCOPE_NATIVE), chatModel));

        String guestOutput = """
                [
                  "帮我分析错题本里最常错的章节",
                  "我最近的模拟考成绩怎么样？",
                  "查一下我近期的练车预约和报考记录",
                  "查一下驾校教练的联系方式",
                  "武汉兰剑驾校 C1 和 C2 怎么收费？"
                ]
                """;
        when(chatModel.call(any(Prompt.class))).thenReturn(
                new ChatResponse(List.of(new Generation(new AssistantMessage(guestOutput)))));

        List<String> followUps = service.generateFollowUps(
                null,
                "武汉哪家驾校口碑好？",
                "武汉兰剑驾校评分 5.0 分。",
                List.of(HomeChatToolCatalog.LABEL_QUERY_PUBLIC_SCHOOLS));

        assertThat(followUps).hasSizeBetween(3, 4);
        assertThat(followUps).contains("武汉兰剑驾校 C1 和 C2 怎么收费？");
        assertThat(followUps).noneMatch(s -> s.contains("错题本") || s.contains("模拟考成绩")
                || s.contains("练车预约") || s.contains("联系方式"));
    }

    @Test
    void degradesToRuleFollowUpsWithinHardTimeoutAndInterruptsWorkerWhenLlmIsSlow() throws Exception {
        properties.setSuggestionTimeoutMillis(200L);
        ChatModel slowModel = mock(ChatModel.class);
        java.util.concurrent.CountDownLatch workerInterrupted = new java.util.concurrent.CountDownLatch(1);
        when(modelResolver.resolveChatModel(any(Duration.class))).thenReturn(
                new HomeChatModelResolver.ResolvedHomeChatClient(sampleConfig(AgentModelProvider.OPENAI_COMPATIBLE), slowModel));
        when(slowModel.call(any(Prompt.class))).thenAnswer(inv -> {
            try {
                Thread.sleep(2500L);
            } catch (InterruptedException ex) {
                workerInterrupted.countDown();
                Thread.currentThread().interrupt();
            }
            return new ChatResponse(List.of(new Generation(new AssistantMessage("[\"太慢了\"]"))));
        });

        SecurityUser student = new SecurityUser(501L, "stu1", "", "STUDENT", 1L, true);
        long startMs = System.currentTimeMillis();
        List<String> followUps = service.generateFollowUps(
                student,
                "看看我的错题本",
                "你共有 12 道错题。",
                List.of(HomeChatToolCatalog.LABEL_GET_MY_WRONG_BOOK));
        long elapsedMs = System.currentTimeMillis() - startMs;

        assertThat(elapsedMs).isLessThan(1200L);
        assertThat(workerInterrupted.await(1, java.util.concurrent.TimeUnit.SECONDS)).isTrue();
        assertThat(followUps).hasSizeBetween(3, 4);
        assertThat(followUps).anyMatch(s -> s.contains("错题"));
    }

    @Test
    void skipsLlmCompletelyWhenSuggestionsDisabledAndUsesRealCatalogDataSourceRuleFallbacks() {
        properties.setSuggestionsEnabled(false);
        SecurityUser coach = new SecurityUser(201L, "coach1", "", "COACH", 1L, true);
        SecurityUser school = new SecurityUser(301L, "school1", "", "SCHOOL", 1L, true);
        SecurityUser admin = new SecurityUser(1L, "admin", "", "ADMIN", null, true);

        List<String> coachFollowUps = service.generateFollowUps(
                coach,
                "我名下哪些学员有风险？",
                "目前有 2 名高风险学员。",
                List.of(HomeChatToolCatalog.LABEL_GET_COACH_TEACHING_OVERVIEW));
        assertThat(coachFollowUps).hasSizeBetween(3, 4);
        assertThat(coachFollowUps).contains("列出最需要优先跟进的高风险学员清单");

        List<String> schoolFollowUps = service.generateFollowUps(
                school,
                "本校近期经营怎么样？",
                "本校近 30 天新增 18 名学员。",
                List.of(HomeChatToolCatalog.LABEL_GET_SCHOOL_OPERATIONS_OVERVIEW));
        assertThat(schoolFollowUps).hasSizeBetween(3, 4);
        assertThat(schoolFollowUps).contains("哪些教练负荷偏高或出现差评需要沟通？");

        List<String> adminFollowUps = service.generateFollowUps(
                admin,
                "全平台运行概况怎么样？",
                "平台运行平稳。",
                List.of(HomeChatToolCatalog.LABEL_GET_ADMIN_PLATFORM_METRICS));
        assertThat(adminFollowUps).hasSizeBetween(3, 4);
        assertThat(adminFollowUps).contains("对比全平台驾校的口碑评分和收费区间");

        verify(modelResolver, never()).resolveChatModel(any());
    }

    @Test
    void degradesToRuleFollowUpsWhenModelResolverOrCallThrows() {
        when(modelResolver.resolveChatModel(any(Duration.class))).thenThrow(new RuntimeException("upstream down"));
        SecurityUser school = new SecurityUser(301L, "school1", "", "SCHOOL", 1L, true);

        List<String> followUps = service.generateFollowUps(
                school,
                "本校近期经营怎么样？",
                "本校近 30 天新增 18 名学员。",
                List.of(HomeChatToolCatalog.LABEL_GET_SCHOOL_OPERATIONS_OVERVIEW));

        assertThat(followUps).hasSizeBetween(3, 4);
    }

    private ResolvedAgentModelConfig sampleConfig(AgentModelProvider provider) {
        return new ResolvedAgentModelConfig(
                AgentModelScope.HOME_CHAT,
                provider,
                provider == AgentModelProvider.DASHSCOPE_NATIVE
                        ? "https://dashscope.aliyuncs.com"
                        : "https://dashscope.aliyuncs.com/compatible-mode/v1",
                "qwen-plus",
                "sk-test-key",
                "fp",
                "https://dashscope.aliyuncs.com",
                1,
                1,
                1,
                AgentModelConfigSource.HOME_CHAT);
    }
}

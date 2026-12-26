package com.jiakao.ydt.coachai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.coach.CoachStudentDetailCollector;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts.StudentPortrait;
import com.jiakao.ydt.agent.coach.CoachStudentDetailFacts.SubjectMockStats;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelResolver;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.coachai.config.CoachCopilotProperties;
import com.jiakao.ydt.coachai.dto.StudentPrepCardRequest;
import com.jiakao.ydt.coachai.dto.StudentPrepCardVO;
import com.jiakao.ydt.coachai.service.StudentPrepCardService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizTraining;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizTrainingMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class StudentPrepCardServiceTest {

    private SysCoachMapper coachMapper;
    private SysStudentMapper studentMapper;
    private SysUserMapper userMapper;
    private BizTrainingMapper trainingMapper;
    private BizAppointmentMapper appointmentMapper;
    private CoachStudentDetailCollector detailCollector;
    private AgentModelResolver agentModelResolver;
    private AgentModelClientCache clientCache;
    private HomeChatModelResolver homeChatModelResolver;
    private CoachCopilotProperties properties;
    private MutableClock clock;
    private StudentPrepCardService service;
    private SecurityUser coachUser;

    @BeforeEach
    void setUp() {
        coachMapper = mock(SysCoachMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        userMapper = mock(SysUserMapper.class);
        trainingMapper = mock(BizTrainingMapper.class);
        appointmentMapper = mock(BizAppointmentMapper.class);
        detailCollector = mock(CoachStudentDetailCollector.class);
        agentModelResolver = mock(AgentModelResolver.class);
        clientCache = mock(AgentModelClientCache.class);
        homeChatModelResolver = mock(HomeChatModelResolver.class);
        properties = new CoachCopilotProperties();
        clock = new MutableClock(Instant.parse("2026-12-26T10:00:00Z"));
        service = new StudentPrepCardService(
                coachMapper, studentMapper, userMapper, trainingMapper, appointmentMapper,
                detailCollector, agentModelResolver, clientCache, homeChatModelResolver,
                properties, new ObjectMapper().findAndRegisterModules(), clock);
        coachUser = new SecurityUser(201L, "coach1", "", "COACH", 10L, true);
    }

    @Test
    void enforcesCoachRoleAndSameSchoolBoundStudentOwnership() {
        SecurityUser schoolUser = new SecurityUser(301L, "school", "", "SCHOOL", 10L, true);
        assertThatThrownBy(() -> service.getPrepCard(schoolUser, 4L, null))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);

        SysCoach coach = new SysCoach();
        coach.setId(50L);
        coach.setUserId(201L);
        coach.setSchoolId(10L);
        when(coachMapper.selectOne(any())).thenReturn(coach);

        when(studentMapper.selectById(999L)).thenReturn(null);
        assertThatThrownBy(() -> service.getPrepCard(coachUser, 999L, null))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(404);

        SysStudent otherCoachStudent = new SysStudent();
        otherCoachStudent.setId(5L);
        otherCoachStudent.setSchoolId(10L);
        otherCoachStudent.setCoachId(99L);
        when(studentMapper.selectById(5L)).thenReturn(otherCoachStudent);
        assertThatThrownBy(() -> service.getPrepCard(coachUser, 5L, null))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);
    }

    @Test
    void buildsCardCachesByFingerprintInvalidatesOnNewTrainingAndRespectsCooldown() {
        SysCoach coach = new SysCoach();
        coach.setId(50L);
        coach.setUserId(201L);
        coach.setSchoolId(10L);
        when(coachMapper.selectOne(any())).thenReturn(coach);

        SysStudent student = new SysStudent();
        student.setId(4L);
        student.setUserId(404L);
        student.setSchoolId(10L);
        student.setCoachId(50L);
        student.setLearningStage(2);
        when(studentMapper.selectById(4L)).thenReturn(student);

        StudentPortrait portrait = new StudentPortrait(
                4L, 404L, "张学员", 2, LocalDate.of(2026, 10, 1),
                new SubjectMockStats(1, 5, 91.5, 94, 80.0, 14, 2, LocalDateTime.of(2026, 12, 10, 10, 0)),
                SubjectMockStats.empty(4),
                List.of(), "SUBJECT2", 1, 1,
                "SUBJECT2", "FAILED", 70, LocalDate.of(2026, 12, 8),
                null, null,
                1, 2.0, 1, 0,
                3, 6.0, 78.0,
                LocalDate.of(2026, 12, 10), 1, LocalDateTime.of(2026, 12, 27, 9, 0), 16);
        when(detailCollector.collectSingleStudent(eq(10L), eq(50L), eq(201L), eq(4L), anyInt(), any()))
                .thenReturn(new CoachStudentDetailFacts.Snapshot(10L, 50L, 201L, 90, LocalDateTime.now(), List.of(portrait)));

        BizTraining t1 = new BizTraining();
        t1.setId(100L);
        t1.setSchoolId(10L);
        t1.setStudentId(4L);
        t1.setSubjectType("SUBJECT2");
        t1.setTrainingDate(LocalDate.of(2026, 12, 10));
        t1.setScore(76);
        t1.setContent("倒库右后视镜偏晚");
        when(trainingMapper.selectList(any())).thenReturn(List.of(t1));

        BizAppointment a1 = new BizAppointment();
        a1.setId(200L);
        a1.setSchoolId(10L);
        a1.setStudentId(4L);
        a1.setSubjectType("SUBJECT2");
        a1.setStatus("BOOKED");
        a1.setAppointmentTime(LocalDateTime.of(2026, 12, 27, 9, 0));
        when(appointmentMapper.selectList(any())).thenReturn(List.of(a1));

        ResolvedAgentModelConfig cfg = new ResolvedAgentModelConfig(
                AgentModelScope.COACH, AgentModelProvider.DASHSCOPE_NATIVE,
                "https://dashscope.aliyuncs.com", "qwen-plus", "k", "fp",
                "https://dashscope.aliyuncs.com", 1, 1, 1, AgentModelConfigSource.ROLE);
        ChatModel chatModel = mock(ChatModel.class);
        when(agentModelResolver.resolve("COACH")).thenReturn(cfg);
        when(clientCache.getOrCreate(eq(cfg), any())).thenReturn(chatModel);
        when(chatModel.call(any(Prompt.class))).thenReturn(new ChatResponse(List.of(new Generation(
                new AssistantMessage("""
                        <think>分析画像</think>
                        {
                          "headline": "近两周未练且上次76分，优先巩固倒库与半坡起步。",
                          "todayFocus": ["倒库后视镜点位校准", "半坡起步防熄火"],
                          "cautionPoints": ["已16天未练车先热身10分钟"],
                          "drillSequence": ["10分钟：离合热身", "40分钟：倒库专项", "30分钟：坡道起步", "10分钟：模拟串练"],
                          "coachScript": "张学员今天别急，咱们先找回离合脚感再拿下倒库和半坡。"
                        }
                        """)
        ))));

        StudentPrepCardVO first = service.getPrepCard(coachUser, 4L, new StudentPrepCardRequest(false));
        assertThat(first.source()).isEqualTo("LLM");
        assertThat(first.cached()).isFalse();
        assertThat(first.readinessLevel()).isEqualTo("ATTENTION");
        assertThat(first.metrics().subject1AvgScore()).isEqualTo(91.5);
        assertThat(first.metrics().latestTrainingScore()).isEqualTo(76);
        assertThat(first.metrics().latestTrainingDate()).isEqualTo("2026-12-10");
        assertThat(first.metrics().recent14dTrainingHours()).isEqualTo("2.0");
        assertThat(first.metrics().worstRepeatSubject()).isEqualTo("SUBJECT2");

        // Second call with identical facts hits LRU cache (0 additional LLM calls)
        StudentPrepCardVO cached = service.getPrepCard(coachUser, 4L, new StudentPrepCardRequest(false));
        assertThat(cached.cached()).isTrue();
        verify(chatModel, times(1)).call(any(Prompt.class));

        // New training added -> fingerprint changes -> cache invalidates and regenerates!
        BizTraining t2 = new BizTraining();
        t2.setId(101L);
        t2.setSchoolId(10L);
        t2.setStudentId(4L);
        t2.setSubjectType("SUBJECT2");
        t2.setTrainingDate(LocalDate.of(2026, 12, 26));
        t2.setScore(88);
        t2.setContent("倒库明显进步");
        when(trainingMapper.selectList(any())).thenReturn(List.of(t2, t1));

        StudentPrepCardVO invalidated = service.getPrepCard(coachUser, 4L, new StudentPrepCardRequest(false));
        assertThat(invalidated.cached()).isFalse();
        assertThat(invalidated.metrics().latestTrainingScore()).isEqualTo(88);
        verify(chatModel, times(2)).call(any(Prompt.class));

        // Force refresh once succeeds, immediate second force refresh hits 30s cooldown (0 LLM)
        StudentPrepCardVO forced = service.getPrepCard(coachUser, 4L, new StudentPrepCardRequest(true));
        assertThat(forced.cached()).isFalse();
        verify(chatModel, times(3)).call(any(Prompt.class));

        clock.advanceSeconds(12);
        StudentPrepCardVO cooled = service.getPrepCard(coachUser, 4L, new StudentPrepCardRequest(true));
        assertThat(cooled.cached()).isTrue();
        assertThat(cooled.cooldownRemainingSeconds()).isEqualTo(18);
        verify(chatModel, times(3)).call(any(Prompt.class));
    }

    @Test
    void studentDisplayNamePhoneIsRedactedBeforeEnteringLlmPromptAndCard() {
        SysCoach coach = new SysCoach();
        coach.setId(20L);
        coach.setUserId(30L);
        coach.setSchoolId(10L);
        when(coachMapper.selectOne(any())).thenReturn(coach);

        SysStudent student = new SysStudent();
        student.setId(9L);
        student.setUserId(109L);
        student.setSchoolId(10L);
        student.setCoachId(20L);
        student.setLearningStage(2);
        when(studentMapper.selectById(9L)).thenReturn(student);

        StudentPortrait phonePortrait = new StudentPortrait(
                9L, 109L, "13812345678", 2, LocalDate.of(2026, 11, 1),
                SubjectMockStats.empty(1), SubjectMockStats.empty(4),
                List.of(), null, 0, 0, null, null, null, null, null, null,
                0, 0.0, 0, 0, 0, 0.0, null, null, 0, null, 20);
        when(detailCollector.collectSingleStudent(eq(10L), eq(20L), eq(30L), eq(9L), eq(90), any()))
                .thenReturn(new CoachStudentDetailFacts.Snapshot(10L, 20L, 30L, 90, LocalDateTime.now(), List.of(phonePortrait)));
        when(trainingMapper.selectList(any())).thenReturn(List.of());
        when(appointmentMapper.selectList(any())).thenReturn(List.of());

        ChatModel chatModel = mock(ChatModel.class);
        ResolvedAgentModelConfig cfg = new ResolvedAgentModelConfig(
                AgentModelScope.COACH, AgentModelProvider.DASHSCOPE_NATIVE,
                "https://dashscope.aliyuncs.com", "qwen-plus", "k", "fp",
                "https://dashscope.aliyuncs.com", 1, 1, 1, AgentModelConfigSource.ROLE);
        when(agentModelResolver.resolve(Roles.COACH)).thenReturn(cfg);
        when(clientCache.getOrCreate(eq(cfg), any())).thenReturn(chatModel);
        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        when(chatModel.call(promptCaptor.capture())).thenThrow(new RuntimeException("force deterministic fallback"));

        StudentPrepCardVO vo = service.getPrepCard(coachUser, 9L, null);
        String sentPrompt = promptCaptor.getValue().getContents();
        assertThat(sentPrompt).doesNotContain("13812345678");
        assertThat(vo.studentName()).doesNotContain("13812345678");
        assertThat(vo.coachScript()).doesNotContain("13812345678");
    }

    private static final class MutableClock extends Clock {
        private final AtomicReference<Instant> current;

        MutableClock(Instant initial) {
            this.current = new AtomicReference<>(initial);
        }

        void advanceSeconds(long seconds) {
            current.updateAndGet(t -> t.plusSeconds(seconds));
        }

        @Override
        public ZoneId getZone() {
            return ZoneId.of("Asia/Shanghai");
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return current.get();
        }
    }
}

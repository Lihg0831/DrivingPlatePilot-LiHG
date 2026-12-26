package com.jiakao.ydt.coachai;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.modelconfig.AgentModelClientCache;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.AgentModelResolver;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.coachai.config.CoachCopilotProperties;
import com.jiakao.ydt.coachai.dto.TrainingCommentExpandRequest;
import com.jiakao.ydt.coachai.dto.TrainingCommentExpandVO;
import com.jiakao.ydt.coachai.service.TrainingCommentExpandService;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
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

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class TrainingCommentExpandServiceTest {

    private SysStudentMapper studentMapper;
    private SysCoachMapper coachMapper;
    private SysUserMapper userMapper;
    private AgentModelResolver agentModelResolver;
    private AgentModelClientCache clientCache;
    private HomeChatModelResolver homeChatModelResolver;
    private CoachCopilotProperties properties;
    private TrainingCommentExpandService service;
    private SecurityUser coachUser;
    private SecurityUser schoolUser;

    @BeforeEach
    void setUp() {
        studentMapper = mock(SysStudentMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        userMapper = mock(SysUserMapper.class);
        agentModelResolver = mock(AgentModelResolver.class);
        clientCache = mock(AgentModelClientCache.class);
        homeChatModelResolver = mock(HomeChatModelResolver.class);
        properties = new CoachCopilotProperties();
        service = new TrainingCommentExpandService(
                studentMapper, coachMapper, userMapper,
                agentModelResolver, clientCache, homeChatModelResolver,
                properties, new ObjectMapper().findAndRegisterModules());
        coachUser = new SecurityUser(201L, "coach1", "", "COACH", 10L, true);
        schoolUser = new SecurityUser(301L, "school1", "", "SCHOOL", 10L, true);
    }

    @Test
    void validatesSubjectScoreDurationAndToneStrictly() {
        assertThatThrownBy(() -> service.expand(coachUser,
                new TrainingCommentExpandRequest(null, "SUBJECT1", 80, new BigDecimal("2.0"), "BALANCED", List.of(), null)))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(400);

        assertThatThrownBy(() -> service.expand(coachUser,
                new TrainingCommentExpandRequest(null, "SUBJECT2", 105, new BigDecimal("2.0"), "BALANCED", List.of(), null)))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(400);

        assertThatThrownBy(() -> service.expand(coachUser,
                new TrainingCommentExpandRequest(null, "SUBJECT2", 80, new BigDecimal("12.5"), "BALANCED", List.of(), null)))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(400);

        assertThatThrownBy(() -> service.expand(coachUser,
                new TrainingCommentExpandRequest(null, "SUBJECT2", 80, BigDecimal.ZERO, "BALANCED", List.of(), null)))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(400);

        assertThatThrownBy(() -> service.expand(coachUser,
                new TrainingCommentExpandRequest(null, "SUBJECT2", 80, new BigDecimal("2.0"), "CASUAL", List.of(), null)))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(400);
    }

    @Test
    void enforcesCoachAndSchoolStudentOwnershipIsolation() {
        SysCoach coach = new SysCoach();
        coach.setId(50L);
        coach.setUserId(201L);
        coach.setSchoolId(10L);
        when(coachMapper.selectOne(any())).thenReturn(coach);

        // Cross-school student -> 403 for both COACH and SCHOOL
        SysStudent otherSchoolStudent = new SysStudent();
        otherSchoolStudent.setId(88L);
        otherSchoolStudent.setSchoolId(99L);
        otherSchoolStudent.setCoachId(50L);
        when(studentMapper.selectById(88L)).thenReturn(otherSchoolStudent);

        TrainingCommentExpandRequest crossSchoolReq = new TrainingCommentExpandRequest(
                88L, "SUBJECT2", 80, new BigDecimal("2.0"), "BALANCED", List.of("倒库稳"), null);
        assertThatThrownBy(() -> service.expand(coachUser, crossSchoolReq))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);
        assertThatThrownBy(() -> service.expand(schoolUser, crossSchoolReq))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);

        // Same school but different coach -> 403 for COACH, allowed for SCHOOL
        SysStudent sameSchoolOtherCoach = new SysStudent();
        sameSchoolOtherCoach.setId(89L);
        sameSchoolOtherCoach.setSchoolId(10L);
        sameSchoolOtherCoach.setCoachId(51L);
        when(studentMapper.selectById(89L)).thenReturn(sameSchoolOtherCoach);
        properties.setLlmEnabled(false);

        TrainingCommentExpandRequest otherCoachReq = new TrainingCommentExpandRequest(
                89L, "SUBJECT2", 80, new BigDecimal("2.0"), "BALANCED", List.of("侧方稳"), null);
        assertThatThrownBy(() -> service.expand(coachUser, otherCoachReq))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);

        TrainingCommentExpandVO schoolOk = service.expand(schoolUser, otherCoachReq);
        assertThat(schoolOk.source()).isEqualTo("FALLBACK");
        assertThat(schoolOk.content()).contains("科目二");
    }

    @Test
    void redactsTagsAndNotesUsesRoleModelFallbackToHomeModelAndEnforcesUtf16AndCodePointBounds() {
        SysCoach coach = new SysCoach();
        coach.setId(50L);
        coach.setUserId(201L);
        coach.setSchoolId(10L);
        when(coachMapper.selectOne(any())).thenReturn(coach);

        SysStudent bound = new SysStudent();
        bound.setId(4L);
        bound.setUserId(404L);
        bound.setSchoolId(10L);
        bound.setCoachId(50L);
        when(studentMapper.selectById(4L)).thenReturn(bound);

        SysUser stuUser = new SysUser();
        stuUser.setId(404L);
        stuUser.setNickname("张学员");
        when(userMapper.selectById(404L)).thenReturn(stuUser);

        // Role model resolver throws 400 -> must transparently fall back to HomeChatModelResolver!
        when(agentModelResolver.resolve("COACH")).thenThrow(new BusinessException(400, "role model unconfigured"));

        ChatModel homeChatModel = mock(ChatModel.class);
        ResolvedAgentModelConfig cfg = new ResolvedAgentModelConfig(
                AgentModelScope.HOME_CHAT, AgentModelProvider.DASHSCOPE_NATIVE,
                "https://dashscope.aliyuncs.com", "qwen-plus", "k", "fp",
                "https://dashscope.aliyuncs.com", 1, 1, 1, AgentModelConfigSource.HOME_CHAT);
        when(homeChatModelResolver.resolveChatModel(any()))
                .thenReturn(new HomeChatModelResolver.ResolvedHomeChatClient(cfg, homeChatModel));

        // Output with >480 UTF-16 chars ending right on a surrogate pair boundary + >400 code point IM draft + <think>
        String oversizedContent = "本次训练表现：" + "好".repeat(472) + "😀😀😀";
        String oversizedIm = "张学员你好！" + "加油👍".repeat(250);
        String llmJson = String.format(
                "<think>思考过程</think>{\"content\":\"%s\",\"nextFocus\":[\"稳住半联动\",\"核对后视镜\"],\"imMessageDraft\":\"%s\"}",
                oversizedContent, oversizedIm);
        when(homeChatModel.call(any(Prompt.class)))
                .thenReturn(new ChatResponse(List.of(new Generation(new AssistantMessage(llmJson)))));

        TrainingCommentExpandRequest req = new TrainingCommentExpandRequest(
                4L, "SUBJECT2", 84, new BigDecimal("2.0"), "ENCOURAGING",
                List.of("倒库稳 13800138000", "biz_training 检查"),
                "联系 13911112222 明天练车");

        TrainingCommentExpandVO vo = service.expand(coachUser, req);

        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(homeChatModel).call(promptCaptor.capture());
        String sent = promptCaptor.getValue().getContents();
        assertThat(sent).doesNotContain("13800138000").doesNotContain("13911112222").doesNotContain("biz_training");

        assertThat(vo.source()).isEqualTo("LLM");
        assertThat(vo.content().length()).isLessThanOrEqualTo(TrainingCommentExpandService.MAX_CONTENT_UTF16_LEN);
        assertThat(Character.isHighSurrogate(vo.content().charAt(vo.content().length() - 1))).isFalse();
        assertThat(vo.imMessageDraft().codePointCount(0, vo.imMessageDraft().length()))
                .isLessThanOrEqualTo(TrainingCommentExpandService.MAX_IM_DRAFT_CODE_POINTS);
        assertThat(vo.nextFocus()).containsExactly("稳住半联动", "核对后视镜");
    }

    @Test
    void fallsBackToDeterministicTemplateWhenBothResolversFail() {
        when(agentModelResolver.resolve(eq("COACH"))).thenThrow(new BusinessException(400, "no key"));
        when(homeChatModelResolver.resolveChatModel(any())).thenThrow(new BusinessException(400, "no home key"));

        TrainingCommentExpandVO vo = service.expand(coachUser, new TrainingCommentExpandRequest(
                null, "SUBJECT3", 75, new BigDecimal("1.5"), "STRICT",
                List.of("学校区域未减速"), "联系13800138000"));

        assertThat(vo.source()).isEqualTo("FALLBACK");
        assertThat(vo.content()).contains("科目三").doesNotContain("13800138000");
        assertThat(vo.content().length()).isLessThanOrEqualTo(480);
        assertThat(vo.nextFocus()).isNotEmpty();
        assertThat(vo.imMessageDraft()).isNotBlank();
    }
}

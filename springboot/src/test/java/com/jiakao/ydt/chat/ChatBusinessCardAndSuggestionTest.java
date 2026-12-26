package com.jiakao.ydt.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatConversationMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.model.ParticipantType;
import com.jiakao.ydt.chat.service.ChatBusinessCardService;
import com.jiakao.ydt.chat.service.ChatContextSuggestionService;
import com.jiakao.ydt.chat.service.ChatConversationService;
import com.jiakao.ydt.chat.service.ChatMessageService;
import com.jiakao.ydt.chat.service.ChatPermissionService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizQuestion;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizQuestionMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ChatBusinessCardAndSuggestionTest {

    private SysSchoolMapper schoolMapper;
    private SysCoachMapper coachMapper;
    private SysStudentMapper studentMapper;
    private SysUserMapper userMapper;
    private BizQuestionMapper questionMapper;
    private BizAppointmentMapper appointmentMapper;
    private ChatPermissionService permissionService;
    private BizChatConversationMapper conversationMapper;
    private BizChatMessageMapper messageMapper;
    private ChatConversationService conversationService;
    private ChatMessageService messageService;
    private HomeChatModelResolver modelResolver;
    private ObjectMapper objectMapper;
    private ChatBusinessCardService cardService;
    private ChatContextSuggestionService suggestionService;

    @BeforeEach
    void setUp() {
        schoolMapper = mock(SysSchoolMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        userMapper = mock(SysUserMapper.class);
        questionMapper = mock(BizQuestionMapper.class);
        appointmentMapper = mock(BizAppointmentMapper.class);
        permissionService = mock(ChatPermissionService.class);
        conversationMapper = mock(BizChatConversationMapper.class);
        messageMapper = mock(BizChatMessageMapper.class);
        conversationService = mock(ChatConversationService.class);
        messageService = mock(ChatMessageService.class);
        modelResolver = mock(HomeChatModelResolver.class);
        objectMapper = new ObjectMapper().findAndRegisterModules();

        cardService = new ChatBusinessCardService(
                schoolMapper, coachMapper, studentMapper, userMapper,
                questionMapper, appointmentMapper, permissionService, objectMapper);
        suggestionService = new ChatContextSuggestionService(
                conversationMapper, messageMapper, schoolMapper, coachMapper,
                conversationService, messageService, modelResolver, objectMapper);
    }

    @AfterEach
    void tearDown() {
        suggestionService.destroy();
    }

    @Test
    void schoolInquiryCardWithCoachBuildsCoachAttributionFromDb() {
        SysSchool school = new SysSchool();
        school.setId(1L);
        school.setShortName("蓝天驾校");
        school.setName("蓝天驾校总校");
        school.setCity("杭州");
        school.setPriceC1(new BigDecimal("3680.00"));
        school.setPriceC2(new BigDecimal("3980.00"));
        school.setStatus(1);

        SysCoach coach = new SysCoach();
        coach.setId(200L);
        coach.setUserId(30L);
        coach.setSchoolId(1L);
        coach.setSpecialty("科目二倒车入库");

        when(permissionService.assertCanStartGuestInquiry(any(), eq(1L), eq(200L)))
                .thenReturn(new ChatPermissionService.InquiryTarget(school, coach, "张教练"));

        BizChatConversation conv = new BizChatConversation();
        conv.setId(500L);
        conv.setConvType(ChatConstants.CONV_GUEST_INQUIRY);
        conv.setSchoolId(1L);

        ChatIdentity guest = ChatIdentity.guest(5L, "访客#1234");
        var built = cardService.buildCard(guest, conv, ChatConstants.MSG_CARD_SCHOOL_INQUIRY,
                Map.of("schoolId", 1L, "coachId", 200L));

        assertThat(built.payloadJson()).contains("蓝天驾校").contains("张教练").contains("3680");
        assertThat(built.previewText()).contains("蓝天驾校").contains("张教练");
    }

    @Test
    void wrongQuestionAndAppointmentCardsValidateOwnershipAndEnrollInviteSchoolOnly() {
        ChatIdentity stu = ChatIdentity.user(10L, Roles.STUDENT, 1L, "学员甲");
        BizChatConversation conv = new BizChatConversation();
        conv.setId(100L);
        conv.setConvType(ChatConstants.CONV_DIRECT);
        conv.setSchoolId(1L);

        // Wrong question card: valid question
        BizQuestion q = new BizQuestion();
        q.setId(77L);
        q.setSubject(1);
        q.setQType(1);
        q.setChapter("交通信号");
        q.setTitle("夜间会车距对向来车150米以外应如何切换灯光？");
        q.setAnswer("A");
        when(questionMapper.selectById(77L)).thenReturn(q);

        var qCard = cardService.buildCard(stu, conv, ChatConstants.MSG_CARD_WRONG_QUESTION, Map.of("questionId", 77L));
        assertThat(qCard.payloadJson()).contains("交通信号").contains("150米");

        // Appointment card belonging to someone else -> 403
        SysStudent mySt = new SysStudent();
        mySt.setId(100L);
        mySt.setUserId(10L);
        when(studentMapper.selectOne(any())).thenReturn(mySt);
        BizAppointment othersAppt = new BizAppointment();
        othersAppt.setId(88L);
        othersAppt.setStudentId(999L);
        when(appointmentMapper.selectById(88L)).thenReturn(othersAppt);

        assertThatThrownBy(() -> cardService.buildCard(stu, conv, ChatConstants.MSG_CARD_APPOINTMENT, Map.of("appointmentId", 88L)))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        // Enroll invite card by non-SCHOOL -> 403
        assertThatThrownBy(() -> cardService.buildCard(stu, conv, ChatConstants.MSG_CARD_ENROLL_INVITE, Map.of()))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);
    }

    @Test
    void coldStartReturnsRolePairQuestionsWithZeroLlmCalls() {
        ChatIdentity guest = ChatIdentity.guest(5L, "访客#1234");
        BizChatConversation conv = new BizChatConversation();
        conv.setId(501L);
        conv.setConvType(ChatConstants.CONV_GUEST_INQUIRY);
        conv.setSchoolId(1L);
        conv.setStatus(ChatConstants.STATUS_ACTIVE);

        BizChatParticipant self = new BizChatParticipant();
        self.setJoinedAtMsgId(0L);
        self.setMembershipStatus(ChatConstants.MEMBERSHIP_ACTIVE);

        when(conversationMapper.selectById(501L)).thenReturn(conv);
        when(conversationService.requireParticipant(guest, 501L)).thenReturn(self);
        when(messageMapper.selectList(any())).thenReturn(List.of());

        var vo = suggestionService.suggest(guest, 501L, null);
        assertThat(vo.source()).isEqualTo("COLD_START");
        assertThat(vo.perspective()).isEqualTo("ASKER");
        assertThat(vo.suggestions()).hasSizeBetween(3, 4);
        verifyNoInteractions(modelResolver);
    }

    @Test
    void suggestionPromptRedactsPhoneBeforeLlmAndAnchorsQuotedMessageAndFallsBackOnError() {
        ChatIdentity guest = ChatIdentity.guest(5L, "访客#1234");
        BizChatConversation conv = new BizChatConversation();
        conv.setId(501L);
        conv.setConvType(ChatConstants.CONV_GUEST_INQUIRY);
        conv.setSchoolId(1L);
        conv.setStatus(ChatConstants.STATUS_ACTIVE);

        BizChatParticipant self = new BizChatParticipant();
        self.setJoinedAtMsgId(0L);
        self.setMembershipStatus(ChatConstants.MEMBERSHIP_ACTIVE);

        BizChatMessage m1 = new BizChatMessage();
        m1.setId(10L);
        m1.setConversationId(501L);
        m1.setSenderRole(Roles.SCHOOL);
        m1.setSenderNameSnapshot("蓝天驾校");
        m1.setMsgType(ChatConstants.MSG_TEXT);
        m1.setContent("我们 C1 全包 3680 元，联系 13800138000 可以安排免费试学");
        m1.setRecalled(0);

        when(conversationMapper.selectById(501L)).thenReturn(conv);
        when(conversationService.requireParticipant(guest, 501L)).thenReturn(self);
        when(messageMapper.selectList(any())).thenReturn(List.of(m1));
        when(messageMapper.selectById(10L)).thenReturn(m1);
        when(messageService.isMessageVisibleToParticipant(m1, self)).thenReturn(true);

        ChatModel mockModel = mock(ChatModel.class);
        when(modelResolver.resolveChatModel(any())).thenReturn(
                new HomeChatModelResolver.ResolvedHomeChatClient(null, mockModel));
        when(mockModel.call(any(Prompt.class))).thenReturn(
                new ChatResponse(List.of(new Generation(new AssistantMessage(
                        "[\"请问3680元包含补考费和模拟费吗？\",\"免费试学需要提前多久预约？\",\"支持分期付款吗？\"]")))));

        var vo = suggestionService.suggest(guest, 501L, 10L);
        assertThat(vo.source()).isEqualTo("LLM");
        assertThat(vo.suggestions()).hasSize(3);

        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(mockModel).call(promptCaptor.capture());
        String promptText = promptCaptor.getValue().getContents();
        assertThat(promptText).doesNotContain("13800138000");
        assertThat(promptText).contains("引用");

        // Now simulate LLM failure -> silent rule fallback returning 3 clean suggestions
        when(mockModel.call(any(Prompt.class))).thenThrow(new RuntimeException("upstream timeout"));
        var fallback = suggestionService.suggest(guest, 501L, 10L);
        assertThat(fallback.source()).isEqualTo("RULE");
        assertThat(fallback.suggestions()).hasSizeBetween(3, 4);
    }
}

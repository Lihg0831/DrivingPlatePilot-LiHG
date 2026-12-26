package com.jiakao.ydt.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.agent.modelconfig.AgentModelConfigSource;
import com.jiakao.ydt.agent.modelconfig.AgentModelProvider;
import com.jiakao.ydt.agent.modelconfig.AgentModelScope;
import com.jiakao.ydt.agent.modelconfig.ResolvedAgentModelConfig;
import com.jiakao.ydt.ai.chatagent.HomeChatModelResolver;
import com.jiakao.ydt.chat.config.ChatAiCopilotProperties;
import com.jiakao.ydt.chat.dto.ChatGroupSummaryRequest;
import com.jiakao.ydt.chat.dto.ChatGroupSummaryVO;
import com.jiakao.ydt.chat.dto.ChatReplyDraftRequest;
import com.jiakao.ydt.chat.dto.ChatReplyDraftVO;
import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatConversationMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.model.ParticipantType;
import com.jiakao.ydt.chat.service.ChatAiCopilotService;
import com.jiakao.ydt.chat.service.ChatConversationService;
import com.jiakao.ydt.chat.service.ChatMessageService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.copilot.service.DocumentRagSnippetLookup;
import com.jiakao.ydt.copilot.service.DocumentRagSnippetLookup.DocumentSnippet;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.reviewinsight.dto.InsightTagVO;
import com.jiakao.ydt.reviewinsight.dto.ReviewInsightVO;
import com.jiakao.ydt.reviewinsight.service.ReviewInsightService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.ai.chat.messages.AssistantMessage;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.ai.chat.model.ChatResponse;
import org.springframework.ai.chat.model.Generation;
import org.springframework.ai.chat.prompt.Prompt;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChatAiCopilotServiceTest {

    private BizChatConversationMapper conversationMapper;
    private BizChatParticipantMapper participantMapper;
    private BizChatMessageMapper messageMapper;
    private SysSchoolMapper schoolMapper;
    private SysCoachMapper coachMapper;
    private SysStudentMapper studentMapper;
    private BizAppointmentMapper appointmentMapper;
    private ChatConversationService conversationService;
    private ChatMessageService messageService;
    private ReviewInsightService reviewInsightService;
    private DocumentRagSnippetLookup ragLookup;
    private HomeChatModelResolver modelResolver;
    private ChatAiCopilotProperties properties;
    private MutableClock clock;
    private ChatAiCopilotService service;

    @BeforeEach
    void setUp() {
        conversationMapper = mock(BizChatConversationMapper.class);
        participantMapper = mock(BizChatParticipantMapper.class);
        messageMapper = mock(BizChatMessageMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        appointmentMapper = mock(BizAppointmentMapper.class);
        conversationService = mock(ChatConversationService.class);
        messageService = mock(ChatMessageService.class);
        reviewInsightService = mock(ReviewInsightService.class);
        ragLookup = mock(DocumentRagSnippetLookup.class);
        modelResolver = mock(HomeChatModelResolver.class);
        properties = new ChatAiCopilotProperties();
        clock = new MutableClock(Instant.parse("2026-12-26T10:00:00Z"));
        service = new ChatAiCopilotService(
                conversationMapper, participantMapper, messageMapper,
                schoolMapper, coachMapper, studentMapper, appointmentMapper,
                conversationService, messageService, reviewInsightService,
                ragLookup, modelResolver, properties,
                new ObjectMapper().findAndRegisterModules(), clock);
    }

    // ==================== #8A Tests ====================

    @Test
    void replyDraftRejectsReadOnlyConversationAndCrossConvQuotedMessage() {
        ChatIdentity school = ChatIdentity.user(30L, Roles.SCHOOL, 1L, "星辰驾校");
        BizChatConversation conv = conv(10L, ChatConstants.CONV_GUEST_INQUIRY, ChatConstants.STATUS_READ_ONLY);
        BizChatParticipant self = participant(10L, 30L, Roles.SCHOOL, ChatConstants.MEMBER_ROLE_MEMBER, ChatConstants.MEMBERSHIP_ACTIVE, 0L, null);
        when(conversationService.requireParticipant(school, 10L)).thenReturn(self);
        when(conversationMapper.selectById(10L)).thenReturn(conv);

        assertThatThrownBy(() -> service.draftReply(school, 10L, null))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);

        // Active conv, but replyToMsgId belongs to another conv -> 403
        conv.setStatus(ChatConstants.STATUS_ACTIVE);
        BizChatMessage foreignMsg = msg(500L, 999L, 50L, Roles.STUDENT, "张三", "别会话内容", 0, null);
        when(messageMapper.selectById(500L)).thenReturn(foreignMsg);
        assertThatThrownBy(() -> service.draftReply(school, 10L, new ChatReplyDraftRequest(500L, "PROFESSIONAL", null)))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);
    }

    @Test
    void replyDraftIsolatesInternalCollabBetweenSchoolAndCoachAndBlocksMarketingPitch() {
        ChatIdentity school = ChatIdentity.user(30L, Roles.SCHOOL, 1L, "星辰驾校");
        BizChatConversation directInternal = conv(11L, ChatConstants.CONV_DIRECT, ChatConstants.STATUS_ACTIVE);
        BizChatParticipant self = participant(11L, 30L, Roles.SCHOOL, ChatConstants.MEMBER_ROLE_MEMBER, ChatConstants.MEMBERSHIP_ACTIVE, 0L, null);
        BizChatParticipant peerCoach = participant(11L, 20L, Roles.COACH, ChatConstants.MEMBER_ROLE_MEMBER, ChatConstants.MEMBERSHIP_ACTIVE, 0L, null);

        when(conversationService.requireParticipant(school, 11L)).thenReturn(self);
        when(conversationMapper.selectById(11L)).thenReturn(directInternal);
        when(participantMapper.selectList(any())).thenReturn(List.of(self, peerCoach));
        when(messageMapper.selectList(any())).thenReturn(List.of(
                msg(1L, 11L, 20L, Roles.COACH, "李教练", "本周六排班我已确认", 0, null)));

        // LLM tries to output external marketing pitch -> guard rejects and falls back to internal collab draft!
        ChatModel chatModel = mock(ChatModel.class);
        when(modelResolver.resolveChatModel(any())).thenReturn(homeClient(chatModel));
        when(chatModel.call(any(Prompt.class))).thenReturn(chatResponse("{\"draftText\":\"欢迎咨询报名，C1参考价3680元，随时为您解答！\"}"));

        ChatReplyDraftVO vo = service.draftReply(school, 11L, new ChatReplyDraftRequest(null, "PROFESSIONAL", null));
        assertThat(vo.contextMode()).isEqualTo(ChatReplyDraftVO.MODE_INTERNAL_COLLAB);
        assertThat(vo.source()).isEqualTo(ChatReplyDraftVO.SOURCE_FALLBACK);
        assertThat(vo.draftText()).doesNotContain("欢迎咨询报名").doesNotContain("C1参考价");
        verify(schoolMapper, never()).selectById(any());
        verify(reviewInsightService, never()).getPublicBatch(anyString(), any());
    }

    @Test
    void replyDraftSchoolExternalUsesPublicFieldsReviewInsightBatchAndRagWithoutPrivateFields() {
        ChatIdentity school = ChatIdentity.user(30L, Roles.SCHOOL, 1L, "星辰驾校");
        BizChatConversation guestConv = conv(12L, ChatConstants.CONV_GUEST_INQUIRY, ChatConstants.STATUS_ACTIVE);
        BizChatParticipant self = participant(12L, 30L, Roles.SCHOOL, ChatConstants.MEMBER_ROLE_MEMBER, ChatConstants.MEMBERSHIP_ACTIVE, 0L, null);

        SysSchool sysSchool = new SysSchool();
        sysSchool.setId(1L);
        sysSchool.setName("星辰示范驾校");
        sysSchool.setShortName("星辰驾校");
        sysSchool.setCity("武汉");
        sysSchool.setAddress("光谷广场A座");
        sysSchool.setWorkHours("08:00-18:00");
        sysSchool.setPriceC1(new BigDecimal("3680"));
        sysSchool.setPriceC2(new BigDecimal("3980"));
        sysSchool.setContactPhone("13800138888");
        sysSchool.setContactEmail("secret@school.com");
        sysSchool.setLicenseNo("LIC-SECRET-999");

        when(conversationService.requireParticipant(school, 12L)).thenReturn(self);
        when(conversationMapper.selectById(12L)).thenReturn(guestConv);
        when(participantMapper.selectList(any())).thenReturn(List.of(self));
        when(schoolMapper.selectById(1L)).thenReturn(sysSchool);
        when(messageMapper.selectList(any())).thenReturn(List.of(
                msg(2L, 12L, null, ChatConstants.ROLE_GUEST, "访客", "请问C1学费多少，包含考试费吗？", 0, null)));

        ReviewInsightVO insight = new ReviewInsightVO(
                "SCHOOL", 1L, "READY", 15, 10, 4.9, "口碑优秀", List.of(),
                List.of(new InsightTagVO("教学耐心", 8), new InsightTagVO("约车方便", 6), new InsightTagVO("场地大", 3)),
                List.of(), true, LocalDateTime.now());
        when(reviewInsightService.getPublicBatch("SCHOOL", List.of(1L))).thenReturn(Map.of(1L, insight));
        when(ragLookup.lookup(anyString(), any(), anyLong()))
                .thenReturn(List.of(new DocumentSnippet("驾校报名费用说明", "报名费不含考场考试费")));

        ChatModel chatModel = mock(ChatModel.class);
        when(modelResolver.resolveChatModel(any())).thenReturn(homeClient(chatModel));
        when(chatModel.call(any(Prompt.class))).thenReturn(
                chatResponse("<think>思考</think>{\"draftText\":\"您好！本校C1参考价3680元、C2参考价3980元，支持周末灵活约车。\"}"));

        ChatReplyDraftVO vo = service.draftReply(school, 12L, new ChatReplyDraftRequest(null, "PROFESSIONAL", null));

        assertThat(vo.contextMode()).isEqualTo(ChatReplyDraftVO.MODE_SCHOOL_EXTERNAL);
        assertThat(vo.source()).isEqualTo(ChatReplyDraftVO.SOURCE_LLM);
        assertThat(vo.referencedFacts()).anyMatch(s -> s.contains("C1参考价 3680"))
                .anyMatch(s -> s.contains("口碑亮点：教学耐心、约车方便"));
        assertThat(vo.ragEvidence()).containsExactly("驾校报名费用说明");

        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).call(promptCaptor.capture());
        String promptText = promptCaptor.getValue().getContents();
        assertThat(promptText).doesNotContain("13800138888").doesNotContain("secret@school.com").doesNotContain("LIC-SECRET-999");
    }

    @Test
    void replyDraftCoachDirectInjectsStageOnlyForBoundStudentNotUnboundAppointmentStudent() {
        ChatIdentity coachIdentity = ChatIdentity.user(20L, Roles.COACH, 1L, "李教练");
        BizChatConversation direct = conv(15L, ChatConstants.CONV_DIRECT, ChatConstants.STATUS_ACTIVE);
        BizChatParticipant self = participant(15L, 20L, Roles.COACH, ChatConstants.MEMBER_ROLE_MEMBER, ChatConstants.MEMBERSHIP_ACTIVE, 0L, null);
        BizChatParticipant peerStu = participant(15L, 40L, Roles.STUDENT, ChatConstants.MEMBER_ROLE_MEMBER, ChatConstants.MEMBERSHIP_ACTIVE, 0L, null);

        SysCoach coach = new SysCoach();
        coach.setId(5L);
        coach.setUserId(20L);
        coach.setSchoolId(1L);
        coach.setSpecialty("科目二倒库/科三路考");
        coach.setIntro("10年教龄，联系13900139000");
        coach.setLicenseNo("COACH-SECRET-01");

        // Same-school student bound to ANOTHER coach (coachId = 99) -> must NOT inject learningStage!
        SysStudent unboundStudent = new SysStudent();
        unboundStudent.setId(8L);
        unboundStudent.setUserId(40L);
        unboundStudent.setSchoolId(1L);
        unboundStudent.setCoachId(99L);
        unboundStudent.setLearningStage(3);

        BizAppointment appt = new BizAppointment();
        appt.setId(301L);
        appt.setSchoolId(1L);
        appt.setCoachId(5L);
        appt.setStudentId(8L);
        appt.setSubjectType("SUBJECT2");
        appt.setStatus("BOOKED");
        appt.setAppointmentTime(LocalDateTime.of(2026, 12, 27, 14, 0));

        when(conversationService.requireParticipant(coachIdentity, 15L)).thenReturn(self);
        when(conversationMapper.selectById(15L)).thenReturn(direct);
        when(participantMapper.selectList(any())).thenReturn(List.of(self, peerStu));
        when(coachMapper.selectOne(any())).thenReturn(coach);
        when(studentMapper.selectOne(any())).thenReturn(unboundStudent);
        when(appointmentMapper.selectList(any())).thenReturn(List.of(appt));
        when(messageMapper.selectList(any())).thenReturn(List.of());
        when(ragLookup.lookup(anyString(), any(), anyLong())).thenReturn(List.of());
        properties.setLlmEnabled(false);

        ChatReplyDraftVO vo = service.draftReply(coachIdentity, 15L, null);
        assertThat(vo.contextMode()).isEqualTo(ChatReplyDraftVO.MODE_COACH_STUDENT);
        assertThat(vo.referencedFacts()).noneMatch(f -> f.contains("学员阶段"));
        assertThat(vo.referencedFacts()).anyMatch(f -> f.contains("待练预约"));

        // Now bind student to this coach -> stage IS injected
        unboundStudent.setCoachId(5L);
        ChatReplyDraftVO boundVo = service.draftReply(coachIdentity, 15L, null);
        assertThat(boundVo.referencedFacts()).anyMatch(f -> f.contains("学员阶段：科目三"));
    }

    // ==================== #8B Tests ====================

    @Test
    void groupSummaryChecksParticipantBeforeGroupTypeToPreventEnumeration() {
        ChatIdentity outsider = ChatIdentity.user(99L, Roles.STUDENT, 1L, "外人");
        when(conversationService.requireParticipant(outsider, 100L))
                .thenThrow(new BusinessException(403, "您不是该会话的成员"));

        assertThatThrownBy(() -> service.summarizeGroup(outsider, 100L, null))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(403);
        verify(conversationMapper, never()).selectById(100L);

        // Member on a DIRECT conversation gets 400
        ChatIdentity member = ChatIdentity.user(40L, Roles.STUDENT, 1L, "学员");
        when(conversationService.requireParticipant(member, 101L))
                .thenReturn(participant(101L, 40L, Roles.STUDENT, ChatConstants.MEMBER_ROLE_MEMBER, ChatConstants.MEMBERSHIP_ACTIVE, 0L, null));
        when(conversationMapper.selectById(101L)).thenReturn(conv(101L, ChatConstants.CONV_DIRECT, ChatConstants.STATUS_ACTIVE));

        assertThatThrownBy(() -> service.summarizeGroup(member, 101L, null))
                .isInstanceOf(BusinessException.class).extracting("code").isEqualTo(400);
    }

    @Test
    void groupSummaryEnforcesReadOnlyLeftWaterlineNeverFailsOpenAndNeverReadsReplySnapshot() {
        ChatIdentity leftMember = ChatIdentity.user(41L, Roles.STUDENT, 1L, "退群学员");
        BizChatConversation group = conv(200L, ChatConstants.CONV_COACH_STUDENT_GROUP, ChatConstants.STATUS_ACTIVE);

        // Case 1: READ_ONLY_LEFT with null leftAtMsgId -> fail closed (maxVisible = 0 -> INSUFFICIENT_MESSAGES)
        BizChatParticipant leftNullWatermark = participant(
                200L, 41L, Roles.STUDENT, ChatConstants.MEMBER_ROLE_MEMBER, ChatConstants.MEMBERSHIP_READ_ONLY_LEFT, 0L, null);
        when(conversationService.requireParticipant(leftMember, 200L)).thenReturn(leftNullWatermark);
        when(conversationMapper.selectById(200L)).thenReturn(group);
        when(messageMapper.selectList(any())).thenReturn(List.of(
                msg(5L, 200L, 20L, Roles.COACH, "李教练", "退群后不该看到", 0, null),
                msg(4L, 200L, 20L, Roles.COACH, "李教练", "退群后不该看到2", 0, null),
                msg(3L, 200L, 20L, Roles.COACH, "李教练", "退群后不该看到3", 0, null)));
        when(messageMapper.selectCount(any())).thenReturn(0L);

        ChatGroupSummaryVO closed = service.summarizeGroup(leftMember, 200L, null);
        assertThat(closed.status()).isEqualTo(ChatGroupSummaryVO.STATUS_INSUFFICIENT_MESSAGES);
        assertThat(closed.analyzedCount()).isZero();
        assertThat(closed.canPinEssence()).isFalse();

        // Case 2: READ_ONLY_LEFT with leftAtMsgId = 10 -> excludes msg 11 and ignores replySnapshotJson secret
        BizChatParticipant leftAt10 = participant(
                200L, 41L, Roles.STUDENT, ChatConstants.MEMBER_ROLE_MEMBER, ChatConstants.MEMBERSHIP_READ_ONLY_LEFT, 2L, 10L);
        when(conversationService.requireParticipant(leftMember, 200L)).thenReturn(leftAt10);
        when(messageMapper.selectList(any())).thenReturn(List.of(
                msg(11L, 200L, 20L, Roles.COACH, "李教练", "退群后的秘密消息", 0, null),
                msg(10L, 200L, 20L, Roles.COACH, "李教练", "周六早上八点练车", 0, "{\"summary\":\"SNAPSHOT_SECRET_XYZ\"}"),
                msg(8L, 200L, 41L, Roles.STUDENT, "学员", "收到教练周六准时到", 0, null),
                msg(5L, 200L, 20L, Roles.COACH, "李教练", "请大家记得带身份证", 0, null)));

        ChatModel chatModel = mock(ChatModel.class);
        when(modelResolver.resolveChatModel(any())).thenReturn(homeClient(chatModel));
        when(chatModel.call(any(Prompt.class))).thenReturn(chatResponse("""
                {"headline":"周六练车安排","keyPoints":["周六早8点练车","携带身份证"],"actionItems":["准时到场"],"unresolvedQuestions":[],"essenceDraft":"【群纪要】周六早8点带身份证练车"}
                """));

        ChatGroupSummaryVO vo = service.summarizeGroup(leftMember, 200L, null);
        assertThat(vo.status()).isEqualTo(ChatGroupSummaryVO.STATUS_READY);
        assertThat(vo.analyzedCount()).isEqualTo(3);
        assertThat(vo.canPinEssence()).isFalse();

        ArgumentCaptor<Prompt> promptCaptor = ArgumentCaptor.forClass(Prompt.class);
        verify(chatModel).call(promptCaptor.capture());
        String sent = promptCaptor.getValue().getContents();
        assertThat(sent).doesNotContain("退群后的秘密消息").doesNotContain("SNAPSHOT_SECRET_XYZ");
    }

    @Test
    void groupSummarySharesPureContentCacheWhileRecomputingPermissionsAndPinnedCountLive() {
        ChatIdentity owner = ChatIdentity.user(20L, Roles.COACH, 1L, "李教练");
        ChatIdentity member = ChatIdentity.user(40L, Roles.STUDENT, 1L, "张学员");
        BizChatConversation group = conv(201L, ChatConstants.CONV_COACH_STUDENT_GROUP, ChatConstants.STATUS_ACTIVE);

        BizChatParticipant ownerPart = participant(201L, 20L, Roles.COACH, ChatConstants.MEMBER_ROLE_OWNER, ChatConstants.MEMBERSHIP_ACTIVE, 0L, null);
        BizChatParticipant memberPart = participant(201L, 40L, Roles.STUDENT, ChatConstants.MEMBER_ROLE_MEMBER, ChatConstants.MEMBERSHIP_ACTIVE, 0L, null);

        when(conversationService.requireParticipant(owner, 201L)).thenReturn(ownerPart);
        when(conversationService.requireParticipant(member, 201L)).thenReturn(memberPart);
        when(conversationMapper.selectById(201L)).thenReturn(group);

        List<BizChatMessage> msgs = List.of(
                msg(30L, 201L, 20L, Roles.COACH, "李教练", "明天科二模拟考", 0, null),
                msg(29L, 201L, 40L, Roles.STUDENT, "张学员", "收到，我带好准考证", 0, null),
                msg(28L, 201L, 20L, Roles.COACH, "李教练", "请各位提前15分钟到", 0, null));
        when(messageMapper.selectList(any())).thenReturn(msgs);
        when(messageMapper.selectCount(any())).thenReturn(2L).thenReturn(4L);

        ChatModel chatModel = mock(ChatModel.class);
        when(modelResolver.resolveChatModel(any())).thenReturn(homeClient(chatModel));
        when(chatModel.call(any(Prompt.class))).thenReturn(chatResponse("""
                {"headline":"明日科二模拟安排","keyPoints":["提前15分钟到场"],"actionItems":["带好准考证"],"unresolvedQuestions":[],"essenceDraft":"【精华】明日科二模拟提前15分钟到场"}
                """));

        // Owner generates summary (cached=false, canPinEssence=true, currentPinnedCount=2)
        ChatGroupSummaryVO ownerVo = service.summarizeGroup(owner, 201L, new ChatGroupSummaryRequest(50, false));
        assertThat(ownerVo.cached()).isFalse();
        assertThat(ownerVo.canPinEssence()).isTrue();
        assertThat(ownerVo.currentPinnedCount()).isEqualTo(2);
        assertThat(ownerVo.maxPinnedCount()).isEqualTo(5);

        // Regular member with same visible messages hits content cache (0 LLM), gets live canPinEssence=false & currentPinnedCount=4!
        ChatGroupSummaryVO memberVo = service.summarizeGroup(member, 201L, new ChatGroupSummaryRequest(50, false));
        assertThat(memberVo.cached()).isTrue();
        assertThat(memberVo.canPinEssence()).isFalse();
        assertThat(memberVo.currentPinnedCount()).isEqualTo(4);
        assertThat(memberVo.headline()).isEqualTo("明日科二模拟安排");
        verify(chatModel, times(1)).call(any(Prompt.class));

        // Owner force refresh once succeeds, second within 20s hits cooldown
        when(messageMapper.selectCount(any())).thenReturn(4L);
        ChatGroupSummaryVO forced = service.summarizeGroup(owner, 201L, new ChatGroupSummaryRequest(50, true));
        assertThat(forced.cached()).isFalse();
        verify(chatModel, times(2)).call(any(Prompt.class));

        clock.advanceSeconds(5);
        ChatGroupSummaryVO cooled = service.summarizeGroup(owner, 201L, new ChatGroupSummaryRequest(50, true));
        assertThat(cooled.cached()).isTrue();
        assertThat(cooled.cooldownRemainingSeconds()).isEqualTo(15);
        verify(chatModel, times(2)).call(any(Prompt.class));
    }

    private static BizChatConversation conv(Long id, String type, String status) {
        BizChatConversation c = new BizChatConversation();
        c.setId(id);
        c.setConvType(type);
        c.setStatus(status);
        c.setTitle("测试会话");
        return c;
    }

    private static BizChatParticipant participant(
            Long convId, Long userId, String roleCode, String memberRole, String status, Long joinedAt, Long leftAt) {
        BizChatParticipant p = new BizChatParticipant();
        p.setConversationId(convId);
        p.setIdentityType(ParticipantType.USER.name());
        p.setUserId(userId);
        p.setGuestSessionId(0L);
        p.setRoleCode(roleCode);
        p.setMemberRole(memberRole);
        p.setMembershipStatus(status);
        p.setJoinedAtMsgId(joinedAt);
        p.setLeftAtMsgId(leftAt);
        return p;
    }

    private static BizChatMessage msg(
            Long id, Long convId, Long senderUserId, String senderRole, String senderName,
            String content, int recalled, String replySnapshotJson) {
        BizChatMessage m = new BizChatMessage();
        m.setId(id);
        m.setConversationId(convId);
        m.setSenderIdentityType(senderUserId == null ? ParticipantType.GUEST.name() : ParticipantType.USER.name());
        m.setSenderUserId(senderUserId);
        m.setSenderRole(senderRole);
        m.setSenderNameSnapshot(senderName);
        m.setMsgType(ChatConstants.MSG_TEXT);
        m.setContent(content);
        m.setRecalled(recalled);
        m.setReplySnapshotJson(replySnapshotJson);
        m.setCreateTime(LocalDateTime.of(2026, 12, 26, 17, (int) (id % 60)));
        return m;
    }

    private static HomeChatModelResolver.ResolvedHomeChatClient homeClient(ChatModel model) {
        ResolvedAgentModelConfig cfg = new ResolvedAgentModelConfig(
                AgentModelScope.HOME_CHAT, AgentModelProvider.DASHSCOPE_NATIVE,
                "https://dashscope.aliyuncs.com", "qwen-plus", "k", "fp",
                "https://dashscope.aliyuncs.com", 1, 1, 1, AgentModelConfigSource.HOME_CHAT);
        return new HomeChatModelResolver.ResolvedHomeChatClient(cfg, model);
    }

    private static ChatResponse chatResponse(String text) {
        return new ChatResponse(List.of(new Generation(new AssistantMessage(text))));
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

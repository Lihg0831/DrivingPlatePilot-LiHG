package com.jiakao.ydt.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.chat.dto.ChatMessageVO;
import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.entity.BizChatGuestSession;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatConversationMapper;
import com.jiakao.ydt.chat.mapper.BizChatGuestSessionMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageReactionMapper;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.model.ChatWsFrame;
import com.jiakao.ydt.chat.model.ParticipantType;
import com.jiakao.ydt.chat.service.ChatBusinessCardBuilder;
import com.jiakao.ydt.chat.service.ChatBusinessCardService;
import com.jiakao.ydt.chat.service.ChatContextSuggestionService;
import com.jiakao.ydt.chat.service.ChatConversationService;
import com.jiakao.ydt.chat.service.ChatForwardPolicy;
import com.jiakao.ydt.chat.service.ChatGroupSyncService;
import com.jiakao.ydt.chat.service.ChatGuestSessionService;
import com.jiakao.ydt.chat.service.ChatIdentityResolver;
import com.jiakao.ydt.chat.service.ChatMessageService;
import com.jiakao.ydt.chat.service.ChatPermissionService;
import com.jiakao.ydt.chat.service.ChatStateStore;
import com.jiakao.ydt.chat.ws.ChatRealtimeBroadcaster;
import com.jiakao.ydt.chat.ws.ChatWebSocketHandler;
import com.jiakao.ydt.chat.ws.ChatWsConfig;
import com.jiakao.ydt.chat.ws.ChatWsHandshakeInterceptor;
import com.jiakao.ydt.chat.ws.ChatWsSessionRegistry;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizAppointment;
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
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistration;
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ChatCodeReviewRegressionTest {

    // C1: AFTER_COMMIT event listener methods must run in Propagation.REQUIRES_NEW
    @Test
    void groupSyncEventMethodsDeclareRequiresNewTransactionPropagation() throws Exception {
        String[][] methods = {
                {"syncSchoolCoachGroup", Long.class.getName()},
                {"syncCoachStudentGroup", Long.class.getName()},
                {"onStudentEnrolled", Long.class.getName(), Long.class.getName(), Long.class.getName()},
                {"onAppointmentStatusChanged", Long.class.getName(), Long.class.getName()},
                {"onStudentStageChanged", Long.class.getName(), "int"},
                {"onUserStatusChanged", Long.class.getName(), "int"},
                {"onSchoolStatusChanged", Long.class.getName(), "int"},
        };
        for (Method m : ChatGroupSyncService.class.getDeclaredMethods()) {
            for (String[] sig : methods) {
                if (m.getName().equals(sig[0])) {
                    Transactional tx = m.getAnnotation(Transactional.class);
                    assertThat(tx).as("Method %s must be @Transactional", m.getName()).isNotNull();
                    assertThat(tx.propagation())
                            .as("AFTER_COMMIT target %s must use Propagation.REQUIRES_NEW", m.getName())
                            .isEqualTo(Propagation.REQUIRES_NEW);
                }
            }
        }
    }

    // I1: ChatRealtimeBroadcaster defers WS send until transaction afterCommit when TX active
    @Test
    void broadcasterDefersSendUntilTransactionAfterCommit() {
        ChatWsSessionRegistry registry = mock(ChatWsSessionRegistry.class);
        BizChatParticipantMapper partMapper = mock(BizChatParticipantMapper.class);
        ChatRealtimeBroadcaster broadcaster = new ChatRealtimeBroadcaster(registry, partMapper);
        ChatWsFrame frame = ChatWsFrame.of("MSG_NEW", 1L, Map.of("k", "v"));

        TransactionSynchronizationManager.initSynchronization();
        TransactionSynchronizationManager.setActualTransactionActive(true);
        try {
            broadcaster.sendToIdentity("USER:10", frame);
            verify(registry, never()).sendToIdentity(any(), any());

            for (TransactionSynchronization sync : TransactionSynchronizationManager.getSynchronizations()) {
                sync.afterCommit();
            }
            verify(registry).sendToIdentity("USER:10", frame);
        } finally {
            TransactionSynchronizationManager.setActualTransactionActive(false);
            TransactionSynchronizationManager.clearSynchronization();
        }
    }

    // C2: listMessagesAround on a pre-join pinned essence must NOT return pre-join ordinary messages
    @Test
    void listMessagesAroundPinnedEssenceBlocksPreJoinOrdinaryMessagesForLateJoiner() {
        BizChatConversationMapper convMapper = mock(BizChatConversationMapper.class);
        BizChatParticipantMapper partMapper = mock(BizChatParticipantMapper.class);
        BizChatMessageMapper msgMapper = mock(BizChatMessageMapper.class);
        BizChatMessageReactionMapper reactMapper = mock(BizChatMessageReactionMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        ChatConversationService convService = mock(ChatConversationService.class);
        ChatPermissionService permService = mock(ChatPermissionService.class);
        ChatForwardPolicy forwardPolicy = mock(ChatForwardPolicy.class);
        ChatRealtimeBroadcaster broadcaster = mock(ChatRealtimeBroadcaster.class);
        ChatMessageService msgService = new ChatMessageService(
                convMapper, partMapper, msgMapper, reactMapper, userMapper,
                convService, permService, mock(ChatGuestSessionService.class), forwardPolicy,
                broadcaster, new ObjectMapper(), (ChatBusinessCardBuilder) null);

        BizChatConversation group = new BizChatConversation();
        group.setId(500L);
        group.setConvType(ChatConstants.CONV_COACH_STUDENT_GROUP);
        group.setStatus(ChatConstants.STATUS_ACTIVE);
        when(convMapper.selectById(500L)).thenReturn(group);

        ChatIdentity lateStudent = ChatIdentity.user(99L, Roles.STUDENT, 1L, "晚入学员");
        BizChatParticipant self = new BizChatParticipant();
        self.setConversationId(500L);
        self.setIdentityType(ParticipantType.USER.name());
        self.setUserId(99L);
        self.setMembershipStatus(ChatConstants.MEMBERSHIP_ACTIVE);
        self.setJoinedAtMsgId(100L);
        when(convService.requireParticipant(lateStudent, 500L)).thenReturn(self);

        BizChatMessage essence = new BizChatMessage();
        essence.setId(5L);
        essence.setConversationId(500L);
        essence.setIsPinnedEssence(1);
        essence.setRecalled(0);
        essence.setMsgType(ChatConstants.MSG_TEXT);
        essence.setContent("置顶精华");
        essence.setSenderIdentityType(ParticipantType.USER.name());
        essence.setSenderUserId(20L);
        when(msgMapper.selectById(5L)).thenReturn(essence);

        // Simulate DB returning before=[], after=[#6 (pre-join leaked if query missed gt(100)), #101]
        // Capture the SQL wrapper for afterQ and verify it constrains id > 100
        BizChatMessage postJoin = new BizChatMessage();
        postJoin.setId(101L);
        postJoin.setConversationId(500L);
        postJoin.setIsPinnedEssence(0);
        postJoin.setRecalled(0);
        postJoin.setMsgType(ChatConstants.MSG_TEXT);
        postJoin.setContent("入群后消息");
        postJoin.setSenderIdentityType(ParticipantType.USER.name());
        postJoin.setSenderUserId(20L);

        when(msgMapper.selectList(any())).thenAnswer(inv -> {
            Object wrapper = inv.getArgument(0);
            // Inspect generated SQL segment params for minExclusive (100L)
            String expr = wrapper.toString();
            // Return pre-join msg #6 if minExclusive wasn't applied!
            if (wrapper instanceof com.baomidou.mybatisplus.core.conditions.AbstractWrapper<?, ?, ?> aw) {
                Map<String, Object> params = aw.getParamNameValuePairs();
                boolean hasMin100 = params.values().stream().anyMatch(v -> Long.valueOf(100L).equals(v));
                if (!hasMin100) {
                    BizChatMessage leaked = new BizChatMessage();
                    leaked.setId(6L);
                    leaked.setConversationId(500L);
                    leaked.setRecalled(0);
                    leaked.setMsgType(ChatConstants.MSG_TEXT);
                    leaked.setContent("入群前泄密消息");
                    leaked.setSenderIdentityType(ParticipantType.USER.name());
                    leaked.setSenderUserId(20L);
                    return List.of(leaked);
                }
            }
            return List.of();
        });
        when(partMapper.selectList(any())).thenReturn(List.of(self));
        when(reactMapper.selectList(any())).thenReturn(List.of());

        List<ChatMessageVO> rows = msgService.listMessagesAround(lateStudent, 500L, 5L, 10);
        assertThat(rows).extracting(ChatMessageVO::id).doesNotContain(6L);
    }

    // C3: Departed READ_ONLY_LEFT member must be blocked with 403 on POST /suggestions
    @Test
    void suggestRejectsDepartedOrReadOnlyMemberWith403() {
        BizChatConversationMapper convMapper = mock(BizChatConversationMapper.class);
        BizChatMessageMapper msgMapper = mock(BizChatMessageMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        ChatConversationService convService = mock(ChatConversationService.class);
        ChatMessageService msgService = mock(ChatMessageService.class);
        ChatContextSuggestionService svc = new ChatContextSuggestionService(
                convMapper, msgMapper, schoolMapper, coachMapper,
                convService, msgService, (com.jiakao.ydt.ai.chatagent.HomeChatModelResolver) null,
                new ObjectMapper());

        BizChatConversation conv = new BizChatConversation();
        conv.setId(600L);
        conv.setConvType(ChatConstants.CONV_COACH_STUDENT_GROUP);
        conv.setStatus(ChatConstants.STATUS_ACTIVE);
        when(convMapper.selectById(600L)).thenReturn(conv);

        ChatIdentity departed = ChatIdentity.user(88L, Roles.STUDENT, 1L, "已结业学员");
        BizChatParticipant self = new BizChatParticipant();
        self.setConversationId(600L);
        self.setMembershipStatus(ChatConstants.MEMBERSHIP_READ_ONLY_LEFT);
        self.setLeftAtMsgId(50L);
        when(convService.requireParticipant(departed, 600L)).thenReturn(self);

        assertThatThrownBy(() -> svc.suggest(departed, 600L, null))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("只读");
    }

    // C4: Re-enabling a user must NOT blindly unfreeze cross-school or ended-appointment READ_ONLY chats
    @Test
    void reEnablingUserDoesNotUnfreezeUnauthorizedReadOnlyDirectChat() {
        BizChatConversationMapper convMapper = mock(BizChatConversationMapper.class);
        BizChatParticipantMapper partMapper = mock(BizChatParticipantMapper.class);
        BizChatMessageMapper msgMapper = mock(BizChatMessageMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        ChatPermissionService permService = mock(ChatPermissionService.class);
        ChatGroupSyncService syncService = new ChatGroupSyncService(
                convMapper, partMapper, msgMapper, userMapper, studentMapper,
                coachMapper, schoolMapper, permService, null, null);

        SysUser studentUser = new SysUser();
        studentUser.setId(10L);
        studentUser.setRoleCode(Roles.STUDENT);
        studentUser.setStatus(1);
        when(userMapper.selectById(10L)).thenReturn(studentUser);

        BizChatParticipant selfP = new BizChatParticipant();
        selfP.setConversationId(900L);
        selfP.setIdentityType(ParticipantType.USER.name());
        selfP.setUserId(10L);

        BizChatParticipant otherP = new BizChatParticipant();
        otherP.setConversationId(900L);
        otherP.setIdentityType(ParticipantType.USER.name());
        otherP.setUserId(20L);
        otherP.setRoleCode(Roles.COACH);

        BizChatConversation frozenChat = new BizChatConversation();
        frozenChat.setId(900L);
        frozenChat.setConvType(ChatConstants.CONV_DIRECT);
        frozenChat.setStatus(ChatConstants.STATUS_READ_ONLY);

        when(partMapper.selectList(any())).thenReturn(List.of(selfP), List.of(selfP, otherP));
        when(convMapper.selectById(900L)).thenReturn(frozenChat);
        when(permService.assertCanStartDirect(any(), eq(20L)))
                .thenThrow(new BusinessException(403, "无活跃约车或已跨校"));

        syncService.onUserStatusChanged(10L, 1);

        assertThat(frozenChat.getStatus()).isEqualTo(ChatConstants.STATUS_READ_ONLY);
        verify(convMapper, never()).updateById(any());
    }

    // C5: SCHOOL must NOT forward CARD_SCHOOL_INQUIRY to an enrolled STUDENT direct chat
    @Test
    void schoolCannotForwardSchoolInquiryCardToEnrolledStudentDirectChat() {
        ChatPermissionService permService = mock(ChatPermissionService.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        BizChatParticipantMapper partMapper = mock(BizChatParticipantMapper.class);
        ChatForwardPolicy policy = new ChatForwardPolicy(permService, coachMapper, schoolMapper, partMapper);

        ChatIdentity schoolActor = ChatIdentity.user(300L, Roles.SCHOOL, 10L, "安心驾校");
        SysSchool mySchool = new SysSchool();
        mySchool.setId(10L);
        mySchool.setUserId(300L);
        when(permService.findSchoolByUserId(300L)).thenReturn(mySchool);

        BizChatMessage inquiryCard = new BizChatMessage();
        inquiryCard.setMsgType(ChatConstants.MSG_CARD_SCHOOL_INQUIRY);
        inquiryCard.setRecalled(0);

        BizChatConversation studentDirect = new BizChatConversation();
        studentDirect.setId(701L);
        studentDirect.setConvType(ChatConstants.CONV_DIRECT);
        studentDirect.setSchoolId(10L);
        studentDirect.setStatus(ChatConstants.STATUS_ACTIVE);

        BizChatParticipant schoolPart = new BizChatParticipant();
        schoolPart.setUserId(300L);
        schoolPart.setRoleCode(Roles.SCHOOL);
        BizChatParticipant studentPart = new BizChatParticipant();
        studentPart.setUserId(101L);
        studentPart.setRoleCode(Roles.STUDENT);
        when(partMapper.selectList(any())).thenReturn(List.of(schoolPart, studentPart));

        assertThatThrownBy(() -> policy.assertForwardable(schoolActor, inquiryCard, studentDirect))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("本校教练");
    }

    // I2: CARD_APPOINTMENT rejected in group chat; CARD_ENROLL_INVITE rejected for COACH direct chat
    @Test
    void businessCardsEnforceConversationScope() {
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        BizQuestionMapper questionMapper = mock(BizQuestionMapper.class);
        BizAppointmentMapper apptMapper = mock(BizAppointmentMapper.class);
        BizChatParticipantMapper partMapper = mock(BizChatParticipantMapper.class);
        ChatPermissionService permService = mock(ChatPermissionService.class);
        ChatBusinessCardService svc = new ChatBusinessCardService(
                schoolMapper, coachMapper, studentMapper, userMapper,
                questionMapper, apptMapper, permService, new ObjectMapper(), partMapper);

        ChatIdentity stu = ChatIdentity.user(10L, Roles.STUDENT, 1L, "林同学");
        BizChatConversation groupConv = new BizChatConversation();
        groupConv.setId(500L);
        groupConv.setConvType(ChatConstants.CONV_COACH_STUDENT_GROUP);

        assertThatThrownBy(() -> svc.buildCard(stu, groupConv, ChatConstants.MSG_CARD_APPOINTMENT, Map.of("appointmentId", 1L)))
                .isInstanceOf(BusinessException.class);

        ChatIdentity school = ChatIdentity.user(300L, Roles.SCHOOL, 1L, "安心驾校");
        BizChatConversation coachDirect = new BizChatConversation();
        coachDirect.setId(501L);
        coachDirect.setConvType(ChatConstants.CONV_DIRECT);
        BizChatParticipant p1 = new BizChatParticipant();
        p1.setUserId(300L);
        p1.setRoleCode(Roles.SCHOOL);
        BizChatParticipant p2 = new BizChatParticipant();
        p2.setUserId(20L);
        p2.setRoleCode(Roles.COACH);
        when(partMapper.selectList(any())).thenReturn(List.of(p1, p2));

        assertThatThrownBy(() -> svc.buildCard(school, coachDirect, ChatConstants.MSG_CARD_ENROLL_INVITE, Map.of()))
                .isInstanceOf(BusinessException.class);
    }

    // I3: Forwarded business card broadcasts mine=false and accurate unreadCount to recipient
    @Test
    void forwardedBusinessCardBroadcastsPerRecipientMineFalseAndUnreadCount() {
        BizChatConversationMapper convMapper = mock(BizChatConversationMapper.class);
        BizChatParticipantMapper partMapper = mock(BizChatParticipantMapper.class);
        BizChatMessageMapper msgMapper = mock(BizChatMessageMapper.class);
        BizChatMessageReactionMapper reactMapper = mock(BizChatMessageReactionMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        ChatConversationService convService = mock(ChatConversationService.class);
        ChatPermissionService permService = mock(ChatPermissionService.class);
        ChatForwardPolicy forwardPolicy = mock(ChatForwardPolicy.class);
        ChatRealtimeBroadcaster broadcaster = mock(ChatRealtimeBroadcaster.class);
        ChatMessageService msgService = new ChatMessageService(
                convMapper, partMapper, msgMapper, reactMapper, userMapper,
                convService, permService, mock(ChatGuestSessionService.class), forwardPolicy,
                broadcaster, new ObjectMapper(), (ChatBusinessCardBuilder) null);

        ChatIdentity sender = ChatIdentity.user(10L, Roles.STUDENT, 1L, "学员甲");
        BizChatMessage src = new BizChatMessage();
        src.setId(1L);
        src.setConversationId(100L);
        src.setMsgType(ChatConstants.MSG_CARD_WRONG_QUESTION);
        src.setContent("[错题求助]");
        src.setPayloadJson("{\"questionId\":501}");
        src.setRecalled(0);
        when(msgMapper.selectById(1L)).thenReturn(src);

        BizChatParticipant srcSelf = new BizChatParticipant();
        srcSelf.setConversationId(100L);
        srcSelf.setMembershipStatus(ChatConstants.MEMBERSHIP_ACTIVE);
        srcSelf.setJoinedAtMsgId(0L);
        when(convService.requireParticipant(sender, 100L)).thenReturn(srcSelf);

        BizChatConversation targetConv = new BizChatConversation();
        targetConv.setId(200L);
        targetConv.setConvType(ChatConstants.CONV_DIRECT);
        targetConv.setStatus(ChatConstants.STATUS_ACTIVE);
        when(convMapper.selectById(200L)).thenReturn(targetConv);

        BizChatParticipant senderPart = new BizChatParticipant();
        senderPart.setConversationId(200L);
        senderPart.setIdentityType(ParticipantType.USER.name());
        senderPart.setUserId(10L);
        senderPart.setMembershipStatus(ChatConstants.MEMBERSHIP_ACTIVE);
        senderPart.setUnreadCount(0);

        BizChatParticipant peerPart = new BizChatParticipant();
        peerPart.setConversationId(200L);
        peerPart.setIdentityType(ParticipantType.USER.name());
        peerPart.setUserId(20L);
        peerPart.setMembershipStatus(ChatConstants.MEMBERSHIP_ACTIVE);
        peerPart.setUnreadCount(0);

        when(convService.requireParticipant(sender, 200L)).thenReturn(senderPart);
        when(partMapper.selectList(any())).thenReturn(List.of(senderPart, peerPart));
        when(reactMapper.selectList(any())).thenReturn(List.of());
        when(msgMapper.insert(any())).thenAnswer(inv -> {
            BizChatMessage m = inv.getArgument(0);
            m.setId(202L);
            return 1;
        });

        msgService.forwardMessage(sender, 1L, List.of(200L), "127.0.0.1");

        ArgumentCaptor<ChatWsFrame> frameCap = ArgumentCaptor.forClass(ChatWsFrame.class);
        verify(broadcaster).sendToIdentity(eq("USER:20"), frameCap.capture());
        @SuppressWarnings("unchecked")
        Map<String, Object> payload = (Map<String, Object>) frameCap.getValue().data();
        ChatMessageVO peerVo = (ChatMessageVO) payload.get("message");
        assertThat(peerVo.mine()).isFalse();
        assertThat(payload.get("unreadCount")).isEqualTo(1);
    }

    // I6: Untrusted remote IP cannot spoof X-Forwarded-For
    @Test
    void untrustedRemoteAddrCannotSpoofXForwardedFor() {
        MockHttpServletRequest req = new MockHttpServletRequest();
        req.setRemoteAddr("203.0.113.50");
        req.addHeader("X-Forwarded-For", "1.2.3.4");
        assertThat(ChatIdentityResolver.extractClientIp(req)).isEqualTo("203.0.113.50");

        MockHttpServletRequest proxied = new MockHttpServletRequest();
        proxied.setRemoteAddr("127.0.0.1");
        proxied.addHeader("X-Forwarded-For", "198.51.100.7, 127.0.0.1");
        assertThat(ChatIdentityResolver.extractClientIp(proxied)).isEqualTo("198.51.100.7");
    }

    // I8: ChatWsConfig uses configured allowed origins rather than wildcard "*"
    @Test
    void wsConfigUsesConfiguredCorsAllowedOriginsInsteadOfWildcard() {
        ChatWebSocketHandler handler = mock(ChatWebSocketHandler.class);
        ChatWsHandshakeInterceptor interceptor = mock(ChatWsHandshakeInterceptor.class);
        ChatWsConfig config = new ChatWsConfig(handler, interceptor, "http://localhost:5173,http://127.0.0.1:5173");

        WebSocketHandlerRegistry registry = mock(WebSocketHandlerRegistry.class);
        WebSocketHandlerRegistration reg = mock(WebSocketHandlerRegistration.class);
        when(registry.addHandler(handler, "/ws/chat")).thenReturn(reg);
        when(reg.addInterceptors(interceptor)).thenReturn(reg);
        when(reg.setAllowedOrigins(any(String[].class))).thenReturn(reg);

        config.registerWebSocketHandlers(registry);

        verify(reg).setAllowedOrigins("http://localhost:5173", "http://127.0.0.1:5173");
        verify(reg, never()).setAllowedOriginPatterns("*");
    }

    // I9: Claiming guest inquiry for a disabled school keeps it READ_ONLY
    @Test
    void claimGuestInquiryKeepsReadOnlyWhenSchoolIsDisabled() {
        BizChatGuestSessionMapper gsMapper = mock(BizChatGuestSessionMapper.class);
        BizChatConversationMapper convMapper = mock(BizChatConversationMapper.class);
        BizChatParticipantMapper partMapper = mock(BizChatParticipantMapper.class);
        BizChatMessageMapper msgMapper = mock(BizChatMessageMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysSchoolMapper schoolMapper = mock(SysSchoolMapper.class);
        ChatGuestSessionService svc = new ChatGuestSessionService(
                gsMapper, convMapper, partMapper, msgMapper, studentMapper, userMapper, schoolMapper, new ChatStateStore());

        String rawToken = "disabled-school-guest-token";
        BizChatGuestSession gs = new BizChatGuestSession();
        gs.setId(55L);
        gs.setTokenHash(ChatGuestSessionService.sha256Hex(rawToken));
        gs.setExpireTime(LocalDateTime.now().plusDays(2));
        when(gsMapper.selectOne(any())).thenReturn(gs);

        SysUser stuUser = new SysUser();
        stuUser.setId(10L);
        stuUser.setRoleCode(Roles.STUDENT);
        stuUser.setStatus(1);
        when(userMapper.selectById(10L)).thenReturn(stuUser);
        when(studentMapper.selectOne(any())).thenReturn(null);

        BizChatParticipant gp = new BizChatParticipant();
        gp.setId(1L);
        gp.setConversationId(77L);
        gp.setIdentityType(ParticipantType.GUEST.name());
        gp.setGuestSessionId(55L);
        when(partMapper.selectList(any())).thenReturn(List.of(gp));

        BizChatConversation conv = new BizChatConversation();
        conv.setId(77L);
        conv.setConvType(ChatConstants.CONV_GUEST_INQUIRY);
        conv.setSchoolId(9L);
        conv.setStatus(ChatConstants.STATUS_READ_ONLY);
        when(convMapper.selectById(77L)).thenReturn(conv);

        SysSchool disabledSchool = new SysSchool();
        disabledSchool.setId(9L);
        disabledSchool.setStatus(0);
        when(schoolMapper.selectById(9L)).thenReturn(disabledSchool);

        BizChatParticipant schoolPeer = new BizChatParticipant();
        schoolPeer.setUserId(300L);
        schoolPeer.setRoleCode(Roles.SCHOOL);
        when(partMapper.selectOne(any())).thenReturn(schoolPeer);
        when(convMapper.selectOne(any())).thenReturn(null);

        var result = svc.claimForStudent(new SecurityUser(10L, "stu", "pwd", Roles.STUDENT, null, true), rawToken);
        assertThat(conv.getStatus()).isEqualTo(ChatConstants.STATUS_READ_ONLY);
        assertThat(result.activeUpgradedCount()).isZero();
        assertThat(result.readOnlyArchivedCount()).isEqualTo(1);
    }

    @Test
    void openGuestInquiryRefreshesConversationPreviewAfterSendingInitialCard() {
        ChatIdentityResolver identityResolver = mock(ChatIdentityResolver.class);
        ChatPermissionService permService = mock(ChatPermissionService.class);
        ChatConversationService convService = mock(ChatConversationService.class);
        ChatMessageService msgService = mock(ChatMessageService.class);
        var govService = mock(com.jiakao.ydt.chat.service.ChatGroupGovernanceService.class);
        var sugService = mock(ChatContextSuggestionService.class);
        @SuppressWarnings("unchecked")
        org.springframework.beans.factory.ObjectProvider<com.jiakao.ydt.chat.service.ChatPresenceLookup> presenceProvider =
                mock(org.springframework.beans.factory.ObjectProvider.class);

        var controller = new com.jiakao.ydt.chat.controller.ChatConversationController(
                identityResolver, permService, convService, msgService, govService, sugService, presenceProvider);

        ChatIdentity guest = ChatIdentity.guest(5L, "访客#3D81");
        MockHttpServletRequest req = new MockHttpServletRequest();
        when(identityResolver.resolveRequired(req)).thenReturn(guest);

        var initialConv = new com.jiakao.ydt.chat.dto.ChatConversationVO(
                3L, ChatConstants.CONV_GUEST_INQUIRY, ChatConstants.STATUS_ACTIVE, "南湖驾校",
                Roles.SCHOOL, 1L, null, "USER:1", null, "南湖驾校", 1L, null, false,
                ChatConstants.MEMBER_ROLE_MEMBER, ChatConstants.MEMBERSHIP_ACTIVE, 2,
                0, 0, false, false, null, null, null, null, 0L, 0L);
        when(convService.openOrGetGuestInquiry(guest, 1L, null)).thenReturn(initialConv);

        LocalDateTime cardTime = LocalDateTime.now();
        var cardMsg = new ChatMessageVO(
                99L, 3L, "inq-card-1", ParticipantType.GUEST.name(), null, 5L, "GUEST:5",
                ChatConstants.ROLE_GUEST, "访客#3D81", true, ChatConstants.MSG_CARD_SCHOOL_INQUIRY,
                "[招生咨询] 南湖驾校", Map.of("schoolName", "南湖驾校"),
                null, null, false, List.of(), false, false, null, null, false, null,
                List.of(), 0, 1, cardTime);
        when(msgService.sendMessage(eq(guest), eq(3L), any(), any())).thenReturn(cardMsg);

        var resp = controller.openGuestInquiry(new com.jiakao.ydt.chat.dto.GuestInquiryRequest(1L, null, true), req);
        assertThat(resp.getData()).isNotNull();
        assertThat(resp.getData().lastMsgId()).isEqualTo(99L);
        assertThat(resp.getData().lastMsgPreview()).isEqualTo("[招生咨询] 南湖驾校");
        assertThat(resp.getData().lastMsgTime()).isEqualTo(cardTime);
    }
}

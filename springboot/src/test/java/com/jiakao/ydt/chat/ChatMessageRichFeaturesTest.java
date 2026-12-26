package com.jiakao.ydt.chat;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.jiakao.ydt.chat.dto.SendMessageRequest;
import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.entity.BizChatMessageReaction;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatConversationMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageReactionMapper;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.model.ChatStickerCatalog;
import com.jiakao.ydt.chat.model.ParticipantType;
import com.jiakao.ydt.chat.service.ChatBusinessCardBuilder;
import com.jiakao.ydt.chat.service.ChatConversationService;
import com.jiakao.ydt.chat.service.ChatForwardPolicy;
import com.jiakao.ydt.chat.service.ChatGuestSessionService;
import com.jiakao.ydt.chat.service.ChatMessageService;
import com.jiakao.ydt.chat.service.ChatPermissionService;
import com.jiakao.ydt.chat.ws.ChatRealtimeBroadcaster;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysUserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ChatMessageRichFeaturesTest {

    private BizChatConversationMapper conversationMapper;
    private BizChatParticipantMapper participantMapper;
    private BizChatMessageMapper messageMapper;
    private BizChatMessageReactionMapper reactionMapper;
    private SysUserMapper userMapper;
    private ChatConversationService conversationService;
    private ChatPermissionService permissionService;
    private ChatGuestSessionService guestSessionService;
    private ChatForwardPolicy forwardPolicy;
    private ChatRealtimeBroadcaster broadcaster;
    private ObjectMapper objectMapper;
    private ChatMessageService messageService;

    @BeforeEach
    void setUp() {
        conversationMapper = mock(BizChatConversationMapper.class);
        participantMapper = mock(BizChatParticipantMapper.class);
        messageMapper = mock(BizChatMessageMapper.class);
        reactionMapper = mock(BizChatMessageReactionMapper.class);
        userMapper = mock(SysUserMapper.class);
        conversationService = mock(ChatConversationService.class);
        permissionService = mock(ChatPermissionService.class);
        guestSessionService = mock(ChatGuestSessionService.class);
        forwardPolicy = mock(ChatForwardPolicy.class);
        broadcaster = mock(ChatRealtimeBroadcaster.class);
        objectMapper = new ObjectMapper().findAndRegisterModules();
        messageService = new ChatMessageService(
                conversationMapper, participantMapper, messageMapper, reactionMapper, userMapper,
                conversationService, permissionService, guestSessionService, forwardPolicy,
                broadcaster, objectMapper, (ChatBusinessCardBuilder) null);
    }

    @Test
    void truncateCodePointsNeverSplitsFourByteEmojiSurrogatePairs() {
        String sixtyFiveCars = "🚗".repeat(65);
        String truncated = ChatMessageService.truncateCodePoints(sixtyFiveCars, 60);
        assertThat(truncated.codePointCount(0, truncated.length())).isEqualTo(61); // 60 cars + ellipsis
        assertThat(truncated).endsWith("…");
        for (int i = 0; i < truncated.length(); i++) {
            char c = truncated.charAt(i);
            if (Character.isHighSurrogate(c)) {
                assertThat(i + 1 < truncated.length() && Character.isLowSurrogate(truncated.charAt(i + 1))).isTrue();
            }
        }
    }

    @Test
    void duplicateClientMsgIdReturnsExistingMessageIdempotently() {
        ChatIdentity stu = ChatIdentity.user(10L, Roles.STUDENT, 1L, "学员甲");
        BizChatConversation conv = directConv(100L);
        BizChatParticipant self = userPart(100L, 10L, Roles.STUDENT, ChatConstants.MEMBER_ROLE_MEMBER, 0L, null);
        when(conversationMapper.selectById(100L)).thenReturn(conv);
        when(conversationService.requireParticipant(stu, 100L)).thenReturn(self);

        BizChatMessage existing = new BizChatMessage();
        existing.setId(555L);
        existing.setConversationId(100L);
        existing.setClientMsgId("dup-uuid-1");
        existing.setSenderIdentityType(ParticipantType.USER.name());
        existing.setSenderUserId(10L);
        existing.setSenderRole(Roles.STUDENT);
        existing.setSenderNameSnapshot("学员甲");
        existing.setMsgType(ChatConstants.MSG_TEXT);
        existing.setContent("你好教练");
        existing.setRecalled(0);
        existing.setIsPinnedEssence(0);
        existing.setCreateTime(LocalDateTime.now());

        when(messageMapper.insert(any(BizChatMessage.class))).thenThrow(new DuplicateKeyException("uk_chat_msg_client_id"));
        when(messageMapper.selectOne(any())).thenReturn(existing);
        when(reactionMapper.selectList(any())).thenReturn(List.of());
        when(participantMapper.selectList(any())).thenReturn(List.of(self));

        SendMessageRequest req = new SendMessageRequest(
                "dup-uuid-1", ChatConstants.MSG_TEXT, "你好教练", null, null, null, false);
        var vo = messageService.sendMessage(stu, 100L, req, "127.0.0.1");
        assertThat(vo.id()).isEqualTo(555L);
        assertThat(vo.content()).isEqualTo("你好教练");
    }

    @Test
    void sendTextDeliversHumanTypedPhoneVerbatimWhileRejectingCrossConvQuote() {
        ChatIdentity stu = ChatIdentity.user(10L, Roles.STUDENT, 1L, "学员甲");
        BizChatConversation conv = directConv(100L);
        BizChatParticipant self = userPart(100L, 10L, Roles.STUDENT, ChatConstants.MEMBER_ROLE_MEMBER, 0L, null);
        when(conversationMapper.selectById(100L)).thenReturn(conv);
        when(conversationService.requireParticipant(stu, 100L)).thenReturn(self);
        when(participantMapper.selectList(any())).thenReturn(List.of(self));
        when(reactionMapper.selectList(any())).thenReturn(List.of());
        doAnswer(inv -> {
            BizChatMessage m = inv.getArgument(0);
            m.setId(801L);
            return 1;
        }).when(messageMapper).insert(any(BizChatMessage.class));

        // 1) Verbatim phone delivery (Spec 3A)
        SendMessageRequest phoneReq = new SendMessageRequest(
                "cid-1", ChatConstants.MSG_TEXT, "教练我到了，手机 13800138000", null, null, null, false);
        var sent = messageService.sendMessage(stu, 100L, phoneReq, "127.0.0.1");
        assertThat(sent.content()).isEqualTo("教练我到了，手机 13800138000");

        // 2) Cross-conversation quote must be rejected 403
        BizChatMessage foreignMsg = new BizChatMessage();
        foreignMsg.setId(999L);
        foreignMsg.setConversationId(200L);
        foreignMsg.setRecalled(0);
        when(messageMapper.selectById(999L)).thenReturn(foreignMsg);

        SendMessageRequest badQuoteReq = new SendMessageRequest(
                "cid-2", ChatConstants.MSG_TEXT, "引用偷看", null, 999L, null, false);
        assertThatThrownBy(() -> messageService.sendMessage(stu, 100L, badQuoteReq, "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(403);
    }

    @Test
    void recallWithinTenMinutesClearsEssenceAndRejectsAfterTenMinutes() {
        ChatIdentity coach = ChatIdentity.user(30L, Roles.COACH, 1L, "张教练");
        BizChatMessage recent = new BizChatMessage();
        recent.setId(700L);
        recent.setConversationId(500L);
        recent.setSenderIdentityType(ParticipantType.USER.name());
        recent.setSenderUserId(30L);
        recent.setMsgType(ChatConstants.MSG_TEXT);
        recent.setIsPinnedEssence(1);
        recent.setRecalled(0);
        recent.setCreateTime(LocalDateTime.now().minusMinutes(8));
        when(messageMapper.selectById(700L)).thenReturn(recent);
        when(conversationService.requireParticipant(coach, 500L))
                .thenReturn(userPart(500L, 30L, Roles.COACH, ChatConstants.MEMBER_ROLE_OWNER, 0L, null));
        BizChatConversation conv500 = groupConv(500L);
        conv500.setLastMsgId(700L);
        when(conversationMapper.selectById(500L)).thenReturn(conv500);

        messageService.recallMessage(coach, 700L);
        assertThat(recent.getRecalled()).isEqualTo(1);
        assertThat(recent.getIsPinnedEssence()).isEqualTo(0);
        assertThat(conv500.getLastMsgPreview()).isEqualTo("张教练 撤回了一条消息");
        ArgumentCaptor<com.jiakao.ydt.chat.model.ChatWsFrame> frameCaptor =
                ArgumentCaptor.forClass(com.jiakao.ydt.chat.model.ChatWsFrame.class);
        verify(broadcaster, atLeastOnce()).broadcastToActiveMembers(eq(500L), frameCaptor.capture(), isNull());
        @SuppressWarnings("unchecked")
        Map<String, Object> recallPayload = (Map<String, Object>) frameCaptor.getAllValues().stream()
                .filter(f -> "MSG_RECALLED".equals(f.type()))
                .findFirst().orElseThrow().data();
        assertThat(recallPayload.get("isLastMsg")).isEqualTo(true);
        assertThat(recallPayload.get("lastMsgPreview")).isEqualTo("张教练 撤回了一条消息");

        // Older than 10 minutes -> 400
        BizChatMessage oldMsg = new BizChatMessage();
        oldMsg.setId(701L);
        oldMsg.setConversationId(500L);
        oldMsg.setSenderIdentityType(ParticipantType.USER.name());
        oldMsg.setSenderUserId(30L);
        oldMsg.setRecalled(0);
        oldMsg.setCreateTime(LocalDateTime.now().minusMinutes(11));
        when(messageMapper.selectById(701L)).thenReturn(oldMsg);

        assertThatThrownBy(() -> messageService.recallMessage(coach, 701L))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("10 分钟")
                .extracting("code")
                .isEqualTo(400);
    }

    @Test
    void mentionAllRestrictedToGroupOwnerAndIncrementsMentionUnreadCount() {
        ChatIdentity stu = ChatIdentity.user(10L, Roles.STUDENT, 1L, "学员甲");
        BizChatConversation group = groupConv(500L);
        BizChatParticipant stuPart = userPart(500L, 10L, Roles.STUDENT, ChatConstants.MEMBER_ROLE_MEMBER, 0L, null);
        when(conversationMapper.selectById(500L)).thenReturn(group);
        when(conversationService.requireParticipant(stu, 500L)).thenReturn(stuPart);

        SendMessageRequest studentAll = new SendMessageRequest(
                "cid-all-1", ChatConstants.MSG_TEXT, "@所有人 测试", null, null, null, true);
        assertThatThrownBy(() -> messageService.sendMessage(stu, 500L, studentAll, "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(403);

        // Owner @all increments mentionUnreadCount for other active members
        ChatIdentity coach = ChatIdentity.user(30L, Roles.COACH, 1L, "张教练");
        BizChatParticipant coachPart = userPart(500L, 30L, Roles.COACH, ChatConstants.MEMBER_ROLE_OWNER, 0L, null);
        when(conversationService.requireParticipant(coach, 500L)).thenReturn(coachPart);
        when(participantMapper.selectList(any())).thenReturn(List.of(coachPart, stuPart));
        when(reactionMapper.selectList(any())).thenReturn(List.of());
        doAnswer(inv -> {
            BizChatMessage m = inv.getArgument(0);
            m.setId(900L);
            return 1;
        }).when(messageMapper).insert(any(BizChatMessage.class));

        SendMessageRequest ownerAll = new SendMessageRequest(
                "cid-all-2", ChatConstants.MSG_TEXT, "@所有人 明早八点集合", null, null, null, true);
        messageService.sendMessage(coach, 500L, ownerAll, "127.0.0.1");
        assertThat(stuPart.getUnreadCount()).isEqualTo(1);
        assertThat(stuPart.getMentionUnreadCount()).isEqualTo(1);
    }

    @Test
    void groupReadDetailsExcludesLateJoinersFromDenominator() {
        ChatIdentity coach = ChatIdentity.user(30L, Roles.COACH, 1L, "张教练");
        BizChatConversation group = groupConv(500L);
        BizChatMessage oldMsg = new BizChatMessage();
        oldMsg.setId(100L);
        oldMsg.setConversationId(500L);
        oldMsg.setSenderIdentityType(ParticipantType.USER.name());
        oldMsg.setSenderUserId(30L);
        when(messageMapper.selectById(100L)).thenReturn(oldMsg);
        when(conversationMapper.selectById(500L)).thenReturn(group);

        BizChatParticipant coachPart = userPart(500L, 30L, Roles.COACH, ChatConstants.MEMBER_ROLE_OWNER, 0L, null);
        BizChatParticipant earlyStu = userPart(500L, 10L, Roles.STUDENT, ChatConstants.MEMBER_ROLE_MEMBER, 0L, null);
        earlyStu.setLastReadMsgId(105L);
        BizChatParticipant unreadEarlyStu = userPart(500L, 11L, Roles.STUDENT, ChatConstants.MEMBER_ROLE_MEMBER, 50L, null);
        unreadEarlyStu.setLastReadMsgId(80L);
        BizChatParticipant lateJoiner = userPart(500L, 12L, Roles.STUDENT, ChatConstants.MEMBER_ROLE_MEMBER, 150L, null);
        lateJoiner.setLastReadMsgId(150L);

        when(conversationService.requireParticipant(coach, 500L)).thenReturn(coachPart);
        when(participantMapper.selectList(any())).thenReturn(List.of(coachPart, earlyStu, unreadEarlyStu, lateJoiner));
        when(userMapper.selectById(10L)).thenReturn(sysUser(10L, "早期已读学员"));
        when(userMapper.selectById(11L)).thenReturn(sysUser(11L, "早期未读学员"));
        when(userMapper.selectById(12L)).thenReturn(sysUser(12L, "晚入群学员"));

        var detail = messageService.getGroupReadDetails(coach, 100L);
        assertThat(detail.readCount()).isEqualTo(1);
        assertThat(detail.unreadCount()).isEqualTo(1);
        assertThat(detail.readMembers()).extracting("displayName").containsExactly("早期已读学员");
        assertThat(detail.unreadMembers()).extracting("displayName").containsExactly("早期未读学员");
    }

    @Test
    void toggleReactionAndStickerCatalogRejectInvalidValues() {
        assertThat(ChatStickerCatalog.isValidSticker("driving_pack", "pass_first_try")).isTrue();
        assertThat(ChatStickerCatalog.isValidSticker("evil_pack", "https://evil.com/x.gif")).isFalse();
        assertThat(ChatStickerCatalog.isValidReaction("👍")).isTrue();
        assertThat(ChatStickerCatalog.isValidReaction("💣")).isFalse();

        ChatIdentity stu = ChatIdentity.user(10L, Roles.STUDENT, 1L, "学员甲");
        BizChatMessage m = new BizChatMessage();
        m.setId(300L);
        m.setConversationId(100L);
        m.setRecalled(0);
        when(messageMapper.selectById(300L)).thenReturn(m);
        when(conversationMapper.selectById(100L)).thenReturn(directConv(100L));
        when(conversationService.requireParticipant(stu, 100L))
                .thenReturn(userPart(100L, 10L, Roles.STUDENT, ChatConstants.MEMBER_ROLE_MEMBER, 0L, null));

        assertThatThrownBy(() -> messageService.toggleReaction(stu, 300L, "💣"))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(400);
    }

    @Test
    void departedMemberCannotJumpAroundOrSeeMessagesPastLeftAtMsgId() {
        ChatIdentity stu = ChatIdentity.user(10L, Roles.STUDENT, 1L, "结业学员");
        BizChatParticipant leftPart = userPart(500L, 10L, Roles.STUDENT, ChatConstants.MEMBER_ROLE_MEMBER, 10L, 100L);
        leftPart.setMembershipStatus(ChatConstants.MEMBERSHIP_READ_ONLY_LEFT);
        when(conversationMapper.selectById(500L)).thenReturn(groupConv(500L));
        when(conversationService.requireParticipant(stu, 500L)).thenReturn(leftPart);

        assertThatThrownBy(() -> messageService.listMessagesAround(stu, 500L, 120L, 10))
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(403);
    }

    @Test
    void toMessageVOsTreatsAlreadyClaimedHistoricalGuestMessagesAsMineForClaimingStudent() {
        ChatIdentity stu = ChatIdentity.user(10L, Roles.STUDENT, 1L, "康诺波");
        BizChatConversation conv = directConv(502L);
        conv.setConvType(ChatConstants.CONV_GUEST_INQUIRY);
        conv.setStatus(ChatConstants.STATUS_READ_ONLY);

        BizChatParticipant stuPart = userPart(502L, 10L, Roles.STUDENT, ChatConstants.MEMBER_ROLE_MEMBER, 0L, null);
        BizChatParticipant schoolPart = userPart(502L, 40L, Roles.SCHOOL, ChatConstants.MEMBER_ROLE_MEMBER, 0L, null);
        when(participantMapper.selectList(any())).thenReturn(List.of(stuPart, schoolPart));
        when(reactionMapper.selectList(any())).thenReturn(List.of());
        when(guestSessionService.findClaimedUserIds(any())).thenReturn(Map.of(9L, 10L));

        BizChatMessage historicalGuestMsg = new BizChatMessage();
        historicalGuestMsg.setId(901L);
        historicalGuestMsg.setConversationId(502L);
        historicalGuestMsg.setSenderIdentityType(ParticipantType.GUEST.name());
        historicalGuestMsg.setSenderGuestSessionId(9L);
        historicalGuestMsg.setSenderRole(ChatConstants.ROLE_GUEST);
        historicalGuestMsg.setSenderNameSnapshot("访客#D769");
        historicalGuestMsg.setMsgType(ChatConstants.MSG_TEXT);
        historicalGuestMsg.setContent("兰剑驾校C1学费2980包含考试费吗？");
        historicalGuestMsg.setRecalled(0);
        historicalGuestMsg.setIsPinnedEssence(0);
        historicalGuestMsg.setCreateTime(LocalDateTime.now().minusMinutes(5));

        var vos = messageService.toMessageVOs(conv, stuPart, stu, List.of(historicalGuestMsg));
        assertThat(vos).hasSize(1);
        assertThat(vos.get(0).mine()).isTrue();
        assertThat(vos.get(0).senderName()).isEqualTo("康诺波（访客阶段）");
        assertThat(vos.get(0).senderRole()).isEqualTo(Roles.STUDENT);
        assertThat(vos.get(0).totalReaders()).isEqualTo(1);
    }

    private static BizChatConversation directConv(Long id) {
        BizChatConversation c = new BizChatConversation();
        c.setId(id);
        c.setConvType(ChatConstants.CONV_DIRECT);
        c.setStatus(ChatConstants.STATUS_ACTIVE);
        return c;
    }

    private static BizChatConversation groupConv(Long id) {
        BizChatConversation c = new BizChatConversation();
        c.setId(id);
        c.setConvType(ChatConstants.CONV_COACH_STUDENT_GROUP);
        c.setStatus(ChatConstants.STATUS_ACTIVE);
        return c;
    }

    private static BizChatParticipant userPart(Long convId, Long userId, String role, String memberRole, Long joinedAt, Long leftAt) {
        BizChatParticipant p = new BizChatParticipant();
        p.setId(userId);
        p.setConversationId(convId);
        p.setIdentityType(ParticipantType.USER.name());
        p.setUserId(userId);
        p.setGuestSessionId(0L);
        p.setRoleCode(role);
        p.setMemberRole(memberRole);
        p.setMembershipStatus(ChatConstants.MEMBERSHIP_ACTIVE);
        p.setJoinedAtMsgId(joinedAt);
        p.setLeftAtMsgId(leftAt);
        p.setUnreadCount(0);
        p.setMentionUnreadCount(0);
        p.setLastReadMsgId(joinedAt);
        return p;
    }

    private static SysUser sysUser(Long id, String nick) {
        SysUser u = new SysUser();
        u.setId(id);
        u.setNickname(nick);
        u.setUsername("u" + id);
        return u;
    }
}

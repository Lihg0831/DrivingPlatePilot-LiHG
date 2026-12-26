package com.jiakao.ydt.chat;

import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatConversationMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.model.ParticipantType;
import com.jiakao.ydt.chat.service.ChatConversationService;
import com.jiakao.ydt.chat.service.ChatGroupGovernanceService;
import com.jiakao.ydt.chat.service.ChatMessageService;
import com.jiakao.ydt.chat.service.ChatPresenceLookup;
import com.jiakao.ydt.chat.ws.ChatRealtimeBroadcaster;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.mapper.SysUserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ChatGroupEssenceAndAnnouncementTest {

    private BizChatConversationMapper conversationMapper;
    private BizChatParticipantMapper participantMapper;
    private BizChatMessageMapper messageMapper;
    private SysUserMapper userMapper;
    private ChatConversationService conversationService;
    private ChatMessageService messageService;
    private ChatRealtimeBroadcaster broadcaster;
    private ChatGroupGovernanceService governanceService;

    @BeforeEach
    void setUp() {
        conversationMapper = mock(BizChatConversationMapper.class);
        participantMapper = mock(BizChatParticipantMapper.class);
        messageMapper = mock(BizChatMessageMapper.class);
        userMapper = mock(SysUserMapper.class);
        conversationService = mock(ChatConversationService.class);
        messageService = mock(ChatMessageService.class);
        broadcaster = mock(ChatRealtimeBroadcaster.class);
        governanceService = new ChatGroupGovernanceService(
                conversationMapper, participantMapper, messageMapper, userMapper,
                conversationService, messageService, broadcaster, (ChatPresenceLookup) null);
    }

    @Test
    void ownerCanPinOwnMessageUpToFiveAndBroadcastsConvUpdated() {
        ChatIdentity coach = ChatIdentity.user(30L, Roles.COACH, 1L, "张教练");
        BizChatConversation group = groupConv(500L);
        BizChatParticipant ownerPart = part(500L, 30L, Roles.COACH, ChatConstants.MEMBER_ROLE_OWNER, ChatConstants.MEMBERSHIP_ACTIVE, 0L, null);
        BizChatMessage coachMsg = msg(80L, 500L, 30L, ChatConstants.MSG_TEXT, 0, 0);

        when(messageMapper.selectById(80L)).thenReturn(coachMsg);
        when(conversationMapper.selectById(500L)).thenReturn(group);
        when(conversationService.requireParticipant(coach, 500L)).thenReturn(ownerPart);
        when(messageMapper.selectCount(any())).thenReturn(4L);

        var res = governanceService.togglePinnedEssence(coach, 80L);
        assertThat(res.pinnedEssence()).isTrue();
        assertThat(coachMsg.getIsPinnedEssence()).isEqualTo(1);
        assertThat(coachMsg.getPinnedEssenceBy()).isEqualTo(30L);
        verify(broadcaster).broadcastToActiveMembers(eq(500L), any(), isNull());

        // Toggle again -> unpin
        var res2 = governanceService.togglePinnedEssence(coach, 80L);
        assertThat(res2.pinnedEssence()).isFalse();
        assertThat(coachMsg.getIsPinnedEssence()).isEqualTo(0);
    }

    @Test
    void rejectsPinningOtherMembersMessageOrSystemTipOrSixthEssence() {
        ChatIdentity coach = ChatIdentity.user(30L, Roles.COACH, 1L, "张教练");
        BizChatConversation group = groupConv(500L);
        BizChatParticipant ownerPart = part(500L, 30L, Roles.COACH, ChatConstants.MEMBER_ROLE_OWNER, ChatConstants.MEMBERSHIP_ACTIVE, 0L, null);
        when(conversationMapper.selectById(500L)).thenReturn(group);
        when(conversationService.requireParticipant(coach, 500L)).thenReturn(ownerPart);

        // Other member's message -> 403
        BizChatMessage studentMsg = msg(81L, 500L, 10L, ChatConstants.MSG_TEXT, 0, 0);
        when(messageMapper.selectById(81L)).thenReturn(studentMsg);
        assertThatThrownBy(() -> governanceService.togglePinnedEssence(coach, 81L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        // System tip -> 400
        BizChatMessage sysTip = msg(82L, 500L, 30L, ChatConstants.MSG_SYSTEM_TIP, 0, 0);
        when(messageMapper.selectById(82L)).thenReturn(sysTip);
        assertThatThrownBy(() -> governanceService.togglePinnedEssence(coach, 82L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);

        // Sixth essence -> 400
        BizChatMessage coachMsg = msg(83L, 500L, 30L, ChatConstants.MSG_TEXT, 0, 0);
        when(messageMapper.selectById(83L)).thenReturn(coachMsg);
        when(messageMapper.selectCount(any())).thenReturn(5L);
        assertThatThrownBy(() -> governanceService.togglePinnedEssence(coach, 83L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(400);
    }

    @Test
    void lateJoinerSeesAllActivePinnedEssencesWhileDepartedMemberCappedAtLeftAtMsgId() {
        BizChatConversation group = groupConv(500L);
        when(conversationMapper.selectById(500L)).thenReturn(group);

        BizChatMessage oldEssence = msg(50L, 500L, 30L, ChatConstants.MSG_TEXT, 0, 1);
        BizChatMessage newerEssence = msg(150L, 500L, 30L, ChatConstants.MSG_TEXT, 0, 1);

        // Active late joiner (joined at 120) sees BOTH pinned essences (50 & 150)
        ChatIdentity lateStu = ChatIdentity.user(12L, Roles.STUDENT, 1L, "新学员");
        BizChatParticipant latePart = part(500L, 12L, Roles.STUDENT, ChatConstants.MEMBER_ROLE_MEMBER, ChatConstants.MEMBERSHIP_ACTIVE, 120L, null);
        when(conversationService.requireParticipant(lateStu, 500L)).thenReturn(latePart);
        when(messageMapper.selectList(any())).thenReturn(List.of(newerEssence, oldEssence));
        when(messageService.toMessageVOs(eq(group), eq(latePart), eq(lateStu), any()))
                .thenAnswer(inv -> {
                    List<BizChatMessage> list = inv.getArgument(3);
                    return list.stream().map(m -> new com.jiakao.ydt.chat.dto.ChatMessageVO(
                            m.getId(), 500L, "c", "USER", 30L, null, "USER:30", Roles.COACH, "张教练",
                            false, ChatConstants.MSG_TEXT, "要点", null, null, null, false, List.of(),
                            false, true, 30L, LocalDateTime.now(), false, null, List.of(), 0, 0, LocalDateTime.now()
                    )).toList();
                });

        var lateList = governanceService.listPinnedEssences(lateStu, 500L);
        assertThat(lateList).extracting("id").containsExactlyInAnyOrder(50L, 150L);

        // Departed member (leftAt = 100) only sees essence <= 100
        ChatIdentity leftStu = ChatIdentity.user(10L, Roles.STUDENT, 1L, "结业学员");
        BizChatParticipant leftPart = part(500L, 10L, Roles.STUDENT, ChatConstants.MEMBER_ROLE_MEMBER, ChatConstants.MEMBERSHIP_READ_ONLY_LEFT, 0L, 100L);
        when(conversationService.requireParticipant(leftStu, 500L)).thenReturn(leftPart);
        when(messageService.toMessageVOs(eq(group), eq(leftPart), eq(leftStu), any()))
                .thenAnswer(inv -> {
                    List<BizChatMessage> list = inv.getArgument(3);
                    return list.stream().map(m -> new com.jiakao.ydt.chat.dto.ChatMessageVO(
                            m.getId(), 500L, "c", "USER", 30L, null, "USER:30", Roles.COACH, "张教练",
                            false, ChatConstants.MSG_TEXT, "要点", null, null, null, false, List.of(),
                            false, true, 30L, LocalDateTime.now(), false, null, List.of(), 0, 0, LocalDateTime.now()
                    )).toList();
                });

        var leftList = governanceService.listPinnedEssences(leftStu, 500L);
        assertThat(leftList).extracting("id").containsExactly(50L);
    }

    @Test
    void updateAnnouncementAllowedOnlyForGroupOwner() {
        BizChatConversation group = groupConv(500L);
        when(conversationMapper.selectById(500L)).thenReturn(group);

        ChatIdentity stu = ChatIdentity.user(10L, Roles.STUDENT, 1L, "学员甲");
        when(conversationService.requireParticipant(stu, 500L))
                .thenReturn(part(500L, 10L, Roles.STUDENT, ChatConstants.MEMBER_ROLE_MEMBER, ChatConstants.MEMBERSHIP_ACTIVE, 0L, null));
        assertThatThrownBy(() -> governanceService.updateAnnouncement(stu, 500L, "非法公告"))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        ChatIdentity coach = ChatIdentity.user(30L, Roles.COACH, 1L, "张教练");
        when(conversationService.requireParticipant(coach, 500L))
                .thenReturn(part(500L, 30L, Roles.COACH, ChatConstants.MEMBER_ROLE_OWNER, ChatConstants.MEMBERSHIP_ACTIVE, 0L, null));

        governanceService.updateAnnouncement(coach, 500L, "本周六科二模拟，请周五前约车");
        assertThat(group.getAnnouncement()).isEqualTo("本周六科二模拟，请周五前约车");
        verify(broadcaster).broadcastToActiveMembers(eq(500L), any(), isNull());
    }

    private static BizChatConversation groupConv(Long id) {
        BizChatConversation c = new BizChatConversation();
        c.setId(id);
        c.setConvType(ChatConstants.CONV_COACH_STUDENT_GROUP);
        c.setStatus(ChatConstants.STATUS_ACTIVE);
        return c;
    }

    private static BizChatParticipant part(Long convId, Long uid, String role, String memberRole, String status, Long joined, Long left) {
        BizChatParticipant p = new BizChatParticipant();
        p.setConversationId(convId);
        p.setIdentityType(ParticipantType.USER.name());
        p.setUserId(uid);
        p.setGuestSessionId(0L);
        p.setRoleCode(role);
        p.setMemberRole(memberRole);
        p.setMembershipStatus(status);
        p.setJoinedAtMsgId(joined);
        p.setLeftAtMsgId(left);
        return p;
    }

    private static BizChatMessage msg(Long id, Long convId, Long senderUid, String type, int recalled, int pinned) {
        BizChatMessage m = new BizChatMessage();
        m.setId(id);
        m.setConversationId(convId);
        m.setSenderIdentityType(ParticipantType.USER.name());
        m.setSenderUserId(senderUid);
        m.setMsgType(type);
        m.setRecalled(recalled);
        m.setIsPinnedEssence(pinned);
        return m;
    }
}

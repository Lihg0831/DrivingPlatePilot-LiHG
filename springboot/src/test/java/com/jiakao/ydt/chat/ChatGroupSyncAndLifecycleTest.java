package com.jiakao.ydt.chat;

import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatConversationMapper;
import com.jiakao.ydt.chat.mapper.BizChatGuestSessionMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.model.ParticipantType;
import com.jiakao.ydt.chat.service.ChatConversationService;
import com.jiakao.ydt.chat.service.ChatGroupSyncService;
import com.jiakao.ydt.chat.service.ChatGuestSessionService;
import com.jiakao.ydt.chat.service.ChatPermissionService;
import com.jiakao.ydt.chat.service.ChatSessionEvictor;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.dao.DuplicateKeyException;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

class ChatGroupSyncAndLifecycleTest {

    private BizChatConversationMapper conversationMapper;
    private BizChatParticipantMapper participantMapper;
    private BizChatMessageMapper messageMapper;
    private BizChatGuestSessionMapper guestSessionMapper;
    private SysUserMapper userMapper;
    private SysStudentMapper studentMapper;
    private SysCoachMapper coachMapper;
    private SysSchoolMapper schoolMapper;
    private BizAppointmentMapper appointmentMapper;
    private ChatPermissionService permissionService;
    private ChatGuestSessionService guestSessionService;
    private ChatSessionEvictor sessionEvictor;
    private ChatGroupSyncService groupSyncService;
    private ChatConversationService conversationService;

    @BeforeEach
    void setUp() {
        conversationMapper = mock(BizChatConversationMapper.class);
        participantMapper = mock(BizChatParticipantMapper.class);
        messageMapper = mock(BizChatMessageMapper.class);
        guestSessionMapper = mock(BizChatGuestSessionMapper.class);
        userMapper = mock(SysUserMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        appointmentMapper = mock(BizAppointmentMapper.class);
        permissionService = new ChatPermissionService(
                userMapper, studentMapper, coachMapper, schoolMapper, appointmentMapper);
        guestSessionService = mock(ChatGuestSessionService.class);
        sessionEvictor = mock(ChatSessionEvictor.class);
        groupSyncService = new ChatGroupSyncService(
                conversationMapper, participantMapper, messageMapper,
                userMapper, studentMapper, coachMapper, schoolMapper,
                permissionService, sessionEvictor, null);
        conversationService = new ChatConversationService(
                conversationMapper, participantMapper, messageMapper, guestSessionMapper,
                userMapper, schoolMapper, coachMapper, permissionService, guestSessionService,
                groupSyncService, (com.jiakao.ydt.chat.service.ChatPresenceLookup) null);
    }

    @Test
    void openOrGetDirectRecoversIdempotentlyOnDuplicateRelationKey() {
        SysUser peerCoachUser = user(30L, Roles.COACH, 1L, 1);
        SysStudent st = student(100L, 10L, 1L, 200L);
        SysCoach coach = coach(200L, 30L, 1L);
        when(userMapper.selectById(30L)).thenReturn(peerCoachUser);
        when(studentMapper.selectOne(any())).thenReturn(st);
        when(coachMapper.selectOne(any())).thenReturn(coach);

        BizChatConversation existing = new BizChatConversation();
        existing.setId(99L);
        existing.setConvType(ChatConstants.CONV_DIRECT);
        existing.setRelationKey(ChatConstants.directRelationKey(10L, 30L));
        existing.setStatus(ChatConstants.STATUS_ACTIVE);

        // First lookup misses, insert races and throws DuplicateKeyException, retry lookup returns existing
        when(conversationMapper.selectOne(any())).thenReturn(null, existing);
        when(conversationMapper.insert(any(BizChatConversation.class)))
                .thenThrow(new DuplicateKeyException("uk_chat_conv_relation"));

        BizChatParticipant selfPart = new BizChatParticipant();
        selfPart.setConversationId(99L);
        selfPart.setIdentityType(ParticipantType.USER.name());
        selfPart.setUserId(10L);
        selfPart.setRoleCode(Roles.STUDENT);
        selfPart.setMembershipStatus(ChatConstants.MEMBERSHIP_ACTIVE);

        BizChatParticipant peerPart = new BizChatParticipant();
        peerPart.setConversationId(99L);
        peerPart.setIdentityType(ParticipantType.USER.name());
        peerPart.setUserId(30L);
        peerPart.setRoleCode(Roles.COACH);
        peerPart.setMembershipStatus(ChatConstants.MEMBERSHIP_ACTIVE);

        when(participantMapper.selectList(any())).thenReturn(List.of(selfPart, peerPart));
        when(userMapper.selectById(10L)).thenReturn(user(10L, Roles.STUDENT, 1L, 1));

        ChatIdentity actor = ChatIdentity.user(10L, Roles.STUDENT, 1L, "学员甲");
        var vo = conversationService.openOrGetDirect(actor, 30L);
        assertThat(vo.id()).isEqualTo(99L);
        assertThat(vo.status()).isEqualTo(ChatConstants.STATUS_ACTIVE);
    }

    @Test
    void studentEnrollJoinsCoachGroupWithCurrentMsgWatermarkAndFreezesOtherSchoolChats() {
        SysCoach coach = coach(200L, 30L, 1L);
        SysUser coachUser = user(30L, Roles.COACH, 1L, 1);
        SysStudent student = student(100L, 10L, 1L, 200L);
        when(coachMapper.selectById(200L)).thenReturn(coach);
        when(userMapper.selectById(30L)).thenReturn(coachUser);
        when(studentMapper.selectById(100L)).thenReturn(student);
        when(studentMapper.selectOne(any())).thenReturn(student);

        BizChatConversation groupConv = new BizChatConversation();
        groupConv.setId(500L);
        groupConv.setConvType(ChatConstants.CONV_COACH_STUDENT_GROUP);
        groupConv.setRelationKey(ChatConstants.coachStudentGroupRelationKey(200L));
        groupConv.setLastMsgId(77L);
        groupConv.setStatus(ChatConstants.STATUS_ACTIVE);
        when(conversationMapper.selectOne(any())).thenReturn(groupConv);

        // Existing cross-school inquiry conversation with School 2
        BizChatParticipant otherSchoolPart = new BizChatParticipant();
        otherSchoolPart.setConversationId(600L);
        otherSchoolPart.setIdentityType(ParticipantType.USER.name());
        otherSchoolPart.setUserId(10L);
        when(participantMapper.selectList(any())).thenReturn(List.of(otherSchoolPart));

        BizChatConversation otherSchoolConv = new BizChatConversation();
        otherSchoolConv.setId(600L);
        otherSchoolConv.setConvType(ChatConstants.CONV_DIRECT);
        otherSchoolConv.setSchoolId(2L);
        otherSchoolConv.setStatus(ChatConstants.STATUS_ACTIVE);
        when(conversationMapper.selectById(600L)).thenReturn(otherSchoolConv);
        when(participantMapper.selectOne(any())).thenReturn(null);

        groupSyncService.onStudentEnrolled(10L, 1L, 200L);

        ArgumentCaptor<BizChatParticipant> partCaptor = ArgumentCaptor.forClass(BizChatParticipant.class);
        verify(participantMapper, atLeastOnce()).insert(partCaptor.capture());
        assertThat(partCaptor.getAllValues())
                .anySatisfy(p -> {
                    assertThat(p.getConversationId()).isEqualTo(500L);
                    assertThat(p.getUserId()).isEqualTo(10L);
                    assertThat(p.getJoinedAtMsgId()).isEqualTo(77L);
                    assertThat(p.getMembershipStatus()).isEqualTo(ChatConstants.MEMBERSHIP_ACTIVE);
                });
        assertThat(otherSchoolConv.getStatus()).isEqualTo(ChatConstants.STATUS_READ_ONLY);
    }

    @Test
    void completingLastActiveAppointmentWithNonBoundCoachFreezesTemp1v1ToReadOnly() {
        SysStudent st = student(100L, 10L, 1L, 200L); // bound to coach 200
        SysCoach otherCoach = coach(201L, 32L, 1L);   // non-bound coach 201
        when(studentMapper.selectById(100L)).thenReturn(st);
        when(coachMapper.selectById(201L)).thenReturn(otherCoach);
        when(appointmentMapper.selectCount(any())).thenReturn(0L);

        BizChatConversation tempConv = new BizChatConversation();
        tempConv.setId(700L);
        tempConv.setConvType(ChatConstants.CONV_DIRECT);
        tempConv.setRelationKey(ChatConstants.directRelationKey(10L, 32L));
        tempConv.setStatus(ChatConstants.STATUS_ACTIVE);
        when(conversationMapper.selectOne(any())).thenReturn(tempConv);

        groupSyncService.onAppointmentStatusChanged(100L, 201L);

        assertThat(tempConv.getStatus()).isEqualTo(ChatConstants.STATUS_READ_ONLY);
        verify(conversationMapper).updateById(tempConv);
        verify(messageMapper).insert(any(BizChatMessage.class));
    }

    @Test
    void studentGraduationMarksReadOnlyLeftAndStageRevertRejoinsWithNewJoinedAtMsgId() {
        SysStudent st = student(100L, 10L, 1L, 200L);
        when(studentMapper.selectById(100L)).thenReturn(st);
        when(userMapper.selectById(10L)).thenReturn(user(10L, Roles.STUDENT, 1L, 1));

        BizChatConversation groupConv = new BizChatConversation();
        groupConv.setId(500L);
        groupConv.setConvType(ChatConstants.CONV_COACH_STUDENT_GROUP);
        groupConv.setRelationKey(ChatConstants.coachStudentGroupRelationKey(200L));
        groupConv.setLastMsgId(120L);
        groupConv.setStatus(ChatConstants.STATUS_ACTIVE);
        when(conversationMapper.selectOne(any())).thenReturn(groupConv);

        BizChatParticipant part = new BizChatParticipant();
        part.setId(1L);
        part.setConversationId(500L);
        part.setIdentityType(ParticipantType.USER.name());
        part.setUserId(10L);
        part.setJoinedAtMsgId(50L);
        part.setMembershipStatus(ChatConstants.MEMBERSHIP_ACTIVE);
        when(participantMapper.selectOne(any())).thenReturn(part);

        // Stage -> 5 (graduated)
        groupSyncService.onStudentStageChanged(100L, 5);
        assertThat(part.getMembershipStatus()).isEqualTo(ChatConstants.MEMBERSHIP_READ_ONLY_LEFT);
        assertThat(part.getLeftAtMsgId()).isEqualTo(120L);

        // New messages arrive while away (lastMsgId moves to 180)
        groupConv.setLastMsgId(180L);
        // Stage reverted 5 -> 4
        groupSyncService.onStudentStageChanged(100L, 4);
        assertThat(part.getMembershipStatus()).isEqualTo(ChatConstants.MEMBERSHIP_ACTIVE);
        assertThat(part.getJoinedAtMsgId()).isEqualTo(180L);
        assertThat(part.getLeftAtMsgId()).isNull();
    }

    @Test
    void disablingSchoolFreezesSchoolAccountChatsAndGroupOnlyKeepingCoachStudentActive() {
        SysSchool school = new SysSchool();
        school.setId(1L);
        school.setUserId(40L);
        school.setStatus(0);
        when(schoolMapper.selectById(1L)).thenReturn(school);

        BizChatConversation guestInq = new BizChatConversation();
        guestInq.setId(801L);
        guestInq.setConvType(ChatConstants.CONV_GUEST_INQUIRY);
        guestInq.setSchoolId(1L);
        guestInq.setStatus(ChatConstants.STATUS_ACTIVE);

        BizChatConversation schoolCoachGroup = new BizChatConversation();
        schoolCoachGroup.setId(802L);
        schoolCoachGroup.setConvType(ChatConstants.CONV_SCHOOL_COACH_GROUP);
        schoolCoachGroup.setSchoolId(1L);
        schoolCoachGroup.setStatus(ChatConstants.STATUS_ACTIVE);

        BizChatConversation coachStudentGroup = new BizChatConversation();
        coachStudentGroup.setId(803L);
        coachStudentGroup.setConvType(ChatConstants.CONV_COACH_STUDENT_GROUP);
        coachStudentGroup.setSchoolId(1L);
        coachStudentGroup.setStatus(ChatConstants.STATUS_ACTIVE);

        when(conversationMapper.selectList(any())).thenReturn(List.of(guestInq, schoolCoachGroup, coachStudentGroup));
        when(participantMapper.selectList(any())).thenReturn(List.of());

        groupSyncService.onSchoolStatusChanged(1L, 0);

        verify(sessionEvictor).evictIdentity(eq("USER:40"), any());
        assertThat(guestInq.getStatus()).isEqualTo(ChatConstants.STATUS_READ_ONLY);
        assertThat(schoolCoachGroup.getStatus()).isEqualTo(ChatConstants.STATUS_READ_ONLY);
        // Coach-student group must stay ACTIVE so ongoing training is uninterrupted
        assertThat(coachStudentGroup.getStatus()).isEqualTo(ChatConstants.STATUS_ACTIVE);
    }

    private static SysUser user(Long id, String role, Long schoolId, int status) {
        SysUser u = new SysUser();
        u.setId(id);
        u.setUsername("u" + id);
        u.setNickname("用户" + id);
        u.setRoleCode(role);
        u.setSchoolId(schoolId);
        u.setStatus(status);
        return u;
    }

    private static SysStudent student(Long id, Long userId, Long schoolId, Long coachId) {
        SysStudent s = new SysStudent();
        s.setId(id);
        s.setUserId(userId);
        s.setSchoolId(schoolId);
        s.setCoachId(coachId);
        s.setLearningStage(2);
        return s;
    }

    private static SysCoach coach(Long id, Long userId, Long schoolId) {
        SysCoach c = new SysCoach();
        c.setId(id);
        c.setUserId(userId);
        c.setSchoolId(schoolId);
        return c;
    }
}

package com.jiakao.ydt.chat;

import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.entity.BizChatGuestSession;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.mapper.BizChatConversationMapper;
import com.jiakao.ydt.chat.mapper.BizChatGuestSessionMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ChatIdentity;
import com.jiakao.ydt.chat.model.ParticipantType;
import com.jiakao.ydt.chat.service.ChatForwardPolicy;
import com.jiakao.ydt.chat.service.ChatGuestSessionService;
import com.jiakao.ydt.chat.service.ChatPermissionService;
import com.jiakao.ydt.chat.service.ChatStateStore;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class ChatPermissionAndGuestClaimTest {

    private SysUserMapper userMapper;
    private SysStudentMapper studentMapper;
    private SysCoachMapper coachMapper;
    private SysSchoolMapper schoolMapper;
    private BizAppointmentMapper appointmentMapper;
    private BizChatGuestSessionMapper guestSessionMapper;
    private BizChatConversationMapper conversationMapper;
    private BizChatParticipantMapper participantMapper;
    private BizChatMessageMapper messageMapper;
    private ChatStateStore stateStore;
    private ChatPermissionService permissionService;
    private ChatGuestSessionService guestSessionService;
    private ChatForwardPolicy forwardPolicy;

    @BeforeEach
    void setUp() {
        userMapper = mock(SysUserMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        appointmentMapper = mock(BizAppointmentMapper.class);
        guestSessionMapper = mock(BizChatGuestSessionMapper.class);
        conversationMapper = mock(BizChatConversationMapper.class);
        participantMapper = mock(BizChatParticipantMapper.class);
        messageMapper = mock(BizChatMessageMapper.class);
        stateStore = new ChatStateStore();
        permissionService = new ChatPermissionService(
                userMapper, studentMapper, coachMapper, schoolMapper, appointmentMapper);
        guestSessionService = new ChatGuestSessionService(
                guestSessionMapper, conversationMapper, participantMapper, messageMapper,
                studentMapper, userMapper, stateStore);
        forwardPolicy = new ChatForwardPolicy(permissionService, coachMapper, schoolMapper);
    }

    @Test
    void deniesAllForbiddenRolePairsWith403() {
        SysUser studentB = user(20L, Roles.STUDENT, 1L, 1);
        SysUser adminUser = user(99L, Roles.ADMIN, null, 1);
        SysUser coachSchool2 = user(31L, Roles.COACH, 2L, 1);
        SysUser school2User = user(41L, Roles.SCHOOL, 2L, 1);
        when(userMapper.selectById(20L)).thenReturn(studentB);
        when(userMapper.selectById(99L)).thenReturn(adminUser);
        when(userMapper.selectById(31L)).thenReturn(coachSchool2);
        when(userMapper.selectById(41L)).thenReturn(school2User);

        ChatIdentity guest = ChatIdentity.guest(1L, "访客#ABCD");
        ChatIdentity studentA = ChatIdentity.user(10L, Roles.STUDENT, 1L, "学员甲");
        ChatIdentity coachSchool1 = ChatIdentity.user(30L, Roles.COACH, 1L, "张教练");
        ChatIdentity school1 = ChatIdentity.user(40L, Roles.SCHOOL, 1L, "蓝天驾校");

        // Guest cannot start direct chat
        assertForbidden(() -> permissionService.assertCanStartDirect(guest, 20L));
        // Student cannot 1v1 chat with another student or Admin
        assertForbidden(() -> permissionService.assertCanStartDirect(studentA, 20L));
        assertForbidden(() -> permissionService.assertCanStartDirect(studentA, 99L));
        // Coach cannot chat with cross-school coach
        when(coachMapper.selectOne(any())).thenReturn(coach(100L, 30L, 1L), coach(101L, 31L, 2L));
        assertForbidden(() -> permissionService.assertCanStartDirect(coachSchool1, 31L));
        // School cannot chat with peer school
        assertForbidden(() -> permissionService.assertCanStartDirect(school1, 41L));
    }

    @Test
    void allowsStudentToNonBoundSameSchoolCoachOnlyWhenActiveAppointmentExists() {
        SysUser otherCoachUser = user(32L, Roles.COACH, 1L, 1);
        when(userMapper.selectById(32L)).thenReturn(otherCoachUser);
        SysStudent st = student(100L, 10L, 1L, 200L);
        SysCoach otherCoach = coach(201L, 32L, 1L);
        when(studentMapper.selectOne(any())).thenReturn(st);
        when(coachMapper.selectOne(any())).thenReturn(otherCoach);

        ChatIdentity studentA = ChatIdentity.user(10L, Roles.STUDENT, 1L, "学员甲");

        // No active appointment -> 403
        when(appointmentMapper.selectCount(any())).thenReturn(0L);
        assertForbidden(() -> permissionService.assertCanStartDirect(studentA, 32L));

        // Active BOOKED/CHECKED_IN appointment -> allowed
        when(appointmentMapper.selectCount(any())).thenReturn(1L);
        permissionService.assertCanStartDirect(studentA, 32L);
    }

    @Test
    void guestClaimByEnrolledStudentMarksOtherSchoolInquiriesReadOnlyAndRejectsNonStudent() {
        SecurityUser coachSu = new SecurityUser(30L, "coach1", "p", Roles.COACH, 1L, true);
        assertForbidden(() -> guestSessionService.claimForStudent(coachSu, "raw-token"));

        String rawToken = "guest-secret-token-1234567890";
        String tokenHash = ChatGuestSessionService.sha256Hex(rawToken);
        BizChatGuestSession gs = new BizChatGuestSession();
        gs.setId(5L);
        gs.setTokenHash(tokenHash);
        gs.setDisplayName("访客#1234");
        gs.setExpireTime(LocalDateTime.now().plusDays(5));
        when(guestSessionMapper.selectOne(any())).thenReturn(gs);

        SysStudent enrolled = student(100L, 10L, 1L, 200L);
        when(studentMapper.selectOne(any())).thenReturn(enrolled);
        SysUser stuUser = user(10L, Roles.STUDENT, 1L, 1);
        when(userMapper.selectById(10L)).thenReturn(stuUser);

        BizChatParticipant pOwn = new BizChatParticipant();
        pOwn.setId(1L);
        pOwn.setConversationId(501L);
        pOwn.setIdentityType(ParticipantType.GUEST.name());
        pOwn.setGuestSessionId(5L);

        BizChatParticipant pOther = new BizChatParticipant();
        pOther.setId(2L);
        pOther.setConversationId(502L);
        pOther.setIdentityType(ParticipantType.GUEST.name());
        pOther.setGuestSessionId(5L);

        when(participantMapper.selectList(any())).thenReturn(List.of(pOwn, pOther));

        BizChatConversation convOwn = new BizChatConversation();
        convOwn.setId(501L);
        convOwn.setConvType(ChatConstants.CONV_GUEST_INQUIRY);
        convOwn.setSchoolId(1L);
        convOwn.setStatus(ChatConstants.STATUS_ACTIVE);

        BizChatConversation convOther = new BizChatConversation();
        convOther.setId(502L);
        convOther.setConvType(ChatConstants.CONV_GUEST_INQUIRY);
        convOther.setSchoolId(2L);
        convOther.setStatus(ChatConstants.STATUS_ACTIVE);

        when(conversationMapper.selectById(501L)).thenReturn(convOwn);
        when(conversationMapper.selectById(502L)).thenReturn(convOther);
        // Existing direct conv lookup returns null
        when(conversationMapper.selectOne(any())).thenReturn(null);
        // School user lookup for conv 501 / 502 participant
        BizChatParticipant schoolPart1 = new BizChatParticipant();
        schoolPart1.setIdentityType(ParticipantType.USER.name());
        schoolPart1.setUserId(40L);
        schoolPart1.setRoleCode(Roles.SCHOOL);
        when(participantMapper.selectOne(any())).thenReturn(schoolPart1);

        SecurityUser studentSu = new SecurityUser(10L, "stu1", "p", Roles.STUDENT, 1L, true);
        var res = guestSessionService.claimForStudent(studentSu, rawToken);

        assertThat(res.claimedCount()).isEqualTo(2);
        assertThat(res.readOnlyArchivedCount()).isEqualTo(1);
        assertThat(convOwn.getConvType()).isEqualTo(ChatConstants.CONV_DIRECT);
        assertThat(convOwn.getStatus()).isEqualTo(ChatConstants.STATUS_ACTIVE);
        assertThat(convOther.getStatus()).isEqualTo(ChatConstants.STATUS_READ_ONLY);
        verify(messageMapper, atLeast(2)).insert(any(BizChatMessage.class));
    }

    @Test
    void guestClaimMigratesGuestSentMessagesToClaimingStudentAndClarifiesCrossSchoolTip() {
        String rawToken = "guest-secret-token-migrate-msgs";
        String tokenHash = ChatGuestSessionService.sha256Hex(rawToken);
        BizChatGuestSession gs = new BizChatGuestSession();
        gs.setId(9L);
        gs.setTokenHash(tokenHash);
        gs.setDisplayName("访客#D769");
        gs.setExpireTime(LocalDateTime.now().plusDays(5));
        when(guestSessionMapper.selectOne(any())).thenReturn(gs);

        SysStudent enrolled = student(100L, 10L, 1L, 200L);
        when(studentMapper.selectOne(any())).thenReturn(enrolled);
        SysUser stuUser = user(10L, Roles.STUDENT, 1L, 1);
        stuUser.setNickname("康诺波");
        when(userMapper.selectById(10L)).thenReturn(stuUser);

        BizChatParticipant pOther = new BizChatParticipant();
        pOther.setId(2L);
        pOther.setConversationId(502L);
        pOther.setIdentityType(ParticipantType.GUEST.name());
        pOther.setGuestSessionId(9L);
        when(participantMapper.selectList(any())).thenReturn(List.of(pOther));

        BizChatConversation convOther = new BizChatConversation();
        convOther.setId(502L);
        convOther.setConvType(ChatConstants.CONV_GUEST_INQUIRY);
        convOther.setSchoolId(2L);
        convOther.setStatus(ChatConstants.STATUS_ACTIVE);
        when(conversationMapper.selectById(502L)).thenReturn(convOther);

        BizChatMessage guestMsg = new BizChatMessage();
        guestMsg.setId(9001L);
        guestMsg.setConversationId(502L);
        guestMsg.setSenderIdentityType(ParticipantType.GUEST.name());
        guestMsg.setSenderGuestSessionId(9L);
        guestMsg.setSenderUserId(null);
        guestMsg.setSenderRole(ChatConstants.ROLE_GUEST);
        guestMsg.setSenderNameSnapshot("访客#D769");
        guestMsg.setMsgType(ChatConstants.MSG_TEXT);
        guestMsg.setContent("学费2980包含考试费吗？");
        when(messageMapper.selectList(any())).thenReturn(List.of(guestMsg));

        SecurityUser studentSu = new SecurityUser(10L, "stu1", "p", Roles.STUDENT, 1L, true);
        guestSessionService.claimForStudent(studentSu, rawToken);

        assertThat(guestMsg.getSenderIdentityType()).isEqualTo(ParticipantType.USER.name());
        assertThat(guestMsg.getSenderUserId()).isEqualTo(10L);
        assertThat(guestMsg.getSenderGuestSessionId()).isNull();
        assertThat(guestMsg.getSenderRole()).isEqualTo(Roles.STUDENT);
        assertThat(guestMsg.getSenderNameSnapshot()).isEqualTo("康诺波（访客阶段）");
        verify(messageMapper).updateById(guestMsg);

        var tipCaptor = org.mockito.ArgumentCaptor.forClass(BizChatMessage.class);
        verify(messageMapper).insert(tipCaptor.capture());
        assertThat(tipCaptor.getValue().getContent())
                .contains("访客阶段")
                .contains("该学员已报名其他驾校")
                .doesNotContain("因您已报名其他驾校");
    }

    @Test
    void forwardPolicyAllowsWhitelistedTypesAndRejectsPrivateCardsOrRecalled() {
        ChatIdentity coach = ChatIdentity.user(30L, Roles.COACH, 1L, "张教练");
        ChatIdentity school = ChatIdentity.user(40L, Roles.SCHOOL, 1L, "蓝天驾校");

        BizChatConversation coachGroup = new BizChatConversation();
        coachGroup.setId(700L);
        coachGroup.setConvType(ChatConstants.CONV_COACH_STUDENT_GROUP);
        coachGroup.setSchoolId(1L);
        coachGroup.setStatus(ChatConstants.STATUS_ACTIVE);

        BizChatConversation schoolCoachGroup = new BizChatConversation();
        schoolCoachGroup.setId(701L);
        schoolCoachGroup.setConvType(ChatConstants.CONV_SCHOOL_COACH_GROUP);
        schoolCoachGroup.setSchoolId(1L);
        schoolCoachGroup.setStatus(ChatConstants.STATUS_ACTIVE);

        BizChatMessage textMsg = msg(ChatConstants.MSG_TEXT, 0);
        BizChatMessage wrongQCard = msg(ChatConstants.MSG_CARD_WRONG_QUESTION, 0);
        BizChatMessage apptCard = msg(ChatConstants.MSG_CARD_APPOINTMENT, 0);
        BizChatMessage enrollCard = msg(ChatConstants.MSG_CARD_ENROLL_INVITE, 0);
        BizChatMessage inquiryCard = msg(ChatConstants.MSG_CARD_SCHOOL_INQUIRY, 0);
        BizChatMessage recalledText = msg(ChatConstants.MSG_TEXT, 1);

        forwardPolicy.assertForwardable(coach, textMsg, coachGroup);
        forwardPolicy.assertForwardable(coach, wrongQCard, coachGroup);
        forwardPolicy.assertForwardable(school, inquiryCard, schoolCoachGroup);

        assertForbidden(() -> forwardPolicy.assertForwardable(coach, apptCard, coachGroup));
        assertForbidden(() -> forwardPolicy.assertForwardable(school, enrollCard, schoolCoachGroup));
        assertForbidden(() -> forwardPolicy.assertForwardable(coach, inquiryCard, coachGroup));
        assertForbidden(() -> forwardPolicy.assertForwardable(coach, recalledText, coachGroup));
    }

    @Test
    void guestRateLimitRejectsEleventhMessageWithinOneMinute() {
        for (int i = 0; i < 10; i++) {
            guestSessionService.assertMessageRateLimit(88L, "127.0.0.1");
        }
        assertThatThrownBy(() -> guestSessionService.assertMessageRateLimit(88L, "127.0.0.1"))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("频繁");
    }

    private static void assertForbidden(Runnable action) {
        assertThatThrownBy(action::run)
                .isInstanceOf(BusinessException.class)
                .extracting("code")
                .isEqualTo(403);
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

    private static BizChatMessage msg(String type, int recalled) {
        BizChatMessage m = new BizChatMessage();
        m.setId(1L);
        m.setMsgType(type);
        m.setRecalled(recalled);
        return m;
    }
}

package com.jiakao.ydt.service;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.conditions.update.LambdaUpdateWrapper;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.BeforeAll;
import com.jiakao.ydt.alert.service.AlertNotificationService;
import com.jiakao.ydt.chat.entity.BizChatConversation;
import com.jiakao.ydt.chat.entity.BizChatMessage;
import com.jiakao.ydt.chat.entity.BizChatParticipant;
import com.jiakao.ydt.chat.event.ChatRelationshipEvent;
import com.jiakao.ydt.chat.event.ChatRelationshipEventListener;
import com.jiakao.ydt.chat.mapper.BizChatConversationMapper;
import com.jiakao.ydt.chat.mapper.BizChatMessageMapper;
import com.jiakao.ydt.chat.mapper.BizChatParticipantMapper;
import com.jiakao.ydt.chat.model.ChatConstants;
import com.jiakao.ydt.chat.model.ParticipantType;
import com.jiakao.ydt.chat.service.ChatGroupSyncService;
import com.jiakao.ydt.chat.service.ChatPermissionService;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.dto.LoginResponse;
import com.jiakao.ydt.dto.StudentEnrollRequest;
import com.jiakao.ydt.dto.StudentTransferCreateRequest;
import com.jiakao.ydt.dto.StudentTransferHandleRequest;
import com.jiakao.ydt.dto.StudentTransferVO;
import com.jiakao.ydt.entity.BizAppointment;
import com.jiakao.ydt.entity.BizExamRegistration;
import com.jiakao.ydt.entity.BizStudentTransferRequest;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizAppointmentMapper;
import com.jiakao.ydt.mapper.BizEnrollmentMapper;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.BizReviewMapper;
import com.jiakao.ydt.mapper.BizStudentTransferRequestMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.security.audit.AuditLog;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;
import java.time.LocalDateTime;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * 包 2 Task 8（AC-S2-09）：学员换教练/退学流转审批、退学显式置空与重报名清理、IM 群组私聊自动同步测试。
 */
class StudentTransferAndImSyncTest {

    private BizStudentTransferRequestMapper transferMapper;
    private SysStudentMapper studentMapper;
    private SysUserMapper userMapper;
    private SysCoachMapper coachMapper;
    private SysSchoolMapper schoolMapper;
    private BizAppointmentMapper appointmentMapper;
    private BizExamRegistrationMapper examRegistrationMapper;
    private ApplicationEventPublisher eventPublisher;
    private AlertNotificationService alertNotificationService;
    private StudentTransferService transferService;

    @BeforeAll
    static void initMybatisPlusTableInfo() {
        MapperBuilderAssistant assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "");
        TableInfoHelper.initTableInfo(assistant, SysStudent.class);
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
        TableInfoHelper.initTableInfo(assistant, BizAppointment.class);
        TableInfoHelper.initTableInfo(assistant, BizExamRegistration.class);
        TableInfoHelper.initTableInfo(assistant, BizStudentTransferRequest.class);
    }

    @BeforeEach
    void setUp() {
        transferMapper = mock(BizStudentTransferRequestMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        userMapper = mock(SysUserMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        schoolMapper = mock(SysSchoolMapper.class);
        appointmentMapper = mock(BizAppointmentMapper.class);
        examRegistrationMapper = mock(BizExamRegistrationMapper.class);
        eventPublisher = mock(ApplicationEventPublisher.class);
        alertNotificationService = mock(AlertNotificationService.class);

        transferService = new StudentTransferService(
                transferMapper, studentMapper, userMapper, coachMapper, schoolMapper,
                appointmentMapper, examRegistrationMapper, eventPublisher, alertNotificationService);
    }

    @Test
    void createChangeCoachValidatesSameSchoolDistinctCoachAndNoDuplicatePending() {
        SecurityUser studentUser = new SecurityUser(101L, "stu1", "pwd", Roles.STUDENT, 10L, true);
        SysStudent st = student(1001L, 101L, 10L, 201L, 2);
        when(studentMapper.selectOne(any())).thenReturn(st);
        when(transferMapper.selectCount(any())).thenReturn(0L);

        // Same coach rejected
        StudentTransferCreateRequest sameCoachReq = new StudentTransferCreateRequest();
        sameCoachReq.setRequestType("CHANGE_COACH");
        sameCoachReq.setToCoachId(201L);
        sameCoachReq.setReason("希望调整练车时间段");
        assertThatThrownBy(() -> transferService.createRequest(studentUser, sameCoachReq))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("相同");

        // Cross-school coach rejected
        SysCoach otherSchoolCoach = coach(299L, 399L, 99L);
        when(coachMapper.selectById(299L)).thenReturn(otherSchoolCoach);
        StudentTransferCreateRequest crossSchoolReq = new StudentTransferCreateRequest();
        crossSchoolReq.setRequestType("CHANGE_COACH");
        crossSchoolReq.setToCoachId(299L);
        crossSchoolReq.setReason("想换到其他驾校教练");
        assertThatThrownBy(() -> transferService.createRequest(studentUser, crossSchoolReq))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("驾校");

        // Valid same-school coach accepted
        SysCoach validCoach = coach(202L, 302L, 10L);
        when(coachMapper.selectById(202L)).thenReturn(validCoach);
        when(userMapper.selectById(302L)).thenReturn(user(302L, Roles.COACH, 10L, "李教练", 1));
        when(schoolMapper.selectById(10L)).thenReturn(school(10L, 400L, "南湖驾校"));
        when(transferMapper.insert(any(BizStudentTransferRequest.class))).thenAnswer(inv -> {
            BizStudentTransferRequest r = inv.getArgument(0);
            r.setId(5001L);
            return 1;
        });

        StudentTransferCreateRequest okReq = new StudentTransferCreateRequest();
        okReq.setRequestType("CHANGE_COACH");
        okReq.setToCoachId(202L);
        okReq.setReason("新教练晚上有空档，方便下班练车");

        StudentTransferVO vo = transferService.createRequest(studentUser, okReq);
        assertThat(vo.getId()).isEqualTo(5001L);
        assertThat(vo.getRequestType()).isEqualTo("CHANGE_COACH");
        assertThat(vo.getFromCoachId()).isEqualTo(201L);
        assertThat(vo.getToCoachId()).isEqualTo(202L);
        assertThat(vo.getStatus()).isEqualTo("PENDING");

        // Duplicate PENDING rejected
        when(transferMapper.selectCount(any())).thenReturn(1L);
        assertThatThrownBy(() -> transferService.createRequest(studentUser, okReq))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("待审批");
    }

    @Test
    void createWithdrawRejectsGraduatedStudentAndCancelEnforcesOwnership() {
        SecurityUser studentUser = new SecurityUser(101L, "stu1", "pwd", Roles.STUDENT, 10L, true);
        SysStudent graduated = student(1001L, 101L, 10L, 201L, 5);
        when(studentMapper.selectOne(any())).thenReturn(graduated);
        when(transferMapper.selectCount(any())).thenReturn(0L);

        StudentTransferCreateRequest withdrawReq = new StudentTransferCreateRequest();
        withdrawReq.setRequestType("WITHDRAW");
        withdrawReq.setReason("个人行程变更暂时无法继续学车");
        assertThatThrownBy(() -> transferService.createRequest(studentUser, withdrawReq))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("结业");

        // Cancel other student's request -> 403
        BizStudentTransferRequest others = new BizStudentTransferRequest();
        others.setId(5002L);
        others.setStudentUserId(999L);
        others.setStatus("PENDING");
        when(transferMapper.selectByIdForUpdate(5002L)).thenReturn(others);
        assertThatThrownBy(() -> transferService.cancelRequest(studentUser, 5002L))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);
    }

    @Test
    void approveChangeCoachSwitchesStudentCoachPublishesImEventAndBlocksCrossSchool() {
        BizStudentTransferRequest pending = new BizStudentTransferRequest();
        pending.setId(6001L);
        pending.setSchoolId(10L);
        pending.setStudentId(1001L);
        pending.setStudentUserId(101L);
        pending.setRequestType("CHANGE_COACH");
        pending.setFromCoachId(201L);
        pending.setToCoachId(202L);
        pending.setReason("调整练车时间");
        pending.setStatus("PENDING");
        when(transferMapper.selectByIdForUpdate(6001L)).thenReturn(pending);

        // Cross-school school admin rejected 403
        SecurityUser otherSchool = new SecurityUser(409L, "other_school", "pwd", Roles.SCHOOL, 99L, true);
        StudentTransferHandleRequest approveReq = new StudentTransferHandleRequest();
        approveReq.setDecision("APPROVE");
        approveReq.setHandleRemark("同意调整教练");
        assertThatThrownBy(() -> transferService.handleRequest(otherSchool, 6001L, approveReq))
                .isInstanceOf(BusinessException.class)
                .extracting("code").isEqualTo(403);

        // Same-school approves
        SecurityUser mySchool = new SecurityUser(400L, "school10", "pwd", Roles.SCHOOL, 10L, true);
        SysStudent st = student(1001L, 101L, 10L, 201L, 2);
        when(studentMapper.selectById(1001L)).thenReturn(st);
        when(coachMapper.selectById(202L)).thenReturn(coach(202L, 302L, 10L));
        when(coachMapper.selectById(201L)).thenReturn(coach(201L, 301L, 10L));
        when(userMapper.selectById(302L)).thenReturn(user(302L, Roles.COACH, 10L, "李教练", 1));
        when(userMapper.selectById(301L)).thenReturn(user(301L, Roles.COACH, 10L, "张教练", 1));

        StudentTransferVO vo = transferService.handleRequest(mySchool, 6001L, approveReq);

        assertThat(vo.getStatus()).isEqualTo("APPROVED");
        assertThat(st.getCoachId()).isEqualTo(202L);
        verify(studentMapper).updateById(st);
        verify(transferMapper).updateById(pending);

        ArgumentCaptor<Object> eventCaptor = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publishEvent(eventCaptor.capture());
        assertThat(eventCaptor.getValue()).isInstanceOf(ChatRelationshipEvent.class);
        ChatRelationshipEvent ev = (ChatRelationshipEvent) eventCaptor.getValue();
        assertThat(ev.type()).isEqualTo(ChatRelationshipEvent.Type.STUDENT_COACH_CHANGED);
        assertThat(ev.schoolId()).isEqualTo(10L);
        assertThat(ev.previousCoachId()).isEqualTo(201L);
        assertThat(ev.coachId()).isEqualTo(202L);
        assertThat(ev.studentId()).isEqualTo(1001L);
        assertThat(ev.userId()).isEqualTo(101L);

        ArgumentCaptor<AlertNotificationService.SystemAlertCommand> alertCap =
                ArgumentCaptor.forClass(AlertNotificationService.SystemAlertCommand.class);
        verify(alertNotificationService, atLeastOnce()).emitSystemAlert(alertCap.capture());
        List<AlertNotificationService.SystemAlertCommand> coachAlerts = alertCap.getAllValues().stream()
                .filter(c -> Roles.COACH.equals(c.recipientRole()))
                .toList();
        assertThat(coachAlerts).hasSize(2);
        assertThat(coachAlerts).allSatisfy(c -> assertThat(c.actionPath()).isEqualTo("/app/my-students"));
    }

    @Test
    @SuppressWarnings("unchecked")
    void approveWithdrawExplicitlyClearsStudentAndUserWithLambdaUpdateWrapperCancelsBookingsAndPublishesEvent() {
        BizStudentTransferRequest pending = new BizStudentTransferRequest();
        pending.setId(6002L);
        pending.setSchoolId(10L);
        pending.setStudentId(1001L);
        pending.setStudentUserId(101L);
        pending.setRequestType("WITHDRAW");
        pending.setFromCoachId(201L);
        pending.setReason("工作调动回外地发展");
        pending.setStatus("PENDING");
        when(transferMapper.selectByIdForUpdate(6002L)).thenReturn(pending);

        SysStudent st = student(1001L, 101L, 10L, 201L, 2);
        when(studentMapper.selectById(1001L)).thenReturn(st);
        when(coachMapper.selectById(201L)).thenReturn(coach(201L, 301L, 10L));
        when(appointmentMapper.update(isNull(), any(LambdaUpdateWrapper.class))).thenReturn(2);
        when(examRegistrationMapper.update(isNull(), any(LambdaUpdateWrapper.class))).thenReturn(1);
        when(studentMapper.update(isNull(), any(LambdaUpdateWrapper.class))).thenReturn(1);
        when(userMapper.update(isNull(), any(LambdaUpdateWrapper.class))).thenReturn(1);

        SecurityUser mySchool = new SecurityUser(400L, "school10", "pwd", Roles.SCHOOL, 10L, true);
        StudentTransferHandleRequest approveReq = new StudentTransferHandleRequest();
        approveReq.setDecision("APPROVE");
        approveReq.setHandleRemark("已核实并同意办理退学");

        StudentTransferVO vo = transferService.handleRequest(mySchool, 6002L, approveReq);

        assertThat(vo.getStatus()).isEqualTo("APPROVED");
        assertThat(vo.getCancelledAppointmentCount()).isEqualTo(2);
        assertThat(vo.getClosedExamRegistrationCount()).isEqualTo(1);

        // Must cancel active appointments and close submitted exam registrations
        verify(appointmentMapper).update(isNull(), any(LambdaUpdateWrapper.class));
        verify(examRegistrationMapper).update(isNull(), any(LambdaUpdateWrapper.class));

        // Review Focus #4: MUST use LambdaUpdateWrapper (not updateById) to explicitly set NULL fields
        ArgumentCaptor<LambdaUpdateWrapper<SysStudent>> studentUpdateCap = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(studentMapper).update(isNull(), studentUpdateCap.capture());
        String studentSqlSet = studentUpdateCap.getValue().getSqlSet();
        assertThat(studentSqlSet).contains("school_id=").contains("coach_id=")
                .contains("withdraw_status=").contains("withdrawn_at=");
        assertThat(studentUpdateCap.getValue().getParamNameValuePairs().values()).contains("WITHDRAWN");
        verify(studentMapper, never()).updateById(any());

        ArgumentCaptor<LambdaUpdateWrapper<SysUser>> userUpdateCap = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(userMapper).update(isNull(), userUpdateCap.capture());
        assertThat(userUpdateCap.getValue().getSqlSet()).contains("school_id=");
        verify(userMapper, never()).updateById(any());

        ArgumentCaptor<Object> eventCaptor = ArgumentCaptor.forClass(Object.class);
        verify(eventPublisher).publishEvent(eventCaptor.capture());
        ChatRelationshipEvent ev = (ChatRelationshipEvent) eventCaptor.getValue();
        assertThat(ev.type()).isEqualTo(ChatRelationshipEvent.Type.STUDENT_WITHDRAWN);
        assertThat(ev.schoolId()).isEqualTo(10L);
        assertThat(ev.coachId()).isEqualTo(201L);
        assertThat(ev.studentId()).isEqualTo(1001L);
        assertThat(ev.userId()).isEqualTo(101L);

        ArgumentCaptor<AlertNotificationService.SystemAlertCommand> withdrawAlertCap =
                ArgumentCaptor.forClass(AlertNotificationService.SystemAlertCommand.class);
        verify(alertNotificationService, atLeastOnce()).emitSystemAlert(withdrawAlertCap.capture());
        List<AlertNotificationService.SystemAlertCommand> withdrawCoachAlerts = withdrawAlertCap.getAllValues().stream()
                .filter(c -> Roles.COACH.equals(c.recipientRole()))
                .toList();
        assertThat(withdrawCoachAlerts).hasSize(1);
        assertThat(withdrawCoachAlerts.get(0).actionPath()).isEqualTo("/app/my-students");
    }

    @Test
    void imSyncOnStudentCoachChangedArchivesOldGroupFreezesOldDirectAndJoinsNewGroup() {
        BizChatConversationMapper convMapper = mock(BizChatConversationMapper.class);
        BizChatParticipantMapper partMapper = mock(BizChatParticipantMapper.class);
        BizChatMessageMapper msgMapper = mock(BizChatMessageMapper.class);
        SysUserMapper uMapper = mock(SysUserMapper.class);
        SysStudentMapper stMapper = mock(SysStudentMapper.class);
        SysCoachMapper cMapper = mock(SysCoachMapper.class);
        SysSchoolMapper scMapper = mock(SysSchoolMapper.class);
        BizAppointmentMapper apptMapper = mock(BizAppointmentMapper.class);
        ChatPermissionService permService = new ChatPermissionService(uMapper, stMapper, cMapper, scMapper, apptMapper);
        ChatGroupSyncService syncService = new ChatGroupSyncService(
                convMapper, partMapper, msgMapper, uMapper, stMapper, cMapper, scMapper, permService, null, null);

        SysStudent st = student(1001L, 101L, 10L, 202L, 2);
        SysCoach oldCoach = coach(201L, 301L, 10L);
        SysCoach newCoach = coach(202L, 302L, 10L);
        when(stMapper.selectById(1001L)).thenReturn(st);
        when(stMapper.selectOne(any())).thenReturn(st);
        when(cMapper.selectById(202L)).thenReturn(newCoach);
        when(cMapper.selectOne(any())).thenReturn(oldCoach);
        when(uMapper.selectById(302L)).thenReturn(user(302L, Roles.COACH, 10L, "李教练", 1));
        when(uMapper.selectById(101L)).thenReturn(user(101L, Roles.STUDENT, 10L, "林同学", 1));
        when(apptMapper.selectCount(any())).thenReturn(0L);

        BizChatParticipant oldGroupPart = new BizChatParticipant();
        oldGroupPart.setId(11L);
        oldGroupPart.setConversationId(701L);
        oldGroupPart.setIdentityType(ParticipantType.USER.name());
        oldGroupPart.setUserId(101L);
        oldGroupPart.setMembershipStatus(ChatConstants.MEMBERSHIP_ACTIVE);

        BizChatParticipant oldDirectPart = new BizChatParticipant();
        oldDirectPart.setId(12L);
        oldDirectPart.setConversationId(702L);
        oldDirectPart.setIdentityType(ParticipantType.USER.name());
        oldDirectPart.setUserId(101L);
        oldDirectPart.setMembershipStatus(ChatConstants.MEMBERSHIP_ACTIVE);

        BizChatParticipant oldCoachPeer = new BizChatParticipant();
        oldCoachPeer.setConversationId(702L);
        oldCoachPeer.setIdentityType(ParticipantType.USER.name());
        oldCoachPeer.setUserId(301L);
        oldCoachPeer.setRoleCode(Roles.COACH);

        BizChatConversation oldGroup = new BizChatConversation();
        oldGroup.setId(701L);
        oldGroup.setConvType(ChatConstants.CONV_COACH_STUDENT_GROUP);
        oldGroup.setSchoolId(10L);
        oldGroup.setCoachId(201L);
        oldGroup.setLastMsgId(88L);
        oldGroup.setStatus(ChatConstants.STATUS_ACTIVE);

        BizChatConversation oldDirect = new BizChatConversation();
        oldDirect.setId(702L);
        oldDirect.setConvType(ChatConstants.CONV_DIRECT);
        oldDirect.setSchoolId(10L);
        oldDirect.setStatus(ChatConstants.STATUS_ACTIVE);

        BizChatConversation newGroup = new BizChatConversation();
        newGroup.setId(703L);
        newGroup.setConvType(ChatConstants.CONV_COACH_STUDENT_GROUP);
        newGroup.setRelationKey(ChatConstants.coachStudentGroupRelationKey(202L));
        newGroup.setSchoolId(10L);
        newGroup.setCoachId(202L);
        newGroup.setLastMsgId(150L);
        newGroup.setStatus(ChatConstants.STATUS_ACTIVE);

        when(partMapper.selectList(any())).thenReturn(
                List.of(oldGroupPart, oldDirectPart),
                List.of(oldDirectPart, oldCoachPeer));
        when(convMapper.selectById(701L)).thenReturn(oldGroup);
        when(convMapper.selectById(702L)).thenReturn(oldDirect);
        when(convMapper.selectOne(any())).thenReturn(newGroup);
        when(stMapper.selectList(any())).thenReturn(List.of(st));
        when(partMapper.selectOne(any())).thenReturn(null);

        syncService.onStudentCoachChanged(10L, 201L, 202L, 1001L, 101L);

        assertThat(oldGroupPart.getMembershipStatus()).isEqualTo(ChatConstants.MEMBERSHIP_READ_ONLY_LEFT);
        assertThat(oldGroupPart.getLeftAtMsgId()).isEqualTo(88L);
        assertThat(oldDirect.getStatus()).isEqualTo(ChatConstants.STATUS_READ_ONLY);

        ArgumentCaptor<BizChatParticipant> joinedCap = ArgumentCaptor.forClass(BizChatParticipant.class);
        verify(partMapper, atLeastOnce()).insert(joinedCap.capture());
        assertThat(joinedCap.getAllValues()).anySatisfy(p -> {
            assertThat(p.getConversationId()).isEqualTo(703L);
            assertThat(p.getUserId()).isEqualTo(101L);
            assertThat(p.getJoinedAtMsgId()).isEqualTo(150L);
            assertThat(p.getMembershipStatus()).isEqualTo(ChatConstants.MEMBERSHIP_ACTIVE);
        });
    }

    @Test
    void imSyncOnStudentWithdrawnLeavesCoachGroupAndFreezesOldSchoolAndCoachDirectChats() {
        BizChatConversationMapper convMapper = mock(BizChatConversationMapper.class);
        BizChatParticipantMapper partMapper = mock(BizChatParticipantMapper.class);
        BizChatMessageMapper msgMapper = mock(BizChatMessageMapper.class);
        SysUserMapper uMapper = mock(SysUserMapper.class);
        SysStudentMapper stMapper = mock(SysStudentMapper.class);
        SysCoachMapper cMapper = mock(SysCoachMapper.class);
        SysSchoolMapper scMapper = mock(SysSchoolMapper.class);
        BizAppointmentMapper apptMapper = mock(BizAppointmentMapper.class);
        ChatPermissionService permService = new ChatPermissionService(uMapper, stMapper, cMapper, scMapper, apptMapper);
        ChatGroupSyncService syncService = new ChatGroupSyncService(
                convMapper, partMapper, msgMapper, uMapper, stMapper, cMapper, scMapper, permService, null, null);

        BizChatParticipant groupPart = new BizChatParticipant();
        groupPart.setId(21L);
        groupPart.setConversationId(801L);
        groupPart.setIdentityType(ParticipantType.USER.name());
        groupPart.setUserId(101L);
        groupPart.setMembershipStatus(ChatConstants.MEMBERSHIP_ACTIVE);

        BizChatParticipant schoolDirectPart = new BizChatParticipant();
        schoolDirectPart.setId(22L);
        schoolDirectPart.setConversationId(802L);
        schoolDirectPart.setIdentityType(ParticipantType.USER.name());
        schoolDirectPart.setUserId(101L);

        BizChatParticipant coachDirectPart = new BizChatParticipant();
        coachDirectPart.setId(23L);
        coachDirectPart.setConversationId(803L);
        coachDirectPart.setIdentityType(ParticipantType.USER.name());
        coachDirectPart.setUserId(101L);

        BizChatConversation coachGroup = new BizChatConversation();
        coachGroup.setId(801L);
        coachGroup.setConvType(ChatConstants.CONV_COACH_STUDENT_GROUP);
        coachGroup.setSchoolId(10L);
        coachGroup.setCoachId(201L);
        coachGroup.setLastMsgId(66L);
        coachGroup.setStatus(ChatConstants.STATUS_ACTIVE);

        BizChatConversation schoolDirect = new BizChatConversation();
        schoolDirect.setId(802L);
        schoolDirect.setConvType(ChatConstants.CONV_DIRECT);
        schoolDirect.setSchoolId(10L);
        schoolDirect.setStatus(ChatConstants.STATUS_ACTIVE);

        BizChatConversation coachDirect = new BizChatConversation();
        coachDirect.setId(803L);
        coachDirect.setConvType(ChatConstants.CONV_DIRECT);
        coachDirect.setSchoolId(10L);
        coachDirect.setStatus(ChatConstants.STATUS_ACTIVE);

        when(partMapper.selectList(any())).thenReturn(List.of(groupPart, schoolDirectPart, coachDirectPart));
        when(convMapper.selectById(801L)).thenReturn(coachGroup);
        when(convMapper.selectById(802L)).thenReturn(schoolDirect);
        when(convMapper.selectById(803L)).thenReturn(coachDirect);

        // Also test ChatRelationshipEventListener dispatch
        ChatRelationshipEventListener listener = new ChatRelationshipEventListener(syncService, stMapper);
        listener.onRelationshipEvent(ChatRelationshipEvent.studentWithdrawn(10L, 201L, 1001L, 101L));

        assertThat(groupPart.getMembershipStatus()).isEqualTo(ChatConstants.MEMBERSHIP_READ_ONLY_LEFT);
        assertThat(groupPart.getLeftAtMsgId()).isEqualTo(66L);
        assertThat(schoolDirect.getStatus()).isEqualTo(ChatConstants.STATUS_READ_ONLY);
        assertThat(coachDirect.getStatus()).isEqualTo(ChatConstants.STATUS_READ_ONLY);
        verify(msgMapper, atLeastOnce()).insert(any(BizChatMessage.class));
    }

    @Test
    @SuppressWarnings("unchecked")
    void reEnrollAfterWithdrawalPreservesUpdateByIdAndExplicitlyClearsWithdrawStatus() {
        SysUserMapper uMapper = mock(SysUserMapper.class);
        SysSchoolMapper scMapper = mock(SysSchoolMapper.class);
        SysCoachMapper cMapper = mock(SysCoachMapper.class);
        SysStudentMapper stMapper = mock(SysStudentMapper.class);
        BizReviewMapper revMapper = mock(BizReviewMapper.class);
        BizEnrollmentMapper enrMapper = mock(BizEnrollmentMapper.class);
        AuthService authService = mock(AuthService.class);
        StudentPortalService portalService = new StudentPortalService(
                uMapper, scMapper, cMapper, stMapper, revMapper, enrMapper, authService);

        SysUser u = user(101L, Roles.STUDENT, null, "林同学", 1);
        when(uMapper.selectById(101L)).thenReturn(u);
        when(scMapper.selectById(20L)).thenReturn(school(20L, 420L, "新驾校"));
        when(cMapper.selectById(220L)).thenReturn(coach(220L, 320L, 20L));

        SysStudent withdrawnStudent = student(1001L, 101L, null, null, 2);
        withdrawnStudent.setWithdrawStatus("WITHDRAWN");
        withdrawnStudent.setWithdrawnAt(LocalDateTime.now().minusDays(3));
        when(stMapper.selectOne(any())).thenReturn(withdrawnStudent);

        LoginResponse resp = new LoginResponse();
        resp.setToken("fresh-jwt");
        when(authService.refreshLogin(101L)).thenReturn(resp);

        StudentEnrollRequest req = new StudentEnrollRequest();
        req.setSchoolId(20L);
        req.setCoachId(220L);
        req.setPhone("13911112222");
        req.setEmail("lin@example.com");

        LoginResponse out = portalService.enroll(101L, req);
        assertThat(out.getToken()).isEqualTo("fresh-jwt");
        assertThat(withdrawnStudent.getSchoolId()).isEqualTo(20L);
        assertThat(withdrawnStudent.getCoachId()).isEqualTo(220L);
        assertThat(withdrawnStudent.getWithdrawStatus()).isNull();
        assertThat(withdrawnStudent.getWithdrawnAt()).isNull();
        verify(stMapper).updateById(withdrawnStudent);

        ArgumentCaptor<LambdaUpdateWrapper<SysStudent>> clearCap = ArgumentCaptor.forClass(LambdaUpdateWrapper.class);
        verify(stMapper).update(isNull(), clearCap.capture());
        assertThat(clearCap.getValue().getSqlSet())
                .contains("withdraw_status=")
                .contains("withdrawn_at=");
    }

    @Test
    void newGroupSyncMethodsDeclareRequiresNewAndTransferHandleDeclaresAuditLog() throws Exception {
        for (String name : List.of("onStudentCoachChanged", "onStudentWithdrawn")) {
            Method found = null;
            for (Method m : ChatGroupSyncService.class.getDeclaredMethods()) {
                if (m.getName().equals(name)) {
                    found = m;
                    break;
                }
            }
            assertThat(found).as("ChatGroupSyncService.%s must exist", name).isNotNull();
            Transactional tx = found.getAnnotation(Transactional.class);
            assertThat(tx).isNotNull();
            assertThat(tx.propagation()).isEqualTo(Propagation.REQUIRES_NEW);
        }

        Method handle = StudentTransferService.class.getDeclaredMethod(
                "handleRequest", SecurityUser.class, Long.class, StudentTransferHandleRequest.class);
        AuditLog audit = handle.getAnnotation(AuditLog.class);
        assertThat(audit).isNotNull();
        assertThat(audit.module()).isEqualTo("STUDENT_OPS");
        assertThat(audit.action()).isEqualTo("STUDENT_TRANSFER_HANDLE");
    }

    private static SysStudent student(Long id, Long userId, Long schoolId, Long coachId, int stage) {
        SysStudent s = new SysStudent();
        s.setId(id);
        s.setUserId(userId);
        s.setSchoolId(schoolId);
        s.setCoachId(coachId);
        s.setLearningStage(stage);
        return s;
    }

    private static SysCoach coach(Long id, Long userId, Long schoolId) {
        SysCoach c = new SysCoach();
        c.setId(id);
        c.setUserId(userId);
        c.setSchoolId(schoolId);
        c.setAuditStatus("APPROVED");
        return c;
    }

    private static SysSchool school(Long id, Long userId, String name) {
        SysSchool s = new SysSchool();
        s.setId(id);
        s.setUserId(userId);
        s.setName(name);
        s.setShortName(name);
        s.setStatus(1);
        return s;
    }

    private static SysUser user(Long id, String roleCode, Long schoolId, String nickname, int status) {
        SysUser u = new SysUser();
        u.setId(id);
        u.setUsername("u" + id);
        u.setNickname(nickname);
        u.setRoleCode(roleCode);
        u.setSchoolId(schoolId);
        u.setStatus(status);
        return u;
    }
}

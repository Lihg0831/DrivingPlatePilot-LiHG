package com.jiakao.ydt.service;

import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.controller.UserController;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.transaction.annotation.Transactional;

import java.lang.reflect.Method;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/**
 * SPEC-02B FR-2B-02 / AC-2B-03: UserCommandService unit, ownership & transaction boundary tests.
 */
class UserCommandServiceTest {

    private SysUserMapper userMapper;
    private SysCoachMapper coachMapper;
    private SysStudentMapper studentMapper;
    private PasswordEncoder passwordEncoder;
    private UserCommandService service;

    @BeforeEach
    void setUp() {
        userMapper = mock(SysUserMapper.class);
        coachMapper = mock(SysCoachMapper.class);
        studentMapper = mock(SysStudentMapper.class);
        passwordEncoder = mock(PasswordEncoder.class);
        when(passwordEncoder.encode(any())).thenReturn("$2a$encoded");
        service = new UserCommandService(userMapper, coachMapper, studentMapper, passwordEncoder);
    }

    @Test
    void transactionalAnnotationLivesOnServiceNotController() throws NoSuchMethodException {
        Method svcCoach = UserCommandService.class.getMethod("createCoach", SecurityUser.class, UserController.CreateCoachBody.class);
        Method svcStudent = UserCommandService.class.getMethod("createStudent", SecurityUser.class, UserController.CreateStudentBody.class);
        Method svcStatus = UserCommandService.class.getMethod("updateStatus", Long.class, int.class);
        assertThat(svcCoach.isAnnotationPresent(Transactional.class)).isTrue();
        assertThat(svcStudent.isAnnotationPresent(Transactional.class)).isTrue();
        assertThat(svcStatus.isAnnotationPresent(Transactional.class)).isTrue();

        Method ctrlCoach = UserController.class.getMethod("createCoach", UserController.CreateCoachBody.class);
        Method ctrlStudent = UserController.class.getMethod("createStudent", UserController.CreateStudentBody.class);
        assertThat(ctrlCoach.isAnnotationPresent(Transactional.class)).isFalse();
        assertThat(ctrlStudent.isAnnotationPresent(Transactional.class)).isFalse();
    }

    @Test
    void createCoachIgnoresSpoofedSchoolIdForSchoolRoleAndRequiresSchoolForAdmin() {
        SecurityUser schoolUser = new SecurityUser(10L, "school1", "", Roles.SCHOOL, 10L, true);
        UserController.CreateCoachBody body = new UserController.CreateCoachBody();
        body.setUsername("coach_new");
        body.setPassword("pass123");
        body.setSchoolId(999L); // spoofed

        when(userMapper.selectCount(any())).thenReturn(0L);
        doAnswer(inv -> {
            ((SysUser) inv.getArgument(0)).setId(55L);
            return 1;
        }).when(userMapper).insert(any(SysUser.class));

        service.createCoach(schoolUser, body);

        ArgumentCaptor<SysCoach> coachCaptor = ArgumentCaptor.forClass(SysCoach.class);
        verify(coachMapper).insert(coachCaptor.capture());
        assertThat(coachCaptor.getValue().getSchoolId()).isEqualTo(10L);

        SecurityUser adminUser = new SecurityUser(1L, "admin", "", Roles.ADMIN, null, true);
        UserController.CreateCoachBody missingSchool = new UserController.CreateCoachBody();
        missingSchool.setUsername("coach_no_school");
        missingSchool.setPassword("pass123");
        assertThatThrownBy(() -> service.createCoach(adminUser, missingSchool))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("请指定驾校");
    }

    @Test
    void createStudentRejectsCrossSchoolCoachAndCreatesAtomically() {
        SecurityUser schoolUser = new SecurityUser(10L, "school1", "", Roles.SCHOOL, 10L, true);
        UserController.CreateStudentBody body = new UserController.CreateStudentBody();
        body.setUsername("stu_new");
        body.setPassword("pass123");
        body.setCoachId(77L);

        when(userMapper.selectCount(any())).thenReturn(0L);
        SysCoach otherSchoolCoach = new SysCoach();
        otherSchoolCoach.setId(77L);
        otherSchoolCoach.setSchoolId(20L);
        when(coachMapper.selectById(77L)).thenReturn(otherSchoolCoach);

        assertThatThrownBy(() -> service.createStudent(schoolUser, body))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不属于指定驾校");
        verify(studentMapper, never()).insert(any());

        otherSchoolCoach.setSchoolId(10L);
        doAnswer(inv -> {
            ((SysUser) inv.getArgument(0)).setId(66L);
            return 1;
        }).when(userMapper).insert(any(SysUser.class));

        service.createStudent(schoolUser, body);
        ArgumentCaptor<SysStudent> captor = ArgumentCaptor.forClass(SysStudent.class);
        verify(studentMapper).insert(captor.capture());
        assertThat(captor.getValue().getSchoolId()).isEqualTo(10L);
        assertThat(captor.getValue().getCoachId()).isEqualTo(77L);
    }

    @Test
    void updateStatusRejectsInvalidValuesAndBumpsTokenVersion() {
        assertThatThrownBy(() -> service.updateStatus(5L, 2))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("非法状态");

        SysUser existing = new SysUser();
        existing.setId(5L);
        existing.setTokenVersion(2);
        when(userMapper.selectById(5L)).thenReturn(existing);

        service.updateStatus(5L, 0);
        verify(userMapper).updateById(argThat(u ->
                Long.valueOf(5L).equals(u.getId())
                        && Integer.valueOf(0).equals(u.getStatus())
                        && Integer.valueOf(3).equals(u.getTokenVersion())));
    }
}

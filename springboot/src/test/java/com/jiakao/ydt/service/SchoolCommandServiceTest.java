package com.jiakao.ydt.service;

import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.controller.SchoolController;
import com.jiakao.ydt.entity.SysSchool;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.SysSchoolMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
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
 * SPEC-02B FR-2B-02 / AC-2B-03: SchoolCommandService unit & transaction boundary tests.
 */
class SchoolCommandServiceTest {

    private SysSchoolMapper schoolMapper;
    private SysUserMapper userMapper;
    private PasswordEncoder passwordEncoder;
    private SchoolCommandService service;

    @BeforeEach
    void setUp() {
        schoolMapper = mock(SysSchoolMapper.class);
        userMapper = mock(SysUserMapper.class);
        passwordEncoder = mock(PasswordEncoder.class);
        when(passwordEncoder.encode("secret123")).thenReturn("$2a$encoded");
        service = new SchoolCommandService(schoolMapper, userMapper, passwordEncoder);
    }

    @Test
    void transactionalAnnotationLivesOnServiceNotController() throws NoSuchMethodException {
        Method svcCreate = SchoolCommandService.class.getMethod("create", SchoolController.CreateSchoolBody.class);
        Method svcUpdate = SchoolCommandService.class.getMethod("update", Long.class, SysSchool.class);
        assertThat(svcCreate.isAnnotationPresent(Transactional.class)).isTrue();
        assertThat(svcUpdate.isAnnotationPresent(Transactional.class)).isTrue();

        Method ctrlCreate = SchoolController.class.getMethod("create", SchoolController.CreateSchoolBody.class);
        assertThat(ctrlCreate.isAnnotationPresent(Transactional.class)).isFalse();
    }

    @Test
    void createRejectsDuplicateUsernameAndLinksNewUserAndSchoolAtomically() {
        SchoolController.CreateSchoolBody body = new SchoolController.CreateSchoolBody();
        body.setName("阳光驾校");
        body.setUsername("school_new");
        body.setPassword("secret123");
        body.setContactName("张校长");
        body.setContactPhone("13800000000");

        when(userMapper.selectCount(any())).thenReturn(1L);
        assertThatThrownBy(() -> service.create(body))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("Username already exists");
        verify(schoolMapper, never()).insert(any());

        when(userMapper.selectCount(any())).thenReturn(0L);
        doAnswer(inv -> {
            ((SysUser) inv.getArgument(0)).setId(101L);
            return 1;
        }).when(userMapper).insert(any(SysUser.class));
        doAnswer(inv -> {
            ((SysSchool) inv.getArgument(0)).setId(202L);
            return 1;
        }).when(schoolMapper).insert(any(SysSchool.class));

        service.create(body);

        ArgumentCaptor<SysUser> userCaptor = ArgumentCaptor.forClass(SysUser.class);
        verify(userMapper).insert(userCaptor.capture());
        assertThat(userCaptor.getValue().getRoleCode()).isEqualTo(Roles.SCHOOL);
        assertThat(userCaptor.getValue().getPassword()).isEqualTo("$2a$encoded");

        ArgumentCaptor<SysSchool> schoolCaptor = ArgumentCaptor.forClass(SysSchool.class);
        verify(schoolMapper).insert(schoolCaptor.capture());
        assertThat(schoolCaptor.getValue().getUserId()).isEqualTo(101L);
        verify(userMapper).updateById(argThat(u -> Long.valueOf(202L).equals(u.getSchoolId())));
    }

    @Test
    void updateStripsUserIdToPreventOwnershipHijack() {
        SysSchool payload = new SysSchool();
        payload.setId(999L);
        payload.setUserId(888L);
        payload.setName("新名字");

        service.update(55L, payload);

        ArgumentCaptor<SysSchool> captor = ArgumentCaptor.forClass(SysSchool.class);
        verify(schoolMapper).updateById(captor.capture());
        assertThat(captor.getValue().getId()).isEqualTo(55L);
        assertThat(captor.getValue().getUserId()).isNull();
    }
}

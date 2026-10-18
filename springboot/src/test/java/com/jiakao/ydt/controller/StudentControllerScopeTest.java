package com.jiakao.ydt.controller;

import com.baomidou.mybatisplus.core.conditions.Wrapper;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.apache.ibatis.builder.MapperBuilderAssistant;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import com.jiakao.ydt.common.exception.BusinessException;
import org.mockito.ArgumentCaptor;

class StudentControllerScopeTest {

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void studentOptionsQueryIsRestrictedToTheCurrentStudent() {
        TableInfoHelper.initTableInfo(new MapperBuilderAssistant(new MybatisConfiguration(), ""), SysStudent.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        when(studentMapper.selectList(any())).thenReturn(List.of());
        SecurityUser user = new SecurityUser(501L, "student", "", "STUDENT", 1L, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
        StudentController controller = new StudentController(studentMapper, coachMapper, userMapper);

        controller.options(null, null, 20);

        ArgumentCaptor<Wrapper<SysStudent>> captor = ArgumentCaptor.forClass(Wrapper.class);
        verify(studentMapper).selectList(captor.capture());
        assertThat(captor.getValue().getSqlSegment()).contains("user_id");
    }

    @Test
    void unsupportedRolesCannotUseStudentOptionsAsAnUnfilteredFallback() {
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SecurityUser user = new SecurityUser(900L, "unknown", "", "UNKNOWN", null, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
        StudentController controller = new StudentController(studentMapper, coachMapper, userMapper);

        assertThatThrownBy(() -> controller.options(null, null, 20))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("无权限");
    }
}

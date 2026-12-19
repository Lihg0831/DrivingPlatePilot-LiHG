package com.jiakao.ydt.controller;

import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.core.metadata.TableInfoHelper;
import com.baomidou.mybatisplus.extension.plugins.pagination.Page;
import com.jiakao.ydt.common.R;
import com.jiakao.ydt.common.Roles;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.common.exception.GlobalExceptionHandler;
import com.jiakao.ydt.dto.CoachOptionVO;
import com.jiakao.ydt.dto.UserListVO;
import com.jiakao.ydt.entity.SysCoach;
import com.jiakao.ydt.entity.SysStudent;
import com.jiakao.ydt.entity.SysUser;
import com.jiakao.ydt.mapper.BizExamRegistrationMapper;
import com.jiakao.ydt.mapper.SysCoachMapper;
import com.jiakao.ydt.mapper.SysStudentMapper;
import com.jiakao.ydt.mapper.SysUserMapper;
import com.jiakao.ydt.security.SecurityUser;
import com.jiakao.ydt.service.CoachStudentService;
import com.jiakao.ydt.service.ExamRegistrationCommandService;
import com.jiakao.ydt.service.UserCommandService;
import com.jiakao.ydt.service.UserDisplayService;
import org.apache.ibatis.builder.MapperBuilderAssistant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * P1 验收测试：405 方法不支持处理、UserList 学员阶段回填与防自我停用、CoachOptions 按驾校过滤权限边界。
 */
class P1LinkageAndAdminControlsTest {

    @BeforeAll
    static void initMybatisPlusLambdaCache() {
        var assistant = new MapperBuilderAssistant(new MybatisConfiguration(), "p1-linkage-test");
        TableInfoHelper.initTableInfo(assistant, SysUser.class);
        TableInfoHelper.initTableInfo(assistant, SysStudent.class);
        TableInfoHelper.initTableInfo(assistant, SysCoach.class);
    }

    @AfterEach
    void clearSecurity() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void unsupportedHttpMethodReturns405InsteadOf500() throws Exception {
        ExamRegistrationController controller = new ExamRegistrationController(
                mock(BizExamRegistrationMapper.class),
                mock(SysStudentMapper.class),
                mock(SysCoachMapper.class),
                mock(UserDisplayService.class),
                mock(ExamRegistrationCommandService.class));
        MockMvc mvc = MockMvcBuilders.standaloneSetup(controller)
                .setControllerAdvice(new GlobalExceptionHandler())
                .build();

        mvc.perform(patch("/exam-registrations/191/status").param("status", "PASSED"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(405));
    }

    @Test
    void userListPopulatesStudentRowIdAndLearningStageAndPreventsSelfDisable() {
        SysUserMapper userMapper = mock(SysUserMapper.class);
        SysStudentMapper studentMapper = mock(SysStudentMapper.class);
        UserCommandService commandService = mock(UserCommandService.class);
        UserController controller = new UserController(userMapper, studentMapper, commandService);

        authenticate(999L, Roles.ADMIN, null);

        SysUser studentUser = new SysUser();
        studentUser.setId(521L);
        studentUser.setUsername("student_521");
        studentUser.setNickname("金萱");
        studentUser.setRoleCode(Roles.STUDENT);
        studentUser.setSchoolId(1L);
        studentUser.setStatus(1);

        SysUser coachUser = new SysUser();
        coachUser.setId(102L);
        coachUser.setUsername("coach_102");
        coachUser.setRoleCode(Roles.COACH);
        coachUser.setSchoolId(1L);
        coachUser.setStatus(1);

        Page<SysUser> page = new Page<>(1, 10, 2);
        page.setRecords(List.of(studentUser, coachUser));
        when(userMapper.selectPage(any(), any())).thenReturn(page);

        SysStudent studentRow = new SysStudent();
        studentRow.setId(21L);
        studentRow.setUserId(521L);
        studentRow.setLearningStage(2);
        when(studentMapper.selectList(any())).thenReturn(List.of(studentRow));

        R<Page<UserListVO>> res = controller.page(1, 10, null, null);
        assertThat(res.getData().getRecords()).hasSize(2);
        UserListVO stuVo = res.getData().getRecords().get(0);
        assertThat(stuVo.getStudentRowId()).isEqualTo(21L);
        assertThat(stuVo.getLearningStage()).isEqualTo(2);
        UserListVO coachVo = res.getData().getRecords().get(1);
        assertThat(coachVo.getStudentRowId()).isNull();
        assertThat(coachVo.getLearningStage()).isNull();

        assertThatThrownBy(() -> controller.status(999L, 0))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("不能停用当前登录账号");
        verify(commandService, never()).updateStatus(999L, 0);
    }

    @Test
    void coachOptionsReturnsSchoolIdAndFiltersBySchoolOnlyForAdmin() {
        SysCoachMapper coachMapper = mock(SysCoachMapper.class);
        SysUserMapper userMapper = mock(SysUserMapper.class);
        CoachController controller = new CoachController(coachMapper, userMapper, mock(CoachStudentService.class));

        authenticate(999L, Roles.ADMIN, null);

        SysCoach c1 = new SysCoach();
        c1.setId(2L);
        c1.setUserId(102L);
        c1.setSchoolId(1L);
        c1.setSpecialty("科目二");
        when(coachMapper.selectList(any())).thenReturn(List.of(c1));

        SysUser u1 = new SysUser();
        u1.setId(102L);
        u1.setNickname("李志强");
        u1.setUsername("coach_102");
        when(userMapper.selectList(any())).thenReturn(List.of(u1));

        R<List<CoachOptionVO>> adminRes = controller.options(1L);
        assertThat(adminRes.getData()).hasSize(1);
        assertThat(adminRes.getData().get(0).getSchoolId()).isEqualTo(1L);
        assertThat(adminRes.getData().get(0).getCoachId()).isEqualTo(2L);
    }

    private void authenticate(long userId, String roleCode, Long schoolId) {
        SecurityUser user = new SecurityUser(userId, "u" + userId, "", roleCode, schoolId, true);
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken(user, null, user.getAuthorities()));
    }
}

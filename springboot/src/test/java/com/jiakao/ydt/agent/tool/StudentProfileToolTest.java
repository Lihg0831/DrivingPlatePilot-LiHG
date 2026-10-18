package com.jiakao.ydt.agent.tool;

import com.jiakao.ydt.ai.AiRoleContextService;
import com.jiakao.ydt.agent.model.DrivingAgentRequest;
import com.jiakao.ydt.common.exception.BusinessException;
import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StudentProfileToolTest {

    @Test
    void returnsTheCurrentStudentsServerSideProfile() {
        AiRoleContextService contextService = mock(AiRoleContextService.class);
        when(contextService.resolveProfile(new SecurityUser(501L, "student", "", "STUDENT", 10L, true)))
                .thenReturn(new AiRoleContextService.RoleContext(
                        "STUDENT", true, "当前学员所属驾校：安全驾校", true));
        StudentProfileTool tool = new StudentProfileTool(contextService);

        StudentProfileTool.Result result = (StudentProfileTool.Result) tool.execute(context());

        assertThat(result.available()).isTrue();
        assertThat(result.content()).contains("当前学员所属驾校：安全驾校");
    }

    @Test
    void refusesToRunForANonStudentIdentity() {
        AiRoleContextService contextService = mock(AiRoleContextService.class);
        StudentProfileTool tool = new StudentProfileTool(contextService);
        DrivingAgentToolContext context = new DrivingAgentToolContext(
                new SecurityUser(701L, "coach", "", "COACH", 10L, true),
                new DrivingAgentRequest(1, 30, "复习", 3), Map.of());

        assertThatThrownBy(() -> tool.execute(context))
                .isInstanceOf(BusinessException.class)
                .hasMessageContaining("仅学员");
    }

    private DrivingAgentToolContext context() {
        return new DrivingAgentToolContext(
                new SecurityUser(501L, "student", "", "STUDENT", 10L, true),
                new DrivingAgentRequest(1, 30, "复习", 3), Map.of());
    }
}

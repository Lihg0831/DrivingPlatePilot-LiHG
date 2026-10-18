package com.jiakao.ydt.ai;

import com.jiakao.ydt.security.SecurityUser;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class AiRolePolicyTest {

    @Test
    void guestHasOnlyPublicCapabilities() {
        AiRolePolicy.RoleProfile profile = AiRolePolicy.resolve(null);

        assertThat(profile.roleCode()).isEqualTo("GUEST");
        assertThat(profile.capabilities()).containsExactly("公开驾考知识", "报名流程", "公开服务信息");
        assertThat(profile.systemInstruction()).contains("不能访问任何用户私有数据");
    }

    @Test
    void eachAuthenticatedRoleGetsASeparateDataBoundary() {
        List<SecurityUser> users = List.of(
                new SecurityUser(1L, "student", "", "STUDENT", 1L, true),
                new SecurityUser(2L, "coach", "", "COACH", 1L, true),
                new SecurityUser(3L, "school", "", "SCHOOL", 1L, true),
                new SecurityUser(4L, "admin", "", "ADMIN", null, true));

        assertThat(users.stream().map(user -> AiRolePolicy.resolve(user).roleCode()))
                .containsExactly("STUDENT", "COACH", "SCHOOL", "ADMIN");
        assertThat(AiRolePolicy.resolve(users.get(0)).systemInstruction()).contains("当前学员本人");
        assertThat(AiRolePolicy.resolve(users.get(1)).systemInstruction()).contains("当前驾校和负责学员范围");
        assertThat(AiRolePolicy.resolve(users.get(2)).systemInstruction()).contains("当前驾校范围");
        assertThat(AiRolePolicy.resolve(users.get(3)).systemInstruction()).contains("平台管理助手");
    }
}

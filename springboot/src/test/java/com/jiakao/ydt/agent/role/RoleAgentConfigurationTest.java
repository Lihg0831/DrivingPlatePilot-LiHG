package com.jiakao.ydt.agent.role;

import com.jiakao.ydt.agent.role.model.RoleAgentType;
import com.jiakao.ydt.config.AiAgentProperties;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class RoleAgentConfigurationTest {

    @Test
    void roleAgentFeatureSwitchesDefaultToOffAndRequireBothGlobalAndRoleSwitches() {
        AiAgentProperties properties = new AiAgentProperties();

        assertThat(properties.getRoleAgents().isEnabled()).isFalse();
        assertThat(properties.getRoleAgents().isCoachEnabled()).isFalse();
        assertThat(properties.getRoleAgents().isSchoolEnabled()).isFalse();
        assertThat(properties.getRoleAgents().isAdminEnabled()).isFalse();
        assertThat(properties.getRoleAgents().enabledFor(RoleAgentType.COACH_TEACHING)).isFalse();

        properties.getRoleAgents().setCoachEnabled(true);
        assertThat(properties.getRoleAgents().enabledFor(RoleAgentType.COACH_TEACHING)).isFalse();

        properties.getRoleAgents().setEnabled(true);
        assertThat(properties.getRoleAgents().enabledFor(RoleAgentType.COACH_TEACHING)).isTrue();
        assertThat(properties.getRoleAgents().enabledFor(RoleAgentType.SCHOOL_OPERATION)).isFalse();
        assertThat(properties.getRoleAgents().enabledFor(RoleAgentType.ADMIN_GOVERNANCE)).isFalse();
    }

    @Test
    void bindsTheFourExplicitRoleAgentFeatureSwitches() {
        AiAgentProperties properties = new AiAgentProperties();
        Binder binder = new Binder(new MapConfigurationPropertySource(Map.of(
                "ai.agent.role-agents.enabled", "true",
                "ai.agent.role-agents.coach-enabled", "true",
                "ai.agent.role-agents.school-enabled", "true",
                "ai.agent.role-agents.admin-enabled", "true")));

        binder.bind("ai.agent", Bindable.ofInstance(properties));

        assertThat(properties.getRoleAgents().enabledFor(RoleAgentType.COACH_TEACHING)).isTrue();
        assertThat(properties.getRoleAgents().enabledFor(RoleAgentType.SCHOOL_OPERATION)).isTrue();
        assertThat(properties.getRoleAgents().enabledFor(RoleAgentType.ADMIN_GOVERNANCE)).isTrue();
    }
}
